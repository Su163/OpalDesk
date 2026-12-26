package io.github.lengsukq.opaldesk.daemon.ipc;

import org.junit.Test;
import static org.junit.Assert.*;

public class TrackpadParcelContractTest {
    @Test public void onlyWholeKnownSuffixesAreAccepted() {
        for (int size = 0; size <= 32; size++)
            assertEquals(size == 0 || size == 12 || size == 20 || size == 24,
                    TrackpadParcelContract.validSize(size));
    }

    @Test public void legacyAndMalformedScopesCannotDeclareFocusLoss() {
        for (int size : new int[]{0, 12, 20, 24}) {
            for (long owner : new long[]{0L, Long.MIN_VALUE, -17L, 42L}) {
                for (int lost : new int[]{-1, 0, 1, 2}) {
                    boolean expected = size < 20 ? owner == 0L && lost == 0
                            : owner != 0L && owner != Long.MIN_VALUE && (lost == 0 || (size == 24 && lost == 1));
                    assertEquals(expected, TrackpadParcelContract.validScope(size, owner, lost));
                }
            }
        }
    }
}
