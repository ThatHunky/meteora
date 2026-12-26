package dev.thathunky.meteora.ui.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.thathunky.meteora.BuildConfig
import dev.thathunky.meteora.companion.CompanionClient
import dev.thathunky.meteora.companion.CompanionException
import dev.thathunky.meteora.companion.Endpoint
import dev.thathunky.meteora.companion.HostPolicy
import dev.thathunky.meteora.companion.discovery.CompanionDiscovery
import dev.thathunky.meteora.companion.discovery.DiscoveredPc
import dev.thathunky.meteora.data.PairedPc
import dev.thathunky.meteora.data.PairedPcStore
import dev.thathunky.meteora.companion.pear.PearClient
import dev.thathunky.meteora.data.PcKind
import dev.thathunky.meteora.data.PlayerRepository
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import dev.thathunky.meteora.companion.discovery.LanScanner
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface PairingStep {
    data object Choose : PairingStep
    data class Probing(val name: String) : PairingStep
    /** pear-desktop shows no code: only a question with Allow and Deny. */
    data class WaitingForAllow(val name: String) : PairingStep
    /** "Enable companion authorization" is off on the PC; we keep polling. */
    data class WaitingForAuthToggle(val name: String) : PairingStep
    /** [attempt] > 0 means the previous window on the PC timed out and this is a fresh code. */
    data class ShowCode(val name: String, val code: String, val attempt: Int = 0) : PairingStep
    data class Failed(val name: String, val reason: Reason) : PairingStep
    data class Done(val name: String) : PairingStep

    enum class Reason { Unreachable, Denied, TooMany, Other }
}

