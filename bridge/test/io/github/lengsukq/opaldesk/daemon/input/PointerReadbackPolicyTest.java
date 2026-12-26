package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;

import static org.junit.Assert.*;

public class PointerReadbackPolicyTest {
    @Test public void noNodeAndUnknownReadbackAreUnavailable() {
        assertNull(new PointerReadbackPolicy.Accumulator().result());
        PointerReadbackPolicy.Accumulator unavailable = new PointerReadbackPolicy.Accumulator();
        unavailable.observe(null);
        assertNull(unavailable.result());
    }

    @Test public void emptyAssociationIsRealReadbackNotUnavailable() {
        PointerReadbackPolicy.Accumulator empty = new PointerReadbackPolicy.Accumulator();
        empty.observe(-1);
        assertEquals(Integer.valueOf(-1), empty.result());
        PointerReadbackPolicy.Accumulator bound = new PointerReadbackPolicy.Accumulator();
        bound.observe(7);
        bound.observe(7);
        assertEquals(Integer.valueOf(7), bound.result());
    }

    @Test public void divergentNodesAreAmbiguousAndNeverAnAssociation() {
        PointerReadbackPolicy.Accumulator mixed = new PointerReadbackPolicy.Accumulator();
        mixed.observe(-1);
        mixed.observe(7);
        assertNull(mixed.result());
    }
}
