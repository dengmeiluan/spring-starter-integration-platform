package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfrastructureConnectionDeduplicatorTest {

    private final InfrastructureConnectionDeduplicator deduplicator =
            new InfrastructureConnectionDeduplicator();

    @Test
    void uniqueConnectionModeMergesRepeatedNacosReferencesToTheSameSafeConnection() {
        InfrastructureConnectionVO first = record(
                "reference-a", "data-a.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO second = record(
                "reference-b", "data-b.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(first, second),
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                null);

        assertEquals(2, result.getInputReferenceCount());
        assertEquals(1, result.getUniqueConnectionCount());
        assertEquals(1, result.getDuplicateReferenceCount());
        assertEquals(Collections.singletonList("reference-a"),
                Collections.singletonList(result.getRecords().get(0).getConnectionId()));
        assertEquals(Arrays.asList("reference-a", "reference-b"),
                result.getReferenceIdsByRepresentative().get("reference-a"));
    }

    @Test
    void conservativeIdentityKeepsDifferentDatabasePrincipalAndAccessModesSeparate() {
        InfrastructureConnectionVO base = record(
                "base", "base.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO otherDatabase = record(
                "database", "database.properties", "ALIYUN_MSE",
                "db.example.test:3306", "risk", "readonly", "READ_ONLY");
        InfrastructureConnectionVO otherPrincipal = record(
                "principal", "principal.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "developer", "READ_ONLY");
        InfrastructureConnectionVO otherAccess = record(
                "access", "access.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_WRITE");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(base, otherDatabase, otherPrincipal, otherAccess),
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                null);

        assertEquals(4, result.getUniqueConnectionCount());
        assertEquals(0, result.getDuplicateReferenceCount());
    }

    @Test
    void preferredProviderWinsWhenExactDuplicateReferencesExistAcrossSources() {
        InfrastructureConnectionVO aliyun = record(
                "aliyun", "aliyun.properties", "ALIYUN_MSE",
                "shared.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO tencent = record(
                "tencent", "tencent.properties", "TENCENT_MSE",
                "shared.example.test:3306", "quotehub", "readonly", "READ_ONLY");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(aliyun, tencent),
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                "TENCENT_MSE");

        assertEquals("tencent", result.getRecords().get(0).getConnectionId());
        assertEquals(Arrays.asList("aliyun", "tencent"),
                result.getReferenceIdsByRepresentative().get("tencent"));
    }

    @Test
    void sourceReferenceModeKeepsEverySelectedConfigurationOccurrence() {
        InfrastructureConnectionVO first = record(
                "reference-a", "data-a.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO second = record(
                "reference-b", "data-b.properties", "ALIYUN_MSE",
                "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(first, second),
                InfrastructureExportDeduplicationMode.SOURCE_REFERENCE,
                null);

        assertEquals(2, result.getUniqueConnectionCount());
        assertEquals(0, result.getDuplicateReferenceCount());
    }

    @Test
    void preferredProviderModeKeepsFallbackConnectionsAndReportsCoverage() {
        InfrastructureConnectionVO aliyunOnly = record(
                "aliyun-only", "aliyun.properties", "ALIYUN_MSE",
                "aliyun.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO tencentOnly = record(
                "tencent-only", "tencent.properties", "TENCENT_MSE",
                "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(aliyunOnly, tencentOnly),
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                "TENCENT_MSE",
                InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK);

        assertEquals(2, result.getCandidateReferenceCount());
        assertEquals(0, result.getProviderExcludedReferenceCount());
        assertEquals(1, result.getPreferredProviderConnectionCount());
        assertEquals(1, result.getFallbackProviderConnectionCount());
    }

    @Test
    void strictProviderModeKeepsOnlyTargetProviderBeforeDeduplication() {
        InfrastructureConnectionVO aliyun = record(
                "aliyun", "aliyun.properties", "ALIYUN_MSE",
                "aliyun.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO tencentFirst = record(
                "tencent-a", "tencent-a.properties", "TENCENT_MSE",
                "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");
        InfrastructureConnectionVO tencentSecond = record(
                "tencent-b", "tencent-b.properties", "TENCENT_MSE",
                "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");

        InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                Arrays.asList(aliyun, tencentFirst, tencentSecond),
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                "TENCENT_MSE",
                InfrastructureProviderSelectionMode.ONLY_PREFERRED);

        assertEquals(3, result.getInputReferenceCount());
        assertEquals(2, result.getCandidateReferenceCount());
        assertEquals(1, result.getProviderExcludedReferenceCount());
        assertEquals(1, result.getUniqueConnectionCount());
        assertEquals(1, result.getDuplicateReferenceCount());
        assertEquals(1, result.getPreferredProviderConnectionCount());
        assertEquals(0, result.getFallbackProviderConnectionCount());
        assertEquals(Collections.singletonList("tencent-a"),
                Collections.singletonList(result.getRecords().get(0).getConnectionId()));
    }

    private InfrastructureConnectionVO record(
            String id,
            String dataId,
            String provider,
            String endpoint,
            String database,
            String principal,
            String accessMode) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("database", database);
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .environment("qa")
                .providerType(provider)
                .productType("MYSQL")
                .architectureType("DATABASE")
                .endpointSummary(endpoint)
                .principalSummary(principal)
                .accessMode(accessMode)
                .dataId(dataId)
                .detailFields(details)
                .secretState(SecretState.AVAILABLE)
                .allowedExportFormats(Collections.singletonList("SAFE_METADATA_JSON"))
                .allowedActions(Collections.singletonList("EXPORT_SAFE_METADATA"))
                .build();
    }
}
