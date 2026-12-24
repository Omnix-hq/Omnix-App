package app.omux.android;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import org.junit.Test;

import static org.junit.Assert.*;

public class PhoneBiometricTest {
    private static KeyPair key() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        return generator.generateKeyPair();
    }

    @Test public void verifiedOperationCannotBeReused() throws Exception {
        var challenge = new PhoneBiometric.Challenge("grant", key());
        var signer = challenge.signer();
        assertTrue(challenge.finish(signer));
        assertFalse(challenge.finish(signer));
    }

    @Test public void missingSubstitutedAndMismatchedOperationsFailClosed() throws Exception {
        var pair = key();
        var first = new PhoneBiometric.Challenge("grant", pair);
        var second = new PhoneBiometric.Challenge("grant", pair);
        var original = first.signer();
        assertFalse(first.finish(second.signer()));
        assertFalse(first.finish(original));
        assertFalse(second.finish(null));
        var mismatched = new KeyPair(key().getPublic(), pair.getPrivate());
        var invalid = new PhoneBiometric.Challenge("grant", mismatched);
        assertFalse(invalid.finish(invalid.signer()));
    }
}
