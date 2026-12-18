#!/usr/bin/env python3
"""Pre-render every Hindi clip once with Amazon Polly (neural, Kajal) so phones play them
from local storage with no network call.

    python tools/polly_clips.py --region ap-south-1 --out android/app/src/main/res/raw
    python tools/polly_clips.py --dry-run          # just list what would be generated

62 clips: alert_{possible,confirmed}_0100..3000 (60), fog_drive_on, sos_confirmed.
First-hour test 5 of the plan: run this on your own account before building anything
else on top of Polly. New accounts can have Polly restricted until verification, and
the newer generative Hindi voices are not in every region; the neural Kajal voice is.
"""
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
from kohra import messages  # noqa: E402

VOICE, ENGINE, LANGUAGE = "Kajal", "neural", "hi-IN"


def all_clips() -> list[tuple[str, str]]:
    """(file stem, Devanagari text) for every clip."""
    clips = [(name, messages.alert(distance, level.upper())["text_hi"])
             for name, distance, level in messages.all_alert_clips()]
    for key in ("fog_drive_on", "sos_confirmed"):
        clips.append((key, messages.fixed(key)["text_hi"]))
    return clips


def synthesize(client, text: str) -> bytes:
    r = client.synthesize_speech(Text=text, TextType="text", VoiceId=VOICE, Engine=ENGINE,
                                 LanguageCode=LANGUAGE, OutputFormat="mp3", SampleRate="24000")
    return r["AudioStream"].read()


def check_voice(client) -> None:
    voices = client.describe_voices(Engine=ENGINE, LanguageCode=LANGUAGE)["Voices"]
    if VOICE not in {v["Id"] for v in voices}:
        raise SystemExit(f"{VOICE} ({ENGINE}, {LANGUAGE}) is not available in this region: pick another region")


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")      # Devanagari on a Windows console
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--out", type=Path, default=ROOT / "android" / "app" / "src" / "main" / "res" / "raw")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()
    clips = all_clips()
    if args.dry_run:
        for stem, text in clips:
            print(f"{stem}.mp3  {text}")
        print(f"{len(clips)} clips")
        return 0
    import boto3
    client = boto3.client("polly", region_name=args.region)
    check_voice(client)
    args.out.mkdir(parents=True, exist_ok=True)
    for stem, text in clips:
        (args.out / f"{stem}.mp3").write_bytes(synthesize(client, text))
        print(f"wrote {stem}.mp3")
    return 0


if __name__ == "__main__":
    sys.exit(main())
