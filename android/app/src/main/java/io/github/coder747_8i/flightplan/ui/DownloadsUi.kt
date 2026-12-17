package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.data.Area
import io.github.coder747_8i.flightplan.data.Tiles
import io.github.coder747_8i.flightplan.data.fmtBytes
import kotlinx.coroutines.launch

fun ago(ms: Long): String {
    if (ms <= 0) return "never"
    val m = (System.currentTimeMillis() - ms) / 60_000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
}

@Composable
private fun SectionsBlock(model: FlightModel) {
    val sec = model.sections
    val all by sec.all.collectAsState()
    val have by sec.have.collectAsState()
    val run by sec.run.collectAsState()
    val iap by sec.iap.collectAsState()
    val withMap by sec.withMap.collectAsState()
    val latest by sec.latestCycle.collectAsState()
    val sit by model.situation.collectAsState()
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    var more by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (all.isEmpty()) runCatching { sec.load() } }

    val view = model.mapArea?.invoke()
    val lat = sit.own?.lat ?: view?.centerLat
    val lon = sit.own?.lon ?: view?.centerLon
    val here = if (lat != null && lon != null) sec.at(lat, lon) else null

    SectionTitle("US sections")
    Text(
        "The country in boxes about 120 by 180 nm. One tap keeps everything for a box: every airport's diagram, departures, arrivals and minimums, and the base map with taxiways. The chart data above already covers the whole US.",
        Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = gray,
    )
    ToggleRow("Approach plates", iap, "Off if you have no GPS: skips the approaches (the bulk of the download) and keeps the rest") { sec.setIap(it) }
    ToggleRow("Base map to zoom 12", withMap, "Roads, towns and taxiway lines") { sec.setWithMap(it) }

    if (run.busy) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
            Text("${run.id} · ${run.name}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (run.total > 0) "${run.step}: ${run.done} of ${run.total}" else run.step + "…" + if (run.waiting > 0) " · ${run.waiting} more after this" else "",
                fontSize = 12.sp, color = gray,
            )
            if (run.total > 0) LinearProgressIndicator(progress = { run.done.toFloat() / run.total }, Modifier.fillMaxWidth().padding(top = 4.dp))
            OutlinedButton({ sec.cancel() }, Modifier.padding(top = 6.dp)) { Text("Cancel") }
        }
    }
    run.error?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }

    if (all.isEmpty()) Text("Loading the list from the server…", Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 13.sp, color = gray)
    else if (lat == null || lon == null) Text("Waiting for a position or a map view…", Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 13.sp, color = gray)
    else {
        val near = sec.nearest(lat, lon, if (more) 12 else 4)
        if (here != null) {
            val group = sec.withNeighbors(here)
            if (group.size > 1) Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                OutlinedButton({ sec.download(group.filter { sec.doneOf(it.id) == null || sec.outdated(sec.doneOf(it.id)!!) }.ifEmpty { group }) }, enabled = !run.busy) {
                    Text("This section and its ${group.size - 1} neighbors")
                }
            }
        }
        for (s in near) {
            val d = have.firstOrNull { it.id == s.id }
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${s.name}${if (s.id == here?.id) "  (you are here)" else ""}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${s.id} · ${s.airports} airports" + (if (withMap) " · map about ${fmtBytes(sec.mapBytes(s))}" else "") +
                            (if (d != null) " · " + (if (sec.outdated(d)) "out of date" else "on this phone") else ""),
                        fontSize = 12.sp, color = gray,
                    )
                }
                Button({ sec.download(listOf(s)) }, enabled = !run.busy) { Text(if (d == null) "Download" else if (sec.outdated(d) || d.iap != iap) "Update" else "Again") }
            }
        }
        if (!more) OutlinedButton({ more = true }, Modifier.padding(horizontal = 14.dp)) { Text("More nearby") }
    }

    if (have.isNotEmpty()) {
        Text("Sections on this phone", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        for (d in have) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${d.name}  ·  ${d.id}", fontSize = 15.sp)
                    Text(
                        "${d.files} files · ${fmtBytes(d.bytes)} · ${if (d.iap) "with approaches" else "no approaches"} · edition ${d.cycle}" +
                            (if (latest.isNotEmpty() && d.cycle != latest) " · out of date" else "") + (if (d.failed > 0) " · ${d.failed} failed" else ""),
                        fontSize = 12.sp, color = if (d.failed > 0) MaterialTheme.colorScheme.error else gray,
                    )
                }
                IconButton({ sec.delete(d.id) }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        }
    }
}

