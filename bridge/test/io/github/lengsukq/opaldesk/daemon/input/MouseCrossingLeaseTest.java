package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import io.github.lengsukq.opaldesk.input.MouseCrossing;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class MouseCrossingLeaseTest {
    private final NativeMouse nativeMouse = new NativeMouse();
    private final FakeDelayScheduler delays = new FakeDelayScheduler();
    private ExternalMouseRouter router;
    private boolean rendererCurrent = true;

    private static final class FakeDelayScheduler implements ExternalMouseRouter.DelayScheduler {
        final Map<Runnable, Long> tasks = new LinkedHashMap<>();
        long millis;
        @Override public void postDelayed(Runnable task, long delayMs) { tasks.put(task, delayMs); }
        @Override public void removeCallbacks(Runnable task) { tasks.remove(task); }
        @Override public long monotonicNanos() { return TimeUnit.MILLISECONDS.toNanos(millis); }

        Runnable onlyTask() {
            assertEquals(1, tasks.size());
            return tasks.keySet().iterator().next();
        }

        void runNext() {
            Runnable task = onlyTask();
            millis += tasks.remove(task);
            task.run();
        }
    }

    private static final class NativeMouse extends TestPointerSynthesizer {
        final Map<String, String> targets = new LinkedHashMap<>();
        boolean wired = true;
        boolean verify = true;
        boolean reject = false;
        int selectedId = 7;
        int selectedBindCalls;
        boolean defer;
        String delayedUid;
        String monitorUid = "local:5";

        NativeMouse() { super(); }
        @Override boolean isReady() { return true; }
        @Override String getDisplayUniqueId(int id) { return id == 5 ? monitorUid : "local:" + id; }
        @Override int getDisplayPhysicalPort(int id) { return id; }
        @Override int detectHardwareInputFlags() { return 0; }
        @Override boolean supportsDescriptorAssociation() { return true; }
        @Override boolean onlyWiredMonitor(int external) { return wired && external == 5; }
        @Override boolean confirmsMouse(int id, String key, int display) {
            if (!verify || id != selectedId || !key.equals("selected")) return false;
            return display < 0 ? !targets.containsKey(key) : getDisplayUniqueId(display).equals(targets.get(key));
        }
        @Override CandidateScanResult scanCandidateDevices() {
            Map<String, CandidateDevice> devices = new LinkedHashMap<>();
            for (String key : new String[] {"selected", "other"}) {
                devices.put(key, new CandidateDevice("Mouse", key, "usb:" + key,
                        MouseRoutingPolicy.SOURCE_MOUSE, 0, true, true, false));
            }
            return new CandidateScanResult(devices, true);
        }
        @Override int bindSingle(String key, String location, String uid, int port) {
            if (key.equals("selected")) selectedBindCalls++;
            if (reject) return 0;
            if (defer && key.equals("selected")) delayedUid = uid;
            else targets.put(key, uid);
            return 1;
        }
        @Override Integer associatedOwner(BoundMouse route) {
            String uid = targets.get(route.descriptor);
            return uid == null ? -1 : uid.equals(getDisplayUniqueId(5)) ? 5 : uid.equals("local:0") ? 0 : 999;
        }
        @Override boolean unbindSingle(BoundMouse mouse) { targets.remove(mouse.descriptor); return true; }
    }

    @Before public void connectPhysicalDesktop() throws Exception {
        File dir = Files.createTempDirectory("opal-crossing").toFile();
        router = new ExternalMouseRouter(null, new DaemonConfig(new File(dir, "v2.conf")), null, nativeMouse, delays);
        assertEquals(2, router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_EXTERNAL, 5));
    }

    private int cross(int source) {
        return router.crossMouse(5, 7, "selected", source, false, recovery -> {
            if (!rendererCurrent) return false;
            recovery.run();
            return true;
        });
    }

    @Test public void bothDirectionsPreserveManualModeAndLeaveOtherMouseAlone() {
        assertEquals(5, cross(MouseCrossing.VERIFY));
        assertEquals(0, cross(5));
        assertEquals(0, cross(MouseCrossing.VERIFY));
        router.refreshPeripheralOwnership();
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertEquals("local:5", nativeMouse.targets.get("other"));
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, router.getEffectiveMouseTargetMode());
        assertEquals(5, cross(0));
        assertEquals(5, cross(MouseCrossing.VERIFY));
        assertFalse(router.crossing.owns(7, "selected"));
    }

    @Test public void userCancellationAndShutdownRestoreOrReleaseNativeAssociation() {
        assertEquals(0, cross(5));
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        assertEquals(0, cross(5));
        router.releaseToLocal();
        assertFalse(router.crossing.owns(7, "selected"));
        assertEquals(-1, cross(0));
        assertTrue(nativeMouse.targets.isEmpty());
    }

    @Test public void asynchronousReaderPreservesManualTwoPhaseCrossing() {
        nativeMouse.defer = true;
        assertEquals(0,cross(5)); // Existing helper schedules VERIFY only after target acceptance.
        assertFalse(router.crossing.owns(7,"selected"));
        assertFalse(router.boundByKey.containsKey("selected"));
        assertEquals("local:0",nativeMouse.delayedUid);
        nativeMouse.targets.put("selected",nativeMouse.delayedUid);
        assertEquals(0,cross(MouseCrossing.VERIFY));
        assertTrue(router.crossing.owns(7,"selected"));
        assertEquals(0,router.boundByKey.get("selected").targetDisplayId);
    }

    @Test public void manualPhoneTargetSurvivesCrossingAndDisplayLoss() {
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5);
        assertEquals(0, cross(MouseCrossing.VERIFY));
        assertEquals(5, cross(0));
        assertEquals("local:0", nativeMouse.targets.get("other"));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        nativeMouse.wired = false;
        assertEquals(-1, cross(MouseCrossing.VERIFY));
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertEquals(BridgeProtocol.MOUSE_TARGET_LOCAL, router.getEffectiveMouseTargetMode());
    }

    @Test public void staleDeviceUnsupportedDisplayAndCastCannotRedirect() {
        assertEquals(-1, router.crossMouse(5, 8, "selected", 5, false));
        assertEquals(-1, router.crossMouse(5, 7, "unbound", 5, false));
        assertEquals(-1, router.crossMouse(6, 7, "selected", 5, false));
        assertEquals(-1, router.crossMouse(5, 7, "selected", 5, true));
        assertEquals(-1, cross(0));
        nativeMouse.wired = false;
        assertEquals(-1, cross(5));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
    }

    @Test public void controllerMustReadBackNativeDestinationAndRestoreOnFailure() {
        assertEquals(0, cross(5));
        nativeMouse.verify = false;
        assertEquals(-1, cross(MouseCrossing.VERIFY));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        nativeMouse.verify = true;
        nativeMouse.reject = true;
        assertEquals(-1, cross(5));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
    }

    @Test public void higherPriorityRoutesAlwaysWin() {
        router.protectedDescriptor = key -> key.equals("selected");
        assertEquals(-1, cross(5));
        router.protectedDescriptor = key -> false;
        router.globalRoutingActive = () -> true;
        assertEquals(-1, cross(5));
        router.globalRoutingActive = () -> false;
        assertEquals(0, cross(5));
        router.setRemoteDesktopActive(true);
        assertTrue(router.crossing.owns(7, "selected"));
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertEquals(-1, cross(0)); // Does not start a new crossing or cancel the verified manual one.
        router.setRemoteDesktopActive(false);
        assertTrue(router.crossing.owns(7, "selected"));
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5, false);
        assertEquals(-1, cross(0));
    }

    private Runnable failRestore() {
        assertEquals(0, cross(5));
        nativeMouse.reject = true;
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertNull(nativeMouse.targets.get("selected"));
        assertEquals("local:5", nativeMouse.targets.get("other"));
        return delays.onlyTask();
    }

    @Test public void transientRestoreFailureRecoversOnlyTheMouseAndDuplicateClearDoesNotReschedule() {
        Runnable first = failRestore();
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertSame(first, delays.onlyTask());
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertNull(nativeMouse.targets.get("selected"));
        nativeMouse.reject = false;
        delays.runNext();
        assertEquals(calls + 2, nativeMouse.selectedBindCalls);
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        assertEquals("local:5", nativeMouse.targets.get("other"));
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, router.getEffectiveMouseTargetMode());
        assertFalse(router.crossing.owns(7, "selected"));
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void permanentRefusalDoesNotPollOrChangeAnotherMouse() {
        Runnable stale = failRestore();
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        delays.runNext();
        stale.run();
        assertEquals(calls + 2, nativeMouse.selectedBindCalls);
        assertNull(nativeMouse.targets.get("selected"));
        assertEquals("local:5", nativeMouse.targets.get("other"));
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void latestManualRequestWinsEvenIfTheSelectedTargetDidNotChange() {
        Runnable stale = failRestore();
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_EXTERNAL, 5);
        int calls = nativeMouse.selectedBindCalls;
        nativeMouse.reject = false;
        stale.run();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertNull(nativeMouse.targets.get("selected"));
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void manualPhoneOverrideCannotBeUndoneByAnAlreadyQueuedCallback() {
        Runnable stale = failRestore();
        nativeMouse.reject = false;
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5);
        int calls = nativeMouse.selectedBindCalls;
        stale.run();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertEquals("local:0", nativeMouse.targets.get("selected"));
    }

    @Test public void replacementMouseWithTheSameDescriptorCannotInheritTheRetry() {
        failRestore();
        nativeMouse.reject = false;
        nativeMouse.selectedId = 8;
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void removalInvalidatesAnAlreadyQueuedRetryEvenIfTheIdReappears() {
        Runnable stale = failRestore();
        router.crossing.onDeviceRemoved(7);
        nativeMouse.reject = false;
        int calls = nativeMouse.selectedBindCalls;
        stale.run();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void replacementScreenWithTheSameDisplayIdCannotInheritTheRetry() {
        failRestore();
        nativeMouse.reject = false;
        nativeMouse.monitorUid = "local:new-monitor";
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void staleRendererGrantCannotApplyDelayedBinding() {
        failRestore();
        rendererCurrent = false;
        nativeMouse.reject = false;
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void expiredRetryCannotApplyDelayedBinding() {
        failRestore();
        delays.millis = 1_000;
        nativeMouse.reject = false;
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void nativeGlobalHandoffWinsBeforeItHasAnActiveRoute() {
        failRestore();
        router.setGlobalRoutingOwnership(() -> false, () -> true, key -> false);
        nativeMouse.reject = false;
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertNull(nativeMouse.targets.get("selected"));
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void aNativeAssignmentNotRecordedByOurRouterIsNotOverwritten() {
        failRestore();
        nativeMouse.targets.put("selected", "local:0");
        nativeMouse.reject = false;
        int calls = nativeMouse.selectedBindCalls;
        delays.runNext();
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void noRecoveryIsInstalledWhenCrossingDidNotMoveAMouse() {
        int calls = nativeMouse.selectedBindCalls;
        assertEquals(5, cross(MouseCrossing.VERIFY));
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertEquals(calls, nativeMouse.selectedBindCalls);
        assertTrue(delays.tasks.isEmpty());
    }

    @Test public void dedicatedPeripheralExcludesCombinedAndAbsoluteInputs() {
        int mouse = MouseRoutingPolicy.SOURCE_MOUSE;
        assertTrue(MouseCrossing.dedicated("USB Mouse", mouse, 0, false, true));
        assertFalse(MouseCrossing.dedicated("BT Mouse", mouse, 2, false, true));
        assertFalse(MouseCrossing.dedicated("Mouse", mouse, 0, true, true));
        assertFalse(MouseCrossing.dedicated("Mouse", mouse, 0, false, false));
        assertFalse(MouseCrossing.dedicated("Xiaomi Focus Pen Mouse", mouse, 0, false, true));
        for (int source : new int[] {0x100008, 0x1002, 0x4002, 0x401, 0x1000010}) {
            assertFalse(MouseCrossing.dedicated("USB Mouse", mouse | source, 0, false, true));
        }
    }
}
