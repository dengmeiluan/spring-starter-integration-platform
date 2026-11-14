package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Task 8：连接 list 服务端分页新契约。
 * <ul>
 * <li>orderByOf：排序键白名单封闭（name/verifiedAt/latency），未知键回退默认不抛；</li>
 * <li>connectionWhere：关键词走 Router BM25 单点（keywordWhereOn），结构化筛选映射
 *     连接投影列（environment 单数标量列——与资源侧 environments 数组列不同，
 *     片段为 lower(col) in ('..')，值已由 Normalizer 小写归一）；</li>
 * <li>list()：coordinated 装载仅取 meta（版本/警告/来源状态），records/total/facets
 *     一律读 infra_connection_search_doc（服务端检索+排序+分页）。</li>
 * </ul>
 */
class ConnectionServerPageTest {

    private static final Instant NOW = Instant.parse("2026-08-18T00:00:00Z");

    @Test
    void sortByWhitelistClosed() {
        assertEquals("detail_json->>'displayName' asc, id asc",
                InfrastructureConnectionServiceImpl.orderByOf("name", "asc"));
        assertEquals("last_verified_at desc nulls last, id desc",
                InfrastructureConnectionServiceImpl.orderByOf("verifiedAt", "desc"));
        assertEquals("latency_ms asc nulls last, id asc",
                InfrastructureConnectionServiceImpl.orderByOf("latency", "asc"));
        assertEquals("detail_json->>'displayName' desc, id desc",
                InfrastructureConnectionServiceImpl.orderByOf("name", "DESC"));
        // 未知排序键回退默认（不抛），注入面封闭
        assertEquals("detail_json->>'displayName' asc, id asc",
                InfrastructureConnectionServiceImpl.orderByOf("whatever; drop table", "asc"));
        assertEquals("detail_json->>'displayName' asc, id asc",
                InfrastructureConnectionServiceImpl.orderByOf(null, null));
    }

    @Test
    void connectionFiltersMapToProjectionColumns() {
        // 关键词路由（Router BM25 单点）+ environment 单数标量列 in 片段
        String where = where(
                "bond", Arrays.asList("QA"), null, null, null, null, null, null, null);
        assertTrue(where.contains("search_text ||| 'bond'"));
        assertTrue(where.contains("lower(environment) in ('qa')"));
    }

    @Test
    void connectionWhereCoversAllProjectionFilterColumns() {
        String where = where(
                null,
                Arrays.asList("uat", "qa"),
                Arrays.asList("MYSQL", "REDIS"),
                Arrays.asList("DATABASE"),
                Arrays.asList("ALIYUN_MSE"),
                Arrays.asList("SUCCESS"),
                Arrays.asList("NOT_VERIFIED"),
                Arrays.asList("UNPROVEN"),
                Arrays.asList("STANDALONE"));
        assertTrue(where.contains("lower(environment) in ('uat','qa')"));
        assertTrue(where.contains("lower(product_type) in ('mysql','redis')"));
        assertTrue(where.contains("lower(category) in ('database')"));
        assertTrue(where.contains("lower(provider_type) in ('aliyun_mse')"));
        assertTrue(where.contains("lower(parse_status) in ('success')"));
        assertTrue(where.contains("lower(connectivity_status) in ('not_verified')"));
        assertTrue(where.contains("lower(credential_status) in ('unproven')"));
        assertTrue(where.contains("lower(architecture) in ('standalone')"));
        // 每个 SQL 片段必须带 and 前缀：纯结构化筛选（无 keyword）时首片段也不例外——
        // mapper 拼接点 #{snapshotVersion} ${whereSql} 之后的裸列名会直接语法错
        // （实测：environments=qa 筛选炸 syntax error at or near "lower"）。
        assertTrue(where.startsWith("and "),
                "首片段必须以 and 开头，实际: " + where);
    }

    @org.junit.jupiter.api.Test
    void pureStructuredWhereHasAndPrefixOnEverySegment() {
        // 纯结构化（无 keyword）首个片段的 and 前缀——生产 Bug 回归锁
        String where = where(
                null, Arrays.asList("qa"), null, null, null, null, null, null, null);
        assertEquals("and lower(environment) in ('qa')", where);
    }

