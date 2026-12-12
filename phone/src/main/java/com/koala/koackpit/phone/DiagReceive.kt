package com.koala.koackpit.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fichier de diagnostic envoyé par Koackpit (autoradio) : rangé dans Téléchargements/Koackpit, puis une
 * notification « Diagnostic Koackpit » ouvre directement le menu Partager (pour l'envoyer à Claude).
 * Remplace le QR code, que Chrome n'arrivait pas à télécharger.
 */
object DiagReceive {
    /**
     * Range le fichier reçu. Renvoie null si tout va bien, sinon la raison de l'échec (notée au journal et
     * renvoyée à l'autoradio). En cas d'échec, le reste de l'envoi est quand même lu : l'autoradio reçoit
     * alors une vraie réponse avec la raison, au lieu d'une connexion coupée (« SocketException », 28/11).
     */
    fun receive(c: Context, ins: InputStream, len: Long): String? {
        val counting = object : InputStream() {
            var n = 0L
            override fun read(): Int = ins.read().also { if (it >= 0) n++ }
            override fun read(b: ByteArray, off: Int, l: Int): Int = ins.read(b, off, l).also { if (it > 0) n += it }
        }
        val err = runCatching { if (save(c, counting, len)) null else "fichier incomplet" }
            .getOrElse { "${it.javaClass.simpleName} : ${it.message}" }
        if (err != null) {
            runCatching {
                val buf = ByteArray(16 * 1024)
                while (counting.n < len) { val r = counting.read(buf, 0, minOf(buf.size.toLong(), len - counting.n).toInt()); if (r < 0) break }
            }
            RadioWatch.add("Diagnostic : réception échouée ($err, ${counting.n}/$len octets)")
        }
        return err
    }

    private fun save(c: Context, ins: InputStream, len: Long): Boolean = run {
        val name = "koackpit-diag-" + SimpleDateFormat("dd-MM_HH'h'mm", Locale.FRANCE).format(Date()) + ".zip"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Koackpit")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val cr = c.contentResolver
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("rangement refusé par le téléphone")
        var left = len
        cr.openOutputStream(uri)!!.use { o ->
            val buf = ByteArray(64 * 1024)
            while (left > 0) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                o.write(buf, 0, n); left -= n
            }
        }
        if (left > 0) { cr.delete(uri, null, null); return@run false }
        cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        // 1.19 : gardé pour le bouton « Envoyer le dernier diagnostic » de l'appli (12/12 : notification perdue
        // après une fausse manip → il fallait refaire le diagnostic sur l'autoradio)
        c.getSharedPreferences("diag", Context.MODE_PRIVATE).edit().putString("uri", uri.toString()).putString("name", name).apply()

        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(share, "Envoyer le diagnostic").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val pi = PendingIntent.getActivity(c, 3, chooser, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val nm = c.getSystemService(NotificationManager::class.java)
        // 1.17 : notification SILENCIEUSE. Le 07/12 à 11:45:19, son bip a coupé la musique : 1,4 s après,
        // plus aucun son ne sortait de l'autoradio (Deezer jouait en silence jusqu'au titre suivant).
        // Un canal existant ne peut pas changer de son : nouveau canal « diag2 », l'ancien est supprimé.
        nm.deleteNotificationChannel("diag")
        nm.createNotificationChannel(android.app.NotificationChannel("diag2", "Diagnostic Koackpit", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
        nm.notify(9, Notification.Builder(c, "diag2")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Diagnostic Koackpit")
            .setContentText("Reçu de l'autoradio (${len / 1_048_576} Mo) — touche pour l'envoyer")
            .setContentIntent(pi).setAutoCancel(true).build())
        RadioWatch.add("Diagnostic reçu de l'autoradio : $name")
        true
    }

    /** Nom du dernier diagnostic reçu (null si aucun, ou supprimé depuis). */
    fun lastName(c: Context): String? {
        val p = c.getSharedPreferences("diag", Context.MODE_PRIVATE)
        val u = p.getString("uri", null) ?: return null
        val ok = runCatching { c.contentResolver.openFileDescriptor(android.net.Uri.parse(u), "r")?.use { true } ?: false }.getOrDefault(false)
        return if (ok) p.getString("name", "diagnostic") else null
    }

    /** Rouvre le menu Partager pour le dernier diagnostic reçu. */
    fun shareLast(c: Context) {
        val u = c.getSharedPreferences("diag", Context.MODE_PRIVATE).getString("uri", null) ?: return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(u))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        c.startActivity(Intent.createChooser(share, "Envoyer le diagnostic").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
