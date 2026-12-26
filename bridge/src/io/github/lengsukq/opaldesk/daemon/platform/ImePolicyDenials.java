package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.LinkedHashMap;

/** Limits diagnostic readbacks, never system policy writes or user actions. */
final class ImePolicyDenials {
    private static final int MAX_DESTINATIONS = 12;
    private static final long PER_DESTINATION_MS = 30_000L;
    private static final long GLOBAL_INTERVAL_MS = 3_000L;
    private final LinkedHashMap<Long, Long> nextByDestination = new LinkedHashMap<>();
    private long nextGlobal;

    synchronized boolean take(int display, int policy, long now) {
        long key = ((long) display << 32) | (policy & 0xffffffffL);
        if (now < nextGlobal || now < nextByDestination.getOrDefault(key, 0L)) return false;
        nextByDestination.remove(key);
        nextByDestination.put(key, now + PER_DESTINATION_MS);
        if (nextByDestination.size() > MAX_DESTINATIONS) nextByDestination.remove(nextByDestination.keySet().iterator().next());
        nextGlobal = now + GLOBAL_INTERVAL_MS;
        return true;
    }
}
