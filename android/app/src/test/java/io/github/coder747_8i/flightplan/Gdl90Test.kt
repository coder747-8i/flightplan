package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.stratux.Gdl90
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Gdl90Test {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun heartbeatExampleFromTheSpec() {
        // GDL 90 ICD 2.2.3: the heartbeat example and its CRC 0x8BB3 (sent low byte first)
        val wire = bytes(0x7E, 0x00, 0x81, 0x41, 0xDB, 0xD0, 0x08, 0x02, 0xB3, 0x8B, 0x7E)
        val f = Gdl90.frames(wire)
        assertEquals(1, f.size)
        val hb = Gdl90.decode(f[0]) as Gdl90.Heartbeat
        assertTrue(hb.gpsValid)
    }

    @Test fun badCrcIsDropped() {
        val wire = bytes(0x7E, 0x00, 0x81, 0x41, 0xDB, 0xD0, 0x08, 0x02, 0xB3, 0x8C, 0x7E)
        assertTrue(Gdl90.frames(wire).isEmpty())
    }

    @Test fun trafficReportExampleFromTheSpec() {
        // ICD 3.5.4 example: 44.90708 N, 122.99488 W, 5,000 ft, 123 kt, +64 fpm, track 45, "N825V"
        val msg = bytes(
            0x14, 0x00, 0xAB, 0x45, 0x49, 0x1F, 0xEF, 0x15, 0xA8, 0x89, 0x78, 0x0F, 0x09, 0xA9, 0x07, 0xB0,
            0x01, 0x20, 0x01, 0x4E, 0x38, 0x32, 0x35, 0x56, 0x20, 0x20, 0x20, 0x00,
        )
        val r = Gdl90.decode(Gdl90.frames(Gdl90.frame(msg))[0]) as Gdl90.Report
        assertEquals(0xAB4549, r.address)
        assertEquals(44.90708, r.lat, 1e-4)
        assertEquals(-122.99488, r.lon, 1e-4)
        assertEquals(5000, r.altitudeFt)
        assertEquals(123, r.speedKt)
        assertEquals(64, r.verticalFpm)
        assertEquals(45.0, r.track, 1.5)
        assertEquals("N825V", r.callsign)
        assertTrue(r.airborne)
    }

    @Test fun stuffedBytesRoundTrip() {
        val msg = bytes(0x0B, 0x7E, 0x7D)
        val f = Gdl90.frames(Gdl90.frame(msg))
        assertEquals(1, f.size)
        assertEquals(msg.toList(), f[0].toList())
    }

    @Test fun twoFramesInOnePacket() {
        val a = Gdl90.frame(bytes(0x0B, 0x00, 0x64, 0x00, 0x0A))
        val b = Gdl90.frame(bytes(0x00, 0x81, 0x00))
        val f = Gdl90.frames(a + b)
        assertEquals(2, f.size)
        assertEquals(500, (Gdl90.decode(f[0]) as Gdl90.GeoAltitude).feetHae)
    }

    @Test fun shortMessagesDecodeToNull() {
        assertNull(Gdl90.decode(bytes(0x14, 0x00)))
    }
}
