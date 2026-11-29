package io.github.dengmeiluan.infra.scanner;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureSourceMetadataEnricher;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RedisKeyInspector;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import io.github.dengmeiluan.infra.vo.NameText;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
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
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import org.junit.jupiter.api.BeforeEach;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * ScannerGuardrailTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureScannerGuardrailTest
 * @see PgDdlBuilderTest
 * @see InfrastructureNacosServiceResourceScannerTest
 */
@Suite
@SelectClasses({ScannerGuardrailTests.InfrastructureScannerGuardrailTest.class, ScannerGuardrailTests.PgDdlBuilderTest.class, ScannerGuardrailTests.InfrastructureNacosServiceResourceScannerTest.class})
public final class ScannerGuardrailTests {
    private ScannerGuardrailTests() {
    }

    // ──── InfrastructureScannerGuardrailTest ────

    /**
     * 扫描器安全护栏统一套件：禁含危险命令、禁持客户端字段、公共方法白名单。
     * 断言自各 scanner 测试类与 InfrastructureRedisKeyProbeServiceTest 原样迁入，行为不变；
     * 构造依赖从未在护栏断言路径上被调用，故以未 stub 的 mock 替代原私有 Recording Gateway。
     * 约定：新增 scanner 或涉连接面服务时，必须在本套件登记对应护栏方法。
     */
    static class InfrastructureScannerGuardrailTest {

        @Test
        void exposesOnlyRedisAndAReadOnlyInfoDataPlane() throws IOException {
            // 2026-09-02 契约修订（用户政策口径：有权限≠用权限去写，仅做账号元数据
            // 提取）：Redis scanner 对齐其余五个 scanner 的形态——允许 resolver 与
            // 专用数据面，但数据面只允许 INFO 只读节读取，危险命令仍源码级禁绝。
            InfrastructureRedisMetadataScanner scanner = new InfrastructureRedisMetadataScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(RedisCatalogDataPlane.class));

            assertEquals(Collections.singleton(InfrastructureProductType.REDIS),
                    scanner.productTypes());
            for (Field field : InfrastructureRedisMetadataScanner.class.getDeclaredFields()) {
                String type = field.getType().getName().toLowerCase();
                assertFalse(type.contains("redisclient") || type.contains("redistemplate")
                        || type.contains("jedis") || type.contains("lettuce"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureRedisMetadataScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                assertFalse(signature.contains("del(") || signature.contains("flush")
                        || signature.contains("set(") || signature.contains("command"),
                        signature);
            }
            assertEquals(new LinkedHashSet<>(Arrays.asList("productTypes", "scan", "verify")),
                    publicMethods);

            String source = new String(Files.readAllBytes(Paths.get(
                    "src/main/java/io/github/dengmeiluan/infra/scanner/InfrastructureRedisMetadataScanner.java")),
                    StandardCharsets.UTF_8);
            assertFalse(Pattern.compile("\b(?:KEYS|SCAN|CONFIG|DEL|FLUSHALL|FLUSHDB|SUBSCRIBE|PUBLISH)\b")
                    .matcher(source).find());
            assertFalse(source.contains("RedisTemplate"));
            assertFalse(source.contains("io.lettuce"));
            assertFalse(source.contains("RedisClient"));
        }

        @Test
        void exposesOnlyElasticsearchAndHasNoClusterClientSurface() throws IOException {
            InfrastructureElasticsearchResourceScanner scanner = new InfrastructureElasticsearchResourceScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(ElasticsearchCatalogDataPlane.class),
                    new InfrastructureModuleProperties());

            assertEquals(Collections.singleton(InfrastructureProductType.ELASTICSEARCH),
                    scanner.productTypes());
            for (Field field : InfrastructureElasticsearchResourceScanner.class.getDeclaredFields()) {
                String type = field.getType().getName().toLowerCase();
                assertFalse(type.contains("resttemplate") || type.contains("restclient")
                        || type.contains("webclient") || type.contains("httpclient")
                        || type.contains("resolvedinfrastructureconnection")
                        || type.contains("elasticsearchclient"),
                        type);
                assertFalse(field.getName().toLowerCase().contains("endpoint"), field.getName());
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureElasticsearchResourceScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                String methodName = method.getName().toLowerCase();
                assertFalse(methodName.contains("cluster") || methodName.contains("document")
                        || methodName.contains("search") || signature.contains("authorization"),
                        signature);
            }
            // 1.0.5：indexMapping（INDEX mapping 定义只读端点）登记入白名单
            assertEquals(new LinkedHashSet<>(Arrays.asList(
                    "productTypes", "scan", "verify", "indexMapping")),
                    publicMethods);

            String source = new String(Files.readAllBytes(Paths.get(
                    "src/main/java/io/github/dengmeiluan/infra/scanner/InfrastructureElasticsearchResourceScanner.java")),
                    StandardCharsets.UTF_8).toLowerCase();
            for (String forbidden : Arrays.asList("resttemplate", "restclient", "webclient",
                    "httpclient", "authorization", "elasticsearchclient", "/_cat", "/_alias",
                    "/_data_stream", "/_search", "/_doc", "_source")) {
                assertFalse(source.contains(forbidden), forbidden);
            }
        }

