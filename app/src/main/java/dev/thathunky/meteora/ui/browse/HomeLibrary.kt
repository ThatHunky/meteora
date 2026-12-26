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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import dev.thathunky.meteora.ytm.MoreLink
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.PageChip
import dev.thathunky.meteora.ytm.PageTile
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(private val ytm: YtmClient, auth: YtmAuthStore) : ViewModel() {
    val loader = PageLoader(viewModelScope, ytm::morePage)
    val signedIn: StateFlow<Boolean> = auth.signedIn.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        // Reload when the account changes (sign in / out). A chip of the other account's Home means nothing here.
        viewModelScope.launch { auth.session.distinctUntilChanged().collect { load(null, keep = false) } }
    }

    /** Keeps what shows while it reads, and if that fails. */
    fun refresh() = load(loader.chip.value, keep = true)

    fun retry() = load(loader.chip.value, keep = false)

    /** The chosen chip again takes it off. */
    fun pick(c: PageChip) = load(c.takeIf { it.title != loader.chip.value?.title }, keep = false)

    private fun load(chip: PageChip?, keep: Boolean) = loader.load(chip, keep) { ytm.page(chip?.link ?: MoreLink("FEmusic_home", null)) }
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
            auth.session.distinctUntilChanged().collect {
                if (loadedAt != 0L) library.switched()
                if (auth.signedIn.first()) reload()
            }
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

    /** [quiet]: the lists that show stay until the new ones are whole (liked songs get their new start at once), and stay if those fail. */
    private fun load(quiet: Boolean) {
        job?.cancel()
        moreJob?.cancel()
        playlistsJob?.cancel()
        loadedAt = SystemClock.elapsedRealtime()
        loadedVersion = library.version
        job = viewModelScope.launch {
            val liked = launch {
                if (quiet && _liked.value is Load.Ready) {
                    val fresh = loading {
                        val first = ytm.likedSongs()
                        // Thousands of likes take half a minute to read; what is new is on the first page.
                        (_liked.value as? Load.Ready)?.let { _liked.value = Load.Ready(it.value.withNewStart(first)) }
                        ytm.whole(first)
                    }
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
    onMore: (Shelf) -> Unit,
    onTile: (PageTile) -> Unit,
    bottomPadding: Dp,
    header: @Composable () -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
) {
    val home by vm.loader.page.collectAsStateWithLifecycle()
    val refreshing by vm.loader.refreshing.collectAsStateWithLifecycle()
    val more by vm.loader.more.collectAsStateWithLifecycle()
    val chip by vm.loader.chip.collectAsStateWithLifecycle()
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
        if (home is Load.Failed && dev.thathunky.meteora.ui.downloads.OfflineHomeNote()) return@PullToRefreshBox
        Loaded(home, onRetry = { vm.retry() }, bottomPadding = bottomPadding) { page ->
            val shelves = dev.thathunky.meteora.ui.filter.rememberFilteredShelves(page.shelves)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
                item(key = "header") { header() }
                item(key = "update") { dev.thathunky.meteora.ui.update.UpdateCard() }
                item(key = "title") { PageTitle(stringResource(R.string.nav_home)) }
                if (page.chips.isNotEmpty()) item(key = "chips") { ChipRow(page.chips, chip, vm::pick) }
                if (!signedIn) item(key = "signin") { SignInPrompt(onSignIn) }
                if (shelves.isEmpty() && page.next == null) {
                    item(key = "empty") {
                        // Inside the list, so pull-to-refresh still works from here.
                        MessageState(
                            stringResource(R.string.empty_home),
                            Modifier.height(320.dp),
                            action = stringResource(R.string.action_try_again) to { vm.retry() },
                        )
                    }
                }
                shelves(shelves, opener, onLongPress, onMore, onTile)
                pageEnd(page, more, vm.loader)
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
    openTab: Int? = null,
    onTabOpened: () -> Unit = {},
    vm: LibraryViewModel = hiltViewModel(),
) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    // What is on the phone needs no account.
    val tab = if (signedIn || chosen == DOWNLOADS_TAB || chosen == DEVICE_TAB) chosen else DOWNLOADS_TAB
    LaunchedEffect(openTab) {
        if (openTab != null) {
            chosen = openTab
            onTabOpened()
        }
    }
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
            if (signedIn) MIconButton(Icons.Outlined.History, stringResource(R.string.library_history), onClick = onHistory, text = stringResource(R.string.library_history))
        }
        if (!signedIn) SignInPrompt(onSignIn)
        // Chips that scroll: seven names do not fit a segmented row. The numbers are saved state, so new ones go last.
        val names = listOf(
            0 to R.string.library_liked,
            1 to R.string.filter_playlists,
            3 to R.string.filter_songs,
            4 to R.string.filter_albums,
            5 to R.string.filter_artists,
            6 to R.string.library_subscriptions,
            7 to R.string.library_podcasts,
            8 to R.string.library_uploads,
            DOWNLOADS_TAB to R.string.library_downloads,
            DEVICE_TAB to R.string.library_device,
        ).filter { signedIn || it.first == DOWNLOADS_TAB || it.first == DEVICE_TAB }
        // A shortcut can choose a chip that is off the row's end.
        val chips = rememberLazyListState()
        LaunchedEffect(tab, signedIn) {
            val at = names.indexOfFirst { it.first == tab }
            if (chips.layoutInfo.visibleItemsInfo.none { it.index == at }) chips.animateScrollToItem(at.coerceAtLeast(0))
        }
        LazyRow(
            state = chips,
            contentPadding = PaddingValues(horizontal = look.screenPadding, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(names, key = { it.first }) { (i, name) -> MChip(stringResource(name), selected = tab == i, onClick = { chosen = i }) }
        }
        if (tab == DOWNLOADS_TAB) {
            dev.thathunky.meteora.ui.downloads.DownloadsTab(bottomPadding)
            return@Column
        }
        if (tab == DEVICE_TAB) {
            dev.thathunky.meteora.ui.library.DeviceTab(bottomPadding)
            return@Column
        }
        if (tab > 2) {
            if (YtmClient.LibrarySection.entries[tab - 3] == YtmClient.LibrarySection.Uploads) UploadButton()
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

/** Library's tabs are saved by number; the account's sections take 3 and up. */
private const val DEVICE_TAB = 100
const val DOWNLOADS_TAB = 2
