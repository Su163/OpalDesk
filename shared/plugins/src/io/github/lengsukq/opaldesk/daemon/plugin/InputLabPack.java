package io.github.lengsukq.opaldesk.daemon.plugin;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Fixed-size signed policy, never a ZIP, class, executable, URL or device command. */
public final class InputLabPack {
    public static final int MAX_BYTES = 128;
    public static final int HOST_API = 1;
    public static final int PHYSICAL_GAMEPAD = 1, ADVANCED_MAPPING = 2, BLUETOOTH_REMOTE = 4, VIRTUAL_GAMEPAD = 8;
    private static final int ALL = 15;
    private static final int HEADER = 10;

    private InputLabPack() {}

    public static int version(byte[] verifiedPack) { return Byte.toUnsignedInt(verifiedPack[9]); }
    public static boolean preferClassic(byte[] verifiedPack) { return verifiedPack[8] == 1; }

    /** Returns supported feature bits, or zero for every unverifiable/incompatible package. */
    public static int verify(byte[] bytes, String officialKey) {
        if (bytes == null || bytes.length <= HEADER || bytes.length > MAX_BYTES || officialKey == null
                || officialKey.isEmpty() || bytes[0] != 'O' || bytes[1] != 'P' || bytes[2] != 'I'
                || bytes[3] != 'L' || bytes[4] != 1 || bytes[5] != 1 || bytes[6] != HOST_API || (bytes[8] != 0 && bytes[8] != 1) || bytes[9] == 0) return 0;
        int features = Byte.toUnsignedInt(bytes[7]);
        if ((features & ~ALL) != 0 || features == 0) return 0;
        try {
            var factory = KeyFactory.getInstance("EC");
            var key = factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(officialKey)));
            var verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(bytes, 0, HEADER);
            return verifier.verify(bytes, HEADER, bytes.length - HEADER) ? features : 0;
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            return 0;
        }
    }
}
