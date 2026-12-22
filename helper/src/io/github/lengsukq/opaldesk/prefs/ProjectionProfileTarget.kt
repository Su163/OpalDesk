package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/** Plugin projection owns a virtual desktop, even with no native Cast peer connected. */
internal fun RemoteStreamStatus.projectionProfileTarget(
    previous: DisplayTargetIdentity,
    rendererDisplayId: Int,
    pluginId: String?,
    profiles: List<WorkspaceProfileConfig>,
): DisplayTargetIdentity {
    if (!hasActiveProjectionDesktop || rendererDisplayId != desktopDisplayId) return previous
    val explicitLegacySlot = profiles.firstOrNull { previous.key in it.boundTargets }?.id
    return DisplayTargetIdentity("projection:${pluginId ?: "desktop"}", pluginId ?: "投屏设备", explicitLegacySlot ?: 3)
}
