package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How a status reads at a glance: the colour of its dot. */
enum class Tone {
    Good, Warn, Bad, Neutral;

    val color: Color
        @Composable @ReadOnlyComposable get() = when (this) {
            Good -> KohraColors.Good; Warn -> KohraColors.Warn; Bad -> KohraColors.Bad; Neutral -> KohraColors.TextMuted
        }
}

/** A small card: a coloured dot and a label, then the value. State only, nothing to touch. */
@Composable
fun StatusCard(label: String, value: String, tone: Tone, modifier: Modifier = Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(tone.color, CircleShape))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp)
        }
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** A rounded label such as "FOG DRIVE ON" or "REPLAY". */
@Composable
fun Pill(text: String, background: Color, foreground: Color, modifier: Modifier = Modifier) {
    Text(
        text, modifier.background(background, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
        color = foreground, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp,
        maxLines = 1, softWrap = false,
    )
}

/** A message bar across the screen (offline, errors). */
@Composable
fun Banner(text: String, background: Color, modifier: Modifier = Modifier, textColor: Color = Color.White) {
    // a live region: a screen reader announces the message when it appears or changes (FE-21)
    Text(
        text, modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }.background(background, RoundedCornerShape(14.dp)).padding(14.dp),
        color = textColor, fontWeight = FontWeight.SemiBold,
    )
}
