package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;

/** Serialized by the projection resource lock; a failed UP keeps the original owner for CANCEL. */
final class ProjectionPreviewContactOwner {
    private long token;

    boolean active() { return token != 0; }

    boolean begin(long owner, int action, boolean receiverBusy) {
        if (owner <= 0) return false;
        if (action != MotionEvent.ACTION_DOWN) return token == owner;
        if (token != 0 || receiverBusy) return false;
        token = owner;
        return true;
    }

    void finish(int action, boolean accepted) {
        if (action == MotionEvent.ACTION_CANCEL || (action == MotionEvent.ACTION_UP && accepted)
                || (action == MotionEvent.ACTION_DOWN && !accepted)) token = 0;
    }
}
