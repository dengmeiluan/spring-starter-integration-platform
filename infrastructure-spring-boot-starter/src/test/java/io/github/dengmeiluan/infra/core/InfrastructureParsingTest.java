package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureParsingTest {

    private final ConfigDocumentDecoder decoder = new ConfigDocumentDecoder();
    private final InfrastructureSecretClassifier classifier = new InfrastructureSecretClassifier();

    @Test
    void propertiesDecodeLowercasesKeysWithoutDeletingPunctuation() {
        Map<String, String> decoded = decoder.decode("properties",
                "Spring.Datasource.URL=jdbc:mysql://db.test:3306/demo\n"
                        + "Key-With_Underscore.Value=synthetic-value\n");

        assertEquals("jdbc:mysql://db.test:3306/demo", decoded.get("spring.datasource.url"));
        assertEquals("synthetic-value", decoded.get("key-with_underscore.value"));
        assertFalse(decoded.containsKey("keywithunderscorevalue"));
    }

    @Test
    void nestedJsonAndYamlDecodeToLowercaseDotKeys() {
        Map<String, String> json = decoder.decode("json",
                "{\"Spring\":{\"Redis\":{\"Host\":\"redis.test\",\"Port\":6380,\"Ssl\":true,\"Note\":null}}}");
        Map<String, String> yaml = decoder.decode("yml",
                "Spring:\n  Datasource:\n    URL: jdbc:postgresql://db.test:5432/demo\n    Enabled: true\n");

        assertEquals("redis.test", json.get("spring.redis.host"));
        assertEquals("6380", json.get("spring.redis.port"));
        assertEquals("true", json.get("spring.redis.ssl"));
        assertTrue(json.containsKey("spring.redis.note"));
        assertNull(json.get("spring.redis.note"));
        assertEquals("jdbc:postgresql://db.test:5432/demo", yaml.get("spring.datasource.url"));
        assertEquals("true", yaml.get("spring.datasource.enabled"));
    }

    @Test
    void decoderRejectsOversizeDuplicateUnsupportedStructuresFormatsAndMalformedDocumentsSafely() {
        char[] large = new char[1_048_577];
        Arrays.fill(large, 'x');
        assertSafeFailure("配置文件过大", "must-not-leak-large-content",
                () -> decoder.decode("properties", new String(large)));
        assertSafeFailure("配置键重复", "synthetic-first", "synthetic-second",
                () -> decoder.decode("properties", "Key=synthetic-first\nKEY=synthetic-second"));
        assertSafeFailure("配置键重复", "synthetic-first", "synthetic-second",
                () -> decoder.decode("json", "{\"Node\":{\"Key\":\"synthetic-first\"},"
                        + "\"node.key\":\"synthetic-second\"}"));
        assertSafeFailure("配置结构不受支持", "synthetic-array-value",
                () -> decoder.decode("json", "{\"key\":[\"synthetic-array-value\"]}"));
        assertSafeFailure("配置结构不受支持", "synthetic-empty-object",
                () -> decoder.decode("yaml", "key: {} # synthetic-empty-object"));
        assertSafeFailure("配置格式不受支持", "synthetic-unsupported-content",
                () -> decoder.decode("toml", "key=synthetic-unsupported-content"));
        assertSafeFailure("配置文件解析失败", "synthetic-malformed-value",
                () -> decoder.decode("json", "{\"key\":\"synthetic-malformed-value\""));
    }

    @Test
    void decoderRejectsTrailingJsonRootWithFixedSafeMessage() {
        assertSafeFailure("配置文件解析失败", new String[]{"\"a\":1", "\"b\":2"},
                () -> decoder.decode("json", "{\"a\":1} {\"b\":2}"));
    }

    @Test
    void decoderRejectsMultipleYamlRootsWithFixedSafeMessage() {
        assertSafeFailure("配置文件解析失败", new String[]{"a: 1", "b: 2"},
                () -> decoder.decode("yaml", "a: 1\n---\nb: 2"));
    }

    @Test
    void decoderAcceptsJsonAndYamlAtMaximumDepth() {
        assertTrue(decoder.decode("json", nestedJson(64, "synthetic-depth-value"))
                .containsValue("synthetic-depth-value"));
        assertTrue(decoder.decode("yaml", nestedYaml(64, "synthetic-depth-value"))
                .containsValue("synthetic-depth-value"));
    }

    @Test
    void decoderRejectsJsonBeyondMaximumDepthSafely() {
        assertSafeFailure("配置结构层级过深", "LEAK_MARKER",
                () -> decoder.decode("json", nestedJson(65, "LEAK_MARKER")));
    }

    @Test
    void decoderRejectsYamlBeyondMaximumDepthSafely() {
        assertSafeFailure("配置结构层级过深", "LEAK_MARKER",
                () -> decoder.decode("yaml", nestedYaml(65, "LEAK_MARKER")));
    }

    @Test
    void decoderRejectsYamlAliasExpansionBeforeFlattening() {
        StringBuilder yaml = new StringBuilder("anchor: &anchor [safe]\n");
        for (int i = 0; i < 51; i++) {
            yaml.append("alias").append(i).append(": *anchor\n");
        }
        assertThrows(BizException.class, () -> decoder.decode("yaml", yaml.toString()));
    }

    @Test
    void detectorUsesOnlyExactPrefixesAndHandlesCaseWithLocaleIndependentLowercasing() {
        InfrastructureTypeDetector detector = new InfrastructureTypeDetector();
        Map<String, String> expected = values(
                "mysql_orders.properties", "MYSQL",
                "polar_orders.yaml", "POLARDB_MYSQL",
                "postgres_orders.json", "POSTGRESQL",
                "pg_orders.yml", "POSTGRESQL",
                "polarpg_orders.properties", "POLARDB_POSTGRESQL",
                "redis_cache.yaml", "REDIS",
                "es_search.json", "ELASTICSEARCH",
                "es7_search.properties", "ELASTICSEARCH",
                "elasticsearch_search.properties", "ELASTICSEARCH",
                "kafka_events.yml", "KAFKA",
                "rocketmq_events.yaml", "ROCKETMQ",
                "mq_events.properties", "ROCKETMQ",
                "rabbitmq_events.properties", "RABBITMQ",
                "oracle_datasync_conn.properties", "ORACLE",
                "sqlserver_datasync_conn.properties", "SQLSERVER",
                "tdmysql_tx_spider_conn.properties", "MYSQL",
                "milvus_general_conn.properties", "MILVUS",
                "oss_onshore_conn.properties", "OSS",
                "canal_instance_conn.properties", "CANAL",
                "kettlepack_onshore_conn.properties", "KETTLEPACK",
                "dingtalk_onshore_conn.properties", "DINGTALK",
                "MYSQL_UPPER.properties", "MYSQL");

        expected.forEach((dataId, type) -> assertEquals(Optional.of(type), detector.detect(dataId)));
        assertEquals(Optional.empty(), detector.detect("mysqlx_orders.properties"));
        assertEquals(Optional.empty(), detector.detect("application.properties"));
        assertEquals(Optional.empty(), detector.detect(null));
    }

    @Test
    void classifierDistinguishesMissingEncryptedExternalAndAvailableValues() {
        assertEquals(SecretState.MISSING, classifier.classify(null));
        assertEquals(SecretState.MISSING, classifier.classify("  "));
        assertEquals(SecretState.ENCRYPTED, classifier.classify("ENC(synthetic-ciphertext)"));
        assertEquals(SecretState.EXTERNAL_REFERENCE, classifier.classify("${SYNTHETIC_SECRET}"));
        assertEquals(SecretState.AVAILABLE, classifier.classify("synthetic-plain-secret"));
    }

    @Test
    void registryRejectsDuplicateProductsAndMissingParser() {
        InfrastructureConnectionParser first = parserFor("MYSQL");
        InfrastructureConnectionParser duplicate = parserFor("MYSQL");
        IllegalArgumentException duplicateError = assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionParserRegistry(Arrays.asList(first, duplicate)));
        assertEquals("基础设施解析器产品类型重复: MYSQL", duplicateError.getMessage());

        InfrastructureConnectionParserRegistry registry = registry();
        BizException missing = assertThrows(BizException.class,
                () -> registry.parse(source("UNREGISTERED"), Collections.emptyMap()));
        assertEquals("该基础设施类型尚未适配", missing.getMessage());
    }

    @Test
    void registryReportsOnlyParserAndFieldNamesWhenParsingFails() {
        InfrastructureConnectionParser failing = new InfrastructureConnectionParser() {
            @Override
            public Set<String> productTypes() {
                return Collections.singleton("SYNTHETIC");
            }

            @Override
            public ResolvedInfrastructureConnection parse(
                    SourceLocator source, Map<String, String> values) {
                throw new InfrastructureConnectionParseException(
                        "safe parser reason", "ENDPOINT_VALUE_MISSING");
            }
        };
        InfrastructureConnectionParserRegistry registry =
                new InfrastructureConnectionParserRegistry(Collections.singletonList(failing));
        Map<String, String> values = new LinkedHashMap<>();
        values.put("z.password", "must-never-leak");
        values.put("a.url", "https://credential-bearing.example.test");
        values.put("invalid field name", "must-never-leak");
        values.put(String.join("", Collections.nCopies(129, "x")), "must-never-leak");
        for (int index = 0; index < 80; index++) {
            values.put(String.format("safe.field.%02d", index), "must-never-leak");
        }

        InfrastructureConnectionParseException failure = assertThrows(
                InfrastructureConnectionParseException.class,
                () -> registry.parse(source("SYNTHETIC"), values));

        assertEquals("safe parser reason", failure.getMessage());
        assertEquals("ENDPOINT_VALUE_MISSING", failure.getReasonCode());
        assertEquals("InfrastructureParsingTest$1", failure.getParserType());
        assertEquals(64, failure.getObservedFieldNames().size());
        assertTrue(failure.getObservedFieldNames().contains("a.url"));
        assertFalse(failure.getObservedFieldNames().contains("invalid field name"));
        assertFalse(failure.toString().contains("must-never-leak"));
        assertFalse(failure.toString().contains("credential-bearing.example.test"));
    }

    @Test
    void parserSpecificReasonVocabularyIsAllowlistedWithoutDowngrade() {
        List<String> reasons = Arrays.asList(
                "ROCKETMQ_NAMESERVER_EMPTY",
                "ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED",
                "MILVUS_HOST_EMPTY",
                "MILVUS_PROXY_PORT_INVALID",
                "MILVUS_ACCOUNT_EMPTY",
                "MILVUS_CREDENTIAL_EMPTY",
                "DINGTALK_TOKEN_EMPTY",
                "CANAL_ENDPOINT_EMPTY",
                "CANAL_PORT_INVALID",
                "KETTLEPACK_ENDPOINT_EMPTY",
                "KETTLEPACK_EXTERNAL_REFERENCE",
                "ORACLE_ENDPOINT_EMPTY",
                "ORACLE_SERVICE_NAME_EMPTY",
                "SQLSERVER_ENDPOINT_EMPTY",
                "SQLSERVER_DATABASE_EMPTY",
                "ELASTICSEARCH_ENDPOINT_EMPTY",
                "ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED",
                "OSS_ENDPOINT_EMPTY",
                "OSS_BUCKET_EMPTY");

        reasons.forEach(reason -> assertEquals(reason,
                new InfrastructureConnectionParseException(
                        "safe parser reason", reason).getReasonCode()));
    }

    @Test
    void databaseParserSupportsDatabaseProductsAndOnlyMatchingJdbcSchemes() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        assertEquals(setOf("MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                        "ORACLE", "SQLSERVER"),
                parser.productTypes());
        Map<String, String> schemes = values(
                "MYSQL", "jdbc:mysql://mysql.test:3306/demo",
                "POLARDB_MYSQL", "jdbc:mysql://polar-mysql.test:3306/demo",
                "POSTGRESQL", "jdbc:postgresql://postgres.test:5432/demo",
                "POLARDB_POSTGRESQL", "jdbc:postgresql://polar-pg.test:5432/demo");

        schemes.forEach((product, url) -> {
            ResolvedInfrastructureConnection resolved = parser.parse(source(product), values(
                    "spring.datasource.url", url,
                    "spring.datasource.username", "synthetic-db-user",
                    "spring.datasource.password", "synthetic-db-secret",
                    "ignored.password", "synthetic-ignored-secret"));

            assertEquals(product, resolved.getProductType());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals(url, resolved.getSafeFields().get("url"));
            assertEquals("synthetic-db-user", resolved.getSafeFields().get("username"));
            assertFalse(resolved.getSafeFields().containsKey("ignored.password"));
            assertEquals("synthetic-db-secret", resolved.reveal("password"));
            assertEquals("synthetic-db-secret", resolved.copy("PASSWORD"));
            assertTrue(resolved.copy("USERNAME_PASSWORD").contains("synthetic-db-secret"));
            assertEquals(url, resolved.copy("CONNECTION_URL"));
            assertSecretFree(resolved, resolved.toMaskedView(),
                    "synthetic-db-secret", "synthetic-ignored-secret");
        });

        assertSafeFailure("数据库连接地址类型不匹配", "synthetic-db-secret",
                () -> parser.parse(source("MYSQL"), values(
                        "url", "jdbc:postgresql://postgres.test:5432/demo",
                        "password", "synthetic-db-secret")));
        assertSafeFailure("数据库连接地址类型不匹配", "synthetic-db-secret",
                () -> parser.parse(source("POSTGRESQL"), values(
                        "url", "jdbc:mysql://mysql.test:3306/demo",
                        "password", "synthetic-db-secret")));

        ResolvedInfrastructureConnection authenticatedUrl = parser.parse(source("MYSQL"), values(
                "url", "jdbc:mysql://synthetic-url-user:synthetic-url-secret@mysql.test:3306/demo"
                        + "?password=synthetic-query-secret&useSSL=true"));
        assertEquals("jdbc:mysql://mysql.test:3306/demo",
                authenticatedUrl.getEndpointSummary());
        assertSecretFree(authenticatedUrl, authenticatedUrl.toMaskedView(),
                "synthetic-url-user", "synthetic-url-secret", "synthetic-query-secret");
    }

    @Test
    void exactReadOnlyDatabaseFieldsOverrideStandardAndWriteCredentials() {
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "ro_host", "readonly-db.test:3306",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", "synthetic-readonly-secret",
                        "username", "synthetic-write-user",
                        "password", "synthetic-write-secret",
                        "rw_passwd", "synthetic-rw-secret"));

        assertEquals(values(
                "roHost", "readonly-db.test:3306",
                "roUser", "synthetic-readonly-user",
                "credentialMode", "READ_ONLY_PREFIX"), resolved.getSafeFields());
        assertEquals("readonly-db.test:3306", resolved.getEndpointSummary());
        assertEquals("synthetic-readonly-user", resolved.getPrincipalSummary());
        assertEquals("synthetic-readonly-secret", resolved.reveal("ro_passwd"));
        assertEquals("秘密字段不可用",
                assertThrows(BizException.class, () -> resolved.reveal("password")).getMessage());
        assertEquals("ro_host=readonly-db.test\\:3306\n"
                        + "ro_user=synthetic-readonly-user\n"
                        + "ro_passwd=synthetic-readonly-secret",
                resolved.copy("READ_ONLY_PROPERTIES"));
        assertEquals("复制格式不受支持",
                assertThrows(BizException.class, () -> resolved.copy("USERNAME_PASSWORD")).getMessage());
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-readonly-secret", "synthetic-write-user",
                "synthetic-write-secret", "synthetic-rw-secret");
    }

    @Test
    void readOnlyPrefixCarriesDatabaseIntoSafeFields() {
        // 产线实锤（2026-08-14）：polarpg_general_conn.database=qa 从未被消费——
        // PG 扫描硬兜底连 postgres 维护库，业务库 3131 张表全漏收。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("POLARDB_POSTGRESQL"), values(
                        "ro_host", "pg.test:5432",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", "synthetic-readonly-secret",
                        "database", "qa"));

        assertEquals("qa", resolved.getSafeFields().get("database"));
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertSecretFree(resolved, resolved.toMaskedView(), "synthetic-readonly-secret");
    }

    @Test
    void readWritePrefixPrefersDatabaseKeyOverInstanceIdField() {
        // id 键是实例标识（pc-uf6...），不是库名——readWrite 分支把 id 当库名是误用。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "host", "mysql.test:3306",
                        "rw_user", "synthetic-rw-user",
                        "rw_passwd", "synthetic-rw-secret",
                        "database", "app_db",
                        "id", "pc-instance-1"));

        assertEquals("app_db", resolved.getSafeFields().get("database"));
    }

    @Test
    void databaseParserSafelyParsesOracleAndSqlServerHostPortCredentials() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        Map<String, String> ports = values("ORACLE", "1521", "SQLSERVER", "1433");

        ports.forEach((product, port) -> {
            ResolvedInfrastructureConnection resolved = parser.parse(source(product), values(
                    "host", product.toLowerCase() + ".example.test",
                    "port", port,
                    "service_name", "ORACLE".equals(product) ? "synthetic-service" : null,
                    "database", "SQLSERVER".equals(product) ? "synthetic_db" : null,
                    "user", "synthetic-user",
                    "passwd", "synthetic-secret"));

            assertEquals(product.toLowerCase() + ".example.test:" + port,
                    resolved.getEndpointSummary());
            assertEquals("synthetic-user", resolved.getPrincipalSummary());
            assertEquals("STANDARD_HOST_PORT", resolved.getSafeFields().get("credentialMode"));
            assertEquals("synthetic-secret", resolved.reveal("password"));
            assertTrue(resolved.copy("CONNECTION_PROPERTIES").contains("synthetic-secret"));
            assertSecretFree(resolved, resolved.toMaskedView(), "synthetic-secret");
        });
    }

    @Test
    void partialReadOnlyFieldsDoNotBlockCompleteStandardTestCredentials() {
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "url", "jdbc:mysql://mysql.test:3306/demo",
                        "username", "synthetic-write-user",
                        "password", "synthetic-write-secret",
                        "ro_user", "incomplete-readonly-user"));

        assertEquals("jdbc:mysql://mysql.test:3306/demo", resolved.getEndpointSummary());
        assertEquals("synthetic-write-user", resolved.getPrincipalSummary());
        assertEquals("synthetic-write-secret", resolved.reveal("password"));
        assertEquals("synthetic-write-secret", resolved.copy("PASSWORD"));
        assertFalse(resolved.getSafeFields().containsKey("credentialMode"));
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-write-secret", "incomplete-readonly-user");
    }

    @Test
    void legacySharedHostReadWriteFieldsRemainUsableWhenReadOnlyHostIsMissing() {
        // 20260921 运维二次实报语义随迁：无 ro_host 不再丢只读账号——host 端点
        // 解析照旧（本锁核心意图），账号摘要翻转为只读账号，ro_passwd 走只读直通。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "host", "legacy-db.test",
                        "port", "3307",
                        "id", "legacy_demo",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", "synthetic-readonly-secret",
                        "rw_user", "synthetic-write-user",
                        "rw_passwd", "synthetic-write-secret"));

        assertEquals("legacy-db.test:3307", resolved.getEndpointSummary());
        assertEquals("synthetic-readonly-user", resolved.getPrincipalSummary());
        assertEquals(values(
                "host", "legacy-db.test:3307",
                "database", "legacy_demo",
                "rwUser", "synthetic-write-user",
                "roUser", "synthetic-readonly-user",
                "credentialMode", "READ_ONLY_PREFIX"), resolved.getSafeFields());
        assertEquals("synthetic-readonly-secret", resolved.reveal("ro_passwd"));
        assertEquals("synthetic-write-secret", resolved.reveal("password"));
        assertTrue(resolved.copy("READ_ONLY_PROPERTIES").contains("ro_user=synthetic-readonly-user"));
        assertEquals("host=legacy-db.test\\:3307\n"
                        + "id=legacy_demo\n"
                        + "rw_user=synthetic-write-user\n"
                        + "rw_passwd=synthetic-write-secret",
                resolved.copy("READ_WRITE_PROPERTIES"));
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-write-secret", "synthetic-readonly-secret");
    }

    @Test
    void invalidReadOnlyHostFallsBackToCompleteLegacyReadWriteFields() {
        // 语义随迁（20260921）：ro_host 非法仍回落 host 端点解析（本锁核心意图），
        // 只读凭据随混合形态口径透出。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "host", "fallback-db.test",
                        "port", "3306",
                        "id", "fallback_demo",
                        "ro_host", "jdbc:mysql://invalid-readonly.test:3306/fallback_demo",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", "synthetic-readonly-secret",
                        "rw_user", "synthetic-write-user",
                        "rw_passwd", "synthetic-write-secret"));

        assertEquals("fallback-db.test:3306", resolved.getEndpointSummary());
        assertEquals("synthetic-readonly-user", resolved.getPrincipalSummary());
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertEquals("synthetic-readonly-secret", resolved.reveal("ro_passwd"));
        assertEquals("synthetic-write-secret", resolved.reveal("password"));
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-write-secret", "synthetic-readonly-secret");
    }

    @Test
    void hybridReadOnlyCredentialIsExposedWhenReadWriteShapeLacksReadOnlyHost() {
        // 20260921 运维二次实报（prd mysql_inter_conn：ro_user=ops_readonly 在文件内、
        // 无 ro_host 键）：只读账号此前被读写分支静默丢弃，账号摘要只出 rw 账号。
        // 口径=有只读凭据即暴露：账号摘要翻转为只读账号，ro_passwd 走既有只读
        // 直通交付通道（credentialMode=READ_ONLY_PREFIX）；rw 制品保留，交付面由
        // 策略闸门按只读标注收敛。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "host", "rm-inter-db.test",
                        "port", "3306",
                        "id", "inter_demo",
                        "rw_user", "ops_ops",
                        "rw_passwd", "synthetic-rw-secret",
                        "ro_user", "ops_readonly",
                        "ro_passwd", "synthetic-readonly-secret",
                        "flink_user", "flink",
                        "flink_passwd", "synthetic-flink-secret"));

        assertEquals("rm-inter-db.test:3306", resolved.getEndpointSummary());
        assertEquals("ops_readonly", resolved.getPrincipalSummary());
        assertEquals("ops_readonly", resolved.getSafeFields().get("roUser"));
        assertEquals("ops_ops", resolved.getSafeFields().get("rwUser"));
        assertEquals("inter_demo", resolved.getSafeFields().get("database"));
        assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertEquals("synthetic-readonly-secret", resolved.reveal("ro_passwd"));
        assertTrue(resolved.copy("READ_ONLY_PROPERTIES").contains("ro_user=ops_readonly"));
        assertTrue(resolved.supportsReveal("password"));
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-readonly-secret", "synthetic-rw-secret",
                "synthetic-flink-secret");
    }

    @Test
    void readOnlyUserWithoutUsablePasswordKeepsReadWriteDeliveryUntouched() {
        // 只读账号名在、密码缺/ENC——账号是标识符照旧展示（roUser），但
        // principal/credentialMode/交付面不翻转：不放宽（ro 密码不可交付，
        // 与 ro_host 形态下 ENC 只读凭据的诚实状态一致）也不收窄（rw 通道原样）。
        List<Map<String, String>> variants = Arrays.asList(
                values("host", "pg.test", "port", "5432",
                        "rw_user", "synthetic-write-user",
                        "rw_passwd", "synthetic-write-secret",
                        "ro_user", "synthetic-readonly-user"),
                values("host", "pg.test", "port", "5432",
                        "rw_user", "synthetic-write-user",
                        "rw_passwd", "synthetic-write-secret",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", ""),
                values("host", "pg.test", "port", "5432",
                        "rw_user", "synthetic-write-user",
                        "rw_passwd", "synthetic-write-secret",
                        "ro_user", "synthetic-readonly-user",
                        "ro_passwd", "ENC(readonly-cipher)"));

        assertAll(variants.stream().map(config -> (Executable) () -> {
            ResolvedInfrastructureConnection resolved =
                    new DatabaseConnectionParser(classifier).parse(source("MYSQL"), config);
            assertEquals("synthetic-write-user", resolved.getPrincipalSummary());
            assertEquals("READ_WRITE_PREFIX", resolved.getSafeFields().get("credentialMode"));
            assertEquals("synthetic-readonly-user", resolved.getSafeFields().get("roUser"));
            assertEquals("synthetic-write-secret", resolved.reveal("password"));
            assertFalse(resolved.supportsReveal("ro_passwd"));
        }));
    }

    @Test
    void hollowReadOnlyKeysDoNotExposeOrFlipReadWriteConnection() {
        // ro_ 键空壳（qa mysql_primary_conn 形态，2.0.88 rwUser 回落分支）：
        // safeFields 恒 [host, database, rwUser, credentialMode]，零只读暴露零翻转。
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "host", "mysql.test",
                        "port", "3306",
                        "rw_user", "app_rw_user",
                        "rw_passwd", "synthetic-rw-secret",
                        "ro_user", "",
                        "ro_passwd", ""));

        assertEquals("app_rw_user", resolved.getPrincipalSummary());
        assertEquals("READ_WRITE_PREFIX", resolved.getSafeFields().get("credentialMode"));
        assertFalse(resolved.getSafeFields().containsKey("roUser"));
        assertFalse(resolved.supportsReveal("ro_passwd"));
    }

    @Test
    void partialOrInvalidExactReadOnlyDatabaseFieldsFailClosed() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        List<Map<String, String>> invalid = Arrays.asList(
                values("ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test", "ro_user", "synthetic-user"),
                values("ro_host", "jdbc:mysql://readonly-db.test:3306/demo",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "mysql://readonly-db.test:3306",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-a.test:3306,readonly-b.test:3306",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-a.test:3306;readonly-b.test:3306",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:0",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:not-a-port",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:65536",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "synthetic-user@readonly-db.test:3306",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:3306/demo",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:3306?ssl=true",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:3306#fragment",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "[2001:db8::1",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "2001:db8::1",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "[not-ipv6]",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:3306\n",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"),
                values("ro_host", "readonly-db.test:3306\t",
                        "ro_user", "synthetic-user", "ro_passwd", "synthetic-secret"));

        assertAll(invalid.stream()
                .map(config -> (Executable) () -> assertSafeFailure(
                        "数据库只读连接配置格式不正确",
                        new String[]{"synthetic-secret"},
                        () -> parser.parse(source("MYSQL"), config)))
                .collect(Collectors.toList()));
    }

    @Test
    void exactReadOnlyDatabaseHostSupportsProductDefaultsAndStrictSingleNodes() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        Map<String, String> expected = values(
                "MYSQL", "readonly-db.test:3306",
                "POLARDB_MYSQL", "10.20.30.40:3306",
                "POSTGRESQL", "[2001:db8::1]:5432",
                "POLARDB_POSTGRESQL", "readonly-pg.test:6432");

        expected.forEach((productType, endpoint) -> {
            String host = endpoint.replace(":3306", "").replace(":5432", "");
            ResolvedInfrastructureConnection resolved = parser.parse(source(productType), values(
                    "ro_host", host,
                    "ro_user", "synthetic-user",
                    "ro_passwd", "synthetic-secret"));

            assertEquals(endpoint, resolved.getSafeFields().get("roHost"));
        });
    }

    @Test
    void nonExactReadOnlyAliasesDoNotActivateReadOnlyMode() {
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "url", "jdbc:mysql://mysql.test:3306/demo",
                        "username", "synthetic-standard-user",
                        "password", "synthetic-standard-secret",
                        "readonly_host", "decoy.test:3306",
                        "read_user", "decoy-user",
                        "write_password", "decoy-secret"));

        assertEquals("jdbc:mysql://mysql.test:3306/demo", resolved.getSafeFields().get("url"));
        assertFalse(resolved.getSafeFields().containsKey("credentialMode"));
        assertEquals("synthetic-standard-secret", resolved.reveal("password"));
    }

    @Test
    void databaseSafeEndpointsAreBuiltOnlyFromPositiveUrlComponents() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        for (String url : Arrays.asList(
                "jdbc:mysql://db.test:3306/demo?useSSL=true#password=LEAK_MARKER",
                "jdbc:mysql://db.test:3306/demo?pass%77ord=LEAK_MARKER&useSSL=true")) {
            ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values("url", url));

            assertEquals("jdbc:mysql://db.test:3306/demo", resolved.getEndpointSummary());
            assertEquals("jdbc:mysql://db.test:3306/demo", resolved.getSafeFields().get("url"));
            assertEquals("jdbc:mysql://db.test:3306/demo", resolved.copy("CONNECTION_URL"));
            assertSecretFree(resolved, resolved.toMaskedView(), "LEAK_MARKER", url);
        }
    }

    @Test
    void redisParserUsesOnlyAllowlistedKeys() {
        ResolvedInfrastructureConnection resolved = new RedisConnectionParser(classifier).parse(
                source("REDIS"), values(
                        "spring.redis.host", "redis.test",
                        "spring.redis.port", "6380",
                        "spring.redis.database", "4",
                        "spring.redis.username", "synthetic-redis-user",
                        "spring.redis.password", "synthetic-redis-secret",
                        "spring.redis.ssl", "true",
                        "not.allowed", "synthetic-ignored-secret"));

        assertEquals("rediss://redis.test:6380/4", resolved.getEndpointSummary());
        assertEquals("synthetic-redis-user", resolved.getPrincipalSummary());
        assertEquals("synthetic-redis-secret", resolved.reveal("password"));
        assertEquals("synthetic-redis-secret", resolved.copy("PASSWORD"));
        assertTrue(resolved.copy("CONNECTION_URL").startsWith("rediss://synthetic-redis-user:"));
        assertFalse(resolved.getSafeFields().containsKey("not.allowed"));
        assertSecretFree(resolved, resolved.toMaskedView(),
                "synthetic-redis-secret", "synthetic-ignored-secret");
    }

    @Test
    void elasticsearchParserSupportsLegacyHostPortUserAndPasswdFields() {
        ResolvedInfrastructureConnection resolved = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values(
                        "host", "legacy-es.test",
                        "port", "9201",
                        "user", "synthetic-legacy-user",
                        "passwd", "synthetic-legacy-secret",
                        "clustername", "synthetic-cluster"));

        assertEquals("http://legacy-es.test:9201", resolved.getEndpointSummary());
        assertEquals("synthetic-legacy-user", resolved.getPrincipalSummary());
        assertEquals("synthetic-legacy-secret", resolved.reveal("password"));
        assertEquals("synthetic-legacy-secret", resolved.copy("PASSWORD"));
        assertFalse(resolved.getSafeFields().containsKey("clustername"));
        assertSecretFree(resolved, resolved.toMaskedView(), "synthetic-legacy-secret");
    }

    @Test
    void elasticsearchKafkaAndRocketMqParsersUseOnlyTheirAllowlists() {
        ResolvedInfrastructureConnection elasticsearch = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values(
                        "nodes", "es-a.test:9200,es-b.test:9200",
                        "scheme", "https",
                        "username", "synthetic-es-user",
                        "password", "synthetic-es-secret",
                        "apikey", "synthetic-api-key",
                        "ignored", "synthetic-ignored-secret"));
        assertEquals("https://es-a.test:9200,https://es-b.test:9200", elasticsearch.getEndpointSummary());
        assertEquals("synthetic-api-key", elasticsearch.reveal("apiKey"));
        assertEquals("synthetic-api-key", elasticsearch.copy("API_KEY"));
        assertEquals("synthetic-es-secret", elasticsearch.copy("PASSWORD"));
        assertFalse(elasticsearch.getSafeFields().containsKey("ignored"));
        assertSecretFree(elasticsearch, elasticsearch.toMaskedView(),
                "synthetic-es-secret", "synthetic-api-key", "synthetic-ignored-secret");

        String rawJaas = "org.example.synthetic.LoginModule required other.password=\"synthetic-jaas-decoy\" "
                + "username=\"synthetic-kafka-user\" "
                + "password=\"synthetic-kafka-secret\";";
        ResolvedInfrastructureConnection kafka = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values(
                        "bootstrap.servers", "kafka-a.test:9092,kafka-b.test:9092",
                        "security.protocol", "SASL_SSL",
                        "sasl.mechanism", "PLAIN",
                        "sasl.jaas.config", rawJaas,
                        "ignored", "synthetic-ignored-secret"));
        assertEquals("synthetic-kafka-user", kafka.getPrincipalSummary());
        assertEquals("synthetic-kafka-secret", kafka.reveal("password"));
        assertEquals("synthetic-kafka-secret", kafka.copy("SASL_PASSWORD"));
        assertFalse(kafka.getSafeFields().containsKey("sasl.jaas.config"));
        assertFalse(kafka.copy("SASL_PASSWORD").contains("synthetic-jaas-decoy"));
        assertFalse(kafka.copy("CLIENT_PROPERTIES").contains(rawJaas));
        assertFalse(kafka.toString().contains(rawJaas));
        assertSecretFree(kafka, kafka.toMaskedView(),
                "synthetic-kafka-secret", "synthetic-ignored-secret");

        ResolvedInfrastructureConnection rocket = new RocketMqConnectionParser(classifier).parse(
                source("ROCKETMQ"), values(
                        "namesrvaddr", "rocket-a.test:9876;rocket-b.test:9876",
                        "namespace", "synthetic-namespace",
                        "accesskey", "synthetic-access-key",
                        "secretkey", "synthetic-rocket-secret",
                        "token", "synthetic-rocket-token",
                        "ignored", "synthetic-ignored-secret"));
        assertEquals("synthetic-access-key", rocket.getPrincipalSummary());
        assertEquals("synthetic-rocket-secret", rocket.reveal("secretKey"));
        assertEquals("synthetic-rocket-token", rocket.reveal("token"));
        assertEquals("synthetic-rocket-secret", rocket.copy("SECRET_KEY"));
        assertFalse(rocket.getSafeFields().containsKey("ignored"));
        assertSecretFree(rocket, rocket.toMaskedView(),
                "synthetic-rocket-secret", "synthetic-rocket-token", "synthetic-ignored-secret");
    }

    @Test
    void kafkaJaasIgnoresCredentialLikeTextInsideOtherQuotedOptions() {
        String jaas = "org.example.LoginModule required "
                + "other=\"prefix username=LEAK_MARKER suffix\" "
                + "username=\"real-user\" password=\"real-secret\";";
        ResolvedInfrastructureConnection resolved = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values(
                        "bootstrap.servers", "kafka.test:9092",
                        "sasl.jaas.config", jaas));

        assertEquals("real-user", resolved.getPrincipalSummary());
        assertEquals("real-secret", resolved.reveal("password"));
        assertSecretFree(resolved, resolved.toMaskedView(), "LEAK_MARKER", jaas);
    }

    @Test
    void kafkaJaasParsesEscapesWhitespaceAndNewlines() {
        String jaas = "org.example.LoginModule required\n"
                + "username = \"real\\\"user\"\n"
                + "password = \"real\\\\secret\" ;";
        ResolvedInfrastructureConnection resolved = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values(
                        "bootstrap.servers", "kafka.test:9092",
                        "sasl.jaas.config", jaas));

        assertEquals("real\"user", resolved.getPrincipalSummary());
        assertEquals("real\\secret", resolved.reveal("password"));
        assertFalse(resolved.copy("CLIENT_PROPERTIES").contains(jaas));
        assertSecretFree(resolved, resolved.toMaskedView(), "real\\secret", jaas);
    }

    @Test
    void kafkaJaasRejectsDuplicateCredentialOptionsSafely() {
        for (String jaas : Arrays.asList(
                "org.example.LoginModule required username=\"first\" username=\"LEAK_MARKER\" "
                        + "password=\"real-secret\";",
                "org.example.LoginModule required username=\"real-user\" password=\"first\" "
                        + "password=\"LEAK_MARKER\";")) {
            assertSafeFailure("Kafka JAAS配置格式不正确", new String[]{"LEAK_MARKER", jaas},
                    () -> new KafkaConnectionParser(classifier).parse(
                            source("KAFKA"), values(
                                    "bootstrap.servers", "kafka.test:9092",
                                    "sasl.jaas.config", jaas)));
        }
    }

    @Test
    void kafkaJaasRejectsMultipleLoginModulesSafely() {
        String jaas = "org.example.First required username=\"first-user\" password=\"first-secret\"; "
                + "org.example.Second required username=\"LEAK_MARKER\" password=\"other-secret\";";
        assertSafeFailure("Kafka JAAS配置格式不正确", new String[]{"LEAK_MARKER", jaas},
                () -> new KafkaConnectionParser(classifier).parse(
                        source("KAFKA"), values(
                                "bootstrap.servers", "kafka.test:9092",
                                "sasl.jaas.config", jaas)));
    }

    @Test
    void kafkaJaasRejectsMalformedQuotesSafely() {
        String jaas = "org.example.LoginModule required username=\"LEAK_MARKER password=\"secret\";";
        assertSafeFailure("Kafka JAAS配置格式不正确", new String[]{"LEAK_MARKER", jaas},
                () -> new KafkaConnectionParser(classifier).parse(
                        source("KAFKA"), values(
                                "bootstrap.servers", "kafka.test:9092",
                                "sasl.jaas.config", jaas)));
    }

    @Test
    void kafkaJaasRejectsEmptyAndBlankCredentialsConsistently() {
        List<String> invalidJaas = Arrays.asList(
                "org.example.LoginModule required username=\"\" password=\"real-secret\";",
                "org.example.LoginModule required username='' password='real-secret';",
                "org.example.LoginModule required username=\"   \" password=\"real-secret\";",
                "org.example.LoginModule required username=\"real-user\" password=\"\";",
                "org.example.LoginModule required username='real-user' password='';",
                "org.example.LoginModule required username=\"real-user\" password=\" \t \";");
        assertAll(invalidJaas.stream()
                .map(jaas -> (Executable) () -> assertSafeFailure(
                        "Kafka JAAS配置格式不正确", new String[]{"real-secret", jaas},
                        () -> new KafkaConnectionParser(classifier).parse(
                                source("KAFKA"), values(
                                        "bootstrap.servers", "kafka.test:9092",
                                        "sasl.jaas.config", jaas))))
                .collect(Collectors.toList()));
    }

    @Test
    void kafkaJaasRejectsControlCharactersInsideQuotedValues() {
        List<String> invalidJaas = Arrays.asList(
                "org.example.LoginModule required username=\"LEAK_MARKER\ruser\" password=\"secret\";",
                "org.example.LoginModule required username=\"LEAK_MARKER\nuser\" password=\"secret\";",
                "org.example.LoginModule required username=\"LEAK_MARKER\tuser\" password=\"secret\";");
        assertAll(invalidJaas.stream()
                .map(jaas -> (Executable) () -> assertSafeFailure(
                        "Kafka JAAS配置格式不正确", new String[]{"LEAK_MARKER", jaas},
                        () -> new KafkaConnectionParser(classifier).parse(
                                source("KAFKA"), values(
                                        "bootstrap.servers", "kafka.test:9092",
                                        "sasl.jaas.config", jaas))))
                .collect(Collectors.toList()));
    }

    @Test
    void kafkaJaasEnforcesExactLengthBoundary() {
        String accepted = jaasAtLength(16_384);
        ResolvedInfrastructureConnection resolved = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values(
                        "bootstrap.servers", "kafka.test:9092",
                        "sasl.jaas.config", accepted));
        assertEquals("boundary-user", resolved.getPrincipalSummary());
        assertEquals("boundary-secret", resolved.reveal("password"));

        String rejected = jaasAtLength(16_385);
        assertSafeFailure("Kafka JAAS配置格式不正确", new String[]{"boundary-secret", rejected},
                () -> new KafkaConnectionParser(classifier).parse(
                        source("KAFKA"), values(
                                "bootstrap.servers", "kafka.test:9092",
                                "sasl.jaas.config", rejected)));
    }

    @Test
    void kafkaRejectsInvalidBootstrapServerGrammarSafely() {
        List<String> invalidEndpoints = Arrays.asList(
                null,
                "",
                "https://kafka.test:9092",
                "user:LEAK_MARKER@kafka.test:9092",
                "kafka.test",
                "kafka.test:0",
                "kafka.test:65536",
                "kafka.test:999999999999",
                "kafka.test:not-a-port",
                "kafka.test:90\n92",
                "kafka.test:9092,,other.test:9092",
                ",kafka.test:9092",
                "kafka.test:9092,",
                "kafka.test:9092/path",
                "kafka.test:9092?password=LEAK_MARKER",
                "kafka.test:9092#password=LEAK_MARKER");
        List<Executable> checks = invalidEndpoints.stream()
                .map(endpoint -> (Executable) () -> assertSafeFailure(
                        "Kafka连接地址格式不正确", "LEAK_MARKER",
                        () -> new KafkaConnectionParser(classifier).parse(
                                source("KAFKA"), values("bootstrap.servers", endpoint))))
                .collect(Collectors.toList());

        assertAll(checks);
    }

    @Test
    void rocketMqRejectsInvalidNameServerGrammarSafely() {
        // 二百九十七批：http:// URL endpoint 是 MSE nameserver 合法形态（allowUrl），
        // 从 invalid 样本移除——合法路径由 parser 包 AnonymousAndUrlEndpoint 锁定
        List<String> invalidEndpoints = Arrays.asList(
                null,
                "",
                "user:LEAK_MARKER@rocket.test:9876",
                "rocket.test",
                "rocket.test:0",
                "rocket.test:65536",
                "rocket.test:999999999999",
                "rocket.test:not-a-port",
                "rocket.test:98\r76",
                "rocket.test:9876;;other.test:9876",
                ";rocket.test:9876",
                "rocket.test:9876;",
                "rocket.test:9876/path",
                "rocket.test:9876?secret=LEAK_MARKER",
                "rocket.test:9876#secret=LEAK_MARKER");
        List<Executable> checks = invalidEndpoints.stream()
                .map(endpoint -> (Executable) () -> assertSafeFailure(
                        "RocketMQ连接地址格式不正确", "LEAK_MARKER",
                        () -> new RocketMqConnectionParser(classifier).parse(
                                source("ROCKETMQ"), values("namesrvaddr", endpoint))))
                .collect(Collectors.toList());

        assertAll(checks);
    }

    @Test
    void kafkaAndRocketMqNormalizeValidHostIpv4AndBracketedIpv6Lists() throws Exception {
        String kafkaNodes = "Kafka-A.TEST:9092,192.0.2.10:9093,[2001:DB8::1]:9094";
        ResolvedInfrastructureConnection kafka = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values("bootstrap.servers", kafkaNodes));
        String normalizedKafka = "kafka-a.test:9092,192.0.2.10:9093,[2001:db8::1]:9094";
        assertEquals(normalizedKafka, kafka.getEndpointSummary());
        assertEquals(normalizedKafka, kafka.getSafeFields().get("bootstrap.servers"));
        assertEquals(normalizedKafka,
                loadProperties(kafka.copy("CLIENT_PROPERTIES")).getProperty("bootstrap.servers"));

        String rocketNodes = "Rocket-A.TEST:9876;192.0.2.20:9877;[2001:DB8::2]:9878";
        ResolvedInfrastructureConnection rocket = new RocketMqConnectionParser(classifier).parse(
                source("ROCKETMQ"), values("namesrvaddr", rocketNodes));
        String normalizedRocket = "rocket-a.test:9876;192.0.2.20:9877;[2001:db8::2]:9878";
        assertEquals(normalizedRocket, rocket.getEndpointSummary());
        assertEquals(normalizedRocket, rocket.getSafeFields().get("namesrvaddr"));
        assertEquals(normalizedRocket,
                loadProperties(rocket.copy("CLIENT_PROPERTIES")).getProperty("namesrvAddr"));
    }

    @Test
    void elasticsearchAndRocketMqExposeOnlyFixedConnectionPropertyCopies() {
        ResolvedInfrastructureConnection elasticsearch = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values(
                        "uris", "https://es-a.test:9200,https://es-b.test:9200",
                        "username", "synthetic-es-user",
                        "password", "synthetic-es-secret",
                        "apikey", "synthetic-api-key",
                        "ignored.template", "${synthetic-user-template}"));
        String elasticsearchProperties = elasticsearch.copy("CONNECTION_PROPERTIES");
        assertEquals("uris=https\\://es-a.test\\:9200,https\\://es-b.test\\:9200\n"
                        + "username=synthetic-es-user\n"
                        + "password=synthetic-es-secret\n"
                        + "apiKey=synthetic-api-key",
                elasticsearchProperties);
        assertFalse(elasticsearchProperties.contains("ignored.template"));
        assertFalse(elasticsearchProperties.contains("synthetic-user-template"));
        assertFalse(elasticsearchProperties.contains("${"));
        assertSecretFree(elasticsearch, elasticsearch.toMaskedView(),
                "synthetic-es-secret", "synthetic-api-key", "synthetic-user-template");

        ResolvedInfrastructureConnection rocket = new RocketMqConnectionParser(classifier).parse(
                source("ROCKETMQ"), values(
                        "namesrvaddr", "rocket-a.test:9876;rocket-b.test:9876",
                        "namespace", "synthetic-namespace",
                        "accesskey", "synthetic-access-key",
                        "secretkey", "synthetic-rocket-secret",
                        "token", "synthetic-rocket-token",
                        "ignored.template", "${synthetic-user-template}"));
        String rocketProperties = rocket.copy("CLIENT_PROPERTIES");
        assertEquals("namesrvAddr=rocket-a.test\\:9876;rocket-b.test\\:9876\n"
                        + "namespace=synthetic-namespace\n"
                        + "accessKey=synthetic-access-key\n"
                        + "secretKey=synthetic-rocket-secret\n"
                        + "token=synthetic-rocket-token",
                rocketProperties);
        assertFalse(rocketProperties.contains("ignored.template"));
        assertFalse(rocketProperties.contains("synthetic-user-template"));
        assertFalse(rocketProperties.contains("${"));
        assertSecretFree(rocket, rocket.toMaskedView(),
                "synthetic-rocket-secret", "synthetic-rocket-token", "synthetic-user-template");
    }

    @Test
    void multilineCopyPayloadsRoundTripAsExactlyTheFixedProperties() throws Exception {
        String databasePassword = "db\\password\ninjected=value\t!";
        ResolvedInfrastructureConnection database = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "url", "jdbc:mysql://db.test:3306/demo",
                        "username", " leading:user#",
                        "password", databasePassword));
        Properties databaseProperties = loadProperties(database.copy("USERNAME_PASSWORD"));
        assertEquals(2, databaseProperties.size());
        assertEquals(" leading:user#", databaseProperties.getProperty("username"));
        assertEquals(databasePassword, databaseProperties.getProperty("password"));
        assertEquals(databasePassword, database.copy("PASSWORD"));

        String esPassword = "es\\password\nextra=entry";
        String apiKey = "api:key#!\tvalue";
        ResolvedInfrastructureConnection elasticsearch = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values(
                        "uris", "https://es.test:9200/base",
                        "username", " es:user",
                        "password", esPassword,
                        "apikey", apiKey));
        Properties esProperties = loadProperties(elasticsearch.copy("CONNECTION_PROPERTIES"));
        assertEquals(4, esProperties.size());
        assertEquals("https://es.test:9200/base", esProperties.getProperty("uris"));
        assertEquals(" es:user", esProperties.getProperty("username"));
        assertEquals(esPassword, esProperties.getProperty("password"));
        assertEquals(apiKey, esProperties.getProperty("apiKey"));
        assertEquals(esPassword, elasticsearch.copy("PASSWORD"));
        assertEquals(apiKey, elasticsearch.copy("API_KEY"));

        String kafkaPassword = "kafka\\password\nextra=entry";
        ResolvedInfrastructureConnection kafka = new KafkaConnectionParser(classifier).parse(
                source("KAFKA"), values(
                        "bootstrap.servers", "kafka.test:9092",
                        "security.protocol", "SASL_SSL",
                        "sasl.mechanism", "SCRAM-SHA-256",
                        "username", " kafka:user",
                        "password", kafkaPassword));
        Properties kafkaProperties = loadProperties(kafka.copy("CLIENT_PROPERTIES"));
        assertEquals(5, kafkaProperties.size());
        assertEquals("kafka.test:9092", kafkaProperties.getProperty("bootstrap.servers"));
        assertEquals("SASL_SSL", kafkaProperties.getProperty("security.protocol"));
        assertEquals("SCRAM-SHA-256", kafkaProperties.getProperty("sasl.mechanism"));
        assertEquals(" kafka:user", kafkaProperties.getProperty("username"));
        assertEquals(kafkaPassword, kafkaProperties.getProperty("password"));
        assertEquals(kafkaPassword, kafka.copy("SASL_PASSWORD"));

        String rocketSecret = "rocket\\secret\nextra=entry";
        String rocketToken = "token:value#!\tpart";
        ResolvedInfrastructureConnection rocket = new RocketMqConnectionParser(classifier).parse(
                source("ROCKETMQ"), values(
                        "namesrvaddr", "rocket.test:9876",
                        "namespace", " namespace:value",
                        "accesskey", "access#key",
                        "secretkey", rocketSecret,
                        "token", rocketToken));
        Properties rocketProperties = loadProperties(rocket.copy("CLIENT_PROPERTIES"));
        assertEquals(5, rocketProperties.size());
        assertEquals("rocket.test:9876", rocketProperties.getProperty("namesrvAddr"));
        assertEquals(" namespace:value", rocketProperties.getProperty("namespace"));
        assertEquals("access#key", rocketProperties.getProperty("accessKey"));
        assertEquals(rocketSecret, rocketProperties.getProperty("secretKey"));
        assertEquals(rocketToken, rocketProperties.getProperty("token"));
        assertEquals(rocketSecret, rocket.copy("SECRET_KEY"));
    }

    @Test
    void safeConnectionMetadataRejectsInvalidSemanticsAndControls() {
        List<Executable> checks = new ArrayList<>();
        for (String protocol : Arrays.asList("UNKNOWN", "SASL_SSL\nLEAK_MARKER")) {
            checks.add(() -> assertSafeFailure("Kafka连接元数据格式不正确", new String[]{"LEAK_MARKER", protocol},
                    () -> new KafkaConnectionParser(classifier).parse(
                            source("KAFKA"), values(
                                    "bootstrap.servers", "kafka.test:9092",
                                    "security.protocol", protocol))));
        }
        for (String mechanism : Arrays.asList(
                repeatCharacter('m', 65), "PLAIN\tLEAK_MARKER")) {
            checks.add(() -> assertSafeFailure("Kafka连接元数据格式不正确", new String[]{"LEAK_MARKER", mechanism},
                    () -> new KafkaConnectionParser(classifier).parse(
                            source("KAFKA"), values(
                                    "bootstrap.servers", "kafka.test:9092",
                                    "sasl.mechanism", mechanism))));
        }
        checks.add(() -> assertSafeFailure("Kafka连接元数据格式不正确", "LEAK_MARKER",
                () -> new KafkaConnectionParser(classifier).parse(
                        source("KAFKA"), values(
                                "bootstrap.servers", "kafka.test:9092",
                                "username", "user\nLEAK_MARKER"))));
        checks.add(() -> assertSafeFailure("数据库连接元数据格式不正确", "LEAK_MARKER",
                () -> new DatabaseConnectionParser(classifier).parse(
                        source("MYSQL"), values(
                                "url", "jdbc:mysql://db.test:3306/demo",
                                "username", "user\rLEAK_MARKER"))));
        for (String namespace : Arrays.asList("namespace\nLEAK_MARKER", repeatCharacter('n', 257))) {
            checks.add(() -> assertSafeFailure("RocketMQ连接元数据格式不正确",
                    new String[]{"LEAK_MARKER", namespace},
                    () -> new RocketMqConnectionParser(classifier).parse(
                            source("ROCKETMQ"), values(
                                    "namesrvaddr", "rocket.test:9876",
                                    "namespace", namespace))));
        }
        for (String accessKey : Arrays.asList("access\tLEAK_MARKER", repeatCharacter('a', 257))) {
            checks.add(() -> assertSafeFailure("RocketMQ连接元数据格式不正确",
                    new String[]{"LEAK_MARKER", accessKey},
                    () -> new RocketMqConnectionParser(classifier).parse(
                            source("ROCKETMQ"), values(
                                    "namesrvaddr", "rocket.test:9876",
                                    "accesskey", accessKey))));
        }
        assertAll(checks);
    }

    @Test
    void authenticatedRedisAndElasticsearchUrlsSplitCredentialsFromSafeEndpoints() {
        ResolvedInfrastructureConnection redis = new RedisConnectionParser(classifier).parse(
                source("REDIS"), values("url",
                        "redis://synthetic-redis-user:synthetic-redis-secret@redis.test:6379/2"));
        assertEquals("redis://redis.test:6379/2", redis.getEndpointSummary());
        assertEquals("synthetic-redis-user", redis.getPrincipalSummary());
        assertEquals("synthetic-redis-secret", redis.reveal("password"));
        assertSecretFree(redis, redis.toMaskedView(), "synthetic-redis-secret");

        ResolvedInfrastructureConnection elasticsearch = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values("uris",
                        "https://synthetic-es-user:synthetic-es-secret@es.test:9200"));
        assertEquals("https://es.test:9200", elasticsearch.getEndpointSummary());
        assertEquals("synthetic-es-user", elasticsearch.getPrincipalSummary());
        assertEquals("synthetic-es-secret", elasticsearch.reveal("password"));
        assertSecretFree(elasticsearch, elasticsearch.toMaskedView(), "synthetic-es-secret");

        ResolvedInfrastructureConnection elasticsearchApiKey =
                new ElasticsearchConnectionParser(classifier).parse(
                        source("ELASTICSEARCH"), values("uris",
                                "https://es.test:9200?api_key=synthetic-query-api-key&pretty=true"));
        assertEquals("https://es.test:9200", elasticsearchApiKey.getEndpointSummary());
        assertEquals("synthetic-query-api-key", elasticsearchApiKey.reveal("apiKey"));
        assertSecretFree(elasticsearchApiKey, elasticsearchApiKey.toMaskedView(),
                "synthetic-query-api-key");
    }

    @Test
    void redisRawUserInfoDecodesComponentsWithoutChangingPlusOrColonBoundaries() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        ResolvedInfrastructureConnection encoded = parser.parse(source("REDIS"), values("url",
                "redis://user%3Aname:p%40ss+word@redis.test:6379/1"));
        assertEquals("user:name", encoded.getPrincipalSummary());
        assertEquals("p@ss+word", encoded.reveal("password"));
        assertEquals("p@ss+word", encoded.copy("PASSWORD"));
        ResolvedInfrastructureConnection roundTrip = parser.parse(
                source("REDIS"), values("url", encoded.copy("CONNECTION_URL")));
        assertEquals("user:name", roundTrip.getPrincipalSummary());
        assertEquals("p@ss+word", roundTrip.reveal("password"));
        assertSecretFree(encoded, encoded.toMaskedView(), "p@ss+word", "user%3Aname:p%40ss+word");

        ResolvedInfrastructureConnection emptyUsername = parser.parse(
                source("REDIS"), values("url", "redis://:empty-user-secret@redis.test:6379/2"));
        assertNull(emptyUsername.getPrincipalSummary());
        assertEquals("empty-user-secret", emptyUsername.reveal("password"));

        ResolvedInfrastructureConnection passwordOnly = parser.parse(
                source("REDIS"), values("url", "redis://only+secret@redis.test:6379/3"));
        assertNull(passwordOnly.getPrincipalSummary());
        assertEquals("only+secret", passwordOnly.reveal("password"));
    }

    @Test
    void redisPortsUseOneTo65535AndDefaultOnlyWhenAbsent() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        assertEquals("redis://redis.test:6379/0", parser.parse(
                source("REDIS"), values("url", "redis://redis.test/0")).getEndpointSummary());
        for (String port : Arrays.asList("1", "65535")) {
            assertEquals("redis://redis.test:" + port + "/0", parser.parse(
                    source("REDIS"), values("url", "redis://redis.test:" + port + "/0"))
                    .getEndpointSummary());
            assertEquals("redis://redis.test:" + port + "/0", parser.parse(
                    source("REDIS"), values("host", "redis.test", "port", port))
                    .getEndpointSummary());
        }

        List<Executable> invalid = new ArrayList<>();
        for (String port : Arrays.asList("0", "65536", "-1", "999999999999")) {
            invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", port,
                    () -> parser.parse(source("REDIS"), values(
                            "url", "redis://redis.test:" + port + "/0"))));
            invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", port,
                    () -> parser.parse(source("REDIS"), values(
                            "host", "redis.test", "port", port))));
        }
        assertAll(invalid);
    }

    @Test
    void redisDatabaseAcceptsOneBoundedDecimalAndRejectsAmbiguousUrlParts() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        for (String database : Arrays.asList("0", "1000000")) {
            assertEquals(database, parser.parse(source("REDIS"), values(
                    "url", "redis://redis.test:6379/" + database)).getSafeFields().get("database"));
            for (String key : Arrays.asList("database", "db", "spring.redis.database")) {
                assertEquals(database, parser.parse(source("REDIS"), values(
                        "host", "redis.test", key, database)).getSafeFields().get("database"));
            }
        }

        List<Executable> invalid = new ArrayList<>();
        for (String database : Arrays.asList(
                "-1", "+1", "one", "1/2", "1%2F2", "1000001", "999999999999")) {
            invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", database,
                    () -> parser.parse(source("REDIS"), values(
                            "host", "redis.test", "database", database))));
            invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", database,
                    () -> parser.parse(source("REDIS"), values(
                            "url", "redis://redis.test:6379/" + database))));
        }
        invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", "LEAK_MARKER",
                () -> parser.parse(source("REDIS"), values(
                        "url", "redis://redis.test:6379/0?password=LEAK_MARKER"))));
        invalid.add(() -> assertSafeFailure("Redis连接地址格式不正确", "LEAK_MARKER",
                () -> parser.parse(source("REDIS"), values(
                        "url", "redis://redis.test:6379/0#password=LEAK_MARKER"))));
        assertAll(invalid);
    }

    @Test
    void elasticsearchRawUserInfoDecodesComponentsAcrossMultipleNodes() throws Exception {
        ElasticsearchConnectionParser parser = new ElasticsearchConnectionParser(classifier);
        String nodes = "https://es-a.test:9200/base,"
                + "https://user%3Aname:p%40ss+word@es-b.test:9201/other";
        ResolvedInfrastructureConnection encoded = parser.parse(
                source("ELASTICSEARCH"), values("uris", nodes));
        assertEquals("user:name", encoded.getPrincipalSummary());
        assertEquals("p@ss+word", encoded.reveal("password"));
        assertEquals("p@ss+word", encoded.copy("PASSWORD"));
        Properties properties = loadProperties(encoded.copy("CONNECTION_PROPERTIES"));
        assertEquals("user:name", properties.getProperty("username"));
        assertEquals("p@ss+word", properties.getProperty("password"));
        assertSecretFree(encoded, encoded.toMaskedView(), "p@ss+word", "user%3Aname:p%40ss+word");

        ResolvedInfrastructureConnection emptyUsername = parser.parse(
                source("ELASTICSEARCH"), values("uris", "https://:empty-user-secret@es.test:9200"));
        assertNull(emptyUsername.getPrincipalSummary());
        assertEquals("empty-user-secret", emptyUsername.reveal("password"));

        ResolvedInfrastructureConnection passwordOnly = parser.parse(
                source("ELASTICSEARCH"), values("uris", "https://only+secret@es.test:9200"));
        assertNull(passwordOnly.getPrincipalSummary());
        assertEquals("only+secret", passwordOnly.reveal("password"));
    }

    @Test
    void redisAndElasticsearchRejectMalformedUserInfoPercentEncodingSafely() {
        assertAll(
                () -> assertSafeFailure("Redis连接地址格式不正确", "LEAK_MARKER",
                        () -> new RedisConnectionParser(classifier).parse(
                                source("REDIS"), values("url",
                                        "redis://user%ZZ:LEAK_MARKER@redis.test:6379/0"))),
                () -> assertSafeFailure("Elasticsearch连接地址格式不正确", "LEAK_MARKER",
                        () -> new ElasticsearchConnectionParser(classifier).parse(
                                source("ELASTICSEARCH"), values("uris",
                                        "https://user%ZZ:LEAK_MARKER@es.test:9200"))));
    }

    @Test
    void redisAndElasticsearchRejectMalformedUtf8PercentBytesSafely() {
        List<String> invalidUserInfo = Arrays.asList(
                "user:%C3%28",
                "user:%C3",
                "user:%C0%AF");
        List<Executable> checks = new ArrayList<>();
        for (String userInfo : invalidUserInfo) {
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", userInfo,
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values("url",
                                    "redis://" + userInfo + "@redis.test:6379/0"))));
            checks.add(() -> assertSafeFailure("Elasticsearch连接地址格式不正确", userInfo,
                    () -> new ElasticsearchConnectionParser(classifier).parse(
                            source("ELASTICSEARCH"), values("uris",
                                    "https://" + userInfo + "@es.test:9200"))));
        }
        assertAll(checks);
    }

    @Test
    void safePrincipalsRejectControlsUnpairedSurrogatesAndExcessiveLength() {
        List<Executable> checks = new ArrayList<>();
        for (String encodedControl : Arrays.asList("%00", "%0A", "%0D")) {
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", encodedControl,
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values("url",
                                    "redis://user" + encodedControl + ":secret@redis.test:6379/0"))));
            checks.add(() -> assertSafeFailure("Elasticsearch连接地址格式不正确", encodedControl,
                    () -> new ElasticsearchConnectionParser(classifier).parse(
                            source("ELASTICSEARCH"), values("uris",
                                    "https://es.test:9200?username=user" + encodedControl))));
        }
        checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", "LEAK_MARKER",
                () -> new RedisConnectionParser(classifier).parse(
                        source("REDIS"), values(
                                "host", "redis.test",
                                "username", "bad\uD800principal"))));
        checks.add(() -> assertSafeFailure("Elasticsearch连接地址格式不正确", "LEAK_MARKER",
                () -> new ElasticsearchConnectionParser(classifier).parse(
                        source("ELASTICSEARCH"), values(
                                "uris", "https://es.test:9200",
                                "username", repeatCharacter('u', 257)))));
        assertAll(checks);

        ResolvedInfrastructureConnection accepted = new RedisConnectionParser(classifier).parse(
                source("REDIS"), values(
                        "host", "redis.test",
                        "username", repeatCharacter('u', 256)));
        assertEquals(256, accepted.getPrincipalSummary().length());
    }

    @Test
    void rfc3986UserInfoAcceptsValidUnicodeReservedCharactersAndPreservesStandaloneSecret() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        ResolvedInfrastructureConnection unicode = parser.parse(source("REDIS"), values("url",
                "redis://%E7%94%A8%E6%88%B7%3Aname:%E5%AF%86%E7%A0%81%40value+plus@redis.test:6379/0"));
        assertEquals("用户:name", unicode.getPrincipalSummary());
        assertEquals("密码@value+plus", unicode.reveal("password"));

        String standalone = "standalone+\nsecret";
        ResolvedInfrastructureConnection explicit = parser.parse(source("REDIS"), values(
                "host", "redis.test",
                "password", standalone));
        assertEquals(standalone, explicit.reveal("password"));
        assertEquals(standalone, explicit.copy("PASSWORD"));
    }

    @Test
    void redisAndElasticsearchRejectRawUnpairedSurrogatesInUserInfo() {
        List<Executable> checks = new ArrayList<>();
        for (String invalidSurrogate : Arrays.asList(
                String.valueOf((char) 0xD800),
                String.valueOf((char) 0xDC00))) {
            String invalidUsername = "bad" + invalidSurrogate + "principal";
            String invalidPassword = "bad" + invalidSurrogate + "secret";
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", "bad",
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values("url",
                                    "redis://" + invalidUsername + ":secret@redis.test:6379/0"))));
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", "bad",
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values("url",
                                    "redis://user:" + invalidPassword + "@redis.test:6379/0"))));
            checks.add(() -> assertSafeFailure("Elasticsearch连接地址格式不正确", "bad",
                    () -> new ElasticsearchConnectionParser(classifier).parse(
                            source("ELASTICSEARCH"), values("uris",
                                    "https://" + invalidUsername + ":secret@es.test:9200"))));
            checks.add(() -> assertSafeFailure("Elasticsearch连接地址格式不正确", "bad",
                    () -> new ElasticsearchConnectionParser(classifier).parse(
                            source("ELASTICSEARCH"), values("uris",
                                    "https://user:" + invalidPassword + "@es.test:9200"))));
        }
        assertAll(checks);
    }

    @Test
    void redisAuthenticatedCopyRejectsUnpairedSurrogatesBeforeEncoding() {
        List<Executable> checks = new ArrayList<>();
        for (String invalidSurrogate : Arrays.asList(
                String.valueOf((char) 0xD800),
                String.valueOf((char) 0xDC00))) {
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", "bad",
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values(
                                    "host", "redis.test",
                                    "username", "bad" + invalidSurrogate + "principal",
                                    "password", "secret"))));
            checks.add(() -> assertSafeFailure("Redis连接地址格式不正确", "bad",
                    () -> new RedisConnectionParser(classifier).parse(
                            source("REDIS"), values(
                                    "host", "redis.test",
                                    "username", "user",
                                    "password", "bad" + invalidSurrogate + "secret"))));
        }
        assertAll(checks);
    }

    @Test
    void validEmojiUserInfoRoundTripsWithoutSemanticChanges() {
        String emoji = new String(Character.toChars(0x1F600));
        String username = "emoji" + emoji + "user";
        String password = "emoji" + emoji + "secret";

        RedisConnectionParser redisParser = new RedisConnectionParser(classifier);
        ResolvedInfrastructureConnection redis = redisParser.parse(source("REDIS"), values(
                "url", "redis://" + username + ":" + password + "@redis.test:6379/0"));
        assertEquals(username, redis.getPrincipalSummary());
        assertEquals(password, redis.reveal("password"));
        assertEquals(password, redis.copy("PASSWORD"));
        ResolvedInfrastructureConnection redisRoundTrip = redisParser.parse(
                source("REDIS"), values("url", redis.copy("CONNECTION_URL")));
        assertEquals(username, redisRoundTrip.getPrincipalSummary());
        assertEquals(password, redisRoundTrip.reveal("password"));

        ResolvedInfrastructureConnection elasticsearch = new ElasticsearchConnectionParser(classifier).parse(
                source("ELASTICSEARCH"), values(
                        "uris", "https://" + username + ":" + password + "@es.test:9200"));
        assertEquals(username, elasticsearch.getPrincipalSummary());
        assertEquals(password, elasticsearch.reveal("password"));
        assertEquals(password, elasticsearch.copy("PASSWORD"));

        ResolvedInfrastructureConnection standalone = redisParser.parse(source("REDIS"), values(
                "host", "redis.test",
                "password", password));
        assertEquals(password, standalone.reveal("password"));
        assertEquals(password, standalone.copy("PASSWORD"));
    }

    @Test
    void elasticsearchSafeEndpointsDropUnknownQueriesFragmentsAndCredentialsFromEveryNode() {
        ElasticsearchConnectionParser parser = new ElasticsearchConnectionParser(classifier);
        String singleUrl = "https://es.test:9200/base?accessKeySecret=LEAK_MARKER#password=LEAK_MARKER";
        ResolvedInfrastructureConnection single = parser.parse(
                source("ELASTICSEARCH"), values("uris", singleUrl));
        assertEquals("https://es.test:9200/base", single.getEndpointSummary());
        assertEquals("https://es.test:9200/base", single.getSafeFields().get("uris"));
        assertSecretFree(single, single.toMaskedView(), "LEAK_MARKER", singleUrl);

        String multipleUrls = "https://synthetic-first-user:synthetic-first-secret@es-a.test:9200/base"
                + "?pretty=true#safe-fragment,"
                + "http://LEAK_MARKER:LEAK_MARKER@es-b.test:9201/other"
                + "?accessKeySecret=LEAK_MARKER#password=LEAK_MARKER";
        ResolvedInfrastructureConnection multiple = parser.parse(
                source("ELASTICSEARCH"), values("uris", multipleUrls));
        assertEquals("https://es-a.test:9200/base,http://es-b.test:9201/other",
                multiple.getEndpointSummary());
        assertEquals("https://es-a.test:9200/base,http://es-b.test:9201/other",
                multiple.getSafeFields().get("uris"));
        assertFalse(multiple.copy("CONNECTION_PROPERTIES").contains("LEAK_MARKER"));
        assertSecretFree(multiple, multiple.toMaskedView(), "LEAK_MARKER", multipleUrls);
    }

    @Test
    void databaseAndElasticsearchRejectInvalidExplicitPortsSafely() {
        assertAll(
                () -> assertSafeFailure("数据库连接地址类型不匹配", "LEAK_MARKER",
                        () -> new DatabaseConnectionParser(classifier).parse(
                                source("MYSQL"), values("url", "jdbc:mysql://db.test:0/demo"))),
                () -> assertSafeFailure("数据库连接地址类型不匹配", "LEAK_MARKER",
                        () -> new DatabaseConnectionParser(classifier).parse(
                                source("MYSQL"), values("url", "jdbc:mysql://db.test:65536/demo"))),
                () -> assertSafeFailure("Elasticsearch连接地址格式不正确", "LEAK_MARKER",
                        () -> new ElasticsearchConnectionParser(classifier).parse(
                                source("ELASTICSEARCH"), values("uris", "https://es.test:0/base"))),
                () -> assertSafeFailure("Elasticsearch连接地址格式不正确", "LEAK_MARKER",
                        () -> new ElasticsearchConnectionParser(classifier).parse(
                                source("ELASTICSEARCH"), values("uris", "https://es.test:65536/base"))));
    }

    @Test
    void elasticsearchRejectsLeadingMiddleAndTrailingEmptyNodesSafely() {
        List<String> invalidNodes = Arrays.asList(
                ",https://es.test:9200",
                "https://es-a.test:9200,,https://es-b.test:9200",
                "https://es.test:9200,",
                "https://es.test:9200,   ");
        assertAll(invalidNodes.stream()
                .map(nodes -> (Executable) () -> assertSafeFailure(
                        "Elasticsearch连接地址格式不正确", nodes,
                        () -> new ElasticsearchConnectionParser(classifier).parse(
                                source("ELASTICSEARCH"), values("uris", nodes))))
                .collect(Collectors.toList()));
    }

    @Test
    void unavailableSecretsCannotBeRevealedOrCopiedAsPlainValues() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        Map<String, SecretState> states = new LinkedHashMap<>();
        states.put(null, SecretState.MISSING);
        states.put("   ", SecretState.MISSING);
        states.put("ENC(synthetic-ciphertext)", SecretState.ENCRYPTED);
        states.put("${SYNTHETIC_DB_PASSWORD}", SecretState.EXTERNAL_REFERENCE);

        states.forEach((secret, expectedState) -> {
            Map<String, String> config = values("url", "jdbc:mysql://mysql.test:3306/demo");
            config.put("password", secret);
            ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), config);
            assertEquals(expectedState, resolved.getState());
            assertEquals("秘密字段不可用",
                    assertThrows(BizException.class, () -> resolved.reveal("password")).getMessage());
            assertEquals("复制格式不受支持",
                    assertThrows(BizException.class, () -> resolved.copy("PASSWORD")).getMessage());
            assertSecretFree(resolved, resolved.toMaskedView(),
                    "synthetic-ciphertext", "SYNTHETIC_DB_PASSWORD");
        });
    }

    @Test
    void revealAndCopyUseExactRegisteredNamesOnly() {
        ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
                source("MYSQL"), values(
                        "url", "jdbc:mysql://mysql.test:3306/demo",
                        "username", "synthetic-db-user",
                        "password", "synthetic-db-secret"));

        assertEquals("秘密字段不可用",
                assertThrows(BizException.class, () -> resolved.reveal("PASSWORD")).getMessage());
        assertEquals("复制格式不受支持",
                assertThrows(BizException.class, () -> resolved.copy("password")).getMessage());
        assertEquals("复制格式不受支持",
                assertThrows(BizException.class, () -> resolved.copy("${template}")).getMessage());
    }

    @Test
    void closeClearsSecretsAndCopiesWhileMaskedViewRemainsDefensiveAndSecretFree() {
        Map<String, String> safeFields = new HashMap<>();
        safeFields.put("endpoint", "db.test:3306");
        Map<String, String> secretFields = new HashMap<>();
        secretFields.put("password", "synthetic-close-secret");
        Map<String, String> copyPayloads = new HashMap<>();
        copyPayloads.put("PASSWORD", "synthetic-close-secret");
        ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                source("MYSQL"), "Synthetic DB", "db.test:3306", "synthetic-db-user",
                SecretState.AVAILABLE, "SUCCESS", null, safeFields, secretFields, copyPayloads);

        safeFields.put("later", "must-not-appear");
        secretFields.put("laterSecret", "must-not-appear");
        copyPayloads.put("LATER", "must-not-appear");
        InfrastructureConnectionVO beforeClose = resolved.toMaskedView();
        assertFalse(beforeClose.getDetailFields().containsKey("later"));
        assertThrows(UnsupportedOperationException.class,
                () -> beforeClose.getDetailFields().put("mutated", "must-not-appear"));
        assertThrows(UnsupportedOperationException.class,
                () -> resolved.getSafeFields().put("mutated", "must-not-appear"));

        resolved.close();

        assertEquals("秘密字段不可用",
                assertThrows(BizException.class, () -> resolved.reveal("password")).getMessage());
        assertEquals("复制格式不受支持",
                assertThrows(BizException.class, () -> resolved.copy("PASSWORD")).getMessage());
        InfrastructureConnectionVO afterClose = resolved.toMaskedView();
        assertEquals(beforeClose, afterClose);
        assertSecretFree(resolved, afterClose, "synthetic-close-secret", "must-not-appear");
    }

    @Test
    void sourceLocatorAndMaskedVoExposeExactlyTheApprovedNonSecretFields() {
        assertEquals(Arrays.asList(
                "connectionId", "connectionSourceKey", "regionId", "instanceId", "instanceName",
                "namespaceId", "namespace", "group", "dataId", "configFormat", "category", "productType"),
                instanceFieldNames(SourceLocator.class));
        assertEquals(Arrays.asList(
                "connectionId", "regionId", "instanceId", "instanceName", "namespace", "group", "dataId",
                "configFormat", "category", "productType", "displayName", "endpointSummary", "principalSummary",
                "secretState", "parseStatus", "warning", "parserType", "observedFieldNames",
                "detailFields", "allowedRevealFields",
                "allowedCopyFormats", "environment", "providerType", "nacosServerAddress",
                "namespaceId", "namespaceName", "architectureType", "accessMode",
                "connectivityStatus", "permissionProofStatus", "platformActionProfile",
                                "credentialHandoffProfile", "reasonCode",
                // 健康派生五字段（Task 5 新增，经审核批准暴露）：全部为状态码、动作码，
                // 以及取自 InfrastructureHealthNarrative 固定文案表的静态字符串。
                // 已核实文案表零插值——不携带端点、凭据、账号或任何连接实例数据。
                "healthState", "healthReasonCode", "healthReasonText",
                "healthNextAction", "healthNextActionLabel",
                "lastVerifiedAt", "latencyMs",
                "verificationOrigin", "verificationReusableUntil",
                "snapshotVersion", "sourceUpdatedAt", "stale", "allowedExportFormats",
                "allowedActions",
                // 归属资源数（Task 11 新增，经审核批准暴露）：一个聚合计数，不是资源清单
                // ——不携带资源名、坐标或任何可定位到具体资源对象的信息。
                // 可见性另由资源域权限（infra:resource-locator:view）在服务层把关：
                // 无该权限者拿到 null 而非数字，故本字段不构成跨权限域的信息泄露。
                // null（不知道）与 0（确实没有）是两件事，见 VO 字段注释。
                "resourceCount"),
                instanceFieldNames(InfrastructureConnectionVO.class));
    }

    @Test
    void infrastructureConnectionVoDefensivelyCopiesBuilderDetailFields() {
        Map<String, String> mutableDetails = new LinkedHashMap<>();
        mutableDetails.put("endpoint", "safe.test:1234");
        List<String> mutableRevealFields = new ArrayList<>(
                Collections.singletonList("ro_passwd"));
        List<String> mutableCopyFormats = new ArrayList<>(
                Collections.singletonList("READ_ONLY_PROPERTIES"));
        InfrastructureConnectionVO view = InfrastructureConnectionVO.builder()
                .connectionId("synthetic-connection")
                .detailFields(mutableDetails)
                .allowedRevealFields(mutableRevealFields)
                .allowedCopyFormats(mutableCopyFormats)
                .build();

        mutableDetails.put("later", "must-not-appear");
        mutableRevealFields.add("password");
        mutableCopyFormats.add("USERNAME_PASSWORD");

        assertAll(
                () -> assertFalse(view.getDetailFields().containsKey("later")),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> view.getDetailFields().put("mutated", "must-not-appear")),
                () -> assertEquals(Collections.singletonList("ro_passwd"),
                        view.getAllowedRevealFields()),
                () -> assertEquals(Collections.singletonList("READ_ONLY_PROPERTIES"),
                        view.getAllowedCopyFormats()),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> view.getAllowedRevealFields().add("password")),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> view.getAllowedCopyFormats().add("USERNAME_PASSWORD")));
    }

    private InfrastructureConnectionParserRegistry registry() {
        return new InfrastructureConnectionParserRegistry(Arrays.asList(
                new DatabaseConnectionParser(classifier),
                new RedisConnectionParser(classifier),
                new ElasticsearchConnectionParser(classifier),
                new KafkaConnectionParser(classifier),
                new RocketMqConnectionParser(classifier),
                new RabbitMqConnectionParser(classifier)));
    }

    private InfrastructureConnectionParser parserFor(String productType) {
        return new InfrastructureConnectionParser() {
            @Override
            public Set<String> productTypes() {
                return Collections.singleton(productType);
            }

            @Override
            public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
                return null;
            }
        };
    }

    private SourceLocator source(String productType) {
        return new SourceLocator(
                "connection-id", "connection-source-key", "cn-test", "mse-test", "Synthetic MSE",
                "uat-id", "uat", "public", "synthetic_conn.properties", "properties", "DATABASE", productType);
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

    private String nestedJson(int depth, String value) {
        StringBuilder document = new StringBuilder();
        for (int level = 1; level < depth; level++) {
            document.append("{\"level").append(level).append("\":");
        }
        document.append("{\"leaf\":\"").append(value).append("\"}");
        for (int level = 1; level < depth; level++) {
            document.append('}');
        }
        return document.toString();
    }

    private String nestedYaml(int depth, String value) {
        StringBuilder document = new StringBuilder();
        for (int level = 1; level < depth; level++) {
            for (int space = 1; space < level; space++) {
                document.append("  ");
            }
            document.append("level").append(level).append(":\n");
        }
        for (int space = 1; space < depth; space++) {
            document.append("  ");
        }
        document.append("leaf: ").append(value).append('\n');
        return document.toString();
    }

    private String jaasAtLength(int length) {
        String prefix = "org.example.LoginModule required padding=\"";
        String suffix = "\" username=\"boundary-user\" password=\"boundary-secret\";";
        StringBuilder jaas = new StringBuilder(length);
        jaas.append(prefix);
        while (jaas.length() + suffix.length() < length) {
            jaas.append('x');
        }
        jaas.append(suffix);
        return jaas.toString();
    }

    private String repeatCharacter(char value, int count) {
        char[] characters = new char[count];
        Arrays.fill(characters, value);
        return new String(characters);
    }

    private Properties loadProperties(String payload) throws Exception {
        Properties properties = new Properties();
        properties.load(new StringReader(payload));
        return properties;
    }

    private List<String> instanceFieldNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .collect(Collectors.toList());
    }

    private void assertSecretFree(ResolvedInfrastructureConnection resolved, InfrastructureConnectionVO view,
                                  String... forbiddenValues) {
        List<String> rendered = new ArrayList<>();
        rendered.add(String.valueOf(resolved.getSafeFields()));
        rendered.add(String.valueOf(resolved));
        rendered.add(String.valueOf(view));
        rendered.add(String.valueOf(view.getDetailFields()));
        for (String forbidden : forbiddenValues) {
            for (String value : rendered) {
                assertFalse(value.contains(forbidden), () -> "secret leaked into masked output: " + forbidden);
            }
        }
    }

    private void assertSafeFailure(String expectedMessage, String forbidden, ThrowingCall call) {
        assertSafeFailure(expectedMessage, new String[]{forbidden}, call);
    }

    private void assertSafeFailure(String expectedMessage, String firstForbidden, String secondForbidden,
                                   ThrowingCall call) {
        assertSafeFailure(expectedMessage, new String[]{firstForbidden, secondForbidden}, call);
    }

    private void assertSafeFailure(String expectedMessage, String[] forbiddenValues, ThrowingCall call) {
        BizException exception = assertThrows(BizException.class, call::run);
        assertEquals(expectedMessage, exception.getMessage());
        for (String forbidden : forbiddenValues) {
            assertFalse(exception.getMessage().contains(forbidden));
        }
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run();
    }
}
