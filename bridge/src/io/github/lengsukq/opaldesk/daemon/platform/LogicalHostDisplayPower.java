package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;
import java.lang.reflect.Method;

/** State-based display requests avoid a SurfaceFlinger token. Older boolean APIs lack reset. */
final class LogicalHostDisplayPower {
    enum Outcome { UNAVAILABLE, REQUESTED, ALREADY_ON, REJECTED }

    private LogicalHostDisplayPower() {}

    static Outcome request(Object displayManager, boolean restore, Runnable beforeRequest) {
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

        // STATE_UNKNOWN resets the forced-off state to the power policy's current state.
        int state = restore ? Display.STATE_UNKNOWN : Display.STATE_OFF;
        beforeRequest.run();
        try {
            Object result = request.invoke(displayManager, displayId, state);
            boolean accepted = Boolean.TRUE.equals(result);
            System.out.println("OPALDESK_HOST_DISPLAY_POWER_DISPATCH backend=display_manager"
                    + " restore=" + restore + " requestAccepted=" + accepted);
            if (accepted) return Outcome.REQUESTED;
            // AOSP returns false for a no-op reset. Only an actually committed On
            // state can release recovery; never read back the result of an off request.
            if (restore && Boolean.FALSE.equals(result) && isCommittedOn(getInfo.invoke(displayManager, displayId))) {
                System.out.println("OPALDESK_HOST_DISPLAY_POWER_ALREADY_ON backend=display_manager");
                return Outcome.ALREADY_ON;
            }
            return Outcome.REJECTED;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            System.err.println("OPALDESK_HOST_DISPLAY_POWER_REJECTED stage=dispatch cause="
                    + AndroidServices.unwrapMessage(failure));
            return Outcome.REJECTED;
        }
    }

    private static boolean isInternalDefault(Object info, int displayType) {
        return displayType == ConnectedDisplayEnablerPolicy.TYPE_INTERNAL
                && DisplayInfoReader.readIntFieldQuietly(info, "displayId", Display.INVALID_DISPLAY)
                == Display.DEFAULT_DISPLAY;
    }

    private static boolean isCommittedOn(Object info) {
        if (info == null) return false;
        int type = DisplayInfoReader.readIntFieldQuietly(info, "type", ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN);
        return isInternalDefault(info, type)
                && DisplayInfoReader.readIntFieldQuietly(info, "state", Display.STATE_UNKNOWN) == Display.STATE_ON
                && DisplayInfoReader.readIntFieldQuietly(info, "committedState", Display.STATE_UNKNOWN) == Display.STATE_ON;
    }
}
