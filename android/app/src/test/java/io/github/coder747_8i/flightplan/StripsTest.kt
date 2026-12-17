package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.data.UserPoint
import io.github.coder747_8i.flightplan.data.UserRunway
import io.github.coder747_8i.flightplan.nav.Geo
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StripsTest {
    // a spot in the Arizona desert; 1 degree of latitude is 60 nm
    private val lat = 32.6
    private val lon = -114.67

    @Test fun strokeBecomesARunway() {
        // drawn north, about 2,000 ft
        val (bLat, bLon) = Geo.destination(lat, lon, 0.0, 2000 / 6076.12)
        val r = UserRunway.fromStroke(lat, lon, bLat, bLon)!!
        assertEquals(0, r.headingDeg)
        assertEquals(2000.0, r.lengthFt.toDouble(), 5.0)
        assertEquals(50, r.widthFt)
        // the center is halfway along the stroke
        assertEquals((lat + bLat) / 2, r.lat, 1e-5)
    }

    @Test fun strokeDirectionIsTheHeading() {
        val (bLat, bLon) = Geo.destination(lat, lon, 270.0, 3000 / 6076.12)
        assertEquals(270, UserRunway.fromStroke(lat, lon, bLat, bLon)!!.headingDeg)
    }

    @Test fun aTapOrWobbleIsNotARunway() {
        assertNull(UserRunway.fromStroke(lat, lon, lat, lon))
        val (bLat, bLon) = Geo.destination(lat, lon, 90.0, 80 / 6076.12)
        assertNull(UserRunway.fromStroke(lat, lon, bLat, bLon))
    }

    @Test fun designators() {
        assertEquals("09/27", UserRunway(0.0, 0.0, 90, 1000).designator)
        assertEquals("09/27", UserRunway(0.0, 0.0, 270, 1000).designator)
        assertEquals("18/36", UserRunway(0.0, 0.0, 180, 1000).designator)
        assertEquals("18/36", UserRunway(0.0, 0.0, 0, 1000).designator)
        assertEquals("18/36", UserRunway(0.0, 0.0, 360, 1000).designator)
        assertEquals("04/22", UserRunway(0.0, 0.0, 43, 1000).designator)
    }

    @Test fun olderSingleRunwayStripsStillWork() {
        val old = UserPoint("u-1", "Ranch", "strip", lat, lon, headingDeg = 90, lengthFt = 2400, widthFt = 40)
        val rs = old.allRunways
        assertEquals(1, rs.size)
        assertEquals(90, rs[0].headingDeg)
        assertEquals(2400, rs[0].lengthFt)
        assertEquals(lat, rs[0].lat, 0.0)
        // a waypoint, or a strip without a length, has none
        assertEquals(0, UserPoint("u-2", "Pin", "waypoint", lat, lon).allRunways.size)
        assertEquals(0, UserPoint("u-3", "Blank", "strip", lat, lon, headingDeg = 90).allRunways.size)
    }

    @Test fun severalRunwaysSurviveSaveAndLoad() {
        val p = UserPoint("u-4", "Crossfield", "strip", lat, lon, runways = listOf(
            UserRunway(lat, lon, 90, 3000, 60), UserRunway(lat, lon, 180, 2500, null), UserRunway(lat + 0.01, lon, 45, 1800, 40),
        ))
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val ser = ListSerializer(UserPoint.serializer())
        val back = json.decodeFromString(ser, json.encodeToString(ser, listOf(p))).single()
        assertEquals(3, back.allRunways.size)
        assertEquals(listOf("09/27", "18/36", "04/22"), back.allRunways.map { it.designator })
        assertNotNull(back.allRunways[2].widthFt)
        // a file saved before runways existed still loads
        val oldFile = """[{"id":"u-9","name":"Old","kind":"strip","lat":32.6,"lon":-114.67,"headingDeg":360,"lengthFt":2000}]"""
        assertEquals(1, json.decodeFromString(ser, oldFile).single().allRunways.size)
    }
}
