# Kohra Alert: demo video script (under 3:00)

**Logline:** In fog, one crash becomes ten because the drivers behind cannot see the stopped vehicles. Kohra
Alert tells exactly those drivers, out loud, within seconds, and stays silent when it is not sure.

**Story arc:** a real night (hook) -> why seeing is not enough (stakes) -> the gap nobody fills -> a real device on real AWS
(proof) -> who does NOT get warned (trust) -> AWS doing real work (build) -> honest limits (credibility) -> who it
is for (impact).

**Rules for this video**
- Every number on screen is either from `docs/SOURCES.md` or measured by us. The only measured time is the cloud time
  in `docs/latency.md`; present it as cloud time. The phone-to-phone figure is 1.0 s median and 1.6 s p95 over 20 runs on Wi-Fi.
- Never film while driving. The device lies on a table and replays a trace; say so on screen.
- The proof shot uses one Android device; the two stopped vehicles come from a laptop. Say exactly that.
- Never say "prevents crashes" or "saves lives". Say "warns the drivers behind" and "measured".
- The AWS console must be on screen for at least 30 seconds (2:05 to 2:35 below).
- Narration: about 330 words. Speak slowly and leave the silences marked `(pause)`: the demo needs room to breathe.

---

## The script

| Time | On screen | Narration (voice-over) | On-screen text |
|---|---|---|---|
| **0:00 to 0:10** | Black. Slow fade into grey fog footage (stock or phone footage of fog, not a crash). Faint, distant horn. | *(pause, 2 s)* "Sixteenth of December, 2025. Four-thirty in the morning. The Yamuna Expressway, near Mathura." | `16 Dec 2025, about 4:30 am` |
| **0:10 to 0:22** | Two or three newspaper headline stills, blurred except the headline. | "The fog is so thick a driver can see about ten metres. One vehicle stops. The next one hits it. Then the next. Buses catch fire. The toll rises to nineteen dead." | `Mathura: 19 dead, 80 injured (HT, 18 Dec 2025)` |
| **0:22 to 0:30** | Second headline: Nuh. | "The day before, near Nuh: eighteen vehicles, one after another, in fifteen minutes." | `Nuh, 15 Dec 2025: ~18 vehicles in 15 min, visibility 10-15 m` |
| **0:30 to 0:45** | Simple animation: a 10 m bar (what you can see) next to a 67 m bar (what you need to stop at 75 km/h). | "Here is the problem. At the winter speed limit, a car needs about sixty-seven metres to stop. In this fog, the driver sees ten. *(pause)* It is not the first crash that kills. It is the fifteen minutes after it, as car after car arrives, blind." | `75 km/h: ~67 m to stop. You can see 10-15 m. (our calculation: 1.5 s reaction, 6 m/s2)` |
| **0:45 to 0:58** | Three small cards: Signboards / Maps / Telecom alerts, each with "zones, jams, known spots". Then a fourth card lights up: "a vehicle that stopped 30 seconds ago, ahead of YOU". | "Signboards, maps and telecom alerts warn about fog zones and traffic jams. Nobody tells the driver behind that a vehicle stopped in front of them thirty seconds ago. *(pause)* That is the gap." | |
| **0:58 to 1:02** | Title card. | "This is Kohra Alert." | **Kohra Alert** - stop one crash becoming ten |
| **1:02 to 1:45** | Split screen: the laptop sending the two stops (left), the device on a table (right). Caption fixed for the whole segment. | "A simulated bus on the Delhi-Mumbai Expressway brakes hard and stops. *(pause)* A second vehicle stops behind it. AWS confirms the incident. *(pause)* This tablet is replaying the drive of a car two kilometres back, on the same side of the road." *(let the spoken alert play in full, no narration over it)* "No tap. No looking at a screen. Just a clear voice, and the map shows where." | Fixed: `Replayed drive - real device - real AWS - stopped vehicles simulated`. During the alert: `"Careful! Vehicles stopped 2 km ahead. Reduce speed."`. After: `Cloud decision: 113 ms median (server time, 50 trials)` |
| **1:45 to 2:05** | Terminal output of `cloud_smoke.py`: its decision log, with the refusal of C (opposite carriageway) highlighted. | "Just as important is who is NOT warned. A phone on the other carriageway: denied, wrong carriageway. When GPS is poor or the road is unclear, denied too. A stop at a toll plaza is ignored. *(pause)* When Kohra Alert is not sure, it stays silent, and it writes down why." | `DENY  F-WRONG-CARRIAGEWAY` / `ALLOW`, then `DENY  F-DUPLICATE` |
| **2:05 to 2:35** | AWS console, real account: (1) IoT Core MQTT test client showing a `kohra/alert/...` message, (2) Step Functions run graph for the incident, (3) the eight Cedar policy files in `policies/`, (4) the latency table from `docs/latency.md`. | "Under the hood, it is all AWS. IoT Core carries every phone's position. A Lambda works out which carriageway the stop is on. Step Functions runs each incident, from possible, to confirmed, to closed. And every single alert must pass the Cedar policies: seven rules that refuse, one that allows. If a check cannot run, nothing is sent." | `Cloud decision: p50 113 ms, p95 283 ms, 50 trials` |
| **2:35 to 2:47** | Backtest chart from `docs/backtest.csv`: Nuh morning visibility line under 1,000 m from 04:00 to 08:00; Mathura line flat at 8,640 m. | "Would it have known about the fog? For the Nuh morning, the forecast said yes. For Mathura, it said no. *(pause)* So a forecast only suggests Fog Drive. The driver's own switch always works." | `Forecast model output, not an observation (Open-Meteo)` |
| **2:47 to 3:00** | Card with two columns: Real / Simulated. Then the closing title. | "What's real: the app on this device, the network, AWS, every decision, the cloud time. What's simulated: the other vehicles and the road traces. It only helps vehicles that carry it, so we start with bus and truck fleets, where one operator covers every vehicle on day one. *(pause)* Kohra Alert. Stop one crash becoming ten." | Real: app, network, AWS, decisions, cloud timing. Simulated: other vehicles, road traces. Then: repo link |

