package io.github.dengmeiluan.infra.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureRelatedConnectionProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceNote;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceNoteMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.scanner.InfrastructureScanProgress;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionGroupRow;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionSourceRow;
import io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO;
import io.github.dengmeiluan.infra.vo.InfrastructureMemberHistogramRow;
import io.github.dengmeiluan.infra.vo.InfrastructureOrphanSuspectRow;
import io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationHealthVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanCoverageVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InfrastructureResourceLocatorServiceImplTest {

    @Test
    void aliyunWildcardLocationOpensCloudCatalogRow() {
        // 2026-11-29 产线实测：ALIYUN 通配登记（instance-ids: []）让云 RocketMQ5 的
        // TOPIC/CG 入了目录，但点开详情/面板全 503 SOURCE_DISABLED——目录行匹配器
        // matchesAllowed(row, allowed) 仍按 instanceId 精确比较。通配坐标必须匹配任意
        // 实例行，否则「能检索、点不开」。
        InfrastructureResourceCatalog cloudTopic = row(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "futures_basis_index", null,
                "aliyun-prod-rocketmq", "rmq-cn-god4pd6jr04");
        InfrastructureAllowedLocation wildcard = allowed(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.ROCKETMQ, "aliyun-prod-rocketmq", null);

        assertTrue(InfrastructureResourceLocatorServiceImpl.matchesAllowed(
                        cloudTopic, java.util.Collections.singletonList(wildcard)),
                "ALIYUN 通配坐标必须匹配该实例下的目录行（否则详情/面板 503）");

        InfrastructureAllowedLocation otherInstance = allowed(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.ROCKETMQ, "aliyun-prod-rocketmq", "rmq-cn-other");
        assertFalse(InfrastructureResourceLocatorServiceImpl.matchesAllowed(
                        cloudTopic, java.util.Collections.singletonList(otherInstance)),
                "非通配的其它实例坐标仍不得误配（精确语义不变）");

        // 反例：NACOS 空 instanceId 不是通配，必须继续拒绝。
        InfrastructureResourceCatalog nacosRow = row(
                InfrastructureProviderType.NACOS, "prod",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "BenchmarkTest", null,
                "prd-config-nacos", "mse-a");
        InfrastructureAllowedLocation nacosEmpty = allowed(
                InfrastructureProviderType.NACOS, "prod",
                InfrastructureProductType.ROCKETMQ, "prd-config-nacos", null);
        assertFalse(InfrastructureResourceLocatorServiceImpl.matchesAllowed(
                        nacosRow, java.util.Collections.singletonList(nacosEmpty)),
                "仅 ALIYUN 允许通配，NACOS 空实例坐标不得放行");
    }

    @Test
    void resourceOrderByOfWhitelistsProjectionColumnsAndFallsBackOnUnknown() {
        // 二百四十四批 F：跨页排序下推——白名单产物只含投影表物理列+asc/desc 字面量（注入面封闭）
        org.junit.jupiter.api.Assertions.assertEquals(
                "instance_count desc nulls last, id desc",
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("instanceCount", "DESC"));
        org.junit.jupiter.api.Assertions.assertEquals(
                "last_seen_at asc nulls last, id asc",
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("lastSeenAt", null));
        org.junit.jupiter.api.Assertions.assertEquals(
                "display_name desc, id desc",
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("displayName", "desc"));
        // 2026-11-21 波8 B3：member_count 是投影表既有物理列（成员数与实例数不同维）
        org.junit.jupiter.api.Assertions.assertEquals(
                "member_count desc nulls last, id desc",
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("memberCount", "desc"));
        org.junit.jupiter.api.Assertions.assertEquals(
                "member_count asc nulls last, id asc",
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("memberCount", "asc"));
        // structureVariantCount 刻意不在白名单：投影表无该列（扩列需动投影维护链，
        // 超出本轮刀口）——未知键回退 null 的既有防线顺带钉住它
        org.junit.jupiter.api.Assertions.assertNull(
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("structureVariantCount", "desc"));
        // 未知键/空键：null=回退既有排序（lenient，同连接侧 orderByOf 语义）
        org.junit.jupiter.api.Assertions.assertNull(
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("id; drop table x", "desc"));
        org.junit.jupiter.api.Assertions.assertNull(
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf(null, "desc"));
        org.junit.jupiter.api.Assertions.assertNull(
                InfrastructureResourceLocatorServiceImpl.resourceOrderByOf("  ", "asc"));
    }


    private static final InfrastructureAccessScope VIEW =
            new InfrastructureAccessScope(true, false);
    private static final InfrastructureAccessScope CONFIG_ONLY =
            new InfrastructureAccessScope(false, true);
    private static final InfrastructureAccessScope BOTH =
            new InfrastructureAccessScope(true, true);
    private static final Instant NOW = Instant.parse("2026-07-24T03:00:00Z");
    /** V7 源注册表默认授权 key 集（64 位 hex——过 LOCATOR_SOURCE_KEY 防御正则）。 */
    private static final List<String> AUTHORIZED_SOURCE_KEYS =
            Collections.singletonList(repeat('a', 64));
    private static final ValidatorFactory VALIDATOR_FACTORY =
            Validation.buildDefaultValidatorFactory();

    @Mock
    private InfrastructureResourceCatalogMapper catalogMapper;
    @Mock
    private InfrastructureResourceLogicalGroupMapper groupMapper;
    @Mock
    private InfrastructureResourceSearchDocMapper docMapper;
    @Mock
    private InfrastructureResourceScanStateMapper scanStateMapper;
    @Mock
    private InfrastructureConnectionSnapshotMapper snapshotMapper;
    @Mock
    private InfrastructureResourcePolicy policy;
    @Mock
    private InfrastructureSourceProviderRegistry providerRegistry;
    @Mock
    private InfrastructureSourceProvider provider;
    @Mock
    private InfrastructureSourceProvider secondaryProvider;
    @Mock
    private InfrastructureResourceScannerRegistry scannerRegistry;
    @Mock
    private InfrastructureResourceScanCoordinator coordinator;
    @Mock
    private InfrastructureResourceCatalogService catalogService;
    @Mock
    private InfrastructureAliyunConsoleLinkBuilder aliyunLinkBuilder;
    @Mock
    private InfrastructureSelfHostedConsoleLinkBuilder selfHostedLinkBuilder;
    @Mock
    private InfrastructureResourceNoteMapper noteMapper;
    @Mock
    private io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext securityContext;

    private InfrastructureModuleProperties properties;
    private InfrastructureCatalogRuntime runtime;
    private InfrastructureResourceLocatorServiceImpl service;

    private final Validator validator = VALIDATOR_FACTORY.getValidator();

    @AfterAll
    static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }


    @AfterEach
    void shutdownService() {
        if (service != null) {
            service.shutdown();
        }
    }

    @BeforeEach
    void setUp() {
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        // 2.0.0：memory-search-enabled 开关已移除，投影维护链无条件装配
        runtime = new InfrastructureCatalogRuntime(new MockEnvironment());
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
        service.setLogicalGroupMapper(groupMapper);
        service.setSearchDocMapper(docMapper);
        // V7 源注册表：类级 lenient 默认授权 key（Mockito 集合默认值为空 List，
        // 不设会让所有 search/options 走 fail-closed 空集短路拿到零结果）；
        // 需要空集/差异化 keys 的测试在方法内覆盖本 stub。
        lenient().when(catalogMapper.selectAuthorizedSourceKeys(
                any(InfrastructureCatalogOrigin.class), anyList()))
                .thenReturn(AUTHORIZED_SOURCE_KEYS);
    }

    @Test
    void e2eRuntimeRejectsVerifyBeforeCatalogOrProviderWork() {
        useE2eRuntime();

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.verify(verifyRequest(
                        repeat('a', 64), InfrastructureVerifyScope.RESOURCE_ONLY), BOTH));

        verifyNoInfrastructureInteractions();
    }

    @Test
    void e2eRuntimeRejectsLiveSearchBeforeCatalogOrProviderWork() {
        useE2eRuntime();

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.liveSearch(liveRequest(), BOTH));

        verifyNoInfrastructureInteractions();
    }

    @Test
    void e2eRuntimeRejectsRefreshBeforeCatalogOrProviderWork() {
        useE2eRuntime();

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(refreshRequest(
                        "uat", InfrastructureProviderType.ALIYUN,
                        InfrastructureProductType.RDS, "rds-a",
                        Collections.singleton(InfrastructureResourceType.INSTANCE)), BOTH));

        verifyNoInfrastructureInteractions();
    }

    @Test
    void e2eRuntimeRejectsConsoleLinkBeforeCatalogOrProviderWork() {
        useE2eRuntime();

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.consoleLink(linkRequest(), BOTH));

        verifyNoInfrastructureInteractions();
    }

    @Test
    void strictActionRequestRejectsUnknownFieldsWithFixedSafeError() {
        ObjectMapper mapper = new ObjectMapper().disable(
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertUnknownRejected(mapper,
                "{\"resourceKey\":\"resource-a\",\"scope\":\"RESOURCE_ONLY\","
                        + "\"endpoint\":\"https://user:synthetic-password@example.test\"}",
                InfrastructureResourceVerifyRequest.class);
        assertUnknownRejected(mapper,
                "{\"keyword\":\"orders\",\"environment\":\"uat\","
                        + "\"productType\":\"ROCKETMQ\",\"resourceType\":\"TOPIC\","
                        + "\"endpoint\":\"https://user:synthetic-password@example.test\"}",
                InfrastructureResourceLiveSearchRequest.class);
        assertUnknownRejected(mapper,
                "{\"environment\":\"uat\",\"providerType\":\"ALIYUN\","
                        + "\"productType\":\"ROCKETMQ\",\"registrationAlias\":\"rocket-a\","
                        + "\"requestedResourceTypes\":[\"TOPIC\"],"
                        + "\"endpoint\":\"https://user:synthetic-password@example.test\"}",
                InfrastructureResourceRefreshRequest.class);
        assertUnknownRejected(mapper,
                "{\"resourceKey\":\"resource-a\",\"pageType\":\"TOPIC\","
                        + "\"endpoint\":\"https://user:synthetic-password@example.test\"}",
                InfrastructureConsoleLinkRequest.class);
    }

    @Test
    void requestDtosExposeOnlyBoundedClosedInputs() {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        assertTrue(query.getEnvironments().isEmpty());
        assertTrue(query.getProductTypes().isEmpty());
        assertTrue(query.getResourceTypes().isEmpty());
        query.setKeyword(repeat('k', 129));
        // 2026-09-05 记忆性#8 收口：@Size 10→25（资源类型 12/产品类型 11 全选需越 10）——
        // 越限判定同步演进到 26 个值（枚举全选 12 个必须放行）
        query.setEnvironments(new ArrayList<>(Collections.nCopies(26, "dev")));
        query.setProductTypes(new ArrayList<>(Collections.nCopies(
                26, InfrastructureProductType.RDS)));
        query.setResourceTypes(new ArrayList<>(Collections.nCopies(
                26, InfrastructureResourceType.INSTANCE)));
        assertEquals(4, validator.validate(query).size());

        InfrastructureResourceLiveSearchRequest live =
                new InfrastructureResourceLiveSearchRequest();
        live.setKeyword("orders");
        live.setEnvironment("prod");
        live.setProductType(InfrastructureProductType.ROCKETMQ);
        live.setResourceType(InfrastructureResourceType.TOPIC);
        assertEquals(1, validator.validate(live).size());

        InfrastructureResourceRefreshRequest refresh =
                new InfrastructureResourceRefreshRequest();
        refresh.setEnvironment("uat");
        refresh.setProviderType(InfrastructureProviderType.ALIYUN);
        refresh.setProductType(InfrastructureProductType.ROCKETMQ);
        refresh.setRegistrationAlias("rocket-a");
        refresh.setRequestedResourceTypes(Collections.emptySet());
        assertEquals(1, validator.validate(refresh).size());
        refresh.setRequestedResourceTypes(EnumSet.of(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC));
        assertTrue(validator.validate(refresh).isEmpty());

        InfrastructureConsoleLinkRequest link = new InfrastructureConsoleLinkRequest();
        link.setResourceKey("resource-a");
        assertEquals(1, validator.validate(link).size());
        link.setPageType(InfrastructureConsolePageType.INSTANCE);
        assertTrue(validator.validate(link).isEmpty());
    }

    @Test
    void responseVosAreImmutableAndDoNotPrintSafeAttributeValues() {
        Instant now = Instant.parse("2026-07-24T03:00:00Z");
        List<String> environments = new ArrayList<>(Arrays.asList("dev", "uat"));
        InfrastructureResourceOptionsVO options = new InfrastructureResourceOptionsVO(
                environments,
                Collections.singletonList(InfrastructureProductType.ROCKETMQ),
                Arrays.asList(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC),
                Collections.emptyList(), false, now,
                InfrastructureCatalogOrigin.REAL, null);
        environments.clear();
        assertEquals(Arrays.asList("dev", "uat"), options.getEnvironments());
        assertThrows(UnsupportedOperationException.class,
                () -> options.getEnvironments().add("prod"));

        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("displayName", "synthetic-password-value");
        InfrastructureResourceLocationVO location = new InfrastructureResourceLocationVO(
                "resource-a", "uat", InfrastructureProviderType.NACOS,
                InfrastructureProductType.ROCKETMQ, "nacos-a", "cn-test", "instance-a",
                "Instance A", null, "namespace-id", "Namespace Display",
                "DEFAULT_GROUP", "application.yml", attributes, now);
        attributes.clear();
        assertEquals("synthetic-password-value",
                location.getSafeAttributes().get("displayName"));
        assertThrows(UnsupportedOperationException.class,
                () -> location.getSafeAttributes().put("status", "ONLINE"));
        assertFalse(location.toString().contains("synthetic-password-value"));

        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "resource-a", "orders", InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC,
                Collections.singletonList("uat"), 1, "ACTIVE", now);
        InfrastructureResourceScanStateVO state = new InfrastructureResourceScanStateVO(
                "source-a", InfrastructureScanStatus.SUCCESS, now, now,
                12L, 1, null);
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.singletonList(location), Collections.singletonList(state));
        assertEquals(group, detail.getResource());
        assertThrows(UnsupportedOperationException.class,
                () -> detail.getLocations().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> detail.getScanStates().clear());

        assertNotNull(new InfrastructureResourceVerifyVO(
                "resource-a", "SUCCESS", 1, 0, 0, null, now));
        assertNotNull(new InfrastructureResourceLiveSearchVO(
                "SUCCESS", 1, Collections.singletonList(group), null));
        assertNotNull(new InfrastructureResourceRefreshVO(
                "SUCCESS", 1, 1, 0, null));
        assertEquals("https://console.example.test/resource",
                new InfrastructureConsoleLinkVO(
                        "https://console.example.test/resource").getUrl());
    }

    @Test
    void everyEntryPointRequiresViewAndConfigNeverSubstitutesForIt() {
        InfrastructureResourceQuery query = query();
        InfrastructureResourceVerifyRequest verifyRequest = verifyRequest();
        InfrastructureResourceLiveSearchRequest liveRequest = liveRequest();
        InfrastructureResourceRefreshRequest refreshRequest = refreshRequest();
        InfrastructureConsoleLinkRequest linkRequest = linkRequest();

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.options(CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.search(query, CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.detail(repeat('a', 64), CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.verify(verifyRequest, CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.liveSearch(liveRequest, CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.refresh(refreshRequest, CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.consoleLink(linkRequest, CONFIG_ONLY));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.verify(verifyRequest, VIEW));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.liveSearch(liveRequest, VIEW));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.refresh(refreshRequest, VIEW));
        // console-link 是「入口坐标」不是数据面：契约（MCP 描述 / REST @PreAuthorize）
        // 都是仅 view——见 consoleLinkIsAvailableWithViewOnlyAccess。
        verifyNoInteractions(catalogMapper, scanStateMapper, policy,
                providerRegistry, scannerRegistry, coordinator,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void supportedResourceTypesCoversEveryProductTypeNeverEmpty() {
        // 69 轮（用户实证「资源中心看不到数据」）：NACOS 加入枚举（54 轮）时漏了
        // 本映射，空过滤查询经 EnumSet.allOf 遍历撞 NACOS 即 invalidRequest →
        // 资源中心首屏整体 400。守卫：任何产品枚举值必须有非空资源类型映射。
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            Set<InfrastructureResourceType> types =
                    InfrastructureResourceLocatorServiceImpl.supportedResourceTypes(product);
            assertTrue(types != null && !types.isEmpty(),
                    () -> "supportedResourceTypes 覆盖缺口: " + product);
        }
    }

    @Test
    void searchResolvesAuthorizedSourceKeysAndPushesThemIntoProjectionQueries() {
        // 投影表链路：结构化过滤下推 Router whereSql；权限（V7 性能终局）allowed 先
        // 经源注册表解析授权 source_key 数组（selectAuthorizedSourceKeys，数百行
        // 小表毫秒级），再以单列 IN 下推 EXISTS 半连接——替代旧 95 万行行级坐标
        // 谓词评估；页内 locations 一次批查回表（不再逐组 selectLogicalFamilyLocations）。
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setPageNum(2);
        query.setPageSize(5);
        query.setStructureStatuses(Collections.singletonList(
                InfrastructureStructureStatus.STRUCTURE_DRIFT));
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), eq(5), eq(5), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(7L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(row));

        PageResult<InfrastructureResourceGroupVO> result =
                service.search(query, BOTH);

        assertEquals(7L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        assertEquals(Collections.singletonList("uat"),
                result.getRecords().get(0).getEnvironments());
        assertEquals(1, result.getRecords().get(0).getInstanceCount());
        ArgumentCaptor<String> whereSql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> orderBySql = ArgumentCaptor.forClass(String.class);
        // 权限下推（V7 终局）：allowed 下推 registry 解析，count/selectPage 均收到
        // 授权 source_key 数组（EXISTS 半连接单列 IN 下推）
        verify(catalogMapper).selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList(allowed)));
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                whereSql.capture(), orderBySql.capture(), eq(5), eq(5),
                eq(AUTHORIZED_SOURCE_KEYS), anyList());
        verify(docMapper).count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                eq(AUTHORIZED_SOURCE_KEYS), anyList());
        String where = whereSql.getValue();
        // 2026-11-24：包含模式改为多重 LIKE（多词 AND 子串匹配，`iss_rate` 能命中
        // `iss_fee_rate`；`-` 不再是 BM25 否定前缀）。排序随之落确定性字典序。
        assertTrue(where.contains("search_text ilike '%orders%'"));
        assertTrue(where.contains("structure_status in ('STRUCTURE_DRIFT')"));
        assertTrue(where.contains("('uat' = any(environments))"));
        assertTrue(where.contains("product_type in ('ROCKETMQ')"));
        assertTrue(where.contains("resource_type in ('TOPIC')"));
        assertEquals("display_name asc, id asc", orderBySql.getValue());
        verify(providerRegistry, never()).all();
        verifyNoInteractions(scannerRegistry, coordinator,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void searchRejectsKeywordsOutsideRouterWhitelistBeforeProjectionQueries() {
        // 原 escapeLike 防线意图迁移：白名单外字符（引号/反斜杠）在 Router 校验处拒绝，
        // 统一 INVALID_REQUEST，且不触投影表查询。
        InfrastructureResourceQuery query = query();
        query.setKeyword("alpha'beta");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.search(query, BOTH));

        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
        verify(docMapper, never()).count(any(), anyString(), anyList(), anyList());
    }

    @Test
    void searchDefaultsToContainsMatchModeWhenUnset() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");

        String whereSql = captureSearchWhereSql(query);

        assertTrue(whereSql.contains("and (search_text ilike '%orders%')"));
    }

    @Test
    void searchNormalizesExactMatchModeWithoutLikeWildcards() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setMatchMode(InfrastructureMatchMode.EXACT);

        String whereSql = captureSearchWhereSql(query);

        assertTrue(whereSql.contains("and name_exact = 'orders'"));
    }

    @Test
    void searchNormalizesPrefixMatchModeForRouter() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setMatchMode(InfrastructureMatchMode.PREFIX);

        String whereSql = captureSearchWhereSql(query);

        assertTrue(whereSql.contains("and name_exact >= 'orders'"));
        assertTrue(whereSql.contains("and name_exact < 'orders'||chr(0xffff)"));
    }

    /** 投影链路 matchMode 归一验证：捕获 Router 产出的 whereSql 片段。 */
    private String captureSearchWhereSql(InfrastructureResourceQuery query) {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(0L);

        service.search(query, BOTH);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                captor.capture(), anyString(), anyInt(), anyInt(), anyList(), anyList());
        return captor.getValue();
    }

    // ── 2026-11-21 波8 B3：keyset 分页（cursor 与显式排序互斥）────────────────

    /**
     * 2.0.13 keyset 分页：cursor 非空且无显式排序（默认字典序）时走
     * selectPageKeyset（display_name > cursor，恒定 O(1) 深页），不走 offset selectPage。
     */
    @Test
    void searchUsesKeysetWhenCursorPresentAndDefaultOrder() {
        InfrastructureResourceQuery query = query();
        query.setPageNum(3);
        query.setPageSize(5);
        query.setCursor("orders_2024");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPageKeyset(
                eq(InfrastructureCatalogOrigin.REAL), anyString(),
                eq("orders_2024"), eq(5), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(7L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(row));

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        assertEquals(7L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        verify(docMapper).selectPageKeyset(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), eq("orders_2024"), eq(5), eq(AUTHORIZED_SOURCE_KEYS), anyList());
        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
    }

    /** keyset 互斥（二百四十四批 F 语义保持）：显式排序（sortBy）存在时 cursor 失效，
     *  回落 offset selectPage——keyset 仅支持字典序，排序意图优先于深页优化。 */
    @Test
    void searchIgnoresCursorWhenExplicitSortPresent() {
        InfrastructureResourceQuery query = query();
        query.setPageNum(3);
        query.setPageSize(5);
        query.setCursor("orders_2024");
        query.setSortBy("instanceCount");
        query.setSortOrder("desc");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(0L);

        service.search(query, BOTH);

        ArgumentCaptor<String> orderBy = ArgumentCaptor.forClass(String.class);
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                orderBy.capture(), eq(10), eq(5), eq(AUTHORIZED_SOURCE_KEYS), anyList());
        assertEquals("instance_count desc nulls last, id desc", orderBy.getValue());
        verify(docMapper, never()).selectPageKeyset(
                any(), anyString(), anyString(), anyInt(), anyList(), anyList());
    }

    // ── 2026-11-21 波7 K4：sourceIds 过滤真接线（交集下推）────────────────────

    @Test
    void searchIntersectsRequestedSourceIdsWithAuthorizedKeysAndPushesIntersection() {
        // 前端 POST body 的 sourceIds（值=/sources 下发的 sourceId=source_key）与
        // V7 预解析授权 key 集**求交后替换**半连接 IN 列表——被点名的未授权 key 与
        // 垃圾值自然落空（不产生越权面，也不放大授权范围）。
        String authorizedA = repeat('a', 64);
        String authorizedB = repeat('b', 64);
        InfrastructureResourceQuery query = query();
        query.setSourceIds(Arrays.asList(authorizedB, "not-a-real-source-id"));
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList(allowed))))
                .thenReturn(Arrays.asList(authorizedA, authorizedB));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(0L);

        service.search(query, BOTH);

        // 下推断言：count/selectPage 半连接数组只含被点名且授权的 b
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), anyString(), anyInt(), anyInt(),
                eq(Collections.singletonList(authorizedB)), anyList());
        verify(docMapper).count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                eq(Collections.singletonList(authorizedB)), anyList());
    }

    @Test
    void searchFailsClosedWhenRequestedSourceIdsMissEveryAuthorizedKey() {
        // 只点不存在/未授权的来源：交集空 = 空结果（fail-closed），不回退全量、
        // 不触投影查询——语义是「该来源下没有你能看的资源」，不是「忽略过滤器」。
        InfrastructureResourceQuery query = query();
        query.setSourceIds(Collections.singletonList(repeat('f', 64)));
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
        verify(docMapper, never()).count(any(), anyString(), anyList(), anyList());
    }

    // ── 2026-11-21 波9 W-J3：locationHealth 位置健康过滤（EXISTS 半连接下推）──────

    @Test
    void searchPushesNormalizedLocationHealthFilterToPageAndCount() {
        // 大小写归一 + 去重后下推：['degraded', ' DEGRADED ', 'blocked'] →
        // [DEGRADED, BLOCKED] 单变量贯穿 count/selectPage（与 sourceIds 同款下推判例）。
        InfrastructureResourceQuery query = query();
        query.setLocationHealth(Arrays.asList("degraded", " DEGRADED ", "blocked"));
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenReturn(0L);

        service.search(query, BOTH);

        List<String> expected = Arrays.asList("DEGRADED", "BLOCKED");
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), anyString(), anyInt(), anyInt(),
                eq(AUTHORIZED_SOURCE_KEYS), eq(expected));
        verify(docMapper).count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                eq(AUTHORIZED_SOURCE_KEYS), eq(expected));
    }

    @Test
    void searchWithoutLocationHealthPassesEmptyFilterUntouched() {
        // 不传/全空白 = 不过滤：下推空列表（mapper 侧 if 判空省略 EXISTS 段），
        // 不影响授权 source_key 数组——缺省行为与波9 之前逐字节一致。
        InfrastructureResourceQuery query = query();
        query.setLocationHealth(Arrays.asList("  ", ""));
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenReturn(0L);

        service.search(query, BOTH);

        verify(docMapper).count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                eq(AUTHORIZED_SOURCE_KEYS), eq(Collections.emptyList()));
    }

    @Test
    void searchRejectsUnknownLocationHealthValueBeforeProjectionQueries() {
        // 未知健康态（任务给的 UNHEALTHY 就是个好例子——真实四态里没有它）：
        // INVALID_REQUEST 且不触投影查询——「筛了但没生效」是最难排查的错觉
        // （与连接侧 healthStates、Router 白名单同判例）。归一发生在 normalizeQuery
        // （allowedCatalogScope 之前），无需权限桩。
        InfrastructureResourceQuery query = query();
        query.setLocationHealth(Collections.singletonList("UNHEALTHY"));

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.search(query, BOTH));

        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
        verify(docMapper, never()).count(any(), anyString(), anyList(), anyList());
    }

    // ── 2026-11-21 波7 K4：实例×类型矩阵 / 跨源收养审计 ───────────────────────

    @Test
    void instanceTypeMatrixAssemblesCellsWithDistinctCountsAndAuthzPushdown() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        List<InfrastructureInstanceTypeMatrixVO.Cell> cells = new ArrayList<>();
        cells.add(matrixCell("inst-1", "Instance One", "TOPIC", 5L));
        cells.add(matrixCell("inst-1", "Instance One", "TABLE", 2L));
        cells.add(matrixCell("inst-2", "Instance Two", "TOPIC", 1L));
        when(catalogMapper.selectInstanceTypeMatrix(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(cells);

        InfrastructureInstanceTypeMatrixVO result = service.instanceTypeMatrix(BOTH);

        assertEquals(3, result.getCells().size());
        assertEquals("inst-1", result.getCells().get(0).getInstanceId());
        assertEquals("Instance One", result.getCells().get(0).getInstanceName());
        assertEquals("TOPIC", result.getCells().get(0).getResourceType());
        assertEquals(5L, result.getCells().get(0).getCount());
        assertEquals(2, result.getInstanceCount());
        assertEquals(2, result.getTypeCount());
        assertTrue(result.getGeneratedAtEpochMs() > 0L);
        // 授权下推：V7 预解析 key 数组进事实表 GROUP BY
        verify(catalogMapper).selectInstanceTypeMatrix(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
    }

    @Test
    void instanceTypeMatrixFailsClosedOnEmptyAuthorizedKeysWithoutCatalogScan() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());

        InfrastructureInstanceTypeMatrixVO result = service.instanceTypeMatrix(BOTH);

        assertTrue(result.getCells().isEmpty());
        assertEquals(0, result.getInstanceCount());
        assertEquals(0, result.getTypeCount());
        verify(catalogMapper, never()).selectInstanceTypeMatrix(any(), anyList());
    }

    @Test
    void adoptionAuditAssemblesCrossSourceGroupsAndOrphanSuspects() {
        String identityA = repeat('c', 64);
        String identityB = repeat('d', 64);
        stubAuditScope();
        when(catalogMapper.selectAdoptionGroups(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS), eq(201), eq(0)))
                .thenReturn(Arrays.asList(
                        adoptionGroup(identityA, 2L, "orders"),
                        adoptionGroup(identityB, 2L, null)));
        LocalDateTime seen = LocalDateTime.of(2026, 11, 20, 12, 0, 0);
        when(catalogMapper.selectAdoptionSources(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS), anyList()))
                .thenReturn(Arrays.asList(
                        adoptionSource(identityA, AUTHORIZED_SOURCE_KEYS.get(0),
                                "ALIYUN", "uat", 3L, seen),
                        adoptionSource(identityA, repeat('b', 64),
                                "NACOS", "dev", 1L, null),
                        adoptionSource(identityB, AUTHORIZED_SOURCE_KEYS.get(0),
                                "ALIYUN", "uat", 2L, seen)));
        when(scanStateMapper.selectOrphanSuspects(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                any(LocalDateTime.class)))
                .thenReturn(Collections.singletonList(
                        orphanRow(repeat('b', 64), "NACOS", "FAILED", seen, 42L)));

        InfrastructureAdoptionAuditVO result = service.adoptionAudit(0, BOTH);

        assertFalse(result.isTruncated());
        assertEquals(2, result.getAdoptedGroups().size());
        InfrastructureAdoptionAuditVO.AdoptedGroup first = result.getAdoptedGroups().get(0);
        assertEquals(identityA, first.getLogicalKey());
        assertEquals("orders", first.getDisplayName());
        assertEquals(2, first.getSources().size());
        assertEquals(AUTHORIZED_SOURCE_KEYS.get(0), first.getSources().get(0).getSourceKey());
        assertEquals(3L, first.getSources().get(0).getMemberCount());
        // 库内 LocalDateTime 按 UTC 换算 epochMs；无行(null)保留 null=从未见过
        assertEquals(seen.toInstant(ZoneOffset.UTC).toEpochMilli(),
                first.getSources().get(0).getLastSeenAtEpochMs().longValue());
        assertNull(first.getSources().get(1).getLastSeenAtEpochMs());
        // displayName 逻辑组表无行时如实 null（不拿键冒充）
        assertNull(result.getAdoptedGroups().get(1).getDisplayName());
        assertEquals(1, result.getOrphanSuspects().size());
        InfrastructureAdoptionAuditVO.OrphanSuspect suspect =
                result.getOrphanSuspects().get(0);
        assertEquals(repeat('b', 64), suspect.getSourceKey());
        assertEquals("NACOS", suspect.getProviderType());
        assertEquals("FAILED", suspect.getScanStatus());
        assertEquals(42L, suspect.getActiveResources());
        assertTrue(result.getGeneratedAtEpochMs() > 0L);
    }

    @Test
    void adoptionAuditTruncatesAtTwoHundredGroupsAndNarrowsSourceQuery() {
        stubAuditScope();
        List<InfrastructureAdoptionGroupRow> groupRows = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            groupRows.add(adoptionGroup("identity-" + i, 2L, null));
        }
        when(catalogMapper.selectAdoptionGroups(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS), eq(201), eq(0)))
                .thenReturn(groupRows);
        when(catalogMapper.selectAdoptionSources(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS), anyList()))
                .thenReturn(Collections.emptyList());
        when(scanStateMapper.selectOrphanSuspects(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());

        InfrastructureAdoptionAuditVO result = service.adoptionAudit(0, BOTH);

        assertTrue(result.isTruncated(), "第 201 行存在即截断（不装全量）");
        assertEquals(200, result.getAdoptedGroups().size());
        assertEquals(Integer.valueOf(200), result.getNextOffset(),
                "截断时 nextOffset=offset+200（前端「加载更多」回传取下一页）");
        // 第二步只对前 200 组取明细（IN 列表有界）
        ArgumentCaptor<List<String>> identities = ArgumentCaptor.forClass(List.class);
        verify(catalogMapper).selectAdoptionSources(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                identities.capture());
        assertEquals(200, identities.getValue().size());
    }

    /**
     * 2026-11-22 翻页补缺：offset 与 200 上限配合的真翻页语义——首页截断给
     * nextOffset=200；续页（offset=200）空结果=翻完（truncated=false、nextOffset
     * 仍下推 OFFSET 200 到 SQL）；负 offset 在任何 mapper 交互前拒绝。
     */
    @Test
    void adoptionAuditPagesByOffsetAndRejectsNegativeOffset() {
        stubAuditScope();
        when(catalogMapper.selectAdoptionGroups(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                eq(201), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(Collections.emptyList());
        // 组清单恒空 → 第二步按源聚合不触（空 identities 跳过），无需 stub
        when(scanStateMapper.selectOrphanSuspects(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());

        // 首页不截断：nextOffset=null（翻完，无「加载更多」）
        InfrastructureAdoptionAuditVO firstPage = service.adoptionAudit(0, BOTH);
        assertFalse(firstPage.isTruncated());
        assertNull(firstPage.getNextOffset());

        // 续页 offset=200：OFFSET 下推到 SQL；空结果=翻完（尾页空、nextOffset=null）
        InfrastructureAdoptionAuditVO tailPage = service.adoptionAudit(200, BOTH);
        assertFalse(tailPage.isTruncated(), "尾页空结果不截断");
        assertNull(tailPage.getNextOffset());
        verify(catalogMapper).selectAdoptionGroups(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                eq(201), eq(200));

        // 负 offset：任何 mapper 交互前拒绝（INVALID_REQUEST）
        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.adoptionAudit(-1, BOTH));
    }

    /**
     * 2026-11-21 波8 B3（聚合准确度观测）：adoption-audit 附带两观测读数——
     * candidatesUnconfirmed（findIsolatedShardPeers 反向统计的上界口径）+
     * shardPatternCounts（逻辑组表 GROUP BY shard_pattern，null 归 NONE）。
     * 授权下推同审计主体（authzSourceKeys IN）。
     */
    @Test
    void adoptionAuditDeliversObservabilityCountsAndDegradesIndividually() throws Exception {
        stubAuditScope();
        when(catalogMapper.selectAdoptionGroups(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS), eq(201), eq(0)))
                .thenReturn(Collections.emptyList());
        when(scanStateMapper.selectOrphanSuspects(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS),
                any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());
        when(catalogMapper.selectUnconfirmedShardCandidates(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(17L);
        InfrastructureFacetCountVO hash = new InfrastructureFacetCountVO();
        hash.setFacetValue("HASH");
        hash.setFacetCount(9L);
        InfrastructureFacetCountVO none = new InfrastructureFacetCountVO();
        none.setFacetValue("NONE");
        none.setFacetCount(40L);
        when(groupMapper.selectShardPatternCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Arrays.asList(hash, none));

        InfrastructureAdoptionAuditVO result = service.adoptionAudit(0, BOTH);

        assertEquals(Long.valueOf(17L), result.getCandidatesUnconfirmed());
        assertEquals(2, result.getShardPatternCounts().size());
        assertEquals("HASH", result.getShardPatternCounts().get(0).getShardPattern());
        assertEquals(9L, result.getShardPatternCounts().get(0).getGroupCount());
        assertEquals("NONE", result.getShardPatternCounts().get(1).getShardPattern());
        // 授权下推断言：两观测与审计主体同源 authzSourceKeys
        verify(catalogMapper).selectUnconfirmedShardCandidates(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
        verify(groupMapper).selectShardPatternCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));

        // 诚实降级判例：观测查询失败 → 该读数 null，审计主体（组/孤儿清单）不受影响。
        // 波16：adoption-audit 有 60s 缓存——先过期再重查（否则二次调用命中首次结果）
        expireAggregateCache("adoptionAuditCache");
        when(catalogMapper.selectUnconfirmedShardCandidates(any(), anyList()))
                .thenThrow(new RuntimeException("statement timeout"));
        when(groupMapper.selectShardPatternCounts(any(), anyList()))
                .thenThrow(new RuntimeException("statement timeout"));
        InfrastructureAdoptionAuditVO degraded = service.adoptionAudit(0, BOTH);
        assertNull(degraded.getCandidatesUnconfirmed(), "观测失败必须 null（非 0 冒充）");
        assertNull(degraded.getShardPatternCounts());
        assertTrue(degraded.getAdoptedGroups().isEmpty());
    }

    @Test
    void analyticsEndpointsRejectViewlessScopeBeforeAnyMapper() {
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.instanceTypeMatrix(CONFIG_ONLY));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.adoptionAudit(0, CONFIG_ONLY));

        verifyNoInteractions(catalogMapper, scanStateMapper, groupMapper);
        verifyNoInteractions(policy);
    }

    /* ══ 2026-11-22 波16 W-C1：聚合面 60s 缓存 + 子聚合独立降级 + 单飞防击穿 ══
       产线实报「进入页面加载关联资源非常卡顿」（catalog-stats 8.4s / adoption-audit
       11.2s+500 / matrix 2.4s，共享库 IO 窒息撞 5s statement timeout）。 */

    /** 把聚合缓存全部条目标记过期（反射推进 TTL——同包可见 AggregateEntry.cachedAt）。 */
    @SuppressWarnings("unchecked")
    private void expireAggregateCache(String cacheField) throws Exception {
        java.lang.reflect.Field field =
                InfrastructureResourceLocatorServiceImpl.class.getDeclaredField(cacheField);
        field.setAccessible(true);
        Cache<String, InfrastructureResourceLocatorServiceImpl.AggregateEntry<?>> cache =
                (Cache<String, InfrastructureResourceLocatorServiceImpl.AggregateEntry<?>>)
                        field.get(service);
        for (InfrastructureResourceLocatorServiceImpl.AggregateEntry<?> entry
                : cache.asMap().values()) {
            entry.cachedAt = 0L;
        }
    }

    /** 仅总计行的 stats 聚合结果（logical 组数 / memberSum 物理数）。 */
    private static List<InfrastructureCatalogStatsAggregateVO> statsTotalRow(
            long logicalCount, long memberSum) {
        InfrastructureCatalogStatsAggregateVO total =
                new InfrastructureCatalogStatsAggregateVO();
        total.setLogicalCount(logicalCount);
        total.setMemberSum(memberSum);
        return Collections.singletonList(total);
    }

    private static InfrastructureSourceRegistryRow registryRow(String sourceKey) {
        InfrastructureSourceRegistryRow row = new InfrastructureSourceRegistryRow();
        row.setSourceKey(sourceKey);
        return row;
    }

    @Test
    void catalogStatsCachesWithinTtlAndIsolatesPermissionScopes() {
        stubAuditScope();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(42L, 100L));

        InfrastructureCatalogStatsVO first = service.catalogStats(BOTH);
        InfrastructureCatalogStatsVO second = service.catalogStats(BOTH);

        assertEquals(42L, first.getLogicalCount());
        assertEquals(100L, first.getPhysicalCount());
        assertEquals(42L, second.getLogicalCount());
        // TTL 窗内二次调用命中缓存：主聚合与授权 key 解析全程仅 miss 一次（0 查询命中）
        verify(docMapper, times(1)).statsAggregate(any(), anyList());
        verify(catalogMapper, times(1)).selectAuthorizedSourceKeys(any(), anyList());

        // 权限档隔离（optionFacets 判例）：不同 allowed 内容 = 不同键，受限档 miss
        // 重新查询，不串全开档缓存结果
        InfrastructureAllowedLocation narrow = allowed(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.RDS, "rds-x", "instance-x");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(narrow));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(repeat('e', 64)));
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList(repeat('e', 64)))))
                .thenReturn(statsTotalRow(7L, 9L));

        InfrastructureCatalogStatsVO narrowResult = service.catalogStats(BOTH);

        assertEquals(7L, narrowResult.getLogicalCount(), "受限档不得拿到全开档缓存");
        verify(docMapper, times(2)).statsAggregate(any(), anyList());
    }

    @Test
    void catalogStatsSkipsSourceExistsOnlyWhenEveryActiveSourceIsAuthorized() {
        stubAuditScope();
        String authorized = AUTHORIZED_SOURCE_KEYS.get(0);
        InfrastructureSourceRegistryRow firstResourceType = registryRow(authorized);
        InfrastructureSourceRegistryRow secondResourceType = registryRow(authorized);
        when(catalogMapper.selectActiveSourceRegistryRows(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(firstResourceType, secondResourceType));
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), isNull()))
                .thenReturn(statsTotalRow(42L, 100L));
        when(docMapper.selectAdoptedGroupTotal(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Long.valueOf(12L));

        InfrastructureCatalogStatsVO result = service.catalogStats(BOTH);

        assertEquals(42L, result.getLogicalCount());
        assertEquals(Long.valueOf(12L), result.getAdoptedGroupTotal());
        verify(docMapper).selectAdoptedGroupTotal(InfrastructureCatalogOrigin.REAL);
        verify(catalogMapper, never()).selectAdoptedGroupTotal(any(), anyList());
        verify(docMapper).statsAggregate(eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(groupMapper).selectEnvironmentGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(groupMapper).selectMemberHistogram(
                eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(groupMapper).selectProviderGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), isNull());
    }

    @Test
    void catalogStatsKeepsSourceAuthorizationFilterWhenAnActiveSourceIsRestricted() {
        stubAuditScope();
        String authorized = AUTHORIZED_SOURCE_KEYS.get(0);
        when(catalogMapper.selectActiveSourceRegistryRows(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(registryRow(authorized), registryRow(repeat('b', 64))));
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(7L, 9L));

        InfrastructureCatalogStatsVO result = service.catalogStats(BOTH);

        assertEquals(7L, result.getLogicalCount());
        verify(docMapper).statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
        verify(docMapper, never()).statsAggregate(eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(groupMapper).selectEnvironmentGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
        verify(groupMapper, never()).selectEnvironmentGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(catalogMapper).selectAdoptedGroupTotal(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
        verify(docMapper, never()).selectAdoptedGroupTotal(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void catalogStatsKeepsSourceAuthorizationFilterWhenActiveRegistryLookupFails() {
        stubAuditScope();
        when(catalogMapper.selectActiveSourceRegistryRows(InfrastructureCatalogOrigin.REAL))
                .thenThrow(new IllegalStateException("registry unavailable"));
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(7L, 9L));

        InfrastructureCatalogStatsVO result = service.catalogStats(BOTH);

        assertEquals(7L, result.getLogicalCount());
        verify(docMapper).statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS));
        verify(docMapper, never()).statsAggregate(eq(InfrastructureCatalogOrigin.REAL), isNull());
    }

    @Test
    void aggregateCacheExpiresAfterTtlAndRequeries() throws Exception {
        stubAuditScope();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(42L, 100L));

        service.catalogStats(BOTH);
        expireAggregateCache("catalogStatsCache");
        // 2026-11-26 stale-while-revalidate：软过期先返旧值，后台刷新主聚合
        assertEquals(42L, service.catalogStats(BOTH).getLogicalCount());
        long deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                verify(docMapper, times(2)).statsAggregate(any(), anyList());
                return;
            } catch (AssertionError notYet) {
                Thread.sleep(20L);
            }
        }
        verify(docMapper, times(2)).statsAggregate(any(), anyList());
    }

    @Test
    void catalogStatsKeepsSoftExpiredValueUntilHardExpiryAndRefreshesAsynchronously()
            throws Exception {
        stubAuditScope();
        java.util.concurrent.CountDownLatch refreshStarted =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseRefresh =
                new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger queryCount =
                new java.util.concurrent.atomic.AtomicInteger();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    if (queryCount.incrementAndGet() == 1) {
                        return statsTotalRow(42L, 100L);
                    }
                    refreshStarted.countDown();
                    if (!releaseRefresh.await(2, TimeUnit.SECONDS)) {
                        throw new AssertionError("background stats refresh was not released");
                    }
                    return statsTotalRow(43L, 101L);
                });

        InfrastructureCatalogStatsVO initial = service.catalogStats(BOTH);
        assertEquals(42L, initial.getLogicalCount());

        java.lang.reflect.Field cacheField =
                InfrastructureResourceLocatorServiceImpl.class.getDeclaredField("catalogStatsCache");
        cacheField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Cache<String, InfrastructureResourceLocatorServiceImpl.AggregateEntry<InfrastructureCatalogStatsVO>>
                cache = (Cache<String, InfrastructureResourceLocatorServiceImpl.AggregateEntry<InfrastructureCatalogStatsVO>>)
                        cacheField.get(service);
        InfrastructureResourceLocatorServiceImpl.AggregateEntry<InfrastructureCatalogStatsVO> entry =
                cache.asMap().values().iterator().next();
        entry.cachedAt = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(1) - 1L;

        long expiresAfterMillis = cache.policy().expireAfterWrite().orElseThrow()
                .getExpiresAfter(TimeUnit.MILLISECONDS);
        assertTrue(expiresAfterMillis >= TimeUnit.MINUTES.toMillis(30),
                "SWR cache must retain entries through its hard TTL");

        try {
            long startedAt = System.nanoTime();
            InfrastructureCatalogStatsVO stale = service.catalogStats(BOTH);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

            assertEquals(42L, stale.getLogicalCount());
            assertTrue(elapsedMillis < 500L, "soft-stale cache hit must return without waiting for refresh");
            assertTrue(refreshStarted.await(2, TimeUnit.SECONDS), "soft-stale hit must trigger refresh");
        } finally {
            releaseRefresh.countDown();
        }
    }

    /**
     * 「失败不落」：loader 抛异常（形状违约 internalError 防御路径）不写缓存——
     * 恢复后的下一次调用立即重查拿到新结果（若被缓存则会沿用异常前的旧形态）。
     */
    @Test
    void aggregateFailuresAreNotCachedAndNextCallRetries() throws Exception {
        stubAuditScope();
        // catalog-stats：logicalCount null 的行 = 形状违约 → internalError 冒泡
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(
                        new InfrastructureCatalogStatsAggregateVO()));
        assertCode(InfrastructureCatalogErrorCode.INTERNAL_ERROR,
                () -> service.catalogStats(BOTH));
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(42L, 100L));
        assertEquals(42L, service.catalogStats(BOTH).getLogicalCount(),
                "异常未落缓存：恢复后重查拿到新结果");
        verify(docMapper, times(2)).statsAggregate(any(), anyList());

        // instance-type-matrix：mapper 返回 null = 形状违约 → internalError 不缓存
        when(catalogMapper.selectInstanceTypeMatrix(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(null);
        assertCode(InfrastructureCatalogErrorCode.INTERNAL_ERROR,
                () -> service.instanceTypeMatrix(BOTH));
        InfrastructureInstanceTypeMatrixVO.Cell cell = matrixCell("i", "n", "TOPIC", 1L);
        when(catalogMapper.selectInstanceTypeMatrix(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(cell));
        assertEquals(1, service.instanceTypeMatrix(BOTH).getCells().size());
        verify(catalogMapper, times(2)).selectInstanceTypeMatrix(any(), anyList());

        // adoption-audit：组清单 mapper 返回 null = 形状违约 → internalError 不缓存
        when(catalogMapper.selectAdoptionGroups(
                any(), anyList(), anyInt(), anyInt()))
                .thenReturn(null);
        assertCode(InfrastructureCatalogErrorCode.INTERNAL_ERROR,
                () -> service.adoptionAudit(0, BOTH));
        when(catalogMapper.selectAdoptionGroups(
                any(), anyList(), anyInt(), anyInt()))
                .thenReturn(Collections.emptyList());
        when(scanStateMapper.selectOrphanSuspects(
                any(), anyList(), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());
        assertTrue(service.adoptionAudit(0, BOTH).getAdoptedGroups().isEmpty());
        verify(catalogMapper, times(2)).selectAdoptionGroups(any(), anyList(), anyInt(), anyInt());
    }

    /**
     * 波7 挂账兑现（「stats 聚合超时降级而非 500」）：主 GROUPING SETS 撞 statement
     * timeout → 主五维降级零值形态（前端主五维无 null 档，读码定案零值=无权短路
     * 同构，Hero 显 0 不炸）；五扩维独立降级照常；降级形态也入缓存——窒息窗口内
     * 二次调用不再打 DB（防串行重查击穿连接池）。
     */
    @Test
    void catalogStatsDegradesMainAggregateToZeroShapeInsteadOf500() {
        stubAuditScope();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"));

        InfrastructureCatalogStatsVO degraded = service.catalogStats(BOTH);

        assertEquals(0L, degraded.getLogicalCount());
        assertEquals(0L, degraded.getPhysicalCount());
        assertTrue(degraded.getTypeCounts().isEmpty());
        assertTrue(degraded.getStructureCounts().isEmpty());
        assertTrue(degraded.getProductTypeCounts().isEmpty());
        assertTrue(degraded.getProductStructureCounts().isEmpty());

        // 降级形态入缓存：窗内二次调用 0 查询（statsAggregate 仅 miss 那一次）
        InfrastructureCatalogStatsVO cached = service.catalogStats(BOTH);
        assertEquals(0L, cached.getLogicalCount());
        verify(docMapper, times(1)).statsAggregate(any(), anyList());
    }

    /**
     * matrix 超时降级：VO 无三态字段 → 空列表 + WARN（概览面降级不 500，前端对空
     * cells 有既有空态）；降级形态入缓存。
     */
    @Test
    void instanceTypeMatrixDegradesToEmptyCellsOnTimeoutAndCachesDegradedShape() {
        stubAuditScope();
        when(catalogMapper.selectInstanceTypeMatrix(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"));

        InfrastructureInstanceTypeMatrixVO degraded = service.instanceTypeMatrix(BOTH);

        assertTrue(degraded.getCells().isEmpty());
        assertEquals(0, degraded.getInstanceCount());
        assertEquals(0, degraded.getTypeCount());
        assertTrue(degraded.getGeneratedAtEpochMs() > 0L);

        service.instanceTypeMatrix(BOTH);
        verify(catalogMapper, times(1)).selectInstanceTypeMatrix(any(), anyList());
    }

    /**
     * audit 主体三查独立降级：组清单失败 → 空清单 + truncated=false + nextOffset=null
     * （无「截断」可言，不误导已加载全量），第二步组内聚合不触；孤儿失败 → 该清单
     * 空列表（组清单照常）。
     */
    @Test
    void adoptionAuditDegradesBodyQueriesOnTimeout() throws Exception {
        stubAuditScope();
        // 连续 stub 链（第 1 次组清单抛 / 第 2 次返回空；孤儿反之）——避免对已
        // thenThrow 的 stub 重新 when()（注册调用会触发旧异常）
        when(catalogMapper.selectAdoptionGroups(
                any(), anyList(), anyInt(), anyInt()))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"))
                .thenReturn(Collections.emptyList());
        when(scanStateMapper.selectOrphanSuspects(
                any(), anyList(), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList())
                .thenThrow(new RuntimeException("statement timeout"));

        InfrastructureAdoptionAuditVO degraded = service.adoptionAudit(0, BOTH);

        assertTrue(degraded.getAdoptedGroups().isEmpty());
        assertFalse(degraded.isTruncated());
        assertNull(degraded.getNextOffset());
        assertTrue(degraded.getOrphanSuspects().isEmpty());
        // 组清单失败 → 第二步组内按源聚合不触发
        verify(catalogMapper, never()).selectAdoptionSources(any(), anyList(), anyList());

        // 孤儿查询失败独立降级：组清单（这里为空）照常返回，端点不 500
        expireAggregateCache("adoptionAuditCache");
        InfrastructureAdoptionAuditVO orphanDegraded = service.adoptionAudit(0, BOTH);
        assertTrue(orphanDegraded.getOrphanSuspects().isEmpty());
        assertTrue(orphanDegraded.getAdoptedGroups().isEmpty());
        assertFalse(orphanDegraded.isTruncated());
    }

    /** 缓存键含 offset：同 offset 二次命中，不同 offset（翻页）独立 miss。 */
    @Test
    void adoptionAuditCacheKeysIncludeOffsetForPaging() {
        stubAuditScope();
        when(catalogMapper.selectAdoptionGroups(
                any(), anyList(), anyInt(), anyInt()))
                .thenReturn(Collections.emptyList());
        when(scanStateMapper.selectOrphanSuspects(
                any(), anyList(), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());

        service.adoptionAudit(0, BOTH);
        service.adoptionAudit(0, BOTH);
        service.adoptionAudit(200, BOTH);

        verify(catalogMapper, times(1)).selectAdoptionGroups(
                any(), anyList(), eq(201), eq(0));
        verify(catalogMapper, times(1)).selectAdoptionGroups(
                any(), anyList(), eq(201), eq(200));
    }

    /**
     * 单飞防击穿：并发同键 miss 只计算一次（首个进聚合的线程持 per-key 锁，其余
     * 等待者锁内 double-check 直接复用）——超时场景并发重复聚合会拖垮连接池。
     */
    @Test
    void aggregateCacheSingleFliesConcurrentSameKeyMisses() throws Exception {
        stubAuditScope();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger aggregateCalls = new AtomicInteger();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    aggregateCalls.incrementAndGet();
                    entered.countDown();
                    release.await(10L, TimeUnit.SECONDS);
                    return statsTotalRow(42L, 100L);
                });

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<java.util.concurrent.Future<InfrastructureCatalogStatsVO>> futures =
                    new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> service.catalogStats(BOTH)));
            }
            assertTrue(entered.await(10L, TimeUnit.SECONDS),
                    "首个 miss 必须已进入聚合查询（制造竞争窗口）");
            release.countDown();
            for (java.util.concurrent.Future<InfrastructureCatalogStatsVO> future : futures) {
                assertEquals(42L,
                        future.get(10L, TimeUnit.SECONDS).getLogicalCount());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, aggregateCalls.get(),
                "单飞：并发同键只计算一次，等待者复用而非重复聚合");
    }

    /**
     * 波16 W-C1 search count 降级：count 撞 statement timeout → total 退化为本页
     * 下界估算（offset+行数）+ totalReliable=false（PageResult 既有契约，MCP 层已
     * 消费）；主查询结果照常返回（读码定案：前端 total 无 null 档且 `|| 0` 会把 0
     * 误触 EXACT 回退，故用下界估算而非 0）。
     */
    @Test
    void searchDegradesCountToEstimatedTotalWhenCountTimesOut() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setPageNum(2);
        query.setPageSize(5);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog catalogRow = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), eq(5), eq(5), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(catalogRow.getResourceKey())));
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(catalogRow));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"));

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        // 下界估算 = offset(2-1)*5 + 本页 1 行 = 6；精确计数缺席如实标记
        assertEquals(6L, result.getTotal());
        assertFalse(result.isTotalReliable());
        assertEquals(1, result.getRecords().size(), "主查询结果不受 count 失败影响");
    }

    /**
     * 主查询超时不可降级：mapper 异常原样冒泡（既有 500 语义）——count 正常返回
     * 也不救；响应不再先等 count（join 顺序 page→count）。
     */
    @Test
    void searchStillFailsWhenPageQueryTimesOut() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"));
        // 2026-11-23：page→count join 顺序下主查询先抛，count 分支不会被执行；
        // 这里的 count 桩是「count 正常也救不了」的对照条件，用 lenient 标注可达性，
        // 避免 Mockito 把它判成 unnecessary stubbing（不是删掉语义）。
        lenient().when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenReturn(7L);

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> service.search(query, BOTH));

        assertTrue(thrown.getMessage().contains("statement timeout"),
                "主查询 mapper 异常原样冒泡（500 语义），不降级不吞");
    }

    /**
     * 波16 W-C2 catalog-stats 并行化（产线窒息实测首查 25s 病根）：主 GROUPING SETS
     * 与五扩维原**串行**——各子查询撞 5s statement timeout 逐个叠加。并行后总耗时
     * = max(子查询) 而非 sum：六个子查询各延时 500ms（串行基线 ≥3s、并发闸 4 两波
     * ≈1s），断言 < 2s。同时钉住各维降级档：主聚合超时 → 主五维零值形态；扩维失败
     * （member/provider）→ 该维 null；预算内成功的扩维（environment/adopted/
     * reconcile）照常返回——与 W-C1 独立降级语义逐维一致。
     */
    @Test
    void catalogStatsRunsSubQueriesInParallelSoTimeoutsDoNotStack() {
        stubAuditScope();
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    throw new RuntimeException(
                            "canceling statement due to statement timeout");
                });
        when(groupMapper.selectEnvironmentGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    return Collections.singletonList(facet("uat"));
                });
        when(groupMapper.selectMemberHistogram(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    throw new RuntimeException("statement timeout");
                });
        when(groupMapper.selectProviderGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    throw new RuntimeException("statement timeout");
                });
        when(catalogMapper.selectAdoptedGroupTotal(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    return 3L;
                });
        InfrastructureScanCountReconcileRow reconcileRow =
                new InfrastructureScanCountReconcileRow();
        reconcileRow.setSourceKey(AUTHORIZED_SOURCE_KEYS.get(0));
        reconcileRow.setScannedCount(4L);
        reconcileRow.setCatalogActiveCount(4L);
        when(scanStateMapper.selectCountReconciliation(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(500L);
                    return Collections.singletonList(reconcileRow);
                });

        long startedAt = System.nanoTime();
        InfrastructureCatalogStatsVO stats = service.catalogStats(BOTH);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - startedAt);

        // 串行基线 6×500ms=3s；并发闸 4 → 两波 ≈1s；2s 阈值两侧各留 1s 余量
        assertTrue(elapsedMillis < 2_000L,
                "子查询并行后总耗时 = max 而非 sum（实测 " + elapsedMillis + "ms）");
        // 降级档逐维钉住（W-C1 契约不因并行漂移）
        assertEquals(0L, stats.getLogicalCount());
        assertEquals(0L, stats.getPhysicalCount());
        assertTrue(stats.getTypeCounts().isEmpty());
        assertEquals(1, stats.getEnvironmentCounts().size());
        assertEquals("uat", stats.getEnvironmentCounts().get(0).getValue());
        assertNull(stats.getMemberHistogram(), "失败扩维维持 null 降级档");
        assertNull(stats.getProviderCounts(), "失败扩维维持 null 降级档");
        assertEquals(3L, stats.getAdoptedGroupTotal().longValue());
        assertEquals(1, stats.getSourceReconcile().size());
    }

    /**
     * 波16 W-C2 stats 并行总预算封顶：单个扩维拖过预算 → 该维按失败同款降级 null，
     * 其余维度与主五维照常返回，响应不等满该子查询的完整 statement timeout
     * （预算经同包字段注入缩短，生产默认 6s 实跑单测太慢）。
     */
    @Test
    void catalogStatsBudgetDegradesLaggingSubQueryInsteadOfWaitingFullTimeout() {
        stubAuditScope();
        service.statsQueryBudgetMillis = 300L;
        when(docMapper.statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(statsTotalRow(42L, 100L));
        when(groupMapper.selectEnvironmentGroupCounts(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenAnswer(invocation -> {
                    Thread.sleep(1_500L);
                    return Collections.singletonList(facet("uat"));
                });
        InfrastructureMemberHistogramRow bucket =
                new InfrastructureMemberHistogramRow();
        bucket.setBucket(1);
        bucket.setGroupCount(2L);
        bucket.setMemberSum(2L);
        when(groupMapper.selectMemberHistogram(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(bucket));

        long startedAt = System.nanoTime();
        InfrastructureCatalogStatsVO stats = service.catalogStats(BOTH);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - startedAt);

        assertNull(stats.getEnvironmentCounts(), "拖过预算的子维按失败同款降级 null");
        assertNotNull(stats.getMemberHistogram(), "预算内完成的子维照常返回");
        assertEquals(6, stats.getMemberHistogram().size(), "直方图六桶恒定形状");
        assertEquals(42L, stats.getLogicalCount());
        assertTrue(elapsedMillis < 1_300L,
                "不等满慢子查询（实测 " + elapsedMillis + "ms < 1500ms 慢查询时长）");
    }

    /**
     * 波16 W-C2 search count 短预算（SET LOCAL 方案读码否决后的 Java 等价物，见
     * search 内裁决注释）：count 慢于预算（默认 1.5s，这里注入 200ms）→ total 降级
     * 下界估算 + totalReliable=false，主查询结果不受影响，响应不等 count 的完整
     * statement timeout（产线 10.7s → max(page, ≤1.5s)）。
     */
    @Test
    void searchCountBudgetDegradesSlowCountWithoutWaitingFullTimeout() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setPageNum(2);
        query.setPageSize(5);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog catalogRow = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), eq(5), eq(5), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(catalogRow.getResourceKey())));
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(catalogRow));
        service.searchCountBudgetMillis = 200L;
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenAnswer(invocation -> {
                    Thread.sleep(1_200L);
                    return 7L;
                });

        long startedAt = System.nanoTime();
        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - startedAt);

        // 下界估算 = offset(2-1)*5 + 本页 1 行 = 6；count 预算耗尽如实标记不可靠
        assertEquals(6L, result.getTotal());
        assertFalse(result.isTotalReliable());
        assertEquals(1, result.getRecords().size(), "主查询结果不受 count 预算耗尽影响");
        assertTrue(elapsedMillis < 1_000L,
                "count 预算耗尽即降级，不等慢 count（实测 " + elapsedMillis + "ms < 1200ms）");
    }

    /**
     * 波16 W-C2 readRetry 不重发 statement timeout：PG 57014（query_canceled）与
     * 连接死亡同被 Spring 映射为 DataAccessResourceFailureException（2.0.3 重试的
     * 盲区）——同一慢语句立即重发必再撞同一超时（产线 count 5s+5s 双倍等待真因）。
     * count 首次失败即冒泡降级（times(1)），下界估算语义不变；真连接故障（无 57014
     * 标记）维持重试一次（由 searchRetriesOnceOnTransientConnectionFailure 钉住）。
     */
    @Test
    void searchCountDoesNotRetryStatementTimeoutCancel() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        query.setPageNum(2);
        query.setPageSize(5);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog catalogRow = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), eq(5), eq(5), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(catalogRow.getResourceKey())));
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(catalogRow));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenAnswer(invocation -> {
                    throw new org.springframework.dao.DataAccessResourceFailureException(
                            "canceling statement due to statement timeout",
                            new java.sql.SQLException(
                                    "canceling statement due to statement timeout",
                                    "57014"));
                });

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        assertEquals(6L, result.getTotal(), "下界估算 = offset(2-1)*5 + 本页 1 行");
        assertFalse(result.isTotalReliable());
        assertEquals(1, result.getRecords().size());
        // 57014 = 服务端已按 statement_timeout 取消：不重发（重发必再撞同一超时）
        verify(docMapper, times(1)).count(
                eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList());
    }

    /**
     * 波16 W-C2 共享池生命周期：shutdown()（@PreDestroy）后投影查询提交被拒 →
     * 退回调用线程串行（等价并行前路径），不把「正在关闭」放大成新异常面（500）；
     * 池全程构造期单例 + daemon + PreDestroy 统一 shutdownNow，无逐请求池创建泄漏。
     */
    @Test
    void searchStillServesFromCallerThreadAfterExecutorShutdown() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog catalogRow = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(catalogRow.getResourceKey())));
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(catalogRow));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyList(), anyList()))
                .thenReturn(7L);

        service.shutdown();

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        assertEquals(7L, result.getTotal());
        assertTrue(result.isTotalReliable());
        assertEquals(1, result.getRecords().size(), "池关闭后串行兜底仍正确装配");
    }

    private void stubAuditScope() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
    }

    private static InfrastructureInstanceTypeMatrixVO.Cell matrixCell(
            String instanceId, String instanceName, String resourceType, long count) {
        InfrastructureInstanceTypeMatrixVO.Cell cell =
                new InfrastructureInstanceTypeMatrixVO.Cell();
        cell.setInstanceId(instanceId);
        cell.setInstanceName(instanceName);
        cell.setResourceType(resourceType);
        cell.setCount(count);
        return cell;
    }

    private static InfrastructureAdoptionGroupRow adoptionGroup(
            String identity, long sourceCount, String displayName) {
        InfrastructureAdoptionGroupRow row = new InfrastructureAdoptionGroupRow();
        row.setLogicalIdentity(identity);
        row.setSourceCount(sourceCount);
        row.setDisplayName(displayName);
        return row;
    }

    private static InfrastructureAdoptionSourceRow adoptionSource(
            String identity, String sourceKey, String providerType,
            String environment, long memberCount, LocalDateTime lastSeenAt) {
        InfrastructureAdoptionSourceRow row = new InfrastructureAdoptionSourceRow();
        row.setLogicalIdentity(identity);
        row.setSourceKey(sourceKey);
        row.setProviderType(providerType);
        row.setEnvironment(environment);
        row.setMemberCount(memberCount);
        row.setLastSeenAt(lastSeenAt);
        return row;
    }

    private static InfrastructureOrphanSuspectRow orphanRow(
            String sourceKey, String providerType, String scanStatus,
            LocalDateTime lastAttemptAt, long activeResources) {
        InfrastructureOrphanSuspectRow row = new InfrastructureOrphanSuspectRow();
        row.setSourceKey(sourceKey);
        row.setProviderType(providerType);
        row.setScanStatus(scanStatus);
        row.setLastAttemptAt(lastAttemptAt);
        row.setActiveResources(activeResources);
        return row;
    }

    @Test
    void searchAndDetailExposeOneLogicalFamilyWithStructureDriftAndPhysicalTraceability() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        String familyKey = repeat('c', 64);
        InfrastructureResourceCatalog first = logicalShardRow(
                "orders_00", "orders", "trade", familyKey, repeat('d', 64));
        InfrastructureResourceCatalog second = logicalShardRow(
                "orders_01", "orders", "trade", familyKey, repeat('d', 64));
        InfrastructureResourceCatalog drifted = logicalShardRow(
                "orders_02", "orders", "trade", familyKey, repeat('e', 64));
        second.setResourceKey(repeat('f', 64));
        drifted.setResourceKey(repeat('1', 64));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(familyKey)));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Arrays.asList(first, second, drifted));
        // detail 链路仍走 selectLogicalFamilyLocations（authorizedGroupLocations）
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, familyKey, first.getResourceKey()))
                .thenReturn(Arrays.asList(first, second, drifted));

        InfrastructureResourceQuery query = tableQuery();
        query.setKeyword("orders_02");
        PageResult<InfrastructureResourceGroupVO> search = service.search(query, BOTH);

        assertEquals(1L, search.getTotal());
        InfrastructureResourceGroupVO group = search.getRecords().get(0);
        assertEquals("orders", group.getLogicalResourceName());
        assertEquals(3, group.getPhysicalResourceCount());
        assertEquals(2, group.getStructureVariantCount());
        assertEquals(InfrastructureStructureStatus.STRUCTURE_DRIFT,
                group.getStructureStatus());
        assertEquals(Collections.singletonList(InfrastructureShardPattern.NUMERIC_SLOT),
                group.getShardPatterns());

        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, first.getResourceKey())).thenReturn(first);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        InfrastructureResourceDetailVO detail = service.detail(first.getResourceKey(), VIEW);

        assertEquals(2, detail.getStructureVariants().size());
        assertTrue(detail.getLocations().stream()
                .anyMatch(location -> "orders_02".equals(location.getPhysicalResourceName())));
        assertTrue(detail.getLocations().stream()
                .allMatch(location -> "orders".equals(location.getLogicalResourceName())));
    }

    @Test
    void searchCountsSharedPhysicalMemberOnceButKeepsBothDiscoveryLocations() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        String familyKey = repeat('c', 64);
        InfrastructureResourceCatalog first = logicalShardRow(
                "orders_00", "orders", "trade", familyKey, repeat('d', 64));
        InfrastructureResourceCatalog duplicate = logicalShardRow(
                "orders_00", "orders", "trade", familyKey, repeat('d', 64));
        duplicate.setResourceKey(repeat('f', 64));
        duplicate.setSourceKey(repeat('1', 64));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(familyKey)));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Arrays.asList(first, duplicate));

        InfrastructureResourceGroupVO group = service.search(tableQuery(), BOTH)
                .getRecords().get(0);

        assertEquals(1, group.getPhysicalResourceCount());
        assertEquals(2, group.getInstanceCount());
    }

    @Test
    void searchExposesTheOwningDatabasesOfATableFamilyAndCapsTheSummary() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        String familyKey = repeat('c', 64);
        String fingerprint = repeat('d', 64);
        String[] parentPaths = {"trade_04", "trade_00", "trade_02", "trade_03", "trade_01"};
        char[] resourceKeys = {'1', '2', '3', '4', '5'};
        List<InfrastructureResourceCatalog> locations = new ArrayList<>();
        for (int index = 0; index < parentPaths.length; index++) {
            InfrastructureResourceCatalog location = logicalShardRow(
                    "shareholders", "shareholders", parentPaths[index],
                    familyKey, fingerprint);
            location.setResourceKey(repeat(resourceKeys[index], 64));
            locations.add(location);
        }
        InfrastructureResourceCatalog first = locations.get(0);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(familyKey)));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(locations);

        InfrastructureResourceGroupVO group = service.search(tableQuery(), BOTH)
                .getRecords().get(0);

        assertEquals(5, group.getDatabaseCount());
        assertEquals(Arrays.asList("trade_00", "trade_01", "trade_02"),
                group.getParentPaths());
        assertThrows(UnsupportedOperationException.class,
                () -> group.getParentPaths().add("trade_09"));
    }

    @Test
    void searchNeverClaimsAnOwningDatabaseForNonTableResources() {
        InfrastructureResourceCatalog instance = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.INSTANCE, "orders-instance", "trade",
                "nacos-a", "mse-a");
        instance.setLogicalFamilyKey(null);
        InfrastructureAllowedLocation allowed = allowed(instance);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(instance.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(instance));
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setEnvironments(Collections.singletonList("uat"));
        query.setProductTypes(Collections.singletonList(InfrastructureProductType.MYSQL));
        query.setResourceTypes(Collections.singletonList(
                InfrastructureResourceType.INSTANCE));

        InfrastructureResourceGroupVO group = service.search(query, BOTH)
                .getRecords().get(0);

        assertEquals(0, group.getDatabaseCount());
        assertTrue(group.getParentPaths().isEmpty());
    }

    @Test
    void legacyRowsWithNullLogicalMetadataStayPhysicalAndUnfingerprinted() {
        InfrastructureResourceCatalog legacy = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders_00", "trade",
                "nacos-a", "mse-a");
        legacy.setLogicalResourceName(null);
        legacy.setLogicalFamilyKey(null);
        legacy.setStructureFingerprint(null);
        legacy.setShardPattern(null);
        InfrastructureAllowedLocation allowed = allowed(legacy);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(legacy.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(legacy));

        InfrastructureResourceGroupVO group = service.search(tableQuery(), BOTH)
                .getRecords().get(0);

        assertEquals("orders_00", group.getLogicalResourceName());
        assertEquals(1, group.getPhysicalResourceCount());
        assertEquals(InfrastructureStructureStatus.UNFINGERPRINTED,
                group.getStructureStatus());
        assertEquals(Collections.singletonList(InfrastructureShardPattern.PHYSICAL_ONLY),
                group.getShardPatterns());
    }

    @Test
    void searchReturnsTheRequestedPageWhenTheAuthorizedCatalogExceedsTenThousandGroups() {
        InfrastructureResourceQuery query = query();
        query.setPageNum(534);
        query.setPageSize(100);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(53_348L);

        PageResult<InfrastructureResourceGroupVO> result =
                service.search(query, BOTH);

        assertEquals(53_348L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), anyString(), eq(53_300), eq(100), anyList(), anyList());
        verify(catalogMapper, never()).selectActiveByLogicalIdentities(
                any(), anyList());
    }

    @Test
    void groupTableSearchServesFromProjectionWithBatchedLocations() {
        // 投影表直查：检索/计数走 infra_resource_search_doc（物理表 group by 派生
        // selectGroupPage/countGroups 已随 2.0.0 退役删除）；页内 locations 一次批查
        // （selectActiveByLogicalIdentities，N+1 根治点），权限过滤由 EXISTS 半连接承载。
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        InfrastructureResourceCatalog member = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        member.setLogicalFamilyKey(null);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(member.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(member));

        PageResult<InfrastructureResourceGroupVO> result = service.search(tableQuery(), BOTH);

        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        assertEquals("orders", result.getRecords().get(0).getResourceName());
        // N+1 根治：页内 locations 只允许一次批查
        verify(catalogMapper, times(1)).selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList());
    }

    @Test
    void searchRetriesOnceOnTransientConnectionFailure() {
        // 2.0.3 连接韧性：共享 PG 存在服务端/中间盒杀长连接（实测 2026-08-20 起
        // 3-8 次/分钟 "I/O error while sending"），池内死连接首语句以
        // DataAccessResourceFailureException 冒泡——检索为幂等读，原路重试一次
        // 即恢复；二次失败照常冒泡（不掩盖真实故障）。
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                        "An I/O error occurred while sending to the backend."))
                .thenReturn(7L);
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                        "An I/O error occurred while sending to the backend."))
                .thenReturn(Collections.singletonList(row));

        PageResult<InfrastructureResourceGroupVO> result =
                service.search(query, BOTH);

        assertEquals(7L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        // count 与页内 locations 批查各一次瞬时失败 + 一次重试成功（locations 正是
        // 2026-08-20 实测的 I/O error 高发语句）
        verify(docMapper, times(2)).count(
                eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList());
        verify(catalogMapper, times(2)).selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList());
    }

    @Test
    void groupTableSearchAuthorizesViaLocationExistsBeforePaging() {
        // 权限过滤在分页前下推（V7 终局）：allowed 先经源注册表解析 source_key 数组，
        // EXISTS 半连接在服务端过滤（无权组 B——mse-b 坐标不在 allowed——不进结果），
        // 权限不进 Router whereSql（坐标谓词不进 SQL 文本），页内 locations 一次批查。
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        InfrastructureResourceCatalog memberA = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "alpha", "trade",
                "nacos-a", "mse-a");
        memberA.setResourceKey(repeat('1', 64));
        memberA.setLogicalFamilyKey(null);
        InfrastructureResourceCatalog memberB = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "beta", "trade",
                "nacos-b", "mse-b");
        memberB.setResourceKey(repeat('2', 64));
        memberB.setLogicalFamilyKey(null);
        InfrastructureResourceCatalog memberC = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "gamma", "trade",
                "nacos-a", "mse-a");
        memberC.setResourceKey(repeat('3', 64));
        memberC.setLogicalFamilyKey(null);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        // SQL 侧 EXISTS 过滤（mock 模拟其结果）：count/selectPage 只见有权组 A/C，
        // 无权组 B（mse-b）被服务端过滤，total=2（不是 3）
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Arrays.asList(docOf(memberA.getResourceKey()),
                        docOf(memberC.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(2L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Arrays.asList(memberA, memberC));

        PageResult<InfrastructureResourceGroupVO> result = service.search(tableQuery(), BOTH);

        assertEquals(2L, result.getTotal());
        assertEquals(2, result.getRecords().size());
        assertEquals("alpha", result.getRecords().get(0).getResourceName());
        assertEquals("gamma", result.getRecords().get(1).getResourceName());
        assertFalse(result.getRecords().stream()
                .anyMatch(group -> "beta".equals(group.getResourceName())));
        ArgumentCaptor<String> whereSql = ArgumentCaptor.forClass(String.class);
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                whereSql.capture(), anyString(), anyInt(), anyInt(),
                eq(AUTHORIZED_SOURCE_KEYS), anyList());
        verify(docMapper).count(eq(InfrastructureCatalogOrigin.REAL),
                whereSql.capture(), eq(AUTHORIZED_SOURCE_KEYS), anyList());
        // 权限不进 Router whereSql（source_key EXISTS 半连接承载，坐标谓词不进 SQL 文本）
        assertFalse(whereSql.getAllValues().stream()
                .anyMatch(sql -> sql.contains("logical_identity")));
        verify(catalogMapper, times(1)).selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList());
    }

    @Test
    void repeatedSearchResolvesAuthorizedSourceKeysEveryTimeWithoutCaching() {
        // 2.0.0 权限下推重构：authorizedIdentities TTL 缓存退役——allowed 每次
        // 经源注册表解析 source_key 数组（EXISTS 半连接），不物化、不缓存全集
        // （旧缓存实测 8.6s 全集拉取超 5s statement_timeout，冷启动首查必超时）。
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        InfrastructureResourceCatalog member = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        member.setLogicalFamilyKey(null);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(member.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(member));

        service.search(tableQuery(), BOTH);
        service.search(tableQuery(), BOTH);

        // 无缓存直接下推：两次 search 各发 count/selectPage，均携带同一授权
        // source_key 数组（V7：allowed 每次经 registry 解析，不物化不缓存）
        verify(docMapper, times(2)).count(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), eq(AUTHORIZED_SOURCE_KEYS), anyList());
        verify(docMapper, times(2)).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                anyString(), anyString(), anyInt(), anyInt(),
                eq(AUTHORIZED_SOURCE_KEYS), anyList());
    }

    @Test
    void searchReturnsEmptyPageWithoutProjectionQueriesWhenSourceKeysResolveEmpty() {
        // V7 fail-closed：registry 解析空集 = 无授权源 → 零结果短路（等价旧
        // TrustedLocationFilter 1=0 全挡，不泄露全库 total），不触投影 count/selectPage
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList(allowed))))
                .thenReturn(Collections.emptyList());

        PageResult<InfrastructureResourceGroupVO> result = service.search(tableQuery(), BOTH);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(docMapper, never()).count(any(), anyString(), anyList(), anyList());
        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
    }

    @Test
    void projectionSearchReturnsEmptyPageWithoutPhysicalFallbackWhenProjectionEmpty() {
        // 投影表为唯一路径：投影空（未重灌）→ 空页返回，不回退物理表 group by 派生 SQL。
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL, "nacos-a", "mse-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(0L);
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());

        PageResult<InfrastructureResourceGroupVO> result = service.search(tableQuery(), BOTH);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
    }

    /** 投影表页行：search 装配仅消费 logical_identity（批查 locations 的分组键）。 */
    private static InfrastructureResourceSearchDoc docOf(String logicalIdentity) {
        InfrastructureResourceSearchDoc doc = new InfrastructureResourceSearchDoc();
        doc.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        doc.setLogicalIdentity(logicalIdentity);
        return doc;
    }

    /** Task 7：options facets（docMapper.select*Facet）行 fixture。 */
    private static InfrastructureFacetCountVO facet(String value) {
        InfrastructureFacetCountVO facet = new InfrastructureFacetCountVO();
        facet.setFacetValue(value);
        facet.setFacetCount(1L);
        return facet;
    }

    @Test
    void searchKeepsNacosConnectionRowsAuthorizedByAWildcardGroupRegistration() {
        InfrastructureResourceQuery query = query();
        query.setEnvironments(Collections.singletonList("qa"));
        query.setProductTypes(Collections.singletonList(
                InfrastructureProductType.MYSQL));
        query.setResourceTypes(Collections.singletonList(
                InfrastructureResourceType.TABLE));
        InfrastructureAllowedLocation allowed = dynamicNacosAllowedLocation("*");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "aliyun-qa", "mse-a1b2c3d4");
        row.setNamespaceId("qa");
        row.setNamespaceName("qa");
        row.setConfigGroup("database_group");
        row.setDataId("mysql_demo_conn.properties");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(row));

        PageResult<InfrastructureResourceGroupVO> result =
                service.search(query, BOTH);

        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getRecords().size());
    }

    @Test
    void invalidSearchInputAndProductionWithoutBothPermissionsFailBeforeMapper() {
        List<InfrastructureResourceQuery> invalid = new ArrayList<>();
        InfrastructureResourceQuery longKeyword = query();
        longKeyword.setKeyword(repeat('k', 129));
        invalid.add(longKeyword);
        InfrastructureResourceQuery tooManyEnvironments = query();
        tooManyEnvironments.setEnvironments(new ArrayList<>(
                Collections.nCopies(11, "uat")));
        invalid.add(tooManyEnvironments);
        InfrastructureResourceQuery invalidEnvironment = query();
        invalidEnvironment.setEnvironments(Collections.singletonList("UAT"));
        invalid.add(invalidEnvironment);
        InfrastructureResourceQuery invalidPage = query();
        invalidPage.setPageNum(0);
        invalid.add(invalidPage);
        InfrastructureResourceQuery invalidPageSize = query();
        invalidPageSize.setPageSize(1001); // 2.0.18 上限 1000
        invalid.add(invalidPageSize);
        InfrastructureResourceQuery pageOverflow = query();
        pageOverflow.setPageNum(10_001);
        pageOverflow.setPageSize(100);
        invalid.add(pageOverflow);
        for (InfrastructureResourceQuery current : invalid) {
            assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    () -> service.search(current, BOTH));
        }

        InfrastructureResourceQuery production = query();
        production.setEnvironments(Collections.singletonList("prod"));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.search(production, VIEW));
        verifyNoInteractions(catalogMapper, scanStateMapper, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void searchProductionStillForbiddenWithViewOnlyWhenObservationDisabled() {
        InfrastructureResourceQuery production = tableQuery();
        production.setEnvironments(Collections.singletonList("prod"));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.search(production, VIEW));

        verifyNoInteractions(catalogMapper, scanStateMapper, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void searchProductionAllowedWithViewOnlyWhenObservationEnabled() {
        when(policy.productionObservationEnabled()).thenReturn(true);
        InfrastructureAllowedLocation prodAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.MYSQL, "nacos-prod", "mse-prod");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(prodAllowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.emptyList());
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(0L);
        InfrastructureResourceQuery production = tableQuery();
        production.setEnvironments(Collections.singletonList("prod"));

        PageResult<InfrastructureResourceGroupVO> page = service.search(production, VIEW);

        assertEquals(0L, page.getTotal());
        ArgumentCaptor<String> whereSql = ArgumentCaptor.forClass(String.class);
        verify(docMapper).selectPage(eq(InfrastructureCatalogOrigin.REAL),
                whereSql.capture(), anyString(), anyInt(), anyInt(), anyList(), anyList());
        assertTrue(whereSql.getValue().contains("('prod' = any(environments))"));
    }

    @Test
    void incompatibleSearchFiltersReturnAnEmptyPageInsteadOfInvalidRequest() {
        InfrastructureResourceQuery incompatible = query();
        incompatible.setEnvironments(Collections.singletonList("dev"));
        incompatible.setProductTypes(Collections.singletonList(
                InfrastructureProductType.KAFKA));
        incompatible.setResourceTypes(Collections.singletonList(
                InfrastructureResourceType.ALIAS));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.emptyList());

        PageResult<InfrastructureResourceGroupVO> result =
                service.search(incompatible, BOTH);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        // 无可用 location 白名单 → 直接空页（allowed 空短路，不触投影查询）
        verify(docMapper, never()).selectPage(any(), anyString(), anyString(),
                anyInt(), anyInt(), anyList(), anyList());
        verify(docMapper, never()).count(any(), anyString(), anyList(), anyList());
    }

    @Test
    void optionsUseCurrentOptionsScopeAndExposeProductionOnlyWithBothPermissions() {
        InfrastructureAllowedLocation test = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS, "rds-test", "instance-test");
        InfrastructureAllowedLocation production = allowed(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.RDS, "rds-prod", "instance-prod");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(test));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Arrays.asList(test, production));
        // Task 7：environments 改投影 facet（数据驱动）——V7 权限经源注册表解析
        // source_key 数组下推：VIEW 解析单 key（只覆盖 uat）、BOTH 解析双 key
        // （uat+prod），facet 随之收窄。
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(invocation -> {
                    List<InfrastructureAllowedLocation> locations = invocation.getArgument(1);
                    return locations != null && locations.size() > 1
                            ? Arrays.asList(AUTHORIZED_SOURCE_KEYS.get(0), repeat('b', 64))
                            : AUTHORIZED_SOURCE_KEYS;
                });
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenAnswer(invocation -> {
                    List<String> sourceKeys = invocation.getArgument(1);
                    return sourceKeys != null && sourceKeys.size() > 1
                            ? Arrays.asList(facet("prod"), facet("uat"))
                            : Collections.singletonList(facet("uat"));
                });
        InfrastructureResourceScanState testState = new InfrastructureResourceScanState();
        testState.setSourceKey(sourceKey(test));
        testState.setLastSuccessAt(LocalDateTime.ofInstant(
                NOW.minusSeconds(60), ZoneOffset.UTC));
        InfrastructureResourceScanState productionState =
                new InfrastructureResourceScanState();
        productionState.setSourceKey(sourceKey(production));
        productionState.setLastSuccessAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList())).thenAnswer(invocation -> {
            List<String> sourceKeys = invocation.getArgument(1);
            List<InfrastructureResourceScanState> result = new ArrayList<>();
            if (sourceKeys.contains(testState.getSourceKey())) {
                result.add(testState);
            }
            if (sourceKeys.contains(productionState.getSourceKey())) {
                result.add(productionState);
            }
            return result;
        });

        InfrastructureResourceOptionsVO view = service.options(VIEW);
        InfrastructureResourceOptionsVO both = service.options(BOTH);

        assertEquals(Collections.singletonList("uat"), view.getEnvironments());
        assertFalse(view.isProductionAvailable());
        assertEquals(NOW.minusSeconds(60), view.getCatalogUpdatedAt());
        assertEquals(Arrays.asList("prod", "uat"), both.getEnvironments());
        assertTrue(both.isProductionAvailable());
        assertEquals(NOW, both.getCatalogUpdatedAt());
        ArgumentCaptor<Set<InfrastructureResourceType>> requested =
                ArgumentCaptor.forClass(Set.class);
        verify(policy).allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), requested.capture());
        assertFalse(requested.getValue().isEmpty());
        ArgumentCaptor<List<String>> sourceKeys = ArgumentCaptor.forClass(List.class);
        verify(scanStateMapper, org.mockito.Mockito.times(2))
                .selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), sourceKeys.capture());
        assertEquals(Collections.singletonList(testState.getSourceKey()),
                sourceKeys.getAllValues().get(0));
        assertTrue(sourceKeys.getAllValues().get(1)
                .contains(productionState.getSourceKey()));
        verifyNoInteractions(providerRegistry, scannerRegistry, coordinator,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void optionsDeliverAuthorizedScanCoverageAndFailureRows() {
        // T8 收口：覆盖度走授权可见来源集（分母=allowed），失败行降序下发；
        // 聚合返回 null 时 coverage=null（fail-closed，前端不编造进度）
        InfrastructureAllowedLocation test = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS, "rds-test", "instance-test");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(test));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(AUTHORIZED_SOURCE_KEYS);
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(facet("uat")));
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(sourceKey(test));
        state.setLastSuccessAt(LocalDateTime.ofInstant(
                NOW.minusSeconds(60), ZoneOffset.UTC));
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(state));
        when(scanStateMapper.aggregateStatusCounts(
                eq(InfrastructureCatalogOrigin.REAL), anySet()))
                .thenReturn(Arrays.asList(
                        new InfrastructureScanCoverage.StatusCount(
                                InfrastructureScanStatus.SUCCESS, 5),
                        new InfrastructureScanCoverage.StatusCount(
                                InfrastructureScanStatus.PARTIAL, 1)));
        InfrastructureResourceScanState failure = new InfrastructureResourceScanState();
        failure.setSourceKey(sourceKey(test));
        failure.setLocatorConnectionId("qa_dwd_bond_conn.properties");
        failure.setStatus(InfrastructureScanStatus.PARTIAL);
        failure.setErrorCode(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);
        failure.setErrorSummary("只读校验未通过");
        failure.setConsecutiveFailures(2);
        when(scanStateMapper.selectFailureRowsBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anySet()))
                .thenReturn(Collections.singletonList(failure));

        InfrastructureResourceOptionsVO view = service.options(VIEW);

        InfrastructureResourceScanCoverageVO coverage = view.getScanCoverage();
        assertNotNull(coverage);
        // 分母 = 授权可见来源集大小（单 location 单 key）
        assertEquals(1, coverage.getRegisteredSourceCount());
        // 聚合桩口径 SUCCESS 5/PARTIAL 1：totalScanned=6 > 分母 1 → 未调度截 0
        assertEquals(0, coverage.getUnscheduledCount());
        assertEquals(5, coverage.getSuccessCount());
        assertEquals(1, coverage.getPartialCount());
        assertEquals(1, coverage.getFailureSources().size());
        assertEquals("qa_dwd_bond_conn.properties",
                coverage.getFailureSources().get(0).getLocatorConnectionId());
        assertEquals("PARTIAL", coverage.getFailureSources().get(0).getStatus());
        assertEquals(Integer.valueOf(2),
                coverage.getFailureSources().get(0).getConsecutiveFailures());

        // 聚合查询失败 → coverage=null，不下发编造的进度
        when(scanStateMapper.aggregateStatusCounts(
                eq(InfrastructureCatalogOrigin.REAL), anySet())).thenReturn(null);
        assertTrue(service.options(VIEW).getScanCoverage() == null);
    }

    @Test
    void optionsToleratesCloudWildcardLocationWithoutInstanceId() {
        // 2026-11-30 生产：TENCENT 纳管全部实例（instanceId=null）的通配 location，
        // 会让 sourceKeys() 在 keyFactory 校验处抛 INVALID_REQUEST → 整个 /options 400。
        InfrastructureAllowedLocation wildcard = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("prod")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("tencent-prod-rocketmq")
                .instanceId(null)
                .allowedResourceTypes(Collections.singleton(
                        InfrastructureResourceType.INSTANCE))
                .build();
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(wildcard));
        when(catalogMapper.selectAuthorizedSourceKeysForWildcard(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());

        InfrastructureResourceOptionsVO view = service.options(VIEW);

        assertNotNull(view, "通配坐标必须被容忍，不能把只读 options 打成 400");
    }

    @Test
    void optionsFacetsCacheHitIssuesNoQueriesForSameAllowedScope() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS, "rds-test", "instance-test");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(facet("uat")));

        InfrastructureResourceOptionsVO first = service.options(VIEW);
        InfrastructureResourceOptionsVO second = service.options(VIEW);

        assertEquals(Collections.singletonList("uat"), first.getEnvironments());
        assertEquals(first.getEnvironments(), second.getEnvironments());
        // I-1：同 allowed 二次调用 TTL 窗内命中 → 全程各仅 1 次（miss 分支才触
        // 投影 GROUP BY + EXISTS 半连接；countByOrigin 已退出 options 链路）
        verify(docMapper, times(1)).selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any());
        verify(docMapper, times(1)).selectProductFacet(
                eq(InfrastructureCatalogOrigin.REAL), any());
        verify(docMapper, times(1)).selectResourceTypeFacet(
                eq(InfrastructureCatalogOrigin.REAL), any());
    }

    @Test
    void optionsSkipsFacetSourceExistsOnlyWhenEveryActiveSourceIsAuthorized() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS, "rds-test", "instance-test");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(AUTHORIZED_SOURCE_KEYS);
        when(catalogMapper.selectActiveSourceRegistryRows(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.singletonList(registryRow(AUTHORIZED_SOURCE_KEYS.get(0))));
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), isNull()))
                .thenReturn(Collections.singletonList(facet("uat")));

        InfrastructureResourceOptionsVO result = service.options(VIEW);

        assertEquals(Collections.singletonList("uat"), result.getEnvironments());
        verify(docMapper).selectEnvironmentFacet(eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(docMapper).selectProductFacet(eq(InfrastructureCatalogOrigin.REAL), isNull());
        verify(docMapper).selectResourceTypeFacet(eq(InfrastructureCatalogOrigin.REAL), isNull());
    }

    @Test
    void optionsDegradePerFacetDimensionWhenOneQueryTimesOut() {
        // 2026-11-18 线上事故回归：环境维度的 unnest 聚合撞 PG statement timeout，
        // 整条 /options 曾以 500 返回，导致读数带全「—」、所有筛选下拉为空。
        // 期望：失败维度退化为空，其余维度照常返回，接口不整体失败。
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS, "rds-test", "instance-test");
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenThrow(new RuntimeException(
                        "canceling statement due to statement timeout"));
        when(docMapper.selectProductFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(facet("RDS")));
        when(docMapper.selectResourceTypeFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(facet("TABLE")));

        InfrastructureResourceOptionsVO options = service.options(VIEW);

        assertTrue(options.getEnvironments().isEmpty(),
                "超时维度应降级为空列表，而不是让整条 /options 500");
        assertTrue(options.getProductTypes().contains(InfrastructureProductType.RDS),
                "其它维度必须照常返回（产品）");
        assertTrue(options.getResourceTypes().contains(InfrastructureResourceType.TABLE),
                "其它维度必须照常返回（资源类型）");
    }

    @Test
    void optionsExposeConfigAuthorizedRefreshSourcesWithoutCatalogRows() {
        InfrastructureAllowedLocation first = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias("kafka-a")
                .instanceId("instance-a")
                .allowedResourceTypes(EnumSet.of(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC))
                .build();
        InfrastructureAllowedLocation second = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias("kafka-a")
                .instanceId("instance-b")
                .allowedResourceTypes(EnumSet.of(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.CONSUMER_GROUP))
                .build();
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Arrays.asList(first, second));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(first, second));
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());
        // Task 7：options facets 改投影 GROUP BY；授权 location 无命中目录行时
        // facet 查询返回空 → facets 空（数据驱动，不从 allowed 配置推环境清单）
        when(docMapper.selectEnvironmentFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.emptyList());
        when(docMapper.selectProductFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.emptyList());
        when(docMapper.selectResourceTypeFacet(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.emptyList());

        InfrastructureResourceOptionsVO options = service.options(BOTH);

        assertEquals(1, options.getRefreshSources().size());
        assertEquals("uat", options.getRefreshSources().get(0).getEnvironment());
        assertEquals(InfrastructureProviderType.ALIYUN,
                options.getRefreshSources().get(0).getProviderType());
        assertEquals(InfrastructureProductType.KAFKA,
                options.getRefreshSources().get(0).getProductType());
        assertEquals("kafka-a",
                options.getRefreshSources().get(0).getRegistrationAlias());
        assertEquals(Arrays.asList(
                        InfrastructureResourceType.CONSUMER_GROUP,
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC),
                options.getRefreshSources().get(0).getAllowedResourceTypes());
        assertTrue(options.getEnvironments().isEmpty());
        verifyNoInteractions(providerRegistry, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void optionsUsePersistedCatalogTimeForFilteredDataPlaneLocations() {
        InfrastructureAllowedLocation allowed = dynamicNacosAllowedLocation();
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(groupMapper.selectMaxLastSeenAt(InfrastructureCatalogOrigin.REAL))
                .thenReturn(LocalDateTime.ofInstant(NOW.minusSeconds(30), ZoneOffset.UTC));
        // T8：覆盖度分母走授权键集——本测试聚焦目录时间路径，覆盖为空集
        // （空集 → scanCoverage fail-closed 下发 null，不触 scan_state 断言仍成立）
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());

        InfrastructureResourceOptionsVO options = service.options(BOTH);

        assertEquals(NOW.minusSeconds(30), options.getCatalogUpdatedAt());
        verifyNoInteractions(scanStateMapper, providerRegistry, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void detailReturnsOnlyAuthorizedLocationsAndUsesPersistedNacosNamespaceName() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setNamespaceId("namespace-id");
        row.setNamespaceName("Namespace Display");
        row.setConfigGroup("DATABASE_GROUP");
        row.setDataId("mysql.yml");
        row.setSafeAttributes("{}");
        InfrastructureAllowedLocation allowed = allowed(row);
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(row.getSourceKey());
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        state.setLastAttemptAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        state.setLastSuccessAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        state.setDurationMillis(20L);
        state.setResourceCount(1);
        // 2026-11-21 波8 B3：退避到期时间透传（V4 既有 next_attempt_after 列）——
        // detail 的 scanStates 带出 HTTP 边界，前端据此显示「退避中，预计 N 分钟后」
        state.setNextAttemptAfter(
                LocalDateTime.ofInstant(NOW.plusSeconds(600), ZoneOffset.UTC));
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(state));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertEquals("Namespace Display",
                detail.getLocations().get(0).getNamespace());
        assertEquals("namespace-id",
                detail.getLocations().get(0).getNamespaceId());
        assertEquals("DATABASE_GROUP", detail.getLocations().get(0).getGroup());
        assertEquals("mysql.yml", detail.getLocations().get(0).getDataId());
        assertEquals("nacos-a", detail.getLocations().get(0).getRegistrationAlias());
        assertEquals("uat · nacos-a · mysql.yml",
                detail.getScanStates().get(0).getSourceDisplayName());
        // 波8 B3：nextAttemptAt 透传断言（库内 LocalDateTime 按 UTC 换算 Instant）
        assertEquals(NOW.plusSeconds(600),
                detail.getScanStates().get(0).getNextAttemptAt());
        verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.DETAIL, VIEW);
        verifyNoInteractions(providerRegistry, scannerRegistry, coordinator,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void environmentScopedDetailQueriesOnlyRequestedLocationSources() {
        InfrastructureResourceCatalog qa = row(
                InfrastructureProviderType.NACOS, "qa", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade", "nacos-qa", "mse-qa");
        InfrastructureAllowedLocation allowed = allowed(qa);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, qa.getResourceKey())).thenReturn(qa);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectLogicalFamilyLocationsByEnvironments(
                InfrastructureCatalogOrigin.REAL, qa.getLogicalFamilyKey(), qa.getResourceKey(),
                Collections.singletonList("qa"))).thenReturn(Collections.singletonList(qa));
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeysAndEnvironments(
                Collections.singletonList(qa.getSourceKey()), Collections.singletonList("qa")))
                .thenReturn(Collections.singletonList(relatedConnection("conn-qa", "qa orders", "NACOS")));

        InfrastructureResourceDetailVO detail = service.detail(
                qa.getResourceKey(), VIEW, Collections.singletonList("qa"));

        assertEquals(Collections.singletonList("qa"), detail.getResource().getEnvironments());
        assertEquals(Collections.singletonList("qa"),
                detail.getLocations().stream().map(InfrastructureResourceLocationVO::getEnvironment).toList());
        assertEquals(Collections.singletonList("conn-qa"),
                detail.getRelatedConnections().stream().map(value -> value.getId()).toList());
        verify(catalogMapper).selectLogicalFamilyLocationsByEnvironments(
                InfrastructureCatalogOrigin.REAL, qa.getLogicalFamilyKey(), qa.getResourceKey(),
                Collections.singletonList("qa"));
        verify(catalogMapper, never()).selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, qa.getLogicalFamilyKey(), qa.getResourceKey());
        verify(snapshotMapper).selectPublishedConnectionsBySourceKeysAndEnvironments(
                Collections.singletonList(qa.getSourceKey()), Collections.singletonList("qa"));
        verify(snapshotMapper, never()).selectPublishedConnectionsBySourceKeys(anyList());
    }

    @Test
    void detailReportsConsoleAndVerifyAllowedWhenPolicyPermits() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, BOTH);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertTrue(detail.getCapabilities().isConsoleLinkAllowed());
        assertNull(detail.getCapabilities().getConsoleLinkBlockReason());
        assertTrue(detail.getCapabilities().isVerifyAllowed());
        assertNull(detail.getCapabilities().getVerifyBlockReason());
    }

    @Test
    void detailMarksActionsNoPermissionWithoutConfigScope() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, VIEW);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertFalse(detail.getCapabilities().isConsoleLinkAllowed());
        assertEquals("NO_PERMISSION",
                detail.getCapabilities().getConsoleLinkBlockReason());
        assertFalse(detail.getCapabilities().isVerifyAllowed());
        assertEquals("NO_PERMISSION",
                detail.getCapabilities().getVerifyBlockReason());
        verify(policy, never()).allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), anySet());
        verify(policy, never()).allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.VERIFY), anySet());
    }

    // ──── 2026-11-22 V21 资源 owner/备注标注 ────

    @Test
    void detailCarriesOwnerAndNoteWhenResourceIsAnnotated() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, VIEW);
        service.setNoteMapper(noteMapper);
        InfrastructureResourceNote note = new InfrastructureResourceNote();
        note.setResourceKey(row.getResourceKey());
        note.setOwnerName("张三");
        note.setNote("交易核心库");
        when(noteMapper.getByKey(row.getResourceKey())).thenReturn(note);

        InfrastructureResourceDetailVO detail = service.detail(row.getResourceKey(), VIEW);

        assertEquals("张三", detail.getOwnerName());
        assertEquals("交易核心库", detail.getNote());
    }

    @Test
    void detailLeavesOwnerAndNoteNullWhenUnannotatedOrMapperMissing() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, VIEW);
        // 有 mapper、无标注行：缺席=null，不造默认
        service.setNoteMapper(noteMapper);
        when(noteMapper.getByKey(row.getResourceKey())).thenReturn(null);
        InfrastructureResourceDetailVO unannotated =
                service.detail(row.getResourceKey(), VIEW);
        assertNull(unannotated.getOwnerName());
        assertNull(unannotated.getNote());

        // mapper 未装配（窄构造用例）：同 null 降级，detail 其余字段不受影响
        service.setNoteMapper(null);
        InfrastructureResourceDetailVO degraded =
                service.detail(row.getResourceKey(), VIEW);
        assertNull(degraded.getOwnerName());
        assertNull(degraded.getNote());
        assertEquals("db-a", degraded.getResource().getResourceName());
    }

    /**
     * 2026-11-22 波14 W-J4（M1 缺口）：组 VO 透出 firstSeenAt（catalog 行
     * first_seen_at 的组聚合 = 组内 min）——「资源首次发现/资源年龄」此前无处可看。
     * 同一组数据上同时锁两个方向：firstSeenAt 取 min、lastSeenAt 取 max，
     * 合成「首次发现 ~ 最近活跃」时间窗。detail 的资源详情（resource 字段）同源透出。
     */
    @Test
    void detailExposesFirstSeenAtAsEarliestAndLastSeenAtAsLatestOfGroup() {
        InfrastructureResourceCatalog newer = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        InfrastructureResourceCatalog older = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-b");
        LocalDateTime olderFirst = LocalDateTime.of(2026, 9, 1, 0, 0);
        LocalDateTime newerFirst = LocalDateTime.of(2026, 10, 1, 0, 0);
        LocalDateTime olderLast = LocalDateTime.of(2026, 9, 2, 0, 0);
        LocalDateTime newerLast = LocalDateTime.of(2026, 10, 2, 0, 0);
        // 交叉赋值：两组时间的 min/max 落在不同行上，防止实现拿首行当聚合结果
        older.setFirstSeenAt(olderFirst);
        older.setLastSeenAt(olderLast);
        newer.setFirstSeenAt(newerFirst);
        newer.setLastSeenAt(newerLast);
        // 自写 stub 链（不用 stubLocatorDetailChain——它默认单行位置，二次覆写同一
        // stub 点会触发严格模式 unnecessary 误报）：两位置 + 每实例一条 allowed
        // （matchesAllowed 按 instanceId 精确匹配，单条会滤掉另一行）。
        when(catalogMapper.selectByResourceKey(
                runtime.origin(), newer.getResourceKey())).thenReturn(newer);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Arrays.asList(allowed(newer), allowed(older)));
        when(catalogMapper.selectLogicalFamilyLocations(
                runtime.origin(), newer.getLogicalFamilyKey(), newer.getResourceKey()))
                .thenReturn(Arrays.asList(newer, older));
        when(scanStateMapper.selectBySourceKeys(
                eq(runtime.origin()), anyList())).thenReturn(Collections.emptyList());

        InfrastructureResourceDetailVO detail = service.detail(newer.getResourceKey(), VIEW);

        assertEquals(olderFirst.toInstant(ZoneOffset.UTC),
                detail.getResource().getFirstSeenAt(), "首次发现=组内 min");
        assertEquals(newerLast.toInstant(ZoneOffset.UTC),
                detail.getResource().getLastSeenAt(), "最近活跃=组内 max");
    }

    /** 全组 first_seen_at 缺席（存量行无值）→ null，不造默认。 */
    @Test
    void detailLeavesFirstSeenAtNullWhenColumnAbsentOnEveryLocation() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, VIEW);

        InfrastructureResourceDetailVO detail = service.detail(row.getResourceKey(), VIEW);

        assertNull(detail.getResource().getFirstSeenAt(),
                "全组无 first_seen_at 时保持 null，不造默认");
    }

    @Test
    void getNoteReturnsBlankFieldsForUnannotatedResource() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubNoteTargetChain(row, VIEW);
        service.setNoteMapper(noteMapper);
        when(noteMapper.getByKey(row.getResourceKey())).thenReturn(null);

        InfrastructureResourceNoteVO vo = service.getNote(row.getResourceKey(), VIEW);

        assertEquals(row.getResourceKey(), vo.getResourceKey());
        assertNull(vo.getOwnerName(), "未标注不是 404，是全 null 字段的合法业务态");
        assertNull(vo.getNote());
        assertNull(vo.getUpdatedBy());
        assertNull(vo.getUpdatedAt());
    }

    @Test
    void getNoteIsRejectedWithoutViewScope() {
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.getNote(repeat('a', 64),
                        new InfrastructureAccessScope(false, false)));
        verifyNoInteractions(noteMapper);
    }

    @Test
    void upsertNoteIsRejectedWithoutConfigScope() {
        // 写权语义与 verify/live-search 同族：VIEW-only 越权写 → 403，不触 mapper
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.upsertNote(repeat('a', 64), "张三", null, VIEW));
        verifyNoInteractions(noteMapper);
    }

    @Test
    void upsertNoteRoundTripsWithOperatorFromSecurityContext() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubNoteTargetChain(row, BOTH);
        service.setNoteMapper(noteMapper);
        service.setSecurityContext(securityContext);
        when(securityContext.currentUser()).thenReturn(
                new io.github.dengmeiluan.infra.spi.InfraUser(7L, "op-zhang",
                        java.util.Collections.singleton("infra:resource-locator:config")));
        InfrastructureResourceNote saved = new InfrastructureResourceNote();
        saved.setResourceKey(row.getResourceKey());
        saved.setOwnerName("张三");
        saved.setNote("交易核心库");
        saved.setUpdatedBy("op-zhang");
        saved.setUpdatedAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        when(noteMapper.getByKey(row.getResourceKey())).thenReturn(saved);

        InfrastructureResourceNoteVO vo = service.upsertNote(
                row.getResourceKey(), " 张三 ", " 交易核心库 ", BOTH);

        // 写入行：trim 归一 + 操作人只来自安全上下文（签名上无口子自带）
        ArgumentCaptor<InfrastructureResourceNote> captured =
                ArgumentCaptor.forClass(InfrastructureResourceNote.class);
        verify(noteMapper).upsert(captured.capture());
        assertEquals(row.getResourceKey(), captured.getValue().getResourceKey());
        assertEquals("张三", captured.getValue().getOwnerName());
        assertEquals("交易核心库", captured.getValue().getNote());
        assertEquals("op-zhang", captured.getValue().getUpdatedBy());
        // 出参：回读落库行
        assertEquals("张三", vo.getOwnerName());
        assertEquals("交易核心库", vo.getNote());
        assertEquals("op-zhang", vo.getUpdatedBy());
        assertEquals(NOW, vo.getUpdatedAt());
    }

    @Test
    void upsertNoteRejectsUnknownResourceBeforeWriting() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        when(catalogMapper.selectByResourceKey(
                runtime.origin(), row.getResourceKey())).thenReturn(null);
        service.setNoteMapper(noteMapper);

        assertCode(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                () -> service.upsertNote(row.getResourceKey(), "张三", null, BOTH));
        verify(noteMapper, never()).upsert(any());
    }

    @Test
    void upsertNoteRejectsOversizedOwnerText() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubNoteTargetChain(row, BOTH);
        service.setNoteMapper(noteMapper);

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.upsertNote(row.getResourceKey(),
                        repeat('张', 129), null, BOTH));
        verify(noteMapper, never()).upsert(any());
    }

    @Test
    void searchDecoratesOwnerNamesFromOneBatchNoteLookup() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(row));
        service.setNoteMapper(noteMapper);
        InfrastructureResourceNote note = new InfrastructureResourceNote();
        note.setResourceKey(row.getResourceKey());
        note.setOwnerName("张三");
        when(noteMapper.getByKeys(anyList())).thenReturn(Collections.singletonList(note));

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        assertEquals(1, result.getRecords().size());
        assertEquals("张三", result.getRecords().get(0).getOwnerName(),
                "页内 resourceKey 批查 note 后应换带 owner 的副本");
    }

    @Test
    void searchKeepsListingWhenNoteLookupFails() {
        InfrastructureResourceQuery query = query();
        query.setKeyword("orders");
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(docMapper.selectPage(eq(InfrastructureCatalogOrigin.REAL), anyString(),
                anyString(), anyInt(), anyInt(), anyList(), anyList()))
                .thenReturn(Collections.singletonList(docOf(row.getResourceKey())));
        when(docMapper.count(eq(InfrastructureCatalogOrigin.REAL), anyString(), anyList(), anyList()))
                .thenReturn(1L);
        when(catalogMapper.selectActivePositionsByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), anyList(), anyList()))
                .thenReturn(Collections.singletonList(row));
        service.setNoteMapper(noteMapper);
        when(noteMapper.getByKeys(anyList()))
                .thenThrow(new RuntimeException("note table unavailable"));

        PageResult<InfrastructureResourceGroupVO> result = service.search(query, BOTH);

        // 负责人是增强列：查挂降级集体缺席，不拖垮列表本体
        assertEquals(1, result.getRecords().size());
        assertNull(result.getRecords().get(0).getOwnerName());
    }

    @Test
    void detailCarriesConnectionHealthKeyedByRegistrationAlias() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setDataId("mysql.yml");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedRecordsByDataIds(
                Collections.singletonList("mysql.yml")))
                .thenReturn(Collections.singletonList(healthRecord(
                        "mysql.yml", "conn-a", "DEGRADED",
                        "来源当前不可达，可保留最近成功快照并稍后重试", "RETRY_VERIFY")));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertEquals(1, detail.getLocationHealth().size());
        InfrastructureResourceLocationHealthVO health =
                detail.getLocationHealth().get(0);
        // alias 是出参键：前端 ConnectionVO 无该字段，配对只能在服务端完成。
        assertEquals("nacos-a", health.getRegistrationAlias());
        // 四态原样透传，不在服务端折叠成布尔。
        assertEquals("DEGRADED", health.getHealthState());
        assertEquals("来源当前不可达，可保留最近成功快照并稍后重试",
                health.getHealthReasonText());
        // 动作文案不落库，由文案层从动作码现算。
        assertEquals("重试连通", health.getHealthNextActionLabel());
    }

    @Test
    void detailNeverLeaksCredentialFieldsThroughHealthPayload() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setDataId("mysql.yml");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        // 原因文案刻意选不含 password/secret 字面量的一条：否则「文案本身提到字段名」
        // 会把泄漏断言变成假阳性，断言就测不出真泄漏了。
        InfrastructureConnectionSnapshotRecord record = healthRecord(
                "mysql.yml", "conn-a", "BLOCKED",
                "来源当前不可达，可保留最近成功快照并稍后重试", "RETRY_VERIFY");
        record.setRecordJson("{\"password\":\"s3cret\",\"secret\":\"s3cret\"}");
        when(snapshotMapper.selectPublishedRecordsByDataIds(anyList()))
                .thenReturn(Collections.singletonList(record));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        // 铁律②：可写/凭据字段永不出现在前端载荷。
        for (InfrastructureResourceLocationHealthVO health : detail.getLocationHealth()) {
            assertFalse(health.toString().contains("password"));
            assertFalse(health.toString().contains("secret"));
            assertFalse(health.toString().contains("s3cret"));
        }
    }

    @Test
    void detailSurfacesWorstHealthStateWhenOneDataIdHostsManyConnections() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setDataId("mysql.yml");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        // 一个 dataId 可登记多条连接（1.0.16 位置级查找连接返回集合即为此）。
        // SQL 的 ORDER BY 把最坏态排到首行，首行优先的去重才能保证真故障不被
        // 健康兄弟行掩盖；若返回顺序无序，本断言会随机翻面。
        when(snapshotMapper.selectPublishedRecordsByDataIds(anyList()))
                .thenReturn(Arrays.asList(
                        healthRecord("mysql.yml", "conn-blocked", "BLOCKED",
                                "凭据里缺 password 字段，连接串拼不出来",
                                "COMPLETE_CREDENTIAL"),
                        healthRecord("mysql.yml", "conn-healthy", "HEALTHY",
                                null, "NONE")));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertEquals(1, detail.getLocationHealth().size());
        assertEquals("BLOCKED", detail.getLocationHealth().get(0).getHealthState());
    }

    @Test
    void detailOmitsHealthWhenSnapshotMapperAbsent() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setDataId("mysql.yml");
        stubLocatorDetailChain(row, VIEW);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertTrue(detail.getLocationHealth().isEmpty());
    }

    // ── 2026-11-21 波10 R184：资源→连接反查 relatedConnections ──────────────────

    @Test
    void detailCarriesRelatedConnectionsFromSourceKeys() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        // 一个 source 可对应多条连接（V14 判例）：全部列出（row 默认 sourceKey=b*64）
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(
                Collections.singletonList(repeat('b', 64))))
                .thenReturn(Arrays.asList(
                        relatedConnection("conn-a", "uat 订单库", "NACOS"),
                        relatedConnection("conn-b", "uat 订单库（只读）", "NACOS")));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertEquals(2, detail.getRelatedConnections().size());
        assertEquals("conn-a", detail.getRelatedConnections().get(0).getId());
        assertEquals("uat 订单库", detail.getRelatedConnections().get(0).getName());
        assertEquals("NACOS", detail.getRelatedConnections().get(0).getProvider());
        assertEquals("conn-b", detail.getRelatedConnections().get(1).getId());
    }

    @Test
    void detailDeduplicatesRelatedConnectionsByConnectionId() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(anyList()))
                .thenReturn(Arrays.asList(
                        relatedConnection("conn-a", "uat 订单库", "NACOS"),
                        relatedConnection("conn-a", "uat 订单库", "NACOS")));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertEquals(1, detail.getRelatedConnections().size(),
                "同一 connection_id 去重（防御重复行）");
    }

    @Test
    void detailTreatsEmptyRelatedConnectionsAsNoReference() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(anyList()))
                .thenReturn(Collections.emptyList());

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        // null 与空集是两件事（V14 resourceCount 同款契约）：
        // 空集 = 查过了、确实没有连接引用该资源——前端显示「无关联连接」
        assertNotNull(detail.getRelatedConnections());
        assertTrue(detail.getRelatedConnections().isEmpty());
    }

    @Test
    void detailNullsRelatedConnectionsWhenSnapshotMapperAbsent() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        // 不注入 snapshotMapper（窄构造用例）：反查不可得 → null（前端不渲染连接区）

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertNull(detail.getRelatedConnections(),
                "null=反查不可得，不是「没有引用」——一视同仁当空集是把没查到伪装成没有");
    }

    @Test
    void detailNullsRelatedConnectionsWhenLookupDegrades() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(anyList()))
                .thenThrow(new RuntimeException("snapshot store down"));

        // 降级不拖垮 detail 主干（facetOrDegrade 同判例）：反查 null，其余字段照常
        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        assertNull(detail.getRelatedConnections());
        assertNotNull(detail.getResource());
        assertEquals(1, detail.getLocations().size());
    }

    @Test
    void relatedConnectionsRowCarriesNoCredentialFields() {
        // 铁律②（detailNeverLeaksCredentialFieldsThroughHealthPayload 同款）：
        // 反查行只有 id/name/provider 三字段——detail VO 若被 MCP 面序列化带出，
        // 本行不构成凭据旁路。
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(anyList()))
                .thenReturn(Collections.singletonList(
                        relatedConnection("conn-a", "uat 订单库", "NACOS")));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), VIEW);

        String rowText = detail.getRelatedConnections().get(0).toString();
        assertFalse(rowText.contains("password"));
        assertFalse(rowText.contains("secret"));
    }

    @Test
    void detailLookupDegradeWarnMasksCredentialShapedMessage() {
        // 2026-11-21 波10 P2-7：降级 warn 此前直拼 ex.toString()——message 呈凭据形态
        // （MySQL 拒绝形态）时整条进日志；收口到 maskCredentialShaped（同族站点同款）。
        // ListAppender 抓真实日志行（判例同 McpKeyAdminControllerTest）。
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        stubLocatorDetailChain(row, VIEW);
        service.setSnapshotMapper(snapshotMapper);
        when(snapshotMapper.selectPublishedConnectionsBySourceKeys(anyList()))
                .thenThrow(new RuntimeException(
                        "Access denied for user 'root'@'10.0.0.1' (using password: YES)"));

        ch.qos.logback.classic.Logger serviceLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                        InfrastructureResourceLocatorServiceImpl.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        serviceLogger.addAppender(appender);
        ch.qos.logback.classic.Level previousLevel = serviceLogger.getLevel();
        serviceLogger.setLevel(ch.qos.logback.classic.Level.INFO);
        try {
            InfrastructureResourceDetailVO detail =
                    service.detail(row.getResourceKey(), VIEW);
            assertNull(detail.getRelatedConnections(), "降级行为不变：反查 null");

            String degradeLog = null;
            for (ch.qos.logback.classic.spi.ILoggingEvent event : appender.list) {
                if (event.getFormattedMessage().contains("反查关联连接降级")) {
                    degradeLog = event.getFormattedMessage();
                    break;
                }
            }
            assertNotNull(degradeLog, "降级 warn 必须存在");
            assertFalse(degradeLog.contains("using password: YES"),
                    "凭据形态文案不得进日志（应整值 ***），实际=" + degradeLog);
            assertTrue(degradeLog.contains("***"),
                    "凭据形态文案整值打码，实际=" + degradeLog);
            assertTrue(degradeLog.contains("java.lang.RuntimeException"),
                    "异常类名保留（排障定位用），实际=" + degradeLog);
        } finally {
            serviceLogger.detachAppender(appender);
            serviceLogger.setLevel(previousLevel);
        }
    }

    private static InfrastructureRelatedConnectionProjection relatedConnection(
            String connectionId, String connectionName, String providerType) {
        InfrastructureRelatedConnectionProjection projection =
                new InfrastructureRelatedConnectionProjection();
        projection.setConnectionId(connectionId);
        projection.setConnectionName(connectionName);
        projection.setProviderType(providerType);
        return projection;
    }

    private static InfrastructureConnectionSnapshotRecord healthRecord(
            String dataId, String connectionId, String healthState,
            String healthReasonText, String healthNextAction) {
        InfrastructureConnectionSnapshotRecord record =
                new InfrastructureConnectionSnapshotRecord();
        record.setDataId(dataId);
        record.setConnectionId(connectionId);
        record.setHealthState(healthState);
        record.setHealthReasonText(healthReasonText);
        record.setHealthNextAction(healthNextAction);
        return record;
    }

    @Test
    void detailMarksActionsProdRestrictedWhenProductionPolicyRejects() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "prod",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, BOTH);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        // DETAIL 主链（浏览动作）放行：生产资源可观观测，仅动作门拒绝
        org.mockito.Mockito.doNothing()
                .when(policy).requireProductionLocation(
                        row, InfrastructureCatalogAction.DETAIL, BOTH);
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireProductionLocation(
                        row, InfrastructureCatalogAction.CONSOLE_LINK, BOTH);
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireProductionLocation(
                        row, InfrastructureCatalogAction.VERIFY, BOTH);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertFalse(detail.getCapabilities().isConsoleLinkAllowed());
        assertEquals("PROD_RESTRICTED",
                detail.getCapabilities().getConsoleLinkBlockReason());
        assertFalse(detail.getCapabilities().isVerifyAllowed());
        assertEquals("PROD_RESTRICTED",
                detail.getCapabilities().getVerifyBlockReason());
    }

    @Test
    void detailMarksConsoleLinkProviderUnsupportedForNacosButKeepsVerify() {
        InfrastructureResourceCatalog row = nacosTableRow();
        stubLocatorDetailChain(row, BOTH);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertFalse(detail.getCapabilities().isConsoleLinkAllowed());
        assertEquals("PROVIDER_UNSUPPORTED",
                detail.getCapabilities().getConsoleLinkBlockReason());
        assertTrue(detail.getCapabilities().isVerifyAllowed());
        assertNull(detail.getCapabilities().getVerifyBlockReason());
    }

    @Test
    void detailExposesTopicConfigDefinitionKindForKafkaTopic() {
        // 1.0.6 定义区能力位：KAFKA TOPIC → TOPIC_CONFIG（前端据此渲染「配置定义」Tab）
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-a", "mse-kafka");
        stubLocatorDetailChain(row, BOTH);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertEquals("TOPIC_CONFIG", detail.getCapabilities().getDefinitionKind());
    }

    @Test
    void detailExposesIndexMappingDefinitionKindForEsIndex() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INDEX, "orders-2026", null,
                "es-a", "mse-es");
        stubLocatorDetailChain(row, BOTH);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertEquals("INDEX_MAPPING", detail.getCapabilities().getDefinitionKind());
    }

    @Test
    void detailExposesNoDefinitionKindForRocketMqTopic() {
        // 核心场景：ROCKETMQ TOPIC 无配置定义实现——definitionKind=null，前端不出死 Tab
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "aigc-task", null,
                "rocketmq-a", "mse-rocketmq");
        stubLocatorDetailChain(row, BOTH);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertNull(detail.getCapabilities().getDefinitionKind());
    }

    @Test
    void detailMarksVerifyProviderUnsupportedForSelfHosted() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.SELF_HOSTED, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders-created", null,
                "rocket-local", "instance-local");
        stubLocatorDetailChain(row, BOTH);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertTrue(detail.getCapabilities().isConsoleLinkAllowed());
        assertNull(detail.getCapabilities().getConsoleLinkBlockReason());
        assertFalse(detail.getCapabilities().isVerifyAllowed());
        assertEquals("PROVIDER_UNSUPPORTED",
                detail.getCapabilities().getVerifyBlockReason());
    }

    @Test
    void detailMarksActionsSourceDisabledOnE2eRuntime() {
        useE2eRuntime();
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        stubLocatorDetailChain(row, BOTH);

        InfrastructureResourceDetailVO detail =
                service.detail(row.getResourceKey(), BOTH);

        assertFalse(detail.getCapabilities().isConsoleLinkAllowed());
        assertEquals("SOURCE_DISABLED",
                detail.getCapabilities().getConsoleLinkBlockReason());
        assertFalse(detail.getCapabilities().isVerifyAllowed());
        assertEquals("SOURCE_DISABLED",
                detail.getCapabilities().getVerifyBlockReason());
    }

    @Test
    void tableMetadataLoadsOneAuthorizedStructureVariantWithoutChangingDirectoryDetail()
            throws Exception {
        InfrastructureResourceCatalog row = nacosTableRow();
        String fingerprint = repeat('d', 64);
        row.setLogicalFamilyKey(repeat('c', 64));
        row.setStructureFingerprint(fingerprint);
        InfrastructureResourceScanState state = validLocatorState(row);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        InfrastructureTableMetadataVO expected = new InfrastructureTableMetadataVO(
                row.getResourceName(), row.getEnvironment(), row.getProviderType(),
                row.getInstanceId(), row.getInstanceName(), row.getParentPath(), NOW,
                "\u8ba2\u5355\u4e3b\u8868",
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, 19, 0,
                        false, null, 1, false, true, "\u4e3b\u952e")),
                Collections.singletonList(new InfrastructureTableIndexVO(
                        "PRIMARY", true, true,
                        Collections.singletonList("id"),
                        Collections.singletonList(null))));
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(state));
        when(scannerRegistry.require(row.getProductType())).thenReturn(scanner);
        when(scanner.tableMetadata(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class))).thenReturn(expected);

        InfrastructureTableMetadataVO metadata = service.tableMetadata(
                row.getResourceKey(), fingerprint.substring(0, 12), VIEW);

        assertEquals(expected, metadata);
        String json = new ObjectMapper().findAndRegisterModules()
                .writeValueAsString(metadata).toLowerCase(Locale.ROOT);
        // 2.0.53 第八轮："default" 起合法——用户诉求默认值可见（DDL 同样下发
        // DEFAULT 子句），仅连接凭据三类仍然脱敏
        for (String forbidden : Arrays.asList(
                "expression",
                "endpoint", "username", "password")) {
            assertFalse(json.contains(forbidden), forbidden);
        }
        // 1.0.5 语义更新：ddl 是合法字段（本用例未供值 → NON_NULL 不下发，断言精确字段名形态）
        assertFalse(json.contains("\"ddl\":"), "null ddl must be omitted from json");
        assertTrue(json.contains("tablecomment"), "tableComment");
        verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.DETAIL, VIEW);
        verify(scanner).tableMetadata(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void topicConfigsDelegateToScannerForAuthorizedTopic() {
        // 1.0.5 定义区：TOPIC 资源 + 权限链全通 → 透传 scanner 的定义文本
        InfrastructureResourceCatalog topic = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-a", "mse-kafka");
        // verificationSource → nacosLocator 需要完整 Nacos 坐标四件套
        topic.setNamespaceId("namespace-id");
        topic.setNamespaceName("Namespace Display");
        topic.setConfigGroup("MESSAGING_GROUP");
        topic.setDataId("kafka.yml");
        setComputedSourceKey(topic);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, topic.getResourceKey())).thenReturn(topic);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(topic)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                topic.getLogicalFamilyKey(), topic.getResourceKey()))
                .thenReturn(Collections.singletonList(topic));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(topic.getSourceKey())))
                .thenReturn(Collections.singletonList(kafkaLocatorState(topic)));
        when(scannerRegistry.require(InfrastructureProductType.KAFKA)).thenReturn(scanner);
        when(scanner.topicConfigs(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class)))
                .thenReturn(new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                        "retention.ms = 604800000"));

        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO definition =
                service.topicConfigs(topic.getResourceKey(), VIEW);

        assertEquals("retention.ms = 604800000", definition.getDefinitionText());
        verify(scanner).topicConfigs(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void topicConfigsRejectNonTopicResourcesBeforeScannerLookup() {
        InfrastructureResourceCatalog table = nacosTableRow();
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, table.getResourceKey())).thenReturn(table);

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.topicConfigs(table.getResourceKey(), VIEW));
        verifyNoInteractions(scannerRegistry);
    }

    @Test
    void topicConfigsRejectUnauthorizedLocations() {
        InfrastructureResourceCatalog topic = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-a", "mse-kafka");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, topic.getResourceKey())).thenReturn(topic);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.emptyList());

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.topicConfigs(topic.getResourceKey(), VIEW));
        verifyNoInteractions(scannerRegistry);
    }

    @Test
    void topicConfigsTranslateUnsupportedScannerToDomainCode() {
        // 1.0.6：scanner 未覆写 topicConfigs（接口默认 UnsupportedOperationException）时，
        // service 必须翻译为 UNSUPPORTED_RESOURCE_TYPE 域码——不得裸 500。
        // 实证：本地 ROCKETMQ topic aigc-task 调 topic-config 返回 code=500 data=null。
        InfrastructureResourceCatalog topic = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "aigc-task", null,
                "rocketmq-a", "mse-rocketmq");
        topic.setNamespaceId("namespace-id");
        topic.setNamespaceName("Namespace Display");
        topic.setConfigGroup("MESSAGING_GROUP");
        topic.setDataId("rocketmq.yml");
        setComputedSourceKey(topic);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, topic.getResourceKey())).thenReturn(topic);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(topic)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                topic.getLogicalFamilyKey(), topic.getResourceKey()))
                .thenReturn(Collections.singletonList(topic));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(topic.getSourceKey())))
                .thenReturn(Collections.singletonList(kafkaLocatorState(topic)));
        when(scannerRegistry.require(InfrastructureProductType.ROCKETMQ)).thenReturn(scanner);
        when(scanner.topicConfigs(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class)))
                .thenThrow(new UnsupportedOperationException());

        assertCode(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE,
                () -> service.topicConfigs(topic.getResourceKey(), VIEW));
    }

    @Test
    void indexMappingTranslateUnsupportedScannerToDomainCode() {
        // 1.0.6 对称防御：indexMapping 遇未覆写 scanner 同样翻译域码（不得裸 500）
        InfrastructureResourceCatalog index = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INDEX, "orders-2026", null,
                "es-nacos", "mse-es");
        index.setNamespaceId("namespace-id");
        index.setNamespaceName("Namespace Display");
        index.setConfigGroup("SEARCH_GROUP");
        index.setDataId("es.yml");
        setComputedSourceKey(index);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, index.getResourceKey())).thenReturn(index);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(index)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                index.getLogicalFamilyKey(), index.getResourceKey()))
                .thenReturn(Collections.singletonList(index));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(index.getSourceKey())))
                .thenReturn(Collections.singletonList(searchLocatorState(index)));
        when(scannerRegistry.require(InfrastructureProductType.ELASTICSEARCH))
                .thenReturn(scanner);
        when(scanner.indexMapping(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class)))
                .thenThrow(new UnsupportedOperationException());

        assertCode(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE,
                () -> service.indexMapping(index.getResourceKey(), VIEW));
    }

    @Test
    void indexMappingDelegatesToScannerForAuthorizedIndex() {
        // 1.0.5 定义区：ES INDEX + 权限链全通 → 透传 mapping 原文（NACOS 链 SEARCH 类目）
        InfrastructureResourceCatalog index = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INDEX, "orders-2026", null,
                "es-nacos", "mse-es");
        index.setNamespaceId("namespace-id");
        index.setNamespaceName("Namespace Display");
        index.setConfigGroup("SEARCH_GROUP");
        index.setDataId("es.yml");
        setComputedSourceKey(index);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, index.getResourceKey())).thenReturn(index);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(index)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                index.getLogicalFamilyKey(), index.getResourceKey()))
                .thenReturn(Collections.singletonList(index));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(index.getSourceKey())))
                .thenReturn(Collections.singletonList(searchLocatorState(index)));
        when(scannerRegistry.require(InfrastructureProductType.ELASTICSEARCH))
                .thenReturn(scanner);
        when(scanner.indexMapping(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class)))
                .thenReturn(new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                        "{\"mappings\":{}}"));

        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO definition =
                service.indexMapping(index.getResourceKey(), VIEW);

        assertEquals("{\"mappings\":{}}", definition.getDefinitionText());
        verify(scanner).indexMapping(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void tableMetadataRejectsNonTableAndWrongVariantBeforeScannerLookup() {
        InfrastructureResourceCatalog topic = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, topic.getResourceKey())).thenReturn(topic);

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.tableMetadata(topic.getResourceKey(), repeat('a', 12), VIEW));

        InfrastructureResourceCatalog table = nacosTableRow();
        table.setLogicalFamilyKey(repeat('c', 64));
        table.setStructureFingerprint(repeat('d', 64));
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, table.getResourceKey())).thenReturn(table);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(table)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                table.getLogicalFamilyKey(), table.getResourceKey()))
                .thenReturn(Collections.singletonList(table));

        assertCode(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                () -> service.tableMetadata(
                        table.getResourceKey(), repeat('e', 12), VIEW));
        verifyNoInteractions(scannerRegistry);
    }

    @Test
    void tableMetadataAcceptsUnfingerprintedPlaceholderForNullFingerprintRows() {
        // 缺陷修复：detail 契约把无指纹行归入 "unfingerprinted" 变体，前端 auto-select
        // 后调 table-metadata 必撞 INVALID_REQUEST（requireStructureVariantId 只认
        // 12 位 hex）。占位变体应匹配无指纹 location 并正常透传 metadata。
        InfrastructureResourceCatalog row = nacosTableRow();
        row.setLogicalFamilyKey(repeat('c', 64));
        row.setStructureFingerprint(null);
        InfrastructureResourceScanState state = validLocatorState(row);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        InfrastructureTableMetadataVO expected = new InfrastructureTableMetadataVO(
                row.getResourceName(), row.getEnvironment(), row.getProviderType(),
                row.getInstanceId(), row.getInstanceName(), row.getParentPath(), NOW,
                "订单主表",
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, 19, 0,
                        false, null, 1, false, true, "主键")),
                Collections.singletonList(new InfrastructureTableIndexVO(
                        "PRIMARY", true, true,
                        Collections.singletonList("id"),
                        Collections.singletonList(null))));
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(state));
        when(scannerRegistry.require(row.getProductType())).thenReturn(scanner);
        when(scanner.tableMetadata(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class))).thenReturn(expected);

        InfrastructureTableMetadataVO metadata = service.tableMetadata(
                row.getResourceKey(), "unfingerprinted", VIEW);

        assertEquals(expected, metadata);
        verify(scanner).tableMetadata(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void tableMetadataUnfingerprintedPlaceholderSkipsFingerprintedRows() {
        // 占位变体撞上「组内全有指纹」的行 → 无匹配 → RESOURCE_NOT_FOUND（不谎报、
        // 不倒退成全匹配）——占位语义必须与 structureVariants 分组口径严格对偶。
        InfrastructureResourceCatalog table = nacosTableRow();
        table.setLogicalFamilyKey(repeat('c', 64));
        table.setStructureFingerprint(repeat('d', 64));
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, table.getResourceKey())).thenReturn(table);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(table)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                table.getLogicalFamilyKey(), table.getResourceKey()))
                .thenReturn(Collections.singletonList(table));

        assertCode(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                () -> service.tableMetadata(
                        table.getResourceKey(), "unfingerprinted", VIEW));
        verifyNoInteractions(scannerRegistry);
    }

    @Test
    void tableMetadataFailsOverToReachableLocationWhenFirstSourceDead() {
        // 产线实锤（2026-08-14 对拍）：mix_trade_flow 组内 4 条 location，首条指向
        // 已删除的 price 库 → 单选代表源即 500 RESOURCE_NOT_FOUND，尽管其余源可达。
        // 详情链必须按候选序 fail-over：首源失败（源侧错误）→ 自动试下一条。
        InfrastructureResourceCatalog dead = nacosTableRow();
        dead.setLogicalFamilyKey(repeat('c', 64));
        dead.setStructureFingerprint(null);
        dead.setResourceKey(repeat('d', 64));
        dead.setRegistrationAlias("price-conn");
        dead.setDataId("polarpg_price_conn.properties");
        setComputedSourceKey(dead);
        InfrastructureResourceCatalog alive = nacosTableRow();
        alive.setLogicalFamilyKey(repeat('c', 64));
        alive.setStructureFingerprint(null);
        alive.setResourceKey(repeat('e', 64));
        alive.setRegistrationAlias("general-conn");
        alive.setDataId("polarpg_general_conn.properties");
        setComputedSourceKey(alive);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        InfrastructureTableMetadataVO expected = new InfrastructureTableMetadataVO(
                alive.getResourceName(), alive.getEnvironment(), alive.getProviderType(),
                alive.getInstanceId(), alive.getInstanceName(), alive.getParentPath(), NOW,
                null,
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, 19, 0,
                        false, null, 1, false, true, null)),
                Collections.emptyList());
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, dead.getResourceKey())).thenReturn(dead);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Arrays.asList(allowed(dead), allowed(alive)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                dead.getLogicalFamilyKey(), dead.getResourceKey()))
                .thenReturn(Arrays.asList(dead, alive));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(dead.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(dead)));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(alive.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(alive)));
        when(scannerRegistry.require(dead.getProductType())).thenReturn(scanner);
        when(scanner.tableMetadata(
                argThat(s -> s != null && "price-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class)))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
        when(scanner.tableMetadata(
                argThat(s -> s != null && "general-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class)))
                .thenReturn(expected);

        InfrastructureTableMetadataVO metadata = service.tableMetadata(
                dead.getResourceKey(), "unfingerprinted", VIEW);

        assertEquals(expected, metadata);
        verify(scanner).tableMetadata(
                argThat(s -> s != null && "price-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class));
        verify(scanner).tableMetadata(
                argThat(s -> s != null && "general-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void tableMetadataAllCandidatesDeadReportsLastSourceError() {
        // 全部候选源失效 → 抛最后候选的错误（不谎报、不静默），每条都试过。
        InfrastructureResourceCatalog dead = nacosTableRow();
        dead.setLogicalFamilyKey(repeat('c', 64));
        dead.setStructureFingerprint(null);
        dead.setResourceKey(repeat('d', 64));
        dead.setRegistrationAlias("price-conn");
        dead.setDataId("polarpg_price_conn.properties");
        setComputedSourceKey(dead);
        InfrastructureResourceCatalog dead2 = nacosTableRow();
        dead2.setLogicalFamilyKey(repeat('c', 64));
        dead2.setStructureFingerprint(null);
        dead2.setResourceKey(repeat('f', 64));
        dead2.setRegistrationAlias("tool-conn");
        dead2.setDataId("polarpg_tool_conn.properties");
        setComputedSourceKey(dead2);
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, dead.getResourceKey())).thenReturn(dead);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Arrays.asList(allowed(dead), allowed(dead2)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                dead.getLogicalFamilyKey(), dead.getResourceKey()))
                .thenReturn(Arrays.asList(dead, dead2));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(dead.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(dead)));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(dead2.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(dead2)));
        when(scannerRegistry.require(dead.getProductType())).thenReturn(scanner);
        when(scanner.tableMetadata(
                argThat(s -> s != null && "price-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class)))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE));
        when(scanner.tableMetadata(
                argThat(s -> s != null && "tool-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class)))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));

        assertCode(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                () -> service.tableMetadata(dead.getResourceKey(), "unfingerprinted", VIEW));
        verify(scanner).tableMetadata(
                argThat(s -> s != null && "price-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class));
        verify(scanner).tableMetadata(
                argThat(s -> s != null && "tool-conn".equals(s.getRegistrationAlias())),
                any(InfrastructureVerificationTarget.class));
    }

    @Test
    void detailExposesNacosCoordinatesForProductionObservationLocations() {
        // 2.0.26：prod 只读观测政策(2.0.10 放行)下,Nacos 坐标(ns/group/dataId)应随位置
        // 透出——旧序列化守卫把 prod 一律置 null,是"prod 不透出"时代的残留,曾致
        // 19 个审计 L2 失败(api 侧坐标缺字段而 db 全有)。写入权限凭据仍由凭据交付
        // 链控制,坐标本身是安全元数据。
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "prod",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", null,
                "aliyun-prod", "mse-x");
        row.setNamespaceId("prd");
        row.setNamespaceName("prd");
        row.setConfigGroup("public");
        row.setDataId("mysql_third_conn.properties");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));

        InfrastructureResourceLocationVO location = service
                .detail(row.getResourceKey(), VIEW).getLocations().get(0);

        assertEquals("prd", location.getNamespaceId());
        assertEquals("prd", location.getNamespace());
        assertEquals("public", location.getGroup());
        assertEquals("mysql_third_conn.properties", location.getDataId());
    }

    @Test
    void detailCropsNacosOnlyFieldsForEveryNonNacosLocation() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-a", "instance-a");
        row.setNamespaceId("conflicting-id");
        row.setNamespaceName("Conflicting Namespace");
        row.setConfigGroup("conflicting-group");
        row.setDataId("conflicting-data");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));

        InfrastructureResourceLocationVO location = service
                .detail(row.getResourceKey(), VIEW).getLocations().get(0);

        assertEquals(null, location.getNamespaceId());
        assertEquals(null, location.getNamespace());
        assertEquals(null, location.getGroup());
        assertEquals(null, location.getDataId());
    }

    @Test
    void revokedRegistrationRejectsDetailBeforeGroupOrExternalWork() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID))
                .when(policy).requireProductionLocation(
                        row, InfrastructureCatalogAction.DETAIL, VIEW);

        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> service.detail(row.getResourceKey(), VIEW));

        verify(catalogMapper, never()).selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                row.getLogicalFamilyKey(), row.getResourceKey());
        verifyNoInteractions(scanStateMapper, providerRegistry, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder,
                selfHostedLinkBuilder);
    }

    @Test
    void verifyResourceOnlyUsesThePersistedAliyunRouteAndRecordsFound() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "instance-a", null,
                "rds-a", "instance-a");
        setComputedSourceKey(row);
        InfrastructureResourceVerifyRequest request = verifyRequest(
                row.getResourceKey(), InfrastructureVerifyScope.RESOURCE_ONLY);
        InfrastructureVerificationResult found = verificationResult(
                row, InfrastructureVerificationStatus.FOUND, null);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(coordinator.verify(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY))).thenReturn(found);

        InfrastructureResourceVerifyVO result = service.verify(request, BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(0, result.getTimeoutCount());
        assertEquals(null, result.getErrorCode());
        assertEquals(NOW, result.getVerifiedAt());
        ArgumentCaptor<InfrastructureSource> source =
                ArgumentCaptor.forClass(InfrastructureSource.class);
        ArgumentCaptor<InfrastructureVerificationTarget> target =
                ArgumentCaptor.forClass(InfrastructureVerificationTarget.class);
        verify(coordinator).verify(source.capture(), target.capture(),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY));
        assertEquals(row.getSourceKey(), source.getValue().getSourceKey());
        assertEquals(row.getProviderType(), source.getValue().getProviderType());
        assertEquals(row.getResourceKey(), target.getValue().getResourceKey());
        assertEquals(row.getProductType(), target.getValue().getProductType());
        assertEquals(row.getResourceType(), target.getValue().getResourceType());
        assertEquals(row.getResourceName(), target.getValue().getResourceName());
        assertEquals(row.getParentPath(), target.getValue().getParentPath());
        InOrder order = inOrder(policy, coordinator);
        order.verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.VERIFY, BOTH);
        order.verify(coordinator).verify(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY));
        verify(catalogService).recordVerification(found);
        verifyNoInteractions(providerRegistry, scannerRegistry,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void verifyNacosRehydratesOnlyThePersistedSafeLocatorSnapshot() {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureResourceScanState state = validLocatorState(row);
        InfrastructureVerificationResult found = verificationResult(
                row, InfrastructureVerificationStatus.FOUND, null);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(state));
        when(coordinator.verify(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY))).thenReturn(found);

        service.verify(verifyRequest(row.getResourceKey(),
                InfrastructureVerifyScope.RESOURCE_ONLY), BOTH);

        ArgumentCaptor<InfrastructureSource> source =
                ArgumentCaptor.forClass(InfrastructureSource.class);
        verify(coordinator).verify(source.capture(),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY));
        SourceLocator locator = source.getValue().getConnectionLocator();
        assertNotNull(locator);
        assertEquals(state.getLocatorConnectionId(), locator.getConnectionId());
        assertEquals(state.getLocatorSourceKey(), locator.getConnectionSourceKey());
        assertEquals(row.getRegionId(), locator.getRegionId());
        assertEquals(row.getInstanceId(), locator.getInstanceId());
        assertEquals(row.getInstanceName(), locator.getInstanceName());
        assertEquals(row.getNamespaceId(), locator.getNamespaceId());
        assertEquals(row.getNamespaceName(), locator.getNamespace());
        assertEquals(row.getConfigGroup(), locator.getGroup());
        assertEquals(row.getDataId(), locator.getDataId());
        assertEquals("yaml", locator.getConfigFormat());
        assertEquals("DATABASE", locator.getCategory());
        assertEquals("MYSQL", locator.getProductType());
        verify(catalogService).recordVerification(found);
        verifyNoInteractions(providerRegistry, scannerRegistry,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void verifyRejectsAnIncompleteNacosLocatorSnapshotBeforeCoordinatorWork() {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureResourceScanState state = validLocatorState(row);
        state.setLocatorConnectionId(null);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(state));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> service.verify(verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH));

        verifyNoInteractions(coordinator, catalogService, providerRegistry,
                scannerRegistry, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "missing", "duplicate", "partial", "badConnectionId",
            "tamperedConnectionId", "badLocatorSourceKey",
            "tamperedLocatorSourceKey", "badFormat", "badCategory",
            "mismatchedStateSourceKey", "wrongCoordinates",
            "wrongCatalogSourceKey"
    })
    void verifyRejectsUnsafeOrMismatchedNacosSnapshotsBeforeExternalWork(
            String scenario) {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureResourceScanState state = validLocatorState(row);
        List<InfrastructureResourceScanState> states =
                Collections.singletonList(state);
        switch (scenario) {
            case "missing":
                states = Collections.emptyList();
                break;
            case "duplicate":
                states = Arrays.asList(state, validLocatorState(row));
                break;
            case "partial":
                state.setLocatorCategory(null);
                break;
            case "badConnectionId":
                state.setLocatorConnectionId("infra-not-a-digest");
                break;
            case "tamperedConnectionId":
                state.setLocatorConnectionId("infra-" + repeat('e', 64));
                break;
            case "badLocatorSourceKey":
                state.setLocatorSourceKey("not-a-digest");
                break;
            case "tamperedLocatorSourceKey":
                state.setLocatorSourceKey(repeat('e', 64));
                break;
            case "badFormat":
                state.setLocatorConfigFormat("YAML");
                break;
            case "badCategory":
                state.setLocatorCategory("CACHE");
                break;
            case "mismatchedStateSourceKey":
                state.setSourceKey(repeat('e', 64));
                break;
            case "wrongCoordinates":
                row.setNamespaceName("Different Namespace");
                break;
            case "wrongCatalogSourceKey":
                row.setSourceKey(repeat('e', 64));
                state.setSourceKey(row.getSourceKey());
                break;
            default:
                throw new AssertionError(scenario);
        }
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(row.getSourceKey()))).thenReturn(states);

        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> service.verify(verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH));

        verifyNoInteractions(coordinator, catalogService, providerRegistry,
                scannerRegistry, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void verifyRegistrationRevocationStopsBeforeSnapshotAndExternalWork() {
        InfrastructureResourceCatalog row = nacosTableRow();
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.emptyList());

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.verify(verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH));

        verifyNoInteractions(scanStateMapper, coordinator, catalogService,
                providerRegistry, scannerRegistry, aliyunLinkBuilder,
                selfHostedLinkBuilder);
    }

    @Test
    void verifyAllLocationsExpandsOnlyTheStillAuthorizedCanonicalGroup() {
        InfrastructureResourceCatalog first = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-a", "instance-a");
        setComputedSourceKey(first);
        InfrastructureResourceCatalog second = row(
                InfrastructureProviderType.ALIYUN, "qa",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-b", "instance-b");
        second.setResourceKey(repeat('e', 64));
        setComputedSourceKey(second);
        InfrastructureResourceCatalog revoked = row(
                InfrastructureProviderType.ALIYUN, "dev",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-c", "instance-c");
        revoked.setResourceKey(repeat('f', 64));
        setComputedSourceKey(revoked);
        String logicalFamilyKey = repeat('9', 64);
        first.setLogicalFamilyKey(logicalFamilyKey);
        second.setLogicalFamilyKey(logicalFamilyKey);
        revoked.setLogicalFamilyKey(logicalFamilyKey);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, first.getResourceKey()))
                .thenReturn(first);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Arrays.asList(allowed(first), allowed(second)));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL,
                logicalFamilyKey, first.getResourceKey()))
                .thenReturn(Arrays.asList(first, second, revoked));
        when(coordinator.verify(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY))).thenAnswer(invocation -> {
                    InfrastructureSource source = invocation.getArgument(0);
                    InfrastructureVerificationTarget target = invocation.getArgument(1);
                    return InfrastructureVerificationResult.builder()
                            .status(InfrastructureVerificationStatus.FOUND)
                            .sourceKey(source.getSourceKey())
                            .resourceKey(target.getResourceKey())
                            .attemptedAt(NOW)
                            .durationMillis(10L)
                            .build();
                });

        InfrastructureResourceVerifyVO result = service.verify(
                verifyRequest(first.getResourceKey(),
                        InfrastructureVerifyScope.ALL_LOCATIONS), BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(2, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(0, result.getTimeoutCount());
        ArgumentCaptor<InfrastructureSource> sources =
                ArgumentCaptor.forClass(InfrastructureSource.class);
        ArgumentCaptor<InfrastructureVerificationTarget> targets =
                ArgumentCaptor.forClass(InfrastructureVerificationTarget.class);
        verify(coordinator, times(2)).verify(sources.capture(), targets.capture(),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY));
        assertEquals(Arrays.asList(first.getSourceKey(), second.getSourceKey()),
                Arrays.asList(sources.getAllValues().get(0).getSourceKey(),
                        sources.getAllValues().get(1).getSourceKey()));
        assertEquals(Arrays.asList(first.getResourceKey(), second.getResourceKey()),
                Arrays.asList(targets.getAllValues().get(0).getResourceKey(),
                        targets.getAllValues().get(1).getResourceKey()));
        verify(policy).requireProductionLocation(
                first, InfrastructureCatalogAction.VERIFY, BOTH);
        verify(policy).requireProductionLocation(
                second, InfrastructureCatalogAction.VERIFY, BOTH);
        verify(policy, never()).requireProductionLocation(
                revoked, InfrastructureCatalogAction.VERIFY, BOTH);
        verify(catalogService, times(2)).recordVerification(
                any(InfrastructureVerificationResult.class));
        verifyNoInteractions(providerRegistry, scannerRegistry,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void verifyRecordsNotFoundButNeverPersistsTimeoutOrFailure() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC, "orders", null,
                "kafka-a", "instance-a");
        setComputedSourceKey(row);
        InfrastructureVerificationResult missing = verificationResult(
                row, InfrastructureVerificationStatus.NOT_FOUND,
                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        InfrastructureVerificationResult timeout = verificationResult(
                row, InfrastructureVerificationStatus.FAILED,
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(coordinator.verify(any(InfrastructureSource.class),
                any(InfrastructureVerificationTarget.class),
                eq(InfrastructureVerifyScope.RESOURCE_ONLY)))
                .thenReturn(missing, timeout);

        InfrastructureResourceVerifyVO missingResult = service.verify(
                verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH);
        InfrastructureResourceVerifyVO timeoutResult = service.verify(
                verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH);

        assertEquals("FAILED", missingResult.getStatus());
        assertEquals(0, missingResult.getSuccessCount());
        assertEquals(1, missingResult.getFailedCount());
        assertEquals(0, missingResult.getTimeoutCount());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                missingResult.getErrorCode());
        assertEquals("FAILED", timeoutResult.getStatus());
        assertEquals(0, timeoutResult.getSuccessCount());
        assertEquals(0, timeoutResult.getFailedCount());
        assertEquals(1, timeoutResult.getTimeoutCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT,
                timeoutResult.getErrorCode());
        verify(catalogService).recordVerification(missing);
        verify(catalogService, never()).recordVerification(timeout);
    }

    @Test
    void verifySelfHostedExactRouteFailsClosedBeforeCoordinatorWork() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.SELF_HOSTED, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders", null,
                "rocket-local", "cluster-a");
        setComputedSourceKey(row);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.VERIFY), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.verify(verifyRequest(row.getResourceKey(),
                        InfrastructureVerifyScope.RESOURCE_ONLY), BOTH));

        verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.VERIFY, BOTH);
        verifyNoInteractions(coordinator, catalogService, providerRegistry,
                scannerRegistry, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void liveSearchUsesTargetPolicyScopeAndReturnsOnlyMatchingTargetResources() {
        InfrastructureResourceLiveSearchRequest request = liveRequest();
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureSource source = trustedSource(allowed);
        ScannedInfrastructureResource matching = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TOPIC)
                .resourceName("orders-created")
                .build();
        ScannedInfrastructureResource wrongName = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.TOPIC)
                .resourceName("payments-created")
                .build();
        ScannedInfrastructureResource wrongType = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("orders-cluster")
                .build();
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(source), NOW));
        when(coordinator.scanAndReconcile(eq(source), anySet()))
                .thenReturn(InfrastructureScanBatch.success(
                        Arrays.asList(matching, wrongName, wrongType), NOW, 5L));

        InfrastructureResourceLiveSearchVO result = service.liveSearch(request, BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getCandidateCount());
        assertEquals(null, result.getErrorCode());
        assertEquals(1, result.getRecords().size());
        InfrastructureResourceGroupVO record = result.getRecords().get(0);
        assertEquals("orders-created", record.getResourceName());
        assertEquals(InfrastructureProductType.ROCKETMQ, record.getProductType());
        assertEquals(InfrastructureResourceType.TOPIC, record.getResourceType());
        assertEquals(Collections.singletonList("uat"), record.getEnvironments());
        assertEquals(1, record.getInstanceCount());
        ArgumentCaptor<InfrastructureScanScope> scanScope =
                ArgumentCaptor.forClass(InfrastructureScanScope.class);
        verify(provider).discoverSources(scanScope.capture());
        assertEquals(Collections.unmodifiableSet(EnumSet.of(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC)),
                scanScope.getValue().getRequestedResourceTypes());
        assertEquals(Collections.singleton(InfrastructureProviderType.ALIYUN),
                scanScope.getValue().getProviderTypes());
        assertEquals(Collections.singleton(InfrastructureProductType.ROCKETMQ),
                scanScope.getValue().getProductTypes());
        assertEquals("uat", scanScope.getValue().getEnvironment());
        verify(coordinator).scanAndReconcile(eq(source), eq(
                Collections.unmodifiableSet(EnumSet.of(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC))));
        verifyNoInteractions(catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void liveSearchStartsIndependentCandidatesConcurrently() {
        InfrastructureAllowedLocation firstAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureAllowedLocation secondAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-b", "instance-b");
        InfrastructureSource firstSource = trustedSource(firstAllowed);
        InfrastructureSource secondSource = trustedSource(secondAllowed);
        CountDownLatch bothStarted = new CountDownLatch(2);
        AtomicInteger invocationCount = new AtomicInteger();
        AtomicBoolean firstObservedSecond = new AtomicBoolean();
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Arrays.asList(firstAllowed, secondAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Arrays.asList(firstSource, secondSource), NOW));
        when(coordinator.scanAndReconcile(any(InfrastructureSource.class), anySet()))
                .thenAnswer(invocation -> {
                    int index = invocationCount.getAndIncrement();
                    bothStarted.countDown();
                    if (index == 0) {
                        firstObservedSecond.set(
                                bothStarted.await(200L, TimeUnit.MILLISECONDS));
                    }
                    return InfrastructureScanBatch.success(
                            Collections.singletonList(ScannedInfrastructureResource.builder()
                                    .resourceType(InfrastructureResourceType.TOPIC)
                                    .resourceName("orders-created")
                                    .build()), NOW, 5L);
                });

        InfrastructureResourceLiveSearchVO result = service.liveSearch(
                liveRequest(), BOTH);

        assertTrue(firstObservedSecond.get());
        assertEquals("SUCCESS", result.getStatus());
        assertEquals(2, result.getCandidateCount());
        assertEquals(1, result.getRecords().size());
        assertEquals(2, result.getRecords().get(0).getInstanceCount());
        verify(coordinator, times(2)).scanAndReconcile(
                any(InfrastructureSource.class), anySet());
    }

    @Test
    void liveSearchTimesOutOneSourceWithoutDiscardingOtherResults()
            throws InterruptedException {
        InfrastructureAllowedLocation blockedAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureAllowedLocation successfulAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-b", "instance-b");
        InfrastructureSource blockedSource = trustedSource(blockedAllowed);
        InfrastructureSource successfulSource = trustedSource(successfulAllowed);
        CountDownLatch blockedEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocked = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Arrays.asList(blockedAllowed, successfulAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Arrays.asList(blockedSource, successfulSource), NOW));
        when(coordinator.scanAndReconcile(any(InfrastructureSource.class), anySet()))
                .thenAnswer(invocation -> {
                    InfrastructureSource source = invocation.getArgument(0);
                    if (blockedSource.getSourceKey().equals(source.getSourceKey())) {
                        blockedEntered.countDown();
                        releaseBlocked.await();
                        return InfrastructureScanBatch.success(
                                Collections.emptyList(), NOW, 5L);
                    }
                    return InfrastructureScanBatch.success(
                            Collections.singletonList(ScannedInfrastructureResource.builder()
                                    .resourceType(InfrastructureResourceType.TOPIC)
                                    .resourceName("orders-created")
                                    .build()), NOW, 5L);
                });
        ExecutorService caller = Executors.newSingleThreadExecutor();
        AtomicReference<InfrastructureResourceLiveSearchVO> result =
                new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        java.util.concurrent.Future<?> operation = caller.submit(() -> {
            try {
                result.set(service.liveSearch(liveRequest(), BOTH));
            } catch (Throwable throwable) {
                failure.set(throwable);
            } finally {
                completed.countDown();
            }
        });

        try {
            assertTrue(blockedEntered.await(1L, TimeUnit.SECONDS));
            assertTrue(completed.await(500L, TimeUnit.MILLISECONDS));
            assertEquals(null, failure.get());
            assertEquals("PARTIAL", result.get().getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    result.get().getErrorCode());
            assertEquals(1, result.get().getRecords().size());
            assertEquals("orders-created",
                    result.get().getRecords().get(0).getResourceName());
        } finally {
            releaseBlocked.countDown();
            operation.cancel(true);
            caller.shutdownNow();
        }
    }

    @Test
    void liveSearchEnforcesOneTotalDeadlineAcrossAllCandidates()
            throws InterruptedException {
        service.shutdown();
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 250L, 120L, runtime);
        List<InfrastructureAllowedLocation> allowedLocations = new ArrayList<>();
        List<InfrastructureSource> sources = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            InfrastructureAllowedLocation location = allowed(
                    InfrastructureProviderType.ALIYUN, "uat",
                    InfrastructureProductType.ROCKETMQ,
                    "rocket-" + index, "instance-" + index);
            allowedLocations.add(location);
            sources.add(trustedSource(location));
        }
        CountDownLatch workersStarted = new CountDownLatch(2);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(allowedLocations);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(sources, NOW));
        when(coordinator.scanAndReconcile(
                any(InfrastructureSource.class), anySet()))
                .thenAnswer(invocation -> {
                    workersStarted.countDown();
                    releaseWorkers.await();
                    return InfrastructureScanBatch.success(
                            Collections.emptyList(), NOW, 5L);
                });
        ExecutorService caller = Executors.newSingleThreadExecutor();
        AtomicReference<InfrastructureResourceLiveSearchVO> result =
                new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        java.util.concurrent.Future<?> operation = caller.submit(() -> {
            try {
                result.set(service.liveSearch(liveRequest(), BOTH));
            } catch (Throwable throwable) {
                failure.set(throwable);
            } finally {
                completed.countDown();
            }
        });

        try {
            assertTrue(workersStarted.await(1L, TimeUnit.SECONDS));
            assertTrue(completed.await(300L, TimeUnit.MILLISECONDS));
            assertEquals(null, failure.get());
            assertEquals("FAILED", result.get().getStatus());
            assertEquals(8, result.get().getCandidateCount());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT,
                    result.get().getErrorCode());
            assertTrue(result.get().getRecords().isEmpty());
        } finally {
            releaseWorkers.countDown();
            operation.cancel(true);
            caller.shutdownNow();
        }
    }
    @Test
    void liveSearchHardCapsCandidatesAndWorkersEvenWhenConfiguredHigher()
            throws InterruptedException {
        service.shutdown();
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                200, 40, 250L, 500L, runtime);
        List<InfrastructureAllowedLocation> allowedLocations = new ArrayList<>();
        List<InfrastructureSource> sources = new ArrayList<>();
        for (int index = 0; index < 25; index++) {
            InfrastructureAllowedLocation location = allowed(
                    InfrastructureProviderType.ALIYUN, "uat",
                    InfrastructureProductType.ROCKETMQ,
                    "rocket-" + index, "instance-" + index);
            allowedLocations.add(location);
            sources.add(trustedSource(location));
        }
        InfrastructureSource forged = withSourceKey(
                trustedSource(allowedLocations.get(0)), repeat('f', 64));
        sources.add(0, forged);
        CountDownLatch twoStarted = new CountDownLatch(2);
        CountDownLatch thirdStarted = new CountDownLatch(1);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(allowedLocations);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(sources, NOW));
        when(coordinator.scanAndReconcile(
                any(InfrastructureSource.class), anySet()))
                .thenAnswer(invocation -> {
                    int current = active.incrementAndGet();
                    maxActive.accumulateAndGet(current, Math::max);
                    if (current <= 2) {
                        twoStarted.countDown();
                    } else {
                        thirdStarted.countDown();
                    }
                    try {
                        releaseWorkers.await();
                        return InfrastructureScanBatch.success(
                                Collections.emptyList(), NOW, 5L);
                    } finally {
                        active.decrementAndGet();
                    }
                });
        ExecutorService caller = Executors.newSingleThreadExecutor();
        AtomicReference<InfrastructureResourceLiveSearchVO> result =
                new AtomicReference<>();
        java.util.concurrent.Future<?> operation = caller.submit(
                () -> result.set(service.liveSearch(liveRequest(), BOTH)));

        try {
            assertTrue(twoStarted.await(1L, TimeUnit.SECONDS));
            assertFalse(thirdStarted.await(100L, TimeUnit.MILLISECONDS));
            assertEquals(2, maxActive.get());
            releaseWorkers.countDown();
            operation.get(1L, TimeUnit.SECONDS);
            assertEquals(20, result.get().getCandidateCount());
            verify(coordinator, times(20)).scanAndReconcile(
                    any(InfrastructureSource.class), anySet());
            verify(coordinator, never()).scanAndReconcile(
                    eq(forged), anySet());
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException exception) {
            throw new AssertionError(exception);
        } finally {
            releaseWorkers.countDown();
            operation.cancel(true);
            caller.shutdownNow();
        }
    }
    @Test
    void liveSearchProviderTimeoutDoesNotBlockAnotherProvider()
            throws InterruptedException {
        service.shutdown();
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 120L, runtime);
        InfrastructureAllowedLocation blockedAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-cloud", "instance-cloud");
        InfrastructureAllowedLocation successfulAllowed = allowed(
                InfrastructureProviderType.SELF_HOSTED, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-local", "instance-local");
        InfrastructureSource successfulSource = trustedSource(successfulAllowed);
        CountDownLatch blockedEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocked = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Arrays.asList(blockedAllowed, successfulAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.SELF_HOSTED))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenAnswer(invocation -> {
                    blockedEntered.countDown();
                    releaseBlocked.await();
                    return InfrastructureSourceDiscovery.success(
                            Collections.emptyList(), NOW);
                });
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(successfulSource), NOW));
        when(coordinator.scanAndReconcile(
                eq(successfulSource), anySet()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.singletonList(ScannedInfrastructureResource.builder()
                                .resourceType(InfrastructureResourceType.TOPIC)
                                .resourceName("orders-created")
                                .build()), NOW, 5L));
        ExecutorService caller = Executors.newSingleThreadExecutor();
        AtomicReference<InfrastructureResourceLiveSearchVO> result =
                new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        java.util.concurrent.Future<?> operation = caller.submit(() -> {
            try {
                result.set(service.liveSearch(liveRequest(), BOTH));
            } catch (Throwable throwable) {
                failure.set(throwable);
            } finally {
                completed.countDown();
            }
        });

        try {
            assertTrue(blockedEntered.await(1L, TimeUnit.SECONDS));
            assertTrue(completed.await(300L, TimeUnit.MILLISECONDS));
            assertEquals(null, failure.get());
            assertEquals("PARTIAL", result.get().getStatus());
            assertEquals(1, result.get().getCandidateCount());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    result.get().getErrorCode());
            assertEquals("orders-created",
                    result.get().getRecords().get(0).getResourceName());
            verify(coordinator).scanAndReconcile(
                    eq(successfulSource), anySet());
        } finally {
            releaseBlocked.countDown();
            operation.cancel(true);
            caller.shutdownNow();
        }
    }
    @Test
    void liveSearchRejectsProductionAndRevokedScopeBeforeProviderDiscovery() {
        InfrastructureResourceLiveSearchRequest production = liveRequest();
        production.setEnvironment("prod");

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.liveSearch(production, BOTH));

        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Collections.emptyList());
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.liveSearch(liveRequest(), BOTH));

        verifyNoInteractions(providerRegistry, provider, secondaryProvider,
                coordinator, catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void liveSearchRejectsAllUntrustedDiscoveredSourcesBeforeScanning() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureSource forged = withSourceKey(
                trustedSource(allowed), repeat('f', 64));
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.LIVE_SEARCH),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(forged), NOW));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.liveSearch(liveRequest(), BOTH));

        verifyNoInteractions(coordinator, catalogMapper, scanStateMapper,
                scannerRegistry, catalogService, aliyunLinkBuilder,
                selfHostedLinkBuilder);
    }
    @Test
    void consoleLinkRechecksPersistedAliyunLocationBeforeBuilding() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.INSTANCE);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.INSTANCE))))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(aliyunLinkBuilder.build(
                row, InfrastructureConsolePageType.INSTANCE))
                .thenReturn(java.net.URI.create(
                        "https://console.example.test/rds/instance-a"));

        InfrastructureConsoleLinkVO result = service.consoleLink(request, BOTH);

        assertEquals("https://console.example.test/rds/instance-a",
                result.getUrl());
        InOrder order = inOrder(catalogMapper, policy, aliyunLinkBuilder);
        order.verify(catalogMapper).selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey());
        order.verify(policy).allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.INSTANCE)));
        order.verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.CONSOLE_LINK, BOTH);
        order.verify(aliyunLinkBuilder).build(
                row, InfrastructureConsolePageType.INSTANCE);
        verifyNoInteractions(selfHostedLinkBuilder, providerRegistry,
                provider, secondaryProvider, coordinator, scanStateMapper,
                scannerRegistry, catalogService);
    }
    @Test
    void consoleLinkRoutesRevalidatedSelfHostedLocationToBuilder() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.SELF_HOSTED, "uat",
                InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.TOPIC, "orders-created", null,
                "rocket-local", "instance-local");
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.TOPIC);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC))))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(selfHostedLinkBuilder.build(
                row, InfrastructureConsolePageType.TOPIC))
                .thenReturn(java.net.URI.create(
                        "https://rocket.example.test/topics"));

        InfrastructureConsoleLinkVO result = service.consoleLink(request, BOTH);

        assertEquals("https://rocket.example.test/topics", result.getUrl());
        InOrder order = inOrder(catalogMapper, policy, selfHostedLinkBuilder);
        order.verify(catalogMapper).selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey());
        order.verify(policy).allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.TOPIC)));
        order.verify(policy).requireProductionLocation(
                row, InfrastructureCatalogAction.CONSOLE_LINK, BOTH);
        order.verify(selfHostedLinkBuilder).build(
                row, InfrastructureConsolePageType.TOPIC);
        verifyNoInteractions(aliyunLinkBuilder, providerRegistry,
                provider, secondaryProvider, coordinator, scanStateMapper,
                scannerRegistry, catalogService);
    }
    @Test
    void consoleLinkStopsBeforeBuildersWhenCurrentRegistrationIsRevoked() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.INSTANCE))))
                .thenReturn(Collections.emptyList());

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.consoleLink(linkRequest(), BOTH));

        verify(policy, never()).requireProductionLocation(
                any(InfrastructureResourceCatalog.class),
                eq(InfrastructureCatalogAction.CONSOLE_LINK), eq(BOTH));
        verifyNoInteractions(aliyunLinkBuilder, selfHostedLinkBuilder,
                providerRegistry, provider, secondaryProvider, coordinator,
                scanStateMapper, scannerRegistry, catalogService);
    }

    @Test
    void consoleLinkStopsBeforeBuildersWhenExactPolicyRecheckFails() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE, "db-a", null,
                "rds-a", "instance-a");
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.INSTANCE);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.INSTANCE))))
                .thenReturn(Collections.singletonList(allowed(row)));
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED))
                .when(policy).requireProductionLocation(
                        row, InfrastructureCatalogAction.CONSOLE_LINK, BOTH);

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.consoleLink(request, BOTH));

        verifyNoInteractions(aliyunLinkBuilder, selfHostedLinkBuilder,
                providerRegistry, provider, secondaryProvider, coordinator,
                scanStateMapper, scannerRegistry, catalogService);
    }

    @Test
    void consoleLinkNeverBuildsForNacosResources() {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.INSTANCE);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.TABLE))))
                .thenReturn(Collections.singletonList(allowed(row)));

        // 2026-11-24：Nacos 解析资源在「宿主未配置 console-base-url」时无可点直链，
        // 分支在 requireProductionLocation 之前直接作答——范围已由 allowedCatalogScope
        // + matchesAllowed 两层收紧（越界/生产观测只读资源到不了这里）。
        assertCode(InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE,
                () -> service.consoleLink(request, BOTH));

        verify(policy, never()).requireProductionLocation(
                row, InfrastructureCatalogAction.CONSOLE_LINK, BOTH);
        verifyNoInteractions(aliyunLinkBuilder, selfHostedLinkBuilder,
                providerRegistry, provider, secondaryProvider, coordinator,
                scanStateMapper, scannerRegistry, catalogService);
    }

    /**
     * 2026-11-24 用户实问「实例链接给我发下」：Nacos 解析资源没有云厂商模板，
     * 宿主配置 console-base-url 后返回**本控制台**资源详情深链（前端已支持
     * ?resourceKey= 深链）；链接只含资源键，无凭据。
     */
    @Test
    void consoleLinkBuildsSelfLinkForNacosResourcesWhenConsoleBaseUrlConfigured() {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.INSTANCE);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(BOTH), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.TABLE))))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.consoleBaseUrl()).thenReturn("https://console.example/infra/");

        InfrastructureConsoleLinkVO result = service.consoleLink(request, BOTH);

        assertEquals("https://console.example/infra/index.html#/resource-locator?resourceKey="
                + row.getResourceKey(), result.getUrl());
        verifyNoInteractions(aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    /**
     * 2026-11-24 契约对齐：console-link 是入口坐标不是数据面——MCP 工具描述与
     * REST @PreAuthorize 都是「仅 view」。服务层此前要求 view+config，真机
     * view-only key 恒 SCOPE_FORBIDDEN（与文档矛盾）。生产/越界约束仍由
     * allowedCatalogScope + matchesAllowed + policy 收紧。
     */
    @Test
    void consoleLinkIsAvailableWithViewOnlyAccess() {
        InfrastructureResourceCatalog row = nacosTableRow();
        InfrastructureConsoleLinkRequest request = linkRequest();
        request.setPageType(InfrastructureConsolePageType.INSTANCE);
        when(catalogMapper.selectByResourceKey(
                InfrastructureCatalogOrigin.REAL, row.getResourceKey()))
                .thenReturn(row);
        when(policy.allowedCatalogScope(
                eq(VIEW), eq(InfrastructureCatalogAction.CONSOLE_LINK),
                eq(Collections.singleton(InfrastructureResourceType.TABLE))))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(policy.consoleBaseUrl()).thenReturn("https://console.example/infra");

        InfrastructureConsoleLinkVO result = service.consoleLink(request, VIEW);

        assertTrue(result.getUrl().contains(row.getResourceKey()));
    }
    @ParameterizedTest(name = "requested {0} canonicalizes to {2}")
    @MethodSource("refreshCanonicalizationCases")
    void refreshCanonicalizesOneImmutableSetAcrossPolicyProviderAndCoordinator(
            InfrastructureResourceType requestedType,
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> expectedTypes) {
        Set<InfrastructureResourceType> requestTypes =
                new LinkedHashSet<>(Collections.singleton(requestedType));
        InfrastructureResourceRefreshRequest request = refreshRequest(
                "uat", InfrastructureProviderType.ALIYUN,
                productType, "source-a", requestTypes);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                productType, "source-a", "instance-a");
        InfrastructureSource source = trustedSource(allowed);
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(source), NOW));
        when(coordinator.scanAndReconcile(
                eq(source), anySet(), any())).thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);
        requestTypes.clear();
        requestTypes.add(InfrastructureResourceType.INSTANCE);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(null, result.getErrorCode());
        ArgumentCaptor<InfrastructureRefreshScope> refreshScope =
                ArgumentCaptor.forClass(InfrastructureRefreshScope.class);
        verify(policy).requireRefreshScope(refreshScope.capture(), eq(BOTH));
        ArgumentCaptor<InfrastructureScanScope> scanScope =
                ArgumentCaptor.forClass(InfrastructureScanScope.class);
        verify(provider).discoverSources(scanScope.capture());
        ArgumentCaptor<Set<InfrastructureResourceType>> coordinatorTypes =
                ArgumentCaptor.forClass(Set.class);
        verify(coordinator).scanAndReconcile(
                eq(source), coordinatorTypes.capture(), any());
        assertEquals(expectedTypes,
                refreshScope.getValue().getRequestedResourceTypes());
        assertEquals(expectedTypes,
                scanScope.getValue().getRequestedResourceTypes());
        assertEquals(expectedTypes, coordinatorTypes.getValue());
        assertThrows(UnsupportedOperationException.class,
                () -> refreshScope.getValue().getRequestedResourceTypes()
                        .add(InfrastructureResourceType.SCHEMA));
        assertThrows(UnsupportedOperationException.class,
                () -> scanScope.getValue().getRequestedResourceTypes()
                        .add(InfrastructureResourceType.SCHEMA));
        assertThrows(UnsupportedOperationException.class,
                () -> coordinatorTypes.getValue()
                        .add(InfrastructureResourceType.SCHEMA));
        assertEquals(Collections.singleton(InfrastructureProviderType.ALIYUN),
                scanScope.getValue().getProviderTypes());
        assertEquals(Collections.singleton(productType),
                scanScope.getValue().getProductTypes());
        assertEquals(Collections.singleton("source-a"),
                scanScope.getValue().getRegistrationAliases());
        assertEquals(Collections.singleton("cn-test-1"),
                scanScope.getValue().getRegionIds());
        InOrder order = inOrder(policy, providerRegistry, provider, coordinator);
        order.verify(policy).requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH));
        order.verify(providerRegistry).require(InfrastructureProviderType.ALIYUN);
        order.verify(provider).discoverSources(any(InfrastructureScanScope.class));
        order.verify(coordinator).scanAndReconcile(eq(source), anySet(), any());
        verifyNoInteractions(catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshAcceptsFilteredDataPlaneRegistrationAndExactDiscoveredSource() {
        InfrastructureResourceRefreshRequest request = refreshRequest(
                "qa", InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "aliyun-qa",
                Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureAllowedLocation allowed = dynamicNacosAllowedLocation();
        InfrastructureSource source = dynamicNacosSource(
                allowed, "mysql_demo_conn.properties");
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(source), NOW));
        when(coordinator.scanAndReconcile(eq(source), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSourceCount());
        verify(coordinator).scanAndReconcile(eq(source), eq(new LinkedHashSet<>(
                Arrays.asList(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TABLE))), any());
    }

    @Test
    void refreshAcceptsActualGroupWithinWildcardDataPlaneRegistration() {
        InfrastructureResourceRefreshRequest request = refreshRequest(
                "qa", InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "aliyun-qa",
                Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureAllowedLocation allowed = dynamicNacosAllowedLocation("*");
        InfrastructureSource source = dynamicNacosSource(
                allowed, "database_group", "mysql_demo_conn.properties");
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(source), NOW));
        when(coordinator.scanAndReconcile(eq(source), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSourceCount());
        verify(coordinator).scanAndReconcile(eq(source), eq(new LinkedHashSet<>(
                Arrays.asList(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TABLE))), any());
    }

    @Test
    void refreshRejectsOrdinaryDataIdOutsideFilteredDataPlaneRegistration() {
        InfrastructureResourceRefreshRequest request = refreshRequest(
                "qa", InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "aliyun-qa",
                Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureAllowedLocation allowed = dynamicNacosAllowedLocation();
        InfrastructureSource source = dynamicNacosSource(
                allowed, "application.properties");
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(source), NOW));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(request, BOTH));

        verifyNoInteractions(coordinator);
    }

    @Test
    void refreshRejectsInvalidInputBeforePolicyOrProviderWork() {
        List<InfrastructureResourceRefreshRequest> invalid = new ArrayList<>();
        InfrastructureResourceRefreshRequest badEnvironment = refreshRequest();
        badEnvironment.setEnvironment("staging");
        invalid.add(badEnvironment);
        InfrastructureResourceRefreshRequest missingProvider = refreshRequest();
        missingProvider.setProviderType(null);
        invalid.add(missingProvider);
        InfrastructureResourceRefreshRequest missingProduct = refreshRequest();
        missingProduct.setProductType(null);
        invalid.add(missingProduct);
        InfrastructureResourceRefreshRequest missingAlias = refreshRequest();
        missingAlias.setRegistrationAlias(null);
        invalid.add(missingAlias);
        InfrastructureResourceRefreshRequest blankAlias = refreshRequest();
        blankAlias.setRegistrationAlias("");
        invalid.add(blankAlias);
        InfrastructureResourceRefreshRequest longAlias = refreshRequest();
        longAlias.setRegistrationAlias(repeat('a', 129));
        invalid.add(longAlias);
        InfrastructureResourceRefreshRequest nonCanonicalAlias = refreshRequest();
        nonCanonicalAlias.setRegistrationAlias("Rocket-A");
        invalid.add(nonCanonicalAlias);
        InfrastructureResourceRefreshRequest missingTypes = refreshRequest();
        missingTypes.setRequestedResourceTypes(null);
        invalid.add(missingTypes);
        InfrastructureResourceRefreshRequest emptyTypes = refreshRequest();
        emptyTypes.setRequestedResourceTypes(Collections.emptySet());
        invalid.add(emptyTypes);
        InfrastructureResourceRefreshRequest nullType = refreshRequest();
        Set<InfrastructureResourceType> withNull = new LinkedHashSet<>();
        withNull.add(InfrastructureResourceType.INSTANCE);
        withNull.add(null);
        nullType.setRequestedResourceTypes(withNull);
        invalid.add(nullType);
        InfrastructureResourceRefreshRequest incompatible = refreshRequest();
        incompatible.setProductType(InfrastructureProductType.REDIS);
        incompatible.setRequestedResourceTypes(Collections.singleton(
                InfrastructureResourceType.TOPIC));
        invalid.add(incompatible);

        // 全空请求已转为通配刷新语义；仅缺 environment 的请求锚定
        // 「非通配缺字段仍 INVALID_REQUEST」的既有语义
        InfrastructureResourceRefreshRequest missingEnvironment = refreshRequest();
        missingEnvironment.setEnvironment(null);
        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> service.refresh(missingEnvironment, BOTH));
        for (InfrastructureResourceRefreshRequest request : invalid) {
            assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    () -> service.refresh(request, BOTH));
        }

        verifyNoInteractions(policy, providerRegistry, provider, coordinator,
                catalogMapper, scanStateMapper, scannerRegistry, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshWildcardFansOutAcrossAllAllowedScopesInOneJob() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(nacosSource), NOW));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        when(coordinator.scanAndReconcile(
                any(InfrastructureSource.class), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result =
                service.refresh(null, BOTH, events::add, () -> false);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(2, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertNull(result.getErrorCode());
        // refreshSources 排序后 qa/NACOS 在前、uat/ALIYUN 在后；
        // 事件坐标全局累计：1 个发现事件 + 每来源 RUNNING/COMPLETED
        assertEquals(5, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertEquals("2 allowed sources discovered", events.get(0).getMessage());
        assertProgress(events.get(1), "SCAN_SOURCE", "RUNNING",
                0, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(2), "SCAN_SOURCE", "COMPLETED",
                1, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(3), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertProgress(events.get(4), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
        ArgumentCaptor<Set<InfrastructureResourceType>> requestedTypes =
                ArgumentCaptor.forClass(Set.class);
        verify(policy).allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH),
                requestedTypes.capture());
        assertEquals(EnumSet.allOf(InfrastructureResourceType.class),
                requestedTypes.getValue());
        verify(coordinator).scanAndReconcile(eq(nacosSource),
                eq(EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TABLE)), any());
        verify(coordinator).scanAndReconcile(eq(aliyunSource),
                eq(EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC)), any());
        verify(policy, never()).requireRefreshScope(
                any(InfrastructureRefreshScope.class), any());
    }

    @Test
    void refreshWildcardRecordsDiscoveryFailureAsSyntheticFailedSource() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        // 合成失败条目先于真实来源计数：FAILED 占 1/2，真实来源从 1 继续
        assertEquals(4, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        // 存在失败条目时汇总消息同时给出真实来源数与失败范围数，不说「全部发现成功」
        assertEquals("1 allowed sources discovered; 1 source scopes failed discovery",
                events.get(0).getMessage());
        assertProgress(events.get(1), "SCAN_SOURCE", "FAILED",
                1, 2, "scope-discovery:qa:NACOS:MYSQL:aliyun-qa",
                "SOURCE_DISCOVERY_FAILED");
        assertEquals("qa · MYSQL · aliyun-qa",
                events.get(1).getSourceDisplayName());
        assertProgress(events.get(2), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertEquals("ROCKETMQ source 2/2",
                events.get(2).getSourceDisplayName());
        assertProgress(events.get(3), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
    }

    @Test
    void refreshWildcardFailsWhenEveryScopeDiscoveryFails() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED, NOW));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result =
                service.refresh(null, BOTH, events::add, () -> false);

        assertEquals("FAILED", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(2, result.getFailedCount());
        // FAILED 聚合取首个失败码（按 refreshSources 排序，NACOS 在前）
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                result.getErrorCode());
        assertEquals(3, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertProgress(events.get(1), "SCAN_SOURCE", "FAILED",
                1, 2, "scope-discovery:qa:NACOS:MYSQL:aliyun-qa",
                "SOURCE_DISCOVERY_FAILED");
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                2, 2, "scope-discovery:uat:ALIYUN:ROCKETMQ:rocket-a",
                "SOURCE_DISABLED");
        verifyNoInteractions(coordinator);
    }

    @Test
    void refreshWildcardRejectsWhenNoRefreshScopeAllowed() {
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Collections.emptyList());

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(null, BOTH));

        verifyNoInteractions(providerRegistry, provider, secondaryProvider,
                coordinator, catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshWildcardStopsScanningAfterCancellation() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(nacosSource), NOW));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        AtomicBoolean cancelled = new AtomicBoolean(false);
        when(coordinator.scanAndReconcile(eq(nacosSource), anySet(), any()))
                .thenAnswer(invocation -> {
                    cancelled.set(true);
                    return InfrastructureScanBatch.success(
                            Collections.emptyList(), NOW, 10L);
                });

        InfrastructureResourceRefreshVO result = service.refresh(
                null, BOTH, ignored -> { }, cancelled::get);

        assertEquals("CANCELLED", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertNull(result.getErrorCode());
        verify(coordinator, times(1)).scanAndReconcile(
                any(InfrastructureSource.class), anySet(), any());
    }

    @Test
    void refreshWildcardDowngradesToPartialWhenScopeDiscoveryIsPartial() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        // nacos 发现 PARTIAL+SOURCE_PARTIAL（部分位置发现失败），aliyun 全量成功
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.partial(
                        Collections.singletonList(nacosSource),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, NOW));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        when(coordinator.scanAndReconcile(
                any(InfrastructureSource.class), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result =
                service.refresh(null, BOTH, events::add, () -> false);

        // 与单范围语义对齐：扫描全成功但发现为 PARTIAL → 终态 PARTIAL + SOURCE_PARTIAL
        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(2, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        // PARTIAL 发现不产生合成失败条目：事件流与全成功时同构
        assertEquals(5, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertEquals("2 allowed sources discovered", events.get(0).getMessage());
        assertProgress(events.get(1), "SCAN_SOURCE", "RUNNING",
                0, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(2), "SCAN_SOURCE", "COMPLETED",
                1, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(3), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertProgress(events.get(4), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
    }

    @Test
    void refreshWildcardRejectsDiscoveryWithInconsistentStatusAndErrorCode() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        // SUCCESS 但 errorCode 非空：状态与错误码自相矛盾，拒绝并按 errorCode 记合成失败
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.builder()
                        .status(InfrastructureScanStatus.SUCCESS)
                        .sources(Collections.singletonList(nacosSource))
                        .errorCode(InfrastructureCatalogErrorCode.SOURCE_PARTIAL)
                        .attemptedAt(NOW)
                        .build());
        // PARTIAL 但 errorCode 非 SOURCE_PARTIAL：同样不一致，errorCode 原样保留
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.builder()
                        .status(InfrastructureScanStatus.PARTIAL)
                        .sources(Collections.singletonList(aliyunSource))
                        .errorCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED)
                        .attemptedAt(NOW)
                        .build());

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result =
                service.refresh(null, BOTH, events::add, () -> false);

        assertEquals("FAILED", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(2, result.getFailedCount());
        // 聚合取首个失败码（refreshSources 排序后 qa/NACOS 在前）
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        assertEquals(3, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertEquals("0 allowed sources discovered; 2 source scopes failed discovery",
                events.get(0).getMessage());
        assertProgress(events.get(1), "SCAN_SOURCE", "FAILED",
                1, 2, "scope-discovery:qa:NACOS:MYSQL:aliyun-qa",
                "SOURCE_PARTIAL");
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                2, 2, "scope-discovery:uat:ALIYUN:ROCKETMQ:rocket-a",
                "SOURCE_DISABLED");
        verifyNoInteractions(coordinator);
    }

    @Test
    void refreshWildcardRecordsUnexpectedDiscoveryExceptionAsInternalError() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        // 非 CatalogException 的运行时异常：记 INTERNAL_ERROR 合成失败并继续（per-source 容错）
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenThrow(new IllegalStateException("nacos client boom"));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        assertEquals(4, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertProgress(events.get(1), "SCAN_SOURCE", "FAILED",
                1, 2, "scope-discovery:qa:NACOS:MYSQL:aliyun-qa",
                "INTERNAL_ERROR");
        assertProgress(events.get(2), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertProgress(events.get(3), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
    }

    @Test
    void refreshWildcardRecordsScanExceptionAsFailedSourceAndContinues() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(nacosSource), NOW));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        // B10②: 单源扫描/对账爆炸（如 reconcile 写库失败）不再中止整批——
        // 记该源 FAILED 并继续后续来源
        when(coordinator.scanAndReconcile(eq(nacosSource), anySet(), any()))
                .thenThrow(new IllegalStateException("reconcile boom"));
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        // refreshSources 排序后 qa/NACOS 在前、uat/ALIYUN 在后
        assertEquals(5, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertProgress(events.get(1), "SCAN_SOURCE", "RUNNING",
                0, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                1, 2, nacosSource.getSourceKey(), "INTERNAL_ERROR");
        assertProgress(events.get(3), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertProgress(events.get(4), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
    }

    @Test
    void refreshWildcardPreservesCatalogErrorCodeWhenSingleSourceScanThrows() {
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Collections.singletonList(aliyunAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        // CatalogException 的 errorCode 保留进 FAILED 事件与终态聚合（全失败 → FAILED + 首失败码）
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_BUSY));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("FAILED", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY,
                result.getErrorCode());
        assertEquals(3, events.size());
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                1, 1, aliyunSource.getSourceKey(), "SOURCE_BUSY");
    }

    @Test
    void refreshWildcardHonorsCancellationDuringDiscovery() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        // 不 stub require(ALIYUN)：取消生效时它不应被触及（strict stubs 同时锁定这一点）
        AtomicBoolean cancelled = new AtomicBoolean(false);
        // refreshSources 排序后 qa/NACOS 在前：首个范围发现完成后取消到达，
        // 下一范围不再发现，已收集计数保留在 CANCELLED 终态里
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenAnswer(invocation -> {
                    cancelled.set(true);
                    return InfrastructureSourceDiscovery.success(
                            Collections.singletonList(nacosSource), NOW);
                });

        InfrastructureResourceRefreshVO result = service.refresh(
                null, BOTH, ignored -> { }, cancelled::get);

        assertEquals("CANCELLED", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertNull(result.getErrorCode());
        verify(secondaryProvider, never()).discoverSources(
                any(InfrastructureScanScope.class));
        verifyNoInteractions(coordinator);
    }

    @ParameterizedTest(name = "policy rejection {0} stops refresh discovery")
    @ValueSource(strings = {
            "CATALOG_NOT_READY", "SCOPE_FORBIDDEN", "SOURCE_DISABLED",
            "SOURCE_REGISTRATION_INVALID", "UNSUPPORTED_RESOURCE_TYPE"
    })
    void refreshStopsBeforeProviderWhenPolicyRejects(String errorName) {
        InfrastructureCatalogErrorCode errorCode =
                InfrastructureCatalogErrorCode.valueOf(errorName);
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(errorCode))
                .when(policy).requireRefreshScope(
                        any(InfrastructureRefreshScope.class), eq(BOTH));

        assertCode(errorCode, () -> service.refresh(refreshRequest(), BOTH));

        verify(policy).requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH));
        verifyNoInteractions(providerRegistry, provider, coordinator,
                catalogMapper, scanStateMapper, scannerRegistry, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshRejectsEmptyMismatchedMalformedAndAmbiguousAllowedScopesBeforeProvider() {
        InfrastructureResourceRefreshRequest request = refreshRequest(
                "uat", InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.ROCKETMQ, "rocket-a",
                Collections.singleton(InfrastructureResourceType.TOPIC));
        InfrastructureAllowedLocation valid = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        List<List<InfrastructureAllowedLocation>> invalidScopes = Arrays.asList(
                Collections.singletonList(null),
                Collections.singletonList(allowed(
                        InfrastructureProviderType.ALIYUN, "qa",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-a")),
                Collections.singletonList(allowed(
                        InfrastructureProviderType.SELF_HOSTED, "uat",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-a")),
                Collections.singletonList(allowed(
                        InfrastructureProviderType.ALIYUN, "uat",
                        InfrastructureProductType.KAFKA,
                        "rocket-a", "instance-a")),
                Collections.singletonList(allowed(
                        InfrastructureProviderType.ALIYUN, "uat",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-b", "instance-a")),
                Collections.singletonList(InfrastructureAllowedLocation.builder()
                        .providerType(InfrastructureProviderType.ALIYUN)
                        .environment("uat")
                        .regionId(null)
                        .productType(InfrastructureProductType.ROCKETMQ)
                        .registrationAlias("rocket-a")
                        .instanceId("instance-a")
                        .build()),
                Arrays.asList(valid, valid));

        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(null);
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(request, BOTH));
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.emptyList());
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(request, BOTH));
        for (List<InfrastructureAllowedLocation> invalidScope : invalidScopes) {
            when(policy.requireRefreshScope(
                    any(InfrastructureRefreshScope.class), eq(BOTH)))
                    .thenReturn(invalidScope);
            assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                    () -> service.refresh(request, BOTH));
        }

        verify(policy, times(invalidScopes.size() + 2)).requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH));
        verifyNoInteractions(providerRegistry, provider, coordinator,
                catalogMapper, scanStateMapper, scannerRegistry, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @ParameterizedTest(name = "malformed allowed tuple {0} fails before provider")
    @MethodSource("malformedRefreshAllowedScopes")
    void refreshRejectsProviderSpecificMalformedAllowedTupleBeforeProvider(
            String description,
            InfrastructureResourceRefreshRequest request,
            InfrastructureAllowedLocation malformed) {
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(malformed));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> service.refresh(request, BOTH));

        verifyNoInteractions(providerRegistry, provider, coordinator,
                catalogMapper, scanStateMapper, scannerRegistry, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    private static Stream<Arguments> malformedRefreshAllowedScopes() {
        InfrastructureResourceRefreshRequest aliyunRequest = refreshRequest();
        InfrastructureAllowedLocation nonCanonicalRegion = allowed(
                InfrastructureProviderType.ALIYUN, "uat", " cn-test-1 ",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureAllowedLocation nonCanonicalInstance = allowed(
                InfrastructureProviderType.ALIYUN, "uat", "cn-test-1",
                InfrastructureProductType.ROCKETMQ, "rocket-a", " instance-a ");
        InfrastructureAllowedLocation aliyunWithNacosCoordinates =
                InfrastructureAllowedLocation.builder()
                        .providerType(InfrastructureProviderType.ALIYUN)
                        .environment("uat")
                        .regionId("cn-test-1")
                        .productType(InfrastructureProductType.ROCKETMQ)
                        .registrationAlias("rocket-a")
                        .instanceId("instance-a")
                        .namespaceId("namespace-a")
                        .namespaceName("Namespace A")
                        .group("DEFAULT_GROUP")
                        .dataId("application.yml")
                        .build();
        InfrastructureResourceRefreshRequest selfHostedKafka = refreshRequest(
                "uat", InfrastructureProviderType.SELF_HOSTED,
                InfrastructureProductType.KAFKA, "rocket-local",
                Collections.singleton(InfrastructureResourceType.TOPIC));
        InfrastructureAllowedLocation selfHostedWrongProduct = allowed(
                InfrastructureProviderType.SELF_HOSTED, "uat", "cn-test-1",
                InfrastructureProductType.KAFKA,
                "rocket-local", "cluster-a");
        return Stream.of(
                Arguments.of("noncanonical region", aliyunRequest,
                        nonCanonicalRegion),
                Arguments.of("noncanonical instance", aliyunRequest,
                        nonCanonicalInstance),
                Arguments.of("aliyun nacos-only coordinates", aliyunRequest,
                        aliyunWithNacosCoordinates),
                Arguments.of("self-hosted non-rocketmq product", selfHostedKafka,
                        selfHostedWrongProduct));
    }

    @Test
    void refreshRejectsInvalidDiscoveryShapesBeforeCoordinatorWork() {
        InfrastructureResourceRefreshRequest request = refreshRequest();
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureSource source = trustedSource(allowed);
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);

        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(null);
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                () -> service.refresh(request, BOTH));
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, NOW));
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                () -> service.refresh(request, BOTH));
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.builder()
                        .status(InfrastructureScanStatus.SUCCESS)
                        .sources(Collections.singletonList(source))
                        .errorCode(InfrastructureCatalogErrorCode.SOURCE_PARTIAL)
                        .attemptedAt(NOW)
                        .build());
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                () -> service.refresh(request, BOTH));
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.emptyList(), NOW));
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(request, BOTH));

        verifyNoInteractions(coordinator, catalogMapper, scanStateMapper,
                scannerRegistry, catalogService, aliyunLinkBuilder,
                selfHostedLinkBuilder);
    }

    @Test
    void refreshPreservesTrustedSourcesFromPartialDiscovery() {
        InfrastructureResourceRefreshRequest request = refreshRequest();
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureSource source = trustedSource(allowed);
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.partial(
                        Collections.singletonList(source),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, NOW));
        when(coordinator.scanAndReconcile(eq(source), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 5L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        verify(coordinator).scanAndReconcile(eq(source), anySet(), any());
        verifyNoInteractions(catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshFiltersDiscoveryToTheExactAllowedTupleAndKeepsTrustedSources() {
        InfrastructureResourceRefreshRequest request = refreshRequest();
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat", "cn-test-1",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureSource trusted = trustedSource(allowed);
        List<InfrastructureSource> untrusted = Arrays.asList(
                trustedSource(allowed(
                        InfrastructureProviderType.ALIYUN, "qa", "cn-test-1",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-a")),
                trustedSource(allowed(
                        InfrastructureProviderType.SELF_HOSTED, "uat", "cn-test-1",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-a")),
                trustedSource(allowed(
                        InfrastructureProviderType.ALIYUN, "uat", "cn-test-1",
                        InfrastructureProductType.KAFKA,
                        "rocket-a", "instance-a")),
                trustedSource(allowed(
                        InfrastructureProviderType.ALIYUN, "uat", "cn-test-1",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-b", "instance-a")),
                trustedSource(allowed(
                        InfrastructureProviderType.ALIYUN, "uat", "cn-test-2",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-a")),
                trustedSource(allowed(
                        InfrastructureProviderType.ALIYUN, "uat", "cn-test-1",
                        InfrastructureProductType.ROCKETMQ,
                        "rocket-a", "instance-b")),
                withSourceKey(trusted, repeat('f', 64)));
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Collections.singletonList(allowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(untrusted, NOW));

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> service.refresh(request, BOTH));

        List<InfrastructureSource> mixed = new ArrayList<>(untrusted);
        mixed.add(trusted);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(mixed, NOW));
        when(coordinator.scanAndReconcile(eq(trusted), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 5L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
        verify(coordinator).scanAndReconcile(eq(trusted), anySet(), any());
        for (InfrastructureSource source : untrusted) {
            verify(coordinator, never()).scanAndReconcile(eq(source), anySet(), any());
        }
        verifyNoInteractions(catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshContinuesAfterOneTrustedSourceFailsAndAggregatesPartialResult() {
        InfrastructureResourceRefreshRequest request = refreshRequest();
        InfrastructureAllowedLocation firstAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureAllowedLocation secondAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-b");
        InfrastructureSource firstSource = trustedSource(firstAllowed);
        InfrastructureSource secondSource = trustedSource(secondAllowed);
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Arrays.asList(firstAllowed, secondAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Arrays.asList(firstSource, secondSource), NOW));
        when(coordinator.scanAndReconcile(eq(firstSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, NOW));
        when(coordinator.scanAndReconcile(eq(secondSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 5L));

        InfrastructureResourceRefreshVO result = service.refresh(request, BOTH);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        InOrder order = inOrder(coordinator);
        order.verify(coordinator).scanAndReconcile(eq(firstSource), anySet(), any());
        order.verify(coordinator).scanAndReconcile(eq(secondSource), anySet(), any());
        verifyNoInteractions(catalogMapper, scanStateMapper, scannerRegistry,
                catalogService, aliyunLinkBuilder, selfHostedLinkBuilder);
    }

    @Test
    void refreshReportsSafeProgressAndCancelsBetweenSources() {
        InfrastructureResourceRefreshRequest request = refreshRequest();
        InfrastructureAllowedLocation firstAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a");
        InfrastructureAllowedLocation secondAllowed = allowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-b");
        InfrastructureSource firstSource = trustedSource(firstAllowed);
        InfrastructureSource secondSource = trustedSource(secondAllowed);
        when(policy.requireRefreshScope(
                any(InfrastructureRefreshScope.class), eq(BOTH)))
                .thenReturn(Arrays.asList(firstAllowed, secondAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(provider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Arrays.asList(firstSource, secondSource), NOW));
        when(coordinator.scanAndReconcile(eq(firstSource), anySet(), any()))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    Consumer<InfrastructureScanProgress> scanObserver =
                            invocation.getArgument(2);
                    scanObserver.accept(new InfrastructureScanProgress(
                            "READ_COLUMNS", "COMPLETED", 250, 1042));
                    return InfrastructureScanBatch.failed(
                            InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, NOW);
                });
        List<InfrastructureResourceRefreshProgress> progress = new ArrayList<>();
        AtomicInteger finishedSources = new AtomicInteger();

        InfrastructureResourceRefreshVO result = service.refresh(
                request, BOTH,
                event -> {
                    progress.add(event);
                    if ("SCAN_SOURCE".equals(event.getStage())
                            && event.getSourceKey() != null
                            && !"RUNNING".equals(event.getStatus())) {
                        finishedSources.incrementAndGet();
                    }
                },
                () -> finishedSources.get() > 0);

        assertEquals("CANCELLED", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals("DISCOVER_SOURCES", progress.get(0).getStage());
        assertEquals(2, progress.get(0).getTotal());
        assertEquals("ROCKETMQ source 1/2", progress.get(1).getSourceDisplayName());
        assertEquals("RUNNING", progress.get(1).getStatus());
        assertEquals("READ_COLUMNS", progress.get(2).getStage());
        assertEquals(0, progress.get(2).getCompleted());
        assertEquals(2, progress.get(2).getTotal());
        assertEquals(Integer.valueOf(250),
                progress.get(2).getProcessedResources());
        assertEquals(Integer.valueOf(1042),
                progress.get(2).getTotalResources());
        assertEquals("ROCKETMQ source 1/2",
                progress.get(2).getSourceDisplayName());
        assertEquals("FAILED", progress.get(3).getStatus());
        assertEquals("SOURCE_TIMEOUT", progress.get(3).getReasonCode());
        assertEquals(4, progress.size());
        assertFalse(progress.toString().contains("instance-a"));
        assertFalse(progress.toString().contains("instance-b"));
        assertFalse(progress.toString().contains("rocket-a"));
        verify(coordinator, never()).scanAndReconcile(eq(secondSource), anySet(), any());
    }
    private static Stream<Arguments> refreshCanonicalizationCases() {
        return Stream.of(
                Arguments.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureProductType.REDIS,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)),
                Arguments.of(InfrastructureResourceType.TOPIC,
                        InfrastructureProductType.ROCKETMQ,
                        Collections.unmodifiableSet(EnumSet.of(
                                InfrastructureResourceType.INSTANCE,
                                InfrastructureResourceType.TOPIC))),
                Arguments.of(InfrastructureResourceType.CONSUMER_GROUP,
                        InfrastructureProductType.ROCKETMQ,
                        Collections.unmodifiableSet(EnumSet.of(
                                InfrastructureResourceType.INSTANCE,
                                InfrastructureResourceType.CONSUMER_GROUP))),
                Arguments.of(InfrastructureResourceType.TABLE,
                        InfrastructureProductType.RDS,
                        Collections.unmodifiableSet(EnumSet.of(
                                InfrastructureResourceType.INSTANCE,
                                InfrastructureResourceType.TABLE))));
    }

    private static String repeat(char value, int count) {
        StringBuilder result = new StringBuilder(count);
        for (int index = 0; index < count; index++) {
            result.append(value);
        }
        return result.toString();
    }

    private static InfrastructureResourceQuery query() {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setEnvironments(Collections.singletonList("uat"));
        query.setProductTypes(Collections.singletonList(
                InfrastructureProductType.ROCKETMQ));
        query.setResourceTypes(Collections.singletonList(
                InfrastructureResourceType.TOPIC));
        return query;
    }

    private static InfrastructureResourceQuery tableQuery() {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setEnvironments(Collections.singletonList("uat"));
        query.setProductTypes(Collections.singletonList(InfrastructureProductType.MYSQL));
        query.setResourceTypes(Collections.singletonList(InfrastructureResourceType.TABLE));
        return query;
    }

    private static InfrastructureResourceVerifyRequest verifyRequest() {
        return verifyRequest(repeat('a', 64),
                InfrastructureVerifyScope.RESOURCE_ONLY);
    }

    private static InfrastructureResourceVerifyRequest verifyRequest(
            String resourceKey, InfrastructureVerifyScope scope) {
        InfrastructureResourceVerifyRequest request =
                new InfrastructureResourceVerifyRequest();
        request.setResourceKey(resourceKey);
        request.setScope(scope);
        return request;
    }

    private static InfrastructureResourceLiveSearchRequest liveRequest() {
        InfrastructureResourceLiveSearchRequest request =
                new InfrastructureResourceLiveSearchRequest();
        request.setKeyword("orders");
        request.setEnvironment("uat");
        request.setProductType(InfrastructureProductType.ROCKETMQ);
        request.setResourceType(InfrastructureResourceType.TOPIC);
        return request;
    }

    private static InfrastructureResourceRefreshRequest refreshRequest() {
        return refreshRequest("uat", InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.ROCKETMQ, "rocket-a",
                Collections.singleton(InfrastructureResourceType.TOPIC));
    }

    private static InfrastructureResourceRefreshRequest refreshRequest(
            String environment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        InfrastructureResourceRefreshRequest request =
                new InfrastructureResourceRefreshRequest();
        request.setEnvironment(environment);
        request.setProviderType(providerType);
        request.setProductType(productType);
        request.setRegistrationAlias(registrationAlias);
        request.setRequestedResourceTypes(requestedResourceTypes);
        return request;
    }

    private static InfrastructureConsoleLinkRequest linkRequest() {
        InfrastructureConsoleLinkRequest request = new InfrastructureConsoleLinkRequest();
        request.setResourceKey(repeat('a', 64));
        request.setPageType(InfrastructureConsolePageType.TOPIC);
        return request;
    }

    private static InfrastructureAllowedLocation refreshAllowed(
            InfrastructureProviderType providerType,
            String environment,
            InfrastructureProductType productType,
            String registrationAlias,
            String instanceId,
            InfrastructureResourceType firstType,
            InfrastructureResourceType... restTypes) {
        return InfrastructureAllowedLocation.builder()
                .providerType(providerType)
                .environment(environment)
                .regionId("cn-test-1")
                .productType(productType)
                .registrationAlias(registrationAlias)
                .instanceId(instanceId)
                .allowedResourceTypes(EnumSet.of(firstType, restTypes))
                .build();
    }

    private static void assertProgress(
            InfrastructureResourceRefreshProgress event,
            String stage,
            String status,
            int completed,
            int total,
            String sourceKey,
            String reasonCode) {
        assertEquals(stage, event.getStage());
        assertEquals(status, event.getStatus());
        assertEquals(completed, event.getCompleted());
        assertEquals(total, event.getTotal());
        assertEquals(sourceKey, event.getSourceKey());
        assertEquals(reasonCode, event.getReasonCode());
    }

    private static InfrastructureAllowedLocation allowed(
            InfrastructureProviderType providerType,
            String environment,
            InfrastructureProductType productType,
            String registrationAlias,
            String instanceId) {
        return allowed(providerType, environment, "cn-test-1", productType,
                registrationAlias, instanceId);
    }

    private static InfrastructureAllowedLocation allowed(
            InfrastructureProviderType providerType,
            String environment,
            String regionId,
            InfrastructureProductType productType,
            String registrationAlias,
            String instanceId) {
        return InfrastructureAllowedLocation.builder()
                .providerType(providerType)
                .environment(environment)
                .regionId(regionId)
                .productType(productType)
                .registrationAlias(registrationAlias)
                .instanceId(instanceId)
                .build();
    }

    private static String sourceKey(InfrastructureAllowedLocation location) {
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(location.getProviderType())
                .environment(location.getEnvironment())
                .regionId(location.getRegionId())
                .productType(location.getProductType())
                .registrationAlias(location.getRegistrationAlias())
                .instanceId(location.getInstanceId())
                .clusterAlias(location.getProviderType()
                        == InfrastructureProviderType.SELF_HOSTED
                        ? location.getRegistrationAlias() : null)
                .namespaceId(location.getNamespaceId())
                .namespaceName(location.getNamespaceName())
                .group(location.getGroup())
                .dataId(location.getDataId())
                .safeAttributes(Collections.emptyMap())
                .build();
        return new InfrastructureResourceKeyFactory().sourceKey(source);
    }

    private static InfrastructureSource trustedSource(
            InfrastructureAllowedLocation location) {
        InfrastructureSource candidate = InfrastructureSource.builder()
                .providerType(location.getProviderType())
                .environment(location.getEnvironment())
                .regionId(location.getRegionId())
                .productType(location.getProductType())
                .registrationAlias(location.getRegistrationAlias())
                .instanceId(location.getInstanceId())
                .instanceName(location.getInstanceId())
                .clusterAlias(location.getProviderType()
                        == InfrastructureProviderType.SELF_HOSTED
                        ? location.getRegistrationAlias() : null)
                .namespaceId(location.getNamespaceId())
                .namespaceName(location.getNamespaceName())
                .group(location.getGroup())
                .dataId(location.getDataId())
                .safeAttributes(Collections.emptyMap())
                .build();
        String sourceKey = new InfrastructureResourceKeyFactory()
                .sourceKey(candidate);
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(candidate.getProviderType())
                .environment(candidate.getEnvironment())
                .regionId(candidate.getRegionId())
                .productType(candidate.getProductType())
                .registrationAlias(candidate.getRegistrationAlias())
                .instanceId(candidate.getInstanceId())
                .instanceName(candidate.getInstanceName())
                .clusterAlias(candidate.getClusterAlias())
                .namespaceId(candidate.getNamespaceId())
                .namespaceName(candidate.getNamespaceName())
                .group(candidate.getGroup())
                .dataId(candidate.getDataId())
                .connectionLocator(candidate.getConnectionLocator())
                .safeAttributes(candidate.getSafeAttributes())
                .build();
    }

    private static InfrastructureSource withSourceKey(
            InfrastructureSource source, String sourceKey) {
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(source.getProviderType())
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator())
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private static InfrastructureAllowedLocation allowed(
            InfrastructureResourceCatalog row) {
        return InfrastructureAllowedLocation.builder()
                .providerType(row.getProviderType())
                .environment(row.getEnvironment())
                .regionId(row.getRegionId())
                .productType(row.getProductType())
                .registrationAlias(row.getRegistrationAlias())
                .instanceId(row.getInstanceId())
                .namespaceId(row.getNamespaceId())
                .namespaceName(row.getNamespaceName())
                .group(row.getConfigGroup())
                .dataId(row.getDataId())
                .build();
    }

    private static InfrastructureAllowedLocation dynamicNacosAllowedLocation() {
        return dynamicNacosAllowedLocation("public");
    }

    private static InfrastructureAllowedLocation dynamicNacosAllowedLocation(
            String group) {
        return InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("aliyun-qa")
                .instanceId("mse-a1b2c3d4")
                .namespaceId("qa")
                .namespaceName("qa")
                .group(group)
                .connectionDataIds(true)
                .allowedResourceTypes(new LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TABLE)))
                .build();
    }

    private static InfrastructureSource dynamicNacosSource(
            InfrastructureAllowedLocation allowed, String dataId) {
        return dynamicNacosSource(allowed, allowed.getGroup(), dataId);
    }

    private static InfrastructureSource dynamicNacosSource(
            InfrastructureAllowedLocation allowed, String group, String dataId) {
        SourceLocator locator = new SourceLocator(
                "connection-a", "locator-source-a", allowed.getRegionId(),
                allowed.getInstanceId(), "qa-config-nacos",
                allowed.getNamespaceId(), allowed.getNamespaceName(),
                group, dataId, "properties", "DATABASE", "MYSQL");
        InfrastructureSource candidate = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment(allowed.getEnvironment())
                .regionId(allowed.getRegionId())
                .productType(allowed.getProductType())
                .registrationAlias(allowed.getRegistrationAlias())
                .instanceId(allowed.getInstanceId())
                .instanceName(locator.getInstanceName())
                .namespaceId(allowed.getNamespaceId())
                .namespaceName(allowed.getNamespaceName())
                .group(group)
                .dataId(dataId)
                .connectionLocator(locator)
                .safeAttributes(Collections.emptyMap())
                .build();
        return withSourceKey(candidate,
                new InfrastructureResourceKeyFactory().sourceKey(candidate));
    }

    private static InfrastructureResourceCatalog row(
            InfrastructureProviderType providerType,
            String environment,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            String resourceName,
            String parentPath,
            String registrationAlias,
            String instanceId) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setResourceKey(repeat('a', 64));
        row.setSourceKey(repeat('b', 64));
        row.setProviderType(providerType);
        row.setEnvironment(environment);
        row.setRegionId("cn-test-1");
        row.setProductType(productType);
        row.setResourceType(resourceType);
        row.setResourceName(resourceName);
        row.setLogicalResourceName(resourceName);
        row.setShardPattern(InfrastructureShardPattern.PHYSICAL_ONLY);
        row.setParentPath(parentPath);
        row.setRegistrationAlias(registrationAlias);
        row.setInstanceId(instanceId);
        row.setInstanceName("Instance A");
        row.setSafeAttributes("{}");
        row.setActive(true);
        row.setLastSeenAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        row.setUpdateTime(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        return row;
    }

    private static InfrastructureResourceCatalog logicalShardRow(
            String physicalName,
            String logicalName,
            String parentPath,
            String logicalFamilyKey,
            String structureFingerprint) {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, physicalName, parentPath,
                "nacos-a", "mse-a");
        row.setLogicalResourceName(logicalName);
        row.setLogicalFamilyKey(logicalFamilyKey);
        row.setStructureFingerprint(structureFingerprint);
        row.setShardPattern(InfrastructureShardPattern.NUMERIC_SLOT);
        return row;
    }

    private static InfrastructureResourceCatalog nacosTableRow() {
        InfrastructureResourceCatalog row = row(
                InfrastructureProviderType.NACOS, "uat",
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "orders", "trade",
                "nacos-a", "mse-a");
        row.setNamespaceId("namespace-id");
        row.setNamespaceName("Namespace Display");
        row.setConfigGroup("DATABASE_GROUP");
        row.setDataId("mysql.yml");
        setComputedSourceKey(row);
        return row;
    }

    private static InfrastructureResourceScanState locatorState(
            InfrastructureResourceCatalog row,
            String connectionId,
            String connectionSourceKey,
            String configFormat,
            String category) {
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        state.setSourceKey(row.getSourceKey());
        state.setLocatorConnectionId(connectionId);
        state.setLocatorSourceKey(connectionSourceKey);
        state.setLocatorConfigFormat(configFormat);
        state.setLocatorCategory(category);
        return state;
    }

    private static InfrastructureResourceScanState validLocatorState(
            InfrastructureResourceCatalog row) {
        String locatorSourceKey = locatorDigest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        String connectionId = "infra-" + locatorDigest(
                locatorSourceKey, row.getInstanceName(), row.getNamespaceName(),
                "yaml", "DATABASE", row.getProductType().name());
        return locatorState(row, connectionId, locatorSourceKey,
                "yaml", "DATABASE");
    }

    /** 1.0.5：ES 定位态（类目 SEARCH——连接中心权威映射，scan_state 实证）。 */
    private static InfrastructureResourceScanState searchLocatorState(
            InfrastructureResourceCatalog row) {
        String locatorSourceKey = locatorDigest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        String connectionId = "infra-" + locatorDigest(
                locatorSourceKey, row.getInstanceName(), row.getNamespaceName(),
                "yaml", "SEARCH", row.getProductType().name());
        return locatorState(row, connectionId, locatorSourceKey,
                "yaml", "SEARCH");
    }

    /** 1.0.5：KAFKA 定位态（类目 MESSAGE_QUEUE——连接中心权威映射，scan_state 实证）。 */
    private static InfrastructureResourceScanState kafkaLocatorState(
            InfrastructureResourceCatalog row) {
        String locatorSourceKey = locatorDigest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        String connectionId = "infra-" + locatorDigest(
                locatorSourceKey, row.getInstanceName(), row.getNamespaceName(),
                "yaml", "MESSAGE_QUEUE", row.getProductType().name());
        return locatorState(row, connectionId, locatorSourceKey,
                "yaml", "MESSAGE_QUEUE");
    }

    private static String locatorDigest(String... values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                if (value == null) {
                    updateLength(digest, -1);
                } else {
                    byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
                    updateLength(digest, encoded.length);
                    digest.update(encoded);
                }
            }
            StringBuilder result = new StringBuilder();
            for (byte value : digest.digest()) {
                result.append(String.format(
                        Locale.ROOT, "%02x", value & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void updateLength(MessageDigest digest, int length) {
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
    }

    private static InfrastructureVerificationResult verificationResult(
            InfrastructureResourceCatalog row,
            InfrastructureVerificationStatus status,
            InfrastructureCatalogErrorCode errorCode) {
        return InfrastructureVerificationResult.builder()
                .status(status)
                .sourceKey(row.getSourceKey())
                .resourceKey(row.getResourceKey())
                .errorCode(errorCode)
                .attemptedAt(NOW)
                .durationMillis(10L)
                .build();
    }

    private void stubLocatorDetailChain(
            InfrastructureResourceCatalog row, InfrastructureAccessScope access) {
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(row.getSourceKey());
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        state.setLastAttemptAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        stubNoteTargetChain(row, access);
        when(scanStateMapper.selectBySourceKeys(
                eq(runtime.origin()), anyList()))
                .thenReturn(Collections.singletonList(state));
    }

    /**
     * 2026-11-22 V21：note 目标链的薄 stub（stubLocatorDetailChain 去掉 scanState 段）
     * ——getNote/upsertNote 的三道门禁不取扫描态，复用全量 stub 会触发
     * UnnecessaryStubbingException（本套件 Mockito 严格模式）。
     */
    private void stubNoteTargetChain(
            InfrastructureResourceCatalog row, InfrastructureAccessScope access) {
        when(catalogMapper.selectByResourceKey(
                runtime.origin(), row.getResourceKey())).thenReturn(row);
        when(policy.allowedCatalogScope(eq(access),
                eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowed(row)));
        when(catalogMapper.selectLogicalFamilyLocations(
                runtime.origin(), row.getLogicalFamilyKey(), row.getResourceKey()))
                .thenReturn(Collections.singletonList(row));
    }

    private static void setComputedSourceKey(InfrastructureResourceCatalog row) {
        InfrastructureSource source = source(row, null);
        row.setSourceKey(new InfrastructureResourceKeyFactory().sourceKey(source));
    }

    private void useE2eRuntime() {
        service.shutdown();
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("e2e");
        runtime = new InfrastructureCatalogRuntime(environment);
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
    }

    private void verifyNoInfrastructureInteractions() {
        verifyNoInteractions(catalogMapper, scanStateMapper, policy,
                providerRegistry, provider, secondaryProvider, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder,
                selfHostedLinkBuilder);
    }

    private static InfrastructureSource source(
            InfrastructureResourceCatalog row, SourceLocator locator) {
        return InfrastructureSource.builder()
                .providerType(row.getProviderType())
                .environment(row.getEnvironment())
                .regionId(row.getRegionId())
                .productType(row.getProductType())
                .registrationAlias(row.getRegistrationAlias())
                .instanceId(row.getInstanceId())
                .instanceName(row.getInstanceName())
                .clusterAlias(row.getProviderType()
                        == InfrastructureProviderType.SELF_HOSTED
                        ? row.getRegistrationAlias() : null)
                .namespaceId(row.getNamespaceId())
                .namespaceName(row.getNamespaceName())
                .group(row.getConfigGroup())
                .dataId(row.getDataId())
                .connectionLocator(locator)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static void assertCode(
            InfrastructureCatalogErrorCode errorCode, Executable executable) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, executable);
        assertEquals(errorCode, exception.getErrorCode());
    }

    private static void assertUnknownRejected(
            ObjectMapper mapper, String json, Class<?> requestType) {
        JsonMappingException wrapper = assertThrows(JsonMappingException.class,
                () -> mapper.readValue(json, requestType));
        Throwable cause = wrapper.getCause();
        assertNotNull(cause);
        assertEquals(InfrastructureCatalogException.class, cause.getClass());
        InfrastructureCatalogException exception =
                (InfrastructureCatalogException) cause;
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
        assertFalse(exception.toString().contains("synthetic-password"));
        assertFalse(exception.toString().contains("example.test"));
    }

    @Test
    void wildcardRefreshCoversEmptyPayloadAndIsNotConfusedByPartialFields() {
        // 7.4 遗留②（2026-09-06 定性）：WS RESOURCE_REFRESH 空 payload=通配全量刷新，
        // 是显式设计语义（convertValue 不过 bean validation，wildcardRefresh 兜底）；
        // HTTP 单来源形态的 @NotEmpty 约束与此并行不冲突。本契约锁死判定矩阵，
        // 防未来误把通配语义改成「空=passthrough 哑剧」。
        assertTrue(InfrastructureResourceLocatorServiceImpl.wildcardRefresh(null));
        assertTrue(InfrastructureResourceLocatorServiceImpl.wildcardRefresh(
                new InfrastructureResourceRefreshRequest()));
        assertTrue(InfrastructureResourceLocatorServiceImpl.wildcardRefresh(
                requestWith(null, null, null, null, new LinkedHashSet<>())));
        // 任一字段非空 = 定向刷新，不算通配
        assertFalse(InfrastructureResourceLocatorServiceImpl.wildcardRefresh(
                requestWith("prod", null, null, null, null)));
        assertFalse(InfrastructureResourceLocatorServiceImpl.wildcardRefresh(
                requestWith(null, null, null, null,
                        new LinkedHashSet<>(Collections.singletonList(
                                InfrastructureResourceType.TOPIC)))));
    }

    private static InfrastructureResourceRefreshRequest requestWith(
            String environment, InfrastructureProviderType providerType,
            InfrastructureProductType productType, String registrationAlias,
            Set<InfrastructureResourceType> resourceTypes) {
        InfrastructureResourceRefreshRequest request = new InfrastructureResourceRefreshRequest();
        request.setEnvironment(environment);
        request.setProviderType(providerType);
        request.setProductType(productType);
        request.setRegistrationAlias(registrationAlias);
        request.setRequestedResourceTypes(resourceTypes);
        return request;
    }

    // ===== /sources（来源声明，2026-11-13）=====

    private static InfrastructureSourceRegistryRow registryRow(
            String sourceKey, InfrastructureResourceType resourceType) {
        InfrastructureSourceRegistryRow row = new InfrastructureSourceRegistryRow();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setSourceKey(sourceKey);
        row.setProviderType(InfrastructureProviderType.NACOS);
        row.setEnvironment("qa");
        row.setProductType(InfrastructureProductType.MYSQL);
        row.setRegistrationAlias("mysql-a");
        row.setResourceType(resourceType);
        return row;
    }

    @Test
    void sourcesExposeRegistryFactsAndScanCounts() {
        String sourceKey = AUTHORIZED_SOURCE_KEYS.get(0);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL, "mysql-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectSourceRegistryRows(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Arrays.asList(
                        registryRow(sourceKey, InfrastructureResourceType.DATABASE),
                        registryRow(sourceKey, InfrastructureResourceType.TABLE)));
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(sourceKey);
        state.setResourceCount(7);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        state.setLastSuccessAt(LocalDateTime.of(2026, 11, 12, 9, 20));
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(state));

        List<InfrastructureSourceDescriptorVO> descriptors = service.sources(BOTH);

        assertEquals(1, descriptors.size());
        InfrastructureSourceDescriptorVO descriptor = descriptors.get(0);
        // 来源键/优先级/计数/状态全部来自持久化事实
        assertEquals(sourceKey, descriptor.getSourceId());
        assertEquals(10, descriptor.getPriority());
        assertEquals(7L, descriptor.getItemCount());
        assertEquals("SUCCESS", descriptor.getScanStatus());
        // 标签由注册表行聚合：产品 · 环境 · 注册别名
        assertEquals("MYSQL · qa · mysql-a", descriptor.getSourceLabel());
        assertEquals("contains", descriptor.getKeywordMode());
        // 2026-11-13：默认命中字段里去掉了 instanceName —— 它从未进入检索投影的
        // search_text，页面不再对一个不存在的命中字段做承诺。断言跟到**真实口径**
        // （与 InfrastructureMatchRuleRegistry.SEARCHABLE_FIELDS 同源）。
        assertEquals(
                Arrays.asList("resourceName", "logicalResourceName", "parentPath"),
                descriptor.getKeywordFields());
        // 规则同样是事实：该来源实际产出的资源类型 + 环境
        assertEquals(2, descriptor.getRules().size());
        assertEquals("resourceType", descriptor.getRules().get(0).getField());
        assertEquals(Arrays.asList("DATABASE", "TABLE"), descriptor.getRules().get(0).getValue());
        assertEquals("environment", descriptor.getRules().get(1).getField());
        assertEquals("qa", descriptor.getRules().get(1).getValue());
        // 契约骨架可复制：去数据、含优先级与规则
        assertTrue(descriptor.getContract().contains("priority: 10"));
        assertTrue(descriptor.getContract().contains("mode: contains"));
        assertTrue(descriptor.getContract().contains("resourceType in [DATABASE, TABLE]"));
        // 未在 yml 声明规则 → 展示的是内置默认，必须显式标成「未声明」，
        // 否则接入方会去改一个根本不存在的键。
        assertFalse(descriptor.isRuleDeclared(), "未声明规则时 ruleDeclared 必须为 false");
        assertTrue(descriptor.isMatchEnabled(), "默认参与检索");
    }

    /**
     * 2026-11-22 波14 W-J4（S4 缺口）：/sources 出参携带扫描轮实况三字段——
     * lastAttemptAt/durationMillis/resourceCount，命名与详情侧
     * {@code InfrastructureResourceScanStateVO} 同名同义——控制台/agent 能答
     * 「这个源上次什么时候试的 / 扫了多久 / 扫到几个」。
     * 列缺席（存量 state 行三列 null）时出参保持 null：诚实降级，不造默认。
     */
    @Test
    void sourcesCarryScanAttemptDurationAndResourceCount() {
        String sourceKey = AUTHORIZED_SOURCE_KEYS.get(0);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL, "mysql-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectSourceRegistryRows(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(
                        registryRow(sourceKey, InfrastructureResourceType.DATABASE)));
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(sourceKey);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        // lastAttemptAt 与 lastSuccessAt 故意错开：失败轮也有尝试时间，两字段分工
        state.setLastAttemptAt(LocalDateTime.of(2026, 11, 12, 9, 30));
        state.setLastSuccessAt(LocalDateTime.of(2026, 11, 12, 9, 20));
        state.setDurationMillis(1500L);
        state.setResourceCount(7);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(state));

        InfrastructureSourceDescriptorVO descriptor = service.sources(BOTH).get(0);

        assertEquals("2026-11-12T09:30", descriptor.getLastAttemptAt());
        assertEquals("2026-11-12T09:20", descriptor.getLastSuccessAt());
        assertEquals(Long.valueOf(1500L), descriptor.getDurationMillis());
        assertEquals(Integer.valueOf(7), descriptor.getResourceCount());
    }

    /** 扫描实况三字段在 state 行无值时出参 null——null=未记录，不与「扫了 0 个」混同。 */
    @Test
    void sourcesLeaveScanTimingFieldsNullWhenColumnsAbsent() {
        String sourceKey = AUTHORIZED_SOURCE_KEYS.get(0);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL, "mysql-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectSourceRegistryRows(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(
                        registryRow(sourceKey, InfrastructureResourceType.DATABASE)));
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(sourceKey);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(state));

        InfrastructureSourceDescriptorVO descriptor = service.sources(BOTH).get(0);

        assertNull(descriptor.getLastAttemptAt());
        assertNull(descriptor.getDurationMillis());
        assertNull(descriptor.getResourceCount());
    }

    /**
     * 声明了自定义规则时：下发值、yml 片段、契约骨架**三处必须是同一份生效值**。
     *
     * <p>这是「可配」与「可读」的分界线：只要其中一处还写常量，页面就会一边显示自定义规则、
     * 一边给出一段与之无关的样本，接入方复制出去就得到另一套行为。
     */
    @Test
    void declaredMatchRuleIsReflectedInFieldsModeAndYamlTranscript() {
        String sourceKey = AUTHORIZED_SOURCE_KEYS.get(0);
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL, "mysql-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectSourceRegistryRows(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.singletonList(
                        registryRow(sourceKey, InfrastructureResourceType.DATABASE)));
        when(scanStateMapper.selectBySourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_SOURCE_KEYS)))
                .thenReturn(Collections.emptyList());

        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        rule.setFields(Arrays.asList("resourceName", "parentPath"));
        rule.setKeywordMode(InfrastructureKeywordMode.GLOB);
        Map<String, InfrastructureSourceMatchRule> rules =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>();
        rules.put(sourceKey, rule);
        InfrastructureModuleProperties declared = new InfrastructureModuleProperties();
        declared.getResourceCatalog().setSourceMatchRules(rules);
        InfrastructureResourceLocatorServiceImpl withRules = newServiceWith(declared);

        InfrastructureSourceDescriptorVO descriptor = withRules.sources(BOTH).get(0);

        assertEquals(Arrays.asList("resourceName", "parentPath"), descriptor.getKeywordFields());
        assertEquals("glob", descriptor.getKeywordMode());
        assertTrue(descriptor.isRuleDeclared(), "已声明规则必须自报 declared");
        assertTrue(descriptor.isMatchEnabled());
        assertEquals("infrastructure.resource-catalog.source-match-rules." + sourceKey,
                descriptor.getMatchRuleKey());
        // yml 片段是生效值的转录：字段、模式都在，且不是默认值
        assertTrue(descriptor.getMatchRuleYaml().contains("fields: [resourceName, parentPath]"),
                descriptor.getMatchRuleYaml());
        assertTrue(descriptor.getMatchRuleYaml().contains("keyword-mode: glob"),
                descriptor.getMatchRuleYaml());
        // 契约骨架的 match 段也跟随
        assertTrue(descriptor.getContract().contains("mode: glob"), descriptor.getContract());
        assertTrue(descriptor.getContract().contains("fields: [resourceName, parentPath]"),
                descriptor.getContract());
    }

    /** 复制一个「注入了指定 properties」的服务实例（其余依赖与原 fixture 相同）。 */
    private InfrastructureResourceLocatorServiceImpl newServiceWith(
            InfrastructureModuleProperties declared) {
        return new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder, selfHostedLinkBuilder,
                declared, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
    }

    @Test
    void sourcesShortCircuitWhenNoAuthorizedSourceKeys() {
        InfrastructureAllowedLocation allowed = allowed(
                InfrastructureProviderType.NACOS, "qa",
                InfrastructureProductType.MYSQL, "mysql-a", "instance-a");
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowed));
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());

        List<InfrastructureSourceDescriptorVO> descriptors = service.sources(BOTH);

        // fail-closed：无授权来源时直接空列表，不触注册表/扫描状态查询
        assertTrue(descriptors.isEmpty());
        verify(catalogMapper, never()).selectSourceRegistryRows(any(), anyList());
        verify(scanStateMapper, never()).selectBySourceKeys(any(), anyList());
    }

    @Test
    void sourcesRequireViewScope() {
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> service.sources(new InfrastructureAccessScope(false, true)));
    }
}
