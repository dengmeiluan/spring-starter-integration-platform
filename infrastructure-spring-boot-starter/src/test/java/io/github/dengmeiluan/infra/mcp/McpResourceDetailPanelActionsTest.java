package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.vo.NameText;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * infra_resources 资源详情面板族五 action（2026-11-21）的行为锁：REST web 层
 * table-metadata / topic-config / consumer-group-detail / index-mapping / detail-panels
 * 五个懒加载端点的 MCP 暴露。
 *
 * <p>钉住的口径：① 权限同 search/get 的 {@code infra:resource-locator:view}
 * （fail-closed，无权时 service 零调用）；② resourceKey 必填、查无此键按 -32602
 * （与 get 的「查无此键按参数问题报」同判例）；③ 服务层按资源类型的前置校验
 * （REST 400 的 INVALID_REQUEST / UNSUPPORTED_RESOURCE_TYPE）语义照搬为 -32602；
 * SCOPE_FORBIDDEN（REST 403）→ -32003；其余数据面错误（REST 503/500）→ -32603
 * 带域码名——REST 的 statusFor 对照表在 MCP 面的翻译版；④ 白名单 fail-closed
 * （table-metadata 只收 resourceKey/structureVariantId）；⑤ 新 action 一律只读
 * （不得落进 McpAdminOverview 的写动作白名单）；⑥ outputSchema 三个新变体与
 * VO 字段同集（宁粗勿假的对账半边）。
 */
class McpResourceDetailPanelActionsTest {

    private static final String VIEW = "infra:resource-locator:view";

    private final InfrastructureResourceLocatorService resources =
            mock(InfrastructureResourceLocatorService.class);
    private final McpToolInvoker invoker = new McpToolInvoker(null, null, resources);

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    // ── table-metadata（structureVariantId 必填是其独有参数面） ──

