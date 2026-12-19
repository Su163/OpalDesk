package io.github.lengsukq.opaldesk.daemon.gamepad;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Daemon-owned bounded authorization and lifecycle. Only the signed host may select a target
 * or approve an individual authenticated client session; a peer can't supply its own identity.
 */
public final class VirtualGamepadSession implements AutoCloseable {
    public static final int MAX_PLAYERS = 4;
    public static final long INVITE_MILLIS = 45_000, IDLE_MILLIS = 1_250;
    private static final long ROUND_MILLIS = 7_200_000;
    private static final int FRAMES_PER_SECOND = 160;

    public interface Device extends AutoCloseable {
        boolean submit(VirtualGamepadReport report);
        boolean isBound();
        @Override void close();
    }

    public interface Backend {
        boolean targetStillCurrent(Target target);
        Device open(Target target, int playerIndex) throws IOException;
    }

    /** Exact application's task/VD plus its own host-desktop lease generation. */
    public static final class Target {
        public final int wid, display, task;
        public final long desktopGeneration;
        public final String displayUniqueId;
        public Target(int wid, int display, int task, String displayUniqueId, long desktopGeneration) {
            if (wid <= 0 || display <= 0 || task <= 0 || desktopGeneration <= 0
                    || displayUniqueId == null || displayUniqueId.isEmpty()) throw new IllegalArgumentException("invalid target");
            this.wid = wid;
            this.display = display;
            this.task = task;
            this.displayUniqueId = displayUniqueId;
            this.desktopGeneration = desktopGeneration;
        }
    }

    private static final class Permit {
        final String peer, invitation;
        final long expires;
        Permit(String peer, String invitation, long expires) {
            this.peer = peer;
            this.invitation = invitation;
            this.expires = expires;
        }
    }

    private static final class Player {
        final String peer;
        final int slot;
        final Device device;
        long lastSeen, secondStarted;
        int sequence, frames;
        VirtualGamepadReport state = VirtualGamepadReport.NEUTRAL;
        Player(String peer, int slot, Device device, long now) {
            this.peer = peer;
            this.slot = slot;
            this.device = device;
            this.lastSeen = now;
            this.secondStarted = now;
        }
    }

    private final Backend backend;
    private final LongSupplier time;
    private final SecureRandom entropy = new SecureRandom();
    private final Map<Integer, Permit> permits = new LinkedHashMap<>();
    private final Map<Integer, Player> players = new LinkedHashMap<>();
    private final Map<Integer, Opening> opening = new LinkedHashMap<>();

    private static final class Opening {
        final int slot;
        final Target target;
        final String peer;
        Opening(int slot, Target target, String peer) { this.slot = slot; this.target = target; this.peer = peer; }
    }
    private Target target;
    private long expiration;

    public VirtualGamepadSession(Backend backend, LongSupplier time) {
        this.backend = Objects.requireNonNull(backend);
        this.time = Objects.requireNonNull(time);
    }

    public synchronized boolean begin(Target next) {
        close();
        if (next == null || !backend.targetStillCurrent(next)) return false;
        target = next;
        expiration = time.getAsLong() + ROUND_MILLIS;
        return true;
    }

    /** Host-approved, single-use invite for the exact live authenticated connection. */
    public synchronized String approve(int sessionId, String authenticatedPeer) {
        if (!tickLocked(time.getAsLong()) || sessionId < 0 || emptyPeer(authenticatedPeer)
                || players.containsKey(sessionId) || players.size() + permits.size() + opening.size() >= MAX_PLAYERS) return null;
        for (Player player : players.values()) if (player.peer.equals(authenticatedPeer)) return null;
        for (Opening pending : opening.values()) if (pending.peer.equals(authenticatedPeer)) return null;
        for (Permit permit : permits.values()) if (permit.peer.equals(authenticatedPeer)) return null;
        byte[] random = new byte[24];
        entropy.nextBytes(random);
        String invitation = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        permits.put(sessionId, new Permit(authenticatedPeer, invitation, time.getAsLong() + INVITE_MILLIS));
        return invitation;
    }

