package org.kohra.ui

import androidx.compose.foundation.background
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
fun HazardCard(hazard: UiRules.MapHazard, distanceText: String?, modifier: Modifier = Modifier, cause: String? = null, evidence: String? = null, synthetic: Boolean = false) {
    when (hazard) {
        UiRules.MapHazard.NONE -> Unit
        UiRules.MapHazard.CONFIRMED -> Card(
            modifier, background = AlertColors.Danger, mark = Color.White, markText = AlertColors.Danger,
            title = "STOPPED VEHICLES AHEAD" + if (synthetic) " · SYNTHETIC PREVIEW" else "", main = distanceText, detail = "Reduce speed", text = Color.White, cause = cause,
        )
        UiRules.MapHazard.POSSIBLE -> Card(
            modifier, background = AlertColors.Caution, mark = AlertColors.CautionInk, markText = AlertColors.Caution,
            title = "CAUTION" + if (synthetic) " · SYNTHETIC PREVIEW" else "", main = "Traffic ahead may be slow", detail = evidence, text = AlertColors.CautionInk, cause = cause,
        )
    }
}

@Composable
private fun Card(
    modifier: Modifier, background: Color, mark: Color, markText: Color,
    title: String, main: String?, detail: String?, text: Color, cause: String? = null,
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
            if (cause != null) Text(cause, color = text.copy(alpha = 0.92f), fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}
