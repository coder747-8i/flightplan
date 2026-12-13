package io.github.coder747_8i.flightplan.wx

import kotlin.math.roundToInt

/** Flight category, worst of ceiling and visibility (FAA definitions). */
enum class Category(val label: String) { VFR("VFR"), MVFR("MVFR"), IFR("IFR"), LIFR("LIFR") }

data class Cloud(val cover: String, val baseFt: Int?, val cb: Boolean = false)

/**
 * Conditions from one METAR, or one period of a TAF: the parts a pilot reads, parsed from the
 * raw text so online (aviationweather.gov) and ADS-B (FIS-B through the Stratux) weather decode
 * the same way.
 */
data class Conditions(
    val windDir: Int? = null,
    val windVariable: Boolean = false,
    val windKt: Int? = null,
    val gustKt: Int? = null,
    val visSm: Double? = null,
    val visPlus: Boolean = false,
    val wx: List<String> = emptyList(),
    val clouds: List<Cloud> = emptyList(),
    val vvFt: Int? = null,
    val tempC: Int? = null,
    val dewC: Int? = null,
    val altimInHg: Double? = null,
) {
    /** lowest broken or overcast layer, or vertical visibility */
    val ceilingFt: Int?
        get() = (clouds.filter { it.cover == "BKN" || it.cover == "OVC" }.mapNotNull { it.baseFt } + listOfNotNull(vvFt)).minOrNull()

    val category: Category?
        get() {
            val c = ceilingFt
            val v = visSm
            if (c == null && v == null && clouds.isEmpty()) return null
            fun byCeil(c: Int?) = when { c == null -> Category.VFR; c < 500 -> Category.LIFR; c < 1000 -> Category.IFR; c <= 3000 -> Category.MVFR; else -> Category.VFR }
            fun byVis(v: Double?) = when { v == null -> Category.VFR; v < 1 -> Category.LIFR; v < 3 -> Category.IFR; v <= 5 -> Category.MVFR; else -> Category.VFR }
            return maxOf(byCeil(c), byVis(v))
        }

    val thunder get() = wx.any { "TS" in it }
    val freezing get() = wx.any { "FZ" in it }
    val snow get() = wx.any { "SN" in it }

    /** The conditions in plain English, a line each. */
    fun plain(): List<String> = buildList {
        when {
            windKt == null -> {}
            windKt == 0 -> add("Wind calm")
            else -> add(
                (if (windVariable || windDir == null) "Wind variable" else "Wind from %03d°".format(windDir)) +
                    " at $windKt kt" + (gustKt?.let { ", gusting $it" } ?: ""),
            )
        }
        visSm?.let { add("Visibility " + (if (visPlus) "more than " else "") + fmtVis(it) + (if (it == 1.0 && !visPlus) " mile" else " miles")) }
        if (wx.isNotEmpty()) add(wx.joinToString(", ") { Wx.describe(it) }.replaceFirstChar { it.uppercase() })
        if (vvFt != null) add("Sky obscured, vertical visibility %,d ft".format(vvFt))
        when {
            clouds.isEmpty() && vvFt == null -> {}
            clouds.all { it.cover in setOf("CLR", "SKC", "NCD", "NSC") } -> add("Sky clear")
            else -> {
                val ceil = ceilingFt
                add(clouds.filter { it.baseFt != null }.joinToString(", ") { c ->
                    val word = when (c.cover) { "FEW" -> "few clouds"; "SCT" -> "scattered"; "BKN" -> "broken"; "OVC" -> "overcast"; else -> c.cover.lowercase() }
                    (if (c.baseFt == ceil && (c.cover == "BKN" || c.cover == "OVC")) "ceiling $word" else word) + " at %,d ft".format(c.baseFt) + (if (c.cb) " (thunderstorm clouds)" else "")
                }.replaceFirstChar { it.uppercase() })
            }
        }
        if (tempC != null) add("Temperature ${tempC}°C (${(tempC * 9.0 / 5 + 32).roundToInt()}°F)" + (dewC?.let { ", dew point ${it}°C" + (if (tempC - it <= 2) ", fog possible" else "") } ?: ""))
        altimInHg?.let { add("Altimeter %.2f".format(it)) }
    }

    companion object {
        fun fmtVis(v: Double): String = when {
            v >= 1 && v == v.toInt().toDouble() -> v.toInt().toString()
            v < 1 -> frac(v)
            else -> "${v.toInt()} ${frac(v - v.toInt())}"
        }
        private fun frac(f: Double) = when ((f * 16).roundToInt()) { 1 -> "1/16"; 2 -> "1/8"; 3 -> "3/16"; 4 -> "1/4"; 6 -> "3/8"; 8 -> "1/2"; 10 -> "5/8"; 12 -> "3/4"; 14 -> "7/8"; else -> "%.2f".format(f) }
    }
}

