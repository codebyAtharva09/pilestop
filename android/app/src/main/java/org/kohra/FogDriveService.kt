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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
        player = AlertPlayer(this).also { it.onSpeaking = { v -> FogDriveState.setSpeaking(v) } }
        scope.launch { FogDriveState.voice.collect { u -> player.speak(u.clips, prefs.voiceLang, u.urgent) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopDrive(); return START_NOT_STICKY }
            ACTION_SOS -> startSos()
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
            // a stopped vehicle is reported only on a foggy road (the yellow line); a labelled replay is test data and is let through
            stopAllowed = { f ->
                FogDriveState.replay.value ||
                    // not on a highway (the map says so, recently): no stop report, even in fog
                    (!(FogDriveState.onHighway.value == false && System.currentTimeMillis() - FogDriveState.onHighwayAtMs < 60_000L)) &&
                    org.kohra.net.FogAhead.inFogNow(FogDriveState.fogAhead.value, org.kohra.weather.HazardGuidance.Point(f.lat, f.lon), System.currentTimeMillis())
            },
        )
    }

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
        val cfg = AppConfig.load(this)
        driveJob = scope.launch {
            launch { watchEnvironment() }
            launch { watchAreaFog() }
            launch { watchFogAhead() }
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

    /**
     * Fog for wherever the driver is, on any road: Open-Meteo asked for the 25 km grid cell the phone is in (never the exact position),
     * again every 15 minutes or when the driver enters another cell. Nothing is asked for in a replay (its positions are recorded, not
     * the driver's) or while Fog Drive is off, and a failed or unreadable answer leaves "not received", which is never shown as clear.
     */
    private suspend fun watchAreaFog() {
        var cell: org.kohra.net.AreaFog.Cell? = null
        var at: Long? = null
        while (scope.isActive) {
            val p = FogDriveState.position.value
            if (p != null && !FogDriveState.replay.value) {
                val here = org.kohra.net.AreaFog.cellOf(p.lat, p.lon)
                val now = System.currentTimeMillis()
                if (!org.kohra.net.AreaFog.fresh(cell, at, here, now)) {
                    val body = withContext(Dispatchers.IO) { fetchAreaForecast(here) }
                    val fog = body?.let { org.kohra.net.AreaFog.parse(it, System.currentTimeMillis()) }
                    if (fog != null) { FogDriveState.setAreaFog(fog); cell = here; at = now }
                    else { if (cell?.key != here.key) FogDriveState.setAreaFog(null); at = now - org.kohra.net.AreaFog.REFRESH_MS + 60_000L; cell = here }   // try again in a minute
                }
            }
            delay(10_000)
        }
    }

    private fun fetchAreaForecast(c: org.kohra.net.AreaFog.Cell): String? = fetchForecastUrl(org.kohra.net.AreaFog.url(c))

    private fun fetchForecastUrl(url: String): String? = runCatching {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout = 8_000; conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", "KohraAlert/0.1 (hackathon prototype)")
            if (conn.responseCode != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }.getOrNull()

    /**
     * Fog on the way ahead: the forecast at 5, 10, 15 and 20 km along the direction of travel (see FogAhead), asked for again after 10 minutes,
     * after 2.5 km of driving, or when the direction changes by more than 45 degrees. The direction is the GPS heading, or else the direction
     * between positions 15 m or more apart. Nothing is asked for in a replay, or without a direction; a failed answer is retried in a minute.
     */
    private suspend fun watchFogAhead() {
        var last: org.kohra.net.FogAhead.Result? = null
        var prev: org.kohra.weather.HazardGuidance.Point? = null
        var derived: Double? = null
        var retryAt = 0L
        var testZone: org.kohra.weather.HazardGuidance.Point? = null
        var testHeading = 0.0
        while (scope.isActive) {
            val p = FogDriveState.position.value
            if (p != null && (!FogDriveState.replay.value || (debuggable && prefs.testFogAheadM > 0))) {   // a replay asks for no forecast, except the debug test fog
                val cur = org.kohra.weather.HazardGuidance.Point(p.lat, p.lon)
                val pv = prev
                if (pv == null) prev = cur
                else if (org.kohra.weather.HazardGuidance.haversineM(pv, cur) >= 15.0) { derived = org.kohra.weather.HazardGuidance.bearing(pv, cur); prev = cur }
                val heading = FogDriveState.headingDeg?.toDouble() ?: derived
                val now = System.currentTimeMillis()
                val l = last
                if (heading != null && now >= retryAt && (
                        l == null || now - l.atMs > org.kohra.net.FogAhead.REFRESH_MS ||
                            org.kohra.weather.HazardGuidance.haversineM(l.origin, cur) > org.kohra.net.FogAhead.REFRESH_DISTANCE_M ||
                            run { val d = Math.abs(l.headingDeg - heading) % 360; (if (d > 180) 360 - d else d) > 45 })
                ) {
                    val samples = org.kohra.net.FogAhead.samplesWithHere(cur, heading)
                    val testM = if (debuggable) prefs.testFogAheadM else 0
                    val readings = if (testM > 0) {
                        // TEST ONLY (debug build, switched on by hand, never a forecast, never sent): fixed on the map from the first reading, 2.5 km bands of
                        // fog with 2.5 km clear between them, getting denser: LOW (testM..), then MEDIUM, then HIGH. Lets a drive run through every fog message.
                        val z = testZone ?: org.kohra.net.FogAhead.destination(cur, heading, testM.toDouble()).also { testZone = it; testHeading = heading }
                        samples.map { s ->
                            val d = org.kohra.weather.HazardGuidance.haversineM(s.point, z)
                            val diff = Math.abs(org.kohra.weather.HazardGuidance.bearing(z, s.point) - testHeading) % 360
                            val along = if (d < 1.0 || (if (diff > 180) 360 - diff else diff) < 90) d else -d
                            val band = Math.floor(along / 2500.0).toInt()
                            val vis = if (band < 0 || band % 2 != 0) 8000 else when (band / 2) { 0 -> 800; 1 -> 350; else -> 100 }
                            org.kohra.net.FogAhead.Reading(s.distanceM, s.point, vis)
                        }
                    } else {
                        val body = withContext(Dispatchers.IO) { fetchForecastUrl(org.kohra.net.FogAhead.url(samples)) }
                        body?.let { org.kohra.net.FogAhead.parse(it, samples, System.currentTimeMillis()) }
                    }
                    if (readings != null) {
                        last = org.kohra.net.FogAhead.Result(cur, heading, readings, System.currentTimeMillis()); FogDriveState.setFogAhead(last)
                    } else retryAt = now + 60_000L
                }
            }
            delay(10_000)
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
        val m = mqtt; mqtt = null; link = null
        if (m != null) ioExecutor.execute { runCatching { m.disconnect() } }
        FogDriveState.setRunning(false); FogDriveState.setReplay(false); FogDriveState.showAlert(null); FogDriveState.setAhead(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); ioExecutor.shutdown(); super.onDestroy() }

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
        while (scope.isActive) {
            val up = client.isConnected.value
            if (up) lastUp = System.currentTimeMillis()
            FogDriveState.setConnected(up, lastUp)
            delay(1_000)
        }
    }

    // ---------------------------------------------------------------- incoming messages

    private fun onAlertMessage(json: String) {
        val a = runCatching { Alert.parse(json) }.getOrNull() ?: return
        if (!handler.shouldPlay(a, networkNow())) return             // expired, duplicate, or replay mismatch
        FogDriveState.showAlert(FogDriveState.AlertShown(a, System.currentTimeMillis()))
        // no marker, path or countdown on the map: the alert carries a distance RANGE (a bucket), not a position (FE-10)
        showAlertNotification(a)
        // a soft chime never cuts off a red warning that is still speaking (the card still updates)
        if (handler.wouldCutOffWarning(a, player.voiceActive)) return
        player.play(listOf(handler.clipFor(a)), handler.hasVoice(a), prefs.voiceLang) {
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
        // no visibility in the message is not "0 m" and not "clear": it is ignored (FE-01, FE-27)
        val fog = org.kohra.net.FogMessage.parse(json, System.currentTimeMillis()) ?: return
        FogDriveState.setCorridorFog(corridorId, fog)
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
        // a clean detector: no real-GPS history, recent fixes or stop cooldown carried into the replay
        deviceId?.let { pipeline = newPipeline(it) }
        val src = ReplaySource(csv, clock = { networkNow() })
        source?.stop(); source = src
        FogDriveState.setMessage(null)
        src.startAt(startAtMs, onEnd = { scope.launch { endReplay(src) } }) { f ->
            FogDriveState.setFix(f.speedKmh, f.accM, f.lat, f.lon, f.headingDeg)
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
    private fun showAlertNotification(a: Alert) {
        ensureChannels()
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = if (a.level == "POSSIBLE") "Traffic ahead may be slow" else "Careful! ${AlertDistance.sentence(a.distanceBucketM)}. Reduce speed."
        val n = NotificationCompat.Builder(this, CH_ALERT).setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Kohra Alert").setContentText(text).setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setFullScreenIntent(open, true).setAutoCancel(true).build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ALERT_ID, n)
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
        const val ACTION_TEST_REPLAY = "org.kohra.TEST_REPLAY"
        const val EXTRA_TRACE = "trace"
        private const val CH_ONGOING = "fogdrive"
        private const val CH_ALERT = "alerts"
        private const val NOTIF_ID = 1
        private const val NOTIF_ALERT_ID = 2
        @Suppress("unused") private const val TAG = "FogDrive"
    }
}
