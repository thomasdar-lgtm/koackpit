package com.koala.koackpit

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pourquoi Koackpit ne revenait pas au démarrage : à la mise en veille, le service « car » du fabricant
 * force l'arrêt de toutes les applis installées, sauf une liste figée et l'appli du fond d'écran animé.
 * Une appli arrêtée de force ne reçoit plus aucun signal, donc pas celui du réveil.
 * Koackpit fournit donc un fond d'écran animé (simple fond bleu nuit, aucun calcul) : choisi comme fond
 * d'écran, il protège Koackpit de cet arrêt.
 */
class KoackpitWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine {
        WakeService.start(this)
        return object : Engine() {
            override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) = paint(holder)
            override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = paint(holder)
            private fun paint(holder: SurfaceHolder) {
                runCatching {
                    val c = holder.lockCanvas() ?: return
                    c.drawColor(Color.rgb(0x00, 0x07, 0x1A))
                    holder.unlockCanvasAndPost(c)
                }
            }
        }
    }
}

object KeepAlive {
    fun active(ctx: Context): Boolean = runCatching {
        WallpaperManager.getInstance(ctx).wallpaperInfo?.packageName == ctx.packageName
    }.getOrDefault(false)

    /** Ouvre l'aperçu système du fond d'écran Koackpit : il suffit d'appuyer sur « Définir ». */
    fun request(ctx: Context) {
        Apps.markUserOpen(ctx)
        runCatching {
            ctx.startActivity(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(ctx, KoackpitWallpaper::class.java))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { toast(ctx, "Sélecteur de fond d'écran indisponible") }
    }
}

/** Journal des démarrages (affiché dans l'outil de diagnostic), pour vérifier au lieu de supposer. */
object WakeLog {
    private const val FILE = "wake-log.txt"
    private val lock = Any()
    /** Écritures une par une : plusieurs à la fois mélangeaient et tronquaient le journal (constaté le 17/11). */
    /**
     * Journal gardé sur plusieurs jours : ajout en fin de fichier, et allègement seulement quand il dépasse 800 Ko
     * (on garde les 5000 dernières lignes). Avant (0.20.25), il ne gardait que 400 lignes, réécrites à chaque ajout :
     * un démarrage suffisait à effacer les jours précédents (constaté le 02/12, batterie à plat : nuit perdue).
     */
    fun add(ctx: Context, msg: String) = synchronized(lock) {
        runCatching {
            val f = File(ctx.filesDir, FILE)
            val t = SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE).format(Date())
            f.appendText((if (f.exists() && f.length() > 0) "\n" else "") + "$t  $msg")
            if (f.length() > 800_000) f.writeText(f.readLines().takeLast(5000).joinToString("\n"))
        }
    }
    /** Plus récent en premier. */
    fun read(ctx: Context): String =
        runCatching { File(ctx.filesDir, FILE).readLines().reversed().joinToString("\n") }.getOrNull() ?: "vide"

    private val overlayAt = mutableMapOf<String, Long>()
    /**
     * Relevé des fenêtres affichées par-dessus (barre d'appel, alerte de porte de l'autoradio…) 2 s après
     * l'évènement, pour savoir à quelle appli elles appartiennent. Une fois par minute et par évènement.
     */
    fun addOverlays(ctx: Context, label: String) {
        val app = ctx.applicationContext
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(overlayAt) {
            if (now - (overlayAt[label] ?: -120_000L) < 60_000) return
            overlayAt[label] = now
        }
        Thread {
            Thread.sleep(2000)
            val r = runCatching {
                RootAccess.run(app, "dumpsys window windows 2>&1 | grep -E 'Window #[0-9]+ Window|mOwnerUid|ty=' | head -n 60", 20_000)
            }.getOrElse { "indisponible : ${it.message}" }
            val wins = r.lines().map { it.trim() }.filter { it.startsWith("Window #") }
                .map { it.substringAfter("Window{").substringAfter(' ').substringAfter(' ').substringBefore('}') }
            add(app, "Fenêtres affichées ($label) : " + wins.joinToString(" | ").take(900))
        }.start()
    }

    /** Ajoute l'état des fenêtres (relevé système) au journal, pour comprendre ce qui s'affiche. */
    fun addWindows(ctx: Context, label: String) {
        val app = ctx.applicationContext
        Thread {
            val r = runCatching {
                RootAccess.run(app, "am stack list 2>&1 | grep -E 'Stack id|taskId' | head -n 12", 20_000)
            }.getOrElse { "indisponible : ${it.message}" }
            add(app, "Fenêtres ($label) : " + r.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" | "))
        }.start()
    }
}
