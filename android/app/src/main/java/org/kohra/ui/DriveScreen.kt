package org.kohra.ui

import android.content.Context
import android.content.Intent
import org.kohra.geo.Coverage
import org.kohra.geo.SupportedRoads
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import org.kohra.FogDriveService
import org.kohra.FogDriveState
import org.kohra.Prefs

/**
 * The status screen. It shows state only: nothing here needs a touch while driving. The alert view is
 * full screen and large; the only controls are Start/Stop (while parked) and SOS (enabled only when stopped).
 */
@Composable
fun DriveScreen(ctx: Context, prefs: Prefs) {
    val running by FogDriveState.running.collectAsState()
    val connected by FogDriveState.connected.collectAsState()
    val replay by FogDriveState.replay.collectAsState()
    val speed by FogDriveState.speedKmh.collectAsState()
    val acc by FogDriveState.accM.collectAsState()
    val lastConnected by FogDriveState.lastConnectedMs.collectAsState()
    val offset by FogDriveState.clockOffsetMs.collectAsState()
    val fogRisk by FogDriveState.fogRisk.collectAsState()
    val shown by FogDriveState.alert.collectAsState()
    val message by FogDriveState.message.collectAsState()
    val position by FogDriveState.position.collectAsState()
    val ahead by FogDriveState.ahead.collectAsState()
    val coverage by FogDriveState.coverage.collectAsState()

    var voice by remember { mutableStateOf(prefs.voice) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var navigating by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }          // replay and clock details: for demos and testing, collapsed by default
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }

    fun send(action: String?, vararg extras: Pair<String, String>) {
        val i = Intent(ctx, FogDriveService::class.java).also { if (action != null) it.action = action; extras.forEach { (k, v) -> it.putExtra(k, v) } }
        ContextCompat.startForegroundService(ctx, i)
    }

    // the map, or turn-by-turn navigation in its place
    val mapArea: @Composable (Modifier) -> Unit = { modifier ->
        if (navigating) {
            val alertOnScreen = shown?.let { now - it.shownAtMs < 20_000 } == true
            NavPane(running, alertOnScreen, onClose = { navigating = false }, modifier = modifier)
        } else {
            MapPane(position, ahead, modifier)
        }
    }

    // status and buttons; the map sits beside them on a wide screen and above them on a phone
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        val gpsTone = when { acc == null -> Tone.Neutral; acc!! > 30f -> Tone.Warn; else -> Tone.Good }
        val gps = when { acc == null -> "Waiting"; acc!! > 30f -> "Weak, ${acc!!.toInt()} m: alerts paused"; else -> "Good, ${acc!!.toInt()} m" }
        val online = running && connected
        // only a current "low" reading is green: unknown, unavailable and out-of-date fog data stay neutral
        val fogTone = when { fogRisk == null -> Tone.Neutral; fogRisk!!.startsWith("Fog risk HIGH") -> Tone.Bad; fogRisk!!.startsWith("Fog risk low") -> Tone.Good; else -> Tone.Neutral }
        val fogText = fogRisk?.removePrefix("Fog risk")?.trim()?.trimStart(':')?.trim()?.replaceFirstChar { it.uppercase() } ?: "Waiting for forecast"

        Column(modifier.padding(horizontal = 20.dp, vertical = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("KOHRA ALERT", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 2.sp)
                if (replay) Pill("REPLAY", KohraColors.Warn, Color.Black)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // the language of the spoken warning; English is the default
                Pill(if (voice == "hi") "VOICE: हिन्दी" else "VOICE: ENGLISH", KohraColors.CardRaised, KohraColors.Text,
                    Modifier.clickable { voice = if (voice == "hi") "en" else "hi"; prefs.voice = voice })
                if (running) Pill("FOG DRIVE ON", KohraColors.Good, Color(0xFF04281B)) else Pill("FOG DRIVE OFF", KohraColors.CardRaised, KohraColors.TextMuted)
            }

            Row(verticalAlignment = Alignment.Bottom) {
                Text("${speed.toInt()}", fontSize = 76.sp, lineHeight = 80.sp, fontWeight = FontWeight.Bold)
                Text(" km/h", Modifier.padding(bottom = 14.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusCard("GPS", gps, gpsTone, Modifier.weight(1f))
                StatusCard("NETWORK", if (online) "Connected" else "Not connected", if (online) Tone.Good else if (running) Tone.Bad else Tone.Neutral, Modifier.weight(1f))
            }
            // coverage: three different reasons for "no alerts" are kept apart: no usable GPS, no network, and outside the supported roads
            val gpsBad = acc == null || acc!! > 30f
            val cov = coverage
            val (covText, covTone) = when {
                !running -> "Pilot: works only on two expressway stretches (Nuh and Mathura)" to Tone.Neutral
                gpsBad -> "Unknown: GPS is unavailable or weak" to Tone.Warn
                cov == null -> "Checking your location..." to Tone.Neutral
                cov is Coverage.Outside -> "Outside the supported roads (nearest ${SupportedRoads.distanceText(cov.nearestM)} away): no alerts here" to Tone.Warn
                cov is Coverage.On && !online -> "On ${SupportedRoads.displayName(cov.corridorId)}, but offline: alerts cannot reach this phone" to Tone.Bad
                cov is Coverage.On -> "On ${SupportedRoads.displayName(cov.corridorId)}: alerts active" to Tone.Good
                else -> "Checking your location..." to Tone.Neutral
            }
            StatusCard("COVERAGE", covText, covTone, Modifier.fillMaxWidth())
            StatusCard("FOG RISK", fogText, fogTone, Modifier.fillMaxWidth())

            message?.let { Banner(it, KohraColors.DangerDeep) }
            if (running && UiRules.offlineBanner(connected, lastConnected, now)) Banner("Offline: you will not get alerts", KohraColors.DangerDeep)

            Button(
                onClick = { if (running) send(FogDriveService.ACTION_STOP) else send(null) },
                colors = if (running) ButtonDefaults.buttonColors(containerColor = KohraColors.CardRaised, contentColor = KohraColors.Text) else ButtonDefaults.buttonColors(),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().height(68.dp),
            ) { Text(if (running) "STOP" else "START FOG DRIVE", fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp) }

            if (running) {
                OutlinedButton(onClick = { navigating = !navigating }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(if (navigating) "Close navigation" else "Navigate", fontSize = 18.sp)
                }
            }

            Button(
                onClick = { send(FogDriveService.ACTION_SOS) },
                enabled = running && UiRules.sosEnabled(speed),
                colors = ButtonDefaults.buttonColors(
                    containerColor = KohraColors.Bad, contentColor = Color(0xFF2B0602),
                    disabledContainerColor = KohraColors.Card, disabledContentColor = Color(0xFF5E7080),
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) { Text("SOS (only when stopped)", fontSize = 18.sp, fontWeight = FontWeight.Bold) }

            // developer and demo tools: not part of the driving screen, so they sit behind one small switch
            OutlinedButton(onClick = { showTools = !showTools }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text(if (showTools) "Hide test tools" else "Test tools (demo and QA)", style = MaterialTheme.typography.bodySmall)
            }
            if (showTools) {
                Text("TEST TOOLS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 2.sp)
                if (running) {
                    OutlinedButton(onClick = { send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to "dme-nuh/A_stop") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Replay stop trace (testing)")
                    }
                    OutlinedButton(onClick = { send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to "dme-nuh/B_approach") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Replay as approaching vehicle (second device)")
                    }
                } else {
                    Text("Start Fog Drive first: the replay buttons appear here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (offset == null) "Clock not synced: trials will not be measured" else "Clock offset $offset ms",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("Advisory only. It cannot replace safe driving and can miss stops.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize()) {
                    controls(Modifier.weight(0.42f).fillMaxHeight())
                    mapArea(Modifier.weight(0.58f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    mapArea(Modifier.weight(0.45f).fillMaxWidth())
                    controls(Modifier.weight(0.55f).fillMaxWidth())
                }
            }
        }

        // Full-screen alert, 20 s on screen (the sound has already played)
        shown?.takeIf { now - it.shownAtMs < 20_000 }?.let { s ->
            val confirmed = s.alert.level == "CONFIRMED"
            Column(
                Modifier.fillMaxSize().background(if (confirmed) KohraColors.Danger else KohraColors.CautionDeep).padding(28.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(112.dp).background(Color.White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    Text("!", fontSize = 72.sp, lineHeight = 76.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text("CAREFUL", Modifier.padding(top = 20.dp), fontSize = 30.sp, lineHeight = 36.sp, color = Color.White, fontWeight = FontWeight.Bold, letterSpacing = 8.sp, textAlign = TextAlign.Center)
                if (confirmed) {
                    Text("${s.alert.distanceBucketM} m", Modifier.padding(top = 8.dp), fontSize = 96.sp, lineHeight = 104.sp, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text("Vehicles stopped about ${s.alert.distanceBucketM} m ahead", fontSize = 24.sp, lineHeight = 32.sp, color = Color.White.copy(alpha = 0.92f), textAlign = TextAlign.Center)
                    Text(
                        "Reduce speed", Modifier.padding(top = 28.dp).background(Color.White, RoundedCornerShape(50)).padding(horizontal = 32.dp, vertical = 14.dp),
                        fontSize = 28.sp, lineHeight = 34.sp, color = KohraColors.Danger, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                } else {
                    Text("Traffic ahead may be slow", Modifier.padding(top = 16.dp), fontSize = 32.sp, lineHeight = 40.sp, color = Color.White, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
