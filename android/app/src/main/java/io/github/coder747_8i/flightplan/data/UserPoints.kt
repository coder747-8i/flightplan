package io.github.coder747_8i.flightplan.data

import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.net.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** One runway of a landing strip: its center, true heading (the end you'd land toward), length and width. */
@Serializable
data class UserRunway(
    val lat: Double,
    val lon: Double,
    val headingDeg: Int,
    val lengthFt: Int,
    val widthFt: Int? = null,
) {
    /** The two ends as painted numbers, lower first: heading 090 is "09/27", 180 or 360 is "18/36". */
    val designator: String get() {
        val n = (((headingDeg / 10.0).roundToInt() % 36) + 36) % 36
        val a = if (n == 0) 36 else n
        val b = if (a > 18) a - 18 else a + 18
        return "%02d/%02d".format(minOf(a, b), maxOf(a, b))
    }

    companion object {
        private const val FT_PER_NM = 6076.12

        /** A runway from a stroke drawn between two spots on the map; null when the stroke is too short to be one (a tap, a wobble). */
        fun fromStroke(aLat: Double, aLon: Double, bLat: Double, bLon: Double, widthFt: Int? = 50): UserRunway? {
            val nm = Geo.distanceNm(aLat, aLon, bLat, bLon)
            val ft = nm * FT_PER_NM
            if (ft < 150) return null
            val brg = Geo.bearing(aLat, aLon, bLat, bLon)
            val (cLat, cLon) = Geo.destination(aLat, aLon, brg, nm / 2)
            return UserRunway(cLat, cLon, (brg.roundToInt() + 360) % 360, ft.roundToInt(), widthFt)
        }
    }
}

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
    /** strip: every runway (a field can have several); empty for an older strip that only has the heading and length above */
    val runways: List<UserRunway> = emptyList(),
    /** when it last changed (ms), and whether it was removed: the server merges the phone's and the web's copies by this */
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
) {
    val isStrip get() = kind == "strip"
    /** The runways to draw: the list when there is one, else the single heading and length of an older strip, centered on the point. */
    val allRunways: List<UserRunway> get() = runways.ifEmpty {
        if (isStrip && headingDeg != null && lengthFt != null) listOf(UserRunway(lat, lon, headingDeg, lengthFt, widthFt)) else emptyList()
    }
    fun toWaypoint() = Waypoint(kind = "user", id = name.take(12).uppercase(), name = name, detail = if (isStrip) "Landing strip" else "Waypoint", lat = lat, lon = lon, uid = id)
}

class UserPoints(private val files: Files) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ser = ListSerializer(UserPoint.serializer())
    /** every point including the removed ones (kept so the removal reaches the web) */
    private var store: List<UserPoint> = emptyList()
    /** what the app shows: the points that haven't been removed */
    val all = MutableStateFlow<List<UserPoint>>(emptyList())
    /** called after a change, so the model can send it to the server */
    var onChange: (() -> Unit)? = null

    init {
        store = files.read("user-points.json")?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()
        publish()
    }

    private fun publish() { all.value = store.filter { !it.deleted } }

    private fun persist() {
        files.write("user-points.json", json.encodeToString(ser, store))
        publish()
    }

    fun save(p: UserPoint) {
        store = store.filter { it.id != p.id } + p.copy(updatedAt = System.currentTimeMillis(), deleted = false)
        persist()
        onChange?.invoke()
    }

    fun delete(id: String) {
        val old = store.firstOrNull { it.id == id } ?: return
        store = store.filter { it.id != id } + old.copy(updatedAt = System.currentTimeMillis(), deleted = true)
        persist()
        onChange?.invoke()
    }

    fun find(id: String) = all.value.firstOrNull { it.id == id }

    /** the list to send to the server */
    fun toJson(): String = json.encodeToString(ser, store)

    /** replace everything with what the server merged */
    fun replaceWith(text: String) {
        store = json.decodeFromString(ser, text)
        persist()
    }
}
