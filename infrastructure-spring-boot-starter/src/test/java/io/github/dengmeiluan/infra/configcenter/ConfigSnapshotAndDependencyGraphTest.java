package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigSnapshotAndDependencyGraphTest {

    private static DataSource freshH2() {
        return new DriverManagerDataSource(
                "jdbc:h2:mem:cfg_snap_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
    }

    @Test
    void safeHostExtractorStripsCredentialsFromInlineUrlsAndNormalizesAppNames() {
        String raw = "spring.redis.url=redis://:myTopSecret99@10.0.0.8:6379/0\n"
                + "spring.datasource.url=jdbc:mysql://10.0.0.9:3306/orders?user=root&password=dbSecret42\n"
                + "amqp.uri=amqp://mqadmin:mqPass77@mq.internal:5672/vhost\n"
                + "app.feature.flag=true\n";

        List<ConfigSafeHostExtractor.HostReference> refs = ConfigSafeHostExtractor.extractHosts(raw);
        assertEquals(3, refs.size());

        String joined = ConfigSafeHostExtractor.toSafeReferencedHostsIndex(refs);
        assertTrue(joined.contains("10.0.0.8:6379"));
        assertTrue(joined.contains("10.0.0.9:3306"));
        assertTrue(joined.contains("mq.internal:5672"));
        assertFalse(joined.contains("myTopSecret99"), "Must never leak Redis password");
        assertFalse(joined.contains("dbSecret42"), "Must never leak JDBC password");
        assertFalse(joined.contains("mqPass77"), "Must never leak AMQP password");
        assertFalse(joined.contains("mqadmin"), "Must never leak username");

        assertEquals("quotehub-backend", ConfigSafeHostExtractor.normalizeAppName("qa-quotehub-backend.yml"));
        assertEquals("order-service", ConfigSafeHostExtractor.normalizeAppName("order-service-uat.properties"));
        assertNull(ConfigSafeHostExtractor.normalizeAppName("public_mysql_conn.properties"));
    }

    @Test
    void snapshotSyncMasksSecretsExtractsEdgesSkipsUnchangedMd5AndEnforcesMetaScope() {
        DataSource ds = freshH2();
        ObjectMapper mapper = new ObjectMapper();
        InfrastructureConfigSnapshotStore snapshotStore = new InfrastructureConfigSnapshotStore(ds, mapper);
        InfrastructureDependencyEdgeStore edgeStore = new InfrastructureDependencyEdgeStore(ds);

        final String rawConfig = "spring.redis.url=redis://:myTopSecret99@10.0.0.8:6379/0\n"
                + "spring.datasource.url=jdbc:mysql://10.0.0.9:3306/orders?user=root&password=dbSecret42\n"
                + "business.topic.orders=order-events-topic\n";

        AtomicInteger getConfigCalls = new AtomicInteger();
        InfrastructureConfigSnapshotSyncService.NacosSnapshotSource source =
                new InfrastructureConfigSnapshotSyncService.NacosSnapshotSource() {
                    @Override
                    public List<InfrastructureConfigNamespaceVO> listNamespaces() {
                        return Collections.singletonList(InfrastructureConfigNamespaceVO.builder()
                                .namespaceId("qa")
                                .namespaceName("qa")
                                .environment("qa")
                                .configCount(1)
                                .scope("REGISTERED")
                                .build());
                    }

                    @Override
                    public List<InfrastructureConfigEntryVO> listAllConfigs(String namespaceId) {
                        return Collections.singletonList(InfrastructureConfigEntryVO.builder()
                                .group("DEFAULT_GROUP")
                                .dataId("quotehub-backend-qa.properties")
                                .format("properties")
                                .md5("md5-v1")
                                .build());
                    }

                    @Override
                    public InfrastructureConfigContentVO fetchRawConfig(String namespaceId, String group, String dataId) {
                        getConfigCalls.incrementAndGet();
                        return InfrastructureConfigContentVO.builder()
                                .namespaceId(namespaceId)
                                .group(group)
                                .dataId(dataId)
                                .format("properties")
                                .md5("md5-v1")
                                .content(rawConfig)
                                .build();
                    }
                };

        InfrastructureConnectionVO redisConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-redis-qa-1")
                .environment("qa")
                .productType("REDIS")
                .endpointSummary("10.0.0.8:6379")
                .dataId("public_redis_conn.properties")
                .build();

        InfrastructureConnectionVO mysqlConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-mysql-qa-1")
                .environment("qa")
                .productType("MYSQL")
                .endpointSummary("10.0.0.9:3306")
                .dataId("public_mysql_conn.properties")
                .build();

        InfrastructureConfigSnapshotSyncService syncService = new InfrastructureConfigSnapshotSyncService(
                snapshotStore, edgeStore, source, () -> Arrays.asList(redisConn, mysqlConn), null);

        InfrastructureConfigSnapshotSyncService.SyncReport firstRun = syncService.syncIncremental();
        assertEquals(1, firstRun.getUpserted());
        assertEquals(1, getConfigCalls.get());

        // Second sync with identical MD5 must NOT fetch raw config again
        InfrastructureConfigSnapshotSyncService.SyncReport secondRun = syncService.syncIncremental();
        assertEquals(0, secondRun.getUpserted());
        assertEquals(1, getConfigCalls.get(), "Unchanged MD5 must skip Nacos getConfig");

        // Verify stored snapshot has ZERO secrets
        InfrastructureConfigSnapshotStore.SnapshotRow stored =
                snapshotStore.findByCoordinate("qa", "DEFAULT_GROUP", "quotehub-backend-qa.properties");
        assertNotNull(stored);
        assertFalse(stored.getContentMasked().contains("myTopSecret99"));
        assertFalse(stored.getContentMasked().contains("dbSecret42"));
        assertTrue(stored.isHasSecrets());
        assertTrue(stored.getSecretLineNumbers().contains(Integer.valueOf(1)));
        assertTrue(stored.getSecretLineNumbers().contains(Integer.valueOf(2)));

        // FULL scope search by host inside inline-secret URL finds config, but WITHHOLDS preview snippet
        ConfigContentSearchResult fullHostHit = snapshotStore.searchContent(
                "10.0.0.8", Collections.singletonList("qa"), null, null, true, McpCredentialScope.FULL, 20);
        assertEquals(1, fullHostHit.getMatches().size());
        assertTrue(fullHostHit.getMatches().get(0).isSecretLine());
        assertNull(fullHostHit.getMatches().get(0).getPreview(), "Secret line must never return preview snippet");

        // META scope (allowHostMatch = false) searching host MUST return 0 hits (Review Focus #2)
        ConfigContentSearchResult metaHostHit = snapshotStore.searchContent(
                "10.0.0.8", Collections.singletonList("qa"), null, null, false, McpCredentialScope.META, 20);
        assertEquals(0, metaHostHit.getMatches().size(), "META scope must not leak host matches");

        // Non-secret content search returns preview snippet cleanly
        ConfigContentSearchResult plainHit = snapshotStore.searchContent(
                "order-events-topic", Collections.singletonList("qa"), null, null, true, McpCredentialScope.FULL, 20);
        assertEquals(1, plainHit.getMatches().size());
        assertFalse(plainHit.getMatches().get(0).isSecretLine());
        assertNotNull(plainHit.getMatches().get(0).getPreview());
        assertTrue(plainHit.getMatches().get(0).getPreview().contains("order-events-topic"));

        // Dependency graph edges materialized for APP -> CONFIG -> CONNECTION
        InfrastructureTopologyQueryService topologyService = new InfrastructureTopologyQueryService(
                edgeStore, snapshotStore, () -> Arrays.asList(redisConn, mysqlConn));
        Map<String, Object> deps = topologyService.appDependencies(
                "quotehub-backend", Collections.singletonList("qa"), null);
        assertEquals("quotehub-backend", deps.get("appName"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> configs = (List<Map<String, Object>>) deps.get("configs");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> connections = (List<Map<String, Object>>) deps.get("connections");
        assertEquals(1, configs.size());
        assertEquals(2, connections.size());
    }

    @Test
    void incrementalSyncPublishesOnlyMaskedConfigRowsAndDeletedCoordinates() {
        DataSource ds = freshH2();
        InfrastructureConfigSnapshotStore snapshotStore =
                new InfrastructureConfigSnapshotStore(ds, new ObjectMapper());
        InfrastructureDependencyEdgeStore edgeStore = new InfrastructureDependencyEdgeStore(ds);
        long now = System.currentTimeMillis();
        snapshotStore.upsertBatch(Collections.singletonList(
                InfrastructureConfigSnapshotStore.SnapshotRow.of(
                        "qa", "qa", "DEFAULT_GROUP", "removed.yml", "yaml", "old-md5",
                        "safe: true", Collections.emptyList(), "", now)));
        String raw = "database.password=visible-secret\ndatabase.host=db.qa.internal";
        InfrastructureConfigSnapshotSyncService.NacosSnapshotSource source =
                new InfrastructureConfigSnapshotSyncService.NacosSnapshotSource() {
                    @Override
                    public List<InfrastructureConfigNamespaceVO> listNamespaces() {
                        return Collections.singletonList(InfrastructureConfigNamespaceVO.builder()
                                .namespaceId("qa").namespaceName("qa").environment("qa")
                                .build());
                    }

                    @Override
                    public List<InfrastructureConfigEntryVO> listAllConfigs(String namespaceId) {
                        return Collections.singletonList(InfrastructureConfigEntryVO.builder()
                                .group("DEFAULT_GROUP").dataId("current.yml").format("yaml")
                                .md5("current-md5").build());
                    }

                    @Override
                    public InfrastructureConfigContentVO fetchRawConfig(
                            String namespaceId, String group, String dataId) {
                        return InfrastructureConfigContentVO.builder()
                                .namespaceId(namespaceId).group(group).dataId(dataId)
                                .format("yaml").md5("current-md5").content(raw).build();
                    }
                };
        java.util.List<InfrastructureConfigSnapshotStore.SnapshotRow> changed =
                new java.util.ArrayList<>();
        java.util.List<String> deleted = new java.util.ArrayList<>();
        InfrastructureConfigSnapshotSyncService syncService =
                new InfrastructureConfigSnapshotSyncService(snapshotStore, edgeStore, source,
                        Collections::emptyList, changed::addAll, deleted::addAll);

        InfrastructureConfigSnapshotSyncService.SyncReport report = syncService.syncIncremental();

        assertEquals(1, report.getUpserted());
        assertEquals(1, report.getDeleted());
        assertEquals(1, changed.size());
        assertEquals("current.yml", changed.get(0).getDataId());
        assertFalse(changed.get(0).getContentMasked().contains("visible-secret"));
        assertTrue(changed.get(0).getContentMasked().contains("******"));
        assertEquals(Collections.singletonList("qa|DEFAULT_GROUP|removed.yml"), deleted);
    }

    @Test
    void namespaceDriftComputesDiffPurelyFromSnapshotIndex() {
        DataSource ds = freshH2();
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(ds, new ObjectMapper());
        long now = System.currentTimeMillis();
        store.upsertBatch(Arrays.asList(
                InfrastructureConfigSnapshotStore.SnapshotRow.of("qa", "qa", "DEFAULT_GROUP", "same.yml", "yaml", "m1", "a: 1", Collections.<Integer>emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of("uat", "uat", "DEFAULT_GROUP", "same.yml", "yaml", "m1", "a: 1", Collections.<Integer>emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of("qa", "qa", "DEFAULT_GROUP", "changed.yml", "yaml", "m2", "a: 1", Collections.<Integer>emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of("uat", "uat", "DEFAULT_GROUP", "changed.yml", "yaml", "m3", "a: 2", Collections.<Integer>emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of("qa", "qa", "DEFAULT_GROUP", "only-qa.yml", "yaml", "m4", "a: 1", Collections.<Integer>emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of("uat", "uat", "DEFAULT_GROUP", "only-uat.yml", "yaml", "m5", "a: 1", Collections.<Integer>emptyList(), "", now)
        ));

        Map<String, Object> drift = store.computeNamespaceDrift("qa", "uat", "DEFAULT_GROUP", null, 50);
        assertEquals(1, ((Number) drift.get("identicalCount")).intValue());
        assertEquals(1, ((List<?>) drift.get("onlyInLeft")).size());
        assertEquals(1, ((List<?>) drift.get("onlyInRight")).size());
        assertEquals(1, ((List<?>) drift.get("contentChanged")).size());
    }
}
