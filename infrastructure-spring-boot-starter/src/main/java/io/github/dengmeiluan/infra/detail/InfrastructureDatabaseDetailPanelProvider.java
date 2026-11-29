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
 *
 * <p>2026-11-21 波9 W-J3 面板覆盖矩阵补缺：SCHEMA（PG 系——该 schema 下的表清单+
 * 计数，前端详情抽屉已专门渲染 SCHEMA 页签，Registry 此前 fail-closed 落
 * UNSUPPORTED_RESOURCE_TYPE）与 INSTANCE（三家实例级 KV——版本/连接数）收编进本
 * provider，数据面与连接纪律复用 scanner 同款。支持集按产品分派：MySQL 系无
 * SCHEMA 资源类型（scanner resourceTypes 判例），PG/RDS 系才有。
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/计数/
 * 表结构），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureDatabaseDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final Set<InfrastructureProductType> SQL_PRODUCTS =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                    InfrastructureProductType.MYSQL,
                    InfrastructureProductType.POLARDB_MYSQL,
                    InfrastructureProductType.POSTGRESQL,
                    InfrastructureProductType.POLARDB_POSTGRESQL,
                    InfrastructureProductType.RDS,
                    InfrastructureProductType.POLARDB,
                    // 2026-11-29 2.0.370：产线验收 ORACLE/SQLSERVER 的 INSTANCE 抽屉
                    // panelKind=null/sections=0——支持集漏了这两种产品，注册表 fail-closed。
                    InfrastructureProductType.ORACLE,
                    InfrastructureProductType.SQLSERVER)));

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
        // 2026-11-21 波9 W-J3：SCHEMA 只对 PG 系开放——scanner 的实际产出按 isPostgres
        // 分支（POSTGRESQL/POLARDB_POSTGRESQL；RDS/POLARDB 虽在 resourceTypes 预留了
        // SCHEMA，listMetadata 的 MySQL 分支并不产出），点亮了就是点了必空的死页签；
        // INSTANCE 六系都产。
        boolean postgres = productType == InfrastructureProductType.POSTGRESQL
                || productType == InfrastructureProductType.POLARDB_POSTGRESQL;
        // 2026-11-29 2.0.370：Oracle（owner）与 SQL Server（schema）自本版起真实产出
        // SCHEMA 资源（此前 resourceTypes 声明了但 listMetadata 从不产出），四类全亮。
        boolean schemaCapable = postgres
                || productType == InfrastructureProductType.ORACLE
                || productType == InfrastructureProductType.SQLSERVER;
        return Collections.unmodifiableSet(schemaCapable
                ? java.util.EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.SCHEMA,
                        InfrastructureResourceType.TABLE)
                : java.util.EnumSet.of(InfrastructureResourceType.INSTANCE,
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
        // 2026-11-21 波9 W-J3：SCHEMA（PG 系）/INSTANCE 实时面同款分派
        if (target.getResourceType() == InfrastructureResourceType.SCHEMA) {
            return scanner.schemaDetailPanels(source, target);
        }
        if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
            return scanner.instanceDetailPanels(source, target);
        }
        if (target.getResourceType() != InfrastructureResourceType.DATABASE) {
            throw new UnsupportedOperationException(
                    "DB panels support DATABASE, SCHEMA, TABLE and INSTANCE only");
        }
        return scanner.databaseDetailPanels(source, target);
    }
}
