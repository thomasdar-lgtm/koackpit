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
                say(app, "erreur (${e.javaClass.simpleName} ${e.message.orEmpty()}), réessaie dans un instant")
            } finally { busy = false }
        }.start()
    }

    private fun listed(app: Context) = RootAccess.run(app, "cmd overlay list 2>&1 | grep '$PKG'", 20_000)

    private fun hideBar(app: Context) {
        prefs(app).edit().putBoolean("volBarWanted", true).apply()
        if (!listed(app).contains(PKG)) {
            // 18/12 : installée comme une appli, la couche est refusée par Android 9 (elle doit être dans la partie
            // système). On la copie dans /vendor/overlay, à côté des couches de l'autoradio, puis redémarrage.
            say(app, "téléchargement de la couche…")
            val url = "https://github.com/thomasdar-lgtm/koackpit/releases/download/v${BuildConfig.VERSION_NAME}/KoackpitVolume.apk"
            val f = kotlinx.coroutines.runBlocking { Updater.download(app, url) {} }
            say(app, "ouverture de la partie système…")
            val rw = RootAccess.run(app, "mount -o rw,remount /vendor 2>&1; mount | grep ' /vendor '", 20_000)
            if (!rw.contains("(rw")) {
                prefs(app).edit().putBoolean("volBarWanted", false).apply()
                say(app, "l'autoradio refuse d'ouvrir sa partie système : ${rw.trim().take(160)}. Rien n'a été changé.")
                return
            }
            val cp = RootAccess.run(app, "mkdir -p /vendor/overlay/KoackpitVolume && cp '${f.path}' /vendor/overlay/KoackpitVolume/KoackpitVolume.apk " +
                "&& chmod 755 /vendor/overlay/KoackpitVolume && chmod 644 /vendor/overlay/KoackpitVolume/KoackpitVolume.apk " +
                "&& chown -R root:root /vendor/overlay/KoackpitVolume; restorecon -R /vendor/overlay/KoackpitVolume 2>&1; sync; " +
                "mount -o ro,remount /vendor 2>&1; ls -la /vendor/overlay/KoackpitVolume 2>&1", 30_000)
            if (!cp.contains("KoackpitVolume.apk")) {
                RootAccess.run(app, "mount -o ro,remount /vendor", 10_000)
                prefs(app).edit().putBoolean("volBarWanted", false).apply()
                say(app, "copie impossible : ${cp.trim().take(160)}"); return
            }
            WakeLog.add(app, "Barre de volume : couche copiée dans la partie système : ${cp.trim().replace("\n", " | ").take(300)}")
            say(app, "couche installée. Redémarre l'autoradio : la barre sera masquée automatiquement au démarrage.")
            return
        }
        enable(app)
    }

    /** Au démarrage de Koackpit : finit le travail si la pastille a été choisie et que la couche est là. */
    fun resume(ctx: Context) {
        val app = ctx.applicationContext
        if (!prefs(app).getBoolean("volBarWanted", false) || hidden(app) || busy) return
        busy = true
        Thread {
            try {
                // 18/12 16:13 : juste après le redémarrage, l'accès système n'était pas encore prêt
                // (IllegalStateException) : jusqu'à 8 essais espacés de 15 s
                for (i in 1..8) {
                    Thread.sleep(if (i == 1) 20_000 else 15_000)
                    val l = runCatching { listed(app) }.getOrElse {
                        WakeLog.add(app, "Barre de volume : accès système pas prêt (essai $i : ${it.javaClass.simpleName} ${it.message.orEmpty()})"); null
                    } ?: continue
                    if (l.contains(PKG)) { enable(app); return@Thread }
                    WakeLog.add(app, "Barre de volume : couche pas encore vue par Android (${l.trim().take(80)})"); return@Thread
                }
            } catch (e: Exception) { say(app, "erreur (${e.javaClass.simpleName} ${e.message.orEmpty()})") } finally { busy = false }
        }.start()
    }

    private fun enable(app: Context) {
        val en = RootAccess.run(app, "cmd overlay enable $PKG 2>&1; cmd overlay list 2>&1 | grep '$PKG'", 20_000)
        if (!en.contains("[x] $PKG")) { say(app, "activation refusée : ${en.trim().take(160)}. Rien n'a été changé."); return }
        say(app, "relance de l'interface système…")
        if (!restartSystemUi(app)) {
            // Sécurité : l'interface système n'est pas revenue normalement → on retire la couche
            RootAccess.run(app, "cmd overlay disable $PKG", 20_000); restartSystemUi(app)
            prefs(app).edit().putBoolean("volBarWanted", false).apply()
            say(app, "l'interface système n'est pas repartie normalement : couche retirée, barre d'origine rendue")
            return
        }
        prefs(app).edit().putBoolean("volBarHidden", true).apply()
        say(app, "masquée (pastille Koackpit à la place)")
    }

    private fun showBar(app: Context) {
        say(app, "retour de la barre d'origine…")
        RootAccess.run(app, "cmd overlay disable $PKG 2>&1", 20_000)
        prefs(app).edit().putBoolean("volBarHidden", false).putBoolean("volBarWanted", false).apply()
        restartSystemUi(app)
        say(app, "barre d'origine affichée")
    }
}
