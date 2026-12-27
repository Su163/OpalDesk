package io.github.lengsukq.opaldesk.daemon.platform;

import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Display;

import io.github.lengsukq.opaldesk.daemon.util.AtomicFiles;
import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Manages primary physical display power state (blackout / wake) and secondary external display
 * EDID mode, refresh rate, forced logical size, and forced scaling overrides.
 */
final class AndroidDisplayPowerHelper {
    static final int DISPLAY_MODE_FLAG_ANISOTROPY_CORRECTION = 1 << 2;
    private static final int POWER_MODE_OFF = 0;
    private static final int POWER_MODE_NORMAL = 2;
    private static final int WAKE_REASON_APPLICATION = 2;
    private static final int USER_ACTIVITY_EVENT_OTHER = 0;
    private static final int USER_ACTIVITY_FLAGS = 0;
    private static final String WAKE_DETAILS = "opaldesk:wake";
    private static final long WAKE_KEYEVENT_TIMEOUT_MS = 2500L;

    interface DisplayPowerBackend {
        boolean requestDisplayPower(boolean screenOn, boolean resetLogical, Consumer<Boolean> recordOff);
        boolean wakeUpPowerManager(long uptimeMillis);
        boolean triggerUserActivity(long uptimeMillis);
        boolean sendWakeupKeyEvent();
        default DisplayBrightnessRestorer.BrightnessSnapshot captureCurrentBrightness() {
            return DisplayBrightnessRestorer.BrightnessSnapshot.defaultSnapshot();
        }
        default boolean restoreSurfaceControlBrightness(float brightness) {
            return false;
        }
        default boolean refreshDisplayPowerControllerBrightness(
                DisplayBrightnessRestorer.BrightnessSnapshot snapshot) {
            return false;
        }
        default boolean reconcileLogicalBroadcast() { return false; }
        default int sdkInt() { return 0; }
        long uptimeMillis();
    }

    boolean notifyHostBlackoutDismissed(String token) {
        synchronized (screenTransitionLock) {
            if (blackOverlay == null || !blackOverlay.matchesToken(token)) return true;
            return pseudoScreenOff ? setPseudoScreenOff(false) : blackOverlay.hide();
        }
    }

    final AndroidServices services;
    private final Object displayPowerLock = new Object();
    private final Object screenTransitionLock = new Object();
    interface BlackOverlay {
        boolean show();
        boolean hide();
        boolean matchesToken(String token);
    }

    private BlackOverlay blackOverlay;
    private volatile boolean pseudoScreenOff;
    private volatile java.util.function.BooleanSupplier preferPseudoBlackout = () -> false;
    private volatile java.util.function.BooleanSupplier allowPseudoBlackout = () -> false;
    private int pendingMirrorCaptures;
    final ExternalDisplayOverrideJournal overrideJournal = new ExternalDisplayOverrideJournal();
    private final DisplayPowerBackend powerBackend;
    private final HostScreenWakeMonitor wakeMonitor;
    private volatile File blackoutBackupFile;
    private volatile Consumer<Boolean> hostScreenPowerChangeListener;
    private volatile boolean hostScreenOff = false;
    private boolean logicalResetRequired;
    private final HostScreenBroadcastReconciler broadcast = new HostScreenBroadcastReconciler();
    private volatile Method surfaceControlSetPowerModeMethod;
    private volatile Object iPowerManager;
    private volatile DisplayBrightnessRestorer.BrightnessSnapshot savedBrightness =
            DisplayBrightnessRestorer.BrightnessSnapshot.defaultSnapshot();

    AndroidDisplayPowerHelper(AndroidServices services) {
        this(services, null, null);
    }

    AndroidDisplayPowerHelper(
            AndroidServices services,
            DisplayPowerBackend powerBackend,
            HostScreenWakeMonitor wakeMonitor) {
        this.services = services;
        this.powerBackend = (powerBackend != null) ? powerBackend : new DefaultDisplayPowerBackend();
        this.wakeMonitor = (wakeMonitor != null) ? wakeMonitor :
                new HostScreenWakeMonitor(null, services != null ? services.inputManager : null);
    }

    void setOverrideBackupFile(File backupFile) {
        overrideJournal.setBackupFile(backupFile);
    }

