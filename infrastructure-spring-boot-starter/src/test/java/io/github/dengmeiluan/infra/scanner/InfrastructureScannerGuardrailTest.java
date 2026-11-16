package io.github.dengmeiluan.infra.scanner;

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

/**
 * 扫描器安全护栏统一套件：禁含危险命令、禁持客户端字段、公共方法白名单。
 * 断言自各 scanner 测试类与 InfrastructureRedisKeyProbeServiceTest 原样迁入，行为不变；
 * 构造依赖从未在护栏断言路径上被调用，故以未 stub 的 mock 替代原私有 Recording Gateway。
 * 约定：新增 scanner 或涉连接面服务时，必须在本套件登记对应护栏方法。
 */
class InfrastructureScannerGuardrailTest {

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
        // 2026-09-01：topicConfigs（TOPIC 配置定义只读端点）登记入白名单，与 Kafka 同权
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                "productTypes", "scan", "verify", "topicConfigs")),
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
        assertFalse(Pattern.compile("\\b(?:KEYS|SCAN|GET|CONFIG)\\b").matcher(source).find(),
                "service must not invoke dangerous Redis commands");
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
