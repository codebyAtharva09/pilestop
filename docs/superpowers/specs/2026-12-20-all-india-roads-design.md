# All-India roads: Kohra Alert on every expressway and highway

Approved by the project owner on 2026-12-20 ("this is how the final app should look"; overwriting the earlier backend is acceptable).

## Intent
Fog crashes are not limited to the two roads the prototype supported. The research compilation (`Fog_Related_Expressway_Accidents_India_Combined_Research.pdf`, unverified secondary sources) lists Agra-Lucknow, Eastern Peripheral, Purvanchal, Delhi-Meerut, Trans-Haryana (152D), Amritsar-Jamnagar, Ahmedabad-Vadodara, Samruddhi, Noida Expressway, Yamuna and Delhi-Mumbai. Its most common pattern, a stopped or slow vehicle that approaching drivers cannot see, does not depend on the road. Every Fog Drive user on any road should get the warning.

## Goals / non-goals / anti-goals
- Goal: stop alerts and a fog reading for any road in India, with no per-road configuration.
- Goal: corridor files stay as an optional precision upgrade.
- Non-goal: a verified national incident database; verifying the research figures.
- Anti-goal: showing "clear" when nothing is known; alerting the other carriageway or a parallel road.

## Approaches considered
1. Generate corridor files for every road from OpenStreetMap: precise, but a large data set to build and check, and gaps on many roads.
2. Road-agnostic only: works everywhere at once, but loses toll/fuel/rest exclusions.
3. **Hybrid (chosen):** road-agnostic everywhere, corridor precision wherever a corridor file exists.

## Design
Backend (`lambdas/`, no AWS changes, same message and Cedar contracts):
- `shared/freeRoad.ts`: a stop that matches no corridor file opens a "free" incident keyed by geohash cell, remembering the stopped vehicle's heading. Two stops within 200 m and 45 deg of each other are one incident, also across a cell edge.
- `candidate/handler.ts`: no corridor match is no longer a refusal; no usable heading is (`NO-HEADING`). An ambiguous corridor match (service road) is still refused.
- `targets/handler.ts`: a phone is warned when it travels the same way (30 deg), the stop is ahead of it (30 deg), and it is within 150 m of the line of travel. Everything else (Verified Permissions rules, freshness, one alert per vehicle, outbox and retry) is unchanged. Cedar sees the same context fields.
Phone (`android/`):
- `AreaFog`: the phone asks Open-Meteo for the 25 km grid cell it is in (never its exact position), every 15 minutes or on entering a new cell; not in a replay, not while Fog Drive is off. `CoverageFog` shows it as "regional fog risk" with the wording "Forecast for your area, not this exact road". Unreadable data is "not received", never low.

## Known limits
- Road-agnostic incidents have no toll/fuel/rest exclusions; the phone's own fast-approach-then-hard-stop rule is the only guard there. Distance is straight-line, so on a bend the warning is a little early.
- Fog is a regional model forecast; its skill for dense fog over the Indo-Gangetic plain is unproven (project research).
- Alerts still need the AWS link (`assets/config.json`); nothing here was run against AWS.
- The area-fog request goes to a third party (Open-Meteo) as a 25 km grid point, separate from the AWS telemetry switch.
- Public map boundary and licensing review still pending (see INDIA_BOUNDARY_CORRECTION.md).

## Left to the builder / next
Corridor files for the roads in the research list; a backend-published area-fog topic if the phone should not call Open-Meteo itself; a phone-side exclusion list for road-agnostic mode.
