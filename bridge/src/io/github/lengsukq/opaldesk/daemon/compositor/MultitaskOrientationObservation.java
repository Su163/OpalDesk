package io.github.lengsukq.opaldesk.daemon.compositor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A task observation for a managed slot only; it is never an automatic resize request. */
public final class MultitaskOrientationObservation {
    private final WindowSession window;
    public final int taskId, displayId, userId;
    public final String pkg;
    private final long surfaceGeneration, ownerGeneration, launchAt, stageGeneration;
    private final String uniqueId;

    private MultitaskOrientationObservation(WindowSession window) {
        this.window = window;
        taskId = window.taskId;
        displayId = window.displayId;
        userId = window.userId;
        pkg = window.pkg;
        surfaceGeneration = window.surfaceGeneration;
        ownerGeneration = window.multitaskOrientationOwnerGeneration;
        launchAt = window.lastLaunchAtMs;
        stageGeneration = window.stageGeneration;
        uniqueId = window.vdUniqueId;
    }

    static boolean ownsManagedSlot(WindowSession ws) {
        return ws.multitaskFrame && ws.preStageFrame != null && ws.isLive() && !ws.isMinimized()
                && ws.replay == null && !ws.widgetActionOnly;
    }

    private static boolean confirmed(WindowSession ws) {
        return ws.isLive() && ws.taskId > 0 && ws.taskConfirmedDisplayId == ws.displayId;
    }

    boolean current(WindowSession candidate) {
        return candidate == window && ownsManagedSlot(candidate) && confirmed(candidate)
                && taskId == candidate.taskId && displayId == candidate.displayId
                && userId == candidate.userId && pkg.equals(candidate.pkg)
                && surfaceGeneration == candidate.surfaceGeneration
                && ownerGeneration == candidate.multitaskOrientationOwnerGeneration
                && launchAt == candidate.lastLaunchAtMs && stageGeneration == candidate.stageGeneration
                && Objects.equals(uniqueId, candidate.vdUniqueId);
    }

    static boolean shouldObserve(CompositorEngine engine) {
        synchronized (engine.lock) {
            if (engine.config.isFollowAppOrientation() && !engine.sessionsById.isEmpty()) return true;
            return engine.sessionsById.values().stream().anyMatch(MultitaskOrientationObservation::ownsManagedSlot);
        }
    }

    /** Capture identity BEFORE the external TaskInfo query. No platform call while holding the lock. */
    static Map<Integer, MultitaskOrientationObservation> capture(CompositorEngine engine) {
        Map<Integer, MultitaskOrientationObservation> observations = new HashMap<>();
        Set<Integer> seen = new HashSet<>();
        Set<Integer> ambiguous = new HashSet<>();
        synchronized (engine.lock) {
            for (WindowSession ws : engine.sessionsById.values()) {
                if (!confirmed(ws)) continue;
                if (!seen.add(ws.taskId)) ambiguous.add(ws.taskId);
                if (ownsManagedSlot(ws)) observations.put(ws.taskId, new MultitaskOrientationObservation(ws));
            }
        }
        ambiguous.forEach(observations::remove);
        return observations;
    }

    static boolean apply(CompositorEngine engine, MultitaskOrientationObservation observed,
            int taskId, int displayId, int userId, String pkg, String activityKey, int request, boolean runtimeRequest) {
        if (observed == null || observed.taskId != taskId || observed.displayId != displayId
                || observed.userId != userId || !observed.pkg.equals(pkg)
                || activityKey == null || !activityKey.startsWith(pkg + "/") || request == Integer.MIN_VALUE) return false;
        boolean directionChanged;
        synchronized (engine.lock) {
            WindowSession target = engine.sessionsById.get(observed.window.windowId);
            if (target == null || !observed.current(target)
                    || engine.sessionsById.values().stream().anyMatch(other ->
                            other != target && confirmed(other) && other.taskId == taskId)) return false;
            int previousDirection = target.multitaskAppOrientationDirection();
            boolean sameCurrentObservation = target.multitaskOrientationObservation != null
                    && target.multitaskOrientationObservation.current(target);
            if (sameCurrentObservation && activityKey.equals(target.multitaskOrientationActivityKey)
                    && (!runtimeRequest || target.multitaskOrientationRequest == request)) return false;
            target.multitaskOrientationObservation = observed;
            target.multitaskOrientationActivityKey = activityKey;
            target.multitaskOrientationRequest = request;
            directionChanged = previousDirection != AppOrientationPolicy.direction(request);
            if (directionChanged) engine.stateSeq.incrementAndGet();
        }
        if (directionChanged) engine.notifySceneDirty();
        return true;
    }
}
