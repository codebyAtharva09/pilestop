# Hindi Warning Review

> **Note (18 Dec):** the app and its voice clips are now in English. This review is kept for a future Hindi option.

> **Status: AI review, not native-speaker approval.**  
> A native Hindi speaker on the team should review these sentences and fill in or confirm the **OK / change to** column before final audio rendering.

Source of spoken clips: [`scripts/render_clips.py`](../scripts/render_clips.py) (Amazon Polly, voice `Kajal`, `neural`, `hi-IN`).

## Spoken Alert Clips (`CONFIRMED`)

| Clip ID | Distance | Current sentence (`scripts/render_clips.py`) | AI review (grammar & clarity) | OK / change to |
|---|---|---|---|---|
| `confirmed_500` | 500 m | सावधान! आगे 500 मीटर पर वाहन रुके हैं। गति कम करें। | Understandable and clear; avoids *"turant"* (which could trigger sudden braking). Slightly more natural phrasing: `सावधान! आगे 500 मीटर पर वाहन रुके हुए हैं। कृपया गति कम करें।` | TODO (native speaker) |
| `confirmed_1000` | 1 km | सावधान! आगे 1 किलोमीटर पर वाहन रुके हैं। गति कम करें। | Understandable and clear. Slightly more natural phrasing: `सावधान! आगे 1 किलोमीटर पर वाहन रुके हुए हैं। कृपया गति कम करें।` | TODO (native speaker) |
| `confirmed_2000` | 2 km | सावधान! आगे 2 किलोमीटर पर वाहन रुके हैं। गति कम करें। | Understandable and clear. Slightly more natural phrasing: `सावधान! आगे 2 किलोमीटर पर वाहन रुके हुए हैं। कृपया गति कम करें।` | TODO (native speaker) |
| `confirmed_3000` | 3 km | सावधान! आगे 3 किलोमीटर पर वाहन रुके हैं। गति कम करें। | Understandable and clear. Slightly more natural phrasing: `सावधान! आगे 3 किलोमीटर पर वाहन रुके हुए हैं। कृपया गति कम करें।` | TODO (native speaker) |

## Notes

- **`possible_chime` (`POSSIBLE` level):** Plays a synthesised 250 ms two-tone chime only (no spoken Hindi voice), so a single unconfirmed stop does not trigger an urgent voice warning.
- **Suggested phrasing:** Using `वाहन रुके हुए हैं। कृपया गति कम करें।` sounds slightly more natural in spoken Hindi while keeping the calm, non-startling instruction to reduce speed rather than brake hard. Keep `hi-IN` in Polly so numerals (`500`, `1`, `2`, `3`) are read in Hindi.
