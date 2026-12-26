# Widget, shortcuts, car, device files and captions

Step 5 of docs/full-parity-plan.md.

- **Widget and Quick Settings tile** (`PlayerWidget`, `PlayTile`): show what the session plays, on either target. A press binds the session service first (`SessionControl`), so playback on the phone starts in the foreground service and the PC is connected before the command goes. RemoteViews, no new library, the system's colours.
- **Launcher shortcuts and "play … on Meteora"**: `LaunchRequests` carries them from the activity to the shell.
- **Android Auto**: the session service is a `MediaLibraryService` with a small tree (`MediaTree`: Home, Playlists, Albums, Downloads, search). A tap goes through `MusicActions`, never into the player directly. Only the app, Android Auto, Google's assistant and controllers the system trusts may read the tree: it is the account's library. A sideloaded app shows in Android Auto only with "Unknown sources" on in its developer settings.
- **Device files** (`DeviceFiles`): MediaStore, ids `device.<n>`. Nothing about them goes to YouTube (likes, plays, lyrics id, radio, share) or to the PC. Lyrics can still come from LRCLIB when that is on.
- **Captions** (`stream/Captions.kt`): the languages in the same anonymous `/player` answer, the words as `fmt=json3` from `www.youtube.com/api/timedtext` only. Shown over the picture; the choice is kept.

Tests: node ids both ways, shortcut names, device ids, caption tracks, lines, choice and address check.
