package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeMotionPolicyTest {
    @Test public void preservesContactEdgesAndIndependentWheelAndHover() {
        for (int action : new int[] {0, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12})
            assertTrue(NativeMotionPolicy.isSupportedAction(action));
        assertFalse(NativeMotionPolicy.isSupportedAction(4));
        assertFalse(NativeMotionPolicy.isSupportedAction(13));
        assertTrue(NativeMotionPolicy.isButtonEdge(11));
        assertTrue(NativeMotionPolicy.isButtonEdge(12));
        assertTrue(NativeMotionPolicy.isIndependentGeneric(8));
        assertFalse(NativeMotionPolicy.isIndependentGeneric(11));
        assertTrue(NativeMotionPolicy.isTerminal(1));
        assertTrue(NativeMotionPolicy.isTerminal(3));
        assertFalse(NativeMotionPolicy.isTerminal(6));
    }
    @Test public void onlyExactRejectedTerminalMayCancelAcceptedContact() {
        assertTrue(NativeMotionPolicy.canCancelRejectedTerminal(1, true, 42, 5, 0x2002, 42, 5, 0x2002));
        assertTrue(NativeMotionPolicy.canCancelRejectedTerminal(3, true, 42, 5, 0x2002, 42, 5, 0x2002));
        assertFalse(NativeMotionPolicy.canCancelRejectedTerminal(2, true, 42, 5, 0x2002, 42, 5, 0x2002));
        assertFalse(NativeMotionPolicy.canCancelRejectedTerminal(1, false, 42, 5, 0x2002, 42, 5, 0x2002));
        assertFalse(NativeMotionPolicy.canCancelRejectedTerminal(1, true, 42, 5, 0x2002, 41, 5, 0x2002));
        assertFalse(NativeMotionPolicy.canCancelRejectedTerminal(1, true, 42, 5, 0x2002, 42, 6, 0x2002));
        assertFalse(NativeMotionPolicy.canCancelRejectedTerminal(1, true, 42, 5, 0x2002, 42, 5, 0x1002));
    }

}
