package org.kohra.weather

import org.json.JSONArray
import org.json.JSONObject
import org.kohra.geo.RoadAhead
import org.kohra.net.CorridorFog
import java.time.ZoneId

/**
 * Where the weather data can honestly be placed on the map. The fog message has no geography of its own, so nothing
 * here is an area: only labelled points, at the coordinates the backend asked the model about (derived from the same
 * corridor geometry) and at the airports whose reports were read.
 */
object WeatherMap {
    enum class Kind { FORECAST, AIRPORT }
    data class Point(val lat: Double, val lon: Double, val kind: Kind, val label: String, val high: Boolean, val stale: Boolean)

    /** The backend's sample points of one corridor: the start, the middle and the end of its northbound line. */
    fun samplePoints(geojson: String): List<RoadAhead.Point> {
        val features = JSONObject(geojson).optJSONArray("features") ?: return emptyList()
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            if (f.optJSONObject("properties")?.optString("dir") != "N") continue
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (c.length() < 2) continue
            fun pt(j: Int) = c.getJSONArray(j).let { RoadAhead.Point(it.getDouble(1), it.getDouble(0)) }
            return listOf(pt(0), pt(c.length() / 2), pt(c.length() - 1))
        }
        return emptyList()
    }

    /**
     * One forecast point per corridor that has a message (the middle sample point, labelled with what the message says),
     * and one airport point per airport report. Nothing for a corridor with no message.
     */
    fun points(anchors: Map<String, RoadAhead.Point>, fog: Map<String, CorridorFog>, nowMs: Long, zone: ZoneId): List<Point> {
        val out = mutableListOf<Point>()
        for ((id, at) in anchors) {
            val f = fog[id] ?: continue
            val m = FogWeather.build(id, f, nowMs, zone)
            val tag = when {
                m.state == FogWeather.State.STALE -> "stale"
                m.risk == FogWeather.Risk.HIGH -> "HIGH"
                else -> "low"
            }
            val fc = m.forecast?.let { if (it.exact) "${it.metres} m" else "${it.metres} m+" } ?: "n/a"
            // the point shows the model forecast's own number; the risk word is the regional estimate's
            out += Point(at.lat, at.lon, Kind.FORECAST, "Model forecast $fc · risk $tag", m.risk == FogWeather.Risk.HIGH, m.state == FogWeather.State.STALE)
            m.observation?.let { o ->
                Airports.of(o.icao)?.let { ap ->
                    out += Point(ap.lat, ap.lon, Kind.AIRPORT, "${Airports.shortName(o.icao)} · observed ${o.metres} m" + if (o.ageKnown) "" else " (age unknown)", o.metres < 1000, o.stale)
                }
            }
        }
        return out
    }

    fun geoJson(points: List<Point>): String {
        val fs = JSONArray()
        for (p in points) {
            fs.put(
                JSONObject().put("type", "Feature")
                    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(p.lon).put(p.lat)))
                    .put("properties", JSONObject().put("kind", p.kind.name.lowercase()).put("label", p.label).put("high", p.high).put("stale", p.stale)),
            )
        }
        return JSONObject().put("type", "FeatureCollection").put("features", fs).toString()
    }
}

/** The map legend: every entry has a symbol shape and a line pattern as well as a colour, so it does not rest on colour alone. */
object Legend {
    enum class Swatch { RING_POINT, DASHED_LINE, SOLID_THICK_LINE, ADVISORY_BANNER, RED_LINE_SIGN }
    data class Entry(val id: String, val label: String, val detail: String, val swatch: Swatch)

    val ENTRIES = listOf(
        Entry("forecast", "Forecast fog", "A labelled ring where a weather forecast or an airport report applies: a point, not an area", Swatch.RING_POINT),
        Entry("corridor", "Supported corridor", "Dashed line: where Kohra Alert gives fog warnings (shape approximate)", Swatch.DASHED_LINE),
        Entry("route", "Navigation route", "Solid blue line", Swatch.SOLID_THICK_LINE),
        Entry("possible", "POSSIBLE incident", "A caution banner only: never a place on the map", Swatch.ADVISORY_BANNER),
        Entry("confirmed", "CONFIRMED incident", "Red dot on the road at the stopped vehicle, where its position is known; the distance counts down on the card", Swatch.RED_LINE_SIGN),
    )
}
