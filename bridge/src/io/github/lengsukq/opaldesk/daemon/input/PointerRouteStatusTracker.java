package io.github.lengsukq.opaldesk.daemon.input;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Bounded per-device state whose visible aggregate only changes on a real state transition. */
final class PointerRouteStatusTracker {
    private static final int LIMIT = 128;
    private final Map<String, Integer> byDevice = new LinkedHashMap<>();
    private volatile int current = PointerRouteReason.UNKNOWN;

    void report(String device, int code) {
        String key = device == null || device.isEmpty() ? "unknown" : device;
        if (code == PointerRouteReason.UNKNOWN) byDevice.remove(key);
        else {
            if (!byDevice.containsKey(key) && byDevice.size() >= LIMIT) return;
            byDevice.put(key, code);
        }
        publish();
    }

    void retain(Set<String> devices) {
        Iterator<String> it = byDevice.keySet().iterator();
        while (it.hasNext()) if (!devices.contains(it.next())) it.remove();
        publish();
    }

    void clear() {
        byDevice.clear();
        publish();
    }

    int current() { return current; }
    int size() { return byDevice.size(); }

    private void publish() {
        int next = PointerRouteReason.UNKNOWN;
        for (int code : byDevice.values()) next = Math.max(next, code);
        if (next == current) return;
        int previous = current;
        current = next;
        System.out.println("OPALDESK_MOUSE_ROUTE_STATUS code=" + next + " name="
                + PointerRouteReason.name(next) + " previous=" + previous + " devices=" + byDevice.size());
    }
}
