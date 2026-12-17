package io.github.coder747_8i.flightplan.data

import android.app.Application
import io.github.coder747_8i.flightplan.map.Styles
import io.github.coder747_8i.flightplan.net.Files
import io.github.coder747_8i.flightplan.net.Server
import io.github.coder747_8i.flightplan.net.SignInRequired
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.io.File

/** One of the chart files on the server, and the copy on the phone. */
data class PackFile(val name: String, val label: String, val size: Long, val serverModified: Long, val localSize: Long, val localModified: Long) {
    val have get() = localSize > 0
    val outdated get() = have && serverModified > localModified
}

data class PackState(
    val files: List<PackFile> = emptyList(),
    val busy: Boolean = false,
    val done: Long = 0,
    val total: Long = 0,
    val error: String? = null,
    val cycle: String = "",
) {
    val complete get() = files.isNotEmpty() && files.all { it.have }
    val outdated get() = files.any { it.outdated }
    val localBytes get() = files.sumOf { it.localSize }
}

/** Latest TFRs and SIGMET/AIRMET kept on the phone, with when they were pulled. */
data class LiveInfo(val at: Long = 0, val tfrs: Int = 0, val sigmets: Int = 0, val busy: Boolean = false, val error: String? = null)

/** A map area saved on the phone (satellite or base map), downloading or finished. */
data class RegionRow(
    val id: Long, val name: String, val kind: String, val minZ: Int, val maxZ: Int,
    val done: Long = 0, val required: Long = 0, val bytes: Long = 0, val complete: Boolean = false, val active: Boolean = false, val error: String? = null,
) {
    val fraction get() = if (required > 0) (done.toFloat() / required).coerceIn(0f, 1f) else 0f
}

/**
 * Everything the Downloads tab manages: the chart files, the latest live data (TFRs, SIGMETs),
 * and satellite / base-map areas picked by range, kept in MapLibre's offline database.
 */
class Downloads(private val app: Application, private val server: Server, private val files: Files, private val prefs: Prefs, private val scope: CoroutineScope) {
    private val mapsDir = File(app.filesDir, "maps").apply { mkdirs() }
    private val raw = prefs.raw

    val pack = MutableStateFlow(PackState(files = localOnly()))
    /** bumps when the chart files on the phone change, so the map reloads its style */
    val localRev = MutableStateFlow(0)
    val useLocal = MutableStateFlow(raw.getBoolean("useLocalCharts", true))

    val live = MutableStateFlow(LiveInfo())
    val liveRev = MutableStateFlow(0)
    var tfrJson: String = EMPTY; private set
    var sigmetJson: String = EMPTY; private set

    val regions = MutableStateFlow<List<RegionRow>>(emptyList())
    private val objs = HashMap<Long, OfflineRegion>()
    private var packJob: Job? = null

    init {
        loadLive()
        scope.launch { refreshRegions() }
    }

    // ---- chart files -----------------------------------------------------------------

    private fun localOnly(): List<PackFile> = Styles.CHART_SOURCES.map { n ->
        val f = File(mapsDir, "$n.pmtiles")
        PackFile("$n.pmtiles", n, 0, 0, f.length().takeIf { f.exists() } ?: 0, raw.getLong("pack.$n.pmtiles", 0))
    }.filter { it.have }

    /** The path of a chart file on the phone, or null to use the server's. */
    fun localPath(name: String): String? =
        File(mapsDir, name).takeIf { useLocal.value && it.exists() && it.length() > 0 && Styles.CHART_SOURCES.all { n -> File(mapsDir, "$n.pmtiles").length() > 0 } }?.path

    fun setUseLocal(v: Boolean) { useLocal.value = v; raw.edit().putBoolean("useLocalCharts", v).apply(); localRev.value++ }

    suspend fun checkPack() {
        try {
            val o = server.json.parseToJsonElement(server.get("/api/mobile/manifest")).jsonObject
            val list = o["files"]!!.jsonArray.map { e ->
                val f = e.jsonObject
                val name = f["name"]!!.jsonPrimitive.content
                val lf = File(mapsDir, name)
                PackFile(name, f["label"]!!.jsonPrimitive.content, f["size"]!!.jsonPrimitive.longOrNull ?: 0, f["modified"]!!.jsonPrimitive.longOrNull ?: 0,
                    if (lf.exists()) lf.length() else 0, raw.getLong("pack.$name", 0))
            }
            val cyc = (o["data"] as? JsonObject)?.get("cycle")?.jsonPrimitive?.content.orEmpty()
            pack.value = pack.value.copy(files = list, error = null, cycle = cyc)
        } catch (e: SignInRequired) { throw e } catch (e: Exception) {
            pack.value = pack.value.copy(error = "Couldn't reach the server: ${e.message}")
        }
    }

