package org.kohra.model

/**
 * One location fix, already on network time: [ts] is the phone clock plus the ClockSync offset,
 * so every timestamp the app sends is comparable across phones.
 */
data class Fix(
    val ts: Long,
    val lat: Double,
    val lon: Double,
    val accM: Float,
    val speedKmh: Float,
    val headingDeg: Float?,
    val fixAgeMs: Long,
    /** False when the provider gave no speed at all. [speedKmh] is then 0 only as a placeholder: it must never be read as "stopped" (FE-06). */
    val speedKnown: Boolean = true,
)
