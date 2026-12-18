package io.github.lengsukq.opaldesk.extensions.airplay

import java.net.SocketTimeoutException
import java.security.GeneralSecurityException

internal class AirPlayAuthFailure(val reason: String, cause: Throwable? = null) : GeneralSecurityException(reason, cause)

internal enum class AirPlayAuthRequest(val timeoutCode: String) {
    PIN_START("airplay_pin_start_timeout"),
    PAIR_SETUP("airplay_pair_setup_timeout"),
    PAIR_VERIFY("airplay_pair_verify_timeout");

    fun <T> run(request: () -> T): T = try {
        request()
    } catch (timeout: SocketTimeoutException) {
        throw AirPlayAuthFailure(timeoutCode, timeout)
    }
}

/** A known receiver is pinned until the user forgets it. No rejection can open a media path. */
internal object AirPlayHandshake {
    private const val ON_SCREEN_PIN = 1L shl 9
    private const val PLAYBACK_PASSWORD = 1L shl 7

    fun receiverRequestsOnScreenPin(statusFlags: Long): Boolean =
        statusFlags and ON_SCREEN_PIN != 0L && statusFlags and PLAYBACK_PASSWORD == 0L

    fun authenticate(
        remembered: Boolean,
        mode: String,
        transientAdvertised: Boolean,
        verifyRemembered: () -> AirPlayPairVerify.SessionKeys,
        transient: () -> AirPlayPairVerify.SessionKeys,
        pairPin: () -> AirPlayPairVerify.SessionKeys,
        onTransientFallback: (Exception) -> Unit = {},
        receiverRequestsPin: Boolean = false,
    ): AirPlayPairVerify.SessionKeys {
        if (remembered) {
            return try {
                verifyRemembered()
            } catch (rejected: AirPlayAuthFailure) {
                throw rejected
            } catch (e: Exception) {
                throw AirPlayAuthFailure("airplay_verify", e)
            }
        }
        if (mode == "pin" || (mode == "auto" && receiverRequestsPin)) return pairPin()
        if (transientAdvertised) {
            return try {
                transient()
            } catch (e: Exception) {
                if (mode == "auto") {
                    onTransientFallback(e)
                    return pairPin()
                }
                if (e is AirPlayAuthFailure) throw e
                throw AirPlayAuthFailure(if (e is SocketTimeoutException) "airplay_timeout" else "airplay_pair_rejected", e)
            }
        }
        if (mode == "transient") throw AirPlayAuthFailure("airplay_pair_rejected")
        return pairPin()
    }
}


/** A lost PIN-display acknowledgement is not authentication.
 * Only an explicitly supplied PIN can start one fresh, fully verified pairing attempt.
 */
internal object AirPlayPinFlow {
    fun <T> run(
        showPinInput: () -> Unit,
        startDisplay: () -> Unit,
        awaitPin: () -> CharArray,
        reopen: () -> Unit,
        verifyPairing: (() -> CharArray) -> T,
    ): T {
        showPinInput()
        try {
            startDisplay()
        } catch (error: AirPlayAuthFailure) {
            if (error.reason != AirPlayAuthRequest.PIN_START.timeoutCode) throw error
            val confirmed = awaitPin()
            try {
                reopen()
                return verifyPairing { confirmed }
            } finally {
                confirmed.fill(Char.MIN_VALUE)
            }
        }
        return verifyPairing(awaitPin)
    }
}

/** Select encrypted HAP framing rather than the receiver's legacy raw parser. */
internal enum class AirPlayHapMode(private val selector: String) {
    SCREEN_CAPTURE("5"),
    TRANSIENT("4");

    fun headers(clientId: String): Map<String, String> = mapOf(
        "X-Apple-HKP" to selector,
        "X-Apple-Client-Name" to "OpalDesk",
        "X-Apple-Client-ID" to clientId,
    )

    fun pinDisplayHeaders(clientId: String): Map<String, String> =
        headers(clientId) + ("X-Apple-SupportedPINLengths" to "4")
}
