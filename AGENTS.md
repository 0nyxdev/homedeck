# AGENTS.md

Guidance for AI coding agents working in this repository.

## Read first

- `docs/SPEC.md` is the requirements source. Follow it, and do not claim a feature works unless code exists and tests (or a physical check) support it.
- `docs/ROADMAP.md` is the checklist. Update it when status changes.

## Rules

- Target is only the Echo Show 5 2nd gen (`cronos`), minSdk 30. Do not add support for other devices.
- Kotlin, Compose, Room, DataStore, OkHttp, kotlinx.serialization. No new dependencies without a reason in the commit message.
- No native code (NDK/JNI). Keep 32-bit ARM (`armeabi-v7a`) userspace compatibility in mind when adding any dependency.
- Glucose and alarm logic is the highest-stakes code. Keep it pure Kotlin, independent of Compose and Android classes, and cover it with unit tests.
- Never log credentials, tokens, auth headers, or glucose values.
- Never disable TLS verification or add a trust-all client.
- Never commit secrets, keystores, real glucose readings, or personal data. Tests use synthetic fixtures under `app/src/test/resources`.
- Do not implement arbitrary shell or script execution from user configuration.
- Do not fabricate test results, API responses, or hardware measurements. Mark unverified items as UNVERIFIED or OUTSTANDING.
- Do not commit unless asked. Do not push unless asked.

## Commands

```
./gradlew assembleDebug testDebugUnitTest lintDebug
```

## Layout

See `docs/ARCHITECTURE.md`. Single Gradle module `app`, package `com.homedeck`.
