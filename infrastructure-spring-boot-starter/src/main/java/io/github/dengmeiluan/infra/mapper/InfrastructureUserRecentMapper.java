package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 「最近使用」mapper（V12 infra_user_recent）。
 *
 * <p><b>SQL 全在 XML，不用注解</b>，两条硬理由：
 * <ol>
 *   <li>{@code infrastructureSqlSessionFactory} 未开启 {@code mapUnderscoreToCamelCase}，
 *       {@code @Select} + resultType 会让 snake_case 列**静默落 null**
 *       （Task 3 C1 教训）。必须走显式 {@code resultMap}。</li>
 *   <li>XML 只从 {@code classpath*:mapper/infrastructure/*.xml} 扫描
 *       （{@code InfrastructureMyBatisConfig:48-49}），落错目录**静默不装载**，
 *       运行时才炸 {@code Invalid bound statement}。</li>
 * </ol>
 * 简报给的参考实现用了 Java 15 文本块写注解 SQL，两条都踩，已改写。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl:72-73}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。
 * {@code touch} 与 {@code prune} 因此是两条独立自提交语句：中间失败最多留下几行
 * 超出保留上限的历史，下次写入即被裁掉——这个不一致窗口无用户可见后果，
 * 用一个假事务把它包起来才是错觉。</p>
 */
public interface InfrastructureUserRecentMapper {

    /**
     * 记录一次取用。冲突时**刷新时间戳并累加计数**，而不是插新行——
     * 用 upsert 而非「先查再插」，避免并发下同一对象堆出多行。
     *
     * <p>{@code use_count} 走 {@code infra_user_recent.use_count + 1}（读表上的现值），
     * 不是 {@code EXCLUDED.use_count}——后者是本次 VALUES 里的常量 1，会把计数
     * 每次覆盖回 1。语义由 {@code UserRecentSqlExecutionTest} 真执行断言锁住。</p>
     */
    int touch(@Param("userId") String userId,
              @Param("objectType") String objectType,
              @Param("objectKey") String objectKey);

    /**
     * 按用户裁尾，只保留最新的 {@code keep} 行。随每次 {@code touch} 顺带执行，
     * 无需调度器，表的行数因此对每个用户有界。
     *
     * <p>裁尾的排序口径必须与读路径逐字相同（{@code last_used_at DESC, use_count DESC}），
     * 否则会出现「被裁掉的行本该在展示范围内」。</p>
     */
    int prune(@Param("userId") String userId, @Param("keep") int keep);

    /**
     * 读回一个用户在时间窗内、且类型在白名单内的最近使用。
     *
     * <p><b>非空契约</b>：{@code objectTypes} 必须非空——空集合会生成 {@code in ()}
     * 的非法 SQL。调用侧（{@code InfrastructureUserRecentService}）在白名单为空时
     * 直接短路不查库，那本就是 fail-closed 的正确语义。</p>
     *
     * @param since 时间窗下界（{@code now() - RECENT_WINDOW_DAYS}）；
     *              不下推的话，半年没登录的用户会看到一屏半年前的东西挂在
     *              「最近使用」标题下——那是错的标题，不只是旧数据
     */
    List<InfrastructureUserRecent> listRecent(@Param("userId") String userId,
                                              @Param("objectTypes") List<String> objectTypes,
                                              @Param("since") LocalDateTime since,
                                              @Param("limit") int limit);
}
