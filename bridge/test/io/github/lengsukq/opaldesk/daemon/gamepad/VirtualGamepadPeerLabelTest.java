package io.github.lengsukq.opaldesk.daemon.gamepad;

import org.junit.Test;
import static org.junit.Assert.*;

public class VirtualGamepadPeerLabelTest {
    @Test public void spoofNamesStillShowDifferentFingerprintsAndIdentityNeverLeaks() {
        String alice = VirtualGamepadPeerLabel.display("Living Room", "authenticated-device-a");
        String copier = VirtualGamepadPeerLabel.display("Living Room", "authenticated-device-b");
        assertNotEquals(alice, copier);
        assertFalse(alice.contains("authenticated-device-a"));
        assertTrue(alice.matches("Living Room \\[ID [0-9a-f]{12}\\]"));
        assertEquals(alice.substring(alice.indexOf('[')),
                VirtualGamepadPeerLabel.display("Renamed", "authenticated-device-a").substring("Renamed ".length()));
    }

    @Test public void stripsBidiAndControlReplacesLineBreaksAndHandlesMulticodepointNames() {
        String display = VirtualGamepadPeerLabel.display("  客厅\r\n\u202e\u2066\u001b\u0085电视\u2028🎮  ", "abc");
        assertEquals("客厅 电视 🎮 [ID ba7816bf8f01]", display);
        assertEquals("Cast [ID ba7816bf8f01]", VirtualGamepadPeerLabel.display("\u2066\u001b\r\n", "abc"));
        String longLabel = VirtualGamepadPeerLabel.display("🎮".repeat(65), "abc");
        assertTrue(longLabel.startsWith("🎮".repeat(60) + " [ID "));
    }
}
