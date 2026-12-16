package io.github.dengmeiluan.infra.core;

import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 配置审计 op_type 列（2026-11-21 波10 DELETE 链）的行为锁：
 * <ul>
 *   <li>新表：CREATE TABLE DDL 自带 op_type，append/list roundtrip 逐值保真；</li>
 *   <li><b>旧表补列</b>（J15 两列 ALTER 判例同款）：建一张**没有** op_type 的旧形态表，
 *       再 new store（启动期 ensureSchema 走 ALTER TABLE ADD COLUMN）——没这列的旧表
 *       会让 INSERT 整体失败、审计被吞掉只留 debug，等于升级后审计静默全丢；</li>
 *   <li>旧行兜底：op_type 为 NULL 的历史行读出为 PUBLISH（DB 旧行不动，读侧兜底——
 *       「补列前的每条流水都是发布」是既定事实，不是猜）；</li>
 *   <li>写入侧兜底：opType 传 null 落库为 PUBLISH（防御式，与读侧同值）。</li>
 * </ul>
 * H2 内存库验方言中立 DDL（ConfigPublishAuditTests 同口径）。
 */
public class ConfigDeleteAuditTests {

    private static int counter = 0;

    private static DataSource dataSource() {
        counter++;
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:cfg_del_audit_" + counter
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    @Test
    public void newTableRoundTripsOpTypeForBothPublishAndDelete() {
        DataSource dataSource = dataSource();
        JdbcConfigPublishAuditStore store = new JdbcConfigPublishAuditStore(dataSource);

        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                1000L, "ns-a", "G1", "app.properties", "md5-1", "alice", true, null,
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH));
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                2000L, "ns-a", "G1", "app.properties", "md5-2", "bob", true, null,
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE));

        List<JdbcConfigPublishAuditStore.PublishAuditRecord> rows =
                store.list("ns-a", "G1", "app.properties", 10, 0);
        assertEquals("两条都要回来", 2, rows.size());
        assertEquals("DELETE 在前（时间倒序）",
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE,
                rows.get(0).getOpType());
        assertEquals("PUBLISH 在后",
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH,
                rows.get(1).getOpType());
    }

    @Test
    public void legacyTableWithoutOpTypeColumnIsAlteredOnStartupAndStaysQueryable() throws Exception {
        DataSource dataSource = dataSource();
        // 先手工建一张**旧形态**表（波10 加列之前的 DDL：九列、无 op_type）
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE infra_config_publish_audit ("
                    + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
                    + "at_ms BIGINT NOT NULL,"
                    + "namespace_id VARCHAR(128),"
                    + "group_name VARCHAR(128),"
                    + "data_id VARCHAR(256),"
                    + "content_md5 VARCHAR(64),"
                    + "operator VARCHAR(128),"
                    + "success BOOLEAN,"
                    + "reason_code VARCHAR(64))");
            // 再插一条旧行（op_type 缺席=历史流水）
            statement.execute("INSERT INTO infra_config_publish_audit"
                    + " (id, at_ms, namespace_id, group_name, data_id, content_md5, operator, success, reason_code)"
                    + " VALUES ('legacy-1', 500, 'ns-old', 'G1', 'old.properties', 'md5-old', 'carol', TRUE, NULL)");
        }

        // 启动期 ensureSchema：CREATE TABLE IF NOT EXISTS 不动已存在的旧表，
        // 补列只能靠 ALTER TABLE ADD COLUMN（J15 判例）。构造即触发，失败=旧宿主升级即丢审计。
        JdbcConfigPublishAuditStore store = new JdbcConfigPublishAuditStore(dataSource);

        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                900L, "ns-old", "G1", "old.properties", "md5-new", "dave", false,
                "DELETE_CONFLICT", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE));

        List<JdbcConfigPublishAuditStore.PublishAuditRecord> rows =
                store.list("ns-old", "G1", "old.properties", 10, 0);
        assertEquals("补列后新旧行同表可查", 2, rows.size());
        assertEquals("新行 opType 保真",
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE,
                rows.get(0).getOpType());
        assertEquals("旧行（列 NULL）读侧兜底为 PUBLISH——补列前的流水都是发布，这是事实不是猜",
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH,
                rows.get(1).getOpType());
    }

    @Test
    public void nullOpTypeIsWrittenAsPublishFallback() {
        JdbcConfigPublishAuditStore store = new JdbcConfigPublishAuditStore(dataSource());

        // 旧构造器（九参，不带 opType）＝兼容形态：落库兜底 PUBLISH
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                100L, "ns-a", "G1", "a.properties", "md5-a", "alice", true, null));
        // 显式 null（防御式）：同样兜底，绝不落 NULL 让读侧出现第三种语义
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                200L, "ns-a", "G1", "a.properties", "md5-b", "bob", true, null, null));

        List<JdbcConfigPublishAuditStore.PublishAuditRecord> rows =
                store.list("ns-a", "G1", "a.properties", 10, 0);
        assertEquals("两条都兜底为 PUBLISH",
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH,
                rows.get(0).getOpType());
        assertEquals("旧构造器兜底为 PUBLISH",
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH,
                rows.get(1).getOpType());
    }

    @Test
    public void spiAuditCarriesDistinctActionAndUrlPerOpType() {
        // SPI 账（INTERNAL 事件）必须按 opType 区分 action/url——宿主审计链按 action
        // 聚合时「发布」与「删除」混在一个 action 里，删配置这种高危操作会被稀释看不见
        io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger logger =
                org.mockito.Mockito.mock(io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger.class);
        InfrastructureConfigPublishAuditService service = new InfrastructureConfigPublishAuditService(
                logger, java.util.Optional.empty(), java.util.Optional.empty());

        service.recordPublish("ns-a", "G1", "app.properties", "md5-1", true, null,
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
        service.recordPublish("ns-a", "G1", "app.properties", null, false,
                "PRODUCTION_DELETE_FORBIDDEN", InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
        // 旧六参形态（兼容面）：语义恒 PUBLISH
        service.recordPublish("ns-a", "G1", "app.properties", "md5-2", true, null);

        org.mockito.ArgumentCaptor<io.github.dengmeiluan.infra.spi.InfraAuditEvent> captor =
                org.mockito.ArgumentCaptor.forClass(io.github.dengmeiluan.infra.spi.InfraAuditEvent.class);
        org.mockito.Mockito.verify(logger, org.mockito.Mockito.times(3)).audit(captor.capture());
        List<io.github.dengmeiluan.infra.spi.InfraAuditEvent> events = captor.getAllValues();
        assertTrue("DELETE 失败事件的 action=CONFIG_DELETE、resource 带 config-delete，实际="
                        + events.get(0).getAction() + "/" + events.get(0).getResource(),
                "CONFIG_DELETE".equals(events.get(0).getAction())
                        && events.get(0).getResource().contains("config-delete"));
        assertTrue("DELETE 事件的 url=/delete（REST 面真实路径），实际=" + events.get(1).getUrl(),
                events.get(1).getUrl().endsWith("/delete"));
        assertTrue("六参兼容形态 action=CONFIG_PUBLISH（不因重载漂移），实际="
                        + events.get(2).getAction(),
                "CONFIG_PUBLISH".equals(events.get(2).getAction())
                        && events.get(2).getUrl().endsWith("/publish"));
    }
}
