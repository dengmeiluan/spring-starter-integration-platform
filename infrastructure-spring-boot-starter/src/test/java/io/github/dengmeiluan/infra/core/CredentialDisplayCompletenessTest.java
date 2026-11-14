package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 20260921 运维实报根治锁：prd 连接 mysql_inter_conn.properties 里存在只读账号，
 * 连接详情却显示「账号摘要:未提供账号」。根因双层：
 * ①解析器精确键字典过窄——自定义前缀（jdbc.username / rocketmq.access-key /
 *   spring.data.redis.password 等）与 JDBC URL query 内嵌凭据（?user=&password=）漏收；
 * ②交付闸门把生产受限连接的 principalSummary 剥成 null。
 * 根治后契约：账号=标识符，解析如实、交付如实（生产受限也显示）；
 * 密码=秘钥，状态如实（AVAILABLE/EXTERNAL_REFERENCE…），明文仍只走
 * reveal/copy/导出凭据文件的权限门通道；脱敏面与导出面红线不变。
 */
class CredentialDisplayCompletenessTest {

    private final InfrastructureSecretClassifier classifier =
            new InfrastructureSecretClassifier();

    // ---- 解析层：自定义前缀键（Database，实报场景） ----

    @Test
    void databaseParserResolvesCustomPrefixedCredentialPair() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                "jdbc.url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db",
                "jdbc.username", "inter_ro",
                "jdbc.password", "synthetic-jdbc-secret"));

        assertEquals("inter_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("synthetic-jdbc-secret", resolved.reveal("password"));
        assertEquals("inter_ro", resolved.toMaskedView().getPrincipalSummary());
        assertFalse(resolved.copy("CONNECTION_URL").contains("synthetic-jdbc-secret"));
    }

    @Test
    void databaseParserResolvesCredentialsEmbeddedInJdbcUrlQuery() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                "url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db"
                        + "?user=inter_ro&password=synthetic-url-secret&useSSL=true"));

        assertEquals("inter_ro", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("synthetic-url-secret", resolved.reveal("password"));
        // 交付面 URL 仍无凭据（20260920 裁决红线：仅藏秘钥）
        String deliveredUrl = resolved.copy("CONNECTION_URL");
        assertFalse(deliveredUrl.contains("synthetic-url-secret"));
        assertFalse(deliveredUrl.contains("user="));
        assertTrue(deliveredUrl.contains("rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db"));
    }

    @Test
    void databaseParserExactKeysStillBeatHeuristicFallback() {
        DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                "url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db",
                "spring.datasource.username", "spring_user",
                "spring.datasource.password", "synthetic-spring-secret",
                "jdbc.username", "jdbc_user",
                "jdbc.password", "synthetic-jdbc-secret"));

        assertEquals("spring_user", resolved.getPrincipalSummary());
        assertEquals("synthetic-spring-secret", resolved.reveal("password"));
    }

    // ---- 解析层：其余中间件同款缺口 ----

    @Test
    void rocketMqParserResolvesPrefixedAccessKeyPair() {
        RocketMqConnectionParser parser = new RocketMqConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("ROCKETMQ"), values(
                "namesrvaddr", "rmq.example.test:9876",
                "rocketmq.accesskey", "synthetic-ak",
                "rocketmq.secretkey", "synthetic-sk"));

        assertEquals("synthetic-ak", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("synthetic-sk", resolved.reveal("secretKey"));
    }

    @Test
    void redisParserResolvesSpringDataRedisStylePassword() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("REDIS"), values(
                "host", "redis.example.test",
                "port", "6379",
                "database", "0",
                "spring.data.redis.password", "synthetic-redis-secret"));

        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("synthetic-redis-secret", resolved.reveal("password"));
    }

    @Test
    void kafkaParserResolvesSpringBootStyleJaasConfig() {
        KafkaConnectionParser parser = new KafkaConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("KAFKA"), values(
                "bootstrap.servers", "kafka.example.test:9092",
                "spring.kafka.properties.sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required "
                        + "username=\"synthetic-kafka-user\" "
                        + "password=\"synthetic-kafka-secret\";"));

        assertEquals("synthetic-kafka-user", resolved.getPrincipalSummary());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("synthetic-kafka-secret", resolved.reveal("password"));
    }

    // ---- 交付闸门：生产受限连接账号摘要如实交付 ----

    @Test
    void productionMaskedViewDeliversPrincipalSummaryButKeepsCredentialRedLines() {
        ResolvedInfrastructureConnection resolved = connectionWithPrincipal(
                "inter_ro", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities =
                InfrastructureSecretCapabilities.of(
                        Collections.singletonList("password"),
                        Collections.singletonList("USERNAME_PASSWORD"));
        InfrastructureSourceMetadata metadata = metadata("prd", null);
        InfrastructureConnectionCapabilities capabilities = new InfrastructureConnectionCapabilityClassifier()
                .classify(resolved, metadata, secretCapabilities);

        InfrastructureConnectionVO view = resolved.toMaskedView(
                secretCapabilities, metadata, capabilities,
                "snapshot-test", Instant.parse("2026-09-21T00:00:00Z"));

        // 账号=标识符：生产受限也如实显示（运维需要看见只读账号）
        assertEquals("inter_ro", view.getPrincipalSummary());
        // 密码红线不变：受限连接 detailFields/秘钥选择器仍为空
        assertTrue(view.getDetailFields().isEmpty());
        assertTrue(view.getAllowedRevealFields().isEmpty());
        assertTrue(view.getAllowedCopyFormats().isEmpty());
        assertTrue(view.getAllowedActions().contains("COPY_NACOS_COORDINATES"));
    }

    // ---- helpers ----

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

    private InfrastructureSourceMetadata metadata(String environment, String reasonCode) {
        return new InfrastructureSourceMetadata(
                environment, "NACOS", "registration", "cn-test", "instance-id",
                "Synthetic instance",
                reasonCode == null ? "nacos.example.test:8848" : null,
                "namespace-id", "Synthetic namespace", reasonCode);
    }

    private ResolvedInfrastructureConnection connectionWithPrincipal(
            String principal, SecretState state) {
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                "properties", "SYNTHETIC", "MYSQL");
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("credentialMode", "READ_WRITE_PREFIX");
        return new ResolvedInfrastructureConnection(
                source, "Synthetic connection", "service.example.test:1234", principal,
                state, "SUCCESS", null, safeFields,
                Collections.singletonMap("password", "synthetic-secret"),
                Collections.singletonMap("USERNAME_PASSWORD", "username=" + principal));
    }
}
