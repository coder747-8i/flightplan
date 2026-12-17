package io.github.coder747_8i.flightplan.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.Situation
import io.github.coder747_8i.flightplan.data.Prefs
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.traffic.Threat
import io.github.coder747_8i.flightplan.traffic.TrafficLogic
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun SectionTitle(t: String) =
    Text(t.uppercase(), fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 18.dp, top = 12.dp, bottom = 4.dp))

@Composable
internal fun ToggleRow(label: String, on: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(horizontal = 18.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp)
            hint?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(on, onChange)
    }
}

// ---- Nearest ---------------------------------------------------------------------

@Composable
fun NearestPanel(model: FlightModel) {
    val sit by model.situation.collectAsState()
    val airports by model.airports.collectAsState()
    var query by remember { mutableStateOf("") }
    var publicOnly by remember { mutableStateOf(true) }
    val o = sit.own
    Column {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 14.dp), singleLine = true,
            placeholder = { Text("Search airports: id, name or city") },
        )
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(publicOnly, { publicOnly = !publicOnly }, label = { Text("Public only") })
        }
        val list = airports
        when {
            list == null -> Text("The airport list hasn't downloaded yet. Connect to the internet once and it's kept on the phone.", Modifier.padding(18.dp))
            query.isNotBlank() -> AirportList(model, list.search(query).map { a -> a to o?.let { Geo.distanceNm(it.lat, it.lon, a.lat, a.lon) } }, sit)
            o == null -> Text("Waiting for a GPS position…", Modifier.padding(18.dp))
            else -> AirportList(model, list.nearest(o.lat, o.lon, 60.0, publicOnly, home = model.homeBase.value).map { it.first to it.second }, sit)
        }
    }
}

@Composable
private fun AirportList(model: FlightModel, rows: List<Pair<io.github.coder747_8i.flightplan.data.Airport, Double?>>, sit: Situation) {
    val o = sit.own
    LazyColumn {
        items(rows, key = { it.first.faa + it.first.id }) { (a, d) ->
            Row(
                Modifier.fillMaxWidth().clickable { model.selectedAirport.value = a; model.tab.value = null }.padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(a.id, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (a.towered) Color(0xFF2C63B8) else MaterialTheme.colorScheme.primary)
                    Text(a.name, fontSize = 13.sp, maxLines = 1)
                    Text(
                        listOfNotNull(if (a.longestRwy > 0) "%,d ft".format(a.longestRwy) else null, a.ctaf.takeIf { it.isNotEmpty() }?.let { "CTAF $it" }, a.fuel.takeIf { it.isNotEmpty() }).joinToString(" · "),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (o != null && d != null) {
                    val brg = Geo.bearing(o.lat, o.lon, a.lat, a.lon)
                    Column(horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp).rotate((brg - o.track).toFloat()), tint = MaterialTheme.colorScheme.primary)
                            Text(" %s nm".format(if (d < 10) "%.1f".format(d) else "${d.roundToInt()}"), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }
                        Text("%03d°".format(brg.roundToInt() % 360), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Cockpit.magentaDay).clickable { model.directTo(a); model.tab.value = null }.padding(horizontal = 10.dp, vertical = 8.dp),
                ) { Text("D→", color = Color.White, fontWeight = FontWeight.Black) }
            }
            HorizontalDivider()
        }
    }
}

// ---- Routes ----------------------------------------------------------------------

