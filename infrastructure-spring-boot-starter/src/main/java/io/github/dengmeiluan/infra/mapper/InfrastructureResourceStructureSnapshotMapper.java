package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceStructureSnapshot;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface InfrastructureResourceStructureSnapshotMapper {

    /**
     * 幂等批量写入结构快照（按 catalog_origin + resource_key + schema_version 唯一）。
     * 同一 resource_key 重扫时更新最新结构，schema_version 保持当前。
     */
    int upsertBatch(@Param("records") List<InfrastructureResourceStructureSnapshot> records);

    /**
     * 按物理资源 resource_key 查询最新结构快照（归并与详情均会用到）。
     */
    List<InfrastructureResourceStructureSnapshot> selectByResourceKey(
            @Param("catalogOrigin") String catalogOrigin,
            @Param("resourceKey") String resourceKey);

    /**
     * 每个 catalog_origin + resource_key 只保留最新 keepVersions 个 schema_version，
     * 返回超出部分的快照 id（单批不超过 batchSize，调用方循环直至清空）。
     */
    List<Long> selectObsoleteStructureIds(@Param("keepVersions") int keepVersions,
                                          @Param("batchSize") int batchSize);

    /**
     * 按 id 批量删除结构快照。
     */
    int deleteStructureByIds(@Param("ids") List<Long> ids);
}
