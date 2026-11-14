package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命令面板跨对象混排的分组契约（Task 8）。
 *
 * <p>Java 8 约束：简报原测试用了 {@code List.of} / {@code List.copyOf}（Java 9），
 * 本模块 {@code <java.version>1.8</java.version>}，已改为 {@code Arrays.asList} /
 * {@code new ArrayList<>(keySet)}，断言语义逐字不变。</p>
 */
class InfrastructureUnifiedSearchServiceTest {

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
                        doc("CONNECTION", "行情主库")));

        assertEquals(Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK"),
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
