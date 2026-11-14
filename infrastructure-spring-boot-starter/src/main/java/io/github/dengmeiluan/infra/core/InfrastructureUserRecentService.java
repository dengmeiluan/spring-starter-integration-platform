package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.mapper.InfrastructureUserRecentMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 「最近使用」的读写编排与排序（Task 9）——命令面板空态的中间那一段。
 *
 * <p>空态是命令面板最该被设计的一屏：什么都没敲时给出「待处理 / 最近使用 /
 * 常用命令」三分区，决定这个面板会不会被第二次打开。本类只负责中间那一段，
 * 它的全部价值是**让用户第二次打开面板时不用重新找上次用过的东西**。</p>
 *
 * <h3>产品口径（简报未定义，本任务判断；理由与 V12 文件头同源）</h3>
 * <ul>
 *   <li><b>时间窗 30 天</b>。控制台的使用节奏常是「发版时碰一次」，30 天≈一个发布
 *       周期；7 天会把上个迭代用过的东西全丢掉，90 天则让「最近」这个标题失去意义。
 *       窗口在读侧下推（{@code last_used_at >= now()-30d}）而不是删旧行——
 *       删了就丢掉 use_count 的历史累计，而那是唯一的平局判据。</li>
 *   <li><b>每用户保留 50 行</b>，随每次写入顺带裁尾，无需调度器。
 *       保留量必须**大于**展示量（8）：若两者相等，一阵一次性的点击会把每天在用的
 *       对象**整行删掉**（不只是挤出前 8 位），计数归零重来。50 同时把单用户的
 *       行数封了顶，表不会无界增长。</li>
 *   <li><b>同一对象重复访问更新而非追加</b>。靠 uk (user_id, object_type, object_key)
 *       + {@code ON CONFLICT DO UPDATE}。缺了它，反复复制同一条连接串会把
 *       「最近使用」刷成同一个对象的八行，这张表存在的理由随之消失。</li>
 *   <li><b>用户隔离</b>：身份只来自 {@link InfrastructureSecurityContext}，
 *       **从不来自请求参数**；且只取不可变的数字 id，不取可改名的 username
 *       （改名后历史跟着名字走，名字被复用则等于把上一个人的历史交给下一个人）。</li>
 * </ul>
 *
 * <h3>读侧权限：按 object_type 下推，复用统一搜索的白名单</h3>
 * <p><b>「用过」不是权限。</b>权限可以被回收——上个月有权用过的连接，今天无权就不该
 * 出现在候选里。故读路径与 Task 8c 的统一搜索走**同一个**裁剪函数
 * {@link InfrastructureUnifiedSearchService#searchableObjectTypes}：两者要回答的问题
 * 逐字相同——「这个调用者可以从一张混排多类对象的投影表里读哪些类型」。
 * 复用而非另抄一份，是为了让 RESOURCE 的行级授权缺口补上的那天，两条链路
 * 同时放行；抄一份必然漂移，而漂移的方向是「一边放行一边不放行」，即信息泄露。</p>
 *
 * <p>后果如实记录：{@code RESOURCE} 当前不在可读白名单内（理由是行级授权缺口而非
 * 权限串，详见那个函数的 javadoc），因此 <b>RESOURCE 的最近使用是只写不读</b>——
 * 与统一搜索同款、同一处待补。写侧仍然记录它，这样缺口补上时历史已经在那里。</p>
 *
 * <h3>写入失败降级（不可协商）</h3>
 * <p>写本表发生在用户主操作（复制连接串、验证连通）**之后**。历史没记上是可接受的
 * 损失；把已经成功的主操作变成一个 500 不是。故 {@link #record} 吞掉一切
 * {@code RuntimeException} 并返回 false——这是 Task 6 那条「一条坏数据不该放大成
 * 整体故障」的同款约束，只是方向相反：那次是读侧，这次是写侧。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl:72-73}
 * 的 2.0.5 事故），加了只会得到一个名存实亡的事务。</p>
 *
 * <p><b>本类当前没有 HTTP 调用方</b>：简报的 Files 段没有控制器，端点的 URL 与
 * 出参形状均未定义，不凭猜测发明。这意味着读侧暂时是死资产——账本里记过三次的
 * 那个模式，如实标注等待接通（接通点是命令面板空态那一单，它同时需要
 * 「待处理」与「常用命令」两个分区，都在本任务范围之外）。</p>
 *
 * <p>Java 8：无 {@code record} / {@code Set.of} / {@code List.of} / {@code var} /
 * 文本块 / {@code Stream.toList()}。</p>
 */
@Service
public class InfrastructureUserRecentService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureUserRecentService.class);

    /** 命令面板空态三分区（待处理 / 最近使用 / 常用命令）下，最近使用给 8 条不至于挤掉其余两区。 */
    public static final int RECENT_LIMIT = 8;

    /** 「最近」的时间窗，30 天≈一个发布周期。理由见类注释。 */
    public static final int RECENT_WINDOW_DAYS = 30;

    /** 每用户保留上限。必须大于 {@link #RECENT_LIMIT}，理由见类注释。 */
    public static final int RETENTION_ROWS_PER_USER = 50;

    /**
     * 可记录的 object_type。**用 HashSet 而非 {@code Set.of}**：后者
     * {@code contains(null)} 抛 NPE，而本类的契约是「非法入参降级返回 false」，
     * 同族写法会把降级契约带崩（模块统一惯例）。
     * 取值域与 V12 的 CHECK 约束逐字一致，由
     * {@code UserRecentMigrationTest#checkConstraintValueDomainMatchesTheJavaWhitelistVerbatim} 守卫。
     */
    private static final Set<String> RECORDABLE_OBJECT_TYPES;

    static {
        Set<String> types = new HashSet<String>(
                Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK"));
        RECORDABLE_OBJECT_TYPES = Collections.unmodifiableSet(types);
    }

    /**
     * 排序：先按 lastUsedAt 降序，同刻按 useCount 降序。
     *
     * <p><b>刻意不做时间衰减加权</b>——命令面板空态只展示 8 条，纯时间序已足够；
     * 加权会让「我刚才明明用过的那条」不在第一位，反而制造困惑。</p>
     *
     * <p>两个字段都容忍 null（{@code nullsLast}）：本类的入参可能是半成品行
     * （测试里手工造的行、将来某个只填了部分列的调用方），而
     * {@code Comparator.reverseOrder()} 遇 null 直接 NPE——一条半成品行就会让整个
     * 空态渲染不出来，失效放大方向反了。</p>
     */
    private static final Comparator<InfrastructureUserRecent> RANKING =
            Comparator.comparing(InfrastructureUserRecent::getLastUsedAt,
                            Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()))
                    .thenComparing(InfrastructureUserRecent::getUseCount,
                            Comparator.nullsLast(Comparator.<Long>reverseOrder()));

    private final InfrastructureUserRecentMapper recentMapper;
    private final InfrastructureSecurityContext securityContext;

    public InfrastructureUserRecentService(InfrastructureUserRecentMapper recentMapper,
                                           InfrastructureSecurityContext securityContext) {
        if (recentMapper == null) {
            throw new IllegalArgumentException("User recent mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        this.recentMapper = recentMapper;
        this.securityContext = securityContext;
    }

    /** 可记录的类型白名单只读视图，供跨包守卫测试遍历（避免反射——常量改名时反射会静默失效）。 */
    public static Set<String> recordableObjectTypes() {
        return RECORDABLE_OBJECT_TYPES;
    }

    /**
     * 记录当前用户对一个对象的一次取用。**绝不抛异常**：调用点在用户主操作之后。
     *
     * @return true 表示已记录；false 表示被跳过或写失败（调用方无需处理，也不该处理）
     */
    public boolean record(String objectType, String objectKey) {
        if (objectType == null || !RECORDABLE_OBJECT_TYPES.contains(objectType)) {
            // 未登记的类型在 Java 侧就挡住，不去撞 DB 的 CHECK 约束——
            // 撞上去会被下面的 catch 吞掉，表现为「历史莫名其妙不记了」。
            return false;
        }
        if (objectKey == null || objectKey.trim().isEmpty()) {
            return false;
        }
        String userId = currentUserId();
        if (userId == null) {
            return false;
        }
        try {
            recentMapper.touch(userId, objectType, objectKey.trim());
        } catch (RuntimeException ex) {
            // 主操作已经成功，历史没记上是可接受的损失（见类注释「写入失败降级」）
            log.debug("[Infrastructure] 记录最近使用失败，已降级跳过：type={} key={}",
                    objectType, objectKey, ex);
            return false;
        }
        try {
            recentMapper.prune(userId, RETENTION_ROWS_PER_USER);
        } catch (RuntimeException ex) {
            // 裁尾是维护动作，不是用户可见语义：失败不该把已成功的 touch 报成失败。
            // 下一次写入会再裁一遍，最多暂时多留几行。
            log.debug("[Infrastructure] 最近使用裁尾失败，下次写入将重试", ex);
        }
        return true;
    }

    /**
     * 当前用户在时间窗内、且类型在其权限白名单内的最近使用，已排序并截到
     * {@link #RECENT_LIMIT} 条。
     *
     * <p>无身份 / 无权限 / 读失败一律返回空列表——命令面板的空态与「一条都没有」
     * 是同一个界面，不该在打开面板这件事上弹错误。</p>
     */
    public List<InfrastructureUserRecent> listRecent() {
        InfraUser user = securityContext.currentUser();
        String userId = userId(user);
        if (userId == null) {
            return Collections.emptyList();
        }
        List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                user == null ? null : user.getPermissions());
        if (objectTypes.isEmpty()) {
            // fail-closed：无任何可读类型就不查库（且空集合会生成 in () 的非法 SQL）
            return Collections.emptyList();
        }
        List<InfrastructureUserRecent> rows;
        try {
            rows = recentMapper.listRecent(userId, objectTypes,
                    LocalDateTime.now().minusDays(RECENT_WINDOW_DAYS), RECENT_LIMIT);
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] 读取最近使用失败，空态降级", ex);
            return Collections.emptyList();
        }
        List<InfrastructureUserRecent> ranked = rank(rows);
        return ranked.size() <= RECENT_LIMIT
                ? ranked
                : new ArrayList<InfrastructureUserRecent>(ranked.subList(0, RECENT_LIMIT));
    }

    /**
     * 排序：先 lastUsedAt 降序，同刻按 useCount 降序。返回**新列表**，不改入参
     * ——入参可能是不可变集合，也可能是调用方还要继续用的那一份。
     *
     * <p>SQL 侧的 {@code ORDER BY} 与这里是同一份语义的两处落点，不是冗余：
     * 这一处是可单测的契约，且在 mapper 被替换/排序被改动时仍然兜住展示顺序。</p>
     */
    public static List<InfrastructureUserRecent> rank(List<InfrastructureUserRecent> rows) {
        List<InfrastructureUserRecent> ranked = new ArrayList<InfrastructureUserRecent>();
        if (rows == null) {
            return ranked;
        }
        for (InfrastructureUserRecent row : rows) {
            if (row != null) {
                // null 行丢弃而非抛异常：一条坏行不该让整个空态渲染不出来
                ranked.add(row);
            }
        }
        ranked.sort(RANKING);
        return ranked;
    }

    private String currentUserId() {
        return userId(securityContext.currentUser());
    }

    /**
     * 取稳定身份。**只认不可变的数字 id**，无 id 则返回 null 让调用方跳过。
     *
     * <p>不退化到 username 的理由不是洁癖：那会造出「id 为 5 的用户」与
     * 「名字叫 5 的用户」共用一份历史的可能。用户态数据宁可不记，不可记到别人头上。</p>
     */
    private static String userId(InfraUser user) {
        if (user == null || user.getId() == null) {
            return null;
        }
        return String.valueOf(user.getId());
    }
}
