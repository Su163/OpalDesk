package io.github.lengsukq.opaldesk.daemon.input;

import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.system.Os;
import android.view.InputDevice;

import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadReport;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadSession;

import java.io.FileDescriptor;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.UUID;

/** One Linux HID gamepad per admitted player; never emits raw keyboard or touch input. */
public final class UhidVirtualGamepad implements VirtualGamepadSession.Device {
    private static final int PRODUCT = 0xEB04;
    private static final long REGISTER_TIMEOUT_MS = 1_100;
    private static final Method ASSOCIATED_DISPLAY = associatedDisplayMethod();

    private final InputManager input;
    private final UhidReportHelper.PortAssociationBinder associations;
    private final int displayId;
    private final String uniqueId, name, port;
    private FileDescriptor fd;
    private int androidDevice = -1;
    private String descriptor;
    private boolean associated;

    public static boolean canAttempt() {
        try { return ASSOCIATED_DISPLAY != null && Os.access(UhidInputDevice.UHID_DEVICE_PATH, 6); }
        catch (Exception denied) { return false; }
    }

    public static UhidVirtualGamepad open(InputManager input, Object inputService,
            VirtualGamepadSession.Target target, int player) throws IOException {
        if (input == null || ASSOCIATED_DISPLAY == null || player < 1 || player > VirtualGamepadSession.MAX_PLAYERS)
            throw new IOException("Native gamepad display association is unavailable");
        UhidVirtualGamepad device = new UhidVirtualGamepad(input, inputService, target, player);
        try {
            device.open();
            return device;
        } catch (Exception failed) {
            device.close();
            throw new IOException("Native gamepad did not register on the requested virtual display", failed);
        }
    }

    private UhidVirtualGamepad(InputManager input, Object inputService, VirtualGamepadSession.Target target, int player) {
        this.input = input;
        this.associations = new UhidReportHelper.PortAssociationBinder(input, inputService);
        this.displayId = target.display;
        this.uniqueId = target.displayUniqueId;
        String key = UUID.randomUUID().toString();
        this.port = "opal-pad/" + key;
        this.name = "OpalPad P" + player + " " + key;
    }

    private void open() throws Exception {
        associated = associations.bindPortAssociation(port, uniqueId);
        if (!associated) throw new IOException("Native gamepad port association refused");
        fd = UhidReportHelper.openUhidFd();
        UhidReportHelper.writeAll(fd, UhidProtocol.buildCreate2Event(name, port, port, UhidProtocol.BUS_VIRTUAL,
                UhidProtocol.VENDOR_ID, PRODUCT, UhidProtocol.DEVICE_VERSION, 0, UhidVirtualGamepadEncoding.descriptor()));
        long deadline = SystemClock.uptimeMillis() + REGISTER_TIMEOUT_MS;
        do {
            for (int id : input.getInputDeviceIds()) {
                InputDevice device = input.getInputDevice(id);
                if (sameOwnedDevice(device) && associatedDisplay(device) == displayId) {
                    androidDevice = id;
                    descriptor = device.getDescriptor();
                    return;
                }
            }
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new IOException("Native gamepad target not observable");
    }

    private boolean sameOwnedDevice(InputDevice device) {
        return device != null && name.equals(device.getName()) && device.getVendorId() == UhidProtocol.VENDOR_ID
                && device.getProductId() == PRODUCT && device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                && device.supportsSource(InputDevice.SOURCE_JOYSTICK);
    }

    @Override public synchronized boolean isBound() {
        if (fd == null || !associated || androidDevice < 0 || descriptor == null) return false;
        InputDevice device = input.getInputDevice(androidDevice);
        return sameOwnedDevice(device) && descriptor.equals(device.getDescriptor())
                && associatedDisplay(device) == displayId;
    }

    @Override public synchronized boolean submit(VirtualGamepadReport report) {
        if (report == null || !isBound()) return false;
        try {
            write(report);
            return true;
        } catch (Exception e) {
            close();
            return false;
        }
    }

    @Override public synchronized void close() {
        if (fd != null) {
            // Once the port is no longer associated, writing even neutral is not authorized.
            // Removing the registered device invalidates its held state; do not send to display 0.
            if (isBound()) {
                try { write(VirtualGamepadReport.NEUTRAL); } catch (Exception ignored) {}
            }
            try { UhidReportHelper.writeAll(fd, UhidProtocol.buildDestroyEvent()); } catch (Exception ignored) {}
            try { Os.close(fd); } catch (Exception ignored) {}
            fd = null;
        }
        if (associated) {
            associated = false;
            associations.unbindPortAssociation(port);
        }
        androidDevice = -1;
        descriptor = null;
    }

    private void write(VirtualGamepadReport report) throws Exception {
        UhidReportHelper.writeAll(fd, UhidProtocol.buildInput2Event(UhidVirtualGamepadEncoding.encode(report)));
    }

    private static Method associatedDisplayMethod() {
        try { return InputDevice.class.getMethod("getAssociatedDisplayId"); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    private static int associatedDisplay(InputDevice device) {
        if (ASSOCIATED_DISPLAY == null) return -1;
        try {
            Object value = ASSOCIATED_DISPLAY.invoke(device);
            return value instanceof Integer ? (Integer) value : -1;
        } catch (ReflectiveOperationException | RuntimeException e) { return -1; }
    }
}
