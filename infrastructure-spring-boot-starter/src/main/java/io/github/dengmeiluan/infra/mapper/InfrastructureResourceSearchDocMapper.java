package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 资源检索投影 mapper（V5 infra_resource_search_doc）：reconcile 同事务双写 +
 * 启动对账计数/set-based 重灌 + 检索侧分页/计数/suggest（pdb.* 方言，pg-search 集成测试覆盖）。
 * origin 用 InfrastructureCatalogOrigin 枚举（包内先例，默认 EnumTypeHandler 落 name()）。
 *
 * <p>logical_identity 为 CHAR(64)（bpchar）：读回的 String 带尾随空格填充，
 * 消费侧比较需注意 bpchar 尾随空格（路由/精确匹配由 Task 5 处理）。</p>
 *
 * <p>权限下推（2.0.0 性能终局）：authzSourceKeys 为 V7 源注册表预解析的授权
 * source_key 集合（见 CatalogMapper.selectAuthorizedSourceKeys）——EXISTS 半连接
 * 以 source_key IN 数组过滤，替代旧「O(location 分支) × 95 万行行级坐标谓词」
 * 形态（实测 600-900ms → 143ms）。null=全开（省略 EXISTS）；空集合非法
 * （调用侧 allowed 为空或 keys 解析为空时短路不触本查询）。</p>
 */
public interface InfrastructureResourceSearchDocMapper {

    /**
     * 批量 upsert（ON CONFLICT (catalog_origin, logical_identity) 整行重写）。
     * <p>非空契约：docs 必须非空——空集合会生成 VALUES 后悬空的非法 SQL，
     * 由调用侧（InfraSearchDocMaintainer）保证非空。</p>
     */
    int upsertBatch(@Param("docs") List<InfrastructureResourceSearchDoc> docs);

    long countByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    int deleteByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 损坏自愈专用（2026-11-24）：TRUNCATE 让表与全部索引重绑新的物理文件，
     * 抹掉数据文件段截断/索引页损坏（PG XX000「could not open file … previous
     * segment」「assertion left == right」）。本表是派生投影，事实来源为
     * infra_resource_logical_group，清空后由 rebuildProjection 全量重灌。
     */
    @org.apache.ibatis.annotations.Update("TRUNCATE TABLE infra_resource_search_doc")
    int truncateProjection();

    /**
     * 索引型损坏就地修复（2026-11-24）：pg_search 的 BM25 索引在 INSERT 时报
     * {@code assertion left == right failed}（Rust assert_eq! 格式）而表数据可读——
     * 这是索引页损坏，REINDEX 是正确解药：重建索引、数据不动、成本远低于重灌。
     */
    @org.apache.ibatis.annotations.Update(
            "REINDEX TABLE infra_resource_search_doc")
    int reindexProjection();

    /**
     * 按 identity 清投影（reconcile 空组删除分支对齐——组没了投影必须同步没）。
     * <p>非空契约：identities 必须非空——空集合会生成 in () 的非法 SQL，
     * 由调用侧（InfraSearchDocMaintainer）过滤脏值并保证非空。</p>
     */
    int deleteByIdentities(@Param("origin") InfrastructureCatalogOrigin origin,
            @Param("identities") List<String> identities);

    /**
     * set-based 全量重灌（启动对账用）：单条 INSERT…SELECT 从 infra_resource_logical_group
     * 整表重算投影，拼接口径与 V5 存量初始化逐字一致（concat_ws/coalesce/string_to_array）。
     * 必须与 deleteByOrigin 同事务调用（InfraSearchDocMaintainer.rebuildProjection）
     * 以消除读侧中间空窗。
     */
    int rebuildFromGroups(@Param("origin") InfrastructureCatalogOrigin origin);

