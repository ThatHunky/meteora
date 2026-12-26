package dev.thathunky.meteora.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.data.MusicActions
import dev.thathunky.meteora.ytm.ArtistPage
import dev.thathunky.meteora.ytm.CollectionPage
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.SearchResults
import dev.thathunky.meteora.ytm.YtmAuthStore
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import android.os.SystemClock
import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.data.PlaylistActions
import dev.thathunky.meteora.data.SearchHistory
import dev.thathunky.meteora.ytm.edited
import dev.thathunky.meteora.ytm.has
import kotlinx.coroutines.delay
import dev.thathunky.meteora.ytm.MoreLink
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val error: Throwable) : Load<Nothing>
}

/** Runs [block] into a [Load]. A cancelled load is not a failed one: its replacement owns the screen now. */
suspend fun <T> loading(block: suspend () -> T): Load<T> = try {
    Load.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Load.Failed(e)
}

/** What a list's end shows while pages after the first one are read. */
enum class More { None, Loading, Failed }

/** Reads the rest of the list that [this] shows, page by page; what came before a failure stays. */
suspend fun MutableStateFlow<Load<CollectionPage>>.fillIn(ytm: YtmClient, more: MutableStateFlow<More>) {
    val start = (value as? Load.Ready)?.value
    if (start?.next == null) {
        more.value = More.None
        return
    }
    more.value = More.Loading
    more.value = try {
        value = Load.Ready(ytm.whole(start) { value = Load.Ready(it) })
        More.None
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        More.Failed
    }
}

/** Shared item actions for every browse screen. */
@HiltViewModel
class ActionsViewModel @Inject constructor(val actions: MusicActions) : ViewModel()

@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(private val ytm: YtmClient, val history: SearchHistory) : ViewModel() {
    private val _more = MutableStateFlow(More.None)
    val more: StateFlow<More> = _more.asStateFlow()
    private var moreJob: Job? = null

    /** The filters YouTube gave for the submitted query; empty before the first answer. */
    private val _offered = MutableStateFlow<Map<YtmClient.SearchFilter, String>>(emptyMap())
    val offered: StateFlow<Map<YtmClient.SearchFilter, String>> = _offered.asStateFlow()

    val query = MutableStateFlow("")
    private val _filter = MutableStateFlow(YtmClient.SearchFilter.All)
    val filter: StateFlow<YtmClient.SearchFilter> = _filter.asStateFlow()

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()

    private val _results = MutableStateFlow<Load<SearchResults>?>(null)
    val results: StateFlow<Load<SearchResults>?> = _results.asStateFlow()

    private var searchJob: Job? = null

    /** The query whose results are showing. It gets no suggestions: the list would cover the results. */
    private var submitted: String? = null
    val submittedQuery: String? get() = submitted

    init {
        viewModelScope.launch {
            query.debounce(200).distinctUntilChanged().collectLatest { q ->
                if (q.length < 2 || q == submitted) {
                    _suggestions.value = emptyList()
                    return@collectLatest
                }
                val found = (loading { ytm.suggestions(q) } as? Load.Ready)?.value.orEmpty()
                // The text may have changed, or been submitted, while the request was out.
                if (query.value == q && q != submitted) _suggestions.value = found
            }
        }
    }

    fun submit(q: String = query.value) {
        if (q.isBlank()) return
        history.add(q)
        if (q != submitted) _offered.value = emptyMap()
        submitted = q
        query.value = q
        _suggestions.value = emptyList()
        searchJob?.cancel()
        moreJob?.cancel()
        _more.value = More.None
        searchJob = viewModelScope.launch {
            _results.value = Load.Loading
            val f = _filter.value
            val found = loading { ytm.search(q, f, _offered.value[f]) }
            // Only the unfiltered answer lists them all; a filtered one leaves its own out.
            if (found is Load.Ready && found.value.filters.isNotEmpty()) _offered.value += found.value.filters
            _results.value = found
        }
    }

    /** Called when the end of the results is on screen. */
    fun loadMore() {
        val token = (_results.value as? Load.Ready)?.value?.next ?: return
        if (_more.value == More.Loading) return
        _more.value = More.Loading
        moreJob = viewModelScope.launch {
            val next = loading { ytm.moreResults(token) }
            val now = (_results.value as? Load.Ready)?.value ?: return@launch
            if (next is Load.Ready) {
                val add = next.value.items.filterNot { it in now.items }
                // A page with nothing new would be asked for again and again.
                _results.value = Load.Ready(now.copy(items = now.items + add, next = next.value.next.takeIf { add.isNotEmpty() }))
                _more.value = More.None
            } else {
                _more.value = More.Failed
            }
        }
    }

    /** Back to the start page: recent searches and Explore. */
    fun reset() {
        searchJob?.cancel()
        moreJob?.cancel()
        submitted = null
        _more.value = More.None
        _results.value = null
        _filter.value = YtmClient.SearchFilter.All
    }

    fun setFilter(f: YtmClient.SearchFilter) {
        _filter.value = f
        // The query whose results are showing, not whatever has been typed since.
        if (_results.value != null) submitted?.let { submit(it) }
    }

    /** From the failed state: the same query and filter again. */
    fun retry() {
        submitted?.let { submit(it) }
    }
}

