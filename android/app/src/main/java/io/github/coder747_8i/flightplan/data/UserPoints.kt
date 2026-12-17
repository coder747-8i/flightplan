package io.github.coder747_8i.flightplan.data

import io.github.coder747_8i.flightplan.net.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The owner's own places: a waypoint (a spot to fly to) or a landing strip (a field that isn't
 * in the FAA data: a ranch, a backcountry strip). A strip has a heading and a length, so it
 * draws to scale on the map.
 */
@Serializable
data class UserPoint(
    val id: String,
    val name: String,
    val kind: String = "waypoint", // "waypoint" | "strip"
    val lat: Double,
    val lon: Double,
    val elevFt: Int? = null,
    /** strip: true heading of the runway (the end you'd land toward) */
    val headingDeg: Int? = null,
    val lengthFt: Int? = null,
    val widthFt: Int? = null,
    val surface: String = "",
    val notes: String = "",
) {
    val isStrip get() = kind == "strip"
    fun toWaypoint() = Waypoint(kind = "user", id = name.take(12).uppercase(), name = name, detail = if (isStrip) "Landing strip" else "Waypoint", lat = lat, lon = lon, uid = id)
}

class UserPoints(private val files: Files) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ser = ListSerializer(UserPoint.serializer())
    val all = MutableStateFlow<List<UserPoint>>(emptyList())

    init {
        all.value = files.read("user-points.json")?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()
    }

    fun save(p: UserPoint) {
        all.value = all.value.filter { it.id != p.id } + p
        files.write("user-points.json", json.encodeToString(ser, all.value))
    }

    fun delete(id: String) {
        all.value = all.value.filter { it.id != id }
        files.write("user-points.json", json.encodeToString(ser, all.value))
    }

    fun find(id: String) = all.value.firstOrNull { it.id == id }
}
