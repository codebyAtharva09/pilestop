package org.kohra.detect

import org.json.JSONObject

/**
 * Toll plazas, fuel stations and rest areas (the data/corridors exclusions GeoJSON files, Point features).
 * A stop within [radiusM] (150 m) of one is normal queueing, not a hazard, and is dropped on the
 * phone. The backend repeats the same check.
 */
class Exclusions(private val points: List<Point>, private val radiusM: Double = 150.0) {
    data class Point(val kind: String, val lat: Double, val lon: Double)

    fun isExcluded(lat: Double, lon: Double): Boolean =
        points.any { distanceM(lat, lon, it.lat, it.lon) <= radiusM }

    companion object {
        fun fromGeoJson(vararg texts: String, radiusM: Double = 150.0): Exclusions {
            val pts = texts.flatMap { text ->
                val feats = JSONObject(text).getJSONArray("features")
                (0 until feats.length()).mapNotNull { i ->
                    val f = feats.getJSONObject(i)
                    val g = f.getJSONObject("geometry")
                    if (g.getString("type") != "Point") return@mapNotNull null
                    val c = g.getJSONArray("coordinates")      // GeoJSON order: lon, lat
                    Point(f.optJSONObject("properties")?.optString("kind", "") ?: "", c.getDouble(1), c.getDouble(0))
                }
            }
            return Exclusions(pts, radiusM)
        }

        fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
            val a = Math.sin(dp / 2).let { it * it } + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
            return 2 * r * Math.asin(Math.sqrt(a))
        }
    }
}
