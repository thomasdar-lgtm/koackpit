package com.koala.koackpit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper

/**
 * Barre de volume d'origine (15/12) : elle s'affiche en travers de tout l'écran quand on tourne le volume.
 * Avant de pouvoir la retirer, il faut savoir QUI la dessine (Android lui-même ou l'appli de l'autoradio) :
 * aux 3 premiers changements de volume après chaque démarrage, la liste des fenêtres affichées est notée.
 */
object VolumeProbe {
    private var started = false
    private var probes = 0

    fun start(c: Context) {
        if (started) return
        started = true
        val app = c.applicationContext
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, i: Intent) {
                    if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != android.media.AudioManager.STREAM_MUSIC) return
                    // Barre d'origine masquée : pastille Koackpit à la place
                    if (VolumeBar.hidden(app)) runCatching {
                        val am = app.getSystemService(android.media.AudioManager::class.java)
                        VolumeOverlay.show(app, i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)),
                            am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC))
                    }
                    if (probes >= 3) return
                    probes++
                    val v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                    Handler(Looper.getMainLooper()).postDelayed({
                        Thread {
                            val r = runCatching {
                                RootAccess.run(app, "dumpsys window windows 2>&1 | grep -E 'Window #[0-9]+|mOwnerUid|package=' | head -n 40", 20_000)
                            }.getOrElse { "indisponible : ${it.message}" }
                            WakeLog.add(app, "Volume $v : fenêtres affichées : " +
                                r.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" | ").take(3000))
                        }.start()
                    }, 400)
                }
            }, IntentFilter("android.media.VOLUME_CHANGED_ACTION"))
        }
    }
}
