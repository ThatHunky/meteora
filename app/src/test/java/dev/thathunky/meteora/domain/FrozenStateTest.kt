package dev.thathunky.meteora.domain

import dev.thathunky.meteora.companion.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class FrozenStateTest {
    private fun state(t: TrackState) = PlaybackState(
        t, 10.0, 1_000, 50, false, false, null, emptyList(), emptyList(), -1, RepeatMode.None, false, false, null,
    )

    @Test fun `a lost player stops where it was heard last`() {
        val f = state(TrackState.Playing).frozenAt(4_000)
        assertFalse(f.isPlaying)
        assertEquals(13.0, f.progressSec, 0.001)
        assertEquals(13.0, f.progressAt(60_000), 0.001)
    }

    @Test fun `a paused one is left as it is`() {
        val s = state(TrackState.Paused)
        assertSame(s, s.frozenAt(4_000))
    }

    @Test fun `the time never passes the end, playing or not`() {
        val song = Track("v", "Song", "Artist", null, null, null, 200.0, null, LikeStatus.Unknown, false)
        for (t in listOf(TrackState.Playing, TrackState.Paused, TrackState.Buffering)) {
            assertEquals(200.0, state(t).copy(track = song, progressSec = 540.0).progressAt(1_000), 0.001)
        }
    }
}
