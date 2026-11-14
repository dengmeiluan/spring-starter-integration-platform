package io.github.dengmeiluan.infra.platform;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 平台链接凭据加密组件：AES-256/GCM（随机 IV，密文=Base64(iv+cipher+tag)）。
 * 密钥材料仅来自宿主配置；未配置时涉密操作诚实报错（章程：不静默降级为明文）。
 */
@Component
public class InfrastructurePlatformLinkCipher {

    private static final Logger log = LoggerFactory.getLogger(InfrastructurePlatformLinkCipher.class);

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final byte[] keyBytes;
    private final SecureRandom random = new SecureRandom();

    public InfrastructurePlatformLinkCipher(InfrastructureModuleProperties properties) {
        String secretKey = properties.getPlatformLink().getSecretKey();
        this.keyBytes = hasText(secretKey) ? sha256(secretKey) : null;
    }

    public boolean isConfigured() {
        return keyBytes != null;
    }

    public String encrypt(String plain) {
        byte[] key = requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(encrypted, 0, blob, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(blob);
        } catch (Exception exception) {
            // 不记 getMessage()/密文/明文，仅留异常类型痕迹供取证
            log.warn("platform link encrypt failed: {}", exception.getClass().getSimpleName());
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    public String decrypt(String cipherText) {
        byte[] key = requireKey();
        try {
            byte[] blob = Base64.getDecoder().decode(cipherText);
            byte[] iv = Arrays.copyOfRange(blob, 0, IV_BYTES);
            byte[] encrypted = Arrays.copyOfRange(blob, IV_BYTES, blob.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            // 密文损坏/密钥不匹配：诚实归因内部错误，不回显密文细节
            // 不记 getMessage()/密文/明文，仅留异常类型痕迹供取证
            log.warn("platform link decrypt failed: {}", exception.getClass().getSimpleName());
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    private byte[] requireKey() {
        if (keyBytes == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.PLATFORM_LINK_SECRET_NOT_CONFIGURED);
        }
        return keyBytes;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
