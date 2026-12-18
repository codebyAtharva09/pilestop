# Measured cloud latency

Measured 18 Dec 2026, region ap-south-1, 50 trials of a two-vehicle pile-up, SnapToRoads off, Cedar engine inside the Lambdas. Server timestamps only (alert published minus confirming stop received).

| Trials with an alert | Trials without | p50 | p95 | min | max |
|---|---|---|---|---|---|
| 50 | 0 | 113 ms | 283 ms | 59 ms | 300 ms |

Trials ran back to back, so the functions were already warm; the first alert after an idle spell takes longer.
This is not the phone-to-phone time: the mobile network on both sides is not included.

Reproduce: `python scripts/cloud_latency.py --trials 50`
