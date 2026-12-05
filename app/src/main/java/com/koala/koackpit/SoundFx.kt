package com.koala.koackpit

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer

/**
 * ESSAI du traitement du son par Android.
 * 1er essai (0.20.33) : égaliseur +15 dB + renfort de basses, posés à la fois sur la sortie générale et sur la
 * piste Bluetooth → son presque coupé (05/12) : le traitement est donc bien appliqué, mais cette combinaison
 * écrase le son. 2e essai (0.20.36) : un seul traitement doux (+6 dB dans les basses) à la fois, pour savoir
 * lequel marche proprement :
 *  1 = égaliseur Android sur la piste Bluetooth ;
 *  2 = traitement dynamique (égaliseur précis + limiteur) sur la piste Bluetooth ;
 *  3 = égaliseur Android sur la sortie générale.
 * Chaque tentative est notée au journal (accepté / refusé et pourquoi).
 */
object SoundFx {
    private var fx: AudioEffect? = null
    private var fxSession = -1
    private var fxMode = 0
    @Volatile private var checking = false

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)
    fun mode(c: Context) = prefs(c).getInt("soundTestMode", 0)
    fun setMode(c: Context, m: Int) {
        prefs(c).edit().putInt("soundTestMode", m).putBoolean("soundTest", false).apply()
        WakeLog.add(c, "Test son : essai ${if (m == 0) "désactivé" else "n°$m"}")
        release()
        if (m != 0) apply(c)
    }

    private fun mildEq(eq: Equalizer) {
        val (min, max) = eq.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
        for (b in 0 until eq.numberOfBands) {
            val hz = eq.getCenterFreq(b.toShort()) / 1000
            val mb = when { hz < 150 -> 600; hz < 400 -> 300; else -> 0 }.coerceIn(min, max)   // millibels : +6 / +3 dB
            eq.setBandLevel(b.toShort(), mb.toShort())
        }
        eq.enabled = true
    }

    private fun dynamics(session: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, 4, false, 0, false, 0, true,
        ).build()
        val dp = DynamicsProcessing(0, session, cfg)
        val bands = listOf(120f to 6f, 400f to 3f, 4000f to 0f, 20000f to 0f)
        for ((i, b) in bands.withIndex()) dp.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, b.first, b.second))
        // Limiteur juste sous le maximum : évite la saturation causée par les basses ajoutées
        dp.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -3f, 0f))
        dp.enabled = true
        return dp
    }

    private fun make(c: Context, m: Int, session: Int) {
        val where = if (session == 0) "la sortie générale" else "la piste Bluetooth (session $session)"
        val what = if (m == 2) "traitement dynamique" else "égaliseur"
        fx = runCatching<AudioEffect> { if (m == 2) dynamics(session) else Equalizer(1000, session).also { mildEq(it) } }
            .onSuccess { WakeLog.add(c, "Test son n°$m : $what sur $where accepté") }
            .onFailure { WakeLog.add(c, "Test son n°$m : $what sur $where refusé (${it.javaClass.simpleName} ${it.message.orEmpty()})") }
            .getOrNull()
        fxSession = session; fxMode = m
    }

    /** À l'activation, puis toutes les 60 s par le service (la piste Bluetooth change à chaque reconnexion). */
    fun apply(c: Context) {
        val app = c.applicationContext
        // Ancien réglage du 1er essai : on ne le réapplique plus
        if (prefs(app).getBoolean("soundTest", false)) prefs(app).edit().putBoolean("soundTest", false).apply()
        val m = mode(app)
        if (m == 0) { release(); return }
        if (m == 3) { if (fx == null || fxMode != 3) { release(); make(app, 3, 0) }; return }
        if (checking) return
        checking = true
        Thread {
            try {
                val s = blinkSession(app)
                if (s > 0 && (s != fxSession || fxMode != m)) android.os.Handler(android.os.Looper.getMainLooper()).post {
                    release(); make(app, m, s)
                } else if (s <= 0 && fx == null) WakeLog.add(app, "Test son n°$m : piste Bluetooth introuvable (musique arrêtée ?)")
            } finally { checking = false }
        }.start()
    }

    /** Numéro de session de la piste du module Bluetooth « blink », lu dans l'état du mélangeur d'Android. */
    private fun blinkSession(c: Context): Int {
        val out = runCatching {
            RootAccess.run(c, "p=\$(pidof blink); dumpsys media.audio_flinger 2>/dev/null | grep -E \"^ +[0-9]+ +yes +\$p \" | head -n 1", 15_000)
        }.getOrDefault("")
        return out.trim().split(Regex("\\s+")).getOrNull(3)?.toIntOrNull() ?: -1
    }

    fun release() {
        runCatching { fx?.release() }
        fx = null; fxSession = -1; fxMode = 0
    }
}
