package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScopedMouseContinuationTest {
    @Test public void acquiredRemoteFocusLetsTheSamePhysicalPressComplete() {
        int primary = MotionEvent.BUTTON_PRIMARY;
        assertTrue(ScopedMouseContinuation.permits(MotionEvent.ACTION_MOVE, true, primary, primary, true, true));
        assertTrue(ScopedMouseContinuation.permits(MotionEvent.ACTION_UP, true, primary, 0, true, true));
        assertFalse(ScopedMouseContinuation.permits(MotionEvent.ACTION_UP, true, primary, 0, true, false));
        assertTrue(ScopedMouseContinuation.permits(MotionEvent.ACTION_CANCEL, true, primary, 0, false, false));
    }

    @Test public void rejectsFreshInputUnknownFocusWrongContactAndFingerSwipe() {
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP,
                MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT, MotionEvent.ACTION_SCROLL}) {
            int primary = MotionEvent.BUTTON_PRIMARY;
            assertEquals(action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP,
                    ScopedMouseContinuation.permits(action, true, primary, primary, true, true));
            assertFalse(ScopedMouseContinuation.permits(action, false, primary, primary, true, true));
            assertFalse(ScopedMouseContinuation.permits(action, true, primary, primary, false, true));
            assertFalse(ScopedMouseContinuation.permits(action, true, primary, primary, true, false));
            assertFalse(ScopedMouseContinuation.permits(action, true, InputContract.TRACKPAD_TOUCH_SWIPE, primary, true, true));
            assertFalse(ScopedMouseContinuation.permits(action, true, primary, InputContract.TRACKPAD_TOUCH_SWIPE, true, true));
        }
        assertFalse(ScopedMouseContinuation.permits(MotionEvent.ACTION_CANCEL, false, 1, 0, false, false));
    }

    @Test public void nativeGestureMustMatchBothOwnerGenerationAndWireScope() {
        var session = new ActiveRemoteSession(1, 1, false, false, "", "", 0, "");
        session.mouseOwner = 3;
        session.airMouseOwnerToken = 8;
        assertFalse(DesktopTrackpadOwner.ownsContact(session, 8, -18, true)); // R4 cannot lend a contact.
        session.scopedHostMouseOwner = -18;
        session.scopedHostMouseFocusAware = true;
        assertTrue(DesktopTrackpadOwner.ownsContact(session, 8, -18, true));
        assertFalse(DesktopTrackpadOwner.ownsContact(session, 8, -18, false));
        assertFalse(DesktopTrackpadOwner.ownsContact(session, 9, -18, true));
        assertFalse(DesktopTrackpadOwner.ownsContact(session, 8, -19, true));
        PointerState.clearMouseState(session);
        assertEquals(0L, session.scopedHostMouseOwner);
        assertFalse(session.scopedHostMouseFocusAware);
        assertFalse(DesktopTrackpadOwner.ownsContact(session, 8, -18, true));
    }
}
