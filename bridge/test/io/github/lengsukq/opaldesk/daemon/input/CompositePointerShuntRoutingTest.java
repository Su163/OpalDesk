package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class CompositePointerShuntRoutingTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static final class Native extends ExternalMouseEventSynthesizer {
        final Map<String, Integer> owners = new HashMap<>();

        Native() { super(null); }
        @Override boolean isReady() { return true; }
        @Override String bootSession() { return "count:1"; }
        @Override String getDisplayUniqueId(int id) { return "local:" + id; }
        @Override int getDisplayPhysicalPort(int id) { return id > 0 ? id : -1; }
        @Override int getDisplayImePolicy(int id) { return -1; }
        @Override boolean setDisplayImePolicy(int id, int policy) { return false; }
        @Override Integer associatedOwner(BoundMouse route) { return owners.getOrDefault(route.descriptor, -1); }
        @Override int nextKind(String d, String l, String u, int p, int after) { return after < 1 ? 1 : 0; }
        @Override PointerAssociationMethod.Result bindPrepared(BoundMouse route, int port) {
            owners.put(route.descriptor, route.targetDisplayId);
            return PointerAssociationMethod.Result.APPLIED;
        }
        @Override boolean removePrepared(BoundMouse route) {
            owners.remove(route.descriptor);
            return true;
        }
        @Override CandidateScanResult scanCandidateDevices() {
            CandidateDevice combo = new CandidateDevice("combo", "combo", "usb:1",
                    InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_JOYSTICK | InputDevice.SOURCE_KEYBOARD,
                    0, true, true, false);
            return new CandidateScanResult(Collections.singletonMap("combo", combo), false);
        }
        @Override int detectHardwareInputFlags() { return 0; }
        @Override boolean onlyWiredMonitor(int external) { return external == 5; }
    }

    private ExternalMouseRouter router(Native input, boolean injectionSupported) {
        DaemonConfig config = new DaemonConfig(new File(tmp.getRoot(), "route.conf"));
        ExternalMouseRouter router = new ExternalMouseRouter(null, config, null, input);
        router.setNativeRoutingActiveSupplier(() -> false);
        router.setCompositePointerInjectionSupportedSupplier(() -> injectionSupported);
        router.setMouseTarget(InputContract.MOUSE_TARGET_EXTERNAL, 5);
        return router;
    }

    @Test public void compositeStaysUnboundUntilSplitterAndInjectionAreReady() {
        Native nativeInput = new Native();
        ExternalMouseRouter router = router(nativeInput, true);
        assertEquals(0, router.getBoundMouseCount());
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_UNSUPPORTED, router.getMouseRouteReason());
        assertTrue(nativeInput.owners.isEmpty());

        assertTrue(router.setCompositePointerShuntReady(5, true));
        assertEquals(1, router.getBoundMouseCount());
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_ACTIVE, router.getMouseRouteReason());
        assertEquals(Integer.valueOf(5), nativeInput.owners.get("combo"));

        assertTrue(router.setCompositePointerShuntReady(5, false));
        assertEquals(0, router.getBoundMouseCount());
        assertTrue(nativeInput.owners.isEmpty());
    }

    @Test public void injectionUnavailableFailsClosedEvenWithSplitterReady() {
        Native nativeInput = new Native();
        ExternalMouseRouter router = router(nativeInput, false);
        assertTrue(router.setCompositePointerShuntReady(5, true));
        assertEquals(0, router.getBoundMouseCount());
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_UNSUPPORTED, router.getMouseRouteReason());
        assertTrue(nativeInput.owners.isEmpty());
    }

    @Test public void localTargetAndEarlyRestartNeverLeaveJoystickOnlyRoute() {
        Native nativeInput = new Native();
        ExternalMouseRouter first = router(nativeInput, true);
        assertTrue(first.setCompositePointerShuntReady(5, true));
        assertEquals(1, first.getBoundMouseCount());

        ExternalMouseRouter restarted = router(nativeInput, true);
        assertEquals(0, restarted.getBoundMouseCount());
        assertTrue(nativeInput.owners.isEmpty());
        assertEquals(PointerRouteReason.COMPOSITE_SHUNT_UNSUPPORTED, restarted.getMouseRouteReason());

        assertTrue(restarted.setCompositePointerShuntReady(5, true));
        assertEquals(1, restarted.getBoundMouseCount());
        restarted.setMouseTarget(InputContract.MOUSE_TARGET_LOCAL, 5);
        assertEquals(0, restarted.getBoundMouseCount());
        assertTrue(nativeInput.owners.isEmpty());
    }
}
