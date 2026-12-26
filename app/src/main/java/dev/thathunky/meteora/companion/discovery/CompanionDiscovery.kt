package dev.thathunky.meteora.companion.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.data.PcKind
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A PC player found on the LAN. [addresses] are *all* its advertised IPv4s, unprobed. */
data class DiscoveredPc(val name: String, val addresses: List<String>, val port: Int, val kind: PcKind = PcKind.Ytmd)

/**
 * mDNS browse for `_ytmdesktop._tcp`. The PC advertises an A record per non-internal IPv4
 * (on V's PC: WSL, LAN and Tailscale), so callers must probe every address.
 */
@Singleton
class CompanionDiscovery @Inject constructor(@ApplicationContext private val context: Context) {

    private val nsd get() = context.getSystemService(NsdManager::class.java)

    /** Emits the full current set of PCs whenever it changes. Browses while collected. */
    fun discover(): Flow<List<DiscoveredPc>> = callbackFlow {
        val found = LinkedHashMap<String, DiscoveredPc>()
        // On the system's own thread: an executor shut down on close would refuse the last callback,
        // the one that confirms the unregistering, and that throws.
        val executor = Executor { it.run() }
        val infoCallbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
        // Android 12 and 13 resolve one service at a time and refuse a second meanwhile.
        val toResolve = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        fun publish() { trySend(synchronized(found) { found.values.toList() }) }

        fun onResolved(info: NsdServiceInfo, addrs: List<InetAddress>) {
            val v4 = addrs.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.distinct()
            if (v4.isEmpty()) return
            synchronized(found) { found[info.serviceName] = DiscoveredPc(info.serviceName, v4, info.port) }
            publish()
        }

        fun resolveNext() {
            val info = synchronized(toResolve) {
                if (resolving) return
                (toResolve.removeFirstOrNull() ?: return).also { resolving = true }
            }
            fun done() {
                synchronized(toResolve) { resolving = false }
                resolveNext()
            }
            @Suppress("DEPRECATION")
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, errorCode: Int) = done()
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        onResolved(i, listOfNotNull(i.host))
                        done()
                    }
                })
            }.onFailure { done() }
        }

        fun forgetCallback(name: String) {
            if (Build.VERSION.SDK_INT < 34) return
            val cb = synchronized(infoCallbacks) { infoCallbacks.remove(name) } ?: return
            runCatching { nsd.unregisterServiceInfoCallback(cb) }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { close() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                if (Build.VERSION.SDK_INT >= 34) {
                    val cb = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                        override fun onServiceUpdated(updated: NsdServiceInfo) = onResolved(updated, updated.hostAddresses)
                        override fun onServiceLost() {
                            synchronized(found) { found.remove(info.serviceName) }
                            publish()
                        }
                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                    forgetCallback(info.serviceName)
                    synchronized(infoCallbacks) { infoCallbacks[info.serviceName] = cb }
                    runCatching { nsd.registerServiceInfoCallback(info, executor, cb) }
                } else {
                    synchronized(toResolve) { toResolve.addLast(info) }
                    resolveNext()
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                forgetCallback(info.serviceName)
                synchronized(found) { found.remove(info.serviceName) }
                publish()
            }
        }

        publish()
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            synchronized(toResolve) { toResolve.clear() }
            synchronized(infoCallbacks) { infoCallbacks.keys.toList() }.forEach(::forgetCallback)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_ytmdesktop._tcp"
    }
}
