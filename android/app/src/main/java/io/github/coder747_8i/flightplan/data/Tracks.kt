package io.github.coder747_8i.flightplan.data

import android.content.Context
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.traffic.Ownship
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Serializable
data class TrackMeta(
    val id: String,
    val name: String,
    val startedAt: Long,
    val points: Int,
    val distanceNm: Double,
    val pushed: Boolean = false,
    val bytes: Long = 0,
)

/** The track being recorded right now. */
data class Recording(val id: String, val name: String, val startedAt: Long, val points: Int, val distanceNm: Double, val auto: Boolean)

/**
 * Breadcrumbs: the recorder (points are appended to a file as they come, so a crash or a dead
 * battery loses nothing) and the saved tracks, each a GPX file with a small index entry.
 */
class Tracks(ctx: Context) {
    private val dir = File(ctx.filesDir, "tracks").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(TrackMeta.serializer())
    private val live = File(dir, "recording.csv")
    private val liveMeta = File(dir, "recording.meta")

    val recording = MutableStateFlow<Recording?>(null)
    val saved = MutableStateFlow<List<TrackMeta>>(emptyList())
    /** the trail drawn on the map while recording; bumps when it grows */
    var trail: List<Crumb> = emptyList(); private set
    val trailRev = MutableStateFlow(0)

    private val points = ArrayList<Crumb>()
    private var distNm = 0.0
    private var slowSince = 0L

    init {
        saved.value = runCatching { json.decodeFromString(ser, File(dir, "index.json").readText()) }.getOrDefault(emptyList())
        // a recording the app was killed in the middle of picks up where it left off
        if (live.exists() && liveMeta.exists()) runCatching {
            val m = liveMeta.readText().split('\n')
            for (l in live.readLines()) {
                val f = l.split(',')
                if (f.size >= 5) add(Crumb(f[1].toDouble(), f[2].toDouble(), f[3].toIntOrNull(), f[0].toLong(), f[4].toDoubleOrNull()), persist = false)
            }
            recording.value = Recording(m[0], m[1], m[2].toLong(), points.size, distNm, m.getOrNull(3) == "auto")
            publish()
        }
    }

    private fun add(c: Crumb, persist: Boolean = true) {
        points.lastOrNull()?.let { distNm += Geo.distanceNm(it.lat, it.lon, c.lat, c.lon) }
        points.add(c)
        if (persist) live.appendText("${c.timeMs},${c.lat},${c.lon},${c.altFt ?: ""},${c.gsKt ?: ""}\n")
    }

    private fun publish() {
        val r = recording.value ?: return
        recording.value = r.copy(points = points.size, distanceNm = distNm)
        trail = points.toList()
        trailRev.value++
    }

    fun start(auto: Boolean = false, name: String? = null) {
        if (recording.value != null) return
        val now = System.currentTimeMillis()
        val nm = name ?: ("Flight " + ZonedDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
        points.clear(); distNm = 0.0; live.delete()
        liveMeta.writeText("t-$now\n$nm\n$now\n${if (auto) "auto" else "manual"}")
        recording.value = Recording("t-$now", nm, now, 0, 0.0, auto)
        publish()
    }

    /** Close the recording and keep it as a GPX file. Returns it, or null if there was nothing to keep. */
    fun stop(): TrackMeta? {
        val r = recording.value ?: return null
        recording.value = null
        live.delete(); liveMeta.delete()
        val keep = points.size >= 2
        val meta = if (keep) {
            val gpx = Gpx.write(r.name, points)
            File(dir, "${r.id}.gpx").writeText(gpx)
            TrackMeta(r.id, r.name, r.startedAt, points.size, distNm, bytes = gpx.length.toLong()).also { saveIndex(listOf(it) + saved.value.filter { s -> s.id != it.id }) }
        } else null
        points.clear(); distNm = 0.0
        trail = emptyList(); trailRev.value++
        return meta
    }

    /** Feed every position fix; keeps a point when the airplane has moved enough. */
    fun update(own: Ownship, auto: Boolean, now: Long = System.currentTimeMillis()) {
        val r = recording.value
        if (r == null) {
            if (auto && own.gsKt >= START_KT) start(auto = true)
            return
        }
        val last = points.lastOrNull()
        val moved = last?.let { Geo.distanceNm(it.lat, it.lon, own.lat, own.lon) * 1852.0 } ?: Double.MAX_VALUE
        if (moved >= 40 || (last != null && now - last.timeMs >= 20_000 && moved >= 8) || last == null) {
            add(Crumb(own.lat, own.lon, own.altFt, now, own.gsKt))
            publish()
        }
        // a recording the app started by itself ends when the airplane has been parked a while
        if (r.auto) {
            if (own.gsKt < STOP_KT) { if (slowSince == 0L) slowSince = now else if (now - slowSince > 5 * 60_000) { slowSince = 0; stop() } } else slowSince = 0
        }
    }

    fun read(id: String): List<Crumb> = runCatching { Gpx.parse(File(dir, "$id.gpx").readText()).second }.getOrDefault(emptyList())
    fun gpx(id: String): String? = File(dir, "$id.gpx").takeIf { it.exists() }?.readText()

    /** Keep a track that came from somewhere else (a file, the server). */
    fun addFromText(id: String, name: String, text: String, pushed: Boolean): TrackMeta? {
        val (n, pts) = Gpx.parseAny(text)
        if (pts.size < 2) return null
        val title = name.ifBlank { n }
        var d = 0.0
        for (i in 1 until pts.size) d += Geo.distanceNm(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)
        val gpx = Gpx.write(title, pts)
        File(dir, "$id.gpx").writeText(gpx)
        val meta = TrackMeta(id, title, pts.firstOrNull { it.timeMs > 0 }?.timeMs ?: System.currentTimeMillis(), pts.size, d, pushed, gpx.length.toLong())
        saveIndex(listOf(meta) + saved.value.filter { it.id != id })
        return meta
    }

    fun markPushed(id: String) = saveIndex(saved.value.map { if (it.id == id) it.copy(pushed = true) else it })

    fun rename(id: String, name: String) {
        val t = saved.value.firstOrNull { it.id == id } ?: return
        File(dir, "$id.gpx").takeIf { it.exists() }?.let { f -> f.writeText(Gpx.write(name, Gpx.parse(f.readText()).second)) }
        saveIndex(saved.value.map { if (it.id == id) t.copy(name = name) else it })
    }

    fun delete(id: String) {
        File(dir, "$id.gpx").delete()
        saveIndex(saved.value.filter { it.id != id })
    }

    private fun saveIndex(l: List<TrackMeta>) {
        saved.value = l
        File(dir, "index.json").writeText(json.encodeToString(ser, l))
    }

    companion object {
        const val START_KT = 40.0
        const val STOP_KT = 10.0
    }
}
