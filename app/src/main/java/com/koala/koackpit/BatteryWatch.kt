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
    /** [charging] : à la coupure, le moteur tournait encore (tension de charge, pas celle de la batterie). */
    data class Rest(val ms: Long, val from: Float, val to: Float, val charging: Boolean = false)
    val last = mutableStateOf<Rest?>(null)

    private fun prefs(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE)

    fun load(c: Context) {
        if (last.value != null) return
        val p = prefs(c)
        if (p.contains("battRestMs")) last.value = Rest(p.getLong("battRestMs", 0), p.getFloat("battRestFrom", 0f), p.getFloat("battRestTo", 0f),
            p.getBoolean("battRestChg", p.getFloat("battRestFrom", 0f) > 13f))
    }

    /** Coupure du contact : heure et tension (moteur arrêté, sinon la tension de charge fausserait tout). */
    fun onAccOff(c: Context) {
        val inf = CanBus.info.value ?: return
        // 13/12 : la coupure suit souvent un trajet → 14 V de l'alternateur, et l'écart affiché était faux
        val chg = inf.rpm > 0 || inf.battery > 13f
        prefs(c).edit().putLong("battOffAt", System.currentTimeMillis()).putFloat("battOffV", inf.battery).putBoolean("battOffChg", chg).apply()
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
                val r = Rest(System.currentTimeMillis() - offAt, offV, i.battery, p.getBoolean("battOffChg", offV > 13f))
                p.edit().putLong("battRestMs", r.ms).putFloat("battRestFrom", r.from).putFloat("battRestTo", r.to).putBoolean("battRestChg", r.charging).apply()
                last.value = r
                WakeLog.add(app, "Batterie au démarrage après ${duration(r.ms)} d'arrêt : ${"%.2f".format(r.to)} V (${label(r.to)})" +
                    if (r.charging) ", coupure juste après un trajet (${"%.2f".format(r.from)} V, tension de charge)" else ", coupure à ${"%.2f".format(r.from)} V (${"%+.2f".format(r.to - r.from)} V)")
                return@Thread
            }
        }.start()
    }

    fun duration(ms: Long): String {
        val m = ms / 60_000; val h = m / 60; val d = h / 24
        return when { d > 0 -> "$d j ${h % 24} h"; h > 0 -> "$h h ${m % 60} min"; else -> "$m min" }
    }

    /** Repère de la tension lue au démarrage (contact mis, moteur arrêté : un peu plus basse qu'au repos). */
    fun label(v: Float) = when { v >= 12.3f -> "bonne"; v >= 12.0f -> "faible"; else -> "à recharger" }
}
