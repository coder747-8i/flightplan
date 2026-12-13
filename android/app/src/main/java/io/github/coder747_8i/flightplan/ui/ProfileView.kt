package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.Situation
import io.github.coder747_8i.flightplan.data.ProfileData
import io.github.coder747_8i.flightplan.data.Waypoint
import io.github.coder747_8i.flightplan.nav.Geo
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val Sky = Color(0xF00D1520)
private val Ground = Color(0xFF7A6248)
private val GroundTop = Color(0xFFB59672)
private val CorridorMax = Color(0x66B59672)
private val Grid = Color(0x33FFFFFF)
private val Label = Color(0xFFC9D1DA)
private val Magenta = Color(0xFFFF3FB4)

private fun airspaceColor(kind: String) = when (kind) {
    "B" -> Color(0xFF3C7BFF)
    "C" -> Color(0xFFD0399F)
    "D" -> Color(0xFF5A8CFF)
    "R", "P" -> Color(0xFFFF5A5A)
    "MOA", "W", "A" -> Color(0xFFB26BFF)
    else -> Color(0xFF8899AA)
}

/**
 * The vertical profile: the route seen side on, Garmin style. Terrain along the route (and the
 * highest ground a mile either side, lighter), obstacles, airspace blocks with floor and ceiling,
 * the planned altitude in magenta, waypoint names along the top, and the airplane at its altitude.
 * Docked under the map it shows the next 45 NM; full screen it shows the whole route.
 */
@Composable
fun ProfilePanel(model: FlightModel, sit: Situation, full: Boolean, modifier: Modifier = Modifier) {
    val prof by model.profile.collectAsState()
    val path = model.nav.profilePath()
    val own = sit.own
    val along = own?.let { model.nav.alongPathNm(it.lat, it.lon) }
    Box(modifier.clip(RoundedCornerShape(if (full) 0.dp else 14.dp)).background(Sky)) {
        when {
            path.size < 2 -> Text("Fly a route to see its profile", Modifier.align(Alignment.Center), color = Label, fontSize = 14.sp)
            prof == null -> Text("Loading the profile…", Modifier.align(Alignment.Center), color = Label, fontSize = 14.sp)
            else -> Canvas(Modifier.fillMaxSize().padding(top = if (full) 52.dp else 4.dp)) {
                drawProfile(prof!!, path, along, own?.altFt, model.cruiseFt, full)
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (full) Text(model.nav.name, color = Label, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 12.dp))
            SmallButton(if (full) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull, if (full) "Back to the map" else "Full screen") {
                model.profileFull.value = !full
            }
            if (!full) SmallButton(Icons.Filled.Close, "Hide the profile") { model.setProfileShown(false) }
        }
    }
}

@Composable
private fun SmallButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = Label, modifier = Modifier.size(22.dp))
    }
}

