# Player and listening (slice D)

What the official app has around the player and Meteora does not yet. Facts behind it: `api-notes.md`, "Player extras, pages and podcasts (probed 2026-12-26)".

## What

| Feature | Where | How |
|---|---|---|
| Sleep timer | Now Playing ⋮ | 5 to 60 minutes, or the end of the track. Pauses whichever target plays when it fires. |
| Speed | Now Playing ⋮, phone only | 0.5× to 2×, pitch kept; back to 1× when the app restarts |
| Equalizer | Now Playing ⋮, phone only | the system's own panel, given ExoPlayer's audio session |
| Consistent volume | Settings → Playback, on | YouTube's `loudnessDb` per format: louder tracks are turned down, quiet ones left alone |
| Related | Now Playing ⋮ | the `MPTR…` tab of the `next` answer, as a page of shelves |
| Song credits | Now Playing ⋮ and song menus | `browse MPTC<videoId>`, a dialog |
| History | Library chip | `FEmusic_history` as sections; "Remove from history" in a row's menu |
| Clear queue | queue header, phone only | `LocalEngine.stop()`. On the PC the only command that empties the queue is the null-id bug, so not there |
| Stream on Wi-Fi only, no video on mobile data | Settings → Playback | checked when a track is opened; downloads still play |
| Seek step | Settings → Playback | 5, 10, 15 or 30 s: full-screen double tap and buttons, TalkBack actions |
| Recently played | Downloads → sort | from the listening log |
| Count phone plays in YouTube history | Settings → Playback, **off** | the signed-in `/player` answer's `videostatsPlaybackUrl`, once per track after 30 s or half of it |

Not built: crossfade. ExoPlayer plays one item at a time, so it needs a second player and a second copy of the queue logic; the official app does not offer it to everyone either.

## Files

- `rust/meteora-core/src/streams.rs`: `loudness_db` in the picked format. `stream/AudioStream`, `InnerTubeStreams`, `WebMusicStreams` carry it.
- `playback/ListeningStore.kt`: the settings above. `playback/Loudness.kt`: dB to gain, pure. `playback/SleepTimer.kt`. `playback/PlayReporter.kt`.
- `playback/LocalEngine.kt`: gain apart from the user's volume, speed, audio session, data rules, pause at the end of the item.
- `domain/Playback.kt`: `speed`, so the position between two reports is right.
- `ytm/`: `BrowsePage` (shelves, chips, tiles, next page) and its parser, `Credits`, history feedback token, `playbackUrl`.
- `ui/browse/BrowsePageScreen.kt`: any page of shelves (Related, History; Explore and moods in slice C).
- `ui/player/PlayerExtras.kt`: timer and speed sheets, credits dialog.
- Settings, menus, routes, strings in both languages.

## Rules kept

- No account change without a tap: plays are reported only with the switch on; history removal is a menu entry.
- The tracking URL is used only when its host is under youtube.com, and never logged.
- `null`-id commands are never sent to the PC.

## Tests

Loudness gain; position with speed; timer states; page, credits and history parsing on small recorded shapes; reporting threshold and host check; loudness in the Rust picker; sort by last played.

On the phone: each entry opened, timer firing, speed heard as position moving faster, volume gain in the log, History and Related with real data. Reporting is not switched on during tests: it would write to the owner's history.
