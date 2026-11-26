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
    /**
     * 维护路径超时豁免（2.0.210）：结构快照保留选择是全表窗口排序，生产 5s 连接级
     * statement_timeout 下每轮必失败（facet/record 同轮成功可证非冻结）。仅在调用方
     * 事务内生效（SET LOCAL），检索读路径仍受 5s 保护——与 catalog 维护路径同判例。
     */
    void setMaintenanceStatementTimeout();

    List<Long> selectObsoleteStructureIds(@Param("keepVersions") int keepVersions,
                                          @Param("batchSize") int batchSize);

    /**
     * 按 id 批量删除结构快照。
     */
    int deleteStructureByIds(@Param("ids") List<Long> ids);
}