    fun downloadPack() {
        if (packJob?.isActive == true) return
        packJob = scope.launch {
            checkPack()
            val list = pack.value.files
            if (list.isEmpty()) return@launch
            val total = list.sumOf { it.size }
            var done = 0L
            pack.value = pack.value.copy(busy = true, done = 0, total = total, error = null)
            try {
                withContext(Dispatchers.IO) {
                    for (f in list) {
                        val dest = File(mapsDir, f.name)
                        val tmp = File(mapsDir, f.name + ".tmp")
                        server.http.newCall(Request.Builder().url(server.origin + "/tiles/" + f.name).build()).execute().use { r ->
                            if (r.code == 401) throw SignInRequired()
                            if (!r.isSuccessful) throw java.io.IOException("The server answered ${r.code} for ${f.name}")
                            r.body!!.byteStream().use { input ->
                                tmp.outputStream().use { out ->
                                    val buf = ByteArray(64 * 1024)
                                    var tick = 0
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        if (!isActive) throw kotlinx.coroutines.CancellationException()
                                        out.write(buf, 0, n)
                                        done += n
                                        if (++tick % 16 == 0) pack.value = pack.value.copy(done = done)
                                    }
                                }
                            }
                        }
                        if (f.size > 0 && tmp.length() != f.size) { tmp.delete(); throw java.io.IOException("${f.name} came through incomplete; try again") }
                        dest.delete()
                        tmp.renameTo(dest)
                        raw.edit().putLong("pack.${f.name}", f.serverModified).apply()
                    }
                }
                checkPack()
                localRev.value++
            } catch (e: kotlinx.coroutines.CancellationException) {
                mapsDir.listFiles { x -> x.name.endsWith(".tmp") }?.forEach { it.delete() }
            } catch (e: Exception) {
                mapsDir.listFiles { x -> x.name.endsWith(".tmp") }?.forEach { it.delete() }
                pack.value = pack.value.copy(error = e.message ?: "The download failed")
            } finally {
                pack.value = pack.value.copy(busy = false)
            }
        }
    }

    fun cancelPack() { packJob?.cancel() }

    fun deletePack() {
        packJob?.cancel()
        mapsDir.listFiles()?.forEach { it.delete() }
        pack.value = pack.value.copy(files = pack.value.files.map { it.copy(localSize = 0) })
        localRev.value++
    }

    // ---- latest data -------------------------------------------------------------------

    private fun loadLive() {
        files.read("live-tfr.json")?.let { tfrJson = it }
        files.read("live-sigmet.json")?.let { sigmetJson = it }
        val at = raw.getLong("live.at", 0)
        if (at > 0) live.value = LiveInfo(at, count(tfrJson), count(sigmetJson))
        liveRev.value++
    }

    private fun count(geo: String) = runCatching { server.json.parseToJsonElement(geo).jsonObject["features"]!!.jsonArray.size }.getOrDefault(0)

    /** Pull the latest TFRs and SIGMETs/AIRMETs; keeps the old copy if the server can't be reached. */
    suspend fun refreshLive(force: Boolean = true) {
        if (live.value.busy) return
        if (!force && System.currentTimeMillis() - live.value.at < 15 * 60_000) return
        live.value = live.value.copy(busy = true, error = null)
        try {
            val tfr = server.get("/api/tfr")
            val sig = sigmetGeo(server.get("/api/wx/airsigmet"))
            withContext(Dispatchers.IO) { files.write("live-tfr.json", tfr); files.write("live-sigmet.json", sig) }
            tfrJson = tfr; sigmetJson = sig
            val now = System.currentTimeMillis()
            raw.edit().putLong("live.at", now).apply()
            live.value = LiveInfo(now, count(tfr), count(sig))
            liveRev.value++
        } catch (e: SignInRequired) {
            live.value = live.value.copy(busy = false); throw e
        } catch (e: Exception) {
            live.value = live.value.copy(busy = false, error = "Couldn't update: ${e.message}")
        }
    }

    /** aviationweather.gov's SIGMET/AIRMET list as map polygons, colored like the web app's. */
    private fun sigmetGeo(rawJson: String): String {
        val arr = runCatching { server.json.parseToJsonElement(rawJson).jsonArray }.getOrDefault(JsonArray(emptyList()))
        val feats = ArrayList<kotlinx.serialization.json.JsonElement>()
        for (e in arr) {
            val s = e.jsonObject
            val ring = (s["coords"] as? JsonArray)?.mapNotNull { c ->
                val o = c.jsonObject
                val la = o["lat"]?.jsonPrimitive?.doubleOrNull; val lo = o["lon"]?.jsonPrimitive?.doubleOrNull
                if (la != null && lo != null) JsonArray(listOf(JsonPrimitive(lo), JsonPrimitive(la))) else null
            }.orEmpty()
            if (ring.size < 3) continue
            val hz = s["hazard"]?.jsonPrimitive?.content.orEmpty()
            val lo = s["altitudeLow1"]?.jsonPrimitive?.longOrNull; val hi = s["altitudeHi1"]?.jsonPrimitive?.longOrNull
            val alt = if (hi != null) " " + (lo?.toString() ?: "SFC") + "–" + (if (hi >= 18000) "FL${hi / 100}" else hi.toString()) else ""
            feats.add(buildJsonObject {
                put("type", "Feature")
                put("geometry", buildJsonObject { put("type", "Polygon"); put("coordinates", JsonArray(listOf(JsonArray(ring + ring[0])))) })
                put("properties", buildJsonObject {
                    put("color", HAZARD[hz] ?: "#888888")
                    put("label", (s["airSigmetType"]?.jsonPrimitive?.content ?: "") + " " + hz + alt)
                })
            })
        }
        return buildJsonObject { put("type", "FeatureCollection"); put("features", JsonArray(feats)) }.toString()
    }

    // ---- areas by range (satellite, base map) ------------------------------------------------

    private fun manager(): OfflineManager {
        MapLibre.getInstance(app)
        return OfflineManager.getInstance(app)
    }

    private fun row(r: OfflineRegion, st: OfflineRegionStatus?, err: String? = null): RegionRow {
        val m = runCatching { server.json.parseToJsonElement(String(r.metadata)).jsonObject }.getOrNull()
        return RegionRow(
            r.id, m?.get("name")?.jsonPrimitive?.content ?: "Area", m?.get("kind")?.jsonPrimitive?.content ?: "sat",
            m?.get("minZ")?.jsonPrimitive?.longOrNull?.toInt() ?: 0, m?.get("maxZ")?.jsonPrimitive?.longOrNull?.toInt() ?: 0,
            st?.completedResourceCount ?: 0, st?.requiredResourceCount ?: 0, st?.completedResourceSize ?: 0,
            st?.isComplete ?: false, st?.downloadState == OfflineRegion.STATE_ACTIVE, err,
        )
    }

    private fun put(r: RegionRow) {
        regions.value = if (regions.value.any { it.id == r.id }) regions.value.map { if (it.id == r.id) r else it } else regions.value + r
    }

    private fun watch(r: OfflineRegion) {
        objs[r.id] = r
        r.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                put(row(r, status, regions.value.firstOrNull { it.id == r.id }?.error))
                if (status.isComplete) r.setDownloadState(OfflineRegion.STATE_INACTIVE)
            }
            override fun onError(error: OfflineRegionError) {
                put(row(r, null, error.message ?: error.reason).copy(done = regions.value.firstOrNull { it.id == r.id }?.done ?: 0, required = regions.value.firstOrNull { it.id == r.id }?.required ?: 0))
            }
            override fun mapboxTileCountLimitExceeded(limit: Long) {}
        })
    }

    fun refreshRegions() {
        manager().listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(list: Array<OfflineRegion>?) {
                regions.value = emptyList()
                for (r in list.orEmpty()) {
                    watch(r)
                    r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) { put(row(r, status)) }
                        override fun onError(error: String?) { put(row(r, null, error)) }
                    })
                }
            }
            override fun onError(error: String) {}
        })
    }

    /** Start downloading [area] at zoom [minZ]..[maxZ]; [kind] is "sat" or "base". */
    fun createRegion(kind: String, name: String, area: Area, minZ: Int, maxZ: Int, onError: (String) -> Unit) {
        scope.launch {
            val url = try { server.parkStyle(Styles.forDownload(app, kind, server.origin)) } catch (e: Exception) { onError("Couldn't reach the server: ${e.message}"); return@launch }
            val bounds = LatLngBounds.Builder().include(LatLng(area.south, area.west)).include(LatLng(area.north, area.east)).build()
            val def = OfflineTilePyramidRegionDefinition(url, bounds, minZ.toDouble(), maxZ.toDouble(), app.resources.displayMetrics.density)
            val meta = buildJsonObject { put("name", name); put("kind", kind); put("minZ", minZ); put("maxZ", maxZ) }.toString().toByteArray()
            manager().createOfflineRegion(def, meta, object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    watch(offlineRegion)
                    put(row(offlineRegion, null).copy(active = true))
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }
                override fun onError(error: String) = onError(error)
            })
        }
    }

    fun setActive(id: Long, on: Boolean) {
        objs[id]?.setDownloadState(if (on) OfflineRegion.STATE_ACTIVE else OfflineRegion.STATE_INACTIVE)
        regions.value.firstOrNull { it.id == id }?.let { put(it.copy(active = on)) }
    }

    fun deleteRegion(id: Long) {
        val r = objs[id] ?: return
        r.setDownloadState(OfflineRegion.STATE_INACTIVE)
        r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() { objs.remove(id); regions.value = regions.value.filter { it.id != id } }
            override fun onError(error: String) {}
        })
    }

    companion object {
        const val EMPTY = """{"type":"FeatureCollection","features":[]}"""
        private val HAZARD = mapOf(
            "CONVECTIVE" to "#e0452b", "TS" to "#e0452b", "TURB" to "#d48a0b", "TURB-HI" to "#d48a0b", "TURB-LO" to "#e0a23a", "ICE" to "#2f8fd6",
            "IFR" to "#7b4fc9", "MT_OBSC" to "#a0613a", "MTN OBSCN" to "#a0613a", "MTN" to "#a0613a", "SFC_WND" to "#5a8f3c",
            "LLWS" to "#c0397a", "FZLVL" to "#3a8fd6", "M_FZLVL" to "#3a8fd6", "ASH" to "#777777",
        )
    }
}
