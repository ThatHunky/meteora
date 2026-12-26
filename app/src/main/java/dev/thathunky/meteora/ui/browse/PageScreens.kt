package dev.thathunky.meteora.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.library.LibraryChoices
import dev.thathunky.meteora.library.LibraryCollation
import dev.thathunky.meteora.library.LibraryScreen
import dev.thathunky.meteora.library.LibrarySort
import dev.thathunky.meteora.library.SectionedList
import dev.thathunky.meteora.domain.withArtSize
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.components.MenuChoice
import dev.thathunky.meteora.ui.components.SortGroupBar
import dev.thathunky.meteora.ui.library.sortChoice
import dev.thathunky.meteora.ytm.Shelf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thathunky.meteora.ui.components.ActionRow
import dev.thathunky.meteora.ui.components.ArtKind
import dev.thathunky.meteora.ui.components.ArtworkFrame
import dev.thathunky.meteora.ui.components.RowAction
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.IconKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MIconButton
import dev.thathunky.meteora.ui.components.MLoading
import dev.thathunky.meteora.ui.components.MRow
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ui.theme.LookId
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import dev.thathunky.meteora.R
import dev.thathunky.meteora.share.share
import dev.thathunky.meteora.ytm.MusicItem

/**
 * Loading, failed (with Try again) or the content. The loading and failed states are centred in
 * the space above the dock, [bottomPadding], so they are not hidden under the mini player.
 */
@Composable
fun <T> Loaded(state: Load<T>, onRetry: (() -> Unit)? = null, bottomPadding: Dp = 0.dp, content: @Composable (T) -> Unit) {
    when (state) {
        Load.Loading -> Box(Modifier.fillMaxSize().padding(bottom = bottomPadding), contentAlignment = Alignment.Center) { MLoading() }
        // Without Try again a failed page stays failed until the app restarts.
        is Load.Failed -> MessageState(
            stringResource(R.string.load_failed),
            error = true,
            action = onRetry?.let { stringResource(R.string.action_try_again) to it },
            bottomPadding = bottomPadding,
        )
        is Load.Ready -> content(state.value)
    }
}

/** A centred line of text, and a button under it if there is something to do: empty and failed states. */
@Composable
fun MessageState(
    text: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
    bottomPadding: Dp = 0.dp,
) {
    Column(
        modifier.fillMaxSize().padding(bottom = bottomPadding).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) MButton(action.first, action.second, kind = ButtonKind.Tonal)
    }
}

