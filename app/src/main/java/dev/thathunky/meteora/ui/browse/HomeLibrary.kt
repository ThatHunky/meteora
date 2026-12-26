package dev.thathunky.meteora.ui.browse

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MIconButton
import dev.thathunky.meteora.ui.components.PageTitle
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.components.rowSlotHeight
import dev.thathunky.meteora.ui.components.Choice
import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.data.PlaylistActions
import dev.thathunky.meteora.ytm.PlaylistEdit
import kotlinx.coroutines.delay
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.CollectionPage
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.Shelf
import dev.thathunky.meteora.ytm.YtmAuthStore
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(private val ytm: YtmClient, auth: YtmAuthStore) : ViewModel() {
    private val _home = MutableStateFlow<Load<List<Shelf>>>(Load.Loading)
    val home: StateFlow<Load<List<Shelf>>> = _home.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    val signedIn: StateFlow<Boolean> = auth.signedIn.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        // Reload when the account changes (sign in / out).
        viewModelScope.launch { auth.signedIn.distinctUntilChanged().collect { load() } }
    }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        // A failed pull-to-refresh keeps the shelves that are showing instead of replacing them with an error.
        val old = _home.value
        load()
        if (_home.value is Load.Failed && old is Load.Ready) _home.value = old
        _refreshing.value = false
    }

    /** From the failed state: show the loader again rather than a pull-to-refresh spinner. */
    fun retry() = viewModelScope.launch {
        _home.value = Load.Loading
        load()
    }

    private suspend fun load() {
        _home.value = loading { ytm.home() }
    }
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val ytm: YtmClient,
    auth: YtmAuthStore,
    private val library: LibraryActions,
    playlists: PlaylistActions,
) : ViewModel() {
    val signedIn: StateFlow<Boolean> = auth.signedIn.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _liked = MutableStateFlow<Load<CollectionPage>>(Load.Loading)
    val liked: StateFlow<Load<CollectionPage>> = _liked.asStateFlow()
    private val _playlists = MutableStateFlow<Load<List<MusicItem>>>(Load.Loading)
    val playlists: StateFlow<Load<List<MusicItem>>> = _playlists.asStateFlow()
    private val _likedMore = MutableStateFlow(More.None)
    val likedMore: StateFlow<More> = _likedMore.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private var job: Job? = null
    private var moreJob: Job? = null
    private var playlistsJob: Job? = null
    private var loadedAt = 0L
    private var loadedVersion = 0

    init {
        viewModelScope.launch {
            auth.signedIn.distinctUntilChanged().collect { yes -> if (yes) reload() }
        }
        // A playlist can be made or deleted while this page shows; nothing else would read it again.
        viewModelScope.launch { playlists.events.collect { if (signedIn.value && loadedAt != 0L) changed(it) } }
    }

    /**
     * One of the playlists was changed here. For some seconds YouTube still answers with the old
     * ones, so what is known shows at once and the list is read again a little later. Only the
     * playlists: liked songs can be thousands and are not touched by this.
     */
    private fun changed(e: PlaylistActions.Event) {
        (_playlists.value as? Load.Ready)?.value?.let { shown ->
            _playlists.value = Load.Ready(
                when (e) {
                    is PlaylistActions.Event.Deleted -> shown.filterNot { it is MusicItem.Playlist && it.playlistId == e.playlistId }
                    is PlaylistActions.Event.Edited -> {
                        val name = e.edits.filterIsInstance<PlaylistEdit.Name>().lastOrNull()?.name
                        shown.map { if (name != null && it is MusicItem.Playlist && it.playlistId == e.playlistId) it.copy(title = name) else it }
                    }
                    is PlaylistActions.Event.Created, is PlaylistActions.Event.Added -> shown
                },
            )
        }
        // Coming back to this page must not read everything at once because of this change.
        if (library.version == loadedVersion + 1) loadedVersion++
        loadedAt = SystemClock.elapsedRealtime()
        playlistsJob?.cancel()
        playlistsJob = viewModelScope.launch {
            val soon = e is PlaylistActions.Event.Created || e is PlaylistActions.Event.Added
            for (wait in if (soon) listOf(1_000L, 4_000L, 10_000L) else listOf(5_000L, 10_000L)) {
                delay(wait)
                val fresh = loading { ytm.libraryPlaylists() }
                if (fresh is Load.Ready) _playlists.value = fresh
            }
        }
    }

    /** From the start: the loader shows again. */
    fun reload() = load(quiet = false)

    /** Pull to refresh. */
    fun refresh() {
        _refreshing.value = true
        load(quiet = true)
    }

    /** Coming back to the Library: likes and playlists may have changed since, here or in the official app. */
    fun refreshIfOld() {
        if (signedIn.value && loadedAt != 0L && (library.version != loadedVersion || SystemClock.elapsedRealtime() - loadedAt > OLD_MS)) load(quiet = true)
    }

    /** [quiet]: the lists that show stay until the new ones are whole, and stay if those fail. */
    private fun load(quiet: Boolean) {
        job?.cancel()
        moreJob?.cancel()
        playlistsJob?.cancel()
        loadedAt = SystemClock.elapsedRealtime()
        loadedVersion = library.version
        job = viewModelScope.launch {
            val liked = launch {
                if (quiet && _liked.value is Load.Ready) {
                    val fresh = loading { ytm.whole(ytm.likedSongs()) }
                    if (fresh is Load.Ready) {
                        _liked.value = fresh
                        _likedMore.value = More.None
                    } else {
                        // The shown list may itself have been cut off half way by this refresh.
                        _likedMore.value = if ((_liked.value as? Load.Ready)?.value?.next != null) More.Failed else More.None
                    }
                } else {
                    _likedMore.value = More.None
                    _liked.value = Load.Loading
                    _liked.value = loading { ytm.likedSongs() }
                    _liked.fillIn(ytm, _likedMore)
                }
            }
            val playlists = launch {
                val keep = quiet && _playlists.value is Load.Ready
                if (!keep) _playlists.value = Load.Loading
                val fresh = loading { ytm.libraryPlaylists() }
                if (!keep || fresh is Load.Ready) _playlists.value = fresh
            }
            liked.join()
            playlists.join()
            _refreshing.value = false
        }
    }

    fun retryLikedMore() {
        moreJob?.cancel()
        moreJob = viewModelScope.launch { _liked.fillIn(ytm, _likedMore) }
    }

    private companion object {
        const val OLD_MS = 30_000L
    }
}

