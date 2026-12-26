package io.github.lengsukq.opaldesk.daemon.input;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** State belongs to one display-associated UHID keyboard and is serialized by its I/O lock. */
final class UhidBackKey {
    enum Tap { REJECTED, RELEASE_PENDING, COMPLETE }

    private final Predicate<byte[]> writeReport;
    private Object owner;
    private boolean pendingRelease;

    UhidBackKey(Predicate<byte[]> writeReport) {
        this.writeReport = writeReport;
    }

    boolean isHeldBy(Object source) {
        return source != null && owner == source;
    }

    boolean setPressed(Object source, boolean pressed) {
        if (source == null) return false;
        if (pressed) {
            // Retry a failed UP only on this device, before admitting a new gesture.
            if (pendingRelease && !setPressed(owner, false)) return false;
            if (owner != null) return false;
        } else if (owner != source) {
            return false;
        }
        byte[] report = {(byte) UhidProtocol.REPORT_ID_CONSUMER_BACK, (byte) (pressed ? 1 : 0)};
        if (!writeReport.test(report)) {
            if (!pressed) pendingRelease = true;
            return false;
        }
        owner = pressed ? source : null;
        pendingRelease = false;
        return true;
    }

    Tap tap() {
        return tapIfCurrent(() -> true);
    }

    Tap tapIfCurrent(BooleanSupplier sourceCurrent) {
        // Enumeration and target readback may block. Check the owner immediately before DOWN.
        if (!sourceCurrent.getAsBoolean()) return Tap.REJECTED;
        Object gesture = new Object();
        if (!setPressed(gesture, true)) return Tap.REJECTED;
        return setPressed(gesture, false) ? Tap.COMPLETE : Tap.RELEASE_PENDING;
    }

    boolean hasHeldKey() {
        return owner != null;
    }

    void deferReleaseIfHeld() {
        if (owner != null) pendingRelease = true;
    }

    void releaseIfHeld() {
        if (owner != null) setPressed(owner, false);
    }
}
