package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructurePlatformLinkCipherTest {

    private InfrastructurePlatformLinkCipher cipherWithKey(String key) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getPlatformLink().setSecretKey(key);
        return new InfrastructurePlatformLinkCipher(properties);
    }

    @Test
    void encryptDecryptRoundTrip() {
        InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
        String cipherText = cipher.encrypt("Xk9#mQ2vL8pR");
        assertNotEquals("Xk9#mQ2vL8pR", cipherText);
        assertEquals("Xk9#mQ2vL8pR", cipher.decrypt(cipherText));
    }

    @Test
    void encryptProducesDistinctCipherTextPerInvocation() {
        InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
        assertNotEquals(cipher.encrypt("same-plain"), cipher.encrypt("same-plain"));
    }

    @Test
    void decryptRejectsTamperedCipherText() {
        InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
        String cipherText = cipher.encrypt("secret");
        String tampered = cipherText.substring(0, cipherText.length() - 2) + "AA";
        assertThrows(InfrastructureCatalogException.class, () -> cipher.decrypt(tampered));
    }

    @Test
    void missingKeyFailsHonestly() {
        InfrastructurePlatformLinkCipher cipher = cipherWithKey("  ");
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> cipher.encrypt("secret"));
        assertEquals(InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED,
                exception.getErrorCode());
        assertFalse(cipher.isConfigured());
    }

    @Test
    void propertiesToStringNeverLeaksSecretKey() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getPlatformLink().setSecretKey("super-secret-key-material");
        assertFalse(properties.getPlatformLink().toString().contains("super-secret-key"));
    }

    @Test
    void decryptRejectsMalformedInput() {
        InfrastructurePlatformLinkCipher cipher = cipherWithKey("test-key-001");
        // 非法 Base64 与过短 blob 均落 catch-all → INTERNAL_ERROR，不得抛非受控异常
        assertThrows(InfrastructureCatalogException.class, () -> cipher.decrypt("!!!not-base64!!!"));
        assertThrows(InfrastructureCatalogException.class,
                () -> cipher.decrypt(java.util.Base64.getEncoder().encodeToString(new byte[3])));
    }
}
