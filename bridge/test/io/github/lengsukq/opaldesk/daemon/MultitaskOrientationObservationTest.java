package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.MultitaskOrientationObservation;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import java.io.File;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class MultitaskOrientationObservationTest {
    private static final String APP = "com.example.notes";
    private static final String PLAYER = APP + "/.Player";
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private CompositorEngine engine;
    private DaemonConfig config;
    private CompositorEngineTest.RecordingDriver driver;
    private WindowSession ws;
    private IntRect original;

    @Before public void setUp() {
        config = new DaemonConfig(new File(tmp.getRoot(), "orientation.conf"));
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        config.updateDisplayPrefs(-1, -1, -1, -1, 0);
        driver = new CompositorEngineTest.RecordingDriver();
        engine = new CompositorEngine(config, new VirtualDisplayPool(driver, 4, false),
                new CompositorEngineTest.FakeRuntime(), null);
        int id = engine.openOrFocusWindow(APP, "", 0, 0, 0, 0);
        engine.updateWindowFrame(id, 200, 160, 1000, 760, BridgeProtocol.PRES_FLOATING);
        engine.attachWindowSurface(id, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        ws = engine.getWindowSnapshot(id);
        original = ws.frame;
    }
    private boolean fit(String mode) {
        return engine.updateWindowFrame(ws.windowId, 416, 130, 1900, 1160, mode);
    }
    private MultitaskOrientationObservation enter() {
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_AREA));
        MultitaskOrientationObservation target = engine.captureMultitaskOrientationTargets().get(ws.taskId);
        assertNotNull(target);
        return target;
    }
    private boolean observe(MultitaskOrientationObservation target, String key, int request, boolean runtime) {
        return engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId, ws.userId, APP, key, request, runtime);
    }
    private boolean jsonDirection(int direction) {
        return ws.toJson().contains("\"appOrientationDirection\":" + direction);
    }

    @Test public void globalFollowOffStillObservesManagedSlotWithoutResizing() {
        assertFalse(engine.shouldObserveAppOrientation());
        assertTrue(engine.captureMultitaskOrientationTargets().isEmpty());
        MultitaskOrientationObservation target = enter();
        assertTrue(engine.shouldObserveAppOrientation());
        assertFalse(config.isFollowAppOrientation());
        IntRect frame = ws.frame;
        int width = ws.contentWidth, height = ws.contentHeight, resizes = driver.resizeCount;
        long seq = engine.getStateSeq();
        assertTrue(observe(target, PLAYER, 6, true));
        assertTrue(jsonDirection(2));
        assertEquals(seq + 1, engine.getStateSeq());
        assertEquals(frame, ws.frame);
        assertEquals(width, ws.contentWidth);
        assertEquals(height, ws.contentHeight);
        assertEquals(resizes, driver.resizeCount);
        assertEquals(Integer.MIN_VALUE, ws.orientationRequest);
        assertFalse(engine.onAppOrientationRequested(ws.taskId, ws.displayId, PLAYER, 1, true));
    }

    @Test public void runtimeDirectionChangesDoNotCreateResizeFeedbackOrManifestOverride() {
        MultitaskOrientationObservation target = enter();
        int resizes = driver.resizeCount;
        assertTrue(observe(target, PLAYER, 6, true));
        long seq = engine.getStateSeq();
        assertFalse(observe(target, PLAYER, 1, false));
        assertFalse(observe(target, PLAYER, 6, true));
        assertEquals(seq, engine.getStateSeq());
        assertTrue(observe(target, PLAYER, 0, true)); // Same direction, different fixed request.
        assertEquals(seq, engine.getStateSeq());
        assertTrue(observe(target, PLAYER, 1, true));
        assertTrue(jsonDirection(1));
        assertTrue(observe(target, APP + "/.Home", -1, false));
        assertTrue(jsonDirection(0));
        assertEquals(seq + 2, engine.getStateSeq());
        assertEquals(resizes, driver.resizeCount);
    }

    @Test public void leaveAndReenterRejectsOldOwnerAndPreservesOrdinaryGeometry() {
        MultitaskOrientationObservation target = enter();
        assertTrue(observe(target, PLAYER, 6, true));
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_RESTORE));
        assertEquals(original, ws.frame);
        assertFalse(ws.toJson().contains("\"appOrientationDirection\""));
        assertFalse(engine.shouldObserveAppOrientation());
        assertFalse(observe(target, PLAYER, 1, true));
        MultitaskOrientationObservation next = enter();
        assertFalse(observe(target, PLAYER, 1, true));
        assertTrue(observe(next, PLAYER, 1, true));
        assertTrue(jsonDirection(1));
    }

    @Test public void manualOverrideAndGlobalRestoreKeepIndependentSlotEvidence() {
        ws.manualOrientationOverride = true;
        MultitaskOrientationObservation target = enter();
        int resizes = driver.resizeCount;
        assertTrue(observe(target, PLAYER, 6, true));
        assertTrue(ws.manualOrientationOverride);
        assertTrue(jsonDirection(2));
        engine.restoreAutomaticOrientationWindows();
        assertTrue(jsonDirection(2));
        assertEquals(resizes, driver.resizeCount);
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_RESTORE));
        assertEquals(original, ws.frame);
        assertTrue(ws.manualOrientationOverride);
        assertFalse(ws.toJson().contains("\"appOrientationDirection\""));
    }

    @Test public void wrongTaskDisplayRootProfileOrActivityCannotPoisonSlot() {
        MultitaskOrientationObservation target = enter();
        long seq = engine.getStateSeq();
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId + 1, ws.displayId, 0, APP, PLAYER, 6, true));
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId + 1, 0, APP, PLAYER, 6, true));
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId, -1, APP, PLAYER, 6, true));
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId, 10, APP, PLAYER, 6, true));
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId, 0, null, PLAYER, 6, true));
        assertFalse(engine.onMultitaskAppOrientationObserved(target, ws.taskId, ws.displayId, 0, "other.pkg", PLAYER, 6, true));
        assertFalse(observe(target, "other.pkg/.Dialog", 6, true));
        assertEquals(seq, engine.getStateSeq());
        assertFalse(ws.toJson().contains("\"appOrientationDirection\""));
    }

    @Test public void attachmentAndTaskConfirmationChangesInvalidateOldObservation() {
        MultitaskOrientationObservation target = enter();
        assertTrue(observe(target, PLAYER, 6, true));
        ws.surfaceGeneration++;
        assertFalse(observe(target, PLAYER, 1, true));
        assertFalse(ws.toJson().contains("\"appOrientationDirection\""));
        MultitaskOrientationObservation fresh = engine.captureMultitaskOrientationTargets().get(ws.taskId);
        assertTrue(observe(fresh, PLAYER, 1, true));
        ws.taskConfirmedDisplayId = -1;
        assertTrue(engine.captureMultitaskOrientationTargets().isEmpty());
        assertFalse(observe(fresh, PLAYER, 6, true));
        assertFalse(ws.toJson().contains("\"appOrientationDirection\""));
    }

    @Test public void initialSlotEntryRequestsOneSnapshotEvenWhenFrameIsUnchanged() {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        engine.setMultitaskOrientationRefresh(requests::incrementAndGet);
        assertTrue(engine.updateWindowFrame(ws.windowId, original.left, original.top, original.right, original.bottom,
                BridgeProtocol.PRES_MULTITASK_AREA));
        assertEquals(original, ws.frame);
        assertEquals(1, requests.get());
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_AREA));
        assertEquals(1, requests.get()); // Repeated/changed fit cannot drive another observation.
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_RESTORE));
        assertEquals(1, requests.get());
        assertTrue(fit(BridgeProtocol.PRES_MULTITASK_AREA));
        assertEquals(2, requests.get());
    }

    @Test public void stageAndOrdinaryPathsAreNotObservedWhenGlobalFollowDisabled() {
        assertTrue(fit(BridgeProtocol.PRES_STAGE_AREA));
        assertFalse(engine.shouldObserveAppOrientation());
        assertTrue(engine.captureMultitaskOrientationTargets().isEmpty());
        assertFalse(engine.onAppOrientationRequested(ws.taskId, ws.displayId, PLAYER, 6, true));
        assertTrue(fit(BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(original, ws.frame);
    }
}
