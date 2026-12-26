# Choosing the app icon

**What:** Settings → Appearance → App icon: Light (off-white ground, orange-red button) or Dark (black ground, white button, orange-red triangle).

**How:** Android takes a launcher icon from the launcher entry, so each icon is an `activity-alias` and exactly one is on.

- The real activity is renamed `MeteoraActivity` and is always on. Widget, tile, notification, shortcuts and voice search point at it, so they work with either icon.
- The light alias keeps the old activity's name, `.MainActivity`. Home-screen icons placed before the update point at that name and stay. Do not rename it.
- The dark alias is `.DarkIcon`, off until chosen.
- `ui/theme/AppIconStore` switches them. The choice is read back from Android, not kept in a second place that could disagree.
- App info, the installer and notifications show the application's icon, which is always the light one. An app cannot change that.

**Files:** manifest, `MeteoraActivity.kt` (renamed), `ui/theme/AppIconStore.kt` (new), `AppearanceSettings.kt`, `mipmap-anydpi/ic_launcher{,_dark}.xml`, `drawable/ic_launcher_foreground_dark.xml`, `values/colors_icon.xml`, `xml/shortcuts.xml`, both `strings.xml`. The widget's empty cover gets its own drawable: the icon's black waves would be lost on a dark widget.

**Tests:** exactly one entry is on for each choice; the entry names match the manifest.

**On a phone:** update over the previous build, switch to Dark and back. One launcher entry each time, it opens the app, long-press shortcuts are there, music does not stop. See whether the switch closes the app.
