package com.koala.koackpit

import android.content.Context
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Musique « en lecture » mais aucun son (07/12) : après un vocal (11:43) puis après le bip d'une notification
 * du téléphone (11:45:19), Deezer continuait de jouer mais il ne sortait plus rien de l'autoradio : la mesure
 * du son de l'autoradio est tombée au silence total (−98 dB) 1,4 s après le bip. Revenir au début du titre ou
 * passer au suivant rendait le son.
 * Ici : toutes les 4 s pendant la lecture Bluetooth (hors appel), on regarde depuis quand l'autoradio n'a plus
 * rien joué (relevé de puissance du son du système). Plus de 6 s de silence total alors que le téléphone dit
 * « lecture » → on renvoie Deezer à sa position actuelle, ce qui relance son son. Une fois toutes les 30 s au plus.
 */
object SilenceWatch {
    @Volatile private var busy = false
    @Volatile private var lastCheck = 0L
    private var lastFix = 0L
    private var fixes = 0
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun tick(c: Context) {
        val now = SystemClock.elapsedRealtime()
        if (busy || now - lastCheck < 4000) return
        lastCheck = now
        if (!PhoneLink.connected.value || !PhoneLink.playing.value) return
        busy = true
        val app = c.applicationContext
        Thread {
            try { check(app) } catch (_: Exception) {} finally { busy = false }
        }.start()
    }

    /** Par l'outil résident (léger, sans rouvrir l'accès système toutes les 4 s). Lignes : heure, dernière mesure. */
    private fun power(app: Context): List<String>? {
        val r = RootWindows.query(app, "power") ?: run { lastCheck = SystemClock.elapsedRealtime() + 56_000; return null }
        if (!r.startsWith("OK|")) return null
        return r.split('|').drop(1).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun check(app: Context) {
        if (CarLink.hfpState() != 3) return                     // en appel / vocal / déconnecté
        val lines = power(app) ?: return
        if (lines.size < 2) return
        val nowT = runCatching { fmt.parse(lines[0])!!.time }.getOrNull() ?: return
        val last = lines.last()
        val lastT = runCatching { fmt.parse(last.substringBefore(": ").trim())!!.time }.getOrNull() ?: return
        val values = last.substringAfter(": ").replace("]", " ").split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
        val silentFor = nowT - lastT
        // Silence total : la mesure s'arrête sur une valeur très basse et plus rien n'est noté depuis
        if (silentFor < 6000 || (values.lastOrNull() ?: 0.0) > -80.0) return
        if (!PhoneLink.playing.value || CarLink.hfpState() != 3) return
        val t = SystemClock.elapsedRealtime()
        if (t - lastFix < 30_000) return
        lastFix = t; fixes++
        val pos = PhoneLink.positionMs(true)
        WakeLog.add(app, "Son : lecture en cours mais silence total depuis ${silentFor / 1000} s → Deezer renvoyé à sa position (${(pos ?: 0) / 1000} s)")
        if (pos != null) PhoneLink.command("seek", ms = pos, tries = 2)
        // Vérification 8 s après
        Thread.sleep(8000)
        val again = power(app) ?: return
        val back = runCatching {
            val n = fmt.parse(again[0])!!.time; val l = fmt.parse(again.last().substringBefore(": ").trim())!!.time
            n - l < 3000
        }.getOrDefault(false)
        WakeLog.add(app, if (back) "Son : revenu après le renvoi à la position" else "Son : toujours silencieux après le renvoi à la position")
    }
}
