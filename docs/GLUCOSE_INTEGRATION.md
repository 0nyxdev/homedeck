# Glucose integration (LibreLinkUp)

HomeDeck's only glucose source is LibreLinkUp, read through a follower account. HomeDeck never pairs with the sensor.

## Important limitation

The LibreLinkUp endpoints used here are **unofficial**, derived from community projects (for example `timoschlueter/nightscout-librelink-up`, `MrCodeEU/nightscout-librelink-up-go`). They can change or break without notice. Abbott may also restrict or block them. Nothing here is a supported Abbott API.

## Account requirements

- The primary phone runs the official FreeStyle Libre app with the sensor. Unchanged.
- A separate LibreLinkUp follower account is invited from the official app. HomeDeck uses that follower's email and password.
- The follower must accept any terms in the official LibreLinkUp flow. HomeDeck does not accept terms on your behalf. If login returns a terms or account-action response, complete it in the official app. HomeDeck recognizes the account-action response and asks the follower to complete that step in LibreLinkUp.

## Endpoints (as implemented in `LibreLinkUpClient`)

Base: `https://api.libreview.io` (overridable in tests).

| Step | Request | Notes |
|---|---|---|
| Login | `POST /llu/auth/login` with JSON `{email, password}` | Returns `status`, `data`. `data.redirect == true` with `data.region` means retry at the regional host. |
| Region redirect | `POST https://api-{region}.libreview.io/llu/auth/login` | One redirect only. A second redirect is rejected as unexpected. |
| Connections | `GET /llu/connections` | Lists patients shared with the follower. HomeDeck uses the configured `patientId` or the first available connection. |
| Graph | `GET /llu/connections/{patientId}/graph` | Returns `connection.glucoseMeasurement` plus `graphData` history. |

Headers on every call: `product: llu.android`, `version: 4.16.0`, and on authorised calls `Authorization: Bearer <token>` and `Account-Id: <hash>`.

`Account-Id` is the lowercase hex SHA-256 of the user id returned by login. Hashing is done locally; the raw user id is not stored.

Envelope: JSON `{status, data}`. `status 0` is success. `status 2` is treated as an authentication failure. HTTP 401 is also authentication failure. HTTP 429 and a successful HTTP response with envelope status 429 map to rate limited. HomeDeck respects `Retry-After` and the nested lockout duration reported by the envelope. Other HTTP errors map to `Api(code)`.

## Measurements

- `FactoryTimestamp` is parsed as UTC using pattern `M/d/yyyy h:mm:ss a` (US locale).
- `ValueInMgPerDl` is mg/dL (Double). Canonical unit internally is mg/dL.
- `TrendArrow` 1 to 5 maps to falling quickly, falling, stable, rising, rising quickly. Unknown or absent values map to `null`. HomeDeck never infers a trend from deltas.
- Freshness is calculated from the measurement timestamp, not the request time. See `ALARM_BEHAVIOUR.md`.

## Session

- Login result is cached in memory only, with `expiresAtMillis` from the ticket. Renewal happens when less than the renewal margin remains, or on `SessionExpired`.
- Session token is never persisted and is redacted in `toString`.

## Polling

- Started by `HomeDeckApp` at launch (when credentials are stored) and by `BootReceiver` after boot.
- Interval: 60 s (`GlucosePollService.POLL_INTERVAL_MS`).
- Failures: exponential backoff from 15 s, capped at 5 min, with +/-20% jitter. `Retry-After` overrides backoff.
- Invalid credentials or missing credentials stop the service; they are not retried.
- Polls are serialised by a mutex in `GlucoseRepository`.

## Rate limits

UNVERIFIED. No documented limit was found in this repository's sources. The 60 s interval is a conservative guess, not a measured safe limit. Watch for 429 responses during long runs.

## Licence

Community reference projects have their own licences. This project has not yet reviewed them for code reuse; the implementation here is written from the observed protocol.

## Not implemented

- Historical import on first setup (graph returns history, which is stored, but no dedicated import flow).
- A connection picker UI. A known patient ID can be configured in Settings.

## Android mock pairing test

The fixture models the sharing state after the sensor user sends an invitation and the follower accepts it in the official LibreLinkUp app. Terms acceptance is also performed by the follower in that app. [Abbott follower setup guide](https://www.freestyle.abbott/en-us/support/faq/apps/connecting-with-a-freestyle-libre-user-using-the-librelinkup-app.html)

Community reports describe the observed HTTP contract for login, region discovery, connections, measurements and rate limits. [Nightscout Connect LibreLinkUp notes](https://github.com/nightscout/nightscout-connect/blob/main/README.md#libre-link-up), [unofficial protocol reference](https://github.com/PaulCoughlin/llu), [reported lockout response](https://github.com/timoschlueter/nightscout-librelink-up/issues/218).

Run on a fresh disposable Android 11 emulator with JDK 21.

```powershell
.\gradlew.bat connectedDebugAndroidTest "-Phomedeck.mockLibreLinkUp=true" "-Pandroid.testInstrumentationRunnerArguments.class=com.homedeck.glucose.LibreLinkUpMockFlowTest"
```

The opt-in instrumentation runner supplies a TLS-only mock on two loopback ports. Its fixture certificate is trusted by that client alone. The normal release app uses its standard client and the platform trust store. The test enters a synthetic follower login through onboarding, checks the terms and invitation gates, then exercises actual foreground polling, historical/current measurements, session renewal, low, urgent-low, high and missing-data alarms, provider outage, rate limiting and recovery. There are no Abbott requests, live sensors or production credentials in this run.

The Android 11 mock run passed follower setup, UTC measurement and history checks, low and urgent-low alerts, missing readings despite successful responses, an upstream outage, the nested rate-limit wait, a fresh high alert, and in-range recovery. Live Abbott compatibility still requires a separate authenticated test.
