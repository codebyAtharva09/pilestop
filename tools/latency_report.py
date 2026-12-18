#!/usr/bin/env python3
"""Summarise the measured alert latency from the dashboard API (or a saved JSON file).

    python tools/latency_report.py --api https://<id>.execute-api.<region>.amazonaws.com
    python tools/latency_report.py --file alerts.json --network "Jio 4G"

How to collect the numbers (two real phones, mobile data not Wi-Fi, both set to
network time, B placed "behind" A on the replayed road):
  1. Both phones in Fog Drive.  2. Trigger 50 sudden stops on A (the app's Replay button).
  3. B acknowledges each alert with the time it received it and the time its audio started.
  4. Run this script. t0 = A at rest, t4 = B's audio starts; the timer does NOT start when the
     backend receives the stop, because that would hide the mobile-network delay on the way up.

Prints p50, p95, min and max. These are the ONLY latency numbers allowed in the video or
README, and only if n >= 50. Nothing here is invented: with no acked alerts it prints "no data".
"""
import argparse
import json
import sys
import urllib.request
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
from kohra.stats import latency_summary  # noqa: E402

MIN_TRIALS = 50


def report(alerts: list[dict], network: str = "unspecified") -> dict:
    good = [a for a in alerts if "end_to_end_ms" in a and not a.get("clock_skew")]
    skew = [a for a in alerts if a.get("clock_skew")]
    out = {
        "network": network,
        "trials_acked": len(good),
        "clock_skew_excluded": len(skew),
        "end_to_end_stop_to_audio": latency_summary(a["end_to_end_ms"] for a in good),
        "cloud_only_stop_to_sent": latency_summary(a["stop_to_sent_ms"] for a in good if "stop_to_sent_ms" in a),
        "delivery_sent_to_received": latency_summary(a["delivery_ms"] for a in good if "delivery_ms" in a),
        "enough_trials_to_quote": len(good) >= MIN_TRIALS,
    }
    return out


def _fmt(s: dict) -> str:
    if s["n"] == 0:
        return "no data"
    return f"p50 {s['p50_ms']:.0f} ms | p95 {s['p95_ms']:.0f} ms | min {s['min_ms']:.0f} ms | max {s['max_ms']:.0f} ms (n={s['n']})"


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--api", help="dashboard API base URL")
    src.add_argument("--file", type=Path, help="JSON file: a list of alert rows, or {'alerts': [...]}")
    ap.add_argument("--network", default="unspecified", help="what the phones were on, e.g. 'Jio 4G'")
    ap.add_argument("--write", action="store_true", help="save the result to docs/measured/")
    args = ap.parse_args()

    if args.api:
        with urllib.request.urlopen(args.api.rstrip("/") + "/alerts", timeout=15) as r:  # noqa: S310
            data = json.loads(r.read().decode("utf-8"))
    else:
        data = json.loads(args.file.read_text(encoding="utf-8"))
    alerts = data["alerts"] if isinstance(data, dict) else data

    res = report(alerts, args.network)
    print(f"Network: {res['network']}   acked trials: {res['trials_acked']}   clock-skew excluded: {res['clock_skew_excluded']}")
    print(f"  end-to-end (A at rest -> B audio starts): {_fmt(res['end_to_end_stop_to_audio'])}")
    print(f"  cloud only (A at rest -> alert published): {_fmt(res['cloud_only_stop_to_sent'])}")
    print(f"  delivery (published -> B received):        {_fmt(res['delivery_sent_to_received'])}")
    if not res["enough_trials_to_quote"]:
        print(f"\nNOT ENOUGH TRIALS: {res['trials_acked']} of the {MIN_TRIALS} needed. Do not quote these numbers yet.")
    if args.write:
        out = ROOT / "docs" / "measured"
        out.mkdir(parents=True, exist_ok=True)
        path = out / f"latency_{date.today().isoformat()}.json"
        path.write_text(json.dumps(res, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"saved {path.relative_to(ROOT)}")
    return 0 if res["enough_trials_to_quote"] else 2


if __name__ == "__main__":
    sys.exit(main())
