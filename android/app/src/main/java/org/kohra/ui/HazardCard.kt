package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The hazard card shown over the map and over navigation, after the full-screen warning has gone.
 * CONFIRMED: red, with the distance RANGE the alert carries (no countdown, no point on the map). POSSIBLE: amber, no distance and no place,
 * because one stop is not confirmed; it may add one line of fog evidence, only when this phone holds a current forecast ([evidence]). Nothing to touch.
 */
@Composable
fun HazardCard(hazard: UiRules.MapHazard, distanceText: String?, modifier: Modifier = Modifier, evidence: String? = null, synthetic: Boolean = false) {
    when (hazard) {
        UiRules.MapHazard.NONE -> Unit
        UiRules.MapHazard.CONFIRMED -> Card(
            modifier, background = STOP_RED, mark = Color.White, markText = STOP_RED,
            title = "STOPPED VEHICLES AHEAD" + if (synthetic) " · SYNTHETIC PREVIEW" else "", main = distanceText, detail = "Reduce speed", text = Color.White,
        )
        UiRules.MapHazard.POSSIBLE -> Card(
            modifier, background = AlertColors.Caution, mark = AlertColors.CautionInk, markText = AlertColors.Caution,
            title = "CAUTION" + if (synthetic) " · SYNTHETIC PREVIEW" else "", main = "Traffic ahead may be slow", detail = evidence, text = AlertColors.CautionInk,
        )
    }
}

/** The red of the stopped-vehicle cards: strong and saturated; white text on it is 4.98:1 (above the 4.5:1 a small text needs). */
val STOP_RED = Color(0xFFD32F2F)

@Composable
private fun Card(
    modifier: Modifier, background: Color, mark: Color, markText: Color,
    title: String, main: String?, detail: String?, text: Color,
) {
    Row(
        modifier.widthIn(max = 420.dp).background(background.copy(alpha = 0.96f), RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).background(mark, CircleShape), contentAlignment = Alignment.Center) {
            Text("!", color = markText, fontSize = 26.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = text.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            if (main != null) Text(main, color = text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            if (detail != null) Text(detail, color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The fog-ahead card: the nearest foggy stretch ahead, its level and how far. Yellow, in the owner's two yellows (light and dark theme). */
@Composable
fun FogAheadCard(level: org.kohra.weather.FogLevel, distanceText: String, visibilityM: Int?, dark: Boolean, modifier: Modifier = Modifier) {
    val bg = if (dark) Color(0xFFFFC857) else Color(0xFFF5B942)
    val ink = Color(0xFF1A1300)
    Row(
        modifier.widthIn(max = 460.dp).background(bg, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).background(ink, CircleShape), contentAlignment = Alignment.Center) { Text("~", color = bg, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        Column {
            Text(if (distanceText == "0 m") "In a foggy stretch" else "Fog detected $distanceText ahead", color = ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
            Text(level.label + (visibilityM?.let { " · forecast about $it m" } ?: "") + " · forecast, not measured on the road", color = ink, fontSize = 13.sp)
        }
    }
}

/**
 * The live guidance card: the distance to the stopped vehicles counting down as the driver approaches, and a road-sign style
 * recommended speed that comes down with it, to STOP (0) near the vehicles. Advice only; it is worked out by [org.kohra.weather.HazardGuidance].
 */
@Composable
fun GuidanceCard(g: org.kohra.weather.HazardGuidance.Guidance, speedKmh: Int?, fogLabel: String?, modifier: Modifier = Modifier, synthetic: Boolean = false) {
    // always the strong red: a stopped vehicle ahead is the most serious warning; a white edge keeps it clear on a dark map and a light one
    Row(
        modifier.widthIn(max = 460.dp).background(STOP_RED, RoundedCornerShape(16.dp))
            .border(2.dp, Color.White, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("STOPPED VEHICLE" + if (synthetic) " · SYNTHETIC PREVIEW" else "", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Text(org.kohra.weather.HazardGuidance.distanceText(g.distanceM), color = Color.White, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
            val line = when {
                g.stop -> "Stop now"
                speedKmh != null && g.tooFast -> "Slow down: you are at $speedKmh km/h"
                else -> "Keep to the recommended speed"
            }
            Text(line, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (fogLabel != null) Text(fogLabel, color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
        }
        // recommended speed, drawn like a speed sign: white disc, red ring; STOP when it reaches zero
        Box(Modifier.size(78.dp).background(Color.Red.copy(alpha = 0.9f), CircleShape).padding(6.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            if (g.stop) Text("STOP", color = AlertColors.Danger, fontSize = 20.sp, fontWeight = FontWeight.Black)
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${g.recommendedKmh}", color = Color.Black, fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.Black)
                Text("km/h", color = Color.Black.copy(alpha = 0.7f), fontSize = 11.sp, lineHeight = 12.sp)
            }
        }
    }
}

/** Once the vehicle has reached the yellow stretch: the distance warning goes, and a short plain message stays while the fog lasts. */
@Composable
fun FogCareCard(dark: Boolean, modifier: Modifier = Modifier) {
    val bg = if (dark) Color(0xFFFFC857) else Color(0xFFF5B942)
    val ink = Color(0xFF1A1300)
    Row(
        modifier.widthIn(max = 460.dp).background(bg, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(30.dp).background(ink, CircleShape), contentAlignment = Alignment.Center) { Text("~", color = bg, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Text("Drive carefully. You are in fog.", color = ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
    }
}
