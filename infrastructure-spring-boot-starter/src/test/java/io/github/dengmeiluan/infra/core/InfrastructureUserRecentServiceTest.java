package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.mapper.InfrastructureUserRecentMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「最近使用」的排序契约与用户态读写契约（Task 9）。
 *
 * <p>排序部分是简报锁死的契约（4 个用例逐字保留语义，仅把 Java 9 的
 * {@code List.of} 改成 {@code Collections.unmodifiableList(Arrays.asList(...))}
 * ——后者更严：真在入参上原地排序会抛 UnsupportedOperationException 而不是靠事后比对）。</p>
 *
 * <p>其余部分锁的是简报未定义、由本任务判断的三件事，每一件都影响体验或安全：</p>
 * <ul>
 *   <li><b>用户维度隔离</b>：身份只能来自 {@code InfrastructureSecurityContext}，
 *       且必须是**不可变的数字 id** 而不是可改名的 username——用户改名后
 *       「最近使用」会跟着名字走，改名后名字被复用则等于把 A 的历史交给 B。</li>
 *   <li><b>读侧权限按 object_type 下推</b>：「用过」不是权限。权限可以被回收，
 *       上个月有权用过的连接，今天无权就不该出现在候选里。口径与 Task 8c 完全一致。</li>
 *   <li><b>写入失败降级</b>：写「最近使用」发生在用户的主操作（复制连接串、
 *       验证连通）之后，绝不能把主操作拖挂——这是 Task 6 那条「一条坏数据放大成
 *       整体故障」的同款约束。</li>
 * </ul>
 *
 * <p>Java 8：无 {@code Set.of} / {@code List.of} / {@code var}。</p>
 */
class InfrastructureUserRecentServiceTest {

    private static final String CONNECTION_VIEW = "infra:connection:view";
    private static final String LOCATOR_VIEW = "infra:resource-locator:view";

    /** count 用包装类型：半成品行（计数为 null）是本类要覆盖的一种真实入参。 */
    private InfrastructureUserRecent recent(String key, LocalDateTime usedAt, Long count) {
        InfrastructureUserRecent row = new InfrastructureUserRecent();
        row.setObjectKey(key);
        row.setLastUsedAt(usedAt);
        row.setUseCount(count);
        return row;
    }

    private static List<InfrastructureUserRecent> frozen(InfrastructureUserRecent... rows) {
        return Collections.unmodifiableList(Arrays.asList(rows));
    }

    // ---------------------------------------------------------------- 排序契约

    @Test
    void mostRecentFirst() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(frozen(
                recent("old", base.minusHours(2), 99L),
                recent("new", base, 1L)));

