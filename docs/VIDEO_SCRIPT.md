# Demo video: "Stop the second crash" (2:55)

Judges score **only the video and the repo**, the video must be **under three minutes**, on **YouTube (public or
unlisted)**, and must **show AWS being used**. Shape: a one-line hook, a person on camera, two real devices doing the
thing with captions, the AWS tour, an honest close.

**Cast:** one narrator on camera (**N**). One helper's hands for the devices.
**Opening:** open the animation in a browser, press F11, start screen recording (Windows: Win+Alt+R), click **Play**.

**Devices:** tablet = the car that stops (**A**). Phone = the car 2 km behind (**B**).

## The hostel setup (no car needed)

- **The road:** two or three sheets of paper taped in a line on a desk, two lanes drawn with a marker. Label one end
  "2 km" apart, and write "table model, not to scale".
- **A:** the other phone or tablet, lying at the far end of the road, with a matchbox or paper truck beside it.
- **B:** your phone at the near end, standing against a book like a dashboard mount, screen to the camera.
- **A clock:** any second screen showing the time with seconds, in frame.
- **Camera:** a third phone on a stack of books, or a friend holding one still. One take for the whole demo.
- **Sound:** switch the fan off, close the door. The alarm must be heard clearly.
- **Optional:** both devices on mobile data with Wi-Fi off. Try it first; it has not been tested.

## Script

| Time | On screen | N says | Caption |
|---|---|---|---|
| **0:00 to 0:22** | The cartoon, `submission/intro_animation.html`, full screen (it says "Illustration, not footage") | "Winter. Fog. A car stops, and the truck behind cannot see it. In December 2025 this became pile-ups near Nuh and Mathura. The first stop we cannot undo. The second crash we can try to stop." | (built into the animation) |
| **0:22 to 0:40** | N on camera, phone in hand, showing the home screen | "The driver in that cartoon we call Ramesh. This is what would be on his phone: Kohra Alert. No destination to type. No report to file. You tap Start once, and it stays quiet until it has something to tell you." Tap **Start Fog Drive**. | Ramesh is an illustration. One tap, then silent. |
| **0:40 to 0:52** | The paper road, both devices and the clock in one frame, REPLAY badges visible. Hands start both replays, then leave the frame | "We can't recreate a pile-up safely, so we replay the drive. The devices, the cloud and the warning are real. The far one is a car about to brake hard. The near one is Ramesh, two kilometres behind." | Replayed drives. Real phones. Real AWS. |
| **0:52 to 1:20** | Hands off. The tablet's speed falls to zero. The phone chimes and says "Traffic ahead may be slow" | "Watch the tablet. It stops." Pause. Let the chime play. "Nobody touched anything. The phone behind already knows." | No button pressed |
| **1:20 to 1:45** | Hand taps **SOS** on the tablet. The phone turns red and speaks. Then the map, distance counting down | "Now the stopped driver sends an SOS, and a chime becomes an alarm." Then stay silent while the phone speaks. | Confirmed: full alarm |
| **1:45 to 1:55** | N on camera holding the red screen up | "One stop is a hint. Two stops, or an SOS, is a warning. That is how we avoid shouting at drivers for nothing." | Built to stay quiet |
| **1:55 to 2:05** | IoT Core MQTT test client, the `kohra/alert/...` message arriving | "Here is that warning passing through AWS IoT Core." | AWS IoT Core |
| **2:05 to 2:18** | Lambda list, then the Step Functions execution graph | "Lambda decides what the stop means and who is behind it. Step Functions keeps checking while the incident is open." | Lambda, Step Functions |
| **2:18 to 2:30** | `/decisions` in the browser, zoomed on one ALLOW and one DENY | "A Cedar policy decides every alert, and writes down why. Wrong side of the road? No warning." | Every decision has a reason |
| **2:30 to 2:40** | CloudWatch dashboard, then the latency table | "In twenty runs on two devices over Wi-Fi, stop to sound took under a second at the median." | 0.98 s median, 20 runs, Wi-Fi |
| **2:40 to 2:55** | N on camera, then the repo name | "It only warns phones that carry the app, it catches hard braking and not gentle braking, and it has not been tested in a moving vehicle. So we start with bus and truck fleets. Kohra Alert. Stop the second crash." | STOP THE SECOND CRASH |

## Rules for the recording

- Total under **3:00**. Check the uploaded length.
- AWS console on screen for at least 30 seconds (1:55 to 2:35). Blur or crop the account id.
- Never film while driving or act out a stop on a road. Keep the "replayed drives" caption up through the demo.
- Do not say "prevents crashes" or "saves lives". The slogan is the aim; the narration says what was measured.
- Zoom in on every console shot until the text is readable on a phone screen. No full-page diagrams.
- No dead air longer than 3 seconds except while the warning is speaking.
- Record the demo part in one take with the camera over the desk, plus screen recordings on both devices. Do 3 takes.
- Voice-over calm and slow, in a quiet room. Subtitles on.

## Rehearse first

The 1:20 beat depends on the SOS button being live: the tablet's replay must have reached speed 0 and both devices must
show **Connected**. Run the whole demo part twice before recording. See [DEMO_RUNBOOK.md](DEMO_RUNBOOK.md).

## Before you upload

1. Watch it once with the sound off: can you still tell what happened?
2. Upload as **unlisted** or public. Title: `Kohra Alert: stop the second crash | AWS Winter Hacks 2026`.
3. Open the link signed out and check it plays and is under 3:00.
4. Put the link in the README and in the submission form.

## Numbers you may quote

| Claim | Source |
|---|---|
| Stop to sound, two real devices over Wi-Fi: median 0.98 s, p95 1.56 s, 20 runs (measured 18 Dec, with SOS) | `docs/latency.md` |
| Inside AWS: median 113 ms, p95 283 ms, 50 trials (warm) | `docs/latency.md` |
| Nuh and Mathura figures; reports conflict, so say "about" and "reported" | `docs/SOURCES.md` |
| What runs on AWS right now | `docs/AWS_EVIDENCE.md` |
