package io.github.dengmeiluan.infra.detail;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 第五十六轮：InfrastructureNacosServiceDetailPanelProvider 单测——概览 KV（实例/健康/率）
 * +实例明细子表（IP/端口/健康/权重）；fail-closed 分支与异常翻译覆盖。
 */
class InfrastructureNacosServiceDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-a", "locator-source-a", "cn-test", "mse-nacos",
            "Nacos", "public", "public", "DEFAULT_GROUP", "app.yml",
            "yaml", "nacos-sources", "NACOS");

    private InfrastructureConnectionResolver resolver;
    private NamingService naming;
    private InfrastructureNacosServiceDetailPanelProvider provider;

    @BeforeEach
    void setUp() {
        resolver = mock(InfrastructureConnectionResolver.class);
        naming = mock(NamingService.class);
        provider = new InfrastructureNacosServiceDetailPanelProvider(
                resolver, new InfrastructureModuleProperties());
        provider.setNamingServiceFactory(props -> {
            if (!"nacos-a:8848".equals(props.getProperty("serverAddr"))) {
                throw new IllegalArgumentException("serverAddr 未按来源组装");
            }
            return naming;
        });
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(resolvedConnection());
        });
    }

    private ResolvedInfrastructureConnection resolvedConnection() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "nacos-a");
        safe.put("port", "8848");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "synthetic-password");
        return new ResolvedInfrastructureConnection(
                LOCATOR, "Nacos test connection", "nacos-a:8848", "reader",
                SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS).environment("dev")
                .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                .registrationAlias("nacos-a").instanceId("mse-nacos")
                .instanceName("Nacos")
                .connectionLocator(LOCATOR).build();
    }

    private InfrastructureVerificationTarget target(String name) {
        return InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.NACOS)
                .resourceType(InfrastructureResourceType.SERVICE)
                .resourceName(name)
                .build();
    }

    @Test
    void buildPanelsProducesOverviewAndInstanceTable() throws Exception {
        Instance healthy = instance("i-1", "10.0.0.1", 8080, true, 1.0);
        Instance unhealthy = instance("i-2", "10.0.0.2", 8080, false, 0.5);
        when(naming.getAllInstances("order-service"))
                .thenReturn(Arrays.asList(healthy, unhealthy));

        InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("order-service"));

        assertEquals("NACOS_SERVICE", panel.getPanelKind());
        assertEquals(60, panel.getTtlSeconds());
        assertEquals(2, panel.getSections().size());
        InfrastructureResourcePanelVO.Section overview = panel.getSections().get(0);
        assertEquals("服务概览", overview.getTitle());
        assertEquals("2", valueOf(panel, "实例数"));
        assertEquals("1 / 2", valueOf(panel, "健康实例"));
        InfrastructureResourcePanelVO.Section instances = panel.getSections().get(1);
        assertEquals("实例明细", instances.getTitle());
        assertEquals(Arrays.asList("实例 ID", "IP", "端口", "健康", "权重"), instances.getColumns());
        assertEquals(2, instances.getRows().size());
        assertEquals(Arrays.asList("i-1", "10.0.0.1", "8080", "健康", "1.0"),
                instances.getRows().get(0));
        assertEquals(Arrays.asList("i-2", "10.0.0.2", "8080", "不健康", "0.5"),
                instances.getRows().get(1));
    }

    @Test
    void buildPanelsMarksAllHealthyAsOk() throws Exception {
        when(naming.getAllInstances("order-service"))
                .thenReturn(Collections.singletonList(instance("i-1", "10.0.0.1", 8080, true, 1.0)));
        InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("order-service"));
        assertEquals("OK", stateOf(panel, "健康实例"));
    }

    @Test
    void emptyServiceProducesNoteAndNeutralHealth() throws Exception {
        when(naming.getAllInstances("ghost-service")).thenReturn(Collections.emptyList());
        InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("ghost-service"));
        assertEquals("—", valueOf(panel, "健康率"));
        assertTrue(panel.getSections().stream()
                .filter(s -> "instances".equals(s.getKey()))
                .findFirst().orElseThrow(IllegalStateException::new)
                .getNote() != null);
    }

    @Test
    void namingFailureTranslatesToSourcePartial() throws Exception {
        when(naming.getAllInstances("order-service"))
                .thenThrow(new com.alibaba.nacos.api.exception.NacosException(-100, "down"));
        assertThrows(InfrastructureCatalogException.class,
                () -> provider.buildPanels(source(), target("order-service")));
    }

    @Test
    void nonNacosProviderFailsClosed() {
        // ALIYUN/MSE 来源无 locator 且无 naming 网关——fail-closed SOURCE_DISABLED
        // （与扫描器同纪律），而非 UnsupportedOperationException。
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN).environment("dev")
                .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                .registrationAlias("x").instanceId("mse-nacos").instanceName("Nacos")
                .build();
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider.buildPanels(source, target("order-service")));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }

    private static Instance instance(String id, String ip, int port, boolean healthy, double weight) {
        Instance instance = new Instance();
        instance.setInstanceId(id);
        instance.setIp(ip);
        instance.setPort(port);
        instance.setHealthy(healthy);
        instance.setWeight(weight);
        return instance;
    }

    private static String valueOf(InfrastructureResourcePanelVO panel, String label) {
        return panel.getSections().stream()
                .filter(s -> s.getEntries() != null)
                .flatMap(s -> s.getEntries().stream())
                .filter(e -> label.equals(e.getLabel()))
                .findFirst().orElseThrow(IllegalStateException::new)
                .getValue();
    }

    private static String stateOf(InfrastructureResourcePanelVO panel, String label) {
        return panel.getSections().stream()
                .filter(s -> s.getEntries() != null)
                .flatMap(s -> s.getEntries().stream())
                .filter(e -> label.equals(e.getLabel()))
                .findFirst().orElseThrow(IllegalStateException::new)
                .getState().name();
    }
}
