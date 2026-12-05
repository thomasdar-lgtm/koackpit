package com.koala.koackpit

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer

/**
 * ESSAI du traitement du son par Android.
 * 1er essai (0.20.33) : égaliseur +15 dB + renfort de basses, à deux endroits → son presque coupé.
 * 2e essai (0.20.36) : seul l'égaliseur sur la sortie générale (n°3) a pris effet, son « plus lourd, étouffé » ;
 * les n°1 et 2 n'ont jamais trouvé la piste Bluetooth (05/12) : ils n'ont rien fait.
 * 3e essai (0.20.38), tout sur la sortie générale, qui marche :
 *  1 = traitement dynamique (égaliseur précis + limiteur), basses +6 dB ;
 *  2 = égaliseur Android, aigus +6 dB (contrôle : le son doit devenir plus clair, pas plus étouffé) ;
 *  3 = égaliseur Android, basses +6 dB (comme avant).
 * Chaque tentative est notée au journal (accepté / refusé et pourquoi).
 */
object SoundFx {
    /** Réglage du son (écran « Son ») : basses, médiums, aigus en dB, renfort des basses à faible volume. */
    data class Tone(val bass: Int, val mid: Int, val treble: Int, val loud: Boolean)
    val presets = listOf(
        "Neutre" to Tone(0, 0, 0, false),
        "Basses" to Tone(6, 0, -2, true),      // l'essai 1 validé le 05/12, aigus adoucis (tweeters d'origine)
        "Voix" to Tone(-2, 3, 0, false),
    )
    fun tone(c: Context) = prefs(c).run { Tone(getInt("sonB", 6), getInt("sonM", 0), getInt("sonA", -2), getBoolean("sonL", true)) }
    fun setTone(c: Context, t: Tone) = prefs(c).edit().putInt("sonB", t.bass).putInt("sonM", t.mid).putInt("sonA", t.treble).putBoolean("sonL", t.loud).apply()

    private var fx: AudioEffect? = null
    private var fxSession = -1
    private var fxMode = 0

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)
    fun mode(c: Context) = prefs(c).getInt("soundTestMode", 0)
    fun setMode(c: Context, m: Int) {
        prefs(c).edit().putInt("soundTestMode", m).putBoolean("soundTest", false).apply()
        WakeLog.add(c, "Test son : essai ${if (m == 0) "désactivé" else "n°$m"}")
        release()
        if (m != 0) apply(c)
    }

    private fun mildEq(eq: Equalizer, treble: Boolean) {
        val (min, max) = eq.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
        for (b in 0 until eq.numberOfBands) {
            val hz = eq.getCenterFreq(b.toShort()) / 1000
            val mb = if (treble) when { hz > 6000 -> 600; hz > 2500 -> 400; else -> 0 }
                     else when { hz < 150 -> 600; hz < 400 -> 300; else -> 0 }   // millibels : +6 / +3 dB
            eq.setBandLevel(b.toShort(), mb.coerceIn(min, max).toShort())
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
        val what = when (m) { 1 -> "traitement dynamique (basses)"; 2 -> "égaliseur (aigus)"; else -> "égaliseur (basses)" }
        fx = runCatching<AudioEffect> { if (m == 1) dynamics(session) else Equalizer(1000, session).also { mildEq(it, m == 2) } }
            .onSuccess { WakeLog.add(c, "Test son n°$m : $what sur la sortie générale accepté") }
            .onFailure { WakeLog.add(c, "Test son n°$m : $what refusé (${it.javaClass.simpleName} ${it.message.orEmpty()})") }
            .getOrNull()
        fxSession = session; fxMode = m
    }

    /** À l'activation, puis toutes les 60 s par le service (recréé s'il a disparu). */
    fun apply(c: Context) {
        val app = c.applicationContext
        if (prefs(app).getBoolean("soundTest", false)) prefs(app).edit().putBoolean("soundTest", false).apply()
        val m = mode(app)
        if (m == 0) { release(); return }
        if (fx == null || fxMode != m) { release(); make(app, m, 0) }
    }

    fun release() {
        runCatching { fx?.release() }
        fx = null; fxSession = -1; fxMode = 0
    }
}
