package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;

/** Mutually exclusive owners share one restorable frame and one native logical-display resize path.
 * Evaluation and application are performed under the same compositor lock.
 */
enum TransientFrameRequest {
    REJECTED, NO_CHANGE, DESKTOP, STAGE, RESTORE_STAGE, ENTER_MULTITASK, MULTITASK, RESTORE_MULTITASK, CANVAS, RESTORE_CANVAS;

    boolean isCanvas() { return this == CANVAS || this == RESTORE_CANVAS; }

    String layoutOperation(String original) {
        switch (this) {
            case ENTER_MULTITASK: case MULTITASK: case CANVAS: return WindowContract.PRES_STAGE_AREA;
            case RESTORE_MULTITASK: return WindowContract.PRES_STAGE_RESTORE;
            case RESTORE_CANVAS: return WindowContract.PRES_CANVAS_RESTORE;
            default: return original;
        }
    }

    static TransientFrameRequest prepare(WindowSession ws, String presentation, long width, long height, boolean pinned) {
        boolean fullscreen = WindowContract.PRES_FULLSCREEN.equals(ws.presentation);
        if (WindowContract.PRES_CANVAS_RESTORE.equals(presentation)) {
            if (!ws.canvasFrame) return NO_CHANGE;
            ws.canvasFrame = false;
            return RESTORE_CANVAS;
        }
        if (WindowContract.PRES_MULTITASK_RESTORE.equals(presentation)) {
            if (!ws.multitaskFrame) return NO_CHANGE;
            ws.setMultitaskFrame(false);
            return RESTORE_MULTITASK;
        }
        if (WindowContract.PRES_CANVAS_AREA.equals(presentation)) {
            if (!eligible(ws, fullscreen) || ws.preStageFrame != null && !ws.canvasFrame || pinned || !ws.allowsCanvasReflow()
                    || width <= 0 || height <= 0 || width > Integer.MAX_VALUE || height > Integer.MAX_VALUE) return REJECTED;
            ws.canvasFrame = true;
            return CANVAS;
        }
        if (ws.canvasFrame) return REJECTED;
        if (WindowContract.PRES_MULTITASK_AREA.equals(presentation)) {
            if (!eligible(ws, fullscreen) || ws.preStageFrame != null && !ws.multitaskFrame) return REJECTED;
            boolean entering = !ws.multitaskFrame;
            ws.setMultitaskFrame(true);
            return entering ? ENTER_MULTITASK : MULTITASK;
        }
        if (WindowContract.PRES_STAGE_AREA.equals(presentation)) return ws.multitaskFrame || fullscreen ? REJECTED : STAGE;
        if (WindowContract.PRES_STAGE_RESTORE.equals(presentation)) return ws.multitaskFrame ? REJECTED : RESTORE_STAGE;
        return DESKTOP;
    }

    private static boolean eligible(WindowSession ws, boolean fullscreen) {
        return ws.isLive() && !ws.isMinimized() && !ws.isHibernated() && !fullscreen;
    }
}
