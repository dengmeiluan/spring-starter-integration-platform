package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DBX 一键导入配置导出器（2026-11-24）。
 *
 * <p>钉住四条底线与两条语义：
 * <ol>
 *   <li>文件永不含密码（password 恒空 + save_password=false，序列化后再查一遍）；</li>
 *   <li>显式生产标签才打 read_only/is_production/徽标，TEST 不得被误标；</li>
 *   <li>未标环境按只读兜底但**不冒充生产**（is_production 不出现）；</li>
 *   <li>同一物理端点跨环境合并成一条，名称合并环境标签；</li>
 *   <li>端点不可见/泛称产品/未支持类型要如实跳过并说明理由；</li>
 *   <li>Kafka/RocketMQ 走 DBX 的 mq + external_config 形状。</li>
 * </ol>
 */
class InfrastructureDbxConfigExporterTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-11-24T00:00:00Z"), ZoneOffset.UTC);

    private static InfrastructureConnectionVO conn(String id, String name, String product,
                                                   String environment, Map<String, String> detail) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .displayName(name)
                .productType(product)
                .environment(environment)
                .detailFields(detail)
                .build();
    }

    private static Map<String, String> endpoint(String host, String port, String database, String username) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("host", host);
        fields.put("port", port);
        fields.put("username", username);
        if (database != null) {
            fields.put("database", database);
        }
        return fields;
    }

    private static InfrastructureDbxConfigExporter.DbxConnection byName(
            InfrastructureDbxConfigExporter.ExportResult result, String namePart) {
        return result.getConnections().stream()
                .filter(item -> item.getName().contains(namePart))
                .findFirst()
                .orElseThrow(() -> new AssertionError("找不到连接：" + namePart));
    }

    @Test
    void mapsCoreTypesAndNeverEmitsPassword() throws Exception {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("c1", "订单库", "MYSQL", "TEST", endpoint("10.0.0.1", "3306", "order", "app")),
                        conn("c2", "缓存", "REDIS", "TEST", endpoint("10.0.0.2", "6379", null, "")),
                        conn("c3", "事件总线", "KAFKA", "TEST", endpoint("10.0.0.3", "9092", null, ""))),
                FIXED);

        assertEquals(3, result.getConnections().size());
        assertEquals("mysql", byName(result, "订单库").getDbType());
        assertEquals("redis", byName(result, "缓存").getDbType());

        InfrastructureDbxConfigExporter.DbxConnection kafka = byName(result, "事件总线");
        assertEquals("mq", kafka.getDbType());
        Map<String, Object> external = kafka.getExternalConfig();
        assertNotNull(external);
        assertEquals("kafka", external.get("systemKind"));
        assertEquals("10.0.0.3:9092", ((Map<?, ?>) external.get("extra")).get("bootstrapServers"));

        for (InfrastructureDbxConfigExporter.DbxConnection connection : result.getConnections()) {
            assertEquals("", connection.getPassword(), "文件里的密码必须恒空");
            assertFalse(connection.isSavePassword(), "save_password 必须为 false");
        }
        JsonNode json = new ObjectMapper().valueToTree(result);
        assertEquals("dbx-config", json.get("format").asText());
        for (JsonNode connection : json.get("connections")) {
            assertEquals("", connection.get("password").asText());
            assertFalse(connection.get("save_password").asBoolean());
            assertTrue(connection.get("url_params") == null, "不得出现 url_params");
            assertTrue(connection.get("connection_secrets") == null, "不得出现 connection_secrets");
            // 2.0.233：「环境标识打通识别」——机器侧要稳定字段，不能只靠 name 的 [TEST] 前缀。
            assertEquals(1, connection.get("environment").size(),
                    "环境必须以结构化字段下发: " + connection.get("name").asText());
            assertEquals("TEST", connection.get("environment").get(0).asText());
        }
    }

    @Test
    void explicitProductionIsReadOnlyButTestIsNot() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("p1", "订单库", "MYSQL", "prod", endpoint("10.0.0.1", "3306", "order", "app")),
                        conn("t1", "订单库测试", "MYSQL", "TEST", endpoint("10.0.0.9", "3306", "order", "app")),
                        conn("s1", "预发", "MYSQL", "staging", endpoint("10.0.0.8", "3306", "order", "app"))),
                FIXED);

        InfrastructureDbxConfigExporter.DbxConnection prod = byName(result, "订单库");
        assertEquals(Boolean.TRUE, prod.getReadOnly());
        assertEquals(Boolean.TRUE, prod.getIsProduction());
        assertEquals("connection", prod.getProductionBadgeScope());
        assertTrue(prod.getName().contains("[PROD]"));

        InfrastructureDbxConfigExporter.DbxConnection test = byName(result, "订单库测试");
        assertNull(test.getReadOnly(), "TEST 不得被误标只读");
        assertNull(test.getIsProduction());

        InfrastructureDbxConfigExporter.DbxConnection staging = byName(result, "预发");
        assertNull(staging.getReadOnly(), "staging 不是生产，不得误标");
    }

    @Test
    void unknownEnvironmentExportsReadOnlyButNotProduction() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Collections.singletonList(
                        conn("u1", "无环境库", "POSTGRESQL", null, endpoint("10.0.0.4", "5432", "biz", "app"))),
                FIXED);
        InfrastructureDbxConfigExporter.DbxConnection item = result.getConnections().get(0);
        assertEquals(Boolean.TRUE, item.getReadOnly(), "未标环境按只读兜底");
        assertNull(item.getIsProduction(), "但不得冒充生产");
        assertTrue(item.getName().contains("[未标环境]"));
        assertTrue(item.getNote().contains("未标注环境"));
    }

    @Test
    void dedupesAcrossEnvironmentsAndMergesTags() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("a", "订单库", "MYSQL", "TEST", endpoint("10.0.0.1", "3306", "order", "app")),
                        conn("b", "订单库", "POLARDB_MYSQL", "prod", endpoint("10.0.0.1", "3306", "order", "app"))),
                FIXED);

        assertEquals(1, result.getConnections().size(), "同一物理连接必须合并");
        InfrastructureDbxConfigExporter.DbxConnection merged = result.getConnections().get(0);
        assertTrue(merged.getName().contains("[PROD/TEST]"), merged.getName());
        assertEquals(Boolean.TRUE, merged.getReadOnly());
        assertEquals(1, merged.getName().split(" / ").length, "同名时名称不重复堆叠");
    }

    @Test
    void skipsHonestlyWithActionableReasons() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("r1", "泛称RDS", "RDS", "TEST", endpoint("10.0.0.5", "3306", "x", "u")),
                        conn("rb1", "RabbitMQ", "RABBITMQ", "TEST", endpoint("10.0.0.6", "5672", null, "u")),
                        conn("m1", "端点不可见", "MYSQL", "TEST", null),
                        conn("x1", "未知类型", "ORACLE", "TEST", endpoint("10.0.0.7", "1521", "orcl", "u"))),
                FIXED);

        assertEquals(0, result.getConnections().size());
        assertEquals(4, result.getSkipped().size());
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("泛称")));
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("RabbitMQ")));
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("端点不可见")));
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("未支持")));
    }

    /** 2.0.203：完全相同的行只产生一条 skipped（真重复被去重键收敛）。 */
    @Test
    void duplicateInputRowsProduceSingleSkippedEntry() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("x1", "未知类型", "ORACLE", "TEST", endpoint("10.0.0.7", "1521", "orcl", "u")),
                        conn("x1", "未知类型", "ORACLE", "TEST", endpoint("10.0.0.7", "1521", "orcl", "u"))),
                FIXED);

        assertEquals(1, result.getSkipped().size(), "完全相同输入只应产生一条 skipped");
    }

    /**
     * 2.0.203：同名连接在 qa/uat 各一条是两条独立记录（生产 skipped 62 条/32 唯一
     * 的真因）——必须给出环境让两份可区分，而不是被误当重复吞掉。
     */
    @Test
    void sameNameInTwoEnvironmentsKeepsBothSkippedEntriesWithEnvironment() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("k1", "kafka_ai_biz_conn", "ORACLE", "QA", endpoint("10.0.0.7", "1521", "orcl", "u")),
                        conn("k2", "kafka_ai_biz_conn", "ORACLE", "UAT", endpoint("10.0.0.7", "1521", "orcl", "u"))),
                FIXED);

        assertEquals(2, result.getSkipped().size(), "qa/uat 各一条都应保留");
        assertEquals(Arrays.asList("QA", "UAT"),
                Arrays.asList(result.getSkipped().get(0).getEnvironment(),
                        result.getSkipped().get(1).getEnvironment()));
        assertEquals("k1", result.getSkipped().get(0).getConnectionId());
    }

    @Test
    void rocketMqUsesNamesrvShape() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Collections.singletonList(
                        conn("rmq", "消息", "ROCKETMQ", "TEST", endpoint("10.0.0.3", "9876", null, ""))),
                FIXED);
        Map<String, Object> external = result.getConnections().get(0).getExternalConfig();
        assertEquals("rocketmq", external.get("systemKind"));
        Map<?, ?> extra = (Map<?, ?>) external.get("extra");
        assertEquals("remoting", extra.get("connectionMode"));
        assertEquals("10.0.0.3:9876", extra.get("namesrvAddr"));
    }

    /**
     * 真实目录的端点形态（2026-11-24 宿主 329 条实测）：早期只认 host+port 两个键，
     * Kafka（只有 bootstrap.servers）、RocketMQ（只有 namesrvaddr）、ES（只有 uris）、
     * MySQL/PG（host 是 "host:port" 合一体或无 port 键、只读库只有 roHost）全部被
     * 误判「端点不可见」——实测 146 条被跳过。本测试把每种真实形态钉住。
     */
    @Test
    void resolvesRealWorldEndpointShapes() {
        Map<String, String> hostPortCombined = new LinkedHashMap<>();
        hostPortCombined.put("host", "10.1.0.1:3307");
        hostPortCombined.put("database", "order");
        hostPortCombined.put("rwUser", "app");

        Map<String, String> kafkaBootstrap = new LinkedHashMap<>();
        kafkaBootstrap.put("bootstrap.servers", "k1:9092,k2:9092");

        Map<String, String> rocketNamesrv = new LinkedHashMap<>();
        rocketNamesrv.put("namesrvaddr", "10.1.0.3:9876");

        Map<String, String> esUris = new LinkedHashMap<>();
        esUris.put("uris", "https://10.1.0.4:9243");
        esUris.put("username", "elastic");

        Map<String, String> pgRoHost = new LinkedHashMap<>();
        pgRoHost.put("roHost", "10.1.0.5");
        pgRoHost.put("roUser", "reader");
        pgRoHost.put("database", "biz");

        Map<String, String> redisUrl = new LinkedHashMap<>();
        redisUrl.put("url", "redis://10.1.0.6:6380/0");

        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("h1", "合体端点", "MYSQL", "TEST", hostPortCombined),
                        conn("k1", "事件总线", "KAFKA", "TEST", kafkaBootstrap),
                        conn("r1", "消息", "ROCKETMQ", "TEST", rocketNamesrv),
                        conn("e1", "检索", "ELASTICSEARCH", "TEST", esUris),
                        conn("p1", "只读库", "POSTGRESQL", "TEST", pgRoHost),
                        conn("d1", "缓存", "REDIS", "TEST", redisUrl)),
                FIXED);

        assertEquals(0, result.getSkipped().size(), String.valueOf(result.getSkipped()));
        InfrastructureDbxConfigExporter.DbxConnection mysql = byName(result, "合体端点");
        assertEquals("10.1.0.1", mysql.getHost());
        assertEquals(3307, mysql.getPort());
        assertEquals("app", mysql.getUsername());

        InfrastructureDbxConfigExporter.DbxConnection kafka = byName(result, "事件总线");
        assertEquals("mq", kafka.getDbType());
        assertEquals("k1:9092,k2:9092",
                ((Map<?, ?>) kafka.getExternalConfig().get("extra")).get("bootstrapServers"),
                "多 broker 列表整串保留给 DBX");

        InfrastructureDbxConfigExporter.DbxConnection rocket = byName(result, "消息");
        assertEquals("10.1.0.3", rocket.getHost());
        assertEquals(9876, rocket.getPort());

        InfrastructureDbxConfigExporter.DbxConnection es = byName(result, "检索");
        assertEquals("10.1.0.4", es.getHost());
        assertEquals(9243, es.getPort());
        assertEquals("elastic", es.getUsername());

        InfrastructureDbxConfigExporter.DbxConnection pg = byName(result, "只读库");
        assertEquals("10.1.0.5", pg.getHost());
        assertEquals(5432, pg.getPort(), "无端口键时按产品默认端口兜底");
        assertEquals("reader", pg.getUsername());

        InfrastructureDbxConfigExporter.DbxConnection redis = byName(result, "缓存");
        assertEquals("10.1.0.6", redis.getHost());
        assertEquals(6380, redis.getPort());
    }

    @Test
    void looksProductionCoversAliasesButNotTestEnvironments() {
        List<String> production = Arrays.asList("prod", "PROD", "prd", "intl-prd", "production", "live", "生产");
        for (String value : production) {
            assertTrue(InfrastructureDbxConfigExporter.looksProduction(value), value);
        }
        for (String value : Arrays.asList("test", "TEST", "staging", "dev", "qa", "uat")) {
            assertFalse(InfrastructureDbxConfigExporter.looksProduction(value), value);
        }
    }
}
