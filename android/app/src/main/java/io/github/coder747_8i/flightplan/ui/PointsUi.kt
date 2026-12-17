package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.data.UserPoint

@Composable
fun PointsPanel(model: FlightModel) {
    val draft by model.draftPoint.collectAsState()
    val pts by model.userPoints.all.collectAsState()
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    val d = draft
    if (d != null) { PointEditor(model, d, isNew = pts.none { it.id == d.id }); return }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionTitle("My waypoints and landing strips")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ model.newPointHere(false) }) { Text("Waypoint here") }
            OutlinedButton({ model.newPointHere(true) }) { Text("Strip here") }
        }
        Text("Or press and hold the map where you want one.", Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 12.sp, color = gray)
        if (pts.isEmpty()) Text("None yet.", Modifier.padding(horizontal = 18.dp), fontSize = 14.sp, color = gray)
        for (p in pts.sortedBy { it.name.lowercase() }) {
            Column(Modifier.fillMaxWidth().clickable { model.draftPoint.value = p }.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(p.name.ifBlank { "(no name)" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    (if (p.isStrip) "Strip" + (p.headingDeg?.let { " ${"%03d".format(it)}°" } ?: "") + (p.lengthFt?.let { " · %,d ft".format(it) } ?: "") + (if (p.surface.isNotBlank()) " · ${p.surface}" else "") else "Waypoint") +
                        " · %.4f, %.4f".format(p.lat, p.lon),
                    fontSize = 12.sp, color = gray,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

private val SURFACES = listOf("Grass", "Dirt", "Gravel", "Sand", "Asphalt", "Snow")

@Composable
private fun PointEditor(model: FlightModel, d: UserPoint, isNew: Boolean) {
    var name by remember(d.id) { mutableStateOf(d.name) }
    var strip by remember(d.id) { mutableStateOf(d.isStrip) }
    var lat by remember(d.id) { mutableStateOf("%.5f".format(d.lat)) }
    var lon by remember(d.id) { mutableStateOf("%.5f".format(d.lon)) }
    var elev by remember(d.id) { mutableStateOf(d.elevFt?.toString().orEmpty()) }
    var hdg by remember(d.id) { mutableStateOf(d.headingDeg?.toString().orEmpty()) }
    var len by remember(d.id) { mutableStateOf(d.lengthFt?.toString().orEmpty()) }
    var wid by remember(d.id) { mutableStateOf(d.widthFt?.toString().orEmpty()) }
    var surf by remember(d.id) { mutableStateOf(d.surface) }
    var notes by remember(d.id) { mutableStateOf(d.notes) }
    val la = lat.toDoubleOrNull(); val lo = lon.toDoubleOrNull()
    val valid = name.isNotBlank() && la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0
    val num = KeyboardOptions(keyboardType = KeyboardType.Number)
    val dec = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    fun build() = d.copy(
        name = name.trim(), kind = if (strip) "strip" else "waypoint", lat = la ?: d.lat, lon = lo ?: d.lon,
        elevFt = elev.toIntOrNull(), headingDeg = if (strip) hdg.toIntOrNull()?.let { ((it % 360) + 360) % 360 } else null,
        lengthFt = if (strip) len.toIntOrNull() else null, widthFt = if (strip) wid.toIntOrNull() else null,
        surface = if (strip) surf else "", notes = notes.trim(),
    )

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (isNew) "New ${if (strip) "landing strip" else "waypoint"}" else "Edit", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!strip, { strip = false }, label = { Text("Waypoint") })
            FilterChip(strip, { strip = true }, label = { Text("Landing strip") })
        }
        OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(lat, { lat = it }, Modifier.weight(1f), label = { Text("Latitude") }, singleLine = true, keyboardOptions = dec, isError = la == null)
            OutlinedTextField(lon, { lon = it }, Modifier.weight(1f), label = { Text("Longitude") }, singleLine = true, keyboardOptions = dec, isError = lo == null)
        }
        OutlinedTextField(elev, { elev = it.filter { c -> c.isDigit() || c == '-' } }, Modifier.fillMaxWidth(), label = { Text("Elevation (ft)") }, singleLine = true, keyboardOptions = num)
        if (strip) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(hdg, { hdg = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = { Text("Heading °") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(len, { len = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), label = { Text("Length ft") }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(wid, { wid = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("Width ft") }, singleLine = true, keyboardOptions = num)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in SURFACES.take(3)) FilterChip(surf == s, { surf = if (surf == s) "" else s }, label = { Text(s) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in SURFACES.drop(3)) FilterChip(surf == s, { surf = if (surf == s) "" else s }, label = { Text(s) })
            }
            Text("The strip is drawn to scale on the map along its heading, centered on the point.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes") }, minLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ model.userPoints.save(build()); model.draftPoint.value = null }, enabled = valid) { Text("Save") }
            OutlinedButton({ model.draftPoint.value = null }) { Text("Cancel") }
        }
        if (!isNew) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ val p = build(); model.userPoints.save(p); model.directTo(p.toWaypoint()); model.draftPoint.value = null; model.tab.value = null }, enabled = valid) { Text("Direct To") }
                OutlinedButton({ model.flyTo.value = Triple(d.lat, d.lon, 13.0); model.tab.value = null }) { Text("Show on map") }
                TextButton({ model.userPoints.delete(d.id); model.draftPoint.value = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
