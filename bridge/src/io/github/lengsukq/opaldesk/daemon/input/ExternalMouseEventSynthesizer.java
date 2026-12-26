package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;

import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Low-level AOSP {@code InputManager} / {@code IInputManager} peripheral discovery, composite
 * EventHub device merging, and display UniqueId/Port association helper for {@link ExternalMouseRouter}.
 */
class ExternalMouseEventSynthesizer {
    static final class BoundMouse {
        final String descriptor;
        final String location;
        final int bindKind; // 1=descriptor, 2=uniquePort, 3=legacyUniquePort, 4=physicalPort
        final int targetDisplayId;
        final String displayUniqueId;
        final boolean isMouse;

        BoundMouse(
                String descriptor, String location, int bindKind, int targetDisplayId,
                String displayUniqueId, boolean isMouse) {
            this.descriptor = descriptor;
            this.location = location;
            this.bindKind = bindKind;
            this.targetDisplayId = targetDisplayId;
            this.displayUniqueId = displayUniqueId;
            this.isMouse = isMouse;
        }
    }

    boolean supportsDescriptorAssociation() {
        if (services == null) return false;
        return supportsMethod(services.iInputManager, "addUniqueIdAssociationByDescriptor", String.class, String.class)
                && supportsMethod(services.iInputManager, "removeUniqueIdAssociationByDescriptor", String.class)
                || supportsMethod(services.inputManager, "addUniqueIdAssociationByDescriptor", String.class, String.class)
                && supportsMethod(services.inputManager, "removeUniqueIdAssociationByDescriptor", String.class);
    }

