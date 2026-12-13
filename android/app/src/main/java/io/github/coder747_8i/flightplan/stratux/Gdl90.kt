package io.github.coder747_8i.flightplan.stratux

/**
 * GDL 90 (Garmin's data interface, what Stratux sends over Wi-Fi on UDP 4000): frame
 * splitting, byte unstuffing, the CRC, and the messages the app uses.
 * Reference: GDL 90 Data Interface Specification 560-1058-00 Rev A.
 */
object Gdl90 {
    private const val FLAG = 0x7E
    private const val ESC = 0x7D

    private val CRC_TABLE = IntArray(256).also { t ->
        for (i in 0 until 256) {
            var crc = i shl 8
            repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
            t[i] = crc and 0xFFFF
        }
    }

    fun crc(data: ByteArray, len: Int = data.size): Int {
        var crc = 0
        for (i in 0 until len) {
            crc = CRC_TABLE[crc ushr 8] xor ((crc shl 8) and 0xFFFF) xor (data[i].toInt() and 0xFF)
        }
        return crc and 0xFFFF
    }

    /** The messages in one datagram: unstuffed, CRC checked, CRC removed. Bad frames are dropped. */
    fun frames(packet: ByteArray, len: Int = packet.size): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var i = 0
        while (i < len) {
            if (packet[i].toInt() and 0xFF != FLAG) { i++; continue }
            var j = i + 1
            val buf = java.io.ByteArrayOutputStream()
            var esc = false
            while (j < len && packet[j].toInt() and 0xFF != FLAG) {
                val b = packet[j].toInt() and 0xFF
                if (esc) { buf.write(b xor 0x20); esc = false } else if (b == ESC) esc = true else buf.write(b)
                j++
            }
            if (j >= len) break
            val m = buf.toByteArray()
            if (m.size >= 3) {
                val body = m.size - 2
                val want = (m[body].toInt() and 0xFF) or ((m[body + 1].toInt() and 0xFF) shl 8)
                if (crc(m, body) == want) out.add(m.copyOf(body))
            }
            i = j // the closing flag may open the next frame
        }
        return out
    }

    /** Wrap a message: CRC, byte stuffing and flags (used by the tests and the simulator). */
    fun frame(msg: ByteArray): ByteArray {
        val c = crc(msg)
        val raw = msg + byteArrayOf((c and 0xFF).toByte(), (c ushr 8).toByte())
        val out = java.io.ByteArrayOutputStream()
        out.write(FLAG)
        for (b in raw) {
            val v = b.toInt() and 0xFF
            if (v == FLAG || v == ESC) { out.write(ESC); out.write(v xor 0x20) } else out.write(v)
        }
        out.write(FLAG)
        return out.toByteArray()
    }

    sealed interface Message
    data class Heartbeat(val gpsValid: Boolean, val uatInitialized: Boolean) : Message
    data class GeoAltitude(val feetHae: Int) : Message
    /** Ownship (0x0A) and traffic (0x14) reports share one layout. */
    data class Report(
        val ownship: Boolean,
        val address: Int,
        val addressType: Int,
        val alert: Boolean,
        val lat: Double,
        val lon: Double,
        /** pressure altitude for traffic; Stratux without a baro sensor puts GPS MSL in the ownship report */
        val altitudeFt: Int?,
        val airborne: Boolean,
        val trackValid: Boolean,
        val track: Double,
        val speedKt: Int?,
        val verticalFpm: Int?,
        val nic: Int,
        val nacp: Int,
        val emitter: Int,
        val callsign: String,
    ) : Message

    fun decode(m: ByteArray): Message? {
        if (m.isEmpty()) return null
        return when (m[0].toInt() and 0xFF) {
            0x00 -> if (m.size >= 3) Heartbeat(gpsValid = m[1].toInt() and 0x80 != 0, uatInitialized = m[1].toInt() and 0x01 != 0) else null
            0x0B -> if (m.size >= 3) GeoAltitude(((m[1].toInt() shl 8) or (m[2].toInt() and 0xFF)).toShort() * 5) else null
            0x0A, 0x14 -> if (m.size >= 28) report(m) else null
            else -> null
        }
    }

    private fun u(m: ByteArray, i: Int) = m[i].toInt() and 0xFF

    private fun s24(m: ByteArray, i: Int): Int {
        val v = (u(m, i) shl 16) or (u(m, i + 1) shl 8) or u(m, i + 2)
        return if (v and 0x800000 != 0) v or -0x1000000 else v
    }

    private fun report(m: ByteArray): Report {
        val alt12 = (u(m, 11) shl 4) or (u(m, 12) ushr 4)
        val misc = u(m, 12) and 0x0F
        val h = (u(m, 14) shl 4) or (u(m, 15) ushr 4)
        var v = ((u(m, 15) and 0x0F) shl 8) or u(m, 16)
        val vUnknown = v == 0x800
        if (v and 0x800 != 0) v -= 0x1000
        val cs = String(m, 19, 8, Charsets.US_ASCII).trim { it <= ' ' }
        return Report(
            ownship = u(m, 0) == 0x0A,
            address = (u(m, 2) shl 16) or (u(m, 3) shl 8) or u(m, 4),
            addressType = u(m, 1) and 0x0F,
            alert = (u(m, 1) ushr 4) == 1,
            lat = s24(m, 5) * 180.0 / 8388608.0,
            lon = s24(m, 8) * 180.0 / 8388608.0,
            altitudeFt = if (alt12 == 0xFFF) null else alt12 * 25 - 1000,
            airborne = misc and 0x08 != 0,
            trackValid = misc and 0x03 != 0,
            track = u(m, 17) * 360.0 / 256.0,
            speedKt = if (h == 0xFFF) null else h,
            verticalFpm = if (vUnknown) null else v * 64,
            nic = u(m, 13) ushr 4,
            nacp = u(m, 13) and 0x0F,
            emitter = u(m, 18),
            callsign = cs,
        )
    }
}
