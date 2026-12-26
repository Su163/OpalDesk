package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;

import static org.junit.Assert.*;

public class CompositePointerShuntPolicyTest {
    @Test public void onlyTheFullyArmedWiredTargetQualifies() {
        assertTrue(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, true, false, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                false, true, true, true, true, false, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, false, true, true, true, false, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, false, true, true, false, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, false, true, false, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, false, false, false, false, false));
    }

    @Test public void localRescueNativeAndCastConditionsAllFailClosed() {
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, true, true, false, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, true, false, true, false, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, true, false, false, true, false));
        assertFalse(CompositePointerShuntPolicy.allowsShunt(
                true, true, true, true, true, false, false, false, true));
    }
}