    void setBlackoutBackupFile(File backupFile) {
        this.blackoutBackupFile = backupFile;
    }

    void setHostScreenPowerChangeListener(Consumer<Boolean> listener) {
        this.hostScreenPowerChangeListener = listener;
    }

    int recoverExternalDisplayOverridesFromPreviousCrash() {
        return overrideJournal.recoverFromPreviousCrash(createOverrideResetter());
    }

    /**
     * Startup crash recovery: if a previous daemon crashed while primary physical display blackout
     * was active, restores the recorded brightness and wakes Display 0 immediately.
     */
    boolean recoverHostBlackoutFromPreviousCrash() {
        File file = this.blackoutBackupFile;
        if (file == null || !file.isFile()) {
            return false;
        }
        boolean active = false;
        boolean resetLogical = false;
        int rawBrightness = DisplayBrightnessRestorer.INVALID_RAW_BRIGHTNESS;
        float normalizedBrightness = DisplayBrightnessRestorer.DEFAULT_BRIGHTNESS;
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            for (String rawLine : lines) {
                if (rawLine == null) continue;
                String line = rawLine.trim();
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim();
                if ("active".equals(key)) {
                    active = "1".equals(val) || "true".equalsIgnoreCase(val);
                } else if ("logicalReset".equals(key)) {
                    resetLogical = "1".equals(val);
                } else if ("rawBrightness".equals(key)) {
                    try { rawBrightness = Integer.parseInt(val); } catch (NumberFormatException ignored) {}
                } else if ("normalizedBrightness".equals(key)) {
                    try { normalizedBrightness = Float.parseFloat(val); } catch (NumberFormatException ignored) {}
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("OPALDESK_BLACKOUT_BACKUP_LOAD_WARN: " + e.getMessage());
            active = true;
        }
        if (!active) {
            deleteBlackoutBackupQuietly();
            return false;
        }
        synchronized (screenTransitionLock) {
            savedBrightness = new DisplayBrightnessRestorer.BrightnessSnapshot(rawBrightness, normalizedBrightness);
            logicalResetRequired = resetLogical;
            hostScreenOff = true;
            broadcast.beginBlackout(powerBackend.uptimeMillis()); // Journal alone is not OFF/OFF evidence.
            boolean recovered = setPrimaryPhysicalDisplayPower(true, HostScreenPowerOrigin.CRASH_RECOVERY);
            if (recovered) System.out.println("OPALDESK_HOST_BLACKOUT_RECOVERED rawBrightness=" + rawBrightness);
            return recovered;
        }
    }

    boolean isHostScreenOff() {
        return hostBlackoutMode() != null;
    }

    String hostBlackoutMode() {
        if (pseudoScreenOff) return "overlay_preferred";
        // SurfaceControl acceptance does not prove the panel changed power state.
        return hostScreenOff ? "physical_requested" : null;
    }

    boolean setPrimaryPhysicalDisplayPower(boolean screenOn) {
        return setPrimaryPhysicalDisplayPower(screenOn, HostScreenPowerOrigin.HELPER_COMMAND);
    }

    boolean setPrimaryPhysicalDisplayPower(boolean screenOn, HostScreenPowerOrigin origin) {
        synchronized (screenTransitionLock) {
            System.out.println("OPALDESK_HOST_SCREEN_REQUEST on=" + screenOn + " source=" + origin
                    + " previousMode=" + hostBlackoutMode());
            // Restore the active mode regardless of subsequent slot/preference changes.
            if (pseudoScreenOff) return !screenOn || setPseudoScreenOff(false);
            if (screenOn) return setActualPhysicalDisplayPower(true);
            if (hostScreenOff) return true;
            if (preferPseudoBlackout.getAsBoolean()) {
                System.out.println("OPALDESK_BLACKOUT_POLICY preferredPseudo=true action=overlay");
                if (pendingMirrorCaptures > 0 || !allowPseudoBlackout.getAsBoolean()) {
                    System.out.println("OPALDESK_PSEUDO_BLACKOUT_UNAVAILABLE reason="
                            + (pendingMirrorCaptures > 0 ? "mirror_capture" : "session_not_eligible"));
                    return false;
                }
                return setPseudoScreenOff(true);
            }
            return requestPhysicalOffLocked();
        }
    }

    /**
     * SCREEN_ON/USER_PRESENT do not identify Display 0. For forced logical OFF, only
     * reconcile a verified wake. The legacy panel-only route retains its system-key fallback.
     */
    boolean reconcileHostScreenBroadcast(long receivedUptime, boolean userPresent) {
        synchronized (screenTransitionLock) {
            long now = powerBackend.uptimeMillis();
            if (!isHostScreenOff()) return true;
            if (!broadcast.isCurrent(receivedUptime, now)) {
                broadcast.report(now, userPresent, "stale");
                return false;
            }
            if (pseudoScreenOff) return setPseudoScreenOff(false);
            // Legacy panel-only wake retains its system-key broadcast fallback.
            if (!logicalResetRequired) {
                broadcast.report(now, userPresent, "legacy_surface_fallback");
                return setActualPhysicalDisplayPower(true);
            }
            synchronized (displayPowerLock) {
                if (!powerBackend.reconcileLogicalBroadcast()) {
                    broadcast.report(now, userPresent, "logical_not_reconciled");
                    return false;
                }
                clearPhysicalOffRequest();
                hostScreenOff = false;
            }
            wakeMonitor.stop();
            notifyHostScreenPowerChanged(false);
            broadcast.report(now, userPresent, "reconciled");
            return true;
        }
    }

    void requestPrimaryPhysicalDisplayOff() {
        synchronized (screenTransitionLock) {
            if (!pseudoScreenOff && !hostScreenOff) {
                System.out.println("OPALDESK_HOST_SCREEN_REQUEST on=false source="
                        + HostScreenPowerOrigin.PHYSICAL_OFF_REQUEST + " previousMode=" + hostBlackoutMode());
                requestPhysicalOffLocked();
            }
        }
    }

    private boolean requestPhysicalOffLocked() {
        // Gesture discovery is best-effort; it cannot determine Display 0 power support.
        System.out.println("OPALDESK_BLACKOUT_POLICY preferredPseudo=false action=physical");
        return setActualPhysicalDisplayPower(false);
    }

    void configurePseudoBlackout(java.util.function.BooleanSupplier preferred,
            java.util.function.BooleanSupplier allowed, BlackOverlay overlay) {
        preferPseudoBlackout = preferred;
        allowPseudoBlackout = allowed;
        blackOverlay = overlay;
    }

    boolean beginMirrorCapture() {
        synchronized (screenTransitionLock) {
            if (pseudoScreenOff && !setPseudoScreenOff(false)) return false;
            if (blackOverlay != null && !blackOverlay.hide()) return false;
            pendingMirrorCaptures++;
            return true;
        }
    }

    void endMirrorCapture() {
        synchronized (screenTransitionLock) {
            if (pendingMirrorCaptures > 0) pendingMirrorCaptures--;
        }
    }

    private boolean setPseudoScreenOff(boolean off) {
        if (blackOverlay == null) return false;
        boolean ok = off
                ? blackOverlay.show()
                : blackOverlay.hide();
        if (!ok) {
            System.err.println("OPALDESK_PSEUDO_BLACKOUT_TRANSITION_FAILED off=" + off);
            return false;
        }
        pseudoScreenOff = off;
        if (off) {
            broadcast.beginBlackout(powerBackend.uptimeMillis());
            startWakeMonitor();
        } else {
            wakeMonitor.stop();
        }
        notifyHostScreenPowerChanged(off);
        System.out.println("OPALDESK_PSEUDO_BLACKOUT active=" + off);
        return true;
    }

    private boolean setActualPhysicalDisplayPower(boolean screenOn) {
        boolean displayRequestAccepted = false;
        boolean powerManagerOk = false;
        boolean brightnessOk = false;
        boolean wakeUpOk = false;
        boolean userActivityOk = false;
        boolean keyEventOk = false;
        boolean ok;
        boolean stateChanged = false;
        boolean newHostScreenOff;
        int api = powerBackend.sdkInt();
        synchronized (displayPowerLock) {
            boolean prevHostScreenOff = hostScreenOff;
            if (!screenOn) {
                try {
                    DisplayBrightnessRestorer.BrightnessSnapshot snap = powerBackend.captureCurrentBrightness();
                    if (snap != null) {
                        savedBrightness = snap;
                    }
                } catch (RuntimeException ignored) {
                    savedBrightness = DisplayBrightnessRestorer.BrightnessSnapshot.defaultSnapshot();
                }
            }
            displayRequestAccepted = powerBackend.requestDisplayPower(
                    screenOn, logicalResetRequired, this::recordPhysicalOffRequest);
            if (screenOn) {
                DisplayBrightnessRestorer.BrightnessSnapshot snap =
                        (savedBrightness != null) ? savedBrightness : DisplayBrightnessRestorer.BrightnessSnapshot.defaultSnapshot();
                boolean scBrightOk = powerBackend.restoreSurfaceControlBrightness(snap.normalized);
                boolean dpcBrightOk = powerBackend.refreshDisplayPowerControllerBrightness(snap);
                brightnessOk = scBrightOk || dpcBrightOk;
                long nowMs = powerBackend.uptimeMillis();
                wakeUpOk = powerBackend.wakeUpPowerManager(nowMs);
                userActivityOk = powerBackend.triggerUserActivity(nowMs);
                if (!wakeUpOk || !userActivityOk) {
                    keyEventOk = powerBackend.sendWakeupKeyEvent();
                }
                powerManagerOk = wakeUpOk || userActivityOk || keyEventOk;
                // Waking the device does not remove DisplayManager's forced-off state.
                ok = displayRequestAccepted || (!logicalResetRequired && powerManagerOk);
                if (ok) clearPhysicalOffRequest();
            } else {
                ok = displayRequestAccepted;
                if (!ok) clearPhysicalOffRequest();
            }
            if (ok) {
                hostScreenOff = !screenOn;
                stateChanged = (prevHostScreenOff != hostScreenOff);
            }
            newHostScreenOff = hostScreenOff;
        }
        if (ok) {
            if (!screenOn) {
                startWakeMonitor();
            } else {
                wakeMonitor.stop();
            }
        } else if (screenOn) {
            System.err.println("OPALDESK_HOST_SCREEN_WAKE_FAILED displayRequested=" + displayRequestAccepted
                    + " wakeUp=" + wakeUpOk + " userActivity=" + userActivityOk
                    + " keyEvent=" + keyEventOk + " brightOk=" + brightnessOk
                    + " hostScreenOff=" + newHostScreenOff);
            if (newHostScreenOff && !wakeMonitor.isActive()) {
                startWakeMonitor();
            }
        }
        if (stateChanged) notifyHostScreenPowerChanged(newHostScreenOff);
        System.out.println("OPALDESK_HOST_SCREEN_POWER on=" + screenOn
                + " api=" + api
                + " displayRequested=" + displayRequestAccepted
                + " pmOk=" + powerManagerOk
                + " brightOk=" + brightnessOk
                + " ok=" + ok);
        return ok;
    }

    private void notifyHostScreenPowerChanged(boolean off) {
        Consumer<Boolean> listener = hostScreenPowerChangeListener;
        if (listener != null) {
            try { listener.accept(off); } catch (RuntimeException ignored) {}
        }
    }

    private void recordPhysicalOffRequest(boolean resetLogical) {
        broadcast.beginBlackout(powerBackend.uptimeMillis());
        logicalResetRequired = resetLogical;
        persistBlackoutBackupQuietly(savedBrightness);
    }

    private void clearPhysicalOffRequest() {
        logicalResetRequired = false;
        deleteBlackoutBackupQuietly();
    }

    private void persistBlackoutBackupQuietly(DisplayBrightnessRestorer.BrightnessSnapshot snap) {
        File file = this.blackoutBackupFile;
        if (file == null) return;
        DisplayBrightnessRestorer.BrightnessSnapshot safe =
                (snap != null) ? snap : DisplayBrightnessRestorer.BrightnessSnapshot.defaultSnapshot();
        // Record the chosen route before the panel command so crash recovery can undo it.
        String content = "active=1\n"
                + "logicalReset=" + (logicalResetRequired ? 1 : 0) + "\n"
                + "rawBrightness=" + safe.rawSetting + "\n"
                + "normalizedBrightness=" + String.format(Locale.US, "%.4f", safe.normalized) + "\n";
        try {
            AtomicFiles.writeAtomicUtf8(file, content, AtomicFiles.MODE_OWNER_RW);
        } catch (IOException e) {
            System.err.println("OPALDESK_BLACKOUT_BACKUP_SAVE_WARN: " + e.getMessage());
        }
    }

    private void deleteBlackoutBackupQuietly() {
        File file = this.blackoutBackupFile;
        if (file != null && file.exists() && !file.delete()) {
            System.err.println("OPALDESK_BLACKOUT_BACKUP_DELETE_WARN path=" + file.getAbsolutePath());
        }
    }

    private void startWakeMonitor() {
        try {
            wakeMonitor.start(() -> setPrimaryPhysicalDisplayPower(true, HostScreenPowerOrigin.KERNEL_WAKE_MONITOR));
        } catch (SecurityException denied) {
            wakeMonitor.stop();
            System.err.println("OPALDESK_WAKE_MONITOR_SKIP reason=launch_denied");
        }
    }

    private final class DefaultDisplayPowerBackend implements DisplayPowerBackend {
        // A DisplayManager reset already restores its own brightness; isolated wake can fail early.
        private boolean skipSurfaceBrightnessRestore;
        private final HostDisplayPowerObservation observation = new HostDisplayPowerObservation();
        @Override
        public boolean reconcileLogicalBroadcast() {
            if (!broadcast.reconcileLogical(services.iDisplayManager, uptimeMillis())) return false;
            observation.cancel();
            return true;
        }

        @Override
        public boolean requestDisplayPower(boolean screenOn, boolean resetLogical, Consumer<Boolean> recordOff) {
            observation.cancel();
            broadcast.resetObservation();
            skipSurfaceBrightnessRestore = false;
            if (isKnownNonInternalDefaultDisplay()) {
                System.err.println("OPALDESK_HOST_SCREEN_POWER_UNAVAILABLE reason=non_internal_default");
                return false;
            }
            int mode = screenOn ? POWER_MODE_NORMAL : POWER_MODE_OFF;
            HostDisplayPowerDispatch.Result result = HostDisplayPowerDispatch.dispatch(screenOn, resetLogical,
                    () -> prepareSurfacePowerRequest(mode, screenOn, recordOff),
                    () -> requestLogicalPower(screenOn, recordOff),
                    () -> requestIsolatedPower(mode, screenOn, recordOff));
            System.out.println("OPALDESK_HOST_SCREEN_BACKEND on=" + screenOn + " route=" + result.route
                    + " logicalOutcome=" + result.logicalOutcome + " accepted=" + result.accepted);
            if (result.accepted) observation.start(screenOn, result.route, broadcast.observationProbe(
                    services.iDisplayManager, !screenOn && result.route == HostDisplayPowerDispatch.Route.DISPLAY_MANAGER));
            return result.accepted;
        }

        private BooleanSupplier prepareSurfacePowerRequest(int mode, boolean screenOn, Consumer<Boolean> recordOff) {
            IBinder token = resolvePrimaryPhysicalDisplayTokenLocked();
            Method setPowerMode = resolveSetDisplayPowerModeLocked();
            if (token == null || setPowerMode == null) return null;
            return () -> {
                if (!screenOn) recordOff.accept(false);
                try {
                    return IsolatedDisplayControl.invokePowerMode(setPowerMode, token, mode);
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    System.err.println("OPALDESK_HOST_SCREEN_POWER_ERR mode=" + mode + ": "
                            + AndroidServices.unwrapMessage(failure));
                    return false;
                }
            };
        }

        private LogicalHostDisplayPower.Outcome requestLogicalPower(boolean restore, Consumer<Boolean> recordOff) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                return LogicalHostDisplayPower.Outcome.UNAVAILABLE;
            }
            LogicalHostDisplayPower.Outcome outcome = LogicalHostDisplayPower.request(
                    services.iDisplayManager, restore, () -> { if (!restore) recordOff.accept(true); });
            skipSurfaceBrightnessRestore = restore && outcome == LogicalHostDisplayPower.Outcome.REQUESTED;
            return outcome;
        }

