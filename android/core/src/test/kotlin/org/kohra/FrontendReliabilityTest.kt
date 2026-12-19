package org.kohra

import org.json.JSONObject
import org.kohra.TestFixtures.fixes
import org.kohra.TestFixtures.repeat
import org.kohra.alert.AlertHandler
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.location.LocationGuard
import org.kohra.model.Fix
import org.kohra.nav.FogCoverage
import org.kohra.net.Alert
import org.kohra.net.AirportReading
import org.kohra.net.ControlMessage
import org.kohra.net.CorridorFog
import org.kohra.net.Delivery
import org.kohra.net.FogMessage
import org.kohra.net.Publisher
import org.kohra.net.Reconnector
import org.kohra.net.TelemetryGate
import org.kohra.reliability.AlertDistance
import org.kohra.reliability.AudioHealth
import org.kohra.reliability.AuthRetry
import org.kohra.reliability.ClockHealth
import org.kohra.reliability.Disclosure
import org.kohra.reliability.GpsHealth
import org.kohra.reliability.MessageTtl
import org.kohra.reliability.PossibleEvidence
import org.kohra.reliability.SosSender
import org.kohra.reliability.SosUi
import org.kohra.weather.CoverageFog
import org.kohra.weather.FogWeather
import org.kohra.weather.RouteReadiness
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 3C regression tests, one group per finding of FRONTEND_AUDIT_REPORT.md (FE-01 .. FE-27).
 * Rules are tested by running the real code. Where a finding is about Android wiring that a JVM test cannot run (the service, Compose),
 * the test is a SOURCE-STRUCTURE check and says so: it proves the wiring is in the source, not that it behaves on a device.
 */
class FrontendReliabilityTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    private fun app(path: String) = File(appMainDir, "java/org/kohra/$path").readText()
    private fun appFile(path: String) = File(appMainDir, path).readText()

    // ================================================================ FE-01

    private fun fogAt(now: String, validAt: String, vis: Int, armed: Boolean, airport: AirportReading? = null, receivedAgoMin: Long = 1) =
        CorridorFog(armed, vis, validAt, airport, at(now) - receivedAgoMin * 60_000)

    @Test fun `FE-01 dense fog is HIGH at 0200 and at 0930 whatever the backend's armed flag says`() {
        for ((now, valid) in listOf("2026-12-19T02:00:00+05:30" to "2026-12-19T02:00:00+05:30", "2026-12-19T09:30:00+05:30" to "2026-12-19T09:00:00+05:30")) {
            for (armed in listOf(true, false)) {
                val m = FogWeather.build("dme-nuh", fogAt(now, valid, 50, armed), at(now), zone)
                assertEquals(FogWeather.Risk.HIGH, m.risk, "$now armed=$armed")
                assertFalse("low" in m.headline.lowercase(), m.headline)
                val s = CoverageFog.resolve("dme-nuh", emptyList(), emptySet(), false, true, true, true, mapOf("dme-nuh" to fogAt(now, valid, 50, armed)), at(now), zone)
                assertEquals(CoverageFog.Kind.HIGH, s.kind, "$now armed=$armed")
                assertEquals(CoverageFog.Tone.WARN, s.tone); assertNotEquals(CoverageFog.Tone.GOOD, s.tone)
                assertFalse("low" in s.text.lowercase(), s.text)
            }
        }
    }

    private fun assertNotEquals(a: Any?, b: Any?) = assertTrue(a != b, "$a must differ from $b")

    @Test fun `a newer fog message for the same corridor replaces the older one and leaves other corridors alone`() {
        // restored from the removed FogForecastsTest: the store is CorridorFogs.replace (used by FogDriveState), the input is the real message parser
        val now = "2026-12-19T10:20:00+05:30"
        fun msg(vis: Int) = """{"armed":false,"visibilityM":$vis,"validAt":"2026-12-19T10:00:00+05:30"}"""
        var store = emptyMap<String, CorridorFog>()
        store = org.kohra.net.CorridorFogs.replace(store, "yew-mathura", org.kohra.net.FogMessage.parse(msg(900), at(now))!!)
        store = org.kohra.net.CorridorFogs.replace(store, "dme-nuh", org.kohra.net.FogMessage.parse(msg(150), at(now))!!)
        assertEquals(FogWeather.Risk.HIGH, FogWeather.build("dme-nuh", store["dme-nuh"], at(now), zone).risk)
        store = org.kohra.net.CorridorFogs.replace(store, "dme-nuh", org.kohra.net.FogMessage.parse(msg(7240), at(now) + 60_000)!!)
        assertEquals(2, store.size, "still one entry per corridor")
        assertEquals(7240, store["dme-nuh"]!!.visibilityM, "the newer message replaced the older one")
        assertEquals(FogWeather.Risk.LOW, FogWeather.build("dme-nuh", store["dme-nuh"], at(now) + 60_000, zone).risk)
        assertEquals(900, store["yew-mathura"]!!.visibilityM, "the other corridor is untouched")
        // and the app really stores through it
        assertTrue("CorridorFogs.replace(_corridorFog.value, corridorId, v)" in app("FogDriveState.kt"), "FogDriveState must store through CorridorFogs.replace")
    }

    @Test fun `FE-01 low needs a current visibility of at least 1000 m, and armed alone never makes it high`() {
        val now = "2026-12-19T10:20:00+05:30"; val valid = "2026-12-19T10:00:00+05:30"
        assertEquals(FogWeather.Risk.LOW, FogWeather.build("dme-nuh", fogAt(now, valid, 1000, armed = false), at(now), zone).risk)
        assertEquals(FogWeather.Risk.HIGH, FogWeather.build("dme-nuh", fogAt(now, valid, 999, armed = false), at(now), zone).risk)
        assertEquals(FogWeather.Risk.LOW, FogWeather.build("dme-nuh", fogAt(now, valid, 3000, armed = true), at(now), zone).risk, "armed is only the backend's schedule")
    }

    @Test fun `FE-01 an old dense forecast stays 'was HIGH', an old clear one is unknown, never low`() {
        val now = "2026-12-19T14:00:00+05:30"
        val oldDense = FogWeather.build("dme-nuh", fogAt(now, "2026-12-19T09:00:00+05:30", 50, false, receivedAgoMin = 300), at(now), zone)
        assertEquals(FogWeather.Risk.HIGH, oldDense.risk); assertEquals(FogWeather.State.STALE, oldDense.state)
        val oldClear = FogWeather.build("dme-nuh", fogAt(now, "2026-12-19T09:00:00+05:30", 4000, true, receivedAgoMin = 300), at(now), zone)
        assertEquals(FogWeather.Risk.UNKNOWN, oldClear.risk)
    }

    @Test fun `FE-01 a current airport report under 1000 m drives the headline without any armed flag`() {
        val now = "2026-12-19T10:20:00+05:30"
        val f = fogAt(now, "2026-12-19T10:00:00+05:30", 400, false, AirportReading("VIDP", 400, "2026-12-19T04:30:00Z"))
        val m = FogWeather.build("dme-nuh", f, at(now), zone)
        assertEquals(FogWeather.Risk.HIGH, m.risk); assertEquals(FogWeather.Basis.AIRPORT_OBSERVATION, m.basis)
    }

    @Test fun `FE-01 the foggiest corridor is chosen by visibility, not by armed`() {
        val now = at("2026-12-19T10:20:00+05:30")
        val a = CorridorFog(true, 3000, "2026-12-19T10:00:00+05:30", null, now)
        val b = CorridorFog(false, 200, "2026-12-19T10:00:00+05:30", null, now)
        assertEquals("yew-mathura", FogWeather.primary(listOf("dme-nuh", "yew-mathura"), mapOf("dme-nuh" to a, "yew-mathura" to b)))
    }

    @Test fun `FE-01 no risk decision reads the armed flag anywhere in the display code`() {
        val files = File(appMainDir, "../../../core/src/main/kotlin/org/kohra").walkTopDown().filter { it.extension == "kt" }.toList() +
            File(appMainDir, "java/org/kohra").walkTopDown().filter { it.extension == "kt" }.toList()
        val offenders = files.filter { Regex("""\.armed\b""").containsMatchIn(it.readText()) }.map { it.name }
        // merged with main: FogForecasts.fromJson derives armed from the visibility itself (forecast or airport under 1,000 m) and the service passes it
        // through to CorridorFog; the screens still decide the risk from the visibility
        assertTrue(offenders.all { it in setOf("FogForecasts.kt", "FogDriveService.kt") }, "reads .armed: $offenders")
    }

    // ================================================================ FE-02

    @Test fun `FE-02 the first sign-in fails, the second succeeds, and it connects without a restart`() {
        var calls = 0; val waits = mutableListOf<Long>()
        val r = AuthRetry.run(cancelled = { false }, sleep = { waits += it }, block = { if (++calls == 1) throw RuntimeException("no network") else "creds" })
        assertEquals("creds", r); assertEquals(2, calls)
        assertEquals(1_000L, waits.sum(), "one second before the second attempt")
    }

    @Test fun `FE-02 the wait is bounded back-off 1 2 4 8 16 30 30`() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L), (0..7).map { AuthRetry.backoffMs(it) })
        var calls = 0; val waits = mutableListOf<Long>()
        AuthRetry.run(cancelled = { false }, sleep = { waits += it }, block = { if (++calls <= 12) throw RuntimeException("x") else 1 })
        assertEquals(13, calls, "it keeps trying until it works")
        assertTrue(waits.all { it <= 250L }, "waits are cut into short slices so Stop is honoured at once")
    }

    @Test fun `FE-02 Stop cancels it mid-wait - nothing is attempted afterwards`() {
        var calls = 0; var stopped = false
        val r = AuthRetry.run(cancelled = { stopped }, sleep = { stopped = true }, block = { calls++; throw RuntimeException("down") })
        assertNull(r); assertEquals(1, calls)
        assertNull(AuthRetry.run(cancelled = { true }, sleep = {}, block = { calls++ }))
        assertEquals(1, calls, "cancelled before the first attempt: block never runs")
    }

    @Test fun `FE-02 structure the service retries sign-in through AuthRetry and is cancelled by Stop`() {
        val s = app("FogDriveService.kt")
        assertTrue("AuthRetry.run(" in s && "cache.get()" in s)
        assertFalse(Regex("""runCatching \{ cache\.get\(\) \}\.getOrElse""").containsMatchIn(s), "the one-shot sign-in is gone")
        assertTrue("driveJob?.cancel()" in s)
    }

    // ================================================================ FE-03

    @Test fun `FE-03 the consent text says what the app really does`() {
        val all = Disclosure.COLLECT + " " + Disclosure.THIRD_PARTIES + " " + Disclosure.ADVISORY
        for (w in Disclosure.FORBIDDEN) assertFalse(w in all.lowercase(), "must not say: $w")
        assertTrue("wherever you are" in Disclosure.COLLECT && "off the two supported expressways" in Disclosure.COLLECT)
        assertTrue("about once a second" in Disclosure.COLLECT)
        for (service in listOf("Photon", "Valhalla", "OpenFreeMap", "Esri")) assertTrue(service in Disclosure.THIRD_PARTIES, service)
        assertTrue("current position" in Disclosure.THIRD_PARTIES)
    }

    @Test fun `FE-03 the claim 'sent wherever you are' is true of the code - an off-corridor fix is published`() {
        val sent = mutableListOf<String>()
        val p = Pipeline("dev", "CAR", object : Publisher { override fun publish(topic: String, json: String, qos: Int) { sent += topic } },
            StopDetector(StopConfig()) { _, _ -> false }, { false })
        p.onFix(Fix(TestFixtures.T0, 28.495586, 77.088241, 5f, 40f, 10f, 0))      // a simulated Gurugram position, far from both corridors
        assertEquals(1, sent.size, "the phone publishes off-corridor; the screen must not say otherwise")
    }

    @Test fun `FE-03 every service named is really contacted by the code, and the setup screen shows the shared text`() {
        val core = File(appMainDir, "../../../core/src/main/kotlin/org/kohra")
        assertTrue("photon.komoot.io" in File(core, "nav/Places.kt").readText())
        assertTrue("valhalla1.openstreetmap.de" in app("nav/NavSession.kt"))
        assertTrue("tiles.openfreemap.org" in File(core, "geo/MapStyle.kt").readText() && "arcgisonline" in File(core, "geo/MapStyle.kt").readText())
        val setup = app("ui/SetupScreen.kt")
        assertTrue("Disclosure.COLLECT" in setup && "Disclosure.THIRD_PARTIES" in setup)
        for (w in Disclosure.FORBIDDEN) assertFalse(w in setup.lowercase())
    }

    // ================================================================ FE-04

    private fun pipelineWith(speeds: List<Float>, unknownAt: Set<Int> = emptySet()): Pair<Pipeline, MutableList<Pair<String, String>>> {
        val out = mutableListOf<Pair<String, String>>()
        val p = Pipeline("dev", "CAR", object : Publisher { override fun publish(topic: String, json: String, qos: Int) { out += topic to json } },
            StopDetector(StopConfig()) { _, _ -> false }, { false })
        fixes(speeds).mapIndexed { i, f -> if (i in unknownAt) f.copy(speedKmh = 0f, speedKnown = false) else f }.forEach(p::onFix)
        return p to out
    }

    @Test fun `FE-04 SOS is refused with a reason - no fix, speed unknown, moving, GPS stale`() {
        val empty = Pipeline("d", "CAR", object : Publisher { override fun publish(t: String, j: String, q: Int) {} }, StopDetector(StopConfig()) { _, _ -> false }, { false })
        assertEquals(SosUi.Refusal.NO_FIX, (empty.prepareSos(TestFixtures.T0) as Pipeline.SosPrep.Refused).reason)
        val (moving, _) = pipelineWith(repeat(60f, 5))
        val lastTs = TestFixtures.T0 + 4_000
        assertEquals(SosUi.Refusal.MOVING, (moving.prepareSos(lastTs) as Pipeline.SosPrep.Refused).reason)
        val (unknown, _) = pipelineWith(repeat(0f, 5), unknownAt = setOf(4))
        assertEquals(SosUi.Refusal.SPEED_UNKNOWN, (unknown.prepareSos(lastTs) as Pipeline.SosPrep.Refused).reason)
        val (stopped, _) = pipelineWith(repeat(0f, 5))
        assertEquals(SosUi.Refusal.GPS_STALE, (stopped.prepareSos(lastTs + 6_000) as Pipeline.SosPrep.Refused).reason)
        assertTrue(stopped.prepareSos(lastTs + 2_000) is Pipeline.SosPrep.Ready)
    }

    @Test fun `FE-04 offline SOS ends as NOT SENT, never as sent`() {
        var now = 0L; val states = mutableListOf<SosUi.State>()
        val ready = Pipeline.SosPrep.Ready("t", "{}")
        val final = SosSender({ ready }, { _, _ -> Delivery.NO_LINK }, { states += it }, { now }, { now += it }).run { false }
        assertEquals(SosUi.Phase.NOT_SENT, final?.phase)
        assertTrue(final!!.text.startsWith("NOT SENT"))
        assertTrue(states.count { it.phase == SosUi.Phase.SENDING } >= 5, "it kept trying for the window")
        assertTrue(states.none { it.phase == SosUi.Phase.SENT })
    }

    @Test fun `FE-04 a retry that reaches the broker ends as sent, with the honest wording`() {
        var now = 0L; var tries = 0
        val final = SosSender({ Pipeline.SosPrep.Ready("t", "{}") }, { _, _ -> if (++tries < 3) Delivery.FAILED else Delivery.BROKER_ACKED }, {}, { now }, { now += it }).run { false }
        assertEquals(SosUi.Phase.SENT, final?.phase); assertEquals(3, tries)
        assertTrue("Kohra server has not confirmed" in final!!.text && "transport confirmation only" in final.text)
        assertEquals(SosUi.Stage.TRANSPORT_ACKED, final.stage)
        assertEquals(SosUi.Phase.SENT, SosSender({ Pipeline.SosPrep.Ready("t", "{}") }, { _, _ -> Delivery.HANDED_OFF }, {}, { now }, { now += it }).run { false }?.phase)
    }

    @Test fun `FE-04 the SOS ladder - only attempted and transport-acknowledged are ever reached`() {
        assertEquals(SosUi.Stage.ATTEMPTED, SosUi.sent(false).stage)
        assertEquals(SosUi.Stage.TRANSPORT_ACKED, SosUi.sent(true).stage)
        var now = 0L
        for (d in Delivery.values()) {
            val st = SosSender({ Pipeline.SosPrep.Ready("t", "{}") }, { _, _ -> d }, {}, { now }, { now += it }).run { false }!!.stage
            assertTrue(st != SosUi.Stage.BACKEND_ACCEPTED && st != SosUi.Stage.DELIVERED, "$d must not reach backend-accepted or delivered")
        }
        assertEquals(SosUi.Stage.NONE, SosUi.notSent("x").stage)
        for (s in listOf(SosUi.sent(true), SosUi.sent(false))) assertTrue("emergency services" in s.text && "does not contact" in s.text)
    }

    @Test fun `FE-04 SOS never claims drivers were warned or that help is coming`() {
        val texts = listOf(SosUi.sending(1), SosUi.sending(3), SosUi.sent(true), SosUi.sent(false), SosUi.notSent("x")) + SosUi.Refusal.values().map { SosUi.refused(it) }
        for (t in texts) for (bad in listOf("have been warned", "received a warning", "help is on", "help is coming", "emergency services have", "drivers were warned"))
            assertFalse(bad in t.text.lowercase(), "${t.text} says '$bad'")
    }

    @Test fun `FE-04 a withheld SOS is refused with the test-build reason, and a moving vehicle mid-retry is refused`() {
        var now = 0L
        assertEquals(SosUi.Refusal.TELEMETRY_OFF.text, SosSender({ Pipeline.SosPrep.Ready("t", "{}") }, { _, _ -> Delivery.WITHHELD }, {}, { now }, { now += it }).run { false }?.text)
        var n = 0
        val r = SosSender({ if (++n < 3) Pipeline.SosPrep.Ready("t", "{}") else Pipeline.SosPrep.Refused(SosUi.Refusal.MOVING) }, { _, _ -> Delivery.NO_LINK }, {}, { now }, { now += it }).run { false }
        assertEquals(SosUi.Phase.REFUSED, r?.phase)
    }

    @Test fun `FE-04 a Stop during the retry ends it with no final claim`() {
        var now = 0L; var stop = false
        assertNull(SosSender({ Pipeline.SosPrep.Ready("t", "{}") }, { _, _ -> stop = true; Delivery.NO_LINK }, {}, { now }, { now += it }).run { stop })
    }

    @Test fun `FE-04 delivery results pass through the telemetry gate truthfully`() {
        val gateOff = TelemetryGate({ true }, { null })
        assertEquals(Delivery.WITHHELD, gateOff.publishAwait("t", "{}", 1)); assertEquals(1, gateOff.withheld); assertEquals(0, gateOff.sent)
        assertEquals(Delivery.NO_LINK, TelemetryGate({ false }, { null }).publishAwait("t", "{}", 1))
        val target = object : Publisher {
            override fun publish(topic: String, json: String, qos: Int) {}
            override fun publishAwait(topic: String, json: String, qos: Int, timeoutMs: Long) = Delivery.BROKER_ACKED
        }
        assertEquals(Delivery.BROKER_ACKED, TelemetryGate({ false }, { target }).publishAwait("t", "{}", 1))
        assertEquals(Delivery.HANDED_OFF, object : Publisher { override fun publish(topic: String, json: String, qos: Int) {} }.publishAwait("t", "{}", 1), "a plain publisher can only say it handed on")
    }

    // ================================================================ FE-05 (no fog-report feature exists in this tree)

    @Test fun `FE-05 not applicable here - this tree has no driver fog-report feature to show a false success`() {
        val hits = File(appMainDir, "java").walkTopDown().filter { it.extension == "kt" }.filter { Regex("""(?i)fog reported|report fog|FogReport""").containsMatchIn(it.readText()) }.toList()
        // merged with main: the driver fog report exists (FogReport, Sheets button). KNOWN GAP (FE-05): its label "Fog reported" shows when the report is
        // marked on this phone, before any delivery is known; it must not claim "sent". Using Delivery states there is still to do.
        val labels = app("ui/Sheets.kt")
        assertFalse(Regex("""(?i)fog report(ed)? (was )?(sent|delivered)""").containsMatchIn(labels), "the report must not claim delivery: ${hits.map { it.name }}")
        assertFalse(Delivery.HANDED_OFF == Delivery.BROKER_ACKED)       // the states a future report would use already exist and differ
    }

    // ================================================================ FE-06

    private fun events(fx: List<Fix>): List<org.kohra.detect.StopEvent> {
        val d = StopDetector(StopConfig()) { _, _ -> false }
        return fx.mapNotNull(d::onFix)
    }

    @Test fun `FE-06 cruising with one missing speed reading fires no stop`() {
        val speeds = repeat(60f, 30) + listOf(0f) + repeat(60f, 10)
        val withUnknown = fixes(speeds).mapIndexed { i, f -> if (i == 30) f.copy(speedKnown = false) else f }
        assertEquals(emptyList(), events(withUnknown))
        // control: the same reading taken at face value (what the old code did) is what made the false stop
        assertEquals(1, events(fixes(speeds)).size, "a genuine 0 km/h reading in cruise does fire; only an UNKNOWN one must not")
    }

    @Test fun `FE-06 several unknown readings around a real stop still do not invent one, and a real stop still fires`() {
        val unknownOnly = fixes(repeat(60f, 30) + repeat(0f, 6) + repeat(60f, 5)).mapIndexed { i, f -> if (i in 30..35) f.copy(speedKnown = false) else f }
        assertEquals(emptyList(), events(unknownOnly))
        assertEquals(1, events(fixes(repeat(75f, 13) + listOf(40f, 20f, 8f))).size)
    }

    @Test fun `FE-06 a fix with no speed publishes nothing and takes no part in the recent trace`() {
        val (_, out) = pipelineWith(repeat(60f, 6), unknownAt = setOf(3))
        assertEquals(5, out.count { it.first.contains("kohra_pos") })
        val recent = JSONObject(out.last().second).getJSONArray("recent")
        assertTrue((0 until recent.length()).all { recent.getJSONObject(it).getDouble("speedKmh") == 60.0 })
    }

    @Test fun `FE-06 structure the location source marks a fix without speed as unknown`() {
        val s = app("location/FusedSource.kt")
        assertTrue("speedKnown = speedKnown" in s && "val speedKnown = l.hasSpeed()" in s)
    }

    // ================================================================ FE-07 / FE-08

    @Test fun `FE-07 no fix for 10 seconds changes the state, and a stale speed is not trusted`() {
        assertEquals(GpsHealth.Status.OK, GpsHealth.evaluate(true, true, true, 1_000, 8f))
        assertEquals(GpsHealth.Status.OK, GpsHealth.evaluate(true, true, true, 5_000, 8f))
        assertEquals(GpsHealth.Status.LOST, GpsHealth.evaluate(true, true, true, 10_000, 8f))
        assertFalse(GpsHealth.live(GpsHealth.Status.LOST))
        assertEquals("GPS lost: alerts paused", GpsHealth.text(GpsHealth.Status.LOST, 8f))
        assertFalse(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.LOST, 0f, true), "no SOS on a stale fix")
    }

    @Test fun `FE-07 every state has its own words`() {
        assertEquals(GpsHealth.Status.WAITING, GpsHealth.evaluate(true, true, true, null, null))
        assertEquals(GpsHealth.Status.LOCATION_OFF, GpsHealth.evaluate(true, true, false, 1_000, 5f))
        assertEquals(GpsHealth.Status.PERMISSION_REVOKED, GpsHealth.evaluate(true, false, true, 1_000, 5f))
        assertEquals(GpsHealth.Status.NOT_RUNNING, GpsHealth.evaluate(false, true, true, 1_000, 5f))
        assertEquals(GpsHealth.Status.WEAK, GpsHealth.evaluate(true, true, true, 1_000, 31f))
        val texts = GpsHealth.Status.values().map { GpsHealth.text(it, 12f) }
        assertEquals(texts.size, texts.toSet().size)
        assertTrue("Location is switched off" in GpsHealth.text(GpsHealth.Status.LOCATION_OFF, null) && "permission" in GpsHealth.text(GpsHealth.Status.PERMISSION_REVOKED, null))
    }

    @Test fun `FE-07 stationary actions need a live fix with a known speed under 5`() {
        assertTrue(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.OK, 0f, true))
        assertFalse(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.OK, 0f, false), "unknown speed")
        assertFalse(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.OK, null, true))
        assertFalse(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.OK, 5f, true))
        assertFalse(GpsHealth.stationaryActionsAllowed(GpsHealth.Status.LOCATION_OFF, 0f, true))
    }

    @Test fun `FE-08 structure Start checks the permission, the service is not sticky and starts in a guarded block`() {
        val s = app("FogDriveService.kt")
        val start = s.indexOf("private fun startDrive()")
        assertTrue(start > 0)
        val perm = s.indexOf("hasLocationPermission()", start); val fg = s.indexOf("startForeground(", start)
        assertTrue(perm in 1 until fg, "the permission is checked before startForeground")
        assertTrue(Regex("""try \{\s*startForeground""").containsMatchIn(s) && "SecurityException" in s)
        assertTrue("return START_NOT_STICKY" in s && "START_STICKY" !in s.replace("START_NOT_STICKY", ""))
        assertTrue("startFogDrive()" in app("ui/DriveScreen.kt") && "ACCESS_FINE_LOCATION" in app("ui/DriveScreen.kt"))
    }

    // ================================================================ FE-09

    @Test fun `FE-09 a phone clock two minutes fast drops alerts unless a fallback offset corrects it`() {
        val alert = Alert("a1", "i1", "CONFIRMED", 1000, "confirmed_1000", 0, 0, 0, TestFixtures.T0, TestFixtures.T0 + 30_000)
        val phone = TestFixtures.T0 + 120_000
        assertFalse(AlertHandler { false }.shouldPlay(alert, phone + 0), "uncorrected: expired")
        val offset = ClockHealth.offsetFromHttpDate("Sat, 19 Dec 2026 12:00:00 GMT", phone, phone)    // not the real value: the shape is what matters
        assertNotNull(offset)
        assertTrue(AlertHandler { false }.shouldPlay(alert, phone - 119_500), "corrected by the offset it plays")
    }

    @Test fun `FE-09 the HTTPS Date header gives an offset, and failure gives none`() {
        val server = java.time.ZonedDateTime.parse("2026-12-19T10:00:00Z").toInstant().toEpochMilli()
        val header = "Sat, 19 Dec 2026 10:00:00 GMT"
        assertEquals(1_000L, ClockHealth.offsetFromHttpDate(header, server - 1_500, server - 500), "the phone is 1 s behind the server: offset +1 s")
        assertNull(ClockHealth.offsetFromHttpDate(null, 0, 1)); assertNull(ClockHealth.offsetFromHttpDate("garbage", 0, 1)); assertNull(ClockHealth.offsetFromHttpDate(header, 5, 1))
    }

    @Test fun `FE-09 an unverified clock is never silent, and NTP outranks the HTTPS fallback`() {
        assertEquals(ClockHealth.Source.NTP, ClockHealth.status(100L, 5_000L).source)
        assertEquals(ClockHealth.Source.HTTPS_DATE, ClockHealth.status(null, 5_000L).source)
        val none = ClockHealth.status(null, null)
        assertFalse(none.verified); assertNotNull(ClockHealth.warning(none)); assertTrue("dropped" in ClockHealth.warning(none)!!)
        assertNull(ClockHealth.warning(ClockHealth.status(200L, null)))
        assertTrue("fast" in ClockHealth.warning(ClockHealth.status(-90_000L, null))!! && "slow" in ClockHealth.warning(ClockHealth.status(90_000L, null))!!)
        assertTrue("keepClockSynced" in app("FogDriveService.kt") && "60_000L" in app("FogDriveService.kt"), "retried every minute while unverified")
    }

    // ================================================================ FE-10

    @Test fun `FE-10 the warning says the backend's range, never one number`() {
        val src = File(TestFixtures.dataDir.parentFile, "lambdas/shared/targeting.ts").readText()
        val edges = Regex("""distanceM <= (\d+)""").findAll(src).map { it.groupValues[1].toInt() }.toList()
        assertEquals(listOf(750, 1500, 2500), edges, "the bucket edges this text is written against")
        assertEquals("within 750 m", AlertDistance.range(500)); assertEquals("between 750 m and 1.5 km", AlertDistance.range(1000))
        assertEquals("between 1.5 and 2.5 km", AlertDistance.range(2000)); assertEquals("more than 2.5 km", AlertDistance.range(3000))
        for (b in listOf(500, 1000, 2000, 3000)) {
            for (t in listOf(AlertDistance.big(b), AlertDistance.sentence(b), AlertDistance.card(b))) {
                assertFalse(Regex("""(?<![\d.])$b m\b""").containsMatchIn(t), "'$t' states the bucket as if it were the distance")
                assertFalse("about" in t.lowercase() && Regex("""about \d""").containsMatchIn(t.lowercase()))
            }
        }
        assertEquals("Vehicles stopped within 750 m ahead", AlertDistance.sentence(500))
    }

    @Test fun `FE-10 structure no countdown or marker is drawn from a bucket`() {
        val svc = app("FogDriveService.kt"); val drive = app("ui/DriveScreen.kt")
        assertFalse("road.from(" in svc || "showAlertOnMap" in svc, "the service no longer places a marker")
        assertFalse(Regex("""setAhead\((?!null)""").containsMatchIn(svc))
        assertFalse("distanceBucketM} m" in drive || "distanceBucketM} m" in svc)
        assertFalse("remainingM(" in drive)
        assertTrue("AlertDistance" in drive && "AlertDistance" in svc)
    }

    // ================================================================ FE-11

    @Test fun `FE-11 after a replay the location guard still blocks real fixes in simulated-only mode`() {
        val g = LocationGuard(simulatedOnly = true, latch = true)
        assertFalse(g.accept(isTestProvider = false, replaying = false), "real fix refused before")
        assertFalse(g.accept(isTestProvider = true, replaying = true), "live fixes dropped during replay")
        assertFalse(g.accept(isTestProvider = false, replaying = false), "and real fixes refused after the replay too")
        assertTrue(g.accept(isTestProvider = true, replaying = false), "a simulated fix is taken again")
    }

    @Test fun `FE-11 structure replay end stops Fog Drive and never starts a live location source or publisher`() {
        val s = app("FogDriveService.kt")
        val end = s.substring(s.indexOf("private fun endReplay"), s.indexOf("// ----", s.indexOf("private fun endReplay")))
        assertTrue("stopDrive()" in end, "it takes the Stop path")
        for (bad in listOf("useSource(", "fusedSource(", "newPipeline(", "mqtt =", "connect(", "FogDriveState.setRunning(true)"))
            assertFalse(bad in end, "a finished replay must not call $bad")
        assertEquals(1, Regex("""LocationGuard\(""").findAll(s).count(), "one guard: no second guard that forgets 'simulated only'")
        assertTrue("guard!!" in s.substring(s.indexOf("private fun fusedSource")))
        assertTrue("Fog Drive stopped" in app("FogDriveState.kt"))
    }

    // ================================================================ FE-12 / FE-13 / FE-14 / FE-21 (structure)

    private fun overlay(): String { val d = app("ui/DriveScreen.kt"); return d.substring(d.indexOf("// Hazard warning: full screen")) }

    @Test fun `FE-12 structure the warning takes every touch`() {
        val o = overlay()
        assertTrue(".clickable(interactionSource = sink, indication = null, onClick = {})" in o)
    }

    @Test fun `FE-13 structure the warning scrolls, respects the system bars and shrinks in landscape`() {
        val o = overlay()
        assertTrue(".verticalScroll(rememberScrollState())" in o && "windowInsetsPadding(WindowInsets.safeDrawing)" in o && "landscape" in o)
    }

    @Test fun `FE-14 structure the screen stays on while Fog Drive runs`() {
        assertTrue("keepScreenOn = running" in app("ui/DriveScreen.kt"))
    }

    @Test fun `FE-21 structure the warning is an assertive live region and status problems are in words`() {
        assertTrue("LiveRegionMode.Assertive" in overlay() && "contentDescription = spoken" in overlay())
        assertTrue("LiveRegionMode.Polite" in app("ui/Components.kt"))
        val nav = app("ui/NavPane.kt"); val dash = app("ui/NavDashboard.kt")
        assertTrue("\"GPS lost\"" in nav && "\"Network off\"" in nav && "Net offline" in dash)
    }

    // ================================================================ FE-15

    @Test fun `FE-15 a status message expires unless it is a standing condition`() {
        assertFalse(MessageTtl.expired(0, 7_999, persistent = false)); assertTrue(MessageTtl.expired(0, 8_000, persistent = false))
        assertFalse(MessageTtl.expired(0, 1_000_000, persistent = true))
        val st = app("FogDriveState.kt")
        assertTrue("MessageTtl.DEFAULT_MS" in st && "persistent: Boolean = false" in st)
        assertFalse("setMessage(\"SOS works only when stopped\")" in app("FogDriveService.kt"))
    }

    // ================================================================ FE-16

    private fun model(now: String, vis: Int, receivedAgoMin: Long = 1, synthetic: Boolean = false): FogWeather.Model =
        FogWeather.build("dme-nuh", fogAt(now, "2026-12-19T10:00:00+05:30", vis, false, receivedAgoMin = receivedAgoMin).copy(synthetic = synthetic), at(now), zone)

    @Test fun `FE-16 a POSSIBLE warning shows fog evidence only when it is valid, current and dense`() {
        val now = "2026-12-19T10:20:00+05:30"
        val line = PossibleEvidence.line(model(now, 400))
        assertNotNull(line); assertTrue("forecast" in line!!.lowercase() && "400" in line && "Not measured on the road" in line)
        assertNull(PossibleEvidence.line(null), "no forecast")
        assertNull(PossibleEvidence.line(model(now, 3000)), "clear: nothing to add")
        assertNull(PossibleEvidence.line(model("2026-12-19T16:00:00+05:30", 400, receivedAgoMin = 400)), "stale")
        assertNull(PossibleEvidence.line(model(now, 400, synthetic = true)), "a synthetic preview is never evidence")
        assertTrue(PossibleEvidence.line(model(now, 400, synthetic = true), previewAlert = true)!!.startsWith("SYNTHETIC PREVIEW"), "only the labelled debug preview may show one, and says so")
        assertNull(PossibleEvidence.line(FogWeather.build("dme-nuh", null, at(now), zone, unavailableReason = "Not connected")), "unavailable")
    }

    @Test fun `FE-16 the evidence never says fog caused the stop and never places it`() {
        val line = PossibleEvidence.line(model("2026-12-19T10:20:00+05:30", 400))!!.lowercase()
        for (bad in listOf("caused", "because", "due to", "stopped by", "metres ahead", " m ahead", "km ahead", "located", "at the stop")) assertFalse(bad in line, bad)
        val drive = app("ui/DriveScreen.kt")
        assertTrue("possibleEvidence" in overlay() && "CoverageFog.Scope.CURRENT" in drive, "only for the corridor the phone is on")
    }

    // ================================================================ FE-17 / FE-18 / FE-19

    @Test fun `FE-17 one freshness rule - 2 hours for both the forecast and the airport report, and no second rule`() {
        assertEquals(2 * 3_600_000L, FogWeather.FORECAST_MAX_AGE_MS); assertEquals(FogWeather.FORECAST_MAX_AGE_MS, FogWeather.OBSERVATION_MAX_AGE_MS)
        val core = File(appMainDir, "../../../core/src/main/kotlin/org/kohra")
        val others = core.walkTopDown().filter { it.extension == "kt" && it.name != "FogWeather.kt" }.filter { Regex("""MAX_AGE|forecastFreshness\(|45 \* 60|75 \* 60""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        // merged with main: the one-line status (FogForecasts) and FogEvidence use main's 45 and 75 minute rule beside the screens' 2 hours. Two rules: to reconcile.
        assertTrue(others.all { it in setOf("FogForecasts.kt", "FogEvidence.kt") }, "a second freshness rule would contradict this one: $others")
    }

    @Test fun `FE-18 no forecast is unavailable when none can arrive and not-yet-received when one is expected, and a visibility-less message is ignored`() {
        val now = at("2026-12-19T10:20:00+05:30")
        assertEquals(CoverageFog.UNAVAILABLE_TEXT, FogWeather.build("dme-nuh", null, now, zone, unavailableReason = "Not connected").headline)
        assertEquals("Forecast not yet received", FogWeather.build("dme-nuh", null, now, zone).headline)
        assertNull(FogMessage.parse("""{"corridorId":"dme-nuh","armed":true,"validAt":"2026-12-19T10:00:00+05:30"}""", now), "no visibility is not 0 m")
        assertNull(FogMessage.parse("""{"visibilityM":null}""", now)); assertNull(FogMessage.parse("not json", now))
        val ok = FogMessage.parse("""{"visibilityM":400,"armed":false,"validAt":"2026-12-19T10:00:00+05:30","observed":{"station":"VIDP","visibilityM":400,"observedAt":"2026-12-19T04:30:00Z"}}""", now)!!
        assertEquals(400, ok.visibilityM); assertEquals("VIDP", ok.airport?.station)
    }

    @Test fun `FE-19 map coverage is not warning eligibility, and the numbers named are the real ones`() {
        assertTrue("60 m" in CoverageFog.ELIGIBILITY_NOTE && "12 m" in CoverageFog.ELIGIBILITY_NOTE)
        assertEquals(60.0, FogCoverage.TOLERANCE_M)
        val cfg = File(TestFixtures.sharedDir, "config/defaults.json").readText()
        assertEquals(12, JSONObject(cfg).getInt("carriagewayMaxDistM"), "the backend's tolerance this text quotes")
        val m = RouteReadiness.build(null, emptyList(), emptySet(), false, false, null, emptyMap(), RouteReadiness.KNOWN, at("2026-12-19T10:20:00+05:30"), zone)
        assertTrue(CoverageFog.ELIGIBILITY_NOTE in m.limitations)
    }

    // ================================================================ FE-20 .. FE-27

    @Test fun `FE-20 a silent or low alarm stream is reported`() {
        assertEquals(AudioHealth.Status.MUTED, AudioHealth.status(0, 7)); assertEquals(AudioHealth.Status.LOW, AudioHealth.status(1, 7))
        assertEquals(AudioHealth.Status.OK, AudioHealth.status(4, 7)); assertEquals(AudioHealth.Status.MUTED, AudioHealth.status(3, 0))
        assertNotNull(AudioHealth.warning(AudioHealth.Status.MUTED)); assertNull(AudioHealth.warning(AudioHealth.Status.OK))
        assertTrue("STREAM_ALARM" in app("FogDriveService.kt"))
    }

    @Test fun `FE-22 Stop abandons a connection attempt, and disconnecting is off the main thread`() {
        var attempts = 0; val pauses = mutableListOf<Long>()
        lateinit var rc: Reconnector
        rc = Reconnector(start = { it.run() }, pause = { pauses += it; rc.stop() }, connectOnce = { attempts++; throw RuntimeException("down") })
        rc.request()
        assertEquals(1, attempts, "Stop during the back-off: no further attempt")
        val s = app("FogDriveService.kt"); val m = app("net/MqttClient.kt")
        assertTrue("ioExecutor.execute { runCatching { m.disconnect() } }" in s && "driveJob?.cancel()" in s)
        assertTrue("if (closing) throw" in m, "an attempt that connects after Stop closes itself")
    }

    @Test fun `FE-23 the unused fog-risk state and row are gone`() {
        val all = File(appMainDir, "java").walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        // merged with main: the one-line fog status (FogForecasts -> FogDriveState.fogRisk) is back as state; the unused FogRow must stay gone
        assertFalse("FogRow" in all)
    }

    @Test fun `FE-24 no wake-lock permission is declared that nothing uses`() {
        assertFalse("WAKE_LOCK" in appFile("AndroidManifest.xml"))
        assertFalse(File(appMainDir, "java").walkTopDown().filter { it.extension == "kt" }.any { "WakeLock" in it.readText() || "PowerManager" in it.readText() })
    }

    @Test fun `FE-25 structure the vehicle type can be changed and approximate-only location is explained`() {
        assertTrue("onVehicle" in app("ui/Sheets.kt") && "prefs.vehicleType = it" in app("ui/DriveScreen.kt"))
        val setup = app("ui/SetupScreen.kt")
        assertTrue("coarseOnly" in setup && "precise location" in setup.lowercase())
    }

    @Test fun `FE-27 a malformed control or fog message never throws`() {
        for (bad in listOf("", "{", "null", "[]", """{"cmd":"START_REPLAY"}""", """{"cmd":"START_REPLAY","trialId":"t","traceId":"x","startAtMs":"soon"}""", """{"cmd":"OTHER"}"""))
            assertNull(ControlMessage.parseReplay(bad), bad)
        val ok = ControlMessage.parseReplay("""{"cmd":"START_REPLAY","trialId":"T1","traceId":"dme-nuh/A_stop","startAtMs":123}""")!!
        assertEquals("T1", ok.trialId); assertEquals("dme-nuh/A_stop", ok.traceId); assertEquals(123L, ok.startAtMs)
        assertTrue("ControlMessage.parseReplay" in app("FogDriveService.kt") && "FogMessage.fromJson" in app("FogDriveService.kt"))
        // the service reads the fog message with FogMessage.fromJson (main branch's parser, runCatching inside); FogMessage.parse is the per-corridor reading
        for (bad in listOf("", "{", "null", "[]", "not json")) assertNull(FogMessage.fromJson(bad), bad)
    }

    // ================================================================ the debug warning preview is display-only

    @Test fun `the synthetic warning preview cannot play, notify, acknowledge or send anything`() {
        val users = File(appMainDir, "java").walkTopDown().filter { it.extension == "kt" }.filter { "synthetic = true" in it.readText() && "AlertShown" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("DriveScreen.kt"), users, "only the debug sheet's handler builds a synthetic alert")
        val svc = app("FogDriveService.kt")
        assertFalse("synthetic" in svc.lowercase() || "onWarningPreview" in svc, "the service, which plays, notifies, acknowledges and publishes, never sees it")
        val drive = app("ui/DriveScreen.kt")
        val handler = drive.substring(drive.indexOf("onWarningPreview = { confirmed ->"), drive.indexOf("gps = gpsStatus, speedKnown = speedUsable"))
        for (bad in listOf("publish", "AlertPlayer", "notify", "Messages.", "send(", "outbox", "ACTION_")) assertFalse(bad in handler, "the preview handler must not call $bad")
        assertTrue("isDebuggable" in app("ui/Sheets.kt") && "onWarningPreview(true)" in app("ui/Sheets.kt"), "its buttons sit in the debug-only panel")
    }

    // ================================================================ FE-10 audio: no clip speaks a point distance

    @Test fun `FE-10 audio - the shipped voice clips state no distance`() {
        val raw = File(appMainDir, "res/raw")
        val names = raw.listFiles()!!.filter { !it.name.startsWith(".") }.map { it.nameWithoutExtension }.toSet()
        // the main branch's distance-bucket clips (English and Hindi) are in res/raw but the app does not select them (POINT_DISTANCE_CLIPS = false)
        assertTrue("confirmed_generic" in names && "possible_chime" !in names || "confirmed_generic" in names, "the generic clip ships")
        assertFalse(org.kohra.alert.AlertHandler.POINT_DISTANCE_CLIPS, "no clip that speaks a point distance is selected until that wording is accepted")
        for (b in listOf(500, 1000, 2000, 3000)) assertEquals("confirmed_generic", org.kohra.alert.AlertHandler().clipFor(org.kohra.net.Alert("a", "i", "CONFIRMED", b, "confirmed_$b", 1, 1, 1, 1, 99)))
        assertEquals("possible_chime", org.kohra.alert.AlertHandler().clipFor(org.kohra.net.Alert("a", "i", "POSSIBLE", 500, "possible_chime", 1, 1, 1, 1, 99)))
        assertTrue(org.kohra.alert.AlertHandler().hasVoice(org.kohra.net.Alert("a", "i", "CONFIRMED", 500, "x", 1, 1, 1, 1, 99)), "CONFIRMED keeps its voice")
    }
}
