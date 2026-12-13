package io.github.coder747_8i.flightplan.nav

import io.github.coder747_8i.flightplan.wx.Category
import io.github.coder747_8i.flightplan.wx.Conditions
import io.github.coder747_8i.flightplan.wx.Taf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Go / no-go for the flight you're about to make: the web app's verdict (web/src/lib/nav/verdict.ts)
// for "now", from what the phone can check: the weather at each end when you'd be there against
// your personal minimums, crosswind, density altitude, TFRs and AIRMETs/SIGMETs on the route,
// NOTAMs that close an airport or runway, daylight, and fuel. Advisory only: the pilot decides.

enum class Call(val word: String) { GO("GO"), CAUTION("CAUTION"), NOGO("NO-GO") }

private fun worse(a: Call, b: Call) = if (b.ordinal > a.ordinal) b else a

data class Factor(val call: Call, val category: String, val title: String, val detail: String = "")

data class Verdict(val call: Call, val headline: String, val factors: List<Factor>)

/** The pilot's personal minimums (web Settings → Personal minimums, saved on the server). */
data class Minimums(
    val ceilingFt: Int = 3000, val visSm: Double = 5.0, val windKt: Int = 25, val gustKt: Int = 25, val gustSpreadKt: Int = 15,
    val xwindPct: Int = 80, val tstmCaution: Int = 15, val tstmNogo: Int = 40, val densityAltFt: Int = 6000, val nightOk: Boolean = true, val ifr: Boolean = false,
) {
    companion object {
        fun from(o: JsonObject?): Minimums {
            if (o == null) return Minimums()
            fun d(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
            fun b(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull
            val m = Minimums()
            return Minimums(
                d("ceilingFt")?.roundToInt() ?: m.ceilingFt, d("visSm") ?: m.visSm, d("windKt")?.roundToInt() ?: m.windKt, d("gustKt")?.roundToInt() ?: m.gustKt,
                d("gustSpreadKt")?.roundToInt() ?: m.gustSpreadKt, d("xwindPct")?.roundToInt() ?: m.xwindPct, d("tstmCaution")?.roundToInt() ?: m.tstmCaution,
                d("tstmNogo")?.roundToInt() ?: m.tstmNogo, d("densityAltFt")?.roundToInt() ?: m.densityAltFt, b("nightOk") ?: m.nightOk, b("ifr") ?: m.ifr,
            )
        }
    }
}

/** Departure, a fuel stop or the destination, with its weather when you'd be there. */
data class End(
    val role: String, val airport: String, val isAirport: Boolean, val lat: Double, val lon: Double,
    val cond: Conditions?, val source: String, val station: String, val offsetNm: Double,
    /** a TEMPO / PROB group covering the time you'd be there */
    val tempo: Pair<Category?, String>?,
    val runways: List<Pair<String, Double>>, val elev: Int, val whenMs: Long,
)

/** An area the route may cross: TFR, SIGMET, AIRMET or G-AIRMET. */
data class Area(val kind: String, val call: Call, val title: String, val detail: String, val rings: List<List<Pair<Double, Double>>>)

data class NotamItem(val number: String, val location: String, val icao: String, val raw: String, val text: String, val startMs: Long?, val endMs: Long?)

data class FuelPlan(val onboardGal: Double, val gph: Double, val reserveMin: Double, val flightMin: Double)

object Briefing {
    private val LOCAL = DateTimeFormatter.ofPattern("EEE HH:mm")
    fun localWhen(ms: Long): String = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(LOCAL)

    fun summary(c: Conditions): String = listOfNotNull(
        c.windKt?.let { w -> if (w == 0) "wind calm" else "wind " + (if (c.windVariable || c.windDir == null) "variable" else "%03d°".format(c.windDir)) + " $w" + (c.gustKt?.let { " gusting $it" } ?: "") + " kt" },
        c.visSm?.let { (if (c.visPlus) "more than " else "") + Conditions.fmtVis(it) + " SM" },
        c.ceilingFt?.let { "ceiling %,d ft".format(it) } ?: if (c.clouds.isEmpty() && c.vvFt == null) "sky clear" else "no ceiling",
        c.wx.takeIf { it.isNotEmpty() }?.joinToString(" "),
    ).joinToString(", ")

    /** Crosswind and headwind on the runway with the least crosswind (headwind > -5 kt). */
    fun bestRunway(runways: List<Pair<String, Double>>, wdir: Double, speed: Double): Triple<String, Double, Double>? {
        var best: Triple<String, Double, Double>? = null
        for ((id, hdg) in runways) {
            val a = Math.toRadians(wdir - hdg)
            val x = abs(speed * sin(a)); val head = speed * cos(a)
            if (head > -5 && (best == null || x < best.second)) best = Triple(id, x, head)
        }
        return best
    }

    private fun endChecks(e: End, m: Minimums, maxXwind: Double, out: MutableList<Factor>) {
        val who = "${e.role} ${e.airport}"
        val time = localWhen(e.whenMs)
        val c = e.cond
        if (c == null) {
            if (e.isAirport) out.add(Factor(Call.CAUTION, "Weather", "No report for $who at $time", "No METAR or TAF within 30 NM covers this airport and time. Get a briefing before you go."))
            return
        }
        val src = if (e.station != e.airport && e.offsetNm > 1) "${e.source} from ${e.station} (${e.offsetNm.roundToInt()} NM away)" else e.source
        var worst = Call.GO
        fun push(call: Call, title: String, detail: String) { worst = worse(worst, call); out.add(Factor(call, "Weather", title, detail)) }
        val sum = summary(c)
        val cat = c.category
        when (cat) {
            Category.IFR, Category.LIFR -> push(if (m.ifr) Call.CAUTION else Call.NOGO, "$who ${cat.name} at $time", "$sum ($src).")
            Category.MVFR -> push(Call.CAUTION, "$who marginal VFR at $time", "$sum ($src).")
            else -> if (cat != null) {
                val lowCeil = c.ceilingFt != null && c.ceilingFt!! < m.ceilingFt
                val lowVis = c.visSm != null && c.visSm < m.visSm && !c.visPlus
                if (lowCeil || lowVis) push(Call.CAUTION, "$who below your minimums at $time", "$sum; your minimums are %,d ft and %s SM ($src).".format(m.ceilingFt, Conditions.fmtVis(m.visSm)))
            }
        }
        val wx = c.wx.joinToString(" ")
        if ("TS" in wx) push(Call.NOGO, "Thunderstorms at $who at $time", "$sum ($src).")
        if ("FZ" in wx) push(Call.NOGO, "Freezing precipitation at $who", "$sum ($src).")
        else if ("SN" in wx) push(Call.CAUTION, "Snow at $who", "$sum ($src).")
        e.tempo?.let { (tcat, text) ->
            if ("TS" in text) {
                val prob = text.startsWith("PROB")
                push(if (prob) Call.CAUTION else Call.NOGO, "${if (prob) "Possible" else "Temporary"} thunderstorms in the $who TAF", text)
            } else if (tcat == Category.IFR || tcat == Category.LIFR) push(Call.CAUTION, "$who TAF has temporary ${tcat.name}", text)
        }
        // wind
        val wspd = (c.windKt ?: 0).toDouble()
        val gust = (c.gustKt ?: c.windKt ?: 0).toDouble()
        val gtxt = c.gustKt?.let { " gusting $it" } ?: ""
        if (wspd > m.windKt) push(Call.NOGO, "$who wind ${wspd.roundToInt()} kt", "Above your ${m.windKt} kt limit ($src).")
        else if (gust > m.gustKt) push(Call.NOGO, "$who gusts ${gust.roundToInt()} kt", "Above your ${m.gustKt} kt gust limit ($src).")
        else if (gust - wspd > m.gustSpreadKt) push(Call.CAUTION, "$who gust spread ${(gust - wspd).roundToInt()} kt", "Wind ${wspd.roundToInt()}$gtxt kt ($src).")
        val wdir = if (c.windVariable) null else c.windDir
        if (wdir != null && gust >= 3 && e.runways.isNotEmpty()) {
            val b = bestRunway(e.runways, wdir.toDouble(), gust)
            if (b != null && b.second > maxXwind) push(Call.NOGO, "$who crosswind ${b.second.roundToInt()} kt (runway ${b.first})", "Above this aircraft's ${maxXwind.roundToInt()} kt demonstrated crosswind. Wind %03d° ${wspd.roundToInt()}$gtxt kt ($src).".format(wdir))
            else if (b != null && b.second > maxXwind * m.xwindPct / 100) push(Call.CAUTION, "$who crosswind ${b.second.roundToInt()} kt (runway ${b.first})", "${(b.second / maxXwind * 100).roundToInt()}% of the ${maxXwind.roundToInt()} kt demonstrated crosswind. Wind %03d° ${wspd.roundToInt()}$gtxt kt ($src).".format(wdir))
        } else if (wdir == null && wspd >= 10) push(Call.CAUTION, "$who wind variable at ${wspd.roundToInt()} kt", "Expect a crosswind on any runway ($src).")
        // density altitude at departure
        if (e.role == "Departure" && c.tempC != null) {
            val altimHpa = (c.altimInHg ?: 29.92) / 0.02953
            val pa = e.elev + (1013.25 - altimHpa) * 30
            val isa = 15 - 2 * pa / 1000
            val da = pa + 120 * (c.tempC - isa)
            if (da > m.densityAltFt) push(Call.CAUTION, "Density altitude %,d ft at ${e.airport}".format((da / 100).roundToInt() * 100),
                "Field elevation %,d ft, %d°F. Expect a longer takeoff roll and weaker climb; check the POH charts.".format(e.elev, (c.tempC * 9 / 5.0 + 32).roundToInt()))
        }
        if (worst == Call.GO) out.add(Factor(Call.GO, "Weather", "$who at $time", (cat?.let { "${it.name} · " } ?: "") + "$sum ($src)"))
    }

    // ---- NOTAMs (web/src/lib/wx/notams.ts classify) ------------------------------------

    private val AD_CLSD = Regex("\\b(?:AD AP|AD|AP|AERODROME|AIRPORT) CLSD\\b")
    private val RWY_CLSD = Regex("\\bRWY (\\d{1,2}[LRCW]?)(?:/(\\d{1,2}[LRCW]?))? CLSD\\b")

    private fun notamChecks(e: End, faa: String, notams: List<NotamItem>, out: MutableList<Factor>) {
        val who = "${e.role} ${e.airport}"
        val here = notams.filter { n ->
            (n.location.equals(faa, true) || n.location.equals(e.airport, true) || n.icao.equals(e.airport, true)) &&
                (n.startMs == null || n.startMs <= e.whenMs) && (n.endMs == null || n.endMs >= e.whenMs)
        }
        val closed = mutableListOf<String>()
        for (n in here) {
            val t = n.raw.uppercase()
            val text = "NOTAM ${n.number}: ${n.text}"
            when {
                AD_CLSD.containsMatchIn(t) && "RWY" !in t && "TWY" !in t -> out.add(Factor(Call.NOGO, "NOTAM", "$who closed", text))
                RWY_CLSD.find(t) != null -> RWY_CLSD.find(t)!!.groupValues.let { g -> closed.add(g[1]); if (g[2].isNotEmpty()) closed.add(g[2]) }
                "FUEL" in t && ("UNAVBL" in t || "NOT AVBL" in t || " OTS" in t || "U/S" in t) ->
                    out.add(if (e.role == "Fuel stop") Factor(Call.NOGO, "NOTAM", "No fuel at fuel stop ${e.airport}", text) else Factor(Call.CAUTION, "NOTAM", "Fuel unavailable at ${e.airport}", text))
            }
        }
        if (closed.isNotEmpty()) {
            fun norm(s: String) = s.trimStart('0')
            val ends = e.runways.map { it.first }
            val all = ends.isNotEmpty() && ends.all { r -> closed.any { norm(it) == norm(r) } }
            val list = closed.distinct().joinToString(", ")
            out.add(if (all) Factor(Call.NOGO, "NOTAM", "All runways closed at ${e.airport}", "Runways $list closed when you'd be there (NOTAM).")
            else Factor(Call.CAUTION, "NOTAM", "Runway $list closed at ${e.airport}", "Plan for the runways that are open: check the crosswind on them."))
        }
    }

    // ---- geometry -----------------------------------------------------------------------

    /** Points along the path every ~1 NM, as (lat, lon). */
    fun densify(path: List<Pair<Double, Double>>, stepNm: Double = 1.0): List<Pair<Double, Double>> {
        if (path.size < 2) return path
        val out = mutableListOf(path.first())
        for (i in 1 until path.size) {
            val (a1, o1) = path[i - 1]; val (a2, o2) = path[i]
            val d = Geo.distanceNm(a1, o1, a2, o2)
            val n = (d / stepNm).toInt().coerceAtLeast(1)
            for (k in 1..n) out.add((a1 + (a2 - a1) * k / n) to (o1 + (o2 - o1) * k / n))
        }
        return out
    }

    fun inside(lat: Double, lon: Double, ring: List<Pair<Double, Double>>): Boolean {
        var c = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val (yi, xi) = ring[i]; val (yj, xj) = ring[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) c = !c
            j = i
        }
        return c
    }

    fun crosses(points: List<Pair<Double, Double>>, a: Area) = a.rings.any { r -> r.size >= 3 && points.any { (la, lo) -> inside(la, lo, r) } }

    // ---- daylight (NOAA sunrise equation, civil twilight) --------------------------------

    /** Civil twilight [start, end] in UTC ms for the day containing [ms] at (lat, lon); null in polar day/night. */
    fun twilight(lat: Double, lon: Double, ms: Long): Pair<Long, Long>? {
        val day = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        val jd = day.toEpochDay() + 2440587.5 + 0.5 // Julian day at noon UTC
        val n = jd - 2451545.0 + 0.0008
        val jStar = n - lon / 360
        val mAnom = Math.toRadians((357.5291 + 0.98560028 * jStar) % 360)
        val cEq = 1.9148 * sin(mAnom) + 0.02 * sin(2 * mAnom) + 0.0003 * sin(3 * mAnom)
        val lam = Math.toRadians((Math.toDegrees(mAnom) + cEq + 180 + 102.9372) % 360)
        val jTransit = 2451545.0 + jStar + 0.0053 * sin(mAnom) - 0.0069 * sin(2 * lam)
        val dec = asin(sin(lam) * sin(Math.toRadians(23.44)))
        val cosW = (sin(Math.toRadians(-6.0)) - sin(Math.toRadians(lat)) * sin(dec)) / (cos(Math.toRadians(lat)) * cos(dec))
        if (cosW < -1 || cosW > 1) return null
        val w = Math.toDegrees(acos(cosW)) / 360
        fun toMs(j: Double) = ((j - 2440587.5) * 86400000).toLong()
        return toMs(jTransit - w) to toMs(jTransit + w)
    }

    /** Is it night (outside civil twilight) at this place and time? */
    fun isNight(lat: Double, lon: Double, ms: Long): Boolean {
        val t = twilight(lat, lon, ms) ?: return false
        return ms < t.first || ms > t.second
    }

    // ---- TAF at a time ------------------------------------------------------------------

    /** UTC ms for day-of-month/hour/minute, in the month that puts it nearest [nearMs]. */
    fun dayTime(day: Int, hour: Int, min: Int, nearMs: Long): Long {
        val now = Instant.ofEpochMilli(nearMs).atZone(ZoneOffset.UTC)
        return listOf(-1L, 0L, 1L).mapNotNull { dm ->
            val base = now.plusMonths(dm)
            runCatching {
                val h = if (hour == 24) 0 else hour
                var z = ZonedDateTime.of(base.year, base.monthValue, day, h, min, 0, 0, ZoneOffset.UTC)
                if (hour == 24) z = z.plusDays(1)
                z.toInstant().toEpochMilli()
            }.getOrNull()
        }.minByOrNull { abs(it - nearMs) } ?: nearMs
    }

    private val SPAN = Regex("^(\\d{2})(\\d{2})/(\\d{2})(\\d{2})$")
    private fun span(tok: String?, near: Long) = tok?.let { SPAN.find(it)?.groupValues }?.let {
        dayTime(it[1].toInt(), it[2].toInt(), 0, near) to dayTime(it[3].toInt(), it[4].toInt(), 0, near)
    }

    /** The prevailing forecast at [t], any TEMPO/PROB group covering it, and whether the TAF covers [t] at all. */
    fun tafAt(taf: Taf, t: Long): Triple<Conditions?, Pair<Category?, String>?, Boolean> {
        var cond: Conditions? = null
        var tempo: Pair<Category?, String>? = null
        var validEnd = Long.MIN_VALUE; var validStart = Long.MAX_VALUE
        for (p in taf.periods) {
            val toks = p.text.split(" ")
            when {
                p.kind == "BASE" -> {
                    toks.firstNotNullOfOrNull { span(it, t) }?.let { (a, b) -> validStart = a; validEnd = b }
                    cond = p.cond
                }
                p.kind == "FM" -> {
                    val g = Regex("^FM(\\d{2})(\\d{2})(\\d{2})").find(toks[0])?.groupValues ?: continue
                    if (dayTime(g[1].toInt(), g[2].toInt(), g[3].toInt(), t) <= t) cond = p.cond
                }
                p.kind == "BECMG" -> span(toks.getOrNull(1), t)?.let { (a, _) -> if (a <= t) cond = merge(cond, p.cond) }
                p.kind == "TEMPO" || p.kind.startsWith("PROB") -> {
                    val s = toks.firstNotNullOfOrNull { span(it, t) }
                    if (s != null && t in s.first..s.second && tempo == null) tempo = p.cond.category to p.text
                }
            }
        }
        return Triple(cond, tempo, t in validStart..validEnd)
    }

    private fun merge(a: Conditions?, b: Conditions): Conditions = if (a == null) b else a.copy(
        windDir = b.windDir ?: a.windDir, windVariable = if (b.windKt != null) b.windVariable else a.windVariable, windKt = b.windKt ?: a.windKt,
        gustKt = if (b.windKt != null) b.gustKt else a.gustKt, visSm = b.visSm ?: a.visSm, visPlus = if (b.visSm != null) b.visPlus else a.visPlus,
        wx = b.wx.ifEmpty { a.wx }, clouds = b.clouds.ifEmpty { a.clouds }, vvFt = b.vvFt ?: a.vvFt,
    )

    // ---- the call -----------------------------------------------------------------------

    fun evaluate(
        ends: List<End>, faaIds: Map<String, String>, path: List<Pair<Double, Double>>, areas: List<Area>?, notams: List<NotamItem>?, notamNote: String?,
        fuel: FuelPlan?, m: Minimums, maxXwind: Double, nowMs: Long,
    ): Verdict {
        val out = mutableListOf<Factor>()
        for (e in ends) endChecks(e, m, maxXwind, out)
        // areas on the route
        val pts = densify(path)
        if (areas == null) out.add(Factor(Call.CAUTION, "En route", "TFRs and advisories not checked", "The server couldn't be reached. Check TFRs before you go."))
        else {
            val hit = areas.filter { crosses(pts, it) }
            for (a in hit) out.add(Factor(a.call, a.kind, a.title, a.detail))
            if (hit.isEmpty() && pts.size >= 2) out.add(Factor(Call.GO, "En route", "No TFRs, SIGMETs or AIRMETs on the route", "${areas.count { it.kind == "TFR" }} TFRs and ${areas.size - areas.count { it.kind == "TFR" }} advisories checked."))
        }
        // NOTAMs
        if (notams != null) {
            val before = out.size
            for (e in ends) notamChecks(e, faaIds[e.airport] ?: e.airport, notams, out)
            if (out.size == before) out.add(Factor(Call.GO, "NOTAM", "${notams.size} NOTAMs checked", "Nothing closes an airport or runway you use, and no fuel outage."))
        } else out.add(Factor(Call.GO, "NOTAM", "NOTAMs not checked", notamNote ?: "Add FAA NOTAM credentials on the server, or check NOTAMs at 1800wxbrief."))
        // daylight
        val dark = ends.filter { isNight(it.lat, it.lon, it.whenMs) }
        if (dark.isNotEmpty()) {
            val e = dark.last()
            out.add(Factor(if (m.nightOk) Call.CAUTION else Call.NOGO, "Daylight", "Night at ${e.role.lowercase()} ${e.airport}",
                "Civil twilight ends ${twilight(e.lat, e.lon, e.whenMs)?.second?.let { localWhen(it) } ?: ""}; you'd be there ${localWhen(e.whenMs)}." + if (m.nightOk) "" else " Your minimums say no night flight."))
        } else if (ends.isNotEmpty()) {
            val last = ends.last()
            twilight(last.lat, last.lon, last.whenMs)?.let { (_, end) ->
                val spare = (end - last.whenMs) / 60000
                out.add(Factor(if (spare < 30) Call.CAUTION else Call.GO, "Daylight", if (spare < 30) "Arriving ${spare} min before dark" else "Daylight all the way", "Civil twilight ends ${localWhen(end)} at ${last.airport}."))
            }
        }
        // fuel
        if (fuel != null && fuel.gph > 0) {
            val burn = fuel.flightMin / 60 * fuel.gph
            val left = fuel.onboardGal - burn
            val leftMin = left / fuel.gph * 60
            out.add(when {
                leftMin < fuel.reserveMin -> Factor(Call.NOGO, "Fuel", "Landing with %.1f gal (%d min)".format(left, leftMin.roundToInt()), "Below your ${fuel.reserveMin.roundToInt()} min reserve. %.1f gal on board, %.1f gal to burn over %d min.".format(fuel.onboardGal, burn, fuel.flightMin.roundToInt()))
                leftMin < fuel.reserveMin + 15 -> Factor(Call.CAUTION, "Fuel", "Landing with %.1f gal (%d min)".format(left, leftMin.roundToInt()), "Less than 15 min above your reserve. Headwinds will eat it.")
                else -> Factor(Call.GO, "Fuel", "Landing with %.1f gal (%d min)".format(left, leftMin.roundToInt()), "%.1f gal on board, %.1f gal to burn, %d min reserve. From the Tools tab.".format(fuel.onboardGal, burn, fuel.reserveMin.roundToInt()))
            })
        }
        // worst first, otherwise in the order found
        val sorted = out.withIndex().sortedWith(compareByDescending<IndexedValue<Factor>> { it.value.call.ordinal }.thenBy { it.index }).map { it.value }
        val call = sorted.fold(Call.GO) { a, x -> worse(a, x.call) }
        val problems = sorted.count { it.call == call && call != Call.GO }
        val headline = when {
            call == Call.GO -> "Within your minimums"
            problems == 1 -> sorted[0].title
            call == Call.CAUTION -> "${sorted[0].title} · and ${problems - 1} more to review"
            else -> "${sorted[0].title} · and ${problems - 1} more"
        }
        return Verdict(call, headline, sorted)
    }
}
