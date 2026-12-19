# Demo video: 3-minute plan, built around the five judging criteria

The event page says judges score **only the video and the repo**, "if the video does not show it, it does not count", the
video must be **under three minutes**, on **YouTube (public or unlisted)**, and must **show AWS being used**. This plan gives each
criterion a block of time and says exactly what is on screen. Say plainly what is simulated: honesty is the one thing here that
a rival with only a live demo cannot copy.

| Criterion | Where it is won in the video |
|---|---|
| Idea and impact (who it is for, why this season) | 0:00 to 0:30 and 2:40 to 3:00 |
| Execution ("does it work? working, not polished") | 0:30 to 1:40: one demo, live, no cuts in the middle |
| Built on AWS (shown, not named) | 1:40 to 2:25: the AWS console tour |
| Design and usability (a stranger knows what to do) | The first 5 seconds of the demo: one map screen, one Start button |
| The video itself | The whole thing: clear voice, readable text, under 3:00 |

## The script (2:55)

| Time | On screen | Say |
|---|---|---|
| **0:00 to 0:12** | Fog footage or a still. Text: `15-16 Dec 2025: Delhi-Mumbai and Yamuna Expressways` | "Last December, fog turned two expressways into pile-ups: about eighteen vehicles at Nuh, nineteen dead at Mathura. The drivers behind could not see the stopped vehicles." |
| **0:12 to 0:30** | The two devices on a table, app open. Text: `Kohra Alert: for the drivers behind a sudden stop` | "Kohra Alert tells exactly those drivers, out loud, within about a second. It is for drivers and fleet operators on fog-prone highways this winter. Everything you will see is replayed drives on real phones against real AWS. The other vehicles and the roads are simulated." |
| **0:30 to 0:50** | Close-up of the app (the merged map-first build): the dark map with the green expressway line, then the Fog Drive sheet: Start, the status dots, the fog statement and the "Outside monitored coverage" or road name line | "One map, one Start button. It shows GPS, connection, which supported road you are on, and fog risk from the forecast and what the nearest airport measured. It works on two expressway stretches only, and says so when you are outside them." |
| **0:50 to 1:40** | Split view: tablet (stopped car) and phone (approaching car). On both devices open **Testing and diagnostics** (drag the sheet up) and start the replays (say: "both devices are replaying a recorded drive"). Tablet replays a hard stop; press SOS. Phone: warning appears and speaks. Then the map: red marker, "about 1.6 km ahead" counting down. | "The tablet's car brakes hard and stops, then sends an SOS. The phone is a car two kilometres behind on the same road. About a second later it speaks: careful, vehicles stopped ahead, reduce speed. The map shows where, and the distance counts down." Let the voice play fully, no narration over it. |
| **1:40 to 1:52** | AWS console: IoT Core MQTT test client showing the `kohra/alert/...` message arriving | "Here is that same warning arriving through AWS IoT Core." |
| **1:52 to 2:10** | Lambda list (candidate, targets, fog gate, api, archive), then Step Functions execution graph | "Lambda decides what a stop means and who is behind it. Step Functions re-checks each incident every five seconds. Cedar policies decide every warning: one permit, seven refusals." |
| **2:10 to 2:25** | The CloudWatch dashboard `KohraAlert`: alarms green, latency graph, the incident log table. Then the public API `/decisions` in a browser. | "DynamoDB keeps every decision with its reason. CloudWatch shows the alarms and timing. This public page lists the latest allow and deny decisions." |
| **2:25 to 2:45** | Slide with the numbers and tests (below) | "Measured: 0.98 seconds from stop to sound at the median over 20 runs on two real devices, 1.6 at the 95th percentile, on Wi-Fi. Fifty simulated vehicles at once, one confirmed incident. Six abuse cases on the live system: five refused or dropped, one forged expiry corrected. Where it is unsure, it stays silent and records why." |
| **2:45 to 2:55** | One honest slide: `Simulated: the drives and the other vehicles (the road shapes are OpenStreetMap). Not done: a moving-vehicle test, mobile data, a user trial. It only helps vehicles that carry the app.` Then the repo name. | "It only helps vehicles that carry the app, so we start with bus and truck fleets. This is a working core, not a finished product. Kohra Alert: warning the drivers behind a sudden stop." |

## Rules for the recording

- Total under **3:00**. Aim for 2:55 and check the uploaded length.
- Show the **AWS console on screen for at least 30 seconds** (1:40 to 2:25 above). Blur or crop the account id.
- Never film while driving. Say on screen that the drives are replayed.
- Do **not** say "prevents crashes" or "saves lives". Say "warns the drivers behind".
- Use the numbers only as written in `docs/latency.md`. Do not round up. Call the 113 ms figure "inside AWS" and the 0.98 s figure "stop to sound on Wi-Fi": they are different measurements.
- Only show or claim what is deployed. The 19 Dec changes (alert retry, first warning before Step Functions, stricter checks, fog freshness) are in the code and unit tests; do not claim them in the video unless you deployed them first (`deploy.ps1`) and re-ran `scripts/cloud_smoke.py`.
- Do not say the video has been recorded, uploaded or checked until it has.
- Record the demo in **one take** with the screen recorder on both devices, 3 takes, keep the best. Add the clean warning audio under it if the room is noisy.
- Voice-over: calm, slow, a quiet room, a phone microphone close to the mouth. Subtitles on.

## Before you upload

1. Record, then watch it once with the sound off: can you still tell what happened?
2. Upload to YouTube as **unlisted** (or public). Title: `Kohra Alert: warning the drivers behind a sudden stop in fog | AWS Winter Hacks 2026`.
3. Open the link in a **signed-out browser** and check it plays and is under 3:00.
4. Put the link in the README and in the submission form.

## Numbers you may quote (all in the repo)

| Claim | Source |
|---|---|
| Stop to sound, two real devices over Wi-Fi: median 0.98 s, p95 1.56 s, 20 runs | `docs/latency.md` |
| Inside AWS: median 113 ms, p95 283 ms, 50 trials (warm) | `docs/latency.md` |
| 50 vehicles at once give one confirmed incident, every warned car warned once | `scripts/load_test.py` |
| Six abuse cases on the live message rules and stop handling: five refused or dropped, one (a fake 2286 expiry) accepted but corrected by the server | `scripts/abuse_check.py` |
| What runs on AWS right now | `docs/AWS_EVIDENCE.md` |
