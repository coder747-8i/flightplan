package io.github.coder747_8i.flightplan.plates

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** One word printed on a plate, centered at (x, y) in PDF points from the page's top left. */
data class Word(val text: String, val x: Double, val y: Double)

/**
 * Where a plate sits on the earth: page point = (x0 + kx·(lon − lon0), y0 + ky·(lat − lat0)).
 * "grid" fits come from the latitude/longitude ticks printed on airport diagrams and are exact;
 * "fixes" fits match the fix and navaid names on an approach's plan view to their positions, and
 * are good to about the distance between a fix symbol and its name.
 */
data class PlateFit(
    val kind: String, val lat0: Double, val lon0: Double, val x0: Double, val y0: Double, val kx: Double, val ky: Double,
    val pageW: Double, val pageH: Double, val points: Int, val residualPt: Double,
) {
    fun toPage(lat: Double, lon: Double) = (x0 + kx * (lon - lon0)) to (y0 + ky * (lat - lat0))

    fun encode() = listOf(kind, lat0, lon0, x0, y0, kx, ky, pageW, pageH, points, residualPt).joinToString(" ")

    companion object {
        fun decode(s: String): PlateFit? = runCatching {
            val p = s.trim().split(" ")
            PlateFit(p[0], p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7].toDouble(), p[8].toDouble(), p[9].toInt(), p[10].toDouble())
        }.getOrNull()
    }
}

object Plates {
    private var loaderReady = false

    /** The words on the first page and its size in points; null for a rotated page (not fitted). */
    fun words(ctx: Context, pdf: File): Triple<List<Word>, Double, Double>? {
        if (!loaderReady) { PDFBoxResourceLoader.init(ctx.applicationContext); loaderReady = true }
        PDDocument.load(pdf).use { doc ->
            val page = doc.getPage(0)
            if (page.rotation % 360 != 0) return null
            val box = page.cropBox
            val out = mutableListOf<Word>()
            val stripper = object : PDFTextStripper() {
                override fun writeString(text: String, positions: MutableList<TextPosition>) {
                    var cur = StringBuilder(); var x0 = 0.0; var x1 = 0.0; var y = 0.0; var h = 0.0
                    fun flush() {
                        if (cur.isNotEmpty()) out.add(Word(cur.toString(), (x0 + x1) / 2, y - h / 2))
                        cur = StringBuilder()
                    }
                    for (p in positions) {
                        val ch = p.unicode ?: continue
                        if (ch.isBlank()) { flush(); continue }
                        if (cur.isEmpty()) { x0 = p.xDirAdj.toDouble(); y = p.yDirAdj.toDouble(); h = p.heightDir.toDouble() }
                        // a jump in position inside one run of text is a new word
                        else if (abs(p.yDirAdj - y) > h || p.xDirAdj - x1 > p.widthDirAdj * 2.5) { flush(); x0 = p.xDirAdj.toDouble(); y = p.yDirAdj.toDouble(); h = p.heightDir.toDouble() }
                        cur.append(ch)
                        x1 = (p.xDirAdj + p.widthDirAdj).toDouble()
                    }
                    flush()
                }
            }
            stripper.sortByPosition = true
            stripper.startPage = 1
            stripper.endPage = 1
            stripper.getText(doc)
            return Triple(out, box.width.toDouble(), box.height.toDouble())
        }
    }

    private val LAT = Regex("^(\\d{2})°(\\d{1,2}(?:\\.\\d+)?)['’]?([NS])$")
    private val LON = Regex("^(\\d{2,3})°(\\d{1,2}(?:\\.\\d+)?)['’]?([EW])$")

    /** Airport diagrams: least squares through the printed latitude and longitude ticks. */
    fun gridFit(words: List<Word>, w: Double, h: Double): PlateFit? {
        val lats = words.mapNotNull { wd -> LAT.matchEntire(wd.text)?.let { m -> (m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 60) * (if (m.groupValues[3] == "S") -1 else 1) to wd.y } }
        val lons = words.mapNotNull { wd -> LON.matchEntire(wd.text)?.let { m -> (m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 60) * (if (m.groupValues[3] == "W") -1 else 1) to wd.x } }
        if (lats.map { it.first }.distinct().size < 2 || lons.map { it.first }.distinct().size < 2) return null
        val (ky, by) = line(lats)
        val (kx, bx) = line(lons)
        val lat0 = lats.map { it.first }.average(); val lon0 = lons.map { it.first }.average()
        // sanity: north up, east right, and close to the true shape (a diagram is drawn to scale)
        if (ky >= 0 || kx <= 0) return null
        val shape = kx / (-ky * cos(Math.toRadians(lat0)))
        if (shape !in 0.75..1.33) return null
        val res = (lats.map { abs(ky * it.first + by - it.second) } + lons.map { abs(kx * it.first + bx - it.second) }).average()
        return PlateFit("grid", lat0, lon0, kx * lon0 + bx, ky * lat0 + by, kx, ky, w, h, lats.size + lons.size, res)
    }

