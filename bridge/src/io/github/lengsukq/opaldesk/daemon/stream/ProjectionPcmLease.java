package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.audio.AudioCaptureControl;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources.RoutedPcmCapture;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** A lease is bounded both by the admission policy and the current host grant.
 * Permission checks and UID selection occur on start / window changes, never per sample. */
final class ProjectionPcmLease implements RoutedPcmCapture {
    private final AudioCaptureControl delegate;
    private final BooleanSupplier deviceAudioAllowed;
    private final Supplier<? extends Collection<Integer>> allowedUids;
    private final BooleanSupplier downlinkAllowed;
    // Suspended is playback intent, never a claim that a capture or Android audio route is active.
    private boolean revoked, started, suspended, fullDevice;
    private boolean firstStart = true, beganWithoutDownlink;
    private Collection<Integer> requested = List.of();

    ProjectionPcmLease(AudioCaptureControl delegate, BooleanSupplier deviceAudioAllowed,
                       Supplier<? extends Collection<Integer>> allowedUids) {
        this(delegate, deviceAudioAllowed, allowedUids, () -> true);
    }

    ProjectionPcmLease(AudioCaptureControl delegate, BooleanSupplier deviceAudioAllowed,
                       Supplier<? extends Collection<Integer>> allowedUids, BooleanSupplier downlinkAllowed) {
        this.downlinkAllowed = Objects.requireNonNull(downlinkAllowed);
        this.delegate = Objects.requireNonNull(delegate);
        this.deviceAudioAllowed = Objects.requireNonNull(deviceAudioAllowed);
        this.allowedUids = Objects.requireNonNull(allowedUids);
    }

    private Collection<Integer> permitted() {
        // AudioStreamCapturer normalizes an empty split set to its silent placeholder UID.
        var result = new HashSet<>(allowedUids.get());
        if (!fullDevice) result.retainAll(requested);
        return result;
    }

    @Override public boolean startGranted() { return start(false, null); }

    @Override public synchronized boolean start(boolean split, Collection<Integer> uids) {
        if (revoked) return false;
        try {
            boolean forward = downlinkAllowed.getAsBoolean();
            // ICCOA fixes audio capability during its initial media acknowledgement. A session
            // starting video-only must reconnect before it can negotiate an audio channel.
            if (firstStart) {
                firstStart = false;
                beganWithoutDownlink = !forward;
            }
            if (beganWithoutDownlink) return false;
            fullDevice = !split;
            requested = split && uids != null ? List.copyOf(uids) : List.of();
            if (!forward) {
                suspendDownlink();
                return false;
            }
            suspended = false;
            boolean restrict = split || !deviceAudioAllowed.getAsBoolean();
            started = delegate.start(restrict, restrict ? permitted() : null);
            if (!started || (restrict && !delegate.isSplitPolicyActive())) stop();
            return started;
        } catch (RuntimeException failure) {
            stop();
            return false;
        }
    }

    @Override public synchronized boolean isActive() { return !revoked && delegate.isActive(); }
    @Override public synchronized boolean isSplitPolicyActive() { return !revoked && delegate.isSplitPolicyActive(); }

    @Override public synchronized void updateTargetUids(Collection<Integer> uids) {
        if (revoked || (!started && !suspended)) return;
        try {
            fullDevice = false;
            requested = uids == null ? List.of() : List.copyOf(uids);
            refreshScope();
        } catch (RuntimeException failure) { stop(); }
    }

    synchronized void refreshScope() {
        if (revoked || (!started && !suspended)) return;
        try {
            if (!downlinkAllowed.getAsBoolean()) {
                suspendDownlink();
                return;
            }
            if (suspended) {
                start(!fullDevice, requested);
                return;
            }
            if (fullDevice && deviceAudioAllowed.getAsBoolean()) {
                // Only a full-device request admitted with that authority may resume it
                // after the user explicitly switches back from split mode.
                if (delegate.isSplitPolicyActive() && !delegate.start(false, null)) stop();
                return;
            }
            var allowed = permitted();
            if (delegate.isSplitPolicyActive()) delegate.updateTargetUids(allowed);
            else if (!delegate.start(true, allowed)) { stop(); return; }
            if (!delegate.isSplitPolicyActive()) stop();
        } catch (RuntimeException failure) { stop(); }
    }

    private void suspendDownlink() {
        if (started) delegate.stop();
        started = false;
        suspended = true;
    }

    @Override public synchronized void stop() {
        if (revoked) return;
        started = suspended = fullDevice = false;
        requested = List.of();
        delegate.stop();
    }

    synchronized void revoke() {
        if (revoked) return;
        revoked = true;
        started = suspended = false;
        requested = List.of();
        delegate.stop();
    }
}
