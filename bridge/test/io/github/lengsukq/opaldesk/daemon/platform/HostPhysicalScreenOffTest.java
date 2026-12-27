package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static io.github.lengsukq.opaldesk.daemon.platform.ConnectedDisplayEnablerPolicy.*;
import static io.github.lengsukq.opaldesk.daemon.platform.LogicalHostDisplayPower.Outcome.*;
import static org.junit.Assert.*;

public class HostPhysicalScreenOffTest {
    private static final BooleanSupplier UNEXPECTED_POWER_PATH = () -> {
        throw new AssertionError("a second power path must not run");
    };
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void selectionKeepsLegacyAndDoesNotRetryARejectedRoute() {
        assertTrue(HostDisplayPowerDispatch.submit(false, false, () -> () -> true,
                () -> { throw new AssertionError("verified legacy path takes precedence"); }, UNEXPECTED_POWER_PATH));
        assertFalse(HostDisplayPowerDispatch.submit(false, false, () -> () -> false,
                () -> { throw new AssertionError("cannot retry a rejected direct command"); }, UNEXPECTED_POWER_PATH));
        assertTrue(HostDisplayPowerDispatch.submit(false, false, () -> null,
                () -> REQUESTED, UNEXPECTED_POWER_PATH));
        assertFalse(HostDisplayPowerDispatch.submit(false, false, () -> null,
                () -> REJECTED, UNEXPECTED_POWER_PATH));
        assertTrue(HostDisplayPowerDispatch.submit(false, false, () -> null,
                () -> UNAVAILABLE, () -> true));
        assertTrue(HostDisplayPowerDispatch.submit(true, false, () -> null,
                () -> { throw new AssertionError("legacy wake must not change backend"); }, () -> true));
        assertFalse(HostDisplayPowerDispatch.submit(true, true,
                () -> { throw new AssertionError("logical blackout requires a logical reset"); },
                () -> REJECTED, UNEXPECTED_POWER_PATH));
        assertTrue(HostDisplayPowerDispatch.submit(true, true,
                () -> { throw new AssertionError("confirmed On must not issue another power command"); },
                () -> ALREADY_ON, UNEXPECTED_POWER_PATH));
    }

    @Test public void diagnosticsReportActualRouteAndOutcomeWithoutAddingRetries() {
        HostDisplayPowerDispatch.Result direct = HostDisplayPowerDispatch.dispatch(false, false, () -> () -> false,
                () -> { throw new AssertionError("rejected direct request must not retry"); }, UNEXPECTED_POWER_PATH);
        assertEquals(HostDisplayPowerDispatch.Route.SURFACE_CONTROL, direct.route);
        assertFalse(direct.accepted);
        assertNull(direct.logicalOutcome);
        HostDisplayPowerDispatch.Result logical = HostDisplayPowerDispatch.dispatch(false, false, () -> null,
                () -> REQUESTED, UNEXPECTED_POWER_PATH);
        assertEquals(HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, logical.route);
        assertEquals(REQUESTED, logical.logicalOutcome);
        assertTrue(logical.accepted);
        HostDisplayPowerDispatch.Result isolated = HostDisplayPowerDispatch.dispatch(false, false, () -> null,
                () -> UNAVAILABLE, () -> true);
        assertEquals(HostDisplayPowerDispatch.Route.ISOLATED_SURFACE_CONTROL, isolated.route);
        assertEquals(UNAVAILABLE, isolated.logicalOutcome);
        assertTrue(isolated.accepted);
        HostDisplayPowerDispatch.Result restored = HostDisplayPowerDispatch.dispatch(true, true,
                () -> { throw new AssertionError("logical reset must remain logical"); }, () -> ALREADY_ON,
                UNEXPECTED_POWER_PATH);
        assertEquals(HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, restored.route);
        assertEquals(ALREADY_ON, restored.logicalOutcome);
        assertTrue(restored.accepted);
    }

