package io.github.dengmeiluan.infra.catalog;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class SafeResourceAttributeValidator {

    private static final int MAX_VALUE_LENGTH = 512;
    private static final Pattern CANONICAL_INTEGER = Pattern.compile("0|[1-9][0-9]*");
    private static final Pattern PLAIN_FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,511}");
    private static final Pattern CAPACITY_FORMAT = Pattern.compile(
            "(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:B|KB|MB|GB|TB|PB)");

    private static final Map<String, Map<String, AttributeRule>> RULES = createRules();

    public Map<String, String> validate(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            Map<String, ?> attributes) {
        if (productType == null || resourceType == null) {
            throw invalidRequest();
        }
        Map<String, AttributeRule> rules = RULES.get(tupleKey(productType, resourceType));
        if (rules == null) {
            throw invalidRequest();
        }
        if (attributes == null || attributes.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : attributes.entrySet()) {
            String name = entry.getKey();
            if (name == null || isSecretKey(name)) {
                throw invalidRequest();
            }
            AttributeRule rule = rules.get(name);
            if (rule == null) {
                throw invalidRequest();
            }
            result.put(name, rule.validate(entry.getValue()));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, Map<String, AttributeRule>> createRules() {
        Map<String, Map<String, AttributeRule>> rules = new LinkedHashMap<>();
        register(rules, InfrastructureProductType.MYSQL, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                databaseTableFields());
        register(rules, InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.TABLE,
                databaseTableFields());
        register(rules, InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.SCHEMA);
        register(rules, InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                databaseTableFields());
        register(rules, InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.SCHEMA);
        register(rules, InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.TABLE,
                databaseTableFields());
        // 2026-11-29：Oracle / SQL Server 迁入枚举后必须同步放行属性——
        // 漏一处即整批 invalidRequest（与 RABBITMQ×EXCHANGE 零字段事故同型）。
        register(rules, InfrastructureProductType.ORACLE, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.ORACLE, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.ORACLE, InfrastructureResourceType.SCHEMA);
        register(rules, InfrastructureProductType.ORACLE, InfrastructureResourceType.TABLE,
                databaseTableFields());
        register(rules, InfrastructureProductType.SQLSERVER, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()));
        register(rules, InfrastructureProductType.SQLSERVER, InfrastructureResourceType.DATABASE,
                field("tableCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.SQLSERVER, InfrastructureResourceType.SCHEMA);
        register(rules, InfrastructureProductType.SQLSERVER, InfrastructureResourceType.TABLE,
                databaseTableFields());

        register(rules, InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("status", status()),
                field("version", plainFormat()), field("specification", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                field("partitionCount", integer(1_000_000)), field("replicaCount", integer(1_000)),
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                field("state", closed("STABLE", "EMPTY", "PREPARING_REBALANCE", "COMPLETING_REBALANCE",
                        "DEAD", "UNKNOWN")), field("memberCount", integer(1_000_000)),
                field("subscriptionCount", integer(1_000_000)),
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));

        register(rules, InfrastructureProductType.NACOS, InfrastructureResourceType.SERVICE,
                field("displayName", displayText()),
                field("instanceCount", integer(1_000_000)),
                field("healthyInstanceCount", integer(1_000_000)));
        register(rules, InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("status", status()),
                field("version", plainFormat()), field("specification", plainFormat()),
                // 2026-11-28：云盘点把 4.0/5.0 并集时用 cloudProduct 标注来源版本（ROCKETMQ5）；
                // 不在白名单会被判非法 → 6 个 5.0 实例全部 itemFailure，盘点恒 0。
                field("cloudProduct", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        // 2026-09-01：DLQ/RETRY 链路可见化——纯 topic 名约定派生，无新增数据面调用。
        // topicRole 标记该 topic 在投递链路中的角色，linkedGroup 为其归属消费组。
        // 2026-09-02：queueNum（写队列总数，name-server 路由查询）。
        register(rules, InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC,
                field("topicRole", closed("NORMAL", "RETRY", "DLQ")),
                field("linkedGroup", plainFormat()),
                field("queueNum", integer(1_000_000)),
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.CONSUMER_GROUP,
                field("state", closed("ONLINE", "OFFLINE", "UNKNOWN")),
                field("subscriptionCount", integer(1_000_000)),
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));

        register(rules, InfrastructureProductType.RABBITMQ, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("status", status()),
                field("version", plainFormat()), field("specification", plainFormat()),
                // 同上：云盘点标 cloudProduct=AMQP。
                field("cloudProduct", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        // 2026-11-28：云托管 MQ（阿里云 AMQP / 腾讯 TDMQ）的队列由云 OpenAPI 枚举，目录行的
        // provider/instance 只能是**登记侧**（Nacos 配置实例 mse-*）。承载实例坐标另记这三个键，
        // 位置投影透出而不改 resourceKey（instanceId 参与 sourceKey，改它会重排全部既有资源键）。
        register(rules, InfrastructureProductType.RABBITMQ, InfrastructureResourceType.QUEUE,
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        // 2026-11-29：交换机也可来自云名单（阿里云 ListExchanges），与队列同款承载坐标。
        register(rules, InfrastructureProductType.RABBITMQ, InfrastructureResourceType.EXCHANGE,
                field("carrierProvider", plainFormat()),
                field("carrierInstanceId", plainFormat()),
                field("carrierRegionId", plainFormat()),
                field("cloudAccountEnv", plainFormat()));

        register(rules, InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("status", status()),
                field("version", plainFormat()), field("specification", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                field("health", closed("GREEN", "YELLOW", "RED")),
                field("primaryShards", integer(1_000_000)), field("replicaShards", integer(1_000_000)),
                field("docsCount", integer(Long.MAX_VALUE)), field("storeSize", integer(Long.MAX_VALUE)),
                field("uuid", plainFormat()),
                // 2026-09-02：创建时间(epoch ms)/开关状态——同调用加列零额外负载
                field("creationDate", integer(Long.MAX_VALUE)),
                field("status", closed("OPEN", "CLOSE")),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.ALIAS,
                field("indexCount", integer(1_000_000)),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.DATA_STREAM,
                field("generation", integer(Long.MAX_VALUE)), field("backingIndexCount", integer(1_000_000)),
                field("cloudAccountEnv", plainFormat()));

        register(rules, InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("version", plainFormat()),
                field("specification", plainFormat()), field("capacity", capacity()),
                field("securityState", closed("ENABLED", "DISABLED", "UNKNOWN")),
                // 2026-09-02：INFO 只读回填（keyspace 合计/server 版本）
                field("keyCount", integer(Long.MAX_VALUE)), field("dbCount", integer(1_000_000)),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.MILVUS, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("status", status()),
                field("version", plainFormat()), field("specification", plainFormat()));
        register(rules, InfrastructureProductType.MILVUS, InfrastructureResourceType.COLLECTION,
                field("rowCount", integer(Long.MAX_VALUE)), field("dimension", integer(1_000_000_000)));
        // 2026-11-29：OSS 桶即实例。只放行「端点地址」这一条无敏感信息，便于界面显示归属；
        // bucket 名本身是资源名，不重复进属性（与 Redis/ES 的 instance 同口径）。
        register(rules, InfrastructureProductType.OSS, InfrastructureResourceType.INSTANCE,
                field("endpointUrl", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("engine", closed("MYSQL", "POSTGRESQL", "MARIADB", "SQLSERVER")),
                field("engineVersion", plainFormat()), field("status", status()),
                field("instanceClass", plainFormat()),
                field("cloudAccountEnv", plainFormat()));
        register(rules, InfrastructureProductType.POLARDB, InfrastructureResourceType.INSTANCE,
                field("displayName", displayText()), field("engine", closed("MYSQL", "POSTGRESQL")),
                field("engineVersion", plainFormat()), field("status", status()),
                field("dbType", closed("MYSQL", "POSTGRESQL")),
                field("cloudAccountEnv", plainFormat()));

        return Collections.unmodifiableMap(rules);
    }

    /**
     * 数据库族 TABLE 资源的目录元信息字段（元信息增强）：全部来自系统目录的只读查询，
     * scanner 按产品能力填子集——MySQL 系可填 engine/createdAt，PG 系无对象创建时间可填。
     */
    private static Field[] databaseTableFields() {
        return new Field[]{
                field("relationKind", closed("TABLE", "VIEW", "MATERIALIZED_VIEW", "PARTITIONED_TABLE")),
                field("estimatedRows", integer(Long.MAX_VALUE)),
                field("engine", plainFormat()),
                field("tableComment", displayText()),
                field("createdAt", displayText()),
                field("autoIncrement", integer(Long.MAX_VALUE)),
                field("collation", plainFormat()),
                field("sizeBytes", integer(Long.MAX_VALUE))};
    }

    private static void register(Map<String, Map<String, AttributeRule>> rules,
                                 InfrastructureProductType productType,
                                 InfrastructureResourceType resourceType,
                                 Field... fields) {
        Map<String, AttributeRule> tuple = new LinkedHashMap<>();
        for (Field field : fields) {
            tuple.put(field.name, field.rule);
        }
        rules.put(tupleKey(productType, resourceType), Collections.unmodifiableMap(tuple));
    }

    private static Field field(String name, AttributeRule rule) {
        return new Field(name, rule);
    }

    private static AttributeRule displayText() {
        return value -> {
            return safeString(value);
        };
    }

    private static AttributeRule plainFormat() {
        return value -> {
            String text = safeString(value);
            if (!PLAIN_FORMAT.matcher(text).matches()) {
                throw invalidRequest();
            }
            return text;
        };
    }

    private static AttributeRule status() {
        // 2026-11-28：补云厂商真实状态词。阿里云 AMQP 的实例状态是 SERVING（实测），
        // 此前不在词表里 → 属性校验抛 invalidRequest → 整个 RABBITMQ 云来源被记成
        // itemFailure，盘点结果 0 条（ALIYUN-INVENTORY parsed=1 却 discoveredSources=0）。
        return closed("RUNNING", "STOPPED", "CREATING", "UPDATING", "FAILED", "AVAILABLE",
                "UNAVAILABLE", "ONLINE", "OFFLINE", "DELETING", "STARTING", "UNKNOWN",
                "SERVING");
    }

    private static AttributeRule closed(String... values) {
        Set<String> allowed = Collections.unmodifiableSet(
                new LinkedHashSet<>(Arrays.asList(values)));
        return value -> {
            String text = safeString(value);
            if (!allowed.contains(text)) {
                throw invalidRequest();
            }
            return text;
        };
    }

    private static AttributeRule integer(long maximum) {
        return value -> {
            String text = safeString(value);
            if (!CANONICAL_INTEGER.matcher(text).matches()
                    || new BigInteger(text).compareTo(BigInteger.valueOf(maximum)) > 0) {
                throw invalidRequest();
            }
            return text;
        };
    }

    private static AttributeRule capacity() {
        return value -> {
            String text = safeString(value);
            if (!CAPACITY_FORMAT.matcher(text).matches()) {
                throw invalidRequest();
            }
            return text;
        };
    }

    private static String safeString(Object value) {
        if (!(value instanceof String)) {
            throw invalidRequest();
        }
        String text = InfrastructureSafeText.normalize((String) value);
        if (text.isEmpty() || text.length() > MAX_VALUE_LENGTH
                || InfrastructureSafeText.hasIsoControl(text)
                || InfrastructureSafeText.isUrl(text)
                || InfrastructureSafeText.hasUserInfo(text)
                || InfrastructureSafeText.isCredentialShaped(text)) {
            throw invalidRequest();
        }
        return text;
    }

    private static boolean isSecretKey(String key) {
        return InfrastructureSafeText.isCredentialKey(key);
    }

    private static String tupleKey(InfrastructureProductType productType,
                                   InfrastructureResourceType resourceType) {
        return productType.name() + ':' + resourceType.name();
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private interface AttributeRule {
        String validate(Object value);
    }

    private static final class Field {
        private final String name;
        private final AttributeRule rule;

        private Field(String name, AttributeRule rule) {
            this.name = name;
            this.rule = rule;
        }
    }
}
