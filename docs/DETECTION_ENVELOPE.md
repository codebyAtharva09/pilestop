# What the stop rule detects, and what it does not

This is a measured description of the **current** thresholds. It does not change them. The numbers come from
`android/core/src/test/kotlin/org/kohra/StopEnvelopeTest.kt`, which runs the real `StopDetector` on synthetic 1 Hz speed
profiles (30 s at a steady speed, a straight-line braking to 0, then 15 s at rest). Nothing here was measured on a road or on a
real phone's location provider.

## The rule, in one paragraph

A stop fires (`DROP_4S`) when the reported speed has been at least **50 km/h for 10 s** and then falls to **10 km/h or less within
4 s of the last fix at 50 km/h or more**. A second rule in the code (`HOLD_10S`, 40 km/h to 5 km/h held for 10 s) rarely fires in practice, because it needs the reading just before the standstill to be 40 km/h or more; do not count on it. Both need good GPS and a
position outside toll, fuel and rest-area zones. One stop only plays a soft chime (`POSSIBLE`); the spoken warning needs a second
stop or an SOS.

## What it detects (speed as reported, no smoothing)

- **Hard and emergency braking: detected.** Any stop from 60, 75, 100 or 120 km/h in 1 to 4 seconds (deceleration of about
  4 to 33 m/s2) fires. Stops over 5 to 6 seconds fire as well, with a ragged edge because the rule works on one-second samples.
- **Firm braking from high speed: detected, and may be a false positive.** 100 km/h to 0 over 8 to 10 seconds (2.8 to 3.5 m/s2)
  fires, because its last four seconds go from 50 to under 10 km/h. This is ordinary hard braking for a queue, not only a crash.
  That is why one stop is a chime, not a spoken warning, and why the second stop or SOS matters.
- **Gentle braking: not detected.** Braking over 15 seconds or more does not fire at any of the four speeds, so ordinary slowing for
  a toll or a junction does not raise an alert.

## What it misses

- **A speed signal that lags.** If a location provider smooths the speed, the drop is stretched and the rule stays silent. On the
  emulator, a 3-second stop took about 8 seconds to show as stopped and was missed, while a sharp stop passed through unchanged.
  The third table below is an illustrative first-order model of such a lag (time constant 3 s): it misses everything, even a sharp stop.
  We have not measured a real phone, so we do not know which of these a real phone is closer to.
- **A slow stop in a pile-up.** A vehicle that is already slowing before the crash, or that stops over more than about 6 to 8 seconds,
  is outside the envelope even though it may be a real hazard.

## Why the thresholds were not loosened

Widening the window (more than 4 s) or lowering the 50 km/h entry speed would catch more gradual stops, and would also let
more ordinary braking through. Because the rule already fires on firm braking from high speed, a looser rule would mean more single
stops, more chimes and more pairs of unrelated stops confirming each other. Where the balance should sit is a question for data from
real vehicles and real phones, not for the synthetic profiles here.

## How to get that data (not done)

1. Record the speed the app actually receives (`FusedSource`) on a few real phones during controlled braking in a safe,
   empty place (never on a public road for an experiment, and never while someone is driving the experiment).
2. Record the same for ordinary driving, including queues and toll approaches, to see how often firm braking happens.
3. Replay both through `StopDetector` and pick the window that keeps the miss rate and the false-chime rate at a level the team can defend.

## The tables

Each cell is the rule that fired (`DROP_4S`) or `no`. "decel" is the average deceleration in m/s2 for 60, 75, 100 and 120 km/h.

### Speed as reported, no smoothing

| Time to stop | from 60 km/h | from 75 km/h | from 100 km/h | from 120 km/h |
|---|---|---|---|---|
| 1 s (decel 16.7/20.8/27.8/33.3 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 2 s (decel 8.3/10.4/13.9/16.7 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 3 s (decel 5.6/6.9/9.3/11.1 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 4 s (decel 4.2/5.2/6.9/8.3 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 5 s (decel 3.3/4.2/5.6/6.7 m/s2) | no | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 6 s (decel 2.8/3.5/4.6/5.6 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 8 s (decel 2.1/2.6/3.5/4.2 m/s2) | no | no | **DROP_4S** | **DROP_4S** |
| 10 s (decel 1.7/2.1/2.8/3.3 m/s2) | no | no | **DROP_4S** | no |
| 15 s (decel 1.1/1.4/1.9/2.2 m/s2) | no | no | no | no |
| 20 s (decel 0.8/1.0/1.4/1.7 m/s2) | no | no | no | no |

### Speed smoothed by the location provider, time constant 1 s

| Time to stop | from 60 km/h | from 75 km/h | from 100 km/h | from 120 km/h |
|---|---|---|---|---|
| 1 s (decel 16.7/20.8/27.8/33.3 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 2 s (decel 8.3/10.4/13.9/16.7 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 3 s (decel 5.6/6.9/9.3/11.1 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 4 s (decel 4.2/5.2/6.9/8.3 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 5 s (decel 3.3/4.2/5.6/6.7 m/s2) | **DROP_4S** | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 6 s (decel 2.8/3.5/4.6/5.6 m/s2) | no | **DROP_4S** | **DROP_4S** | **DROP_4S** |
| 8 s (decel 2.1/2.6/3.5/4.2 m/s2) | no | no | **DROP_4S** | **DROP_4S** |
| 10 s (decel 1.7/2.1/2.8/3.3 m/s2) | no | no | no | **DROP_4S** |
| 15 s (decel 1.1/1.4/1.9/2.2 m/s2) | no | no | no | no |
| 20 s (decel 0.8/1.0/1.4/1.7 m/s2) | no | no | no | no |

### Speed smoothed, time constant 3 s

| Time to stop | from 60 km/h | from 75 km/h | from 100 km/h | from 120 km/h |
|---|---|---|---|---|
| 1 s (decel 16.7/20.8/27.8/33.3 m/s2) | no | no | no | no |
| 2 s (decel 8.3/10.4/13.9/16.7 m/s2) | no | no | no | no |
| 3 s (decel 5.6/6.9/9.3/11.1 m/s2) | no | no | no | no |
| 4 s (decel 4.2/5.2/6.9/8.3 m/s2) | no | no | no | no |
| 5 s (decel 3.3/4.2/5.6/6.7 m/s2) | no | no | no | no |
| 6 s (decel 2.8/3.5/4.6/5.6 m/s2) | no | no | no | no |
| 8 s (decel 2.1/2.6/3.5/4.2 m/s2) | no | no | no | no |
| 10 s (decel 1.7/2.1/2.8/3.3 m/s2) | no | no | no | no |
| 15 s (decel 1.1/1.4/1.9/2.2 m/s2) | no | no | no | no |
| 20 s (decel 0.8/1.0/1.4/1.7 m/s2) | no | no | no | no |

