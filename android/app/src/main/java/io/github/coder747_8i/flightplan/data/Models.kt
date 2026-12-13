package io.github.coder747_8i.flightplan.data

import kotlinx.serialization.Serializable

/** A route point, in the web app's format (stores/route.svelte.ts `Waypoint`). */
@Serializable
data class Waypoint(
    val kind: String = "fix",
    val id: String,
    val name: String = "",
    val detail: String = "",
    val lat: Double,
    val lon: Double,
    val uid: String = "",
    val alt: Int? = null,
    val fuelStop: Boolean = false,
)

@Serializable
data class RouteBody(
    val waypoints: List<Waypoint> = emptyList(),
    val cruise: Int? = null,
    val departure: String = "",
)

/** A saved plan from the server (plans.rs), or one imported from a .fpl file. */
@Serializable
data class Plan(
    val id: String,
    val name: String,
    val savedAt: String = "",
    val route: RouteBody = RouteBody(),
    val routeText: String = "",
    val distanceNm: Double? = null,
    val eteMin: Double? = null,
    val fuelGal: Double? = null,
    /** true for plans imported on the phone; they stay on the phone */
    val local: Boolean = false,
)

/** One airport of the offline list (server `Db::airports_compact`). */
data class Airport(
    val id: String,
    val faa: String,
    val name: String,
    val city: String,
    val state: String,
    val lat: Double,
    val lon: Double,
    val elev: Int?,
    val type: String,
    val public: Boolean,
    val towered: Boolean,
    val longestRwy: Int,
    val hard: Boolean,
    val ctaf: String,
    val fuel: String,
) {
    val isHeliport get() = type == "H"
}
