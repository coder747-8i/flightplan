package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.data.Area
import io.github.coder747_8i.flightplan.data.Crumb
import io.github.coder747_8i.flightplan.data.Gpx
import io.github.coder747_8i.flightplan.data.Tiles
import io.github.coder747_8i.flightplan.data.TrackPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracksTest {
    private val pts = listOf(
        Crumb(33.6229, -111.9105, 1500, 1_765_000_000_000, 0.0),
        Crumb(33.70, -111.90, 2500, 1_765_000_060_000, 90.0),
        Crumb(33.80, -111.85, 3500, 1_765_000_120_000, 95.0),
    )

    @Test fun gpxRoundTrip() {
        val (name, back) = Gpx.parse(Gpx.write("Test & <flight>", pts))
        assertEquals("Test & <flight>", name)
        assertEquals(3, back.size)
        assertEquals(33.70, back[1].lat, 1e-6)
        assertEquals(2500.0, back[1].altFt!!.toDouble(), 1.0)
        assertEquals(1_765_000_060_000, back[1].timeMs)
        assertEquals(90.0, back[1].gsKt!!, 0.1)
    }

    @Test fun readsKmlFromOtherApps() {
        val kml = """<kml><Document><name>FltPlan Go</name><Placemark><LineString><coordinates>
            -111.91,33.62,500 -111.90,33.70,700 -111.85,33.80,900</coordinates></LineString></Placemark></Document></kml>"""
        val (name, p) = Gpx.parseAny(kml)
        assertEquals("FltPlan Go", name)
        assertEquals(3, p.size)
        assertEquals(33.70, p[1].lat, 1e-9)
        assertEquals(-111.90, p[1].lon, 1e-9)
    }

    @Test fun readsKmlTrackWithTimes() {
        val kml = """<kml xmlns:gx="x"><gx:Track><when>2026-12-01T10:00:00Z</when><when>2026-12-01T10:01:00Z</when>
            <gx:coord>-111.9 33.6 300</gx:coord><gx:coord>-111.8 33.7 600</gx:coord></gx:Track></kml>"""
        val p = Gpx.parseAny(kml).second
        assertEquals(2, p.size)
        assertEquals(60_000L, p[1].timeMs - p[0].timeMs)
    }

    @Test fun readsJsonLog() {
        val (name, p) = Gpx.parseAny("""{"ID":0,"Name":"-12-16-2026","Locations":[{"ID":0,"Heading":267.1,"Timestamp":1797435050000,"Speed":10.0,"Altitude":100.0,"Latitude":32.59862909,"Longitude":-114.66730766},{"ID":0,"Heading":0,"Timestamp":1797435051000,"Speed":0,"Altitude":77.2,"Latitude":32.59858118,"Longitude":-114.66725008}]}""")
        assertEquals("12-16-2026", name)
        assertEquals(2, p.size)
        assertEquals(-114.66725008, p[1].lon, 1e-9)
        assertEquals(328, p[0].altFt)
        assertEquals(1797435050000L, p[0].timeMs)
        assertEquals(19.44, p[0].gsKt!!, 0.01)
    }

    @Test fun readsPlainText() {
        val p = Gpx.parseAny("My flight 12-16-2026\n# a comment\n32.5986, -114.6673\n32.6000 -114.6700 1200\nN32.6100 W114.6800\n-114.7, 32.62\n2026-12-16T15:31:00Z 32.63;-114.71\n").second
        assertEquals(5, p.size)
        assertEquals(-114.6673, p[0].lon, 1e-9)
        assertEquals(1200, p[1].altFt)
        assertEquals(-114.68, p[2].lon, 1e-9)
        assertEquals(32.62, p[3].lat, 1e-9)
        assertEquals(1797435060000L, p[4].timeMs)
    }

    @Test fun readsCsv() {
        val p = Gpx.parseAny("time,latitude,longitude,altitude\n,33.1,-111.2,1000\n,33.2,-111.3,1100\n").second
        assertEquals(2, p.size)
        assertEquals(-111.3, p[1].lon, 1e-9)
    }

    @Test fun playbackInterpolates() {
        val pl = TrackPlayer(pts)
        assertEquals(120_000L, pl.durationMs)
        val mid = pl.at(30_000)!!
        assertEquals(33.6615, mid.lat, 1e-3)
        assertEquals(0, mid.index)
        assertNotNull(pl.at(10_000_000))
        assertEquals(2, pl.at(10_000_000)!!.index)
        assertEquals(pts.last().lat, pl.at(10_000_000)!!.lat, 1e-9)
    }

    @Test fun playbackWithoutTimesUsesSpeed() {
        val pl = TrackPlayer(listOf(Crumb(33.0, -111.0, null, 0, null), Crumb(33.0 + 100.0 / 60, -111.0, null, 0, null)))
        // 100 NM at 100 kt: an hour
        assertEquals(3_600_000.0, pl.durationMs.toDouble(), 20_000.0)
    }

    @Test fun tileCounts() {
        val a = Tiles.around(33.6, -111.9, 25.0)
        assertEquals(1, Tiles.count(Area(33.6, -111.9, 33.6001, -111.9001), 8))
        assertTrue(Tiles.count(a, 12) > Tiles.count(a, 10) * 5)
        assertTrue(Tiles.count(a, 8, 12) > Tiles.count(a, 12))
    }
}
