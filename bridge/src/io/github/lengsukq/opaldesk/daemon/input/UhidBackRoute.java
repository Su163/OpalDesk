package io.github.lengsukq.opaldesk.daemon.input;

import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.view.InputDevice;

import java.util.function.IntSupplier;

/** Read back the virtual keyboard we created. A successful port-association request is not proof of its target. */
final class UhidBackRoute {
    private final InputManager manager;
    private final IntSupplier focusedDisplay;
    private final int target;
    private final String name, port;
    private int id = -1;
    private String descriptor;
    private long lastWarning = -5000L;

    UhidBackRoute(InputManager manager, IntSupplier focusedDisplay, int target, String port) {
        this.manager = manager;
        this.focusedDisplay = focusedDisplay;
        this.target = target;
        this.port = port;
        name = "OpalDesk Virtual Keyboard " + target;
    }

    String name() { return name; }

    boolean verified(boolean portReady) {
        if (!portReady || manager == null) return refuse("no-port");
        try {
            InputDevice keyboard = findKeyboard();
            if (keyboard == null) return refuse("not-registered");
            Integer associated = BetaPeripheralRouter.associatedDisplay(keyboard);
            // Primary keyboards may be unbound. On secondary screens actual association is mandatory.
            int focus = target == 0 ? focusedDisplay.getAsInt() : -1;
            if (allows(target, associated, focus)) return true;
            return refuse("target-not-confirmed");
        } catch (RuntimeException unavailable) {
            return refuse("readback-unavailable");
        }
    }

    static boolean allows(int target, Integer associated, int focus) {
        if (target < 0) return false;
        if (target == 0) return focus == 0 && (associated == null || associated <= 0);
        return associated != null && associated == target;
    }

    private InputDevice findKeyboard() {
        if (id >= 0) {
            InputDevice cached = manager.getInputDevice(id);
            if (identifies(cached) && descriptor.equals(cached.getDescriptor())) return cached;
        }
        InputDevice result = null;
        for (int candidateId : manager.getInputDeviceIds()) {
            InputDevice candidate = manager.getInputDevice(candidateId);
            if (!identifies(candidate)) continue;
            if (result != null) return null; // never guess between duplicate interfaces
            result = candidate;
        }
        id = result == null ? -1 : result.getId();
        descriptor = result == null ? null : result.getDescriptor();
        return result;
    }

    private boolean identifies(InputDevice d) {
        if (d == null || !name.equals(d.getName()) || d.getVendorId() != UhidProtocol.VENDOR_ID
                || d.getProductId() != UhidProtocol.PRODUCT_ID_KEYBOARD || !d.supportsSource(InputDevice.SOURCE_KEYBOARD)
                || d.getDescriptor() == null || d.getDescriptor().isEmpty()) return false;
        String location = ExternalMouseEventSynthesizer.extractInputLocation(d);
        return location == null || port.equals(location);
    }

    private boolean refuse(String reason) {
        long now = SystemClock.uptimeMillis();
        if (now - lastWarning >= 5000L) {
            lastWarning = now;
            System.err.println("OPALDESK_UHID_BACK_TARGET displayId=" + target + " reason=" + reason);
        }
        return false;
    }
}
