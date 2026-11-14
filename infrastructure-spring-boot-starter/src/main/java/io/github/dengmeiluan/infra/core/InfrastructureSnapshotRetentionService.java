package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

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

    private final InfrastructureConnectionSnapshotMapper connectionSnapshotMapper;
    private final InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper;
    private final InfrastructureModuleProperties.Snapshots snapshotProperties;

    public InfrastructureSnapshotRetentionService(
            InfrastructureConnectionSnapshotMapper connectionSnapshotMapper,
            InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper,
            InfrastructureModuleProperties infrastructureProperties) {
        if (connectionSnapshotMapper == null || structureSnapshotMapper == null
                || infrastructureProperties == null
                || infrastructureProperties.getSnapshots() == null) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot retention dependencies are required");
        }
        this.connectionSnapshotMapper = connectionSnapshotMapper;
        this.structureSnapshotMapper = structureSnapshotMapper;
        this.snapshotProperties = infrastructureProperties.getSnapshots();
        this.snapshotProperties.validate();
    }

    public void cleanup(Instant now) {
        if (now == null) {
            return;
        }
        snapshotProperties.validate();
        cleanupConnectionSnapshotRecords();
        cleanupStructureSnapshots();
    }

    private void cleanupConnectionSnapshotRecords() {
        List<Long> snapshotIds;
        try {
            snapshotIds = connectionSnapshotMapper.selectExpiredSnapshotIds(
                    snapshotProperties.getKeepLatestSnapshots());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure snapshot retention snapshot selection failed");
            return;
        }
        if (snapshotIds == null || snapshotIds.isEmpty()) {
            return;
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
    }

    private void cleanupStructureSnapshots() {
        int deletedStructures = 0;
        while (true) {
            List<Long> ids;
            try {
                ids = structureSnapshotMapper.selectObsoleteStructureIds(
                        snapshotProperties.getKeepStructureVersions(),
                        snapshotProperties.getCleanupBatchSize());
            } catch (RuntimeException ignored) {
                log.warn("Infrastructure structure snapshot retention selection failed");
                break;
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
    }
}
