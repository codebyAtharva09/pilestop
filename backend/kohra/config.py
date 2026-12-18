"""All tunable thresholds in one place.

These are STARTING VALUES chosen by the team, not measured constants. Tune them in
testing and write the final values into the README. Nothing here is learned or
produced by an AI model: the system decides with plain rules.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Thresholds:
    # Step 1: sudden-stop detection (phone side, mirrored in the Android app)
    stop_from_speed_kmh: float = 40.0     # speed at or above this...
    stop_to_speed_kmh: float = 5.0        # ...falling to this or less...
    stop_window_s: float = 6.0            # ...within this many seconds = sudden stop
    decel_peak_ms2: float = 3.0           # accelerometer peak that raises confidence

    # Step 2: incident confirmation (backend)
    possible_radius_m: float = 1000.0     # POSSIBLE: warn vehicles this far behind
    confirmed_radius_m: float = 3000.0    # CONFIRMED: warn vehicles this far behind
    confirm_distance_m: float = 200.0     # two stops within this distance...
    confirm_window_s: float = 120.0       # ...and this time confirm an incident
    patrol_after_s: float = 120.0         # confirmed and still stopped after this: patrol
    close_speed_kmh: float = 30.0         # stopped vehicles moving above this: closed
    close_after_s: float = 1200.0         # or this many seconds pass

    # Step 3: targeting
    target_min_speed_kmh: float = 20.0    # only warn vehicles still moving faster than this

    # Fog gate
    fog_visibility_m: float = 1000.0      # armed when forecast visibility is below this

    # Refusal gate (fails closed)
    gps_accuracy_max_m: float = 30.0      # worse accuracy: report ignored
    fix_max_age_s: float = 10.0           # older fix: report ignored
    snap_max_offset_m: float = 25.0       # farther from the road than this: no match
    snap_ambiguity_margin_m: float = 15.0 # two roads this close: uncertain, no alert
    heading_tolerance_deg: float = 45.0   # travel direction must agree with the road


DEFAULTS = Thresholds()
