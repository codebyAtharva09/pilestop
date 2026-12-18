package org.kohra

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
                var setupDone by remember { mutableStateOf(prefs.setupDone) }
                if (!setupDone) {
                    SetupScreen(prefs) { setupDone = true }
                } else {
                    DriveScreen(this, prefs)
                }
            }
        }
    }
}
