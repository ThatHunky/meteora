package dev.thathunky.meteora.playback

import kotlin.math.pow

/** Consistent volume, as YouTube does it: a track above the target is turned down, a quiet one is left alone. */
object Loudness {
    /** What to multiply the volume by for a track [loudnessDb] over YouTube's target. */
    fun gain(loudnessDb: Double?): Float {
        if (loudnessDb == null || !loudnessDb.isFinite() || loudnessDb <= 0) return 1f
        return 10.0.pow(-loudnessDb / 20).toFloat().coerceIn(0.05f, 1f)
    }
}
