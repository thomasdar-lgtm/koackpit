package com.koala.koackpit

import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import java.lang.reflect.Method

/**
 * Lien direct avec le service « car » de l'autoradio (android.car.server), celui qu'utilisent
 * les applis d'origine : source audio, musique Bluetooth, et plus tard les données du véhicule.
 */
object CarLink {
    private const val DESCRIPTOR = "android.car.server.ICarService"
    private const val TX_REQUEST = 3

    const val SRC_RADIO = 65536
    const val SRC_BT = 65537
    const val SRC_ANDROID = 65539

    // Fonctions Bluetooth (ordre de BtDefine.BtFun)
    private const val FUN_PLAY_PAUSE = 13
    private const val FUN_NEXT = 15
    private const val FUN_PREV = 16

    // Types de données (ordre de CarDataManager.DataType)
    private const val TYPE_INT = 2
    private const val TYPE_STRING_ARRAY = 15

    private var binder: IBinder? = null

    private fun hidden(cls: Class<*>, name: String, vararg types: Class<*>): Method {
        val gdm = Class::class.java.getMethod("getDeclaredMethod", String::class.java, arrayOf<Class<*>>().javaClass)
        return (gdm.invoke(cls, name, types) as Method).apply { isAccessible = true }
    }

    private fun service(): IBinder? {
        binder?.takeIf { it.isBinderAlive }?.let { return it }
        binder = runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            hidden(sm, "getService", String::class.java).invoke(null, "car") as IBinder?
        }.getOrNull()
        return binder
    }

    fun available() = service() != null

    /** Appel brut : renvoie le résultat et le Bundle rempli par le service. */
    private fun request(a: Int, b: Int, args: Bundle?): Pair<Int, Bundle?>? {
        val s = service() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(a)
            data.writeInt(b)
            if (args != null) { data.writeInt(1); args.writeToParcel(data, 0) } else data.writeInt(0)
            s.transact(TX_REQUEST, data, reply, 0)
            reply.readException()
            val r = reply.readInt()
            val out = if (reply.dataAvail() > 0 && reply.readInt() != 0) Bundle().also { it.readFromParcel(reply) } else null
            r to out
        } catch (e: Exception) {
            null
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    private fun value(key: String, type: Int): Bundle? =
        request(1, 100, Bundle().apply { putString("key", key); putInt("type", type) })?.second

    fun currentSource(): Int? = request(1, 4, null)?.first

    fun sourceName(s: Int?) = when (s) {
        null -> "inconnue"
        0 -> "aucune"
        SRC_RADIO -> "Radio"
        SRC_BT -> "Bluetooth"
        SRC_ANDROID -> "Android"
        else -> "autre ($s)"
    }

    /** Demande à l'autoradio d'entrer dans une source (comme les applis d'origine). */
    fun enterSource(id: Int): Boolean =
        request(1, 1, Bundle().apply { putInt("app_id", id); putString("reason", "koackpit") }) != null

    /** État A2DP : 0 repos, 1 lecture, 2 pause, 3 arrêt. */
    fun a2dpState(): Int? = value("state.bt.a2dp_state", TYPE_INT)?.takeIf { it.containsKey("value") }?.getInt("value")

    /** État Bluetooth : 0 init, 1 inactif (pas de téléphone), 2 connexion…, 3 connecté, 4+ appel. */
    fun hfpState(): Int? = value("state.bt.hfp_state", TYPE_INT)?.takeIf { it.containsKey("value") }?.getInt("value")

    fun getInt(key: String): Int? = value(key, TYPE_INT)?.takeIf { it.containsKey("value") }?.getInt("value")

    /** Réglage de l'autoradio (même requête que CarDataManager.setInt du fabricant). */
    fun setInt(key: String, v: Int): Boolean = request(1, 103, Bundle().apply {
        putString("key", key); putInt("value", v); putInt("type", TYPE_INT); putInt("arg_flag", 1)
    })?.first?.let { it != 0 } ?: false

    /** Son de l'autoradio coupé (« mute ») ? */
    fun mainMuted(): Boolean? = value("state.main.mute", TYPE_INT)?.takeIf { it.containsKey("value") }?.getInt("value")?.let { it == 1 }

    /** Caméra de recul affichée (marche arrière) : clé gérée par le service de l'autoradio. */
    fun inBackCar(): Boolean? = value("state.app.in_backcar", TYPE_INT)?.takeIf { it.containsKey("value") }?.getInt("value")?.let { it == 1 }

    /** Titre et artiste reçus du téléphone (AVRCP). */
    fun avrcpInfo(): Array<String>? = value("state.bt.avrcp_info", TYPE_STRING_ARRAY)?.getStringArray("value")

    /** Demande au module Bluetooth de se connecter au dernier téléphone (fonction « Connect » sans adresse). */
    /** Envoie une trame au boîtier CAN (comme l'appli Car Info du fabricant : service car, requête 64). */
    fun canbusSend(frame: ByteArray) = request(64, 1, Bundle().apply { putByteArray("arg_byte_array", frame) }) != null

    fun btConnectLast() = request(4, 2, Bundle().apply { putInt("bt_fun", 0); putInt("arg_int", 0) }) != null

    private const val TYPE_STRING = 6
    private fun string(key: String): String? = value(key, TYPE_STRING)?.getString("value")
    /** Appel en cours : nom (répertoire du téléphone) et numéro, donnés par le module Bluetooth. */
    fun callName(): String? = string("state.bt.call_name")
    fun callNumber(): String? = string("state.bt.call_number")
    /** Voix de l'appel dans la voiture (1) ou sur le téléphone (0). */
    fun voiceInCar(): Boolean? = getInt("state.bt.voice_state")?.let { it == 1 }
    // Fonctions d'appel du module Bluetooth (ordre de BtDefine.BtFun du fabricant)
    fun answer() = btFun(3)
    fun rejectOrHangup() = btFun(6)
    fun voiceSwitch() = btFun(10)

    private fun btFun(f: Int, arg: Int = 0) = request(4, 2, Bundle().apply { putInt("bt_fun", f); putInt("arg_int", arg) }) != null
    /** Touche du clavier pendant un appel (0-9, *, #). */
    fun dtmf(c: Char) = "0123456789*#".indexOf(c).takeIf { it >= 0 }?.let { btFun(9, it) } ?: false
    fun playPause() { logBtn("lecture/pause"); btFun(FUN_PLAY_PAUSE) }
    fun next() { logBtn("suivant"); btFun(FUN_NEXT) }
    /**
     * Boutons musique notés au journal avec la source et le titre : le 02/12, pendant un vocal, « précédent »
     * semblait passer au titre suivant ; le journal dira ce qui a vraiment été envoyé et ce qui a suivi.
     */
    @Volatile var appCtx: android.content.Context? = null
    private fun logBtn(name: String) {
        val c = appCtx ?: return
        Thread { runCatching { WakeLog.add(c, "Musique : appui sur $name (source ${currentSource()}, état Bluetooth ${hfpState() ?: "?"})") } }.start()
    }
    fun prev() { logBtn("précédent"); btFun(FUN_PREV) }
}
