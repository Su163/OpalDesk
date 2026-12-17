package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadGateway;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadReport;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadSession;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class CastVirtualGamepadTrustTest {
    @Test public void capabilityRequiresPermanentAuthenticatedTlsPeerInAnExplicitRole() {
        assertTrue(CastVirtualGamepad.peerEligible("companion", true, DisplaySink.SINK_REMOTE_WIFI, "trusted"));
        assertTrue(CastVirtualGamepad.peerEligible("desktop", true, DisplaySink.SINK_REMOTE_USB_TETHER, "trusted"));
        assertFalse(CastVirtualGamepad.peerEligible("companion", true, DisplaySink.SINK_REMOTE_USB, "trusted"));
        assertFalse(CastVirtualGamepad.peerEligible("desktop", true, DisplaySink.SINK_REMOTE_WIFI_ADB, "trusted"));
        assertFalse(CastVirtualGamepad.peerEligible("companion", false, DisplaySink.SINK_REMOTE_WIFI, "trusted"));
        assertFalse(CastVirtualGamepad.peerEligible("companion", true, DisplaySink.SINK_REMOTE_WIFI, ""));
        assertFalse(CastVirtualGamepad.peerEligible("standalone_app", true, DisplaySink.SINK_REMOTE_WIFI, "trusted"));
    }

    @Test public void companionHasNoSideEffectOnExistingMouseOrKeyboardPaths() {
        assertTrue(RemoteUplinkFrameDispatcher.permits("companion", OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_CONTROL));
        assertTrue(RemoteUplinkFrameDispatcher.permits("companion", OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE));
        assertFalse(RemoteUplinkFrameDispatcher.permits("companion", OpalCastProtocol.TYPE_INPUT_KEY));
        assertFalse(RemoteUplinkFrameDispatcher.permits("companion", OpalCastProtocol.TYPE_INPUT_MOUSE));
        assertFalse(RemoteUplinkFrameDispatcher.permits("app_catalog", OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE));
        assertFalse(RemoteUplinkFrameDispatcher.permits("standalone_app", OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE));
        assertTrue(RemoteUplinkFrameDispatcher.permits("desktop", OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE));
    }

    @Test public void approvedTrustedConnectionsDeliverIndependentFullStates() {
        var gateway = VirtualGamepadGateway.INSTANCE;
        var target = new VirtualGamepadSession.Target(1, 2, 3, "game", 4);
        Map<Integer, Recorder> devices = new HashMap<>();
        gateway.install(new VirtualGamepadSession(new VirtualGamepadSession.Backend() {
            @Override public boolean targetStillCurrent(VirtualGamepadSession.Target candidate) {
                return candidate == target;
            }
            @Override public VirtualGamepadSession.Device open(VirtualGamepadSession.Target candidate, int slot) {
                assertSame(target, candidate);
                var recorder = new Recorder();
                devices.put(slot, recorder);
                return recorder;
            }
        }, () -> 100), () -> 100);
        assertTrue(gateway.begin(target, 5));
        var desktop = peer(7, "desktop", "A", true);
        var companion = peer(8, "companion", "B", true);
        var unpaired = peer(9, "companion", "C", false);
        try {
            byte[] challenge = new byte[Long.BYTES];
            assertEquals(0x10, CastVirtualGamepad.negotiate(desktop, 0x10, challenge));
            assertEquals(0x10, CastVirtualGamepad.negotiate(companion, 0x10, challenge));
            assertEquals(0, CastVirtualGamepad.negotiate(unpaired, 0x10, challenge));
            for (var peer : new ClientSession[] {desktop, companion, unpaired}) {
                CastVirtualGamepad.dispatch(peer, OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_CONTROL, new byte[]{1, 1}, () -> 100);
                report(peer, 1, 0);
            }
            assertTrue(devices.isEmpty());
            assertEquals(0, gateway.approve(4, 5, unpaired.sessionId));
            assertEquals(1, gateway.approve(4, 5, desktop.sessionId));
            assertEquals(2, gateway.approve(4, 5, companion.sessionId));
            var first = devices.get(1);
            var second = devices.get(2);
            assertNotSame(first, second);
            report(companion, 1, 2); // A fresh device will not accept a held control.
            assertEquals(0, second.buttons);
            report(desktop, 1, 0);
            report(companion, 1, 0);
            report(desktop, 2, 1);
            report(companion, 2, 2);
            assertEquals(1, first.buttons);
            assertEquals(2, second.buttons);
            CastVirtualGamepad.disconnected(desktop);
            assertTrue(first.closed);
            assertFalse(second.closed);
            report(companion, 3, 4);
            assertEquals(4, second.buttons);
        } finally {
            assertTrue(gateway.end(4, 5));
            desktop.close("test");
            companion.close("test");
            unpaired.close("test");
        }
        assertTrue(devices.get(2).closed);
    }

    private static ClientSession peer(int id, String role, String identity, boolean trusted) {
        return new ClientSession(id, DisplaySink.SINK_REMOTE_WIFI, false, trusted, role, "", identity,
                "same display name", () -> {}, new ByteArrayOutputStream(), null);
    }

    private static void report(ClientSession session, int seq, int buttons) {
        byte[] report = ByteBuffer.allocate(VirtualGamepadReport.SIZE).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(seq).putShort((short) buttons).array();
        CastVirtualGamepad.dispatch(session, OpalCastProtocol.TYPE_VIRTUAL_GAMEPAD_STATE, report, () -> 100);
    }

    private static final class Recorder implements VirtualGamepadSession.Device {
        int buttons;
        boolean closed;
        @Override public boolean isBound() { return !closed; }
        @Override public boolean submit(VirtualGamepadReport report) { buttons = report.buttons; return true; }
        @Override public void close() { closed = true; buttons = 0; }
    }
}
