# AI Health — release acceptance and upgrade checklist

Scope: feature/ai-health-1.6 only. Debug preview is not a production release.

## Confirmed CI as of 2026-12-21

- Android run [50739479761](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50739479761): success, version 1.6.0; morning overview and personal baselines.
- Gateway run [50740230711](https://github.com/axiles0505-lang/Ai-nottebook-new/actions/runs/50740230711): success, synthetic fixtures.
- Android 1.6.1 run 50743998840: compilation succeeded; verifier failed to parse the V2 signer certificate output. Fix 11dcf2fecca65d336bce4a4392897c68d5e370bc. Follow-up run 50746555800 was in progress when this checklist was written. Do not mark it passed until verified.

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

Implement a foreground-only, rate-limited refresh on resume with a setting to disable it. Avoid adding background Health Connect permissions without a separate requirement. Use monotonic time for throttling, prevent overlapping calls, and preserve the existing no-data/permission distinction. Test on a real handset before claiming reliability.

No private health data or real API credentials belong in the repository or test logs.
