package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadReport;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class UhidVirtualGamepadEncoding {
    private UhidVirtualGamepadEncoding() {}

    // Android Generic.kl uses the Linux BTN_GAMEPAD numbering, including holes for C/Z/mode.
    private static final int[] HID_BUTTON_BITS = {0, 1, 3, 4, 6, 7, 10, 11, 13, 14};

    // Generic desktop gamepad, ten mapped buttons, eight-way hat, two signed stick pairs,
    // and positive accelerator/brake trigger axes. No keyboard or vendor control reports.
    static byte[] descriptor() {
        return new byte[] {
            0x05,0x01, 0x09,0x05, (byte)0xa1,0x01,
            0x05,0x09, 0x19,0x01, 0x29,0x10, 0x15,0x00, 0x25,0x01, 0x75,0x01, (byte)0x95,0x10, (byte)0x81,0x02,
            0x05,0x01, 0x09,0x39, 0x15,0x00, 0x25,0x07, 0x35,0x00, 0x46,0x3b,0x01,
            0x65,0x14, 0x75,0x04, (byte)0x95,0x01, (byte)0x81,0x42,
            0x75,0x04, (byte)0x95,0x01, (byte)0x81,0x03,
            0x35,0x00, 0x45,0x00, 0x65,0x00,
            0x09,0x30, 0x09,0x31, 0x09,0x33, 0x09,0x34,
            0x16,0x01,(byte)0x80, 0x26,(byte)0xff,0x7f, 0x75,0x10, (byte)0x95,0x04, (byte)0x81,0x02,
            0x05,0x02, 0x09,(byte)0xc4, 0x09,(byte)0xc5, 0x15,0x00, 0x26,(byte)0xff,0x00,
            0x75,0x08, (byte)0x95,0x02, (byte)0x81,0x02, (byte)0xc0,
        };
    }

    static byte[] encode(VirtualGamepadReport state) {
        ByteBuffer b = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN);
        int hidButtons = 0;
        for (int i = 0; i < HID_BUTTON_BITS.length; i++) {
            if ((state.buttons & (1 << i)) != 0) hidButtons |= 1 << HID_BUTTON_BITS[i];
        }
        b.putShort((short)hidButtons);
        b.put(hat(state.buttons));
        b.putShort((short)state.lx).putShort((short)state.ly).putShort((short)state.rx).putShort((short)state.ry);
        b.put((byte)state.rt).put((byte)state.lt);
        return b.array();
    }

    private static byte hat(int buttons) {
        int x = ((buttons & VirtualGamepadReport.DPAD_RIGHT) != 0 ? 1 : 0)
                - ((buttons & VirtualGamepadReport.DPAD_LEFT) != 0 ? 1 : 0);
        int y = ((buttons & VirtualGamepadReport.DPAD_DOWN) != 0 ? 1 : 0)
                - ((buttons & VirtualGamepadReport.DPAD_UP) != 0 ? 1 : 0);
        if (y < 0) return (byte)(x < 0 ? 7 : x > 0 ? 1 : 0);
        if (y > 0) return (byte)(x < 0 ? 5 : x > 0 ? 3 : 4);
        return (byte)(x < 0 ? 6 : x > 0 ? 2 : 8);
    }
}
