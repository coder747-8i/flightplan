package io.github.coder747_8i.flightplan.data

import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/** One breadcrumb: where the airplane was. */
data class Crumb(val lat: Double, val lon: Double, val altFt: Int?, val timeMs: Long, val gsKt: Double?)

/** GPX 1.1, the format every GPS app and mapping tool reads (Garmin, ForeFlight, Google Earth, QGIS...). */
object Gpx {
    private const val FT = 0.3048

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun write(name: String, crumbs: List<Crumb>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="Flightplan Cockpit" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("  <metadata><name>").append(esc(name)).append("</name>")
        crumbs.firstOrNull()?.let { append("<time>").append(Instant.ofEpochMilli(it.timeMs)).append("</time>") }
        append("</metadata>\n  <trk>\n    <name>").append(esc(name)).append("</name>\n    <trkseg>\n")
        for (c in crumbs) {
            append("      <trkpt lat=\"%.6f\" lon=\"%.6f\">".format(java.util.Locale.US, c.lat, c.lon))
            c.altFt?.let { append("<ele>%.1f</ele>".format(java.util.Locale.US, it * FT)) }
            append("<time>").append(Instant.ofEpochMilli(c.timeMs)).append("</time>")
            c.gsKt?.let { append("<speed>%.1f</speed>".format(java.util.Locale.US, it * 0.514444)) }
            append("</trkpt>\n")
        }
        append("    </trkseg>\n  </trk>\n</gpx>\n")
    }

    private val open = Regex("""<(trkpt|rtept)\b([^>]*?)(/?)>""")
    private fun attr(s: String, n: String) = Regex("""\b$n\s*=\s*["']([^"']+)["']""").find(s)?.groupValues?.get(1)?.toDoubleOrNull()
    private fun tag(s: String, n: String) = Regex("""<$n>\s*([^<]*?)\s*</$n>""").find(s)?.groupValues?.get(1)

