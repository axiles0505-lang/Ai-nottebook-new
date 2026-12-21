# AI Health — release acceptance and upgrade checklist

Scope: feature/ai-health-1.6 only. Debug preview is not a production release.

## Confirmed CI as of 2026-12-21

- Android run [50739479761](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50739479761): success, version 1.6.0; morning overview and personal baselines.
- Gateway run [50740230711](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50740230711): success, synthetic fixtures.
- Android 1.6.1 run 50743998840: compilation succeeded; verifier failed to parse the V2 signer certificate output. Fix 11dcf2fecca65d336bce4a4392897c68d5e370bc. Follow-up run [50746555800](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50746555800): success, APK and verification artifacts published. Actual signer continuity remains unverified.
- Foreground refresh commit 33c52a75d91bf28d2399b6f333020a02e98e7824: [run 50747963904](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50747963904) in progress; device tests pending.

## Upgrade safety — required before claiming compatibility

1. Preserve existing installation; do not uninstall or clear storage to force an upgrade.
2. Obtain the actual previous APK and the candidate APK. Verify both with `apksigner verify --verbose --print-certs`.
3. Compare signing certificate SHA-256 fingerprints, package IDs and version codes. Expected package: com.tt.aihealth.preview15; prior code 7, candidate code 8. A valid signature alone is not evidence that the two signatures match.
4. If fingerprints differ, stop. Do not distribute the candidate as an in-place update. Do not publish private signing keys. Recover the previous signing key securely if it exists; otherwise document a separate, explicitly agreed migration.
5. On a test handset, verify an in-place install, preservation of selected theme, source, manual model, and Health Connect permission state. Record pass/fail without copying health values or secrets.
6. Verify artifact SHA-256 against the generated verification archive, and log source commit and run ID.

## Device acceptance — not yet executed

| Scenario | Expected behavior |
|---|---|
| Initial open with permissions denied | Clear permission action; no invented metrics |
| Partial grants | Missing permissions distinguished from missing records and read errors |
| Both origins available | Separate provenance; no double counting |
| One origin unavailable | Other origin still readable |
| Return from manufacturer or system settings | Refresh when stale, without overlapping reads or looping permission prompts |
| Switch source or period | Correct data and dates; 7/14/28 days |
| Dark/light mode, large text, narrow screen | No clipped numbers; readable contrast and labels |
| Missing days, single observation, zero steps | Gaps remain missing; actual zero stays zero |
| Personal baseline | At least three earlier observations from same origin; latest excluded |
| Offline assistant | Clearly identified local statistics; no network request |
| Cloud assistant | Consent preview; no request before confirmation; no data in logs |
| Failed refresh or provider unavailable | Explicit state; no silent claim of fresh data |

## Next engineering task

Foreground-only refresh with a five-minute cooldown and opt-out is implemented, pending CI and device tests. Next: reduce the maximum 56 individual daily aggregation calls for steps and mean pulse across both providers.

Investigate the official [Health Connect period aggregation API](https://developer.android.com/health-and-fitness/health-connect/aggregate-data). A candidate can use one grouped request per origin with `Period.ofDays(1)`, local date-time boundaries and explicit origin filtering. This would reduce aggregation invocations to two in the successful grouped path, not necessarily reduce overall wall time by the same ratio. Verify availability in the pinned 1.1.0-alpha11 client. Keep the existing individual-day query as a fallback for unsupported calls. Do not replace missing buckets with zeros.

Acceptance criteria before enabling this optimization:
- Compare grouped results against the current Instant-based daily requests for synthetic and consented on-device data, including actual zero, missing buckets, days with only one metric, partial grants, two providers, and overlapping samples.
- Check time-zone changes, daylight-saving transitions, and records with differing stored zone offsets. Calendar-local grouping can differ from the current device-zone Instant boundaries; do not silently change the day definition. If equivalence is not established, retain existing behavior.
- Record request counts and monotonic elapsed milliseconds without logging health values; measure cold and repeated refreshes.
- Confirm cancellation, origin filtering, read errors and fallback preserve current semantics.
- Do not claim a speed improvement until measured on a device. No additional background permissions or network transfer.

No private health data or real API credentials belong in the repository or test logs.
