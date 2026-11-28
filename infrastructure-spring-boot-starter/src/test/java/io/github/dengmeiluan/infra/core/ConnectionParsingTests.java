package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;

/**
 * ConnectionParsingTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see AdditionalConnectionParsingTest
 * @see RabbitMqConnectionParserTest
 */
@Suite
@SelectClasses({ConnectionParsingTests.AdditionalConnectionParsingTest.class, ConnectionParsingTests.RabbitMqConnectionParserTest.class})
public final class ConnectionParsingTests {
    private ConnectionParsingTests() {
    }

    // ──── AdditionalConnectionParsingTest ────

    static class AdditionalConnectionParsingTest {

        private final InfrastructureSecretClassifier classifier =
                new InfrastructureSecretClassifier();

        @Test
        void milvusParserPrefersReadOnlyCredentialsAndKeepsBothModesOutOfMaskedOutput() {
            MilvusConnectionParser parser = new MilvusConnectionParser(classifier);
            assertEquals(setOf("MILVUS"), parser.productTypes());

            ResolvedInfrastructureConnection resolved = parser.parse(source("MILVUS"), values(
                    "host", "milvus.example.test",
                    "proxy_port", "19530",
                    "attu_port", "8000",
                    "collection_name", "synthetic_collection",
                    "partition_name", "synthetic_partition",
                    "ro_user", "synthetic-ro-user",
                    "ro_passwd", "synthetic-ro-secret",
                    "rw_user", "synthetic-rw-user",
                    "rw_passwd", "synthetic-rw-secret"));

            assertEquals("milvus.example.test:19530", resolved.getEndpointSummary());
            assertEquals("synthetic-ro-user", resolved.getPrincipalSummary());
            assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
            assertEquals("synthetic-ro-secret", resolved.reveal("ro_passwd"));
            assertEquals("synthetic-rw-secret", resolved.reveal("rw_passwd"));
            assertTrue(resolved.copy("READ_ONLY_PROPERTIES").contains("synthetic-ro-secret"));
            assertTrue(resolved.copy("READ_WRITE_PROPERTIES").contains("synthetic-rw-secret"));
            assertSecretFree(resolved, resolved.toMaskedView(),
                    "synthetic-ro-secret", "synthetic-rw-secret");
        }

        @Test
        void milvusTreatsBlankOptionalFieldsAsAbsent() {
            MilvusConnectionParser parser = new MilvusConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source("MILVUS"), values(
                    "host", "milvus.example.test",
                    "proxy_port", "19530",
                    "ro_user", "",
                    "ro_passwd", "",
                    "rw_user", "synthetic-rw-user",
                    "rw_passwd", "synthetic-rw-secret",
                    "collection_name", "",
                    "partition_name", ""));

            assertEquals("synthetic-rw-user", resolved.getPrincipalSummary());
            assertEquals("READ_WRITE_PREFIX", resolved.getSafeFields().get("credentialMode"));
            assertEquals("synthetic-rw-secret", resolved.reveal("rw_passwd"));
        }

        @Test
        void rocketMqTreatsBlankOptionalMetadataAsAbsent() {
            RocketMqConnectionParser parser = new RocketMqConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source("ROCKETMQ"), values(
                    "nameserver", "rocket.example.test:9876",
                    "namespace", "",
                    "accesskey", "",
                    "secretkey", "synthetic-rocket-secret"));

