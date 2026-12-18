#!/usr/bin/env python3
"""Would the fog gate have armed on the mornings of the Nuh and Mathura pile-ups? (TRD 6.6)

    python scripts/fog_backtest.py > docs/backtest.csv

Asks Open-Meteo's Historical Forecast archive what the MODEL forecast for hourly visibility. That is forecast
output, not an observation: it shows whether the gate would have opened, not whether there was fog. The research
found Open-Meteo's skill for dense fog over the Indo-Gangetic plain is unproven, so a "no" is as plausible as a
"yes". Coordinates are approximate town centres, not the crash sites. Rows are armed only between 04:00 and 09:00
IST in November to February with visibility under 1,000 m (the same rule as lambdas/fog-gate).
"""
import csv
import json
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from typing import Callable

IST = timezone(timedelta(hours=5, minutes=30))
URL = "https://historical-forecast-api.open-meteo.com/v1/forecast"
SITES = {"nuh": (28.10, 77.00), "mathura": (27.49, 77.67)}   # approximate town centres


def is_armed(visibility_m, when_ist: datetime) -> bool:
    return (visibility_m is not None and visibility_m < 1000 and 4 <= when_ist.hour < 9
            and when_ist.month in (11, 12, 1, 2))


def fetch(lat: float, lon: float, start: str, end: str) -> dict:
    q = urllib.parse.urlencode({"latitude": lat, "longitude": lon, "hourly": "visibility", "timezone": "Asia/Kolkata",
                                "start_date": start, "end_date": end})
    req = urllib.request.Request(f"{URL}?{q}", headers={"User-Agent": "kohra-alert-hackathon/0.1"})
    with urllib.request.urlopen(req, timeout=20) as r:  # noqa: S310 (fixed https host)
        return json.loads(r.read().decode("utf-8"))


def backtest(lat: float, lon: float, start: str, end: str, fetcher: Callable = fetch) -> list[tuple[str, object, bool]]:
    """Rows of (time_ist, visibility_m, armed) for every hour in [start, end]."""
    h = fetcher(lat, lon, start, end)["hourly"]
    rows = []
    for stamp, vis in zip(h["time"], h["visibility"]):
        when = datetime.fromisoformat(stamp).replace(tzinfo=IST)
        rows.append((when.strftime("%Y-%m-%d %H:%M"), vis, is_armed(vis, when)))
    return rows


def main() -> int:
    w = csv.writer(sys.stdout, lineterminator="\n")
    w.writerow(["site", "time_ist", "visibility_m", "armed"])
    for site, (lat, lon) in SITES.items():
        for t, v, a in backtest(lat, lon, "2025-12-14", "2025-12-16"):
            w.writerow([site, t, "" if v is None else int(v), str(a).lower()])
    sys.stderr.write("Forecast model output, not an observation. Skill for dense fog here is unproven.\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
