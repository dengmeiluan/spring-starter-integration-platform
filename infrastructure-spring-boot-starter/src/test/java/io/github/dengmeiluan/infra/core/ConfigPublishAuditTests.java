package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置发布审计双写（2026-11-21 写侧闭环）：SPI 账照写 + 内置 JDBC 表（H2 验证方言
 * 中立 DDL 与过滤/分页，McpCallAuditStoreTest 同口径）+ console 操作人取自
 * {@link InfrastructureSecurityContext} + 无 DataSource 宿主的诚实降级。
 */
class ConfigPublishAuditTests {

    private static int counter = 0;

    private static DataSource dataSource() {
        counter++;
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:cfg_pub_audit_" + counter
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    @Test
    void jdbcStoreRoundsTripFiltersByCoordinatesAndPaginatesNewestFirst() {
        JdbcConfigPublishAuditStore store = new JdbcConfigPublishAuditStore(dataSource());
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                1000L, "ns-a", "G1", "app.properties", "md5-1", "alice", true, null));
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                2000L, "ns-a", "G1", "app.properties", "md5-2", "bob", false, "PUBLISH_CONFLICT"));
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                3000L, "ns-b", "G1", "app.properties", "md5-3", "carol", true, null));
        store.append(new JdbcConfigPublishAuditStore.PublishAuditRecord(
                4000L, "ns-a", "G2", "other.yaml", null, null, false, "PUBLIC_WRITE_FORBIDDEN"));

        List<JdbcConfigPublishAuditStore.PublishAuditRecord> filtered =
                store.list("ns-a", "G1", "app.properties", 10, 0);
        assertEquals(2, filtered.size(), "坐标三过滤只留 ns-a/G1/app.properties 的两条");
        assertEquals(2000L, filtered.get(0).getAtEpochMs(), "时间倒序（最新在前）");
        assertEquals("bob", filtered.get(0).getOperator());
        assertFalse(filtered.get(0).isSuccess());
        assertEquals("PUBLISH_CONFLICT", filtered.get(0).getReasonCode());

        assertEquals(1, store.list("ns-a", "G1", "app.properties", 1, 0).size(),
                "分页 limit 生效");
        assertEquals(1, store.list("ns-a", "G1", "app.properties", 1, 1).size(),
                "分页 offset 跳过最新一条后剩一条");
        assertEquals("PUBLIC_WRITE_FORBIDDEN", store.list(null, null, null, 10, 0).get(0).getReasonCode(),
                "无过滤 = 全表时间倒序，最新（at=4000 那条红线拒绝记录）在前");
    }

    @Test
    void recordPublishWritesBothSpiAuditAndInternalStoreWithConsoleOperator() {
        InfrastructureAuditLogger logger = mock(InfrastructureAuditLogger.class);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new io.github.dengmeiluan.infra.spi.InfraUser(
                7L, "alice", java.util.Collections.singleton("infra:config:write")));
        InfrastructureConfigPublishAuditService service = new InfrastructureConfigPublishAuditService(
                logger, Optional.of(security), Optional.of(dataSource()));

        assertTrue(service.hasInternalStore(), "有 DataSource → 内置账可用");
        service.recordPublish("ns-a", "G1", "app.properties", "md5-x", true, null);
        service.recordPublish("ns-a", "G1", "app.properties", null, false, "PRODUCTION_PUBLISH_FORBIDDEN");

        // SPI 账照写（兼容宿主审计链，一行不动）
        verify(logger, org.mockito.Mockito.times(2)).audit(any(InfraAuditEvent.class));

        List<JdbcConfigPublishAuditStore.PublishAuditRecord> rows =
                service.listPublishAudit("ns-a", "G1", "app.properties", 10, 0);
        assertEquals(2, rows.size());
        assertEquals("alice", rows.get(0).getOperator(), "失败那条更新 → 时间倒序在前");
        assertEquals("PRODUCTION_PUBLISH_FORBIDDEN", rows.get(0).getReasonCode());
        assertEquals("md5-x", rows.get(1).getContentMd5(), "成功记录只有 md5 摘要（无原文字段可言）");
        assertTrue(rows.get(1).isSuccess());
    }

    @Test
    void withoutDataSourceOnlySpiAuditIsWrittenAndStoreReportsUnavailable() {
        InfrastructureAuditLogger logger = mock(InfrastructureAuditLogger.class);
        InfrastructureConfigPublishAuditService service = new InfrastructureConfigPublishAuditService(
                logger, Optional.<InfrastructureSecurityContext>empty(), Optional.<DataSource>empty());

        assertFalse(service.hasInternalStore(), "无 DataSource → 内置账如实报不可用");
        service.recordPublish("ns-a", "G1", "app.properties", "md5-x", true, null);
        verify(logger).audit(any(InfraAuditEvent.class));
        assertTrue(service.listPublishAudit("ns-a", "G1", "app.properties", 10, 0).isEmpty(),
                "无内置账 → 空列表（查询面据此报「不可用」，不伪造「没发布过」）");
    }
}
