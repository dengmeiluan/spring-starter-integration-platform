package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 二百九十七批（用户实报「连接中间件不一定是只通过账号连接的，解析太弱」）：
 * ① URL endpoint（http://host:port）——阿里云 MSE 托管 RocketMQ nameserver 形态，
 *    此前 indexOf('/') 一刀切判非法 → 整条连接「来源未解析」；
 * ② 免密合法化——secretKey/token 全缺 → NONE（合法终态），不再 MISSING（健康
 *    链 BLOCKED「凭据里缺 password 字段」对 RocketMQ 撒谎——它没有 password 概念）。
 */
class AnonymousAndUrlEndpointParsingTest {

    private final InfrastructureSecretClassifier classifier = new InfrastructureSecretClassifier();

    private final RocketMqConnectionParser rocketMq = new RocketMqConnectionParser(classifier);

    @Test
    void rocketMqNameserverAsHttpUrlParsesInsteadOfBeingRejected() {
        ResolvedInfrastructureConnection resolved = rocketMq.parse(source("ROCKETMQ"), values(
                "nameserver", "http://rocketmq-e4rbenxaba23.rmqnamesrv-e4rbenxat.cn-shanghai.aliyuncs.com:8080",
                "accesskey", "root",
                "secretkey", "bYYS-AK-SK-SECRET"));
        assertEquals("SUCCESS", resolved.getParseStatus());
        assertEquals(SecretState.AVAILABLE, resolved.getState());
        assertEquals("root", resolved.getPrincipalSummary());
        // URL endpoint 原样保留（RocketMQ 客户端接受 scheme 形态）
        assertEquals(
                "http://rocketmq-e4rbenxaba23.rmqnamesrv-e4rbenxat.cn-shanghai.aliyuncs.com:8080",
                resolved.getSafeFields().get("namesrvaddr"));
    }

    @Test
    void rocketMqHttpsUrlWithMultipleEndpointsKeepsAllNodes() {
        ResolvedInfrastructureConnection resolved = rocketMq.parse(source("ROCKETMQ"), values(
                "nameserver", "https://a.example.test:8080;https://b.example.test:8080"));
        assertEquals("SUCCESS", resolved.getParseStatus());
        assertEquals("https://a.example.test:8080;https://b.example.test:8080",
                resolved.getSafeFields().get("namesrvaddr"));
    }

    @Test
    void rocketMqWithoutAnyCredentialIsAnonymousNotMissing() {
        ResolvedInfrastructureConnection resolved = rocketMq.parse(source("ROCKETMQ"), values(
                "nameserver", "10.0.0.1:9876"));
        assertEquals(SecretState.NONE, resolved.getState());
    }

    @Test
    void rocketMqUrlMalformedAuthorityStillFails() {
        assertThrows(InfrastructureConnectionParseException.class,
                () -> rocketMq.parse(source("ROCKETMQ"), values(
                        "nameserver", "http://user@host:8080")));
    }

    @Test
    void redisWithoutPasswordIsAnonymous() {
        RedisConnectionParser parser = new RedisConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("REDIS"), values(
                "host", "10.0.0.8",
                "port", "6379"));
        assertEquals(SecretState.NONE, resolved.getState());
    }

    @Test
    void elasticsearchWithoutPasswordOrApiKeyIsAnonymous() {
        ElasticsearchConnectionParser parser = new ElasticsearchConnectionParser(classifier);
        ResolvedInfrastructureConnection resolved = parser.parse(source("ELASTICSEARCH"), values(
                "uris", "http://10.0.0.9:9200"));
        assertEquals(SecretState.NONE, resolved.getState());
    }

    @Test
    void kafkaPlaintextWithoutPasswordIsAnonymousButSaslMissingStaysMissing() {
        KafkaConnectionParser parser = new KafkaConnectionParser(classifier);

        ResolvedInfrastructureConnection plaintext = parser.parse(source("KAFKA"), values(
                "bootstrap.servers", "10.0.0.10:9092",
                "security.protocol", "PLAINTEXT"));
        assertEquals(SecretState.NONE, plaintext.getState());

        ResolvedInfrastructureConnection saslIncomplete = parser.parse(source("KAFKA"), values(
                "bootstrap.servers", "10.0.0.10:9092",
                "security.protocol", "SASL_PLAINTEXT",
                "sasl.mechanism", "PLAIN"));
        assertEquals(SecretState.MISSING, saslIncomplete.getState());
    }

    private SourceLocator source(String productType) {
        return new SourceLocator(
                "connection-" + productType, "source-" + productType,
                "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public",
                productType.toLowerCase() + "_synthetic_conn.properties", "properties",
                "SYNTHETIC", productType);
    }

    private Map<String, String> values(String... pairs) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1]);
        }
        return values;
    }
}
