package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-22 波10 R188（兵蚁「relatedConnections SQL 无 PgIT」清尾）——静态契约半件：
 * <b>XML 是唯一真相</b>，本类直接读生产 mapper XML 断言 {@code selectPublishedConnectionsBySourceKeys}
 * 的结构锚点（JOIN 形态 / PUBLISHED 锁代际 / 参数绑定 / displayName 提升与回退 / 排序）。
 *
 * <p>为什么需要它：H2 契约测试执行不到这条 SQL 的语义（{@code ->>} 是 PG 方言，
 * R168 双库盲区判例——H2 上跑不通的语句在 H2 契约里只能缺席），XML 改坏（删 JOIN、
 * 丢 PUBLISHED 条件、换绑定列）没有任何常规测试会红。语义级（真库跑数据）由
 * {@link RelatedConnectionsPgIT} 承担（需环境变量，常规构建 SKIP）；本类保证
 * 「XML 漂移」在常规构建就可见。
 */
class RelatedConnectionsSqlContractTest {

    /** 读生产 mapper XML 里目标 select 的 SQL 体（注释一并保留——注释是承重语义的一部分）。 */
    private static String mapperSelectBody() throws Exception {
        InputStream in = RelatedConnectionsSqlContractTest.class.getResourceAsStream(
                "/mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml");
        assertNotNull(in, "mapper XML 必须在 classpath（src/main/resources）");
        String xml = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .lines().collect(Collectors.joining("\n"));
        int start = xml.indexOf("select id=\"selectPublishedConnectionsBySourceKeys\"");
        assertTrue(start >= 0, "select id 必须存在（改名等于断链 service 调用点）");
        int from = xml.indexOf('>', start) + 1;
        int end = xml.indexOf("</select>", from);
        return xml.substring(from, end);
    }

    @Test
    void joinsPublishedSnapshotToLockGeneration() throws Exception {
        String sql = mapperSelectBody();
        assertTrue(sql.contains("INNER JOIN infra_connection_snapshot s ON s.id = r.snapshot_id"),
                "必须 join 快照主表（不锁代际会读到 SUPERSEDED 代际里同名连接的旧源坐标）");
        assertTrue(sql.contains("s.status = 'PUBLISHED'"),
                "WHERE 必须锁 PUBLISHED 代际——这是「引用该资源的连接」的语义前提");
    }

    @Test
    void bindsSourceKeysThroughForeachPlaceholders() throws Exception {
        String sql = mapperSelectBody();
        assertTrue(sql.contains("r.connection_source_key IN"),
                "按 connection_source_key 反查（=目录位置 source_key，V14 同域键）");
        assertTrue(sql.contains("<foreach") && sql.contains("#{sourceKey}"),
                "参数绑定必须走 #{sourceKey} 的 foreach 占位（预编译，不拼串）");
    }

    @Test
    void displayNameLiftedFromRecordJsonWithStrongColumnFallback() throws Exception {
        String sql = mapperSelectBody();
        assertTrue(sql.contains("COALESCE(r.record_json ->> 'displayName', r.instance_name, r.data_id)"),
                "name 从 record_json 提升、坏 JSON 行回退 instance_name/data_id 强类型列"
                        + "——name 尽量不空，但 id 才是跳转键（R184 判例）");
    }

    @Test
    void projectsOnlyNonCredentialColumnsInStableOrder() throws Exception {
        String sql = mapperSelectBody();
        assertTrue(sql.contains("r.connection_id AS connection_id")
                        && sql.contains("AS connection_name")
                        && sql.contains("r.provider_type AS provider_type"),
                "投影只有 id/name/provider 三列——反查行不带任何凭据字段（R184 红线）");
        assertTrue(sql.contains("ORDER BY r.connection_id"),
                "ORDER BY connection_id 保出参稳定（幂等呈现）");
    }
}
