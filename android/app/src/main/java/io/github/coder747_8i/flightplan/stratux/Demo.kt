package io.github.coder747_8i.flightplan.stratux

import io.github.coder747_8i.flightplan.data.Waypoint
import io.github.coder747_8i.flightplan.nav.Geo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Demo mode: a pretend Stratux. It flies the active route (or circles near the last position)
 * at 110 kt and 5,500 ft with a few aircraft around, one of them on a collision course, and
 * feeds the app the same GDL 90 bytes a Stratux sends. The app shows DEMO while it runs.
 */
class Demo(private val scope: CoroutineScope, private val link: StratuxLink) {
    private var job: Job? = null
    val running get() = job?.isActive == true

    fun start(route: List<Waypoint>, startLat: Double, startLon: Double) {
        stop()
        job = scope.launch {
            val path = if (route.size >= 2) route.map { it.lat to it.lon } else listOf(startLat to startLon, Geo.destination(startLat, startLon, 45.0, 30.0))
            var lat = path[0].first; var lon = path[0].second
            var leg = 1
            val gs = 110.0
            val alt = 5500
            var t = 0
            // traffic: id, lat, lon, alt, track, kt, vs
            data class T(val id: Int, var lat: Double, var lon: Double, var alt: Int, val trk: Double, val kt: Int, val vs: Int, val cs: String)
            val first = Geo.bearing(path[0].first, path[0].second, path[1].first, path[1].second)
            val (hlat, hlon) = Geo.destination(lat, lon, first, 5.0) // meets us head-on
            val (clat, clon) = Geo.destination(lat, lon, first + 60, 4.0)
            val (flat, flon) = Geo.destination(lat, lon, first - 90, 8.0)
            val tfc = listOf(
                T(0xA1B2C3, hlat, hlon, alt + 200, Geo.norm(first + 180), 120, 0, "N123AB"),
                T(0xA2B3C4, clat, clon, alt - 900, Geo.norm(first - 30), 95, 300, "N45CD"),
                T(0xA3B4C5, flat, flon, alt + 3500, Geo.norm(first + 10), 160, -500, "SWA1234"),
            )
            while (isActive) {
                val to = path[leg]
                val trk = Geo.bearing(lat, lon, to.first, to.second)
                val step = gs / 3600.0
                if (Geo.distanceNm(lat, lon, to.first, to.second) < step * 2) {
                    leg = if (leg + 1 < path.size) leg + 1 else 1.also { lat = path[0].first; lon = path[0].second }
                } else Geo.destination(lat, lon, trk, step).let { lat = it.first; lon = it.second }
                for (x in tfc) {
                    Geo.destination(x.lat, x.lon, x.trk, x.kt / 3600.0).let { x.lat = it.first; x.lon = it.second }
                    x.alt += x.vs / 60
                }
                val out = java.io.ByteArrayOutputStream()
                out.write(Gdl90.frame(heartbeat()))
                out.write(Gdl90.frame(report(true, 0xABCDEF, lat, lon, alt, gs.roundToInt(), 0, trk, "N1826N")))
                out.write(Gdl90.frame(byteArrayOf(0x0B, ((alt / 5) shr 8).toByte(), (alt / 5).toByte(), 0, 0x0A)))
                for (x in tfc) out.write(Gdl90.frame(report(false, x.id, x.lat, x.lon, x.alt, x.kt, x.vs, x.trk, x.cs)))
                val b = out.toByteArray()
                link.handle(b, b.size)
                t++
                delay(1000)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    private fun heartbeat() = byteArrayOf(0x00, 0x81.toByte(), 0x00, 0, 0, 0, 0)

    companion object {
        fun report(own: Boolean, addr: Int, lat: Double, lon: Double, alt: Int, kt: Int, vs: Int, trk: Double, cs: String): ByteArray {
            val m = ByteArray(28)
            m[0] = if (own) 0x0A else 0x14
            m[1] = 0
            m[2] = (addr shr 16).toByte(); m[3] = (addr shr 8).toByte(); m[4] = addr.toByte()
            val la = (lat / 180.0 * 8388608.0).roundToInt(); val lo = (lon / 180.0 * 8388608.0).roundToInt()
            m[5] = (la shr 16).toByte(); m[6] = (la shr 8).toByte(); m[7] = la.toByte()
            m[8] = (lo shr 16).toByte(); m[9] = (lo shr 8).toByte(); m[10] = lo.toByte()
            val a = ((alt + 1000) / 25).coerceIn(0, 0xFFE)
            m[11] = (a shr 4).toByte()
            m[12] = (((a and 0xF) shl 4) or 0x09).toByte() // airborne, true track
            m[13] = 0x88.toByte()
            val v = (vs / 64) and 0xFFF
            m[14] = (kt shr 4).toByte()
            m[15] = (((kt and 0xF) shl 4) or (v shr 8)).toByte()
            m[16] = v.toByte()
            m[17] = (trk / 360.0 * 256.0).roundToInt().toByte()
            m[18] = 1
            cs.padEnd(8).take(8).forEachIndexed { i, c -> m[19 + i] = c.code.toByte() }
            return m
        }
    }
}
