package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 逻辑资源组内存快照（D1）：检索侧的唯一事实源。
 *
 * <p>语义锁（InfrastructureLogicalGroupSnapshotStoreTest）：</p>
 * <ul>
 *   <li>惰性加载 + 命中缓存：一次加载服务多次读取，不反复全量打 DB；</li>
 *   <li>invalidate() 触发下次读取时重载（reconcile 双写后由 maintenance 调用）；</li>
 *   <li>超限（&gt; maxGroups）→ empty：调用方降级 SQL 直查，判定被记住（不反复加载放大故障）；</li>
 *   <li>加载异常 → 保留旧快照继续服务（stale-while-error）；首次即失败 → empty 降级。</li>
 * </ul>
 *
 * <p>2.0.0：memory-search-enabled 开关移除，投影维护链随 starter 无条件装配
 * （漏配开关导致投影永不维护、搜索恒空的部署风险一并消除）。</p>
 */
@Component
public class InfrastructureLogicalGroupSnapshotStore {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureLogicalGroupSnapshotStore.class);

    /** 内存快照：组行不可变清单 + 版本号（观测/调试）+ 加载时刻。 */
    public static final class Snapshot {
        private final long version;
        private final List<InfrastructureResourceLogicalGroup> groups;
        private final Instant loadedAt;

        Snapshot(long version, List<InfrastructureResourceLogicalGroup> groups, Instant loadedAt) {
            this.version = version;
            this.groups = Collections.unmodifiableList(groups);
            this.loadedAt = loadedAt;
        }

        public long getVersion() {
            return version;
        }

        public List<InfrastructureResourceLogicalGroup> getGroups() {
            return groups;
        }

        public Instant getLoadedAt() {
            return loadedAt;
        }
    }

    private final InfrastructureResourceLogicalGroupMapper groupMapper;
    private final InfrastructureCatalogRuntime runtime;
    private final Clock clock;
    private final int maxGroups;
    private final AtomicLong version = new AtomicLong();

    private volatile Snapshot current;
    private volatile boolean dirty = true;
    private volatile boolean overLimit;

    @Autowired
    public InfrastructureLogicalGroupSnapshotStore(
            InfrastructureResourceLogicalGroupMapper groupMapper,
            InfrastructureCatalogRuntime runtime,
            Clock clock,
            InfrastructureModuleProperties properties) {
        this(groupMapper, runtime, clock, maxGroupsOf(properties));
    }

    InfrastructureLogicalGroupSnapshotStore(
            InfrastructureResourceLogicalGroupMapper groupMapper,
            InfrastructureCatalogRuntime runtime,
            Clock clock,
            int maxGroups) {
        if (groupMapper == null || runtime == null || clock == null || maxGroups <= 0) {
            throw new IllegalArgumentException("Logical group snapshot dependencies are required");
        }
        this.groupMapper = groupMapper;
        this.runtime = runtime;
        this.clock = clock;
        this.maxGroups = maxGroups;
    }

    public Optional<Snapshot> snapshot() {
        if (!dirty) {
            return overLimit ? Optional.empty() : Optional.ofNullable(current);
        }
        synchronized (this) {
            if (dirty) {
                reload();
            }
            return overLimit ? Optional.empty() : Optional.ofNullable(current);
        }
    }

    /** 双写完成后由 InfrastructureLogicalGroupMaintenanceService 调用：下次读取触发重载。 */
    public void invalidate() {
        dirty = true;
    }

    private void reload() {
        List<InfrastructureResourceLogicalGroup> groups;
        try {
            groups = groupMapper.selectAllByOrigin(runtime.origin());
        } catch (RuntimeException exception) {
            // 保留旧快照继续服务（stale-while-error）；本次标记已消费，下轮 invalidate 再试
            dirty = false;
            log.error("[LOGICAL-GROUP] snapshot load failed, serving previous snapshot");
            return;
        }
        if (groups == null) {
            dirty = false;
            log.error("[LOGICAL-GROUP] snapshot load returned null, serving previous snapshot");
            return;
        }
        if (groups.size() > maxGroups) {
            overLimit = true;
            dirty = false;
            log.warn("[LOGICAL-GROUP] snapshot rows={} exceeds maxGroups={}, memory search disabled",
                    groups.size(), maxGroups);
            return;
        }
        overLimit = false;
        current = new Snapshot(version.incrementAndGet(), groups, clock.instant());
        dirty = false;
        log.info("[LOGICAL-GROUP] snapshot loaded origin={} groups={} version={}",
                runtime.origin(), groups.size(), current.getVersion());
    }

    private static int maxGroupsOf(InfrastructureModuleProperties properties) {
        if (properties == null || properties.getResourceCatalog() == null) {
            throw new IllegalArgumentException("Infrastructure properties are required");
        }
        return properties.getResourceCatalog().getMemorySearchMaxGroups();
    }
}
