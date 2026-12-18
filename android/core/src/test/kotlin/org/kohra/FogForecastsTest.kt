package org.kohra

import org.kohra.net.FogForecasts
import kotlin.test.Test
import kotlin.test.assertEquals

class FogForecastsTest {
    @Test fun `shows the foggier road, whatever order the messages arrive in`() {
        val f = FogForecasts()
        assertEquals("Fog risk HIGH (Open-Meteo, 150 m)", f.update("dme-nuh", armed = true, visibilityM = 150))
        assertEquals("Fog risk HIGH (Open-Meteo, 150 m)", f.update("yew-mathura", armed = false, visibilityM = 7000))
    }

    @Test fun `a newer message for the same road replaces the old one`() {
        val f = FogForecasts()
        f.update("dme-nuh", armed = true, visibilityM = 150)
        assertEquals("Fog risk low (forecast 7240 m)", f.update("dme-nuh", armed = false, visibilityM = 7240))
    }

    @Test fun `an armed road outranks a lower number on a road that is not armed`() {
        val f = FogForecasts()
        f.update("yew-mathura", armed = false, visibilityM = 900)
        assertEquals("Fog risk HIGH (Open-Meteo, 950 m)", f.update("dme-nuh", armed = true, visibilityM = 950))
    }
}