private const val MAX_TILES = 120_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsPanel(model: FlightModel) {
    val dl = model.downloads
    val pack by dl.pack.collectAsState()
    val useLocal by dl.useLocal.collectAsState()
    val live by dl.live.collectAsState()
    val regions by dl.regions.collectAsState()
    val sit by model.situation.collectAsState()
    val scope = rememberCoroutineScope()
    val gray = MaterialTheme.colorScheme.onSurfaceVariant

    var kind by remember { mutableStateOf("sat") }
    var areaKind by remember { mutableStateOf("view") }
    var radius by remember { mutableIntStateOf(25) }
    var zoom by remember(kind) { mutableStateOf(if (kind == "sat") 8f..14f else 6f..12f) }
    var note by remember { mutableStateOf<String?>(null) }

    val maxZ = if (kind == "sat") 16f else 14f
    val area: Area? = when (areaKind) {
        "view" -> model.mapArea?.invoke()
        "me" -> sit.own?.let { Tiles.around(it.lat, it.lon, radius.toDouble()) }
        else -> Tiles.around(model.nav.route.map { it.lat to it.lon }, 15.0)
    }
    val lo = zoom.start.toInt(); val hi = zoom.endInclusive.toInt()
    val tiles = area?.let { Tiles.count(it, lo, hi) } ?: 0
    val bytes = Tiles.estimateBytes(kind, tiles)

    Column(Modifier.verticalScroll(rememberScrollState())) {
        // ---- chart data
        SectionTitle("Chart data (airports, airspace, obstacles)")
        Text(
            when {
                pack.busy -> "Downloading… ${fmtBytes(pack.done)} of ${fmtBytes(pack.total)}"
                pack.localBytes > 0 && pack.outdated -> "On this phone: ${fmtBytes(pack.localBytes)}. A newer chart data set is on the server."
                pack.localBytes > 0 -> "On this phone: ${fmtBytes(pack.localBytes)}${if (pack.cycle.isNotEmpty()) " · cycle ${pack.cycle}" else ""}. The aviation layers work with no signal."
                pack.files.isNotEmpty() -> "Not on this phone yet: ${fmtBytes(pack.files.sumOf { it.size })} from your server. Join Wi-Fi first."
                else -> "Checking the server…"
            },
            Modifier.padding(horizontal = 18.dp), fontSize = 14.sp,
        )
        if (pack.busy) LinearProgressIndicator(progress = { if (pack.total > 0) pack.done.toFloat() / pack.total else 0f }, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp))
        pack.error?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pack.busy) OutlinedButton({ dl.cancelPack() }) { Text("Cancel") }
            else {
                Button({ dl.downloadPack() }, enabled = pack.files.isNotEmpty()) { Text(if (pack.localBytes == 0L) "Download" else if (pack.outdated) "Update" else "Download again") }
                if (pack.localBytes > 0) OutlinedButton({ dl.deletePack() }) { Text("Delete") }
                OutlinedButton({ scope.launch { dl.checkPack() } }) { Text("Check") }
            }
        }
        if (pack.localBytes > 0) ToggleRow("Use the copy on this phone", useLocal, "Off: read the chart from the server again") { dl.setUseLocal(it) }

        // ---- latest data
        SectionTitle("Latest data")
        Text(
            "TFRs and SIGMET/AIRMET advisories, as of ${ago(live.at)}" + if (live.at > 0) " · ${live.tfrs} TFR, ${live.sigmets} advisories" else "",
            Modifier.padding(horizontal = 18.dp), fontSize = 14.sp,
        )
        Text("They draw on the map and stay there with no signal. Turn them on or off under Layers.", Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = gray)
        live.error?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            Button({ scope.launch { runCatching { dl.refreshLive() } } }, enabled = !live.busy) { Text(if (live.busy) "Updating…" else "Update now") }
        }

        // ---- sections
        SectionsBlock(model)

        // ---- areas by range
        SectionTitle("Map areas")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(kind == "sat", { kind = "sat" }, label = { Text("Satellite") })
            FilterChip(kind == "base", { kind = "base" }, label = { Text("Base map") })
        }
        Text(
            if (kind == "sat") "USGS imagery of the US, kept on the phone for the area and zoom levels you pick. Choose Satellite under Layers to view it."
            else "The street map and terrain shading under the chart, for the area you pick.",
            Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 12.sp, color = gray,
        )
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(areaKind == "view", { areaKind = "view" }, label = { Text("This map view") })
            FilterChip(areaKind == "me", { areaKind = "me" }, label = { Text("Around me") })
            FilterChip(areaKind == "route", { areaKind = "route" }, label = { Text("Route") })
        }
        if (areaKind == "me") Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in listOf(10, 25, 50, 100)) FilterChip(radius == r, { radius = r }, label = { Text("$r nm") })
        }
        Text("Zoom ${lo}–${hi}  (${if (hi >= 13) "airport detail" else if (hi >= 10) "towns and fields" else "whole regions"})", Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp), fontSize = 13.sp)
        RangeSlider(zoom, { zoom = it }, Modifier.padding(horizontal = 18.dp), valueRange = 3f..maxZ, steps = (maxZ - 3f).toInt() - 1)
        val tooBig = tiles > MAX_TILES
        Text(
            when {
                area == null -> if (areaKind == "me") "Waiting for a position…" else if (areaKind == "route") "Fly a route first." else "The map isn't ready."
                tooBig -> "%,d tiles: too many. Pick a smaller area or lower the top zoom.".format(tiles)
                else -> "About %,d tiles, roughly ${fmtBytes(bytes)}.".format(tiles)
            },
            Modifier.padding(horizontal = 18.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = if (tooBig) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        note?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Button({
                val a = area ?: return@Button
                val where = when (areaKind) {
                    "me" -> "Around me"
                    "route" -> model.nav.name.ifBlank { "Route" }
                    else -> "Map view"
                }
                note = null
                dl.createRegion(kind, "${if (kind == "sat") "Satellite" else "Base map"} · $where · z$lo–$hi", a, lo, hi) { note = it }
            }, enabled = area != null && !tooBig && tiles > 0) { Text("Download this area") }
        }

        SectionTitle("On this phone")
        if (regions.isEmpty()) Text("No areas yet.", Modifier.padding(horizontal = 18.dp), fontSize = 14.sp, color = gray)
        for (r in regions) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                r.error != null -> r.error
                                r.complete -> "Done · ${fmtBytes(r.bytes)}"
                                r.active -> "Downloading… ${(r.fraction * 100).toInt()}% · ${fmtBytes(r.bytes)}"
                                else -> "Paused at ${(r.fraction * 100).toInt()}% · ${fmtBytes(r.bytes)}"
                            } ?: "",
                            fontSize = 12.sp, color = if (r.error != null) MaterialTheme.colorScheme.error else gray,
                        )
                    }
                    if (!r.complete) IconButton({ dl.setActive(r.id, !r.active) }) { Icon(if (r.active) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (r.active) "Pause" else "Resume") }
                    IconButton({ dl.deleteRegion(r.id) }) { Icon(Icons.Filled.Delete, "Delete") }
                }
                if (!r.complete && r.required > 0) LinearProgressIndicator(progress = { r.fraction }, Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
