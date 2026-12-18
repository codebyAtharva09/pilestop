package org.kohra

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.kohra.ui.DriveScreen
import org.kohra.ui.KohraTheme
import org.kohra.ui.SetupScreen

/** One activity, two screens: Setup (once, while parked) and Fog Drive. Declared showWhenLocked/turnScreenOn so an alert wakes it. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        setContent {
            KohraTheme {
                // Surface paints the theme background and sets the matching text colour (without it: black on dark
                // grey); safeDrawingPadding keeps the title clear of the status bar on edge-to-edge Android 15+.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding()) {
                        var setupDone by remember { mutableStateOf(prefs.setupDone) }
                        if (!setupDone) {
                            SetupScreen(prefs) { setupDone = true }
                        } else {
                            DriveScreen(this@MainActivity, prefs)
                        }
                    }
                }
            }
        }
    }
}