        private boolean requestIsolatedPower(int mode, boolean screenOn, Consumer<Boolean> recordOff) {
            if (Build.VERSION.SDK_INT < 34) {
                System.err.println("OPALDESK_HOST_SCREEN_POWER_UNAVAILABLE mode=" + mode + " reason=no_safe_token");
                return false;
            }
            if (!screenOn) recordOff.accept(false);
            boolean accepted = IsolatedDisplayControl.execute(queryDefaultPhysicalDisplayId(),
                    "power", Integer.toString(mode));
            skipSurfaceBrightnessRestore = screenOn && !accepted;
            return accepted;
        }

        @Override
        public boolean wakeUpPowerManager(long uptimeMillis) {
            return invokePowerManagerWakeUp(resolvePowerManagerLocked(), uptimeMillis);
        }

        @Override
        public boolean triggerUserActivity(long uptimeMillis) {
            return invokePowerManagerUserActivity(resolvePowerManagerLocked(), uptimeMillis);
        }

        @Override
        public boolean sendWakeupKeyEvent() {
            ShellCommand.Result res = ShellCommand.runWithTimeout(
                    new String[]{"input", "keyevent", "224"}, WAKE_KEYEVENT_TIMEOUT_MS);
            return isCmdDisplaySuccess(res);
        }

