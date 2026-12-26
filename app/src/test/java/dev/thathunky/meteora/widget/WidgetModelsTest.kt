package dev.thathunky.meteora.widget

import dev.thathunky.meteora.companion.RepeatMode
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.QueueEntry
import dev.thathunky.meteora.domain.Track
import dev.thathunky.meteora.domain.TrackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun playing(
    songs: Int = 3, at: Int = 0, state: TrackState = TrackState.Playing, live: Boolean = false, progress: Double = 10.0,
): PlaybackState {
    val queue = (0 until songs).map { QueueEntry("v$it", "Song $it", "Artist $it", "3:00", "art$it") }
    return PlaybackState(
        trackState = state, progressSec = progress, reportedAtMs = 0, volume = 50, muted = false, adPlaying = false,
        track = Track("v$at", "Song $at", "Artist $at", null, null, null, 180.7, "art$at", LikeStatus.Like, live),
        queue = queue, automix = emptyList(), selectedIndex = at, repeat = RepeatMode.None, shuffle = true, isGenerating = false, playlistId = null,
    )
}

class WidgetModelsTest {
    @Test fun `nothing plays`() {
        val p = PlayerShown.of(null, onPhone = true, paired = false)
        assertEquals(NowShown(null, "", null, false), p.now)
        assertEquals(0, p.lengthSec)
        assertFalse(p.counting)
        assertNull(p.onPhone)
    }

    @Test fun `the button that moves playback is there only when there is somewhere to go`() {
        assertNull(PlayerShown.of(playing(), onPhone = true, paired = false).onPhone)
        assertEquals(true, PlayerShown.of(playing(), onPhone = true, paired = true).onPhone)
        assertEquals(false, PlayerShown.of(playing(), onPhone = false, paired = true).onPhone)
        // A forgotten PC must not leave the widget stuck on it.
        assertEquals(false, PlayerShown.of(playing(), onPhone = false, paired = false).onPhone)
    }

    @Test fun `the time counts only while there is sound`() {
        assertTrue(PlayerShown.of(playing(), true, false).counting)
        val waiting = PlayerShown.of(playing(state = TrackState.Buffering), true, false)
        assertFalse(waiting.counting)
        assertTrue(waiting.now.playing)
        assertEquals(180, PlayerShown.of(playing(), true, false).lengthSec)
        assertEquals(0, PlayerShown.of(playing(live = true), true, false).lengthSec)
    }

    @Test fun `playing on is no change to redraw for`() {
        assertEquals(PlayerShown.of(playing(progress = 1.0), true, false), PlayerShown.of(playing(progress = 9.0), true, false))
    }

    @Test fun `progress stays inside the bar`() {
        assertEquals(500, progressOf1000(90.0, 180))
        assertEquals(1000, progressOf1000(200.0, 180))
        assertEquals(0, progressOf1000(-1.0, 180))
        assertEquals(0, progressOf1000(5.0, 0))
    }

    @Test fun `a seek is told from playing on`() {
        assertFalse(seeked(10.0, 0, 14.0, 4_000, 1f))
        assertFalse(seeked(10.0, 0, 18.0, 4_000, 2f))
        assertTrue(seeked(10.0, 0, 60.0, 4_000, 1f))
        assertTrue(seeked(60.0, 0, 5.0, 1_000, 1f))
    }

    @Test fun `what follows keeps its place in the queue`() {
        assertEquals(listOf(2 to "v2", 3 to "v3"), UpNextShown.of(playing(songs = 4, at = 1)).songs.map { it.index to it.videoId })
        assertTrue(UpNextShown.of(playing(songs = 4, at = 3)).songs.isEmpty())
        assertEquals(UpNextShown.MAX, UpNextShown.of(playing(songs = 60, at = 5)).songs.size)
        assertTrue(UpNextShown.of(null).songs.isEmpty())
        // Between two songs the PC has a queue with nothing selected.
        assertTrue(UpNextShown.of(playing(songs = 4).copy(selectedIndex = -1)).songs.isEmpty())
    }
}
