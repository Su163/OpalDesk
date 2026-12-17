package io.github.lengsukq.opaldesk.daemon.gamepad;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Trusted transport peers may request an invite, never approve a request or select a target. */
public final class VirtualGamepadGateway {
    public static final int PING_CAPABILITY = 0x10;
    public static final int CLOSED = 0, PENDING = 1, GRANTED = 2, REJECTED = 3;
    public static final byte VERSION = 1;
    private static final int LOCAL_SESSION = 0;
    private static final String LOCAL_PEER = "@signed-opaldesk-helper";
    public static final VirtualGamepadGateway INSTANCE = new VirtualGamepadGateway();

    public interface Peer {
        int sessionId();
        String authenticatedId();
        String label();
        boolean current();
        void status(int status, int slot);
    }

    public static final class Request {
        public final int sessionId;
        public final String name;
        Request(Peer peer) {
            sessionId = peer.sessionId();
            name = VirtualGamepadPeerLabel.display(peer.label(), peer.authenticatedId());
        }
    }

    private static final class Waiting {
        final Peer peer;
        final long expires;
        Waiting(Peer peer, long now) { this.peer = peer; expires = now + VirtualGamepadSession.INVITE_MILLIS; }
    }

    private final Map<Integer, Waiting> pending = new LinkedHashMap<>();
    private final Map<Integer, Peer> connected = new LinkedHashMap<>();
    private VirtualGamepadSession session;
    private LongSupplier clock;
    private long generation, roundNonce;
    private boolean scheduled;

    VirtualGamepadGateway() {}

    public synchronized void install(VirtualGamepadSession value, LongSupplier clock) {
        if (session != null) finish();
        this.session = value;
        this.clock = clock;
        if (!scheduled) {
            scheduled = true;
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread t = new Thread(task, "Opal-Gamepad-Leases");
                t.setDaemon(true);
                return t;
            }).scheduleWithFixedDelay(this::expire, 200, 200, TimeUnit.MILLISECONDS);
        }
    }

    public synchronized boolean begin(VirtualGamepadSession.Target target, long nonce) {
        if (session == null || nonce <= 0 || target == null || available()) return false;
        finish();
        if (!session.begin(target)) return false;
        generation = target.desktopGeneration;
        roundNonce = nonce;
        return true;
    }

    public synchronized boolean available() { return session != null && session.isOpen(); }
    public synchronized boolean owns(long callerGeneration, long nonce) {
        return callerGeneration > 0 && callerGeneration == generation && nonce > 0 && nonce == roundNonce && available();
    }

    public synchronized void request(Peer peer) {
        if (peer == null || !peer.current() || peer.sessionId() <= 0
                || peer.authenticatedId() == null || peer.authenticatedId().isEmpty() || peer.authenticatedId().length() > 256) return;
        if (!available()) { peer.status(CLOSED, 0); return; }
        if (pending.containsKey(peer.sessionId()) || connected.containsKey(peer.sessionId())) return;
        if (pending.size() >= VirtualGamepadSession.MAX_PLAYERS) { peer.status(REJECTED, 0); return; }
        pending.put(peer.sessionId(), new Waiting(peer, clock.getAsLong()));
        peer.status(PENDING, 0);
    }

    public int approve(long callerGeneration, long nonce, int sessionId) {
        final Peer peer;
        final VirtualGamepadSession active;
        final String approval;
        synchronized (this) {
            if (!owns(callerGeneration, nonce)) return 0;
            Waiting request = pending.remove(sessionId);
            if (request == null || request.expires <= clock.getAsLong() || !request.peer.current()) return 0;
            peer = request.peer;
            active = session;
            approval = active.approve(peer.sessionId(), peer.authenticatedId());
        }
        int slot = approval == null ? 0 : active.join(peer.sessionId(), peer.authenticatedId(), approval);
        synchronized (this) {
            if (session != active || !owns(callerGeneration, nonce)) return 0;
            if (slot <= 0 || !peer.current() || !active.hasPlayer(peer.sessionId(), peer.authenticatedId())) {
                active.leave(peer.sessionId());
                peer.status(REJECTED, 0);
                return 0;
            }
            connected.put(sessionId, peer);
            peer.status(GRANTED, slot);
            return slot;
        }
    }

    public synchronized boolean report(int sessionId, String acceptedIdentity, byte[] report) {
        Peer peer = connected.get(sessionId);
        if (peer == null || !peer.current() || !peer.authenticatedId().equals(acceptedIdentity) || session == null) return false;
        return session.report(sessionId, acceptedIdentity, report);
    }

    public int joinLocal(long callerGeneration, long nonce) {
        final VirtualGamepadSession active;
        final String approval;
        synchronized (this) {
            if (!owns(callerGeneration, nonce)) return 0;
            active = session;
            approval = active.approve(LOCAL_SESSION, LOCAL_PEER);
        }
        int slot = approval == null ? 0 : active.join(LOCAL_SESSION, LOCAL_PEER, approval);
        synchronized (this) { return session == active && owns(callerGeneration, nonce) ? slot : 0; }
    }

    public synchronized boolean localReport(long callerGeneration, long nonce, byte[] payload) {
        return owns(callerGeneration, nonce) && session.report(LOCAL_SESSION, LOCAL_PEER, payload);
    }

    public synchronized boolean leaveLocal(long callerGeneration, long nonce) {
        if (!owns(callerGeneration, nonce)) return false;
        session.leave(LOCAL_SESSION);
        return true;
    }

    public synchronized void disconnect(int sessionId) {
        Waiting request = pending.remove(sessionId);
        Peer peer = connected.remove(sessionId);
        if (session != null) session.leave(sessionId);
        if (peer != null) peer.status(CLOSED, 0);
        else if (request != null) request.peer.status(CLOSED, 0);
    }

    public synchronized ArrayList<Request> requests(long callerGeneration, long nonce) {
        if (!owns(callerGeneration, nonce)) return null;
        expire();
        ArrayList<Request> requests = new ArrayList<>(pending.size());
        for (Waiting w : pending.values()) requests.add(new Request(w.peer));
        return requests;
    }

    public synchronized boolean end(long callerGeneration, long nonce) {
        if (!owns(callerGeneration, nonce)) return false;
        finish();
        return true;
    }

    private synchronized void finish() {
        if (session != null) session.close();
        generation = 0;
        roundNonce = 0;
        for (Waiting waiting : pending.values()) waiting.peer.status(CLOSED, 0);
        for (Peer peer : connected.values()) peer.status(CLOSED, 0);
        pending.clear();
        connected.clear();
    }

    private synchronized void expire() {
        if (generation == 0 || session == null) return;
        if (!available()) { finish(); return; }
        long now = clock.getAsLong();
        pending.values().removeIf(waiting -> {
            if (waiting.expires > now && waiting.peer.current()) return false;
            waiting.peer.status(CLOSED, 0);
            return true;
        });
        connected.values().removeIf(peer -> {
            if (peer.current() && session.hasPlayer(peer.sessionId(), peer.authenticatedId())) return false;
            session.leave(peer.sessionId());
            peer.status(CLOSED, 0);
            return true;
        });
    }
}
