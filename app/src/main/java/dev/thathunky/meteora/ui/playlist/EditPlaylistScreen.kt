package dev.thathunky.meteora.ui.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.PlaylistActions
import dev.thathunky.meteora.data.PlaylistActions.Outcome
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.Loaded
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ui.browse.subtitleText
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MIconButton
import dev.thathunky.meteora.ui.components.MRow
import dev.thathunky.meteora.ui.components.screenTitleStyle
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.CollectionPage
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.PlaylistEdit
import dev.thathunky.meteora.ytm.Privacy
import dev.thathunky.meteora.ytm.YtmClient
import dev.thathunky.meteora.ytm.trackEdits
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** A playlist as it is being changed. [was]: as YouTube has it. */
data class PlaylistDraft(
    val was: CollectionPage,
    val name: String = was.title,
    val description: String = was.description.orEmpty(),
    val privacy: Privacy? = was.own?.privacy,
    val tracks: List<MusicItem.Song> = was.tracks.filter { it.setVideoId != null },
) {
    /** What Save sends; empty when nothing changed. */
    fun edits(): List<PlaylistEdit> = buildList {
        if (name.isNotBlank() && name.trim() != was.title) add(PlaylistEdit.Name(name.trim()))
        if (description.trim() != was.description.orEmpty().trim()) add(PlaylistEdit.Description(description.trim()))
        if (privacy != null && privacy != was.own?.privacy) add(PlaylistEdit.SetPrivacy(privacy))
        addAll(trackEdits(was.tracks, tracks))
    }

    val changed: Boolean
        get() = name.trim() != was.title || description.trim() != was.description.orEmpty().trim() || privacy != was.own?.privacy ||
            tracks.map { it.setVideoId } != was.tracks.mapNotNull { it.setVideoId }
}

@HiltViewModel
class EditPlaylistViewModel @Inject constructor(private val ytm: YtmClient, private val playlists: PlaylistActions) : ViewModel() {
    enum class Step { Editing, Saving, Refused, SignedOut, Saved }

    private val _draft = MutableStateFlow<Load<PlaylistDraft>>(Load.Loading)
    val draft: StateFlow<Load<PlaylistDraft>> = _draft.asStateFlow()
    private val _step = MutableStateFlow(Step.Editing)
    val step: StateFlow<Step> = _step.asStateFlow()
    private var id: String? = null

    /** All of it before anything can be moved: a row's place is counted in the whole list. */
    fun load(playlistId: String, force: Boolean = false) {
        if (id == playlistId && !force) return
        id = playlistId
        viewModelScope.launch {
            _draft.value = Load.Loading
            _draft.value = loading {
                val page = ytm.whole(ytm.playlist(playlistId))
                check(page.own != null) { "not an own playlist" }
                PlaylistDraft(page)
            }
        }
    }

    fun change(f: (PlaylistDraft) -> PlaylistDraft) {
        if (_step.value == Step.Saving) return
        _step.value = Step.Editing
        _draft.update { if (it is Load.Ready) Load.Ready(f(it.value)) else it }
    }

    fun save() {
        val d = (_draft.value as? Load.Ready)?.value ?: return
        val playlistId = id ?: return
        if (_step.value == Step.Saving || d.name.isBlank()) return
        _step.value = Step.Saving
        viewModelScope.launch {
            _step.value = when (playlists.edit(playlistId, d.edits())) {
                Outcome.Done -> Step.Saved
                Outcome.SignedOut -> Step.SignedOut
                Outcome.Refused, Outcome.Duplicate -> Step.Refused
            }
        }
    }
}

