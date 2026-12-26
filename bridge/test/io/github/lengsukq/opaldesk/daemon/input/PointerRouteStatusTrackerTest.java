package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.*;

public class PointerRouteStatusTrackerTest {
    @Test public void aggregateKeepsTheMostActionableReason() {
        PointerRouteStatusTracker tracker = new PointerRouteStatusTracker();
        tracker.report("mouse", PointerRouteReason.POINTER_ROUTED);
        assertEquals(PointerRouteReason.POINTER_ROUTED, tracker.current());
        tracker.report("combo", PointerRouteReason.COMPOSITE_SHUNT_ACTIVE);
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_ACTIVE, tracker.current());
        tracker.report("combo", PointerRouteReason.COMPOSITE_SHUNT_UNSUPPORTED);
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_UNSUPPORTED, tracker.current());
    }

    @Test public void retainDropsDevicesThatAreNoLongerRelevant() {
        PointerRouteStatusTracker tracker = new PointerRouteStatusTracker();
        tracker.report("mouse", PointerRouteReason.COMPOSITE_SHUNT_ACTIVE);
        tracker.retain(Collections.singleton("unrelated"));
        assertEquals(PointerRouteReason.UNKNOWN, tracker.current());
        assertEquals(0, tracker.size());
    }

    @Test public void deviceMapIsBounded() {
        PointerRouteStatusTracker tracker = new PointerRouteStatusTracker();
        for (int i = 0; i < 300; i++) tracker.report("device-" + i, PointerRouteReason.READBACK_PENDING);
        assertEquals(128, tracker.size());
    }
}
