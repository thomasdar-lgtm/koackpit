package com.koala.koackpit

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * Barre de volume d'origine (18/12) : la grande barre d'Android, en travers de tout l'écran, est retirée par une
 * « couche » sur l'interface système (KoackpitVolume.apk : son réglage enable_volume_ui mis sur non, vérifié
 * dans le code de l'interface système de l'autoradio). Rien n'est effacé ni remplacé : désactiver la couche
 * rend la barre d'origine. Koackpit affiche alors sa propre pastille de volume (VolumeOverlay).
 * Après chaque changement, l'interface système est relancée (elle ne lit ce réglage qu'au démarrage) et on
 * vérifie qu'elle est bien repartie ; sinon la couche est retirée aussitôt.
 */
object VolumeBar {
    const val PKG = "com.koala.koackpit.volume"
    val status = mutableStateOf("")
    @Volatile var busy = false

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)
    fun hidden(c: Context) = prefs(c).getBoolean("volBarHidden", false)

    private fun say(app: Context, s: String) { status.value = s; WakeLog.add(app, "Barre de volume : $s") }

    /** Relance l'interface système et vérifie qu'elle est revenue (barre du haut affichée) dans les 15 s. */
    private fun restartSystemUi(app: Context): Boolean {
        RootAccess.run(app, "kill \$(pidof com.android.systemui)", 10_000)
        for (i in 1..15) {
            Thread.sleep(1000)
            val r = RootAccess.run(app, "pidof com.android.systemui; dumpsys window windows 2>/dev/null | grep -c 'StatusBar'", 10_000)
            val lines = r.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size >= 2 && (lines.last().toIntOrNull() ?: 0) > 0 && i >= 3) return true
        }
        return false
    }

    fun set(ctx: Context, hide: Boolean) {
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        Thread {
            try { if (hide) hideBar(app) else showBar(app) } catch (e: Exception) {
                say(app, "erreur (${e.javaClass.simpleName} ${e.message.orEmpty()})")
            } finally { busy = false }
        }.start()
    }

    private fun hideBar(app: Context) {
        say(app, "téléchargement de la couche…")
        val url = "https://github.com/thomasdar-lgtm/koackpit/releases/download/v${BuildConfig.VERSION_NAME}/KoackpitVolume.apk"
        val f = kotlinx.coroutines.runBlocking { Updater.download(app, url) {} }
        say(app, "installation…")
        val inst = RootAccess.run(app, "cp '${f.path}' /data/local/tmp/kvol.apk && chmod 644 /data/local/tmp/kvol.apk && pm install -r /data/local/tmp/kvol.apk 2>&1; rm -f /data/local/tmp/kvol.apk; cmd overlay list 2>&1 | grep '$PKG'", 60_000)
        if (!inst.contains(PKG)) {
            say(app, "l'autoradio n'accepte pas la couche installée comme appli (${inst.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()}). Rien n'a été changé.")
            return
        }
        val en = RootAccess.run(app, "cmd overlay enable $PKG 2>&1; cmd overlay list 2>&1 | grep '$PKG'", 20_000)
        if (!en.contains("[x] $PKG")) { say(app, "activation refusée (${en.trim().take(120)}). Rien n'a été changé."); return }
        say(app, "relance de l'interface système…")
        if (!restartSystemUi(app)) {
            // Sécurité : l'interface système n'est pas revenue normalement → on retire la couche
            RootAccess.run(app, "cmd overlay disable $PKG", 20_000); restartSystemUi(app)
            say(app, "l'interface système n'est pas repartie normalement : couche retirée, barre d'origine rendue")
            return
        }
        prefs(app).edit().putBoolean("volBarHidden", true).apply()
        say(app, "masquée (pastille Koackpit à la place)")
    }

    private fun showBar(app: Context) {
        say(app, "retour de la barre d'origine…")
        RootAccess.run(app, "cmd overlay disable $PKG 2>&1", 20_000)
        prefs(app).edit().putBoolean("volBarHidden", false).apply()
        restartSystemUi(app)
        say(app, "barre d'origine affichée")
    }
}
