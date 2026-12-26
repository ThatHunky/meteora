package dev.thathunky.meteora.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.R
import dev.thathunky.meteora.filter.Dismissals
import dev.thathunky.meteora.ui.components.ButtonKind
import dev.thathunky.meteora.ui.components.MButton
import dev.thathunky.meteora.ui.components.MChip
import dev.thathunky.meteora.ui.components.MSurface
import dev.thathunky.meteora.ui.components.PageTitle
import dev.thathunky.meteora.ui.components.SectionHeader
import dev.thathunky.meteora.ui.components.rowSlotHeight
import dev.thathunky.meteora.ui.theme.LocalLook
import dev.thathunky.meteora.ytm.BrowsePage
import dev.thathunky.meteora.ytm.MoreLink
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.PageChip
import dev.thathunky.meteora.ytm.PageTile
import dev.thathunky.meteora.ytm.Shelf
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject

/** Which page a [BrowsePageScreen] shows. */
sealed interface PageSource {
    data class Link(val link: MoreLink) : PageSource
    /** What YouTube relates to a song. */
    data class Related(val videoId: String) : PageSource
}

@HiltViewModel
class BrowsePageViewModel @Inject constructor(private val ytm: YtmClient, val dismissals: Dismissals) : ViewModel() {
    val loader = PageLoader(viewModelScope, ytm::morePage)
    private var source: PageSource? = null

    fun open(s: PageSource) {
        if (source == s) return
        source = s
        reload()
    }

    fun reload(keep: Boolean = false) {
        val s = source ?: return
        val chip = loader.chip.value
        loader.load(chip, keep) { chip?.let { ytm.page(it.link) } ?: read(s) }
    }

    /** The chosen chip again takes it off. */
    fun pick(c: PageChip) {
        val s = source ?: return
        if (loader.chip.value?.title == c.title) loader.load { read(s) } else loader.load(c) { ytm.page(c.link) }
    }

    private suspend fun read(s: PageSource): BrowsePage = when (s) {
        is PageSource.Link -> ytm.page(s.link)
        is PageSource.Related -> ytm.related(s.videoId)
    }
}

/** Any page made of shelves. [rows]: every section as plain rows, for a list such as History. */
@Composable
fun BrowsePageScreen(
    source: PageSource,
    title: String,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    onMore: (Shelf) -> Unit,
    onTile: (PageTile) -> Unit,
    bottomPadding: Dp,
    rows: Boolean = false,
    vm: BrowsePageViewModel = hiltViewModel(),
) {
    LaunchedEffect(source, vm) { vm.open(source) }
    val state by vm.loader.page.collectAsStateWithLifecycle()
    val more by vm.loader.more.collectAsStateWithLifecycle()
    val chip by vm.loader.chip.collectAsStateWithLifecycle()
    val refreshing by vm.loader.refreshing.collectAsStateWithLifecycle()
    val gone by vm.dismissals.tokens.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        PageTitle(title)
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.reload(keep = true) }, modifier = Modifier.fillMaxSize()) {
            Loaded(state, onRetry = { vm.reload() }, bottomPadding = bottomPadding) { page ->
                val kept = remember(page.shelves, gone) { withoutRemoved(page.shelves, gone) }
                // The history shows what was played, hidden artists too.
                val shelves = if (rows) kept else dev.thathunky.meteora.ui.filter.rememberFilteredShelves(kept)
                if (shelves.isEmpty() && page.next == null) {
                    MessageState(page.message ?: stringResource(R.string.empty_library_section), action = stringResource(R.string.action_try_again) to { vm.reload() }, bottomPadding = bottomPadding)
                    return@Loaded
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
                    if (page.chips.isNotEmpty()) item(key = "chips") { ChipRow(page.chips, chip, vm::pick) }
                    shelves(shelves, opener, onLongPress, onMore, onTile, rows)
                    pageEnd(page, more, vm.loader)
                }
            }
        }
    }
}

