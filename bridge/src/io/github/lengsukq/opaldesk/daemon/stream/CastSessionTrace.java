package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.util.DaemonLogBuffer;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopHandoff;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.EnumSet;
import java.util.Locale;
import javax.net.ssl.SSLException;

/** Session-local observations, never peer data. Encoder output can precede renderer readiness. */
final class CastSessionTrace {
    enum Milestone { ENCODER_STARTED, DISPLAY_ATTACHED, DESKTOP_READY, FIRST_ENCODED_FRAME }

    enum Operation {
        AUTH_REPLY("auth_reply"), SETUP("setup"), READ("read"), DISPATCH("dispatch"), SEND("send");

        private final String label;
        Operation(String label) { this.label = label; }

        String failureCode(Throwable failure) {
            String kind;
            if (failure instanceof SocketTimeoutException) kind = "timeout";
            else if (failure instanceof OpalCastProtocol.ProtocolException) kind = "protocol_error";
            else if (failure instanceof EOFException) kind = "unexpected_eof";
            else if (failure instanceof SSLException) kind = "tls_error";
            else if (failure instanceof SocketException) kind = "socket_error";
            else if (failure instanceof IOException) kind = "io_error";
            else kind = "internal_error";
            return label + "_" + kind;
        }
    }

    private static final String OTHER_HOST_CLOSE = "host_close_other";
    private final int sid;
    private final int sink;
    private final String role;
    private final EnumSet<Milestone> reached = EnumSet.noneOf(Milestone.class);
    private long authFrameUs = -1;
    private volatile String closeReason;

    CastSessionTrace(int sid, int sink, String role) {
        this.sid = sid;
        this.sink = sink;
        this.role = safeRole(role);
    }

    private static String safeRole(String role) {
        if (role == null) return "unknown";
        switch (role) {
            case OpalCastProtocol.SESSION_ROLE_DESKTOP:
            case OpalCastProtocol.SESSION_ROLE_STANDALONE_APP:
            case OpalCastProtocol.SESSION_ROLE_COMPANION:
            case OpalCastProtocol.SESSION_ROLE_APP_CATALOG: return role;
            default: return "unknown";
        }
    }

    boolean isClosed() { return closeReason != null; }
    String closeReason() { return closeReason; }

    synchronized void authResultFlushed(long timestampUs) {
        if (isClosed() || authFrameUs != -1) return;
        authFrameUs = timestampUs;
        System.out.println("OPALDESK_CAST_AUTH_SENT sid=" + sid + " authFrameUs=" + authFrameUs);
    }

    synchronized void mark(Milestone milestone) {
        if (!isClosed()) reached.add(milestone);
    }

    String claimHandoffClose(DesktopHandoff handoff) {
        String code = handoff.outcome.closeCode();
        if (code.isEmpty()) throw new IllegalArgumentException("ready handoff is not a closure");
        String end = claimEnd(code, code);
        return end == null ? null : end + handoff.diagnosticFields();
    }

    String claimHostClose(String reason) {
        String code = hostCode(reason);
        return claimEnd(OTHER_HOST_CLOSE.equals(code) ? code : reason, code);
    }

    String claimFailure(Operation operation, Throwable failure) {
        String code = operation.failureCode(failure);
        return claimEnd(code, code);
    }

    // Only the first close snapshots the flags and publishes the reason before cleanup can wake a reader.
    private synchronized String claimEnd(String internalReason, String safeCode) {
        if (isClosed()) return null;
        closeReason = internalReason != null ? internalReason : "";
        boolean projection = OpalCastProtocol.SESSION_ROLE_DESKTOP.equals(role)
                || OpalCastProtocol.SESSION_ROLE_STANDALONE_APP.equals(role);
        String marker = projection ? DaemonLogBuffer.CAST_END_MARKER : "OPALDESK_CAST_AUX_END ";
        return marker + "sid=" + sid + " role=" + role + " sink=" + sink + " authFrameUs=" + authFrameUs
                + " encoderStarted=" + reached.contains(Milestone.ENCODER_STARTED)
                + " displayAttached=" + reached.contains(Milestone.DISPLAY_ATTACHED)
                + " desktopReady=" + reached.contains(Milestone.DESKTOP_READY)
                + " firstEncodedFrame=" + reached.contains(Milestone.FIRST_ENCODED_FRAME)
                + " reason=" + safeCode;
    }

    // Only exact, known Host decisions may be exported. Never sanitize by truncating arbitrary text.
    private static String hostCode(String reason) {
        if (reason == null) return OTHER_HOST_CLOSE;
        switch (reason) {
            case "peer_closed":
            case "server_stopped":
            case "reservation_lost":
            case "session_ended_unspecified":
            case "encoder_start_failed":
            case "virtual_display_failed":
            case "virtual_display_attachment_failed":
            case "desktop_launch_failed":
            case "desktop_session_busy":
            case "desktop_handoff_timeout":
            case "standalone_handoff_timeout":
            case "virtual_display_switch_failed":
            case "video_display_missing":
            case "video_encoder_failed":
            case "host_blackout_restore_failed":
            case "app_launch_failed":
            case "app_launched_on_wrong_display":
            case "app_package_missing":
            case "app_exited":
            case "user_requested":
            case "client_system_disconnect":
            case "helper_process_died":
            case "desktop_teardown":
            case OpalCastSessionPayloads.END_REASON_DEX_USER_EXIT: return reason;
            case "Outbound queue overflow (unresponsive peer)": return "send_queue_overflow";
            case "Sender interrupted": return "sender_interrupted";
            case "Replaced by new session": return "replaced_by_session";
            case "Daemon shutting down": return "server_stopped";
            case "TLS stream server disabled": return "listener_disabled";
            case "No active USB tethering interface":
            case "USB tethering disconnected": return "usb_tether_unavailable";
            case "Switched to USB tethering only mode": return "listener_scope_changed";
            case "Trusted client revoked": return "trust_revoked";
            default:
                for (RemoteSessionRegistry.Admission admission : RemoteSessionRegistry.Admission.values()) {
                    if (admission != RemoteSessionRegistry.Admission.ACCEPTED && admission.message.equals(reason)) {
                        return "admission_" + admission.name().toLowerCase(Locale.ROOT);
                    }
                }
                return OTHER_HOST_CLOSE;
        }
    }
}
