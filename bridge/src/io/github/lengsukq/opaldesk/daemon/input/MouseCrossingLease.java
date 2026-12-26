package io.github.lengsukq.opaldesk.daemon.input;

import android.view.Display;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.BoundMouse;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.CandidateDevice;
import io.github.lengsukq.opaldesk.input.MouseCrossing;

import java.util.concurrent.TimeUnit;

/**
 * Held only while the selected mouse is away from the manual destination.
 * All access is serialized by the physical router's lock. A transfer changes exactly one
 * existing descriptor association, never a port, keyboard, input mode or top-focused display.
 */
final class MouseCrossingLease {
    private static final int MAX_RETRIES = 2;
    private static final long RETRY_DELAY_MS = 120L;
    private static final long RETRY_WINDOW_NANOS = TimeUnit.MILLISECONDS.toNanos(600L);

    private final ExternalMouseRouter router;
    private BoundMouse fallback;
    private volatile RestoreRetry pendingRestore;
    private int deviceId;
    private int external;
    private String externalUid;
    private BoundMouse provisional;

    MouseCrossingLease(ExternalMouseRouter router) { this.router = router; }

    boolean owns(int id, String descriptor) {
        return fallback != null && provisional == null && deviceId == id && fallback.descriptor.equals(descriptor);
    }

    boolean canRetain(CandidateDevice candidate, int manualTarget) {
        if (fallback == null || !fallback.descriptor.equals(candidate.descriptor)) return false;
        if (provisional != null && eligible(candidate) && router.crossingAllowed(external)) {
            if (confirmTransfer()) return true;
            if (router.ownedRoutes.waiting(candidate.descriptor)) return true;
        }
        if (canHoldDuringAutomaticScene(candidate)) return true;
        if (fallback.targetDisplayId == manualTarget && router.crossingAllowed(external)
                && eligible(candidate) && router.boundByKey.containsKey(candidate.descriptor)) return true;
        forget();
        return false;
    }

    private boolean canHoldDuringAutomaticScene(CandidateDevice c) {
        if (!router.remoteDesktopActive && !router.localDesktopPinned) return false;
        BoundMouse held = router.boundByKey.get(c.descriptor);
        return held != null && eligible(c) && held.bindKind == 1 && external == router.observedExternalDisplayId
                && externalUid != null && externalUid.equals(router.synthesizer.getDisplayUniqueId(external))
                && !router.globalRoutingActive.getAsBoolean() && !router.protectedDescriptor.test(c.descriptor)
                && router.synthesizer.onlyWiredMonitor(external)
                && router.synthesizer.confirmsMouse(deviceId, c.descriptor, held.targetDisplayId);
    }

    void forgetIfMissing(String key) {
        if (fallback != null && fallback.descriptor.equals(key)) forget();
    }

    void forget() {
        cancelPendingRestore();
        if (provisional != null) router.ownedRoutes.withdrawPending(provisional.descriptor,router.protectedDescriptor);
        provisional = null;
        fallback = null;
        external = deviceId = -1;
        externalUid = null;
    }

    void onDeviceRemoved(int id) {
        synchronized (router.lock) {
            if (deviceId == id && fallback != null) forget();
            else if (pendingRestore != null && pendingRestore.id == id) cancelPendingRestore();
        }
    }

    private void cancelPendingRestore() {
        RestoreRetry retry = pendingRestore;
        if (retry == null) return;
        pendingRestore = null;
        router.delayScheduler.removeCallbacks(retry);
    }

    private static boolean eligible(CandidateDevice candidate) {
        return candidate != null && candidate.isMouse && !candidate.isWindowKbd
                && !candidate.absoluteTouch && !candidate.absolutePen
                && MouseCrossing.dedicated(candidate.name, candidate.sources, candidate.keyboardType,
                        false, candidate.isExternal);
    }