/** Your own playlist: name, description, privacy, order and what is in it. Nothing is sent before Save. */
@Composable
fun EditPlaylistScreen(playlistId: String, onDone: () -> Unit, bottomPadding: Dp, vm: EditPlaylistViewModel = hiltViewModel()) {
    LaunchedEffect(playlistId, vm) { vm.load(playlistId) }
    val state by vm.draft.collectAsStateWithLifecycle()
    val step by vm.step.collectAsStateWithLifecycle()
    val saving = step == EditPlaylistViewModel.Step.Saving
    LaunchedEffect(step) { if (step == EditPlaylistViewModel.Step.Saved) onDone() }
    val draft = (state as? Load.Ready)?.value
    val dirty = draft?.changed == true && step != EditPlaylistViewModel.Step.Saved
    var asking by rememberSaveable { mutableStateOf(false) }
    val leave = { if (saving) Unit else if (dirty) asking = true else onDone() }
    BackHandler(enabled = saving || dirty) { leave() }
    if (asking) {
        Question(
            title = stringResource(R.string.playlist_discard_title),
            text = null,
            confirm = stringResource(R.string.playlist_discard),
            onConfirm = { asking = false; onDone() },
            onDismiss = { asking = false },
        )
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = LocalLook.current.screenPadding, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), leave, text = stringResource(R.string.action_back))
            Text(
                stringResource(R.string.playlist_edit),
                style = screenTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp).weight(1f),
            )
            MButton(stringResource(if (saving) R.string.playlist_saving else R.string.playlist_save), vm::save, enabled = dirty && !saving && draft.name.isNotBlank())
        }
        val problem = when (step) {
            EditPlaylistViewModel.Step.Refused -> R.string.library_change_failed
            EditPlaylistViewModel.Step.SignedOut -> R.string.library_change_signed_out
            else -> null
        }
        if (problem != null) {
            Text(
                stringResource(problem),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = LocalLook.current.screenPadding, vertical = 4.dp),
            )
        }
        Loaded(state, onRetry = { vm.load(playlistId, force = true) }, bottomPadding = bottomPadding) { d -> DraftList(d, !saving, vm::change, bottomPadding) }
    }
}

@Composable
private fun DraftList(d: PlaylistDraft, enabled: Boolean, change: ((PlaylistDraft) -> PlaylistDraft) -> Unit, bottomPadding: Dp) {
    val look = LocalLook.current
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    // By key: the details above the tracks are list items too, so positions are off by them.
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        change { it.moved(from.key as? String, to.key as? String) }
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = bottomPadding), modifier = Modifier.fillMaxSize()) {
        // Not a String, so it can never be a row's key.
        item(key = 0) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = look.screenPadding, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    d.name,
                    { v -> change { it.copy(name = v.take(MAX_NAME)) } },
                    enabled = enabled,
                    isError = d.name.isBlank(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.playlist_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    d.description,
                    { v -> change { it.copy(description = v) } },
                    enabled = enabled,
                    maxLines = 5,
                    label = { Text(stringResource(R.string.playlist_description)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                PrivacyChoice(d.privacy, enabled) { p -> change { it.copy(privacy = p) } }
            }
        }
        itemsIndexed(d.tracks, key = { _, t -> t.setVideoId!! }) { i, t ->
            ReorderableItem(reorder, key = t.setVideoId!!) { dragging ->
                MRow(
                    headline = t.title,
                    supporting = t.subtitleText(),
                    leading = { ArtworkFrame(t.thumbnail, ArtKind.Small, Modifier.size(look.rowArt)) },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MIconButton(
                                Icons.Outlined.Close,
                                stringResource(R.string.playlist_remove_track, t.title),
                                onClick = { change { it.copy(tracks = it.tracks.filterNot { x -> x.setVideoId == t.setVideoId }) } },
                                text = "×",
                                enabled = enabled,
                            )
                            MIconButton(
                                Icons.Outlined.DragHandle,
                                stringResource(R.string.reorder),
                                onClick = {},
                                enabled = enabled,
                                // TalkBack moves rows with the row's own actions instead.
                                modifier = Modifier
                                    .draggableHandle(enabled = enabled, onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) })
                                    .clearAndSetSemantics { },
                            )
                        }
                    },
                    highlight = if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else null,
                    modifier = Modifier.semantics {
                        customActions = buildList {
                            if (i > 0) add(CustomAccessibilityAction(moveUp) { change { it.moved(t.setVideoId, d.tracks[i - 1].setVideoId) }; true })
                            if (i < d.tracks.lastIndex) add(CustomAccessibilityAction(moveDown) { change { it.moved(t.setVideoId, d.tracks[i + 1].setVideoId) }; true })
                        }
                    },
                )
            }
        }
    }
}

/** The row [from] takes the place of the row [to]. */
internal fun PlaylistDraft.moved(from: String?, to: String?): PlaylistDraft {
    val a = tracks.indexOfFirst { it.setVideoId == from }
    val b = tracks.indexOfFirst { it.setVideoId == to }
    if (from == null || to == null || a < 0 || b < 0) return this
    return copy(tracks = tracks.toMutableList().apply { add(b, removeAt(a)) })
}
