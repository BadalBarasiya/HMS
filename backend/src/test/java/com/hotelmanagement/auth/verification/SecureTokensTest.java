package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SecureTokensTest {

    @Test
    void generatesUrlSafeTokensOf256Bits() {
        String token = new SecureTokens().generate();

        assertEquals(43, token.length());
        assertTrue(token.matches("[A-Za-z0-9_-]{43}"), token);
        assertEquals(32, Base64.getUrlDecoder().decode(token).length);
    }

    @Test
    void generatedTokensDoNotRepeat() {
        SecureTokens tokens = new SecureTokens();
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < 500; i++) {
            assertTrue(seen.add(tokens.generate()));
        }
    }

    @Test
    void usesTheSuppliedRandomSource() {
        SecureRandom counting = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                for (int i = 0; i < bytes.length; i++) {
                    bytes[i] = (byte) i;
                }
            }
        };

        String token = new SecureTokens(counting).generate();

        byte[] expected = new byte[32];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) i;
        }
        assertArrayEquals(expected, Base64.getUrlDecoder().decode(token));
    }

    @Test
    void sha256MatchesTheKnownTestVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                SecureTokens.sha256Hex("abc"));
    }

    @Test
    void hashIsLowercaseHexOf64CharactersAndDeterministic() {
        String token = new SecureTokens().generate();

        String hash = SecureTokens.sha256Hex(token);

        assertTrue(hash.matches("[0-9a-f]{64}"), hash);
        assertEquals(hash, SecureTokens.sha256Hex(token));
        assertNotEquals(token, hash);
        assertNotEquals(hash, SecureTokens.sha256Hex(token + "x"));
    }

    @Test
    void refusesMissingOrBlankTokens() {
        assertThrows(NullPointerException.class, () -> SecureTokens.sha256Hex(null));
        assertThrows(IllegalArgumentException.class, () -> SecureTokens.sha256Hex(""));
        assertThrows(IllegalArgumentException.class, () -> SecureTokens.sha256Hex("   "));
    }
}
