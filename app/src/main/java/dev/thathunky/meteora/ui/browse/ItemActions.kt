package dev.thathunky.meteora.ui.browse

import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.isEndless

sealed interface ItemAction {
    data object Play : ItemAction
    data object Shuffle : ItemAction
    data object PlayNext : ItemAction
    data object AddToQueue : ItemAction
    data object Radio : ItemAction
    data object GoToAlbum : ItemAction
    data object GoToArtist : ItemAction
    data object Share : ItemAction
    data object Download : ItemAction
    data object RemoveDownload : ItemAction
    data object HideArtist : ItemAction
    data object NotInterested : ItemAction
    data object Save : ItemAction
    data object Unsave : ItemAction
    data object Like : ItemAction
    data object Unlike : ItemAction
    data object SaveToPlaylist : ItemAction
    data object RemoveFromPlaylist : ItemAction
    data object EditPlaylist : ItemAction
    data object DeletePlaylist : ItemAction
    data object Credits : ItemAction
    data object Comments : ItemAction
    data object EpisodeDetails : ItemAction
    data object GoToShow : ItemAction
    data object RemoveFromHistory : ItemAction
}

/** The account's side of an item; null where YouTube did not say, and then nothing is offered. */
data class ItemMarks(val saved: Boolean? = null, val liked: Boolean? = null)

/** What the item said when it loaded, with [changed] here since (`LibraryActions.changed`) on top. */
fun marksOf(item: MusicItem, changed: Map<String, Boolean>): ItemMarks {
    fun Boolean?.now(key: String?) = this?.let { changed[key] ?: it }
    return when (item) {
        is MusicItem.Song -> ItemMarks(item.library?.saved.now(LibraryActions.songKey(item.videoId)), item.liked.now(LibraryActions.likeKey(item.videoId)))
        is MusicItem.Album -> ItemMarks(item.saved.now(item.playlistId?.let(LibraryActions::savedKey)))
        is MusicItem.Playlist -> ItemMarks(item.saved.now(LibraryActions.savedKey(item.playlistId)))
        is MusicItem.Artist -> ItemMarks()
    }
}

private fun MutableList<ItemAction>.addMarks(m: ItemMarks) {
    m.liked?.let { add(if (it) ItemAction.Unlike else ItemAction.Like) }
    m.saved?.let { add(if (it) ItemAction.Unsave else ItemAction.Save) }
}

/**
 * The one menu for [item], in the official app's order: the long-press sheet, the ⋮ on its row and
 * the ⋮ on its page. [downloaded]: it is in the downloads.
 */
fun itemActions(item: MusicItem, downloaded: Boolean = false, marks: ItemMarks = ItemMarks()): List<ItemAction> = when (item) {
    is MusicItem.Song -> buildList {
        add(ItemAction.PlayNext)
        add(ItemAction.AddToQueue)
        if (item.episode == null) add(ItemAction.Radio)
        addMarks(marks)
        add(ItemAction.SaveToPlaylist)
        if (item.ownPlaylistId != null && item.setVideoId != null) add(ItemAction.RemoveFromPlaylist)
        add(if (downloaded) ItemAction.RemoveDownload else ItemAction.Download)
        if (item.album?.browseId != null) add(ItemAction.GoToAlbum)
        if (item.artists.any { it.browseId != null }) add(ItemAction.GoToArtist)
        if (item.episode?.show?.browseId != null) add(ItemAction.GoToShow)
        if (item.episode?.description != null) add(ItemAction.EpisodeDetails)
        add(ItemAction.Comments)
        // Music videos and uploads by others have none.
        if (!item.isVideo) add(ItemAction.Credits)
        add(ItemAction.Share)
        if (item.feedback?.removeFromHistory != null) add(ItemAction.RemoveFromHistory)
    }
    is MusicItem.Album, is MusicItem.Playlist -> buildList {
        addAll(listOf(ItemAction.Play, ItemAction.Shuffle, ItemAction.PlayNext, ItemAction.AddToQueue, ItemAction.Radio))
        addMarks(marks)
        // A radio has no end, so there is no whole of it to save.
        if (item !is MusicItem.Playlist || !isEndless(item.playlistId)) add(ItemAction.SaveToPlaylist)
        if (item is MusicItem.Playlist && item.own) add(ItemAction.EditPlaylist)
        add(if (downloaded) ItemAction.RemoveDownload else ItemAction.Download)
        if ((item as? MusicItem.Album)?.artists.orEmpty().any { it.browseId != null }) add(ItemAction.GoToArtist)
        add(ItemAction.Share)
        if (item is MusicItem.Playlist && item.own) add(ItemAction.DeletePlaylist)
    }
    is MusicItem.Artist -> listOf(ItemAction.Shuffle, ItemAction.Radio, ItemAction.Share)
}
