package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUserRecentMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 🔴 <b>主干之外三条路径的往返数与行数无关。</b>
 *
 * <p>Task 11b 只给<b>连接列表</b>的资源计数上了 {@code times(1)} 锁
 * （{@code ConnectionServerPageTest#theWholePageIsCountedInOneBatchCallCarryingEveryConnectionId}），
 * 而同一个失效模式在其余几条路径上一条都没被守住。本类逐条补上：</p>
 * <ul>
 *   <li><b>facet 值域重算</b>（快照发布事务内）—— 记录数 → 写入次数；</li>
 *   <li><b>最近使用</b>（命令面板空态）—— 行数 → 读取次数；</li>
 *   <li><b>常用视图列表</b> —— 行数 → 读取次数，外加 {@code save} 的三次往返定额。</li>
 * </ul>
 *
 * <h3>统一搜索文档维护为什么不在本类里</h3>
 * <p>它<b>已经被锁住了</b>，不需要第二份：
 * {@code InfraUnifiedSearchDocMaintainerTest#oversizedConnectionSnapshotIsSplitIntoNonEmptyBatches}
 * 用 501 行断言恰好 2 次 {@code upsertBatch}（500 + 1），逐行写会得到 501 次。
 * 查询侧 {@code InfrastructureUnifiedSearchQueryService#search} 是一条 SQL 到底、
 * 无按行回查。重复加锁只会制造两处会一起漂移的判据。</p>
 *
 * <h3>本类验不到什么（必须说清）</h3>
 * <p>它数的是<b>往返次数</b>，不是执行代价。一条 {@code INSERT ... VALUES} 带 3000 元组
 * 在这里与带 3 元组记作同一次；单条语句的绑定变量上限、真实耗时、执行计划
 * <b>本仓库原理上无法自证</b>（无生产数据、无可连真库）。
 * 边界见 {@code docs/superpowers/specs/2026-08-28-plan1-perf-verifiable-boundary.md}。</p>
 *
 * <p>Java 8：无 {@code var} / {@code List.of} / {@code Set.of} / 文本块。</p>
 */
class SidePathRoundTripScalingGuardTest {

    // ------------------------------------------------------- facet 值域重算

    /**
     * 🔴 <b>整批一次写，写入次数与记录数、与产出的 facet 行数都无关。</b>
     *
     * <p>本路径挂在<b>快照发布事务内</b>（{@code InfrastructureConnectionSnapshotStoreImpl}
     * 的 publish 回调）。逐行 INSERT 在这里不只是慢——它把发布事务的持有时间乘上行数，
     * 而 instance 维的基数与连接数同阶（类注释原话），千条连接就是千次往返卡在同一个
     * 写事务里。</p>
     *
     * <p>探针刻意给每条记录不同的 instanceName，让产出行数<b>随记录数增长</b>：
     * 若产出恒定，那「1 次写入」就是碰巧成立，而不是被批量形态保证的。</p>
     */
    @Test
    void facetRebuildWritesOnceNoMatterHowManyRecordsAndFacetRowsItProduces() {
        CountingFacetMapper small = new CountingFacetMapper();
        CountingFacetMapper large = new CountingFacetMapper();

        rebuildService(small).rebuild("snapshot-v1", records(3));
        rebuildService(large).rebuild("snapshot-v1", records(300));

        // 判据自守：探针真的把行数拉开了，否则下面的相等是空对空
        assertTrue(large.insertedRows > small.insertedRows + 100,
                "探针没能让 facet 行数随记录数增长（小 " + small.insertedRows
                        + " / 大 " + large.insertedRows + "），本条断言失去意义");

        assertEquals(1, small.deleteCalls, "清旧值域应恰好一次");
        assertEquals(1, small.batchInsertCalls, "写入应恰好一次");
        assertEquals(1, large.deleteCalls,
                "清旧值域次数随记录数变了: " + large.deleteCalls);
        assertEquals(1, large.batchInsertCalls,
                "写入次数随记录数变了（" + large.batchInsertCalls + " 次 / "
                        + large.insertedRows + " 行）——逐行写会把快照发布事务拖成 N 次往返");
    }

    /** 空快照只清不写：空集合会生成 {@code VALUES} 后悬空的非法 SQL。 */
    @Test
    void anEmptySnapshotClearsTheDomainWithoutIssuingAnEmptyInsert() {
        CountingFacetMapper mapper = new CountingFacetMapper();

        rebuildService(mapper).rebuild("snapshot-v1",
                new ArrayList<InfrastructureConnectionSnapshotRecord>());

        assertEquals(1, mapper.deleteCalls);
        assertEquals(0, mapper.batchInsertCalls, "空值域不该发一条空 INSERT");
    }

    // ----------------------------------------------------------- 最近使用

    /**
     * <b>命令面板空态一次查库，不按行回查。</b>
     *
     * <p>今天的 {@code InfrastructureUserRecentMapper} 接口上<b>没有</b>按 id 取单行的
     * 方法，所以 N+1 眼下写不出来——但那是<b>接口形状</b>给的保障，不是断言给的。
     * 哪天有人为了给「最近使用」补上标题/健康态而加一个按 objectKey 的单行查询并放进
     * 循环里，本条会红。</p>
     */
    @Test
    void theRecentListReadsOnceRegardlessOfHowManyRowsComeBack() {
        CountingRecentMapper few = new CountingRecentMapper(3);
        CountingRecentMapper many = new CountingRecentMapper(50);

        int fewSize = recentService(few).listRecent().size();
        int manySize = recentService(many).listRecent().size();

        // 判据自守：两次真的读到了行，且大的那次确实被截到展示上限
        assertEquals(3, fewSize, "探针没读到行，往返计数失去意义");
        assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, manySize);

        assertEquals(1, few.listCalls);
        assertEquals(1, many.listCalls,
                "最近使用的读取次数随行数变了: " + many.listCalls);
    }

    // --------------------------------------------------------- 常用视图

    /** <b>视图列表一次查库</b>——逐行解码 {@code filter_json} 全在 Java 侧，不回库。 */
    @Test
    void theSavedViewListReadsOnceRegardlessOfHowManyViewsTheUserHas() {
        CountingSavedViewMapper few = savedViews(2);
        CountingSavedViewMapper many = savedViews(60);

        List<InfrastructureSavedViewVO> fewViews = savedViewService(few).list(
                InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
        List<InfrastructureSavedViewVO> manyViews = savedViewService(many).list(
                InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);

        // 判据自守：行数真的拉开了
        assertEquals(2, fewViews.size(), "探针没读到视图，往返计数失去意义");
        assertEquals(60, manyViews.size());

        assertEquals(1, few.listCalls);
        assertEquals(1, many.listCalls,
                "视图列表的读取次数随行数变了: " + many.listCalls);
    }

    /**
     * <b>保存一个视图恒定三次往返：读（封顶判定）→ upsert → 再读（取 id）。</b>
     *
     * <p>这不是 N+1（与行数无关），但它是主干之外<b>确实存在</b>的额外往返，理由写在
     * {@code InfrastructureSavedViewService#save} 上：upsert 命中冲突分支时
     * {@code useGeneratedKeys} 回填的是「本次没插入的那行」的主键，各方言行为还不一致。
     * 把这个 3 钉住，是为了让「顺手再读一次」这种增量不会无人裁决地漏进来。</p>
     */
    @Test
    void savingOneViewCostsExactlyThreeRoundTrips() {
        CountingSavedViewMapper mapper = savedViews(0);

        savedViewService(mapper).save(
                InfrastructureSavedViewCodec.SCOPE_CONNECTIONS, "生产异常", null);

        assertEquals(2, mapper.listCalls, "保存路径的读次数变了（封顶判定 1 + 取 id 1）");
        assertEquals(1, mapper.upsertCalls);
        assertEquals(3, mapper.listCalls + mapper.upsertCalls + mapper.deleteCalls,
                "保存一个视图的往返总数不再是 3，请重新裁决");
    }

    // ------------------------------------------------------------- 装配

    private static InfrastructureFacetValueRebuildService rebuildService(
            InfrastructureFacetValueMapper mapper) {
        return new InfrastructureFacetValueRebuildService(
                mapper, new InfrastructureConnectionSnapshotCodec(new ObjectMapper()));
    }

    private static InfrastructureUserRecentService recentService(
            InfrastructureUserRecentMapper mapper) {
        return new InfrastructureUserRecentService(mapper, securityContext());
    }

    private static InfrastructureSavedViewService savedViewService(
            InfrastructureSavedViewMapper mapper) {
        return new InfrastructureSavedViewService(mapper, securityContext());
    }

    private static InfrastructureSecurityContext securityContext() {
        final InfraUser user = new InfraUser(77L, "deng", new HashSet<String>(
                Arrays.asList(InfrastructureUnifiedSearchService.PERMISSION_CONNECTION_VIEW)));
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return user;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** 每条记录一个独立 instanceName —— 让 facet 行数随记录数线性增长。 */
    private static List<InfrastructureConnectionSnapshotRecord> records(int size) {
        List<InfrastructureConnectionSnapshotRecord> rows =
                new ArrayList<InfrastructureConnectionSnapshotRecord>();
        for (int i = 0; i < size; i++) {
            InfrastructureConnectionSnapshotRecord row =
                    new InfrastructureConnectionSnapshotRecord();
            row.setEnvironment("uat");
            row.setProductType("MYSQL");
            row.setHealthState("HEALTHY");
            row.setInstanceName("mysql-node-" + i);
            row.setNamespaceName("ns-" + i);
            rows.add(row);
        }
        return rows;
    }

    private static CountingSavedViewMapper savedViews(int size) {
        CountingSavedViewMapper mapper = new CountingSavedViewMapper();
        for (int i = 0; i < size; i++) {
            InfrastructureSavedView view = new InfrastructureSavedView();
            view.setUserId("77");
            view.setScope(InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
            // 补零让名字的字典序与插入序一致，读回顺序稳定
            view.setName(String.format("view-%03d", i));
            view.setFilterJson("{}");
            mapper.seed(view);
        }
        return mapper;
    }

    // ------------------------------------------------------------- 计次桩

    private static final class CountingFacetMapper implements InfrastructureFacetValueMapper {
        int deleteCalls;
        int batchInsertCalls;
        int insertedRows;

        @Override
        public int deleteBySnapshotVersion(String snapshotVersion) {
            deleteCalls++;
            return 0;
        }

        @Override
        public int batchInsert(List<InfrastructureFacetValue> rows) {
            batchInsertCalls++;
            insertedRows += rows.size();
            return rows.size();
        }

        @Override
        public List<InfrastructureFacetValue> searchByLabelPrefix(
                String snapshotVersion, String keyword, int limit) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class CountingRecentMapper implements InfrastructureUserRecentMapper {
        private final List<InfrastructureUserRecent> rows =
                new ArrayList<InfrastructureUserRecent>();
        int listCalls;

        CountingRecentMapper(int size) {
            for (int i = 0; i < size; i++) {
                InfrastructureUserRecent row = new InfrastructureUserRecent();
                row.setUserId("77");
                row.setObjectType("CONNECTION");
                row.setObjectKey("conn-" + i);
                row.setUseCount(Long.valueOf(i + 1));
                // 显式固定时间戳：同毫秒会让排序不确定（Task 9 记录的同一个坑）
                row.setLastUsedAt(LocalDateTime.of(2026, 8, 1, 0, 0).plusMinutes(i));
                rows.add(row);
            }
        }

        @Override
        public int touch(String userId, String objectType, String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int prune(String userId, int keep) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                         LocalDateTime since, int limit) {
            listCalls++;
            return rows;
        }
    }

    /** 按 {@code (userId, scope)} 过滤并按名升序的内存表，语义同 XML；顺带计次。 */
    private static final class CountingSavedViewMapper implements InfrastructureSavedViewMapper {
        private final List<InfrastructureSavedView> rows =
                new ArrayList<InfrastructureSavedView>();
        private long nextId = 1L;
        int listCalls;
        int upsertCalls;
        int deleteCalls;

        void seed(InfrastructureSavedView view) {
            view.setId(Long.valueOf(nextId++));
            rows.add(view);
        }

        @Override
        public int upsert(InfrastructureSavedView view) {
            upsertCalls++;
            for (InfrastructureSavedView row : rows) {
                if (row.getUserId().equals(view.getUserId())
                        && row.getScope().equals(view.getScope())
                        && row.getName().equals(view.getName())) {
                    row.setFilterJson(view.getFilterJson());
                    return 1;
                }
            }
            InfrastructureSavedView stored = new InfrastructureSavedView();
            stored.setId(Long.valueOf(nextId++));
            stored.setUserId(view.getUserId());
            stored.setScope(view.getScope());
            stored.setName(view.getName());
            stored.setFilterJson(view.getFilterJson());
            rows.add(stored);
            return 1;
        }

        @Override
        public List<InfrastructureSavedView> listByUserAndScope(String userId, String scope) {
            listCalls++;
            List<InfrastructureSavedView> hit = new ArrayList<InfrastructureSavedView>();
            for (InfrastructureSavedView row : rows) {
                if (row.getUserId().equals(userId) && row.getScope().equals(scope)) {
                    hit.add(row);
                }
            }
            return hit;
        }

        @Override
        public int deleteByIdAndUser(Long id, String userId) {
            deleteCalls++;
            for (Iterator<InfrastructureSavedView> it = rows.iterator(); it.hasNext(); ) {
                InfrastructureSavedView row = it.next();
                if (row.getId().equals(id) && row.getUserId().equals(userId)) {
                    it.remove();
                    return 1;
                }
            }
            return 0;
        }
    }
}
