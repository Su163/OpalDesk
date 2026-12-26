package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

/** Sanitizes a phone gesture and retains only the accepted contacts for cancellation. */
final class PhonePreviewContact {
    interface Route { boolean inject(MotionEvent event); }

    private MotionEvent last;
    private long downTime;

    static boolean validContacts(int action, int index, int[] before, int[] next) {
        int count = next.length;
        if (count == 0 || count > 10 || index < 0 || index >= count) return false;
        long seen = 0L;
        for (int id : next) {
            if (id < 0 || id > 31) return false;
            long bit = 1L << id;
            if ((seen & bit) != 0) return false;
            seen |= bit;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN: return before.length == 0 && count == 1;
            case MotionEvent.ACTION_UP: if (before.length != 1 || count != 1) return false; break;
            case MotionEvent.ACTION_MOVE: if (before.length == 0 || before.length != count) return false; break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (before.length == 0 || count != before.length + 1) return false; break;
            case MotionEvent.ACTION_POINTER_UP:
                if (count < 2 || before.length != count) return false; break;
            default: return false;
        }
        for (int i = 0; i < count; i++) {
            boolean existed = false;
            for (int id : before) if (id == next[i]) existed = true;
            if (existed == (action == MotionEvent.ACTION_POINTER_DOWN && i == index)) return false;
        }
        return true;
    }

    boolean send(MotionEvent incoming, int width, int height, Route route) {
        int action = incoming.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            cancel(route);
            return true;
        }
        int count = incoming.getPointerCount();
        if (count < 1 || count > 10 || !validContacts(action, incoming.getActionIndex(), ids(last), ids(incoming))) {
            cancel(route);
            return false;
        }
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            float x = incoming.getX(i), y = incoming.getY(i), pressure = incoming.getPressure(i);
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(pressure)
                    || x < 0 || y < 0 || x >= width || y >= height) {
                cancel(route);
                return false;
            }
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = incoming.getPointerId(i);
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = x;
            coords[i].y = y;
            coords[i].pressure = Math.max(0, Math.min(1, pressure));
        }
        int pointerAction = action;
        if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_POINTER_DOWN) {
            pointerAction |= incoming.getActionIndex() << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        }
        MotionEvent event = MotionEvent.obtain(downTime, now, pointerAction, count, props, coords, 0, 0,
                1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            if (!route.inject(event)) {
                cancel(route);
                return false;
            }
            clear();
            if (action != MotionEvent.ACTION_UP) {
                if (action == MotionEvent.ACTION_POINTER_UP) {
                    int left = count - 1, dst = 0;
                    var remainingProps = new MotionEvent.PointerProperties[left];
                    var remainingCoords = new MotionEvent.PointerCoords[left];
                    for (int i = 0; i < count; i++) if (i != incoming.getActionIndex()) {
                        remainingProps[dst] = props[i];
                        remainingCoords[dst++] = coords[i];
                    }
                    last = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_MOVE, left,
                            remainingProps, remainingCoords, 0, 0, 1, 1, 0, 0,
                            InputDevice.SOURCE_TOUCHSCREEN, 0);
                } else {
                    last = MotionEvent.obtainNoHistory(event);
                }
            }
            return true;
        } finally { event.recycle(); }
    }

    void cancel(Route route) {
        MotionEvent event = last;
        last = null;
        if (event != null) {
            int count = event.getPointerCount();
            var props = new MotionEvent.PointerProperties[count];
            var coords = new MotionEvent.PointerCoords[count];
            for (int i = 0; i < count; i++) {
                props[i] = new MotionEvent.PointerProperties();
                coords[i] = new MotionEvent.PointerCoords();
                event.getPointerProperties(i, props[i]);
                event.getPointerCoords(i, coords[i]);
            }
            MotionEvent cancel = MotionEvent.obtain(event.getDownTime(), SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_CANCEL, count, props, coords, 0, 0, 1, 1,
                    0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            try { route.inject(cancel); }
            finally { cancel.recycle(); event.recycle(); }
        }
    }

    private void clear() {
        if (last != null) last.recycle();
        last = null;
    }

    private static int[] ids(MotionEvent event) {
        if (event == null) return new int[0];
        int[] ids = new int[event.getPointerCount()];
        for (int i = 0; i < ids.length; i++) ids[i] = event.getPointerId(i);
        return ids;
    }
}