    @Test
    void connectionWhereRejectsInjectionLiterals() {
        assertThrows(IllegalArgumentException.class,
                () -> where("a'b", null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> where(
                        null, Arrays.asList("qa'; drop table infra_connection_search_doc; --"),
                        null, null, null, null, null, null, null));
    }

    /**
     * 保持上面五个用例的原有形态（逐维形参）：{@code connectionWhere} 已改为接整个
     * query（理由见其注释——逐维形参每加一维就是一次「加了参数但忘了传」的机会）。
     */
    private static String where(String keyword,
                                List<String> environments,
                                List<String> productTypes,
                                List<String> categories,
                                List<String> providerTypes,
                                List<String> parseStatuses,
                                List<String> connectivityStatuses,
                                List<String> credentialStatuses,
                                List<String> architectures) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(keyword);
        query.setEnvironments(environments);
        query.setProductTypes(productTypes);
        query.setCategories(categories);
        query.setProviderTypes(providerTypes);
        query.setParseStatuses(parseStatuses);
        query.setConnectivityStatuses(connectivityStatuses);
        query.setCredentialStatuses(credentialStatuses);
        query.setArchitectureTypes(architectures);
        return InfrastructureConnectionServiceImpl.connectionWhere(query);
    }

    // ================= 健康结论：从库里一路到列表 VO，且「只看异常」真的在 SQL 里过滤 =====

