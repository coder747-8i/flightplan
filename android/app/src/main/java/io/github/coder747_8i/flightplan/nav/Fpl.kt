package io.github.coder747_8i.flightplan.nav

import io.github.coder747_8i.flightplan.data.Waypoint
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Garmin .fpl flight plans (what Garmin Pilot, ForeFlight and the web app export): a
 * waypoint-table of identifiers with coordinates, and a route that lists them in order.
 */
object Fpl {
    data class Parsed(val name: String, val waypoints: List<Waypoint>)

    fun parse(input: InputStream): Parsed {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // no external entities or DTDs from an imported file
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { isExpandEntityReferences = false }
        }
        val doc = f.newDocumentBuilder().parse(input)
        fun Element.child(tag: String): String =
            getElementsByTagName(tag).let { if (it.length > 0) it.item(0).textContent.trim() else "" }

        val table = LinkedHashMap<String, Waypoint>()
        val wpNodes = doc.getElementsByTagName("waypoint")
        for (i in 0 until wpNodes.length) {
            val e = wpNodes.item(i) as Element
            val id = e.child("identifier")
            val lat = e.child("lat").toDoubleOrNull()
            val lon = e.child("lon").toDoubleOrNull()
            if (id.isEmpty() || lat == null || lon == null) continue
            val kind = when (e.child("type")) {
                "AIRPORT" -> "airport"
                "VOR", "NDB" -> "navaid"
                "USER WAYPOINT" -> "coord"
                else -> "fix"
            }
            table[id] = Waypoint(kind = kind, id = id, name = e.child("comment"), lat = lat, lon = lon, uid = "fpl${table.size}")
        }
        val order = mutableListOf<String>()
        val rp = doc.getElementsByTagName("route-point")
        for (i in 0 until rp.length) order.add((rp.item(i) as Element).child("waypoint-identifier"))
        val wps = if (order.isNotEmpty()) order.mapIndexedNotNull { i, id -> table[id]?.copy(uid = "fpl$i") } else table.values.toList()
        val rn = doc.getElementsByTagName("route-name")
        val name = (if (rn.length > 0) rn.item(0).textContent.trim() else "").ifEmpty { wps.joinToString(" ") { it.id } }
        return Parsed(name, wps)
    }
}
