package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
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
}
