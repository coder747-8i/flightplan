package io.github.coder747_8i.flightplan.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import org.maplibre.android.maps.Style
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Chart symbols, drawn the same way as the web app's (web/src/lib/chart/icons.ts) so the two
 * charts match, plus ownship and the traffic symbols. Drawn at the screen's density.
 */
class Icons(private val density: Float, private val dpi: Int) {
    private fun paint(color: Int, stroke: Float? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (stroke != null) { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    }

    private fun make(style: Style, name: String, size: Int, draw: Canvas.(Float) -> Unit) {
        val px = (size * density).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        bmp.density = dpi
        val c = Canvas(bmp)
        c.scale(density, density)
        c.draw(size.toFloat())
        style.addImage(name, bmp)
    }

    private fun c(hex: String): Int = Color.parseColor(hex)

    private fun Canvas.circle(x: Float, y: Float, r: Float, p: Paint) = drawCircle(x, y, r, p)

    private fun airport(color: Int, halo: Int, hard: Boolean, fuel: Boolean, pvt: Boolean = false, mil: Boolean = false): Canvas.(Float) -> Unit = { s ->
        val m = s / 2; val r = s * 0.27f
        if (fuel) {
            val p = paint(color, 2.2f)
            for (i in 0 until 4) {
                val a = (PI / 2 * i + PI / 4).toFloat()
                drawLine(m + cos(a) * (r + 1.5f), m + sin(a) * (r + 1.5f), m + cos(a) * (r + 4.5f), m + sin(a) * (r + 4.5f), p)
            }
        }
        circle(m, m, r + 1.5f, paint(halo))
        if (hard) {
            circle(m, m, r, paint(color, 2f))
            drawLine(m, m - r - 3.5f, m, m + r + 3.5f, paint(color, 3f))
        } else circle(m, m, r, paint(color))
        if (pvt) {
            val tp = paint(if (hard) color else halo).apply { textSize = s * 0.32f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
            drawText("R", m, m - (tp.descent() + tp.ascent()) / 2, tp)
        }
        if (mil) circle(m, m, r - 3, paint(color, 1.4f))
    }

    private fun heliport(color: Int, halo: Int): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        circle(m, m, s * 0.3f, paint(halo))
        circle(m, m, s * 0.3f, paint(color, 1.6f))
        val tp = paint(color).apply { textSize = s * 0.36f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        drawText("H", m, m - (tp.descent() + tp.ascent()) / 2, tp)
    }

    private fun hexagon(m: Float, r: Float) = Path().apply {
        for (i in 0 until 6) {
            val a = (PI / 3 * i).toFloat()
            if (i == 0) moveTo(m + cos(a) * r, m + sin(a) * r) else lineTo(m + cos(a) * r, m + sin(a) * r)
        }
        close()
    }

    private fun vor(color: Int, halo: Int, kind: String): Canvas.(Float) -> Unit = { s ->
        val m = s / 2; val r = s * 0.24f
        if (kind == "VORTAC" || kind == "TACAN") {
            for (i in 0 until 3) {
                val a = (PI * 2 * i / 3 + PI / 2).toFloat()
                save()
                translate(m + cos(a) * r * 1.05f, m + sin(a) * r * 1.05f)
                rotate(Math.toDegrees((a + PI / 2)).toFloat())
                drawRect(-r * 0.5f, -2.5f, r * 0.5f, 2.5f, paint(color))
                restore()
            }
        }
        if (kind == "VOR/DME" || kind == "DME") drawRect(m - r * 1.15f, m - r * 1.15f, m + r * 1.15f, m + r * 1.15f, paint(color, 1.6f))
        if (kind != "DME") {
            drawPath(hexagon(m, r), paint(halo))
            drawPath(hexagon(m, r), paint(color, 1.6f))
        }
        circle(m, m, 1.6f, paint(color))
    }

    private fun ndb(color: Int): Canvas.(Float) -> Unit = { s ->
        val m = s / 2; val p = paint(color)
        for ((ring, n, dot) in listOf(Triple(s * 0.18f, 10, 0.9f), Triple(s * 0.3f, 16, 0.8f), Triple(s * 0.42f, 22, 0.7f))) {
            for (i in 0 until n) {
                val a = (PI * 2 * i / n).toFloat()
                circle(m + cos(a) * ring, m + sin(a) * ring, dot, p)
            }
        }
        circle(m, m, 2.4f, p)
    }

    private fun rose(color: Int): Canvas.(Float) -> Unit = { s ->
        val m = s / 2; val r = s / 2 - 2
        val line = paint(color, 1f).apply { alpha = 190 }
        circle(m, m, r, line)
        var deg = 0
        while (deg < 360) {
            val a = Math.toRadians((deg - 90).toDouble()).toFloat()
            val len = if (deg % 30 == 0) 9 else if (deg % 10 == 0) 6 else 3
            line.strokeWidth = if (deg % 30 == 0) 1.4f else 1f
            drawLine(m + cos(a) * r, m + sin(a) * r, m + cos(a) * (r - len), m + sin(a) * (r - len), line)
            deg += 5
        }
        drawPath(Path().apply { moveTo(m, m - r - 1); lineTo(m - 4, m - r + 9); lineTo(m + 4, m - r + 9); close() }, paint(color))
        val tp = paint(color).apply { textSize = 9f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        for ((d, label) in listOf(90 to "9", 180 to "18", 270 to "27")) {
            val a = Math.toRadians((d - 90).toDouble()).toFloat()
            save(); translate(m + cos(a) * (r - 16), m + sin(a) * (r - 16)); rotate(d.toFloat())
            drawText(label, 0f, -(tp.descent() + tp.ascent()) / 2, tp); restore()
        }
    }

    private fun waypoint(color: Int, halo: Int, vfr: Boolean): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        if (vfr) {
            circle(m, m, s * 0.36f, paint(halo)); circle(m, m, s * 0.36f, paint(color, 1.4f))
            val big = s * 0.32f; val small = s * 0.09f
            drawPath(Path().apply {
                for (i in 0 until 8) {
                    val a = (PI / 4 * i - PI / 2).toFloat(); val rad = if (i % 2 == 1) small else big
                    if (i == 0) moveTo(m + cos(a) * rad, m + sin(a) * rad) else lineTo(m + cos(a) * rad, m + sin(a) * rad)
                }
                close()
            }, paint(color))
        } else {
            val tri = Path().apply { moveTo(m, m - s * 0.3f); lineTo(m + s * 0.28f, m + s * 0.22f); lineTo(m - s * 0.28f, m + s * 0.22f); close() }
            drawPath(tri, paint(halo)); drawPath(tri, paint(color, 1.4f))
        }
    }

    private fun obstacle(color: Int, halo: Int, lit: Boolean): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        val path = Path().apply { moveTo(m - s * 0.22f, m + s * 0.3f); lineTo(m, m - s * 0.25f); lineTo(m + s * 0.22f, m + s * 0.3f) }
        drawPath(path, paint(halo, 4f)); drawPath(path, paint(color, 1.6f))
        circle(m, m + s * 0.3f, 1.4f, paint(color))
        if (lit) for (a in listOf(-60, -30, 0, 30, 60)) {
            val rad = Math.toRadians((a - 90).toDouble()).toFloat()
            drawLine(m + cos(rad) * s * 0.33f, m - s * 0.25f + 2 + sin(rad) * s * 0.18f, m + cos(rad) * s * 0.45f, m - s * 0.25f + 2 + sin(rad) * s * 0.28f, paint(color, 1.1f))
        }
    }

    private fun routeNode(color: Int): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        circle(m, m, s * 0.42f, paint(Color.WHITE)); circle(m, m, s * 0.28f, paint(color))
    }

