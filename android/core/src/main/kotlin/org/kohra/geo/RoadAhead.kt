package org.kohra.geo

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where on the road "about N metres ahead" is, for drawing a warning on the map. An alert carries a
 * distance, not coordinates, so the phone walks that distance forward along its own carriageway.
 * The result is approximate (the distance is rounded to 500 m, 1, 2 or 3 km) and is only for display:
 * it never decides anything.
 */
class RoadAhead(corridorGeoJson: List<String>) {
    data class Point(val lat: Double, val lon: Double)
    data class Ahead(val stop: Point, val path: List<Point>)

    private class Line(val pts: List<Point>, val chainage: DoubleArray)

    private val lines: List<Line> = corridorGeoJson.flatMap { text ->
        val features = JSONObject(text).getJSONArray("features")
        (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val props = f.optJSONObject("properties") ?: return@mapNotNull null
            if (!props.has("dir") || !props.has("chainageM")) return@mapNotNull null
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val ch = props.getJSONArray("chainageM")
            Line(
                (0 until c.length()).map { Point(c.getJSONArray(it).getDouble(1), c.getJSONArray(it).getDouble(0)) },
                DoubleArray(ch.length()) { ch.getDouble(it) },
            )
        }
    }

    /** Null when the position is not on a known carriageway (within 60 m, travelling its way). */
    fun from(lat: Double, lon: Double, headingDeg: Float?, distanceM: Int): Ahead? {
        var best: Pair<Line, Int>? = null
        var bestDist = MAX_OFF_ROAD_M
        for (line in lines) {
            for (i in line.pts.indices) {
                val d = metres(lat, lon, line.pts[i])
                if (d >= bestDist) continue
                if (headingDeg != null && angle(bearing(line, i), headingDeg.toDouble()) > 60) continue
                best = line to i
                bestDist = d
            }
        }
        val (line, start) = best ?: return null
        val target = line.chainage[start] + distanceM
        var end = start
        while (end < line.pts.size - 1 && line.chainage[end] < target) end++
        return Ahead(line.pts[end], line.pts.subList(start, end + 1))
    }

    private fun bearing(line: Line, i: Int): Double {
        val a = line.pts[if (i < line.pts.size - 1) i else i - 1]
        val b = line.pts[if (i < line.pts.size - 1) i + 1 else i]
        val dl = Math.toRadians(b.lon - a.lon)
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    private fun angle(a: Double, b: Double): Double = abs(a - b).mod(360.0).let { if (it > 180) 360 - it else it }

    companion object {
        private const val M_PER_DEG = 111_195.0
        private const val MAX_OFF_ROAD_M = 60.0

        private fun metres(lat: Double, lon: Double, p: Point): Double =
            hypot((p.lon - lon) * M_PER_DEG * cos(Math.toRadians(lat)), (p.lat - lat) * M_PER_DEG)

        /** Road distance from [position] to the stop, along the drawn stretch. Null once the position has left it. */
        fun remainingM(ahead: Ahead, position: Point): Int? {
            val off = ahead.path.map { metres(position.lat, position.lon, it) }
            val nearest = off.indices.minByOrNull { off[it] } ?: return null
            if (off[nearest] > MAX_OFF_ROAD_M) return null
            return ahead.path.subList(nearest, ahead.path.size).zipWithNext { a, b -> metres(a.lat, a.lon, b) }.sum().roundToInt()
        }
    }
}
