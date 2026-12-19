package org.kohra

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.kohra.ui.DriveScreen
import org.kohra.ui.KohraTheme
import org.kohra.ui.SetupScreen

/** One activity, two screens: Setup (once, while parked) and Fog Drive. Declared showWhenLocked/turnScreenOn so an alert wakes it. */
class MainActivity : ComponentActivity() {
    // the time of the last touch or key press, for the voice-mute audit (VoiceAudit)
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        VoiceAudit.lastInputMs = android.os.SystemClock.uptimeMillis()
        return super.dispatchTouchEvent(ev)
    }
    override fun dispatchKeyEvent(ev: android.view.KeyEvent): Boolean {
        VoiceAudit.lastInputMs = android.os.SystemClock.uptimeMillis()
        return super.dispatchKeyEvent(ev)
    }

    // the phone's day/night. uiMode is a handled configuration change (the activity is not recreated, so a navigation
    // in progress survives), which means the new value arrives here; it is kept as state so System default follows it.
    private val systemDark = mutableStateOf(false)
    private fun nightNow(c: android.content.res.Configuration) =
        (c.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        systemDark.value = nightNow(newConfig)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        systemDark.value = nightNow(resources.configuration)
        val prefs = Prefs(this)
        setContent {
            // the driver's choice (Dark until they pick), kept across restarts; System default follows the phone's day/night
            var appearance by remember { mutableStateOf(prefs.appearance) }
            val dark = appearance.isDark(systemDark.value)
            // system bar icons: light on a dark map, dark on a light one
            val view = LocalView.current
            SideEffect {
                val c = WindowCompat.getInsetsController(window, view)
                c.isAppearanceLightStatusBars = !dark
                c.isAppearanceLightNavigationBars = !dark
            }
            KohraTheme(dark) {
                // Surface paints the theme background and sets the matching text colour (without it: black on dark
                // grey); safeDrawingPadding keeps Setup clear of the status bar on edge-to-edge Android 15+.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // Setup keeps clear of the system bars; the Drive screen is edge to edge (the map under the bars,
                    // its floating controls placed inside the safe area by the screen itself)
                    var setupDone by remember { mutableStateOf(prefs.setupDone) }
                    if (!setupDone) {
                        Box(Modifier.safeDrawingPadding()) { SetupScreen(prefs) { setupDone = true } }
                    } else {
                        DriveScreen(this@MainActivity, prefs, appearance) { appearance = it; prefs.appearance = it }
                    }
                }
            }
        }
    }
}
