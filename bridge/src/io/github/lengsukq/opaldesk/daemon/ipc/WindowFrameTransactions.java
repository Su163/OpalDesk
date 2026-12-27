package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;

import io.github.lengsukq.opaldesk.daemon.compositor.CanvasFrameTarget;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;

/** Decode canvas-only identity after the legacy frame fields; a missing target never falls back to desktop mode. */
final class WindowFrameTransactions {
    private static final int MIN_TARGET_BYTES = 3 * Integer.BYTES; // display, task, UTF-16 string length
    private static final int MAX_TARGET_BYTES = 4096;

    private WindowFrameTransactions() {}

    static boolean update(CompositorEngine engine, long generation, Parcel data, Parcel reply) {
        int window = data.readInt(), left = data.readInt(), top = data.readInt(), right = data.readInt(), bottom = data.readInt();
        String presentation = data.readString();
        CanvasFrameTarget target = null;
        if (CanvasFrameTarget.isRequired(presentation)) {
            if (generation != 0L && data.dataAvail() >= MIN_TARGET_BYTES && data.dataAvail() <= MAX_TARGET_BYTES) {
                target = new CanvasFrameTarget(data.readInt(), data.readInt(), data.readString());
                if (data.dataAvail() != 0) target = null;
            }
        }
        boolean ok = engine.updateWindowFrame(window, left, top, right, bottom, presentation, target);
        if (reply != null) reply.writeInt(ok ? 1 : 0);
        return true;
    }
}
