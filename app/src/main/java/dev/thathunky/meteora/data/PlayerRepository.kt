package dev.thathunky.meteora.data

import android.os.SystemClock
import android.util.Log
import dev.thathunky.meteora.companion.Command
import dev.thathunky.meteora.companion.CommandThrottler
import dev.thathunky.meteora.companion.CompanionClient
import dev.thathunky.meteora.companion.CompanionException
import dev.thathunky.meteora.companion.Endpoint
import dev.thathunky.meteora.companion.RealtimeClient
import dev.thathunky.meteora.companion.RealtimeEvent
import dev.thathunky.meteora.companion.pear.PearClient
import dev.thathunky.meteora.companion.pear.PearEvent
import dev.thathunky.meteora.companion.pear.PearList
import dev.thathunky.meteora.companion.pear.PearSession
import dev.thathunky.meteora.di.AppScope
import dev.thathunky.meteora.domain.PlayIntent
import dev.thathunky.meteora.domain.PlaybackState
import dev.thathunky.meteora.domain.toDomain
import dev.thathunky.meteora.ytm.YtmClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ConnectionState {
    data object Unpaired : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val pcName: String, val endpoint: Endpoint) : ConnectionState
    /** PC unreachable on every known address; retrying with backoff. */
    data class Offline(val pcName: String, val reason: String) : ConnectionState
    /** Token revoked on the PC: user must pair again. */
    data object Unauthorized : ConnectionState
    data object Idle : ConnectionState
    /** Playing on this phone: the PC connection doesn't matter. */
    data object Local : ConnectionState
}

/**
 * Single source of truth for the PC's playback. Ref-counted: the UI and the media session
 * service [acquire] while they need live state; the socket closes when nobody does.
 */
