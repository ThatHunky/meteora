package dev.thathunky.meteora.ui.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thathunky.meteora.R
import dev.thathunky.meteora.library.LibraryCollation
import dev.thathunky.meteora.library.LibrarySort
import dev.thathunky.meteora.ui.components.MenuChoice
import dev.thathunky.meteora.ui.components.PageTitle
import dev.thathunky.meteora.ui.components.SortGroupBar
import dev.thathunky.meteora.ui.library.sortChoice
import dev.thathunky.meteora.ytm.MoreLink
import dev.thathunky.meteora.ytm.MusicItem

/** Everything behind a shelf's "More": an artist's albums, singles and the like. */
@Composable
fun ShelfScreen(
    browseId: String,
    params: String?,
    title: String,
    opener: Opener,
    onLongPress: (MusicItem) -> Unit,
    bottomPadding: Dp,
    vm: ShelfViewModel = hiltViewModel(),
) {
    val link = MoreLink(browseId, params)
    LaunchedEffect(link, vm) { vm.load(link) }
    val items by vm.items.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        PageTitle(title)
        Loaded(items, onRetry = { vm.load(link, force = true) }, bottomPadding = bottomPadding) { list ->
            if (list.isEmpty()) MessageState(stringResource(R.string.empty_library_section), bottomPadding = bottomPadding)
            else ItemList(list, opener, onLongPress, bottomPadding)
        }
    }
}

/** A long list of any items, in YouTube's order or by title. [stateKey]: another list in the same place starts at its top. */
@Composable
fun ItemList(items: List<MusicItem>, opener: Opener, onLongPress: (MusicItem) -> Unit, bottomPadding: Dp, stateKey: String = "") {
    key(stateKey) {
        val locale = LocalConfiguration.current.locales[0]
        val collation = remember(locale) { LibraryCollation(locale) }
        var sort by rememberSaveable { mutableStateOf(LibrarySort.Default) }
        val shown = remember(items, sort, collation) {
            val unique = items.distinctBy { it.key() }
            if (sort == LibrarySort.Title) unique.sortedWith(compareBy { collation.key(it.title) }) else unique
        }
        LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(bottom = bottomPadding)) {
            item(key = "bar", contentType = "bar") {
                SortGroupBar {
                    MenuChoice(
                        stringResource(R.string.lib_sort),
                        listOf(sortChoice(LibrarySort.Default), sortChoice(LibrarySort.Title)),
                        sort,
                        onSelect = { sort = it },
                    )
                }
            }
            items(shown, key = { it.key() }, contentType = { "row" }) { item ->
                MusicRow(item, { opener.open(item) }, { onLongPress(item) })
            }
        }
    }
}
