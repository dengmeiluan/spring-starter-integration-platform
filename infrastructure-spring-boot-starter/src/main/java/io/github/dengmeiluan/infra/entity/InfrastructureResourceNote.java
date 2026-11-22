package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_resource_note 行（V21）：资源的 owner/备注标签——目录事实之外唯一的
 * 用户侧补充信息，一资源一行（resource_key 主键）。
 *
 * <p><b>owner_name 是自由文本，不是身份系统外键</b>：用户写「张三 / 交易组值班」
 * 都是合法值，模块没有可判定的用户目录，不假装有。展示语义同平台链接的
 * {@code updated_by}；私有性语义与 {@code infra_saved_view} 相反——note 挂在
 * 资源上，对所有能看该资源的人可见（能看资源 = 有 {@code infra:resource-locator:view}
 * + 位置授权，detail/getNote 同一道门）。</p>
 *
 * <p><b>标准 getter（Lombok {@code @Data}）是刻意的</b>：HTTP 出参走
 * {@code InfrastructureResourceNoteVO}，但本实体在服务层测试中直接被断言，
 * 无 get 前缀访问器一旦被 Jackson 序列化会静默变空壳（SavedView 实体同判例）。</p>
 *
 * <p>读写口：{@code InfrastructureResourceNoteMapper}（getByKey/getByKeys/upsert）
 * → {@code InfrastructureResourceLocatorServiceImpl#getNote/upsertNote} →
 * {@code InfrastructureResourceLocatorController}（GET/PUT note）。</p>
 */
@Data
public class InfrastructureResourceNote {
    /** catalog 行 resource_key 同形态（sha256 hex 64）；无外键，存在性由服务层把关。 */
    private String resourceKey;
    /** 用户标注的负责人（自由文本 ≤128；null = 未标注）。 */
    private String ownerName;
    /** 用户备注（自由文本 ≤1024；null = 无备注）。 */
    private String note;
    /** 最后编辑人（username，来自安全上下文，绝不来自请求参数）。 */
    private String updatedBy;
    /** 最后编辑时刻（PG 无自动刷新，upsert 显式写）。 */
    private LocalDateTime updatedAt;
}
