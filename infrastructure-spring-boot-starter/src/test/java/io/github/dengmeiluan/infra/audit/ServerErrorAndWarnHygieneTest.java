package io.github.dengmeiluan.infra.audit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.config.InfrastructureAutoConfiguration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionPolicy;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.InfrastructureSecretAccessPolicy;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.detail.InfrastructureNacosServiceDetailPanelProvider;
import io.github.dengmeiluan.infra.detail.InfrastructureRedisInstanceDetailPanelProvider;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqCredentialGuard;
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqProvider;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.web.InfrastructureExceptionHandler;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Wave 4 Task 13 TDD 守卫：
 * 1. 默认审计补强不再是 NoOp，500 DATA_STORE_UNAVAILABLE 自动落入统一安全审计且按 path+errorCode 1 分钟去重；
 * 2. [RO-BYPASS] 列表能力评估不再刷 WARN，仅实际 reveal/copy/handoff 记 WARN；
 * 3. 未启用自建 RocketMQ 时静默短路返回空集，不抛异常、不刷 WARN；
 * 4. Nacos/Redis 详情面板收敛为 Spring 托管有界线程池（拒绝 newCachedThreadPool）。
 */
class ServerErrorAndWarnHygieneTest {

    @Test
    void captures500DataStoreUnavailableIntoUnifiedSecurityAuditWithOneMinuteDedup() throws Exception {
        InfrastructureAuditEnrichment enrichment =
                new InfrastructureAutoConfiguration().infrastructureAuditEnrichment();
        assertFalse(enrichment instanceof NoOpInfrastructureAuditEnrichment,
                "默认 InfrastructureAuditEnrichment 应写入 request attribute 而非 NoOp 丢弃");

        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        AtomicLong nowMs = new AtomicLong(System.currentTimeMillis());
        InfrastructureSecurityContext secCtx = mock(InfrastructureSecurityContext.class);
        InfraUser human = new InfraUser(7L, "ops-alice", Collections.<String>emptySet());
        when(secCtx.currentUser()).thenReturn(human);

        InfraSecurityAuditService auditService = new InfraSecurityAuditService(
                store, null, null, () -> null, () -> secCtx, nowMs::get, null);
        InfrastructureExceptionHandler exceptionHandler = new InfrastructureExceptionHandler(enrichment);
        InfrastructureSecurityDenialAuditFilter filter =
                new InfrastructureSecurityDenialAuditFilter(() -> auditService, () -> secCtx);

        // 第 1 次：POST /api/infrastructure/connections 触发 DataAccessException -> 500 DATA_STORE_UNAVAILABLE
        runFailingRequest(filter, exceptionHandler, "POST", "/api/infrastructure/connections");
        List<InfraSecurityAuditRecord> afterFirst = queryAll(store);
        assertEquals(1, afterFirst.size(), "500 DATA_STORE_UNAVAILABLE 必须落入统一安全审计");
        InfraSecurityAuditRecord first = afterFirst.get(0);
        assertEquals(InfraSecurityAuditRecord.OUTCOME_FAILED, first.getOutcome());
        assertEquals("DATA_STORE_UNAVAILABLE", first.getErrorCode());
        assertEquals("/api/infrastructure/connections", first.getPath());
        assertEquals(InfraSecurityAuditRecord.RISK_HIGH, first.getRiskLevel());

        // 第 2 次：10s 内同 path + errorCode 必须去重
        nowMs.addAndGet(10_000L);
        runFailingRequest(filter, exceptionHandler, "POST", "/api/infrastructure/connections");
        assertEquals(1, queryAll(store).size(), "1 分钟内同 path+errorCode 必须去重");

        // 第 3 次：同一窗口内不同 path 不得被错误吞掉
        nowMs.addAndGet(5_000L);
        runFailingRequest(filter, exceptionHandler, "GET", "/api/infrastructure/resource-locator/options");
        assertEquals(2, queryAll(store).size(), "不同 path 的 500 故障不得互相去重");

        // 第 4 次：超过 60s 窗口后同 path 应重新落盘
        nowMs.addAndGet(61_000L);
        runFailingRequest(filter, exceptionHandler, "POST", "/api/infrastructure/connections");
        assertEquals(3, queryAll(store).size(), "超过 1 分钟去重窗口后应再次捕获");
    }

    @Test
    void roBypassListPathDoesNotEmitWarnWhileRevealCopyHandoffDo() {
        InfrastructureSecretAccessPolicy policy =
                new InfrastructureSecretAccessPolicy(
                        new InfrastructureConnectionPolicy(new InfrastructureModuleProperties()));
        SourceLocator locator = new SourceLocator(
                "prod-ro-db", "src-prod-ro-db", "cn-shanghai", "inst-prod", "prod-nacos",
                "ns-prod", "prod", "public", "mysql_ro_conn.properties", "properties", "SYNTHETIC", "MYSQL");
        Map<String, String> safeFields = new HashMap<String, String>();
        safeFields.put("credentialMode", "READ_ONLY_PREFIX");
        Map<String, String> secrets = Collections.singletonMap("ro_passwd", "ro-secret");
        Map<String, String> copies = Collections.singletonMap("READ_ONLY_PROPERTIES", "ro_passwd=ro-secret");
        ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                locator, "mysql_ro_conn.properties", "db.example.test:3306", "ops_ro",
                SecretState.AVAILABLE, "SUCCESS", null, safeFields, secrets, copies);

