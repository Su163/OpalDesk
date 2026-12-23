package io.github.lengsukq.opaldesk.daemon.platform;

import android.hardware.input.InputManager;
import android.view.InputDevice;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Hardware-bus evidence is per event node. An Android name is fallback evidence only if unambiguous. */
final class WakeDeviceEvidence {
    private final Set<String> excludedPaths = new HashSet<>();
    private final Set<String> externalNames = new HashSet<>();
    private final Set<String> internalNames = new HashSet<>();

    static WakeDeviceEvidence from(InputManager manager) {
        WakeDeviceEvidence result = new WakeDeviceEvidence();
        if (manager == null) return result;
        try {
            for (int id : manager.getInputDeviceIds()) {
                InputDevice device = manager.getInputDevice(id);
                if (device != null) result.record(device.getName(), device.isExternal() || device.isVirtual());
            }
        } catch (RuntimeException unavailable) {
            // Incomplete framework enumeration cannot rule out a built-in device with the same name.
            return new WakeDeviceEvidence();
        }
        return result;
    }

    void record(String name, boolean external) {
        String key = key(name);
        if (!key.isEmpty()) (external ? externalNames : internalNames).add(key);
    }

    boolean isExternalOnly(String name) {
        String key = key(name);
        return externalNames.contains(key) && !internalNames.contains(key);
    }

    void exclude(String path) { excludedPaths.add(path); }
    boolean wasExcluded(String path) { return excludedPaths.contains(path); }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }
}
