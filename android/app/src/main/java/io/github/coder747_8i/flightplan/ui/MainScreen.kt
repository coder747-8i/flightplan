package io.github.coder747_8i.flightplan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Slider
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.Situation
import io.github.coder747_8i.flightplan.Tab
import io.github.coder747_8i.flightplan.map.ChartMap
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.traffic.Threat
import io.github.coder747_8i.flightplan.traffic.TrafficLogic
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private fun Tab.icon(): ImageVector = when (this) {
    Tab.Nearest -> Icons.Filled.NearMe
    Tab.Routes -> Icons.Filled.Route
    Tab.Layers -> Icons.Filled.Layers
    Tab.Weather -> Icons.Filled.Cloud
    Tab.Traffic -> Icons.Filled.Radar
    Tab.Briefing -> Icons.Filled.Description
    Tab.Notepad -> Icons.Filled.EditNote
    Tab.Tracks -> Icons.Filled.Timeline
    Tab.Points -> Icons.Filled.PinDrop
    Tab.Downloads -> Icons.Filled.Download
    Tab.Tools -> Icons.Filled.Build
    Tab.Settings -> Icons.Filled.Settings
}

@Composable
fun MainScreen(model: FlightModel) {
    val sit by model.situation.collectAsState()
    val tab by model.tab.collectAsState()
    val routeView by model.routeView.collectAsState()
    val apt by model.selectedAirport.collectAsState()
    val msg by model.message.collectAsState()
    val measure by model.measure.collectAsState()
    val drawn by model.drawRunways.collectAsState()
    val profileShown by model.profileShown.collectAsState()
    val profileFull by model.profileFull.collectAsState()
    val stationPage by model.stationPage.collectAsState()
    val airportPage by model.airportPage.collectAsState()
    val plate by model.plate.collectAsState()
    val pb by model.playback.collectAsState()

    LaunchedEffect(msg) { if (msg != null) { delay(4000); model.message.value = null } }
    BackHandler(tab != null || apt != null || measure != null || drawn != null || pb != null || profileFull || stationPage != null || airportPage != null || plate != null) {
        when {
            plate != null -> model.plate.value = null
            stationPage != null -> model.stationPage.value = null
            airportPage != null -> model.airportPage.value = null
            profileFull -> model.profileFull.value = false
            tab != null -> model.tab.value = null
            apt != null -> model.selectedAirport.value = null
            drawn != null -> model.cancelDrawStrip()
            measure != null -> model.measure.value = null
            else -> model.playback.value = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val screenH = maxHeight
        ChartMap(model, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp)) {
            // top: menu, recenter, orientation, declutter, measure, the same size as NRST and
            // spread evenly from edge to edge; status underneath on the left
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
                TopButtons(model)
                Status(sit)
            }
            Column(Modifier.align(Alignment.TopCenter).padding(top = 72.dp, start = 40.dp, end = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TrafficBanner(sit)
                msg?.let { Toast(it) }
            }
            // bottom: airport card, ruler controls, or Nearest + numbers
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                when {
                    apt != null -> AirportCard(model, apt!!, sit)
                    drawn != null -> DrawBar(model, drawn!!.size)
                    measure != null -> MeasureBar(model, measure!!.size)
                    pb != null -> PlaybackBar(model, pb!!)
                    else -> {
                        if (profileShown && model.nav.active) ProfilePanel(model, sit, full = false, Modifier.fillMaxWidth().height(ProfileDockHeight).padding(bottom = 4.dp))
                        BottomLeft(model, sit)
                    }
                }
            }
        }
        AnimatedVisibility(tab != null, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            tab?.let { MenuSheet(model, it, screenH) }
        }
        if (profileFull) ProfilePanel(model, sit, full = true, Modifier.fillMaxSize())
        airportPage?.let { AirportPage(model, it) }
        stationPage?.let { StationPage(model, it) }
        plate?.let { PlateViewer(model, it) }
        if (routeView) RouteView(model, sit)
    }
}

// ---- outlined controls: no backgrounds, so the whole phone is map -------------------

private val Ink = Color.White
private val Halo = Color(0xFF0B0F14)

@Composable
private fun HaloText(text: String, size: TextUnit, color: Color = Ink, mono: Boolean = false, weight: FontWeight = FontWeight.Bold, modifier: Modifier = Modifier) {
    val stroke = with(LocalDensity.current) { size.toPx() * 0.13f }
    val base = TextStyle(fontSize = size, fontWeight = weight, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default)
    Box(modifier) {
        Text(text, style = base.copy(color = Halo, drawStyle = Stroke(width = stroke, join = StrokeJoin.Round)), maxLines = 1)
        Text(text, style = base.copy(color = color), maxLines = 1)
    }
}

