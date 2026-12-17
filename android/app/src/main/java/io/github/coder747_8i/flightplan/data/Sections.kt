package io.github.coder747_8i.flightplan.data

import android.app.Application
import io.github.coder747_8i.flightplan.net.Files
import io.github.coder747_8i.flightplan.net.Server
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** One box of the US grid (2 degrees of latitude by 4 of longitude, about 120 x 180 NM). */
@Serializable
data class SectionInfo(val id: String, val name: String, val south: Double, val west: Double, val north: Double, val east: Double, val airports: Int) {
    val area get() = Area(south, west, north, east)
    val centerLat get() = (south + north) / 2
    val centerLon get() = (west + east) / 2
}

/** A section kept on the phone: its procedures (PDFs) and, if wanted, its base map. */
@Serializable
data class SectionDone(val id: String, val name: String, val cycle: String, val iap: Boolean, val map: Boolean, val files: Int, val failed: Int, val bytes: Long, val at: Long, val pdfs: List<String>)

data class SectionRun(val id: String = "", val name: String = "", val step: String = "", val done: Int = 0, val total: Int = 0, val waiting: Int = 0, val error: String? = null) {
    val busy get() = id.isNotEmpty()
}

/**
 * Downloads by section: every airport diagram, departure, arrival and minimums page (and the
 * approach plates, if asked) for the airports in a box of the US, plus the base map down to
 * zoom 12 so taxiways and roads are there. The chart data itself is the whole-US pack in
 * Downloads; the airport pages read these files by name, so nothing else needs to know.
 */
class Sections(private val app: Application, private val server: Server, private val files: Files, private val downloads: Downloads, private val prefs: Prefs, private val scope: CoroutineScope) {
    val all = MutableStateFlow<List<SectionInfo>>(emptyList())
    val have = MutableStateFlow<List<SectionDone>>(emptyList())
    val run = MutableStateFlow(SectionRun())
    val iap = MutableStateFlow(prefs.raw.getBoolean("sections.iap", true))
    val withMap = MutableStateFlow(prefs.raw.getBoolean("sections.map", true))
    /** the newest FAA edition seen, to tell which sections are out of date */
    val latestCycle = MutableStateFlow(prefs.raw.getString("sections.cycle", "") ?: "")
    private var job: Job? = null

    init {
        files.read("sections.json")?.let { t -> runCatching { all.value = server.json.decodeFromString(t) } }
        files.read("sections-done.json")?.let { t -> runCatching { have.value = server.json.decodeFromString(t) } }
    }

    fun setIap(v: Boolean) { iap.value = v; prefs.raw.edit().putBoolean("sections.iap", v).apply() }
    fun setWithMap(v: Boolean) { withMap.value = v; prefs.raw.edit().putBoolean("sections.map", v).apply() }

    suspend fun load() {
        val o = server.json.parseToJsonElement(server.get("/api/mobile/sections")).jsonObject["sections"]!!.jsonArray
        val list = o.map { e -> e.jsonObject.let { s ->
            SectionInfo(
                s["id"]!!.jsonPrimitive.content, s["name"]!!.jsonPrimitive.content, s["south"]!!.jsonPrimitive.content.toDouble(), s["west"]!!.jsonPrimitive.content.toDouble(),
                s["north"]!!.jsonPrimitive.content.toDouble(), s["east"]!!.jsonPrimitive.content.toDouble(), s["airports"]!!.jsonPrimitive.content.toInt(),
            )
        } }
        all.value = list
        files.write("sections.json", server.json.encodeToString(list))
    }

    fun at(lat: Double, lon: Double): SectionInfo? = all.value.firstOrNull { lat >= it.south && lat < it.north && lon >= it.west && lon < it.east }

    /** [center]'s box and the ones touching it. */
    fun withNeighbors(center: SectionInfo): List<SectionInfo> =
        all.value.filter { kotlin.math.abs(it.south - center.south) <= 2.0 && kotlin.math.abs(it.west - center.west) <= 4.0 }.sortedBy { if (it.id == center.id) 0 else 1 }

    /** The boxes closest to a point, nearest first. */
    fun nearest(lat: Double, lon: Double, n: Int): List<SectionInfo> =
        all.value.sortedBy { val dy = (it.centerLat - lat) * 60; val dx = (it.centerLon - lon) * 60 * kotlin.math.cos(Math.toRadians(lat)); dx * dx + dy * dy }.take(n)

