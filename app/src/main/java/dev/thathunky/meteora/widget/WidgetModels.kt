package dev.thathunky.meteora.widget

import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.TrackState

// What each widget shows, without Android: compared, so a widget is redrawn only when one of these changes.

/** The song's line every widget with a player in it has. */
data class NowShown(val title: String?, val artist: String, val artwork: String?, val playing: Boolean) {
    companion object {
        fun of(s: PlaybackState?) = NowShown(s?.track?.title, s?.track?.artist.orEmpty(), s?.track?.artworkUrl, s?.isPlaying == true)
    }
}

/** [onPhone] is null when no PC is paired: there is nowhere to move to, and shuffle takes that button. */
data class PlayerShown(
    val now: NowShown,
    val like: LikeStatus,
    val shuffle: Boolean,
    /** 0 when unknown or live: no progress is shown. */
    val lengthSec: Int,
    /** Playing and not waiting for data, so the time counts. */
    val counting: Boolean,
    val onPhone: Boolean?,
) {
    companion object {
        fun of(s: PlaybackState?, onPhone: Boolean, paired: Boolean) = PlayerShown(
            now = NowShown.of(s),
            like = s?.track?.like ?: LikeStatus.Unknown,
            shuffle = s?.shuffle == true,
            lengthSec = s?.track?.takeIf { !it.isLive }?.durationSec?.toInt()?.coerceAtLeast(0) ?: 0,
            counting = s?.trackState == TrackState.Playing,
            // On the PC the way back to the phone is always there.
            onPhone = onPhone.takeIf { paired || !onPhone },
        )
    }
}

/** One song of the queue, with its place in the whole of it. */
data class NextSong(val index: Int, val videoId: String, val title: String, val artist: String, val artwork: String?)

data class UpNextShown(val now: NowShown, val songs: List<NextSong>) {
    companion object {
        const val MAX = 20

        fun of(s: PlaybackState?) = UpNextShown(
            NowShown.of(s),
            // With nothing selected there is no "next": YouTube is between two songs.
            if (s == null || s.selectedIndex < 0) emptyList()
            else s.queue.withIndex().drop(s.selectedIndex + 1).take(MAX).map { (i, q) -> NextSong(i, q.videoId, q.title, q.artist, q.artworkUrl) },
        )
    }
}

/** How far a progress bar of 1000 steps is. */
fun progressOf1000(positionSec: Double, lengthSec: Int): Int =
    if (lengthSec <= 0) 0 else (positionSec / lengthSec * 1000).toInt().coerceIn(0, 1000)

/**
 * Whether the position moved by itself since a widget was drawn at [drawnAtMs] with [drawnSec]:
 * further off than this and somebody has seeked.
 */
fun seeked(drawnSec: Double, drawnAtMs: Long, nowSec: Double, nowMs: Long, speed: Float): Boolean =
    kotlin.math.abs(drawnSec + (nowMs - drawnAtMs) / 1000.0 * speed - nowSec) > 1.5
