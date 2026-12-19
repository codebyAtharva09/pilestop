package org.kohra

import org.kohra.nav.MuteAudit

/**
 * Debug evidence for the navigation voice's mute state: when each change happened and whether a touch or key press
 * came just before it. [lastInputMs] is stamped by MainActivity on every touch and key event (uptime clock).
 */
object VoiceAudit {
    val audit = MuteAudit()
    @Volatile var lastInputMs: Long = 0L
    /** True while the app itself is putting the driver's earlier choice back after an alert. */
    @Volatile var restoring: Boolean = false
}

/** Debug evidence for the location source: fixes the guard let through, and real ones it dropped (see LocationGuard). */
object LocationAudit {
    @Volatile var used = 0
    @Volatile var dropped = 0
}

/** Debug tooling: how many messages about this device were sent to AWS or held back (Prefs.telemetryOff). */
object TelemetryAudit {
    @Volatile var gate: org.kohra.net.TelemetryGate? = null
}
