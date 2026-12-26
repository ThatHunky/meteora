package dev.thathunky.meteora.companion.pear

import dev.thathunky.meteora.companion.RepeatMode
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.QueueEntry
import dev.thathunky.meteora.domain.Track
import dev.thathunky.meteora.domain.TrackState
import dev.thathunky.meteora.domain.withArtSize
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.YtmParser
import dev.thathunky.meteora.ytm.queueItems
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class PearSong(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val imageSrc: String? = null,
    val songDuration: Double = 0.0,
    val elapsedSeconds: Double? = null,
    val isPaused: Boolean? = null,
)

/** A socket message. Each type carries only its own fields. */
@Serializable
data class PearMessage(
    val type: String = "",
    val song: PearSong? = null,
    val isPlaying: Boolean? = null,
    val position: Double? = null,
    val volume: Double? = null,
    val muted: Boolean? = null,
    val repeat: String? = null,
    val shuffle: Boolean? = null,
)

/** One queue place. [song] is null for an entry that could not be read; it still counts as a place. */
data class PearEntry(val videoId: String, val song: MusicItem.Song?)

/** Everything known about the player, put together from the socket, the queue and the like state. */
data class PearState(
    val song: PearSong? = null,
    val isPlaying: Boolean = false,
    val position: Double = 0.0,
    val reportedAtMs: Long = 0,
    /** What the PC shows, 0–100: the slider's place, or the loudness itself with [preciseVolume]. */
    val volume: Int = 100,
    val preciseVolume: Boolean = false,
    val muted: Boolean = false,
    val repeat: RepeatMode = RepeatMode.None,
    val shuffle: Boolean = false,
    val queue: List<PearEntry> = emptyList(),
    val selected: Int = -1,
    val like: LikeStatus = LikeStatus.Unknown,
    /** The list this app started; the player does not report one. */
    val playlistId: String? = null,
) {
    fun with(m: PearMessage, nowMs: Long): PearState {
        val changed = m.type == "VIDEO_CHANGED" || m.type == "PLAYER_INFO"
        return copy(
            song = if (changed) m.song?.takeIf { it.videoId.isNotEmpty() } else song,
            like = if (changed && m.song?.videoId != song?.videoId) LikeStatus.Unknown else like,
            isPlaying = m.isPlaying ?: if (changed) m.song?.isPaused == false else isPlaying,
            position = m.position ?: position,
            // The position holds only for the moment it was reported in.
            reportedAtMs = if (m.position != null) nowMs else reportedAtMs,
            volume = m.volume?.let { if (preciseVolume) it.roundToInt().coerceIn(0, 100) else PearVolume.slider(it, volume) } ?: volume,
            muted = m.muted ?: muted,
            repeat = when (m.repeat) {
                null -> repeat
                "ALL" -> RepeatMode.All
                "ONE" -> RepeatMode.One
                else -> RepeatMode.None
            },
            shuffle = m.shuffle ?: shuffle,
        )
    }

    fun withQueue(root: JsonElement?): PearState {
        val items = ((root as? JsonObject)?.get("items") as? JsonArray).orEmpty()
        val places = items.map { it.queueItems().firstOrNull() }
        return copy(
            // One by one: commands go by place, and the watch queue parser drops repeated songs.
            queue = items.mapIndexed { i, item ->
                PearEntry((places[i]?.get("videoId") as? JsonPrimitive)?.contentOrNull.orEmpty(), YtmParser.watchQueue(item).songs.firstOrNull())
            },
            selected = places.indexOfFirst { (it?.get("selected") as? JsonPrimitive)?.contentOrNull == "true" },
        )
    }

    fun toDomain(): PlaybackState {
        val entry = queue.getOrNull(selected)?.takeIf { it.videoId == song?.videoId }?.song
        return PlaybackState(
            trackState = if (isPlaying) TrackState.Playing else TrackState.Paused,
            progressSec = position,
            reportedAtMs = reportedAtMs,
            volume = volume,
            muted = muted,
            adPlaying = false,
            track = song?.let { s ->
                Track(
                    videoId = s.videoId,
                    title = entry?.title ?: s.title,
                    artist = entry?.artists?.joinToString(", ") { it.name }?.ifBlank { null } ?: s.artist,
                    album = entry?.album?.name ?: s.album,
                    albumId = entry?.album?.browseId,
                    artistChannelId = entry?.artists?.firstOrNull()?.browseId,
                    durationSec = s.songDuration,
                    artworkUrl = (entry?.thumbnail ?: s.imageSrc)?.withArtSize(1080),
                    like = like,
                    isLive = false,
                )
            },
            queue = queue.map { e ->
                QueueEntry(
                    e.videoId,
                    e.song?.title.orEmpty(),
                    e.song?.artists.orEmpty().joinToString(", ") { it.name },
                    e.song?.duration.orEmpty(),
                    e.song?.thumbnail?.withArtSize(226),
                )
            },
            automix = emptyList(),
            selectedIndex = selected,
            repeat = repeat,
            shuffle = shuffle,
            isGenerating = false,
            playlistId = playlistId,
        )
    }
}

/**
 * The player takes the slider's position and reports how loud that is: `(16^(x/100) - 1) / 15`.
 * Its "Precise Volume" plugin sets the loudness itself with the wheel and the arrow keys and shows
 * that number, so the same report then means another percentage on the PC.
 */
object PearVolume {
    fun loudness(slider: Int): Double = (16.0.pow(slider / 100.0) - 1) / 15 * 100

    /** The slider's position behind [loudness]; [last], when that fits, since the reported whole number is coarse. */
    fun slider(loudness: Double, last: Int): Int =
        if (kotlin.math.abs(loudness(last) - loudness) < 1) last else slider(loudness)

    fun slider(loudness: Double): Int = (100 * ln(1 + 15 * loudness.coerceIn(0.0, 100.0) / 100) / ln(16.0)).roundToInt()
}
