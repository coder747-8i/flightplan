package io.github.coder747_8i.flightplan.traffic

import io.github.coder747_8i.flightplan.nav.Geo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where we are and where we're going. Altitude is MSL feet (GPS). */
data class Ownship(
    val lat: Double,
    val lon: Double,
    val altFt: Int?,
    val gsKt: Double,
    val track: Double,
    val source: String,
    val timeMs: Long,
)

/** A traffic target as received (GDL90 0x14). Altitude is pressure altitude. */
data class Target(
    val address: Int,
    val callsign: String,
    val lat: Double,
    val lon: Double,
    val altFt: Int?,
    val track: Double,
    val trackValid: Boolean,
    val speedKt: Int?,
    val vsFpm: Int?,
    val airborne: Boolean,
    val emitter: Int,
    val seenMs: Long,
)

enum class Threat { OTHER, PROXIMATE, ALERT }

/** A target placed relative to ownship. */
data class Placed(
    val t: Target,
    val distNm: Double,
    val bearing: Double,
    val relAltFt: Int?,
    val clock: Int,
    val threat: Threat,
    /** seconds to the closest point of approach, when closing within a minute */
    val cpaSec: Double?,
)

/**
 * Threat levels follow Garmin's ADS-B traffic display: a traffic advisory within 0.5 NM and
 * ±500 ft, or predicted to get there within 30 s; proximate within 6 NM and ±1,200 ft.
 */
object TrafficLogic {
    const val TA_NM = 0.5
    const val TA_FT = 500
    const val TA_LOOKAHEAD_S = 30.0
    const val PROX_NM = 6.0
    const val PROX_FT = 1200

    fun place(own: Ownship, t: Target): Placed {
        val dist = Geo.distanceNm(own.lat, own.lon, t.lat, t.lon)
        val brg = Geo.bearing(own.lat, own.lon, t.lat, t.lon)
        val rel = if (own.altFt != null && t.altFt != null) t.altFt - own.altFt else null
        // flat-earth relative motion, NM and NM/s, x east, y north
        val px = dist * sin(Math.toRadians(brg))
        val py = dist * cos(Math.toRadians(brg))
        val ov = own.gsKt / 3600.0
        val tv = (t.speedKt ?: 0) / 3600.0
        val vx = (if (t.trackValid) tv * sin(Math.toRadians(t.track)) else 0.0) - ov * sin(Math.toRadians(own.track))
        val vy = (if (t.trackValid) tv * cos(Math.toRadians(t.track)) else 0.0) - ov * cos(Math.toRadians(own.track))
        val v2 = vx * vx + vy * vy
        val tcpa = if (v2 > 1e-9) (-(px * vx + py * vy) / v2) else -1.0
        val closing = tcpa in 0.0..60.0
        val cpaDist = if (closing) hypot(px + vx * tcpa, py + vy * tcpa) else dist
        val relAtCpa = if (closing && rel != null) rel + ((t.vsFpm ?: 0) / 60.0 * tcpa).roundToInt() else rel

        val nowTa = rel != null && dist <= TA_NM && abs(rel) <= TA_FT
        val soonTa = closing && tcpa <= TA_LOOKAHEAD_S && cpaDist <= TA_NM && relAtCpa != null && abs(relAtCpa) <= TA_FT
        val threat = when {
            !t.airborne -> Threat.OTHER
            nowTa || soonTa -> Threat.ALERT
            rel != null && dist <= PROX_NM && abs(rel) <= PROX_FT -> Threat.PROXIMATE
            else -> Threat.OTHER
        }
        return Placed(t, dist, brg, rel, Geo.clock(own.track, brg), threat, if (closing) tcpa else null)
    }

    /** "Traffic. Two o'clock. High. One mile." in Garmin's order. */
    fun callout(p: Placed): String {
        val clock = listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")[p.clock]
        val level = when {
            p.relAltFt == null -> ""
            p.relAltFt > 300 -> " High."
            p.relAltFt < -300 -> " Low."
            else -> " Same altitude."
        }
        val d = p.distNm.roundToInt().coerceAtLeast(1)
        val miles = if (p.distNm < 0.75) "Less than one mile" else if (d == 1) "One mile" else "$d miles"
        return "Traffic. $clock o'clock.$level $miles."
    }

    /** "+05" style tag: hundreds of feet above (+) or below (-). */
    fun relTag(rel: Int): String {
        // round the size, not the signed value: -1,150 ft is "-12", like +1,150 is "+12"
        val h = (abs(rel) / 100.0).roundToInt()
        return (if (rel >= 0) "+" else "-") + h.toString().padStart(2, '0')
    }
}