    private static boolean supportsMethod(Object target, String name, Class<?>... types) {
        if (target == null) return false;
        try { return target.getClass().getMethod(name, types) != null; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    static final class CandidateDevice {
        String name;
        final String descriptor;
        final String location;
        int sources;
        int keyboardType;
        boolean isExternal;
        boolean isMouse;
        boolean isWindowKbd;
        boolean absolutePen;
        boolean absoluteTouch;

        CandidateDevice(
                String name, String descriptor, String location, int sources,
                int keyboardType, boolean isExternal, boolean isMouse, boolean isWindowKbd) {
            this.name = name;
            this.descriptor = descriptor;
            this.location = location;
            this.sources = sources;
            this.keyboardType = keyboardType;
            this.isExternal = isExternal;
            this.isMouse = isMouse;
            this.isWindowKbd = isWindowKbd;
        }
    }

    static final class CandidateScanResult {
        final Map<String, CandidateDevice> candidatesByKey;
        final boolean hasDedicatedMouse;

        CandidateScanResult(Map<String, CandidateDevice> candidatesByKey, boolean hasDedicatedMouse) {
            this.candidatesByKey = candidatesByKey;
            this.hasDedicatedMouse = hasDedicatedMouse;
        }
    }

    private final AndroidServices services;

    ExternalMouseEventSynthesizer(AndroidServices services) {
        this.services = services;
    }

    boolean isReady() {
        return services != null && services.inputManager != null;
    }

    String getDisplayUniqueId(int displayId) {
        return (displayId >= 0 && services != null) ? services.getDisplayUniqueId(displayId) : null;
    }

    int getDisplayPhysicalPort(int displayId) {
        return (displayId >= 0 && services != null) ? services.getDisplayPhysicalPort(displayId) : -1;
    }

    int getDisplayImePolicy(int displayId) {
        return (displayId > 0 && services != null) ? services.getDisplayImePolicy(displayId) : -1;
    }

    boolean setDisplayImePolicy(int displayId, int policy) {
        return displayId > 0 && services != null && services.setDisplayImePolicy(displayId, policy);
    }

    List<InputDevice> readPhysicalInputDevices() {
        List<InputDevice> devices = new ArrayList<>();
        if (!isReady()) return devices;
        int[] ids = services.inputManager.getInputDeviceIds();
        if (ids == null) return devices;
        for (int id : ids) {
            InputDevice device = services.inputManager.getInputDevice(id);
            if (device != null && !device.isVirtual() && (device.isExternal() || isPointer(device))) devices.add(device);
        }
        devices.sort(java.util.Comparator.comparing(device -> !isPointer(device)));
        return devices;
    }

    static boolean isPointer(InputDevice device) {
        return MouseRoutingPolicy.isPhysicalMouse(
                device.getName(), device.getSources(), device.isVirtual(), device.isExternal());
    }

    int getConnectedMouseCount() {
        if (services == null || services.inputManager == null) return 0;
        int count = 0;
        try {
            int[] ids = services.inputManager.getInputDeviceIds();
            if (ids == null) return 0;
            for (int id : ids) {
                InputDevice dev = services.inputManager.getInputDevice(id);
                if (dev != null && MouseRoutingPolicy.shouldRouteDevice(
                        dev.getName(), dev.getSources(), dev.getKeyboardType(), dev.isVirtual(), dev.isExternal())) {
                    count++;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return count;
    }

    int detectHardwareInputFlags() {
        if (services == null || services.inputManager == null) return 0;
        int flags = 0;
        try {
            int[] ids = services.inputManager.getInputDeviceIds();
            if (ids == null) return 0;
            for (int id : ids) {
                InputDevice dev = services.inputManager.getInputDevice(id);
                if (dev == null) continue;
                if (MouseRoutingPolicy.isAlphabeticHardwareKeyboardForIme(
                        dev.getName(), dev.getSources(), dev.getKeyboardType(), dev.isVirtual(), dev.isExternal())) {
                    flags |= 1;
                }
                if (MouseRoutingPolicy.isExternalTouchscreen(
                        dev.getName(), dev.getSources(), dev.isVirtual(), dev.isExternal())) {
                    flags |= 2;
                }
                if (flags == 3) break;
            }
        } catch (RuntimeException ignored) {
        }
        return flags;
    }

    /** Both screens must be awake, physical and unambiguous. Never target a virtual Cast display. */
    boolean onlyWiredMonitor(int external) {
        if (services == null || services.displayManager == null || services.isHostScreenOff()) return false;
        int seen = 0;
        for (android.view.Display display : services.displayManager.getDisplays()) {
            int id = display.getDisplayId();
            if (id != 0 && getDisplayPhysicalPort(id) < 0) continue;
            if (!display.isValid() || display.getState() != android.view.Display.STATE_ON
                    || (id != 0 && id != external)) return false;
            if (id == external && (display.getFlags() & android.view.Display.FLAG_PRIVATE) != 0) return false;
            seen++;
        }
        return seen == 2;
    }

    boolean confirmsMouse(int deviceId, String key, int displayId) {
        InputDevice selected = null;
        for (int id : services.inputManager.getInputDeviceIds()) {
            InputDevice device = services.inputManager.getInputDevice(id);
            if (device == null || !key.equals(device.getDescriptor())) continue;
            if (id != deviceId || selected != null || !io.github.lengsukq.opaldesk.input.MouseCrossing.dedicated(
                    device.getName(), device.getSources(), device.getKeyboardType(),
                    device.isVirtual(), device.isExternal())) return false;
            selected = device;
        }
        Integer actual = BetaPeripheralRouter.associatedDisplay(selected);
        return actual != null && actual == displayId;
    }

    CandidateScanResult scanCandidateDevices() {
        int[] ids = services.inputManager.getInputDeviceIds();
        ArrayList<InputDevice> liveDevices = new ArrayList<>();
        boolean hasDedicatedMouse = false;
        if (ids != null) {
            for (int id : ids) {
                InputDevice dev = services.inputManager.getInputDevice(id);
                if (dev == null) continue;
                liveDevices.add(dev);
                if (!hasDedicatedMouse && MouseRoutingPolicy.isDedicatedPhysicalMouse(
                        dev.getName(), dev.getSources(), dev.getKeyboardType(), dev.isVirtual(), dev.isExternal())) {
                    hasDedicatedMouse = true;
                }
            }
        }
        Map<String, CandidateDevice> candidatesByKey = new LinkedHashMap<>();
        for (InputDevice dev : liveDevices) {
            boolean isMouse = MouseRoutingPolicy.isPhysicalMouse(
                    dev.getName(), dev.getSources(), dev.isVirtual(), dev.isExternal());
            boolean isWindowKbd = MouseRoutingPolicy.isPhysicalKeyboardForWindowRouting(
                    dev.getName(), dev.getSources(), dev.getKeyboardType(),
                    dev.isVirtual(), dev.isExternal(), hasDedicatedMouse);
            boolean isExternalAlphaKbd = MouseRoutingPolicy.isPhysicalAlphabeticKeyboard(
                    dev.getName(), dev.getSources(), dev.getKeyboardType(), dev.isVirtual(), dev.isExternal());
            if (!isMouse && !isWindowKbd && !isExternalAlphaKbd) continue;
            String descriptor = dev.getDescriptor();
            String location = extractInputLocation(dev);
            String key = (descriptor != null && !descriptor.isEmpty()) ? descriptor : location;
            if (key == null || key.isEmpty()) continue;

            CandidateDevice prev = candidatesByKey.get(key);
            if (prev == null) {
                prev = new CandidateDevice(
                        dev.getName(), descriptor, location, dev.getSources(),
                        dev.getKeyboardType(), dev.isExternal(), isMouse, isWindowKbd);
                candidatesByKey.put(key, prev);
            } else {
                prev.sources |= dev.getSources();
                if (dev.getKeyboardType() == MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC) {
                    prev.keyboardType = dev.getKeyboardType();
                }
                prev.isExternal |= dev.isExternal();
                prev.isMouse |= isMouse;
                if (isWindowKbd && !prev.isWindowKbd) prev.name = dev.getName();
                prev.isWindowKbd |= isWindowKbd;
            }
            // Keep one native association per descriptor even when EventHub exposes
            // a combined mouse/pen/touch interface.
            prev.absolutePen |= NativePeripheralCapabilities.hasSource(dev, InputDevice.SOURCE_STYLUS);
            prev.absoluteTouch |= NativePeripheralCapabilities.hasSource(dev, InputDevice.SOURCE_TOUCHSCREEN);
        }
        // Android may enumerate several interfaces sharing one descriptor. Carry
        // capabilities of all interfaces into the sole existing mouse owner.
        for (InputDevice dev : liveDevices) {
            String descriptor = dev.getDescriptor();
            CandidateDevice candidate = descriptor == null ? null : candidatesByKey.get(descriptor);
            if (candidate == null || !dev.isExternal() || dev.isVirtual()) continue;
            candidate.absolutePen |= NativePeripheralCapabilities.hasSource(dev, InputDevice.SOURCE_STYLUS);
            candidate.absoluteTouch |= NativePeripheralCapabilities.hasSource(dev, InputDevice.SOURCE_TOUCHSCREEN);
        }
        return new CandidateScanResult(candidatesByKey, hasDedicatedMouse);
    }

    /** Native associations are process-independent but never portable across operating-system boots. */
    String bootSession() {
        if (services != null && services.context != null) try {
            int count = android.provider.Settings.Global.getInt(services.context.getContentResolver(), "boot_count", -1);
            if (count >= 0) return "count:" + count;
        } catch (RuntimeException | LinkageError unavailable) { /* Fallback below. */ }
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader("/proc/sys/kernel/random/boot_id"))) {
            String value = in.readLine();
            return value == null ? null : "kernel:" + java.util.UUID.fromString(value);
        } catch (java.io.IOException | IllegalArgumentException | SecurityException unavailable) { return null; }
    }

    /** Stable ownership readback of precisely the native descriptor/port method we would change. */
    Integer associatedOwner(BoundMouse route) {
        if (!isReady()) return null;
        Integer result = null;
        try {
            for (int id : services.inputManager.getInputDeviceIds()) {
                InputDevice device = services.inputManager.getInputDevice(id);
                if (device == null) continue;
                String location = extractInputLocation(device);
                boolean matches = route.bindKind == 1 ? route.descriptor.equals(device.getDescriptor())
                        : route.location.equals(location);
                if (!matches) continue;
                // A descriptor/port mutation affects every matching EventHub node, not only a sampled mouse.
                if (result != null || !unambiguousPointer(isPointer(device), device.isVirtual(), device.getSources())
                        || (route.descriptor != null && !route.descriptor.isEmpty()
                            && !route.descriptor.equals(device.getDescriptor()))
                        || (route.location != null && !route.location.isEmpty() && !route.location.equals(location))) return null;
                Integer observed = BetaPeripheralRouter.associatedDisplay(device);
                if (observed == null || result != null && !result.equals(observed)) return null;
                result = observed;
            }
        } catch (RuntimeException | LinkageError unavailable) { return null; }
        return result;
    }

    static boolean unambiguousPointer(boolean pointer, boolean virtual, int sources) {
        return pointer && !virtual && (sources & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                && (sources & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK;
    }

    int nextKind(String descriptor, String location, String unique, int port, int after) {
        if (unique != null && !unique.isEmpty()) {
            if (after < 1 && descriptor != null && !descriptor.isEmpty() && supportsDescriptorAssociation()) return 1;
            if (location != null && !location.isEmpty()) {
                if (after < 2 && supportsPair("addUniqueIdAssociationByPort", "removeUniqueIdAssociationByPort", String.class)) return 2;
                if (after < 3 && supportsPair("addUniqueIdAssociation", "removeUniqueIdAssociation", String.class)) return 3;
            }
        }
        return after < 4 && location != null && !location.isEmpty() && port >= 0
                && supportsPair("addPortAssociation", "removePortAssociation", int.class) ? 4 : 0;
    }

    private boolean supportsPair(String add, String remove, Class<?> value) {
        if (services == null) return false;
        for (Object target : new Object[]{services.iInputManager, services.inputManager}) {
            if (supportsMethod(target, add, String.class, value) && supportsMethod(target, remove, String.class)) return true;
        }
        return false;
    }

    PointerAssociationMethod.Result bindPrepared(BoundMouse route, int port) {
        if (services == null) return PointerAssociationMethod.Result.REFUSED;
        return PointerAssociationMethod.apply(services.iInputManager, services.inputManager, route, port);
    }

    boolean removePrepared(BoundMouse route) { return unbindSingle(route); }

    int bindSingle(String descriptor, String location, String displayUniqueId, int displayPort) {
        if (displayUniqueId != null && !displayUniqueId.isEmpty()) {
            if (descriptor != null && !descriptor.isEmpty()) {
                if (invokeInputMethod("addUniqueIdAssociationByDescriptor",
                        new Class<?>[]{String.class, String.class}, descriptor, displayUniqueId)) {
                    return 1;
                }
            }
            if (location != null && !location.isEmpty()) {
                if (invokeInputMethod("addUniqueIdAssociationByPort",
                        new Class<?>[]{String.class, String.class}, location, displayUniqueId)) {
                    return 2;
                }
                if (invokeInputMethod("addUniqueIdAssociation",
                        new Class<?>[]{String.class, String.class}, location, displayUniqueId)) {
                    return 3;
                }
            }
        }
        if (location != null && !location.isEmpty() && displayPort >= 0) {
            if (invokeInputMethod("addPortAssociation",
                    new Class<?>[]{String.class, int.class}, location, displayPort)) {
                return 4;
            }
        }
        return 0;
    }

    /** True only means that the removal call returned; it says nothing about pointer placement. */
    boolean unbindSingle(BoundMouse bm) {
        String method;
        String key = bm.location;
        switch (bm.bindKind) {
            case 1: method = "removeUniqueIdAssociationByDescriptor"; key = bm.descriptor; break;
            case 2: method = "removeUniqueIdAssociationByPort"; break;
            case 3: method = "removeUniqueIdAssociation"; break;
            case 4: method = "removePortAssociation"; break;
            default: return false;
        }
        return key != null && invokeInputMethod(method, new Class<?>[]{String.class}, key);
    }

    boolean unbindDescriptor(String descriptor) {
        return invokeInputMethod("removeUniqueIdAssociationByDescriptor",
                new Class<?>[]{String.class}, descriptor);
    }

    private boolean invokeInputMethod(String name, Class<?>[] paramTypes, Object... args) {
        if (services == null) return false;
        if (invokeOnTarget(services.iInputManager, name, paramTypes, args)) return true;
        return invokeOnTarget(services.inputManager, name, paramTypes, args);
    }

    private static boolean invokeOnTarget(Object target, String name, Class<?>[] paramTypes, Object... args) {
        if (target == null) return false;
        try {
            Method m = target.getClass().getMethod(name, paramTypes);
            m.invoke(target, args);
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        } catch (InvocationTargetException e) {
            Throwable root = (e.getCause() != null) ? e.getCause() : e;
            System.err.println("OPALDESK_MOUSE_ASSOC_WARN " + name + ": " + root);
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_MOUSE_ASSOC_WARN " + name + ": " + e.getMessage());
            return false;
        }
    }

    static String extractInputLocation(InputDevice dev) {
        if (dev == null) return null;
        try {
            Method m = dev.getClass().getMethod("getLocation");
            Object v = m.invoke(dev);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        try {
            Method m = dev.getClass().getMethod("getExternalLocation");
            Object v = m.invoke(dev);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return null;
    }
}
