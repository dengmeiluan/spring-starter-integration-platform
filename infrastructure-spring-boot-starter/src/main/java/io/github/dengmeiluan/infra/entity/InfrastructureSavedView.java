package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_saved_view 行：用户保存的常用视图（V13）——一组命名的筛选条件。
 *
 * <p>一行 = 一个用户 × 一个页面域 × 一个视图名。{@code filterJson} 由
 * {@code InfrastructureSavedViewCodec} <b>稳定序列化</b>（维度排序、值排序去重、
 * 空维度省略），这是「同一组条件永远编码一致」的全部依托——不稳定的话，
 * 同一个视图存两次会得到两条记录，分享出去的 URL 每次也不一样。</p>
 *
 * <p><b>视图是私有的，没有 shared 列，这是裁定而非遗漏。</b>
 * {@code filterJson} 里装的是环境、实例名、命名空间这些<b>坐标值本身</b>；
 * 把 B 的视图给 A 看，等于告诉 A「存在一个叫 mysql-prod-core-01 的生产实例」，
 * 而 A 可能对该实例的任何连接都没有查看权。这与 Task 7 记过的
 * 「无连接查看权的用户可枚举连接维度分布」是同一类泄露。
 * 要安全地共享，需要对一袋筛选值做行级授权判定，而本模块<b>没有这样的判据</b>
 * （与 Task 8c / V12 把 RESOURCE 挡在可读白名单外是同一处缺口）。
 * 简报原文的「共享给同租户其他用户」还预设了一个租户概念，
 * 本模块<b>不存在</b>（全模块 grep {@code tenant} 只命中 Nacos 客户端的无关参数）。
 * 故读写一律按 {@code userId} 等值下推，fail-closed。</p>
 *
 * <p><b>标准 getter（Lombok {@code @Data}）是刻意的</b>：本模块有手写值对象用无
 * {@code get} 前缀访问器，那类型一旦进 HTTP 响应体会被 Jackson <b>静默序列化成
 * {@code {}}</b>——不报错，前端拿到空壳。由
 * {@code InfrastructureSavedViewCodecTest#savedViewEntitySerializesWithStandardGettersInsteadOfAnEmptyObject}
 * 实测锁住。</p>
 *
 * <p><b>本类型不应直出 HTTP</b>：{@code userId} 是调用者自己的内部标识，
 * 对前端无意义，且回显它会诱导前端把它当参数再传回来。出参走
 * {@code InfrastructureSavedViewVO}（{@code InfrastructureSavedViewService.toVos}），
 * 那上面没有 {@code userId}。</p>
 *
 * <p>读写口：{@code InfrastructureSavedViewMapper}（三条语句都把 {@code userId}
 * 下推进 SQL）→ {@code InfrastructureSavedViewService} →
 * {@code InfrastructureSavedViewController}（{@code /api/infrastructure/saved-views}）。</p>
 */
@Data
public class InfrastructureSavedView {
    private Long id;
    /** 宿主 InfraUser#getId() 的十进制串；刻意不存 username（可改名、可被复用）——口径同 V12。 */
    private String userId;
    /** 页面域，取值域由 V13 的 CHECK 兜住，且必须与 InfrastructureSavedViewCodec.supportedScopes() 一致。 */
    private String scope;
    /** 用户给这组条件起的名字；同一用户同一页面域内唯一（V13 的 uk_infra_saved_view）。 */
    private String name;
    /** 稳定序列化的筛选条件 JSON，见 InfrastructureSavedViewCodec。 */
    private String filterJson;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
