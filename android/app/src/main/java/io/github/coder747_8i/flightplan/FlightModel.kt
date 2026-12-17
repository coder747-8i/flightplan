package io.github.coder747_8i.flightplan

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.coder747_8i.flightplan.data.Airport
import io.github.coder747_8i.flightplan.data.Airports
import io.github.coder747_8i.flightplan.data.Plan
import io.github.coder747_8i.flightplan.data.Prefs
import io.github.coder747_8i.flightplan.data.ProfileData
import io.github.coder747_8i.flightplan.data.RouteBody
import io.github.coder747_8i.flightplan.data.TrafficOptions
import io.github.coder747_8i.flightplan.data.Waypoint
import io.github.coder747_8i.flightplan.nav.Fpl
import io.github.coder747_8i.flightplan.nav.Navigator
import io.github.coder747_8i.flightplan.net.Files
import io.github.coder747_8i.flightplan.net.Server
import io.github.coder747_8i.flightplan.net.SignInRequired
import io.github.coder747_8i.flightplan.stratux.Demo
import io.github.coder747_8i.flightplan.stratux.PhoneGps
import io.github.coder747_8i.flightplan.stratux.StratuxLink
import io.github.coder747_8i.flightplan.traffic.Ownship
import io.github.coder747_8i.flightplan.traffic.Placed
import io.github.coder747_8i.flightplan.traffic.TrafficLogic
import io.github.coder747_8i.flightplan.traffic.TrafficVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

enum class Tab(val label: String) {
    Nearest("Nearest"), Routes("Routes"), Layers("Layers"), Weather("Weather"), Traffic("Traffic"),
    Briefing("Briefing"), Notepad("Notepad"), Tracks("Tracks"), Points("Points"), Downloads("Downloads"), Tools("Tools"), Settings("Settings"),
}

/** A recorded track being replayed on the map. */
data class PlaybackState(
    val name: String,
    val player: io.github.coder747_8i.flightplan.data.TrackPlayer,
    val posMs: Long = 0,
    val playing: Boolean = false,
    val speed: Int = 10,
    val follow: Boolean = true,
)

/** The flying picture the UI draws, updated about four times a second. */
data class Situation(
    val own: Ownship? = null,
    val traffic: List<Placed> = emptyList(),
    val nav: Navigator.Numbers? = null,
    val stratux: Boolean = false,
    val stratuxGps: Boolean = false,
    val demo: Boolean = false,
    /** bumps whenever the route or active leg changes, so the map redraws it */
    val routeRev: Int = 0,
)

class FlightModel(app: Application) : AndroidViewModel(app) {
    val server = Server(app)
    val prefs = Prefs(app)
    val files = Files(app)
    private val gps = PhoneGps(app)
    private val stratux = StratuxLink(viewModelScope)
    private val demo = Demo(viewModelScope, stratux)
    private val voice = TrafficVoice(app)
    val nav = Navigator()
    val downloads = io.github.coder747_8i.flightplan.data.Downloads(app, server, files, prefs, viewModelScope)
    val sections = io.github.coder747_8i.flightplan.data.Sections(app, server, files, downloads, prefs, viewModelScope)
    val tracks = io.github.coder747_8i.flightplan.data.Tracks(app)
    val userPoints = io.github.coder747_8i.flightplan.data.UserPoints(files).also { up -> up.onChange = { syncPoints() } }
    val wx = io.github.coder747_8i.flightplan.wx.WeatherSource(server, files, viewModelScope)

    val signedIn = MutableStateFlow(server.signedIn)
    val plans = MutableStateFlow<List<Plan>>(emptyList())
    val airports = MutableStateFlow<Airports?>(null)
    val message = MutableStateFlow<String?>(null)
    val syncing = MutableStateFlow(false)
    val tab = MutableStateFlow<Tab?>(null)
    val routeView = MutableStateFlow(false)
    val selectedAirport = MutableStateFlow<Airport?>(null)
    /** full-screen pages: a weather station, an airport */
    val stationPage = MutableStateFlow<String?>(null)
    val airportPage = MutableStateFlow<String?>(null)
    val plate = MutableStateFlow<io.github.coder747_8i.flightplan.ui.PlateRef?>(null)

