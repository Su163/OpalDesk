package io.github.lengsukq.opaldesk.daemon.plugin;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import org.junit.Test;
import static org.junit.Assert.*;

public class InputLabPackTest {
    @Test public void officialBetaPresetAndCapabilityAreVerifiedTogether() throws Exception {
        KeyPair signer = testSigner();
        byte[] signed = sign(signer, 1, InputLabPack.HOST_API, 8, 1);
        assertEquals(InputLabPack.VIRTUAL_GAMEPAD, InputLabPack.verify(signed, pub(signer)));
        assertTrue(InputLabPack.preferClassic(signed));
        assertEquals(7, InputLabPack.version(signed));
        assertFalse(InputLabPack.preferClassic(sign(signer, 1, 1, 8, 0)));
        signed[8] = 0;
        assertEquals(0, InputLabPack.verify(signed, pub(signer)));
    }

    @Test public void failsClosedOnWrongKeyTrackApiAndMalformedBytes() throws Exception {
        KeyPair signer = testSigner();
        String key = pub(signer);
        byte[] valid = sign(signer, 1, 1, 15, 0);
        assertEquals(0, InputLabPack.verify(valid, pub(testSigner())));
        assertEquals(0, InputLabPack.verify(valid, ""));
        assertEquals(0, InputLabPack.verify(null, key));
        assertEquals(0, InputLabPack.verify(Arrays.copyOf(valid, 9), key));
        assertEquals(0, InputLabPack.verify(Arrays.copyOf(valid, 129), key));
        assertEquals(0, InputLabPack.verify(sign(signer, 0, 1, 15, 0), key));
        assertEquals(0, InputLabPack.verify(sign(signer, 1, 2, 15, 0), key));
        assertEquals(0, InputLabPack.verify(sign(signer, 1, 1, 16, 0), key));
        assertEquals(0, InputLabPack.verify(sign(signer, 1, 1, 15, 2), key));
    }

    private static KeyPair testSigner() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static String pub(KeyPair key) { return Base64.getEncoder().encodeToString(key.getPublic().getEncoded()); }

    private static byte[] sign(KeyPair signer, int track, int api, int bits, int layout) throws Exception {
        byte[] header = {'O', 'P', 'I', 'L', 1, (byte) track, (byte) api, (byte) bits, (byte) layout, 7};
        Signature signerImpl = Signature.getInstance("SHA256withECDSA");
        signerImpl.initSign(signer.getPrivate());
        signerImpl.update(header);
        byte[] signature = signerImpl.sign();
        byte[] result = Arrays.copyOf(header, header.length + signature.length);
        System.arraycopy(signature, 0, result, header.length, signature.length);
        return result;
    }
}
