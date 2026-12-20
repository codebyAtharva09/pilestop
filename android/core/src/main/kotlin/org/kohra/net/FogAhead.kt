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

    /** [samples] with the phone's own place first (distance 0), so that "is the phone in fog now" has a reading of its own. */
    fun samplesWithHere(from: Point, headingDeg: Double): List<Sample> = listOf(Sample(0, from)) + samples(from, headingDeg)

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

    /**
     * Is the phone ON a foggy stretch now (the yellow line under it)? Worked out from the last forecast result: the distance driven since it
     * was asked, against the stretches it found. False without a result, or with a stale one: with no fog information a stop is not reported.
     */
    fun inFogNow(r: Result?, now: Point, nowMs: Long): Boolean {
        if (r == null || isStale(r, nowMs)) return false
        val driven = org.kohra.weather.HazardGuidance.haversineM(r.origin, now)
        return stretches(r).any { driven >= it.fromM && driven <= it.toM }
    }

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
    /** A foggy stretch, in metres along the direction of travel from where the request was made, with its densest level. */
    data class Stretch(val fromM: Int, val toM: Int, val level: FogLevel)

    /** The foggy stretches: each foggy reading stands for the STEP_M around it; neighbouring ones are joined. */
    fun stretches(r: Result): List<Stretch> {
        val out = ArrayList<Stretch>()
        var start: Int? = null; var end = 0; var level: FogLevel? = null
        fun flush() { val s = start ?: return; out.add(Stretch(s, end, level!!)); start = null }
        for (x in r.readings) {
            val lv = x.level
            if (lv == null) { flush(); continue }
            val from = (x.distanceM - STEP_M / 2).coerceAtLeast(0); val to = x.distanceM + STEP_M / 2
            if (start != null && from <= end) { end = to; if (lv.ordinal < level!!.ordinal) level = lv } else { flush(); start = from; end = to; level = lv }
        }
        flush()
        return out
    }

    /** The same stretches counted from where the phone is now: the part already driven is cut off; stretches behind the phone are dropped. */
    fun stretchesFrom(r: Result, now: Point): List<Stretch> {
        val driven = org.kohra.weather.HazardGuidance.haversineM(r.origin, now).toInt()
        return stretches(r).mapNotNull { s -> if (s.toM - driven <= 0) null else Stretch((s.fromM - driven).coerceAtLeast(0), s.toM - driven, s.level) }
    }

    /**
     * For the map: the same stretches, but the part already driven is KEPT (negative distances = behind the phone, up to [keepBehindM]), so the yellow
     * does not vanish as the car drives through the fog (that would look like the fog had cleared). A stretch wholly further behind than that is dropped.
     */
    fun stretchesWithBehind(r: Result, now: Point, keepBehindM: Int = 3_000): List<Stretch> {
        val driven = org.kohra.weather.HazardGuidance.haversineM(r.origin, now).toInt()
        return stretches(r).mapNotNull { s ->
            if (s.toM - driven < -keepBehindM) null else Stretch((s.fromM - driven).coerceAtLeast(-keepBehindM), s.toM - driven, s.level)
        }
    }

    /** Straight-line yellow lines (used only when no road is known under the phone); each with its level ("high", "medium", "low"). */
    fun yellowGeoJson(r: Result): String {
        val features = JSONArray()
        for (st in stretches(r)) {
            val a = destination(r.origin, r.headingDeg, st.fromM.toDouble()); val b = destination(r.origin, r.headingDeg, st.toM.toDouble())
            features.put(JSONObject().put("type", "Feature").put("properties", JSONObject().put("level", st.level.name.lowercase()))
                .put("geometry", JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(JSONArray().put(a.lon).put(a.lat)).put(JSONArray().put(b.lon).put(b.lat)))))
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }

    /** Yellow lines that follow the road: each stretch cut out of the road path ahead (see [org.kohra.geo.RoadSnap]), bends and all. */
    fun yellowOnRoadGeoJson(stretches: List<Stretch>, path: List<Point>, behind: List<Point> = emptyList()): String {
        val features = JSONArray()
        for (st in stretches) {
            // the part ahead of the phone (distances above 0) and the part already driven (below 0, measured back along [behind]); one line through the phone
            val ahead = if (st.toM > 0) org.kohra.geo.RoadSnap.slice(path, st.fromM.coerceAtLeast(0).toDouble(), st.toM.toDouble()) else emptyList()
            val back = if (st.fromM < 0) org.kohra.geo.RoadSnap.slice(behind, (-st.toM).coerceAtLeast(0).toDouble(), (-st.fromM).toDouble()).reversed() else emptyList()
            val cut = if (back.isNotEmpty() && ahead.isNotEmpty()) back + ahead else back.ifEmpty { ahead }
            if (cut.size < 2) continue
            val c = JSONArray(); for (p in cut) c.put(JSONArray().put(p.lon).put(p.lat))
            features.put(JSONObject().put("type", "Feature").put("properties", JSONObject().put("level", st.level.name.lowercase()))
                .put("geometry", JSONObject().put("type", "LineString").put("coordinates", c)))
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }
}