        @Test
        void exposesOnlyKafkaAndHasNoGenericConnectionOrMutationSurface() {
            InfrastructureKafkaResourceScanner scanner = new InfrastructureKafkaResourceScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(KafkaCatalogDataPlane.class),
                    new InfrastructureModuleProperties());

            assertEquals(Collections.singleton(InfrastructureProductType.KAFKA), scanner.productTypes());
            for (Field field : InfrastructureKafkaResourceScanner.class.getDeclaredFields()) {
                String type = field.getType().getName();
                assertFalse(type.contains("ResolvedInfrastructureConnection"), type);
                assertFalse(type.contains("InfrastructureKafkaConnectionVerifier"), type);
                assertFalse(type.startsWith("org.apache.kafka"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureKafkaResourceScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                assertFalse(signature.contains("create") || signature.contains("alter")
                        || signature.contains("delete") || signature.contains("produce")
                        || signature.contains("sendmessage") || signature.contains("adminclient"),
                        signature);
            }
            // 1.0.5：topicConfigs（TOPIC 配置定义）+ 2026-09-01：consumerGroupDetails
            // （消费组详情只读端点）登记入白名单
            assertEquals(new LinkedHashSet<>(Arrays.asList(
                    "productTypes", "scan", "verify", "topicConfigs", "consumerGroupDetails")),
                    publicMethods);
        }

        @Test
        void exposesOnlyRocketMqAndAClosedReadOnlySurface() {
            InfrastructureRocketMqResourceScanner scanner = new InfrastructureRocketMqResourceScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(SelfHostedRocketMqGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(RocketMqCatalogDataPlane.class),
                    new InfrastructureModuleProperties());

            assertEquals(Collections.singleton(InfrastructureProductType.ROCKETMQ),
                    scanner.productTypes());
            for (Field field : InfrastructureRocketMqResourceScanner.class.getDeclaredFields()) {
                String type = field.getType().getName();
                assertFalse(type.contains("ResolvedInfrastructureConnection"), type);
                assertFalse(type.contains("RestTemplate"), type);
                assertFalse(type.startsWith("org.apache.rocketmq"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureRocketMqResourceScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                assertFalse(signature.contains("create") || signature.contains("update")
                        || signature.contains("delete") || signature.contains("send")
                        || signature.contains("publish") || signature.contains("message"), signature);
            }
            // 2026-09-01：topicConfigs（TOPIC 配置定义只读端点）登记入白名单，与 Kafka 同权；
            // 2026-11-29 2.0.377：consumerGroupDetails 补云来源消费组定义（只读 GetConsumerGroup）
            assertEquals(new LinkedHashSet<>(Arrays.asList(
                    "productTypes", "scan", "verify", "topicConfigs", "consumerGroupDetails")),
                    publicMethods);
        }

        @Test
        void exposesOnlyRabbitMqAndHasNoGenericConnectionOrMutationSurface() {
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(RabbitMqCatalogDataPlane.class),
                    new InfrastructureModuleProperties());

            assertEquals(Collections.singleton(InfrastructureProductType.RABBITMQ),
                    scanner.productTypes());
            for (Field field : InfrastructureRabbitMqResourceScanner.class.getDeclaredFields()) {
                String type = field.getType().getName();
                assertFalse(type.contains("ResolvedInfrastructureConnection"), type);
                assertFalse(type.contains("ConnectionFactory"), type);
                assertFalse(type.startsWith("com.rabbitmq"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureRabbitMqResourceScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                assertFalse(signature.contains("create") || signature.contains("alter")
                        || signature.contains("delete") || signature.contains("declarequeue")
                        || signature.contains("declareexchange") || signature.contains("publish")
                        || signature.contains("sendmessage") || signature.contains("channel"),
                        signature);
            }
            assertEquals(new LinkedHashSet<>(Arrays.asList("productTypes", "scan", "verify")),
                    publicMethods);
        }

        @Test
        void exposesOnlyMilvusAndHasNoGenericConnectionOrMutationSurface() {
            InfrastructureMilvusResourceScanner scanner = new InfrastructureMilvusResourceScanner(
                    mock(AliyunCloudInventoryGateway.class),
                    mock(InfrastructureResourcePolicy.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(MilvusCatalogDataPlane.class),
                    new InfrastructureModuleProperties());

            assertEquals(Collections.singleton(InfrastructureProductType.MILVUS),
                    scanner.productTypes());
            for (Field field : InfrastructureMilvusResourceScanner.class.getDeclaredFields()) {
                // 与其他护栏一致先转小写再匹配：原始大小写下 "milvusclient" 永不命中（空转护栏）
                String type = field.getType().getName().toLowerCase();
                assertFalse(type.contains("resolvedinfrastructureconnection"), type);
                assertFalse(type.contains("connectionfactory"), type);
                assertFalse(type.contains("milvusclient"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureMilvusResourceScanner.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                }
                String signature = method.toGenericString().toLowerCase();
                assertFalse(signature.contains("create") || signature.contains("alter")
                                || signature.contains("delete") || signature.contains("drop")
                                || signature.contains("insert") || signature.contains("upsert")
                                || signature.contains("flush") || signature.contains("load")
                                || signature.contains("client"),
                        signature);
            }
            assertEquals(new LinkedHashSet<>(Arrays.asList("productTypes", "scan", "verify")),
                    publicMethods);
        }

        @Test
        void redisKeyProbeServiceHasNoDangerousCommandSurfaceOrClientFields() throws Exception {
            InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                    mock(InfrastructureConnectionSnapshotCache.class),
                    mock(InfrastructureConnectionSnapshotStore.class),
                    mock(InfrastructureConnectionResolver.class),
                    mock(InfrastructureSourceMetadataEnricher.class),
                    new InfrastructureModuleProperties(),
                    mock(RedisKeyInspector.class));

            assertNotNull(service);
            for (Field field : InfrastructureRedisKeyProbeService.class.getDeclaredFields()) {
                String type = field.getType().getName().toLowerCase();
                assertFalse(type.contains("redisclient") || type.contains("redistemplate"), type);
            }
            Set<String> publicMethods = new LinkedHashSet<>();
            for (Method method : InfrastructureRedisKeyProbeService.class.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    publicMethods.add(method.getName());
                    String signature = method.toGenericString().toLowerCase();
                    assertFalse(signature.contains("command") || signature.contains("connection")
                                    || signature.contains("keys(") || signature.contains("scan("),
                            signature);
                }
            }
            assertEquals(new LinkedHashSet<>(Arrays.asList("probe")), publicMethods);

            String source = new String(Files.readAllBytes(Paths.get(
                    "src/main/java/io/github/dengmeiluan/infra/core/InfrastructureRedisKeyProbeService.java")),
                    StandardCharsets.UTF_8);
            // 2026-11-29 契约变更：GET 下移到 Inspector（测试域 key-value 查询），
            // 服务层本身仍不得直连 Redis 命令；枚举/配置类命令全线禁止。
            assertFalse(Pattern.compile("\\b(?:KEYS|SCAN|GET|CONFIG)\\b").matcher(source).find(),
                    "service must not invoke dangerous Redis commands");
        }

        /**
         * 2026-11-29：key-value 查询放开后，探针实现只允许单键 GET；
         * 枚举、多字段读取与写命令仍全线禁止，且取值必须经 RedisValueMasker。
         */
        @Test
        void redisProbeAllowsOnlySingleKeyGetAndMasksValues() throws IOException {
            String source = new String(Files.readAllBytes(Paths.get(
                    "src/main/java/io/github/dengmeiluan/infra/core/"
                            + "InfrastructureLettuceRedisReadOnlyProbe.java")), StandardCharsets.UTF_8);
            assertFalse(Pattern.compile("\\b(?:KEYS|SCAN|HGETALL|LRANGE|ZRANGE|SMEMBERS|XREAD|CONFIG|FLUSHALL|DEL)\\b")
                            .matcher(source).find(),
                    "probe must not enumerate, multi-read or write");
            assertTrue(source.contains("commands.get("), "string 取值必须走单键 GET");
            assertTrue(source.contains("RedisValueMasker"), "取值必须经 RedisValueMasker 截断/打码");
        }

        @Test
        void deepScanUnreachableFailuresAreWarnNotError() throws IOException {
            // 2026-09-18 用户裁决:对「已注册但网络长期不通」连接的深扫失败是运行态而非缺陷,
            // 降 WARN 不进 ERROR 告警面板(RecentErrorCollector 只收 ERROR);反复压制由
            // T14 退避承担。未分类 RuntimeException 兜底保持 ERROR(真缺陷信号)。
            assertWarnNotError("InfrastructureDatabaseResourceScanner",
                    Arrays.asList("[DEEP-SCAN] InfrastructureCatalogException",
                            "[DEEP-SCAN] BizException",
                            "[DEEP-SCAN] metadata listing failed",
                            "[DEEP-SCAN] SQLException in scanInsideResolver"),
                    "[DEEP-SCAN] RuntimeException");
            assertWarnNotError("InfrastructureElasticsearchResourceScanner",
                    Collections.singletonList("[ES-DEEP-SCAN] catalog exception"),
                    "[ES-DEEP-SCAN] runtime exception");
            assertWarnNotError("InfrastructureMilvusResourceScanner",
                    Collections.singletonList("[MILVUS-DEEP-SCAN] catalog exception"),
                    "[MILVUS-DEEP-SCAN] runtime exception");
            assertWarnNotError("InfrastructureRabbitMqResourceScanner",
                    Collections.singletonList("[RABBITMQ-DEEP-SCAN] catalog exception"),
                    "[RABBITMQ-DEEP-SCAN] runtime exception");
        }

        private static void assertWarnNotError(String scannerName,
                List<String> warnTemplates, String errorTemplate) throws IOException {
            String source = new String(Files.readAllBytes(Paths.get(
                    "src/main/java/io/github/dengmeiluan/infra/scanner/" + scannerName + ".java")),
                    StandardCharsets.UTF_8);
            for (String template : warnTemplates) {
                assertFalse(source.contains("log.error(\"" + template),
                        scannerName + " 不可达类失败必须降 WARN(不进 ERROR 告警面板): " + template);
                assertTrue(source.contains("log.warn(\"" + template),
                        scannerName + " 缺少 WARN 打点: " + template);
            }
            assertTrue(source.contains("log.error(\"" + errorTemplate),
                    scannerName + " 未分类 RuntimeException 兜底必须保持 ERROR: " + errorTemplate);
        }
    }


    // ──── PgDdlBuilderTest ────

    /**
     * PG DDL 拼装器锁（pg_dump 级等价：列/serial 折叠/identity/默认值/非空）。
     * builder 为纯函数（无 JDBC），输入是 scanner 侧已查好的 catalog 行集。
     */
    static class PgDdlBuilderTest {

        @Test
        void serialColumnFoldsNextvalDefaultIntoSerialType() {
            // int8 + default nextval + 序列 owned_by → bigserial（不再输出 DEFAULT nextval）
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, "nextval('orders_id_seq'::regclass)", "", true, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "orders", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains("\"id\" bigserial NOT NULL"),
                    "serial folding expected, got: " + ddl.getText());
            assertFalse(ddl.getText().contains("nextval"), "serial must not leak DEFAULT nextval");
        }

        @Test
        void nonOwnedNextvalDefaultStaysExplicit() {
            // nextval 默认但序列非 owned（手工挂的序列）→ 不折叠 serial，DEFAULT 原样保留
            PgDdlBuilder.ColumnRow seq = new PgDdlBuilder.ColumnRow(
                    "seq_no", "bigint", true, "nextval('my_seq'::regclass)", "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "t", Collections.singletonList(seq),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains(
                    "\"seq_no\" bigint DEFAULT nextval('my_seq'::regclass) NOT NULL"),
                    ddl.getText());
        }

        @Test
        void identityColumnRendersGeneratedClause() {
            PgDdlBuilder.ColumnRow always = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "a", false, null);
            PgDdlBuilder.BuiltDdl alwaysDdl = PgDdlBuilder.build(
                    "app", "t1", Collections.singletonList(always),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(alwaysDdl.getText().contains("GENERATED ALWAYS AS IDENTITY"),
                    alwaysDdl.getText());

            PgDdlBuilder.ColumnRow byDefault = new PgDdlBuilder.ColumnRow(
                    "id", "integer", true, null, "d", false, null);
            PgDdlBuilder.BuiltDdl byDefaultDdl = PgDdlBuilder.build(
                    "app", "t2", Collections.singletonList(byDefault),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(byDefaultDdl.getText().contains(
                    "GENERATED BY DEFAULT AS IDENTITY"), byDefaultDdl.getText());
        }

        @Test
        void defaultAndNullableRenderVerbatim() {
            PgDdlBuilder.ColumnRow createdAt = new PgDdlBuilder.ColumnRow(
                    "created_at", "timestamp without time zone", true, "now()", "", false, null);
            PgDdlBuilder.ColumnRow nickname = new PgDdlBuilder.ColumnRow(
                    "nickname", "text", false, "'匿名'::text", "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "users", Arrays.asList(createdAt, nickname),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains(
                    "\"created_at\" timestamp without time zone DEFAULT now() NOT NULL"),
                    ddl.getText());
            // 可空列不输出 NOT NULL；字符串默认值原样保留
            assertTrue(ddl.getText().contains("\"nickname\" text DEFAULT '匿名'::text"),
                    ddl.getText());
            assertFalse(ddl.getText().contains("\"nickname\" text DEFAULT '匿名'::text NOT NULL"),
                    ddl.getText());
        }

        @Test
        void typeNamesPassThroughFromFormatType() {
            PgDdlBuilder.ColumnRow code = new PgDdlBuilder.ColumnRow(
                    "code", "character varying(32)", true, null, "", false, null);
            PgDdlBuilder.ColumnRow amount = new PgDdlBuilder.ColumnRow(
                    "amount", "numeric(10,2)", false, null, "", false, null);
            PgDdlBuilder.ColumnRow tags = new PgDdlBuilder.ColumnRow(
                    "tags", "text[]", false, null, "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "sku", Arrays.asList(code, amount, tags),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains("\"code\" character varying(32) NOT NULL"),
                    ddl.getText());
            assertTrue(ddl.getText().contains("\"amount\" numeric(10,2)"), ddl.getText());
            assertTrue(ddl.getText().contains("\"tags\" text[]"), ddl.getText());
        }

        // ---------- Task 4：约束/索引/注释段 ----------

        @Test
        void constraintsSortPkUniqueFkCheckAndRenderTableLevel() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            java.util.List<PgDdlBuilder.ConstraintRow> constraints = Arrays.asList(
                    new PgDdlBuilder.ConstraintRow("ck_age", "c", "CHECK ((age > 0))"),
                    new PgDdlBuilder.ConstraintRow("fk_org", "f",
                            "FOREIGN KEY (org_id) REFERENCES orgs(id) ON DELETE CASCADE"),
                    new PgDdlBuilder.ConstraintRow("orders_pkey", "p", "PRIMARY KEY (id)"),
                    new PgDdlBuilder.ConstraintRow("uk_email", "u", "UNIQUE (email)"));
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "orders", Collections.singletonList(id), constraints,
                    Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            String text = ddl.getText();
            int pkPos = text.indexOf("CONSTRAINT \"orders_pkey\" PRIMARY KEY (id)");
            int ukPos = text.indexOf("CONSTRAINT \"uk_email\" UNIQUE (email)");
            int fkPos = text.indexOf("CONSTRAINT \"fk_org\" FOREIGN KEY");
            int ckPos = text.indexOf("CONSTRAINT \"ck_age\" CHECK");
            assertTrue(pkPos > 0 && ukPos > pkPos && fkPos > ukPos && ckPos > fkPos,
                    "PK→UK→FK→CHECK order expected, got: " + text);
        }

