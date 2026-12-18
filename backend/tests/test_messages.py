import re
import unittest

from kohra import messages

DEVANAGARI = re.compile(r"[\u0900-\u097F]")


class MessageTests(unittest.TestCase):
    def test_bucket_rounds_to_nearest_100_and_clamps(self):
        self.assertEqual(messages.distance_bucket(849), 800)
        self.assertEqual(messages.distance_bucket(850), 900)
        self.assertEqual(messages.distance_bucket(20), 100)
        self.assertEqual(messages.distance_bucket(9_999), 3000)

    def test_alert_text_is_devanagari_with_distance_filled_in(self):
        a = messages.alert(812)
        self.assertEqual(a["distance_m"], 800)
        self.assertEqual(a["clip"], "alert_confirmed_0800")
        self.assertTrue(DEVANAGARI.search(a["text_hi"]))
        self.assertIn("800", a["text_hi"])
        self.assertIn("800 m", a["text_en"])

    def test_no_placeholder_left_unfilled(self):
        for a in (messages.alert(1234), messages.alert(900, "POSSIBLE"), messages.fixed("fog_drive_on"), messages.fixed("sos_confirmed"),
                  messages.patrol("Yamuna Expressway", 127.3, "Agra", 3, 4)):
            for text in a.values():
                self.assertNotRegex(str(text), r"[{}]")

    def test_wording_never_says_crash(self):
        blob = " ".join(messages._TEXT[k][lang] for k in messages._TEXT for lang in ("hi", "en")).lower()
        self.assertNotIn("crash", blob)
        self.assertNotIn("accident", blob)

    def test_possible_wording_is_softer_than_confirmed(self):
        possible = messages.alert(800, "POSSIBLE")
        confirmed = messages.alert(800, "CONFIRMED")
        self.assertEqual(possible["clip"], "alert_possible_0800")
        self.assertIn("may be stopped", possible["text_en"])
        self.assertNotIn("may be", confirmed["text_en"])
        self.assertIn("हो सकती है", possible["text_hi"])

    def test_wording_says_reduce_speed_never_brake(self):
        blob = " ".join(messages._TEXT[k][lang] for k in messages._TEXT for lang in ("hi", "en")).lower()
        self.assertNotIn("brake", blob)
        self.assertNotIn("धीरे", blob)        # "turant dheere karein" could read as "stop now"
        self.assertIn("गति कम करें", messages.alert(500)["text_hi"])

    def test_sixty_clips_cover_100_to_3000_for_both_levels(self):
        clips = messages.all_alert_clips()
        self.assertEqual(len(clips), 60)
        self.assertEqual(clips[0], ("alert_possible_0100", 100, "possible"))
        self.assertEqual(clips[-1], ("alert_confirmed_3000", 3000, "confirmed"))

    def test_patrol_message(self):
        p = messages.patrol("Yamuna Expressway", 127.0, "Agra", 3, 2)
        self.assertIn("Yamuna Expressway", p["text_en"])
        self.assertIn("127.0", p["text_hi"])
        self.assertIn("3", p["text_en"])


if __name__ == "__main__":
    unittest.main()
