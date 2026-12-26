package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;

import java.util.function.BooleanSupplier;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.platform.PhonePreviewLockPolicy;

/** A local peripheral controls one admitted renderer, not whichever display later reuses its number. */
final class DesktopTrackpadOwner {
    private DesktopTrackpadOwner() {}

    static long token(ActiveRemoteSession session, int desktop, int display) {
        if (session == null || session.sessionId != desktop || !session.isDesktopOn(display)
                || !session.setupComplete || session.sink == null || !session.sink.isActive()) return 0L;
        return DesktopOwnership.INSTANCE.remoteDesktopRendererGeneration(desktop, display);
    }

    static boolean dispatch(OpalCastCompositorBridge bridge, int action, float x, float y,
            float hScroll, float vScroll, int buttons, int display, long gesture, long owner,
            boolean focusAware, boolean sourceFocusLost) {
        if (sourceFocusLost && !focusAware) return false;
        if (owner == 0L) { // Original phone trackpad / air-mouse contract.
            return !focusAware && !sourceFocusLost && bridge.inputAdapter.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttons, display, gesture);
        }
        if (display <= 0 || gesture <= 0L || owner == Long.MIN_VALUE || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(hScroll) || !Float.isFinite(vScroll)) return false;
        if (owner > 0L) {
            return bridge.projectionSessions.injectPhoneTrackpad(owner, display, gesture, action, x, y, hScroll, vScroll, buttons, focusAware, sourceFocusLost);
        }
        var session = bridge.sessions.get(bridge.desktopSessionId);
        if (session == null) return false;
        synchronized (session.inputStateLock) {
            long renderer = token(session, bridge.desktopSessionId, display);
            return withRenderer(DesktopOwnership.INSTANCE, display, renderer, owner, () -> {
                boolean matching = ownsContact(session, gesture, owner, focusAware);
                if (action == MotionEvent.ACTION_CANCEL) {
                    if (!matching) return false;
                    bridge.inputAdapter.cancelProtocolMouseLocked(session);
                    return true;
                }
                if (session.mouseOwner == 3 && !matching) return false;
                if (!hasCurrentGeometry(bridge, session, display) || !PhonePreviewLockPolicy.isUnlocked(bridge.services)
                        || (sourceFocusLost && !ScopedMouseContinuation.permits(action, matching, session.mouseButtons,
                                buttons, true, PhoneOutputFocusPolicy.verifiedWorkspaceFocus(bridge.services, bridge.compositor, display)))) {
                    if (matching) bridge.inputAdapter.cancelProtocolMouseLocked(session);
                    return false;
                }
                boolean accepted = bridge.inputAdapter.injectHostTrackpadLocked(session, action, x, y, hScroll, vScroll, buttons, gesture);
                if (accepted && action == MotionEvent.ACTION_DOWN) {
                    session.scopedHostMouseOwner = owner;
                    session.scopedHostMouseFocusAware = focusAware;
                }
                if (sourceFocusLost && !accepted && ownsContact(session, gesture, owner, focusAware))
                    bridge.inputAdapter.cancelProtocolMouseLocked(session);
                return accepted;
            });
        }
    }

    static boolean workspaceHasFocus(OpalCastCompositorBridge bridge, int display, long owner) {
        if (display <= 0 || owner == 0L || owner == Long.MIN_VALUE) return false;
        if (owner > 0L) return bridge.projectionSessions.phoneTrackpadHasFocus(owner, display);
        var session = bridge.sessions.get(bridge.desktopSessionId);
        if (session == null) return false;
        synchronized (session.inputStateLock) {
            return withRenderer(DesktopOwnership.INSTANCE, display, token(session, bridge.desktopSessionId, display), owner,
                    () -> hasCurrentGeometry(bridge, session, display) && PhonePreviewLockPolicy.isUnlocked(bridge.services)
                            && PhoneOutputFocusPolicy.verifiedWorkspaceFocus(bridge.services, bridge.compositor, display));
        }
    }

    static boolean ownsContact(ActiveRemoteSession session, long gesture, long owner, boolean focusAware) {
        return session.mouseOwner == 3 && session.airMouseOwnerToken == gesture && session.scopedHostMouseOwner == owner
                && session.scopedHostMouseFocusAware == focusAware;
    }

    private static boolean hasCurrentGeometry(OpalCastCompositorBridge bridge, ActiveRemoteSession session, int display) {
        var geometry = session.readInputGeometry();
        return geometry != null && geometry.displayId == display && session.isInputGeometryCurrent(geometry)
                && PhoneOutputFocusPolicy.matchesChild(geometry.uniqueId, bridge.services.getDisplayUniqueId(display));
    }

    static boolean withRenderer(DesktopOwnership gate, int display, long current, long scopedOwner, BooleanSupplier dispatch) {
        if (scopedOwner >= 0L || current <= 0L || scopedOwner != -current
                || !gate.beginDirectRemoteInput(display, current)) return false;
        try { return dispatch.getAsBoolean(); } finally { gate.endSurface(); }
    }
}
