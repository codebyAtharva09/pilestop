package org.kohra.weather

import java.time.ZoneId
import org.kohra.geo.RoadAhead
import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.net.CorridorFog
import org.kohra.ui.UiRules

/**
 * What the route sheet says before "Start": how much of the route is covered by fog warnings, whether GPS, the network
 * and the forecast are ready, and what is not known. Coverage is the existing measured one (route against the corridor
 * geometry); where it cannot be measured it says so. Nothing here blocks starting.
 */
object RouteReadiness {
    enum class Tone { OK, CAUTION, UNKNOWN, NEUTRAL }
    data class Row(val label: String, val value: String, val tone: Tone)
    data class Model(val title: String, val rows: List<Row>, val limitations: List<String>, val routeKnown: Boolean)

    /** A route is "monitored" over a corridor where at least this much of it runs along the corridor (as in the route sheet). */
    const val MIN_STRETCH_M = 100.0

    fun build(
        routeM: Int?, coverage: List<FogCoverage.Stretch>, near: Set<String>,
        running: Boolean, connected: Boolean, accuracyM: Float?,
        fog: Map<String, CorridorFog>, knownCorridors: List<String>, nowMs: Long, zone: ZoneId, replay: Boolean = false,
    ): Model {
        val rows = mutableListOf<Row>()
        val hasRoute = routeM != null && routeM > 0
        val used = coverage.filter { it.metres >= MIN_STRETCH_M }

        // coverage
        if (hasRoute) {
            rows += Row("Route", UiRules.distanceText(routeM!!.toDouble()), Tone.NEUTRAL)
            when {
                used.isNotEmpty() -> {
                    used.forEach { s ->
                        val pct = Math.round(s.metres * 100.0 / routeM).toInt().coerceIn(0, 100)
                        rows += Row("Fog warnings", "${Corridors.name(s.corridorId)}: ${UiRules.distanceText(s.metres)} (${pct}% of the route)", Tone.OK)
                    }
                    val usedIds = used.map { it.corridorId }.toSet()
                    (near - usedIds).sorted().forEach {
                        rows += Row("Corridor match uncertain", "Passes near the ${Corridors.name(it)}; its drawn shape is approximate, so coverage is not measured", Tone.UNKNOWN)
                    }
                }
                near.isNotEmpty() -> near.sorted().forEach {
                    rows += Row("Corridor match uncertain", "Passes near the ${Corridors.name(it)}; its drawn shape is approximate, so coverage is not measured", Tone.UNKNOWN)
                }
                else -> rows += Row("Fog coverage", "Outside monitored coverage: this route does not use a supported expressway", Tone.NEUTRAL)
            }
        } else {
            rows += Row("Route", "No route chosen: route coverage is unavailable until you choose one", Tone.UNKNOWN)
        }

        // readiness of the phone
        rows += when {
            !running -> Row("GPS", "Not checked: Fog Drive is off", Tone.NEUTRAL)
            accuracyM == null -> Row("GPS", "Waiting for a fix", Tone.CAUTION)
            accuracyM > 30f -> Row("GPS", "Weak, ${accuracyM.toInt()} m: alerts pause above 30 m", Tone.CAUTION)
            else -> Row("GPS", "Ready, ${accuracyM.toInt()} m", Tone.OK)
        }
        rows += when {
            !running -> Row("Network", "Not checked: Fog Drive is off", Tone.NEUTRAL)
            connected -> Row("Network", "Connected", Tone.OK)
            else -> Row("Network", "Not connected: you will not get alerts", Tone.CAUTION)
        }

        // forecast availability and freshness: for the corridors on the route, or every known one without a route
        val ids = if (hasRoute) (used.map { it.corridorId } + near).distinct() else knownCorridors
        ids.forEach { id ->
            val m = FogWeather.build(id, fog[id], nowMs, zone, replay, FogWeather.reasonNoneCanArrive(running, connected))
            val tone = when {
                m.state == FogWeather.State.UNAVAILABLE -> Tone.UNKNOWN
                m.state == FogWeather.State.STALE -> Tone.CAUTION
                m.risk == FogWeather.Risk.HIGH -> Tone.CAUTION
                else -> Tone.OK
            }
            val value = when (m.state) {
                FogWeather.State.UNAVAILABLE -> if (m.unavailableReason != null) "${CoverageFog.UNAVAILABLE_TEXT}: ${m.unavailableReason}" else CoverageFog.NOT_RECEIVED_TEXT
                else -> "${m.headline.removePrefix("Fog risk ").replaceFirstChar { it.uppercase() }} · " + m.freshnessText.lineSequence().first()
            }
            rows += Row("Forecast: ${Corridors.name(id)}", value, tone)
        }
        if (ids.isEmpty() && hasRoute) rows += Row("Forecast", "Not needed: no supported expressway on this route", Tone.NEUTRAL)

        val limits = buildList {
            add("Coverage is measured against approximate corridor shapes, and only for the two supported expressways.")
            add("A road drawn on the map is not evidence of monitoring: only those expressways are covered.")
            add(CoverageFog.ELIGIBILITY_NOTE)
            if (!hasRoute) add("Choose a route to see how much of it is covered.")
            add("You can start Fog Drive whatever this says; it never blocks.")
        }
        return Model(if (hasRoute) "Route readiness" else "Monitoring readiness", rows, limits, hasRoute)
    }

    /** The two ids the app knows, for the no-route view. */
    val KNOWN: List<String> = listOf("dme-nuh", "yew-mathura")
}
