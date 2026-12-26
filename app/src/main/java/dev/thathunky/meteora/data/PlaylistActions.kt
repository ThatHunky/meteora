package dev.thathunky.meteora.data

import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.PlaylistEdit
import dev.thathunky.meteora.ytm.PlaylistOption
import dev.thathunky.meteora.ytm.PlaylistSource
import dev.thathunky.meteora.ytm.Privacy
import dev.thathunky.meteora.ytm.YtmAuthProvider
import dev.thathunky.meteora.ytm.YtmClient
import dev.thathunky.meteora.ytm.isEndless
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The account's own playlists: make, fill, edit, delete. Unlike [LibraryActions] nothing shows
 * before YouTube has taken it. Each change runs in the app's scope, one at a time, so closing the
 * sheet or page that asked for it does not cut it off.
 */
@Singleton
class PlaylistActions @Inject constructor(
    private val ytm: YtmClient,
    private val auth: YtmAuthProvider,
    private val library: LibraryActions,
    @AppScope private val scope: CoroutineScope,
) {
    enum class Outcome {
        Done,

        /** Not added, and asking again with `anyway` may do it: it is probably there already. */
        Duplicate,
        Refused,
        SignedOut,
    }

    /** What open pages have to know. Ids without "VL". */
    sealed interface Event {
        val playlistId: String

        data class Created(override val playlistId: String) : Event

        /** Tracks came in: read it again. */
        data class Added(override val playlistId: String) : Event
        data class Edited(override val playlistId: String, val edits: List<PlaylistEdit>) : Event
        data class Deleted(override val playlistId: String) : Event
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val inOrder = Mutex()

    suspend fun signedIn(): Boolean = auth.headers() != null

    /** Where [source] can be saved. Throws when neither way of asking gets an answer. */
    suspend fun options(source: PlaylistSource): List<PlaylistOption> {
        val asked = try {
            ytm.playlistOptions(source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        // YouTube offers Liked Music here too; Like is what that is for.
        if (asked.isNotEmpty()) return asked.filter { it.playlistId !in AUTOMATIC }
        // Your own playlists are the ones YouTube offers no Save for.
        return ytm.libraryPlaylists().filterIsInstance<MusicItem.Playlist>()
            .filter { it.saved == null && it.playlistId !in AUTOMATIC && !isEndless(it.playlistId) }
            .distinctBy { it.playlistId }
            .map { PlaylistOption(it.playlistId, it.title, it.subtitle) }
    }

    /** [anyway]: also when it is there already. */
    suspend fun add(playlistId: String, source: PlaylistSource, anyway: Boolean = false): Outcome =
        change(refused = if (anyway) Outcome.Refused else Outcome.Duplicate) {
            if (ytm.addToPlaylist(playlistId, source, anyway)) Event.Added(playlistId.plain()) else null
        }

    suspend fun create(title: String, privacy: Privacy, source: PlaylistSource): Outcome = change {
        ytm.createPlaylist(title, privacy, source)?.let { Event.Created(it) }
    }

    suspend fun edit(playlistId: String, edits: List<PlaylistEdit>): Outcome {
        if (edits.isEmpty()) return Outcome.Done
        return change { if (ytm.editPlaylist(playlistId, edits)) Event.Edited(playlistId.plain(), edits) else null }
    }

    suspend fun delete(playlistId: String): Outcome = change {
        ytm.deletePlaylist(playlistId)
        Event.Deleted(playlistId.plain())
    }

    /** [call]: null when YouTube answered but did not do it, which is [refused]. */
    private suspend fun change(refused: Outcome = Outcome.Refused, call: suspend () -> Event?): Outcome = scope.async {
        inOrder.withLock {
            if (!signedIn()) return@withLock Outcome.SignedOut
            try {
                val event = call() ?: return@withLock refused
                library.touched()
                _events.emit(event)
                Outcome.Done
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Outcome.Refused
            }
        }
    }.await()

    private fun String.plain() = removePrefix("VL")

    private companion object {
        /** Liked songs and saved episodes: lists YouTube keeps itself. */
        val AUTOMATIC = setOf("LM", "SE")
    }
}
