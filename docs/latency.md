# Measured cloud latency

Measured 18 Dec 2026, region ap-south-1, 50 trials of a two-vehicle pile-up, SnapToRoads off, Cedar engine inside the Lambdas. Server timestamps only (alert published minus confirming stop received).

| Trials with an alert | Trials without | p50 | p95 | min | max |
|---|---|---|---|---|---|
| 50 | 0 | 113 ms | 283 ms | 59 ms | 300 ms |

Trials ran back to back, so the functions were already warm. A cold start (the first alert after an idle spell) was read
from the function logs of the deployed stack on 18 Dec 2026: setup adds about 0.4 s (395-445 ms) and the whole run takes
about 1.75 s in `candidate` and 0.8 s in `targets`, so the slowest first alert stays under 3 s in the cloud.
This is not the phone-to-phone time: the mobile network on both sides is not included.

Reproduce: `python scripts/cloud_latency.py --trials 50`


## From the cloud to the phone (3 samples, not enough to quote as a result)

On the tablet, audio started 197, 421 and 195 ms after the backend published the alert (server clock to the tablet's
clock corrected by its time sync). Those three rows are the only phone data so far, and the stop time in them was stamped
by a laptop, so the full stop-to-sound time is **not** measured. That needs two phones.
