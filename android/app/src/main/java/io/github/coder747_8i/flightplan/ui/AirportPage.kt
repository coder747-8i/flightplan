package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.data.Airport
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.plates.PlateFit
import io.github.coder747_8i.flightplan.plates.Plates
import io.github.coder747_8i.flightplan.wx.StationWx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class PlateRef(val code: String, val name: String, val pdf: String, val cycle: String, val airport: String)

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content?.takeIf { it != "null" && it.isNotBlank() }
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

/**
 * Everything about one airport on one page: weather, runways with today's wind, frequencies,
 * fuel and services, the FAA procedures, and remarks. Saved on the phone once opened.
 */
@Composable
fun AirportPage(model: FlightModel, id: String) {
    val sit by model.situation.collectAsState()
    val adsb by model.wx.adsb.collectAsState()
    val apt: Airport? = model.airports.value?.find(id)
    var info by remember(id) { mutableStateOf<JsonObject?>(null) }
    var plates by remember(id) { mutableStateOf<List<PlateRef>?>(null) }
    var wx by remember(id) { mutableStateOf<StationWx?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        info = runCatching { model.server.airportInfo(id, model.files) }.onFailure { error = "Details need the server once: ${it.message}" }.getOrNull()
        wx = model.wx.stations(listOf(id))[id] ?: adsb[id]
        plates = runCatching {
            val o = model.server.plates(id, model.files)
            val cycle = o.s("cycle").orEmpty()
            o["plates"]!!.jsonArray.map { e -> e.jsonObject.let { p -> PlateRef(p.s("code").orEmpty(), p.s("name").orEmpty(), p.s("pdf").orEmpty(), cycle, id) } }
        }.getOrElse { emptyList() }
    }
    val metar = (wx ?: adsb[id])?.metar
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(apt?.id ?: id, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(listOfNotNull(info?.s("name") ?: apt?.name, (info?.s("city") ?: apt?.city)?.let { c -> "$c, ${info?.s("state") ?: apt?.state}" }).joinToString(" · "), fontSize = 14.sp)
                }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable { model.airportPage.value = null }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close") }
            }
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                apt?.let { a -> Box(Modifier.weight(1f)) { DirectToButton { model.directTo(a); model.airportPage.value = null; model.tab.value = null } } }
            }
            error?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }

            // where it is from here
            sit.own?.let { o -> apt?.let { a ->
                Text("%s nm · %03d° to fly".format(fmtDist(Geo.distanceNm(o.lat, o.lon, a.lat, a.lon)), Geo.bearing(o.lat, o.lon, a.lat, a.lon).roundToInt() % 360) + (if (o.gsKt > 20) " · %s".format(fmtMinutes(Geo.distanceNm(o.lat, o.lon, a.lat, a.lon) / o.gsKt * 60)) else ""), Modifier.padding(horizontal = 18.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            } }

            Section("Weather")
            if (metar == null) Note("No current report from $id.")
            else Column(Modifier.fillMaxWidth().clickable { model.stationPage.value = id }.padding(horizontal = 18.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryChip(metar.cond.category)
                    Spacer(Modifier.width(8.dp))
                    Text("${metar.timeZ ?: ""} · ${wx?.source ?: "ADS-B"} · tap for the TAF", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                WxText(model, WxKind.METAR, metar.raw, Modifier.padding(vertical = 3.dp))
            }

            val i = info
            Section("Airport")
            val elev = i?.d("elev")?.roundToInt() ?: apt?.elev
            val tpa = i?.s("tpa")?.toIntOrNull() ?: i?.d("patternAltitude")?.roundToInt()
            Fact2("Elevation", elev?.let { "%,d ft".format(it) } ?: "—")
            Fact2("Pattern altitude", tpa?.let { "%,d ft MSL".format(it) } ?: elev?.let { "%,d ft MSL (standard 1,000 AGL)".format(it + 1000) } ?: "—")
            i?.s("magVar")?.let { Fact2("Magnetic variation", it) }
            Fact2("Tower", if (i?.get("towered")?.jsonPrimitive?.booleanOrNull ?: apt?.towered == true) "Towered" else "Non-towered")
            apt?.ctaf?.takeIf { it.isNotEmpty() }?.let { Fact2("CTAF", it) }
            val fuel = i?.get("fuel")?.let { runCatching { it.jsonArray.mapNotNull { f -> f.jsonObject.s("name") } }.getOrNull() }?.joinToString(", ")
            Fact2("Fuel", fuel?.ifEmpty { null } ?: apt?.fuel?.ifEmpty { null } ?: "None listed")
            i?.get("attendance")?.let { runCatching { it.jsonArray.joinToString("; ") { a -> listOfNotNull(a.jsonObject.s("month"), a.jsonObject.s("day"), a.jsonObject.s("hour")).joinToString(" ") } }.getOrNull() }
                ?.let { Fact2("Attended", if (it == "ALL ALL ALL") "Always" else it) }

            // runways, with the wind on each end from the current report
            val runways = i?.get("runways")?.let { runCatching { it.jsonArray.map { r -> r.jsonObject } }.getOrNull() }.orEmpty()
            if (runways.isNotEmpty()) {
                Section("Runways")
                val magVar = i?.s("magVar")?.let { v -> Regex("(\\d+)([EW])").find(v)?.let { m -> m.groupValues[1].toDouble() * (if (m.groupValues[2] == "E") 1 else -1) } } ?: 0.0
                for (r in runways) {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                        Text(
                            "${r.s("id")}  ·  %,d × %,d ft  ·  %s".format(r.d("len")?.roundToInt() ?: 0, r.d("width")?.roundToInt() ?: 0, surface(r.s("surface"))) + (r.s("lighting")?.let { "  ·  lights $it" } ?: ""),
                            fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        )
                        val ends = runCatching { r["ends"]!!.jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
                        for (e in ends) {
                            val trueHdg = e.d("trueHdg")
                            val wind = metar?.cond
                            val comp = if (trueHdg != null && wind?.windKt != null && wind.windDir != null && !wind.windVariable) {
                                val a = Math.toRadians(wind.windDir - trueHdg)
                                val spd = (wind.gustKt ?: wind.windKt).toDouble()
                                val head = spd * cos(a); val cross = spd * sin(a)
                                "  ·  " + (if (head >= 0) "head %.0f".format(head) else "TAIL %.0f".format(-head)) + ", cross %.0f %s".format(abs(cross), if (cross >= 0) "from right" else "from left")
                            } else ""
                            val mag = trueHdg?.let { ((it - magVar + 360) % 360).roundToInt() }
                            Text(
                                "Rwy ${e.s("id")}" + (mag?.let { "  %03d°M".format(if (it == 0) 360 else it) } ?: "") +
                                    (if (e.get("rightTraffic")?.jsonPrimitive?.booleanOrNull == true) "  ·  RIGHT traffic" else "") +
                                    (e.s("vgsi")?.let { "  ·  $it" } ?: "") + (e.s("ils")?.let { "  ·  ILS" } ?: "") + comp,
                                fontSize = 14.sp, color = if (comp.contains("TAIL")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            val freqs = i?.get("freqs")?.let { runCatching { it.jsonArray.map { f -> f.jsonObject } }.getOrNull() }.orEmpty()
            if (freqs.isNotEmpty()) {
                Section("Frequencies")
                for ((use, list) in freqs.groupBy { it.s("use") ?: "" }.entries.sortedBy { freqOrder(it.key) }) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp)) {
                        Text(useName(use, list.first().s("call")), Modifier.weight(1f), fontSize = 14.sp)
                        Text(list.mapNotNull { it.s("freq") }.distinct().joinToString("  "), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }

            Section("Plates")
            when {
                plates == null -> Note("Loading the procedures…")
                plates!!.isEmpty() -> Note("No FAA procedures for this airport (or the server couldn't reach the FAA).")
                else -> for ((code, list) in plates!!.groupBy { groupName(it.code) }.entries.sortedBy { groupOrder(it.key) }) {
                    Text(code, Modifier.padding(start = 18.dp, top = 8.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                    // each plate is a bordered button
                    for (p in list) Text(
                        p.name,
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                            .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                            .clickable { model.plate.value = p }.padding(horizontal = 14.dp, vertical = 11.dp),
                        fontSize = 16.sp,
                    )
                }
            }

            val remarks = i?.get("remarks")?.let { runCatching { it.jsonArray.mapNotNull { r -> r.jsonObject.s("plain") ?: r.jsonObject.s("text") } }.getOrNull() }.orEmpty()
            if (remarks.isNotEmpty()) {
                Section("Remarks")
                for (r in remarks.take(30)) Row(Modifier.padding(horizontal = 18.dp, vertical = 2.dp)) {
                    Text("•  ", fontSize = 14.sp)
                    WxText(model, WxKind.REMARK, r, size = 14)
                }
            }
        }
    }
}

private fun fmtDist(d: Double) = if (d < 10) "%.1f".format(d) else "%.0f".format(d)
private fun fmtMinutes(m: Double): String { val t = m.roundToInt(); return "%d:%02d".format(t / 60, t % 60) }

private fun surface(s: String?) = when (s?.uppercase()?.substringBefore("-")) {
    "ASPH" -> "asphalt"; "CONC" -> "concrete"; "TURF" -> "turf"; "GRVL" -> "gravel"; "DIRT" -> "dirt"; "WATER" -> "water"; null -> "—"; else -> s.lowercase()
}

private fun useName(use: String, call: String?): String {
    val u = use.uppercase()
    val what = when {
        "ATIS" in u -> "ATIS"; "AWOS" in u || "ASOS" in u -> "Weather"; "CTAF" in u -> "CTAF"; "UNICOM" in u -> "UNICOM"
        "LCL" in u || "TWR" in u -> "Tower"; "GND" in u -> "Ground"; "CD" in u || "CLNC" in u -> "Clearance"
        "APCH" in u || "DEP" in u -> "Approach / departure"; else -> use.lowercase().replaceFirstChar { it.uppercase() }
    }
    return if (call != null && what.startsWith("Approach")) "$what ($call)" else what
}

private fun freqOrder(use: String): Int {
    val u = use.uppercase()
    return when { "ATIS" in u || "AWOS" in u || "ASOS" in u -> 0; "CD" in u -> 1; "GND" in u -> 2; "LCL" in u || "TWR" in u -> 3; "CTAF" in u -> 4; "UNICOM" in u -> 5; "APCH" in u || "DEP" in u -> 6; else -> 9 }
}

private fun groupName(code: String) = when (code) {
    "APD" -> "Airport diagram"; "IAP" -> "Approaches"; "DP", "ODP" -> "Departures"; "STAR", "STR" -> "Arrivals"; "MIN" -> "Minimums"; "HOT", "LAH" -> "Hot spots / LAHSO"; else -> "Other"
}

private fun groupOrder(g: String) = listOf("Airport diagram", "Approaches", "Departures", "Arrivals", "Minimums", "Hot spots / LAHSO", "Other").indexOf(g)

@Composable
private fun Section(t: String) = Text(t.uppercase(), Modifier.padding(start = 18.dp, top = 16.dp, bottom = 4.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Note(t: String) = Text(t, Modifier.padding(horizontal = 18.dp, vertical = 2.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Fact2(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

// ---- the plate viewer -------------------------------------------------------------

private val INVERT = ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))

/**
 * A plate, full screen: pinch to zoom, drag to move. When the plate could be fitted to the map
 * (airport diagrams by their lat/lon ticks, approaches by their fixes), the airplane is drawn on
 * it at your position and track. Night mode shows it white on black.
 */
@Composable
fun PlateViewer(model: FlightModel, p: PlateRef) {
    val ctx = LocalContext.current
    val sit by model.situation.collectAsState()
    val nightApp by model.night.collectAsState()
    var dark by remember(p) { mutableStateOf(nightApp) }
    var bmp by remember(p) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var fit by remember(p) { mutableStateOf<PlateFit?>(null) }
    var status by remember(p) { mutableStateOf("Loading the plate…") }
    var zoom by remember(p) { mutableFloatStateOf(1f) }
    var pan by remember(p) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(p) {
        try {
            val file = model.server.plateFile(p.cycle, p.pdf)
            bmp = withContext(Dispatchers.Default) { Plates.render(file, 2000) }
            status = ""
            fit = withContext(Dispatchers.IO) { model.plateFit(ctx, file, p) }
        } catch (e: Exception) {
            status = "Couldn't open this plate: ${e.message}"
        }
    }
    Box(Modifier.fillMaxSize().background(if (dark) Color.Black else Color.White)) {
        val b = bmp
        if (b != null) {
            val img = remember(b) { b.asImageBitmap() }
            Canvas(Modifier.fillMaxSize().pointerInput(p) {
                detectTransformGestures { _, pn, z, _ ->
                    zoom = (zoom * z).coerceIn(1f, 6f)
                    pan = if (zoom == 1f) Offset.Zero else pan + pn
                }
            }) {
                val s = minOf(size.width / b.width, size.height / b.height)
                val w = b.width * s; val h = b.height * s
                val left = (size.width - w) / 2; val top = (size.height - h) / 2
                withTransform({ translate(pan.x, pan.y); scale(zoom, zoom, Offset(size.width / 2, size.height / 2)) }) {
                    drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(b.width, b.height), dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(w.toInt(), h.toInt()),
                        colorFilter = if (dark) ColorFilter.colorMatrix(INVERT) else null)
                    val f = fit; val o = sit.own
                    if (f != null && o != null) {
                        val (px, py) = f.toPage(o.lat, o.lon)
                        val x = left + (px / f.pageW * w).toFloat(); val y = top + (py / f.pageH * h).toFloat()
                        if (x in left..(left + w) && y in top..(top + h)) {
                            // the same size on screen at any zoom
                            val k = 0.85.dp.toPx() / zoom
                            // the Cessna 120, in blue so it stands out from the black-and-white plate
                            rotate(o.track.toFloat(), Offset(x, y)) {
                                val plane = io.github.coder747_8i.flightplan.map.c120(x, y, k).asComposePath()
                                drawPath(plane, Color(0xFF0B1B3A), style = Stroke(2.2f * k))
                                drawPath(plane, Color(0xFF1E6BFF))
                            }
                        }
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status, Modifier.align(Alignment.Center).padding(24.dp), color = if (dark) Color.White else Color.Black)
        // the bar: name, whether the airplane can be shown, night, close
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xCC0B0F14)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("${p.airport}  ${p.name}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                Text(
                    when {
                        bmp == null -> ""
                        fit?.kind == "grid" -> "Geo-referenced: your airplane is shown"
                        fit?.kind == "fixes" -> "Geo-referenced from ${fit!!.points} fixes (±%.1f nm)".format(fit!!.residualPt / (fit!!.kx / 60 / cos(Math.toRadians(fit!!.lat0))) )
                        else -> "Not geo-referenced: no position shown on this plate"
                    },
                    color = if (fit != null) Color(0xFF22C55E) else Color(0xFFC9D1DA), fontSize = 12.sp,
                )
            }
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { dark = !dark }, contentAlignment = Alignment.Center) {
                Icon(if (dark) Icons.Filled.LightMode else Icons.Filled.DarkMode, "Invert", tint = Color.White)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { model.plate.value = null }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Close", tint = Color.White)
            }
        }
    }
}