/** Album (browseId MPREb_…) or playlist (playlistId) page. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollectionScreen(
    id: String,
    isAlbum: Boolean,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    bottomPadding: Dp,
    params: String? = null,
    titleIfNone: String? = null,
    onEdit: (playlistId: String) -> Unit = {},
    vm: CollectionViewModel = hiltViewModel(),
    actionsVm: ActionsViewModel = hiltViewModel(),
) {
    LaunchedEffect(id, params, vm) { vm.load(id, isAlbum, params = params) }
    val page by vm.page.collectAsStateWithLifecycle()
    val more by vm.more.collectAsStateWithLifecycle()
    val actions = actionsVm.actions
    val haptics = LocalHapticFeedback.current
    val changed by actions.library.changed.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val collation = remember(locale) { LibraryCollation(locale) }
    var find by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.Default) }
    Loaded(page, onRetry = { vm.load(id, isAlbum, force = true, params = params) }, bottomPadding = bottomPadding) { p ->
        val pid = p.playlistId ?: if (!isAlbum) id.removePrefix("VL") else null
        val title = p.title.ifBlank { titleIfNone.orEmpty() }
        val art = p.thumbnail ?: p.tracks.firstOrNull()?.thumbnail
        val self = if (isAlbum) MusicItem.Album(id, title, p.subtitle, art, p.playlistId, p.artists, saved = p.saved)
        else MusicItem.Playlist("VL${id.removePrefix("VL")}", title, p.subtitle, art, id.removePrefix("VL"), saved = p.saved, own = p.own != null)
        val artistPage = p.artists.firstOrNull { it.browseId != null }
        val tracks = remember(p.tracks, sort, find, collation) { arranged(p.tracks, sort, find, collation) }
        LazyColumn(contentPadding = PaddingValues(bottom = bottomPadding)) {
            // While finding, the field and the matches have the screen: under the cover and the
            // buttons the keyboard hid both.
            if (find == null) item(key = "hero") {
                Hero(
                    art, title, p.subtitle, p.secondSubtitle, round = false,
                    onSubtitle = artistPage?.let { a -> { opener.open(MusicItem.Artist(a.browseId!!, a.name, "", null)) } },
                )
                // Laid out by measured width: four text buttons do not fit one line in Terminal or
                // in Ukrainian, and Row's weights cut Shuffle even when the four did fit.
                ActionRow(
                    listOfNotNull(
                        RowAction(priority = 0, weight = 1.4f) {
                            MButton(
                                stringResource(R.string.action_play),
                                onClick = { pid?.let { actions.playCollectionTrack(it, p.tracks.firstOrNull()?.videoId ?: return@let) } },
                                enabled = pid != null && p.tracks.isNotEmpty(),
                                icon = Icons.Filled.PlayArrow,
                                modifier = Modifier.height(56.dp),
                            )
                        },
                        RowAction(priority = 1, weight = 1f) {
                            MButton(
                                stringResource(R.string.shuffle),
                                onClick = { pid?.let { actions.shuffleCollection(it, p.tracks.map { t -> t.videoId }) } },
                                enabled = pid != null && p.tracks.isNotEmpty(),
                                kind = ButtonKind.Tonal,
                                icon = Icons.Outlined.Shuffle,
                                modifier = Modifier.height(56.dp),
                            )
                        },
                        marksOf(self, changed).saved?.let { saved ->
                            RowAction(priority = 2) {
                                val label = stringResource(if (saved) R.string.action_unsave_library else R.string.action_save_library)
                                MIconButton(
                                    if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                    label,
                                    onClick = { actions.setSaved(self, !saved) },
                                    kind = IconKind.Tonal,
                                    text = stringResource(if (saved) R.string.saved_short else R.string.save_short),
                                    modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp),
                                )
                            }
                        },
                        if (p.own == null) null else RowAction(priority = 2) {
                            MIconButton(
                                Icons.Outlined.Edit,
                                stringResource(R.string.playlist_edit),
                                onClick = { onEdit(id.removePrefix("VL")) },
                                kind = IconKind.Tonal,
                                text = stringResource(R.string.edit_short),
                                modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp),
                            )
                        },
                        RowAction(priority = 3) {
                            dev.thathunky.meteora.ui.downloads.CollectionDownloadButton(
                                p.copy(title = title, thumbnail = art), pid ?: id, if (isAlbum) id else "VL${id.removePrefix("VL")}", isAlbum,
                            )
                        },
                        RowAction(priority = 4) { PageMenuButton { onLongPress(self) } },
                    ),
                    Modifier.fillMaxWidth().padding(horizontal = LocalLook.current.screenPadding, vertical = 12.dp),
                )
                p.description?.let { Description(it) }
            }
            if (!isAlbum && p.tracks.size > 1) {
                item(key = "bar", contentType = "bar") {
                    TrackListBar(find, { find = it }, sort, { sort = it })
                }
            }
            if (tracks.isEmpty() && p.tracks.isNotEmpty()) {
                item(key = "notfound") {
                    Text(
                        stringResource(if (more == More.Loading) R.string.find_not_yet else R.string.find_none),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    )
                }
            }
            if (p.tracks.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.empty_collection),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    )
                }
            }
            itemsIndexed(tracks, key = { i, t -> "$i:${t.videoId}" }) { i, t ->
                val menu = { onLongPress(if (p.own != null) t.copy(ownPlaylistId = id.removePrefix("VL")) else t) }
                MRow(
                    headline = t.title,
                    supporting = t.subtitleText(),
                    leading = {
                        if (isAlbum) {
                            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                                Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            ArtworkFrame(t.thumbnail, ArtKind.Small, Modifier.size(if (LocalLook.current.id == LookId.Expressive) 48.dp else LocalLook.current.rowArt))
                        }
                    },
                    trailing = { RowMenuButton(menu) },
                    modifier = Modifier.combinedClickable(
                        onClick = { if (pid != null) actions.playCollectionTrack(pid, t.videoId) else opener.open(t) },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            menu()
                        },
                    ),
                )
            }
            moreRow(more, vm::retryMore)
            if (find == null) p.shelves.forEachIndexed { i, shelf ->
                item(key = "sh$i") { SectionHeader(shelf.title) }
                item(key = "sc$i") { ShelfRow(shelf.items, opener, onLongPress) }
            }
        }
    }
}

/** A playlist's tracks as the page shows them: only those that match [find], by [sort]. */
internal fun arranged(tracks: List<MusicItem.Song>, sort: LibrarySort, find: String?, collation: LibraryCollation): List<MusicItem.Song> {
    val q = find?.trim().orEmpty()
    val found = if (q.isEmpty()) tracks else tracks.filter { t ->
        t.title.contains(q, ignoreCase = true) || t.artists.any { it.name.contains(q, ignoreCase = true) } || t.album?.name?.contains(q, ignoreCase = true) == true
    }
    if (sort == LibrarySort.Default) return found
    return SectionedList.build(found, sort, collation, id = { it.videoId }, title = { it.title }, artist = { it.artists.firstOrNull()?.name }, album = { it.album?.name }).items
}

