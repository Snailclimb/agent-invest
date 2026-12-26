package com.agentinvest.common.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveDataEncryptorTest {

    private SensitiveDataEncryptor encryptor;

    @BeforeEach
    void setUp() {
        encryptor = new SensitiveDataEncryptor();
        ReflectionTestUtils.setField(
                encryptor,
                "masterKey",
                "test-only-encryption-key-with-sufficient-entropy"
        );
    }

    @Test
    void shouldRoundTripEncryptedText() {
        String encrypted = encryptor.encrypt("sensitive-value");

        assertTrue(encryptor.isEncrypted(encrypted));
        assertEquals("sensitive-value", encryptor.decrypt(encrypted));
    }

    @Test
    void shouldProduceDifferentCiphertextForTheSamePlaintext() {
        String first = encryptor.encrypt("sensitive-value");
        String second = encryptor.encrypt("sensitive-value");

        assertNotEquals(first, second);
    }
}
