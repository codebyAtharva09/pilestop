import io
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
import polly_clips  # noqa: E402


class FakePolly:
    def __init__(self, voices=("Kajal",)):
        self.voices, self.calls = voices, []

    def describe_voices(self, **kw):
        return {"Voices": [{"Id": v} for v in self.voices]}

    def synthesize_speech(self, **kw):
        self.calls.append(kw)
        return {"AudioStream": io.BytesIO(b"mp3")}


class PollyClipTests(unittest.TestCase):
    def test_sixty_two_clips_with_unique_android_safe_names(self):
        clips = polly_clips.all_clips()
        self.assertEqual(len(clips), 62)
        names = [n for n, _ in clips]
        self.assertEqual(len(set(names)), 62)
        for n in names:                       # Android raw resources: lowercase letters, digits, underscore
            self.assertRegex(n, r"^[a-z][a-z0-9_]*$")

    def test_every_clip_is_hindi_text(self):
        for _, text in polly_clips.all_clips():
            self.assertRegex(text, r"[\u0900-\u097F]")

    def test_request_uses_neural_kajal_hindi(self):
        fake = FakePolly()
        self.assertEqual(polly_clips.synthesize(fake, "text"), b"mp3")
        kw = fake.calls[0]
        self.assertEqual((kw["VoiceId"], kw["Engine"], kw["LanguageCode"]), ("Kajal", "neural", "hi-IN"))

    def test_missing_voice_stops_early_with_a_clear_message(self):
        with self.assertRaises(SystemExit):
            polly_clips.check_voice(FakePolly(voices=("Aditi",)))
        polly_clips.check_voice(FakePolly())

    def test_the_request_shape_is_valid_for_the_polly_api(self):
        import boto3
        from botocore.stub import Stubber
        c = boto3.client("polly", region_name="ap-south-1", aws_access_key_id="x", aws_secret_access_key="y")
        stub = Stubber(c)
        stub.add_response("describe_voices", {"Voices": [{"Id": "Kajal"}]},
                          {"Engine": "neural", "LanguageCode": "hi-IN"})
        stub.add_response("synthesize_speech", {"AudioStream": io.BytesIO(b"x")}, {
            "Text": "t", "TextType": "text", "VoiceId": "Kajal", "Engine": "neural",
            "LanguageCode": "hi-IN", "OutputFormat": "mp3", "SampleRate": "24000"})
        with stub:
            polly_clips.check_voice(c)
            polly_clips.synthesize(c, "t")


if __name__ == "__main__":
    unittest.main()
