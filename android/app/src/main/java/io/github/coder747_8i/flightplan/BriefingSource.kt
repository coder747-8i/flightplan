package io.github.coder747_8i.flightplan

import io.github.coder747_8i.flightplan.nav.Area
import io.github.coder747_8i.flightplan.nav.Briefing
import io.github.coder747_8i.flightplan.nav.Call
import io.github.coder747_8i.flightplan.nav.End
import io.github.coder747_8i.flightplan.nav.FuelPlan
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.nav.Minimums
import io.github.coder747_8i.flightplan.nav.NotamItem
import io.github.coder747_8i.flightplan.nav.Verdict
import io.github.coder747_8i.flightplan.wx.StationWx
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

data class Brief(val verdict: Verdict, val ends: List<End>, val stations: Map<String, StationWx>, val atMs: Long, val note: String? = null)

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content?.takeIf { it != "null" }
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }

private fun parseTime(s: String?): Long? = s?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() ?: runCatching { Instant.parse(it + "Z").toEpochMilli() }.getOrNull() }

/**
 * Gather everything the go/no-go needs, for flying the active route now (or, with no route, a
 * local flight from the airport you're at), and make the call.
 */
suspend fun FlightModel.brief(): Brief? = coroutineScope {
    val now = System.currentTimeMillis()
    val own = situation.value.own
    val apts = airports.value
    var ids = routeEnds()
    val local = ids.isEmpty()
    if (local) {
        val o = own ?: return@coroutineScope null
        val near = apts?.nearest(o.lat, o.lon, 5.0, publicOnly = false, limit = 1)?.firstOrNull()?.first ?: return@coroutineScope null
        ids = listOf(near.id)
    }
    // the path and how far along it each end is
    val path = (if (local) emptyList() else nav.profilePath()).map { it.lat to it.lon }
    val gs = own?.gsKt?.takeIf { it >= 40 }
    // aircraft, minimums, areas and NOTAMs, all at once
    val aircraftJob = async { runCatching { Json.parseToJsonElement(server.get("/api/user/aircraft")).obj()?.get("list")?.jsonArray?.firstOrNull()?.obj()?.get("perf")?.obj() }.getOrNull() }
    val minimumsJob = async { runCatching { Minimums.from(Json.parseToJsonElement(server.get("/api/user/minimums")).obj()) }.getOrDefault(Minimums()) }
    val areasJob = async { runCatching { areas(now) }.getOrNull() }
    val notamJob = async {
        runCatching {
            Json.parseToJsonElement(server.postRaw("/api/notams", buildJsonObject { putJsonArray("locations") { ids.forEach { add(JsonPrimitive(it)) } } })).jsonObject
        }.getOrNull()
    }
    val perf = aircraftJob.await()
    val tas = perf?.num("tas") ?: 90.0
    val speed = gs ?: tas
    val ownAlong = own?.let { o -> if (gs != null) nav.alongPathNm(o.lat, o.lon) else null } ?: 0.0
    val roles = ids.mapIndexed { i, _ -> when { local -> "Departure"; i == 0 -> "Departure"; i == ids.lastIndex -> "Destination"; else -> "Fuel stop" } }
    // weather: the airport's own report, else the nearest within 30 NM
    val wx = this@brief.wx.stations(ids).toMutableMap()
    val fallback = mutableMapOf<String, Pair<String, Double>>()
    for (id in ids) {
        if (wx[id]?.metar != null) continue
        val a = apts?.find(id) ?: continue
        val near = this@brief.wx.metarsNear(a.lat, a.lon, 0.6).filter { it.lat != null && it.metar != null }
            .map { it to Geo.distanceNm(a.lat, a.lon, it.lat!!, it.lon!!) }.filter { it.second <= 30 }.minByOrNull { it.second } ?: continue
        fallback[id] = near.first.id to near.second
    }
    if (fallback.isNotEmpty()) wx.putAll(this@brief.wx.stations(fallback.values.map { it.first }.distinct()))
    val infos = ids.associateWith { id -> async { runCatching { server.airportInfo(id, files) }.getOrNull() } }.mapValues { it.value.await() }
    val ends = ids.mapIndexed { i, id ->
        val a = apts?.find(id)
        val lat = a?.lat ?: path.firstOrNull()?.first ?: 0.0
        val lon = a?.lon ?: path.firstOrNull()?.second ?: 0.0
        val along = if (path.size >= 2) nav.alongPathNm(lat, lon) ?: 0.0 else 0.0
        val whenMs = now + (((along - ownAlong).coerceAtLeast(0.0)) / speed * 3_600_000).toLong()
        val (stationId, offset) = fallback[id] ?: (id to 0.0)
        val st = wx[stationId]
        val lead = whenMs - now
        val tafAt = st?.taf?.let { Briefing.tafAt(it, whenMs) }
        val (cond, source) = when {
            st?.metar != null && lead < 60 * 60_000 -> st.metar.cond to "METAR"
            tafAt != null && tafAt.third && tafAt.first != null -> tafAt.first to "TAF"
            st?.metar != null && lead < 3 * 3_600_000 -> st.metar.cond to "METAR (no TAF)"
            else -> null to ""
        }
        val info = infos[id]
        val runways = runCatching {
            info!!["runways"]!!.jsonArray.flatMap { r -> r.jsonObject["ends"]!!.jsonArray.mapNotNull { e -> e.jsonObject.let { o -> o.num("trueHdg")?.let { h -> (o.str("id") ?: "") to h } } } }
        }.getOrDefault(emptyList())
        End(
            roles[i], id, a != null, lat, lon, cond, source, stationId, offset, tafAt?.second?.takeIf { tafAt.third }, runways,
            info?.num("elev")?.roundToInt() ?: a?.elev ?: 0, whenMs,
        )
    }
    // NOTAMs
    val nj = notamJob.await()
    val notams: List<NotamItem>?
    val notamNote: String?
    if (nj == null) { notams = null; notamNote = "The server couldn't be reached for NOTAMs. Check them at 1800wxbrief." }
    else if ((nj["configured"] as? JsonPrimitive)?.content == "false") { notams = null; notamNote = "NOTAMs aren't set up on the server (FAA credentials in Settings). Check them at 1800wxbrief." }
    else {
        notamNote = null
        notams = (nj["items"] as? JsonArray).orEmpty().mapNotNull { it.obj() }.map { o ->
            NotamItem(o.str("number") ?: "", o.str("location") ?: "", o.str("icao") ?: "", o.str("icaoText") ?: o.str("text") ?: "", o.str("text") ?: "", parseTime(o.str("start")), parseTime(o.str("end")))
        }
    }
    // fuel from the Tools tab
    val p = prefs.raw
    val fuel = p.getString("fuel.burn", null)?.toDoubleOrNull()?.let { gph ->
        FuelPlan(p.getString("fuel.onboard", "0")!!.toDoubleOrNull() ?: 0.0, gph, p.getString("fuel.reserve", "30")!!.toDoubleOrNull() ?: 30.0, (ends.last().whenMs - now) / 60000.0)
    }?.takeIf { !local && it.flightMin > 1 }
    val faa = ids.associateWith { apts?.find(it)?.faa ?: it }
    val verdict = Briefing.evaluate(ends, faa, path, areasJob.await(), notams, notamNote, fuel, minimumsJob.await(), perf?.num("maxXwind") ?: 15.0, now)
    Brief(verdict, ends, wx, now, if (local) "No active route: a local flight from ${ids[0]}." else null)
}

