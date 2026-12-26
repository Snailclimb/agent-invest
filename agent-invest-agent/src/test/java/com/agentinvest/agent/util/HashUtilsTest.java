package com.agentinvest.agent.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class HashUtilsTest {

    @Test
    void doesNotExposeWeakMd5Hashing() {
        assertThatExceptionOfType(NoSuchMethodException.class)
                .isThrownBy(() -> HashUtils.class.getDeclaredMethod("md5", String.class));
    }

    @Test
    void contentHashUsesStableSha256Fingerprint() {
        String hash = HashUtils.contentHash(" source ", " title ", " https://example.com ");

        assertThat(hash)
                .hasSize(64)
                .isEqualTo(HashUtils.sha256("source|title|https://example.com"));
    }
}
