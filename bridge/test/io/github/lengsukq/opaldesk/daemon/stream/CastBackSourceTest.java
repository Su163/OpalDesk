package io.github.lengsukq.opaldesk.daemon.stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CastBackSourceTest {
    private static ActiveRemoteSession session(boolean standalone, boolean companion) {
        return new ActiveRemoteSession(9, 1, standalone, companion, "", "", 0, "");
    }

    @Test public void replacedClosedCompanionAndInactiveDesktopCannotFallBackToFocusedWindow() {
        ActiveRemoteSession desktop = session(false, false);
        assertTrue(CastSystemActions.ownsBackSource(desktop, desktop, 9));
        assertFalse(CastSystemActions.ownsBackSource(desktop, desktop, 12));
        assertFalse(CastSystemActions.ownsBackSource(desktop, session(false, false), 9));
        assertFalse(CastSystemActions.ownsBackSource(desktop, null, 9));
        desktop.closed = true;
        assertFalse(CastSystemActions.ownsBackSource(desktop, desktop, 9));
        ActiveRemoteSession companion = session(false, true);
        assertFalse(CastSystemActions.ownsBackSource(companion, companion, 9));
    }

    @Test public void registeredMirrorAndStandaloneKeepTheirOwnInputTarget() {
        ActiveRemoteSession standalone = session(true, false);
        assertTrue(CastSystemActions.ownsBackSource(standalone, standalone, 12));
        ActiveRemoteSession mirror = session(false, false);
        mirror.displayMode = OpalCastProtocol.DISPLAY_MODE_MIRROR;
        assertTrue(CastSystemActions.ownsBackSource(mirror, mirror, 12));
        assertFalse(CastSystemActions.ownsBackSource(mirror, session(false, false), 9));
    }
}
