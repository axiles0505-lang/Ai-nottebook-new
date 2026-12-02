# AI Nottebook

Separate Android project based on the TT Notebook speech-to-text revision archive dated 2026-12-01.

The original source archive is preserved as `source.zip.b64`; the workflow decodes it and builds the debug APK.

This is an initial source import. The speech-recognition behavior still needs device testing on the target Samsung phone.

## 0.3

- Four navigable sections with editable records; home screen has live transcription.
- Expense review, project/currency totals and filtered transaction table; unconfirmed amounts are excluded from totals.
- Optional configured HTTPS AI suggests expense fields for manual review; no API credential is bundled.
- Build artifact: AI-Nottebook-0.3.apk. The package ID remains com.tt.ainottebook. Debug signing keys may vary between CI builds; export a backup before replacing an incompatible installation.
