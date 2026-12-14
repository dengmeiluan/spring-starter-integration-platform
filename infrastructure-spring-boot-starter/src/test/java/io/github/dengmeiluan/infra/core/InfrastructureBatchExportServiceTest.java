package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureExportPreflightRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureExportRequest;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.DiscoveryKey;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportFormatRiskVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightItemVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureBatchExportServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-28T01:00:00Z");
    private static final String SNAPSHOT = "snapshot-20260728-010000-1";
    private static final InfrastructureTemplateKey SPRING_2312 =
            new InfrastructureTemplateKey("NACOS", "SPRING_BOOT", "2.3.12.RELEASE",
                    "PROPERTIES", "ENV_REFERENCE");

    private InfrastructureConnectionSnapshotCache cache;
    private InfrastructureModuleProperties properties;
    private InfrastructureConnectionService connectionService;
    private RecordingResolver resolver;
    private InfrastructureExportConfirmationService confirmationService;
    private InfrastructureConnectionAuditService auditService;
    private InfrastructureAuditLogger auditLogger;
    private InfrastructurePermissionProofService proofService;
    private InfrastructureBatchExportService exportService;

    @BeforeEach
    void setUp() {
        cache = new InfrastructureConnectionSnapshotCache();
        connectionService = mock(InfrastructureConnectionService.class);
        resolver = new RecordingResolver();
        confirmationService = mock(InfrastructureExportConfirmationService.class);
        proofService = mock(InfrastructurePermissionProofService.class);
        auditLogger = mock(InfrastructureAuditLogger.class);
        auditService = new InfrastructureConnectionAuditService(auditLogger,
                mock(InfrastructureAuditEnrichment.class));

        properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("synthetic-region"));
        properties.setInstances(Collections.singletonList("synthetic-instance"));
        properties.setNamespaces(Collections.singletonList("qa"));
        properties.setGroups(Collections.singletonList("public"));
        properties.getExport().setMaxRecords(1000);
        properties.getExport().setMaxBytes(1024 * 1024);

        InfrastructureConnectionTemplateRegistry templateRegistry =
                new InfrastructureConnectionTemplateRegistry(Arrays.asList(
                        new SpringBoot2312PropertiesTemplateRenderer(),
                        DeveloperClientTemplateRenderer.dataGripAssistedCopy(),
                        DeveloperClientTemplateRenderer.redisDesktopAssistedCopy()),
                        new InfrastructureProductCapabilityRegistry());
        InfrastructureConnectionPolicy connectionPolicy =
                new InfrastructureConnectionPolicy(properties);
        exportService = new InfrastructureBatchExportService(
                new InfrastructureBatchSelectionResolver(
                        connectionService,
                        cache,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        new ObjectMapper()),
                resolver,
                templateRegistry,
                new InfrastructureExportPolicy(resolver, templateRegistry, connectionPolicy, proofService),
                confirmationService,
                auditService,
                properties,
                new ObjectMapper(),
                proofService);
    }

    @Test
    void explicitSelectionUsesOnlyCurrentSnapshotRowsAndDeduplicatesIds() {
        InfrastructureConnectionVO first = record("dev-one", "dev", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO second = record("qa-two", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first, second);

        InfrastructureBatchSelectionRequest selection = explicit(
                Arrays.asList("qa-two", "dev-one", "dev-one"));
        InfrastructureConnectionQuery ignoredClientFacts = new InfrastructureConnectionQuery();
        ignoredClientFacts.setEnvironments(Collections.singletonList("prd"));
        selection.setFilter(ignoredClientFacts);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(selection, false), configUser());

        assertEquals(Arrays.asList("qa-two", "dev-one"), ids(result));
        assertEquals(2, result.getCounts().get("EXPORTABLE"));
        verify(connectionService, never()).list(any());
    }

    @Test
    void uniqueConnectionPreflightReportsAndRemovesRepeatedConfigurationReferences() {
        InfrastructureConnectionVO aliyun = record(
                "qa-aliyun-reference", "qa", "READ_ONLY",
                "READY", "REACHABLE", true, "ALIYUN_MSE");
        InfrastructureConnectionVO tencent = record(
                "qa-tencent-reference", "qa", "READ_ONLY",
                "READY", "REACHABLE", true, "TENCENT_MSE");
        cache(aliyun, tencent);
        InfrastructureExportPreflightRequest request = preflight(
                explicit(Arrays.asList(
                        "qa-aliyun-reference", "qa-tencent-reference")), false);
        request.setDeduplicationMode(
                InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION);
        request.setPreferredProvider("TENCENT_MSE");

        InfrastructureExportPreflightVO result = exportService.preflight(
                request, configUser());

        assertEquals(2, result.getInputReferenceCount());
        assertEquals(1, result.getUniqueConnectionCount());
        assertEquals(1, result.getDuplicateReferenceCount());
        assertEquals(Collections.singletonList("qa-tencent-reference"), ids(result));
        assertEquals("TENCENT_MSE", result.getPreferredProvider());
        assertEquals(2, result.getItems().get(0).getSourceReferenceCount());
        assertEquals("TENCENT_MSE", result.getItems().get(0).getProviderType());
    }

    @Test
    void preflightItemsCarryNarrativeTextForHealthDomainReasonCodes() {
        // Plan2-B1：健康域受限原因文案由 InfrastructureHealthNarrative 单点下发，
        // 前端不再自备健康码文案表；流程域码（权限不足）reasonText 为 null，前端流程文案兜底。
        InfrastructureConnectionVO prod = record("prod-one", "prod", "READ_WRITE",
                "READY", "REACHABLE", true);
        cache(prod);

        InfrastructureExportPreflightVO blocked = exportService.preflight(
                preflight(explicit(Collections.singletonList("prod-one")), true), configUser());
        assertEquals("PRODUCTION_SECRET_BLOCKED", blocked.getItems().get(0).getReasonCode());
        assertEquals("生产写权限或未知权限凭据禁止展示与导出",
                blocked.getItems().get(0).getReasonText());

        InfrastructureExportPreflightVO denied = exportService.preflight(
                preflight(explicit(Collections.singletonList("prod-one")), true), viewUser());
        assertEquals("EXPORT_PERMISSION_REQUIRED", denied.getItems().get(0).getReasonCode());
        assertNull(denied.getItems().get(0).getReasonText());
    }

    @Test
    void strictProviderPreflightExcludesLegacyProviderReferencesWithoutGuessingEquivalence() {
        InfrastructureConnectionVO aliyun = record(
                "qa-aliyun", "qa", "READ_ONLY",
                "READY", "REACHABLE", true, "ALIYUN_MSE")
                .toBuilder().endpointSummary("aliyun.example.test:3306").build();
        InfrastructureConnectionVO tencent = record(
                "qa-tencent", "qa", "READ_ONLY",
                "READY", "REACHABLE", true, "TENCENT_MSE")
                .toBuilder().endpointSummary("tencent.example.test:3306").build();
        cache(aliyun, tencent);
        InfrastructureExportPreflightRequest request = preflight(
                explicit(Arrays.asList("qa-aliyun", "qa-tencent")), false);
        request.setDeduplicationMode(InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION);
        request.setPreferredProvider("TENCENT_MSE");
        request.setProviderSelectionMode(InfrastructureProviderSelectionMode.ONLY_PREFERRED);

        InfrastructureExportPreflightVO result = exportService.preflight(request, configUser());

        assertEquals(Collections.singletonList("qa-tencent"), ids(result));
        assertEquals(2, result.getInputReferenceCount());
        assertEquals(1, result.getCandidateReferenceCount());
        assertEquals(1, result.getProviderExcludedReferenceCount());
        assertEquals(1, result.getPreferredProviderConnectionCount());
        assertEquals(0, result.getFallbackProviderConnectionCount());
        assertEquals("ONLY_PREFERRED", result.getProviderSelectionMode());
    }

    @Test
    void filterAllRerunsFrozenBackendFilterThenAppliesExclusions() {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO second = record("qa-two", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionListVO snapshot = cache(first, second);
        InfrastructureConnectionQuery frozenFilter = new InfrastructureConnectionQuery();
        frozenFilter.setEnvironments(Collections.singletonList("qa"));
        when(connectionService.list(frozenFilter)).thenReturn(snapshot);

        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.FILTER_ALL);
        selection.setFilter(frozenFilter);
        selection.setExcludedIds(Collections.singletonList("qa-two"));
        selection.setSnapshotVersion(SNAPSHOT);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(selection, false), configUser());

        assertEquals(Collections.singletonList("qa-one"), ids(result));
        verify(connectionService).list(frozenFilter);
    }

    @Test
    void staleSnapshotReturnsSnapshotChangedWithoutResolvingAnyConnection() {
        InfrastructureConnectionVO current = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionListVO changed = list(
                "snapshot-20260728-010001-2", Collections.singletonList(current));
        InfrastructureConnectionQuery frozenFilter = new InfrastructureConnectionQuery();
        when(connectionService.list(frozenFilter)).thenReturn(changed);

        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.FILTER_ALL);
        selection.setFilter(frozenFilter);
        selection.setSnapshotVersion(SNAPSHOT);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(selection, true), configUser());

        assertEquals("SNAPSHOT_CHANGED", result.getStatus());
        assertEquals(1, result.getCounts().get("SNAPSHOT_CHANGED"));
        assertTrue(result.getItems().isEmpty());
        assertTrue(resolver.resolvedIds.isEmpty());
    }

    @Test
    void preflightClassifiesEveryRecordOnceWithoutReturningSecrets() throws Exception {
        // 2026-12-08（2.0.446 仅生产隔离 · Fail-Closed）：测试域 READ_ONLY/READ_WRITE 均恢复 EXPORTABLE；
        // 生产域与未知/空环境可写连接继续降级 METADATA_ONLY（PRODUCTION_SECRET_BLOCKED）。
        InfrastructureConnectionVO testReadOnly = record("qa-export", "qa", "READ_ONLY",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO testWrite = record("qa-write", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO productionReadOnly = record(
                "prod-read-only", "prd", "READ_ONLY", "READY", "REACHABLE", true);
        InfrastructureConnectionVO productionWrite = record(
                "prod-write", "prd", "RESTRICTED", "READY", "REACHABLE", true);
        InfrastructureConnectionVO unknownEnvWrite = record(
                "unknown-write", "unknown", "READ_WRITE", "READY", "REACHABLE", true);
        InfrastructureConnectionVO unsupportedFormat = record(
                "qa-unsupported", "qa", "READ_WRITE", "READY", "NOT_VERIFIED", false);
        InfrastructureConnectionVO parseFailed = record(
                "qa-parse-failed", "qa", "READ_WRITE", "ERROR", "NOT_VERIFIED", true);
        cache(testReadOnly, testWrite, productionReadOnly, productionWrite, unknownEnvWrite,
                unsupportedFormat, parseFailed);
        resolver.readOnlyIds.add("qa-export");
        resolver.readOnlyIds.add("prod-read-only");
        when(confirmationService.issue(any())).thenReturn("opaque-confirmation-token");

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(explicit(Arrays.asList(
                        "qa-export", "qa-write", "prod-read-only", "prod-write", "unknown-write",
                        "qa-unsupported", "qa-parse-failed")), true),
                configUser());

        assertCategory(result, "qa-export", "EXPORTABLE");
        assertCategory(result, "qa-write", "EXPORTABLE");
        assertCategory(result, "prod-read-only",
                "PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED");
        assertCategory(result, "prod-write", "METADATA_ONLY");
        assertCategory(result, "unknown-write", "METADATA_ONLY");
        assertCategory(result, "qa-unsupported", "FORMAT_UNSUPPORTED");
        assertCategory(result, "qa-parse-failed", "PARSE_FAILED");
        assertEquals(7, result.getCounts().values().stream()
                .mapToInt(Integer::intValue).sum());
        assertTrue(result.isProductionConfirmationRequired());
        assertEquals("opaque-confirmation-token", result.getConfirmationToken());
        verify(confirmationService).issue(any());
        String json = new ObjectMapper().writeValueAsString(result);
        assertFalse(json.contains("synthetic-password-value"));
        assertFalse(json.contains("jdbc:synthetic"));
        assertNotNull(result.getSelectionDigest());
        assertNotNull(result.getAuditReceiptId());
    }

    @Test
    void preflightTreatsTheRealSuccessParseStatusAsExportable() {
        InfrastructureConnectionVO parsed = record(
                "qa-success", "qa", "READ_WRITE", "SUCCESS", "NOT_VERIFIED", true);
        cache(parsed);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(explicit(Collections.singletonList("qa-success")), false),
                configUser());

        assertCategory(result, "qa-success", "EXPORTABLE");
        assertEquals(1, result.getCounts().get("EXPORTABLE"));
        assertEquals(0, result.getCounts().get("PARSE_FAILED"));
    }

    @Test
    void mixedProductsUseOnlyTheirCompatibleSelectedToolTemplates() throws Exception {
        InfrastructureConnectionVO database = record(
                "qa-database", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true)
                .toBuilder()
                .productType("MYSQL")
                .architectureType("DATABASE")
                .endpointSummary("database.example.test:3306")
                .build();
        InfrastructureConnectionVO redis = record(
                "qa-redis", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true)
                .toBuilder()
                .productType("REDIS")
                .architectureType("CACHE")
                .endpointSummary("redis.example.test:6379")
                .build();
        cache(database, redis);
        InfrastructureExportPreflightRequest preflightRequest = preflight(
                explicit(Arrays.asList("qa-database", "qa-redis")), false);
        preflightRequest.setTemplateKeys(Arrays.asList(
                DeveloperClientTemplateRenderer.dataGripAssistedCopy().key(),
                DeveloperClientTemplateRenderer.redisDesktopAssistedCopy().key()));

        InfrastructureExportPreflightVO preflight = exportService.preflight(
                preflightRequest, configUser());

        assertCategory(preflight, "qa-database", "EXPORTABLE");
        assertCategory(preflight, "qa-redis", "EXPORTABLE");
        assertEquals(1, preflight.getItems().get(0).getCompatibleTemplateCount());
        assertEquals(1, preflight.getItems().get(0).getSkippedTemplateCount());
        assertEquals(1, preflight.getItems().get(1).getCompatibleTemplateCount());
        assertEquals(1, preflight.getItems().get(1).getSkippedTemplateCount());

        InfrastructureExportRequest exportRequest = export(
                explicit(Arrays.asList("qa-database", "qa-redis")), false, null);
        exportRequest.setTemplateKeys(preflightRequest.getTemplateKeys());
        MockHttpServletResponse response = new MockHttpServletResponse();
        exportService.export(exportRequest, response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertTrue(zip.containsKey("tools/qa-database/assisted-copy.txt"));
        assertTrue(zip.containsKey("tools/qa-redis/assisted-copy.txt"));
        JsonNode manifest = new ObjectMapper().readTree(zip.get("manifest.json"));
        assertEquals(2, manifest.path("counts").path("SUCCESS").asInt());
    }

    @Test
    void preflightItemsCarryTheSourceCoordinateThatSeparatesSameNamedConfigs() {
        // 当前快照实测：同一个配置名会跳跃实例和 namespace 重复 6 次，其中 3 次都在 qa。
        // 预检明细表只有 displayName + 环境，这 3 条不同的连接会渲染成完全一样的 3 行，
        // 而用户正是在这张表上确认要不要导出凭据。
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO sameNameElsewhere = record("qa-two", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true)
                .toBuilder()
                .displayName(first.getDisplayName())
                .instanceName("qa2-config-nacos")
                .namespaceName("intl-qa")
                .build();
        cache(first, sameNameElsewhere);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(explicit(Arrays.asList("qa-one", "qa-two")), false), configUser());

        InfrastructureExportPreflightItemVO one = result.getItems().get(0);
        InfrastructureExportPreflightItemVO two = result.getItems().get(1);
        assertEquals(one.getDisplayName(), two.getDisplayName());
        assertEquals(one.getEnvironment(), two.getEnvironment());
        assertEquals("synthetic-instance", one.getInstanceName());
        assertEquals("synthetic-namespace", one.getNamespace());
        assertEquals("qa2-config-nacos", two.getInstanceName());
        assertEquals("intl-qa", two.getNamespace());
        assertNotEquals(
                one.getInstanceName() + "/" + one.getNamespace(),
                two.getInstanceName() + "/" + two.getNamespace());
    }

    @Test
    void missingConfigAuthorityMakesEveryResolvedRecordPermissionDenied() {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first);

        InfrastructureExportPreflightVO result = exportService.preflight(
                preflight(explicit(Collections.singletonList("qa-one")), true), viewUser());

        assertCategory(result, "qa-one", "PERMISSION_DENIED");
        assertTrue(resolver.resolvedIds.isEmpty());
    }

    @Test
    void preflightReportsPerFormatRiskMetadataFromTemplateRegistry() {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first);
        InfrastructureTemplateKey dataGrip = new InfrastructureTemplateKey(
                "DATABASE", "DATAGRIP", "VERSION_PENDING",
                "FIELD_MAP", "ENV_REFERENCE");
        InfrastructureExportPreflightRequest request = preflight(
                explicit(Collections.singletonList("qa-one")), false);
        request.setTemplateKeys(Arrays.asList(SPRING_2312, dataGrip));

        InfrastructureExportPreflightVO result = exportService.preflight(
                request, configUser());

        List<InfrastructureExportFormatRiskVO> risks = result.getFormatRisks();
        assertEquals(2, risks.size());
        assertEquals(dataGrip.toString(), risks.get(0).getFormatKey());
        assertEquals("DATAGRIP", risks.get(0).getTargetTool());
        assertEquals(InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN,
                risks.get(0).getRiskLevel());
        assertFalse(risks.get(0).isContainsShortLivedSecret());
        assertEquals(SPRING_2312.toString(), risks.get(1).getFormatKey());
        assertEquals("SPRING_BOOT", risks.get(1).getTargetTool());
        assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                risks.get(1).getRiskLevel());
        assertFalse(risks.get(1).isContainsShortLivedSecret());
    }

    @Test
    void untrustedRequestIdCannotEnterAuditTextOrBlockPreflight() {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first);
        InfrastructureExportPreflightRequest request = preflight(
                explicit(Collections.singletonList("qa-one")), false);
        request.setRequestId("token=https://credential.example.test");

        InfrastructureExportPreflightVO result = exportService.preflight(
                request, configUser());

        assertEquals("READY", result.getStatus());
        assertNotNull(result.getAuditReceiptId());
    }

    @Test
    void confirmationTokenIsOpaqueBoundShortLivedAndSingleUse() {
        InMemoryCache store = new InMemoryCache();
        InfrastructureExportConfirmationService service = store.service(NOW);
        InfrastructureExportConfirmationService.Binding expected = binding(
                "user-1", "digest-1", SNAPSHOT,
                Collections.singletonList(SPRING_2312.toString()), true);

        String token = service.issue(expected);

        assertFalse(token.contains("user-1"));
        assertFalse(token.contains("digest-1"));
        assertEquals(1, store.values.size());
        String storeKey = store.values.keySet().iterator().next();
        assertNotEquals(token, storeKey);
        assertFalse(String.valueOf(store.values.values().iterator().next())
                .contains(token));

        assertThrows(BizException.class, () -> service.consume(token,
                binding("user-2", "digest-1", SNAPSHOT,
                        Collections.singletonList(SPRING_2312.toString()), true)));

        String validToken = service.issue(expected);
        service.consume(validToken, expected);
        assertThrows(BizException.class, () -> service.consume(validToken, expected));

        String digestToken = service.issue(expected);
        assertThrows(BizException.class, () -> service.consume(digestToken,
                binding("user-1", "digest-2", SNAPSHOT,
                        Collections.singletonList(SPRING_2312.toString()), true)));

        String snapshotToken = service.issue(expected);
        assertThrows(BizException.class, () -> service.consume(snapshotToken,
                binding("user-1", "digest-1", "snapshot-changed",
                        Collections.singletonList(SPRING_2312.toString()), true)));

        String formatToken = service.issue(expected);
        assertThrows(BizException.class, () -> service.consume(formatToken,
                binding("user-1", "digest-1", SNAPSHOT,
                        Collections.singletonList("other-format"), true)));

        String expiredToken = service.issue(expected);
        InfrastructureExportConfirmationService expiredService = store.service(
                NOW.plus(Duration.ofSeconds(61)));
        assertThrows(BizException.class,
                () -> expiredService.consume(expiredToken, expected));
    }

    @Test
    void exportRequestToStringNeverContainsConfirmationToken() {
        InfrastructureExportRequest request = export(
                explicit(Collections.singletonList("qa-one")),
                true, "synthetic-confirmation-token-value");

        assertFalse(request.toString().contains("synthetic-confirmation-token-value"));
    }

    @Test
    void streamsReadableZipWithManifestAndContinuesAfterOneResolverFailure()
            throws Exception {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO failed = record("qa-failed", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO third = record("qa-three", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first, failed, third);
        resolver.failureIds.add("qa-failed");
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Arrays.asList(
                "qa-one", "qa-failed", "qa-three")), false, null),
                response, configUser());

        assertEquals("application/zip", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").contains("attachment"));
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertTrue(zip.containsKey("manifest.json"));
        assertTrue(zip.containsKey("applications/qa-one/bootstrap.properties"));
        assertFalse(zip.keySet().stream().anyMatch(name -> name.contains("qa-failed/")
                && !"manifest.json".equals(name)));
        assertTrue(zip.containsKey("applications/qa-three/bootstrap.properties"));
        JsonNode manifest = new ObjectMapper().readTree(zip.get("manifest.json"));
        assertEquals(3, manifest.path("items").size());
        assertEquals(1, manifest.path("counts").path("FAILED").asInt());
        assertFalse(new String(zip.get("manifest.json"), StandardCharsets.UTF_8)
                .contains("synthetic-password-value"));
        assertTrue(resolver.closedBeforeNext);
    }

    @Test
    void productionWriteAndUnknownAccessNeverCreateSecretEntries() throws Exception {
        InfrastructureConnectionVO productionWrite = record(
                "prod-write", "prd", "RESTRICTED", "READY", "REACHABLE", true);
        InfrastructureConnectionVO productionUnknown = record(
                "prod-unknown", "prd", "QUERY_ONLY", "READY", "REACHABLE", true);
        cache(productionWrite, productionUnknown);
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Arrays.asList(
                "prod-write", "prod-unknown")), true, null),
                response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertFalse(zip.keySet().stream().anyMatch(name -> name.startsWith("secrets/")));
        assertTrue(zip.containsKey("manifest.json"));
    }

    @Test
    void testEnvironmentCredentialExportWritesOnlyPolicyApprovedSecretFields()
            throws Exception {
        // 2026-12-08（2.0.446 仅生产隔离）：测试环境 READ_WRITE 导出 password，READ_ONLY 导出 ro_passwd；
        // 未知/生产环境可写连接绝不生成 secrets/ 文件。
        InfrastructureConnectionVO testWritable = record(
                "qa-writable", "qa", "READ_WRITE", "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO testReadOnly = record(
                "qa-credential", "qa", "READ_ONLY", "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO nullEnvWritable = record(
                "null-env-writable", null, "READ_WRITE", "READY", "REACHABLE", true);
        cache(testWritable, testReadOnly, nullEnvWritable);
        resolver.readOnlyIds.add("qa-credential");
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Arrays.asList(
                "qa-writable", "qa-credential", "null-env-writable")), true, null), response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        String writablePath = "secrets/qa-writable/credentials.properties";
        assertTrue(zip.containsKey(writablePath));
        assertEquals("password=synthetic-password-value",
                new String(zip.get(writablePath), StandardCharsets.UTF_8));
        String roPath = "secrets/qa-credential/credentials.properties";
        assertTrue(zip.containsKey(roPath));
        String credentials = new String(zip.get(roPath), StandardCharsets.UTF_8);
        assertEquals("ro_passwd=synthetic-password-value", credentials);
        assertFalse(credentials.contains("jdbc:synthetic"));
        assertFalse(credentials.contains("credentialMode"));
        assertFalse(zip.containsKey("secrets/null-env-writable/credentials.properties"));
    }

    @Test
    void productionReadOnlyConfirmationIsConsumedBeforeResponseHeadersAreSet()
            throws Exception {
        InfrastructureConnectionVO productionReadOnly = record(
                "prod-read-only", "prd", "READ_ONLY", "READY", "REACHABLE", true);
        cache(productionReadOnly);
        resolver.readOnlyIds.add("prod-read-only");
        org.mockito.Mockito.doThrow(new BizException("confirmation rejected"))
                .when(confirmationService).consume(anyString(), any());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(BizException.class, () -> exportService.export(
                export(explicit(Collections.singletonList("prod-read-only")),
                        true, "opaque-confirmation"),
                response, configUser()));

        assertEquals(null, response.getContentType());
        assertEquals(null, response.getHeader("Content-Disposition"));
        assertEquals(0, response.getContentAsByteArray().length);
        verify(confirmationService).consume(eq("opaque-confirmation"), any());
    }

    @Test
    void confirmedProductionReadOnlyExportWritesOnlyReviewedReadOnlyField()
            throws Exception {
        InfrastructureConnectionVO productionReadOnly = record(
                "prod-read-only", "prd", "READ_ONLY", "READY", "REACHABLE", true);
        cache(productionReadOnly);
        resolver.readOnlyIds.add("prod-read-only");
        when(proofService.currentProof(eq("prod-read-only"), eq("PROD"), any(Instant.class)))
                .thenReturn(PermissionProofFact.provenObserveOnly(
                        Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                        NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)));
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Collections.singletonList(
                "prod-read-only")), true, "opaque-confirmation"),
                response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        String path = "secrets/prod-read-only/credentials.properties";
        assertTrue(zip.containsKey(path));
        assertEquals("ro_passwd=synthetic-password-value",
                new String(zip.get(path), StandardCharsets.UTF_8));
        verify(confirmationService).consume(eq("opaque-confirmation"), any());
        verify(auditLogger).audit(argThat((InfraAuditEvent event) ->
                event.isSuccess()
                        && event.getResource() != null
                        && event.getResource().contains("connection=prod-read-only")
                        && event.getResource().contains("result=ALLOW")
                        && !event.getResource().contains("synthetic-password-value")));
    }

    @Test
    void productionCredentialExportWithoutFreshObserveOnlyProofIsReportedBlocked()
            throws Exception {
        InfrastructureConnectionVO productionReadOnly = record(
                "prod-read-only", "prd", "READ_ONLY", "READY", "REACHABLE", true);
        cache(productionReadOnly);
        resolver.readOnlyIds.add("prod-read-only");
        when(proofService.currentProof(eq("prod-read-only"), eq("PROD"), any(Instant.class)))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Collections.singletonList(
                "prod-read-only")), true, "opaque-confirmation"),
                response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertFalse(zip.keySet().stream().anyMatch(name -> name.startsWith("secrets/")));
        JsonNode manifest = new ObjectMapper().readTree(zip.get("manifest.json"));
        assertEquals(1, manifest.path("counts").path("FAILED").asInt());
        assertEquals("FAILED", manifest.path("items").path(0).path("status").asText());
        assertEquals("PROD_HANDOFF_BLOCKED",
                manifest.path("items").path(0).path("reasonCode").asText());
        assertFalse(new String(zip.get("manifest.json"), StandardCharsets.UTF_8)
                .contains("synthetic-password-value"));
        verify(auditLogger).audit(argThat((InfraAuditEvent event) ->
                !event.isSuccess()
                        && event.getResource() != null
                        && event.getResource().contains("connection=prod-read-only")
                        && event.getResource().contains("result=DENY")
                        && "PROD_HANDOFF_BLOCKED".equals(event.getErrorMsg())));
    }

    @Test
    void productionReadOnlyAnnotatedProfileExportsWithoutFreshObserveOnlyProof()
            throws Exception {
        // 20260921 裁决：分类层发 PROD_READ_ONLY_ANNOTATED 时已用带账号的证明裁决过
        // 写红线（遗留无账号 RW 降级、账号不匹配降级），导出只读制品直接放行。
        InfrastructureConnectionVO annotated = record(
                "prod-annotated", "prd", "READ_ONLY", "READY", "REACHABLE", true)
                .toBuilder()
                .credentialHandoffProfile("PROD_READ_ONLY_ANNOTATED")
                .build();
        cache(annotated);
        resolver.readOnlyIds.add("prod-annotated");
        when(proofService.currentProof(eq("prod-annotated"), eq("PROD"), any(Instant.class)))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Collections.singletonList(
                "prod-annotated")), true, "opaque-confirmation"),
                response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        String path = "secrets/prod-annotated/credentials.properties";
        assertTrue(zip.containsKey(path));
        assertEquals("ro_passwd=synthetic-password-value",
                new String(zip.get(path), StandardCharsets.UTF_8));
    }

    @Test
    void clientDisconnectStopsBeforeResolvingLaterRecords() throws Exception {
        InfrastructureConnectionVO first = record("qa-one", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        InfrastructureConnectionVO second = record("qa-two", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first, second);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getOutputStream()).thenReturn(new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener writeListener) {
            }

            @Override
            public void write(int value) throws IOException {
                throw new IOException("synthetic disconnect");
            }
        });

        assertThrows(BizException.class, () -> exportService.export(
                export(explicit(Arrays.asList("qa-one", "qa-two")), false, null),
                response, configUser()));

        assertEquals(Collections.singletonList("qa-one"), resolver.resolvedIds);
    }

    @Test
    void generatedSizeLimitStillProducesReadableManifest() throws Exception {
        properties.getExport().setMaxBytes(1024);
        InfrastructureConnectionVO first = record("qa-large", "qa", "READ_WRITE",
                "READY", "NOT_VERIFIED", true);
        cache(first);
        MockHttpServletResponse response = new MockHttpServletResponse();

        exportService.export(export(explicit(Collections.singletonList(
                "qa-large")), false, null), response, configUser());

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertTrue(zip.containsKey("manifest.json"));
        JsonNode manifest = new ObjectMapper().readTree(zip.get("manifest.json"));
        assertEquals(1, manifest.path("items").size());
    }

    private InfrastructureConnectionListVO cache(InfrastructureConnectionVO... records) {
        InfrastructureConnectionListVO list = list(SNAPSHOT, Arrays.asList(records));
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : records) {
            locators.put(record.getConnectionId(), locator(record));
        }
        cache.put(discoveryKey(), new CachedSnapshot(list, locators,
                NOW.plus(Duration.ofMinutes(5))));
        return list;
    }

    private InfrastructureConnectionListVO list(
            String snapshotVersion, List<InfrastructureConnectionVO> records) {
        return new InfrastructureConnectionListVO(records, null, Collections.emptyList(),
                NOW.plus(Duration.ofMinutes(5)), false, snapshotVersion,
                NOW, NOW, Collections.emptyList());
    }

    private DiscoveryKey discoveryKey() {
        return new DiscoveryKey(Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), "");
    }

    private InfrastructureConnectionVO record(
            String id, String environment, String accessMode, String parseStatus,
            String connectivityStatus, boolean supportsSpringTemplate) {
        return record(id, environment, accessMode, parseStatus,
                connectivityStatus, supportsSpringTemplate, "SYNTHETIC_PROVIDER");
    }

    private InfrastructureConnectionVO record(
            String id, String environment, String accessMode, String parseStatus,
            String connectivityStatus, boolean supportsSpringTemplate,
            String providerType) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("database", "quotehub");
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .environment(environment)
                .providerType(providerType)
                .regionId("synthetic-region")
                .instanceId("synthetic-instance-id")
                .instanceName("synthetic-instance")
                .namespace("qa")
                .namespaceId("synthetic-namespace-id")
                .namespaceName("synthetic-namespace")
                .group("public")
                .dataId(id + "_conn.properties")
                .configFormat("properties")
                .category("DATABASE")
                .productType("MYSQL")
                .displayName(id)
                .endpointSummary("synthetic-endpoint")
                .principalSummary("synthetic-user")
                .detailFields(details)
                .secretState(SecretState.AVAILABLE)
                .parseStatus(parseStatus)
                .architectureType("DATABASE")
                .accessMode(accessMode)
                .connectivityStatus(connectivityStatus)
                .snapshotVersion(SNAPSHOT)
                .allowedExportFormats(supportsSpringTemplate
                        ? Arrays.asList("SAFE_METADATA_JSON", "SPRING_BOOT_2_3_PROPERTIES")
                        : Collections.singletonList("SAFE_METADATA_JSON"))
                .allowedActions(Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"))
                .build();
    }

    private SourceLocator locator(InfrastructureConnectionVO record) {
        return new SourceLocator(record.getConnectionId(), "source-" + record.getConnectionId(),
                record.getRegionId(), record.getInstanceId(), record.getInstanceName(),
                record.getNamespaceId(), record.getNamespace(), record.getGroup(),
                record.getDataId(), record.getConfigFormat(), record.getCategory(),
                record.getProductType());
    }

    private InfrastructureBatchSelectionRequest explicit(List<String> ids) {
        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.EXPLICIT_IDS);
        selection.setConnectionIds(ids);
        selection.setSnapshotVersion(SNAPSHOT);
        return selection;
    }

    private InfrastructureExportPreflightRequest preflight(
            InfrastructureBatchSelectionRequest selection, boolean includeCredentials) {
        InfrastructureExportPreflightRequest request = new InfrastructureExportPreflightRequest();
        request.setRequestId("request-preflight");
        request.setSelection(selection);
        request.setTemplateKeys(Collections.singletonList(SPRING_2312));
        request.setIncludeCredentials(includeCredentials);
        request.setDeduplicationMode(
                InfrastructureExportDeduplicationMode.SOURCE_REFERENCE);
        return request;
    }

    private InfrastructureExportRequest export(
            InfrastructureBatchSelectionRequest selection,
            boolean includeCredentials,
            String confirmationToken) {
        InfrastructureExportRequest request = new InfrastructureExportRequest();
        request.setRequestId("request-export");
        request.setSelection(selection);
        request.setTemplateKeys(Collections.singletonList(SPRING_2312));
        request.setIncludeCredentials(includeCredentials);
        request.setDeduplicationMode(
                InfrastructureExportDeduplicationMode.SOURCE_REFERENCE);
        request.setConfirmationToken(confirmationToken);
        return request;
    }

    private InfraUser configUser() {
        return user("user-1", Collections.singletonList("infra:connection:config"));
    }

    private InfraUser viewUser() {
        return user("user-2", Collections.singletonList("infra:connection:view"));
    }

    private InfraUser user(String username, List<String> permissions) {
        return new InfraUser((long) Math.abs(username.hashCode()), username,
                new LinkedHashSet<>(permissions));
    }

    private List<String> ids(InfrastructureExportPreflightVO result) {
        List<String> ids = new ArrayList<>();
        for (InfrastructureExportPreflightItemVO item : result.getItems()) {
            ids.add(item.getConnectionId());
        }
        return ids;
    }

    private void assertCategory(
            InfrastructureExportPreflightVO result, String connectionId, String category) {
        InfrastructureExportPreflightItemVO item = result.getItems().stream()
                .filter(candidate -> connectionId.equals(candidate.getConnectionId()))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertEquals(category, item.getCategory());
    }

    private InfrastructureExportConfirmationService.Binding binding(
            String userId, String digest, String snapshotVersion,
            List<String> formats, boolean productionReadOnly) {
        return InfrastructureExportConfirmationService.Binding.builder()
                .userId(userId)
                .selectionDigest(digest)
                .snapshotVersion(snapshotVersion)
                .formats(formats)
                .productionReadOnly(productionReadOnly)
                .build();
    }

    private Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                entries.put(entry.getName(), readAll(input));
            }
        }
        return entries;
    }

    private byte[] readAll(ZipInputStream input) throws Exception {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private final class RecordingResolver implements InfrastructureConnectionResolver {
        private final Set<String> failureIds = new LinkedHashSet<>();
        private final Set<String> readOnlyIds = new LinkedHashSet<>();
        private final List<String> resolvedIds = new ArrayList<>();
        private final AtomicReference<ResolvedInfrastructureConnection> previous =
                new AtomicReference<>();
        private boolean closedBeforeNext = true;

        @Override
        public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
            return Collections.emptyList();
        }

        @Override
        public <T> T withResolvedConnection(
                SourceLocator source,
                java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
            ResolvedInfrastructureConnection earlier = previous.get();
            if (earlier != null && earlier.supportsReveal("password")) {
                closedBeforeNext = false;
            }
            resolvedIds.add(source.getConnectionId());
            if (failureIds.contains(source.getConnectionId())) {
                throw new BizException("synthetic resolver failure");
            }
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("credentialMode", readOnlyIds.contains(source.getConnectionId())
                    ? "READ_ONLY_PREFIX" : "STANDARD");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put(readOnlyIds.contains(source.getConnectionId())
                    ? "ro_passwd" : "password", "synthetic-password-value");
            Map<String, String> copies = new LinkedHashMap<>();
            copies.put(readOnlyIds.contains(source.getConnectionId())
                    ? "READ_ONLY_PROPERTIES" : "CONNECTION_URL", "jdbc:synthetic");
            ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                    source, source.getDataId(), "synthetic-endpoint", "synthetic-user",
                    SecretState.AVAILABLE, "READY", null, safe, secrets, copies);
            previous.set(resolved);
            try {
                return callback.apply(resolved);
            } finally {
                resolved.close();
            }
        }
    }

    /** 内存版 {@link InfrastructureCache}：set/getAndDelete（读即删）语义与宿主 Redis adapter 对齐。
     *  值按生产路径落 JSON 字符串，保证确认 token 不透出（供 SAFE 断言直读）。 */
    private static final class InMemoryCache implements InfrastructureCache {
        private final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public void set(String key, String value, long ttlSeconds) {
            values.put(key, value);
        }

        @Override
        public String getAndDelete(String key) {
            return values.remove(key);
        }

        private InfrastructureExportConfirmationService service(Instant now) {
            return new InfrastructureExportConfirmationService(
                    this, new SecureRandom(), new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));
        }
    }
}
