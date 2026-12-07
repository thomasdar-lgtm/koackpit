package com.koala.koackpit

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * Batterie pendant l'arrêt (07/12) : à la coupure du contact, on garde l'heure et la tension ; au démarrage
 * suivant, la première tension lue moteur arrêté donne ce que la batterie a perdu et en combien de temps.
 * Affiché sur la carte Batterie de la page Voiture et noté au journal.
 */
object BatteryWatch {
    /** Dernier arrêt mesuré : durée (ms), tension à la coupure, tension au redémarrage. */
    data class Rest(val ms: Long, val from: Float, val to: Float)
    val last = mutableStateOf<Rest?>(null)

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)

    fun load(c: Context) {
        if (last.value != null) return
        val p = prefs(c)
        if (p.contains("battRestMs")) last.value = Rest(p.getLong("battRestMs", 0), p.getFloat("battRestFrom", 0f), p.getFloat("battRestTo", 0f))
    }

    /** Coupure du contact : heure et tension (moteur arrêté, sinon la tension de charge fausserait tout). */
    fun onAccOff(c: Context) {
        val inf = CanBus.info.value ?: return
        prefs(c).edit().putLong("battOffAt", System.currentTimeMillis()).putFloat("battOffV", inf.battery).apply()
    }

    /** Démarrage : attend une nouvelle trame (pas celle d'avant la veille), moteur arrêté, jusqu'à 60 s. */
    fun onAccOn(c: Context) {
        val app = c.applicationContext
        val p = prefs(app)
        val offAt = p.getLong("battOffAt", 0L)
        val offV = p.getFloat("battOffV", 0f)
        if (offAt == 0L || offV <= 0f) return
        p.edit().remove("battOffAt").apply()
        val before = CanBus.info.value
        Thread {
            val end = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end) {
                Thread.sleep(1000)
                val i = CanBus.info.value ?: continue
                if (i === before) continue
                if (i.rpm > 0 || i.battery > 13.3f) {
                    WakeLog.add(app, "Batterie après l'arrêt : non mesurée (moteur démarré avant la première mesure)"); return@Thread
                }
                if (i.battery < 9f) continue
                val r = Rest(System.currentTimeMillis() - offAt, offV, i.battery)
                p.edit().putLong("battRestMs", r.ms).putFloat("battRestFrom", r.from).putFloat("battRestTo", r.to).apply()
                last.value = r
                WakeLog.add(app, "Batterie après ${duration(r.ms)} d'arrêt : ${"%.2f".format(r.from)} V → ${"%.2f".format(r.to)} V (${"%+.2f".format(r.to - r.from)} V)")
                return@Thread
            }
        }.start()
    }

    fun duration(ms: Long): String {
        val m = ms / 60_000; val h = m / 60; val d = h / 24
        return when { d > 0 -> "$d j ${h % 24} h"; h > 0 -> "$h h ${m % 60} min"; else -> "$m min" }
    }
}
