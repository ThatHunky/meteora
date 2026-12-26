package dev.thathunky.meteora.ui.shell

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.thathunky.meteora.share.share
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.BackHandler
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.thathunky.meteora.R
import dev.thathunky.meteora.report.Metric
import dev.thathunky.meteora.ui.components.MeteoraNavBar
import dev.thathunky.meteora.ui.components.NavItem
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.data.ConnectionState
import dev.thathunky.meteora.data.LaunchRequests
import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.ui.browse.DOWNLOADS_TAB
import dev.thathunky.meteora.data.PlaylistActions
import dev.thathunky.meteora.ui.playlist.EditPlaylistScreen
import dev.thathunky.meteora.ui.playlist.PlaylistPrompts
import dev.thathunky.meteora.ui.playlist.PlaylistsViewModel
import dev.thathunky.meteora.ytm.MoreLink
import dev.thathunky.meteora.ytm.PageTile
import dev.thathunky.meteora.ytm.PlaylistSource
import dev.thathunky.meteora.ytm.Shelf
import dev.thathunky.meteora.ui.browse.ShelfScreen
import dev.thathunky.meteora.ui.browse.marksOf
import dev.thathunky.meteora.stream.StreamQuality
import dev.thathunky.meteora.ui.browse.ActionsViewModel
import dev.thathunky.meteora.ui.browse.ArtistScreen
import dev.thathunky.meteora.ui.browse.BrowsePageScreen
import dev.thathunky.meteora.ui.browse.CollectionScreen
import dev.thathunky.meteora.ui.browse.PageSource
import dev.thathunky.meteora.ui.browse.ItemAction
import dev.thathunky.meteora.ui.browse.ItemActionsSheet
import dev.thathunky.meteora.ui.browse.Opener
import dev.thathunky.meteora.ui.browse.SearchScreen
import dev.thathunky.meteora.ui.browse.HomeScreen
import dev.thathunky.meteora.ui.browse.LibraryScreen
import dev.thathunky.meteora.ui.signin.SignInScreen
import dev.thathunky.meteora.ui.pairing.PairingScreen
import dev.thathunky.meteora.ui.player.PlayerHost
import dev.thathunky.meteora.ytm.MusicItem
import kotlinx.coroutines.delay

/** The account's listening history. */
private const val HISTORY = "FEmusic_history"

/** The screen's kind for the usage counts, never which album or playlist. */
internal fun Route.metric(): Metric = when (this) {
    HomeRoute -> Metric.ScreenHome
    SearchRoute -> Metric.ScreenSearch
    LibraryRoute -> Metric.ScreenLibrary
    DownloadsRoute -> Metric.ScreenDownloads
    PairingRoute, PcGuideRoute -> Metric.ScreenPairing
    SignInRoute -> Metric.ScreenSignIn
    is AlbumRoute -> Metric.ScreenAlbum
    is PlaylistRoute -> Metric.ScreenPlaylist
    is ArtistRoute -> Metric.ScreenArtist
    is EditPlaylistRoute -> Metric.ScreenEditPlaylist
    is ShelfRoute, is PageRoute, is RelatedRoute -> Metric.ScreenOther
    SettingsRoute, SettingsAppearanceRoute, SettingsPlaybackRoute, SettingsAccountRoute, SettingsPcRoute, SettingsAboutRoute, SettingsFiltersRoute,
    is ThemeEditorRoute -> Metric.ScreenSettings
}

private data class Tab(val route: Route, @StringRes val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, R.string.nav_home, Icons.Outlined.Home),
    Tab(SearchRoute, R.string.nav_search, Icons.Outlined.Search),
    Tab(LibraryRoute, R.string.nav_library, Icons.Outlined.LibraryMusic),
    Tab(SettingsRoute, R.string.nav_settings, Icons.Outlined.Settings),
)

