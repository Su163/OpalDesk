package io.github.lengsukq.opaldesk.daemon.platform;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WakeDeviceEvidenceTest {
    @Rule public TemporaryFolder inputRoot = new TemporaryFolder();

    private void sysfsNode(int id, String name, String keyMask) throws Exception {
        Path device = inputRoot.getRoot().toPath().resolve("event" + id + "/device");
        Files.createDirectories(device.resolve("capabilities"));
        Files.write(device.resolve("name"), name.getBytes(StandardCharsets.UTF_8));
        Files.write(device.resolve("capabilities/key"), keyMask.getBytes(StandardCharsets.UTF_8));
    }

    private static String node(int id, String name, String bus, String keys) {
        return "add device " + id + ": /dev/input/event" + id + "\n  bus: " + bus
                + "\n  vendor 014a\n  product 008f\n  name: \"" + name + "\"\n  events:\n    KEY (0001): " + keys + "\n";
    }

    @Test public void sysfsTouchCapabilitiesCannotReadmitAnExternalKernelNode() throws Exception {
        sysfsNode(10, "Panel A", "400 0 0 0 0 0");
        sysfsNode(7, "Panel B", "400 0 0 0 0 0");
        sysfsNode(3, "gpio-keys", "c000000000000 0");
        String dump = node(10, "Panel A", "0003", "") + node(7, "Panel B", "0018", "014a")
                + node(21, "unrelated", "0019", "0001");
        List<HostScreenWakeMonitor.DeviceSpec> result = HostScreenWakeMonitor.discoverWakeDevices(
                dump, inputRoot.getRoot(), 64, new WakeDeviceEvidence(), true);
        assertEquals(2, result.size());
        assertTrue(result.stream().anyMatch(d -> d.path.endsWith("event7") && d.isTouch));
        assertTrue(result.stream().anyMatch(d -> d.path.endsWith("event3") && d.isVolumeKey));
    }

    @Test public void partialKernelMetadataUsesFrameworkWithoutBlacklistingGenericBuiltInNames() {
        WakeDeviceEvidence evidence = new WakeDeviceEvidence();
        evidence.record("Generic Panel", true);
        evidence.record("PaNeL", false);
        evidence.record("panel", true);
        String dump = node(10, "Generic Panel", "0000", "014a") + node(7, "Panel", "001c", "014a");
        List<HostScreenWakeMonitor.DeviceSpec> result = HostScreenWakeMonitor.discoverWakeDevices(
                dump, inputRoot.getRoot(), 64, evidence, false);
        assertEquals(1, result.size());
        assertEquals("/dev/input/event7", result.get(0).path);
        assertFalse(evidence.isExternalOnly("panel"));
    }
}
