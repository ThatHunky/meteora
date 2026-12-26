# Crash and usage reports (opt-in)

**Decided by the owner (2026-12-26):** opt-in; sent to the owner's own VPS, no third-party SDK; daily counts plus performance.

## What is sent, and what never is

Two switches in Settings → About, both off: **Crash reports** and **Usage counts**. The app asks once, on the third opening. "No thanks" is final.

- **Every report:** a random id for that one report (so a repeated send is not counted twice), app version, debug or release, Android version, phone model, language.
- **Usage, once a day:** the day and a list of counters (screens opened, playback on PC or phone, features used, how long songs took to start in six steps, stream failures by kind).
- **Crash, "not responding", native crash:** the day, the error's type and the code lines.
- **Never:** songs, searches, playlists, account, cookies, PC name or address, error messages, any number that marks the install.

How that is kept true rather than promised:

- A counter is a `Metric` from a fixed enum, or ExoPlayer's numeric error code. No call takes a string.
- Exception messages are left out: they can hold video ids, titles and addresses.
- No install id. One daily report is one active person, so active people can be counted; who comes back cannot.
- The receiver takes only known fields and keeps no IP address. Cloudflare, in front of the VPS, sees the address, as for any site.

Nothing is counted or written before the switch is on. Switching off deletes what was not sent yet.

## App (`report/`)

- `Metric.kt`: the counters. `ReportFiles.kt`: today's counts and reports waiting, as files (no Android, unit-tested). `Reports.kt`: switches, counting, crash handler, `ApplicationExitInfo` for ANR and native crashes. `ReportWorker.kt`: sending over WorkManager, when there is a network.
- A day is closed when the next one starts. Work is put in for shortly after midnight plus up to 3 h, so a phone that never opens the app again still reports its last day.
- 2xx: the report is deleted. 400, 413, 422: deleted too, the server will never take it. Anything else: tried again later.
- Hooks: `MeteoraActivity` (opened), `MeteoraShell` (screens), `PlaybackRouter` (commands, target), `MusicActions`, `LocalEngine` (start time, errors), `StreamResolver` (which way a stream was found).
- UI: `ui/report/ReportUi.kt`: the question, the About section, and "See what is sent" with the real contents.
- Address: `BuildConfig.REPORT_URL`; `-PreportUrl=http://127.0.0.1:8799/v1/report` for tests with `adb reverse`.

## Receiver (`server/reports/`)

Python's standard library and SQLite: nothing to update. Listens on 127.0.0.1 behind Caddy, in a systemd sandbox. 32 KB per report, 60 an hour per address (kept in memory only), 5,000 a day in all. Deletes after 180 days, checked every hour and not only when a report comes in. The database is kept under 200 MB; when it is full the oldest reports go first. `reports.py summary` prints the numbers.

## Reading a crash from a release build

Release code is renamed by R8. `scripts/release.ps1` keeps each build's `mapping.txt` in `mappings/<versionCode>.zip` (git-ignored). `scripts/reports.ps1` prints the summary and translates the crashes.

## Not in this

Widget and tile use, songs lost to a network that is off, Telegram alerts.

## Going live

A DNS record for `meteora.dobrovolskyi.com.ua` (the owner), the service and a Caddy block on the VPS (asks first).
