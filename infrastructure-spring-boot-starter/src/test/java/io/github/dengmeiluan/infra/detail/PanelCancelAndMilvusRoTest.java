package io.github.dengmeiluan.infra.detail;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.scanner.InfrastructureMilvusResourceScanner;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 覆盖 P0-1（Milvus 生产只读凭证红线、并发安全密码清理与 1,750ms 实例面板超时）与
 * P0-6（Redis/Nacos 面板取消上下文感知、超时封顶与 Lettuce 单例 ClientResources）。
 */
class PanelCancelAndMilvusRoTest {

    private static final InfrastructureResourceKeyFactory KEY_FACTORY = new InfrastructureResourceKeyFactory();

    private static SourceLocator locator(String env, String product) {
        return new SourceLocator(
                "conn-" + product + "-" + env, "aliyun-" + env, "cn-shanghai", "inst-" + env,
                env + "-nacos", env, env, "public",
                product.toLowerCase() + ".properties", "PROPERTIES", "DATA", product);
    }

    private static InfrastructureSource source(String env, InfrastructureProductType product, SourceLocator loc) {
        InfrastructureSource draft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment(env)
                .regionId("cn-shanghai")
                .productType(product)
                .registrationAlias(env + "-nacos")
                .instanceId("inst-" + env)
                .instanceName("inst-" + env)
                .namespaceId("public")
                .namespaceName("public")
                .group(env)
                .dataId(product.name().toLowerCase() + ".properties")
                .connectionLocator(loc)
                .safeAttributes(Collections.<String, String>emptyMap())
                .build();
        return InfrastructureSource.builder()
                .sourceKey(KEY_FACTORY.sourceKey(draft))
                .providerType(InfrastructureProviderType.NACOS)
                .environment(env)
                .regionId("cn-shanghai")
                .productType(product)
                .registrationAlias(env + "-nacos")
                .instanceId("inst-" + env)
                .instanceName("inst-" + env)
                .namespaceId("public")
                .namespaceName("public")
                .group(env)
                .dataId(product.name().toLowerCase() + ".properties")
                .connectionLocator(loc)
                .safeAttributes(Collections.<String, String>emptyMap())
                .build();
    }

    @SuppressWarnings("unchecked")
    private static InfrastructureConnectionResolver resolverFor(final ResolvedInfrastructureConnection conn) {
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        when(resolver.withResolvedConnection(any(SourceLocator.class), any(Function.class)))
                .thenAnswer(inv -> {
                    Function<ResolvedInfrastructureConnection, Object> fn = inv.getArgument(1);
                    return fn.apply(conn);
                });
        return resolver;
    }

