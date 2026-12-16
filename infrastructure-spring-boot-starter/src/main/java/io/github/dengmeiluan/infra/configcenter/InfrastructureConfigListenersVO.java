package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import lombok.Value;

import java.util.List;

/**
 * 服务配置中心：某份配置的当前监听者列表（2026-11-20）。
 *
 * <p><b>诚实降级契约</b>（判例逐字对齐 {@code InfrastructureConfigHistoryVO}）：数据面
 * 不支持监听者查询时服务层直接抛 {@code LISTENER_NOT_AVAILABLE}（REST → 409；MCP 包装成
 * {@code available:false} 的结构化返回）——本 VO 只在**成功路径**出现，因此
 * {@code available} 恒为 {@code true}，字段保留是为了让成功响应自证「这个数据面
 * 支持监听者查询」。
 *
 * <p>为什么这个 VO 落在 configcenter 包而不是 vo 包：监听者行直接复用数据面模型
 * {@link NacosConfigListenerItem}（字段即「数据面给什么是什么」，没有第二套投影语义），
 * 信封跟着服务走、不再往 vo 包添一个只有本功能使用的形态。
 */
@Value
public class InfrastructureConfigListenersVO {
    String namespaceId;
    String group;
    String dataId;
    /** 数据面支持监听者查询（成功路径恒 true；不可用形态见类注释）。 */
    boolean available;
    List<NacosConfigListenerItem> listeners;
}
