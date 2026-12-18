package com.koala.koackpit

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fiabilité du GPS (18/12 : Waze place la voiture sur la route d'à côté, la fait tourner sans raison,
 * l'oriente dans le mauvais sens). Avant toute solution, on mesure :
 *  - toutes les 30 s en roulant : satellites vus / utilisés, force moyenne du signal, précision annoncée,
 *    nombre de positions reçues, et l'ÉCART avec le GPS du téléphone (S25) au même moment ;
 *  - un relevé détaillé (trace-gps.csv, 1 ligne par seconde, dernières ~3 h) pour retrouver les sauts.
 * Le relevé est joint au diagnostic.
 */
object GpsWatch {
    private var lm: LocationManager? = null
    private var visible = 0; private var used = 0; private var cn0 = 0f
    private var fixes = 0; private var last: Location? = null
    private var lastLog = 0L
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE)

    fun file(c: Context) = File(c.filesDir, "trace-gps.csv")

    private val status = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            var u = 0; var sum = 0f; var n = 0
            for (i in 0 until s.satelliteCount) {
                if (s.usedInFix(i)) { u++; sum += s.getCn0DbHz(i); n++ }
            }
            visible = s.satelliteCount; used = u; cn0 = if (n > 0) sum / n else 0f
        }
    }

    private lateinit var app: Context

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            fixes++; last = l
            // Position du téléphone ramenée au même instant (elle a jusqu'à quelques secondes de retard :
            // on la fait avancer de vitesse × retard dans sa direction)
            val ph = PhoneLink.phoneLocation()?.let { p0 ->
                val dt = (android.os.SystemClock.elapsedRealtime() - PhoneLink.phoneLocAt) / 1000.0
                if (!p0.hasSpeed() || !p0.hasBearing() || dt <= 0) p0 else Location(p0).apply {
                    val d = p0.speed * dt; val b = Math.toRadians(p0.bearing.toDouble())
                    latitude = p0.latitude + d * Math.cos(b) / 111_320.0
                    longitude = p0.longitude + d * Math.sin(b) / (111_320.0 * Math.cos(Math.toRadians(p0.latitude)))
                }
            }
            val gap = ph?.distanceTo(l)
            runCatching {
                val f = file(app)
                if (f.length() > 3_000_000) { val keep = f.readLines().takeLast(9000); f.writeText(keep.joinToString("\n", postfix = "\n")) }
                if (!f.exists()) f.writeText("heure;lat;lon;precision_m;vitesse_kmh;cap;sat_utilises;sat_vus;signal_db;tel_lat;tel_lon;tel_precision_m;tel_cap;ecart_tel_m\n")
                f.appendText(listOf(fmt.format(Date()), "%.6f".format(Locale.US, l.latitude), "%.6f".format(Locale.US, l.longitude),
                    l.accuracy.toInt(), (l.speed * 3.6f).toInt(), if (l.hasBearing()) l.bearing.toInt() else "",
                    used, visible, cn0.toInt(),
                    ph?.let { "%.6f".format(Locale.US, it.latitude) } ?: "", ph?.let { "%.6f".format(Locale.US, it.longitude) } ?: "",
                    ph?.accuracy?.toInt() ?: "", ph?.takeIf { it.hasBearing() }?.bearing?.toInt() ?: "", gap?.toInt() ?: "").joinToString(";") + "\n")
            }
            val now = System.currentTimeMillis()
            if (now - lastLog >= 30_000 && l.speed * 3.6f > 10f) {
                WakeLog.add(app, "GPS autoradio : $used satellites utilisés / $visible vus, signal moyen ${cn0.toInt()} dB, précision ${l.accuracy.toInt()} m, " +
                    "${fixes} positions en ${(now - lastLog) / 1000} s" + (gap?.let { ", écart avec le téléphone ${it.toInt()} m (précision téléphone ${ph!!.accuracy.toInt()} m)" } ?: ", pas de position du téléphone"))
                lastLog = now; fixes = 0
            }
        }
        override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    @SuppressLint("MissingPermission")
    fun start(c: Context) {
        if (lm != null) return
        app = c.applicationContext
        val m = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching {
            m.registerGnssStatusCallback(status, android.os.Handler(Looper.getMainLooper()))
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            lm = m; lastLog = System.currentTimeMillis()
        }.onFailure { WakeLog.add(app, "GPS autoradio : suivi impossible (${it.javaClass.simpleName})") }
    }
}
