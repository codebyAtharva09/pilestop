#!/usr/bin/env python3
"""Backtest: would the fog gate have armed on the mornings of the Nuh and Mathura pile-ups?

    python tools/fog_backtest.py [--write docs/measured/fog_backtest.json]

Asks Open-Meteo's Historical Forecast archive what the MODEL forecast for visibility at
the event hour. That is forecast output, not an observation: it says whether the gate
would have opened, not whether there was fog. Open-Meteo's skill for dense fog over the
Indo-Gangetic plain is not established, so a "no" is as plausible as a "yes".
Coordinates are approximate town centres, not the crash sites (Milestone 127 is not
verified). Event times are from the news reports in docs/SOURCES.md.
"""
import argparse
import json
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
from kohra.config import DEFAULTS  # noqa: E402
from kohra.fog import fog_armed, visibility_at  # noqa: E402

IST = timezone(timedelta(hours=5, minutes=30))
URL = "https://historical-forecast-api.open-meteo.com/v1/forecast"

EVENTS = [
    # name, lat, lon, event time (IST), source note
    ("Nuh, Delhi-Mumbai Expressway", 28.10, 77.00, datetime(2025, 12, 15, 7, 30, tzinfo=IST),
     "about 7:30 am (research summary of news reports)"),
    ("Mathura, Yamuna Expressway", 27.49, 77.67, datetime(2025, 12, 16, 4, 30, tzinfo=IST),
     "about 4:30 am (some reports say 3:40 am)"),
]


def fetch(lat: float, lon: float, day: datetime) -> dict:
    q = urllib.parse.urlencode({"latitude": lat, "longitude": lon, "hourly": "visibility",
                                "timezone": "GMT",
                                "start_date": (day - timedelta(days=1)).date().isoformat(),
                                "end_date": (day + timedelta(days=1)).date().isoformat()})
    with urllib.request.urlopen(f"{URL}?{q}", timeout=20) as r:  # noqa: S310 (fixed https host)
        return json.loads(r.read().decode("utf-8"))


def run(fetcher=fetch) -> list[dict]:
    out = []
    for name, lat, lon, when, note in EVENTS:
        payload = fetcher(lat, lon, when)
        # the forecast an hour either side too: model timing of fog onset is off by hours
        rows = []
        for h in (-2, -1, 0, 1, 2):
            at = (when + timedelta(hours=h)).astimezone(timezone.utc)
            v = visibility_at(payload, at)
            rows.append({"ist_hour": (when + timedelta(hours=h)).strftime("%d %b %H:%M"),
                         "forecast_visibility_m": v, "gate_would_arm": fog_armed(v, False, DEFAULTS)})
        out.append({"event": name, "lat": lat, "lon": lon, "event_time_ist": when.isoformat(),
                    "time_note": note, "hours": rows,
                    "armed_at_event_hour": rows[2]["gate_would_arm"],
                    "armed_any_hour_in_window": any(r["gate_would_arm"] for r in rows)})
    return out


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--write", type=Path)
    args = ap.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    results = run()
    for r in results:
        print(f"\n{r['event']}  ({r['time_note']})")
        for h in r["hours"]:
            v = h["forecast_visibility_m"]
            print(f"  {h['ist_hour']} IST  forecast visibility {'unknown' if v is None else f'{v:.0f} m':>9}  "
                  f"gate {'WOULD ARM' if h['gate_would_arm'] else 'stays closed'}")
    print("\nForecast model output, not an observation. Skill for dense fog here is unproven.")
    if args.write:
        args.write.parent.mkdir(parents=True, exist_ok=True)
        args.write.write_text(json.dumps({"label": "Open-Meteo historical forecast; forecast output, "
                                          "not observations", "events": results}, indent=2) + "\n",
                              encoding="utf-8", newline="\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
