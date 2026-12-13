package io.github.coder747_8i.flightplan.map

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The chart colors, exported from the web app (web/src/lib/chart/palette.ts). */
@Serializable
data class Palette(
    val name: String, val background: String, val towered: String, val nontowered: String, val military: String,
    val navaid: String, val ndb: String, val obstacle: String, val symbolHalo: String, val route: String,
    val labelHalo: String, val label: String,
) {
    companion object {
        @Serializable private data class Both(val day: Palette, val night: Palette)
        private var cache: Pair<Palette, Palette>? = null

        fun load(ctx: Context, night: Boolean): Palette {
            val both = cache ?: Json { ignoreUnknownKeys = true }.decodeFromString(Both.serializer(), ctx.assets.open("palette.json").bufferedReader().readText())
                .let { it.day to it.night }.also { cache = it }
            return if (night) both.second else both.first
        }
    }
}