@Composable
fun RoutesPanel(model: FlightModel) {
    val plans by model.plans.collectAsState()
    val syncing by model.syncing.collectAsState()
    val sit by model.situation.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(model::importFpl) }
    Column {
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ pick.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.FileOpen, null); Text("  Import .fpl") }
            OutlinedButton({ model.sync() }, enabled = !syncing) { Icon(Icons.Filled.Refresh, null); Text(if (syncing) "  Syncing…" else "  Sync") }
        }
        if (model.nav.active) {
            sit.routeRev // redraw when the leg changes
            Row(
                Modifier.padding(14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x22D4148C)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("FLYING", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(model.nav.name, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(model.nav.route.joinToString(" ") { it.id }, fontSize = 12.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column {
                    TextButton({ model.routeView.value = true; model.tab.value = null }) { Text("Route view") }
                    TextButton({ model.stopRoute() }) { Text("Stop") }
                }
            }
        }
        if (plans.isEmpty()) Text("No routes yet. Plan one in the web app, or import a Garmin .fpl file.", Modifier.padding(18.dp))
        LazyColumn {
            items(plans, key = { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clickable { model.fly(p); model.tab.value = null }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                        Text((p.routeText.ifEmpty { p.route.waypoints.joinToString(" ") { it.id } }), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        Text(
                            listOfNotNull(
                                if (p.local) "On this phone" else null,
                                p.distanceNm?.let { "${it.roundToInt()} nm" },
                                p.eteMin?.let { "%d:%02d".format(it.roundToInt() / 60, it.roundToInt() % 60) },
                                p.route.cruise?.let { "%,d ft".format(it) },
                            ).joinToString(" · "),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (p.local) Box(Modifier.size(40.dp).clickable { model.deleteLocal(p) }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Delete, "Remove") }
                    Text("Fly", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider()
            }
        }
    }
}

// ---- full-screen vertical route view -----------------------------------------------

/**
 * The route as a vertical strip, top to bottom: legs flown fade, the airplane sits on the
 * active leg where it is along it, and each waypoint shows course, distance and time.
 * Tap a waypoint to fly the leg to it; long press for Direct-To.
 */
@Composable
fun RouteView(model: FlightModel, sit: Situation) {
    val nav = model.nav
    val r = nav.route
    val o = sit.own
    val gs = o?.gsKt?.takeIf { it >= 20 }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().background(Cockpit.bar).padding(top = 34.dp, start = 18.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ROUTE", fontSize = 11.sp, color = Cockpit.barLabel, fontWeight = FontWeight.Bold)
                Text(nav.name.ifEmpty { "No active route" }, color = Cockpit.barText, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
            }
            TextButton({ model.routeView.value = false }) { Text("Map", color = Cockpit.magenta, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
        LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            items(r.size) { i ->
                val w = r[i]
                val done = i < nav.toIndex
                val isTo = i == nav.toIndex
                val prev = if (i > 0) r[i - 1] else null
                val leg = prev?.let { Geo.distanceNm(it.lat, it.lon, w.lat, w.lon) }
                val dtk = prev?.let { Geo.bearing(it.lat, it.lon, w.lat, w.lon) }
                // how far along the active leg we are, to place the airplane
                val frac = if (isTo && o != null && prev != null) {
                    val f = nav.from ?: (prev.lat to prev.lon)
                    val len = Geo.distanceNm(f.first, f.second, w.lat, w.lon).coerceAtLeast(0.01)
                    (Geo.alongTrackNm(f.first, f.second, w.lat, w.lon, o.lat, o.lon) / len).coerceIn(0.0, 1.0)
                } else null
                Row(Modifier.fillMaxWidth().height(if (i == 0) 64.dp else 96.dp).clickable { if (i > 0) model.activateLeg(i) }) {
                    Box(Modifier.width(56.dp).height(if (i == 0) 64.dp else 96.dp)) {
                        Canvas(Modifier.matchParentSize()) {
                            val x = size.width / 2
                            val dotY = size.height - 22.dp.toPx()
                            if (i > 0) drawLine(
                                if (done) Cockpit.magenta.copy(alpha = 0.35f) else Cockpit.magenta, Offset(x, 0f), Offset(x, dotY),
                                strokeWidth = if (isTo) 9.dp.toPx() else 5.dp.toPx(),
                            )
                            drawCircle(Color.White, 11.dp.toPx(), Offset(x, dotY))
                            drawCircle(if (done) Cockpit.magenta.copy(alpha = 0.4f) else Cockpit.magenta, 7.dp.toPx(), Offset(x, dotY))
                            if (frac != null) {
                                val y = dotY * frac.toFloat()
                                val s = 13.dp.toPx()
                                val plane = Path().apply {
                                    moveTo(x, y - s); lineTo(x + s * 0.85f, y + s * 0.8f); lineTo(x, y + s * 0.35f); lineTo(x - s * 0.85f, y + s * 0.8f); close()
                                }
                                drawPath(plane, Color(0xFF101418), style = Stroke(5.dp.toPx()))
                                drawPath(plane, Color.White)
                            }
                        }
                    }
                    Column(Modifier.weight(1f).padding(top = if (i == 0) 18.dp else 50.dp)) {
                        Text(w.id, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (isTo) MaterialTheme.colorScheme.primary else if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        if (w.name.isNotEmpty()) Text(w.name, fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (leg != null && dtk != null) Column(Modifier.padding(top = 30.dp, end = 8.dp), horizontalAlignment = Alignment.End) {
                        Text("%03d°  %s nm".format(dtk.roundToInt() % 360, if (leg < 10) "%.1f".format(leg) else "${leg.roundToInt()}"), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                        gs?.let { Text("%d:%02d".format((leg / it * 60).roundToInt() / 60, (leg / it * 60).roundToInt() % 60), fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (isTo) sit.nav?.let { Text("TO  %s nm".format(if (it.distNm < 10) "%.1f".format(it.distNm) else "${it.distNm.roundToInt()}"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
        }
    }
}


// ---- Layers ------------------------------------------------------------------------

@Composable
fun LayersPanel(model: FlightModel) {
    val layers by model.layers.collectAsState()
    val dcl by model.declutter.collectAsState()
    val base by model.baseMap.collectAsState()
    val shading by model.shading.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionTitle("Base map")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(base == "web", { model.setBaseMap("web") }, label = { Text("Web") })
            FilterChip(base == "chart", { model.setBaseMap("chart") }, label = { Text("Chart") })
            FilterChip(base == "garmin", { model.setBaseMap("garmin") }, label = { Text("Garmin topo") })
            FilterChip(base == "sat", { model.setBaseMap("sat") }, label = { Text("Satellite") })
        }
        Text(
            when (base) {
                "web" -> "Exactly the web app's map: the same airspace bands, shading, labels and colors."
                "garmin" -> "Terrain colored by elevation, Garmin style. No street map underneath."
                "sat" -> "USGS satellite imagery under the aviation layers. Save areas for offline use in the Downloads tab."
                else -> "The web chart with the phone's changes: airspace altitudes from further out, Class E floor labels, shading optional."
            },
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
        )
        SectionTitle("Aircraft icon")
        val scale by model.ownshipScale.collectAsState()
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Slider(scale, { model.setOwnshipScale((it * 10).roundToInt() / 10f) }, Modifier.weight(1f), valueRange = 0.5f..4f)
            Text("%.1f×".format(scale), Modifier.width(48.dp), fontSize = 14.sp)
        }
        SectionTitle("Airspace")
        // the Web map is the web's map exactly, shading and all
        if (base != "web") ToggleRow("Airspace shading", shading, "Off: outlines only, no blue or magenta fill (Chart and Garmin maps)") { model.setShading(it) }
        HomeBaseRow(model)
        SectionTitle("Declutter")
        Text(
            when (dcl) {
                0 -> "Showing everything."
                1 -> "DCLTR-1: land data off (roads, cities, borders)."
                2 -> "DCLTR-2: land data and airspace off."
                else -> "DCLTR-3: only your flight plan, ownship and traffic."
            } + " The Declutter button at the top right cycles the levels, as on a Garmin.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp),
        )
        SectionTitle("On the map")
        for ((k, label) in Prefs.LAYER_LABELS) ToggleRow(label, layers[k] ?: false) { model.setLayer(k, it) }
        Spacer(Modifier.height(16.dp))
    }
}

// ---- Traffic -----------------------------------------------------------------------

@Composable
fun TrafficPanel(model: FlightModel) {
    val sit by model.situation.collectAsState()
    val opts by model.trafficOptions.collectAsState()
    var range by remember { mutableStateOf(6) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (r in listOf(2, 6, 12, 24)) FilterChip(range == r, { range = r }, label = { Text("$r nm") })
        }
        TrafficRadar(sit, range, opts.relativeAltitude, Modifier.fillMaxWidth().aspectRatio(1f).padding(12.dp))
        val near = sit.traffic.sortedBy { it.distNm }.take(8)
        if (near.isEmpty()) Text(if (sit.stratux || sit.demo) "No traffic in the altitude band." else "Join your Stratux's Wi-Fi to see traffic.", Modifier.padding(horizontal = 18.dp))
        for (p in near) Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
            Text(p.t.callsign.ifEmpty { "%06X".format(p.t.address) }, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = if (p.threat == Threat.ALERT) Cockpit.amber else MaterialTheme.colorScheme.onSurface)
            Text("${p.clock} o'clk  %.1f nm  %s  %s".format(p.distNm, p.relAltFt?.let(TrafficLogic::relTag) ?: "---", p.t.speedKt?.let { "$it kt" } ?: ""), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        }
        SectionTitle("Show on each target")
        ToggleRow("Altitude relative to me", opts.relativeAltitude, "Off: pressure altitude as a flight level") { model.setTrafficOptions(opts.copy(relativeAltitude = it)) }
        ToggleRow("Climb / descent arrow", opts.trendArrow) { model.setTrafficOptions(opts.copy(trendArrow = it)) }
        ToggleRow("Callsign / tail number", opts.callsign) { model.setTrafficOptions(opts.copy(callsign = it)) }
        ToggleRow("Ground speed", opts.speed) { model.setTrafficOptions(opts.copy(speed = it)) }
        ToggleRow("Hide traffic on the ground", opts.hideGround) { model.setTrafficOptions(opts.copy(hideGround = it)) }
        SectionTitle("Altitude band")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((i, l) in listOf("Normal", "Above", "Below", "All").withIndex()) FilterChip(opts.band == i, { model.setTrafficOptions(opts.copy(band = i)) }, label = { Text(l) })
        }
        Text("Normal ±2,700 ft · Above −2,700 to +9,000 · Below −9,000 to +2,700", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp))
        SectionTitle("Voice")
        ToggleRow("Spoken callouts", opts.voice, "\"Traffic. Two o'clock. High. One mile.\"") { model.setTrafficOptions(opts.copy(voice = it)) }
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (nm in listOf(0, 1, 2, 3)) FilterChip(opts.voiceProximateNm == nm, { model.setTrafficOptions(opts.copy(voiceProximateNm = nm)) }, label = { Text(if (nm == 0) "Alerts only" else "Within $nm nm") })
        }
        Text("Advisories (within 0.5 nm and ±500 ft, or about to be) are always called. Close traffic within the chosen range and ±1,000 ft is called once.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        Spacer(Modifier.height(16.dp))
    }
}

/** A Garmin-style traffic page: ownship in the middle, track up, range rings. */
@Composable
fun TrafficRadar(sit: Situation, rangeNm: Int, relative: Boolean, modifier: Modifier) {
    val own = sit.own
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF0B0F14))) {
        val c = Offset(size.width / 2, size.height / 2)
        val R = size.minDimension / 2 - 12.dp.toPx()
        val ring = Color(0x5594A3B8)
        drawCircle(ring, R, c, style = Stroke(1.5.dp.toPx()))
        drawCircle(ring, R / 2, c, style = Stroke(1.dp.toPx()))
        for (k in 0 until 12) {
            val a = Math.toRadians(k * 30.0)
            drawLine(ring, Offset(c.x + (R - 8.dp.toPx()) * sin(a).toFloat(), c.y - (R - 8.dp.toPx()) * cos(a).toFloat()), Offset(c.x + R * sin(a).toFloat(), c.y - R * cos(a).toFloat()), 1.5.dp.toPx())
        }
        // ownship
        val s = 12.dp.toPx()
        val plane = Path().apply { moveTo(c.x, c.y - s); lineTo(c.x + s * 0.8f, c.y + s * 0.8f); lineTo(c.x, c.y + s * 0.3f); lineTo(c.x - s * 0.8f, c.y + s * 0.8f); close() }
        drawPath(plane, Color.White)
        if (own == null) return@Canvas
        for (p in sit.traffic) {
            if (p.distNm > rangeNm) continue
            val rel = Math.toRadians(p.bearing - own.track)
            val r = (p.distNm / rangeNm * R).toFloat()
            val pt = Offset(c.x + r * sin(rel).toFloat(), c.y - r * cos(rel).toFloat())
            val col = when (p.threat) { Threat.ALERT -> Cockpit.amber; Threat.PROXIMATE -> Cockpit.cyan; else -> Cockpit.cyan }
            val k = 10.dp.toPx()
            rotate(((if (p.t.trackValid) p.t.track else 0.0) - own.track).toFloat(), pt) {
                val arrow = Path().apply { moveTo(pt.x, pt.y - k); lineTo(pt.x + k * 0.75f, pt.y + k * 0.8f); lineTo(pt.x, pt.y + k * 0.4f); lineTo(pt.x - k * 0.75f, pt.y + k * 0.8f); close() }
                if (p.threat == Threat.OTHER) drawPath(arrow, col, style = Stroke(2.5.dp.toPx())) else drawPath(arrow, col)
            }
            if (p.threat == Threat.ALERT) drawCircle(col, k * 1.7f, pt, style = Stroke(2.dp.toPx()))
            val label = if (relative) p.relAltFt?.let(TrafficLogic::relTag) ?: "" else p.t.altFt?.let { "FL%03d".format(it / 100) } ?: ""
            drawContext.canvas.nativeCanvas.drawText(label, pt.x - 16.dp.toPx(), pt.y + 24.dp.toPx(), android.graphics.Paint().apply {
                color = android.graphics.Color.argb(255, (col.red * 255).toInt(), (col.green * 255).toInt(), (col.blue * 255).toInt())
                textSize = 13.sp.toPx(); isAntiAlias = true; typeface = android.graphics.Typeface.MONOSPACE
            })
        }
        drawContext.canvas.nativeCanvas.drawText("$rangeNm nm", c.x + 6.dp.toPx(), c.y - R + 18.dp.toPx(), android.graphics.Paint().apply {
            color = android.graphics.Color.argb(200, 148, 163, 184); textSize = 12.sp.toPx(); isAntiAlias = true
        })
    }
}

// ---- Tools -------------------------------------------------------------------------

@Composable
fun ToolsPanel(model: FlightModel) {
    val sit by model.situation.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    key(now) {}
    val p = model.prefs
    var onboard by remember { mutableStateOf(p.raw.getString("fuel.onboard", "25")!!) }
    var burn by remember { mutableStateOf(p.raw.getString("fuel.burn", "6")!!) }
    var reserve by remember { mutableStateOf(p.raw.getString("fuel.reserve", "30")!!) }
    fun save() = p.raw.edit().putString("fuel.onboard", onboard).putString("fuel.burn", burn).putString("fuel.reserve", reserve).apply()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionTitle("Time")
        val hms = DateTimeFormatter.ofPattern("HH:mm:ss")
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Column(Modifier.weight(1f)) {
                Text("UTC (ZULU)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(ZonedDateTime.now(ZoneId.of("UTC")).format(hms) + "Z", fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
            Column(Modifier.weight(1f)) {
                val z = ZonedDateTime.now()
                Text("LOCAL · ${z.zone.id.substringAfter('/')}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(z.format(hms), fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
        }
        SectionTitle("Fuel")
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField("On board (gal)", onboard, Modifier.weight(1f)) { onboard = it; save() }
            NumField("Burn (gal/h)", burn, Modifier.weight(1f)) { burn = it; save() }
            NumField("Reserve (min)", reserve, Modifier.weight(1f)) { reserve = it; save() }
        }
        val fob = onboard.toDoubleOrNull() ?: 0.0
        val gph = burn.toDoubleOrNull()?.takeIf { it > 0 }
        val resMin = reserve.toDoubleOrNull() ?: 0.0
        val n = sit.nav
        val gs = sit.own?.gsKt?.takeIf { it >= 20 }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
            if (gph == null) Text("Enter a fuel burn.")
            else {
                val endurance = fob / gph * 60
                // said the way a pilot says it: flying time, then the emergency fuel held back
                val flying = (endurance - resMin).coerceAtLeast(0.0).roundToInt()
                val emergency = minOf(resMin, endurance).roundToInt()
                Text(
                    "We have %d:%02d hours and %d min of emergency fuel".format(flying / 60, flying % 60, emergency),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp),
                )
                if (gs != null) Fact("Range at %d kt (less reserve)".format(gs.roundToInt()), "%d nm".format(((endurance - resMin).coerceAtLeast(0.0) / 60 * gs).roundToInt()))
                if (n?.destEteMin != null) {
                    val need = n.destEteMin / 60 * gph
                    val left = fob - need
                    Fact("Fuel to ${n.destId} (%.0f min)".format(n.destEteMin), "%.1f gal".format(need))
                    Fact("Landing with", "%.1f gal · %d min".format(left, (left / gph * 60).roundToInt()), if (left / gph * 60 < resMin) Cockpit.red else Cockpit.green)
                } else Text("With an active route and a ground speed, this shows the fuel to the destination and what you land with.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun NumField(label: String, v: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(v, { s -> onChange(s.filter { it.isDigit() || it == '.' }) }, modifier, singleLine = true, label = { Text(label, fontSize = 11.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

@Composable
private fun Fact(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = color)
    }
}

// ---- Settings ----------------------------------------------------------------------

@Composable
fun SettingsPanel(model: FlightModel) {
    val sit by model.situation.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionTitle("Server")
        Text(model.server.origin, Modifier.padding(horizontal = 18.dp), fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ model.sync() }) { Text("Sync now") }
            OutlinedButton({ model.signOut() }) { Text("Sign out") }
        }
        SectionTitle("Stratux")
        Text(
            when {
                sit.demo -> "Demo mode is running."
                sit.stratux && sit.stratuxGps -> "Connected. Position and traffic are coming from the Stratux."
                sit.stratux -> "Connected, but the Stratux has no GPS fix yet. Using the phone's GPS."
                else -> "Not connected. Join the Stratux's Wi-Fi network (stratux) and data starts arriving by itself."
            },
            Modifier.padding(horizontal = 18.dp), fontSize = 14.sp,
        )
        ToggleRow("Demo mode", sit.demo, "Pretend Stratux: flies the active route with traffic around, to try the app on the ground") { model.setDemo(it) }
        SectionTitle("About")
        Text("Flightplan Cockpit 0.2.0 · for situational awareness only. Not a substitute for an official briefing, current charts or see-and-avoid.", Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
    }
}

/** The home field: a private strip that is still drawn and listed like a public airport. */
@Composable
private fun HomeBaseRow(model: FlightModel) {
    val home by model.homeBase.collectAsState()
    var text by remember(home) { mutableStateOf(home) }
    val name = model.airports.value?.find(home)?.name
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Home base", fontSize = 16.sp)
            Text((name?.let { "$it · " } ?: "") + "always shown, even when private", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.OutlinedTextField(
            text, { text = it.uppercase().take(5); if (text.length >= 3 && model.airports.value?.find(text) != null) model.setHomeBase(text) },
            Modifier.width(110.dp), singleLine = true,
        )
    }
}
