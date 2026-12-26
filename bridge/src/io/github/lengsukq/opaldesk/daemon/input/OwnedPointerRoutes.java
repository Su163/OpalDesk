package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.BoundMouse;
import io.github.lengsukq.opaldesk.daemon.util.AtomicFiles;
import java.io.*;
import java.util.*;
import java.util.function.Predicate;

/** Write ahead of a native change. Never sweep unrelated/unknown InputManager associations. */
final class OwnedPointerRoutes {
    private static final int VERSION = 2, LIMIT = 128, MAX_BYTES = 128 * 1024;
    interface ReasonListener { void onReason(String device, int code); }
    private static final class Intent {
        final BoundMouse route;
        final int port;
        Intent(BoundMouse route, int port) { this.route = route; this.port = port; }
    }
    private final File journal;
    private final String boot;
    private final Set<String> refusedRemoval = new HashSet<>();
    private final Map<String,Integer> recoveryChecks = new HashMap<>();
    private final ExternalMouseEventSynthesizer nativeInput;
    private final Map<String, List<Intent>> owned = new LinkedHashMap<>();
    private final Map<String, Pending> pending = new HashMap<>();
    private final Map<String, Integer> lastReason = new HashMap<>();
    private Runnable readbackCheck;
    private ReasonListener reasonListener;
    private static final int MAX_READBACKS = 4;
    private static final class Pending {
        final Intent intent;
        int checks;
        Pending(Intent intent) { this.intent = intent; }
    }
    private boolean readable = true;