@HiltViewModel
class CollectionViewModel @Inject constructor(
    private val ytm: YtmClient,
    private val library: LibraryActions,
    private val playlists: PlaylistActions,
) : ViewModel() {
    private val _page = MutableStateFlow<Load<CollectionPage>>(Load.Loading)
    val page: StateFlow<Load<CollectionPage>> = _page.asStateFlow()
    private val _more = MutableStateFlow(More.None)
    val more: StateFlow<More> = _more.asStateFlow()
    private var loadedId: String? = null
    private var job: Job? = null

    init {
        viewModelScope.launch {
            playlists.events.collect { e ->
                if (e.playlistId != loadedId?.removePrefix("VL")) return@collect
                when (e) {
                    is PlaylistActions.Event.Edited -> {
                        // Shown at once; the count and length in the header come with the next read.
                        (_page.value as? Load.Ready)?.let { _page.value = Load.Ready(it.value.edited(e.edits)) }
                        reread(e.playlistId) { it.has(e.edits) }
                    }
                    is PlaylistActions.Event.Added -> {
                        val had = (_page.value as? Load.Ready)?.value
                        reread(e.playlistId) { had == null || had.next != null || it.tracks.size > had.tracks.size }
                    }
                    is PlaylistActions.Event.Created, is PlaylistActions.Event.Deleted -> Unit
                }
            }
        }
    }

    /**
     * After a change. YouTube goes on answering with the old list for some seconds, so it is asked
     * again until the change is in ([settled]); the list that shows stays until then.
     */
    private fun reread(id: String, settled: (CollectionPage) -> Boolean) {
        if (_page.value !is Load.Ready) return
        job?.cancel()
        job = viewModelScope.launch {
            for (wait in SETTLE_MS) {
                delay(wait)
                val fresh = loading { ytm.whole(ytm.playlist(id)) }
                if (fresh is Load.Ready && settled(fresh.value)) {
                    _page.value = fresh
                    _more.value = More.None
                    return@launch
                }
            }
            // The list that shows may have been cut off half way by this.
            _more.value = if ((_page.value as? Load.Ready)?.value?.next != null) More.Failed else More.None
        }
    }

    fun load(id: String, isAlbum: Boolean, force: Boolean = false, params: String? = null) {
        if (loadedId == id && !force) return
        loadedId = id
        job?.cancel()
        job = viewModelScope.launch {
            _more.value = More.None
            _page.value = Load.Loading
            _page.value = loading { if (isAlbum) ytm.album(id) else ytm.playlist(id, params) }.also { p ->
                library.forget((p as? Load.Ready)?.value?.playlistId?.let(LibraryActions::savedKey))
            }
            _page.fillIn(ytm, _more)
        }
    }

    /** From the end of a list that stopped half way. */
    fun retryMore() {
        job?.cancel()
        job = viewModelScope.launch { _page.fillIn(ytm, _more) }
    }

    private companion object {
        val SETTLE_MS = listOf(1_000L, 4_000L, 10_000L)
    }
}

