package io.github.dengmeiluan.infra.scanner;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 第五十五轮：InfrastructureNacosServiceResourceScanner 单测——Mockito mock NamingService
 * （工厂 seam 注入），resolver stub 走 InfrastructureKafkaResourceScannerTest 同款 callback
 * 形态。覆盖：正常枚举（实例健康统计）/能力外类型忽略/providerType fail-closed/
 * locator 缺失跳过/分页截断/verify FOUND 与无实例形态。
 */
class InfrastructureNacosServiceResourceScannerTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-a", "locator-source-a", "cn-test", "mse-nacos",
            "Nacos", "public", "public", "DEFAULT_GROUP", "app.yml",
            "yaml", "nacos-sources", "NACOS");

    private InfrastructureConnectionResolver resolver;
    private NamingService naming;
    private InfrastructureNacosServiceResourceScanner scanner;

    @BeforeEach
    void setUp() {
        resolver = mock(InfrastructureConnectionResolver.class);
        naming = mock(NamingService.class);
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        scanner = new InfrastructureNacosServiceResourceScanner(policy, resolver, properties);
        scanner.setNamingServiceFactory(props -> {
            if (!"nacos-a:8848".equals(props.getProperty("serverAddr"))) {
                throw new IllegalArgumentException("serverAddr 未按来源组装");
            }
            return naming;
        });
        stubResolver();
        seed("order-service", 2, 1);
        seed("user-service", 1, 1);
    }

    private void stubResolver() {
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(resolvedConnection());
        });
    }

    private void stubServicePages() throws Exception {
        ListView<String> page1 = new ListView<>();
        page1.setData(Arrays.asList("order-service", "user-service"));
        page1.setCount(2);
        when(naming.getServicesOfServer(anyInt(), anyInt())).thenReturn(page1);
        when(naming.getAllInstances("order-service")).thenReturn(
                instances(2, 1));
        when(naming.getAllInstances("user-service")).thenReturn(instances(1, 1));
    }

    private ResolvedInfrastructureConnection resolvedConnection() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "nacos-a");
        safe.put("port", "8848");
        safe.put("namespace", "public");
        safe.put("username", "reader");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "synthetic-password");
        return new ResolvedInfrastructureConnection(
                LOCATOR, "Nacos test connection", "nacos-a:8848", "reader",
                SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private void seed(String serviceName, int instances, int healthy) {
        try {
            when(naming.getAllInstances(serviceName)).thenReturn(instances(instances, healthy));
        } catch (Exception ignored) {
            // fake 不抛
        }
    }

    private static List<Instance> instances(int count, int healthy) {
        List<Instance> list = new ArrayList<>();
        for (int i = 0; i < count; i += 1) {
            Instance instance = new Instance();
            instance.setInstanceId("i-" + i);
            instance.setHealthy(i < healthy);
            list.add(instance);
        }
        return list;
    }

    @Test
    void scanEnumeratesServicesWithInstanceHealth() throws Exception {
        stubServicePages();
        InfrastructureScanBatch batch = scanner.scan(source(),
                setOf(InfrastructureResourceType.SERVICE));
        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        ScannedInfrastructureResource first = batch.getResources().get(0);
        assertEquals(InfrastructureResourceType.SERVICE, first.getResourceType());
        assertEquals("order-service", first.getResourceName());
        assertEquals("2", first.getSafeAttributes().get("instanceCount"));
        assertEquals("1", first.getSafeAttributes().get("healthyInstanceCount"));
    }

    @Test
    void scanIgnoresRequestedTypesOutsideItsCapability() {
        InfrastructureScanBatch batch = scanner.scan(source(),
                setOf(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(0, batch.getResources().size());
    }

    @Test
    void scanFailsClosedForNonNacosProvider() {
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN).environment("dev")
                .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                .registrationAlias("mse-nacos").instanceId("mse-nacos")
                .instanceName("Nacos").build();
        InfrastructureScanBatch batch = scanner.scan(source,
                setOf(InfrastructureResourceType.SERVICE));
        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
    }

    @Test
    void scanSkipsWhenConnectionLocatorMissing() {
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS).environment("dev")
                .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                .registrationAlias("nacos-bare").instanceId("mse-nacos")
                .instanceName("Nacos").build();
        InfrastructureScanBatch batch = scanner.scan(source,
                setOf(InfrastructureResourceType.SERVICE));
        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
    }

    @Test
    void scanPaginatesUntilCountExhausted() throws Exception {
        ListView<String> page1 = new ListView<>();
        page1.setData(Arrays.asList("svc-0", "svc-1", "svc-2"));
        page1.setCount(3);
        when(naming.getServicesOfServer(anyInt(), anyInt())).thenReturn(page1);
        when(naming.getAllInstances(anyString())).thenReturn(instances(1, 1));
        seedAllThree();
        InfrastructureScanBatch batch = scanner.scan(source(),
                setOf(InfrastructureResourceType.SERVICE));
        assertEquals(3, batch.getResources().size());
    }

    private void seedAllThree() {
        try {
            when(naming.getAllInstances("svc-0")).thenReturn(instances(1, 1));
            when(naming.getAllInstances("svc-1")).thenReturn(instances(1, 1));
            when(naming.getAllInstances("svc-2")).thenReturn(instances(1, 1));
        } catch (Exception ignored) {
            // fake 不抛
        }
    }

    @Test
    void verifyFindsServiceAndReportsInstanceHealth() throws Exception {
        stubServicePages();
        InfrastructureVerificationResult result = scanner.verify(source(),
                target("order-service"), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertEquals("order-service", result.getResource().getResourceName());
        assertEquals("实例 2 个，健康 1 个",
                result.getResource().getSafeAttributes().get("displayName"));
    }

    @Test
    void verifyReportsServiceWithoutInstances() throws Exception {
        ListView<String> page1 = new ListView<>();
        page1.setData(Arrays.asList("order-service", "user-service"));
        page1.setCount(2);
        when(naming.getServicesOfServer(anyInt(), anyInt())).thenReturn(page1);
        when(naming.getAllInstances("ghost-service")).thenReturn(instances(0, 0));
        InfrastructureVerificationResult result = scanner.verify(source(),
                target("ghost-service"), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertEquals("服务存在但无实例（可能全部下线）",
                result.getResource().getSafeAttributes().get("displayName"));
    }

    private InfrastructureVerificationTarget target(String name) {
        return InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.NACOS)
                .resourceType(InfrastructureResourceType.SERVICE)
                .resourceName(name)
                .build();
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS).environment("dev")
                .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                .registrationAlias("nacos-a").instanceId("mse-nacos")
                .instanceName("Nacos").namespaceId("public").namespaceName("public")
                .group("DEFAULT_GROUP").dataId("app.yml")
                .connectionLocator(LOCATOR).build();
    }

    private static Set<InfrastructureResourceType> setOf(
            InfrastructureResourceType... types) {
        return new java.util.HashSet<>(Arrays.asList(types));
    }
}
