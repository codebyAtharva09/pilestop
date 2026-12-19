package org.kohra

import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.nav.FogCoverage
import org.kohra.net.AirportReading
import org.kohra.net.CorridorFog
import org.kohra.ui.UiRules
import org.kohra.weather.Airports
import org.kohra.weather.FogWeather
import org.kohra.weather.Legend
import org.kohra.weather.RouteReadiness
import org.kohra.weather.WeatherMap
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phase 3: what the weather card, the route readiness and the map weather points say, and what they never say. */
class PhaseThreeTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    private val now = at("2026-12-19T10:20:00+05:30")
    private val validNow = "2026-12-19T10:00:00+05:30"

    private fun fog(
        armed: Boolean = false, vis: Int = 2200, validAt: String = validNow, airport: AirportReading? = null,
        receivedAgoMin: Long = 3, synthetic: Boolean = false,
    ) = CorridorFog(armed, vis, validAt, airport, now - receivedAgoMin * 60_000, synthetic)

    private fun card(f: CorridorFog?, replay: Boolean = false, id: String = "dme-nuh") = FogWeather.build(id, f, now, zone, replay)

    // ------------------------------------------------------------ availability and freshness

    @Test fun `no message is unavailable and never low risk`() {
        val m = card(null)
        assertEquals(FogWeather.State.UNAVAILABLE, m.state)
        assertEquals(FogWeather.Risk.UNKNOWN, m.risk)
        assertNotEquals(FogWeather.Risk.LOW, m.risk)
        assertNull(m.valueLine, "no number is made up")
        assertEquals("Forecast not yet received", m.headline)
        assertTrue(m.limitations.any { "not a low-risk reading" in it })
    }

    @Test fun `a fresh forecast is live low risk with its valid hour and age`() {
        val m = card(fog())
        assertEquals(FogWeather.State.LIVE, m.state)
        assertEquals(FogWeather.Risk.LOW, m.risk)
        assertEquals(FogWeather.Basis.MODEL_FORECAST, m.basis)
        assertEquals("Regional estimate 2200 m", m.valueLine)
        assertEquals("set by the model forecast", m.estimateBasis)
        assertTrue("Forecast for 10:00" in m.freshnessText && "received 3 min ago" in m.freshnessText, m.freshnessText)
        assertTrue(m.badges.isEmpty())
    }

    @Test fun `an old forecast is stale and a stale low is unknown, not reassurance`() {
        val m = card(fog(validAt = "2026-12-19T07:00:00+05:30", receivedAgoMin = 200))
        assertEquals(FogWeather.State.STALE, m.state)
        assertEquals(FogWeather.Risk.UNKNOWN, m.risk)
        assertTrue("STALE" in m.badges)
        assertTrue("STALE" in m.freshnessText)
        assertFalse("low" in m.headline.lowercase().replace("unknown", ""), m.headline)
    }

    @Test fun `a stale armed gate is still shown as high and is never softened`() {
        val m = card(fog(armed = true, vis = 300, validAt = "2026-12-19T06:00:00+05:30", receivedAgoMin = 300))
        assertEquals(FogWeather.Risk.HIGH, m.risk)
        assertTrue("HIGH" in m.headline && "stale" in m.headline.lowercase())
    }

    @Test fun `a forecast just inside the age limit is still live`() {
        val m = card(fog(validAt = "2026-12-19T08:30:00+05:30", receivedAgoMin = 119))
        assertEquals(FogWeather.State.LIVE, m.state)
    }

    @Test fun `an unreadable valid time is shown as received, not replaced by an invented one`() {
        val m = card(fog(validAt = "sometime"))
        assertTrue("Forecast for sometime" in m.freshnessText, m.freshnessText)
    }

    // ------------------------------------------------------------ observation versus forecast

    @Test fun `an airport report lower than the forecast keeps both numbers apart`() {
        val m = card(fog(armed = true, vis = 900, airport = AirportReading("VIAG", 900, "2026-12-19T04:30:00Z")), id = "yew-mathura")
        // the message carries the lowest of everything: here that is the airport's own 900 m, so the forecast is only "900 m or more"
        assertEquals(false, m.forecast!!.exact)
        assertEquals(900, m.forecast!!.metres)
        assertEquals(FogWeather.Basis.AIRPORT_OBSERVATION, m.basis)
        assertEquals("Regional estimate 900 m", m.valueLine)
        assertEquals("set by the airport report", m.estimateBasis)
        assertEquals(900, m.observation!!.metres)
    }

    @Test fun `when the forecast is the lowest number it is exact and the airport is shown beside it`() {
        val m = card(fog(vis = 1500, airport = AirportReading("VIDP", 4000, "2026-12-19T04:30:00Z")))
        assertEquals(true, m.forecast!!.exact)
        assertEquals(1500, m.forecast!!.metres)
        assertEquals(4000, m.observation!!.metres)
        assertEquals(FogWeather.Basis.MODEL_FORECAST, m.basis)
        assertTrue("Model forecast" in m.sourceLabel && "airport report" in m.sourceLabel)
    }

    @Test fun `an inconsistent message makes no claim about the forecast`() {
        val m = card(fog(vis = 5000, airport = AirportReading("VIDP", 800, "2026-12-19T04:30:00Z")))
        assertNull(m.forecast)
    }

    @Test fun `an airport report older than two hours is marked stale and does not drive the headline`() {
        val m = card(fog(armed = true, vis = 500, airport = AirportReading("VIDP", 500, "2026-12-19T01:00:00Z")))   // 06:30 IST, 3 h 50 min old
        assertTrue(m.observation!!.stale)
        assertNotEquals(FogWeather.Basis.AIRPORT_OBSERVATION, m.basis)
        assertTrue("STALE" in m.freshnessText)
    }

    @Test fun `an airport report without a time says so and does not invent one`() {
        val m = card(fog(airport = AirportReading("VIDP", 3000, null)))
        assertNull(m.observation!!.observedTime)
        assertTrue("time not given" in m.freshnessText, m.freshnessText)
    }

    @Test fun `airports are named for people with the code kept as secondary text`() {
        assertEquals("Indira Gandhi International Airport, Delhi (VIDP)", Airports.label("VIDP"))
        assertEquals("Agra Airport, Agra (VIAG)", Airports.label("VIAG"))
        assertEquals("ZZZZ", Airports.label("ZZZZ"), "an unknown code is shown as it is, not guessed")
        val m = card(fog(airport = AirportReading("VIDP", 3000, "2026-12-19T04:30:00Z")))
        assertTrue("Indira Gandhi" in m.observation!!.label)
    }

    @Test fun `the card never calls an airport report the visibility on the road`() {
        val m = card(fog(airport = AirportReading("VIDP", 3000, "2026-12-19T04:30:00Z")))
        assertTrue(m.limitations.any { "not on the corridor" in it })
        assertTrue("not the visibility on your road" in m.disclaimer)
        assertTrue(m.limitations.any { "No fog boundaries are drawn" in it })
    }

    // ------------------------------------------------------------ the three things the card keeps apart, and per-source freshness

    @Test fun `the regional estimate, the model forecast and the airport report are three separate statements`() {
        val m = card(fog(vis = 1500, airport = AirportReading("VIAG", 1500, "2026-12-19T04:30:00Z")), id = "yew-mathura")
        assertTrue(m.valueLine!!.startsWith("Regional estimate"), "the headline number is named as the combined estimate")
        assertFalse("Airport" in m.valueLine!! || "Forecast" in m.valueLine!!, "it is not called either source")
        assertEquals("set by the airport report", m.estimateBasis)
        assertEquals(false, m.forecast!!.exact, "the model's own number is only known to be at least the estimate")
        assertEquals(1500, m.observation!!.metres)
        assertTrue("Airport report" in m.freshnessText && "Forecast for" in m.freshnessText)
    }

    @Test fun `with no airport report the estimate is the model forecast and no observation is claimed`() {
        val m = card(fog(vis = 2600))
        assertEquals("set by the model forecast", m.estimateBasis)
        assertNull(m.observation)
        assertNull(m.observationFreshness)
    }

    @Test fun `a stale airport report does not make a current forecast stale`() {
        val m = card(fog(vis = 3000, airport = AirportReading("VIDP", 3000, "2026-12-19T01:00:00Z")))   // report 3 h 50 min old
        assertFalse(m.forecastStale)
        assertEquals(FogWeather.State.LIVE, m.state)
        assertTrue(m.observation!!.stale)
        assertTrue("STALE" in m.observationFreshness!!)
        assertFalse("STALE" in m.forecastFreshness!!)
    }

    @Test fun `a stale forecast does not make a current airport report look old`() {
        val m = card(fog(vis = 3000, validAt = "2026-12-19T07:00:00+05:30", receivedAgoMin = 200, airport = AirportReading("VIDP", 3500, "2026-12-19T04:30:00Z")))
        assertTrue(m.forecastStale)
        assertEquals(FogWeather.State.STALE, m.state)
        assertFalse(m.observation!!.stale)
        assertFalse("STALE" in m.observationFreshness!!)
        assertTrue("STALE" in m.forecastFreshness!!)
        assertEquals(FogWeather.Risk.UNKNOWN, m.risk, "a current airport report cannot stand in for the stale model")
        assertTrue("model forecast is stale" in m.headline)
    }

    @Test fun `forecast validity and forecast receipt are judged separately and each is named`() {
        val expired = card(fog(validAt = "2026-12-19T07:00:00+05:30", receivedAgoMin = 3))        // valid hour long past, message just arrived
        assertTrue(expired.forecastStale)
        assertTrue("valid hour passed" in expired.forecastFreshness!! && "received over" !in expired.forecastFreshness!!, expired.forecastFreshness)
        val late = card(fog(validAt = validNow, receivedAgoMin = 200))                           // valid hour is current, message is old
        assertTrue(late.forecastStale)
        assertTrue("received over 2 h ago" in late.forecastFreshness!! && "valid hour passed" !in late.forecastFreshness!!, late.forecastFreshness)
    }

    @Test fun `an airport report is aged from its own observation time, shown beside the time`() {
        val m = card(fog(airport = AirportReading("VIDP", 3000, "2026-12-19T04:30:00Z")))          // 10:00 IST, 20 min before now
        assertTrue("from 10:00" in m.observationFreshness!! && "20 min old" in m.observationFreshness!!, m.observationFreshness)
    }

    @Test fun `an untimed airport report has an unknown age and the message's arrival is never its age`() {
        for (receivedAgoMin in listOf(3L, 300L)) {       // a message that arrived just now, and one that arrived five hours ago
            val m = card(fog(armed = true, vis = 500, receivedAgoMin = receivedAgoMin, airport = AirportReading("VIDP", 500, null)))
            val o = m.observation!!
            assertFalse(o.ageKnown)
            assertFalse(o.stale, "unknown is not stale: the arrival time of the message says nothing about the observation")
            assertNull(o.observedTime)
            assertTrue("age unknown" in m.observationFreshness!!, m.observationFreshness)
            assertTrue("observation time not given" in m.observationFreshness!!)
            assertFalse("old" in m.observationFreshness!!, "no age is invented: ${m.observationFreshness}")
            assertNotEquals(FogWeather.Basis.AIRPORT_OBSERVATION, m.basis, "an observation of unknown age never drives the headline")
            assertTrue(m.limitations.any { "age is unknown" in it })
        }
    }

    @Test fun `an untimed report that sets the estimate says so`() {
        val m = card(fog(vis = 3000, airport = AirportReading("VIDP", 3000, null)))
        assertEquals("set by the airport report (observation age unknown)", m.estimateBasis)
        val pts = WeatherMap.points(mapOf("dme-nuh" to org.kohra.geo.RoadAhead.Point(28.1, 77.0)), mapOf("dme-nuh" to fog(vis = 3000, airport = AirportReading("VIDP", 3000, null))), now, zone)
        assertTrue(pts.any { "age unknown" in it.label }, pts.toString())
    }

    @Test fun `a current airport report below the gate keeps an armed message live even when the forecast is old`() {
        val m = card(fog(armed = true, vis = 600, validAt = "2026-12-19T07:00:00+05:30", receivedAgoMin = 200, airport = AirportReading("VIDP", 600, "2026-12-19T04:30:00Z")))
        assertTrue(m.forecastStale)
        assertEquals(FogWeather.Risk.HIGH, m.risk)
        assertEquals(FogWeather.State.LIVE, m.state)
        assertEquals(FogWeather.Basis.AIRPORT_OBSERVATION, m.basis)
    }

    @Test fun `the map labels the model forecast and the airport observation as what they are`() {
        val pts = WeatherMap.points(
            mapOf("dme-nuh" to org.kohra.geo.RoadAhead.Point(28.1, 77.0)),
            mapOf("dme-nuh" to fog(vis = 1500, airport = AirportReading("VIDP", 4000, "2026-12-19T04:30:00Z"))), now, zone,
        )
        assertTrue(pts.any { it.label.startsWith("Model forecast") }, pts.toString())
        assertTrue(pts.any { "observed 4000 m" in it.label }, pts.toString())
        assertTrue(pts.none { "road" in it.label.lowercase() })
    }

    // ------------------------------------------------------------ replay and synthetic

    @Test fun `a replay session is labelled on the card`() {
        assertTrue("REPLAY SESSION" in card(fog(), replay = true).badges)
        assertTrue("REPLAY SESSION" in card(null, replay = true).badges)
        assertFalse("REPLAY SESSION" in card(fog(), replay = false).badges)
    }

    @Test fun `a synthetic preview is labelled and says it is not from AWS`() {
        val m = card(fog(synthetic = true))
        assertTrue(m.synthetic)
        assertTrue("SYNTHETIC PREVIEW" in m.badges)
        assertTrue(m.limitations.any { "not a message from AWS" in it })
        assertFalse(card(fog()).synthetic)
    }

    // ------------------------------------------------------------ which corridor leads

    @Test fun `the foggiest corridor leads and a corridor with no message comes last`() {
        val f = mapOf("dme-nuh" to fog(vis = 3000), "yew-mathura" to fog(armed = true, vis = 800))
        assertEquals("yew-mathura", FogWeather.primary(listOf("dme-nuh", "yew-mathura"), f))
        assertEquals("dme-nuh", FogWeather.primary(listOf("yew-mathura", "dme-nuh"), mapOf("dme-nuh" to fog())))
        assertNull(FogWeather.primary(emptyList(), f))
    }

    // ------------------------------------------------------------ hazard priority and moving restrictions

    @Test fun `decorative weather graphics run only while parked and with no hazard shown`() {
        assertTrue(FogWeather.decorationsAllowed(moving = false, hazard = UiRules.MapHazard.NONE))
        assertFalse(FogWeather.decorationsAllowed(moving = true, hazard = UiRules.MapHazard.NONE))
        assertFalse(FogWeather.decorationsAllowed(moving = false, hazard = UiRules.MapHazard.POSSIBLE), "a warning always comes first")
        assertFalse(FogWeather.decorationsAllowed(moving = false, hazard = UiRules.MapHazard.CONFIRMED))
        assertFalse(FogWeather.decorationsAllowed(moving = true, hazard = UiRules.MapHazard.CONFIRMED))
    }

    @Test fun `weather controls and the legend are for a parked vehicle that is not navigating`() {
        assertTrue(FogWeather.controlsAvailable(parked = true, navigating = false))
        assertFalse(FogWeather.controlsAvailable(parked = false, navigating = false))
        assertFalse(FogWeather.controlsAvailable(parked = true, navigating = true))
        assertFalse(FogWeather.controlsAvailable(parked = false, navigating = true))
    }

    @Test fun `weather never changes what a hazard means`() {
        // the hazard states are exactly the existing three and POSSIBLE still has no place on the map
        assertEquals(listOf("NONE", "POSSIBLE", "CONFIRMED"), UiRules.MapHazard.entries.map { it.name })
        val possible = Legend.ENTRIES.first { it.id == "possible" }
        assertEquals(Legend.Swatch.ADVISORY_BANNER, possible.swatch)
        assertTrue("never a place on the map" in possible.detail)
    }

    // ------------------------------------------------------------ legend

    @Test fun `the legend names the five things and each has its own symbol shape`() {
        assertEquals(listOf("forecast", "corridor", "route", "possible", "confirmed"), Legend.ENTRIES.map { it.id })
        assertEquals(Legend.ENTRIES.size, Legend.ENTRIES.map { it.swatch }.toSet().size, "no two entries share a symbol: colour is not the only difference")
        assertTrue(Legend.ENTRIES.all { it.label.isNotBlank() && it.detail.isNotBlank() })
        assertTrue("point, not an area" in Legend.ENTRIES.first { it.id == "forecast" }.detail)
    }

    // ------------------------------------------------------------ route readiness

    private val corridorIds = RouteReadiness.KNOWN
    private fun ready(
        routeM: Int?, coverage: List<FogCoverage.Stretch> = emptyList(), near: Set<String> = emptySet(), running: Boolean = true,
        connected: Boolean = true, acc: Float? = 6f, f: Map<String, CorridorFog> = emptyMap(),
    ) = RouteReadiness.build(routeM, coverage, near, running, connected, acc, f, corridorIds, now, zone)

    @Test fun `measured coverage is stated with distance and share of the route`() {
        val m = ready(10_000, listOf(FogCoverage.Stretch("dme-nuh", 4_000.0)), f = mapOf("dme-nuh" to fog()))
        assertTrue(m.routeKnown)
        val row = m.rows.first { it.label == "Fog warnings" }
        assertTrue("4.0 km" in row.value && "40% of the route" in row.value, row.value)
        assertEquals(RouteReadiness.Tone.OK, row.tone)
    }

    @Test fun `a route beside a corridor with no measured stretch has unknown coverage`() {
        val m = ready(10_000, emptyList(), near = setOf("yew-mathura"))
        val row = m.rows.first { it.label == "Corridor match uncertain" }
        assertEquals(RouteReadiness.Tone.UNKNOWN, row.tone)
        assertTrue("not measured" in row.value)
        assertTrue(m.rows.none { it.label == "Fog warnings" }, "no percentage is invented")
    }

    @Test fun `a route on no supported expressway says there are no fog warnings, not that it is covered`() {
        val m = ready(8_000)
        assertTrue(m.rows.any { it.label == "Fog coverage" && "Outside monitored coverage" in it.value })
        assertTrue(m.rows.any { it.label == "Forecast" && "Not needed" in it.value })
    }

    @Test fun `a stretch under 100 metres does not count as coverage`() {
        val m = ready(10_000, listOf(FogCoverage.Stretch("dme-nuh", 60.0)))
        assertTrue(m.rows.none { it.label == "Fog warnings" && "%" in it.value })
    }

    @Test fun `with no route the sheet says route coverage is unavailable and shows each corridor's forecast`() {
        val m = ready(null)
        assertFalse(m.routeKnown)
        assertEquals("Monitoring readiness", m.title)
        assertTrue(m.rows.first().value.contains("route coverage is unavailable"))
        assertEquals(2, m.rows.count { it.label.startsWith("Forecast:") })
        assertTrue(m.limitations.any { "Choose a route" in it })
    }

    @Test fun `gps and network readiness are reported as they are`() {
        assertEquals("Ready, 6 m", ready(5000, acc = 6f).rows.first { it.label == "GPS" }.value)
        assertTrue("Weak, 40 m" in ready(5000, acc = 40f).rows.first { it.label == "GPS" }.value)
        assertEquals("Waiting for a fix", ready(5000, acc = null).rows.first { it.label == "GPS" }.value)
        assertTrue("Not checked" in ready(5000, running = false).rows.first { it.label == "Network" }.value)
        assertTrue("Not connected" in ready(5000, connected = false).rows.first { it.label == "Network" }.value)
    }

    @Test fun `forecast rows say none received, fresh or stale for the corridors on the route`() {
        val cov = listOf(FogCoverage.Stretch("dme-nuh", 3_000.0), FogCoverage.Stretch("yew-mathura", 3_000.0))
        val f = mapOf("dme-nuh" to fog(), "yew-mathura" to fog(validAt = "2026-12-19T06:00:00+05:30", receivedAgoMin = 400))
        val rows = ready(9_000, cov, f = f).rows.filter { it.label.startsWith("Forecast:") }
        assertEquals(2, rows.size)
        assertEquals(RouteReadiness.Tone.OK, rows.first { "Delhi" in it.label }.tone)
        assertEquals(RouteReadiness.Tone.CAUTION, rows.first { "Yamuna" in it.label }.tone)
        assertTrue("STALE" in rows.first { "Yamuna" in it.label }.value)
        val none = ready(9_000, cov).rows.filter { it.label.startsWith("Forecast:") }
        assertTrue(none.all { it.tone == RouteReadiness.Tone.UNKNOWN && "Forecast not yet received" in it.value })
    }

    @Test fun `readiness never blocks starting and says an ordinary road is not monitoring`() {
        val m = ready(5000)
        assertTrue(m.limitations.any { "never blocks" in it })
        assertTrue(m.limitations.any { "not evidence of monitoring" in it })
    }

    // ------------------------------------------------------------ the map weather points

    private val dmeAnchors by lazy {
        mapOf("dme-nuh" to WeatherMap.samplePoints(File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText())[1])
    }

    @Test fun `the forecast points are the backend's sample points of the real corridor file`() {
        val pts = WeatherMap.samplePoints(File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText())
        assertEquals(3, pts.size)
        // the start of the northbound line, as the fog gate samples it (read from the file: the corridor is real OpenStreetMap data now)
        val first = org.json.JSONObject(File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText())
            .getJSONArray("features").getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0)
        assertEquals(first.getDouble(1), pts[0].lat, 1e-6)
        assertEquals(first.getDouble(0), pts[0].lon, 1e-6)
        assertTrue(pts[1].lat > pts[0].lat && pts[1].lat < pts[2].lat)
    }

    @Test fun `weather points exist only for corridors that have a message, and are never areas`() {
        assertTrue(WeatherMap.points(dmeAnchors, emptyMap(), now, zone).isEmpty())
        val pts = WeatherMap.points(dmeAnchors, mapOf("dme-nuh" to fog(vis = 1500, airport = AirportReading("VIDP", 4000, "2026-12-19T04:30:00Z"))), now, zone)
        assertEquals(setOf(WeatherMap.Kind.FORECAST, WeatherMap.Kind.AIRPORT), pts.map { it.kind }.toSet())
        val json = JSONObject(WeatherMap.geoJson(pts))
        val feats = json.getJSONArray("features")
        assertTrue((0 until feats.length()).all { feats.getJSONObject(it).getJSONObject("geometry").getString("type") == "Point" }, "no polygons and no lines: no invented fog extent")
    }

    @Test fun `point labels say forecast or airport, the risk and the value, and mark stale ones`() {
        val live = WeatherMap.points(dmeAnchors, mapOf("dme-nuh" to fog(vis = 1500)), now, zone).single()
        assertEquals("Model forecast 1500 m · risk low", live.label)
        val high = WeatherMap.points(dmeAnchors, mapOf("dme-nuh" to fog(armed = true, vis = 300)), now, zone).single()
        assertTrue(high.high && "HIGH" in high.label)
        val stale = WeatherMap.points(dmeAnchors, mapOf("dme-nuh" to fog(validAt = "2026-12-19T05:00:00+05:30", receivedAgoMin = 300)), now, zone).single()
        assertTrue(stale.stale && "stale" in stale.label)
    }

    // ------------------------------------------------------------ the weather layers in the style

    private fun base(dark: Boolean) = File(TestFixtures.dataDir, if (dark) "map/kohra-dark.json" else "map/kohra-day.json").readText()
    private fun styleOf(dark: Boolean) = JSONObject(MapStyle.json(false, base(dark), dark))
    private fun layerIds(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
    private fun layerTypes(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("type") } }

    @Test fun `weather layers sit under every base label and under the route, corridor, vehicle and incident layers`() {
        for (dark in listOf(true, false)) {
            val s = styleOf(dark)
            val ids = layerIds(s)
            val types = layerTypes(s)
            // the first label layer of the base map: a symbol layer that is not ours
            val firstLabel = ids.indices.first { types[it] == "symbol" && !ids[it].startsWith("wx-") }
            assertTrue(ids.indexOf("wx-halo") < firstLabel && ids.indexOf("wx-point") < firstLabel && ids.indexOf("wx-label") < firstLabel,
                "weather is below the first label of the base map (dark=$dark)")
            for (above in listOf("roads", "route-casing", "route", "ahead", "stop", "pins", "me")) {
                assertTrue(ids.indexOf("wx-label") < ids.indexOf(above), "weather is below $above (dark=$dark)")
            }
        }
    }

    @Test fun `the weather source is registered and the old overlay order is unchanged`() {
        val s = styleOf(true)
        assertTrue(MapStyle.SRC_WEATHER in MapStyle.SOURCES)
        assertNotNull(s.getJSONObject("sources").optJSONObject(MapStyle.SRC_WEATHER))
        val overlay = layerIds(s).filter { it in listOf("roads", "routes-alt-casing", "routes-alt", "route-casing", "route", "route-labels", "ahead-casing", "ahead", "stop-halo", "stop", "pins", "me") }
        assertEquals(listOf("roads", "routes-alt-casing", "routes-alt", "route-casing", "route", "route-labels", "ahead-casing", "ahead", "stop-halo", "stop", "pins", "me").filter { it in overlay }, overlay)
        assertEquals("me", layerIds(s).last())
    }

    @Test fun `the navigation styles carry no weather layers, so navigation looks as approved`() {
        for (f in listOf("map/kohra-nav.json", "map/kohra-day-nav.json")) {
            assertFalse(File(TestFixtures.dataDir, f).readText().contains("wx-"), f)
        }
    }

    @Test fun `weather colours follow the appearance and stay readable`() {
        val d = MapStyle.overlay(true)
        val l = MapStyle.overlay(false)
        assertNotEquals(d.wxRing, l.wxRing)
        assertNotEquals(d.wxText, l.wxText)
        fun lum(hex: String): Double {
            val c = listOf(1, 3, 5).map { i -> (hex.substring(i, i + 2).toInt(16) / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) } }
            return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        }
        fun contrast(a: String, b: String) = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)
        assertTrue(contrast(l.wxRing, "#F4F2ED") >= 4.5, "slate ring on the off-white ground")
        assertTrue(contrast(l.wxText, l.wxTextHalo) >= 7.0, "label on its halo, light")
        assertTrue(contrast(d.wxText, d.wxTextHalo) >= 7.0, "label on its halo, dark")
        assertTrue(contrast(d.wxRing, "#0E151D") >= 7.0, "silver-blue ring on the dark ground")
    }

    @Test fun `satellite uses the night weather colours`() {
        val s = JSONObject(MapStyle.json(true, base(false), false))
        val halo = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("id") == "wx-halo" } }
        assertEquals(MapStyle.overlay(true).wxHalo, halo.getJSONObject("paint").getString("circle-color"))
    }
}
