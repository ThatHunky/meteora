# Plan: 1:1 functional parity with the official YouTube Music app

Written 2026‑12‑26. The owner asked for every remaining function of the official Android app, including all the controls on album, single, playlist and artist pages. This is a plan only: nothing in it is built. It replaces the "P2 and P3 (outline)" part of [parity-plan.md](parity-plan.md), whose P1 slice is done.

Parity here means what the app can do, not how it looks: Meteora keeps its own looks.

## How the gap was measured

- **[seen]**: read off the official app 9.51.51 on the OnePlus 7T on 2026‑12‑26, signed in with Premium, in landscape. Menus and buttons were opened and read; nothing was saved, played or changed.
- **[P1 list]**: taken from the list in parity-plan.md (2026‑11‑21), not read again.
- **[string]**: only a text inside the official APK. It shows that the feature exists somewhere, not where, or that this account has it.
- **[probe]**: YouTube's web API answered an anonymous read-only request from the PC on 2026‑12‑26.
- **[memory]**: known from open-source clients (ytmusicapi and others), **not verified**. Every such call starts with a probe, and its result goes into `api-notes.md` before any UI is written.

## Already there

Play, Shuffle, Start radio ("Start mix"), Play next, Add to queue, Share, Download, Go to album / artist, Not interested, Don't recommend artist, like / dislike, queue reorder and remove, autoplay, timed lyrics, Song / Video switch, video quality, full-screen video with double-tap to seek, streaming quality for Wi‑Fi and mobile, downloads, smart downloads, search suggestions, stats for nerds, notification controls.

## The gap

Slice letters refer to the build order below.

### Pages: album, single / EP, playlist, artist

| Page | Official control | Meteora today | Slice |
|---|---|---|---|
| All | Tracks past the first 100 [probe] | **missing**: only the first page is read | A |
| Album, single, EP | Save to library / remove [seen] | missing | B |
| Album, single, EP | ⋮ menu: Shuffle play, Start mix, Play next, Add to queue, Save to playlist, Go to artist, Share, Pin to Speed dial [seen] | page has Play, Shuffle, Download, Share; no ⋮ on the page; long-press lacks Save to playlist, Go to artist, Pin | B, C |
| Album, single, EP | Tappable artist, description, "Releases for you" shelf [seen, probe] | plain text, no shelf | B |
| Album, single, EP | View comments [seen] | missing | H |
| Someone's playlist | Save to library, Shuffle toggle, ⋮: Find in playlist, Start mix, Play next, Add to queue, Save to playlist, Pin to Speed dial [seen] | page has Play, Shuffle, Download, Share | B, C |
| Own playlist | Edit: Playlist details, Track list, Delete playlist [seen] | missing | C |
| Own playlist | Add a song, privacy, view count, total length [seen] | missing | C |
| Own playlist | ⋮: Play next, Share, Shuffle play, Start mix, Edit playlist, Add to queue, Download, Save to playlist, Pin to Library [seen] | no edit, save or pin | B, C |
| Artist | Subscribe / Unsubscribe with the count [seen] | missing | B |
| Artist | Mix, Play all [seen] | Shuffle, Start radio | B (Play all) |
| Artist | Monthly audience, description [seen, probe] | description is parsed but not shown | B |
| Artist | "More" on every shelf: all songs, albums, singles, videos [probe] | first five songs and the first carousel page; `Shelf.moreBrowseId` is parsed and never used | B |
| Artist | Pin to Speed dial [seen] | missing | B |
| Artist | Store and Posts tabs [seen] | missing | not planned |
| Any song row | A visible ⋮ button [seen] | long-press only | B |

### Song menu and Now Playing

| Official | Meteora today | Slice |
|---|---|---|
| Save to playlist [seen] | missing | C |
| Save to library / remove [seen] | missing | B |
| View song credits [seen, probe] | missing | D |
| Like from the menu [seen] | only in Now Playing | B |
| Remove from playlist [probe], Remove from queue | swipe in the queue only | C |
| Dismiss queue, Sleep timer (with "end of track") [P1 list, string] | missing | D |
| Related tab [probe] | missing | D |
| Save the queue as a playlist [memory] | missing | C |
| Playback speed 0.5× to 3× [string] | missing | D |
| Comments [seen, probe] | missing | H |
| Report [probe] | missing | not planned |

