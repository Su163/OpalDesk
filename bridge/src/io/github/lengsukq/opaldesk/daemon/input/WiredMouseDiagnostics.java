package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.input.MouseCrossing;

import java.util.function.Consumer;

/** Reads or records existing routing state; never binds or releases an input device. */
final class WiredMouseDiagnostics {
    private static final int DEVICE_SAMPLE_LIMIT = 6;
    private static final String PREFIX = "OPALDESK_DISPLAY_DIAG wired_mouse_";

    enum Owner { SYSTEM, LEGACY, CROSSING, NATIVE }
    enum Status { TARGET_PHONE, INPUT_MANAGER_UNAVAILABLE, DELEGATED_NATIVE, PHONE_PINNED,
        OUTER_TARGET_UNAVAILABLE, RECORDED_BINDING, NO_RECORDED_BINDING, UNAVAILABLE }

    private final Consumer<String> log;
    private String lastTarget = "";
    private String lastCrossing = "";

    WiredMouseDiagnostics(Consumer<String> log) { this.log = log; }

    void target(ExternalMouseRouter router, int external, int mode, int recordedCount) {
        Status status;
        try {
            status = classify(mode, router.synthesizer.isReady(), router.globalRoutingActive.getAsBoolean(),
                    router.localDesktopPinned || router.remoteDesktopActive, router.activeExternalDisplayId, recordedCount);
        } catch (RuntimeException unavailable) {
            status = Status.UNAVAILABLE;
        }
        target(external, mode, recordedCount, status);
    }

    static Status classify(int mode, boolean ready, boolean global, boolean pinned, int activeTarget, int recordedCount) {
        if (mode == InputContract.MOUSE_TARGET_LOCAL) return Status.TARGET_PHONE;
        if (!ready) return Status.INPUT_MANAGER_UNAVAILABLE;
        if (global) return Status.DELEGATED_NATIVE;
        if (pinned) return Status.PHONE_PINNED;
        if (activeTarget <= 0) return Status.OUTER_TARGET_UNAVAILABLE;
        return recordedCount > 0 ? Status.RECORDED_BINDING : Status.NO_RECORDED_BINDING;
    }

    void target(int external, int mode, int recordedCount, Status status) {
        String next = "external=" + external + " mode=" + mode + " recordedCount=" + recordedCount + " state=" + status;
        if (next.equals(lastTarget)) return;
        lastTarget = next;
        log.accept(PREFIX + "target " + next);
    }

    void crossing(int external, int id, int source, int target) {
        String outcome = source == MouseCrossing.CLEAR ? "clear_requested" :
                target < 0 ? "refused" : source == MouseCrossing.VERIFY ? "verified" : "submitted";
        String next = "external=" + external + " deviceId=" + id + " source=" + source
                + " resultDisplay=" + target + " outcome=" + outcome;
        if (next.equals(lastCrossing)) return;
        lastCrossing = next;
        log.accept(PREFIX + "cross " + next);
    }

    /** User-requested readback only, not part of motion or status polling. */
    void snapshot(ExternalMouseRouter router) {
        StringBuilder report = new StringBuilder(PREFIX).append("snapshot external=").append(router.observedExternalDisplayId)
                .append(" selectedTarget=").append(router.activeExternalDisplayId)
                .append(" mode=").append(router.getEffectiveMouseTargetMode())
                .append(" routeReason=").append(router.getMouseRouteReason())
                .append(" localPinned=").append(router.localDesktopPinned)
                .append(" remote=").append(router.remoteDesktopActive);
        try {
            report.append(" globalOwner=").append(router.globalRoutingActive.getAsBoolean())
                    .append(" descriptorApi=").append(router.synthesizer.supportsDescriptorAssociation());
            appendDevices(report, router);
        } catch (RuntimeException unavailable) {
            report.append(" deviceReadback=failed");
        }
        log.accept(report.toString());
    }

    void unbound(int recorded, int submitted) {
        log.accept(PREFIX + "unbind recorded=" + recorded + " submitted=" + submitted
                + " notSubmitted=" + (recorded - submitted) + " cursorDisplay=unverified");
    }

    /** One bounded readback on a physical desktop exit, never a motion poll or a routing decision. */
    void afterExit(ExternalMouseEventSynthesizer source, int previousDisplay, String reason, boolean restoreFocus) {
        StringBuilder line = new StringBuilder(PREFIX).append("exit reason=").append(reason)
                .append(" previousExternal=").append(previousDisplay)
                .append(" focusRestoreRequested=").append(restoreFocus);
        try {
            if (source.isReady()) {
                int pointers = 0;
                for (InputDevice device : source.readPhysicalInputDevices()) {
                    if (!ExternalMouseEventSynthesizer.isPointer(device)) continue;
                    if (++pointers > DEVICE_SAMPLE_LIMIT) continue;
                    Integer association = BetaPeripheralRouter.associatedDisplay(device);
                    line.append(" [id=").append(device.getId()).append(" associatedDisplay=")
                            .append(association == null ? "unknown" : association.toString()).append(']');
                }
                line.append(" pointers=").append(pointers);
            } else {
                line.append(" deviceReadback=unavailable");
            }
        } catch (RuntimeException unavailable) {
            line.append(" deviceReadback=failed");
        }
        log.accept(line.append(" cursorDisplay=unverified").toString());
    }

    private static void appendDevices(StringBuilder report, ExternalMouseRouter router) {
        int deviceCount = 0;
        for (InputDevice device : router.synthesizer.readPhysicalInputDevices()) {
            if (deviceCount++ >= DEVICE_SAMPLE_LIMIT) continue;
            int sources = device.getSources();
            String descriptor = device.getDescriptor();
            String location = ExternalMouseEventSynthesizer.extractInputLocation(device);
            String key = descriptor == null || descriptor.isEmpty() ? location : descriptor;
            ExternalMouseEventSynthesizer.BoundMouse bound = router.boundByKey.get(key);
            Owner owner = owner(router, device.getId(), descriptor, bound);
            report.append(deviceFields(device.getId(), sources, device.getKeyboardType(),
                    ExternalMouseEventSynthesizer.isPointer(device), location != null && !location.isEmpty(),
                    BetaPeripheralRouter.associatedDisplay(device), bound != null ? bound.targetDisplayId : -1, owner));
        }
        report.append(" devices=").append(deviceCount);
    }

    private static Owner owner(ExternalMouseRouter router, int id, String descriptor,
            ExternalMouseEventSynthesizer.BoundMouse bound) {
        if (router.protectedDescriptor.test(descriptor)) return Owner.NATIVE;
        if (bound == null) return Owner.SYSTEM;
        return router.crossing.owns(id, descriptor) ? Owner.CROSSING : Owner.LEGACY;
    }

    static String deviceFields(int id, int sources, int keyboard, boolean pointer, boolean locationAvailable,
            Integer associatedDisplay, int recordedTarget, Owner owner) {
        return " [id=" + id + " src=0x" + Integer.toHexString(sources) + " kbd=" + keyboard
                + " pointer=" + pointer + " portKey=" + locationAvailable
                + " associated=" + (associatedDisplay == null ? "?" : associatedDisplay)
                + " recordedTarget=" + recordedTarget + " owner=" + owner + "]";
    }
}
