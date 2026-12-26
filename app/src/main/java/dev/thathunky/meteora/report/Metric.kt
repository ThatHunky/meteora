package dev.thathunky.meteora.report

/**
 * Everything usage reports can count. A fixed list on purpose: nothing takes a string, so a song,
 * a search or a name cannot end up in a report. The key sent is the name in snake case.
 */
enum class Metric {
    Opened,

    // Screens
    ScreenHome, ScreenSearch, ScreenLibrary, ScreenAlbum, ScreenPlaylist, ScreenArtist, ScreenDownloads, ScreenOther, ScreenSettings,
    ScreenEditPlaylist, ScreenPairing, ScreenSignIn, ScreenPlayer,

    // What was done
    PlayPhone, PlayPc, PlayDownloaded, Next, Previous, Seek, Shuffle, Repeat, Like, Dislike, Save, Radio, QueueAdd, Download,
    VideoOn, Voice, Shortcut, ToPhone, ToPc,

    // How long a song took to start on the phone, from the tap
    StartUnderHalf, StartUnder1, StartUnder2, StartUnder5, StartUnder10, StartOver10,

    // Which way a stream was found, and what went wrong
    StreamWeb, StreamDirect, StreamYtdlp, StreamWebFailed, StreamDirectFailed, StreamFailed, StreamOffline,
    PlaybackRefused, PlaybackOffline, PlaybackNoPicture, PlaybackSkipped,
    ;

    val key: String = name.replace(Regex("(?<=[a-z0-9])[A-Z]")) { "_" + it.value }.lowercase()

    companion object {
        fun startedAfter(ms: Long): Metric = when {
            ms < 500 -> StartUnderHalf
            ms < 1_000 -> StartUnder1
            ms < 2_000 -> StartUnder2
            ms < 5_000 -> StartUnder5
            ms < 10_000 -> StartUnder10
            else -> StartOver10
        }
    }
}
