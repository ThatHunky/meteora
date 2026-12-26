package dev.thathunky.meteora.ytm

/** Who can see a playlist. The names are YouTube's own values. */
enum class Privacy { PRIVATE, UNLISTED, PUBLIC }

/** Said by the page of a playlist this account owns. [privacy] is null when the page did not name it. */
data class OwnPlaylist(val privacy: Privacy?)

/** One of the account's playlists, as a place to save to. */
data class PlaylistOption(val playlistId: String, val title: String, val subtitle: String)

/** What goes into a playlist. [title] is for the messages. */
sealed interface PlaylistSource {
    val title: String

    data class Songs(val videoIds: List<String>, override val title: String) : PlaylistSource

    /** A whole playlist, or an album by its OLAK… id. */
    data class Collection(val playlistId: String, override val title: String) : PlaylistSource

    /** Nothing: a new, empty playlist. */
    data object None : PlaylistSource {
        override val title = ""
    }
}

/** One change to an own playlist. Rows are named by their `setVideoId`: the same song can be in twice. */
sealed interface PlaylistEdit {
    data class Remove(val setVideoId: String, val videoId: String) : PlaylistEdit

    /** Puts the row right before the row [before]; null: at the end. */
    data class Move(val setVideoId: String, val before: String?) : PlaylistEdit
    data class Name(val name: String) : PlaylistEdit
    data class Description(val text: String) : PlaylistEdit
    data class SetPrivacy(val privacy: Privacy) : PlaylistEdit
}

/**
 * The edits that turn [before] into [after], which has the same rows in another order, or fewer.
 * Removals first, then as few moves as can be: the longest run of rows already in order stays put.
 * To be carried out in this order. Rows without an id cannot be named, so they are left alone.
 */
fun trackEdits(before: List<MusicItem.Song>, after: List<MusicItem.Song>): List<PlaylistEdit> {
    val wanted = after.mapNotNull { it.setVideoId }
    val keep = wanted.toSet()
    val removed = before.filter { it.setVideoId != null && it.setVideoId !in keep }.map { PlaylistEdit.Remove(it.setVideoId!!, it.videoId) }
    val place = before.mapNotNull { it.setVideoId }.withIndex().associate { (i, id) -> id to i }
    val stay = longestRising(wanted.map { place[it] ?: return removed })
    // From the end, so the row each one goes in front of is already where it belongs.
    val moves = wanted.indices.reversed().filter { it !in stay }.map { PlaylistEdit.Move(wanted[it], wanted.getOrNull(it + 1)) }
    return removed + moves
}

/** Indices of one longest strictly rising subsequence of [xs]. */
private fun longestRising(xs: List<Int>): Set<Int> {
    val tails = ArrayList<Int>() // tails[k]: index of the smallest last value of a run of length k + 1
    val previous = IntArray(xs.size) { -1 }
    for (i in xs.indices) {
        val k = tails.binarySearch { xs[it].compareTo(xs[i]) }.let { if (it < 0) -it - 1 else it }
        if (k > 0) previous[i] = tails[k - 1]
        if (k == tails.size) tails += i else tails[k] = i
    }
    val out = HashSet<Int>()
    var i = tails.lastOrNull() ?: -1
    while (i >= 0) {
        out += i
        i = previous[i]
    }
    return out
}

/** Whether [this], as read from YouTube, has [edits] in it. For some seconds after an edit it still answers with the old list. */
fun CollectionPage.has(edits: List<PlaylistEdit>): Boolean {
    // Doing them again changes nothing once they are done.
    val again = edited(edits)
    return again.title == title && again.own == own && again.description?.trim().orEmpty() == description?.trim().orEmpty() && again.tracks.map { it.setVideoId } == tracks.map { it.setVideoId }
}

/** [this] page after [edits], as YouTube will show it once it has them. */
fun CollectionPage.edited(edits: List<PlaylistEdit>): CollectionPage = edits.fold(this) { page, e ->
    when (e) {
        is PlaylistEdit.Remove -> page.copy(tracks = page.tracks.filterNot { it.setVideoId == e.setVideoId })
        is PlaylistEdit.Move -> {
            val row = page.tracks.firstOrNull { it.setVideoId == e.setVideoId }
            if (row == null) page else {
                val rest = page.tracks - row
                val at = rest.indexOfFirst { it.setVideoId == e.before }.takeIf { e.before != null && it >= 0 } ?: rest.size
                page.copy(tracks = rest.subList(0, at) + row + rest.subList(at, rest.size))
            }
        }
        is PlaylistEdit.Name -> page.copy(title = e.name)
        is PlaylistEdit.Description -> page.copy(description = e.text.ifBlank { null })
        is PlaylistEdit.SetPrivacy -> page.copy(own = page.own?.copy(privacy = e.privacy))
    }
}
