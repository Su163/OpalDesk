package io.github.lengsukq.opaldesk.daemon.gamepad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Full state only; no partial events, arbitrary keycodes, or player identity on the report wire. */
public final class VirtualGamepadReport {
    public static final int SIZE = 16;
    public static final int BUTTON_MASK = 0x3fff;
    public static final int DPAD_UP = 1 << 10, DPAD_RIGHT = 1 << 11, DPAD_DOWN = 1 << 12, DPAD_LEFT = 1 << 13;
    public static final VirtualGamepadReport NEUTRAL = new VirtualGamepadReport(0, 0, 0, 0, 0, 0, 0, 0);

    public final int sequence, buttons, lx, ly, rx, ry, lt, rt;

    private VirtualGamepadReport(int sequence, int buttons, int lx, int ly, int rx, int ry, int lt, int rt) {
        this.sequence = sequence;
        this.buttons = buttons;
        this.lx = lx;
        this.ly = ly;
        this.rx = rx;
        this.ry = ry;
        this.lt = lt;
        this.rt = rt;
    }

    public static VirtualGamepadReport decode(byte[] bytes) {
        if (bytes == null || bytes.length != SIZE) return null;
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int sequence = b.getInt(), buttons = b.getShort() & 0xffff;
        int lx = b.getShort(), ly = b.getShort(), rx = b.getShort(), ry = b.getShort();
        int lt = b.get() & 0xff, rt = b.get() & 0xff;
        if (sequence <= 0 || (buttons & ~BUTTON_MASK) != 0 || lx == Short.MIN_VALUE || ly == Short.MIN_VALUE
                || rx == Short.MIN_VALUE || ry == Short.MIN_VALUE) return null;
        // Opposing D-pad buttons cancel out rather than create an impossible hat value.
        if ((buttons & (DPAD_UP | DPAD_DOWN)) == (DPAD_UP | DPAD_DOWN)) buttons &= ~(DPAD_UP | DPAD_DOWN);
        if ((buttons & (DPAD_LEFT | DPAD_RIGHT)) == (DPAD_LEFT | DPAD_RIGHT)) buttons &= ~(DPAD_LEFT | DPAD_RIGHT);
        return new VirtualGamepadReport(sequence, buttons, lx, ly, rx, ry, lt, rt);
    }

    public boolean isNeutral() {
        return buttons == 0 && lx == 0 && ly == 0 && rx == 0 && ry == 0 && lt == 0 && rt == 0;
    }

    public boolean sameState(VirtualGamepadReport other) {
        return other != null && buttons == other.buttons && lx == other.lx && ly == other.ly
                && rx == other.rx && ry == other.ry && lt == other.lt && rt == other.rt;
    }
}
