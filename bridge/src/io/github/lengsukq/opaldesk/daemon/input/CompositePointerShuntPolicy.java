package io.github.lengsukq.opaldesk.daemon.input;

/**
 * Pure opt-in matrix for routing a composite mouse+joystick device through the helper.
 * Every condition is fail-closed: no target, local pin, rescue, native routing or cast wins.
 */
public final class CompositePointerShuntPolicy {
    private CompositePointerShuntPolicy() {}

    public static boolean allowsShunt(
            boolean activeExternalTarget,
            boolean targetModeExternal,
            boolean wiredPhysicalTarget,
            boolean helperShuntReady,
            boolean injectionSupported,
            boolean localDesktopPinned,
            boolean remoteDesktopActive,
            boolean nativeRoutingActive,
            boolean globalRoutingActive) {
        return activeExternalTarget && targetModeExternal && wiredPhysicalTarget
                && helperShuntReady && injectionSupported
                && !localDesktopPinned && !remoteDesktopActive
                && !nativeRoutingActive && !globalRoutingActive;
    }
}
