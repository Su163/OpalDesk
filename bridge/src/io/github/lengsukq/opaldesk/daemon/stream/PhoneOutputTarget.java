package io.github.lengsukq.opaldesk.daemon.stream;

import android.graphics.Point;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.input.RemoteTouchSequence;
import io.github.lengsukq.opaldesk.daemon.platform.PhonePreviewLockPolicy;
import io.github.lengsukq.opaldesk.daemon.sink.PhoneOutputPreview;
import io.github.lengsukq.opaldesk.daemon.sink.PhonePreviewFallback;
import io.github.lengsukq.opaldesk.daemon.sink.PhysicalPhonePreview;
import io.github.lengsukq.opaldesk.daemon.sink.RemoteStreamSink;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** A phone-only view of the already admitted output. No display switch, negotiation or new stream. */
public final class PhoneOutputTarget {
    interface Touch {
        boolean send(long owner, MotionEvent event);
    }

    public final int width, height, rotation;
    private final BooleanSupplier valid, outputFocused;
    private final Function<Surface, PhoneOutputPreview> open;
    private final Touch touch;

    private PhoneOutputTarget(int width, int height, int rotation, BooleanSupplier valid,
            Function<Surface, PhoneOutputPreview> open, Touch touch, BooleanSupplier outputFocused) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        this.valid = valid;
        this.open = open;
        this.touch = touch;
        this.outputFocused = outputFocused;
    }

    public boolean isCurrent() {
        try { return valid.getAsBoolean(); }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    public boolean outputHasFocus() { return isCurrent() && outputFocused.getAsBoolean(); }

    public static final class Preview implements AutoCloseable {
        private final PhoneOutputPreview backend;
        private Preview(PhoneOutputPreview backend) { this.backend = backend; }
        public boolean isAlive() { return backend.isAlive(); }
        public boolean hasFrame() { return backend.hasFrame(); }
        @Override public void close() { backend.close(); }
    }

    public Preview open(Surface output) {
        if (!isCurrent() || output == null || !output.isValid()) return null;
        PhoneOutputPreview backend = open.apply(output);
        return backend == null ? null : new Preview(backend);
    }

    public boolean touch(long owner, MotionEvent event) {
        // CANCEL is deliberately permitted on the original captured input identity. It never
        // starts new input; all targets verify ownership and never retarget a stale contact.
        return event != null && (event.getActionMasked() == MotionEvent.ACTION_CANCEL || isCurrent())
                && touch.send(owner, event);
    }

    private static boolean unlocked(OpalCastCompositorBridge bridge) {
        try {
            return PhonePreviewLockPolicy.isUnlocked(bridge.services);
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    private static boolean sameDisplay(OpalCastCompositorBridge bridge, int id, String unique) {
        return id > 0 && unique != null && !unique.isEmpty()
                && unique.equals(bridge.services.getDisplayUniqueId(id));
    }

    private static boolean safeEncodedDisplay(OpalCastCompositorBridge bridge, int id) {
        Display d = bridge.services.displayManager.getDisplay(id);
        return d != null && (d.getFlags() & (Display.FLAG_SECURE | Display.FLAG_SUPPORTS_PROTECTED_BUFFERS)) == 0;
    }

    /** The daemon's secure-capture hint is always true even in rootless mode; it only requests
     * candidate VD flags. Use actual acquired live window display capabilities, never the hint.
     * Do not expose a composited desktop containing secure-capable source surfaces. */
    private static boolean safeCompositedWindows(OpalCastCompositorBridge bridge) {
        for (int id : bridge.compositor.liveWindowDisplayIds()) {
            if (!safeEncodedDisplay(bridge, id)) return false;
        }
        return true;
    }

    private static boolean nativeEligible(OpalCastCompositorBridge bridge, ActiveRemoteSession s) {
        return s != null && !s.closed && s.setupComplete && !s.isMirror() && !s.companion
                && s.displayId > 0 && s.sink != null && s.sink.isActive()
                && (s.standalone || (s.sessionId == bridge.desktopSessionId
                    && DesktopOwnership.INSTANCE.remoteDesktopRendererGeneration(s.sessionId, s.displayId) > 0));
    }

    private static ActiveRemoteSession soleStandalone(OpalCastCompositorBridge bridge) {
        if (!unlocked(bridge) || bridge.hasActiveDesktopSession()) return null;
        ActiveRemoteSession found = null;
        for (var session : bridge.sessions.values()) {
            if (!session.standalone || !nativeEligible(bridge, session)) continue;
            if (found != null) return null; // Never guess which app the user means.
            found = session;
        }
        return found;
    }

    public static final class StandaloneIdentity {
        public final int displayId;
        public final long token;
        private StandaloneIdentity(ActiveRemoteSession session) {
            displayId = session.displayId;
            token = -(long) session.sessionId;
        }
    }

    public static StandaloneIdentity discoverStandalone(OpalCastCompositorBridge bridge, String expectedPackage) {
        ActiveRemoteSession session = soleStandalone(bridge);
        return session != null && expectedPackage != null && !expectedPackage.isEmpty()
                && expectedPackage.equals(session.appPackage) ? new StandaloneIdentity(session) : null;
    }

    public static PhoneOutputTarget resolve(OpalCastCompositorBridge bridge, int displayId, long projectionToken) {
        if (displayId <= 0) return unavailable("source");
        if (!unlocked(bridge)) return unavailable("lock_or_secure_policy");
        if (projectionToken > 0) return projection(bridge, displayId, projectionToken);
        if (projectionToken < 0) {
            ActiveRemoteSession standalone = soleStandalone(bridge);
            return standalone != null && standalone.displayId == displayId
                    && -(long) standalone.sessionId == projectionToken ? nativeCast(bridge, standalone) : null;
        }
        for (var session : bridge.sessions.values()) {
            if (session.displayId != displayId) continue;
            if (!nativeEligible(bridge, session)) return unavailable("native_session_not_ready");
            if (session.standalone) return null; // Discovery token is mandatory for single-app preview.
            return nativeCast(bridge, session);
        }
        if (!bridge.hasAnyActiveSession()
                && DesktopOwnership.INSTANCE.activePhysicalRendererDisplayId() == displayId) {
            return physical(bridge, displayId);
        }
        return unavailable("no_admitted_output");
    }

    private static PhoneOutputTarget unavailable(String reason) {
        System.err.println("OPALDESK_PHONE_PREVIEW_TARGET_UNAVAILABLE reason=" + reason);
        return null;
    }

    private static PhoneOutputTarget nativeCast(OpalCastCompositorBridge bridge, ActiveRemoteSession s) {
        var geometry = s.readInputGeometry();
        RemoteStreamSink sink = s.sink;
        if (geometry == null || sink == null || geometry.displayId <= 0 || geometry.streamWidth < 2 || geometry.streamHeight < 2) return unavailable("native_geometry");
        Display source = bridge.services.displayManager.getDisplay(geometry.displayId);
        if (source == null) return null;
        int rotation = source.getRotation();
        long generation = s.standalone ? 0 : DesktopOwnership.INSTANCE.remoteDesktopRendererGeneration(s.sessionId, geometry.displayId);
        if (!s.standalone && generation <= 0) return unavailable("native_renderer");
        if (!sameDisplay(bridge, geometry.displayId, geometry.uniqueId)) return unavailable("display_identity");
        if (!safeEncodedDisplay(bridge, geometry.displayId) || (!s.standalone && !safeCompositedWindows(bridge)))
            return unavailable("secure_display");
        if (!displayGeometryMatches(bridge, geometry.displayId, geometry.targetWidth, geometry.targetHeight, rotation))
            return unavailable("display_geometry_mismatch");
        BooleanSupplier valid = () -> unlocked(bridge)
                && bridge.sessions.get(s.sessionId) == s && nativeEligible(bridge, s)
                && (s.standalone ? soleStandalone(bridge) == s
                    : DesktopOwnership.INSTANCE.remoteDesktopRendererGeneration(s.sessionId, geometry.displayId) == generation)
                && s.sink == sink && s.isInputGeometryCurrent(geometry)
                && displayGeometryMatches(bridge, geometry.displayId, geometry.targetWidth, geometry.targetHeight, rotation)
                && sameDisplay(bridge, geometry.displayId, geometry.uniqueId)
                && safeEncodedDisplay(bridge, geometry.displayId)
                && (s.standalone || safeCompositedWindows(bridge));
        return new PhoneOutputTarget(geometry.streamWidth, geometry.streamHeight, rotation, valid,
                surface -> PhonePreviewFallback.open(surface, geometry.displayId, geometry.streamWidth, geometry.streamHeight,
                        valid, () -> sink.startPhonePreview(surface, valid)),
                (owner, event) -> {
                    if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        bridge.inputAdapter.cancelPhonePreviewTouch(s, owner);
                        return true;
                    }
                    return bridge.inputAdapter.injectPhonePreviewTouch(s, owner, geometry, event);
                }, () -> isOutputFocused(bridge, geometry.displayId, !s.standalone));
    }

    private static PhoneOutputTarget projection(OpalCastCompositorBridge bridge, int id, long token) {
        var resource = bridge.projectionSessions.phonePreviewResources(token, id);
        if (resource == null) return null;
        RemoteStreamSink sink = resource.phonePreviewSink(token, id);
        if (sink == null) return null;
        int width = sink.getWidth(), height = sink.getHeight();
        long generation = DesktopOwnership.INSTANCE.projectionPreviewRendererGeneration(token, id);
        if (generation <= 0) return null;
        String unique = bridge.services.getDisplayUniqueId(id);
        Display source = bridge.services.displayManager.getDisplay(id);
        if (source == null) return null;
        int rotation = source.getRotation();
        BooleanSupplier valid = () -> unlocked(bridge)
                && displayGeometryMatches(bridge, id, width, height, rotation)
                && bridge.projectionSessions.phonePreviewResources(token, id) == resource
                && DesktopOwnership.INSTANCE.projectionPreviewRendererGeneration(token, id) == generation
                && resource.phonePreviewSink(token, id) == sink && sink.isActive()
                && width == sink.getWidth() && height == sink.getHeight()
                && sameDisplay(bridge, id, unique) && safeEncodedDisplay(bridge, id)
                && safeCompositedWindows(bridge);
        return new PhoneOutputTarget(width, height, rotation, valid,
                surface -> PhonePreviewFallback.open(surface, id, width, height, valid,
                        () -> sink.startPhonePreview(surface, valid)),
                (owner, event) -> resource.injectPhonePreview(token, id, owner, event),
                () -> isOutputFocused(bridge, id, true));
    }

    private static boolean displayGeometryMatches(OpalCastCompositorBridge bridge, int id, int width, int height, int rotation) {
        Display display = bridge.services.displayManager.getDisplay(id);
        if (display == null || display.getRotation() != rotation) return false;
        Point size = new Point();
        display.getRealSize(size);
        return size.x == width && size.y == height;
    }

    private static boolean isOutputFocused(OpalCastCompositorBridge bridge, int id, boolean workspace) {
        return PhoneOutputFocusPolicy.belongsToOutput(bridge.services.readFocusedRootDisplayId(), id, workspace,
                workspace ? bridge.compositor.liveWindowDisplayIds() : new int[0]);
    }

    private static PhoneOutputTarget physical(OpalCastCompositorBridge bridge, int id) {
        Display display = bridge.services.displayManager.getDisplay(id);
        if (display == null) return null;
        String unique = bridge.services.getDisplayUniqueId(id);
        Point size = new Point();
        display.getRealSize(size);
        int rotation = display.getRotation();
        long generation = DesktopOwnership.INSTANCE.physicalPreviewRendererGeneration(id);
        if (generation <= 0) return null;
        if (size.x < 2 || size.y < 2 || unique == null || unique.isEmpty()) return null;
        BooleanSupplier valid = () -> {
            if (!unlocked(bridge) || bridge.hasAnyActiveSession()
                    || DesktopOwnership.INSTANCE.physicalPreviewRendererGeneration(id) != generation
                    || !sameDisplay(bridge, id, unique) || !safeCompositedWindows(bridge)) return false;
            Display current = bridge.services.displayManager.getDisplay(id);
            if (current == null || current.getRotation() != rotation) return false;
            Point actual = new Point();
            current.getRealSize(actual);
            return size.equals(actual);
        };
        RemoteTouchSequence route = new RemoteTouchSequence();
        return new PhoneOutputTarget(size.x, size.y, rotation, valid,
                surface -> PhysicalPhonePreview.start(surface, id, size.x, size.y, valid),
                (owner, event) -> {
                    if (!sameDisplay(bridge, id, unique)) {
                        route.finish(bridge.inputRouter);
                        return false;
                    }
                    Boolean accepted = route.route(bridge.inputRouter, event, id, size.x, size.y, true);
                    if (accepted != null) return accepted;
                    return bridge.inputRouter.injectRawEventToDisplay(event, id, unique, size.x, size.y);
                }, () -> isOutputFocused(bridge, id, true));
    }
}
