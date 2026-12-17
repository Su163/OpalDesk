package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadGateway;
import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import java.util.function.LongSupplier;

/** Version negotiation and unforgeable peer identity at the already-authenticated frame boundary. */
final class CastVirtualGamepad {
    private CastVirtualGamepad() {}

    static int negotiate(ClientSession session, int flags, byte[] payload) {
        if (flags != VirtualGamepadGateway.PING_CAPABILITY || payload == null || payload.length != Long.BYTES
                || !eligible(session) || !VirtualGamepadGateway.INSTANCE.available()) return 0;
        session.gamepadV1 = true;
        return VirtualGamepadGateway.PING_CAPABILITY;
    }

    static void dispatch(ClientSession session, int type, byte[] payload, LongSupplier timestampUs) {
        if (!session.gamepadV1 || !eligible(session) || payload == null) return;
        VirtualGamepadGateway router = VirtualGamepadGateway.INSTANCE;
        if (type == OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE) {
            router.report(session.sessionId, session.clientId, payload);
            return;
        }
        if (payload.length != 2 || payload[0] != VirtualGamepadGateway.VERSION) return;
        if (payload[1] == 2) {
            router.disconnect(session.sessionId);
            return;
        }
        if (payload[1] != 1) return;
        router.request(new VirtualGamepadGateway.Peer() {
            @Override public int sessionId() { return session.sessionId; }
            @Override public String authenticatedId() { return session.clientId; }
            @Override public String label() { return session.clientName; }
            @Override public boolean current() { return eligible(session) && session.gamepadV1; }
            @Override public void status(int status, int slot) {
                if (current()) session.enqueue(OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_CONTROL, 0, timestampUs.getAsLong(),
                        new byte[]{VirtualGamepadGateway.VERSION, (byte)status, (byte)slot});
            }
        });
    }

    static void disconnected(ClientSession session) {
        if (session.gamepadV1) VirtualGamepadGateway.INSTANCE.disconnect(session.sessionId);
    }

    private static boolean eligible(ClientSession session) {
        return session != null && !session.isClosed() && peerEligible(
                session.sessionRole, session.permanentTrust, session.sinkType, session.clientId);
    }

    static boolean peerEligible(String role, boolean permanentTrust, int sink, String acceptedIdentity) {
        if (!DisplaySink.isTlsNetworkSink(sink) || !permanentTrust
                || acceptedIdentity == null || acceptedIdentity.isEmpty()) return false;
        return OpalCastProtocol.SESSION_ROLE_COMPANION.equals(role)
                || OpalCastProtocol.SESSION_ROLE_DESKTOP.equals(role);
    }
}