@Composable
private fun HaloIcon(icon: ImageVector, desc: String?, tint: Color = Ink, size: Dp = 30.dp, modifier: Modifier = Modifier) {
    Box(modifier) {
        val d = 1.1.dp
        for ((x, y) in listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)) {
            Icon(icon, null, tint = Halo, modifier = Modifier.size(size).offset(d * x, d * y))
        }
        Icon(icon, desc, tint = tint, modifier = Modifier.size(size))
    }
}

@Composable
private fun MapControl(
    icon: ImageVector, desc: String, label: String? = null, tint: Color = Ink, iconRotation: Float = 0f,
    size: Dp = 52.dp, iconSize: Dp = if (label != null) 26.dp else 32.dp, labelSize: TextUnit = 11.sp, onClick: () -> Unit,
) {
    Column(
        Modifier.size(size).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        HaloIcon(icon, desc, tint, iconSize, Modifier.rotate(iconRotation))
        if (label != null) HaloText(label, labelSize, tint)
    }
}

@Composable
private fun Status(sit: Situation) {
    Column(Modifier.padding(start = 10.dp)) {
        if (sit.demo) HaloText("DEMO — not real traffic", 12.sp, Cockpit.amber)
        else if (sit.stratux) HaloText(if (sit.stratuxGps) "STRATUX" else "STRATUX · NO GPS", 12.sp, if (sit.stratuxGps) Cockpit.green else Cockpit.amber)
        when {
            sit.own == null -> HaloText("NO POSITION", 12.sp, Cockpit.red)
            !sit.stratuxGps && !sit.demo -> HaloText("PHONE GPS", 12.sp)
        }
        if (sit.stratux || sit.demo) HaloText("${sit.traffic.size} TFC", 12.sp, Cockpit.cyan)
    }
}

/** The big controls: NRST at the bottom and the whole top row share this size. */
@Composable
private fun BigControl(icon: ImageVector, desc: String, label: String, tint: Color = Ink, onClick: () -> Unit) =
    MapControl(icon, desc, label = label, tint = tint, size = 58.dp, iconSize = 31.dp, labelSize = 10.sp, onClick = onClick)

@Composable
private fun TopButtons(model: FlightModel) {
    val follow by model.follow.collectAsState()
    val trackUp by model.trackUp.collectAsState()
    val dcl by model.declutter.collectAsState()
    val measuring = model.measure.collectAsState().value != null
    // MENU on the left; the map controls grouped close together on the right, across from it
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BigControl(Icons.Filled.Menu, "Menu", "MENU") { model.openMenu() }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        BigControl(if (follow) Icons.Filled.GpsFixed else Icons.Filled.MyLocation, if (follow) "Following" else "Center on me", "CENTER", if (follow) Cockpit.magenta else Ink) {
            model.follow.value = true
        }
        BigControl(Icons.Filled.Navigation, if (trackUp) "Track up" else "North up", if (trackUp) "TRK UP" else "N UP") { model.toggleTrackUp() }
        BigControl(Icons.Filled.FilterList, "Declutter", if (dcl == 0) "DCLTR" else "DCLTR-$dcl", if (dcl > 0) Cockpit.magenta else Ink) { model.cycleDeclutter() }
        val prof by model.profileShown.collectAsState()
        BigControl(Icons.Filled.Landscape, "Vertical profile", "PROFILE", if (prof) Cockpit.magenta else Ink) { model.setProfileShown(!prof) }
        BigControl(Icons.Filled.Straighten, "Measure", "MEASURE", if (measuring) Cockpit.magenta else Ink) {
            if (measuring) model.measure.value = null else model.startMeasure()
        }
        }
    }
}

@Composable
private fun BottomLeft(model: FlightModel, sit: Situation) {
    val toDest by model.numbersToDest.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val n = sit.nav
    val dist = n?.let { if (toDest) it.destDistNm else it.distNm }
    val ete = n?.let { if (toDest) it.destEteMin else it.eteMin }
    val target = n?.let { if (toDest) it.destId else it.toId }
    // NRST, GS, DIS, ETE spread evenly from one edge of the screen to the other
    Row(Modifier.fillMaxWidth().padding(end = 28.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        BigControl(Icons.Filled.NearMe, "Nearest", "NRST") { model.openTab(Tab.Nearest) }
        Field("GS", sit.own?.let { "${it.gsKt.roundToInt()}" } ?: "---", "kt", valueSize = 34.sp)
        val toggle = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = n != null) { model.setNumbersToDest(!toDest) }
        Field(if (target != null) "DIS → $target" else "DIS", dist?.let(::fmtNm) ?: "---", "nm", valueSize = 28.sp, modifier = toggle, labelColor = if (target != null) Cockpit.magenta else null)
        Field(if (toDest) "ETE" else "ETE next", ete?.let(::fmtMin) ?: "--:--", valueSize = 28.sp, modifier = toggle)
    }
}

