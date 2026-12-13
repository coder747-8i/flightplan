package io.github.coder747_8i.flightplan.ui

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.hypot

/** One pen stroke: points as x, y, pressure triples, x and y in page widths (so it survives rotation). */
@Serializable
data class InkStroke(val color: Int, val pts: List<Float>)

@Serializable
data class NotePage(val template: String = "blank", val strokes: List<InkStroke> = emptyList(), val createdMs: Long = System.currentTimeMillis())

private val json = Json { ignoreUnknownKeys = true }

private const val FILE = "notepad.json"

/** Ink colors by index; ink 0 is black on paper and white at night. */
private fun inkColor(i: Int, night: Boolean) = when (i) { 1 -> Color(0xFF2563EB); 2 -> Color(0xFFDC2626); 3 -> Color(0xFFFF3FB4); else -> if (night) Color(0xFFF1F5F9) else Color(0xFF111111) }

/** The templates: a title and the lines to fill in. */
private val TEMPLATES = linkedMapOf(
    "blank" to ("Blank" to emptyList()),
    "atis" to ("ATIS / AWOS" to listOf("Airport", "Information", "Time (Z)", "Wind", "Visibility", "Sky", "Temp / dew point", "Altimeter", "Runway / approach", "Remarks")),
    "craft" to ("Clearance (CRAFT)" to listOf("C  Clearance limit", "R  Route", "A  Altitude", "F  Frequency (departure)", "T  Transponder", "Void time / remarks")),
    "taxi" to ("Taxi / ground" to listOf("Runway", "Taxi route", "Hold short", "Frequency", "Notes")),
    "flight" to ("Flight log" to listOf("Off (time / Hobbs)", "Fuel at start", "Checkpoint 1", "Checkpoint 2", "Checkpoint 3", "Checkpoint 4", "On (time / Hobbs)", "Fuel at end")),
)

