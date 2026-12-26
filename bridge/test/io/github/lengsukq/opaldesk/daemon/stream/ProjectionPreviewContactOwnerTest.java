package io.github.lengsukq.opaldesk.daemon.stream;

import static android.view.MotionEvent.*;
import static org.junit.Assert.*;

import org.junit.Test;

public final class ProjectionPreviewContactOwnerTest {
    @Test public void failedUpRequiresCompensatingCancelOfOriginalOwner() {
        var owner = new ProjectionPreviewContactOwner();
        assertTrue(owner.begin(1,ACTION_DOWN,false));
        owner.finish(ACTION_DOWN,true);
        assertTrue(owner.begin(1,ACTION_UP,false));
        owner.finish(ACTION_UP,false);
        assertTrue(owner.active());
        assertFalse(owner.begin(2,ACTION_DOWN,false));
        assertFalse(owner.begin(2,ACTION_CANCEL,false));
        assertTrue(owner.begin(1,ACTION_CANCEL,false));
        owner.finish(ACTION_CANCEL,false);
        assertFalse(owner.begin(1,ACTION_CANCEL,false));
        assertTrue(owner.begin(2,ACTION_DOWN,false));
    }

    @Test public void activeReceiverAndFailedDownDoNotCreateLocalOwnership() {
        var owner = new ProjectionPreviewContactOwner();
        assertFalse(owner.begin(1,ACTION_DOWN,true));
        assertFalse(owner.begin(1,ACTION_MOVE,false));
        assertTrue(owner.begin(1,ACTION_DOWN,false));
        owner.finish(ACTION_DOWN,false);
        assertFalse(owner.active());
        assertTrue(owner.begin(2,ACTION_DOWN,false));
    }
}