    int request(int display, int id, String key, int source, boolean castActive,
            ExternalMouseRouter.CrossingRestoreGrant restoreGrant) {
        if (fallback != null && (deviceId != id || !fallback.descriptor.equals(key))) return -1;
        ExternalMouseRouter.CrossingRestoreGrant grant = castActive ? null : restoreGrant;
        if (source == MouseCrossing.CLEAR) {
            restore(display, grant);
            return -1;
        }
        if (router.remoteDesktopActive || router.localDesktopPinned) {
            // Hold a verified manual route; do not start a new crossing from an unrelated scene.
            return -1;
        }
        cancelPendingRestore(); // An explicit new experiment/transfer owns the next decision.
        try {
            if (!castActive && router.crossingAllowed(display)
                    && router.synthesizer.onlyWiredMonitor(display)) {
                int result = route(display, id, key, source);
                if (result >= 0) return result;
            }
        } catch (RuntimeException ignored) {
            // The input device/display can disappear between discovery and binding.
        }
        restore(display, grant);
        return -1;
    }

    private int route(int display, int id, String key, int source) {
        ExternalMouseEventSynthesizer binder = router.synthesizer;
        if (provisional != null) {
            if (source != MouseCrossing.VERIFY || deviceId != id || external != display || !provisional.descriptor.equals(key)) return -1;
            if (!confirmTransfer()) return -1;
        }
        BoundMouse current = router.boundByKey.get(key);
        if (current == null || !current.isMouse || current.bindKind != 1 || !key.equals(current.descriptor)
                || router.protectedDescriptor.test(key) || !binder.supportsDescriptorAssociation()
                || (current.targetDisplayId != 0 && current.targetDisplayId != display)
                || (fallback != null && external != display)
                || !eligible(binder.scanCandidateDevices().candidatesByKey.get(key))) return -1;
        if (current.displayUniqueId == null || !current.displayUniqueId.equals(binder.getDisplayUniqueId(current.targetDisplayId))
                || !binder.confirmsMouse(id, key, current.targetDisplayId)) return -1;
        if (source == MouseCrossing.VERIFY) {
            if (fallback != null && current.targetDisplayId == fallback.targetDisplayId) forget();
            return current.targetDisplayId;
        }
        if (source != current.targetDisplayId) return -1;

        int target = source == 0 ? display : 0;
        String uid = binder.getDisplayUniqueId(target);
        // AOSP adds/replaces by descriptor. Do not remove first: failure must keep the original route.
        if (uid == null || uid.isEmpty() || uid.equals(current.displayUniqueId)) return -1;
        BoundMouse route = router.ownedRoutes.bind(key, current.location, target, uid, -1, true, current);
        if (route == null) {
            if (!router.ownedRoutes.pending(key,target,uid)) return -1;
            provisional = new BoundMouse(key,current.location,1,target,uid,true);
            router.boundByKey.remove(key); // Requested, not yet verified. Preserve the original two-step protocol.
        } else router.boundByKey.put(key, route);
        if (fallback == null) {
            fallback = current;
            external = display;
            externalUid = binder.getDisplayUniqueId(display);
            deviceId = id;
        }
        return target;
    }

    private boolean confirmTransfer() {
        BoundMouse wanted = provisional;
        if (wanted == null || !router.synthesizer.confirmsMouse(deviceId,wanted.descriptor,wanted.targetDisplayId)) return false;
        BoundMouse confirmed = router.ownedRoutes.approvePending(wanted.descriptor);
        if (confirmed == null) return false;
        router.boundByKey.put(wanted.descriptor,confirmed);
        provisional = null;
        return true;
    }

    void restore() {
        cancelPendingRestore();
        restore(-1, null); // Renderer teardown must not schedule work in a future session.
    }

    private void restore(int requestedExternal, ExternalMouseRouter.CrossingRestoreGrant grant) {
        if (fallback == null) return;
        BoundMouse original = fallback;
        int mouse = deviceId;
        int monitor = external;
        if (provisional != null) confirmTransfer();
        forget();
        String key = original.descriptor;
        ExternalMouseEventSynthesizer binder = router.synthesizer;
        BoundMouse current = router.boundByKey.get(key);
        if (current == null || current.bindKind != 1) return;
        if (router.protectedDescriptor.test(key) || router.globalRoutingActive.getAsBoolean()) return;
        boolean liveTarget = original.displayUniqueId.equals(binder.getDisplayUniqueId(original.targetDisplayId));
        if (liveTarget && router.ownedRoutes.bind(key, original.location, original.targetDisplayId,
                original.displayUniqueId, -1, true, current) != null) {
            router.boundByKey.put(key, original);
            return;
        }
        // Release our experimental binding exactly as before. A retry may only
        // fill the resulting unassigned route, not take over a different owner.
        router.ownedRoutes.release(current, router.protectedDescriptor);
        router.boundByKey.remove(key);
        if (!liveTarget || grant == null || router.delayScheduler == null || requestedExternal != monitor
                || current.targetDisplayId == original.targetDisplayId) return;
        String monitorUid = original.targetDisplayId == monitor ? original.displayUniqueId : current.displayUniqueId;
        if (monitorUid == null) return;
        pendingRestore = new RestoreRetry(original, mouse, monitor, monitorUid, grant);
        router.delayScheduler.postDelayed(pendingRestore, RETRY_DELAY_MS);
    }

