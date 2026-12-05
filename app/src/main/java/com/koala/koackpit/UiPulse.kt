package com.koala.koackpit

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay

/**
 * Pouls de l'accueil (05/12) : au réveil, l'accueil restait figé sur son image d'avant la coupure (heure,
 * « non connecté ») pendant ~1 min, alors que Koackpit tournait et réagissait aux appuis. La mesure des images
 * (0.20.20) ne le voyait pas : l'écran était bien redessiné, mais avec un contenu qui ne se mettait plus à jour.
 * Ici : un petit compteur avance toutes les 2 s ; tant que l'accueil se met à jour, l'heure du dernier passage
 * avance aussi. Le service vérifie chaque seconde (voir [check]).
 */
object UiPulse {
    @Volatile var lastCompose = 0L
    private var lastRecover = 0L

    @Composable
    fun Beat() {
        val n = remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(2000); n.intValue++ } }
        val v = n.intValue
        SideEffect { if (v >= 0) lastCompose = SystemClock.uptimeMillis() }
    }

    /**
     * Accueil au premier plan, écran allumé, mais plus mis à jour depuis 8 s : on le note et on le relance
     * (au plus une fois par minute). La relance redessine tout avec l'état réel (heure, connexions).
     */
    fun check(c: android.content.Context, interactive: Boolean) {
        if (!interactive || !MainActivity.started || lastCompose == 0L) return
        val now = SystemClock.uptimeMillis()
        val stale = now - lastCompose
        if (stale < 8000 || now - lastRecover < 60_000) return
        lastRecover = now
        WakeLog.add(c, "Accueil figé : plus mis à jour depuis ${stale / 1000} s (actif=${MainActivity.visible}) → relancé")
        val a = MainActivity.current?.get() ?: return
        a.runOnUiThread { runCatching { a.recreate() } }
    }
}
