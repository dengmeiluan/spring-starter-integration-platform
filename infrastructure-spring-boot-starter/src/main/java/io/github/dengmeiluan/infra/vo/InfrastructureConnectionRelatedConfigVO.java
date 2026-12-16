package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 2026-11-22 波14 P0-2 连接→配置坐标反查行：「这条连接的定义/同源配置文件」——
 * PUBLISHED 快照记录行上的来源配置坐标（namespaceId/group/dataId 强类型列，
 * 同源坐标反查 source_key=dataId join 的连接侧投影）。
 *
 * <p><b>语义边界（诚实声明）</b>：只回答「这条连接由哪份配置文件定义」，非内容级
 * 引用分析——配置内容里引用该连接的深度分析不在本行语义内。</p>
 *
 * <p>无凭据字段：坐标与格式均为安全展示列（对齐 R184 红线）。</p>
 */
@Value
public class InfrastructureConnectionRelatedConfigVO {
    /** 命名空间 ID（配置坐标第一维）。 */
    String namespaceId;
    /** 命名空间名（随行下发的展示列，可空）。 */
    String namespaceName;
    /** 配置分组（配置坐标第二维）。 */
    String group;
    /** 配置文件 dataId（配置坐标第三维，= 同源坐标 join 的 dataId 侧）。 */
    String dataId;
    /** 配置格式（properties/yaml 等，可空）。 */
    String configFormat;
    /** 该坐标来源行的环境（多环境连接会有多行坐标）。 */
    String environment;
}