        assertEquals("new", ranked.get(0).getObjectKey());
    }

    @Test
    void sameInstantFallsBackToUseCount() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(frozen(
                recent("rare", base, 1L),
                recent("frequent", base, 20L)));

        assertEquals("frequent", ranked.get(0).getObjectKey());
    }

    @Test
    void recentLimitIsEightBecauseThePaletteEmptyStateShowsThreeSections() {
        assertEquals(8, InfrastructureUserRecentService.RECENT_LIMIT);
    }

    @Test
    void rankingNeverMutatesTheInputList() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> input = frozen(
                recent("a", base.minusMinutes(1), 1L),
                recent("b", base, 1L));

        InfrastructureUserRecentService.rank(input);

        assertEquals("a", input.get(0).getObjectKey());
    }

    /**
     * 半成品行（时间或计数为 null）不得让整份候选列表崩掉。
     * 这不是假想场景：本测试上面每个 {@code recent(...)} 造的行 id/userId/objectType 就是 null，
     * 而 {@code Comparator.comparing(...).reverseOrder()} 遇 null 直接 NPE。
     */
    @Test
    void rankingToleratesNullListNullRowsAndNullFields() {
        assertTrue(InfrastructureUserRecentService.rank(null).isEmpty());

        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> mixed = new ArrayList<InfrastructureUserRecent>();
        mixed.add(null);
        mixed.add(recent("no-time", null, 5L));
        mixed.add(recent("no-count", base, null));
        mixed.add(recent("good", base.plusMinutes(1), 1L));

        List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(mixed);
        assertEquals(3, ranked.size(), "null 行应被丢弃，其余三行都要留下");
        assertEquals("good", ranked.get(0).getObjectKey(), "有时间的最新行应排最前");
        assertEquals("no-time", ranked.get(2).getObjectKey(), "时间缺失的行排到末尾而不是抛异常");
    }

    // ------------------------------------------------------- 产品判断：窗口与上限

    /**
     * 「最近」的时间窗与保留条数都必须是显式常量，且保留量必须**大于**展示量。
     * 若两者相等，一阵一次性的点击就会把每天在用的对象整行删掉（不只是挤出前 8 位），
     * {@code use_count} 这个平局判据也随之归零重来。
     */
    @Test
    void retentionCapIsLargerThanTheDisplayLimitSoBurstsDoNotEraseDailyDrivers() {
        assertEquals(30, InfrastructureUserRecentService.RECENT_WINDOW_DAYS);
        assertEquals(50, InfrastructureUserRecentService.RETENTION_ROWS_PER_USER);
        assertTrue(InfrastructureUserRecentService.RETENTION_ROWS_PER_USER
                        > InfrastructureUserRecentService.RECENT_LIMIT,
                "保留条数必须大于展示条数，否则一次性访问会整行清掉常用对象");
    }

    // -------------------------------------------------------------- 写入侧契约

    @Test
    void recordKeysHistoryOnTheImmutableUserIdNotTheRenameableUsername() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

        assertTrue(service.record("CONNECTION", "conn-1"));

        assertEquals("77", mapper.touchedUserId,
                "身份必须取不可变的数字 id：username 可改名，改名后历史跟着名字走，"
                        + "名字被复用则等于把上一个人的历史交给下一个人");
        assertEquals("CONNECTION", mapper.touchedObjectType);
        assertEquals("conn-1", mapper.touchedObjectKey);
        assertEquals(1, mapper.touchCalls);
    }

    /** 每次写入顺带按用户裁一次尾，无需调度器；表的行数因此对每个用户有界。 */
    @Test
    void recordPrunesToTheRetentionCapOnTheSameCall() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

        service.record("CONNECTION", "conn-1");

        assertEquals(1, mapper.pruneCalls, "写入后必须裁尾，否则表按用户无界增长");
        assertEquals("77", mapper.prunedUserId, "裁尾必须限定在本用户内");
        assertEquals(InfrastructureUserRecentService.RETENTION_ROWS_PER_USER, mapper.prunedKeep);
    }

    /**
     * 未登录 / 宿主没给数字 id → 不写。
     * 退化到 username 会造出「id 为 5 的用户」与「名字叫 5 的用户」共用一份历史的可能；
     * 用户态数据宁可不记，不可记到别人头上。
     */
    @Test
    void recordSkipsWhenThereIsNoStableIdentityInsteadOfInventingOne() {
        RecordingMapper mapper = new RecordingMapper();

        assertFalse(service(mapper, (InfraUser) null).record("CONNECTION", "conn-1"));
        assertFalse(service(mapper, user(null, "deng", CONNECTION_VIEW)).record("CONNECTION", "conn-1"));

        assertEquals(0, mapper.touchCalls, "无稳定身份时不得产生任何写入");
    }

    /** 未登记的 object_type 在 Java 侧就挡住，不去撞 DB 的 CHECK 约束。 */
    @Test
    void recordRejectsUnknownObjectTypesAndBlankKeysWithoutTouchingTheDatabase() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

        assertFalse(service.record("SOMETHING_ELSE", "x"));
        assertFalse(service.record(null, "x"));
        assertFalse(service.record("CONNECTION", null));
        assertFalse(service.record("CONNECTION", "   "));

        assertEquals(0, mapper.touchCalls);
    }

    /**
     * 写「最近使用」发生在主操作之后，**主操作绝不能因它失败**。
     * 这是 Task 6 那条「一条坏数据放大成整体故障」的同款约束：用户点「复制连接串」，
     * 串已经给出去了，历史没记上是可接受的损失；抛出去让整个请求 500 不是。
     */
    @Test
    void recordDegradesToFalseWhenTheDatabaseFailsSoTheUserActionSurvives() {
        ExplodingMapper mapper = new ExplodingMapper();
        InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

        assertFalse(service.record("CONNECTION", "conn-1"),
                "写入失败必须返回 false 而不是把异常抛给主操作");
    }

    /** 裁尾失败同样不能把已经成功的 touch 变成失败——裁尾是维护，不是用户可见语义。 */
    @Test
    void recordStillReportsSuccessWhenOnlyThePruneFails() {
        RecordingMapper mapper = new RecordingMapper();
        mapper.pruneBlowsUp = true;
        InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

        assertTrue(service.record("CONNECTION", "conn-1"));
        assertEquals(1, mapper.touchCalls);
    }

    // -------------------------------------------------------------- 读取侧契约

    /**
     * 读侧的授权裁剪必须真的下推到 SQL——只看返回值看不出裁剪有没有发生
     * （mapper 返回什么由替身决定）。断言 mapper 收到的 objectTypes 参数本身。
     */
    @Test
    void listPushesThePermissionTrimmedObjectTypesIntoSql() {
        RecordingMapper mapper = new RecordingMapper();

        service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();
        assertEquals(Arrays.asList("CONNECTION"), mapper.listedObjectTypes,
                "只有连接查看权 → 只能读回连接");

        mapper.reset();
        service(mapper, user(77L, "deng", LOCATOR_VIEW)).listRecent();
        assertEquals(Arrays.asList("PLATFORM_LINK"), mapper.listedObjectTypes,
                "只有资源定位权 → 只能读回平台链接（RESOURCE 仍因行级授权缺口不放行）");

        mapper.reset();
        service(mapper, user(77L, "deng", CONNECTION_VIEW, LOCATOR_VIEW)).listRecent();
        assertEquals(Arrays.asList("CONNECTION", "PLATFORM_LINK"), mapper.listedObjectTypes,
                "两权齐备 → 两类都能读回，且顺序与统一搜索分组同序");
    }

    /**
     * 「上个月用过」不构成今天的读取权限。权限全无（含未登录）时短路，连库都不查——
     * 空白名单会生成 {@code in ()} 的非法 SQL，且 fail-closed 本就是正确语义。
     */
    @Test
    void listIsFailClosedAndDoesNotTouchTheDatabaseWithoutPermissions() {
        RecordingMapper mapper = new RecordingMapper();

        assertTrue(service(mapper, user(77L, "deng")).listRecent().isEmpty());
        assertTrue(service(mapper, (InfraUser) null).listRecent().isEmpty());

        assertEquals(0, mapper.listCalls, "无可读类型时不得查库");
    }

    /** 无稳定身份时同样不查库：拿 null 当 user_id 会把所有匿名访问搅在一行。 */
    @Test
    void listDoesNotQueryWithoutAStableIdentity() {
        RecordingMapper mapper = new RecordingMapper();

        assertTrue(service(mapper, user(null, "deng", CONNECTION_VIEW)).listRecent().isEmpty());

        assertEquals(0, mapper.listCalls);
    }

    /**
     * 时间窗必须作为 {@code since} 下推：不下推的话，一个半年没登录的用户打开面板
     * 会看到一屏半年前的东西挂在「最近使用」下面，那是错的标题而不只是旧数据。
     */
    @Test
    void listPushesTheRecencyWindowAndTheDisplayLimitIntoSql() {
        RecordingMapper mapper = new RecordingMapper();
        LocalDateTime before = LocalDateTime.now();

        service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();

        LocalDateTime after = LocalDateTime.now();

        assertNotNull(mapper.listedSince, "时间窗未下推——「最近」失去了边界");
        assertEquals("77", mapper.listedUserId, "读取必须按用户隔离");
        assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, mapper.listedLimit);
        // 断言必须同时夹住「下界」和「上界」：since = 服务内部 now()-30d，而服务内部 now()
        // 落在 [before, after] 之间。旧写法只拿 before 做单边比较，等于要求
        // 「since 不得晚于 before-30d」—— 只要服务内部的 now() 比 before 晚一纳秒就不成立，
        // 它此前能绿纯靠 Windows 时钟 1ms 粒度的巧合（同一毫秒内两次 now() 相等）。
        // 2026-11-13 这条以「偶发红」暴露出来：不是功能回归，是断言本身写错了边界。
        assertFalse(mapper.listedSince.isBefore(before.minusDays(
                        InfrastructureUserRecentService.RECENT_WINDOW_DAYS)),
                "下推的 since 不得早于 before-30d，否则窗口比声明的更宽");
        assertFalse(mapper.listedSince.isAfter(after.minusDays(
                        InfrastructureUserRecentService.RECENT_WINDOW_DAYS)),
                "下推的 since 不得晚于 after-30d，否则窗口比声明的更窄");
    }

    /** 读回的行仍要过一遍 rank：SQL 的 ORDER BY 与 Java 的排序契约是同一份语义的两处落点。 */
    @Test
    void listRanksWhatComesBackAndCapsItAtTheDisplayLimit() {
        RecordingMapper mapper = new RecordingMapper();
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        for (int index = 0; index < 12; index++) {
            // 故意按「最旧在前」的反序喂进来：mapper 排序失效时 rank 仍要兜住
            mapper.listResult.add(recent("k" + index, base.plusMinutes(index), 1L));
        }

        List<InfrastructureUserRecent> shown =
                service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();

        assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, shown.size());
        assertEquals("k11", shown.get(0).getObjectKey(), "最新的一条必须在最前");
        assertEquals("k4", shown.get(7).getObjectKey(), "只保留最新的 8 条");
    }

    /** mapper 返回 null 视同无历史：命令面板的空态与「一条都没有」是同一个界面。 */
    @Test
    void listTreatsNullMapperResultAsNoHistory() {
        RecordingMapper mapper = new RecordingMapper();
        mapper.listResult = null;

        assertTrue(service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent().isEmpty());
    }

    /** 读取失败也降级为空态，不把命令面板打开这件事变成一个错误弹窗。 */
    @Test
    void listDegradesToEmptyWhenTheDatabaseFails() {
        InfrastructureUserRecentService service =
                service(new ExplodingMapper(), user(77L, "deng", CONNECTION_VIEW));

        assertTrue(service.listRecent().isEmpty());
    }

    // ------------------------------------------------------------------ 守卫

    /**
     * 可记录的类型集合必须与 V12 迁移里 CHECK 约束的取值域逐字一致。
     * 两处分叉的后果是运行时才发现的 CHECK 违例（Java 侧放行、DB 侧拒收）。
     */
    @Test
    void recordableTypesMatchTheCheckConstraintValueDomain() {
        Set<String> expected = new HashSet<String>(
                Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK"));
        assertEquals(expected, InfrastructureUserRecentService.recordableObjectTypes());
        assertFalse(InfrastructureUserRecentService.recordableObjectTypes().contains(null),
                "白名单必须容忍 null 查询（HashSet 而非 Set.of，见模块惯例）");
    }

    /**
     * entity 走 Lombok {@code @Data}，标准 getter 齐备 —— 本模块有手写值对象用无 {@code get}
     * 前缀访问器，那类型进 HTTP 响应体会被 Jackson **静默序列化成 {@code {}}**（不报错，
     * 前端拿到空壳）。本任务暂无端点，但这条实测把该陷阱挡在落盘时而不是上线后。
     *
     * <p>顺带记下：{@code id} / {@code userId} 是内部标识，将来加端点必须映射 VO，
     * 不得直出 entity（口径同 Task 8c 的 {@code toVos} 只搬 7 个字段）。</p>
     */
    @Test
    void entitySerializesWithStandardGettersInsteadOfAnEmptyObject() throws Exception {
        InfrastructureUserRecent row = recent("conn-1", LocalDateTime.of(2026, 8, 25, 10, 0), 3L);
        row.setObjectType("CONNECTION");
        row.setUserId("77");

        // 用与运行时同款的 ObjectMapper（Boot 2.7 的 Jackson 不再默认注册 JSR-310 到裸 new ObjectMapper，
        // 而 Spring 注入的那个带 JavaTimeModule）。裸 new 会让这条「序列化键集合」断言假红。
        String json = new ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                .writeValueAsString(row);

        assertFalse("{}".equals(json), "entity 被序列化成空壳——访问器不是标准 getter");
        assertTrue(json.contains("\"objectKey\":\"conn-1\""), "objectKey 未出现在 JSON 里：" + json);
        assertTrue(json.contains("\"objectType\":\"CONNECTION\""), "objectType 未出现：" + json);
        assertTrue(json.contains("\"useCount\":3"), "useCount 未出现：" + json);
    }

    // ------------------------------------------------------------------ 替身

    private InfrastructureUserRecentService service(InfrastructureUserRecentMapper mapper,
                                                    InfraUser user) {
        return new InfrastructureUserRecentService(mapper, new FixedSecurityContext(user));
    }

    private InfraUser user(Long id, String username, String... permissions) {
        return new InfraUser(id, username,
                new HashSet<String>(Arrays.asList(permissions)));
    }

    private static final class FixedSecurityContext implements InfrastructureSecurityContext {
        private final InfraUser user;

        FixedSecurityContext(InfraUser user) {
            this.user = user;
        }

        @Override
        public InfraUser currentUser() {
            return user;
        }

        @Override
        public InfraUser authenticateToken(String token) {
            throw new UnsupportedOperationException();
        }
    }

    /** 记录 mapper 实际收到的参数——授权与窗口是否真的下推只能从这里看出来。 */
    private static final class RecordingMapper implements InfrastructureUserRecentMapper {
        int touchCalls;
        String touchedUserId;
        String touchedObjectType;
        String touchedObjectKey;

        int pruneCalls;
        String prunedUserId;
        int prunedKeep = -1;
        boolean pruneBlowsUp;

        int listCalls;
        String listedUserId;
        List<String> listedObjectTypes;
        LocalDateTime listedSince;
        int listedLimit = -1;
        List<InfrastructureUserRecent> listResult = new ArrayList<InfrastructureUserRecent>();

        void reset() {
            listCalls = 0;
            listedObjectTypes = null;
            listedSince = null;
            listedLimit = -1;
        }

        @Override
        public int touch(String userId, String objectType, String objectKey) {
            touchCalls++;
            touchedUserId = userId;
            touchedObjectType = objectType;
            touchedObjectKey = objectKey;
            return 1;
        }

        @Override
        public int prune(String userId, int keep) {
            pruneCalls++;
            prunedUserId = userId;
            prunedKeep = keep;
            if (pruneBlowsUp) {
                throw new IllegalStateException("prune failed");
            }
            return 0;
        }

        @Override
        public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                         LocalDateTime since, int limit) {
            listCalls++;
            listedUserId = userId;
            listedObjectTypes = objectTypes;
            listedSince = since;
            listedLimit = limit;
            return listResult;
        }
    }

    /** 模拟数据源不可用：三条路径都炸。 */
    private static final class ExplodingMapper implements InfrastructureUserRecentMapper {
        @Override
        public int touch(String userId, String objectType, String objectKey) {
            throw new IllegalStateException("connection pool exhausted");
        }

        @Override
        public int prune(String userId, int keep) {
            throw new IllegalStateException("connection pool exhausted");
        }

        @Override
        public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                         LocalDateTime since, int limit) {
            throw new IllegalStateException("connection pool exhausted");
        }
    }
}
