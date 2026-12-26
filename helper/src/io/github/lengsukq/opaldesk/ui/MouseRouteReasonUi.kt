package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

internal fun mouseRouteReasonRes(code: Int): Int? = when (code) {
    BridgeProtocol.MouseRouteReason.COMPOSITE_SHUNT_ACTIVE -> R.string.display_mouse_reason_composite_active
    BridgeProtocol.MouseRouteReason.COMPOSITE_SHUNT_UNSUPPORTED -> R.string.display_mouse_reason_composite_unsupported
    BridgeProtocol.MouseRouteReason.SYSTEM_REFUSED -> R.string.display_mouse_reason_system_refused
    BridgeProtocol.MouseRouteReason.OCCUPIED_BY_OTHER_DISPLAY -> R.string.display_mouse_reason_occupied
    BridgeProtocol.MouseRouteReason.READBACK_EMPTY -> R.string.display_mouse_reason_readback_empty
    BridgeProtocol.MouseRouteReason.READBACK_PENDING -> R.string.display_mouse_reason_readback_pending
    BridgeProtocol.MouseRouteReason.READBACK_UNAVAILABLE -> R.string.display_mouse_reason_readback_unavailable
    BridgeProtocol.MouseRouteReason.CLEANUP_REFUSED -> R.string.display_mouse_reason_cleanup_refused
    BridgeProtocol.MouseRouteReason.NO_EXTERNAL_TARGET -> R.string.display_mouse_reason_no_target
    else -> null
}
