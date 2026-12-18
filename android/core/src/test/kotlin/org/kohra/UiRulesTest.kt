package org.kohra

import org.kohra.ui.UiRules
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiRulesTest {
    private fun joined(brand: String) = UiRules.batteryStepsFor(brand).joinToString("\n")

    @Test fun `Xiaomi steps mention Autostart and No restrictions`() {
        assertTrue(joined("Xiaomi").contains("Autostart"))
        assertTrue(joined("Xiaomi").contains("No restrictions"))
    }

    @Test fun `samsung in any case mentions Unrestricted and Sleeping apps`() {
        for (b in listOf("samsung", "SAMSUNG", "Samsung")) {
            assertTrue(joined(b).contains("Unrestricted"), b)
            assertTrue(joined(b).contains("Sleeping apps"), b)
        }
    }

    @Test fun `Vivo Oppo and Realme have their own steps`() {
        for (b in listOf("vivo", "OPPO", "realme")) assertTrue(UiRules.batteryStepsFor(b).isNotEmpty(), b)
        assertTrue(joined("vivo") != joined("samsung"))
    }

    @Test fun `an unknown brand gets a generic list that is not empty`() {
        assertTrue(UiRules.batteryStepsFor("Nokia").isNotEmpty())
        assertTrue(UiRules.batteryStepsFor("").isNotEmpty())
    }

    @Test fun `SOS is enabled only under 5 km_h`() {
        assertTrue(UiRules.sosEnabled(4.9f))
        assertFalse(UiRules.sosEnabled(5.0f))
        assertFalse(UiRules.sosEnabled(80f))
        assertTrue(UiRules.sosEnabled(0f))
    }

    @Test fun `offline banner appears after 5 s without a connection`() {
        val now = 1_000_000L
        assertTrue(UiRules.offlineBanner(now - 5_001, now))
        assertFalse(UiRules.offlineBanner(now - 4_000, now))
        assertFalse(UiRules.offlineBanner(now - 5_000, now))
    }

    @Test fun `never connected counts as offline`() {
        assertTrue(UiRules.offlineBanner(null, 1_000_000L))
    }
}
