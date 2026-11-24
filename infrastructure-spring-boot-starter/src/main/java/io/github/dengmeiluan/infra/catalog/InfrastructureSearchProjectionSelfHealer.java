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

import java.sql.SQLException;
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
     * 探针：一次轻量计数读。成功即健康；仅当失败特征是存储损坏才自愈。
     *
     * @return true = 本次执行了重建
     */
    public boolean probeAndHeal(String trigger) {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return false;
        }
        try {
            docMapper.countByOrigin(runtime.origin());
            return false;
        } catch (RuntimeException probeFailure) {
            if (!isStorageCorruption(probeFailure)) {
                log.debug("[Infra] 检索投影探针失败（非存储损坏，不自愈）：{}",
                        safeMessage(probeFailure));
                return false;
            }
            return heal(trigger, probeFailure);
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
        log.warn("[Infra] 检索投影存储损坏（{}）：{} —— 开始 TRUNCATE+重灌自愈",
                trigger, safeMessage(probeFailure));
        try {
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

    private static String safeMessage(Throwable failure) {
        String message = failure == null ? "" : String.valueOf(failure.getMessage());
        String singleLine = message.replaceAll("\\s+", " ").trim();
        if (singleLine.length() > 240) {
            singleLine = singleLine.substring(0, 240) + "…";
        }
        return InfrastructureSafeText.maskCredentialShaped(singleLine);
    }
}
