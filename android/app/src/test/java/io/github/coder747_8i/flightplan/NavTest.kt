package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.nav.Fpl
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.traffic.Ownship
import io.github.coder747_8i.flightplan.traffic.Target
import io.github.coder747_8i.flightplan.traffic.Threat
import io.github.coder747_8i.flightplan.traffic.TrafficLogic
import org.junit.Assert.assertEquals
import org.junit.Test

class NavTest {
    @Test fun distanceAndBearing() {
        // KSDL to KPRC is about 73 NM on a course of about 335 true
        val d = Geo.distanceNm(33.6229, -111.9105, 34.6545, -112.4196)
        assertEquals(66.6, d, 1.0)
        assertEquals(337.0, Geo.bearing(33.6229, -111.9105, 34.6545, -112.4196), 2.0)
    }

    @Test fun crossTrackSign() {
        // a leg due north; a point east of it is right of course
        assertEquals(true, Geo.crossTrackNm(33.0, -112.0, 34.0, -112.0, 33.5, -111.9) > 0)
        assertEquals(30.0, Geo.alongTrackNm(33.0, -112.0, 34.0, -112.0, 33.5, -111.99), 0.5)
    }

    @Test fun clockPositions() {
        assertEquals(12, Geo.clock(0.0, 5.0))
        assertEquals(3, Geo.clock(0.0, 90.0))
        assertEquals(2, Geo.clock(350.0, 50.0))
        assertEquals(9, Geo.clock(90.0, 0.0))
    }

    @Test fun parsesGarminFpl() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <flight-plan xmlns="http://www8.garmin.com/xmlschemas/FlightPlan/v1">
              <waypoint-table>
                <waypoint><identifier>KSDL</identifier><type>AIRPORT</type><lat>33.6229</lat><lon>-111.9105</lon></waypoint>
                <waypoint><identifier>DRK</identifier><type>VOR</type><lat>34.7025</lat><lon>-112.4803</lon></waypoint>
                <waypoint><identifier>KPRC</identifier><type>AIRPORT</type><lat>34.6545</lat><lon>-112.4196</lon></waypoint>
              </waypoint-table>
              <route><route-name>SDL PRC</route-name>
                <route-point><waypoint-identifier>KSDL</waypoint-identifier></route-point>
                <route-point><waypoint-identifier>DRK</waypoint-identifier></route-point>
                <route-point><waypoint-identifier>KPRC</waypoint-identifier></route-point>
              </route>
            </flight-plan>"""
        val p = Fpl.parse(xml.byteInputStream())
        assertEquals("SDL PRC", p.name)
        assertEquals(listOf("KSDL", "DRK", "KPRC"), p.waypoints.map { it.id })
        assertEquals("navaid", p.waypoints[1].kind)
    }

    private fun own() = Ownship(34.0, -112.0, 5500, 100.0, 0.0, "test", 0)
    private fun target(lat: Double, lon: Double, alt: Int, track: Double = 180.0, kt: Int = 100) =
        Target(1, "N1", lat, lon, alt, track, true, kt, 0, true, 1, 0)

    @Test fun headOnTrafficIsAnAlertBeforeItIsClose() {
        // 1 NM ahead, same altitude, closing at 200 kt: within 0.5 NM in about 9 s
        val p = TrafficLogic.place(own(), target(34.0 + 1.0 / 60, -112.0, 5600))
        assertEquals(Threat.ALERT, p.threat)
        assertEquals(12, p.clock)
    }

    @Test fun distantTrafficIsProximateOrOther() {
        assertEquals(Threat.PROXIMATE, TrafficLogic.place(own(), target(34.0, -112.0 + 4.0 / 50, 6000, track = 0.0)).threat)
        assertEquals(Threat.OTHER, TrafficLogic.place(own(), target(34.0, -112.0 + 4.0 / 50, 9000, track = 0.0)).threat)
    }

    @Test fun calloutWording() {
        val p = TrafficLogic.place(own(), target(34.0 + 2.0 / 60, -112.0 + 1.2 / 50, 6200))
        assertEquals("Traffic. one o'clock. High. 2 miles.", TrafficLogic.callout(p))
        assertEquals("+07", TrafficLogic.relTag(700))
        assertEquals("-12", TrafficLogic.relTag(-1150))
    }
}

class NavigatorTest {
    private val wps = listOf(
        io.github.coder747_8i.flightplan.data.Waypoint(id = "A", lat = 33.0, lon = -112.0),
        io.github.coder747_8i.flightplan.data.Waypoint(id = "B", lat = 34.0, lon = -112.0),
        io.github.coder747_8i.flightplan.data.Waypoint(id = "C", lat = 34.0, lon = -111.0),
    )

    @Test fun picksTheLegWeAreOn() {
        val n = io.github.coder747_8i.flightplan.nav.Navigator()
        n.activate("t", wps, 34.0, -111.5)
        assertEquals("C", n.to?.id)
    }

    @Test fun sequencesPastAWaypoint() {
        val n = io.github.coder747_8i.flightplan.nav.Navigator()
        n.activate("t", wps, 33.1, -112.0)
        assertEquals("B", n.to?.id)
        n.update(34.001, -111.99)
        assertEquals("C", n.to?.id)
    }

    @Test fun repicksTheLegAfterAPositionJump() {
        val n = io.github.coder747_8i.flightplan.nav.Navigator()
        n.activate("t", wps, 37.4, -122.1) // activated far away, before a real fix
        n.update(37.4, -122.1)
        n.update(33.05, -112.0) // now at the start of the route
        assertEquals("B", n.to?.id)
    }

    @Test fun directToOnRouteKeepsTheRest() {
        val n = io.github.coder747_8i.flightplan.nav.Navigator()
        n.activate("t", wps, 33.1, -112.0)
        n.directTo(wps[2], 33.1, -112.0)
        assertEquals("C", n.to?.id)
        assertEquals(3, n.route.size)
        val off = io.github.coder747_8i.flightplan.data.Waypoint(id = "X", lat = 35.0, lon = -112.0)
        n.directTo(off, 33.1, -112.0)
        assertEquals(listOf("X"), n.route.map { it.id })
        val num = n.numbers(33.1, -112.0, 100.0)!!
        assertEquals(114.0, num.distNm, 1.0)
        assertEquals(68.4, num.eteMin!!, 1.0)
    }
}
