package io.github.lengsukq.opaldesk.daemon.input;

/** Stable cross-process reason codes for the status prefix/tail contract. */
public final class PointerRouteReason {
    public static final int UNKNOWN = 0;
    public static final int POINTER_ROUTED = 1;
    public static final int COMPOSITE_SHUNT_ACTIVE = 2;
    public static final int NO_EXTERNAL_TARGET = 3;
    public static final int COMPOSITE_SHUNT_UNSUPPORTED = 4;
    public static final int SYSTEM_REFUSED = 5;
    public static final int OCCUPIED_BY_OTHER_DISPLAY = 6;
    public static final int READBACK_UNAVAILABLE = 7;
    public static final int READBACK_EMPTY = 8;
    public static final int READBACK_PENDING = 9;
    public static final int CLEANUP_REFUSED = 10;

    private PointerRouteReason() {}

    public static String name(int code) {
        switch (code) {
            case POINTER_ROUTED: return "pointer_routed";
            case COMPOSITE_SHUNT_ACTIVE: return "composite_shunt_active";
            case NO_EXTERNAL_TARGET: return "no_external_target";
            case COMPOSITE_SHUNT_UNSUPPORTED: return "composite_shunt_unsupported";
            case SYSTEM_REFUSED: return "system_refused";
            case OCCUPIED_BY_OTHER_DISPLAY: return "occupied_by_other_display";
            case READBACK_UNAVAILABLE: return "readback_unavailable";
            case READBACK_EMPTY: return "readback_empty";
            case READBACK_PENDING: return "readback_pending";
            case CLEANUP_REFUSED: return "cleanup_refused";
            default: return "unknown";
        }
    }
}