/** Sort, and find in playlist. [find] is null while the field is closed. */
@Composable
private fun TrackListBar(find: String?, onFind: (String?) -> Unit, sort: LibrarySort, onSort: (LibrarySort) -> Unit) {
    Column {
        SortGroupBar {
            MenuChoice(stringResource(R.string.lib_sort), LibraryChoices.sortsFor(LibraryScreen.Liked).map { sortChoice(it) }, sort, onSort)
            MChip(stringResource(R.string.find_in_playlist), selected = find != null, onClick = { onFind(if (find == null) "" else null) })
        }
        if (find != null) {
            // Opened to type in: the cursor and the keyboard come with it, but not again on a rotation.
            val focus = remember { FocusRequester() }
            var focused by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!focused) focus.requestFocus()
                focused = true
            }
            OutlinedTextField(
                value = find,
                onValueChange = onFind,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.find_in_playlist)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLook.current.screenPadding, vertical = 4.dp).focusRequester(focus),
            )
        }
    }
}

/** Three lines, all of it on a tap. */
@Composable
private fun Description(text: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (open) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = LocalLook.current.screenPadding, vertical = 8.dp),
    )
}

/** The ⋮ at the end of a page's button row: the page's own menu, Share included. */
@Composable
private fun PageMenuButton(onClick: () -> Unit) {
    MIconButton(
        Icons.Outlined.MoreVert,
        stringResource(R.string.action_more),
        onClick,
        kind = IconKind.Tonal,
        text = "⋮",
        modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp),
    )
}

