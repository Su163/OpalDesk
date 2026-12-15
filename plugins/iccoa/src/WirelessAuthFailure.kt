package io.github.lengsukq.opaldesk.extensions.iccoa

import io.github.lengsukq.opaldesk.extensions.iccoa.IccoaHandshakeException.Reason
import java.io.EOFException
import java.net.BindException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException

/** Never emit the peer address, the pairing code, or the exception message. */
internal fun wirelessAuthFailure(error: Exception, quick: Boolean): String = when (error) {
    is IccoaHandshakeException -> when (error.reason) {
        Reason.PIN_MAC -> "iccoa_pin_proof"
        Reason.TRUSTED_IDENTITY_MISMATCH -> "iccoa_identity_changed"
        Reason.AGREEMENT_SIGNATURE -> "iccoa_signature"
        Reason.RESPONSE_RESULT -> {
            val action = IccoaFailurePolicy.authentication("read-response", quick, error)
            if (action == IccoaCloseReason.NORMAL_REQUIRED) "saved_pair" else "iccoa_rejected"
        }
        else -> "iccoa_protocol"
    }
    is BindException -> "iccoa_bind"
    is ConnectException, is NoRouteToHostException -> "iccoa_connect"
    is SocketTimeoutException -> "iccoa_timeout"
    is EOFException, is SocketException -> "iccoa_interrupted"
    else -> "authentication"
}
