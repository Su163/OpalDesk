package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.SystemClock;
import android.view.MotionEvent;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.daemon.platform.RecentImeObservation;

/** Per-session sampling under inputStateLock. An accepted injection is not proof an IME handled the click. */
final class CastMouseTrace {
    private static final long SAMPLE_MS = 5_000L;
    private long nextSample, nextRejection;
    private int sampledButtons;

    boolean sample(int button, boolean down, Boolean accepted, long now) {
        boolean selected;
        if (down) {
            selected = now >= nextSample;
            if (selected) nextSample = now + SAMPLE_MS;
            if (selected) sampledButtons |= button;
            else sampledButtons &= ~button;
        } else {
            selected = (sampledButtons & button) != 0;
            sampledButtons &= ~button;
        }
        if (Boolean.FALSE.equals(accepted) && now >= nextRejection) {
            nextRejection = now + SAMPLE_MS;
            selected = true;
        }
        return selected;
    }

    static String band(float y, int height) {
        if (!Float.isFinite(y) || height < 2) return "unknown";
        if (y < height / 3f) return "upper";
        return y >= 2f * height / 3f ? "lower" : "middle";
    }

    static String transport(int backend) {
        if (backend == InputContract.INJECT_STATUS_SYSTEM) return "system";
        if (backend == InputContract.INJECT_STATUS_UHID) return "uhid";
        return backend == InputContract.INJECT_STATUS_BLOCKED ? "blocked" : "not_observed";
    }

    static void edge(ActiveRemoteSession s, OpalCastProtocol.MouseEventMsg msg, int display, String route,
            int backend, Boolean accepted, int requested, boolean hostTextFocus) {
        boolean down = msg.action == OpalCastProtocol.MOUSE_BUTTON_DOWN;
        if (!down && msg.action != OpalCastProtocol.MOUSE_BUTTON_UP) return;
        long now = SystemClock.uptimeMillis();
        if (!s.mouseTrace.sample(msg.actionButton, down, accepted, now)) return;
        String button = msg.actionButton == MotionEvent.BUTTON_PRIMARY ? "primary"
                : msg.actionButton == MotionEvent.BUTTON_SECONDARY ? "secondary" : "other";
        System.out.println("OPALDESK_DISPLAY_DIAG cast_mouse sid=" + s.sessionId
                + " scene=" + (s.standalone ? "standalone" : s.isMirror() ? "mirror" : "desktop")
                + " surfaceDisplay=" + s.inputTargetDisplayId() + " targetDisplay=" + display
                + " region=" + band(msg.y, s.height) + " button=" + button + " edge=" + (down ? "down" : "up")
                + " route=" + route + " requested=" + requested + " transport=" + transport(backend)
                + " accepted=" + (accepted == null ? "not_applicable" : accepted) + " hostTextFocus=" + hostTextFocus
                + " " + RecentImeObservation.describe(display, now));
    }
}
