package org.kohra.weather

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.kohra.net.CorridorFog
import org.kohra.nav.Corridors

/** The airports whose reports the fog gate reads (one per corridor), with readable names. The code stays as secondary text. */
object Airports {
    data class Airport(val icao: String, val name: String, val place: String, val lat: Double, val lon: Double)

    // aerodrome reference points (public, approximate), only to place the report's label on the map
    private val ALL = listOf(
        Airport("VIDP", "Indira Gandhi International Airport", "Delhi", 28.5562, 77.1000),
        Airport("VIAG", "Agra Airport", "Agra", 27.1558, 77.9609),
    ).associateBy { it.icao }

    fun of(icao: String): Airport? = ALL[icao]
    fun all(): Collection<Airport> = ALL.values

    /** "Indira Gandhi International Airport, Delhi (VIDP)"; the bare code when the airport is not known here. */
    fun label(icao: String): String = ALL[icao]?.let { "${it.name}, ${it.place} ($icao)" } ?: icao
    fun shortName(icao: String): String = ALL[icao]?.let { "${it.place} airport" } ?: icao
}

/**
 * What the weather card says about one corridor, worked out from its latest fog message and nothing else: the risk, what
 * the number is (a model forecast, an airport report, or both), how old it is, and what it cannot tell the driver.
 * Missing information is "unavailable", never "low"; an old forecast is "stale", never reassurance.
 */
object FogWeather {
    /** How long a forecast stays current after the hour it is valid for: the gate runs every 15 minutes, so two hours is eight missed runs. */
    const val FORECAST_MAX_AGE_MS = 2 * 3_600_000L
    /** The same limit the backend puts on an airport report before it will use it. */
    const val OBSERVATION_MAX_AGE_MS = 2 * 3_600_000L
    /**
     * Below this visibility the risk is HIGH, at any hour. The backend's "armed" flag is only its own schedule for when to run
     * (04:00-09:00, November to February, or an airport under 1,000 m); it is NOT a measure of fog, so it never decides the risk.
     */
    const val DENSE_FOG_M = 1_000

    /** The one freshness test for a forecast that was received at [receivedAtMs]: older than the rule above is stale. */
    fun isForecastStale(receivedAtMs: Long, nowMs: Long): Boolean = nowMs - receivedAtMs > FORECAST_MAX_AGE_MS

    enum class State { LIVE, STALE, UNAVAILABLE }
    enum class Risk { HIGH, LOW, UNKNOWN }
    /** What drives the headline: the airport's report, the model forecast, or nothing. */
    enum class Basis { AIRPORT_OBSERVATION, MODEL_FORECAST, NONE }

    /** A forecast visibility: [exact] is false when it is only known not to be below [metres] (the airport reported the same or less). */
    data class Forecast(val metres: Int, val exact: Boolean, val validTime: String?)
    /** [ageKnown] is false when the report carries no readable observation time: its age is then UNKNOWN, neither fresh nor stale. */
    data class Observation(val icao: String, val label: String, val metres: Int, val observedTime: String?, val stale: Boolean, val ageKnown: Boolean = true)

    data class Model(
        val corridorId: String,
        val place: String,
        val state: State,
        val risk: Risk,
        val basis: Basis,
        val headline: String,
        /**
         * The one-line value under the headline: the REGIONAL ESTIMATE, i.e. the one number the message carries, the lowest of the
         * model forecast and the airport report. Null when unavailable. The two sources it combines are shown apart below it.
         */
        val valueLine: String?,
        /** Which source set the regional estimate, in words, e.g. "set by the airport report". Null when unavailable. */
        val estimateBasis: String?,
        val forecast: Forecast?,
        val observation: Observation?,
        val sourceLabel: String,
        /** Both sources' freshness, one line each; each is judged on its own (see [forecastStale] and [Observation.stale]). */
        val freshnessText: String,
        /** The model forecast on its own: its valid hour and when it arrived. Null when nothing was received. */
        val forecastFreshness: String?,
        /** The airport report on its own: when it was observed and how old that is. Null when there is no airport report. */
        val observationFreshness: String?,
        /** The model forecast is past its valid hour or was received too long ago. Independent of the airport report. */
        val forecastStale: Boolean,
        val limitations: List<String>,
        val disclaimer: String,
        /** "STALE", "REPLAY SESSION", "SYNTHETIC PREVIEW": labels the card must show. */
        val badges: List<String>,
        val synthetic: Boolean,
        /**
         * Why nothing can be received now ("Fog Drive is off", "Not connected"), or null. Set only when there is no message AND none
         * can arrive: that is "unavailable". Null with no message is "not yet received": Fog Drive is on and connected, so one is expected.
         */
        val unavailableReason: String? = null,
    )

