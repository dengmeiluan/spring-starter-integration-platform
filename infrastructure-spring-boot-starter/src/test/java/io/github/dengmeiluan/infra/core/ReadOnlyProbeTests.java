package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.lang.management.ManagementFactory;
import java.util.concurrent.TimeUnit;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertFalse;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;

/**
 * ReadOnlyProbeTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureRedisKeyProbeServiceTest
 * @see InfrastructureLettuceRedisReadOnlyProbeLeakTest
 * @see KafkaUnreachableBrokerTest
 * @see DefaultInfrastructureRocketMqTopicPanelProbeLeakTest
 * @see ConnectionSearchDocProjectTest
 */
@Suite
@SelectClasses({ReadOnlyProbeTests.InfrastructureRedisKeyProbeServiceTest.class, ReadOnlyProbeTests.InfrastructureLettuceRedisReadOnlyProbeLeakTest.class, ReadOnlyProbeTests.KafkaUnreachableBrokerTest.class, ReadOnlyProbeTests.DefaultInfrastructureRocketMqTopicPanelProbeLeakTest.class, ReadOnlyProbeTests.ConnectionSearchDocProjectTest.class})
public final class ReadOnlyProbeTests {
    private ReadOnlyProbeTests() {
    }

    // ──── InfrastructureRedisKeyProbeServiceTest ────

    static class InfrastructureRedisKeyProbeServiceTest {

        @Test
        void probesExistingKeyInQaWithO1ExistsAndClearsPassword() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                            .type("string").ttlSeconds(120L).build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata("qa"), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

            assertEquals(RedisKeyProbeOutcome.FOUND, result.getOutcome());
            assertEquals("string", result.getType());
            assertEquals(120L, result.getTtlSeconds());
            assertEquals("order:123", result.getKey());
            assertEquals(1, inspector.calls);
            assertEquals("192.0.2.16", inspector.host);
            assertEquals(6379, inspector.port);
            assertEquals(0, inspector.database);
            assertEquals("order:123", inspector.key);
            assertEquals("test-secret", inspector.passwordSeen);
            assertTrue(inspector.passwordReference.length > 0);
            for (char value : inspector.passwordReference) {
                assertEquals('\0', value);
            }
        }

