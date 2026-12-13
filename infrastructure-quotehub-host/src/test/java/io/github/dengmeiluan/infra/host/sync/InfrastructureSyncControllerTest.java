package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;

import javax.sql.DataSource;
import java.sql.SQLException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 /internal/sync/** Fail-Closed IP 白名单（早于令牌校验）、403 拒绝与成功凭据拉取安全审计，
 * 且绝不泄露密码或同步令牌。
 */
class InfrastructureSyncControllerTest {

    private static final String SYNC_TOKEN = "super-secret-sync-token-2026";
    private static final String FIVE_PROD_IPS = "127.0.0.1,::1,172.16.100.248,139.196.51.46,172.16.21.230";

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    private static InfraSecurityAuditService auditService() {
        InfrastructureAuditProperties props = new InfrastructureAuditProperties();
        props.setHmacKey("task5-sync-hmac-key");
        return new InfraSecurityAuditService(
                new InMemoryInfraSecurityAuditStore(),
                new InfrastructureAuditDigestService(props),
                new McpProperties(),
                null);
    }

    private static MockHttpServletRequest req(String uri, String remoteAddr, String xff) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRemoteAddr(remoteAddr);
        if (xff != null) {
            request.addHeader("X-Forwarded-For", xff);
        }
        return request;
    }

    @SuppressWarnings("unchecked")
    private static RedisTemplate<String, Object> healthyRedis() {
        RedisTemplate<String, Object> redis = (RedisTemplate<String, Object>) mock(RedisTemplate.class);
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        RedisConnection conn = mock(RedisConnection.class);
        when(redis.getConnectionFactory()).thenReturn(factory);
        when(factory.getConnection()).thenReturn(conn);
        when(conn.ping()).thenReturn("PONG");
        return redis;
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordsAuditOn403DenialsAndSuccessfulCredentialPullsWithoutLeakingSecrets() {
        EsConnectionSyncService esSync = mock(EsConnectionSyncService.class);
        MysqlConnectionSyncService mysqlSync = mock(MysqlConnectionSyncService.class);
        List<InfraAuditEvent> events = new ArrayList<InfraAuditEvent>();
        InfrastructureAuditLogger logger = events::add;

        InfrastructureSyncController controller = new InfrastructureSyncController(
                esSync,
                mysqlSync,
                mock(JdbcTemplate.class),
                (RedisTemplate<String, Object>) mock(RedisTemplate.class),
                providerOf(mock(InfrastructureConnectionService.class)),
                providerOf(logger),
                providerOf((InfraSecurityAuditService) null),
                SYNC_TOKEN);

        // 1) 403 拒绝（错误 token）：记录拒绝审计且绝不含令牌明文
        ResponseEntity<Map<String, Object>> esDenied = controller.esConnections(
                "wrong-sync-token-xyz", req("/internal/sync/es-connections", "127.0.0.1", null));
        assertEquals(403, esDenied.getStatusCodeValue());

        ResponseEntity<Map<String, Object>> mysqlDenied = controller.mysqlConnection(
                "wrong-sync-token-xyz", "polar_conn", "prod",
                req("/internal/sync/mysql-connection", "127.0.0.1", null));
        assertEquals(403, mysqlDenied.getStatusCodeValue());

        // 2) 成功拉取 ES 连接与 MySQL 连接：记录成功审计且绝不含密码或令牌
        EsConnectionSyncItem esItem = new EsConnectionSyncItem();
        esItem.setConnectionId("es-1");
        esItem.setPassword("EsRawPassword!99");
        when(esSync.listEsConnections()).thenReturn(Collections.singletonList(esItem));

        MysqlConnectionSyncItem mysqlItem = new MysqlConnectionSyncItem();
        mysqlItem.setConnectionId("mysql-1");
        mysqlItem.setEnv("prod");
        mysqlItem.setUsername("ro_prod");
        mysqlItem.setPassword("MysqlRawPassword!88");
        when(mysqlSync.resolve("polar_conn", "prod")).thenReturn(mysqlItem);

        ResponseEntity<Map<String, Object>> esOk = controller.esConnections(
                SYNC_TOKEN, req("/internal/sync/es-connections", "127.0.0.1", null));
        assertEquals(200, esOk.getStatusCodeValue());
        assertTrue(String.valueOf(esOk.getHeaders().getCacheControl()).contains("no-store"));
        assertEquals("no-cache", esOk.getHeaders().getPragma());

        ResponseEntity<Map<String, Object>> mysqlOk = controller.mysqlConnection(
                SYNC_TOKEN, "polar_conn", "prod",
                req("/internal/sync/mysql-connection", "127.0.0.1", null));
        assertEquals(200, mysqlOk.getStatusCodeValue());
        assertTrue(String.valueOf(mysqlOk.getHeaders().getCacheControl()).contains("no-store"));
        assertEquals("no-cache", mysqlOk.getHeaders().getPragma());

        assertEquals(4, events.size());
        assertEquals("INTERNAL_SYNC_ES_CONNECTIONS_DENIED", events.get(0).getAction());
        assertFalse(events.get(0).isSuccess());
        assertEquals("INTERNAL_SYNC_MYSQL_CONNECTION_DENIED", events.get(1).getAction());
        assertFalse(events.get(1).isSuccess());
        assertEquals("INTERNAL_SYNC_ES_CONNECTIONS", events.get(2).getAction());
        assertTrue(events.get(2).isSuccess());
        assertEquals("INTERNAL_SYNC_MYSQL_CONNECTION", events.get(3).getAction());
        assertTrue(events.get(3).isSuccess());

        for (InfraAuditEvent ev : events) {
            String combined = String.valueOf(ev.getResource()) + "|" + String.valueOf(ev.getErrorMsg());
            assertFalse(combined.contains(SYNC_TOKEN), "审计不得包含真实同步令牌");
            assertFalse(combined.contains("wrong-sync-token-xyz"), "审计不得包含客户端传入令牌");
            assertFalse(combined.contains("EsRawPassword!99"), "审计不得包含 ES 密码");
            assertFalse(combined.contains("MysqlRawPassword!88"), "审计不得包含 MySQL 密码");
        }
    }

    @Test
    void emptySyncAllowedCidrsFailsClosedOnAllThreeEndpointsEvenWithValidTokenAndLoopback() {
        EsConnectionSyncService esSync = mock(EsConnectionSyncService.class);
        MysqlConnectionSyncService mysqlSync = mock(MysqlConnectionSyncService.class);
        InfraSecurityAuditService audit = auditService();

        InfrastructureSyncController controller = new InfrastructureSyncController(
                esSync,
                mysqlSync,
                mock(JdbcTemplate.class),
                healthyRedis(),
                providerOf(mock(InfrastructureConnectionService.class)),
                providerOf((InfrastructureAuditLogger) null),
                providerOf(audit),
                SYNC_TOKEN,
                "",
                "127.0.0.1,::1");

        ResponseEntity<Map<String, Object>> esResp = controller.esConnections(
                SYNC_TOKEN, req("/internal/sync/es-connections", "127.0.0.1", null));
        assertEquals(403, esResp.getStatusCodeValue());
        assertEquals("no-store", esResp.getHeaders().getCacheControl());
        assertEquals("INTERNAL_SYNC_IP_DENIED", esResp.getBody().get("errorCode"));

        ResponseEntity<Map<String, Object>> mysqlResp = controller.mysqlConnection(
                SYNC_TOKEN, "polar_conn", "prod",
                req("/internal/sync/mysql-connection", "127.0.0.1", null));
        assertEquals(403, mysqlResp.getStatusCodeValue());
        assertEquals("INTERNAL_SYNC_IP_DENIED", mysqlResp.getBody().get("errorCode"));

        ResponseEntity<Map<String, Object>> healthResp = controller.health(
                req("/internal/sync/health", "127.0.0.1", null));
        assertEquals(403, healthResp.getStatusCodeValue());
        assertEquals("INTERNAL_SYNC_IP_DENIED", healthResp.getBody().get("errorCode"));

        verify(esSync, never()).listEsConnections();
        verify(mysqlSync, never()).resolve(anyString(), anyString());

        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED);
        List<InfraSecurityAuditRecord> rows = audit.query(filter);
        assertEquals(3, rows.size());
        for (InfraSecurityAuditRecord row : rows) {
            assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, row.getRiskLevel());
            assertEquals(InfraSecurityAuditRecord.CHANNEL_SYSTEM, row.getChannel());
            assertEquals(InfraSecurityAuditRecord.ACTOR_MACHINE, row.getActorType());
            assertTrue(audit.verifyIntegrity(row));
        }
    }

    @Test
    void enforcesFiveProdIpsAndBlocksSpoofedXffBeforeTokenCheck() {
        EsConnectionSyncService esSync = mock(EsConnectionSyncService.class);
        MysqlConnectionSyncService mysqlSync = mock(MysqlConnectionSyncService.class);
        when(esSync.listEsConnections()).thenReturn(Collections.<EsConnectionSyncItem>emptyList());
        when(mysqlSync.resolve("polar_conn", "prod")).thenReturn(new MysqlConnectionSyncItem());
        InfraSecurityAuditService audit = auditService();

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(Integer.valueOf(1));

        InfrastructureSyncController controller = new InfrastructureSyncController(
                esSync,
                mysqlSync,
                jdbc,
                healthyRedis(),
                providerOf(mock(InfrastructureConnectionService.class)),
                providerOf((InfrastructureAuditLogger) null),
                providerOf(audit),
                SYNC_TOKEN,
                FIVE_PROD_IPS,
                "127.0.0.1,::1");

        // 1) 放行：0:0:0:0:0:0:0:1、127.0.0.1、172.16.21.230（所有 200 响应均须带 Cache-Control: no-store）
        ResponseEntity<Map<String, Object>> es200 = controller.esConnections(
                SYNC_TOKEN, req("/internal/sync/es-connections", "0:0:0:0:0:0:0:1", null));
        assertEquals(200, es200.getStatusCodeValue());
        assertTrue(String.valueOf(es200.getHeaders().getCacheControl()).contains("no-store"));
        ResponseEntity<Map<String, Object>> mysql200 = controller.mysqlConnection(
                SYNC_TOKEN, "polar_conn", "prod",
                req("/internal/sync/mysql-connection", "127.0.0.1", "172.16.21.230"));
        assertEquals(200, mysql200.getStatusCodeValue());
        assertTrue(String.valueOf(mysql200.getHeaders().getCacheControl()).contains("no-store"));
        ResponseEntity<Map<String, Object>> health200 = controller.health(
                req("/internal/sync/health", "172.16.21.230", null));
        assertEquals(200, health200.getStatusCodeValue());
        assertTrue(String.valueOf(health200.getHeaders().getCacheControl()).contains("no-store"));
        assertEquals("no-cache", health200.getHeaders().getPragma());

        // 2) 未登记直连 IP 192.168.10.59 即使携带正确令牌也 403
        assertEquals(403, controller.esConnections(
                SYNC_TOKEN, req("/internal/sync/es-connections", "192.168.10.59", null)).getStatusCodeValue());

        // 3) 经可信代理伪造 XFF: 127.0.0.1, 192.168.10.175 -> 403 + xffSpoofSuspected=true + CRITICAL
        ResponseEntity<Map<String, Object>> spoofEs = controller.esConnections(
                SYNC_TOKEN, req("/internal/sync/es-connections", "127.0.0.1", "127.0.0.1, 192.168.10.175"));
        assertEquals(403, spoofEs.getStatusCodeValue());
        assertEquals("INTERNAL_SYNC_IP_DENIED", spoofEs.getBody().get("errorCode"));

        ResponseEntity<Map<String, Object>> spoofMysql = controller.mysqlConnection(
                SYNC_TOKEN, "polar_conn", "prod",
                req("/internal/sync/mysql-connection", "127.0.0.1", "127.0.0.1, 192.168.10.175"));
        assertEquals(403, spoofMysql.getStatusCodeValue());

        ResponseEntity<Map<String, Object>> spoofHealth = controller.health(
                req("/internal/sync/health", "127.0.0.1", "127.0.0.1, 192.168.10.175"));
        assertEquals(403, spoofHealth.getStatusCodeValue());

        InfraSecurityAuditFilter spoofFilter = new InfraSecurityAuditFilter();
        spoofFilter.setGuardTriggered(InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED);
        spoofFilter.setXffSpoofOnly(true);
        List<InfraSecurityAuditRecord> spoofRows = audit.query(spoofFilter);
        assertEquals(3, spoofRows.size());
        for (InfraSecurityAuditRecord rec : spoofRows) {
            assertEquals("192.168.10.175", rec.getClientIp());
            assertEquals("127.0.0.1", rec.getRemoteIp());
            assertTrue(rec.isXffSpoofSuspected());
            assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, rec.getRiskLevel());
            assertTrue(audit.verifyIntegrity(rec));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void healthReportsInfraPgDownWhenInfraReadDataSourceFails() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(Integer.valueOf(1));

        DataSource brokenPg = mock(DataSource.class);
        when(brokenPg.getConnection()).thenThrow(new SQLException("UnknownHostException: pg-host", "08001"));
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("infrastructureReadDataSource", brokenPg);

        InfrastructureSyncController controller = new InfrastructureSyncController(
                mock(EsConnectionSyncService.class),
                mock(MysqlConnectionSyncService.class),
                jdbc,
                healthyRedis(),
                providerOf(mock(InfrastructureConnectionService.class)),
                providerOf((InfrastructureAuditLogger) null),
                providerOf((InfraSecurityAuditService) null),
                SYNC_TOKEN,
                "127.0.0.1,::1",
                "127.0.0.1,::1");
        controller.setBeanFactory(factory);

        ResponseEntity<Map<String, Object>> resp = controller.health(
                req("/internal/sync/health", "127.0.0.1", null));
        assertEquals(200, resp.getStatusCodeValue());
        Map<String, Object> data = (Map<String, Object>) resp.getBody().get("data");
        assertEquals("UP", data.get("status"));
        assertEquals("UP", data.get("db"));
        assertEquals("UP", data.get("redis"));
        assertEquals("DOWN", data.get("infraPg"));
        assertEquals("DOWN", data.get("infra"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void healthReportsInfraPgUpWithRealDatabaseAndFallsBackToMaintenanceBean() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(Integer.valueOf(1));

        DriverManagerDataSource healthyPg = new DriverManagerDataSource(
                "jdbc:h2:mem:sync_health_pg;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        healthyPg.setDriverClassName("org.h2.Driver");
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("infrastructureDataSource", healthyPg);

        InfrastructureSyncController controller = new InfrastructureSyncController(
                mock(EsConnectionSyncService.class),
                mock(MysqlConnectionSyncService.class),
                jdbc,
                healthyRedis(),
                providerOf(mock(InfrastructureConnectionService.class)),
                providerOf((InfrastructureAuditLogger) null),
                providerOf((InfraSecurityAuditService) null),
                SYNC_TOKEN,
                "127.0.0.1,::1",
                "127.0.0.1,::1");
        controller.setBeanFactory(factory);

        ResponseEntity<Map<String, Object>> resp = controller.health(
                req("/internal/sync/health", "127.0.0.1", null));
        assertEquals(200, resp.getStatusCodeValue());
        Map<String, Object> data = (Map<String, Object>) resp.getBody().get("data");
        assertEquals("UP", data.get("infraPg"));
        assertEquals("UP", data.get("infra"));
    }
}
