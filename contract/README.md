# What the Show and the companion send each other

One example of each message, with every field filled in. The app's `ContractTest` and the companion's tests read the
same files, so a field renamed on one side only fails a test instead of quietly arriving empty.

| File | Sent by | Kotlin | Rust |
|---|---|---|---|
| `media.json` | companion, `GET /v1/media` | `PcPlayback` | `media::Playback` |
| `buttons.json` | companion, `GET /v1/buttons` | `PcButton` | `buttons::PublicButton` |
| `games.json` | companion, `GET /v1/games` | `PcGames` | `games::Games` |
| `wheel.json` | companion, `GET /v1/wheel` | `WheelView` | `wheel::View` |
| `night.json` | companion, `GET /v1/night` | `NightView` | `night::View` |
| `nerdochat.json` | companion, `GET /v1/nerdochat/{rev}` | `NerdoChatView` | `nerdochat::View` |
| `settings-report.json` | Show, `POST /v1/settings` | `SettingsReport` | `show_settings::Report` |
| `settings-edits.json` | companion, the answer to that | `SettingsEdits` | `show_settings::Edits` |

The two are updated separately, so either can meet an older version of the other. Add fields, with a default on the
side that reads them; don't rename or remove one. The routes themselves are listed in [the companion's README](../companion/README.md#api).
