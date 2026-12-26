package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** One current external protocol session. Replaces the Moonlight-only active reference;
 * DesktopOwnership and RemoteSessionRegistry still own admission, not this registry. */
final class ProjectionSessions {
    interface HostScope { void refreshAudioScope(); }
    interface PhoneTrackpadScope extends HostScope {
        long phoneTrackpadToken(int displayId);
        boolean phoneTrackpadHasFocus(long token, int displayId);
        boolean injectPhoneTrackpad(long token, int displayId, long gestureToken,
                int action, float x, float y, float hScroll, float vScroll, int buttons, boolean focusAware, boolean sourceFocusLost);
    }
    static final class DesktopSnapshot {
        final ProjectionResources.Geometry geometry;
        final long phoneTrackpadToken;
        DesktopSnapshot(ProjectionResources.Geometry geometry, long phoneTrackpadToken) {
            this.geometry = geometry;
            this.phoneTrackpadToken = phoneTrackpadToken;
        }
    }
    private static final class Entry {
        final String owner;
        final ProjectionSession session;
        final HostScope scope;
        Entry(String owner, ProjectionSession session, HostScope scope) {
            this.owner = owner; this.session = session; this.scope = scope;
        }
    }
    private final AtomicReference<Entry> active=new AtomicReference<>();
    @FunctionalInterface interface Factory<L extends AutoCloseable,S extends ProjectionSession>{
        S create(L resources) throws Exception;
    }
    @FunctionalInterface interface Start<S extends ProjectionSession,R>{
        R open(S session) throws Exception;
    }
    /** Admission remains with the existing global resource reservation. Once a session is
     * constructed it owns drain/close, including a failed start. No protocol-specific launch logic. */
    <L extends AutoCloseable,S extends ProjectionSession,R> R launch(String owner,Supplier<L> reserve,
            Factory<L,S> factory,Start<S,R> start) throws Exception {
        if(owner==null||owner.isEmpty())throw new IllegalArgumentException("Projection owner required");
        if(active())return null;
        L resources=reserve.get();
        if(resources==null)return null;
        S session=null;
        try{
            session=factory.create(resources);
            if(session==null)throw new IllegalStateException("Projection session unavailable");
            Entry entry = new Entry(owner, session, resources instanceof HostScope ? (HostScope) resources : null);
            if (!active.compareAndSet(null, entry)) throw new IllegalStateException("Another projection session is active");
            R result = start.open(session);
            if (result == null || active.get() != entry) throw new IllegalStateException("Projection ended during start");
            return result;
        }catch(Exception|LinkageError failure){
            // Do not release a lease behind a session which is still draining its media.
            try{if(session!=null)session.close();else resources.close();}
            catch(Exception|LinkageError cleanup){if(cleanup!=failure)failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    boolean attach(String owner,ProjectionSession session){
        if(owner==null||owner.isEmpty()||session==null)throw new IllegalArgumentException("Projection session identity required");
        return active.compareAndSet(null,new Entry(owner,session,null));
    }
    boolean ended(String owner,ProjectionSession session){
        Entry e=active.get();return e!=null&&e.owner.equals(owner)&&e.session==session&&active.compareAndSet(e,null);
    }
    boolean active(){return active.get()!=null;}
    <T extends ProjectionSession> T get(String owner,Class<T> contract){
        Entry e=active.get();return e!=null&&e.owner.equals(owner)&&contract.isInstance(e.session)?contract.cast(e.session):null;
    }
    ProjectionResources.Geometry geometry(){Entry e=active.get();return e==null?null:e.session.projectionGeometry();}
    PhoneTrackpadScope phoneTrackpad(long token, int displayId) {
        Entry entry = active.get();
        if (entry == null || !entry.session.isPlaying() || token <= 0 || displayId <= 0
                || !(entry.scope instanceof PhoneTrackpadScope)) return null;
        var desktop = (PhoneTrackpadScope) entry.scope;
        return desktop.phoneTrackpadToken(displayId) == token && active.get() == entry ? desktop : null;
    }

    ProjectionDesktopResources phonePreviewResources(long token, int displayId) {
        var scope = phoneTrackpad(token, displayId);
        return scope instanceof ProjectionDesktopResources ? (ProjectionDesktopResources) scope : null;
    }

    boolean phoneTrackpadHasFocus(long token, int displayId) {
        var desktop = phoneTrackpad(token, displayId);
        return desktop != null && desktop.phoneTrackpadHasFocus(token, displayId);
    }

    boolean injectPhoneTrackpad(long token, int displayId, long gesture, int action,
            float x, float y, float hScroll, float vScroll, int buttons, boolean focusAware, boolean sourceFocusLost) {
        var desktop = phoneTrackpad(token, displayId);
        return desktop != null && desktop.injectPhoneTrackpad(token, displayId, gesture, action, x, y, hScroll, vScroll, buttons, focusAware, sourceFocusLost);
    }

    DesktopSnapshot snapshot() {
        Entry entry = active.get();
        if (entry == null) return null;
        var geometry = entry.session.projectionGeometry();
        if (geometry == null) return null;
        long token = entry.session.isPlaying() && entry.scope instanceof PhoneTrackpadScope
                ? ((PhoneTrackpadScope) entry.scope).phoneTrackpadToken(geometry.displayId) : 0L;
        return active.get() == entry ? new DesktopSnapshot(geometry, token) : null;
    }

    int displayId(){var g=geometry();return g==null?-1:g.displayId;}
    void refreshAudioScope() {
        Entry e = active.get();
        if (e != null && e.scope != null) e.scope.refreshAudioScope();
    }
    void syncAudioUids() {
        Entry e = active.get();
        if (e == null) return;
        if (e.scope != null) e.scope.refreshAudioScope();
        e.session.syncAudioUids();
    }
    boolean disconnect(long timeoutMillis) {
        return disconnect(active.get(), timeoutMillis);
    }
    boolean disconnectPhoneTrackpad(long token, int displayId, long timeoutMillis) {
        Entry entry = active.get();
        if (entry == null || phoneTrackpad(token, displayId) != entry.scope || !(entry.scope instanceof PhoneTrackpadScope)
                || active.get() != entry) return false;
        return disconnect(entry, timeoutMillis);
    }
    private boolean disconnect(Entry entry, long timeoutMillis) {
        if (entry == null) return true;
        try {
            entry.session.close();
            if (!entry.session.awaitDrained(timeoutMillis)) return false;
        } catch (RuntimeException | LinkageError failure) {
            // The owner can retry or deliver its own drain callback. Never free it on error.
            System.err.println("OPALDESK_PROJECTION_DRAIN_FAILED " + failure);
            return false;
        }
        active.compareAndSet(entry, null);
        return true;
    }
}