    /** The track's name and its points; any GPX with track (or route) points reads. */
    fun parse(text: String): Pair<String, List<Crumb>> {
        val name = Regex("""<trk>.*?<name>\s*([^<]*?)\s*</name>""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            ?: tag(text, "name") ?: "Track"
        val out = ArrayList<Crumb>()
        for (m in open.findAll(text)) {
            val lat = attr(m.groupValues[2], "lat") ?: continue
            val lon = attr(m.groupValues[2], "lon") ?: continue
            val body = if (m.groupValues[3] == "/") "" else {
                val end = text.indexOf("</" + m.groupValues[1] + ">", m.range.last)
                if (end < 0) "" else text.substring(m.range.last + 1, end)
            }
            out.add(Crumb(
                lat, lon, tag(body, "ele")?.toDoubleOrNull()?.let { (it / FT).toInt() },
                tag(body, "time")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L,
                tag(body, "speed")?.toDoubleOrNull()?.let { it / 0.514444 },
            ))
        }
        return unesc(name) to out
    }

    /** Google Earth KML, which FltPlan Go and many others export: gx:Track (with times) or a LineString. */
    fun parseKml(text: String): Pair<String, List<Crumb>> {
        val name = tag(text, "name") ?: "Track"
        val out = ArrayList<Crumb>()
        val whens = Regex("""<when>\s*([^<]*?)\s*</when>""").findAll(text).map { runCatching { Instant.parse(it.groupValues[1]).toEpochMilli() }.getOrDefault(0L) }.toList()
        val coords = Regex("""<gx:coord>\s*([^<]*?)\s*</gx:coord>""").findAll(text).toList()
        if (coords.isNotEmpty()) {
            coords.forEachIndexed { i, m ->
                val v = m.groupValues[1].split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
                if (v.size >= 2) out.add(Crumb(v[1], v[0], v.getOrNull(2)?.let { (it / FT).toInt() }, whens.getOrElse(i) { 0L }, null))
            }
        } else for (m in Regex("""<coordinates>\s*([^<]*?)\s*</coordinates>""").findAll(text)) {
            for (t in m.groupValues[1].split(Regex("\\s+"))) {
                val v = t.split(",").mapNotNull { it.toDoubleOrNull() }
                if (v.size >= 2) out.add(Crumb(v[1], v[0], v.getOrNull(2)?.takeIf { it != 0.0 }?.let { (it / FT).toInt() }, 0L, null))
            }
        }
        return unesc(name) to out
    }

    /** Plain CSV with latitude and longitude columns (and optionally altitude, time, speed). */
    fun parseCsv(text: String): Pair<String, List<Crumb>> {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return "Track" to emptyList()
        val sep = if (lines[0].count { it == ';' } > lines[0].count { it == ',' }) ';' else ','
        val h = lines[0].split(sep).map { it.trim().trim('"').lowercase() }
        fun col(vararg n: String) = h.indexOfFirst { c -> n.any { c == it || c.startsWith(it) } }
        val la = col("lat"); val lo = col("lon", "lng"); val al = col("alt", "ele", "height"); val ti = col("time", "date", "utc"); val sp = col("speed", "gs", "groundspeed")
        if (la < 0 || lo < 0) return "Track" to emptyList()
        val out = lines.drop(1).mapNotNull { l ->
            val f = l.split(sep).map { it.trim().trim('"') }
            val lat = f.getOrNull(la)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = f.getOrNull(lo)?.toDoubleOrNull() ?: return@mapNotNull null
            Crumb(lat, lon, f.getOrNull(al)?.toDoubleOrNull()?.toInt(), f.getOrNull(ti)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L, f.getOrNull(sp)?.toDoubleOrNull())
        }
        return "Track" to out
    }

    /**
     * JSON position logs, as Android loggers write them: {"Name": "...", "Locations": [{"Latitude", "Longitude",
     * "Altitude" (metres), "Speed" (m/s), "Timestamp" (epoch ms)}, ...]}. Key case doesn't matter.
     */
    fun parseJson(text: String): Pair<String, List<Crumb>> {
        val num = "(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)"
        fun field(obj: String, vararg names: String): Double? {
            for (n in names) Regex("\"$n\"\\s*:\\s*\"?$num\"?", RegexOption.IGNORE_CASE).find(obj)?.let { return it.groupValues[1].toDoubleOrNull() }
            return null
        }
        val name = Regex("\"name\"\\s*:\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
            ?.trim { it == '-' || it.isWhitespace() }?.takeIf { it.isNotEmpty() } ?: "Track"
        val out = ArrayList<Crumb>()
        for (m in Regex("\\{[^{}]*\\}").findAll(text)) {
            val o = m.value
            val lat = field(o, "latitude", "lat") ?: continue
            val lon = field(o, "longitude", "lon", "lng") ?: continue
            if (abs(lat) > 90 || abs(lon) > 180) continue
            val t = field(o, "timestamp", "time", "t")?.let { if (it < 1e11) it * 1000 else it }?.toLong() ?: 0L
            out.add(Crumb(lat, lon, field(o, "altitude", "alt", "ele", "elevation")?.let { (it / FT).roundToInt() }, t, field(o, "speed", "gs")?.let { it / 0.514444 }))
        }
        return name to out
    }

    /**
     * Plain text: one position per line, latitude then longitude, split by commas, spaces, tabs or semicolons
     * ("32.5986, -114.6673", "32.5986 -114.6673 1200"). A third number is the altitude in feet, an ISO time on the line is the
     * time, and N/S/E/W letters work. Longitude first reads too when it can't be a latitude. Lines with other words are skipped.
     */
    fun parsePlain(text: String): Pair<String, List<Crumb>> {
        val iso = Regex("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?Z?")
        val numRe = Regex("(?:([NSEW])\\s*(-?\\d+(?:\\.\\d+)?)|(-?\\d+(?:\\.\\d+)?)\\s*\u00b0?\\s*([NSEW])?)", RegexOption.IGNORE_CASE)
        val out = ArrayList<Crumb>()
        for (raw in text.lines()) {
            var l = raw.trim()
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("//")) continue
            val tm = iso.find(l)?.value
            if (tm != null) l = l.replace(tm, " ")
            val nums = ArrayList<Double>()
            val rest = numRe.replace(l) { m ->
                val h = (m.groupValues[1] + m.groupValues[4]).uppercase()
                val v = m.groupValues[2].ifEmpty { m.groupValues[3] }.toDouble()
                nums.add(if (h.contains('S') || h.contains('W')) -abs(v) else v)
                " "
            }
            // 12-16-2026 is a date, not a position: coordinates never run a digit straight into a minus and a digit
            if (nums.size < 2 || rest.any { it.isLetter() } || Regex("\\d-\\d").containsMatchIn(l)) continue
            var lat = nums[0]; var lon = nums[1]
            if (abs(lat) > 90 && abs(lon) <= 90) { val t = lat; lat = lon; lon = t }
            if (abs(lat) > 90 || abs(lon) > 180) continue
            val t = tm?.let { runCatching { Instant.parse(it.replace(' ', 'T') + (if (it.endsWith("Z")) "" else "Z")).toEpochMilli() }.getOrNull() } ?: 0L
            out.add(Crumb(lat, lon, nums.getOrNull(2)?.toInt(), t, null))
        }
        return "Track" to out
    }

    /** GPX, KML, CSV, JSON or plain text, told apart by what the file contains. */
    fun parseAny(text: String): Pair<String, List<Crumb>> = when {
        text.contains("<gpx", ignoreCase = true) -> parse(text)
        text.contains("<kml", ignoreCase = true) -> parseKml(text)
        text.trimStart().let { it.startsWith("{") || it.startsWith("[") } -> parseJson(text)
        else -> parseCsv(text).let { if (it.second.isNotEmpty()) it else parsePlain(text) }
    }

    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
}
