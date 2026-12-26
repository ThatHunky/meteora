package dev.thathunky.meteora.playback

import android.util.Log
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Puts what the phone plays into the account's YouTube history, when the owner asked for that. */
@Singleton
class PlayReporter @Inject constructor(
    private val settings: ListeningStore,
    private val ytm: YtmClient,
    @AppScope private val scope: CoroutineScope,
) {
    /** The play already reported: one report each time a track is started. Main thread. */
    private var reported: String? = null

    /** A track has come on (also the same one again). */
    fun started() {
        reported = null
    }

    fun progress(videoId: String, positionMs: Long, durationMs: Long) {
        if (!settings.reportPlays.on.value || dev.thathunky.meteora.library.DeviceFiles.isDevice(videoId) || reported == videoId || !heardEnough(positionMs, durationMs)) return
        reported = videoId
        scope.launch {
            // Never the address or the answer: they carry the account's tokens.
            runCatching { ytm.reportPlay(videoId) }
                .onSuccess { Log.i(TAG, "play reported: $it") }
                .onFailure { Log.i(TAG, "play not reported: ${it.javaClass.simpleName}") }
        }
    }

    companion object {
        private const val TAG = "PlayReporter"

        /** Half a minute, or half of a shorter track. */
        fun heardEnough(positionMs: Long, durationMs: Long): Boolean =
            positionMs >= if (durationMs > 0) minOf(30_000L, durationMs / 2) else 30_000L
    }
}
