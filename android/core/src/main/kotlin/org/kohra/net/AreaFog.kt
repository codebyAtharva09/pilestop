package org.kohra.net

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import org.json.JSONObject

/**
 * Fog forecast for wherever the driver is, on any road in India: the same Open-Meteo hourly visibility the backend reads for the
 * two corridor files, asked for by the phone itself. It is what makes the fog line work off a corridor file.
 *
 * Privacy: only a coarse grid point goes out (0.25 degrees, about 25 km), never the exact position, and nothing else (no device id). It is a
 * plain weather request to a third party, separate from the AWS telemetry switch; Fog Drive off means no request at all.
 *
 * It is a MODEL FORECAST for a 25 km area, not what is on the road in front of the driver (the research behind this project found
 * the model's skill for dense fog over the Indo-Gangetic plain unproven). Missing or unreadable data is "unavailable", never "clear".
 */
object AreaFog {
    /** Grid size in degrees. */
    const val GRID_DEG = 0.25
    /** Ask again after this long, or sooner when the driver has moved to another grid cell. */
    const val REFRESH_MS = 15 * 60_000L

    data class Cell(val lat: Double, val lon: Double) {
        /** A cell label that does not reveal anything finer than the grid. */
        val key: String get() = "%.2f,%.2f".format(lat, lon)
    }

    /** The centre of the grid cell containing the position (a position never leaves the phone more precisely than this). */
    fun cellOf(lat: Double, lon: Double): Cell =
        Cell(floor(lat / GRID_DEG) * GRID_DEG + GRID_DEG / 2, floor(lon / GRID_DEG) * GRID_DEG + GRID_DEG / 2)

    fun url(c: Cell): String =
        "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&hourly=visibility&timezone=Asia%%2FKolkata&forecast_days=2".format(c.lat, c.lon)

    private val IST = ZoneId.of("Asia/Kolkata")
    private val HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH':00'")

    /**
     * The visibility of the hour containing [nowMs], as a [CorridorFog] so the existing fog wording and staleness rules apply:
     * "armed" is only the same hint the backend gives (the schedule), never a measure of fog. Null when the answer does not
     * contain that hour or is not what Open-Meteo sends.
     */
    fun parse(json: String, nowMs: Long): CorridorFog? = runCatching {
        val h = JSONObject(json).getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val vis = h.getJSONArray("visibility")
        val stamp = java.time.Instant.ofEpochMilli(nowMs).atZone(IST).format(HOUR)
        val i = (0 until times.length()).firstOrNull { times.getString(it) == stamp } ?: return null
        if (vis.isNull(i)) return null
        val metres = vis.getDouble(i)
        if (!metres.isFinite() || metres < 0) return null
        val validAt = OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), IST).withMinute(0).withSecond(0).withNano(0).toString()
        CorridorFog(armed = metres < 1000, visibilityM = metres.toInt(), validAt = validAt, airport = null, receivedAtMs = nowMs)
    }.getOrNull()

    /** True when a reading for [have] still serves a driver now in [now]: same cell, and not older than [REFRESH_MS]. */
    fun fresh(have: Cell?, haveAtMs: Long?, now: Cell, nowMs: Long): Boolean =
        have != null && haveAtMs != null && have.key == now.key && nowMs - haveAtMs < REFRESH_MS
}
