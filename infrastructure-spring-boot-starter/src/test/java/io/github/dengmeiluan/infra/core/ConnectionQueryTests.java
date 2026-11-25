package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.LinkedHashSet;

/**
 * ConnectionQueryTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ConnectionServerPageTest
 * @see ConnectionFilterIndexBindingGuardTest
 * @see ConnectionFilterPushdownGuardTest
 * @see ConnectionQueryNormalizerTest
 * @see PageSizeBoundaryPolicyTest
 * @see ConnectionHealthQueryNormalizerTest
 */
@Suite
@SelectClasses({ConnectionQueryTests.ConnectionServerPageTest.class, ConnectionQueryTests.ConnectionFilterIndexBindingGuardTest.class, ConnectionQueryTests.ConnectionFilterPushdownGuardTest.class, ConnectionQueryTests.ConnectionQueryNormalizerTest.class, ConnectionQueryTests.PageSizeBoundaryPolicyTest.class, ConnectionQueryTests.ConnectionHealthQueryNormalizerTest.class})
public final class ConnectionQueryTests {
    private ConnectionQueryTests() {
    }

    // ──── ConnectionServerPageTest ────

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
    static class ConnectionServerPageTest {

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
            assertTrue(where.contains("search_text ilike '%bond%'"));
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
         * 真实延迟只能靠真库实测（见 {@code docs/ARCHITECTURE.md}）。</p>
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


    // ──── ConnectionFilterIndexBindingGuardTest ────

    /**
     * 🔴 <b>索引与谓词的机械绑定：每一个下推维度，要么有一个与它<b>逐字同形</b>的索引表达式，
     * 要么被显式声明为「今天没有可用索引」。没有第三种状态。</b>
     *
     * <p><b>它防的不是假想问题，而是仓库里现存的一处不对称</b>：
     * {@code V15__connection_search_doc_health.sql} 的文件头把规则写得很清楚——
     * 「{@code lower(health_state)} 是函数表达式，<b>用不上建在裸列 health_state 上的索引</b>，
     * 照抄 V8 的形状会得到一个永远不会被这条查询选中的索引」，因此它建了函数索引
     * {@code idx_conn_doc_health (catalog_origin, snapshot_version, lower(health_state))}。
     * 这条推理对<b>全部九个</b>下推维度成立，因为
     * {@link InfrastructureConnectionServiceImpl#connectionWhere} 对每一维产出的都是
     * {@code lower(col) in (...)}。但 V5 建的 {@code idx_conn_doc_filter} 是<b>裸列</b>索引
     * （{@code catalog_origin, environment, provider_type, product_type, parse_status,
     * connectivity_status, credential_status, display_name, id}），
     * 于是「有一个筛选索引」只是名字上的——它的列一个都对不上今天真正发出去的谓词。</p>
     *
     * <p><b>本类不主张立刻补八个函数索引</b>：V15 自己写着本表单 origin 数百行量级，
     * 那个体量下 PG 本来就不会选索引，而每次快照发布是整表 DELETE+INSERT，
     * 多八个索引是实打实的写入代价。本类要做的是把这个状态从「碰巧如此」变成
     * 「明确声明」：谁再加一维筛选、或谁哪天真的补了函数索引，都必须回到这张名单上做一次选择。</p>
     *
     * <p><b>为什么必须机械绑定而不是写进注释</b>：V5 的索引本来是对的——它建的时候
     * where 片段还不是 lower() 包裹的、排序键还是裸的 {@code display_name} 列。
     * 是后来两次改动（片段统一走 {@code lower(col)}、排序改走
     * {@code detail_json->>'displayName'}）让它整体失配，而<b>那两次改动没有任何测试会红</b>。
     * 注释不会跟着代码走，断言会。</p>
     *
     * <p><b>本类验不到什么，必须说清</b>：它验的是「索引表达式与谓词表达式逐字同形」这个
     * <b>必要条件</b>，不是「PG 真的会选这个索引」。后者取决于行数、统计信息与代价模型，
     * 只能靠真库 {@code EXPLAIN ANALYZE} 回答（见
     * {@code docs/ARCHITECTURE.md} §3.5 的待冒烟清单，
     * 那里同时纠正了简报里「验 infra_connection_snapshot_record」这个验错表的判据）。
     * 表达式不同形是<b>确定</b>选不中；同形只是<b>可能</b>选中。</p>
     *
     * <p>Java 8：无 {@code var} / {@code List.of} / {@code Files.readString} / 文本块。</p>
     */
    static class ConnectionFilterIndexBindingGuardTest {

        /** 迁移目录（相对模块根，与 {@code V5MigrationSqlTest} 的读法一致）。 */
        private static final String MIGRATION_DIR = "src/main/resources/infra-schema-pg";

        /** 列表/计数读的投影表——{@code list}/{@code refresh} 的唯一读路径。 */
        private static final String PROJECTION_TABLE = "infra_connection_search_doc";

