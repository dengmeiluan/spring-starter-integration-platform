package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.detail.InfrastructureResourceDetailPanelProviderRegistry;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureAliyunCloudInventoryProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudInventoryProvider;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableSchemaDiffVO;
import io.github.dengmeiluan.infra.web.InfrastructureTableSchemaDiffController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 覆盖云环境错配根治、定位器过滤/诊断/缓存/首页加速/表结构 Diff 及云 Provider cloudAccountEnv 透传。
 */
class InfrastructureCloudEnvironmentAndLocatorUpgradeTest {

    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final InfrastructureAccessScope READ_ONLY_WITH_PROD =
            new InfrastructureAccessScope(true, false);

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourceScanStateMapper scanStateMapper;
    private InfrastructureResourceSearchDocMapper docMapper;
    private InfrastructureResourcePolicy policy;
    private InfrastructureResourceScannerRegistry scannerRegistry;
    private InfrastructureResourceDetailPanelProviderRegistry panelRegistry;
    private InfrastructureResourceLocatorServiceImpl service;

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        scanStateMapper = mock(InfrastructureResourceScanStateMapper.class);
        docMapper = mock(InfrastructureResourceSearchDocMapper.class);
        policy = mock(InfrastructureResourcePolicy.class);
        scannerRegistry = mock(InfrastructureResourceScannerRegistry.class);
        panelRegistry = mock(InfrastructureResourceDetailPanelProviderRegistry.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);

        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper,
                scanStateMapper,
                policy,
                mock(InfrastructureSourceProviderRegistry.class),
                scannerRegistry,
                mock(InfrastructureResourceScanCoordinator.class),
                mock(InfrastructureResourceCatalogService.class),
                mock(InfrastructureAliyunConsoleLinkBuilder.class),
                mock(InfrastructureSelfHostedConsoleLinkBuilder.class),
                new InfrastructureModuleProperties(),
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
        service.setPanelResourceRegistry(panelRegistry);
        service.setSearchDocMapper(docMapper);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static InfrastructureResourceCatalog row(
            String resourceKey, String env, String instanceId, String instanceName,
            InfrastructureProviderType provider, InfrastructureProductType product,
            InfrastructureResourceType type, String name, String parentPath) {
        InfrastructureResourceCatalog r = new InfrastructureResourceCatalog();
        r.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        r.setResourceKey(resourceKey);
        r.setLogicalFamilyKey(repeat('f', 64));
        r.setLogicalResourceName(name);
        r.setResourceName(name);
        r.setParentPath(parentPath);
        r.setEnvironment(env);
        r.setProviderType(provider);
        r.setProductType(product);
        r.setResourceType(type);
        r.setRegionId("ap-shanghai");
        r.setInstanceId(instanceId);
        r.setInstanceName(instanceName);
        r.setRegistrationAlias(provider.name().toLowerCase() + "-" + env);
        if (provider == InfrastructureProviderType.NACOS) {
            r.setNamespaceId("ns-" + env);
            r.setNamespaceName(env);
            r.setConfigGroup("DEFAULT_GROUP");
            r.setDataId(product.name().toLowerCase() + ".properties");
        }
        r.setActive(Boolean.TRUE);
        InfrastructureSource src = InfrastructureSource.builder()
                .providerType(provider).environment(env).regionId("ap-shanghai")
                .productType(product).registrationAlias(r.getRegistrationAlias())
                .instanceId(instanceId).instanceName(instanceName)
                .namespaceId(r.getNamespaceId()).namespaceName(r.getNamespaceName())
                .group(r.getConfigGroup()).dataId(r.getDataId())
                .safeAttributes(Collections.emptyMap()).build();
        r.setSourceKey(new InfrastructureResourceKeyFactory().sourceKey(src));
        return r;
    }

    private static InfrastructureAllowedLocation allowedOf(InfrastructureResourceCatalog r) {
        return InfrastructureAllowedLocation.builder()
                .providerType(r.getProviderType())
                .environment(r.getEnvironment())
                .regionId(r.getRegionId())
                .productType(r.getProductType())
                .registrationAlias(r.getRegistrationAlias())
                .instanceId(r.getInstanceId())
                .namespaceId(r.getNamespaceId())
                .namespaceName(r.getNamespaceName())
                .group(r.getConfigGroup())
                .dataId(r.getDataId())
                .allowedResourceTypes(Collections.singleton(r.getResourceType()))
                .build();
    }

    private static InfrastructureResourceScanState validState(InfrastructureResourceCatalog r, String category) {
        String locatorSourceKey = locatorDigest(
                r.getRegionId(), r.getInstanceId(), r.getNamespaceId(),
                r.getConfigGroup(), r.getDataId());
        String connectionId = "infra-" + locatorDigest(
                locatorSourceKey, r.getInstanceName(), r.getNamespaceName(),
                "properties", category, r.getProductType().name());
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        state.setSourceKey(r.getSourceKey());
        state.setLocatorConnectionId(connectionId);
        state.setLocatorSourceKey(locatorSourceKey);
        state.setLocatorConfigFormat("properties");
        state.setLocatorCategory(category);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        state.setLastSuccessAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        return state;
    }

