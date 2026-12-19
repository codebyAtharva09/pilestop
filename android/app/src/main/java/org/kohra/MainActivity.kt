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
import org.kohra.ui.LaunchSplash
import org.kohra.ui.SetupScreen
import org.kohra.ui.SplashPolicy
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState

/** One activity, two screens: Setup (once, while parked) and Fog Drive. Declared showWhenLocked/turnScreenOn so an alert wakes it. */
class MainActivity : ComponentActivity() {
    // the time of the last touch or key press, for the voice-mute audit (VoiceAudit)
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        VoiceAudit.lastInputMs = android.os.SystemClock.uptimeMillis()
        return super.dispatchTouchEvent(ev)
    }
    // lint's RestrictedApi is a false positive for overriding Activity.dispatchKeyEvent; this is the platform method, used only to timestamp input
    @android.annotation.SuppressLint("RestrictedApi")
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
        // the animated splash plays on a fresh launch only: a rotation, process restore or return from the background has saved state or no new activity
        val playSplash = SplashPolicy.playAtLaunch(freshLaunch = savedInstanceState == null, hazardActive = FogDriveState.alert.value != null)
        // Android 12+: no second icon animation when the system splash ends; the first frame is already the navy splash host, so the video takes over
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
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
            // the animated splash sits over the app; a hazard warning ends it at once
            var splashOn by remember { mutableStateOf(playSplash) }
            // the app (map included) is heavy to compose on the main thread: it starts right after the video's first frame, so
            // the splash itself appears at once; it is also started by the end, failure or bypass of the splash
            var appReady by remember { mutableStateOf(!playSplash) }
            val alert by FogDriveState.alert.collectAsState()
            LaunchedEffect(alert) { if (alert != null) { splashOn = false; appReady = true } }
            KohraTheme(dark) {
                // Surface paints the theme background and sets the matching text colour (without it: black on dark
                // grey); safeDrawingPadding keeps Setup clear of the status bar on edge-to-edge Android 15+.
                Box(Modifier.fillMaxSize()) {
                if (appReady) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // Setup keeps clear of the system bars; the Drive screen is edge to edge (the map under the bars,
                    // its floating controls placed inside the safe area by the screen itself)
                    var setupDone by remember { mutableStateOf(prefs.setupDone) }
                    if (!setupDone) {
                        Box(Modifier.safeDrawingPadding()) { SetupScreen(prefs) { setupDone = true } }
                    } else {
                        DriveScreen(this@MainActivity, prefs, appearance) { appearance = it; prefs.appearance = it }
                    }
                }
                AnimatedVisibility(splashOn, exit = fadeOut(tween(SplashPolicy.FADE_OUT_MS))) {
                    LaunchSplash(
                        onFirstFrame = { appReady = true },
                        onFinished = { splashOn = false; appReady = true },
                    )
                }
                }
            }
        }
    }
}