@HiltViewModel
class PairingViewModel @Inject constructor(
    discovery: CompanionDiscovery,
    scanner: LanScanner,
    private val client: CompanionClient,
    private val pear: PearClient,
    private val store: PairedPcStore,
    private val player: PlayerRepository,
) : ViewModel() {

    /** mDNS results, plus a subnet sweep if mDNS stays silent (see [LanScanner]). */
    val discovered: StateFlow<List<DiscoveredPc>> = channelFlow {
        val mdns = MutableStateFlow<List<DiscoveredPc>>(emptyList())
        val swept = MutableStateFlow<List<DiscoveredPc>>(emptyList())
        val pears = MutableStateFlow<List<DiscoveredPc>>(emptyList())
        launch { discovery.discover().catch { emit(emptyList()) }.collect { mdns.value = it } }
        launch {
            delay(2_500)
            if (mdns.value.isEmpty()) {
                swept.value = scanner.scan(PcKind.Ytmd).map { DiscoveredPc(name = it, addresses = listOf(it), port = PcKind.Ytmd.port) }
            }
        }
        launch {
            pears.value = scanner.scan(PcKind.Pear).map { DiscoveredPc(name = it, addresses = listOf(it), port = PcKind.Pear.port, kind = PcKind.Pear) }
        }
        combine(mdns, swept, pears) { a, b, c ->
            val known = a.flatMap { it.addresses }.toSet()
            a + b.filter { it.addresses.none(known::contains) } + c
        }.collect { send(it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _step = MutableStateFlow<PairingStep>(PairingStep.Choose)
    val step: StateFlow<PairingStep> = _step.asStateFlow()

    private var job: Job? = null

    fun pair(pc: DiscoveredPc) = start(pc.name, pc.addresses, pc.port, listOf(pc.kind))

    fun pairManual(input: String) {
        val trimmed = input.trim()
        val host = trimmed.substringBeforeLast(':').takeIf { ':' in trimmed && trimmed.count { it == ':' } == 1 } ?: trimmed
        val port = trimmed.substringAfterLast(':', "").toIntOrNull()?.takeIf { ':' in trimmed && trimmed.count { it == ':' } == 1 }
        start(host, listOf(host), port, PcKind.entries)
    }

    fun cancel() {
        job?.cancel()
        _step.value = PairingStep.Choose
    }

    /** Tries the [kinds] in turn, each on [typedPort] or else its own. */
    private fun start(name: String, addresses: List<String>, typedPort: Int?, kinds: List<PcKind>) {
        job?.cancel()
        job = viewModelScope.launch {
            _step.value = PairingStep.Probing(name)
            val allowed = addresses.filter(HostPolicy::isAllowed)
            val kind = kinds.firstOrNull { probe(allowed, typedPort ?: it.port, it).isNotEmpty() } ?: kinds.first()
            val port = typedPort ?: kind.port
            val reachable = probe(allowed, port, kind)
            val endpoint = reachable.firstOrNull()?.let { Endpoint(it, port) }
            if (endpoint == null) {
                _step.value = PairingStep.Failed(name, PairingStep.Reason.Unreachable)
                return@launch
            }
            if (kind == PcKind.Pear) {
                pairPear(name, reachable + addresses, endpoint)
                return@launch
            }
            // The PC's Allow window closes after 30 s and reports a timeout exactly like a
            // denial, so on failure we simply ask again with a fresh code a few times.
            var token: String? = null
            var attempt = 0
            while (token == null) {
                // requestcode is limited to 5/min: poll the toggle every 13 s.
                var code: String? = null
                while (code == null) {
                    try {
                        code = client.requestCode(endpoint, BuildConfig.VERSION_NAME)
                    } catch (e: CompanionException) {
                        when {
                            e.isAuthorizationDisabled -> {
                                _step.value = PairingStep.WaitingForAuthToggle(name)
                                delay(13_000)
                            }
                            e.isRateLimited -> delay(15_000)
                            else -> {
                                _step.value = PairingStep.Failed(name, PairingStep.Reason.Other)
                                return@launch
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _step.value = PairingStep.Failed(name, PairingStep.Reason.Unreachable)
                        return@launch
                    }
                }
                _step.value = PairingStep.ShowCode(name, code, attempt)
                token = try {
                    client.requestToken(endpoint, code)
                } catch (e: CompanionException) {
                    when {
                        e.code == "AUTHORIZATION_TOO_MANY" -> {
                            _step.value = PairingStep.Failed(name, PairingStep.Reason.TooMany)
                            return@launch
                        }
                        e.isAuthorizationDenied && ++attempt < MAX_ATTEMPTS -> {
                            delay(13_000) // stay inside the requestcode rate limit
                            null
                        }
                        else -> {
                            _step.value = PairingStep.Failed(name, PairingStep.Reason.Denied)
                            return@launch
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _step.value = PairingStep.Failed(name, PairingStep.Reason.Other)
                    return@launch
                }
            }
            store.save(PairedPc(name = name, addresses = reachable + addresses, port = port, token = token, lastGood = endpoint.host))
            player.reconnect()
            _step.value = PairingStep.Done(name)
        }
    }

    private suspend fun pairPear(name: String, addresses: List<String>, endpoint: Endpoint) {
        _step.value = PairingStep.WaitingForAllow(name)
        val token = try {
            // Once allowed, this id would get a token without a question: random, and kept nowhere.
            pear.requestToken(endpoint, "meteora-" + java.util.UUID.randomUUID())
        } catch (e: CompanionException) {
            _step.value = PairingStep.Failed(name, if (e.isAuthorizationDenied) PairingStep.Reason.Denied else PairingStep.Reason.Other)
            return
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _step.value = PairingStep.Failed(name, PairingStep.Reason.Denied)
            return
        }
        val precise = store.pc.first()?.takeIf { it.kind == PcKind.Pear }?.preciseVolume ?: false
        store.save(PairedPc(name, addresses.distinct(), endpoint.port, token, lastGood = endpoint.host, kind = PcKind.Pear, preciseVolume = precise))
        player.reconnect()
        _step.value = PairingStep.Done(name)
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
    }

    /** Every address where a player of that [kind] answers, in preferred order (LAN, Tailscale, rest). */
    private suspend fun probe(addresses: List<String>, port: Int, kind: PcKind): List<String> = coroutineScope {
        val ok = addresses.map { a -> async { if (kind == PcKind.Pear) pear.isThere(Endpoint(a, port)) else runCatching { client.metadata(Endpoint(a, port)) }.isSuccess } }.awaitAll()
        PairedPc("", addresses.filterIndexed { i, _ -> ok[i] }, port, "").preferredOrder()
    }
}
