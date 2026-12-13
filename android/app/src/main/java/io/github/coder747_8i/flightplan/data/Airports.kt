package io.github.coder747_8i.flightplan.data

import io.github.coder747_8i.flightplan.nav.Geo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.cos

/** The offline airport list: search by id/name/city and Nearest, without a connection. */
class Airports(val all: List<Airport>) {
    private val byId = HashMap<String, Airport>().apply {
        for (a in all) { putIfAbsent(a.id, a); putIfAbsent(a.faa, a) }
    }

    fun find(id: String): Airport? = byId[id.uppercase()]

    fun search(q: String, limit: Int = 25): List<Airport> {
        val s = q.trim().uppercase()
        if (s.isEmpty()) return emptyList()
        fun score(a: Airport) = when {
            a.id == s || a.faa == s -> 0
            a.id.startsWith(s) || a.faa.startsWith(s) -> 1
            a.name.uppercase().startsWith(s) -> 2
            else -> 3
        }
        return all.asSequence()
            .filter { it.id.startsWith(s) || it.faa.startsWith(s) || it.name.uppercase().contains(s) || it.city.uppercase().contains(s) }
            .sortedBy { score(it) }
            .take(limit).toList()
    }

    /** Airports within [radiusNm], nearest first, with their distance. */
    fun nearest(lat: Double, lon: Double, radiusNm: Double = 50.0, publicOnly: Boolean = true, minRwy: Int = 0, limit: Int = 25, home: String = ""): List<Pair<Airport, Double>> {
        val dLat = radiusNm / 60.0
        val dLon = dLat / cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        return all.asSequence()
            .filter { kotlin.math.abs(it.lat - lat) <= dLat && kotlin.math.abs(it.lon - lon) <= dLon }
            .filter { !it.isHeliport && (!publicOnly || it.public || it.id == home || it.faa == home) && it.longestRwy >= minRwy }
            .map { it to Geo.distanceNm(lat, lon, it.lat, it.lon) }
            .filter { it.second <= radiusNm }
            .sortedBy { it.second }
            .take(limit).toList()
    }

    companion object {
        fun parse(text: String): Airports {
            val root = Json.parseToJsonElement(text).jsonObject
            val rows = root["airports"]?.jsonArray ?: JsonArray(emptyList())
            val list = rows.mapNotNull { e ->
                runCatching {
                    val r = e.jsonArray
                    fun s(i: Int) = r[i].jsonPrimitive.content.takeIf { r[i].jsonPrimitive.isString } ?: ""
                    Airport(
                        id = s(0), faa = s(1), name = s(2), city = s(3), state = s(4),
                        lat = r[5].jsonPrimitive.doubleOrNull!!, lon = r[6].jsonPrimitive.doubleOrNull!!,
                        elev = r[7].jsonPrimitive.intOrNull, type = s(8),
                        public = r[9].jsonPrimitive.booleanOrNull ?: false, towered = r[10].jsonPrimitive.booleanOrNull ?: false,
                        longestRwy = r[11].jsonPrimitive.intOrNull ?: 0, hard = r[12].jsonPrimitive.booleanOrNull ?: false,
                        ctaf = s(13), fuel = s(14),
                    )
                }.getOrNull()
            }
            return Airports(list)
        }
    }
}
