package org.kohra.net

import org.json.JSONArray
import org.json.JSONObject
import org.kohra.detect.StopEvent
import org.kohra.geo.Geohash
import org.kohra.model.Fix
import java.util.UUID

/** An alert received on kohra/alert/{deviceId} (shared/schemas/alert.schema.json). */
data class Alert(
    val alertId: String,
    val incidentId: String,
    val level: String,
    val distanceBucketM: Int,
    val clipId: String,
    val t0: Long,
    val t1: Long,
    val t2: Long,
    val t3: Long,
    val expiresAt: Long,
    val replay: Boolean = false,
    /** Where the vehicles are stopped (optional: older backends do not send it). With it the phone can count the distance down as it approaches. */
    val hazardLat: Double? = null,
    val hazardLon: Double? = null,
) {
    companion object {
        fun parse(json: String): Alert {
            val j = JSONObject(json)
            return Alert(
                alertId = j.getString("alertId"), incidentId = j.getString("incidentId"),
                level = j.getString("level"), distanceBucketM = j.getInt("distanceBucketM"),
                clipId = j.getString("clipId"), t0 = j.getLong("t0"), t1 = j.getLong("t1"),
                t2 = j.getLong("t2"), t3 = j.getLong("t3"), expiresAt = j.getLong("expiresAt"),
                replay = j.optBoolean("replay", false),
                hazardLat = if (j.has("hazardLat") && !j.isNull("hazardLat")) j.getDouble("hazardLat").takeIf { it in -90.0..90.0 } else null,
                hazardLon = if (j.has("hazardLon") && !j.isNull("hazardLon")) j.getDouble("hazardLon").takeIf { it in -180.0..180.0 } else null,
            )
        }
    }
}

/**
 * Builders for the messages the phone sends. Field names are exactly the JSON Schemas in shared/schemas
 * (checked by MessagesTest against shared/fixtures). Every timestamp passed in must ALREADY be the
 * phone clock plus the ClockSync offset: the cloud and the latency report never correct it again.
 */
object Messages {
    private fun r1(x: Float): Double = Math.round(x * 10.0) / 10.0

    private fun heading(h: Float?): Any = h?.let { r1(it) } ?: JSONObject.NULL

    private fun fixJson(f: Fix): JSONObject = JSONObject()
        .put("ts", f.ts).put("lat", f.lat).put("lon", f.lon)
        .put("speedKmh", r1(f.speedKmh)).put("headingDeg", heading(f.headingDeg)).put("accM", r1(f.accM))

    /** Position, 1 Hz. `recent` holds at most the last 5 fixes (used for SnapToRoads on candidates). */
    fun position(
        fix: Fix,
        recent: List<Fix>,
        deviceId: String,
        fogDrive: Boolean,
        vehicleType: String,
        replay: Boolean,
        geohash5: String = Geohash.encode(fix.lat, fix.lon, 5),
        corridorHint: String? = null,
    ): String = JSONObject()
        .put("deviceId", deviceId).put("ts", fix.ts).put("lat", fix.lat).put("lon", fix.lon)
        .put("accM", r1(fix.accM)).put("speedKmh", r1(fix.speedKmh)).put("headingDeg", heading(fix.headingDeg))
        .put("geohash5", geohash5).put("corridorHint", corridorHint ?: JSONObject.NULL)
        .put("fogDrive", fogDrive).put("vehicleType", vehicleType)
        .put("recent", JSONArray(recent.takeLast(5).map(::fixJson)))
        .put("expiresAt", fix.ts / 1000 + 300) // DynamoDB TTL: positions live 5 minutes
        .put("replay", replay)
        .toString()

    /** A stop (rule DROP_4S or HOLD_10S) with the last 10 fixes. `t0` is when the stop happened. */
    fun stop(
        ev: StopEvent, deviceId: String, t0: Long, replay: Boolean,
        eventId: String = UUID.randomUUID().toString(),
    ): String = stopJson("STOP", ev.fix, ev.trace, deviceId, t0, replay, eventId, ev.rule)

    /** SOS from a stopped phone: the same shape, type SOS, no rule. */
    fun sos(
        fix: Fix, trace: List<Fix>, deviceId: String, t0: Long, replay: Boolean,
        eventId: String = UUID.randomUUID().toString(),
    ): String = stopJson("SOS", fix, trace, deviceId, t0, replay, eventId, null)

    private fun stopJson(
        type: String, f: Fix, trace: List<Fix>, deviceId: String, t0: Long, replay: Boolean,
        eventId: String, rule: String?,
    ): String {
        val j = JSONObject()
            .put("eventId", eventId).put("deviceId", deviceId).put("type", type).put("t0", t0)
            .put("lat", f.lat).put("lon", f.lon).put("accM", r1(f.accM)).put("fixAgeMs", f.fixAgeMs)
            .put("trace", JSONArray(trace.takeLast(10).map(::fixJson)))
            .put("replay", replay)
        if (rule != null) j.put("rule", rule)
        return j.toString()
    }

    /**
     * Acknowledgement after the clip started. `clockOffsetMs` is null when time sync failed; it is
     * serialised as an explicit JSON null so the latency report leaves the trial out.
     */
    fun ack(
        alert: Alert, deviceId: String, t4: Long, offsetMs: Long?, network: String, trialId: String?,
    ): String = JSONObject()
        .put("alertId", alert.alertId).put("incidentId", alert.incidentId).put("deviceId", deviceId)
        .put("t0", alert.t0).put("t1", alert.t1).put("t2", alert.t2).put("t3", alert.t3).put("t4", t4)
        .put("clockOffsetMs", offsetMs ?: JSONObject.NULL)
        .put("network", network).put("trialId", trialId ?: JSONObject.NULL)
        .toString()
}
