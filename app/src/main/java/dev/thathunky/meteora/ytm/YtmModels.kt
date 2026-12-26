package dev.thathunky.meteora.ytm

/** Browse/search results from YouTube Music, normalised. Every field the API may omit is nullable. */
sealed interface MusicItem {
    val title: String
    val thumbnail: String?
    /** YouTube's feedback tokens from the item's own menu (Home and other browse shelves only). */
    val feedback: ItemFeedback?

    data class Song(
        val videoId: String,
        override val title: String,
        val artists: List<ArtistRef>,
        val album: AlbumRef?,
        val duration: String?,
        override val thumbnail: String?,
        val isVideo: Boolean,
        /** Signed in, queue items only: the music video of this audio track (the Song / Video switch). */
        val videoCounterpartId: String? = null,
        /** How this track's time lines up with [videoCounterpartId]'s; empty when YouTube gave none. */
        val segments: List<VideoSegment> = emptyList(),
        override val feedback: ItemFeedback? = null,
        /** Whether the account likes it, when the row says; signed out always false. */
        val liked: Boolean? = null,
        /** Save to library / Remove from library, when the row offers it to this account. */
        val library: LibraryToggle? = null,
        /** The id of this row in its playlist, not of the song: a song can be in a playlist twice. */
        val setVideoId: String? = null,
        /** The playlist of this account it was opened in, so it can be taken out of it. */
        val ownPlaylistId: String? = null,
        /** Set when this is a podcast episode. */
        val episode: Episode? = null,
    ) : MusicItem

    data class Album(
        val browseId: String,
        override val title: String,
        val subtitle: String,
        override val thumbnail: String?,
        /** OLAK5uy_… when the API includes it (play buttons); else resolved from the album page. */
        val playlistId: String?,
        /** The artists the subtitle links to, when it does (the content filter's Hide artist). */
        val artists: List<ArtistRef> = emptyList(),
        override val feedback: ItemFeedback? = null,
        /** In the library; null when YouTube does not offer saving it. */
        val saved: Boolean? = null,
    ) : MusicItem

    data class Artist(
        val browseId: String,
        override val title: String,
        val subtitle: String,
        override val thumbnail: String?,
        override val feedback: ItemFeedback? = null,
    ) : MusicItem

    data class Playlist(
        /** Browse id, usually "VL" + playlistId. */
        val browseId: String,
        override val title: String,
        val subtitle: String,
        override val thumbnail: String?,
        val playlistId: String,
        override val feedback: ItemFeedback? = null,
        /** In the library; null when YouTube does not offer saving it (your own playlist). */
        val saved: Boolean? = null,
        /** Known to be this account's own, so it can be edited and deleted. */
        val own: Boolean = false,
    ) : MusicItem {
        /** A podcast show: its page is behind [browseId], its episodes are the playlist [playlistId]. */
        val isPodcast: Boolean get() = browseId.startsWith(PODCAST)
        /** What its page is opened with. */
        val pageId: String get() = if (isPodcast) browseId else playlistId
    }

    companion object {
        /** How a show's browse id starts; the rest is a playlist id. */
        const val PODCAST = "MPSP"
    }
}

/** What a podcast episode has that a song has not. [date] and [length] are texts in the account's language. */
data class Episode(
    val show: ArtistRef? = null,
    val date: String? = null,
    val length: String? = null,
    val description: String? = null,
    /** How much of it the account has heard, 0 to 100. */
    val heard: Int = 0,
)

/** One account or channel to act as. [pageId] is null for the Google account itself. */
data class YtmAccount(val name: String, val handle: String?, val photo: String?, val pageId: String?, val selected: Boolean)

/** A song's library toggle. Its tokens act on the account, like [ItemFeedback]'s: memory only, never logged. */
data class LibraryToggle(val saved: Boolean, val addToken: String, val removeToken: String) {
    override fun toString() = "LibraryToggle(saved=$saved)"
}

/**
 * The single-use tokens behind an item's "Not interested" and "Don't recommend artist" menu
 * entries, bound to the response they came in. They act on the whole account, so they are kept
 * in memory only: never logged, saved or shown, and [toString] says only which are present.
 */
