package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.Brief
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.brief
import io.github.coder747_8i.flightplan.nav.Briefing
import io.github.coder747_8i.flightplan.nav.Call

private fun callColor(c: Call) = when (c) { Call.GO -> Color(0xFF16A34A); Call.CAUTION -> Color(0xFFEAB308); Call.NOGO -> Color(0xFFDC2626) }

/**
 * The short briefing: one GO / CAUTION / NO-GO call for flying the active route now, with the
 * reasons (problems first), then the weather at each end. Advisory only.
 */
@Composable
fun BriefingPanel(model: FlightModel) {
    var brief by remember { mutableStateOf<Brief?>(null) }
    var status by remember { mutableStateOf("Checking the weather, TFRs, advisories and NOTAMs…") }
    var run by remember { mutableIntStateOf(0) }
    LaunchedEffect(run) {
        status = "Checking the weather, TFRs, advisories and NOTAMs…"
        brief = null
        val b = runCatching { model.brief() }.onFailure { status = "Couldn't make the briefing: ${it.message}" }.getOrNull()
        if (b == null && status.startsWith("Checking")) status = "Load a route, or be at an airport, to get a briefing."
        brief = b
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        val b = brief
        if (b == null) {
            Text(status, Modifier.padding(18.dp), fontSize = 16.sp)
            return@Column
        }
        val v = b.verdict
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(callColor(v.call)).padding(16.dp)) {
            Text(v.call.word, fontSize = 36.sp, fontWeight = FontWeight.Black, color = if (v.call == Call.CAUTION) Color.Black else Color.White)
            Text(v.headline, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (v.call == Call.CAUTION) Color.Black else Color.White)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                (b.note?.let { "$it " } ?: "") + "Checked ${Briefing.localWhen(b.atMs)}. Advisory only: the pilot in command makes the call.",
                Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Check again", Modifier.clip(RoundedCornerShape(8.dp)).clickable { run++ }.padding(10.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        for (f in v.factors) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                Box(Modifier.padding(top = 5.dp).size(12.dp).clip(CircleShape).background(callColor(f.call)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (f.detail.isNotEmpty()) Text(f.detail, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(f.category, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 3.dp))
            }
        }
        Text("WEATHER AT EACH END", Modifier.padding(start = 18.dp, top = 16.dp, bottom = 4.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (e in b.ends) {
            val st = b.stations[e.station]
            Column(Modifier.fillMaxWidth().clickable { model.airportPage.value = e.airport }.padding(horizontal = 18.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${e.role} ${e.airport}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    CategoryChip(e.cond?.category)
                    Spacer(Modifier.width(8.dp))
                    Text(Briefing.localWhen(e.whenMs) + (if (e.station != e.airport) " · from ${e.station}" else ""), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                st?.metar?.let { WxText(model, WxKind.METAR, it.raw, Modifier.padding(top = 2.dp), size = 14) }
                st?.taf?.let { WxText(model, WxKind.TAF, it.raw, Modifier.padding(top = 4.dp), size = 14) }
            }
        }
    }
}
