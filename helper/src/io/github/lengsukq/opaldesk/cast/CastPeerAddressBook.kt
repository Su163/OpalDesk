package io.github.lengsukq.opaldesk.cast

import android.content.Context
import android.content.SharedPreferences
import io.github.lengsukq.opaldesk.net.CastPort
import java.net.Inet6Address
import java.net.InetAddress

/** Only explicit numeric connection targets become suggestions. No names, invitations or tokens. */
internal object PeerAddressPolicy {
    const val LIMIT = 5

    fun remember(raw: String, previous: List<String>): List<String> {
        val target = normalizedIpEndpoint(raw) ?: return previous
        return (listOf(target) + previous.mapNotNull(::normalizedIpEndpoint)).distinct().take(LIMIT)
    }

    fun normalizedIpEndpoint(raw: String): String? {
        if (raw.length > 160) return null
        val target = CastPort.parseEndpoint(raw, CastPort.DEFAULT) ?: return null
        val host = target.host
        val normalized = if (':' in host) {
            val literal = host.substringBefore('%')
            val zone = host.substringAfter('%', "")
            if (!literal.matches(Regex("[0-9A-Fa-f:]+")) ||
                ('%' in host && !zone.matches(Regex("[A-Za-z0-9_.-]{1,32}")))) return null
            val address = runCatching { InetAddress.getByName(literal) }.getOrNull() as? Inet6Address ?: return null
            if (address.isMulticastAddress || address.isAnyLocalAddress) return null
            (address.hostAddress ?: return null).substringBefore('%') + if (zone.isEmpty()) "" else "%$zone"
        } else {
            val number = PrivateCastRange.parseIpv4(host) ?: return null
            if (number == 0L || number ushr 28 >= 14) return null
            PrivateCastRange.address(number)
        }
        return if (':' in normalized) "[$normalized]:${target.port}" else "$normalized:${target.port}"
    }
}

internal class CastPeerAddressBook(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
) {
    private constructor(prefs: SharedPreferences) : this({ key -> prefs.getString(key, null) },
        { key, value -> prefs.edit().putString(key, value).apply() })
    constructor(context: Context) : this(context.applicationContext
        .getSharedPreferences("cast_manual_addresses_v1", Context.MODE_PRIVATE))

    fun recent(): List<String> = read("recent").orEmpty().lineSequence()
        .mapNotNull(PeerAddressPolicy::normalizedIpEndpoint).distinct().take(PeerAddressPolicy.LIMIT).toList()

    fun record(raw: String): List<String> {
        val previous = recent()
        val next = PeerAddressPolicy.remember(raw, previous)
        if (next != previous) write("recent", next.joinToString("\n"))
        return next
    }

    fun clear() = write("recent", null)
    fun range(): String = read("range").orEmpty().takeIf { PrivateCastRange.parse(it) != null }.orEmpty()
    fun setRange(text: String) {
        if (text.isBlank()) write("range", null)
        else if (PrivateCastRange.parse(text) != null) write("range", text.trim())
    }
}