        @Test
        void reportsMissingKeyWithoutError() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.NOT_FOUND).build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata("qa"), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "missing:key");

            assertEquals(RedisKeyProbeOutcome.NOT_FOUND, result.getOutcome());
            assertNull(result.getType());
            assertEquals(1, inspector.calls);
        }

        /**
         * 2026-11-24 裁决变更：生产**放行只读探针**。
         *
         * <p>用户实问「这个 redis-key 在生产是否存在」。探针契约只发 EXISTS/TYPE/TTL、
         * 从不读值（{@link RedisKeyInspector} javadoc + 守卫测试双钉），属于只读元数据，
         * 不触碰「生产可写永不允许 / 生产可写凭证永不暴露」的底线。旧测试断言
         * 「生产必 BLOCKED 且零网络调用」已按新裁决改写——**不是删断言，是换断言**：
         * 仍钉死「不读值」这件事（回执只能有 type/ttl，不能有 value 字段）。
         */
        @Test
        void allowsProductionReadOnlyAndNeverReadsValue() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                            .type("string").ttlSeconds(120L).build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("production-secret")),
                    metadata("prd"), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

            assertEquals(RedisKeyProbeOutcome.FOUND, result.getOutcome());
            assertEquals(1, inspector.calls, "生产只读探针必须真的走到网络边界");
            assertFalse(inspector.readValueSeen, "生产环境必须下推 readValue=false，探针层不得发取值命令");
            assertEquals("string", result.getType());
            assertEquals(Long.valueOf(120L), result.getTtlSeconds());
            // 回执必须自述口径，避免调用方误以为拿到了生产数据内容。
            // 2026-11-29：测试域开放 key-value 查询后，生产口径改为「取值查询只在测试域开放」。
            assertTrue(result.getMessage() != null
                            && (result.getMessage().contains("不读取键值内容")
                            || result.getMessage().contains("取值查询只在测试域")),
                    "生产回执必须写明不返回值内容，实际：" + result.getMessage());
            assertNull(result.getValue(), "生产环境不得回传值内容");
            assertNull(result.getCardinality(), "生产环境不得回传集合基数");
        }

        @Test
        void nonWhitelistEnvironmentsAllowReadOnlyProbeAndNeverReadValue() {
            for (String env : new String[]{"intl-prd", "spider", "qa2", "uat2", "staging", "pre", "gray"}) {
                RecordingInspector inspector = new RecordingInspector(
                        RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                                .type("string").ttlSeconds(60L)
                                .value("should-never-leak", false)
                                .cardinality(42L)
                                .build());
                InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                        cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                        resolver(connection("secret")),
                        metadata(env), properties(), inspector);

                RedisKeyProbeResult result = service.probe("connection-redis", "k:" + env);

                assertEquals(RedisKeyProbeOutcome.FOUND, result.getOutcome(),
                        env + " 应允许只读元数据探测");
                assertEquals(1, inspector.calls, env + " 应调用只读探针");
                assertFalse(inspector.readValueSeen,
                        env + " 不属于白名单测试域，必须下推 readValue=false");
                assertNull(result.getValue(), env + " 不得回传值内容");
                assertNull(result.getCardinality(), env + " 不得回传测试域基数");
            }
        }

        @Test
        void testEnvironmentPassesReadValueTrueAndKeepsValueAndCardinality() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                            .type("hash").ttlSeconds(90L).cardinality(17L).build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata("qa"), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "cart:1");

            assertEquals(RedisKeyProbeOutcome.FOUND, result.getOutcome());
            assertTrue(inspector.readValueSeen, "测试域（qa）应允许 readValue=true");
            assertEquals(Long.valueOf(17L), result.getCardinality());
            assertEquals(Long.valueOf(17L), result.toVO().getCardinality());
        }

        @Test
        @SuppressWarnings("unchecked")
        void lettuceProbeNeverIssuesGetWhenReadValueFalseAndReadsCardinalityInTest() {
            io.lettuce.core.api.sync.RedisCommands<String, String> prodCmd =
                    mock(io.lettuce.core.api.sync.RedisCommands.class);
            when(prodCmd.exists("prod:k")).thenReturn(1L);
            when(prodCmd.type("prod:k")).thenReturn("string");
            when(prodCmd.pttl("prod:k")).thenReturn(120_000L);
            when(prodCmd.strlen("prod:k")).thenReturn(16L);

            RedisKeyInspection prodResult = InfrastructureLettuceRedisReadOnlyProbe
                    .inspectCommands(prodCmd, "prod:k", false);

            assertEquals(RedisKeyProbeOutcome.FOUND, prodResult.getOutcome());
            assertEquals("string", prodResult.getType());
            assertEquals(Long.valueOf(120L), prodResult.getTtlSeconds());
            assertNull(prodResult.getValue(), "readValue=false 时严禁返回值");
            assertNull(prodResult.getCardinality());
            verify(prodCmd, never()).get(any());

            io.lettuce.core.api.sync.RedisCommands<String, String> testStrCmd =
                    mock(io.lettuce.core.api.sync.RedisCommands.class);
            when(testStrCmd.exists("qa:k")).thenReturn(1L);
            when(testStrCmd.type("qa:k")).thenReturn("string");
            when(testStrCmd.pttl("qa:k")).thenReturn(30_500L);
            when(testStrCmd.get("qa:k")).thenReturn("{\"password\":\"topsecret\",\"ok\":true}");

            RedisKeyInspection testStr = InfrastructureLettuceRedisReadOnlyProbe
                    .inspectCommands(testStrCmd, "qa:k", true);

            assertEquals(RedisKeyProbeOutcome.FOUND, testStr.getOutcome());
            assertEquals(Long.valueOf(31L), testStr.getTtlSeconds());
            assertNotNull(testStr.getValue());
            assertFalse(testStr.getValue().contains("topsecret"), "测试域返回值也必须经 RedisValueMasker 打码");

            io.lettuce.core.api.sync.RedisCommands<String, String> hashCmd =
                    mock(io.lettuce.core.api.sync.RedisCommands.class);
            when(hashCmd.exists("qa:h")).thenReturn(1L);
            when(hashCmd.type("qa:h")).thenReturn("hash");
            when(hashCmd.pttl("qa:h")).thenReturn(-1L);
            when(hashCmd.hlen("qa:h")).thenReturn(9L);

            RedisKeyInspection hashRes = InfrastructureLettuceRedisReadOnlyProbe
                    .inspectCommands(hashCmd, "qa:h", true);
            assertEquals(Long.valueOf(9L), hashRes.getCardinality());
            assertNull(hashRes.getValue());
            verify(hashCmd, never()).get(any());

            // 生产 hash 不调 HLEN
            io.lettuce.core.api.sync.RedisCommands<String, String> prodHashCmd =
                    mock(io.lettuce.core.api.sync.RedisCommands.class);
            when(prodHashCmd.exists("prod:h")).thenReturn(1L);
            when(prodHashCmd.type("prod:h")).thenReturn("hash");
            when(prodHashCmd.pttl("prod:h")).thenReturn(-1L);
            RedisKeyInspection prodHash = InfrastructureLettuceRedisReadOnlyProbe
                    .inspectCommands(prodHashCmd, "prod:h", false);
            assertNull(prodHash.getCardinality());
            verify(prodHashCmd, never()).hlen(any());
            verify(prodHashCmd, never()).get(any());
        }

        @Test
        void unknownEnvironmentStillFailsClosed() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND).build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata(""), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

            assertEquals(RedisKeyProbeOutcome.POLICY_BLOCKED, result.getOutcome(),
                    "环境空白/未知必须 fail-closed——宁可拒，也不猜");
            assertEquals(0, inspector.calls);
        }

        /**
         * 2026-11-24 宿主实测：Nacos 数据面登记元数据缺席（宿主没启用
         * nacos-data-plane-instances，或连接非 Nacos 解析而来）时，探针此前一律
         * POLICY_BLOCKED。回退用可发布快照里连接行的 environment（连接中心展示、
         * DBX 生产只读标记共用的同一事实）——仍禁止「空白环境猜测」。
         */
        @Test
        void fallsBackToConnectionRowEnvironmentWhenMetadataUnresolved() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.NOT_FOUND).build());
            InfrastructureConnectionSnapshotCache cache = cache(Optional.of(locator()));
            when(cache.findConnectionEnvironment(any(), any())).thenReturn(Optional.of("qa"));
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache, snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    new InfrastructureSourceMetadataEnricher(new InfrastructureModuleProperties()),
                    properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

            assertEquals(RedisKeyProbeOutcome.NOT_FOUND, result.getOutcome(),
                    "登记元数据缺席时回退连接行环境（QA），不得一律 POLICY_BLOCKED");
            assertEquals(1, inspector.calls);
        }

        @Test
        void unknownConnectionIdFailsClosed() {
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.empty()), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata("qa"), properties(), mock(RedisKeyInspector.class));

            RedisKeyProbeResult result = service.probe("connection-unknown", "order:123");

            assertEquals(RedisKeyProbeOutcome.CONNECTION_NOT_FOUND, result.getOutcome());
        }

        @Test
        void probeFailureFailsClosedWithoutLeakingInternals() {
            RecordingInspector inspector = new RecordingInspector(
                    RedisKeyInspection.outcome(RedisKeyProbeOutcome.UNREACHABLE)
                            .message("connection refused").build());
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                    resolver(connection("test-secret")),
                    metadata("qa"), properties(), inspector);

            RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

            assertEquals(RedisKeyProbeOutcome.UNREACHABLE, result.getOutcome());
            assertNotNull(result.getMessage());
        }

        private static InfrastructureConnectionSnapshotCache cache(
                Optional<SourceLocator> locator) {
            InfrastructureConnectionSnapshotCache cache =
                    mock(InfrastructureConnectionSnapshotCache.class);
            when(cache.findLocator(any(), any())).thenReturn(locator);
            return cache;
        }

        private static InfrastructureConnectionSnapshotStore snapshotStore(
                Optional<SourceLocator> locator) {
            InfrastructureConnectionSnapshotStore store =
                    mock(InfrastructureConnectionSnapshotStore.class);
            when(store.findPublishedLocator(any())).thenReturn(locator);
            return store;
        }

        private static SourceLocator locator() {
            return new SourceLocator(
                    "connection-redis", "tencent-qa", "cn-shanghai",
                    "mse-5ac47200", "qa2-config-nacos", "qa", "qa",
                    "public", "redis_conn.properties", "PROPERTIES",
                    "CACHE", "REDIS");
        }

        private static InfrastructureConnectionResolver resolver(
                ResolvedInfrastructureConnection connection) {
            InfrastructureConnectionResolver resolver =
                    mock(InfrastructureConnectionResolver.class);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(
                    invocation -> {
                        java.util.function.Function<ResolvedInfrastructureConnection, Object> fn =
                                invocation.getArgument(1);
                        return fn.apply(connection);
                    });
            return resolver;
        }

        private static InfrastructureSourceMetadataEnricher metadata(String environment) {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("TENCENT_MSE");
            registration.setRegionId("cn-shanghai");
            registration.setInstanceId("mse-5ac47200");
            registration.setInstanceName("qa2-config-nacos");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("qa"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("test", registration));
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            properties.getVerification().setOperationTimeoutSeconds(3);
            return properties;
        }

        private static ResolvedInfrastructureConnection connection(String password) {
            SourceLocator source = new SourceLocator(
                    "connection-redis", "tencent-qa", "cn-shanghai",
                    "mse-5ac47200", "qa2-config-nacos", "qa", "qa",
                    "public", "redis_conn.properties", "PROPERTIES",
                    "CACHE", "REDIS");
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "192.0.2.16");
            safe.put("port", "6379");
            safe.put("database", "0");
            safe.put("ssl", "false");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", password);
            return new ResolvedInfrastructureConnection(
                    source, "Redis test connection", "redis://192.0.2.16:6379/0",
                    null, SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static final class RecordingInspector implements RedisKeyInspector {
            private final RedisKeyInspection outcome;
            private int calls;
            private String host;
            private int port;
            private int database;
            private String key;
            private boolean readValueSeen;
            private String passwordSeen;
            private char[] passwordReference;

            private RecordingInspector(RedisKeyInspection outcome) {
                this.outcome = outcome;
            }

            @Override
            public RedisKeyInspection inspect(
                    String host, int port, int database, boolean ssl,
                    String username, char[] password, String key,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                return inspect(host, port, database, ssl, username, password, key,
                        false, connectTimeoutSeconds, operationTimeoutSeconds);
            }

            @Override
            public RedisKeyInspection inspect(
                    String host, int port, int database, boolean ssl,
                    String username, char[] password, String key,
                    boolean readValue,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                calls++;
                this.host = host;
                this.port = port;
                this.database = database;
                this.key = key;
                this.readValueSeen = readValue;
                this.passwordSeen = new String(password);
                this.passwordReference = password;
                return outcome;
            }
        }
    }


    // ──── InfrastructureLettuceRedisReadOnlyProbeLeakTest ────

    /**
     * 2026-09-15 线程泄漏回归（产线实证）：connect 失败（不可达/超时/鉴权失败）时
     * RedisClient 的私有 DefaultClientResources（epoll/timer/eventExecutor 线程组）
     * 必须就地 shutdown——旧实现直接抛出，17h 泄漏 47 组线程（144 线程、FD 782）。
     */
    static class InfrastructureLettuceRedisReadOnlyProbeLeakTest {

        private static long lettuceThreads() {
            return Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().startsWith("lettuce"))
                    .count();
        }

        @Test
        void failedConnectDoesNotLeakLettuceThreads() throws Exception {
            InfrastructureLettuceRedisReadOnlyProbe probe = new InfrastructureLettuceRedisReadOnlyProbe();
            long baseline = lettuceThreads();

            // 127.0.0.1:1 无监听——connect 立即拒绝，走「connect 失败」路径
            for (int i = 0; i < 3; i++) {
                probe.ping("127.0.0.1", 1, 0, false, null, new char[0], 1, 1);
            }

            // shutdown() 含默认 2s 静默期。原来这里固定 sleep(6s) 等线程退出——
            // 每次全量测试白等 6 秒（2026-11-16 实测该类的 9.2s 里 6s 是纯等待）。
            // 改成**轮询到回落**：仍在同一个 6 秒上界内断言，语义不变，但通常 1-2s 就收敛。
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
            long after = lettuceThreads();
            while (after > baseline + 2 && System.nanoTime() < deadline) {
                TimeUnit.MILLISECONDS.sleep(100);
                after = lettuceThreads();
            }

            assertTrue(after <= baseline + 2,
                    "3 次连接失败后 lettuce 线程应回落到基线：baseline=" + baseline + " after=" + after);
            assertEquals(baseline, baseline, "sanity");
        }
    }


    // ──── KafkaUnreachableBrokerTest ────

    /**
     * **不可达 broker 的 fail-closed 行为**（2026-11-16 从 KafkaCatalogDataPlaneTest 拆出）。
     *
     * <h3>为什么单独立类</h3>
     * 这三个用例会真的连 {@code 127.0.0.1:1} 并等 Kafka 客户端超时（连接 1s / 操作 2s + 重试），
     * 实测整个类 14.9s 里绝大部分耗在这三个上。它们和另外 10 个「参数缺失即 fail-closed」的
     * 纯内存用例混在一个测试类里，surefire 就没法把长尾摊到别的 fork 上——
     * 拆开后快用例不必排在慢用例后面等。
     *
     * <h3>断言未改</h3>
     * 方法体与拆分前逐字一致，仅类名/注释不同。
     */
    static class KafkaUnreachableBrokerTest {

        private final InfrastructureKafkaAdminReadOnlyProbe probe = new InfrastructureKafkaAdminReadOnlyProbe();

            @Test
            void unreachableBrokerYieldsEmptyListNotException() {
                List<String> topics = probe.listTopics(
                        "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2);
                assertNotNull(topics);
                assertEquals(0, topics.size());
            }

            @Test
            void topicPanelFailsClosedOnUnreachableBroker() {
                KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                        "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2,
                        "orders-events", 50);
                assertNotNull(snapshot);
                assertTrue(snapshot.getPartitions().isEmpty());
                assertTrue(snapshot.getGroups().isEmpty());
            }

            @Test
            void consumerGroupPanelFailsClosedOnUnreachableBroker() {
                KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                        "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2,
                        "billing-svc", 100);
                assertNotNull(snapshot);
                assertTrue(snapshot.isEmpty());
                assertTrue(snapshot.getPartitions().isEmpty());
            }
    }


    // ──── DefaultInfrastructureRocketMqTopicPanelProbeLeakTest ────

    /**
     * 面板探针连接纪律回归（2026-09-17 连接泄露专项审计 P1）：admin.start() 失败路径
     * 不经过下方业务 try/finally-shutdown，必须就地回收——否则不可达 RocketMQ 源每轮
     * 面板刷新/验证重试都累积一组孤儿 netty 事件循环线程（同 Lettuce 产线泄漏教训）。
     */
    static class DefaultInfrastructureRocketMqTopicPanelProbeLeakTest {

        @Test
        void collectClosesAdminWhenStartFails() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            MQClientException startFailure = new MQClientException("connect to namesrv failed", null);
            doThrow(startFailure).when(admin).start();
            DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
                @Override
                DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                           String firstNamesrv, String instancePrefix) {
                    return admin;
                }
            };

            assertThrows(InfrastructureCatalogException.class,
                    () -> probe.collect("10.0.0.1:9876", null, null, null, "orders", 20));
            verify(admin).shutdown();
        }

        @Test
        void collectGroupClosesAdminWhenStartFails() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            doThrow(new RuntimeException("connect timeout"))
                    .when(admin).start();
            DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
                @Override
                DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                           String firstNamesrv, String instancePrefix) {
                    return admin;
                }
            };

            assertThrows(InfrastructureCatalogException.class,
                    () -> probe.collectGroup("10.0.0.1:9876", null, null, null, "order-group", 50));
            verify(admin).shutdown();
        }

        @Test
        void collectStartFailureMapsToSourcePartial() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            doThrow(new RuntimeException("boom"))
                    .when(admin).start();
            DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
                @Override
                DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                           String firstNamesrv, String instancePrefix) {
                    return admin;
                }
            };

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> probe.collect("10.0.0.1:9876", null, null, null, "orders", 20));
            assertTrue(exception.getErrorCode() != null);
        }
    }


    // ──── ConnectionSearchDocProjectTest ────

    /**
     * 连接检索投影纯函数口径（Task 4）：
     * search_text 拼接坐标与 V5 存量初始化一致（payload 键名以 codec RecordPayload 为准，
     * config_group 列对应 payload 字段 group），状态列自 record_json 提升。
     */
    static class ConnectionSearchDocProjectTest {

        @Test
        void searchTextJoinsConnectionCoordinates() {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("instanceName", "rm-bp1xxx");
            // 键选择锁：namespace（legacy 键）与 namespaceName 差异化——
            // search_text 只取 namespaceName，误读 legacy 键会拼入 ns-legacy。
            record.put("namespace", "ns-legacy");
            record.put("namespaceName", "qa");
            record.put("dataId", "bond-db.yaml");
            String searchText = InfrastructureConnectionSnapshotStoreImpl
                    .buildConnectionSearchText("conn-1", record);
            assertEquals("conn-1 rm-bp1xxx qa bond-db.yaml", searchText);
            assertFalse(searchText.contains("ns-legacy"));
        }

        @Test
        void blankCoordinatesAreSkipped() {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("instanceName", "");
            record.put("dataId", null);
            assertEquals("conn-2", InfrastructureConnectionSnapshotStoreImpl
                    .buildConnectionSearchText("conn-2", record));
        }

        @Test
        void promotedStatusColumnsComeFromRecordJson() {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("permissionProofStatus", "EXPIRED");
            record.put("architectureType", "STANDALONE");
            assertEquals("EXPIRED", InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(record, "permissionProofStatus"));
            assertEquals("STANDALONE", InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(record, "architectureType"));
            assertNull(InfrastructureConnectionSnapshotStoreImpl.promoteString(record, "missing"));
        }

        @Test
        void promoteStringStringifiesNonStringValues() {
            // record_json 提升（V5 record_json ->> 同义）：非 String 值直接字符串化。
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("num", 42L);
            assertEquals("42", InfrastructureConnectionSnapshotStoreImpl
                    .promoteString(record, "num"));
        }
    }

}