    @Test
    void milvusPanelPrefersRoUserAndRefusesRwFallbackOnProd() {
        SourceLocator prodLoc = locator("prod", "MILVUS");
        InfrastructureSource prodSource = source("prod", InfrastructureProductType.MILVUS, prodLoc);
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("milvus:col1")
                .productType(InfrastructureProductType.MILVUS)
                .resourceType(InfrastructureResourceType.COLLECTION)
                .resourceName("col1")
                .build();

        // 1) 生产仅有 rwUser/rw_passwd -> 必须 fail-closed 拒探（绝不回退 rwUser）
        Map<String, String> rwOnlyFields = new LinkedHashMap<String, String>();
        rwOnlyFields.put("endpointHost", "10.0.0.10");
        rwOnlyFields.put("proxyPort", "19530");
        rwOnlyFields.put("rwUser", "milvus_rw_admin");
        Map<String, String> rwOnlySecrets = new LinkedHashMap<String, String>();
        rwOnlySecrets.put("rw_passwd", "rw-secret");
        ResolvedInfrastructureConnection rwOnlyConn = new ResolvedInfrastructureConnection(
                prodLoc, "Milvus Prod", "10.0.0.10:19530", "milvus_rw_admin",
                SecretState.AVAILABLE, "SUCCESS", null, rwOnlyFields, rwOnlySecrets,
                Collections.<String, String>emptyMap());

        MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
        InfrastructureMilvusCollectionDetailPanelProvider provider =
                new InfrastructureMilvusCollectionDetailPanelProvider(
                        dataPlane, resolverFor(rwOnlyConn), new InfrastructureModuleProperties());

        InfrastructureCatalogException denied = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider.buildPanels(prodSource, target));
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, denied.getErrorCode());
        verify(dataPlane, never()).describeCollectionFields(anyString(), any(), any(), anyInt(), anyString());

        // 2) 生产同时有 roUser + rwUser -> 必须选 roUser 与 ro_passwd
        Map<String, String> dualFields = new LinkedHashMap<String, String>();
        dualFields.put("endpointHost", "10.0.0.10");
        dualFields.put("proxyPort", "19530");
        dualFields.put("roUser", "milvus_ro_reader");
        dualFields.put("rwUser", "milvus_rw_admin");
        Map<String, String> dualSecrets = new LinkedHashMap<String, String>();
        dualSecrets.put("ro_passwd", "ro-secret-pass");
        dualSecrets.put("rw_passwd", "rw-secret-pass");
        ResolvedInfrastructureConnection dualConn = new ResolvedInfrastructureConnection(
                prodLoc, "Milvus Prod", "10.0.0.10:19530", "milvus_ro_reader",
                SecretState.AVAILABLE, "SUCCESS", null, dualFields, dualSecrets,
                Collections.<String, String>emptyMap());

        final AtomicReference<String> usedUser = new AtomicReference<String>();
        final AtomicReference<String> usedPwd = new AtomicReference<String>();
        MilvusCatalogDataPlane capturePlane = new MilvusCatalogDataPlane() {
            @Override
            public List<String> listCollections(String baseUri, String username, char[] password, int timeoutSeconds) {
                return Collections.singletonList("col1");
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                Map<String, String> row = new LinkedHashMap<String, String>();
                row.put("name", "col1");
                row.put("rowCount", "10");
                row.put("dimension", "768");
                return Collections.singletonList(row);
            }

            @Override
            public List<Map<String, String>> describeCollectionFields(
                    String baseUri, String username, char[] password, int timeoutSeconds, String collectionName) {
                usedUser.set(username);
                usedPwd.set(password == null ? "" : new String(password));
                return Collections.emptyList();
            }

            @Override
            public String getLoadState(
                    String baseUri, String username, char[] password, int timeoutSeconds, String collectionName) {
                return "Loaded";
            }
        };

        InfrastructureMilvusCollectionDetailPanelProvider dualProvider =
                new InfrastructureMilvusCollectionDetailPanelProvider(
                        capturePlane, resolverFor(dualConn), new InfrastructureModuleProperties());
        InfrastructureResourcePanelVO panel = dualProvider.buildPanels(prodSource, target);
        assertNotNull(panel);
        assertEquals("milvus_ro_reader", usedUser.get());
        assertEquals("ro-secret-pass", usedPwd.get());
    }

    @Test
    void milvusScannerRefusesRwFallbackOnProd() {
        SourceLocator prodLoc = locator("prod", "MILVUS");
        InfrastructureSource prodSource = source("prod", InfrastructureProductType.MILVUS, prodLoc);
        Map<String, String> rwOnlyFields = new LinkedHashMap<String, String>();
        rwOnlyFields.put("endpointHost", "10.0.0.10");
        rwOnlyFields.put("proxyPort", "19530");
        rwOnlyFields.put("rwUser", "milvus_rw_admin");
        Map<String, String> rwOnlySecrets = new LinkedHashMap<String, String>();
        rwOnlySecrets.put("rw_passwd", "rw-secret");
        ResolvedInfrastructureConnection rwOnlyConn = new ResolvedInfrastructureConnection(
                prodLoc, "Milvus Prod", "10.0.0.10:19530", "milvus_rw_admin",
                SecretState.AVAILABLE, "SUCCESS", null, rwOnlyFields, rwOnlySecrets,
                Collections.<String, String>emptyMap());

        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);

        InfrastructureMilvusResourceScanner scanner = new InfrastructureMilvusResourceScanner(
                mock(AliyunCloudInventoryGateway.class), policy,
                resolverFor(rwOnlyConn), dataPlane, new InfrastructureModuleProperties());

        // 1) scan 生产仅有 rwUser -> 必须 PARTIAL + READONLY_CREDENTIAL_REQUIRED，绝不访问数据面
        InfrastructureScanBatch batch = scanner.scan(
                prodSource, EnumSet.of(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.COLLECTION));
        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, batch.getErrorCode());
        verify(dataPlane, never()).listCollectionsDetailed(anyString(), any(), any(), anyInt());

        // 2) verify 生产仅有 rwUser -> 必须 FAILED + READONLY_CREDENTIAL_REQUIRED，绝不访问数据面
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("milvus:col1")
                .productType(InfrastructureProductType.MILVUS)
                .resourceType(InfrastructureResourceType.COLLECTION)
                .resourceName("col1")
                .build();
        InfrastructureVerificationResult verifyResult = scanner.verify(
                prodSource, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FAILED, verifyResult.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, verifyResult.getErrorCode());
        verify(dataPlane, never()).listCollections(anyString(), any(), any(), anyInt());

        // 3) 生产同时配置 roUser + rwUser -> scan 必须优先选用 roUser/ro_passwd
        Map<String, String> dualFields = new LinkedHashMap<String, String>();
        dualFields.put("endpointHost", "10.0.0.10");
        dualFields.put("proxyPort", "19530");
        dualFields.put("roUser", "milvus_ro_reader");
        dualFields.put("rwUser", "milvus_rw_admin");
        Map<String, String> dualSecrets = new LinkedHashMap<String, String>();
        dualSecrets.put("ro_passwd", "ro-secret-pass");
        dualSecrets.put("rw_passwd", "rw-secret-pass");
        ResolvedInfrastructureConnection dualConn = new ResolvedInfrastructureConnection(
                prodLoc, "Milvus Prod", "10.0.0.10:19530", "milvus_ro_reader",
                SecretState.AVAILABLE, "SUCCESS", null, dualFields, dualSecrets,
                Collections.<String, String>emptyMap());
        final AtomicReference<String> seenUser = new AtomicReference<String>();
        final AtomicReference<String> seenPwd = new AtomicReference<String>();
        MilvusCatalogDataPlane capturePlane = new MilvusCatalogDataPlane() {
            @Override
            public List<String> listCollections(String baseUri, String username, char[] password, int timeoutSeconds) {
                return Collections.singletonList("col1");
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                seenUser.set(username);
                seenPwd.set(password == null ? "" : new String(password));
                return Collections.singletonList(Collections.singletonMap("name", "col1"));
            }
        };
        InfrastructureMilvusResourceScanner dualScanner = new InfrastructureMilvusResourceScanner(
                mock(AliyunCloudInventoryGateway.class), policy,
                resolverFor(dualConn), capturePlane, new InfrastructureModuleProperties());
        InfrastructureScanBatch okBatch = dualScanner.scan(
                prodSource, EnumSet.of(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.COLLECTION));
        assertEquals(InfrastructureScanStatus.SUCCESS, okBatch.getStatus());
        assertEquals("milvus_ro_reader", seenUser.get());
        assertEquals("ro-secret-pass", seenPwd.get());
    }

    @Test
    void milvusInstancePanelRespectsCancelContextAndBoundedDeadline() {
        SourceLocator qaLoc = locator("qa", "MILVUS");
        InfrastructureSource qaSource = source("qa", InfrastructureProductType.MILVUS, qaLoc);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("endpointHost", "10.0.0.10");
        fields.put("proxyPort", "19530");
        fields.put("roUser", "ro");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                qaLoc, "Milvus QA", "10.0.0.10:19530", "ro",
                SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("ro_passwd", "ro-pwd"),
                Collections.<String, String>emptyMap());

        MilvusCatalogDataPlane slowPlane = new MilvusCatalogDataPlane() {
            @Override
            public List<String> listCollections(String baseUri, String username, char[] password, int timeoutSeconds) {
                return Arrays.asList("c1", "c2");
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                Map<String, String> row1 = Collections.singletonMap("name", "c1");
                Map<String, String> row2 = Collections.singletonMap("name", "c2");
                return Arrays.asList(row1, row2);
            }

            @Override
            public String getLoadState(
                    String baseUri, String username, char[] password, int timeoutSeconds, String collectionName) {
                try {
                    Thread.sleep(5000L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return "Loaded";
            }
        };

        InfrastructureMilvusCollectionDetailPanelProvider provider =
                new InfrastructureMilvusCollectionDetailPanelProvider(
                        slowPlane, resolverFor(conn), new InfrastructureModuleProperties());
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("milvus:inst")
                .productType(InfrastructureProductType.MILVUS)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("inst-qa")
                .build();

        // 1) 预取消令牌：立即抛 CancellationException
        InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.create("req-milvus-cancel", 5000L);
        token.cancel("client closed");
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(token)) {
            assertThrows(CancellationException.class, () -> provider.buildPanels(qaSource, target));
        }

        // 2) 有界截止（300ms 预算下不会等慢 getLoadState 5s，在预算内优雅降级返回）
        long start = System.currentTimeMillis();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enterNew("req-milvus-budget", 300L)) {
            try {
                InfrastructureResourcePanelVO panel = provider.buildPanels(qaSource, target);
                assertNotNull(panel);
            } catch (CancellationException expectedOnExpiry) {
                // 请求总截止到期提前抛出同样符合预期
            }
        }
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed < 1500L, "Milvus 实例面板应在预算内收敛，实际=" + elapsed + "ms");
    }

    @Test
    void redisPanelCapsTimeoutAt1800msRespectsCancelAndSharesClientResources() {
        assertSame(
                InfrastructureRedisInstanceDetailPanelProvider.sharedClientResources(),
                InfrastructureRedisInstanceDetailPanelProvider.sharedClientResources(),
                "Lettuce ClientResources 必须为进程级单例");

        SourceLocator qaLoc = locator("qa", "REDIS");
        InfrastructureSource qaSource = source("qa", InfrastructureProductType.REDIS, qaLoc);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.0.0.20");
        fields.put("port", "6379");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                qaLoc, "Redis QA", "10.0.0.20:6379", "",
                SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("password", "redis-pwd"),
                Collections.<String, String>emptyMap());

        RedisCatalogDataPlane slowPlane = new RedisCatalogDataPlane() {
            @Override
            public Map<String, String> fetchInstanceInfo(String host, int port, boolean ssl, String username,
                                                         char[] password, int connectTimeoutSeconds,
                                                         int operationTimeoutSeconds) {
                return Collections.emptyMap();
            }

            @Override
            public Map<String, Map<String, String>> fetchInfoSections(String host, int port, boolean ssl,
                                                                      String username, char[] password,
                                                                      int connectTimeoutSeconds,
                                                                      int operationTimeoutSeconds) {
                try {
                    Thread.sleep(5000L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return Collections.emptyMap();
            }
        };

        InfrastructureRedisInstanceDetailPanelProvider provider =
                new InfrastructureRedisInstanceDetailPanelProvider(
                        slowPlane, resolverFor(conn), mock(AliyunCloudInventoryGateway.class));
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("redis:inst")
                .productType(InfrastructureProductType.REDIS)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("redis-qa")
                .build();

        // 1) 已取消上下文立即抛出 CancellationException
        InfrastructureCancelContext.CancelToken cancelled = InfrastructureCancelContext.create("req-redis-cancel", 5000L);
        cancelled.cancel("aborted");
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(cancelled)) {
            assertThrows(CancellationException.class, () -> provider.buildPanels(qaSource, target));
        }

        // 2) 短预算（200ms）内快速降级返回，绝不等待 5s
        long start = System.currentTimeMillis();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enterNew("req-redis-budget", 200L)) {
            try {
                InfrastructureResourcePanelVO vo = provider.buildPanels(qaSource, target);
                assertNotNull(vo);
            } catch (CancellationException expectedOnExpiry) {
                // 整请求截止先到期时抛 CancellationException 同样符合预期
            }
        }
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed < 1500L, "Redis 面板受预算约束应在 1.5s 内返回，实际=" + elapsed + "ms");
    }

    @Test
    void nacosPanelRespectsCancelContextAndTimeoutCapWithCleanShutdown() throws Exception {
        SourceLocator qaLoc = locator("qa", "NACOS");
        InfrastructureSource qaSource = source("qa", InfrastructureProductType.NACOS, qaLoc);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.0.0.30");
        fields.put("port", "8848");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                qaLoc, "Nacos QA", "10.0.0.30:8848", "nacos",
                SecretState.AVAILABLE, "SUCCESS", null, fields,
                Collections.singletonMap("password", "nacos-pwd"),
                Collections.<String, String>emptyMap());

        InfrastructureNacosServiceDetailPanelProvider provider =
                new InfrastructureNacosServiceDetailPanelProvider(
                        resolverFor(conn), new InfrastructureModuleProperties());
        final AtomicBoolean shutDownCalled = new AtomicBoolean(false);
        NamingService slowNaming = mock(NamingService.class);
        when(slowNaming.getAllInstances(anyString())).thenAnswer(inv -> {
            Thread.sleep(5000L);
            return Collections.<Instance>emptyList();
        });
        org.mockito.Mockito.doAnswer(inv -> {
            shutDownCalled.set(true);
            return null;
        }).when(slowNaming).shutDown();
        provider.setNamingServiceFactory(props -> slowNaming);

        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("nacos:svc")
                .productType(InfrastructureProductType.NACOS)
                .resourceType(InfrastructureResourceType.SERVICE)
                .resourceName("quote-service")
                .build();

        // 1) 已取消上下文直接抛 CancellationException
        InfrastructureCancelContext.CancelToken cancelled = InfrastructureCancelContext.create("req-nacos-cancel", 5000L);
        cancelled.cancel("aborted");
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(cancelled)) {
            assertThrows(CancellationException.class, () -> provider.buildPanels(qaSource, target));
        }

        // 2) 短预算超时后取消并调用 shutDown()
        long start = System.currentTimeMillis();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enterNew("req-nacos-timeout", 250L)) {
            assertThrows(RuntimeException.class, () -> provider.buildPanels(qaSource, target));
        }
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed < 1500L, "Nacos 面板应在预算内及时终止，实际=" + elapsed + "ms");
        assertTrue(shutDownCalled.get(), "超时/取消后必须调用 NamingService.shutDown()");
    }
}
