package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import io.github.lengsukq.opaldesk.daemon.util.AppIdentity;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;

/**
 * Core Wayland-style Universal Window Compositor Engine.
 *
 * <p>Delegates layout/Z-order mutations to {@link CompositorLayoutManager}, task reconciliation
 * and live display migration to {@link CompositorTaskReconciler}, and scene JSON serialization to
 * {@link CompositorSceneSerializer}, remaining 100% pure JVM unit-testable.
 */
public final class CompositorEngine {
    /** Both launch paths rejected a fresh task; unlike -1, this is not an unverified task lookup. */
    public static final int LAUNCH_REJECTED = -2;
    static final long WIDGET_ACTION_WAIT_MS = 6000L;

    /** Immutable {@code (pkg, userId)} pair identifying a managed window's app instance. */
    public static final class WindowAppTarget {
        public final String pkg;
        public final int userId;

        public WindowAppTarget(String pkg, int userId) {
            this.pkg = (pkg != null) ? pkg : "";
            this.userId = Math.max(0, userId);
        }

        public String appKey() {
            return AppIdentity.formatAppKey(pkg, userId);
        }
    }

    /** Refit only direction-managed maximized/fullscreen windows when the host canvas rotates. */
    public void refitAppOrientationWindows() {
        applyWorkspaceGeometry(true, false, 0, -1);
    }