### Home, Explore, Search

| Official | Meteora today | Slice |
|---|---|---|
| Mood chips on Home: Energize, Relax, Workout… [seen, probe] | missing | E |
| More shelves while scrolling, "More" on a shelf [probe] | first page only | E |
| Speed dial [seen] | missing | E |
| New releases, charts, moods and genres [probe] | missing | E |
| Search filters: Videos, Episodes, Podcasts, Featured playlists, Community playlists, Profiles [seen, probe] | Songs, Albums, Artists, Playlists | E |
| More results while scrolling [probe] | first page only | E |
| Recent searches, edit suggestion [seen] | missing | E |
| Search in library, Search downloads [seen, string] | missing | E |
| Voice search [seen] | missing | E |

### Library and account

| Official | Meteora today | Slice |
|---|---|---|
| Filters: Playlists, Songs, Albums, Artists, Subscribed profiles, Podcasts, Device files [seen] | Liked songs, Playlists, Downloads | B, F, G |
| Sort (Recent activity, Recently saved…) and list / grid switch [seen] | sort in Liked and Downloads | B |
| New: playlist, collaborative playlist [seen] | missing | C |
| History, with remove and clear [seen, string] | missing | D |
| Uploads: listen, manage, upload [string] | missing | F |
| Switch account or channel [seen] | open since milestone M4 | F |
| Activity feed [seen] | missing | H |

### Settings and system

| Official | Meteora today | Slice |
|---|---|---|
| Consistent volume [seen] | missing | D |
| Equalizer (the system panel) [seen] | missing | D |
| Seek step for double-tap [seen] | fixed | D |
| Crossfade [string] | missing | D |
| Restricted mode [seen] | missing | E |
| Captions on videos [seen] | missing | G |
| Wi‑Fi only streaming, limit mobile data, HD video on Wi‑Fi only, don't play videos [seen] | quality per network only | D |
| Download recently played songs [seen] | smart downloads, a different rule | D |
| Home-screen widgets [seen in the manifest] | missing | G |
| Android Auto, "play … on" voice requests, launcher shortcuts [seen in the manifest] | missing | G |
| Playback counted in YouTube's history | phone plays send nothing back to YouTube, so they do not reach History, Recap or recommendations | D |
| Notifications for new releases [seen] | missing | not planned |

## What cannot be 1:1

| Feature | Why | Nearest honest thing |
|---|---|---|
| Casting | YouTube's receiver takes the official app's session; an unofficial client cannot sign in to it | the PC stays the "other device" |
| Sound search (play, sing or hum) | Google's recognition service has no open endpoint | none; voice search covers spoken words |
| Ask Music, AI playlists | answers are generated by a closed service | none |
| Samples | a separate vertical feed; no known web endpoint | the artist's Videos shelf |
| Taste match, Badges, Recap, Family Center, store, memberships | account services outside the music API | a link that opens the official page |
| Push notifications | need Google's push registration for the official package | none, or a daily check later |
| Exact mix and Home contents | the official app calls YouTube as the Android client; Meteora calls it as the web client, so some shelves differ | same account, very similar shelves |
| "Continue on connected devices" | the shared queue is not exposed to the web client as far as is known | Meteora's own PC ↔ phone hand-off |

## Build order

Each slice is its own piece of work: probe, implementation, phone check, devlog, commit. Before implementing one, expand it into a detailed plan as CLAUDE.md asks (this file fixes scope and order). Every new string goes into both `strings.xml` files.

### A. Foundation: whole lists and correct rows

Everything after this shows or edits lists, so lists must be complete first.

