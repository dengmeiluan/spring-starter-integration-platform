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
        assertEquals(Boolean.TRUE, staging.getReadOnly(), "staging 必须按只读导出，不可放开写权限");
        assertNull(staging.getIsProduction(), "staging 只读但不冒充生产徽标");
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
                        conn("m1", "端点不可见", "MYSQL", "TEST", null),
                        conn("x1", "未知类型", "OSS", "TEST", endpoint("10.0.0.7", "443", "bucket", "u"))),
                FIXED);

        assertEquals(0, result.getConnections().size());
        assertEquals(3, result.getSkipped().size());
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("泛称")));
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("端点不可见")));
        assertTrue(result.getSkipped().stream().anyMatch(item -> item.getReason().contains("未支持")));
    }

    /** 2.0.203：完全相同的行只产生一条 skipped（真重复被去重键收敛）。 */
    @Test
    void duplicateInputRowsProduceSingleSkippedEntry() {
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("x1", "未知类型", "OSS", "TEST", endpoint("10.0.0.7", "443", "bucket", "u")),
                        conn("x1", "未知类型", "OSS", "TEST", endpoint("10.0.0.7", "443", "bucket", "u"))),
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
                        conn("k1", "oss_ai_biz_conn", "OSS", "QA", endpoint("10.0.0.7", "443", "bucket", "u")),
                        conn("k2", "oss_ai_biz_conn", "OSS", "UAT", endpoint("10.0.0.7", "443", "bucket", "u"))),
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
        List<String> production = Arrays.asList("prod", "PROD", "prd", "intl-prd", "prod-cn",
                "production", "live", "spider", "生产");
        for (String value : production) {
            assertTrue(InfrastructureDbxConfigExporter.looksProduction(value), value);
            assertTrue(InfrastructureDbxConfigExporter.isStrictReadOnlyEnvironment(value), value);
        }
        // 词边界保护：product-qa 不能被误判为生产或只读
        assertFalse(InfrastructureDbxConfigExporter.looksProduction("product-qa"));
        assertFalse(InfrastructureDbxConfigExporter.isStrictReadOnlyEnvironment("product-qa"));

        // staging / pre / gray 不是生产徽标，但必须严格只读
        for (String value : Arrays.asList("staging", "pre", "gray")) {
            assertFalse(InfrastructureDbxConfigExporter.looksProduction(value), value);
            assertTrue(InfrastructureDbxConfigExporter.isStrictReadOnlyEnvironment(value),
                    value + " 必须严格只读");
        }
        for (String value : Arrays.asList("test", "TEST", "dev", "qa", "uat", "qa2", "uat2")) {
            assertFalse(InfrastructureDbxConfigExporter.looksProduction(value), value);
            assertFalse(InfrastructureDbxConfigExporter.isStrictReadOnlyEnvironment(value), value);
        }
    }

    @Test
    void productionPrefersRoHostAndRoUserAndNeverExposesRwUser() {
        Map<String, String> bothRoAndRw = new LinkedHashMap<>();
        bothRoAndRw.put("host", "rw-master.prod.internal:3306");
        bothRoAndRw.put("roHost", "ro-replica.prod.internal:3307");
        bothRoAndRw.put("rwUser", "prod_writer");
        bothRoAndRw.put("roUser", "prod_reader");
        bothRoAndRw.put("database", "trade");

        Map<String, String> rwOnly = new LinkedHashMap<>();
        rwOnly.put("host", "only-master.prod.internal");
        rwOnly.put("port", "3306");
        rwOnly.put("rwUser", "prod_admin_rw");
        rwOnly.put("database", "ledger");

        // 同物理端点先出现 TEST(rwUser) 再出现 PROD(仅 rwUser)：合并后绝不得继承测试行 rwUser
        Map<String, String> sharedEndpoint = new LinkedHashMap<>();
        sharedEndpoint.put("host", "10.9.9.9");
        sharedEndpoint.put("port", "3306");
        sharedEndpoint.put("rwUser", "shared_rw");
        sharedEndpoint.put("database", "shared");

        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("p1", "交易库", "MYSQL", "intl-prd", bothRoAndRw),
                        conn("p2", "账务库", "MYSQL", "prd", rwOnly),
                        conn("m-test", "共享库", "MYSQL", "QA", sharedEndpoint),
                        conn("m-prod", "共享库", "MYSQL", "spider", sharedEndpoint)),
                FIXED);

        InfrastructureDbxConfigExporter.DbxConnection trade = byName(result, "交易库");
        assertEquals("ro-replica.prod.internal", trade.getHost(), "生产必须优先选择 roHost");
        assertEquals(3307, trade.getPort());
        assertEquals("prod_reader", trade.getUsername(), "生产必须优先选择 roUser");
        assertEquals(Boolean.TRUE, trade.getReadOnly());
        assertEquals(Boolean.TRUE, trade.getIsProduction());

        InfrastructureDbxConfigExporter.DbxConnection ledger = byName(result, "账务库");
        assertEquals("", ledger.getUsername(), "生产仅有 rwUser 时必须置空 username，绝不暴露写账号");
        assertTrue(ledger.getNote().contains("rwUser"), "note 必须如实说明 rwUser 已被隐藏");
        assertEquals(Boolean.TRUE, ledger.getReadOnly());

        InfrastructureDbxConfigExporter.DbxConnection shared = byName(result, "共享库");
        assertEquals("", shared.getUsername(), "跨环境合并进入生产后不得残留测试行 rwUser");
        assertEquals(Boolean.TRUE, shared.getReadOnly());
        assertEquals(Boolean.TRUE, shared.getIsProduction());
    }

    @Test
    void supportsFullMiddlewareMatrixIncludingOracleSqlServerRabbitMqAndRocketMqLowercaseAccessKey() {
        Map<String, String> oracle = new LinkedHashMap<>();
        oracle.put("host", "10.2.0.1");
        oracle.put("serviceName", "ORCLPDB");
        oracle.put("username", "ora_ro");

        Map<String, String> sqlserver = new LinkedHashMap<>();
        sqlserver.put("url", "jdbc:sqlserver://10.2.0.2:1433;databaseName=quote_ss");
        sqlserver.put("username", "ss_ro");

        Map<String, String> rabbitInferred = new LinkedHashMap<>();
        rabbitInferred.put("host", "10.2.0.3");
        rabbitInferred.put("port", "5672");
        rabbitInferred.put("vhost", "/quote");
        rabbitInferred.put("username", "rmq_ro");

        Map<String, String> rabbitExplicit = new LinkedHashMap<>();
        rabbitExplicit.put("host", "10.2.0.4");
        rabbitExplicit.put("port", "5672");
        rabbitExplicit.put("managementPort", "25672");
        rabbitExplicit.put("ssl", "true");

        Map<String, String> rocketLower = new LinkedHashMap<>();
        rocketLower.put("namesrvaddr", "10.2.0.5:9876");
        rocketLower.put("accesskey", "lower-ak-001");

        Map<String, String> milvus = new LinkedHashMap<>();
        milvus.put("host", "10.2.0.6");
        milvus.put("port", "9091");
        milvus.put("proxyPort", "19530");

        Map<String, String> redisSsl = new LinkedHashMap<>();
        redisSsl.put("host", "10.2.0.7");
        redisSsl.put("port", "6379");
        redisSsl.put("database", "3");
        redisSsl.put("ssl", "true");

        Map<String, String> mongo = new LinkedHashMap<>();
        mongo.put("host", "10.2.0.8");
        Map<String, String> ch = new LinkedHashMap<>();
        ch.put("host", "10.2.0.9");
        Map<String, String> doris = new LinkedHashMap<>();
        doris.put("host", "10.2.0.10");
        Map<String, String> starrocks = new LinkedHashMap<>();
        starrocks.put("host", "10.2.0.11");
        Map<String, String> zk = new LinkedHashMap<>();
        zk.put("host", "10.2.0.12");
        Map<String, String> etcd = new LinkedHashMap<>();
        etcd.put("host", "10.2.0.13");
        Map<String, String> consul = new LinkedHashMap<>();
        consul.put("host", "10.2.0.14");

        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("o1", "Oracle库", "ORACLE", "QA", oracle),
                        conn("s1", "SQLServer库", "SQLSERVER", "QA", sqlserver),
                        conn("rb1", "Rabbit推断", "RABBITMQ", "QA", rabbitInferred),
                        conn("rb2", "Rabbit显式", "RABBITMQ", "QA", rabbitExplicit),
                        conn("rq1", "Rocket小写AK", "ROCKETMQ", "QA", rocketLower),
                        conn("mv1", "Milvus向量", "MILVUS", "QA", milvus),
                        conn("rd1", "RedisTLS", "REDIS", "QA", redisSsl),
                        conn("mg1", "Mongo文档", "MONGODB", "QA", mongo),
                        conn("ch1", "ClickHouse", "CLICKHOUSE", "QA", ch),
                        conn("dr1", "Doris分析", "DORIS", "QA", doris),
                        conn("sr1", "StarRocks", "STARROCKS", "QA", starrocks),
                        conn("zk1", "ZooKeeper", "ZOOKEEPER", "QA", zk),
                        conn("et1", "Etcd注册", "ETCD", "QA", etcd),
                        conn("cs1", "Consul注册", "CONSUL", "QA", consul)),
                FIXED);

        assertEquals(0, result.getSkipped().size(), "全部中间件应正常导出，skipped=" + result.getSkipped());

        InfrastructureDbxConfigExporter.DbxConnection oraConn = byName(result, "Oracle库");
        assertEquals("oracle", oraConn.getDbType());
        assertEquals(1521, oraConn.getPort());
        assertEquals("ORCLPDB", oraConn.getDatabase());

        InfrastructureDbxConfigExporter.DbxConnection ssConn = byName(result, "SQLServer库");
        assertEquals("sqlserver", ssConn.getDbType());
        assertEquals(1433, ssConn.getPort());
        assertEquals("quote_ss", ssConn.getDatabase());

        InfrastructureDbxConfigExporter.DbxConnection rbInf = byName(result, "Rabbit推断");
        assertEquals("mq", rbInf.getDbType());
        assertEquals("rabbitmq", rbInf.getDriverProfile());
        assertEquals("rabbitmq", rbInf.getExternalConfig().get("systemKind"));
        assertEquals("http://10.2.0.3:15672", rbInf.getExternalConfig().get("adminUrl"));
        assertEquals("/quote", ((Map<?, ?>) rbInf.getExternalConfig().get("extra")).get("vhost"));
        assertTrue(rbInf.getNote().contains("15672"), "推断 15672 必须在 note 显式说明");

        InfrastructureDbxConfigExporter.DbxConnection rbExp = byName(result, "Rabbit显式");
        assertEquals("https://10.2.0.4:25672", rbExp.getExternalConfig().get("adminUrl"));
        assertEquals(Boolean.TRUE, rbExp.getUseSsl());
        assertFalse(rbExp.getNote().contains("15672"));

        InfrastructureDbxConfigExporter.DbxConnection rqConn = byName(result, "Rocket小写AK");
        assertEquals("rocketmq", rqConn.getDriverProfile());
        assertEquals("lower-ak-001", rqConn.getUsername(), "RocketMQ 应兼容小写 accesskey");

        InfrastructureDbxConfigExporter.DbxConnection mvConn = byName(result, "Milvus向量");
        assertEquals("milvus", mvConn.getDbType());
        assertEquals(19530, mvConn.getPort(), "Milvus 应优先 proxyPort");

        InfrastructureDbxConfigExporter.DbxConnection rdConn = byName(result, "RedisTLS");
        assertEquals("3", rdConn.getDatabase());
        assertEquals(Boolean.TRUE, rdConn.getUseSsl());

        assertEquals("mongodb", byName(result, "Mongo文档").getDbType());
        assertEquals(27017, byName(result, "Mongo文档").getPort());
        assertEquals("clickhouse", byName(result, "ClickHouse").getDbType());
        assertEquals(8123, byName(result, "ClickHouse").getPort());
        assertEquals("doris", byName(result, "Doris分析").getDbType());
        assertEquals(9030, byName(result, "Doris分析").getPort());
        assertEquals("starrocks", byName(result, "StarRocks").getDbType());
        assertEquals(9030, byName(result, "StarRocks").getPort());
        assertEquals("zookeeper", byName(result, "ZooKeeper").getDbType());
        assertEquals(2181, byName(result, "ZooKeeper").getPort());
        assertEquals("etcd", byName(result, "Etcd注册").getDbType());
        assertEquals(2379, byName(result, "Etcd注册").getPort());
        assertEquals("consul", byName(result, "Consul注册").getDbType());
        assertEquals(8500, byName(result, "Consul注册").getPort());
    }

    @Test
    @SuppressWarnings("unchecked")
    void preservesRabbitSsl15671KafkaSaslRocketProxyRedisTopologyNacosMongoAndEsMultiNode() {
        Map<String, String> rabbitSslInferred = new LinkedHashMap<>();
        rabbitSslInferred.put("host", "10.3.0.1");
        rabbitSslInferred.put("port", "5671");
        rabbitSslInferred.put("ssl", "true");
        rabbitSslInferred.put("vhost", "/secure");

        Map<String, String> kafkaSasl = new LinkedHashMap<>();
        kafkaSasl.put("bootstrap.servers", "k1:9093,k2:9093");
        kafkaSasl.put("security.protocol", "SASL_SSL");
        kafkaSasl.put("sasl.mechanism", "SCRAM-SHA-256");

        Map<String, String> rocket5 = new LinkedHashMap<>();
        rocket5.put("proxyEndpoint", "rmq-proxy.internal:8081");
        rocket5.put("namespace", "trade-ns");
        rocket5.put("aclEnabled", "true");
        rocket5.put("accessKey", "rmq-ak");

        Map<String, String> redisSentinel = new LinkedHashMap<>();
        redisSentinel.put("sentinelMaster", "mymaster");
        redisSentinel.put("sentinelNodes", "10.3.0.10:26379,10.3.0.11:26379");

        Map<String, String> redisCluster = new LinkedHashMap<>();
        redisCluster.put("clusterNodes", "10.3.0.20:6379,10.3.0.21:6379");

        Map<String, String> nacosCluster = new LinkedHashMap<>();
        nacosCluster.put("serverAddr", "10.3.0.30:8848,10.3.0.31:8848");
        nacosCluster.put("namespaceId", "ns-prod-uuid");
        nacosCluster.put("contextPath", "/nacos");

        Map<String, String> mongoSrv = new LinkedHashMap<>();
        mongoSrv.put("uri", "mongodb+srv://user:secretpass@cluster0.example.net/orders?authSource=admin&replicaSet=rs0");

        Map<String, String> esCluster = new LinkedHashMap<>();
        esCluster.put("uris", "https://elastic:superpwd@10.3.0.40:9200,https://10.3.0.41:9200");

        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        conn("rb-ssl", "RabbitSSL推断", "RABBITMQ", "QA", rabbitSslInferred),
                        conn("kf-sasl", "KafkaSASL", "KAFKA", "QA", kafkaSasl),
                        conn("rmq5", "Rocket5Proxy", "ROCKETMQ", "QA", rocket5),
                        conn("rd-sen", "Redis哨兵", "REDIS", "QA", redisSentinel),
                        conn("rd-clu", "Redis集群", "REDIS", "QA", redisCluster),
                        conn("nc-clu", "Nacos集群", "NACOS", "QA", nacosCluster),
                        conn("mg-srv", "MongoSRV", "MONGODB", "QA", mongoSrv),
                        conn("es-clu", "ES多节点", "ELASTICSEARCH", "QA", esCluster)),
                FIXED);

        assertEquals(0, result.getSkipped().size(), String.valueOf(result.getSkipped()));

        InfrastructureDbxConfigExporter.DbxConnection rb = byName(result, "RabbitSSL推断");
        assertEquals("https://10.3.0.1:15671", rb.getExternalConfig().get("adminUrl"),
                "SSL RabbitMQ 推断管理端口必须为 15671");
        assertTrue(rb.getNote().contains("15671"));

        InfrastructureDbxConfigExporter.DbxConnection kf = byName(result, "KafkaSASL");
        Map<String, Object> kfExtra = (Map<String, Object>) kf.getExternalConfig().get("extra");
        assertEquals("SASL_SSL", kfExtra.get("securityProtocol"));
        assertEquals("SCRAM-SHA-256", kfExtra.get("saslMechanism"));
        assertEquals(Boolean.TRUE, kf.getUseSsl());

        InfrastructureDbxConfigExporter.DbxConnection rq = byName(result, "Rocket5Proxy");
        Map<String, Object> rqExtra = (Map<String, Object>) rq.getExternalConfig().get("extra");
        assertEquals("proxy", rqExtra.get("connectionMode"));
        assertEquals("rmq-proxy.internal:8081", rqExtra.get("proxyAddr"));
        assertEquals("trade-ns", rqExtra.get("namespace"));
        assertEquals(Boolean.TRUE, rqExtra.get("aclEnabled"));

        InfrastructureDbxConfigExporter.DbxConnection sen = byName(result, "Redis哨兵");
        Map<String, Object> senExtra = (Map<String, Object>) sen.getExternalConfig().get("extra");
        assertEquals("sentinel", senExtra.get("redisMode"));
        assertEquals("mymaster", senExtra.get("sentinelMaster"));
        assertEquals("10.3.0.10:26379,10.3.0.11:26379", senExtra.get("sentinelNodes"));

        InfrastructureDbxConfigExporter.DbxConnection clu = byName(result, "Redis集群");
        Map<String, Object> cluExtra = (Map<String, Object>) clu.getExternalConfig().get("extra");
        assertEquals("cluster", cluExtra.get("redisMode"));
        assertEquals("10.3.0.20:6379,10.3.0.21:6379", cluExtra.get("clusterNodes"));

        InfrastructureDbxConfigExporter.DbxConnection nc = byName(result, "Nacos集群");
        Map<String, Object> ncExtra = (Map<String, Object>) nc.getExternalConfig().get("extra");
        assertEquals("ns-prod-uuid", ncExtra.get("namespaceId"));
        assertEquals("ns-prod-uuid", ncExtra.get("namespace"));
        assertEquals("/nacos", ncExtra.get("contextPath"));
        assertEquals("10.3.0.30:8848,10.3.0.31:8848", ncExtra.get("serverAddr"));

        InfrastructureDbxConfigExporter.DbxConnection mg = byName(result, "MongoSRV");
        Map<String, Object> mgExtra = (Map<String, Object>) mg.getExternalConfig().get("extra");
        assertEquals("mongodb+srv", mgExtra.get("scheme"));
        assertEquals(Boolean.TRUE, mgExtra.get("srv"));
        assertEquals("admin", mgExtra.get("authSource"));
        assertEquals("rs0", mgExtra.get("replicaSet"));
        assertEquals(Boolean.TRUE, mg.getUseSsl());
        assertFalse(String.valueOf(mg.getHost()).contains("secretpass"));

        InfrastructureDbxConfigExporter.DbxConnection es = byName(result, "ES多节点");
        Map<String, Object> esExtra = (Map<String, Object>) es.getExternalConfig().get("extra");
        List<String> uris = (List<String>) esExtra.get("uris");
        assertEquals(Arrays.asList("https://10.3.0.40:9200", "https://10.3.0.41:9200"), uris);
        assertFalse(String.valueOf(uris).contains("superpwd"), "ES 多节点 uris 必须剥除内嵌密码");
    }
}