    /** Publish the accepted caption and its content dimensions in the same scene revision. */
    public void applyWorkspaceGeometry(boolean refit, boolean densityChanged, long rendererGeneration, int compactHeaderPx) {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
        synchronized (lock) {
            boolean chromeChanged = layoutManager.updateChromeLocked(rendererGeneration, compactHeaderPx);
            if (refit) refitWindowOrientationLocked(pending);
            if (densityChanged || chromeChanged) layoutManager.reapplyWindowDpiScaleLocked(sessionsById.values(), pending);
            if (pending.isEmpty() && !chromeChanged) return;
            // A caption ACK alone is not a window mutation. In particular, a cold
            // workspace replay must not lose its empty-scene lease during first entry.
            if (!pending.isEmpty()) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        notifySceneDirty();
    }

    private void refitWindowOrientationLocked(List<CompositorLayoutManager.PendingDisplayResize> pending) {
        for (WindowSession ws : sessionsById.values()) {
            if (!WindowContract.PRES_FULLSCREEN.equals(ws.presentation)
                    && !WindowContract.PRES_MAXIMIZED.equals(ws.presentation)) continue;
            int direction = layoutManager.canFollowOrientationLocked(ws)
                    && config.isFollowAppOrientation() && !ws.manualOrientationOverride
                    && ws.orientationRequest != Integer.MIN_VALUE
                    ? AppOrientationPolicy.direction(ws.orientationRequest) : AppOrientationPolicy.FREE;
            layoutManager.applyAppOrientationLocked(ws, direction == AppOrientationPolicy.KEEP ? AppOrientationPolicy.FREE : direction,
                    System.currentTimeMillis(), pending);
        }
    }

    /** Platform bridge for launching/moving/removing fullscreen Android tasks on a displayId. */
    public interface AppRuntimeBridge {
        String resolveAppLabel(String pkg);
        default String resolveAppLabel(String pkg, int userId) { return resolveAppLabel(pkg); }
        default String resolveProfileType(int userId) { return AppIdentity.classifyProfileType(userId, "", 0, ""); }
        int launchOrMoveFullscreenApp(String pkg, String cls, int displayId, int existingTaskId);
        default int launchOrMoveFullscreenApp(String pkg, String cls, int userId, int displayId, int existingTaskId) {
            return launchOrMoveFullscreenApp(pkg, cls, displayId, existingTaskId);
        }
        default int launchIndependentFullscreenApp(String pkg, String cls, int userId, int displayId, int ownedTaskId) { return LAUNCH_REJECTED; }
        default int launchPinnedShortcutOnDisplay(String pkg, String shortcutId, int userId, int displayId, int existingTaskId) { return LAUNCH_REJECTED; }
        default boolean canLaunchPinnedShortcut() { return true; }
        default boolean canReloadPinnedShortcut(String pkg, int userId, int displayId, int taskId) {
            return canLaunchPinnedShortcut() && displayId > 0 && taskId > 0 && taskIdentityMatches(taskId, pkg, userId);
        }
        default boolean supportsIndependentLaunch(String pkg, String cls, int userId) { return false; }
        /** Strict launcher-only path; failure must never fall through to launchOrMoveFullscreenApp. */
        default boolean launchReplayApp(String pkg, String cls, int userId, int displayId, boolean independent,
                Map<Integer, Integer> ownedTasks, java.util.function.BooleanSupplier current) { return false; }
        default int findOwnedVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) { return -1; }
        default int findReplayVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) { return -1; }
        default boolean taskIdentityMatches(int taskId, String pkg, int userId) { return false; }
        default int relaunchFreshFullscreenApp(String pkg, String cls, int displayId) {
            return launchOrMoveFullscreenApp(pkg, cls, displayId, -1);
        }
        default int relaunchFreshFullscreenApp(String pkg, String cls, int userId, int displayId) {
            return relaunchFreshFullscreenApp(pkg, cls, displayId);
        }
        int findTopTaskIdOnDisplay(int displayId, String expectedPkg);
        default int findTopTaskIdOnDisplay(int displayId, String expectedPkg, int userId) {
            return findTopTaskIdOnDisplay(displayId, expectedPkg);
        }
        default List<Integer> findAllTaskIdsOnDisplay(int displayId) { return Collections.emptyList(); }
        default int findTopVisibleTaskIdOnDisplay(int displayId, String expectedPkg) {
            return findTopTaskIdOnDisplay(displayId, expectedPkg);
        }
        default int findTopVisibleTaskIdOnDisplay(int displayId, String expectedPkg, int userId) {
            return findTopVisibleTaskIdOnDisplay(displayId, expectedPkg);
        }
        default int findLifecycleVisibleTaskOnDisplay(int displayId, String pkg, int userId, int ownedTaskId) {
            return findTopVisibleTaskIdOnDisplay(displayId, pkg, userId);
        }
        default boolean isTaskRunningWithActivities(int taskId, int displayId) {
            Set<Integer> alive = collectAliveTaskIds();
            return alive != null && alive.contains(taskId);
        }
        default int inspectTaskDisplayId(int taskId) { return -1; }
        default boolean supportsCanvasTaskResize(int taskId, int displayId) { return false; }
        /** Never infer exit from a failed or unsupported task query. */
        default ParkedTaskState inspectParkedTask(int taskId, int displayId) {
            return inspectTaskDisplayId(taskId) == 0 ? ParkedTaskState.ON_HOST : ParkedTaskState.KEEP;
        }
        Set<Integer> collectAliveTaskIds();
        void removeTask(int taskId);
        /** Guard against a task returning to the host between scene reconciliation and close. */
        default boolean removeTaskOnOwnedDisplay(int taskId, int expectedDisplayId) {
            int actual = inspectTaskDisplayId(taskId);
            if (actual == 0 || (actual > 0 && actual != expectedDisplayId)) return false;
            removeTask(taskId);
            return true;
        }
        default void prepareDisplayRelease(int displayId) {}
        default void onTaskReturnedToHost(int taskId, String pkg, int userId) {}
        default void watchHostTaskAfterClose(String pkg, int userId) {}
        default boolean hasHostTask(String pkg, int userId) { return false; }
        void forceStopPackage(String pkg);
        default void forceStopPackage(String pkg, int userId) { forceStopPackage(pkg); }
        default void focusDisplay(int displayId) {}
        default int launchExplicitActivityOnDisplay(String pkg, String cls, int displayId) {
            return launchOrMoveFullscreenApp(pkg, cls, displayId, -1);
        }
        default int launchExplicitActivityOnDisplay(String pkg, String cls, int userId, int displayId) {
            return launchExplicitActivityOnDisplay(pkg, cls, displayId);
        }
        default void onAllClientSurfacesDetached() {}
        void onDisplayReleased(int displayId);
        void releaseSurfaceHandle(Object surface);
        default int getHostDisplayDpi() { return 0; }
    }

    public static final long EMPTY_DISPLAY_SETTLE_MS = 900L;
    public static final long RESIZE_RECONCILE_GRACE_MS = 2_500L;

    final Object lock = new Object();
    final DaemonConfig config;
    final VirtualDisplayPool vdPool;
    final AppRuntimeBridge runtimeBridge;
    private final Runnable onSceneDirty;
    final CompositorLayoutManager layoutManager;
    final CompositorTaskReconciler taskReconciler;

    final Map<Integer, WindowSession> sessionsById = new LinkedHashMap<>();
    final Map<Integer, Object> attachedSurfaces = new LinkedHashMap<>();
    final AtomicInteger nextWindowId = new AtomicInteger(1);
    final AtomicLong stateSeq = new AtomicLong(1L);
    public final WorkspaceReplayController workspaceReplay = new WorkspaceReplayController(this);
    private volatile IntConsumer backReconcileScheduler;
    private volatile java.util.function.BooleanSupplier comboKeyboardOuterSupplier;
    private volatile Runnable multitaskOrientationRefresh;
    public final RetentionController retention;

    public CompositorEngine(
            DaemonConfig config,
            VirtualDisplayPool vdPool,
            AppRuntimeBridge runtimeBridge,
            Runnable onSceneDirty) {
        this.config = config;
        this.vdPool = vdPool;
        this.runtimeBridge = runtimeBridge;
        this.onSceneDirty = onSceneDirty;
        this.retention = new RetentionController(this);
        this.layoutManager = new CompositorLayoutManager(config, runtimeBridge);
        this.taskReconciler = new CompositorTaskReconciler(
                lock, config, vdPool, runtimeBridge, sessionsById, attachedSurfaces,
                new CompositorTaskReconciler.ActionDispatcher() {
                    @Override public void markDirtyAndNotifyLocked() { CompositorEngine.this.markDirtyAndNotifyLocked(); }
                    @Override public void performAction(int windowId, int action, boolean forceStopOnClose) {
                        performWindowActionInternal(windowId, action, null, forceStopOnClose);
                    }
                    @Override public boolean detachMovedToHostWindow(int windowId, java.util.function.Predicate<WindowSession> guard) {
                        return detachWindowMovedToHostInternal(windowId, guard);
                    }
                    @Override public boolean performGuardedAction(int windowId, int action, boolean forceStopOnClose,
                            java.util.function.Predicate<WindowSession> guard) {
                        return performWindowActionInternal(windowId, action, null, forceStopOnClose, null, guard);
                    }
                });
    }

    public void setBackReconcileScheduler(IntConsumer scheduler) { this.backReconcileScheduler = scheduler; }
    public void setComboKeyboardOuterSupplier(java.util.function.BooleanSupplier supplier) { this.comboKeyboardOuterSupplier = supplier; }

    public void notifyBackSent(int windowId) {
        IntConsumer sched = this.backReconcileScheduler;
        if (sched != null && windowId > 0) sched.accept(windowId);
    }

    public long getStateSeq() { return stateSeq.get(); }
    public int getActiveDisplayCount() { return vdPool.getActiveCount(); }
    public int getEffectiveMaxDisplays() { return vdPool.getEffectiveMaxDisplays(); }
    public void setConfiguredMaxDisplays(int maxDisplays) { vdPool.setConfiguredMaxDisplays(maxDisplays); }
    private boolean lastReportedProtection;
    public void updateMemoryPressure(long availableKb, long totalKb, boolean protectActivity) {
        synchronized (lock) {
            vdPool.setProtectedActivity(protectActivity);
            boolean currentProtection = vdPool.isProtectedActivity();
            boolean changed = currentProtection != lastReportedProtection;
            lastReportedProtection = currentProtection;
            changed |= vdPool.updateMemoryPressure(availableKb, totalKb);
            if (availableKb >= 0 && totalKb > 0)
                changed |= vdPool.reclaimUnderPressure(sessionsById.values(), this::handleWindowEvictedLocked);
            if (changed) markDirtyAndNotifyLocked();
        }
    }
    public void holdResourceReclaim(int durationMs) {
        synchronized (lock) {
            vdPool.holdProtectedActivity(durationMs);
            boolean protectedNow = vdPool.isProtectedActivity();
            if (lastReportedProtection != protectedNow) {
                lastReportedProtection = protectedNow;
                markDirtyAndNotifyLocked();
            }
        }
    }
    public void setResourceMode(int mode) {
        synchronized (lock) {
            vdPool.setResourceMode(mode);
            markDirtyAndNotifyLocked();
        }
    }

    public void reapplyWindowDpiScale() {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
        boolean changed;
        synchronized (lock) {
            changed = layoutManager.reapplyWindowDpiScaleLocked(sessionsById.values(), pending);
            if (changed) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        if (changed) notifySceneDirty();
    }

    public void reapplyAppDpi(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
        boolean changed;
        synchronized (lock) {
            changed = layoutManager.reapplyAppDpiLocked(sessionsById.values(), pkg, pending);
            if (changed) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        if (changed) notifySceneDirty();
    }

    public void reapplyTargetFps(float autoFallbackFps) {
        synchronized (lock) {
            int cfgFps = config.getTargetFps();
            float effFps = DisplayGeometryUtil.clampFps(cfgFps > 0 ? cfgFps : autoFallbackFps, 60f);
            for (WindowSession ws : sessionsById.values()) {
                Object surf = attachedSurfaces.get(ws.windowId);
                if (surf != null && ws.isLive()) {
                    vdPool.updateSurfaceFrameRateIfActive(ws.windowId, surf, effFps);
                }
            }
            System.out.println("OPALDESK_WINDOW_FPS_REAPPLIED cfgFps=" + cfgFps + " effFps=" + effFps);
        }
    }

    public int getWindowCount() { synchronized (lock) { return sessionsById.size(); } }
    public Set<String> getOpenWindowPackages() { synchronized (lock) { return CompositorSceneSerializer.getOpenWindowPackages(sessionsById.values()); } }
    public List<WindowAppTarget> getOpenWindowAppTargets() { synchronized (lock) { return CompositorSceneSerializer.getOpenWindowAppTargets(sessionsById.values()); } }
    public WindowSession getWindowSnapshot(int windowId) { synchronized (lock) { return sessionsById.get(windowId); } }
    /** Snapshot only display IDs for the read-only phone preview security check. Do not call platform under lock. */
    public int[] liveWindowDisplayIds() {
        synchronized (lock) {
            return sessionsById.values().stream().filter(w -> w.displayId > 0 && w.isLive())
                    .mapToInt(w -> w.displayId).distinct().toArray();
        }
    }
    /** Current renderer's attached child only; caller holds the admitted renderer operation. */
    public String attachedWindowDisplayUniqueId(int displayId) {
        if (displayId <= 0) return null;
        synchronized (lock) {
            for (WindowSession w : sessionsById.values()) {
                if (w.displayId == displayId && w.isLive() && !w.isMinimized() && !w.stageParked
                        && w.taskId > 0 && w.taskConfirmedDisplayId == displayId
                        && attachedSurfaces.containsKey(w.windowId) && w.vdUniqueId != null
                        && !w.vdUniqueId.isEmpty()) return w.vdUniqueId;
            }
            return null;
        }
    }

    public WindowSession getFocusedLiveWindow() { synchronized (lock) { return CompositorSceneSerializer.getFocusedLiveWindow(sessionsById.values()); } }

    /** Direct input is permitted only for the current, attached, confirmed and geometrically unchanged task. */
    public WindowSession getDirectRemoteWindow(RenderedWindowGeometry hit) {
        synchronized (lock) {
            WindowSession ws = sessionsById.get(hit.windowId);
            if (ws == null || !ws.isLive() || ws.isMinimized() || !ws.focused
                    || !hit.validGeometry() || !java.util.Objects.equals(ws.presentation, hit.presentation)
                    || !java.util.Objects.equals(ws.frame, hit.frame)
                    || !hit.matchesLayer(ws.windowId, ws.zOrder)
                    || ws.displayId != hit.displayId || ws.taskId != hit.taskId || ws.taskId <= 0
                    || ws.taskConfirmedDisplayId != ws.displayId || !java.util.Objects.equals(ws.vdUniqueId, hit.uniqueId)
                    || ws.contentWidth != hit.width || ws.contentHeight != hit.height
                    || !attachedSurfaces.containsKey(ws.windowId)) return null;
            int others = 0;
            for (WindowSession other : sessionsById.values()) {
                if (other == ws || other.isMinimized()) continue;
                if (!java.util.Objects.equals(other.frame, hit.blockers.get(other.windowId))
                        || !hit.matchesLayer(other.windowId, other.zOrder)) return null;
                others++;
            }
            if (others != hit.blockers.size()) return null;
            return ws;
        }
    }

    public int openOrFocusWindow(String pkg, String activityClass, int reqLeft, int reqTop, int reqRight, int reqBottom) {
        return openOrFocusWindow(pkg, activityClass, AppIdentity.PRIMARY_USER_ID, reqLeft, reqTop, reqRight, reqBottom);
    }
    public int openOrFocusWindow(String pkg, String activityClass, int userId, int reqLeft, int reqTop, int reqRight, int reqBottom) {
        return openOrFocusWindow(pkg, activityClass, userId, reqLeft, reqTop, reqRight, reqBottom, false);
    }
    public int openOrFocusWindow(String pkg, String activityClass, int userId, int reqLeft, int reqTop, int reqRight, int reqBottom, boolean independent) {
        return openOrFocusWindow(pkg, activityClass, userId, reqLeft, reqTop, reqRight, reqBottom, independent, false, -1);
    }
    public int openPinnedShortcutWindow(String pkg, String shortcutId, String label, int userId, int reqLeft, int reqTop, int reqRight, int reqBottom) {
        return WindowSurfaceLifecycle.openPinnedShortcutWindow(this, pkg, shortcutId, label, userId, reqLeft, reqTop, reqRight, reqBottom);
    }
    /** Allocate/focus a normal managed window, but let the original widget action start its task. */
    public int prepareWidgetActionWindow(String pkg, int userId) { return openOrFocusWindow(pkg, "", userId, 0, 0, 0, 0, false, true, -1); }
    /** Restore an exact saved instance, rather than focusing an arbitrary same-package window. */
    public int restoreWindowInstance(String pkg, String cls, int userId, int left, int top, int right, int bottom, int slot, boolean independent) {
        if (slot < 0 || slot > 9999) return -1;
        return openOrFocusWindow(pkg, cls, userId, left, top, right, bottom, independent || slot > 0, false, slot);
    }
    /** Stage group selection already resolves existing windows; never hijack one from another group. */
    public int openStageWindow(String pkg, String cls, int userId, int left, int top, int right, int bottom, boolean independent) {
        return WindowSurfaceLifecycle.openStageWindow(this, pkg, cls, userId, left, top, right, bottom, independent);
    }
    private int openOrFocusWindow(String pkg, String activityClass, int userId, int reqLeft, int reqTop, int reqRight, int reqBottom, boolean independent, boolean widgetAction, int requestedSlot) {
        return WindowSurfaceLifecycle.openOrFocusWindow(this, pkg, activityClass, userId, reqLeft, reqTop, reqRight, reqBottom, independent, widgetAction, requestedSlot);
    }

    public int attachWindowSurface(
            int windowId, Object surface, int reqContentW, int reqContentH, int reqDpi, float fps) {
        return WindowSurfaceLifecycle.attachWindowSurface(this, windowId, surface, reqContentW, reqContentH, reqDpi,
                fps);
    }

    public int migrateLiveWindowsToCurrentDisplayDriver() {
        return WindowSurfaceLifecycle.migrateLiveWindowsToCurrentDisplayDriver(this);
    }

    public boolean detachWindowSurface(int windowId, boolean releaseDisplay) {
        return WindowSurfaceLifecycle.detachWindowSurface(this, windowId, releaseDisplay);
    }

    public void setMultitaskOrientationRefresh(Runnable callback) { multitaskOrientationRefresh = callback; }

    public boolean shouldObserveAppOrientation() { return MultitaskOrientationObservation.shouldObserve(this); }

    public Map<Integer, MultitaskOrientationObservation> captureMultitaskOrientationTargets() {
        return MultitaskOrientationObservation.capture(this);
    }

    public boolean onMultitaskAppOrientationObserved(MultitaskOrientationObservation observed,
            int taskId, int displayId, int userId, String pkg, String activityKey, int request, boolean runtimeRequest) {
        return MultitaskOrientationObservation.apply(this, observed, taskId, displayId, userId, pkg, activityKey, request, runtimeRequest);
    }

    /** Apply only to a confirmed live task belonging to an OpalDesk window. */
    public boolean onAppOrientationRequested(int taskId, int displayId, String activityKey, int request, boolean runtimeRequest) {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>(1);
        synchronized (lock) {
            if (!config.isFollowAppOrientation() || taskId <= 0 || displayId <= 0) return false;
            WindowSession target = null;
            for (WindowSession ws : sessionsById.values()) {
                if (!ws.isLive() || ws.taskId != taskId || ws.displayId != displayId
                        || ws.taskConfirmedDisplayId != displayId) continue;
                if (target != null) return false;
                target = ws;
            }
            if (target == null || target.multitaskFrame || target.manualOrientationOverride || activityKey == null
                    || !activityKey.startsWith(target.pkg + "/")) return false;
            int direction = AppOrientationPolicy.direction(request);
            boolean canvasOwnsSize = target.canvasFrame || target.canvasResizeInFlight;
            boolean canvasYields = target.canvasFrame && direction == AppOrientationPolicy.KEEP;
            if (!canvasOwnsSize && !layoutManager.canFollowOrientationLocked(target)) {
                System.out.println("OPALDESK_ORIENTATION_DEFER wid=" + target.windowId + " presentation=" + target.presentation);
                return false;
            }
            if (target.isRepeatedOrientation(activityKey, request, runtimeRequest)) return false;
            if (canvasYields) layoutManager.releaseCanvasLocked(sessionsById.values(), target, pending);
            target.orientationActivityKey = activityKey;
            target.orientationRequest = request;
            // Retain the latest app request for deliberate fullscreen/maximize actions,
            // but never reshape an explicitly chosen floating window.
            boolean userGeometry = target.userAdjustedGeometry && WindowContract.PRES_FLOATING.equals(target.presentation);
            if (userGeometry && !canvasOwnsSize) return false;
            boolean follows = !canvasOwnsSize || canvasYields;
            boolean resized = follows && !userGeometry && layoutManager.canFollowOrientationLocked(target) && layoutManager.applyAppOrientationLocked(target, direction, System.currentTimeMillis(), pending);
            System.out.println("OPALDESK_ORIENTATION_REQUEST wid=" + target.windowId + " task=" + taskId
                    + " display=" + displayId + " request=" + request + " source=" + (runtimeRequest ? "runtime" : "manifest")
                    + " presentation=" + target.presentation + " resized=" + resized
                    + " buffer=" + target.contentWidth + "x" + target.contentHeight);
            stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        notifySceneDirty();
        return true;
    }

    public void restoreAutomaticOrientationWindows() {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
        synchronized (lock) {
            for (WindowSession ws : sessionsById.values()) {
                if (!ws.manualOrientationOverride && (ws.orientationRequest != Integer.MIN_VALUE || ws.preAutoOrientationFrame != null)) {
                    layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.FREE, System.currentTimeMillis(), pending);
                }
                ws.orientationActivityKey = "";
                ws.orientationRequest = Integer.MIN_VALUE;
            }
            stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        notifySceneDirty();
    }

    /** Only unexpected process death gets a recovery grace; normal ownership release does not. */
    public void detachAfterHelperDeath() { detachAllClientSurfaces(true); }

    public void detachAllClientSurfaces() { detachAllClientSurfaces(false); }

    private void detachAllClientSurfaces(boolean recoveringHelper) {
        try {
            WindowSurfaceLifecycle.detachAllClientSurfaces(this, recoveringHelper);
        } finally {
            List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
            boolean dirty;
            synchronized (lock) {
                dirty = layoutManager.resetChromeLocked();
                for (WindowSession ws : sessionsById.values())
                    dirty |= layoutManager.releaseCanvasLocked(sessionsById.values(), ws, pending);
                if (dirty) stateSeq.incrementAndGet();
            }
            flushPendingResizes(pending);
            if (dirty) notifySceneDirty();
        }
    }

    public boolean updateWindowFrame(int windowId, int left, int top, int right, int bottom, String presentation) {
        return updateWindowFrame(windowId, left, top, right, bottom, presentation, null);
    }

    public boolean updateWindowFrame(int windowId, int left, int top, int right, int bottom, String presentation, CanvasFrameTarget target) {
        if (CanvasFrameTarget.isRequired(presentation)) return CanvasFrameUpdates.apply(this, windowId, left, top, right, bottom, presentation, target);
        boolean owned = CanvasFrameTarget.isOwnedDesktop(presentation);
        boolean nativeAllowed = owned && OwnedDesktopFrames.nativeAllowed(this, windowId, target);
        if (owned && target != null && target.undo)
            return nativeAllowed && OwnedDesktopFrames.undo(this, windowId, target, left, top, right, bottom);
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>(1);
        boolean enteredMultitask = false;
        synchronized (lock) {
            WindowSession ws = sessionsById.get(windowId);
            if (ws == null || !CanvasFrameTarget.admits(target, ws, presentation)) return false;
            if (owned) {
                if (!target.matchesBefore(ws)) return false;
                nativeAllowed &= vdPool.confirmsCurrentGeometry(ws);
                presentation = WindowContract.PRES_FLOATING; // same normal DeX layout and policy path
            }
            TransientFrameRequest request = TransientFrameRequest.prepare(ws, presentation,
                    (long) right - left, (long) bottom - top, config.hasAppRenderResolution(ws.pkg));
            if (request == TransientFrameRequest.REJECTED) return false;
            if (request == TransientFrameRequest.NO_CHANGE) return true;
            enteredMultitask = request == TransientFrameRequest.ENTER_MULTITASK;
            if (request == TransientFrameRequest.DESKTOP) ws.userAdjustedGeometry = true;
            else {
                layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.FREE, System.currentTimeMillis(), pending);
            }
            layoutManager.applyFrameUpdateLocked(sessionsById.values(), ws, left, top, right, bottom,
                    request.layoutOperation(presentation), pending);
            if (request == TransientFrameRequest.DESKTOP) ws.preAutoOrientationFrame = null;
            stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        notifySceneDirty();
        Runnable refresh = multitaskOrientationRefresh;
        if (enteredMultitask && refresh != null) {
            try { refresh.run(); }
            catch (RuntimeException failure) {
                System.err.println("OPALDESK_MULTITASK_ORIENTATION_REFRESH_FAILED " + failure.getClass().getSimpleName());
            }
        }
        return !owned || nativeAllowed && OwnedDesktopFrames.confirmed(this, windowId, target, left, top, right, bottom);
    }

    public boolean resizeWindowDisplay(int windowId, int contentW, int contentH, int reqDpi) {
        int cw, ch, dpi;
        boolean needResize;
        VirtualDisplayPool.ResizeRequest request = null;
        synchronized (lock) {
            WindowSession ws = sessionsById.get(windowId);
            if (ws == null) return false;
            cw = DisplayGeometryUtil.alignEven(contentW, 240, DisplayGeometryUtil.MAX_WINDOW_EDGE_PX);
            ch = DisplayGeometryUtil.alignEven(contentH, 200, DisplayGeometryUtil.MAX_WINDOW_EDGE_PX);
            int customDpi = config.resolveEffectiveCustomDpi(ws.pkg);
            dpi = (reqDpi > 0) ? DisplayGeometryUtil.clampDpi(reqDpi)
                    : (customDpi > 0 ? customDpi : io.github.lengsukq.opaldesk.input.DisplayTuningBounds.resolveResponsiveDpi(
                            layoutManager.responsiveWorkspaceDpiLocked(), config.resolveEffectiveWindowScalePct(ws.pkg)));
            if (ws.canvasFrame || config.hasAppRenderResolution(ws.pkg)) {
                int[] pinned = layoutManager.computeWindowSpecLocked(ws.frame, ws.headerlessWorkspace() || WindowContract.PRES_FULLSCREEN.equals(ws.presentation), ws.pkg);
                cw = pinned[0]; ch = pinned[1]; dpi = pinned[2];
            }
            needResize = (cw != ws.contentWidth || ch != ws.contentHeight || dpi != ws.contentDpi);
            if (needResize || vdPool.hasUnconfirmedResize(windowId)) {
                ws.contentWidth = cw;
                ws.contentHeight = ch;
                ws.contentDpi = dpi;
                ws.markResized(System.currentTimeMillis());
                request = vdPool.reserveResize(windowId, cw, ch, dpi);
            }
        }
        if (request != null) {
            vdPool.applyResize(request);
            CanvasFrameUpdates.confirmIfSettled(this, windowId, request);
        }
        return true;
    }

    public boolean performWindowAction(int windowId, int action, byte[] optionalPreMinimizeSnapshot) {
        return performWindowActionInternal(windowId, action, optionalPreMinimizeSnapshot, true);
    }

    /** Recheck under the same compositor lock as CLOSE; an animated drop may outlive the task it targeted. */
    public boolean closeVerifiedWindow(int id, int display, int task, String uniqueDisplay) {
        if (display <= 0 || task <= 0 || uniqueDisplay == null || uniqueDisplay.isEmpty()) return false;
        // The system query can block. Do it outside the compositor lock, then recheck the lease inside it.
        if (runtimeBridge.inspectTaskDisplayId(task) != display) return false;
        return performWindowActionInternal(id, WindowContract.WIN_ACTION_CLOSE, null, false, null,
                ws -> ws.isLive() && !ws.stageParked && !ws.multitaskFrame &&
                        !WindowContract.PRES_FULLSCREEN.equals(ws.presentation) &&
                        ws.displayId == display && ws.taskId == task && ws.taskConfirmedDisplayId == display &&
                        uniqueDisplay.equals(ws.vdUniqueId));
    }

    /**
     * Detaches an OpalDesk window session and releases its VirtualDisplay without removing or
     * force-stopping the underlying Android task, used when the task has migrated back to host
     * Display 0 (e.g. user switched to the app on the tablet).
     */
    private boolean detachWindowMovedToHostInternal(int windowId, java.util.function.Predicate<WindowSession> guard) {
        return WindowActions.detachWindowMovedToHostInternal(this, windowId, guard);
    }

    private boolean performWindowActionInternal(
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose) {
        return WindowActions.performWindowActionInternal(this, windowId, action, optionalPreMinimizeSnapshot,
                forceStopOnClose);
    }

    boolean performWindowActionInternal(
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose, Object rejectedSurface) {
        return WindowActions.performWindowActionInternal(this, windowId, action, optionalPreMinimizeSnapshot,
                forceStopOnClose, rejectedSurface);
    }

    boolean performWindowActionInternal(
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose,
            Object rejectedSurface, java.util.function.Predicate<WindowSession> guard) {
        return WindowActions.performWindowActionInternal(this, windowId, action, optionalPreMinimizeSnapshot,
                forceStopOnClose, rejectedSurface, guard);
    }

    public byte[] getHibernatedSnapshotBytes(int windowId) {
        synchronized (lock) {
            WindowSession ws = sessionsById.get(windowId);
            return (ws != null) ? ws.hibernatedSnapshotBytes : null;
        }
    }

    public void updateCachedSnapshot(int windowId, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        synchronized (lock) {
            WindowSession ws = sessionsById.get(windowId);
            if (ws != null) { ws.hibernatedSnapshotBytes = bytes; ws.snapshotVersion++; }
        }
    }

    public boolean reconcileWindowAfterBack(int windowId) { return taskReconciler.reconcileWindowAfterBack(windowId); }
    public void reconcileWithSystemTasks() { taskReconciler.reconcileWithSystemTasks(System.currentTimeMillis()); }
    public void reconcileWithSystemTasks(long now) { taskReconciler.reconcileWithSystemTasks(now); }

    public String getFullscreenWindowTitle() {
        synchronized (lock) { return CompositorSceneSerializer.getFullscreenWindowTitle(sessionsById.values()); }
    }

    public boolean exitFullscreenIfActive() {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>();
        boolean restored;
        synchronized (lock) {
            restored = layoutManager.exitFullscreenIfActiveLocked(sessionsById.values(), pending);
            if (restored) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        if (restored) notifySceneDirty();
        return restored;
    }

    public boolean snapFocusedWindow(boolean leftHalf) {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>(1);
        boolean changed;
        synchronized (lock) {
            changed = layoutManager.snapFocusedWindowLocked(
                    sessionsById.values(), leftHalf, System.currentTimeMillis(), pending);
            if (changed) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        if (changed) notifySceneDirty();
        return changed;
    }

    public boolean applyQuickSplitTwo() {
        List<CompositorLayoutManager.PendingDisplayResize> pending = new ArrayList<>(2);
        boolean changed;
        synchronized (lock) {
            changed = layoutManager.applyQuickSplitTwoLocked(
                    sessionsById.values(), System.currentTimeMillis(), pending);
            if (changed) stateSeq.incrementAndGet();
        }
        flushPendingResizes(pending);
        if (changed) notifySceneDirty();
        return changed;
    }

    public boolean switchNextWindow() {
        synchronized (lock) {
            boolean changed = layoutManager.switchNextWindowLocked(
                    sessionsById.values(), System.currentTimeMillis());
            if (changed) markDirtyAndNotifyLocked();
            return changed;
        }
    }

    public void minimizeAllWindows() {
        List<Object> surfacesToRelease = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (lock) {
            boolean changed = false;
            for (WindowSession ws : sessionsById.values()) {
                if (ws.isMinimized() && !ws.stageParked) continue;
                ws.setStageParked(false);
                if (ws.displayId > 0) vdPool.detachSurfaceOnly(ws.windowId);
                Object surf = attachedSurfaces.remove(ws.windowId);
                if (surf != null) surfacesToRelease.add(surf);
                layoutManager.restoreFullscreenBeforeMinimizeLocked(ws);
                ws.state = WindowContract.STATE_MINIMIZED;
                ws.minimizedAtMs = now;
                ws.focused = false;
                changed = true;
            }
            if (changed) markDirtyAndNotifyLocked();
        }
        for (Object s : surfacesToRelease) runtimeBridge.releaseSurfaceHandle(s);
        runtimeBridge.onAllClientSurfacesDetached();
    }

    public void closeAllWindows(boolean removeUnderlyingTasks) {
        WindowTeardown closing = new WindowTeardown(vdPool, runtimeBridge, removeUnderlyingTasks);
        synchronized (lock) {
            for (WindowSession ws : sessionsById.values()) {
                layoutManager.rememberWindowBoundsLocked(ws);
                closing.collect(ws);
            }
            closing.claim(attachedSurfaces.values());
            attachedSurfaces.clear();
            sessionsById.clear();
            io.github.lengsukq.opaldesk.daemon.util.Cleanup.run("scene notification", this::markDirtyAndNotifyLocked);
        }
        closing.release();
        synchronized (lock) {
            if (!attachedSurfaces.isEmpty()) return;
        }
        runtimeBridge.onAllClientSurfacesDetached();
    }

    public String toSceneJson() {
        synchronized (lock) {
            java.util.function.BooleanSupplier comboSup = this.comboKeyboardOuterSupplier;
            boolean comboKbdOuter = comboSup != null && comboSup.getAsBoolean();
            return CompositorSceneSerializer.toSceneJson(
                    sessionsById.values(), stateSeq.get(), config, vdPool, comboKbdOuter,
                    layoutManager.chromeRendererGenerationLocked(), layoutManager.compactHeaderPxLocked(),
                    retention.getProtectionRevision(), retention.getReclaimSeq(), vdPool.isMemorySampleKnown());
        }
    }

    void handleWindowEvictedLocked(WindowSession victim, byte[] snapshotBytes) {
        int oldDisplayId = victim.displayId;
        victim.displayId = -1;
        victim.helperReattachDeadlineMs = 0L;
        ++victim.surfaceGeneration;
        victim.taskConfirmedDisplayId = -1;
        victim.vdUniqueId = "";
        if (!victim.isMinimized()) victim.state = WindowContract.STATE_HIBERNATED;
        victim.focused = false;
        if (snapshotBytes != null && snapshotBytes.length > 0) {
            victim.hibernatedSnapshotBytes = snapshotBytes;
            victim.snapshotVersion++;
        }
        Object surf = attachedSurfaces.remove(victim.windowId);
        if (surf != null) runtimeBridge.releaseSurfaceHandle(surf);
        if (oldDisplayId > 0) runtimeBridge.onDisplayReleased(oldDisplayId);
        if (victim.reclaimReason == null || victim.reclaimReason.isEmpty()) victim.reclaimReason = "AUTO_RECLAIM";
        retention.onWindowEvicted(victim);
    }

    WindowSession findByPackageAndUserLocked(String pkg, int userId) {
        int safeUserId = Math.max(0, userId);
        for (WindowSession ws : sessionsById.values()) {
            if (!ws.isPinnedShortcut() && ws.matchesApp(pkg, safeUserId)) return ws;
        }
        return null;
    }
    WindowSession findByShortcutLocked(String pkg, int userId, String shortcutId) {
        int safeUserId = Math.max(0, userId);
        for (WindowSession ws : sessionsById.values()) {
            if (ws.isPinnedShortcut() && ws.matchesShortcut(pkg, safeUserId, shortcutId)) return ws;
        }
        return null;
    }
    boolean hasExistingApp(String pkg, int userId) { synchronized (lock) { return findByPackageAndUserLocked(pkg, userId) != null; } }
    WindowSession findGeometrySlotLocked(String pkg, int userId, int slot) {
        for (WindowSession ws : sessionsById.values()) {
            if (!ws.isPinnedShortcut() && ws.matchesApp(pkg, userId) && ws.geometryInstanceSlot == slot) return ws;
        }
        return null;
    }
    boolean hasOtherWindowForSameAppLocked(WindowSession target) {
        if (target == null || target.pkg == null || target.pkg.isEmpty()) return false;
        for (WindowSession other : sessionsById.values()) {
            if (other != target && target.pkg.equals(other.pkg) && target.userId == other.userId) return true;
        }
        return false;
    }

    void flushPendingResizes(List<CompositorLayoutManager.PendingDisplayResize> pending) {
        if (pending == null || pending.isEmpty()) return;
        for (CompositorLayoutManager.PendingDisplayResize req : pending) {
            VirtualDisplayPool.ResizeRequest request;
            synchronized (lock) {
                WindowSession ws = sessionsById.get(req.windowId);
                if (ws == null || ws.contentWidth != req.width
                        || ws.contentHeight != req.height || ws.contentDpi != req.dpi) continue;
                request = vdPool.reserveResize(req.windowId, req.width, req.height, req.dpi);
            }
            vdPool.applyResize(request);
            CanvasFrameUpdates.confirmIfSettled(this, req.windowId, request);
        }
    }

    public boolean refreshMultitaskSurface(int id, int display, int task, String unique,
            long generation, int width, int height, int dpi) {
        return refreshFittedSurface(id, display, task, unique, generation, width, height, dpi, null);
    }
    public boolean refreshFittedSurface(int id, int display, int task, String unique, long generation, int width, int height, int dpi, String owner) {
        return WindowSurfaceLifecycle.refreshFittedSurface(this, id, display, task, unique, generation, width, height, dpi, owner);
    }

    void notifySceneDirty() {
        if (onSceneDirty != null) onSceneDirty.run();
    }

    void markDirtyAndNotifyLocked() {
        stateSeq.incrementAndGet();
        if (onSceneDirty != null) onSceneDirty.run();
    }
}
