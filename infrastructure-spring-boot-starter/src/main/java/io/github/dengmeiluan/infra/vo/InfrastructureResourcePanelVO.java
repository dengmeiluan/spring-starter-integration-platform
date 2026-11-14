package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 2026-09-04 资源元信息产品化：详情面板统一载荷。
 *
 * <p>由 {@code ResourceDetailPanelProvider} 按产品构建，前端通用渲染器消费——
 * 每类资源一个 panelKind，sections 三型（kv-table / child-table / metrics），
 * 值一律服务端格式化成字符串，前端不做二次换算（与 storeSize 二进制进位先例一致：
 * 口径只允许存在一份）。ttlSeconds 供前端 TTL 自动刷新与「N 秒前」时效标注。
 */
@Value
public class InfrastructureResourcePanelVO {
    String panelKind;
    long generatedAtEpochMs;
    long ttlSeconds;
    List<Section> sections;

    public enum SectionType { KV_TABLE, CHILD_TABLE, METRICS }

    /** 状态色语义（前端映射语义色）：OK 绿 / WARN 黄 / ERROR 红 / NEUTRAL 中性。 */
    public enum EntryState { OK, WARN, ERROR, NEUTRAL }

    @Value
    public static class Section {
        String key;
        String title;
        SectionType type;
        /** KV_TABLE 专用：label/value 键值行。 */
        List<Entry> entries;
        /** METRICS 专用：指标块。 */
        List<Metric> metrics;
        /** CHILD_TABLE 专用：列名（顺序即展示顺序），行值按列名位置对齐。 */
        List<String> columns;
        /** CHILD_TABLE 专用：每行为与 columns 等长的字符串列表。 */
        List<List<String>> rows;
        /** 截断/口径说明（如「仅展示前 N 行」），可空。 */
        String note;
    }

    @Value
    public static class Entry {
        String label;
        String value;
        String hint;
        EntryState state;
    }

    @Value
    public static class Metric {
        String label;
        String value;
        String unit;
        String hint;
        EntryState state;
    }

    public InfrastructureResourcePanelVO(
            String panelKind, long generatedAtEpochMs, long ttlSeconds,
            List<Section> sections) {
        this.panelKind = panelKind;
        this.generatedAtEpochMs = generatedAtEpochMs;
        this.ttlSeconds = ttlSeconds;
        this.sections = immutableCopy(sections);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}
