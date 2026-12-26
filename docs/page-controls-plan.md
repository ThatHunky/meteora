# Page controls and saving (parity slice B)

Written 2026-12-26. The slice is described in [full-parity-plan.md](full-parity-plan.md); this is how it is built.

## Probed (signed out, 2026-12-26)

- **Artist Shuffle and Radio were missing.** The header now carries them as `playButton` / `startRadioButton` with a `watchEndpoint` (`RDAO…`, `RDEM…`); the parser looked for `watchPlaylistEndpoint` only. The recorded `artist.json` shows the same.
- The artist's `subscribeButtonRenderer.channelId` is **not** the page's browse id. Subscribing must use the button's id.
- Shelf "More": Albums and Singles lead to `MPAD…` + `params` (a grid); Top songs and Videos to `VLOLAK…` + `params` (a track list, 100 rows and a token, headed by a `musicHeaderRenderer`). Some lead to `UC…` + `params` and answer with an empty page when signed out: no More is offered for those.
- Album header and rows have a `BOOKMARK_BORDER` / `BOOKMARK` toggle; rows have `likeButtonRenderer.likeStatus`.

## Not probed (from memory, needs a signed-in check)

`like/like` and `like/removelike` with `target.playlistId`; `subscription/subscribe` and `/unsubscribe` with `channelIds`; the add and remove `feedbackToken`s in a row's library toggle; `FEmusic_liked_videos`, `FEmusic_liked_albums`, `FEmusic_library_corpus_track_artists`, `FEmusic_library_corpus_artists`; the `MPLA` prefix on library artists.

## Build

| What | Where |
|---|---|
| `Shelf.more: MoreLink`, `ArtistPage` subscribe state, count, audience; `CollectionPage` saved, artists, description, shelves; `Song.liked`, `Song.library`; `saved` on albums and playlists | `ytm/YtmModels.kt`, `ytm/YtmParser.kt` |
| `savePlaylist`, `subscribe`, `playlist(id, params)`, `items(browseId, params)` (paged) | `ytm/YtmClient.kt` |
| `LibraryActions`: one map of what was changed here, on top of what the pages said. A button changes at once and goes back if YouTube refuses; signed out it says to sign in and sends nothing | new `data/LibraryActions.kt` |
| One menu for the sheet, the ⋮ on every row and the ⋮ on a page | `ui/browse/ItemActions.kt`, `MusicRows.kt`, `ui/shell/MeteoraShell.kt` |
| Album: Save, tappable artist, description, bottom shelf. Playlist: Save, find, sort. Artist: Play all, Subscribe, audience, description, More | `ui/browse/PageScreens.kt` |
| `ShelfRoute` for grids; track lists open as a playlist page with `params` | new `ui/browse/ShelfScreen.kt`, `ui/shell/Routes.kt` |
| Library: Songs, Albums, Artists, Subscriptions | `ui/browse/HomeLibrary.kt` |

Share moves from the button row into ⋮, so that Play, Shuffle, Save, Download and ⋮ fit one line.

Tokens are account-bound: `LibraryToggle.toString` hides them and nothing logs or saves them.

## Tests

Header and row state from the fixtures; artist Shuffle and Radio; More with params; request bodies; a refused change goes back; two quick taps end on the last one; signed out sends nothing; menu entries per type and state.

## Phone

Save and unsave an album, subscribe and unsubscribe, like from a row, open each Library tab, each compared with the official app. These change the real account: only with items the owner agrees to.