/** A decoded METAR. */
data class Metar(val raw: String, val station: String, val ddhhmm: String?, val auto: Boolean, val cond: Conditions) {
    /** "1953Z" */
    val timeZ get() = ddhhmm?.let { it.substring(2, 6) + "Z" }

    /** Minutes since the observation, assuming it is from the last month. */
    fun ageMin(nowMs: Long = System.currentTimeMillis()): Long? {
        val t = ddhhmm ?: return null
        val now = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).withNano(0)
        var obs = runCatching { now.withDayOfMonth(t.substring(0, 2).toInt()).withHour(t.substring(2, 4).toInt()).withMinute(t.substring(4, 6).toInt()).withSecond(0) }.getOrNull() ?: return null
        if (obs.isAfter(now.plusMinutes(10))) obs = obs.minusMonths(1)
        return java.time.Duration.between(obs, java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneOffset.UTC)).toMinutes()
    }

    companion object {
        fun parse(raw: String): Metar? {
            val toks = raw.trim().replace('\n', ' ').split(Regex("\\s+")).toMutableList()
            if (toks.firstOrNull() == "METAR" || toks.firstOrNull() == "SPECI") toks.removeAt(0)
            val station = toks.firstOrNull()?.takeIf { it.matches(Regex("[A-Z0-9]{3,4}")) } ?: return null
            var time: String? = null
            var auto = false
            val body = toks.drop(1).takeWhile { it != "RMK" }.filter { tok ->
                when {
                    tok.matches(Regex("\\d{6}Z")) -> { time = tok.dropLast(1); false }
                    tok == "AUTO" -> { auto = true; false }
                    tok == "COR" -> false
                    else -> true
                }
            }
            return Metar(raw.trim(), station, time, auto, Tokens.read(body))
        }
    }
}

/** Reads the weather groups shared by METARs and TAF periods. */
object Tokens {
    private val WIND = Regex("(\\d{3}|VRB)(\\d{2,3})(?:G(\\d{2,3}))?(KT|MPS)")
    private val VIS = Regex("([PM])?(\\d+)?(?:/(\\d+))?SM")
    private val CLOUD = Regex("(FEW|SCT|BKN|OVC)(\\d{3})(CB|TCU)?")
    private val WX = Regex("(-|\\+|VC)?(MI|PR|BC|DR|BL|SH|TS|FZ)?((?:DZ|RA|SN|SG|IC|PL|GR|GS|UP|BR|FG|FU|VA|DU|SA|HZ|PY|PO|SQ|FC|SS|DS)*)")
    private val TEMP = Regex("(M?\\d{2})/(M?\\d{2})?")

