package org.kohra.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(primary = Color(0xFF5EC2A0), error = Color(0xFFFF6B5E), background = Color(0xFF0F1B24), surface = Color(0xFF17262F))
private val Light = lightColorScheme(primary = Color(0xFF117A5C), error = Color(0xFFB3261E))

/** High-contrast colours: the phone is mounted on a dashboard in dim light. */
@Composable
fun KohraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
