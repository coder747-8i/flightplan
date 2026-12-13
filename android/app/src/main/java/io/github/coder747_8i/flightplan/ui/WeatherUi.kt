package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.wx.Category
import io.github.coder747_8i.flightplan.wx.Metar
import io.github.coder747_8i.flightplan.wx.StationWx
import io.github.coder747_8i.flightplan.wx.WxDecode

fun categoryColor(c: Category?) = when (c) {
    Category.VFR -> Color(0xFF22C55E)
    Category.MVFR -> Color(0xFF3B82F6)
    Category.IFR -> Color(0xFFEF4444)
    Category.LIFR -> Color(0xFFD946EF)
    null -> Color(0xFF8A939C)
}

@Composable
fun CategoryChip(c: Category?) {
    Text(
        c?.label ?: "—", Modifier.clip(RoundedCornerShape(6.dp)).background(categoryColor(c)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp,
    )
}

private fun ageText(m: Metar?): String = m?.ageMin()?.let { a -> if (a < 90) "$a min ago" else "${a / 60} h ${a % 60} min ago" } ?: ""

/**
 * Weather tab: the station nearest you (online, else ADS-B), the ends of the active route, and
 * every station the Stratux has heard over ADS-B, nearest first. Tap any for its full page.
 */
@Composable
fun WeatherPanel(model: FlightModel) {
    val sit by model.situation.collectAsState()
    val adsb by model.wx.adsb.collectAsState()
    var near by remember { mutableStateOf<List<StationWx>>(emptyList()) }
    var route by remember { mutableStateOf<Map<String, StationWx>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val own = sit.own
    val ends = model.routeEnds()
    LaunchedEffect(refresh, own == null, ends) {
        loading = true
        if (own != null) near = model.wx.metarsNear(own.lat, own.lon)
        route = model.wx.stations(ends)
        loading = false
    }
    fun dist(s: StationWx): Double? {
        val o = own ?: return null
        val (la, lo) = (s.lat to s.lon).let { (a, b) -> if (a != null && b != null) a to b else model.airports.value?.find(s.id)?.let { it.lat to it.lon } ?: return null }
        return Geo.distanceNm(o.lat, o.lon, la, lo)
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (loading) "Updating…" else "Online weather comes through your server; ADS-B weather comes from the Stratux.", Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { refresh++ }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        val here = near.filter { it.metar != null }.minByOrNull { dist(it) ?: 1e9 }
            ?: adsb.values.filter { it.metar != null }.minByOrNull { dist(it) ?: 1e9 }
        WxSection("At your position")
        if (here == null) Hint(if (own == null) "No position yet." else "No weather yet: connect to the internet or the Stratux.")
        else StationCard(model, here, dist(here), big = true) { model.stationPage.value = here.id }

        if (ends.isNotEmpty()) {
            WxSection("Route")
            for (id in ends) {
                val s = route[id] ?: adsb[id]
                if (s == null) Hint("$id: no report") else StationRow(s, dist(s)) { model.stationPage.value = id }
            }
        }

        WxSection("ADS-B (Stratux)")
        if (adsb.isEmpty()) Hint(if (sit.stratux) "Listening: reports arrive as the ground stations send them, every few minutes." else "Join the Stratux Wi-Fi to receive ADS-B weather.")
        for (s in adsb.values.filter { it.metar != null }.sortedBy { dist(it) ?: 1e9 }) StationRow(s, dist(s)) { model.stationPage.value = s.id }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WxSection(t: String) = Text(t.uppercase(), Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Hint(t: String) = Text(t, Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StationCard(model: FlightModel, s: StationWx, distNm: Double?, big: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.id, fontSize = if (big) 22.sp else 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            CategoryChip(s.metar?.cond?.category)
            Spacer(Modifier.width(8.dp))
            Text(listOfNotNull(distNm?.let { "%.0f nm".format(it) }, s.metar?.timeZ, ageText(s.metar).takeIf { it.isNotEmpty() }, s.source).joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        s.metar?.let { m -> WxText(model, WxKind.METAR, m.raw, Modifier.padding(vertical = 4.dp)) }
    }
}

@Composable
private fun StationRow(s: StationWx, distNm: Double?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s.id, Modifier.width(64.dp), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        CategoryChip(s.metar?.cond?.category)
        Spacer(Modifier.width(10.dp))
        val c = s.metar?.cond
        Text(
            listOfNotNull(
                c?.windKt?.let { if (it == 0) "calm" else (c.windDir?.let { d -> "%03d".format(d) } ?: "VRB") + "@$it" + (c.gustKt?.let { g -> "G$g" } ?: "") },
                c?.visSm?.let { (if (c.visPlus) "P" else "") + io.github.coder747_8i.flightplan.wx.Conditions.fmtVis(it) + "sm" },
                c?.ceilingFt?.let { "ceil %,d".format(it) },
            ).joinToString("  "),
            Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
        )
        Text(listOfNotNull(distNm?.let { "%.0f nm".format(it) }, ageText(s.metar).takeIf { it.isNotEmpty() }).joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Full-screen weather for one station: METAR and TAF, raw and in plain English. */
@Composable
fun StationPage(model: FlightModel, id: String) {
    val adsb by model.wx.adsb.collectAsState()
    var online by remember(id) { mutableStateOf<StationWx?>(null) }
    var loading by remember(id) { mutableStateOf(true) }
    LaunchedEffect(id) { online = model.wx.stations(listOf(id))[id]; loading = false }
    val apt = model.airports.value?.find(id)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(id, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(apt?.let { "${it.name} · ${it.city}, ${it.state}" } ?: online?.name.orEmpty(), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable { model.stationPage.value = null }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close") }
            }
            val sources = listOfNotNull(online, adsb[id])
            if (sources.isEmpty()) Hint(if (loading) "Loading…" else "No report from this station online or over ADS-B.")
            for (s in sources) StationDetail(model, s)
        }
    }
}

@Composable
fun StationDetail(model: FlightModel, s: StationWx) {
    val raw by model.rawWx.collectAsState()
    WxSection("METAR · ${s.source}")
    s.metar?.let { m ->
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            CategoryChip(m.cond.category)
            Spacer(Modifier.width(8.dp))
            Text(listOfNotNull(m.timeZ, ageText(m).takeIf { it.isNotEmpty() }, if (m.auto) "automated" else null).joinToString(" · "), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        WxText(model, WxKind.METAR, m.raw, Modifier.padding(horizontal = 18.dp, vertical = 6.dp), size = 17)
    } ?: Hint("No METAR")
    s.taf?.let { t ->
        WxSection("TAF · ${s.source}")
        if (raw) WxText(model, WxKind.TAF, t.raw, Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        else {
            // the web's wording, with each period's flight category beside it
            val blocks = remember(t.raw) { runCatching { WxDecode.taf(t.raw) }.getOrDefault(emptyList()) }
            val cats = t.periods.map { it.cond.category }
            blocks.forEachIndexed { i, b ->
                HorizontalDivider(Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
                Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(b.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    if (cats.size == blocks.size) cats[i]?.let { CategoryChip(it) }
                }
                for (l in b.lines) Text("•  $l", Modifier.padding(horizontal = 18.dp), fontSize = 15.sp)
            }
            RawSwitch(model, Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        }
    }
}

enum class WxKind { METAR, TAF, REMARK }

/**
 * A coded report in plain English, with the web's one-tap switch to the raw text. The choice is
 * remembered and applies everywhere (as on the web).
 */
@Composable
fun WxText(model: FlightModel, kind: WxKind, text: String, modifier: Modifier = Modifier, size: Int = 15) {
    val raw by model.rawWx.collectAsState()
    val lines = remember(kind, text) {
        runCatching {
            when (kind) {
                WxKind.METAR -> WxDecode.metar(text)
                WxKind.TAF -> WxDecode.taf(text).flatMap { listOf(it.title + ":") + it.lines }
                WxKind.REMARK -> listOf(WxDecode.expand(text))
            }
        }.getOrDefault(emptyList())
    }
    Column(modifier) {
        if (raw || lines.isEmpty()) Text(
            if (kind == WxKind.TAF) text.replace(Regex(" (FM|BECMG|TEMPO|PROB)"), "\n  $1") else text,
            fontFamily = FontFamily.Monospace, fontSize = (size - 2).sp,
        )
        else for (l in lines) Text(if (kind == WxKind.REMARK) l else "•  $l", fontSize = size.sp)
        if (kind != WxKind.REMARK) RawSwitch(model)
    }
}

@Composable
fun RawSwitch(model: FlightModel, modifier: Modifier = Modifier) {
    val raw by model.rawWx.collectAsState()
    Text(
        if (raw) "Plain English" else "Raw", modifier.clip(RoundedCornerShape(6.dp)).clickable { model.setRawWx(!raw) }.padding(vertical = 6.dp, horizontal = 2.dp),
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
    )
}
