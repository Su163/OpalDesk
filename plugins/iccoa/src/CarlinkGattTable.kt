package io.github.lengsukq.opaldesk.extensions.iccoa

/** Endpoints from ONE instance of the exact ICCOA primary protocol service. */
internal data class CarlinkGattEndpoints<T : Any>(val client: T?, val server: T?)

internal sealed interface CarlinkGattTable<out T> {
    data class Complete<T : Any>(val client: T, val server: T) : CarlinkGattTable<T>
    data class Missing(val reason: String, val mayRetry: Boolean) : CarlinkGattTable<Nothing>
}

/** FCFB is an advertisement, not a substitute for the actual bootstrap characteristics. */
internal fun <T : Any> resolveCarlinkGatt(
    advertised: Boolean?, serviceCount: Int, matching: List<CarlinkGattEndpoints<T>>,
    canWrite: (T) -> Boolean, canSubscribe: (T) -> Boolean,
): CarlinkGattTable<T> {
    if (matching.isEmpty()) return CarlinkGattTable.Missing(
        missingCarlinkService(advertised, serviceCount), advertised == true)
    var reason = "ble_client_missing"
    for (row in matching) {
        val client = row.client ?: continue
        if (!canWrite(client)) {
            reason = "ble_write_unsupported"
            continue
        }
        val server = row.server
        if (server == null || !canSubscribe(server)) {
            reason = if (server == null) "ble_reply_missing" else "ble_notify_local"
            continue
        }
        return CarlinkGattTable.Complete(client, server)
    }
    return CarlinkGattTable.Missing(reason, mayRetry = true)
}
