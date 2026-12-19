package org.kohra.geo

import kotlin.math.cos
import kotlin.math.hypot

/**
 * Corridors whose drawing in the app is an approximation laid over a base map that has no road data there (the
 * DME-Nuh corridor: OpenFreeMap has no motorway features along it). The map then shows the dashed corridor and says so.
 * This is a note about the map's data; it says nothing about the physical road.
 */
object LimitedDetail {
    val CORRIDORS = setOf("dme-nuh")
    const val NEAR_M = 300.0
    const val NOTICE = "Limited map detail \u2014 Approximate monitored corridor shown."
    /** The same notice for a moving vehicle: it still says the corridor drawn is approximate. */
    const val NOTICE_SHORT = "Limited map detail: corridor approximate"

    /** True when [position] is within [NEAR_M] of one of the [CORRIDORS] in [lines] (corridor id to its lines). */
    fun applies(position: RoadAhead.Point?, lines: Map<String, List<List<RoadAhead.Point>>>): Boolean {
        if (position == null) return false
        return CORRIDORS.any { id -> lines[id]?.any { distanceM(position, it) <= NEAR_M } == true }
    }

    private fun distanceM(p: RoadAhead.Point, line: List<RoadAhead.Point>): Double {
        if (line.size < 2) return Double.MAX_VALUE
        val ky = 111_320.0
        val kx = ky * cos(Math.toRadians(p.lat))
        var best = Double.MAX_VALUE
        for (i in 0 until line.size - 1) {
            val ax = (line[i].lon - p.lon) * kx; val ay = (line[i].lat - p.lat) * ky
            val bx = (line[i + 1].lon - p.lon) * kx; val by = (line[i + 1].lat - p.lat) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            best = minOf(best, hypot(ax + t * dx, ay + t * dy))
        }
        return best
    }
}
