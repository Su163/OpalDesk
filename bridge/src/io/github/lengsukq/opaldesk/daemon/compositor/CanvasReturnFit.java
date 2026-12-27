package io.github.lengsukq.opaldesk.daemon.compositor;

import java.util.Objects;
import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;

/** A short-lived receipt for the same source upon actually resizing it back from Canvas. */
final class CanvasReturnFit {
    private static final long MAX_ACK_NANOS = 5_000_000_000L;
    private final int display, task, width, height, dpi;
    private final String unique;
    private final long surfaceGeneration, createdAt = System.nanoTime();

    CanvasReturnFit(WindowSession w) {
        display = w.displayId;
        task = w.taskId;
        unique = w.vdUniqueId;
        width = w.contentWidth;
        height = w.contentHeight;
        dpi = w.contentDpi;
        surfaceGeneration = w.surfaceGeneration;
    }

    static boolean acceptsOwner(WindowSession w, String owner) {
        if (owner == null) return w.multitaskFrame && !w.canvasFrame;
        if (WindowContract.PRES_CANVAS_AREA.equals(owner)) {
            return w.canvasFrame && !w.multitaskFrame && !w.stageParked && w.allowsCanvasReflow();
        }
        return WindowContract.PRES_CANVAS_RESTORE.equals(owner) && !w.canvasFrame && !w.multitaskFrame
                && w.preStageFrame == null && !w.stageParked && w.canvasReturnFit != null && w.canvasReturnFit.matches(w);
    }

    private boolean matches(WindowSession w) {
        return System.nanoTime() - createdAt <= MAX_ACK_NANOS && display == w.displayId && task == w.taskId
                && Objects.equals(unique, w.vdUniqueId) && surfaceGeneration == w.surfaceGeneration
                && width == w.contentWidth && height == w.contentHeight && dpi == w.contentDpi;
    }
}
