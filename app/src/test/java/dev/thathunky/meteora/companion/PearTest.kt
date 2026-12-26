package dev.thathunky.meteora.companion

import dev.thathunky.meteora.companion.pear.PearClient
import dev.thathunky.meteora.companion.pear.PearList
import dev.thathunky.meteora.companion.pear.PearMessage
import dev.thathunky.meteora.companion.pear.PearSession
import dev.thathunky.meteora.companion.pear.PearSong
import dev.thathunky.meteora.companion.pear.PearState
import dev.thathunky.meteora.companion.pear.PearVolume
import dev.thathunky.meteora.domain.LikeStatus
import dev.thathunky.meteora.domain.TrackState
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shapes and the odd behaviour are those of pear-desktop 3.12.1 (docs/pear-desktop-plan.md). */
class PearTest {

    private val ep = Endpoint("192.168.1.2", PearClient.DEFAULT_PORT)

    private fun item(id: String, selected: Boolean = false) =
        """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"runs":[{"text":"T $id"}]},"selected":$selected,
           "longBylineText":{"runs":[{"text":"Someone"}]},"lengthText":{"runs":[{"text":"3:00"}]}}}"""

    /** The fake HTTP engine runs on real threads, so real time is waited for instead of a test clock. */
    private suspend fun CoroutineScope.settle() {
        val all = this.coroutineContext.job
        withTimeout(20_000) { while (true) { all.children.toList().ifEmpty { return@withTimeout }.forEach { it.join() } } }
    }

