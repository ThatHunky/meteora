package dev.thathunky.meteora.ui.browse

import dev.thathunky.meteora.ytm.BrowsePage
import dev.thathunky.meteora.ytm.PageChip
import dev.thathunky.meteora.ytm.PageToken
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A page of shelves that goes on as it is scrolled: Home and every [BrowsePageScreen]. */
class PageLoader(
    private val scope: CoroutineScope,
    private val readMore: suspend (PageToken) -> BrowsePage,
) {
    private val _page = MutableStateFlow<Load<BrowsePage>>(Load.Loading)
    val page: StateFlow<Load<BrowsePage>> = _page.asStateFlow()
    private val _more = MutableStateFlow(More.None)
    val more: StateFlow<More> = _more.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private val _chip = MutableStateFlow<PageChip?>(null)
    /** The chosen filter over the page. */
    val chip: StateFlow<PageChip?> = _chip.asStateFlow()

    /** The unfiltered page's chips: a filtered page does not always repeat them. */
    private var chips: List<PageChip> = emptyList()
    private var job: Job? = null
    private var moreJob: Job? = null
    private val seen = HashSet<String>()

    /** [keep]: what shows stays until the new page is here, and stays if that fails (pull to refresh). */
    fun load(chip: PageChip? = null, keep: Boolean = false, fetch: suspend () -> BrowsePage) {
        job?.cancel()
        moreJob?.cancel()
        _more.value = More.None
        val old = _page.value as? Load.Ready
        _chip.value = chip
        if (keep && old != null) _refreshing.value = true else _page.value = Load.Loading
        job = scope.launch {
            val fresh = loading(fetch)
            _refreshing.value = false
            if (fresh is Load.Ready) {
                seen.clear()
                if (chip == null) chips = fresh.value.chips
                _page.value = Load.Ready(fresh.value.copy(chips = chips))
            } else if (!keep || old == null) {
                // The chips stay, so another one can be tried.
                _page.value = fresh
            }
        }
    }

    /** Called when the end of the list is on screen. */
    fun more() {
        val token = (_page.value as? Load.Ready)?.value?.next ?: return
        if (_more.value == More.Loading) return
        _more.value = More.Loading
        moreJob = scope.launch {
            try {
                // The same token again would go round for ever.
                val next = if (seen.add(token.value)) readMore(token) else BrowsePage(null, emptyList())
                val now = (_page.value as? Load.Ready)?.value ?: return@launch
                _page.value = Load.Ready(now + next)
                _more.value = More.None
            } catch (e: CancellationException) {
                // Not read after all: the page may stay (a refresh that fails), and then this token is asked for again.
                seen.remove(token.value)
                throw e
            } catch (_: Exception) {
                seen.remove(token.value)
                _more.value = More.Failed
            }
        }
    }
}
