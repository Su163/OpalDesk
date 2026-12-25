package io.github.lengsukq.opaldesk.daemon.platform;

/** Fixed diagnostic origins. Not a power permission or a wire-protocol field. */
public enum HostScreenPowerOrigin {
    HELPER_COMMAND, PHYSICAL_OFF_REQUEST, KERNEL_WAKE_MONITOR, EXTERNAL_DISPLAY_REMOVED,
    ALL_SURFACES_DETACHED, HELPER_DIED, DAEMON_SHUTDOWN, CRASH_RECOVERY,
    REMOTE_COMMAND, CAST_SESSION_ENDED, PROJECTION_RELEASED
}
