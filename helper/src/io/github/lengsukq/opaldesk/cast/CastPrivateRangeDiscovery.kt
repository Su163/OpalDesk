package io.github.lengsukq.opaldesk.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import io.github.lengsukq.opaldesk.net.CastPort
import io.github.lengsukq.opaldesk.net.Ipv6TlsPinStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicInteger

/** Active discovery contacts only previously paired private addresses on their fixed OpalCast
 * port. New devices come solely from the existing system DNS-SD announcements. Never auto-connect. */
internal class CastPrivateRangeDiscovery : AutoCloseable {
    data class Candidate(val host: String, val name: String, val port: Int)
    data class Result(val candidates: List<Candidate>, val networkAvailable: Boolean, val complete: Boolean)
    private val sockets = CastProbeSockets()

    suspend fun discover(ctx: Context, range: PrivateCastRange): Result = coroutineScope {
        val unavailable = Result(emptyList(), false, false)
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@coroutineScope unavailable
        val network = cm.activeNetwork ?: return@coroutineScope unavailable
        fun available(): Boolean {
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return OpalPeerDiscovery.hasLocalNetworkPermission(ctx) && network == cm.activeNetwork &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        if (!available()) return@coroutineScope unavailable
        val local = cm.getLinkProperties(network)?.linkAddresses?.mapNotNull { (it.address as? Inet4Address)?.hostAddress }
            ?.toSet().orEmpty()
        val allowed = range.hosts().filterNot { it in local }.toSet()
        fun pin(host: String) = Ipv6TlsPinStore.approvedLanFingerprintAt(ctx, host)
        val targets = CastRangePeerSelection.pairedTargets(allowed, ::pin)
        val mdns = async {
            // The console owns system browsing. Never start a second browser or sweep unknown addresses.
            delay(750)
            OpalPeerDiscovery.discoveredPeersFlow.value
                .filter { it.host in allowed && it.port in 1..65535 }
                .map { Candidate(it.host, it.displayName, it.port) }
        }
        val index = AtomicInteger()
        val finished = AtomicInteger()
        val deadline = SystemClock.elapsedRealtime() + 16_000L
        val verified = List(minOf(2, targets.size)) {
            async(Dispatchers.IO) {
                buildList {
                    while (SystemClock.elapsedRealtime() < deadline && available()) {
                        ensureActive()
                        val host = targets.getOrNull(index.getAndIncrement()) ?: break
                        val info = CastHealthProbe.read(network, host, 550, sockets) { pin(host) }
                        if (info != null) add(Candidate(host, info.deviceName, CastPort.DEFAULT))
                        finished.incrementAndGet()
                    }
                }
            }
        }.awaitAll().flatten()
        val result = (verified + mdns.await()).distinctBy { it.host to it.port }
            .map { it.copy(name = it.name.filterNot(Char::isISOControl).take(48).ifBlank { it.host }) }
            .sortedBy { PrivateCastRange.parseIpv4(it.host) }
        if (!available()) unavailable else Result(result, true, finished.get() == targets.size)
    }

    override fun close() = sockets.close()
}

internal object CastRangePeerSelection {
    private val pinFormat = Regex("[0-9a-f]{64}")
    fun validPin(pin: String): Boolean = pinFormat.matches(pin)
    fun pairedTargets(allowed: Set<String>, pinAt: (String) -> String): List<String> =
        allowed.filter { validPin(pinAt(it)) }
}
