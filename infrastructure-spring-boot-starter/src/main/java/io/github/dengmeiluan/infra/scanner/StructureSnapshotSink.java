package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureSource;

/**
 * 结构快照持久化回调：扫描器在算出结构指纹后调用，把明细（列/索引）写入版本化结构快照表。
 * 解耦扫描器与 Mapper：扫描器只依赖此轻接口，测试用 no-op，生产注入真实实现。
 * catalogOrigin 由实现从注入的 InfrastructureCatalogRuntime 取，扫描器无需关心。
 */
public interface StructureSnapshotSink {

    /**
     * 收集一条物理资源的结构明细快照，批量缓冲，由 {@link #flush()} 一次性提交。
     *
     * @param source 扫描来源（含 environment/provider 等）
     * @param resourceKey 物理资源 key（关联 catalog.resource_key）
     * @param fingerprint 已构造的指纹载体（含列/索引明细，可为 null 表示未采集）
     * @param capturedAt 采集时间
     */
    void collect(InfrastructureSource source, String resourceKey,
                 DatabaseTableStructureFingerprint fingerprint, java.time.Instant capturedAt);

    /**
     * 把本轮扫描缓冲的所有结构快照批量提交（幂等 upsert）。
     * 扫描结束后由调度方调用。
     */
    void flush();
}