    private static String locatorDigest(String... values) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                if (value == null) {
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                } else {
                    byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    int len = bytes.length;
                    digest.update((byte) (len >>> 24));
                    digest.update((byte) (len >>> 16));
                    digest.update((byte) (len >>> 8));
                    digest.update((byte) len);
                    digest.update(bytes);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void cloudEnvironmentResolverAppliesTagThenInstanceRegexThenRegisteredEnv() {
        Map<String, String> tagged = Collections.singletonMap("env", "uat");
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "prd-rmq-price", tagged), "云标签 env 优先级最高");

        assertEquals("qa", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "qa2-rmq-5-tx", Collections.emptyMap()));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "uat2-rmq-5-tx", Collections.emptyMap()));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "uat-rmq", Collections.emptyMap()));
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "qa2-kafka-tx", Collections.emptyMap()));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "uat2-rabbitmq-tx", Collections.emptyMap()));
        assertEquals("prod", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "prd-rmq-price", Collections.emptyMap()));
        assertEquals("test", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "sit-mq-01", Collections.emptyMap()));
        assertEquals("dev", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prod", "dev-rmq-1", Collections.emptyMap()));

        assertEquals("prod", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                "prd", "shared-cluster-01", Collections.emptyMap()), "无线索时回退规范化登记环境");
        assertEquals("prod", InfrastructureCloudEnvironmentResolver.credentialEnvironment(
                "qa", Collections.singletonMap("cloudAccountEnv", "prod")));
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.credentialEnvironment(
                "qa", Collections.emptyMap()));

        // resolvedCatalogEnvironment: fail-closed 生产红线 + test/sit -> qa + 多环境判定
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "qa2-rmq-5-tx", Collections.emptyMap()));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "uat2-rmq-5-tx", Collections.emptyMap()));
        assertEquals("dev", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "dev-rmq-1", Collections.emptyMap()));
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "sit-mq-01", Collections.emptyMap()), "test/sit 在目录规范集中安全映射为 qa");
        assertEquals("prod", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "prd-rmq-price", Collections.emptyMap()));
        assertEquals("prod", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "prod", "shared-cluster-01", Collections.emptyMap()));
        // Fail-Closed 生产红线：非 prod 账号绝不允许因实例名或标签含 prd/prod 而提升为 prod
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "qa", "prd-rmq-price", Collections.emptyMap()));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "uat", "prod-kafka-1", Collections.singletonMap("env", "prod")));
        assertEquals("dev", InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                "dev", "prd-db-01", Collections.emptyMap()));

        assertTrue(InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                "prod", Collections.emptySet()));
        assertTrue(InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                "prod", null));
        assertFalse(InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                "prod", Collections.singleton("rmq-1")));
        assertFalse(InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                "uat", Collections.emptySet()));
    }

    @Test
    void filterLocationsByEnvironmentFixesSingleCloudAccountQaUatProdMixup() {
        String rk = repeat('a', 64);
        InfrastructureResourceCatalog qa = row(rk, "prod", "rmq-qa", "qa2-rmq-5-tx",
                InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "price_tick", null);
        InfrastructureResourceCatalog uat2 = row(rk, "prod", "rmq-uat2", "uat2-rmq-5-tx",
                InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "price_tick", null);
        InfrastructureResourceCatalog uat = row(rk, "prod", "rmq-uat", "uat-rmq",
                InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "price_tick", null);
        InfrastructureResourceCatalog prod = row(rk, "prod", "rmq-prd", "prd-rmq-price",
                InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "price_tick", null);
        List<InfrastructureResourceCatalog> all = Arrays.asList(qa, uat2, uat, prod);

        List<InfrastructureResourceCatalog> uatPicked =
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(all, "uat");
        assertEquals(2, uatPicked.size());
        assertEquals("rmq-uat2", uatPicked.get(0).getInstanceId());
        assertEquals("rmq-uat", uatPicked.get(1).getInstanceId());

        List<InfrastructureResourceCatalog> qaPicked =
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(all, "qa");
        assertEquals(1, qaPicked.size());
        assertEquals("rmq-qa", qaPicked.get(0).getInstanceId());

        List<InfrastructureResourceCatalog> prodPicked =
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(all, "prod");
        assertEquals(1, prodPicked.size());
        assertEquals("rmq-prd", prodPicked.get(0).getInstanceId(),
                "?environment=prod 只能选中真正的 prd-rmq-price，绝不可误选 qa2/uat2");
    }

    @Test
    void detailPanelsThrowsClearAvailableEnvironmentsDiagnosticWhenRequestedEnvMissing() {
        String rk = repeat('b', 64);
        InfrastructureResourceCatalog prodRow = row(rk, "prod", "rmq-prd", "prd-rmq-price",
                InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "price_tick", null);
        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rk))
                .thenReturn(prodRow);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, prodRow.getLogicalFamilyKey(), rk))
                .thenReturn(Collections.singletonList(prodRow));
        when(policy.allowedCatalogScope(eq(READ_ONLY_WITH_PROD), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowedOf(prodRow)));
        when(panelRegistry.supports(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC))
                .thenReturn(true);

        InfrastructureCatalogException ex = assertThrows(InfrastructureCatalogException.class,
                () -> service.detailPanels(rk, "dev", READ_ONLY_WITH_PROD));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("dev"));
        assertTrue(ex.getMessage().contains("prod"));
    }

    @Test
    void topicConfigsConsumerGroupDetailsAndIndexMappingCacheAndFailover() {
        String rkTopic = repeat('c', 64);
        InfrastructureResourceCatalog kafkaLoc1 = row(rkTopic, "uat", "kafka-1", "uat-kafka-1",
                InfrastructureProviderType.NACOS, InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null);
        InfrastructureResourceCatalog kafkaLoc2 = row(rkTopic, "uat", "kafka-2", "uat-kafka-2",
                InfrastructureProviderType.NACOS, InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null);
        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rkTopic))
                .thenReturn(kafkaLoc1);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, kafkaLoc1.getLogicalFamilyKey(), rkTopic))
                .thenReturn(Arrays.asList(kafkaLoc1, kafkaLoc2));

        String rkCg = repeat('d', 64);
        InfrastructureResourceCatalog cgLoc = row(rkCg, "uat", "kafka-1", "uat-kafka-1",
                InfrastructureProviderType.NACOS, InfrastructureProductType.KAFKA,
                InfrastructureResourceType.CONSUMER_GROUP, "grp-orders", null);
        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rkCg))
                .thenReturn(cgLoc);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, cgLoc.getLogicalFamilyKey(), rkCg))
                .thenReturn(Collections.singletonList(cgLoc));

        String rkEs = repeat('e', 64);
        InfrastructureResourceCatalog esLoc = row(rkEs, "uat", "es-1", "uat-es-1",
                InfrastructureProviderType.NACOS, InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INDEX, "orders-idx", null);
        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rkEs))
                .thenReturn(esLoc);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, esLoc.getLogicalFamilyKey(), rkEs))
                .thenReturn(Collections.singletonList(esLoc));

        when(policy.allowedCatalogScope(eq(READ_ONLY_WITH_PROD), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Arrays.asList(allowedOf(kafkaLoc1), allowedOf(kafkaLoc2), allowedOf(cgLoc), allowedOf(esLoc)));
        List<InfrastructureResourceScanState> allStates = Arrays.asList(
                validState(kafkaLoc1, "MESSAGE_QUEUE"),
                validState(kafkaLoc2, "MESSAGE_QUEUE"),
                validState(esLoc, "SEARCH"));
        when(scanStateMapper.selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<String> keys = (List<String>) inv.getArgument(1);
                    List<InfrastructureResourceScanState> matched = new java.util.ArrayList<InfrastructureResourceScanState>();
                    for (InfrastructureResourceScanState st : allStates) {
                        if (keys != null && keys.contains(st.getSourceKey())) {
                            matched.add(st);
                        }
                    }
                    return matched;
                });

        InfrastructureResourceScanner kafkaScanner = mock(InfrastructureResourceScanner.class);
        InfrastructureResourceScanner esScanner = mock(InfrastructureResourceScanner.class);
        when(scannerRegistry.require(InfrastructureProductType.KAFKA)).thenReturn(kafkaScanner);
        when(scannerRegistry.require(InfrastructureProductType.ELASTICSEARCH)).thenReturn(esScanner);

        AtomicInteger topicCalls = new AtomicInteger(0);
        when(kafkaScanner.topicConfigs(any(), any())).thenAnswer(inv -> {
            int n = topicCalls.incrementAndGet();
            if (n == 1) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE);
            }
            return new InfrastructureResourceDefinitionVO("cleanup.policy=delete");
        });
        when(kafkaScanner.consumerGroupDetails(any(), any())).thenReturn(
                new InfrastructureResourceDefinitionVO("state=Stable"));
        when(esScanner.indexMapping(any(), any())).thenReturn(
                new InfrastructureResourceDefinitionVO("{\"mappings\":{}}"));

        // Failover loc1 -> loc2, then 2nd call hits 30s cache
        InfrastructureResourceDefinitionVO cfg1 = service.topicConfigs(rkTopic, READ_ONLY_WITH_PROD);
        InfrastructureResourceDefinitionVO cfg2 = service.topicConfigs(rkTopic, READ_ONLY_WITH_PROD);
        assertTrue(cfg1.getDefinitionText().contains("cleanup.policy"));
        assertEquals(cfg1.getDefinitionText(), cfg2.getDefinitionText());
        assertEquals(2, topicCalls.get(), "首位置失败 failover 到次位置后，第二次请求应命中 30s 缓存");

        // Consumer group cached
        service.consumerGroupDetails(rkCg, READ_ONLY_WITH_PROD);
        service.consumerGroupDetails(rkCg, READ_ONLY_WITH_PROD);
        verify(kafkaScanner, times(1)).consumerGroupDetails(any(), any());

        // Index mapping cached
        service.indexMapping(rkEs, "uat", READ_ONLY_WITH_PROD);
        service.indexMapping(rkEs, "uat", READ_ONLY_WITH_PROD);
        verify(esScanner, times(1)).indexMapping(any(), any());
    }

    @Test
    void unfilteredPageOneSearchReusesWarmCatalogStatsLogicalCount() {
        InfrastructureResourceCatalog sample = row(repeat('a', 64), "uat", "mysql-1", "uat-mysql",
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "app");
        when(policy.allowedCatalogScope(eq(READ_ONLY_WITH_PROD), any(), anySet()))
                .thenReturn(Collections.singletonList(allowedOf(sample)));
        when(catalogMapper.selectAuthorizedSourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(sample.getSourceKey()));

        InfrastructureCatalogStatsAggregateVO totalRow = new InfrastructureCatalogStatsAggregateVO();
        totalRow.setLogicalCount(12345L);
        totalRow.setMemberSum(200000L);
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(totalRow));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenReturn(Collections.emptyList());

        InfrastructureCatalogStatsVO stats = service.catalogStats(READ_ONLY_WITH_PROD);
        assertEquals(12345L, stats.getLogicalCount());

        InfrastructureResourceQuery req = new InfrastructureResourceQuery();
        req.setPageNum(1);
        req.setPageSize(20);
        PageResult<InfrastructureResourceGroupVO> search = service.search(req, READ_ONLY_WITH_PROD);

        assertEquals(12345L, search.getTotal(), "无过滤条件首页搜索必须复用热 catalogStats 逻辑总数");
        verify(docMapper, never()).count(any(), any(), any(), any());
    }

    @Test
    void tableSchemaDiffComputesColumnsIndexesMetricsDdlAndControllerExposesNoStore() {
        String rk = repeat('f', 64);
        InfrastructureResourceCatalog uatTable = row(rk, "uat", "db-uat", "uat-mysql",
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade");
        InfrastructureResourceCatalog prodTable = row(rk, "prod", "db-prod", "prd-mysql",
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade");
        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rk))
                .thenReturn(uatTable);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, uatTable.getLogicalFamilyKey(), rk))
                .thenReturn(Arrays.asList(uatTable, prodTable));
        when(policy.allowedCatalogScope(eq(READ_ONLY_WITH_PROD), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Arrays.asList(allowedOf(uatTable), allowedOf(prodTable)));
        List<InfrastructureResourceScanState> dbStates = Arrays.asList(
                validState(uatTable, "DATABASE"),
                validState(prodTable, "DATABASE"));
        when(scanStateMapper.selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<String> keys = (List<String>) inv.getArgument(1);
                    List<InfrastructureResourceScanState> matched = new java.util.ArrayList<InfrastructureResourceScanState>();
                    for (InfrastructureResourceScanState st : dbStates) {
                        if (keys != null && keys.contains(st.getSourceKey())) {
                            matched.add(st);
                        }
                    }
                    return matched;
                });

        InfrastructureResourceScanner dbScanner = mock(InfrastructureResourceScanner.class);
        when(scannerRegistry.require(InfrastructureProductType.MYSQL)).thenReturn(dbScanner);

        InfrastructureTableMetadataVO leftMeta = new InfrastructureTableMetadataVO(
                "orders", "uat", InfrastructureProviderType.NACOS, "db-uat", "uat-mysql", "trade",
                NOW, "订单表",
                Arrays.asList(
                        new InfrastructureTableColumnVO("id", "bigint", 20L, null, null, false, null, 1, false, true, "PK"),
                        new InfrastructureTableColumnVO("amount", "decimal", null, 10, 2, false, "0.00", null, false, false, "金额"),
                        new InfrastructureTableColumnVO("legacy_flag", "tinyint", 4L, null, null, true, null, null, false, false, "旧标记")),
                Arrays.asList(
                        new InfrastructureTableIndexVO("PRIMARY", true, true, Collections.singletonList("id"), null),
                        new InfrastructureTableIndexVO("idx_legacy", false, false, Collections.singletonList("legacy_flag"), null)),
                "CREATE TABLE orders (\n  id bigint NOT NULL,\n  amount decimal(10,2),\n  legacy_flag tinyint\n);",
                null, false, 1000L, "information_schema.TABLE_ROWS", null, 3072L, 1024L, 4096L);

        InfrastructureTableMetadataVO rightMeta = new InfrastructureTableMetadataVO(
                "orders", "prod", InfrastructureProviderType.NACOS, "db-prod", "prd-mysql", "trade",
                NOW, "订单表",
                Arrays.asList(
                        new InfrastructureTableColumnVO("id", "bigint", 20L, null, null, false, null, 1, false, true, "PK"),
                        new InfrastructureTableColumnVO("amount", "decimal", null, 18, 4, false, "0.0000", null, false, false, "金额"),
                        new InfrastructureTableColumnVO("currency", "varchar", 8L, null, null, false, "'CNY'", null, false, false, "币种")),
                Arrays.asList(
                        new InfrastructureTableIndexVO("PRIMARY", true, true, Collections.singletonList("id"), null),
                        new InfrastructureTableIndexVO("idx_currency", false, false, Collections.singletonList("currency"), null)),
                "CREATE TABLE orders (\n  id bigint NOT NULL,\n  amount decimal(18,4),\n  currency varchar(8)\n);",
                null, false, 5500L, "information_schema.TABLE_ROWS", null, 12288L, 4096L, 16384L);

        when(dbScanner.tableMetadata(any(), any())).thenAnswer(inv -> {
            InfrastructureSource src = inv.getArgument(0);
            return "uat".equals(src.getEnvironment()) ? leftMeta : rightMeta;
        });

        InfrastructureTableSchemaDiffVO diff = service.tableSchemaDiff(
                rk, "uat", "prod", null, null, READ_ONLY_WITH_PROD);
        assertFalse(diff.isIdentical());
        assertEquals(1, diff.getColumnDiff().getAdded().size());
        assertEquals("currency", diff.getColumnDiff().getAdded().get(0).getName());
        assertEquals(1, diff.getColumnDiff().getRemoved().size());
        assertEquals("legacy_flag", diff.getColumnDiff().getRemoved().get(0).getName());
        assertEquals(1, diff.getColumnDiff().getChanged().size());
        assertEquals("amount", diff.getColumnDiff().getChanged().get(0).getName());
        assertEquals(1, diff.getIndexDiff().getAdded().size());
        assertEquals("idx_currency", diff.getIndexDiff().getAdded().get(0).getName());
        assertEquals(1, diff.getIndexDiff().getRemoved().size());
        assertEquals("idx_legacy", diff.getIndexDiff().getRemoved().get(0).getName());
        assertEquals(Long.valueOf(4500L), diff.getRowCountDiff());
        assertEquals(Long.valueOf(12288L), diff.getStorageBytesDiff());
        assertTrue(diff.getDdlDiffLines().stream().anyMatch(line -> line.startsWith("+") && line.contains("currency")));
        assertTrue(diff.getDdlDiffLines().stream().anyMatch(line -> line.startsWith("-") && line.contains("legacy_flag")));

        // 同环境比对 -> identical = true
        InfrastructureTableSchemaDiffVO same = service.tableSchemaDiff(
                rk, "uat", "uat", null, null, READ_ONLY_WITH_PROD);
        assertTrue(same.isIdentical());

        // 验证独立 Controller 端点
        InfrastructureTableSchemaDiffController controller = new InfrastructureTableSchemaDiffController(
                service, (InfrastructureAuditDigestService) null, null);
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("tester", "n/a", "infra:resource-locator:view"));
        try {
            MockHttpServletRequest httpRequest = new MockHttpServletRequest("GET", "/api/infrastructure/resource-locator/" + rk + "/table-schema-diff");
            httpRequest.addParameter("leftEnvironment", "uat");
            httpRequest.addParameter("rightEnvironment", "prod");
            ResponseEntity<Result<InfrastructureTableSchemaDiffVO>> resp = controller.tableSchemaDiff(
                    rk, "uat", "prod", null, null, httpRequest);
            assertEquals(200, resp.getStatusCodeValue());
            assertEquals("no-store", resp.getHeaders().getCacheControl());
            assertNotNull(resp.getBody().getData());
            assertFalse(resp.getBody().getData().isIdentical());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void tencentAndAliyunProvidersStampCloudAccountEnvInSafeAttributes() {
        InfrastructureModuleProperties props = new InfrastructureModuleProperties();
        props.getResourceCatalog().setEnabled(true);
        props.getResourceCatalog().setProductionObservationEnabled(true);
        props.getResourceCatalog().setProductionObservationProducts(
                Arrays.asList("ROCKETMQ", "KAFKA", "RABBITMQ"));

        AliyunCatalogSourceRegistration tReg = new AliyunCatalogSourceRegistration();
        tReg.setEnabled(true);
        tReg.setEnvironment("prod");
        tReg.setRegionId("ap-shanghai");
        tReg.setProductType(InfrastructureProductType.ROCKETMQ);
        tReg.setInstanceIds(Collections.emptySet());
        props.getResourceCatalog().setTencentSources(
                Collections.singletonMap("tencent-prod-sh", tReg));

        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> txInst = new LinkedHashMap<String, Object>();
        txInst.put("InstanceId", "rmq-uat2");
        txInst.put("InstanceName", "uat2-rmq-5-tx");
        txInst.put("InstanceStatus", "RUNNING");
        Map<String, Object> txResp = new LinkedHashMap<String, Object>();
        txResp.put("available", Boolean.TRUE);
        txResp.put("result", Collections.singletonMap("Response",
                Collections.singletonMap("Data", Collections.singletonList(txInst))));
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap())).thenReturn(txResp);

        InfrastructureTencentCloudInventoryProvider tProvider =
                new InfrastructureTencentCloudInventoryProvider(cloud, props, Clock.fixed(NOW, ZoneOffset.UTC));
        // uat2-rmq-5-tx 属于 uat 真实业务环境：在 uat 轮次认领，并保留 cloudAccountEnv=prod
        InfrastructureSourceDiscovery tUatDiscovery = tProvider.discoverSources(
                InfrastructureScanScope.builder()
                        .environment("uat")
                        .providerTypes(Collections.singleton(InfrastructureProviderType.TENCENT))
                        .productTypes(Collections.singleton(InfrastructureProductType.ROCKETMQ))
                        .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                        .regionIds(Collections.singleton("ap-shanghai"))
                        .registrationAliases(Collections.emptySet())
                        .build());
        assertEquals(InfrastructureScanStatus.SUCCESS, tUatDiscovery.getStatus());
        assertEquals(1, tUatDiscovery.getSources().size());
        assertEquals("uat", tUatDiscovery.getSources().get(0).getEnvironment());
        assertEquals("prod", tUatDiscovery.getSources().get(0).getSafeAttributes().get("cloudAccountEnv"));
        assertEquals("uat", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(tUatDiscovery.getSources().get(0)));

        // prod 轮次过滤掉 uat2-rmq-5-tx，且因云 API 返回了实例，绝不误报 SOURCE_DISCOVERY_EMPTY
        InfrastructureSourceDiscovery tProdDiscovery = tProvider.discoverSources(
                InfrastructureScanScope.builder()
                        .environment("prod")
                        .providerTypes(Collections.singleton(InfrastructureProviderType.TENCENT))
                        .productTypes(Collections.singleton(InfrastructureProductType.ROCKETMQ))
                        .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                        .regionIds(Collections.singleton("ap-shanghai"))
                        .registrationAliases(Collections.emptySet())
                        .build());
        assertEquals(InfrastructureScanStatus.SUCCESS, tProdDiscovery.getStatus());
        assertTrue(tProdDiscovery.getSources().isEmpty());
        verify(cloud, times(1)).query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap());

        AliyunCatalogSourceRegistration aReg = new AliyunCatalogSourceRegistration();
        aReg.setEnabled(true);
        aReg.setEnvironment("prod");
        aReg.setRegionId("cn-shanghai");
        aReg.setProductType(InfrastructureProductType.KAFKA);
        aReg.setInstanceIds(Collections.emptySet());
        props.getResourceCatalog().setAliyunRegions(Collections.singletonList("cn-shanghai"));
        props.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("aliyun-prod-sh", aReg));

        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        when(gateway.listInstances(eq("prod"), eq("cn-shanghai"), eq(InfrastructureProductType.KAFKA)))
                .thenReturn(Collections.singletonList(new CloudInfrastructureInstance(
                        "alikafka_post-cn-1", "qa2-kafka-ali", "RUNNING", "2.2.0", "normal",
                        Collections.emptyMap())));

        InfrastructureAliyunCloudInventoryProvider aProvider =
                new InfrastructureAliyunCloudInventoryProvider(gateway, props, Clock.fixed(NOW, ZoneOffset.UTC), null);
        // qa2-kafka-ali 属于 qa 真实业务环境：在 qa 轮次认领，并保留 cloudAccountEnv=prod
        InfrastructureSourceDiscovery aQaDiscovery = aProvider.discoverSources(
                InfrastructureScanScope.builder()
                        .environment("qa")
                        .providerTypes(Collections.singleton(InfrastructureProviderType.ALIYUN))
                        .productTypes(Collections.singleton(InfrastructureProductType.KAFKA))
                        .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                        .regionIds(Collections.singleton("cn-shanghai"))
                        .registrationAliases(Collections.emptySet())
                        .build());
        assertEquals(InfrastructureScanStatus.SUCCESS, aQaDiscovery.getStatus());
        assertEquals(1, aQaDiscovery.getSources().size());
        assertEquals("qa", aQaDiscovery.getSources().get(0).getEnvironment());
        assertEquals("prod", aQaDiscovery.getSources().get(0).getSafeAttributes().get("cloudAccountEnv"));
        assertEquals("qa", InfrastructureCloudEnvironmentResolver.effectiveEnvironment(aQaDiscovery.getSources().get(0)));

        // prod 轮次返回空且 SUCCESS（零虚假 SOURCE_DISCOVERY_EMPTY），且命中 15s 账号级缓存仅调 1 次云 API
        InfrastructureSourceDiscovery aProdDiscovery = aProvider.discoverSources(
                InfrastructureScanScope.builder()
                        .environment("prod")
                        .providerTypes(Collections.singleton(InfrastructureProviderType.ALIYUN))
                        .productTypes(Collections.singleton(InfrastructureProductType.KAFKA))
                        .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                        .regionIds(Collections.singleton("cn-shanghai"))
                        .registrationAliases(Collections.emptySet())
                        .build());
        assertEquals(InfrastructureScanStatus.SUCCESS, aProdDiscovery.getStatus());
        assertTrue(aProdDiscovery.getSources().isEmpty());
        verify(gateway, times(1)).listInstances(eq("prod"), eq("cn-shanghai"), eq(InfrastructureProductType.KAFKA));
    }

    @Test
    void verificationSourceDoesNotLeakTableChildAttributesIntoNacosSource() {
        String rk = repeat('f', 64);
        InfrastructureResourceCatalog tableRow = row(rk, "qa", "mse-qa", "qa-nacos",
                InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "abs_bond_basic_info", "bond_abs");
        tableRow.setSafeAttributes("{\"tableType\":\"BASE TABLE\",\"engine\":\"InnoDB\"}");
        tableRow.setStructureFingerprint("3bf9fe963bed00000000000000000000");

        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, rk)).thenReturn(tableRow);
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, tableRow.getLogicalFamilyKey(), rk))
                .thenReturn(Collections.singletonList(tableRow));
        when(scanStateMapper.selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(validState(tableRow, "DATABASE")));
        when(policy.allowedCatalogScope(eq(READ_ONLY_WITH_PROD), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowedOf(tableRow)));
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(scannerRegistry.require(InfrastructureProductType.MYSQL)).thenReturn(scanner);
        InfrastructureTableMetadataVO expectedMeta = new InfrastructureTableMetadataVO(
                "3bf9fe963bed", "qa", InfrastructureProviderType.NACOS, "mse-qa",
                "bond_abs", "abs_bond_basic_info", NOW, null,
                Collections.emptyList(), Collections.emptyList());
        when(scanner.tableMetadata(any(InfrastructureSource.class), any(InfrastructureVerificationTarget.class)))
                .thenAnswer(inv -> {
                    InfrastructureSource passedSource = inv.getArgument(0);
                    assertTrue(passedSource.getSafeAttributes().isEmpty(),
                            "NACOS TABLE 行的子资源 safeAttributes 绝不可灌入 InfrastructureSource");
                    return expectedMeta;
                });

        InfrastructureTableMetadataVO actual = service.tableMetadata(rk, null, "qa", READ_ONLY_WITH_PROD);
        assertEquals(expectedMeta, actual);
    }

    @Test
    void scannersRouteCloudCredentialsViaCloudAccountEnvAndPropagateToChildren() {
        InfrastructureModuleProperties props = new InfrastructureModuleProperties();
        props.getResourceCatalog().setEnabled(true);
        InfrastructureResourcePolicy allowPolicy = mock(InfrastructureResourcePolicy.class);
        InfrastructureResourceKeyFactory keyFactory = new InfrastructureResourceKeyFactory();

        // 1) RocketMQ ALIYUN: source.environment=qa, cloudAccountEnv=prod -> cloudGateway 必传 "prod"，子资源透传 cloudAccountEnv
        AliyunCloudInventoryGateway rmqGateway = mock(AliyunCloudInventoryGateway.class);
        when(rmqGateway.listRocketMqTopics("prod", "cn-shanghai", "rmq-cn-qa2"))
                .thenReturn(Collections.singletonList(
                        new io.github.dengmeiluan.infra.provider.model.CloudNamedResource("t-order", Collections.emptyMap())));
        when(rmqGateway.listRocketMqConsumerGroups("prod", "cn-shanghai", "rmq-cn-qa2"))
                .thenReturn(Collections.singletonList(
                        new io.github.dengmeiluan.infra.provider.model.CloudNamedResource("g-order", Collections.emptyMap())));
        io.github.dengmeiluan.infra.scanner.InfrastructureRocketMqResourceScanner rmqScanner =
                new io.github.dengmeiluan.infra.scanner.InfrastructureRocketMqResourceScanner(
                        rmqGateway,
                        mock(io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway.class),
                        allowPolicy,
                        mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                        mock(io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane.class),
                        props);
        InfrastructureSource rmqDraft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("aliyun-prod-rocketmq")
                .instanceId("rmq-cn-qa2")
                .instanceName("qa2-rmq-5")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        InfrastructureSource rmqSource = InfrastructureSource.builder()
                .sourceKey(keyFactory.sourceKey(rmqDraft))
                .providerType(rmqDraft.getProviderType())
                .environment(rmqDraft.getEnvironment())
                .regionId(rmqDraft.getRegionId())
                .productType(rmqDraft.getProductType())
                .registrationAlias(rmqDraft.getRegistrationAlias())
                .instanceId(rmqDraft.getInstanceId())
                .instanceName(rmqDraft.getInstanceName())
                .safeAttributes(rmqDraft.getSafeAttributes())
                .build();
        InfrastructureScanBatch rmqBatch = rmqScanner.scan(rmqSource,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals(InfrastructureScanStatus.SUCCESS, rmqBatch.getStatus());
        verify(rmqGateway).listRocketMqTopics("prod", "cn-shanghai", "rmq-cn-qa2");
        verify(rmqGateway).listRocketMqConsumerGroups("prod", "cn-shanghai", "rmq-cn-qa2");
        for (ScannedInfrastructureResource r : rmqBatch.getResources()) {
            assertEquals("prod", r.getSafeAttributes().get("cloudAccountEnv"),
                    "RocketMQ 资源（含 TOPIC/CONSUMER_GROUP）必须透传 cloudAccountEnv=prod");
        }

        // 2) Kafka ALIYUN: source.environment=uat, cloudAccountEnv=prod -> cloudGateway 必传 "prod"，子资源透传 cloudAccountEnv
        AliyunCloudInventoryGateway kafkaGateway = mock(AliyunCloudInventoryGateway.class);
        when(kafkaGateway.listKafkaTopics("prod", "cn-shanghai", "alikafka-uat2"))
                .thenReturn(Collections.singletonList(
                        new io.github.dengmeiluan.infra.provider.model.CloudNamedResource("k-topic", Collections.emptyMap())));
        when(kafkaGateway.listKafkaConsumerGroups("prod", "cn-shanghai", "alikafka-uat2"))
                .thenReturn(Collections.singletonList(
                        new io.github.dengmeiluan.infra.provider.model.CloudNamedResource("k-group", Collections.emptyMap())));
        io.github.dengmeiluan.infra.scanner.InfrastructureKafkaResourceScanner kafkaScanner =
                new io.github.dengmeiluan.infra.scanner.InfrastructureKafkaResourceScanner(
                        kafkaGateway,
                        allowPolicy,
                        mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                        mock(io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane.class),
                        props);
        InfrastructureSource kafkaDraft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias("aliyun-prod-kafka")
                .instanceId("alikafka-uat2")
                .instanceName("uat2-kafka-ali")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        InfrastructureSource kafkaSource = InfrastructureSource.builder()
                .sourceKey(keyFactory.sourceKey(kafkaDraft))
                .providerType(kafkaDraft.getProviderType())
                .environment(kafkaDraft.getEnvironment())
                .regionId(kafkaDraft.getRegionId())
                .productType(kafkaDraft.getProductType())
                .registrationAlias(kafkaDraft.getRegistrationAlias())
                .instanceId(kafkaDraft.getInstanceId())
                .instanceName(kafkaDraft.getInstanceName())
                .safeAttributes(kafkaDraft.getSafeAttributes())
                .build();
        InfrastructureScanBatch kafkaBatch = kafkaScanner.scan(kafkaSource,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals(InfrastructureScanStatus.SUCCESS, kafkaBatch.getStatus());
        verify(kafkaGateway).listKafkaTopics("prod", "cn-shanghai", "alikafka-uat2");
        verify(kafkaGateway).listKafkaConsumerGroups("prod", "cn-shanghai", "alikafka-uat2");
        for (ScannedInfrastructureResource r : kafkaBatch.getResources()) {
            assertEquals("prod", r.getSafeAttributes().get("cloudAccountEnv"),
                    "Kafka 资源（含 TOPIC/CONSUMER_GROUP）必须透传 cloudAccountEnv=prod");
        }

        // 3) RabbitMQ ALIYUN: source.environment=qa, cloudAccountEnv=prod -> queueInventory 必传 "prod"，QUEUE/EXCHANGE 透传 cloudAccountEnv
        io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory amqpInv =
                mock(io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory.class);
        when(amqpInv.supports("amqp-cn-qa2")).thenReturn(true);
        when(amqpInv.listQueues("prod", "cn-shanghai", "amqp-cn-qa2", null))
                .thenReturn(Collections.singletonList("q-order"));
        when(amqpInv.listExchanges("prod", "cn-shanghai", "amqp-cn-qa2", null))
                .thenReturn(Collections.singletonList("ex-order"));
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory> invProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(invProvider.stream()).thenReturn(java.util.stream.Stream.of(amqpInv));
        io.github.dengmeiluan.infra.scanner.InfrastructureRabbitMqResourceScanner rabbitScanner =
                new io.github.dengmeiluan.infra.scanner.InfrastructureRabbitMqResourceScanner(
                        mock(AliyunCloudInventoryGateway.class),
                        allowPolicy,
                        mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                        mock(io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane.class),
                        props,
                        invProvider);
        InfrastructureSource rabbitDraft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.RABBITMQ)
                .registrationAlias("aliyun-prod-rabbitmq")
                .instanceId("amqp-cn-qa2")
                .instanceName("qa2-amqp-ali")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        InfrastructureSource rabbitSource = InfrastructureSource.builder()
                .sourceKey(keyFactory.sourceKey(rabbitDraft))
                .providerType(rabbitDraft.getProviderType())
                .environment(rabbitDraft.getEnvironment())
                .regionId(rabbitDraft.getRegionId())
                .productType(rabbitDraft.getProductType())
                .registrationAlias(rabbitDraft.getRegistrationAlias())
                .instanceId(rabbitDraft.getInstanceId())
                .instanceName(rabbitDraft.getInstanceName())
                .safeAttributes(rabbitDraft.getSafeAttributes())
                .build();
        InfrastructureScanBatch rabbitBatch = rabbitScanner.scan(rabbitSource,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.QUEUE,
                        InfrastructureResourceType.EXCHANGE));
        assertEquals(InfrastructureScanStatus.SUCCESS, rabbitBatch.getStatus());
        verify(amqpInv).listQueues("prod", "cn-shanghai", "amqp-cn-qa2", null);
        verify(amqpInv).listExchanges("prod", "cn-shanghai", "amqp-cn-qa2", null);
        for (ScannedInfrastructureResource r : rabbitBatch.getResources()) {
            assertEquals("prod", r.getSafeAttributes().get("cloudAccountEnv"),
                    "RabbitMQ 资源（含 QUEUE/EXCHANGE）必须透传 cloudAccountEnv=prod");
        }
    }
}
