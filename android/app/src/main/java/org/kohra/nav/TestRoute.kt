package org.kohra.nav

import org.kohra.geo.RoadAhead
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import kotlin.math.cos
import kotlin.math.hypot

/**
 * A testing aid for debug builds only (it is offered only where [org.kohra.ui.isDebuggable] is true): a navigation route made
 * from a polyline instead of from the router. It exists because the router's roads do not lie on the hand-drawn corridor
 * lines, so a real route can never stay "on" a corridor, and a simulated drive along the corridor would make Ferrostar
 * re-route again and again. With this route a simulated trace can follow the corridor for as long as it likes, and no router
 * is called. It carries nothing to AWS and says SYNTHETIC wherever it is shown.
 */
object TestRoute {
    const val NAME = "SYNTHETIC test route"
    private const val SPEED_MS = 22.0          // about 80 km/h, for the time estimate
    /** The long-trip layout case: its length is whatever the lead makes it, its time exactly this (1 h 27 min), to review the trip bar. */
    const val LONG_TRIP_S = 87 * 60.0
    private const val ARRIVAL_M = 300.0

    /** [line] from index [from] on, with [leadM] of straight road added before its first point (null: none). */
    fun build(line: List<RoadAhead.Point>, from: Int = 0, leadM: Double = 0.0, totalSeconds: Double? = null): Route? {
        val tail = line.drop(from.coerceIn(0, (line.size - 2).coerceAtLeast(0)))
        if (tail.size < 2) return null
        val pts = lead(tail, leadM) + tail
        val coords = pts.map { GeographicCoordinate(it.lat, it.lon) }
        val total = length(pts)
        // the last ARRIVAL_M metres are the arrival step
        var acc = 0.0
        var cut = pts.size - 1
        for (i in pts.indices.reversed().drop(1)) {
            acc += dist(pts[i], pts[i + 1])
            if (acc >= ARRIVAL_M) { cut = i; break }
            cut = i
        }
        val main = coords.subList(0, cut + 1)
        val last = coords.subList(cut, coords.size)
        fun content(text: String, type: ManeuverType, mod: ManeuverModifier) =
            VisualInstructionContent(text, type, mod, null, emptyList(), emptyList())
        val speed = if (totalSeconds != null && total > 0) total / totalSeconds else SPEED_MS
        fun step(geometry: List<GeographicCoordinate>, text: String, type: ManeuverType) = RouteStep(
            geometry, length(geometry.map { RoadAhead.Point(it.lat, it.lng) }), length(geometry.map { RoadAhead.Point(it.lat, it.lng) }) / speed,
            NAME, emptyList(), text,
            listOf(VisualInstruction(content(text, type, ManeuverModifier.STRAIGHT), null, null, 100_000.0)),
            emptyList(), emptyList(), emptyList(),
        )
        val steps = listOf(step(main, "Continue straight", ManeuverType.CONTINUE), step(last, "You have arrived", ManeuverType.ARRIVE))
        val bbox = BoundingBox(
            GeographicCoordinate(pts.minOf { it.lat }, pts.minOf { it.lon }), GeographicCoordinate(pts.maxOf { it.lat }, pts.maxOf { it.lon }),
        )
        return Route(coords, bbox, total, listOf(Waypoint(coords.last(), WaypointKind.BREAK)), steps)
    }

    /** Straight points before [tail]'s first one, on the line that continues its first segment backwards, every 25 m. */
    private fun lead(tail: List<RoadAhead.Point>, leadM: Double): List<RoadAhead.Point> {
        if (leadM <= 0.0) return emptyList()
        val a = tail[0]; val b = tail[1]
        val ky = 111_320.0; val kx = ky * cos(Math.toRadians(a.lat))
        val dx = (b.lon - a.lon) * kx; val dy = (b.lat - a.lat) * ky
        val len = hypot(dx, dy).takeIf { it > 0.0 } ?: return emptyList()
        val n = (leadM / 25.0).toInt()
        return (n downTo 1).map { k ->
            RoadAhead.Point(a.lat - dy / len * 25.0 * k / ky, a.lon - dx / len * 25.0 * k / kx)
        }
    }

    private fun length(p: List<RoadAhead.Point>) = p.zipWithNext().sumOf { (a, b) -> dist(a, b) }
    private fun dist(a: RoadAhead.Point, b: RoadAhead.Point): Double {
        val ky = 111_320.0; val kx = ky * cos(Math.toRadians((a.lat + b.lat) / 2))
        return hypot((b.lon - a.lon) * kx, (b.lat - a.lat) * ky)
    }
}