@Composable
fun HomeScreen(
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    onSignIn: () -> Unit,
    bottomPadding: Dp,
    header: @Composable () -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
) {
    val home by vm.home.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val look = LocalLook.current
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
        if (home is Load.Failed && dev.thathunky.meteora.ui.downloads.OfflineHomeNote()) return@PullToRefreshBox
        Loaded(home, onRetry = { vm.retry() }, bottomPadding = bottomPadding) { shelves ->
            @Suppress("NAME_SHADOWING") val shelves = dev.thathunky.meteora.ui.filter.rememberFilteredShelves(shelves)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
                item(key = "header") { header() }
                item(key = "update") { dev.thathunky.meteora.ui.update.UpdateCard() }
                item(key = "title") { PageTitle(stringResource(R.string.nav_home)) }
                if (!signedIn) item(key = "signin") { SignInPrompt(onSignIn) }
                if (shelves.isEmpty()) {
                    item(key = "empty") {
                        // Inside the list, so pull-to-refresh still works from here.
                        MessageState(
                            stringResource(R.string.empty_home),
                            Modifier.height(320.dp),
                            action = stringResource(R.string.action_try_again) to { vm.retry() },
                        )
                    }
                }
                shelves.forEachIndexed { i, shelf ->
                    item(key = "h$i:${shelf.title}") { SectionHeader(shelf.title) }
                    item(key = "s$i:${shelf.title}") {
                        if (shelf.items.all { it is MusicItem.Song } && shelf.items.size > 4) {
                            // "Quick picks": a 4-row grid of songs that scrolls sideways.
                            LazyHorizontalGrid(
                                rows = GridCells.Fixed(4),
                                // Four rows as tall as a row really is: the look's row height
                                // alone cut off the fourth row in Terminal and at large font sizes.
                                modifier = Modifier.height(rowSlotHeight() * 4),
                                contentPadding = PaddingValues(horizontal = look.screenPadding / 2),
                            ) {
                                gridItems(shelf.items.distinctBy { it.key() }, key = { it.key() }) { item ->
                                    MusicRow(item, { opener.open(item) }, { onLongPress(item) }, Modifier.width(320.dp))
                                }
                            }
                        } else {
                            ShelfRow(shelf.items, opener, onLongPress)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    onSignIn: () -> Unit,
    onPlayLiked: (shuffle: Boolean, ids: List<String>) -> Unit,
    onNewPlaylist: () -> Unit,
    onHistory: () -> Unit,
    bottomPadding: Dp,
    vm: LibraryViewModel = hiltViewModel(),
) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    if (!signedIn) {
        Box(Modifier.fillMaxSize().padding(bottom = bottomPadding).padding(24.dp), contentAlignment = Alignment.Center) { SignInPrompt(onSignIn) }
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val liked by vm.liked.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val likedMore by vm.likedMore.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.refreshIfOld() }
    val look = LocalLook.current
    Column(Modifier.fillMaxSize()) {
        // The same title as Home and Settings, and the look's own toggle row instead of a
        // Material tab row, which drew the same in every look.
        Row(Modifier.fillMaxWidth().padding(end = look.screenPadding / 2), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f)) { PageTitle(stringResource(R.string.nav_library)) }
            MIconButton(Icons.Outlined.History, stringResource(R.string.library_history), onClick = onHistory, text = stringResource(R.string.library_history))
        }
        // Chips that scroll: seven names do not fit a segmented row. The numbers are saved state, so new ones go last.
        val names = listOf(
            0 to R.string.library_liked,
            1 to R.string.filter_playlists,
            3 to R.string.filter_songs,
            4 to R.string.filter_albums,
            5 to R.string.filter_artists,
            6 to R.string.library_subscriptions,
            2 to R.string.library_downloads,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = look.screenPadding, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(names, key = { it.first }) { (i, name) -> MChip(stringResource(name), selected = tab == i, onClick = { tab = i }) }
        }
        if (tab == 2) {
            dev.thathunky.meteora.ui.downloads.DownloadsTab(bottomPadding)
            return@Column
        }
        if (tab > 2) {
            LibrarySectionList(YtmClient.LibrarySection.entries[tab - 3], opener, onLongPress, bottomPadding)
            return@Column
        }
        // An empty list has nothing to pull on, so it gets a button.
        val again = stringResource(R.string.action_try_again) to vm::reload
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
            if (tab == 0) {
                Loaded(liked, onRetry = vm::reload, bottomPadding = bottomPadding) { page ->
                    if (page.tracks.isEmpty()) {
                        MessageState(stringResource(R.string.empty_liked), action = again, bottomPadding = bottomPadding)
                        return@Loaded
                    }
                    // Sorting and sticky headers: docs/library-design.md.
                    dev.thathunky.meteora.ui.library.LikedList(page, opener, onLongPress, onPlayLiked, bottomPadding, likedMore, vm::retryLikedMore)
                }
            } else {
                Loaded(playlists, onRetry = vm::reload, bottomPadding = bottomPadding) { items ->
                    if (items.isEmpty()) {
                        MessageState(stringResource(R.string.empty_playlists), action = stringResource(R.string.playlist_new) to onNewPlaylist, bottomPadding = bottomPadding)
                        return@Loaded
                    }
                    dev.thathunky.meteora.ui.library.PlaylistsGrid(items, opener, onLongPress, onNewPlaylist, bottomPadding)
                }
            }
        }
    }
}

/** Songs as rows, the rest as rows with their own artwork shape, in YouTube's order or by title. */
@Composable
private fun LibrarySectionList(
    section: YtmClient.LibrarySection,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    bottomPadding: Dp,
    vm: LibrarySectionsViewModel = hiltViewModel(),
) {
    LaunchedEffect(section, vm) { vm.open(section) }
    val lists by vm.lists.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val retry = { vm.refresh(section) }
    PullToRefreshBox(isRefreshing = refreshing && lists[section] is Load.Ready, onRefresh = retry, modifier = Modifier.fillMaxSize()) {
        Loaded(lists[section] ?: Load.Loading, onRetry = retry, bottomPadding = bottomPadding) { items ->
            if (items.isEmpty()) {
                MessageState(stringResource(R.string.empty_library_section), action = stringResource(R.string.action_try_again) to retry, bottomPadding = bottomPadding)
                return@Loaded
            }
            ItemList(items, opener, onLongPress, bottomPadding, stateKey = section.name)
        }
    }
}

@Composable
private fun SignInPrompt(onSignIn: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.signin_prompt),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        MButton(stringResource(R.string.signin_action), onSignIn)
    }
}
