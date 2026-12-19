package org.kohra.reliability

/**
 * Small, Android-free rules behind the Phase 3C reliability fixes, kept here so each one is unit-tested.
 * Nothing in this file changes what is sent to the backend or when an alert is raised.
 */

/** FE-02: sign-in is retried with a bounded back-off (1, 2, 4, 8, 16, then 30 s) until it works or the drive is stopped. */
object AuthRetry {
    const val MAX_DELAY_MS = 30_000L
    private const val SLICE_MS = 250L

    fun backoffMs(attempt: Int): Long = (1_000L shl attempt.coerceIn(0, 5)).coerceAtMost(MAX_DELAY_MS)

    /**
     * Runs [block] until it returns, waiting [backoffMs] between failures. Returns null the moment [cancelled] turns true
     * (the wait is cut into short slices, so a Stop is honoured at once and nothing is attempted afterwards).
     * [onFailure] gets the failed attempt number, the error and how long the next wait is.
     */
    fun <T> run(
        cancelled: () -> Boolean,
        sleep: (Long) -> Unit,
        onFailure: (attempt: Int, error: Exception, nextDelayMs: Long) -> Unit = { _, _, _ -> },
        block: () -> T,
    ): T? {
        var attempt = 0
        while (!cancelled()) {
            try {
                return block()
            } catch (e: Exception) {
                if (cancelled()) return null
                val wait = backoffMs(attempt)
                attempt++
                onFailure(attempt, e, wait)
                var left = wait
                while (left > 0 && !cancelled()) { val s = minOf(left, SLICE_MS); sleep(s); left -= s }
            }
        }
        return null
    }
}

/** FE-07 and FE-08: what the phone's location is doing, from facts only. */
object GpsHealth {
    const val LOST_AFTER_MS = 5_000L
    const val WEAK_ABOVE_M = 30f

    enum class Status { NOT_RUNNING, PERMISSION_REVOKED, LOCATION_OFF, WAITING, LOST, WEAK, OK }

    /** [lastFixAgeMs] is how long ago the last fix arrived, null when none has arrived since Fog Drive started. */
    fun evaluate(running: Boolean, permissionGranted: Boolean, locationEnabled: Boolean, lastFixAgeMs: Long?, accM: Float?): Status = when {
        !running -> Status.NOT_RUNNING
        !permissionGranted -> Status.PERMISSION_REVOKED
        !locationEnabled -> Status.LOCATION_OFF
        lastFixAgeMs == null -> Status.WAITING
        lastFixAgeMs > LOST_AFTER_MS -> Status.LOST
        accM != null && accM > WEAK_ABOVE_M -> Status.WEAK
        else -> Status.OK
    }

    /** Text only (never colour alone). Speed and accuracy are shown only while the fix is live. */
    fun text(s: Status, accM: Float?): String = when (s) {
        Status.NOT_RUNNING -> "Not checked: Fog Drive is off"
        Status.PERMISSION_REVOKED -> "Location permission is off: alerts paused"
        Status.LOCATION_OFF -> "Location is switched off: alerts paused"
        Status.WAITING -> "Waiting for a GPS fix"
        Status.LOST -> "GPS lost: alerts paused"
        Status.WEAK -> "Weak, ${accM?.toInt() ?: "?"} m: alerts paused"
        Status.OK -> "Good, ${accM?.toInt() ?: "?"} m"
    }

    /** The fix, and so the speed and accuracy shown, can be trusted right now. */
    fun live(s: Status): Boolean = s == Status.OK || s == Status.WEAK

    /** Stationary-only actions (SOS) need a live fix with a KNOWN speed under 5 km/h. */
    fun stationaryActionsAllowed(s: Status, speedKmh: Float?, speedKnown: Boolean): Boolean =
        live(s) && speedKnown && speedKmh != null && speedKmh < 5f
}

/** FE-04: what the SOS button reports. It never says anyone received a warning: only the app can know how far the message got. */
object SosUi {
    enum class Phase { IDLE, SENDING, SENT, NOT_SENT, REFUSED }

