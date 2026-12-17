package io.github.coder747_8i.flightplan.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.Situation
import io.github.coder747_8i.flightplan.data.Prefs
import io.github.coder747_8i.flightplan.data.TrafficOptions
import io.github.coder747_8i.flightplan.data.Area
import io.github.coder747_8i.flightplan.nav.Geo
import io.github.coder747_8i.flightplan.traffic.Threat
import io.github.coder747_8i.flightplan.traffic.TrafficLogic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as PF
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val SRC_ROUTE = "fp-route"
private const val SRC_POINTS = "fp-route-points"
private const val SRC_OWN = "fp-own"
private const val SRC_TRACK = "fp-track"
private const val SRC_TFC = "fp-traffic"
private const val SRC_MEASURE = "fp-measure"
private const val SRC_MEASURE_LBL = "fp-measure-labels"
private const val SRC_TFR = "fp-tfr"
private const val SRC_SIGMET = "fp-sigmet"
private const val SRC_CRUMBS = "fp-crumbs"
private const val SRC_USER = "fp-user"
private const val SRC_DRAW = "fp-draw"
private const val SRC_USER_LINES = "fp-user-lines"
private const val SRC_PB_LINE = "fp-pb-line"
private const val SRC_PB_DONE = "fp-pb-done"
private const val SRC_PB_POS = "fp-pb-pos"

/** Airspace shading: the wide translucent bands and fills. Off by default; outlines stay. */
private val SHADING = listOf("as-B-fill", "as-C-fill", "as-r-fill", "as-r-hatch", "as-moa-fill", "as-wa-fill")
/**
 * Airspace altitudes always show with their airspace (owner's request: you must be able to tell
 * whether you're in or out). Each label layer follows the class it labels, not a separate
 * toggle, and appears from further out than on the web.
 */
private val LABEL_FOLLOWS = mapOf(
    "as-labels-bc" to listOf("classB", "classC"), "as-labels-d" to listOf("classD"), "as-labels-e" to listOf("classE"),
    "as-labels-r" to listOf("restricted"), "as-labels-moa" to listOf("moa"), "as-labels-wa" to listOf("warningAlert"),
    "as-e-floor" to listOf("classE"), "as-e-sfc" to listOf("classE"),
)
private val LABEL_MINZOOM = mapOf("as-labels-bc" to 6f, "as-labels-r" to 6f, "as-labels-moa" to 6f, "as-labels-wa" to 6f, "as-labels-d" to 7f, "as-labels-e" to 7.5f)

/** Class E floor vignettes: drawn as thin lines when shading is off, so the boundary stays */
private val VIGNETTES = listOf("as-E5-fade", "as-E5-msl")

/** Which style layers each layer group drives (web/src/lib/chart/style.ts LAYER_GROUPS). */
private fun layerGroups(ctx: Context): Map<String, List<String>> =
    Json.parseToJsonElement(ctx.assets.open("layer-groups.json").bufferedReader().readText()).jsonObject
        .mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } }

