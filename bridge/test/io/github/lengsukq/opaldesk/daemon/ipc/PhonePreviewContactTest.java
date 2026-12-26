package io.github.lengsukq.opaldesk.daemon.ipc;

import static org.junit.Assert.*;
import static android.view.MotionEvent.*;
import org.junit.Test;

public final class PhonePreviewContactTest {
    @Test public void normalSingleAndMultiPointerLifecycle() {
        assertTrue(PhonePreviewContact.validContacts(ACTION_DOWN, 0, new int[]{}, new int[]{7}));
        assertTrue(PhonePreviewContact.validContacts(ACTION_POINTER_DOWN, 0, new int[]{7}, new int[]{3,7}));
        assertTrue(PhonePreviewContact.validContacts(ACTION_MOVE, 0, new int[]{3,7}, new int[]{7,3}));
        assertTrue(PhonePreviewContact.validContacts(ACTION_POINTER_UP, 1, new int[]{3,7}, new int[]{7,3}));
        assertTrue(PhonePreviewContact.validContacts(ACTION_UP, 0, new int[]{7}, new int[]{7}));
    }
    @Test public void staleMissingDuplicateAndUnexpectedContactsAreRejected() {
        assertFalse(PhonePreviewContact.validContacts(ACTION_MOVE, 0, new int[]{}, new int[]{0}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_DOWN, 0, new int[]{1}, new int[]{2}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_POINTER_DOWN, 1, new int[]{1}, new int[]{1,1}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_POINTER_DOWN, 0, new int[]{1}, new int[]{1,2}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_MOVE, 0, new int[]{1,2}, new int[]{1,3}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_UP, 0, new int[]{2}, new int[]{1}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_DOWN, 0, new int[]{}, new int[]{-1}));
        assertFalse(PhonePreviewContact.validContacts(ACTION_DOWN, 0, new int[]{}, new int[]{32}));
    }
}
