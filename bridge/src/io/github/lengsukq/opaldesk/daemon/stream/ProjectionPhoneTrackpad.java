package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import java.util.function.Predicate;

/** The desktop resource lock serializes these gestures with receiver input and display teardown. */
final class ProjectionPhoneTrackpad {
    private long downTime;
    private long owner;
    private int buttons;
    private float lastX, lastY;

    boolean dispatch(int action, float x, float y, float hScroll, float vScroll, int requestedButtons,
            long gesture, int width, int height, long now, Predicate<MotionEvent> inject) {
        if (gesture <= 0 || !Float.isFinite(x) || !Float.isFinite(y) || width <= 0 || height <= 0) return false;
        if (owner != 0 && owner != gesture) return false;
        float px = Math.max(0, Math.min(width - 1f, x));
        float py = Math.max(0, Math.min(height - 1f, y));
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (owner != 0 || !supportedContact(requestedButtons)) return false;
                owner = gesture;
                buttons = requestedButtons;
                downTime = now;
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (owner == 0) return false;
                break;
            case MotionEvent.ACTION_SCROLL:
                if (owner != 0 || !Float.isFinite(hScroll) || !Float.isFinite(vScroll)) return false;
                if (!emit(MotionEvent.ACTION_HOVER_MOVE, px, py, 0, 0, now, inject)) return false;
                break;
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                if (owner != 0) return false;
                break;
            default: return false;
        }
        lastX = px;
        lastY = py;
        boolean accepted = emit(action, px, py, hScroll, vScroll, now, inject);
        if (action == MotionEvent.ACTION_UP && !accepted) cancel(now, inject);
        else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || (action == MotionEvent.ACTION_DOWN && !accepted)) clear();
        return accepted;
    }

    void cancel(long now, Predicate<MotionEvent> inject) {
        if (owner == 0) return;
        try { emit(MotionEvent.ACTION_CANCEL, lastX, lastY, 0, 0, now, inject); }
        finally { clear(); }
    }

    boolean hasContact() { return owner != 0; }
    boolean ownsContact(long gesture) { return gesture > 0 && owner == gesture; }
    int heldButtons() { return buttons; }

    int contactButton() {
        return buttons == InputContract.TRACKPAD_TOUCH_SWIPE ? 0 : buttons;
    }

    private void clear() {
        owner = 0;
        downTime = 0;
        buttons = 0;
    }

    private static boolean supportedContact(int buttons) {
        return buttons == MotionEvent.BUTTON_PRIMARY || buttons == MotionEvent.BUTTON_SECONDARY
                || buttons == InputContract.TRACKPAD_TOUCH_SWIPE;
    }

    private boolean emit(int action, float x, float y, float hScroll, float vScroll, long now,
            Predicate<MotionEvent> inject) {
        boolean finger = buttons == InputContract.TRACKPAD_TOUCH_SWIPE;
        var property = new MotionEvent.PointerProperties();
        property.id = 0;
        property.toolType = finger ? MotionEvent.TOOL_TYPE_FINGER : MotionEvent.TOOL_TYPE_MOUSE;
        var coordinate = new MotionEvent.PointerCoords();
        coordinate.x = x;
        coordinate.y = y;
        boolean pressing = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE;
        coordinate.pressure = pressing ? 1f : 0f;
        if (action == MotionEvent.ACTION_SCROLL) {
            coordinate.setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
            coordinate.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
        }
        var event = MotionEvent.obtain(owner == 0 ? now : downTime, now, action, 1,
                new MotionEvent.PointerProperties[]{property}, new MotionEvent.PointerCoords[]{coordinate},
                0, pressing && !finger ? buttons : 0, 1f, 1f, 0, 0,
                finger ? InputDevice.SOURCE_TOUCHSCREEN : InputDevice.SOURCE_MOUSE, 0);
        try { return inject.test(event); }
        finally { event.recycle(); }
    }
}
