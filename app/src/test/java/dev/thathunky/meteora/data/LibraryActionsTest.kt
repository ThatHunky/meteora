package dev.thathunky.meteora.data

import dev.thathunky.meteora.ytm.LibraryToggle
import dev.thathunky.meteora.ytm.YtmAuthProvider
import dev.thathunky.meteora.ytm.YtmClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryActionsTest {
    private val sent = mutableListOf<Pair<String, String>>()

    private fun CoroutineScope.actions(signedIn: Boolean = true, gate: CompletableDeferred<Unit>? = null, status: HttpStatusCode = HttpStatusCode.OK): LibraryActions {
        val auth = YtmAuthProvider { if (signedIn) mapOf("Cookie" to "SID=test") else null }
        val ytm = YtmClient(HttpClient(MockEngine { req ->
            if (req.method == HttpMethod.Get) return@MockEngine respond("")
            gate?.await()
            sent += req.url.encodedPath.substringAfter("/v1/") to (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString().substringAfter("}},")
            respond("""{"feedbackResponses":[{"isProcessed":true}]}""", status)
        }) { expectSuccess = false }, auth)
        return LibraryActions(ytm, auth, this)
    }

    private suspend fun LibraryActions.settle(version: Int) = withTimeout(5_000) { while (this@settle.version < version) yield() }

    @Test fun `each change asks for the right thing`() = runBlocking {
        val a = actions()
        a.setSaved("VLPLx", true); a.settle(1)
        a.setSaved("OLAKx", false); a.settle(2)
        a.setSubscribed("UCx", true); a.settle(3)
        a.setSubscribed("UCx", false); a.settle(4)
        a.setInLibrary("v", LibraryToggle(false, "ADD", "REMOVE"), true); a.settle(5)
        assertEquals(
            listOf(
                "like/like" to """"target":{"playlistId":"PLx"}}""",
                "like/removelike" to """"target":{"playlistId":"OLAKx"}}""",
                "subscription/subscribe" to """"channelIds":["UCx"]}""",
                "subscription/unsubscribe" to """"channelIds":["UCx"]}""",
                "feedback" to """"feedbackTokens":["ADD"]}""",
            ),
            sent,
        )
    }

    @Test fun `shown at once, taken back when refused`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val a = actions(gate = gate, status = HttpStatusCode.Forbidden)
        val failure = async { a.failed.first() }
        yield()
        a.setSaved("PLx", true)
        assertEquals(true, a.changed.value["p:PLx"])
        gate.complete(Unit)
        assertEquals(LibraryActions.Failure.Refused, withTimeout(5_000) { failure.await() })
        assertEquals(false, a.changed.value["p:PLx"])
        assertEquals(0, a.version)
    }

    @Test fun `quick taps end on the last one`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val a = actions(gate = gate)
        a.setSubscribed("UCx", true)
        yield()
        a.setSubscribed("UCx", false)
        gate.complete(Unit)
        a.settle(2)
        assertEquals("subscription/unsubscribe", sent.last().first)
        assertEquals(false, a.changed.value["c:UCx"])
    }

    @Test fun `signed out sends nothing and says so`() = runBlocking {
        val a = actions(signedIn = false)
        val failure = async { a.failed.first() }
        yield()
        a.setLiked("v", true)
        assertEquals(LibraryActions.Failure.SignedOut, withTimeout(5_000) { failure.await() })
        assertTrue(sent.isEmpty())
        assertEquals(false, a.changed.value["l:v"])
    }

    @Test fun `tokens are not printed`() {
        assertFalse(LibraryToggle(true, "ADD", "REMOVE").toString().contains("ADD"))
    }
}
