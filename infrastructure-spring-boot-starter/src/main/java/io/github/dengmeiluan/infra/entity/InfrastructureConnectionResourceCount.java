package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_connection_resource_count 行：一条连接源底下挂着多少个活跃资源（V14）。
 *
 * <p>一行 = 一个 {@code catalog_origin} × 一个 {@code connection_source_key}。
 * 支撑详情抽屉的「在资源中心查看归属资源 · 38 项」——用户在决定用不用一条连接时，
 * 「它底下挂着多少东西」是判断依据。</p>
 *
 * <p><b>为什么物化而不是开抽屉时 COUNT</b>：{@code infra_resource_catalog} 是
 * 95 万行量级，每开一次抽屉扫一次既拖慢抽屉，也违背「抽屉首屏 0 额外请求」的预算
 * ——物化后计数随连接列表接口一并返回。</p>
 *
 * <p><b>主键带 catalog_origin 是刻意的</b>：事实表按 origin（REAL / E2E）分区，
 * 唯一键 {@code (catalog_origin, resource_key)}、索引 {@code (catalog_origin, source_key)}。
 * 只按 source_key 聚合会让 E2E 夹具的资源混进生产计数，且两个 origin 的重算互相覆盖。</p>
 *
 * <p><b>本表存的是全量计数，不含资源侧行级授权裁剪</b>——
 * {@code InfrastructureResourceCatalogMapper.TrustedLocationFilter} 那套
 * 「按 allowedCatalogLocations 逐条比对坐标」的判据无法预聚合（每个用户的白名单不同）。
 * 因此这个数字对「有资源定位查看权的用户」是可给的，对只有连接查看权的用户
 * <b>不可给</b>——读侧据此 fail-closed，见
 * {@code InfrastructureConnectionResourceCountService}。</p>
 *
 * <p><b>标准 getter（Lombok {@code @Data}）是刻意的</b>：本模块有手写值对象用无
 * {@code get} 前缀访问器，那类型一旦进 HTTP 响应体会被 Jackson <b>静默序列化成
 * {@code {}}</b>——不报错，前端拿到空壳。</p>
 *
 * <p>写口：{@code InfraConnectionResourceCountMaintainer}（资源对账事务<b>提交之后</b>
 * 自起事务重算，失败降级）。读口：{@code InfrastructureConnectionResourceCountService}
 * → {@code InfrastructureConnectionServiceImpl.pageFromProjection}。</p>
 */
@Data
public class InfrastructureConnectionResourceCount {
    /** 目录来源分区，取值域见 {@code InfrastructureCatalogOrigin}（REAL / E2E）。 */
    private String catalogOrigin;
    /** 连接源坐标摘要，与 infra_resource_catalog.source_key / 快照记录的 connection_source_key 同域。 */
    private String connectionSourceKey;
    /** 该源底下 active = true 的资源条数。 */
    private Long resourceCount;
    /** PG 无 ON UPDATE 自动刷新语法，写侧每次 upsert 都显式赋值。 */
    private LocalDateTime updateTime;
}
