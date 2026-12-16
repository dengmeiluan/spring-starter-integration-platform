package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.parser.JavaPropertiesEncoder;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public final class DeveloperClientTemplateRenderer
        implements InfrastructureConnectionTemplateRenderer {

    private static final Set<String> SQL_DATABASE_PRODUCTS =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                    "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                    "ORACLE", "SQLSERVER")));

    private static final Set<String> GENERIC_CREDENTIAL_PRODUCTS =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                    "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                    "ORACLE", "SQLSERVER", "REDIS", "ELASTICSEARCH", "OSS",
                    "MILVUS", "KAFKA", "ROCKETMQ", "RABBITMQ",
                    "CANAL", "KETTLEPACK", "DINGTALK")));

    private final InfrastructureTemplateKey key;
    private final InfrastructureTemplateCompatibility compatibility;
    private final String fileName;
    private final Function<InfrastructureTemplateContext, String> content;
    private final Set<String> applicableProducts;
    private final String riskLevel;

    private DeveloperClientTemplateRenderer(
            InfrastructureTemplateKey key,
            InfrastructureTemplateCompatibility compatibility,
            String fileName,
            Function<InfrastructureTemplateContext, String> content,
            Set<String> applicableProducts,
            String riskLevel) {
        this.key = key;
        this.compatibility = compatibility;
        this.fileName = fileName;
        this.content = content;
        this.applicableProducts = applicableProducts;
        this.riskLevel = riskLevel;
    }

    public static DeveloperClientTemplateRenderer jdbcProperties() {
        return nativeProperties(key("DATABASE", "SPRING_BOOT", "2.3.12.RELEASE",
                        "PROPERTIES"), "application-dev.properties", properties(
                        "spring.datasource.url", "${DATABASE_URL:}",
                        "spring.datasource.username", "${DATABASE_USERNAME:}",
                        "spring.datasource.password", "${DATABASE_PASSWORD:}"),
                SQL_DATABASE_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer jdbcYaml() {
        return nativeText(key("DATABASE", "SPRING_BOOT", "ANY", "YAML"),
                "application-dev.yml", context -> String.join("\n",
                        "spring:",
                        "  datasource:",
                        "    url: ${DATABASE_URL:}",
                        "    username: ${DATABASE_USERNAME:}",
                        "    password: ${DATABASE_PASSWORD:}"),
                SQL_DATABASE_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer pythonSqlAlchemy() {
        return nativeText(key("DATABASE", "PYTHON", "3", "ENV"),
                "sqlalchemy.env", context -> "DATABASE_URL=${DATABASE_URL}",
                SQL_DATABASE_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer pythonRedis() {
        return nativeText(key("REDIS", "PYTHON", "3", "ENV"),
                "redis.env", context -> "REDIS_URL=${REDIS_URL}", null);
    }

    public static DeveloperClientTemplateRenderer pythonElasticsearch() {
        return nativeText(key("ELASTICSEARCH", "PYTHON", "3", "ENV"),
                "elasticsearch.env", context -> String.join("\n",
                        "ELASTICSEARCH_URL=${ELASTICSEARCH_URL}",
                        "ELASTICSEARCH_API_KEY=${ELASTICSEARCH_API_KEY}"), null);
    }

    public static DeveloperClientTemplateRenderer pythonKafka() {
        return nativeText(key("KAFKA", "PYTHON", "3", "ENV"),
                "kafka.env", context -> String.join("\n",
                        "KAFKA_BOOTSTRAP_SERVERS=${KAFKA_BOOTSTRAP_SERVERS}",
                        "KAFKA_USERNAME=${KAFKA_USERNAME}",
                        "KAFKA_PASSWORD=${KAFKA_PASSWORD}"), null);
    }

    public static DeveloperClientTemplateRenderer nodeEnv() {
        return nativeText(key("GENERIC", "NODE_JS", "LTS", "ENV"),
                ".env.example", context -> String.join("\n",
                        "CONNECTION_URL=${CONNECTION_URL}",
                        "CONNECTION_USERNAME=${CONNECTION_USERNAME}",
                        "CONNECTION_PASSWORD=${CONNECTION_PASSWORD}"),
                GENERIC_CREDENTIAL_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer nodeJson() {
        return nativeText(key("GENERIC", "NODE_JS", "LTS", "JSON"),
                "connection.json", context -> String.join("\n",
                        "{",
                        "  \"url\": \"${CONNECTION_URL}\",",
                        "  \"username\": \"${CONNECTION_USERNAME}\",",
                        "  \"password\": \"${CONNECTION_PASSWORD}\"",
                        "}"),
                GENERIC_CREDENTIAL_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer redisUri() {
        return nativeText(key("REDIS", "REDIS_CLIENT", "ANY", "URI"),
                "redis-uri.txt", context -> "${REDIS_URL}", null);
    }

    public static DeveloperClientTemplateRenderer kafkaClientProperties() {
        return nativeProperties(key("KAFKA", "JAVA_CLIENT", "ANY", "PROPERTIES"),
                "kafka-client.properties", properties(
                        "bootstrap.servers", "${KAFKA_BOOTSTRAP_SERVERS:}",
                        "sasl.jaas.config", "${KAFKA_SASL_JAAS_CONFIG:}"), null);
    }

    public static DeveloperClientTemplateRenderer rocketMqClientProperties() {
        return nativeProperties(key("ROCKETMQ", "JAVA_CLIENT", "ANY", "PROPERTIES"),
                "rocketmq-client.properties", properties(
                        "rocketmq.name-server", "${ROCKETMQ_NAME_SERVER:}",
                        "rocketmq.access-key", "${ROCKETMQ_ACCESS_KEY:}",
                        "rocketmq.secret-key", "${ROCKETMQ_SECRET_KEY:}"), null);
    }

    public static DeveloperClientTemplateRenderer dataGripAssistedCopy() {
        return assisted("DATABASE", "DATAGRIP", "VERSION_PENDING",
                SQL_DATABASE_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer dBeaverAssistedCopy() {
        return assisted("DATABASE", "DBEAVER", "VERSION_PENDING",
                SQL_DATABASE_PRODUCTS);
    }

    public static DeveloperClientTemplateRenderer redisDesktopAssistedCopy() {
        return assisted("REDIS", "REDIS_DESKTOP", "VERSION_PENDING", null);
    }

    public static DeveloperClientTemplateRenderer elasticsearchDesktopAssistedCopy() {
        return assisted("ELASTICSEARCH", "ELASTICSEARCH_DESKTOP",
                "VERSION_PENDING", null);
    }

    public static DeveloperClientTemplateRenderer navicatAssistedCopy() {
        return assisted("DATABASE", "NAVICAT", "VERSION_PENDING",
                SQL_DATABASE_PRODUCTS);
    }

    @Override
    public InfrastructureTemplateKey key() {
        return key;
    }

    @Override
    public InfrastructureTemplateCompatibility compatibility() {
        return compatibility;
    }

    @Override
    public boolean requiresCredential() {
        return false;
    }

    @Override
    public Set<String> applicableProducts() {
        return applicableProducts == null
                ? InfrastructureConnectionTemplateRenderer.super.applicableProducts()
                : applicableProducts;
    }

    @Override
    public String riskLevel() {
        return riskLevel == null
                ? InfrastructureConnectionTemplateRenderer.super.riskLevel()
                : riskLevel;
    }

    @Override
    public Map<String, byte[]> render(InfrastructureTemplateContext context) {
        return Collections.singletonMap(fileName,
                content.apply(context).getBytes(StandardCharsets.UTF_8));
    }

    private static DeveloperClientTemplateRenderer nativeProperties(
            InfrastructureTemplateKey key, String fileName,
            Map<String, String> properties, Set<String> applicableProducts) {
        return nativeText(key, fileName,
                context -> JavaPropertiesEncoder.renderTemplate(properties),
                applicableProducts);
    }

    private static DeveloperClientTemplateRenderer nativeText(
            InfrastructureTemplateKey key, String fileName,
            Function<InfrastructureTemplateContext, String> content,
            Set<String> applicableProducts) {
        return new DeveloperClientTemplateRenderer(key,
                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                fileName, content, applicableProducts, null);
    }

    private static DeveloperClientTemplateRenderer assisted(
            String productType, String stack, String stackVersion,
            Set<String> applicableProducts) {
        return new DeveloperClientTemplateRenderer(
                key(productType, stack, stackVersion, "FIELD_MAP"),
                InfrastructureTemplateCompatibility.ASSISTED_COPY,
                "assisted-copy.txt",
                context -> String.join("\n",
                        "辅助复制，仅提供字段映射。",
                        "endpoint=${CONNECTION_ENDPOINT}",
                        "username=${CONNECTION_USERNAME}",
                        "password=${CONNECTION_PASSWORD}"),
                applicableProducts,
                RISK_HIGH_RISK_ADMIN);
    }

    private static InfrastructureTemplateKey key(String productType,
                                                  String stack,
                                                  String stackVersion,
                                                  String outputFormat) {
        return new InfrastructureTemplateKey(productType, stack, stackVersion,
                outputFormat, "ENV_REFERENCE");
    }

    private static Map<String, String> properties(String... entries) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            properties.put(entries[index], entries[index + 1]);
        }
        return properties;
    }
}
