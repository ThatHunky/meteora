package dev.thathunky.meteora.widget

import dev.thathunky.meteora.companion.RepeatMode
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.LyricLine
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.QueueEntry
import dev.thathunky.meteora.domain.Track
import dev.thathunky.meteora.domain.TrackState
import dev.thathunky.meteora.playback.MediaNode
import dev.thathunky.meteora.ytm.MusicItem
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

    @Test fun `a seek is seen while nothing plays, and only then`() {
        assertEquals(30, standsAt(playing(state = TrackState.Paused, progress = 30.4)))
        assertEquals(180, standsAt(playing(state = TrackState.Paused, progress = 180.0)))
        assertNull(standsAt(playing(progress = 30.4)))
        // The words are being looked for then: waiting for data must not start that over.
        assertNull(standsAt(playing(state = TrackState.Buffering)))
        assertNull(standsAt(null))
    }

    @Test fun `what already played is not what was started`() {
        val before = playing(progress = 60.0)
        // Five seconds on, the same song.
        assertFalse(startedAnew(before, 1_000, before, 6_000))
        assertFalse(startedAnew(before, 1_000, before.copy(progressSec = 65.0, reportedAtMs = 5_000), 6_000))
        assertFalse(startedAnew(before, 1_000, before.copy(trackState = TrackState.Paused), 6_000))
        assertFalse(startedAnew(null, 0, null, 6_000))
        assertFalse(startedAnew(null, 0, playing(state = TrackState.Paused), 6_000))
        assertTrue(startedAnew(null, 0, playing(), 6_000))
        assertTrue(startedAnew(before, 1_000, playing(at = 1), 6_000))
        assertTrue(startedAnew(before, 1_000, playing(songs = 5), 6_000))
        // The same list from its beginning.
        assertTrue(startedAnew(before, 1_000, before.copy(progressSec = 0.0, reportedAtMs = 5_000), 6_000))
    }

    @Test fun `what follows keeps its place in the queue`() {
        assertEquals(listOf(2 to "v2", 3 to "v3"), UpNextShown.of(playing(songs = 4, at = 1)).songs.map { it.index to it.videoId })
        assertTrue(UpNextShown.of(playing(songs = 4, at = 3)).songs.isEmpty())
        assertEquals(UpNextShown.MAX, UpNextShown.of(playing(songs = 60, at = 5)).songs.size)
        assertTrue(UpNextShown.of(null).songs.isEmpty())
        // Between two songs the PC has a queue with nothing selected.
        assertTrue(UpNextShown.of(playing(songs = 4).copy(selectedIndex = -1)).songs.isEmpty())
    }

    @Test fun `tiles fill row after row`() {
        assertEquals(listOf(0..3, 4..5), tileRows(6, 4, 2))
        assertEquals(listOf(0..3), tileRows(6, 4, 1))
        assertEquals(listOf(0..1, 2..3), tileRows(8, 2, 2))
        assertTrue(tileRows(0, 4, 2).isEmpty())
    }

    @Test fun `quick starts keep the order of choosing and stop at the limit`() {
        val a = QuickStart("playlist/PLa", "A")
        val two = QuickStart.fixed.toggled(QuickStart.liked).toggled(a)
        assertEquals(listOf("downloads", "search", "playlist/PLa"), two.map { it.id })
        // Known by its id: a playlist renamed since is still the one that was chosen.
        assertEquals(listOf("downloads", "search"), two.toggled(a.copy(title = "Renamed")).map { it.id })
        val full = (1..QuickStart.MAX).map { QuickStart("playlist/$it") }
        assertEquals(full, full.toggled(a))
        assertEquals(QuickStart.MAX - 1, full.toggled(full.first()).size)
    }

    @Test fun `a tile starts what a car would`() {
        val album = MusicItem.Album("MPREb_x", "Name", "", "cover", null)
        assertEquals(QuickStart("album/MPREb_x", "Name", "cover"), QuickStart.of(album))
        assertEquals(MediaNode.Album("MPREb_x"), MediaNode.parse(QuickStart.of(album).id))
        assertEquals(MediaNode.Liked, MediaNode.parse(QuickStart.liked.id))
    }

    private val lines = listOf(LyricLine(1_000, "one"), LyricLine(4_000, " "), LyricLine(9_000, "three"))

    @Test fun `the lines around the one being sung`() {
        assertEquals(LinesShown("", "♪", listOf("one", "♪", "three")), LinesShown.of(lines, -1))
        assertEquals(LinesShown("", "one", listOf("♪", "three")), LinesShown.of(lines, 0))
        // A line without words is music, not a hole.
        assertEquals(LinesShown("one", "♪", listOf("three")), LinesShown.of(lines, 1))
        assertEquals(LinesShown("♪", "three", emptyList()), LinesShown.of(lines, 2))
    }

    @Test fun `the next line is waited for, but a seek is seen within a second`() {
        assertEquals(300, untilNextLineMs(lines, 0, 3_700, 1f))
        assertEquals(150, untilNextLineMs(lines, 0, 3_700, 2f))
        assertEquals(1_000, untilNextLineMs(lines, 1, 4_000, 1f))
        assertEquals(1_000, untilNextLineMs(lines, 2, 9_500, 1f))
        assertEquals(50, untilNextLineMs(lines, 0, 4_100, 1f))
    }
}
