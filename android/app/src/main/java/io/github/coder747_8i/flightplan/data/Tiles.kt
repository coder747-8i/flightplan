package io.github.coder747_8i.flightplan.data

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tan

/** An area of the map to keep on the phone: a box and the zoom levels wanted. */
data class Area(val south: Double, val west: Double, val north: Double, val east: Double) {
    val centerLat get() = (south + north) / 2
    val centerLon get() = (west + east) / 2
}

/** Slippy-map tile arithmetic, to say how big a download will be before it starts. */
object Tiles {
    private fun x(lon: Double, z: Int) = ((lon + 180.0) / 360.0 * 2.0.pow(z)).coerceIn(0.0, 2.0.pow(z) - 1e-9)
    private fun y(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
        return ((1.0 - asinh(tan(r)) / PI) / 2.0 * 2.0.pow(z)).coerceIn(0.0, 2.0.pow(z) - 1e-9)
    }

    /** Tiles that cover the area at one zoom level. */
    fun count(a: Area, z: Int): Long {
        val nx = floor(x(a.east, z)).toLong() - floor(x(a.west, z)).toLong() + 1
        val ny = floor(y(a.south, z)).toLong() - floor(y(a.north, z)).toLong() + 1
        return nx * ny
    }

    fun count(a: Area, minZ: Int, maxZ: Int): Long = (minZ..maxZ).sumOf { count(a, it) }

    /** A box [nm] nautical miles each way around a point. */
    fun around(lat: Double, lon: Double, nm: Double): Area {
        val dLat = nm / 60.0
        val dLon = nm / (60.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.2))
        return Area(lat - dLat, lon - dLon, lat + dLat, lon + dLon)
    }

    /** The box around some points, grown by [marginNm]. */
    fun around(points: List<Pair<Double, Double>>, marginNm: Double): Area? {
        if (points.isEmpty()) return null
        val a = Area(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
        val m = around(a.centerLat, a.centerLon, marginNm)
        return Area(a.south - (m.north - m.centerLat), a.west - (m.east - m.centerLon), a.north + (m.north - m.centerLat), a.east + (m.east - m.centerLon))
    }

    /** What a tile weighs on average, bytes: satellite JPEGs, and the base map's vector tile plus its terrain tile. */
    const val SAT_BYTES = 70_000L
    const val BASE_BYTES = 105_000L

    fun estimateBytes(kind: String, tiles: Long): Long = tiles * if (kind == "sat") SAT_BYTES else BASE_BYTES
}

fun fmtBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    b >= 1_000 -> "%.0f KB".format(b / 1e3)
    else -> "$b B"
}
