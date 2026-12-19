package org.kohra

import org.kohra.geo.RoadAhead
import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.net.CorridorFog
import org.kohra.ui.UiRules
import org.kohra.weather.CoverageFog
import org.kohra.weather.CoverageFog.Kind
import org.kohra.weather.FogWeather
import org.kohra.weather.RouteReadiness
import org.kohra.weather.WeatherMap
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fog statement for "where I am / where my route goes" (the pre-AWS-verification frontend corrections): the matched
 * corridor's own forecast, never the worst of every corridor, and a distinct wording for each of the seven states.
 */
class CoverageFogTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = OffsetDateTime.parse("2026-12-19T10:20:00+05:30").toInstant().toEpochMilli()
    private val validNow = "2026-12-19T10:00:00+05:30"

    private fun file(name: String) = File(TestFixtures.dataDir, "corridors/$name.geojson").readText()
    private val corridors = mapOf("dme-nuh" to Corridors.lines(file("dme-nuh")), "yew-mathura" to Corridors.lines(file("yew-mathura")))
    private val onDme = WeatherMap.samplePoints(file("dme-nuh"))[1]
    private val onYew = WeatherMap.samplePoints(file("yew-mathura"))[1]
    private val gurugram = RoadAhead.Point(28.495586, 77.088241)       // simulated test position, far from both corridors

    private fun fog(armed: Boolean = false, vis: Int = 2500, receivedAgoMin: Long = 3, validAt: String = validNow) =
        CorridorFog(armed, vis, validAt, null, now - receivedAgoMin * 60_000)

    private fun resolveAt(
        p: RoadAhead.Point?, messages: Map<String, CorridorFog>, running: Boolean = true, connected: Boolean = true,
        routeUsed: List<String> = emptyList(), routeNear: Set<String> = emptySet(), hasRoute: Boolean = false,
        area: CorridorFog? = null,
    ): CoverageFog.Status {
        val here = FogCoverage.at(p, corridors)
        return CoverageFog.resolve(here.on, routeUsed, here.near + routeNear, hasRoute, p != null, running, connected, messages, now, zone, area = area)
    }

    // ---- U2: the matched corridor's own forecast

    @Test fun `on a corridor the status is that corridor's own forecast`() {
        val s = resolveAt(onDme, mapOf("dme-nuh" to fog(), "yew-mathura" to fog()))
        assertEquals(Kind.LOW, s.kind); assertEquals("dme-nuh", s.corridorId); assertEquals(CoverageFog.LOW_TEXT, s.text)
        val h = resolveAt(onDme, mapOf("dme-nuh" to fog(armed = true, vis = 400), "yew-mathura" to fog()))
        assertEquals(Kind.HIGH, h.kind); assertEquals(CoverageFog.HIGH_TEXT, h.text); assertEquals(CoverageFog.Tone.WARN, h.tone)
    }

    @Test fun `another corridor's risk never decides this one`() {
        val msgs = mapOf("dme-nuh" to fog(armed = true, vis = 300), "yew-mathura" to fog())
        // the old aggregate would say HIGH on both roads; each road now says its own
        assertEquals(Kind.LOW, resolveAt(onYew, msgs).kind)
        assertEquals(Kind.HIGH, resolveAt(onDme, msgs).kind)
        val reverse = mapOf("dme-nuh" to fog(), "yew-mathura" to fog(armed = true, vis = 300))
        assertEquals(Kind.LOW, resolveAt(onDme, reverse).kind)
        assertEquals(Kind.HIGH, resolveAt(onYew, reverse).kind)
    }

    @Test fun `off every corridor file the status is the forecast for the driver's own area, whatever the corridors say`() {
        val corridorsSay = listOf(
            mapOf("dme-nuh" to fog(), "yew-mathura" to fog()),
            mapOf("dme-nuh" to fog(armed = true, vis = 300), "yew-mathura" to fog(armed = true, vis = 300)),
            emptyMap(),
        )
        for (msgs in corridorsSay) {
            val low = resolveAt(gurugram, msgs, area = fog(vis = 6000))
            assertEquals(Kind.LOW, low.kind); assertNull(low.corridorId); assertEquals(CoverageFog.AREA_DETAIL, low.detail)
            val high = resolveAt(gurugram, msgs, area = fog(armed = true, vis = 200))
            assertEquals(Kind.HIGH, high.kind); assertNull(high.corridorId); assertEquals(CoverageFog.Tone.WARN, high.tone)
            // nothing received for the area is "not yet received", never low
            val none = resolveAt(gurugram, msgs)
            assertEquals(Kind.NOT_RECEIVED, none.kind); assertNull(none.corridorId)
        }
    }

    @Test fun `an old area forecast is stale and a stale high still says it was high`() {
        val old = fog(vis = 200, receivedAgoMin = 300, validAt = "2026-12-19T04:00:00+05:30")
        assertEquals(Kind.STALE, resolveAt(gurugram, emptyMap(), area = old).kind)
        assertTrue("HIGH" in resolveAt(gurugram, emptyMap(), area = old).text)
        assertEquals(Kind.UNAVAILABLE, resolveAt(gurugram, emptyMap(), running = false, area = fog()).kind, "Fog Drive off: nothing is asked or shown")
    }

    @Test fun `a route on a corridor reports that corridor even before the vehicle reaches it`() {
        val s = resolveAt(gurugram, mapOf("dme-nuh" to fog(armed = true, vis = 400), "yew-mathura" to fog()), routeUsed = listOf("dme-nuh"), hasRoute = true)
        assertEquals(Kind.HIGH, s.kind); assertEquals("dme-nuh", s.corridorId)
        assertTrue(s.detail!!.startsWith(CoverageFog.UPCOMING_PREFIX), s.detail)
        assertEquals(CoverageFog.Scope.UPCOMING, s.scope)
        // a route on both: the foggier one is reported
        val both = resolveAt(gurugram, mapOf("dme-nuh" to fog(), "yew-mathura" to fog(armed = true, vis = 400)), routeUsed = listOf("dme-nuh", "yew-mathura"), hasRoute = true)
        assertEquals("yew-mathura", both.corridorId)
    }

    @Test fun `a route that does not use a corridor gets the area forecast`() {
        val s = resolveAt(gurugram, mapOf("dme-nuh" to fog(), "yew-mathura" to fog()), hasRoute = true, area = fog(vis = 5000))
        assertEquals(Kind.LOW, s.kind); assertNull(s.corridorId)
    }

    // ---- the other states

    @Test fun `near a corridor the match is uncertain, not low and not outside`() {
        val near = RoadAhead.Point(onDme.lat + 0.015, onDme.lon)              // about 1.7 km off the drawn line
        val s = resolveAt(near, mapOf("dme-nuh" to fog(), "yew-mathura" to fog()))
        assertEquals(Kind.UNCERTAIN, s.kind); assertEquals(CoverageFog.UNCERTAIN_TEXT, s.text)
        assertTrue("approximate" in s.detail!!)
        val routeNear = resolveAt(gurugram, mapOf("dme-nuh" to fog()), routeNear = setOf("dme-nuh"), hasRoute = true)
        assertEquals(Kind.UNCERTAIN, routeNear.kind)
    }

    @Test fun `a stale forecast is stale and a stale HIGH still says it was high`() {
        val old = fog(receivedAgoMin = 200, validAt = "2026-12-19T06:00:00+05:30")
        val s = resolveAt(onDme, mapOf("dme-nuh" to old))
        assertEquals(Kind.STALE, s.kind); assertEquals(CoverageFog.STALE_TEXT, s.text); assertEquals(CoverageFog.Tone.NEUTRAL, s.tone)
        val h = resolveAt(onDme, mapOf("dme-nuh" to old.copy(armed = true, visibilityM = 300)))
        assertEquals(Kind.STALE, h.kind); assertTrue("was HIGH" in h.text); assertEquals(CoverageFog.Tone.WARN, h.tone)
    }

    @Test fun `nothing received is not yet received while connected, and unavailable when it cannot arrive`() {
        val received = resolveAt(onDme, emptyMap())
        assertEquals(Kind.NOT_RECEIVED, received.kind); assertEquals(CoverageFog.NOT_RECEIVED_TEXT, received.text)
        val off = resolveAt(onDme, emptyMap(), running = false)
        assertEquals(Kind.UNAVAILABLE, off.kind); assertEquals(CoverageFog.UNAVAILABLE_TEXT, off.text); assertTrue("Fog Drive is off" in off.detail!!)
        val offline = resolveAt(onDme, emptyMap(), connected = false)
        assertEquals(Kind.UNAVAILABLE, offline.kind); assertTrue("Not connected" in offline.detail!!)
        for (s in listOf(received, off, offline)) assertNotEquals(Kind.LOW, s.kind)
    }

    @Test fun `with no position and no route there is no claim about coverage`() {
        val off = resolveAt(null, emptyMap(), running = false)
        assertEquals(Kind.UNAVAILABLE, off.kind)
        val waiting = resolveAt(null, emptyMap())
        assertEquals(Kind.UNCERTAIN, waiting.kind); assertEquals("Waiting for a position fix", waiting.detail)
    }

    @Test fun `every state has its own wording and none is a low-risk reading except a live low`() {
        val msgs = mapOf("dme-nuh" to fog(), "yew-mathura" to fog())
        val states = listOf(
            resolveAt(onDme, msgs),                                                                 // LOW
            resolveAt(onDme, mapOf("dme-nuh" to fog(armed = true, vis = 300))),                      // HIGH
            resolveAt(onDme, emptyMap(), running = false),                                          // UNAVAILABLE
            resolveAt(onDme, mapOf("dme-nuh" to fog(receivedAgoMin = 300, validAt = "2026-12-19T04:00:00+05:30"))), // STALE
            resolveAt(RoadAhead.Point(onDme.lat + 0.015, onDme.lon), msgs),                         // UNCERTAIN
            resolveAt(onDme, emptyMap()),                                                           // NOT_RECEIVED
        )
        assertEquals(Kind.values().toSet() - Kind.OUTSIDE, states.map { it.kind }.toSet(), "OUTSIDE is no longer produced: every road has an area forecast")
        assertEquals(6, states.map { it.text }.toSet().size, "six different statements")
        assertEquals(6, states.map { it.short }.toSet().size)
        assertTrue(states.filter { it.kind != Kind.LOW }.none { "Low" in it.text || "Low" in it.short })
    }

    @Test fun `a debug preview is always labelled synthetic, whatever state it shows`() {
        val real = CoverageFog.resolve("dme-nuh", emptyList(), emptySet(), false, true, true, true, mapOf("dme-nuh" to fog()), now, zone)
        val preview = CoverageFog.resolve("dme-nuh", emptyList(), emptySet(), false, true, true, true, mapOf("dme-nuh" to fog()), now, zone, synthetic = true)
        assertFalse("SYNTHETIC" in real.detail!!)
        assertTrue(preview.detail!!.startsWith("SYNTHETIC PREVIEW"))
        assertEquals(real.kind, preview.kind)
        val none = CoverageFog.resolve("dme-nuh", emptyList(), emptySet(), false, true, true, true, emptyMap(), now, zone, synthetic = true)
        assertEquals(Kind.NOT_RECEIVED, none.kind); assertTrue("SYNTHETIC PREVIEW" in none.detail!!)
    }

    // ---- current and upcoming corridors

    @Test fun `on a corridor the statement is named current, off it a route's corridor is named upcoming`() {
        val msgs = mapOf("dme-nuh" to fog(), "yew-mathura" to fog())
        val now = resolveAt(onDme, msgs)
        assertEquals(CoverageFog.Scope.CURRENT, now.scope); assertTrue(now.detail!!.startsWith("${CoverageFog.CURRENT_PREFIX}: "), now.detail)
        val ahead = resolveAt(gurugram, msgs, routeUsed = listOf("dme-nuh"), hasRoute = true)
        assertEquals(CoverageFog.Scope.UPCOMING, ahead.scope); assertTrue(ahead.detail!!.startsWith("${CoverageFog.UPCOMING_PREFIX}: "), ahead.detail)
        assertNotEquals(now.detail, ahead.detail)
        assertEquals(CoverageFog.Scope.NONE, resolveAt(gurugram, msgs, hasRoute = true).scope, "outside coverage names no corridor")
    }

    @Test fun `on one corridor with the route going on to another the second is upcoming and never replaces the first`() {
        val msgs = mapOf("dme-nuh" to fog(), "yew-mathura" to fog(armed = true, vis = 300))
        val s = resolveAt(onDme, msgs, routeUsed = listOf("dme-nuh", "yew-mathura"), hasRoute = true)
        assertEquals(Kind.LOW, s.kind); assertEquals("dme-nuh", s.corridorId); assertEquals(CoverageFog.Scope.CURRENT, s.scope)
        val up = s.upcoming!!
        assertEquals(Kind.HIGH, up.kind); assertEquals("yew-mathura", up.corridorId); assertEquals(CoverageFog.Scope.UPCOMING, up.scope)
        assertTrue(up.detail!!.startsWith(CoverageFog.UPCOMING_PREFIX))
        // a route that stays on the corridor the vehicle is on has nothing upcoming
        assertNull(resolveAt(onDme, msgs, routeUsed = listOf("dme-nuh"), hasRoute = true).upcoming)
        assertNull(resolveAt(onDme, msgs).upcoming)
    }

    @Test fun `an upcoming corridor with no forecast is its own state, not low and not the current one's`() {
        val s = resolveAt(onDme, mapOf("dme-nuh" to fog()), routeUsed = listOf("dme-nuh", "yew-mathura"), hasRoute = true)
        assertEquals(Kind.LOW, s.kind)
        assertEquals(Kind.NOT_RECEIVED, s.upcoming!!.kind)
        val off = resolveAt(onDme, mapOf("dme-nuh" to fog()), running = false, routeUsed = listOf("dme-nuh", "yew-mathura"), hasRoute = true)
        assertEquals(Kind.UNAVAILABLE, off.upcoming!!.kind)
    }

    @Test fun `a synthetic preview labels the upcoming line too`() {
        val s = CoverageFog.resolve("dme-nuh", listOf("dme-nuh", "yew-mathura"), emptySet(), true, true, true, true, mapOf("dme-nuh" to fog(), "yew-mathura" to fog()), now, zone, synthetic = true)
        assertTrue(s.detail!!.startsWith("SYNTHETIC PREVIEW")); assertTrue(s.upcoming!!.detail!!.startsWith("SYNTHETIC PREVIEW"))
    }

    // ---- genuinely unavailable versus not yet received

    @Test fun `unavailable and not yet received are told apart for the same corridor, in every way they can arise`() {
        val received = resolveAt(onDme, emptyMap())                            // on and connected, nothing yet
        val off = resolveAt(onDme, emptyMap(), running = false)                 // Fog Drive off: none can arrive
        val offline = resolveAt(onDme, emptyMap(), connected = false)           // not connected: none can arrive
        assertEquals(Kind.NOT_RECEIVED, received.kind)
        assertEquals(Kind.UNAVAILABLE, off.kind); assertEquals(Kind.UNAVAILABLE, offline.kind)
        assertNotEquals(received.text, off.text); assertNotEquals(received.short, off.short)
        assertNotEquals(off.detail, offline.detail, "the reason is named")
        assertTrue("Fog Drive is off" in off.detail!!); assertTrue("Not connected" in offline.detail!!)
        // a route's corridor behaves the same
        val route = listOf("dme-nuh")
        assertEquals(Kind.NOT_RECEIVED, resolveAt(gurugram, emptyMap(), routeUsed = route, hasRoute = true).kind)
        assertEquals(Kind.UNAVAILABLE, resolveAt(gurugram, emptyMap(), running = false, routeUsed = route, hasRoute = true).kind)
        // a forecast that did arrive is never reported as either, even when Fog Drive is later off or disconnected
        assertEquals(Kind.LOW, resolveAt(onDme, mapOf("dme-nuh" to fog()), connected = false).kind)
    }

    @Test fun `the weather card and the readiness row say unavailable, with the reason, when nothing can arrive`() {
        val z = zone
        val got = FogWeather.build("dme-nuh", null, now, z)                       // Fog Drive on and connected: one is expected
        assertEquals(null, got.unavailableReason); assertEquals(CoverageFog.NOT_RECEIVED_TEXT, got.headline)
        val off = FogWeather.build("dme-nuh", null, now, z, unavailableReason = FogWeather.reasonNoneCanArrive(running = false, connected = false))
        assertEquals("Fog Drive is off", off.unavailableReason); assertEquals(CoverageFog.UNAVAILABLE_TEXT, off.headline)
        val offline = FogWeather.build("dme-nuh", null, now, z, unavailableReason = FogWeather.reasonNoneCanArrive(running = true, connected = false))
        assertEquals("Not connected", offline.unavailableReason); assertEquals(CoverageFog.UNAVAILABLE_TEXT, offline.headline)
        assertNull(FogWeather.reasonNoneCanArrive(true, true))
        for (m in listOf(got, off, offline)) { assertEquals(FogWeather.State.UNAVAILABLE, m.state); assertNull(m.valueLine); assertTrue(m.limitations.any { "not a low-risk reading" in it }) }
        // a message that did arrive is shown whatever the link is now
        assertEquals(FogWeather.State.LIVE, FogWeather.build("dme-nuh", fog(), now, z, unavailableReason = "Not connected").state)
        // the readiness row follows the same split
        val rowOff = RouteReadiness.build(null, emptyList(), emptySet(), false, false, null, emptyMap(), listOf("dme-nuh"), now, z).rows.first { "Forecast" in it.label }
        assertEquals("Forecast unavailable: Fog Drive is off", rowOff.value)
        val rowGot = RouteReadiness.build(null, emptyList(), emptySet(), true, true, 5f, emptyMap(), listOf("dme-nuh"), now, z).rows.first { "Forecast" in it.label }
        assertEquals(CoverageFog.NOT_RECEIVED_TEXT, rowGot.value)
    }

    // ---- U1 / U3 wording

    @Test fun `no screen string says there are no fog warnings`() {
        val route = listOf(RoadAhead.Point(28.61, 77.20), RoadAhead.Point(28.65, 77.25))
        val lines = UiRules.coverageLines(FogCoverage.along(route, corridors), 6_000.0)
        assertEquals(listOf("Outside monitored coverage: this route does not use a supported expressway."), lines)
        val m = RouteReadiness.build(6_000, emptyList(), emptySet(), true, true, 8f, emptyMap(), RouteReadiness.KNOWN, now, zone)
        assertTrue(m.rows.any { it.label == "Fog coverage" && it.value.startsWith("Outside monitored coverage") })
        val everything = lines + m.rows.map { it.value } + m.limitations
        assertFalse(everything.any { "no fog warnings" in it.lowercase() || "none: this route" in it.lowercase() }, everything.toString())
    }

    @Test fun `forecast not yet received is said wherever nothing has arrived`() {
        val before = RouteReadiness.build(null, emptyList(), emptySet(), false, false, null, emptyMap(), RouteReadiness.KNOWN, now, zone)
        val rows = before.rows.filter { it.label.startsWith("Forecast") }
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.value.startsWith(CoverageFog.UNAVAILABLE_TEXT) && "Fog Drive is off" in it.value }, "nothing can arrive while Fog Drive is off: unavailable, with the reason")
        val connectedNone = RouteReadiness.build(null, emptyList(), emptySet(), true, true, 8f, emptyMap(), RouteReadiness.KNOWN, now, zone)
        assertTrue(connectedNone.rows.filter { it.label.startsWith("Forecast") }.all { it.value == "Forecast not yet received" })
    }

    // ---- the position match itself

    @Test fun `a position is on, near or outside a corridor`() {
        assertEquals("dme-nuh", FogCoverage.at(onDme, corridors).on)
        assertEquals("yew-mathura", FogCoverage.at(onYew, corridors).on)
        val near = FogCoverage.at(RoadAhead.Point(onDme.lat + 0.015, onDme.lon), corridors)
        assertNull(near.on); assertEquals(setOf("dme-nuh"), near.near)
        val out = FogCoverage.at(gurugram, corridors)
        assertNull(out.on); assertTrue(out.near.isEmpty())
        val none = FogCoverage.at(null, corridors)
        assertNull(none.on); assertTrue(none.near.isEmpty())
    }
}
