package io.github.coder747_8i.flightplan.data

import io.github.coder747_8i.flightplan.nav.Geo

/** Where the airplane was at one moment of a recorded track. */
data class Fix(val lat: Double, val lon: Double, val altFt: Int?, val gsKt: Double?, val track: Double, val index: Int)

/**
 * Replays a track: position by time. A track with no usable times (a drawn KML line) is paced
 * at its own ground speeds, or 100 kt when it has none.
 */
class TrackPlayer(val crumbs: List<Crumb>) {
    /** milliseconds from the start for each point, never going backwards */
    val t: LongArray = LongArray(crumbs.size)
    val durationMs: Long

    init {
        val timed = crumbs.size > 1 && crumbs.all { it.timeMs > 0 } && crumbs.last().timeMs > crumbs.first().timeMs
        if (timed) {
            var prev = 0L
            for (i in crumbs.indices) { prev = maxOf(prev, crumbs[i].timeMs - crumbs[0].timeMs); t[i] = prev }
        } else {
            var acc = 0.0
            for (i in 1 until crumbs.size) {
                val d = Geo.distanceNm(crumbs[i - 1].lat, crumbs[i - 1].lon, crumbs[i].lat, crumbs[i].lon)
                val v = (crumbs[i].gsKt ?: DEFAULT_KT).coerceAtLeast(30.0)
                acc += d / v * 3_600_000.0
                t[i] = acc.toLong()
            }
        }
        durationMs = t.lastOrNull() ?: 0L
    }

    /** The point at or before [ms] */
    private fun indexAt(ms: Long): Int {
        var lo = 0; var hi = t.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (t[mid] <= ms) lo = mid else hi = mid - 1 }
        return lo
    }

    fun at(ms: Long): Fix? {
        if (crumbs.isEmpty()) return null
        val m = ms.coerceIn(0, durationMs)
        val i = indexAt(m)
        val a = crumbs[i]
        if (i >= crumbs.size - 1) {
            val p = crumbs.getOrElse(i - 1) { a }
            return Fix(a.lat, a.lon, a.altFt, a.gsKt, if (p === a) 0.0 else Geo.bearing(p.lat, p.lon, a.lat, a.lon), i)
        }
        val b = crumbs[i + 1]
        val span = (t[i + 1] - t[i]).coerceAtLeast(1)
        val f = ((m - t[i]).toDouble() / span).coerceIn(0.0, 1.0)
        val alt = if (a.altFt != null && b.altFt != null) (a.altFt + (b.altFt - a.altFt) * f).toInt() else a.altFt
        val gs = a.gsKt ?: run {
            val d = Geo.distanceNm(a.lat, a.lon, b.lat, b.lon)
            if (span > 0) d / (span / 3_600_000.0) else null
        }
        return Fix(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, alt, gs, Geo.bearing(a.lat, a.lon, b.lat, b.lon), i)
    }

    /** The line flown up to [ms], ending at the interpolated position. */
    fun upTo(ms: Long): List<Pair<Double, Double>> {
        val f = at(ms) ?: return emptyList()
        return crumbs.subList(0, f.index + 1).map { it.lat to it.lon } + (f.lat to f.lon)
    }

    companion object { const val DEFAULT_KT = 100.0 }
}
