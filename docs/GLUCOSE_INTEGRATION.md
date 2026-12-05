# Glucose integration (LibreLinkUp)

HomeDeck's only glucose source is LibreLinkUp, read through a follower account. HomeDeck never pairs with the sensor.

## Important limitation

The LibreLinkUp endpoints used here are **unofficial**, derived from community projects (for example `timoschlueter/nightscout-librelink-up`, `MrCodeEU/nightscout-librelink-up-go`). They can change or break without notice. Abbott may also restrict or block them. Nothing here is a supported Abbott API.

## Account requirements

- The primary phone runs the official FreeStyle Libre app with the sensor. Unchanged.
- A separate LibreLinkUp follower account is invited from the official app. HomeDeck uses that follower's email and password.
- The follower must accept any terms in the official LibreLinkUp flow. HomeDeck does not accept terms on your behalf. If login returns a terms or account-action response, complete it in the official app. HomeDeck does not yet detect or explain this response (UNVERIFIED).

## Endpoints (as implemented in `LibreLinkUpClient`)

Base: `https://api.libreview.io` (overridable in tests).

| Step | Request | Notes |
|---|---|---|
| Login | `POST /llu/auth/login` with JSON `{email, password}` | Returns `status`, `data`. `data.redirect == true` with `data.region` means retry at the regional host. |
| Region redirect | `POST https://api-{region}.libreview.io/llu/auth/login` | One redirect only. A second redirect is rejected as unexpected. |
| Connections | `GET /llu/connections` | Lists patients shared with the follower. First `patientId` is used. |
| Graph | `GET /llu/connections/{patientId}/graph` | Returns `connection.glucoseMeasurement` plus `graphData` history. |

Headers on every call: `product: llu.android`, `version: 4.16.0`, and on authorised calls `Authorization: Bearer <token>` and `Account-Id: <hash>`.

`Account-Id` is the lowercase hex SHA-256 of the user id returned by login. Hashing is done locally; the raw user id is not stored.

Envelope: JSON `{status, data}`. `status 0` is success. `status 2` is treated as an authentication failure. HTTP 401 is also authentication failure. HTTP 429 maps to rate limited, honouring `Retry-After` seconds if present. Other HTTP errors map to `Api(code)`.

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
- Multiple patients or connection picker UI.
- Automatic terms-acceptance detection.
