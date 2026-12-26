package io.github.lengsukq.opaldesk.daemon.input;

import static org.junit.Assert.*;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class UhidBackKeyTest {
    @Test public void consumerReportPreservesSixKeyboardSlotsIncludingEscapeAndMediaKeys() {
        List<byte[]> reports = new ArrayList<>();
        UhidBackKey back = new UhidBackKey(reports::add);
        Object source = new Object();
        assertTrue(back.setPressed(source, true));
        int escape = UhidProtocol.androidKeyCodeToHidUsage(KeyEvent.KEYCODE_ESCAPE);
        int volume = UhidProtocol.androidKeyCodeToHidUsage(KeyEvent.KEYCODE_VOLUME_UP);
        assertEquals(0, UhidProtocol.androidKeyCodeToHidUsage(KeyEvent.KEYCODE_BACK));
        reports.add(UhidProtocol.buildKeyboardReport(UhidProtocol.MOD_LEFT_CTRL, new int[]{4,5,6,7,escape,volume}));
        assertTrue(back.setPressed(source, false));
        assertArrayEquals(new byte[]{4,1}, reports.get(0));
        assertArrayEquals(new byte[]{2,1,0,4,5,6,7,0x29,(byte) 0x80}, reports.get(1));
        assertArrayEquals(new byte[]{4,0}, reports.get(2));
    }

    @Test public void failedDownDoesNotClaimDeviceAndNeverWritesOrphanUp() {
        List<byte[]> reports = new ArrayList<>();
        UhidBackKey key = new UhidBackKey(data -> { reports.add(data); return false; });
        assertEquals(UhidBackKey.Tap.REJECTED, key.tap());
        key.releaseIfHeld();
        assertEquals(1, reports.size());
        assertArrayEquals(new byte[]{4,1}, reports.get(0));
    }

    @Test public void refusedUpIsNotSuccessAndOnlyOriginalDeviceRetriesRelease() {
        List<byte[]> writes = new ArrayList<>();
        AtomicBoolean acceptRelease = new AtomicBoolean(false);
        UhidBackKey key = new UhidBackKey(data -> {
            writes.add(data);
            return data[1] == 1 || acceptRelease.get();
        });
        assertEquals(UhidBackKey.Tap.RELEASE_PENDING, key.tap());
        assertEquals(UhidBackKey.Tap.REJECTED, key.tap());
        acceptRelease.set(true);
        assertEquals(UhidBackKey.Tap.COMPLETE, key.tap());
        boolean[] expected = {true, false, false, false, true, false};
        assertEquals(expected.length, writes.size());
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(new byte[]{4,(byte)(expected[i] ? 1 : 0)}, writes.get(i));
        }
        key.releaseIfHeld();
        assertEquals(expected.length, writes.size());
    }

    @Test public void overlappingOwnersAndTeardownCannotReleaseSomeoneElsesBack() {
        List<byte[]> writes = new ArrayList<>();
        UhidBackKey key = new UhidBackKey(writes::add);
        Object first = new Object(), other = new Object();
        assertTrue(key.setPressed(first, true));
        assertTrue(key.isHeldBy(first));
        assertFalse(key.setPressed(other, false));
        assertEquals(UhidBackKey.Tap.REJECTED, key.tap());
        key.releaseIfHeld();
        assertTrue(key.setPressed(other, true));
        assertFalse(key.setPressed(first, false));
        assertTrue(key.setPressed(other, false));
        assertEquals(4, writes.size());
    }

    @Test public void ownershipIsCheckedAfterDeviceAcquisitionButCannotAbandonAnAcceptedDown() {
        Object originalSession = new Object();
        java.util.concurrent.atomic.AtomicReference<Object> registered =
                new java.util.concurrent.atomic.AtomicReference<>(originalSession);
        java.util.function.BooleanSupplier current = () -> registered.get() == originalSession;
        List<byte[]> reports = new ArrayList<>();
        UhidBackKey key = new UhidBackKey(report -> {
            reports.add(report);
            if (report[1] == 1) registered.set(new Object()); // Simulate a handoff immediately after DOWN.
            return true;
        });
        registered.set(new Object()); // Can change while creating/enumerating the HID device.
        assertEquals(UhidBackKey.Tap.REJECTED, key.tapIfCurrent(current));
        assertTrue(reports.isEmpty());
        registered.set(originalSession);
        assertEquals(UhidBackKey.Tap.COMPLETE, key.tapIfCurrent(current));
        assertFalse(current.getAsBoolean());
        assertArrayEquals(new byte[]{4, 1}, reports.get(0));
        assertArrayEquals(new byte[]{4, 0}, reports.get(1));
        assertFalse(key.hasHeldKey());
    }

    @Test public void backRequiresExplicitSecondaryAssociationAndPrimarySystemFocus() {
        assertTrue(UhidBackRoute.allows(6, 6, 0));
        assertFalse(UhidBackRoute.allows(6, 5, 6));
        assertFalse(UhidBackRoute.allows(6, -1, 6));
        assertFalse(UhidBackRoute.allows(0, -1, 6));
        assertTrue(UhidBackRoute.allows(0, -1, 0));
        assertFalse(UhidBackRoute.allows(0, 0, 6));
        assertFalse(UhidBackRoute.allows(0, 6, 0));
        assertTrue(UhidBackRoute.allows(0, 0, 0));
        assertFalse(UhidBackRoute.allows(6, null, 6));
        assertFalse(UhidBackRoute.allows(6, null, 0));
        assertFalse(UhidBackRoute.allows(0, null, -1));
    }

    @Test public void descriptorDeclaresAcBackAsOneBitOfSeparateReportWithinSameKeyboardApplication() {
        byte[] descriptor = UhidProtocol.getKeyboardReportDescriptor();
        int depth=0, application=0, page=0, report=0, size=0, count=0, usage=-1;
        int backBits=0, keyboardBits=0, backFields=0;
        for (int i=0; i<descriptor.length;) {
            int tag = descriptor[i++] & 255;
            int length = tag & 3;
            if (length == 3) length = 4;
            int value = 0;
            for (int j=0; j<length; j++) value |= (descriptor[i++] & 255) << (8*j);
            switch (tag & 0xFC) {
                case 0x04: page=value; break;
                case 0x08: usage=value; break;
                case 0x74: size=value; break;
                case 0x94: count=value; break;
                case 0x84: report=value; break;
                case 0xA0:
                    if (value==1) {
                        application++;
                        assertEquals(1,page);
                        assertEquals(6,usage);
                    }
                    depth++;
                    break;
                case 0xC0: depth--; break;
                case 0x80:
                    assertEquals(1,depth);
                    if (report == 2) keyboardBits += size * count;
                    if (report == 4) {
                        backBits += size * count;
                        if ((value & 1) == 0) {
                            assertEquals(0x0c,page);
                            assertEquals(0x0224,usage);
                            assertEquals(2,value);
                            assertEquals(1,size * count);
                            backFields++;
                        }
                    }
                    usage=-1;
                    break;
                default: break;
            }
        }
        assertEquals(0,depth);
        assertEquals(1,application);
        assertEquals(64,keyboardBits);
        assertEquals(8,backBits);
        assertEquals(1,backFields);
    }
}