    @Test
    void catalogNotReadyBecomesActionableErrorInsteadOfGenericInternal() {
        // 2026-11-23 v3.3 真机判例：H2/空库（投影表缺失、迁移未跑）时 service 抛
        // InfrastructureCatalogException(CATALOG_NOT_READY)。修复前它落到 handler 的
        // catch(RuntimeException)，agent 只看到「服务端内部错误 + requestId」——无法判断
        // 该等还是该改参数。修复后必须是可行动文案：域名 + 「尚未就绪」+ 处置。
        when(resources.tableMetadata(eq("k1"), eq("unfingerprinted"), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.CATALOG_NOT_READY));

        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                        args("resourceKey", "k1", "structureVariantId", "unfingerprinted")));

        assertTrue(ex.getMessage().contains("CATALOG_NOT_READY"),
                "必须带域码名，agent 才能归类为「环境未就绪」而不是参数错误");
        assertTrue(ex.getMessage().contains("尚未就绪"), "必须说明是底座未就绪");
        assertFalse(ex.getMessage().contains("INTERNAL_ERROR"),
                "不得再落回无信息的 INTERNAL_ERROR 兜底");
    }

    @Test
    void tableMetadataInvokesServiceWithBothRequiredArgs() {
        InfrastructureTableMetadataVO vo = tableMetadata();
        when(resources.tableMetadata(eq("k1"), eq("abc123def456"), any(), any()))
                .thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                args("resourceKey", "k1", "structureVariantId", "abc123def456"));
        assertSame(vo, result, "返回结构对齐 REST VO（service 直通，不复制业务逻辑）");
        ArgumentCaptor<InfrastructureAccessScope> scope =
                ArgumentCaptor.forClass(InfrastructureAccessScope.class);
        verify(resources).tableMetadata(eq("k1"), eq("abc123def456"), any(), scope.capture());
        assertTrue(scope.getValue().isViewAllowed(), "viewAllowed 恒真（已前置校验权限）");
    }

    @Test
    void tableMetadataRequiresResourceKey() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                        args("structureVariantId", "abc123def456")));
        assertEquals(-32602, ex.getCode(), "resourceKey 必填");
        verify(resources, never()).tableMetadata(any(), any(), any(), any());
    }

    @Test
    void tableMetadataAllowsOmittingStructureVariantIdAndDelegatesAutoResolve() {
        InfrastructureTableMetadataVO vo = tableMetadata();
        when(resources.tableMetadata(eq("k1"), org.mockito.ArgumentMatchers.isNull(), any(), any()))
                .thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                args("resourceKey", "k1"));
        assertSame(vo, result, "省略 structureVariantId 时应透传 null 交由服务端自动解析默认结构变体");
        verify(resources).tableMetadata(eq("k1"), org.mockito.ArgumentMatchers.isNull(), any(), any());
    }

    @Test
    void tableMetadataRejectsUnknownArgument() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                        args("resourceKey", "k1", "structureVariantId", "abc123def456",
                                "keyword", "orders")));
        assertEquals(-32602, ex.getCode(), "白名单 fail-closed：search 的参数混进单查动作");
        assertTrue(ex.getMessage().contains("keyword"));
        verify(resources, never()).tableMetadata(any(), any(), any(), any());
    }

    // ── 三个定义面（topic-config / consumer-group-detail / index-mapping） ──

    @Test
    void topicConfigInvokesServiceAndReturnsDefinition() {
        InfrastructureResourceDefinitionVO vo = new InfrastructureResourceDefinitionVO("cleanup.policy=delete\nretention.ms=604800000");
        when(resources.topicConfigs(eq("k1"), any())).thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "topic-config",
                args("resourceKey", "k1"));
        assertSame(vo, result, "definitionText 原样透传（前端不解析，MCP 面同样不解析）");
        verify(resources).topicConfigs(eq("k1"), any());
    }

    @Test
    void consumerGroupDetailInvokesServiceAndReturnsDefinition() {
        InfrastructureResourceDefinitionVO vo = new InfrastructureResourceDefinitionVO("state=Stable\nlag=0");
        when(resources.consumerGroupDetails(eq("cg1"), any())).thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "consumer-group-detail",
                args("resourceKey", "cg1"));
        assertSame(vo, result);
        verify(resources).consumerGroupDetails(eq("cg1"), any());
    }

    @Test
    void indexMappingInvokesServiceAndReturnsDefinition() {
        InfrastructureResourceDefinitionVO vo = new InfrastructureResourceDefinitionVO("{\"mappings\":{\"properties\":{}}}");
        when(resources.indexMapping(eq("idx1"), any())).thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "index-mapping",
                args("resourceKey", "idx1"));
        assertSame(vo, result);
        verify(resources).indexMapping(eq("idx1"), any());
    }

    // ── detail-panels ──

    @Test
    void detailPanelsInvokesServiceAndReturnsPanel() {
        InfrastructureResourcePanelVO vo = panel();
        when(resources.detailPanels(eq("k1"), any(), any())).thenReturn(vo);
        Object result = invoker.invoke(principal(VIEW), "infra_resources", "detail-panels",
                args("resourceKey", "k1"));
        assertSame(vo, result, "面板 VO 直通（sections 结构与 REST 同源）");
        verify(resources).detailPanels(eq("k1"), any(), any());
    }

    /** 每个 action 各自的权限拒（无 RESOURCE_VIEW → -32003，service 零调用）。 */
    @Test
    void eachDetailActionRejectsWithoutResourceView() {
        McpPrincipal otherDomain = principal("infra:connection:view");
        String[] actions = {"table-metadata", "topic-config", "consumer-group-detail",
                "index-mapping", "detail-panels"};
        for (String action : actions) {
            // structureVariantId 只属于 table-metadata：给别的动作传会被未知参数拦截
            // （-32602）抢在权限校验之前，测的不是权限门。
            Map<String, Object> call = args("resourceKey", "k1");
            if ("table-metadata".equals(action)) {
                call.put("structureVariantId", "abc123def456");
            }
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(otherDomain, "infra_resources", action, call));
            assertEquals(-32003, ex.getCode(), action + " 权限 fail-closed");
        }
        verify(resources, never()).tableMetadata(any(), any(), any(), any());
        verify(resources, never()).topicConfigs(any(), any());
        verify(resources, never()).consumerGroupDetails(any(), any());
        verify(resources, never()).indexMapping(any(), any());
        verify(resources, never()).detailPanels(any(), any(), any());
    }

    /** 每个 action 各自的 resourceKey 必填（-32602，service 零调用）。 */
    @Test
    void eachDetailActionRequiresResourceKey() {
        String[] actions = {"table-metadata", "topic-config", "consumer-group-detail",
                "index-mapping", "detail-panels"};
        for (String action : actions) {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal(VIEW), "infra_resources", action, args()));
            assertEquals(-32602, ex.getCode(), action + " 的 resourceKey 必填");
            assertTrue(ex.getMessage().contains("resourceKey"));
        }
        verify(resources, never()).tableMetadata(any(), any(), any(), any());
        verify(resources, never()).topicConfigs(any(), any());
        verify(resources, never()).consumerGroupDetails(any(), any());
        verify(resources, never()).indexMapping(any(), any());
        verify(resources, never()).detailPanels(any(), any(), any());
    }

    /** 每个 action 各自的「查无此键 → -32602」（与 get 同判例，报文带回原键）。 */
    @Test
    void eachDetailActionUnknownResourceKeyIsInvalidParams() {
        when(resources.tableMetadata(any(), any(), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
        when(resources.topicConfigs(any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
        when(resources.consumerGroupDetails(any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
        when(resources.indexMapping(any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
        when(resources.detailPanels(any(), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));

        String[] actions = {"table-metadata", "topic-config", "consumer-group-detail",
                "index-mapping", "detail-panels"};
        for (String action : actions) {
            Map<String, Object> call = args("resourceKey", "nope");
            if ("table-metadata".equals(action)) {
                call.put("structureVariantId", "abc123def456");
            }
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal(VIEW), "infra_resources", action, call));
            assertEquals(-32602, ex.getCode(), action + " 查无此键按参数问题报（REST 404 → -32602）");
            assertTrue(ex.getMessage().contains("nope"), action + " 报文带回原 resourceKey");
            assertTrue(ex.getMessage().contains("infra_resources.search"),
                    action + " 报文引导先检索拿正确的 resourceKey");
        }
    }

    /**
     * 服务层按资源类型的前置校验语义照搬：REST 400（INVALID_REQUEST）→ -32602。
     * 例如对 DATABASE 资源调 topic-config（只对 TOPIC 开放）。
     */
    @Test
    void typePreconditionMapsToInvalidParamsLikeRest400() {
        when(resources.topicConfigs(any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.INVALID_REQUEST));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "topic-config",
                        args("resourceKey", "k1")));
        assertEquals(-32602, ex.getCode(), "REST 400 的类型闸照搬为参数问题");
        assertTrue(ex.getMessage().contains("TOPIC"), "报文点明各动作的开放类型，引导换对 action");
    }

    /** detail-panels 的能力缺口（产品未覆盖/scanner 未实现）也是 REST 400 → -32602。 */
    @Test
    void unsupportedTypeMapsToInvalidParams() {
        when(resources.detailPanels(any(), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "detail-panels",
                        args("resourceKey", "k1")));
        assertEquals(-32602, ex.getCode());
        assertTrue(ex.getMessage().contains("UNSUPPORTED_RESOURCE_TYPE"));
    }

    /**
     * 来源未启用（环境边界）：保留域码，但必须给出可行动路径——「在哪个实例」仍答得了、
     * 宿主侧该开哪个键。此前只有一句 The infrastructure source is disabled，agent 会
     * 把它当成 resourceKey 错/资源不存在，用户问句（表结构/索引/消费者）直接走死。
     */
    @Test
    void sourceDisabledKeepsDomainCodeAndGuidance() {
        when(resources.tableMetadata(any(), eq("unfingerprinted"), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                        args("resourceKey", "k1", "structureVariantId", "unfingerprinted")));
        assertEquals(-32603, ex.getCode(), "数据面未启用是环境边界，不是参数问题");
        assertTrue(ex.getMessage().contains("SOURCE_DISABLED"), "保留域码供日志对账");
        assertTrue(ex.getMessage().contains("locations[]"),
                "说清「在哪个实例」仍可从 get 的 locations[] 得到，别让 agent 误判资源不存在");
        assertTrue(ex.getMessage().contains("nacos-sources"),
                "给出宿主侧启用来源的具体配置键");
    }

    /** 生产位置策略门（REST 403）→ -32003：与权限拒同一档，不是参数问题。 */
    @Test
    void scopeForbiddenMapsToForbidden() {
        when(resources.indexMapping(any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "index-mapping",
                        args("resourceKey", "k1")));
        assertEquals(-32003, ex.getCode(), "REST 403 → JSON-RPC forbidden");
    }

    /** 数据面错误（REST 503/500）→ -32603 且带域码名：agent 的含义是稍后重试，不是改参数。 */
    @Test
    void dataPlaneErrorMapsToInternalWithDomainCode() {
        when(resources.tableMetadata(any(), any(), any(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT));
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "table-metadata",
                        args("resourceKey", "k1", "structureVariantId", "abc123def456")));
        assertEquals(-32603, ex.getCode());
        assertTrue(ex.getMessage().contains("SOURCE_TIMEOUT"), "域码名必须在报文里（agent 可转述）");
    }

    /** 新 action 一律只读：不得落进运营面板的写动作白名单（误标会显示不存在的写入口）。 */
    @Test
    void detailActionsAreNotWriteActions() {
        String[] actions = {"table-metadata", "topic-config", "consumer-group-detail",
                "index-mapping", "detail-panels"};
        for (String action : actions) {
            assertFalse(McpAdminOverview.isWriteAction(action),
                    action + " 是只读动作，不得被写动作白名单误标");
        }
    }

    /** 只读动作一概不收 confirm（写确认语义出现在只读调用里说明调用端拼错了动作）。 */
    @Test
    void readOnlyDetailActionsRejectConfirm() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal(VIEW), "infra_resources", "topic-config",
                        args("resourceKey", "k1", "confirm", Boolean.TRUE)));
        assertEquals(-32602, ex.getCode());
        assertTrue(ex.getMessage().contains("confirm"));
        verify(resources, never()).topicConfigs(any(), any());
    }

    // ── outputSchema 对账（三个新变体与 VO 字段同集，宁粗勿假的契约半边） ──

    @Test
    @SuppressWarnings("unchecked")
    void tableMetadataSchemaMatchesVoFieldsByReflection() {
        Map<String, Object> tableBranch = oneOfVariant(4);
        Map<String, Object> properties = (Map<String, Object>) tableBranch.get("properties");
        assertEquals(voFields(InfrastructureTableMetadataVO.class), properties.keySet(),
                "infra_resources.table-metadata：schema 字段必须与 VO 字段同集（VO 加字段两处同步）");
        Map<String, Object> columns = (Map<String, Object>) properties.get("columns");
        Map<String, Object> columnItems = (Map<String, Object>) columns.get("items");
        Map<String, Object> columnProperties = (Map<String, Object>) columnItems.get("properties");
        assertEquals(voFields(InfrastructureTableColumnVO.class), columnProperties.keySet(),
                "columns 行字段与 InfrastructureTableColumnVO 同集");
        Map<String, Object> indexes = (Map<String, Object>) properties.get("indexes");
        Map<String, Object> indexItems = (Map<String, Object>) indexes.get("items");
        Map<String, Object> indexProperties = (Map<String, Object>) indexItems.get("properties");
        assertEquals(voFields(InfrastructureTableIndexVO.class), indexProperties.keySet(),
                "indexes 行字段与 InfrastructureTableIndexVO 同集");
        Map<String, Object> ddlSections = (Map<String, Object>) properties.get("ddlSections");
        Map<String, Object> sectionItems = (Map<String, Object>) ddlSections.get("items");
        Map<String, Object> sectionProperties = (Map<String, Object>) sectionItems.get("properties");
        assertEquals(voFields(NameText.class), sectionProperties.keySet(),
                "ddlSections 行字段与 NameText 同集");
    }

    @Test
    @SuppressWarnings("unchecked")
    void definitionSchemaMatchesVoFieldsByReflection() {
        Map<String, Object> definitionBranch = oneOfVariant(5);
        Map<String, Object> properties = (Map<String, Object>) definitionBranch.get("properties");
        assertEquals(voFields(InfrastructureResourceDefinitionVO.class), properties.keySet(),
                "topic-config/consumer-group-detail/index-mapping 共用变体：字段必须与定义 VO 同集");
    }

    @Test
    @SuppressWarnings("unchecked")
    void detailPanelsSchemaMatchesVoFieldsByReflection() {
        Map<String, Object> panelBranch = oneOfVariant(6);
        Map<String, Object> properties = (Map<String, Object>) panelBranch.get("properties");
        assertEquals(voFields(InfrastructureResourcePanelVO.class), properties.keySet(),
                "infra_resources.detail-panels：schema 字段必须与面板 VO 字段同集（VO 加字段两处同步）");
        // sections 行：三型区块的字段全集（Entry/Metric 内嵌行）
        Map<String, Object> sections = (Map<String, Object>) properties.get("sections");
        Map<String, Object> sectionItems = (Map<String, Object>) sections.get("items");
        Map<String, Object> sectionProperties = (Map<String, Object>) sectionItems.get("properties");
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                        "key", "title", "type", "entries", "metrics", "columns", "rows", "note")),
                sectionProperties.keySet(), "sections 行字段与 Section VO 同集");
        Map<String, Object> entries = (Map<String, Object>) sectionProperties.get("entries");
        Map<String, Object> entryItems = (Map<String, Object>) entries.get("items");
        Map<String, Object> entryProperties = (Map<String, Object>) entryItems.get("properties");
        assertEquals(voFields(InfrastructureResourcePanelVO.Entry.class), entryProperties.keySet(),
                "entries 行字段与 Entry VO 同集");
        Map<String, Object> metrics = (Map<String, Object>) sectionProperties.get("metrics");
        Map<String, Object> metricItems = (Map<String, Object>) metrics.get("items");
        Map<String, Object> metricProperties = (Map<String, Object>) metricItems.get("properties");
        assertEquals(voFields(InfrastructureResourcePanelVO.Metric.class), metricProperties.keySet(),
                "metrics 行字段与 Metric VO 同集");
    }

    /** 新变体必须是 object 形（oneOf 下标 4/5/6，追加在既有四支之后不破坏既有钉位）。 */
    @Test
    void newVariantsAreObjectTyped() {
        McpToolRegistry registry = new McpToolRegistry();
        for (int index : new int[]{4, 5, 6}) {
            assertEquals("object", String.valueOf(oneOfVariant(index).get("type")),
                    "oneOf 变体 " + index + " 必须是 object 形（structuredContent 判例）");
        }
        assertTrue(registry.find("infra_resources").getOutputSchema().containsKey("oneOf"));
    }

    // ── 夹具 ──

    private static InfrastructureTableMetadataVO tableMetadata() {
        return new InfrastructureTableMetadataVO(
                "orders_db.orders",
                "qa",
                InfrastructureProviderType.SELF_HOSTED,
                "inst-1",
                "mysql-qa",
                "orders_db",
                java.time.Instant.parse("2026-11-21T08:00:00Z"),
                "订单主表",
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, null, null, false, null,
                        Integer.valueOf(1), false, true, "主键")),
                Collections.singletonList(new InfrastructureTableIndexVO(
                        "PRIMARY", true, true,
                        Collections.singletonList("id"), null)),
                "CREATE TABLE orders (...)",
                Collections.singletonList(new NameText("trigger_a", "CREATE TRIGGER ...")),
                false);
    }

    private static InfrastructureResourcePanelVO panel() {
        InfrastructureResourcePanelVO.Entry entry = new InfrastructureResourcePanelVO.Entry(
                "state", "Stable", null, InfrastructureResourcePanelVO.EntryState.OK);
        InfrastructureResourcePanelVO.Section section = new InfrastructureResourcePanelVO.Section(
                "basics", "基本信息", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Collections.singletonList(entry), null, null, null, null);
        return new InfrastructureResourcePanelVO("KAFKA_TOPIC", 0L, 30L,
                Collections.singletonList(section));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> oneOfVariant(int index) {
        McpToolRegistry registry = new McpToolRegistry();
        java.util.List<Map<String, Object>> variants = (java.util.List<Map<String, Object>>)
                registry.find("infra_resources").getOutputSchema().get("oneOf");
        return variants.get(index);
    }

    private static Set<String> voFields(Class<?> vo) {
        Set<String> fields = new LinkedHashSet<String>();
        for (java.lang.reflect.Field field : vo.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                fields.add(field.getName());
            }
        }
        return fields;
    }
}
