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
import androidx.compose.ui.text.withStyle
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
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // the figures are large and their units small, so "1 h 27 min" and "13:45 +1" stay on one line each at 360 dp
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 400
            val big = if (narrow) 19.sp else 21.sp
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Stat("ARRIVE", progress?.let { UiRules.arrivalShort(System.currentTimeMillis(), it.durationRemaining, ZoneId.systemDefault()) } ?: "-", big, Modifier.weight(0.9f))
                Stat("TIME LEFT", progress?.let { UiRules.durationText(it.durationRemaining) } ?: "-", big, Modifier.weight(1.3f))
                Stat("DISTANCE", progress?.let { UiRules.distanceText(it.distanceRemaining) } ?: "-", big, Modifier.weight(1f))
            }
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            IconButton(onClick = onEnd, modifier = Modifier.size(48.dp).background(KohraColors.CardRaised, CircleShape)) {
                Icon(Icons.Filled.Close, contentDescription = "End navigation", tint = KohraColors.Text)
            }
        }
    }
}

/** "1 h 27 min" as large "1" "27" with small "h" "min": digits and the clock's colon stay large, the words become small units. */
private fun figure(text: String, unit: Color, unitSize: androidx.compose.ui.unit.TextUnit): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    var last = 0
    Regex("[A-Za-z+]+").findAll(text).forEach { m ->
        append(text.substring(last, m.range.first))
        withStyle(androidx.compose.ui.text.SpanStyle(fontSize = unitSize, color = unit, fontWeight = FontWeight.Medium)) { append(m.value) }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

@Composable
private fun Stat(label: String, value: String, big: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(figure(value, KohraColors.TextMuted, (big.value * 0.62f).sp), fontSize = big, lineHeight = (big.value + 4f).sp, fontWeight = FontWeight.SemiBold, color = KohraColors.Text, maxLines = 1, softWrap = false)
        Text(label, fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 1.sp, color = KohraColors.TextMuted, maxLines = 1, softWrap = false)
    }
}

/**
 * Speed and readiness in one card, left of the route line. While the vehicle moves ([UiRules.navCompact]) it is compact: the
 * speed, the Fog Drive / GPS / network dots, and one fog line that names the corridor it is about as current or upcoming. Parked, it
 * has one labelled line each. Green is ready, amber is caution (weak GPS, offline, forecast risk high), grey is unknown or off;
 * red is kept for confirmed hazards. The fog line says "forecast": it is a forecast or an airport reading, never the visibility
 * measured on this road. A SYNTHETIC preview says so in a pill, in either form.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NavDashboard(
    speedKmh: Float, running: Boolean, accuracyM: Float?, connected: Boolean, fog: org.kohra.weather.CoverageFog.Status,
    widthDp: Int = 176, replay: Boolean = false, modifier: Modifier = Modifier,
    gpsStatus: org.kohra.reliability.GpsHealth.Status? = null, speedKnown: Boolean = true,
) {
    val gps = UiRules.gpsLevel(if (running) accuracyM else null)
    // a speed that is unknown, or from a fix that has gone stale, is shown as a dash, never as 0 or the old figure (FE-06, FE-07)
    val live = gpsStatus == null || org.kohra.reliability.GpsHealth.live(gpsStatus)
    val speedShown = speedKnown && live
    val compact = speedShown && UiRules.navCompact(speedKmh)
    val gpsProblem = gpsStatus != null && running && !live
    val gpsText = when {
        gpsProblem -> when (gpsStatus) {
            org.kohra.reliability.GpsHealth.Status.LOST -> "Lost"
            org.kohra.reliability.GpsHealth.Status.LOCATION_OFF -> "Off"
            org.kohra.reliability.GpsHealth.Status.PERMISSION_REVOKED -> "No permission"
            else -> "Waiting"
        }
        else -> when (gps) { UiRules.Level.GOOD -> "Good"; UiRules.Level.CAUTION -> "Fair"; UiRules.Level.BAD -> "Weak"; null -> "-" }
    }
    val gpsColour = if (gpsProblem) KohraColors.Warn else when (gps) { UiRules.Level.GOOD -> KohraColors.Good; UiRules.Level.CAUTION, UiRules.Level.BAD -> KohraColors.Warn; null -> KohraColors.TextMuted }
    val driveColour = if (running) KohraColors.Good else KohraColors.TextMuted
    val netColour = when { !running -> KohraColors.TextMuted; connected -> KohraColors.Good; else -> KohraColors.Warn }
    Surface(modifier.width(widthDp.dp), shape = RoundedCornerShape(20.dp), color = KohraColors.MapChip) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (speedShown) "${speedKmh.toInt()}" else "—", fontSize = if (compact) 40.sp else 56.sp, lineHeight = if (compact) 42.sp else 56.sp, fontWeight = FontWeight.Bold, color = KohraColors.Text)
                Text(" km/h", Modifier.padding(bottom = if (compact) 6.dp else 9.dp), fontSize = if (compact) 12.sp else 14.sp, color = KohraColors.TextMuted)
            }
            if (compact) {
                // three labelled dots, wrapping only if the width is short; the labels keep it readable without the colour
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // a problem is said in words, not only in colour (FE-21)
                    Dot(if (running) "Fog Drive" else "Fog Drive off", driveColour); Dot(if (gpsProblem) "GPS ${gpsText.lowercase()}" else "GPS", gpsColour)
                    Dot(if (running && !connected) "Net offline" else "Net", netColour)
                }
            } else {
                Box(Modifier.fillMaxWidth().size(1.dp).background(KohraColors.CardRaised))
                Line("Fog Drive", if (running) "On" else "Off", driveColour)
                Line("GPS", gpsText, gpsColour)
                Line("Network", when { !running -> "-"; connected -> "Online"; else -> "Offline" }, netColour)
            }
            FogBlock(fog, compact, replay)
        }
    }
}

@Composable
private fun fogColour(t: org.kohra.weather.CoverageFog.Tone): Color = when (t) {
    org.kohra.weather.CoverageFog.Tone.GOOD -> KohraColors.Good
    org.kohra.weather.CoverageFog.Tone.WARN -> KohraColors.Warn
    org.kohra.weather.CoverageFog.Tone.NEUTRAL -> KohraColors.TextMuted
}

/**
 * The fog statement of the dashboard. Its own corridor is named and called current or upcoming, so the driver can tell the
 * forecast of the road under them from the one for a road still ahead; a later corridor of the same route is a second, smaller
 * line, never mixed into the first.
 */
