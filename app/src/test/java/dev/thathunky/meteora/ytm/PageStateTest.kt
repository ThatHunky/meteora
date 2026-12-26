package dev.thathunky.meteora.ytm

import dev.thathunky.meteora.data.LibraryActions
import dev.thathunky.meteora.library.LibraryCollation
import dev.thathunky.meteora.library.LibrarySort
import dev.thathunky.meteora.ui.browse.ItemAction
import dev.thathunky.meteora.ui.browse.ItemMarks
import dev.thathunky.meteora.ui.browse.arranged
import dev.thathunky.meteora.ui.browse.itemActions
import dev.thathunky.meteora.ui.browse.marksOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** What pages and rows say about the account, and the menu built from it. */
class PageStateTest {
    private fun load(f: String) = Json.parseToJsonElement(requireNotNull(javaClass.getResource("/fixtures/ytm/$f")).readText())

    @Test fun `artist header - shuffle, radio, subscribe button, audience`() {
        val a = YtmParser.artist(load("artist.json"))
        assertTrue(a.shufflePlaylistId!!.startsWith("RDAO"))
        assertTrue(a.radioPlaylistId!!.startsWith("RDEM"))
        // Not the page's browse id.
        assertEquals("UCq19-LqvG35A-30oyAiPiqA", a.subscription!!.channelId)
        assertEquals(false, a.subscription!!.subscribed)
        assertTrue(a.audience!!.isNotBlank())
    }

    @Test fun `artist shelves - More keeps its params, and tabs of the channel offer none`() {
        val more = YtmParser.artist(load("artist.json")).shelves.mapNotNull { it.more }
        assertTrue(more.any { it.browseId.startsWith("MPAD") && it.params != null && it.playlistId == null })
        assertTrue(more.any { it.playlistId?.startsWith("OLAK") == true })
        assertTrue(more.none { it.browseId.startsWith("UC") })
    }

    @Test fun `album page - can be saved, names its artist, has a shelf below`() {
        val a = YtmParser.collection(load("album.json"))
        assertEquals(false, a.saved)
        assertEquals("Radiohead", a.artists.single().name)
        assertTrue(a.shelves.single().items.isNotEmpty())
        assertEquals(false, a.tracks.first().liked)
        // Signed out the toggle opens a sign-in dialog: it has no tokens.
        assertNull(a.tracks.first().library)
    }

    private fun row(icon: String) = Json.parseToJsonElement(
        """{"playlistItemData":{"videoId":"v"},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"T"}]}}}],
        "menu":{"menuRenderer":{"items":[{"toggleMenuServiceItemRenderer":{"defaultIcon":{"iconType":"$icon"},
        "defaultServiceEndpoint":{"feedbackEndpoint":{"feedbackToken":"NOW"}},"toggledServiceEndpoint":{"feedbackEndpoint":{"feedbackToken":"THEN"}}}}],
        "topLevelButtons":[{"likeButtonRenderer":{"likeStatus":"LIKE"}}]}}}""",
    ) as JsonObject

    @Test fun `a signed-in row - liked, and which token does what`() {
        val free = YtmParser.responsiveItem(row("BOOKMARK_BORDER")) as MusicItem.Song
        assertEquals(true, free.liked)
        assertEquals(LibraryToggle(false, "NOW", "THEN"), free.library)
        assertEquals(LibraryToggle(true, "THEN", "NOW"), (YtmParser.responsiveItem(row("BOOKMARK")) as MusicItem.Song).library)
    }

    @Test fun `the menu follows the page, then what was changed here`() {
        val album = MusicItem.Album("MPREb_x", "A", "", null, "OLAKx", listOf(ArtistRef("B", "UCb")), saved = false)
        val before = itemActions(album, marks = marksOf(album, emptyMap()))
        assertTrue(ItemAction.Save in before && ItemAction.GoToArtist in before)
        val after = itemActions(album, marks = marksOf(album, mapOf(LibraryActions.savedKey("OLAKx") to true)))
        assertTrue(ItemAction.Unsave in after && ItemAction.Save !in after)
        // Your own playlist has no toggle, whatever was changed.
        val own = MusicItem.Playlist("VLPLx", "P", "", null, "PLx")
        assertEquals(ItemMarks(), marksOf(own, mapOf(LibraryActions.savedKey("PLx") to true)))
    }

    @Test fun `songs in an artist's search card take the card's artist`() {
        fun row(id: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"T"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":" • "},{"text":"4:51"}]}}}]}}"""
        val r = YtmParser.search(Json.parseToJsonElement(
            """{"a":{"musicCardShelfRenderer":{"title":{"runs":[{"text":"Band","navigationEndpoint":{"browseEndpoint":{"browseId":"UCb",
            "browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}]},
            "contents":[${row("in")}]}},"b":[${row("out")}]}""",
        ))
        assertEquals(listOf(ArtistRef("Band", "UCb")), (r.items[0] as MusicItem.Song).artists)
        assertTrue((r.items[1] as MusicItem.Song).artists.isEmpty())
    }

    @Test fun `find and sort in a playlist`() {
        fun s(id: String, title: String, artist: String) = MusicItem.Song(id, title, listOf(ArtistRef(artist, null)), null, null, null, false)
        val list = listOf(s("1", "Zebra", "Cat"), s("2", "Apple", "Dog"), s("3", "Mango", "Catfish"))
        val c = LibraryCollation(Locale.ENGLISH)
        assertEquals(list, arranged(list, LibrarySort.Default, null, c))
        assertEquals(listOf("1", "3"), arranged(list, LibrarySort.Default, " cat ", c).map { it.videoId })
        assertEquals(listOf("3", "1"), arranged(list, LibrarySort.Title, "cat", c).map { it.videoId })
    }
}
