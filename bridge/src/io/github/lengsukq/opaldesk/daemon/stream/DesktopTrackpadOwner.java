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
            float hScroll, float vScroll, int buttons, int display, long gesture, long owner) {
        if (owner == 0L) { // Original phone trackpad / air-mouse contract.
            return bridge.inputAdapter.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttons, display, gesture);
        }
        if (display <= 0 || gesture <= 0L || owner == Long.MIN_VALUE || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(hScroll) || !Float.isFinite(vScroll)) return false;
        if (owner > 0L) {
            if (action != MotionEvent.ACTION_CANCEL && !PhonePreviewLockPolicy.isUnlocked(bridge.services)) return false;
            return bridge.projectionSessions.injectPhoneTrackpad(owner, display, gesture, action, x, y, hScroll, vScroll, buttons);
        }
        var ownership = DesktopOwnership.INSTANCE;
        var session = bridge.sessions.get(bridge.desktopSessionId);
        if (session == null) return false;
        synchronized (session.inputStateLock) {
            long renderer = token(session, bridge.desktopSessionId, display);
            return withRenderer(ownership, display, renderer, owner, () -> {
                if (action == MotionEvent.ACTION_CANCEL) {
                    if (session.mouseOwner != 3 || session.airMouseOwnerToken != gesture) return false;
                    bridge.inputAdapter.cancelProtocolMouseLocked(session); // Original contact identity, never a new target.
                    return true;
                }
                var geometry = session.readInputGeometry();
                if (geometry == null || geometry.displayId != display || !session.isInputGeometryCurrent(geometry)
                        || geometry.uniqueId == null || geometry.uniqueId.isEmpty()
                        || !geometry.uniqueId.equals(bridge.services.getDisplayUniqueId(display))
                        || !PhonePreviewLockPolicy.isUnlocked(bridge.services)) return false;
                return bridge.inputAdapter.injectHostTrackpadLocked(session, action, x, y, hScroll, vScroll, buttons, gesture);
            });
        }
    }

    static boolean withRenderer(DesktopOwnership gate, int display, long current, long scopedOwner, BooleanSupplier dispatch) {
        if (scopedOwner >= 0L || current <= 0L || scopedOwner != -current
                || !gate.beginDirectRemoteInput(display, current)) return false;
        try { return dispatch.getAsBoolean(); } finally { gate.endSurface(); }
    }
}
