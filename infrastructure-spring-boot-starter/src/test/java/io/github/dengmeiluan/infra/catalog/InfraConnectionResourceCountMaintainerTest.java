package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 连接→资源计数物化的<b>写入侧</b>契约（Task 11）。
 *
 * <p>这里锁的三件事都是「不锁就会静默退化」的：
 * <b>降级方向</b>（计数故障不得放大成资源对账故障）、
 * <b>重算的两条语句必须成对</b>（只 upsert 不归零 = 资源下线后计数永久停在旧值）、
 * <b>入参清洗</b>（空集合会生成 {@code in ()} 的非法 SQL）。</p>
 */
class InfraConnectionResourceCountMaintainerTest {

    private static final String KEY_A = repeat('a', 64);
    private static final String KEY_B = repeat('b', 64);

    private final InfrastructureConnectionResourceCountMapper mapper =
            mock(InfrastructureConnectionResourceCountMapper.class);

    private final InfraConnectionResourceCountMaintainer maintainer =
            new InfraConnectionResourceCountMaintainer(mapper,
                    new TransactionTemplate(mock(PlatformTransactionManager.class)));

    private static String repeat(char c, int times) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++) {
            out.append(c);
        }
        return out.toString();
    }

    // ===================== 重算的两条语句必须成对 =====================

    /**
     * <b>归零语句不是可选的。</b>聚合 upsert 对「资源全部下线的源」不产生行
     * （COUNT 没有可数的东西），它的旧计数会原地不动。
     *
     * <p>失效表现：一条连接底下的资源全部下线，抽屉照旧说「38 项」，
     * 点进资源中心一个也没有——比不显示数字更坏，因为用户会以为是资源中心的筛选错了。</p>
     */
    @Test
    void recomputeAlsoZeroesOutSourcesWhoseResourcesAllWentAway() {
        assertTrue(maintainer.refreshQuietly(
                InfrastructureCatalogOrigin.REAL, Arrays.asList(KEY_A, KEY_B)));

        InOrder ordered = inOrder(mapper);
        ordered.verify(mapper).recomputeBySourceKeys(
                eq("REAL"), eq(Arrays.asList(KEY_A, KEY_B)));
        ordered.verify(mapper).zeroOutSourceKeysWithoutActiveResources(
                eq("REAL"), eq(Arrays.asList(KEY_A, KEY_B)));
    }

    /**
     * origin 必须下推。事实表按 {@code catalog_origin}（REAL / E2E）分区，
     * 不下推就会把 E2E 夹具扫出来的资源并进生产计数。
     */
    @Test
    void catalogOriginIsPushedDownSoE2eFixturesCannotInflateProductionCounts() {
        maintainer.refreshQuietly(InfrastructureCatalogOrigin.E2E,
                Collections.singletonList(KEY_A));

        verify(mapper).recomputeBySourceKeys(eq("E2E"), anyList());
        verify(mapper).zeroOutSourceKeysWithoutActiveResources(eq("E2E"), anyList());
    }

    // ===================== 降级方向 =====================

    /**
     * <b>计数故障必须降级，且不得抛给调用方。</b>
     *
     * <p>调用点是资源扫描对账之后。若在这里上抛，一次计数重算失败会把
     * 「抽屉少一个数字」放大成「整次资源扫描白扫」——失效放大方向反了
     * （Task 6 在 facet 上踩过，Task 8b 在统一搜索文档上做过同款判断）。</p>
     */
    @Test
    void countFailureDegradesInsteadOfBreakingTheResourceScan() {
        doThrow(new IllegalStateException("boom"))
                .when(mapper).recomputeBySourceKeys(anyString(), anyList());

        assertFalse(maintainer.refreshQuietly(
                InfrastructureCatalogOrigin.REAL, Collections.singletonList(KEY_A)),
                "重算失败必须返回 false 降级，而不是上抛");
    }

    /** 归零那一条失败同样降级——两条语句在同一个 catch 之内。 */
    @Test
    void zeroOutFailureDegradesToo() {
        doThrow(new IllegalStateException("boom"))
                .when(mapper).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());

        assertFalse(maintainer.refreshQuietly(
                InfrastructureCatalogOrigin.REAL, Collections.singletonList(KEY_A)));
    }

    // ===================== 入参清洗 =====================

    /**
     * <b>空集合绝不能进 SQL。</b>{@code in ()} 是非法 SQL，会在运行时炸；
     * 靠 catch 兜住只是把「本来就不该发的查询」记成一条 warn。
     */
    @Test
    void emptyKeySetShortCircuitsWithoutTouchingTheDatabase() {
        assertTrue(maintainer.refreshQuietly(
                InfrastructureCatalogOrigin.REAL, Collections.<String>emptyList()));
        assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, null));

        verifyNoInteractions(mapper);
    }

    /** null / 空白 key 被剔除；全部无效时短路，不发查询。 */
    @Test
    void blankKeysAreDroppedAndAnAllBlankBatchShortCircuits() {
        assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL,
                Arrays.asList(null, "   ", "")));
        verifyNoInteractions(mapper);

        maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL,
                Arrays.asList(null, KEY_A, "  ", KEY_A));

        ArgumentCaptor<List<String>> captured = captor();
        verify(mapper).recomputeBySourceKeys(anyString(), captured.capture());
        assertEquals(Collections.singletonList(KEY_A), captured.getValue(),
                "空白应被剔除、重复应被去重（同一批 key 重算两次纯属浪费）");
    }

    /**
     * origin 缺失时 fail-closed：没有 origin 就无法把计数写进正确的分区，
     * 写进任意一个分区都是错的。
     */
    @Test
    void missingOriginFailsClosed() {
        assertFalse(maintainer.refreshQuietly(null, Collections.singletonList(KEY_A)));
        verifyNoInteractions(mapper);
    }

    /**
     * 巨型 IN 分批。一次全量扫描可涉及数万个源，单条 {@code in (...)} 既压 DB 解析
     * 也拉长事务——口径对齐 {@code InfrastructureResourceCatalogServiceImpl}
     * 的 {@code MISSING_UPDATE_BATCH}。
     */
    @Test
    void hugeKeySetIsSplitIntoBatches() {
        List<String> keys = new ArrayList<String>();
        for (int i = 0; i < InfraConnectionResourceCountMaintainer.RECOMPUTE_BATCH + 1; i++) {
            keys.add(String.format("%064x", i));
        }

        assertTrue(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, keys));

        verify(mapper, times(2)).recomputeBySourceKeys(anyString(), anyList());
        verify(mapper, times(2)).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());
    }

    /** 一批失败后不再继续下一批——事务已 aborted，后续语句只会连锁失败。 */
    @Test
    void aFailedBatchStopsTheRestBecauseThePgTransactionIsAlreadyAborted() {
        doThrow(new IllegalStateException("boom"))
                .when(mapper).recomputeBySourceKeys(anyString(), anyList());
        List<String> keys = new ArrayList<String>();
        for (int i = 0; i < InfraConnectionResourceCountMaintainer.RECOMPUTE_BATCH + 1; i++) {
            keys.add(String.format("%064x", i));
        }

        assertFalse(maintainer.refreshQuietly(InfrastructureCatalogOrigin.REAL, keys));

        verify(mapper, times(1)).recomputeBySourceKeys(anyString(), anyList());
        verify(mapper, never()).zeroOutSourceKeysWithoutActiveResources(anyString(), anyList());
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<String>> captor() {
        return (ArgumentCaptor<List<String>>) (ArgumentCaptor<?>)
                ArgumentCaptor.forClass(List.class);
    }

    // ===================== 事务边界的机械守卫 =====================

    /**
     * <b>{@code InfrastructureResourceCatalogServiceImpl} 不得持有计数的任何读写口。</b>
     *
     * <p>这条是上面那些「降级」断言的<u>前提</u>，也是唯一能机械守住的部分：
     * 那个类的 {@code reconcile} 是 {@code @Transactional}（绑 infra PG 管理器）。
     * 只要计数的 mapper 或 maintainer 成为它的字段，重算迟早会被写进那个事务里；
     * 那时 PG 的语句失败会把整个事务置为 aborted——
     * <b>写在事务内部的 catch 等于没写，提交照样炸</b>
     * （{@code InfraUnifiedSearchDocMaintainer} 的类注释记着同一条）。
     * 后果不是「计数不准」，是<b>整批资源落库被回滚</b>。</p>
     *
     * <p>正确的挂点是 {@code InfrastructureResourceScanCoordinator}——在
     * {@code reconcile} <u>返回之后</u>，由本类自起事务。</p>
     */
    @Test
    void theTransactionalCatalogServiceHoldsNoHandleOnCountsSoRecomputeCannotJoinItsTransaction() {
        for (java.lang.reflect.Field field
                : InfrastructureResourceCatalogServiceImpl.class.getDeclaredFields()) {
            Class<?> type = field.getType();
            assertFalse(InfrastructureConnectionResourceCountMapper.class.isAssignableFrom(type)
                            || InfraConnectionResourceCountMaintainer.class.isAssignableFrom(type),
                    "InfrastructureResourceCatalogServiceImpl 持有了计数的读写口（字段 "
                            + field.getName() + "）。它的 reconcile 是 @Transactional，"
                            + "计数重算一旦进入那个事务，PG 语句失败会把事务置为 aborted，"
                            + "事务内部的 catch 等于没写——整批资源落库会被一个数字的失败回滚。"
                            + "挂点应在 InfrastructureResourceScanCoordinator，reconcile 返回之后。");
        }
    }
}
