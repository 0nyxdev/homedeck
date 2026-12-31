//! Now playing and transport controls for whichever app Windows reports as the media session
//! (Spotify, browsers, VLC, ...), via Global System Media Transport Controls.

use serde::Serialize;
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSession as Session,
    GlobalSystemMediaTransportControlsSessionManager as Manager,
    GlobalSystemMediaTransportControlsSessionPlaybackStatus as Status,
};
use windows::Storage::Streams::DataReader;

#[derive(Serialize, Clone, Default, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Playback {
    pub available: bool,
    /// Friendly app name, e.g. "Spotify" or "Chrome".
    pub source: String,
    pub title: String,
    pub artist: String,
    pub playing: bool,
    pub can_toggle: bool,
    pub can_previous: bool,
    pub can_next: bool,
    /// Changes when the track changes, so clients refetch artwork only then.
    pub art_id: String,
    /// Whether the PC's speakers are muted; absent when there are none.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub muted: Option<bool>,
    /// Set from the Buttons tab: the Show leaves out its music card and gives the buttons the room.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub hide_card: bool,
}

pub struct Media {
    manager: Manager,
}

impl Media {
    pub fn new() -> windows::core::Result<Self> {
        Ok(Self { manager: Manager::RequestAsync()?.join()? })
    }

    /// A playing session wins; otherwise the one Windows considers current.
    fn session(&self) -> Option<Session> {
        let sessions = self.manager.GetSessions().ok()?;
        sessions
            .into_iter()
            .find(|s| s.GetPlaybackInfo().and_then(|p| p.PlaybackStatus()).ok() == Some(Status::Playing))
            .or_else(|| self.manager.GetCurrentSession().ok())
    }

    pub fn playback(&self) -> Playback {
        let Some(session) = self.session() else { return Playback::default() };
        let props = session.TryGetMediaPropertiesAsync().and_then(|op| op.join()).ok();
        let text = |f: &dyn Fn(&windows::Media::Control::GlobalSystemMediaTransportControlsSessionMediaProperties) -> windows::core::Result<windows::core::HSTRING>| {
            props.as_ref().and_then(|p| f(p).ok()).map(|s| s.to_string_lossy()).unwrap_or_default()
        };
        let title = text(&|p| p.Title());
        let artist = text(&|p| p.Artist());
        let info = session.GetPlaybackInfo().ok();
        let playing = info.as_ref().and_then(|i| i.PlaybackStatus().ok()) == Some(Status::Playing);
        let controls = info.as_ref().and_then(|i| i.Controls().ok());
        let can = |f: &dyn Fn(&windows::Media::Control::GlobalSystemMediaTransportControlsSessionPlaybackControls) -> windows::core::Result<bool>| {
            controls.as_ref().and_then(|c| f(c).ok()).unwrap_or(false)
        };
        let can_toggle = can(&|c| c.IsPlayPauseToggleEnabled())
            || if playing { can(&|c| c.IsPauseEnabled()) } else { can(&|c| c.IsPlayEnabled()) };
        Playback {
            available: true,
            source: friendly_source(&session.SourceAppUserModelId().map(|s| s.to_string_lossy()).unwrap_or_default()),
            art_id: if title.is_empty() { String::new() } else { short_hash(&format!("{title}\u{1f}{artist}")) },
            title,
            artist,
            playing,
            can_toggle,
            can_previous: can(&|c| c.IsPreviousEnabled()),
            can_next: can(&|c| c.IsNextEnabled()),
            muted: None,
            hide_card: false,
        }
    }

    /// Album art bytes and their MIME type, when the player provides any.
    pub fn art(&self) -> Option<(Vec<u8>, String)> {
        let session = self.session()?;
        let props = session.TryGetMediaPropertiesAsync().ok()?.join().ok()?;
        let stream = props.Thumbnail().ok()?.OpenReadAsync().ok()?.join().ok()?;
        let size = u32::try_from(stream.Size().ok()?).ok().filter(|&n| n > 0 && n <= 4_000_000)?;
        let mime = stream.ContentType().map(|s| s.to_string_lossy()).unwrap_or_default();
        let reader = DataReader::CreateDataReader(&stream).ok()?;
        reader.LoadAsync(size).ok()?.join().ok()?;
        let mut bytes = vec![0u8; size as usize];
        reader.ReadBytes(&mut bytes).ok()?;
        Some((bytes, if mime.starts_with("image/") { mime } else { "image/png".into() }))
    }

    /// `toggle`, `previous` or `next`. False when the player refused or there is no session.
    pub fn send(&self, action: &str) -> bool {
        let Some(session) = self.session() else { return false };
        let playing = session.GetPlaybackInfo().and_then(|p| p.PlaybackStatus()).ok() == Some(Status::Playing);
        let op = match action {
            "toggle" => session.TryTogglePlayPauseAsync().or_else(|_| {
                if playing { session.TryPauseAsync() } else { session.TryPlayAsync() }
            }),
            "previous" => session.TrySkipPreviousAsync(),
            "next" => session.TrySkipNextAsync(),
            _ => return false,
        };
        op.and_then(|o| o.join()).unwrap_or(false)
    }
}

/// "Spotify.exe" -> "Spotify", "Microsoft.MicrosoftEdge...!App" / "MSEdge" -> "Edge", Firefox's hashed id -> "Firefox".
pub fn friendly_source(id: &str) -> String {
    let base = id.split('!').next().unwrap_or(id).trim_end_matches(".exe").trim_end_matches(".EXE");
    let lower = base.to_ascii_lowercase();
    let known = [
        ("spotify", "Spotify"), ("msedge", "Edge"), ("microsoftedge", "Edge"), ("chrome", "Chrome"),
        ("firefox", "Firefox"), ("308046b0af4a39cb", "Firefox"), ("vlc", "VLC"), ("zunemusic", "Media Player"),
        ("brave", "Brave"), ("opera", "Opera"), ("foobar2000", "foobar2000"), ("itunes", "iTunes"),
    ];
    if let Some((_, name)) = known.iter().find(|(k, _)| lower.contains(k)) {
        return (*name).to_string();
    }
    let last = base.rsplit(['.', '\\']).next().unwrap_or(base);
    if last.is_empty() { "PC".into() } else { last.to_string() }
}

fn short_hash(s: &str) -> String {
    use sha2::{Digest, Sha256};
    hex::encode(&Sha256::digest(s.as_bytes())[..8])
}

#[cfg(test)]
mod tests {
    use super::friendly_source;

    #[test]
    fn names_common_players() {
        assert_eq!(friendly_source("Spotify.exe"), "Spotify");
        assert_eq!(friendly_source("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify"), "Spotify");
        assert_eq!(friendly_source("MSEdge"), "Edge");
        assert_eq!(friendly_source("Chrome"), "Chrome");
        assert_eq!(friendly_source("308046B0AF4A39CB"), "Firefox");
        assert_eq!(friendly_source("Some.Vendor.CoolPlayer"), "CoolPlayer");
        assert_eq!(friendly_source(""), "PC");
    }

    #[test]
    fn matches_the_contract() {
        let playback = super::Playback {
            available: true, source: "Spotify".into(), title: "Song".into(), artist: "Band".into(), playing: true, can_toggle: true,
            can_previous: true, can_next: true, art_id: "a1".into(), muted: Some(true), hide_card: true,
        };
        assert_eq!(serde_json::to_value(playback).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/media.json")).unwrap());
    }
}
