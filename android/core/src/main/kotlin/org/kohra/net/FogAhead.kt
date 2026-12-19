package org.kohra.net

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject
import org.kohra.weather.FogLevel
import org.kohra.weather.HazardGuidance.Point

/**
 * Fog on the way ahead, on any road: forecast visibility at points every 2.5 km up to 20 km ahead along the direction of travel, one request
 * to Open-Meteo for all of them (each point is asked for as the centre of its 25 km grid cell, never the exact position).
 *
 * Limits, said on screen: it is a model FORECAST for each 25 km cell, not a measurement on the road, and the points are straight ahead, not
 * along the road, so on a winding road the stretch drawn in yellow is approximate. A reading that cannot be read is "unknown",
 * never "clear".
 */
object FogAhead {
    const val STEP_M = 2_500
    const val COUNT = 8
    /** Ask again after this long, or once the driver has moved this far from where the request was made. */
    const val REFRESH_MS = 10 * 60_000L
    const val REFRESH_DISTANCE_M = 2_500.0
    /** A result is shown only while it is within the project's single forecast freshness rule (2 hours, [org.kohra.weather.FogWeather.isForecastStale]). */
    fun isStale(r: Result, nowMs: Long): Boolean = org.kohra.weather.FogWeather.isForecastStale(r.atMs, nowMs)

    data class Sample(val distanceM: Int, val point: Point)
    /** [visibilityM] is null when it could not be read. */
    data class Reading(val distanceM: Int, val point: Point, val visibilityM: Int?) {
        val level: FogLevel? get() = FogLevel.of(visibilityM)
    }
    /** What was asked, where from, which way, and when. */
    data class Result(val origin: Point, val headingDeg: Double, val readings: List<Reading>, val atMs: Long)

    /** The point [distanceM] metres from [from] on bearing [headingDeg]. */
    fun destination(from: Point, headingDeg: Double, distanceM: Double): Point {
        val r = 6_371_000.0; val d = distanceM / r; val b = Math.toRadians(headingDeg)
        val p1 = Math.toRadians(from.lat); val l1 = Math.toRadians(from.lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return Point(Math.toDegrees(p2), ((Math.toDegrees(l2) + 540) % 360) - 180)
    }

    fun samples(from: Point, headingDeg: Double): List<Sample> =
        (1..COUNT).map { Sample(it * STEP_M, destination(from, headingDeg, it * STEP_M.toDouble())) }

    private fun cell(p: Point) = AreaFog.cellOf(p.lat, p.lon)

    fun url(samples: List<Sample>): String {
        val cells = samples.map { cell(it.point) }
        return "https://api.open-meteo.com/v1/forecast?latitude=" + cells.joinToString(",") { "%.3f".format(it.lat) } +
            "&longitude=" + cells.joinToString(",") { "%.3f".format(it.lon) } + "&hourly=visibility&timezone=Asia%2FKolkata&forecast_days=2"
    }

    private val IST = ZoneId.of("Asia/Kolkata")
    private val HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH':00'")

    private fun visibilityAt(o: JSONObject, stamp: String): Int? = runCatching {
        val h = o.getJSONObject("hourly"); val t = h.getJSONArray("time"); val v = h.getJSONArray("visibility")
        val i = (0 until t.length()).firstOrNull { t.getString(it) == stamp } ?: return null
        if (v.isNull(i)) return null
        v.getDouble(i).takeIf { it.isFinite() && it >= 0 }?.toInt()
    }.getOrNull()

    /** One reading per sample, in order. Anything unreadable gives an "unknown" reading; a wrong-shaped answer gives null. */
    fun parse(json: String, samples: List<Sample>, nowMs: Long): List<Reading>? = runCatching {
        val stamp = Instant.ofEpochMilli(nowMs).atZone(IST).format(HOUR)
        val text = json.trim()
        val objs: List<JSONObject> = if (text.startsWith("[")) JSONArray(text).let { a -> (0 until a.length()).map { a.getJSONObject(it) } } else listOf(JSONObject(text))
        if (objs.size != samples.size) return null
        samples.zip(objs).map { (s, o) -> Reading(s.distanceM, s.point, visibilityAt(o, stamp)) }
    }.getOrNull()

    /** The nearest reading with fog, or null if none of the readings shows fog. */
    fun nearestFog(r: Result): Reading? = r.readings.firstOrNull { it.level != null }

    /** What the screen says: e.g. "Fog detected 5 km ahead", worked out from how far the phone has come since the request. Fog starts somewhere between the previous sample and this one, so the middle of that gap is used. */
    fun distanceAheadM(r: Result, now: Point, reading: Reading): Int =
        ((reading.distanceM - STEP_M / 2) - org.kohra.weather.HazardGuidance.haversineM(r.origin, now)).coerceAtLeast(0.0).toInt()

    fun distanceText(m: Int): String = when {
        m >= 1000 -> "%.0f km".format(m / 1000.0)
        else -> "${(m / 100) * 100} m".takeIf { m >= 100 } ?: "under 100 m"
    }

    /**
     * Stretches to draw in yellow: each foggy reading stands for the 5 km around it (2.5 km either side) along the direction of travel;
     * neighbouring ones are joined. A GeoJSON FeatureCollection of LineStrings, each with its level ("high", "medium", "low").
     */
    fun yellowGeoJson(r: Result): String {
        val features = JSONArray()
        var start: Int? = null; var end = 0; var level: FogLevel? = null
        fun flush() {
            val s = start ?: return
            val a = destination(r.origin, r.headingDeg, s.toDouble()); val b = destination(r.origin, r.headingDeg, end.toDouble())
            features.put(JSONObject().put("type", "Feature").put("properties", JSONObject().put("level", level!!.name.lowercase()))
                .put("geometry", JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(JSONArray().put(a.lon).put(a.lat)).put(JSONArray().put(b.lon).put(b.lat)))))
            start = null
        }
        for (x in r.readings) {
            val lv = x.level
            if (lv == null) { flush(); continue }
            val from = (x.distanceM - STEP_M / 2).coerceAtLeast(0); val to = x.distanceM + STEP_M / 2
            if (start != null && from <= end) { end = to; if (lv.ordinal < level!!.ordinal) level = lv } else { flush(); start = from; end = to; level = lv }
        }
        flush()
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }
}
