package io.github.dengmeiluan.infra.entity;

import lombok.Data;

/**
 * 连接列表读侧的计数投影：一行 = 一个 connectionId 及其归属资源数。
 *
 * <p>为什么不复用 {@link InfrastructureConnectionResourceCount}：那个实体是
 * 物化表的行（键是 {@code connection_source_key}），而列表侧手上只有
 * {@code connectionId}——两者不是同一个键，且不可互推：
 * {@code connectionId = "infra-" + sha256(sourceKey, instanceName, namespace,
 * configFormat, category, productType)}（{@code DefaultInfrastructureConnectionResolver}），
 * 是单向摘要，且**一个 source 可以对应多条连接**。
 * 映射只能由 {@code infra_connection_snapshot_record}（同时持有两个键）在 SQL 侧给出。</p>
 *
 * <p>把 connectionId 硬塞进物化表实体会让
 * {@code ConnectionResourceCountMigrationTest#everyEntityFieldHasAColumnDeclaredInTheMigration}
 * 变红——那条断言是对的：表上确实没有这一列。</p>
 */
@Data
public class InfrastructureConnectionResourceCountProjection {
    private String connectionId;
    private Long resourceCount;
}
