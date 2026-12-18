package com.koala.koackpit

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.os.Handler
import android.os.Looper

/**
 * Réglage du son par Android, sur la sortie générale de l'autoradio (là où arrive la musique Bluetooth).
 * Historique des essais (05/12) : l'égaliseur simple rendait le son « étouffé » ; le traitement dynamique avec
 * limiteur (essai 1, basses +6 dB) a été validé. Les aigus +6 dB (essai 2) étaient désagréables : les tweeters
 * d'origine sont de mauvaise qualité, d'où les aigus adoucis par défaut.
 * Écran « Son » : basses / médiums / aigus de −6 à +6 dB, préréglages, renfort des basses à faible volume.
 * Limiteur toujours actif juste sous le maximum : pas de saturation.
 */
object SoundFx {
    /** Réglage du son : basses, médiums, aigus en dB, renfort des basses à faible volume. */
    data class Tone(val bass: Int, val mid: Int, val treble: Int, val loud: Boolean)
    val presets = listOf(
        "Neutre" to Tone(0, 0, 0, false),
        "Basses" to Tone(6, 0, -2, true),      // l'essai 1 validé le 05/12, aigus adoucis (tweeters d'origine)
        "Voix" to Tone(-2, 3, 0, false),
    )

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)
    fun tone(c: Context) = prefs(c).run { Tone(getInt("sonB", 6), getInt("sonM", 0), getInt("sonA", -2), getBoolean("sonL", true)) }
    fun setTone(c: Context, t: Tone) {
        prefs(c).edit().putInt("sonB", t.bass).putInt("sonM", t.mid).putInt("sonA", t.treble).putBoolean("sonL", t.loud).apply()
        apply(c)
    }

    private var dp: DynamicsProcessing? = null
    private var applied: Pair<Tone, Float>? = null
    private var logged = false
    private var observing = false

    // Bandes de l'égaliseur (fréquence haute de chaque bande, Hz) et part de chaque curseur
    private val cut = floatArrayOf(150f, 400f, 2500f, 6000f, 20000f)

    private fun gains(t: Tone, extraBass: Float) = floatArrayOf(
        t.bass + extraBass, t.bass / 2f + extraBass / 2f, t.mid.toFloat(), t.treble / 2f, t.treble.toFloat(),
    )

    /** Renfort à faible volume : jusqu'à +4 dB de basses sous 40 % du volume, rien au-dessus. */
    private fun loudBoost(c: Context, t: Tone): Float {
        if (!t.loud) return 0f
        val am = c.getSystemService(AudioManager::class.java) ?: return 0f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val r = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        // Par pas de 1 dB : moins de changements de réglage quand le volume bouge
        return if (r >= 0.4f) 0f else Math.round((0.4f - r) / 0.4f * 4f).toFloat()
    }

    private fun build(): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, cut.size, false, 0, false, 0, true,
        ).build()
        val d = DynamicsProcessing(0, 0, cfg)
        // Limiteur de secours seulement (la marge d'entrée évite déjà la saturation) : réaction plus douce
        // qu'avant (5 ms / 300 ms), un limiteur rapide déforme les basses
        d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 5f, 300f, 10f, -1f, 0f))
        return d
    }

    /** Applique le réglage (à l'ouverture, à chaque changement, au changement de volume, et toutes les 60 s). */
    @Synchronized fun apply(c: Context) {
        val app = c.applicationContext
        watchVolume(app)
        val t = tone(app)
        val extra = loudBoost(app, t)
        // Neutre = AUCUN traitement (08/12 : plus de son à droite ; le son sans Koackpit doit pouvoir être comparé)
        if (t.bass == 0 && t.mid == 0 && t.treble == 0 && extra == 0f) {
            if (dp != null) { release(); WakeLog.add(app, "Son : Neutre → traitement du son retiré") }
            return
        }
        if (dp == null) {
            dp = runCatching { build() }
                .onFailure { if (!logged) { logged = true; WakeLog.add(app, "Son : réglage refusé par Android (${it.javaClass.simpleName} ${it.message.orEmpty()})") } }
                .getOrNull() ?: return
            applied = null
        }
        if (applied == t to extra) return
        val d = dp ?: return
        runCatching {
            val g = gains(t, extra)
            for (i in cut.indices) d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cut[i], g[i]))
            // 13/12 : basses renforcées → « saturé, ça grésille ». Les +6 dB (jusqu'à +10 avec le volume bas)
            // dépassaient le maximum et le limiteur écrasait le son en permanence. On baisse donc d'abord tout le
            // son d'autant que le plus fort renfort : les basses ressortent sans jamais dépasser. Le son général
            // est un peu moins fort, à compenser avec le volume.
            d.setInputGainAllChannelsTo(-(g.maxOrNull() ?: 0f).coerceAtLeast(0f))
            d.enabled = true
            applied = t to extra
        }.onFailure {
            // 18/12 13:48:23 : refus passager juste après un vocal ; le traitement était alors retiré puis remis
            // 23 s plus tard (le son « baissait d'un coup »). On le garde et on réessaie au prochain passage.
            WakeLog.add(app, "Son : réglage non appliqué (${it.javaClass.simpleName} ${it.message.orEmpty()}), nouvel essai plus tard"); return
        }
        WakeLog.add(app, "Son : basses ${t.bass}, médiums ${t.mid}, aigus ${t.treble} dB, marge ${(gains(t, extra).maxOrNull() ?: 0f).coerceAtLeast(0f)} dB" +
            if (extra > 0f) " (+$extra dB de basses, volume bas)" else "")
    }

    /** Volume changé : le renfort des basses à faible volume suit tout de suite. */
    private fun watchVolume(app: Context) {
        if (observing) return
        observing = true
        runCatching {
            app.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { runCatching { apply(app) } }
                })
        }
    }

    @Synchronized fun release() {
        runCatching { dp?.release() }
        dp = null; applied = null
    }
}
