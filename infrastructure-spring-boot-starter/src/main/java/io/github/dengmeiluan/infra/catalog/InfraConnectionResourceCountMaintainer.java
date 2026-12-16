package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 连接→资源关联计数物化（V14 {@code infra_connection_resource_count}）的<b>写入侧</b>。
 *
 * <p>支撑详情抽屉的「在资源中心查看归属资源 · 38 项」。用户在决定用不用一条连接时，
 * 「它底下挂着多少东西」是判断依据；而每开一次抽屉去 COUNT 95 万行的
 * {@code infra_resource_catalog} 既拖慢抽屉，也违背「抽屉首屏 0 额外请求」的预算。</p>
 *
 * <p><b>调用时机：资源对账事务<b>提交之后</b></b>（{@code InfrastructureResourceScanCoordinator}
 * 在 {@code catalogService.reconcile(...)} 返回后调用）。<b>不能</b>挂进
 * {@code InfrastructureResourceCatalogServiceImpl.reconcile} 内部——那个方法是
 * {@code @Transactional}，一次计数重算失败会连坐回滚整批资源落库，
 * 把「抽屉少一个数字」放大成「这次扫描白扫」。失效放大方向必须掐断：
 * Task 6 在 facet 重算上踩过（一条坏 record_json 回滚整次快照发布），
 * Task 8b 在统一搜索文档上做过同款判断。</p>
 *
 * <p><b>try/catch 必须在事务边界之外</b>——这是本类用 {@code TransactionTemplate} 而不是
 * {@code @Transactional} 的直接原因（形态对齐 {@code InfraUnifiedSearchDocMaintainer}）。
 * 若把 catch 写在事务方法内部，PG 在语句失败后事务已进入 aborted 状态，
 * 后续提交照样炸——catch 等于没写。这里 catch 包住整个
 * {@code transactionTemplate.execute}，语义才成立。
 * 同理，一批失败后<b>不再继续下一批</b>：事务已 aborted，后续语句只会连锁失败。</p>
 *
 * <p><b>重算是两条语句，缺一不可</b>：聚合 upsert 只覆盖「还有活跃资源」的源，
 * 对资源全部下线的源不产生行、旧计数原地不动；归零语句负责那一半。</p>
 *
 * <p>Java 8：无 {@code List.of} / {@code var} / {@code String#isBlank}。</p>
 */
@Component
public class InfraConnectionResourceCountMaintainer {

    private static final Logger log =
            LoggerFactory.getLogger(InfraConnectionResourceCountMaintainer.class);

    /**
     * 单批 IN 列表长度。一次全量扫描可涉及数万个源，单条巨型 {@code in (...)}
     * 既压 DB 解析也拉长事务——口径对齐
     * {@code InfrastructureResourceCatalogServiceImpl.MISSING_UPDATE_BATCH}。
     */
    static final int RECOMPUTE_BATCH = 1_000;

    private final InfrastructureConnectionResourceCountMapper mapper;
    private final TransactionTemplate transactionTemplate;

    public InfraConnectionResourceCountMaintainer(
            InfrastructureConnectionResourceCountMapper mapper,
            // 按名注入 infra PG 事务模板：注入宿主 Boot 自动装配的模板会绑 @Primary
            // MySQL 管理器，PG 语句 autocommit，upsert + 归零不再原子（2.0.5 事故同款）。
            @Qualifier(InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
            TransactionTemplate transactionTemplate) {
        if (mapper == null) {
            throw new IllegalArgumentException("Connection resource count mapper is required");
        }
        if (transactionTemplate == null) {
            throw new IllegalArgumentException("Transaction template is required");
        }
        this.mapper = mapper;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 重算给定源的归属资源计数。
     *
     * @param origin     目录来源分区；为 null 时 fail-closed（没有 origin 就无法写进
     *                   正确的分区，写进任意一个分区都是错的）
     * @param sourceKeys 本次对账涉及的源坐标；null / 空白项会被剔除并去重，
     *                   清洗后为空则短路不查库（{@code in ()} 是非法 SQL）
     * @return true 表示已重算或无事可做；false 表示已降级跳过（计数暂看旧值）
     */
    public boolean refreshQuietly(InfrastructureCatalogOrigin origin,
                                  Collection<String> sourceKeys) {
        if (origin == null) {
            log.warn("连接资源计数重算缺少 catalog_origin，已跳过——无法判定写入哪个分区");
            return false;
        }
        final List<String> keys = sanitize(sourceKeys);
        if (keys.isEmpty()) {
            return true;
        }
        final String originName = origin.name();
        /*
         * 2026-11-18：此前所有批次共用一个事务——任一批撞 statement timeout 会让**已成功的批次一起回滚**，
         * 生产日志里这条 upsert 每天 133 次超时，每次都是整轮白算。各批次作用的 key 集互不相交，
         * 跨批原子性本来就不需要，故改为**每批独立事务**：一批失败只丢这一批，其余照常落库。
         * 仍然降级不上抛（本表只是抽屉里一个数字，不该让它的故障回滚整次资源对账）。
         */
        final int batchSize = RECOMPUTE_BATCH;
        int succeeded = 0;
        int failed = 0;
        for (int from = 0; from < keys.size(); from += batchSize) {
            final List<String> batch = new ArrayList<String>(keys.subList(
                    from, Math.min(from + batchSize, keys.size())));
            try {
                transactionTemplate.execute(status -> {
                    // 顺序无所谓（两条语句作用于不相交的行集），但必须都执行：
                    // 只 upsert 不归零 = 资源全部下线后计数永久停在下线前的数字。
                    mapper.recomputeBySourceKeys(originName, batch);
                    mapper.zeroOutSourceKeysWithoutActiveResources(originName, batch);
                    return null;
                });
                succeeded += 1;
            } catch (RuntimeException failure) {
                failed += 1;
                log.warn("连接资源计数重算单批失败，已跳过该批（其余批不受影响）origin={} 本批 {} 个源",
                        originName, batch.size(), failure);
            }
        }
        if (failed > 0) {
            log.warn("连接资源计数重算部分降级：成功 {} 批 / 失败 {} 批 origin={}"
                            + "（抽屉的「归属资源 N 项」可能暂看旧值）",
                    succeeded, failed, originName);
        }
        return failed == 0;
    }

    /** 剔除 null / 空白并保序去重——同一批 key 重算两次纯属浪费。 */
    private static List<String> sanitize(Collection<String> sourceKeys) {
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        if (sourceKeys != null) {
            for (String key : sourceKeys) {
                if (key != null && !key.trim().isEmpty()) {
                    unique.add(key);
                }
            }
        }
        return new ArrayList<String>(unique);
    }
}
