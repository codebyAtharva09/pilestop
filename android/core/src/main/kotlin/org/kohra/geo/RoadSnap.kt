package org.kohra.geo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import org.kohra.weather.HazardGuidance
import org.kohra.weather.HazardGuidance.Point

/**
 * Keeps the vehicle on the road and follows the road ahead, from road lines the map has already drawn (nothing is asked of any server).
 *
 * [snap] puts a GPS position on the nearest road that runs the way the vehicle is heading; [pathAhead] walks along that road, through
 * the junctions where it carries on (always the smallest turn), so a bend in the road is a bend in the path. [slice] cuts a stretch out
 * of a path by distance, so a stretch of fog can be drawn on the road itself. The road lines only cover what the map has loaded: a
 * path stops where the known roads stop, and callers must not pretend otherwise.
 */
object RoadSnap {
    /** A position on a road line: [point] on the road, [bearingDeg] the way the vehicle runs along it, and where it is. */
    data class Snap(val point: Point, val bearingDeg: Double, val road: Int, val segment: Int, val forward: Boolean, val offsetM: Double)

    private const val M_PER_DEG = 111_195.0
    private const val TURN_M_PER_DEG = 0.7

    private fun diff(a: Double, b: Double): Double { val d = abs(((a - b) % 360 + 540) % 360 - 180); return d }
    private fun len(a: Point, b: Point) = HazardGuidance.haversineM(a, b)