    fun read(toks: List<String>): Conditions {
        var c = Conditions()
        var i = 0
        val wx = mutableListOf<String>()
        val clouds = mutableListOf<Cloud>()
        fun t(s: String) = if (s.startsWith("M")) -s.drop(1).toInt() else s.toInt()
        while (i < toks.size) {
            val tok = toks[i]
            WIND.matchEntire(tok)?.let { m ->
                val mps = m.groupValues[4] == "MPS"
                fun kt(v: String) = if (mps) (v.toInt() * 1.944).roundToInt() else v.toInt()
                c = c.copy(
                    windDir = m.groupValues[1].toIntOrNull(), windVariable = m.groupValues[1] == "VRB",
                    windKt = kt(m.groupValues[2]), gustKt = m.groupValues[3].takeIf { it.isNotEmpty() }?.let(::kt),
                )
                i++; return@let
            } ?: run {
                when {
                    tok.matches(Regex("\\d{3}V\\d{3}")) -> {}
                    // "1 1/2SM": a whole number, then the fraction
                    tok.matches(Regex("\\d")) && i + 1 < toks.size && toks[i + 1].matches(Regex("\\d/\\dSM")) -> {
                        val (n, d) = toks[i + 1].removeSuffix("SM").split("/").map { it.toDouble() }
                        c = c.copy(visSm = tok.toDouble() + n / d)
                        i++
                    }
                    VIS.matchEntire(tok) != null && tok != "SM" -> {
                        val m = VIS.matchEntire(tok)!!
                        val whole = m.groupValues[2]
                        val den = m.groupValues[3]
                        val v = if (den.isNotEmpty()) whole.toDouble() / den.toDouble() else whole.toDoubleOrNull()
                        if (v != null) c = c.copy(visSm = v, visPlus = m.groupValues[1] == "P")
                    }
                    tok == "9999" -> c = c.copy(visSm = 6.0, visPlus = true)
                    tok == "CAVOK" -> { c = c.copy(visSm = 6.0, visPlus = true); clouds.add(Cloud("CLR", null)) }
                    tok.startsWith("R") && "/" in tok -> {} // runway visual range
                    CLOUD.matchEntire(tok) != null -> CLOUD.matchEntire(tok)!!.let { m -> clouds.add(Cloud(m.groupValues[1], m.groupValues[2].toInt() * 100, m.groupValues[3] == "CB")) }
                    tok in setOf("CLR", "SKC", "NCD", "NSC") -> clouds.add(Cloud(tok, null))
                    tok.matches(Regex("VV\\d{3}")) -> c = c.copy(vvFt = tok.drop(2).toInt() * 100)
                    tok.matches(Regex("A\\d{4}")) -> c = c.copy(altimInHg = tok.drop(1).toInt() / 100.0)
                    tok.matches(Regex("Q\\d{4}")) -> c = c.copy(altimInHg = tok.drop(1).toInt() * 0.02953)
                    TEMP.matchEntire(tok) != null -> TEMP.matchEntire(tok)!!.let { m -> c = c.copy(tempC = t(m.groupValues[1]), dewC = m.groupValues[2].takeIf { it.isNotEmpty() }?.let(::t)) }
                    tok.length >= 2 && WX.matchEntire(tok)?.let { m -> m.groupValues[2].isNotEmpty() || m.groupValues[3].isNotEmpty() } == true -> wx.add(tok)
                }
                i++
            }
        }
        return c.copy(wx = wx, clouds = clouds)
    }
}

object Wx {
    private val INTENSITY = mapOf("-" to "light ", "+" to "heavy ", "VC" to "nearby ")
    private val DESCRIPTOR = mapOf("MI" to "shallow ", "PR" to "partial ", "BC" to "patches of ", "DR" to "drifting ", "BL" to "blowing ", "SH" to "showers of ", "TS" to "thunderstorm", "FZ" to "freezing ")
    private val PHENOMENA = mapOf(
        "DZ" to "drizzle", "RA" to "rain", "SN" to "snow", "SG" to "snow grains", "IC" to "ice crystals", "PL" to "ice pellets",
        "GR" to "hail", "GS" to "small hail", "UP" to "unknown precipitation", "BR" to "mist", "FG" to "fog", "FU" to "smoke",
        "VA" to "volcanic ash", "DU" to "dust", "SA" to "sand", "HZ" to "haze", "PY" to "spray", "PO" to "dust whirls",
        "SQ" to "squalls", "FC" to "funnel cloud", "SS" to "sandstorm", "DS" to "duststorm",
    )