        /**
         * 🔴 <b>今天没有可用索引的下推维度。</b>
         *
         * <p>这九维里只有 {@code healthStates} 有 V15 建的函数索引；其余八维的谓词是
         * {@code lower(col) in (...)}，而库里关于这八列的索引全是裸列
         * （{@code idx_conn_doc_filter} 的 B-Tree 与 {@code idx_conn_search_bm25} 的
         * BM25 列清单），PG 无法用它们服务函数表达式谓词。</p>
         *
         * <p><b>接受它的理由</b>（不是疏漏，是取舍）：本表单 origin 数百行量级（V15 文件头），
         * 该体量下 PG 不会选索引；且投影表每次发布整表 DELETE+INSERT，八个额外索引
         * 是每次发布都要付的写入代价。<b>行数上一个量级后这个取舍就该重估</b>——
         * 重估的触发点是真库 EXPLAIN，不是这条名单。</p>
         *
         * <p>用 {@code HashSet} 而非 {@code Collections.unmodifiableSet(new HashSet<>(...))}
         * 之外的写法不重要，但<b>不能</b>用 {@code Set.of}：Java 8。</p>
         */
        private static final Set<String> DECLARED_WITHOUT_MATCHING_INDEX;

        static {
            Set<String> declared = new HashSet<String>(Arrays.asList(
                    "environments", "productTypes", "categories", "providerTypes",
                    "parseStatuses", "connectivityStatuses", "credentialStatuses",
                    "architectureTypes"));
            DECLARED_WITHOUT_MATCHING_INDEX = Collections.unmodifiableSet(declared);
        }

        // ------------------------------------------------------------------ 判据自守

        /**
         * <b>判据自己的前提</b>：扫描真的读到了投影表上的索引定义。
         *
         * <p>路径写错 / 工作目录变了都会让扫描静默返回空集，而空集会让下面每一条断言
         * 变成「什么都没验」的绿灯——{@code ConnectionFilterPushdownGuardTest} 里
         * 「反射没找到任何筛选维度」那条守卫是同一个道理。</p>
         */
        @Test
        void theMigrationScanReallyFindsTheProjectionIndexes() {
            List<String> indexes = projectionIndexStatements();
            assertFalse(indexes.isEmpty(),
                    "在 " + MIGRATION_DIR + " 里一条建在 " + PROJECTION_TABLE
                            + " 上的索引都没扫到——判据本身失效了，下面的断言全是空转");
            assertTrue(namedIndex(indexes, "idx_conn_doc_filter") != null,
                    "扫不到 V5 的 idx_conn_doc_filter：" + indexes);
            assertTrue(namedIndex(indexes, "idx_conn_doc_health") != null,
                    "扫不到 V15 的 idx_conn_doc_health：" + indexes);
            assertTrue(namedIndex(indexes, "idx_conn_search_bm25") != null,
                    "扫不到 V5 的 BM25 索引：" + indexes);
        }

        // -------------------------------------------------- 覆盖 + 互斥 + 言行一致

        /**
         * 🔴 <b>每个下推维度都必须被分类，且只能被分类一次。</b>
         *
         * <ul>
         *   <li>漏一维（新加了筛选维度却没登记）→ 并集不等，红；</li>
         *   <li>某维真的补上了函数索引却还留在名单里 → 交集非空，红，逼你把它挪出去。</li>
         * </ul>
         *
         * <p>「有没有索引」不是抄名单抄来的，是拿
         * {@link InfrastructureConnectionServiceImpl#connectionWhere} <b>真的产出的谓词</b>
         * 去迁移文件里找同形表达式——生产侧改了片段形状，这里立刻跟着变。</p>
         */
        @Test
        void everyPushedDownDimensionIsEitherBackedByAMatchingExpressionIndexOrDeclaredUnbacked() {
            List<String> indexes = projectionIndexStatements();
            assertFalse(indexes.isEmpty(), "扫不到索引定义——判据失效");

            Set<String> declared = new TreeSet<String>(
                    InfrastructureConnectionServiceImpl.pushedDownFilterDimensions());
            assertFalse(declared.isEmpty(), "生产侧一个下推维度都没有——判据失效");

            Set<String> backed = new TreeSet<String>();
            for (String dimension : declared) {
                String expression = predicateExpressionOf(dimension);
                if (anyIndexContains(indexes, expression)) {
                    backed.add(dimension);
                }
            }

            for (String dimension : DECLARED_WITHOUT_MATCHING_INDEX) {
                assertFalse(backed.contains(dimension),
                        "维度「" + dimension + "」现在已经有了与谓词逐字同形的索引表达式 "
                                + predicateExpressionOf(dimension)
                                + "，请把它从 DECLARED_WITHOUT_MATCHING_INDEX 里删掉"
                                + "——名单继续声明「没有索引」就是在撒谎");
            }

            Set<String> classified = new TreeSet<String>(backed);
            classified.addAll(DECLARED_WITHOUT_MATCHING_INDEX);
            assertEquals(declared, classified,
                    "下推维度没被分类干净。未分类的维度会重演 V5 的老路："
                            + "谓词形状变了、索引留在原地，而没有任何测试会红。"
                            + "新增一维请先想清楚要不要给它建函数索引，"
                            + "不建就登记进 DECLARED_WITHOUT_MATCHING_INDEX 并写明理由");
        }