    /** Returns zero when not approved/unsupported, otherwise stable one-based Android player slot. */
    public int join(int sessionId, String authenticatedPeer, String invitation) {
        Opening reservation = reserve(sessionId, authenticatedPeer, invitation);
        if (reservation == null) return 0;
        Device device = null;
        try {
            // Do not block reports/heartbeats for existing players during Linux device registration.
            device = backend.open(reservation.target, reservation.slot);
            return commit(sessionId, reservation, device);
        } catch (IOException | RuntimeException failed) {
            synchronized (this) { opening.remove(sessionId, reservation); }
            if (device != null) device.close();
            return 0;
        }
    }

    private synchronized Opening reserve(int sessionId, String peer, String invitation) {
        long now = time.getAsLong();
        if (!tickLocked(now) || emptyPeer(peer) || invitation == null || invitation.length() != 32) return null;
        Permit permit = permits.get(sessionId);
        if (permit == null || !permit.peer.equals(peer)
                || !java.security.MessageDigest.isEqual(
                        permit.invitation.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        invitation.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return null;
        permits.remove(sessionId);
        int slot = findSlot();
        if (slot <= 0) return null;
        Opening reservation = new Opening(slot, target, peer);
        opening.put(sessionId, reservation);
        return reservation;
    }

    private synchronized int commit(int sessionId, Opening reservation, Device device) {
        boolean same = opening.remove(sessionId, reservation);
        if (!same || reservation.target != target || device == null || !device.isBound() || !backend.targetStillCurrent(target)) {
            if (device != null) device.close();
            return 0;
        }
        players.put(sessionId, new Player(reservation.peer, reservation.slot, device, time.getAsLong()));
        return reservation.slot;
    }

    public synchronized boolean report(int sessionId, String authenticatedPeer, byte[] payload) {
        long now = time.getAsLong();
        if (!tickLocked(now)) return false;
        Player player = players.get(sessionId);
        if (player == null || !player.peer.equals(authenticatedPeer)) return false;
        VirtualGamepadReport parsed = VirtualGamepadReport.decode(payload);
        if (parsed == null || parsed.sequence <= player.sequence || (player.sequence == 0 && !parsed.isNeutral())) return false;
        if (now - player.secondStarted >= 1_000) { player.frames = 0; player.secondStarted = now; }
        if (++player.frames > FRAMES_PER_SECOND) {
            leave(sessionId);
            return false;
        }
        if (!player.state.sameState(parsed) && !player.device.submit(parsed)) {
            leave(sessionId);
            return false;
        }
        player.sequence = parsed.sequence;
        player.lastSeen = now;
        player.state = parsed;
        return true;
    }

    public synchronized boolean isOpen() { return tickLocked(time.getAsLong()); }
    public synchronized boolean hasPlayer(int sessionId, String peer) {
        if (!tickLocked(time.getAsLong())) return false;
        Player player = players.get(sessionId);
        return player != null && player.peer.equals(peer);
    }
    public synchronized void tick() { tickLocked(time.getAsLong()); }

    private boolean tickLocked(long now) {
        if (target == null) return false;
        if (now >= expiration || !backend.targetStillCurrent(target)) {
            close();
            return false;
        }
        permits.values().removeIf(p -> now >= p.expires);
        Iterator<Player> iter = players.values().iterator();
        while (iter.hasNext()) {
            Player p = iter.next();
            if (now - p.lastSeen >= IDLE_MILLIS || !p.device.isBound()) {
                iter.remove();
                p.device.close();
            }
        }
        return true;
    }

    private int findSlot() {
        int used = 0;
        for (Player player : players.values()) used |= 1 << player.slot;
        for (Opening pending : opening.values()) used |= 1 << pending.slot;
        for (int i = 1; i <= MAX_PLAYERS; i++) if ((used & (1 << i)) == 0) return i;
        return -1;
    }

    public synchronized void leave(int sessionId) {
        permits.remove(sessionId);
        opening.remove(sessionId);
        Player player = players.remove(sessionId);
        if (player != null) player.device.close();
    }

    @Override public synchronized void close() {
        target = null;
        permits.clear();
        opening.clear();
        ArrayList<Player> previous = new ArrayList<>(players.values());
        players.clear();
        for (Player p : previous) p.device.close();
    }

    private static boolean emptyPeer(String peer) { return peer == null || peer.isEmpty() || peer.length() > 256; }
}