    fun describe(code: String): String {
        var s = code
        val out = StringBuilder()
        INTENSITY.entries.firstOrNull { s.startsWith(it.key) }?.let { out.append(it.value); s = s.removePrefix(it.key) }
        DESCRIPTOR.entries.firstOrNull { s.startsWith(it.key) }?.let {
            out.append(it.value); s = s.removePrefix(it.key)
            if (it.key == "TS" && s.isNotEmpty()) out.append(" with ")
        }
        val parts = s.chunked(2).mapNotNull { PHENOMENA[it] }
        out.append(parts.joinToString(" and "))
        return out.toString().trim()
    }
}

/** A TAF split into its periods: the base forecast, then each FM, TEMPO, BECMG and PROB group. */
data class Taf(val raw: String, val station: String, val periods: List<Period>) {
    data class Period(val kind: String, val text: String, val cond: Conditions) {
        /** "From 01Z", "Temporarily 18–19Z", "30% chance 20–23Z" */
        val label: String
            get() {
                val t = text.split(" ")
                fun hm(s: String) = s.substring(2, 4) + (if (s.length >= 6) s.substring(4, 6) else "") + "Z"
                fun range(s: String?) = s?.takeIf { it.matches(Regex("\\d{4}/\\d{4}")) }?.let { "${it.substring(2, 4)}–${it.substring(7, 9)}Z" } ?: ""
                return when {
                    kind == "BASE" -> "Initially"
                    kind == "FM" -> "From " + hm(t[0].removePrefix("FM"))
                    kind == "TEMPO" -> "Temporarily " + range(t.getOrNull(1))
                    kind == "BECMG" -> "Becoming " + range(t.getOrNull(1))
                    kind.startsWith("PROB") -> kind.removePrefix("PROB") + "% chance " + range(t.getOrNull(1)) + (if (t.getOrNull(2) == "TEMPO") ", temporarily" else "")
                    else -> kind
                }
            }
    }

    companion object {
        fun parse(raw: String): Taf? {
            val toks = raw.trim().split(Regex("\\s+")).toMutableList()
            while (toks.firstOrNull() in setOf("TAF", "AMD", "COR")) toks.removeAt(0)
            val station = toks.firstOrNull() ?: return null
            val groups = mutableListOf<MutableList<String>>(mutableListOf())
            for (t in toks.drop(1)) {
                if (t == "RMK") break
                val starts = t.startsWith("FM") && t.length >= 8 || t == "TEMPO" || t == "BECMG" || t.matches(Regex("PROB\\d{2}"))
                // PROB30 TEMPO stays one group
                if (starts && !(t == "TEMPO" && groups.last().singleOrNull()?.startsWith("PROB") == true)) groups.add(mutableListOf())
                groups.last().add(t)
            }
            val periods = groups.filter { it.isNotEmpty() }.mapIndexed { i, g ->
                val kind = when {
                    i == 0 && !g[0].startsWith("FM") && g[0] != "TEMPO" && g[0] != "BECMG" && !g[0].startsWith("PROB") -> "BASE"
                    g[0].startsWith("FM") -> "FM"
                    else -> g[0]
                }
                // skip the issue time and validity in the base group
                val body = g.filterNot { it.matches(Regex("\\d{6}Z")) || it.matches(Regex("\\d{4}/\\d{4}")) || it == "TEMPO" || it == "BECMG" || it.startsWith("PROB") || (it.startsWith("FM") && it.length >= 8) }
                Period(kind, g.joinToString(" "), Tokens.read(body))
            }
            return Taf(raw.trim(), station, periods)
        }
    }
}