@Composable
fun MeteoraShell(vm: ShellViewModel = hiltViewModel(), actionsVm: ActionsViewModel = hiltViewModel(), playlists: PlaylistsViewModel = hiltViewModel()) {
    // One back stack per tab, so switching tabs keeps each tab's opened pages, scroll positions
    // and view models (Home no longer reloads, Search keeps its results). All are saveable.
    val stacks: List<NavBackStack<NavKey>> = tabs.map { rememberNavBackStack(it.route) }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val backStack = stacks[tabIndex]
    // Read at call time, so callbacks made in an earlier composition still act on the current tab.
    val push: (Route) -> Unit = { route ->
        val s = stacks[tabIndex]
        // A quick double tap would otherwise open the same page twice.
        if (s.lastOrNull() != route) s.add(route)
    }
    val connection by vm.connection.collectAsStateWithLifecycle()
    val hasPlayer by vm.hasTrack.collectAsStateWithLifecycle()
    val pc by vm.pairedPc.collectAsStateWithLifecycle()
    val actions = actionsVm.actions
    val context = LocalContext.current

    LifecycleStartEffect(Unit) {
        vm.onForeground()
        onStopOrDispose { vm.onBackground() }
    }

    val needsPairing = connection == ConnectionState.Unpaired || connection == ConnectionState.Unauthorized
    // Saved: the activity made again (a theme or language change) must not bring back a page that was left.
    var pairingOffered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(needsPairing) {
        if (needsPairing && !pairingOffered) push(PairingRoute)
        pairingOffered = needsPairing
    }

    val inPairing = when (backStack.lastOrNull()) {
        PairingRoute, SignInRoute -> true
        PcGuideRoute -> PairingRoute in backStack
        else -> false
    }
    val currentTab = tabs[tabIndex]
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var bottomBarHeight by remember { mutableStateOf(0.dp) }
    var sheetFor by remember { mutableStateOf<MusicItem?>(null) }
    // The mini player is drawn over the content, right on top of the tabs (one dock), so content
    // leaves its row free. The tabs themselves are already in the Scaffold's padding.
    val contentBottom = if (hasPlayer) LocalLook.current.miniSpace else 0.dp
    // PlayerHost draws nothing without a track. Without this, a player that was open when the
    // track went away would come back full-screen on the next track.
    // After a pause, because a hand-off between PC and phone has no track for a moment.
    LaunchedEffect(hasPlayer) {
        if (!hasPlayer) {
            delay(1_500)
            playerExpanded = false
        }
    }

    val reports = hiltViewModel<dev.thathunky.meteora.ui.report.ReportViewModel>().reports
    LaunchedEffect(backStack.lastOrNull()) { (backStack.lastOrNull() as? Route)?.let { reports.count(it.metric()) } }
    LaunchedEffect(playerExpanded) { if (playerExpanded) reports.count(Metric.ScreenPlayer) }
    if (!inPairing && !playerExpanded) dev.thathunky.meteora.ui.report.ReportQuestion()

    val opener = Opener { item ->
        when (item) {
            is MusicItem.Song -> actions.play(item)
            is MusicItem.Album -> push(AlbumRoute(item.browseId))
            is MusicItem.Playlist -> push(PlaylistRoute(item.pageId))
            is MusicItem.Artist -> push(ArtistRoute(item.browseId))
        }
    }
    val longPress: (MusicItem) -> Unit = { sheetFor = it }
    val openMore: (Shelf) -> Unit = { shelf ->
        shelf.more?.let { m ->
            val list = m.playlistId
            push(if (list != null) PlaylistRoute(list, m.params, shelf.title) else ShelfRoute(m.browseId, m.params, shelf.title))
        }
    }
    val openTile: (PageTile) -> Unit = { t -> push(PageRoute(t.link.browseId, t.link.params, t.title)) }
    var detailsOf by remember { mutableStateOf<MusicItem.Song?>(null) }
    var commentsFor by remember { mutableStateOf<String?>(null) }
    var creditsFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) {
        vm.stoppedForData.collect { if (it) Toast.makeText(context.applicationContext, context.getString(R.string.data_stopped), Toast.LENGTH_LONG).show() }
    }
    val changed by actions.library.changed.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        actions.library.failed.collect { f ->
            val text = when (f) {
                LibraryActions.Failure.SignedOut -> R.string.library_change_signed_out
                LibraryActions.Failure.Refused -> R.string.library_change_failed
                LibraryActions.Failure.Unread -> R.string.load_failed
            }
            Toast.makeText(context.applicationContext, context.getString(text), Toast.LENGTH_LONG).show()
        }
    }
    // Here rather than in the sheet: its "which artist?" dialog outlives the sheet.
    val hideArtist = dev.thathunky.meteora.ui.filter.rememberHideArtist()
    val notInterested = dev.thathunky.meteora.ui.filter.rememberNotInterested()
    val goBack: () -> Unit = {
        val s = stacks[tabIndex]
        if (s.size > 1) s.removeAt(s.lastIndex)
    }
    // Pairing and sign-in are removed by key: popping "the last entry" would take the wrong page
    // if something else had been pushed on top meanwhile, or empty a stack.
    val leave: (Route) -> Unit = { route -> stacks.forEach { s -> if (s.size > 1) s.removeAll { it == route } } }

    LaunchedEffect(Unit) {
        // A deleted playlist's pages, in every tab.
        playlists.events.collect { e ->
            if (e is PlaylistActions.Event.Deleted) stacks.forEach { s ->
                s.removeAll { (it is PlaylistRoute && it.playlistId.removePrefix("VL") == e.playlistId) || (it is EditPlaylistRoute && it.playlistId == e.playlistId) }
            }
        }
    }

    // A launcher shortcut, or "play …" said to the phone.
    val launch by vm.launches.place.collectAsStateWithLifecycle()
    val spoken by vm.launches.query.collectAsStateWithLifecycle()
    var libraryTab by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(launch) {
        val place = launch ?: return@LaunchedEffect
        reports.count(Metric.Shortcut)
        val route = if (place == LaunchRequests.Place.Search) SearchRoute else LibraryRoute
        tabIndex = tabs.indexOfFirst { it.route == route }
        stacks[tabIndex].let { s -> while (s.size > 1) s.removeAt(s.lastIndex) }
        if (place == LaunchRequests.Place.Downloads) libraryTab = DOWNLOADS_TAB
        playerExpanded = false
        vm.launches.place.value = null
    }
    LaunchedEffect(spoken) {
        spoken?.let(actions::playSearch)
        vm.launches.query.value = null
    }

    // Back on another tab's first page goes to Home, as in the official app, instead of leaving.
    BackHandler(enabled = tabIndex != 0 && backStack.size == 1 && !playerExpanded) { tabIndex = 0 }

    val historyTitle = stringResource(R.string.library_history)
    val provider = entryProvider<NavKey> {
        entry<HomeRoute> {
            HomeScreen(opener, longPress, onSignIn = { push(SignInRoute) }, openMore, openTile, contentBottom, header = {
                if (connection !is ConnectionState.Connected && connection != ConnectionState.Local) ConnectionBanner(connection) { vm.reconnect() }
            })
        }
        entry<SearchRoute> { SearchScreen(opener, longPress, openMore, openTile, contentBottom) }
        entry<LibraryRoute> {
            LibraryScreen(
                opener, longPress,
                onSignIn = { push(SignInRoute) },
                onPlayLiked = { shuffle, ids ->
                    if (shuffle) actions.shuffleCollection("LM", ids)
                    else ids.firstOrNull()?.let { actions.playCollectionTrack("LM", it) }
                },
                onNewPlaylist = { playlists.create() },
                onHistory = { push(PageRoute(HISTORY, null, historyTitle)) },
                bottomPadding = contentBottom,
                openTab = libraryTab,
                onTabOpened = { libraryTab = null },
            )
        }
        entry<DownloadsRoute> { dev.thathunky.meteora.ui.downloads.DownloadsScreen(contentBottom) }
        entry<SignInRoute> { SignInScreen(onDone = { leave(SignInRoute) }) }
        entry<AlbumRoute> { r -> CollectionScreen(r.browseId, isAlbum = true, opener, longPress, contentBottom) }
        entry<PlaylistRoute> { r -> CollectionScreen(r.playlistId, isAlbum = false, opener, longPress, contentBottom, params = r.params, titleIfNone = r.title, onEdit = { push(EditPlaylistRoute(it)) }) }
        entry<EditPlaylistRoute> { r -> EditPlaylistScreen(r.playlistId, onDone = { leave(r) }, contentBottom) }
        entry<ShelfRoute> { r -> ShelfScreen(r.browseId, r.params, r.title, opener, longPress, contentBottom) }
        entry<PageRoute> { r ->
            BrowsePageScreen(PageSource.Link(MoreLink(r.browseId, r.params)), r.title, opener, longPress, openMore, openTile, contentBottom, rows = r.browseId == HISTORY)
        }
        entry<RelatedRoute> { r -> BrowsePageScreen(PageSource.Related(r.videoId), r.title, opener, longPress, openMore, openTile, contentBottom) }
        entry<ArtistRoute> { r -> ArtistScreen(r.browseId, opener, longPress, openMore, contentBottom) }
        entry<SettingsRoute> { SettingsScreen(vm, push, contentBottom) }
        entry<SettingsAppearanceRoute> { AppearanceSettingsScreen(goBack, onEditTheme = { push(ThemeEditorRoute(it)) }, contentBottom) }
        entry<ThemeEditorRoute> { r -> dev.thathunky.meteora.ui.settings.ThemeEditorScreen(r.themeId, onDone = { leave(r) }, contentBottom) }
        entry<SettingsPlaybackRoute> { PlaybackSettingsScreen(vm, goBack, contentBottom) }
        entry<SettingsAccountRoute> { AccountSettingsScreen(vm, push, goBack, contentBottom) }
        entry<SettingsPcRoute> { PcSettingsScreen(vm, push, goBack, contentBottom) }
        entry<SettingsAboutRoute> { AboutSettingsScreen(goBack, contentBottom) }
        entry<SettingsFiltersRoute> { dev.thathunky.meteora.ui.filter.FiltersSettingsScreen(goBack, contentBottom) }
        entry<PcGuideRoute> { dev.thathunky.meteora.ui.pairing.PcGuideScreen(goBack, contentBottom) }
        entry<PairingRoute> {
            // Back to where pairing was opened from: Home on first start, Settings → PC on re-pair.
            PairingScreen(
                onDone = { leave(PairingRoute) },
                onGuide = { push(PcGuideRoute) },
                onSkip = {
                    vm.setTarget(dev.thathunky.meteora.data.PlaybackTarget.Phone)
                    leave(PairingRoute)
                },
            )
        }
    }
    // Each tab's entries keep their saved state and view models while another tab shows; they are
    // dropped only when popped from their own stack. The tab is part of the content key, so the
    // same album open in two tabs gets two states and two view models.
    val entries = stacks.mapIndexed { i, stack ->
        rememberDecoratedNavEntries(
            backStack = stack,
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
            entryProvider = { key ->
                val e = provider(key)
                NavEntry(key, contentKey = "$i:${e.contentKey}", metadata = e.metadata) { e.Content() }
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            // Covered by Now Playing: TalkBack must not read the page behind it.
            modifier = if (playerExpanded && hasPlayer && !inPairing) Modifier.clearAndSetSemantics { } else Modifier,
            bottomBar = {
                if (!inPairing) {
                    val items = tabs.map { NavItem(stringResource(it.label), it.icon) }
                    // With a track, the mini player row is the top of the dock and carries its corners.
                    MeteoraNavBar(items, tabIndex, top = !hasPlayer, onSelect = { i ->
                        if (i != tabIndex) {
                            tabIndex = i
                        } else {
                            // The selected tab again: back to its first page.
                            val s = stacks[i]
                            while (s.size > 1) s.removeAt(s.lastIndex)
                        }
                    })
                }
            },
        ) { padding ->
            bottomBarHeight = padding.calculateBottomPadding()
            NavDisplay(
                entries = entries[tabIndex],
                onBack = goBack,
                modifier = Modifier.padding(padding),
            )
        }
        if (!inPairing) {
            PlayerHost(
                expanded = playerExpanded,
                onExpandedChange = { playerExpanded = it },
                miniBottomPadding = bottomBarHeight,
                // The player covers the pages: collapse it so the opened page shows.
                onOpenAlbum = { id ->
                    playerExpanded = false
                    push(AlbumRoute(id))
                },
                onOpenArtist = { id ->
                    playerExpanded = false
                    push(ArtistRoute(id))
                },
                onRadio = actions::radioFromCurrent,
                onSaveToPlaylist = { ids, title -> playlists.save(PlaylistSource.Songs(ids, title)) },
                onRelated = { id, title ->
                    playerExpanded = false
                    push(RelatedRoute(id, title))
                },
                onCredits = { id, title -> creditsFor = id to title },
                onComments = { commentsFor = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    dev.thathunky.meteora.ui.downloads.DownloadsPremiumHost()
    dev.thathunky.meteora.ui.downloads.OpenDownloadsEffect { push(DownloadsRoute) }
    PlaylistPrompts(playlists)
    detailsOf?.let { e ->
        AlertDialog(
            onDismissRequest = { detailsOf = null },
            title = { Text(e.title) },
            text = { SelectionContainer { Text(e.episode?.description.orEmpty(), Modifier.verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton({ detailsOf = null }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    commentsFor?.let { dev.thathunky.meteora.ui.player.CommentsSheet(it, onDismiss = { commentsFor = null }) }
    creditsFor?.let { (id, title) -> dev.thathunky.meteora.ui.player.CreditsDialog(id, title, onDismiss = { creditsFor = null }) }
    sheetFor?.let { item ->
        ItemActionsSheet(
            item = item,
            marks = marksOf(item, changed),
            onAction = { a ->
                when (a) {
                    ItemAction.Play -> actions.play(item)
                    ItemAction.Shuffle -> actions.shuffle(item)
                    ItemAction.PlayNext -> actions.playNext(item)
                    ItemAction.AddToQueue -> actions.addToQueue(item)
                    ItemAction.Radio -> actions.radio(item)
                    ItemAction.Share -> context.share(item)
                    ItemAction.Download -> actions.download(item)
                    ItemAction.RemoveDownload -> actions.removeDownload(item)
                    ItemAction.GoToAlbum -> (item as? MusicItem.Song)?.album?.browseId?.let { push(AlbumRoute(it)) }
                    ItemAction.GoToArtist -> when (item) {
                        is MusicItem.Song -> item.artists
                        is MusicItem.Album -> item.artists
                        else -> emptyList()
                    }.firstNotNullOfOrNull { it.browseId }?.let { push(ArtistRoute(it)) }
                    ItemAction.Save -> actions.setSaved(item, true)
                    ItemAction.Unsave -> actions.setSaved(item, false)
                    ItemAction.Like -> (item as? MusicItem.Song)?.let { actions.setLiked(it, true) }
                    ItemAction.Unlike -> (item as? MusicItem.Song)?.let { actions.setLiked(it, false) }
                    ItemAction.SaveToPlaylist -> playlists.save(item)
                    ItemAction.RemoveFromPlaylist -> (item as? MusicItem.Song)?.let(playlists::remove)
                    ItemAction.EditPlaylist -> (item as? MusicItem.Playlist)?.let { push(EditPlaylistRoute(it.playlistId)) }
                    ItemAction.DeletePlaylist -> (item as? MusicItem.Playlist)?.let { playlists.askDelete(it.playlistId, it.title) }
                    ItemAction.HideArtist -> hideArtist(dev.thathunky.meteora.ui.filter.hideableArtists(item), item.feedback?.dontRecommendArtist)
                    ItemAction.NotInterested -> notInterested(item)
                    ItemAction.GoToShow -> (item as? MusicItem.Song)?.episode?.show?.browseId?.let { push(PlaylistRoute(it)) }
                    ItemAction.EpisodeDetails -> detailsOf = item as? MusicItem.Song
                    ItemAction.Comments -> commentsFor = (item as? MusicItem.Song)?.videoId
                    ItemAction.Credits -> (item as? MusicItem.Song)?.let { creditsFor = it.videoId to it.title }
                    ItemAction.RemoveFromHistory -> actions.removeFromHistory(item)
                }
            },
            onDismiss = { sheetFor = null },
        )
    }
}

@Composable
private fun ConnectionBanner(connection: ConnectionState, onRetry: () -> Unit) {
    dev.thathunky.meteora.ui.components.MSurface(
        tone = dev.thathunky.meteora.ui.components.Tone.Error,
        // On the page's own margin (12 dp in Terminal, 20 in Soft), as the title under it is.
        modifier = Modifier.padding(horizontal = LocalLook.current.screenPadding, vertical = 16.dp),
    ) {
        androidx.compose.foundation.layout.Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    when (connection) {
                        ConnectionState.Connecting, ConnectionState.Idle -> R.string.reconnecting
                        else -> R.string.pc_offline
                    },
                ),
                color = dev.thathunky.meteora.ui.components.surfaceContentColor(dev.thathunky.meteora.ui.components.Tone.Error),
                modifier = Modifier.weight(1f),
            )
            if (connection is ConnectionState.Offline) {
                dev.thathunky.meteora.ui.components.MButton(stringResource(R.string.action_reconnect), onRetry, kind = dev.thathunky.meteora.ui.components.ButtonKind.Text)
            }
        }
    }
}