            assertEquals("rocket.example.test:9876", resolved.getEndpointSummary());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-rocket-secret", resolved.reveal("secretKey"));
            assertFalse(resolved.getSafeFields().containsKey("accesskey"));
        }

        @Test
        void serviceIntegrationParserHandlesCanalKettlePackOssAndDingTalkShapes() {
            ServiceIntegrationConnectionParser parser =
                    new ServiceIntegrationConnectionParser(classifier);
            assertEquals(setOf("CANAL", "KETTLEPACK", "OSS", "DINGTALK"),
                    parser.productTypes());

            ResolvedInfrastructureConnection canal = parser.parse(source("CANAL"), values(
                    "host", "canal.example.test", "port", "11111",
                    "user", "synthetic-user", "passwd", "synthetic-canal-secret"));
            assertEquals("canal.example.test:11111", canal.getEndpointSummary());
            assertEquals("synthetic-canal-secret", canal.reveal("password"));
            assertSecretFree(canal, canal.toMaskedView(), "synthetic-canal-secret");

            ResolvedInfrastructureConnection kettle = parser.parse(source("KETTLEPACK"), values(
                    "url", "https://kettle.example.test/api?token=synthetic-query-secret",
                    "user", "synthetic-user", "passwd", "synthetic-kettle-secret"));
            assertEquals("https://kettle.example.test/api", kettle.getEndpointSummary());
            assertEquals("kettle.example.test", kettle.getSafeFields().get("host"));
            assertEquals("443", kettle.getSafeFields().get("port"));
            assertSecretFree(kettle, kettle.toMaskedView(),
                    "synthetic-query-secret", "synthetic-kettle-secret");

            ResolvedInfrastructureConnection oss = parser.parse(source("OSS"), values(
                    "shanghai_url", "https://bucket.example.test?token=synthetic-query-secret",
                    "bucketname", "synthetic-bucket",
                    "accesskey", "synthetic-access-key",
                    "serectkey", "synthetic-oss-secret"));
            assertEquals("https://bucket.example.test", oss.getEndpointSummary());
            assertEquals("synthetic-bucket", oss.getSafeFields().get("bucket"));
            // 2026-11-29：OSS 也必须落端点坐标，否则通用 TCP 探针无从验证（恒「不适用」）
            assertEquals("bucket.example.test", oss.getSafeFields().get("endpointHost"));
            assertEquals("443", oss.getSafeFields().get("port"));
            assertEquals("synthetic-oss-secret", oss.reveal("secretKey"));
            assertSecretFree(oss, oss.toMaskedView(),
                    "synthetic-query-secret", "synthetic-oss-secret");

            ResolvedInfrastructureConnection dingTalk = parser.parse(source("DINGTALK"), values(
                    "access_token", "synthetic-primary-token",
                    "sync_warn_access_token", "synthetic-sync-token",
                    "update_warn_access_token", "synthetic-update-token",
                    "warn_phone", "synthetic-private-phone"));
            assertEquals(SecretState.AVAILABLE, dingTalk.getState());
            assertEquals("synthetic-primary-token", dingTalk.reveal("accessToken"));
            assertFalse(dingTalk.getSafeFields().containsKey("warnPhone"));
            assertSecretFree(dingTalk, dingTalk.toMaskedView(),
                    "synthetic-primary-token", "synthetic-sync-token",
                    "synthetic-update-token", "synthetic-private-phone");
        }

        @Test
        void serviceIntegrationParserAcceptsStandardAliyunOssAliases() {
            ServiceIntegrationConnectionParser parser =
                    new ServiceIntegrationConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source("OSS"), values(
                    "endpoint", "https://oss.example.test",
                    "bucketName", "synthetic-bucket",
                    "accessKeyId", "synthetic-access-key",
                    "accessKeySecret", "synthetic-oss-secret"));

            assertEquals("https://oss.example.test", resolved.getEndpointSummary());
            assertEquals("synthetic-bucket", resolved.getSafeFields().get("bucket"));
            assertEquals("synthetic-access-key", resolved.getPrincipalSummary());
            assertEquals("synthetic-oss-secret", resolved.reveal("secretKey"));
            assertSecretFree(resolved, resolved.toMaskedView(), "synthetic-oss-secret");
        }

        @Test
        void serviceIntegrationParserNormalizesBareOssEndpointToHttps() {
            ServiceIntegrationConnectionParser parser =
                    new ServiceIntegrationConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source("OSS"), values(
                    "endpoint", "oss.example.test",
                    "bucket", "synthetic-bucket",
                    "accessKeyId", "synthetic-access-key",
                    "accessKeySecret", "synthetic-oss-secret"));

            assertEquals("https://oss.example.test", resolved.getEndpointSummary());
            assertEquals("synthetic-bucket", resolved.getSafeFields().get("bucket"));
            assertEquals("synthetic-access-key", resolved.getPrincipalSummary());
            assertSecretFree(resolved, resolved.toMaskedView(), "synthetic-oss-secret");
        }

        @Test
        void additionalParsersFailClosedWithSafeMessages() {
            MilvusConnectionParser milvus = new MilvusConnectionParser(classifier);
            ServiceIntegrationConnectionParser integrations =
                    new ServiceIntegrationConnectionParser(classifier);

            BizException missingMilvusPort = assertThrows(BizException.class,
                    () -> milvus.parse(source("MILVUS"), values(
                            "host", "milvus.example.test",
                            "rw_passwd", "synthetic-secret")));
            assertEquals("Milvus连接字段不完整或格式不正确",
                    missingMilvusPort.getMessage());
            assertFalse(missingMilvusPort.getMessage().contains("synthetic-secret"));

            BizException unsafeUrl = assertThrows(BizException.class,
                    () -> integrations.parse(source("KETTLEPACK"), values(
                            "url", "file:///synthetic-secret",
                            "passwd", "synthetic-secret")));
            assertEquals("KettlePack连接地址缺失或格式不正确", unsafeUrl.getMessage());
            assertFalse(unsafeUrl.getMessage().contains("synthetic-secret"));
        }

        @Test
        void parserRegistryPreservesRocketMqAndMilvusActionableReasons() {
            InfrastructureConnectionParserRegistry registry = parserRegistry();

            assertReason(registry, "ROCKETMQ", "ROCKETMQ_NAMESERVER_EMPTY", values(
                    "nameserver", "",
                    "accesskey", "synthetic-access-key",
                    "secretkey", "synthetic-secret"));
            // 二百九十七批：https URL endpoint 是 MSE nameserver 合法形态（allowUrl），
            // 不再断言 FORMAT_UNSUPPORTED——合法路径由 parser 包 AnonymousAndUrlEndpoint
            // ParsingTest 锁定。语法非法样本（userinfo@host）仍走 FORMAT_UNSUPPORTED。
            assertReason(registry, "ROCKETMQ", "ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED", values(
                    "nameserver", "user:LEAK@rocket.example.test:9876",
                    "accesskey", "synthetic-access-key",
                    "secretkey", "synthetic-secret"));

            assertReason(registry, "MILVUS", "MILVUS_HOST_EMPTY", values(
                    "host", "", "proxy_port", "19530",
                    "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"));
            assertReason(registry, "MILVUS", "MILVUS_PROXY_PORT_INVALID", values(
                    "host", "milvus.example.test", "proxy_port", "not-a-port",
                    "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"));
            assertReason(registry, "MILVUS", "MILVUS_ACCOUNT_EMPTY", values(
                    "host", "milvus.example.test", "proxy_port", "19530",
                    "ro_passwd", "synthetic-secret"));
            assertReason(registry, "MILVUS", "MILVUS_CREDENTIAL_EMPTY", values(
                    "host", "milvus.example.test", "proxy_port", "19530",
                    "ro_user", "synthetic-user", "ro_passwd", ""));
        }

        @Test
        void parserRegistryClassifiesAllBlankObservedValuesAsEnvironmentNotConfigured() {
            InfrastructureConnectionParserRegistry registry = parserRegistry();
            Map<String, String> fields = values(
                    "nameserver", "",
                    "accesskey", "   ",
                    "secretkey", "");

            InfrastructureConnectionParseException failure = assertThrows(
                    InfrastructureConnectionParseException.class,
                    () -> registry.parse(source("ROCKETMQ"), fields));

            assertEquals("ENVIRONMENT_NOT_CONFIGURED", failure.getReasonCode());
            assertEquals("RocketMqConnectionParser", failure.getParserType());
            assertEquals(fields.keySet().stream().sorted().collect(Collectors.toList()),
                    failure.getObservedFieldNames());
        }

        @Test
        void parserRegistryPreservesServiceIntegrationActionableReasons() {
            InfrastructureConnectionParserRegistry registry = parserRegistry();

            assertReason(registry, "DINGTALK", "DINGTALK_TOKEN_EMPTY", values(
                    "access_token", "", "sync_warn_access_token", "",
                    "warn_phone", "synthetic-private-phone"));
            assertReason(registry, "CANAL", "CANAL_ENDPOINT_EMPTY", values(
                    "host", "", "port", "11111",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "CANAL", "CANAL_PORT_INVALID", values(
                    "host", "canal.example.test", "port", "not-a-port",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "KETTLEPACK", "KETTLEPACK_ENDPOINT_EMPTY", values(
                    "url", "", "user", "synthetic-user",
                    "passwd", "synthetic-secret"));
            assertReason(registry, "KETTLEPACK", "KETTLEPACK_EXTERNAL_REFERENCE", values(
                    "url", "${SYNTHETIC_KETTLEPACK_URL}",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "OSS", "OSS_ENDPOINT_EMPTY", values(
                    "bucket", "synthetic-bucket",
                    "accesskeyid", "synthetic-access-key",
                    "accesskeysecret", "synthetic-secret"));
            assertReason(registry, "OSS", "OSS_BUCKET_EMPTY", values(
                    "endpoint", "oss.example.test",
                    "accesskeyid", "synthetic-access-key",
                    "accesskeysecret", "synthetic-secret"));
        }

        @Test
        void parserRegistryPreservesDatabaseAndElasticsearchActionableReasons() {
            InfrastructureConnectionParserRegistry registry = parserRegistry();

            assertReason(registry, "ORACLE", "ORACLE_ENDPOINT_EMPTY", values(
                    "host", "", "port", "1521", "service_name", "synthetic-service",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "SQLSERVER", "SQLSERVER_ENDPOINT_EMPTY", values(
                    "host", "", "port", "1433", "database", "synthetic_db",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "ELASTICSEARCH", "ELASTICSEARCH_ENDPOINT_EMPTY", values(
                    "host", "", "user", "synthetic-user", "passwd", "synthetic-secret"));
            assertReason(registry, "ELASTICSEARCH", "ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED", values(
                    "host", "https://", "port", "9200",
                    "user", "synthetic-user", "passwd", "synthetic-secret"));
        }

        @Test
        void oracleAndSqlserverParseWithoutDatabaseIdentityForDatasyncFiles() {
            // 锁随迁（20260921 连接文件校准）：真实 datasync 文件（oracle/sqlserver_datasync_conn）
            // 没有 service_name/database，凭据键是 passw 变体——此前解析失败，
            // 现诚实解析端点+凭据，库名缺省不再拦整个连接
            InfrastructureConnectionParserRegistry registry = parserRegistry();

            ResolvedInfrastructureConnection oracle = registry.parse(source("ORACLE"), values(
                    "host", "192.0.2.242", "port", "1521",
                    "user", "dmetl_qa", "passw", "synthetic-secret"));
            assertEquals("192.0.2.242:1521", oracle.getEndpointSummary());
            assertEquals("dmetl_qa", oracle.getPrincipalSummary());
            assertFalse(oracle.getSafeFields().containsKey("serviceName"));

            ResolvedInfrastructureConnection sqlserver = registry.parse(source("SQLSERVER"), values(
                    "host", "192.0.2.185", "port", "1433",
                    "user", "SA", "passw", "synthetic-secret"));
            assertEquals("192.0.2.185:1433", sqlserver.getEndpointSummary());
            assertFalse(sqlserver.getSafeFields().containsKey("database"));
        }

        private InfrastructureConnectionParserRegistry parserRegistry() {
            return new InfrastructureConnectionParserRegistry(Arrays.asList(
                    new DatabaseConnectionParser(classifier),
                    new ElasticsearchConnectionParser(classifier),
                    new RocketMqConnectionParser(classifier),
                    new MilvusConnectionParser(classifier),
                    new ServiceIntegrationConnectionParser(classifier)));
        }

        private void assertReason(
                InfrastructureConnectionParserRegistry registry,
                String productType,
                String expectedReason,
                Map<String, String> fields) {
            InfrastructureConnectionParseException failure = assertThrows(
                    InfrastructureConnectionParseException.class,
                    () -> registry.parse(source(productType), fields));

            assertEquals(expectedReason, failure.getReasonCode());
            assertFalse(failure.getParserType().isEmpty());
            assertEquals(fields.keySet().stream().sorted().collect(Collectors.toList()),
                    failure.getObservedFieldNames());
            fields.values().stream()
                    .filter(value -> value != null && !value.isEmpty())
                    .forEach(value -> assertFalse(failure.toString().contains(value)));
        }

        private SourceLocator source(String productType) {
            return new SourceLocator(
                    "connection-" + productType, "source-" + productType,
                    "cn-test", "instance-id", "Synthetic instance",
                    "namespace-id", "Synthetic namespace", "public",
                    productType.toLowerCase() + "_synthetic_conn.properties", "properties",
                    "SYNTHETIC", productType);
        }

        private Map<String, String> values(String... entries) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < entries.length; index += 2) {
                result.put(entries[index], entries[index + 1]);
            }
            return result;
        }

        private Set<String> setOf(String... values) {
            return Arrays.stream(values).collect(Collectors.toSet());
        }

        private void assertSecretFree(
                ResolvedInfrastructureConnection resolved,
                InfrastructureConnectionVO view,
                String... forbiddenValues) {
            String rendered = resolved.getSafeFields() + String.valueOf(resolved)
                    + view + String.valueOf(view.getDetailFields());
            for (String forbidden : forbiddenValues) {
                assertFalse(rendered.contains(forbidden),
                        () -> "secret leaked into masked output: " + forbidden);
            }
        }
    }


    // ──── RabbitMqConnectionParserTest ────

    static class RabbitMqConnectionParserTest {

        private final InfrastructureSecretClassifier classifier =
                new InfrastructureSecretClassifier();

        @Test
        void parsesRabbitMqPropertiesAndKeepsCredentialsOutOfMaskedView() {
            RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                    "host", "rabbitmq.example.test",
                    "port", "5672",
                    "username", "synthetic-rabbit-user",
                    "password", "synthetic-rabbit-secret",
                    "virtual-host", "application"));

            assertEquals("rabbitmq.example.test:5672", resolved.getEndpointSummary());
            assertEquals("synthetic-rabbit-user", resolved.getPrincipalSummary());
            assertEquals("application", resolved.getSafeFields().get("virtualHost"));
            assertEquals("synthetic-rabbit-secret", resolved.reveal("password"));
            assertTrue(resolved.copy("CONNECTION_PROPERTIES").contains("synthetic-rabbit-secret"));

            InfrastructureConnectionVO view = resolved.toMaskedView();
            String rendered = resolved.getSafeFields() + String.valueOf(resolved)
                    + view + String.valueOf(view.getDetailFields());
            assertFalse(rendered.contains("synthetic-rabbit-secret"));
        }

        @Test
        void acceptsSpringBootRabbitMqPropertyKeys() {
            RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                    "spring.rabbitmq.host", "rabbitmq.example.test",
                    "spring.rabbitmq.port", "5671",
                    "spring.rabbitmq.username", "synthetic-rabbit-user",
                    "spring.rabbitmq.password", "synthetic-rabbit-secret",
                    "spring.rabbitmq.virtual-host", "application",
                    "spring.rabbitmq.ssl.enabled", "true"));

            assertEquals("rabbitmq.example.test:5671", resolved.getEndpointSummary());
            assertEquals("true", resolved.getSafeFields().get("ssl"));
        }

        @Test
        void acceptsStandardAddressesAndVirtualHostAliases() {
            RabbitMqConnectionParser parser = new RabbitMqConnectionParser(classifier);

            ResolvedInfrastructureConnection resolved = parser.parse(source(), values(
                    "spring.rabbitmq.addresses", "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                    "spring.rabbitmq.username", "synthetic-rabbit-user",
                    "spring.rabbitmq.password", "synthetic-rabbit-secret",
                    "virtualhost", "application"));

            assertEquals(
                    "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                    resolved.getEndpointSummary());
            assertEquals(
                    "rabbit-a.example.test:5672,rabbit-b.example.test:5672",
                    resolved.getSafeFields().get("addresses"));
            assertEquals("application", resolved.getSafeFields().get("virtualHost"));
            assertTrue(resolved.copy("CONNECTION_PROPERTIES")
                    .contains("addresses=rabbit-a.example.test\\:5672,rabbit-b.example.test\\:5672"));
        }

        private SourceLocator source() {
            return new SourceLocator(
                    "rabbitmq-connection", "rabbitmq-source", "cn-test", "mse-test",
                    "Synthetic MSE", "namespace-id", "Synthetic namespace", "public",
                    "rabbitmq_innodealing_conn.properties", "properties", "MESSAGE_QUEUE", "RABBITMQ");
        }

        private Map<String, String> values(String... entries) {
            Map<String, String> values = new LinkedHashMap<>();
            for (int index = 0; index < entries.length; index += 2) {
                values.put(entries[index], entries[index + 1]);
            }
            return values;
        }
    }

}
