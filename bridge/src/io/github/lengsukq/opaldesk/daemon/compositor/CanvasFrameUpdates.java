package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import java.util.Arrays;
import java.util.Objects;

/** Canvas publishes new hit-test dimensions only after the exact Android VD resize is confirmed. */
final class CanvasFrameUpdates {
    private CanvasFrameUpdates() {}

    static boolean apply(CompositorEngine engine, int id, int l, int t, int r, int b,
            String presentation, CanvasFrameTarget target) {
        final WindowSession w;
        final Fit fit;
        final VirtualDisplayPool.ResizeRequest request;
        synchronized (engine.lock) {
            w = engine.sessionsById.get(id);
            if (w == null || w.canvasResizeInFlight || !CanvasFrameTarget.admits(target, w, presentation)) return false;
            boolean previouslyCanvas = w.canvasFrame;
            TransientFrameRequest admission = TransientFrameRequest.prepare(w, presentation,
                    (long) r - l, (long) b - t, engine.config.hasAppRenderResolution(w.pkg));
            w.canvasFrame = previouslyCanvas; // Admission may mutate the flag, never publish until verified.
            if (admission == TransientFrameRequest.REJECTED) return false;
            if (admission == TransientFrameRequest.NO_CHANGE) return true;
            fit = new Fit(engine, w, new IntRect(l, t, r, b), admission);
            if (w.displayId <= 0 || !w.canvasGeometryUnconfirmed && fit.sameSpec(w) &&
                    !engine.vdPool.hasUnconfirmedResize(id)) {
                commit(engine, w, fit);
                engine.notifySceneDirty();
                return true;
            }
            request = reserve(engine, w, fit.spec);
            if (request == null) return false;
            w.canvasResizeInFlight = true;
            w.canvasGeometryUnconfirmed = true;
        }

        applySafely(engine, request); // No scene/global lock across Android system verification.
        VirtualDisplayPool.ResizeRequest recovery = null;
        boolean committed = false;
        synchronized (engine.lock) {
            if (fit.sameSource(engine, w) && fit.stillApplies(engine, w, target, presentation)
                    && engine.vdPool.confirmedResize(request)) {
                commit(engine, w, fit);
                w.canvasGeometryUnconfirmed = false;
                committed = true;
            } else if (fit.sameLease(engine, w) && engine.vdPool.isCurrentResize(request)) {
                // The fitted size failed, or its scene intent was superseded without a new VD revision.
                // Restore the CURRENT authoritative geometry (usually the previous confirmed A).
                recovery = reserve(engine, w, spec(w));
            }
            if (recovery == null) finish(engine, w);
        }
        if (recovery != null) {
            applySafely(engine, recovery);
            synchronized (engine.lock) {
                finish(engine, w);
            }
        }
        engine.notifySceneDirty();
        return committed;
    }

    private static void applySafely(CompositorEngine engine, VirtualDisplayPool.ResizeRequest request) {
        try {
            engine.vdPool.applyResize(request);
        } catch (RuntimeException failure) {
            System.err.println("OPALDESK_CANVAS_SIZE_UNCONFIRMED " + failure.getClass().getSimpleName());
        }
    }

    private static VirtualDisplayPool.ResizeRequest reserve(CompositorEngine engine, WindowSession w, int[] size) {
        return engine.vdPool.reserveResize(w.windowId, size[0], size[1], size[2]);
    }

    private static void finish(CompositorEngine engine, WindowSession w) {
        w.canvasResizeInFlight = false;
        if (engine.sessionsById.get(w.windowId) != w || w.displayId <= 0 || !engine.vdPool.hasUnconfirmedResize(w.windowId))
            w.canvasGeometryUnconfirmed = false;
    }

    static void confirmIfSettled(CompositorEngine engine, int id, VirtualDisplayPool.ResizeRequest request) {
        synchronized (engine.lock) {
            WindowSession w = engine.sessionsById.get(id);
            if (w != null && w.canvasGeometryUnconfirmed && !w.canvasResizeInFlight && engine.vdPool.confirmedResize(request)
                    && request.matchesSpec(w))
                w.canvasGeometryUnconfirmed = false;
        }
    }

    private static void commit(CompositorEngine engine, WindowSession w, Fit fit) {
        w.canvasFrame = fit.enter;
        IntRect r = fit.requested;
        engine.layoutManager.applyFrameUpdateLocked(engine.sessionsById.values(), w, r.left, r.top, r.right, r.bottom,
                fit.operation, null); // The exact native revision was already confirmed.
        engine.stateSeq.incrementAndGet();
    }

    private static int[] spec(WindowSession w) { return new int[] {w.contentWidth, w.contentHeight, w.contentDpi}; }

    private static final class Fit {
        final int display, task;
        final long surface;
        final String unique, originalPresentation, operation;
        final IntRect originalFrame, originalPreFrame, requested;
        final int[] priorSpec, spec;
        final boolean previousOwner, enter;

        Fit(CompositorEngine e, WindowSession w, IntRect requested, TransientFrameRequest admission) {
            display = w.displayId; task = w.taskId; unique = w.vdUniqueId; surface = w.surfaceGeneration;
            originalPresentation = w.presentation; originalFrame = w.frame; originalPreFrame = w.preStageFrame;
            previousOwner = w.canvasFrame;
            this.requested = requested;
            enter = admission == TransientFrameRequest.CANVAS;
            operation = admission.layoutOperation(enter ? WindowContract.PRES_CANVAS_AREA : WindowContract.PRES_CANVAS_RESTORE);
            priorSpec = CanvasFrameUpdates.spec(w);
            spec = e.layoutManager.canvasFrameSpecLocked(w, requested, enter);
        }

        boolean sameSpec(WindowSession w) { return Arrays.equals(spec, CanvasFrameUpdates.spec(w)); }

        boolean sameLease(CompositorEngine e, WindowSession w) {
            return e.sessionsById.get(w.windowId) == w && w.displayId == display && Objects.equals(w.vdUniqueId, unique);
        }

        boolean sameSource(CompositorEngine e, WindowSession w) {
            return sameLease(e, w) && w.taskId == task && w.surfaceGeneration == surface;
        }

        boolean stillApplies(CompositorEngine e, WindowSession w, CanvasFrameTarget target, String presentation) {
            return CanvasFrameTarget.admits(target, w, presentation) && previousOwner == w.canvasFrame
                    && originalFrame.equals(w.frame) && Objects.equals(originalPreFrame, w.preStageFrame)
                    && Objects.equals(originalPresentation, w.presentation) && Arrays.equals(priorSpec, CanvasFrameUpdates.spec(w))
                    && (!enter || (w.isLive() && !w.isMinimized() && !w.isHibernated() && w.allowsCanvasReflow()
                    && !e.config.hasAppRenderResolution(w.pkg) && !w.multitaskFrame && !w.stageParked))
                    && Arrays.equals(spec, e.layoutManager.canvasFrameSpecLocked(w, requested, enter));
        }
    }
}
