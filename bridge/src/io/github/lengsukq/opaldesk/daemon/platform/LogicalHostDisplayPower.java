package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;
import java.lang.reflect.Method;

/** State-based display requests avoid a SurfaceFlinger token. Older boolean APIs lack reset. */
final class LogicalHostDisplayPower {
    enum Outcome { UNAVAILABLE, REQUESTED, ALREADY_ON, REJECTED }

    enum BroadcastReconciliation { OFF_OBSERVED, NOT_COMMITTED_ON, NO_OFF_OBSERVATION, RESET_REJECTED, RECONCILED }

    static final class Snapshot {
        final int state;
        final int committedState;
        final boolean verifiedInternal;

        Snapshot(int state, int committedState, boolean verifiedInternal) {
            this.state = state;
            this.committedState = committedState;
            this.verifiedInternal = verifiedInternal;
        }

        boolean committed(int expected) {
            return verifiedInternal && state == expected && committedState == expected;
        }

        String describe() {
            return verifiedInternal ? "state=" + state + " committedState=" + committedState : "unavailable";
        }
    }

    private LogicalHostDisplayPower() {}

    static Outcome request(Object displayManager, boolean restore, Runnable beforeRequest) {
        return request(displayManager, restore, beforeRequest, false);
    }

    private static Outcome request(Object displayManager, boolean restore, Runnable beforeRequest,
            boolean requireCommittedOn) {
        if (displayManager == null) return Outcome.UNAVAILABLE;
        Class<?> type = displayManager.getClass();
        Method request = AndroidServices.findMethodOrNull(type, "requestDisplayPower", int.class, int.class);
        Method getInfo = AndroidServices.findMethodOrNull(type, "getDisplayInfo", int.class);
        if (request == null || getInfo == null) return Outcome.UNAVAILABLE;

        int displayId = Display.DEFAULT_DISPLAY;
        Object info;
        try {
            info = getInfo.invoke(displayManager, displayId);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            System.err.println("OPALDESK_HOST_DISPLAY_POWER_UNAVAILABLE stage=display_info cause="
                    + AndroidServices.unwrapMessage(failure));
            return Outcome.UNAVAILABLE;
        }
        if (info == null) return Outcome.UNAVAILABLE;
        int displayType = DisplayInfoReader.readIntFieldQuietly(
                info, "type", ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN);
        if (displayType == ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN) return Outcome.UNAVAILABLE;
        if (!isInternalDefault(info, displayType)) {
            System.err.println("OPALDESK_HOST_DISPLAY_POWER_REJECTED stage=target reason=not_internal_default");
            return Outcome.REJECTED;
        }

        // A broadcast may only release a logical override that is already visibly ON.
        // Recheck immediately before the reset; no active wake command follows reconciliation.
        if (requireCommittedOn && !isCommittedOn(info)) return Outcome.REJECTED;

        // STATE_UNKNOWN resets the forced-off state to the power policy's current state.
        int state = restore ? Display.STATE_UNKNOWN : Display.STATE_OFF;
        String preState = describe(info);
        beforeRequest.run();
        try {
            Object result = request.invoke(displayManager, displayId, state);
            boolean accepted = Boolean.TRUE.equals(result);
            System.out.println("OPALDESK_HOST_DISPLAY_POWER_DISPATCH backend=display_manager"
                    + " restore=" + restore + " requestAccepted=" + accepted + " pre=" + preState);
            if (accepted) return Outcome.REQUESTED;
            // AOSP returns false for a no-op reset. Only an actually committed On
            // state can release recovery; diagnostics never determine off acceptance.
            if (restore && Boolean.FALSE.equals(result)) {
                Object after = getInfo.invoke(displayManager, displayId);
                System.out.println("OPALDESK_HOST_DISPLAY_STATE phase=false_reset_post " + describe(after));
                if (isCommittedOn(after)) {
                    System.out.println("OPALDESK_HOST_DISPLAY_POWER_ALREADY_ON backend=display_manager");
                    return Outcome.ALREADY_ON;
                }
            }
            return Outcome.REJECTED;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            System.err.println("OPALDESK_HOST_DISPLAY_POWER_REJECTED stage=dispatch cause="
                    + AndroidServices.unwrapMessage(failure));
            return Outcome.REJECTED;
        }
    }

    /** Coarse logical display state only: never reads identifiers or assumes panel power. */
    static String observe(Object displayManager) {
        return readSnapshot(displayManager).describe();
    }

    static Snapshot readSnapshot(Object displayManager) {
        if (displayManager != null) {
            Method getInfo = AndroidServices.findMethodOrNull(displayManager.getClass(), "getDisplayInfo", int.class);
            if (getInfo != null) {
                try {
                    return snapshot(getInfo.invoke(displayManager, Display.DEFAULT_DISPLAY));
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // An unavailable or ambiguous display is not evidence of a physical wake.
                }
            }
        }
        return snapshot(null);
    }

    static BroadcastReconciliation reconcileBroadcast(Object displayManager, Snapshot current,
            boolean offPreviouslyObserved) {
        if (current.committed(Display.STATE_OFF)) return BroadcastReconciliation.OFF_OBSERVED;
        if (!current.committed(Display.STATE_ON)) return BroadcastReconciliation.NOT_COMMITTED_ON;
        if (!offPreviouslyObserved) return BroadcastReconciliation.NO_OFF_OBSERVATION;
        Outcome reset = request(displayManager, true, () -> {}, true);
        return reset == Outcome.REQUESTED || reset == Outcome.ALREADY_ON
                ? BroadcastReconciliation.RECONCILED : BroadcastReconciliation.RESET_REJECTED;
    }

    private static Snapshot snapshot(Object info) {
        if (info == null || !isInternalDefault(info, DisplayInfoReader.readIntFieldQuietly(
                info, "type", ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN))) {
            return new Snapshot(Display.STATE_UNKNOWN, Display.STATE_UNKNOWN, false);
        }
        return new Snapshot(DisplayInfoReader.readIntFieldQuietly(info, "state", Display.STATE_UNKNOWN),
                DisplayInfoReader.readIntFieldQuietly(info, "committedState", Display.STATE_UNKNOWN), true);
    }

    private static String describe(Object info) {
        return snapshot(info).describe();
    }

    private static boolean isInternalDefault(Object info, int displayType) {
        return displayType == ConnectedDisplayEnablerPolicy.TYPE_INTERNAL
                && DisplayInfoReader.readIntFieldQuietly(info, "displayId", Display.INVALID_DISPLAY)
                == Display.DEFAULT_DISPLAY;
    }

    private static boolean isCommittedOn(Object info) {
        return snapshot(info).committed(Display.STATE_ON);
    }
}
