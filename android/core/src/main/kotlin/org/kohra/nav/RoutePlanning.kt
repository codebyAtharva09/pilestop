package org.kohra.nav

import org.json.JSONObject
import org.kohra.geo.RoadAhead
import kotlin.math.cos
import kotlin.math.sqrt

/** The route preferences the driver can set while parked, and the Valhalla request options they become. */
data class RoutePrefs(val avoidTolls: Boolean = false, val avoidHighways: Boolean = false) {
    /**
     * Extra options merged into Ferrostar's Valhalla request. "alternates" asks for up to two more routes; Valhalla
     * returns them only when it finds sensible ones, and never for a trip with stops. use_tolls / use_highways are
     * Valhalla's own auto costing preferences (0 = avoid where possible, 0.5 = neutral, 1 = prefer).
     */
    fun valhallaOptions(): Map<String, Any> = mapOf(
        "units" to "kilometers",
        "directions_options" to mapOf("language" to "en-US"),
        "alternates" to ALTERNATES,
        "costing_options" to mapOf(
            "auto" to mapOf(
                "use_tolls" to if (avoidTolls) 0.0 else 0.5,
                "use_highways" to if (avoidHighways) 0.0 else 1.0,
            ),
        ),
    )

    companion object { const val ALTERNATES = 2 }
}

/** The two supported expressway stretches, by corridor id (data/corridors/<id>.geojson). */
object Corridors {
    private val NAMES = mapOf(
        "dme-nuh" to "Delhi–Mumbai Expressway near Nuh",
        "yew-mathura" to "Yamuna Expressway near Mathura",
    )

    fun name(id: String): String = NAMES[id] ?: id

    /** The carriageway lines of one corridor file. */
    fun lines(geojson: String): List<List<RoadAhead.Point>> {
        val features = JSONObject(geojson).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { i ->
            val g = features.getJSONObject(i).optJSONObject("geometry") ?: return@mapNotNull null
            if (g.optString("type") != "LineString") return@mapNotNull null
            val c = g.getJSONArray("coordinates")
            (0 until c.length()).map { j -> c.getJSONArray(j).let { RoadAhead.Point(it.getDouble(1), it.getDouble(0)) } }
        }
    }
}

/**
 * How much of a route runs on a supported corridor, where Kohra Alert gives fog warnings: measured from the real
 * route and corridor geometry, never estimated. A piece of the route counts when its middle lies within
 * [TOLERANCE_M] of a corridor carriageway (a little more than an expressway's width plus GPS-grade geometry error).
 */
object FogCoverage {
    const val TOLERANCE_M = 60.0
    private const val PIECE_M = 50.0

    data class Stretch(val corridorId: String, val metres: Double)

    /** Metres of [route] on each corridor that it uses, longest first; corridors it does not touch are left out. */
    fun along(route: List<RoadAhead.Point>, corridors: Map<String, List<List<RoadAhead.Point>>>): List<Stretch> {
        if (route.size < 2 || corridors.isEmpty()) return emptyList()
        val lat0 = route.sumOf { it.lat } / route.size
        val kx = 111_320.0 * cos(Math.toRadians(lat0))
        val ky = 110_540.0
        fun x(p: RoadAhead.Point) = p.lon * kx
        fun y(p: RoadAhead.Point) = p.lat * ky

        class Seg(val ax: Double, val ay: Double, val bx: Double, val by: Double)
        class Road(val id: String, val segs: List<Seg>, val minX: Double, val minY: Double, val maxX: Double, val maxY: Double)
        val roads = corridors.map { (id, lines) ->
            val segs = lines.flatMap { l -> l.zipWithNext { a, b -> Seg(x(a), y(a), x(b), y(b)) } }
            val xs = segs.flatMap { listOf(it.ax, it.bx) }
            val ys = segs.flatMap { listOf(it.ay, it.by) }
            Road(id, segs, (xs.minOrNull() ?: 0.0) - TOLERANCE_M, (ys.minOrNull() ?: 0.0) - TOLERANCE_M,
                (xs.maxOrNull() ?: 0.0) + TOLERANCE_M, (ys.maxOrNull() ?: 0.0) + TOLERANCE_M)
        }.filter { it.segs.isNotEmpty() }

        val metres = mutableMapOf<String, Double>()
        for ((a, b) in route.zipWithNext()) {
            val ax = x(a); val ay = y(a); val bx = x(b); val by = y(b)
            val len = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
            if (len == 0.0) continue
            val pieces = maxOf(1, Math.ceil(len / PIECE_M).toInt())
            for (k in 0 until pieces) {
                val t = (k + 0.5) / pieces
                val px = ax + (bx - ax) * t
                val py = ay + (by - ay) * t
                val road = roads.firstOrNull { r ->
                    px >= r.minX && px <= r.maxX && py >= r.minY && py <= r.maxY &&
                        r.segs.any { s -> distance(px, py, s.ax, s.ay, s.bx, s.by) <= TOLERANCE_M }
                } ?: continue
                metres[road.id] = (metres[road.id] ?: 0.0) + len / pieces
            }
        }
        return metres.map { Stretch(it.key, it.value) }.sortedByDescending { it.metres }
    }

    /**
     * The corridors that [route] comes within [radiusM] of without being measured on them. The bundled corridor
     * shapes are approximate (hand-placed, see README), so a route on the real expressway can run beside the drawn
     * line instead of on it: the screen then says the route passes that stretch and that coverage is not measured.
     */
    const val NEAR_M = 3_000.0
    fun passesNear(route: List<RoadAhead.Point>, corridors: Map<String, List<List<RoadAhead.Point>>>, radiusM: Double = NEAR_M): Set<String> {
        if (route.isEmpty()) return emptySet()
        val lat0 = route.sumOf { it.lat } / route.size
        val kx = 111_320.0 * cos(Math.toRadians(lat0))
        val ky = 110_540.0
        val out = mutableSetOf<String>()
        for ((id, lines) in corridors) {
            val pts = lines.flatten()
            if (pts.isEmpty()) continue
            val minLat = pts.minOf { it.lat } - radiusM / ky; val maxLat = pts.maxOf { it.lat } + radiusM / ky
            val minLon = pts.minOf { it.lon } - radiusM / kx; val maxLon = pts.maxOf { it.lon } + radiusM / kx
            val segs = lines.flatMap { l -> l.zipWithNext() }
            val hit = route.zipWithNext().any { (a, b) ->
                val inBox = { p: RoadAhead.Point -> p.lat in minLat..maxLat && p.lon in minLon..maxLon }
                if (!inBox(a) && !inBox(b)) return@any false
                val n = maxOf(1, Math.ceil(sqrt(((b.lat - a.lat) * ky).let { it * it } + ((b.lon - a.lon) * kx).let { it * it }) / 200.0).toInt())
                (0..n).any { k ->
                    val t = k.toDouble() / n
                    val px = (a.lon + (b.lon - a.lon) * t) * kx; val py = (a.lat + (b.lat - a.lat) * t) * ky
                    segs.any { (s, e) -> distance(px, py, s.lon * kx, s.lat * ky, e.lon * kx, e.lat * ky) <= radiusM }
                }
            }
            if (hit) out += id
        }
        return out
    }

    private fun distance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx - px; val cy = ay + t * dy - py
        return sqrt(cx * cx + cy * cy)
    }
}
