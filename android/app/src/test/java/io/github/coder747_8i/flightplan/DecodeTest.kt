package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.wx.WxDecode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** The phone must say exactly what the web says (expected output made by web/src/lib/wx/decode.ts). */
class DecodeTest {
    private val web = Json.parseToJsonElement(javaClass.getResource("/decode-web.json")!!.readText()).jsonObject
    private val metars = listOf(
        "METAR KSDL 132253Z 04006KT 10SM CLR 15/M17 A3013 RMK AO2 SLP196 T01501167",
        "SPECI KPRC 131856Z AUTO 24018G29KT 1 1/2SM -TSRA BR BKN008CB OVC015 08/07 A2982 RMK AO2 PK WND 25035/1840 WSHFT 1832 LTGICCG DSNT NW TSB45 RAB20E50 P0012 $",
        "METAR KNYL 132256Z VRB03KT 1/4SM R03/1200V2400FT FG VV002 M01/M01 A3001 RMK AO2 CIG 001V004 VIS 1/8V1/2 PRESFR 51012 10221 21056",
    )
    private val taf = "TAF KPHX 132320Z 1400/1506 24008KT P6SM SCT100 FM140600 VRB03KT P6SM SKC TEMPO 1418/1422 3SM BLDU PROB30 1500/1504 -SHRA BKN050CB WS020/22035KT"

    @Test fun metarsMatchTheWeb() {
        val want = web["m"]!!.jsonArray
        metars.forEachIndexed { i, raw -> assertEquals(want[i].jsonArray.map { it.jsonPrimitive.content }, WxDecode.metar(raw)) }
    }

    @Test fun tafMatchesTheWeb() {
        val want = web["t"]!!.jsonArray.map { b -> b.jsonObject["title"]!!.jsonPrimitive.content to b.jsonObject["lines"]!!.jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(want, WxDecode.taf(taf).map { it.title to it.lines.toList() })
    }

    @Test fun remarksMatchTheWeb() {
        assertEquals(web["r"]!!.jsonPrimitive.content, WxDecode.expand("RWY 21 CLSD AFT HRS EXC PPR; SELF SVC FUEL AVBL H24. DEER & BIRDS INVOF ARPT"))
    }
}
