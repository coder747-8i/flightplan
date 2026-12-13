package io.github.coder747_8i.flightplan.nav

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Great-circle math in nautical miles and true degrees. */
object Geo {
    const val EARTH_NM = 3440.065

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    fun distanceNm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = rad(lat2 - lat1)
        val dLon = rad(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_NM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Initial true course from point 1 to point 2, 0..360. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val y = sin(rad(lon2 - lon1)) * cos(rad(lat2))
        val x = cos(rad(lat1)) * sin(rad(lat2)) - sin(rad(lat1)) * cos(rad(lat2)) * cos(rad(lon2 - lon1))
        return norm(deg(atan2(y, x)))
    }

    /** The point [distNm] from a start along a true course. */
    fun destination(lat: Double, lon: Double, course: Double, distNm: Double): Pair<Double, Double> {
        val d = distNm / EARTH_NM
        val c = rad(course)
        val la1 = rad(lat)
        val la2 = asin(sin(la1) * cos(d) + cos(la1) * sin(d) * cos(c))
        val lo2 = rad(lon) + atan2(sin(c) * sin(d) * cos(la1), cos(d) - sin(la1) * sin(la2))
        return deg(la2) to ((deg(lo2) + 540) % 360 - 180)
    }

    /**
     * Cross-track distance from the leg (a -> b) to p, NM: positive right of course.
     */
    fun crossTrackNm(aLat: Double, aLon: Double, bLat: Double, bLon: Double, pLat: Double, pLon: Double): Double {
        val d13 = distanceNm(aLat, aLon, pLat, pLon) / EARTH_NM
        val t13 = rad(bearing(aLat, aLon, pLat, pLon))
        val t12 = rad(bearing(aLat, aLon, bLat, bLon))
        return asin((sin(d13) * sin(t13 - t12)).coerceIn(-1.0, 1.0)) * EARTH_NM
    }

    /** Distance along the leg (a -> b) to the point abeam p, NM (negative before a). */
    fun alongTrackNm(aLat: Double, aLon: Double, bLat: Double, bLon: Double, pLat: Double, pLon: Double): Double {
        val d13 = distanceNm(aLat, aLon, pLat, pLon) / EARTH_NM
        val xt = crossTrackNm(aLat, aLon, bLat, bLon, pLat, pLon) / EARTH_NM
        val at = kotlin.math.acos((cos(d13) / cos(xt)).coerceIn(-1.0, 1.0)) * EARTH_NM
        val t13 = rad(bearing(aLat, aLon, pLat, pLon))
        val t12 = rad(bearing(aLat, aLon, bLat, bLon))
        return if (cos(t13 - t12) < 0) -at else at
    }

    fun norm(d: Double): Double = ((d % 360) + 360) % 360

    /** Signed smallest difference b - a in degrees, -180..180. */
    fun angleDiff(a: Double, b: Double): Double {
        var d = norm(b) - norm(a)
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d
    }

    /** Clock position (1..12) of a bearing relative to the nose. */
    fun clock(track: Double, bearingTo: Double): Int {
        val rel = norm(bearingTo - track)
        val c = ((rel + 15) / 30).toInt() % 12
        return if (c == 0) 12 else c
    }

    fun isClose(a: Double, b: Double, eps: Double = 1e-6) = abs(a - b) < eps
}