@Singleton
class PlayerRepository @Inject constructor(
    private val client: CompanionClient,
    private val realtime: RealtimeClient,
    private val pear: PearClient,
    private val ytm: YtmClient,
    private val store: PairedPcStore,
    @AppScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<PlaybackState?>(null)
    val state: StateFlow<PlaybackState?> = _state.asStateFlow()

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _errors = MutableSharedFlow<Throwable>(extraBufferCapacity = 8)
    val errors: SharedFlow<Throwable> = _errors

    private val lock = Mutex()
    private var holders = 0
    private var session: Job? = null
    private var current: Pair<Endpoint, String>? = null
    private var lastSeedAt = 0L
    /** Set while connected to pear-desktop; commands go there. */
    private var pearSession: PearSession? = null

    private val throttler = CommandThrottler(
        scope = scope,
        onError = { _, e -> handleError(e) },
        send = { cmd ->
            val (ep, token) = current ?: throw IllegalStateException("not connected")
            pearSession?.send(cmd) ?: client.send(ep, token, cmd)
        },
    )

    fun acquire() {
        scope.launch {
            lock.withLock {
                holders++
                if (session?.isActive != true) session = scope.launch { runSession() }
            }
        }
    }

    fun release() {
        scope.launch {
            lock.withLock {
                holders = (holders - 1).coerceAtLeast(0)
                if (holders == 0) {
                    // Grace period so a configuration change / screen hop doesn't drop the socket.
                    val s = session
                    scope.launch {
                        delay(RELEASE_GRACE_MS)
                        lock.withLock {
                            if (holders == 0 && session === s) {
                                s?.cancel()
                                session = null
                                current = null
                                throttler.clear()
                                freeze()
                                _connection.value = ConnectionState.Idle
                            }
                        }
                    }
                }
            }
        }
    }

    /** Restart the session, e.g. after pairing. */
    fun reconnect() {
        scope.launch {
            lock.withLock {
                // Waited for, so that nothing the old one still does lands after the new one has begun.
                session?.cancelAndJoin()
                session = if (holders > 0) scope.launch { runSession() } else null
            }
        }
    }

    fun send(command: Command) = throttler.submit(command)

    fun play(intent: PlayIntent) {
        val s = _state.value
        val cmd = when (intent) {
            is PlayIntent.SongRadio ->
                // changeVideo with the already-loaded video is a no-op (S1): just play it.
                if (s?.track?.videoId == intent.videoId) Command.Play
                else Command.ChangeVideo(intent.videoId, "RDAMVM${intent.videoId}")
            is PlayIntent.Collection -> Command.ChangeVideo(intent.startVideoId, intent.playlistId)
            PlayIntent.LikedSongs -> Command.ChangeVideo(playlistId = "LM")
        }
        send(cmd)
    }

    fun playNext(videoId: String? = null, playlistId: String? = null) {
        val s = _state.value ?: return
        send(Command.QueueAdd(videoId, playlistId, (s.selectedIndex + 1).coerceIn(0, s.queue.size)))
    }

    fun addToQueue(videoId: String? = null, playlistId: String? = null) {
        val s = _state.value ?: return
        send(Command.QueueAdd(videoId, playlistId, s.queue.size))
    }

    /** Index-based queue ops race with automix: re-check the id at [index] first. */
    fun queueCommandFor(videoId: String, index: Int, build: (Int) -> Command) {
        val q = _state.value?.queue ?: return
        val i = if (q.getOrNull(index)?.videoId == videoId) index else q.indexOfFirst { it.videoId == videoId }
        if (i >= 0) send(build(i)) else _errors.tryEmit(IllegalStateException("Queue changed"))
    }

    private suspend fun runSession() {
        var backoff = 1_000L
        while (true) {
            val pc = store.pc.first()
            if (pc == null) {
                // Forgotten: nothing of that PC stays, and nothing more is sent to it.
                throttler.clear()
                pendingTransient?.cancel()
                _state.value = null
                _connection.value = ConnectionState.Unpaired
                return
            }
            _connection.value = ConnectionState.Connecting
            val endpoint = resolve(pc)
            if (endpoint == null) {
                freeze()
                _connection.value = ConnectionState.Offline(pc.name, "unreachable")
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
                continue
            }
            backoff = 1_000L
            if (pc.lastGood != endpoint.host) {
                store.update { if (it.token == pc.token) it.copy(lastGood = endpoint.host) else it }
            }
            val mine = endpoint to pc.token
            pearSession = null
            current = mine
            val outcome = try {
                if (pc.kind == PcKind.Pear) followPear(pc, endpoint) else followRealtime(pc, endpoint)
            } finally {
                // Also when cancelled. A session that began meanwhile keeps its own.
                if (current === mine) {
                    current = null
                    pearSession = null
                }
            }
            when (outcome) {
                Outcome.Unauthorized -> {
                    _connection.value = ConnectionState.Unauthorized
                    _state.value = null
                    return
                }
                Outcome.Lost -> {
                    freeze()
                    _connection.value = ConnectionState.Offline(pc.name, "connection lost")
                    delay(1_000)
                }
            }
        }
    }

    private enum class Outcome { Unauthorized, Lost }

    private suspend fun followPear(pc: PairedPc, endpoint: Endpoint): Outcome = coroutineScope {
        val session = PearSession(
            client = pear,
            endpoint = endpoint,
            token = pc.token,
            scope = this,
            songsOf = ::songsOf,
            now = SystemClock::elapsedRealtime,
            onError = ::handleError,
            preciseVolume = pc.preciseVolume,
        )
        var outcome = Outcome.Lost
        var showing: Job? = null
        pear.events(endpoint, pc.token).collect { ev ->
            when (ev) {
                is PearEvent.Message -> {
                    session.onMessage(ev.message)
                    if (showing == null) {
                        pearSession = session
                        _connection.value = ConnectionState.Connected(pc.name, endpoint)
                        showing = launch { session.state.collect { publish(it.toDomain()) } }
                    }
                }
                PearEvent.Unauthorized -> outcome = Outcome.Unauthorized
                is PearEvent.Closed -> Log.w(TAG, "pear-desktop: ${ev.reason}")
            }
        }
        coroutineContext.cancelChildren()
        outcome
    }

    /** pear-desktop is given songs, not lists, so the list is read here, with this phone's sign-in. */
    private suspend fun songsOf(videoId: String?, playlistId: String?): PearList {
        if (playlistId == null) return PearList(listOfNotNull(videoId), 0)
        val queue = try {
            if (videoId == null) ytm.wholeQueue(playlistId) else ytm.watchQueue(videoId, playlistId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (videoId == null) throw e
            return PearList(listOf(videoId), 0)
        }
        val ids = queue.songs.map { it.videoId }
        val at = if (videoId == null) 0 else ids.indexOf(videoId)
        if (at < 0) return PearList((listOfNotNull(videoId) + ids).take(PEAR_MAX_SONGS), 0)
        val from = (at - PEAR_SONGS_BEFORE).coerceAtLeast(0)
        return PearList(ids.drop(from).take(PEAR_MAX_SONGS), at - from)
    }

    private suspend fun followRealtime(pc: PairedPc, endpoint: Endpoint): Outcome {
        var connectErrors = 0
        var outcome = Outcome.Lost
        realtime.connect(endpoint, pc.token).takeWhile { ev ->
            when (ev) {
                RealtimeEvent.Connected -> {
                    connectErrors = 0
                    _connection.value = ConnectionState.Connected(pc.name, endpoint)
                    seed(endpoint, pc.token)
                    true
                }
                is RealtimeEvent.State -> {
                    publish(ev.state.toDomain(SystemClock.elapsedRealtime()))
                    true
                }
                RealtimeEvent.Unauthorized -> {
                    outcome = Outcome.Unauthorized
                    false
                }
                is RealtimeEvent.ConnectError -> {
                    Log.w(TAG, "realtime connect error: ${ev.message}")
                    // socket.io keeps retrying this address; after a few failures re-resolve
                    // (the phone may have left the LAN and needs the Tailscale route).
                    ++connectErrors < 3
                }
                is RealtimeEvent.Disconnected -> {
                    _connection.value = ConnectionState.Connecting
                    // socket.io comes back by itself, except when the server ended it: then it is for us to connect anew.
                    ev.reason != RealtimeClient.SERVER_ENDED
                }
            }
        }.collect {}
        return outcome
    }

    /** The server sends no state on connect; `/state` allows 1 call per 5 s. */
    private fun seed(endpoint: Endpoint, token: String) {
        seedJob?.cancel()
        seedJob = scope.launch {
            // Back within the 5 s: ask once they are over. A paused PC sends nothing by itself.
            delay(lastSeedAt + SEED_GAP_MS - SystemClock.elapsedRealtime())
            lastSeedAt = SystemClock.elapsedRealtime()
            try {
                val dto = client.state(endpoint, token)
                // Forgotten or changed meanwhile.
                if (current != endpoint to token) return@launch
                if (_state.value == null || SystemClock.elapsedRealtime() - (_state.value?.reportedAtMs ?: 0) > 1_000) {
                    publish(dto.toDomain(SystemClock.elapsedRealtime()))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    private var seedJob: Job? = null
    private var pendingTransient: Job? = null

    /**
     * The PC cannot be heard any more: stop its clock. Left as "playing", the position ran on and
     * the notification stayed up for good, since its idle stop waits for a pause.
     */
    private fun freeze() {
        pendingTransient?.cancel()
        _state.value = _state.value?.frozenAt(SystemClock.elapsedRealtime())
    }

    private fun publish(s: PlaybackState) {
        pendingTransient?.cancel()
        if (s.isTransient && _state.value?.queue?.isNotEmpty() == true) {
            // Hide YTM's mid-change frames unless they persist.
            pendingTransient = scope.launch {
                delay(TRANSIENT_HOLD_MS)
                _state.value = s
            }
        } else {
            _state.value = s
        }
    }

    private fun handleError(e: Throwable) {
        if (e is CompanionException && e.isUnauthorized) {
            _connection.value = ConnectionState.Unauthorized
            session?.cancel()
        }
        _errors.tryEmit(e)
    }

    /** Probe every known address at once; take the best-ranked one that answers. */
    private suspend fun resolve(pc: PairedPc): Endpoint? = coroutineScope {
        val ordered = pc.preferredOrder()
        val results = ordered.map { host ->
            async {
                val at = Endpoint(host, pc.port)
                if (pc.kind == PcKind.Pear) pear.isThere(at, timeoutMs = 1_500)
                else runCatching { client.metadata(at, timeoutMs = 1_500) }.isSuccess
            }
        }.awaitAll()
        ordered.zip(results).firstOrNull { it.second }?.let { Endpoint(it.first, pc.port) }
    }

    private companion object {
        const val TAG = "PlayerRepository"
        const val RELEASE_GRACE_MS = 5_000L
        const val TRANSIENT_HOLD_MS = 400L
        const val SEED_GAP_MS = 5_100L
        const val PEAR_MAX_SONGS = 100
        const val PEAR_SONGS_BEFORE = 20
    }
}
