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
        self.assertEqual(a["clip"], "alert_0800")
        self.assertTrue(DEVANAGARI.search(a["text_hi"]))
        self.assertIn("800", a["text_hi"])
        self.assertIn("800 m", a["text_en"])

    def test_no_placeholder_left_unfilled(self):
        for a in (messages.alert(1234), messages.fixed("fog_drive_on"), messages.fixed("sos_confirmed"),
                  messages.patrol("Yamuna Expressway", 127.3, "Agra", 3, 4)):
            for text in a.values():
                self.assertNotRegex(str(text), r"[{}]")

    def test_wording_never_says_crash(self):
        blob = " ".join(messages._TEXT[k][lang] for k in messages._TEXT for lang in ("hi", "en")).lower()
        self.assertNotIn("crash", blob)
        self.assertNotIn("accident", blob)

    def test_thirty_clips_cover_100_to_3000(self):
        clips = messages.all_alert_clips()
        self.assertEqual(len(clips), 30)
        self.assertEqual(clips[0], ("alert_0100", 100))
        self.assertEqual(clips[-1], ("alert_3000", 3000))

    def test_patrol_message(self):
        p = messages.patrol("Yamuna Expressway", 127.0, "Agra", 3, 2)
        self.assertIn("Yamuna Expressway", p["text_en"])
        self.assertIn("127.0", p["text_hi"])
        self.assertIn("3", p["text_en"])


if __name__ == "__main__":
    unittest.main()
