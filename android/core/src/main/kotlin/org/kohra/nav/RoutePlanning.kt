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

    private val SHORT = mapOf("dme-nuh" to "Delhi–Mumbai Expy", "yew-mathura" to "Yamuna Expy")
    /** A name for a narrow slot (the moving navigation dashboard): "Delhi–Mumbai Expy". */
    fun shortName(id: String): String = SHORT[id] ?: id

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

    /**
     * Where one position is against the corridors: [on] is the corridor whose drawn line it is within [TOLERANCE_M] of (the
     * nearest one), [near] those it is within [radiusM] of but not on. The drawn lines are approximate, so "near" is exactly
     * the case where it is uncertain whether the vehicle is on the monitored road.
     */
    data class Here(val on: String?, val near: Set<String>)

    fun at(p: RoadAhead.Point?, corridors: Map<String, List<List<RoadAhead.Point>>>, radiusM: Double = NEAR_M): Here {
        if (p == null || corridors.isEmpty()) return Here(null, emptySet())
        val ky = 110_540.0
        val kx = 111_320.0 * cos(Math.toRadians(p.lat))
        var on: String? = null
        var onDist = Double.MAX_VALUE
        val near = mutableSetOf<String>()
        for ((id, lines) in corridors) {
            var best = Double.MAX_VALUE
            for (l in lines) for ((s, e) in l.zipWithNext()) {
                val d = distance(p.lon * kx, p.lat * ky, s.lon * kx, s.lat * ky, e.lon * kx, e.lat * ky)
                if (d < best) best = d
            }
            if (best <= TOLERANCE_M) { if (best < onDist) { on = id; onDist = best } }
            else if (best <= radiusM) near += id
        }
        return Here(on, near)
    }

    private fun distance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx - px; val cy = ay + t * dy - py
        return sqrt(cx * cx + cy * cy)
    }
}

/** Flat-earth helpers for short distances (metres), good to well under 1 % over a few kilometres. */
internal object Local {
    fun metres(a: RoadAhead.Point, b: RoadAhead.Point): Double {
        val kx = 111_320.0 * cos(Math.toRadians((a.lat + b.lat) / 2))
        val dx = (b.lon - a.lon) * kx
        val dy = (b.lat - a.lat) * 110_540.0
        return sqrt(dx * dx + dy * dy)
    }

    fun along(a: RoadAhead.Point, b: RoadAhead.Point, t: Double) =
        RoadAhead.Point(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)

    fun length(line: List<RoadAhead.Point>) = line.zipWithNext { a, b -> metres(a, b) }.sum()

    /** The point [m] metres along [line] (clamped to its ends). */
    fun at(line: List<RoadAhead.Point>, m: Double): RoadAhead.Point {
        var left = m.coerceAtLeast(0.0)
        for ((a, b) in line.zipWithNext()) {
            val d = metres(a, b)
            if (left <= d && d > 0) return along(a, b, left / d)
            left -= d
        }
        return line.last()
    }

    /** [n] + 1 points evenly spaced along [line], from start to end, in one pass (long routes have many vertices). */
    fun samples(line: List<RoadAhead.Point>, n: Int): List<RoadAhead.Point> {
        if (line.size < 2) return line
        val total = length(line)
        val out = ArrayList<RoadAhead.Point>(n + 1)
        var k = 0
        var walked = 0.0
        for ((a, b) in line.zipWithNext()) {
            val d = metres(a, b)
            while (k <= n && total * k / n <= walked + d) {
                val want = total * k / n
                out += if (d > 0) along(a, b, ((want - walked) / d).coerceIn(0.0, 1.0)) else a
                k++
            }
            walked += d
        }
        while (out.size < n + 1) out += line.last()
        return out
    }

    /** The first [m] metres of [line]. */
    fun head(line: List<RoadAhead.Point>, m: Double): List<RoadAhead.Point> {
        if (line.size < 2) return line
        val out = mutableListOf(line.first())
        var left = m
        for ((a, b) in line.zipWithNext()) {
            val d = metres(a, b)
            if (d >= left) { if (d > 0) out += along(a, b, left / d); return out }
            out += b
            left -= d
        }
        return out
    }

    /** The last [m] metres of [line]. */
    fun tail(line: List<RoadAhead.Point>, m: Double): List<RoadAhead.Point> = head(line.reversed(), m).reversed()
}

/**
 * Where each route choice's time callout floats: the picked route's at the middle of its length, another route's
 * where it runs furthest from the picked one (so the bubble sits on the part that is different). The text is the
 * router's own estimate; another route also shows its difference from the picked one ("+34 min").
 */