    OwnedPointerRoutes(File journal, ExternalMouseEventSynthesizer nativeInput) {
        this.journal = journal;
        this.nativeInput = nativeInput;
        this.boot = nativeInput.bootSession();
        if (boot == null) { readable = false; return; }
        if (journal == null || !journal.exists()) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(journal)))) {
            if (journal.length() > MAX_BYTES || in.readInt() != VERSION) throw new IOException("version/length");
            String storedBoot = in.readUTF();
            if (!boot.equals(storedBoot)) {
                // A native mapping from a different boot is never ours. Do not remove a same-named system route.
                if (!(storedBoot.startsWith("count:") && boot.startsWith("count:"))
                        && !(storedBoot.startsWith("kernel:") && boot.startsWith("kernel:"))) readable = false;
                return;
            }
            int n = in.readInt();
            if (n < 0 || n > LIMIT) throw new IOException("count");
            for (int i = 0; i < n; i++) {
                BoundMouse r = new BoundMouse(in.readUTF(), in.readUTF(), in.readInt(), in.readInt(), in.readUTF(), true);
                int port = in.readInt();
                if (r.bindKind < 1 || r.bindKind > 4 || r.targetDisplayId < 0 || key(r).isEmpty()
                        || (r.displayUniqueId.isEmpty() && port < 0)) throw new IOException("invalid record");
                owned.computeIfAbsent(key(r), k -> new ArrayList<>()).add(new Intent(r, port));
            }
            if (in.read() != -1) throw new IOException("trailing data");
        } catch (IOException | RuntimeException unavailable) { readable = false; owned.clear(); }
    }

    void setReasonListener(ReasonListener listener) { this.reasonListener = listener; }

    BoundMouse bind(String desc, String location, int display, String uid, int port, boolean mouse, BoundMouse prior) {
        String device = desc == null || desc.isEmpty() ? location : desc;
        Pending waiting = pending.get(device);
        if (waiting != null) {
            BoundMouse r = waiting.intent.route;
            if (r.targetDisplayId == display && Objects.equals(r.displayUniqueId, uid)) return verify(device, waiting);
            cancelPending(device, waiting, d -> false);
        }
        for (int kind = nativeInput.nextKind(desc,location,uid,port,0); kind > 0;
                kind = nativeInput.nextKind(desc,location,uid,port,kind)) {
            BoundMouse r = new BoundMouse(desc, location, kind, display, uid, mouse);
            String key = key(r);
            Integer actual = nativeInput.associatedOwner(r);
            if (actual == null) { reason(device, PointerRouteReason.READBACK_UNAVAILABLE); return null; }
            if (actual >= 0 && (prior == null || prior.bindKind != kind || !key(prior).equals(key)
                    || actual != prior.targetDisplayId || !matchesDisplay(prior,port))) {
                reason(device, PointerRouteReason.OCCUPIED_BY_OTHER_DISPLAY); return null;
            }
            if (!matchesDisplay(r,port)) return null;
            List<Intent> before = owned.get(key);
            if (before != null && prior == null) return null;
            List<Intent> planned = new ArrayList<>();
            if (prior != null && before != null) planned.addAll(before);
            planned.removeIf(i -> i.route.targetDisplayId == display && i.route.bindKind == r.bindKind);
            if (planned.size() >= 2) return null;
            Intent intent = new Intent(r,port);
            planned.add(intent);
            if (!set(key, planned)) return null;
            if (!actual.equals(nativeInput.associatedOwner(r)) || !matchesDisplay(r,port)) {
                set(key,before); // No native add attempted; an external owner changed during journal fsync.
                return null;
            }
            PointerAssociationMethod.Result result = nativeInput.bindPrepared(r,port);
            if (result == PointerAssociationMethod.Result.APPLIED) {
                Pending readback = new Pending(intent);
                pending.put(device, readback);
                return verify(device,readback);
            }
            Integer after = nativeInput.associatedOwner(r);
            boolean unchanged = actual.equals(after);
            if (unchanged && !set(key,before)) return null;
            if (result != PointerAssociationMethod.Result.UNSUPPORTED || !unchanged || actual >= 0 || prior != null) {
                reason(device, PointerRouteReason.SYSTEM_REFUSED); return null;
            }
        }
        return null;
    }

    boolean pending(String key,int display,String uid) {
        Pending p = pending.get(key);
        return p != null && p.intent.route.targetDisplayId == display && Objects.equals(p.intent.route.displayUniqueId,uid);
    }

    BoundMouse approvePending(String key) { Pending p = pending.get(key); return p == null ? null : verify(key,p); }
    boolean waiting(String key) { Pending p = pending.get(key); return p != null && p.checks < MAX_READBACKS; }
    void withdrawPending(String key, Predicate<String> protectedDevice) { cancelPending(key,pending.get(key),protectedDevice); }

    private BoundMouse verify(String device, Pending p) {
        BoundMouse r = p.intent.route;
        Integer actual = nativeInput.associatedOwner(r);
        if (actual == null || actual != r.targetDisplayId || !matchesDisplay(r,p.intent.port)) {
            reason(device, actual == null ? PointerRouteReason.READBACK_UNAVAILABLE
                    : actual < 0 ? PointerRouteReason.READBACK_EMPTY : PointerRouteReason.READBACK_PENDING);
            return null;
        }
        pending.remove(device);
        clearReason(device);
        List<Intent> intents = owned.get(key(r));
        if (intents != null && intents.size() > 1) set(key(r), Collections.singletonList(p.intent));
        return r;
    }

    private void reason(String device, int reason) {
        if (lastReason.size() >= LIMIT && !lastReason.containsKey(device)) return;
        Integer previous = lastReason.put(device, reason);
        if (previous == null || previous != reason) {
            System.out.println("OPALDESK_MOUSE_ROUTE reason=" + PointerRouteReason.name(reason)
                    + " code=" + reason);
        }
        ReasonListener listener = reasonListener;
        if (listener != null) listener.onReason(device, reason);
    }

    private void clearReason(String device) {
        if (lastReason.remove(device) == null) return;
        ReasonListener listener = reasonListener;
        if (listener != null) listener.onReason(device, PointerRouteReason.POINTER_ROUTED);
    }

    void scheduleVerification(ExternalMouseRouter router) {
        if (router.delayScheduler == null || readbackCheck != null) return;
        boolean needed = false;
        for (Pending p : pending.values()) if (p.checks < MAX_READBACKS) needed = true;
        for (int n : recoveryChecks.values()) if (n < MAX_READBACKS) needed = true;
        if (!needed) return;
        Runnable task = new Runnable() {
            @Override public void run() {
                synchronized (router.lock) {
                    if (this != readbackCheck) return;
                    readbackCheck = null;
                    for (Pending p : pending.values()) if (p.checks < MAX_READBACKS) p.checks++;
                    recoveryChecks.replaceAll((key, n) -> Math.min(MAX_READBACKS, n + 1));
                }
                PeripheralBindingRefresh.resyncBindings(router,false);
            }
        };
        readbackCheck = task;
        router.delayScheduler.postDelayed(task,100L);
    }

    void cancelAbsent(Set<String> stillPresent, Predicate<String> protectedDevice) {
        for (String device : new ArrayList<>(pending.keySet())) if (!stillPresent.contains(device)) {
            cancelPending(device, pending.get(device), protectedDevice);
        }
    }

    private void cancelPending(String device, Pending p, Predicate<String> protectedDevice) {
        pending.remove(device);
        if (p != null && !protectedDevice.test(p.intent.route.descriptor)) release(p.intent.route, protectedDevice);
    }

    boolean stillOwned(BoundMouse route) {
        List<Intent> entries = owned.get(key(route));
        Integer actual = nativeInput.associatedOwner(route);
        if (entries == null || actual == null || actual != route.targetDisplayId) return false;
        for (Intent i : entries) if (i.route.targetDisplayId == route.targetDisplayId
                && matchesDisplay(i.route, i.port)) return true;
        return false;
    }

    boolean release(BoundMouse r, Predicate<String> protectedDevice) {
        String key = key(r);
        List<Intent> entries = owned.get(key);
        if (entries == null || entries.isEmpty() || refusedRemoval.contains(key) || protectedDevice.test(r.descriptor)) return false;
        Integer actual = nativeInput.associatedOwner(r);
        if (actual == null) {
            recoveryChecks.putIfAbsent(key,0);
            reason(key, PointerRouteReason.READBACK_UNAVAILABLE);
            return false;
        }
        if (actual < 0) {
            recoveryChecks.putIfAbsent(key,0); // May be an in-flight native change. Never remove or discard its intent blindly.
            return false;
        }
        boolean verified = false;
        for (Intent old : entries) {
            if (old.route.bindKind == r.bindKind && old.route.targetDisplayId == actual && matchesDisplay(old.route,old.port)) verified = true;
        }
        if (!verified) { set(key,null); return false; } // Another owner / reused display: never call remove.
        if (!nativeInput.removePrepared(r)) {
            refusedRemoval.add(key); reason(key, PointerRouteReason.CLEANUP_REFUSED); return false;
        }
        set(key, null);
        return true;
    }

    void recover(Map<String, BoundMouse> live, Predicate<String> protectedDevice) {
        for (String key : new ArrayList<>(owned.keySet())) {
            List<Intent> entries = owned.get(key);
            if (entries == null || entries.isEmpty()) continue;
            BoundMouse method = entries.get(0).route;
            if (live.containsKey(method.descriptor) || live.containsKey(method.location)
                    || pending.containsKey(method.descriptor) || pending.containsKey(method.location)
                    || protectedDevice.test(method.descriptor)) continue;
            recoveryChecks.putIfAbsent(key,0);
            Integer actual = nativeInput.associatedOwner(method);
            if (actual == null) { reason(key, PointerRouteReason.READBACK_UNAVAILABLE); continue; }
            if (actual < 0) {
                // The native call may still be applied after our caller/daemon disappeared.
                // Keep the intent. Only a matching positive readback authorizes native removal.
                boolean present = false;
                for (Intent i : entries) if (matchesDisplay(i.route, i.port)) present = true;
                reason(key, present ? PointerRouteReason.READBACK_PENDING : PointerRouteReason.READBACK_EMPTY);
                continue;
            }
            boolean ours = false;
            for (Intent i : entries) if (actual == i.route.targetDisplayId && matchesDisplay(i.route, i.port)) ours = true;
            if (!ours) set(key,null);
            else if (!refusedRemoval.contains(key)) {
                if (nativeInput.removePrepared(method)) set(key,null);
                else { refusedRemoval.add(key); reason(key, PointerRouteReason.CLEANUP_REFUSED); }
            }
        }
    }

    private boolean matchesDisplay(BoundMouse r, int port) {
        String current = nativeInput.getDisplayUniqueId(r.targetDisplayId);
        int currentPort = nativeInput.getDisplayPhysicalPort(r.targetDisplayId);
        if ((current == null || current.isEmpty()) && currentPort < 0) return false;
        return r.displayUniqueId != null && !r.displayUniqueId.isEmpty() ? r.displayUniqueId.equals(current)
                : port >= 0 && port == currentPort;
    }

    private static String key(BoundMouse r) { return r.bindKind == 1 ? r.descriptor : r.location; }
    private static String value(String raw) { return raw == null ? "" : raw; }

    private boolean set(String key, List<Intent> entries) {
        if (!readable || journal == null) return false;
        List<Intent> prev = owned.get(key);
        if (entries == null || entries.isEmpty()) owned.remove(key); else owned.put(key, entries);
        try {
            int count = 0;
            for (List<Intent> i : owned.values()) count += i.size();
            if (count > LIMIT) throw new IOException("record limit");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(buf)) {
                out.writeInt(VERSION); out.writeUTF(boot); out.writeInt(count);
                for (List<Intent> list : owned.values()) for (Intent i : list) {
                    BoundMouse r = i.route;
                    out.writeUTF(value(r.descriptor)); out.writeUTF(value(r.location));
                    out.writeInt(r.bindKind); out.writeInt(r.targetDisplayId);
                    out.writeUTF(value(r.displayUniqueId)); out.writeInt(i.port);
                }
            }
            if (buf.size() > MAX_BYTES) throw new IOException("length");
            AtomicFiles.writeAtomic(journal, buf.toByteArray(), AtomicFiles.MODE_OWNER_RW);
            if (entries == null || entries.isEmpty()) { recoveryChecks.remove(key); lastReason.remove(key); refusedRemoval.remove(key); }
            return true;
        } catch (IOException | RuntimeException e) {
            if (prev == null) owned.remove(key); else owned.put(key, prev);
            return false;
        }
    }
}
