package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge;
import io.github.lengsukq.opaldesk.daemon.stream.PhoneOutputTarget;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Local trusted Helper lease only. No network listener, global output change or permanent capture. */
final class PhonePreviewTransactions {
    private static final int START = 1, STOP = 2, TOUCH = 3, STATUS = 4, DISCOVER = 5, GEOMETRY = 6;
    private static final long HEARTBEAT_TIMEOUT_MS = 1800L;
    private static final long FIRST_FRAME_TIMEOUT_MS = 8000L;

    private final OpalCastCompositorBridge bridge;
    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "PhoneOutputPreviewLease");
        t.setDaemon(true);
        return t;
    });
    private long sequence;
    private Lease active;

    PhonePreviewTransactions(OpalCastCompositorBridge bridge) { this.bridge = bridge; }

    private final class Lease {
        final long token;
        final PhoneOutputTarget target;
        final IBinder owner;
        final Surface surface;
        final PhoneOutputTarget.Preview preview;
        final PhonePreviewContact contacts = new PhonePreviewContact();
        final IBinder.DeathRecipient death;
        final long began = SystemClock.uptimeMillis();
        long heartbeat = began;
        boolean wasPresented;
        boolean loggedAcceptedContact, loggedRejectedContact;
        ScheduledFuture<?> watchdog;
        Lease(long token, PhoneOutputTarget target, IBinder owner, Surface surface, PhoneOutputTarget.Preview preview) {
            this.token = token; this.target = target; this.owner = owner;
            this.surface = surface; this.preview = preview;
            this.death = () -> releaseIfCurrent(token);
        }
        boolean valid() {
            long now = SystemClock.uptimeMillis();
            boolean ready = preview.hasFrame();
            wasPresented |= ready;
            return now - heartbeat <= HEARTBEAT_TIMEOUT_MS
                    && (ready || (!wasPresented && now - began <= FIRST_FRAME_TIMEOUT_MS))
                    && owner.isBinderAlive() && surface.isValid() && preview.isAlive() && target.isCurrent();
        }
        boolean inject(MotionEvent event) {
            boolean accepted = contacts.send(event, target.width, target.height, e -> target.touch(token, e));
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (accepted && !loggedAcceptedContact) {
                    loggedAcceptedContact = true;
                    System.out.println("OPALDESK_PHONE_PREVIEW_CONTACT accepted=true");
                } else if (!accepted && !loggedRejectedContact) {
                    loggedRejectedContact = true;
                    System.err.println("OPALDESK_PHONE_PREVIEW_CONTACT accepted=false");
                }
            }
            return accepted;
        }
        void close() {
            if (watchdog != null) watchdog.cancel(false);
            try { contacts.cancel(event -> target.touch(token, event)); }
            catch (RuntimeException ignored) {}
            try { owner.unlinkToDeath(death, 0); }
            catch (RuntimeException ignored) {}
            try { preview.close(); }
            finally { surface.release(); }
        }
    }

    synchronized boolean dispatch(Parcel data, Parcel reply) {
        if (bridge == null || data.dataAvail() < 4) return writeInt(reply, 0);
        try {
            int op = data.readInt();
            if (op == START) return begin(data, reply);
            if (op == GEOMETRY) {
                if (reply == null || data.dataAvail() != 12) return writeInt(reply, 0);
                PhoneOutputTarget target = PhoneOutputTarget.resolve(bridge, data.readInt(), data.readLong());
                if (target == null || !target.isCurrent()) {
                    System.err.println("OPALDESK_PHONE_PREVIEW_DENIED phase=geometry");
                    return writeInt(reply, 0);
                }
                reply.writeInt(1);
                reply.writeInt(target.width);
                reply.writeInt(target.height);
                reply.writeInt(target.rotation);
                return true;
            }
            if (op == DISCOVER) {
                if (reply == null || data.dataAvail() < 8 || data.readInt() != 1) return writeInt(reply, -1);
                String expected = data.readString();
                if (data.dataAvail() != 0 || expected == null || expected.length() > 256) return writeInt(reply, -1);
                var identity = PhoneOutputTarget.discoverStandalone(bridge, expected);
                reply.writeInt(identity == null ? -1 : identity.displayId);
                reply.writeLong(identity == null ? 0 : identity.token);
                return true;
            }
            if (data.dataAvail() < 8) return writeInt(reply, 0);
            long token = data.readLong();
            if (active == null || active.token != token) return writeInt(reply, 0);
            if (op == STOP && data.dataAvail() == 0) {
                release();
                return writeInt(reply, 1);
            }
            if (!active.valid()) {
                release();
                return writeInt(reply, 0);
            }
            if (op == STATUS && data.dataAvail() == 0) {
                active.heartbeat = SystemClock.uptimeMillis();
                if (reply != null) {
                    reply.writeInt(active.preview.hasFrame() ? 2 : 1);
                    reply.writeInt(active.target.outputHasFocus() ? 1 : 0);
                }
                return true;
            }
            if (op == TOUCH && active.preview.hasFrame()) {
                MotionEvent event = MotionEvent.CREATOR.createFromParcel(data);
                if (event == null) return writeInt(reply, 0);
                try {
                    if (data.dataAvail() != 0) return writeInt(reply, 0);
                    return writeInt(reply, active.inject(event) ? 1 : 0);
                } finally { event.recycle(); }
            }
            return writeInt(reply, 0);
        } catch (RuntimeException | LinkageError failed) {
            release();
            return writeInt(reply, 0);
        }
    }

    private boolean begin(Parcel data, Parcel reply) {
        if (reply == null || data.dataAvail() < 12) return writeInt(reply, 0);
        int display = data.readInt();
        long projection = data.readLong();
        Surface surface = Surface.CREATOR.createFromParcel(data);
        if (surface == null) return writeInt(reply, 0);
        PhoneOutputTarget.Preview preview = null;
        boolean retained = false;
        try {
            IBinder owner = data.readStrongBinder();
            if (data.dataAvail() != 0 || owner == null || !owner.isBinderAlive() || !surface.isValid()) {
                return writeInt(reply, 0);
            }
            PhoneOutputTarget target = PhoneOutputTarget.resolve(bridge, display, projection);
            if (target == null || !target.isCurrent()) {
                System.err.println("OPALDESK_PHONE_PREVIEW_DENIED phase=open");
                return writeInt(reply, 0);
            }
            release();
            preview = target.open(surface);
            if (preview == null) {
                System.err.println("OPALDESK_PHONE_PREVIEW_UNAVAILABLE phase=backend");
                return writeInt(reply, 0);
            }
            Lease lease = new Lease(++sequence, target, owner, surface, preview);
            try { owner.linkToDeath(lease.death, 0); }
            catch (RemoteException gone) { return writeInt(reply, 0); }
            active = lease;
            retained = true;
            lease.watchdog = monitor.scheduleWithFixedDelay(() -> verify(lease.token), 100L, 100L, TimeUnit.MILLISECONDS);
            reply.writeInt(1);
            reply.writeLong(lease.token);
            reply.writeInt(target.width);
            reply.writeInt(target.height);
            reply.writeInt(target.rotation);
            System.out.println("OPALDESK_PHONE_PREVIEW_STARTED");
            return true;
        } finally {
            if (!retained) {
                try { if (preview != null) preview.close(); }
                finally { surface.release(); }
            }
        }
    }

    private static boolean writeInt(Parcel reply, int value) {
        if (reply != null) reply.writeInt(value);
        return true;
    }
    private synchronized void verify(long token) {
        if (active != null && active.token == token && !active.valid()) release();
    }
    private synchronized void releaseIfCurrent(long token) {
        if (active != null && active.token == token) release();
    }
    private void release() {
        Lease old = active;
        active = null;
        if (old != null) {
            old.close();
            System.out.println("OPALDESK_PHONE_PREVIEW_CLOSED");
        }
    }
}
