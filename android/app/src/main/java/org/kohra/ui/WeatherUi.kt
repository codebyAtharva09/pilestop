package org.kohra.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.kohra.weather.FogWeather
import org.kohra.weather.Legend
import org.kohra.weather.RouteReadiness

private fun densityOf(m: FogWeather.Model): Float = when {
    m.state == FogWeather.State.UNAVAILABLE -> 0.12f
    m.risk == FogWeather.Risk.HIGH -> 0.95f
    m.risk == FogWeather.Risk.LOW -> 0.7f
    else -> 0.45f
}

@Composable
private fun Small(text: String, color: Color = KohraColors.TextMuted, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun KindPill(m: FogWeather.Model) {
    val (text, bg) = when {
        m.state == FogWeather.State.UNAVAILABLE -> (if (m.unavailableReason != null) "UNAVAILABLE" else "NOT YET RECEIVED") to KohraColors.CardRaised
        m.basis == FogWeather.Basis.AIRPORT_OBSERVATION -> "AIRPORT REPORT" to KohraColors.CardRaised
        else -> "MODEL FORECAST" to KohraColors.CardRaised
    }
    Pill(text, bg, KohraColors.Text)
}

/**
 * The kind pill and the badges (STALE, REPLAY SESSION, SYNTHETIC PREVIEW) in one flowing row: when they do not fit on one line
 * a whole pill moves to the next line, and no pill ever breaks its own words. Caution colours are fixed, readable on both themes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PillRow(m: FogWeather.Model, withKind: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (withKind) KindPill(m)
        m.badges.forEach { Pill(it, AlertColors.Caution, AlertColors.CautionInk) }
    }
}

/**
 * The weather intelligence card for one corridor: an atmospheric picture, the risk, the number and what it is, where
 * it is from, how fresh it is, and what it cannot tell you. [compact] drops the picture and the long notes (route
 * sheet); the full card is for parked and pre-drive screens. [animate] lets the mist drift (parked, no hazard shown).
 */
@Composable
fun FogWeatherCard(m: FogWeather.Model, animate: Boolean, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (compact) {
        Surface(shape = RoundedCornerShape(14.dp), color = KohraColors.CardRaised, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(m.place, fontWeight = FontWeight.SemiBold)
                if (m.badges.isNotEmpty()) PillRow(m, withKind = false)
                Text(
                    m.headline + (m.valueLine?.let { " · $it" } ?: ""),
                    color = if (m.risk == FogWeather.Risk.HIGH) KohraColors.Warn else KohraColors.Text, fontSize = 14.sp,
                )
                Small(m.freshnessText)
            }
        }
        return
    }
    Surface(shape = RoundedCornerShape(22.dp), color = KohraColors.Card, border = BorderStroke(1.dp, KohraColors.CardRaised), modifier = modifier.fillMaxWidth()) {
        Column {
            // the picture is at least 184 dp tall and grows with its text (a long regional-estimate line, pills on two lines, a
            // larger system font), so nothing is ever cut off
            Box(Modifier.fillMaxWidth().heightIn(min = 184.dp).clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))) {
                FogAtmosphere(densityOf(m), animate, Modifier.matchParentSize())
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PillRow(m, withKind = true)
                    Text(m.place, color = KohraColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        m.headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = if (m.risk == FogWeather.Risk.HIGH) KohraColors.Warn else KohraColors.Text,
                    )
                    // the regional estimate (the lowest of the two sources) and which one set it; the two sources are listed apart below
                    m.valueLine?.let { Text(it + (m.estimateBasis?.let { b -> ", $b" } ?: ""), fontSize = 16.sp, color = KohraColors.Text) }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Fact("Source", m.sourceLabel)
                m.forecast?.let { Fact("Model forecast", "${it.metres} m" + (if (it.exact) "" else " or more") + (it.validTime?.let { t -> ", for the hour from $t" } ?: "")) }
                m.observation?.let { o ->
                    Fact("Airport report", "Observed ${o.metres} m at ${o.label}" + (o.observedTime?.let { t -> ", at $t" } ?: ", observation time not given"))
                }
                Fact("Freshness", m.freshnessText)   // one line per source, each judged on its own clock
                m.limitations.forEach { Small("•  $it") }
                Small(m.disclaimer, KohraColors.Text)
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = KohraColors.TextMuted, fontSize = 13.sp, modifier = Modifier.width(104.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

/** What the route sheet and the Fog Drive sheet say before Start: coverage, GPS, network and forecast readiness, and what is unknown. */
@Composable
fun ReadinessCard(m: RouteReadiness.Model, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(18.dp), color = KohraColors.CardRaised, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(m.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            m.rows.forEach { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    // a symbol as well as a colour: ✓ ready, ! needs attention, ? unknown, – nothing to report
                    val (mark, color) = when (r.tone) {
                        RouteReadiness.Tone.OK -> "✓" to KohraColors.Good
                        RouteReadiness.Tone.CAUTION -> "!" to KohraColors.Warn
                        RouteReadiness.Tone.UNKNOWN -> "?" to KohraColors.TextMuted
                        RouteReadiness.Tone.NEUTRAL -> "–" to KohraColors.TextMuted
                    }
                    Text(mark, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.label, color = KohraColors.TextMuted, fontSize = 12.sp)
                        Text(r.value, fontSize = 14.sp)
                    }
                }
            }
            m.limitations.forEach { Small("•  $it") }
        }
    }
}

/** The compact legend: a drawn sample of each symbol (shape and line pattern, not colour alone), its name and what it means. */
@Composable
fun MapLegend(modifier: Modifier = Modifier) {
    val dark = isDarkTheme
    val o = org.kohra.geo.MapStyle.overlay(dark)
    val ring = Color(android.graphics.Color.parseColor(o.wxRing))
    val corridor = Color(android.graphics.Color.parseColor(o.corridor))
    val route = Color(android.graphics.Color.parseColor(o.routeBlue))
    val red = Color(android.graphics.Color.parseColor(org.kohra.geo.MapStyle.HAZARD_RED))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Legend.ENTRIES.forEach { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Canvas(Modifier.size(width = 44.dp, height = 28.dp)) {
                    val mid = size.height / 2
                    when (e.swatch) {
                        Legend.Swatch.RING_POINT -> {
                            drawCircle(ring.copy(alpha = 0.25f), radius = size.height * 0.5f, center = Offset(size.width / 2, mid))
                            drawCircle(ring, radius = size.height * 0.28f, center = Offset(size.width / 2, mid), style = Stroke(width = 4f))
                        }
                        Legend.Swatch.DASHED_LINE -> drawLine(
                            corridor, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 6f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                        )
                        Legend.Swatch.SOLID_THICK_LINE -> drawLine(route, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 11f)
                        Legend.Swatch.ADVISORY_BANNER -> {
                            drawRoundRect(AlertColors.Caution, Offset(2f, mid - 9f), Size(size.width - 4f, 18f), androidx.compose.ui.geometry.CornerRadius(8f, 8f))
                        }
                        Legend.Swatch.RED_LINE_SIGN -> {
                            drawLine(red, Offset(0f, mid + 6f), Offset(size.width, mid + 6f), strokeWidth = 8f)
                            val tri = androidx.compose.ui.graphics.Path().apply {
                                moveTo(size.width / 2, 0f); lineTo(size.width / 2 + 11f, mid + 2f); lineTo(size.width / 2 - 11f, mid + 2f); close()
                            }
                            drawPath(tri, red)
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(e.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Small(e.detail)
                }
            }
        }
    }
}