object RouteCallouts {
    private const val EDGE_MARGIN = 0.12
    private const val GAP_SHARE = 0.22   // of the area's longer side: roughly a bubble's width plus air

    fun anchor(lines: List<List<RoadAhead.Point>>, index: Int, selected: Int, taken: List<RoadAhead.Point> = emptyList()): RoadAhead.Point? {
        val line = lines.getOrNull(index)?.takeIf { it.size >= 2 } ?: return null
        val picked = lines.getOrNull(selected)
        if (index == selected || picked == null || picked.size < 2) return Local.samples(line, 2)[1]
        val pickedPts = Local.samples(picked, 200)
        // keep the bubble off the edges of the area all the routes cover: the map is fitted to it, so a point at the
        // very edge would put the wide label half off screen
        val all = lines.flatten()
        val dLat = (all.maxOf { it.lat } - all.minOf { it.lat }) * EDGE_MARGIN
        val dLon = (all.maxOf { it.lon } - all.minOf { it.lon }) * EDGE_MARGIN
        val minLat = all.minOf { it.lat } + dLat; val maxLat = all.maxOf { it.lat } - dLat
        val minLon = all.minOf { it.lon } + dLon; val maxLon = all.maxOf { it.lon } - dLon
        val sample = Local.samples(line, 40)
        val inside = sample.filter { it.lat in minLat..maxLat && it.lon in minLon..maxLon }
        val candidates = inside.ifEmpty { sample }
        // and apart from the bubbles already placed (two routes sharing a corridor would otherwise stack theirs)
        val gap = GAP_SHARE * maxOf(Local.metres(RoadAhead.Point(minLat - dLat, minLon - dLon), RoadAhead.Point(maxLat + dLat, minLon - dLon)),
            Local.metres(RoadAhead.Point(minLat - dLat, minLon - dLon), RoadAhead.Point(minLat - dLat, maxLon + dLon)))
        val free = candidates.filter { c -> taken.none { Local.metres(c, it) < gap } }
        return (free.ifEmpty { candidates }).maxByOrNull { p -> pickedPts.minOf { Local.metres(p, it) } }
    }

    fun label(durationS: Double, selectedDurationS: Double, isSelected: Boolean, duration: (Double) -> String): String {
        if (isSelected) return duration(durationS)
        // the difference of the minutes as shown, so "6 min" next to a "5 min" route never reads "same time"
        val diffMin = Math.round(durationS / 60.0) - Math.round(selectedDurationS / 60.0)
        return when {
            diffMin > 0 -> "${duration(durationS)} · +$diffMin min"
            diffMin < 0 -> "${duration(durationS)} · −${-diffMin} min"
            else -> "${duration(durationS)} · same time"
        }
    }
}

/**
 * The arrow drawn on the road at the next turn: the last [BEFORE_M] metres into the maneuver and the first
 * [AFTER_M] metres out of it, from the route's own step geometry, with a head at the end pointing the way out.
 */
object ManeuverArrow {
    const val BEFORE_M = 45.0
    const val AFTER_M = 30.0
    const val HEAD_M = 12.0

    data class Arrow(val shaft: List<RoadAhead.Point>, val head: List<RoadAhead.Point>)

    fun build(into: List<RoadAhead.Point>, out: List<RoadAhead.Point>): Arrow? {
        if (into.size < 2 || out.size < 2) return null
        val shaft = Local.tail(into, BEFORE_M) + Local.head(out, AFTER_M).drop(1)
        if (shaft.size < 2 || Local.length(shaft) < 10.0) return null
        val tip = shaft.last()
        val back = Local.at(shaft, Local.length(shaft) - HEAD_M)
        // the head: two short sides from the tip, 35° either side of the way back along the shaft
        val kx = 111_320.0 * cos(Math.toRadians(tip.lat))
        val ky = 110_540.0
        val bx = (back.lon - tip.lon) * kx
        val by = (back.lat - tip.lat) * ky
        val len = sqrt(bx * bx + by * by).takeIf { it > 0 } ?: return null
        fun side(deg: Double): RoadAhead.Point {
            val r = Math.toRadians(deg)
            val x = (bx * kotlin.math.cos(r) - by * kotlin.math.sin(r)) / len * HEAD_M
            val y = (bx * kotlin.math.sin(r) + by * kotlin.math.cos(r)) / len * HEAD_M
            return RoadAhead.Point(tip.lat + y / ky, tip.lon + x / kx)
        }
        return Arrow(shaft, listOf(side(35.0), tip, side(-35.0)))
    }
}
