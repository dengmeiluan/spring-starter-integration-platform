package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVerificationHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureConnectionServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-07-18T00:00:00Z");

    /** detail_json 唯一序列化边界（无状态，测试共享单例）；与 MirroringDocMapper 配套。 */
    private static final InfrastructureConnectionSnapshotCodec CODEC =
            new InfrastructureConnectionSnapshotCodec(new ObjectMapper());

    /** 构造镜像投影 stub：与被测 service 共享同一 cache/clock（投影行集 = 缓存快照行集）。 */
    private static InfrastructureConnectionSearchDocMapper mirroring(
            InfrastructureConnectionSnapshotCache cache, Clock clock) {
        return new MirroringDocMapper(cache, CODEC, clock);
    }

    @Test
    void listExposesCompleteSafeWorkbenchContractAndBackendOwnedOptions() {
        Fixture fixture = fixture(false);

        InfrastructureConnectionListVO result =
                fixture.service.list(new InfrastructureConnectionQuery());
        InfrastructureConnectionVO record = result.getRecords().get(0);

        assertEquals("uat", record.getEnvironment());
        assertEquals("ALIYUN_MSE", record.getProviderType());
        assertEquals("https://nacos.example.test", record.getNacosServerAddress());
        assertEquals("namespace-uat-id", record.getNamespaceId());
        assertEquals("UAT namespace", record.getNamespaceName());
        assertEquals("DATABASE", record.getArchitectureType());
        assertEquals("READ_ONLY", record.getAccessMode());
        assertEquals("NOT_VERIFIED", record.getConnectivityStatus());
        assertEquals(null, record.getReasonCode());
        assertEquals(result.getSnapshotVersion(), record.getSnapshotVersion());
        assertEquals(NOW, record.getSourceUpdatedAt());
        assertFalse(record.isStale());
        assertTrue(record.getAllowedExportFormats().contains(
                "SPRING_BOOT_2_3_PROPERTIES"));
        assertTrue(record.getAllowedActions().contains("COPY_NACOS_COORDINATES"));

        assertEquals(Collections.singletonList("uat"),
                result.getOptions().getEnvironments());
        assertEquals(Collections.singletonList("ALIYUN_MSE"),
                result.getOptions().getProviderTypes());
        assertEquals(Collections.singletonList("DATABASE"),
                result.getOptions().getArchitectureTypes());
        assertEquals(Collections.singletonList("READ_ONLY"),
                result.getOptions().getAccessModes());
        assertEquals(Collections.singletonList("SUCCESS"),
                result.getOptions().getParseStatuses());
        assertEquals(Collections.singletonList("NOT_VERIFIED"),
                result.getOptions().getConnectivityStatuses());
        assertEquals(Arrays.asList(
                        "NACOS_COORDINATES", "SAFE_METADATA_JSON",
                        "SPRING_BOOT_2_3_PROPERTIES"),
                result.getOptions().getExportFormats());
        assertTrue(result.getSnapshotVersion().startsWith("snapshot-"));
        assertEquals(NOW, result.getLastAttemptAt());
        assertEquals(NOW, result.getLastSuccessfulRefreshAt());
        assertEquals(1, result.getSourceStatuses().size());
        assertTrue(result.getSourceStatuses().get(0).isConfigured());
        assertTrue(result.getSourceStatuses().get(0).isAvailable());
        assertEquals(1, result.getSourceStatuses().get(0).getRecordCount());
        assertFalse(result.toString().contains("synthetic-readonly-secret"));
        assertFalse(result.toString().contains(fixture.gateway.content));
    }

    @Test
    void sourceHealthAggregatesConfigRecordsByProviderInstanceAndNamespace() {
        Fixture fixture = fixture(true);

        InfrastructureConnectionListVO result =
                fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(2, result.getRecords().size());
        assertEquals(1, result.getSourceStatuses().size());
        assertEquals(2, result.getSourceStatuses().get(0).getRecordCount());
        assertTrue(result.getSourceStatuses().get(0).getSourceDisplayName()
                .contains("UAT namespace"));
    }

    @Test
    void listCachesOnlyMaskedDataAndRevealAndCopyAlwaysFetchFreshContent() {
        Fixture fixture = fixture(false);

        InfrastructureConnectionListVO first = fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(1, first.getRecords().size());
        assertFalse(first.isFromCache());
        assertEquals(NOW.plusSeconds(60), first.getCacheExpiresAt());
        assertFalse(first.toString().contains("fake-secret"));
        assertFalse(first.toString().contains(fixture.gateway.content));
        assertEquals(1, fixture.gateway.contentReadCount);
        String connectionId = first.getRecords().get(0).getConnectionId();

        InfrastructureConnectionListVO cached = fixture.service.list(new InfrastructureConnectionQuery());
        assertTrue(cached.isFromCache());
        assertEquals(first.getRecords(), cached.getRecords());
        assertEquals(1, fixture.gateway.contentReadCount);

        assertEquals(Collections.singletonList("ro_passwd"),
                capabilityNames(first.getRecords().get(0), "getAllowedRevealFields"));
        assertEquals(Collections.singletonList("READ_ONLY_PROPERTIES"),
                capabilityNames(first.getRecords().get(0), "getAllowedCopyFormats"));
        InfrastructureSecretVO revealed = fixture.service.reveal(connectionId, "ro_passwd");
        assertEquals("synthetic-readonly-secret", revealed.getValue());
        assertEquals(NOW.plusSeconds(30), revealed.getExpiresAt());
        assertEquals(2, fixture.gateway.contentReadCount);

        InfrastructureSecretVO copied = fixture.service.copy(connectionId, "READ_ONLY_PROPERTIES");
        assertEquals("ro_host=readonly-db.test\\:3306\n"
                + "ro_user=synthetic-readonly-user\n"
                + "ro_passwd=synthetic-readonly-secret", copied.getValue());
        assertEquals(NOW.plusSeconds(30), copied.getExpiresAt());
        assertEquals(3, fixture.gateway.contentReadCount);
        assertFalse(String.valueOf(fixture.cache).contains("synthetic-readonly-secret"));
    }

    @Test
    void successfulCompletionTimeStartsCacheRevealAndCopyTtls() {
        Fixture fixture = fixture(false);
        fixture.gateway.onDiscovery = () -> fixture.clock.advanceSeconds(61);

        InfrastructureConnectionListVO listed = fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(fixture.clock.instant().plusSeconds(60), listed.getCacheExpiresAt());
        assertTrue(fixture.service.list(new InfrastructureConnectionQuery()).isFromCache());
        String connectionId = listed.getRecords().get(0).getConnectionId();

        fixture.gateway.onContentRead = () -> fixture.clock.advanceSeconds(31);
        InfrastructureSecretVO revealed = fixture.service.reveal(connectionId, "ro_passwd");
        assertEquals(fixture.clock.instant().plusSeconds(30), revealed.getExpiresAt());

        fixture.gateway.onContentRead = () -> fixture.clock.advanceSeconds(31);
        InfrastructureSecretVO copied = fixture.service.copy(connectionId, "READ_ONLY_PROPERTIES");
        assertEquals(fixture.clock.instant().plusSeconds(30), copied.getExpiresAt());
        assertEquals(3, fixture.gateway.contentReadCount);
    }

    @ParameterizedTest(name = "cacheSeconds={0}")
    @MethodSource("nonPositiveTtls")
    void nonPositiveCacheTtlFailsWithFixedError(int cacheSeconds) {
        Fixture fixture = fixture(false);
        fixture.properties.setCacheSeconds(cacheSeconds);

        BizException exception = assertThrows(BizException.class,
                () -> fixture.service.list(new InfrastructureConnectionQuery()));

        assertEquals("基础设施有效期配置无效", exception.getMessage());
    }

    @Test
    void nonPositiveRevealOrCopyTtlFailsBeforeFreshContentRead() {
        Fixture revealFixture = fixture(false);
        String revealId = revealFixture.service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0).getConnectionId();
        revealFixture.properties.setRevealSeconds(0);

        BizException revealError = assertThrows(BizException.class,
                () -> revealFixture.service.reveal(revealId, "password"));
        assertEquals("基础设施有效期配置无效", revealError.getMessage());
        assertEquals(1, revealFixture.gateway.contentReadCount);

        Fixture copyFixture = fixture(false);
        String copyId = copyFixture.service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0).getConnectionId();
        copyFixture.properties.setRevealSeconds(-1);

        BizException copyError = assertThrows(BizException.class,
                () -> copyFixture.service.copy(copyId, "USERNAME_PASSWORD"));
        assertEquals("基础设施有效期配置无效", copyError.getMessage());
        assertEquals(1, copyFixture.gateway.contentReadCount);
    }

    @Test
    void cacheAndSecretExpiryOverflowFailWithFixedError() {
        Fixture cacheFixture = fixture(false);
        cacheFixture.clock.set(Instant.MAX.minusSeconds(1));

        BizException cacheError = assertThrows(BizException.class,
                () -> cacheFixture.service.list(new InfrastructureConnectionQuery()));
        assertEquals("基础设施有效期配置无效", cacheError.getMessage());

        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRevealSeconds(30);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", "mysql_conn.properties", "properties",
                "DATABASE", "MYSQL");
        InfrastructureConnectionListVO emptyList = new InfrastructureConnectionListVO(
                Collections.emptyList(), null, Collections.emptyList(), Instant.MAX, false);
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        locators.put(source.getConnectionId(), source);
        cache.put(new InfrastructureConnectionSnapshotCache.DiscoveryKey(
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), ""),
                new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                        emptyList, locators, Instant.MAX));
        AtomicInteger resolveCount = new AtomicInteger();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.emptyList();
            }

            @SuppressWarnings("unchecked")
            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                resolveCount.incrementAndGet();
                return (T) "secret-marker";
            }
        };
        InfrastructureConnectionService service = new InfrastructureConnectionServiceImpl(
                resolver, cache, properties, policy,
                new MutableClock(Instant.MAX.minusSeconds(1)),
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier());

        BizException secretError = assertThrows(BizException.class,
                () -> service.reveal(source.getConnectionId(), "password"));
        assertEquals("基础设施有效期配置无效", secretError.getMessage());
        assertFalse(secretError.getMessage().contains("secret-marker"));
        assertEquals(1, resolveCount.get());
    }

    @Test
    void unknownTypesRemainMetadataOnlyAndNeverFetchContent() {
        Fixture fixture = fixture(true);

        InfrastructureConnectionListVO result = fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(2, result.getRecords().size());
        assertEquals(Arrays.asList("MYSQL", "UNKNOWN"), result.getRecords().stream()
                .map(record -> record.getProductType()).collect(Collectors.toList()));
        assertEquals("UNKNOWN", result.getRecords().get(1).getParseStatus());
        assertEquals("UNSUPPORTED", result.getRecords().get(1).getSecretState().name());
        assertEquals(1, fixture.gateway.contentReadCount);

        BizException exception = assertThrows(BizException.class,
                () -> fixture.service.reveal(result.getRecords().get(1).getConnectionId(), "password"));
        assertEquals("该基础设施类型尚未适配", exception.getMessage());
        BizException copyException = assertThrows(BizException.class,
                () -> fixture.service.copy(result.getRecords().get(1).getConnectionId(), "PROPERTIES"));
        assertEquals("该基础设施类型尚未适配", copyException.getMessage());
        assertEquals(1, fixture.gateway.contentReadCount);
    }

    @Test
    void recognizedRabbitMqTypeReadsConfigurationBodyAfterAdaptation() {
        AtomicInteger contentReads = new AtomicInteger();
        InfrastructureConnectionResolver resolver = recognizedMetadataOnlyResolver(contentReads);
        InfrastructureConnectionServiceImpl service = service(resolver);

        InfrastructureConnectionVO record = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("RABBITMQ", record.getProductType());
        assertEquals("SUCCESS", record.getParseStatus());
        assertEquals(null, record.getWarning());
        assertEquals(1, contentReads.get());
    }

    @Test
    void recognizedRabbitMqTypeProcessesRevealRequestThroughTheResolvedConnection() {
        AtomicInteger contentReads = new AtomicInteger();
        InfrastructureConnectionResolver resolver = recognizedMetadataOnlyResolver(contentReads);
        InfrastructureConnectionServiceImpl service = service(resolver);
        String connectionId = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0).getConnectionId();

        // 未登记来源环境为 null，按 Fail-Closed 生产域隔离，抛出 403 WRITABLE_SECRET_UI_FORBIDDEN。
        WritableSecretAccessDeniedException exception = assertThrows(
                WritableSecretAccessDeniedException.class,
                () -> service.reveal(connectionId, "password"));

        assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                exception.getErrorCode());
        assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                exception.getMessage());
        assertEquals(2, contentReads.get());
    }

    @Test
    void freshSuccessfulSnapshotRestoresOnlyTheMatchingRecentAuditConclusion() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator source = new SourceLocator(
                "connection-audit", "source-audit", "cn-test", "mse-test", "mse-test",
                "namespace-id", "uat", "public", "mysql_audit_conn.properties",
                "properties", "DATABASE", "MYSQL");
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                try (ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                        locator, "Synthetic database", "db.example.test:3306", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("host", "db.example.test"),
                        Collections.singletonMap("password", "synthetic-secret"),
                        Collections.emptyMap())) {
                    return callback.apply(resolved);
                }
            }
        };
        InfrastructureVerificationAuditService auditService =
                mock(InfrastructureVerificationAuditService.class);
        when(auditService.restore(any(ResolvedInfrastructureConnection.class), eq(NOW)))
                .thenReturn(Optional.of(InfrastructureVerificationAuditService.RestoredVerification.of(
                        "REACHABLE", null, 8L, NOW.minusSeconds(30), NOW.plusSeconds(3600))));
        InfrastructureConnectionSnapshotCache auditCache =
                new InfrastructureConnectionSnapshotCache();
        MutableClock auditClock = new MutableClock(NOW);
        InfrastructureConnectionService service = new InfrastructureConnectionServiceImpl(
                resolver, auditCache, properties, policy, auditClock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), auditService,
                InfrastructureConnectionSnapshotStore.noOp(), null, null, null,
                mirroring(auditCache, auditClock), CODEC, null);

        InfrastructureConnectionVO record = service.refresh(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("REACHABLE", record.getConnectivityStatus());
        assertEquals("RECENT_AUDIT", record.getVerificationOrigin());
        assertEquals(NOW.plusSeconds(3600), record.getVerificationReusableUntil());
    }

    @Test
    void verificationHistoryUsesOnlyTheServerResolvedSourceKey() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator source = new SourceLocator(
                "connection-history", "server-derived-source-key", "cn-test", "mse-test", "mse-test",
                "namespace-id", "uat", "public", "mysql_history_conn.properties",
                "properties", "DATABASE", "MYSQL");
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                try (ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                        locator, "Synthetic database", "db.example.test:3306", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("host", "db.example.test"),
                        Collections.singletonMap("password", "synthetic-secret"),
                        Collections.emptyMap())) {
                    return callback.apply(resolved);
                }
            }
        };
        InfrastructureVerificationAuditService auditService =
                mock(InfrastructureVerificationAuditService.class);
        InfrastructureVerificationHistoryResultVO expected =
                new InfrastructureVerificationHistoryResultVO(
                        Collections.singletonList(InfrastructureConnectionVerificationHistoryVO.builder()
                        .connectivityStatus("REACHABLE")
                        .verifiedAt(NOW.minusSeconds(30))
                        .sourceLabel("ALIYUN_MSE / uat / MYSQL")
                        .build()), "AVAILABLE", null);
        when(auditService.history("server-derived-source-key")).thenReturn(expected);
        InfrastructureConnectionSnapshotCache historyCache =
                new InfrastructureConnectionSnapshotCache();
        MutableClock historyClock = new MutableClock(NOW);
        InfrastructureConnectionService service = new InfrastructureConnectionServiceImpl(
                resolver, historyCache, properties, policy, historyClock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), auditService,
                InfrastructureConnectionSnapshotStore.noOp(), null, null, null,
                mirroring(historyCache, historyClock), CODEC, null);
        service.refresh(new InfrastructureConnectionQuery());

        assertEquals(expected, service.verificationHistory("connection-history"));
        verify(auditService).history("server-derived-source-key");
    }

    @Test
    void newlyAdaptedProductsResolveTheirConfigurationBodies() {
        for (String product : Arrays.asList(
                "ORACLE", "SQLSERVER", "MILVUS", "OSS",
                "CANAL", "KETTLEPACK", "DINGTALK")) {
            AtomicInteger contentReads = new AtomicInteger();
            SourceLocator source = new SourceLocator(
                    "connection-" + product, "source-" + product,
                    "cn-test", "instance-id", "mse-test",
                    "namespace-id", "uat", "public",
                    product.toLowerCase() + "_synthetic_conn.properties",
                    "properties", "SYNTHETIC", product);
            InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
                @Override
                public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                    return Collections.singletonList(source);
                }

                @Override
                public <T> T withResolvedConnection(
                        SourceLocator locator,
                        Function<ResolvedInfrastructureConnection, T> callback) {
                    contentReads.incrementAndGet();
                    return callback.apply(new ResolvedInfrastructureConnection(
                            source, "Synthetic connection", "service.example.test:1234",
                            "synthetic-user", SecretState.MISSING, "SUCCESS", null,
                            Collections.singletonMap("credentialMode", "STANDARD_HOST_PORT"),
                            Collections.emptyMap(), Collections.emptyMap()));
                }
            };

            InfrastructureConnectionVO record = service(resolver)
                    .list(new InfrastructureConnectionQuery()).getRecords().get(0);

            assertEquals("SUCCESS", record.getParseStatus(), product);
            assertEquals(1, contentReads.get(), product);
        }
    }

    @Test
    void expiryUnknownIdAndUnknownSelectorsFailSafelyWithFreshReadAccounting() {
        Fixture fixture = fixture(false);
        String connectionId = fixture.service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0).getConnectionId();
        assertEquals(1, fixture.gateway.contentReadCount);

        BizException unknownField = assertThrows(BizException.class,
                () -> fixture.service.reveal(connectionId, "PASSWORD"));
        assertEquals("秘密字段不可用", unknownField.getMessage());
        assertEquals(2, fixture.gateway.contentReadCount);
        BizException unknownFormat = assertThrows(BizException.class,
                () -> fixture.service.copy(connectionId, "password"));
        assertEquals("复制格式不受支持", unknownFormat.getMessage());
        assertEquals(3, fixture.gateway.contentReadCount);

        BizException unknownId = assertThrows(BizException.class,
                () -> fixture.service.reveal("missing-connection", "password"));
        assertEquals("连接不存在或已过期", unknownId.getMessage());
        assertFalse(unknownId.getMessage().contains("missing-connection"));
        assertEquals(3, fixture.gateway.contentReadCount);

        fixture.clock.advanceSeconds(61);
        BizException expired = assertThrows(BizException.class,
                () -> fixture.service.copy(connectionId, "USERNAME_PASSWORD"));
        assertEquals("连接不存在或已过期", expired.getMessage());
        assertEquals(3, fixture.gateway.contentReadCount);
    }

    @Test
    void standardTestDatabaseSecretsExposeReviewedCapabilitiesWithFreshReads() {
        // 2026-12-08（2.0.446 仅生产隔离）：白名单内 uat 测试库恢复已评审的密码展示与复制能力
        Fixture standard = fixture(false);
        standard.gateway.content = "url=jdbc:mysql://mysql.test:3306/demo\n"
                + "username=synthetic-standard-user\npassword=synthetic-standard-secret\n";

        InfrastructureConnectionListVO listed =
                standard.service.list(new InfrastructureConnectionQuery());
        String connectionId = listed.getRecords().get(0).getConnectionId();

        assertEquals(Collections.singletonList("password"), capabilityNames(
                listed.getRecords().get(0), "getAllowedRevealFields"));
        assertEquals(Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD"),
                capabilityNames(listed.getRecords().get(0), "getAllowedCopyFormats"));
        assertFalse(listed.toString().contains("synthetic-standard-secret"));
        assertEquals("synthetic-standard-secret",
                standard.service.reveal(connectionId, "password").getValue());
        assertTrue(standard.service.copy(connectionId, "USERNAME_PASSWORD").getValue()
                .contains("synthetic-standard-secret"));
        assertEquals(3, standard.gateway.contentReadCount);
        assertFalse(String.valueOf(standard.cache).contains("synthetic-standard-secret"));
    }

    @Test
    void readOnlyCapabilitiesUseExactNamesAndCannotAuthorizeStandardSelectors() {
        Fixture fixture = fixture(false);
        String connectionId = fixture.service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0).getConnectionId();

        assertEquals("秘密字段不可用", assertThrows(BizException.class,
                () -> fixture.service.reveal(connectionId, "password")).getMessage());
        assertEquals("复制格式不受支持", assertThrows(BizException.class,
                () -> fixture.service.copy(connectionId, "USERNAME_PASSWORD")).getMessage());
        assertEquals("秘密字段不可用", assertThrows(BizException.class,
                () -> fixture.service.reveal(connectionId, "RO_PASSWD")).getMessage());
    }

    @Test
    void keywordQueriesShareOneFullSnapshotAndRefreshRebuildsIt() {
        Fixture fixture = fixture(true);
        InfrastructureConnectionQuery mysql = query("mysql");
        InfrastructureConnectionQuery custom = query("custom");

        InfrastructureConnectionListVO firstMysql = fixture.service.list(mysql);
        InfrastructureConnectionListVO firstCustom = fixture.service.list(custom);

        assertFalse(firstMysql.isFromCache());
        assertTrue(firstCustom.isFromCache());
        assertEquals(1, firstMysql.getRecords().size());
        assertEquals("mysql_conn.properties", firstMysql.getRecords().get(0).getDataId());
        assertEquals(1, firstCustom.getRecords().size());
        assertEquals("custom_conn.yaml", firstCustom.getRecords().get(0).getDataId());
        assertEquals(1, fixture.gateway.discoveryCount);
        assertEquals(1, fixture.gateway.contentReadCount);

        InfrastructureConnectionListVO refreshed = fixture.service.refresh(mysql);
        assertFalse(refreshed.isFromCache());
        assertEquals(2, fixture.gateway.discoveryCount);
        assertEquals(2, fixture.gateway.contentReadCount);
        InfrastructureConnectionListVO cachedCustom = fixture.service.list(custom);
        assertTrue(cachedCustom.isFromCache());
        assertEquals(refreshed.getSnapshotVersion(), cachedCustom.getSnapshotVersion());
        assertEquals(2, fixture.gateway.discoveryCount);
    }

    @Test
    void filteredRefreshPublishesFullSnapshotBeforeProjectingResponse() {
        Fixture fixture = fixture(true);

        InfrastructureConnectionListVO filtered = fixture.service.refresh(query("custom"));

        assertEquals(1, filtered.getRecords().size());
        assertEquals("custom_conn.yaml", filtered.getRecords().get(0).getDataId());
        assertEquals(1, fixture.gateway.discoveryCount);
        assertEquals(1, fixture.gateway.contentReadCount);

        InfrastructureConnectionListVO full =
                fixture.service.list(new InfrastructureConnectionQuery());
        assertTrue(full.isFromCache());
        assertEquals(2, full.getRecords().size());
        assertEquals(filtered.getSnapshotVersion(), full.getSnapshotVersion());
        assertEquals(1, fixture.gateway.discoveryCount);
        assertEquals(1, fixture.gateway.contentReadCount);
    }

    @ParameterizedTest(name = "{0}, invalidFirst={2}")
    @MethodSource("blankFilterOrderCases")
    void nullAndBlankOnlyFiltersShareColdAndWarmNoFilterSemantics(
            String field,
            BiConsumer<InfrastructureConnectionQuery, List<String>> setter,
            boolean invalidFirst) {
        Fixture fixture = fixture(false);
        InfrastructureConnectionQuery empty = new InfrastructureConnectionQuery();
        InfrastructureConnectionQuery invalid = new InfrastructureConnectionQuery();
        List<String> invalidValues = new ArrayList<>(Arrays.asList(null, " ", "\t", " "));
        setter.accept(invalid, invalidValues);

        InfrastructureConnectionListVO first = fixture.service.list(invalidFirst ? invalid : empty);
        InfrastructureConnectionListVO second = fixture.service.list(invalidFirst ? empty : invalid);

        assertEquals(1, first.getRecords().size());
        assertEquals(1, second.getRecords().size());
        assertFalse(first.isFromCache());
        assertTrue(second.isFromCache());
        assertEquals(1, fixture.gateway.discoveryCount);
        assertEquals(Arrays.asList(null, " ", "\t", " "), invalidValues);
    }

    @ParameterizedTest(name = "backend filter {0}")
    @MethodSource("backendOwnedFilterCases")
    void backendOwnedFiltersAreAppliedToEnrichedRecords(
            String field,
            BiConsumer<InfrastructureConnectionQuery, List<String>> setter,
            String matchingValue) {
        Fixture fixture = fixture(false);
        InfrastructureConnectionQuery matching = new InfrastructureConnectionQuery();
        setter.accept(matching, Collections.singletonList(matchingValue));
        InfrastructureConnectionQuery missing = new InfrastructureConnectionQuery();
        setter.accept(missing, Collections.singletonList("does-not-match"));

        assertEquals(1, fixture.service.list(matching).getRecords().size(), field);
        assertTrue(fixture.service.list(missing).getRecords().isEmpty(), field);
    }

    /**
     * Task 8 契约：accessModes/exportFormats 等非投影维度不再由 list() 下推 SQL，
     * 其筛选语义由批量选择链路（InfrastructureBatchSelectionResolver.resolveFiltered）
     * 以 {@code InfrastructureConnectionServiceImpl.matches} 内存匹配兜底——
     * 此处直接锁定该兜底路径的筛选正确性（matching 命中 / missing 排除）。
     */
    @Test
    void nonProjectedFilterDimensionsRemainMatchableForBatchSelection() {
        InfrastructureConnectionVO record = InfrastructureConnectionVO.builder()
                .connectionId("conn-fallback")
                .accessMode("READ_ONLY")
                .allowedExportFormats(Collections.singletonList("SPRING_BOOT_2_3_PROPERTIES"))
                .build();
        InfrastructureConnectionQuery matchingAccessMode = new InfrastructureConnectionQuery();
        matchingAccessMode.setAccessModes(Collections.singletonList("READ_ONLY"));
        assertTrue(InfrastructureConnectionServiceImpl.matches(matchingAccessMode, record));
        InfrastructureConnectionQuery missingAccessMode = new InfrastructureConnectionQuery();
        missingAccessMode.setAccessModes(Collections.singletonList("READ_WRITE"));
        assertFalse(InfrastructureConnectionServiceImpl.matches(missingAccessMode, record));

        InfrastructureConnectionQuery matchingFormat = new InfrastructureConnectionQuery();
        matchingFormat.setExportFormats(
                Collections.singletonList("SPRING_BOOT_2_3_PROPERTIES"));
        assertTrue(InfrastructureConnectionServiceImpl.matches(matchingFormat, record));
        InfrastructureConnectionQuery missingFormat = new InfrastructureConnectionQuery();
        missingFormat.setExportFormats(Collections.singletonList("DEV_CLIENT_PROPERTIES"));
        assertFalse(InfrastructureConnectionServiceImpl.matches(missingFormat, record));
    }

    /**
     * I-1 算术路径：pageNum=2/pageSize=20 → offset=(2-1)*20=20 经 MirroringDocMapper
     * 捕获断言（非首页偏移下推投影检索）；pageNum &gt; MAX_PAGE_NUM(10_000) 在
     * list() 即拒绝（对齐资源侧 INVALID_REQUEST 先例——防 offset int 溢出变负 →
     * PG 负 OFFSET 500）。
     */
    /**
     * 2.0.32 KPI 口径：scopeSummary 为筛选范围（分页前）聚合——此前前端 KPI 只能
     * 统计当前页 records，与 total/分段器口径分裂（"本页 100" vs "全部 289"）。
     * 服务端在投影分页同一 where 下对全量命中做四类计数（连接体量小，全量
     * 复算可承受；超阈值降级为 null，前端回退本页口径并如实标注）。
     */
    @Test
    void listReturnsFilterScopeSummaryBeyondCurrentPage() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionQuery smallPage = new InfrastructureConnectionQuery();
        smallPage.setPageNum(1);
        smallPage.setPageSize(1);

        InfrastructureConnectionListVO result = fixture.service.list(smallPage);

        assertEquals(1, result.getRecords().size());
        assertNotNull(result.getScopeSummary(), "scopeSummary 应随列表返回");
        assertEquals(result.getTotal(), result.getScopeSummary().getTotal(),
                "scopeSummary.total 必须是分页前筛选命中总数，不是当前页大小");
    }

    @Test
    void listSecondPageComputesOffsetTwentyAndOverflowPageIsRejected() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionQuery secondPage = new InfrastructureConnectionQuery();
        secondPage.setPageNum(2);
        secondPage.setPageSize(20);

        InfrastructureConnectionListVO result = fixture.service.list(secondPage);

        // Plan2-C0：scopeSummary 改走 selectScopeSummary 聚合（无 offset 语义）——
        // selectPage 只剩本页一次，偏移序列回归单元素 [页偏移]
        assertEquals(Collections.singletonList(Integer.valueOf(20)),
                fixture.docMapper.observedOffsets);
        // 第 2 页超出单条记录集 → 空页，但 total 仍为筛选命中总数
        assertTrue(result.getRecords().isEmpty());
        assertEquals(1L, result.getTotal());

        InfrastructureConnectionQuery overflow = new InfrastructureConnectionQuery();
        overflow.setPageNum(10_001);
        assertEquals("分页页码超出上限", assertThrows(BizException.class,
                () -> fixture.service.list(overflow)).getMessage());
    }

    @Test
    void coldFacetReadsRunConcurrentlyOnVirtualThreads() throws Exception {
        Fixture fixture = fixture(false);
        CountDownLatch started = new CountDownLatch(5);
        CountDownLatch release = new CountDownLatch(1);
        fixture.docMapper.beforeFacetRead = () -> {
            assertTrue(Thread.currentThread().isVirtual(), "facet reads use virtual threads");
            started.countDown();
            awaitReadRelease(release);
        };
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<InfrastructureConnectionListVO> result = caller.submit(
                    () -> fixture.service.list(new InfrastructureConnectionQuery()));

            assertTrue(started.await(2, TimeUnit.SECONDS),
                    "all five cold facet GROUP BY reads should overlap");
            release.countDown();
            assertNotNull(result.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    void projectionCountAndPageReadsRunConcurrently() throws Exception {
        Fixture fixture = fixture(false);
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        Runnable beforeRead = () -> {
            started.countDown();
            awaitReadRelease(release);
        };
        fixture.docMapper.beforeCountRead = beforeRead;
        fixture.docMapper.beforePageRead = beforeRead;
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<InfrastructureConnectionListVO> result = caller.submit(
                    () -> fixture.service.list(new InfrastructureConnectionQuery()));

            assertTrue(started.await(2, TimeUnit.SECONDS),
                    "count and page reads should overlap");
            release.countDown();
            assertNotNull(result.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    void parallelReadsRetainCancellationAndInteractiveReadContexts() {
        Fixture fixture = fixture(false);
        InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.create();
        Runnable assertContext = () -> {
            assertSame(token, InfrastructureCancelContext.current());
            assertTrue(io.github.dengmeiluan.infra.config.InfrastructureReadRoute.interactive());
        };
        fixture.docMapper.beforeCountRead = assertContext;
        fixture.docMapper.beforePageRead = assertContext;
        fixture.docMapper.beforeFacetRead = assertContext;
        io.github.dengmeiluan.infra.config.InfrastructureReadRoute.enter();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(token)) {
            assertNotNull(fixture.service.list(new InfrastructureConnectionQuery()));
        } finally {
            io.github.dengmeiluan.infra.config.InfrastructureReadRoute.exit();
        }
    }

    @Test
    void cancelledProjectionReadPropagatesWithoutStoreFailureFallback() {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        var cancelled = new java.util.concurrent.CancellationException("canceling statement on request cancellation");
        fixture.docMapper.beforeCountRead = () -> { throw cancelled; };

        assertSame(cancelled, assertThrows(java.util.concurrent.CancellationException.class,
                () -> fixture.service.list(new InfrastructureConnectionQuery())));
    }

    @Test
    void cancelledFacetReadPropagatesWithoutStoreFailureFallback() {
        Fixture fixture = fixture(false);
        var cancelled = new java.util.concurrent.CancellationException("canceling statement on request cancellation");
        fixture.docMapper.beforeFacetRead = () -> { throw cancelled; };

        assertSame(cancelled, assertThrows(java.util.concurrent.CancellationException.class,
                () -> fixture.service.list(new InfrastructureConnectionQuery())));
    }

    @Test
    void cancellingProjectionRequestInterruptsOutstandingReads() throws Exception {
        Fixture fixture = fixture(false);
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch finished = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        Runnable beforeRead = () -> {
            started.countDown();
            try {
                awaitReadRelease(release);
            } finally {
                finished.countDown();
            }
        };
        fixture.docMapper.beforeCountRead = beforeRead;
        fixture.docMapper.beforePageRead = beforeRead;
        InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.create();
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<?> result = caller.submit(() -> {
                try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(token)) {
                    assertThrows(java.util.concurrent.CancellationException.class,
                            () -> fixture.service.list(new InfrastructureConnectionQuery()));
                }
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));

            token.cancel("request cancelled");

            result.get(2, TimeUnit.SECONDS);
            assertTrue(finished.await(2, TimeUnit.SECONDS), "both reads should be interrupted");
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    private static void awaitReadRelease(CountDownLatch release) {
        try {
            if (!release.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("projection read was not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("projection read interrupted");
        }
    }

    /**
     * I-2：不支持服务端下推的六维（regions/instances/namespaces/groups/accessModes/
     * exportFormats）任一非空 → 返回 VO warnings 追加一条声明（列出实际传入的非空
     * 维度名）；六维全空（含仅投影可下推维度）→ 无追加。
     */
    @Test
    void unsupportedFilterDimensionsAreDeclaredAsListWarnings() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionQuery byRegion = new InfrastructureConnectionQuery();
        byRegion.setRegions(Collections.singletonList("cn-hangzhou"));

        InfrastructureConnectionListVO warned = fixture.service.list(byRegion);

        assertEquals(Collections.singletonList(
                "筛选维度 regions 暂不支持服务端下推，结果未按该维度过滤"),
                warned.getWarnings());
        assertEquals(1, warned.getRecords().size());

        InfrastructureConnectionQuery byRegionAndAccessMode =
                new InfrastructureConnectionQuery();
        byRegionAndAccessMode.setRegions(Collections.singletonList("cn-hangzhou"));
        byRegionAndAccessMode.setAccessModes(Collections.singletonList("READ_ONLY"));
        assertEquals(Collections.singletonList(
                "筛选维度 regions/accessModes 暂不支持服务端下推，结果未按该维度过滤"),
                fixture.service.list(byRegionAndAccessMode).getWarnings());

        // 六维全空（environments 为投影可下推维度，不算声明面）→ 无追加
        InfrastructureConnectionQuery pushableOnly = new InfrastructureConnectionQuery();
        pushableOnly.setEnvironments(Collections.singletonList("uat"));
        assertTrue(fixture.service.list(pushableOnly).getWarnings().isEmpty());
    }

    @Test
    void nullQueryAndEmptyQueryShareCacheInBothOrders() {
        Fixture nullFirst = fixture(false);
        assertEquals(1, nullFirst.service.list(null).getRecords().size());
        assertTrue(nullFirst.service.list(new InfrastructureConnectionQuery()).isFromCache());
        assertEquals(1, nullFirst.gateway.discoveryCount);

        Fixture emptyFirst = fixture(false);
        assertEquals(1, emptyFirst.service.list(new InfrastructureConnectionQuery()).getRecords().size());
        assertTrue(emptyFirst.service.list(null).isFromCache());
        assertEquals(1, emptyFirst.gateway.discoveryCount);
    }

    @Test
    void simultaneousSameKeyMissesUseOneDiscovery() throws Exception {
        SameKeyBlockingResolver resolver = new SameKeyBlockingResolver();
        InfrastructureConnectionServiceImpl service = service(resolver);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<InfrastructureConnectionListVO> first = executor.submit(
                    () -> service.list(new InfrastructureConnectionQuery()));
            assertTrue(resolver.firstEntered.await(2, TimeUnit.SECONDS));
            Future<InfrastructureConnectionListVO> second = executor.submit(
                    () -> service.list(new InfrastructureConnectionQuery()));

            assertEquals(1, first.get(3, TimeUnit.SECONDS).getRecords().size());
            assertEquals(1, second.get(3, TimeUnit.SECONDS).getRecords().size());
            assertEquals(1, resolver.calls.get());
            assertNoCoordinationEntries(service);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void refreshCannotBeOverwrittenByOlderInFlightList() throws Exception {
        RefreshOrderingResolver resolver = new RefreshOrderingResolver();
        InfrastructureConnectionServiceImpl service = service(resolver);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<InfrastructureConnectionListVO> oldLoad = executor.submit(
                    () -> service.list(new InfrastructureConnectionQuery()));
            assertTrue(resolver.oldEntered.await(2, TimeUnit.SECONDS));
            Future<InfrastructureConnectionListVO> refresh = executor.submit(
                    () -> service.refresh(new InfrastructureConnectionQuery()));
            resolver.refreshEntered.await(500, TimeUnit.MILLISECONDS);
            resolver.releaseOld.countDown();

            assertEquals("old-id", oldLoad.get(3, TimeUnit.SECONDS)
                    .getRecords().get(0).getConnectionId());
            assertEquals("fresh-id", refresh.get(3, TimeUnit.SECONDS)
                    .getRecords().get(0).getConnectionId());
            InfrastructureConnectionListVO cached = service.list(new InfrastructureConnectionQuery());
            assertTrue(cached.isFromCache());
            assertEquals("fresh-id", cached.getRecords().get(0).getConnectionId());
            assertEquals(2, resolver.calls.get());
            assertNoCoordinationEntries(service);
        } finally {
            resolver.releaseOld.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void loaderFailureReleasesCoordinationAndAllowsRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        InfrastructureConnectionResolver resolver = new MetadataOnlyResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                if (calls.incrementAndGet() == 1) {
                    throw new BizException("synthetic loader failure");
                }
                return Collections.singletonList(unknownSource("retry-id", "custom_conn.yaml"));
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);

        assertThrows(BizException.class,
                () -> service.list(new InfrastructureConnectionQuery()));
        InfrastructureConnectionListVO retried = service.list(new InfrastructureConnectionQuery());

        assertEquals("retry-id", retried.getRecords().get(0).getConnectionId());
        assertEquals(2, calls.get());
        assertNoCoordinationEntries(service);
    }

    @Test
    void differentQueriesShareOneInFlightSnapshotLoad() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        InfrastructureConnectionResolver resolver = new MetadataOnlyResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                if (calls.incrementAndGet() == 1) {
                    firstEntered.countDown();
                    try {
                        if (!releaseFirst.await(2, TimeUnit.SECONDS)) {
                            throw new AssertionError("snapshot load was not released");
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(exception);
                    }
                }
                return Arrays.asList(
                        unknownSource("alpha-id", "alpha_conn.yaml"),
                        unknownSource("beta-id", "beta_conn.yaml"));
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<InfrastructureConnectionListVO> alpha = executor.submit(
                    () -> service.list(query("alpha")));
            assertTrue(firstEntered.await(2, TimeUnit.SECONDS));
            Future<InfrastructureConnectionListVO> beta = executor.submit(
                    () -> service.list(query("beta")));
            releaseFirst.countDown();

            assertEquals("alpha-id", alpha.get(3, TimeUnit.SECONDS)
                    .getRecords().get(0).getConnectionId());
            assertEquals("beta-id", beta.get(3, TimeUnit.SECONDS)
                    .getRecords().get(0).getConnectionId());
            assertEquals(1, calls.get());
            assertNoCoordinationEntries(service);
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * 2.0.214：无快照可兜底时，二次排队必须有界——持锁装载线程卡在悬挂存储里
     * 不能让读线程永久 park（生产 jstack 实证 list &gt;40s）。超时回 DATA_STORE 快速失败。
     */
    @Test
    void listFailsFastWithDataStoreWhenNoSnapshotAndLockHolderStuck() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        InfrastructureConnectionResolver resolver = new MetadataOnlyResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                firstEntered.countDown();
                try {
                    releaseFirst.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return Collections.singletonList(unknownSource("stuck-id", "stuck_conn.yaml"));
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);
        InfrastructureConnectionQuery shared = query("same-key");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<InfrastructureConnectionListVO> holder = executor.submit(() -> service.list(shared));
            assertTrue(firstEntered.await(2, TimeUnit.SECONDS));

            long started = System.nanoTime();
            io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException failure =
                    assertThrows(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException.class,
                            () -> service.list(shared));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertEquals(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode
                            .DATA_STORE_UNAVAILABLE,
                    failure.getErrorCode());
            assertTrue(elapsedMs < 4000, "有界等待必须远小于挂死（实际 " + elapsedMs + "ms）");

            releaseFirst.countDown();
            // 兜底断言只看「未卡死」：装载线程被释放后未来必须完成（记录内容不属本用例判据）。
            org.junit.jupiter.api.Assertions.assertNotNull(holder.get(3, TimeUnit.SECONDS));
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void optionsAlwaysComeFromConfiguredAllowlistsAndParseFailuresStaySafe() {
        Fixture fixture = fixture(false);
        fixture.gateway.content = "url=not-a-database\npassword=warning-secret\n";
        InfrastructureConnectionQuery malicious = new InfrastructureConnectionQuery();
        malicious.setInstances(Collections.singletonList("mse-allowed"));
        malicious.setCategories(Collections.singletonList("DATABASE"));

        InfrastructureConnectionListVO result = fixture.service.list(malicious);

        assertEquals(Collections.singletonList("cn-test"), result.getOptions().getRegions());
        assertEquals(Collections.singletonList("mse-allowed"), result.getOptions().getInstances());
        assertTrue(result.getOptions().getCategories().containsAll(Arrays.asList(
                "DATABASE", "CACHE", "SEARCH", "MESSAGE_QUEUE", "OBJECT_STORAGE",
                "DATA_PIPELINE", "INTEGRATION", "COORDINATION", "UNKNOWN")));
        assertTrue(result.getOptions().getProductTypes().containsAll(Arrays.asList(
                "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                "REDIS", "ELASTICSEARCH", "KAFKA", "ROCKETMQ", "RABBITMQ",
                "ORACLE", "SQLSERVER", "MILVUS", "OSS", "CANAL", "KETTLEPACK",
                "DINGTALK", "UNKNOWN")));
        assertEquals(1, result.getRecords().size());
        assertEquals("ERROR", result.getRecords().get(0).getParseStatus());
        assertEquals("未找到与产品匹配的数据库连接地址",
                result.getRecords().get(0).getWarning());
        // I-2：instances 为不支持服务端下推的六维之一，非空 → 在快照警告上追加声明
        // （categories 为投影可下推维度，不声明）
        assertEquals(Arrays.asList("部分连接配置需要处理",
                "筛选维度 instances 暂不支持服务端下推，结果未按该维度过滤"),
                result.getWarnings());
        assertFalse(result.toString().contains("warning-secret"));
        assertFalse(result.toString().contains(fixture.gateway.content));
    }

    @ParameterizedTest
    @MethodSource("safeParseWarnings")
    void parseFailuresUseOnlySpecificAllowlistedWarnings(
            String internalMessage, String expectedWarning) {
        InfrastructureConnectionServiceImpl service = service(
                parsingFailureResolver(internalMessage));

        InfrastructureConnectionVO record = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("ERROR", record.getParseStatus());
        assertEquals(expectedWarning, record.getWarning());
        assertFalse(record.getWarning().contains("secret-marker"));
    }

    @Test
    void parseFailureRecordsStillCarryObserveOnlyPlatformProfileAndClosedHandoff() {
        InfrastructureConnectionServiceImpl service = service(
                parsingFailureResolver("数据库连接地址类型不匹配"));

        InfrastructureConnectionVO record = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("ERROR", record.getParseStatus());
        assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                record.getPlatformActionProfile());
        assertEquals("NONE", record.getCredentialHandoffProfile());
        assertEquals("UNPROVEN", record.getPermissionProofStatus());
    }

    @Test
    void staleCarryForwardFillsMissingDualProfilesFromOldSnapshot() throws Exception {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("mse-allowed"));
        properties.setNamespaces(Collections.singletonList("uat"));
        properties.setGroups(Collections.singletonList("public"));
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment("uat");
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test");
        registration.setInstanceId("instance-allowed-id");
        registration.setInstanceName("mse-allowed");
        registration.setServerAddress("https://nacos.example.test");
        registration.setNamespaceId("namespace-uat-id");
        registration.setNamespaceName("UAT namespace");
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("synthetic-uat", registration));
        InfrastructureConnectionVO staleRecord = InfrastructureConnectionVO.builder()
                .connectionId("stale-connection")
                .regionId("cn-test")
                .instanceId("instance-allowed-id")
                .instanceName("mse-allowed")
                .namespace("uat")
                .group("public")
                .dataId("mysql_conn.properties")
                .configFormat("properties")
                .category("DATABASE")
                .productType("MYSQL")
                .displayName("stale mysql")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .environment("uat")
                .providerType("ALIYUN_MSE")
                .nacosServerAddress("https://nacos.example.test")
                .namespaceId("namespace-uat-id")
                .namespaceName("UAT namespace")
                .architectureType("STANDALONE")
                .accessMode("READ_WRITE")
                .connectivityStatus("NOT_VERIFIED")
                .stale(false)
                .build();
        InfrastructureConnectionListVO staleList = new InfrastructureConnectionListVO(
                Collections.singletonList(staleRecord),
                new InfrastructureConnectionOptionsVO(
                        Collections.singletonList("cn-test"),
                        Collections.singletonList("mse-allowed"),
                        Collections.singletonList("uat"),
                        Collections.singletonList("public"),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList()),
                Collections.emptyList(),
                Instant.parse("2026-07-31T00:00:00Z"), false, "v-old",
                Instant.parse("2026-07-30T23:00:00Z"),
                Instant.parse("2026-07-30T23:00:00Z"), Collections.emptyList());
        java.lang.reflect.Constructor<?> cachedCtor =
                InfrastructureConnectionSnapshotCache.CachedSnapshot.class.getDeclaredConstructor(
                        InfrastructureConnectionListVO.class, java.util.Map.class, Instant.class);
        cachedCtor.setAccessible(true);
        InfrastructureConnectionSnapshotCache.CachedSnapshot cachedSnapshot =
                (InfrastructureConnectionSnapshotCache.CachedSnapshot) cachedCtor.newInstance(
                        staleList,
                        Collections.singletonMap("stale-connection",
                                new SourceLocator("stale-connection", "source-old",
                                        "cn-test", "instance-allowed-id", "mse-allowed",
                                        "namespace-uat-id", "uat", "public",
                                        "mysql_conn.properties", "properties",
                                        "DATABASE", "MYSQL")),
                        NOW.plusSeconds(3600));
        InfrastructureConnectionSnapshotStore store = new InfrastructureConnectionSnapshotStore() {
            @Override
            public java.util.Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(
                    Instant l1ExpiresAt) {
                return java.util.Optional.of(cachedSnapshot);
            }
            @Override public void publish(InfrastructureConnectionListVO list,
                                          java.util.Map<String, SourceLocator> locators,
                                          Instant l1ExpiresAt) {}
            @Override public java.util.Optional<SourceLocator> findPublishedLocator(
                    String connectionId) { return java.util.Optional.empty(); }
            @Override public void updateSourceState(
                    InfrastructureConnectionSourceStatusVO status) {}
            @Override public java.util.List<InfrastructureConnectionSourceStatusVO> loadSourceStates() {
                return java.util.Collections.emptyList();
            }
            @Override public void updateVerification(String connectionId,
                                                     ConnectionVerificationResult result) {}
        };
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator staleSource = new SourceLocator(
                "stale-connection", "source-old", "cn-test", "instance-allowed-id",
                "mse-allowed", "namespace-uat-id", "uat", "public",
                "mysql_conn.properties", "properties", "DATABASE", "MYSQL");
        SourceLocator freshSource = new SourceLocator(
                "fresh-connection", "source-fresh", "cn-test", "instance-allowed-id",
                "mse-allowed", "namespace-uat-id", "uat", "public",
                "redis_conn.properties", "properties", "CACHE", "REDIS");
        InfrastructureConnectionResolver mixedResolver = new InfrastructureConnectionResolver() {
            @Override
            public java.util.List<SourceLocator> discoverSources(
                    InfrastructureConnectionQuery query) {
                return Arrays.asList(staleSource, freshSource);
            }
            @Override
            public <T> T withResolvedConnection(
                    SourceLocator source,
                    java.util.function.Function<
                            io.github.dengmeiluan.infra.model
                                    .ResolvedInfrastructureConnection, T> callback) {
                if (staleSource.equals(source)) {
                    throw new BizException("synthetic refresh failure");
                }
                return callback.apply(new ResolvedInfrastructureConnection(
                        source, source.getDataId(),
                        "redis.example.test:6379", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("credentialMode", "STANDARD_HOST_PORT"),
                        Collections.emptyMap(), Collections.emptyMap()));
            }
        };
        MutableClock mixedClock = new MutableClock(NOW);
        InfrastructureConnectionServiceImpl service = new InfrastructureConnectionServiceImpl(
                mixedResolver, cache, properties, policy, mixedClock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), null, store, null,
                null, null, mirroring(cache, mixedClock), CODEC, null);

        service.list(new InfrastructureConnectionQuery());
        InfrastructureConnectionListVO refreshed =
                service.refresh(new InfrastructureConnectionQuery());

        InfrastructureConnectionVO staleRefreshed = refreshed.getRecords().stream()
                .filter(record -> "stale-connection".equals(record.getConnectionId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertTrue(staleRefreshed.isStale());
        assertEquals("SOURCE_REFRESH_FAILED", staleRefreshed.getReasonCode());
        assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                staleRefreshed.getPlatformActionProfile());
        assertEquals("NONE", staleRefreshed.getCredentialHandoffProfile());
        assertEquals("UNPROVEN", staleRefreshed.getPermissionProofStatus());
    }

    @Test
    void staleCarryForwardRefreshesParseDiagnosticsWithReasonNarrative() throws Exception {
        // 20260923 中间件连接体检：stale 行冻结的是安全剖面（SAFE-07/08），但诊断三件套
        // （warning/reasonCode/解析器与字段名）必须随新一轮失败刷新——否则 2.0.95 健康
        // 叙事永远到不了存量失败行（产线实证：uat milvus host 空始终显示「暂未适配」）
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("mse-allowed"));
        properties.setNamespaces(Collections.singletonList("uat"));
        properties.setGroups(Collections.singletonList("public"));
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment("uat");
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test");
        registration.setInstanceId("instance-allowed-id");
        registration.setInstanceName("mse-allowed");
        registration.setServerAddress("https://nacos.example.test");
        registration.setNamespaceId("namespace-uat-id");
        registration.setNamespaceName("UAT namespace");
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("synthetic-uat", registration));
        InfrastructureConnectionVO staleRecord = InfrastructureConnectionVO.builder()
                .connectionId("stale-connection")
                .regionId("cn-test")
                .instanceId("instance-allowed-id")
                .instanceName("mse-allowed")
                .namespace("uat")
                .group("public")
                .dataId("milvus_general_conn.properties")
                .configFormat("properties")
                .category("COORDINATION")
                .productType("MILVUS")
                .displayName("stale milvus")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("ERROR")
                .environment("uat")
                .providerType("ALIYUN_MSE")
                .nacosServerAddress("https://nacos.example.test")
                .namespaceId("namespace-uat-id")
                .namespaceName("UAT namespace")
                .architectureType("STANDALONE")
                .accessMode("READ_WRITE")
                .connectivityStatus("NOT_VERIFIED")
                .stale(false)
                .build();
        InfrastructureConnectionListVO staleList = new InfrastructureConnectionListVO(
                Collections.singletonList(staleRecord),
                new InfrastructureConnectionOptionsVO(
                        Collections.singletonList("cn-test"),
                        Collections.singletonList("mse-allowed"),
                        Collections.singletonList("uat"),
                        Collections.singletonList("public"),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList()),
                Collections.emptyList(),
                Instant.parse("2026-07-31T00:00:00Z"), false, "v-old",
                Instant.parse("2026-07-30T23:00:00Z"),
                Instant.parse("2026-07-30T23:00:00Z"), Collections.emptyList());
        java.lang.reflect.Constructor<?> cachedCtor =
                InfrastructureConnectionSnapshotCache.CachedSnapshot.class.getDeclaredConstructor(
                        InfrastructureConnectionListVO.class, java.util.Map.class, Instant.class);
        cachedCtor.setAccessible(true);
        InfrastructureConnectionSnapshotCache.CachedSnapshot cachedSnapshot =
                (InfrastructureConnectionSnapshotCache.CachedSnapshot) cachedCtor.newInstance(
                        staleList,
                        Collections.singletonMap("stale-connection",
                                new SourceLocator("stale-connection", "source-old",
                                        "cn-test", "instance-allowed-id", "mse-allowed",
                                        "namespace-uat-id", "uat", "public",
                                        "milvus_general_conn.properties", "properties",
                                        "COORDINATION", "MILVUS")),
                        NOW.plusSeconds(3600));
        InfrastructureConnectionSnapshotStore store = new InfrastructureConnectionSnapshotStore() {
            @Override
            public java.util.Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(
                    Instant l1ExpiresAt) {
                return java.util.Optional.of(cachedSnapshot);
            }
            @Override public void publish(InfrastructureConnectionListVO list,
                                          java.util.Map<String, SourceLocator> locators,
                                          Instant l1ExpiresAt) {}
            @Override public java.util.Optional<SourceLocator> findPublishedLocator(
                    String connectionId) { return java.util.Optional.empty(); }
            @Override public void updateSourceState(
                    InfrastructureConnectionSourceStatusVO status) {}
            @Override public java.util.List<InfrastructureConnectionSourceStatusVO> loadSourceStates() {
                return java.util.Collections.emptyList();
            }
            @Override public void updateVerification(String connectionId,
                                                     ConnectionVerificationResult result) {}
        };
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator staleSource = new SourceLocator(
                "stale-connection", "source-old", "cn-test", "instance-allowed-id",
                "mse-allowed", "namespace-uat-id", "uat", "public",
                "milvus_general_conn.properties", "properties", "COORDINATION", "MILVUS");
        InfrastructureConnectionResolver milvusFailureResolver =
                new InfrastructureConnectionResolver() {
            @Override
            public java.util.List<SourceLocator> discoverSources(
                    InfrastructureConnectionQuery query) {
                // 混入一个成功源：SNAP-07 全败早退会回放上一快照，须避开才能到达 carry-forward
                SourceLocator freshSource = new SourceLocator(
                        "fresh-connection", "source-fresh", "cn-test", "instance-allowed-id",
                        "mse-allowed", "namespace-uat-id", "uat", "public",
                        "redis_conn.properties", "properties", "CACHE", "REDIS");
                return java.util.Arrays.asList(staleSource, freshSource);
            }
            @Override
            public <T> T withResolvedConnection(
                    SourceLocator source,
                    java.util.function.Function<
                            io.github.dengmeiluan.infra.model
                                    .ResolvedInfrastructureConnection, T> callback) {
                if ("stale-connection".equals(source.getConnectionId())) {
                    throw new InfrastructureConnectionParseException(
                            "Milvus连接字段不完整或格式不正确", "MILVUS_HOST_EMPTY",
                            "MilvusConnectionParser", Arrays.asList("host"));
                }
                return callback.apply(new io.github.dengmeiluan.infra.model
                        .ResolvedInfrastructureConnection(
                        source, source.getDataId(),
                        "redis.example.test:6379", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("credentialMode", "STANDARD_HOST_PORT"),
                        Collections.emptyMap(), Collections.emptyMap()));
            }
        };
        InfrastructureConnectionServiceImpl service = new InfrastructureConnectionServiceImpl(
                milvusFailureResolver, cache, properties, policy, new MutableClock(NOW),
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), null, store, null,
                null, null, mirroring(cache, new MutableClock(NOW)), CODEC, null);

        service.list(new InfrastructureConnectionQuery());
        InfrastructureConnectionListVO refreshed =
                service.refresh(new InfrastructureConnectionQuery());

        InfrastructureConnectionVO staleRefreshed = refreshed.getRecords().stream()
                .filter(record -> "stale-connection".equals(record.getConnectionId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertTrue(staleRefreshed.isStale());
        assertEquals("MILVUS_HOST_EMPTY", staleRefreshed.getReasonCode());
        assertEquals("缺少 Milvus 主机地址，请由配置维护人补齐 host",
                staleRefreshed.getWarning());
        // 安全剖面仍按 SAFE-07/08 冻结，不因诊断刷新而松动
        assertEquals(InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY,
                staleRefreshed.getPlatformActionProfile());
        assertEquals("NONE", staleRefreshed.getCredentialHandoffProfile());
        assertEquals("UNPROVEN", staleRefreshed.getPermissionProofStatus());
    }

    @Test
    void parseFailureRecordCarriesSafeFieldNameDiagnosticsWithoutValues() {
        InfrastructureConnectionServiceImpl service = service(
                parsingDiagnosticFailureResolver());

        InfrastructureConnectionVO record = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("SyntheticConnectionParser", record.getParserType());
        assertEquals(Arrays.asList("spring.datasource.password", "spring.datasource.url"),
                record.getObservedFieldNames());
        assertEquals("ENDPOINT_VALUE_MISSING", record.getReasonCode());
        assertFalse(record.toString().contains("must-never-leak"));
        assertFalse(record.toString().contains("credential-bearing.example.test"));
    }

    @Test
    void parseFailureReasonCodeSurfacesHealthNarrative() {
        // 20260923 中间件连接体检：解析异常自带 reasonCode 时，warning 必须透传
        // 健康叙事层的维护人可执行文案（产线实证：uat milvus_general host 空，
        // 用户只看到「连接配置结构暂未适配」，真因「补齐 host」被兜底文案吞掉）
        InfrastructureConnectionServiceImpl service = service(
                parsingReasonCodeFailureResolver());

        InfrastructureConnectionVO record = service.list(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("ERROR", record.getParseStatus());
        assertEquals("MILVUS_HOST_EMPTY", record.getReasonCode());
        assertEquals("缺少 Milvus 主机地址，请由配置维护人补齐 host",
                record.getWarning());
    }

    @Test
    void allBlankEnvironmentPlaceholderIsMetadataInsteadOfParseFailure() {
        InfrastructureConnectionServiceImpl service = service(
                environmentNotConfiguredResolver());

        InfrastructureConnectionListVO result = service.list(
                new InfrastructureConnectionQuery());
        InfrastructureConnectionVO record = result.getRecords().get(0);

        assertEquals("METADATA_ONLY", record.getParseStatus());
        assertEquals("METADATA_ONLY", record.getAccessMode());
        assertEquals("ENVIRONMENT_NOT_CONFIGURED", record.getReasonCode());
        assertEquals("SyntheticConnectionParser", record.getParserType());
        assertEquals(Arrays.asList("accesskey", "nameserver", "secretkey"),
                record.getObservedFieldNames());
        assertTrue(result.getWarnings().isEmpty());
        assertTrue(result.getSourceStatuses().get(0).isAvailable());
    }

    @Test
    void sourceDiscoveryWarningsAreReturnedAndCachedWithPartialResults() {
        InfrastructureConnectionResolver resolver = new MetadataOnlyResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(
                        unknownSource("available-id", "custom_conn.yaml"));
            }

            @Override
            public List<SourceLocator> discoverSources(
                    InfrastructureConnectionQuery query, Consumer<String> warningConsumer) {
                warningConsumer.accept(
                        "Nacos 源 mse-unavailable 暂不可用，已保留其他来源结果");
                return discoverSources(query);
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);

        InfrastructureConnectionListVO fresh = service.list(
                new InfrastructureConnectionQuery());
        InfrastructureConnectionListVO cached = service.list(
                new InfrastructureConnectionQuery());

        assertEquals(Collections.singletonList(
                "Nacos 源 mse-unavailable 暂不可用，已保留其他来源结果"),
                fresh.getWarnings());
        assertEquals(fresh.getWarnings(), cached.getWarnings());
        assertTrue(cached.isFromCache());
    }

    @Test
    void failedRefreshKeepsTheLastSuccessfulSnapshotAvailable() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO first =
                fixture.service.list(new InfrastructureConnectionQuery());
        fixture.gateway.onDiscovery = () -> {
            throw new BizException("synthetic refresh failure");
        };

        assertThrows(BizException.class,
                () -> fixture.service.refresh(new InfrastructureConnectionQuery()));
        InfrastructureConnectionListVO cached =
                fixture.service.list(new InfrastructureConnectionQuery());

        assertTrue(cached.isFromCache());
        assertEquals(first.getSnapshotVersion(), cached.getSnapshotVersion());
        assertEquals(first.getLastSuccessfulRefreshAt(), cached.getLastSuccessfulRefreshAt());
        assertEquals(first.getRecords(), cached.getRecords());
    }

    @Test
    void partialRefreshCarriesForwardOnlyTheFailedSourceAsStale() {
        SourceLocator sourceA = new SourceLocator(
                "connection-a", "source-a", "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", "mysql_a_conn.properties",
                "properties", "DATABASE", "MYSQL");
        SourceLocator sourceB = new SourceLocator(
                "connection-b", "source-b", "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", "mysql_b_conn.properties",
                "properties", "DATABASE", "MYSQL");
        AtomicBoolean failB = new AtomicBoolean();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Arrays.asList(sourceA, sourceB);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator source,
                    Function<ResolvedInfrastructureConnection, T> callback) {
                if (sourceB.equals(source) && failB.get()) {
                    throw new BizException("synthetic source failure");
                }
                return callback.apply(new ResolvedInfrastructureConnection(
                        source, source.getDataId(),
                        "mysql.example.test:3306/demo", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("database", "demo"),
                        Collections.emptyMap(), Collections.emptyMap()));
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);
        InfrastructureConnectionListVO first = service.list(new InfrastructureConnectionQuery());
        InfrastructureConnectionVO firstB = first.getRecords().stream()
                .filter(record -> "connection-b".equals(record.getConnectionId()))
                .findFirst().orElseThrow(AssertionError::new);
        failB.set(true);

        InfrastructureConnectionListVO refreshed = service.refresh(
                new InfrastructureConnectionQuery());

        InfrastructureConnectionVO refreshedA = refreshed.getRecords().stream()
                .filter(record -> "connection-a".equals(record.getConnectionId()))
                .findFirst().orElseThrow(AssertionError::new);
        InfrastructureConnectionVO refreshedB = refreshed.getRecords().stream()
                .filter(record -> "connection-b".equals(record.getConnectionId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertFalse(refreshedA.isStale());
        assertTrue(refreshedB.isStale());
        assertEquals(firstB.getEndpointSummary(), refreshedB.getEndpointSummary());
        assertEquals(refreshed.getSnapshotVersion(), refreshedB.getSnapshotVersion());
        assertEquals("SOURCE_REFRESH_FAILED", refreshedB.getReasonCode());
        assertEquals(1, refreshed.getSourceStatuses().size());
        assertEquals(2, refreshed.getSourceStatuses().get(0).getRecordCount());
        assertTrue(refreshed.getSourceStatuses().get(0).isAvailable());
        assertTrue(refreshed.getSourceStatuses().get(0).isStale());
        // 部分失败不再在来源级别标记 PARTIAL_FAILED；来源 available=true（仍有可用连接），
        // reasonCode=null 表示来源级正常，失败细节在单条连接的 reasonCode 上
        assertEquals(null,
                refreshed.getSourceStatuses().get(0).getReasonCode());
    }

    @Test
    void allSourceContentFailureDoesNotPublishANewSnapshot() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO first =
                fixture.service.list(new InfrastructureConnectionQuery());
        fixture.gateway.content = "url=not-a-database\n";

        InfrastructureConnectionListVO refreshed =
                fixture.service.refresh(new InfrastructureConnectionQuery());
        InfrastructureConnectionListVO cached =
                fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(first.getSnapshotVersion(), refreshed.getSnapshotVersion());
        assertEquals(first.getRecords(), refreshed.getRecords());
        assertEquals(first.getSnapshotVersion(), cached.getSnapshotVersion());
        assertEquals(first.getRecords(), cached.getRecords());
    }

    @Test
    void allBlankEnvironmentPlaceholderReplacesPreviousUsableSnapshot() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO first =
                fixture.service.list(new InfrastructureConnectionQuery());
        fixture.gateway.content = "url=\nuser=\npassword=\n";

        InfrastructureConnectionListVO refreshed =
                fixture.service.refresh(new InfrastructureConnectionQuery());
        InfrastructureConnectionVO record = refreshed.getRecords().get(0);

        assertFalse(first.getSnapshotVersion().equals(refreshed.getSnapshotVersion()));
        assertEquals("METADATA_ONLY", record.getParseStatus());
        assertEquals("METADATA_ONLY", record.getAccessMode());
        assertEquals("ENVIRONMENT_NOT_CONFIGURED", record.getReasonCode());
        assertEquals(null, record.getEndpointSummary());
        assertFalse(record.isStale());
        assertTrue(refreshed.getWarnings().isEmpty());
    }

    @Test
    void duplicateConnectionIdCannotSilentlyOverwriteLocatorMap() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator duplicate = new SourceLocator(
                "duplicate-id", "source-key", "cn-test", "instance-id", "mse-allowed",
                "namespace-id", "uat", "public", "custom_conn.yaml", "yaml",
                "UNKNOWN", "UNKNOWN");
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Arrays.asList(duplicate, duplicate);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator source, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new AssertionError("UNKNOWN locator must not resolve content");
            }
        };
        InfrastructureConnectionService service = new InfrastructureConnectionServiceImpl(
                resolver, new InfrastructureConnectionSnapshotCache(), properties,
                policy, new MutableClock(NOW),
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier());

        BizException exception = assertThrows(BizException.class,
                () -> service.list(new InfrastructureConnectionQuery()));

        assertEquals("基础设施发现结果异常", exception.getMessage());
    }

    @Test
    void cachedResultsStillFailClosedWhenFeatureIsDisabled() {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        fixture.properties.setEnabled(false);

        BizException exception = assertThrows(BizException.class,
                () -> fixture.service.list(new InfrastructureConnectionQuery()));

        assertEquals("基础设施连接功能未启用", exception.getMessage());
        assertEquals(1, fixture.gateway.contentReadCount);
    }

    @Test
    void serviceDependsOnResolverAndCacheWithoutDirectSecretPipelineAccess() {
        List<Class<?>> fieldTypes = Arrays.stream(InfrastructureConnectionServiceImpl.class.getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .map(Field::getType)
                .collect(Collectors.toList());

        assertTrue(fieldTypes.contains(InfrastructureConnectionResolver.class));
        assertTrue(fieldTypes.contains(InfrastructureConnectionSnapshotCache.class));
        assertFalse(fieldTypes.contains(MseNacosGateway.class));
        assertFalse(fieldTypes.contains(ConfigDocumentDecoder.class));
        assertFalse(fieldTypes.stream().anyMatch(type -> type.getSimpleName().contains("Parser")));
    }

    @Test
    void listLoadsPublishedDatabaseSnapshotWithoutCallingResolverDiscovery() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("published-id", NOW.plusSeconds(60))));
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                discoveryForbiddenResolver(), new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        InfrastructureConnectionListVO result = service.list(new InfrastructureConnectionQuery());

        assertEquals("published-id", result.getRecords().get(0).getConnectionId());
        assertEquals("snapshot-published-1", result.getSnapshotVersion());
        assertTrue(result.isFromCache());
        verify(store).loadPublished(NOW.plusSeconds(60));
    }

    /**
     * 2026-11-24 多实例实测：连接投影按 snapshot_version 过滤；另一个实例发布新快照并
     * 重写投影后，本实例 L1 仍持旧版本 → 旧版本查投影恒 0 行（连接中心「空了」，直到
     * L1 过期 5 分钟才自愈）。空结果 + 持久快照版本不同 = 立即重载并按新版本重查。
     */
    @Test
    void listReloadsNewerPublishedSnapshotWhenProjectionVersionIsStale() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot(
                                "old-id", "snapshot-published-1", NOW.plusSeconds(60))),
                        Optional.of(publishedSnapshot(
                                "new-id", "snapshot-published-2", NOW.plusSeconds(60))));
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        MutableClock clock = new MutableClock(NOW);
        StaleVersionDocMapper docMapper = new StaleVersionDocMapper(
                new MirroringDocMapper(cache, CODEC, clock), "snapshot-published-1");
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        InfrastructureConnectionServiceImpl service = new InfrastructureConnectionServiceImpl(
                discoveryForbiddenResolver(), cache, properties, policy, clock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(),
                mock(InfrastructureVerificationAuditService.class), store,
                null, null, null, docMapper, CODEC, null);

        InfrastructureConnectionListVO result = service.list(new InfrastructureConnectionQuery());

        assertEquals("snapshot-published-2", result.getSnapshotVersion());
        assertEquals("new-id", result.getRecords().get(0).getConnectionId());
        verify(store, times(2)).loadPublished(any(Instant.class));
    }

    /**
     * 🔴 <b>端到端：「只看异常」真的在 SQL 里过滤，健康五字段真的到达列表 records。</b>
     *
     * <p>这条用例走的是完整链路，中间没有替换任何一段口径：
     * {@code query.healthStates} → {@code InfrastructureConnectionQueryNormalizer} 归一
     * → {@code connectionWhere} 生成 {@code lower(health_state) in ('degraded','blocked')}
     * → {@link MirroringDocMapper} 按该 SQL 谓词筛行（它解释真实 where 文本，
     * 不是照着 query 再过滤一遍）→ {@code toConnectionVO} 映射健康五字段。</p>
     *
     * <p><b>为什么必须有这一条</b>：本次修复的缺陷是「每一段单独测都绿、端到端却断了」
     * ——Task 1 测派生、Task 2 测文案、Task 4 测落库、Task 5 测 VO，全绿，
     * 而 Task 8 把 list 改成读投影表时漏了健康列，列表上五个字段恒为 null、
     * 「只看异常」拿回未过滤的全量。单元测试各自绿不能证明链路通，这条能。</p>
     */
    @Test
    void onlyShowAnomaliesFiltersInSqlAndHealthFieldsSurviveTheWholeChain() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(healthSnapshot(NOW.plusSeconds(60))));
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                discoveryForbiddenResolver(), new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        // 先证明基线：不筛时三条都在（否则下面的「只剩两条」可能只是行本来就少）
        assertEquals(3, service.list(new InfrastructureConnectionQuery()).getRecords().size());

        InfrastructureConnectionQuery anomaliesOnly = new InfrastructureConnectionQuery();
        anomaliesOnly.setHealthStates(Arrays.asList("DEGRADED", "BLOCKED"));
        InfrastructureConnectionListVO result = service.list(anomaliesOnly);

        List<String> ids = new ArrayList<>();
        for (InfrastructureConnectionVO record : result.getRecords()) {
            ids.add(record.getConnectionId());
        }
        assertEquals(Arrays.asList("conn-degraded", "conn-blocked"), ids,
                "「只看异常」没有真的过滤——健康的那条也回来了，"
                        + "用户拿到的是未按条件过滤的列表");
        // total 也必须是过滤后的口径（分页器读它，不然页数是全量的）
        assertEquals(2L, result.getTotal());
        // 「筛了但没生效」不许伪装成「筛了且生效」：这一维已下推，不该出现警告
        assertTrue(result.getWarnings().isEmpty(),
                "健康维度已真的下推，却仍在警告用户未按该维度过滤: " + result.getWarnings());

        // 健康五字段一路活到 records（第五个是文案层现算的标签，不落库）
        InfrastructureConnectionVO blocked = result.getRecords().get(1);
        assertEquals("BLOCKED", blocked.getHealthState());
        assertEquals("CREDENTIAL_FIELD_MISSING", blocked.getHealthReasonCode());
        assertEquals("凭据里缺 password 字段，连接串拼不出来", blocked.getHealthReasonText());
        assertEquals("COMPLETE_CREDENTIAL", blocked.getHealthNextAction());
        assertEquals(InfrastructureHealthNarrative.nextActionLabel("COMPLETE_CREDENTIAL"),
                blocked.getHealthNextActionLabel());
        assertNotNull(blocked.getHealthNextActionLabel(), "动作码有文案却算不出标签");
    }

    /** 三条连接，健康结论各不相同（HEALTHY / DEGRADED / BLOCKED）。 */
    private InfrastructureConnectionSnapshotCache.CachedSnapshot healthSnapshot(
            Instant expiresAt) {
        List<InfrastructureConnectionVO> records = Arrays.asList(
                healthyRecord("conn-healthy", "HEALTHY", null, null, "NONE"),
                healthyRecord("conn-degraded", "DEGRADED", "TARGET_UNREACHABLE",
                        "目标连接不可达，请检查网络与安全组", "RETRY_VERIFY"),
                healthyRecord("conn-blocked", "BLOCKED", "CREDENTIAL_FIELD_MISSING",
                        "凭据里缺 password 字段，连接串拼不出来", "COMPLETE_CREDENTIAL"));
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                records, null, Collections.emptyList(),
                expiresAt, false, "snapshot-health-1", NOW, NOW, Collections.emptyList());
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : records) {
            locators.put(record.getConnectionId(), mysqlSource(record.getConnectionId()));
        }
        return new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                list, locators, expiresAt);
    }

    private InfrastructureConnectionVO healthyRecord(String connectionId, String state,
                                                     String reasonCode, String reasonText,
                                                     String nextAction) {
        return InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .snapshotVersion("snapshot-health-1")
                .stale(false)
                .healthState(state)
                .healthReasonCode(reasonCode)
                .healthReasonText(reasonText)
                .healthNextAction(nextAction)
                .healthNextActionLabel(InfrastructureHealthNarrative.nextActionLabel(nextAction))
                .build();
    }

    @Test
    void listWarmsL1AfterDatabaseRestoreAndSecondListAvoidsDatabase() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("published-id", NOW.plusSeconds(60))));
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                discoveryForbiddenResolver(), new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        service.list(new InfrastructureConnectionQuery());
        InfrastructureConnectionListVO second = service.list(new InfrastructureConnectionQuery());

        assertEquals("published-id", second.getRecords().get(0).getConnectionId());
        assertTrue(second.isFromCache());
        verify(store, times(1)).loadPublished(any(Instant.class));
    }

    @Test
    void listDiscoversOnlyWhenBothL1AndDatabaseAreEmpty() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                new MetadataOnlyResolver() {
                    @Override
                    public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                        return Collections.singletonList(unknownSource("fresh-id", "custom_conn.yaml"));
                    }
                },
                new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        InfrastructureConnectionListVO result = service.list(new InfrastructureConnectionQuery());

        assertEquals("fresh-id", result.getRecords().get(0).getConnectionId());
        assertFalse(result.isFromCache());
        verify(store).loadPublished(any(Instant.class));
        verify(store).publish(
                any(InfrastructureConnectionListVO.class), any(), any(Instant.class));
    }

    @Test
    void successfulRefreshPublishesDatabaseBeforeReplacingL1() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        AtomicBoolean l1EmptyAtPublishTime = new AtomicBoolean(false);
        doAnswer(invocation -> {
            l1EmptyAtPublishTime.set(!cache.findLocator("fresh-id", NOW).isPresent());
            return null;
        }).when(store).publish(
                any(InfrastructureConnectionListVO.class), any(), any(Instant.class));
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                new MetadataOnlyResolver() {
                    @Override
                    public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                        return Collections.singletonList(unknownSource("fresh-id", "custom_conn.yaml"));
                    }
                },
                cache, store, mock(InfrastructureVerificationAuditService.class));

        service.refresh(new InfrastructureConnectionQuery());

        assertTrue(l1EmptyAtPublishTime.get());
        assertTrue(cache.findLocator("fresh-id", NOW).isPresent());
    }

    @Test
    void failedPublicationLeavesPreviousL1AndPublishedDatabaseAvailable() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                new MetadataOnlyResolver() {
                    @Override
                    public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                        return Collections.singletonList(unknownSource("fresh-id", "custom_conn.yaml"));
                    }
                },
                new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));
        InfrastructureConnectionListVO first = service.list(new InfrastructureConnectionQuery());
        doThrow(new IllegalStateException("synthetic publish failure"))
                .when(store).publish(
                        any(InfrastructureConnectionListVO.class), any(), any(Instant.class));

        InfrastructureConnectionListVO afterFailure =
                service.refresh(new InfrastructureConnectionQuery());

        assertEquals(first.getSnapshotVersion(), afterFailure.getSnapshotVersion());
        assertTrue(afterFailure.isFromCache());
        assertTrue(service.list(new InfrastructureConnectionQuery()).isFromCache());

        InfrastructureConnectionSnapshotStore emptyStore =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(emptyStore.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        doThrow(new IllegalStateException("synthetic publish failure"))
                .when(emptyStore).publish(
                        any(InfrastructureConnectionListVO.class), any(), any(Instant.class));
        InfrastructureConnectionServiceImpl coldService = serviceWithStore(
                new MetadataOnlyResolver() {
                    @Override
                    public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                        return Collections.singletonList(unknownSource("cold-id", "custom_conn.yaml"));
                    }
                },
                new InfrastructureConnectionSnapshotCache(),
                emptyStore, mock(InfrastructureVerificationAuditService.class));

        BizException exception = assertThrows(BizException.class,
                () -> coldService.list(new InfrastructureConnectionQuery()));
        assertEquals("基础设施快照发布失败", exception.getMessage());
    }

    @Test
    void revealAfterRestartFindsPublishedLocatorWithoutAListRequest() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.findPublishedLocator("restart-id"))
                .thenReturn(Optional.of(mysqlSource("restart-id")));
        AtomicReference<SourceLocator> resolvedLocator = new AtomicReference<>();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                throw new AssertionError("reveal after restart must not trigger discovery");
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                resolvedLocator.set(locator);
                return (T) "synthetic-restart-secret";
            }
        };
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                resolver, new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        InfrastructureSecretVO revealed = service.reveal("restart-id", "password");

        assertEquals("synthetic-restart-secret", revealed.getValue());
        assertEquals("source-restart-id", resolvedLocator.get().getConnectionSourceKey());
        verify(store).findPublishedLocator("restart-id");
    }

    @Test
    void copyAfterRestartFindsPublishedLocatorWithoutAListRequest() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.findPublishedLocator("restart-id"))
                .thenReturn(Optional.of(mysqlSource("restart-id")));
        AtomicReference<SourceLocator> resolvedLocator = new AtomicReference<>();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                throw new AssertionError("copy after restart must not trigger discovery");
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                resolvedLocator.set(locator);
                return (T) "synthetic-restart-copy";
            }
        };
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                resolver, new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        InfrastructureSecretVO copied = service.copy("restart-id", "READ_ONLY_PROPERTIES");

        assertEquals("synthetic-restart-copy", copied.getValue());
        assertEquals("source-restart-id", resolvedLocator.get().getConnectionSourceKey());
        verify(store).findPublishedLocator("restart-id");
    }

    @Test
    void verificationHistoryAfterRestartFindsPublishedLocatorWithoutAListRequest() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.findPublishedLocator("restart-id"))
                .thenReturn(Optional.of(mysqlSource("restart-id")));
        InfrastructureVerificationAuditService auditService =
                mock(InfrastructureVerificationAuditService.class);
        InfrastructureVerificationHistoryResultVO expected =
                new InfrastructureVerificationHistoryResultVO(
                        Collections.emptyList(), "AVAILABLE", null);
        when(auditService.history("source-restart-id")).thenReturn(expected);
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                discoveryForbiddenResolver(), new InfrastructureConnectionSnapshotCache(),
                store, auditService);

        assertEquals(expected, service.verificationHistory("restart-id"));
        verify(store).findPublishedLocator("restart-id");
        verify(auditService).history("source-restart-id");
    }

    @Test
    void refreshPersistsDurableSourceStateForSuccessfulTransition() {
        // SNAP-07 / CONN-16 / ENV-08: every safe source transition observed by the
        // WebSocket progress stream must also reach snapshotStore.updateSourceState.
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                singleSourceResolver(new AtomicBoolean(false)),
                new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        service.refresh(new InfrastructureConnectionQuery());

        org.mockito.ArgumentCaptor<InfrastructureConnectionSourceStatusVO> captor =
                org.mockito.ArgumentCaptor.forClass(InfrastructureConnectionSourceStatusVO.class);
        verify(store, atLeastOnce()).updateSourceState(captor.capture());
        InfrastructureConnectionSourceStatusVO persisted = captor.getValue();
        assertTrue(persisted.isAvailable());
        assertFalse(persisted.isStale());
        assertEquals(NOW, persisted.getLastAttemptAt());
        assertEquals(NOW, persisted.getLastSuccessfulAt());
        assertTrue(persisted.getSourceKey() != null && !persisted.getSourceKey().isEmpty());
    }

    @Test
    void refreshRecordsSourceDurationMillisForObservability() {
        // T16：来源刷新耗时埋点——duration_millis 清偿「全 NULL」计时盲区
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                singleSourceResolver(new AtomicBoolean(false)),
                new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        service.refresh(new InfrastructureConnectionQuery());

        org.mockito.ArgumentCaptor<InfrastructureConnectionSourceStatusVO> captor =
                org.mockito.ArgumentCaptor.forClass(InfrastructureConnectionSourceStatusVO.class);
        verify(store, atLeastOnce()).updateSourceState(captor.capture());
        Long duration = captor.getValue().getDurationMillis();
        assertTrue(duration != null && duration >= 0L);
    }

    @Test
    void allFailedRefreshStillPersistsFailedSourceStateWhileServingLastSuccess() {
        // SNAP-07 / CONN-17 / ENV-09: the all-failed early-exit keeps serving the
        // previous snapshot but must persist the failed attempt for durability.
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        AtomicBoolean fail = new AtomicBoolean(false);
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                singleSourceResolver(fail), new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));
        InfrastructureConnectionListVO first = service.list(new InfrastructureConnectionQuery());
        fail.set(true);

        InfrastructureConnectionListVO afterFailure =
                service.refresh(new InfrastructureConnectionQuery());

        assertEquals(first.getSnapshotVersion(), afterFailure.getSnapshotVersion());
        assertTrue(afterFailure.isFromCache());
        org.mockito.ArgumentCaptor<InfrastructureConnectionSourceStatusVO> captor =
                org.mockito.ArgumentCaptor.forClass(InfrastructureConnectionSourceStatusVO.class);
        verify(store, atLeastOnce()).updateSourceState(captor.capture());
        InfrastructureConnectionSourceStatusVO failedState = captor.getValue();
        assertFalse(failedState.isAvailable());
        assertEquals(NOW, failedState.getLastAttemptAt());
        assertTrue(failedState.getReasonCode() != null && !failedState.getReasonCode().isEmpty());
    }

    @Test
    void sourceStatePersistenceFailureIsIsolatedAndDoesNotAbortDiscovery() {
        // SNAP-08: durable source-state persistence is best-effort per source and
        // must never abort discovery or block snapshot publication.
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class))).thenReturn(Optional.empty());
        doThrow(new IllegalStateException("synthetic source-state persistence failure"))
                .when(store).updateSourceState(any(InfrastructureConnectionSourceStatusVO.class));
        InfrastructureConnectionServiceImpl service = serviceWithStore(
                singleSourceResolver(new AtomicBoolean(false)),
                new InfrastructureConnectionSnapshotCache(),
                store, mock(InfrastructureVerificationAuditService.class));

        InfrastructureConnectionListVO result =
                service.refresh(new InfrastructureConnectionQuery());

        assertFalse(result.isFromCache());
        assertEquals(1, result.getRecords().size());
        verify(store, atLeastOnce()).updateSourceState(
                any(InfrastructureConnectionSourceStatusVO.class));
        verify(store).publish(
                any(InfrastructureConnectionListVO.class), any(), any(Instant.class));
    }

    private InfrastructureConnectionQuery query(String keyword) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(keyword);
        return query;
    }

    @SuppressWarnings("unchecked")
    private List<String> capabilityNames(Object view, String getter) {
        try {
            return (List<String>) view.getClass().getMethod(getter).invoke(view);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("missing secret capability names", exception);
        }
    }

    private static Stream<Arguments> blankFilterOrderCases() {
        return Stream.of(
                filterOrders("regions", InfrastructureConnectionQuery::setRegions),
                filterOrders("instances", InfrastructureConnectionQuery::setInstances),
                filterOrders("namespaces", InfrastructureConnectionQuery::setNamespaces),
                filterOrders("groups", InfrastructureConnectionQuery::setGroups),
                filterOrders("categories", InfrastructureConnectionQuery::setCategories),
                filterOrders("productTypes", InfrastructureConnectionQuery::setProductTypes))
                .flatMap(stream -> stream);
    }

    private static Stream<Arguments> nonPositiveTtls() {
        return Stream.of(Arguments.of(0), Arguments.of(-1));
    }

    /** Task 8 契约：仅投影可下推维度留在服务层筛选断言（5 维）；accessModes/
     * exportFormats 等非投影维度由批量选择链路 matches 内存兜底——见
     * {@code nonProjectedFilterDimensionsRemainMatchableForBatchSelection}。 */
    private static Stream<Arguments> backendOwnedFilterCases() {
        return Stream.of(
                Arguments.of("environments",
                        (BiConsumer<InfrastructureConnectionQuery, List<String>>)
                                InfrastructureConnectionQuery::setEnvironments, "uat"),
                Arguments.of("providerTypes",
                        (BiConsumer<InfrastructureConnectionQuery, List<String>>)
                                InfrastructureConnectionQuery::setProviderTypes, "ALIYUN_MSE"),
                Arguments.of("architectureTypes",
                        (BiConsumer<InfrastructureConnectionQuery, List<String>>)
                                InfrastructureConnectionQuery::setArchitectureTypes, "DATABASE"),
                Arguments.of("parseStatuses",
                        (BiConsumer<InfrastructureConnectionQuery, List<String>>)
                                InfrastructureConnectionQuery::setParseStatuses, "SUCCESS"),
                Arguments.of("connectivityStatuses",
                        (BiConsumer<InfrastructureConnectionQuery, List<String>>)
                                InfrastructureConnectionQuery::setConnectivityStatuses, "NOT_VERIFIED"));
    }

    private static Stream<Arguments> filterOrders(
            String field, BiConsumer<InfrastructureConnectionQuery, List<String>> setter) {
        return Stream.of(
                Arguments.of(field, setter, false),
                Arguments.of(field, setter, true));
    }

    private Fixture fixture(boolean includeUnknown) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("mse-allowed"));
        properties.setNamespaces(Collections.singletonList("uat"));
        properties.setGroups(Collections.singletonList("public"));
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        properties.setPageSize(100);
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment("uat");
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test");
        registration.setInstanceId("instance-allowed-id");
        registration.setInstanceName("mse-allowed");
        registration.setServerAddress("https://nacos.example.test");
        registration.setNamespaceIds(Collections.singletonList("namespace-uat-id"));
        registration.setNamespaceId("namespace-uat-id");
        registration.setNamespaceName("UAT namespace");
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("synthetic-uat", registration));
        FakeGateway gateway = new FakeGateway(includeUnknown);
        InfrastructureSecretClassifier classifier = new InfrastructureSecretClassifier();
        InfrastructureConnectionParserRegistry registry = new InfrastructureConnectionParserRegistry(
                Arrays.asList(
                        new DatabaseConnectionParser(classifier),
                        new RedisConnectionParser(classifier),
                        new ElasticsearchConnectionParser(classifier),
                        new KafkaConnectionParser(classifier),
                        new RocketMqConnectionParser(classifier)));
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        InfrastructureConnectionResolver resolver = new DefaultInfrastructureConnectionResolver(
                gateway, policy, properties, new ConfigDocumentDecoder(),
                new InfrastructureTypeDetector(), registry);
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        MutableClock clock = new MutableClock(NOW);
        MirroringDocMapper docMapper = new MirroringDocMapper(cache, CODEC, clock);
        InfrastructureConnectionService service = new InfrastructureConnectionServiceImpl(
                resolver, cache, properties, policy, clock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), null,
                InfrastructureConnectionSnapshotStore.noOp(), null, null, null,
                docMapper, CODEC, null);
        return new Fixture(service, cache, gateway, properties, clock, docMapper);
    }

    @Test
    void productionRevealAndCopyAllowedForReadOnlyAnnotatedWithoutProof() {
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);
        service.refresh(new InfrastructureConnectionQuery());

        assertEquals("synthetic-readonly-secret",
                service.reveal("connection-prod-proof", "ro_passwd").getValue());
        assertEquals("synthetic-readonly-copy",
                service.copy("connection-prod-proof", "READ_ONLY_PROPERTIES").getValue());
    }

    @Test
    void productionRevealAndCopyFailClosedWhenProvenReadWriteDespiteReadOnlyAnnotation() {
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        // 红线（20260921 裁决收窄后）：账号归属清晰、且归属=当前账号的写证明
        // 压过只读标注，交付仍拒。遗留无归属写证明的解锁由下两个用例锁定。
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                                NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)),
                        "synthetic-user"));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);
        service.refresh(new InfrastructureConnectionQuery());

        // 2026-12-08 安全收口（W2）：PROVEN_READ_WRITE 统一抛出 WritableSecretAccessDeniedException
        WritableSecretAccessDeniedException revealError = assertThrows(
                WritableSecretAccessDeniedException.class,
                () -> service.reveal("connection-prod-proof", "ro_passwd"));
        assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                revealError.getErrorCode());
        assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                revealError.getMessage());
        WritableSecretAccessDeniedException copyError = assertThrows(
                WritableSecretAccessDeniedException.class,
                () -> service.copy("connection-prod-proof", "READ_ONLY_PROPERTIES"));
        assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                copyError.getErrorCode());
        assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                copyError.getMessage());
        assertFalse(revealError.getMessage().contains("synthetic"));
    }

    @Test
    void productionRevealSucceedsWithFreshObserveOnlyProofAndClassifierSeesStoredProof() {
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.provenObserveOnly(
                        Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                        NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);

        InfrastructureConnectionVO record = service.refresh(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("PROVEN_OBSERVE_ONLY", record.getPermissionProofStatus());
        assertEquals("PROD_OBSERVE_PROVEN", record.getCredentialHandoffProfile());
        assertEquals("synthetic-readonly-secret",
                service.reveal("connection-prod-proof", "ro_passwd").getValue());
        verify(proofService, atLeastOnce()).currentProof(
                eq("connection-prod-proof"), eq("PROD"), eq("synthetic-user"),
                any(Instant.class));
    }

    /**
     * 301 批：遗留降级。存量证明表不分账号——2.0.89 把连接标注从 rw 账号翻转
     * ro 账号后，旧 rw 账号时代的写证明（principal 为空的遗留行）永久压制新标注，
     * 15 条 prod 连接被「策略禁止」误拦。发版后此类残留写证明必须立即失效，
     * 分类器落 PROD_READ_ONLY_ANNOTATED 解锁。
     */
    @Test
    void legacyReadWriteProofWithoutPrincipalFailsClosedToUnprovenForReadOnlyAnnotated() {
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        // 遗留行：PROVEN_READ_WRITE 且 principal 为空（工厂默认即遗留形态）
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.provenReadWrite(
                        Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                        NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);

        InfrastructureConnectionVO record = service.refresh(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("UNPROVEN", record.getPermissionProofStatus(),
                "遗留写证明（无账号归属）对只读标注连接必须立即失效");
        assertEquals("PROD_READ_ONLY_ANNOTATED", record.getCredentialHandoffProfile());
    }

    @Test
    void legacyReadWriteProofUnlocksReadOnlyAnnotatedDeliveryAfterDegrade() {
        // 遗留降级后的交付通道同步解锁：分类层 ANNOTATED 之外，显示/复制只读
        // 制品也不再被残留写证明拒绝——这是 15 条误拦连接的最终解锁面。
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.provenReadWrite(
                        Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                        NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);
        service.refresh(new InfrastructureConnectionQuery());

        assertEquals("synthetic-readonly-secret",
                service.reveal("connection-prod-proof", "ro_passwd").getValue());
        assertEquals("synthetic-readonly-copy",
                service.copy("connection-prod-proof", "READ_ONLY_PROPERTIES").getValue());
    }

    @Test
    void attributedReadWriteProofWithMatchingPrincipalStillBlocksClassifierHandoff() {
        // 红线保持：账号归属清晰的新写证明不因遗留降级被误伤，分类层仍阻断。
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                                NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)),
                        "synthetic-user"));
        InfrastructureConnectionServiceImpl service = productionProofService(proofService);

        InfrastructureConnectionVO record = service.refresh(new InfrastructureConnectionQuery())
                .getRecords().get(0);

        assertEquals("PROVEN_READ_WRITE", record.getPermissionProofStatus());
    }

    @Test
    void revealHandoffDecisionsWriteAllowAndDenyAuditRowsWithoutSecretBodies() {
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);
        // deny 腿=账号归属清晰的写证明（红线仍在）；allow 腿=无证明的只读标注直通。
        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                                NOW.minusSeconds(60), NOW.plusSeconds(999_999_999L)),
                        "synthetic-user"));
        InfrastructureAuditLogger auditLogger = mock(InfrastructureAuditLogger.class);
        InfrastructureConnectionServiceImpl service = productionProofService(
                proofService, new InfrastructureConnectionAuditService(auditLogger,
                        mock(InfrastructureAuditEnrichment.class)));
        service.refresh(new InfrastructureConnectionQuery());

        assertThrows(BizException.class,
                () -> service.reveal("connection-prod-proof", "ro_passwd"));
        verify(auditLogger).audit(argThat((InfraAuditEvent event) ->
                !event.isSuccess()
                        && event.getResource() != null
                        && event.getResource().contains("connection=connection-prod-proof")
                        && event.getResource().contains("result=DENY")
                        && !event.getResource().contains("synthetic-readonly-secret")));

        when(proofService.currentProof(eq("connection-prod-proof"), eq("PROD"),
                eq("synthetic-user"), any(Instant.class)))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("synthetic-readonly-secret",
                service.reveal("connection-prod-proof", "ro_passwd").getValue());
        verify(auditLogger).audit(argThat((InfraAuditEvent event) ->
                event.isSuccess()
                        && event.getResource() != null
                        && event.getResource().contains("connection=connection-prod-proof")
                        && event.getResource().contains("result=ALLOW")
                        && !event.getResource().contains("synthetic-readonly-secret")));
    }

    private InfrastructureConnectionServiceImpl productionProofService(
            InfrastructurePermissionProofService proofService) {
        return productionProofService(proofService, null);
    }

    private InfrastructureConnectionServiceImpl productionProofService(
            InfrastructurePermissionProofService proofService,
            InfrastructureConnectionAuditService connectionAuditService) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test");
        registration.setInstanceId("instance-id");
        registration.setInstanceName("mse-test");
        registration.setServerAddress("https://nacos.example.test");
        registration.setNamespaceId("namespace-id");
        registration.setNamespaceName("PROD namespace");
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("synthetic-prod", registration));
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        SourceLocator source = mysqlSource("connection-prod-proof");
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                return callback.apply(new ResolvedInfrastructureConnection(
                        locator, "Synthetic database", "readonly-db.test:3306", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("credentialMode", "READ_ONLY_PREFIX"),
                        Collections.singletonMap("ro_passwd", "synthetic-readonly-secret"),
                        Collections.singletonMap("READ_ONLY_PROPERTIES", "synthetic-readonly-copy")));
            }
        };
        InfrastructureConnectionSnapshotCache proofCache =
                new InfrastructureConnectionSnapshotCache();
        MutableClock proofClock = new MutableClock(NOW);
        return new InfrastructureConnectionServiceImpl(
                resolver, proofCache, properties, policy, proofClock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), null,
                InfrastructureConnectionSnapshotStore.noOp(), proofService,
                // securityContext=null：主构造器对其 null 安全（currentUser() 降级 null），
                // 本 helper 的审计断言不依赖用户维度。
                connectionAuditService, null,
                mirroring(proofCache, proofClock), CODEC, null);
    }

    private InfrastructureConnectionServiceImpl service(InfrastructureConnectionResolver resolver) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        MutableClock clock = new MutableClock(NOW);
        return new InfrastructureConnectionServiceImpl(
                resolver, cache, properties, policy, clock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), null,
                InfrastructureConnectionSnapshotStore.noOp(), null, null, null,
                mirroring(cache, clock), CODEC, null);
    }

    private InfrastructureConnectionServiceImpl serviceWithStore(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionSnapshotCache cache,
            InfrastructureConnectionSnapshotStore store,
            InfrastructureVerificationAuditService auditService) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        MutableClock clock = new MutableClock(NOW);
        return new InfrastructureConnectionServiceImpl(
                resolver, cache, properties, policy, clock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(), auditService, store,
                null, null, null, mirroring(cache, clock), CODEC, null);
    }

    /**
     * Task 8 测试镜像 stub：模拟「发布事务写投影 + SQL 检索」两端行为。
     * <ul>
     * <li>数据源 = cache.findSnapshot(snapshotVersion)（与发布事务写入投影的行集一致），
     *     docOf 复刻 InfrastructureConnectionSnapshotStoreImpl.toConnDoc 的列口径
     *     （searchText 同 buildConnectionSearchText、提升列、detail_json=encodeRecord）；</li>
     * <li>检索端模拟 connectionWhere/orderByOf 白名单产物的 SQL 语义：
     *     lower(col) in ('..') 八维等值 + search_text 三语义（多重 ILIKE / @@@ / fuzzy），
     *     分页 offset/limit 切片；</li>
     * <li>facets 五维 GROUP BY（null 跳过、按值排序——与 mapper XML 口径一致）。</li>
     * </ul>
     */
    /**
     * 模拟「另一实例已按新快照重写投影」：指定旧版本的投影行整段消失（真实库里
     * rewriteConnectionSearchDocs 按 origin 清旧再插新），其余版本仍走真实镜像。
     */
    static final class StaleVersionDocMapper
            implements io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper {

        private final MirroringDocMapper delegate;
        private final String staleVersion;

        StaleVersionDocMapper(MirroringDocMapper delegate, String staleVersion) {
            this.delegate = delegate;
            this.staleVersion = staleVersion;
        }

        @Override
        public int upsertBatch(List<io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc> docs) {
            return delegate.upsertBatch(docs);
        }

        @Override
        public io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO
                selectScopeSummary(String origin, String snapshotVersion, String whereSql) {
            return delegate.selectScopeSummary(origin, snapshotVersion, whereSql);
        }

        @Override
        public int deleteByOrigin(String origin) {
            return delegate.deleteByOrigin(origin);
        }

        @Override
        public List<io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc> selectPage(
                String origin, String snapshotVersion, String whereSql, String orderBySql,
                int offset, int pageSize) {
            return staleVersion.equals(snapshotVersion)
                    ? Collections.emptyList()
                    : delegate.selectPage(origin, snapshotVersion, whereSql, orderBySql, offset, pageSize);
        }

        @Override
        public long count(String origin, String snapshotVersion, String whereSql) {
            return staleVersion.equals(snapshotVersion) ? 0L
                    : delegate.count(origin, snapshotVersion, whereSql);
        }

        @Override
        public io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc
                selectByConnectionId(String origin, String connectionId) {
            return delegate.selectByConnectionId(origin, connectionId);
        }

        @Override
        public List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO>
                environmentFacets(String origin, String snapshotVersion) {
            return delegate.environmentFacets(origin, snapshotVersion);
        }

        @Override
        public List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO>
                productTypeFacets(String origin, String snapshotVersion) {
            return delegate.productTypeFacets(origin, snapshotVersion);
        }

        @Override
        public List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO>
                parseStatusFacets(String origin, String snapshotVersion) {
            return delegate.parseStatusFacets(origin, snapshotVersion);
        }

        @Override
        public List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO>
                credentialStatusFacets(String origin, String snapshotVersion) {
            return delegate.credentialStatusFacets(origin, snapshotVersion);
        }

        @Override
        public List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO>
                architectureFacets(String origin, String snapshotVersion) {
            return delegate.architectureFacets(origin, snapshotVersion);
        }

        @Override
        public int updateVerificationColumns(
                String origin, String connectionId, String snapshotVersion,
                String connectivityStatus, Long latencyMs, LocalDateTime lastVerifiedAt,
                String healthState, String healthReasonCode, String healthReasonText,
                String healthNextAction) {
            return delegate.updateVerificationColumns(origin, connectionId, snapshotVersion,
                    connectivityStatus, latencyMs, lastVerifiedAt, healthState,
                    healthReasonCode, healthReasonText, healthNextAction);
        }
    }

    static final class MirroringDocMapper implements InfrastructureConnectionSearchDocMapper {

        private static final Pattern IN_FILTER =
                Pattern.compile("lower\\((\\w+)\\) in \\(([^)]*)\\)");
        private static final Pattern KEYWORD_OR =
                Pattern.compile("search_text \\|\\|\\| '([^']*)'(?:::pdb\\.fuzzy\\(1\\))?");
        /** 2026-11-24：包含模式改多重 LIKE（每词子串 AND）；本镜像按同一语义匹配。 */
        private static final Pattern KEYWORD_AND =
                Pattern.compile("search_text ilike '%([^%]*)%'");
        private static final Pattern KEYWORD_REGEX =
                Pattern.compile("search_text @@@ pdb\\.regex\\('([^']*)'\\)");

        private final InfrastructureConnectionSnapshotCache cache;
        private final InfrastructureConnectionSnapshotCodec codec;
        private final Clock clock;
        /** selectPage 收到的 offset 序列（算术路径断言：(pageNum-1)*pageSize）。 */
        private final List<Integer> observedOffsets = new ArrayList<>();
        /**
         * 故障注入（2026-11-26）：置 true 后所有投影读抛数据访问故障——
         * 复现「库在、投影表停摆」时的读路径（count/select 全 statement timeout）。
         */
        volatile boolean failProjectionRead;
        volatile Runnable beforeCountRead;
        volatile Runnable beforePageRead;
        volatile Runnable beforeFacetRead;

        private void maybeFailProjection() {
            if (failProjectionRead) {
                throw new org.springframework.dao.DataAccessResourceFailureException(
                        "### Error querying database. Cause: statement timeout (injected)");
            }
        }

        MirroringDocMapper(InfrastructureConnectionSnapshotCache cache,
                           InfrastructureConnectionSnapshotCodec codec,
                           Clock clock) {
            this.cache = cache;
            this.codec = codec;
            this.clock = clock;
        }

        @Override
        public int upsertBatch(List<InfrastructureConnectionSearchDoc> docs) {
            return 0; // no-op：投影行由 mirror 动态生成（等价发布事务已写入）
        }

        @Override
        public int deleteByOrigin(String origin) {
            return 0;
        }

        @Override
        public int updateVerificationColumns(String origin, String connectionId,
                String snapshotVersion, String connectivityStatus,
                Long latencyMs, LocalDateTime lastVerifiedAt,
                String healthState, String healthReasonCode,
                String healthReasonText, String healthNextAction) {
            // no-op：投影行由 mirror 动态生成——L1 已被 snapshotCache.updateVerification
            // patch，镜像行集即时反映新验证值；写回链路的列级断言由
            // InfrastructureConnectionSnapshotStoreImplTest 以 mock verify 覆盖。
            return 0;
        }

        @Override
        public long count(String origin, String snapshotVersion, String whereSql) {
            maybeFailProjection();
            runHook(beforeCountRead);
            return filtered(snapshotVersion, whereSql).size();
        }

        @Override
        public InfrastructureConnectionSearchDoc selectByConnectionId(
                String origin, String connectionId) {
            maybeFailProjection();
            for (InfrastructureConnectionSearchDoc doc : lastMirror) {
                if (connectionId.equals(doc.getConnectionId())) {
                    return doc;
                }
            }
            return null;
        }

        @Override
        public List<InfrastructureConnectionSearchDoc> selectPage(
                String origin, String snapshotVersion, String whereSql,
                String orderBySql, int offset, int pageSize) {
            maybeFailProjection();
            runHook(beforePageRead);
            observedOffsets.add(offset);
            List<InfrastructureConnectionSearchDoc> docs = filtered(snapshotVersion, whereSql);
            int from = Math.min(Math.max(offset, 0), docs.size());
            int to = Math.min(from + Math.max(pageSize, 0), docs.size());
            return new ArrayList<>(docs.subList(from, to));
        }

        @Override
        public List<InfrastructureFacetCountVO> environmentFacets(
                String origin, String snapshotVersion) {
            return facets(snapshotVersion, InfrastructureConnectionSearchDoc::getEnvironment);
        }

        @Override
        public List<InfrastructureFacetCountVO> productTypeFacets(
                String origin, String snapshotVersion) {
            return facets(snapshotVersion, InfrastructureConnectionSearchDoc::getProductType);
        }

        @Override
        public List<InfrastructureFacetCountVO> parseStatusFacets(
                String origin, String snapshotVersion) {
            return facets(snapshotVersion, InfrastructureConnectionSearchDoc::getParseStatus);
        }

        @Override
        public List<InfrastructureFacetCountVO> credentialStatusFacets(
                String origin, String snapshotVersion) {
            return facets(snapshotVersion, InfrastructureConnectionSearchDoc::getCredentialStatus);
        }

        @Override
        public List<InfrastructureFacetCountVO> architectureFacets(
                String origin, String snapshotVersion) {
            return facets(snapshotVersion, InfrastructureConnectionSearchDoc::getArchitecture);
        }

        /** 最近一次镜像出的整表行（selectByConnectionId 桩用：无需版本即可按 id 找）。 */
        private List<InfrastructureConnectionSearchDoc> lastMirror = Collections.emptyList();

        private List<InfrastructureConnectionSearchDoc> mirror(String snapshotVersion) {
            List<InfrastructureConnectionSearchDoc> docs = cache.findSnapshot(snapshotVersion, clock.instant())
                    .map(snapshot -> {
                        List<InfrastructureConnectionSearchDoc> rows = new ArrayList<>();
                        for (InfrastructureConnectionVO record : snapshot.getList().getRecords()) {
                            rows.add(docOf(snapshotVersion, record));
                        }
                        return rows;
                    })
                    .orElse(Collections.emptyList());
            lastMirror = docs;
            return docs;
        }

        private InfrastructureConnectionSearchDoc docOf(
                String snapshotVersion, InfrastructureConnectionVO record) {
            String detailJson = codec.encodeRecord(record);
            Map<String, Object> payload = codec.decodeRecordAsMap(detailJson);
            InfrastructureConnectionSearchDoc doc = new InfrastructureConnectionSearchDoc();
            doc.setCatalogOrigin(
                    InfrastructureConnectionSnapshotStoreImpl.CONNECTION_CATALOG_ORIGIN);
            doc.setConnectionId(record.getConnectionId());
            doc.setSnapshotVersion(snapshotVersion);
            doc.setSearchText(InfrastructureConnectionSnapshotStoreImpl
                    .buildConnectionSearchText(record.getConnectionId(), payload));
            doc.setNameExact(record.getConnectionId());
            doc.setDisplayName(record.getConnectionId());
            doc.setEnvironment(record.getEnvironment());
            doc.setProviderType(record.getProviderType());
            doc.setProductType(record.getProductType());
            doc.setCategory(record.getCategory());
            doc.setParseStatus(record.getParseStatus());
            doc.setConnectivityStatus(record.getConnectivityStatus());
            doc.setCredentialStatus(InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(payload, "permissionProofStatus"));
            doc.setArchitecture(InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(payload, "architectureType"));
            doc.setLastVerifiedAt(record.getLastVerifiedAt() == null ? null
                    : LocalDateTime.ofInstant(record.getLastVerifiedAt(), ZoneId.systemDefault()));
            doc.setLatencyMs(record.getLatencyMs());
            doc.setDetailJson(detailJson);
            // 健康四列：与 toConnDoc 同款——从记录行列搬运（这里的「记录行」是 L1 里
            // 由 restoreRecord 还原出的 VO），**不**从 detail_json 取：codec 刻意不编码
            // 健康字段，从 payload 取只会永远拿到 null，镜像就会掩盖真实的断链。
            doc.setHealthState(record.getHealthState());
            doc.setHealthReasonCode(record.getHealthReasonCode());
            doc.setHealthReasonText(record.getHealthReasonText());
            doc.setHealthNextAction(record.getHealthNextAction());
            // Plan2-C0 六列：与 toConnDoc 同款「自 record_json 提升」——镜像缺列会让
            // selectScopeSummary 的 Java 复算恒 0，掩盖真实断链（V15 健康列同款教训）。
            doc.setStale(InfrastructureConnectionSnapshotStoreImpl
                    .promoteBoolean(payload, "stale"));
            doc.setAccessMode(InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(payload, "accessMode"));
            doc.setPermissionProofStatus(InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(payload, "permissionProofStatus"));
            List<String> allowedActions = InfrastructureConnectionSnapshotStoreImpl
                    .promoteStringList(payload, "allowedActions");
            List<String> copyFormats = InfrastructureConnectionSnapshotStoreImpl
                    .promoteStringList(payload, "allowedCopyFormats");
            List<String> revealFields = InfrastructureConnectionSnapshotStoreImpl
                    .promoteStringList(payload, "allowedRevealFields");
            doc.setAllowedActionsCsv(allowedActions == null || allowedActions.isEmpty()
                    ? null : String.join(",", allowedActions));
            doc.setHasCopyable(allowedActions != null && allowedActions.contains("COPY_CONNECTION")
                    && copyFormats != null && !copyFormats.isEmpty());
            doc.setHasRevealable(allowedActions != null && allowedActions.contains("REVEAL_SECRET")
                    && revealFields != null && !revealFields.isEmpty());
            return doc;
        }

        /** Plan2-C0：SQL 聚合谓词的 Java 镜像——与 selectScopeSummary XML 逐条同构。 */
        static final Set<String> BLOCKED_DIRECT_USE = new HashSet<>(Arrays.asList(
                "AUTH_FAILED", "PERMISSION_LIMITED", "UNREACHABLE", "POLICY_BLOCKED", "UNSUPPORTED"));

        static List<String> csvActions(String csv) {
            List<String> out = new ArrayList<>();
            if (csv == null || csv.isEmpty()) {
                return out;
            }
            for (String item : csv.split(",")) {
                if (!item.trim().isEmpty()) {
                    out.add(item.trim());
                }
            }
            return out;
        }

        @Override
        public InfrastructureConnectionScopeSummaryVO selectScopeSummary(
                String origin, String snapshotVersion, String whereSql) {
            // NULL 口径与 XML 逐字一致：stale/has_* NULL 按 false，environment NULL 按非生产。
            List<InfrastructureConnectionSearchDoc> docs = filtered(snapshotVersion, whereSql);
            long directlyUsable = 0;
            long notVerified = 0;
            long metadataOnly = 0;
            long production = 0;
            for (InfrastructureConnectionSearchDoc doc : docs) {
                boolean stale = Boolean.TRUE.equals(doc.getStale());
                boolean parseSuccess = "SUCCESS".equals(doc.getParseStatus());
                String accessMode = doc.getAccessMode();
                boolean writableAccess = "READ_WRITE".equals(accessMode)
                        || "READ_ONLY".equals(accessMode) || "QUERY_ONLY".equals(accessMode);
                String connectivity = doc.getConnectivityStatus();
                boolean blockedConnectivity = connectivity != null
                        && BLOCKED_DIRECT_USE.contains(connectivity);
                String environment = doc.getEnvironment() == null
                        ? "" : doc.getEnvironment().trim().toLowerCase(Locale.ROOT);
                boolean productionEnvironment = environment.equals("prd")
                        || environment.equals("prod") || environment.equals("production");
                boolean proofUsable = !productionEnvironment
                        || "PROVEN_OBSERVE_ONLY".equals(doc.getPermissionProofStatus());
                List<String> actions = csvActions(doc.getAllowedActionsCsv());
                if (!stale && parseSuccess && writableAccess && !blockedConnectivity
                        && proofUsable
                        && ((actions.contains("COPY_CONNECTION") && Boolean.TRUE.equals(doc.getHasCopyable()))
                            || (actions.contains("REVEAL_SECRET") && Boolean.TRUE.equals(doc.getHasRevealable())))) {
                    directlyUsable++;
                }
                if ("NOT_VERIFIED".equals(connectivity) && !stale && parseSuccess
                        && actions.contains("VERIFY_CONNECTION")) {
                    notVerified++;
                }
                if ("METADATA_ONLY".equals(accessMode)) {
                    metadataOnly++;
                }
                if (productionEnvironment) {
                    production++;
                }
            }
            return new InfrastructureConnectionScopeSummaryVO(
                    docs.size(), directlyUsable, notVerified, metadataOnly, production);
        }

        private List<InfrastructureConnectionSearchDoc> filtered(
                String snapshotVersion, String whereSql) {
            List<InfrastructureConnectionSearchDoc> docs = mirror(snapshotVersion);
            if (whereSql == null || whereSql.trim().isEmpty()) {
                return docs;
            }
            List<InfrastructureConnectionSearchDoc> matched = new ArrayList<>();
            for (InfrastructureConnectionSearchDoc doc : docs) {
                if (matchesWhere(doc, whereSql)) {
                    matched.add(doc);
                }
            }
            return matched;
        }

        private boolean matchesWhere(InfrastructureConnectionSearchDoc doc, String whereSql) {
            Matcher inFilter = IN_FILTER.matcher(whereSql);
            while (inFilter.find()) {
                List<String> values = new ArrayList<>();
                for (String raw : inFilter.group(2).split(",")) {
                    String literal = raw.trim();
                    if (literal.length() >= 2 && literal.startsWith("'") && literal.endsWith("'")) {
                        literal = literal.substring(1, literal.length() - 1);
                    }
                    values.add(literal.toLowerCase());
                }
                String value = columnValue(doc, inFilter.group(1));
                if (value == null || !values.contains(value.toLowerCase())) {
                    return false;
                }
            }
            if (!matchesKeyword(doc, whereSql, KEYWORD_OR, false)
                    || !matchesKeyword(doc, whereSql, KEYWORD_AND, true)
                    || !matchesKeyword(doc, whereSql, KEYWORD_REGEX, false)) {
                return false;
            }
            return true;
        }

        /** contains 近似：2026-11-24 起为多重 LIKE（每词子串 AND）；||| 仅 fuzzy；@@@ 正则 find。 */
        private boolean matchesKeyword(
                InfrastructureConnectionSearchDoc doc, String whereSql,
                Pattern pattern, boolean allTerms) {
            Matcher matcher = pattern.matcher(whereSql);
            String searchText = doc.getSearchText() == null
                    ? "" : doc.getSearchText().toLowerCase();
            while (matcher.find()) {
                String expression = matcher.group(1);
                if (pattern == KEYWORD_REGEX) {
                    if (!Pattern.compile(expression).matcher(searchText).find()) {
                        return false;
                    }
                    continue;
                }
                for (String term : expression.split(" ")) {
                    boolean contains = searchText.contains(term.toLowerCase());
                    if (allTerms && !contains) {
                        return false;
                    }
                    if (!allTerms && contains) {
                        return true;
                    }
                }
                if (!allTerms) {
                    return false;
                }
                // allTerms：继续检查后续命中片段（多重 LIKE 是「每个词一片段」，
                // 只查第一片会漏掉后面的词）
            }
            return true;
        }

        private static String columnValue(InfrastructureConnectionSearchDoc doc, String column) {
            switch (column) {
                case "environment": return doc.getEnvironment();
                case "product_type": return doc.getProductType();
                case "category": return doc.getCategory();
                case "provider_type": return doc.getProviderType();
                case "parse_status": return doc.getParseStatus();
                case "connectivity_status": return doc.getConnectivityStatus();
                case "credential_status": return doc.getCredentialStatus();
                case "architecture": return doc.getArchitecture();
                case "health_state": return doc.getHealthState();
                default: return null;
            }
        }

        private List<InfrastructureFacetCountVO> facets(
                String snapshotVersion,
                java.util.function.Function<InfrastructureConnectionSearchDoc, String> column) {
            runHook(beforeFacetRead);
            Map<String, InfrastructureFacetCountVO> counts = new TreeMap<>();
            for (InfrastructureConnectionSearchDoc doc : mirror(snapshotVersion)) {
                String value = column.apply(doc);
                if (value == null) {
                    continue;
                }
                InfrastructureFacetCountVO vo = counts.get(value);
                if (vo == null) {
                    vo = new InfrastructureFacetCountVO();
                    vo.setFacetValue(value);
                    vo.setFacetCount(0L);
                    counts.put(value, vo);
                }
                vo.setFacetCount(vo.getFacetCount() + 1L);
            }
            return new ArrayList<>(counts.values());
        }

        private static void runHook(Runnable hook) {
            if (hook != null) {
                hook.run();
            }
        }
    }

    private static InfrastructureConnectionResolver discoveryForbiddenResolver() {
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                throw new AssertionError("restored snapshot must not trigger discovery");
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new AssertionError("restored snapshot must not resolve content");
            }
        };
    }

    private static InfrastructureConnectionResolver singleSourceResolver(AtomicBoolean fail) {
        SourceLocator source = mysqlSource("single-id");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                if (fail.get()) {
                    throw new BizException("synthetic source failure");
                }
                return callback.apply(new ResolvedInfrastructureConnection(
                        locator, locator.getDataId(),
                        "mysql.example.test:3306/demo", "synthetic-user",
                        SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.singletonMap("database", "demo"),
                        Collections.emptyMap(), Collections.emptyMap()));
            }
        };
    }

    private static SourceLocator mysqlSource(String connectionId) {
        return new SourceLocator(
                connectionId, "source-" + connectionId, "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", "mysql_conn.properties", "properties",
                "DATABASE", "MYSQL");
    }

    private InfrastructureConnectionSnapshotCache.CachedSnapshot publishedSnapshot(
            String connectionId, Instant expiresAt) {
        return publishedSnapshot(connectionId, "snapshot-published-1", expiresAt);
    }

    private InfrastructureConnectionSnapshotCache.CachedSnapshot publishedSnapshot(
            String connectionId, String snapshotVersion, Instant expiresAt) {
        InfrastructureConnectionVO record = InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .snapshotVersion(snapshotVersion)
                .stale(false)
                .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                .build();
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(record), null, Collections.emptyList(),
                expiresAt, false, snapshotVersion, NOW, NOW,
                Collections.emptyList());
        return new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                list, Collections.singletonMap(connectionId, mysqlSource(connectionId)),
                expiresAt);
    }

    private static SourceLocator unknownSource(String connectionId, String dataId) {
        return new SourceLocator(
                connectionId, "source-" + connectionId, "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", dataId, "yaml", "UNKNOWN", "UNKNOWN");
    }

    private InfrastructureConnectionResolver recognizedMetadataOnlyResolver(
            AtomicInteger contentReads) {
        SourceLocator source = new SourceLocator(
                "rabbitmq-id", "rabbitmq-source", "cn-test", "instance-id", "mse-test",
                "namespace-id", "uat", "public", "rabbitmq_events_conn.properties",
                "properties", "MESSAGE_QUEUE", "RABBITMQ");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                contentReads.incrementAndGet();
                Map<String, String> safeFields = new LinkedHashMap<>();
                safeFields.put("host", "rabbitmq.example.test");
                safeFields.put("port", "5672");
                safeFields.put("username", "synthetic-rabbit-user");
                safeFields.put("ssl", "false");
                safeFields.put("credentialMode", "STANDARD_HOST_PORT");
                Map<String, String> secrets = Collections.singletonMap(
                        "password", "synthetic-rabbit-secret");
                Map<String, String> copies = Collections.singletonMap(
                        "CONNECTION_PROPERTIES", "password=synthetic-rabbit-secret");
                return callback.apply(new ResolvedInfrastructureConnection(
                        source, "mse-test", "rabbitmq.example.test:5672",
                        "synthetic-rabbit-user", SecretState.AVAILABLE,
                        "SUCCESS", null, safeFields, secrets, copies));
            }
        };
    }

    private InfrastructureConnectionResolver parsingFailureResolver(String internalMessage) {
        SourceLocator source = new SourceLocator(
                "parse-id", "parse-source", "cn-test", "instance-id", "mse-test",
                "namespace-id", "qa", "public", "mysql_parse_conn.properties",
                "properties", "DATABASE", "MYSQL");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new BizException(internalMessage);
            }
        };
    }

    private InfrastructureConnectionResolver parsingDiagnosticFailureResolver() {
        SourceLocator source = new SourceLocator(
                "parse-diagnostic-id", "parse-diagnostic-source", "cn-test",
                "instance-id", "mse-test", "namespace-id", "qa", "public",
                "mysql_parse_conn.properties", "properties", "DATABASE", "MYSQL");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new InfrastructureConnectionParseException(
                        "upstream secret-marker", "ENDPOINT_VALUE_MISSING",
                        "SyntheticConnectionParser",
                        Arrays.asList("spring.datasource.url",
                                "spring.datasource.password"));
            }
        };
    }

    private InfrastructureConnectionResolver parsingReasonCodeFailureResolver() {
        SourceLocator source = new SourceLocator(
                "parse-reason-id", "parse-reason-source", "cn-test",
                "instance-id", "mse-test", "namespace-id", "qa", "public",
                "milvus_general_conn.properties", "properties", "COORDINATION", "MILVUS");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new InfrastructureConnectionParseException(
                        "Milvus连接字段不完整或格式不正确", "MILVUS_HOST_EMPTY",
                        "MilvusConnectionParser",
                        Arrays.asList("host"));
            }
        };
    }

    private InfrastructureConnectionResolver environmentNotConfiguredResolver() {
        SourceLocator source = new SourceLocator(
                "empty-environment-id", "empty-environment-source", "cn-test",
                "instance-id", "mse-test", "namespace-id", "qa", "public",
                "rocketmq_placeholder_conn.properties", "properties",
                "MESSAGE_QUEUE", "ROCKETMQ");
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Collections.singletonList(source);
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator, Function<ResolvedInfrastructureConnection, T> callback) {
                throw new InfrastructureConnectionParseException(
                        "Environment configuration is empty",
                        "ENVIRONMENT_NOT_CONFIGURED",
                        "SyntheticConnectionParser",
                        Arrays.asList("nameserver", "accesskey", "secretkey"));
            }
        };
    }

    private static Stream<Arguments> safeParseWarnings() {
        return Stream.of(
                Arguments.of("数据库连接地址类型不匹配", "未找到与产品匹配的数据库连接地址"),
                Arguments.of("数据库只读连接配置格式不正确", "只读数据库连接字段不完整或格式不正确"),
                Arguments.of("数据库读写连接字段不完整或格式不正确", "读写数据库连接字段不完整或格式不正确"),
                Arguments.of("Elasticsearch连接地址格式不正确", "Elasticsearch 连接地址缺失或格式不正确"),
                Arguments.of("RocketMQ连接地址格式不正确", "RocketMQ NameServer 地址缺失或格式不正确"),
                Arguments.of("配置键重复", "配置键重复"),
                Arguments.of("upstream secret-marker", "连接配置结构暂未适配")
        );
    }

    private void assertNoCoordinationEntries(InfrastructureConnectionServiceImpl service)
            throws Exception {
        Field field = Arrays.stream(InfrastructureConnectionServiceImpl.class.getDeclaredFields())
                .filter(candidate -> ConcurrentHashMap.class.equals(candidate.getType()))
                .findFirst()
                .orElse(null);
        if (field == null) {
            return;
        }
        field.setAccessible(true);
        assertTrue(((ConcurrentHashMap<?, ?>) field.get(service)).isEmpty());
    }

    private abstract static class MetadataOnlyResolver implements InfrastructureConnectionResolver {
        @Override
        public <T> T withResolvedConnection(
                SourceLocator source, Function<ResolvedInfrastructureConnection, T> callback) {
            throw new AssertionError("metadata-only source must not resolve content");
        }
    }

    private static final class SameKeyBlockingResolver extends MetadataOnlyResolver {
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch secondEntered = new CountDownLatch(1);

        @Override
        public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
            int call = calls.incrementAndGet();
            if (call == 1) {
                firstEntered.countDown();
                try {
                    secondEntered.await(500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            } else {
                secondEntered.countDown();
            }
            return Collections.singletonList(unknownSource("same-id", "custom_conn.yaml"));
        }
    }

    private static final class RefreshOrderingResolver extends MetadataOnlyResolver {
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch oldEntered = new CountDownLatch(1);
        private final CountDownLatch refreshEntered = new CountDownLatch(1);
        private final CountDownLatch releaseOld = new CountDownLatch(1);

        @Override
        public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
            int call = calls.incrementAndGet();
            if (call == 1) {
                oldEntered.countDown();
                try {
                    if (!releaseOld.await(3, TimeUnit.SECONDS)) {
                        throw new AssertionError("old discovery was not released");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
                return Collections.singletonList(unknownSource("old-id", "custom_conn.yaml"));
            }
            refreshEntered.countDown();
            return Collections.singletonList(unknownSource("fresh-id", "custom_conn.yaml"));
        }
    }

    // ---------------------------------------------------------------
    // 2026-11-26 数据面停摆兜底：投影表读全部超时时，列表按内存快照
    // 筛选分页并显式声明降级；不可忠实过滤的维度宁可失败也不伪装。
    // ---------------------------------------------------------------

    @Test
    void listFallsBackToInMemorySnapshotWhenProjectionStoreFails() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO warm =
                fixture.service.list(new InfrastructureConnectionQuery());
        assertEquals(1, warm.getRecords().size());
        assertFalse(warm.getWarnings().stream()
                .anyMatch(w -> w.contains("检索投影暂不可用")));

        fixture.docMapper.failProjectionRead = true;
        InfrastructureConnectionListVO degraded =
                fixture.service.list(new InfrastructureConnectionQuery());

        assertEquals(1, degraded.getRecords().size());
        assertEquals(1L, degraded.getTotal());
        assertTrue(degraded.isFromCache());
        assertTrue(degraded.getWarnings().stream().anyMatch(
                w -> w.contains("检索投影暂不可用")),
                "降级必须显式声明：" + degraded.getWarnings());

        // 内存兜底仍按同口径筛选：命中环境 1 行，不命中 0 行（0 行带同一降级声明，不伪装成空目录）
        InfrastructureConnectionQuery hit = new InfrastructureConnectionQuery();
        hit.setEnvironments(Collections.singletonList("uat"));
        assertEquals(1, fixture.service.list(hit).getRecords().size());

        InfrastructureConnectionQuery miss = new InfrastructureConnectionQuery();
        miss.setEnvironments(Collections.singletonList("prod"));
        InfrastructureConnectionListVO empty = fixture.service.list(miss);
        assertEquals(0, empty.getRecords().size());
        assertEquals(0L, empty.getTotal());
        assertTrue(empty.getWarnings().stream().anyMatch(
                w -> w.contains("检索投影暂不可用")));
    }

    @Test
    void staleFallbackEntersShortCooldownAfterStoreFailure() {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        fixture.docMapper.failProjectionRead = true;

        InfrastructureConnectionListVO degraded =
                fixture.service.list(new InfrastructureConnectionQuery());
        assertTrue(degraded.getWarnings().stream().anyMatch(
                w -> w.contains("检索投影暂不可用")));
        int mapperReads = fixture.docMapper.observedOffsets.size();

        // 冷却窗口内不再触达投影：停摆期单次投影读 ≥2s，逐页撞=每页都超 2s
        InfrastructureConnectionListVO cooled =
                fixture.service.list(new InfrastructureConnectionQuery());
        assertEquals(mapperReads, fixture.docMapper.observedOffsets.size(),
                "熔断窗口内不应再发投影查询");
        assertEquals(1, cooled.getRecords().size());
        assertTrue(cooled.getWarnings().stream().anyMatch(
                w -> w.contains("检索投影暂不可用")));
    }

    @Test
    void listStillFailsWhenFilterCannotBeAppliedInMemory() {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        fixture.docMapper.failProjectionRead = true;

        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setCredentialStatuses(Collections.singletonList("READABLE"));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> fixture.service.list(query));
        assertFalse(failure.getMessage() != null
                        && failure.getMessage().contains("检索投影暂不可用"),
                "credentialStatuses 无法在内存忠实过滤时必须原样上抛，不得降级伪装");
    }

    @Test
    void findByIdResolvesTheSameRowListReturns() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO listed =
                fixture.service.list(new InfrastructureConnectionQuery());
        String id = listed.getRecords().get(0).getConnectionId();

        InfrastructureConnectionVO direct = fixture.service.findById(id);
        assertNotNull(direct, "list 返回的 id 必须能用 findById 解析");
        assertEquals(id, direct.getConnectionId());
        assertEquals(listed.getRecords().get(0).getDisplayName(), direct.getDisplayName());
        assertNull(fixture.service.findById("infra-does-not-exist"));
    }

    @Test
    void findByIdFallsBackToLiveSnapshotWhenProjectionReadFails() {
        Fixture fixture = fixture(false);
        InfrastructureConnectionListVO warm =
                fixture.service.list(new InfrastructureConnectionQuery());
        String id = warm.getRecords().get(0).getConnectionId();

        fixture.docMapper.failProjectionRead = true;
        InfrastructureConnectionVO fromL1 = fixture.service.findById(id);
        assertNotNull(fromL1, "投影点读停摆时必须回落到 L1 快照（与 list 同源）");
        assertEquals(id, fromL1.getConnectionId());
        assertThrows(RuntimeException.class,
                () -> fixture.service.findById("infra-not-in-any-snapshot"),
                "两处都没有时不得凭空返回 null 伪装「不存在」");
    }

    // ---------------------------------------------------------------
    // 2026-11-26 生产缺陷回归（IllegalMonitorStateException）：读路径抢锁超时后
    // 曾无条件 unlock 未持有的锁 —— 刷新窗口内的并发读（MCP/页面）被翻成
    // 「INTERNAL_ERROR：服务端内部错误」，而不是按设计走降级视图。
    // ---------------------------------------------------------------

    @Test
    void readThatLosesReadLockRaceFallsBackInsteadOfUnlockingUnownedLock() throws Exception {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());

        InfrastructureConnectionQuery empty = new InfrastructureConnectionQuery();
        InfrastructureConnectionSnapshotCache.DiscoveryKey key =
                new InfrastructureConnectionSnapshotCache.DiscoveryKey(
                        empty.getRegions(), empty.getInstances(), empty.getNamespaces(),
                        empty.getGroups(), empty.getCategories(), empty.getProductTypes(),
                        empty.getEnvironments(), empty.getProviderTypes(),
                        empty.getArchitectureTypes(), empty.getAccessModes(),
                        empty.getParseStatuses(), empty.getConnectivityStatuses(),
                        empty.getExportFormats(), empty.getKeyword());

        Field locksField = InfrastructureConnectionServiceImpl.class.getDeclaredField("keyLocks");
        locksField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Object, Object> locks = (Map<Object, Object>) locksField.get(fixture.service);

        Class<?> lockRefClass = Class.forName(
                "io.github.dengmeiluan.infra.core.InfrastructureConnectionServiceImpl$LockRef");
        java.lang.reflect.Constructor<?> ctor = lockRefClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object ref = ctor.newInstance();
        locks.put(key, ref);
        Field lockField = lockRefClass.getDeclaredField("lock");
        lockField.setAccessible(true);
        java.util.concurrent.locks.ReentrantLock lock =
                (java.util.concurrent.locks.ReentrantLock) lockField.get(ref);

        // 另一线程持锁超过 800ms 抢锁窗口：读路径必须降级，不得 unlock 别人的锁。
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> {
            lock.lock();
            held.countDown();
            try {
                release.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(held.await(2, java.util.concurrent.TimeUnit.SECONDS), "持锁线程未就绪");
        try {
            InfrastructureConnectionListVO degraded =
                    fixture.service.list(new InfrastructureConnectionQuery());
            assertEquals(1, degraded.getRecords().size());
            assertTrue(degraded.getWarnings().stream().anyMatch(
                            w -> w.contains("检索投影暂不可用")),
                    "抢锁失败必须按降级视图应答：" + degraded.getWarnings());
        } finally {
            release.countDown();
            holder.join(3000);
        }
    }

    // ---------------------------------------------------------------
    // 2026-11-26 §6.15：悬挂型存储故障（连接握手卡住而非抛错）必须按有界等待降级——
    // 熔断只在异常处 arm，悬挂会把 2s 预算耗尽且永远不触发兜底。
    // ---------------------------------------------------------------

    @Test
    void staleSnapshotIsServedWithinBoundedWaitWhenDiscoveryHangs() throws Exception {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        fixture.clock.advanceSeconds(120);

        java.util.concurrent.CountDownLatch unblock =
                new java.util.concurrent.CountDownLatch(1);
        fixture.gateway.onDiscovery = () -> {
            try {
                unblock.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        };
        long started = System.nanoTime();
        InfrastructureConnectionListVO view;
        try {
            view = fixture.service.list(new InfrastructureConnectionQuery());
        } finally {
            unblock.countDown();
        }
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

        assertTrue(elapsedMs < 3000L,
                "悬挂型存储故障必须按有界等待（≈1.2s）降级，实测 " + elapsedMs + "ms");
        assertEquals(1, view.getRecords().size());
        assertTrue(view.getWarnings().stream().anyMatch(
                        w -> w.contains("检索投影暂不可用")),
                "有界等待降级必须显式声明：" + view.getWarnings());

        int reads = fixture.gateway.discoveryCount;
        fixture.service.list(new InfrastructureConnectionQuery());
        assertEquals(reads, fixture.gateway.discoveryCount,
                "超时后熔断窗口内不得再打 discovery（悬挂源不得被反复撞）");
    }

    @Test
    void staleFallbackDoesNotDuplicateProjectionFallbackWarning() throws Exception {
        Fixture fixture = fixture(false);
        fixture.service.list(new InfrastructureConnectionQuery());
        fixture.clock.advanceSeconds(120);

        java.util.concurrent.CountDownLatch unblock =
                new java.util.concurrent.CountDownLatch(1);
        fixture.gateway.onDiscovery = () -> {
            try {
                unblock.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        };
        InfrastructureConnectionListVO view;
        try {
            view = fixture.service.list(new InfrastructureConnectionQuery());
        } finally {
            unblock.countDown();
        }
        long fallbackWarningCount = view.getWarnings().stream()
                .filter(InfrastructureConnectionServiceImpl.PROJECTION_FALLBACK_WARNING::equals)
                .count();
        assertEquals(1L, fallbackWarningCount,
                "降级告警在单次响应中只能出现一次，实测 warnings=" + view.getWarnings());
    }

    @Test
    void storeFailureClassifierDistinguishesDataAccessFromRealFaults() {
        assertTrue(InfrastructureConnectionServiceImpl.isStoreFailure(
                new org.springframework.dao.DataAccessResourceFailureException(
                        "### Error querying database. Cause: canceling statement due to statement timeout")));
        assertTrue(InfrastructureConnectionServiceImpl.isStoreFailure(
                new RuntimeException("pool exhausted: Connection is not available, request timed out")));
        assertFalse(InfrastructureConnectionServiceImpl.isStoreFailure(
                new IllegalStateException("缺少 SPI 实现 Bean")));
        assertFalse(InfrastructureConnectionServiceImpl.isStoreFailure(
                new RuntimeException("基础设施有效期配置无效")));
    }

    @Test
    void cacheKeepsLastGoodSnapshotBeyondTtlForOutageFallback() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        InfrastructureConnectionSnapshotCache.DiscoveryKey key =
                new InfrastructureConnectionSnapshotCache.DiscoveryKey(
                        query.getRegions(), query.getInstances(), query.getNamespaces(),
                        query.getGroups(), query.getCategories(), query.getProductTypes(),
                        query.getEnvironments(), query.getProviderTypes(),
                        query.getArchitectureTypes(), query.getAccessModes(),
                        query.getParseStatuses(), query.getConnectivityStatuses(),
                        query.getExportFormats(), query.getKeyword());
        InfrastructureConnectionListVO view = new InfrastructureConnectionListVO(
                Collections.<InfrastructureConnectionVO>emptyList(),
                new InfrastructureConnectionOptionsVO(Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList()),
                Collections.emptyList(), NOW.plusSeconds(60), false,
                "snapshot-stale-backbone", NOW, NOW, Collections.emptyList());
        cache.put(key, new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                view, Collections.emptyMap(), NOW.plusSeconds(60)));

        Instant expired = NOW.plusSeconds(600);
        assertFalse(cache.get(key, expired).isPresent(), "L1 过 TTL 必须失效");
        assertTrue(cache.getStale(key).isPresent(), "兜底副本必须跨 TTL 保留");

        InfrastructureConnectionQuery never = new InfrastructureConnectionQuery();
        never.setEnvironments(Collections.singletonList("never-cached"));
        InfrastructureConnectionSnapshotCache.DiscoveryKey neverKey =
                new InfrastructureConnectionSnapshotCache.DiscoveryKey(
                        never.getRegions(), never.getInstances(), never.getNamespaces(),
                        never.getGroups(), never.getCategories(), never.getProductTypes(),
                        never.getEnvironments(), never.getProviderTypes(),
                        never.getArchitectureTypes(), never.getAccessModes(),
                        never.getParseStatuses(), never.getConnectivityStatuses(),
                        never.getExportFormats(), never.getKeyword());
        assertFalse(cache.getStale(neverKey).isPresent(),
                "未写入过的 key 不得凭空有兜底");
    }

    @Test
    void discoveryUsesBoundedVirtualThreadsAndPublishesInDeterministicOrder() {
        List<SourceLocator> sources = java.util.stream.IntStream.range(0, 24)
                .mapToObj(index -> mysqlSource(String.format("parallel-%02d", 23 - index)))
                .toList();
        CountDownLatch concurrentSources = new CountDownLatch(2);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return sources;
            }

            @Override
            public <T> T withResolvedConnection(SourceLocator source,
                                                Function<ResolvedInfrastructureConnection, T> callback) {
                assertTrue(Thread.currentThread().isVirtual());
                maximum.accumulateAndGet(active.incrementAndGet(), Math::max);
                concurrentSources.countDown();
                try {
                    assertTrue(concurrentSources.await(2, TimeUnit.SECONDS),
                            "at least two source resolutions must overlap");
                    return callback.apply(new ResolvedInfrastructureConnection(
                            source, source.getConnectionId(), "db.example.test:3306", "reader",
                            SecretState.AVAILABLE, "SUCCESS", null, Collections.emptyMap(),
                            Collections.singletonMap("password", "parallel-private-secret"),
                            Collections.emptyMap()));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                } finally {
                    active.decrementAndGet();
                }
            }
        };
        InfrastructureConnectionServiceImpl service = service(resolver);
        InfrastructureConnectionQuery parallelQuery = new InfrastructureConnectionQuery();
        parallelQuery.setPageSize(50);
        InfrastructureConnectionListVO result = service.refresh(parallelQuery);

        assertEquals(sources.stream().map(SourceLocator::getConnectionId).sorted().toList(),
                result.getRecords().stream().map(InfrastructureConnectionVO::getConnectionId).toList(),
                () -> "records=" + result.getRecords() + " warnings=" + result.getWarnings()
                        + " statuses=" + result.getSourceStatuses());
        assertTrue(maximum.get() >= 2);
        assertTrue(maximum.get() <= 8, "discovery must protect downstream services");
        assertFalse(result.toString().contains("parallel-private-secret"));
    }

    @Test
    void duplicateDiscoveryIdsAreRejectedBeforeAnyContentIsResolved() {
        AtomicInteger resolutions = new AtomicInteger();
        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                return Arrays.asList(mysqlSource("duplicate"), mysqlSource("duplicate"));
            }

            @Override
            public <T> T withResolvedConnection(SourceLocator source,
                                                Function<ResolvedInfrastructureConnection, T> callback) {
                resolutions.incrementAndGet();
                return callback.apply(new ResolvedInfrastructureConnection(source, "same",
                        "db.example.test:3306", "reader", SecretState.AVAILABLE, "SUCCESS", null,
                        Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()));
            }
        };

        assertThrows(BizException.class, () -> service(resolver).refresh(new InfrastructureConnectionQuery()));
        assertEquals(0, resolutions.get());
    }

    private static final class Fixture {
        private final InfrastructureConnectionService service;
        private final InfrastructureConnectionSnapshotCache cache;
        private final FakeGateway gateway;
        private final InfrastructureModuleProperties properties;
        private final MutableClock clock;
        private final MirroringDocMapper docMapper;

        private Fixture(InfrastructureConnectionService service,
                        InfrastructureConnectionSnapshotCache cache,
                        FakeGateway gateway,
                        InfrastructureModuleProperties properties,
                        MutableClock clock,
                        MirroringDocMapper docMapper) {
            this.service = service;
            this.cache = cache;
            this.gateway = gateway;
            this.properties = properties;
            this.clock = clock;
            this.docMapper = docMapper;
        }
    }

    private static final class FakeGateway implements MseNacosGateway {
        private final boolean includeUnknown;
        private int discoveryCount;
        private int contentReadCount;
        private String content = "ro_host=readonly-db.test:3306\n"
                + "ro_user=synthetic-readonly-user\n"
                + "ro_passwd=synthetic-readonly-secret\n";
        private Runnable onDiscovery;
        private Runnable onContentRead;

        private FakeGateway(boolean includeUnknown) {
            this.includeUnknown = includeUnknown;
        }

        @Override
        public List<MseCluster> listClusters(AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
            discoveryCount++;
            if (onDiscovery != null) {
                Runnable callback = onDiscovery;
                onDiscovery = null;
                callback.run();
            }
            return Collections.singletonList(
                    new MseCluster("instance-allowed-id", "mse-allowed", regionId));
        }

        @Override
        public List<MseNamespace> listNamespaces(AliyunCredentialDomain domain, String regionId, String instanceId) {
            return Collections.singletonList(new MseNamespace("namespace-uat-id", "uat"));
        }

        @Override
        public List<NacosConfigMetadata> listConfigs(AliyunCredentialDomain domain, String regionId, String instanceId,
                                                      String namespaceId, String group,
                                                      int pageNum, int pageSize) {
            List<NacosConfigMetadata> result = new ArrayList<>();
            result.add(new NacosConfigMetadata("mysql_conn.properties", group, "properties"));
            if (includeUnknown) {
                result.add(new NacosConfigMetadata("custom_conn.yaml", group, "yaml"));
            }
            return result;
        }

        @Override
        public String getConfigContent(AliyunCredentialDomain domain, String regionId, String instanceId, String namespaceId,
                                       String group, String dataId) {
            contentReadCount++;
            if (onContentRead != null) {
                Runnable callback = onContentRead;
                onContentRead = null;
                callback.run();
            }
            return content;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        private void advanceSeconds(long seconds) {
            current = current.plusSeconds(seconds);
        }

        private void set(Instant instant) {
            current = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
