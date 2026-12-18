package org.kohra.ui

/** Small rules behind the screens, kept free of Android so they are unit-tested. */
object UiRules {
    /** SOS is only enabled when the vehicle has stopped (under 5 km/h), so nobody presses it while driving. */
    fun sosEnabled(speedKmh: Float): Boolean = speedKmh < 5.0f

    /** The map's banner while a warning is shown. Rounded and worded "about": the alert carries a distance bucket. */
    fun aheadLabel(remainingM: Int?): String = when {
        remainingM == null -> "Stopped vehicles about here"
        remainingM < 100 -> "Stopped vehicles very close"
        remainingM < 950 -> "Stopped vehicles about ${(remainingM + 50) / 100 * 100} m ahead"
        else -> "Stopped vehicles about ${String.format(java.util.Locale.US, "%.1f", remainingM / 1000.0)} km ahead"
    }

    /**
     * Show "Offline: you will not get alerts" when MQTT has been down for more than 5 s (or never connected).
     * Never while connected: the connection time alone says nothing about how long ago it was last up.
     */
    fun offlineBanner(connected: Boolean, lastConnectedMs: Long?, nowMs: Long): Boolean =
        !connected && (lastConnectedMs == null || nowMs - lastConnectedMs > 5_000)

    /**
     * Brand-specific battery steps. Indian OEM battery managers (Xiaomi, Vivo, Oppo, Realme, Samsung)
     * kill foreground services unless the user whitelists the app by hand.
     */
    fun batteryStepsFor(manufacturer: String): List<String> = when (manufacturer.trim().lowercase()) {
        "xiaomi", "redmi", "poco" -> listOf(
            "Security > Manage apps > Kohra Alert > Autostart: ON",
            "App info > Battery saver > No restrictions",
            "Open recent apps and lock Kohra Alert (pull down on its card)",
        )
        "samsung" -> listOf(
            "Settings > Battery > Background usage limits: remove Kohra Alert from Sleeping apps",
            "App info > Battery > Unrestricted (not just 'Not optimized')",
            "Open recent apps and lock Kohra Alert",
        )
        "vivo", "iqoo" -> listOf(
            "Settings > Battery > Background power consumption: allow Kohra Alert",
            "iManager > App manager > Autostart: ON",
            "Open recent apps and lock Kohra Alert",
        )
        "oppo", "realme", "oneplus" -> listOf(
            "App info > Battery usage > Allow background activity",
            "Settings > Battery > App battery management: Don't optimise",
            "Auto-launch: ON, then lock Kohra Alert in recent apps",
        )
        else -> listOf(
            "Allow auto-start for Kohra Alert if your phone has that setting",
            "Set battery use for Kohra Alert to Unrestricted / No restrictions",
            "Lock the app in recent apps and turn off power-saving modes while driving",
        )
    }
}
