package dev.thathunky.meteora.data

import dev.thathunky.meteora.data.PlaylistActions.Event
import dev.thathunky.meteora.data.PlaylistActions.Outcome
import dev.thathunky.meteora.ytm.PlaylistEdit
import dev.thathunky.meteora.ytm.PlaylistSource
import dev.thathunky.meteora.ytm.Privacy
import dev.thathunky.meteora.ytm.YtmAuthProvider
import dev.thathunky.meteora.ytm.YtmClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistActionsTest {
    private val sent = mutableListOf<Pair<String, String>>()
    private lateinit var library: LibraryActions
    private val taken = """{"status":"STATUS_SUCCEEDED"}"""
    private val song = PlaylistSource.Songs(listOf("v1"), "Song")

    private fun CoroutineScope.actions(vararg answers: String, signedIn: Boolean = true, status: HttpStatusCode = HttpStatusCode.OK): PlaylistActions {
        val auth = YtmAuthProvider { if (signedIn) mapOf("Cookie" to "SID=test") else null }
        val ytm = YtmClient(HttpClient(MockEngine { req ->
            if (req.method == HttpMethod.Get) return@MockEngine respond("")
            sent += req.url.encodedPath.substringAfter("/v1/") to (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString().substringAfter("}},")
            respond(answers.getOrElse(sent.size - 1) { answers.last() }, status)
        }) { expectSuccess = false }, auth)
        library = LibraryActions(ytm, auth, this)
        return PlaylistActions(ytm, auth, library, this)
    }

    @Test fun `each change asks for the right thing`() = runBlocking {
        val a = actions("""{"status":"STATUS_SUCCEEDED","playlistId":"PLnew"}""")
        val results = listOf(
            a.create("Mine", Privacy.PRIVATE, song),
            a.create("Copy", Privacy.PUBLIC, PlaylistSource.Collection("VLPLx", "X")),
            a.create("Empty", Privacy.UNLISTED, PlaylistSource.None),
            a.add("PL1", PlaylistSource.Songs(listOf("v1", "v2"), "Queue")),
            a.add("PL1", song, anyway = true),
            a.add("PL1", PlaylistSource.Collection("OLAKx", "Album")),
            a.edit(
                "VLPL1",
                listOf(
                    PlaylistEdit.Remove("S1", "v1"), PlaylistEdit.Move("S2", "S3"), PlaylistEdit.Move("S4", null),
                    PlaylistEdit.Name("N"), PlaylistEdit.Description("D"), PlaylistEdit.SetPrivacy(Privacy.PUBLIC),
                ),
            ),
            a.delete("VLPL1"),
        )
        assertTrue(results.toString(), results.all { it == Outcome.Done })
        val edit = "browse/edit_playlist"
        assertEquals(
            listOf(
                "playlist/create" to """"title":"Mine","privacyStatus":"PRIVATE","videoIds":["v1"]}""",
                "playlist/create" to """"title":"Copy","privacyStatus":"PUBLIC","sourcePlaylistId":"PLx"}""",
                "playlist/create" to """"title":"Empty","privacyStatus":"UNLISTED"}""",
                edit to """"playlistId":"PL1","actions":[{"action":"ACTION_ADD_VIDEO","addedVideoId":"v1"},{"action":"ACTION_ADD_VIDEO","addedVideoId":"v2"}]}""",
                edit to """"playlistId":"PL1","actions":[{"action":"ACTION_ADD_VIDEO","addedVideoId":"v1","dedupeOption":"DEDUPE_OPTION_SKIP"}]}""",
                edit to """"playlistId":"PL1","actions":[{"action":"ACTION_ADD_PLAYLIST","addedFullListId":"OLAKx"}]}""",
                edit to """"playlistId":"PL1","actions":[{"action":"ACTION_REMOVE_VIDEO","setVideoId":"S1","removedVideoId":"v1"},""" +
                    """{"action":"ACTION_MOVE_VIDEO_BEFORE","setVideoId":"S2","movedSetVideoIdSuccessor":"S3"},{"action":"ACTION_MOVE_VIDEO_BEFORE","setVideoId":"S4"},""" +
                    """{"action":"ACTION_SET_PLAYLIST_NAME","playlistName":"N"},{"action":"ACTION_SET_PLAYLIST_DESCRIPTION","playlistDescription":"D"},""" +
                    """{"action":"ACTION_SET_PLAYLIST_PRIVACY","playlistPrivacy":"PUBLIC"}]}""",
                "playlist/delete" to """"playlistId":"PL1"}""",
            ),
            sent,
        )
        assertEquals(results.size, library.version)
    }

    @Test fun `not taken asks first, then is a refusal`() = runBlocking {
        val a = actions("""{"status":"STATUS_FAILED"}""")
        assertEquals(Outcome.Duplicate, a.add("PL1", song))
        assertEquals(Outcome.Refused, a.add("PL1", song, anyway = true))
        assertEquals(Outcome.Refused, a.edit("PL1", listOf(PlaylistEdit.Name("N"))))
        assertEquals(Outcome.Refused, a.create("N", Privacy.PRIVATE, song))
        assertEquals(0, library.version)
    }

    @Test fun `an error is a refusal, not a duplicate`() = runBlocking {
        assertEquals(Outcome.Refused, actions("{}", status = HttpStatusCode.Forbidden).add("PL1", song))
    }

    @Test fun `signed out sends nothing`() = runBlocking {
        val a = actions(taken, signedIn = false)
        assertEquals(Outcome.SignedOut, a.add("PL1", song))
        assertEquals(Outcome.SignedOut, a.delete("PL1"))
        assertTrue(sent.isEmpty())
    }

    @Test fun `no edits, no request`() = runBlocking {
        assertEquals(Outcome.Done, actions(taken).edit("PL1", emptyList()))
        assertTrue(sent.isEmpty())
    }

    @Test fun `open pages hear of it`() = runBlocking {
        val a = actions(taken)
        val event = async { a.events.first() }
        yield()
        a.edit("VLPL1", listOf(PlaylistEdit.Name("N")))
        assertEquals(Event.Edited("PL1", listOf(PlaylistEdit.Name("N"))), event.await())
    }

    @Test fun `liked songs are not offered`() = runBlocking {
        fun option(id: String) = """{"playlistAddToOptionRenderer":{"playlistId":"$id","title":{"simpleText":"T"}}}"""
        assertEquals(listOf("PL1"), actions("[${option("LM")},${option("PL1")}]".let { """{"playlists":$it}""" }).options(song).map { it.playlistId })
    }

    @Test fun `without an answer the library's own playlists are offered`() = runBlocking {
        fun card(id: String, title: String, menu: String = "{}") = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$title"}]},"menu":$menu,
            "navigationEndpoint":{"browseEndpoint":{"browseId":"VL$id"}}}}"""
        val saved = """{"menuRenderer":{"items":[{"toggleMenuServiceItemRenderer":{"defaultIcon":{"iconType":"BOOKMARK"}}}]}}"""
        val a = actions("{}", """{"gridRenderer":{"items":[${card("LM", "Liked")},${card("PL1", "Mine")},${card("PL2", "Theirs", saved)}]}}""")
        assertEquals(listOf("PL1"), a.options(song).map { it.playlistId })
    }
}
