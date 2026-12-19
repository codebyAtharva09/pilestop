package org.kohra

import org.kohra.detect.Exclusions
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.replay.ReplaySource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Runs the real stop detector over the repo's replay traces (data/traces): the phone side of tests I1, N1 and N4. */
class TraceRegressionTest {
    private fun events(corridor: String, trace: String): List<String> {
        val csv = File(TestFixtures.dataDir, "traces/$corridor/$trace.csv").readText()
        val ex = Exclusions.fromGeoJson(File(TestFixtures.dataDir, "corridors/$corridor.exclusions.geojson").readText())
        val det = StopDetector(StopConfig()) { la, lo -> ex.isExcluded(la, lo) }
        return ReplaySource(csv, { 0L }).fixesFrom(TestFixtures.T0).mapNotNull { det.onFix(it)?.rule }
    }

    @Test fun `A_stop fires exactly one DROP_4S`() = assertEquals(listOf("DROP_4S"), events("dme-nuh", "A_stop"))

    @Test fun `the synthetic second vehicle S1 stops once too`() = assertEquals(listOf("DROP_4S"), events("dme-nuh", "S1_second_stop"))

    @Test fun `N1 hard stop inside the toll plaza fires nothing (test N1)`() = assertEquals(emptyList(), events("dme-nuh", "N1_toll_stop"))

    @Test fun `N4 with 45 m GPS accuracy fires nothing (test N4)`() = assertEquals(emptyList(), events("dme-nuh", "N4_bad_gps"))

    @Test fun `vehicles that never stop fire nothing`() {
        for (t in listOf("B_approach", "B_far_possible", "N2_opposite", "N3_service_road", "N5_vehicle_ahead")) assertEquals(emptyList(), events("dme-nuh", t), t)
    }

    @Test fun `the second corridor's A_stop fires too`() = assertEquals(listOf("DROP_4S"), events("yew-mathura", "A_stop"))
}
