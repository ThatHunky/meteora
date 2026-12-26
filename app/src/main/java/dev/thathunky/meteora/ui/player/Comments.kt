package dev.thathunky.meteora.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.browse.Load
import dev.thathunky.meteora.ui.browse.Loaded
import dev.thathunky.meteora.ui.browse.MessageState
import dev.thathunky.meteora.ui.browse.loading
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.Comment
import dev.thathunky.meteora.ytm.CommentPage
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The comments under one video, for reading. */
@HiltViewModel
class CommentsViewModel @Inject constructor(private val ytm: YtmClient) : ViewModel() {
    /** [none]: the video takes no comments. */
    data class Shown(
        val page: CommentPage = CommentPage(),
        val none: Boolean = false,
        /** By the id of the comment they answer; null while they load. */
        val replies: Map<String, CommentPage?> = emptyMap(),
        val loadingMore: Boolean = false,
        val failedMore: Boolean = false,
    )

    private val _state = MutableStateFlow<Load<Shown>>(Load.Loading)
    val state: StateFlow<Load<Shown>> = _state.asStateFlow()
    private var video: String? = null
    private var job: Job? = null

    fun open(videoId: String, again: Boolean = false) {
        if (video == videoId && !again) return
        video = videoId
        read { ytm.comments(videoId)?.let { Shown(it) } ?: Shown(none = true) }
    }

    fun sort(s: CommentPage.Sort) {
        val before = (_state.value as? Load.Ready)?.value?.page ?: return
        read {
            val fresh = ytm.moreComments(s.token)
            // The answer does not always repeat the count and the orders.
            Shown(fresh.copy(count = fresh.count ?: before.count, sorts = before.sorts.map { it.copy(selected = it.title == s.title) }))
        }
    }

    private fun read(load: suspend () -> Shown) {
        job?.cancel()
        _state.value = Load.Loading
        job = viewModelScope.launch { _state.value = loading { load() } }
    }

    private fun change(f: (Shown) -> Shown) = _state.update { if (it is Load.Ready) Load.Ready(f(it.value)) else it }

    fun more() {
        val now = (_state.value as? Load.Ready)?.value ?: return
        val token = now.page.next ?: return
        if (now.loadingMore) return
        change { it.copy(loadingMore = true, failedMore = false) }
        val asked = job
        viewModelScope.launch {
            val more = loading { ytm.moreComments(token) }
            // Another order or video was chosen meanwhile.
            if (job !== asked) return@launch
            change { s ->
                val fresh = (more as? Load.Ready)?.value
                // The same token again would go round for ever.
                s.copy(loadingMore = false, failedMore = fresh == null, page = if (fresh == null) s.page else s.page + fresh.copy(next = fresh.next.takeIf { it != token }))
            }
        }
    }

    /** Opens a comment's replies, reads more of them, or closes them. */
    fun toggleReplies(c: Comment) {
        val now = (_state.value as? Load.Ready)?.value ?: return
        if (c.id in now.replies) change { it.copy(replies = it.replies - c.id) } else c.replies?.let { loadReplies(c.id, it, null) }
    }

    fun moreReplies(id: String) {
        val had = (_state.value as? Load.Ready)?.value?.replies?.get(id) ?: return
        had.next?.let { loadReplies(id, it, had) }
    }

    private fun loadReplies(id: String, token: String, had: CommentPage?) {
        if (had == null) change { it.copy(replies = it.replies + (id to null)) }
        val asked = job
        viewModelScope.launch {
            val more = loading { ytm.moreComments(token) }
            if (job !== asked) return@launch
            change { s ->
                // Closed while they loaded.
                if (id !in s.replies) return@change s
                val fresh = (more as? Load.Ready)?.value
                if (fresh == null) (if (had == null) s.copy(replies = s.replies - id) else s)
                else s.copy(replies = s.replies + (id to ((had ?: CommentPage()) + fresh.copy(next = fresh.next.takeIf { it != token }))))
            }
        }
    }
}

@Composable
fun CommentsSheet(videoId: String, onDismiss: () -> Unit, vm: CommentsViewModel = hiltViewModel()) {
    LaunchedEffect(videoId) { vm.open(videoId) }
    val state by vm.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box(Modifier.fillMaxSize()) {
            Loaded(state, onRetry = { vm.open(videoId, again = true) }) { s ->
                if (s.none || s.page.comments.isEmpty()) {
                    MessageState(stringResource(R.string.comments_none))
                    return@Loaded
                }
                LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "title") { SectionHeader(s.page.count ?: stringResource(R.string.action_comments)) }
                    if (s.page.sorts.size > 1) item(key = "sorts") {
                        Row(Modifier.padding(horizontal = LocalLook.current.screenPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            s.page.sorts.forEach { o -> MChip(o.title, selected = o.selected, onClick = { if (!o.selected) vm.sort(o) }) }
                        }
                    }
                    s.page.comments.forEach { c ->
                        item(key = c.id, contentType = "comment") {
                            Column {
                                CommentRow(c)
                                if (c.replies != null) MButton(
                                    if (c.id in s.replies) stringResource(R.string.comments_hide_replies) else stringResource(R.string.comments_replies, c.replyCount),
                                    { vm.toggleReplies(c) }, Modifier.padding(start = REPLY_INDENT), kind = ButtonKind.Text,
                                )
                            }
                        }
                        if (c.id !in s.replies) return@forEach
                        val replies = s.replies[c.id]
                        if (replies == null) item(key = "l:${c.id}") { Waiting() }
                        else {
                            items(replies.comments, key = { "r:${it.id}" }, contentType = { "comment" }) { CommentRow(it, reply = true) }
                            if (replies.next != null) item(key = "m:${c.id}") {
                                MButton(stringResource(R.string.comments_more_replies), { vm.moreReplies(c.id) }, Modifier.padding(start = REPLY_INDENT), kind = ButtonKind.Text)
                            }
                        }
                    }
                    if (s.page.next != null) item(key = "end:${s.page.comments.size}") {
                        if (s.failedMore) MButton(stringResource(R.string.action_try_again), vm::more, Modifier.padding(horizontal = LocalLook.current.screenPadding), kind = ButtonKind.Text)
                        else {
                            LaunchedEffect(Unit) { vm.more() }
                            Waiting()
                        }
                    }
                }
            }
        }
    }
}

private val REPLY_INDENT = 56.dp

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { MLoading() }

@Composable
private fun CommentRow(c: Comment, reply: Boolean = false) {
    val side = LocalLook.current.screenPadding
    var whole by rememberSaveable(c.id) { mutableStateOf(false) }
    var cut by rememberSaveable(c.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = if (reply) side + 40.dp else side, end = side, top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtworkFrame(c.photo, ArtKind.Artist, Modifier.size(if (reply) 24.dp else 32.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOf(c.author, c.time).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = if (c.byCreator) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    c.text, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (whole) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!whole) cut = it.hasVisualOverflow },
                )
            }
            if (cut && !whole) MButton(stringResource(R.string.comments_read_more), { whole = true }, kind = ButtonKind.Text)
            if (c.likes.isNotEmpty() && c.likes != "0") Text(stringResource(R.string.comments_likes, c.likes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