1. **Paging.** A playlist of 104 tracks returned 100 rows and a token in `continuationItemRenderer…continuationCommand.token`; `browse {continuation}` returned the other 4 under `onResponseReceivedActions` [probe]. Some playlists, Home and search carry the older `nextContinuationData` instead. Sending Home's token the same way returned nothing, so **the older form still needs its request shape probed**.
   - `YtmParser`: `continuation(root)` reads both forms. `CollectionPage`, `Shelf` lists, `SearchResults` gain `continuation: String?`.
   - `YtmClient.browseMore(token)`; `playlistAll(id)` for downloads and shuffling, with a page limit and a check for a repeated token.
   - Pages load more near the end of the list. Downloads fetch everything before the collection is marked complete.
2. **Album tracks take the play count as their artist** ("38M plays"), because their artist column is empty. `YtmParser.responsiveItemBare` must not guess from the plays column; `collection()` fills the album's artist into its tracks. This matters for the queue, lyrics lookup, Hide artist and the tags of downloaded files.
3. **Own playlists**: read the `musicResponsiveHeaderRenderer` nested inside `musicEditablePlaylistDetailHeaderRenderer`. Record a fixture first; the wrong title is expected from the code, not seen.
4. **Only the page's own tracks**: `collection()` collects every song row in the response, which would include an owned playlist's "Suggestions". Limit it to the track shelf.
5. **Library refresh**: pull to refresh, and a reload after any change made in Meteora.

Files: `ytm/YtmParser.kt`, `ytm/YtmModels.kt`, `ytm/YtmClient.kt`, `ui/browse/{BrowseViewModels,PageScreens,HomeLibrary}.kt`, `downloads/DownloadManager.kt`, `ui/library/*`.
Tests: fixtures `playlist-page1.json`, `playlist-page2.json`, `playlist-owned.json` (names and ids replaced); two-page merge; repeated token stops; album rows carry the album's artist.
Phone: a playlist of more than 300 tracks shows, shuffles and downloads all of them.

### B. Page controls and saving

- **Calls** [memory]: album or playlist save `like/like` and `like/removelike` with `target.playlistId`; song save through the item menu's library token (`feedback`, already implemented in `YtmClient.feedback`); artist `subscription/subscribe` and `subscription/unsubscribe` with `channelIds`.
- **State**: read saved / subscribed from the page header. The album and playlist headers do carry `BOOKMARK_BORDER` / `BOOKMARK` toggles [probe]. Buttons change at once and go back if YouTube refuses.
- **One menu model**: `itemActions()` grows into the official order per type and also feeds a ⋮ button on every row and page header, so the page menu and the long-press sheet cannot drift apart.
- **"More"**: a `ShelfRoute(browseId, params, title)` page. `Shelf` must keep `params` as well as `moreBrowseId`; an artist's album list needs both [memory].
- **Artist page**: Play all, Subscribe, audience, expandable description. **Album page**: tappable artist, description, bottom shelf. **Playlist page**: find in playlist (over all loaded pages), sort.
- **Library**: Songs, Albums, Artists, Profiles tabs (`FEmusic_liked_videos`, `FEmusic_liked_albums`, `FEmusic_library_corpus_track_artists`, `FEmusic_library_corpus_artists` [memory]) with sort and list / grid.

Files: `ui/browse/ItemActions.kt`, `ui/browse/{PageScreens,MusicRows,HomeLibrary}.kt`, new `ui/browse/ShelfScreen.kt`, `ui/shell/{Routes,MeteoraShell}.kt`, `ui/player/PlayerHost.kt`, `data/MusicActions.kt`, new `data/LibraryActions.kt`, `ytm/*`.
Tests: actions per type and state; header state from fixtures; rollback on failure.
Phone: save and unsave an album, subscribe and unsubscribe, then confirm each in the official app. These change the real account, so use items the owner agrees to.

### C. Playlists

