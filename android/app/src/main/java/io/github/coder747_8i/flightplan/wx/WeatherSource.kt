package io.github.coder747_8i.flightplan.wx

import io.github.coder747_8i.flightplan.net.Files
import io.github.coder747_8i.flightplan.net.Server
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Weather for one station, from one source. */
data class StationWx(
    val id: String,
    val name: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val metar: Metar? = null,
    val taf: Taf? = null,
    /** "Online" (aviationweather.gov through the server) or "ADS-B" (FIS-B through the Stratux) */
    val source: String,
    val receivedMs: Long = System.currentTimeMillis(),
)

/**
 * Weather from both places it can come from: online through the Flightplan server (cached on the
 * phone, so the last pull is still there in the air), and ADS-B, which the Stratux decodes from
 * FIS-B and streams on its /weather websocket.
 */
class WeatherSource(private val server: Server, private val files: Files, private val scope: CoroutineScope) {
    private val _adsb = MutableStateFlow<Map<String, StationWx>>(emptyMap())
    /** ADS-B weather received this session, by station */
    val adsb: StateFlow<Map<String, StationWx>> = _adsb

    // ---- online ----------------------------------------------------------------

    private fun parseMetars(raw: String): List<StationWx> = runCatching { server.json.parseToJsonElement(raw).jsonArray }.getOrDefault(JsonArray(emptyList())).mapNotNull { e ->
        val o = e.jsonObject
        val id = o.s("icaoId") ?: return@mapNotNull null
        StationWx(id, o.s("name").orEmpty(), o.d("lat"), o.d("lon"), o.s("rawOb")?.let(Metar::parse), null, "Online")
    }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content?.takeIf { it != "null" }
    private fun JsonObject.d(k: String) = this[k]?.jsonPrimitive?.doubleOrNull

    /** METARs within a box around a point, newest from the server or the last saved copy. */
    suspend fun metarsNear(lat: Double, lon: Double, radiusDeg: Double = 1.0): List<StationWx> {
        val bbox = "%.2f,%.2f,%.2f,%.2f".format(lat - radiusDeg, lon - radiusDeg * 1.3, lat + radiusDeg, lon + radiusDeg * 1.3)
        val raw = runCatching { server.get("/api/wx/metar?bbox=$bbox").also { withContext(Dispatchers.IO) { files.write("wx-near.json", it) } } }
            .getOrElse { withContext(Dispatchers.IO) { files.read("wx-near.json") } } ?: return emptyList()
        return parseMetars(raw)
    }

    /** METAR and TAF for stations by id, merged; saved per station for offline use. */
    suspend fun stations(ids: List<String>): Map<String, StationWx> {
        val list = ids.filter { it.isNotBlank() }.distinct()
        if (list.isEmpty()) return emptyMap()
        val q = list.joinToString(",")
        val metRaw = runCatching { server.get("/api/wx/metar?ids=$q") }.getOrNull()
        val tafRaw = runCatching { server.get("/api/wx/taf?ids=$q") }.getOrNull()
        val out = LinkedHashMap<String, StationWx>()
        if (metRaw != null) for (s in parseMetars(metRaw)) out[s.id] = s
        if (tafRaw != null) runCatching { server.json.parseToJsonElement(tafRaw).jsonArray }.getOrNull()?.forEach { e ->
            val o = e.jsonObject
            val id = o.s("icaoId") ?: return@forEach
            val t = o.s("rawTAF")?.let(Taf::parse)
            out[id] = (out[id] ?: StationWx(id, o.s("name").orEmpty(), o.d("lat"), o.d("lon"), source = "Online")).copy(taf = t)
        }
        withContext(Dispatchers.IO) {
            for (id in list) {
                val s = out[id]
                if (s != null) files.write("wx-$id.txt", listOf(s.receivedMs, s.name, s.lat ?: "", s.lon ?: "", s.metar?.raw.orEmpty(), s.taf?.raw.orEmpty()).joinToString("\n"))
                else files.read("wx-$id.txt")?.lines()?.takeIf { it.size >= 6 }?.let { l ->
                    out[id] = StationWx(id, l[1], l[2].toDoubleOrNull(), l[3].toDoubleOrNull(), Metar.parse(l[4]), Taf.parse(l[5]), "Online (saved)", l[0].toLongOrNull() ?: 0)
                }
            }
        }
        return out
    }

    // ---- ADS-B -----------------------------------------------------------------

    private val ws = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var host: String? = null

    /** Keep a websocket open to whichever Stratux is sending us GDL90. */
    fun follow(hostNow: () -> String?) {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                val h = hostNow()
                if (h != null && (h != host || socket == null)) connect(h)
                delay(5000)
            }
        }
    }

    private fun connect(h: String) {
        socket?.cancel()
        host = h
        socket = ws.newWebSocket(Request.Builder().url("ws://$h/weather").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { handle(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (socket == webSocket) socket = null }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (socket == webSocket) socket = null }
        })
    }

    /** One Stratux weather message: {"Type":"METAR","Location":"KSDL","Time":"131953Z","Data":"..."} */
    fun handle(text: String) {
        val o = runCatching { server.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = o.s("Type") ?: return
        val loc = o.s("Location")?.trim()?.uppercase() ?: return
        val data = o.s("Data")?.trim() ?: return
        val time = o.s("Time").orEmpty()
        // Stratux sends the body after the station and time; put the header back to read it
        val raw = if (data.startsWith(loc)) data else "$loc $time $data".replace("  ", " ")
        val id = if (loc.length == 3) "K$loc" else loc
        val prev = _adsb.value[id] ?: StationWx(id, source = "ADS-B")
        val next = when {
            type == "METAR" || type == "SPECI" -> Metar.parse(raw)?.let { prev.copy(metar = it, receivedMs = System.currentTimeMillis()) }
            type.startsWith("TAF") -> Taf.parse(raw)?.let { prev.copy(taf = it, receivedMs = System.currentTimeMillis()) }
            else -> null
        } ?: return
        _adsb.value = _adsb.value + (id to next)
    }

    fun stop() { socket?.cancel() }
}
