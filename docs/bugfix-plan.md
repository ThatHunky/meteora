# Plan: fixes from the December review

Written 2026‑12‑26. The bugs listed in the devlog's "Review, and a plan for full parity", fixed before any parity work. The owner asked for the confirmed ones only, no new features.

## What YouTube does (probed 2026‑12‑26, anonymous, from the PC)

- **Playlist page:** 100 rows in `musicPlaylistShelfRenderer`. When there are more, the shelf's last entry is a `continuationItemRenderer` with `continuationCommand.token`. `browse {continuation: token}` answers with `onResponseReceivedActions[].appendContinuationItemsAction.continuationItems[]`: the next 100 rows and, if needed, the next token. Lists of 104 and 201 tracks came back whole; one that says 346 gave 339 rows.
- **Not the next page of tracks:** the `nextContinuationData` on the enclosing `sectionListRenderer`. It leads to "Related playlists".
- **The older request form** (`browse?ctoken=T&continuation=T&type=next`, token from `nextContinuationData`) works. Library pages may still use it; that needs a signed-in check.
- **Play queue (`next`):** 50 tracks, then about 49 per continuation. Started on track 150 of 201 it returned tracks 99 to 200 only, so earlier ones never arrive.
- **Shuffle:** `next` with `params: "wAEB8gECKAE%3D"` (the web player's own "Shuffle play") returns the whole list in random order across its continuations, starting with `videoId` when one is given.

## Fixes

| # | Bug | Fix | Files |
|---|---|---|---|
| 1 | Playlist, Liked songs and Library lists stop at the first page | `PageToken`, `YtmClient.moreTracks` / `whole`; pages show the first 100 at once and fill in the rest, with a retry row if a page fails | `ytm/*`, `ui/browse/*`, `ui/library/LibraryLists.kt` |
| 2 | Downloading a long playlist saves 100 tracks and says it is done | read the whole list first; if that fails, say so and queue nothing | `downloads/DownloadManager.kt`, `ui/downloads/DownloadsUi.kt` |
| 3 | Phone: shuffle mixes only the first 50; Play next / Add to queue adds only 50 | YouTube's shuffle parameter; read every queue page before inserting | `playback/LocalEngine.kt`, `ytm/YtmClient.kt` |
| 4 | Album tracks get "38M plays" as their artist | guess an unlinked artist only from the artist column; an album's tracks without one take the album's | `ytm/YtmParser.kt` |
| 5 | An owned playlist's title is read from the wrong level; its suggestions would count as tracks | read the nested header; only the playlist's own shelf | `ytm/YtmParser.kt` |
| 6 | The PC still shows as playing after the connection drops | freeze the state as paused when the session is lost, so the idle stop can run | `data/PlayerRepository.kt`, `domain/Playback.kt` |
| 7 | Play next with an empty collection on an empty queue throws | ignore empty lists | `playback/LocalEngine.kt` |
| 8 | A queue row does nothing after playback gave up | prepare the player first | `playback/LocalEngine.kt` |
| 9 | Quick volume presses outside the app repeat one step | step from the last value sent while the PC has not answered | `playback/RemotePlayer.kt` |
| 10 | Command order and rate depend on threads and the wall clock | plain lock, monotonic clock | `companion/CommandThrottler.kt` |
| 11 | "Remove download" in Now Playing can remove the next song | the dialog belongs to its track | `ui/downloads/DownloadsUi.kt` |
| 12 | A replaced search shows "failed" | a cancelled load is not a failure | `ui/browse/*ViewModels*` |
| 13 | Library never refreshes | pull to refresh, and a quiet reload on coming back | `ui/browse/HomeLibrary.kt` |
| 14 | A seek target carries over to the next track; a queue drop can land wrong if the queue changed; pairing reopens after a theme change | see code | `ui/player/*`, `ui/shell/MeteoraShell.kt` |

## Tests

Paging (two pages, repeated token, a failing page, both request forms), album artists, nested header, suggestions left out, frozen state, volume steps, throttler order and clearing.

## Verify on the phone

A playlist of more than 300 tracks: scroll to the end, shuffle, add to the queue, download. Liked songs past 100. An owned playlist's title. Unplug the PC while it plays: the notification turns to paused. This needs an APK, which this PC cannot build until the NDK and the Rust Android target are back.
