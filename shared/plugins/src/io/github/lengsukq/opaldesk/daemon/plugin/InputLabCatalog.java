package io.github.lengsukq.opaldesk.daemon.plugin;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Signed Input Lab beta catalog descriptor. No URL or executable code can appear in it. */
public final class InputLabCatalog {
    private InputLabCatalog() {}
    public static final int MAX_MANIFEST_BYTES = 164;
    private static final int HEADER_BYTES = 41;

    public static final class Offer {
        public final int revision;
        public final int size;
        public final String sha256;
        private Offer(int revision, int size, String sha256) {
            this.revision = revision;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    public static Offer verify(byte[] bytes, String officialKey) {
        if (bytes == null || bytes.length <= HEADER_BYTES || bytes.length > MAX_MANIFEST_BYTES
                || bytes[0] != 'O' || bytes[1] != 'P' || bytes[2] != 'I' || bytes[3] != 'M'
                || bytes[4] != 1 || bytes[5] != 1 || bytes[6] != InputLabPack.HOST_API
                || bytes[7] == 0 || Byte.toUnsignedInt(bytes[8]) <= 10
                || Byte.toUnsignedInt(bytes[8]) > InputLabPack.MAX_BYTES
                || officialKey == null || officialKey.isEmpty()) return null;
        try {
            var key = KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(officialKey)));
            var verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(bytes, 0, HEADER_BYTES);
            if (!verifier.verify(bytes, HEADER_BYTES, bytes.length - HEADER_BYTES)) return null;
            return new Offer(Byte.toUnsignedInt(bytes[7]), Byte.toUnsignedInt(bytes[8]),
                    hex(bytes, 9, HEADER_BYTES));
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            return null;
        }
    }

    public static boolean matches(Offer offer, byte[] pack, String officialKey) {
        return offer != null && pack != null && pack.length == offer.size
                && offer.sha256.equals(sha256(pack))
                && InputLabPack.verify(pack, officialKey) != 0
                && InputLabPack.version(pack) == offer.revision;
    }

    public static String sha256(byte[] pack) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(pack);
            return hex(sha, 0, sha.length);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String hex(byte[] bytes, int start, int end) {
        final String digits = "0123456789abcdef";
        var result = new StringBuilder((end - start) * 2);
        for (int i = start; i < end; i++) {
            int b = Byte.toUnsignedInt(bytes[i]);
            result.append(digits.charAt(b >>> 4)).append(digits.charAt(b & 15));
        }
        return result.toString();
    }
}