    /**
     * The nearest road within [maxOffsetM] of [p] whose direction (either way along it) is within [maxTurnDeg] of [headingDeg].
     * With no heading, the nearest road at all, and the bearing is along the line as drawn.
     */
    fun snap(roads: List<List<Point>>, p: Point, headingDeg: Double?, maxOffsetM: Double = 25.0, maxTurnDeg: Double = 50.0): Snap? {
        val kx = M_PER_DEG * cos(Math.toRadians(p.lat))
        var best: Snap? = null
        var bestScore = Double.MAX_VALUE
        for ((ri, line) in roads.withIndex()) {
            for (i in 0 until line.size - 1) {
                val a = line[i]; val b = line[i + 1]
                val ax = (a.lon - p.lon) * kx; val ay = (a.lat - p.lat) * M_PER_DEG
                val bx = (b.lon - p.lon) * kx; val by = (b.lat - p.lat) * M_PER_DEG
                val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
                if (l2 < 1e-6) continue
                val t = (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
                val off = hypot(ax + t * dx, ay + t * dy)
                if (off > maxOffsetM) continue
                val along = HazardGuidance.bearing(a, b)
                val fwd: Boolean
                var turn = 0.0
                if (headingDeg == null) fwd = true
                else {
                    val back = (along + 180) % 360
                    val tf = diff(along, headingDeg); val tb = diff(back, headingDeg)
                    if (minOf(tf, tb) > maxTurnDeg) continue
                    fwd = tf <= tb
                    turn = minOf(tf, tb)
                }
                // at a junction two roads are both within a few metres: the one the vehicle is pointing along wins (each degree off counts as
                // [TURN_M_PER_DEG] metres), so the yellow line and the arrow follow the road being driven, not a crossing one
                val score = off + turn * TURN_M_PER_DEG
                if (score >= bestScore) continue
                bestScore = score
                val q = Point(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
                best = Snap(q, if (fwd) along else (along + 180) % 360, ri, i, fwd, off)
            }
        }
        return best
    }

    /**
     * The road ahead of [from], [lengthM] long at most: points from the snapped position onwards, along the road and on through
     * junctions where another road line starts within [joinM], taking the smallest turn (at most [maxTurnDeg], so a right-angle bend is followed but a U-turn is not). Stops where the known
     * roads stop. The first point is the snapped position itself.
     */
    fun pathAhead(roads: List<List<Point>>, from: Snap, lengthM: Double, joinM: Double = 30.0, maxTurnDeg: Double = 135.0, straightDeg: Double = Double.MAX_VALUE): List<Point> {
        val out = ArrayList<Point>(); out.add(from.point)
        var road = from.road; var seg = from.segment; var fwd = from.forward
        var total = 0.0; var steps = 0
        val seen = HashSet<Long>()
        var cur = from.point
        var index: VertexGrid? = null
        while (total < lengthM && steps++ < 20_000) {
            val line = roads[road]
            // the end of this segment in the direction of travel
            val endIdx = if (fwd) seg + 1 else seg
            val end = line[endIdx]
            total += len(cur, end); out.add(end); cur = end
            if (total >= lengthM) break
            val nextSeg = if (fwd) seg + 1 else seg - 1
            if (nextSeg in 0 until line.size - 1) { seg = nextSeg; continue }
            // the line ends here: carry on to another road line that starts (or passes) within joinM, with the smallest turn
            val outBearing = if (out.size >= 2) HazardGuidance.bearing(out[out.size - 2], end) else from.bearingDeg
            var bestTurn = Double.MAX_VALUE; var bestGap = Double.MAX_VALUE; var bestRoad = -1; var bestSeg = 0; var bestFwd = true
            val roadsHere = HashSet<Int>()
            val grid = index ?: buildIndex(roads, joinM).also { index = it }
            for (hit in grid.near(end)) {
                val ri = (hit shr 24).toInt(); val vi = (hit and 0xFFFFFF).toInt()
                if (ri == road) continue
                val other = roads[ri]
                val gap = len(other[vi], end)
                if (gap > joinM) continue
                roadsHere.add(ri)
                if (vi < other.size - 1) {
                    val t = diff(HazardGuidance.bearing(other[vi], other[vi + 1]), outBearing)
                    if (t < bestTurn || (t == bestTurn && gap < bestGap)) { bestTurn = t; bestGap = gap; bestRoad = ri; bestSeg = vi; bestFwd = true }
                }
                if (vi > 0) {
                    val t = diff(HazardGuidance.bearing(other[vi], other[vi - 1]), outBearing)
                    if (t < bestTurn || (t == bestTurn && gap < bestGap)) { bestTurn = t; bestGap = gap; bestRoad = ri; bestSeg = vi - 1; bestFwd = false }
                }
            }
            if (bestRoad < 0 || bestTurn > maxTurnDeg) break
            // several roads meet here and none carries straight on: which one the driver takes is not known, so the path stops (it grows once he is past)
            if (bestTurn > straightDeg && roadsHere.size > 1) break
            val key = bestRoad.toLong() * 1_000_000L + bestSeg * 2 + if (bestFwd) 1 else 0
            if (!seen.add(key)) break
            road = bestRoad; seg = bestSeg; fwd = bestFwd
            // step onto the new line's start point so the path stays connected
            val startPt = if (fwd) roads[road][seg] else roads[road][seg + 1]
            total += len(cur, startPt); out.add(startPt); cur = startPt
        }
        return out
    }

    /** Road vertices by map cell, so that "which roads start near here" does not look at every road (a city view holds thousands of lines). */
    private class VertexGrid(val cellDeg: Double) {
        val cells = HashMap<Long, MutableList<Long>>()
        fun key(latCell: Long, lonCell: Long) = latCell * 4_000_000L + lonCell
        fun add(p: Point, packed: Long) { cells.getOrPut(key(Math.floor(p.lat / cellDeg).toLong(), Math.floor(p.lon / cellDeg).toLong())) { ArrayList(2) }.add(packed) }
        fun near(p: Point): List<Long> {
            val la = Math.floor(p.lat / cellDeg).toLong(); val lo = Math.floor(p.lon / cellDeg).toLong()
            val out = ArrayList<Long>()
            for (dy in -1L..1L) for (dx in -1L..1L) cells[key(la + dy, lo + dx)]?.let { out.addAll(it) }
            return out
        }
    }

    private fun buildIndex(roads: List<List<Point>>, joinM: Double): VertexGrid {
        val g = VertexGrid(maxOf(joinM, 10.0) * 1.2 / M_PER_DEG)
        for ((ri, line) in roads.withIndex()) for (vi in line.indices) g.add(line[vi], (ri.toLong() shl 24) or vi.toLong())
        return g
    }

    /** Length of the path in metres. */
    fun length(path: List<Point>): Double = (0 until path.size - 1).sumOf { len(path[it], path[it + 1]) }

    /** The part of [path] between [fromM] and [toM] along it (empty when the path is shorter than [fromM]). */
    fun slice(path: List<Point>, fromM: Double, toM: Double): List<Point> {
        if (path.size < 2 || toM <= fromM) return emptyList()
        val out = ArrayList<Point>(); var acc = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]; val b = path[i + 1]; val l = len(a, b)
            if (l <= 0.0) continue
            val s = acc; val e = acc + l
            if (e > fromM && s < toM) {
                val t0 = ((fromM - s) / l).coerceIn(0.0, 1.0); val t1 = ((toM - s) / l).coerceIn(0.0, 1.0)
                val p0 = Point(a.lat + t0 * (b.lat - a.lat), a.lon + t0 * (b.lon - a.lon))
                val p1 = Point(a.lat + t1 * (b.lat - a.lat), a.lon + t1 * (b.lon - a.lon))
                if (out.isEmpty()) out.add(p0)
                out.add(p1)
            }
            acc = e
            if (acc >= toM) break
        }
        return if (out.size >= 2) out else emptyList()
    }

