package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 统一搜索文档 mapper（V11 infra_unified_search_doc）：三类对象的投影维护 + 命令面板检索。
 *
 * <p>维护语义统一为「按 object_type 分区整段重写」：{@code deleteByObjectType} 后
 * 灌入该类型的当前全量。分区重写而非全表重写，是因为三类对象的刷新节奏互不相干
 * （连接跟快照发布、资源跟 reconcile、平台链接跟 CRUD），全表重写会让任意一类的
 * 刷新把另外两类打空一个窗口。</p>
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

    /** 按对象类型清分区（整段重写的前半程；与灌入同事务，消除读侧中间空窗）。 */
    int deleteByObjectType(@Param("objectType") String objectType);

    long countByObjectType(@Param("objectType") String objectType);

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

    /**
     * 命令面板检索：title 走精确档、search_text 走分词档，两档 OR 合并。
     *
     * <p>两档的分工来自 V11 的 bm25 索引声明——{@code (title::pdb.literal)} 与
     * {@code (search_text::pdb.jieba)}。title 是 literal：整串比对，敲全名直接命中；
     * search_text 是 jieba：中文切词后模糊命中。只留分词档会让「敲全名却排在
     * 一堆部分匹配后面」，只留精确档则中文完全搜不动。</p>
     *
     * <p>**检索谓词只有一个**：{@code search_text @@@ pdb.phrase_prefix(ARRAY[...])}。
     * title 不作为 OR 分支参与召回，只参与**排序**（{@code title = #{keyword}} 置顶）。
     * 理由是索引可用性：pg_search 只有 {@code @@@} 谓词能走 bm25 索引，title 上并无
     * 独立 B-Tree，把它 OR 进 WHERE 会让整条查询退化成顺序扫描——RESOURCE 分区是
     * 83 万行量级，命令面板每敲一个字符扫一次全表是不可接受的。
     * 召回不因此变窄：三类对象的 title 词元本就都拼进了 search_text
     * （连接 search_text 以 connection_id 打头、资源含 resource_name），
     * phrase_prefix 能召回，title 精确档负责把「敲全名」的那条顶到最前。</p>
     *
     * <p>精确档写成 {@code title = #{keyword}} 而非 LIKE，与 V5 name_exact
     * （同样是 {@code ::pdb.literal} 那一列）的既有查询形态同款——见
     * SearchQueryRouter:103-105 生成的 {@code and name_exact = 'orders'}。
     * 不用 LIKE：LIKE 的大小写敏感性取决于宿主 collation，Task 7c 刚把这类宿主
     * 依赖从 facet 链路里清掉，不在新链路上重新引入。</p>
     *
     * <p>prefixTokens 为调用侧切好的 token 数组（phrase_prefix 的数组元素是**单个
     * token**，整串含分隔符的关键词不命中——2.0.3 缺陷，见 Locator.phrasePrefixTokens）。</p>
     *
     * <p>objectTypes 为调用侧按**调用者权限**裁剪后的类型白名单（见
     * InfrastructureUnifiedSearchQueryService）：连接与资源分属两个权限域，
     * 服务端必须按类型下推过滤，不能靠单一 @PreAuthorize 一刀切。
     * 非空契约：空集合会生成 in () 的非法 SQL，调用侧短路不触本查询。</p>
     *
     * <p>authzSourceKeys 为 RESOURCE 分区的行级授权判据（V19，2026-11-21 波8 R166 B4）：
     * 与资源主查询同一链路（allowedCatalogScope → selectAuthorizedSourceKeys）预解析的
     * 授权 source_key 集。语义与资源侧 TrustedLocationExists 的「null=全开」**刻意不同**：
     * 这里 null = **RESOURCE/SOURCE 行全部丢弃**（fail-closed）——本表读者权限由
     * objectTypes 白名单控制、与资源详情端点不是同一道门，不带判据就不放行，
     * 否则任何持 resource-locator:view 的调用者都能经命令面板枚举未授权资源
     * （这正是 searchableObjectTypes javadoc 里记载的「开后门」失效模式）。
     * 空集合由调用侧短路（先于本查询把 RESOURCE/SOURCE 从 types 移除）。</p>
     */
    List<InfrastructureUnifiedSearchDoc> search(@Param("keyword") String keyword,
            @Param("prefixTokens") List<String> prefixTokens,
            @Param("objectTypes") List<String> objectTypes,
            @Param("limit") int limit,
            @Param("authzSourceKeys") List<String> authzSourceKeys);
}
