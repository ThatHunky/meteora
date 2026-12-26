package dev.thathunky.meteora.ytm

import dev.thathunky.meteora.ui.playlist.PlaylistDraft
import dev.thathunky.meteora.ui.playlist.moved
import kotlin.random.Random
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistEditsTest {
    private fun song(row: String, video: String = "v$row") = MusicItem.Song(video, "T $row", emptyList(), null, null, null, false, setVideoId = row)
    private fun page(rows: List<MusicItem.Song>) = CollectionPage("List", "", null, null, "PL1", rows, own = OwnPlaylist(Privacy.PRIVATE))
    private fun rows(s: String) = s.map { song(it.toString()) }

    @Test fun `nothing changed, nothing sent`() = assertEquals(emptyList<PlaylistEdit>(), trackEdits(rows("abcd"), rows("abcd")))

    @Test fun `one row moved is one move`() {
        assertEquals(listOf(PlaylistEdit.Move("d", "a")), trackEdits(rows("abcd"), rows("dabc")))
        assertEquals(listOf(PlaylistEdit.Move("a", null)), trackEdits(rows("abcd"), rows("bcda")))
    }

    @Test fun `the same song twice is told apart by its row`() {
        val before = listOf(song("1", "same"), song("2", "other"), song("3", "same"))
        assertEquals(listOf(PlaylistEdit.Remove("3", "same")), trackEdits(before, before.take(2)))
    }

    @Test fun `any change, carried out, gives what was asked for`() {
        val random = Random(7)
        repeat(500) {
            val before = List(random.nextInt(0, 30)) { i -> song("r$i", "v${i % 5}") }
            val after = before.filter { random.nextInt(4) > 0 }.let { if (random.nextBoolean()) it.shuffled(random) else it }
            assertEquals(after, page(before).edited(trackEdits(before, after)).tracks)
        }
    }

    @Test fun `a draft sends only what changed`() {
        val was = page(rows("abc")).copy(description = "Old")
        val d = PlaylistDraft(was)
        assertFalse(d.changed)
        assertTrue(d.edits().isEmpty())
        assertEquals(listOf(PlaylistEdit.Name("New"), PlaylistEdit.Description(""), PlaylistEdit.SetPrivacy(Privacy.PUBLIC)), d.copy(name = " New ", description = "", privacy = Privacy.PUBLIC).edits())
        assertEquals("bca", d.moved("a", "c").tracks.joinToString("") { it.setVideoId!! })
        assertEquals("cab", d.moved("c", "a").tracks.joinToString("") { it.setVideoId!! })
    }

    @Test fun `an old answer is told from one with the edits in`() {
        val was = page(rows("abcd"))
        val edits = listOf(PlaylistEdit.Name("New"), PlaylistEdit.SetPrivacy(Privacy.PUBLIC)) + trackEdits(rows("abcd"), rows("dba"))
        assertFalse(was.has(edits))
        assertTrue(was.edited(edits).has(edits))
        assertFalse(was.edited(edits.drop(1)).has(edits))
        assertFalse(was.edited(edits.dropLast(1)).has(edits))
        val words = listOf(PlaylistEdit.Description("Words"))
        assertFalse(was.has(words))
        assertTrue(was.edited(words).has(words))
        // An emptied description comes back as none.
        assertTrue(was.copy(description = null).has(listOf(PlaylistEdit.Description(""))))
    }

    @Test fun `own playlist, privacy and row ids are read`() {
        fun parse(header: String) = YtmParser.collection(Json.parseToJsonElement(
            """{"header":$header,"musicPlaylistShelfRenderer":{"contents":[{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"v","playlistSetVideoId":"S"},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"T"}]}}}]}}]}}""",
        ))
        val inner = """{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Mine"}]}}}"""
        val own = parse("""{"musicEditablePlaylistDetailHeaderRenderer":{"header":$inner,"editHeader":{"musicPlaylistEditHeaderRenderer":{"privacy":"UNLISTED"}}}}""")
        assertEquals("Mine", own.title)
        assertEquals(OwnPlaylist(Privacy.UNLISTED), own.own)
        assertEquals("S", own.tracks.single().setVideoId)
        assertNull(parse(inner).own)
    }

    @Test fun `places to save to`() {
        val o = YtmParser.playlistOptions(Json.parseToJsonElement(
            """{"contents":[{"addToPlaylistRenderer":{"playlists":[
            {"playlistAddToOptionRenderer":{"playlistId":"PL1","title":{"runs":[{"text":"One"}]},"shortBylineText":{"runs":[{"text":"4 tracks"}]}}},
            {"playlistAddToOptionRenderer":{"playlistId":"PL2","title":{"simpleText":"Two"}}}]}}]}""",
        ))
        assertEquals(listOf("One" to "4 tracks", "Two" to ""), o.map { it.title to it.subtitle })
    }
}