---

## Narration only (for the voice recording)

Read at a calm pace. About 330 words.

> Sixteenth of December, 2025. Four-thirty in the morning. The Yamuna Expressway, near Mathura.
>
> The fog is so thick a driver can see about ten metres. One vehicle stops. The next one hits it. Then the next.
> Buses catch fire. The toll rises to nineteen dead.
>
> The day before, near Nuh: eighteen vehicles, one after another, in fifteen minutes.
>
> Here is the problem. At the winter speed limit, a car needs about sixty-seven metres to stop. In this fog, the
> driver sees ten. It is not the first crash that kills. It is the fifteen minutes after it, as car after car
> arrives, blind.
>
> Signboards, maps and telecom alerts warn about fog zones and traffic jams. Nobody tells the driver behind that a
> vehicle stopped in front of them thirty seconds ago. That is the gap.
>
> This is Kohra Alert.
>
> A simulated bus on the Delhi-Mumbai Expressway brakes hard and stops. A second vehicle stops behind it. AWS
> confirms the incident. This tablet is replaying the drive of a car two kilometres back, on the same side of the
> road.
>
> *(The spoken alert plays.)*
>
> No tap. No looking at a screen. Just a clear voice, and the map shows where.
>
> Just as important is who is not warned. A phone on the other carriageway: denied, wrong carriageway. When GPS is
> poor or the road is unclear, denied too. A stop at a toll plaza is ignored. When Kohra Alert is not sure, it stays
> silent, and it writes down why.
>
> Under the hood, it is all AWS. IoT Core carries every phone's position. A Lambda works out which carriageway the
> stop is on. Step Functions runs each incident, from possible, to confirmed, to closed. And every single alert must
> pass the Cedar policies: seven rules that refuse, one that allows. If a check cannot run, nothing is sent.
>
> Would it have known about the fog? For the Nuh morning, the forecast said yes. For Mathura, it said no. So a
> forecast only suggests Fog Drive. The driver's own switch always works.
>
> What's real: the app on this device, the network, AWS, every decision, the cloud time. What's simulated: the other
> vehicles and the road traces. It only helps vehicles that carry it, so we start with bus and truck fleets, where one
> operator covers every vehicle on day one.
>
> Kohra Alert. Stop one crash becoming ten.

