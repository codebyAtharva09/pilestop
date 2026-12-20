package org.kohra

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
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
    /** The road ahead of the vehicle as the map last matched it (set by the map, read by the debug preview so that a synthetic stopped vehicle sits on the road). */
    @Volatile var roadAhead: List<org.kohra.weather.HazardGuidance.Point> = emptyList()
    /**
     * Is the phone on a HIGHWAY (motorway or primary road on the map) right now? true / false from the map's road class under the phone, null when
     * not known (no road matched, or no map on screen). Fog warnings and stop reports are for highways only: only a positive "false" switches them off.
     */
    private val _onHighway = MutableStateFlow<Boolean?>(null)
    val onHighway: StateFlow<Boolean?> = _onHighway
    @Volatile var onHighwayAtMs: Long = 0L
    fun setOnHighway(v: Boolean?) { _onHighway.value = v; onHighwayAtMs = System.currentTimeMillis() }
    private val _lastConfirmed = MutableStateFlow<AlertShown?>(null)
    private val _lastPossible = MutableStateFlow<AlertShown?>(null)
    private val _message = MutableStateFlow<String?>(null)
    private val _corridorFog = MutableStateFlow<Map<String, CorridorFog>>(emptyMap())
    private val _fogAhead = MutableStateFlow<org.kohra.net.FogAhead.Result?>(null)
    private val _areaFog = MutableStateFlow<org.kohra.net.CorridorFog?>(null)
    private val _weatherPreview = MutableStateFlow(WeatherPreview.OFF)
    private val _position = MutableStateFlow<RoadAhead.Point?>(null)
    private val _ahead = MutableStateFlow<RoadAhead.Ahead?>(null)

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
    /** The latest fog message of each corridor, for the route planner and the map layers sheet. */
    val corridorFog: StateFlow<Map<String, CorridorFog>> = _corridorFog
    /** Forecast fog at 5, 10, 15 and 20 km ahead along the direction of travel (see FogAhead); null until one is received. */
    val fogAhead: StateFlow<org.kohra.net.FogAhead.Result?> = _fogAhead
    /** The forecast for the driver's own 25 km area (any road, no corridor file needed); null until one is received. See AreaFog. */
    val areaFog: StateFlow<org.kohra.net.CorridorFog?> = _areaFog
    /** Debug builds only: show a clearly labelled SYNTHETIC stale forecast instead of the real messages, to review that state. */
    val weatherPreview: StateFlow<WeatherPreview> = _weatherPreview
    /** For the map only. [ahead] is where the latest warning says vehicles are stopped (approximate). */
    val position: StateFlow<RoadAhead.Point?> = _position
    val ahead: StateFlow<RoadAhead.Ahead?> = _ahead
    var headingDeg: Float? = null
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** GPS status as of [nowMs] (wall clock): never claims a reading that has gone stale. */
    fun gpsStatus(nowMs: Long): GpsHealth.Status =
        GpsHealth.evaluate(_running.value, _permissionGranted.value, _locationEnabled.value, _lastFixAtMs.value?.let { nowMs - it }, _accM.value)

    fun setRunning(v: Boolean) {
        _running.value = v
        if (!v) { _onHighway.value = null; _areaFog.value = null; _fogAhead.value = null; _lastFixAtMs.value = null; _speedKnown.value = false; _speedKmh.value = 0f; _accM.value = null; _sos.value = SosUi.IDLE }
    }
    fun setLocationEnv(permissionGranted: Boolean, locationEnabled: Boolean) { _permissionGranted.value = permissionGranted; _locationEnabled.value = locationEnabled }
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
    }
    fun replayFinished() { _speedKmh.value = 0f; _speedKnown.value = false; setMessage("Replay finished. Fog Drive stopped: no live location is being collected. Tap Start to begin a new drive.", persistent = true) }
    fun setAhead(v: RoadAhead.Ahead?) { _ahead.value = v }
    fun setConnected(v: Boolean, lastMs: Long?) { _connected.value = v; _lastConnectedMs.value = lastMs }
    fun setClockOffset(v: Long?) { _clockOffsetMs.value = v }
    fun setWeatherPreview(v: WeatherPreview) { _weatherPreview.value = v }
    fun setFogAhead(v: org.kohra.net.FogAhead.Result?) { _fogAhead.value = v }
    fun setAreaFog(v: org.kohra.net.CorridorFog?) { _areaFog.value = v }
    fun setCorridorFog(corridorId: String, v: CorridorFog) { _corridorFog.value = org.kohra.net.CorridorFogs.replace(_corridorFog.value, corridorId, v) }
    private val _speaking = MutableStateFlow(false)
    /** True while a spoken clip is playing: the red full-screen warning stays up only as long as the voice is speaking. */
    val speaking: StateFlow<Boolean> = _speaking
    fun setSpeaking(v: Boolean) { _speaking.value = v }

    /** [urgent] advice (the stopped vehicle) replaces anything being said; the rest waits its turn and is dropped if something else is speaking. */
    data class Utterance(val clips: List<String>, val urgent: Boolean)
    private val _voice = MutableSharedFlow<Utterance>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Advice to say aloud, as VoicePlan clip names: the screen asks, the service (which owns the audio) says it in the chosen language. */
    val voice: SharedFlow<Utterance> = _voice
    fun speak(clips: List<String>, urgent: Boolean = false) { android.util.Log.d("KohraVoice", "speak " + clips.joinToString("+") + if (urgent) " (urgent)" else ""); _voice.tryEmit(Utterance(clips, urgent)) }   // clip names only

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
