package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 「常用视图」mapper（V13 infra_saved_view）。
 *
 * <h3>🔴 每一条语句都必须带 user_id，这是本 mapper 的全部安全边界</h3>
 * <p>视图是私有的（V13 刻意<b>没有</b> shared 列），而私有性今天<b>只由 SQL 的
 * WHERE 子句实现</b>——表上没有任何其他机关能挡住跨用户访问。
 * 因此：
 * <ul>
 *   <li>{@link #listByUserAndScope} 的 {@code where user_id = ?} 少了，
 *       所有人共用一份常用视图；</li>
 *   <li>{@link #deleteByIdAndUser} <b>只按主键删</b>的话，任何人猜到一个 id
 *       就能删掉别人的视图——id 是自增的，猜它不需要任何技巧。</li>
 * </ul>
 * 在 Java 侧过滤不是等价物：那意味着别人的行<b>已经被查出来了</b>，
 * 只是没渲染。故两条读写路径的 {@code user_id} 条件由
 * {@code InfrastructureSavedViewMapperContractTest} 逐条切开断言，
 * 并由 {@code SavedViewSqlExecutionTest} 用<b>真 MyBatis + 真数据库</b>跑出证据。</p>
 *
 * <p><b>SQL 全在 XML，不用注解</b>，两条硬理由（与 {@code InfrastructureUserRecentMapper} 同源）：
 * <ol>
 *   <li>{@code infrastructureSqlSessionFactory} 未开启 {@code mapUnderscoreToCamelCase}，
 *       {@code @Select} + resultType 会让 snake_case 列<b>静默落 null</b>
 *       （Task 3 C1 教训）。必须走显式 {@code resultMap}。</li>
 *   <li>XML 只从 {@code classpath*:mapper/infrastructure/*.xml} 扫描
 *       （{@code InfrastructureMyBatisConfig:48-49}），落错目录<b>静默不装载</b>，
 *       运行时才炸 {@code Invalid bound statement}。</li>
 * </ol>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl:72-73}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。本 mapper 的三条语句
 * 各自都是单条自提交语句，之间没有需要原子性的组合。</p>
 */
public interface InfrastructureSavedViewMapper {

    /**
     * 保存一个视图。<b>同名即覆盖条件</b>（upsert），不是「重名报错」也不是「插新行」：
     * 用户点「保存为常用视图」并填了一个已存在的名字，意图就是「用新条件替换它」。
     * 插新行会撞唯一键，报错则逼用户先删再存。
     *
     * <p>⚠️ <b>{@code EXCLUDED.filter_json} 在这里是对的</b>——与
     * {@code InfrastructureUserRecentMapper.touch} 刻意<b>不</b>用
     * {@code EXCLUDED.use_count} 正好相反，别照那条注释「修」这一条：
     * 那边要的是「表上现值 + 1」，这边要的就是「本次提交的新条件」。</p>
     *
     * <p>{@code create_time} 冲突时<b>不动</b>：覆盖条件不等于重新创建，
     * 把创建时刻改掉会让「这个视图存在多久了」永远为零。
     * {@code update_time} 必须显式写——PG 无列级 {@code ON UPDATE CURRENT_TIMESTAMP}
     * 语法（V13 文件头写明），不显式写就永远停在创建时刻，而本表<b>会真的
     * UPDATE 单行</b>，差异是可观测的。</p>
     *
     * @param view 待保存的行；{@code userId} 必须由服务层从
     *             {@code InfrastructureSecurityContext} 取得，<b>绝不可来自请求参数</b>
     */
    int upsert(InfrastructureSavedView view);

    /**
     * 读回一个用户在一个页面域下的全部视图，按名升序。
     *
     * <p>{@code user_id} 与 {@code scope} 两个条件正好是唯一键
     * {@code (user_id, scope, name)} 的最左前缀，{@code ORDER BY name} 也由该索引
     * 直接给出有序结果——V13 只建一个索引就是为了这个读形状（文件头写明）。</p>
     */
    List<InfrastructureSavedView> listByUserAndScope(@Param("userId") String userId,
                                                     @Param("scope") String scope);

    /**
     * 删除自己的一个视图。
     *
     * <p><b>{@code user_id} 是删除条件的一部分，不是校验</b>：先查回来在 Java 侧比对
     * 归属再按主键删，中间存在一个可被并发利用的窗口，而且多一次往返；
     * 把归属写进 {@code WHERE} 让「删别人的」在 SQL 层就影响 0 行。</p>
     *
     * @return 受影响行数；{@code 0} 同时覆盖「这个 id 不存在」与「这个 id 不是你的」
     *         两种情况，<b>刻意不区分</b>——区分开就等于给出一个探测他人视图 id 是否
     *         存在的口子
     */
    int deleteByIdAndUser(@Param("id") Long id, @Param("userId") String userId);
}
