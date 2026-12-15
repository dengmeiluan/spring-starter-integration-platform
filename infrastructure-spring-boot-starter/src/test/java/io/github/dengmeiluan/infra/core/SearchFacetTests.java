package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import java.util.HashMap;
import java.util.Locale;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceCatalogService;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanCoordinator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureMemberHistogramRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import static org.mockito.Mockito.mock;

/**
 * SearchFacetTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureUnifiedSearchQueryServiceTest
 * @see InfrastructureUnifiedSearchServiceTest
 * @see InfrastructureUnifiedSearchConfigBridgeTest
 * @see InfrastructureFacetValueRebuildServiceTest
 * @see InfrastructureFacetValueRebuilderTest
 * @see InfrastructureResourceCatalogStatsServiceTest
 * @see InfrastructureResourceSuggestServiceTest
 * @see InfrastructureSuggestServiceTest
 * @see InfrastructureSuggestFacadeImplTest
 */
@Suite
@SelectClasses({SearchFacetTests.InfrastructureUnifiedSearchQueryServiceTest.class, SearchFacetTests.InfrastructureUnifiedSearchServiceTest.class, SearchFacetTests.InfrastructureUnifiedSearchConfigBridgeTest.class, SearchFacetTests.InfrastructureFacetValueRebuildServiceTest.class, SearchFacetTests.InfrastructureFacetValueRebuilderTest.class, SearchFacetTests.InfrastructureResourceCatalogStatsServiceTest.class, SearchFacetTests.InfrastructureResourceSuggestServiceTest.class, SearchFacetTests.InfrastructureSuggestServiceTest.class, SearchFacetTests.InfrastructureSuggestFacadeImplTest.class})
public final class SearchFacetTests {
    private SearchFacetTests() {
    }

    // ──── InfrastructureUnifiedSearchQueryServiceTest ────

    /**
     * 统一搜索查询侧契约（Task 8b）——命令面板端点的授权裁剪、下推与分组接通。
     *
     * <p>本测试的重点是**权限按对象类型下推**这一条：端点门禁是「两权之一」，
     * 真正的裁剪在服务层。若裁剪失效，只有一类权限的用户就能枚举另一类对象的清单
     * （Task 7 记过的同款失效模式）。故这里逐一断言「哪种权限组合能看到哪些类型」，
     * 并断言 SQL 收到的 objectTypes 参数就是那个白名单——不是只看返回值。</p>
     *
     * <p>Java 8：无 {@code Set.of} / {@code List.of}，用 {@code HashSet} + {@code Arrays.asList}。</p>
     */
    static class InfrastructureUnifiedSearchQueryServiceTest {

        private static final String CONNECTION_VIEW = "infra:connection:view";
        private static final String LOCATOR_VIEW = "infra:resource-locator:view";

        /** 记录 mapper 实际收到的参数——授权下推是否发生只能从这里看出来。 */
        private static final class RecordingMapper implements InfrastructureUnifiedSearchDocMapper {
            String keyword;
            List<String> prefixTokens;
            List<String> objectTypes;
            int limit = -1;
            List<String> authzSourceKeys;
            int searchCalls;
            List<InfrastructureUnifiedSearchDoc> result = new ArrayList<InfrastructureUnifiedSearchDoc>();

            @Override
            public List<InfrastructureUnifiedSearchDoc> search(String keyword,
                    List<String> prefixTokens, List<String> objectTypes, int limit,
                    List<String> authzSourceKeys, List<String> configEnvironments) {
                this.searchCalls++;
                this.keyword = keyword;
                this.prefixTokens = prefixTokens;
                this.objectTypes = objectTypes;
                this.limit = limit;
                this.authzSourceKeys = authzSourceKeys;
                return result;
            }

            @Override
            public List<InfrastructureUnifiedSearchDoc> searchExact(String keyword,
                    List<String> objectTypes, int limit, List<String> authzSourceKeys,
                    List<String> environments, List<String> namespaceIds,
                    List<String> configEnvironments) {
                return Collections.emptyList();
            }

            @Override
            public List<InfrastructureUnifiedSearchDoc> searchPrefix(String keywordPrefix,
                    List<String> objectTypes, int limit, List<String> authzSourceKeys,
                    List<String> environments, List<String> namespaceIds,
                    List<String> configEnvironments) {
                return Collections.emptyList();
            }

            @Override
            public List<InfrastructureUnifiedSearchDoc> searchScoped(String keyword,
                    List<String> prefixTokens, List<String> objectTypes, int limit,
                    List<String> authzSourceKeys, List<String> environments,
                    List<String> namespaceIds, List<String> configEnvironments) {
                return search(keyword, prefixTokens, objectTypes, limit, authzSourceKeys,
                        configEnvironments);
            }

            @Override
            public int upsertBatch(List<InfrastructureUnifiedSearchDoc> docs) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<String> findObjectKeysByType(String objectType) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int deleteByObjectKeys(String objectType, List<String> objectKeys) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int deleteByObjectType(String objectType) {
                throw new UnsupportedOperationException();
            }

            @Override
            public long countByObjectType(String objectType) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int rebuildConfigDocsFromSnapshots() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int rebuildResourceDocs(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int upsertResourceDocsByIdentities(
                    io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin,
                    List<String> identities) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int deleteResourceDocsByIdentities(List<String> identities) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int rebuildPlatformLinkDocs() {
                throw new UnsupportedOperationException();
            }

            @Override
            public void setMaintenanceStatementTimeout() {
                throw new UnsupportedOperationException();
            }
        }

        private static final class FixedUser implements InfrastructureSecurityContext {
            private final InfraUser user;
            FixedUser(InfraUser user) {
                this.user = user;
            }
            @Override
            public InfraUser currentUser() {
                return user;
            }
            @Override
            public InfraUser authenticateToken(String token) {
                throw new UnsupportedOperationException();
            }
        }

        private static InfraUser userWith(String... permissions) {
            Set<String> perms = new HashSet<String>(Arrays.asList(permissions));
            return new InfraUser(1L, "tester", perms);
        }

        private static InfrastructureUnifiedSearchDoc doc(String type, String key, String title) {
            InfrastructureUnifiedSearchDoc row = new InfrastructureUnifiedSearchDoc();
            row.setObjectType(type);
            row.setObjectKey(key);
            row.setTitle(title);
            row.setSearchText("行情主库 10.20.3.11:3306 quote");
            return row;
        }

        private static InfrastructureUnifiedSearchQueryService service(
                RecordingMapper mapper, InfraUser user) {
            return new InfrastructureUnifiedSearchQueryService(mapper, new FixedUser(user));
        }

        // ---------------------------------------------------------------- 授权下推

        /**
         * 只有连接查看权 → 只能搜 CONNECTION。
         * <p>若这条红了，说明只有连接权限的用户能搜到平台链接（另一个权限域的对象）。</p>
         */
        @Test
        void connectionViewOnlyCallerCanOnlySearchConnections() {
            RecordingMapper mapper = new RecordingMapper();
            service(mapper, userWith(CONNECTION_VIEW)).search("行情", 8);

            assertEquals(Arrays.asList("CONNECTION"), mapper.objectTypes,
                    "只有连接查看权的调用者不得下推 CONNECTION 以外的类型");
        }

        /**
         * 只有资源定位查看权 → 只能搜 PLATFORM_LINK（平台链接归该权限域，已核实
         * InfrastructurePlatformLinkController#list 用的就是这一串）。
         * <p>若这条红了且多出 CONNECTION，就是 Task 7 那次泄露的同款：
         * 只有资源定位权限的用户枚举到了连接。</p>
         */
        @Test
        void locatorViewOnlyCallerCannotSeeConnections() {
            RecordingMapper mapper = new RecordingMapper();
            service(mapper, userWith(LOCATOR_VIEW)).search("行情", 8);

            assertEquals(Arrays.asList("PLATFORM_LINK"), mapper.objectTypes,
                    "只有资源定位查看权的调用者不得下推 CONNECTION");
            assertFalse(mapper.objectTypes.contains("CONNECTION"),
                    "连接属于另一个权限域，不得因单一权限而可见");
        }

