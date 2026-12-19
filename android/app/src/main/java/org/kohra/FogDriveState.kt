package org.kohra

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.kohra.geo.Coverage
import org.kohra.geo.RoadAhead
import org.kohra.net.Alert
import org.kohra.net.CorridorFog
import org.kohra.reliability.ClockHealth
import org.kohra.reliability.GpsHealth
import org.kohra.reliability.MessageTtl
import org.kohra.reliability.SosUi

/** What the screens show. Written by FogDriveService, read by Compose. Nothing here is persisted. */
/** Debug builds only: which labelled SYNTHETIC weather to show instead of the real messages, to review each state. Never sent anywhere. */
enum class WeatherPreview { OFF, STALE, HIGH, LOW, NONE }

object FogDriveState {
    /** [synthetic] is true only for the debug sheet's labelled preview: display only, never played, notified, acknowledged or sent. */
    data class AlertShown(val alert: Alert, val shownAtMs: Long, val synthetic: Boolean = false)

    private val _running = MutableStateFlow(false)
    private val _replay = MutableStateFlow(false)
    private val _speedKmh = MutableStateFlow(0f)
    private val _speedKnown = MutableStateFlow(false)
    private val _lastFixAtMs = MutableStateFlow<Long?>(null)
    private val _locationEnabled = MutableStateFlow(true)
    private val _permissionGranted = MutableStateFlow(true)
    private val _clock = MutableStateFlow(ClockHealth.status(null, null))
    private val _sos = MutableStateFlow(SosUi.IDLE)
    private val _audio = MutableStateFlow(org.kohra.reliability.AudioHealth.Status.OK)
    private val _accM = MutableStateFlow<Float?>(null)
    private val _connected = MutableStateFlow(false)
    private val _lastConnectedMs = MutableStateFlow<Long?>(null)
    private val _clockOffsetMs = MutableStateFlow<Long?>(null)
    private val _alert = MutableStateFlow<AlertShown?>(null)
    private val _lastConfirmed = MutableStateFlow<AlertShown?>(null)
    private val _lastPossible = MutableStateFlow<AlertShown?>(null)
    private val _message = MutableStateFlow<String?>(null)
    private val _fogRisk = MutableStateFlow<String?>(null)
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
    /** The last speed the provider gave. Read it only with [speedKnown] and a live fix ([gpsStatus]): a missing speed is not 0 km/h (FE-06). */
    val speedKmh: StateFlow<Float> = _speedKmh
    val speedKnown: StateFlow<Boolean> = _speedKnown
    /** When (wall clock) the last location fix arrived since Fog Drive started; null if none has (FE-07). */
    val lastFixAtMs: StateFlow<Long?> = _lastFixAtMs
    val locationEnabled: StateFlow<Boolean> = _locationEnabled
    val permissionGranted: StateFlow<Boolean> = _permissionGranted
    val clock: StateFlow<ClockHealth.Status> = _clock
    val sos: StateFlow<SosUi.State> = _sos
    val audio: StateFlow<org.kohra.reliability.AudioHealth.Status> = _audio
    val accM: StateFlow<Float?> = _accM
    val connected: StateFlow<Boolean> = _connected
    val lastConnectedMs: StateFlow<Long?> = _lastConnectedMs
    val clockOffsetMs: StateFlow<Long?> = _clockOffsetMs
    val alert: StateFlow<AlertShown?> = _alert
    /** The latest CONFIRMED and POSSIBLE alerts, kept apart so the map can show the right one (UiRules.mapHazard). */
    val lastConfirmed: StateFlow<AlertShown?> = _lastConfirmed
    val lastPossible: StateFlow<AlertShown?> = _lastPossible
    val message: StateFlow<String?> = _message
    /** The one-line fog status of the roads (from FogForecasts): never an old, unavailable or low-risk-by-default reading. */
    val fogRisk: StateFlow<String?> = _fogRisk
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** GPS status as of [nowMs] (wall clock): never claims a reading that has gone stale. */
    fun gpsStatus(nowMs: Long): GpsHealth.Status =
        GpsHealth.evaluate(_running.value, _permissionGranted.value, _locationEnabled.value, _lastFixAtMs.value?.let { nowMs - it }, _accM.value)

    fun setRunning(v: Boolean) {
        _running.value = v
        if (!v) { _lastFixAtMs.value = null; _speedKnown.value = false; _speedKmh.value = 0f; _accM.value = null; _sos.value = SosUi.IDLE
            // nothing of this drive may greet the next one: no old speed, accuracy, position or message
            _coverage.value = null; _position.value = null; _message.value = null; headingDeg = null
        }
    }
    fun setLocationEnv(permissionGranted: Boolean, locationEnabled: Boolean) { _permissionGranted.value = permissionGranted; _locationEnabled.value = locationEnabled }
    fun setFogRisk(v: String?) { _fogRisk.value = v }
    fun setClock(v: ClockHealth.Status) { _clock.value = v }
    fun setAudio(v: org.kohra.reliability.AudioHealth.Status) { _audio.value = v }
    private var sosSeq = 0
    /** SOS progress. Sending/NOT_SENT stay until replaced; Sent and refusals fade like any status message. */
    fun setSos(v: SosUi.State) {
        _sos.value = v
        val mine = ++sosSeq
        if (v.phase == SosUi.Phase.SENT || v.phase == SosUi.Phase.REFUSED) scope.launch { delay(MessageTtl.DEFAULT_MS * 2); if (sosSeq == mine) _sos.value = SosUi.IDLE }
    }
    fun setReplay(v: Boolean) { _replay.value = v }
    fun setFix(speedKmh: Float, accM: Float, lat: Double, lon: Double, heading: Float?, speedKnown: Boolean = true) {
        _lastFixAtMs.value = System.currentTimeMillis()
        _speedKnown.value = speedKnown
        _speedKmh.value = if (speedKnown) speedKmh else 0f
        _accM.value = accM
        _position.value = RoadAhead.Point(lat, lon)
        if (heading != null) headingDeg = heading
        lastFixMs = System.currentTimeMillis()
    }
    /** When the last location fix arrived: a position that stopped updating must not count as "watching". */
    @Volatile var lastFixMs = 0L
        private set
    fun replayFinished() { _speedKmh.value = 0f; _speedKnown.value = false; setMessage("Replay finished. Fog Drive stopped: no live location is being collected. Tap Start to begin a new drive.", persistent = true) }
    fun setAhead(v: RoadAhead.Ahead?) { _ahead.value = v }
    fun setCoverage(v: Coverage?) { _coverage.value = v }
    fun setConnected(v: Boolean, lastMs: Long?) { _connected.value = v; _lastConnectedMs.value = lastMs }
    fun setClockOffset(v: Long?) { _clockOffsetMs.value = v }
    fun setWeatherPreview(v: WeatherPreview) { _weatherPreview.value = v }
    fun setCorridorFog(corridorId: String, v: CorridorFog) { _corridorFog.value = org.kohra.net.CorridorFogs.replace(_corridorFog.value, corridorId, v) }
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
    private var messageSeq = 0
    /** A status message fades after [MessageTtl.DEFAULT_MS] unless it is [persistent] (a standing condition such as "Not linked to AWS"). */
    fun setMessage(v: String?, persistent: Boolean = false) {
        _message.value = v
        val mine = ++messageSeq
        if (v != null && !persistent) scope.launch { delay(MessageTtl.DEFAULT_MS); if (messageSeq == mine) _message.value = null }
    }
}
