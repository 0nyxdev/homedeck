# Security

HomeDeck handles glucose data and smart-home credentials. It is a personal device, not a medical device.

## What is implemented

- **Credential encryption:** LibreLinkUp email and password, and the Home Assistant token, are encrypted with AES-GCM (256-bit, no padding) using a non-exportable key in AndroidKeyStore (alias `homedeck_secret_key`). Stored as base64(12-byte IV || ciphertext) in DataStore. See `settings/SecretStore.kt`.
- **No plaintext secrets in DataStore:** the secret keys (LibreLinkUp email and password, Home Assistant token, PC pairing) are written only through `SecretStore`.
- **Session token in memory only:** the LibreLinkUp bearer token and account id are not persisted. Redacted in `toString`. Credentials are redacted in `toString`.
- **No logging of secrets:** `Log.*` and `DiagLog` calls are operational only (failed alarm sounds, updates, remote support, polls and requests, by kind of failure). Do not log headers, bodies, sign-in codes or glucose values.
- **TLS verification:** LibreLinkUp, Home Assistant and GitHub use default OkHttp and platform trust. Only the PC companion, whose certificate is self-signed, has its own trust manager (`PinningTrustManager` in `link/`, also used by the phone app for the Show): it pins that certificate's SHA-256. While looking for a PC to pair with, any certificate is accepted, nothing secret is sent, and the one seen is pinned.
- **Cleartext:** allowed by the manifest, because Home Assistant at home is often plain `http://`. LibreLinkUp uses HTTPS only.
- **Backup:** off (`allowBackup="false"`).
- **Updates:** the Show installs an APK only if it matches the SHA-256 GitHub lists for it, and Android only if it is signed with the installed key.
- **Companion:** every route but finding and pairing needs the 256-bit token, and the PC's user must select Allow to pair. The Show can only start buttons and games by id; what they run is set on the PC.
- **Port 8766 on the Show:** where the companion connects. A connection is only kept if it proves it has the pairing token (HMAC-SHA256 of a fresh challenge), or while the Show looks for a PC to pair with. It gains nothing by itself: the Show sends its requests down it only over TLS pinned to the PC's certificate.
- **Port 8767 on the Show:** where the phone app connects, over TLS with a key and self-signed certificate made in AndroidKeyStore. Open only while a phone is paired or being paired. Without a paired phone's 256-bit token nothing is answered or changed; the Show keeps only the token's SHA-256.
- **What a paired phone can do:** change the settings the companion can, swipe pages, silence, pause, mute and test alarms, and set the background picture (accepted only as a JPEG of the screen's size). It also gets pictures of the Show's screen while its app is open: only of a page standing still, so never Settings with what is typed there or a pairing code, and never the PC's screen. Logins are never sent to it or taken from it.
- **Pairing a phone:** the Show displays a one-time code (8 characters, three minutes, five tries). Phone and Show each prove they know it (HMAC-SHA256, key from PBKDF2) together with the certificate they see, so a device in between can't pass the proof on, and the code itself is never sent. The phone pins that certificate. Its token is in the app's private storage and left out of backups and transfers.
- **Game wheel:** the only part that connects to friends' PCs, and only once a group is made or joined. The companions connect with iroh, encrypted end to end; its public relays and lookup service see IP addresses and public keys, not names, games or votes. The invite code holds the group's secret, so anyone who has it can join and change the list. A friend's PC can only send names, games and votes: Launch acts on the PC whose own Show was pressed. Steam's store search is asked for the names of games that aren't installed.
- **Clearing credentials:** `SettingsRepository.clearCredentials()` removes all of them. Glucose history clearing is `GlucoseRepository.deleteAll()`.
- **Minimal permissions:** INTERNET, FOREGROUND_SERVICE, WAKE_LOCK, RECEIVE_BOOT_COMPLETED, POST_NOTIFICATIONS, USE_FULL_SCREEN_INTENT, VIBRATE, Bluetooth (phone-in-room check) and REQUEST_INSTALL_PACKAGES (own updates).
- **Signing in to Home Assistant:** on its own page, in a browser that opens no other address, or in the PC's browser from the companion. HomeDeck sees a one-time code, never the password, and swaps it for a long-lived token of its own, listed in the user's Home Assistant profile and removable there. Started from the PC, only the code passes through it, to a random loopback port and checked against the attempt's own `state`; the Show makes and keeps the token. A refused token is not tried again.
- **Home page (off by default):** switches only lights, switches, fans, input booleans, scripts, scenes, buttons and thermostats that the user listed. Locks, covers and everything else are only shown. Uptime Kuma is read from a public status page, without a login.

- **Camera (off by default):** Settings → Display → When someone is here. Needs the CAMERA permission. Open only while HomeDeck is in front and not at night, muted or with the screen off. Each 176x144 picture is checked on the device for movement and a person, in memory; nothing is stored, logged or sent.

## Gaps (not yet fixed)

- **Pairing trusts the first PC found.** An unpaired Show asks the first companion that answers, and only the PC confirms. A hostile device on the network could answer first. Check the PC name on the Show.
- **Glucose history is stored unencrypted** in `homedeck.db`. Only credentials are encrypted.
- **Home Assistant over plain HTTP** is accepted by the base URL validation. The token and commands would travel unencrypted. Warn the user before accepting `http://`, and do not disable TLS checks.
- **Keystore is not root-proof.** On a rooted device, an attacker with root can read app data and possibly keys. Keystore protects against casual extraction, not a determined local attacker.
- **Unofficial API.** LibreLinkUp endpoints are reverse-engineered and may change. Using them may violate the provider's terms. Use only your own follower account.
- **Rooted, unofficial LineageOS.** Security patch level is whatever LineageOS provides. Keep the device on your home network and isolated where practical.

## Rules for contributors

- Never commit keystores, signing keys, `local.properties`, real credentials, or real glucose data.
- Test fixtures must be synthetic.
- Do not add analytics, telemetry, or crash reporting that uploads personal data.
- Do not implement arbitrary command execution from configuration. The companion's "Run command" buttons are the one exception: they are written on the PC itself and never travel over the network.
- Glucose leaves the Show only for the paired companion and paired phones. Any new route needs their token.
