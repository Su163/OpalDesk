package io.github.lengsukq.opaldesk.daemon.input;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;

import java.util.function.BooleanSupplier;

/** One Back gesture, one target and one backend. A partial gesture is never retried on another screen. */
public final class TargetedBackClick {
    private final KeyEvent downEvent;
    private final BooleanSupplier current;
    private UhidBackKey.Tap uhidResult = UhidBackKey.Tap.REJECTED;

    private TargetedBackClick(BooleanSupplier current) {
        this.current = current;
        long now = SystemClock.uptimeMillis();
        downEvent = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
    }

    KeyEvent downIfCurrent() {
        return current.getAsBoolean() ? downEvent : null;
    }

    boolean pressOn(UhidInputDevice keyboard) {
        if (keyboard == null || !current.getAsBoolean()) return false;
        // Write both edges under the same device lock, never through a second routing lookup.
        uhidResult = keyboard.tapBack(current);
        // Fallback is allowed only before an accepted DOWN; report a failed UP to the caller.
        return uhidResult != UhidBackKey.Tap.REJECTED;
    }

    static boolean forWindow(PerDisplayInputRouter router, WindowSession window) {
        return forWindow(router, window, () -> true);
    }

    public static boolean forWindow(PerDisplayInputRouter router, WindowSession window, BooleanSupplier sourceCurrent) {
        if (!sourceCurrent.getAsBoolean() || window == null || !window.isLive() || window.displayId <= 0) return false;
        if (MouseRoutingPolicy.shouldDropWindowKeyInjectionDuringLocalIme(router.localImeActive,
                KeyCharacterMap.VIRTUAL_KEYBOARD)) return false;
        KeyTarget target = new KeyTarget(window);
        window.lastActiveAtMs = System.currentTimeMillis();
        WindowKeyInjection.prepareWindowKeyDown(router, target.display);
        boolean accepted = send(router, target.display, target.unique, window.contentWidth, window.contentHeight,
                () -> sourceCurrent.getAsBoolean() && target.matches(window));
        router.logInitialInputRoute(window, "key", "configured-backend", accepted, router.lastKeyRouteLogMs);
        return accepted;
    }

    public static boolean forDisplay(PerDisplayInputRouter router, int display, String unique,
            int width, int height, BooleanSupplier current) {
        if (display < 0 || !current.getAsBoolean()) return false;
        if (display > 0) router.notifyDexInteraction(display, false);
        if (display == 0 || MouseRoutingPolicy.shouldFocusWindowDisplayOnKeyInjection(router.localImeActive)) {
            router.services.focusDisplay(display);
        }
        return send(router, display, unique, width, height, current);
    }

    private static boolean send(PerDisplayInputRouter router, int display, String unique,
            int width, int height, BooleanSupplier current) {
        if (!current.getAsBoolean()) return false;
        TargetedBackClick click = new TargetedBackClick(current);
        int backend = router.dispatcher.dispatchWithBackend(click, display, unique, width, height, true);
        if (backend == InputContract.INJECT_STATUS_UHID) {
            return click.uhidResult == UhidBackKey.Tap.COMPLETE && current.getAsBoolean();
        }
        if (backend != InputContract.INJECT_STATUS_SYSTEM) return false;
        KeyEvent up = KeyEvent.changeAction(click.downEvent, KeyEvent.ACTION_UP);
        if (!current.getAsBoolean()) {
            // Cancel only if Android can still identify this original display, never its replacement.
            if (display == 0 || (unique != null && !unique.isEmpty()
                    && unique.equals(router.services.getDisplayUniqueId(display)))) {
                KeyEvent canceled = KeyEvent.changeFlags(up, up.getFlags() | KeyEvent.FLAG_CANCELED);
                router.dispatcher.dispatchPinned(canceled, display, unique, width, height, false);
            }
            return false;
        }
        return router.dispatcher.dispatchPinned(up, display, unique, width, height, false);
    }
}
