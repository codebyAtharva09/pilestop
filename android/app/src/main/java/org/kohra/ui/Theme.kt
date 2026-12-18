package org.kohra.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The app is used mounted on a dashboard, often at night or in fog, so it is always dark and high contrast. */
object KohraColors {
    val Background = Color(0xFF0A131A)
    val Card = Color(0xFF121F29)
    val CardRaised = Color(0xFF1B2C38)
    val Text = Color(0xFFEAF1F5)
    val TextMuted = Color(0xFF9FB3C0)
    val Good = Color(0xFF4BE0A5)
    val Warn = Color(0xFFFFC857)
    val Bad = Color(0xFFFF5C4D)
    val Danger = Color(0xFFB3261E)
    val DangerDeep = Color(0xFF8E1B14)
    val CautionDeep = Color(0xFF7A5A0E)
}

private val Dark = darkColorScheme(
    primary = KohraColors.Good, onPrimary = Color(0xFF04281B),
    error = KohraColors.Bad, onError = Color(0xFF2B0602),
    background = KohraColors.Background, onBackground = KohraColors.Text,
    surface = KohraColors.Card, onSurface = KohraColors.Text,
    surfaceVariant = KohraColors.CardRaised, onSurfaceVariant = KohraColors.TextMuted,
)

@Composable
fun KohraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Dark, content = content)
}