private fun DrawScope.drawProfile(p: ProfileData, path: List<Waypoint>, along: Double?, altFt: Int?, cruise: Int?, full: Boolean) {
    val total = p.totalNm
    if (total <= 0) return
    // the distance window
    val (x0, x1) = if (full || total <= 50) 0.0 to total else {
        val a = ((along ?: 0.0) - 5).coerceAtLeast(0.0)
        val b = min(total, a + 50)
        (b - 50).coerceAtLeast(0.0) to b
    }
    val inWin = p.samples.filter { it.d in (x0 - 1)..(x1 + 1) }
    val groundMax = inWin.maxOfOrNull { it.max } ?: 0.0
    val groundMin = inWin.minOfOrNull { it.elev } ?: 0.0
    val top = maxOf(groundMax + 1500, (altFt ?: 0) + 1500.0, (cruise ?: 0) + 1500.0, 3000.0)
    val yTop = ceil(top / 1000) * 1000
    val yBot = max(0.0, floor((groundMin - 500) / 1000) * 1000)
    val left = 44.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val topPx = 16.dp.toPx(); val right = size.width - 6.dp.toPx()
    fun X(d: Double) = (left + (d - x0) / (x1 - x0) * (right - left)).toFloat()
    fun Y(ft: Double) = (bottom - (ft - yBot) / (yTop - yBot) * (bottom - topPx)).toFloat()
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.dp.toPx(); color = Label.toArgb() }

    // altitude grid
    val stepFt = if (yTop - yBot > 12000) 4000.0 else if (yTop - yBot > 6000) 2000.0 else 1000.0
    var g = ceil(yBot / stepFt) * stepFt
    while (g <= yTop) {
        drawLine(Grid, Offset(left, Y(g)), Offset(right, Y(g)), 1f)
        drawContext.canvas.nativeCanvas.drawText(if (g >= 1000) "%.0fk".format(g / 1000) else "%.0f".format(g), 4.dp.toPx(), Y(g) + 4.dp.toPx(), paint)
        g += stepFt
    }

    clipRect(left, 0f, right, size.height) {
        // airspace blocks, floor to ceiling (AGL floors follow the ground)
        for (a in p.airspace) {
            if (a.to < x0 || a.from > x1) continue
            val c = airspaceColor(a.kind)
            val hi = min(a.hi + 1.0, yTop + 2000)
            val blk = Path()
            val ds = p.samples.filter { it.d in a.from..a.to }.map { it.d }.ifEmpty { listOf(a.from, a.to) }
            blk.moveTo(X(a.from), Y(hi))
            blk.lineTo(X(a.to), Y(hi))
            for (d in ds.reversed()) blk.lineTo(X(d), Y(if (a.loAgl) p.groundAt(d) + a.lo else a.lo.toDouble()))
            blk.close()
            drawPath(blk, c.copy(alpha = 0.16f))
            drawPath(blk, c.copy(alpha = 0.85f), style = Stroke(1.5.dp.toPx(), pathEffect = if (a.kind == "D") PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) else null))
            val w = X(min(a.to, x1)) - X(max(a.from, x0))
            paint.isFakeBoldText = true
            if (w > paint.measureText(a.tag) + 6.dp.toPx()) {
                paint.color = c.toArgb()
                drawContext.canvas.nativeCanvas.drawText(a.tag, X(max(a.from, x0)) + 4.dp.toPx(), Y(min(hi, yTop)) + 13.dp.toPx(), paint)
                paint.isFakeBoldText = false; paint.color = Label.toArgb()
            }
            paint.isFakeBoldText = false
        }

        // terrain: highest ground within a mile (light), the ground under the track (solid)
        fun groundPath(sel: (ProfileData.Sample) -> Double) = Path().apply {
            moveTo(X(inWin.first().d), bottom)
            for (s in inWin) lineTo(X(s.d), Y(sel(s)))
            lineTo(X(inWin.last().d), bottom)
            close()
        }
        if (inWin.size >= 2) {
            drawPath(groundPath { it.max }, CorridorMax)
            drawPath(groundPath { it.elev }, Ground)
            val ridge = Path().apply { inWin.forEachIndexed { i, s -> if (i == 0) moveTo(X(s.d), Y(s.elev)) else lineTo(X(s.d), Y(s.elev)) } }
            drawPath(ridge, GroundTop, style = Stroke(1.5.dp.toPx()))
        }

        // obstacles: red masts to their height
        for (o in p.obstacles) if (o.d in x0..x1) {
            drawLine(Color(0xFFFF5A5A), Offset(X(o.d), Y((o.msl - o.agl).toDouble())), Offset(X(o.d), Y(o.msl.toDouble())), 2.dp.toPx())
            drawCircle(Color(0xFFFF5A5A), 2.5.dp.toPx(), Offset(X(o.d), Y(o.msl.toDouble())))
        }

        // waypoints and the planned altitude
        var d = 0.0
        val wpD = path.mapIndexed { i, w ->
            if (i > 0) d += Geo.distanceNm(path[i - 1].lat, path[i - 1].lon, w.lat, w.lon)
            d
        }
        path.forEachIndexed { i, w ->
            val xd = wpD[i]
            if (xd < x0 - 0.01 || xd > x1 + 0.01) return@forEachIndexed
            drawLine(Color(0x55FF3FB4), Offset(X(xd), topPx), Offset(X(xd), bottom), 1.dp.toPx())
            paint.color = Magenta.toArgb(); paint.isFakeBoldText = true
            val tx = (X(xd) - paint.measureText(w.id) / 2).coerceIn(left, right - paint.measureText(w.id))
            drawContext.canvas.nativeCanvas.drawText(w.id, tx, topPx - 3.dp.toPx(), paint)
            paint.isFakeBoldText = false; paint.color = Label.toArgb()
        }
        val alts = path.indices.map { i -> path[i].alt?.toDouble() ?: cruise?.toDouble() }
        if (alts.any { it != null }) {
            val line = Path()
            var started = false
            for (i in path.indices) {
                val a = alts[i] ?: continue
                if (!started) { line.moveTo(X(wpD[i]), Y(a)); started = true } else line.lineTo(X(wpD[i]), Y(a))
            }
            drawPath(line, Magenta, style = Stroke(2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f))))
        }

        // the airplane at its altitude, with a 2-minute line ahead
        if (along != null && altFt != null) {
            val x = X(along); val y = Y(altFt.toDouble())
            val k = 1.dp.toPx()
            val plane = Path().apply {
                moveTo(x + 12 * k, y)            // nose
                lineTo(x + 9 * k, y - 3 * k)     // windshield
                lineTo(x + 2 * k, y - 4.5f * k)  // high wing
                lineTo(x - 2 * k, y - 4.5f * k)
                lineTo(x - 11 * k, y - 1.5f * k)
                lineTo(x - 14 * k, y - 8 * k)    // fin
                lineTo(x - 16 * k, y - 8 * k)
                lineTo(x - 15 * k, y + 1 * k)
                lineTo(x - 4 * k, y + 2.5f * k)
                lineTo(x + 10 * k, y + 2.5f * k)
                close()
            }
            drawLine(Color.White.copy(alpha = 0.7f), Offset(x + 12 * k, y), Offset(min(right, x + 80 * k), y), 1.5f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            drawPath(plane, Color(0xFF101418), style = Stroke(3 * k))
            drawPath(plane, Color.White)
        }
    }

    // distance along the bottom
    val span = x1 - x0
    val dStep = when { span > 300 -> 50.0; span > 120 -> 20.0; span > 50 -> 10.0; else -> 5.0 }
    var t = ceil(x0 / dStep) * dStep
    while (t <= x1) {
        val label = if (along != null && !full) "%+.0f".format(t - along) else "%.0f".format(t)
        drawContext.canvas.nativeCanvas.drawText(label, X(t) - paint.measureText(label) / 2, size.height - 3.dp.toPx(), paint)
        t += dStep
    }
}

/** The docked strip's height and where it sits: above the bottom row of numbers. */
val ProfileDockHeight = 190.dp
