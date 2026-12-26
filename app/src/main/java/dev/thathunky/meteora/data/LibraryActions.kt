package dev.thathunky.meteora.data

import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.ytm.LibraryToggle
import dev.thathunky.meteora.ytm.YtmAuthProvider
import dev.thathunky.meteora.ytm.YtmClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Save, subscribe and like on the signed-in account. Pages and rows say what was true when they
 * loaded; [changed] holds what was changed here since, so every button and menu for the same thing
 * agrees. A change shows at once and goes back if YouTube refuses it.
 */
@Singleton
class LibraryActions @Inject constructor(
    private val ytm: YtmClient,
    private val auth: YtmAuthProvider,
    @AppScope private val scope: CoroutineScope,
) {
    /** [Unread]: a page that was needed first could not be read, so nothing was asked of YouTube. */
    enum class Failure { SignedOut, Refused, Unread }

    private val _changed = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val changed: StateFlow<Map<String, Boolean>> = _changed.asStateFlow()

    private val _failed = MutableSharedFlow<Failure>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val failed: SharedFlow<Failure> = _failed.asSharedFlow()

    /** Goes up with every change YouTube took: a library list read before it is out of date. */
    @Volatile var version = 0
        private set

    /** A change made elsewhere ([PlaylistActions]) that library lists have to be read again for. */
    fun touched() {
        version++
    }

    /** Another change of the account that YouTube refused: the same message. */
    fun fail() {
        _failed.tryEmit(Failure.Refused)
    }

    /** Nothing was done: what had to be read first did not come. */
    fun unread() {
        _failed.tryEmit(Failure.Unread)
    }

    /** Another account or channel is acted as: what was changed for the last one says nothing about it. */
    fun switched() {
        _changed.value = emptyMap()
        version++
    }

    // One at a time, so on and off reach YouTube in the order they were tapped.
    private val inOrder = Mutex()

    fun setSaved(playlistId: String, on: Boolean) = change(savedKey(playlistId), on) { ytm.savePlaylist(playlistId, on) }

    fun setSubscribed(channelId: String, on: Boolean) = change(channelKey(channelId), on) { ytm.subscribe(channelId, on) }

    /** [onTaken]: once YouTube has it. */
    fun setLiked(videoId: String, on: Boolean, onTaken: () -> Unit = {}) = change(likeKey(videoId), on) {
        ytm.rate(videoId, if (on) LikeStatus.Like else LikeStatus.Indifferent)
        onTaken()
    }

    fun setInLibrary(videoId: String, toggle: LibraryToggle, on: Boolean) = change(songKey(videoId), on) {
        check(ytm.feedback(if (on) toggle.addToken else toggle.removeToken)) { "not processed" }
    }

    /** Changed some other way (the PC liked its own track): shown everywhere, nothing sent. */
    fun note(key: String, on: Boolean) = _changed.update { it + (key to on) }

    /** A page was read again: what it says now counts, not what was changed here before. */
    fun forget(vararg keys: String?) {
        if (!inOrder.isLocked) _changed.update { it - keys.filterNotNull().toSet() }
    }

    private fun change(key: String, on: Boolean, call: suspend () -> Unit) {
        _changed.update { it + (key to on) }
        scope.launch {
            inOrder.withLock {
                // Tapped again meanwhile: only the last tap matters.
                if (_changed.value[key] != on) return@withLock
                val failure = try {
                    if (auth.headers() == null) {
                        Failure.SignedOut
                    } else {
                        call()
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Failure.Refused
                }
                if (failure == null) {
                    version++
                } else {
                    _changed.update { if (it[key] == on) it + (key to !on) else it }
                    _failed.tryEmit(failure)
                }
            }
        }
    }

    companion object {
        fun savedKey(playlistId: String) = "p:" + playlistId.removePrefix("VL")
        fun channelKey(channelId: String) = "c:$channelId"
        fun likeKey(videoId: String) = "l:$videoId"
        fun songKey(videoId: String) = "s:$videoId"
    }
}
