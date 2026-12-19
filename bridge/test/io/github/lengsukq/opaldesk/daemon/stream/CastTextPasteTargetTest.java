package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static io.github.lengsukq.opaldesk.daemon.stream.ClipboardSyncService.TextCommitOutcome.TARGET_CHANGED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CastTextPasteTargetTest {
    @Test public void changingFocusedWindowAbortsBeforeKeyDispatch() {
        var window = new AtomicReference<>(window(1));
        var paste = CastTextPasteTarget.capture(desktop(), window::get, () -> false, null);
        window.set(window(2));
        assertEquals(TARGET_CHANGED, paste.get());
    }

    @Test public void replacingTaskInSameWindowAbortsBeforeKeyDispatch() {
        var window = window(1);
        var paste = CastTextPasteTarget.capture(desktop(), () -> window, () -> false, null);
        window.taskId++;
        assertEquals(TARGET_CHANGED, paste.get());
    }

    @Test public void displayReuseAbortsBeforeKeyDispatch() {
        var desktop = desktop();
        var paste = CastTextPasteTarget.capture(desktop, () -> null, () -> false, null);
        desktop.vdUniqueId = "replacement-display";
        assertEquals(TARGET_CHANGED, paste.get());
    }

    @Test public void neverPastesPrimaryClipboardIntoKnownSecondaryUser() {
        var clone = new ActiveRemoteSession(1, 0, true, false, "example.window", "", 999, "Windows");
        clone.displayId = 2;
        assertNull(CastTextPasteTarget.capture(clone, () -> null, () -> false, null));
    }

    private static ActiveRemoteSession desktop() {
        var session = new ActiveRemoteSession(1, 0, false, false, "", "", 0, "Windows");
        session.displayId = 2;
        session.vdUniqueId = "test-display";
        return session;
    }

    private static WindowSession window(int id) {
        var window = new WindowSession(id, "example.window", "", "", new IntRect(0, 0, 800, 600), 800, 600, 200, 0L);
        window.state = BridgeProtocol.STATE_LIVE;
        window.displayId = id + 3;
        window.taskId = id + 100;
        return window;
    }
}
