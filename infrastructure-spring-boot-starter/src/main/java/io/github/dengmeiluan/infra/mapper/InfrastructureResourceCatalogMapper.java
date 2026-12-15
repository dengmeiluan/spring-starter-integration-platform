package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogQuery;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface InfrastructureResourceCatalogMapper {

    int upsertBatch(@Param("records") List<InfrastructureResourceCatalog> records);

    /**
     * V7 源注册表同步写入（2.0.0 性能终局）：与 upsertBatch 同批同事务——从同一批
     * catalog 行拍平 distinct 坐标（源×resource_type 粒度）。坐标超集语义：多余
     * key 无害（检索侧 EXISTS 的 catalog.active 过滤兑底），无删除路径。
     * <p>非空契约：records 必须非空（与 upsertBatch 一致，调用侧分批保证）。</p>
     */
    int upsertSourceRegistry(@Param("records") List<InfrastructureResourceCatalog> records);

    /**
     * 授权 source_key 预解析（V7）：对源注册表（数百行）评估 TrustedLocation
     * 坐标谓词，返回命中源坐标的 source_key 集合——替代旧「对 catalog 95 万行
     * 逐行评估 location 谓词」的 EXISTS 形态（实测 600-900ms → 毫秒级解析 +
     * 143ms 半连接）。
     * <p>authzLocations 非 null 且非空（调用侧 allowed 为空时短路不触本查询）。</p>
     */
    /**
     * 2026-11-29 2.0.374：ALIYUN 通配坐标（instance-ids: []）的授权来源键。
     * 与 {@link #selectAuthorizedSourceKeys} 分 SQL：通配不限定 instance_id。
     */
    List<String> selectAuthorizedSourceKeysForWildcard(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @org.apache.ibatis.annotations.Param("authzLocations")
            java.util.List<io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation> authzLocations);

    List<String> selectAuthorizedSourceKeys(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzLocations") List<InfrastructureAllowedLocation> authzLocations);

    List<InfrastructureResourceCatalog> selectActiveBySourceKey(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey);

    /**
     * 来源声明端点（`/sources`）的数据源：一次取回授权来源在注册表里的全部行
     * （每行 = 来源 × 资源类型），供服务层聚合出标签、资源类型集合与规则。
     *
     * <p>只读、按授权集合下推；sourceKeys 由调用方保证非空（空集语义是「无来源」，
     * 不应触 SQL）。
     */
    List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> selectSourceRegistryRows(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKeys") List<String> sourceKeys);

    /** Registry coordinates whose source currently has at least one active catalog row. */
    List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow>
            selectActiveSourceRegistryRows(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 登记对账（2026-11-26，2.0.229）：退役某作用域内**本轮未发现**的孤儿注册行。
     *
     * <p>孤儿行的成因：Nacos/来源坐标变更后 source_key 变了，旧登记行没有任何删除路径，
     * `/sources` 会把它们当活源展示为永久 FAILED。删除条件三重：作用域
     * (origin, environment, provider_type, product_type) 精确匹配、update_time 早于
     * staleBefore（年龄阈值过滤瞬时发现抖动）、source_key 不在本轮发现集内。
     * 调用侧保证 discoveredKeys 非空——空发现集宁可不动（发现侧故障时 fail-safe）。</p>
     *
     * <p>只删本库登记行，不触达任何中间件；源回归后重扫 upsert 会自动重新登记。</p>
     */
    List<String> selectSourceRegistryOrphanKeys(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("environment") String environment,
            @Param("providerType") String providerType,
            @Param("productType") String productType,
            @Param("discoveredKeys") List<String> discoveredKeys,
            @Param("staleBefore") LocalDateTime staleBefore);

    /**
     * 登记对账（2026-11-26，2.0.229）第二步：按第一步给出的键删除登记行。
     *
     * <p>再次校验 {@code update_time < staleBefore}：两步之间若有并发扫描刚 upsert 了
     * 同行，刷新后的行不会被误删（select 只用于挑键，删除以年龄为最终判据）。</p>
     */
    int deleteSourceRegistryRows(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKeys") List<String> sourceKeys,
            @Param("staleBefore") LocalDateTime staleBefore);

    /** T13 reconcile 内存预算：存量比对只取关键列投影（不读 safe_attributes JSON 进堆）。 */
    List<io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalogKeyProjection>
            selectActiveKeysBySourceKey(
                    @Param("origin") InfrastructureCatalogOrigin origin,
                    @Param("sourceKey") String sourceKey);

    /**
     * 2.0.21 列表装配去重查询：DISTINCT ON (物理位置列 + 结构指纹)——同位置多连接
     * 声明只取首行；source_key IN 即权限半连接（与检索投影 EXISTS 同款，调用侧免
     * matchesAllowed 复核）。仅授权下推模式使用，legacy allowed 路径仍走全量方法。
     *
     * <p>2.0.197：catalog 重建后统计缺失期，规划器会把 300+ 个授权 source_key 当成
     * 大范围扫描入口（叠加 10 列 DISTINCT 排序），生产实测单页装配 &gt;4s、检索恒撞
     * 2s 预算。SQL 改为「子查询 OFFSET 0 先按 identity 索引取成员，外层再按
     * source_key 过滤」——语义不变、计划钉死在 identity 索引探测上。</p>
     */
    List<InfrastructureResourceCatalog> selectActivePositionsByIdentities(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("identities") List<String> identities,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /** V4：reconcile 双写按 identity 集回表取活跃成员（InfrastructureLogicalGroupMaintenanceService）。 */
    List<InfrastructureResourceCatalog> selectActiveByLogicalIdentities(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("identities") List<String> identities);

    /** V4：全量重建用 distinct identity 清单（走 idx_infra_resource_logical_identity 索引）。 */
    List<String> selectDistinctActiveIdentities(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 2026-11-28：各来源在目录里出现过的实例名（active 行，去重），一次批量。
     * 返回行键为 {@code sourceKey} / {@code instanceName}（与 SQL 列别名一致）。
     * 控制台把连接与来源对上时用它——来源注册表没有 instance_name 列，别名又对不上连接实例名。
     */
    List<java.util.Map<String, Object>> selectInstanceNamesBySourceKeys(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKeys") List<String> sourceKeys);

    int incrementMissing(@Param("origin") InfrastructureCatalogOrigin origin,
                         @Param("resourceKeys") List<String> resourceKeys,
                         @Param("updateTime") LocalDateTime updateTime);

    int resetMissing(@Param("origin") InfrastructureCatalogOrigin origin,
                     @Param("resourceKeys") List<String> resourceKeys,
                     @Param("updateTime") LocalDateTime updateTime);

    int markInactive(@Param("origin") InfrastructureCatalogOrigin origin,
                     @Param("resourceKeys") List<String> resourceKeys,
                     @Param("threshold") int threshold,
                     @Param("updateTime") LocalDateTime updateTime);

    /**
     * 2026-09-24 stale 失活批：源整体下线后无人调用 markInactive（它只对「本轮
     * 被扫描的源」生效），其目录行永久 active——按 last_seen_at 全局扫尾失活。
     * 可自愈：源回归后重扫 upsert ON CONFLICT 刷回 active=true。
     */
    int deactivateStaleRows(@Param("origin") InfrastructureCatalogOrigin origin,
                            @Param("staleBefore") LocalDateTime staleBefore,
                            @Param("updateTime") LocalDateTime updateTime);

    LocalDateTime selectLatestSeenAt(@Param("query") InfrastructureCatalogQuery query);

    InfrastructureResourceCatalog selectByResourceKey(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("resourceKey") String resourceKey);

    List<InfrastructureResourceCatalog> selectLogicalFamilyLocations(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("logicalFamilyKey") String logicalFamilyKey,
            @Param("resourceKey") String resourceKey);

    List<InfrastructureResourceCatalog> selectLogicalFamilyLocationsByEnvironments(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("logicalFamilyKey") String logicalFamilyKey,
            @Param("resourceKey") String resourceKey,
            @Param("environments") List<String> environments);

    int markOneInactive(@Param("origin") InfrastructureCatalogOrigin origin,
                        @Param("resourceKey") String resourceKey,
                        @Param("updateTime") LocalDateTime updateTime);

    int touchVerified(@Param("origin") InfrastructureCatalogOrigin origin,
                      @Param("resourceKeys") List<String> resourceKeys,
                      @Param("verifiedAt") LocalDateTime verifiedAt);

    /** 2026-09-01：reconcile 长事务豁免连接级 statement_timeout（SET LOCAL 事务内生效）。 */
    void setReconcileStatementTimeout(@Param("timeoutMs") int timeoutMs);

    /**
     * GC 治理（2026-09-14）：读某源全部在册 TABLE 的「schema/表名 → 结构指纹 sha256」。
     * 结构签名恢复时重组指纹映射，免重枚举重组资源（结构快照同轮写入，信任一致）。
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureTableFingerprintSha> selectTableFingerprintShas(
            @Param("catalogOrigin") InfrastructureCatalogOrigin catalogOrigin,
            @Param("sourceKey") String sourceKey);

    /**
     * 跨源收养 tier a（2026-09-23）：其他源（source_key 排除本源）已确认分片族的
     * 同名兄弟计数——同 catalog_origin、同 product_type、同 parent_path 下存在
     * shard_pattern &lt;&gt; 'PHYSICAL_ONLY' 且 logical_resource_name 相等的活跃 TABLE
     * 即 count &gt; 0，本源孤行可收养进该族。跨产品/跨 parent_path 不收养（保守）。
     */
    int countConfirmedShardSiblings(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey,
            @Param("productType") io.github.dengmeiluan.infra.catalog.InfrastructureProductType productType,
            @Param("parentPath") String parentPath,
            @Param("logicalName") String logicalName);

    /**
     * 跨源收养 tier b（2026-09-23）：tier a 无兄弟时，找其他源同样未确认
     * （shard_pattern='PHYSICAL_ONLY' 且 logical_resource_name = resource_name）的
     * 孤悬同伴——resource_name LIKE 前缀（调用侧已把 `_` 转义为 `\_`，SQL 带
     * ESCAPE '\'），LIMIT 50 防失控；同伴名形态是否同族由 Java 侧 classify 复核。
     */
    java.util.List<String> findIsolatedShardPeers(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey,
            @Param("productType") io.github.dengmeiluan.infra.catalog.InfrastructureProductType productType,
            @Param("parentPath") String parentPath,
            @Param("namePrefix") String namePrefix);

    /**
     * 2026-11-21 波7 K4：实例×资源类型交叉计数（热力矩阵）。catalog 事实表
     * GROUP BY instance_id, resource_type（active + origin + source_key IN 授权
     * 下推，走 idx_infra_resource_catalog_origin_source 索引前缀）；instance_id
     * 基数由源注册表规模封顶，格数天然有界，不加 LIMIT。
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO.Cell> selectInstanceTypeMatrix(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 2026-11-21 波7 K4：跨源组清单（adoption-audit 第一步）——按 logical_identity
     * 聚合、HAVING count(distinct source_key)&gt;1（走 idx_infra_resource_logical_identity
     * 索引），LEFT JOIN 逻辑组表取 displayName（无行=null）。limit 由调用侧传
     * 「上限+1」用于 truncated 判定。
     *
     * <p>2026-11-22 翻页补缺：offset 与 200 上限配合的真翻页（截断时前端按
     * nextOffset 取下一页）；排序双键（sourceCount desc + logical_identity asc）
     * 天然稳定，offset 翻页在两次请求间数据漂移时可能重/漏一行，由前端按
     * logicalKey 去重兜底（展示序归视图层）。</p>
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureAdoptionGroupRow> selectAdoptionGroups(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 2026-11-22 RocketMQ INSTANCE 面板：同实例（product_type + instance_id）名下
     * TOPIC / CONSUMER_GROUP 活跃行计数——面板专用只读聚合（零数据面端点，Milvus
     * INSTANCE「既有通道聚合」同款判例；类型集合写死在 SQL 注释）。instance_id 由
     * 落库时从 source 带入（INSTANCE 行 resourceName 即 instanceId）。
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO> selectInstanceResourceCounts(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("productType") io.github.dengmeiluan.infra.catalog.InfrastructureProductType productType,
            @Param("instanceId") String instanceId);

    /**
     * 2026-11-21 波7 K4：跨源组内单来源明细（adoption-audit 第二步）——仅对第一步
     * 给出的 identity 清单（≤上限+1 个）按 (logical_identity, source_key) 聚合，
     * IN 双列表有界。
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureAdoptionSourceRow> selectAdoptionSources(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("identities") List<String> identities);

    /**
     * 2026-11-21 波8 B3（聚合准确度观测）：未确认分片候选计数——findIsolatedShardPeers
     * 的反向统计（活跃 TABLE 孤行 + 分片后缀形态，正则近似 classifier 的上界口径，
     * 见 SQL 注释）。授权纪律同 {@link #selectInstanceTypeMatrix}。
     */
    long selectUnconfirmedShardCandidates(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 2026-11-21 波8 B3（catalog-stats 扩维）：多源组全量计数——与
     * {@link #selectAdoptionGroups} 同判据（HAVING count(distinct source_key)&gt;1）
     * 但只数总数不取明细（审计抽屉 200 组是截断视图，本计数回答截断前的全量）。
     */
    long selectAdoptedGroupTotal(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 配置→资源位置反查（2026-11-22）：按 dataId **精确匹配**反查活跃目录行——
     * 「这份配置文件被哪些资源位置引用」。只读、授权下推同
     * {@link #selectInstanceTypeMatrix}（source_key IN 半连接，authzSourceKeys
     * 非空由调用侧保证——空授权语义是空集，不触 SQL）。
     *
     * <p>namespaceId / group 可空（= 不过滤该维）；limit 由调用侧传「上限+1」
     * 用于 truncated 判定。locationHealth 不在目录行上（catalog 表无健康列），
     * 由 SQL 按行 dataId 关联 PUBLISHED 快照记录最坏态派生（LATERAL，PG 方言——
     * 底座强制 PG 判例）。
     */
    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO.Item>
            selectReferencingResources(
                    @Param("origin") InfrastructureCatalogOrigin origin,
                    @Param("namespaceId") String namespaceId,
                    @Param("group") String group,
                    @Param("dataId") String dataId,
                    @Param("authzSourceKeys") List<String> authzSourceKeys,
                    @Param("limit") int limit);

    /**
     * 启动期云多环境存量自愈（第一步）：查询 {@code provider_type IN ('ALIYUN','TENCENT')} 且
     * {@code environment='prod'} 的活跃来源去重快照（每 source_key 一行，优先 INSTANCE 行），
     * 返回键为 {@code sourceKey} / {@code instanceName} / {@code safeAttributes}。
     */
    List<java.util.Map<String, Object>> selectActiveCloudSourcesForEnvHeal(
            @Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 启动期云多环境存量自愈（第二步）：原子修正目录表中该 {@code source_key} 全部行的真实业务环境，
     * 并在 {@code safe_attributes} 中补齐/保留凭据域 {@code cloudAccountEnv}。
     */
    int updateCloudSourceEnvironment(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey,
            @Param("targetEnv") String targetEnv,
            @Param("accountEnv") String accountEnv);

    /**
     * 启动期云多环境存量自愈（第三步）：同步修正源注册表中该 {@code source_key} 的环境列，
     * 保证授权下推（{@code selectAuthorizedSourceKeysForWildcard}）与目录行完全对齐。
     */
    int updateSourceRegistryEnvironment(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey,
            @Param("targetEnv") String targetEnv);

    /**
     * 启动期云多环境存量自愈（第四步）：收集该 {@code source_key} 下所有活跃的 {@code logical_identity}，
     * 供 {@code InfrastructureLogicalGroupMaintenanceService.refreshIdentities} 原子刷新逻辑组与检索投影。
     */
    List<String> selectActiveIdentitiesBySourceKey(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKey") String sourceKey);
}