        /** 两权俱全 → 两类都能搜，且顺序与 groupByObjectType 的固定序一致。 */
        @Test
        void callerWithBothPermissionsSearchesBothTypesInGroupOrder() {
            RecordingMapper mapper = new RecordingMapper();
            service(mapper, userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("行情", 8);

            assertEquals(Arrays.asList("CONNECTION", "PLATFORM_LINK"), mapper.objectTypes);
        }

        /**
         * 无相关权限 / 未登录 → 空结果且**根本不查库**。
         * <p>不查库有两个理由：空集合会生成 {@code in ()} 的非法 SQL（mapper 非空契约），
         * 且 fail-closed 语义要求无权时不产生任何数据库侧可观测行为。</p>
         */
        @Test
        void callerWithoutAnyViewPermissionShortCircuitsBeforeTouchingTheDatabase() {
            RecordingMapper irrelevant = new RecordingMapper();
            assertTrue(service(irrelevant, userWith("infra:connection:config")).search("行情", 8)
                    .isEmpty());
            assertEquals(0, irrelevant.searchCalls, "无可检索类型时不得触发 SQL");

            RecordingMapper anonymous = new RecordingMapper();
            assertTrue(service(anonymous, null).search("行情", 8).isEmpty());
            assertEquals(0, anonymous.searchCalls, "未登录不得触发 SQL");

            RecordingMapper nullPerms = new RecordingMapper();
            assertTrue(service(nullPerms, new InfraUser(1L, "t", null)).search("行情", 8).isEmpty());
            assertEquals(0, nullPerms.searchCalls, "权限串为 null 不得触发 SQL");
        }

        /**
         * RESOURCE 刻意不放行（fail-closed）——理由是行级授权缺口，不是权限串：
         * 资源侧既有读路径都带 source_key EXISTS 半连接，而本表 RESOURCE 分区是整表投影、
         * 无任何行级判据。这条测试**锁的是那个取舍**，改动前先读
         * searchableObjectTypes 的 javadoc。
         */
        @Test
        void resourceTypeStaysClosedUntilRowLevelAuthorizationExists() {
            RecordingMapper mapper = new RecordingMapper();
            service(mapper, userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("行情", 8);

            assertFalse(mapper.objectTypes.contains("RESOURCE"),
                    "RESOURCE 分区无行级授权判据，放行等于绕过资源侧唯一的行级授权");
        }

        // ---------------------------------------------------------------- 接通与下推参数

        /** 分组接通：mapper 的行经 groupByObjectType 成为固定序的分组，且带中文标签。 */
        @Test
        void rowsAreGroupedByObjectTypeWithChineseLabels() {
            RecordingMapper mapper = new RecordingMapper();
            mapper.result = Arrays.asList(
                    doc("PLATFORM_LINK", "7", "行情看板"),
                    doc("CONNECTION", "conn-1", "行情主库"),
                    doc("CONNECTION", "conn-2", "行情备库"));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(mapper, userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("行情", 8);

            assertEquals(2, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals("连接", groups.get(0).getLabel());
            assertEquals("PLATFORM_LINK", groups.get(1).getObjectType());
            assertEquals("平台链接", groups.get(1).getLabel());
            // 组内保留上游 SQL 顺序（相关性排序是 SQL 的职责）
            assertEquals(Arrays.asList("行情主库", "行情备库"),
                    Arrays.asList(groups.get(0).getItems().get(0).getTitle(),
                            groups.get(0).getItems().get(1).getTitle()));
        }

        /** 关键词与 limit 的归一都发生在服务层，SQL 拿到的是收敛后的值。 */
        @Test
        void keywordIsTrimmedAndLimitIsClampedBeforeReachingSql() {
            RecordingMapper mapper = new RecordingMapper();
            service(mapper, userWith(CONNECTION_VIEW)).search("  行情主库  ", 999);

            assertEquals("行情主库", mapper.keyword, "SQL 必须收到 trim 后的原词（精确档比的是它）");
            assertEquals(20, mapper.limit, "limit 必须被收敛到上限 20");
        }

        /** limit 非正值取默认 8，不把 0 或负数原样喂给 SQL 的 limit 子句。 */
        @Test
        void nonPositiveLimitFallsBackToDefault() {
            RecordingMapper zero = new RecordingMapper();
            service(zero, userWith(CONNECTION_VIEW)).search("行情", 0);
            assertEquals(8, zero.limit);

            RecordingMapper negative = new RecordingMapper();
            service(negative, userWith(CONNECTION_VIEW)).search("行情", -3);
            assertEquals(8, negative.limit);
        }

        /**
         * 空白 / 超长 / 含控制字符的输入降级为空结果且不查库——**不抛异常**。
         * 命令面板是边敲边搜，粘贴一段长文本时该看到「没有候选」而不是红色错误弹窗。
         */
        @Test
        void blankOversizedAndControlCharKeywordsDegradeToEmptyWithoutQuerying() {
            StringBuilder tooLong = new StringBuilder();
            for (int i = 0; i < 129; i++) {
                tooLong.append('a');
            }
            String[] inputs = {null, "", "   ", tooLong.toString(), "行情\u0000主库", "行情\u001b主库"};
            for (String input : inputs) {
                RecordingMapper mapper = new RecordingMapper();
                assertTrue(service(mapper, userWith(CONNECTION_VIEW)).search(input, 8).isEmpty(),
                        "应降级为空结果：" + input);
                assertEquals(0, mapper.searchCalls, "降级输入不得触发 SQL：" + input);
            }
        }

        /** mapper 返回 null 视同无命中，不 NPE。 */
        @Test
        void nullMapperResultDegradesToEmptyGroups() {
            RecordingMapper mapper = new RecordingMapper();
            mapper.result = null;
            assertTrue(service(mapper, userWith(CONNECTION_VIEW)).search("行情", 8).isEmpty());
        }

        /** 脏行（null 元素 / 未登记类型）丢弃而非造出点不开的死条目。 */
        @Test
        void dirtyRowsAreDroppedRatherThanRendered() {
            RecordingMapper mapper = new RecordingMapper();
            mapper.result = Arrays.asList(
                    null,
                    doc("SOMETHING_ELSE", "x", "未登记类型"),
                    doc("CONNECTION", "conn-1", "行情主库"));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(mapper, userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("行情", 8);

            assertEquals(1, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals(1, groups.get(0).getItems().size());
        }

        // ---------------------------------------------------------------- 出参与序列化

        /**
         * 出参**不含** search_text 与 id。
         * <p>search_text 是拼接出来的检索正文（连接侧含 connection_id 与端点原始串），
         * id 是投影表自增主键、会诱导前端拿它当跳转键（真正的跳转键是 object_key）。
         * 这条断言直接对 JSON 做，因为「VO 上没有这个字段」和「序列化后没有这个字段」
         * 是两件事——Lombok 与 Jackson 的组合出过静默空壳的先例。</p>
         */
        @Test
        void responseJsonDoesNotLeakSearchTextOrProjectionId() throws Exception {
            RecordingMapper mapper = new RecordingMapper();
            InfrastructureUnifiedSearchDoc row = doc("CONNECTION", "conn-1", "行情主库");
            row.setId(4242L);
            row.setSearchText("conn-1 行情主库 10.20.3.11:3306 quote");
            mapper.result = Collections.singletonList(row);

            String json = new ObjectMapper().writeValueAsString(
                    service(mapper, userWith(CONNECTION_VIEW)).search("行情", 8));

            assertFalse(json.contains("searchText"), "检索正文不得出参：" + json);
            assertFalse(json.contains("10.20.3.11"), "检索正文里的端点串不得出参：" + json);
            assertFalse(json.contains("4242"), "投影表自增主键不得出参：" + json);
            assertTrue(json.contains("\"objectKey\":\"conn-1\""), "跳转键必须出参：" + json);
        }

        /**
         * 分组 VO 的序列化守卫：本类型进 HTTP 响应体，必须是标准 getter 形态。
         * 本模块有若干手写值对象用无 {@code get} 前缀的访问器，Jackson 默认不识别，
         * 会把整个对象**静默**序列化成 <code>{}</code>——不报错，前端拿到空壳。
         * 故真调一次 ObjectMapper 断言字段可见，而不是靠肉眼看注解。
         */
        @Test
        void groupVoSerializesFieldsRatherThanAnEmptyObject() throws Exception {
            InfrastructureUnifiedSearchVO item = new InfrastructureUnifiedSearchVO();
            item.setObjectType("CONNECTION");
            item.setObjectKey("conn-1");
            item.setTitle("行情主库");

            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType("CONNECTION");
            group.setLabel("连接");
            group.setItems(Collections.singletonList(item));

            String json = new ObjectMapper().writeValueAsString(group);

            assertFalse("{}".equals(json), "分组 VO 被静默序列化成空壳：" + json);
            assertTrue(json.contains("\"objectType\":\"CONNECTION\""), "objectType 未被序列化：" + json);
            assertTrue(json.contains("\"label\":\"连接\""), "label 未被序列化：" + json);
            assertTrue(json.contains("\"items\":["), "items 未被序列化：" + json);
            assertTrue(json.contains("\"objectKey\":\"conn-1\""), "组内条目未被序列化：" + json);
        }

        /**
         * 响应体是**分组数组**而不是 {@code {objectType: [...]}} 的对象映射。
         * <p>JSON 对象的键序不是各客户端都保证保留的，而分组顺序在本模块是产品决策
         * （连接最前）。数组把顺序钉进数据结构本身，前端弄不丢。</p>
         */
        @Test
        void responseIsAnOrderedArrayNotAKeyedObject() throws Exception {
            RecordingMapper mapper = new RecordingMapper();
            mapper.result = Arrays.asList(
                    doc("PLATFORM_LINK", "7", "行情看板"),
                    doc("CONNECTION", "conn-1", "行情主库"));

            String json = new ObjectMapper().writeValueAsString(
                    service(mapper, userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("行情", 8));

            assertTrue(json.startsWith("["), "响应体应是数组：" + json);
            assertTrue(json.indexOf("CONNECTION") < json.indexOf("PLATFORM_LINK"),
                    "连接分组必须排在平台链接之前：" + json);
        }

        // ---------------------------------------------------------------- 纯函数细目

        /** 权限串常量必须与既有控制器逐字一致——写错一个字符等于门禁形同虚设。 */
        @Test
        void permissionConstantsMatchTheStringsExistingControllersUse() {
            assertEquals("infra:connection:view",
                    InfrastructureUnifiedSearchService.PERMISSION_CONNECTION_VIEW);
            assertEquals("infra:resource-locator:view",
                    InfrastructureUnifiedSearchService.PERMISSION_RESOURCE_LOCATOR_VIEW);
            // 2026-11-21 波7：CONFIG 活桥用配置中心读路径的同一串（InfrastructureConfigCenterController）
            assertEquals("infra:config:view",
                    InfrastructureUnifiedSearchService.PERMISSION_CONFIG_VIEW);
        }

        /** 白名单返回不可变视图——调用方往里加 RESOURCE 应当立刻炸，而不是静默生效。 */
        @Test
        void objectTypeWhitelistIsImmutable() {
            List<String> types = InfrastructureUnifiedSearchService.searchableObjectTypes(
                    new HashSet<String>(Arrays.asList(CONNECTION_VIEW)));
            try {
                types.add("RESOURCE");
                org.junit.jupiter.api.Assertions.fail("白名单必须不可变");
            } catch (UnsupportedOperationException expected) {
                assertNotNull(expected);
            }
        }

        /**
         * phrase_prefix 的 token 切分：**必须切成单 token**。
         * <p>整串含分隔符的关键词作为单元素不命中任何索引 token（2.0.3 缺陷，建议恒空）。</p>
         */
        @Test
        void keywordIsSplitIntoSingleTokensForPhrasePrefix() {
            assertEquals(Arrays.asList("send", "exchange", "bond", "price", "2021"),
                    InfrastructureUnifiedSearchService.phrasePrefixTokens(
                            "send_exchange_bond_price_2021"));
            assertEquals(Arrays.asList("quote", "db"),
                    InfrastructureUnifiedSearchService.phrasePrefixTokens("Quote-DB"));
        }

        /** 切完为空时回退整串（防呆），不返回空数组——空 ARRAY[] 是非法 SQL。 */
        @Test
        void tokenizerFallsBackToTheWholeKeywordWhenNothingSurvivesSplitting() {
            List<String> tokens = InfrastructureUnifiedSearchService.phrasePrefixTokens("!!!");
            assertEquals(Collections.singletonList("!!!"), tokens);
            assertFalse(tokens.isEmpty(), "空 token 数组会生成非法的 ARRAY[]");
        }

        /**
         * 切分与小写化**不得取决于宿主 JVM 默认 locale**。
         * <p>土耳其语 locale 下无参 {@code toLowerCase()} 把 {@code "I"} 变成点下 ı，
         * 与索引侧对不上。这与 Task 7c 把 rankAndTrim 的无参 toLowerCase 改掉是同一个
         * 理由：检索行为不该取决于部署环境。**这也是本切法与
         * Locator#phrasePrefixTokens 唯一的有意分歧**。</p>
         */
        @Test
        void tokenizerDoesNotDependOnTheHostDefaultLocale() {
            java.util.Locale original = java.util.Locale.getDefault();
            try {
                java.util.Locale.setDefault(new java.util.Locale("tr", "TR"));
                assertEquals(Collections.singletonList("index"),
                        InfrastructureUnifiedSearchService.phrasePrefixTokens("INDEX"),
                        "土耳其语 locale 下仍必须小写成 ASCII i");
            } finally {
                java.util.Locale.setDefault(original);
            }
        }

        /** 未登记类型无中文标签 → 分组阶段已丢弃，标签查表也不抛。 */
        @Test
        void unknownTypeHasNoLabel() {
            assertNull(InfrastructureUnifiedSearchService.objectTypeLabel("SOMETHING_ELSE"));
        }
    }


    // ──── InfrastructureUnifiedSearchServiceTest ────

    /**
     * 命令面板跨对象混排的分组契约（Task 8）。
     *
     * <p>Java 8 约束：简报原测试用了 {@code List.of} / {@code List.copyOf}（Java 9），
     * 本模块 {@code <java.version>1.8</java.version>}，已改为 {@code Arrays.asList} /
     * {@code new ArrayList<>(keySet)}，断言语义逐字不变。</p>
     */
    static class InfrastructureUnifiedSearchServiceTest {

        private InfrastructureUnifiedSearchVO doc(String type, String title) {
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType(type);
            vo.setTitle(title);
            return vo;
        }

        @Test
        void groupsFollowFixedPriorityOrder() {
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                    InfrastructureUnifiedSearchService.groupByObjectType(Arrays.asList(
                            doc("PLATFORM_LINK", "行情看板"),
                            doc("RESOURCE", "行情_tick_2026"),
                            doc("CONFIG", "quote_conn.properties"),
                            doc("CONNECTION", "行情主库")));

            // 2026-11-21 波7 随迁：CONFIG 紧跟 CONNECTION（用户定位频次裁决，活桥分区）
            assertEquals(Arrays.asList("CONNECTION", "CONFIG", "RESOURCE", "PLATFORM_LINK"),
                    new ArrayList<String>(grouped.keySet()));
        }

        @Test
        void emptyGroupsAreOmittedRatherThanRenderedEmpty() {
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                    InfrastructureUnifiedSearchService.groupByObjectType(
                            Arrays.asList(doc("CONNECTION", "行情主库")));

            assertEquals(1, grouped.size());
            assertTrue(grouped.containsKey("CONNECTION"));
        }

        @Test
        void objectTypeLabelsAreChinese() {
            assertEquals("连接", InfrastructureUnifiedSearchService.objectTypeLabel("CONNECTION"));
            assertEquals("配置", InfrastructureUnifiedSearchService.objectTypeLabel("CONFIG"));
            assertEquals("资源", InfrastructureUnifiedSearchService.objectTypeLabel("RESOURCE"));
            assertEquals("平台链接", InfrastructureUnifiedSearchService.objectTypeLabel("PLATFORM_LINK"));
        }

        @Test
        void unknownObjectTypeIsDroppedRatherThanCrashing() {
            Map<String, List<InfrastructureUnifiedSearchVO>> grouped =
                    InfrastructureUnifiedSearchService.groupByObjectType(
                            Arrays.asList(doc("SOMETHING_ELSE", "?")));

            assertTrue(grouped.isEmpty());
        }

        /**
         * 每个分组内部必须保留入参顺序——排序（相关性/计数）是上游 SQL 的职责，
         * 分组只做归类。若这里改成按 title 之类重排，会静默盖掉上游的相关性排序。
         */
        @Test
        void withinAGroupInputOrderIsPreserved() {
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                    InfrastructureUnifiedSearchService.groupByObjectType(Arrays.asList(
                            doc("CONNECTION", "第一"),
                            doc("RESOURCE", "夹在中间"),
                            doc("CONNECTION", "第二")));

            List<InfrastructureUnifiedSearchVO> connections = grouped.get("CONNECTION");
            assertEquals(2, connections.size());
            assertEquals("第一", connections.get(0).getTitle());
            assertEquals("第二", connections.get(1).getTitle());
        }

        /** null 与空入参降级为空分组，不抛异常——命令面板首次打开时候选就是空的。 */
        @Test
        void nullAndEmptyInputDegradeToEmptyGroups() {
            assertTrue(InfrastructureUnifiedSearchService.groupByObjectType(null).isEmpty());
            assertTrue(InfrastructureUnifiedSearchService
                    .groupByObjectType(Collections.<InfrastructureUnifiedSearchVO>emptyList()).isEmpty());
        }

        /** objectType 为 null 的脏行同样丢弃而非抛 NPE（标签查表用 HashMap，contains(null) 不炸）。 */
        @Test
        void nullObjectTypeIsDroppedAndLabelLookupDoesNotThrow() {
            assertTrue(InfrastructureUnifiedSearchService
                    .groupByObjectType(Arrays.asList(doc(null, "无类型"))).isEmpty());
            assertNull(InfrastructureUnifiedSearchService.objectTypeLabel(null));
        }

        /**
         * 序列化守卫：本 VO 会进 HTTP 响应体，必须是标准 getter 形态。
         * 本模块有若干 Java 8 手写值对象用无 {@code get} 前缀的访问器（{@code state()}），
         * Jackson 默认不识别，会把整个对象**静默**序列化成 {@code {}} —— 不报错，前端拿空壳。
         * 故这里真调一次 ObjectMapper 断言字段可见，而不是靠肉眼看注解。
         */
        @Test
        void voSerializesFieldsRatherThanAnEmptyObject() throws Exception {
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType("CONNECTION");
            vo.setObjectKey("conn-1");
            vo.setTitle("行情主库");
            vo.setSubtitle("MySQL 8.0 · 10.20.3.11:3306/quote");
            vo.setEnvironment("prod");
            vo.setProductType("MySQL");
            vo.setHealthState("BLOCKED");

            String json = new ObjectMapper().writeValueAsString(vo);

            assertTrue(json.contains("\"objectType\":\"CONNECTION\""), "objectType 未被序列化：" + json);
            assertTrue(json.contains("\"objectKey\":\"conn-1\""), "objectKey 未被序列化：" + json);
            assertTrue(json.contains("\"title\":\"行情主库\""), "title 未被序列化：" + json);
            assertTrue(json.contains("\"subtitle\":"), "subtitle 未被序列化：" + json);
            assertTrue(json.contains("\"environment\":\"prod\""), "environment 未被序列化：" + json);
            assertTrue(json.contains("\"productType\":\"MySQL\""), "productType 未被序列化：" + json);
            assertTrue(json.contains("\"healthState\":\"BLOCKED\""), "healthState 未被序列化：" + json);
        }
    }


    // ──── InfrastructureUnifiedSearchConfigBridgeTest ────

    /**
     * CONFIG 分区活桥契约（2026-11-21 波7 K9）——统一搜索把配置**坐标**并入命令面板。
     *
     * <p>活桥不走 infra_unified_search_doc（Lead 裁决零迁移）：可见命名空间取
     * {@code listNamespaces}（可见性/分组白名单同链复用），逐 ns 下推 keyword 给数据面
     * blur 检索（contains 语义），聚合前 limit 条。这里锁四组事实：</p>
     * <ol>
     *   <li>权限下推：infra:config:view → CONFIG 进白名单（序=CONNECTION,CONFIG,PLATFORM_LINK），
     *       无该权限则活桥连数据面都不碰（fail-closed）；</li>
     *   <li>坐标形态：title=dataId、subtitle=ns/group、objectKey=ns|group|dataId（前端深链用）；</li>
     *   <li>诚实降级：单 ns 失败/可见集解析失败跳过不连坐，doc 侧分组照常；</li>
     *   <li>内容零泄露：取数原语只有 listConfigs（目录），结构性不碰 getConfig——对齐
     *       CONNECTION 分区「目录元信息可出、凭据面为零」的口径审计。</li>
     * </ol>
     */
    @ExtendWith(MockitoExtension.class)
    static class InfrastructureUnifiedSearchConfigBridgeTest {

        private static final String CONNECTION_VIEW = "infra:connection:view";
        private static final String LOCATOR_VIEW = "infra:resource-locator:view";
        private static final String CONFIG_VIEW = "infra:config:view";

        @Mock
        private InfrastructureUnifiedSearchDocMapper docMapper;
        @Mock
        private InfrastructureConfigCenterService configCenterService;

        @BeforeEach
        void defaultVisibleNamespace() {
            lenient().when(configCenterService.listNamespaces())
                    .thenReturn(Collections.singletonList(ns("ns-qa")));
        }

        private static InfraUser userWith(String... permissions) {
            return new InfraUser(1L, "tester", new HashSet<String>(Arrays.asList(permissions)));
        }

        /** 宿主会话替身：只回 currentUser（MCP 调用形态传 null，见 mcpEntry 用例）。 */
        private static InfrastructureSecurityContext sessionOf(final InfraUser user) {
            return new InfrastructureSecurityContext() {
                @Override
                public InfraUser currentUser() {
                    return user;
                }
                @Override
                public InfraUser authenticateToken(String token) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        private static InfrastructureUnifiedSearchDoc doc(String type, String key, String title) {
            InfrastructureUnifiedSearchDoc row = new InfrastructureUnifiedSearchDoc();
            row.setObjectType(type);
            row.setObjectKey(key);
            row.setTitle(title);
            return row;
        }

        private static InfrastructureConfigNamespaceVO ns(String namespaceId) {
            return InfrastructureConfigNamespaceVO.builder().namespaceId(namespaceId).build();
        }

        private static InfrastructureConfigEntryVO entry(String dataId, String group) {
            return InfrastructureConfigEntryVO.builder().dataId(dataId).group(group).build();
        }

        private static PageResult<InfrastructureConfigEntryVO> pageOf(
                InfrastructureConfigEntryVO... entries) {
            return new PageResult<InfrastructureConfigEntryVO>(
                    entries.length, Arrays.asList(entries));
        }

        private InfrastructureUnifiedSearchQueryService service(InfraUser user) {
            InfrastructureUnifiedSearchQueryService service =
                    new InfrastructureUnifiedSearchQueryService(docMapper, sessionOf(user));
            service.setConfigCenterService(configCenterService);
            return service;
        }

        // ---------------------------------------------------------------- 权限下推

        /**
         * 持 infra:config:view → CONFIG 进白名单，且**紧跟 CONNECTION**（GROUP_ORDER 裁决）。
         * MCP 面（invoker 直接调 searchableObjectTypes）与 REST 共用这份白名单，
         * 这条红即两入口的 CONFIG 放行同时失效。
         */
        @Test
        void configViewGrantsConfigInPushdownWhitelistRightAfterConnections() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            service(userWith(CONNECTION_VIEW, CONFIG_VIEW)).search("quote", 8);

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(docMapper).search(anyString(), anyList(), types.capture(), anyInt(), any(), any());
            assertEquals(Arrays.asList("CONNECTION", "CONFIG"), types.getValue(),
                    "CONFIG 必须放行且序=CONNECTION,CONFIG");
        }

        /** 只有 infra:config:view → 只下推 CONFIG，连接/平台链接两域不得因它可见。 */
        @Test
        void configViewOnlyCallerPushesConfigOnlyWithoutLeakingOtherDomains() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            service(userWith(CONFIG_VIEW)).search("quote", 8);

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(docMapper).search(anyString(), anyList(), types.capture(), anyInt(), any(), any());
            assertEquals(Collections.singletonList("CONFIG"), types.getValue());
            assertFalse(types.getValue().contains("CONNECTION"),
                    "连接属于另一权限域，不得因 config:view 可见");
            assertFalse(types.getValue().contains("PLATFORM_LINK"),
                    "平台链接属于资源定位域，不得因 config:view 可见");
        }

        /**
         * 三域俱全 → 白名单=[CONNECTION, CONFIG, PLATFORM_LINK]。2026-11-21 R166 随迁：
         * RESOURCE 已放行（V19 source_keys 行级判据），本替身未装判据链
         * （setResourceAuthzDeps 缺席）→ RESOURCE/SOURCE 从下推白名单移除（fail-closed
         * 单组降级）。判据链在场时 RESOURCE/SOURCE 保留下推的正路径由
         * UnifiedSearchResourceGateTests#resolvedAuthzKeysAreSanitizedAndPushedDownWithResourceAndSource 锁住。
         */
        @Test
        void threeDomainsProduceTheFullWhitelistInGroupOrder() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            service(userWith(CONNECTION_VIEW, CONFIG_VIEW, LOCATOR_VIEW)).search("quote", 8);

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(docMapper).search(anyString(), anyList(), types.capture(), anyInt(), any(), any());
            assertEquals(Arrays.asList("CONNECTION", "CONFIG", "PLATFORM_LINK"), types.getValue());
            assertFalse(types.getValue().contains("RESOURCE"),
                    "判据链缺席（替身未装 setResourceAuthzDeps）→ RESOURCE 按降级移除，"
                            + "非「刻意不放行」（放行判据见 searchableObjectTypes javadoc）");
        }

        /** 无 config:view → 白名单维持两域，且活桥连可见命名空间都不解析。 */
        @Test
        void withoutConfigViewTheBridgeIsNeverInvoked() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            service(userWith(CONNECTION_VIEW, LOCATOR_VIEW)).search("quote", 8);

            verify(configCenterService, never()).listNamespaces();
            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(docMapper).search(anyString(), anyList(), types.capture(), anyInt(), any(), any());
            assertEquals(Arrays.asList("CONNECTION", "PLATFORM_LINK"), types.getValue(),
                    "无 config:view 时白名单不得多出 CONFIG");
        }

        // ---------------------------------------------------------------- 活桥聚合与坐标形态

        /** 跨命名空间聚合：登记序保留，CONFIG 分组带中文标签并落在 CONNECTION 之后。 */
        @Test
        void bridgeAggregatesCoordinateVosAcrossVisibleNamespacesInOrder() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.singletonList(doc("CONNECTION", "c1", "行情主库")));
            when(configCenterService.listNamespaces())
                    .thenReturn(Arrays.asList(ns("ns-qa"), ns("ns-prd")));
            when(configCenterService.listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(
                            entry("quote-common.yaml", "DEFAULT_GROUP"),
                            entry("quote-db.properties", "public")));
            when(configCenterService.listConfigs(
                    eq("ns-prd"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(entry("quote-job.yaml", "DEFAULT_GROUP")));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(userWith(CONNECTION_VIEW, CONFIG_VIEW)).search("quote", 8);

            assertEquals(2, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals("CONFIG", groups.get(1).getObjectType());
            assertEquals("配置", groups.get(1).getLabel());
            List<InfrastructureUnifiedSearchVO> items = groups.get(1).getItems();
            assertEquals(3, items.size());
            InfrastructureUnifiedSearchVO first = items.get(0);
            assertEquals("CONFIG", first.getObjectType());
            assertEquals("quote-common.yaml", first.getTitle(), "title=dataId");
            assertEquals("ns-qa/DEFAULT_GROUP", first.getSubtitle(), "subtitle=namespaceId/group");
            assertEquals("ns-qa|DEFAULT_GROUP|quote-common.yaml", first.getObjectKey(),
                    "objectKey=ns|group|dataId（前端深链 cc-ns/cc-group/cc-kw 按此解析）");
            assertEquals("ns-prd|DEFAULT_GROUP|quote-job.yaml", items.get(2).getObjectKey(),
                    "命名空间聚合顺序=登记序");
        }

        /** limit 截断：聚合上限=收敛后的 limit，数据面页大小也用同一值（成本模型）。 */
        @Test
        void bridgeTruncatesAggregatedHitsToTheClampedLimit() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            when(configCenterService.listNamespaces())
                    .thenReturn(Collections.singletonList(ns("ns-qa")));
            when(configCenterService.listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(
                            entry("quote-1.yaml", "DEFAULT_GROUP"),
                            entry("quote-2.yaml", "DEFAULT_GROUP"),
                            entry("quote-3.yaml", "DEFAULT_GROUP"),
                            entry("quote-4.yaml", "DEFAULT_GROUP"),
                            entry("quote-5.yaml", "DEFAULT_GROUP")));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(userWith(CONFIG_VIEW)).search("quote", 3);

            assertEquals(1, groups.size());
            assertEquals(3, groups.get(0).getItems().size(), "聚合必须截断到 limit=3");
            ArgumentCaptor<Integer> pageSize = ArgumentCaptor.forClass(Integer.class);
            verify(configCenterService).listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), pageSize.capture());
            assertEquals(3, pageSize.getValue().intValue(),
                    "数据面页大小=limit（第 1 页就够装满预算，不做全量翻页）");
        }

        /** 零命中 → CONFIG 分组整体省略（命令面板不渲染空分组）。 */
        @Test
        void zeroHitsOmitTheConfigGroupEntirely() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            when(configCenterService.listNamespaces())
                    .thenReturn(Collections.singletonList(ns("ns-qa")));
            when(configCenterService.listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf());

            assertTrue(service(userWith(CONFIG_VIEW)).search("quote", 8).isEmpty());
        }

        // ---------------------------------------------------------------- 诚实降级

        /** 单命名空间失败（数据面超时）跳过不连坐：doc 侧分组与存活 ns 的命中照常返回。 */
        @Test
        void singleNamespaceFailureIsSkippedWithoutFailingTheWholeSearch() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.singletonList(doc("CONNECTION", "c1", "行情主库")));
            when(configCenterService.listNamespaces())
                    .thenReturn(Arrays.asList(ns("ns-down"), ns("ns-up")));
            when(configCenterService.listConfigs(
                    eq("ns-down"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT));
            when(configCenterService.listConfigs(
                    eq("ns-up"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(entry("quote-up.yaml", "DEFAULT_GROUP")));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(userWith(CONNECTION_VIEW, CONFIG_VIEW)).search("quote", 8);

            assertEquals(2, groups.size(), "CONFIG 组缺席一半命名空间也不能丢 doc 侧分组");
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals("CONFIG", groups.get(1).getObjectType());
            assertEquals(1, groups.get(1).getItems().size());
            assertEquals("ns-up|DEFAULT_GROUP|quote-up.yaml",
                    groups.get(1).getItems().get(0).getObjectKey());
        }

        /** 可见集解析整体失败 → CONFIG 组缺席，doc 侧照常（活桥是加分项，缺席不炸主体）。 */
        @Test
        void namespaceResolutionFailureDegradesToNoConfigGroup() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.singletonList(doc("CONNECTION", "c1", "行情主库")));
            when(configCenterService.listNamespaces())
                    .thenThrow(new RuntimeException("config plane down"));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(userWith(CONNECTION_VIEW, CONFIG_VIEW)).search("quote", 8);

            assertEquals(1, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
        }

        /** 桥未装配（config-center 关门，合法形态）→ CONFIG 组静默缺席，doc 侧无感。 */
        @Test
        void absentBridgeLeavesDocSideResultsUntouched() {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.singletonList(doc("CONNECTION", "c1", "行情主库")));
            InfrastructureUnifiedSearchQueryService bare =
                    new InfrastructureUnifiedSearchQueryService(docMapper, sessionOf(userWith(CONNECTION_VIEW, CONFIG_VIEW)));

            List<InfrastructureUnifiedSearchGroupVO> groups = bare.search("quote", 8);

            assertEquals(1, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
        }

        // ---------------------------------------------------------------- MCP 复用入口与内容零泄露

        /**
         * MCP 复用入口（子波5 K8 的调用形态）：宿主会话为 null（key 认证无会话），
         * 权限串显式传入——方法内部自行判权，不吃 securityContext。
         */
        @Test
        void mcpEntryTakesExplicitPermissionsWithoutTouchingHostSession() {
            InfrastructureUnifiedSearchQueryService mcp =
                    new InfrastructureUnifiedSearchQueryService(docMapper, sessionOf(null));
            mcp.setConfigCenterService(configCenterService);
            when(configCenterService.listNamespaces())
                    .thenReturn(Collections.singletonList(ns("ns-qa")));
            when(configCenterService.listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(entry("quote.yaml", "DEFAULT_GROUP")));

            List<InfrastructureUnifiedSearchVO> allowed = mcp.searchConfigObjects("quote",
                    new HashSet<String>(Collections.singletonList(CONFIG_VIEW)), 8);
            assertEquals(1, allowed.size());
            assertEquals("ns-qa|DEFAULT_GROUP|quote.yaml", allowed.get(0).getObjectKey());

            // key 无 config:view → fail-closed：返回空且不触数据面（listNamespaces 只被调过一次）
            List<InfrastructureUnifiedSearchVO> denied = mcp.searchConfigObjects("quote",
                    new HashSet<String>(Collections.singletonList(CONNECTION_VIEW)), 8);
            assertTrue(denied.isEmpty());
            verify(configCenterService, times(1)).listNamespaces();
        }

        /**
         * 内容零泄露（口径审计）：CONFIG 命中只有「类型+坐标三件套」四个非 null 字段，
         * 取数原语只有 listConfigs——**绝不**调 getConfig（原文/脱敏链与统一搜索无关）。
         */
        @Test
        void configHitsCarryOnlyCoordinateFieldsAndNeverTouchConfigContent() throws Exception {
            when(docMapper.search(anyString(), anyList(), anyList(), anyInt(), any(), any()))
                    .thenReturn(Collections.<InfrastructureUnifiedSearchDoc>emptyList());
            when(configCenterService.listNamespaces())
                    .thenReturn(Collections.singletonList(ns("ns-qa")));
            when(configCenterService.listConfigs(
                    eq("ns-qa"), isNull(), eq("quote"), eq(1), anyInt()))
                    .thenReturn(pageOf(entry("quote-secret.properties", "DEFAULT_GROUP")));

            List<InfrastructureUnifiedSearchGroupVO> groups =
                    service(userWith(CONFIG_VIEW)).search("quote", 8);

            assertEquals(1, groups.size());
            InfrastructureUnifiedSearchVO item = groups.get(0).getItems().get(0);
            assertEquals("CONFIG", item.getObjectType());
            assertEquals("quote-secret.properties", item.getTitle());
            assertEquals("ns-qa/DEFAULT_GROUP", item.getSubtitle());
            assertEquals("ns-qa|DEFAULT_GROUP|quote-secret.properties", item.getObjectKey());
            assertNull(item.getEnvironment(), "CONFIG 命中不带 environment——目录元信息只有坐标");
            assertNull(item.getProductType(), "CONFIG 命中不带 productType");
            assertNull(item.getHealthState(), "CONFIG 命中不带 healthState");
            // 原文读取原语一次都不出现（结构性防线：桥只调 listConfigs）
            verify(configCenterService, never())
                    .getConfig(anyString(), anyString(), anyString());
            // 序列化侧同步审计：坐标之外的任何内容面字段都不得出现在 JSON 里
            String json = new ObjectMapper().writeValueAsString(groups);
            assertFalse(json.contains("password"), "内容面串不得出参：" + json);
            assertFalse(json.contains("jdbc"), "内容面串不得出参：" + json);
        }
    }


    // ──── InfrastructureFacetValueRebuildServiceTest ────

    /**
     * facet 值域重算落库的契约。用手写 stub mapper 而非 Mockito——只需要捕获入参，
     * stub 更直白且能对写入行做逐字断言。
     */
    static class InfrastructureFacetValueRebuildServiceTest {

        private static final class StubMapper implements InfrastructureFacetValueMapper {
            String deletedVersion;
            List<InfrastructureFacetValue> inserted = new ArrayList<>();

            @Override
            public int deleteBySnapshotVersion(String snapshotVersion) {
                this.deletedVersion = snapshotVersion;
                return 0;
            }
            @Override
            public int deleteBySnapshotVersions(java.util.List<String> versions) {
                return 0;
            }

            @Override
            public int batchInsert(List<InfrastructureFacetValue> rows) {
                this.inserted.addAll(rows);
                return rows.size();
            }

            @Override
            public List<InfrastructureFacetValue> searchByLabelPrefix(
                    String snapshotVersion, String keyword, int limit) {
                throw new UnsupportedOperationException();
            }
        }

        private InfrastructureConnectionSnapshotRecord record(
                String environment, String healthState, String namespace, String recordJson) {
            InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
            row.setEnvironment(environment);
            row.setHealthState(healthState);
            row.setNamespaceName(namespace);
            row.setRecordJson(recordJson);
            return row;
        }

        private InfrastructureFacetValueRebuildService service(StubMapper mapper) {
            return new InfrastructureFacetValueRebuildService(
                    mapper, new InfrastructureConnectionSnapshotCodec(new ObjectMapper()));
        }

        private Map<String, Long> bucketOf(List<InfrastructureFacetValue> rows, String dimension) {
            Map<String, Long> bucket = new HashMap<>();
            for (InfrastructureFacetValue row : rows) {
                if (dimension.equals(row.getDimension())) {
                    bucket.put(row.getValue(), row.getCount());
                }
            }
            return bucket;
        }

        @Test
        void rebuildClearsTheSnapshotThenWritesCountedValuesWithChineseLabels() {
            StubMapper mapper = new StubMapper();
            int written = service(mapper).rebuild("v-1", Arrays.asList(
                    record("prod", "HEALTHY", "ns-a", null),
                    record("prod", "DEGRADED", "ns-a", null),
                    record("dev", "HEALTHY", "ns-b", null)));

            assertEquals("v-1", mapper.deletedVersion);
            assertEquals(written, mapper.inserted.size());

            Map<String, Long> environments = bucketOf(mapper.inserted, "environment");
            assertEquals(Long.valueOf(2L), environments.get("prod"));
            assertEquals(Long.valueOf(1L), environments.get("dev"));

            for (InfrastructureFacetValue row : mapper.inserted) {
                assertEquals("v-1", row.getSnapshotVersion());
                assertNotNull(row.getLabel(), "label 不得为 null，否则 suggest 出现空白候选项");
                if ("environment".equals(row.getDimension()) && "prod".equals(row.getValue())) {
                    assertEquals("生产", row.getLabel());
                }
                if ("healthState".equals(row.getDimension()) && "DEGRADED".equals(row.getValue())) {
                    assertEquals("有损", row.getLabel());
                }
                if ("namespace".equals(row.getDimension())) {
                    assertEquals(row.getValue(), row.getLabel(), "自由值 label 回落原值");
                }
            }
        }

        @Test
        void nonProjectedDimensionsAreLiftedFromRecordJson() {
            // architectureType / accessMode / credentialStatus 不在 snapshot_record 的
            // 独立列上，只能从 record_json 提升；漏了这三维就等于命令面板搜不到它们。
            StubMapper mapper = new StubMapper();
            String json = "{\"architectureType\":\"DATABASE\",\"accessMode\":\"READ_ONLY\","
                    + "\"permissionProofStatus\":\"VERIFIED\"}";
            service(mapper).rebuild("v-2", Arrays.asList(
                    record("prod", "HEALTHY", "ns-a", json),
                    record("prod", "HEALTHY", "ns-a", json)));

            assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "architectureType").get("DATABASE"));
            assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "accessMode").get("READ_ONLY"));
            assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "credentialStatus").get("VERIFIED"));

            for (InfrastructureFacetValue row : mapper.inserted) {
                if ("architectureType".equals(row.getDimension())) {
                    assertEquals("数据库", row.getLabel());
                }
                if ("accessMode".equals(row.getDimension())) {
                    assertEquals("只读", row.getLabel());
                }
            }
        }

        @Test
        void unparseableRecordJsonDegradesInsteadOfFailingThePublish() {
            // facet 重算挂在快照发布的同一事务里：一条坏 record_json 若抛异常，
            // 整次快照发布回滚——那是把「搜索候选项缺一项」升级成「控制台没有数据」。
            StubMapper mapper = new StubMapper();
            int written = service(mapper).rebuild("v-3", Arrays.asList(
                    record("prod", "HEALTHY", "ns-a", "{ not json"),
                    record("prod", "HEALTHY", "ns-a", "")));

            assertTrue(written > 0, "投影列维度不应受坏 record_json 影响");
            assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "environment").get("prod"));
            assertTrue(bucketOf(mapper.inserted, "architectureType").isEmpty());
        }

        @Test
        void emptySnapshotClearsTheTableAndWritesNothing() {
            StubMapper mapper = new StubMapper();
            assertEquals(0, service(mapper).rebuild("v-4", new ArrayList<InfrastructureConnectionSnapshotRecord>()));
            assertEquals("v-4", mapper.deletedVersion);
            assertTrue(mapper.inserted.isEmpty());
        }

        @Test
        void nullRecordsAreToleratedAsEmpty() {
            StubMapper mapper = new StubMapper();
            assertEquals(0, service(mapper).rebuild("v-5", null));
            assertEquals("v-5", mapper.deletedVersion);
        }

        @Test
        void everyWrittenDimensionIsOnTheWhitelist() {
            StubMapper mapper = new StubMapper();
            String json = "{\"architectureType\":\"CACHE\",\"accessMode\":\"READ_WRITE\","
                    + "\"permissionProofStatus\":\"VERIFIED\"}";
            InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a", json);
            row.setProviderType("ALIYUN");
            row.setProductType("MySQL");
            row.setCategory("DB");
            row.setParseStatus("PARSED");
            row.setConnectivityStatus("REACHABLE");
            row.setConfigGroup("DEFAULT_GROUP");
            row.setRegionId("cn-shanghai");
            row.setInstanceName("mse-prod-01");
            service(mapper).rebuild("v-6", Arrays.asList(row));

            Set<String> written = new HashSet<>();
            for (InfrastructureFacetValue value : mapper.inserted) {
                written.add(value.getDimension());
            }
            assertTrue(InfrastructureFacetValueRebuilder.DIMENSIONS.containsAll(written),
                    "写入了白名单外的维度：" + written);
            // 14 维全给了值，就该 14 维全落库——少一维就是「筛得了搜不到」的不对称。
            assertEquals(new HashSet<String>(InfrastructureFacetValueRebuilder.DIMENSIONS), written);
        }

        @Test
        void everyWrittenRowCarriesTheNormalizedLowercaseColumns() {
            // 写入侧漏填这两列 = suggest 一条也搜不到（SQL 只比这两列），且不会报任何错。
            // 这是本次「消除宿主 collation 依赖」改造里最静默的一种失效，故逐行断言。
            StubMapper mapper = new StubMapper();
            InfrastructureConnectionSnapshotRecord row = record("PROD", "HEALTHY", "NS-Alpha", null);
            row.setInstanceName("MySQL-Node-3");
            service(mapper).rebuild("v-lower", Arrays.asList(row));

            assertFalse(mapper.inserted.isEmpty(), "没有任何行落库，本断言失去意义");
            for (InfrastructureFacetValue value : mapper.inserted) {
                assertEquals(value.getLabel().toLowerCase(Locale.ROOT), value.getLabelLower(),
                        "label_lower 与 label 不同源：" + value.getDimension() + "/" + value.getValue());
                assertEquals(value.getValue().toLowerCase(Locale.ROOT), value.getValueLower(),
                        "value_lower 与 value 不同源：" + value.getDimension() + "/" + value.getValue());
            }
            // 原值必须原样保留——规范化列是<b>额外</b>的检索用列，不是替换。
            // 把 value 本身小写化会让候选项显示成「mysql-node-3」，而用户在列表里
            // 看到的是「MySQL-Node-3」，那是另一种「看到的搜不到/搜到的对不上」。
            assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "instance").get("MySQL-Node-3"));
            assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "namespace").get("NS-Alpha"));
        }

        @Test
        void regionAndInstanceComeFromTheColumnsTheFilterActuallyCompares() {
            // regions 筛 regionId、instances 筛 instanceName（见
            // DefaultInfrastructureConnectionResolver:403-404）。这里若误取 instanceId，
            // 用户搜到的实例名就筛不出任何东西。
            StubMapper mapper = new StubMapper();
            InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a", null);
            row.setRegionId("cn-shanghai");
            row.setInstanceId("i-should-not-be-indexed");
            row.setInstanceName("mse-prod-01");
            service(mapper).rebuild("v-7", Arrays.asList(row));

            assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "region").get("cn-shanghai"));
            assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "instance").get("mse-prod-01"));
            assertEquals(null, bucketOf(mapper.inserted, "instance").get("i-should-not-be-indexed"));
        }

        @Test
        void parseStatusAndCredentialStatusCarryChineseLabels() {
            // 这两维此前无标签表，label 回落原值——用户敲「配置需处理」搜不到任何东西。
            StubMapper mapper = new StubMapper();
            InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a",
                    "{\"permissionProofStatus\":\"PROVEN_OBSERVE_ONLY\"}");
            row.setParseStatus("ERROR");
            service(mapper).rebuild("v-8", Arrays.asList(row));

            for (InfrastructureFacetValue value : mapper.inserted) {
                if ("parseStatus".equals(value.getDimension())) {
                    assertEquals("配置需处理", value.getLabel());
                }
                if ("credentialStatus".equals(value.getDimension())) {
                    assertEquals("已验证只读", value.getLabel());
                }
            }
        }

        /**
         * 守住 share ≤ 1 的不变量：{@code InfrastructureSuggestVO.share} 是
         * {@code facet.count / snapshot.record_count}，只有当 tally 对每条 record
         * 的每个维度<b>最多计一次</b>时才不会溢出。这个不变量此前无任何测试守卫，
         * 而 record_count 与 facet 重算是 publish 事务内的两处独立写入——
         * 哪天 tally 改成「按值计数」（比如一条 record 的多值字段拆开计），
         * 占比横条会静默画出超过 100% 的条，且没人会立刻发现。
         *
         * <p>断言的是 tally 的语义本身而非某个具体数字：<b>同一维度下所有值的计数之和
         * 不得超过 record 总数</b>。它比「count ≤ N」更强——后者对「一条 record 在同一
         * 维度下计进两个不同值」是盲的，而那恰恰是溢出的真实成因。
         */
        @Test
        void perDimensionCountsNeverExceedRecordCountSoShareStaysWithinOne() {
            StubMapper mapper = new StubMapper();
            // 刻意让各维度取值分散：同一批 record 在 environment 上有 3 个不同值、
            // 在 namespace 上有 4 个不同值，若 tally 重复计数，和会超过 4。
            String json = "{\"architectureType\":\"DATABASE\",\"accessMode\":\"READ_ONLY\","
                    + "\"permissionProofStatus\":\"VERIFIED\"}";
            List<InfrastructureConnectionSnapshotRecord> records = Arrays.asList(
                    record("prod", "HEALTHY", "ns-a", json),
                    record("dev", "DEGRADED", "ns-b", json),
                    record("prod", "HEALTHY", "ns-c", json),
                    record("staging", "HEALTHY", "ns-d", json));
            long recordCount = records.size();
            service(mapper).rebuild("v-share", records);

            Map<String, Long> sumPerDimension = new HashMap<>();
            for (InfrastructureFacetValue row : mapper.inserted) {
                Long prior = sumPerDimension.get(row.getDimension());
                sumPerDimension.put(row.getDimension(),
                        (prior == null ? 0L : prior) + row.getCount());
                // 单行的占比也必须落在 [0, 1]——这是 UI 横条真正读的那个数。
                double share = row.share(recordCount);
                assertTrue(share >= 0.0 && share <= 1.0,
                        "share 溢出区间 [0,1]：" + row.getDimension() + "=" + row.getValue()
                                + " count=" + row.getCount() + " total=" + recordCount
                                + " share=" + share);
            }
            assertTrue(!sumPerDimension.isEmpty(), "重算未落任何行，本守卫会变成空断言");
            for (Map.Entry<String, Long> entry : sumPerDimension.entrySet()) {
                assertTrue(entry.getValue() <= recordCount,
                        "维度 " + entry.getKey() + " 的计数之和 " + entry.getValue()
                                + " 超过 record 总数 " + recordCount
                                + "——tally 对同一 record 的同一维度重复计数了，share 会 > 1");
            }
        }

        /** total 为 0 / count 为 null 的退化输入不得抛除零异常，也不得画出横条。 */
        @Test
        void shareDegradesToZeroWhenSnapshotHasNoRecordCount() {
            InfrastructureFacetValue row = new InfrastructureFacetValue();
            row.setCount(7L);
            assertEquals(0.0, row.share(0L), 0.0, "record_count 为 0 时 share 应为 0");
            assertEquals(0.0, row.share(-1L), 0.0, "record_count 为负时 share 应为 0");
            row.setCount(null);
            assertEquals(0.0, row.share(10L), 0.0, "count 为 null 时 share 应为 0");
        }
    }


    // ──── InfrastructureFacetValueRebuilderTest ────

    /**
     * facet 值域重算的纯逻辑契约。
     * 注：简报参考实现用了 {@code List.of(...)}（Java 9），本模块为 Java 8 starter，
     * 已按全局约束替换为 {@code Arrays.asList(...)}，断言语义不变。
     */
    static class InfrastructureFacetValueRebuilderTest {

        @Test
        void everyQueryDimensionHasAFacetDimension() {
            // 维度白名单必须覆盖 InfrastructureConnectionQuery 上所有可筛维度，
            // 否则命令面板会出现「这个条件筛得了但搜不到」的不对称。
            // exportFormats 是唯一的刻意例外（导出格式不是浏览属性，理由见类注释）。
            assertEquals(
                    Arrays.asList("environment", "providerType", "productType", "category",
                            "architectureType", "accessMode", "parseStatus", "connectivityStatus",
                            "credentialStatus", "healthState",
                            "region", "instance", "namespace", "group"),
                    InfrastructureFacetValueRebuilder.DIMENSIONS);
        }

        @Test
        void exportFormatsIsDeliberatelyExcluded() {
            // 守卫这个取舍本身：后人看到「15 个可筛维度只物化 14 个」时，
            // 该先撞上这条测试和它的理由，而不是顺手补齐。
            assertTrue(!InfrastructureFacetValueRebuilder.DIMENSIONS.contains("exportFormat")
                            && !InfrastructureFacetValueRebuilder.DIMENSIONS.contains("exportFormats"),
                    "导出格式是导出动作发生时的能力，不是浏览连接时的属性；"
                            + "把 ZIP/ENV 放进 suggest 候选只是噪音");
        }

        @Test
        void parseStatusLabelsMatchWhatTheListColumnAlreadyShows() {
            // 逐字对齐前端 connectionsView.ts 的 STATUS_LABELS：用户敲的是他看到的词。
            assertEquals("解析完成", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "SUCCESS"));
            assertEquals("仅元数据", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "METADATA_ONLY"));
            assertEquals("配置需处理", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "ERROR"));
            assertEquals("尚未识别", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "UNKNOWN"));
        }

        @Test
        void credentialStatusCoversEveryPermissionProofStatus() {
            // credentialStatus 的原值就是 permissionProofStatus，取值域 = PermissionProofFact
            // 的四个常量。少一个就是那个值搜不到。
            assertEquals("权限未验证",
                    InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "UNPROVEN"));
            assertEquals("已验证只读",
                    InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "PROVEN_OBSERVE_ONLY"));
            assertEquals("已验证可写",
                    InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "PROVEN_READ_WRITE"));
            assertEquals("权限无法验证",
                    InfrastructureFacetValueRebuilder.labelOf("credentialStatus", "UNVERIFIABLE"));
        }

        @Test
        void sameCodeInDifferentDimensionsGetsItsOwnLabel() {
            // UNKNOWN 在 parseStatus 与 healthState 下含义不同，标签表按维度隔离，
            // 不得互相污染。
            assertEquals("尚未识别", InfrastructureFacetValueRebuilder.labelOf("parseStatus", "UNKNOWN"));
            assertEquals("未验证", InfrastructureFacetValueRebuilder.labelOf("healthState", "UNKNOWN"));
        }

        @Test
        void regionAndInstanceAreFreeValuesThatFallBackToTheRawValue() {
            // 地域与实例名是来源侧自由值，没有可枚举的取值域——不造标签表，回落原值。
            assertEquals("cn-shanghai",
                    InfrastructureFacetValueRebuilder.labelOf("region", "cn-shanghai"));
            assertEquals("mse-prod-01",
                    InfrastructureFacetValueRebuilder.labelOf("instance", "mse-prod-01"));
        }

        @Test
        void environmentValuesCarryChineseLabels() {
            assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prod"));
            assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prd"));
            assertEquals("开发", InfrastructureFacetValueRebuilder.labelOf("environment", "dev"));
        }

        @Test
        void healthStateValuesCarryChineseLabels() {
            assertEquals("正常", InfrastructureFacetValueRebuilder.labelOf("healthState", "HEALTHY"));
            assertEquals("有损", InfrastructureFacetValueRebuilder.labelOf("healthState", "DEGRADED"));
            assertEquals("不可用", InfrastructureFacetValueRebuilder.labelOf("healthState", "BLOCKED"));
            assertEquals("未验证", InfrastructureFacetValueRebuilder.labelOf("healthState", "UNKNOWN"));
        }

        @Test
        void unlabelledValueFallsBackToRawValueRatherThanNull() {
            // 命名空间、Group 这类自由值没有标签表，label 必须回落原值，
            // 否则 suggest 会出现空白候选项。
            assertEquals("prod-ns-01", InfrastructureFacetValueRebuilder.labelOf("namespace", "prod-ns-01"));
        }

        @Test
        void facetValueCarriesShareForRelativeBarRendering() {
            InfrastructureFacetValue value = new InfrastructureFacetValue();
            value.setCount(42L);
            assertTrue(value.share(248L) > 0.16 && value.share(248L) < 0.18);
            assertEquals(0.0, value.share(0L));
        }

        @Test
        void nullDimensionOrValueDegradesInsteadOfThrowing() {
            // labelOf 在重算路径上对每条记录每个维度调用，任一 null 抛异常会让整次
            // 快照发布回滚——降级返回而非抛异常。
            assertEquals(null, InfrastructureFacetValueRebuilder.labelOf("environment", null));
            assertEquals("prod", InfrastructureFacetValueRebuilder.labelOf(null, "prod"));
            assertEquals("   ", InfrastructureFacetValueRebuilder.labelOf("environment", "   "));
        }

        @Test
        void dimensionsAreImmutableSoCallersCannotCorruptTheWhitelist() {
            List<String> dimensions = InfrastructureFacetValueRebuilder.DIMENSIONS;
            try {
                dimensions.add("bogus");
                org.junit.jupiter.api.Assertions.fail("DIMENSIONS 必须不可变");
            } catch (UnsupportedOperationException expected) {
                // 预期
            }
        }
    }


    // ──── InfrastructureResourceCatalogStatsServiceTest ────

    /**
     * Task 7：catalogStats 切投影表唯一路径（「聚合表未就绪降级物理表」分支删除，
     * 对齐 Task 6 决策）。2.0.0 性能终局（V7）：GROUPING SETS 单查询一次扫描输出
     * 全部五个统计（替代旧 5 聚合并行查询——DB 侧 worker 竞争实测 900ms）；
     * 权限为先经源注册表解析授权 source_key 数组（selectAuthorizedSourceKeys，
     * 数百行小表毫秒级）再单列 IN 下推。语义保持：物理计数 = sum(member_count)；
     * 越权修复先例——无权组/解析空集 → 零计数不触查询（fail-closed）。
     */
    @ExtendWith(MockitoExtension.class)
    static class InfrastructureResourceCatalogStatsServiceTest {

        private static final InfrastructureAccessScope VIEW =
                new InfrastructureAccessScope(true, false);
        private static final InfrastructureAccessScope NONE =
                new InfrastructureAccessScope(false, false);
        private static final Instant NOW = Instant.parse("2026-07-24T03:00:00Z");
        /** V7 授权 source_key（64 位 hex，过 LOCATOR_SOURCE_KEY 防御正则）。 */
        private static final List<String> AUTHORIZED_KEYS = Collections.singletonList(
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");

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
        @Mock
        private InfrastructureResourceLogicalGroupMapper groupMapper;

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
            // 2026-11-21 波7 K4：环境维/直方图两扩维走逻辑组表（未 stub 的既有用例
            // 拿到 null 行按契约降级 null，五维断言不受影响）
            service.setLogicalGroupMapper(groupMapper);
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
        void statsAssembleTotalsAndTypeCountsFromGroupingSetsRows() {
            stubAllowedScope();
            when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                    eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(
                            aggRow(null, null, null, 7L, 12L),
                            aggRow("TABLE", null, null, 5L, 40L),
                            aggRow("TOPIC", null, null, 2L, null)));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertEquals(7L, result.getLogicalCount());
            assertEquals(12L, result.getPhysicalCount());
            assertEquals(2, result.getTypeCounts().size());
            assertEquals("TABLE", result.getTypeCounts().get(0).getResourceType());
            assertEquals(5L, result.getTypeCounts().get(0).getLogicalCount());
            assertEquals("TOPIC", result.getTypeCounts().get(1).getResourceType());
            assertEquals(2L, result.getTypeCounts().get(1).getLogicalCount());
            // 2026-11-21 波8 B3（typeCounts 物理数）：(resource_type) 分组集的 memberSum
            // 补读——grouping sets 补集口径，memberSum null（无成员行）归 0 不造数
            assertEquals(40L, result.getTypeCounts().get(0).getPhysicalCount());
            assertEquals(0L, result.getTypeCounts().get(1).getPhysicalCount());
            // 未涉结构/产品维度：GROUPING SETS 未输出该分组行，VO 得空列表而非 null
            assertTrue(result.getStructureCounts().isEmpty());
            assertTrue(result.getProductTypeCounts().isEmpty());
            // 投影唯一路径：聚合表 catalogGroup* 与物理表降级 catalog* mapper 已随 2.0.0 退役删除
        }

        @Test
        void statsAssembleProductStructureCrossRowsForHeatmap() {
            stubAllowedScope();
            when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                    eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(
                            aggRow(null, null, null, 10L, 20L),
                            aggRow(null, "CONSISTENT", "MYSQL", 8L, null),
                            aggRow(null, "STRUCTURE_DRIFT", "MYSQL", 2L, null),
                            aggRow(null, "CONSISTENT", "KAFKA", 5L, null),
                            aggRow("TABLE", null, null, 9L, null),
                            aggRow(null, null, "MYSQL", 10L, null)));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            // 交叉行（product×structure 均非空）单独成列表：产品名升序、同产品计数降序
            assertEquals(3, result.getProductStructureCounts().size());
            assertEquals("KAFKA", result.getProductStructureCounts().get(0).getProductType());
            assertEquals("MYSQL", result.getProductStructureCounts().get(1).getProductType());
            assertEquals("CONSISTENT", result.getProductStructureCounts().get(1).getStructureStatus());
            assertEquals(8L, result.getProductStructureCounts().get(1).getLogicalCount());
            assertEquals("STRUCTURE_DRIFT", result.getProductStructureCounts().get(2).getStructureStatus());
            // 交叉行不得被误归单维行（判定顺序在单维之前）
            assertEquals(1, result.getProductTypeCounts().size());
            assertEquals(10L, result.getProductTypeCounts().get(0).getLogicalCount());
            assertEquals(1, result.getTypeCounts().size());
        }

        @Test
        void statsTypeCountsAreReturnedAsImmutableList() {
            stubAllowedScope();
            when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                    eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(
                            aggRow(null, null, null, 1L, 1L),
                            aggRow("TABLE", null, null, 1L, null)));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertThrows(UnsupportedOperationException.class,
                    () -> result.getTypeCounts().add(typeCount("TOPIC", 1L)));
        }

        @Test
        void statsResolvesAuthorizedSourceKeysAndPushesThemIntoAggregateQuery() {
            // 权限下推（V7 终局）：allowed 下推源注册表解析（selectAuthorizedSourceKeys），
            // 解析出的 source_key 数组下推 GROUPING SETS 单查询（EXISTS 半连接）
            List<InfrastructureAllowedLocation> allowed = stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 1L, 2L)));

            service.catalogStats(VIEW);

            verify(catalogMapper).selectAuthorizedSourceKeys(
                    eq(InfrastructureCatalogOrigin.REAL), eq(allowed));
            verify(docMapper).statsAggregate(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
        }

        @Test
        void emptyAllowedScopeYieldsZeroStatsWithoutProjectionQueries() {
            when(policy.allowedCatalogScope(eq(VIEW),
                    eq(InfrastructureCatalogAction.SEARCH), anySet()))
                    .thenReturn(Collections.emptyList());

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertEquals(0L, result.getLogicalCount());
            assertEquals(0L, result.getPhysicalCount());
            assertTrue(result.getTypeCounts().isEmpty());
            assertTrue(result.getStructureCounts().isEmpty());
            assertTrue(result.getProductTypeCounts().isEmpty());
            verify(catalogMapper, never()).selectAuthorizedSourceKeys(any(), any());
            verify(docMapper, never()).statsAggregate(any(), any());
        }

        @Test
        void nullRowsFromMapperIsRejectedAsInternalError() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList())).thenReturn(null);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.catalogStats(VIEW));
            assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
        }

        @Test
        void nullLogicalCountRowIsRejectedAsInternalError() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(
                            aggRow(null, null, null, null, null)));

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> service.catalogStats(VIEW));
            assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
        }

        @Test
        void viewlessScopeIsRejectedBeforeQueryingMapper() {
            assertThrows(InfrastructureCatalogException.class,
                    () -> service.catalogStats(NONE));

            verifyNoInteractions(catalogMapper, docMapper);
            verifyNoInteractions(policy);
        }

        @Test
        void nullScopeIsRejectedBeforeQueryingMapper() {
            assertThrows(InfrastructureCatalogException.class,
                    () -> service.catalogStats(null));

            verifyNoInteractions(catalogMapper, docMapper);
            verifyNoInteractions(policy);
        }

        /** 2026-11-21 波7 K4：环境维扩维——count=含该环境的逻辑组数，走逻辑组表。 */
        @Test
        void statsEnvironmentCountsComeFromLogicalGroupTableWithAuthzPushdown() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 3L, 9L)));
            InfrastructureFacetCountVO dev = new InfrastructureFacetCountVO();
            dev.setFacetValue("dev");
            dev.setFacetCount(2L);
            InfrastructureFacetCountVO prod = new InfrastructureFacetCountVO();
            prod.setFacetValue("prod");
            prod.setFacetCount(1L);
            when(groupMapper.selectEnvironmentGroupCounts(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(dev, prod));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertEquals(2, result.getEnvironmentCounts().size());
            assertEquals("dev", result.getEnvironmentCounts().get(0).getValue());
            assertEquals(2L, result.getEnvironmentCounts().get(0).getCount());
            assertEquals("prod", result.getEnvironmentCounts().get(1).getValue());
            assertEquals(1L, result.getEnvironmentCounts().get(1).getCount());
            // 下推断言：授权 key 数组进逻辑组表查询（EXISTS 半连接）
            verify(groupMapper).selectEnvironmentGroupCounts(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
        }

        /** 直方图扩维：桶序固定六桶（缺桶补零），mapper 行的桶序号映射到契约 label。 */
        @Test
        void statsMemberHistogramEmitsFixedSixBucketsInContractOrderWithZeroFill() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 3L, 9L)));
            InfrastructureMemberHistogramRow small = new InfrastructureMemberHistogramRow();
            small.setBucket(1);
            small.setGroupCount(10L);
            small.setMemberSum(10L);
            InfrastructureMemberHistogramRow mid = new InfrastructureMemberHistogramRow();
            mid.setBucket(3);
            mid.setGroupCount(4L);
            mid.setMemberSum(32L);
            when(groupMapper.selectMemberHistogram(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(small, mid));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertEquals(6, result.getMemberHistogram().size(), "恒输出六桶（含零桶）");
            assertEquals("1", result.getMemberHistogram().get(0).getLabel());
            assertEquals(10L, result.getMemberHistogram().get(0).getGroupCount());
            assertEquals(10L, result.getMemberHistogram().get(0).getMemberSum());
            assertEquals("2-4", result.getMemberHistogram().get(1).getLabel());
            assertEquals(0L, result.getMemberHistogram().get(1).getGroupCount());
            assertEquals("5-16", result.getMemberHistogram().get(2).getLabel());
            assertEquals(4L, result.getMemberHistogram().get(2).getGroupCount());
            assertEquals(32L, result.getMemberHistogram().get(2).getMemberSum());
            assertEquals("17-64", result.getMemberHistogram().get(3).getLabel());
            assertEquals("65-256", result.getMemberHistogram().get(4).getLabel());
            assertEquals("257+", result.getMemberHistogram().get(5).getLabel());
            assertEquals(0L, result.getMemberHistogram().get(5).getMemberSum());
            assertThrows(UnsupportedOperationException.class,
                    () -> result.getMemberHistogram().add(null));
        }

        /** 诚实降级判例：逻辑组表聚合抛异常（如 statement timeout）→ 该维 null，
         *  其余维度不受影响——不因一个维度让整条 catalog-stats 500。 */
        @Test
        void statsExtendedDimensionsDegradeToNullIndividuallyOnQueryFailure() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 3L, 9L)));
            when(groupMapper.selectEnvironmentGroupCounts(any(), anyList()))
                    .thenThrow(new RuntimeException("statement timeout"));
            when(groupMapper.selectMemberHistogram(any(), anyList()))
                    .thenThrow(new RuntimeException("statement timeout"));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertNull(result.getEnvironmentCounts(), "环境维失败必须 null（非空列表冒充）");
            assertNull(result.getMemberHistogram(), "直方图失败必须 null（非零桶冒充）");
            assertEquals(3L, result.getLogicalCount(), "既有五维不受扩维失败影响");
        }

        /** mapper 返回 null 行集合同样降级 null（内部异常形态，非 500）；
         *  空行集（Mockito 未 stub 的 List 默认值）则是合法零数据——直方图给全零六桶。 */
        @Test
        void statsExtendedDimensionsTreatNullRowsAsDegradeNotInternalError() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 1L, 1L)));
            when(groupMapper.selectEnvironmentGroupCounts(any(), anyList()))
                    .thenReturn(null);

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertNull(result.getEnvironmentCounts());
            // 未 stub 的 selectMemberHistogram 返回空行集（Mockito List 默认值）：
            // 空集=零数据（全零六桶），与 null 行集=内部异常（降级 null）语义分开
            assertEquals(6, result.getMemberHistogram().size());
            assertEquals(0L, result.getMemberHistogram().get(0).getGroupCount());
            assertEquals(0L, result.getMemberHistogram().get(5).getMemberSum());
        }

        /** 2026-11-21 波8 B3：三读扩维——providerCounts（逻辑组表 provider 维）+
         *  adoptedGroupTotal（多源组 HAVING 全量计数）+ sourceReconcile（扫描计数
         *  对账三元组，delta=服务层算）。授权下推与既有各维同源。 */
        @Test
        void statsDeliverProviderAdoptedTotalAndSourceReconcileObservability() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 3L, 9L)));
            InfrastructureFacetCountVO aliyun = new InfrastructureFacetCountVO();
            aliyun.setFacetValue("ALIYUN");
            aliyun.setFacetCount(12L);
            InfrastructureFacetCountVO nacos = new InfrastructureFacetCountVO();
            nacos.setFacetValue("NACOS");
            nacos.setFacetCount(7L);
            when(groupMapper.selectProviderGroupCounts(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(aliyun, nacos));
            when(catalogMapper.selectAdoptedGroupTotal(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(34L);
            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow consistent =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            consistent.setSourceKey(AUTHORIZED_KEYS.get(0));
            consistent.setProviderType("ALIYUN");
            consistent.setEnvironment("uat");
            consistent.setScannedCount(120L);
            consistent.setCatalogActiveCount(120L);
            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow drifted =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            drifted.setSourceKey("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
            drifted.setScannedCount(90L);
            drifted.setCatalogActiveCount(93L);
            when(scanStateMapper.selectCountReconciliation(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(consistent, drifted));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            // providerCounts：逻辑组表 GROUP BY provider_type 的直转
            assertEquals(2, result.getProviderCounts().size());
            assertEquals("ALIYUN", result.getProviderCounts().get(0).getProviderType());
            assertEquals(12L, result.getProviderCounts().get(0).getCount());
            assertEquals("NACOS", result.getProviderCounts().get(1).getProviderType());
            assertEquals(7L, result.getProviderCounts().get(1).getCount());
            // 多源组全量计数（Long：0 是结论，null 是没算出）
            assertEquals(Long.valueOf(34L), result.getAdoptedGroupTotal());
            // 对账三元组：一致源 delta=0；漂移源 delta=-3（目录比扫描多 3 行）
            assertEquals(2, result.getSourceReconcile().size());
            assertEquals(120L, result.getSourceReconcile().get(0).getScannedCount());
            assertEquals(120L, result.getSourceReconcile().get(0).getCatalogActiveCount());
            assertEquals(0L, result.getSourceReconcile().get(0).getDelta());
            assertEquals("ALIYUN", result.getSourceReconcile().get(0).getProviderType());
            assertEquals(90L, result.getSourceReconcile().get(1).getScannedCount());
            assertEquals(93L, result.getSourceReconcile().get(1).getCatalogActiveCount());
            assertEquals(-3L, result.getSourceReconcile().get(1).getDelta());
            assertEquals("MATCHED", result.getSourceReconcile().get(0).getReconcileStatus());
            assertEquals("DRIFT", result.getSourceReconcile().get(1).getReconcileStatus());
            assertEquals("ALIYUN · uat", result.getSourceReconcile().get(0).getSourceLabel());
            assertEquals("bbbbbbbb…", result.getSourceReconcile().get(1).getSourceLabel());
            // 下推断言：三读数均收到授权 source_key 数组
            verify(groupMapper).selectProviderGroupCounts(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
            verify(catalogMapper).selectAdoptedGroupTotal(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
            verify(scanStateMapper).selectCountReconciliation(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
        }

        /**
         * 2026-12-08 扫描对账假告警根治：验证四态归因（MATCHED / PARTIAL_CAPPED /
         * GRACE_RETAINED / DRIFT）及人类可读 sourceLabel（productType · environment · alias，
         * 缺失时降级 providerType · environment，全空兜底缩略 hash）。
         */
        @Test
        void statsSourceReconcileClassifiesFourStatusesAndBuildsReadableLabels() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Collections.singletonList(aggRow(null, null, null, 10L, 20L)));
            when(groupMapper.selectProviderGroupCounts(any(), anyList()))
                    .thenReturn(Collections.emptyList());
            when(catalogMapper.selectAdoptedGroupTotal(any(), anyList()))
                    .thenReturn(0L);

            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow matched =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            matched.setSourceKey("1111111111111111111111111111111111111111111111111111111111111111");
            matched.setProviderType("ALIYUN");
            matched.setEnvironment("uat");
            matched.setProductType("POLARDB_MYSQL");
            matched.setRegistrationAlias("polardb-uat-a");
            matched.setScanStatus("SUCCESS");
            matched.setScannedCount(100L);
            matched.setCatalogActiveCount(100L);
            matched.setGraceRetainedCount(0L);

            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow partialCapped =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            partialCapped.setSourceKey("2222222222222222222222222222222222222222222222222222222222222222");
            partialCapped.setProviderType("NACOS");
            partialCapped.setEnvironment("qa");
            partialCapped.setProductType("MYSQL");
            partialCapped.setScanStatus("PARTIAL");
            partialCapped.setErrorCode("SOURCE_PARTIAL");
            partialCapped.setScannedCount(500L);
            partialCapped.setCatalogActiveCount(1200L);
            partialCapped.setGraceRetainedCount(0L);

            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow graceRetained =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            graceRetained.setSourceKey("3333333333333333333333333333333333333333333333333333333333333333");
            graceRetained.setProviderType("ALIYUN");
            graceRetained.setEnvironment("prod");
            graceRetained.setProductType("ROCKETMQ");
            graceRetained.setScanStatus("SUCCESS");
            graceRetained.setScannedCount(80L);
            graceRetained.setCatalogActiveCount(85L);
            graceRetained.setGraceRetainedCount(5L);

            // 宽限期只解释了 2 行，仍有 3 行无法解释 → 必须判为 DRIFT（不掩盖真实漂移）
            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow partialGraceDrift =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            partialGraceDrift.setSourceKey("4444444444444444444444444444444444444444444444444444444444444444");
            partialGraceDrift.setProviderType("NACOS");
            partialGraceDrift.setEnvironment("dev");
            partialGraceDrift.setScanStatus("SUCCESS");
            partialGraceDrift.setScannedCount(80L);
            partialGraceDrift.setCatalogActiveCount(85L);
            partialGraceDrift.setGraceRetainedCount(2L);

            // FAILED 源存在计数差 → DRIFT，无任何注册表坐标时兜底缩略 hash
            io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow failedDrift =
                    new io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow();
            failedDrift.setSourceKey("abcdef1234567890abcdef1234567890abcdef1234567890abcdef1234567890");
            failedDrift.setScanStatus("FAILED");
            failedDrift.setErrorCode("CONNECT_TIMEOUT");
            failedDrift.setScannedCount(0L);
            failedDrift.setCatalogActiveCount(12L);
            failedDrift.setGraceRetainedCount(0L);

            when(scanStateMapper.selectCountReconciliation(
                    eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS)))
                    .thenReturn(Arrays.asList(
                            matched, partialCapped, graceRetained, partialGraceDrift, failedDrift));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);
            List<InfrastructureCatalogStatsVO.SourceReconcile> list = result.getSourceReconcile();
            assertEquals(5, list.size());

            assertEquals("MATCHED", list.get(0).getReconcileStatus());
            assertEquals("POLARDB_MYSQL · uat · polardb-uat-a", list.get(0).getSourceLabel());
            assertEquals(0L, list.get(0).getDelta());

            assertEquals("PARTIAL_CAPPED", list.get(1).getReconcileStatus());
            assertEquals("PARTIAL", list.get(1).getScanStatus());
            assertEquals("SOURCE_PARTIAL", list.get(1).getErrorCode());
            assertEquals("MYSQL · qa", list.get(1).getSourceLabel());
            assertEquals(-700L, list.get(1).getDelta());

            assertEquals("GRACE_RETAINED", list.get(2).getReconcileStatus());
            assertEquals(5L, list.get(2).getGraceRetainedCount());
            assertEquals("ROCKETMQ · prod", list.get(2).getSourceLabel());
            assertEquals(-5L, list.get(2).getDelta());

            assertEquals("DRIFT", list.get(3).getReconcileStatus());
            assertEquals("NACOS · dev", list.get(3).getSourceLabel());
            assertEquals(2L, list.get(3).getGraceRetainedCount());

            assertEquals("DRIFT", list.get(4).getReconcileStatus());
            assertEquals("FAILED", list.get(4).getScanStatus());
            assertEquals("CONNECT_TIMEOUT", list.get(4).getErrorCode());
            assertEquals("abcdef12…", list.get(4).getSourceLabel());
        }

        /** 波8 B3 三读扩维的降级判例：对账/provider/多源计数任一失败 → 该读数 null，
         *  既有五维与 typeCounts 物理数不受影响（不因观测读数让整条 stats 500）。 */
        @Test
        void statsObservabilityReadsDegradeIndividuallyOnQueryFailure() {
            stubAllowedScope();
            when(docMapper.statsAggregate(any(), anyList()))
                    .thenReturn(Arrays.asList(
                            aggRow(null, null, null, 3L, 9L),
                            aggRow("TABLE", null, null, 2L, 6L)));
            when(groupMapper.selectProviderGroupCounts(any(), anyList()))
                    .thenThrow(new RuntimeException("statement timeout"));
            when(catalogMapper.selectAdoptedGroupTotal(any(), anyList()))
                    .thenThrow(new RuntimeException("statement timeout"));
            when(scanStateMapper.selectCountReconciliation(any(), anyList()))
                    .thenThrow(new RuntimeException("statement timeout"));

            InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

            assertNull(result.getProviderCounts(), "provider 维失败必须 null");
            assertNull(result.getAdoptedGroupTotal(), "多源计数失败必须 null（非 0 冒充）");
            assertNull(result.getSourceReconcile(), "对账失败必须 null");
            assertEquals(3L, result.getLogicalCount(), "既有主干不受观测失败影响");
            assertEquals(6L, result.getTypeCounts().get(0).getPhysicalCount(),
                    "typeCounts 物理数来自 GROUPING SETS 同行，不受独立查询失败影响");
        }

        private List<InfrastructureAllowedLocation> stubAllowedScope() {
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
                    .thenReturn(AUTHORIZED_KEYS);
            return scope;
        }

        /** GROUPING SETS 扁平行（非空维度列判定分组；全 null 维度 = 总计行）。 */
        private static InfrastructureCatalogStatsAggregateVO aggRow(
                String resourceType, String structureStatus, String productType,
                Long logicalCount, Long memberSum) {
            InfrastructureCatalogStatsAggregateVO row =
                    new InfrastructureCatalogStatsAggregateVO();
            row.setResourceType(resourceType);
            row.setStructureStatus(structureStatus);
            row.setProductType(productType);
            row.setLogicalCount(logicalCount);
            row.setMemberSum(memberSum);
            return row;
        }

        private static InfrastructureCatalogStatsVO.TypeCount typeCount(
                String resourceType, long logicalCount) {
            InfrastructureCatalogStatsVO.TypeCount typeCount =
                    new InfrastructureCatalogStatsVO.TypeCount();
            typeCount.setResourceType(resourceType);
            typeCount.setLogicalCount(logicalCount);
            return typeCount;
        }
    }


    // ──── InfrastructureResourceSuggestServiceTest ────

    /**
     * Task 7：suggest 切投影表单查（search_text @@@ pdb.phrase_prefix + pdb.score 排序），
     * prefix/contains 两段 LIKE 合并退役——断言意图随链路更新：单查直出、绑定参数免
     * LIKE 转义、limit 钳制、权限下推（越权修复先例：无权组 → 空建议）、
     * 同名组去重 + 截断。2.0.0 性能终局（V7）：allowed 先经源注册表解析授权
     * source_key 数组（selectAuthorizedSourceKeys）再单列 IN 下推 EXISTS 半连接。
     */
    @ExtendWith(MockitoExtension.class)
    static class InfrastructureResourceSuggestServiceTest {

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
                    isNull(), isNull(), eq(2), any()))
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
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("send_exchange_bond_price_2021", 8, VIEW);

            verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Arrays.asList("send", "exchange", "bond", "price", "2021")),
                    isNull(), isNull(), eq(8), eq(authorizedKeys()));
        }

        @Test
        void separatorCharactersAreTokenizedNotBoundVerbatim() {
            // 旧 escapeLike 防线退役（Task 7）：参数绑定无转义面；2.0.3 起分隔符
            // （%/\/_ 等）按分词边界切掉——「10%_\x」→ token [10, x]
            stubAllowedScope();
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("10%_\\x", 4, VIEW);

            // eq() 匹配器不可与原始值混用（Mockito InvalidUseOfMatchers）；
            // V7：第 6 参为 registry 解析出的授权 source_key 数组（2026-11-22：
            // 第 3/4 参为结构化收窄过滤，无过滤时服务层归一为 null）
            verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Arrays.asList("10", "x")), isNull(), isNull(),
                    eq(4), eq(authorizedKeys()));
        }

        @Test
        void limitIsClampedBetweenOneAndTwenty() {
            stubAllowedScope();
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("orders", 0, VIEW);
            service.suggest("orders", 100, VIEW);

            ArgumentCaptor<Integer> limits = ArgumentCaptor.forClass(Integer.class);
            verify(docMapper, times(2)).suggest(
                    eq(InfrastructureCatalogOrigin.REAL), eq(Collections.singletonList("orders")),
                    isNull(), isNull(), limits.capture(), any());
            assertEquals(Arrays.asList(1, 20), limits.getAllValues());
        }

        @Test
        void suggestResolvesAuthorizedSourceKeysAndPushesThemIntoQuery() {
            // 权限下推（V7 终局）：allowed 下推源注册表解析（selectAuthorizedSourceKeys），
            // 解析出的 source_key 数组下推 BM25 单查（EXISTS 半连接，防受限用户
            // 枚举无权组名）
            List<InfrastructureAllowedLocation> allowed = stubAllowedScope();
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("orders", 8, VIEW);

            verify(catalogMapper).selectAuthorizedSourceKeys(
                    eq(InfrastructureCatalogOrigin.REAL), eq(allowed));
            verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Collections.singletonList("orders")),
                    isNull(), isNull(), eq(8), eq(authorizedKeys()));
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
            verify(docMapper, never()).suggest(any(), anyList(), any(), any(), anyInt(), any());
        }

        @Test
        void suggestReturnsEmptyWhenAuthorizedSourceKeysResolveEmpty() {
            // V7 fail-closed：registry 解析空集 = 无授权源 → 空建议，不触 BM25 查询
            // （不泄露目录规模），也不触页内后续链路
            stubAllowedScopeWithKeys(Collections.emptyList());

            List<InfrastructureResourceSuggestVO> result = service.suggest("orders", 8, VIEW);

            assertTrue(result.isEmpty());
            verify(docMapper, never()).suggest(any(), anyList(), any(), any(), anyInt(), any());
        }

        @Test
        void sameNamedProjectionDocsAreDeduplicatedAndTruncatedToLimit() {
            stubAllowedScope();
            when(docMapper.suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Collections.singletonList("orders")),
                    isNull(), isNull(), eq(3), any()))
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
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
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

        // ──── 2026-11-22 suggest 结构化收窄 ────

        @Test
        void environmentsAndProductTypesArePushedDownIntoTheSuggestQuery() {
            // 建议与列表过滤态同构：非空过滤原样下推 mapper（值域已被服务层校验收敛）
            stubAllowedScope();
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("orders", Arrays.asList("qa", "uat"),
                    Arrays.asList(InfrastructureProductType.KAFKA), 8, VIEW);

            verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Collections.singletonList("orders")),
                    eq(Arrays.asList("qa", "uat")),
                    eq(Arrays.asList(InfrastructureProductType.KAFKA)),
                    eq(8), eq(authorizedKeys()));
        }

        @Test
        void emptyFilterListsBehaveExactlyLikeAbsentFilters() {
            // 空列表 = 未传（归一 null，XML 省略过滤段）——前端「过滤态全空」时不得
            // 因此改变建议结果集（与旧签名零差异）
            stubAllowedScope();
            when(docMapper.suggest(any(), anyList(), any(), any(), anyInt(), any()))
                    .thenReturn(Collections.emptyList());

            service.suggest("orders", Collections.<String>emptyList(),
                    Collections.<InfrastructureProductType>emptyList(), 8, VIEW);

            verify(docMapper).suggest(eq(InfrastructureCatalogOrigin.REAL),
                    eq(Collections.singletonList("orders")),
                    isNull(), isNull(), eq(8), eq(authorizedKeys()));
        }

        @Test
        void invalidEnvironmentValueIsRejectedAsInvalidRequestBeforeQuerying() {
            // 与主搜 requireEnvironments 同语义：非法环境值 400，不触 BM25 查询
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> service.suggest("orders",
                            Collections.singletonList("staging"), null, 8, VIEW));
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    exception.getErrorCode());
            verify(docMapper, never()).suggest(any(), anyList(), any(), any(), anyInt(), any());
        }

        @Test
        void productionEnvironmentSuggestRequiresTheSameGateAsSearch() {
            // prod 门禁与主搜 normalizeQuery 同语义：VIEW-only + 观察模式关 → 403
            // （suggest 不做这道门 = 只读用户借建议端点探测 prod 资源名）
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> service.suggest("orders",
                            Collections.singletonList("prod"), null, 8, VIEW));
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                    exception.getErrorCode());
            verify(docMapper, never()).suggest(any(), anyList(), any(), any(), anyInt(), any());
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


    // ──── InfrastructureSuggestServiceTest ────

    static class InfrastructureSuggestServiceTest {

        private InfrastructureFacetValue facet(String dimension, String value, String label, long count) {
            InfrastructureFacetValue row = new InfrastructureFacetValue();
            row.setDimension(dimension);
            row.setValue(value);
            row.setLabel(label);
            row.setCount(count);
            return row;
        }

        @Test
        void suggestionsCarryChineseDimensionLabels() {
            List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                    Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

            assertEquals("环境", suggestions.get(0).getDimensionLabel());
            assertEquals("生产", suggestions.get(0).getLabel());
            assertEquals(42L, suggestions.get(0).getCount());
        }

        @Test
        void shareIsComputedAgainstTotalForBarRendering() {
            List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                    Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

            assertTrue(suggestions.get(0).getShare() > 0.16 && suggestions.get(0).getShare() < 0.18);
        }

        @Test
        void zeroTotalDoesNotThrow() {
            List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                    Arrays.asList(facet("environment", "prod", "生产", 0L)), 0L);

            assertEquals(0.0, suggestions.get(0).getShare());
        }

        @Test
        void blankKeywordYieldsEmptyRatherThanFullScan() {
            // 空输入时命令面板走的是「最近使用 + 常用命令」空态，不该触发 suggest 全表返回。
            assertTrue(InfrastructureSuggestService.normalizeKeyword("   ").isEmpty());
            assertEquals("生产", InfrastructureSuggestService.normalizeKeyword("  生产 "));
        }

        @Test
        void limitIsClampedToProtectThe80msBudget() {
            assertEquals(8, InfrastructureSuggestService.clampLimit(0));
            assertEquals(8, InfrastructureSuggestService.clampLimit(-1));
            assertEquals(20, InfrastructureSuggestService.clampLimit(999));
            assertEquals(5, InfrastructureSuggestService.clampLimit(5));
        }

        /**
         * 机械守卫：物化表落的 14 个维度必须全部有中文名。
         * 漏一个维度，用户看到的候选项会是「instance = xxx」这种半英文——
         * 而「敲值不敲 key」的前提正是维度名对使用者不可见。
         */
        @Test
        void everyMaterializedDimensionHasAChineseLabel() {
            List<String> missing = new ArrayList<String>();
            for (String dimension : InfrastructureFacetValueRebuilder.DIMENSIONS) {
                String label = InfrastructureSuggestService.dimensionLabel(dimension);
                if (label == null || label.equals(dimension)) {
                    missing.add(dimension);
                }
            }
            assertEquals("[]", missing.toString());
        }

        @Test
        void exactMatchOutranksAHigherCountPrefixMatch() {
            // 用户敲完整的「生产」，不该被计数更大的「生产灰度」压到后面——
            // 敲完了整个词还排第二，是最容易被感知为「搜索不准」的失效。
            List<InfrastructureFacetValue> pool = Arrays.asList(
                    facet("environment", "prod-canary", "生产灰度", 900L),
                    facet("environment", "prod", "生产", 12L));

            List<InfrastructureFacetValue> ranked =
                    InfrastructureSuggestService.rankAndTrim(pool, "生产", 8);

            assertEquals("prod", ranked.get(0).getValue());
            assertEquals("prod-canary", ranked.get(1).getValue());
        }

        @Test
        void higherCountWinsAmongEquallyExactOrEquallyPrefixedCandidates() {
            List<InfrastructureFacetValue> pool = Arrays.asList(
                    facet("environment", "prod-a", "生产A", 3L),
                    facet("environment", "prod-b", "生产B", 77L));

            List<InfrastructureFacetValue> ranked =
                    InfrastructureSuggestService.rankAndTrim(pool, "生产", 8);

            assertEquals("prod-b", ranked.get(0).getValue());
        }

        @Test
        void oneHighCardinalityDimensionCannotCrowdOutTheOthers() {
            // instance 维可能有几百个值。若不限流，敲一个常见前缀会得到 8 条实例名，
            // 用户永远看不到「这也是个环境值 / 产品值」——结构化候选的价值归零。
            List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
            for (int i = 0; i < 10; i++) {
                pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
            }
            pool.add(facet("productType", "MYSQL", "MySQL", 5L));
            pool.add(facet("category", "mysql-cluster", "MySQL 集群", 4L));
            pool.add(facet("namespace", "mysql-ns", "mysql-ns", 3L));
            pool.add(facet("group", "mysql-group", "mysql-group", 2L));
            pool.add(facet("region", "mysql-region", "mysql-region", 1L));

            List<InfrastructureFacetValue> ranked =
                    InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

            int instanceCount = 0;
            for (InfrastructureFacetValue row : ranked) {
                if ("instance".equals(row.getDimension())) {
                    instanceCount++;
                }
            }
            assertEquals(InfrastructureSuggestService.MAX_PER_DIMENSION, instanceCount,
                    "instance 维应被限流在 MAX_PER_DIMENSION 条");
            assertTrue(containsDimension(ranked, "productType"), "productType 候选被挤掉了");
            assertTrue(containsDimension(ranked, "category"), "category 候选被挤掉了");
        }

        @Test
        void overflowOfACappedDimensionLandsAfterEveryOtherDimensionHasBeenSeen() {
            // 限流是「让别的维度先露出」，不是「丢弃候选」。位次填不满时溢出候选照样上，
            // 但必须排在所有其他维度之后——否则限流形同虚设。
            List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
            for (int i = 0; i < 10; i++) {
                pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
            }
            pool.add(facet("productType", "MYSQL", "MySQL", 5L));
            pool.add(facet("category", "mysql-cluster", "MySQL 集群", 4L));

            List<InfrastructureFacetValue> ranked =
                    InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

            assertEquals(8, ranked.size());
            List<String> dimensions = new ArrayList<String>();
            for (InfrastructureFacetValue row : ranked) {
                dimensions.add(row.getDimension());
            }
            // productType 的 label「MySQL」与关键词全等 → 精确档，压过计数 1000 的实例；
            // 随后 instance 取满 3 条上限，category（前缀档、计数 4）接上，
            // 被限流挡下的实例最后补满位次。
            assertEquals(Arrays.asList(
                    "productType", "instance", "instance", "instance", "category",
                    "instance", "instance", "instance"), dimensions);
        }

        @Test
        void limitStillFillsUpWhenOnlyOneDimensionMatches() {
            // 限流不能变成「只返回 3 条」：单一维度命中时余下的位次要用同维度的剩余值填满，
            // 否则用户明明要 8 条却只拿到 3 条，看起来像结果丢了。
            List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
            for (int i = 0; i < 10; i++) {
                pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
            }

            List<InfrastructureFacetValue> ranked =
                    InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

            assertEquals(8, ranked.size());
        }

        @Test
        void rankAndTrimTolerantOfNullInput() {
            assertTrue(InfrastructureSuggestService.rankAndTrim(null, "x", 8).isEmpty());
            assertTrue(InfrastructureSuggestService.rankAndTrim(
                    Arrays.asList(facet("environment", "prod", "生产", 1L)), null, 8).size() == 1);
        }

        @Test
        void fetchSizeOverfetchesSoJavaSideRerankingHasSomethingToRerank() {
            // DB 侧只按 count 排序并 LIMIT，Java 侧才做精确优先与分维限流——
            // 因此必须多取一些候选，否则限流只能在已被截断的池子里做，等于没做。
            assertTrue(InfrastructureSuggestService.fetchSize(8) > 8);
            assertTrue(InfrastructureSuggestService.fetchSize(999)
                    <= InfrastructureSuggestService.MAX_FETCH_SIZE);
        }

        /**
         * 序列化守卫：本 VO 直接进 HTTP 响应体。本模块此前为 Java 8 手写的值对象用的是
         * 无 get 前缀访问器，那种写法会被 Jackson 静默序列化成 {}——不报错，前端拿空壳。
         * 这里实际序列化一次并断言六个字段逐个在场。
         */
        @Test
        void suggestVoSerializesToRealFieldsRatherThanAnEmptyObject() throws Exception {
            List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                    Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

            String json = new ObjectMapper().writeValueAsString(suggestions.get(0));

            assertFalse("{}".equals(json), "VO 被序列化成空对象：" + json);
            assertTrue(json.contains("\"dimension\":\"environment\""), json);
            assertTrue(json.contains("\"dimensionLabel\":\"环境\""), json);
            assertTrue(json.contains("\"value\":\"prod\""), json);
            assertTrue(json.contains("\"label\":\"生产\""), json);
            assertTrue(json.contains("\"count\":42"), json);
            assertTrue(json.contains("\"share\":"), json);
        }

        /**
         * LIKE 通配符转义：不是 SQL 注入（参数绑定正常），是「敲个百分号出来一堆
         * 莫名其妙的东西」——% 与 _ 未转义时会被当通配符，把整个值域捞回来。
         */
        @Test
        void likeWildcardsInUserInputAreEscapedToLiterals() {
            assertEquals("100!%", InfrastructureSuggestService.escapeLikePattern("100%"));
            assertEquals("pro!_d", InfrastructureSuggestService.escapeLikePattern("pro_d"));
            // 转义符自身必须先被转义，否则用户敲 !% 会退化成「! + 通配符」。
            assertEquals("!!!%", InfrastructureSuggestService.escapeLikePattern("!%"));
            assertEquals("!!", InfrastructureSuggestService.escapeLikePattern("!"));
            // 普通词零改动：绝大多数输入不该被这层加工影响。
            assertEquals("prod", InfrastructureSuggestService.escapeLikePattern("prod"));
            assertEquals("生产", InfrastructureSuggestService.escapeLikePattern("生产"));
            // 与 normalizeKeyword 同源：首尾空白先去掉，null 退化成空串而不是 NPE。
            assertEquals("prod", InfrastructureSuggestService.escapeLikePattern("  prod  "));
            assertEquals("", InfrastructureSuggestService.escapeLikePattern(null));
        }

        /**
         * 喂给 mapper 的模式必须是「先小写、再转义」的产物。
         *
         * <p>为什么值得一个测试：SQL 比对的是 label_lower / value_lower 两个小写规范化列
         * （这样 LIKE 的大小写语义不再取决于宿主库 collation），若模式没小写化，
         * 所有含大写字母的关键词会<b>静默零命中</b>——不报错、不降级，就是空态。
         */
        @Test
        void likePatternIsLowercasedBeforeItReachesTheNormalizedColumns() {
            assertEquals("prod", InfrastructureSuggestService.likePattern("PROD"));
            assertEquals("mysql-node-3", InfrastructureSuggestService.likePattern("MySQL-Node-3"));
            // 与 normalizeKeyword 同源：首尾空白先去掉，null 退化成空串而不是 NPE。
            assertEquals("prod", InfrastructureSuggestService.likePattern("  PrOd  "));
            assertEquals("", InfrastructureSuggestService.likePattern(null));
            // 中文无大小写形态，不该被这层加工碰到。
            assertEquals("生产", InfrastructureSuggestService.likePattern("生产"));
            // 转义仍然生效（小写化不能把转义挤掉）。
            assertEquals("100!%", InfrastructureSuggestService.likePattern("100%"));
            assertEquals("!!", InfrastructureSuggestService.likePattern("!"));

            // 写入侧落库用的是同一个 toSearchForm——两侧共用一个函数，口径不可能分岔。
            assertEquals("mysql-node-3", InfrastructureSuggestService.toSearchForm("MySQL-Node-3"));
            assertEquals("", InfrastructureSuggestService.toSearchForm(null));
        }

        /**
         * 顺序不变量：今天「先小写再转义」与「先转义再小写」输出逐字相同——
         * 转义只插入 {@code !}，而 {@code !} / {@code %} / {@code _} 都无大小写形态，
         * 小写映射也绝不从别的字符产出它们。
         *
         * <p>这个测试锁的不是「两种写法都行」，而是<b>今天为什么可以不纠结</b>：
         * 一旦有人把转义符换成有大小写形态的字符（如 {@code 'E'}），本断言立刻红，
         * 提醒他此时顺序就有对错了（先转义再小写会把转义符自身小写掉，与 SQL 里的
         * {@code ESCAPE 'E'} 失配并静默漏命中），而生产代码选的是安全的那一序。
         */
        @Test
        void lowercaseAndEscapeCommuteToday() {
            for (String raw : new String[] {
                    "PROD", "MySQL-Node-3", "100%", "PRO_D", "!%", "生产", "Prod%_!", ""}) {
                String lowerThenEscape = InfrastructureSuggestService.likePattern(raw);
                String escapeThenLower = InfrastructureSuggestService.toSearchForm(
                        InfrastructureSuggestService.escapeLikePattern(raw));
                assertEquals(escapeThenLower, lowerThenEscape,
                        "小写与转义不再可交换，顺序此时有了对错，请复核 likePattern 的顺序理由："
                                + raw);
            }
        }

        private boolean containsDimension(List<InfrastructureFacetValue> rows, String dimension) {
            for (InfrastructureFacetValue row : rows) {
                if (dimension.equals(row.getDimension())) {
                    return true;
                }
            }
            return false;
        }
    }


    // ──── InfrastructureSuggestFacadeImplTest ────

    /**
     * suggest 编排的接线守卫。本类只盯两件在「纯函数层测试」里看不见、
     * 但一旦接错就直接影响用户所见的事：
     * <ol>
     *   <li>喂给 SQL 的关键词必须是<b>转义过</b>的 LIKE 模式（否则用户敲 % 捞回整个值域）；</li>
     *   <li>喂给 Java 侧重排的必须是<b>未转义</b>的原词（否则「100%」这类词永远进不了精确档）。</li>
     * </ol>
     * 这两件事互为反面，写在一个类里，改动其中一处时另一处会立刻红。
     */
    static class InfrastructureSuggestFacadeImplTest {

        private InfrastructureFacetValue facet(String dimension, String value, String label, long count) {
            InfrastructureFacetValue row = new InfrastructureFacetValue();
            row.setDimension(dimension);
            row.setValue(value);
            row.setLabel(label);
            row.setCount(count);
            return row;
        }

        private InfrastructureConnectionSnapshot snapshot(String version, Long recordCount) {
            InfrastructureConnectionSnapshot snapshot = new InfrastructureConnectionSnapshot();
            snapshot.setSnapshotVersion(version);
            snapshot.setRecordCount(recordCount == null ? null : recordCount.intValue());
            return snapshot;
        }

        @Test
        void keywordReachingSqlIsEscapedWhileRankingStillSeesTheRawWord() {
            InfrastructureFacetValueMapper facetMapper = mock(InfrastructureFacetValueMapper.class);
            InfrastructureConnectionSnapshotMapper snapshotMapper =
                    mock(InfrastructureConnectionSnapshotMapper.class);
            when(snapshotMapper.selectPublishedSnapshot()).thenReturn(snapshot("v-1", 100L));
            // 池子里两行：精确等于原词「100%」的那行必须排在前面。若实现把转义后的
            // 「100!%」拿去做精确比对，精确档失效，count 更大的 100%-b 会排到前面。
            when(facetMapper.searchByLabelPrefix(anyString(), anyString(), anyInt())).thenReturn(
                    Arrays.asList(
                            facet("group", "100%-b", "100%-b", 90L),
                            facet("group", "100%", "100%", 5L)));

            List<InfrastructureSuggestVO> result =
                    new InfrastructureSuggestFacadeImpl(facetMapper, snapshotMapper)
                            .suggestFacets("  100%  ", 8);

            ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
            verify(facetMapper).searchByLabelPrefix(anyString(), keyword.capture(), anyInt());
            assertEquals("100!%", keyword.getValue(),
                    "喂给 SQL 的必须是转义过的 LIKE 模式，且首尾空白已被 normalizeKeyword 去掉");

            assertEquals("100%", result.get(0).getValue(),
                    "精确命中判定必须拿未转义的原词，否则含 % 的关键词永远进不了精确档");
            assertTrue(result.get(0).getShare() <= 1.0, "share 不得超过 1");
        }

        @Test
        void noPublishedSnapshotYieldsEmptyListWithoutTouchingTheFacetTable() {
            InfrastructureFacetValueMapper facetMapper = mock(InfrastructureFacetValueMapper.class);
            InfrastructureConnectionSnapshotMapper snapshotMapper =
                    mock(InfrastructureConnectionSnapshotMapper.class);
            when(snapshotMapper.selectPublishedSnapshot()).thenReturn(null);

            assertEquals(Collections.emptyList(),
                    new InfrastructureSuggestFacadeImpl(facetMapper, snapshotMapper)
                            .suggestFacets("prod", 8));
        }
    }

}
