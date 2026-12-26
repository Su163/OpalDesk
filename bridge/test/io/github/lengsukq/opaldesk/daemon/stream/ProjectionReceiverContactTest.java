package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionReceiverContactTest {
    @Test public void receiverDragRejectsPhoneMouseAndStaleReleaseBothDirections() {
        var owner = new ProjectionReceiverContact();
        assertTrue(owner.begin(false, MotionEvent.ACTION_DOWN, 20, false));
        assertFalse(owner.allowsPhone(false, false, false));
        assertFalse(owner.begin(true, MotionEvent.ACTION_DOWN, 21, false));
        assertFalse(owner.begin(false, MotionEvent.ACTION_CANCEL, 19, false));
        assertTrue(owner.active());
        assertTrue(owner.begin(false, MotionEvent.ACTION_UP, 20, false));
        owner.finish(MotionEvent.ACTION_UP, true);
        assertTrue(owner.allowsPhone(false, false, false));
        assertFalse(owner.begin(true, MotionEvent.ACTION_DOWN, 22, true));
        assertFalse(owner.begin(false, MotionEvent.ACTION_CANCEL, 20, true));
        assertFalse(owner.begin(false, MotionEvent.ACTION_MOVE, 20, false));
        assertFalse(owner.allowsPhone(false, false, true));
        assertFalse(owner.allowsPhone(true, false, false));
        assertTrue(owner.allowsPhone(false, true, true));
    }

    @Test public void failedReceiverDownDoesNotHoldExclusiveOwnership() {
        var owner = new ProjectionReceiverContact();
        assertTrue(owner.begin(true, MotionEvent.ACTION_DOWN, 10, false));
        owner.finish(MotionEvent.ACTION_DOWN, false);
        assertTrue(owner.allowsPhone(false, false, false));
        assertTrue(owner.begin(false, MotionEvent.ACTION_DOWN, 11, false));
        assertTrue(owner.begin(false, MotionEvent.ACTION_UP, 11, false));
        owner.finish(MotionEvent.ACTION_UP, false);
        assertTrue(owner.begin(true, MotionEvent.ACTION_DOWN, 12, false));
        owner.finish(MotionEvent.ACTION_CANCEL, false);
        assertTrue(owner.allowsPhone(false, false, false));
    }
}