    /** Where [p] falls on [path]: [alongM] from the start of the path, [offsetM] from the line, and the point on it. */
    data class OnPath(val alongM: Double, val offsetM: Double, val point: Point)

    /** The nearest point of [path] to [p] (null for a path under two points). */
    fun project(path: List<Point>, p: Point): OnPath? {
        if (path.size < 2) return null
        val kx = M_PER_DEG * cos(Math.toRadians(p.lat))
        var best: OnPath? = null; var acc = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]; val b = path[i + 1]
            val ax = (a.lon - p.lon) * kx; val ay = (a.lat - p.lat) * M_PER_DEG
            val bx = (b.lon - p.lon) * kx; val by = (b.lat - p.lat) * M_PER_DEG
            val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
            val segLen = len(a, b)
            if (l2 >= 1e-6) {
                val t = (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
                val off = hypot(ax + t * dx, ay + t * dy)
                if (best == null || off < best.offsetM) best = OnPath(acc + t * segLen, off, Point(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon)))
            }
            acc += segLen
        }
        return best
    }

    /**
     * Grows a road path that has been drawn once ([latched]) with the road [ahead] of the vehicle, without ever changing what is already
     * there: only the part of [ahead] beyond the end of [latched] is added, and only when [ahead] runs through the end of [latched]
     * (within [joinM]). This is what keeps a yellow line or a red dot from jumping when the map loads other tiles or the position wobbles.
     */
    fun extend(latched: List<Point>, ahead: List<Point>, joinM: Double = 30.0): List<Point> {
        if (latched.size < 2 || ahead.size < 2) return latched
        val end = latched.last()
        val i = ahead.indexOfFirst { len(it, end) <= joinM }
        if (i < 0) return latched
        // the first vertex of [ahead] beyond the join that is really further on
        val tail = ahead.drop(i + 1)
        return if (tail.isEmpty()) latched else latched + tail
    }

    /**
     * [snap] that does not give up: a strict match first, then a wider one (a road line the map drew simplified or a little off), and then the
     * road the vehicle was last on ([lastPath], the road ahead of its last good match): the vehicle is kept ON that road for as long as the
     * position stays within [holdM] of it. The third kind has no road index ([Snap.road] is -1): it is for drawing the vehicle only.
     */
    fun snapSticky(roads: List<List<Point>>, p: Point, headingDeg: Double?, lastPath: List<Point>, lastBearing: Double?, holdM: Double = 150.0): Snap? {
        snap(roads, p, headingDeg, maxOffsetM = 35.0, maxTurnDeg = 70.0)?.let { return it }
        snap(roads, p, headingDeg, maxOffsetM = 90.0, maxTurnDeg = 110.0)?.let { return it }
        val on = project(lastPath, p)?.takeIf { it.offsetM <= holdM } ?: return null
        return Snap(on.point, lastBearing ?: headingDeg ?: 0.0, -1, 0, true, on.offsetM)
    }

    /**
     * Cuts [path] where it turns away from the way the vehicle is going: from the first point that is [minDistM] or more from the start and
     * whose direction from the start differs from [headingDeg] by more than [maxDevDeg]. A slip road or a loop at an interchange turns away at once;
     * a highway does not. The path simply stops there and grows again as the vehicle drives on (see [extend]).
     */
    fun trimToCorridor(path: List<Point>, headingDeg: Double, maxDevDeg: Double = 35.0, minDistM: Double = 150.0, maxBendDeg: Double = 60.0): List<Point> {
        if (path.size < 2) return path
        val o = path[0]
        // a highway does not jog: at the first sharp corner between two real segments the path stops (a jog is another road, an interchange or a cross street)
        var prevBearing: Double? = null
        for (i in 1 until path.size) {
            if (len(path[i - 1], path[i]) < 15.0) continue
            val b = HazardGuidance.bearing(path[i - 1], path[i])
            val pb = prevBearing
            if (pb != null && diff(b, pb) > maxBendDeg) return if (i >= 2) path.subList(0, i) else listOf(path[0])
            prevBearing = b
        }
        for (i in 1 until path.size) {
            if (len(o, path[i]) < minDistM) continue
            if (diff(HazardGuidance.bearing(o, path[i]), headingDeg) > maxDevDeg) {
                // keep the stretch before it
                return if (i >= 2) path.subList(0, i) else listOf(path[0])
            }
        }
        return path
    }
}
