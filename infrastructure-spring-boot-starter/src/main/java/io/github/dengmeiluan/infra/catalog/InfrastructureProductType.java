package io.github.dengmeiluan.infra.catalog;

import java.util.Locale;

public enum InfrastructureProductType {
    MYSQL,
    POSTGRESQL,
    POLARDB_MYSQL,
    POLARDB_POSTGRESQL,
    RDS,
    POLARDB,
    KAFKA,
    ROCKETMQ,
    RABBITMQ,
    ELASTICSEARCH,
    REDIS,
    MILVUS,
    // 2026-11-29：对象存储（阿里云 OSS / 腾讯 COS）。此前只在能力注册表里以字符串
    // 存在，枚举缺失导致无法接入扫描器——六条 OSS 连接资源恒 null。
    OSS,
    // 2026-11-29：Oracle / SQL Server（用户裁决「直接引包」）。此前只以字符串存在于
    // 连接解析与端点验证器，枚举缺失使数据面扫描器无法装配——两条产品资源恒 null。
    // 迁移到枚举后走同一套数据库方言扫描链（jdbc + 系统目录表）。
    ORACLE,
    SQLSERVER,
    NACOS;

    public boolean isDatabase() {
        return this == MYSQL || this == POSTGRESQL
                || this == POLARDB_MYSQL || this == POLARDB_POSTGRESQL
                || this == RDS || this == POLARDB
                || this == ORACLE || this == SQLSERVER;
    }

    /**
     * 逻辑身份兼容类（2.0.51）：MySQL/PostgreSQL 与其 PolarDB 兼容形态在协议层同族，
     * 同一物理实例经不同配置声明（如 mysql_third 声明 MYSQL、polar_data 声明
     * POLARDB_MYSQL，endpoint 相同）应合并为一个逻辑资源族——族键按本兼容类而非
     * 原始 productType 参与，避免同实例同库同表被产品口径裂成多行。其余产品
     * （含 RDS/POLARDB 泛称，无方言归属）各自成类，不与基础方言合并。
     */
    public String logicalCompatibilityClass() {
        switch (this) {
            case MYSQL:
            case POLARDB_MYSQL:
                return "mysql_compatible";
            case POSTGRESQL:
            case POLARDB_POSTGRESQL:
                return "postgres_compatible";
            default:
                return name().toLowerCase(Locale.ROOT);
        }
    }

    public static InfrastructureProductType require(String value) {
        try {
            return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
    }
}
