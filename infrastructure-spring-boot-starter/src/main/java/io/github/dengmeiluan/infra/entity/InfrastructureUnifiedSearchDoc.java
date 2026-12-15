package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_unified_search_doc 行：统一搜索文档（V11，一行=一个可跳转对象）。
 * 连接 / 资源 / 平台链接三类对象共表，支撑命令面板一次查询返回多分组结果。
 *
 * <p>维护口径按对象类型分工（依据是**行数量级**，不是偏好）：</p>
 * <ul>
 *   <li>CONNECTION —— Java 侧逐行 upsert。快照发布路径本就已把整批记录读进内存
 *       （{@code rewriteConnectionSearchDocs} 的返回值），量级数百行，复用即可；
 *       且 health_state 只在 infra_connection_snapshot_record 上，不在 V5 的连接
 *       检索投影上，set-based 需要额外 JOIN 才拿得到。</li>
 *   <li>RESOURCE —— set-based INSERT…SELECT，从 infra_resource_search_doc 整表重算。
 *       资源投影是 58k–83 万行量级，逐行拉进 Java 是无界载入——V5 维护链当年就是
 *       因此把重灌改成 set-based 的，这里沿用同一取舍。</li>
 *   <li>PLATFORM_LINK —— set-based。行数是几十的量级，走 set-based 只是为了不必
 *       在平台链接的五个 CRUD 写入点各挂一次投影维护。</li>
 * </ul>
 *
 * <p>派生投影无行级增量语义，故不设 create_time、仅 update_time——与 V5 两张
 * search_doc 的惯例一致（有意偏离事实表惯例）。</p>
 */
@Data
public class InfrastructureUnifiedSearchDoc {
    private Long id;
    /** CONNECTION / RESOURCE / PLATFORM_LINK，取值域由 V11 的 CHECK 约束兜住。 */
    private String objectType;
    /** 对象在其自身域内的主键（connectionId / logicalIdentity / linkId）。 */
    private String objectKey;
    /**
     * 主标识。**这是 bm25 索引里 {@code ::pdb.literal} 的那一列**，
     * 查询侧走整串精确档 / 字典序前缀区间（与 V5 的 name_exact 同款，
     * 见 SearchQueryRouter 生成的 {@code = 'kw'} 与 {@code >= 'kw' and < 'kw'||chr(0xffff)}）。
     * NOT NULL：连接侧取 connection_id、资源侧取 display_name，均为不可空来源列。
     */
    private String title;
    private String subtitle;
    /** 走 {@code ::pdb.jieba} 分词的检索正文（中文可切词）。 */
    private String searchText;
    private String environment;
    private String productType;
    /** 仅连接有值；供命令面板「待处理」分组直接筛异常。 */
    private String healthState;
    /** CONFIG row namespace used by the MCP namespace scope predicate. */
    private String namespaceId;
    /**
     * RESOURCE 行的行级授权判据（V19，2026-11-21 波8 R166 B4）：该逻辑组全部
     * 活跃位置的 source_key 集。仅 RESOURCE 分区物化时写值，其余分区恒 null。
     * 查询侧与调用者授权 source_key 集求交（数组重叠），null=旧行无判据按
     * fail-closed 单行丢弃——不是整组放行，见 mapper XML 的检索谓词注释。
     */
    private String[] sourceKeys;
    private LocalDateTime updateTime;
}
