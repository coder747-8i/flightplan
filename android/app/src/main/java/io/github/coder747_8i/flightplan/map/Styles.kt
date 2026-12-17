package io.github.coder747_8i.flightplan.map

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.Json

/** Builds the map styles: the exported web styles, with the chart files local or on the server, and the satellite option. */
object Styles {
    val CHART_SOURCES = listOf("aero", "airspace", "obstacles")
    private val OWN_SOURCES = setOf("base", "dem")

    fun satTiles(origin: String) = "$origin/api/sat/{z}/{x}/{y}.jpg"

    private fun raw(ctx: Context, base: String, night: Boolean): String =
        ctx.assets.open("${if (base == "garmin") "garmin" else "style"}-${if (night) "night" else "day"}.json").bufferedReader().readText()

    /**
     * [local] gives the path of a chart file kept on the phone (or null to read it from the server).
     * base: "web", "chart", "garmin" or "sat".
     */
    fun load(ctx: Context, base: String, night: Boolean, origin: String, local: (String) -> String?): String {
        var t = raw(ctx, base, night)
        for (n in CHART_SOURCES) local("$n.pmtiles")?.let { t = t.replace("pmtiles://FP_SERVER_ORIGIN/tiles/$n.pmtiles", "pmtiles://file://$it") }
        t = t.replace("FP_SERVER_ORIGIN", origin)
        return if (base == "sat") satellite(t, origin, night) else t
    }

    private fun usesSource(l: JsonElement, names: Set<String>) = l.jsonObject["source"]?.jsonPrimitive?.content in names

    /** Satellite imagery under the aviation layers: the street map and terrain are dropped. */
    private fun satellite(style: String, origin: String, night: Boolean): String {
        val o = Json.parseToJsonElement(style).jsonObject
        val sources = o["sources"]!!.jsonObject.filterKeys { it !in OWN_SOURCES }
        val keep = o["layers"]!!.jsonArray.filter { !usesSource(it, OWN_SOURCES) }
        val sat = buildJsonObject {
            put("id", "sat"); put("type", "raster"); put("source", "sat")
            putJsonObjectPaint(night)
        }
        val at = keep.indexOfFirst { it.jsonObject["id"]?.jsonPrimitive?.content == "background" } + 1
        val layers = keep.toMutableList().also { it.add(at, sat) }
        return JsonObject(o + mapOf(
            "sources" to JsonObject(sources + ("sat" to satSource(origin))),
            "layers" to JsonArray(layers),
        )).toString()
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putJsonObjectPaint(night: Boolean) {
        put("paint", buildJsonObject {
            if (night) { put("raster-brightness-max", 0.55); put("raster-saturation", -0.3) }
        })
    }

    fun satSource(origin: String): JsonObject = buildJsonObject {
        put("type", "raster"); put("tileSize", 256); put("maxzoom", 16)
        putJsonArray("tiles") { add(JsonPrimitive(satTiles(origin))) }
        put("attribution", "Imagery: USGS National Map")
    }

    /**
     * The style a region download follows: the same sources as the map shows, without the
     * chart files (those come as a whole). Symbol layers for each font keep the labels' glyphs.
     */
    fun forDownload(ctx: Context, kind: String, origin: String): String {
        val full = Json.parseToJsonElement(load(ctx, if (kind == "sat") "sat" else "chart", false, origin) { null }).jsonObject
        val drop = CHART_SOURCES.toSet()
        val sources = full["sources"]!!.jsonObject.filterKeys { it !in drop }
        val layers = full["layers"]!!.jsonArray.filter { !usesSource(it, drop) }
        // the label fonts the map will ask for
        val fonts = LinkedHashSet<String>()
        for (l in full["layers"]!!.jsonArray) (l.jsonObject["layout"] as? JsonObject)?.get("text-font")?.let { f ->
            if (f is JsonArray) fonts.add(f.joinToString("|") { it.jsonPrimitive.content })
        }
        val fontLayers = fonts.mapIndexed { i, f ->
            buildJsonObject {
                put("id", "dl-font-$i"); put("type", "symbol"); put("source", "dl-empty")
                put("layout", buildJsonObject { put("text-field", "A"); put("text-font", buildJsonArray { f.split('|').forEach { add(JsonPrimitive(it)) } }) })
            }
        }
        val empty = buildJsonObject { put("type", "geojson"); put("data", buildJsonObject { put("type", "FeatureCollection"); put("features", JsonArray(emptyList())) }) }
        return JsonObject(full + mapOf(
            "sources" to JsonObject(sources + ("dl-empty" to empty)),
            "layers" to JsonArray(layers + fontLayers),
        )).toString()
    }
}
