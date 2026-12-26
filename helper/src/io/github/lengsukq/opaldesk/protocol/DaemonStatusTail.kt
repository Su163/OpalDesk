package io.github.lengsukq.opaldesk.protocol

/** A missing optional tail is an old daemon, never a fabricated route failure. */
internal fun readMouseRouteReasonTail(dataAvail: Int, readInt: () -> Int): Int =
    if (dataAvail >= Int.SIZE_BYTES) readInt() else BridgeProtocol.MouseRouteReason.UNKNOWN
