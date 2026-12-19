#!/usr/bin/env python3
"""Render the English alert clips once with Amazon Polly and store them in the app (TRD 7.4).

    python scripts/render_clips.py --region ap-south-1            # writes android/app/src/main/res/raw/confirmed_generic.mp3 (delete the interim .wav first)
    python scripts/render_clips.py --dry-run

Kajal, neural, en-IN (Indian English), mp3, 24 kHz. One clip: confirmed_generic (no distance spoken). The interim shipped clip is res/raw/confirmed_generic.wav, made offline with a Windows SAPI voice because Polly needs an AWS call; re-render with Polly when approved.
possible_chime is synthesised by the app (a two-tone chime, no voice: a single unconfirmed stop must not get an
urgent voice warning). The wording says "reduce speed", never "brake" or "immediately", which can sound like an instruction to brake hard
(PRD 6.2). Go/no-go test G3: run this on your own account first; new accounts can have Polly restricted until verification.
"""
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VOICE, ENGINE, LANGUAGE = "Kajal", "neural", "en-IN"


def clips() -> dict[str, str]:
    """One generic clip. The backend's distance is a coarse bucket, so no clip states a point distance."""
    return {"confirmed_generic": "Careful. Vehicles stopped ahead. Reduce speed."}


def render(client, text: str) -> bytes:
    r = client.synthesize_speech(Text=text, TextType="text", VoiceId=VOICE, Engine=ENGINE, LanguageCode=LANGUAGE,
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
    args = ap.parse_args()
    if args.dry_run:
        for name, text in clips().items():
            print(f"{name}.mp3  {text}")
        return 0
    import boto3
    c = boto3.client("polly", region_name=args.region)
    check_voice(c)
    args.out.mkdir(parents=True, exist_ok=True)
    for name, text in clips().items():
        (args.out / f"{name}.mp3").write_bytes(render(c, text))
        print(f"wrote {name}.mp3")
    return 0


if __name__ == "__main__":
    sys.exit(main())
