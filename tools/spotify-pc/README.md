# Spotify on a Windows PC

The companion reads the desktop Spotify playback session through Windows media controls. HomeDeck displays the current track with Previous, Play/Pause, and Next on the clock and a separate Spotify screen. Spotify continues playing on the PC.

1. On Windows 10 version 2004 or later, install the .NET 10 SDK. Start playback in the Spotify desktop app.
2. From the HomeDeck checkout, run `dotnet run --project tools/spotify-pc -- <PC-LAN-IP>` as the same Windows user running Spotify. Use the PC address that the Echo Show can reach. Keep the companion running.
3. If Windows Firewall blocks the connection, allow inbound TCP 8765 from the Echo Show on the private network. The companion listens on the specified address only.
4. In HomeDeck, long-press the clock to open Settings. Under Configuration, paste the full code into **PC pairing code** and select **Pair PC**. Return to the clock. Select **Spotify** to open the dedicated screen.

The pairing code contains the endpoint, a certificate fingerprint, and a secret. Copy it directly from the PC and keep it private. HomeDeck checks the certificate fingerprint and hostname over HTTPS and saves the code in encrypted local storage. The pairing stays valid across companion restarts at the same address. To remove the remote from HomeDeck, select **Remove PC** in Settings. To revoke the old code, stop the companion and delete its `pairing-token` file in the matching directory under `%LOCALAPPDATA%\HomeDeck\SpotifyPc`, then restart and pair again.

Playback commands target only the Spotify Windows media session. If the player offers fewer controls, HomeDeck disables the unavailable actions. A blank or unstarted Spotify session prompts you to start playback on the PC.
