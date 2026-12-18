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


## Phone to phone (8 runs, 18 Dec 2026)

Real devices on one Wi-Fi network: a tablet replays a stop and presses SOS, and a Realme phone (Android 13) replays a car
2-3 km behind it and plays the spoken warning. Times are in milliseconds; every clock is network time (phone clock plus
its measured offset), so no laptop clock is involved.

| Part | median | min | max |
|---|---|---|---|
| Tablet to AWS (stop event sent, backend receives it) | 482 | 439 | 624 |
| Inside AWS (receive to alert published) | 144 | 89 | 283 |
| AWS to sound on the phone (publish to audio start) | 394 | 302 | 1,773 |
| **Stop to sound, end to end** | **1,116** | **861** | **2,424** |

Eight runs are too few for a 95th percentile, so none is quoted. The slowest run was the first after a quiet spell. The
stop time is the tablet's last position fix before the SOS tap, which can be up to a second old, so these figures are
slightly longer than the true time. Wi-Fi only: mobile data was not tested. The approaching phone was replaying a trace,
not driving.