/** Rows taken out of the history since the page loaded. */
internal fun withoutRemoved(shelves: List<Shelf>, gone: Set<String>): List<Shelf> =
    if (gone.isEmpty()) shelves
    else shelves.map { s -> s.copy(items = s.items.filterNot { it.feedback?.removeFromHistory in gone }) }.filter { it.items.isNotEmpty() || it.tiles.isNotEmpty() }

@Composable
fun ChipRow(chips: List<PageChip>, selected: PageChip?, onPick: (PageChip) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = LocalLook.current.screenPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(chips) { c -> MChip(c.title, selected = c.title == selected?.title, onClick = { onPick(c) }) }
    }
}

/** Reads the next shelves when the end comes on screen, and shows that it does. */
fun LazyListScope.pageEnd(page: BrowsePage, more: More, loader: PageLoader) {
    val next = page.next ?: return
    if (more != More.Failed) item(key = "end:${next.value.hashCode()}") { LaunchedEffect(next.value) { loader.more() } }
    moreRow(more, loader::more)
}

/** The shelves of a page, each drawn the way its contents ask for. */
fun LazyListScope.shelves(
    shelves: List<Shelf>,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    onMore: (Shelf) -> Unit,
    onTile: (PageTile) -> Unit,
    rows: Boolean = false,
) {
    shelves.forEachIndexed { i, shelf ->
        if (shelf.title.isNotBlank()) item(key = "h$i:${shelf.title}", contentType = "header") {
            Row(verticalAlignment = Alignment.Bottom) {
                SectionHeader(shelf.title, Modifier.weight(1f))
                if (shelf.more != null) MButton(stringResource(R.string.action_more), { onMore(shelf) }, kind = ButtonKind.Text)
            }
        }
        if (shelf.tiles.isNotEmpty()) item(key = "t$i:${shelf.title}", contentType = "tiles") { Tiles(shelf.tiles, onTile) }
        val list = shelf.items.distinctBy { it.key() }
        when {
            list.isEmpty() -> Unit
            // The same song can stand in one day of the history twice; each is its own play.
            rows -> items(shelf.items.size, key = { "r$i:$it:${shelf.items[it].key()}" }, contentType = { "row" }) { n ->
                val item = shelf.items[n]
                MusicRow(item, { opener.open(item) }, { onLongPress(item) })
            }
            list.all { it is MusicItem.Song } && list.size > 4 -> item(key = "s$i:${shelf.title}", contentType = "grid") {
                // "Quick picks": a 4-row grid of songs that scrolls sideways. Four rows as tall as
                // a row really is: the look's row height alone cut off the fourth in Terminal and at large font sizes.
                LazyHorizontalGrid(
                    rows = GridCells.Fixed(4),
                    modifier = Modifier.height(rowSlotHeight() * 4),
                    contentPadding = PaddingValues(horizontal = LocalLook.current.screenPadding / 2),
                ) {
                    gridItems(list, key = { it.key() }) { item -> MusicRow(item, { opener.open(item) }, { onLongPress(item) }, Modifier.width(320.dp)) }
                }
            }
            else -> item(key = "s$i:${shelf.title}", contentType = "cards") { ShelfRow(shelf.items, opener, onLongPress) }
        }
    }
}

/** Two to a line. Not a lazy grid: it stands inside a list that scrolls the same way. */
@Composable
private fun Tiles(tiles: List<PageTile>, onTile: (PageTile) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = LocalLook.current.screenPadding, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { t -> Tile(t, Modifier.weight(1f)) { onTile(t) } }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(t: PageTile, modifier: Modifier, onClick: () -> Unit) {
    MSurface(modifier = modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).height(52.dp).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            t.color?.let { Box(Modifier.width(6.dp).fillMaxHeight().background(Color(it.toInt()))) }
            Text(t.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
        }
    }
}