    @Test public void diagnosticOriginsDoNotChangePhysicalOffAndWakeBehavior() {
        for (HostScreenPowerOrigin origin : HostScreenPowerOrigin.values()) {
            FakeBackend backend = new FakeBackend();
            backend.acceptOff = true;
            AndroidDisplayPowerHelper helper = makeHelper(backend);
            helper.requestPrimaryPhysicalDisplayOff();
            assertEquals("physical_requested", helper.hostBlackoutMode());
            assertTrue(helper.setPrimaryPhysicalDisplayPower(true, origin));
            assertFalse(helper.isHostScreenOff());
            assertEquals(1, backend.offRequests);
            assertEquals(1, backend.onRequests);
        }
    }

    @Test public void recordsLogicalRouteBeforeOffAndRetriesResetAfterDaemonRestart() throws Exception {
        File marker = temp.newFile("blackout");
        FakeBackend original = new FakeBackend();
        original.acceptOff = true;
        original.logicalOff = true;
        original.onOff = () -> assertTrue(marker.isFile() && marker.length() > 0);
        AndroidDisplayPowerHelper first = makeHelper(original);
        first.setBlackoutBackupFile(marker);
        first.requestPrimaryPhysicalDisplayOff();
        assertTrue(Files.readString(marker.toPath()).contains("logicalReset=1"));

        FakeBackend rebooted = new FakeBackend();
        rebooted.acceptOn = false;
        AndroidDisplayPowerHelper restarted = makeHelper(rebooted);
        restarted.setBlackoutBackupFile(marker);
        assertFalse(restarted.recoverHostBlackoutFromPreviousCrash());
        assertTrue(rebooted.resetLogical);
        assertTrue(restarted.isHostScreenOff());
        assertTrue(marker.isFile());
        assertEquals(1, rebooted.brightnessRestores);
        rebooted.now = 150L;
        int activeWakeCalls = rebooted.activeWakeCalls;
        assertFalse(restarted.reconcileHostScreenBroadcast(99L, false));
        assertEquals(0, rebooted.reconcileCalls);
        assertFalse(restarted.reconcileHostScreenBroadcast(150L, true));
        assertEquals(1, rebooted.reconcileCalls);
        assertEquals(activeWakeCalls, rebooted.activeWakeCalls);
        assertTrue(restarted.isHostScreenOff());
        assertTrue(marker.exists());

        rebooted.acceptOn = true;
        assertTrue(restarted.setPrimaryPhysicalDisplayPower(true));
        assertTrue(rebooted.resetLogical);
        assertFalse(restarted.isHostScreenOff());
        assertFalse(marker.exists());
    }

    @Test public void failedLegacyCrashRecoveryRetainsFreshBroadcastWakeFallback() throws Exception {
        File marker = temp.newFile("legacyBlackout");
        FakeBackend original = new FakeBackend();
        original.acceptOff = true;
        AndroidDisplayPowerHelper first = makeHelper(original);
        first.setBlackoutBackupFile(marker);
        first.requestPrimaryPhysicalDisplayOff();
        assertTrue(marker.isFile());

        FakeBackend rebooted = new FakeBackend();
        rebooted.acceptOn = false;
        rebooted.acceptPowerManager = false;
        AndroidDisplayPowerHelper restarted = makeHelper(rebooted);
        restarted.setBlackoutBackupFile(marker);
        assertFalse(restarted.recoverHostBlackoutFromPreviousCrash());
        assertTrue(restarted.isHostScreenOff());
        assertEquals(1, rebooted.onRequests);
        rebooted.now = 150L;
        assertFalse(restarted.reconcileHostScreenBroadcast(99L, false));
        assertEquals(1, rebooted.onRequests);
        rebooted.acceptOn = true;
        rebooted.acceptPowerManager = true;
        assertTrue(restarted.reconcileHostScreenBroadcast(150L, true));
        assertEquals(2, rebooted.onRequests);
        assertEquals(0, rebooted.reconcileCalls);
        assertFalse(restarted.isHostScreenOff());
        assertFalse(marker.exists());
    }

