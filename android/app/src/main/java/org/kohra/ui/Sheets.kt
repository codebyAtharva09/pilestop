package org.kohra.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.nav.Place
import org.kohra.nav.Places
import org.kohra.net.CorridorFog
import org.kohra.weather.CoverageFog
import org.kohra.weather.FogWeather
import org.kohra.weather.RouteReadiness
import java.time.ZoneId

/** One route choice with the numbers the screen shows; all from the router's answer or measured from it. */
data class RouteInfo(
    val lines: List<org.kohra.geo.RoadAhead.Point>,
    val distanceM: Double,
    val durationS: Double,
    val via: String?,
    val coverage: List<FogCoverage.Stretch>,
    /** Corridors the route runs beside without being measured on them (approximate corridor shapes). */
    val near: Set<String> = emptySet(),
)

/** The content column every sheet uses: scrolls when expanded, clears the navigation bar. */
@Composable
fun SheetColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = KohraColors.TextMuted)

// ---------------------------------------------------------------- Fog Drive (Explore)

/**
 * Fog Drive activation and readiness. Collapsed: on/off, the compact indicators and the one big button.
 * Expanded: speed, GPS / network / fog risk, messages, SOS (enabled only when stopped), the replay test tools.
 */
@Composable
fun FogDriveSheet(
    running: Boolean, replay: Boolean, speed: Float, acc: Float?, connected: Boolean, fog: CoverageFog.Status,
    message: String?, offline: Boolean, clockOffset: Long?, parked: Boolean,
    onStartStop: () -> Unit, onSos: () -> Unit, onReplay: (String) -> Unit, onFogReport: (Boolean) -> Unit = {},
    corridorFog: Map<String, CorridorFog> = emptyMap(), nowMs: Long = 0L, decorate: Boolean = false,
    preview: org.kohra.WeatherPreview = org.kohra.WeatherPreview.OFF, onPreview: (org.kohra.WeatherPreview) -> Unit = {},
    onTestRoute: (kind: String) -> Unit = {},
    gps: org.kohra.reliability.GpsHealth.Status = org.kohra.reliability.GpsHealth.Status.OK, speedKnown: Boolean = true,
    sos: org.kohra.reliability.SosUi.State = org.kohra.reliability.SosUi.IDLE, clockWarning: String? = null,
    vehicleType: String? = null, onVehicle: (String) -> Unit = {},
    audio: org.kohra.reliability.AudioHealth.Status = org.kohra.reliability.AudioHealth.Status.OK,
    onWarningPreview: (confirmed: Boolean) -> Unit = {},
    onSosPreview: (org.kohra.reliability.SosUi.State) -> Unit = {},
) = SheetColumn {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fog Drive", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (running) Pill("ON", KohraColors.Good, KohraColors.OnGood) else Pill("OFF", KohraColors.CardRaised, KohraColors.TextMuted)
                if (replay) Pill("REPLAY", AlertColors.Caution, AlertColors.CautionInk)
            }
            Muted(if (running) "Listening for fog warnings on supported expressways" else "Off: no location is collected")
        }
        Button(
            onClick = onStartStop,
            colors = if (running) ButtonDefaults.buttonColors(containerColor = KohraColors.CardRaised, contentColor = KohraColors.Text)
            else ButtonDefaults.buttonColors(containerColor = KohraColors.Good, contentColor = KohraColors.OnGood),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.height(52.dp),
        ) { Text(if (running) "Stop" else "Start", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    }
    Indicators(running, acc, connected, fog.tone, vertical = false, gpsStatus = gps.takeIf { running })
    if (running && offline) Banner("Offline: you will not get alerts", AlertColors.DangerDeep)
    // GPS lost / location off / permission off: said in words, because every alert depends on it (FE-07, FE-08)
    if (running && gps in listOf(org.kohra.reliability.GpsHealth.Status.LOST, org.kohra.reliability.GpsHealth.Status.LOCATION_OFF, org.kohra.reliability.GpsHealth.Status.PERMISSION_REVOKED)) {
        Banner(org.kohra.reliability.GpsHealth.text(gps, null), AlertColors.DangerDeep)
    }
    // the clock is not verified, or is wrong: alerts can be dropped as expired (FE-09). Never silent.
    if (running) clockWarning?.let { Banner(it, AlertColors.Caution, textColor = AlertColors.CautionInk) }
    if (running) org.kohra.reliability.AudioHealth.warning(audio)?.let { Banner(it, AlertColors.Caution, textColor = AlertColors.CautionInk) }
    message?.let { Banner(it, KohraColors.CardRaised, textColor = KohraColors.Text) }

    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.Bottom) {
        // unknown or stale: a dash, never the last reading and never 0 (FE-06, FE-07)
        Text(if (running && speedKnown && org.kohra.reliability.GpsHealth.live(gps)) "${speed.toInt()}" else "—", fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold)
        Text(" km/h", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium, color = KohraColors.TextMuted)
    }
    val gpsText = org.kohra.reliability.GpsHealth.text(gps, acc)
    val gpsTone = when (gps) {
        org.kohra.reliability.GpsHealth.Status.OK -> Tone.Good
        org.kohra.reliability.GpsHealth.Status.NOT_RUNNING, org.kohra.reliability.GpsHealth.Status.WAITING -> Tone.Neutral
        else -> Tone.Warn
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusCard("GPS", gpsText, gpsTone, Modifier.weight(1f))
        StatusCard("NETWORK", if (running && connected) "Connected" else "Not connected", if (running && connected) Tone.Good else if (running) Tone.Warn else Tone.Neutral, Modifier.weight(1f))
    }
    if (parked) {
        // parked and pre-drive: what the forecast says for where this vehicle is, then the weather card of each corridor
        // (the foggiest first and in full, the other compact), each named for its own road
        if (preview != org.kohra.WeatherPreview.OFF) Banner("SYNTHETIC PREVIEW: not real weather", AlertColors.Caution, textColor = AlertColors.CautionInk)
        StatusCard(fogCardLabel(fog), fog.text, fogTone(fog.tone), Modifier.fillMaxWidth())
        fog.detail?.let { Muted(it) }
        SectionTitle("Monitored expressways")
        val zone = ZoneId.systemDefault()
        val ids = RouteReadiness.KNOWN
        val order = ids.sortedBy { corridorFog[it]?.visibilityM ?: Int.MAX_VALUE }
        order.forEachIndexed { i, id ->
            FogWeatherCard(FogWeather.build(id, corridorFog[id], nowMs, zone, replay, FogWeather.reasonNoneCanArrive(running, connected || preview != org.kohra.WeatherPreview.OFF)), animate = decorate && i == 0, compact = i > 0)
        }
        Muted("Warnings come from vehicles that stopped ahead; the forecast does not replace them.")
    } else {
        // moving: only the compact risk indicator, as before
        StatusCard(fogCardLabel(fog), fog.text, fogTone(fog.tone), Modifier.fillMaxWidth())
        fog.detail?.let { Muted(it) }
        Muted("A forecast or an airport's reading, not the visibility measured on your road. Warnings come from vehicles that stopped ahead.")
    }

    val sosBusy = sos.phase == org.kohra.reliability.SosUi.Phase.SENDING
    Button(
        onClick = onSos, enabled = running && !sosBusy && org.kohra.reliability.GpsHealth.stationaryActionsAllowed(gps, speed, speedKnown),
        colors = ButtonDefaults.buttonColors(containerColor = KohraColors.Bad, contentColor = KohraColors.OnBad, disabledContainerColor = KohraColors.Card, disabledContentColor = Color(0xFF5E7080)),
        shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(if (sosBusy) "Sending…" else "SOS (only when stopped)", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
    // what SOS did, in words: sending, sent (and how far it got), or NOT SENT. It never says drivers received a warning (FE-04)
    if (sos.phase != org.kohra.reliability.SosUi.Phase.IDLE) {
        Banner(
            sos.text,
            when (sos.phase) {
                org.kohra.reliability.SosUi.Phase.NOT_SENT -> AlertColors.DangerDeep
                org.kohra.reliability.SosUi.Phase.SENT -> KohraColors.CardRaised     // neutral: reaching the broker is not a success to celebrate
                else -> KohraColors.CardRaised
            },
            textColor = when (sos.phase) { org.kohra.reliability.SosUi.Phase.NOT_SENT -> Color.White; else -> KohraColors.Text },
        )
    }
    Muted("SOS sends a stop alert to other Kohra Alert drivers behind you. It does not call emergency services.")

    // a driver's own report that there is fog here: only when stopped (never while driving)
    val reportedAt by org.kohra.FogDriveState.fogReportedAt.collectAsState()
    val leftMin = reportedAt?.let { (org.kohra.FogReport.WINDOW_MS - (System.currentTimeMillis() - it)) / 60_000 }?.takeIf { running && it >= 0 }
    OutlinedButton(
        onClick = { onFogReport(leftMin == null) },
        enabled = running && UiRules.sosEnabled(speed),
        shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(52.dp),
    ) { Text(if (leftMin != null) "Fog reported, $leftMin min left (tap to undo)" else "Report fog here (only when stopped)", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
    Muted("Your report is your observation, not a measurement. It lasts 30 minutes and counts only while you stay stopped near the spot; it is shared when the phone is online.")
    Muted("Advisory only. Not a substitute for safe driving.")
    // the vehicle type can be changed after setup (FE-25); it applies the next time Fog Drive starts
    if (vehicleType != null && !running) {
        SectionTitle("Vehicle")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOf("CAR", "BUS", "TRUCK")) {
                androidx.compose.material3.FilterChip(selected = vehicleType == v, onClick = { onVehicle(v) }, label = { Text(v.lowercase().replaceFirstChar { it.uppercase() }) })
            }
        }
    }

    // replay controls and the clock offset are for testing: only in a debug build, folded away until asked for
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // never while moving: the long testing block must not push the driver's own display off the screen
    if (isDebuggable(ctx) && parked) {
        var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("TESTING AND DIAGNOSTICS", Modifier.weight(1f), fontSize = 12.sp, letterSpacing = 1.5.sp, color = KohraColors.TextMuted)
            Text(if (open) "Hide" else "Show", fontSize = 13.sp, color = KohraColors.TextMuted)
        }
        if (open) {
            if (running && parked) {
                OutlinedButton(onClick = { onReplay("dme-nuh/A_stop") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Replay stop trace (testing)") }
                OutlinedButton(onClick = { onReplay("dme-nuh/B_approach") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Replay as approaching vehicle (second device)") }
            }
            // a navigation route drawn from the corridor's own line (no router, so no re-routing), for reviewing the navigation screen on a
            // simulated trace. The first starts on the corridor and plays the labelled replay trace; the second starts 1.2 km before it
            if (running && parked) {
                OutlinedButton(onClick = { onTestRoute("corridor") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Test navigation on the corridor with the replay trace (SYNTHETIC route)")
                }
                OutlinedButton(onClick = { onTestRoute("approach") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Test navigation approaching the corridor (SYNTHETIC route, simulated position)")
                }
                OutlinedButton(onClick = { onTestRoute("long") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Test the trip bar with a long trip, 1 h 27 min (SYNTHETIC route, simulated position)")
                }
            }
            Muted(if (clockOffset == null) "Clock not synced: trials will not be measured" else "Clock offset $clockOffset ms")
            // the full-screen warning, drawn from a labelled SYNTHETIC alert: display only, no sound, no notification, no acknowledgement, nothing sent
            OutlinedButton(onClick = { onWarningPreview(true) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Preview a CONFIRMED warning (SYNTHETIC, display only)") }
            OutlinedButton(onClick = { onWarningPreview(false) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Preview a POSSIBLE warning (SYNTHETIC, display only)") }
            // the SOS result texts, drawn from the real wording objects; nothing is sent (the SOS transport is never touched)
            OutlinedButton(onClick = { onSosPreview(org.kohra.reliability.SosUi.notSent("no connection to the Kohra server")) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Preview SOS: NOT SENT (display only)") }
            OutlinedButton(onClick = { onSosPreview(org.kohra.reliability.SosUi.sent(true)) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Preview SOS: reached broker (display only)") }
            OutlinedButton(onClick = { onSosPreview(org.kohra.reliability.SosUi.sent(false)) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Text("Preview SOS: attempted (display only)") }
            // a labelled SYNTHETIC stale forecast, only to review how a stale forecast looks; the real messages are untouched
            listOf(
                org.kohra.WeatherPreview.STALE to "a stale forecast", org.kohra.WeatherPreview.HIGH to "a HIGH-risk forecast", org.kohra.WeatherPreview.LOW to "a low-risk forecast",
                org.kohra.WeatherPreview.NONE to "no forecast received",
            ).forEach { (which, what) ->
                OutlinedButton(onClick = { onPreview(if (preview == which) org.kohra.WeatherPreview.OFF else which) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(if (preview == which) "Stop the synthetic weather preview" else "Preview $what (SYNTHETIC, not real weather)")
                }
            }

            // location source: with this on, only Android test-provider fixes are used, so a simulated run can never
            // take (or publish) the real position. It applies the next time Fog Drive starts.
            val prefs = androidx.compose.runtime.remember { org.kohra.Prefs(ctx) }
            var simulatedOnly by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(prefs.simulatedOnly) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Use only simulated location (applies on next start)", Modifier.weight(1f), fontSize = 14.sp, color = KohraColors.TextMuted)
                androidx.compose.material3.Switch(checked = simulatedOnly, onCheckedChange = { simulatedOnly = it; prefs.simulatedOnly = it })
            }
            Muted("Location fixes used: ${org.kohra.LocationAudit.used}; real or live fixes dropped: ${org.kohra.LocationAudit.dropped}")
            // telemetry: with this on, nothing about this device (position, stops, SOS, acknowledgements) is published to AWS
            var telemetryOff by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(prefs.telemetryOff) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Do not send telemetry to AWS (applies at once)", Modifier.weight(1f), fontSize = 14.sp, color = KohraColors.TextMuted)
                androidx.compose.material3.Switch(checked = telemetryOff, onCheckedChange = { telemetryOff = it; prefs.telemetryOff = it })
            }
            Muted("Messages withheld from AWS: ${org.kohra.TelemetryAudit.gate?.withheld ?: 0}; sent: ${org.kohra.TelemetryAudit.gate?.sent ?: 0}")
            // every change of the navigation voice's mute state, and whether a touch or key press came just before it
            val changes = org.kohra.VoiceAudit.audit.entries
            Muted(
                if (changes.isEmpty()) "Voice mute changes: none recorded"
                else "Voice mute changes: " + changes.joinToString("; ") { e ->
                    val s = (e.atMs / 1000) % 100_000
                    "${if (e.muted) "muted" else "unmuted"} (${e.cause.name.lowercase().replace('_', ' ')}) at ${s}s"
                },
            )
        }
    }
}

/** The card's title: it names the regional estimate only when there is one for the corridor in question. */
fun fogCardLabel(fog: CoverageFog.Status): String =
    if (fog.kind == CoverageFog.Kind.LOW || fog.kind == CoverageFog.Kind.HIGH) "FOG RISK (REGIONAL ESTIMATE)" else "FOG FORECAST"

fun fogTone(t: CoverageFog.Tone): Tone = when (t) { CoverageFog.Tone.GOOD -> Tone.Good; CoverageFog.Tone.WARN -> Tone.Warn; CoverageFog.Tone.NEUTRAL -> Tone.Neutral }

// ---------------------------------------------------------------- nearby

@Composable
fun NearbySheet(
    category: Places.Category, fromYou: Boolean, busy: Boolean, error: String?, results: List<Pair<Place, Double>>,
    onPick: (Place) -> Unit, onClose: () -> Unit,
) = SheetColumn {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(category.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Muted(if (fromYou) "Near you · straight-line distance" else "Around the map centre · straight-line distance")
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = KohraColors.Text) }
    }
    when {
        busy -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = KohraColors.Route); Text("Searching OpenStreetMap…")
        }
        error != null -> Text(error, color = KohraColors.Warn)
        results.isEmpty() -> Muted("None found here in OpenStreetMap data. Move the map and try again.")
        else -> Column { results.forEach { (p, m) -> PlacePinRow(category.pin, p.name, p.detail, UiRules.distanceText(m)) { onPick(p) } } }
    }
    Muted("Places from OpenStreetMap via Photon; opening hours and services are not known.")
}

// ---------------------------------------------------------------- place

@Composable
fun PlaceSheet(
    place: Place, distanceM: Double?, saved: Boolean, parked: Boolean,
    onDirections: () -> Unit, onToggleSave: () -> Unit, onClose: () -> Unit,
) = SheetColumn {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(place.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (place.detail.isNotBlank()) Muted(place.detail)
            distanceM?.let { Muted("${UiRules.distanceText(it)} from you in a straight line") }
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = KohraColors.Text) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onDirections, enabled = parked, shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = KohraColors.Route, contentColor = Color.White),
            modifier = Modifier.weight(1f).height(52.dp),
        ) { Text("Directions", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        OutlinedButton(onClick = onToggleSave, shape = RoundedCornerShape(16.dp), modifier = Modifier.height(52.dp)) {
            Icon(Icons.Filled.Star, contentDescription = null, tint = if (saved) KohraColors.Warn else KohraColors.TextMuted)
            Text(if (saved) "  Saved" else "  Save")
        }
    }
    if (!parked) Muted("Directions can be set up when the vehicle is stopped.")
    Muted(String.format(java.util.Locale.ROOT, "%.5f, %.5f", place.lat, place.lon))
}

// ---------------------------------------------------------------- route planning

/** The floating trip card: from, stops, to; change the start, swap, add or remove stops (parked only). */
@Composable
fun PlanHeader(
    origin: Place?, stops: List<Place>, destination: Place, editable: Boolean, canSwap: Boolean,
    onBack: () -> Unit, onOrigin: () -> Unit, onDestination: () -> Unit, onAddStop: () -> Unit,
    onRemoveStop: (Int) -> Unit, onSwap: () -> Unit, modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = KohraColors.Card, tonalElevation = 6.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KohraColors.Text) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("From", origin?.name ?: "Your location", editable, onOrigin)
                stops.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field("Stop ${i + 1}", s.name, false, {}, Modifier.weight(1f))
                        if (editable) IconButton(onClick = { onRemoveStop(i) }, Modifier.size(36.dp)) { Icon(Icons.Filled.Close, contentDescription = "Remove stop", tint = KohraColors.TextMuted) }
                    }
                }
                Field("To", destination.name, editable, onDestination)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onSwap, enabled = editable && canSwap) {
                    Text("⇅", fontSize = 22.sp, color = if (editable && canSwap) KohraColors.Text else KohraColors.CardRaised)
                }
                if (stops.size < 3) IconButton(onClick = onAddStop, enabled = editable) {
                    Icon(Icons.Filled.Add, contentDescription = "Add stop", tint = if (editable) KohraColors.Text else KohraColors.CardRaised)
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, clickable: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth().then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(12.dp), color = KohraColors.CardRaised,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.size(width = 56.dp, height = 20.dp), color = KohraColors.TextMuted, fontSize = 13.sp)
            Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
        }
    }
}

/** What happens when the driver presses the main button of the route sheet. */
enum class StartState { READY, NEED_FOG_DRIVE, WAITING_GPS, CUSTOM_ORIGIN }

@Composable
fun PlanSheet(
    routes: List<RouteInfo>, selected: Int, busy: Boolean, error: String?, hasStops: Boolean,
    prefsAvoidTolls: Boolean, prefsAvoidHighways: Boolean, editable: Boolean,
    corridorFog: Map<String, CorridorFog>, nowMs: Long, startState: StartState, arrivalPossible: Boolean,
    running: Boolean, connected: Boolean, accuracyM: Float?, replay: Boolean,
    onSelect: (Int) -> Unit, onAvoidTolls: (Boolean) -> Unit, onAvoidHighways: (Boolean) -> Unit,
    onStart: () -> Unit, onStartFogDrive: () -> Unit, onUseMyLocation: () -> Unit,
) = SheetColumn {
    val zone = ZoneId.systemDefault()
    val route = routes.getOrNull(selected)

    // the main action first, so it is visible in the collapsed sheet
    if (route != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(UiRules.durationText(route.durationS), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = KohraColors.Text)
                Muted(listOfNotNull(UiRules.distanceText(route.distanceM), route.via, if (arrivalPossible) "arrive about ${UiRules.arrivalText(nowMs, route.durationS, zone)}" else null).joinToString(" · "))
            }
        }
    }
    when (startState) {
        StartState.READY -> Button(
            onClick = onStart, enabled = route != null && !busy, shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = KohraColors.Route, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) { Text("Start navigation", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        StartState.NEED_FOG_DRIVE -> {
            Button(
                onClick = onStartFogDrive, shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = KohraColors.Good, contentColor = KohraColors.OnGood),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) { Text("Start Fog Drive to navigate", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            Muted("Navigation uses Fog Drive's GPS. Your location is not read until you start it.")
        }
        StartState.WAITING_GPS -> Muted("Waiting for a GPS fix from Fog Drive…")
        StartState.CUSTOM_ORIGIN -> {
            Muted("This is a preview from another starting point. Guidance always starts from where you are.")
            OutlinedButton(onClick = onUseMyLocation, enabled = editable, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) { Text("Plan from my location") }
        }
    }

    if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = KohraColors.Route); Text("Finding routes…")
    }
    error?.let { Text(it, color = KohraColors.Warn) }

    // route choices: tap a card, or the line on the map
    if (routes.isNotEmpty()) {
        SectionTitle(if (routes.size > 1) "${routes.size} routes" else "Route")
        val tags = UiRules.routeTags(routes.map { it.durationS }, routes.map { it.distanceM })
        routes.forEachIndexed { i, r ->
            val on = i == selected
            Surface(
                Modifier.fillMaxWidth().clickable { onSelect(i) },
                shape = RoundedCornerShape(16.dp), color = if (on) KohraColors.CardRaised else KohraColors.Card,
                border = BorderStroke(2.dp, if (on) KohraColors.Route else KohraColors.CardRaised),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(UiRules.durationText(r.durationS), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                        tags[i].forEach { Pill(it, KohraColors.Route.copy(alpha = 0.25f), KohraColors.Text) }
                    }
                    Text(listOfNotNull(UiRules.distanceText(r.distanceM), r.via).joinToString(" · "), color = KohraColors.TextMuted, fontSize = 14.sp)
                    val covered = r.coverage.filter { it.metres >= 100 }.sumOf { it.metres }
                    Text(
                        when {
                            covered > 0 -> "Fog warnings on ${UiRules.distanceText(covered)}"
                            r.near.isNotEmpty() -> "Corridor match uncertain: passes a supported expressway"
                            else -> "Outside monitored coverage"
                        },
                        color = if (covered > 0) KohraColors.Good else KohraColors.TextMuted, fontSize = 13.sp,
                    )
                }
            }
        }
        Muted(
            when {
                routes.size > 1 -> "Times are the router's estimates without live traffic."
                hasStops -> "Times are the router's estimates without live traffic. Alternatives are not offered for trips with stops."
                else -> "Times are the router's estimates without live traffic. The router offered no alternative for this trip."
            },
        )
    }

    SectionTitle("Route options")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val chip = FilterChipDefaults.filterChipColors(selectedContainerColor = KohraColors.Route, selectedLabelColor = Color.White)
        FilterChip(selected = prefsAvoidTolls, onClick = { onAvoidTolls(!prefsAvoidTolls) }, enabled = editable, label = { Text("Avoid tolls") }, colors = chip)
        FilterChip(selected = prefsAvoidHighways, onClick = { onAvoidHighways(!prefsAvoidHighways) }, enabled = editable, label = { Text("Avoid highways") }, colors = chip)
    }
    Muted("Preferences ask the router to avoid these where it can; it may still use them.")

    // before Start: how much of the route has fog warnings, GPS, network and forecast readiness, and what is unknown
    SectionTitle("Before you start")
    ReadinessCard(
        RouteReadiness.build(
            route?.distanceM?.toInt(), route?.coverage ?: emptyList(), route?.near ?: emptySet(),
            running, connected, accuracyM, corridorFog, RouteReadiness.KNOWN, nowMs, zone, replay,
        ),
    )
    if (route != null) {
        (route.coverage.filter { it.metres >= 100 }.map { it.corridorId } + route.near).distinct()
            .forEach { id -> FogWeatherCard(FogWeather.build(id, corridorFog[id], nowMs, zone, replay, FogWeather.reasonNoneCanArrive(running, connected)), animate = false, compact = true) }
    }
}

// ---------------------------------------------------------------- map layers

@Composable
fun LayersSheetContent(
    controller: MapController, hazardLine: String, corridorIds: List<String>,
    corridorFog: Map<String, CorridorFog>, nowMs: Long,
    appearance: Appearance = Appearance.DEFAULT, canChangeAppearance: Boolean = true, onAppearance: (Appearance) -> Unit = {},
    replay: Boolean = false, decorate: Boolean = false, weatherControls: Boolean = true,
    running: Boolean = true, connected: Boolean = true,
    voice: String = "en", onVoice: (String) -> Unit = {},
) = SheetColumn {
    Text("Map and appearance", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    // the choice is kept across restarts; the map style and every screen follow it at once, without touching navigation
    SectionTitle("Appearance")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Appearance.values().forEach { a ->
            Choice(a.label, appearance == a, Modifier.weight(1f), enabled = canChangeAppearance) { onAppearance(a) }
        }
    }
    if (!canChangeAppearance) Muted("Appearance can be changed only while parked.")
    // the language of the spoken warning (English is the default; the Hindi clips have not been checked by a native speaker)
    SectionTitle("Warning voice")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice("English", voice != "hi", Modifier.weight(1f)) { onVoice("en") }
        Choice("हिन्दी", voice == "hi", Modifier.weight(1f)) { onVoice("hi") }
    }
    SectionTitle("Map type")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice("Street map", !controller.satellite, Modifier.weight(1f)) { controller.satellite = false }
        Choice("Satellite", controller.satellite, Modifier.weight(1f)) { controller.satellite = true }
    }
    SectionTitle("Perspective")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice("2D", !controller.threeD, Modifier.weight(1f)) { if (controller.threeD) controller.toggle3d() }
        Choice("3D", controller.threeD, Modifier.weight(1f)) { if (!controller.threeD) controller.toggle3d() }
    }
    SectionTitle("Overlays")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Supported expressways")
            Muted("Where Kohra Alert gives fog warnings")
        }
        Switch(checked = controller.corridors, onCheckedChange = { controller.corridors = it }, colors = SwitchDefaults.colors(checkedTrackColor = KohraColors.Good))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Fog forecast points")
            Muted("Labelled points where a forecast or an airport report applies. Not fog areas")
        }
        Switch(
            checked = controller.fogPoints, onCheckedChange = { controller.fogPoints = it }, enabled = weatherControls,
            colors = SwitchDefaults.colors(checkedTrackColor = KohraColors.Good),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Confirmed hazards")
            Muted(hazardLine)
        }
        Text("Always on", color = KohraColors.TextMuted, fontSize = 13.sp)
    }
    SectionTitle("Fog forecast")
    val zone = ZoneId.systemDefault()
    val lead = FogWeather.primary(corridorIds, corridorFog)
    corridorIds.sortedBy { if (it == lead) 0 else 1 }.forEach {
        FogWeatherCard(FogWeather.build(it, corridorFog[it], nowMs, zone, replay, FogWeather.reasonNoneCanArrive(running, connected)), animate = decorate && it == lead, compact = it != lead)
    }
    Muted(org.kohra.weather.CoverageFog.ELIGIBILITY_NOTE)
    Muted("Fog risk is a forecast or an airport's report for each expressway, not the visibility measured on the road. No fog areas are drawn: the data has no geographic extent beyond these points. The map shows no live traffic.")
    SectionTitle("Legend")
    MapLegend()
    SectionTitle("Boundaries")
    Muted(org.kohra.geo.MapStyle.BOUNDARY_NOTE)
    Muted("Dotted lines are lines of control (the Line of Control and the Line of Actual Control): where each side administers territory, not international boundaries. Zoomed in, boundary lines become a soft band: they are generalised and show nothing about where a border can be crossed.")
}

@Composable
private fun Choice(label: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        modifier.height(48.dp).alpha(if (enabled) 1f else 0.5f).clickable(enabled = enabled, onClick = onClick), shape = RoundedCornerShape(14.dp),
        color = if (on) KohraColors.Route.copy(alpha = 0.22f) else KohraColors.CardRaised,
        border = BorderStroke(2.dp, if (on) KohraColors.Route else KohraColors.CardRaised),
    ) { Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Text(label, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) } }
}