        @Override
        public DisplayBrightnessRestorer.BrightnessSnapshot captureCurrentBrightness() {
            return DisplayBrightnessRestorer.captureCurrentBrightness();
        }

        @Override
        public boolean restoreSurfaceControlBrightness(float brightness) {
            if (skipSurfaceBrightnessRestore || isKnownNonInternalDefaultDisplay()) return false;
            IBinder token = resolvePrimaryPhysicalDisplayTokenLocked();
            if (token == null) {
                if (Build.VERSION.SDK_INT < 34) return false;
                return IsolatedDisplayControl.execute(queryDefaultPhysicalDisplayId(),
                        "brightness", Float.toString(brightness));
            }
            return DisplayBrightnessRestorer.restoreSurfaceControlBrightness(token, brightness);
        }

        @Override
        public boolean refreshDisplayPowerControllerBrightness(
                DisplayBrightnessRestorer.BrightnessSnapshot snapshot) {
            return DisplayBrightnessRestorer.refreshDisplayPowerControllerBrightness(snapshot);
        }

        @Override
        public int sdkInt() {
            return Build.VERSION.SDK_INT;
        }

        @Override
        public long uptimeMillis() {
            return SystemClock.uptimeMillis();
        }
    }

    private Object resolvePowerManagerLocked() {
        if (iPowerManager != null) return iPowerManager;
        Object pm = AndroidServices.getServiceInterface("power", "android.os.IPowerManager$Stub");
        if (pm != null) {
            iPowerManager = pm;
        }
        return pm;
    }

    static boolean invokePowerManagerWakeUp(Object powerManager, long uptimeMillis) {
        if (powerManager == null) return false;
        Class<?> cls = powerManager.getClass();
        try {
            Method m4 = AndroidServices.findMethodOrNull(cls, "wakeUp", long.class, int.class, String.class, String.class);
            if (m4 != null) {
                m4.invoke(powerManager, uptimeMillis, WAKE_REASON_APPLICATION, WAKE_DETAILS, AndroidServices.SHELL_PACKAGE);
                return true;
            }
            Method m3 = AndroidServices.findMethodOrNull(cls, "wakeUp", long.class, String.class, String.class);
            if (m3 != null) {
                m3.invoke(powerManager, uptimeMillis, WAKE_DETAILS, AndroidServices.SHELL_PACKAGE);
                return true;
            }
            Method m5 = AndroidServices.findMethodOrNull(cls, "wakeUp", long.class, int.class, String.class, String.class, int.class);
            if (m5 != null) {
                m5.invoke(powerManager, uptimeMillis, WAKE_REASON_APPLICATION, WAKE_DETAILS, AndroidServices.SHELL_PACKAGE, Display.DEFAULT_DISPLAY);
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_POWER_WAKEUP_WARN: " + AndroidServices.unwrapMessage(e));
        }
        return false;
    }

    static boolean invokePowerManagerUserActivity(Object powerManager, long uptimeMillis) {
        if (powerManager == null) return false;
        Class<?> cls = powerManager.getClass();
        try {
            Method m4 = AndroidServices.findMethodOrNull(cls, "userActivity", int.class, long.class, int.class, int.class);
            if (m4 != null) {
                m4.invoke(powerManager, Display.DEFAULT_DISPLAY, uptimeMillis, USER_ACTIVITY_EVENT_OTHER, USER_ACTIVITY_FLAGS);
                return true;
            }
            Method m3 = AndroidServices.findMethodOrNull(cls, "userActivity", long.class, int.class, int.class);
            if (m3 != null) {
                m3.invoke(powerManager, uptimeMillis, USER_ACTIVITY_EVENT_OTHER, USER_ACTIVITY_FLAGS);
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_POWER_USER_ACTIVITY_WARN: " + AndroidServices.unwrapMessage(e));
        }
        return false;
    }

    private Method resolveSetDisplayPowerModeLocked() {
        if (surfaceControlSetPowerModeMethod != null) return surfaceControlSetPowerModeMethod;
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            Method m = sc.getDeclaredMethod("setDisplayPowerMode", IBinder.class, int.class);
            m.setAccessible(true);
            surfaceControlSetPowerModeMethod = m;
            return m;
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_SC_POWER_METHOD_WARN: " + AndroidServices.unwrapMessage(e));
            return null;
        }
    }

    private IBinder resolvePrimaryPhysicalDisplayTokenLocked() {
        long preferredPhysicalId = queryDefaultPhysicalDisplayId();
        // Never load libandroid_servers into the shell daemon. OEM JNI_OnLoad can
        // abort the process (not a catchable Java exception), including during
        // crash recovery before the engine publishes its Binder. Use only the
        // already-loaded framework SurfaceControl APIs here.
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            if (preferredPhysicalId != 0L) {
                try {
                    Method getTok = sc.getDeclaredMethod("getPhysicalDisplayToken", long.class);
                    getTok.setAccessible(true);
                    IBinder tok = (IBinder) getTok.invoke(null, preferredPhysicalId);
                    if (tok != null) return tok;
                } catch (ReflectiveOperationException ignored) {
                }
            }
            try {
                Method getIds = sc.getDeclaredMethod("getPhysicalDisplayIds");
                Method getTok = sc.getDeclaredMethod("getPhysicalDisplayToken", long.class);
                getIds.setAccessible(true);
                getTok.setAccessible(true);
                long[] ids = (long[]) getIds.invoke(null);
                if (ids != null && ids.length > 0) {
                    if (!IsolatedDisplayControl.canUseOnlyPanel(preferredPhysicalId, ids)) {
                        System.err.println("OPALDESK_SC_TOKEN_WARN reason=ambiguous_primary");
                        return null;
                    }
                    IBinder tok = (IBinder) getTok.invoke(null, ids[0]);
                    if (tok != null) return tok;
                }
            } catch (ReflectiveOperationException ignored) {
            }
            try {
                Method getInternal = sc.getDeclaredMethod("getInternalDisplayToken");
                getInternal.setAccessible(true);
                IBinder tok = (IBinder) getInternal.invoke(null);
                if (tok != null) return tok;
            } catch (ReflectiveOperationException ignored) {
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_SC_TOKEN_WARN: " + AndroidServices.unwrapMessage(e));
        }
        return null;
    }

    private boolean isKnownNonInternalDefaultDisplay() {
        if (services.displayManager == null) return false;
        try {
            Display display = services.displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            int type = DisplayInfoReader.queryDisplayTypeReflective(display);
            return type != ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN && type != ConnectedDisplayEnablerPolicy.TYPE_INTERNAL;
        } catch (RuntimeException failure) {
            System.err.println("OPALDESK_HOST_SCREEN_POWER_DISPLAY_INFO_WARN: " + AndroidServices.unwrapMessage(failure));
            return false;
        }
    }

    private long queryDefaultPhysicalDisplayId() {
        if (services.displayManager == null) return 0L;
        try {
            Display d0 = services.displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (d0 == null) return 0L;
            String uid = VirtualDisplayFactory.getUniqueId(d0);
            if (uid != null && uid.startsWith("local:")) {
                return Long.parseLong(uid.substring("local:".length()).trim());
            }
        } catch (RuntimeException ignored) {
        }
        return 0L;
    }

    /** Explicit per-display rotation, never falls back to the primary display or a global setting. */
    synchronized boolean setWiredDisplayRotation(int displayId, int rotation) {
        return ExternalDisplayModes.setWiredDisplayRotation(this, displayId, rotation);
    }

    boolean clearWiredDisplayRotation(int displayId) {
        return ExternalDisplayModes.clearWiredDisplayRotation(this, displayId);
    }

    @SuppressWarnings("deprecation")
    boolean setExternalDisplayMode(int displayId, int width, int height, float fps, int scalingModePref) {
        return ExternalDisplayModes.setExternalDisplayMode(this, displayId, width, height, fps, scalingModePref);
    }

    @SuppressWarnings("deprecation")
    boolean resetExternalDisplayMode(
            int displayId, Display disp, int nativeW, int nativeH,
            android.util.DisplayMetrics extMetrics, boolean hasAnisotropy, int scalingModePref) {
        return ExternalDisplayModes.resetExternalDisplayMode(this, displayId, disp, nativeW, nativeH, extMetrics,
                hasAnisotropy, scalingModePref);
    }

    static boolean isSyntheticOrAnisotropyMode(Display.Mode mode) {
        return ExternalDisplayModes.isSyntheticOrAnisotropyMode(mode);
    }

    boolean setExternalDisplayRefreshRate(int displayId, float fps) {
        return ExternalDisplayModes.setExternalDisplayRefreshRate(this, displayId, fps);
    }

    boolean applyUserPreferredDisplayMode(Display disp, int displayId, Display.Mode chosen) {
        return ExternalDisplayModes.applyUserPreferredDisplayMode(this, disp, displayId, chosen);
    }

    boolean invokeSetUserPreferredDisplayMode(Display disp, int displayId, Display.Mode chosen) {
        return ExternalDisplayModes.invokeSetUserPreferredDisplayMode(this, disp, displayId, chosen);
    }

    boolean clearUserPreferredDisplayMode(Display disp, int displayId) {
        return ExternalDisplayModes.clearUserPreferredDisplayMode(this, disp, displayId);
    }

    static boolean isCmdDisplaySuccess(ShellCommand.Result res) {
        return ExternalDisplayModes.isCmdDisplaySuccess(res);
    }

    boolean setForcedExternalDisplayScalingMode(int displayId, int mode) {
        return ExternalDisplayModes.setForcedExternalDisplayScalingMode(this, displayId, mode);
    }

    boolean setForcedExternalDisplaySize(int displayId, int width, int height) {
        return ExternalDisplayModes.setForcedExternalDisplaySize(this, displayId, width, height);
    }

    boolean clearForcedExternalDisplaySize(int displayId) {
        return ExternalDisplayModes.clearForcedExternalDisplaySize(this, displayId);
    }

    void clearAllForcedExternalDisplaySizes() {
        ExternalDisplayModes.clearAllForcedExternalDisplaySizes(this);
    }

    /**
     * Discovers connected physical external displays left in the disabled state (for example on
     * Android 15–17 after dismissing or cancelling the system "Mirror display?" prompt) and
     * enables them via {@code IDisplayManager.enableConnectedDisplay} / {@code DisplayManager} /
     * {@code cmd display enable-display}.
     *
     * @return number of previously disabled physical external displays successfully enabled
     */
    synchronized int enableDisabledConnectedExternalDisplays() {
        return ExternalDisplayActivation.enableDisabledConnectedExternalDisplays(this);
    }

    boolean powerOnSingleExternalDisplay(int displayId) {
        return ExternalDisplayActivation.powerOnSingleExternalDisplay(this, displayId);
    }

    boolean enableSingleConnectedDisplay(int displayId) {
        return ExternalDisplayActivation.enableSingleConnectedDisplay(this, displayId);
    }

    ExternalDisplayOverrideJournal.OverrideResetter createOverrideResetter() {
        return new ExternalDisplayOverrideJournal.OverrideResetter() {
            @Override
            public void resetScaling(int displayId) {
                setForcedExternalDisplayScalingMode(displayId, 0);
            }

            @Override
            public void resetSize(int displayId) {
                clearForcedExternalDisplaySize(displayId);
            }

            @Override
            public void resetPreferredMode(int displayId) {
                Display disp = null;
                if (services != null && services.displayManager != null) {
                    try {
                        disp = services.displayManager.getDisplay(displayId);
                    } catch (RuntimeException ignored) {
                    }
                }
                clearUserPreferredDisplayMode(disp, displayId);
            }

            @Override
            public void resetRotation(int displayId) {
                clearWiredDisplayRotation(displayId);
            }
        };
    }
}
