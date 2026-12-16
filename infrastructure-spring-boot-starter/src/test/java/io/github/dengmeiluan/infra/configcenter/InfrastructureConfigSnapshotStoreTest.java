package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConfigSnapshotStoreTest {

    @Test
    void hasAnySnapshotCachesExistenceAndInvalidatesAfterUpsertAndDeletes() {
        DataSource dataSource = freshH2();
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(
                dataSource, new ObjectMapper());

        assertFalse(store.hasAnySnapshot());
        store.upsertBatch(Collections.singletonList(row(
                "ns-a", "qa", "DEFAULT_GROUP", "a.yml", "safe: true", "", "md5-a")));
        assertTrue(store.hasAnySnapshot(), "upsert 必须清除缓存的空结果");

        assertEquals(1, store.deleteByCoordinate("ns-a", "DEFAULT_GROUP", "a.yml"));
        assertFalse(store.hasAnySnapshot(), "坐标删除必须清除缓存的非空结果");

        store.upsertBatch(Arrays.asList(
                row("ns-a", "qa", "DEFAULT_GROUP", "a.yml", "safe: true", "", "md5-a"),
                row("ns-b", "qa", "DEFAULT_GROUP", "b.yml", "safe: true", "", "md5-b")));
        assertTrue(store.hasAnySnapshot());
        assertEquals(2, store.deleteByNamespace("ns-a") + store.deleteByNamespace("ns-b"));
        assertFalse(store.hasAnySnapshot(), "按命名空间删除必须清除缓存");
    }

    @Test
    void configCoordinatesRankExactThenPrefixThenContainsAndKeepScopeFilters() {
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(
                freshH2(), new ObjectMapper());
        store.upsertBatch(Arrays.asList(
                row("ns-good", "qa", "DEFAULT_GROUP", "preorder-service.yml", "content", "", "md5-1"),
                row("ns-good", "qa", "DEFAULT_GROUP", "orders-prod.yml", "content", "", "md5-2"),
                row("ns-good", "qa", "DEFAULT_GROUP", "Order", "content", "", "md5-3"),
                row("ns-other", "qa", "DEFAULT_GROUP", "Order-other", "content", "", "md5-4"),
                row("ns-prod", "prod", "DEFAULT_GROUP", "Order-prod", "content", "", "md5-5")));

        List<InfrastructureConfigSnapshotStore.SnapshotHit> hits = store.searchConfigCoordinates(
                "order", Collections.singletonList("qa"), Collections.singletonList("ns-good"), 10);

        List<String> dataIds = new ArrayList<String>();
        for (InfrastructureConfigSnapshotStore.SnapshotHit hit : hits) {
            dataIds.add(hit.getDataId());
        }
        assertEquals(Arrays.asList("Order", "orders-prod.yml", "preorder-service.yml"), dataIds);

        assertTrue(store.searchConfigCoordinates("order", Collections.<String>emptyList(),
                Collections.singletonList("ns-good"), 10).isEmpty(),
                "显式空环境集合必须 fail-closed");
        assertTrue(store.searchConfigCoordinates("order", null,
                Collections.<String>emptyList(), 10).isEmpty(),
                "显式空命名空间集合必须 fail-closed");
    }

    @Test
    void contentSearchNeverReturnsSecretLinePreviewAndMetaCannotMatchHostIndex() {
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(
                freshH2(), new ObjectMapper());
        store.upsertBatch(Arrays.asList(
                row("ns-qa", "qa", "DEFAULT_GROUP", "masked.yml",
                        "api.token=******-sensitive-marker\nfeature.enabled=true",
                        "safe-host.internal:6379", "md5-mask", Collections.singletonList(Integer.valueOf(1))),
                row("ns-qa", "qa", "DEFAULT_GROUP", "host-only.yml",
                        "spring.redis.url=******", "credential-host.internal:6379", "md5-host")));

        ConfigContentSearchResult secret = store.searchContent(
                "sensitive-marker", Collections.singletonList("qa"), null, null,
                false, McpCredentialScope.FULL, 10);
        assertEquals(1, secret.getMatches().size());
        assertTrue(secret.getMatches().get(0).isSecretLine());
        assertNull(secret.getMatches().get(0).getPreview());

        ConfigContentSearchResult metaHost = store.searchContent(
                "credential-host.internal", Collections.singletonList("qa"), null, null,
                false, McpCredentialScope.META, 10);
        assertTrue(metaHost.getMatches().isEmpty(), "META 档不得搜索 referenced_hosts");

        ConfigContentSearchResult fullHost = store.searchContent(
                "credential-host.internal", Collections.singletonList("qa"), null, null,
                true, McpCredentialScope.FULL, 10);
        assertEquals(1, fullHost.getMatches().size());
        assertTrue(fullHost.getMatches().get(0).isSecretLine());
        assertNull(fullHost.getMatches().get(0).getPreview());
    }

    private static DataSource freshH2() {
        return new DriverManagerDataSource(
                "jdbc:h2:mem:cfg_store_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
    }

    private static InfrastructureConfigSnapshotStore.SnapshotRow row(
            String namespace, String environment, String group, String dataId,
            String content, String hosts, String md5) {
        return row(namespace, environment, group, dataId, content, hosts, md5,
                Collections.<Integer>emptyList());
    }

    private static InfrastructureConfigSnapshotStore.SnapshotRow row(
            String namespace, String environment, String group, String dataId,
            String content, String hosts, String md5, List<Integer> secretLines) {
        return InfrastructureConfigSnapshotStore.SnapshotRow.of(namespace, environment,
                group, dataId, "yaml", md5, content, secretLines,
                hosts, System.currentTimeMillis());
    }
}