---

## What to record (capture list)

| # | Clip | How | Length |
|---|---|---|---|
| 1 | Fog footage for the opening | Stock footage with a licence, or your own phone filming fog from a parked spot. No crash footage | 15 s |
| 2 | Headline stills (Mathura, Nuh) | Screenshots of the articles in `docs/SOURCES.md`, headline only | 2 stills |
| 3 | Physics bars | One slide: 10 m bar vs 67 m bar | 1 slide |
| 4 | Device run (the hero shot) | Device flat on a table, laptop beside it, overhead camera. Tap **Replay as approaching vehicle**, then run `python scripts/cloud_smoke.py --drive-device`; the warning comes about 80 s after the tap. Record 3 takes | 60 s |
| 5 | The map | Red marker and "Stopped vehicles about here" right after the warning (shown for 2 minutes) | in clip 4 |
| 6 | The refusal | `python scripts/cloud_smoke.py` and screen-record its decision log in the terminal: C refused, wrong carriageway | 20 s |
| 7 | AWS console | Screen recording, region ap-south-1: IoT test client subscribed to `kohra/alert/#`, the Step Functions execution graph of the incident, Lambda list, the `policies/` folder. Hide the account ID (crop or blur) | 40 s |
| 8 | Latency table | `docs/latency.md`, written by `scripts/cloud_latency.py` | 10 s |
| 9 | Backtest chart | Plot `docs/backtest.csv` (Nuh 15 Dec and Mathura 16 Dec) | 1 slide |
| 10 | Real vs simulated card, closing card | Slides | 2 slides |

## Sound

- Narration: record in a quiet room, phone close to the mouth, no music under the first 10 seconds except the faint horn.
- The spoken alert must be heard clearly: record it with a phone held near the device, and add the clean
  clip under it in the edit. Subtitle it in English.
- Music: one quiet, low track from 0:45 to 2:47 only, ducked under the narration. Royalty-free.

## Fact check before publishing

| Line | Source | Status |
|---|---|---|
| Mathura, 16 Dec 2025, about 4:30 am | SOURCES.md [4][5]; research: some reports say 3:40 am | Re-check the time |
| Toll rose to 19 dead, 80 injured | Hindustan Times, 18 Dec 2025 (research pass) | Re-open the article |
| Nuh, ~18 vehicles in 15 min, visibility 10-15 m | SOURCES.md [6] | Confirmed with caveats |
| 67 m to stop at 75 km/h | Our calculation, `scripts/physics.py` (1.5 s, 6 m/s2) | Say "our calculation" on screen |
| Forecast said yes for Nuh, no for Mathura | `docs/backtest.csv` (Open-Meteo historical forecast, 18 Dec 2026 run) | Model output, not an observation |
| Cloud decision time | `docs/latency.md` (server timestamps, 50 trials) | Cloud only |
| Stop to sound, two real devices | `docs/latency.md` (20 runs, Wi-Fi) | Median 1.0 s, p95 1.6 s, range 0.7 to 2.4 s; replayed drives |

## Title, thumbnail, description

- **Title:** Kohra Alert: warning the drivers behind a stop in fog, in seconds | AWS Winter Hacks 2026
- **Thumbnail:** grey fog, a red brake light, the words "10 metres" in large white text.
- **Description:** one line, the repo link, and the line "Replayed drives on a real device with real AWS. The other
  vehicles and road traces are simulated."
- Upload as **public or unlisted**, then open the link in a signed-out browser to check it plays.
