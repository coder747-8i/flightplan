package io.github.coder747_8i.flightplan.wx

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Plain-English METAR, TAF and remarks: a line-for-line port of the web app's decoder
 * (web/src/lib/wx/decode.ts), so both say the same thing. Coded groups are parsed; free text is
 * expanded with the FAA contraction list. Output units are °F and inHg, as on the web.
 */
object WxDecode {
    private val WORD = Regex("\\b[A-Z][A-Z+]*\\b")

    /** Expand FAA contractions in free text and soften the all-caps. */
    fun expand(text: String): String {
        if (text.isEmpty()) return ""
        var out = text.replace(Regex("\\bAFT HRS\\b"), "after hours").replace(Regex("\\bSELF[- ]SVC\\b"), "self-service").replace(Regex("\\bH24\\b"), "24 hours")
        out = WORD.replace(out) { m ->
            val w = m.value
            CONTRACTIONS[w] ?: when {
                w in KEEP -> w
                w in ENGLISH || w.length > 4 -> w.lowercase()
                else -> w // short unknown words are usually identifiers
            }
        }
        out = out.replace(Regex("\\s+"), " ").replace(Regex("\\s+([.,;])"), "$1").trim()
        return cap(out)
    }

    private fun cap(s: String) = if (s.isEmpty()) s else s[0].uppercaseChar() + s.substring(1)

    private val INTENSITY = mapOf("-" to "light ", "+" to "heavy ", "VC" to "nearby ")
    private val DESCRIPTOR = mapOf("MI" to "shallow ", "PR" to "partial ", "BC" to "patches of ", "DR" to "low drifting ", "BL" to "blowing ", "SH" to "showers of ", "TS" to "thunderstorm with ", "FZ" to "freezing ")
    private val PHENOM = mapOf(
        "DZ" to "drizzle", "RA" to "rain", "SN" to "snow", "SG" to "snow grains", "IC" to "ice crystals", "PL" to "ice pellets", "GR" to "hail", "GS" to "small hail", "UP" to "unknown precipitation",
        "BR" to "mist", "FG" to "fog", "FU" to "smoke", "VA" to "volcanic ash", "DU" to "dust", "SA" to "sand", "HZ" to "haze", "PY" to "spray", "PO" to "dust whirls", "SQ" to "squalls", "FC" to "funnel cloud",
        "SS" to "sandstorm", "DS" to "duststorm",
    )
    private val COVER = mapOf("FEW" to "few clouds", "SCT" to "scattered clouds", "BKN" to "broken clouds", "OVC" to "overcast", "VV" to "sky obscured, vertical visibility")

    private fun ft(hundreds: String) = "%,d ft".format(hundreds.toInt() * 100)
    private fun n(s: String) = s.toInt()

    private val WIND = Regex("^(\\d{3}|VRB)(\\d{2,3})(?:G(\\d{2,3}))?(KT|MPS)$")
    private fun wind(tok: String): String? {
        val m = WIND.find(tok)?.groupValues ?: return null
        val unit = if (m[4] == "MPS") "m/s" else "kt"
        if (m[1] == "000" && m[2] == "00") return "Wind calm"
        val dir = if (m[1] == "VRB") "variable direction" else "from ${m[1]}°"
        return "Wind $dir at ${n(m[2])} $unit" + (if (m[3].isNotEmpty()) ", gusting ${n(m[3])} $unit" else "")
    }