    /** Keeps a queue like the player: takes quick adds out of order and drops unknown ids. */
    private inner class FakePlayer {
        val queue = ArrayList<String>()
        var selected = -1
        val calls = ArrayList<String>()
        val bodies = ArrayList<JsonObject>()
        private var adds = 0

        val client = PearClient(
            CompanionClient.defaultHttpClient(MockEngine { req ->
                val path = req.url.encodedPath.removePrefix("/api/v1/")
                val text = (req.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                val body = if (text.isBlank()) JsonObject(emptyMap()) else CompanionJson.parseToJsonElement(text).jsonObject
                calls += "${req.method.value} $path"
                bodies += body
                val at = path.substringAfter("queue/", "").toIntOrNull()
                when {
                    path == "queue" && req.method == HttpMethod.Get ->
                        return@MockEngine respond("""{"items":[${queue.mapIndexed { i, id -> item(id, i == selected) }.joinToString(",")}]}""")
                    path == "repeat-mode" -> return@MockEngine respond("""{"mode":"ONE"}""")
                    path == "shuffle" && req.method == HttpMethod.Get -> return@MockEngine respond("""{"state":true}""")
                    path == "like-state" -> return@MockEngine respond("""{"state":"LIKE"}""")
                    path == "queue" && req.method == HttpMethod.Post -> {
                        val id = body["videoId"]!!.jsonPrimitive.content
                        // Every third one overtakes the one before it.
                        if (id != "gone") queue.add(if (++adds % 3 == 0 && queue.size > 1) queue.size - 1 else queue.size, id)
                    }
                    path == "queue" && req.method == HttpMethod.Patch -> selected = body["index"]!!.jsonPrimitive.int
                    path == "queue" && req.method == HttpMethod.Delete -> { queue.clear(); selected = -1 }
                    at != null && req.method == HttpMethod.Patch -> {
                        val playing = selected.takeIf { it >= 0 }?.let { queue[it] }
                        queue.add(body["toIndex"]!!.jsonPrimitive.int, queue.removeAt(at))
                        selected = queue.indexOf(playing)
                    }
                    at != null && req.method == HttpMethod.Delete -> queue.removeAt(at)
                }
                respond("", HttpStatusCode.NoContent)
            }),
            OkHttpClient(),
        )
    }

    @Test fun `the volume read back is the slider's place`() {
        // Measured: slider to reported.
        for ((slider, reported) in listOf(0 to 0, 10 to 2, 35 to 11, 50 to 20, 75 to 47, 90 to 74, 100 to 100)) {
            assertEquals(slider, PearVolume.slider(reported.toDouble(), last = slider))
            assertTrue("$slider", kotlin.math.abs(PearVolume.slider(reported.toDouble(), last = 60) - slider) <= 3)
        }
    }

    @Test fun `with Precise Volume the reported loudness is the number`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer()
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> error("no list") }, { 0 }, { throw it }, preciseVolume = true)
        fun wheel(v: Int) = s.onMessage(PearMessage("VOLUME_CHANGED", volume = v.toDouble(), muted = false))
        for (v in listOf(39, 40, 1, 0, 100, 58)) { wheel(v); assertEquals(v, s.state.value.volume) }
        // Louder on the phone is louder on the PC: 44 sent as it is would have come out as 16.
        wheel(39)
        s.send(Command.VolumeUp)
        val sent = pc.bodies.last()["volume"]!!.jsonPrimitive.int
        assertEquals(44.0, PearVolume.loudness(sent), 1.5)
        assertEquals(44.0, s.state.value.volume.toDouble(), 1.5)
        for (v in 0..100) {
            s.send(Command.SetVolume(v))
            assertEquals(v.toDouble(), s.state.value.volume.toDouble(), 1.5)
        }
    }

    @Test fun `socket messages`() {
        fun parse(s: String) = CompanionJson.decodeFromString<PearMessage>(s)
        var s = PearState().with(parse("""{"type":"PLAYER_INFO","song":{"videoId":"a","title":"A","artist":"X","songDuration":213,"album":null,"isPaused":false,"elapsedSeconds":36},"isPlaying":true,"muted":false,"position":36,"volume":20,"repeat":"ALL","shuffle":false}"""), 1_000)
        assertEquals("a", s.song?.videoId)
        assertEquals(RepeatMode.All, s.repeat)
        assertEquals(50, s.volume)
        s = s.copy(like = LikeStatus.Like).with(parse("""{"type":"POSITION_CHANGED","position":60.010667}"""), 2_000)
        assertEquals(60.0, s.position, 0.1)
        assertEquals(LikeStatus.Like, s.like)
        s = s.with(parse("""{"type":"PLAYER_STATE_CHANGED","isPlaying":false,"position":61}"""), 3_000)
        assertEquals(TrackState.Paused, s.toDomain().trackState)
        s = s.with(parse("""{"type":"VIDEO_CHANGED","song":{"videoId":"b","isPaused":false},"position":0}"""), 4_000)
        assertEquals("b" to LikeStatus.Unknown, s.song?.videoId to s.like)
        assertEquals(TrackState.Playing, s.toDomain().trackState)
        assertNull(PearState().with(parse("""{"type":"PLAYER_INFO","isPlaying":false,"position":0,"volume":100}"""), 0).toDomain().track)
    }

    @Test fun `a song that is in the queue twice keeps both places`() {
        val s = PearState(song = PearSong("a")).withQueue(CompanionJson.parseToJsonElement("""{"items":[${item("a")},${item("b")},${item("a", true)}]}"""))
        val d = s.toDomain()
        assertEquals(listOf("a", "b", "a"), d.queue.map { it.videoId })
        assertEquals(2, d.selectedIndex)
        assertEquals("T a", d.track?.title)
    }

    @Test fun `a list is played from its start song and ends up in order`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer().apply { queue += listOf("old1", "old2"); selected = 0 }
        val list = listOf("1", "2", "3", "4", "5", "6", "7")
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> PearList(list, 2) }, { 0 }, { throw it })
        s.send(Command.ChangeVideo("3", "PL"))
        work.settle()
        assertEquals(list, pc.queue)
        assertEquals("3", pc.queue[pc.selected])
        assertEquals("PL", s.state.value.playlistId)
        assertTrue(pc.calls.indexOf("PATCH queue") > pc.calls.indexOf("POST queue"))
    }

    @Test fun `play next puts the song after the current one`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer().apply { queue += listOf("a", "b", "c"); selected = 0 }
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> error("no list") }, { 0 }, { throw it })
        s.send(Command.QueueAdd(videoId = "n", index = 1))
        work.settle()
        assertEquals(listOf("a", "n", "b", "c"), pc.queue)
    }

    @Test fun `shuffle moves only the songs to come`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val all = (1..9).map { "$it" }
        val pc = FakePlayer().apply { queue += all; selected = 2 }
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> error("no list") }, { 0 }, { throw it }, Random(7))
        s.send(Command.ToggleShuffle)
        work.settle()
        assertEquals(all.take(3), pc.queue.take(3))
        assertEquals(all.toSet(), pc.queue.toSet())
        assertTrue(pc.queue != all)
        assertTrue(s.state.value.shuffle)
    }

    @Test fun `a song the PC does not take is an error, not a silent queue`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer()
        val errors = ArrayList<Throwable>()
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> PearList(listOf("gone"), 0) }, { 0 }, { errors += it })
        s.send(Command.ChangeVideo("gone"))
        work.settle()
        assertEquals(1, errors.size)
    }

    @Test fun `repeat is a number of presses, and mute only when it would change`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer()
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> error("no list") }, { 0 }, { throw it })
        s.onMessage(PearMessage("REPEAT_CHANGED", repeat = "ONE"))
        s.send(Command.SetRepeat(RepeatMode.All))
        assertEquals(2, pc.bodies.last()["iteration"]!!.jsonPrimitive.int)
        s.send(Command.Unmute)
        assertEquals(1, pc.calls.size)
    }

    @Test fun `what the first message gets wrong or leaves out is asked for`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val pc = FakePlayer().apply { queue += listOf("a", "b"); selected = 1 }
        val s = PearSession(pc.client, ep, "t", work, { _, _ -> error("no list") }, { 0 }, { throw it })
        s.onMessage(PearMessage("PLAYER_INFO", song = PearSong("b"), isPlaying = false, position = 0.0, volume = 100.0, muted = false, repeat = "NONE", shuffle = false))
        work.settle()
        val d = s.state.value.toDomain()
        assertEquals(RepeatMode.One, d.repeat)
        assertTrue(d.shuffle)
        assertEquals(LikeStatus.Like, d.track?.like)
        assertEquals(1, d.selectedIndex)
    }

    @Test fun `a denied pairing is a denial`() = runBlocking<Unit> {
        val work = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val c = PearClient(CompanionClient.defaultHttpClient(MockEngine { respond("", HttpStatusCode.Forbidden) }), OkHttpClient())
        val e = runCatching { c.requestToken(ep, "id") }.exceptionOrNull() as CompanionException
        assertTrue(e.isAuthorizationDenied)
    }
}
