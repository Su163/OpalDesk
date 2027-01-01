package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

/**
 * Sends one retention command for an already-observed live window. The daemon remains the
 * authority: it rechecks the binding, protection source and state before changing anything.
 * Callers must dispatch this off the UI thread and refresh the scene after a successful reply.
 */
internal fun BridgeClient.changeWindowRetentionSync(
    windowId: Int,
    windowGeneration: Long,
    command: Int,
    grant: DesktopRenderGrant? = DesktopSessionCoordinator.commandGrant(),
): Boolean {
    if (windowId <= 0 || windowGeneration < 0 || grant == null || !DesktopSessionCoordinator.isCurrent(grant)) return false
    val code = if (command == BridgeProtocol.RetentionCommand.RELEASE_AFTER_CONSENT)
        BridgeProtocol.Tx.RELEASE_LOCKED_WINDOW else BridgeProtocol.Tx.SET_WINDOW_PROTECTION
    val svc = grant.takeIf { DesktopSessionCoordinator.isCurrent(it) }?.daemon ?: return false
    return transact(
        svc, code, oneway = false,
        writeArgs = { d ->
            d.writeDesktopGrant(grant)
            d.writeInt(windowId)
            d.writeLong(windowGeneration)
            d.writeInt(command)
        },
    ) { it.readInt() == 1 } ?: false
}
