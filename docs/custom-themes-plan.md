# Your own themes

Slice I of [full-parity-plan.md](full-parity-plan.md), asked for on 2026-12-26 ("custom theming, maybe CSS or something better"). CSS has nothing to style in a Compose app, so a theme is made in the app and shared as a small file.

## What is built

1. **Settings → Appearance:** New theme, Import; with one of your own chosen also Edit, Export, Delete.
2. **Editor:** a live preview on top; name; eight colours (background, raised surfaces, text, quiet text, three accents, errors), each with hue, saturation and brightness sliders and a hex field; the style it starts from; font, corners, outline, shadow and background gradient on top of that style. A warning names the pair of colours that is hard to read.
3. A new theme starts as a copy of the theme in use, album art included.
4. **File:** JSON with `"format": "meteora-theme"` and a version.

## Design

- `AppTheme.Fixed` gains `tweaks: LookTweaks?`; `effectiveLook` lays them over the theme's look. Choosing a Style in Settings still overrides all of it, as for the built-in themes. Saving a theme sets Style back to "From theme", so what was designed is what shows.
- Light or dark is worked out from background and text, not asked.
- `ui/theme/CustomThemes.kt`: encode and decode, pure. An imported file is untrusted: known fields only, `#RRGGBB` colours only, numbers clamped, name cut to 40 characters, 64 KB at most. Background, text and the first accent are required; the rest is filled in from them. The id is made on this phone, never read from a file.
- `ThemeStore` keeps the list as a JSON array in its preferences. An unreadable entry is skipped, and a chosen theme that is gone falls back to Album art.
- The draft in the editor is saved as the same JSON, so it survives rotation and process death.

## Tests

Round trip; broken, oversized and foreign files; clamping; missing colours filled in; fallback; tweaks over each look; contrast warnings.

## Phone

Make one from Album art, change a colour and corners, save, restart, export, delete, import it back, delete.