/** The moving map. Lives as long as the screen; the model drives everything on it. */
@Composable
fun ChartMap(model: FlightModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val night by model.night.collectAsState()
    val layers by model.layers.collectAsState()
    val declutter by model.declutter.collectAsState()
    val sit by model.situation.collectAsState()
    val follow by model.follow.collectAsState()
    val trackUp by model.trackUp.collectAsState()
    val tOpts by model.trafficOptions.collectAsState()
    val baseMap by model.baseMap.collectAsState()
    val shading by model.shading.collectAsState()
    val measure by model.measure.collectAsState()
    val drawn by model.drawRunways.collectAsState()
    val drawLive by model.drawLive.collectAsState()
    val home by model.homeBase.collectAsState()
    val localRev by model.downloads.localRev.collectAsState()
    val liveRev by model.downloads.liveRev.collectAsState()
    val userPts by model.userPoints.all.collectAsState()
    val crumbRev by model.tracks.trailRev.collectAsState()
    val ownScale by model.ownshipScale.collectAsState()
    val pb by model.playback.collectAsState()
    val flyTo by model.flyTo.collectAsState()

    val holder = remember { MapHolder() }
    val mapView = remember {
        MapLibre.getInstance(ctx)
        // tiles come from the user's server and need the session cookie
        HttpRequestUtil.setOkHttpClient(model.server.http)
        MapView(ctx).also { it.onCreate(null) }
    }
    val groups = remember { layerGroups(ctx) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        mapView.getMapAsync { map ->
            holder.map = map
            // the orientation button shows north; the corners belong to the outlined controls
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isAttributionEnabled = true
            map.uiSettings.attributionGravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
            map.uiSettings.setAttributionMargins(0, 0, 12, 12)
            map.uiSettings.isLogoEnabled = false
            map.uiSettings.isRotateGesturesEnabled = true
            map.uiSettings.isTiltGesturesEnabled = false
            map.cameraPosition = CameraPosition.Builder().target(LatLng(39.5, -98.35)).zoom(4.0).build()
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    model.follow.value = false
                    model.playbackUpdate { it.copy(follow = false) }
                }
            }
            model.mapArea = {
                val b = map.projection.visibleRegion.latLngBounds
                Area(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
            }
            map.addOnMapLongClickListener { ll ->
                if (model.measure.value != null || model.drawRunways.value != null) return@addOnMapLongClickListener false
                model.dropPoint(ll.latitude, ll.longitude)
                true
            }
            map.addOnMapClickListener { ll ->
                if (model.drawRunways.value != null) return@addOnMapClickListener true
                if (model.measure.value != null) {
                    model.addMeasurePoint(ll.latitude, ll.longitude)
                    return@addOnMapClickListener true
                }
                val pt = map.projection.toScreenLocation(ll)
                val box = android.graphics.RectF(pt.x - 30, pt.y - 30, pt.x + 30, pt.y + 30)
                map.queryRenderedFeatures(box, "fp-user-pts").firstOrNull()?.getStringProperty("id")?.let { id ->
                    model.userPoints.find(id)?.let { model.draftPoint.value = it; model.openTab(io.github.coder747_8i.flightplan.Tab.Points); return@addOnMapClickListener true }
                }
                val f = map.queryRenderedFeatures(box, "apt-public", "apt-private", "apt-heli").firstOrNull()
                val id = f?.getStringProperty("icao")?.takeIf { it.isNotEmpty() } ?: f?.getStringProperty("id")
                val apt = id?.let { model.airports.value?.find(it) }
                model.selectedAirport.value = apt
                apt != null
            }
            // S Pen drawing: while a strip is being drawn the stylus draws and fingers still move the map
            mapView.setOnTouchListener { _, e ->
                if (model.drawRunways.value == null || e.getToolType(0) != android.view.MotionEvent.TOOL_TYPE_STYLUS) return@setOnTouchListener false
                fun at(x: Float, y: Float) = map.projection.fromScreenLocation(android.graphics.PointF(x, y)).let { it.latitude to it.longitude }
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> model.drawLive.value = listOf(at(e.x, e.y))
                    android.view.MotionEvent.ACTION_MOVE -> {
                        // the pen reports several samples per frame: keep them all so the line follows it closely
                        val pts = ArrayList(model.drawLive.value)
                        for (i in 0 until e.historySize) pts.add(at(e.getHistoricalX(i), e.getHistoricalY(i)))
                        pts.add(at(e.x, e.y))
                        model.drawLive.value = pts
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        val pts = model.drawLive.value + at(e.x, e.y)
                        model.drawLive.value = emptyList()
                        if (pts.size >= 2) model.addDrawnRunway(pts.first().first, pts.first().second, pts.last().first, pts.last().second)
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> model.drawLive.value = emptyList()
                }
                true
            }
            holder.ready.value = true
        }
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onDestroy()
        }
    }

    val ready by holder.ready
    // (re)load the style when the theme or server changes
    LaunchedEffect(ready, night, baseMap, model.server.origin, shading, home, localRev) {
        val map = holder.map ?: return@LaunchedEffect
        holder.style = null
        map.setStyle(Style.Builder().fromJson(Styles.load(ctx, baseMap, night, model.server.origin) { model.downloads.localPath(it) })) { style ->
            val pal = Palette.load(ctx, night)
            Icons(ctx.resources.displayMetrics.density, ctx.resources.displayMetrics.densityDpi).register(style, pal)
            addOverlays(style, pal, phoneTweaks = baseMap != "web")
            homeBaseAsPublic(style, home)
            holder.style = style
            holder.styleRev.value++
        }
    }

    val styleRev by holder.styleRev
    LaunchedEffect(styleRev, layers, declutter, shading, baseMap) {
        val style = holder.style ?: return@LaunchedEffect
        val hidden = Prefs.hiddenBy(declutter)
        // a style layer listed in several groups shows only when all of them are on
        val on = HashMap<String, Boolean>()
        for ((g, ids) in groups) for (id in ids) on[id] = (on[id] ?: true) && (layers[g] ?: true) && g !in hidden
        for ((id, v) in on) style.getLayer(id)?.setProperties(PF.visibility(if (v) Property.VISIBLE else Property.NONE))
        val web = baseMap == "web"
        if (!web) for ((id, classes) in LABEL_FOLLOWS) {
            val show = classes.any { (layers[it] ?: true) && it !in hidden }
            style.getLayer(id)?.setProperties(PF.visibility(if (show) Property.VISIBLE else Property.NONE))
        }
        if (!shading && !web) {
            for (id in SHADING) style.getLayer(id)?.setProperties(PF.visibility(Property.NONE))
            for (id in VIGNETTES) style.getLayer(id)?.setProperties(
                PF.lineWidth(1.3f), PF.lineBlur(0f), PF.lineOffset(0f), PF.lineOpacity(0.7f), PF.lineDasharray(arrayOf(5f, 3f)),
            )
        }
        // DCLTR-3 leaves only the flight plan: water and labels off too
        for (id in listOf("water", "waterway", "water-label")) style.getLayer(id)?.setProperties(PF.visibility(if (declutter >= 3) Property.NONE else Property.VISIBLE))
    }

    LaunchedEffect(styleRev, sit.routeRev) {
        val style = holder.style ?: return@LaunchedEffect
        drawRoute(style, model)
    }

    LaunchedEffect(styleRev, sit, tOpts) {
        val style = holder.style ?: return@LaunchedEffect
        drawOwnAndTraffic(style, sit, tOpts)
    }

    LaunchedEffect(styleRev, drawn, drawLive) {
        val style = holder.style ?: return@LaunchedEffect
        drawStripSketch(style, drawn.orEmpty(), drawLive)
    }

    LaunchedEffect(styleRev, measure, sit.own?.gsKt) {
        val style = holder.style ?: return@LaunchedEffect
        drawMeasure(style, measure.orEmpty(), sit.own?.gsKt)
    }

    LaunchedEffect(styleRev, liveRev) {
        val style = holder.style ?: return@LaunchedEffect
        (style.getSource(SRC_TFR) as? GeoJsonSource)?.setGeoJson(model.downloads.tfrJson)
        (style.getSource(SRC_SIGMET) as? GeoJsonSource)?.setGeoJson(model.downloads.sigmetJson)
    }

    LaunchedEffect(styleRev, layers) {
        val style = holder.style ?: return@LaunchedEffect
        fun vis(ids: List<String>, on: Boolean) { for (id in ids) style.getLayer(id)?.setProperties(PF.visibility(if (on) Property.VISIBLE else Property.NONE)) }
        vis(listOf("fp-tfr-fill", "fp-tfr-line", "fp-tfr-label"), layers["tfr"] ?: true)
        vis(listOf("fp-sigmet-fill", "fp-sigmet-line", "fp-sigmet-label"), layers["sigmet"] ?: true)
        vis(listOf("fp-user-pts", "fp-user-strip", "fp-user-strip-casing"), layers["userPoints"] ?: true)
    }

    LaunchedEffect(styleRev, ownScale) {
        val style = holder.style ?: return@LaunchedEffect
        for (id in listOf("fp-own", "fp-pb-marker")) style.getLayer(id)?.setProperties(PF.iconSize(ownScale * 0.5f))
    }

    LaunchedEffect(styleRev, userPts) {
        val style = holder.style ?: return@LaunchedEffect
        drawUserPoints(style, userPts)
    }

    LaunchedEffect(styleRev, crumbRev) {
        val style = holder.style ?: return@LaunchedEffect
        val t = model.tracks.trail
        val f = if (t.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(t.map { Point.fromLngLat(it.lon, it.lat) }))) else emptyList()
        (style.getSource(SRC_CRUMBS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(f))
    }

    // the whole replayed track, drawn once
    LaunchedEffect(styleRev, pb?.player) {
        val style = holder.style ?: return@LaunchedEffect
        val c = pb?.player?.crumbs.orEmpty()
        val f = if (c.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(c.map { Point.fromLngLat(it.lon, it.lat) }))) else emptyList()
        (style.getSource(SRC_PB_LINE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(f))
    }

    // the replay's position: the flown part of the line and the airplane
    LaunchedEffect(styleRev, pb?.posMs, pb?.player) {
        val style = holder.style ?: return@LaunchedEffect
        val st = pb
        val fix = st?.player?.at(st.posMs)
        if (st == null || fix == null) {
            (style.getSource(SRC_PB_DONE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            (style.getSource(SRC_PB_POS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            return@LaunchedEffect
        }
        val done = st.player.upTo(st.posMs)
        (style.getSource(SRC_PB_DONE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(
            if (done.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(done.map { Point.fromLngLat(it.second, it.first) }))) else emptyList(),
        ))
        val tag = listOfNotNull(fix.altFt?.let { "%,d ft".format(it) }, fix.gsKt?.let { "${it.toInt()} kt" }).joinToString("  ")
        (style.getSource(SRC_PB_POS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(listOf(
            Feature.fromGeometry(Point.fromLngLat(fix.lon, fix.lat)).also { it.addNumberProperty("rot", fix.track); it.addStringProperty("tag", tag) },
        )))
        if (st.follow) holder.map?.moveCamera(CameraUpdateFactory.newLatLng(LatLng(fix.lat, fix.lon)))
    }

    LaunchedEffect(flyTo) {
        val f = flyTo ?: return@LaunchedEffect
        holder.map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.first, f.second), f.third), 700)
        model.flyTo.value = null
    }

    LaunchedEffect(sit.own, follow, trackUp, ready) {
        val map = holder.map ?: return@LaunchedEffect
        val o = sit.own ?: return@LaunchedEffect
        if (!follow) return@LaunchedEffect
        val h = mapView.height.toDouble()
        val first = !holder.centered
        holder.centered = true
        val pos = CameraPosition.Builder()
            .target(LatLng(o.lat, o.lon))
            .bearing(if (trackUp) o.track else 0.0)
            // track up: put the airplane low on the screen to see further ahead
            .padding(0.0, if (trackUp) h * 0.35 else 0.0, 0.0, 0.0)
            .apply { if (first) zoom(9.0) }
            .build()
        map.easeCamera(CameraUpdateFactory.newCameraPosition(pos), if (first) 1 else 450)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private class MapHolder {
    var map: MapLibreMap? = null
    var style: Style? = null
    var centered = false
    val ready = mutableStateOf(false)
    val styleRev = mutableStateOf(0)
}

/**
 * The route, ownship, traffic and ruler on top of the chart. [phoneTweaks] adds the phone's
 * airspace-label changes; the "web" base map leaves the web app's style exactly as it is.
 */
/** The home field is drawn with the public airports (every zoom), not the private ones (zoom 9+). */
private fun homeBaseAsPublic(style: Style, home: String) {
    if (home.isBlank()) return
    val isHome = Expression.any(Expression.eq(Expression.get("id"), Expression.literal(home)), Expression.eq(Expression.get("icao"), Expression.literal(home)))
    for (id in listOf("apt-public", "apt-public-label")) (style.getLayer(id) as? SymbolLayer)?.let { l ->
        l.filter?.let { f -> l.setFilter(Expression.any(f, isHome)) }
    }
    for (id in listOf("apt-private", "apt-private-label")) (style.getLayer(id) as? SymbolLayer)?.let { l ->
        l.filter?.let { f -> l.setFilter(Expression.all(f, Expression.not(isHome))) }
    }
}

private fun addOverlays(style: Style, pal: Palette, phoneTweaks: Boolean) {
    val magenta = pal.route
    style.addSource(GeoJsonSource(SRC_ROUTE))
    style.addSource(GeoJsonSource(SRC_POINTS))
    style.addSource(GeoJsonSource(SRC_TRACK))
    style.addSource(GeoJsonSource(SRC_OWN))
    style.addSource(GeoJsonSource(SRC_TFC))
    style.addSource(GeoJsonSource(SRC_MEASURE))
    style.addSource(GeoJsonSource(SRC_MEASURE_LBL))
    style.addSource(GeoJsonSource(SRC_TFR))
    style.addSource(GeoJsonSource(SRC_SIGMET))
    style.addSource(GeoJsonSource(SRC_CRUMBS))
    style.addSource(GeoJsonSource(SRC_USER))
    style.addSource(GeoJsonSource(SRC_DRAW))
    style.addSource(GeoJsonSource(SRC_USER_LINES))
    style.addSource(GeoJsonSource(SRC_PB_LINE))
    style.addSource(GeoJsonSource(SRC_PB_DONE))
    style.addSource(GeoJsonSource(SRC_PB_POS))
    // the latest downloaded advisories, drawn like the web app's
    val red = "#d23a3a"
    style.addLayer(FillLayer("fp-sigmet-fill", SRC_SIGMET).withProperties(PF.fillColor(Expression.get("color")), PF.fillOpacity(0.14f)))
    style.addLayer(LineLayer("fp-sigmet-line", SRC_SIGMET).withProperties(PF.lineColor(Expression.get("color")), PF.lineWidth(2f)))
    style.addLayer(SymbolLayer("fp-sigmet-label", SRC_SIGMET).withProperties(
        PF.textField(Expression.get("label")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(11f),
        PF.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), PF.symbolSpacing(400f),
        PF.textColor(Expression.get("color")), PF.textHaloColor("#ffffff"), PF.textHaloWidth(1.5f),
    ))
    style.addLayer(FillLayer("fp-tfr-fill", SRC_TFR).withProperties(PF.fillColor(red), PF.fillOpacity(0.16f)))
    style.addLayer(LineLayer("fp-tfr-line", SRC_TFR).withProperties(PF.lineColor(red), PF.lineWidth(2.2f), PF.lineDasharray(arrayOf(2f, 1f))))
    style.addLayer(SymbolLayer("fp-tfr-label", SRC_TFR).withProperties(
        PF.textField(Expression.concat(Expression.literal("TFR "), Expression.get("notam"))), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(11f),
        PF.textColor(red), PF.textHaloColor("#ffffff"), PF.textHaloWidth(1.6f),
    ).also { it.minZoom = 6f })
    // breadcrumbs being recorded, and a track being replayed
    style.addLayer(LineLayer("fp-crumbs", SRC_CRUMBS).withProperties(PF.lineColor("#ff9100"), PF.lineWidth(3.5f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
    style.addLayer(LineLayer("fp-pb-line", SRC_PB_LINE).withProperties(PF.lineColor("#00b8d4"), PF.lineWidth(3f), PF.lineOpacity(0.7f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
    style.addLayer(LineLayer("fp-pb-done", SRC_PB_DONE).withProperties(PF.lineColor("#ff9100"), PF.lineWidth(4.5f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND)))
    // my landing strips, to scale, and my waypoints
    val stripW = Expression.interpolate(Expression.exponential(2f), Expression.zoom(), Expression.stop(8, 2f), Expression.stop(13, 5f), Expression.stop(17, 40f))
    style.addLayer(LineLayer("fp-user-strip-casing", SRC_USER_LINES).withProperties(PF.lineColor("#ffffff"), PF.lineWidth(Expression.product(stripW, Expression.literal(1.5f)))))
    style.addLayer(LineLayer("fp-user-strip", SRC_USER_LINES).withProperties(PF.lineColor("#2e7d32"), PF.lineWidth(stripW)))
    style.addLayer(SymbolLayer("fp-user-pts", SRC_USER).withProperties(
        PF.iconImage(Expression.get("icon")), PF.iconRotate(Expression.get("rot")), PF.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
        PF.textField(Expression.get("name")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(12.5f),
        PF.textColor("#4527a0"), PF.textHaloColor("#ffffff"), PF.textHaloWidth(2f),
        PF.textOffset(arrayOf(0f, 1.4f)), PF.textAnchor(Property.TEXT_ANCHOR_TOP), PF.textAllowOverlap(true),
    ))
    val isActive = Expression.eq(Expression.get("active"), Expression.literal(true))
    style.addLayer(LineLayer("fp-route-casing", SRC_ROUTE).withProperties(
        PF.lineColor("#ffffff"), PF.lineOpacity(0.9f), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND),
        PF.lineWidth(Expression.switchCase(isActive, Expression.literal(9f), Expression.literal(6f))),
    ))
    // every route line is magenta (owner's choice); the active leg is wider, flown legs fade
    style.addLayer(LineLayer("fp-route-line", SRC_ROUTE).withProperties(
        PF.lineColor(magenta), PF.lineCap(Property.LINE_CAP_ROUND), PF.lineJoin(Property.LINE_JOIN_ROUND),
        PF.lineWidth(Expression.switchCase(isActive, Expression.literal(5.5f), Expression.literal(3.5f))),
        PF.lineOpacity(Expression.switchCase(Expression.eq(Expression.get("done"), Expression.literal(true)), Expression.literal(0.45f), Expression.literal(1f))),
    ))
    style.addLayer(SymbolLayer("fp-route-points", SRC_POINTS).withProperties(
        PF.iconImage("route-node"), PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
        PF.textField(Expression.get("id")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(13f),
        PF.textColor(magenta), PF.textHaloColor("#ffffff"), PF.textHaloWidth(2f),
        PF.textOffset(arrayOf(0f, -1.3f)), PF.textAnchor(Property.TEXT_ANCHOR_BOTTOM), PF.textAllowOverlap(true),
    ))
    // where we'll be in two minutes on the present track
    style.addLayer(LineLayer("fp-track", SRC_TRACK).withProperties(
        PF.lineColor(if (pal.name == "night") "#e6edf3" else "#1b2128"), PF.lineWidth(2f), PF.lineDasharray(arrayOf(2f, 1.5f)), PF.lineOpacity(0.85f),
    ))
    // a strip being drawn with the S Pen: the runways so far and the stroke under the pen
    style.addLayer(LineLayer("fp-draw-casing", SRC_DRAW).withProperties(PF.lineColor("#000000"), PF.lineWidth(9f), PF.lineOpacity(0.55f), PF.lineCap(Property.LINE_CAP_ROUND)))
    style.addLayer(LineLayer("fp-draw", SRC_DRAW).withProperties(PF.lineColor("#ffd600"), PF.lineWidth(5f), PF.lineCap(Property.LINE_CAP_ROUND)))
    // the ruler: magenta like every line on the map, dashed so it isn't taken for the route
    style.addLayer(LineLayer("fp-measure-casing", SRC_MEASURE).withProperties(PF.lineColor("#ffffff"), PF.lineWidth(6f), PF.lineOpacity(0.85f)))
    style.addLayer(LineLayer("fp-measure", SRC_MEASURE).withProperties(
        PF.lineColor(magenta), PF.lineWidth(3.5f), PF.lineDasharray(arrayOf(2f, 1.2f)), PF.lineCap(Property.LINE_CAP_ROUND),
    ))
    style.addLayer(SymbolLayer("fp-measure-labels", SRC_MEASURE_LBL).withProperties(
        PF.textField(Expression.get("t")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(14f),
        PF.textColor("#1b0b14"), PF.textHaloColor("#ffffff"), PF.textHaloWidth(2.5f),
        PF.textAllowOverlap(true), PF.textIgnorePlacement(true), PF.textAnchor(Property.TEXT_ANCHOR_BOTTOM), PF.textOffset(arrayOf(0f, -0.6f)),
        PF.iconImage("route-node"), PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
    ))
    style.addLayer(SymbolLayer("fp-traffic", SRC_TFC).withProperties(
        PF.iconImage(Expression.get("icon")), PF.iconRotate(Expression.get("rot")),
        PF.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
        PF.symbolSortKey(Expression.get("sort")),
        PF.textField(Expression.get("tag")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(12.5f),
        PF.textColor(Expression.get("color")), PF.textHaloColor("#0b0f14"), PF.textHaloWidth(2.2f),
        PF.textOffset(arrayOf(0f, 1.5f)), PF.textAnchor(Property.TEXT_ANCHOR_TOP), PF.textAllowOverlap(true), PF.textIgnorePlacement(true),
    ))
    style.addLayer(SymbolLayer("fp-pb-marker", SRC_PB_POS).withProperties(
        PF.iconImage("fp-ownship"), PF.iconRotate(Expression.get("rot")), PF.iconSize(0.5f),
        PF.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
        PF.textField(Expression.get("tag")), PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(12.5f),
        PF.textColor("#ff9100"), PF.textHaloColor("#0b0f14"), PF.textHaloWidth(2.2f),
        PF.textOffset(arrayOf(0f, 2.2f)), PF.textAnchor(Property.TEXT_ANCHOR_TOP), PF.textAllowOverlap(true), PF.textIgnorePlacement(true),
    ))
    style.addLayer(SymbolLayer("fp-own", SRC_OWN).withProperties(
        PF.iconImage("fp-ownship"), PF.iconSize(0.5f), PF.iconRotate(Expression.get("rot")),
        PF.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), PF.iconAllowOverlap(true), PF.iconIgnorePlacement(true),
    ))
    if (phoneTweaks) airspaceLabelTweaks(style)
}

/** The phone's airspace-label changes: altitudes from further out, plain two-line MOA labels, Class E floors. */
private fun airspaceLabelTweaks(style: Style) {
    for ((id, z) in LABEL_MINZOOM) style.getLayer(id)?.minZoom = z
    // name and altitudes on two plain lines (the web's rich-text form can lose its second line here)
    for (id in listOf("as-labels-r", "as-labels-moa", "as-labels-wa")) style.getLayer(id)?.setProperties(
        PF.textField(Expression.concat(Expression.get("label"), Expression.literal("\n"), Expression.get("range"))),
    )
    // Class E with a floor above the ground (700 or 1,200 AGL) and surface Class E have no label of
    // their own: name the floor along the edge so you can tell whether you're in or out
    if (style.getLayer("as-labels-e") != null) {
        style.addLayerAbove(
            SymbolLayer("as-e-floor", "airspace").withSourceLayer("airspace").withFilter(
                Expression.all(Expression.eq(Expression.get("kind"), Expression.literal("E5")), Expression.eq(Expression.get("lo_agl"), Expression.literal(1))),
            ).withProperties(
                PF.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), PF.symbolSpacing(360f),
                PF.textField(Expression.concat(Expression.literal("E "), Expression.toString(Expression.get("lo")), Expression.literal(" AGL"))),
                PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(10f), PF.textColor("#a33a86"),
                PF.textHaloColor("rgba(255,255,255,0.9)"), PF.textHaloWidth(1.5f), PF.textKeepUpright(true),
            ).also { it.minZoom = 8f },
            "as-labels-e",
        )
        style.addLayerAbove(
            SymbolLayer("as-e-sfc", "airspace").withSourceLayer("airspace").withFilter(
                Expression.any(
                    Expression.eq(Expression.get("kind"), Expression.literal("E2")), Expression.eq(Expression.get("kind"), Expression.literal("E3")),
                    Expression.eq(Expression.get("kind"), Expression.literal("E4")),
                ),
            ).withProperties(
                PF.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), PF.symbolSpacing(300f), PF.textField("E SFC"),
                PF.textFont(arrayOf("Noto Sans Bold")), PF.textSize(10f), PF.textColor("#a33a86"),
                PF.textHaloColor("rgba(255,255,255,0.9)"), PF.textHaloWidth(1.5f), PF.textKeepUpright(true),
            ).also { it.minZoom = 8.5f },
            "as-labels-e",
        )
    }
}

private fun drawRoute(style: Style, model: FlightModel) {
    val nav = model.nav
    val r = nav.route
    val legs = mutableListOf<Feature>()
    val from = nav.directFrom
    for (i in 1 until r.size) {
        if (from != null && i == nav.toIndex) continue // replaced by the direct leg below
        val f = Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(r[i - 1].lon, r[i - 1].lat), Point.fromLngLat(r[i].lon, r[i].lat))))
        f.addBooleanProperty("active", i == nav.toIndex)
        f.addBooleanProperty("done", i < nav.toIndex)
        legs.add(f)
    }
    if (from != null && nav.to != null) {
        val f = Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(from.second, from.first), Point.fromLngLat(nav.to!!.lon, nav.to!!.lat))))
        f.addBooleanProperty("active", true)
        f.addBooleanProperty("done", false)
        legs.add(f)
    }
    (style.getSource(SRC_ROUTE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(legs))
    val pts = r.map { w -> Feature.fromGeometry(Point.fromLngLat(w.lon, w.lat)).also { it.addStringProperty("id", w.id) } }
    (style.getSource(SRC_POINTS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(pts))
}

private fun drawOwnAndTraffic(style: Style, sit: Situation, opts: TrafficOptions) {
    val o = sit.own
    val own = if (o == null) emptyList() else listOf(Feature.fromGeometry(Point.fromLngLat(o.lon, o.lat)).also { it.addNumberProperty("rot", o.track) })
    (style.getSource(SRC_OWN) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(own))
    val track = if (o != null && o.gsKt >= 20) {
        val (la, lo) = Geo.destination(o.lat, o.lon, o.track, o.gsKt * 2 / 60)
        listOf(Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(o.lon, o.lat), Point.fromLngLat(lo, la)))))
    } else emptyList()
    (style.getSource(SRC_TRACK) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(track))

    val tfc = sit.traffic.map { p ->
        val t = p.t
        val kind = when {
            !t.airborne -> "ground"
            p.threat == Threat.ALERT -> "alert"
            p.threat == Threat.PROXIMATE -> "prox"
            else -> "other"
        }
        val lines = mutableListOf<String>()
        val alt = buildString {
            if (opts.relativeAltitude) p.relAltFt?.let { append(TrafficLogic.relTag(it)) }
            else t.altFt?.let { append("FL" + (it / 100).toString().padStart(3, '0')) }
            if (opts.trendArrow) t.vsFpm?.let { if (it >= 500) append("↑") else if (it <= -500) append("↓") }
        }
        if (alt.isNotEmpty()) lines.add(alt)
        if (opts.callsign && t.callsign.isNotEmpty()) lines.add(t.callsign)
        if (opts.speed && t.speedKt != null) lines.add("${t.speedKt} kt")
        Feature.fromGeometry(Point.fromLngLat(t.lon, t.lat)).also {
            it.addStringProperty("icon", "tfc-$kind" + if (t.trackValid) "" else "-novec")
            it.addNumberProperty("rot", if (t.trackValid) t.track else 0.0)
            it.addStringProperty("tag", lines.joinToString("\n"))
            it.addStringProperty("color", when (kind) { "alert" -> "#ffb020"; "ground" -> "#9aa4ae"; else -> "#22d3ee" })
            it.addNumberProperty("sort", when (kind) { "alert" -> 3; "prox" -> 2; else -> 1 })
        }
    }
    (style.getSource(SRC_TFC) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(tfc))
}

/** Each leg of the ruler gets distance, true course and time at the present ground speed. */
private fun drawMeasure(style: Style, pts: List<Pair<Double, Double>>, gs: Double?) {
    val line = if (pts.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.second, it.first) }))) else emptyList()
    (style.getSource(SRC_MEASURE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(line))
    val labels = mutableListOf<Feature>()
    var total = 0.0
    pts.forEachIndexed { i, p ->
        val f = Feature.fromGeometry(Point.fromLngLat(p.second, p.first))
        if (i > 0) {
            val a = pts[i - 1]
            val d = Geo.distanceNm(a.first, a.second, p.first, p.second)
            total += d
            val crs = Geo.bearing(a.first, a.second, p.first, p.second)
            val time = gs?.takeIf { it >= 20 }?.let { val m = (total / it * 60).toInt(); "  %d:%02d".format(m / 60, m % 60) } ?: ""
            f.addStringProperty("t", "%s nm  %03d°T%s".format(if (total < 10) "%.1f".format(total) else "%.0f".format(total), crs.toInt() % 360, time))
        } else f.addStringProperty("t", "")
        labels.add(f)
    }
    (style.getSource(SRC_MEASURE_LBL) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(labels))
}

