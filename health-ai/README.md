# AI Health 1.4 — private AI gateway

Requires Node.js 22+, a private OpenAI project API key with billing enabled, and a trusted HTTPS reverse proxy or hosting service. The Android app never needs the OpenAI key. ChatGPT subscription does not include API charges.

Set environment variables OPENAI_API_KEY, AI_HEALTH_TOKEN (random secret at least 24 characters), optional OPENAI_MODEL (default gpt-5.4-mini), PORT (8787), HOST (127.0.0.1). Run `node server.mjs`. Expose only /analyze using HTTPS. Disable proxy request/response body logging. Restrict network access where possible. This is a single-user prototype with one in-flight request and basic rate limit, not a production medical service. Add robust authentication, quotas, monitoring without health content, and appropriate privacy compliance before wider deployment. Never commit credentials or health data.

In AI Health > Settings > Настроить сервер ИИ, enter your HTTPS /analyze URL and the AI_HEALTH_TOKEN. It is not your OpenAI API key. The app keeps the access token only in memory. Preview and approve each health report. API provider processing and retention policies still apply even with store:false. No automatic sending.
