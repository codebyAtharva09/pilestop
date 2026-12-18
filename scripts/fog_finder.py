#!/usr/bin/env python3
"""Where is fog forecast? Open-Meteo visibility for towns on north Indian highways (free, no key).

    python scripts/fog_finder.py                 # now and the next 36 hours
    python scripts/fog_finder.py --limit-m 500   # only dense fog

Fog is taken as forecast visibility below 1,000 m (the same starting value as the fog gate). This is MODEL
FORECAST output, not an observation, and the team's research found its skill for dense fog over the
Indo-Gangetic plain unproven. Check an IMD bulletin before saying there is fog somewhere.
"""
import argparse
import json
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone

IST = timezone(timedelta(hours=5, minutes=30))
URL = "https://api.open-meteo.com/v1/forecast"
TOWNS = {
    "Amritsar (NH-44)": (31.63, 74.87), "Ludhiana (NH-44)": (30.90, 75.86), "Khanna (NH-44)": (30.71, 76.22),
    "Ambala": (30.38, 76.78), "Karnal (NH-44)": (29.69, 76.99), "Sonipat (NH-44)": (28.99, 77.02),
    "Rohtak": (28.90, 76.58), "Sirsa": (29.53, 75.02), "Delhi": (28.61, 77.21), "Gurugram": (28.46, 77.03),
    "Nuh (Delhi-Mumbai Expwy)": (28.10, 77.00), "Greater Noida (Yamuna Expwy)": (28.47, 77.51),
    "Jewar (Yamuna Expwy)": (28.13, 77.55), "Mathura (Yamuna Expwy)": (27.49, 77.67), "Agra": (27.18, 78.02),
    "Aligarh": (27.88, 78.08), "Moradabad": (28.84, 78.78), "Bareilly": (28.37, 79.43),
    "Etawah (Agra-Lucknow Expwy)": (26.78, 79.02), "Unnao (Agra-Lucknow Expwy)": (26.55, 80.49),
    "Lucknow": (26.85, 80.95), "Kanpur": (26.45, 80.33), "Ayodhya": (26.79, 82.20),
    "Varanasi": (25.32, 82.97), "Gorakhpur": (26.76, 83.37), "Patna": (25.59, 85.14),
}


def fetch(towns: dict, days: int = 3) -> list:
    q = urllib.parse.urlencode({
        "latitude": ",".join(str(la) for la, _ in towns.values()),
        "longitude": ",".join(str(lo) for _, lo in towns.values()),
        "hourly": "visibility", "timezone": "Asia/Kolkata", "forecast_days": days})
    req = urllib.request.Request(f"{URL}?{q}", headers={"User-Agent": "kohra-alert-hackathon/0.1"})
    with urllib.request.urlopen(req, timeout=30) as r:  # noqa: S310 (fixed https host)
        data = json.loads(r.read().decode("utf-8"))
    return data if isinstance(data, list) else [data]


def find_fog(towns: dict, payloads: list, now: datetime, hours: int = 36, limit_m: float = 1000) -> list[dict]:
    """One entry per town with fog in [this hour, this hour + hours], lowest visibility first."""
    start = now.astimezone(IST).replace(minute=0, second=0, microsecond=0)
    end = start + timedelta(hours=hours)
    out = []
    for (name, (lat, lon)), payload in zip(towns.items(), payloads):
        foggy = []
        current = None
        for stamp, vis in zip(payload["hourly"]["time"], payload["hourly"]["visibility"]):
            when = datetime.fromisoformat(stamp).replace(tzinfo=IST)
            if vis is None or not start <= when <= end:
                continue
            if when == start:
                current = vis
            if vis < limit_m:
                foggy.append((when, vis))
        if foggy:
            worst = min(foggy, key=lambda x: x[1])
            out.append({"town": name, "lat": lat, "lon": lon, "now_m": current, "lowest_m": worst[1],
                        "lowest_at": worst[0], "first_at": foggy[0][0], "last_at": foggy[-1][0]})
    return sorted(out, key=lambda e: e["lowest_m"])


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--hours", type=int, default=36)
    ap.add_argument("--limit-m", type=float, default=1000)
    args = ap.parse_args()
    now = datetime.now(IST)
    found = find_fog(TOWNS, fetch(TOWNS, min(16, args.hours // 24 + 2)), now, args.hours, args.limit_m)
    print(f"Open-Meteo forecast, checked {now:%d %b %H:%M} IST, next {args.hours} h, below {args.limit_m:.0f} m")
    if not found:
        print("No town in the list has fog forecast.")
    for e in found:
        current = "n/a" if e["now_m"] is None else f"{e['now_m']:.0f} m"
        print(f"  {e['town']:30} lowest {e['lowest_m']:5.0f} m at {e['lowest_at']:%d %b %H:%M}   "
              f"(fog {e['first_at']:%d %H:%M} to {e['last_at']:%d %H:%M}; now {current})")
    print("Model forecast, not an observation.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