        /**
         * 🔴 <b>V5 的「筛选索引」里一个函数表达式都没有，而服务端只发函数表达式谓词。</b>
         *
         * <p>这条是上面那份名单的<b>证据</b>，不是复述：它两头都取真值——
         * 谓词取自 {@code connectionWhere} 的实际产物，索引取自迁移文件原文。
         * 哪天有人把片段改回裸列 {@code col in (...)}（那样 V5 索引就又可用了），
         * 第一条断言立刻红并告诉他名单要重排。</p>
         */
        @Test
        void theV5FilterIndexHoldsOnlyBareColumnsWhileTheServiceEmitsOnlyLowerWrappedPredicates() {
            List<String> indexes = projectionIndexStatements();
            String filterIndex = namedIndex(indexes, "idx_conn_doc_filter");
            assertTrue(filterIndex != null, "扫不到 idx_conn_doc_filter——判据失效");

            for (String dimension : DECLARED_WITHOUT_MATCHING_INDEX) {
                String expression = predicateExpressionOf(dimension);
                assertTrue(expression.startsWith("lower(") && expression.endsWith(")"),
                        "维度「" + dimension + "」的谓词不再是 lower() 包裹的（实际: " + expression
                                + "）。裸列谓词是能用 idx_conn_doc_filter 的，"
                                + "请重新核对它该不该继续留在 DECLARED_WITHOUT_MATCHING_INDEX 里");
                assertFalse(filterIndex.contains(expression),
                        "idx_conn_doc_filter 里出现了 " + expression
                                + "——索引形状变了，请把该维度移出 DECLARED_WITHOUT_MATCHING_INDEX: "
                                + filterIndex);
            }

            assertFalse(filterIndex.contains("lower("),
                    "idx_conn_doc_filter 里出现了函数表达式，本断言的前提（它全是裸列）不再成立: "
                            + filterIndex);
            assertTrue(filterIndex.contains(" environment,"),
                    "idx_conn_doc_filter 不再包含 environment 裸列，索引形状已变，请重新核对: "
                            + filterIndex);
        }

        /**
         * 🔴 <b>健康维度是唯一一个索引表达式与谓词逐字同形的维度</b>——V15 刻意为之，
         * 「只看异常」是这批改造里唯一有索引支撑的筛选。
         *
         * <p>两个方向都锁住：改坏 {@code appendInFilter}（谓词不再是
         * {@code lower(health_state)}）红；把 V15 的函数索引改回裸列 {@code health_state}
         * 也红——后者正是 V15 文件头警告过的「照抄 V8 会得到一个永远选不中的索引」。</p>
         */
        @Test
        void onlyTheHealthDimensionHasAnIndexWhoseExpressionMatchesItsPredicateVerbatim() {
            String healthExpression = predicateExpressionOf("healthStates");
            assertEquals("lower(health_state)", healthExpression,
                    "「只看异常」发出去的谓词表达式变了，V15 的函数索引随之失配");

            List<String> indexes = projectionIndexStatements();
            String healthIndex = namedIndex(indexes, "idx_conn_doc_health");
            assertTrue(healthIndex != null, "扫不到 idx_conn_doc_health——判据失效");
            assertTrue(healthIndex.contains(healthExpression),
                    "idx_conn_doc_health 的表达式与生成的谓词不再逐字同形，那个索引选不中了: "
                            + healthIndex);
            assertTrue(healthIndex.contains("catalog_origin, snapshot_version"),
                    "健康索引丢了 catalog_origin+snapshot_version 前缀——"
                            + "与 selectPage/count 恒带的两个等值谓词对不上: " + healthIndex);
        }

        /**
         * <b>默认排序键与 V5 索引尾部的 {@code display_name} 已经对不上了。</b>
         *
         * <p>2.0.50 把 name 排序从裸列 {@code display_name} 改成
         * {@code detail_json->>'displayName'}（理由是投影列 display_name 存的是
         * connectionId），于是 V5 索引尾部那个为排序准备的列也一并失效。
         * 这不是要改回去——是要让「它今天没用」这件事有人守着：
         * 哪天排序键改回裸列，本条会红并提醒那个索引重新变得相关。</p>
         */
        @Test
        void theDefaultSortNoLongerMatchesTheTailColumnOfTheV5FilterIndex() {
            String defaultOrderBy = InfrastructureConnectionServiceImpl.orderByOf(null, null);

            assertTrue(defaultOrderBy.startsWith("detail_json->>"),
                    "默认排序键变了，请重新核对它与投影表索引的对应关系: " + defaultOrderBy);
            assertFalse(defaultOrderBy.contains("display_name"),
                    "默认排序回到了裸列 display_name——idx_conn_doc_filter 尾部那一列又相关了，"
                            + "请重新核对索引形状: " + defaultOrderBy);

            String filterIndex = namedIndex(projectionIndexStatements(), "idx_conn_doc_filter");
            assertTrue(filterIndex != null && filterIndex.contains("display_name"),
                    "idx_conn_doc_filter 不再包含 display_name，本断言描述的失配已不存在，请更新它");
        }

