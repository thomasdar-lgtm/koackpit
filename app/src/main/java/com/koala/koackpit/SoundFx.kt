package com.koala.koackpit

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

/**
 * ESSAI du traitement du son par Android (05/12). La musique Bluetooth passe par le mélangeur d'Android
 * (diagnostic : piste du module « blink », 44,1 kHz), donc ses effets peuvent s'y appliquer, si le fabricant ne
 * les bloque pas. L'essai : un gros renfort de basses, impossible à rater, posé à deux endroits :
 * - sur la sortie générale (session 0) ;
 * - sur la piste du module Bluetooth (son numéro change à chaque reconnexion : relu toutes les 10 s).
 * Chaque tentative est notée au journal (accepté / refusé et pourquoi).
 */
object SoundFx {
    private var eq0: Equalizer? = null
    private var bb0: BassBoost? = null
    private var eqBt: Equalizer? = null
    private var bbBt: BassBoost? = null
    private var btSession = -1
    @Volatile private var checking = false

    fun enabled(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE).getBoolean("soundTest", false)
    fun setEnabled(c: Context, on: Boolean) {
        c.getSharedPreferences("koackpit", Context.MODE_PRIVATE).edit().putBoolean("soundTest", on).apply()
        WakeLog.add(c, "Test son : ${if (on) "activé" else "désactivé"}")
        if (on) apply(c) else release(c)
    }

    /** Renfort de basses maximal : basses au plus haut, bas-médiums à moitié, le reste à plat. */
    private fun strongBass(eq: Equalizer) {
        val (min, max) = eq.bandLevelRange.let { it[0] to it[1] }
        for (b in 0 until eq.numberOfBands) {
            val hz = eq.getCenterFreq(b.toShort()) / 1000
            val level = when { hz < 150 -> max.toInt(); hz < 400 -> max / 2; else -> 0 }.coerceIn(min.toInt(), max.toInt())
            eq.setBandLevel(b.toShort(), level.toShort())
        }
        eq.enabled = true
    }

    private fun make(c: Context, session: Int, where: String): Pair<Equalizer?, BassBoost?> {
        val eq = runCatching { Equalizer(1000, session).also { strongBass(it) } }
            .onSuccess { WakeLog.add(c, "Test son : égaliseur sur $where accepté (${it.numberOfBands} bandes)") }
            .onFailure { WakeLog.add(c, "Test son : égaliseur sur $where refusé (${it.javaClass.simpleName} ${it.message.orEmpty()})") }
            .getOrNull()
        val bb = runCatching { BassBoost(1000, session).also { b -> if (b.strengthSupported) b.setStrength(1000); b.enabled = true } }
            .onSuccess { WakeLog.add(c, "Test son : renfort de basses sur $where accepté") }
            .onFailure { WakeLog.add(c, "Test son : renfort de basses sur $where refusé (${it.javaClass.simpleName} ${it.message.orEmpty()})") }
            .getOrNull()
        return eq to bb
    }

    /** Appelé à l'activation et toutes les 10 s par le service tant que l'essai est actif. */
    fun apply(c: Context) {
        val app = c.applicationContext
        if (!enabled(app)) return
        if (eq0 == null && bb0 == null) make(app, 0, "la sortie générale").let { eq0 = it.first; bb0 = it.second }
        if (checking) return
        checking = true
        Thread {
            try {
                val s = blinkSession(app)
                if (s > 0 && s != btSession) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        runCatching { eqBt?.release(); bbBt?.release() }
                        make(app, s, "la piste Bluetooth (session $s)").let { eqBt = it.first; bbBt = it.second }
                        btSession = s
                    }
                }
            } finally { checking = false }
        }.start()
    }

    /** Numéro de session de la piste du module Bluetooth « blink », lu dans l'état du mélangeur d'Android. */
    private fun blinkSession(c: Context): Int {
        val out = runCatching {
            RootAccess.run(c, "p=\$(pidof blink); dumpsys media.audio_flinger 2>/dev/null | grep -E \"^ +[0-9]+ +yes +\$p \" | head -n 1", 15_000)
        }.getOrDefault("")
        // Ligne de piste : « 0 yes 7379 57 A … » → la 4e colonne est la session
        return out.trim().split(Regex("\\s+")).getOrNull(3)?.toIntOrNull() ?: -1
    }

    fun release(c: Context) {
        runCatching { eq0?.release(); bb0?.release(); eqBt?.release(); bbBt?.release() }
        eq0 = null; bb0 = null; eqBt = null; bbBt = null; btSession = -1
    }
}
