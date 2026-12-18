import unittest

from kohra.detect import ExclusionZone, Sample, SuddenStopDetector, in_exclusion_zone


def run(speeds, step=1.0, **kw):
    det = SuddenStopDetector()
    events = []
    for i, v in enumerate(speeds):
        ev = det.push(Sample(t=i * step, speed_kmh=v, **kw))
        if ev:
            events.append(ev)
    return events


class DetectTests(unittest.TestCase):
    def test_sudden_stop_fires(self):
        ev = run([80, 80, 60, 30, 10, 0])
        self.assertEqual(len(ev), 1)
        self.assertEqual(ev[0].from_speed_kmh, 80)
        self.assertEqual(ev[0].to_speed_kmh, 0)
        self.assertLessEqual(ev[0].drop_s, 6)

    def test_gradual_slowdown_does_not_fire(self):
        self.assertEqual(run([60, 54, 48, 42, 36, 30, 24, 18, 12, 6, 0]), [])

    def test_slowing_to_a_crawl_is_not_a_stop(self):
        self.assertEqual(run([80, 60, 40, 20, 15, 12]), [])

    def test_stop_just_outside_window_does_not_fire(self):
        # 50 km/h at t=0, 0 km/h at t=7: more than 6 s apart
        self.assertEqual(run([50, 38, 30, 24, 18, 12, 6, 0]), [])

    def test_fires_once_then_rearms_after_speeding_up(self):
        ev = run([80, 0, 0, 0, 0, 0, 80, 80, 0])
        self.assertEqual(len(ev), 2)

    def test_sitting_still_does_not_refire(self):
        ev = run([80, 0, 0, 0, 0, 0, 0, 0, 0, 0])
        self.assertEqual(len(ev), 1)

    def test_accelerometer_only_raises_confidence(self):
        det = SuddenStopDetector()
        out = None
        for i, (v, d) in enumerate([(80, 0.2), (80, 0.2), (40, 6.5), (0, 7.1)]):
            out = det.push(Sample(t=i, speed_kmh=v, decel_ms2=d)) or out
        self.assertEqual(out.confidence, "HIGH")
        self.assertAlmostEqual(out.peak_decel_ms2, 7.1)
        self.assertEqual(run([80, 80, 40, 0])[0].confidence, "NORMAL")

    def test_poor_gps_fix_is_ignored(self):
        det = SuddenStopDetector()
        out = [det.push(Sample(t=i, speed_kmh=v, accuracy_m=a)) for i, (v, a) in
               enumerate([(80, 5), (80, 5), (0, 80), (0, 80)])]
        self.assertEqual(out, [None, None, None, None])

    def test_heading_before_stop_is_reported(self):
        det = SuddenStopDetector()
        out = None
        for i, v in enumerate([80, 80, 40, 0]):
            out = det.push(Sample(t=i, speed_kmh=v, heading_deg=181.0 if v else None,
                                  lat=28.1, lon=77.0)) or out
        self.assertEqual(out.heading_deg, 181.0)
        self.assertEqual((out.lat, out.lon), (28.1, 77.0))

    def test_exclusion_zone(self):
        toll = ExclusionZone("toll plaza", 28.0, 77.0, 300)
        self.assertEqual(in_exclusion_zone(28.001, 77.0, [toll]), toll)   # ~111 m away
        self.assertIsNone(in_exclusion_zone(28.01, 77.0, [toll]))          # ~1.1 km away


if __name__ == "__main__":
    unittest.main()
