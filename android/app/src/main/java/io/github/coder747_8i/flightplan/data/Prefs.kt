package io.github.coder747_8i.flightplan.data

import android.content.Context

/** Traffic display choices (Traffic tab). */
data class TrafficOptions(
    val relativeAltitude: Boolean = true,
    val trendArrow: Boolean = true,
    val callsign: Boolean = true,
    val speed: Boolean = false,
    val hideGround: Boolean = true,
    /** Garmin's altitude bands: 0 normal (±2,700 ft), 1 above (-2,700..+9,000), 2 below, 3 unrestricted */
    val band: Int = 0,
    val voice: Boolean = true,
    /** also call out proximate traffic within this many NM and ±1,000 ft (0 = advisories only) */
    val voiceProximateNm: Int = 2,
)

/** Everything the app remembers on the phone. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
    /** for small screens that keep their own fields (Tools) */
    val raw get() = p

    var night: Boolean
        get() = p.getBoolean("night", false)
        set(v) = p.edit().putBoolean("night", v).apply()

    /** 0 = no declutter, 1..3 = Garmin DCLTR-1..3 */
    var declutter: Int
        get() = p.getInt("declutter", 0)
        set(v) = p.edit().putInt("declutter", v).apply()

    /**
     * "web" (exactly the web app's map, the owner's favorite and the default), "chart" (the web
     * chart with the phone's airspace-label changes) or "garmin" (Garmin-style terrain, no OSM)
     */
    var baseMap: String
        get() = p.getString("baseMap", "web") ?: "web"
        set(v) = p.edit().putString("baseMap", v).apply()

    /** the blue/magenta bands and fills inside airspace; off by default, outlines always show */
    var airspaceShading: Boolean
        get() = p.getBoolean("shading", false)
        set(v) = p.edit().putBoolean("shading", v).apply()

    /** the menu panel opens at the size it was left at */
    var sheetFull: Boolean
        get() = p.getBoolean("sheetFull", false)
        set(v) = p.edit().putBoolean("sheetFull", v).apply()

    var lastTab: String
        get() = p.getString("lastTab", "Routes") ?: "Routes"
        set(v) = p.edit().putString("lastTab", v).apply()

    /** the numbers by Nearest count to the destination (true) or the next waypoint */
    var numbersToDest: Boolean
        get() = p.getBoolean("numbersToDest", true)
        set(v) = p.edit().putBoolean("numbersToDest", v).apply()

    /** the vertical profile docked under the map */
    var profileShown: Boolean
        get() = p.getBoolean("profile", true)
        set(v) = p.edit().putBoolean("profile", v).apply()

    /** The owner's home field: shown and listed like a public airport even though it's private. */
    var homeBase: String
        get() = p.getString("homeBase", "54AZ") ?: "54AZ"
        set(v) = p.edit().putString("homeBase", v.trim().uppercase()).apply()

    /** Weather shown as the coded report instead of plain English (the web's Raw switch). */
    var rawWx: Boolean
        get() = p.getBoolean("rawWx", false)
        set(v) = p.edit().putBoolean("rawWx", v).apply()

    var trackUp: Boolean
        get() = p.getBoolean("trackUp", true)
        set(v) = p.edit().putBoolean("trackUp", v).apply()

    /** how big the airplane is drawn, 1 = normal */
    var ownshipScale: Float
        get() = p.getFloat("ownshipScale", 1f)
        set(v) = p.edit().putFloat("ownshipScale", v).apply()

    /** record breadcrumbs by itself when flying */
    var trackAuto: Boolean
        get() = p.getBoolean("trackAuto", true)
        set(v) = p.edit().putBoolean("trackAuto", v).apply()

    var activePlanId: String?
        get() = p.getString("activePlan", null)
        set(v) = p.edit().putString("activePlan", v).apply()

    fun layer(group: String, default: Boolean) = p.getBoolean("layer.$group", default)
    fun setLayer(group: String, on: Boolean) = p.edit().putBoolean("layer.$group", on).apply()

    var traffic: TrafficOptions
        get() = TrafficOptions(
            p.getBoolean("t.rel", true), p.getBoolean("t.trend", true), p.getBoolean("t.cs", true),
            p.getBoolean("t.spd", false), p.getBoolean("t.gnd", true), p.getInt("t.band", 0),
            p.getBoolean("t.voice", true), p.getInt("t.voiceNm", 2),
        )
        set(v) = p.edit().putBoolean("t.rel", v.relativeAltitude).putBoolean("t.trend", v.trendArrow)
            .putBoolean("t.cs", v.callsign).putBoolean("t.spd", v.speed).putBoolean("t.gnd", v.hideGround)
            .putInt("t.band", v.band).putBoolean("t.voice", v.voice).putInt("t.voiceNm", v.voiceProximateNm).apply()

    companion object {
        /** The web app's defaults (web/src/lib/stores/app.svelte.ts). */
        val DEFAULT_LAYERS = linkedMapOf(
            "terrain" to true, "basemap" to true, "classB" to true, "classC" to true, "classD" to true,
            "classE" to true, "classEhigh" to false, "modeC" to false, "restricted" to true, "moa" to true,
            "warningAlert" to true, "airspaceLabels" to true, "airportsPublic" to true, "airportsPrivate" to true,
            "heliports" to false, "runways" to true, "navaids" to true, "vfrWaypoints" to true, "ifrFixes" to false,
            "airwaysLow" to false, "airwaysHigh" to false, "obstacles" to true,
            "tfr" to true, "sigmet" to true, "userPoints" to true,
        )

        val LAYER_LABELS = mapOf(
            "terrain" to "Terrain shading", "basemap" to "Roads, cities & borders", "classB" to "Class B",
            "classC" to "Class C", "classD" to "Class D", "classE" to "Class E", "classEhigh" to "Class E above 1,200 AGL",
            "modeC" to "Mode C veils", "restricted" to "Restricted & prohibited", "moa" to "MOAs",
            "warningAlert" to "Warning & alert areas",
            "airportsPublic" to "Public airports", "airportsPrivate" to "Private airports", "heliports" to "Heliports",
            "runways" to "Runways", "navaids" to "Navaids", "vfrWaypoints" to "VFR waypoints", "ifrFixes" to "IFR fixes",
            "airwaysLow" to "Low airways", "airwaysHigh" to "High airways", "obstacles" to "Obstacles",
            "tfr" to "TFRs (latest downloaded)", "sigmet" to "SIGMET / AIRMET (latest downloaded)", "userPoints" to "My waypoints & strips",
        )

        /**
         * What each Garmin declutter level takes off the map (G1000 DCLTR): -1 land data,
         * -2 land data and airspace, -3 everything but the active flight plan. Ownship and
         * traffic always stay.
         */
        private val LAND = setOf("basemap")
        private val AIRSPACE = setOf("classB", "classC", "classD", "classE", "classEhigh", "modeC", "restricted", "moa", "warningAlert", "airspaceLabels")
        private val REST = setOf("terrain", "airportsPublic", "airportsPrivate", "heliports", "runways", "navaids", "vfrWaypoints", "ifrFixes", "airwaysLow", "airwaysHigh", "obstacles")

        fun hiddenBy(level: Int): Set<String> = when (level) {
            1 -> LAND
            2 -> LAND + AIRSPACE
            3 -> LAND + AIRSPACE + REST
            else -> emptySet()
        }
    }
}