@Composable
private fun Field(label: String, value: String, unit: String = "", valueSize: TextUnit = 21.sp, modifier: Modifier = Modifier, labelColor: Color? = null) {
    Column(modifier.padding(bottom = 4.dp)) {
        HaloText(label, 12.sp, labelColor ?: Color(0xFFD8DEE6))
        Row(verticalAlignment = Alignment.Bottom) {
            HaloText(value, valueSize, mono = true)
            if (unit.isNotEmpty()) HaloText(unit, 10.sp, Color(0xFFD8DEE6), modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
    }
}

/** Replay controls: play/pause, a scrubber over the whole track, speed, and what the airplane was doing. */
@Composable
private fun PlaybackBar(model: FlightModel, pb: io.github.coder747_8i.flightplan.PlaybackState) {
    val fix = pb.player.at(pb.posMs)
    fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    Surface(Modifier.fillMaxWidth().padding(8.dp), shape = RoundedCornerShape(14.dp), shadowElevation = 8.dp, tonalElevation = 2.dp) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pb.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1)
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { model.playback.value = null }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close replay") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Cockpit.magentaDay).clickable {
                    model.playbackUpdate { if (!it.playing && it.posMs >= it.player.durationMs) it.copy(posMs = 0, playing = true) else it.copy(playing = !it.playing) }
                }, contentAlignment = Alignment.Center) { Icon(if (pb.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (pb.playing) "Pause" else "Play", tint = Color.White) }
                Slider(
                    pb.posMs.toFloat(), { v -> model.playbackUpdate { it.copy(posMs = v.toLong(), follow = true) } },
                    Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..pb.player.durationMs.coerceAtLeast(1).toFloat(),
                )
            }
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("${clock(pb.posMs)} / ${clock(pb.player.durationMs)}", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                Text(listOfNotNull(fix?.altFt?.let { "%,d ft".format(it) }, fix?.gsKt?.let { "${it.roundToInt()} kt" }, fix?.let { "%03d°".format(it.track.roundToInt() % 360) }).joinToString("  "), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (sp in listOf(1, 2, 5, 10, 30, 60, 120)) FilterChip(pb.speed == sp, { model.playbackUpdate { it.copy(speed = sp) } }, label = { Text("${sp}×") })
            }
        }
    }
}

@Composable
private fun DrawBar(model: FlightModel, runways: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HaloText(
            if (runways == 0) "Draw the runway with the S Pen, end to end" else "$runways runway${if (runways > 1) "s" else ""} drawn. Draw another, or tap Done",
            14.sp, modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        MapControl(Icons.Filled.Undo, "Undo", label = "UNDO") { model.drawRunways.value = model.drawRunways.value?.dropLast(1) }
        MapControl(Icons.Filled.Close, "Cancel", label = "CANCEL") { model.cancelDrawStrip() }
        MapControl(Icons.Filled.Check, "Done", label = "DONE") { model.finishDrawStrip() }
    }
}

@Composable
private fun MeasureBar(model: FlightModel, points: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HaloText(if (points == 0) "Tap the map to start" else if (points == 1) "Tap the next point" else "Tap to add a leg", 14.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
        MapControl(Icons.Filled.Undo, "Undo", label = "UNDO") { model.measure.value = model.measure.value?.dropLast(1) }
        MapControl(Icons.Filled.Delete, "Clear", label = "CLEAR") { model.measure.value = emptyList() }
        MapControl(Icons.Filled.Check, "Done", label = "DONE") { model.measure.value = null }
    }
}

private fun fmtNm(d: Double) = if (d < 10) "%.1f".format(d) else "${d.roundToInt()}"
private fun fmtMin(m: Double): String { val t = m.roundToInt(); return "%d:%02d".format(t / 60, t % 60) }

@Composable
private fun TrafficBanner(sit: Situation) {
    val p = sit.traffic.filter { it.threat == Threat.ALERT }.minByOrNull { it.distNm } ?: return
    val rel = p.relAltFt?.let { "  " + TrafficLogic.relTag(it) + (p.t.vsFpm?.let { v -> if (v >= 500) "↑" else if (v <= -500) "↓" else "" } ?: "") } ?: ""
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Cockpit.amber).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("TRAFFIC", fontWeight = FontWeight.Black, fontSize = 18.sp, color = Color.Black)
        Spacer(Modifier.width(10.dp))
        Text("${p.clock} o'clock  ${fmtNm(p.distNm)} nm$rel", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.Black, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Toast(text: String) {
    Text(
        text, Modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xE61B2128)).padding(horizontal = 12.dp, vertical = 8.dp),
        color = Cockpit.barText, fontSize = 14.sp,
    )
}

// ---- the menu: half or full screen, remembered ----------------------------------------