@HiltViewModel
class ArtistViewModel @Inject constructor(private val ytm: YtmClient, private val library: LibraryActions) : ViewModel() {
    private val _page = MutableStateFlow<Load<ArtistPage>>(Load.Loading)
    val page: StateFlow<Load<ArtistPage>> = _page.asStateFlow()
    private var loadedId: String? = null

    fun load(id: String, force: Boolean = false) {
        if (loadedId == id && !force) return
        loadedId = id
        viewModelScope.launch {
            _page.value = Load.Loading
            _page.value = loading { ytm.artist(id) }.also { p ->
                library.forget((p as? Load.Ready)?.value?.subscription?.channelId?.let(LibraryActions::channelKey))
            }
        }
    }
}

/** A grid behind a shelf's "More". */
@HiltViewModel
class ShelfViewModel @Inject constructor(private val ytm: YtmClient) : ViewModel() {
    private val _items = MutableStateFlow<Load<List<MusicItem>>>(Load.Loading)
    val items: StateFlow<Load<List<MusicItem>>> = _items.asStateFlow()
    private var loaded: MoreLink? = null

    fun load(link: MoreLink, force: Boolean = false) {
        if (loaded == link && !force) return
        loaded = link
        viewModelScope.launch {
            _items.value = Load.Loading
            _items.value = loading { ytm.items(link.browseId, link.params) }
        }
    }
}

/** Library → Songs, Albums, Artists, Subscriptions: each read when first opened. */
@HiltViewModel
class LibrarySectionsViewModel @Inject constructor(
    private val ytm: YtmClient,
    private val library: LibraryActions,
    auth: YtmAuthStore,
) : ViewModel() {
    private val _lists = MutableStateFlow<Map<YtmClient.LibrarySection, Load<List<MusicItem>>>>(emptyMap())
    val lists: StateFlow<Map<YtmClient.LibrarySection, Load<List<MusicItem>>>> = _lists.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private val readAt = HashMap<YtmClient.LibrarySection, Pair<Long, Int>>()
    private var job: Job? = null
    /** The section on screen, or the last one that was. */
    private var shown: YtmClient.LibrarySection? = null

    init {
        // Another account or channel: the lists are the last one's, and must not stay even if the new ones cannot be read.
        viewModelScope.launch {
            auth.session.distinctUntilChanged().drop(1).collect {
                job?.cancel()
                _refreshing.value = false
                _lists.value = emptyMap()
                readAt.clear()
                shown?.let(::load)
            }
        }
    }

    /** On opening [s]: read it if it is new, older than half a minute, or something was saved here since. */
    fun open(s: YtmClient.LibrarySection) {
        shown = s
        val (at, version) = readAt[s] ?: return load(s)
        if (_lists.value[s] !is Load.Ready || version != library.version || SystemClock.elapsedRealtime() - at > OLD_MS) load(s)
    }

    fun refresh(s: YtmClient.LibrarySection) {
        load(s)
        _refreshing.value = true
    }

    private fun load(s: YtmClient.LibrarySection) {
        job?.cancel()
        _refreshing.value = false
        // A list that shows stays until the new one is whole, and stays if that fails.
        val keep = _lists.value[s] is Load.Ready
        if (!keep) _lists.value += s to Load.Loading
        job = viewModelScope.launch {
            val version = library.version
            val fresh = loading { ytm.items(s.browseId) }
            if (!keep || fresh is Load.Ready) _lists.value += s to fresh
            if (fresh is Load.Ready) readAt[s] = SystemClock.elapsedRealtime() to version
            _refreshing.value = false
        }
    }

    private companion object {
        const val OLD_MS = 30_000L
    }
}

/** What a tap on an item does: songs play on the PC, collections open their page. */
fun interface Opener {
    fun open(item: MusicItem)
}
