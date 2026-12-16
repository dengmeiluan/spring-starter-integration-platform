package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;

import java.sql.SQLException;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 资源检索投影的**存储级损坏自愈**（2026-11-24）。
 *
 * <h3>为什么需要它</h3>
 * 线上实报「资源检索报错」：PG 返回 {@code ERROR: could not open file "/…/265646514.1"
 * (target block …): previous segment is only 211847} 与
 * {@code assertion `left == right` failed}（SQLState XX000）——目标表/索引的物理文件
 * 段被截断或页损坏，属于存储层故障，任何查询都救不回来。时间线证明它早于本轮发布
 * （当天 00:00:31 即有记录），不是代码回归。
 *
 * <h3>为什么可以安全重建</h3>
 * {@code infra_resource_search_doc} 是**派生投影**：事实来源是
 * {@code infra_resource_logical_group}。TRUNCATE 让表与索引重绑新文件，再由
 * {@link InfraSearchDocMaintainer#rebuildProjection} 全量重灌（INSERT…SELECT），
 * 语义与 V5 初始化完全一致。清空窗口只有一次维护事务的毫秒级。
 *
 * <h3>边界</h3>
 * <ul>
 *   <li>默认**关闭**：宿主显式设置 {@code infrastructure.resource-catalog.self-heal-search-projection=true} 才生效；</li>
 *   <li>只认**存储损坏特征**（XX000/58P01/58P02、could not open file、previous segment、
 *       assertion left == right、invalid page/block/index、zero-filled page）——
 *       连接抖动/语句超时/权限错误一律不触发，不掩盖真实故障；</li>
 *   <li>REAL origin 才生效（E2E/演示不触碰）；同一实例 10 分钟冷却，防抖动循环；</li>
 *   <li>自愈失败只记日志，绝不上抛——投影坏了最多检索 500，不能把应用启动或调度拖垮。</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "infrastructure.resource-catalog",
        name = "self-heal-search-projection", havingValue = "true")
