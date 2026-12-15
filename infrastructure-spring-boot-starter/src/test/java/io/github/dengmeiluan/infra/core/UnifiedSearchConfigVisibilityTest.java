package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnifiedSearchConfigVisibilityTest {

    @Test
    void snapshotSearchIntersectsEnvironmentAndNamespaceScopesWithVisibleNamespaces() {
        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:unified_cfg_scope_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(
                dataSource, new ObjectMapper());
        long now = System.currentTimeMillis();
        store.upsertBatch(Arrays.asList(
                InfrastructureConfigSnapshotStore.SnapshotRow.of(
                        "ns-qa", "qa", "DEFAULT_GROUP", "orders-qa.yml", "yaml", "qa-md5",
                        "password=******", Collections.emptyList(), "", now),
                InfrastructureConfigSnapshotStore.SnapshotRow.of(
                        "ns-prod", "prod", "DEFAULT_GROUP", "orders-prod.yml", "yaml", "prod-md5",
                        "password=******", Collections.emptyList(), "", now)));

        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        when(configCenter.listNamespaces()).thenReturn(Collections.singletonList(
                namespace("ns-qa", "qa")));
        InfrastructureUnifiedSearchQueryService service = new InfrastructureUnifiedSearchQueryService(
                mock(InfrastructureUnifiedSearchDocMapper.class),
                mock(InfrastructureSecurityContext.class));
        service.setConfigSnapshotStore(store);
        service.setConfigCenterService(configCenter);

        List<InfrastructureUnifiedSearchVO> unrestricted = service.searchConfigObjects(
                "orders", Collections.singleton("infra:config:view"), 8);
        List<InfrastructureUnifiedSearchVO> requestedOutsideEnvironment = service.searchConfigObjects(
                "orders", Collections.singleton("infra:config:view"),
                Collections.singletonList("prod"), null, 8);
        List<InfrastructureUnifiedSearchVO> requestedOutsideNamespace = service.searchConfigObjects(
                "orders", Collections.singleton("infra:config:view"), null,
                Collections.singletonList("ns-prod"), 8);

        assertEquals(1, unrestricted.size());
        assertEquals("ns-qa|DEFAULT_GROUP|orders-qa.yml", unrestricted.get(0).getObjectKey());
        assertTrue(requestedOutsideEnvironment.isEmpty());
        assertTrue(requestedOutsideNamespace.isEmpty());
    }

    @Test
    void missingConfigCenterVisibilityFailsClosedForMaterializedConfigRows() {
        InfrastructureUnifiedSearchQueryService service = new InfrastructureUnifiedSearchQueryService(
                mock(InfrastructureUnifiedSearchDocMapper.class),
                mock(InfrastructureSecurityContext.class));

        assertEquals(null, service.resolveConfigSearchScope(null, null));
    }

    @Test
    void emptyConfigScopeDoesNotBlackOutOtherObjectTypesInUnifiedSearch() {
        InfrastructureUnifiedSearchDocMapper mapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc connDoc =
                new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
        connDoc.setObjectType("CONNECTION");
        connDoc.setObjectKey("conn-1");
        connDoc.setTitle("bond-mysql");
        connDoc.setEnvironment("qa");
        when(mapper.searchExact(org.mockito.ArgumentMatchers.eq("bond-mysql"),
                org.mockito.ArgumentMatchers.eq(Collections.singletonList("CONNECTION")),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(Collections.singletonList(connDoc));

        InfrastructureSecurityContext sec = mock(InfrastructureSecurityContext.class);
        io.github.dengmeiluan.infra.spi.InfraUser user = new io.github.dengmeiluan.infra.spi.InfraUser(
                1L, "tester", new java.util.LinkedHashSet<String>(
                        Arrays.asList("infra:connection:view", "infra:config:view")));
        when(sec.currentUser()).thenReturn(user);

        InfrastructureConfigSnapshotStore store = mock(InfrastructureConfigSnapshotStore.class);
        when(store.hasAnySnapshot()).thenReturn(true);
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        when(configCenter.listNamespaces()).thenReturn(Collections.emptyList());

        InfrastructureUnifiedSearchQueryService service = new InfrastructureUnifiedSearchQueryService(mapper, sec);
        service.setConfigSnapshotStore(store);
        service.setConfigCenterService(configCenter);

        List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> groups =
                service.search("bond-mysql", 8);
        assertEquals(1, groups.size());
        assertEquals("CONNECTION", groups.get(0).getObjectType());
        assertEquals("conn-1", groups.get(0).getItems().get(0).getObjectKey());
    }

    private static InfrastructureConfigNamespaceVO namespace(String id, String environment) {
        return InfrastructureConfigNamespaceVO.builder()
                .namespaceId(id)
                .namespaceName(id)
                .environment(environment)
                .scope("REGISTERED")
                .build();
    }
}
