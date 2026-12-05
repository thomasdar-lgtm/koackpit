package com.koala.koackpit

import android.location.Location
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Essai des zones de danger sans la voiture : trajet simulé vers des radars de la liste officielle.
 * Le compte rendu est écrit dans build/screens/radar-essai.txt (publié avec les captures).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenshotsRadarCheck {
    private val out = StringBuilder()

    /** Roule en ligne droite (cap [bearing]) de [startM] mètres avant le point jusqu'à [endM] mètres après, à [kmh]. */
    private fun drive(lat: Double, lon: Double, bearing: Float, kmh: Int, startM: Int, endM: Int): List<Pair<Int, Radar.Alert?>> {
        val ctx = RuntimeEnvironment.getApplication()
        val r = ArrayList<Pair<Int, Radar.Alert?>>()
        val b = Math.toRadians(bearing.toDouble())
        var m = -startM
        while (m <= endM) {
            val l = Location("test").apply {
                latitude = lat + m * Math.cos(b) / 110_540.0
                longitude = lon + m * Math.sin(b) / (111_320.0 * Math.cos(Math.toRadians(lat)))
                this.bearing = bearing; speed = kmh / 3.6f; time = System.currentTimeMillis()
            }
            Radar.tick(ctx, l)
            r.add(m to Radar.alert.value)
            m += 25
        }
        return r
    }

    private fun summary(name: String, r: List<Pair<Int, Radar.Alert?>>): Pair<Int?, Int?> {
        val on = r.filter { it.second != null }
        val first = on.firstOrNull()?.first; val last = on.lastOrNull()?.first
        out.append("$name : zone de ${first ?: "-"} m à ${last ?: "-"} m (radar à 0 m)")
        on.firstOrNull()?.second?.let { out.append(", ${it.kind}, ${it.vma ?: "-"}, reste ${it.leftM} m au début, excès=${it.over}") }
        out.append("\n")
        return first to last
    }

    @Test
    fun zones() {
        val lines = java.io.File("src/main/assets/radars.txt").readLines()
        Radar.testRoads = emptyMap()   // pas de réseau : routes inconnues → alerte comme avant
        out.append("Radars chargés : ${Radar.loadFrom(lines)}\n")
        // ETD 80 près de Saint-Geours (43.711, -1.2282) : zone 2 km attendue
        val a = summary("ETD 80, vers le nord à 78", drive(43.711, -1.2282, 0f, 78, 3000, 3000))
        assertTrue(a.first != null && a.first!! < 0 && a.second!! > 0)
        assertTrue(a.second!! - a.first!! in 1800..2100)
        Radar.loadFrom(lines)
        summary("ETD 80, vers le nord à 95 (excès)", drive(43.711, -1.2282, 0f, 95, 3000, 3000))
        Radar.loadFrom(lines)
        // Cap perpendiculaire, à 1 km du radar : pas d'alerte
        val c = summary("route parallèle à 1 km", drive(43.711, -1.2282 + 1000 / (111_320.0 * Math.cos(Math.toRadians(43.711))), 0f, 78, 3000, 3000))
        assertTrue(c.first == null)
        // Feu rouge (premier ETFR de la liste) : zone 300 m
        Radar.loadFrom(lines)
        val fr = lines.first { it.startsWith("ETFR;") }.split(';')
        val f = summary("feu rouge ${fr[2]},${fr[3]} à 45", drive(fr[2].toDouble(), fr[3].toDouble(), 90f, 45, 800, 800))
        assertTrue(f.first != null && f.second!! - f.first!! in 250..350)
        // Voiture arrêtée : rien
        Radar.loadFrom(lines)
        val s = summary("arrêté (5 km/h)", drive(43.711, -1.2282, 0f, 5, 3000, 3000))
        assertTrue(s.first == null)
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/radar-essai.txt").writeText(out.toString())
    }

    /**
     * D824 (2×2 voies) vers Mont-de-Marsan, 27/11 : deux radars, un par chaussée. Routes relevées sur
     * OpenStreetMap autour de chaque radar (essai du 27/11). En roulant vers l'est (cap 62), seul le radar de la
     * chaussée est doit alerter, et pas celui d'en face, ni à cause de la petite route parallèle.
     */
    @Test
    fun d824_sens() {
        val lines = listOf("ETD;80;43.857986;-0.722169", "ETD;80;43.85137;-0.738436")
        Radar.testRoads = mapOf(
            0 to "d824,routedemontdemarsan|1|62|20\nroutedesaintecroix|0|55|13\n|1|62|26\nd824,routedaxbayonne|1|242|6",
            1 to "d824,routedemontdemarsan|1|62|9\nroutedepeyrehitte|0|62|10\nd824,routedaxbayonne|1|242|23",
        )
        Radar.loadFrom(lines)
        val r = drive(43.85137, -0.738436, 62f, 110, 2500, 3000)
        val sb = summary("D824 vers l'est, radar de notre chaussée", r)
        Radar.loadFrom(lines)
        // Trajet qui passe au radar d'en face (vers l'est, point de départ = radar n°0)
        val o = summary("D824 vers l'est, radar de la chaussée d'en face", drive(43.857986, -0.722169, 62f, 110, 1200, 1500))
        Radar.loadFrom(lines)
        val w = summary("D824 vers l'ouest, radar n°0 (sa chaussée)", drive(43.857986, -0.722169, 242f, 110, 2500, 1500))
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/radar-sens.txt").writeText(out.toString())
        Radar.testRoads = null
        assertTrue("radar de notre chaussée : alerte attendue", sb.first != null && sb.first!! < 0)
        assertTrue("radar d'en face : pas d'alerte attendue", o.first == null)
        assertTrue("vers l'ouest : alerte attendue", w.first != null && w.first!! < 0)
    }

    /**
     * 05/12 : route parallèle à une 2×2 voies (D824 / Route de Peyrehitte, relevé OSM du 27/11) et vitesse du
     * bandeau = limitation de la route du radar (et non celle où l'on roule).
     */
    @Test
    fun route_parallele_et_vitesse() {
        val lines = listOf("ETD;80;43.85137;-0.738436")
        Radar.testRoads = mapOf(0 to "d824,routedemontdemarsan|1|62|9|110\nroutedepeyrehitte|0|62|10|80\nd824,routedaxbayonne|1|242|23|110")
        Radar.testStreet = "Route de Peyrehitte"
        Radar.loadFrom(lines)
        val par = summary("Route de Peyrehitte vers l'est (radar de la D824)", drive(43.85137, -0.738436, 62f, 80, 2500, 1500))
        Radar.testStreet = "D824"
        Radar.loadFrom(lines)
        val d = drive(43.85137, -0.738436, 62f, 110, 2500, 1500)
        val dd = summary("D824 vers l'est", d)
        val shown = d.firstOrNull { it.second != null }?.second?.vma
        Radar.testRoads = mapOf(0 to "avenuedupresident|0|90|6|50")
        Radar.testStreet = "Avenue du Président"
        Radar.loadFrom(lines)
        val v50 = drive(43.85137, -0.738436, 90f, 70, 1500, 0).firstOrNull { it.second != null }?.second?.vma
        out.append("Vitesse affichée : D824 → $shown, avenue en zone 50 → $v50\n")
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/radar-parallele.txt").writeText(out.toString())
        Radar.testRoads = null; Radar.testStreet = null
        assertTrue("route parallèle : pas d'alerte", par.first == null)
        assertTrue("D824 : alerte", dd.first != null)
        assertTrue("D824 : 110 affiché ($shown)", shown == 110)
        assertTrue("zone 50 : 50 affiché ($v50)", v50 == 50)
    }

    /** 05/12 : D824 vers l'est, HERE dit « Route de l'Océan », OpenStreetMap « D824 » (routes calculées à l'avance). */
    @Test
    fun d824_noms_differents() {
        val lines = listOf("ETD;90;43.721155;-1.122370", "ETD;80;43.740074;-1.035058")
        Radar.testRoads = mapOf(0 to "d824|1|247|7|110\nroutedardy|0|246|10|",
            1 to "chemindumandillot|0|300|17|50\nd824|1|121|4|110\nd824|1|301|13|110")
        Radar.testStreet = "Route de l'Océan"
        Radar.loadFrom(lines)
        val a = summary("D824 vers l'est, radar 90 (chaussée d'en face)", drive(43.721155, -1.122370, 67f, 117, 2500, 1500))
        Radar.loadFrom(lines)
        val b0 = drive(43.740074, -1.035058, 121f, 110, 2500, 1500)
        val b = summary("D824 vers l'est, radar 80 (notre chaussée)", b0)
        val shown = b0.firstOrNull { it.second != null }?.second?.vma
        out.append("Vitesse affichée radar 80 : $shown\n")
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/radar-d824-noms.txt").writeText(out.toString())
        Radar.testRoads = null; Radar.testStreet = null
        assertTrue("radar d'en face : pas d'alerte", a.first == null)
        assertTrue("radar de notre chaussée : alerte", b.first != null)
        assertTrue("110 affiché ($shown)", shown == 110)
    }

    /** 05/12 19:23 : route à 50 qui croise la D824 (cap 34°), nom de notre route inconnu. */
    @Test
    fun d824_nom_inconnu_route_qui_croise() {
        val lines = listOf("ETD;80;43.740074;-1.035058")
        Radar.testRoads = mapOf(0 to "chemindumandillot|0|300|17|50\nd824|1|121|4|110\nd824|1|301|13|110")
        Radar.testStreet = ""
        Radar.loadFrom(lines)
        val a = summary("Route à 50 qui croise (cap 34°, nom inconnu)", drive(43.740074, -1.035058, 34f, 50, 2500, 1500))
        Radar.loadFrom(lines)
        val b = summary("D824 vers l'est (cap 121°, nom inconnu)", drive(43.740074, -1.035058, 121f, 110, 2500, 1500))
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/radar-nom-inconnu.txt").writeText(out.toString())
        Radar.testRoads = null; Radar.testStreet = null
        assertTrue("route qui croise : pas d'alerte", a.first == null)
        assertTrue("D824 : alerte", b.first != null)
    }
}
