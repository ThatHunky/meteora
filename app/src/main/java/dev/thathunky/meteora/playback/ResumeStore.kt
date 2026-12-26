package dev.thathunky.meteora.playback

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Where podcast episodes were left on this phone. Kept here only. */
@Singleton
class ResumeStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("resume", Context.MODE_PRIVATE)
    private val at: LinkedHashMap<String, Long> by lazy {
        LinkedHashMap(prefs.getString(KEY, null)?.let { runCatching { Json.decodeFromString(FORMAT, it) }.getOrNull() }.orEmpty())
    }

    /** Where to go on, or 0. */
    @Synchronized
    fun position(videoId: String): Long = at[videoId] ?: 0

    @Synchronized
    fun left(videoId: String, positionMs: Long, durationMs: Long) {
        // Re-put, so the ones heard last stay the longest.
        at.remove(videoId)
        if (worthKeeping(positionMs, durationMs)) at[videoId] = positionMs
        while (at.size > MAX) at.remove(at.keys.first())
        prefs.edit().putString(KEY, Json.encodeToString(FORMAT, at)).apply()
    }

    companion object {
        private const val MAX = 200
        private const val KEY = "positions"
        private val FORMAT = MapSerializer(String.serializer(), Long.serializer())

        /** Not the first moments, and not an episode that is as good as over. */
        fun worthKeeping(positionMs: Long, durationMs: Long): Boolean =
            positionMs >= 15_000 && (durationMs <= 0 || positionMs < durationMs * 95 / 100)
    }
}