@Composable
private fun FogBlock(fog: org.kohra.weather.CoverageFog.Status, compact: Boolean, replay: Boolean) {
    val colour = fogColour(fog.tone)
    if (fog.synthetic || replay) {
        // a test is always said to be one: a debug preview of the forecast, a replayed trace for the position
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (fog.synthetic) MiniPill("SYNTHETIC PREVIEW")
            if (replay) MiniPill("REPLAY SESSION")
        }
    }
    if (compact) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 5.dp).size(9.dp).background(colour, CircleShape))
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = KohraColors.TextMuted, fontSize = 12.sp)) { append("Fog forecast  ") }
                    withStyle(androidx.compose.ui.text.SpanStyle(color = colour, fontWeight = FontWeight.SemiBold)) { append(fog.short) }
                },
                Modifier.padding(start = 8.dp), fontSize = 14.sp, lineHeight = 17.sp, maxLines = 2,
            )
        }
        scopeLine(fog, short = true)?.let { Text(it, Modifier.padding(start = 17.dp), fontSize = 11.sp, lineHeight = 14.sp, color = KohraColors.TextMuted, maxLines = 2) }
        fog.upcoming?.let { u ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp).size(8.dp).background(fogColour(u.tone), CircleShape))
                Text(
                    "Upcoming: ${org.kohra.nav.Corridors.shortName(u.corridorId ?: "")} · ${u.short}",
                    Modifier.padding(start = 8.dp), fontSize = 11.sp, lineHeight = 14.sp, color = fogColour(u.tone), maxLines = 2,
                )
            }
        }
        return
    }
    // parked: the forecast of the corridor this vehicle or route is matched to, never the worst of every corridor; the states that
    // need more words (outside coverage, uncertain, stale, not received) wrap under the label instead of squeezing it
    // (the value sits under its label: at this width a long label would be cut beside it). The SYNTHETIC label is the pill above.
    fun note(d: String?) = d?.removePrefix("SYNTHETIC PREVIEW")?.removePrefix(" · ")?.takeIf { it.isNotBlank() }
    StackedLine("Fog forecast", fog.text, colour)
    note(fog.detail)?.let { Text(it, Modifier.padding(start = 17.dp), fontSize = 11.sp, lineHeight = 14.sp, color = KohraColors.TextMuted, maxLines = 4) }
    fog.upcoming?.let { u ->
        val c = fogColour(u.tone)
        StackedLine("Fog forecast ahead", u.text, c)
        note(u.detail)?.let { Text(it, Modifier.padding(start = 17.dp), fontSize = 11.sp, lineHeight = 14.sp, color = KohraColors.TextMuted, maxLines = 4) }
    }
}

/** "Current: Delhi–Mumbai Expy" or "Upcoming: Yamuna Expy"; the reason for the states that name no corridor; null when there is nothing to add. */
private fun scopeLine(fog: org.kohra.weather.CoverageFog.Status, short: Boolean): String? {
    val id = fog.corridorId
    return when {
        id != null && fog.scope == org.kohra.weather.CoverageFog.Scope.CURRENT -> "Current: " + if (short) org.kohra.nav.Corridors.shortName(id) else org.kohra.nav.Corridors.name(id)
        id != null && fog.scope == org.kohra.weather.CoverageFog.Scope.UPCOMING -> "Upcoming: " + if (short) org.kohra.nav.Corridors.shortName(id) else org.kohra.nav.Corridors.name(id)
        else -> null
    }
}

@Composable
private fun Dot(label: String, colour: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(colour, CircleShape))
        Text(label, Modifier.padding(start = 4.dp), fontSize = 11.sp, color = KohraColors.Text, maxLines = 1, softWrap = false)
    }
}

/** A caution-coloured pill small enough for the dashboard, one line, never split. */
@Composable
private fun MiniPill(text: String) {
    Text(
        text, Modifier.background(AlertColors.Caution, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = AlertColors.CautionInk, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.4.sp, maxLines = 1, softWrap = false,
    )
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
 * line is an approximation of the corridor, not the road surface, and the gap is not a missing road. Kept to the
 * dashboard's width, left of the route, and short while the vehicle moves.
 */
@Composable
fun LimitedDetailNotice(modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = KohraColors.MapChip) {
        Text(
            if (compact) org.kohra.geo.LimitedDetail.NOTICE_SHORT else org.kohra.geo.LimitedDetail.NOTICE,
            Modifier.padding(horizontal = 12.dp, vertical = if (compact) 5.dp else 8.dp),
            fontSize = 11.sp, lineHeight = 14.sp, color = KohraColors.TextMuted,
        )
    }
}

/** True in a debug build, which is the only place the replay and clock diagnostics are offered. */
fun isDebuggable(context: android.content.Context): Boolean =
    (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