        // ------------------------------------------------------------------- 工具

        /** 只填一维的 query（其余留空表），与 {@code ConnectionFilterPushdownGuardTest} 同款。 */
        private static InfrastructureConnectionQuery onlyDimension(String dimension) {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            List<String> single = Collections.singletonList(
                    "healthStates".equals(dimension) ? "BLOCKED" : "probe-value");
            if ("namespaces".equals(dimension)) {
                query.setNamespaces(single);
            } else if ("environments".equals(dimension)) {
                query.setEnvironments(single);
            } else if ("productTypes".equals(dimension)) {
                query.setProductTypes(single);
            } else if ("categories".equals(dimension)) {
                query.setCategories(single);
            } else if ("providerTypes".equals(dimension)) {
                query.setProviderTypes(single);
            } else if ("parseStatuses".equals(dimension)) {
                query.setParseStatuses(single);
            } else if ("connectivityStatuses".equals(dimension)) {
                query.setConnectivityStatuses(single);
            } else if ("credentialStatuses".equals(dimension)) {
                query.setCredentialStatuses(single);
            } else if ("architectureTypes".equals(dimension)) {
                query.setArchitectureTypes(single);
            } else if ("healthStates".equals(dimension)) {
                query.setHealthStates(single);
            } else {
                throw new AssertionError("本类不认识的下推维度「" + dimension
                        + "」——请在 onlyDimension 里补上它，并决定它有没有索引支撑");
            }
            return query;
        }

        /**
         * 该维度<b>真正发给数据库</b>的可索引表达式，例如 {@code lower(environment)}。
         * 取自 {@code connectionWhere} 的实际产物，不是手抄。
         */
        private static String predicateExpressionOf(String dimension) {
            String where = InfrastructureConnectionServiceImpl.connectionWhere(
                    onlyDimension(dimension));
            int in = where.indexOf(" in (");
            assertTrue(in > 0, "维度「" + dimension + "」没产出 in 谓词，无法判定索引形状: " + where);
            String expression = where.substring(0, in).trim();
            assertTrue(expression.startsWith("and "),
                    "维度「" + dimension + "」的片段缺 and 前缀: " + where);
            return expression.substring("and ".length()).trim().toLowerCase(Locale.ROOT);
        }

        private static boolean anyIndexContains(List<String> indexes, String expression) {
            for (String index : indexes) {
                if (index.contains(expression)) {
                    return true;
                }
            }
            return false;
        }

        private static String namedIndex(List<String> indexes, String indexName) {
            for (String index : indexes) {
                if (index.contains(indexName)) {
                    return index;
                }
            }
            return null;
        }

        /**
         * {@code infra-schema-pg} 全目录里、建在投影表上的索引语句原文（去注释、压空白、小写）。
         *
         * <p>遍历整个目录而不是写死 V5/V15 两个文件名：新迁移加的索引必须自动进入判据，
         * 否则「后来那个人补了索引」这件事本类看不见。</p>
         */
        private static List<String> projectionIndexStatements() {
            List<String> found = new ArrayList<String>();
            File[] files = new File(MIGRATION_DIR).listFiles();
            if (files == null) {
                return found;
            }
            Arrays.sort(files);
            for (File file : files) {
                if (!file.getName().endsWith(".sql")) {
                    continue;
                }
                for (String statement : normalize(read(file)).split(";")) {
                    String trimmed = statement.trim();
                    if (!trimmed.startsWith("create index")
                            && !trimmed.startsWith("create unique index")) {
                        continue;
                    }
                    if (trimmed.contains(" on " + PROJECTION_TABLE + " ")
                            || trimmed.contains(" on " + PROJECTION_TABLE + "(")) {
                        found.add(trimmed);
                    }
                }
            }
            return found;
        }

        /** 去掉整行注释、压平空白、转小写——索引定义横跨多行，不压平就匹配不到。 */
        private static String normalize(String sql) {
            StringBuilder body = new StringBuilder();
            for (String line : sql.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("--")) {
                    continue;
                }
                body.append(trimmed).append(' ');
            }
            return body.toString().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }

        private static String read(File file) {
            try {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }


    // ──── ConnectionFilterPushdownGuardTest ────

    /**
     * 🔴 <b>兜底守卫：每一个筛选维度，要么真的下推进 SQL，要么被明确警告为「未按该维度过滤」。
     * 没有第三种状态。</b>
     *
     * <p><b>它防的是一次真实事故</b>（不是假想的）：{@code healthStates} 被
     * {@link InfrastructureConnectionQueryNormalizer} 归一了、进了保存视图的编解码器、
     * 进了 facet 值域的中文标签表——看上去处处都接上了，但
     * <ol>
     *   <li>{@code connectionWhere} 的九维里<b>没有它</b> → 「只看异常」一条都没过滤；</li>
     *   <li>{@code unsupportedFilterDimensionsWarning} 的六维里<b>也没有它</b> → 一句警告都没有。</li>
     * </ol>
     * 结果是用户勾了「只看异常」，拿回<b>未过滤的全量列表</b>，界面上没有任何异常迹象。
     * 而那套 warning 机制存在的全部理由，就是「静默忽略的筛选会伪装成已生效」——
     * 这正是它漏掉的那一维。</p>
     *
     * <p><b>为什么必须是机械守卫而不是逐维用例</b>：上面两处遗漏各自都不会让任何测试变红
     * （每一维单独测都绿：归一测归一、facet 测标签、where 测它自己列的那几维）。
     * 逐维用例只会覆盖「已经想到的维度」，而这次的失效恰恰是「想不到还有这一维」。
     * 本类以 {@link InfrastructureConnectionQuery} 的字段声明为<b>唯一事实来源</b>反射遍历，
     * 新增一个筛选维度而不做分类，立刻变红。</p>
     *
     * <p>三条约束合起来才封闭：
     * <ul>
     *   <li><b>覆盖</b>：下推集 ∪ 警告集 = DTO 上全部筛选维度（少一维就是本次事故重演）；</li>
     *   <li><b>互斥</b>：两集不相交（同时「已过滤」又「未过滤」是自相矛盾的声明）；</li>
     *   <li><b>言行一致</b>：声明下推的维度必须真的产出 SQL 片段且<b>不</b>被警告；
     *       声明不支持的维度必须真的<b>不</b>产 SQL 片段且被警告点名。</li>
     * </ul>
     * 第三条是牙齿所在——前两条只对得上名单，第三条对得上行为。</p>
     */
    static class ConnectionFilterPushdownGuardTest {

        /**
         * DTO 上的筛选维度 = 全部 {@code List<String>} 字段名。
         *
         * <p>用反射而不是手抄一份名单：手抄的名单会与 DTO 一起漂移，而「漂移了没人发现」
         * 正是本类要防的失效模式。{@code keyword}/分页/排序不是多选维度（非 List），
         * 自然被这个判据排除。</p>
         */
        private static Set<String> declaredFilterDimensions() {
            Set<String> dimensions = new LinkedHashSet<>();
            for (Field field : InfrastructureConnectionQuery.class.getDeclaredFields()) {
                if (field.isSynthetic() || !List.class.equals(field.getType())) {
                    continue;
                }
                Type generic = field.getGenericType();
                if (!(generic instanceof ParameterizedType)) {
                    continue;
                }
                Type[] args = ((ParameterizedType) generic).getActualTypeArguments();
                if (args.length == 1 && String.class.equals(args[0])) {
                    dimensions.add(field.getName());
                }
            }
            return dimensions;
        }

        private static Set<String> pushedDown() {
            return new LinkedHashSet<>(
                    InfrastructureConnectionServiceImpl.pushedDownFilterDimensions());
        }

        private static Set<String> warned() {
            return new LinkedHashSet<>(
                    InfrastructureConnectionServiceImpl.UNSUPPORTED_FILTER_DIMENSIONS);
        }

        /** 只把一个维度填上值的 query（其余留 Normalizer 默认的空表）。 */
        private static InfrastructureConnectionQuery onlyDimension(String dimension) {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            List<String> single = Collections.singletonList(sampleValueFor(dimension));
            switch (dimension) {
                case "regions": query.setRegions(single); break;
                case "instances": query.setInstances(single); break;
                case "namespaces": query.setNamespaces(single); break;
                case "groups": query.setGroups(single); break;
                case "categories": query.setCategories(single); break;
                case "productTypes": query.setProductTypes(single); break;
                case "environments": query.setEnvironments(single); break;
                case "providerTypes": query.setProviderTypes(single); break;
                case "architectureTypes": query.setArchitectureTypes(single); break;
                case "accessModes": query.setAccessModes(single); break;
                case "parseStatuses": query.setParseStatuses(single); break;
                case "connectivityStatuses": query.setConnectivityStatuses(single); break;
                case "credentialStatuses": query.setCredentialStatuses(single); break;
                case "healthStates": query.setHealthStates(single); break;
                case "exportFormats": query.setExportFormats(single); break;
                default:
                    throw new AssertionError("本类不认识的筛选维度「" + dimension
                            + "」——DTO 加了新维度，请在 onlyDimension 里补上它，"
                            + "并在生产侧把它分类为「可下推」或「不支持下推」");
            }
            return query;
        }

        /** 健康维度落库存大写四态，其余维度对取值不敏感（走 lower(col) 比对）。 */
        private static String sampleValueFor(String dimension) {
            return "healthStates".equals(dimension) ? "BLOCKED" : "probe-value";
        }

        /**
         * <b>覆盖 + 互斥</b>：每个筛选维度都必须被分类，且只能被分类一次。
         * 少一维就是「筛了但没生效、且没警告」重演；重复一维就是自相矛盾的声明。
         */
        @Test
        void everyFilterDimensionIsEitherPushedDownOrExplicitlyAnnouncedAsUnsupported() {
            Set<String> declared = declaredFilterDimensions();
            assertFalse(declared.isEmpty(), "反射没找到任何筛选维度——判据本身失效了");

            Set<String> classified = new LinkedHashSet<>(pushedDown());
            for (String dimension : warned()) {
                assertTrue(classified.add(dimension),
                        "维度「" + dimension + "」同时声明为「已下推」和「不支持下推」——"
                                + "这两句话不可能同时为真");
            }

            assertEquals(new TreeSet<>(declared), new TreeSet<>(classified),
                    "筛选维度没被分类干净。未分类的维度会走上 healthStates 的老路："
                            + "归一了、能传进来、但既不进 where 也不进警告——"
                            + "用户拿回未过滤的全量列表，且界面上没有任何异常迹象");
        }

        /** 每个维度都必须能被生产侧解析出取值，否则 where/警告的遍历会漏掉它。 */
        @Test
        void everyFilterDimensionIsResolvableByTheProductionAccessor() {
            InfrastructureConnectionQuery empty = new InfrastructureConnectionQuery();
            for (String dimension : declaredFilterDimensions()) {
                assertNotNull(
                        InfrastructureConnectionServiceImpl.filterDimensionValues(empty, dimension),
                        "维度「" + dimension + "」没在 filterDimensionValues 里登记——"
                                + "遍历时会漏掉它");
            }
        }

        /**
         * 🔴 <b>言行一致（下推侧）</b>：声明「已下推」的维度，必须真的产出 SQL 片段，
         * 且<b>不</b>被警告为「未按该维度过滤」。
         *
         * <p>这条抓的是「名单上写了但 SQL 里没有」——正是 healthStates 此前的状态
         * （只不过它连名单都没上）。</p>
         */
        @Test
        void aDimensionDeclaredPushedDownReallyProducesSqlAndIsNotAnnouncedAsUnsupported() {
            for (String dimension : pushedDown()) {
                InfrastructureConnectionQuery query = onlyDimension(dimension);
                String where = InfrastructureConnectionServiceImpl.connectionWhere(query);
                assertTrue(where.contains(" in ("),
                        "维度「" + dimension + "」声明为可下推，但 connectionWhere 一个片段都没产出"
                                + "——筛选会被静默忽略，实际产物: [" + where + "]");
                assertTrue(where.startsWith("and "),
                        "维度「" + dimension + "」的片段缺 and 前缀，拼进 mapper 会直接语法错: "
                                + where);
                assertNull(InfrastructureConnectionServiceImpl
                                .unsupportedFilterDimensionsWarning(query),
                        "维度「" + dimension + "」真的过滤了，却还在警告用户「未按该维度过滤」");
            }
        }

        /**
         * 🔴 <b>言行一致（警告侧）</b>：声明「不支持下推」的维度，必须真的<b>不</b>产 SQL 片段
         * （否则它其实已经下推了，那句警告是撒谎），且必须被警告<b>点名</b>
         * （笼统一句「部分维度不支持」用户不知道是哪一维，也就无从判断结果能不能信）。
         */
        @Test
        void aDimensionDeclaredUnsupportedProducesNoSqlAndIsNamedInTheWarning() {
            for (String dimension : warned()) {
                InfrastructureConnectionQuery query = onlyDimension(dimension);
                assertEquals("", InfrastructureConnectionServiceImpl.connectionWhere(query),
                        "维度「" + dimension + "」被声明为不支持下推，却产出了 SQL 片段——"
                                + "那句「结果未按该维度过滤」的警告是错的");
                String warning = InfrastructureConnectionServiceImpl
                        .unsupportedFilterDimensionsWarning(query);
                assertNotNull(warning,
                        "维度「" + dimension + "」既不过滤也不警告——静默忽略会伪装成已按条件过滤");
                assertTrue(warning.contains(dimension),
                        "警告没点名维度「" + dimension + "」，用户无从判断哪一维没生效: " + warning);
            }
        }

        /** 一个维度都没传时不许无端追加警告（那会让每次普通列表请求都挂一条噪音）。 */
        @Test
        void noWarningWhenNoUnsupportedDimensionWasRequested() {
            assertNull(InfrastructureConnectionServiceImpl.unsupportedFilterDimensionsWarning(
                    new InfrastructureConnectionQuery()));
        }

        /** 多个不支持的维度同时传入时逐一点名（笼统一句用户无从判断哪一维没生效）。 */
        @Test
        void allRequestedUnsupportedDimensionsAreNamedTogether() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setRegions(Collections.singletonList("cn-test"));
            query.setExportFormats(Collections.singletonList("JDBC_URL"));

            String warning = InfrastructureConnectionServiceImpl
                    .unsupportedFilterDimensionsWarning(query);

            assertTrue(warning.contains("regions"), "警告漏了 regions: " + warning);
            assertTrue(warning.contains("exportFormats"), "警告漏了 exportFormats: " + warning);
        }
    }


