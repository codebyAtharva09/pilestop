package org.kohra

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.util.Log
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.kohra.alert.AlertHandler
import org.kohra.alert.AlertPlayer
import org.kohra.detect.Exclusions
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.geo.RoadAhead
import org.kohra.geo.SupportedRoads
import org.kohra.location.FusedSource
import org.kohra.location.LocationSource
import org.kohra.net.Alert
import org.kohra.net.Delivery
import org.kohra.reliability.AlertDistance
import org.kohra.reliability.AuthRetry
import org.kohra.reliability.ClockHealth
import org.kohra.reliability.SosUi
import org.kohra.time.HttpsDate
import org.kohra.net.AppConfig
import org.kohra.net.FogForecasts
import org.kohra.net.FogMessage
import org.kohra.net.AwsCredentials
import org.kohra.net.CognitoCredentials
import org.kohra.net.CredentialCache
import org.kohra.net.AirportReading
import org.kohra.net.HttpsPost
import org.kohra.net.Messages
import org.kohra.net.MqttClient
import org.kohra.net.Topics
import org.kohra.replay.ReplayController
import org.kohra.replay.ReplaySource
import org.kohra.time.NtpClient

/**
 * Fog Drive: a foreground service (type "location") that owns the location source, the stop
 * detector, the MQTT connection and the alert player. It is always started from a visible tap, so
 * ACCESS_BACKGROUND_LOCATION is not needed. Location is sent only while this service runs.
 *
 * The pure logic it calls (org.kohra core module) is unit-tested; this wiring was verified on real
 * devices (a tablet and an Android 13 phone) with replayed drives against the deployed stack.
 */
class FogDriveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var prefs: Prefs
    private lateinit var player: AlertPlayer
    private var mqtt: MqttClient? = null
    private var source: LocationSource? = null
    private var pipeline: Pipeline? = null
    private var deviceId: String? = null
    private var identity: AwsCredentials? = null
    private val handler = AlertHandler { FogDriveState.replay.value }
    @Volatile private var offsetMs: Long? = null
    @Volatile private var trialId: String? = null
    private val debuggable by lazy { (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 }

    private fun networkNow(): Long = System.currentTimeMillis() + (offsetMs ?: 0L)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        player = AlertPlayer(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopDrive(); return START_NOT_STICKY }
            ACTION_SOS -> startSos()
            ACTION_FOG_REPORT -> {
                val onRoad = FogDriveState.coverage.value is org.kohra.geo.Coverage.On
                if (onRoad && pipeline?.reportFog(networkNow()) == true) FogDriveState.setFogReportedAt(FogReport.active(networkNow())?.atMs)
                else FogDriveState.setMessage("Fog report needs: stopped, on a supported road, with a good GPS fix")
            }
            ACTION_FOG_UNDO -> clearFogReport()
            ACTION_TEST_REPLAY -> startReplay(intent.getStringExtra(EXTRA_TRACE) ?: "dme-nuh/A_stop", networkNow() + 5_000, "LOCAL")
            else -> if (!FogDriveState.running.value) startDrive()
        }
        // not sticky (FE-08): the system must not restart a location service from the background without a visible tap
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- start / stop

    /** Delegates to the MQTT client once it exists; until then (or without AWS config) messages are dropped, never queued. */
    @Volatile private var link: org.kohra.net.Publisher? = null
    // a debug build can keep everything about this device off AWS (Prefs.telemetryOff): used for visual testing
    private val outbox = org.kohra.net.TelemetryGate({ debuggable && prefs.telemetryOff }, { link }).also { TelemetryAudit.gate = it }

    private fun newPipeline(device: String): Pipeline {
        val config = runCatching { StopConfig.fromJson(assets.open("defaults.json").bufferedReader().readText()) }.getOrDefault(StopConfig())
        val exclusions = loadExclusions()
        deviceId = device
        return Pipeline(
            deviceId = device, vehicleType = prefs.vehicleType, publisher = outbox,
            detector = StopDetector(config) { la, lo -> exclusions.isExcluded(la, lo) },
            isReplay = { FogDriveState.replay.value },
        )
    }

    private val fog = FogForecasts()
    private var driveJob: Job? = null
    private var sosJob: Job? = null
    /** Disconnecting can block for seconds: it never runs on the main thread (FE-22). */
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var guard: org.kohra.location.LocationGuard? = null
    @Volatile private var httpOffsetMs: Long? = null

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun locationServicesOn(): Boolean =
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled

    private fun startDrive() {
        // FE-08: never start a location foreground service without the permission (Android 14 throws SecurityException), and say why
        if (!hasLocationPermission()) {
            FogDriveState.setLocationEnv(false, locationServicesOn())
            FogDriveState.setMessage("Location permission is off: Fog Drive cannot start. Allow location in the app's settings.", persistent = true)
            stopSelf(); return
        }
        try {
            startForeground(NOTIF_ID, ongoing("Fog Drive on"), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: Exception) {               // SecurityException, or ForegroundServiceStartNotAllowedException when the system forbids a start from here
            FogDriveState.setMessage("Fog Drive could not start in the foreground (${e.javaClass.simpleName}). Open the app and tap Start again.", persistent = true)
            stopSelf(); return
        }
        FogDriveState.setRunning(true)
        FogDriveState.setLocationEnv(true, locationServicesOn())
        FogDriveState.setClock(ClockHealth.status(null, null))
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            FogDriveState.setMessage("Notifications are off: warnings still play aloud and show on this screen")
        }
        val cfg = AppConfig.load(this)
        driveJob = scope.launch {
            launch { watchEnvironment() }
            // 1. GPS and the stop detector start no matter what: the screen must come alive even before AWS is linked
            val device = prefs.identityId ?: "local-${java.util.UUID.randomUUID()}"
            pipeline = newPipeline(device)
            // a debug build can take only test-provider fixes (never a real one), and drops real fixes once a test one has been seen
            val debug = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            guard = org.kohra.location.LocationGuard(simulatedOnly = debug && prefs.simulatedOnly, latch = debug)
            useSource(fusedSource())

            // 2. time sync, so timestamps from this phone and the other one are comparable. NTP first, then an HTTPS Date header (FE-09);
            //    if both fail the screens say the clock is not verified, and it is tried again every minute until it works
            launch { keepClockSynced() }

            if (cfg == null) {
                FogDriveState.setMessage("GPS on. Not linked to AWS: assets/config.json is missing (run scripts/write_config.py, then rebuild)", persistent = true)
                while (isActive) delay(60_000L)
            }
            cfg!!

            // 3. identity and MQTT. A failed sign-in is retried with a bounded back-off until it works or Stop is pressed (FE-02)
            val cognito = CognitoCredentials(cfg.region, cfg.identityPoolId, HttpsPost())
            val cache = CredentialCache({ cognito.fetch(prefs.identityId) }, { System.currentTimeMillis() / 1000 })
            val job = coroutineContext[Job]
            val creds = withContext(Dispatchers.IO) {
                AuthRetry.run(
                    cancelled = { job?.isActive != true }, sleep = { Thread.sleep(it) },
                    onFailure = { n, e, wait -> FogDriveState.setMessage("Sign-in failed (${e.message ?: e.javaClass.simpleName}). Retrying in ${wait / 1000} s (attempt $n).", persistent = true) },
                ) { cache.get() }
            } ?: return@launch
            FogDriveState.setMessage(null)
            prefs.identityId = creds.identityId
            identity = creds
            val clientId = creds.identityId
            val client = MqttClient(
                cfg, credentials = { cache.get().also { identity = it } },
                subscriptions = listOf(
                    Topics.alert(clientId) to ::onAlertMessage,
                    Topics.control(clientId) to ::onControlMessage,
                ) + corridorIds().map { id ->           // one topic per road: a "#" filter did not bring the stored forecast
                    Topics.fog(id) to { json: String -> onFogMessage(id, json) }
                },
                scope = scope,
            )
            if (!isActive) return@launch                  // Stop arrived during sign-in: no connection is made
            mqtt = client
            link = client
            client.connect()
            launch { watchConnection(client) }
            // the pipeline was built with a provisional id when no identity was saved yet: rebuild with the real one
            if (device != clientId) pipeline = newPipeline(clientId)
            awaitCancellation()
        }
    }

    private fun fusedSource() = FusedSource(this@FogDriveService, { offsetMs ?: 0L }, guard!!, { FogDriveState.replay.value })

    /** Permission and the location switch can change while Fog Drive runs (FE-07, FE-08): read them every second. */
    private suspend fun watchEnvironment() {
        while (scope.isActive) {
            FogDriveState.setLocationEnv(hasLocationPermission(), locationServicesOn())
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            FogDriveState.setAudio(org.kohra.reliability.AudioHealth.status(am.getStreamVolume(android.media.AudioManager.STREAM_ALARM), am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)))
            delay(1_000)
        }
    }

    private suspend fun keepClockSynced() {
        while (scope.isActive) {
            val ntp = withContext(Dispatchers.IO) { NtpClient.measureOffsetMs() }
            val http = if (ntp == null) withContext(Dispatchers.IO) { HttpsDate.offsetMs() } else null
            if (ntp != null) httpOffsetMs = null else if (http != null) httpOffsetMs = http
            offsetMs = ntp ?: http ?: offsetMs
            val status = ClockHealth.status(ntp, httpOffsetMs)
            FogDriveState.setClock(status)
            FogDriveState.setClockOffset(offsetMs)
            delay(if (status.verified) 10 * 60_000L else 60_000L)
        }
    }

    private fun stopDrive() {
        driveJob?.cancel(); driveJob = null          // a sign-in or connection still in flight is abandoned (FE-22)
        sosJob?.cancel(); sosJob = null
        source?.stop(); source = null
        clearFogReport()
        val m = mqtt; mqtt = null; link = null
        if (m != null) ioExecutor.execute { runCatching { m.disconnect() } }
        FogDriveState.setRunning(false); FogDriveState.setReplay(false); FogDriveState.showAlert(null); FogDriveState.setAhead(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); ioExecutor.shutdown(); super.onDestroy() }

    private fun clearFogReport() { FogReport.clear(); FogDriveState.setFogReportedAt(null) }

    private fun useSource(next: LocationSource) {
        source?.stop()
        source = next
        try {
            next.start { f ->
                FogDriveState.setFix(f.speedKmh, f.accM, f.lat, f.lon, f.headingDeg, f.speedKnown)
                pipeline?.onFix(f)
            }
        } catch (e: SecurityException) {                 // the permission was withdrawn between the check and the request
            FogDriveState.setLocationEnv(false, locationServicesOn())
            FogDriveState.setMessage("Location permission was removed: alerts paused.", persistent = true)
        }
    }

    // ---------------------------------------------------------------- SOS (FE-04)

    /** Sends a stop alert and reports the truth: sending, handed over / acknowledged by the broker, or NOT SENT. Retries for 20 s while the fix stays fresh and stopped. */
    private fun startSos() {
        if (sosJob?.isActive == true) return
        val p = pipeline
        if (p == null) { FogDriveState.setSos(SosUi.refused(SosUi.Refusal.NO_FIX)); return }
        sosJob = scope.launch(Dispatchers.IO) {
            val job = coroutineContext[Job]
            org.kohra.reliability.SosSender(
                prepare = { p.prepareSos(networkNow()) },
                send = { topic, json -> outbox.publishAwait(topic, json, 1, 4_000L) },
                report = { FogDriveState.setSos(it) },
                nowMs = { System.currentTimeMillis() }, sleep = { Thread.sleep(it) }, windowMs = SOS_RETRY_WINDOW_MS,
            ).run(cancelled = { job?.isActive != true })
        }
    }

    private suspend fun watchConnection(client: MqttClient) {
        var lastUp: Long? = null                       // the last moment the link was seen up, not when it was made
        var ticks = 0
        while (scope.isActive) {
            val up = client.isConnected.value
            if (up) lastUp = System.currentTimeMillis()
            FogDriveState.setConnected(up, lastUp)
            // a fog state that stops being refreshed must turn stale by itself, without waiting for the next message
            if (++ticks % 30 == 0) FogDriveState.setFogRisk(fog.text(networkNow()))
            delay(1_000)
        }
    }

    // ---------------------------------------------------------------- incoming messages

    private fun onAlertMessage(json: String) {
        val a = runCatching { Alert.parse(json) }.getOrNull() ?: return
        if (!handler.shouldPlay(a, networkNow())) return             // expired, duplicate, or replay mismatch
        if (handler.wouldCutOffWarning(a, networkNow())) return       // the red warning on screen matters more than a caution
        FogDriveState.showAlert(FogDriveState.AlertShown(a, System.currentTimeMillis()))
        // no marker, path or countdown on the map: the alert carries a distance RANGE (a bucket), not a position (FE-10)
        showAlertNotification(a)
        player.play(handler.clipFor(a, prefs.voice), handler.hasVoice(a)) {
            val device = identity?.identityId ?: return@play
            val t4 = networkNow()                                    // already phone clock + offset
            outbox.publish(Topics.ack(device), Messages.ack(a, device, t4, offsetMs, networkLabel(), trialId ?: "live"), 1)   // "live": the Trials table needs a key
        }
    }

    private fun onControlMessage(json: String) {
        // a malformed message gives null and never throws on the MQTT thread (FE-27)
        val cmd = org.kohra.net.ControlMessage.parseReplay(json) ?: return
        trialId = cmd.trialId
        startReplay(cmd.traceId, cmd.startAtMs, trialId)
    }

    private fun onFogMessage(corridorId: String, json: String) {
        val msg = FogMessage.fromJson(json) ?: return
        // the one-line fog status (ours): never shows an old, unavailable or low-risk-by-default reading
        FogDriveState.setFogRisk(fog.receive(corridorId, msg, networkNow()))
        // the per-corridor fog model behind the map screens (Sanket's): an UNAVAILABLE message must never reach it as "0 m visibility"
        val corridorVisibility = runCatching { JSONObject(json) }.getOrNull()?.let { if (it.isNull("visibilityM") || !it.has("visibilityM")) null else it.optInt("visibilityM") }
        // a retained message from before this phone connected is checked like any other: an old HIGH never becomes "live" here
        if (msg.unavailable || corridorVisibility == null || !fog.isCurrent(msg, networkNow())) {
            FogDriveState.clearCorridorFog(corridorId)
        } else {
            FogDriveState.setCorridorFog(corridorId, org.kohra.net.CorridorFog(msg.armed, corridorVisibility, msg.validAt ?: "", msg.airport, System.currentTimeMillis(), forecastVisibilityM = msg.forecastVisibilityM))
        }
    }

    /** Replace GPS with a recorded trace. Refused without a clock offset: the trial could not be measured. */
    private fun startReplay(traceId: String, startAtMs: Long, trial: String?) {
        trialId = trial
        // a LOCAL replay (the debug sheet's own button) measures nothing, so it does not need the clock sync that a measured two-device
        // trial does; it can run with no network at all
        val delay = ReplayController.delayMs(startAtMs, System.currentTimeMillis(), offsetMs ?: if (trial == "LOCAL") 0L else null)
        if (delay == null) { FogDriveState.setMessage("Replay refused: no time sync"); return }
        val csv = runCatching { assets.open("traces/$traceId.csv").bufferedReader().readText() }.getOrElse {
            FogDriveState.setMessage("Unknown trace $traceId"); return
        }
        FogDriveState.setReplay(true)
        clearFogReport()                 // a real report must not travel into a replay
        // a clean detector: no real-GPS history, recent fixes or stop cooldown carried into the replay
        deviceId?.let { pipeline = newPipeline(it) }
        val src = ReplaySource(csv, clock = { networkNow() })
        source?.stop(); source = src
        FogDriveState.setMessage(null)
        src.startAt(startAtMs, onEnd = { scope.launch { endReplay(src) } }) { f ->
            FogDriveState.setFix(f.speedKmh, f.accM, f.lat, f.lon, f.headingDeg)
            FogDriveState.setCoverage(supported.locate(f.lat, f.lon))
            pipeline?.onFix(f)
        }
    }

    /**
     * The replay is over (FE-11): leave replay mode and hand the location back to the SAME guard as before, so "simulated only" and the
     * latch still apply and no real fix can slip into the pipeline. Does nothing if Stop already ended the drive or another source took over.
     */
    /**
     * A replay ends by STOPPING Fog Drive: the same path as the Stop button. It never switches to the live location source on its own,
     * so finishing a test cannot start real GPS collection or live publishing. The user starts a new drive with a visible tap.
     */
    private fun endReplay(finished: LocationSource) {
        if (source !== finished || !FogDriveState.running.value) return
        trialId = null
        stopDrive()
        FogDriveState.replayFinished()
    }

    /** The same corridor files, read once more to answer "is this phone on a supported road?" for the screen. */
    private val supported: SupportedRoads by lazy {
        SupportedRoads(corridorIds().associateWith { id -> assets.open("corridors/$id.geojson").bufferedReader().readText() })
    }

    // ---------------------------------------------------------------- helpers

    private fun corridorIds(): List<String> =
        (assets.list("corridors") ?: emptyArray())
            .filter { it.endsWith(".geojson") && !it.endsWith(".exclusions.geojson") }
            .map { it.removeSuffix(".geojson") }

    private fun loadExclusions(): Exclusions {
        val texts = (assets.list("corridors") ?: emptyArray()).filter { it.endsWith(".exclusions.geojson") }
            .map { assets.open("corridors/$it").bufferedReader().readText() }
        return if (texts.isEmpty()) Exclusions(emptyList()) else Exclusions.fromGeoJson(*texts.toTypedArray())
    }

    private fun networkLabel(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return when {
            caps == null -> "NONE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            else -> "OTHER"
        }
    }

    private fun ongoing(text: String): Notification {
        ensureChannels()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CH_ONGOING).setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Kohra Alert").setContentText(text).setContentIntent(open).setOngoing(true).build()
    }

    /** Wakes the screen on an alert (full-screen intent); falls back to a heads-up notification if not granted. */
    /**
     * The alert notification is a second channel for the warning, never the only one: the spoken clip and the in-app warning
     * do not depend on it. Safe fallbacks: with notifications off (Android 13+ denied permission, or switched off in settings) nothing
     * is posted; on Android 14+ the full-screen intent is used only if the user has allowed it, otherwise a normal heads-up
     * notification is shown; and a failure to post is swallowed rather than allowed to interrupt the warning.
     */
    private fun showAlertNotification(a: Alert) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        ensureChannels()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = if (a.level == "POSSIBLE") "Traffic ahead may be slow" else "Careful! ${AlertDistance.sentence(a.distanceBucketM)}. Reduce speed."
        val b = NotificationCompat.Builder(this, CH_ALERT).setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Kohra Alert").setContentText(text).setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setContentIntent(open).setAutoCancel(true)
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || runCatching { nm.canUseFullScreenIntent() }.getOrDefault(false)
        if (fullScreenAllowed) b.setFullScreenIntent(open, true)
        runCatching { nm.notify(NOTIF_ALERT_ID, b.build()) }
    }

    private fun ensureChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_ONGOING, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, getString(R.string.notification_alert_channel), NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        private const val SOS_RETRY_WINDOW_MS = 20_000L
        const val ACTION_STOP = "org.kohra.STOP"
        const val ACTION_SOS = "org.kohra.SOS"
        const val ACTION_FOG_REPORT = "org.kohra.FOG_REPORT"
        const val ACTION_FOG_UNDO = "org.kohra.FOG_UNDO"
        const val ACTION_TEST_REPLAY = "org.kohra.TEST_REPLAY"
        const val EXTRA_TRACE = "trace"
        private const val CH_ONGOING = "fogdrive"
        private const val CH_ALERT = "alerts"
        private const val NOTIF_ID = 1
        private const val NOTIF_ALERT_ID = 2
        @Suppress("unused") private const val TAG = "FogDrive"
    }
}
