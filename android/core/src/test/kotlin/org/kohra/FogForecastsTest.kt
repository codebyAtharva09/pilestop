package org.kohra

import org.kohra.net.AirportReading
import org.kohra.net.FogForecasts
import kotlin.test.Test
import kotlin.test.assertEquals

class FogForecastsTest {
    @Test fun `shows the foggier road, whatever order the messages arrive in`() {
        val f = FogForecasts()
        assertEquals("Fog risk HIGH (forecast 150 m)", f.update("dme-nuh", armed = true, visibilityM = 150))
        assertEquals("Fog risk HIGH (forecast 150 m)", f.update("yew-mathura", armed = false, visibilityM = 7000))
    }

    @Test fun `a newer message for the same road replaces the old one`() {
        val f = FogForecasts()
        f.update("dme-nuh", armed = true, visibilityM = 150)
        assertEquals("Fog risk low (forecast 7240 m)", f.update("dme-nuh", armed = false, visibilityM = 7240))
    }

    @Test fun `an armed road outranks a lower number on a road that is not armed`() {
        val f = FogForecasts()
        f.update("yew-mathura", armed = false, visibilityM = 900)
        assertEquals("Fog risk HIGH (forecast 950 m)", f.update("dme-nuh", armed = true, visibilityM = 950))
    }

    @Test fun `fog seen by an airport is named, with the airport and what it measured`() {
        val f = FogForecasts()
        assertEquals("Fog risk HIGH: airport VIAG sees 600 m", f.update("yew-mathura", armed = true, visibilityM = 600, airport = AirportReading("VIAG", 600)))
    }

    @Test fun `clear at the airport says so instead of quoting the forecast`() {
        val f = FogForecasts()
        assertEquals("Fog risk low (airport VIAG sees 1800 m)", f.update("yew-mathura", armed = false, visibilityM = 1800, airport = AirportReading("VIAG", 1800)))
    }

    @Test fun `a forecast alarm with a clear airport is still called a forecast`() {
        val f = FogForecasts()
        assertEquals("Fog risk HIGH (forecast 300 m)", f.update("dme-nuh", armed = true, visibilityM = 300, airport = AirportReading("VIDP", 4000)))
    }
}

class FogFreshnessTest {
    private val now = java.time.OffsetDateTime.parse("2026-12-19T05:20:00+05:30").toInstant().toEpochMilli()
    private fun msg(armed: Boolean = false, forecast: Int? = 800, airport: AirportReading? = null, validAt: String? = "2026-12-19T05:00:00+05:30",
                    issuedAt: String? = "2026-12-19T05:15:00+05:30", unavailable: Boolean = false) =
        org.kohra.net.FogMessage(armed, unavailable, forecast, airport, validAt, issuedAt)

    @Test fun `a fresh forecast is shown`() {
        assertEquals("Fog risk HIGH (forecast 120 m)", FogForecasts().receive("dme-nuh", msg(armed = true, forecast = 120), now))
    }

    @Test fun `a fresh airport report is named and the forecast is kept apart`() {
        assertEquals("Fog risk HIGH: airport VIDP sees 600 m", FogForecasts().receive("dme-nuh", msg(armed = true, forecast = 8000, airport = AirportReading("VIDP", 600)), now))
    }

    @Test fun `no forecast and a clear airport says the forecast is missing, not that fog is low`() {
        assertEquals("Fog risk low (airport VIDP sees 3500 m; no forecast)", FogForecasts().receive("dme-nuh", msg(forecast = null, airport = AirportReading("VIDP", 3500)), now))
    }

    @Test fun `an UNAVAILABLE message is shown as unknown, never as low risk`() {
        val f = FogForecasts()
        f.receive("dme-nuh", msg(armed = true, forecast = 120), now)
        val line = f.receive("dme-nuh", msg(forecast = null, unavailable = true), now + 1000)!!
        assertEquals("Fog status unavailable: no forecast or airport report", line)
    }

    @Test fun `a retained message issued hours ago is stale on arrival`() {
        val line = FogForecasts().receive("dme-nuh", msg(armed = true, forecast = 120, validAt = "2026-12-19T01:00:00+05:30", issuedAt = "2026-12-19T01:10:00+05:30"), now)!!
        assertEquals("Fog data is out of date: check conditions yourself", line)
    }

    @Test fun `a message that stops being refreshed turns stale on its own`() {
        val f = FogForecasts()
        assertEquals("Fog risk HIGH (forecast 120 m)", f.receive("dme-nuh", msg(armed = true, forecast = 120), now))
        assertEquals("Fog risk HIGH (forecast 120 m)", f.text(now + 20 * 60_000))
        assertEquals("Fog data is out of date: check conditions yourself", f.text(now + 50 * 60_000))   // issuedAt (05:15) is then 55 minutes old, over the 45-minute limit
    }

    @Test fun `a malformed or missing timestamp is stale, never current`() {
        for (bad in listOf("yesterday", "", "2026-13-45T99:00:00+05:30")) {
            assertEquals("Fog data is out of date: check conditions yourself", FogForecasts().receive("dme-nuh", msg(armed = true, validAt = bad), now))
            assertEquals("Fog data is out of date: check conditions yourself", FogForecasts().receive("dme-nuh", msg(armed = true, issuedAt = bad), now))
        }
        assertEquals("Fog data is out of date: check conditions yourself", FogForecasts().receive("dme-nuh", msg(armed = true, validAt = null), now))
    }

    @Test fun `a message dated far in the future is not current either`() {
        assertEquals("Fog data is out of date: check conditions yourself", FogForecasts().receive("dme-nuh", msg(validAt = "2026-12-20T05:00:00+05:30", issuedAt = null), now))
    }

