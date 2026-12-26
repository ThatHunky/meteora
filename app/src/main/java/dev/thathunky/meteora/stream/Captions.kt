package dev.thathunky.meteora.stream

import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One language of a video's captions. [auto]: made by YouTube's speech recognition. */
data class CaptionTrack(val name: String, val language: String, val auto: Boolean, val url: String) {
    /** What the choice is remembered by. */
    val key: String get() = if (auto) "a.$language" else language
}

data class CaptionLine(val startMs: Long, val endMs: Long, val text: String)

object Captions {
    private fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
    private fun JsonElement?.text(key: String): String? = (at(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.list(key: String): List<JsonElement> = (at(key) as? JsonArray).orEmpty()

    /** The languages in a `/player` response. */
    fun tracks(playerJson: String): List<CaptionTrack> =
        Json.parseToJsonElement(playerJson).at("captions").at("playerCaptionsTracklistRenderer").list("captionTracks").mapNotNull { t ->
            val name = t.at("name")
            CaptionTrack(
                name = name.text("simpleText") ?: name.list("runs").joinToString("") { it.text("text").orEmpty() },
                language = t.text("languageCode") ?: return@mapNotNull null,
                auto = t.text("kind") == "asr",
                url = t.text("baseUrl")?.takeIf(::isCaptionUrl) ?: return@mapNotNull null,
            )
        }

    fun isCaptionUrl(url: String): Boolean {
        val u = runCatching { URI(url.substringBefore('?')) }.getOrNull() ?: return false
        return u.scheme == "https" && u.userInfo == null && u.host == "www.youtube.com" && u.path == "/api/timedtext"
    }

    /** The `json3` form: timed events with their words. */
    fun lines(json3: String): List<CaptionLine> =
        Json.parseToJsonElement(json3).list("events").mapNotNull { e ->
            val start = e.text("tStartMs")?.toLongOrNull() ?: return@mapNotNull null
            val text = e.list("segs").joinToString("") { it.text("utf8").orEmpty() }.trim()
            if (text.isEmpty()) null else CaptionLine(start, start + (e.text("dDurationMs")?.toLongOrNull() ?: 0), text)
        }.sortedBy { it.startMs }

    /** What to show at [ms]. Lines may overlap (recognised speech rolls on): the last one begun counts. */
    fun at(lines: List<CaptionLine>, ms: Long): String? = lines.lastOrNull { ms >= it.startMs && ms < it.endMs }?.text

    /** The remembered choice for this video: the same track, else the same language. */
    fun pick(tracks: List<CaptionTrack>, key: String?): CaptionTrack? = key?.let { k ->
        val language = k.removePrefix("a.")
        tracks.firstOrNull { it.key == k } ?: tracks.firstOrNull { it.language == language } ?: tracks.firstOrNull { it.language.substringBefore('-') == language.substringBefore('-') }
    }
}
