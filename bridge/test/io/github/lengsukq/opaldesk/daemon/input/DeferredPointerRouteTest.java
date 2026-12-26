package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.*;
import static org.junit.Assert.*;

public class DeferredPointerRouteTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private static class Native extends TestPointerSynthesizer {
        int actual = -1, removes;
        boolean defer, staleReadback;
        String boot = "count:1";
        PointerAssociationMethod.Result first = PointerAssociationMethod.Result.APPLIED;
        final List<Integer> calls = new ArrayList<>();
        @Override String bootSession() { return boot; }
        @Override String getDisplayUniqueId(int id) { return "local:"+id; }
        @Override Integer associatedOwner(BoundMouse r) { return actual; }
        @Override int nextKind(String d,String l,String u,int p,int after) { return after < 2 ? after+1 : 0; }
        @Override PointerAssociationMethod.Result bindPrepared(BoundMouse r,int port) {
            calls.add(r.bindKind);
            var result = r.bindKind == 1 ? first : PointerAssociationMethod.Result.APPLIED;
            if (staleReadback) actual = 8;
            else if (result == PointerAssociationMethod.Result.APPLIED && !defer) actual = r.targetDisplayId;
            return result;
        }
        @Override boolean removePrepared(BoundMouse r) { removes++; actual = -1; return true; }
    }
    private OwnedPointerRoutes open(Native n,String name) { return new OwnedPointerRoutes(new File(tmp.getRoot(),name),n); }
    private ExternalMouseEventSynthesizer.BoundMouse bind(OwnedPointerRoutes r) { return r.bind("mouse","usb:1",5,"local:5",5,true,null); }

    @Test public void pendingIsNotBoundUntilExactPositiveReadback() {
        Native n = new Native(); n.defer = true; var routes = open(n,"pending");
        assertNull(bind(routes)); assertTrue(routes.pending("mouse",5,"local:5"));
        assertNull(bind(routes)); assertEquals(List.of(1),n.calls);
        n.actual=5; assertNotNull(bind(routes)); assertFalse(routes.pending("mouse",5,"local:5"));
        n.actual=-1; assertFalse(routes.stillOwned(new ExternalMouseEventSynthesizer.BoundMouse("mouse","usb:1",1,5,"local:5",true)));
    }
    @Test public void exitOrCrashDuringDelayedNativeAddReleasesOnlyWhenSystemConfirms() {
        for (boolean restart : new boolean[]{false,true}) {
            String name="exit"+restart; Native n=new Native(); n.defer=true; var routes=open(n,name);
            assertNull(bind(routes));
            if (restart) routes=open(n,name); else routes.cancelAbsent(Collections.emptySet(),key->false);
            routes.recover(Collections.emptyMap(),key->false);
            assertEquals(0,n.removes);
            n.actual=5;
            routes.recover(Collections.emptyMap(),key->false); routes.recover(Collections.emptyMap(),key->false);
            assertEquals(1,n.removes);
        }
    }
    @Test public void sameDisplayInAnotherBootIsASeparateSystemAssignment() {
        Native n=new Native(); var routes=open(n,"boot");
        assertNotNull(bind(routes)); n.boot="count:2";
        open(n,"boot").recover(Collections.emptyMap(),key->false);
        assertEquals(0,n.removes); assertEquals(5,n.actual);
    }
    @Test public void onlyExplicitUnsupportedAndUnassignedAllowsFallback() {
        Native compatible=new Native(); compatible.first=PointerAssociationMethod.Result.UNSUPPORTED;
        assertEquals(2,bind(open(compatible,"compatible")).bindKind);
        assertEquals(List.of(1,2),compatible.calls);
        Native rejected=new Native(); rejected.first=PointerAssociationMethod.Result.REFUSED;
        assertNull(bind(open(rejected,"refused"))); assertEquals(List.of(1),rejected.calls);
        Native raced=new Native(); raced.first=PointerAssociationMethod.Result.UNSUPPORTED; raced.staleReadback=true;
        assertNull(bind(open(raced,"raced"))); assertEquals(List.of(1),raced.calls); assertEquals(0,raced.removes);
    }
    @Test public void onlyFourAutomaticRetriesAndNoPrematureCompositeKeyboardFocus() {
        Native n = new Native() {
            @Override boolean isReady(){ return true; }
            @Override int detectHardwareInputFlags(){ return 0; }
            @Override CandidateScanResult scanCandidateDevices() {
                return new CandidateScanResult(Collections.singletonMap("mouse",new CandidateDevice("combo","mouse","usb:1",
                        InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_KEYBOARD,2,true,true,false)),false);
            }
        };
        n.defer=true;
        List<Runnable> checks=new ArrayList<>();
        var scheduler=new ExternalMouseRouter.DelayScheduler() {
            public void postDelayed(Runnable r,long ms){checks.add(r);}
            public void removeCallbacks(Runnable r){checks.remove(r);}
        };
        var config=new io.github.lengsukq.opaldesk.daemon.config.DaemonConfig(new File(tmp.getRoot(),"route.conf"));
        var router=new ExternalMouseRouter(null,config,null,n,scheduler);
        assertEquals(0,router.setMouseTarget(io.github.lengsukq.opaldesk.daemon.contract.InputContract.MOUSE_TARGET_EXTERNAL,5));
        assertFalse(router.hasComboKeyboardBoundToOuterDisplay());
        for (int i=0;i<4;i++) { assertEquals(1,checks.size()); checks.remove(0).run(); }
        assertTrue(checks.isEmpty());
        assertEquals(0,router.getBoundMouseCount()); assertFalse(router.hasComboKeyboardBoundToOuterDisplay());
        assertEquals(List.of(1),n.calls);
        n.actual=5;
        PeripheralBindingRefresh.resyncBindings(router,false); // A later genuine input-device change.
        assertEquals(1,router.getBoundMouseCount()); assertTrue(router.hasComboKeyboardBoundToOuterDisplay());
        router.releaseToLocal(); assertFalse(router.hasComboKeyboardBoundToOuterDisplay());
        assertEquals(1,n.removes);
    }

    @Test public void rescueTimeoutDoesNotRetakeRecycledDisplayId() {
        String[] uid={"local:first"};
        Native n=new Native() {
            @Override boolean isReady() { return true; }
            @Override String getDisplayUniqueId(int id) { return id==5 ? uid[0] : "local:"+id; }
            @Override CandidateScanResult scanCandidateDevices() {return new CandidateScanResult(Collections.emptyMap(),false);}
            @Override int detectHardwareInputFlags(){return 0;}
        };
        List<Runnable> queue=new ArrayList<>();
        var scheduler=new ExternalMouseRouter.DelayScheduler() {
            public void postDelayed(Runnable r,long ms){queue.add(r);}
            public void removeCallbacks(Runnable r){queue.remove(r);}
        };
        var cfg=new io.github.lengsukq.opaldesk.daemon.config.DaemonConfig(new File(tmp.getRoot(),"persist.conf"));
        var router=new ExternalMouseRouter(null,cfg,null,n,scheduler);
        int external=io.github.lengsukq.opaldesk.daemon.contract.InputContract.MOUSE_TARGET_EXTERNAL;
        router.setMouseTarget(external,5);
        router.setMouseTarget(io.github.lengsukq.opaldesk.daemon.contract.InputContract.MOUSE_TARGET_LOCAL,5,false);
        uid[0]="local:replacement";
        assertEquals(1,queue.size()); queue.get(0).run();
        assertEquals(external,router.getEffectiveMouseTargetMode()); assertEquals(external,cfg.getMouseTargetMode());
        assertNotEquals("local:replacement",router.activeDisplayUniqueId);
    }

    @Test public void mouseGamepadOrJoystickCompositeIsARoutingCandidateNotAReadbackFailure() {
        assertEquals(PointerDeviceEligibility.DeviceClass.POINTER_ONLY,
                PointerDeviceEligibility.classify(true, false, InputDevice.SOURCE_MOUSE));
        for (int other : new int[]{InputDevice.SOURCE_GAMEPAD, InputDevice.SOURCE_JOYSTICK})
            assertEquals(PointerDeviceEligibility.DeviceClass.COMPOSITE_POINTER,
                    PointerDeviceEligibility.classify(true, false, InputDevice.SOURCE_MOUSE | other));
    }
}
