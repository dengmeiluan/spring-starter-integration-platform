package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretCopyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureSecretRevealRequest;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.DiscoveryKey;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.junit.jupiter.api.Test;

import javax.validation.constraints.NotBlank;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class InfrastructureConnectionSnapshotCacheTest {

    private static final Instant NOW = Instant.parse("2026-07-18T00:00:00Z");

    @Test
    void requestContractsDefaultToEmptyFiltersAndRequireSecretSelectors() throws Exception {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();

        assertTrue(query.getRegions().isEmpty());
        assertTrue(query.getInstances().isEmpty());
        assertTrue(query.getNamespaces().isEmpty());
        assertTrue(query.getGroups().isEmpty());
        assertTrue(query.getCategories().isEmpty());
        assertTrue(query.getProductTypes().isEmpty());
        assertTrue(query.getEnvironments().isEmpty());
        assertTrue(query.getProviderTypes().isEmpty());
        assertTrue(query.getArchitectureTypes().isEmpty());
        assertTrue(query.getAccessModes().isEmpty());
        assertTrue(query.getParseStatuses().isEmpty());
        assertTrue(query.getConnectivityStatuses().isEmpty());
        assertTrue(query.getExportFormats().isEmpty());
        assertEquals(null, query.getKeyword());
        assertNotBlank(InfrastructureSecretRevealRequest.class, "field");
        assertNotBlank(InfrastructureSecretCopyRequest.class, "format");
    }

    @Test
    void secretValueGetterAndJsonRemainAvailableButToStringNeverLeaks() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        List<String> markers = Arrays.asList(
                "password-marker", "token-marker", "apiKey-marker", "secretKey-marker",
                "https://user:auth-marker@example.test/path");

        for (String marker : markers) {
            InfrastructureSecretVO secret = new InfrastructureSecretVO(marker, NOW);

            assertEquals(marker, secret.getValue());
            assertTrue(objectMapper.writeValueAsString(secret).contains(marker));
            assertFalse(secret.toString().contains(marker));
            assertTrue(secret.toString().contains(NOW.toString()));
        }
    }

    @Test
    void discoveryKeyNormalizesSortsCopiesAndIncludesKeyword() {
        List<String> mutableRegions = new ArrayList<>(Arrays.asList(" CN-B ", "cn-a"));
        DiscoveryKey first = new DiscoveryKey(
                mutableRegions,
                Arrays.asList(" MSE-B ", "mse-a"),
                Arrays.asList(" UAT ", "qa"),
                Arrays.asList(" PUBLIC "),
                Arrays.asList(" DATABASE "),
                Arrays.asList(" MYSQL "),
                " Synthetic-Query-Secret ");
        mutableRegions.add("cn-later");

        DiscoveryKey same = new DiscoveryKey(
                Arrays.asList("CN-A", "cn-b"),
                Arrays.asList("mse-a", "mse-b"),
                Arrays.asList("qa", "uat"),
                Collections.singletonList("public"),
                Collections.singletonList("database"),
                Collections.singletonList("mysql"),
                "synthetic-query-secret");
        DiscoveryKey differentKeyword = new DiscoveryKey(
                Arrays.asList("cn-a", "cn-b"),
                Arrays.asList("mse-a", "mse-b"),
                Arrays.asList("qa", "uat"),
                Collections.singletonList("public"),
                Collections.singletonList("database"),
                Collections.singletonList("mysql"),
                "other");

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertNotEquals(first, differentKeyword);
        assertFalse(first.toString().contains("cn-later"));
        assertFalse(first.toString().toLowerCase().contains("synthetic-query-secret"));
    }

    @Test
    void snapshotDeepCopiesMaskedViewsAndLocators() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        DiscoveryKey key = emptyKey("alpha");
        Map<String, String> mutableDetails = new LinkedHashMap<>();
        mutableDetails.put("endpoint", "mysql.test:3306/demo");
        InfrastructureConnectionVO record = masked("connection-a", mutableDetails);
        List<InfrastructureConnectionVO> mutableRecords = new ArrayList<>(Collections.singletonList(record));
        List<String> mutableWarnings = new ArrayList<>(Collections.singletonList("safe warning"));
        List<String> mutableRegions = new ArrayList<>(Collections.singletonList("cn-test"));
        InfrastructureConnectionOptionsVO options = new InfrastructureConnectionOptionsVO(
                mutableRegions,
                Collections.singletonList("mse-test"),
                Collections.singletonList("uat"),
                Collections.singletonList("public"),
                Collections.singletonList("DATABASE"),
                Collections.singletonList("MYSQL"));
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                mutableRecords, options, mutableWarnings, NOW.plusSeconds(60), false);
        Map<String, SourceLocator> mutableLocators = new LinkedHashMap<>();
        mutableLocators.put("connection-a", source("connection-a"));
        CachedSnapshot snapshot = new CachedSnapshot(list, mutableLocators, NOW.plusSeconds(60));

        cache.put(key, snapshot);
        mutableDetails.put("password", "synthetic-secret");
        mutableRecords.clear();
        mutableWarnings.add("later warning");
        mutableRegions.add("cn-later");
        mutableLocators.clear();

        CachedSnapshot cached = cache.get(key, NOW).orElseThrow(AssertionError::new);
        assertEquals(1, cached.getList().getRecords().size());
        assertEquals(Collections.singletonList("safe warning"), cached.getList().getWarnings());
        assertEquals(Collections.singletonList("cn-test"), cached.getList().getOptions().getRegions());
        assertTrue(cached.getLocators().containsKey("connection-a"));
        assertThrows(UnsupportedOperationException.class,
                () -> cached.getList().getRecords().add(record));
        assertThrows(UnsupportedOperationException.class,
                () -> cached.getList().getWarnings().add("mutated"));
        assertThrows(UnsupportedOperationException.class,
                () -> cached.getList().getOptions().getRegions().add("mutated"));
        assertThrows(UnsupportedOperationException.class,
                () -> cached.getLocators().put("mutated", source("mutated")));
        assertFalse(String.valueOf(cached).contains("synthetic-secret"));
    }

    @Test
    void expiryFindLocatorAndInvalidationNeverReturnStaleSources() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        DiscoveryKey alpha = emptyKey("alpha");
        DiscoveryKey beta = emptyKey("beta");
        cache.put(alpha, snapshot("connection-a", NOW.plusSeconds(10)));
        cache.put(beta, snapshot("connection-b", NOW.plusSeconds(20)));

        assertTrue(cache.get(alpha, NOW.plusSeconds(9)).isPresent());
        assertTrue(cache.findLocator("connection-a", NOW.plusSeconds(9)).isPresent());
        assertFalse(cache.get(alpha, NOW.plusSeconds(10)).isPresent());
        assertFalse(cache.findLocator("connection-a", NOW.plusSeconds(10)).isPresent());
        assertTrue(cache.findLocator("connection-b", NOW.plusSeconds(10)).isPresent());

        cache.invalidate(beta);
        assertFalse(cache.findLocator("connection-b", NOW.plusSeconds(10)).isPresent());
        cache.put(alpha, snapshot("connection-a", NOW.plusSeconds(30)));
        cache.put(beta, snapshot("connection-b", NOW.plusSeconds(30)));
        cache.invalidateAll();
        assertFalse(cache.get(alpha, NOW).isPresent());
        assertFalse(cache.get(beta, NOW).isPresent());
    }

    @Test
    void cachedSnapshotContainsOnlyMaskedListLocatorsAndExpiry() {
        List<String> fields = Arrays.stream(CachedSnapshot.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .collect(Collectors.toList());

        assertEquals(Arrays.asList("list", "locators", "expiresAt"), fields);
        assertFalse(fields.toString().toLowerCase().matches(
                ".*(content|resolved|password|token|apikey|secretkey|secretfields|copypayloads).*"));
    }

    @Test
    void verificationNeverOverwritesDiagnosticsForStaleOrUnresolvedRecords() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        DiscoveryKey key = emptyKey("verification-guard");
        InfrastructureConnectionVO stale = InfrastructureConnectionVO.builder()
                .connectionId("stale")
                .productType("OSS")
                .category("OBJECT_STORAGE")
                .secretState(SecretState.MISSING)
                .parseStatus("ERROR")
                .stale(true)
                .reasonCode("OSS_ENDPOINT_EMPTY")
                .allowedActions(Collections.emptyList())
                .build();
        InfrastructureConnectionVO unresolved = InfrastructureConnectionVO.builder()
                .connectionId("unresolved")
                .productType("OSS")
                .category("OBJECT_STORAGE")
                .secretState(SecretState.MISSING)
                .parseStatus("ERROR")
                .stale(false)
                .reasonCode("OSS_BUCKET_EMPTY")
                .allowedActions(Collections.emptyList())
                .build();
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Arrays.asList(stale, unresolved), null, Collections.emptyList(),
                NOW.plusSeconds(60), false, "snapshot-guard", NOW, NOW,
                Collections.emptyList());
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        locators.put("stale", source("stale"));
        locators.put("unresolved", source("unresolved"));
        cache.put(key, new CachedSnapshot(list, locators, NOW.plusSeconds(60)));
        ConnectionVerificationResult verification = new ConnectionVerificationResult(
                "NOT_VERIFIED", "VERIFICATION_EXECUTION_FAILED", NOW, 0L,
                "Synthetic verification failure", false);

        assertFalse(cache.updateVerification(
                "snapshot-guard", "stale", verification, NOW.plusSeconds(1)));
        assertFalse(cache.updateVerification(
                "snapshot-guard", "unresolved", verification, NOW.plusSeconds(1)));
        List<InfrastructureConnectionVO> records = cache.get(key, NOW.plusSeconds(1))
                .orElseThrow(AssertionError::new).getList().getRecords();
        assertEquals("OSS_ENDPOINT_EMPTY", records.get(0).getReasonCode());
        assertEquals("OSS_BUCKET_EMPTY", records.get(1).getReasonCode());
    }

    @Test
    void verificationEligibilityRequiresAFreshParsedBackendCapability() {
        InfrastructureConnectionVO eligible = InfrastructureConnectionVO.builder()
                .parseStatus("SUCCESS")
                .stale(false)
                .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                .build();

        assertTrue(InfrastructureConnectionVerificationEligibility.isEligible(eligible));
        assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                eligible.toBuilder().stale(true).build()));
        assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                eligible.toBuilder().parseStatus("ERROR").build()));
        assertFalse(InfrastructureConnectionVerificationEligibility.isEligible(
                eligible.toBuilder().allowedActions(Collections.emptyList()).build()));
    }

    @Test
    void liveVerificationUpdatesL1AndDurableVerificationFacts() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        DiscoveryKey key = emptyKey("live-verification");
        InfrastructureConnectionVO eligible = InfrastructureConnectionVO.builder()
                .connectionId("verify-id")
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .stale(false)
                .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                .build();
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(eligible), null, Collections.emptyList(),
                NOW.plusSeconds(60), false, "snapshot-live", NOW, NOW,
                Collections.emptyList());
        cache.put(key, new CachedSnapshot(
                list, Collections.singletonMap("verify-id", source("verify-id")),
                NOW.plusSeconds(60)));
        ConnectionVerificationResult result = new ConnectionVerificationResult(
                "SUCCESS", null, NOW, 12L, "Synthetic verification detail", true);

        assertTrue(cache.updateVerification(
                "snapshot-live", "verify-id", result, NOW.plusSeconds(1)));
        InfrastructureConnectionVO updated = cache.get(key, NOW.plusSeconds(1))
                .orElseThrow(AssertionError::new).getList().getRecords().get(0);
        assertEquals("SUCCESS", updated.getConnectivityStatus());
        assertEquals("LIVE", updated.getVerificationOrigin());
        verify(store).updateVerification("verify-id", result);

        doThrow(new IllegalStateException("synthetic durable failure"))
                .when(store).updateVerification("verify-id", result);
        assertTrue(cache.updateVerification(
                "snapshot-live", "verify-id", result, NOW.plusSeconds(2)));

        // B3: 记录不在 L1 视图也必须落库——持久化不再以 L1 命中为前提；
        // DB 端按 connectionId 定位 PUBLISHED 行，行不存在时自然 no-op
        assertFalse(cache.updateVerification(
                "snapshot-live", "missing-id", result, NOW.plusSeconds(2)));
        verify(store, times(3)).updateVerification(
                anyString(), any(ConnectionVerificationResult.class));
        // 版本匹配的未命中不触发整缓存失效（同代际视图不含该连接不算过期）
        assertTrue(cache.get(key, NOW.plusSeconds(2)).isPresent());
    }

    @Test
    void putEvictsEntriesFromOtherGenerations() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        DiscoveryKey alpha = emptyKey("gen-alpha");
        DiscoveryKey beta = emptyKey("gen-beta");
        cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v1",
                NOW.plusSeconds(60)));

        cache.put(beta, versionedSnapshot("connection-b", "snapshot-v2",
                NOW.plusSeconds(60)));

        // B3: 新代际落 L1 即驱逐旧代际——旧代际视图不能滞留到 TTL
        assertFalse(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
        assertFalse(cache.findSnapshot("snapshot-v1", NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.findSnapshot("snapshot-v2", NOW.plusSeconds(1)).isPresent());
        // 同代际 put 不误伤其他 key
        cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v2",
                NOW.plusSeconds(60)));
        assertTrue(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
    }

    @Test
    void verificationPersistsAndInvalidatesL1WhenGenerationRotated() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        DiscoveryKey key = emptyKey("rotated-generation");
        cache.put(key, versionedSnapshot("verify-id", "snapshot-new",
                NOW.plusSeconds(60)));
        ConnectionVerificationResult result = new ConnectionVerificationResult(
                "SUCCESS", null, NOW, 12L, "Synthetic verification detail", true);

        // 验证任务持旧代际版本号完成：L1 代际不匹配，结论仍必须落库
        assertFalse(cache.updateVerification(
                "snapshot-old", "verify-id", result, NOW.plusSeconds(1)));
        verify(store).updateVerification("verify-id", result);
        // L1 视图绕过了这次 DB 写入，整体失效强制下次 list 从 DB 重建
        assertFalse(cache.get(key, NOW.plusSeconds(1)).isPresent());
    }

    private CachedSnapshot versionedSnapshot(
            String connectionId, String snapshotVersion, Instant expiresAt) {
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(masked(connectionId, Collections.emptyMap())),
                null, Collections.emptyList(), expiresAt, false, snapshotVersion,
                NOW, NOW, Collections.emptyList());
        return new CachedSnapshot(
                list, Collections.singletonMap(connectionId, source(connectionId)),
                expiresAt);
    }

    private void assertNotBlank(Class<?> type, String fieldName) throws Exception {
        Field field = type.getDeclaredField(fieldName);
        assertTrue(field.isAnnotationPresent(NotBlank.class));
    }

    private DiscoveryKey emptyKey(String keyword) {
        return new DiscoveryKey(
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), keyword);
    }

    private CachedSnapshot snapshot(String connectionId, Instant expiresAt) {
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(masked(connectionId, Collections.emptyMap())),
                new InfrastructureConnectionOptionsVO(
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList()),
                Collections.emptyList(), expiresAt, false);
        return new CachedSnapshot(
                list, Collections.singletonMap(connectionId, source(connectionId)), expiresAt);
    }

    private InfrastructureConnectionVO masked(String connectionId, Map<String, String> details) {
        return InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .detailFields(details)
                .build();
    }

    private SourceLocator source(String connectionId) {
        return new SourceLocator(
                connectionId, "source-" + connectionId, "cn-test", "mse-id", "mse-test",
                "namespace-id", "uat", "public", "mysql_conn.properties", "properties",
                "DATABASE", "MYSQL");
    }
}
