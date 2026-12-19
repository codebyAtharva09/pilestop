# Recording runbook for the demo video

Use this with [VIDEO_SCRIPT.md](VIDEO_SCRIPT.md). Everything below was run on this stack; nothing here needs a new
purchase. Record the screen with the phone's own recorder (or `adb exec-out screenrecord`) and the laptop with any
screen recorder. Hide the AWS account id in every console shot (crop or blur).

## Before you start (10 minutes)

1. Charge the phone and the tablet above 50 %. Plug the tablet in during recording.
2. Install the latest APK on both (`adb install -r app/build/outputs/apk/debug/app-debug.apk`), open the app,
   accept the privacy text, allow location and notifications, and finish the battery steps on the phone.
3. Tap **START FOG DRIVE** on both. Both must say **Connected**. The replay buttons are no longer on the main screen: scroll to the bottom and tap **Test tools (demo and QA)** on both devices once. (The coverage card will say "Outside the supported roads" until a replay starts: that is correct, the phones are on a table.)
   If you want the video to show the 19 Dec changes (outbox retry, first warning before Step Functions, stricter checks, fog freshness), deploy first with `deploy.ps1` and run `python scripts/cloud_smoke.py`; until then the stack is the 18 Dec build and the video must not claim those changes.
4. Open these tabs in the AWS console (region ap-south-1) and the browser: IoT Core MQTT test client subscribed to
   `kohra/alert/#`; Step Functions executions; Lambda functions list; CloudWatch alarms; the public API
   `/status` and `/decisions` (the address is printed at the end of `cdk deploy`, on the line ending `ViewApiUrl...`, and is saved in `cdk-outputs.json`).
5. Wait one minute after any deploy before recording.

## The take (about 2 minutes of footage)

| Step | What to do | What the viewer sees |
|---|---|---|
| 1 | Show both devices side by side, flat on a table. Say that both are replaying a recorded drive. | Two screens, **REPLAY** badge visible |
| 2 | In **Test tools**, tap **Replay stop trace** on the tablet and **Replay as approaching vehicle** on the phone, at the same moment. | Speed numbers moving on both; the coverage card turns to "On Delhi-Mumbai Expressway (Nuh stretch)" |
| 3 | About 35 seconds later the tablet's vehicle has stopped. Tap **SOS** on the tablet. | Speed 0, SOS button live |
| 4 | About one second later the phone shows the red full-screen warning and speaks. | Warning, voice, then the map with the red marker and the distance counting down |
| 5 | Switch to the AWS console tabs: MQTT test client message, the Step Functions run, the Lambda list. | AWS doing the work |
| 6 | Show `/decisions` in the browser: ALLOW for the phone behind, DENY with a reason for the others, `replay: true`. | The refusals and why |
| 7 | Show `docs/latency.md`. | The measured numbers |

Take 3 takes and keep the best. Do not film while driving, and say on screen that the drives are replayed.

## Commands to have ready in a terminal

```
python scripts/cloud_smoke.py            # the backend decisions without a phone: one phone warned, one refused
python scripts/abuse_check.py            # six cases: five refused or dropped, one forged expiry accepted but corrected by the server
python scripts/load_test.py              # 50 vehicles at once
python scripts/latency_report.py         # phone-to-phone timing from the Trials table (device trials only; cloud-only timing is cloud_latency.py)
```

## If something goes wrong

- **No warning on the phone:** check both say Connected, and that the phone's screen is on. Wait 60 s after a deploy.
- **A button is not found by a script:** scroll the phone's screen so the buttons are visible.
- **The warning says 500 m or 3000 m, not 2000 m:** the distance depends on the replay timing. Any distance is fine.
