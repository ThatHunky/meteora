package dev.thathunky.meteora.companion.pear

import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.companion.Endpoint
import dev.thathunky.meteora.companion.RepeatMode
import dev.thathunky.meteora.domain.LikeStatus
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The songs of a list and which one to start with. */
data class PearList(val videoIds: List<String>, val start: Int)

/**
 * One connection to pear-desktop: keeps [state] and carries out commands. The player cannot be
 * told to play a list, so the queue is filled song by song (docs/pear-desktop-plan.md).
 */
class PearSession(
    private val client: PearClient,
    private val endpoint: Endpoint,
    private val token: String,
    /** Ends with the connection. */
    private val scope: CoroutineScope,
    /** What YouTube Music would queue for a video and/or list. */
    private val songsOf: suspend (videoId: String?, playlistId: String?) -> PearList,
    private val now: () -> Long,
    private val onError: (Throwable) -> Unit,
    private val random: Random = Random.Default,
    preciseVolume: Boolean = false,
) {
    private val _state = MutableStateFlow(PearState(preciseVolume = preciseVolume))
    val state: StateFlow<PearState> = _state.asStateFlow()

    /** Filling or reordering the queue; anything new to play replaces it. */
    private val filling = ArrayList<Job>()
    private var refreshing: Job? = null

    fun onMessage(m: PearMessage) {
        val before = _state.value.song?.videoId
        _state.update { it.with(m, now()) }
        // Neither the queue nor the like status is ever reported: ask when the track changes.
        // After the player starts, its first message has repeat and shuffle off whatever they are.
        if (m.type == "PLAYER_INFO") work {
            val repeat = client.repeat(endpoint, token)
            val shuffle = client.shuffled(endpoint, token)
            _state.update { it.with(PearMessage(repeat = repeat, shuffle = shuffle), now()) }
        }
        if (m.type == "PLAYER_INFO" || (m.type == "VIDEO_CHANGED" && m.song?.videoId != before)) refreshSoon(0)
    }

    suspend fun send(command: Command) {
        val s = _state.value
        when (command) {
            Command.PlayPause -> post("toggle-play")
            Command.Play -> post("play")
            Command.Pause -> post("pause")
            Command.Next -> post("next")
            Command.Previous -> post("previous")
            Command.VolumeUp -> setVolume(s.volume + VOLUME_STEP)
            Command.VolumeDown -> setVolume(s.volume - VOLUME_STEP)
            is Command.SetVolume -> setVolume(command.volume)
            Command.Mute -> if (!s.muted) post("toggle-mute")
            Command.Unmute -> if (s.muted) post("toggle-mute")
            Command.ToggleLike -> { post("like"); refreshSoon(700) }
            Command.ToggleDislike -> { post("dislike"); refreshSoon(700) }
            is Command.SeekTo -> client.post(endpoint, token, "seek-to", buildJsonObject { put("seconds", command.seconds) })
            is Command.SetRepeat -> {
                val presses = (command.mode.wire - s.repeat.wire).mod(REPEAT_MODES)
                if (command.mode != RepeatMode.Unknown && presses > 0) {
                    client.post(endpoint, token, "switch-repeat", buildJsonObject { put("iteration", presses) })
                }
            }
            Command.ToggleShuffle -> {
                post("shuffle")
                _state.update { it.copy(shuffle = !s.shuffle) }
                if (!s.shuffle) {
                    fill { shuffleComing() }
                }
            }
            is Command.PlayQueueIndex -> client.jump(endpoint, token, command.index)
            is Command.QueueRemove -> { client.remove(endpoint, token, command.index); refreshSoon(300) }
            is Command.QueueMove -> { client.move(endpoint, token, command.fromIndex, command.toIndex); refreshSoon(300) }
            is Command.QueueAdd -> {
                fill { add(command) }
            }
            is Command.ChangeVideo -> {
                filling.forEach { it.cancel() }
                fill { play(command.videoId, command.playlistId) }
            }
        }
    }

    private suspend fun post(path: String) = client.post(endpoint, token, path)

    private suspend fun setVolume(volume: Int) {
        val precise = _state.value.preciseVolume
        // The player takes the slider's place either way.
        val slider = volume.coerceIn(0, 100).let { if (precise) PearVolume.slider(it.toDouble()) else it }
        // Before asking: the answer over the socket is coarse and is read against this value.
        _state.update { it.copy(volume = if (precise) PearVolume.loudness(slider).roundToInt() else slider) }
        client.post(endpoint, token, "volume", buildJsonObject { put("volume", slider) })
    }

    private suspend fun play(videoId: String?, playlistId: String?) {
        val list = songsOf(videoId, playlistId)
        val first = list.videoIds.getOrNull(list.start) ?: error("Nothing to play")
        client.clear(endpoint, token)
        client.add(endpoint, token, first, next = false)
        // What was playing goes on until the jump; a jump before the song is there does nothing.
        var tries = 0
        while (readQueue().none { it.videoId == first }) {
            if (++tries >= MAX_TRIES) error("The PC did not take the song")
            delay(ADD_GAP_MS)
        }
        client.jump(endpoint, token, 0)
        _state.update { it.copy(playlistId = playlistId) }
        for (id in list.videoIds.filterIndexed { i, _ -> i != list.start }) {
            client.add(endpoint, token, id, next = false)
            delay(ADD_GAP_MS)
        }
        delay(SETTLE_MS)
        arrange(list.videoIds)
        refresh()
    }

    private suspend fun add(command: Command.QueueAdd) {
        val list = command.playlistId?.let { songsOf(null, it).videoIds } ?: listOf(command.videoId.orEmpty())
        val before = readQueue().map { it.videoId }
        val at = command.index.coerceIn(0, before.size)
        for (id in list) {
            client.add(endpoint, token, id, next = false)
            delay(ADD_GAP_MS)
        }
        delay(SETTLE_MS)
        arrange(before.take(at) + list + before.drop(at))
        refresh()
    }

    /** The player's own shuffle only turns its button on, so the songs still to come are moved here. */
    private suspend fun shuffleComing() {
        val s = readQueue()
        val from = _state.value.selected + 1
        arrange(s.take(from).map { it.videoId } + s.drop(from).map { it.videoId }.shuffled(random))
        refresh()
    }

    /** Moves songs until the queue is in the order of [wanted]. Songs that never arrived are skipped. */
    private suspend fun arrange(wanted: List<String>) {
        val have = readQueue().map { it.videoId }.toMutableList()
        var place = 0
        for (id in wanted) {
            val at = have.withIndex().indexOfFirst { it.index >= place && it.value == id }
            if (at < 0) continue
            if (at != place) {
                client.move(endpoint, token, at, place)
                have.add(place, have.removeAt(at))
            }
            place++
        }
    }

    private suspend fun readQueue(): List<PearEntry> {
        val root = client.queue(endpoint, token)
        _state.update { it.withQueue(root) }
        return _state.value.queue
    }

    private suspend fun refresh() {
        readQueue()
        val id = _state.value.song?.videoId
        val like = when (client.like(endpoint, token)) {
            "LIKE" -> LikeStatus.Like
            "DISLIKE" -> LikeStatus.Dislike
            "INDIFFERENT" -> LikeStatus.Indifferent
            else -> LikeStatus.Unknown
        }
        _state.update { if (it.song?.videoId == id) it.copy(like = like) else it }
    }

    private fun refreshSoon(afterMs: Long) {
        refreshing?.cancel()
        refreshing = work { delay(afterMs); refresh() }
    }

    /** Runs after whatever is still changing the queue. */
    private fun fill(block: suspend () -> Unit) {
        filling.removeAll { it.isCompleted }
        val before = filling.toList()
        filling += work { before.forEach { it.join() }; block() }
    }

    private fun work(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }

    private companion object {
        const val VOLUME_STEP = 5
        const val REPEAT_MODES = 3
        const val ADD_GAP_MS = 100L
        const val SETTLE_MS = 600L
        const val MAX_TRIES = 40
    }
}
