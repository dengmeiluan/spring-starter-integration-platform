package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 快照表底座加固：连接快照记录保留最新 keepLatestSnapshots 个快照对应的记录，
 * 结构快照按 catalog_origin + resource_key 保留最新 keepStructureVersions 个
 * schema_version。快照主表（infra_connection_snapshot）不在本服务删除范围内。
 * selectExpiredSnapshotIds 只考虑已发布快照（published_at is not null），
 * 在途 BUILDING 快照的 records 不在本保留策略清理范围。
 * 所有删除按 cleanupBatchSize 分批，单批失败仅告警并继续/终止当前阶段，
 * 绝不向上抛出阻断调度。
 */
@Service
public class InfrastructureSnapshotRetentionService {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureSnapshotRetentionService.class);
    /** 2.0.211：阶段级短重试——共享库的停摆常是数秒级突发，单次选择失败不代表本轮必败。 */
    private static final int PHASE_ATTEMPTS = 2;
    /** 实例字段（非 final）：单测可置 0 避免等待；运行时默认 15s。 */
    private long phaseRetryDelayMillis = 15_000L;

    private final InfrastructureConnectionSnapshotMapper connectionSnapshotMapper;
    private final InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper;
    private final InfrastructureModuleProperties.Snapshots snapshotProperties;
    /** 可选（2.0.190）：facet 值域随快照版本累积，保留窗口外的旧版本一并清理。 */
    private final InfrastructureFacetValueMapper facetValueMapper;
    /**
     * 2.0.210：结构快照保留选择是全表窗口排序，连接级 5s 超时下必失败。把该阶段放进
     * 维护事务并 SET LOCAL 120s（仅事务内生效，与 catalog 维护路径同判例）。
     * 可缺省（单测/精简宿主）——缺省时退回原直连路径。
     */
    @Autowired(required = false)
    @Qualifier(InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
    private TransactionTemplate maintenanceTransactionTemplate;

    public InfrastructureSnapshotRetentionService(
            InfrastructureConnectionSnapshotMapper connectionSnapshotMapper,
            InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper,
            InfrastructureModuleProperties infrastructureProperties) {
        this(connectionSnapshotMapper, structureSnapshotMapper, null, infrastructureProperties);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public InfrastructureSnapshotRetentionService(
            InfrastructureConnectionSnapshotMapper connectionSnapshotMapper,
            InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper,
            InfrastructureFacetValueMapper facetValueMapper,
            InfrastructureModuleProperties infrastructureProperties) {
        if (connectionSnapshotMapper == null || structureSnapshotMapper == null
                || infrastructureProperties == null
                || infrastructureProperties.getSnapshots() == null) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot retention dependencies are required");
        }
        this.connectionSnapshotMapper = connectionSnapshotMapper;
        this.structureSnapshotMapper = structureSnapshotMapper;
        this.facetValueMapper = facetValueMapper;
        this.snapshotProperties = infrastructureProperties.getSnapshots();
        this.snapshotProperties.validate();
    }

    public void cleanup(Instant now) {
        if (now == null) {
            return;
        }
        snapshotProperties.validate();
        /* 2.0.194：先便宜后昂贵——12:05 生产首跑实测，record 大删除（54,943 行）
           把同一轮后续的 facet/结构清理全部挤进 5s 超时。重排为 facet → structure →
           record：廉价阶段先落地，最重的 record 删除放最后（失败也幂等，下一小时再来）。
           2.0.211：每个阶段失败（多为 5s 选择超时）在 15s 后重试一次。
           2.0.212：facet（最廉价阶段）两试仍败＝数据面整体不可用（连接被拒/全超时），
           本轮短路其余阶段——避免对着同一堵墙再跑 8 次建连与超时。 */
        if (!runPhase("facet", this::cleanupFacetValues)) {
            log.info("Infrastructure snapshot retention skipped remaining phases "
                    + "(data store unavailable)");
            return;
        }
        runPhase("structure", this::cleanupStructureSnapshots);
        runPhase("record", this::cleanupConnectionSnapshotRecords);
    }

    /** @return 阶段是否成功（两试皆败返回 false，供调用方决定短路）。 */
    private boolean runPhase(String phase, java.util.function.BooleanSupplier action) {
        for (int attempt = 1; attempt <= PHASE_ATTEMPTS; attempt++) {
            if (action.getAsBoolean()) {
                return true;
            }
            if (attempt < PHASE_ATTEMPTS) {
                try {
                    Thread.sleep(phaseRetryDelayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        log.warn("Infrastructure snapshot retention phase failed after {} attempts: {}",
                PHASE_ATTEMPTS, phase);
        return false;
    }

    private boolean cleanupConnectionSnapshotRecords() {
        List<Long> snapshotIds;
        try {
            snapshotIds = connectionSnapshotMapper.selectExpiredSnapshotIds(
                    snapshotProperties.getKeepLatestSnapshots());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure snapshot retention snapshot selection failed");
            return false;
        }
        if (snapshotIds == null || snapshotIds.isEmpty()) {
            return true;
        }
        int batchSize = snapshotProperties.getCleanupBatchSize();
        int deletedRecords = 0;
        for (int from = 0; from < snapshotIds.size(); from += batchSize) {
            List<Long> batch = new ArrayList<>(snapshotIds.subList(
                    from, Math.min(from + batchSize, snapshotIds.size())));
            try {
                deletedRecords += connectionSnapshotMapper.deleteRecordsBySnapshotIds(batch);
            } catch (RuntimeException ignored) {
                log.warn("Infrastructure snapshot record retention batch delete failed");
            }
        }
        if (deletedRecords > 0) {
            log.info("Infrastructure snapshot record retention deleted {} records",
                    deletedRecords);
        }
        return true;
    }

    /**
     * facet 值域保留（2.0.190）：旧快照版本的 facet 行此前永不删除——生产实测
     * 19 万行/87MB，并按「每次发布 × 12 维度」线性增长。按保留窗口批量删。
     * 失败只告警（下次周期再试），绝不阻断调度。
     */
    private boolean cleanupFacetValues() {
        if (facetValueMapper == null) {
            return true;
        }
        List<String> versions;
        try {
            versions = connectionSnapshotMapper.selectExpiredSnapshotVersions(
                    snapshotProperties.getKeepLatestSnapshots());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure facet retention version selection failed");
            return false;
        }
        if (versions == null || versions.isEmpty()) {
            return true;
        }
        int batchSize = snapshotProperties.getCleanupBatchSize();
        int deleted = 0;
        for (int from = 0; from < versions.size(); from += batchSize) {
            List<String> batch = new ArrayList<>(versions.subList(
                    from, Math.min(from + batchSize, versions.size())));
            try {
                deleted += facetValueMapper.deleteBySnapshotVersions(batch);
            } catch (RuntimeException ignored) {
                log.warn("Infrastructure facet retention batch delete failed");
            }
        }
        if (deleted > 0) {
            log.info("Infrastructure facet value retention deleted {} rows", deleted);
        }
        return true;
    }

    private boolean cleanupStructureSnapshots() {
        if (maintenanceTransactionTemplate == null) {
            return doCleanupStructureSnapshots();
        }
        try {
            Boolean ok = maintenanceTransactionTemplate.execute(status -> {
                structureSnapshotMapper.setMaintenanceStatementTimeout();
                return Boolean.valueOf(doCleanupStructureSnapshots());
            });
            return !Boolean.FALSE.equals(ok);
        } catch (RuntimeException failure) {
            log.warn("Infrastructure structure snapshot retention transaction failed: {}: {}",
                    failure.getClass().getSimpleName(), rootCauseSummary(failure));
            return false;
        }
    }

    private boolean doCleanupStructureSnapshots() {
        int deletedStructures = 0;
        while (true) {
            List<Long> ids;
            try {
                ids = structureSnapshotMapper.selectObsoleteStructureIds(
                        snapshotProperties.getKeepStructureVersions(),
                        snapshotProperties.getCleanupBatchSize());
            } catch (RuntimeException failure) {
                log.warn("Infrastructure structure snapshot retention selection failed: {}: {}",
                        failure.getClass().getSimpleName(), rootCauseSummary(failure));
                return false;
            }
            if (ids == null || ids.isEmpty()) {
                break;
            }
            try {
                deletedStructures += structureSnapshotMapper.deleteStructureByIds(ids);
            } catch (RuntimeException ignored) {
                // The same ids would be selected again on the next iteration, so a
                // failed delete must stop the loop instead of retrying forever.
                log.warn("Infrastructure structure snapshot retention batch delete failed");
                break;
            }
            if (ids.size() < snapshotProperties.getCleanupBatchSize()) {
                break;
            }
        }
        if (deletedStructures > 0) {
            log.info("Infrastructure structure snapshot retention deleted {} rows",
                    deletedStructures);
        }
        return true;
    }

    /**
     * 最深 cause 的摘要（2.0.220）：MyBatis 顶层异常消息里带 SQL，不能整条打日志；
     * 底层 PSQLException 的消息（如 "canceling statement due to statement timeout" /
     * 连接断开原因）才是排障需要的那一行。上限 180 字符、换行折平。
     */
    static String rootCauseSummary(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        if (message == null) {
            return "(no message)";
        }
        String flat = message.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= 180 ? flat : flat.substring(0, 180) + "…";
    }
}
