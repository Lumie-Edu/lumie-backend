package com.lumie.exam.application.service;

import com.lumie.common.exception.BusinessException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

class OmrImageFingerprintTest {

    @Test
    void rejectsAnEmptyImage() {
        assertThatThrownBy(() -> OmrImageFingerprint.sha256(new byte[0]))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void reportsAnUnavailableDigestProvider() throws Exception {
        try (MockedStatic<MessageDigest> digest = mockStatic(MessageDigest.class)) {
            digest.when(() -> MessageDigest.getInstance("SHA-256"))
                    .thenThrow(new NoSuchAlgorithmException("missing"));

            assertThatThrownBy(() -> OmrImageFingerprint.sha256(new byte[] {1}))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("SHA-256 is unavailable");
        }
    }
}