    /** Ownship: a white airplane with a dark outline, nose up (rotated to the track on the map). */
    /**
     * Ownship: a Cessna 120 from above, to scale (33 ft 4 in span, 21 ft 6 in long). Straight
     * constant-chord high wing with rounded tips set well forward, short fuselage tapering to
     * the tail, round cowl and a two-blade prop, small rounded stabilizer.
     */
    private val ownship: Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        val k = s / 48f
        val plane = c120(m, s / 2, k)
        val dark = Color.parseColor("#101418")
        drawPath(plane, paint(dark, 3.2f * k))
        drawPath(plane, paint(Color.WHITE))
    }

    /**
     * Traffic: Garmin's arrowhead pointing along the target's track, colored by threat.
     * Other traffic is an outline, proximate is filled, an advisory is amber with a ring.
     */
    private fun traffic(fill: Int, outline: Int, solid: Boolean, ring: Boolean, arrow: Boolean): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        val k = s / 40f
        if (ring) {
            circle(m, m, 17 * k, paint(fill).apply { alpha = 60 })
            circle(m, m, 17 * k, paint(fill, 2f * k))
        }
        val shape = if (arrow) Path().apply {
            moveTo(m, m - 12 * k); lineTo(m + 9 * k, m + 10 * k); lineTo(m, m + 5 * k); lineTo(m - 9 * k, m + 10 * k); close()
        } else Path().apply {
            moveTo(m, m - 10 * k); lineTo(m + 9 * k, m); lineTo(m, m + 10 * k); lineTo(m - 9 * k, m); close()
        }
        drawPath(shape, paint(outline, 4.2f * k))
        drawPath(shape, paint(if (solid) fill else outline))
        if (!solid) {
            // hollow: a dark center inside the colored edge
            drawPath(shape, paint(fill, 2.4f * k))
        }
    }

    /** My waypoint: a violet diamond with a white edge. */
    private fun userWaypoint(): Canvas.(Float) -> Unit = { s ->
        val m = s / 2; val r = s * 0.36f
        val d = Path().apply { moveTo(m, m - r); lineTo(m + r, m); lineTo(m, m + r); lineTo(m - r, m); close() }
        drawPath(d, paint(Color.WHITE, 4f))
        drawPath(d, paint(Color.parseColor("#7b4fc9")))
        circle(m, m, 2.2f, paint(Color.WHITE))
    }

    /** My landing strip: a short runway, nose up (rotated to its heading on the map). */
    private fun userStrip(): Canvas.(Float) -> Unit = { s ->
        val m = s / 2
        val r = RectF(m - 3.6f, 2f, m + 3.6f, s - 2f)
        drawRoundRect(r, 1.5f, 1.5f, paint(Color.WHITE, 3.5f))
        drawRoundRect(r, 1.5f, 1.5f, paint(Color.parseColor("#2e7d32")))
        drawLine(m, 5f, m, s - 5f, paint(Color.WHITE, 1.1f).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 3f), 0f) })
    }

    fun register(style: Style, p: Palette) {
        val halo = c(p.symbolHalo)
        for ((key, color) in listOf("twr" to p.towered, "ntw" to p.nontowered, "mil" to p.military)) {
            for (hard in listOf(true, false)) for (fuel in listOf(true, false)) {
                make(style, "apt-$key-${if (hard) "h" else "s"}-${if (fuel) "f" else "n"}", 26, airport(c(color), halo, hard, fuel, mil = key == "mil"))
            }
        }
        make(style, "apt-pvt-h", 24, airport(c(p.nontowered), halo, hard = true, fuel = false, pvt = true))
        make(style, "apt-pvt-s", 24, airport(c(p.nontowered), halo, hard = false, fuel = false, pvt = true))
        make(style, "heli", 22, heliport(c(p.nontowered), halo))
        make(style, "heli-twr", 22, heliport(c(p.towered), halo))
        for (k in listOf("VOR", "VORTAC", "VOR/DME", "DME", "TACAN")) make(style, "nav-$k", 26, vor(c(p.navaid), halo, k))
        make(style, "nav-NDB", 26, ndb(c(p.ndb)))
        make(style, "nav-NDB/DME", 26, ndb(c(p.ndb)))
        make(style, "rose", 220, rose(c(p.navaid)))
        make(style, "fix-vfr", 18, waypoint(c(p.nontowered), halo, true))
        make(style, "fix-ifr", 14, waypoint(c(p.navaid), halo, false))
        make(style, "obst", 18, obstacle(c(p.obstacle), halo, false))
        make(style, "obst-lit", 18, obstacle(c(p.obstacle), halo, true))
        make(style, "route-node", 18, routeNode(c(p.route)))
        make(style, "fp-ownship", 80, ownship)
        make(style, "user-wpt", 24, userWaypoint())
        make(style, "user-strip", 28, userStrip())
        val dark = c("#0b0f14")
        val cyan = c("#22d3ee"); val amber = c("#ffb020"); val gray = c("#9aa4ae")
        for (arrow in listOf(true, false)) {
            val sfx = if (arrow) "" else "-novec"
            make(style, "tfc-other$sfx", 40, traffic(cyan, dark, solid = false, ring = false, arrow = arrow))
            make(style, "tfc-prox$sfx", 40, traffic(cyan, dark, solid = true, ring = false, arrow = arrow))
            make(style, "tfc-alert$sfx", 40, traffic(amber, dark, solid = true, ring = true, arrow = arrow))
            make(style, "tfc-ground$sfx", 40, traffic(gray, dark, solid = true, ring = false, arrow = arrow))
        }
    }
}

