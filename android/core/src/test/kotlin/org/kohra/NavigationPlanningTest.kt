package org.kohra

import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.nav.Place
import org.kohra.nav.Places
import org.kohra.nav.RoutePrefs
import org.kohra.net.AirportReading
import org.kohra.net.CorridorFog
import org.kohra.ui.UiRules
import java.io.File
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Explore, route planning and navigation rules: what is searched, what is measured and what the screen says. */
class NavigationPlanningTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val dme = Corridors.lines(File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText())
    private val yew = Corridors.lines(File(TestFixtures.dataDir, "corridors/yew-mathura.geojson").readText())
    private val corridors = mapOf("dme-nuh" to dme, "yew-mathura" to yew)

    // ---- places

    @Test fun `nearby results are the closest ones, not the search's best text matches`() {
        val far = Place("Far", "x", 28.30, 77.0)
        val near = Place("Near", "x", 28.101, 77.0)
        val mid = Place("Mid", "x", 28.15, 77.0)
        assertEquals(listOf("Near", "Mid"), Places.nearest(listOf(far, mid, near), 28.1, 77.0, 2).map { it.name })
        assertTrue("limit=${Places.CANDIDATES}&" in Places.nearbyUrl(Places.Category.FUEL, 28.1, 77.0))
    }

    @Test fun `nearby search filters on the category tag inside a box around the centre`() {
        val url = Places.nearbyUrl(Places.Category.FUEL, 28.1, 77.0)
        assertTrue("osm_tag=amenity%3Afuel" in url, url)
        assertTrue("q=petrol" in url, url)
        assertTrue("bbox=76.75000,27.85000,77.25000,28.35000" in url, url)
        assertTrue(url.endsWith("&lat=28.10000&lon=77.00000"), url)
        assertEquals(
            listOf("amenity:fuel", "amenity:hospital", "highway:rest_area", "amenity:restaurant"),
            Places.Category.entries.map { it.tag },
        )
    }

    @Test fun `a dropped pin keeps its own position and takes its name from the address`() {
        val reverse = """{"features":[{"geometry":{"coordinates":[77.0265,28.4594]},"properties":{"name":"Sohna Road","locality":"Shivaji Nagar","county":"Gurgaon"}}]}"""
        val pin = Places.pin(28.45, 77.02, reverse)
        assertEquals("Sohna Road", pin.name)
        assertEquals(28.45, pin.lat)
        assertEquals(77.02, pin.lon)
        assertTrue(pin.detail.endsWith("28.45000, 77.02000"), pin.detail)
        assertEquals("Dropped pin", Places.pin(28.45, 77.02, null).name)
        assertEquals("Dropped pin", Places.pin(28.45, 77.02, "not json").name)
        assertTrue(Places.reverseUrl(28.45, 77.02).startsWith("https://photon.komoot.io/reverse?lat=28.45000&lon=77.02000"))
    }

    @Test fun `recent places put the newest first without duplicates and survive a round trip`() {
        val a = Place("Nuh", "Haryana", 28.1, 77.0)
        val b = Place("Sohna", "Haryana", 28.25, 77.06)
        var list = Places.remember(emptyList(), a)
        list = Places.remember(list, b)
        list = Places.remember(list, a.copy(detail = "updated"))
        assertEquals(listOf("Nuh", "Sohna"), list.map { it.name })
        assertEquals(list, Places.fromJson(Places.toJson(list)))
        assertEquals(Places.MAX_RECENT, (1..20).fold(emptyList<Place>()) { l, i -> Places.remember(l, Place("p$i", "", i.toDouble(), 0.0)) }.size)
        assertTrue(Places.fromJson(null).isEmpty())
        assertTrue(Places.fromJson("garbage").isEmpty())
    }

    // ---- route options

    @Test fun `route preferences become Valhalla costing options and ask for alternatives`() {
        val plain = RoutePrefs().valhallaOptions()
        assertEquals(RoutePrefs.ALTERNATES, plain["alternates"])
        assertEquals("kilometers", plain["units"])
        @Suppress("UNCHECKED_CAST")
        fun auto(o: Map<String, Any>) = (o["costing_options"] as Map<String, Any>)["auto"] as Map<String, Double>
        assertEquals(mapOf("use_tolls" to 0.5, "use_highways" to 1.0), auto(plain))
        assertEquals(mapOf("use_tolls" to 0.0, "use_highways" to 1.0), auto(RoutePrefs(avoidTolls = true).valhallaOptions()))
        assertEquals(mapOf("use_tolls" to 0.5, "use_highways" to 0.0), auto(RoutePrefs(avoidHighways = true).valhallaOptions()))
    }

    // ---- fog coverage, measured

    @Test fun `a route along the corridor is covered for about its own length`() {
        val north = dme.first().take(301)        // 300 vertices 10 m apart: about 3 km of the carriageway
        val got = FogCoverage.along(north, corridors)
        assertEquals("dme-nuh", got.single().corridorId)
        assertTrue(got.single().metres in 2_900.0..3_100.0, "${got.single().metres}")
    }

    @Test fun `a route far from both corridors is not covered at all`() {
        val delhi = listOf(RoadAhead.Point(28.61, 77.20), RoadAhead.Point(28.65, 77.25))
        assertTrue(FogCoverage.along(delhi, corridors).isEmpty())
        assertEquals(
            listOf("Outside monitored coverage: this route does not use a supported expressway."),
            UiRules.coverageLines(emptyList(), 8_000.0),
        )
    }

    @Test fun `a road crossing the corridor counts only the short stretch near it`() {
        val p = dme.first()[200]
        val cross = listOf(RoadAhead.Point(p.lat - 0.01, p.lon - 0.01), RoadAhead.Point(p.lat + 0.01, p.lon + 0.01))
        val m = FogCoverage.along(cross, corridors).sumOf { it.metres }
        assertTrue(m < 400, "$m")
        assertEquals(listOf("Outside monitored coverage: this route does not use a supported expressway."), UiRules.coverageLines(FogCoverage.along(cross, corridors).filter { it.metres > 100_000 }, 2_800.0))
    }

    @Test fun `a route beside an approximate corridor is reported as passing it, not as covered`() {
        val p = dme.first()[300]
        val beside = listOf(RoadAhead.Point(p.lat - 0.002, p.lon + 0.006), RoadAhead.Point(p.lat + 0.002, p.lon + 0.006))   // 440 m long, ~600 m east
        assertTrue(FogCoverage.along(beside, corridors).isEmpty())
        assertEquals(setOf("dme-nuh"), FogCoverage.passesNear(beside, corridors))
        val lines = UiRules.coverageLines(emptyList(), 440.0, setOf("dme-nuh"))
        assertTrue(lines.single().startsWith("Passes the Delhi–Mumbai Expressway near Nuh stretch"), lines.single())
        assertTrue(FogCoverage.passesNear(listOf(RoadAhead.Point(28.61, 77.20), RoadAhead.Point(28.65, 77.25)), corridors).isEmpty())
    }

    @Test fun `coverage lines name the expressway and the uncovered rest, never a percentage`() {
        val lines = UiRules.coverageLines(listOf(FogCoverage.Stretch("dme-nuh", 28_400.0)), 61_000.0)
        assertEquals("Fog warnings on 28.4 km of this route: Delhi–Mumbai Expressway near Nuh", lines[0])
        assertEquals("The other 32.6 km is outside monitored coverage.", lines[1])
        assertTrue(lines.none { "%" in it })
    }

    // ---- text

    @Test fun `durations distances and arrival read like a navigation app`() {
        assertEquals("Under 1 min", UiRules.durationText(20.0))
        assertEquals("45 min", UiRules.durationText(45 * 60.0))
        assertEquals("1 h 05 min", UiRules.durationText(65 * 60.0))
        assertEquals("850 m", UiRules.distanceText(848.0))
        assertEquals("30.7 km", UiRules.distanceText(30_700.0))
        assertEquals("142 km", UiRules.distanceText(141_600.0))
        val noonIst = 1_766_125_800_000L                     // 2025-12-19 12:00 IST
        assertEquals("13:05", UiRules.arrivalText(noonIst, 65 * 60.0, ist))
        assertEquals("12:09 tomorrow", UiRules.arrivalText(noonIst, (24 * 60 + 9) * 60.0, ist))
        assertEquals("12:00 in 2 days", UiRules.arrivalText(noonIst, 48 * 3600.0, ist))
    }

    @Test fun `route tags come from the routes' own numbers and only when there is a choice`() {
        assertEquals(listOf(listOf("Fastest"), listOf("Shortest"), emptyList()), UiRules.routeTags(listOf(3600.0, 4300.0, 4700.0), listOf(30_700.0, 29_300.0, 31_500.0)))
        assertEquals(listOf(listOf("Fastest", "Shortest"), emptyList()), UiRules.routeTags(listOf(100.0, 200.0), listOf(1.0, 2.0)))
        assertEquals(listOf(emptyList<String>()), UiRules.routeTags(listOf(100.0), listOf(1.0)))
    }

    @Test fun `via names the road the route spends most distance on`() {
        assertEquals("via NH 48", UiRules.viaText(listOf("Sohna Road" to 4_000.0, "NH 48" to 20_000.0, null to 50_000.0, "Sohna Road" to 3_000.0)))
        assertNull(UiRules.viaText(listOf(null to 1.0, "" to 2.0)))
    }

    @Test fun `fog risk says where its number comes from and how fresh it is`() {
        val now = 1_766_125_800_000L
        val fog = CorridorFog(true, 120, "2025-12-19T12:00:00+05:30", null, now - 12 * 60_000)
        assertEquals("Fog risk HIGH: forecast visibility 120 m", UiRules.fogRiskText(fog))
        assertEquals("Fog risk HIGH: airport VIDP sees 400 m", UiRules.fogRiskText(fog.copy(airport = AirportReading("VIDP", 400))))
        assertEquals("Fog risk low: forecast visibility 6580 m", UiRules.fogRiskText(fog.copy(armed = false, visibilityM = 6580)))
        assertTrue(UiRules.fogRiskText(null).startsWith("Forecast not yet received"))
        assertEquals("Forecast for 12:00 · received 12 min ago", UiRules.forecastFreshness(fog, now, ist))
        assertEquals("Forecast for 12:00 · received just now", UiRules.forecastFreshness(fog.copy(receivedAtMs = now), now, ist))
        assertEquals("Forecast for 12:00 · received 2 h ago", UiRules.forecastFreshness(fog.copy(receivedAtMs = now - 130 * 60_000), now, ist))
    }

    @Test fun `one jump in reported speed does not flip parked and moving`() {
        assertTrue(UiRules.parkedAfter(true, listOf(0f, 88f, 0f)))
        assertTrue(UiRules.parkedAfter(true, listOf(0f, 0f, 28f)))
        assertFalse(UiRules.parkedAfter(true, listOf(20f, 30f, 40f)))
        assertFalse(UiRules.parkedAfter(false, listOf(40f, 2f, 40f)))
        assertTrue(UiRules.parkedAfter(false, listOf(40f, 3f, 1f, 0f)))
        assertTrue(UiRules.parkedAfter(true, listOf(60f)))          // too few fixes: unchanged
    }

    @Test fun `search, route set-up and settings are offered only when parked`() {
        assertTrue(UiRules.parked(0f))
        assertTrue(UiRules.parked(4.9f))
        assertFalse(UiRules.parked(5f))
        assertFalse(UiRules.parked(60f))
        assertNull(UiRules.gpsLevel(null))
        assertEquals(UiRules.Level.GOOD, UiRules.gpsLevel(12f))
        assertEquals(UiRules.Level.CAUTION, UiRules.gpsLevel(45f))
    }

    // ---- map overlays for planning

    @Test fun `the picked route is drawn last and every route keeps its index for taps`() {
        val a = listOf(RoadAhead.Point(28.0, 77.0), RoadAhead.Point(28.1, 77.1))
        val b = listOf(RoadAhead.Point(28.0, 77.0), RoadAhead.Point(28.05, 77.2))
        val f = JSONObject(MapStyle.routes(listOf(a, b), 0)).getJSONArray("features")
        assertEquals(1, f.getJSONObject(0).getJSONObject("properties").getInt("i"))
        assertEquals(0, f.getJSONObject(1).getJSONObject("properties").getInt("i"))
        assertTrue(f.getJSONObject(1).getJSONObject("properties").getBoolean("sel"))
        assertEquals(77.0, f.getJSONObject(1).getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0).getDouble(0))
    }

    @Test fun `routes sit under the hazard, and pins are never hazard red`() {
        val ids = MapStyle.OVERLAY_LAYERS
        assertTrue(ids.indexOf("route") < ids.indexOf("ahead"))
        assertTrue(ids.indexOf("routes-alt") < ids.indexOf("route"))
        val style = JSONObject(MapStyle.json(false, File(TestFixtures.dataDir, "map/kohra-dark.json").readText()))
        val layers = style.getJSONArray("layers")
        val pins = (0 until layers.length()).map { layers.getJSONObject(it) }.single { it.getString("id") == "pins" }
        // pins are symbols, one image per kind (fuel, hospital, rest, food, destination ...), and none is hazard red
        assertEquals("symbol", pins.getString("type"))
        assertTrue(pins.getJSONObject("layout").getJSONArray("icon-image").toString().contains(MapStyle.ICON_PIN))
        assertFalse(MapStyle.HAZARD_RED in pins.toString() || MapStyle.HAZARD_DEEP in pins.toString())
    }

    @Test fun `every kind of place has its own pin, told apart from the others`() {
        val kinds = Places.Category.entries.map { it.pin }
        assertEquals(kinds.size, kinds.toSet().size, "one symbol per category")
        assertTrue(kinds.all { it in MapStyle.PIN_KINDS })
        assertTrue(MapStyle.PIN_DEST in MapStyle.PIN_KINDS)
    }
}

