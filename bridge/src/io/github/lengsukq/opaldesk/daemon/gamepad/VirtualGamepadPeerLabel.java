package io.github.lengsukq.opaldesk.daemon.gamepad;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class VirtualGamepadPeerLabel {
    private static final int MAX_NAME_SCALARS = 60;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private VirtualGamepadPeerLabel() {}

    static String display(String untrustedLabel, String authenticatedId) {
        return cleanName(untrustedLabel) + " [ID " + fingerprint(authenticatedId) + "]";
    }

    private static String cleanName(String label) {
        if (label == null || label.isEmpty()) return "Cast";
        StringBuilder result = new StringBuilder();
        boolean space = false;
        for (int i = 0, count = 0; i < label.length() && count < MAX_NAME_SCALARS;) {
            int cp = label.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (type == Character.FORMAT || type == Character.SURROGATE) continue;
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                space = result.length() > 0;
                continue;
            }
            if (type == Character.CONTROL || type == Character.UNASSIGNED) continue;
            if (space) {
                result.append(' ');
                count++;
                space = false;
                if (count >= MAX_NAME_SCALARS) break;
            }
            result.appendCodePoint(cp);
            count++;
        }
        String clean = result.toString().trim();
        return clean.isEmpty() ? "Cast" : clean;
    }

    private static String fingerprint(String authenticatedId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(authenticatedId.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(12);
            for (int i = 0; i < 6; ++i) {
                int value = hash[i] & 0xff;
                result.append(HEX[value >>> 4]).append(HEX[value & 0xf]);
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }
}
