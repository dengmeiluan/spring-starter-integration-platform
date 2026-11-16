package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Redis 实例面板：INFO 分节→sections 映射、db 行解析、空 keyspace 诚实标注。 */
class InfrastructureRedisInstanceDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-redis", "aliyun-uat", "cn-shanghai", "mse-redis",
            "uat-redis-nacos", "uat", "uat", "public",
            "redis_conn.properties", "PROPERTIES", "CACHE", "REDIS");

    @Test
    void buildsServerMemoryStatsKeyspaceSections() {
        Map<String, Map<String, String>> info = new LinkedHashMap<>();
        Map<String, String> server = new LinkedHashMap<>();
        server.put("redis_version", "7.2.5");
        server.put("redis_mode", "cluster");
        server.put("uptime_in_days", "120");
        info.put("server", server);
        Map<String, String> memory = new LinkedHashMap<>();
        memory.put("used_memory_human", "1.5M");
        memory.put("maxmemory_human", "2G");
        memory.put("maxmemory_policy", "volatile-lru");
        memory.put("mem_fragmentation_ratio", "1.10");
        info.put("memory", memory);
        Map<String, String> clients = new LinkedHashMap<>();
        clients.put("connected_clients", "12");
        clients.put("blocked_clients", "2");
        info.put("clients", clients);
        Map<String, String> stats = new LinkedHashMap<>();
        stats.put("instantaneous_ops_per_sec", "340");
        stats.put("keyspace_hits", "80");
        stats.put("keyspace_misses", "20");
        stats.put("evicted_keys", "0");
        stats.put("rejected_connections", "0");
        info.put("stats", stats);
        Map<String, String> keyspace = new LinkedHashMap<>();
        keyspace.put("db0", "keys=12,expires=4,avg_ttl=1000");
        keyspace.put("db1", "keys=3,expires=0,avg_ttl=0");
        info.put("keyspace", keyspace);

        InfrastructureResourcePanelVO panels = provider(info).buildPanels(
                source(), target());
        assertEquals("REDIS_INSTANCE", panels.getPanelKind());
        assertEquals(4, panels.getSections().size());

        InfrastructureResourcePanelVO.Section serverSection = panels.getSections().get(0);
        Map<String, String> kv = new LinkedHashMap<>();
        serverSection.getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("7.2.5", kv.get("版本"));
        assertEquals("集群", kv.get("模式"));
        assertEquals("120 天", kv.get("运行天数"));

        InfrastructureResourcePanelVO.Section memorySection = panels.getSections().get(1);
        assertEquals(6, memorySection.getEntries().size());

        InfrastructureResourcePanelVO.Section statsSection = panels.getSections().get(2);
        Map<String, String> statsKv = new LinkedHashMap<>();
        statsSection.getEntries().forEach(e -> statsKv.put(e.getLabel(), e.getValue()));
        assertEquals("80.0%", statsKv.get("键命中率"));
        assertEquals("0（无拒绝）", statsKv.get("拒绝连接数"));

        InfrastructureResourcePanelVO.Section keyspaceSection = panels.getSections().get(3);
        assertEquals(2, keyspaceSection.getRows().size());
        assertEquals(java.util.Arrays.asList("db0", "12", "4", "1000"), keyspaceSection.getRows().get(0));
    }

    @Test
    void emptyKeyspaceGetsHonestNote() {
        InfrastructureResourcePanelVO panels = provider(
                Collections.emptyMap()).buildPanels(source(), target());
        InfrastructureResourcePanelVO.Section keyspace = panels.getSections().stream()
                .filter(section -> section.getKey().equals("keyspace"))
                .findFirst().get();
        assertTrue(keyspace.getRows().isEmpty());
        assertEquals("未取得键空间数据（可能库为空或 INFO 不可达）", keyspace.getNote());
    }

    @Test
    void infoAllSectionsParsedInOrder() {
        String info = "# Server\r\nredis_version:6.2.1\r\n\r\n# Keyspace\r\ndb0:keys=1,expires=0,avg_ttl=0\r\n";
        Map<String, Map<String, String>> sections =
                io.github.dengmeiluan.infra.core.InfrastructureLettuceRedisReadOnlyProbe.parseInfoSections(info);
        assertEquals(2, sections.size());
        assertEquals("6.2.1", sections.get("server").get("redis_version"));
        assertEquals("keys=1,expires=0,avg_ttl=0", sections.get("keyspace").get("db0"));
        assertTrue(InfrastructureRedisInstanceDetailPanelProvider
                .parseDbLine("keys=12,expires=4,avg_ttl=0").containsKey("avg_ttl"));
    }

    @Test
    void nonInstanceTargetUnsupported() {
        InfrastructureVerificationTarget badTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k").productType(InfrastructureProductType.REDIS)
                        .resourceType(InfrastructureResourceType.TABLE)
                        .resourceName("t").parentPath(null).build();
        org.junit.jupiter.api.Assertions.assertThrows(
                UnsupportedOperationException.class,
                () -> provider(Collections.emptyMap()).buildPanels(source(), badTarget));
    }

    private static InfrastructureVerificationTarget target() {
        return InfrastructureVerificationTarget.builder()
                .resourceKey("k").productType(InfrastructureProductType.REDIS)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("mse-redis").parentPath(null).build();
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.REDIS)
                .registrationAlias("uat-redis-nacos").instanceId("mse-redis")
                .instanceName("mse-redis").namespaceId("public")
                .group("uat").dataId("redis_conn.properties")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureRedisInstanceDetailPanelProvider provider(
            Map<String, Map<String, String>> infoSections) {
        RedisCatalogDataPlane plane = new RedisCatalogDataPlane() {
            @Override
            public Map<String, String> fetchInstanceInfo(
                    String host, int port, boolean ssl, String username,
                    char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                return Collections.emptyMap();
            }

            @Override
            public Map<String, Map<String, String>> fetchInfoSections(
                    String host, int port, boolean ssl, String username,
                    char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                return infoSections;
            }
        };
        return new InfrastructureRedisInstanceDetailPanelProvider(plane, resolver(), emptyGateway());
    }

    /** 云清单网关 stub：面板只在 ALIYUN 分支调用 findInstance，这里恒空。 */
    private static io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway emptyGateway() {
        return new io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway() {
            @Override
            public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                    listInstances(String environment, String regionId,
                            InfrastructureProductType productType) {
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                    findInstance(String environment, String regionId,
                            InfrastructureProductType productType, String instanceId) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    listKafkaTopics(String environment, String regionId, String instanceId) {
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    listKafkaConsumerGroups(
                            String environment, String regionId, String instanceId) {
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    findKafkaTopic(String environment, String regionId, String instanceId,
                            String topicName) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    findKafkaConsumerGroup(String environment, String regionId,
                            String instanceId, String groupName) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    listRocketMqTopics(String environment, String regionId, String instanceId) {
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    listRocketMqConsumerGroups(
                            String environment, String regionId, String instanceId) {
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    findRocketMqTopic(String environment, String regionId, String instanceId,
                            String topicName) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                    findRocketMqConsumerGroup(String environment, String regionId,
                            String instanceId, String groupName) {
                return java.util.Optional.empty();
            }
        };
    }

    private static InfrastructureConnectionResolver resolver() {
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(
                    io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                return Collections.emptyList();
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator,
                    java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
                Map<String, String> safe = new LinkedHashMap<>();
                safe.put("host", "r.example.invalid");
                safe.put("port", "6379");
                safe.put("ssl", "false");
                safe.put("username", "default");
                safe.put("password", "pw");
                return callback.apply(new ResolvedInfrastructureConnection(
                        locator, "Redis", "r.example.invalid:6379", "default",
                        SecretState.AVAILABLE, "SUCCESS", null, safe,
                        Collections.singletonMap("password", "pw"),
                        Collections.emptyMap()));
            }
        };
    }
}