    /**
     * 🔴 <b>「只看异常」必须真的变成 SQL 谓词。</b>
     *
     * <p>这是本次修复的核心缺陷回归锁：{@code healthStates} 早就被 Normalizer 归一了、
     * 进了保存视图、进了 facet 标签表，但<b>没有任何人读它做筛选</b>——用户勾了
     * 「只看异常」拿回的是未过滤的全量列表，而且一句警告都没有。</p>
     */
    @Test
    void onlyShowAnomaliesBecomesARealSqlPredicateInsteadOfBeingSilentlyDropped() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Arrays.asList("DEGRADED", "BLOCKED"));

        assertEquals("and lower(health_state) in ('degraded','blocked')",
                InfrastructureConnectionServiceImpl.connectionWhere(query),
                "「只看异常」没有下推成 SQL 谓词——用户拿回的是未过滤的全量");
    }

    /**
     * 健康维度既然下推了，就<b>不许</b>再被列进「不支持下推」的警告里：
     * 那句警告说的是「结果未按该维度过滤」，对一个真的过滤了的维度说这句话是撒谎，
     * 且会让用户以为自己的筛选没生效。
     */
    @Test
    void aPushedDownHealthFilterMustNotBeAnnouncedAsUnsupported() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Arrays.asList("BLOCKED"));

        assertNull(InfrastructureConnectionServiceImpl
                        .unsupportedFilterDimensionsWarning(query),
                "健康维度已经真的在 SQL 里过滤了，却还在警告用户「未按该维度过滤」");
    }

    /**
     * 健康筛选与其他维度并存时片段互不吞并（拼接序 = PUSHED_DOWN_FILTER_COLUMNS 插入序，
     * 健康在末位）。
     */
    @Test
    void healthFilterCoexistsWithTheOtherStructuredDimensions() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setEnvironments(Arrays.asList("prd"));
        query.setHealthStates(Arrays.asList("BLOCKED"));

        assertEquals("and lower(environment) in ('prd') and lower(health_state) in ('blocked')",
                InfrastructureConnectionServiceImpl.connectionWhere(query));
    }

    /**
     * 🔴 <b>健康五字段从投影行一路映射进列表 VO。</b>
     *
     * <p>{@code toConnectionVO(doc)} 是 list/refresh 的 records <b>唯一</b>产出点。
     * Task 8 把 list 改成读投影表时没有带上健康列，于是这五个字段在列表接口上
     * <b>恒为 null</b>——Task 1/2/4/5 的整条链路在这里被静默切断，而每个任务
     * 单独测都是绿的。这条用例走的是真的 {@code service.list(...)}，不是 toConnectionVO 直调。</p>
     *
     * <p>{@code healthNextActionLabel} 刻意<b>不落库</b>（投影只有四列）：它由文案层从
     * 动作码现算，改文案不用重刷历史快照。所以这里断言的是「四列进来、五个字段出去」。</p>
     */
    @Test
    void allFiveHealthFieldsReachTheListRecordsFromTheProjectionColumns() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        InfrastructureConnectionSearchDoc doc = docOf(codec, connection("conn-1"), 7L);
        doc.setHealthState("BLOCKED");
        doc.setHealthReasonCode("CREDENTIAL_FIELD_MISSING");
        doc.setHealthReasonText("凭据里缺 password 字段，连接串拼不出来");
        doc.setHealthNextAction("COMPLETE_CREDENTIAL");

        InfrastructureConnectionVO restored = serviceWithDocs(docMapper, doc)
                .list(new InfrastructureConnectionQuery()).getRecords().get(0);

        assertEquals("BLOCKED", restored.getHealthState());
        assertEquals("CREDENTIAL_FIELD_MISSING", restored.getHealthReasonCode());
        assertEquals("凭据里缺 password 字段，连接串拼不出来", restored.getHealthReasonText());
        assertEquals("COMPLETE_CREDENTIAL", restored.getHealthNextAction());
        // 第五个字段是现算的，且必须与 restoreRecord 走同一个文案层单点
        assertEquals(InfrastructureHealthNarrative.nextActionLabel("COMPLETE_CREDENTIAL"),
                restored.getHealthNextActionLabel());
        assertNotNull(restored.getHealthNextActionLabel(),
                "动作码有文案却没算出标签——前端渲染不出那个按钮");
    }

    /**
     * 健康结论<b>不在 record_json 里</b>，所以不能靠 detail_json 顶过去。
     *
     * <p>这条用例解释了为什么投影表必须真的加四列（V15）而不是「反正 detail_json 里有」：
     * codec 刻意不编码健康字段（它们是派生列、随验证前进，落进 payload 就会冻结成
     * 上次发布时刻的旧结论）。它同时是「不许把健康塞进 record_json」的守卫。</p>
     */
    @Test
    void healthIsAbsentFromRecordJsonSoTheProjectionColumnsAreTheOnlyWayIn() {
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());

        String json = codec.encodeRecord(connection("conn-1").toBuilder()
                .healthState("BLOCKED")
                .healthReasonCode("CREDENTIAL_FIELD_MISSING")
                .healthReasonText("凭据里缺 password 字段，连接串拼不出来")
                .healthNextAction("COMPLETE_CREDENTIAL")
                .build());

        assertFalse(json.contains("health"),
                "健康结论进了 record_json——落库即冻结成上次发布时刻的旧结论: " + json);
        // 反证：detail_json 顶不上，四列缺席时五个字段就是 null
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionVO restored = serviceWithDocs(docMapper,
                docOf(codec, connection("conn-1"), 7L))
                .list(new InfrastructureConnectionQuery()).getRecords().get(0);
        assertNull(restored.getHealthState(),
                "投影四列为空时 healthState 竟有值——它只可能来自第二个健康口径");
        assertNull(restored.getHealthReasonText());
        assertNull(restored.getHealthNextActionLabel());
    }

    /** 投影行直接给定（含健康列），其余 stub 与 serviceWithPage 同款。 */
    private InfrastructureConnectionServiceImpl serviceWithDocs(
            InfrastructureConnectionSearchDocMapper docMapper,
            InfrastructureConnectionSearchDoc... docs) {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("snapshot-v1", NOW.plusSeconds(60))));
        List<InfrastructureConnectionSearchDoc> page = Arrays.asList(docs);
        when(docMapper.count(anyString(), anyString(), anyString()))
                .thenReturn((long) page.size());
        when(docMapper.selectPage(anyString(), anyString(), anyString(), anyString(),
                anyInt(), anyInt())).thenReturn(page);
        when(docMapper.environmentFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.productTypeFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.parseStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.credentialStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.architectureFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        return service(discoveryForbiddenResolver(), store,
                new InfrastructureConnectionSnapshotCache(store),
                docMapper, new InfrastructureConnectionSnapshotCodec(new ObjectMapper()), null);
    }

    @Test
    void listReadsProjectionPageWithMetaFromCoordinatedSnapshot() {
        // 快照 meta（版本/警告/来源状态）走缓存协调路径；records/total/facets 读投影
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("snapshot-v1", NOW.plusSeconds(60))));
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        InfrastructureConnectionServiceImpl service = service(
                discoveryForbiddenResolver(), store, cache, docMapper, codec);

        InfrastructureConnectionVO record = InfrastructureConnectionVO.builder()
                .connectionId("conn-1")
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .environment("uat")
                .connectivityStatus("REACHABLE")
                .architectureType("STANDALONE")
                .permissionProofStatus("PROVEN")
                .endpointSummary("db.example.test:3306")
                .snapshotVersion("snapshot-v1")
                .build();
        when(docMapper.count(eq("DEFAULT"), eq("snapshot-v1"), eq("")))
                .thenReturn(42L);
        when(docMapper.selectPage(eq("DEFAULT"), eq("snapshot-v1"), eq(""),
                eq("detail_json->>'displayName' asc, id asc"), eq(0), eq(20)))
                .thenReturn(Arrays.asList(docOf(codec, record, 7L)));
        when(docMapper.environmentFacets(eq("DEFAULT"), eq("snapshot-v1")))
                .thenReturn(facets("uat", 42L));
        when(docMapper.productTypeFacets(eq("DEFAULT"), eq("snapshot-v1")))
                .thenReturn(facets("MYSQL", 42L));
        when(docMapper.parseStatusFacets(eq("DEFAULT"), eq("snapshot-v1")))
                .thenReturn(facets("SUCCESS", 42L));
        when(docMapper.credentialStatusFacets(eq("DEFAULT"), eq("snapshot-v1")))
                .thenReturn(facets("PROVEN", 42L));
        when(docMapper.architectureFacets(eq("DEFAULT"), eq("snapshot-v1")))
                .thenReturn(facets("STANDALONE", 42L));

        InfrastructureConnectionListVO result =
                service.list(new InfrastructureConnectionQuery());

        assertEquals(42L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        InfrastructureConnectionVO restored = result.getRecords().get(0);
        assertEquals("conn-1", restored.getConnectionId());
        assertEquals("db.example.test:3306", restored.getEndpointSummary());
        // 安全验证列以投影提升列为准（发布事务口径），覆盖 detail_json 时点值
        assertEquals("REACHABLE", restored.getConnectivityStatus());
        assertEquals(Long.valueOf(7L), restored.getLatencyMs());
        assertEquals("snapshot-v1", restored.getSnapshotVersion());
        assertEquals(Collections.singletonMap("uat", 42L), result.getFacets().getEnvironments());
        assertEquals(Collections.singletonMap("MYSQL", 42L), result.getFacets().getProducts());
        assertEquals(Collections.singletonMap("SUCCESS", 42L), result.getFacets().getParseStatuses());
        assertEquals(Collections.singletonMap("PROVEN", 42L),
                result.getFacets().getCredentialStatuses());
        assertEquals(Collections.singletonMap("STANDALONE", 42L),
                result.getFacets().getArchitectures());
        // meta 来自缓存协调装载（published 快照回填 L1）
        assertEquals("snapshot-v1", result.getSnapshotVersion());
        assertTrue(result.isFromCache());
        // 排序/分页默认值下推投影检索：detail_json 人名 asc + offset 0 + size 20
        verify(docMapper).selectPage("DEFAULT", "snapshot-v1", "",
                "detail_json->>'displayName' asc, id asc", 0, 20);
        // 关键词路由单点：未传关键词时不产片段
        verify(docMapper).count("DEFAULT", "snapshot-v1", "");
    }

    @Test
    void listNormalizesPagingBoundsAndPushesThemToProjection() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("snapshot-v1", NOW.plusSeconds(60))));
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        InfrastructureConnectionServiceImpl service = service(
                discoveryForbiddenResolver(),
                store, new InfrastructureConnectionSnapshotCache(store), docMapper, codec);
        when(docMapper.count(anyString(), anyString(), anyString())).thenReturn(0L);
        when(docMapper.selectPage(anyString(), anyString(), anyString(), anyString(),
                anyInt(), anyInt())).thenReturn(Collections.emptyList());
        when(docMapper.environmentFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.productTypeFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.parseStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.credentialStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.architectureFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());

        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setPageNum(-5);
        query.setPageSize(1000);
        query.setSortBy("verifiedAt");
        query.setSortOrder("desc");
        service.list(query);

        // pageNum<1 收敛 1、pageSize=1000 在 2.0.18 上限内直通：offset=0、limit=1000
        verify(docMapper).selectPage(eq("DEFAULT"), eq("snapshot-v1"), eq(""),
                eq("last_verified_at desc nulls last, id desc"), eq(0), eq(1000));
        verify(docMapper, never()).upsertBatch(any());

        // I-1：pageNum > MAX_PAGE_NUM(10_000) 拒绝（对齐资源侧 INVALID_REQUEST 先例，
        // 无钳制——防 (pageNum-1)*pageSize int 溢出变负 → PG 负 OFFSET 500）
        InfrastructureConnectionQuery overflow = new InfrastructureConnectionQuery();
        overflow.setPageNum(10_001);
        assertEquals("分页页码超出上限", assertThrows(BizException.class,
                () -> service.list(overflow)).getMessage());
        // pageNum=2/pageSize=20 → offset=(2-1)*20=20（非首页偏移算术路径）
        InfrastructureConnectionQuery secondPage = new InfrastructureConnectionQuery();
        secondPage.setPageNum(2);
        secondPage.setPageSize(20);
        service.list(secondPage);
        verify(docMapper).selectPage(eq("DEFAULT"), eq("snapshot-v1"), eq(""),
                eq("detail_json->>'displayName' asc, id asc"), eq(20), eq(20));
    }

    // ============ Task 11：归属资源计数随列表装配（抽屉首屏 0 额外请求） ============

    /**
     * <b>计数随列表接口一并返回。</b>
     *
     * <p>这就是它挂在<b>列表</b> VO 上、而不是单开一个详情端点的全部理由：
     * 抽屉打开时不再发第二个请求。这条测试一红，那个理由就消失了。</p>
     */
    @Test
    void resourceCountRidesAlongWithTheListSoTheDrawerNeedsNoSecondRequest() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.singletonMap("conn-1", 38L));

        InfrastructureConnectionListVO result = serviceWithPage(docMapper, countService,
                connection("conn-1")).list(new InfrastructureConnectionQuery());

        assertEquals(Long.valueOf(38L), result.getRecords().get(0).getResourceCount());
    }

    /**
     * <b>map 里没有这个 id ⇒ resourceCount 保持 null，不许兜 0。</b>
     *
     * <p>null =「不知道」（调用者无 {@code infra:resource-locator:view} / 该连接的源
     * 还没被扫过 / 计数查询降级了）——前端据此<b>不渲染任何数字</b>；
     * 0 =「确实一个都没有」——显示「暂无归属资源」。兜个默认 0 就是把「没查到」
     * 伪装成「没有」，两种界面表现合流后再也分不开。</p>
     */
    @Test
    void aConnectionMissingFromTheCountMapStaysNullBecauseUnknownIsNotZero() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.singletonMap("conn-1", 38L));

        InfrastructureConnectionListVO result = serviceWithPage(docMapper, countService,
                connection("conn-1"), connection("conn-2"))
                .list(new InfrastructureConnectionQuery());

        assertEquals(Long.valueOf(38L), byId(result, "conn-1").getResourceCount());
        assertNull(byId(result, "conn-2").getResourceCount(),
                "计数缺席必须留 null（不知道），兜 0 会伪装成「确实一个都没有」");
    }

    /**
     * 反方向同样要守：<b>真实的 0 必须原样送出</b>，不能被当成「空值」抹掉。
     * 「这条连接底下确实一个资源都没有」是个有信息量的结论，值得显示。
     */
    @Test
    void arealZeroIsCarriedThroughBecauseNoResourcesIsAlsoAnAnswer() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.singletonMap("conn-1", 0L));

        InfrastructureConnectionListVO result = serviceWithPage(docMapper, countService,
                connection("conn-1")).list(new InfrastructureConnectionQuery());

        assertEquals(Long.valueOf(0L), result.getRecords().get(0).getResourceCount(),
                "0 与 null 是两件事，0 不许被抹成 null");
    }

    /**
     * <b>整页一次批量取数，不是逐行查。</b>
     *
     * <p>页大小上限 1000（{@code listNormalizesPagingBoundsAndPushesThemToProjection}
     * 实测 1000 直通），逐行查就是 1000 次往返的 N+1。这条断言锁两件事：
     * 调用<b>恰好一次</b>，且这一次带着本页<b>全部</b> id。</p>
     *
     * <p>顺带守住另一处：{@code scopeSummaryOf} 也会把整个筛选范围的行转成 VO，
     * 若在那里也贴计数，本用例的 times(1) 会变 2。</p>
     */
    @Test
    void theWholePageIsCountedInOneBatchCallCarryingEveryConnectionId() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.<String, Long>emptyMap());

        serviceWithPage(docMapper, countService, connection("conn-1"),
                connection("conn-2"), connection("conn-3"))
                .list(new InfrastructureConnectionQuery());

        ArgumentCaptor<List<String>> ids = idsCaptor();
        verify(countService, times(1)).countsByConnectionId(anyString(), ids.capture());
        assertEquals(Arrays.asList("conn-1", "conn-2", "conn-3"), ids.getValue(),
                "本页全部 id 必须在同一次调用里下推——逐行调用就是 N+1");
    }

    /**
     * 计数按<b>本页的快照代际</b>取。传错代际不会报错，只会一行都匹配不到
     * ——整列数字静默消失，且是「不知道」的形态，看不出是配错了。
     */
    @Test
    void countsAreLookedUpUnderThePageSnapshotVersion() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.<String, Long>emptyMap());

        serviceWithPage(docMapper, countService, connection("conn-1"))
                .list(new InfrastructureConnectionQuery());

        verify(countService).countsByConnectionId(eq("snapshot-v1"), anyList());
    }

    /**
     * <b>计数拿不到时，连接列表照样完整可用。</b>
     *
     * <p>读侧服务把「无权限 / 无命中 / 查询失败」统一降级成空 map（它自己的契约，
     * 见 {@code InfrastructureConnectionResourceCountServiceTest}）。装配层必须把这个
     * 空 map 当正常情况处理——连接列表是主干页面的唯一读路径，
     * 抽屉里的一个数字没有资格让它 500。失效放大方向搞反过好几次
     * （Task 6 在 facet 上、Task 8b 在统一搜索上）。</p>
     */
    @Test
    void aDegradedCountServiceLeavesTheConnectionListFullyUsable() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.<String, Long>emptyMap());

        InfrastructureConnectionListVO result = serviceWithPage(docMapper, countService,
                connection("conn-1")).list(new InfrastructureConnectionQuery());

        assertEquals(1, result.getRecords().size());
        assertEquals("conn-1", result.getRecords().get(0).getConnectionId());
        assertNull(result.getRecords().get(0).getResourceCount());
    }

    /** 空页不查：{@code in ()} 是非法 SQL，靠读侧的 catch 兜住只是把不该发的查询记成 warn。 */
    @Test
    void anEmptyPageDoesNotTriggerACountQuery() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);

        serviceWithPage(docMapper, countService).list(new InfrastructureConnectionQuery());

        verifyNoInteractions(countService);
    }

    /**
     * 便捷构造器场景（计数读侧缺失）不得让列表挂掉——与
     * {@code requireConnDocMapper}/{@code requireCodec} 的硬失败刻意不同：
     * 没有投影就产不出列表，没有计数只是抽屉里少一个数字。
     */
    @Test
    void aMissingCountServiceLeavesResourceCountNullInsteadOfFailing() {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);

        InfrastructureConnectionListVO result = serviceWithPage(docMapper, null,
                connection("conn-1")).list(new InfrastructureConnectionQuery());

        assertEquals(1, result.getRecords().size());
        assertNull(result.getRecords().get(0).getResourceCount());
    }

    /**
     * <b>计数不进 record_json。</b>
     *
     * <p>record_json 在快照 staging 时刻写死，那时资源还没扫过、计数根本不存在。
     * 若把它塞进 payload，列表读回的就是一个<b>冻结在上次发布时刻</b>的旧数字，
     * 而不是 V14 物化表里的现值——比 null 更坏（错的数字看不出是错的）。
     * 计数是读侧现取的活值，只能在装配层贴上。</p>
     */
    @Test
    void resourceCountNeverEntersRecordJsonSoItCannotGoStale() {
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());

        String json = codec.encodeRecord(
                connection("conn-1").toBuilder().resourceCount(38L).build());

        assertFalse(json.contains("resourceCount"),
                "resourceCount 不属于快照 payload——落库即冻结成过期数字: " + json);
        assertNull(codec.decodeRecord(json).getResourceCount());
    }

    // ====== Task 12：主干路径的往返数不随页内行数增长（N+1 的机械探测） ======

    /**
     * 🔴 <b>整页的库往返次数必须与页内行数无关。</b>
     *
     * <p>{@code theWholePageIsCountedInOneBatchCallCarryingEveryConnectionId} 锁的是
     * <b>一个</b>协作者（计数读侧）的调用次数——它只能抓住「有人把 countsByConnectionId
     * 搬进 for 循环」这一种写法。本条锁的是<b>整条路径的总往返</b>：把 1 行页与 50 行页
     * 各自发出的每一个 mapper/服务方法逐名计次，两份计数表必须逐字相等。
     * 谁在装配层任何一处加了「按行再查一次」（补健康、补标签、补计数、补任何东西），
     * 50 行那一侧就会多出 49 次，本条立刻红——而单点 times(1) 看不见它。</p>
     *
     * <p><b>本条验不到什么</b>：它数的是<b>调用次数</b>，不是 SQL 执行代价。
     * 一次 {@code in (...)} 带 1000 个 id 在这里与带 1 个 id 记作同一次；
     * 真实延迟只能靠真库实测（见 {@code docs/superpowers/specs/2026-08-28-plan1-perf-verifiable-boundary.md}）。</p>
     */
    @Test
    void theListPathIssuesTheSameRoundTripsForAOneRowPageAndAFiftyRowPage() {
        assertEquals(listRoundTrips(1), listRoundTrips(50),
                "整页往返数随行数变了——装配层出现了逐行查询（N+1）");
    }

    /**
     * <b>主干路径今天的往返预算，逐个方法写死。</b>
     *
     * <p>这不是复述上一条，是把「一次 list 到底发几条查询」变成一个<b>必须由人裁决</b>
     * 才能改动的数字。今天是 9 条：</p>
     * <ul>
     *   <li>{@code count} × 1 —— 总数；</li>
     *   <li>{@code selectPage} × <b>1</b> —— 本页一次。Plan2-C0 把 scopeSummary 的
     *       「整个筛选范围（上限 2000 行）再读一次」下推成单条条件聚合
     *       {@code selectScopeSummary}（§2.3(a) 那笔按筛选组合数放大的冷读，
     *       从 O(范围水合) 降为 O(索引聚合)），{@code scopeSummaryCache} 继续挡重复；</li>
     *   <li>{@code selectScopeSummary} × <b>1</b> —— 范围聚合（C0 下推后）。
     *       要与 selectPage 合一条或再降，都必须重新裁决这里；</li>
     *   <li>五个 facet GROUP BY × 各 1 —— 由 {@code facetsCache}（LRU 16，键为快照代际）
     *       挡住重复，冷缓存时是 5 条；</li>
     *   <li>{@code countsByConnectionId} × 1 —— 资源计数（V14），整页一把 {@code in (...)}。</li>
     * </ul>
     *
     * <p><b>健康五字段（V15）在本预算里是 0 次</b>：它们是 {@code selectPage} 已经取回的
     * 那一行上的列，不是第二次查询。这条断言就是那句话的证据——加健康列前后本数不变。</p>
     *
     * <p>本条红了不等于错了，等于「往返预算变了，请重新裁决并更新这里」。</p>
     */
    @Test
    void theListPathRoundTripBudgetIsSpelledOutPerMapperMethod() {
        Map<String, Integer> calls = listRoundTrips(20);

        assertEquals(Integer.valueOf(1), calls.get("count"), "总数查询次数变了: " + calls);
        assertEquals(Integer.valueOf(1), calls.get("selectPage"),
                "selectPage 次数变了（C0 下推后只剩本页一次）: " + calls);
        assertEquals(Integer.valueOf(1), calls.get("selectScopeSummary"),
                "scopeSummary 聚合次数变了: " + calls);
        assertEquals(Integer.valueOf(1), calls.get("environmentFacets"), calls.toString());
        assertEquals(Integer.valueOf(1), calls.get("productTypeFacets"), calls.toString());
        assertEquals(Integer.valueOf(1), calls.get("parseStatusFacets"), calls.toString());
        assertEquals(Integer.valueOf(1), calls.get("credentialStatusFacets"), calls.toString());
        assertEquals(Integer.valueOf(1), calls.get("architectureFacets"), calls.toString());
        assertEquals(Integer.valueOf(1), calls.get("countsByConnectionId"),
                "资源计数不是整页一次了: " + calls);

        int total = 0;
        for (Integer count : calls.values()) {
            total += count.intValue();
        }
        assertEquals(9, total,
                "一次 list 的库往返总数从 9 变成了 " + total + "，请重新裁决预算: " + calls);
    }

    /**
     * 跑一次 {@code list}，返回「方法名 → 调用次数」。
     *
     * <p>{@code clearInvocations} 在 stub 之后、调用之前丢掉搭台阶段的记账——
     * 不丢的话数出来的是夹带 {@code when(...)} 的假数字。</p>
     */
    private Map<String, Integer> listRoundTrips(int rows) {
        InfrastructureConnectionSearchDocMapper docMapper =
                mock(InfrastructureConnectionSearchDocMapper.class);
        InfrastructureConnectionResourceCountService countService =
                mock(InfrastructureConnectionResourceCountService.class);
        when(countService.countsByConnectionId(anyString(), anyList()))
                .thenReturn(Collections.<String, Long>emptyMap());
        InfrastructureConnectionVO[] page = new InfrastructureConnectionVO[rows];
        for (int i = 0; i < rows; i++) {
            page[i] = connection("conn-" + i);
        }
        InfrastructureConnectionServiceImpl service =
                serviceWithPage(docMapper, countService, page);
        clearInvocations(docMapper, countService);

        InfrastructureConnectionListVO result =
                service.list(new InfrastructureConnectionQuery());

        // 判据自守：探针页真的有那么多行，否则两次比较退化成空对空
        assertEquals(rows, result.getRecords().size(),
                "探针页没拿到 " + rows + " 行，往返计数失去意义");
        Map<String, Integer> calls = new TreeMap<String, Integer>();
        tallyInvocations(calls, docMapper);
        tallyInvocations(calls, countService);
        assertFalse(calls.isEmpty(), "一次库调用都没记到——判据失效");
        return calls;
    }

    private static void tallyInvocations(Map<String, Integer> tally, Object target) {
        for (Invocation invocation : mockingDetails(target).getInvocations()) {
            String name = invocation.getMethod().getName();
            Integer current = tally.get(name);
            tally.put(name, current == null ? Integer.valueOf(1)
                    : Integer.valueOf(current.intValue() + 1));
        }
    }

    private static InfrastructureConnectionVO byId(
            InfrastructureConnectionListVO list, String connectionId) {
        for (InfrastructureConnectionVO record : list.getRecords()) {
            if (connectionId.equals(record.getConnectionId())) {
                return record;
            }
        }
        throw new AssertionError("连接不在结果页内: " + connectionId);
    }

    private static InfrastructureConnectionVO connection(String connectionId) {
        return InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .productType("MYSQL")
                .category("DATABASE")
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .environment("uat")
                .connectivityStatus("REACHABLE")
                .architectureType("STANDALONE")
                .permissionProofStatus("PROVEN")
                .snapshotVersion("snapshot-v1")
                .build();
    }

    /** 投影侧 stub：本页固定返回给定连接；total/facets 非本组关注点。 */
    private InfrastructureConnectionServiceImpl serviceWithPage(
            InfrastructureConnectionSearchDocMapper docMapper,
            InfrastructureConnectionResourceCountService countService,
            InfrastructureConnectionVO... pageRecords) {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.loadPublished(any(Instant.class)))
                .thenReturn(Optional.of(publishedSnapshot("snapshot-v1", NOW.plusSeconds(60))));
        InfrastructureConnectionSnapshotCodec codec =
                new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        List<InfrastructureConnectionSearchDoc> page = new ArrayList<>();
        for (InfrastructureConnectionVO record : pageRecords) {
            page.add(docOf(codec, record, 7L));
        }
        when(docMapper.count(anyString(), anyString(), anyString()))
                .thenReturn((long) page.size());
        when(docMapper.selectPage(anyString(), anyString(), anyString(), anyString(),
                anyInt(), anyInt())).thenReturn(page);
        when(docMapper.environmentFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.productTypeFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.parseStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.credentialStatusFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        when(docMapper.architectureFacets(anyString(), anyString()))
                .thenReturn(Collections.emptyList());
        return service(discoveryForbiddenResolver(), store,
                new InfrastructureConnectionSnapshotCache(store), docMapper, codec, countService);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<String>> idsCaptor() {
        return (ArgumentCaptor<List<String>>) (ArgumentCaptor<?>)
                ArgumentCaptor.forClass(List.class);
    }

    private static List<InfrastructureFacetCountVO> facets(String value, long count) {
        return Collections.singletonList(countOf(value, count));
    }

    private static InfrastructureFacetCountVO countOf(String value, long count) {
        InfrastructureFacetCountVO vo = new InfrastructureFacetCountVO();
        vo.setFacetValue(value);
        vo.setFacetCount(count);
        return vo;
    }

    /** doc.detailJson = codec 唯一序列化边界产物；提升列取自 record（= 快照记录表列口径）。 */
    private static InfrastructureConnectionSearchDoc docOf(
            InfrastructureConnectionSnapshotCodec codec,
            InfrastructureConnectionVO record,
            Long latencyMs) {
        InfrastructureConnectionSearchDoc doc = new InfrastructureConnectionSearchDoc();
        doc.setCatalogOrigin("DEFAULT");
        doc.setConnectionId(record.getConnectionId());
        doc.setSnapshotVersion(record.getSnapshotVersion());
        doc.setNameExact(record.getConnectionId());
        doc.setDisplayName(record.getConnectionId());
        doc.setEnvironment(record.getEnvironment());
        doc.setProviderType(record.getProviderType());
        doc.setProductType(record.getProductType());
        doc.setCategory(record.getCategory());
        doc.setParseStatus(record.getParseStatus());
        doc.setConnectivityStatus(record.getConnectivityStatus());
        doc.setCredentialStatus(record.getPermissionProofStatus());
        doc.setArchitecture(record.getArchitectureType());
        doc.setLatencyMs(latencyMs);
        doc.setDetailJson(codec.encodeRecord(record));
        return doc;
    }

    private InfrastructureConnectionSnapshotCache.CachedSnapshot publishedSnapshot(
            String snapshotVersion, Instant expiresAt) {
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.emptyList(), null, Collections.emptyList(),
                expiresAt, true, snapshotVersion, NOW, NOW, Collections.emptyList());
        return new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                list, Collections.emptyMap(), expiresAt);
    }

    private InfrastructureConnectionServiceImpl service(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionSnapshotStore store,
            InfrastructureConnectionSnapshotCache cache,
            InfrastructureConnectionSearchDocMapper docMapper,
            InfrastructureConnectionSnapshotCodec codec) {
        return service(resolver, store, cache, docMapper, codec, null);
    }

    private InfrastructureConnectionServiceImpl service(
            InfrastructureConnectionResolver resolver,
            InfrastructureConnectionSnapshotStore store,
            InfrastructureConnectionSnapshotCache cache,
            InfrastructureConnectionSearchDocMapper docMapper,
            InfrastructureConnectionSnapshotCodec codec,
            InfrastructureConnectionResourceCountService resourceCountService) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        return new InfrastructureConnectionServiceImpl(
                resolver, cache, properties,
                new InfrastructureConnectionPolicy(properties),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(),
                null,
                store,
                null, null, null,
                docMapper, codec, resourceCountService);
    }

    private static InfrastructureConnectionResolver discoveryForbiddenResolver() {
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                throw new AssertionError("published snapshot must not trigger discovery");
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator,
                    java.util.function.Function<
                            io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection, T> callback) {
                throw new AssertionError("published snapshot must not resolve content");
            }
        };
    }
}
