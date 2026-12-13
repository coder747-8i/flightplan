package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.plates.Plates
import io.github.coder747_8i.flightplan.plates.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos

class PlatesTest {
    /** The tick labels of the real KSDL airport diagram (positions from the FAA PDF). */
    @Test fun airportDiagramGrid() {
        val words = listOf(
            Word("33°38'N", 307.98, 143.96), Word("33°37'N", 307.98, 406.10),
            Word("111°55'W", 108.86, 523.91), Word("111°54'W", 327.40, 522.83),
            Word("SCOTTSDALE", 200.0, 40.0),
        )
        val f = Plates.gridFit(words, 387.0, 594.0)
        assertNotNull(f)
        val (x, y) = f!!.toPage(33.0 + 37.5 / 60, -(111.0 + 54.5 / 60))
        assertEquals((108.86 + 327.40) / 2, x, 1.0)
        assertEquals((143.96 + 406.10) / 2, y, 1.0)
    }

    @Test fun noGridWithoutTicks() {
        assertNull(Plates.gridFit(listOf(Word("33°38'N", 300.0, 140.0)), 387.0, 594.0))
    }

    /** Fixes laid out to scale (10 pt per NM, north up) plus one name printed in the wrong place. */
    @Test fun approachFixesFit() {
        val lat0 = 33.6; val lon0 = -111.9
        val c = cos(Math.toRadians(lat0))
        fun at(eNm: Double, nNm: Double) = (lat0 + nNm / 60) to (lon0 + eNm / 60 / c)
        val pos = mapOf("ALPHA" to at(0.0, 10.0), "BRAVO" to at(8.0, 2.0), "CHRLY" to at(-6.0, -4.0), "DELTA" to at(3.0, -9.0), "ECHOO" to at(12.0, 12.0))
        val h = 594.0
        fun word(n: String, e: Double, nn: Double) = Word(n, 200 + 10 * e, 250 - 10 * nn)
        val words = listOf(word("ALPHA", 0.0, 10.0), word("BRAVO", 8.0, 2.0), word("CHRLY", -6.0, -4.0), word("DELTA", 3.0, -9.0), Word("ECHOO", 30.0, 370.0))
        val f = Plates.fixFit(words, pos, lat0, lon0, 387.0, h)
        assertNotNull(f)
        assertEquals(4, f!!.points)
        val (x, y) = f.toPage(lat0, lon0)
        assertEquals(200.0, x, 0.5)
        assertEquals(250.0, y, 0.5)
    }
}