        @Test
        void secondaryIndexesRenderAsStatementsOutsideCreateTable() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "orders", Collections.singletonList(id),
                    Collections.emptyList(),
                    Collections.singletonList(
                            "CREATE INDEX idx_orders_created ON app.orders USING btree (created_at)"),
                    null, Collections.emptyList(), Collections.emptyList());
            String text = ddl.getText();
            assertTrue(text.contains(");\n\nCREATE INDEX idx_orders_created"), text);
            assertTrue(text.trim().endsWith(";"), text);
        }

        @Test
        void commentsEscapeSingleQuotes() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, "it's a pk");
            PgDdlBuilder.TableInfo info = new PgDdlBuilder.TableInfo(
                    null, null, null, null, false, "owner's table", null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "orders", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), info,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains("COMMENT ON TABLE \"app\".\"orders\" IS 'owner''s table';"),
                    ddl.getText());
            assertTrue(ddl.getText().contains("COMMENT ON COLUMN \"app\".\"orders\".\"id\" IS 'it''s a pk';"),
                    ddl.getText());
        }

        // ---------- Task 5：分区/继承/存储参数/附加段/段级降级 ----------

        @Test
        void partitionByRendersAfterClosingParen() {
            PgDdlBuilder.ColumnRow createdAt = new PgDdlBuilder.ColumnRow(
                    "created_at", "timestamp without time zone", true, null, "", false, null);
            PgDdlBuilder.TableInfo info = new PgDdlBuilder.TableInfo(
                    "RANGE (created_at)", null, null, null, false, null, 12);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "events", Collections.singletonList(createdAt),
                    Collections.emptyList(), Collections.emptyList(), info,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains(")\nPARTITION BY RANGE (created_at);"), ddl.getText());
            boolean hasChildNote = ddl.getSections().stream()
                    .anyMatch(section -> section.getName().equals("分区子表")
                            && section.getText().contains("12"));
            assertTrue(hasChildNote, "partition child count section expected");
        }

        @Test
        void inheritsAndNonDefaultTablespaceRenderConditionally() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            PgDdlBuilder.TableInfo withBoth = new PgDdlBuilder.TableInfo(
                    null, "app.parent_t", null, "fast_ssd", false, null, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "child_t", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), withBoth,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains("INHERITS (app.parent_t)"), ddl.getText());
            assertTrue(ddl.getText().contains("TABLESPACE \"fast_ssd\""), ddl.getText());
            // 默认表空间不输出
            PgDdlBuilder.TableInfo defaultTs = new PgDdlBuilder.TableInfo(
                    null, null, null, "pg_default", false, null, null);
            PgDdlBuilder.BuiltDdl ddl2 = PgDdlBuilder.build(
                    "app", "plain_t", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), defaultTs,
                    Collections.emptyList(), Collections.emptyList());
            assertFalse(ddl2.getText().contains("TABLESPACE"), ddl2.getText());
        }

        @Test
        void reloptionsRenderWithClause() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            PgDdlBuilder.TableInfo info = new PgDdlBuilder.TableInfo(
                    null, null, Arrays.asList("fillfactor=80", "autovacuum_enabled=false"),
                    null, false, null, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "hot_t", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), info,
                    Collections.emptyList(), Collections.emptyList());
            assertTrue(ddl.getText().contains(
                    "WITH (fillfactor=80, autovacuum_enabled=false)"), ddl.getText());
        }

        @Test
        void triggersAndRulesGoToSectionsNotBody() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            java.util.List<NameText> triggers = Collections.singletonList(
                    new NameText("trg_audit", "CREATE TRIGGER trg_audit AFTER INSERT ON app.t EXECUTE FUNCTION f()"));
            java.util.List<NameText> rules = Collections.singletonList(
                    new NameText("r_nothing", "CREATE RULE r_nothing AS ON INSERT TO app.t DO INSTEAD NOTHING"));
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "t", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), null,
                    triggers, rules);
            assertFalse(ddl.getText().contains("CREATE TRIGGER"), ddl.getText());
            assertFalse(ddl.getText().contains("CREATE RULE"), ddl.getText());
            assertEquals(2, ddl.getSections().size());
        }

        @Test
        void missingOptionalSectionsStillProduceValidCreateTable() {
            // 段级降级：constraints/indexDefs/info/triggers/rules 全 null → 仅列段
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "app", "minimal", Collections.singletonList(id),
                    null, null, null, null, null);
            assertTrue(ddl.getText().startsWith("CREATE TABLE \"app\".\"minimal\" ("), ddl.getText());
            assertTrue(ddl.getText().contains("\"id\" bigint NOT NULL"), ddl.getText());
            assertEquals(0, ddl.getSections().size());
        }

        @Test
        void createTableWrapsQuotedSchemaAndName() {
            PgDdlBuilder.ColumnRow id = new PgDdlBuilder.ColumnRow(
                    "id", "bigint", true, null, "", false, null);
            PgDdlBuilder.BuiltDdl ddl = PgDdlBuilder.build(
                    "order", "select", Collections.singletonList(id),
                    Collections.emptyList(), Collections.emptyList(), null,
                    Collections.emptyList(), Collections.emptyList());
            // schema/表名是保留字时必须引号包裹
            assertTrue(ddl.getText().startsWith("CREATE TABLE \"order\".\"select\" ("),
                    ddl.getText());
            assertTrue(ddl.getText().trim().endsWith(";"), ddl.getText());
        }
    }


    // ──── InfrastructureNacosServiceResourceScannerTest ────

    /**
     * 第五十五轮：InfrastructureNacosServiceResourceScanner 单测——Mockito mock NamingService
     * （工厂 seam 注入），resolver stub 走 InfrastructureKafkaResourceScannerTest 同款 callback
     * 形态。覆盖：正常枚举（实例健康统计）/能力外类型忽略/providerType fail-closed/
     * locator 缺失跳过/分页截断/verify FOUND 与无实例形态。
     */
    static class InfrastructureNacosServiceResourceScannerTest {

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

}