    @Test fun `recovery - fresh data after an unavailable run is shown again`() {
        val f = FogForecasts()
        f.receive("dme-nuh", msg(forecast = null, unavailable = true), now)
        assertEquals("Fog risk low (forecast 7000 m)", f.receive("dme-nuh", msg(forecast = 7000), now + 15 * 60_000 - 10 * 60_000))
    }

    @Test fun `a stale road does not hide a current one`() {
        val f = FogForecasts()
        f.receive("yew-mathura", msg(armed = true, forecast = 100, validAt = "2026-12-19T01:00:00+05:30", issuedAt = "2026-12-19T01:10:00+05:30"), now)
        assertEquals("Fog risk low (forecast 5000 m)", f.receive("dme-nuh", msg(forecast = 5000), now))
    }

    @Test fun `nothing received yet is null, which the screen shows as waiting`() {
        assertEquals(null, FogForecasts().text(now))
    }
}

class FogMessageCompatibilityTest {
    private val now = java.time.OffsetDateTime.parse("2026-12-19T05:20:00+05:30").toInstant().toEpochMilli()

    // exactly what the deployed 18 Dec stack publishes: no status, no forecastVisibilityM, no issuedAt
    private val oldFormatHigh = """{"corridorId":"dme-nuh","visibilityM":120,"armed":true,"source":"open-meteo","validAt":"%s"}"""
    private val oldFormatWithAirport = """{"corridorId":"yew-mathura","visibilityM":600,"armed":true,"source":"open-meteo","validAt":"%s","observed":{"station":"VIAG","visibilityM":600,"observedAt":"2026-12-18T23:30:00.000Z"}}"""

    private fun show(json: String, nowMs: Long = now) = FogForecasts().receive("dme-nuh", org.kohra.net.FogMessage.fromJson(json)!!, nowMs)

    @Test fun `an old-format message from this hour is still read and shown`() {
        assertEquals("Fog risk HIGH (forecast 120 m)", show(oldFormatHigh.format("2026-12-19T05:00:00+05:30")))
    }

    @Test fun `an old-format HIGH message from hours ago is stale, however well the new app can read it`() {
        for (validAt in listOf("2026-12-19T03:00:00+05:30", "2026-12-18T05:00:00+05:30", "2026-12-19T04:00:00+05:30")) {
            val line = show(oldFormatHigh.format(validAt), now + 40 * 60_000)           // 04:00 is then 100 minutes old
            assertEquals("Fog data is out of date: check conditions yourself", line, "validAt $validAt")
        }
    }

    @Test fun `an old-format message with an airport reading does not invent a forecast`() {
        val m = org.kohra.net.FogMessage.fromJson(oldFormatWithAirport.format("2026-12-19T05:00:00+05:30"))!!
        assertEquals(null, m.forecastVisibilityM)
        assertEquals("Fog risk HIGH: airport VIAG sees 600 m", show(oldFormatWithAirport.format("2026-12-19T05:00:00+05:30")))
    }

    @Test fun `the new format is read field by field`() {
        val m = org.kohra.net.FogMessage.fromJson("""{"corridorId":"dme-nuh","status":"OK","visibilityM":600,"forecastVisibilityM":8000,"armed":true,"source":"open-meteo","validAt":"2026-12-19T05:00:00+05:30","issuedAt":"2026-12-18T23:45:00.000Z","observed":{"station":"VIDP","visibilityM":600,"observedAt":"2026-12-18T23:30:00.000Z"}}""")!!
        assertEquals(8000, m.forecastVisibilityM)
        assertEquals(org.kohra.net.AirportReading("VIDP", 600), m.airport)
        assertEquals(false, m.unavailable)
        val u = org.kohra.net.FogMessage.fromJson("""{"corridorId":"dme-nuh","status":"UNAVAILABLE","visibilityM":null,"forecastVisibilityM":null,"armed":false,"source":"open-meteo","validAt":"2026-12-19T05:00:00+05:30","issuedAt":"2026-12-18T23:45:00.000Z"}""")!!
        assertEquals(true, u.unavailable)
        assertEquals(null, u.forecastVisibilityM)
    }

    @Test fun `text that is not JSON is ignored, not shown`() {
        assertEquals(null, org.kohra.net.FogMessage.fromJson("not json"))
        assertEquals(null, org.kohra.net.FogMessage.fromJson(""))
    }

    @Test fun `a healthy message published every 15 minutes never goes stale between runs, a message missing three runs does`() {
        val f = FogForecasts()
        val issued = java.time.OffsetDateTime.parse("2026-12-19T05:15:00+05:30")
        fun msg(at: java.time.OffsetDateTime) = org.kohra.net.FogMessage(armed = false, forecastVisibilityM = 5000, validAt = at.withMinute(0).withSecond(0).toString(), issuedAt = at.toString())
        var t = issued
        repeat(8) {                                                // two hours of runs, 05:15 to 07:00 style cadence
            val line = f.receive("dme-nuh", msg(t), t.toInstant().toEpochMilli())
            assertEquals("Fog risk low (forecast 5000 m)", line)
            assertEquals("Fog risk low (forecast 5000 m)", f.text(t.plusMinutes(14).toInstant().toEpochMilli()))   // just before the next run
            t = t.plusMinutes(15)
        }
        val last = t.minusMinutes(15)
        assertEquals("Fog data is out of date: check conditions yourself", f.text(last.plusMinutes(46).toInstant().toEpochMilli()))
    }
}
