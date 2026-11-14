package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_user_recent 行：用户最近使用记录（V12），供命令面板空态的「最近使用」分组。
 *
 * <p>一行 = 一个用户 × 一个对象。同一对象重复访问**更新本行**（刷新 lastUsedAt、
 * 累加 useCount），不追加新行——唯一键 (user_id, object_type, object_key) 是这条
 * 语义的全部依托。缺了它，反复复制同一条连接串会把「最近使用」刷成同一个对象的八行。</p>
 *
 * <p><b>标准 getter（Lombok {@code @Data}）是刻意的</b>：本模块有手写值对象用无
 * {@code get} 前缀访问器，那类型一旦进 HTTP 响应体会被 Jackson **静默序列化成
 * {@code {}}**——不报错，前端拿到空壳。由
 * {@code InfrastructureUserRecentServiceTest#entitySerializesWithStandardGettersInsteadOfAnEmptyObject}
 * 实测锁住。</p>
 *
 * <p><b>但本类型不应直出 HTTP</b>：{@code id} 是自增主键、{@code userId} 是调用者
 * 自己的内部标识，两者对前端都无意义且会诱导它拿去当跳转键（真正的跳转键是
 * {@code objectType} + {@code objectKey}）。将来加端点时按 Task 8c 的
 * {@code toVos} 惯例映射 VO。</p>
 */
@Data
public class InfrastructureUserRecent {
    private Long id;
    /** 宿主 InfraUser#getId() 的十进制串；刻意不存 username（可改名、可被复用）。 */
    private String userId;
    /** CONNECTION / RESOURCE / PLATFORM_LINK，与 infra_unified_search_doc 同域；取值域由 V12 的 CHECK 兜住。 */
    private String objectType;
    /** 对象在其自身域内的主键（connectionId / logicalIdentity / linkId）。 */
    private String objectKey;
    /** 最后一次取用时刻；读侧按 now()-30d 下推时间窗。 */
    private LocalDateTime lastUsedAt;
    /** 累计取用次数；仅作 lastUsedAt 相同时的平局判据，不做加权衰减。 */
    private Long useCount;
}