data class ItemFeedback(val notInterested: String?, val dontRecommendArtist: String?, val removeFromHistory: String? = null) {
    override fun toString() = "ItemFeedback(notInterested=${notInterested != null}, dontRecommendArtist=${dontRecommendArtist != null}, removeFromHistory=${removeFromHistory != null})"
}

/** [this] with [feedback] attached; unchanged when there is none. */
fun MusicItem.withFeedback(feedback: ItemFeedback?): MusicItem = if (feedback == null) this else when (this) {
    is MusicItem.Song -> copy(feedback = feedback)
    is MusicItem.Album -> copy(feedback = feedback)
    is MusicItem.Artist -> copy(feedback = feedback)
    is MusicItem.Playlist -> copy(feedback = feedback)
}

data class ArtistRef(val name: String, val browseId: String?)
data class AlbumRef(val name: String, val browseId: String?)

/** One piece of a `segmentMap`: from [audioStartMs] in the song, [durationMs] long, is [videoStartMs] in its video. */
data class VideoSegment(val audioStartMs: Long, val videoStartMs: Long, val durationMs: Long)

/** [more]: the page behind the shelf's "More", when there is one that can be shown. */
data class Shelf(
    val title: String,
    val items: List<MusicItem>,
    val more: MoreLink? = null,
    /** Links to other pages instead of music: Explore's buttons, moods and genres. */
    val tiles: List<PageTile> = emptyList(),
)

/** [color]: the stripe YouTube gives a mood or genre, as ARGB. */
data class PageTile(val title: String, val link: MoreLink, val color: Long? = null)

/** A filter over a page ("Energize" on Home): the same page asked for with other [MoreLink.params]. */
data class PageChip(val title: String, val link: MoreLink)

/** Any page made of shelves: Home, Explore, Related, History, a mood. [next]: more shelves. */
data class BrowsePage(
    val title: String?,
    val shelves: List<Shelf>,
    val chips: List<PageChip> = emptyList(),
    val next: PageToken? = null,
    /** What YouTube writes on a page with nothing on it. */
    val message: String? = null,
) {
    operator fun plus(more: BrowsePage) = copy(shelves = shelves + more.shelves, next = more.next)
}

/** One comment. [replies] is the token its replies are asked with; [level] is 0 for a comment, more for replies. */
data class Comment(
    val id: String,
    val author: String,
    val photo: String?,
    val text: String,
    val time: String,
    /** As YouTube writes them: "1.2K"; empty for none. */
    val likes: String,
    val replyCount: String,
    val byCreator: Boolean = false,
    val level: Int = 0,
    val replies: String? = null,
)

data class CommentPage(
    /** "47,903 Comments", in the account's language. */
    val count: String? = null,
    /** "Top", "Newest" and the token each is asked with; the shown one is [Sort.selected]. */
    val sorts: List<Sort> = emptyList(),
    val comments: List<Comment> = emptyList(),
    val next: String? = null,
) {
    data class Sort(val title: String, val token: String, val selected: Boolean)

    operator fun plus(more: CommentPage) = copy(comments = (comments + more.comments).distinctBy { it.id }, next = more.next)
}

/** "Written by" and who: one part of a song's credits. */
data class CreditGroup(val role: String, val names: List<String>)

/** A page of the same kind can need [params] to show what was asked for (an artist's albums or singles). */
data class MoreLink(val browseId: String, val params: String?) {
    /** A list of tracks, shown as a playlist; otherwise a grid of cards. */
    val playlistId: String? get() = browseId.takeIf { it.startsWith("VL") }?.removePrefix("VL")
}

data class SearchResults(
    val top: MusicItem?,
    val items: List<MusicItem>,
    /** The filters YouTube offers for this query, with the params to ask for each. */
    val filters: Map<YtmClient.SearchFilter, String> = emptyMap(),
    /** More of a filtered result; an unfiltered one has none. */
    val next: PageToken? = null,
)

