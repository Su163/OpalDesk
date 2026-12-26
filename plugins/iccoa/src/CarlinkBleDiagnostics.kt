package io.github.lengsukq.opaldesk.extensions.iccoa

internal fun diagnosticGattStatus(status: Int?): String =
    status?.takeIf { it in 0..999 }?.toString() ?: "u"

/** Report only evidence about the selected candidate, never GATT UUIDs or device identity. */
internal fun missingCarlinkService(advertised: Boolean?, serviceCount: Int): String {
    val hint = when (advertised) { true -> "1"; false -> "0"; null -> "u" }
    val count = when (serviceCount) { 0 -> "none"; 1 -> "one"; in 2..7 -> "few"; else -> "many" }
    return "ble_service_missing_a${hint}_g$count"
}

private enum class CccdState(val code: Char) {
    UNKNOWN('u'), LOCAL('l'), LOCAL_WITHOUT_DESCRIPTOR('n'), REQUESTED_WITHOUT_DESCRIPTOR('m'),
    PENDING('p'), CONFIRMED('a')
}

private enum class WriteMode(val code: Char) { UNKNOWN('u'), DEFAULT('d'), NO_RESPONSE('n') }

/** Only bounded status codes, flags and counts fit the host's existing failure detail field. */
internal class CarlinkBleDiagnostics {
    private var cccd = CccdState.UNKNOWN
    private var write = WriteMode.UNKNOWN
    private var writeCallbackOk = false
    private var fragments = 0
    private var offerParsed = false

    @Synchronized fun subscription(remoteRequested: Boolean, descriptorPresent: Boolean) {
        cccd = when {
            remoteRequested && descriptorPresent -> CccdState.PENDING
            remoteRequested -> CccdState.REQUESTED_WITHOUT_DESCRIPTOR
            descriptorPresent -> CccdState.LOCAL
            else -> CccdState.LOCAL_WITHOUT_DESCRIPTOR
        }
    }

    @Synchronized fun subscriptionConfirmed() { cccd = CccdState.CONFIRMED }

    @Synchronized fun requestWrite(withResponse: Boolean) {
        write = if (withResponse) WriteMode.DEFAULT else WriteMode.NO_RESPONSE
    }

    @Synchronized fun writeCallbackSucceeded() { writeCallbackOk = true }

    @Synchronized fun fragmentReceived() { if (fragments < MAX_REPORTED_FRAGMENTS) fragments++ }

    @Synchronized fun offerParsed() { offerParsed = true }

    @Synchronized fun failureCode(reason: String): String {
        if (reason != "ble_offer_timeout" && reason != "wifi_offer") return reason
        val offer = when {
            offerParsed -> 'r'
            reason == "wifi_offer" -> 'i'
            fragments > 0 -> 'p'
            else -> 'n'
        }
        return "${reason}_c${cccd.code}_w${write.code}${if (writeCallbackOk) 'a' else 'q'}_f${fragments}_$offer"
    }

    private companion object { const val MAX_REPORTED_FRAGMENTS = 999 }
}