    val night = MutableStateFlow(prefs.night)
    val declutter = MutableStateFlow(prefs.declutter)
    val trackUp = MutableStateFlow(prefs.trackUp)
    val follow = MutableStateFlow(true)
    val layers = MutableStateFlow(Prefs.DEFAULT_LAYERS.mapValues { (k, d) -> prefs.layer(k, d) })
    val trafficOptions = MutableStateFlow(prefs.traffic)
    val baseMap = MutableStateFlow(prefs.baseMap)
    val homeBase = MutableStateFlow(prefs.homeBase)
    val rawWx = MutableStateFlow(prefs.rawWx)
    val shading = MutableStateFlow(prefs.airspaceShading)
    val sheetFull = MutableStateFlow(prefs.sheetFull)
    val numbersToDest = MutableStateFlow(prefs.numbersToDest)
    val ownshipScale = MutableStateFlow(prefs.ownshipScale)
    val trackAuto = MutableStateFlow(prefs.trackAuto)
    /** a track being replayed, or null */
    val playback = MutableStateFlow<PlaybackState?>(null)
    /** a new point being made (long press on the map, or "here"); the Points tab edits it */
    val draftPoint = MutableStateFlow<io.github.coder747_8i.flightplan.data.UserPoint?>(null)
    /** the map's visible box and center, filled in by the map */
    var mapArea: (() -> io.github.coder747_8i.flightplan.data.Area?)? = null
    /** a request for the map to fly to a place: (lat, lon, zoom) */
    val flyTo = MutableStateFlow<Triple<Double, Double, Double>?>(null)
    /** measuring: the points tapped so far, or null when the ruler is off */
    val measure = MutableStateFlow<List<Pair<Double, Double>>?>(null)
    /** drawing a landing strip with the S Pen: the runways drawn so far, or null when drawing is off */
    val drawRunways = MutableStateFlow<List<io.github.coder747_8i.flightplan.data.UserRunway>?>(null)
    /** the stroke being drawn right now (lat, lon pairs) */
    val drawLive = MutableStateFlow<List<Pair<Double, Double>>>(emptyList())
    private var drawBase: io.github.coder747_8i.flightplan.data.UserPoint? = null
    private var drawPrevMap: String? = null
    /** the vertical profile of the active route, its docked strip, and full screen */
    val profile = MutableStateFlow<ProfileData?>(null)
    val profileShown = MutableStateFlow(prefs.profileShown)
    val profileFull = MutableStateFlow(false)
    /** the active plan's cruise altitude, ft MSL */
    var cruiseFt: Int? = null; private set
    private var profileKey = ""

    private val _sit = MutableStateFlow(Situation())
    val situation: StateFlow<Situation> = _sit
    private var routeRev = 0

    init {
        loadCache()
        stratux.start()
        wx.follow { stratux.senderHost }
        viewModelScope.launch { loop() }
        viewModelScope.launch { playLoop() }
        if (signedIn.value) sync()
    }

    // ---- data ----------------------------------------------------------------

