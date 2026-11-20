package io.github.dengmeiluan.infra.model;

import lombok.Value;

/**
 * Nacos 配置历史的一条版本记录（列表条目，不含原文——原文按 {@code nid} 单条取）。
 *
 * <p>字段名对齐 Nacos v1 history 端点返回的真实 JSON（小驼峰）：
 * {@code id}（历史记录主键，即查询参数 {@code nid}）→ {@code nid}；
 * {@code lastModifiedTime} → {@code lastModifiedAt}（原样文本透传：可能是 ISO 字符串
 * 也可能是 epoch 毫秒，取决于数据面的序列化配置——不猜格式、不做时区换算）；
 * {@code md5} 同名。解析容错：字段缺失时对应值为 {@code null}/{@code 0}，不抛错。
 */
@Value
public class NacosConfigHistoryItem {
    long nid;
    String lastModifiedAt;
    String md5;
}
