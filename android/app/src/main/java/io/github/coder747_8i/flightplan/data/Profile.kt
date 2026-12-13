package io.github.coder747_8i.flightplan.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What lies under and around the route, side on: terrain along it (and the highest ground within
 * a mile either side), tall obstacles near it, and every airspace it passes through with floor
 * and ceiling. From the server's /api/profile, the same data as the web app's profile.
 */
data class ProfileData(val samples: List<Sample>, val obstacles: List<Obstacle>, val airspace: List<AirspaceCrossing>) {
    val totalNm get() = samples.lastOrNull()?.d ?: 0.0

    /** terrain at [d] NM along, ft MSL */
    fun groundAt(d: Double): Double {
        if (samples.isEmpty()) return 0.0
        val i = samples.binarySearchBy(d) { it.d }.let { if (it < 0) -it - 1 else it }.coerceIn(0, samples.size - 1)
        return samples[i].elev
    }

    data class Sample(val d: Double, val elev: Double, val max: Double)
    data class Obstacle(val d: Double, val msl: Int, val agl: Int)
    data class AirspaceCrossing(val from: Double, val to: Double, val lo: Int, val hi: Int, val loAgl: Boolean, val kind: String, val name: String) {
        /** "B 60–90", "D SFC–40", the way a sectional prints it, in hundreds of feet */
        val tag: String
            get() {
                fun h(v: Int) = if (v <= 0) "SFC" else (v / 100).toString()
                val k = when (kind) { "R", "P", "W", "A" -> kind; "MOA" -> "MOA"; else -> kind.take(1) }
                return "$k ${h(lo)}${if (loAgl && lo > 0) " AGL" else ""}–${h(hi + 1)}"
            }
    }

    companion object {
        /** the classes worth drawing side on; Class E and Mode C veils would only clutter it */
        val SHOWN = setOf("B", "C", "D", "R", "P", "MOA", "W", "A")

        fun parse(raw: String): ProfileData {
            val o = Json.parseToJsonElement(raw).jsonObject
            fun JsonObject.d(k: String) = this[k]?.jsonPrimitive?.doubleOrNull ?: 0.0
            return ProfileData(
                samples = o["samples"]?.jsonArray.orEmpty().map { it.jsonObject.let { s -> Sample(s.d("d"), s.d("elev"), maxOf(s.d("max"), s.d("elev"))) } },
                obstacles = o["obstacles"]?.jsonArray.orEmpty().map { it.jsonObject.let { s -> Obstacle(s.d("d"), s.d("msl").toInt(), s.d("agl").toInt()) } },
                airspace = o["airspace"]?.jsonArray.orEmpty().map {
                    it.jsonObject.let { s ->
                        AirspaceCrossing(
                            s.d("from"), s.d("to"), s.d("lo").toInt(), s.d("hi").toInt(),
                            s["lo_agl"]?.jsonPrimitive?.booleanOrNull ?: false,
                            s["kind"]?.jsonPrimitive?.content.orEmpty(), s["name"]?.jsonPrimitive?.content.orEmpty(),
                        )
                    }
                }.filter { it.kind in SHOWN },
            )
        }
    }
}
