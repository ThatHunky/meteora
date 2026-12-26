package dev.thathunky.meteora.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.R
import dev.thathunky.meteora.data.MusicActions
import dev.thathunky.meteora.data.PlaybackRouter
import dev.thathunky.meteora.domain.PlayIntent
import dev.thathunky.meteora.downloads.DownloadManager
import dev.thathunky.meteora.downloads.DownloadState
import dev.thathunky.meteora.ytm.MusicItem
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import javax.inject.Singleton

/** What a node of the tree is, as text and back: a car hands the text back when it is tapped. */
sealed interface MediaNode {
    data object Root : MediaNode
    data class Folder(val name: String) : MediaNode
    data class Song(val videoId: String) : MediaNode
    data class Playlist(val playlistId: String) : MediaNode
    data class Album(val browseId: String) : MediaNode
    data class Artist(val browseId: String) : MediaNode
    data class Download(val videoId: String) : MediaNode
    data object Liked : MediaNode

    val id: String
        get() = when (this) {
            Root -> "root"
            Liked -> "liked"
            is Folder -> "folder/$name"
            is Song -> "song/$videoId"
            is Playlist -> "playlist/$playlistId"
            is Album -> "album/$browseId"
            is Artist -> "artist/$browseId"
            is Download -> "download/$videoId"
        }

    companion object {
        fun parse(id: String): MediaNode? {
            val rest = id.substringAfter('/', "")
            return when (id.substringBefore('/')) {
                "root" -> Root
                "liked" -> Liked
                "folder" -> Folder(rest)
                "song" -> Song(rest)
                "playlist" -> Playlist(rest)
                "album" -> Album(rest)
                "artist" -> Artist(rest)
                "download" -> Download(rest)
                else -> null
            }?.takeIf { it == Root || it == Liked || rest.isNotEmpty() }
        }

        fun of(item: MusicItem): MediaNode = when (item) {
            is MusicItem.Song -> Song(item.videoId)
            is MusicItem.Playlist -> Playlist(item.playlistId)
            is MusicItem.Album -> Album(item.browseId)
            is MusicItem.Artist -> Artist(item.browseId)
        }
    }
}

/** What Android Auto (and other trusted media browsers) can browse and start. */
@UnstableApi
@Singleton
class MediaTree @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ytm: YtmClient,
    private val downloads: DownloadManager,
    private val actions: MusicActions,
    private val router: PlaybackRouter,
) {
    val root: MediaItem = folder(MediaNode.Root, context.getString(R.string.app_name))

    suspend fun children(parent: MediaNode): List<MediaItem> = when (parent) {
        MediaNode.Root -> listOf(
            folder(MediaNode.Folder(HOME), context.getString(R.string.nav_home)),
            folder(MediaNode.Folder(PLAYLISTS), context.getString(R.string.filter_playlists)),
            folder(MediaNode.Folder(ALBUMS), context.getString(R.string.filter_albums)),
            folder(MediaNode.Folder(DOWNLOADS), context.getString(R.string.library_downloads)),
        )
        is MediaNode.Folder -> when (parent.name) {
            HOME -> ytm.home().flatMap { shelf -> shelf.items.map { playable(it, shelf.title) } }
            PLAYLISTS -> listOf(playable(MediaNode.Liked, context.getString(R.string.library_liked), null, null)) + ytm.libraryPlaylists().map { playable(it) }
            ALBUMS -> ytm.items(YtmClient.LibrarySection.Albums.browseId).map { playable(it) }
            DOWNLOADS -> downloads.index.songs.value.values.filter { it.state == DownloadState.Done }.sortedBy { it.title.lowercase() }
                .map { playable(MediaNode.Download(it.videoId), it.title, it.artist, it.artworkUrl) }
            else -> emptyList()
        }
        else -> emptyList()
    }

    suspend fun search(query: String): List<MediaItem> = ytm.search(query).let { r -> (listOfNotNull(r.top) + r.items).distinct().map { playable(it) } }

    /** Starts what was tapped. False: nothing that can be played. */
    fun play(node: MediaNode): Boolean {
        when (node) {
            is MediaNode.Song -> router.play(PlayIntent.SongRadio(node.videoId))
            is MediaNode.Playlist -> actions.play(MusicItem.Playlist(node.playlistId, "", "", null, node.playlistId))
            is MediaNode.Album -> actions.play(MusicItem.Album(node.browseId, "", "", null, null))
            is MediaNode.Artist -> actions.play(MusicItem.Artist(node.browseId, "", "", null))
            is MediaNode.Download -> actions.playDownloadedList(downloads.index.songs.value.values.sortedBy { it.title.lowercase() }.map { it.videoId }, node.videoId)
            MediaNode.Liked -> router.play(PlayIntent.LikedSongs)
            MediaNode.Root, is MediaNode.Folder -> return false
        }
        return true
    }

    private fun folder(node: MediaNode, title: String) = MediaItem.Builder().setMediaId(node.id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
    ).build()

    private fun playable(item: MusicItem, group: String? = null) = playable(
        MediaNode.of(item), item.title,
        when (item) {
            is MusicItem.Song -> item.artists.joinToString(", ") { it.name }
            is MusicItem.Album -> item.subtitle
            is MusicItem.Playlist -> item.subtitle
            is MusicItem.Artist -> item.subtitle
        },
        item.thumbnail, group,
    )

    private fun playable(node: MediaNode, title: String, subtitle: String?, artwork: String?, group: String? = null) = MediaItem.Builder().setMediaId(node.id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtist(subtitle).setArtworkUri(artwork?.let(Uri::parse))
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply { group?.let { putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) } })
            .build(),
    ).build()

    private companion object {
        const val HOME = "home"
        const val PLAYLISTS = "playlists"
        const val ALBUMS = "albums"
        const val DOWNLOADS = "downloads"
    }
}
