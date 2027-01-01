package io.github.lengsukq.opaldesk.daemon.compositor;

import java.util.HashMap;
import java.util.Map;

/**
 * R2 retention bindings and commands for one {@link CompositorEngine}. Every operation checks
 * the live window object under the engine lock; a recycled window id is never a valid binding.
 */
public final class RetentionController {
    private final CompositorEngine engine;
    private final Map<String, WindowSession> longTerm = new HashMap<>();
    private long protectionRevision = 1L;
    private long reclaimSeq = 0L;

    RetentionController(CompositorEngine engine) { this.engine = engine; }

    public long getProtectionRevision() {
        synchronized (engine.lock) { return protectionRevision; }
    }

    public long getReclaimSeq() {
        synchronized (engine.lock) { return reclaimSeq; }
    }

    void onWindowEvicted(WindowSession victim) { victim.reclaimSeq = ++reclaimSeq; }

    public void invalidateMemorySample() {
        synchronized (engine.lock) {
            boolean wasKnown = engine.vdPool.isMemorySampleKnown();
            engine.vdPool.invalidateMemorySample();
            if (wasKnown) engine.markDirtyAndNotifyLocked();
        }
    }

    private static String appKey(String pkg, int userId) {
        return Math.max(0, userId) + "|" + (pkg != null ? pkg : "");
    }

    public boolean setTemporaryProtection(int windowId, boolean enabled) {
        synchronized (engine.lock) {
            WindowSession ws = engine.sessionsById.get(windowId);
            if (ws == null || ws.displayId <= 0 || ws.isHibernated()) return false;
            if (ws.temporaryProtected == enabled) return true;
            ws.temporaryProtected = enabled;
            protectionRevision++;
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }

    public boolean setAppLongTermProtection(String pkg, int userId, int selectedWindowId) {
        synchronized (engine.lock) {
            String key = appKey(pkg, userId);
            WindowSession bound = longTerm.get(key);
            // A single live binding stays put across focus changes and repeated reapply attempts.
            // Move it only after the preference is cleared or the original session really ended.
            if (bound != null && engine.sessionsById.get(bound.windowId) == bound) {
                bound.appProtected = true;
                return true;
            }
            WindowSession target = selectedWindowId > 0 ? engine.sessionsById.get(selectedWindowId) : null;
            if (target != null && !target.matchesApp(pkg, userId)) target = null;
            if (target == null || target.displayId <= 0 || target.isHibernated()) {
                for (WindowSession candidate : engine.sessionsById.values()) {
                    if (candidate.displayId <= 0 || candidate.isHibernated()
                            || !candidate.matchesApp(pkg, userId)) continue;
                    if (target == null || candidate.focused) target = candidate;
                    if (candidate.focused) break;
                }
            }
            if (target == null) return false;
            WindowSession previous = longTerm.put(key, target);
            if (previous != null && previous != target) previous.appProtected = false;
            target.appProtected = true;
            protectionRevision++;
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }

    public boolean clearAppLongTermProtection(String pkg, int userId) {
        synchronized (engine.lock) {
            WindowSession previous = longTerm.remove(appKey(pkg, userId));
            if (previous != null) previous.appProtected = false;
            protectionRevision++;
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }

    public boolean updateWindowZone(int windowId, String zoneId) {
        synchronized (engine.lock) {
            WindowSession ws = engine.sessionsById.get(windowId);
            if (ws == null) return false;
            String next = zoneId != null ? zoneId.trim() : "";
            if (next.length() > 24) next = next.substring(0, 24);
            if (next.equals(ws.zoneId)) return true;
            ws.zoneId = next;
            protectionRevision++;
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }

    /** Only a real user pointer/key/focus interaction; restore/render callbacks must not call it. */
    public void recordWindowInteraction(int windowId) {
        synchronized (engine.lock) {
            WindowSession ws = engine.sessionsById.get(windowId);
            if (ws != null) ws.lastInteractionAtMs = System.currentTimeMillis();
        }
    }

    /**
     * One user-confirmed yield. The host already showed the exact victim and received consent;
     * this re-verifies the revision and that the window is still a protected, non-visible
     * background window before releasing only that binding.
     */
    public boolean releaseUserConfirmedYield(int victimWindowId, long expectedProtectionRevision) {
        synchronized (engine.lock) {
            if (expectedProtectionRevision != protectionRevision) return false;
            WindowSession ws = engine.sessionsById.get(victimWindowId);
            long now = System.currentTimeMillis();
            if (ws == null || ws.displayId <= 0 || !ws.isManualProtected() || ws.focused
                    || ws.stageParked || ws.isStageProtected() || ws.isHelperRecoveryProtected(now)
                    || !ws.isMinimized()) return false;
            byte[] snap = ws.taskId > 0 ? engine.vdPool.captureSnapshotIfPossible(ws.taskId) : null;
            engine.vdPool.releaseLease(victimWindowId);
            ws.reclaimReason = "USER_CONFIRMED";
            engine.handleWindowEvictedLocked(ws, snap);
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }
}
