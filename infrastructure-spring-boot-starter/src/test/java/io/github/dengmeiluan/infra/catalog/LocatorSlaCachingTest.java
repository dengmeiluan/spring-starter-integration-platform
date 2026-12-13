package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.detail.InfrastructureResourceDetailPanelProviderRegistry;
import io.github.dengmeiluan.infra.detail.ResourceDetailPanelProvider;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocatorSlaCachingTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final InfrastructureAccessScope VIEW = new InfrastructureAccessScope(true, false);
    private static final String SOURCE_KEY = repeat('1', 64);
    private static final String RESOURCE_KEY = repeat('a', 64);

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourceScanStateMapper scanStateMapper;
    private InfrastructureResourcePolicy policy;
    private InfrastructureResourceScannerRegistry scannerRegistry;
    private InfrastructureResourceDetailPanelProviderRegistry panelRegistry;
    private InfrastructureResourceLocatorServiceImpl service;

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        scanStateMapper = mock(InfrastructureResourceScanStateMapper.class);
        policy = mock(InfrastructureResourcePolicy.class);
        scannerRegistry = mock(InfrastructureResourceScannerRegistry.class);
        panelRegistry = mock(InfrastructureResourceDetailPanelProviderRegistry.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);

        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper,
                scanStateMapper,
                policy,
                mock(InfrastructureSourceProviderRegistry.class),
                scannerRegistry,
                mock(InfrastructureResourceScanCoordinator.class),
                mock(InfrastructureResourceCatalogService.class),
                mock(InfrastructureAliyunConsoleLinkBuilder.class),
                mock(InfrastructureSelfHostedConsoleLinkBuilder.class),
                new InfrastructureModuleProperties(),
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
        service.setPanelResourceRegistry(panelRegistry);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    private InfrastructureAllowedLocation allowedMysql() {
        return InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("mysql-qa")
                .instanceId("mysql-1")
                .namespaceId("ns-qa")
                .namespaceName("qa")
                .group("DEFAULT_GROUP")
                .dataId("db_conn.properties")
                .allowedResourceTypes(Collections.singleton(InfrastructureResourceType.TABLE))
                .build();
    }

    private InfrastructureResourceCatalog tableRow(String fingerprint) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setResourceKey(RESOURCE_KEY);
        row.setProviderType(InfrastructureProviderType.NACOS);
        row.setEnvironment("qa");
        row.setRegionId("cn-shanghai");
        row.setProductType(InfrastructureProductType.MYSQL);
        row.setResourceType(InfrastructureResourceType.TABLE);
        row.setResourceName("orders");
        row.setLogicalResourceName("orders");
        row.setLogicalFamilyKey(repeat('c', 64));
        row.setStructureFingerprint(fingerprint);
        row.setParentPath("app");
        row.setRegistrationAlias("mysql-qa");
        row.setInstanceId("mysql-1");
        row.setInstanceName("qa-mysql");
        row.setNamespaceId("ns-qa");
        row.setNamespaceName("qa");
        row.setConfigGroup("DEFAULT_GROUP");
        row.setDataId("db_conn.properties");
        row.setActive(Boolean.TRUE);
        InfrastructureSource src = InfrastructureSource.builder()
                .providerType(row.getProviderType()).environment(row.getEnvironment())
                .regionId(row.getRegionId()).productType(row.getProductType())
                .registrationAlias(row.getRegistrationAlias()).instanceId(row.getInstanceId())
                .instanceName(row.getInstanceName()).namespaceId(row.getNamespaceId())
                .namespaceName(row.getNamespaceName()).group(row.getConfigGroup())
                .dataId(row.getDataId()).safeAttributes(Collections.emptyMap()).build();
        row.setSourceKey(new InfrastructureResourceKeyFactory().sourceKey(src));
        return row;
    }

    private InfrastructureResourceScanState validLocatorState(InfrastructureResourceCatalog row) {
        String locatorSourceKey = locatorDigest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        String connectionId = "infra-" + locatorDigest(
                locatorSourceKey, row.getInstanceName(), row.getNamespaceName(),
                "properties", "DATABASE", row.getProductType().name());
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        state.setSourceKey(row.getSourceKey());
        state.setLocatorConnectionId(connectionId);
        state.setLocatorSourceKey(locatorSourceKey);
        state.setLocatorConfigFormat("properties");
        state.setLocatorCategory("DATABASE");
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        state.setLastSuccessAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        return state;
    }

    private static String locatorDigest(String... values) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                if (value == null) {
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                    digest.update((byte) 0xff);
                } else {
                    byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    int len = bytes.length;
                    digest.update((byte) (len >>> 24));
                    digest.update((byte) (len >>> 16));
                    digest.update((byte) (len >>> 8));
                    digest.update((byte) len);
                    digest.update(bytes);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void sourcesUsesTtlCacheAndPreservesInstanceNamesAcrossRuleToggle() {
        when(policy.allowedCatalogScope(eq(VIEW), eq(InfrastructureCatalogAction.OPTIONS), anySet()))
                .thenReturn(Collections.singletonList(allowedMysql()));
        when(catalogMapper.selectAuthorizedSourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(SOURCE_KEY));
        InfrastructureSourceRegistryRow regRow = new InfrastructureSourceRegistryRow();
        regRow.setSourceKey(SOURCE_KEY);
        regRow.setProviderType(InfrastructureProviderType.NACOS);
        regRow.setEnvironment("qa");
        regRow.setProductType(InfrastructureProductType.MYSQL);
        regRow.setRegistrationAlias("mysql-qa");
        regRow.setInstanceId("mysql-1");
        regRow.setResourceType(InfrastructureResourceType.TABLE);
        when(catalogMapper.selectSourceRegistryRows(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(regRow));
        when(scanStateMapper.selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());
        Map<String, Object> instRow = new LinkedHashMap<>();
        instRow.put("sourceKey", SOURCE_KEY);
        instRow.put("instanceName", "qa-mysql");
        when(catalogMapper.selectInstanceNamesBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(instRow));

        List<InfrastructureSourceDescriptorVO> first = service.sources(VIEW);
        List<InfrastructureSourceDescriptorVO> second = service.sources(VIEW);

        assertEquals(1, first.size());
        assertEquals(first, second);
        verify(catalogMapper, times(1)).selectSourceRegistryRows(eq(InfrastructureCatalogOrigin.REAL), anyList());
        verify(catalogMapper, times(1)).selectInstanceNamesBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList());

        // 切换匹配开关使 sourcesCache 失效，但不重扫 140 万行目录表的 instance_name（5min 缓存仍在）
        service.setSourceMatchEnabled(SOURCE_KEY, false, VIEW);
        List<InfrastructureSourceDescriptorVO> third = service.sources(VIEW);
        assertFalse(third.get(0).isMatchEnabled());
        verify(catalogMapper, times(2)).selectSourceRegistryRows(eq(InfrastructureCatalogOrigin.REAL), anyList());
        verify(catalogMapper, times(1)).selectInstanceNamesBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList());
    }

    @Test
    void tableMetadataAutoSelectsPrimaryVariantWhenOmittedOrDefaultAndCachesResult() {
        InfrastructureResourceCatalog row = tableRow(repeat('d', 64));
        InfrastructureResourceScanner scanner = mock(InfrastructureResourceScanner.class);
        InfrastructureTableMetadataVO expected = new InfrastructureTableMetadataVO(
                "orders", "qa", InfrastructureProviderType.NACOS, "mysql-1", "qa-mysql",
                "app", NOW, "订单表",
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, 19, 0, false, null, 1, false, true, "主键")),
                Collections.singletonList(new InfrastructureTableIndexVO(
                        "PRIMARY", true, true, Collections.singletonList("id"), Collections.singletonList(null))));

        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, RESOURCE_KEY))
                .thenReturn(row);
        when(policy.allowedCatalogScope(eq(VIEW), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowedMysql()));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, row.getLogicalFamilyKey(), RESOURCE_KEY))
                .thenReturn(Collections.singletonList(row));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL, Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(row)));
        when(scannerRegistry.require(InfrastructureProductType.MYSQL)).thenReturn(scanner);
        when(scanner.tableMetadata(any(), any())).thenReturn(expected);

        InfrastructureTableMetadataVO byNull = service.tableMetadata(RESOURCE_KEY, null, "qa", VIEW);
        InfrastructureTableMetadataVO byDefault = service.tableMetadata(RESOURCE_KEY, "default", "qa", VIEW);
        InfrastructureTableMetadataVO byBlank = service.tableMetadata(RESOURCE_KEY, "  ", "qa", VIEW);

        assertEquals(expected, byNull);
        assertEquals(expected, byDefault);
        assertEquals(expected, byBlank);
        verify(scanner, times(1)).tableMetadata(any(), any());
    }

    @Test
    void detailPanelsCachesFor30sAndBypassesCacheWhenRefreshTrue() {
        InfrastructureResourceCatalog row = tableRow(repeat('d', 64));
        ResourceDetailPanelProvider panelProvider = mock(ResourceDetailPanelProvider.class);
        InfrastructureResourcePanelVO panel1 = new InfrastructureResourcePanelVO(
                "DATABASE_TABLE", 1000L, 60L, Collections.emptyList());
        InfrastructureResourcePanelVO panel2 = new InfrastructureResourcePanelVO(
                "DATABASE_TABLE", 2000L, 60L, Collections.emptyList());

        when(catalogMapper.selectByResourceKey(InfrastructureCatalogOrigin.REAL, RESOURCE_KEY))
                .thenReturn(row);
        when(panelRegistry.supports(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE))
                .thenReturn(true);
        when(panelRegistry.require(InfrastructureProductType.MYSQL)).thenReturn(panelProvider);
        when(policy.allowedCatalogScope(eq(VIEW), eq(InfrastructureCatalogAction.DETAIL), anySet()))
                .thenReturn(Collections.singletonList(allowedMysql()));
        when(catalogMapper.selectLogicalFamilyLocations(
                InfrastructureCatalogOrigin.REAL, row.getLogicalFamilyKey(), RESOURCE_KEY))
                .thenReturn(Collections.singletonList(row));
        when(scanStateMapper.selectBySourceKeys(
                InfrastructureCatalogOrigin.REAL, Collections.singletonList(row.getSourceKey())))
                .thenReturn(Collections.singletonList(validLocatorState(row)));
        when(panelProvider.buildPanels(any(), any())).thenReturn(panel1, panel2);

        InfrastructureResourcePanelVO first = service.detailPanels(RESOURCE_KEY, "qa", VIEW);
        InfrastructureResourcePanelVO second = service.detailPanels(RESOURCE_KEY, "qa", VIEW);
        InfrastructureResourcePanelVO refreshed = service.detailPanels(RESOURCE_KEY, "qa", true, VIEW);

        assertEquals(1000L, first.getGeneratedAtEpochMs());
        assertEquals(1000L, second.getGeneratedAtEpochMs());
        assertEquals(2000L, refreshed.getGeneratedAtEpochMs());
        verify(panelProvider, times(2)).buildPanels(any(), any());
        assertTrue(service.detailPanels(RESOURCE_KEY, "qa", VIEW).getGeneratedAtEpochMs() == 2000L,
                "refresh=true 回源后必须刷新缓存值");
    }
}