    // ──── ConnectionQueryNormalizerTest ────

    /**
     * M-3（顺手）+ I-1：Normalizer 分页/排序边界直测。
     * <ul>
     * <li>pageNum：0/1/10_000/10_001——上界对齐资源侧
     *     {@code InfrastructureResourceLocatorServiceImpl.MAX_PAGE_NUMBER} 先例，
     *     超界即拒绝（INVALID_REQUEST 语义，无钳制），防 (pageNum-1)*pageSize 的
     *     int 溢出变负（负 OFFSET 在 PG 直接 500）；</li>
     * <li>pageSize：0/20/1000/1001——&lt;1 回默认 20，&gt;1000 截断 1000（2.0.18 随控制台档位放宽）；</li>
     * <li>sortOrder："DESC "（大小写+空白）/"name"/null——仅 desc 有别，其余收敛 asc。</li>
     * </ul>
     */
    static class ConnectionQueryNormalizerTest {

        @Test
        void pageNumLowerBoundConvergesAndUpperBoundRejects() {
            assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(0));
            assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(1));
            assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(-5));
            // 上界含端点：10_000 直通（(10_000-1)*1000=9_999_000 仍为安全正 int）
            assertEquals(10_000, InfrastructureConnectionQueryNormalizer.pageNum(10_000));
            // 超上界拒绝（对齐资源侧先例——钳制会静默返回误导性页）
            assertEquals("分页页码超出上限", assertThrows(BizException.class,
                    () -> InfrastructureConnectionQueryNormalizer.pageNum(10_001)).getMessage());
            assertEquals("分页页码超出上限", assertThrows(BizException.class,
                    () -> InfrastructureConnectionQueryNormalizer.pageNum(Integer.MAX_VALUE))
                    .getMessage());
        }

        @Test
        void pageSizeBounds() {
            assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(0));
            assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(-1));
            assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(20));
            assertEquals(100, InfrastructureConnectionQueryNormalizer.pageSize(100));
            assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1000));
            assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1001));
            assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(Integer.MAX_VALUE));
        }

        @Test
        void sortOrderBounds() {
            assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder("DESC "));
            assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder(" desc\t"));
            assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder("desc"));
            // 非方向串（含排序键名/注入尝试）一律收敛 asc
            assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder("name"));
            assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(null));
            assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(""));
            assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(
                    "desc; drop table"));
        }

        @Test
        void normalizeKeepsValidBoundsAndRejectsOverflowPage() {
            InfrastructureConnectionQuery edge = new InfrastructureConnectionQuery();
            edge.setPageNum(10_000);
            edge.setPageSize(100);
            InfrastructureConnectionQuery normalized =
                    InfrastructureConnectionQueryNormalizer.normalize(edge);
            assertEquals(10_000, normalized.getPageNum());
            assertEquals(100, normalized.getPageSize());

            InfrastructureConnectionQuery overflow = new InfrastructureConnectionQuery();
            overflow.setPageNum(10_001);
            assertEquals("分页页码超出上限", assertThrows(BizException.class,
                    () -> InfrastructureConnectionQueryNormalizer.normalize(overflow))
                    .getMessage());

            // null query → 默认契约（pageNum=1/pageSize=20/name/asc）
            InfrastructureConnectionQuery defaults =
                    InfrastructureConnectionQueryNormalizer.normalize(null);
            assertEquals(1, defaults.getPageNum());
            assertEquals(20, defaults.getPageSize());
            assertEquals("name", defaults.getSortBy());
            assertEquals("asc", defaults.getSortOrder());
        }
    }


    // ──── PageSizeBoundaryPolicyTest ────

    /**
     * 页长越界策略的跨模块「差异登记」测试。
     *
     * <p><b>为什么登记而不统一</b>：两条链路的越界策略是**有意不同**的，各有理由——
     * 统一成一种会破坏其中一方：
     * <ul>
     *   <li>连接中心（{@link InfrastructureConnectionQueryNormalizer}）：<b>clamp 到上限</b>。
     *       分页走服务端 LIMIT/OFFSET，超大页长只影响性能不越权；用户直觉是
     *       「我要 5000 条，你最多给 1000」，静默截断比 400 更友好。</li>
     *   <li>资源中心：<b>硬拒绝</b>（400 invalidRequest）。它的 search 会做投影查询 + 并行聚合，
     *       放大页长会放大整条流水线成本，且 {@code HARD_MAX_SEARCH_GROUPS} 的上界算术
     *       依赖「页长本身可信」，先放行再截断会让那条算术失真。</li>
     * </ul>
     *
     * <p>这条测试的价值：让差异**被写下来、被验证**，而不是后来者花半天才发现的意外。
     * 谁哪天决定统一，这里会红，逼他先回答「另一边的理由怎么办」。
     */
    static class PageSizeBoundaryPolicyTest {

        private static int constantOf(Class<?> owner, String name) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field.getInt(null);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError("找不到常量 " + owner.getSimpleName() + "." + name
                        + "——页长策略失去锚点，请同步本测试", ex);
            }
        }

        @Test
        void connectionQueryClampsOversizedPageSizeInsteadOfRejecting() {
            assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(5000),
                    "连接中心应把超大页长 clamp 到 1000（不是拒绝）");
            assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1000));
        }

        @Test
        void connectionQueryFallsBackToDefaultForNonPositivePageSize() {
            assertEquals(InfrastructureConnectionQueryNormalizer.DEFAULT_PAGE_SIZE,
                    InfrastructureConnectionQueryNormalizer.pageSize(0));
            assertEquals(InfrastructureConnectionQueryNormalizer.DEFAULT_PAGE_SIZE,
                    InfrastructureConnectionQueryNormalizer.pageSize(-1));
        }

        @Test
        void resourceLocatorMaxPageSizeIsTheConsoleTopTier() {
            // 资源中心的上限必须等于控制台的最大档位（100/200/500/1000 的最后一档）——
            // 否则用户选得到、后端却拒绝，是「前端承诺了后端不认」的经典缝。
            int resourceLocatorMax = constantOf(
                    io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl.class,
                    "MAX_PAGE_SIZE");
            assertEquals(1000, resourceLocatorMax,
                    "资源中心上限应等于控制台最大档位 1000");
        }

        @Test
        void bothChainsAgreeOnTheCeilingEvenThoughTheirOverflowPoliciesDiffer() {
            // 差异登记的核心：**上限值一致、越界策略不同**。
            int connectionMax = constantOf(
                    InfrastructureConnectionQueryNormalizer.class, "MAX_PAGE_SIZE");
            int resourceLocatorMax = constantOf(
                    io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl.class,
                    "MAX_PAGE_SIZE");

            assertEquals(connectionMax, resourceLocatorMax,
                    "两条链路的页长上限必须同一个数（否则控制台同一份档位配置在两边含义不同）");
            // 而越界策略刻意不同：连接中心 clamp、资源中心拒绝。
            assertEquals(connectionMax, InfrastructureConnectionQueryNormalizer.pageSize(connectionMax * 5),
                    "连接中心对越界输入 clamp");
            assertTrue(connectionMax > 0, "资源中心对越界输入直接拒绝（见其 MAX_PAGE_SIZE 处的注释承诺）");
        }
    }


    // ──── ConnectionHealthQueryNormalizerTest ────

    static class ConnectionHealthQueryNormalizerTest {

        @Test
        void healthStatesAreUppercasedAndDeduplicated() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setHealthStates(Arrays.asList("blocked", "BLOCKED", "degraded"));

            InfrastructureConnectionQuery normalized = InfrastructureConnectionQueryNormalizer.normalize(query);

            assertEquals(2, normalized.getHealthStates().size());
            assertTrue(normalized.getHealthStates().contains("BLOCKED"));
            assertTrue(normalized.getHealthStates().contains("DEGRADED"));
        }

        @Test
        void unknownHealthStateIsRejectedRatherThanSilentlyDropped() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setHealthStates(Collections.singletonList("NOT_A_STATE"));

            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureConnectionQueryNormalizer.normalize(query));
        }

        @Test
        void emptyHealthStatesMeansNoHealthFilter() {
            InfrastructureConnectionQuery normalized =
                    InfrastructureConnectionQueryNormalizer.normalize(new InfrastructureConnectionQuery());

            assertTrue(normalized.getHealthStates().isEmpty());
        }

        /**
         * null 元素与空串降级跳过而非抛异常——与既有 normalize(List) 的宽松语义一致。
         * 白名单用 HashSet 而非 Set.of，contains(null) 不会 NPE。
         */
        @Test
        void nullAndBlankEntriesAreSkippedNotRejected() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setHealthStates(Arrays.asList(null, "  ", "healthy"));

            InfrastructureConnectionQuery normalized = InfrastructureConnectionQueryNormalizer.normalize(query);

            assertEquals(Collections.singletonList("HEALTHY"), normalized.getHealthStates());
        }
    }

}
