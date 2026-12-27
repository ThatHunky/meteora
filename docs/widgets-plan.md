# Four home-screen widgets

**Why.** The one widget is a plain bar. Four columns wide on a five-column home screen its title has room for six letters, its preview is empty, and a video's wide picture fills half the cover. Wanted: more advanced and more useful ones.

| Widget | Shows | Presses |
|---|---|---|
| Player (`playback.PlayerWidget`, the name stays: placed widgets point at it) | cover, title, artist, time and progress | like, previous, play, next, phone or PC |
| Up next | the song and up to 20 that follow, scrolling | a song jumps to it; play, next |
| Quick starts | up to 8 tiles picked by the user: Liked, Downloads, Search, playlists, albums, artists | a tile plays (Search opens the app) |
| Lyrics | the line before, the line sung, the lines after | play; elsewhere opens the app |

## How

- **Plain `RemoteViews`,** no library: scrolling lists and size-dependent layouts are in Android 12, our minSdk. The system's colours, as now.
- **`widget/Widgets`** (singleton) draws all four and follows `PlaybackRouter` from the session service, which already runs whenever something plays. It replaces the companion functions of `PlayerWidget`.
- **Always a full `updateAppWidget`,** never a partial one: partial updates are not made for size-dependent layouts. The cover does not flash because loaded covers are kept (8 MB): a redraw has it at once. A cover not loaded yet is drawn as the placeholder first, then again.
- **Movement** (added after the four were built): the cover, the words and the lyric lines each sit in a `ViewFlipper`. A change adds the new view and turns to it; 600 ms later the whole flipper is replaced. Nothing may count on which child shows, because a launcher that is not in front misses drawings and gets only the last. The flipper is replaced and not emptied, because emptying it sets its animations off again. Off when the phone's animations are off.
- **Layout by size** for the player: cover and play; a bar; two rows; two rows with progress; a large cover.
- **Time** is a `Chronometer`, which counts by itself. While paused it is plain text, because a stopped one takes the moment it is drawn. The bar moves at most every 5 s, and at once after a seek (looked at every second). Nothing ticks while paused, with the screen off, or with no such widget placed.
- **Lyrics** come from `LyricsRepository`, asked only when a lyrics widget is placed. Same rule for ticking. Without timed lyrics it says so.
- **Presses** go to `widget/WidgetPress` (not exported), which holds the session service (`SessionControl`) while the command runs. A quick start waits until something new plays (6 s), because the service would otherwise end before the queue has loaded. If nothing starts, a toast says so.
- **A press after the process died** on the phone finds no queue: the widgets then show "Nothing playing", where play opens the app, instead of doing nothing.
- **Quick starts** are kept per widget (`QuickStartStore`, app-private preferences) and chosen in `QuickStartsActivity`, also later through the launcher's edit button. Without a choice: Liked, Downloads, Search. Signed out, only those are offered.
- **Previews:** the layouts hold sample words and `previewLayout` points at them. A placed widget starts from `widget_loading`, so nobody sees the sample.

## Files

New: `widget/{Widgets,WidgetViews,WidgetPress,QuickStarts,QuickStartsActivity}.kt`, `widget/{UpNextWidget,QuickStartsWidget,LyricsWidget}.kt`, `res/layout/widget_*.xml`, `res/xml/widget_*.xml`, icons. Changed: `PlayerWidget`, `SessionControl`, `MeteoraSessionService`, manifest, both `strings.xml`.

## Tests

JVM: what each widget shows for a state (nothing, playing, PC without pairing, end of queue, 20 at most), time text, quick start ids both ways and defaults, the shown lyric lines (before the first, last, empty line), when the next redraw is due.

Phones: OnePlus 7T (Android 15) and Pixel 9 Pro (Android 17): place, play, pause, next, previous, resize, tap a queue song, each kind of tile, lyrics following a song and a seek, screen off. Like and the PC side against the stand-in server, so nothing changes on the account.

## Then: Remote Compose, tried on the Pixel

Google's newer engine draws a document in the launcher (`RemoteViews.DrawInstructions`), so progress could move smoothly. `androidx.compose.remote` is at 1.0.0-alpha26 (16 December 2026), with renames in most releases. It goes in only if a document made by it draws correctly on Android 17, takes presses, costs little size and falls back to the layouts above on older phones. Otherwise the result is written down and it stays out.

**So far (2026-12-27): it stays out.** The calls for making a widget document (`RcPlatformProfiles.WIDGETS_V6`, the writer, `HostAction`) are all marked as internal to the library, "until creation APIs are public". A trial app with a gliding bar and a press counter builds, and its whole shrunk APK is 0.25 MB, so size is no obstacle. It is not in this repo. On the Pixel (Android 17) it passed: the launcher draws the 361-byte document, the bar moves 1–2 px at a time with no updates from the app, and presses reach the app. So the one thing in the way is that Google has not opened those calls. Look again when Remote Compose or Glance makes them public.

One commit per widget.
