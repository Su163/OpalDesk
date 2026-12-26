package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;

/** All calls serialized by ProjectionDesktopResources. A newcomer cannot release another device's drag. */
final class ProjectionReceiverContact {
    private boolean active;
    private boolean mouse;
    private long down;

    boolean active() { return active; }

    boolean allowsPhone(boolean preview, boolean phoneHeld, boolean directHeld) {
        return !active && !preview && (!directHeld || phoneHeld);
    }

    boolean begin(boolean fromMouse, int action, long downTime, boolean phoneHeld) {
        if (phoneHeld) return false;
        if (active) return action != MotionEvent.ACTION_DOWN && mouse == fromMouse && down == downTime;
        if (action == MotionEvent.ACTION_DOWN) {
            active = true;
            mouse = fromMouse;
            down = downTime;
        } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            return false;
        }
        return true;
    }

    void finish(int action, boolean accepted) {
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP
                || (action == MotionEvent.ACTION_DOWN && !accepted)) active = false;
    }
}