        Logger logger = (Logger) LoggerFactory.getLogger(InfrastructureSecretAccessPolicy.class);
        Level prevLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            // 1) 列表能力计算路径：不打 WARN
            policy.capabilitiesFor(resolved, null, "prod", Instant.now());
            long listWarns = countRoBypassWarns(appender.list);
            assertEquals(0L, listWarns, "capabilitiesFor 列表评估路径不得刷 [RO-BYPASS] WARN");

            // 2) 真正 reveal / copy / handoff 仍必须记 WARN 留痕
            policy.requireUiReadOnlyRevealAllowed(resolved, null, "prod", "ro_passwd", Instant.now());
            policy.requireUiReadOnlyCopyAllowed(resolved, null, "prod", "READ_ONLY_PROPERTIES", Instant.now());
            policy.requireHandoffAllowed(resolved, null, "PROD", Instant.now());
            long sensitiveWarns = countRoBypassWarns(appender.list);
            assertTrue(sensitiveWarns >= 3L,
                    "reveal/copy/handoff 走 READ_ONLY_PREFIX 通道必须继续记 WARN，实际=" + sensitiveWarns);
        } finally {
            logger.detachAppender(appender);
            // LEVEL-RESTORE
            logger.setLevel(prevLevel);
            appender.stop();
        }
    }

    @Test
    void disabledSelfHostedRocketMqProviderShortCircuitsSilently() {
        InfrastructureSelfHostedRocketMqProperties props = new InfrastructureSelfHostedRocketMqProperties();
        // 默认 enabled=false，且未配用户名密码
        assertFalse(props.isEnabled());
        InfrastructureSelfHostedRocketMqProvider provider = new InfrastructureSelfHostedRocketMqProvider(
                props,
                new InfrastructureSelfHostedRocketMqCredentialGuard(props),
                Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC));

        InfrastructureScanScope scope = InfrastructureScanScope.builder()
                .environment("prod")
                .providerTypes(Collections.singleton(InfrastructureProviderType.SELF_HOSTED))
                .productTypes(Collections.singleton(InfrastructureProductType.ROCKETMQ))
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.TOPIC))
                .regionIds(Collections.emptySet())
                .registrationAliases(Collections.emptySet())
                .build();

        InfrastructureSourceDiscovery result = provider.discoverSources(scope);
        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertTrue(result.getSources().isEmpty());
        assertNull(result.getErrorCode());
    }

    @Test
    void detailPanelProvidersUseBoundedSpringManagedThreadPools() throws Exception {
        InfrastructureNacosServiceDetailPanelProvider nacosProvider =
                new InfrastructureNacosServiceDetailPanelProvider(
                        mock(InfrastructureConnectionResolver.class),
                        new InfrastructureModuleProperties());
        InfrastructureRedisInstanceDetailPanelProvider redisProvider =
                new InfrastructureRedisInstanceDetailPanelProvider(
                        mock(RedisCatalogDataPlane.class),
                        mock(InfrastructureConnectionResolver.class),
                        mock(AliyunCloudInventoryGateway.class));

        assertTrue(nacosProvider instanceof DisposableBean,
                "Nacos 详情面板 Provider 必须实现 DisposableBean 以随 Spring 容器优雅关闭线程池");
        assertTrue(redisProvider instanceof DisposableBean,
                "Redis 详情面板 Provider 必须实现 DisposableBean 以随 Spring 容器优雅关闭线程池");

        try {
            assertBoundedExecutor(nacosProvider, "Nacos");
            assertBoundedExecutor(redisProvider, "Redis");
        } finally {
            ((DisposableBean) nacosProvider).destroy();
            ((DisposableBean) redisProvider).destroy();
        }
    }

    private static void assertBoundedExecutor(Object provider, String name) throws Exception {
        ThreadPoolExecutor found = null;
        for (Field field : provider.getClass().getDeclaredFields()) {
            if (ExecutorService.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                Object value = field.get(provider);
                assertNotNull(value, name + " executor 不得为 null");
                assertTrue(value instanceof ThreadPoolExecutor, name + " executor 必须为 ThreadPoolExecutor");
                found = (ThreadPoolExecutor) value;
                assertTrue(found.getMaximumPoolSize() > 0 && found.getMaximumPoolSize() <= 32,
                        name + " 线程池上限必须有界（<=32），实际=" + found.getMaximumPoolSize());
                BlockingQueue<Runnable> queue = found.getQueue();
                long capacity = (long) queue.size() + (long) queue.remainingCapacity();
                assertTrue(capacity > 0 && capacity <= 256,
                        name + " 队列容量必须有界（1..256，禁止无界队列或无缓冲 SynchronousQueue），实际=" + capacity);
            }
        }
        assertNotNull(found, name + " 未找到 ExecutorService 字段");
    }

    private static void runFailingRequest(InfrastructureSecurityDenialAuditFilter filter,
                                          InfrastructureExceptionHandler handler,
                                          String method,
                                          String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        try {
            filter.doFilter(request, response, new FilterChain() {
                @Override
                public void doFilter(ServletRequest req, ServletResponse res) {
                    ResponseEntity<?> entity = handler.handleDataAccess(
                            new DataAccessResourceFailureException("Simulated PolarDB connection reset"),
                            request);
                    response.setStatus(entity.getStatusCodeValue());
                }
            });
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private static List<InfraSecurityAuditRecord> queryAll(InMemoryInfraSecurityAuditStore store) {
        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setPageSize(50);
        return store.query(filter);
    }

    private static long countRoBypassWarns(List<ILoggingEvent> events) {
        long count = 0L;
        for (ILoggingEvent event : events) {
            if (event.getLevel() == Level.WARN
                    && event.getFormattedMessage() != null
                    && event.getFormattedMessage().contains("[RO-BYPASS]")) {
                count++;
            }
        }
        return count;
    }
}