/**
 * The Cessna 120 outline from above, nose up, centered on (cx, cy), [k] pixels per unit
 * (the whole airplane is 44 units across). Used for the map icon and on plates.
 */
fun c120(cx: Float, cy: Float, k: Float): Path {
    val m = cx
    val dy = cy - 24f * k
    fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = Path().apply { addRoundRect(RectF(m + l * k, t * k + dy, m + r * k, b * k + dy), rad * k, rad * k, Path.Direction.CW) }
    val body = Path().apply {
        moveTo(m, 9.6f * k + dy)
        cubicTo(m + 1.6f * k, 9.6f * k + dy, m + 2.4f * k, 11f * k + dy, m + 2.4f * k, 13f * k + dy)
        lineTo(m + 2.3f * k, 23f * k + dy)
        lineTo(m + 0.8f * k, 36.5f * k + dy)
        lineTo(m + 0.6f * k, 39f * k + dy)
        lineTo(m - 0.6f * k, 39f * k + dy)
        lineTo(m - 0.8f * k, 36.5f * k + dy)
        lineTo(m - 2.3f * k, 23f * k + dy)
        lineTo(m - 2.4f * k, 13f * k + dy)
        cubicTo(m - 2.4f * k, 11f * k + dy, m - 1.6f * k, 9.6f * k + dy, m, 9.6f * k + dy)
        close()
    }
    return Path(body).apply {
        op(rr(-22f, 16.2f, 22f, 22.6f, 2.6f), Path.Op.UNION)   // straight high wing, rounded tips
        op(rr(-6.8f, 34f, 6.8f, 37.6f, 1.6f), Path.Op.UNION)   // stabilizer
        op(rr(-0.5f, 33f, 0.5f, 39.6f, 0.4f), Path.Op.UNION)   // fin
        // the prop
        op(rr(-4.8f, 8.6f, 4.8f, 9.8f, 0.6f), Path.Op.UNION)
    }
}
