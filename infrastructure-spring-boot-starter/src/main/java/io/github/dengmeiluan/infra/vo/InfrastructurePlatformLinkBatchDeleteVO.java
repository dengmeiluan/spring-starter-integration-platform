package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.Collections;
import java.util.List;

/** 平台链接批量删除结果：逐条对账，HTTP 200 不代表全部成功。 */
@Value
public class InfrastructurePlatformLinkBatchDeleteVO {

    int total;
    int succeeded;
    int failed;
    List<Item> results;

    public static InfrastructurePlatformLinkBatchDeleteVO of(
            final int total, final int succeeded, final List<Item> results) {
        return new InfrastructurePlatformLinkBatchDeleteVO(
                total, succeeded, total - succeeded,
                results == null ? Collections.<Item>emptyList() : results);
    }

    @Value
    public static class Item {
        Long id;
        boolean success;
        String code;

        public static Item ok(final Long id) {
            return new Item(id, true, null);
        }

        public static Item failed(final Long id, final String code) {
            return new Item(id, false, code);
        }
    }
}
