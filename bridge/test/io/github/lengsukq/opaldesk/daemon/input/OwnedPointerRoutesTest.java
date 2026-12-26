package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class OwnedPointerRoutesTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private static final class Native extends TestPointerSynthesizer {
        final Map<String,Integer> owners = new HashMap<>();
        final Map<Integer,String> displays = new HashMap<>();
        int writes, removals;
        boolean unreadable, expectedJournal;
        File journal;
        Native() { displays.put(0,"local:phone"); displays.put(5,"local:wired"); }
        @Override String getDisplayUniqueId(int id) { return displays.get(id); }
        @Override int getDisplayPhysicalPort(int id) { return displays.containsKey(id) ? id : -1; }
        @Override Integer associatedOwner(BoundMouse route) {
            return unreadable ? null : owners.getOrDefault(route.descriptor, -1);
        }
        @Override PointerAssociationMethod.Result bindPrepared(BoundMouse route, int port) {
            expectedJournal = journal.isFile();
            writes++;
            owners.put(route.descriptor,route.targetDisplayId);
            return PointerAssociationMethod.Result.APPLIED;
        }
        @Override boolean removePrepared(BoundMouse route) { removals++; owners.remove(route.descriptor); return true; }
    }
    private OwnedPointerRoutes open(Native n) {
        n.journal = new File(temporary.getRoot(),"route.bin");
        return new OwnedPointerRoutes(n.journal,n);
    }
    @Test public void foreignAssociationsIncludingSystemPhoneAndUnknownReadbackStayUntouched() {
        Native n = new Native(); var routes = open(n);
        for (int id : new int[]{0,5,20}) {
            n.owners.put("m",id);
            assertNull(routes.bind("m","usb",5,"local:wired",5,true,null));
        }
        n.unreadable = true;
        assertNull(routes.bind("other","usb2",5,"local:wired",5,true,null));
        routes.recover(Collections.emptyMap(),d -> false);
        assertEquals(0,n.writes); assertEquals(0,n.removals);
    }
    @Test public void deathRecoveryRemovesOnlyRecordedDeviceNotReceiverOrKeyboard() {
        Native n = new Native(); var routes = open(n);
        n.owners.put("receiver",8); n.owners.put("keyboard",5);
        assertNotNull(routes.bind("m","usb",5,"local:wired",5,true,null)); assertTrue(n.expectedJournal);
        routes = open(n); n.unreadable = true;
        routes.recover(Collections.emptyMap(),d -> false);
        n.unreadable = false;
        routes.recover(Collections.emptyMap(),d -> true);
        assertEquals(0,n.removals);
        routes.recover(Collections.emptyMap(),d -> false);
        open(n).recover(Collections.emptyMap(),d -> false);
        assertEquals(1,n.removals);
        assertFalse(n.owners.containsKey("m"));
        assertEquals(8,n.owners.get("receiver").intValue()); assertEquals(5,n.owners.get("keyboard").intValue());
    }
    @Test public void recycledDisplayAndChangedSystemOwnerAreNeverCleared() {
        Native n = new Native(); var routes = open(n);
        var m = routes.bind("m","usb",5,"local:wired",5,true,null); assertNotNull(m);
        n.displays.put(5,"virtual:unrelated");
        assertFalse(routes.stillOwned(m));
        open(n).recover(Collections.emptyMap(),d -> false);
        assertEquals(0,n.removals); n.displays.put(5,"local:wired");
        var n2 = routes.bind("other","usb2",5,"local:wired",5,true,null); assertNotNull(n2);
        n.owners.put("other",11);
        assertFalse(routes.release(n2,d->false)); assertEquals(0,n.removals);
    }
    @Test public void disconnectedPriorMonitorDoesNotMakeAnUncertainAssociationTransferable() {
        Native n = new Native(); var routes = open(n);
        assertNotNull(routes.bind("m","usb",5,"local:wired",5,true,null));
        n.displays.remove(5); n.owners.remove("m"); n.displays.put(6,"local:another");
        routes = open(n);
        routes.recover(Collections.emptyMap(),d->false);
        assertNull(routes.bind("m","usb",6,"local:another",6,true,null));
        assertEquals(0,n.removals); assertEquals(1,n.writes);
        n.displays.put(5,"local:wired");
        n.owners.put("m",5); // Only a positive old-target readback permits removal, never its presence alone.
        routes.recover(Collections.emptyMap(),d->false);
        assertNotNull(routes.bind("m","usb",6,"local:another",6,true,null));
    }

    @Test public void fabricatedInMemoryRouteHasNoAuthorityEvenWhenTheSystemTargetMatches() {
        Native n = new Native(); var routes = open(n); n.owners.put("m",5);
        var observed = new ExternalMouseEventSynthesizer.BoundMouse("m","usb",1,5,"local:wired",true);
        assertFalse(routes.release(observed,d->false)); assertEquals(0,n.removals);
    }

    @Test public void corruptJournalFailsClosedAndDoesNotMutateNativeState() throws Exception {
        Native n = new Native(); open(n);
        Files.write(n.journal.toPath(),new byte[]{0,99});
        assertNull(open(n).bind("m","usb",5,"local:wired",5,true,null));
        assertEquals(0,n.writes); assertEquals(0,n.removals);
    }
}