    /**
     * How far one SOS got, in order. Only the first two can be known on the phone today.
     * BACKEND_ACCEPTED and DELIVERED have no signal in the MQTT contract (the server sends the phone no SOS acknowledgement and
     * no warned-driver count), so the app never reaches them and never claims them.
     */
    enum class Stage { NONE, ATTEMPTED, TRANSPORT_ACKED, BACKEND_ACCEPTED, DELIVERED }
    data class State(val phase: Phase, val text: String, val stage: Stage = Stage.NONE)

    val IDLE = State(Phase.IDLE, "")
    fun sending(attempt: Int) = State(Phase.SENDING, if (attempt <= 1) "Sending the stop alert…" else "Sending the stop alert… retrying (attempt $attempt)")
    /** [acked]: the cloud broker confirmed it received the message (transport only). Backend acceptance and delivery to drivers are not reported to the phone. */
    fun sent(acked: Boolean) =
        if (acked) State(
            Phase.SENT, "Reached the cloud message broker (transport confirmation only). The Kohra server has not confirmed accepting the stop, and nothing shows that another driver was warned. This does not contact emergency services.",
            Stage.TRANSPORT_ACKED,
        ) else State(
            Phase.SENT, "Attempted: handed to this phone's network. Nothing has confirmed it arrived, so do not rely on it. This does not contact emergency services.",
            Stage.ATTEMPTED,
        )
    fun notSent(reason: String) = State(Phase.NOT_SENT, "NOT SENT: $reason. No warning went to other drivers. Try again, or call for help yourself if you need it.")
    fun refused(reason: Refusal) = State(Phase.REFUSED, reason.text)

    enum class Refusal(val text: String) {
        NO_FIX("SOS needs a GPS fix first."),
        SPEED_UNKNOWN("SOS needs a known speed: waiting for a GPS reading."),
        MOVING("SOS works only when stopped."),
        GPS_STALE("GPS is not live: SOS paused until a fresh fix arrives."),
        TELEMETRY_OFF("This test build is not sending to AWS, so the SOS was not sent."),
    }
}

/** FE-10: the alert carries a distance BUCKET, not a distance. Say the range the backend means, never a point. */
object AlertDistance {
    /** Backend buckets (targeting.ts): 500 = up to 750 m, 1000 = to 1.5 km, 2000 = to 2.5 km, 3000 = beyond (within the 3.2 km candidate range). */
    fun range(bucketM: Int): String = when (bucketM) {
        500 -> "within 750 m"
        1000 -> "between 750 m and 1.5 km"
        2000 -> "between 1.5 and 2.5 km"
        3000 -> "more than 2.5 km"
        else -> "ahead, distance unknown"
    }

    /** The big figure on the warning; a range, never one number. */
    fun big(bucketM: Int): String = when (bucketM) {
        500 -> "< 750 m"
        1000 -> "0.75 – 1.5 km"
        2000 -> "1.5 – 2.5 km"
        3000 -> "> 2.5 km"
        else -> "Ahead"
    }

    fun sentence(bucketM: Int): String = "Vehicles stopped ${range(bucketM)} ahead".replace("ahead, distance unknown ahead", "ahead (distance unknown)")

    /** For the hazard card and the notification. */
    fun card(bucketM: Int): String = "Stopped ${range(bucketM)}"
}

/** FE-09: how far the phone's clock can be trusted. */
object ClockHealth {
    enum class Source { NTP, HTTPS_DATE, NONE }
    data class Status(val source: Source, val offsetMs: Long?) {
        val verified: Boolean get() = source != Source.NONE
    }
    /** A wrong phone clock beyond this drops alerts as expired and makes the server drop positions (30 s alerts, 5 min server). */
    const val SKEW_WARN_MS = 30_000L

    fun status(ntpOffsetMs: Long?, httpsOffsetMs: Long?): Status = when {
        ntpOffsetMs != null -> Status(Source.NTP, ntpOffsetMs)
        httpsOffsetMs != null -> Status(Source.HTTPS_DATE, httpsOffsetMs)
        else -> Status(Source.NONE, null)
    }

