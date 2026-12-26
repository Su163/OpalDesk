package io.github.lengsukq.opaldesk.daemon.input;

/**
 * Daemon half of the helper-authored composite pointer split. Readiness is deliberately
 * volatile: after a daemon restart no composite binding is allowed until the helper proves
 * that its event splitter is installed again.
 */
final class CompositePointerShunt {
    private final ExternalMouseRouter router;
    private volatile int readyDisplayId = -1;
    private volatile java.util.function.BooleanSupplier injectionSupported = () -> false;

    CompositePointerShunt(ExternalMouseRouter router) { this.router = router; }

    boolean setReady(int displayId, boolean ready) {
        if (displayId <= 0) return false;
        synchronized (router.lock) {
            if (ready) {
                if (!isPhysicalCandidate(displayId)) return false;
                readyDisplayId = displayId;
            } else {
                if (readyDisplayId != displayId) return false;
                readyDisplayId = -1;
            }
        }
        PeripheralBindingRefresh.resyncBindings(router, false);
        return true;
    }

    boolean isReadyFor(int displayId) { return displayId > 0 && readyDisplayId == displayId; }
    int readyDisplayId() { return readyDisplayId; }
    void clear() { readyDisplayId = -1; }

    void setInjectionSupported(java.util.function.BooleanSupplier supported) {
        injectionSupported = supported;
        PeripheralBindingRefresh.resyncBindings(router, false);
    }

    private boolean isPhysicalCandidate(int displayId) {
        if (displayId <= 0) return false;
        String uid = router.synthesizer.getDisplayUniqueId(displayId);
        if (uid != null && !uid.isEmpty()) return !MouseRoutingPolicy.isVirtualCastDisplayUniqueId(uid);
        return router.synthesizer.getDisplayPhysicalPort(displayId) >= 0;
    }

    boolean isShuntAllowed(int displayId) {
        if (displayId <= 0) return false;
        String uid = router.activeDisplayUniqueId != null
                ? router.activeDisplayUniqueId : router.synthesizer.getDisplayUniqueId(displayId);
        boolean identified = (uid != null && !uid.isEmpty()) || router.activeDisplayPort >= 0;
        boolean wired = router.activeExternalDisplayId == displayId
                && router.hasPhysicalExternalDisplay() && identified
                && !MouseRoutingPolicy.isVirtualCastDisplayUniqueId(uid);
        return CompositePointerShuntPolicy.allowsShunt(
                router.activeExternalDisplayId == displayId,
                router.getEffectiveMouseTargetMode()
                        == io.github.lengsukq.opaldesk.daemon.contract.InputContract.MOUSE_TARGET_EXTERNAL,
                wired, isReadyFor(displayId), injectionSupported.getAsBoolean(),
                router.localDesktopPinned, router.remoteDesktopActive,
                router.nativeRoutingActive.getAsBoolean(), router.globalRoutingActive.getAsBoolean());
    }
}