/** My waypoints as diamonds and my strips as runways rotated to their heading, plus the strip drawn to scale. */
private fun drawUserPoints(style: Style, pts: List<io.github.coder747_8i.flightplan.data.UserPoint>) {
    val feats = pts.map { p ->
        Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).also {
            it.addStringProperty("id", p.id); it.addStringProperty("name", p.name)
            it.addStringProperty("icon", if (p.isStrip) "user-strip" else "user-wpt")
            it.addNumberProperty("rot", if (p.isStrip) (p.allRunways.firstOrNull()?.headingDeg ?: p.headingDeg ?: 0) else 0)
        }
    }
    (style.getSource(SRC_USER) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(feats))
    val lines = pts.filter { it.isStrip }.flatMap { p -> p.allRunways.map { r -> runwayLine(r) } }
    (style.getSource(SRC_USER_LINES) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(lines))
}

/** A runway as a line: its center, heading and length drawn to scale. */
private fun runwayLine(r: io.github.coder747_8i.flightplan.data.UserRunway): Feature {
    val half = r.lengthFt / 2.0 / 6076.12
    val (la1, lo1) = Geo.destination(r.lat, r.lon, r.headingDeg.toDouble(), half)
    val (la2, lo2) = Geo.destination(r.lat, r.lon, r.headingDeg.toDouble() + 180, half)
    return Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(lo1, la1), Point.fromLngLat(lo2, la2))))
}

/** The runways drawn so far with the S Pen, and the stroke still under the pen. */
private fun drawStripSketch(style: Style, done: List<io.github.coder747_8i.flightplan.data.UserRunway>, live: List<Pair<Double, Double>>) {
    val feats = done.map { runwayLine(it) }.toMutableList()
    if (live.size >= 2) feats.add(Feature.fromGeometry(LineString.fromLngLats(live.map { Point.fromLngLat(it.second, it.first) })))
    (style.getSource(SRC_DRAW) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(feats))
}
