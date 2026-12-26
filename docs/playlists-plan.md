# Playlists: create, edit, save to playlist

Slice C of [full-parity-plan.md](full-parity-plan.md). Written 2026-12-26, before the code.

## What is known

| Thing | How it is known |
|---|---|
| Every playlist row has `playlistItemData.playlistSetVideoId`, the id of the row and not of the song | probed signed out, 3 playlists of 100 rows |
| `playlist/get_add_to_playlist {videoIds}` exists and answers 401 `UNAUTHENTICATED` signed out | probed |
| Its answer: `playlistAddToOptionRenderer { playlistId, title, containsSelectedVideos }` | **memory** |
| `playlist/create {title, privacyStatus, videoIds or sourcePlaylistId}` answers `playlistId` | **memory** |
| `playlist/delete {playlistId}` | **memory** |
| `browse/edit_playlist {playlistId, actions[]}` answers `status: STATUS_SUCCEEDED` | **memory** |
| Actions: `ACTION_ADD_VIDEO`, `ACTION_ADD_PLAYLIST`, `ACTION_REMOVE_VIDEO`, `ACTION_MOVE_VIDEO_BEFORE`, `ACTION_SET_PLAYLIST_NAME`, `_DESCRIPTION`, `_PRIVACY` | **memory** |
| Your own playlist's header is `musicEditablePlaylistDetailHeaderRenderer`, with `editHeader.musicPlaylistEditHeaderRenderer.privacy` | **memory** |

Everything marked memory needs one run on a real account, on a playlist made for the test, before it counts as working. Because of that:

- An edit counts only if the answer says `STATUS_SUCCEEDED`. Anything else is shown as refused.
- If the list of playlists cannot be read from `get_add_to_playlist`, it falls back to the library's playlists that offer no Save (your own do not).
- Edit and Delete appear only when the page has the editable header, never by guessing.

**Update, same day:** all of it was run signed in and works, except that `containsSelectedVideos` is not sent. Details in `api-notes.md`, "Playlist editing".

## What is built

1. **Save to playlist** in the menu of a song, album and playlist, in Now Playing's ⋮, and for the whole queue from the queue sheet. A sheet with New playlist first, then your playlists. If a playlist may already have the song, it asks before adding it again.
2. **New playlist**: name and privacy (private unless changed), with what was being saved already in it. Also from Library → Playlists.
3. **Edit** on your own playlist's page: name, description, privacy, order (drag, or move up / down for TalkBack) and removing tracks. Nothing is sent until Save; then it is one request, so it is all or nothing. Leaving with changes asks first.
4. **Remove from playlist** in a track's menu on your own playlist.
5. **Delete playlist** in the page's menu, with a question that names it. The page closes afterwards.

Not in this slice: "Add a song" from inside the playlist (saving from search does the same), collaborative playlists (needs a signed-in probe), pinning.

## Design

- `ytm/YtmModels.kt`: `Song.setVideoId`, `Song.ownPlaylistId` (set by the page of your own playlist), `Playlist.own`, `CollectionPage.own: OwnPlaylist?`, `PlaylistOption`, `Privacy`, `PlaylistEdit`.
- `ytm/PlaylistEdits.kt`: `trackEdits(before, after)`, pure: removals first, then the fewest moves (rows on the longest run already in order stay). Moves are "before that row", the last one has no such row.
- `ytm/YtmClient.kt`: `playlistOptions`, `createPlaylist`, `deletePlaylist`, `editPlaylist`.
- `data/PlaylistActions.kt` (singleton): runs each change in the app's scope so closing a sheet does not stop it, one at a time; answers `Done`, `Duplicate`, `Refused`, `SignedOut`; tells open pages through `events`; raises `LibraryActions.version` so the Library reads again.
- `ui/playlist/PlaylistsViewModel.kt`, `PlaylistPrompts.kt` (the sheet and dialogs), `ui/playlist/EditPlaylistScreen.kt`.
- The whole queue goes in one request, so it is all or nothing too.

## Tests

Every request body; an edit without `STATUS_SUCCEEDED` is a refusal; duplicates ask and then go through; signed out sends nothing; the options and own-header parsing; `trackEdits` replayed against random removals and shuffles, with the same song twice; the menus.

## On the phone

Signed out: the entries are there and say to sign in; nothing opens or is sent. Signed in, with the owner's yes: make a playlist, add a song twice, an album and the queue, reorder, remove, rename, delete, and check each in the official app.
