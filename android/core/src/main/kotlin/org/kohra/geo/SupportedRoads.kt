package org.kohra.geo

import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.hypot

/** Where the phone is relative to the roads Kohra Alert supports. Built from the same corridor files the backend uses. */
sealed class Coverage {
    /** On a supported carriageway (within [SupportedRoads.ON_ROAD_M] of its line). */
    data class On(val corridorId: String) : Coverage()
    /** Not on a supported road. [nearestM] is the distance to the nearest supported road. */
    data class Outside(val corridorId: String, val nearestM: Int) : Coverage()
}

class SupportedRoads(corridorGeoJson: Map<String, String>) {
    private class Line(val corridorId: String, val lats: DoubleArray, val lons: DoubleArray)

    private val lines: List<Line> = corridorGeoJson.flatMap { (id, text) ->
        val features = JSONObject(text).getJSONArray("features")
        (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val props = f.optJSONObject("properties") ?: return@mapNotNull null
            if (!props.has("dir") || !props.has("chainageM")) return@mapNotNull null      // the service road and exclusion points are not carriageways
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            Line(id, DoubleArray(c.length()) { c.getJSONArray(it).getDouble(1) }, DoubleArray(c.length()) { c.getJSONArray(it).getDouble(0) })
        }
    }

    val isEmpty: Boolean get() = lines.isEmpty()

    fun locate(lat: Double, lon: Double): Coverage? {
        var bestId: String? = null
        var best = Double.MAX_VALUE
        for (line in lines) for (i in line.lats.indices) {
            val d = hypot((line.lons[i] - lon) * M_PER_DEG * cos(Math.toRadians(lat)), (line.lats[i] - lat) * M_PER_DEG)
            if (d < best) { best = d; bestId = line.corridorId }
        }
        val id = bestId ?: return null
        return if (best <= ON_ROAD_M) Coverage.On(id) else Coverage.Outside(id, best.toInt())
    }

    companion object {
        const val ON_ROAD_M = 50.0
        private const val M_PER_DEG = 111_195.0

        /** What to call each supported road on screen. */
        fun displayName(corridorId: String): String = when (corridorId) {
            "dme-nuh" -> "Delhi-Mumbai Expressway (Nuh stretch)"
            "yew-mathura" -> "Yamuna Expressway (Mathura stretch)"
            else -> corridorId
        }

        /** "12 km" or "800 m". */
        fun distanceText(m: Int): String = if (m >= 1000) "${m / 1000} km" else "$m m"
    }
}
