package org.kohra

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.kohra.geo.Coverage
import org.kohra.geo.RoadAhead
import org.kohra.net.Alert

/** What the screens show. Written by FogDriveService, read by Compose. Nothing here is persisted. */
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
    private val _message = MutableStateFlow<String?>(null)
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
    val message: StateFlow<String?> = _message
    /** For the map only. [ahead] is where the latest warning says vehicles are stopped (approximate). */
    val position: StateFlow<RoadAhead.Point?> = _position
    val ahead: StateFlow<RoadAhead.Ahead?> = _ahead
    /** Whether the latest fix is on a supported road. Null until the first fix, or when the corridor files are missing. */
    val coverage: StateFlow<Coverage?> = _coverage
    var headingDeg: Float? = null
        private set

    fun setRunning(v: Boolean) { _running.value = v; if (!v) _coverage.value = null }
    fun setReplay(v: Boolean) { _replay.value = v }
    fun setFix(speedKmh: Float, accM: Float, lat: Double, lon: Double, heading: Float?) {
        _speedKmh.value = speedKmh
        _accM.value = accM
        _position.value = RoadAhead.Point(lat, lon)
        if (heading != null) headingDeg = heading
    }
    fun replayFinished() { _speedKmh.value = 0f; _message.value = "Replay finished" }
    fun setAhead(v: RoadAhead.Ahead?) { _ahead.value = v }
    fun setCoverage(v: Coverage?) { _coverage.value = v }
    fun setConnected(v: Boolean, lastMs: Long?) { _connected.value = v; _lastConnectedMs.value = lastMs }
    fun setClockOffset(v: Long?) { _clockOffsetMs.value = v }
    fun setFogRisk(v: String?) { _fogRisk.value = v }
    fun showAlert(a: AlertShown?) { _alert.value = a }
    fun setMessage(v: String?) { _message.value = v }
}
