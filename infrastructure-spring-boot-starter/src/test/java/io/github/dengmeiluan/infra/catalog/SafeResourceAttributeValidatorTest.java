package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SafeResourceAttributeValidatorTest {

    private final SafeResourceAttributeValidator validator = new SafeResourceAttributeValidator();

    @ParameterizedTest
    @MethodSource("allRegisteredTuples")
    void allowsEveryRegisteredTypedAttributeTuple(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            Map<String, ?> attributes) {
        Map<String, String> safe = validator.validate(productType, resourceType, attributes);

        assertEquals(attributes.size(), safe.size());
        assertThrows(UnsupportedOperationException.class, () -> safe.put("extra", "value"));
    }

    @Test
    void rejectsUnknownOrSecretAttributes() {
        assertThrows(BizException.class, () -> validator.validate(
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC,
                Collections.singletonMap("password", "synthetic-secret")));
        assertThrows(BizException.class, () -> validator.validate(
                InfrastructureProductType.REDIS,
                InfrastructureResourceType.INSTANCE,
                Collections.singletonMap("unknown", "value")));
    }

    @ParameterizedTest
    @MethodSource("invalidTypedValues")
    void rejectsInvalidTypedValues(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            String field,
            Object value) {
        assertThrows(BizException.class, () -> validator.validate(
                productType, resourceType, Collections.singletonMap(field, value)));
    }

    @Test
    void displayNameIsAllowedOnlyForExplicitInstanceTuples() {
        assertThrows(BizException.class, () -> validator.validate(
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC,
                Collections.singletonMap("displayName", "Topic Display")));
    }

    @Test
    void normalizesDisplayNameToNfcAndTrimWithoutChangingCase() {
        Map<String, String> safe = validator.validate(
                InfrastructureProductType.MYSQL,
                InfrastructureResourceType.INSTANCE,
                Collections.singletonMap("displayName", " Caf\u0065\u0301 "));

        assertEquals("Caf\u00e9", safe.get("displayName"));
    }

    @Test
    void normalizesEverySafeStringBeforeValidationAndReturn() {
        Map<String, String> safe = validator.validate(
                InfrastructureProductType.KAFKA,
                InfrastructureResourceType.INSTANCE,
                Collections.singletonMap("version", " 3.8.0 "));

        assertEquals("3.8.0", safe.get("version"));
    }

    private static Stream<Arguments> invalidTypedValues() {
        return Stream.of(
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                        "partitionCount", "-1"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                        "partitionCount", "01"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                        "partitionCount", "999999999999999999999999"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "status", "not-a-status"),
                Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                        "relationKind", "INDEX"),
                Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                        "estimatedRows", "-1"),
                Arguments.of(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                        "estimatedRows", "1.5"),
                Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                        "engine", "not an engine!!"),
                Arguments.of(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                        "health", "blue"),
                Arguments.of(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                        "securityState", "maybe"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", repeat('v', 513)),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", "https://catalog.invalid/version"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", "user:pass@catalog.invalid"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", "token=synthetic"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "displayName", " https://catalog.invalid/version "),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "displayName", " user:pass@catalog.invalid "),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "displayName", " token=synthetic "),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "displayName", " credential=synthetic-readonly-password "),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", "bad\r\nvalue"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", Collections.singletonMap("rawSdkObject", "value")),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "version", new Object()),
                Arguments.of(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                        "capacity", "-1GB"),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        "specification", "../../unsafe"));
    }

    private static Stream<Arguments> allRegisteredTuples() {
        return Stream.of(
                tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "mysql-a")),
                tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE, attrs()),
                // 元信息增强（用户拍板）：TABLE 目录行携带关系种类/预估行数/引擎/表注释/创建时间。
                tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                        attrs("relationKind", "TABLE", "estimatedRows", "128000",
                                "engine", "InnoDB", "tableComment", "订单主表",
                                "createdAt", "2026-08-01 10:00:00")),
                tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "polardb-mysql-a")),
                tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.DATABASE, attrs()),
                tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.TABLE,
                        attrs("relationKind", "VIEW", "tableComment", "视图注释")),
                tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "postgres-a")),
                tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.DATABASE, attrs()),
                tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.SCHEMA, attrs()),
                tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                        attrs("relationKind", "MATERIALIZED_VIEW", "estimatedRows", "777")),
                tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "polardb-postgres-a")),
                tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.DATABASE, attrs()),
                tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.SCHEMA, attrs()),
                tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.TABLE,
                        attrs("relationKind", "PARTITIONED_TABLE", "estimatedRows", "0")),
                tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "kafka-a", "status", "RUNNING", "version", "3.8.0",
                                "specification", "standard_2c4g")),
                tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                        attrs("partitionCount", "12", "replicaCount", "3")),
                tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                        attrs("state", "STABLE", "memberCount", "2", "subscriptionCount", "4")),
                tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "rocketmq-a", "status", "RUNNING", "version", "5.2.0",
                                "specification", "standard_2c4g")),
                tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC, attrs()),
                tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.CONSUMER_GROUP,
                        attrs("state", "ONLINE", "subscriptionCount", "4")),
                tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "es-a", "status", "RUNNING", "version", "8.15.0",
                                "specification", "standard_2c4g")),
                tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                        attrs("health", "GREEN", "primaryShards", "3", "replicaShards", "1")),
                tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.ALIAS,
                        attrs("indexCount", "2")),
                tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.DATA_STREAM,
                        attrs("generation", "7", "backingIndexCount", "7")),
                tuple(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "redis-a", "version", "7.2", "specification", "standard_2c4g",
                                "capacity", "16GB", "securityState", "ENABLED")),
                tuple(InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "rds-a", "engine", "MYSQL", "engineVersion", "8.0",
                                "status", "RUNNING", "instanceClass", "rds.mysql.s2.large")),
                tuple(InfrastructureProductType.POLARDB, InfrastructureResourceType.INSTANCE,
                        attrs("displayName", "polardb-a", "engine", "MYSQL", "engineVersion", "8.0",
                                "status", "RUNNING", "dbType", "MYSQL")));
    }

    private static Arguments tuple(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            Map<String, ?> attributes) {
        return Arguments.of(productType, resourceType, attributes);
    }

    private static Map<String, Object> attrs(String... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put(values[index], values[index + 1]);
        }
        return result;
    }

    private static String repeat(char value, int length) {
        StringBuilder result = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            result.append(value);
        }
        return result.toString();
    }
}