    @Test public void broadcastResetRequiresCommittedInternalOnAndPreviousOff() {
        FakeDisplayManager manager = new FakeDisplayManager();
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.NOT_COMMITTED_ON,
                reconcile(manager, true));
        manager.info.state = manager.info.committedState = Display.STATE_OFF;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.OFF_OBSERVED,
                reconcile(manager, false));
        manager.info.state = Display.STATE_ON;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.NOT_COMMITTED_ON,
                reconcile(manager, true));
        manager.info.committedState = Display.STATE_ON;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.NO_OFF_OBSERVATION,
                reconcile(manager, false));
        manager.info.type = TYPE_EXTERNAL;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.NOT_COMMITTED_ON,
                reconcile(manager, true));
        manager.info.type = TYPE_INTERNAL;
        manager.info.displayId = 2;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.NOT_COMMITTED_ON,
                reconcile(manager, true));
        assertEquals(0, manager.requests);
        manager.info.displayId = Display.DEFAULT_DISPLAY;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.RECONCILED,
                reconcile(manager, true));
        assertEquals(1, manager.requests);
        assertEquals(Display.STATE_UNKNOWN, manager.requestedState);
    }

    @Test public void rechecksBeforeResetAndPreservesRejectedOverride() {
        FakeDisplayManager manager = new FakeDisplayManager();
        manager.info.state = manager.info.committedState = Display.STATE_ON;
        LogicalHostDisplayPower.Snapshot on = LogicalHostDisplayPower.readSnapshot(manager);
        manager.info.committedState = Display.STATE_OFF;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.RESET_REJECTED,
                LogicalHostDisplayPower.reconcileBroadcast(manager, on, true));
        assertEquals(0, manager.requests);
        manager.info.committedState = Display.STATE_ON;
        manager.deny = true;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.RESET_REJECTED,
                reconcile(manager, true));
        assertEquals(1, manager.requests);
        manager.deny = false;
        manager.accept = false;
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.RECONCILED,
                reconcile(manager, true));
        manager.afterRequestInfo = new FakeDisplayInfo();
        assertEquals(LogicalHostDisplayPower.BroadcastReconciliation.RESET_REJECTED,
                reconcile(manager, true));
    }

    private static LogicalHostDisplayPower.BroadcastReconciliation reconcile(
            FakeDisplayManager manager, boolean priorOff) {
        return LogicalHostDisplayPower.reconcileBroadcast(manager,
                LogicalHostDisplayPower.readSnapshot(manager), priorOff);
    }

    @Test public void lateObservationCannotCertifyNewBlackoutOrOpaqueSurfaceControl() {
        FakeDisplayManager manager = new FakeDisplayManager();
        HostScreenBroadcastReconciler reconciler = new HostScreenBroadcastReconciler();
        java.util.function.Supplier<String> oldProbe = reconciler.observationProbe(manager, true);
        reconciler.resetObservation();
        manager.info.state = manager.info.committedState = Display.STATE_OFF;
        oldProbe.get();
        reconciler.observationProbe(manager, false).get();
        manager.info.state = manager.info.committedState = Display.STATE_ON;
        assertFalse(reconciler.reconcileLogical(manager, 100L));
        assertEquals(0, manager.requests);
        manager.info.state = manager.info.committedState = Display.STATE_OFF;
        reconciler.observationProbe(manager, true).get();
        manager.info.state = manager.info.committedState = Display.STATE_ON;
        assertTrue(reconciler.reconcileLogical(manager, 200L));
        assertEquals(1, manager.requests);
    }

    @Test public void broadcastRetainsJournalAndWakeMonitorUntilVerifiedLogicalReconciliation() throws Exception {
        File marker = temp.newFile("broadcast");
        FakeBackend backend = new FakeBackend();
        backend.logicalOff = true;
        backend.acceptOff = true;
        HostScreenWakeMonitor monitor = new HostScreenWakeMonitor((gen, wake) -> {});
        AndroidDisplayPowerHelper helper = new AndroidDisplayPowerHelper(null, backend, monitor);
        helper.setBlackoutBackupFile(marker);
        java.util.List<Boolean> changes = new java.util.ArrayList<>();
        helper.setHostScreenPowerChangeListener(changes::add);
        helper.requestPrimaryPhysicalDisplayOff();
        backend.now = 150L;
        assertFalse(helper.reconcileHostScreenBroadcast(149L, false));
        assertTrue(helper.isHostScreenOff());
        assertTrue(marker.exists());
        assertTrue(monitor.isActive());
        backend.reconcile = true;
        assertTrue(helper.reconcileHostScreenBroadcast(150L, true));
        assertFalse(helper.isHostScreenOff());
        assertFalse(marker.exists());
        assertFalse(monitor.isActive());
        assertEquals(java.util.Arrays.asList(true, false), changes);
        assertTrue(helper.reconcileHostScreenBroadcast(150L, false));
        assertEquals(2, backend.reconcileCalls);
        assertEquals(1, backend.offRequests);
        assertEquals(0, backend.onRequests);
        assertEquals(0, backend.brightnessRestores);
        assertEquals(0, backend.activeWakeCalls);
    }

    @Test public void legacySurfaceControlKeepsSystemKeyWakeAndNeverUsesLogicalReset() {
        FakeBackend backend = new FakeBackend();
        backend.acceptOff = true;
        backend.reconcile = true;
        AndroidDisplayPowerHelper helper = makeHelper(backend);
        helper.requestPrimaryPhysicalDisplayOff();
        backend.now = 150L;
        assertFalse(helper.reconcileHostScreenBroadcast(99L, false));
        assertTrue(helper.isHostScreenOff());
        assertTrue(helper.reconcileHostScreenBroadcast(150L, false));
        assertTrue(helper.reconcileHostScreenBroadcast(150L, true));
        assertEquals(0, backend.reconcileCalls);
        assertFalse(backend.resetLogical);
        assertEquals(2, backend.activeWakeCalls);
        assertFalse(helper.isHostScreenOff());
        assertEquals(1, backend.onRequests);
    }

    @Test public void queuedBroadcastCannotReleaseNewBlackoutAndExpiredOrFutureHintsAreIgnored() {
        FakeBackend backend = new FakeBackend();
        backend.acceptOff = true;
        backend.logicalOff = true;
        backend.reconcile = true;
        AndroidDisplayPowerHelper helper = makeHelper(backend);
        helper.requestPrimaryPhysicalDisplayOff();
        backend.now = 125L;
        long oldBroadcast = backend.now;
        assertTrue(helper.setPrimaryPhysicalDisplayPower(true));
        backend.now = 150L;
        helper.requestPrimaryPhysicalDisplayOff();
        backend.now = 200L;
        assertFalse(helper.reconcileHostScreenBroadcast(oldBroadcast, false));
        assertFalse(helper.reconcileHostScreenBroadcast(150L, true));
        assertFalse(helper.reconcileHostScreenBroadcast(201L, true));
        backend.now = 5200L;
        assertFalse(helper.reconcileHostScreenBroadcast(199L, true));
        assertEquals(0, backend.reconcileCalls);
        assertTrue(helper.isHostScreenOff());
        assertTrue(helper.reconcileHostScreenBroadcast(5200L, false));
        assertFalse(helper.isHostScreenOff());
    }

    @Test public void broadcastCanStillDismissCurrentPseudoOverlayButNotAnOlderOne() {
        FakeBackend backend = new FakeBackend();
        AndroidDisplayPowerHelper helper = makeHelper(backend);
        java.util.concurrent.atomic.AtomicInteger hides = new java.util.concurrent.atomic.AtomicInteger();
        helper.configurePseudoBlackout(() -> true, () -> true, new AndroidDisplayPowerHelper.BlackOverlay() {
            @Override public boolean show() { return true; }
            @Override public boolean hide() { hides.incrementAndGet(); return true; }
            @Override public boolean matchesToken(String token) { return false; }
        });
        assertTrue(helper.setPrimaryPhysicalDisplayPower(false));
        backend.now = 150L;
        assertFalse(helper.reconcileHostScreenBroadcast(99L, false));
        assertTrue(helper.isHostScreenOff());
        assertTrue(helper.reconcileHostScreenBroadcast(150L, true));
        assertFalse(helper.isHostScreenOff());
        assertEquals(1, hides.get());
        assertEquals(0, backend.onRequests);
        assertEquals(0, backend.reconcileCalls);
    }

    private static AndroidDisplayPowerHelper makeHelper(FakeBackend backend) {
        return new AndroidDisplayPowerHelper(null, backend, new HostScreenWakeMonitor((gen, wake) -> {}));
    }

    private static LogicalHostDisplayPower.Outcome requestLogical(Object manager, boolean restore) {
        return LogicalHostDisplayPower.request(manager, restore, () -> {});
    }
    @Test public void usesOnlyTheReportedInternalDefaultDisplayForOffAndReset() {
        FakeDisplayManager manager = new FakeDisplayManager();
        assertEquals(REQUESTED, requestLogical(manager, false));
        assertEquals(Display.STATE_OFF, manager.requestedState);
        assertEquals(REQUESTED, requestLogical(manager, true));
        assertEquals(Display.STATE_UNKNOWN, manager.requestedState);
        assertEquals(2, manager.requests);
    }

    @Test public void neverSubmitsPowerForExternalVirtualOrAmbiguousMetadata() {
        FakeDisplayManager manager = new FakeDisplayManager();
        for (int type : new int[]{TYPE_EXTERNAL, TYPE_VIRTUAL, TYPE_WIFI}) {
            manager.info.type = type;
            assertEquals(REJECTED, requestLogical(manager, false));
            assertEquals(REJECTED, requestLogical(manager, true));
        }
        manager.info.type = TYPE_INTERNAL;
        manager.info.displayId = 4;
        assertEquals(REJECTED, requestLogical(manager, false));
        manager.info.displayId = Display.DEFAULT_DISPLAY;
        manager.info.type = TYPE_UNKNOWN;
        assertEquals(UNAVAILABLE, requestLogical(manager, false));
        assertEquals(0, manager.requests);
    }

    @Test public void oldInterfaceIsUnavailableButOSRejectionDoesNotInviteAnotherDispatch() {
        assertEquals(UNAVAILABLE, requestLogical(new Object(), false));
        FakeDisplayManager manager = new FakeDisplayManager();
        manager.accept = false;
        assertEquals(REJECTED, requestLogical(manager, false));
        manager.deny = true;
        assertEquals(REJECTED, requestLogical(manager, false));
        assertEquals(2, manager.requests);
    }

    @Test public void validatesCommittedOnOnlyAfterAnExplicitNoOpReset() {
        FakeDisplayManager manager = new FakeDisplayManager();
        manager.accept = false;
        manager.info.state = Display.STATE_ON;
        manager.info.committedState = Display.STATE_ON;
        assertEquals(REJECTED, requestLogical(manager, false));
        assertEquals(1, manager.infoReads);

        assertEquals(ALREADY_ON, requestLogical(manager, true));
        assertEquals(3, manager.infoReads);
        manager.info.committedState = Display.STATE_OFF;
        assertEquals(REJECTED, requestLogical(manager, true));
        manager.info.committedState = Display.STATE_UNKNOWN;
        assertEquals(REJECTED, requestLogical(manager, true));
        manager.info.committedState = Display.STATE_ON;
        manager.info.state = Display.STATE_OFF;
        assertEquals(REJECTED, requestLogical(manager, true));

        manager.info.state = Display.STATE_ON;
        FakeDisplayInfo external = new FakeDisplayInfo();
        external.type = TYPE_EXTERNAL;
        external.state = external.committedState = Display.STATE_ON;
        manager.afterRequestInfo = external;
        assertEquals(REJECTED, requestLogical(manager, true));

        manager.deny = true;
        int previousReads = manager.infoReads;
        assertEquals(REJECTED, requestLogical(manager, true));
        assertEquals(previousReads + 1, manager.infoReads);
    }

    @Test public void explicitPhysicalOffIgnoresOverlayPreferenceAndKeepsRetryAndWake() {
        FakeBackend backend = new FakeBackend();
        AndroidDisplayPowerHelper helper = new AndroidDisplayPowerHelper(null, backend,
                new HostScreenWakeMonitor((gen, wake) -> {}));
        helper.configurePseudoBlackout(() -> true, () -> true, new AndroidDisplayPowerHelper.BlackOverlay() {
            @Override public boolean show() {
                throw new AssertionError("explicit physical request must not show an overlay");
            }
            @Override public boolean hide() { return true; }
            @Override public boolean matchesToken(String token) { return false; }
        });
        helper.requestPrimaryPhysicalDisplayOff();
        assertEquals(1, backend.offRequests);
        assertFalse(helper.isHostScreenOff());

        backend.acceptOff = true;
        helper.requestPrimaryPhysicalDisplayOff();
        helper.requestPrimaryPhysicalDisplayOff();
        assertEquals(2, backend.offRequests);
        assertEquals("physical_requested", helper.hostBlackoutMode());
        assertTrue(helper.setPrimaryPhysicalDisplayPower(true));
        assertEquals(1, backend.onRequests);
        assertFalse(helper.isHostScreenOff());
    }

    public static final class FakeDisplayInfo {
        public int type = TYPE_INTERNAL;
        public int displayId = Display.DEFAULT_DISPLAY;
        public int state = Display.STATE_UNKNOWN;
        public int committedState = Display.STATE_UNKNOWN;
    }

    public static final class FakeDisplayManager {
        final FakeDisplayInfo info = new FakeDisplayInfo();
        int requestedState;
        int requests;
        int infoReads;
        FakeDisplayInfo afterRequestInfo;
        boolean checkAfterRequest;
        boolean accept = true;
        boolean deny;
        public FakeDisplayInfo getDisplayInfo(int displayId) {
            assertEquals(Display.DEFAULT_DISPLAY, displayId);
            infoReads++;
            if (!checkAfterRequest) return info;
            checkAfterRequest = false;
            return afterRequestInfo == null ? info : afterRequestInfo;
        }
        public boolean requestDisplayPower(int displayId, int state) {
            assertEquals(Display.DEFAULT_DISPLAY, displayId);
            requestedState = state;
            requests++;
            if (deny) throw new SecurityException("OS refused the request");
            checkAfterRequest = afterRequestInfo != null && state == Display.STATE_UNKNOWN && !accept;
            return accept;
        }
    }

    private static final class FakeBackend implements AndroidDisplayPowerHelper.DisplayPowerBackend {
        int offRequests;
        int onRequests;
        int brightnessRestores;
        int activeWakeCalls;
        int reconcileCalls;
        long now = 100L;
        boolean reconcile;
        boolean acceptOff;
        boolean logicalOff;
        boolean acceptOn = true;
        boolean acceptPowerManager = true;
        boolean resetLogical;
        Runnable onOff = () -> {};
        @Override public boolean restoreSurfaceControlBrightness(float brightness) {
            brightnessRestores++;
            return true;
        }
        @Override public boolean requestDisplayPower(boolean on, boolean restoreLogical, Consumer<Boolean> recordOff) {
            if (on) {
                onRequests++;
                resetLogical = restoreLogical;
                return acceptOn;
            }
            recordOff.accept(logicalOff);
            onOff.run();
            offRequests++;
            return acceptOff;
        }
        @Override public boolean wakeUpPowerManager(long uptimeMs) { activeWakeCalls++; return acceptPowerManager; }
        @Override public boolean triggerUserActivity(long uptimeMs) { activeWakeCalls++; return acceptPowerManager; }
        @Override public boolean sendWakeupKeyEvent() { activeWakeCalls++; return acceptPowerManager; }
        @Override public boolean reconcileLogicalBroadcast() {
            reconcileCalls++;
            return reconcile;
        }
        @Override public long uptimeMillis() { return now; }
    }
}
