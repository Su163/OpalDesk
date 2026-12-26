package io.github.lengsukq.opaldesk.daemon.stream;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PhoneOutputFocusTest {
    @Test public void onlyCurrentOutputAndItsWorkspaceMayRetainPreviewWhenPhoneFocusMoves() {
        assertFalse(PhoneOutputFocusPolicy.belongsToOutput(-1, 30, true, new int[]{31,32}));
        assertFalse(PhoneOutputFocusPolicy.belongsToOutput(0, 30, true, new int[]{31,32}));
        assertTrue(PhoneOutputFocusPolicy.belongsToOutput(30, 30, false, new int[]{}));
        assertTrue(PhoneOutputFocusPolicy.belongsToOutput(31, 30, true, new int[]{31,32}));
        assertFalse(PhoneOutputFocusPolicy.belongsToOutput(31, 30, false, new int[]{31,32}));
        assertFalse(PhoneOutputFocusPolicy.belongsToOutput(33, 30, true, new int[]{31,32}));
    }
    @Test public void reusedNumericChildDisplayDoesNotProveIdentity() {
        assertTrue(PhoneOutputFocusPolicy.matchesChild("owned-31", "owned-31"));
        assertFalse(PhoneOutputFocusPolicy.matchesChild("owned-31", "new-31"));
        assertFalse(PhoneOutputFocusPolicy.matchesChild("owned-31", null));
        assertFalse(PhoneOutputFocusPolicy.matchesChild("", ""));
        assertFalse(PhoneOutputFocusPolicy.matchesChild(null, null));
    }
}
