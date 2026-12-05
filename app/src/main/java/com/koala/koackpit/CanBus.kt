package com.koala.koackpit

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf

/**
 * Données de la voiture lues sur le bus CAN, comme le fait l'appli Car Info de l'autoradio.
 *
 * Le boîtier CAN de la Golf (type 8 : Volkswagen plateforme PQ, boîtier « RZC ») envoie ses trames au
 * service « car » de l'autoradio, qui les redistribue à toute appli abonnée (rappel de type 64).
 * Format d'une trame : 0x2E, type, longueur, données…, somme de contrôle.
 * Vitesse : type 0x16 (22), 2 octets poids faible d'abord, valeur ÷ 16 = km/h (code de Car Info).
 */
object CanBus {
    private const val SERVICE = "android.car.server.ICarService"
    private const val CALLBACK = "android.car.server.ICarCallback"
    private const val TX_REGISTER = 1
    private const val CBK_CANBUS = 64
    private const val TYPE_SPEED = 22
    private const val TYPE_KEY = 32     // boutons du volant : code, état (1 appuyé, 0 relâché) — OK = 01 (constaté)
    private const val TYPE_DOORS = 36   // 2e octet : ouvrants (confirmé dans la voiture : porte conducteur = bit 0, coffre = bit 4)

    /** Vitesse lue dans la voiture (km/h), et quand (pour savoir si elle est encore fraîche). */
    val speed = mutableStateOf<Int?>(null)
    @Volatile private var speedAt = 0L
    /** Ouvrants ouverts (voir [Doors]). */
    val doors = mutableStateOf(0)
    @Volatile private var lastDoorsRaw = ""

    /**
     * Au retour du contact : l'état des ouvrants gardé depuis la coupure est périmé. On quitte la voiture porte
     * ouverte (dernière trame reçue : « porte ouverte »), puis l'autoradio s'endort et ne voit pas la fermeture.
     * Au réveil, la voiture ne renvoie l'état qu'au prochain changement : le bandeau « porte ouverte » restait
     * affiché portes fermées (porte passager le 24/11, conducteur le 05/12 : journal du 02/12 12:07→05/12 04:25).
     * On repart donc de « tout fermé » ; toute ouverture réelle renvoie une trame et réaffiche le bandeau.
     */
    fun resetDoorsOnWake(c: android.content.Context) {
        if (doors.value != 0) WakeLog.add(c, "Ouvrants : état d'avant la veille (${Doors.label(doors.value)}) effacé au retour du contact")
        doors.value = 0; lastDoorsRaw = ""
    }
    @Volatile private var doorsLogged = 0

    /**
     * Infos voiture (écran « Infos carrosserie » de Car Info, type 65 sous-type 2, envoyées seulement sur demande :
     * trame 0x90 → 65, 2). Code du fabricant : régime, vitesse ×0,01, batterie ×0,01 V, température extérieure
     * ×0,1 °C, kilométrage, carburant en litres.
     */
    data class Info(val rpm: Int, val speed: Float, val battery: Float, val outTemp: Float, val odometer: Int, val fuel: Int)
    val info = mutableStateOf<Info?>(null)
    private var infoLogged = 0

    private fun frame(type: Int, vararg data: Int): ByteArray {
        val f = ByteArray(4 + data.size)
        f[0] = 0x2E; f[1] = type.toByte(); f[2] = data.size.toByte()
        data.forEachIndexed { i, v -> f[3 + i] = v.toByte() }
        var sum = 0; for (i in 1 until f.size - 1) sum += f[i].toInt() and 255
        f[f.size - 1] = ((sum and 255) xor 255).toByte()
        return f
    }

    /** Demande les infos voiture chaque seconde (le boîtier ne les envoie pas de lui-même). */
    private val poll = object : Runnable {
        override fun run() {
            Thread { runCatching { CarLink.canbusSend(frame(0x90, 65, 2)) } }.start()
            main.postDelayed(this, 1000)
        }
    }