- **Calls** [memory]: `playlist/create`, `playlist/delete`, `playlist/get_add_to_playlist`, `browse/edit_playlist` with the actions add video, remove video (needs each row's `setVideoId`), move video before, set name, set description, set privacy.
- `MusicItem.Song` gains `setVideoId: String?`, the id of the row rather than of the song: the same song can be in a playlist twice.
- **UI**: a Save to playlist sheet (recent first, New playlist on top, a "already there" warning), New playlist with privacy, Playlist details, a track-list editor with drag and remove, Delete with a confirmation that names the playlist, save the queue as a playlist.
- **Collaborative playlists**: probe only. Build if the web client exposes the invite link, otherwise move it to "cannot be 1:1".

Files: new `ui/playlist/*`, `data/PlaylistActions.kt`, `ytm/*`, `ui/browse/*`, `ui/player/QueueSheet.kt`, `ui/shell/*`.
Tests: every request body; edits by `setVideoId` with duplicate songs; a reorder that fails is put back.
Phone: only on a playlist created for the test, and deleted after.

### D. Player and listening

- **History**: `FEmusic_history` [memory] grouped by day; remove an entry through its menu token.
- **Report phone plays to YouTube**: the `/player` response's `playbackTracking` URLs, requested signed in once a track has really been listened to [memory]. Needed for History, Recap and recommendations. **It changes the account's data, so it ships with a switch and the owner picks the default.** The visionOS stream call is anonymous, so this needs one more signed-in call per track.
- **Related** tab (`MPTR…`, answered with five shelves) and **credits** (`MPTC…`: performed, written, produced by) [probe].
- **Sleep timer**: minutes or end of track, with a fade. On the PC it sends Pause, and the service must stay alive until then.
- **Speed**, **Equalizer** (open the system panel with the player's audio session id), **consistent volume** (the loudness value in the `/player` response [memory]), **crossfade** (ExoPlayer has none; needs two players, so it is last and may be dropped), seek step.
- **Data rules**: Wi‑Fi only streaming, HD video on Wi‑Fi only, never play videos. Recently played downloads as a second rule in `SmartRules`.
- **Dismiss queue** on the phone.

Files: `playback/{LocalEngine,MeteoraSessionService}.kt`, new `playback/SleepTimer.kt`, `playback/PlaybackReporter.kt`, `stream/InnerTubeStreams.kt`, `rust/meteora-core` (loudness and tracking fields), `ui/player/*`, `ui/shell/SettingsScreens.kt`, `downloads/SmartRules.kt`.
Tests: timer with virtual time; what counts as a play; gain from loudness; `cargo test` for the parsing.

### E. Home, Explore, Search

- **Home chips**: `browse` with the chip's `browseId` and `params` returned the filtered shelves [probe]. Home paging depends on the probe in A.
- **Speed dial** and pins: probe whether the web client returns it signed in; if not, keep pins on the phone and say so.
- **Explore**: `FEmusic_explore`, `FEmusic_new_releases`, `FEmusic_charts`, `FEmusic_moods_and_genres` all answered [probe]. Moods are `musicNavigationButtonRenderer`, which the parser does not know yet.
- **Search**: the remaining filters (take `params` from the response's own chips instead of hard-coding them), paging, recent searches kept on the phone, search in library and downloads, voice search through Android's recognizer, Restricted mode.

Files: `ytm/*`, `ui/browse/{HomeLibrary,SearchScreen}.kt`, new `ui/explore/*`, new `data/SearchHistory.kt`, `ui/shell/*`.
Tests: fixtures for chips, moods, charts, new releases, each filter.

### F. Podcasts, uploads, accounts

- **Podcasts**: show and episode pages, resume position, speed, trim silence, New episodes, download and auto-download. The parser currently treats a show as a playlist.
- **Uploads**: list and play first (`FEmusic_library_privately_owned_*` [memory]). **Whether the stream path plays private uploads is unknown**; probe before promising it. Uploading files afterwards.
- **Accounts**: the brand-account picker (`account/accounts_list`, `X-Goog-PageId`), open since M4.

### G. System

- Home-screen widgets (Glance), launcher shortcuts, Quick Settings tile.
- Android Auto and "play … on Meteora": `MediaSessionService` becomes a `MediaLibraryService` with a browse tree. A sideloaded app appears in Android Auto only with its developer option for unknown sources on.
- Device files: MediaStore with the audio permission. Phone only: the PC cannot play them.
- Captions on videos.

### H. Social, last

Comments (read first), activity feed. The comments tab exists in the `next` response [probe], but its contents were not requested. Posting stays out unless asked for.

### I. Your own themes (asked for on 2026-12-26, not part of parity)

The owner asked for custom theming, "maybe CSS or something better". CSS has nothing to style here: the app is native Compose. Instead, a theme made in the app:

- **What it sets:** the colours of `Palette` (background, raised surfaces, text, three accents, red, light or dark), the look it starts from (`LookId`), and on top of that look its corners, outline, shadow, gradient and typeface (`Look`).
- **Editor:** in Settings → Appearance, "New theme" starts from a copy of any theme, with a live preview and a warning when text on background is hard to read.
- **Sharing:** export and import as a small JSON file with a format version. An imported file is untrusted: known fields only, values clamped, a size limit, no fonts or links in it.
- **Storage:** `ThemeStore` keeps the list; `AppTheme` gains a `Custom` kind. A deleted or unreadable theme falls back to Album art.

Files: `ui/theme/{Themes,ThemeStore,Look}.kt`, `ui/settings/AppearanceSettings.kt`, new `ui/settings/ThemeEditor.kt`, both `strings.xml`.
Tests: JSON round trip, unknown and broken files, clamping, contrast, the fallback.
When: after C, unless the owner wants it sooner.

## The three players

Library, playlists, history, search and Explore talk to YouTube directly, so they are the same whatever plays the music. Playback features differ:

| Feature | This phone | YTMDesktop | pear-desktop |
|---|---|---|---|
| Play a song, album, playlist, radio | yes | yes | no direct call; needs the queue workaround |
| Play next / add an album or playlist | yes | yes, in one call | track by track |
| Sleep timer, Related, credits, lyrics | yes | yes | yes |
| Speed, equalizer, consistent volume, crossfade, video | yes | no: not in its API | no: not in its API |
| Dismiss queue | yes | not in its documented commands | yes (`DELETE queue`) |
| Device files | yes | no | no |

Controls a target cannot do are hidden for it, not shown disabled.

### pear-desktop ("YouTube Music" by th-ch, 3.12.1)

Read from the installed app's `api-server` plugin code. **Not tried against the running server**: port 26538 refused connections when tested.

- **Pairing**: `POST /auth/{id}` waits while the PC asks Allow or Deny, then returns a token without an expiry. An id allowed before gets a new token without a question, so the id must be random per install and kept secret. There is no code to compare.
- **State**: `GET /api/v1/ws` is a plain WebSocket with JSON. It reports the song, position, volume, repeat and shuffle, but **no queue and no like status**: refetch `GET queue` and `GET like-state` on track changes.
- **Commands**: play, pause, next, previous, seek, volume, mute, shuffle, repeat (by number of button presses), like, dislike, and queue add, move, remove, jump, clear.
- **Playing something new**: no equivalent of `changeVideo`. Candidate: insert the song after the current one, wait until it shows in the queue, jump to it, then add the rest one by one from Meteora's own `watchQueue`. To be proven by a spike before anything else is built.
- **Finding it**: no mDNS advertisement found; a scan can look for port 26538, plus manual entry. Plain HTTP, so `HostPolicy` applies as it is.
- **Shape in Meteora**: an interface `companion/PcBackend` (state flow, commands, play intents, capabilities) with the present YTMDesktop code behind it unchanged; `PairedPc` gains `kind`, defaulting to YTMDesktop for existing pairings; `PairingViewModel` branches after the player is recognised.

Files: `companion/*` (new `companion/pear/*`), `data/{PlayerRepository,PairedPcStore}.kt`, `companion/discovery/*`, `ui/pairing/*`, both `strings.xml`.

## Decisions for the owner

1. Report phone plays to YouTube (slice D): on, off, or asked at first use.
2. pear-desktop before or after slice A. They share almost no files.
3. Whether podcasts and uploads (slice F) are wanted at all; they are the largest part that is not about music pages.

## Not covered by the measurement

The portrait layout, the player's own ⋮ menu (from the older list), the playlist details form, the Notifications settings, the Downloads filter's contents and the podcast pages were not opened. Read them at the start of the slice that needs them.
