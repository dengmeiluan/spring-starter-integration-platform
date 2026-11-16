package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceCatalogService;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanCoordinator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Task 7：suggest 切投影表单查（search_text @@@ pdb.phrase_prefix + pdb.score 排序），
 * prefix/contains 两段 LIKE 合并退役——断言意图随链路更新：单查直出、绑定参数免
 * LIKE 转义、limit 钳制、权限下推（越权修复先例：无权组 → 空建议）、
 * 同名组去重 + 截断。2.0.0 性能终局（V7）：allowed 先经源注册表解析授权
 * source_key 数组（selectAuthorizedSourceKeys）再单列 IN 下推 EXISTS 半连接。
 */
@ExtendWith(MockitoExtension.class)
class InfrastructureResourceSuggestServiceTest {

    private static final InfrastructureAccessScope VIEW =
            new InfrastructureAccessScope(true, false);
    private static final InfrastructureAccessScope NONE =
            new InfrastructureAccessScope(false, false);
    private static final Instant NOW = Instant.parse("2026-07-24T03:00:00Z");
    private static final String IDENTITY = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Mock
    private InfrastructureResourceCatalogMapper catalogMapper;
    @Mock
    private InfrastructureResourceScanStateMapper scanStateMapper;
    @Mock
    private InfrastructureResourcePolicy policy;
    @Mock
    private InfrastructureSourceProviderRegistry providerRegistry;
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
    private InfrastructureResourceSearchDocMapper docMapper;

    private InfrastructureResourceLocatorServiceImpl service;

