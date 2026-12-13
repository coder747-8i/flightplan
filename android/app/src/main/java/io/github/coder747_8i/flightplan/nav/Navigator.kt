package io.github.coder747_8i.flightplan.nav

import io.github.coder747_8i.flightplan.data.Waypoint

/**
 * Flying a route: which leg is active, Direct-To, and the numbers for the data strip.
 * Pure logic, so it is unit tested; FlightModel holds one and feeds it positions.
 */
class Navigator {
    var route: List<Waypoint> = emptyList(); private set
    var name: String = ""; private set
    /** index of the waypoint we're flying to */
    var toIndex: Int = 1; private set
    /** Direct-To: the leg starts here instead of at the previous waypoint */
    var directFrom: Pair<Double, Double>? = null; private set
    /** the route index the Direct-To leg went to, so the profile path stays put while we sequence */
    private var directBase = 0
    private var lastAlong = Double.NaN
    private var lastPos: Pair<Double, Double>? = null

    val active get() = route.size >= 2 || (route.size == 1 && directFrom != null)
    val to: Waypoint? get() = route.getOrNull(toIndex)
    val from: Pair<Double, Double>?
        get() = directFrom ?: route.getOrNull(toIndex - 1)?.let { it.lat to it.lon }

    /** Start flying a route, picking the leg that best fits where we are. */
    fun activate(name: String, wps: List<Waypoint>, lat: Double?, lon: Double?) {
        this.name = name
        route = wps
        directFrom = null
        toIndex = if (wps.size >= 2) 1 else 0
        lastAlong = Double.NaN
        if (lat != null && lon != null && wps.size >= 2) toIndex = bestLeg(lat, lon)
    }

    fun clear() {
        route = emptyList(); name = ""; toIndex = 1; directFrom = null
    }

    /**
     * Direct-To a waypoint. One on the active route keeps the rest of the route after it, as
     * Garmin does; anything else replaces the route with a single direct leg.
     */
    fun directTo(wp: Waypoint, lat: Double, lon: Double) {
        val i = route.indexOfFirst { it.id == wp.id && Geo.distanceNm(it.lat, it.lon, wp.lat, wp.lon) < 1.0 }
        if (i < 0) {
            route = listOf(wp)
            name = "Direct ${wp.id}"
            toIndex = 0
        } else toIndex = i
        directFrom = lat to lon
        directBase = toIndex
        lastAlong = Double.NaN
    }

    /**
     * The path the vertical profile covers, as waypoints: the whole route, or after a Direct-To
     * the Direct-To start ("D→") and the rest of the route from there.
     */
    fun profilePath(): List<Waypoint> {
        val d = directFrom ?: return route
        return listOf(Waypoint(kind = "user", id = "D→", lat = d.first, lon = d.second)) + route.drop(directBase)
    }

    /** NM along [profilePath] to the point abeam where we are. */
    fun alongPathNm(lat: Double, lon: Double): Double? {
        val path = profilePath()
        if (path.size < 2) return null
        val end = (if (directFrom != null) 1 + (toIndex - directBase) else toIndex).coerceIn(1, path.size - 1)
        var d = 0.0
        for (i in 1 until end) d += Geo.distanceNm(path[i - 1].lat, path[i - 1].lon, path[i].lat, path[i].lon)
        val a = path[end - 1]; val b = path[end]
        val len = Geo.distanceNm(a.lat, a.lon, b.lat, b.lon)
        return d + Geo.alongTrackNm(a.lat, a.lon, b.lat, b.lon, lat, lon).coerceIn(0.0, len)
    }

    /** Make the leg ending at waypoint [i] the active one. */
    fun activateLeg(i: Int) {
        if (i in 1 until route.size) { toIndex = i; directFrom = null; lastAlong = Double.NaN }
    }

    private fun bestLeg(lat: Double, lon: Double): Int {
        var best = 1
        var bestScore = Double.MAX_VALUE
        for (i in 1 until route.size) {
            val a = route[i - 1]; val b = route[i]
            val len = Geo.distanceNm(a.lat, a.lon, b.lat, b.lon)
            val along = Geo.alongTrackNm(a.lat, a.lon, b.lat, b.lon, lat, lon)
            val xt = kotlin.math.abs(Geo.crossTrackNm(a.lat, a.lon, b.lat, b.lon, lat, lon))
            // off the ends, count the distance past the end
            val past = when { along < 0 -> -along; along > len -> along - len; else -> 0.0 }
            val score = xt + past
            if (score < bestScore - 0.01) { bestScore = score; best = i }
        }
        return best
    }

    /** Move to the next leg once we've passed abeam the waypoint we were flying to. */
    fun update(lat: Double, lon: Double) {
        // a jump (route picked before the first real fix, or the GPS source changed): pick the leg again
        val jumped = lastPos?.let { Geo.distanceNm(it.first, it.second, lat, lon) > 20.0 } ?: true
        lastPos = lat to lon
        if (jumped && directFrom == null && route.size >= 2) { toIndex = bestLeg(lat, lon); return }
        val to = to ?: return
        val f = from ?: return
        if (toIndex >= route.size - 1) return
        val len = Geo.distanceNm(f.first, f.second, to.lat, to.lon)
        val along = Geo.alongTrackNm(f.first, f.second, to.lat, to.lon, lat, lon)
        val dist = Geo.distanceNm(lat, lon, to.lat, to.lon)
        if (along >= len || dist < 0.3) {
            toIndex++
            directFrom = null
        }
        lastAlong = along
    }

    data class Numbers(
        val toId: String,
        val distNm: Double,
        val bearing: Double,
        val desiredTrack: Double,
        val xtkNm: Double,
        val eteMin: Double?,
        val destId: String,
        val destDistNm: Double,
        val destEteMin: Double?,
    )

    fun numbers(lat: Double, lon: Double, gsKt: Double): Numbers? {
        val to = to ?: return null
        val f = from ?: (lat to lon)
        val dist = Geo.distanceNm(lat, lon, to.lat, to.lon)
        var rest = dist
        for (i in toIndex + 1 until route.size) rest += Geo.distanceNm(route[i - 1].lat, route[i - 1].lon, route[i].lat, route[i].lon)
        val moving = gsKt >= 20
        return Numbers(
            toId = to.id,
            distNm = dist,
            bearing = Geo.bearing(lat, lon, to.lat, to.lon),
            desiredTrack = Geo.bearing(f.first, f.second, to.lat, to.lon),
            xtkNm = Geo.crossTrackNm(f.first, f.second, to.lat, to.lon, lat, lon),
            eteMin = if (moving) dist / gsKt * 60 else null,
            destId = route.last().id,
            destDistNm = rest,
            destEteMin = if (moving) rest / gsKt * 60 else null,
        )
    }
}