@Composable
private fun MenuSheet(model: FlightModel, tab: Tab, screenH: Dp) {
    val full by model.sheetFull.collectAsState()
    val night by model.night.collectAsState()
    var drag by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val target = if (full) screenH else screenH * 0.5f
    val dragDp = with(density) { drag.toDp() }
    val h by animateDpAsState((target - dragDp).coerceIn(screenH * 0.2f, screenH), label = "sheet")
    val handle = Modifier.pointerInput(full) {
        detectVerticalDragGestures(
            onDragEnd = {
                val moved = with(density) { drag.toDp() }
                when {
                    moved < (-48).dp -> model.setSheetFull(true)
                    moved > 48.dp && full -> model.setSheetFull(false)
                    moved > 48.dp -> model.tab.value = null
                }
                drag = 0f
            },
            onDragCancel = { drag = 0f },
        ) { _, dy -> drag += dy }
    }
    Surface(
        Modifier.fillMaxWidth().height(h),
        shape = if (full) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp), tonalElevation = 2.dp, shadowElevation = 10.dp,
    ) {
        Column(if (full) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier) {
            Column(handle.fillMaxWidth()) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(width = 40.dp, height = 5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline))
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        for (t in Tab.entries) MenuItem(t.icon(), t.label, tab == t) { model.openTab(t) }
                        MenuItem(Icons.Filled.Straighten, "Measure", false) { model.startMeasure() }
                        MenuItem(if (night) Icons.Filled.LightMode else Icons.Filled.DarkMode, if (night) "Day" else "Night", false) { model.toggleNight() }
                    }
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { model.tab.value = null }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close") }
                }
                HorizontalDivider()
            }
            Box(Modifier.weight(1f)) {
                when (tab) {
                    Tab.Nearest -> NearestPanel(model)
                    Tab.Routes -> RoutesPanel(model)
                    Tab.Layers -> LayersPanel(model)
                    Tab.Traffic -> TrafficPanel(model)
                    Tab.Tools -> ToolsPanel(model)
                    Tab.Settings -> SettingsPanel(model)
                    Tab.Weather -> WeatherPanel(model)
                    Tab.Briefing -> BriefingPanel(model)
                    Tab.Notepad -> NotepadPanel(model)
                    Tab.Tracks -> TracksPanel(model)
                    Tab.Points -> PointsPanel(model)
                    Tab.Downloads -> DownloadsPanel(model)
                }
            }
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(66.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) Color(0x33FF3FB4) else Color.Transparent).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = if (selected) Cockpit.magenta else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        Text(label, fontSize = 11.sp, color = if (selected) Cockpit.magenta else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ComingPanel(what: String, lines: List<String>) {
    Column(Modifier.padding(18.dp)) {
        Text("$what comes in the next build.", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        for (l in lines) Text("•  $l", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 3.dp))
    }
}

// ---- airport card -------------------------------------------------------------

@Composable
private fun AirportCard(model: FlightModel, a: io.github.coder747_8i.flightplan.data.Airport, sit: Situation) {
    Surface(Modifier.fillMaxWidth().padding(8.dp), shape = RoundedCornerShape(14.dp), shadowElevation = 8.dp, tonalElevation = 2.dp) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.id, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("${a.name} · ${a.city}, ${a.state}", fontSize = 14.sp, maxLines = 2)
                }
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { model.selectedAirport.value = null }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close") }
            }
            Spacer(Modifier.height(6.dp))
            val o = sit.own
            val facts = buildList {
                a.elev?.let { add("Elev %,d ft".format(it)) }
                if (a.longestRwy > 0) add("Rwy %,d ft %s".format(a.longestRwy, if (a.hard) "hard" else "soft"))
                if (a.ctaf.isNotEmpty()) add("CTAF ${a.ctaf}")
                add(if (a.towered) "Towered" else "Non-towered")
                if (a.fuel.isNotEmpty()) add("Fuel ${a.fuel}")
                if (o != null) add("%s nm · %03d°".format(fmtNm(Geo.distanceNm(o.lat, o.lon, a.lat, a.lon)), Geo.bearing(o.lat, o.lon, a.lat, a.lon).roundToInt() % 360))
            }
            Text(facts.joinToString("  ·  "), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { DirectToButton { model.directTo(a); model.selectedAirport.value = null; model.tab.value = null } }
                Row(
                    Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer).clickable { model.airportPage.value = a.id },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) { Text("Info · Plates · Wx", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSecondaryContainer) }
            }
        }
    }
}

@Composable
fun DirectToButton(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp)).background(Cockpit.magentaDay).clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("D→", fontWeight = FontWeight.Black, fontSize = 18.sp, color = Color.White)
        Spacer(Modifier.width(8.dp))
        Text("Direct To", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
    }
}
