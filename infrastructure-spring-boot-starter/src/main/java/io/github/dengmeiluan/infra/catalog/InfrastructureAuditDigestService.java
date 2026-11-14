package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

@Service
public class InfrastructureAuditDigestService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final InfrastructureAuditProperties auditProperties;

    public InfrastructureAuditDigestService(InfrastructureAuditProperties auditProperties) {
        this.auditProperties = auditProperties;
    }

    public String digestKeyword(String value) {
        String normalized = value == null ? "" : value.trim();
        int length = normalized.codePointCount(0, normalized.length());
        if (normalized.isEmpty()) {
            return "hmac=none;length=0";
        }
        String key = auditProperties == null ? null : auditProperties.getHmacKey();
        if (key == null || key.trim().isEmpty()) {
            return "hmac=unavailable;length=" + length;
        }
        return "hmac=" + digest(normalized) + ";length=" + length;
    }

    public boolean isConfigured() {
        String key = auditProperties == null ? null : auditProperties.getHmacKey();
        return key != null && !key.trim().isEmpty();
    }

    public String digest(String value) {
        return digest(mac -> mac.update((value == null ? "" : value)
                .getBytes(StandardCharsets.UTF_8)));
    }

    public String digest(Consumer<Mac> updater) {
        String key = auditProperties == null ? null : auditProperties.getHmacKey();
        if (key == null || key.trim().isEmpty() || updater == null) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(
                    key.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            updater.accept(mac);
            return lowercaseHex(mac.doFinal());
        } catch (Exception ex) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR);
        }
    }

    private String lowercaseHex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value >>> 4) & 0x0f, 16));
            result.append(Character.forDigit(value & 0x0f, 16));
        }
        return result.toString();
    }
}