/**
 * A scratchpad for the S Pen: write with the pen, flip the pen over or hold its button to erase,
 * pages kept on the phone. Fingers don't draw while the pen is in use, so a palm on the screen
 * leaves no marks. Templates lay out an ATIS, a clearance (CRAFT), taxi instructions or a log.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NotepadPanel(model: FlightModel) {
    val night by model.night.collectAsState()
    val pages = remember {
        mutableStateListOf<NotePage>().apply {
            val saved = model.files.read(FILE)?.let { runCatching { json.decodeFromString<List<NotePage>>(it) }.getOrNull() }
            addAll(saved?.takeIf { it.isNotEmpty() } ?: listOf(NotePage()))
        }
    }
    var index by remember { mutableIntStateOf(pages.lastIndex) }
    var ink by remember { mutableIntStateOf(0) }
    var eraser by remember { mutableStateOf(false) }
    var penSeen by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<List<Float>?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    var canvasW by remember { mutableIntStateOf(1) }
    val undo = remember { mutableStateListOf<Pair<Int, NotePage>>() }

    fun save() = runCatching { model.files.write(FILE, json.encodeToString(pages.toList())) }
    fun setPage(p: NotePage) { undo.add(index to pages[index]); if (undo.size > 50) undo.removeAt(0); pages[index] = p; save() }
    fun newPage(template: String) { pages.add(NotePage(template)); index = pages.lastIndex; save() }

    val page = pages[index.coerceIn(0, pages.lastIndex)]
    Column(Modifier.fillMaxSize()) {
        // the toolbar
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Tool(Icons.Filled.Edit, "Pen", !eraser) { eraser = false }
            Tool(Icons.Filled.Remove, "Eraser", eraser) { eraser = true }
            for (i in 0..3) Box(
                Modifier.size(34.dp).clip(CircleShape).background(inkColor(i, night))
                    .border(if (ink == i && !eraser) 3.dp else 1.dp, if (ink == i && !eraser) Cockpit.magenta else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { ink = i; eraser = false },
            )
            Tool(Icons.AutoMirrored.Filled.Undo, "Undo", false) {
                undo.removeLastOrNull()?.let { (i, p) -> if (i < pages.size) { pages[i] = p; index = i; save() } }
            }
            Tool(Icons.Filled.Delete, "Clear", false) { setPage(page.copy(strokes = emptyList())) }
            Box {
                Text(
                    "+ Page", Modifier.clip(RoundedCornerShape(10.dp)).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .clickable { addMenu = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                    fontWeight = FontWeight.Bold,
                )
                DropdownMenu(addMenu, { addMenu = false }) {
                    for ((k, v) in TEMPLATES) DropdownMenuItem({ Text(v.first) }, { addMenu = false; newPage(k) })
                    if (pages.size > 1) DropdownMenuItem({ Text("Delete this page", color = MaterialTheme.colorScheme.error) }, {
                        addMenu = false
                        pages.removeAt(index); index = index.coerceAtMost(pages.lastIndex); undo.clear(); save()
                    })
                }
            }
            Tool(Icons.AutoMirrored.Filled.ArrowBack, "Previous page", false) { if (index > 0) index-- }
            Text("${index + 1} / ${pages.size}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Tool(Icons.AutoMirrored.Filled.ArrowForward, "Next page", false) { if (index < pages.lastIndex) index++ }
        }
        // the page
        val paper = if (night) Color(0xFF0B0F14) else Color(0xFFFFFDF7)
        val rule = if (night) Color(0xFF334155) else Color(0xFFCBD5E1)
        val label = if (night) Color(0xFF94A3B8) else Color(0xFF64748B)
        Box(Modifier.fillMaxSize().padding(6.dp).clip(RoundedCornerShape(10.dp)).background(paper)) {
            Canvas(
                Modifier.fillMaxSize().onSizeChanged { canvasW = it.width }.pointerInteropFilter { e ->
                    val w = canvasW.toFloat().coerceAtLeast(1f)
                    val tool = e.getToolType(0)
                    val pen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
                    if (pen) penSeen = true
                    // once a pen is used, fingers and palms don't draw
                    if (!pen && penSeen) return@pointerInteropFilter false
                    val erasing = eraser || tool == MotionEvent.TOOL_TYPE_ERASER || (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                    val x = e.x / w; val y = e.y / w
                    if (erasing) {
                        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                            val r = 16f / w
                            val keep = page.strokes.filterNot { s -> (s.pts.indices step 3).any { i -> hypot(s.pts[i] - x, s.pts[i + 1] - y) < r } }
                            if (keep.size != page.strokes.size) setPage(page.copy(strokes = keep))
                        }
                        current = null
                        return@pointerInteropFilter true
                    }
                    val pr = if (pen) e.pressure.coerceIn(0.1f, 1f) else 0.5f
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> current = listOf(x, y, pr)
                        MotionEvent.ACTION_MOVE -> {
                            val pts = (current ?: emptyList()).toMutableList()
                            for (h in 0 until e.historySize) { pts.add(e.getHistoricalX(h) / w); pts.add(e.getHistoricalY(h) / w); pts.add(if (pen) e.getHistoricalPressure(h).coerceIn(0.1f, 1f) else 0.5f) }
                            pts.add(x); pts.add(y); pts.add(pr)
                            current = pts
                        }
                        MotionEvent.ACTION_UP -> {
                            current?.let { setPage(page.copy(strokes = page.strokes + InkStroke(ink, it + listOf(x, y, pr)))) }
                            current = null
                        }
                        MotionEvent.ACTION_CANCEL -> current = null
                    }
                    true
                },
            ) {
                val w = size.width
                // template: title and labeled lines
                val (title, lines) = TEMPLATES[page.template] ?: TEMPLATES["blank"]!!
                drawIntoCanvas { c ->
                    val p = android.graphics.Paint().apply { isAntiAlias = true; color = label.toArgb() }
                    if (lines.isNotEmpty()) {
                        p.textSize = 15.sp.toPx(); p.isFakeBoldText = true
                        c.nativeCanvas.drawText(title.uppercase(), 14.dp.toPx(), 26.dp.toPx(), p)
                        p.isFakeBoldText = false; p.textSize = 13.sp.toPx()
                    }
                    val top = if (lines.isEmpty()) 40.dp.toPx() else 44.dp.toPx()
                    val gap = if (lines.isEmpty()) 44.dp.toPx() else ((size.height - top - 10.dp.toPx()) / lines.size).coerceIn(52.dp.toPx(), 110.dp.toPx())
                    var y = top + gap
                    var k = 0
                    while (y < size.height) {
                        drawLine(rule, Offset(10.dp.toPx(), y), Offset(w - 10.dp.toPx(), y), 1.dp.toPx())
                        lines.getOrNull(k)?.let { c.nativeCanvas.drawText(it, 14.dp.toPx(), y - gap + 18.dp.toPx(), p) }
                        k++; y += if (k < lines.size) gap else 44.dp.toPx()
                    }
                }
                // ink: width follows pen pressure
                fun drawStroke(pts: List<Float>, color: Color) {
                    if (pts.size < 3) return
                    if (pts.size == 3) { drawCircle(color, 1.6.dp.toPx(), Offset(pts[0] * w, pts[1] * w)); return }
                    var i = 3
                    while (i + 2 < pts.size) {
                        val wd = (1.2f + 2.6f * pts[i + 2]).dp.toPx()
                        drawLine(color, Offset(pts[i - 3] * w, pts[i - 2] * w), Offset(pts[i] * w, pts[i + 1] * w), wd, StrokeCap.Round)
                        i += 3
                    }
                }
                for (s in page.strokes) drawStroke(s.pts, inkColor(s.color, night))
                current?.let { drawStroke(it, inkColor(ink, night)) }
            }
            if (page.strokes.isEmpty() && current == null) Text(
                if (penSeen) "Write with the S Pen. Hold the pen button to erase." else "Write with the S Pen (or a finger). Hold the pen button to erase.",
                Modifier.align(Alignment.BottomCenter).padding(12.dp), color = label, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color(0x33FF3FB4) else Color.Transparent)
            .border(1.5.dp, if (on) Cockpit.magenta else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = if (on) Cockpit.magenta else MaterialTheme.colorScheme.onSurface) }
}

