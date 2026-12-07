package com.koala.koackpit

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Pochettes d'album sans appli sur le téléphone : le Bluetooth donne le titre et l'artiste, et Koackpit
 * demande la pochette au catalogue public de Deezer (internet via le partage de connexion du téléphone).
 * Pochettes gardées sur l'autoradio : un morceau déjà vu s'affiche sans internet.
 * 0.20.43 : rangées dans les fichiers de l'appli et non plus dans le cache, qu'Android peut vider quand la mémoire
 * manque ; lecture immédiate (sans attendre) quand la pochette est déjà connue.
 */
object CoverArt {
    private val mem = object : LinkedHashMap<String, ImageBitmap?>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ImageBitmap?>) = size > 30
    }

    @Volatile private var loggedOk = false
    @Volatile private var loggedFail = false

    private fun key(title: String, artist: String) = "${artist.trim().lowercase()}|${title.trim().lowercase()}"

    private fun get(url: String): ByteArray? = runCatching {
        (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 4000; readTimeout = 6000
            try { if (responseCode == 200) inputStream.readBytes() else null } finally { disconnect() }
        }
    }.getOrNull()

    /** Titre nettoyé pour la recherche : sans « (Remastered…) », « - Live », « feat. »… */
    private fun clean(s: String) = s.replace(Regex("\\s*[\\(\\[].*?[\\)\\]]"), "").replace(Regex("\\s+-\\s+.*$"), "")
        .replace(Regex("(?i)\\s+(feat\\.?|ft\\.?)\\s+.*$"), "").trim()

    /**
     * Recherche vérifiée (07/12) : la recherche « artiste + titre » de Deezer a renvoyé pour Cash Cash – Matches
     * un morceau sans rapport (Redna – « fashion center freestyle »), et on prenait le 1er résultat sans regarder.
     * Maintenant : 10 résultats, on garde seulement un morceau du bon artiste avec le bon titre, en préférant
     * le titre exact (pas un remix). Aucun → pas de pochette d'internet (celle du téléphone reste possible).
     */
    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]"), "")

    private fun search(t: String, a: String): String? {
        val q = "$a $t".trim()
        val js = get("https://api.deezer.com/search?limit=10&q=" + URLEncoder.encode(q, "UTF-8"))?.let { runCatching { JSONObject(String(it)) }.getOrNull() } ?: return null
        val arr = js.optJSONArray("data") ?: return null
        val nt = norm(t); val na = norm(a)
        if (nt.isEmpty()) return null
        var best: String? = null; var bestScore = -1
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val it = norm(clean(o.optString("title"))); val full = norm(o.optString("title"))
            val ia = norm(o.optJSONObject("artist")?.optString("name").orEmpty())
            val artistOk = na.isEmpty() || ia == na || (ia.length > 2 && (na.contains(ia) || ia.contains(na)))
            if (!artistOk || it != nt) continue
            val cover = o.optJSONObject("album")?.optString("cover_big")?.takeIf { c -> c.startsWith("http") } ?: continue
            // Titre exact sans « remix / version » d'abord, puis le premier venu
            val score = (if (full == nt) 2 else 0) + (if (ia == na) 1 else 0)
            if (score > bestScore) { bestScore = score; best = cover }
        }
        return best
    }

    @Volatile private var moved = false
    /** Dossier permanent des pochettes ; reprend celles de l'ancien dossier cache. */
    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "pochettes")
        if (!moved) synchronized(this) {
            if (!moved) {
                moved = true; d.mkdirs()
                File(ctx.cacheDir, "pochettes").listFiles()?.forEach { f -> runCatching { f.delete() } }
                d.listFiles()?.filter { !it.name.startsWith("v2-") }?.forEach { f -> runCatching { f.delete() } }
            }
        }
        return d
    }
    // « v2- » : pochettes trouvées avec la recherche vérifiée ; les anciennes (peut-être fausses) ne sont plus lues
    private fun file(ctx: Context, k: String) = File(dir(ctx), "v2-${k.hashCode().toUInt().toString(16)}.jpg")

    /** Où la pochette a été trouvée la dernière fois (pour le journal) : mémoire, appareil, internet. */
    @Volatile var lastSource = ""
    @Volatile var timed = 0

    /** Pochette déjà connue (mémoire ou appareil), sans internet. null si jamais vue. */
    fun known(ctx: Context, title: String, artist: String): ImageBitmap? {
        if (title.isBlank()) return null
        val k = key(title, artist)
        synchronized(mem) { mem[k]?.let { lastSource = "mémoire"; return it } }
        val f = file(ctx, k)
        if (!f.exists()) return null
        val bmp = runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() ?: return null
        synchronized(mem) { mem[k] = bmp }
        lastSource = "appareil"
        return bmp
    }

    /** Pochette du morceau (appel réseau : jamais sur le fil principal). null si introuvable. */
    fun fetch(ctx: Context, title: String, artist: String): ImageBitmap? {
        if (title.isBlank()) return null
        val k = key(title, artist)
        synchronized(mem) { if (mem.containsKey(k)) { lastSource = "mémoire"; return mem[k] } }
        val file = file(ctx, k)
        lastSource = if (file.exists()) "appareil" else "internet"
        val bytes = if (file.exists()) file.readBytes() else {
            val t = clean(title); val a = clean(artist)
            val url = search(t, a)
            url?.let { get(it) }?.also { b -> runCatching { file.parentFile?.mkdirs(); file.writeBytes(b) } }
        }
        val bmp = bytes?.let { b -> runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() }
        // Journal : premier succès, et premier échec (pour le diagnostic)
        if (bmp != null && !loggedOk) { loggedOk = true; WakeLog.add(ctx, "Pochette trouvée (Deezer) : $title") }
        if (bmp == null && !loggedFail) { loggedFail = true; WakeLog.add(ctx, "Pochette introuvable : $artist – $title" + if (bytes == null) " (internet ?)" else "") }
        // On ne mémorise un échec que si internet a répondu (sinon on réessaiera au prochain affichage)
        if (bmp != null || bytes != null) synchronized(mem) { mem[k] = bmp }
        return bmp
    }
}
