package io.github.dengmeiluan.infra.configcenter;

import lombok.Value;

import java.util.Collections;
import java.util.List;

/**
 * 配置批量写结果（删除/发布共用）。
 *
 * <p>批量接口不做“全有或全无”：逐条独立 CAS，单条冲突/失败只标记该条，
 * 其余条目继续。调用方必须按 {@code results} 对账，不能只看 HTTP 200 就当作
 * 全部成功——这与前端「部分成功」的既有语义一致。</p>
 */
@Value
public class InfrastructureConfigBatchResult {

    int total;
    int succeeded;
    int failed;
    List<Item> results;

    public static InfrastructureConfigBatchResult of(final int total, final int succeeded,
                                                     final List<Item> results) {
        return new InfrastructureConfigBatchResult(
                total, succeeded, total - succeeded,
                results == null ? Collections.<Item>emptyList() : results);
    }

    /** 单条结果：坐标 + 成功/失败 + 短码（失败时给调用方可行动的错误分类）。 */
    @Value
    public static class Item {
        String namespaceId;
        String group;
        String dataId;
        boolean success;
        String code;
        String message;

        public static Item ok(final String namespaceId, final String group, final String dataId) {
            return new Item(namespaceId, group, dataId, true, null, null);
        }

        public static Item failed(final String namespaceId, final String group,
                                  final String dataId, final String code, final String message) {
            return new Item(namespaceId, group, dataId, false, code, message);
        }
    }
}
