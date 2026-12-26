package dev.thathunky.meteora.ytm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Lists longer than one page. The JSON is cut down by hand from the shapes probed on 2026-12-26 (docs/bugfix-plan.md). */
class PagingTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun HttpRequestData.bodyText() = (body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    private fun client(vararg answers: String?) = YtmClient(
        HttpClient(MockEngine { req ->
            if (req.method == HttpMethod.Get) return@MockEngine respond("", HttpStatusCode.OK)
            requests += req
            val text = answers[requests.size - 1]
            respond(text ?: "{}", if (text == null) HttpStatusCode.InternalServerError else HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = false },
    )

    private fun parse(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun row(id: String, artist: String? = "Band") =
        """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[""" +
            """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"T $id"}]}}},""" +
            """{"musicResponsiveListItemFlexColumnRenderer":{"text":${artist?.let { """{"runs":[{"text":"$it"}]}""" } ?: "{}"}}},""" +
            """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"38M plays"}]}}}]}}"""

    private fun next(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""

    private fun page(rows: String, shelfExtra: String = "", title: String = "List") =
        """{"header":{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"$title"}]}}},"sectionListRenderer":{""" +
            """"contents":[{"musicPlaylistShelfRenderer":{"contents":[$rows]$shelfExtra}}],""" +
            """"continuations":[{"nextContinuationData":{"continuation":"RELATED_PLAYLISTS"}}]}}"""

    private fun more(rows: String) = """{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[$rows]}}]}"""

    @Test fun `every page is read, in order`() = runTest {
        val c = client(page(row("a") + "," + next("P2")), more(row("b") + "," + next("P3")), more(row("c")))
        val sizes = mutableListOf<Int>()
        val all = c.whole(c.playlist("PLx")) { sizes += it.tracks.size }
        assertEquals(listOf("a", "b", "c"), all.tracks.map { it.videoId })
        assertNull(all.next)
        assertEquals(listOf(2, 3), sizes)
        assertTrue(requests[1].bodyText().contains("\"continuation\":\"P2\""))
        assertFalse(requests[1].bodyText().contains("browseId"))
    }

    @Test fun `liked songs are asked for newest first`() = runTest {
        val c = client(page(row("new") + "," + next("P2")), more(row("old")))
        assertEquals(listOf("new", "old"), c.whole(c.likedSongs()).tracks.map { it.videoId })
        assertTrue(requests[0].bodyText().contains("\"browseId\":\"VLLM\""))
        assertTrue(requests[0].bodyText().contains("\"params\":\"${YtmClient.NEWEST_FIRST_PARAMS}\""))
    }

    @Test fun `a new like shows before the whole list is read again`() {
        fun list(vararg ids: String, next: String? = null) = YtmParser.collection(parse(page(ids.joinToString(",") { row(it) } + (next?.let { "," + next(it) } ?: ""))))
        fun CollectionPage.ids() = tracks.map { it.videoId }
        val shown = list("c", "b", "a", "z", "y")
        assertEquals(listOf("new", "c", "b", "a", "z", "y"), shown.withNewStart(list("new", "c", "b", next = "P2")).ids())
        // "c" was unliked: it does not come back further down.
        assertEquals(listOf("b", "a", "z", "y"), shown.withNewStart(list("b", "a", next = "P2")).ids())
        // Nothing in common, or the first page is the whole list.
        assertEquals(listOf("n", "c", "b", "a", "z", "y"), shown.withNewStart(list("n", next = "P2")).ids())
        assertEquals(listOf("b"), shown.withNewStart(list("b")).ids())
    }

    @Test fun `the subscriber number follows this account's own change`() {
        val s = Subscription("UC1", subscribed = false, count = "81")
        assertEquals("82", s.countNow(true))
        assertEquals("81", s.countNow(false))
        assertEquals("81", s.copy(subscribed = true, count = "82").countNow(false))
        assertEquals("0", s.copy(subscribed = true, count = "0").countNow(false))
        // Shortened: one more or less does not show.
        assertEquals("5.48M", s.copy(count = "5.48M").countNow(true))
        assertNull(s.copy(count = null).countNow(true))
    }

    @Test fun `the section list's token leads to related playlists, not to tracks`() {
        assertNull(YtmParser.collection(parse(page(row("a")))).next)
    }

    @Test fun `the older token goes in the URL`() = runTest {
        val old = ""","continuations":[{"nextContinuationData":{"continuation":"A+/="}}]"""
        val c = client(page(row("a"), old), """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("b")}]}}}""")
        assertEquals(listOf("a", "b"), c.whole(c.playlist("LM")).tracks.map { it.videoId })
        assertEquals("A+/=", requests[1].url.parameters["ctoken"])
        assertEquals("A+/=", requests[1].url.parameters["continuation"])
        assertEquals("next", requests[1].url.parameters["type"])
    }

    @Test fun `the same token twice ends the list`() = runTest {
        val c = client(page(row("a") + "," + next("P2")), more(row("b") + "," + next("P2")))
        val all = c.whole(c.playlist("PLx"))
        assertEquals(2, all.tracks.size)
        assertNull(all.next)
        assertEquals(2, requests.size)
    }

    @Test fun `a failing page throws, and what was read can be continued`() = runTest {
        val c = client(page(row("a") + "," + next("P2")), more(row("b") + "," + next("P3")), null, more(row("c")))
        var got: CollectionPage? = null
        try {
            c.whole(c.playlist("PLx")) { got = it }
            fail("must not pass a part off as the whole list")
        } catch (e: YtmException) {
            assertEquals(500, e.status)
        }
        assertEquals("P3", got!!.next!!.value)
        assertEquals(listOf("a", "b", "c"), c.whole(got!!).tracks.map { it.videoId })
    }

    @Test fun `your own playlist - nested title, suggestions left out`() {
        val root = parse(
            """{"header":{"musicEditablePlaylistDetailHeaderRenderer":{"header":{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Mine"}]}}}}},""" +
                """"contents":[{"musicPlaylistShelfRenderer":{"contents":[${row("a")}]}},{"musicShelfRenderer":{"contents":[${row("suggested")}]}}]}""",
        )
        val p = YtmParser.collection(root)
        assertEquals("Mine", p.title)
        assertEquals(listOf("a"), p.tracks.map { it.videoId })
    }

    @Test fun `library playlists go on past the first grid`() = runTest {
        fun card(id: String) = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$id"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VL$id",""" +
            """"browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}"""
        val c = client(
            """{"gridRenderer":{"items":[${card("one")}],"continuations":[{"nextContinuationData":{"continuation":"G2"}}]}}""",
            """{"continuationContents":{"gridContinuation":{"items":[${card("two")}]}}}""",
        )
        assertEquals(listOf("one", "two"), c.libraryPlaylists().map { it.title })
        assertEquals(2, requests.size)
    }

    @Test fun `a whole queue is read, a radio is not followed`() = runTest {
        fun queue(id: String, token: String?) = """{"playlistPanelRenderer":{"contents":[{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"runs":[{"text":"$id"}]}}}]""" +
            (token?.let { ""","continuations":[{"nextContinuationData":{"continuation":"$it"}}]""" } ?: "") + "}}"
        val c = client(queue("a", "Q2"), queue("b", null), queue("r", "MORE"))
        assertEquals(listOf("a", "b"), c.wholeQueue("PLx").songs.map { it.videoId })
        assertEquals(listOf("r"), c.wholeQueue("RDAMVMx").songs.map { it.videoId })
        assertEquals(3, requests.size)
        assertFalse(isEndless("RDCLAK5uy_x"))
        assertTrue(isEndless("VLRDTMAK5uy_x"))
    }

    @Test fun `an album's tracks take the album's artist, never the play count`() {
        val a = YtmParser.collection(parse(requireNotNull(javaClass.getResource("/fixtures/ytm/album.json")).readText()))
        assertEquals(setOf(listOf(ArtistRef("Radiohead", "UCr_iyUANcn9OX_yy9piYoLw"))), a.tracks.map { it.artists }.toSet())
    }

    @Test fun `an unlinked artist in the artist column still counts`() {
        assertEquals("Band", YtmParser.collection(parse(page(row("a")))).tracks.single().artists.single().name)
        assertTrue(YtmParser.collection(parse(page(row("a", artist = null)))).tracks.single().artists.isEmpty())
    }
}