    fun doneOf(id: String) = have.value.firstOrNull { it.id == id }
    fun outdated(d: SectionDone) = latestCycle.value.isNotEmpty() && d.cycle != latestCycle.value

    fun mapBytes(s: SectionInfo) = Tiles.estimateBytes("base", Tiles.count(s.area, 0, MAP_ZOOM))

    private fun save() { files.write("sections-done.json", server.json.encodeToString(have.value)) }

    fun cancel() { job?.cancel(); run.value = SectionRun() }

    fun download(list: List<SectionInfo>) {
        if (run.value.busy || list.isEmpty()) return
        val wantIap = iap.value; val wantMap = withMap.value
        job = scope.launch(Dispatchers.IO) {
            for ((i, sec) in list.withIndex()) {
                run.value = SectionRun(sec.id, sec.name, "Listing the procedures", waiting = list.size - i - 1)
                try {
                    val o = server.json.parseToJsonElement(server.get("/api/mobile/section/${sec.id}?iap=${if (wantIap) 1 else 0}")).jsonObject
                    val cycle = o["cycle"]!!.jsonPrimitive.content
                    val pdfs = LinkedHashSet<String>()
                    for (a in o["list"]!!.jsonArray) {
                        val ao = a.jsonObject
                        val id = ao["id"]!!.jsonPrimitive.content
                        files.write("plates-$id.json", buildJsonObject { put("cycle", cycle); put("plates", ao["plates"]!!) }.toString())
                        for (p in ao["plates"]!!.jsonArray) pdfs.add(p.jsonObject["pdf"]!!.jsonPrimitive.content)
                    }
                    if (latestCycle.value != cycle) {
                        latestCycle.value = cycle; prefs.raw.edit().putString("sections.cycle", cycle).apply()
                        // a new edition makes the old PDFs useless
                        File(app.filesDir, "plates").listFiles()?.filter { it.isDirectory && it.name != cycle }?.forEach { it.deleteRecursively() }
                    }
                    if (wantMap && downloads.regions.value.none { it.name.startsWith("Section ${sec.id}") }) {
                        downloads.createRegion("base", "Section ${sec.id} · ${sec.name} · base map", sec.area, 0, MAP_ZOOM) { }
                    }
                    // each airport's page (frequencies, runways, remarks: the data the AFD would give)
                    val ids = o["ids"]!!.jsonArray.map { it.jsonPrimitive.content }
                    run.value = run.value.copy(step = "Airport details", done = 0, total = ids.size)
                    val k = AtomicInteger(0)
                    val gate0 = Semaphore(6)
                    coroutineScope {
                        ids.map { id -> async { gate0.withPermit {
                            runCatching { server.airportInfo(id, files) }
                            run.value = run.value.copy(done = k.incrementAndGet())
                        } } }.awaitAll()
                    }
                    run.value = run.value.copy(step = "Procedures", done = 0, total = pdfs.size)
                    val n = AtomicInteger(0); val bad = AtomicInteger(0)
                    val gate = Semaphore(4)
                    coroutineScope {
                        pdfs.map { f -> async { gate.withPermit {
                            val ok = runCatching { server.plateFile(cycle, f) }.recoverCatching { server.plateFile(cycle, f) }.isSuccess
                            if (!ok) bad.incrementAndGet()
                            run.value = run.value.copy(done = n.incrementAndGet())
                        } } }.awaitAll()
                    }
                    val bytes = pdfs.sumOf { File(app.filesDir, "plates/$cycle/$it").length() }
                    have.value = have.value.filter { it.id != sec.id } + SectionDone(sec.id, sec.name, cycle, wantIap, wantMap, pdfs.size, bad.get(), bytes, System.currentTimeMillis(), pdfs.toList())
                    save()
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    run.value = run.value.copy(error = "${sec.id}: ${e.message}")
                    return@launch
                }
            }
            run.value = SectionRun()
        }
    }

    fun delete(id: String) {
        val d = doneOf(id) ?: return
        have.value = have.value.filter { it.id != id }
        save()
        val keep = have.value.flatMap { s -> s.pdfs.map { s.cycle to it } }.toSet()
        for (f in d.pdfs) if ((d.cycle to f) !in keep) File(app.filesDir, "plates/${d.cycle}/$f").delete()
        downloads.regions.value.filter { it.name.startsWith("Section $id") }.forEach { downloads.deleteRegion(it.id) }
    }

    companion object { const val MAP_ZOOM = 12 }
}