/** TFRs, and SIGMETs / AIRMETs / G-AIRMETs valid in the next few hours, as areas. */
private suspend fun FlightModel.areas(now: Long): List<Area> = coroutineScope {
    val tfrJob = async { runCatching { server.get("/api/tfr") }.getOrNull() }
    val asJob = async { runCatching { server.get("/api/wx/airsigmet") }.getOrNull() }
    val gaJob = async { runCatching { server.get("/api/wx/gairmet") }.getOrNull() }
    val out = mutableListOf<Area>()
    tfrJob.await()?.let { raw ->
        for (f in Json.parseToJsonElement(raw).jsonObject["features"]?.jsonArray.orEmpty()) {
            val o = f.jsonObject; val p = o["properties"].obj() ?: continue
            val rings = rings(o["geometry"].obj())
            if (rings.isEmpty()) continue
            out.add(Area("TFR", Call.NOGO, "TFR on your route: ${p.str("title") ?: p.str("notam") ?: ""}".trim(), "${p.str("type")?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "TFR"} · NOTAM ${p.str("notam") ?: ""}. Check its times and altitudes at tfr.faa.gov.", rings))
        }
    } ?: throw IllegalStateException("no TFRs")
    asJob.await()?.let { raw ->
        for (e in Json.parseToJsonElement(raw).jsonArray) {
            val o = e.jsonObject
            val from = o.num("validTimeFrom")?.let { (it * 1000).toLong() }; val to = o.num("validTimeTo")?.let { (it * 1000).toLong() }
            if (to != null && to < now || from != null && from > now + 4 * 3_600_000) continue
            val ring = o["coords"]?.jsonArray?.mapNotNull { c -> c.obj()?.let { (it.num("lat") ?: return@mapNotNull null) to (it.num("lon") ?: return@mapNotNull null) } }.orEmpty()
            val type = o.str("airSigmetType") ?: "SIGMET"
            if (type == "OUTLOOK") continue
            val hazard = (o.str("hazard") ?: "").lowercase().replace('_', ' ')
            val sig = type.contains("SIGMET")
            out.add(Area(if (sig) "SIGMET" else "AIRMET", if (sig) Call.NOGO else Call.CAUTION, "${if (sig) "SIGMET" else "AIRMET"} for $hazard on your route",
                io.github.coder747_8i.flightplan.wx.WxDecode.expand((o.str("rawAirSigmet") ?: "").lines().drop(2).joinToString(" ")).take(220), listOf(ring)))
        }
    }
    gaJob.await()?.let { raw ->
        val names = mapOf("IFR" to "IFR conditions", "MT_OBSC" to "mountains obscured", "ICE" to "icing", "TURB-LO" to "low-level turbulence", "LLWS" to "low-level wind shear", "SFC_WND" to "strong surface wind")
        val seen = mutableSetOf<String>()
        for (e in Json.parseToJsonElement(raw).jsonArray) {
            val o = e.jsonObject
            if (o.str("geometryType") != "AREA") continue
            val hz = o.str("hazard") ?: continue
            val name = names[hz] ?: continue
            val t = parseTime(o.str("validTime")) ?: continue
            if (abs(t - now) > 90 * 60_000 && !(t > now && t - now < 3 * 3_600_000)) continue
            val ring = o["coords"]?.jsonArray?.mapNotNull { c -> c.obj()?.let { (it.num("lat") ?: return@mapNotNull null) to (it.num("lon") ?: return@mapNotNull null) } }.orEmpty()
            val key = hz + (o.str("tag") ?: "")
            if (!seen.add(key)) continue
            val alt = listOfNotNull(o.str("base")?.let { if (it == "SFC") "surface" else if (it == "FZL") "freezing level" else "%,d ft".format((it.toIntOrNull() ?: 0) * 100) }, o.str("top")?.let { "%,d ft".format((it.toIntOrNull() ?: 0) * 100) }).joinToString(" to ")
            out.add(Area("G-AIRMET", Call.CAUTION, "G-AIRMET: $name on your route", (o.str("severity")?.lowercase()?.let { "$it " } ?: "") + name + (if (alt.isNotEmpty()) ", $alt" else "") + ".", listOf(ring)))
        }
    }
    out
}

private fun rings(g: JsonObject?): List<List<Pair<Double, Double>>> {
    if (g == null) return emptyList()
    fun ring(a: JsonElement) = a.jsonArray.mapNotNull { p -> p.jsonArray.let { (it.getOrNull(1) as? JsonPrimitive)?.doubleOrNull?.let { la -> la to (it[0] as JsonPrimitive).doubleOrNull!! } } }
    return when (g.str("type")) {
        "Polygon" -> g["coordinates"]!!.jsonArray.take(1).map(::ring)
        "MultiPolygon" -> g["coordinates"]!!.jsonArray.map { ring(it.jsonArray[0]) }
        else -> emptyList()
    }
}