data class CollectionPage(
    val title: String,
    val subtitle: String,
    val secondSubtitle: String?,
    val thumbnail: String?,
    /** What to pass to changeVideo to play the whole thing (OLAK… for albums). */
    val playlistId: String?,
    val tracks: List<MusicItem.Song>,
    /** Where the next tracks are; null once [tracks] is the whole list. */
    val next: PageToken? = null,
    /** In the library; null when YouTube does not offer saving it (your own playlist). */
    val saved: Boolean? = null,
    /** The album's artists, with their pages where YouTube links them. */
    val artists: List<ArtistRef> = emptyList(),
    val description: String? = null,
    /** Below an album's tracks: "Releases for you" and the like. */
    val shelves: List<Shelf> = emptyList(),
    /** Set on a playlist of this account's own. */
    val own: OwnPlaylist? = null,
) {
    operator fun plus(more: TrackPage) = copy(tracks = tracks + more.tracks, next = more.next)

    /**
     * This list, newest first, with its start as it is now: [first] is its first page, just read.
     * What [first] does not have, though it stood among tracks that it does have, is gone.
     */
    fun withNewStart(first: CollectionPage): CollectionPage {
        if (first.next == null) return first
        val fresh = first.tracks.mapTo(HashSet()) { it.videoId }
        return copy(tracks = first.tracks + tracks.drop(tracks.indexOfLast { it.videoId in fresh } + 1))
    }
}

/**
 * The way to a list's next page. [legacy]: the older `nextContinuationData` form, sent in the URL
 * instead of the body (docs/bugfix-plan.md).
 */
data class PageToken(val value: String, val legacy: Boolean = false)

/** One more page of a playlist's tracks. */
data class TrackPage(val tracks: List<MusicItem.Song>, val next: PageToken?)

data class ArtistPage(
    val name: String,
    val thumbnail: String?,
    val description: String?,
    val shelves: List<Shelf>,
    /** Artist radio / shuffle playlist ids if offered. */
    val radioPlaylistId: String?,
    val shufflePlaylistId: String?,
    val subscription: Subscription? = null,
    /** "212M monthly audience", translated by YouTube. */
    val audience: String? = null,
)

/** [channelId] is the subscribe button's own: it can differ from the artist page's browse id. */
data class Subscription(val channelId: String, val subscribed: Boolean, val count: String?) {
    /** [count] with this account's own change since the page was read. A shortened one ("5.48M") stays. */
    fun countNow(on: Boolean): String? {
        val exact = count?.toLongOrNull() ?: return count
        return if (on == subscribed) count else (if (on) exact + 1 else exact - 1).coerceAtLeast(0).toString()
    }
}

/**
 * A watch queue from the `next` endpoint; [startIndex] is the item the player starts on.
 * [likes]: video id → like status, for the tracks the response says it for (signed in only).
 */
data class WatchQueue(
    val songs: List<MusicItem.Song>,
    val startIndex: Int,
    val continuation: String?,
    val likes: Map<String, dev.thathunky.meteora.domain.LikeStatus> = emptyMap(),
    /** What YouTube plays after an album or playlist ends (its "autoplay"), if the response says. */
    val automix: AutomixRef? = null,
)

/** A `watchPlaylistEndpoint` to fetch once a collection runs out, e.g. `RDAMPL<playlistId>`. */
data class AutomixRef(val playlistId: String, val params: String?)

/** Radios and mixes (`RD…`) go on for ever; YouTube Music's own playlists (`RDCLAK…`) are lists like any other. */
fun isEndless(playlistId: String): Boolean = playlistId.removePrefix("VL").let { it.startsWith("RD") && !it.startsWith("RDCLAK") }

/** The radio for a playlist or album id. Already a radio (`RDAMVM…`, `RDAMPL…`): itself. Verified for OLAK5uy_, PL and RDCLAK ids. */
fun collectionRadioId(playlistId: String): String {
    val id = playlistId.removePrefix("VL")
    return if (id.startsWith("RDAM")) id else "RDAMPL$id"
}
