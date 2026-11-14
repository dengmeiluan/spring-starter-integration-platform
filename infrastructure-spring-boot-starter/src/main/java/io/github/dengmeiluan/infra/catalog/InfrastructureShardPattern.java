package io.github.dengmeiluan.infra.catalog;

public enum InfrastructureShardPattern {
    NUMERIC_SLOT,
    MONTH,
    DAY,
    /** 2026-09-23：pg_partman 分区后缀 `_pN`/`_wN`（如 dwd_cs_bond_implied_rating_p0..p11）。 */
    PARTITION,
    PHYSICAL_ONLY
}
