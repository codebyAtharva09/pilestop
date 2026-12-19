package org.kohra

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.kohra.geo.Coverage
import org.kohra.geo.RoadAhead
import org.kohra.net.Alert
import org.kohra.net.CorridorFog

/** What the screens show. Written by FogDriveService, read by Compose. Nothing here is persisted. */
/** Debug builds only: which labelled SYNTHETIC weather to show instead of the real messages, to review each state. Never sent anywhere. */
enum class WeatherPreview { OFF, STALE, HIGH, NONE }

object FogDriveState {
    data class AlertShown(val alert: Alert, val shownAtMs: Long)

    private val _running = MutableStateFlow(false)
    private val _replay = MutableStateFlow(false)
    private val _speedKmh = MutableStateFlow(0f)
    private val _accM = MutableStateFlow<Float?>(null)
    private val _connected = MutableStateFlow(false)
    private val _lastConnectedMs = MutableStateFlow<Long?>(null)
    private val _clockOffsetMs = MutableStateFlow<Long?>(null)
    private val _fogRisk = MutableStateFlow<String?>(null)
    private val _alert = MutableStateFlow<AlertShown?>(null)
    private val _lastConfirmed = MutableStateFlow<AlertShown?>(null)
    private val _lastPossible = MutableStateFlow<AlertShown?>(null)
    private val _message = MutableStateFlow<String?>(null)
    private val _corridorFog = MutableStateFlow<Map<String, CorridorFog>>(emptyMap())
    private val _fogReportedAt = MutableStateFlow<Long?>(null)
    /** When the driver last reported fog (network clock), or null. */
    val fogReportedAt: StateFlow<Long?> = _fogReportedAt
    fun setFogReportedAt(v: Long?) { _fogReportedAt.value = v }
    private val _weatherPreview = MutableStateFlow(WeatherPreview.OFF)
    private val _position = MutableStateFlow<RoadAhead.Point?>(null)
    private val _ahead = MutableStateFlow<RoadAhead.Ahead?>(null)
    private val _coverage = MutableStateFlow<Coverage?>(null)

    val running: StateFlow<Boolean> = _running
    val replay: StateFlow<Boolean> = _replay
    val speedKmh: StateFlow<Float> = _speedKmh
    val accM: StateFlow<Float?> = _accM
    val connected: StateFlow<Boolean> = _connected
    val lastConnectedMs: StateFlow<Long?> = _lastConnectedMs
    val clockOffsetMs: StateFlow<Long?> = _clockOffsetMs
    val fogRisk: StateFlow<String?> = _fogRisk
    val alert: StateFlow<AlertShown?> = _alert
    /** The latest CONFIRMED and POSSIBLE alerts, kept apart so the map can show the right one (UiRules.mapHazard). */
    val lastConfirmed: StateFlow<AlertShown?> = _lastConfirmed
    val lastPossible: StateFlow<AlertShown?> = _lastPossible
    val message: StateFlow<String?> = _message
    /** The latest fog message of each corridor, for the route planner and the map layers sheet. */
    val corridorFog: StateFlow<Map<String, CorridorFog>> = _corridorFog
    /** Debug builds only: show a clearly labelled SYNTHETIC stale forecast instead of the real messages, to review that state. */
    val weatherPreview: StateFlow<WeatherPreview> = _weatherPreview
    /** For the map only. [ahead] is where the latest warning says vehicles are stopped (approximate). */
    val position: StateFlow<RoadAhead.Point?> = _position
    val ahead: StateFlow<RoadAhead.Ahead?> = _ahead
    /** Whether the latest fix is on a supported road. Null until the first fix, or when the corridor files are missing. */
    val coverage: StateFlow<Coverage?> = _coverage
    var headingDeg: Float? = null
        private set

    fun setRunning(v: Boolean) {
        _running.value = v
        if (!v) {      // nothing of this drive may greet the next one: no old speed, accuracy, position or message
            _coverage.value = null; _position.value = null; _accM.value = null; _speedKmh.value = 0f; _message.value = null
            headingDeg = null
        }
    }
    fun setReplay(v: Boolean) { _replay.value = v }
    fun setFix(speedKmh: Float, accM: Float, lat: Double, lon: Double, heading: Float?) {
        _speedKmh.value = speedKmh
        _accM.value = accM
        _position.value = RoadAhead.Point(lat, lon)
        if (heading != null) headingDeg = heading
        lastFixMs = System.currentTimeMillis()
    }
    /** When the last location fix arrived: a position that stopped updating must not count as "watching". */
    @Volatile var lastFixMs = 0L
        private set
    fun replayFinished() { _speedKmh.value = 0f; _message.value = "Replay finished. Tap Stop, then Start, to use real GPS." }
    fun setAhead(v: RoadAhead.Ahead?) { _ahead.value = v }
    fun setCoverage(v: Coverage?) { _coverage.value = v }
    fun setConnected(v: Boolean, lastMs: Long?) { _connected.value = v; _lastConnectedMs.value = lastMs }
    fun setClockOffset(v: Long?) { _clockOffsetMs.value = v }
    fun setFogRisk(v: String?) { _fogRisk.value = v }
    fun setWeatherPreview(v: WeatherPreview) { _weatherPreview.value = v }
    fun setCorridorFog(corridorId: String, v: CorridorFog) { _corridorFog.value = _corridorFog.value + (corridorId to v) }
    /** Forget a road's fog reading (the server said it has none), so the screens fall back to "unknown" instead of an old value. */
    fun clearCorridorFog(corridorId: String) { _corridorFog.value = _corridorFog.value - corridorId }
    fun showAlert(a: AlertShown?) {
        _alert.value = a
        when {
            a == null -> { _lastConfirmed.value = null; _lastPossible.value = null }
            a.alert.level == "CONFIRMED" -> _lastConfirmed.value = a
            else -> _lastPossible.value = a
        }
    }
    fun setMessage(v: String?) { _message.value = v }
}
