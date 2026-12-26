package dev.thathunky.meteora.ui.playlist

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.PlaylistActions
import dev.thathunky.meteora.data.PlaylistActions.Outcome
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.PlaylistEdit
import dev.thathunky.meteora.ytm.PlaylistOption
import dev.thathunky.meteora.ytm.PlaylistSource
import dev.thathunky.meteora.ytm.Privacy
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** What is open over the pages: at most one of these at a time. */
sealed interface PlaylistPrompt {
    /** Which playlist? */
    data class Choose(val source: PlaylistSource) : PlaylistPrompt

    /** A name for the new playlist that [source] goes into. */
    data class Create(val source: PlaylistSource) : PlaylistPrompt

    /** It may be in [into] already. */
    data class Again(val source: PlaylistSource, val into: PlaylistOption) : PlaylistPrompt
    data class Delete(val playlistId: String, val title: String) : PlaylistPrompt
}

data class PlaylistMessage(@StringRes val text: Int, val about: String? = null)

/** Save to playlist, New playlist, Remove from playlist and Delete, wherever they are asked for. */
@HiltViewModel
class PlaylistsViewModel @Inject constructor(private val playlists: PlaylistActions, private val ytm: YtmClient) : ViewModel() {
    val events get() = playlists.events

    private val _prompt = MutableStateFlow<PlaylistPrompt?>(null)
    val prompt: StateFlow<PlaylistPrompt?> = _prompt.asStateFlow()
    private val _options = MutableStateFlow<Load<List<PlaylistOption>>>(Load.Loading)
    val options: StateFlow<Load<List<PlaylistOption>>> = _options.asStateFlow()
    private val _messages = Channel<PlaylistMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()
    private var optionsJob: Job? = null

    fun save(item: MusicItem) = signedIn {
        when (item) {
            is MusicItem.Song -> choose(PlaylistSource.Songs(listOf(item.videoId), item.title))
            is MusicItem.Playlist -> choose(PlaylistSource.Collection(item.playlistId, item.title))
            is MusicItem.Album -> {
                // A card may leave the album's list id out; its page has it.
                val id = item.playlistId ?: (loading { ytm.album(item.browseId).playlistId } as? Load.Ready)?.value
                if (id == null) tell(R.string.load_failed) else choose(PlaylistSource.Collection(id, item.title))
            }
            is MusicItem.Artist -> Unit
        }
    }

    fun save(source: PlaylistSource) = signedIn { choose(source) }

    /** New playlist: empty, or with [source] in it. */
    fun create(source: PlaylistSource = PlaylistSource.None) = signedIn { _prompt.value = PlaylistPrompt.Create(source) }

    fun askDelete(playlistId: String, title: String) = signedIn { _prompt.value = PlaylistPrompt.Delete(playlistId, title) }

    fun dismiss() {
        _prompt.value = null
    }

    fun retry() {
        (_prompt.value as? PlaylistPrompt.Choose)?.let { choose(it.source) }
    }

    private fun choose(source: PlaylistSource) {
        _prompt.value = PlaylistPrompt.Choose(source)
        optionsJob?.cancel()
        optionsJob = viewModelScope.launch {
            _options.value = Load.Loading
            _options.value = loading { playlists.options(source) }
        }
    }

    fun picked(source: PlaylistSource, into: PlaylistOption) {
        if (into.hasIt == true) _prompt.value = PlaylistPrompt.Again(source, into) else add(source, into, anyway = false)
    }

    fun addAnyway(p: PlaylistPrompt.Again) = add(p.source, p.into, anyway = true)

    private fun add(source: PlaylistSource, into: PlaylistOption, anyway: Boolean) {
        dismiss()
        viewModelScope.launch {
            when (playlists.add(into.playlistId, source, anyway)) {
                Outcome.Done -> tell(R.string.playlist_added, into.title)
                Outcome.Duplicate -> {
                    // Something else may have been opened meanwhile: that is not covered with a question.
                    if (_prompt.value == null) _prompt.value = PlaylistPrompt.Again(source, into) else tell(R.string.library_change_failed)
                }
                Outcome.Refused -> tell(R.string.library_change_failed)
                Outcome.SignedOut -> tell(R.string.library_change_signed_out)
            }
        }
    }

    fun make(title: String, privacy: Privacy, source: PlaylistSource) {
        dismiss()
        viewModelScope.launch { report(playlists.create(title.trim(), privacy, source), R.string.playlist_created, title.trim()) }
    }

    fun remove(song: MusicItem.Song) {
        val from = song.ownPlaylistId ?: return
        val row = song.setVideoId ?: return
        viewModelScope.launch { report(playlists.edit(from, listOf(PlaylistEdit.Remove(row, song.videoId))), R.string.playlist_removed, song.title) }
    }

    fun delete(p: PlaylistPrompt.Delete) {
        dismiss()
        viewModelScope.launch { report(playlists.delete(p.playlistId), R.string.playlist_deleted, p.title) }
    }

    private fun report(outcome: Outcome, @StringRes done: Int, about: String) = when (outcome) {
        Outcome.Done -> tell(done, about)
        Outcome.SignedOut -> tell(R.string.library_change_signed_out)
        Outcome.Refused, Outcome.Duplicate -> tell(R.string.library_change_failed)
    }

    private fun signedIn(then: suspend () -> Unit) {
        viewModelScope.launch { if (playlists.signedIn()) then() else tell(R.string.library_change_signed_out) }
    }

    private fun tell(@StringRes text: Int, about: String? = null) {
        _messages.trySend(PlaylistMessage(text, about))
    }
}
