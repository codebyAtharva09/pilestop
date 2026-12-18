# Kohra Alert: demo video script (under 3:00)

**Logline:** In fog, one crash becomes ten because the drivers behind cannot see the stopped vehicles. Kohra
Alert tells exactly those drivers, out loud, within seconds, and stays silent when it is not sure.

**Story arc:** a real night (hook) -> why seeing is not enough (stakes) -> the gap nobody fills -> two real phones
(proof) -> who does NOT get warned (trust) -> AWS doing real work (build) -> honest limits (credibility) -> who it
is for (impact).

**Rules for this video**
- Every number on screen is either from `docs/SOURCES.md` or measured by us. `[MEASURE]` means: fill in only from
  `python scripts/latency_report.py` after the 50-trial run. If the run is not done, cut the line, never guess.
- Never film while driving. Phones lie on a table and replay traces; say so on screen.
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
| **1:02 to 1:45** | Split screen: Phone A (left), Phone B (right), a stopwatch in the middle, dashboard map on top. Caption fixed for the whole segment. Phone B screen is OFF. | "Phone A plays a bus on the Delhi-Mumbai Expressway, replaying a simulated drive at highway speed. It brakes hard and stops. *(pause)* A second, simulated vehicle stops behind it. AWS confirms the incident. *(pause)* Phone B is one point eight kilometres back, on the same side of the road. Its screen is off." *(let the spoken alert play in full, no narration over it)* "No tap. No looking at a screen. Just a clear voice, and the map shows where." | Fixed: `Replayed drive - real phones - real AWS`. During the alert: `"Careful! Vehicles stopped 2 km ahead. Reduce speed."`. After: `Stop to voice on phone B: [MEASURE] s` |
| **1:45 to 2:05** | Dashboard decision log, three rows highlighting one by one. Phone C (opposite carriageway) stays silent on screen. | "Just as important is who is NOT warned. A phone on the other carriageway: denied, wrong carriageway. A phone on the service road: denied, road unclear. A stop at a toll plaza: ignored. *(pause)* When Kohra Alert is not sure, it stays silent, and it writes down why." | `DENY  F-WRONG-CARRIAGEWAY` / `DENY  F-AMBIGUOUS-ROAD` / `toll plaza: no incident` |
| **2:05 to 2:35** | AWS console, real account: (1) IoT Core MQTT test client showing a `kohra/alert/...` message, (2) Step Functions run graph for the incident, (3) Verified Permissions policy store with the eight Cedar policies, (4) CloudWatch latency chart. | "Under the hood, it is all AWS. IoT Core carries every phone's position. A Lambda snaps the stop to the road with Amazon Location. Step Functions runs each incident, from possible, to confirmed, to closed. And every single alert must pass a Cedar policy in Verified Permissions: seven rules that refuse, one that allows. If the policy service cannot answer, nothing is sent." | `p50 [MEASURE] s, p95 [MEASURE] s over 50 trials on 4G` |
| **2:35 to 2:47** | Backtest chart from `docs/backtest.csv`: Nuh morning visibility line under 1,000 m from 04:00 to 08:00; Mathura line flat at 8,640 m. | "Would it have known about the fog? For the Nuh morning, the forecast said yes. For Mathura, it said no. *(pause)* So a forecast only suggests Fog Drive. The driver's own switch always works." | `Forecast model output, not an observation (Open-Meteo)` |
| **2:47 to 3:00** | Card with two columns: Real / Simulated. Then the closing title. | "What's real: two phones, the network, AWS, every decision, the measured time. What's simulated: the other vehicles and the road traces. It only helps vehicles that carry it, so we start with bus and truck fleets, where one operator covers every vehicle on day one. *(pause)* Kohra Alert. Stop one crash becoming ten." | Real: phones, network, AWS, decisions, timing. Simulated: other vehicles, road traces. Then: repo link |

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
> Phone A plays a bus on the Delhi-Mumbai Expressway, replaying a simulated drive at highway speed. It brakes hard
> and stops. A second, simulated vehicle stops behind it. AWS confirms the incident. Phone B is one point eight kilometres back, on the same side
> of the road. Its screen is off.
>
> *(The spoken alert plays.)*
>
> No tap. No looking at a screen. Just a clear voice, and the map shows where.
>
> Just as important is who is not warned. A phone on the other carriageway: denied, wrong carriageway. A phone on
> the service road: denied, road unclear. A stop at a toll plaza: ignored. When Kohra Alert is not sure, it stays
> silent, and it writes down why.
>
> Under the hood, it is all AWS. IoT Core carries every phone's position. A Lambda snaps the stop to the road with
> Amazon Location. Step Functions runs each incident, from possible, to confirmed, to closed. And every single alert
> must pass a Cedar policy in Verified Permissions: seven rules that refuse, one that allows. If the policy service
> cannot answer, nothing is sent.
>
> Would it have known about the fog? For the Nuh morning, the forecast said yes. For Mathura, it said no. So a
> forecast only suggests Fog Drive. The driver's own switch always works.
>
> What's real: two phones, the network, AWS, every decision, the measured time. What's simulated: the other vehicles
> and the road traces. It only helps vehicles that carry it, so we start with bus and truck fleets, where one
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
| 4 | Two-phone run (the hero shot) | Phones flat on a table, stopwatch app on a laptop between them, overhead camera. Run `python replay/replay.py --scenario I1 --trials 1`. Record 3 takes, keep the best | 60 s |
| 5 | Phone B screen off | Show the screen is off before the alert, then wakes | in clip 4 |
| 6 | Negative cases | Run N2 (opposite carriageway), N3 (service road), N1 (toll plaza); screen-record the dashboard decision log | 3 x 15 s |
| 7 | AWS console | Screen recording, signed in, region ap-south-1: IoT test client subscribed to `kohra/alert/#`, the Step Functions execution graph of the incident, Verified Permissions policies list, CloudWatch metric `Kohra/E2ELatencyMs` p50/p95. Hide the account ID (crop or blur) | 40 s |
| 8 | Latency chart | Only after the 50-trial run (`scripts/latency_report.py`) | 10 s |
| 9 | Backtest chart | Plot `docs/backtest.csv` (Nuh 15 Dec and Mathura 16 Dec) | 1 slide |
| 10 | Real vs simulated card, closing card | Slides | 2 slides |

## Sound

- Narration: record in a quiet room, phone close to the mouth, no music under the first 10 seconds except the faint horn.
- The spoken alert from phone B must be heard clearly: record it with a second phone near phone B, and add the clean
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
| Stop-to-voice time | `[MEASURE]` from the 50-trial run | Not measured yet |

## Title, thumbnail, description

- **Title:** Kohra Alert: warning the drivers behind a stop in fog, in seconds | AWS Winter Hacks 2026
- **Thumbnail:** grey fog, a red brake light, the words "10 metres" in large white text.
- **Description:** one line, the repo link, and the line "Replayed drives on real phones with real AWS. The other
  vehicles and road traces are simulated."
- Upload as **public or unlisted**, then open the link in a signed-out browser to check it plays.
