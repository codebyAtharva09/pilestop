#!/usr/bin/env python3
"""Render the English alert clips once with Amazon Polly and store them in the app (TRD 7.4).

    python scripts/render_clips.py --region ap-south-1            # writes android/app/src/main/res/raw/confirmed_generic.mp3 (delete the interim .wav first)
    python scripts/render_clips.py --dry-run

Kajal, neural, mp3, 24 kHz. English (en-IN, the default voice) writes confirmed_500, confirmed_1000, confirmed_2000, confirmed_3000;
`--lang hi` writes the Hindi voice (hi-IN) as confirmed_*_hi. The Hindi sentences are AI-reviewed, not checked by a native speaker
(see docs/HINDI_REVIEW.md): have a Hindi speaker listen before relying on them.
The app currently selects only the generic clip (AlertHandler.POINT_DISTANCE_CLIPS = false): confirmed_generic, no distance spoken. The interim
confirmed_generic.wav was made offline with a Windows SAPI voice because Polly needs an AWS call; re-render with Polly when approved.
possible_chime is synthesised by the app (a two-tone chime, no voice: a single unconfirmed stop must not get an
urgent voice warning). The wording says "reduce speed", never "brake" or "immediately", which can sound like an instruction to brake hard
(PRD 6.2). Go/no-go test G3: run this on your own account first; new accounts can have Polly restricted until verification.
"""
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VOICE, ENGINE, LANGUAGE = "Kajal", "neural", "en-IN"
DISTANCE_WORDS = {500: "500 metres", 1000: "1 kilometre", 2000: "2 kilometres", 3000: "3 kilometres"}
HINDI_WORDS = {500: "500 मीटर", 1000: "1 किलोमीटर", 2000: "2 किलोमीटर", 3000: "3 किलोमीटर"}


GENERIC = {"confirmed_generic": "Careful. Vehicles stopped ahead. Reduce speed."}   # one clip, no distance (the app's default; FE-10)


def clips(lang: str = "en") -> dict[str, str]:
    if lang == "generic":
        return dict(GENERIC)
    if lang == "hi":
        return {f"confirmed_{b}_hi": f"सावधान! आगे {w} पर वाहन रुके हैं। गति कम करें।" for b, w in HINDI_WORDS.items()}
    return {f"confirmed_{b}": f"Careful! Vehicles stopped {w} ahead. Reduce speed." for b, w in DISTANCE_WORDS.items()}


def render(client, text: str, language: str = LANGUAGE) -> bytes:
    r = client.synthesize_speech(Text=text, TextType="text", VoiceId=VOICE, Engine=ENGINE, LanguageCode=language,
                                 OutputFormat="mp3", SampleRate="24000")
    return r["AudioStream"].read()


def check_voice(client) -> None:
    """Kajal must be usable. describe_voices can return an empty list on a new account even when synthesis works,
    so an empty answer is double-checked with a one-word synthesis before giving up."""
    ids = {v["Id"] for v in client.describe_voices(Engine=ENGINE, LanguageCode=LANGUAGE)["Voices"]}
    if VOICE in ids:
        return
    try:
        render(client, "test")
    except Exception as e:  # noqa: BLE001
        raise SystemExit(f"{VOICE} ({ENGINE}, {LANGUAGE}) is not available in this region: use ap-south-1 ({e})")


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--out", type=Path, default=ROOT / "android" / "app" / "src" / "main" / "res" / "raw")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--lang", choices=["en", "hi", "generic"], default="en")
    args = ap.parse_args()
    language = "hi-IN" if args.lang == "hi" else LANGUAGE
    if args.dry_run:
        for name, text in clips(args.lang).items():
            print(f"{name}.mp3  {text}")
        return 0
    import boto3
    c = boto3.client("polly", region_name=args.region)
    check_voice(c)
    args.out.mkdir(parents=True, exist_ok=True)
    for name, text in clips(args.lang).items():
        (args.out / f"{name}.mp3").write_bytes(render(c, text, language))
        print(f"wrote {name}.mp3")
    return 0


if __name__ == "__main__":
    sys.exit(main())