    private val VIS_SM = Regex("^(M)?(\\d+)?(?:/(\\d+))?SM$")
    private fun visibility(tok: String, prev: String?): String? {
        if (tok == "P6SM") return "Visibility more than 6 miles"
        if (tok == "CAVOK") return "Ceiling and visibility OK"
        VIS_SM.find(tok)?.groupValues?.let { m ->
            if (m[2].isEmpty()) return null
            var v = if (m[3].isNotEmpty()) m[2].toDouble() / m[3].toDouble() else m[2].toDouble()
            if (prev != null && prev.matches(Regex("^\\d$")) && m[3].isNotEmpty()) v += prev.toDouble()
            val txt = if (v == floor(v)) v.toInt().toString() else if (v < 1) "${m[2]}/${m[3]}" else "${floor(v).toInt()} ${m[2]}/${m[3]}"
            return "Visibility ${if (m[1].isNotEmpty()) "less than " else ""}$txt mile${if (v == 1.0) "" else "s"}"
        }
        if (tok.matches(Regex("^\\d{4}$"))) {
            if (tok == "9999") return "Visibility 6 miles or more"
            val sm = tok.toInt() / 1609.34
            return "Visibility ${if (sm < 3) "%.1f".format(sm) else sm.roundToInt().toString()} miles"
        }
        return null
    }

    private val WX = Regex("^(-|\\+|VC)?(MI|PR|BC|DR|BL|SH|TS|FZ)?((?:DZ|RA|SN|SG|IC|PL|GR|GS|UP|BR|FG|FU|VA|DU|SA|HZ|PY|PO|SQ|FC|SS|DS)+)?$")
    private fun weather(tok: String): String? {
        val m = WX.find(tok)?.groupValues ?: return null
        if (m[2].isEmpty() && m[3].isEmpty()) return null
        val ph = m[3].chunked(2).mapNotNull { PHENOM[it] }.joinToString(" and ")
        if (m[2] == "TS" && ph.isEmpty()) return if (m[1] == "VC") "Thunderstorm nearby" else "Thunderstorm"
        if (m[2] == "SH" && ph.isEmpty()) return if (m[1] == "VC") "Showers nearby" else "Showers"
        if (m[2] == "TS") return "Thunderstorm with ${if (INTENSITY[m[1]] != null && m[1] != "VC") INTENSITY[m[1]] else ""}$ph${if (m[1] == "VC") " nearby" else ""}"
        var s = "${INTENSITY[m[1]] ?: ""}${DESCRIPTOR[m[2]] ?: ""}$ph".trim()
        if (m[1] == "VC") s = "${s.replaceFirst("nearby ", "")} nearby"
        return cap(s)
    }

    private val SKY = Regex("^(FEW|SCT|BKN|OVC|VV)(\\d{3}|///)(CB|TCU)?$")
    private fun sky(tok: String): String? {
        if (tok.matches(Regex("^(CLR|SKC|NSC|NCD)$"))) return "Sky clear"
        val m = SKY.find(tok)?.groupValues ?: return null
        val base = if (m[2] == "///") "unknown height" else ft(m[2])
        return cap(COVER[m[1]]!!) + " " + (if (m[1] == "VV") base else "at $base") +
            when (m[3]) { "CB" -> " (cumulonimbus)"; "TCU" -> " (towering cumulus)"; else -> "" }
    }

    private fun tempC(s: String) = if (s.startsWith("M")) -s.substring(1).toInt() else s.toInt()
    private fun degF(c: Double, digits: Int = 0) = "%.${digits}f°F".format(c * 9 / 5 + 32)
    private fun inHg(hpa: Double) = "%.2f inHg".format(hpa * 0.02953)

    private fun common(tok: String, prev: String?) = wind(tok) ?: visibility(tok, prev) ?: sky(tok) ?: weather(tok)

