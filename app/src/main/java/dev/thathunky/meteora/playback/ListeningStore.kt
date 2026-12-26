package dev.thathunky.meteora.playback

import android.content.Context
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The smaller playback settings (Settings → Playback). */
@Singleton
class ListeningStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)

    /** One remembered on/off choice. */
    inner class Switch(private val key: String, default: Boolean) {
        private val _on = MutableStateFlow(prefs.getBoolean(key, default))
        val on: StateFlow<Boolean> = _on.asStateFlow()

        fun set(value: Boolean) {
            _on.value = value
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    /** Louder tracks turned down to YouTube's target. */
    val evenVolume = Switch("even_volume", true)

    /** Nothing is streamed over mobile data; downloads still play. */
    val wifiOnly = Switch("stream_wifi_only", false)

    /** Video mode plays only the sound on mobile data. */
    val noMobileVideo = Switch("no_mobile_video", false)

    /** Phone plays go into the account's YouTube history. It writes to the account, so it starts off. */
    val reportPlays = Switch("report_plays", false)

    /** Pauses in podcast episodes are skipped. */
    val skipSilence = Switch("skip_silence", false)

    private val _seekStep = MutableStateFlow(prefs.getInt(KEY_STEP, 10).takeIf { it in SEEK_STEPS } ?: 10)
    /** Seconds a jump back or forward moves. */
    val seekStep: StateFlow<Int> = _seekStep.asStateFlow()

    fun setSeekStep(seconds: Int) {
        _seekStep.value = seconds
        prefs.edit().putInt(KEY_STEP, seconds).apply()
    }

    /** "Mobile data" is any metered network, as for the quality choice. */
    fun metered(): Boolean = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true

    companion object {
        val SEEK_STEPS = listOf(5, 10, 15, 30)
        private const val KEY_STEP = "seek_step"
    }
}
