package org.kohra.ui

/**
 * The driver's appearance choice: Light, Dark or System default. Dark is the default, so the app looks as it always
 * has until the driver picks something else. The choice is stored by its [key].
 */
enum class Appearance(val key: String, val label: String) {
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    SYSTEM("system", "System default");

    /** Whether the app is dark now, given what the phone itself is set to. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        LIGHT -> false
        DARK -> true
        SYSTEM -> systemDark
    }

    companion object {
        val DEFAULT = DARK

        /** Anything unknown or missing is the default, never an error: a stored value from a newer build must not break start-up. */
        fun fromKey(key: String?): Appearance = values().firstOrNull { it.key == key } ?: DEFAULT

        /**
         * Appearance may be changed by hand only when parked: while moving nothing in the settings is offered, so a
         * glance at a menu never costs attention on the road. (A change of the phone's own day/night under System
         * default still applies at once: it is not an interaction.)
         */
        fun canChangeByHand(parked: Boolean, navigating: Boolean): Boolean = parked && !navigating
    }
}
