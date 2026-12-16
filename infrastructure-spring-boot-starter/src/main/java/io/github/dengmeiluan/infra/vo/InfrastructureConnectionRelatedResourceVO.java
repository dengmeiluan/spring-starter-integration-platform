package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.List;

/**
 * 2026-11-22 波14 P0-1 连接→资源反查精简行：按位置 source_key join 目录活跃行
 * （{@code InfrastructureResourceLocatorServiceImpl.relatedConnections} 的对称逆向，
 * 判据同为「同源坐标 join」，source_key=dataId 域）。
 *
 * <p><b>无凭据字段是契约</b>：只有键/名/类型/环境摘要与位置计数——对齐
 * {@code InfrastructureRelatedConnectionVO}（R184 红线，MCP 面序列化不构成凭据旁路）。</p>
 *
 * <p><b>语义边界（诚实声明）</b>：同源坐标反查（source_key=dataId join），非内容级
 * 引用分析——业务配置内容里引用连接坐标的深度分析不在本行语义内。</p>
 */
@Value
public class InfrastructureConnectionRelatedResourceVO {
    /** 资源唯一键（资源中心跳转锚）。 */
    String resourceKey;
    /** 逻辑资源名（目录行分片归组名；未归组=null，不造默认）。 */
    String logicalResourceName;
    /** 展示名（逻辑组代表名 COALESCE(logical_resource_name, resource_name)；无组行=null）。 */
    String displayName;
    /** 产品类型（MYSQL/REDIS/KAFKA 等）。 */
    String productType;
    /** 该资源命中位置的 environment 去重集合（保序，来源 SQL 排序）。 */
    List<String> environments;
    /** 命中位置行计数（同 resourceKey 的活跃目录行数）。 */
    int locationCount;
}