    /** The reason no forecast can arrive now, or null when one can (Fog Drive on and connected). */
    fun reasonNoneCanArrive(running: Boolean, connected: Boolean): String? = when { !running -> "Fog Drive is off"; !connected -> "Not connected"; else -> null }

    const val DISCLAIMER = "Advisory only. A forecast or an airport's report is not the visibility on your road."

    fun build(corridorId: String, fog: CorridorFog?, nowMs: Long, zone: ZoneId, replay: Boolean = false, unavailableReason: String? = null): Model {
        val place = Corridors.name(corridorId)
        val replayBadge = if (replay) listOf("REPLAY SESSION") else emptyList()
        if (fog == null && unavailableReason != null) {
            // none can arrive (Fog Drive off, or not connected): said as unavailable, with the reason, never as "not yet received"
            return Model(
                corridorId, place, State.UNAVAILABLE, Risk.UNKNOWN, Basis.NONE, CoverageFog.UNAVAILABLE_TEXT, null, null, null, null,
                CoverageFog.UNAVAILABLE_TEXT, unavailableReason, null, null, false,
                listOf("This is not a low-risk reading: there is no information."), DISCLAIMER, replayBadge, false, unavailableReason,
            )
        }
        if (fog == null) {
            return Model(
                corridorId, place, State.UNAVAILABLE, Risk.UNKNOWN, Basis.NONE, "Forecast not yet received", null, null, null, null,
                "Forecast not yet received", "Nothing received yet: forecasts arrive once Fog Drive is on and connected",
                null, null, false,
                listOf("This is not a low-risk reading: there is no information."), DISCLAIMER, replayBadge, false,
            )
        }
        val time = DateTimeFormatter.ofPattern("HH:mm")
        fun hhmm(iso: String?): String? = iso?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).format(time) }.getOrNull() }
        fun ms(iso: String?): Long? = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

        // each source is judged on its own clock. The model forecast: the hour it is valid for, and when the message arrived.
        // The airport report: when it was observed. One being old never makes the other look old, or fresh.
        val validMs = ms(fog.validAt)
        val receivedAgo = (nowMs - fog.receivedAtMs).coerceAtLeast(0)
        val validityExpired = validMs != null && nowMs - validMs > FORECAST_MAX_AGE_MS
        val receivedStale = receivedAgo > FORECAST_MAX_AGE_MS
        val forecastOld = validityExpired || receivedStale
        val a = fog.airport
        val obsMs = ms(a?.observedAt)
        val obsAgo = obsMs?.let { (nowMs - it).coerceAtLeast(0) }
        // a report with no readable time has an UNKNOWN age. It is not shown as fresh, and it is not aged from when the message arrived:
        // the message's arrival says nothing about when the airport observed. It never drives the headline.
        val obsStale = a != null && obsAgo != null && obsAgo > OBSERVATION_MAX_AGE_MS
        val obsUsable = a != null && obsAgo != null && !obsStale
        // the message carries one number: the lowest of the model's three points and the airport's report. If the airport's
        // report is that number, the model's own lowest point is only known to be at least as high.
        val forecast: Forecast? = when {
            a == null -> Forecast(fog.visibilityM, true, hhmm(fog.validAt))
            a.visibilityM > fog.visibilityM -> Forecast(fog.visibilityM, true, hhmm(fog.validAt))
            a.visibilityM == fog.visibilityM -> Forecast(fog.visibilityM, false, hhmm(fog.validAt))
            else -> null     // inconsistent message: nothing is claimed about the forecast
        }
        val observation = a?.let {
            Observation(it.station, Airports.label(it.station), it.visibilityM, hhmm(it.observedAt), obsStale, obsAgo != null)
        }

        val airportDrives = obsUsable && a!!.visibilityM < DENSE_FOG_M
        // an old model forecast is stale whatever the airport says; only a current airport report below the gate keeps it live
        val state = if (forecastOld && !airportDrives) State.STALE else State.LIVE
        val basis = if (airportDrives) Basis.AIRPORT_OBSERVATION else if (!forecastOld) Basis.MODEL_FORECAST else Basis.NONE
        // risk comes from the visibility the message carries, never from the backend's armed flag (FE-01): a forecast of 50 m is HIGH at 02:00
        // and at 09:30 alike. LOW needs a CURRENT value at or above 1,000 m; an old dense forecast stays "was HIGH", never softened.
        val dense = fog.visibilityM < DENSE_FOG_M
        val risk = when {
            dense -> Risk.HIGH
            state == State.STALE -> Risk.UNKNOWN         // old and not dense: not reassurance
            else -> Risk.LOW
        }
        val headline = when (risk) {
            Risk.HIGH -> if (state == State.STALE) "Fog risk was HIGH (stale)" else "Fog risk HIGH"
            Risk.LOW -> "Fog risk low"
            Risk.UNKNOWN -> if (obsUsable) "Fog risk unknown: the model forecast is stale" else "Fog risk unknown: information is stale"
        }
        // the regional estimate is the message's one number; it is named, and which source set it is said beside it
        val valueLine = "Regional estimate ${fog.visibilityM} m"
        val estimateBasis = when {
            a == null -> "set by the model forecast"
            a.visibilityM < fog.visibilityM -> null      // inconsistent message: no source is named
            a.visibilityM == fog.visibilityM -> if (obsAgo == null) "set by the airport report (observation age unknown)" else "set by the airport report"
            else -> "set by the model forecast"
        }
        val source = when {
            a != null && !forecastOld -> "Model forecast (Open-Meteo) and airport report (METAR)"
            a != null -> "Airport report (METAR); the model forecast is old"
            else -> "Model forecast (Open-Meteo)"
        }
        fun ago(ms: Long) = when {
            ms < 60_000 -> "just now"
            ms < 3_600_000 -> "${ms / 60_000} min ago"
            else -> "${ms / 3_600_000} h ago"
        }
        val forecastFreshness = buildString {
            append("Forecast for ${forecast?.validTime ?: hhmm(fog.validAt) ?: fog.validAt} · received ${ago(receivedAgo)}")
            if (forecastOld) {
                append(" · STALE (")
                append(listOfNotNull("valid hour passed over 2 h ago".takeIf { validityExpired }, "received over 2 h ago".takeIf { receivedStale }).joinToString("; "))
                append(")")
            }
        }
        val observationFreshness = observation?.let { o ->
            buildString {
                append("Airport report ")
                append(if (o.observedTime != null) "from ${o.observedTime}" else "(observation time not given)")
                if (obsAgo != null) append(" · ${if (obsAgo < 60_000) "just now" else ago(obsAgo).replace(" ago", " old")}")
                else append(" · age unknown")
                if (o.stale) append(" · STALE (over 2 h old)")
            }
        }
        val freshness = listOfNotNull(forecastFreshness, observationFreshness).joinToString("\n")
        val limits = buildList {
            add("The forecast is the lowest of three model points along this corridor, for the hour shown; it is not measured on the road.")
            if (a != null) add("The airport report is measured at ${Airports.shortName(a.station)}, not on the corridor.")
            if (a != null && obsAgo == null) add("The airport report has no observation time, so its age is unknown. When the message arrived is not when the airport observed.")
            add("No fog boundaries are drawn: this data has no geographic extent. The corridor shape is approximate in this prototype.")
            if (state == State.STALE) add("Treat this as unknown: it has not been refreshed.")
            if (fog.synthetic) add("This is a preview made inside the app for testing, not a message from AWS.")
        }
        val badges = buildList {
            if (state == State.STALE) add("STALE")
            if (fog.synthetic) add("SYNTHETIC PREVIEW")
            addAll(replayBadge)
        }
        return Model(
            corridorId, place, state, risk, basis, headline, valueLine, estimateBasis, forecast, observation, source, freshness,
            forecastFreshness, observationFreshness, forecastOld, limits, DISCLAIMER, badges, fog.synthetic,
        )
    }

    /** The foggiest corridor first (lowest visibility); corridors with no message last. For the one expanded card. */
    fun primary(ids: List<String>, fog: Map<String, CorridorFog>): String? =
        ids.sortedBy { fog[it]?.visibilityM ?: Int.MAX_VALUE }.firstOrNull()

    /** Decorative weather graphics run only while parked and with no hazard warning on the screen: the warning always comes first. */
    fun decorationsAllowed(moving: Boolean, hazard: org.kohra.ui.UiRules.MapHazard): Boolean =
        !moving && hazard == org.kohra.ui.UiRules.MapHazard.NONE

    /** Weather layer controls and the legend need a parked vehicle that is not navigating, like the other map settings. */
    fun controlsAvailable(parked: Boolean, navigating: Boolean): Boolean = parked && !navigating
}
