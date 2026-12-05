# Security

HomeDeck handles glucose data and smart-home credentials. It is a personal device, not a medical device.

## What is implemented

- **Credential encryption:** LibreLinkUp email and password, and the Home Assistant token, are encrypted with AES-GCM (256-bit, no padding) using a non-exportable key in AndroidKeyStore (alias `homedeck_secret_key`). Stored as base64(12-byte IV || ciphertext) in DataStore. See `settings/SecretStore.kt`.
- **No plaintext secrets in DataStore:** the three secret keys are written only through `SecretStore`.
- **Session token in memory only:** the LibreLinkUp bearer token and account id are not persisted. Redacted in `toString`. Credentials are redacted in `toString`.
- **No logging of secrets:** the only `Log.*` calls are operational (alarm launch fallback, web server start and failed-request class names). Do not log headers, bodies, access codes or glucose values.
- **TLS verification:** default OkHttp and platform trust. No custom trust manager, no hostname verifier override.
- **Cleartext:** the manifest does not set `usesCleartextTraffic`, so cleartext is blocked by default on Android 9+. LibreLinkUp uses HTTPS only.
- **Clearing credentials:** `SettingsRepository.clearCredentials()` removes all three secrets. Glucose history clearing is `GlucoseRepository.deleteAll()`.
- **Minimal permissions:** INTERNET, FOREGROUND_SERVICE, WAKE_LOCK, RECEIVE_BOOT_COMPLETED, POST_NOTIFICATIONS, USE_FULL_SCREEN_INTENT, VIBRATE.

- **LAN web dashboard (off by default):** Settings → Web dashboard. Every `/api/*` call needs `Authorization: Bearer <access code>`. The code is 10 characters from SecureRandom and compared in constant time. After 10 wrong codes all API calls are refused for 60 s. Credentials and the access code itself are never readable or writable over HTTP; config import over the API keeps them. The page sends CSP, `X-Frame-Options: DENY`, `nosniff` and `no-store`. Requests are capped at 16 KB headers and 64 KB body. Deck presses over the API are limited to remote actions (HA, HTTP, webhook, Wake-on-LAN).

## Gaps (not yet fixed)

- **Web dashboard is plain HTTP.** Anyone on the same network can sniff the access code and glucose data. Use it only on a trusted home LAN, never port-forward it, and press "New code" if it may have leaked. The lockout is global, so a LAN attacker can keep you locked out.

- **Android backup is not disabled.** `allowBackup` is not set, so the default applies. Backup could copy the DataStore and Room database. Set `android:allowBackup="false"` or exclude these files.
- **Glucose history is stored unencrypted** in `homedeck.db`. Only credentials are encrypted.
- **Home Assistant over plain HTTP** is accepted by the base URL validation. The token and commands would travel unencrypted. Warn the user before accepting `http://`, and do not disable TLS checks.
- **Keystore is not root-proof.** On a rooted device, an attacker with root can read app data and possibly keys. Keystore protects against casual extraction, not a determined local attacker.
- **Unofficial API.** LibreLinkUp endpoints are reverse-engineered and may change. Using them may violate the provider's terms. Use only your own follower account.
- **Rooted, unofficial LineageOS.** Security patch level is whatever LineageOS provides. Keep the device on your home network and isolated where practical.

## Rules for contributors

- Never commit keystores, signing keys, `local.properties`, real credentials, or real glucose data.
- Test fixtures must be synthetic.
- Do not add analytics, telemetry, or crash reporting that uploads personal data.
- Do not implement arbitrary command execution from configuration.
- Do not expose glucose data on a network endpoint. There is no embedded HTTP server.
