package dev.thathunky.meteora.ytm

import java.util.Locale

/**
 * YouTube's own words for what an item is ("Song", "Album"), as they stand in subtitles. In both
 * languages the app asks YouTube for: a word missed here is taken for an artist's name.
 */
object TypeLabels {
    private val words = setOf(
        "song", "video", "album", "single", "ep", "artist", "playlist", "episode", "podcast", "profile",
        "пісня", "відео", "альбом", "сингл", "міні-альбом", "виконавець", "плейлист", "епізод", "подкаст", "профіль",
    )

    operator fun contains(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in words
}
