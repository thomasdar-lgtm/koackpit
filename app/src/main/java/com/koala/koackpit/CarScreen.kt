package com.koala.koackpit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.Locale

private val Green = Color(0xFF2ECC71)
private val dayFmt get() = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)
/** Date d'un entretien, ou « Date inconnue ». */
private fun day(t: Long) = if (t > 0) dayFmt.format(t) else "Date inconnue"
private val monthFmt get() = SimpleDateFormat("MMMM yyyy", Locale.FRANCE)
private fun km(n: Int) = String.format(Locale.FRANCE, "%,d km", n).replace(' ', ' ').replace(' ', ' ')

/** Écran « Voiture » : la Golf (ouvrants en direct) et le carnet d'entretien. */
@Composable
fun CarScreen(onBack: () -> Unit, onCarInfo: () -> Unit) {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf(Carnet.load(ctx)) }
    fun update(d: Data) { data = d; Carnet.save(ctx, d) }
    var adding by remember { mutableStateOf<Kind?>(null) }        // dialogue d'ajout (type présélectionné)
    var showAdd by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Entry?>(null) }
    var editKm by remember { mutableStateOf(false) }

    // Compteur tenu à jour par le boîtier CAN (le chiffre saisi à la main ne bougeait plus)
    val canKm = CanBus.info.value?.odometer ?: 0
    LaunchedEffect(canKm) { if (canKm > 0 && canKm != data.odometer) update(data.copy(odometer = canKm)) }
    val info = CanBus.info.value
    CarScreenContent(
        data, CanBus.doors.value, onBack, onCarInfo, live = canKm > 0,
        battery = info?.battery?.takeIf { it in 5f..20f }, engineOn = (info?.rpm ?: 0) > 300,
        onAdd = { k -> adding = k; showAdd = true },
        onEntry = { removing = it },
        onOdometer = { editKm = true },
    )

    if (showAdd) AddDialog(data, adding, onDismiss = { showAdd = false }) { e, kind ->
        val kinds = data.kinds.map { if (it.id == kind.id) kind else it }
        update(Data(kinds, (data.entries + listOfNotNull(e)).sortedByDescending { it.km }, maxOf(data.odometer, e?.km ?: 0)))
        showAdd = false
    }
    removing?.let { e ->
        Confirm(
            "Supprimer cet entretien ?",
            "${data.kinds.firstOrNull { it.id == e.kind }?.name ?: e.kind} — ${day(e.date)} — ${km(e.km)}",
            "Supprimer", onDismiss = { removing = null },
        ) { update(data.copy(entries = data.entries - e)); removing = null }
    }
    if (editKm) NumberDialog("Kilométrage au compteur", data.odometer, onDismiss = { editKm = false }) {
        update(data.copy(odometer = it)); editKm = false
    }
}

private typealias Data = Carnet.Data

