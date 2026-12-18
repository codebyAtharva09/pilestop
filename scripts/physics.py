#!/usr/bin/env python3
"""Why seeing is not enough: stopping distance against fog visibility (our calculation).

    python tools/physics.py

Assumptions, stated on purpose: 1.5 s reaction time, 6 m/s^2 braking on a dry road.
Real values vary: wet or cold roads in fog lengthen braking distance. This is an
illustration of scale, not a measurement and not a safety claim.
"""
REACTION_S = 1.5
BRAKING_MS2 = 6.0
VISIBILITY_M = (10, 15)       # reported at Nuh, 15 Dec 2025 (docs/SOURCES.md source 6)


def stopping_distance(speed_kmh: float, reaction_s: float = REACTION_S, braking_ms2: float = BRAKING_MS2):
    v = speed_kmh / 3.6
    reaction = v * reaction_s
    braking = v * v / (2 * braking_ms2)
    return reaction, braking, reaction + braking


def warning_seconds(distance_m: float, speed_kmh: float) -> float:
    """How long a vehicle takes to cover `distance_m` at constant speed."""
    return distance_m / (speed_kmh / 3.6)


def main() -> None:
    print(f"Assumptions: {REACTION_S} s reaction, {BRAKING_MS2} m/s^2 braking, dry road. Visibility {VISIBILITY_M[0]}-{VISIBILITY_M[1]} m.")
    print(f"{'speed':>10} {'reaction':>9} {'braking':>8} {'total':>7}   vs visibility")
    for kmh in (60, 75):
        r, b, t = stopping_distance(kmh)
        print(f"{kmh:>7} km/h {r:>7.0f} m {b:>6.0f} m {t:>5.0f} m   {t / VISIBILITY_M[1]:.1f}x to {t / VISIBILITY_M[0]:.1f}x what a driver can see")
    print("\nSeconds of warning at 75 km/h:")
    for d in (500, 1000, 2000, 3000):
        print(f"  from {d:>4} m: {warning_seconds(d, 75):>4.0f} s")


if __name__ == "__main__":
    main()
