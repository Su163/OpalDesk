package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.UUID

/** Allowlisted categories only; no peer identity, raw UUIDs, advertisements, values, or credentials. */
internal data class CarlinkTableEvidence(val count: Int, val families: Int, val endpoints: Int) {
    fun code(): String = "${digit(count)}${digit(families)}${digit(endpoints)}"
    companion object {
        fun summarize(services: List<UUID>, clientPresent: Boolean, serverPresent: Boolean, usable: Boolean): CarlinkTableEvidence {
            var flags = 0
            for (uuid in services) flags = flags or when {
                uuid == CARLINK_SERVICE -> 1
                uuid == CARLINK_ADVERTISING_SERVICE -> 2
                uuid.toString() in setOf("00001800-0000-1000-8000-00805f9b34fb","00001801-0000-1000-8000-00805f9b34fb") -> 4
                uuid.toString().endsWith("-0000-1000-8000-00805f9b34fb") -> 8
                else -> 16
            }
            return CarlinkTableEvidence(services.size, flags,
                (if (clientPresent) 1 else 0) or (if (serverPresent) 2 else 0) or (if (usable) 4 else 0))
        }

        private fun digit(n: Int): Char = "0123456789abcdefghijklmnopqrstuvwxyz"[n.coerceIn(0, 35)]
    }
}

/** The host exports failure codes of at most 48 ASCII characters. Keep four bounded table samples. */
internal class CarlinkGattObservation(private val emit: (String) -> Unit = {}) {
    private var hint = AdvertisementHint.NONE
    private var bond = CarlinkBond.UNKNOWN
    private var mtu = 'u'
    private var changes = 0
    private val tables = ArrayDeque<String>()

    @Synchronized fun selected(evidence: AdvertisementHint) { hint = evidence }
    @Synchronized fun bond(value: CarlinkBond) { bond = value }
    @Synchronized fun mtuPending() { mtu = 'u' }
    @Synchronized fun mtu(status: Int, accepted: Boolean) { mtu = if (!accepted) 'n' else if (status == 0) 's' else 'e' }
    @Synchronized fun changed() { changes = (changes + 1).coerceAtMost(9) }
    @Synchronized fun table(value: CarlinkTableEvidence) {
        if (tables.size == 4) tables.removeFirst()
        tables.addLast(value.code())
        emit("table=${value.code()} hint=${hint.mask} bond=${bond.ordinal} mtu=$mtu changes=$changes")
    }

    /** Do not alter ordinary transport/authentication codes or existing UI mapping for unrelated failures. */
    @Synchronized fun failure(code: String): String {
        val relevant = code.startsWith("ble_service_missing_") || code.startsWith("ble_service_status_") ||
            code in setOf("ble_services", "ble_services_timeout", "ble_client_missing", "ble_reply_missing",
                "ble_write_unsupported", "ble_notify_local")
        if (!relevant) return code
        val suffix = "_d${hint.mask}${bond.ordinal}$mtu$changes" + tables.joinToString("")
        return (code + suffix).takeIf { it.length <= 48 } ?: code
    }
}
