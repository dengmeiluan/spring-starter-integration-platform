package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.security.ReadOnlyCredentialVerifier;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 PG 面板修复：quote_ident(schemaname)、库汇总包含总表数、以及 1500ms 面板查询预算封顶。
 */
class DatabasePostgresPanelUpgradeTest {

    @Test
    void postgresDatabaseAndSchemaPanelsUseQuoteIdentIncludeTableCountAndCapAt1500Ms() throws Exception {
        assertEquals(1500L, InfrastructureDatabaseResourceScanner.PANEL_QUERY_BUDGET_MS);

        SourceLocator loc = new SourceLocator(
                "conn-pg", "qa-nacos", "cn-shanghai", "mse-pg", "mse-pg",
                "public", "public", "qa", "pg.properties", "PROPERTIES", "DATABASE", "POSTGRESQL");
        InfrastructureSource draft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa").regionId("cn-shanghai")
                .productType(InfrastructureProductType.POSTGRESQL)
                .registrationAlias("qa-nacos").instanceId("mse-pg").instanceName("mse-pg")
                .namespaceId("public").namespaceName("public").group("qa").dataId("pg.properties")
                .connectionLocator(loc).safeAttributes(Collections.emptyMap()).build();
        String sourceKey = new InfrastructureResourceKeyFactory().sourceKey(draft);
        InfrastructureSource source = InfrastructureSource.builder()
                .sourceKey(sourceKey).providerType(draft.getProviderType()).environment("qa")
                .regionId("cn-shanghai").productType(InfrastructureProductType.POSTGRESQL)
                .registrationAlias("qa-nacos").instanceId("mse-pg").instanceName("mse-pg")
                .namespaceId("public").namespaceName("public").group("qa").dataId("pg.properties")
                .connectionLocator(loc).safeAttributes(Collections.emptyMap()).build();

        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("url", "jdbc:postgresql://pg.test:5432/app");
        fields.put("username", "reader");
        ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                loc, "pg", fields.get("url"), "reader", SecretState.AVAILABLE, "SUCCESS", null,
                fields, Collections.singletonMap("password", "secret"), Collections.emptyMap());

        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery q) {
                return Collections.emptyList();
            }

            @Override
            public <T> T withResolvedConnection(SourceLocator s, Function<ResolvedInfrastructureConnection, T> cb) {
                return cb.apply(resolved);
            }
        };

        List<String> executedSqls = new ArrayList<String>();
        Connection connection = mock(Connection.class);
        Statement stmt = mock(Statement.class);
        when(connection.createStatement()).thenReturn(stmt);
        when(stmt.executeQuery(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            executedSqls.add(sql);
            ResultSet rs = mock(ResultSet.class);
            if (sql.contains("pg_stat_database")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getInt(1)).thenReturn(8);
                when(rs.getLong(2)).thenReturn(100L);
                when(rs.getLong(3)).thenReturn(1L);
                when(rs.getLong(4)).thenReturn(90L);
                when(rs.getLong(5)).thenReturn(10L);
            } else if (sql.contains("SHOW server_version")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getString(1)).thenReturn("15.4");
            } else if (sql.contains("pg_database_size")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getLong(1)).thenReturn(4096L);
            } else if (sql.contains("SELECT count(1) FROM pg_stat_user_tables")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getLong(1)).thenReturn(37L);
            } else if (sql.contains("pg_total_relation_size")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getString(1)).thenReturn("My-Schema");
                when(rs.getString(2)).thenReturn("orders");
                when(rs.getString(3)).thenReturn("120");
                when(rs.getLong(4)).thenReturn(2048L);
            }
            return rs;
        });

        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            executedSqls.add(sql);
            PreparedStatement ps = mock(PreparedStatement.class);
            ResultSet rs = mock(ResultSet.class);
            when(ps.executeQuery()).thenReturn(rs);
            if (sql.contains("coalesce(sum(n_live_tup)")) {
                when(rs.next()).thenReturn(true, false);
                when(rs.getLong(1)).thenReturn(3L);
                when(rs.getLong(2)).thenReturn(50L);
                when(rs.getLong(3)).thenReturn(1024L);
            } else {
                when(rs.next()).thenReturn(true, false);
                when(rs.getString(1)).thenReturn("orders");
                when(rs.getString(2)).thenReturn("50");
                when(rs.getLong(3)).thenReturn(1024L);
            }
            return ps;
        });

        ReadOnlyCredentialVerifier verifier = new ReadOnlyCredentialVerifier() {
            @Override
            public boolean supports(InfrastructureProductType productType) {
                return productType == InfrastructureProductType.POSTGRESQL;
            }

            @Override
            public void verify(Connection conn) throws SQLException {
                conn.setReadOnly(true);
            }
        };

        InfrastructureDatabaseResourceScanner scanner = new InfrastructureDatabaseResourceScanner(
                resolver, null, null, Collections.singletonList(verifier),
                (endpoint, u, p) -> connection,
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC),
                (InfrastructurePermissionProofService) null, null, 600);

        InfrastructureResourcePanelVO dbPanel = scanner.databaseDetailPanels(source,
                InfrastructureVerificationTarget.builder()
                        .resourceKey(String.join("", Collections.nCopies(64, "b")))
                        .productType(InfrastructureProductType.POSTGRESQL)
                        .resourceType(InfrastructureResourceType.DATABASE)
                        .resourceName("app").build());
        Map<String, String> summaryKv = new LinkedHashMap<String, String>();
        dbPanel.getSections().get(1).getEntries().forEach(e -> summaryKv.put(e.getLabel(), e.getValue()));
        assertEquals("37", summaryKv.get("表数量"), "PG 库汇总必须包含总表数");

        scanner.schemaDetailPanels(source,
                InfrastructureVerificationTarget.builder()
                        .resourceKey(String.join("", Collections.nCopies(64, "c")))
                        .productType(InfrastructureProductType.POSTGRESQL)
                        .resourceType(InfrastructureResourceType.SCHEMA)
                        .resourceName("My-Schema").build());

        assertTrue(executedSqls.stream().anyMatch(s -> s.contains("quote_ident(schemaname) || '.' || quote_ident(relname)")),
                "PG 面板 SQL 必须使用 quote_ident(schemaname)");
        assertFalse(executedSqls.stream().anyMatch(s -> s.contains("(schemaname || '.'")),
                "不得残留未加 quote_ident 的 schemaname 拼接");
    }
}
