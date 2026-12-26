package dev.thathunky.meteora.ui.player

import android.content.Context
import android.view.View
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.data.PlaybackTarget
import dev.thathunky.meteora.playback.NerdStats
import dev.thathunky.meteora.stream.CaptionLine
import dev.thathunky.meteora.stream.CaptionTrack
import dev.thathunky.meteora.stream.Captions
import dev.thathunky.meteora.stream.StreamResolver
import dev.thathunky.meteora.stream.VideoQuality
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The Song / Video switch and the picture. Its own narrow flows: the playback state changes
 * several times a second, these only when the track or the mode does.
 */
@UnstableApi
@HiltViewModel
class VideoViewModel @Inject constructor(
    private val router: PlaybackRouter,
    private val streams: StreamResolver,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("captions", Context.MODE_PRIVATE)

    /** The captions' language ([CaptionTrack.key]), kept for the next videos too; null: off. */
    private val _captionKey = MutableStateFlow(prefs.getString("track", null))
    val captionKey: StateFlow<String?> = _captionKey.asStateFlow()

    /** The languages of the video on screen; null until known. */
    private val _captionTracks = MutableStateFlow<Pair<String, List<CaptionTrack>>?>(null)
    val captionTracks: StateFlow<Pair<String, List<CaptionTrack>>?> = _captionTracks.asStateFlow()
    private var lines: Pair<CaptionTrack, List<CaptionLine>>? = null
    /** The video whose languages could not be read, so [captionNow] does not ask again several times a second. */
    private var noTracksFor: String? = null

    fun setCaptions(key: String?) {
        prefs.edit().putString("track", key).apply()
        _captionKey.value = key
        noTracksFor = null
    }

    /** Asks for the languages once per video: when captions are on, or when the menu opens. */
    suspend fun loadCaptionTracks() {
        val id = router.local.pictureNow()?.videoId ?: return
        if (_captionTracks.value?.first == id) return
        attempt { streams.captionTracks(id) }?.let { _captionTracks.value = id to it }
    }

    /** The words at this moment, or null. Call again and again while the picture shows. */
    suspend fun captionNow(): String? {
        val key = _captionKey.value ?: return null
        val plan = router.local.pictureNow() ?: return null
        if (_captionTracks.value?.first != plan.videoId) {
            if (noTracksFor == plan.videoId) return null
            loadCaptionTracks()
            if (_captionTracks.value?.first != plan.videoId) noTracksFor = plan.videoId
        }
        val track = Captions.pick(_captionTracks.value?.takeIf { it.first == plan.videoId }?.second.orEmpty(), key) ?: return null
        // A failed read counts as empty for this video, or it would be asked again several times a second.
        if (lines?.first != track) lines = track to attempt { streams.captionLines(track) }.orEmpty()
        return Captions.at(lines!!.second, player.currentPosition + plan.offsetMs)
    }

    /** Null when it fails. Leaving the screen half way is no failure. */
    private suspend fun <T> attempt(read: suspend () -> T): T? = try {
        read()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private val phone = router.target.map { it == PlaybackTarget.Phone }.distinctUntilChanged()
    private val mode = router.state.map { it?.videoMode == true }.distinctUntilChanged()
    private val hasVideo = router.state.map { it?.hasVideo == true }.distinctUntilChanged()

    val videoMode: StateFlow<Boolean> = mode.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Phone target only (YTMDesktop shows the video itself). Stays while on Video, so there is a way back. */
    val showSwitch: StateFlow<Boolean> = combine(phone, mode, hasVideo) { p, m, h -> p && (h || m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The picture takes the artwork's place. */
    val showVideo: StateFlow<Boolean> = combine(phone, mode, hasVideo) { p, m, h -> p && m && h }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val fullscreen = MutableStateFlow(false)

    /** The stats overlay, kept while the app runs. */
    val stats = MutableStateFlow(false)

    fun quality(): VideoQuality = router.local.videoQuality()

    fun setQuality(q: VideoQuality) {
        router.local.setVideoQuality(q)
    }

    fun nerdStats(): NerdStats? = if (router.isPhone) router.local.nerdStats() else null

    fun setVideoMode(on: Boolean) {
        if (!router.isPhone) return
        router.local.setVideoMode(on)
        if (!on) fullscreen.value = false
    }

    /** For the picture's size and first frame. Main thread. */
    val player: Player get() = router.local.player

    fun attach(view: View) = router.local.attachVideo(view)

    fun detach(view: View) = router.local.detachVideo(view)
}
