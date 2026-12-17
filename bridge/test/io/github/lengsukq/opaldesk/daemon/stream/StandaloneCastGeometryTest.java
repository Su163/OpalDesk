package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import org.junit.Test;

import static org.junit.Assert.*;

public class StandaloneCastGeometryTest {
    private static final StandaloneCastGeometry REQUESTED = new StandaloneCastGeometry(848, 1680, 280);
    private static final StandaloneCastGeometry EFFECTIVE = new StandaloneCastGeometry(1088, 2160, 359);

    private static OpalCastProtocol.ResizeConfig config(int w, int h, int dpi, int fps, int bitrate) {
        return new OpalCastProtocol.ResizeConfig(w, h, dpi, fps, bitrate,
                OpalCastProtocol.DISPLAY_MODE_UNCHANGED, 0xFF);
    }

    @Test public void fpsBitrateAndCodecRecoveryKeepAndroidGeometryUnlessExplicitlyChanged() {
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 3000, 0)));
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 0, 5000)));
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 6000, 8000)));
    }

    @Test public void dpiOnlyAndPartialUpdatesReuseReceiverDimensionsNotSupersampledPixels() {
        assertEquals(new StandaloneCastGeometry(848, 1680, 200),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 200, 0, 0)));
        assertEquals(new StandaloneCastGeometry(800, 1680, 0),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(800, 0, 0, 0, 0)));
        assertEquals(new StandaloneCastGeometry(912, 1520, 300),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(912, 1520, 300, 0, 0)));
    }

    @Test public void lowResolutionRecoveryPreservesApproximateLogicalShortEdge() {
        assertSame(EFFECTIVE, EFFECTIVE.limitedForRecovery(2160));
        StandaloneCastGeometry recovery = EFFECTIVE.limitedForRecovery(1920);
        assertEquals(1920, recovery.height);
        assertEquals(0, recovery.width % 8);
        assertEquals(EFFECTIVE.width * 160f / EFFECTIVE.dpi, recovery.width * 160f / recovery.dpi, 1f);
    }

    @Test public void compactMacDpiRemainsLowerAfterPhoneSupersamplingWithoutChangeInPixelBudget() {
        int[] oldSpec = DisplayGeometryUtil.resolveStandaloneStreamSpec(848, 1680, 320, 1440, 3200, 560, 100);
        int[] newSpec = DisplayGeometryUtil.resolveStandaloneStreamSpec(848, 1680, 280, 1440, 3200, 560, 100);
        assertEquals(oldSpec[0], newSpec[0]);
        assertEquals(oldSpec[1], newSpec[1]);
        float oldLogicalWidth = oldSpec[0] * 160f / oldSpec[2];
        float newLogicalWidth = newSpec[0] * 160f / newSpec[2];
        assertTrue(oldLogicalWidth * 1.13f < newLogicalWidth);
        assertTrue(newLogicalWidth >= 460f && newLogicalWidth < 500f);
    }
}