    private fun onInfo(d: ByteArray) {
        fun u(i: Int) = d[i].toInt() and 255
        val i = Info(
            rpm = u(1) * 256 + u(2),
            speed = (u(3) * 256 + u(4)) * 0.01f,
            battery = (u(5) * 256 + u(6)) * 0.01f,
            outTemp = ((u(7) shl 8) or u(8)).toShort() * 0.1f,
            odometer = u(9) * 65536 + u(10) * 256 + u(11),
            fuel = u(12),
        )
        main.post {
            info.value = i
            // Vitesse du compteur de la voiture (plus juste que le GPS de l'autoradio)
            if (i.rpm > 0 || i.speed > 0f) { speed.value = Math.round(i.speed); speedAt = SystemClock.elapsedRealtime() }
        }
        app?.let { FuelStats.update(it, i.odometer, i.fuel) }
        if (infoLogged < 3) {
            infoLogged++
            app?.let {
                WakeLog.add(it, "Infos voiture : ${i.fuel} L, ${i.odometer} km, ${"%.1f".format(i.outTemp)} °C, " +
                    "${"%.2f".format(i.battery)} V, ${i.rpm} tr/min, ${"%.1f".format(i.speed)} km/h")
            }
        }
    }

    fun freshSpeed(): Int? = speed.value?.takeIf { SystemClock.elapsedRealtime() - speedAt < 3000 }

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var registeredOn: IBinder? = null

    // Relevé des types de trames reçues pendant la première minute (pour les prochaines données : portes…)
    private val counts = java.util.TreeMap<Int, Int>()
    private val lastHex = HashMap<Int, String>()
    private val logged = HashMap<Int, Int>()
    private var countUntil = 0L
    private var firstSpeedLogged = false

