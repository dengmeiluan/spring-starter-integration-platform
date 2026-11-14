package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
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
class InfrastructureUnifiedSearchQueryServiceTest {

    private static final String CONNECTION_VIEW = "infra:connection:view";
    private static final String LOCATOR_VIEW = "infra:resource-locator:view";

    /** 记录 mapper 实际收到的参数——授权下推是否发生只能从这里看出来。 */
    private static final class RecordingMapper implements InfrastructureUnifiedSearchDocMapper {
        String keyword;
        List<String> prefixTokens;
        List<String> objectTypes;
        int limit = -1;
        int searchCalls;
        List<InfrastructureUnifiedSearchDoc> result = new ArrayList<InfrastructureUnifiedSearchDoc>();

        @Override
        public List<InfrastructureUnifiedSearchDoc> search(String keyword,
                List<String> prefixTokens, List<String> objectTypes, int limit) {
            this.searchCalls++;
            this.keyword = keyword;
            this.prefixTokens = prefixTokens;
            this.objectTypes = objectTypes;
            this.limit = limit;
            return result;
        }

        @Override
        public int upsertBatch(List<InfrastructureUnifiedSearchDoc> docs) {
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
        public int rebuildResourceDocs(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin) {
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
