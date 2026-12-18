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
    /** Blue is for the vehicle and the route only, so ordinary navigation never looks like a hazard. */
    val Route = Color(0xFF2F80ED)
    val RouteCasing = Color(0xFF0B2A4F)
    /** Map controls float over the map: dark, slightly see-through. */
    val MapChip = Color(0xE60A131A)
}

private val Dark = darkColorScheme(
    primary = KohraColors.Good, onPrimary = Color(0xFF04281B),
    error = KohraColors.Bad, onError = Color(0xFF2B0602),
    background = KohraColors.Background, onBackground = KohraColors.Text,
    surface = KohraColors.Card, onSurface = KohraColors.Text,
    surfaceVariant = KohraColors.CardRaised, onSurfaceVariant = KohraColors.TextMuted,
    // Material's default containers are purple; navigation's buttons and the vehicle chips use them, so keep them ours
    secondary = KohraColors.CardRaised, onSecondary = KohraColors.Text,
    tertiary = KohraColors.CardRaised, onTertiary = KohraColors.Text,
    primaryContainer = KohraColors.CardRaised, onPrimaryContainer = KohraColors.Text,
    secondaryContainer = KohraColors.CardRaised, onSecondaryContainer = KohraColors.Text,
    tertiaryContainer = KohraColors.CardRaised, onTertiaryContainer = KohraColors.Text,
    surfaceContainer = KohraColors.Card, surfaceContainerHigh = KohraColors.CardRaised,
    surfaceContainerHighest = KohraColors.CardRaised, surfaceContainerLow = KohraColors.Card,
)

@Composable
fun KohraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Dark, content = content)
}