    @BeforeEach
    void setUp() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                new InfrastructureCatalogRuntime(new MockEnvironment()));
        service.setSearchDocMapper(docMapper);
    }

    @AfterEach
    void shutdownService() throws Exception {
        if (service != null) {
            // shutdown() 为包私有方法，这里通过反射释放实时搜索线程池
            java.lang.reflect.Method shutdown = InfrastructureResourceLocatorServiceImpl
                    .class.getDeclaredMethod("shutdown");
            shutdown.setAccessible(true);
            shutdown.invoke(service);
        }
    }

    @Test
    void blankKeywordReturnsEmptyListWithoutQueryingMapper() {
        assertTrue(service.suggest(null, 8, VIEW).isEmpty());
        assertTrue(service.suggest("", 8, VIEW).isEmpty());
        assertTrue(service.suggest("   ", 8, VIEW).isEmpty());

        verifyNoInteractions(catalogMapper, docMapper);
        verifyNoInteractions(policy);
    }

    @Test
    void suggestionsComeFromASingleProjectionQueryWithoutLegacyLikeMappers() {
        stubAllowedScope();
        when(docMapper.suggest(eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList("orders")),
                eq(2), any()))
                .thenReturn(Arrays.asList(
                        doc("orders", InfrastructureResourceType.TABLE, 5),
                        doc("orders_archive", InfrastructureResourceType.TABLE, 1)));

        List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 2, VIEW);

        assertEquals(2, result.size());
        assertEquals("orders", result.get(0).getResourceName());
        assertEquals("TABLE", result.get(0).getResourceType());
        assertEquals(5L, result.get(0).getMemberCount());
        assertEquals("orders_archive", result.get(1).getResourceName());
        // 投影唯一路径（Task 6 决策）：物理表 LIKE 双查 mapper 已随 2.0.0 退役删除
    }

    @Test
    void multiTokenUnderscoreKeywordIsSplitIntoPhraseTokens() {
        // 2.0.3 缺陷修复回归锁：phrase_prefix 数组元素是单个 token——整串
        // 「send_exchange_bond_price_2021」作单元素不命中任何索引 token（建议恒空，
        // 实测矩阵只测过单 token 'bo' 故未暴露）。服务侧按 source_code 分词语义
        // 切成 token 数组下推（DB 实证 phrase_prefix(ARRAY['send','exchange',
        // 'bond','price','2021']) 命中两个分片族组）。
        stubAllowedScope();
        when(docMapper.suggest(any(), anyList(), anyInt(), any()))
                .thenReturn(Collections.emptyList());

        service.suggest("send_exchange_bond_price_2021", 8, VIEW);

        verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                eq(Arrays.asList("send", "exchange", "bond", "price", "2021")),
                eq(8), eq(authorizedKeys()));
    }

    @Test
    void separatorCharactersAreTokenizedNotBoundVerbatim() {
        // 旧 escapeLike 防线退役（Task 7）：参数绑定无转义面；2.0.3 起分隔符
        // （%/\/_ 等）按分词边界切掉——「10%_\x」→ token [10, x]
        stubAllowedScope();
        when(docMapper.suggest(any(), anyList(), anyInt(), any()))
                .thenReturn(Collections.emptyList());

        service.suggest("10%_\\x", 4, VIEW);

        // eq() 匹配器不可与原始值混用（Mockito InvalidUseOfMatchers）；
        // V7：第 4 参为 registry 解析出的授权 source_key 数组
        verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                eq(Arrays.asList("10", "x")), eq(4), eq(authorizedKeys()));
    }

    @Test
    void limitIsClampedBetweenOneAndTwenty() {
        stubAllowedScope();
        when(docMapper.suggest(any(), anyList(), anyInt(), any()))
                .thenReturn(Collections.emptyList());

        service.suggest("orders", 0, VIEW);
        service.suggest("orders", 100, VIEW);

        ArgumentCaptor<Integer> limits = ArgumentCaptor.forClass(Integer.class);
        verify(docMapper, times(2)).suggest(
                eq(InfrastructureCatalogOrigin.REAL), eq(Collections.singletonList("orders")),
                limits.capture(), any());
        assertEquals(Arrays.asList(1, 20), limits.getAllValues());
    }

    @Test
    void suggestResolvesAuthorizedSourceKeysAndPushesThemIntoQuery() {
        // 权限下推（V7 终局）：allowed 下推源注册表解析（selectAuthorizedSourceKeys），
        // 解析出的 source_key 数组下推 BM25 单查（EXISTS 半连接，防受限用户
        // 枚举无权组名）
        List<InfrastructureAllowedLocation> allowed = stubAllowedScope();
        when(docMapper.suggest(any(), anyList(), anyInt(), any()))
                .thenReturn(Collections.emptyList());

        service.suggest("orders", 8, VIEW);

        verify(catalogMapper).selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(allowed));
        verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList("orders")),
                eq(8), eq(authorizedKeys()));
    }

    @Test
    void suggestReturnsEmptyWhenNoAllowedLocations() {
        // 越权修复先例（Task 6）：无任何有权 location → 空建议，不触投影查询
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.emptyList());

        List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 8, VIEW);

        assertTrue(result.isEmpty());
        verifyNoInteractions(catalogMapper);
        verify(docMapper, never()).suggest(any(), anyList(), anyInt(), any());
    }

    @Test
    void suggestReturnsEmptyWhenAuthorizedSourceKeysResolveEmpty() {
        // V7 fail-closed：registry 解析空集 = 无授权源 → 空建议，不触 BM25 查询
        // （不泄露目录规模），也不触页内后续链路
        stubAllowedScopeWithKeys(Collections.emptyList());

        List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 8, VIEW);

        assertTrue(result.isEmpty());
        verify(docMapper, never()).suggest(any(), anyList(), anyInt(), any());
    }

    @Test
    void sameNamedProjectionDocsAreDeduplicatedAndTruncatedToLimit() {
        stubAllowedScope();
        when(docMapper.suggest(eq(InfrastructureCatalogOrigin.REAL),
                eq(Collections.singletonList("orders")),
                eq(3), any()))
                .thenReturn(Arrays.asList(
                        doc("orders", InfrastructureResourceType.TABLE, 9),
                        doc("orders", InfrastructureResourceType.TABLE, 4),
                        doc("prod_orders", InfrastructureResourceType.TABLE, 4),
                        doc("qa_orders", InfrastructureResourceType.TABLE, 2)));

        List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 3, VIEW);

        assertEquals(3, result.size());
        assertEquals("orders", result.get(0).getResourceName());
        // putIfAbsent 首见保留语义锁定：同名 orders 去重保留首个（memberCount=9），非后见 4
        assertEquals(9L, result.get(0).getMemberCount());
        assertEquals("prod_orders", result.get(1).getResourceName());
        assertEquals("qa_orders", result.get(2).getResourceName());
    }

    @Test
    void nullDisplayNameRowsAreFilteredFromSuggestions() {
        stubAllowedScope();
        // displayName 缺失的投影行不产出空白建议（旧 mergeSuggestions 跳过 null
        // resourceName 的同语义），VO 三字段均非空保障前端渲染
        InfrastructureResourceSearchDoc blank = new InfrastructureResourceSearchDoc();
        when(docMapper.suggest(any(), anyList(), anyInt(), any()))
                .thenReturn(Collections.singletonList(blank));

        List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 3, VIEW);

        assertTrue(result.isEmpty());
    }

    @Test
    void viewlessScopeIsRejectedBeforeQueryingMapper() {
        assertThrows(InfrastructureCatalogException.class,
                () -> service.suggest("orders", 8, NONE));

        verifyNoInteractions(catalogMapper, docMapper);
        verifyNoInteractions(policy);
    }

    private List<InfrastructureAllowedLocation> stubAllowedScope() {
        return stubAllowedScopeWithKeys(authorizedKeys());
    }

    private List<InfrastructureAllowedLocation> stubAllowedScopeWithKeys(
            List<String> keys) {
        InfrastructureAllowedLocation allowed = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rocket-a")
                .instanceId("instance-a")
                .build();
        List<InfrastructureAllowedLocation> scope = Collections.singletonList(allowed);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(scope);
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(scope)))
                .thenReturn(keys);
        return scope;
    }

    /** V7 授权 source_key（64 位 hex——过 LOCATOR_SOURCE_KEY 防御正则；即 IDENTITY）。 */
    private static List<String> authorizedKeys() {
        return Collections.singletonList(IDENTITY);
    }

    private static InfrastructureResourceSearchDoc doc(
            String displayName, InfrastructureResourceType resourceType, int memberCount) {
        InfrastructureResourceSearchDoc doc = new InfrastructureResourceSearchDoc();
        doc.setLogicalIdentity(IDENTITY);
        doc.setDisplayName(displayName);
        doc.setResourceType(resourceType);
        doc.setMemberCount(memberCount);
        return doc;
    }
}