    /** Le rappel appelé par le service « car » (même format que l'interface ICarCallback du fabricant). */
    private val callback = object : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags)
            runCatching {
                data.enforceInterface(CALLBACK)
                when (code) {
                    1 -> {   // onCarCallback(type, what, bundle)
                        val type = data.readInt(); val what = data.readInt()
                        val b = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                        if (type == CBK_CANBUS && what == 0) b?.getByteArray("arg_byte_array")?.let { onFrame(it) }
                    }
                    2, 3 -> { reply?.writeNoException(); reply?.writeInt(0); reply?.writeInt(0) }
                }
            }
            return true
        }
    }

    private fun onFrame(f: ByteArray) {
        if (f.size < 4 || (f[0].toInt() and 255) != 0x2E) return
        val type = f[1].toInt() and 255
        val len = f[2].toInt() and 255
        if (3 + len > f.size) return
        val now = SystemClock.elapsedRealtime()
        if (now < countUntil) {
            synchronized(counts) { counts[type] = (counts[type] ?: 0) + 1 }
            // Relevé brut : chaque nouveau contenu d'un type (8 au plus par type) est noté, pour décoder
            // les trames que Car Info n'utilise pas et associer chaque action (porte, phares…) à une trame.
            val hex = f.copyOfRange(3, 3 + len).joinToString(" ") { "%02X".format(it) }
            val changed = synchronized(counts) {
                if (lastHex[type] != hex && (logged[type] ?: 0) < 8) { lastHex[type] = hex; logged[type] = (logged[type] ?: 0) + 1; true } else false
            }
            if (changed) app?.let { WakeLog.add(it, "CAN type $type : $hex") }
        }
        if (now < captureUntil) capture(type, f.copyOfRange(3, 3 + len))
        // Boutons du volant (relevé du 17/11) : 01 volume +, 02 volume −, 06 étoile (mute), 05 téléphone.
        // Le bouton OK n'envoie rien sur le CAN.
        if (type == 65 && len >= 13 && f[3].toInt() == 2) onInfo(f.copyOfRange(3, 3 + len))
        if (type == TYPE_KEY && len >= 2) onKey(f[3].toInt() and 255, f[4].toInt() and 255)
        if (type == TYPE_DOORS && len >= 2) {
            val m = f[4].toInt() and 0x3F
            // Chaque nouveau contenu de la trame des ouvrants est noté (toute la durée du trajet, pas
            // seulement 2 min) : pour comprendre l'alerte « porte passager » qui apparaît portes fermées.
            val raw = f.copyOfRange(3, 3 + len).joinToString(" ") { "%02X".format(it) }
            if (raw != lastDoorsRaw) {
                lastDoorsRaw = raw
                if (doorsLogged < 300) { doorsLogged++; app?.let { WakeLog.add(it, "Ouvrants (CAN 36) : $raw → ${Doors.label(m).ifEmpty { "tout fermé" }}") } }
            }
            main.post {
                if (doors.value != m) {
                    // Porte qui s'ouvre : on relève quelle appli affiche son alerte par-dessus Koackpit
                    if (m and doors.value.inv() != 0) app?.let { WakeLog.addOverlays(it, "porte ouverte") }
                    doors.value = m
                }
            }
        }
        if (type == TYPE_SPEED && len >= 2) {
            val raw = ((f[4].toInt() and 255) shl 8) or (f[3].toInt() and 255)
            val kmh = raw / 16
            if (kmh in 0..300) {
                speedAt = now
                main.post { speed.value = kmh }
                if (!firstSpeedLogged) {
                    firstSpeedLogged = true
                    app?.let { WakeLog.add(it, "Vitesse voiture (CAN) reçue : $kmh km/h") }
                }
            }
        }
    }

    // ---- Relevé à la demande (bouton de l'outil de diagnostic), enregistré dans releve-can.txt ----
    @Volatile private var captureUntil = 0L
    private val capLast = HashMap<String, String>()
    private val capCount = HashMap<String, Int>()
    private val capCounts = java.util.TreeMap<Int, Int>()

    fun captureFile(ctx: Context) = java.io.File(ctx.filesDir, "releve-can.txt")
    fun capturing() = SystemClock.elapsedRealtime() < captureUntil
    /** Secondes restantes du relevé en cours (0 si aucun). */
    fun captureLeftSec() = ((captureUntil - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
    /** Lignes écrites dans le relevé en cours (ou le dernier). */
    fun captureLines() = capLines
    /** Fin du dernier relevé (« 06:52 ») et nombre de lignes, ou null. */
    @Volatile var lastCaptureEnd: Pair<String, Int>? = null

    /** Relevé de [minutes] min : chaque nouveau contenu de chaque trame (40 au plus par trame) avec l'heure. */
    fun startCapture(ctx: Context, minutes: Int) {
        app = ctx.applicationContext
        synchronized(capLast) { capLast.clear(); capCount.clear(); capCounts.clear(); capWritten.clear(); capLines = 0 }
        startGps(ctx.applicationContext)
        captureFile(ctx).writeText("Relevé CAN démarré ${stamp()} pour $minutes min (Koackpit ${BuildConfig.VERSION_NAME})\n")
        captureUntil = SystemClock.elapsedRealtime() + minutes * 60_000L
        WakeLog.add(ctx, "Relevé voiture démarré ($minutes min)")
        main.postDelayed({
            val s = synchronized(capLast) { capCounts.entries.joinToString(", ") { "type ${it.key}×${it.value}" } }
            app?.let {
                stopGps(it)
                runCatching { captureFile(it).appendText("Fin ${stamp()} — trames : $s\n") }
                WakeLog.add(it, "Relevé voiture terminé : " + s.ifEmpty { "aucune trame" })
                lastCaptureEnd = stamp().take(5) to capLines
                android.widget.Toast.makeText(it, "Relevé voiture terminé : crée le fichier de diagnostic", android.widget.Toast.LENGTH_LONG).show()
            }
        }, minutes * 60_000L)
    }

    private fun stamp() = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(java.util.Date())

    private val capWritten = HashMap<String, Long>()
    private var capLines = 0
    @Volatile private var gpsKmh: Float? = null
    private var gpsListener: android.location.LocationListener? = null

    /**
     * Une ligne par trame et par seconde au plus (sous-type = 1er octet pour 65 et 125), avec la vitesse GPS
     * du moment : permet de retrouver quelle trame porte la vitesse, le carburant… en les comparant.
     */
    private fun capture(type: Int, data: ByteArray) {
        val key = if ((type == 65 || type == 125) && data.isNotEmpty()) "$type/${"%02X".format(data[0])}" else "$type"
        val hex = data.joinToString(" ") { "%02X".format(it) }
        val now = SystemClock.elapsedRealtime()
        val write = synchronized(capLast) {
            capCounts[type] = (capCounts[type] ?: 0) + 1
            if (capLast[key] != hex && now - (capWritten[key] ?: 0L) >= 1000 && capLines < 6000) {
                capLast[key] = hex; capWritten[key] = now; capLines++; true
            } else false
        }
        if (write) app?.let {
            val g = gpsKmh?.let { v -> " | GPS ${"%.1f".format(v)}" } ?: ""
            runCatching { captureFile(it).appendText("${stamp()} $key : $hex$g\n") }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startGps(ctx: Context) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val l = object : android.location.LocationListener {
            override fun onLocationChanged(loc: android.location.Location) { gpsKmh = if (loc.hasSpeed()) loc.speed * 3.6f else null }
            @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
            override fun onProviderEnabled(p: String) {}
            override fun onProviderDisabled(p: String) {}
        }
        runCatching { lm.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000L, 0f, l, Looper.getMainLooper()) }
        gpsListener = l
    }

    private fun stopGps(ctx: Context) {
        gpsListener?.let { l -> runCatching { (ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager).removeUpdates(l) } }
        gpsListener = null; gpsKmh = null
    }

    private var keyDown = false
    private var lastKeyAt = 0L

    /**
     * Étoile du volant (code 06) : lecture/pause au lieu de « mute ».
     * Le mute est fait par le micro-contrôleur de l'autoradio (on ne peut pas l'empêcher) : Koackpit attend
     * qu'il soit appliqué, l'annule aussitôt (android.car.action.SET_MUTE, sans affichage) puis met en pause.
     * Pendant un appel, l'étoile garde sa fonction d'origine.
     */
    private fun onKey(code: Int, state: Int) {
        val now = SystemClock.elapsedRealtime()
        if (code == 0x06 && state != 0) {
            if (keyDown || now - lastKeyAt < 400) return
            keyDown = true; lastKeyAt = now
            val ctx = app ?: return
            Thread {
                val hfp = CarLink.hfpState() ?: 0
                if (hfp in 4..6) return@Thread
                // Lecture/pause D'ABORD (relevé du 17/11 : coupure, retour du son, puis pause = désagréable),
                // ensuite seulement on retire le mute du micro-contrôleur (attendu jusqu'à 0,8 s).
                if (CarLink.currentSource() == CarLink.SRC_BT) CarLink.playPause()
                var muted = false
                repeat(8) { if (!muted) { Thread.sleep(100); muted = CarLink.mainMuted() == true } }
                if (muted) ctx.sendBroadcast(android.content.Intent("android.car.action.SET_MUTE")
                    .putExtra("arg_boolean", false).putExtra("show_ui", false))
                WakeLog.add(ctx, "Volant : étoile → lecture/pause" + if (muted) " (mute annulé)" else "")
            }.start()
        } else if (state == 0) keyDown = false
    }

    private fun carService(): IBinder? = runCatching {
        val sm = Class.forName("android.os.ServiceManager")
        sm.getMethod("getService", String::class.java).invoke(null, "car") as IBinder?
    }.getOrNull()

    /** Abonnement aux trames CAN (au démarrage du service Koackpit ; renouvelé si le service « car » redémarre). */
    fun start(ctx: Context) {
        app = ctx.applicationContext
        val car = carService() ?: run { WakeLog.add(ctx, "CAN : service car introuvable"); return }
        if (registeredOn === car && car.isBinderAlive) return
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        val ok = try {
            val args = Bundle().apply {
                putString("package_name", ctx.packageName)
                putString("name", "Koackpit")
                putInt("cbk_set", CBK_CANBUS)
                putStringArray("key_filter", arrayOf("koackpit.aucune_donnee"))   // pas d'autres notifications
            }
            data.writeInterfaceToken(SERVICE)
            data.writeInt(1); args.writeToParcel(data, 0)
            data.writeStrongBinder(callback)
            car.transact(TX_REGISTER, data, reply, 0)
            reply.readException()
            reply.readInt() != 0
        } catch (e: Exception) {
            WakeLog.add(ctx, "CAN : abonnement refusé (${e.javaClass.simpleName}: ${e.message})"); false
        } finally { data.recycle(); reply.recycle() }
        if (!ok) return
        registeredOn = car
        runCatching { car.linkToDeath({ registeredOn = null; main.postDelayed({ app?.let { start(it) } }, 3000) }, 0) }
        // Relevé de deux minutes
        synchronized(counts) { counts.clear(); lastHex.clear(); logged.clear() }
        countUntil = SystemClock.elapsedRealtime() + 120_000
        main.postDelayed({
            val s = synchronized(counts) { counts.entries.joinToString(", ") { "type ${it.key}×${it.value}" } }
            app?.let { WakeLog.add(it, "CAN, trames en 2 min : " + s.ifEmpty { "aucune (contact coupé ou boîtier muet ?)" }) }
        }, 120_000)
        WakeLog.add(ctx, "CAN : abonné")
        main.removeCallbacks(poll); main.postDelayed(poll, 1500)
    }
}
