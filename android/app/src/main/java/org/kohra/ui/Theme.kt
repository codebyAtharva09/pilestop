package org.kohra.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The app's colours for one appearance. Dark is the default and the original look (mounted on a dashboard, often at
 * night or in fog); Light is a warm off-white day theme. Screens read them through [KohraColors], which follows the
 * theme in force, so nothing is hard-coded per screen.
 */
@Immutable
class KohraPalette(
    val dark: Boolean,
    val background: Color,
    val card: Color,
    val cardRaised: Color,
    val text: Color,
    val textMuted: Color,
    val good: Color,
    val onGood: Color,
    val warn: Color,
    val bad: Color,
    val onBad: Color,
    val route: Color,
    val onRoute: Color,
    /** Map controls float over the map: slightly see-through, so the map shows through at the edge. */
    val mapChip: Color,
    /** A thin scrim under the status bar, so the clock and icons read over the far, noisy end of a tilted map. */
    val statusScrim: Color,
    /** The strip with the map credit along the bottom edge. */
    val creditBack: Color,
    val creditText: Color,
)

private val DarkPalette = KohraPalette(
    dark = true,
    background = Color(0xFF111820), card = Color(0xFF202B36), cardRaised = Color(0xFF2A3643),
    text = Color(0xFFF1F5F9), textMuted = Color(0xFFA0ADB9),
    good = Color(0xFF4BE0A5), onGood = Color(0xFF04281B),
    warn = Color(0xFFFFC857), bad = Color(0xFFFF554D), onBad = Color(0xFF2B0602),
    route = Color(0xFF438BFF), onRoute = Color(0xFFF1F5F9),
    mapChip = Color(0xE6202B36), statusScrim = Color(0xB30B111A),
    creditBack = Color(0xAA000000), creditText = Color.White,
)

/**
 * Warm off-white surfaces, slate text. The status colours are deeper than the night ones so that they read as text
 * on white (green 5:1, amber 4.9:1, red 5.6:1 against the card).
 */
private val LightPalette = KohraPalette(
    dark = false,
    background = Color(0xFFF4F2ED), card = Color(0xFFFFFFFF), cardRaised = Color(0xFFECE9E2),
    text = Color(0xFF1E2832), textMuted = Color(0xFF5B6773),
    good = Color(0xFF0B7F58), onGood = Color.White,
    warn = Color(0xFF8F6100), bad = Color(0xFFC62828), onBad = Color.White,
    route = Color(0xFF2B6EF2), onRoute = Color.White,
    mapChip = Color(0xF2FFFFFF), statusScrim = Color(0x99F4F2ED),
    creditBack = Color(0xCCFFFFFF), creditText = Color(0xFF1E2832),
)

val LocalKohraPalette = staticCompositionLocalOf { DarkPalette }

/** The colours of the theme in force; each reads the current palette, so call them from composable code. */
object KohraColors {
    val Background: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.background
    val Card: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.card
    val CardRaised: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.cardRaised
    val Text: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.text
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.textMuted
    val Good: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.good
    val OnGood: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.onGood
    val Warn: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.warn
    val Bad: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.bad
    val OnBad: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.onBad
    /** Blue is for the vehicle and the route only, so ordinary navigation never looks like a hazard. */
    val Route: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.route
    val OnRoute: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.onRoute
    val MapChip: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.mapChip
    val StatusScrim: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.statusScrim
    val CreditBack: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.creditBack
    val CreditText: Color @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.creditText
}

/**
 * The hazard warning screens, the hazard card and the red path are the same in every appearance: a warning must
 * look like a warning whatever the driver picked, so these are fixed values and never read the palette.
 */
object AlertColors {
    val Danger = Color(0xFFB3261E)
    val DangerDeep = Color(0xFF8E1B14)
    val CautionDeep = Color(0xFF7A5A0E)
    val Caution = Color(0xFFFFC857)
    val CautionInk = Color(0xFF1A1300)
}

private fun scheme(p: KohraPalette) = if (p.dark) {
    darkColorScheme(
        primary = p.good, onPrimary = p.onGood,
        error = p.bad, onError = p.onBad,
        background = p.background, onBackground = p.text,
        surface = p.card, onSurface = p.text,
        surfaceVariant = p.cardRaised, onSurfaceVariant = p.textMuted,
        // Material's default containers are purple; navigation's buttons and the vehicle chips use them, so keep them ours
        secondary = p.cardRaised, onSecondary = p.text,
        tertiary = p.cardRaised, onTertiary = p.text,
        primaryContainer = p.cardRaised, onPrimaryContainer = p.text,
        secondaryContainer = p.cardRaised, onSecondaryContainer = p.text,
        tertiaryContainer = p.cardRaised, onTertiaryContainer = p.text,
        surfaceContainer = p.card, surfaceContainerHigh = p.cardRaised,
        surfaceContainerHighest = p.cardRaised, surfaceContainerLow = p.card,
        // no green wash on raised surfaces (the search bar and the round map buttons): Material tints elevation with primary
        surfaceTint = Color.Transparent,
    )
} else {
    lightColorScheme(
        primary = p.good, onPrimary = p.onGood,
        error = p.bad, onError = p.onBad,
        background = p.background, onBackground = p.text,
        surface = p.card, onSurface = p.text,
        surfaceVariant = p.cardRaised, onSurfaceVariant = p.textMuted,
        secondary = p.cardRaised, onSecondary = p.text,
        tertiary = p.cardRaised, onTertiary = p.text,
        primaryContainer = p.cardRaised, onPrimaryContainer = p.text,
        secondaryContainer = p.cardRaised, onSecondaryContainer = p.text,
        tertiaryContainer = p.cardRaised, onTertiaryContainer = p.text,
        surfaceContainer = p.card, surfaceContainerHigh = p.cardRaised,
        surfaceContainerHighest = p.cardRaised, surfaceContainerLow = p.card,
        outline = Color(0xFFB9B3A8), outlineVariant = Color(0xFFD9D4CA),
        // Material blends this tint into raised surfaces; a transparent one is black at partial alpha, which greys a white
        // card. White on white changes nothing, so the search bar and map buttons stay as white as the chips.
        surfaceTint = Color.White,
    )
}

/** Whether the theme in force is dark: for the parts that are not Compose (the map style, the system bars). */
val isDarkTheme: Boolean @Composable @ReadOnlyComposable get() = LocalKohraPalette.current.dark

@Composable
fun KohraTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val palette = if (dark) DarkPalette else LightPalette
    CompositionLocalProvider(LocalKohraPalette provides palette) {
        MaterialTheme(colorScheme = scheme(palette), content = content)
    }
}
