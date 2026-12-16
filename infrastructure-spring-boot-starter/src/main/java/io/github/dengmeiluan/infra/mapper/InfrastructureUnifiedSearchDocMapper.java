package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 统一搜索文档 mapper（V11 infra_unified_search_doc）：三类对象的投影维护 + 命令面板检索。
 *
 * <p>连接维护按 identity 增量 upsert，并只删除本轮失效 identity。资源和平台链接仍
 * 使用各自的 set-based 分区重算入口，三类对象互不清空对方分区。</p>
 *
 * <p>uk 是 (object_type, object_key)，故 upsert 走 ON CONFLICT 整行重写。
 * **本表与 infra_facet_value 不同，会真的 UPDATE 单行**，而 PG 无
 * ON UPDATE CURRENT_TIMESTAMP 的列级语法，故所有写路径都**显式**推进
 * update_time（V11 文件头把这条差异写成了「维护方未落地前该差异存在」——
 * 本 mapper 就是那个维护方，此处即为落地点）。</p>
 */
public interface InfrastructureUnifiedSearchDocMapper {

    /**
     * 批量 upsert（ON CONFLICT (object_type, object_key) 整行重写）。
     * <p>非空契约：docs 必须非空——空集合会生成 VALUES 后悬空的非法 SQL，
     * 由调用侧（InfraSearchDocMaintainer）保证非空。</p>
     * <p>行数上限同连接投影：PG extended protocol Bind 消息 UInt16 上限 65535，
     * 每行 9 列参数（V19 加 source_keys 后）→ 理论上限 ≈ 7281 行；调用侧按
     * UPSERT_BATCH 分批，远在其下。</p>
     */
    int upsertBatch(@Param("docs") List<InfrastructureUnifiedSearchDoc> docs);

    /** Existing keys for a single object type, used to compute identity-level diffs. */
    List<String> findObjectKeysByType(@Param("objectType") String objectType);

    /** Delete only identities that disappeared from the current snapshot. */
    int deleteByObjectKeys(@Param("objectType") String objectType,
                           @Param("objectKeys") List<String> objectKeys);

    /** 按对象类型清分区（整段重写的前半程；与灌入同事务，消除读侧中间空窗）。 */
    int deleteByObjectType(@Param("objectType") String objectType);

    long countByObjectType(@Param("objectType") String objectType);

    /** Idempotent set-based CONFIG backfill from masked infra_config_snapshot rows. */
    int rebuildConfigDocsFromSnapshots();

    /**
     * set-based 资源投影重算：从 infra_resource_search_doc 整表推导 RESOURCE 分区。
     * 83 万行量级不进 Java（无界载入），与 V5 维护链 rebuildFromGroups 同一取舍。
     * 必须与 deleteByObjectType('RESOURCE') 同事务调用。
     */
    int rebuildResourceDocs(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 增量镜像：按 identity 子集从 infra_resource_search_doc 重算 RESOURCE 分区行
     * （2.0.218）。与 {@link #rebuildResourceDocs} 同一 SELECT 口径，只多 identity 过滤
     * 与 ON CONFLICT——资源对账每次只变一批 identity，逐批镜像不必全分区重灌。
     * 必须先有对应 search_doc 行（调用侧在事实事务提交后按同一批 identity 调用）。
     */
    int upsertResourceDocsByIdentities(@Param("origin") InfrastructureCatalogOrigin origin,
                                       @Param("identities") java.util.List<String> identities);

    /**
     * 增量删除：identity 对应的 RESOURCE 分区行（2.0.218）。与 upsert 成对使用。
     * 按 object_type + object_key 精确删——口径与 {@link #deleteByObjectType} 的
     * RESOURCE 分区一致（本分区只承载单一 origin 的资源文档）。
     */
    int deleteResourceDocsByIdentities(@Param("identities") java.util.List<String> identities);

    /**
     * set-based 平台链接投影重算：从 infra_platform_link 推导 PLATFORM_LINK 分区。
     * 只取 deleted = false —— 软删的链接必须同步从命令面板消失。
     * 必须与 deleteByObjectType('PLATFORM_LINK') 同事务调用。
     */
    int rebuildPlatformLinkDocs();

    /**
     * 维护路径超时豁免：SET LOCAL statement_timeout=120s，仅当前事务生效
     * （事务结束自动还原，检索语句仍受连接级 5s 保护——最小特权）。
     * 与 InfrastructureResourceSearchDocMapper.setMaintenanceStatementTimeout 同款理由：
     * 资源分区重算是 83 万行 × BM25 索引维护，实测会被连接级超时掐断。
     */
    void setMaintenanceStatementTimeout();

    /** BM25 third-tier recall for callers without environment or namespace filters. */
    List<InfrastructureUnifiedSearchDoc> search(@Param("keyword") String keyword,
            @Param("prefixTokens") List<String> prefixTokens,
            @Param("objectTypes") List<String> objectTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("configEnvironments") List<String> configEnvironments);

    /** Bounded exact-tier query, guarded by the same object and row-level authorization filters. */
    List<InfrastructureUnifiedSearchDoc> searchExact(@Param("keyword") String keyword,
            @Param("objectTypes") List<String> objectTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("environments") List<String> environments,
            @Param("namespaceIds") List<String> namespaceIds,
            @Param("configEnvironments") List<String> configEnvironments);

    /** Bounded literal-prefix query. keywordPrefix is escaped and includes its trailing percent. */
    List<InfrastructureUnifiedSearchDoc> searchPrefix(@Param("keywordPrefix") String keywordPrefix,
            @Param("objectTypes") List<String> objectTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("environments") List<String> environments,
            @Param("namespaceIds") List<String> namespaceIds,
            @Param("configEnvironments") List<String> configEnvironments);

    /** Scoped BM25 tier used by MCP when environment or namespace restrictions are present. */
    List<InfrastructureUnifiedSearchDoc> searchScoped(@Param("keyword") String keyword,
            @Param("prefixTokens") List<String> prefixTokens,
            @Param("objectTypes") List<String> objectTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("environments") List<String> environments,
            @Param("namespaceIds") List<String> namespaceIds,
            @Param("configEnvironments") List<String> configEnvironments);
}
