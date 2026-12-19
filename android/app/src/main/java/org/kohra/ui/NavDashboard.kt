package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stadiamaps.ferrostar.composeui.views.components.maneuver.ManeuverImage
import com.stadiamaps.ferrostar.core.NavigationUiState
import java.time.ZoneId

/**
 * The pieces of the navigation screen that replace Ferrostar's own turn card, trip bar and road-name label (its
 * view builder allows exactly that, with no change to the library): a compact turn card whose first thing is how far
 * away the turn is, a trip bar that names each of its three numbers, and one dashboard for speed and readiness.
 */

/** "300 m" as ("300", "m") so the number can be large and the unit small. */
private fun split(text: String): Pair<String, String> = text.substringBefore(' ') to text.substringAfter(' ', "")

@Composable
fun TurnCard(modifier: Modifier, ui: NavigationUiState) {
    val content = ui.visualInstruction?.primaryContent ?: return
    val toTurn = ui.progress?.distanceToNextManeuver
    Surface(
        modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp), color = KohraColors.MapChip,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { ManeuverImage(content, KohraColors.Text) }
            Column(Modifier.weight(1f)) {
                toTurn?.let {
                    val (n, unit) = split(UiRules.distanceText(it))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(n, fontSize = 38.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, color = KohraColors.Text)
                        Text(" $unit", Modifier.padding(bottom = 5.dp), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = KohraColors.TextMuted)
                    }
                }
                Text(content.text, fontSize = 18.sp, lineHeight = 22.sp, color = KohraColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun TripBar(modifier: Modifier, ui: NavigationUiState, onEnd: () -> Unit) {
    val progress = ui.progress
    // the bar floats above the map credit and logo along the bottom edge, which must stay visible
    Surface(modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 46.dp), shape = RoundedCornerShape(20.dp), color = KohraColors.MapChip) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat("ARRIVE", progress?.let { UiRules.arrivalText(System.currentTimeMillis(), it.durationRemaining, ZoneId.systemDefault()) } ?: "-")
                Stat("TIME LEFT", progress?.let { UiRules.durationText(it.durationRemaining) } ?: "-")
                Stat("DISTANCE", progress?.let { UiRules.distanceText(it.distanceRemaining) } ?: "-")
            }
            IconButton(onClick = onEnd, modifier = Modifier.size(52.dp).background(KohraColors.CardRaised, CircleShape)) {
                Icon(Icons.Filled.Close, contentDescription = "End navigation", tint = KohraColors.Text)
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = KohraColors.Text, maxLines = 1)
        Text(label, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.2.sp, color = KohraColors.TextMuted)
    }
}

/**
 * Speed and readiness in one card: the speed first and large, then one line each for Fog Drive, GPS, network and the
 * fog forecast. Green is ready, amber is caution (weak GPS, offline, forecast risk high), grey is unknown or off; red is
 * kept for confirmed hazards. The fog line says "forecast": it is a forecast or an airport reading, never the visibility
 * measured on this road.
 */
@Composable
fun NavDashboard(speedKmh: Float, running: Boolean, accuracyM: Float?, connected: Boolean, fog: org.kohra.weather.CoverageFog.Status, modifier: Modifier = Modifier) {
    val gps = UiRules.gpsLevel(if (running) accuracyM else null)
    Surface(modifier.width(212.dp), shape = RoundedCornerShape(20.dp), color = KohraColors.MapChip) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${speedKmh.toInt()}", fontSize = 56.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold, color = KohraColors.Text)
                Text(" km/h", Modifier.padding(bottom = 9.dp), fontSize = 14.sp, color = KohraColors.TextMuted)
            }
            Box(Modifier.fillMaxWidth().size(1.dp).background(KohraColors.CardRaised))
            Line("Fog Drive", if (running) "On" else "Off", if (running) KohraColors.Good else KohraColors.TextMuted)
            Line(
                "GPS",
                when (gps) { UiRules.Level.GOOD -> "Good"; UiRules.Level.CAUTION -> "Fair"; UiRules.Level.BAD -> "Weak"; null -> "-" },
                when (gps) { UiRules.Level.GOOD -> KohraColors.Good; UiRules.Level.CAUTION, UiRules.Level.BAD -> KohraColors.Warn; null -> KohraColors.TextMuted },
            )
            Line("Network", when { !running -> "-"; connected -> "Online"; else -> "Offline" }, when { !running -> KohraColors.TextMuted; connected -> KohraColors.Good; else -> KohraColors.Warn })
            // the forecast of the corridor this vehicle or route is matched to, never the worst of every corridor; the states
            // that need more words (outside coverage, uncertain, stale, not received) wrap under the label instead of squeezing it
            val fogColour = when (fog.tone) { org.kohra.weather.CoverageFog.Tone.GOOD -> KohraColors.Good; org.kohra.weather.CoverageFog.Tone.WARN -> KohraColors.Warn; org.kohra.weather.CoverageFog.Tone.NEUTRAL -> KohraColors.TextMuted }
            val fogShort = fog.kind == org.kohra.weather.CoverageFog.Kind.LOW || fog.kind == org.kohra.weather.CoverageFog.Kind.HIGH
            if (fogShort) Line("Fog forecast", fog.short, fogColour)
            else StackedLine("Fog forecast", fog.text, fogColour)
            fog.detail?.let { Text(it, Modifier.padding(start = 17.dp), fontSize = 11.sp, lineHeight = 14.sp, color = KohraColors.TextMuted, maxLines = 3) }
        }
    }
}

/** A line whose value is too long for the right-hand slot: the value sits on the next line, under the label. */
@Composable
private fun StackedLine(label: String, value: String, colour: Color) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(colour, CircleShape))
            Text(label, Modifier.padding(start = 8.dp), fontSize = 13.sp, color = KohraColors.TextMuted, maxLines = 1)
        }
        Text(value, Modifier.padding(start = 17.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colour)
    }
}

@Composable
private fun Line(label: String, value: String, colour: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(colour, CircleShape))
        Text(label, Modifier.padding(start = 8.dp).weight(1f), fontSize = 13.sp, color = KohraColors.TextMuted, maxLines = 1)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colour)
    }
}

/**
 * Said where the base map has no road drawn under a monitored corridor. It is about the map's data only: the dashed
 * line is an approximation of the corridor, not the road surface, and the gap is not a missing road.
 */
@Composable
fun LimitedDetailNotice(modifier: Modifier = Modifier) {
    Surface(modifier.widthIn(max = 300.dp), shape = RoundedCornerShape(14.dp), color = KohraColors.MapChip) {
        Text(
            org.kohra.geo.LimitedDetail.NOTICE, Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 12.sp, lineHeight = 16.sp, color = KohraColors.TextMuted,
        )
    }
}

/** True in a debug build, which is the only place the replay and clock diagnostics are offered. */
fun isDebuggable(context: android.content.Context): Boolean =
    (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
