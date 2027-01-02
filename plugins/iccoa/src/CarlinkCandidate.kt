package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.UUID

internal val CARLINK_SERVICE: UUID = UUID.fromString("2abcc850-9935-4f8a-ba84-123456789100")
internal val CARLINK_ADVERTISING_SERVICE = UUID.fromString("0000fcfb-0000-1000-8000-00805f9b34fb")

// Reserve room for actual service advertisements even in a crowded parking area.
internal const val MAX_CANDIDATES = 128
internal const val MAX_GENERIC_CANDIDATES = MAX_CANDIDATES - 16

internal fun isCarlinkService(uuid: UUID) = uuid == CARLINK_SERVICE || uuid == CARLINK_ADVERTISING_SERVICE

/** Display hint only. The user must still choose a peer, which must prove its identity. */
internal fun carlinkLabel(name: String?, address: String, advertised: Boolean): String {
    val label = name.orEmpty()
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .map { if (it.isWhitespace()) ' ' else it }.joinToString("").trim().take(48).ifBlank { "Carlink" }
    val display = when {
        advertised -> "ICCOA · $label"
        label.startsWith("ICCOA ·") -> "「$label」"
        else -> "BLE · $label"
    }
    return "$display · " + address.takeLast(5)
}


/** Advertisement evidence is not identity. Retain only recent observations of the exact peer. */
internal enum class AdvertisementHint(val mask: Int) { NONE(0), SHORT(1), LONG(2), BOTH(3) }
internal fun advertisementHint(uuids: Collection<UUID>): AdvertisementHint =
    AdvertisementHint.entries.first { it.mask ==
        ((if (CARLINK_ADVERTISING_SERVICE in uuids) 1 else 0) or (if (CARLINK_SERVICE in uuids) 2 else 0)) }

internal const val CANDIDATE_MAX_AGE_MS = 20_000L
internal const val ICCOA_PRIORITY_MS = 2_000L

internal class CarlinkScanBook {
    private data class Candidate(val name: String?, val hint: AdvertisementHint, val seen: Long, val evidenceAt: Long)
    private val devices = mutableMapOf<String, Candidate>()
    private val published = mutableMapOf<String, String>()

    private fun Candidate.fresh(now: Long) = seen > 0 && now >= seen && now - seen <= CANDIDATE_MAX_AGE_MS
    private fun Candidate.evidence(now: Long) =
        hint.takeIf { evidenceAt > 0 && now >= evidenceAt && now - evidenceAt <= CANDIDATE_MAX_AGE_MS }
            ?: AdvertisementHint.NONE

    @Synchronized fun evidence(id: String, now: Long): AdvertisementHint? =
        devices[id]?.takeIf { it.fresh(now) }?.evidence(now)

    @Synchronized fun update(id: String, name: String?, hint: AdvertisementHint, observed: Long, now: Long): Boolean {
        if (observed <= 0 || observed > now || now - observed > CANDIDATE_MAX_AGE_MS) return false
        val old = devices[id]
        if (old != null && observed < old.seen) return false
        if (old == null && devices.size >= MAX_CANDIDATES) return false
        val recent = old?.takeIf { it.fresh(now) }
        val oldHint = recent?.evidence(now) ?: AdvertisementHint.NONE
        val combined = AdvertisementHint.entries.first { it.mask == (oldHint.mask or hint.mask) }
        val next = Candidate(name?.takeUnless { it.isBlank() } ?: recent?.name, combined, observed,
            if (hint != AdvertisementHint.NONE) observed else recent?.evidenceAt ?: 0L)
        if (next.hint == AdvertisementHint.NONE && (next.name == null ||
                (old == null && devices.size >= MAX_GENERIC_CANDIDATES))) return false
        devices[id] = next
        return true
    }

    @Synchronized fun label(id: String, now: Long, allowGeneric: Boolean): String? {
        val item = devices[id]?.takeIf { it.fresh(now) } ?: return null
        val protocol = item.evidence(now) != AdvertisementHint.NONE
        if (!protocol && !allowGeneric) return null
        val label = carlinkLabel(item.name, id, protocol)
        if (published[id] == label) return null
        published[id] = label
        return label
    }

    @Synchronized fun identities(): List<String> = devices.keys.toList()
}