    /** Offset from an HTTP Date header and the local time around the request (the midpoint of the round trip), or null if it cannot be read. */
    fun offsetFromHttpDate(dateHeader: String?, sentAtMs: Long, receivedAtMs: Long): Long? {
        val server = runCatching { java.time.ZonedDateTime.parse(dateHeader, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() ?: return null
        if (receivedAtMs < sentAtMs) return null
        return server - (sentAtMs + receivedAtMs) / 2     // the Date header has whole-second resolution: accurate to about a second
    }

    /** The line the screens show; null when everything is verified and fine. */
    fun warning(s: Status): String? = when {
        s.source == Source.NONE -> "Clock not verified: if this phone's time is wrong, alerts can be dropped as expired"
        s.offsetMs != null && kotlin.math.abs(s.offsetMs) > SKEW_WARN_MS -> "This phone's clock is ${kotlin.math.abs(s.offsetMs) / 1000} s ${if (s.offsetMs > 0) "slow" else "fast"}: corrected for alerts"
        else -> null
    }
}

/** FE-20: an alert on a silent alarm stream is not an alert. */
object AudioHealth {
    enum class Status { OK, LOW, MUTED }
    fun status(volume: Int, max: Int): Status = when {
        max <= 0 || volume <= 0 -> Status.MUTED
        volume * 100 / max < 25 -> Status.LOW
        else -> Status.OK
    }
    fun warning(s: Status): String? = when (s) {
        Status.MUTED -> "Alarm volume is off: warnings will be silent. Turn the alarm volume up."
        Status.LOW -> "Alarm volume is low: you may not hear a warning. Turn it up."
        Status.OK -> null
    }
}

/** FE-15: a status message is shown for a limited time unless it is a standing condition. */
object MessageTtl {
    const val DEFAULT_MS = 8_000L
    fun expired(shownAtMs: Long, nowMs: Long, persistent: Boolean, ttlMs: Long = DEFAULT_MS): Boolean = !persistent && nowMs - shownAtMs >= ttlMs
}

/** FE-26 aside: the one place that decides if a possible-warning may carry fog evidence (FE-16). */
object PossibleEvidence {
    /**
     * A POSSIBLE warning may add one line about fog only when this phone holds a CURRENT forecast for the corridor it is on that says
     * visibility is under [org.kohra.weather.FogWeather.DENSE_FOG_M]. It is evidence that fog is forecast, labelled as a forecast; it is never
     * said to be the cause of the stop and says nothing about where the stopped vehicle is.
     */
    fun line(model: org.kohra.weather.FogWeather.Model?, previewAlert: Boolean = false): String? {
        if (model == null) return null
        // a synthetic forecast is never evidence for a real warning. Only the debug sheet's own labelled SYNTHETIC warning preview may show one,
        // and then the line says so
        if (model.synthetic && !previewAlert) return null
        if (model.state != org.kohra.weather.FogWeather.State.LIVE) return null
        if (model.risk != org.kohra.weather.FogWeather.Risk.HIGH) return null
        val text = "Fog is forecast in this area (${model.valueLine?.removePrefix("Regional estimate ") ?: "low visibility"}). Not measured on the road."
        return if (model.synthetic) "SYNTHETIC PREVIEW · $text" else text
    }
}

/** FE-03: what the consent screen says. Every claim here is checked against the source by a test. */
object Disclosure {
    const val COLLECT =
        "While Fog Drive is on, this phone sends its location, speed, heading and a random device ID to AWS about once a second, " +
            "wherever you are, including off the two supported expressways. " +
            "It is used to warn drivers behind a stopped vehicle and to find nearby phones to warn. " +
            "Nothing is sent when Fog Drive is off. " +
            "Positions expire after 5 minutes, incident and decision logs after 7 days. " +
            "AWS then erases them automatically, which can take a few days. " +
            "We store no names or phone numbers. Use the app only if you are 18 or over."

    const val THIRD_PARTIES =
        "Other services see some of your data, whether or not Fog Drive is on: " +
            "place search (Photon, photon.komoot.io) receives what you type and the map's centre; " +
            "route planning (a public Valhalla server, valhalla1.openstreetmap.de) receives the start, stops and destination of a route, " +
            "which can be your current position; " +
            "map tiles (OpenFreeMap, and Esri for the satellite imagery) receive the map areas you view. " +
            "These services have their own privacy terms; we do not control them."

    const val ADVISORY =
        "Advisory only. Kohra Alert does not replace safe driving and can miss stops. " +
            "Mount the phone; nothing needs a touch while you drive."

    /** Words that must not appear: they would claim something the app does not do. */
    val FORBIDDEN = listOf("sends nothing", "only to warn", "nothing leaves", "no third part")
}