@Composable
fun CarScreenContent(
    data: Carnet.Data, doors: Int, onBack: () -> Unit, onCarInfo: () -> Unit,
    onAdd: (Kind?) -> Unit, onEntry: (Entry) -> Unit, onOdometer: () -> Unit,
    maintenance: Boolean = false, live: Boolean = false,
    battery: Float? = null, engineOn: Boolean = false,
) {
    // La Golf en plein écran ; l'entretien (avec le compteur) s'ouvre par son bouton en haut
    var showMaintenance by remember { mutableStateOf(maintenance) }
    val dues = remember(data) { Carnet.dues(data) }
    Column(Modifier.fillMaxSize().screenBg()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).darkBtnBg(CircleShape)
                    .clickable { if (showMaintenance) showMaintenance = false else onBack() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.ArrowBack, "Retour", tint = AccentOnDark, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(14.dp))
            Text(if (showMaintenance) "Entretien" else "Voiture", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black)
            if (!showMaintenance) {
                Spacer(Modifier.width(14.dp))
                Text(
                    if (doors == 0) "Tout est fermé" else Doors.label(doors),
                    color = if (doors == 0) Muted else AccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (showMaintenance) {
                Text(
                    "+  Ajouter", color = OnAccent, fontSize = 14.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.accentBg(RoundedCornerShape(50), glow = false).clip(RoundedCornerShape(50))
                        .clickable { onAdd(null) }.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            } else {
                // Pastille d'alerte si un entretien est dû ou proche
                val due = dues.count { it.state == DueState.LATE || it.state == DueState.SOON }
                Text(
                    "Entretien" + if (due > 0) "  ($due)" else "", color = OnAccent, fontSize = 14.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.accentBg(RoundedCornerShape(50), glow = false).clip(RoundedCornerShape(50))
                        .clickable { showMaintenance = true }.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "Car Info d'origine", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).darkBtnBg(RoundedCornerShape(50)).clickable(onClick = onCarInfo)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
        if (!showMaintenance) {
            // Golf en 3D : tourner au doigt, pincer pour zoomer, toucher une pièce pour sa fiche.
            // Pas d'arrondi autour : le moteur web de l'autoradio n'affiche rien dans une zone découpée en arrondi.
            // Voiture à gauche, tension de batterie et prochains entretiens à droite (0.20.24)
            Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // Voiture agrandie d'office (×1,25) : elle n'occupait qu'une partie de sa zone (02/12). Même de profil,
                // elle tient encore dans la largeur.
                Golf3D(doors, Modifier.weight(1f).fillMaxHeight(), startZoom = 1.25f, onHood = { showMaintenance = true })
                Column(Modifier.width(290.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BatteryCard(battery, engineOn)
                    NextDues(dues, data.odometer, Modifier.weight(1f)) { showMaintenance = true }
                }
            }
        } else Row(
            Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Compteur : relevé automatiquement par le boîtier CAN (sinon saisi à la main)
            Column(
                Modifier.width(230.dp).clip(RoundedCornerShape(18.dp)).cardBg(RoundedCornerShape(18.dp)).padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Compteur", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(if (data.odometer > 0) km(data.odometer) else "à renseigner", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (live) "relevé automatiquement" else "saisi à la main — toucher pour corriger",
                    color = Muted, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = if (live) Modifier else Modifier.clickable(onClick = onOdometer),
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).cardBg(RoundedCornerShape(18.dp)).padding(14.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(dues, key = { "d" + it.kind.id }) { d -> DueRow(d) { onAdd(d.kind) } }
                    if (data.entries.isNotEmpty()) item(key = "h") {
                        Text("Historique", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                    }
                    items(data.entries, key = { "e" + it.kind + it.date + it.km }) { e ->
                        EntryRow(e, data.kinds.firstOrNull { it.id == e.kind }?.name ?: e.kind) { onEntry(e) }
                    }
                }
            }
        }
    }
}

/**
 * Tension de la batterie (boîtier CAN, au centième de volt) et ce qu'elle veut dire : moteur tournant, l'alternateur
 * doit la tenir entre 13,5 et 14,8 V ; moteur arrêté, une batterie chargée est autour de 12,5 V.
 */
@Composable
private fun BatteryCard(v: Float?, engineOn: Boolean) {
    val warn = if (KTheme.day.value) Color(0xFFA35F00) else Color(0xFFFFB020)
    val (color, label) = when {
        v == null -> Muted to "Pas de donnée du boîtier"
        engineOn && v < 13.2f -> Red to "Ne charge pas"
        engineOn && v > 15f -> Red to "Charge trop forte"
        engineOn -> Green to "Charge normale"
        v < 12.0f -> Red to "À recharger"
        v < 12.4f -> warn to "Faible"
        else -> Green to "Bonne"
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).cardBg(RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Batterie", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(v?.let { String.format(Locale.FRANCE, "%.1f", it) } ?: "–", color = Ink, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text(" V", color = Muted, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 5.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.Black)
            if (v != null) Text(if (engineOn) "  · moteur tournant" else "  · moteur arrêté", color = Muted, fontSize = 12.sp)
        }
        // Dernier arrêt : ce que la batterie a perdu pendant que la voiture était coupée
        val ctx = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.runtime.LaunchedEffect(Unit) { BatteryWatch.load(ctx) }
        BatteryWatch.last.value?.let { r ->
            // Tension au démarrage (repère bonne / faible / à recharger) ; l'écart depuis la coupure n'est montré
            // que si la coupure s'est faite moteur arrêté (sinon c'était la tension de charge, écart faux, 13/12)
            val lbl = BatteryWatch.label(r.to)
            val c = when (lbl) { "à recharger" -> Red; "faible" -> warn; else -> Muted }
            Spacer(Modifier.height(6.dp))
            Text("Au démarrage, après ${BatteryWatch.duration(r.ms)} d'arrêt", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(String.format(Locale.FRANCE, "%.2f V · %s", r.to, lbl), color = c, fontSize = 13.sp, fontWeight = FontWeight.Black)
            if (!r.charging) Text(String.format(Locale.FRANCE, "%.2f V à la coupure (%+.2f V)", r.from, r.to - r.from),
                color = Muted, fontSize = 12.sp)
        }
    }
}

/** Prochains entretiens (les plus urgents d'abord), un appui ouvre l'Entretien complet. */
@Composable
private fun NextDues(dues: List<Due>, odometer: Int, modifier: Modifier, onOpen: () -> Unit) {
    val order = mapOf(DueState.LATE to 0, DueState.SOON to 1, DueState.NEVER to 3, DueState.OK to 2)
    val list = dues.sortedWith(compareBy({ order[it.state] }, { it.dueKm ?: Int.MAX_VALUE })).take(4)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).cardBg(RoundedCornerShape(18.dp)).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Entretien", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("Tout voir ›", color = AccentText, fontSize = 13.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(4.dp))
        for (d in list) {
            val (color, _) = when (d.state) {
                DueState.LATE -> Red to ""
                DueState.SOON -> (if (KTheme.day.value) Color(0xFFA35F00) else Color(0xFFFFB020)) to ""
                DueState.OK -> Green to ""
                DueState.NEVER -> Muted to ""
            }
            val left = d.dueKm?.let { it - odometer }
            val sub = when {
                d.last == null -> "jamais renseigné"
                left != null && odometer > 0 && left < 0 -> "dépassé de ${km(-left)}"
                left != null && odometer > 0 -> "dans ${km(left)}" + (d.dueDate?.let { " · " + monthFmt.format(it) } ?: "")
                d.dueDate != null -> monthFmt.format(d.dueDate)
                else -> ""
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.kind.name, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (sub.isNotEmpty()) Text(sub, color = if (d.state == DueState.LATE) color else Muted, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DueRow(d: Due, onClick: () -> Unit) {
    val (color, label) = when (d.state) {
        DueState.LATE -> Red to "Dépassé"
        DueState.SOON -> (if (KTheme.day.value) Color(0xFFA35F00) else Color(0xFFFFB020)) to "Bientôt"
        DueState.OK -> Green to "OK"
        DueState.NEVER -> Muted to "À renseigner"
    }
    val next = listOfNotNull(d.dueKm?.let { km(it) }, d.dueDate?.let { monthFmt.format(it) }).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Inset).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.kind.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                if (d.last == null) "Jamais renseigné — touche pour l'ajouter" else "Prochain : $next",
                color = Muted, fontSize = 12.sp,
            )
        }
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun EntryRow(e: Entry, name: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(day(e.date), color = Muted, fontSize = 13.sp, modifier = Modifier.width(88.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (e.note.isNotBlank()) Text(e.note, color = Muted, fontSize = 12.sp)
        }
        Text(km(e.km), color = Ink, fontSize = 13.sp)
    }
}

// ---------- Dialogues ----------

@Composable
private fun Sheet(content: @Composable () -> Unit) {
    Column(Modifier.width(520.dp).clip(RoundedCornerShape(20.dp)).background(BtnDark).border(1.dp, Yellow.copy(alpha = 0.4f), RoundedCornerShape(20.dp)).padding(18.dp)) {
        content()
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier, number: Boolean = false, onChange: (String) -> Unit) {
    Column(modifier) {
        Text(label, color = MutedOnDark, fontSize = 12.sp)
        BasicTextField(
            value, { onChange(if (number) it.filter(Char::isDigit).take(7) else it.take(80)) },
            singleLine = true, cursorBrush = SolidColor(Yellow),
            textStyle = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Navy).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun Buttons(ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End) {
        Text("Annuler", color = MutedOnDark, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 10.dp))
        Spacer(Modifier.width(8.dp))
        Text(ok, color = OnAccent, fontSize = 15.sp, fontWeight = FontWeight.Black, modifier = Modifier.clip(RoundedCornerShape(50)).background(Yellow).clickable(onClick = onOk).padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

/** Ajout d'un entretien (et réglage de l'intervalle de ce type). */
@Composable
private fun AddDialog(data: Carnet.Data, preset: Kind?, onDismiss: () -> Unit, onSave: (Entry?, Kind) -> Unit) {
    var kind by remember { mutableStateOf(preset ?: data.kinds.first()) }
    var date by remember { mutableStateOf(dayFmt.format(System.currentTimeMillis())) }
    var kmTxt by remember { mutableStateOf(if (data.odometer > 0) data.odometer.toString() else "") }
    var note by remember { mutableStateOf("") }
    var ivKm by remember(kind) { mutableStateOf(if (kind.km > 0) kind.km.toString() else "") }
    var ivMonths by remember(kind) { mutableStateOf(if (kind.months > 0) kind.months.toString() else "") }
    var error by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Sheet {
            Text("Ajouter un entretien", color = AccentOnDark, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(data.kinds, key = { it.id }) { k ->
                    val on = k.id == kind.id
                    Text(
                        k.name, color = if (on) OnAccent else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Yellow else Navy).clickable { kind = k }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Field("Date (jj/mm/aaaa, vide = inconnue)", date, Modifier.fillMaxWidth()) { date = it }
                    Text(
                        if (date.isBlank()) "Date inconnue ✓" else "Date inconnue",
                        color = if (date.isBlank()) OnAccent else AccentOnDark, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50))
                            .background(if (date.isBlank()) Yellow else Navy).clickable { date = "" }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Field("Kilométrage", kmTxt, Modifier.weight(1f), number = true) { kmTxt = it }
            }
            Spacer(Modifier.height(8.dp))
            Field("Note (garage, pièces, prix…)", note, Modifier.fillMaxWidth()) { note = it }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Intervalle (km, vide = aucun)", ivKm, Modifier.weight(1f), number = true) { ivKm = it }
                Field("Intervalle (mois)", ivMonths, Modifier.weight(1f), number = true) { ivMonths = it }
            }
            if (error.isNotEmpty()) Text(error, color = Red, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Buttons("Enregistrer", onDismiss) {
                val d = if (date.isBlank()) 0L else runCatching { dayFmt.apply { isLenient = false }.parse(date.trim())?.time }.getOrNull()
                val k = kmTxt.toIntOrNull()
                if (d == null) { error = "Date invalide (ex. 17/11/2026), ou touche « Date inconnue »"; return@Buttons }
                if (k == null) { error = "Kilométrage manquant"; return@Buttons }
                onSave(Entry(kind.id, d, k, note.trim()), kind.copy(km = ivKm.toIntOrNull() ?: 0, months = ivMonths.toIntOrNull() ?: 0))
            }
        }
    }
}

@Composable
private fun NumberDialog(title: String, value: Int, onDismiss: () -> Unit, onOk: (Int) -> Unit) {
    var txt by remember { mutableStateOf(if (value > 0) value.toString() else "") }
    Dialog(onDismissRequest = onDismiss) {
        Sheet {
            Text(title, color = AccentOnDark, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(10.dp))
            Field("Kilomètres", txt, Modifier.fillMaxWidth(), number = true) { txt = it }
            Buttons("Enregistrer", onDismiss) { txt.toIntOrNull()?.let(onOk) }
        }
    }
}

@Composable
private fun Confirm(title: String, text: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Sheet {
            Text(title, color = AccentOnDark, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(8.dp))
            Text(text, color = Color.White, fontSize = 15.sp)
            Buttons(ok, onDismiss, onOk)
        }
    }
}
