package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.wx.Category
import io.github.coder747_8i.flightplan.wx.Metar
import io.github.coder747_8i.flightplan.wx.Taf
import io.github.coder747_8i.flightplan.wx.Wx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WxTest {
    @Test fun clearDay() {
        val m = Metar.parse("METAR KPRC 132153Z AUTO 35006KT 10SM CLR 04/M20 A3014 RMK AO2 SLP204 T00441200")!!
        assertEquals("KPRC", m.station)
        assertEquals("2153Z", m.timeZ)
        assertEquals(350, m.cond.windDir)
        assertEquals(6, m.cond.windKt)
        assertEquals(10.0, m.cond.visSm!!, 0.0)
        assertEquals(4, m.cond.tempC)
        assertEquals(-20, m.cond.dewC)
        assertEquals(30.14, m.cond.altimInHg!!, 0.001)
        assertEquals(Category.VFR, m.cond.category)
        assertTrue(m.cond.plain().contains("Sky clear"))
    }

    @Test fun lowAndGusty() {
        val m = Metar.parse("SPECI KSFO 140256Z 28018G27KT 1 1/2SM -TSRA BR BKN008 OVC015CB 12/11 A2992")!!
        assertEquals(27, m.cond.gustKt)
        assertEquals(1.5, m.cond.visSm!!, 0.0)
        assertEquals(800, m.cond.ceilingFt)
        assertEquals(Category.IFR, m.cond.category)
        assertTrue(m.cond.thunder)
        assertEquals("light thunderstorm with rain", Wx.describe("-TSRA"))
        assertTrue(m.cond.plain().any { it.startsWith("Ceiling broken at 800 ft") })
    }

    @Test fun fractionsAndObscured() {
        val m = Metar.parse("KXYZ 140256Z 00000KT M1/4SM FG VV002 02/02 A3001")!!
        assertEquals(0.25, m.cond.visSm!!, 0.0)
        assertEquals(200, m.cond.ceilingFt)
        assertEquals(Category.LIFR, m.cond.category)
        assertEquals("Wind calm", m.cond.plain().first())
    }

    @Test fun tafPeriods() {
        val t = Taf.parse("TAF KSDL 131720Z 1318/1418 04007KT P6SM FEW250 TEMPO 1318/1319 04010G18KT FM140100 VRB04KT P6SM SKC PROB30 TEMPO 1406/1409 3SM BR")!!
        assertEquals(4, t.periods.size)
        assertEquals("Initially", t.periods[0].label)
        assertEquals("Temporarily 18–19Z", t.periods[1].label)
        assertEquals(18, t.periods[1].cond.gustKt)
        assertEquals("From 0100Z", t.periods[2].label)
        assertNotNull(t.periods[3].cond.visSm)
        assertEquals(Category.MVFR, t.periods[3].cond.category)
    }
}
