package dev.thathunky.meteora.data

import androidx.media3.common.util.UnstableApi
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.PlayIntent
import dev.thathunky.meteora.downloads.toLocalSong
import dev.thathunky.meteora.playback.toLocal
import dev.thathunky.meteora.ytm.ArtistPage
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.YtmClient
import dev.thathunky.meteora.ytm.collectionRadioId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns a browsed [MusicItem] into playback on the current target: PC commands, or the phone's
 * own queue. Resolves album playlist ids on demand.
 */
@UnstableApi
@Singleton
class MusicActions @Inject constructor(
    private val router: PlaybackRouter,
    private val ytm: YtmClient,
    @AppScope private val scope: CoroutineScope,
    private val downloads: dev.thathunky.meteora.downloads.DownloadManager,
    val library: LibraryActions,
    private val dismissals: dev.thathunky.meteora.filter.Dismissals,
    private val reports: dev.thathunky.meteora.report.Reports,
) {
    private val pc get() = router.pc

    /**
     * On the phone with no network, a downloaded song or collection plays from the index (YouTube's
     * queue needs the network). True if it did.
     */
    private fun playOffline(playlistId: String?, videoId: String?): Boolean {
        if (!router.isPhone || !downloads.offline()) return false
        val (songs, start) = downloads.localQueue(playlistId, videoId) ?: return false
        router.local.setQueue(songs, start, source = playlistId)
        return true
    }

    /** The Downloads tab: always from the files, online or not. */
    fun playDownloaded(playlistId: String?, videoId: String?) {
        reports.count(dev.thathunky.meteora.report.Metric.PlayDownloaded)
        val (songs, start) = downloads.localQueue(playlistId, videoId) ?: return
        if (router.isPhone) router.local.setQueue(songs, start, source = playlistId)
        else if (playlistId != null) router.play(PlayIntent.Collection(playlistId, videoId)) else videoId?.let { router.play(PlayIntent.SongRadio(it)) }
    }

    /**
     * The Downloads list: its complete songs in the order shown, from [startVideoId]. On the PC,
     * which cannot play the phone's files, the song and its radio.
     */
    fun playDownloadedList(videoIds: List<String>, startVideoId: String) {
        reports.count(dev.thathunky.meteora.report.Metric.PlayDownloaded)
        val songs = downloads.index.songs.value
        val done = videoIds.mapNotNull { id -> songs[id]?.takeIf { it.state == dev.thathunky.meteora.downloads.DownloadState.Done } }
        if (done.isEmpty()) return
        if (router.isPhone) {
            router.local.setQueue(done.map { it.toLocalSong() }, done.indexOfFirst { it.videoId == startVideoId }.coerceAtLeast(0))
        } else {
            router.play(PlayIntent.SongRadio(startVideoId))
        }
    }

    /** The long-press sheet's Download. */
    fun download(item: MusicItem) {
        reports.count(dev.thathunky.meteora.report.Metric.Download)
        downloads.downloadItem(item)
    }

    /** The long-press sheet's Remove download. */
    fun removeDownload(item: MusicItem) {
        when (item) {
            is MusicItem.Song -> downloads.removeSong(item.videoId)
            is MusicItem.Album -> downloads.index.collectionFor(item.playlistId, item.browseId)?.let { downloads.removeCollection(it.id) }
            is MusicItem.Playlist -> downloads.index.collectionFor(item.playlistId, item.browseId)?.let { downloads.removeCollection(it.id) }
            is MusicItem.Artist -> Unit
        }
    }

    /** Song tap = song + radio; collection = play from the top (optionally from a track). */
    fun play(item: MusicItem, startVideoId: String? = null) {
        val offlineKey = when (item) {
            is MusicItem.Song -> null to item.videoId
            is MusicItem.Playlist -> item.playlistId to startVideoId
            // A widget's tile and a car know an album only by its page.
            is MusicItem.Album -> (item.playlistId ?: downloads.index.collectionFor(null, item.browseId)?.id) to startVideoId
            is MusicItem.Artist -> null to null
        }
        if (offlineKey.second != null || offlineKey.first != null) {
            if (playOffline(offlineKey.first, offlineKey.second)) return
        }
        when (item) {
            is MusicItem.Song -> router.play(PlayIntent.SongRadio(item.videoId), first = item.toLocal())
            is MusicItem.Playlist -> router.play(PlayIntent.Collection(item.playlistId, startVideoId))
            is MusicItem.Album -> withAlbumPlaylist(item) { router.play(PlayIntent.Collection(it, startVideoId)) }
            is MusicItem.Artist -> withArtistPage(item) { page ->
                (page.shufflePlaylistId ?: page.radioPlaylistId)?.let { router.play(PlayIntent.Collection(it)) }
            }
        }
    }

    /** "Play … on Meteora": the best match; with no words, whatever was playing goes on. */
    fun playSearch(query: String) {
        reports.count(dev.thathunky.meteora.report.Metric.Voice)
        if (query.isBlank()) return router.send(Command.Play)
        scope.launch {
            val r = runCatching { ytm.search(query) }.getOrNull() ?: return@launch
            bestMatch(query, r.top, r.items)?.let(::play)
        }
    }

    fun playCollectionTrack(playlistId: String, videoId: String) {
        if (playOffline(playlistId, videoId)) return
        router.play(PlayIntent.Collection(playlistId, videoId))
    }

    fun shuffleCollection(playlistId: String, videoIds: List<String>) {
        val start = videoIds.randomOrNull() ?: return
        if (router.isPhone) return router.play(PlayIntent.Collection(playlistId, start), shuffle = true)
        shuffleOnPc(playlistId, start)
    }

    /** Shuffle for an album, playlist or artist opened from a list, with no track list in hand. */
    fun shuffle(item: MusicItem) {
        when (item) {
            is MusicItem.Song -> Unit
            is MusicItem.Playlist -> shuffleWhole(item.playlistId)
            is MusicItem.Album -> withAlbumPlaylist(item, ::shuffleWhole)
            // The artist's shuffle playlist is already in random order.
            is MusicItem.Artist -> withArtistPage(item) { page -> page.shufflePlaylistId?.let { router.play(PlayIntent.Collection(it)) } }
        }
    }

    private fun shuffleWhole(playlistId: String) {
        if (router.isPhone) router.play(PlayIntent.Collection(playlistId), shuffle = true) else shuffleOnPc(playlistId, null)
    }

    /** changeVideo has no shuffle flag: start it, then turn shuffle on once it has loaded. */
    private fun shuffleOnPc(playlistId: String, startVideoId: String?) {
        pc.play(PlayIntent.Collection(playlistId, startVideoId))
        scope.launch {
            withTimeoutOrNull(8_000) {
                pc.state.first { it?.playlistId == playlistId && it.queue.isNotEmpty() && !it.isGenerating }
            }?.let { if (!it.shuffle) pc.send(Command.ToggleShuffle) }
        }
    }

    /** Save an album, playlist or song to the library, or take it out. */
    fun setSaved(item: MusicItem, on: Boolean) {
        reports.count(dev.thathunky.meteora.report.Metric.Save)
        when (item) {
            is MusicItem.Song -> item.library?.let { library.setInLibrary(item.videoId, it, on) }
            is MusicItem.Playlist -> library.setSaved(item.playlistId, on)
            is MusicItem.Album -> withAlbumPlaylist(item) { library.setSaved(it, on) }
            is MusicItem.Artist -> Unit
        }
    }

    /** From a song's menu. The player's own heart follows when that song is the one playing. */
    fun setLiked(song: MusicItem.Song, on: Boolean) {
        reports.count(dev.thathunky.meteora.report.Metric.Like)
        val playing = (if (router.isPhone) router.local.state else pc.state).value?.track?.takeIf { it.videoId == song.videoId }
        if (playing != null && playing.like != LikeStatus.Unknown) {
            // The player would not hear of a like given past it, so it gives this one itself.
            if ((playing.like == LikeStatus.Like) != on) router.send(Command.ToggleLike)
            library.note(LibraryActions.likeKey(song.videoId), on)
            return
        }
        library.setLiked(song.videoId, on) { router.local.noteLike(song.videoId, on) }
    }

    /** Takes one play out of the account's history; the row goes once YouTube says it did. */
    fun removeFromHistory(item: MusicItem) {
        val token = item.feedback?.removeFromHistory ?: return
        scope.launch { if (ytm.feedback(token)) dismissals.dismiss(token) else library.fail() }
    }

    fun playNext(item: MusicItem) = enqueue(item, next = true)
    fun addToQueue(item: MusicItem) = enqueue(item, next = false)

    /** Start radio: a song's radio, a collection's (`RDAMPL…`), or the artist's own. */
    fun radio(item: MusicItem) {
        reports.count(dev.thathunky.meteora.report.Metric.Radio)
        when (item) {
            is MusicItem.Song -> router.play(PlayIntent.SongRadio(item.videoId), first = item.toLocal())
            is MusicItem.Playlist -> router.play(PlayIntent.Collection(collectionRadioId(item.playlistId)))
            is MusicItem.Album -> withAlbumPlaylist(item) { router.play(PlayIntent.Collection(collectionRadioId(it))) }
            is MusicItem.Artist -> withArtistPage(item) { page -> page.radioPlaylistId?.let { router.play(PlayIntent.Collection(it)) } }
        }
    }

    /** Start radio from the track that is playing now, without restarting it on the phone. */
    fun radioFromCurrent(videoId: String) {
        reports.count(dev.thathunky.meteora.report.Metric.Radio)
        if (router.isPhone) router.local.radioAroundCurrent(videoId)
        // Not PlayIntent.SongRadio: on the loaded video that becomes a plain Play. Playlist only, so it is not a no-op.
        else pc.send(Command.ChangeVideo(playlistId = "RDAMVM$videoId"))
    }

    private fun withArtistPage(artist: MusicItem.Artist, block: (ArtistPage) -> Unit) {
        scope.launch { runCatching { ytm.artist(artist.browseId) }.getOrNull()?.let(block) ?: library.unread() }
    }

    private fun enqueue(item: MusicItem, next: Boolean) {
        reports.count(dev.thathunky.meteora.report.Metric.QueueAdd)
        if (router.isPhone) {
            when (item) {
                is MusicItem.Song -> router.local.insert(listOf(item.toLocal()), next)
                is MusicItem.Playlist -> router.local.insertCollection(item.playlistId, next)
                is MusicItem.Album -> withAlbumPlaylist(item) { router.local.insertCollection(it, next) }
                is MusicItem.Artist -> Unit
            }
            return
        }
        val add: (String?, String?) -> Unit = { v, p -> if (next) pc.playNext(v, p) else pc.addToQueue(v, p) }
        when (item) {
            is MusicItem.Song -> add(item.videoId, null)
            is MusicItem.Playlist -> add(null, item.playlistId)
            is MusicItem.Album -> withAlbumPlaylist(item) { add(null, it) }
            is MusicItem.Artist -> Unit
        }
    }

    private fun withAlbumPlaylist(album: MusicItem.Album, block: (String) -> Unit) {
        album.playlistId?.let { return block(it) }
        scope.launch { runCatching { ytm.album(album.browseId).playlistId }.getOrNull()?.let(block) ?: library.unread() }
    }
}

/**
 * What "play [query]" means. YouTube often puts the artist on top for "artist song", and the order
 * of the songs below changes from call to call, so a title that is in the request wins.
 */
internal fun bestMatch(query: String, top: MusicItem?, items: List<MusicItem>): MusicItem? {
    fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    val asked = words(query).toSet()
    // Without "(Remastered 2011)" and the like, which nobody says.
    fun named(item: MusicItem) = words(item.title.substringBefore(" (")).let { if (it.isNotEmpty() && asked.containsAll(it)) it.size else 0 }

    val artistOnly = top is MusicItem.Artist && words(top.title).toSet() == asked
    if (top != null && (artistOnly || (top !is MusicItem.Artist && named(top) > 0))) return top
    val songs = items.filterIsInstance<MusicItem.Song>()
    return songs.filter { named(it) > 0 }.maxByOrNull(::named)
        ?: songs.firstOrNull().takeIf { top is MusicItem.Artist }
        ?: top
        ?: items.firstOrNull()
}
