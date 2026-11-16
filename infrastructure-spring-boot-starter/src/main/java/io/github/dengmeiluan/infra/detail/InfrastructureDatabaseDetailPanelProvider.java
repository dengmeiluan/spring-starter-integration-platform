package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.scanner.InfrastructureDatabaseResourceScanner;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 数据库 DATABASE 元信息面板（2026-09-04 第十六轮）：实例状态 + 库表体量子表，
 * 与官方控制台（库维度总览/大表）对齐。
 *
 * <p>SPI 薄壳：JDBC 连接、只读会话、生产观察门全部复用
 * {@link InfrastructureDatabaseResourceScanner#databaseDetailPanels}（tableMetadata 同链纪律，
 * 不在 scanner 外重建第二套连接纪律）。MySQL 系走 SHOW GLOBAL STATUS +
 * information_schema 聚合；PG 系走 pg_stat_database + pg_stat_user_tables。
 */
@Component
public class InfrastructureDatabaseDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final Set<InfrastructureProductType> SQL_PRODUCTS =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                    InfrastructureProductType.MYSQL,
                    InfrastructureProductType.POLARDB_MYSQL,
                    InfrastructureProductType.POLARDB,
                    InfrastructureProductType.RDS,
                    InfrastructureProductType.POSTGRESQL,
                    InfrastructureProductType.POLARDB_POSTGRESQL)));

    private final InfrastructureDatabaseResourceScanner scanner;

    public InfrastructureDatabaseDetailPanelProvider(InfrastructureDatabaseResourceScanner scanner) {
        if (scanner == null) {
            throw new IllegalArgumentException("Database panel provider scanner is required");
        }
        this.scanner = scanner;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return SQL_PRODUCTS;
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.unmodifiableSet(java.util.EnumSet.of(
                InfrastructureResourceType.DATABASE,
                InfrastructureResourceType.TABLE));
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null) {
            throw new UnsupportedOperationException("DB panels require a target");
        }
        // 2026-09-05 第二十五轮：TABLE 实时面（行数/引擎/索引）并入同 provider——
        // 注册表 productType→provider 一对一，同产品资源类型在此分派
        if (target.getResourceType() == InfrastructureResourceType.TABLE) {
            return scanner.tableDetailPanels(source, target);
        }
        if (target.getResourceType() != InfrastructureResourceType.DATABASE) {
            throw new UnsupportedOperationException("DB panels support DATABASE and TABLE only");
        }
        return scanner.databaseDetailPanels(source, target);
    }
}