    private final class RestoreRetry implements Runnable {
        final BoundMouse original;
        final int id;
        final int monitor;
        final String monitorUid;
        final ExternalMouseRouter.CrossingRestoreGrant grant;
        final int manualMode = router.getEffectiveMouseTargetMode();
        final long targetGeneration = router.mouseTargetGeneration();
        final long deadline = router.delayScheduler.monotonicNanos() + RETRY_WINDOW_NANOS;
        int attempts;

        RestoreRetry(BoundMouse original, int id, int monitor, String monitorUid, ExternalMouseRouter.CrossingRestoreGrant grant) {
            this.original = original;
            this.id = id;
            this.monitor = monitor;
            this.monitorUid = monitorUid;
            this.grant = grant;
        }

        @Override public void run() {
            if (pendingRestore != this) return;
            try {
                if (grant.runIfCurrent(this::tryOnce)) return;
                finish("renderer_changed");
            } catch (RuntimeException unavailable) {
                finish("native_state_unavailable");
            }
        }

        private void tryOnce() {
            synchronized (router) {
                synchronized (router.lock) {
                    if (pendingRestore != this) return;
                    if (!canRestoreOriginalRoute()) {
                        finish("route_changed_or_unverified");
                    } else if (router.ownedRoutes.bind(original.descriptor, original.location, original.targetDisplayId,
                            original.displayUniqueId, -1, true, null) != null) {
                        router.boundByKey.put(original.descriptor, original);
                        finish("rebind_accepted");
                    } else if (++attempts >= MAX_RETRIES) {
                        finish("refused");
                    } else {
                        router.delayScheduler.postDelayed(this, RETRY_DELAY_MS);
                    }
                }
            }
        }

        private boolean canRestoreOriginalRoute() {
            String key = original.descriptor;
            ExternalMouseEventSynthesizer binder = router.synthesizer;
            if (router.delayScheduler.monotonicNanos() - deadline >= 0 || targetGeneration != router.mouseTargetGeneration()
                    || manualMode != router.getEffectiveMouseTargetMode() || router.boundByKey.containsKey(key)
                    || !router.canRecoverMouseCrossing(monitor) || router.protectedDescriptor.test(key)) return false;
            if (manualMode == InputContract.MOUSE_TARGET_EXTERNAL
                    ? (original.targetDisplayId != router.activeExternalDisplayId || original.targetDisplayId != monitor)
                    : (manualMode != InputContract.MOUSE_TARGET_LOCAL || original.targetDisplayId != Display.DEFAULT_DISPLAY)) return false;
            return binder.onlyWiredMonitor(monitor) && binder.supportsDescriptorAssociation()
                    && monitorUid.equals(binder.getDisplayUniqueId(monitor))
                    && original.displayUniqueId.equals(binder.getDisplayUniqueId(original.targetDisplayId))
                    && eligible(binder.scanCandidateDevices().candidatesByKey.get(key))
                    && binder.confirmsMouse(id, key, Display.INVALID_DISPLAY)
                    && router.delayScheduler.monotonicNanos() - deadline < 0
                    && router.canRecoverMouseCrossing(monitor) && !router.protectedDescriptor.test(key);
        }

        private void finish(String result) {
            synchronized (router.lock) {
                if (pendingRestore != this) return;
                cancelPendingRestore();
                System.out.println("OPALDESK_DISPLAY_DIAG wired_mouse_restore result=" + result
                        + " deviceId=" + id + " target=" + original.targetDisplayId);
            }
        }
    }
}
