package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import lombok.Builder;
import lombok.Value;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class InfrastructureExportConfirmationService {

    private static final String KEY_PREFIX = "infrastructure:export-confirmation:";
    private static final long TTL_SECONDS = 60L;
    private static final String INVALID_CONFIRMATION = "生产只读导出确认已失效，请重新预检";

    private final InfrastructureCache cache;
    private final SecureRandom secureRandom;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public InfrastructureExportConfirmationService(
            InfrastructureCache cache, ObjectMapper objectMapper, Clock clock) {
        this(cache, new SecureRandom(), objectMapper, clock);
    }

    InfrastructureExportConfirmationService(
            InfrastructureCache cache,
            SecureRandom secureRandom,
            ObjectMapper objectMapper,
            Clock clock) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public String issue(Binding binding) {
        Binding normalized = Objects.requireNonNull(binding, "binding").normalized();
        byte[] random = new byte[32];
        secureRandom.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Instant expiresAt = clock.instant().plusSeconds(TTL_SECONDS);

        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("userId", normalized.getUserId());
        stored.put("selectionDigest", normalized.getSelectionDigest());
        stored.put("snapshotVersion", normalized.getSnapshotVersion());
        stored.put("formats", normalized.getFormats());
        stored.put("productionReadOnly", normalized.isProductionReadOnly());
        stored.put("expiresAt", expiresAt.toEpochMilli());
        cache.set(key(token), writeStored(stored), TTL_SECONDS);
        return token;
    }

    public void consume(String token, Binding expected) {
        if (token == null || token.trim().isEmpty()) {
            throw new BizException(INVALID_CONFIRMATION);
        }
        Map<?, ?> stored = readStored(cache.getAndDelete(key(token)));
        if (stored == null) {
            throw new BizException(INVALID_CONFIRMATION);
        }
        Binding normalized = Objects.requireNonNull(expected, "expected").normalized();
        if (!Objects.equals(normalized.getUserId(), stored.get("userId"))
                || !Objects.equals(normalized.getSelectionDigest(), stored.get("selectionDigest"))
                || !Objects.equals(normalized.getSnapshotVersion(), stored.get("snapshotVersion"))
                || !Objects.equals(normalized.getFormats(), stored.get("formats"))
                || !Objects.equals(normalized.isProductionReadOnly(),
                        stored.get("productionReadOnly"))
                || expired(stored.get("expiresAt"))) {
            throw new BizException(INVALID_CONFIRMATION);
        }
    }

    private boolean expired(Object value) {
        return !(value instanceof Number)
                || ((Number) value).longValue() <= clock.instant().toEpochMilli();
    }

    private String writeStored(Map<String, Object> stored) {
        try {
            return objectMapper.writeValueAsString(stored);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Export confirmation serialization failed", exception);
        }
    }

    private Map<?, ?> readStored(String value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.readValue(value, Map.class);
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    private String key(String token) {
        return KEY_PREFIX + sha256(token);
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte current : digest) {
                result.append(String.format("%02x", current & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    @Value
    @Builder
    public static class Binding {
        String userId;
        String selectionDigest;
        String snapshotVersion;
        List<String> formats;
        boolean productionReadOnly;

        private Binding normalized() {
            List<String> normalizedFormats = new ArrayList<>(
                    formats == null ? Collections.emptyList() : formats);
            normalizedFormats.removeIf(Objects::isNull);
            Collections.sort(normalizedFormats);
            return new Binding(userId, selectionDigest, snapshotVersion,
                    Collections.unmodifiableList(normalizedFormats), productionReadOnly);
        }
    }
}