    private fun line(pts: List<Pair<Double, Double>>): Pair<Double, Double> {
        val mx = pts.map { it.first }.average(); val my = pts.map { it.second }.average()
        val k = pts.sumOf { (it.first - mx) * (it.second - my) } / pts.sumOf { (it.first - mx) * (it.first - mx) }
        return k to (my - k * mx)
    }

    /** Names worth looking up: fixes (5 letters) and navaids (3), on the plan view only. */
    fun candidates(words: List<Word>, h: Double): List<Word> =
        words.filter { it.text.matches(Regex("^[A-Z]{3}$|^[A-Z]{5}$")) && it.y in h * 0.15..h * 0.66 && it.text !in COMMON }

    private val COMMON = setOf(
        "APP", "CRS", "RWY", "MAP", "DME", "GPS", "VOR", "NDB", "ILS", "LOC", "TDZ", "TDZE", "ELEV", "FAF", "IAF", "MSA", "CAT", "MDA",
        "NOT", "FOR", "THE", "AND", "TWR", "GND", "APCH", "RNAV", "LNAV", "VNAV", "HOLD", "CLIMB", "TURN", "RIGHT", "NOTE", "MALSR",
        "REIL", "HIRL", "MIRL", "PAPI", "VASI", "ATIS", "CTAF", "UNICOM", "FAA", "ALL", "NAV", "RADAR", "REQUIRED", "LEFT", "MISSED",
        "SCALE", "INSET", "MAGNETIC", "NORTH", "SOUTH", "EAST", "WEST", "UNTIL", "DIRECT", "ZONE", "AREA", "CEIL", "VIS", "NA", "PROC",
    )

    /**
     * Approach plates: match fix names to their positions and fit scale and offset (the plan view
     * is north up and to scale). Pairs propose a fit; the one most other fixes agree with wins,
     * then a least-squares pass over those.
     */
    fun fixFit(words: List<Word>, pos: Map<String, Pair<Double, Double>>, aptLat: Double, aptLon: Double, w: Double, h: Double): PlateFit? {
        val c = cos(Math.toRadians(aptLat))
        data class P(val x: Double, val y: Double, val e: Double, val n: Double)
        val pts = candidates(words, h).mapNotNull { wd ->
            val (la, lo) = pos[wd.text] ?: return@mapNotNull null
            val e = (lo - aptLon) * 60 * c; val n = (la - aptLat) * 60
            if (hypot(e, n) > 60) null else P(wd.x, wd.y, e, n)
        }.distinctBy { "${it.e},${it.n},${it.x.toInt()}" }
        if (pts.size < 3) return null
        val tol = 14.0
        var best: List<P> = emptyList(); var bestErr = Double.MAX_VALUE
        for (i in pts.indices) for (j in i + 1 until pts.size) {
            val a = pts[i]; val b = pts[j]
            val dm = hypot(b.e - a.e, b.n - a.n); val dp = hypot(b.x - a.x, b.y - a.y)
            if (dm < 1.0 || dp < 20) continue
            // north up: the page direction must match the map direction
            val angMap = atan2(b.n - a.n, b.e - a.e); val angPage = atan2(-(b.y - a.y), b.x - a.x)
            var dAng = abs(angMap - angPage); if (dAng > Math.PI) dAng = 2 * Math.PI - dAng
            if (dAng > Math.toRadians(8.0)) continue
            val s = dp / dm
            if (s !in 2.0..80.0) continue
            val tx = a.x - s * a.e; val ty = a.y + s * a.n
            val inl = pts.filter { hypot(it.x - (s * it.e + tx), it.y - (ty - s * it.n)) < tol }
            val err = inl.sumOf { hypot(it.x - (s * it.e + tx), it.y - (ty - s * it.n)) }
            if (inl.size > best.size || (inl.size == best.size && err < bestErr)) { best = inl; bestErr = err }
        }
        if (best.size < 3) return null
        // least squares: x = s·e + tx, y = ty − s·n
        val me = best.map { it.e }.average(); val mn = best.map { it.n }.average()
        val mx = best.map { it.x }.average(); val my = best.map { it.y }.average()
        val s = best.sumOf { (it.x - mx) * (it.e - me) - (it.y - my) * (it.n - mn) } / best.sumOf { (it.e - me) * (it.e - me) + (it.n - mn) * (it.n - mn) }
        val tx = mx - s * me; val ty = my + s * mn
        val res = best.map { hypot(it.x - (s * it.e + tx), it.y - (ty - s * it.n)) }.average()
        return PlateFit("fixes", aptLat, aptLon, tx, ty, s * 60 * c, -s * 60, w, h, best.size, res)
    }

    /** Draw page one at [widthPx] wide, white background (the FAA plates are transparent). */
    fun render(pdf: File, widthPx: Int): Bitmap {
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val hPx = (widthPx.toDouble() * p.height / p.width).toInt()
                    val bmp = Bitmap.createBitmap(widthPx, hPx, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }
}
