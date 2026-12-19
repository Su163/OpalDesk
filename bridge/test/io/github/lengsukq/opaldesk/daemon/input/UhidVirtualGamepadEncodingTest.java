package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadReport;
import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import static org.junit.Assert.*;

public class UhidVirtualGamepadEncodingTest {
    @Test public void descriptorAndNeutralDoNotRepresentKeyboardOrTouch() {
        byte[] descriptor = UhidVirtualGamepadEncoding.descriptor();
        assertArrayEquals(new byte[]{0x05,0x01,0x09,0x05}, java.util.Arrays.copyOf(descriptor, 4));
        byte[] neutral = UhidVirtualGamepadEncoding.encode(VirtualGamepadReport.NEUTRAL);
        assertEquals(13, neutral.length);
        assertEquals(8, neutral[2]); // hat null state, never a held D-pad
        neutral[2] = 0;
        assertArrayEquals(new byte[13], neutral);
    }

    @Test public void encodesSimultaneousButtonsHatSticksAndTriggersIndependently() {
        int mask = 3 | (1 << 2) | (1 << 4) | (1 << 9) | VirtualGamepadReport.DPAD_UP | VirtualGamepadReport.DPAD_RIGHT;
        byte[] wire = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(1).putShort((short)mask).putShort((short)-1000).putShort((short)9000)
                .putShort((short)0).putShort((short)-48).put((byte)40).put((byte)0xff).array();
        ByteBuffer hid = ByteBuffer.wrap(UhidVirtualGamepadEncoding.encode(VirtualGamepadReport.decode(wire)))
                .order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(3 | (1 << 3) | (1 << 6) | (1 << 14), hid.getShort()); assertEquals(1, hid.get());
        assertEquals(-1000, hid.getShort()); assertEquals(9000, hid.getShort());
        assertEquals(0, hid.getShort()); assertEquals(-48, hid.getShort());
        assertEquals(255, hid.get() & 255); assertEquals(40, hid.get() & 255);
    }
}
