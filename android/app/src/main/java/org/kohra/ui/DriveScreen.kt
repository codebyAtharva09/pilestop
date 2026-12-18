package org.kohra.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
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

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }

    fun send(action: String?, vararg extras: Pair<String, String>) {
        val i = Intent(ctx, FogDriveService::class.java).also { if (action != null) it.action = action; extras.forEach { (k, v) -> it.putExtra(k, v) } }
        ContextCompat.startForegroundService(ctx, i)
    }

    // status and buttons; the map sits beside them on a wide screen and above them on a phone
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (running) "● FOG DRIVE ON" else "Fog Drive off", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                if (replay) Text(" REPLAY ", Modifier.background(Color(0xFFF2B84B), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp), color = Color.Black, fontWeight = FontWeight.Bold)
            }

            // GPS, connection, clock, fog: state only
            val gps = when {
                acc == null -> "GPS: waiting"
                acc!! > 30f -> "GPS weak (${acc!!.toInt()} m): alerts paused"
                else -> "GPS good (${acc!!.toInt()} m)"
            }
            Text(gps, style = MaterialTheme.typography.titleMedium)
            Text(fogRisk ?: "Fog risk: waiting for forecast", style = MaterialTheme.typography.titleMedium)
            Text(if (running && connected) "Connected" else "Not connected", style = MaterialTheme.typography.titleMedium)
            Text(if (offset == null) "Clock: not synced (trials will not be measured)" else "Clock offset ${offset} ms", style = MaterialTheme.typography.bodyMedium)
            Text("Speed ${speed.toInt()} km/h", style = MaterialTheme.typography.bodyMedium)
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (running && UiRules.offlineBanner(connected, lastConnected, now)) {
                Text("Offline: you will not get alerts", Modifier.fillMaxWidth().background(Color(0xFF5C1A1A), RoundedCornerShape(8.dp)).padding(12.dp), color = Color.White, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = { if (running) send(FogDriveService.ACTION_STOP) else send(null) },
                modifier = Modifier.fillMaxWidth().height(72.dp),
            ) { Text(if (running) "STOP" else "START FOG DRIVE", fontSize = 22.sp) }

            Button(
                onClick = { send(FogDriveService.ACTION_SOS) },
                enabled = running && UiRules.sosEnabled(speed),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().height(72.dp),
            ) { Text("SOS (only when stopped)", fontSize = 20.sp) }

            if (running) {
                OutlinedButton(onClick = { send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to "dme-nuh/A_stop") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Replay stop trace (testing)")
                }
                OutlinedButton(onClick = { send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to "dme-nuh/B_approach") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Replay as approaching vehicle (second device)")
                }
            }
            Text("Advisory only. Not a substitute for safe driving.", style = MaterialTheme.typography.bodySmall)
        }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize()) {
                    controls(Modifier.weight(0.42f).fillMaxHeight())
                    MapPane(position, ahead, Modifier.weight(0.58f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    MapPane(position, ahead, Modifier.weight(0.45f).fillMaxWidth())
                    controls(Modifier.weight(0.55f).fillMaxWidth())
                }
            }
        }

        // Full-screen alert, 20 s on screen (the sound has already played)
        shown?.takeIf { now - it.shownAtMs < 20_000 }?.let { s ->
            val confirmed = s.alert.level == "CONFIRMED"
            Column(
                Modifier.fillMaxSize().background(if (confirmed) Color(0xFFB3261E) else Color(0xFF8A6A12)).padding(28.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("⚠ CAREFUL", fontSize = 44.sp, lineHeight = 52.sp, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(
                    if (confirmed) "Vehicles stopped about ${s.alert.distanceBucketM} m ahead" else "Traffic ahead may be slow",
                    fontSize = 34.sp, lineHeight = 44.sp, color = Color.White, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                if (confirmed) Text("Reduce speed", fontSize = 40.sp, lineHeight = 48.sp, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
    }
}
