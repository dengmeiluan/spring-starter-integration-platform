package io.github.dengmeiluan.infra.core;

import java.util.Locale;
import java.util.Optional;

public class InfrastructureTypeDetector {

    public Optional<String> detect(String dataId) {
        if (dataId == null) {
            return Optional.empty();
        }
        String normalized = dataId.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("mysql_")) {
            return Optional.of("MYSQL");
        }
        if (normalized.startsWith("tdmysql_")) {
            return Optional.of("MYSQL");
        }
        if (normalized.startsWith("polarpg_")) {
            return Optional.of("POLARDB_POSTGRESQL");
        }
        if (normalized.startsWith("polar_")) {
            return Optional.of("POLARDB_MYSQL");
        }
        if (normalized.startsWith("postgres_") || normalized.startsWith("pg_")) {
            return Optional.of("POSTGRESQL");
        }
        if (normalized.startsWith("redis_")) {
            return Optional.of("REDIS");
        }
        if (normalized.startsWith("es_")
                || normalized.startsWith("es7_")
                || normalized.startsWith("elasticsearch_")) {
            return Optional.of("ELASTICSEARCH");
        }
        if (normalized.startsWith("kafka_")) {
            return Optional.of("KAFKA");
        }
        if (normalized.startsWith("rocketmq_") || normalized.startsWith("mq_")) {
            return Optional.of("ROCKETMQ");
        }
        if (normalized.startsWith("rabbitmq_")) {
            return Optional.of("RABBITMQ");
        }
        if (normalized.startsWith("oracle_")) {
            return Optional.of("ORACLE");
        }
        if (normalized.startsWith("sqlserver_")) {
            return Optional.of("SQLSERVER");
        }
        if (normalized.startsWith("milvus_")) {
            return Optional.of("MILVUS");
        }
        if (normalized.startsWith("oss_")) {
            return Optional.of("OSS");
        }
        if (normalized.startsWith("canal_")) {
            return Optional.of("CANAL");
        }
        if (normalized.startsWith("kettlepack_")) {
            return Optional.of("KETTLEPACK");
        }
        if (normalized.startsWith("dingtalk_")) {
            return Optional.of("DINGTALK");
        }
        return Optional.empty();
    }
}