/** The compact navigation display (Phase 3B corrections): what the trip bar and the dashboard do for a long trip and for a moving vehicle. */
class NavCompactTest {
    private val zone = java.time.ZoneId.of("Asia/Kolkata")
    private val at = java.time.OffsetDateTime.parse("2026-12-19T12:18:00+05:30").toInstant().toEpochMilli()

    @Test fun `the trip bar's arrival stays short, however long the trip`() {
        assertEquals("13:45", UiRules.arrivalShort(at, 87 * 60.0, zone))
        assertEquals("03:00 +1", UiRules.arrivalShort(at, 14.7 * 3600, zone))
        assertEquals("12:18 +2", UiRules.arrivalShort(at, 48 * 3600.0, zone))
        for (h in listOf(0.2, 1.45, 9.0, 30.0, 70.0)) assertTrue(UiRules.arrivalShort(at, h * 3600, zone).length <= 8)
    }

    @Test fun `a long duration is still one short figure`() {
        assertEquals("1 h 27 min", UiRules.durationText(87 * 60.0))
        assertEquals("12 h 05 min", UiRules.durationText(725 * 60.0))
    }

    @Test fun `the dashboard is compact once the vehicle moves and full when it is parked`() {
        assertFalse(UiRules.navCompact(0f)); assertFalse(UiRules.navCompact(4.9f))
        assertTrue(UiRules.navCompact(5f)); assertTrue(UiRules.navCompact(90f))
    }

    @Test fun `the dashboard stays left of the route line on every phone width`() {
        for (w in listOf(320, 360, 392, 412, 480, 600)) {
            val d = UiRules.navDashboardWidthDp(w)
            assertTrue(d in 140..176)
            if (w >= 360) assertTrue(12 + d + 12 <= w / 2 + 0, "$w dp: dashboard ${d} dp must end before the middle ($w/2)")
        }
    }
}