/** The end of a list whose later pages are still coming, or stopped coming. Nothing once it is whole. */
fun LazyListScope.moreRow(more: More, onRetry: () -> Unit) {
    if (more == More.None) return
    item(key = "more", contentType = "more") {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (more == More.Loading) {
                MLoading()
            } else {
                Text(
                    stringResource(R.string.load_more_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                MButton(stringResource(R.string.action_try_again), onRetry, kind = ButtonKind.Tonal)
            }
        }
    }
}

@Composable
fun ArtistScreen(
    browseId: String,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    onMore: (Shelf) -> Unit,
    bottomPadding: Dp,
    vm: ArtistViewModel = hiltViewModel(),
    actionsVm: ActionsViewModel = hiltViewModel(),
) {
    LaunchedEffect(browseId, vm) { vm.load(browseId) }
    val page by vm.page.collectAsStateWithLifecycle()
    val changed by actionsVm.actions.library.changed.collectAsStateWithLifecycle()
    Loaded(page, onRetry = { vm.load(browseId, force = true) }, bottomPadding = bottomPadding) { p ->
        @Suppress("NAME_SHADOWING") val p = dev.thathunky.meteora.ui.filter.rememberFilteredArtistPage(p)
        LazyColumn(contentPadding = PaddingValues(bottom = bottomPadding)) {
            item {
                Hero(p.thumbnail, p.name, p.audience, null, round = true)
                // "[ увімкнути радіо ]" alone is about 160 dp in Terminal: measured, not weighted.
                ActionRow(
                    listOfNotNull(
                        p.shufflePlaylistId?.let { pid ->
                            RowAction(priority = 0, weight = 1.2f) {
                                MButton(
                                    stringResource(R.string.shuffle),
                                    onClick = { actionsVm.actions.play(MusicItem.Playlist("VL$pid", p.name, "", null, pid)) },
                                    icon = Icons.Outlined.Shuffle,
                                    modifier = Modifier.height(56.dp),
                                )
                            }
                        },
                        p.radioPlaylistId?.let { pid ->
                            RowAction(priority = 1, weight = 1f) {
                                MButton(
                                    stringResource(R.string.action_radio),
                                    onClick = { actionsVm.actions.play(MusicItem.Playlist("VL$pid", p.name, "", null, pid)) },
                                    kind = ButtonKind.Tonal,
                                    icon = Icons.Outlined.Radio,
                                    modifier = Modifier.height(56.dp),
                                )
                            }
                        },
                        // The songs shelf's "More" is a playlist of all of them.
                        p.shelves.firstOrNull { s -> s.more?.playlistId != null && s.items.all { it is MusicItem.Song && !it.isVideo } }?.more?.playlistId?.let { pid ->
                            RowAction(priority = 3) {
                                MButton(
                                    stringResource(R.string.action_play_all),
                                    onClick = { actionsVm.actions.play(MusicItem.Playlist("VL$pid", p.name, "", null, pid)) },
                                    kind = ButtonKind.Tonal,
                                    icon = Icons.Filled.PlayArrow,
                                    modifier = Modifier.height(56.dp),
                                )
                            }
                        },
                        RowAction(priority = 4) { PageMenuButton { onLongPress(MusicItem.Artist(browseId, p.name, "", p.thumbnail)) } },
                        // Last and stretched: it does not fit beside the others, so it gets a line to itself.
                        p.subscription?.let { s ->
                            RowAction(priority = 2, weight = 1f) {
                                val on = changed[LibraryActions.channelKey(s.channelId)] ?: s.subscribed
                                val label = stringResource(if (on) R.string.action_subscribed else R.string.action_subscribe)
                                MButton(
                                    listOfNotNull(label, s.countNow(on)).joinToString(" · "),
                                    onClick = { actionsVm.actions.library.setSubscribed(s.channelId, !on) },
                                    kind = if (on) ButtonKind.Tonal else ButtonKind.Outlined,
                                    modifier = Modifier.height(56.dp),
                                )
                            }
                        },
                    ),
                    Modifier.fillMaxWidth().padding(horizontal = LocalLook.current.screenPadding, vertical = 12.dp),
                )
                p.description?.let { Description(it) }
            }
            p.shelves.forEachIndexed { si, shelf ->
                item(key = "h$si") {
                    // The header has more room above its text than below, so centred the button sat higher.
                    Row(verticalAlignment = Alignment.Bottom) {
                        SectionHeader(shelf.title, Modifier.weight(1f))
                        if (shelf.more != null) MButton(stringResource(R.string.action_more), { onMore(shelf) }, kind = ButtonKind.Text)
                    }
                }
                if (shelf.items.all { it is MusicItem.Song }) {
                    // distinctBy as in every other list: a repeated song would reuse a lazy key and crash.
                    items(shelf.items.distinctBy { it.key() }.take(5), key = { "s$si:${it.key()}" }) { item ->
                        MusicRow(item, onClick = { opener.open(item) }, onLongClick = { onLongPress(item) })
                    }
                } else {
                    item(key = "c$si") { ShelfRow(shelf.items, opener, onLongPress) }
                }
            }
        }
    }
}

@Composable
fun ShelfRow(items: List<MusicItem>, opener: Opener, onLongPress: (MusicItem) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = LocalLook.current.screenPadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items.distinctBy { it.key() }, key = { it.key() }) { item ->
            MusicCard(item, onClick = { opener.open(item) }, onLongClick = { onLongPress(item) })
        }
    }
}

@Composable
private fun Hero(thumbnail: String?, title: String, subtitle: String?, second: String?, round: Boolean, onSubtitle: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val look = LocalLook.current
    Box(
        Modifier.fillMaxWidth()
            // Flat, Terminal and Retro draw no gradient; Soft draws it at half strength.
            .then(
                if (look.gradients > 0f) Modifier.background(Brush.verticalGradient(listOf(scheme.primaryContainer.copy(alpha = look.gradients), Color.Transparent)))
                else Modifier,
            ),
        contentAlignment = Alignment.BottomStart,
    ) {
        Column(Modifier.fillMaxWidth().padding(look.screenPadding), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(32.dp))
            // A page with no cover of its own shows its first track's, and that is a 60 or 120 px list picture.
            ArtworkFrame(thumbnail?.withArtSize(1080), if (round) ArtKind.Artist else ArtKind.Hero, Modifier.fillMaxWidth(0.72f).aspectRatio(1f))
            Spacer(Modifier.height(20.dp))
            Text(title, style = MaterialTheme.typography.headlineMediumEmphasized, textAlign = TextAlign.Center)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (onSubtitle != null) scheme.primary else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = if (onSubtitle != null) Modifier.clickable(onClick = onSubtitle).padding(vertical = 4.dp) else Modifier,
                )
            }
            second?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}
