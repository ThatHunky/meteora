package dev.thathunky.meteora.playback

/**
 * Volume key presses for the PC. Its answer takes a moment, so while presses keep coming each one
 * counts from the last volume asked for; from the reported volume, several quick presses were one step.
 */
class VolumeSteps(private val now: () -> Long) {
    private var asked = 0
    private var askedAt: Long? = null

    fun step(reported: Int, by: Int): Int {
        val recent = askedAt?.let { now() - it < ANSWER_MS } == true
        return set((if (recent) asked else reported) + by)
    }

    fun set(volume: Int): Int {
        asked = volume.coerceIn(0, 100)
        askedAt = now()
        return asked
    }

    private companion object {
        const val ANSWER_MS = 2_000L
    }
}
