package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

/** Global Android focus on this projected workspace is not loss of the phone page. */
final class PhoneOutputFocusPolicy {
    private PhoneOutputFocusPolicy() {}

    /** Narrower than preview's visibility heuristic: require a live attachment and real VD identity.
     * DesktopOwnership excludes another workspace; callers hold its admitted renderer operation. */
    static boolean verifiedWorkspaceFocus(AndroidServices services, CompositorEngine compositor, int display) {
        int focused = services.readFocusedRootDisplayId();
        if (focused <= 0 || display <= 0) return false;
        if (focused == display) return true;
        if (compositor == null || !belongsToOutput(focused, display, true, compositor.liveWindowDisplayIds())) return false;
        String actual = services.getDisplayUniqueId(focused);
        return matchesChild(compositor.attachedWindowDisplayUniqueId(focused), actual);
    }

    static boolean matchesChild(String expected, String actual) {
        return expected != null && !expected.isEmpty() && expected.equals(actual);
    }

    static boolean belongsToOutput(int focused, int id, boolean workspace, int[] windowDisplays) {
        if (focused <= 0 || id <= 0) return false;
        if (focused == id) return true;
        if (workspace) {
            for (int windowDisplay : windowDisplays) if (focused == windowDisplay) return true;
        }
        return false;
    }
}
