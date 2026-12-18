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