public class InfrastructureSearchProjectionSelfHealer {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureSearchProjectionSelfHealer.class);

    /** 同一实例两次自愈的最小间隔（防损坏反复时的抖动循环）。 */
    static final long HEAL_COOLDOWN_MILLIS = 10L * 60L * 1000L;

    private final InfrastructureResourceSearchDocMapper docMapper;
    private final InfraSearchDocMaintainer maintainer;
    private final InfrastructureCatalogRuntime runtime;
    private final LongSupplier clockMillis;
    private final AtomicLong lastHealAt = new AtomicLong(0L);

    @Autowired
    public InfrastructureSearchProjectionSelfHealer(
            InfrastructureResourceSearchDocMapper docMapper,
            InfraSearchDocMaintainer maintainer,
            InfrastructureCatalogRuntime runtime) {
        this(docMapper, maintainer, runtime, System::currentTimeMillis);
    }

    InfrastructureSearchProjectionSelfHealer(
            InfrastructureResourceSearchDocMapper docMapper,
            InfraSearchDocMaintainer maintainer,
            InfrastructureCatalogRuntime runtime,
            LongSupplier clockMillis) {
        if (docMapper == null || maintainer == null || runtime == null || clockMillis == null) {
            throw new IllegalArgumentException("Self-heal dependencies are required");
        }
        this.docMapper = docMapper;
        this.maintainer = maintainer;
        this.runtime = runtime;
        this.clockMillis = clockMillis;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        probeAndHeal("startup");
    }

    @Scheduled(
            fixedDelayString =
                    "${infrastructure.resource-catalog.self-heal-probe-interval-millis:300000}",
            initialDelayString =
                    "${infrastructure.resource-catalog.self-heal-probe-initial-delay-millis:60000}")
    public void probe() {
        probeAndHeal("periodic");
    }

    /**
     * 探针：与真实检索**同形态**的两条读——分页读 + 计数读。
     *
     * <p>2026-11-24 线上实测教训：初版只跑 {@code countByOrigin}（按 origin 的简单计数，
     * 走另一条索引），它在损坏表上仍能返回 → 探针恒绿、自愈永不触发，而用户检索
     * （selectPage/count 带 Router 谓词与 BM25 排序）照旧 500。探针必须覆盖故障面本身。</p>
     *
     * @return true = 本次执行了重建
     */
    public boolean probeAndHeal(String trigger) {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return false;
        }
        InfrastructureCatalogOrigin origin = runtime.origin();
        RuntimeException corruption = null;
        // 分页读：与检索主路径同表同列（含 display_name 排序、content 列投影）。
        try {
            docMapper.selectPage(origin, "", "display_name asc", 0, 1, null, null);
        } catch (RuntimeException pageFailure) {
            if (isStorageCorruption(pageFailure)) {
                corruption = pageFailure;
            } else {
                log.warn("[Infra] 检索投影分页探针失败（非存储损坏，不自愈）type={} sqlState={}：{}",
                        pageFailure.getClass().getSimpleName(), sqlStateOf(pageFailure),
                        safeMessage(pageFailure));
                return false;
            }
        }
        // 计数读：覆盖另一条索引/BM25 路径（线上该路径报段文件损坏）。
        if (corruption == null) {
            try {
                docMapper.count(origin, "", null, null);
            } catch (RuntimeException countFailure) {
                if (isStorageCorruption(countFailure)) {
                    corruption = countFailure;
                } else {
                    log.warn("[Infra] 检索投影计数探针失败（非存储损坏，不自愈）type={} sqlState={}：{}",
                            countFailure.getClass().getSimpleName(), sqlStateOf(countFailure),
                            safeMessage(countFailure));
                    return false;
                }
            }
        }
        // 写路径探测（2026-11-24 线上实测）：读健康 ≠ 可写——BM25 索引页损坏只在
        // INSERT/UPDATE 时暴露（实测 upsert 报 assertion，读路径全绿）。写一条
        // 哨兵行再删除：幂等、只碰自造 identity、不改任何真实数据。
        boolean writeProbeIncomplete = false;
        if (corruption == null) {
            try {
                probeWritability(origin);
            } catch (RuntimeException writeFailure) {
                if (isStorageCorruption(writeFailure)) {
                    corruption = writeFailure;
                } else {
                    // 约束/权限类失败不代表存储损坏，但也不能据此宣布「可写」——
                    // 记一笔，探针结论只报读侧通过（线上踩过：23502 挡在索引写路径之前，
                    // 日志却写「读写皆可」，把可写性的盲区盖住了）。
                    writeProbeIncomplete = true;
                    log.warn("[Infra] 检索投影写入探针失败（非存储损坏，不自愈）type={} sqlState={}：{}",
                            writeFailure.getClass().getSimpleName(), sqlStateOf(writeFailure),
                            safeMessage(writeFailure));
                }
            }
        }
        if (corruption == null) {
            if (writeProbeIncomplete) {
                log.info("[Infra] 检索投影读探针通过；写探针未完成（原因见上条 WARN，触发={}）", trigger);
            } else {
                log.info("[Infra] 检索投影探针通过（读写皆可，触发={}）", trigger);
            }
            return false;
        }
        return heal(trigger, corruption);
    }

    /** 哨兵 identity：只由本探针使用，扫描/对账永不产出该值。 */
    static final String PROBE_IDENTITY = "__infra-projection-write-probe__";

    private void probeWritability(InfrastructureCatalogOrigin origin) {
        InfrastructureResourceSearchDoc sentinel = new InfrastructureResourceSearchDoc();
        sentinel.setCatalogOrigin(origin);
        sentinel.setLogicalIdentity(PROBE_IDENTITY);
        sentinel.setSearchText(PROBE_IDENTITY);
        sentinel.setNameExact(PROBE_IDENTITY);
        sentinel.setAliasText(PROBE_IDENTITY);
        sentinel.setProductType(InfrastructureProductType.MYSQL);
        sentinel.setResourceType(InfrastructureResourceType.INSTANCE);
        sentinel.setEnvironments(new String[0]);
        // NOT NULL 列必须给值，否则探针先撞 23502 而到不了 BM25 索引写路径（实测教训）。
        sentinel.setStructureStatus(InfrastructureStructureStatus.NOT_APPLICABLE);
        sentinel.setActive(Boolean.TRUE);
        sentinel.setDisplayName(PROBE_IDENTITY);
        sentinel.setMemberCount(Integer.valueOf(0));
        sentinel.setInstanceCount(Integer.valueOf(0));
        // 线上实测 23502：physical_shard_count 也是 NOT NULL，探针必须先填齐所有
        // NOT NULL 列，否则约束错误会把「可写性探测」挡在 BM25 索引写路径之前。
        sentinel.setPhysicalShardCount(Integer.valueOf(0));
        try {
            docMapper.upsertBatch(Collections.singletonList(sentinel));
        } finally {
            try {
                docMapper.deleteByIdentities(origin,
                        Collections.singletonList(PROBE_IDENTITY));
            } catch (RuntimeException cleanupFailure) {
                log.debug("[Infra] 写探针哨兵清理失败（下轮探针会覆盖）：{}",
                        safeMessage(cleanupFailure));
            }
        }
    }

    /**
     * 索引型损坏的就地修复：REINDEX 重建全部索引，表数据不动。
     * 失败（数据文件级损坏时 REINDEX 也会报错）返回 false，由调用方退到重灌。
     */
    private boolean tryReindex() {
        try {
            docMapper.reindexProjection();
            return true;
        } catch (RuntimeException reindexFailure) {
            log.warn("[Infra] 检索投影 REINDEX 失败（将退回 TRUNCATE+重灌）：{}",
                    safeMessage(reindexFailure));
            return false;
        }
    }

    /** 自愈后复核：读 + 写哨兵都必须通，才算真的修好（否则退下一级手段）。 */
    private boolean reprobeReadWrite() {
        try {
            docMapper.selectPage(runtime.origin(), "", "display_name asc", 0, 1, null, null);
            probeWritability(runtime.origin());
            return true;
        } catch (RuntimeException reprobeFailure) {
            log.warn("[Infra] 自愈后复核未通过（继续下一级）：{}", safeMessage(reprobeFailure));
            return false;
        }
    }

    private boolean heal(String trigger, RuntimeException probeFailure) {
        long now = clockMillis.getAsLong();
        long last = lastHealAt.get();
        if (last != 0L && now - last < HEAL_COOLDOWN_MILLIS) {
            log.warn("[Infra] 检索投影仍报存储损坏，但距上次自愈不足 {}ms，跳过（{}）",
                    Long.valueOf(HEAL_COOLDOWN_MILLIS), trigger);
            return false;
        }
        if (!lastHealAt.compareAndSet(last, now)) {
            return false;
        }
        log.warn("[Infra] 检索投影存储损坏（{}）：{} —— 开始自愈",
                trigger, safeMessage(probeFailure));
        try {
            // 两级：先 REINDEX（索引页损坏的正确解药，成本低、数据不动）；若损坏在
            // 数据文件（段截断），REINDEX 会失败，再退到 TRUNCATE + 从事实表重灌。
            // 判据来源：pg_search 的 BM25 索引插入时报 `assertion left == right failed`
            // 是 Rust assert_eq! 格式——表数据可读、索引页坏，即索引型损坏。
            if (tryReindex()) {
                if (reprobeReadWrite()) {
                    log.info("[Infra] 检索投影自愈完成（REINDEX），触发={}", trigger);
                    return true;
                }
            }
            docMapper.truncateProjection();
            maintainer.rebuildProjection(runtime.origin());
            log.info("[Infra] 检索投影自愈完成（TRUNCATE + 从逻辑组表全量重灌），触发={}",
                    trigger);
            return true;
        } catch (RuntimeException healFailure) {
            log.error("[Infra] 检索投影自愈失败（投影仍不可用，检索会继续如实报错）：{}",
                    safeMessage(healFailure), healFailure);
            return false;
        }
    }

    /** 存储损坏特征判定（纯函数，单测锁定）：只认 PG 存储层错误，不认连接/超时/权限。 */
    static boolean isStorageCorruption(Throwable failure) {
        Throwable cause = failure;
        int guard = 0;
        while (cause != null && guard++ < 32) {
            if (cause instanceof SQLException) {
                String state = ((SQLException) cause).getSQLState();
                if ("XX000".equals(state) || "58P01".equals(state) || "58P02".equals(state)) {
                    return true;
                }
            }
            String message = cause.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(Locale.ROOT);
                if (normalized.contains("could not open file")
                        || normalized.contains("previous segment is only")
                        || normalized.contains("assertion `left == right`")
                        || normalized.contains("assertion \"left == right\"")
                        || normalized.contains("invalid page in block")
                        || normalized.contains("invalid index")
                        || normalized.contains("contains unexpected zero page")
                        || normalized.contains("zero-filled page")) {
                    return true;
                }
            }
            if (cause.getCause() == cause) {
                break;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** 沿 cause 链取第一个 SQLState（日志里定位「是哪种 SQL 错」的最短路径）。 */
    private static String sqlStateOf(Throwable failure) {
        Throwable cause = failure;
        for (int guard = 0; cause != null && guard < 32; guard++) {
            if (cause instanceof SQLException
                    && ((SQLException) cause).getSQLState() != null) {
                return ((SQLException) cause).getSQLState();
            }
            if (cause.getCause() == cause) {
                break;
            }
            cause = cause.getCause();
        }
        return "-";
    }

    private static String safeMessage(Throwable failure) {
        String message = failure == null ? "" : String.valueOf(failure.getMessage());
        String singleLine = message.replaceAll("\\s+", " ").trim();
        if (singleLine.length() > 240) {
            singleLine = singleLine.substring(0, 240) + "…";
        }
        return InfrastructureSafeText.maskCredentialShaped(singleLine);
    }
}