    /** Refresh the source-count rollup after the logical-group table is fully rebuilt. */
    int refreshSourceCountsFromGroups(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 维护路径超时豁免（2.0.0 修正）：SET LOCAL statement_timeout=120s，仅当前事务
     * 生效（事务结束自动还原，检索语句仍受连接级 5s 保护——最小特权）。必须在
     * infrastructureTransactionManager 事务内首条执行：rebuildProjection 的单条
     * set-based 重灌（58k 行 × BM25 索引维护）实测 5s+ 被连接级超时掳断。
     */
    void setMaintenanceStatementTimeout();

    /**
     * 分页检索（Task 5 起服务端分页）。whereSql/orderBySql 仅来自 SearchQueryRouter
     * 白名单产物，非用户裸输入。
     * <p>权限下推（2.0.0 重构）：authzSourceKeys 非 null 时以 source_key IN 数组
     * EXISTS 半连接在服务端过滤；null=全开。空集合非法（调用侧短路不触本查询）。</p>
     * <p>2026-11-21 波9 W-J3：locationHealthStates 为位置健康过滤（四态大写白名单
     * 产物，绑定参数无注入面）；null/空=不过滤（省略 EXISTS 段）。</p>
     */
    List<InfrastructureResourceSearchDoc> selectPage(@Param("origin") InfrastructureCatalogOrigin origin,
            @Param("whereSql") String whereSql, @Param("orderBySql") String orderBySql,
            @Param("offset") int offset, @Param("pageSize") int pageSize,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("locationHealthStates") List<String> locationHealthStates);

    /**
     * keyset 分页（2.0.13 性能优化）：display_name > :cursor 恒定 O(1)——OFFSET
     * 线性退化消除（实测 OFFSET 1980=32ms → keyset <5ms）。仅支持字典序排序
     * （默认模式）；whereSql 语义同 selectPage（Router 白名单产物）。
     * locationHealthStates 契约同 selectPage。
     */
    List<InfrastructureResourceSearchDoc> selectPageKeyset(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("whereSql") String whereSql,
            @Param("cursor") String cursor,
            @Param("pageSize") int pageSize,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("locationHealthStates") List<String> locationHealthStates);

    /** 检索计数（与 selectPage 同口径，含权限 source_key EXISTS 半连接与健康 EXISTS）。 */
    long count(@Param("origin") InfrastructureCatalogOrigin origin, @Param("whereSql") String whereSql,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("locationHealthStates") List<String> locationHealthStates);

    /**
     * suggest 单查（Task 7）：phrase_prefix BM25 相关性建议，pdb.score 排序。
     * <p>2.0.3：prefixTokens 为调用侧切好的 token 数组（phrase_prefix 数组元素
     * 是单个 token——整串含分隔符关键词不命中，见 Locator.phrasePrefixTokens）。</p>
     * <p>authzSourceKeys 同 selectPage 契约（null=全开不下推；空集合非法）。</p>
     * <p>2026-11-22 结构化收窄：environments/productTypes 为可选过滤（null/空=省略
     * 对应 WHERE 段，行为与旧签名零差异）。值域已在服务层校验收敛（环境四态白名单、
     * 产品枚举），此处 #{} 绑定无注入面。environments 为投影表 TEXT[] 数组列，过滤
     * 形态 = 主搜 SearchQueryRouter.anyEnvironments 同款（'v' = any(environments)
     * OR 语义）；productTypes 走 product_type IN。</p>
     */
    List<InfrastructureResourceSearchDoc> suggest(@Param("origin") InfrastructureCatalogOrigin origin,
            @Param("prefixTokens") List<String> prefixTokens,
            @Param("environments") List<String> environments,
            @Param("productTypes") List<InfrastructureProductType> productTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    // ===================== Task 7：stats / options facets（投影唯一路径） =====================
    // 统一口径：WHERE catalog_origin = ? AND active = true [+ 权限 source_key EXISTS
    // 半连接]，authzSourceKeys 同 selectPage 契约（null=全开；非空=服务端半连接）。

    /**
     * stats 聚合单查询（2.0.0 性能终局）：GROUPING SETS 一次扫描同时输出全部五个
     * 统计——替代旧 5 查询（并行版实测 DB 侧竞争 900ms；单查一次半连接）。
     * 行形状见 {@link InfrastructureCatalogStatsAggregateVO}（非空维度列判定分组）。
     */
    List<InfrastructureCatalogStatsAggregateVO> statsAggregate(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /** options 环境 facet：environments TEXT[] 需 unnest 展开为单环境维度计数。 */
    List<InfrastructureFacetCountVO> selectEnvironmentFacet(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    List<InfrastructureFacetCountVO> selectProductFacet(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    List<InfrastructureFacetCountVO> selectResourceTypeFacet(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /** Fast all-source adopted-group total; returns null while the projection is empty. */
    Long selectAdoptedGroupTotal(@Param("origin") InfrastructureCatalogOrigin origin);
}
