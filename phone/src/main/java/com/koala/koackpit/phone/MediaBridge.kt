package com.koala.koackpit.phone

import android.content.ComponentName
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Lit le lecteur en cours sur le téléphone (Deezer, Spotify…) et le met à disposition de Koackpit.
 *
 * Koackpit (sur l'autoradio, connecté au partage de connexion du téléphone) interroge ce petit serveur :
 *   GET /state → {"title","artist","album","app","playing","art","pos","dur"}   (art = empreinte de la pochette,
 *                pos = position dans le morceau en ms au moment de la réponse, dur = durée en ms)
 *   GET /art   → pochette en JPEG
 *   GET /notifs?since=N → messages et appels manqués reçus depuis N (numéro croissant)
 *   GET /cmd?a=toggle|play|pause|next|prev|seek&ms=… → commande du lecteur en cours
 * /state donne aussi la batterie du téléphone et sa position GPS.
 * Rien n'est envoyé ailleurs : seul l'autoradio, connecté au partage de connexion, interroge ce serveur.
 */
class MediaBridge : NotificationListenerService() {
    companion object {
        const val PORT = 47800
        @Volatile var running = false
        @Volatile var lastClient = 0L          // dernière visite de l'autoradio (pour l'écran d'état)
        @Volatile var lastClientIp = ""
        @Volatile var title = ""; @Volatile var artist = ""; @Volatile var album = ""; @Volatile var app = ""
        @Volatile var playing = false
        @Volatile var art: ByteArray? = null
        @Volatile var artId = ""
        // Position de lecture (pour les paroles synchronisées sur l'autoradio)
        @Volatile var pos = 0L; @Volatile var posAt = 0L; @Volatile var speed = 1f; @Volatile var dur = 0L

        // Notifications utiles en voiture (messages, appels manqués) : les 20 dernières
        data class Notif(val seq: Int, val app: String, val appName: String, val title: String, val text: String, val kind: String, val time: Long)
        val notifs = java.util.concurrent.CopyOnWriteArrayList<Notif>()
        @Volatile var notifSeq = 0
        // Position GPS du téléphone
        @Volatile var loc: android.location.Location? = null

        /** Position actuelle en ms (Android donne la position au dernier changement + l'heure de ce changement). */
        fun positionNow(): Long {
            if (posAt <= 0L) return pos
            val p = if (playing) pos + ((android.os.SystemClock.elapsedRealtime() - posAt) * speed).toLong() else pos
            return if (dur > 0) p.coerceIn(0, dur) else maxOf(0, p)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var msm: MediaSessionManager? = null
    private var current: MediaController? = null
    private var server: ServerSocket? = null

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = read()
        override fun onPlaybackStateChanged(state: PlaybackState?) = read()
        override fun onSessionDestroyed() = pick()
    }

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { pick() }

    private val locListener = object : android.location.LocationListener {
        override fun onLocationChanged(l: android.location.Location) { loc = l }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @Volatile private var locStarted = false
    @Volatile private var lastVisit = 0L

    /**
     * GPS du téléphone : allumé seulement quand l'autoradio est là (il vient chercher l'état chaque seconde) et
     * éteint 1 min après sa dernière visite. Avant la 1.11, il restait allumé en permanence dès le démarrage du
     * service, même loin de la voiture (accès à la position en continu, batterie).
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locStarted) return
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        locStarted = true
        runCatching {
            getSystemService(android.location.LocationManager::class.java)
                .requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
        }
        RadioWatch.add("GPS allumé (autoradio connecté)")
        main.removeCallbacks(locIdle); main.postDelayed(locIdle, 30_000)
    }

    private fun stopLocation(why: String) {
        if (!locStarted) return
        runCatching { getSystemService(android.location.LocationManager::class.java).removeUpdates(locListener) }
        locStarted = false; loc = null
        RadioWatch.add("GPS éteint ($why)")
    }

    private val locIdle = object : Runnable {
        override fun run() {
            if (!locStarted) return
            if (android.os.SystemClock.elapsedRealtime() - lastVisit > 60_000) stopLocation("autoradio absent depuis 1 min")
            else main.postDelayed(this, 30_000)
        }
    }

    // ---- Notifications : messages et appels manqués ----
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        runCatching {
            val n = sbn.notification
            if (sbn.isOngoing || (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
            if (sbn.packageName == packageName) return
            val missed = n.category == "missed_call" ||
                (sbn.packageName.contains("dialer") || sbn.packageName.contains("telecom") || sbn.packageName.contains("incallui")) &&
                n.category != android.app.Notification.CATEGORY_CALL
            val msg = n.category == android.app.Notification.CATEGORY_MESSAGE
            if (!missed && !msg) return
            val ex = n.extras
            // Messages groupés (WhatsApp…) : le dernier message de la conversation
            val lines = ex.getParcelableArray(android.app.Notification.EXTRA_MESSAGES)
            val lastMsg = (lines?.lastOrNull() as? android.os.Bundle)
            val title = (ex.getCharSequence(android.app.Notification.EXTRA_CONVERSATION_TITLE)
                ?: ex.getCharSequence(android.app.Notification.EXTRA_TITLE))?.toString().orEmpty()
            val sender = lastMsg?.getCharSequence("sender")?.toString()
            val text = (lastMsg?.getCharSequence("text") ?: ex.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return
            val appName = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }
                .getOrDefault(sbn.packageName)
            val shownTitle = if (sender != null && sender != title && title.isNotEmpty()) "$sender · $title" else (sender ?: title)
            // Même message déjà reçu (Android renvoie souvent la notification mise à jour) : ignoré
            if (notifs.any { it.app == sbn.packageName && it.title == shownTitle && it.text == text }) return
            val seq = notifSeq + 1
            notifs.add(Notif(seq, sbn.packageName, appName, shownTitle, text.take(300), if (missed) "call" else "msg", System.currentTimeMillis()))
            while (notifs.size > 20) notifs.removeAt(0)
            notifSeq = seq
        }
    }

    private fun battery(): Pair<Int, Boolean> {
        val i = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return (if (level >= 0) level * 100 / scale else -1) to plugged
    }

    /**
     * Commande du lecteur. Constats du 18/11 : l'avance marche écran verrouillé, mais Deezer l'ignore parfois
     * téléphone déverrouillé ; l'envoyer à toutes ses sessions d'un coup empirait les choses (1.3).
     * Donc : d'abord la session suivie seule (comme en 1.2) ; si 1 s plus tard la position n'a pas bougé,
     * on essaie les autres sessions de la même appli, une par une.
     */
    /**
     * Vocal (1.18) : on COUPE LE SON de la musique du téléphone au lieu de mettre Deezer en pause. Une fois mis en
     * pause par Koackpit, Deezer refusait de repartir, puis repartait muet (05/12, 07/12) : ~20 s pour retrouver
     * la musique. Le 05/12 à 19:15, la pause n'était pas arrivée et la musique est revenue 1 s après le vocal.
     * Ici Deezer n'est jamais arrêté : seul le volume musique est coupé pendant le vocal, puis rendu.
     * Sécurité : le son est rendu tout seul après 5 min, ou si l'autoradio ne donne plus de nouvelles (30 s).
     */
    @Volatile private var mutedAt = 0L
    private var sawCall = false
    private var normalSince = 0L
    /**
     * 1.20 : le téléphone rend le son DE LUI-MÊME dès que son micro / la liaison d'appel est fermé depuis 2 s.
     * Le 15/12 à 18:07, Koackpit a été mis à jour pendant une dictée : il a oublié qu'il avait coupé le son et
     * ne l'a jamais rendu (rendu seulement par la sécurité, 18:09:35). On ne dépend plus de l'autoradio pour ça.
     */
    /**
     * 1.21 : 18/12, après une dictée la musique revenait d'abord « en fond, comme très loin », puis normale
     * quelques secondes après : le son était rendu alors que la liaison d'appel Bluetooth (qualité téléphone)
     * était encore ouverte, et la musique passait par elle. On attend maintenant qu'elle soit vraiment fermée
     * (mode normal ET plus de liaison d'appel) depuis 1 s, y compris quand l'autoradio demande de rendre le son.
     */
    private fun callAudio(am: android.media.AudioManager): Boolean {
        if (am.mode != android.media.AudioManager.MODE_NORMAL) return true
        @Suppress("DEPRECATION") if (am.isBluetoothScoOn) return true
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val d = runCatching { am.communicationDevice }.getOrNull()
            if (d != null && d.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true
        }
        return false
    }
    private val muteGuard = object : Runnable {
        override fun run() {
            if (mutedAt == 0L) return
            val now = android.os.SystemClock.elapsedRealtime()
            val am = getSystemService(android.media.AudioManager::class.java)
            if (callAudio(am)) { sawCall = true; normalSince = 0L }
            else if (normalSince == 0L) normalSince = now
            when {
                endAsked && normalSince > 0 && now - normalSince >= 1000 -> unmute("fin du vocal, liaison d'appel fermée depuis 1 s")
                // 1.22 : le 18/12 à 13:48:17, le téléphone avait fini 3 s avant que l'autoradio quitte son mode appel
                // (13:48:20) : rendue trop tôt, la musique arrivait « en fond, très loin » (l'autoradio l'atténue tant
                // qu'il est en appel). Le son est donc rendu sur l'ordre de l'autoradio ; le téléphone ne le rend
                // de lui-même que si l'ordre n'arrive pas 8 s après la fin vue de son côté.
                sawCall && normalSince > 0 && now - normalSince >= 8000 -> unmute("fin du vocal vue par le téléphone, sans nouvelles de l'autoradio")
                // Plafond : jamais plus de 6 s d'attente après la fin annoncée par l'autoradio
                endAsked && now - endAskedAt > 6000 -> unmute("6 s après la fin annoncée (liaison d'appel toujours vue ouverte)")
                !sawCall && !endAsked && now - mutedAt > 15_000 -> unmute("aucun vocal après 15 s")
                now - mutedAt > 300_000 -> unmute("sécurité : 5 min")
                now - lastVisit > 30_000 -> unmute("sécurité : autoradio absent")
                else -> main.postDelayed(this, 250)
            }
        }
    }
    @Volatile private var endAsked = false
    @Volatile private var endAskedAt = 0L
    private fun mute() {
        val am = getSystemService(android.media.AudioManager::class.java)
        runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, 0) }
            .onSuccess { RadioWatch.add("Vocal : son de la musique coupé (lecture continue)") }
            .onFailure { RadioWatch.add("Vocal : coupure du son refusée (${it.javaClass.simpleName})") }
        mutedAt = android.os.SystemClock.elapsedRealtime(); sawCall = false; normalSince = 0L; endAsked = false
        main.removeCallbacks(muteGuard); main.postDelayed(muteGuard, 250)
    }
    private fun unmute(why: String) {
        val was = mutedAt != 0L
        val am = getSystemService(android.media.AudioManager::class.java)
        runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, 0) }
        mutedAt = 0L; endAsked = false; main.removeCallbacks(muteGuard)
        // Ordre de l'autoradio arrivé après que le téléphone a déjà rendu le son : rien à noter
        if (was) RadioWatch.add("Vocal : son de la musique rendu ($why)")
    }

    /**
     * 1.23 : bouton lecture de Koackpit alors que la dernière appli du téléphone n'est pas Deezer (22/12 : ElevenLabs
     * repartait au lieu de la musique). Un « lecture » Bluetooth va toujours à la dernière appli qui a joué : on
     * envoie donc l'appui « lecture » directement au lecteur de Deezer, puis, s'il n'a pas démarré 1,5 s après,
     * sa commande lecture. Deezer doit avoir été ouvert depuis le dernier démarrage du téléphone.
     */
    private fun playMusic() {
        val all = runCatching { msm?.getActiveSessions(ComponentName(this, MediaBridge::class.java)) }.getOrNull().orEmpty()
        val d = all.firstOrNull { it.packageName.contains("deezer") }
        if (d == null) { RadioWatch.add("Lecture musique : aucun lecteur Deezer ouvert (${all.joinToString { it.packageName }})"); return }
        runCatching {
            d.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
            d.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
        }
        RadioWatch.add("Lecture musique : appui lecture envoyé à Deezer")
        main.postDelayed({
            val st = d.playbackState?.state
            if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) RadioWatch.add("Lecture musique : Deezer a démarré")
            else { RadioWatch.add("Lecture musique : Deezer toujours en ${stateName(st)} → commande lecture"); runCatching { d.transportControls.play() } }
        }, 1500)
    }

    private fun command(a: String, ms: Long, pkg: String? = null) {
        if (a == "mute") { main.post { mute() }; return }
        if (a == "playmusic") { main.post { playMusic() }; return }
        // L'autoradio voit la fin du vocal avant que le téléphone ait fermé sa liaison d'appel : on laisse la
        // surveillance rendre le son une fois la liaison fermée (sinon, tout de suite)
        if (a == "unmute") { main.post {
            if (mutedAt != 0L && callAudio(getSystemService(android.media.AudioManager::class.java))) {
                endAsked = true; endAskedAt = android.os.SystemClock.elapsedRealtime(); RadioWatch.add("Vocal : fin annoncée par l'autoradio, liaison d'appel encore ouverte → attente")
            } else unmute("fin du vocal")
        }; return }
        // Appli visée (1.12) : après un vocal, la session suivie pouvait avoir changé (appli Claude…) et « lecture »
        // partait vers la mauvaise appli : Deezer restait en pause (05/12). On vise alors l'appli mise en pause.
        val byPkg = pkg?.takeIf { it != current?.packageName }?.let { p ->
            runCatching { msm?.getActiveSessions(ComponentName(this, MediaBridge::class.java)) }.getOrNull().orEmpty()
                .firstOrNull { it.packageName == p }
        }
        if (pkg != null) RadioWatch.add("Commande $a pour $pkg → session ${byPkg?.packageName ?: current?.packageName ?: "aucune"}")
        val cur = byPkg ?: current ?: return
        main.post {
            runCatching {
                val tc = cur.transportControls
                when (a) {
                    "play" -> { tc.play(); if (pkg != null) verifyPlay(cur, 0) }
                    "pause" -> { resumeGen++; tc.pause() }; "next" -> tc.skipToNext(); "prev" -> tc.skipToPrevious()
                    "toggle" -> if (playing) tc.pause() else tc.play()
                    "seek" -> { tc.seekTo(ms); retrySeek(cur, ms, 0) }
                }
            }
        }
    }

    /**
     * Relance après un vocal (1.14). Le 05/12 (1.13), Deezer a reçu « lecture » puis la touche lecture et est resté
     * en pause : le téléphone sortait à peine du vocal. On surveille maintenant jusqu'à 60 s : tant que le téléphone
     * est encore en mode appel/vocal on attend, puis on relance Deezer, et on revérifie toutes les 1,5 s
     * (au plus 6 relances). Plus de touche simulée : elle a pu être reçue par l'assistant vocal (nouveau vocal
     * ouvert juste après, 13:25:01). Une seule surveillance à la fois (une nouvelle relance la remplace), annulée par une pause.
     */
    @Volatile private var resumeGen = 0

    private fun verifyPlay(first: MediaController, step: Int) {
        val gen = ++resumeGen
        val t0 = System.currentTimeMillis()
        var tries = 1; var lastMode = -99
        val am = getSystemService(android.media.AudioManager::class.java)
        fun loop() {
            main.postDelayed(loop@{
                if (gen != resumeGen) return@loop
                val st = first.playbackState?.state
                val mode = am.mode
                if (mode != lastMode) { lastMode = mode; RadioWatch.add("Lecture : téléphone en mode ${modeName(mode)}") }
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                    RadioWatch.add("Lecture : ${first.packageName} a repris (${(System.currentTimeMillis() - t0) / 1000} s, $tries relance(s))")
                    return@loop
                }
                if (System.currentTimeMillis() - t0 > 60_000) {
                    RadioWatch.add("Lecture : abandon après 60 s ($tries relance(s), état ${stateName(st)}, mode ${modeName(mode)})"); return@loop
                }
                if (mode == android.media.AudioManager.MODE_NORMAL && tries < 6) {
                    tries++
                    // 1.16 : le 05/12 à 19:27, Deezer a ignoré 13 « lecture » venant de Koackpit (mode normal).
                    // Probable cause : une appli en arrière-plan ne peut pas redémarrer Deezer par sa commande,
                    // alors qu'un bouton lecture (casque, autoradio) le peut. On envoie donc la touche « lecture »
                    // (jamais lecture/pause : elle ne peut pas remettre en pause).
                    RadioWatch.add("Lecture : ${first.packageName} en ${stateName(st)} → touche lecture n°$tries")
                    runCatching {
                        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
                        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
                    }.onFailure { RadioWatch.add("Lecture : touche refusée (${it.javaClass.simpleName})") }
                }
                loop()
            }, 1500)
        }
        loop()
    }

    private fun modeName(m: Int) = when (m) {
        android.media.AudioManager.MODE_NORMAL -> "normal"; android.media.AudioManager.MODE_IN_CALL -> "appel"
        android.media.AudioManager.MODE_IN_COMMUNICATION -> "vocal/communication"; android.media.AudioManager.MODE_RINGTONE -> "sonnerie"
        else -> m.toString()
    }

    private fun stateName(s: Int?) = when (s) {
        PlaybackState.STATE_PLAYING -> "lecture"; PlaybackState.STATE_PAUSED -> "pause"; PlaybackState.STATE_STOPPED -> "arrêt"
        PlaybackState.STATE_BUFFERING -> "chargement"; PlaybackState.STATE_NONE -> "aucun"; PlaybackState.STATE_ERROR -> "erreur"
        null -> "inconnu"; else -> s.toString()
    }

    private fun retrySeek(first: MediaController, ms: Long, i: Int) {
        main.postDelayed({
            read()
            if (kotlin.math.abs(positionNow() - ms) <= 3000) return@postDelayed
            val others = runCatching { msm?.getActiveSessions(ComponentName(this, MediaBridge::class.java)) }.getOrNull().orEmpty()
                .filter { it.packageName == first.packageName && it.sessionToken != first.sessionToken }
            val c = others.getOrNull(i) ?: return@postDelayed
            runCatching { c.transportControls.seekTo(ms) }
            retrySeek(first, ms, i + 1)
        }, 1000)
    }

    override fun onListenerConnected() {
        running = true
        msm = getSystemService(MediaSessionManager::class.java)
        runCatching { msm?.addOnActiveSessionsChangedListener(sessions, ComponentName(this, MediaBridge::class.java), main) }
        pick()
        startServer()
        RadioWatch.start(applicationContext)
        main.removeCallbacks(updateCheck); main.postDelayed(updateCheck, 60_000)
    }

    /** Recherche de mise à jour toutes les 6 h (notification si une nouvelle version existe). */
    private val updateCheck = object : Runnable {
        override fun run() {
            Thread { runCatching { PhoneUpdate.backgroundCheck(applicationContext) } }.start()
            main.postDelayed(this, 6 * 3600_000L)
        }
    }

    override fun onListenerDisconnected() {
        running = false
        main.removeCallbacks(updateCheck)
        runCatching { msm?.removeOnActiveSessionsChangedListener(sessions) }
        current?.unregisterCallback(cb); current = null
        main.removeCallbacks(locIdle)
        stopLocation("service arrêté")
        runCatching { server?.close() }; server = null
        // Android peut déconnecter le service : on redemande à être relié
        runCatching { requestRebind(ComponentName(this, MediaBridge::class.java)) }
    }

    /** Choisit le lecteur à suivre : celui qui joue, sinon le plus récent. */
    private fun pick() {
        val list = runCatching { msm?.getActiveSessions(ComponentName(this, MediaBridge::class.java)) }.getOrNull().orEmpty()
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken != current?.sessionToken) {
            current?.unregisterCallback(cb)
            current = best
            best?.registerCallback(cb, main)
        }
        read()
    }

    private fun read() {
        val c = current
        val md = c?.metadata
        title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty()
        album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        app = c?.packageName.orEmpty()
        playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        c?.playbackState?.let { st ->
            pos = st.position; posAt = st.lastPositionUpdateTime; speed = if (st.playbackSpeed > 0f) st.playbackSpeed else 1f
        }
        dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val id = if (bmp == null) "" else "$title|$album|${bmp.width}x${bmp.height}".hashCode().toString(16)
        if (id != artId) {
            art = bmp?.let { jpeg(it) }
            artId = if (art == null) "" else id
        }
    }

    /** Pochette réduite à 500 px max (légère à transférer, nette sur l'autoradio). */
    private fun jpeg(b: Bitmap): ByteArray? = runCatching {
        val s = 500f / maxOf(b.width, b.height)
        val small = if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
        ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrNull()

    private fun startServer() {
        if (server != null) return
        Thread {
            try {
                val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                server = ss
                while (!ss.isClosed) {
                    val s = runCatching { ss.accept() }.getOrNull() ?: break
                    Thread { serve(s) }.start()
                }
            } catch (_: Exception) {
                server = null
            }
        }.start()
    }

    private fun serve(s: Socket) {
        s.use {
            runCatching {
                s.soTimeout = 3000
                // En-têtes lus octet par octet : le corps d'un envoi (POST /diag) reste intact derrière
                val ins = java.io.BufferedInputStream(s.getInputStream())
                fun rl(): String? {
                    val b = ByteArrayOutputStream()
                    while (true) {
                        val c = ins.read()
                        if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8")
                        if (c == '\n'.code) return b.toString("UTF-8").trimEnd('\r')
                        b.write(c)
                        if (b.size() > 8192) return null
                    }
                }
                val line = rl() ?: return
                var bodyLen = 0L
                while (true) {
                    val h = rl() ?: break
                    if (h.isEmpty()) break
                    if (h.startsWith("Content-Length:", true)) bodyLen = h.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                lastClient = System.currentTimeMillis(); lastClientIp = s.inetAddress.hostAddress.orEmpty()
                val path = line.split(' ').getOrNull(1).orEmpty()
                val out = s.getOutputStream()
                fun reply(type: String, body: ByteArray) {
                    out.write("HTTP/1.0 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body); out.flush()
                }
                when {
                    path.startsWith("/state") -> { lastVisit = android.os.SystemClock.elapsedRealtime(); if (!locStarted) main.post { startLocation() }; reply("application/json", JSONObject().apply {
                        put("v", 1); put("title", title); put("artist", artist); put("album", album)
                        put("app", app); put("playing", playing); put("art", artId)
                        put("pos", positionNow()); put("dur", dur)
                        val (b, ch) = battery(); put("batt", b); put("charging", ch)
                        put("notif", notifSeq)
                        put("jseq", RadioWatch.seq)
                        put("out", Outbox.list(this@MediaBridge).size)
                        loc?.let { l ->
                            put("loc", JSONObject().apply {
                                put("lat", l.latitude); put("lon", l.longitude); put("acc", l.accuracy.toDouble())
                                put("speed", if (l.hasSpeed()) l.speed.toDouble() else -1.0)
                                put("bearing", if (l.hasBearing()) l.bearing.toDouble() else -1.0)
                                put("age", (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000)
                            })
                        }
                    }.toString().toByteArray()) }
                    path.startsWith("/notifs") -> {
                        val since = Regex("since=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val arr = org.json.JSONArray()
                        for (n in notifs) if (n.seq > since) arr.put(JSONObject().apply {
                            put("seq", n.seq); put("app", n.app); put("appName", n.appName); put("title", n.title)
                            put("text", n.text); put("kind", n.kind); put("time", n.time)
                        })
                        reply("application/json", arr.toString().toByteArray())
                    }
                    path.startsWith("/journal") -> {
                        val since = Regex("since=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val arr = org.json.JSONArray()
                        for (l in RadioWatch.since(since)) arr.put(JSONObject().apply { put("seq", l.seq); put("t", l.text) })
                        reply("application/json", arr.toString().toByteArray())
                    }
                    path.startsWith("/cmd") -> {
                        val a = Regex("a=(\\w+)").find(path)?.groupValues?.get(1).orEmpty()
                        val ms = Regex("ms=(\\d+)").find(path)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val pkg = Regex("pkg=([\\w.]+)").find(path)?.groupValues?.get(1)
                        command(a, ms, pkg)
                        reply("text/plain", "OK".toByteArray())
                    }
                    line.startsWith("POST") && path.startsWith("/diag") && bodyLen > 0 -> {
                        s.soTimeout = 30_000
                        val err = DiagReceive.receive(this, ins, bodyLen)
                        if (err == null) reply("text/plain", "OK".toByteArray())
                        else {
                            val body = err.toByteArray()
                            out.write("HTTP/1.0 500 Error\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray())
                            out.write(body); out.flush()
                        }
                    }
                    path.startsWith("/outbox/get") -> {
                        val id = java.net.URLDecoder.decode(path.substringAfter("id=", ""), "UTF-8")
                        val f = Outbox.file(this, id)
                        if (f == null) out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
                        else {
                            Outbox.started(this, id)
                            s.soTimeout = 30_000
                            out.write("HTTP/1.0 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${f.length()}\r\nConnection: close\r\n\r\n".toByteArray())
                            f.inputStream().use { it.copyTo(out) }; out.flush()
                        }
                    }
                    path.startsWith("/outbox/done") -> {
                        val q = path.substringAfter('?', "").split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
                        Outbox.done(this, q["id"].orEmpty(), q["r"].orEmpty())
                        reply("text/plain", "OK".toByteArray())
                    }
                    path.startsWith("/outbox") -> {
                        val arr = org.json.JSONArray()
                        for ((id, name, size) in Outbox.list(this)) arr.put(JSONObject().apply { put("id", id); put("name", name); put("size", size) })
                        reply("application/json", arr.toString().toByteArray())
                    }
                    path.startsWith("/art") && art != null -> reply("image/jpeg", art!!)
                    else -> {
                        if (path.startsWith("/diag")) RadioWatch.add("Diagnostic : envoi incomplet reçu ($line, taille $bodyLen)")
                        out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
            }.onFailure { e ->
                if (e !is java.net.SocketTimeoutException) RadioWatch.add("Échange avec l'autoradio interrompu : ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            }
        }
    }
}
