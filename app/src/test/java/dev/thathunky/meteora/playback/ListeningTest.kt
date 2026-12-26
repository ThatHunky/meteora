package dev.thathunky.meteora.playback

import dev.thathunky.meteora.companion.RepeatMode
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.TrackState
import dev.thathunky.meteora.ui.player.minutesLeft
import dev.thathunky.meteora.ui.player.snapSpeed
import dev.thathunky.meteora.ui.player.speedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningTest {
    @Test fun loudTracksGoDownAndQuietOnesStay() {
        assertEquals(1f, Loudness.gain(null))
        assertEquals(1f, Loudness.gain(-6.0))
        assertEquals(1f, Loudness.gain(Double.NaN))
        assertEquals(0.5f, Loudness.gain(6.0206), 0.001f)
        assertTrue(Loudness.gain(500.0) > 0f)
    }

    @Test fun aPlayCountsAfterHalfAMinuteOrHalfTheTrack() {
        assertFalse(PlayReporter.heardEnough(29_999, 200_000))
        assertTrue(PlayReporter.heardEnough(30_000, 200_000))
        assertTrue(PlayReporter.heardEnough(10_000, 20_000))
        assertFalse(PlayReporter.heardEnough(10_000, 0))
    }

    @Test fun thePositionRunsAtTheSpeed() {
        val s = PlaybackState(TrackState.Playing, 10.0, 0, 100, false, false, null, emptyList(), emptyList(), 0, RepeatMode.None, false, false, null, speed = 1.5f)
        assertEquals(13.0, s.progressAt(2_000), 0.0001)
        assertEquals(12.0, s.copy(speed = 1f).progressAt(2_000), 0.0001)
    }

    @Test fun timerAndSpeedTexts() {
        assertEquals(1, minutesLeft(60_000, 1))
        assertEquals(5, minutesLeft(300_000, 0))
        assertEquals(0, minutesLeft(0, 10))
        assertEquals("1×", speedText(1f))
        assertEquals("1.25×", speedText(1.25f))
        assertEquals("0.5×", speedText(0.5f))
        assertEquals(1f, snapSpeed(1.02f))
        assertEquals(2f, snapSpeed(3f))
    }
}