    private fun loadCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val ser = ListSerializer(Plan.serializer())
            val server = files.read("plans.json")?.let { runCatching { this@FlightModel.server.json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()
            val local = files.read("local-plans.json")?.let { runCatching { this@FlightModel.server.json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()
            plans.value = local + server
            files.read("airports.json")?.let { airports.value = runCatching { Airports.parse(it) }.getOrNull() }
            withContext(Dispatchers.Main) {
                prefs.activePlanId?.let { id -> plans.value.firstOrNull { it.id == id }?.let { fly(it, remember = false) } }
            }
        }
    }

    /** Pull plans and the airport list from the server; keep the cached copies if offline. */
    private var pointsBusy = false
    private var pointsAgain = false
    /** Send the phone's own waypoints and strips to the server and take back what the web changed. */
    fun syncPoints() {
        if (pointsBusy) { pointsAgain = true; return }
        pointsBusy = true
        viewModelScope.launch {
            try {
                do {
                    pointsAgain = false
                    val merged = server.syncPoints(userPoints.toJson())
                    userPoints.replaceWith(merged)
                } while (pointsAgain)
            } catch (_: Exception) { /* offline: the next change or refresh tries again */ }
            pointsBusy = false
        }
    }

    fun sync() {
        if (syncing.value) return
        syncing.value = true
        syncPoints()
        viewModelScope.launch {
            try {
                val list = server.plans()
                val ser = ListSerializer(Plan.serializer())
                withContext(Dispatchers.IO) { files.write("plans.json", server.json.encodeToString(ser, list)) }
                plans.value = plans.value.filter { it.local } + list
                if (airports.value == null || airports.value!!.all.isEmpty() || System.currentTimeMillis() - lastAirportSync() > 7 * 86_400_000L) {
                    val raw = server.airportsRaw()
                    val parsed = withContext(Dispatchers.Default) { Airports.parse(raw) }
                    withContext(Dispatchers.IO) { files.write("airports.json", raw) }
                    airports.value = parsed
                    prefsRaw().edit().putLong("airportSync", System.currentTimeMillis()).apply()
                }
                runCatching { downloads.refreshLive(force = false) }
                runCatching { downloads.checkPack() }
            } catch (e: SignInRequired) {
                server.forgetSession()
                signedIn.value = false
            } catch (e: Exception) {
                message.value = "Offline: showing the routes saved on this phone"
            } finally {
                syncing.value = false
            }
        }
    }

    private fun prefsRaw() = getApplication<Application>().getSharedPreferences("app", 0)
    private fun lastAirportSync() = prefsRaw().getLong("airportSync", 0)

    suspend fun signIn(origin: String, name: String, password: String) {
        server.origin = origin
        server.signIn(name, password)
        signedIn.value = true
        sync()
    }

    fun signOut() {
        viewModelScope.launch {
            server.signOut()
            signedIn.value = false
        }
    }

    fun importFpl(uri: Uri) {
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { Fpl.parse(it) }
                }
                if (parsed.waypoints.size < 2) throw IllegalArgumentException("That file has no route in it")
                val plan = Plan(
                    id = "fpl-" + System.currentTimeMillis(), name = parsed.name,
                    route = RouteBody(parsed.waypoints), routeText = parsed.waypoints.joinToString(" ") { it.id }, local = true,
                )
                val local = plans.value.filter { it.local } + plan
                withContext(Dispatchers.IO) { files.write("local-plans.json", server.json.encodeToString(ListSerializer(Plan.serializer()), local)) }
                plans.value = local + plans.value.filter { !it.local }
                message.value = "Imported ${plan.name}"
            } catch (e: Exception) {
                message.value = "Couldn't read that flight plan: ${e.message}"
            }
        }
    }

    fun deleteLocal(plan: Plan) {
        val local = plans.value.filter { it.local && it.id != plan.id }
        plans.value = local + plans.value.filter { !it.local }
        viewModelScope.launch(Dispatchers.IO) { files.write("local-plans.json", server.json.encodeToString(ListSerializer(Plan.serializer()), local)) }
    }

    // ---- flying ---------------------------------------------------------------

    fun fly(plan: Plan, remember: Boolean = true) {
        val o = _sit.value.own
        nav.activate(plan.name, plan.route.waypoints, o?.lat, o?.lon)
        cruiseFt = plan.route.cruise
        if (remember) prefs.activePlanId = plan.id
        routeChanged()
    }

    fun stopRoute() {
        nav.clear()
        prefs.activePlanId = null
        routeChanged()
    }

    fun directTo(a: Airport) = directTo(Waypoint(kind = "airport", id = a.id, name = a.name, lat = a.lat, lon = a.lon, uid = "d"))

    fun directTo(wp: Waypoint) {
        val o = _sit.value.own ?: run { message.value = "No position yet: Direct-To needs GPS"; return }
        nav.directTo(wp, o.lat, o.lon)
        follow.value = true
        routeChanged()
    }

    fun activateLeg(i: Int) { nav.activateLeg(i); routeChanged() }

    private fun routeChanged() {
        routeRev++
        _sit.value = _sit.value.copy(routeRev = routeRev)
        loadProfile()
    }

    /** Fetch the profile for the path being flown, or read the copy saved on the phone. */
    private fun loadProfile() {
        val path = nav.profilePath()
        val key = path.joinToString("|") { "%.4f,%.4f".format(it.lat, it.lon) }
        if (key == profileKey) return
        profileKey = key
        profile.value = null
        if (path.size < 2) return
        val name = "profile-%08x.json".format(key.hashCode())
        viewModelScope.launch {
            val raw = withContext(Dispatchers.IO) { files.read(name) } ?: runCatching {
                var total = 0.0
                for (i in 1 until path.size) total += io.github.coder747_8i.flightplan.nav.Geo.distanceNm(path[i - 1].lat, path[i - 1].lon, path[i].lat, path[i].lon)
                server.profileRaw(path.map { it.lat to it.lon }, (total / 800).coerceIn(0.25, 2.0)).also { r -> withContext(Dispatchers.IO) { files.write(name, r) } }
            }.getOrNull()
            if (key == profileKey) profile.value = raw?.let { runCatching { ProfileData.parse(it) }.getOrNull() }
        }
    }

    /**
     * Fit a plate to the map, once; the answer (or "none") is saved beside the PDF. Airport
     * diagrams use their lat/lon ticks; approaches match their fixes, looked up on the server.
     */
    suspend fun plateFit(ctx: android.content.Context, pdf: java.io.File, p: io.github.coder747_8i.flightplan.ui.PlateRef): io.github.coder747_8i.flightplan.plates.PlateFit? {
        val saved = java.io.File(pdf.path + ".fit")
        if (saved.exists()) return io.github.coder747_8i.flightplan.plates.PlateFit.decode(saved.readText())
        val P = io.github.coder747_8i.flightplan.plates.Plates
        val (words, w, h) = runCatching { P.words(ctx, pdf) }.getOrNull() ?: return null.also { saved.writeText("none") }
        var fit = P.gridFit(words, w, h)
        if (fit == null && p.code == "IAP") {
            val apt = airports.value?.find(p.airport)
            if (apt != null) {
                val names = P.candidates(words, h).map { it.text }.distinct()
                val pos = runCatching { server.resolve(names) }.getOrNull() ?: return null // try again next time
                fit = P.fixFit(words, pos, apt.lat, apt.lon, w, h)
            }
        }
        saved.writeText(fit?.encode() ?: "none")
        return fit
    }

    fun setProfileShown(v: Boolean) { profileShown.value = v; prefs.profileShown = v; if (!v) profileFull.value = false }

    fun setDemo(on: Boolean) {
        if (on) {
            val o = _sit.value.own
            demo.start(nav.route, o?.lat ?: 33.6229, o?.lon ?: -111.9105)
            // the pretend Stratux also "receives" ADS-B weather: today's real reports along the route
            viewModelScope.launch {
                val pts = nav.route.ifEmpty { listOf(Waypoint(id = "here", lat = o?.lat ?: 33.6229, lon = o?.lon ?: -111.9105)) }
                val mid = pts[pts.size / 2]
                for (s in wx.metarsNear(mid.lat, mid.lon, 1.2)) s.metar?.let { m ->
                    wx.handle("""{"Type":"METAR","Location":"${s.id}","Time":"","Data":"${m.raw.removePrefix("METAR ").removePrefix("SPECI ")}"}""")
                }
            }
        } else demo.stop()
    }

    /** The airports at the ends of the active route, and its fuel stops, for weather and the briefing. */
    fun routeEnds(): List<String> {
        val r = nav.route
        if (r.isEmpty()) return emptyList()
        return (listOf(r.first()) + r.filter { it.fuelStop } + listOf(r.last())).filter { it.kind == "airport" || it.id.length in 3..4 }.map { airports.value?.find(it.id)?.id ?: it.id }.distinct()
    }

    fun startGps() = gps.start()

    private suspend fun loop() {
        while (viewModelScope.isActive) {
            val st = stratux.state.value
            val now = System.currentTimeMillis()
            val sr = st.ownship
            val own = if (st.gpsValid && sr != null) {
                Ownship(sr.lat, sr.lon, sr.altitudeFt, (sr.speedKt ?: 0).toDouble(), sr.track, if (demo.running) "Demo" else "Stratux", st.ownshipMs)
            } else gps.fix.value?.takeIf { now - it.time < 10_000 }?.let { l ->
                Ownship(
                    l.latitude, l.longitude, if (l.hasAltitude()) (l.altitude * 3.28084).toInt() else null,
                    if (l.hasSpeed()) l.speed * 1.94384 else 0.0,
                    if (l.hasBearing()) l.bearing.toDouble() else (_sit.value.own?.track ?: 0.0), "Phone GPS", l.time,
                )
            }
            val opts = trafficOptions.value
            val placed = if (own != null) st.traffic.map { TrafficLogic.place(own, it) }.filter { p ->
                if (opts.hideGround && !p.t.airborne) return@filter false
                val r = p.relAltFt ?: return@filter true
                when (opts.band) {
                    0 -> r in -2700..2700
                    1 -> r in -2700..9000
                    2 -> r in -9000..2700
                    else -> true
                }
            } else emptyList()
            if (own != null) tracks.update(own, trackAuto.value)
            if (own != null) {
                val before = nav.toIndex
                nav.update(own.lat, own.lon)
                if (nav.toIndex != before) routeRev++
            }
            voice.update(placed, opts.voiceProximateNm, opts.voice)
            _sit.value = Situation(
                own = own, traffic = placed,
                nav = if (own != null && nav.active) nav.numbers(own.lat, own.lon, own.gsKt) else null,
                stratux = st.connected, stratuxGps = st.gpsValid, demo = demo.running, routeRev = routeRev,
            )
            delay(250)
        }
    }

    // ---- settings ------------------------------------------------------------

    fun setBaseMap(v: String) { baseMap.value = v; prefs.baseMap = v }
    fun setHomeBase(v: String) { prefs.homeBase = v; homeBase.value = prefs.homeBase }
    fun setRawWx(v: Boolean) { rawWx.value = v; prefs.rawWx = v }
    fun setShading(v: Boolean) { shading.value = v; prefs.airspaceShading = v }
    fun setSheetFull(v: Boolean) { sheetFull.value = v; prefs.sheetFull = v }
    fun setNumbersToDest(v: Boolean) { numbersToDest.value = v; prefs.numbersToDest = v }
    fun openTab(t: Tab) { tab.value = t; prefs.lastTab = t.name; selectedAirport.value = null }
    fun openMenu() = openTab(Tab.entries.firstOrNull { it.name == prefs.lastTab } ?: Tab.Routes)
    fun startMeasure() { measure.value = emptyList(); tab.value = null }
    fun addMeasurePoint(lat: Double, lon: Double) { measure.value = (measure.value ?: emptyList()) + (lat to lon) }

    fun setOwnshipScale(v: Float) { ownshipScale.value = v; prefs.ownshipScale = v }
    fun setTrackAuto(v: Boolean) { trackAuto.value = v; prefs.trackAuto = v }

    // ---- breadcrumbs ------------------------------------------------------------------

    fun startRecording() = tracks.start()
    fun stopRecording() {
        val m = tracks.stop()
        message.value = if (m != null) "Saved ${m.name}" else "That track was too short to keep"
        if (m != null && signedIn.value) pushTrack(m.id, quiet = true)
    }

    /** Send a saved track to the server as GPX. */
    fun pushTrack(id: String, quiet: Boolean = false) {
        val m = tracks.saved.value.firstOrNull { it.id == id } ?: return
        val gpx = tracks.gpx(id) ?: return
        viewModelScope.launch {
            try {
                server.pushTrack(m, gpx)
                tracks.markPushed(id)
                if (!quiet) message.value = "Sent ${m.name} to the server"
            } catch (e: SignInRequired) { server.forgetSession(); signedIn.value = false
            } catch (e: Exception) { if (!quiet) message.value = "Couldn't send it: ${e.message}" }
        }
    }

    /** Tracks on the server that aren't on this phone yet. */
    suspend fun serverTracks() = server.tracks().filter { s -> tracks.saved.value.none { it.id == s.id } }

    fun pullTrack(m: io.github.coder747_8i.flightplan.data.TrackMeta) {
        viewModelScope.launch {
            try {
                val text = server.pullTrack(m.id)
                tracks.addFromText(m.id, m.name, text, pushed = true)
                message.value = "Got ${m.name}"
            } catch (e: Exception) { message.value = "Couldn't get it: ${e.message}" }
        }
    }

    fun deleteTrack(id: String, fromServer: Boolean) {
        if (playback.value?.name == tracks.saved.value.firstOrNull { it.id == id }?.name) playback.value = null
        tracks.delete(id)
        if (fromServer) viewModelScope.launch { runCatching { server.deleteTrack(id) } }
    }

    /** Import a GPX, KML (FltPlan Go, Google Earth), CSV or JSON file of positions. */
    fun importTrack(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) } }
                val file = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.').orEmpty()
                val (n, _) = io.github.coder747_8i.flightplan.data.Gpx.parseAny(text)
                val name = if (n == "Track" || n.isBlank()) file.ifBlank { "Imported track" } else n
                val m = withContext(Dispatchers.Default) { tracks.addFromText("t-" + System.currentTimeMillis(), name, text, pushed = false) }
                    ?: throw IllegalArgumentException("no positions in that file")
                message.value = "Imported ${m.name} (${m.points} points)"
                play(m.id)
            } catch (e: Exception) { message.value = "Couldn't read that track: ${e.message}" }
        }
    }

    // ---- replay -------------------------------------------------------------------------

    fun play(id: String) {
        val m = tracks.saved.value.firstOrNull { it.id == id } ?: return
        val pts = tracks.read(id)
        if (pts.size < 2) { message.value = "That track has no points"; return }
        val pl = io.github.coder747_8i.flightplan.data.TrackPlayer(pts)
        playback.value = PlaybackState(m.name, pl, 0, playing = true)
        follow.value = false
        tab.value = null
        pl.at(0)?.let { flyTo.value = Triple(it.lat, it.lon, 11.0) }
    }

    fun playbackUpdate(f: (PlaybackState) -> PlaybackState) { playback.value = playback.value?.let(f) }

    private suspend fun playLoop() {
        var last = System.currentTimeMillis()
        while (viewModelScope.isActive) {
            val now = System.currentTimeMillis()
            val pb = playback.value
            if (pb != null && pb.playing) {
                val next = pb.posMs + (now - last) * pb.speed
                playback.value = if (next >= pb.player.durationMs) pb.copy(posMs = pb.player.durationMs, playing = false) else pb.copy(posMs = next)
            }
            last = now
            delay(100)
        }
    }

    // ---- my waypoints and strips ------------------------------------------------------

    fun newPointHere(strip: Boolean) {
        val o = _sit.value.own
        val c = o?.let { it.lat to it.lon } ?: mapArea?.invoke()?.let { it.centerLat to it.centerLon }
        if (c == null) { message.value = "No position yet"; return }
        draftPoint.value = io.github.coder747_8i.flightplan.data.UserPoint("u-" + System.currentTimeMillis(), "", if (strip) "strip" else "waypoint", c.first, c.second,
            headingDeg = if (strip) o?.track?.toInt()?.let { (it + 360) % 360 } else null)
    }

    /** Draw a strip on the satellite map with the S Pen: one stroke per runway. [base] is a strip being edited, which keeps its runways and gets the new ones added. */
    fun startDrawStrip(base: io.github.coder747_8i.flightplan.data.UserPoint? = null) {
        drawBase = base
        drawRunways.value = base?.allRunways.orEmpty()
        drawLive.value = emptyList()
        if (baseMap.value != "sat") { drawPrevMap = baseMap.value; setBaseMap("sat") }
        tab.value = null; selectedAirport.value = null; measure.value = null
        val c = base?.let { it.lat to it.lon } ?: _sit.value.own?.let { it.lat to it.lon }
        if (c != null) flyTo.value = Triple(c.first, c.second, 15.0)
        message.value = "Draw each runway with the S Pen, end to end. Fingers still move the map."
    }

    /** A stroke ended: its two ends make a runway. */
    fun addDrawnRunway(aLat: Double, aLon: Double, bLat: Double, bLon: Double) {
        val r = io.github.coder747_8i.flightplan.data.UserRunway.fromStroke(aLat, aLon, bLat, bLon) ?: return
        drawRunways.value = drawRunways.value?.plus(r)
    }

    private fun endDraw() {
        drawRunways.value = null; drawLive.value = emptyList(); drawBase = null
        drawPrevMap?.let { setBaseMap(it) }; drawPrevMap = null
    }

    fun cancelDrawStrip() {
        val base = drawBase
        endDraw()
        if (base != null) { draftPoint.value = base; openTab(Tab.Points) }
    }

    /** Done drawing: the strip opens in the editor to be named and saved. */
    fun finishDrawStrip() {
        val rs = drawRunways.value.orEmpty()
        val base = drawBase
        endDraw()
        if (rs.isEmpty()) { if (base != null) { draftPoint.value = base; openTab(Tab.Points) }; return }
        val cLat = rs.map { it.lat }.average(); val cLon = rs.map { it.lon }.average()
        val first = rs.first()
        val p = (base ?: io.github.coder747_8i.flightplan.data.UserPoint("u-" + System.currentTimeMillis(), "", "strip", cLat, cLon)).copy(
            kind = "strip", lat = cLat, lon = cLon, runways = rs, headingDeg = first.headingDeg, lengthFt = first.lengthFt, widthFt = first.widthFt,
        )
        draftPoint.value = p
        openTab(Tab.Points)
    }

    fun dropPoint(lat: Double, lon: Double) {
        draftPoint.value = io.github.coder747_8i.flightplan.data.UserPoint("u-" + System.currentTimeMillis(), "", "waypoint", lat, lon)
        openTab(Tab.Points)
    }

    fun toggleNight() { night.value = !night.value; prefs.night = night.value }
    fun cycleDeclutter() { declutter.value = (declutter.value + 1) % 4; prefs.declutter = declutter.value }
    fun toggleTrackUp() { trackUp.value = !trackUp.value; prefs.trackUp = trackUp.value }
    fun setLayer(k: String, on: Boolean) { prefs.setLayer(k, on); layers.value = layers.value + (k to on) }
    fun setTrafficOptions(o: TrafficOptions) { trafficOptions.value = o; prefs.traffic = o }

    override fun onCleared() {
        stratux.stop(); demo.stop(); gps.stop(); voice.shutdown()
    }
}