    private fun remarks(tokens: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            fun at(k: Int) = tokens.getOrNull(k)
            fun r(re: String) = Regex(re).find(t)?.groupValues
            var m: List<String>?
            when {
                t == "AO1" -> out.add("Automated station without precipitation sensor")
                t == "AO2" -> out.add("Automated station with precipitation sensor")
                r("^SLP(\\d{3})$").also { m = it } != null -> { val v = m!![1].toInt() / 10.0; out.add("Sea-level pressure ${inHg(if (v < 50) 1000 + v else 900 + v)}") }
                r("^T([01])(\\d{3})([01])(\\d{3})$").also { m = it } != null -> {
                    val a = (if (m!![1] == "1") -1 else 1) * m!![2].toInt() / 10.0
                    val b = (if (m!![3] == "1") -1 else 1) * m!![4].toInt() / 10.0
                    out.add("Exact temperature ${degF(a, 1)}, dew point ${degF(b, 1)}")
                }
                t == "PK" && at(i + 1) == "WND" && Regex("^(\\d{3})(\\d{2,3})/(\\d{2,4})$").find(at(i + 2) ?: "")?.groupValues.also { m = it } != null -> {
                    val g = m!!
                    out.add("Peak wind ${g[1]}° at ${g[2].toInt()} kt at ${if (g[3].length > 2) g[3].take(2) + ":" + g[3].substring(2) else ":" + g[3]}")
                    i += 2
                }
                t == "WSHFT" -> {
                    out.add("Wind shift at ${at(i + 1) ?: ""}${if (at(i + 2) == "FROPA") " (frontal passage)" else ""}")
                    i += if (at(i + 2) == "FROPA") 2 else 1
                }
                t == "PRESRR" -> out.add("Pressure rising rapidly")
                t == "PRESFR" -> out.add("Pressure falling rapidly")
                t == "TSNO" -> out.add("Thunderstorm sensor not working")
                t == "PWINO" -> out.add("Precipitation identifier not working")
                t == "FZRANO" -> out.add("Freezing rain sensor not working")
                t == "PNO" -> out.add("Rain gauge not working")
                t == "RVRNO" -> out.add("Runway visual range not available")
                t == "$" -> out.add("Station needs maintenance")
                t.matches(Regex("^LTG(IC|CC|CG|CA)*$")) -> {
                    val nx = at(i + 1)
                    if (nx != null && Regex("^(DSNT|VC|OHD|ALQDS|[NESW]+)").containsMatchIn(nx)) { i++; out.add("Lightning " + expand(nx).lowercase()) }
                    else out.add("Lightning")
                }
                r("^([A-Z]{2})B(\\d{2,4})(?:E(\\d{2,4}))?$").also { m = it } != null && (PHENOM[m!![1]] != null || m!![1] == "TS") -> {
                    val g = m!!
                    out.add("${if (g[1] == "TS") "Thunderstorm" else cap(PHENOM[g[1]]!!)} began :${g[2].takeLast(2)}${if (g[3].isNotEmpty()) ", ended :${g[3].takeLast(2)}" else ""}")
                }
                r("^P(\\d{4})$").also { m = it } != null -> out.add("Precipitation last hour %.2f in".format(m!![1].toInt() / 100.0))
                r("^([67])(\\d{4})$").also { m = it } != null -> out.add("Precipitation ${if (m!![1] == "6") "last 3–6 hours" else "last 24 hours"} %.2f in".format(m!![2].toInt() / 100.0))
                r("^4/(\\d{3})$").also { m = it } != null -> out.add("Snow depth ${m!![1].toInt()} in")
                r("^([12])([01])(\\d{3})$").also { m = it } != null -> out.add("${if (m!![1] == "1") "Highest" else "Lowest"} temperature last 6 h ${degF((if (m!![2] == "1") -1 else 1) * m!![3].toInt() / 10.0)}")
                r("^5(\\d)(\\d{3})$").also { m = it } != null -> {
                    val trend = listOf("rising", "rising", "rising", "rising", "steady", "falling", "falling", "falling", "falling", "steady").getOrElse(m!![1].toInt()) { "changed" }
                    out.add("Pressure $trend %.2f inHg in the last 3 h".format(m!![2].toInt() / 10.0 * 0.02953))
                }
                r("^4([01])(\\d{3})([01])(\\d{3})$").also { m = it } != null -> {
                    val g = m!!
                    out.add("24-hour high ${degF((if (g[1] == "1") -1 else 1) * g[2].toInt() / 10.0)}, low ${degF((if (g[3] == "1") -1 else 1) * g[4].toInt() / 10.0)}")
                }
                t == "CIG" && at(i + 1) != null -> {
                    i++
                    val v = Regex("^(\\d{3})V(\\d{3})$").find(tokens[i])?.groupValues
                    out.add(if (v != null) "Ceiling varying ${ft(v[1])} to ${ft(v[2])}" else "Ceiling ${tokens[i]}")
                }
                t == "VIS" && at(i + 1) != null -> { i++; out.add("Visibility ${tokens[i].replace("V", " to ")} miles") }
                t == "ACSL" -> out.add("Altocumulus standing lenticular clouds")
                t == "VIRGA" -> out.add("Virga (rain not reaching the ground)")
                t == "FROPA" -> out.add("Frontal passage")
                else -> out.add(expand(t))
            }
            i++
        }
        // merge leftover single words into one line so it reads naturally
        val merged = mutableListOf<String>()
        for (s in out) {
            if (s.split(" ").size == 1 && merged.isNotEmpty() && merged.last().split(" ").size < 6 && !s.any { it.isDigit() }) merged[merged.size - 1] += " ${s.lowercase()}"
            else merged.add(s)
        }
        return merged
    }

    /** METAR / SPECI → plain-English lines. */
    fun metar(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val parts = raw.split(Regex("\\sRMK\\s"))
        val toks = parts[0].trim().split(Regex("\\s+"))
        val out = mutableListOf<String>()
        var i = 0
        if (toks[i] == "METAR" || toks[i] == "SPECI") { if (toks[i] == "SPECI") out.add("Special (unscheduled) report"); i++ }
        val station = toks.getOrElse(i++) { "" }
        Regex("^(\\d{2})(\\d{2})(\\d{2})Z$").find(toks.getOrElse(i) { "" })?.groupValues?.let { tm ->
            out.add("$station, observed day ${tm[1]} at ${tm[2]}:${tm[3]} UTC"); i++
        }
        while (i < toks.size) {
            val t = toks[i]
            when {
                t == "AUTO" -> out.add("Fully automated report")
                t == "COR" -> out.add("Corrected report")
                t.matches(Regex("^\\d{3}V\\d{3}$")) -> out.add("Wind direction varying ${t.take(3)}° to ${t.substring(4)}°")
                t.matches(Regex("^R\\d{2}[LRC]?/.*")) -> {
                    val m = Regex("^R(\\d{2}[LRC]?)/([PM])?(\\d{4})(?:V([PM])?(\\d{4}))?FT").find(t)?.groupValues
                    out.add(if (m != null) "Runway ${m[1]} visual range ${when (m[2]) { "M" -> "below "; "P" -> "above "; else -> "" }}${"%,d".format(m[3].toInt())}${if (m[5].isNotEmpty()) "–" + "%,d".format(m[5].toInt()) else ""} ft" else t)
                }
                t.matches(Regex("^M?\\d{2}/(M?\\d{2})?$")) -> {
                    val (a, b) = t.split("/")
                    out.add("Temperature ${degF(tempC(a).toDouble())}" + (if (b.isNotEmpty()) ", dew point ${degF(tempC(b).toDouble())} (spread ${((tempC(a) - tempC(b)) * 9 / 5.0).roundToInt()}°F)" else ""))
                }
                t.matches(Regex("^A\\d{4}$")) -> out.add("Altimeter ${t.substring(1, 3)}.${t.substring(3)} inHg")
                t.matches(Regex("^Q\\d{4}$")) -> out.add("Altimeter ${inHg(t.substring(1).toDouble())}")
                t.matches(Regex("^\\d$")) && toks.getOrElse(i + 1) { "" }.endsWith("SM") -> {} // whole part of "1 1/2SM"
                else -> out.add(common(t, toks.getOrNull(i - 1)) ?: t)
            }
            i++
        }
        if (parts.size > 1) out.addAll(remarks(parts[1].trim().split(Regex("\\s+"))).map { "Remark: $it" })
        return out
    }

    data class Block(val title: String, val lines: MutableList<String> = mutableListOf())

    private val TAF_END = Regex("^(AUTOMATED|SENSOR|METWATCH|LAST|NO|AMDS|AFT|TIL|FROM|AND)$")

    /** TAF → periods with plain-English lines. */
    fun taf(raw: String): List<Block> {
        if (raw.isBlank()) return emptyList()
        val toks = raw.replace(Regex("^TAF\\s+(AMD|COR)?\\s*")) { if (it.value.contains("AMD")) "AMD " else "" }.trim().split(Regex("\\s+"))
        val periods = mutableListOf<Block>()
        var cur: Block? = null
        var i = 0
        val amended = toks[0] == "AMD"
        if (amended) i++
        val station = toks.getOrElse(i++) { "" }
        if (toks.getOrElse(i) { "" }.matches(Regex("^\\d{6}Z$"))) i++
        val header = station + if (amended) " (amended)" else ""
        Regex("^(\\d{2})(\\d{2})/(\\d{2})(\\d{2})$").find(toks.getOrElse(i) { "" })?.groupValues?.let { vt ->
            cur = Block("$header: day ${vt[1]} ${vt[2]}:00 to day ${vt[3]} ${vt[4]}:00 UTC").also { periods.add(it) }
            i++
        }
        fun span(s: String?): String {
            val m = Regex("^(\\d{2})(\\d{2})/(\\d{2})(\\d{2})$").find(s ?: "")?.groupValues ?: return s ?: ""
            return "day ${m[1]} ${m[2]}:00 to day ${m[3]} ${m[4]}:00 UTC"
        }
        while (i < toks.size) {
            val t = toks[i]
            val fm = Regex("^FM(\\d{2})(\\d{2})(\\d{2})$").find(t)?.groupValues
            val prob = Regex("^PROB(\\d{2})$").find(t)?.groupValues
            when {
                fm != null -> cur = Block("From day ${fm[1]} at ${fm[2]}:${fm[3]} UTC").also { periods.add(it) }
                t == "BECMG" -> { i++; cur = Block("Becoming, ${span(toks.getOrNull(i))}").also { periods.add(it) } }
                t == "TEMPO" -> { i++; cur = Block("Temporarily, ${span(toks.getOrNull(i))}").also { periods.add(it) } }
                prob != null -> {
                    val tempo = toks.getOrNull(i + 1) == "TEMPO"
                    if (tempo) i++
                    i++
                    cur = Block("${prob[1]}% chance${if (tempo) " (temporary)" else ""}, ${span(toks.getOrNull(i))}").also { periods.add(it) }
                }
                cur != null -> {
                    val c = cur!!
                    if (t.matches(Regex("^\\d$")) && toks.getOrElse(i + 1) { "" }.endsWith("SM")) { i++; continue }
                    when {
                        t.matches(Regex("^WS\\d{3}/\\d{5}KT$")) -> c.lines.add("Low-level wind shear at ${ft(t.substring(2, 5))}: wind ${t.substring(6, 9)}° at ${t.substring(9, 11).toInt()} kt")
                        t.matches(Regex("^QNH\\d{4}INS$")) -> c.lines.add("Lowest altimeter ${t.substring(3, 5)}.${t.substring(5, 7)} inHg")
                        t.matches(Regex("^5\\d{5}$")) -> c.lines.add("Turbulence forecast (military code)")
                        t.matches(Regex("^6\\d{5}$")) -> c.lines.add("Icing forecast (military code)")
                        t == "NSW" -> c.lines.add("No significant weather")
                        t.matches(Regex("^T[XN]M?\\d{2}/\\d{4}Z$")) -> {
                            val mm = Regex("^T([XN])(M?\\d{2})/(\\d{2})(\\d{2})Z$").find(t)!!.groupValues
                            c.lines.add("${if (mm[1] == "X") "High" else "Low"} temperature ${degF(tempC(mm[2]).toDouble())} at ${mm[4]}:00 UTC on day ${mm[3]}")
                        }
                        TAF_END.matches(t) -> c.lines.add(expand(toks.drop(i).joinToString(" ")))
                        else -> c.lines.add(common(t, toks.getOrNull(i - 1)) ?: expand(t))
                    }
                    if (TAF_END.matches(t)) break
                }
            }
            i++
        }
        return periods
    }
}
