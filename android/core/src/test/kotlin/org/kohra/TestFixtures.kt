package org.kohra

import org.json.JSONObject
import org.kohra.model.Fix
import java.io.File

/** Locations of the repo's shared contracts (set by Gradle) and small builders for test fixes. */
object TestFixtures {
    val sharedDir: File = File(System.getProperty("kohra.shared") ?: "../../shared")
    val dataDir: File = File(System.getProperty("kohra.data") ?: "../../data")

    fun sharedText(path: String): String = File(sharedDir, path).readText()
    fun sharedJson(path: String): JSONObject = JSONObject(sharedText(path))

    const val T0 = 1_766_030_400_000L

    /** One fix per second (or stepMs), speeds in km/h. */
    fun fixes(
        speeds: List<Float>, startTs: Long = T0, stepMs: Long = 1000, accM: Float = 7f, ageMs: Long = 500,
        lat: Double = 28.1012, lon: Double = 77.0034, heading: Float? = 182f,
    ): List<Fix> = speeds.mapIndexed { i, s ->
        Fix(startTs + i * stepMs, lat, lon, accM, s, heading, ageMs)
    }

    fun fix(ts: Long = T0, speed: Float = 60f, accM: Float = 7f, heading: Float? = 182f) =
        Fix(ts, 28.1012, 77.0034, accM, speed, heading, 500)

    fun repeat(v: Float, n: Int): List<Float> = List(n) { v }
}

/** The app module's main source set, for tests that check how the app is wired (read-only). */
val appMainDir: File = File(System.getProperty("kohra.app") ?: "../app/src/main")
