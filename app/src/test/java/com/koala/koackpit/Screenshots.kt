package com.koala.koackpit

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Captures des écrans au format réel de l'autoradio (1280×720 à 240 dpi), générées sur GitHub sans la voiture.
 * Elles servent à vérifier le rendu avant chaque livraison visuelle.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w853dp-h440dp-land-hdpi")
open class Screenshots {
    /** Préfixe des fichiers ("" = nuit, "J-" = toutes les vues refaites en mode jour, "B-" = nuit Bordeaux). */
    open val p = ""
    open fun theme() {}
    @org.junit.Before fun nuitParDefaut() { KTheme.day.value = false; DayNight.panel.value = false; KTheme.style.value = 0; KTheme.accent.value = 0; KTheme.cover.value = null; KTheme.palette.value = 0; theme() }

    private val media = MediaInfo("Chandelier", "Sia", playing = true)

    private fun fakeIcon(c: Int): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888).apply {
        val cv = android.graphics.Canvas(this)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = c }
        cv.drawRoundRect(android.graphics.RectF(4f, 4f, 92f, 92f), 24f, 24f, p)
        p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(48f, 48f, 20f, p)
    }

    @Test
    fun applis() = captureRoboImage("build/screens/${p}applis.png") { Scaled {
        val cols = listOf(0xFF33CCFF, 0xFFEF5350, 0xFF66BB6A, 0xFFFFA726, 0xFFAB47BC, 0xFF26A69A, 0xFF5C6BC0, 0xFF8D6E63).map { it.toInt() }
        val names = listOf("com.waze" to "Waze", "deezer.android.app" to "Deezer", "com.google.android.apps.maps" to "Maps",
            "com.spotify.music" to "Spotify", "com.koala.koackpit.updater" to "Koackpit Mise à jour", "org.videolan.vlc" to "VLC",
            "com.android.chrome" to "Chrome", "com.vivaldi.browser" to "Vivaldi", "com.android.launcher3" to "Bureau autoradio",
            "com.android.settings" to "Paramètres", "android.car.app.bt" to "Bluetooth", "android.car.app.radio" to "Radio",
            "android.car.app.car_settings" to "Réglage de la voiture", "android.car.app.canbus" to "CarCanbus",
            "com.android.gallery3d" to "Galerie", "android.car.app.video_backcar" to "Caméra de recul", "com.android.soundrecorder" to "Magnétophone")
        Box(Modifier.fillMaxSize().screenBg()) {
            AppDrawerContent(names.mapIndexed { i, (pk, l) -> LaunchApp(pk, "$pk.Main", l, fakeIcon(cols[i % cols.size])) }.sortedBy { it.label.lowercase() }, {}, {})
        }
    } }

    @Test
    fun reception_telephone() = captureRoboImage("build/screens/${p}reception-telephone.png") { Scaled {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().screenBg().padding(20.dp), horizontalAlignment = androidx.compose.ui.Alignment.End) {
            for (st in listOf(
                InboxOverlay.State("Réception de KoalaTV.apk · 45 %", 0.45f),
                InboxOverlay.State("Installation de KoalaTV.apk…", null),
                InboxOverlay.State("✓ « KoalaTV » installée", null),
                InboxOverlay.State("KoalaTV.apk : installation de « KoalaTV » refusée (INSTALL_FAILED_…)", null, true),
            )) {
                androidx.compose.ui.viewinterop.AndroidView(factory = { InboxOverlay.build(it, st) })
                androidx.compose.foundation.layout.Spacer(Modifier.height(14.dp))
            }
        }
    } }

    @Test
    fun accueil() = captureRoboImage("build/screens/${p}accueil.png") { Scaled {
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 2)
        HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {}, speedKmh = 0, onHomeAddr = {}, onWorkAddr = {})
    } }

    @Test
    fun accueil_mise_a_jour() = captureRoboImage("build/screens/${p}accueil-maj.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            UpdateChip(Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 20.dp, bottom = 20.dp), "0.6.7", null, "") {}
        }
    } }

    @Test
    fun accueil_guidage() = captureRoboImage("build/screens/${p}accueil-guidage.png") { Scaled {
        HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {},
            speedKmh = 48, car = CarStats(45, 690, 16.5f, false), onHomeAddr = {}, onWorkAddr = {})
    } }

    @Test
    fun accueil_meteo() = captureRoboImage("build/screens/${p}accueil-meteo.png") { Scaled {
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 3)
        PhoneLink.battery.value = 64 to false
        val w = Weather.Forecast(3, 14, "Pluie vers 21:30", true, listOf(
            Weather.Hour("22 h", 61, 13, 70), Weather.Hour("23 h", 80, 12, 85), Weather.Hour("00 h", 3, 12, 30), Weather.Hour("01 h", 2, 11, 10)))
        HomeContent("21:04", "Mercredi 18 novembre", "Waze", media, RailActions(), {}, {}, {}, {},
            speedKmh = 87, car = CarStats(45, 690, 13.5f, true), onHomeAddr = {}, onWorkAddr = {}, weather = w, limit = 80)
    } }

    @Test
    fun accueil_porte() = captureRoboImage("build/screens/${p}accueil-porte.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            DoorAlert(Doors.FL or Doors.TRUNK, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp))
        }
    } }

    @Test
    fun conduite_porte() = captureRoboImage("build/screens/${p}conduite-porte.png") { Scaled {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(2f).fillMaxHeight().background(Color(0xFF2A3F5C)))
            Box(Modifier.width(285.dp).fillMaxHeight()) {
                DrivePanel("17:42", media, {}, {}, {}, {}, {}, {}, {}, {}, null, limit = 80)
                DoorAlert(Doors.FR, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 60.dp), compact = true)
            }
        }
    } }

    /** Planche de la Golf en grand : fermée, porte conducteur, deux portes + coffre, tout ouvert. */
    @Test
    fun golf() = captureRoboImage("build/screens/${p}golf.png") { Scaled {
        Row(Modifier.fillMaxSize().screenBg().padding(16.dp)) {
            for (m in listOf(0, Doors.FL, Doors.FL or Doors.RR or Doors.TRUNK, 31, Doors.HOOD))
                CarTopView(m, Modifier.weight(1f).fillMaxHeight())
        }
    } }

    private val carnet = run {
        fun d(s: String) = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.FRANCE).parse(s)!!.time
        Carnet.Data(
            Carnet.DEFAULT_KINDS,
            listOf(
                Entry("vidange", d("12/03/2026"), 182_400, "Garage du coin, huile 5W30"),
                Entry("ct", d("04/12/2024"), 171_900),
                Entry("air", d("20/05/2024"), 165_000),
                Entry("distribution", 0L, 140_200, "Kit + pompe à eau"),
            ),
            196_850,
        )
    }

    @Test
    fun voiture() = captureRoboImage("build/screens/${p}voiture.png") { Scaled {
        BatteryWatch.last.value = BatteryWatch.Rest((7 * 3600 + 43 * 60) * 1000L, 12.20f, 11.80f, false)
        CarScreenContent(carnet, Doors.FL, {}, {}, {}, {}, {}, battery = 14.2f, engineOn = true)
    } }

    @Test
    fun voiture_batterie_faible() = captureRoboImage("build/screens/${p}voiture-batterie-faible.png") { Scaled {
        BatteryWatch.last.value = BatteryWatch.Rest((21 * 3600 + 33 * 60) * 1000L, 13.50f, 12.15f, true)
        CarScreenContent(carnet, 0, {}, {}, {}, {}, {}, battery = 12.2f, engineOn = false)
    } }

    @Test
    fun voiture_entretien() = captureRoboImage("build/screens/${p}voiture-entretien.png") { Scaled {
        CarScreenContent(carnet, 0, {}, {}, {}, {}, {}, maintenance = true, live = true)
    } }

    @Test
    fun voiture_vide() = captureRoboImage("build/screens/${p}voiture-vide.png") { Scaled {
        CarScreenContent(Carnet.Data(Carnet.DEFAULT_KINDS, emptyList(), 0), 0, {}, {}, {}, {}, {})
    } }

    @Test
    fun allegement() = captureRoboImage("build/screens/${p}allegement.png") { Scaled {
        val items = Slim.CANDIDATES.mapIndexed { i, c -> SlimItem(c, "android.car.app.exemple$i", enabled = i % 4 != 0) }
        SlimContent(items, null, "", {}, {}, {})
    } }

    @Test
    fun reglages() = captureRoboImage("build/screens/${p}reglages.png") { Scaled {
        Box(Modifier.fillMaxSize().screenBg()) {
            SettingsContent(Targets.WAZE, { true }, "0.10.7", null, false, {}, {}, {}, {}, {})
        }
    } }

    @Test
    fun accueil_sans_musique() = captureRoboImage("build/screens/${p}accueil-vide.png") { Scaled {
        HomeContent("17:42", "Jeudi 12 novembre", "Google Maps", MediaInfo(), RailActions(), {}, {}, {}, {})
    } }

    /** Conduite : GPS (simulé en gris) à gauche sur les 2/3, panneau Koackpit à droite. */
    @Test
    fun conduite() = captureRoboImage("build/screens/${p}conduite.png") { Scaled {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(2f).fillMaxHeight().background(Color(0xFF2A3F5C)))
            Box(Modifier.width(285.dp).fillMaxHeight()) {
                DrivePanel("17:42", media, {}, {}, {}, {}, {}, {}, {}, {}, null, limit = 80)
            }
        }
    } }

    @Test
    fun conduite_moitie() = captureRoboImage("build/screens/${p}conduite-moitie.png") { Scaled {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF2A3F5C)))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                DrivePanel("17:42", media.copy(sourceIsBt = false), {}, {}, {}, {}, {}, {}, {}, {}, {}, limit = 130)
            }
        }
    } }

    private val diagApps = listOf(
        AppEntry("android.car.app.canbus", "CarCanbus", true, emptyList(), 9_437_184L, carInfo = true, vendor = true),
        AppEntry("com.waze", "Waze", false, emptyList(), 150_000_000L, carInfo = false, vendor = false),
    )

    @Test
    fun diagnostic() = captureRoboImage("build/screens/${p}diagnostic.png") { Scaled {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().screenBg().padding(16.dp)) {
            DiagHeader(2, {}, {}, {}, {}, {})
        }
    } }

    // 0.20.3 : avancement du relevé voiture visible
    private fun releve(name: String, msg: String) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().screenBg().padding(16.dp)) {
            DiagHeader(3, {}, {}, {}, {}, {})
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            androidx.compose.material3.Text(msg, color = Ink, fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(19f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.fillMaxSize().background(Card, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(14.dp))
        }
    } }
    @Test fun diagnostic_releve_en_cours() = releve("diagnostic-releve-en-cours",
        "Relevé voiture EN COURS : 7:42 restantes · 1234 lignes enregistrées.\n\nTu peux quitter cet écran et utiliser l'autoradio : le relevé continue. Reviens ici pour voir où il en est ; un message s'affichera aussi à la fin.")
    @Test fun diagnostic_boutons() = releve("diagnostic-boutons",
        "Test des boutons EN COURS (20 s) : tourne la 2e molette lentement dans un sens, puis dans l'autre, puis appuie dessus. Essaie aussi les autres boutons.\n\nKEYCODE_MEDIA_NEXT (code 87, scan 0) appui\nKEYCODE_MEDIA_NEXT (code 87, scan 0) relâché")
    @Test fun diagnostic_releve_fini() = releve("diagnostic-releve-fini",
        "Relevé voiture TERMINÉ à 06:52 · 2345 lignes enregistrées.\n\nAppuie sur « Créer le fichier » pour préparer le diagnostic à m'envoyer (le relevé est dedans).")

    @Test
    fun diagnostic_fichier() = captureRoboImage("build/screens/${p}diagnostic-fichier.png") { Scaled {
        val f = java.io.File.createTempFile("koackpit-diag", ".zip")
        ExportPanel(diagApps, emptyList(), false, null, "", f, "http://192.168.43.12:8080/koackpit-diag.zip", "Téléchargements/Koackpit/koackpit-diag.zip",
            "Envoyé sur le S25 : touche la notification.",
            {}, {}, {}, {}, qr = qrBitmap("http://192.168.43.12:8080/koackpit-diag.zip"))
    } }

    @Test
    fun diagnostic_creer() = captureRoboImage("build/screens/${p}diagnostic-creer.png") { Scaled {
        ExportPanel(diagApps, emptyList(), false, null, "", null, null, null, null, {}, {}, {}, {})
    } }

    private fun appel(name: String, call: CallOverlay.Call) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> CallOverlay.build(ctx, call) {} },
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp),
            )
        }
    } }

    private fun volume(name: String, level: Int) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> VolumeOverlay.build(ctx, level, 40) },
                Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
            )
        }
    } }
    @Test fun volume_12() = volume("volume-12", 12)
    private fun volumeAccent(name: String, accent: Int, day: Boolean) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        KTheme.day.value = day; KTheme.palette.value = 0; KTheme.style.value = 0; KTheme.accent.value = accent
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> VolumeOverlay.build(ctx, 18, 40) },
                Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
            )
        }
    } }
    private fun volumeStyle(name: String, style: Int, day: Boolean) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        KTheme.day.value = day; KTheme.palette.value = 0; KTheme.style.value = 0; KTheme.accent.value = 15
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> VolumeOverlay.build(ctx, 18, 40, style) },
                Modifier.align(if (style == 1) androidx.compose.ui.Alignment.CenterEnd else androidx.compose.ui.Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp),
            )
        }
    } }
    @Test fun vol_style_0() = volumeStyle("vol-style-0", 0, false)
    @Test fun vol_style_1() = volumeStyle("vol-style-1", 1, false)
    @Test fun vol_style_2() = volumeStyle("vol-style-2", 2, false)
    @Test fun vol_style_3() = volumeStyle("vol-style-3", 3, false)
    @Test fun vol_style_1j() = volumeStyle("vol-style-1-jour", 1, true)
    @Test fun vol_style_2j() = volumeStyle("vol-style-2-jour", 2, true)
    @Test fun vol_style_3j() = volumeStyle("vol-style-3-jour", 3, true)
    @Test fun volume_bordeaux() = volumeAccent("volume-bordeaux", 16, false)
    @Test fun volume_bleu_golf() = volumeAccent("volume-bleu-golf", 15, false)
    @Test fun volume_bordeaux_jour() = volumeAccent("volume-bordeaux-jour", 16, true)
    @Test fun volume_0() = volume("volume-0", 0)

    @Test fun appel_entrant() = appel("appel-entrant", CallOverlay.Call(5, "Cindy", "06 12 34 56 78", 0, true))
    @Test fun appel_en_cours() = appel("appel-en-cours", CallOverlay.Call(6, "Garage Dupont", "05 58 00 00 00", 83, true))
    @Test fun appel_clavier() = appel("appel-clavier", CallOverlay.Call(6, "Service client", "3900", 45, true, keypad = true, typed = "12"))
    @Test fun appel_vocal() = appel("appel-vocal", CallOverlay.Call(6, null, "+33612345678", 12, true, vocal = true))

    @Test
    fun paroles() = captureRoboImage("build/screens/${p}paroles.png") { Scaled {
        val l = Lyrics.parse("[00:10.00]Première ligne de la chanson\n[00:14.50]La ligne chantée en ce moment\n[00:19.00]Et celle qui arrive juste après\n[00:23.00]Encore une")
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().screenBg()) {
            androidx.compose.foundation.layout.Box(Modifier.weight(2f).fillMaxHeight().background(Color(0xFF2A3F5C)))
            androidx.compose.foundation.layout.Column(Modifier.weight(1f).fillMaxHeight().padding(8.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                LyricsLines(l, 1, big = false, modifier = Modifier.height(64.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.height(30.dp))
                PhoneBattery(78 to false)
                PhoneBattery(15 to false)
                PhoneBattery(54 to true)
            }
        }
    } }

    @Test
    fun paroles_grand() = captureRoboImage("build/screens/${p}paroles-grand.png") { Scaled {
        val l = Lyrics.parse("[00:10.00]Première ligne de la chanson\n[00:14.50]La ligne chantée en ce moment\n[00:19.00]Et celle qui arrive juste après")
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().screenBg(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            LyricsLines(l, 1, big = true, modifier = Modifier.fillMaxSize())
        }
    } }

    @Test
    fun message() = captureRoboImage("build/screens/${p}message.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {})
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> NotifOverlay.build(ctx, NotifOverlay.Notif("WhatsApp", "Cindy", "J'arrive dans 10 minutes, tu veux que je prenne du pain ?", false)) {} },
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp),
            )
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> NotifOverlay.build(ctx, NotifOverlay.Notif("Téléphone", "Garage Dupont", "", true)) {} },
                Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 12.dp),
            )
        }
    } }

    @Test
    fun accueil_paroles() = captureRoboImage("build/screens/${p}accueil-paroles.png") { Scaled {
        val l = Lyrics.parse((1..8).joinToString("\n") { "[00:%02d.00]Ligne de paroles numéro $it pour l'essai".format(it * 4) })
        HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {}, lyricsOpen = true, lyricsPreview = l)
    } }

    @Test
    fun accueil_bouton_paroles() = captureRoboImage("build/screens/${p}accueil-bouton-paroles.png") { Scaled {
        HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {}, lyricsPreview = emptyList())
    } }

    @Test
    fun musique_plein_ecran() = captureRoboImage("build/screens/${p}musique.png") { Scaled {
        DrivePanel("17:42", media, {}, {}, {}, {}, {}, {}, {}, {}, null, limit = 80)
    } }

    private val generique = MediaInfo(title = "Titre du morceau", artist = "Nom de l'artiste", playing = true)
    private val meteo = Weather.Forecast(3, 14, "Pluie vers 21:30", true, emptyList())

    private fun accueilJour(name: String, palette: Int, accent: Int = 0, panel: Boolean = false) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        KTheme.day.value = true; KTheme.palette.value = palette; KTheme.accent.value = accent; DayNight.panel.value = panel
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 3)
        HomeContent("14:04", "Jeudi 19 novembre", "Waze", generique, RailActions(), {}, {}, {}, {},
            speedKmh = 87, car = CarStats(45, 690, 13.5f, true), weather = meteo, limit = 80)
    } }

    @Test fun jour_gris_bleu() = accueilJour("jour-gris-bleu", 0)
    @Test fun jour_sable() = accueilJour("jour-sable", 1)
    @Test fun jour_ardoise_bleu() = accueilJour("jour-ardoise-bleu", 2, accent = 1)
    @Test fun jour_affichage() = accueilJour("jour-affichage", 0, panel = true)

    @Test
    fun nuit_affichage() = captureRoboImage("build/screens/${p}nuit-affichage.png") { Scaled {
        KTheme.day.value = false; KTheme.palette.value = 0; KTheme.accent.value = 0; DayNight.panel.value = true
        HomeContent("21:04", "Jeudi 19 novembre", "Waze", generique, RailActions(), {}, {}, {}, {},
            speedKmh = 87, car = CarStats(45, 690, 13.5f, true), weather = meteo, limit = 80)
    } }

    @Test
    fun jour_reglages() = captureRoboImage("build/screens/${p}jour-reglages.png") { Scaled {
        KTheme.day.value = true; KTheme.palette.value = 0; KTheme.accent.value = 0
        Box(Modifier.fillMaxSize().background(Bg)) {
            SettingsContent(Targets.WAZE, { true }, "0.14.0", null, false, {}, {}, {}, {}, {})
        }
    } }

    @Test
    fun nuit_reglages() = captureRoboImage("build/screens/${p}nuit-reglages.png") { Scaled {
        KTheme.day.value = false; KTheme.palette.value = 0; KTheme.accent.value = 0
        Box(Modifier.fillMaxSize().background(Bg)) {
            SettingsContent(Targets.WAZE, { true }, "0.14.0", null, false, {}, {}, {}, {}, {})
        }
    } }

    @Test
    fun jour_musique() = captureRoboImage("build/screens/${p}jour-musique.png") { Scaled {
        KTheme.day.value = true; KTheme.palette.value = 0; KTheme.accent.value = 0
        DrivePanel("14:04", generique, {}, {}, {}, {}, {}, {}, {}, {}, null)
    } }

    @Test
    fun jour_appel() = captureRoboImage("build/screens/${p}jour-appel.png") { Scaled {
        KTheme.day.value = true; KTheme.palette.value = 0; KTheme.accent.value = 0
        Box(Modifier.fillMaxSize()) {
            HomeContent("14:04", "Jeudi 19 novembre", "Waze", generique, RailActions(), {}, {}, {}, {}, weather = meteo)
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> CallOverlay.build(ctx, CallOverlay.Call(6, "Garage", "05 58 00 00 00", 83, true)) {} },
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp),
            )
        }
    } }

    // ---------- 0.15.0 : styles et teintes profondes ----------
    private fun nuitStyle(name: String, style: Int, accent: Int, day: Boolean = false) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        KTheme.day.value = day; KTheme.palette.value = 0; KTheme.style.value = style; KTheme.accent.value = accent
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 3)
        HomeContent("21:04", "Jeudi 19 novembre", "Waze", generique, RailActions(), {}, {}, {}, {},
            speedKmh = 78, car = CarStats(45, 690, 13.5f, true), weather = meteo, limit = 80)
    } }
    @Test fun s_classique() = nuitStyle("s-classique", 0, 0)
    @Test fun s_bleu_golf() = nuitStyle("s-bleu-golf", 0, 15)
    @Test fun s_bordeaux() = nuitStyle("s-bordeaux", 0, 16)
    @Test fun s_degrade() = nuitStyle("s-degrade", 1, 2)
    @Test fun s_metal() = nuitStyle("s-metal", 2, 14)
    @Test fun s_metal_bleu() = nuitStyle("s-metal-bleu-golf", 2, 15)
    @Test fun s_pochette() = nuitStyle("s-pochette", 3, 7)
    @Test fun s_verre() = nuitStyle("s-verre", 4, 11)
    @Test fun s_jour_bordeaux() = nuitStyle("s-jour-bordeaux", 0, 16, day = true)
    @Test fun s_jour_bleu() = nuitStyle("s-jour-bleu-golf", 2, 15, day = true)

    @Test
    fun s_reglages() = captureRoboImage("build/screens/${p}s-reglages.png") { Scaled {
        KTheme.day.value = false; KTheme.style.value = 2; KTheme.accent.value = 16
        Box(Modifier.fillMaxSize().screenBg()) {
            SettingsContent(Targets.WAZE, { true }, "0.15.0", null, false, {}, {}, {}, {}, {})
        }
    } }

    @Test
    fun s_appel_bordeaux() = captureRoboImage("build/screens/${p}s-appel-bordeaux.png") { Scaled {
        KTheme.day.value = false; KTheme.style.value = 0; KTheme.accent.value = 16
        Box(Modifier.fillMaxSize()) {
            HomeContent("21:04", "Jeudi 19 novembre", "Waze", generique, RailActions(), {}, {}, {}, {}, weather = meteo)
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> CallOverlay.build(ctx, CallOverlay.Call(5, "Cindy", "06 12 34 56 78", 0, true)) {} },
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp),
            )
        }
    } }

    // ---------- 0.16.0 : Réglages par catégories ----------
    private fun reglagesShot(name: String, initial: String?) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 3)
        Box(Modifier.fillMaxSize().screenBg()) {
            SettingsContent(Targets.WAZE, { it == Targets.WAZE }, "0.16.0", null, false, {}, {}, {}, {}, {},
                homeOn = true, initial = initial)
        }
    } }
    @Test fun r_tuiles() = reglagesShot("r-tuiles", null)
    @Test fun r_theme() = reglagesShot("r-theme", "theme")
    @Test fun r_autoradio() = reglagesShot("r-autoradio", "autoradio")
    @Test fun r_son() = reglagesShot("r-son", "son")

    // ---------- 0.19.0 : zones de danger ----------
    private fun accueilRadar(name: String, a: Radar.Alert, speed: Int) = captureRoboImage("build/screens/${p}$name.png") { Scaled {
        LinkStatus.state.value = Links(bt = true, wifi = true, wifiLevel = 3)
        HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {},
            speedKmh = speed, car = CarStats(45, 690, 13.5f, true), weather = meteo, limit = a.vma, radar = a)
    } }
    @Test fun radar_accueil() = accueilRadar("radar-accueil", Radar.Alert("Vitesse", 80, 1400, false), 78)
    @Test fun radar_exces() = accueilRadar("radar-exces", Radar.Alert("Vitesse", 80, 650, true), 92)
    @Test fun radar_appel() = captureRoboImage("build/screens/${p}radar-appel.png") { Scaled {
        Box(Modifier.fillMaxSize()) {
            HomeContent("17:42", "Jeudi 12 novembre", "Waze", media, RailActions(), {}, {}, {}, {},
                speedKmh = 78, car = CarStats(45, 690, 13.5f, true), weather = meteo, limit = 80, radar = Radar.Alert("Vitesse", 80, 1400, false))
            androidx.compose.ui.viewinterop.AndroidView(
                { ctx -> CallOverlay.build(ctx, CallOverlay.Call(5, "Cindy", "06 12 34 56 78", 0, true)) {} },
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 12.dp),
            )
        }
    } }
    @Test fun radar_feu() = accueilRadar("radar-feu", Radar.Alert("Feu rouge", null, 250, false), 42)

    @Test
    fun radar_conduite() = captureRoboImage("build/screens/${p}radar-conduite.png") { Scaled {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(2f).fillMaxHeight().background(Color(0xFF2A3F5C)))
            Box(Modifier.width(285.dp).fillMaxHeight()) {
                DrivePanel("17:42", media, {}, {}, {}, {}, {}, {}, {}, {}, null, limit = 110, radar = Radar.Alert("Vitesse moyenne", 110, 3200, false))
            }
        }
    } }
}

/** Toutes les vues en mode jour (préfixe J-) : vérifie que rien n'est illisible sur fond clair. */
class ScreenshotsJour : Screenshots() {
    override val p = "J-"
    override fun theme() { KTheme.day.value = true }
}

/** Toutes les vues de nuit avec une teinte profonde (préfixe B-, Bordeaux). */
class ScreenshotsBordeaux : Screenshots() {
    override val p = "B-"
    override fun theme() { KTheme.accent.value = 16 }
}
