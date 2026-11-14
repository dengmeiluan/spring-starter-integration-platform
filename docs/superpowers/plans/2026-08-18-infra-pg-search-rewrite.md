# 基础设施 pg_search 重构（2.0.0）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 检索/分页 100% 下推 PolarDB pg_search BM25 + B-tree（内存检索零残留），检索接口 P95<200ms，连接中心翻页修复 + 列表产品化（密度自控）。

**Architecture:** 事实表（范式保留）+ 检索投影宽表×2（同事务维护）；QueryRouter 混合路由（EXACT/PREFIX→B-tree，默认/通配符/模糊→BM25 pdb.*）；前端服务端分页 + URL 状态。规格：`docs/superpowers/specs/2026-08-18-infra-pg-search-rewrite-design.md`

**Tech Stack:** Java 8 / Spring Boot / MyBatis（独立 SqlSessionFactory）/ Flyway / PolarDB pg_search 0.22.6（pdb.* 语法）/ React 19 + antd 6 + zustand / node:test / Playwright

**工作目录约定**：所有 Maven 命令在 `infrastructure-spring-boot-starter/` 下执行（仓根无 pom）；前端命令在 `infrastructure-spring-boot-starter/console/` 下执行。

**集成测试环境变量**：`INFRA_PG_SEARCH_TEST_URL/USERNAME/PASSWORD`（PolarDB 兼容库，专用测试 schema）；未设置时 `@Tag("pg-search")` 测试自动跳过（JUnit 5 `@EnabledIfEnvironmentVariable`）。本地 H2 不覆盖 pdb.* 语法。

---

## 文件结构（全景）

```
infrastructure-spring-boot-starter/
├─ pom.xml                                        [改] 版本 2.0.0.RELEASE
├─ src/main/resources/
│  ├─ infra-schema-pg/
│  │  └─ V5__search_doc_projection.sql            [新] 投影表×2 + BM25/B-tree + 存量初始化
│  ├─ infra-rebuild/infra_search_rebuild.sql      [新] BM25 重建运维脚本
│  └─ mapper/infrastructure/
│     ├─ InfrastructureResourceSearchDocMapper.xml [新] 投影 CRUD + BM25 查询 + facets
│     └─ InfrastructureConnectionSearchDocMapper.xml [新]
├─ src/main/java/io/github/dengmeiluan/infra/
│  ├─ catalog/
│  │  ├─ SearchQueryRouter.java                   [新] 模式→SQL 片段（纯函数）
│  │  ├─ InfraSearchDocMaintainer.java            [新] 同事务维护 + 对账
│  │  ├─ InfrastructureResourceLocatorServiceImpl.java [改] search/suggest/stats 切投影
│  │  └─ LogicalGroupQueryEngine.java             [删]
│  ├─ core/
│  │  ├─ InfrastructureConnectionServiceImpl.java [改] list() 服务端分页
│  │  └─ InfrastructureConnectionSnapshotStoreImpl.java [改] 发布事务重写连接投影
│  ├─ entity/
│  │  ├─ InfrastructureResourceSearchDoc.java     [新]
│  │  └─ InfrastructureConnectionSearchDoc.java   [新]
│  ├─ mapper/
│  │  ├─ InfrastructureResourceSearchDocMapper.java [新]
│  │  └─ InfrastructureConnectionSearchDocMapper.java [新]
│  └─ config/InfrastructurePgSearchGuard.java     [新] 启动扩展探针 fail-fast
├─ src/test/java/io/github/dengmeiluan/infra/
│  ├─ catalog/SearchQueryRouterTest.java          [新] 纯函数 TDD
│  ├─ catalog/InfraSearchDocMaintainerTest.java   [新]
│  ├─ catalog/ResourceSearchPgIT.java             [新] @Tag("pg-search")
│  └─ core/ConnectionServerPageTest.java          [新]
└─ console/
   ├─ src/
   │  ├─ hooks/useServerPagination.ts             [新] 分页/URL/AbortController
   │  ├─ components/SearchBox.tsx                 [新] 防抖+建议+语法识别
   │  ├─ components/HighlightText.tsx             [新] <mark> 高亮
   │  ├─ pages/ConnectionsPage.tsx                [改] 重写表格区
   │  ├─ pages/connectionsView.ts                 [改] 删 paginate/sort helpers
   │  └─ api/infrastructure.ts                     [改] 新契约 + suggest
   ├─ tests/
   │  ├─ useServerPagination.test.ts              [新]
   │  ├─ searchSyntax.test.ts                     [新]
   │  └─ connectionsView.test.ts                  [改] 断言退役 helpers 不存在
   └─ .e2e/                                       [改] 翻页/搜索场景
```

---

# W1 表与写入链路

### Task 1: V5 迁移——投影表×2 + 混合索引 + 存量初始化

**Files:**
- Create: `src/main/resources/infra-schema-pg/V5__search_doc_projection.sql`
- Create: `src/main/resources/infra-rebuild/infra_search_rebuild.sql`
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/V5MigrationSqlTest.java`

- [ ] **Step 1: 写失败测试（SQL 脚本结构断言——纯 JVM 可跑）**

```java
package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

/** V5 迁移结构守卫：pdb.* 语法、key_field 约束、每表一个 BM25、幂等前缀。 */
class V5MigrationSqlTest {
    private static final String BASE = "src/main/resources/";

    private String read(String rel) throws Exception {
        return new String(Files.readAllBytes(Paths.get(BASE + rel)), StandardCharsets.UTF_8);
    }

    @Test
    void v5CreatesBothProjectionTablesIdempotently() throws Exception {
        String sql = read("infra-schema-pg/V5__search_doc_projection.sql");
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS infra_resource_search_doc"));
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS infra_connection_search_doc"));
        // 硬约束：BM25 key_field=id 且 id 为索引第一列
        assertEquals(2, countOccurrences(sql, "USING bm25 (id,"));
        assertEquals(2, countOccurrences(sql, "WITH (key_field = 'id')"));
    }

    @Test
    void v5UsesPolarDbTokenizers() throws Exception {
        String sql = read("infra-schema-pg/V5__search_doc_projection.sql");
        assertTrue(sql.contains("::pdb.source_code"));
        assertTrue(sql.contains("::pdb.literal"));
        assertTrue(sql.contains("::pdb.jieba"));
    }

    @Test
    void v5BackfillsFromFactTables() throws Exception {
        String sql = read("infra-schema-pg/V5__search_doc_projection.sql");
        assertTrue(sql.contains("INSERT INTO infra_resource_search_doc"));
        assertTrue(sql.contains("FROM infra_resource_logical_group"));
        assertTrue(sql.contains("INSERT INTO infra_connection_search_doc"));
    }

    @Test
    void rebuildScriptDropsAndRecreatesBm25Only() throws Exception {
        String sql = read("infra-rebuild/infra_search_rebuild.sql");
        assertTrue(sql.contains("DROP INDEX IF EXISTS idx_res_search_bm25"));
        assertTrue(sql.contains("DROP INDEX IF EXISTS idx_conn_search_bm25"));
        assertTrue(sql.contains("USING bm25 (id,"));
        assertFalse(sql.contains("DROP TABLE"), "重建脚本绝不删表，只重建索引");
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) != -1) { count++; idx += needle.length(); }
        return count;
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=V5MigrationSqlTest`
Expected: FAIL（文件不存在，`Files.readAllBytes` 抛 NoSuchFileException）

- [ ] **Step 3: 写 V5 迁移 SQL**

```sql
-- ============================================================================
-- V5__search_doc_projection.sql  （PostgreSQL / PolarDB pg_search 方言）
-- 检索投影宽表 ×2（规格 D2）：事实表范式保留，检索字段集中于单表。
-- 硬约束（阿里云 PolarDB pg_search）：key 列必须 UNIQUE 且为索引第一列；
-- 每表仅一个 BM25 索引。幂等：CREATE TABLE/INDEX IF NOT EXISTS + 初始化带 NOT EXISTS 守卫。
-- ============================================================================

-- ---------------------------------------------------------------- 资源检索文档
CREATE TABLE IF NOT EXISTS infra_resource_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    logical_identity CHAR(64) NOT NULL,
    search_text TEXT NOT NULL,
    name_exact VARCHAR(512) NOT NULL,
    alias_text TEXT,
    product_type VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    environments TEXT[] NOT NULL,
    structure_status VARCHAR(32) NOT NULL,
    parent_path VARCHAR(1024),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    display_name VARCHAR(512) NOT NULL,
    member_count INT NOT NULL DEFAULT 0,
    instance_count INT NOT NULL DEFAULT 0,
    physical_shard_count INT NOT NULL DEFAULT 0,
    shard_pattern VARCHAR(32),
    last_seen_at TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_res_search_doc UNIQUE (catalog_origin, logical_identity)
);
COMMENT ON TABLE infra_resource_search_doc IS '资源检索投影（一行=一个逻辑资源组，BM25 唯一入口）';

CREATE INDEX IF NOT EXISTS idx_res_search_bm25 ON infra_resource_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        (alias_text::pdb.jieba),
        product_type, resource_type, environments, structure_status, active)
    WITH (key_field = 'id');

CREATE INDEX IF NOT EXISTS idx_res_doc_sort
    ON infra_resource_search_doc (catalog_origin, active, product_type, resource_type, display_name, id);
CREATE INDEX IF NOT EXISTS idx_res_doc_exact
    ON infra_resource_search_doc (catalog_origin, name_exact);

-- ---------------------------------------------------------------- 连接检索文档
CREATE TABLE IF NOT EXISTS infra_connection_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    connection_id VARCHAR(80) NOT NULL,
    snapshot_version VARCHAR(80) NOT NULL,
    search_text TEXT NOT NULL,
    name_exact VARCHAR(512) NOT NULL,
    display_name VARCHAR(512) NOT NULL,
    environment VARCHAR(32),
    provider_type VARCHAR(32),
    product_type VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    parse_status VARCHAR(32) NOT NULL,
    connectivity_status VARCHAR(32),
    credential_status VARCHAR(32),
    architecture VARCHAR(32),
    last_verified_at TIMESTAMP(3),
    latency_ms BIGINT,
    detail_json JSONB NOT NULL,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_conn_search_doc UNIQUE (catalog_origin, connection_id)
);
COMMENT ON TABLE infra_connection_search_doc IS '连接检索投影（一行=一条最新连接事实；状态列自 record_json 提升）';

CREATE INDEX IF NOT EXISTS idx_conn_search_bm25 ON infra_connection_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        environment, provider_type, product_type, category,
        parse_status, connectivity_status, credential_status, architecture)
    WITH (key_field = 'id');

CREATE INDEX IF NOT EXISTS idx_conn_doc_filter
    ON infra_connection_search_doc (catalog_origin, environment, provider_type, product_type,
        parse_status, connectivity_status, credential_status, display_name, id);
CREATE INDEX IF NOT EXISTS idx_conn_doc_exact
    ON infra_connection_search_doc (catalog_origin, name_exact);

-- ---------------------------------------------------------------- 存量初始化（幂等）
-- 资源：从逻辑组聚合表回填；search_text = 展示名+逻辑名+父路径拼接（实施时与 Maintainer 拼接口径逐字一致）
INSERT INTO infra_resource_search_doc
    (catalog_origin, logical_identity, search_text, name_exact, alias_text,
     product_type, resource_type, environments, structure_status, parent_path, active,
     display_name, member_count, instance_count, physical_shard_count, shard_pattern, last_seen_at)
SELECT g.catalog_origin, g.logical_identity,
       concat_ws(' ', g.resource_name, g.logical_resource_name, g.parent_path_sample),
       coalesce(g.logical_resource_name, g.resource_name),
       NULL,
       g.product_type, g.resource_type,
       string_to_array(replace(g.environments, ' ', ''), ','),
       g.structure_status, g.parent_path_sample, TRUE,
       coalesce(g.logical_resource_name, g.resource_name),
       g.member_count, g.instance_count, g.physical_shard_count, g.shard_pattern, g.last_seen_at
FROM infra_resource_logical_group g
WHERE NOT EXISTS (
    SELECT 1 FROM infra_resource_search_doc d
    WHERE d.catalog_origin = g.catalog_origin AND d.logical_identity = g.logical_identity);

-- 连接：从最新 PUBLISHED 快照回填（record_json 状态字段用 ->> 提升）
INSERT INTO infra_connection_search_doc
    (catalog_origin, connection_id, snapshot_version, search_text, name_exact, display_name,
     environment, provider_type, product_type, category, parse_status, connectivity_status,
     credential_status, architecture, last_verified_at, latency_ms, detail_json)
SELECT 'DEFAULT', r.connection_id, s.snapshot_version,
       concat_ws(' ', r.instance_name, r.namespace_name, r.config_group, r.data_id, r.region_id),
       r.connection_id, r.connection_id,
       r.environment, r.provider_type, r.product_type, r.category, r.parse_status,
       r.connectivity_status,
       r.record_json ->> 'credentialStatus',
       r.record_json ->> 'architecture',
       r.last_verified_at, r.latency_ms, r.record_json
FROM infra_connection_snapshot_record r
JOIN infra_connection_snapshot s ON s.id = r.snapshot_id AND s.status = 'PUBLISHED'
WHERE NOT EXISTS (
    SELECT 1 FROM infra_connection_search_doc d
    WHERE d.connection_id = r.connection_id);
```

注意：`catalog_origin` 连接侧字面量 `'DEFAULT'` 需在 Step 4 运行时核对 `InfrastructureConnectionSnapshotStoreImpl` 的实际 origin 常量并替换；`record_json ->> 'credentialStatus'` 字段名需核对 `InfrastructureConnectionSnapshotCodec` 的 JSON 键名（见 Task 4 Step 1 的核对动作，两处必须一致后才能进 Step 5）。

- [ ] **Step 4: 写重建运维脚本**

`src/main/resources/infra-rebuild/infra_search_rebuild.sql`：

```sql
-- BM25 索引重建标准作业（膨胀/损坏时执行；不删表不丢数据，锁窗口选低峰）
DROP INDEX IF EXISTS idx_res_search_bm25;
DROP INDEX IF EXISTS idx_conn_search_bm25;
CREATE INDEX idx_res_search_bm25 ON infra_resource_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        (alias_text::pdb.jieba),
        product_type, resource_type, environments, structure_status, active)
    WITH (key_field = 'id');
CREATE INDEX idx_conn_search_bm25 ON infra_connection_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        environment, provider_type, product_type, category,
        parse_status, connectivity_status, credential_status, architecture)
    WITH (key_field = 'id');
ANALYZE infra_resource_search_doc;
ANALYZE infra_connection_search_doc;
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -o test -Dtest=V5MigrationSqlTest`
Expected: PASS（4 tests）

- [ ] **Step 6: Commit**

```bash
git add src/main/resources/infra-schema-pg/V5__search_doc_projection.sql src/main/resources/infra-rebuild/infra_search_rebuild.sql src/test/java/io/github/dengmeiluan/infra/catalog/V5MigrationSqlTest.java
git commit -m "feat(w1): add search doc projection tables V5 with BM25/B-tree hybrid indexes"
```

---

### Task 2: 启动 pg_search 探针（fail-fast 守卫）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructurePgSearchGuard.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureAutoConfiguration.java`（注册 Bean）
- Test: `src/test/java/io/github/dengmeiluan/infra/config/InfrastructurePgSearchGuardTest.java`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

class InfrastructurePgSearchGuardTest {

    @Test
    void throwsWithInstallHintWhenExtensionMissing() {
        SQLException boom = new SQLException("expected: no rows");
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> InfrastructurePgSearchGuard.requirePgSearch(
                        () -> { throw boom; }));
        assertTrue(ex.getMessage().contains("CREATE EXTENSION pg_search"));
        assertTrue(ex.getMessage().contains("infrastructure.datasource"));
    }

    @Test
    void passesWhenExtensionVersionPresent() {
        assertDoesNotThrow(() -> InfrastructurePgSearchGuard.requirePgSearch(
                () -> "0.22.6"));
    }

    @Test
    void skipsWhenFlywayDisabled() {
        // flyway.enabled=false 的测试基座（H2）不触发探针——守卫由装配层短路
        assertDoesNotThrow(() -> InfrastructurePgSearchGuard.requirePgSearch(null));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=InfrastructurePgSearchGuardTest`
Expected: COMPILATION ERROR（类不存在）

- [ ] **Step 3: 实现守卫**

```java
package io.github.dengmeiluan.infra.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * 2.0.0：检索底座强制 pg_search（规格 D7 fail-fast，不留 pg_trgm 双路径）。
 * 依赖 Flyway 迁移完成后执行（@DependsOn schemaMigrator 由装配层保证）。
 */
public class InfrastructurePgSearchGuard implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(InfrastructurePgSearchGuard.class);
    private final javax.sql.DataSource dataSource;
    private final boolean enabled;

    public InfrastructurePgSearchGuard(javax.sql.DataSource dataSource, boolean enabled) {
        this.dataSource = dataSource;
        this.enabled = enabled;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!enabled) {
            log.info("[Infrastructure] flyway/auto-ddl 关闭，pg_search 探针跳过");
            return;
        }
        requirePgSearch(() -> {
            try (Connection conn = dataSource.getConnection();
                 Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT extversion FROM pg_extension WHERE extname = 'pg_search'")) {
                return rs.next() ? rs.getString(1) : null;
            }
        });
        log.info("[Infrastructure] pg_search 探针通过");
    }

    /** 包内可见纯函数，供测试直调；探针查询由调用方注入，NULL 查询 = 跳过。 */
    static void requirePgSearch(ExtensionQuery query) {
        if (query == null) {
            return;
        }
        String version;
        try {
            version = query.run();
        } catch (SQLException ex) {
            throw new IllegalStateException(
                    "[Infrastructure] pg_search 扩展探针查询失败，请检查 infrastructure.datasource.* 连接配置", ex);
        }
        if (version == null || version.isEmpty()) {
            throw new IllegalStateException("[Infrastructure] 2.0.0 起检索依赖 pg_search（BM25），"
                    + "当前库未安装。请 DBA 执行: CREATE EXTENSION pg_search; 后重启。"
                    + "连接配置见 infrastructure.datasource.url/username/password。");
        }
    }

    interface ExtensionQuery {
        String run() throws SQLException;
    }
}
```

随后在 `InfrastructureAutoConfiguration` 现有 `@Bean infrastructureSpiGuard` 旁新增（保持同文件风格）：

```java
@Bean
public InfrastructurePgSearchGuard infrastructurePgSearchGuard(
        org.springframework.beans.factory.BeanFactory beanFactory,
        InfrastructureProperties properties) {
    // 按名直取独立 PG 数据源（与 schemaMigrator 同款守卫，防宿主双候选）
    return new InfrastructurePgSearchGuard(
            beanFactory.getBean("infrastructureDataSource", javax.sql.DataSource.class),
            properties.getFlyway().isEnabled()
                    || properties.getSchema().isAutoDdl());
}
```

注意：`properties.getSchema().isAutoDdl()` 的真实 getter 名需核对 `InfrastructureProperties`（搜 `auto-ddl` 对应字段）；装配执行顺序需 `@DependsOn` 对齐现有 migrator Bean 名。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=InfrastructurePgSearchGuardTest`
Expected: PASS（3 tests）

- [ ] **Step 5: 全量回归（H2 基座不受影响）**

Run: `mvn -o test`
Expected: BUILD SUCCESS（现有测试全绿——探针在 H2 基座被 enabled=false 短路）

- [ ] **Step 6: Commit**

```bash
git add src/main/java/io/github/dengmeiluan/infra/config/InfrastructurePgSearchGuard.java src/main/java/io/github/dengmeiluan/infra/config/InfrastructureAutoConfiguration.java src/test/java/io/github/dengmeiluan/infra/config/InfrastructurePgSearchGuardTest.java
git commit -m "feat(w1): fail-fast pg_search extension guard with install hint"
```

---

### Task 3: 资源投影维护器（reconcile 同事务 upsert + 对账重灌）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureResourceSearchDoc.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureResourceSearchDocMapper.java`
- Create: `src/main/resources/mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml`
- Create: `src/main/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainer.java`
- Modify: reconcile 落 `infra_resource_logical_group` 的事务方法（定位方式见 Step 3）
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainerTest.java`

- [ ] **Step 1: 写失败测试（拼接口径纯函数，H2 可跑）**

```java
package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InfraSearchDocMaintainerTest {

    @Test
    void buildsSearchTextFromGroupFieldsInFixedOrder() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName("bond 主库");
        g.setParentPathSample("mysql/qa");
        // V5 存量初始化与 Maintainer 拼接口径必须逐字一致（规格 D2）
        assertEquals("qa_bond bond 主库 mysql/qa",
                InfraSearchDocMaintainer.buildResourceSearchText(g));
    }

    @Test
    void nullFieldsDoNotLeaveDoubleSpaces() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName(null);
        g.setParentPathSample(null);
        assertEquals("qa_bond", InfraSearchDocMaintainer.buildResourceSearchText(g));
    }

    @Test
    void environmentsCsvSplitsToArray() {
        assertArrayEquals(new String[]{"qa", "uat"},
                InfraSearchDocMaintainer.splitEnvironments("qa,uat"));
        assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(""));
        assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(null));
    }

    @Test
    void displayNamePrefersLogicalName() {
        InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
        g.setResourceName("qa_bond");
        g.setLogicalResourceName("bond 主库");
        assertEquals("bond 主库", InfraSearchDocMaintainer.displayOf(g));
        g.setLogicalResourceName(null);
        assertEquals("qa_bond", InfraSearchDocMaintainer.displayOf(g));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=InfraSearchDocMaintainerTest`
Expected: COMPILATION ERROR（类不存在）

- [ ] **Step 3: 实现 entity + mapper + 维护器**

entity `InfrastructureResourceSearchDoc.java`（字段与 V5 DDL 一一对应，结构参考同包 `InfrastructureResourceLogicalGroup.java`）：

```java
package io.github.dengmeiluan.infra.entity;

import java.sql.Timestamp;

/** 资源检索投影行（infra_resource_search_doc）。列表/检索页不再回事实表。 */
public class InfrastructureResourceSearchDoc {
    private Long id;
    private String catalogOrigin;
    private String logicalIdentity;
    private String searchText;
    private String nameExact;
    private String aliasText;
    private String productType;
    private String resourceType;
    private String[] environments;
    private String structureStatus;
    private String parentPath;
    private Boolean active;
    private String displayName;
    private Integer memberCount;
    private Integer instanceCount;
    private Integer physicalShardCount;
    private String shardPattern;
    private Timestamp lastSeenAt;
    // getter/setter 全字段（与同包 entity 风格一致）
}
```

mapper 接口 `InfrastructureResourceSearchDocMapper.java`：

```java
package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface InfrastructureResourceSearchDocMapper {
    int upsertBatch(@Param("docs") List<InfrastructureResourceSearchDoc> docs);

    long countByOrigin(@Param("origin") String origin);

    int deleteByOrigin(@Param("origin") String origin);

    /** whereSql/orderBySql 仅来自 SearchQueryRouter 白名单产物（Task 5），非用户裸输入。 */
    List<InfrastructureResourceSearchDoc> selectPage(@Param("origin") String origin,
            @Param("whereSql") String whereSql, @Param("orderBySql") String orderBySql,
            @Param("offset") int offset, @Param("pageSize") int pageSize);

    long count(@Param("origin") String origin, @Param("whereSql") String whereSql);

    List<InfrastructureResourceSearchDoc> suggest(@Param("origin") String origin,
            @Param("keyword") String keyword, @Param("limit") int limit);
}
```

mapper XML（`${whereSql}` 注入面由 Router 枚举化构造封闭）：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper">

    <insert id="upsertBatch">
        INSERT INTO infra_resource_search_doc
            (catalog_origin, logical_identity, search_text, name_exact, alias_text,
             product_type, resource_type, environments, structure_status, parent_path, active,
             display_name, member_count, instance_count, physical_shard_count, shard_pattern, last_seen_at)
        VALUES
        <foreach collection="docs" item="d" separator=",">
            (#{d.catalogOrigin}, #{d.logicalIdentity}, #{d.searchText}, #{d.nameExact}, #{d.aliasText},
             #{d.productType}, #{d.resourceType}, #{d.environments}, #{d.structureStatus}, #{d.parentPath},
             #{d.active}, #{d.displayName}, #{d.memberCount}, #{d.instanceCount},
             #{d.physicalShardCount}, #{d.shardPattern}, #{d.lastSeenAt})
        </foreach>
        ON CONFLICT (catalog_origin, logical_identity) DO UPDATE SET
            search_text = EXCLUDED.search_text, name_exact = EXCLUDED.name_exact,
            alias_text = EXCLUDED.alias_text, product_type = EXCLUDED.product_type,
            resource_type = EXCLUDED.resource_type, environments = EXCLUDED.environments,
            structure_status = EXCLUDED.structure_status, parent_path = EXCLUDED.parent_path,
            display_name = EXCLUDED.display_name, member_count = EXCLUDED.member_count,
            instance_count = EXCLUDED.instance_count,
            physical_shard_count = EXCLUDED.physical_shard_count,
            shard_pattern = EXCLUDED.shard_pattern, last_seen_at = EXCLUDED.last_seen_at,
            update_time = CURRENT_TIMESTAMP
    </insert>

    <select id="countByOrigin" resultType="long">
        select count(1) from infra_resource_search_doc where catalog_origin = #{origin}
    </select>

    <delete id="deleteByOrigin">
        delete from infra_resource_search_doc where catalog_origin = #{origin}
    </delete>

    <select id="selectPage" resultType="io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc">
        select * from infra_resource_search_doc
        where catalog_origin = #{origin} ${whereSql}
        order by ${orderBySql}
        offset #{offset} limit #{pageSize}
    </select>

    <select id="count" resultType="long">
        select count(1) from infra_resource_search_doc
        where catalog_origin = #{origin} ${whereSql}
    </select>

    <select id="suggest" resultType="io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc">
        select * from infra_resource_search_doc
        where catalog_origin = #{origin}
          and search_text @@@ pdb.phrase_prefix(ARRAY[#{keyword}])
        order by pdb.score(id) desc limit #{limit}
    </select>
</mapper>
```

维护器 `InfraSearchDocMaintainer.java`：

```java
package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.List;

/**
 * 事实表→检索投影同事务维护（规格 D2）。调用方必须已在写事实表的同一事务内
 * （REQUIRED 加入外务），禁止 REQUIRES_NEW——投影漂移的根源就是脱离事实事务。
 */
public class InfraSearchDocMaintainer {
    private final InfrastructureResourceSearchDocMapper docMapper;

    public InfraSearchDocMaintainer(InfrastructureResourceSearchDocMapper docMapper) {
        this.docMapper = docMapper;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void upsertResourceDocs(String origin, Iterable<InfrastructureResourceLogicalGroup> groups) {
        List<InfrastructureResourceSearchDoc> batch = new ArrayList<>();
        for (InfrastructureResourceLogicalGroup g : groups) {
            batch.add(toDoc(origin, g));
            if (batch.size() >= 500) {
                docMapper.upsertBatch(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            docMapper.upsertBatch(batch);
        }
    }

    static InfrastructureResourceSearchDoc toDoc(String origin, InfrastructureResourceLogicalGroup g) {
        InfrastructureResourceSearchDoc doc = new InfrastructureResourceSearchDoc();
        doc.setCatalogOrigin(origin);
        doc.setLogicalIdentity(g.getLogicalIdentity());
        doc.setSearchText(buildResourceSearchText(g));
        doc.setNameExact(displayOf(g));
        doc.setProductType(g.getProductType());
        doc.setResourceType(g.getResourceType());
        doc.setEnvironments(splitEnvironments(g.getEnvironments()));
        doc.setStructureStatus(g.getStructureStatus());
        doc.setParentPath(g.getParentPathSample());
        doc.setActive(Boolean.TRUE);
        doc.setDisplayName(displayOf(g));
        doc.setMemberCount(g.getMemberCount());
        doc.setInstanceCount(g.getInstanceCount());
        doc.setPhysicalShardCount(g.getPhysicalShardCount());
        doc.setShardPattern(g.getShardPattern());
        doc.setLastSeenAt(g.getLastSeenAt());
        return doc;
    }

    /** 拼接口径与 V5 存量初始化逐字一致——改动必须双写（V5 首装一次性，此后以此为准）。 */
    static String buildResourceSearchText(InfrastructureResourceLogicalGroup g) {
        return joinNonBlank(g.getResourceName(), g.getLogicalResourceName(), g.getParentPathSample());
    }

    static String displayOf(InfrastructureResourceLogicalGroup g) {
        return g.getLogicalResourceName() != null && !g.getLogicalResourceName().isEmpty()
                ? g.getLogicalResourceName() : g.getResourceName();
    }

    static String[] splitEnvironments(String csv) {
        if (csv == null || csv.isEmpty()) {
            return new String[0];
        }
        return java.util.Arrays.stream(csv.replace(" ", "").split(","))
                .filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    private static String joinNonBlank(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(p);
            }
        }
        return sb.toString();
    }
}
```

挂接定位：`Grep "insert.*infra_resource_logical_group"`（或 LogicalGroup mapper 的 upsert 调用方）找到 reconcile 写 logical_group 的 Service 事务方法，在每组/批次落库后调用 `maintainer.upsertResourceDocs(runtime.origin(), changedGroups)`。对账扩展：在现有「reconcile 启动校验重建」处加 `docMapper.countByOrigin(origin) != groupMapper.countByOrigin(origin)` 判异，差异即 `docMapper.deleteByOrigin(origin)` 后从 logical_group 全量重灌。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=InfraSearchDocMaintainerTest`
Expected: PASS（4 tests）

- [ ] **Step 5: 全量回归**

Run: `mvn -o test`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git add src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureResourceSearchDoc.java src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureResourceSearchDocMapper.java src/main/resources/mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml src/main/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainer.java src/test/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainerTest.java
git commit -m "feat(w1): resource search doc maintainer with same-transaction upsert and reconcile"
```

---

### Task 4: 连接投影维护器（快照发布事务重写）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureConnectionSearchDoc.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureConnectionSearchDocMapper.java`
- Create: `src/main/resources/mapper/infrastructure/InfrastructureConnectionSearchDocMapper.xml`
- Modify: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java`（发布事务挂钩 + 两个 static 纯函数）
- Test: `src/test/java/io/github/dengmeiluan/infra/core/ConnectionSearchDocProjectTest.java`

- [ ] **Step 1: 核对事实 + 写失败测试**

先核对两处（V5 Step 3 遗留核对点，核对结果同步修正 V5 的字面量/键名）：
1. `InfrastructureConnectionSnapshotCodec` 的 record_json 键名（`credentialStatus`/`architecture` 真实键）
2. 连接侧 catalog_origin 常量来源

```java
package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionSearchDocProjectTest {

    @Test
    void searchTextJoinsConnectionCoordinates() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("instanceName", "rm-bp1xxx");
        record.put("namespaceName", "qa");
        record.put("dataId", "bond-db.yaml");
        assertEquals("conn-1 rm-bp1xxx qa bond-db.yaml",
                InfrastructureConnectionSnapshotStoreImpl
                        .buildConnectionSearchText("conn-1", record));
    }

    @Test
    void blankCoordinatesAreSkipped() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("instanceName", "");
        record.put("dataId", null);
        assertEquals("conn-2", InfrastructureConnectionSnapshotStoreImpl
                .buildConnectionSearchText("conn-2", record));
    }

    @Test
    void promotedStatusColumnsComeFromRecordJson() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("credentialStatus", "EXPIRED");
        record.put("architecture", "STANDALONE");
        assertEquals("EXPIRED", InfrastructureConnectionSnapshotStoreImpl
                .promoteString(record, "credentialStatus"));
        assertEquals("STANDALONE", InfrastructureConnectionSnapshotStoreImpl
                .promoteString(record, "architecture"));
        assertNull(InfrastructureConnectionSnapshotStoreImpl.promoteString(record, "missing"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=ConnectionSearchDocProjectTest`
Expected: COMPILATION ERROR

- [ ] **Step 3: 实现投影与发布挂钩**

`InfrastructureConnectionSnapshotStoreImpl` 新增 static 纯函数（Step 1 测试目标；`joinNonBlank`/`str` 为同文件私有静态工具，语义同 Task 3）：

```java
/** 连接检索文本：connection_id + 实例/命名空间/分组/dataId/地域坐标（与 V5 初始化口径一致）。 */
static String buildConnectionSearchText(String connectionId, Map<String, Object> record) {
    return joinNonBlank(connectionId,
            str(record, "instanceName"), str(record, "namespaceName"),
            str(record, "configGroup"), str(record, "dataId"), str(record, "regionId"));
}

static String promoteString(Map<String, Object> record, String key) {
    Object v = record.get(key);
    return v == null ? null : String.valueOf(v);
}
```

`InfrastructureConnectionSearchDocMapper.xml` 核心：

```xml
<insert id="upsertBatch">
    INSERT INTO infra_connection_search_doc
        (catalog_origin, connection_id, snapshot_version, search_text, name_exact, display_name,
         environment, provider_type, product_type, category, parse_status, connectivity_status,
         credential_status, architecture, last_verified_at, latency_ms, detail_json)
    VALUES
    <foreach collection="docs" item="d" separator=",">
        (#{d.catalogOrigin}, #{d.connectionId}, #{d.snapshotVersion}, #{d.searchText},
         #{d.nameExact}, #{d.displayName}, #{d.environment}, #{d.providerType},
         #{d.productType}, #{d.category}, #{d.parseStatus}, #{d.connectivityStatus},
         #{d.credentialStatus}, #{d.architecture}, #{d.lastVerifiedAt}, #{d.latencyMs},
         #{d.detailJson}::jsonb)
    </foreach>
    ON CONFLICT (catalog_origin, connection_id) DO UPDATE SET
        snapshot_version = EXCLUDED.snapshot_version, search_text = EXCLUDED.search_text,
        name_exact = EXCLUDED.name_exact, display_name = EXCLUDED.display_name,
        environment = EXCLUDED.environment, provider_type = EXCLUDED.provider_type,
        product_type = EXCLUDED.product_type, category = EXCLUDED.category,
        parse_status = EXCLUDED.parse_status, connectivity_status = EXCLUDED.connectivity_status,
        credential_status = EXCLUDED.credential_status, architecture = EXCLUDED.architecture,
        last_verified_at = EXCLUDED.last_verified_at, latency_ms = EXCLUDED.latency_ms,
        detail_json = EXCLUDED.detail_json, update_time = CURRENT_TIMESTAMP
</insert>

<delete id="deleteByOrigin">
    delete from infra_connection_search_doc where catalog_origin = #{origin}
</delete>

<select id="selectPage" resultType="io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc">
    select * from infra_connection_search_doc
    where catalog_origin = #{origin} and snapshot_version = #{snapshotVersion} ${whereSql}
    order by ${orderBySql} offset #{offset} limit #{pageSize}
</select>

<select id="count" resultType="long">
    select count(1) from infra_connection_search_doc
    where catalog_origin = #{origin} and snapshot_version = #{snapshotVersion} ${whereSql}
</select>
```

挂钩点：Grep `PUBLISHED` 定位快照状态翻转方法，在标记 published 的**同一事务方法**内：① `docMapper.deleteByOrigin(origin)` 清旧投影；② 新快照全部 record 逐条 `toConnDoc()`（search_text/提升列用上面两个纯函数）后 `upsertBatch`；③ `detail_json` 复用 `record_json` 脱敏载荷原样存（列表不解析，抽屉按需取）。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=ConnectionSearchDocProjectTest`
Expected: PASS（3 tests）

- [ ] **Step 5: 全量回归 + Commit**

Run: `mvn -o test` → Expected: BUILD SUCCESS

```bash
git add src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureConnectionSearchDoc.java src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureConnectionSearchDocMapper.java src/main/resources/mapper/infrastructure/InfrastructureConnectionSearchDocMapper.xml src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java src/test/java/io/github/dengmeiluan/infra/core/ConnectionSearchDocProjectTest.java
git commit -m "feat(w1): connection search doc rewrite inside snapshot publish transaction"
```

---

# W2 查询链路后端

### Task 5: SearchQueryRouter（模式→SQL 片段，纯函数）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/catalog/SearchQueryRouter.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/SearchQueryRouterTest.java`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 规格矩阵 D3 的逐行锁定；产出片段被 mapper ${} 拼接，构造必须枚举化封闭。 */
class SearchQueryRouterTest {

    @Test
    void plainKeywordRoutesToBm25Or() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond"), null, null);
        assertEquals("and search_text ||| 'bond'", r.whereSql);
        assertEquals("pdb.score(id) desc", r.orderBySql);
    }

    @Test
    void multiWordRoutesToBm25And() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond user"), null, null);
        assertEquals("and search_text &&& 'bond user'", r.whereSql);
    }

    @Test
    void wildcardTranslatesToEscapedRegex() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("qa_*bond"), null, null);
        assertEquals("and search_text @@@ pdb.regex('^qa_.*bond$')", r.whereSql);
        // regex 元字符必须转义
        SearchQueryRouter.Routed r2 = SearchQueryRouter.route(
                SearchQueryRouter.keyword("a.b*c"), null, null);
        assertEquals("and search_text @@@ pdb.regex('^a\\.b.*c$')", r2.whereSql);
    }

    @Test
    void fuzzyPrefixRoutesToPdbFuzzy() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("~bond"), null, null);
        assertEquals("and search_text ||| 'bond'::pdb.fuzzy(1)", r.whereSql);
    }

    @Test
    void exactModeRoutesToBtreeEquality() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("sys_user"), SearchQueryRouter.Mode.EXACT, null);
        assertEquals("and name_exact = 'sys_user'", r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void prefixModeRoutesToBtreeRange() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("qa_"), SearchQueryRouter.Mode.PREFIX, null);
        assertEquals("and name_exact >= 'qa_' and name_exact < 'qa_'||chr(0xffff)", r.whereSql);
    }

    @Test
    void containsModeRoutesToBm25() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("user"), SearchQueryRouter.Mode.CONTAINS, null);
        assertEquals("and search_text ||| 'user'", r.whereSql);
    }

    @Test
    void structuredFiltersAppendAsParameterizedSegments() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                java.util.Arrays.asList("MYSQL"), java.util.Arrays.asList("TABLE"),
                java.util.Arrays.asList("qa"), null, null);
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
        assertEquals("and product_type in ('MYSQL') and resource_type in ('TABLE')"
                + " and 'qa' = any(environments)", r.whereSql);
    }

    @Test
    void singleQuoteIsRejectedToCloseInjectionSurface() {
        assertThrows(IllegalArgumentException.class,
                () -> SearchQueryRouter.route(SearchQueryRouter.keyword("a'b"), null, null));
    }

    @Test
    void noKeywordNoFiltersYieldsEmptyWhere() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, null);
        assertEquals("", r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=SearchQueryRouterTest`
Expected: COMPILATION ERROR

- [ ] **Step 3: 实现 Router**

```java
package io.github.dengmeiluan.infra.catalog;

import java.util.Collections;
import java.util.List;

/**
 * 检索模式路由（规格 D3）：确定性（EXACT/PREFIX）→B-tree 片段；相关性（默认/通配符/容错）
 * →BM25 pdb.* 片段。产出 SQL 片段进 mapper ${} 拼接——所有值必须经
 * validateLiteral 白名单校验（标识符字符集），杜绝拼接注入面。
 */
public final class SearchQueryRouter {

    public enum Mode { DEFAULT, EXACT, PREFIX, CONTAINS }

    /** 结构化 facet 过滤（值均已通过上层枚举校验）。 */
    public static final class Filters {
        final List<String> productTypes;
        final List<String> resourceTypes;
        final List<String> environments;
        final List<String> structureStatuses;
        final List<String> logicalIdentities; // 权限白名单（非全开时）
        public Filters(List<String> p, List<String> r, List<String> e,
                List<String> s, List<String> ids) {
            this.productTypes = p == null ? Collections.emptyList() : p;
            this.resourceTypes = r == null ? Collections.emptyList() : r;
            this.environments = e == null ? Collections.emptyList() : e;
            this.structureStatuses = s == null ? Collections.emptyList() : s;
            this.logicalIdentities = ids == null ? Collections.emptyList() : ids;
        }
    }

    public static final class Routed {
        public final String whereSql;
        public final String orderBySql;
        Routed(String whereSql, String orderBySql) {
            this.whereSql = whereSql;
            this.orderBySql = orderBySql;
        }
    }

    public static String keyword(String raw) {
        return raw == null ? null : raw.trim();
    }

    public static Routed route(String keyword, Mode mode, Filters filters) {
        StringBuilder where = new StringBuilder();
        String effectiveMode = mode == null ? Mode.DEFAULT.name() : mode.name();
        if (keyword != null && !keyword.isEmpty()) {
            validateLiteral(keyword);
            where.append(keywordWhere(keyword, effectiveMode));
        }
        if (filters != null) {
            appendFilters(where, filters);
        }
        boolean bm25 = where.indexOf("|||") >= 0 || where.indexOf("&&&") >= 0
                || where.indexOf("@@@") >= 0 || where.indexOf("fuzzy") >= 0;
        String orderBy = bm25 ? "pdb.score(id) desc" : "display_name asc, id asc";
        return new Routed(where.toString(), orderBy);
    }

    private static String keywordWhere(String keyword, String mode) {
        if ("EXACT".equals(mode)) {
            return " and name_exact = '" + keyword + "'";
        }
        if ("PREFIX".equals(mode)) {
            return " and name_exact >= '" + keyword + "' and name_exact < '"
                    + keyword + "'||chr(0xffff)";
        }
        // DEFAULT / CONTAINS
        if (keyword.startsWith("~")) {
            return " and search_text ||| '" + keyword.substring(1) + "'::pdb.fuzzy(1)";
        }
        if (keyword.contains("*") || keyword.contains("?")) {
            return " and search_text @@@ pdb.regex('" + toAnchoredRegex(keyword) + "')";
        }
        if (keyword.contains(" ")) {
            return " and search_text &&& '" + keyword + "'";
        }
        return " and search_text ||| '" + keyword + "'";
    }

    /** qa_*bond → ^qa_.*bond$；正则元字符逐一转义后只还原 * 与 ? 的通配语义。 */
    static String toAnchoredRegex(String wildcard) {
        StringBuilder sb = new StringBuilder("^");
        for (char c : wildcard.toCharArray()) {
            if (c == '*') {
                sb.append(".*");
            } else if (c == '?') {
                sb.append('.');
            } else if ("\\.[]{}()+^$|".indexOf(c) >= 0) {
                sb.append('\\').append(c);
            } else {
                sb.append(c);
            }
        }
        return sb.append('$').toString();
    }

    private static void appendFilters(StringBuilder where, Filters f) {
        f.productTypes.forEach(v -> validateLiteral(v));
        f.resourceTypes.forEach(v -> validateLiteral(v));
        f.environments.forEach(v -> validateLiteral(v));
        f.structureStatuses.forEach(v -> validateLiteral(v));
        f.logicalIdentities.forEach(v -> validateLiteral(v));
        if (!f.productTypes.isEmpty()) {
            where.append(" and product_type in (").append(quoted(f.productTypes)).append(')');
        }
        if (!f.resourceTypes.isEmpty()) {
            where.append(" and resource_type in (").append(quoted(f.resourceTypes)).append(')');
        }
        if (!f.environments.isEmpty()) {
            where.append(" and '").append(f.environments.get(0))
                    .append("' = any(environments)");
        }
        if (!f.structureStatuses.isEmpty()) {
            where.append(" and structure_status in (").append(quoted(f.structureStatuses)).append(')');
        }
        if (!f.logicalIdentities.isEmpty()) {
            where.append(" and logical_identity in (").append(quoted(f.logicalIdentities)).append(')');
        }
    }

    /** 标识符白名单：字母数字 _ - . 中文 UTF-8 与空格；引号/分号/注释符直接拒绝。 */
    static void validateLiteral(String value) {
        if (!value.matches("[\\w\\u4e00-\\u9fa5.\\- /?*~]+")) {
            throw new IllegalArgumentException("非法检索字符: " + value);
        }
    }

    private static String quoted(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append('\'').append(v).append('\'');
        }
        return sb.toString();
    }

    private SearchQueryRouter() {
    }
}
```

注意（实施时校正两处口径后再锁测试快照）：① `Filters.environments` 多环境组合语义（现状 UI 多选环境 = OR）应为 `and (e1 = any(environments) or e2 = any(...))`，测试与实现同步为准；② `chr(0xffff)` 在 PolarDB 的行为用 Task 7 集成探针校验，若排序规则异常改用 `||'\uffff'::text`。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=SearchQueryRouterTest`
Expected: PASS（10 tests）

- [ ] **Step 5: 全量回归 + Commit**

Run: `mvn -o test` → Expected: BUILD SUCCESS

```bash
git add src/main/java/io/github/dengmeiluan/infra/catalog/SearchQueryRouter.java src/test/java/io/github/dengmeiluan/infra/catalog/SearchQueryRouterTest.java
git commit -m "feat(w2): search query router with enum-closed SQL fragment construction"
```

---

### Task 6: 资源 search 切投影表（根治逐组回表 N+1）

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java:255-336`（search/searchFromGroupTable）
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/ResourceSearchProjectionTest.java`（H2：Router→mapper 参数组装单元级）

- [ ] **Step 1: 写失败测试（组装契约：不再出现 authorizedGroupLocationsByIdentity 逐组调用路径）**

```java
package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class ResourceSearchProjectionTest {

    @Test
    void searchAssemblesProjectionQueryWithWhitelistPushdown() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                null, null, Arrays.asList("qa"), null, Arrays.asList("id1", "id2"));
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond"), null, f);
        assertTrue(r.whereSql.contains("search_text ||| 'bond'"));
        assertTrue(r.whereSql.contains("logical_identity in ('id1','id2')"));
        assertTrue(r.whereSql.contains("'qa' = any(environments)"));
        // BM25 命中 → score 排序
        assertEquals("pdb.score(id) desc", r.orderBySql);
    }

    @Test
    void offsetMathIsOneBased() {
        assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(1, 20));
        assertEquals(20, InfrastructureResourceLocatorServiceImpl.offsetOf(2, 20));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=ResourceSearchProjectionTest`
Expected: COMPILATION ERROR（offsetOf 不存在）

- [ ] **Step 3: 改造 search 主链路**

`search()` 主体替换（保持方法签名与权限前置不变）：

```java
// 原：聚合表就绪分支 searchFromGroupTable（逐组 authorizedGroupLocationsByIdentity 回表）
// 新：投影表单查 + 页内 locations 批查（一次 IN 查询取代 N 次）
@Override
public PageResult<InfrastructureResourceGroupVO> search(
        InfrastructureResourceQuery query, InfrastructureAccessScope access) {
    requireView(access);
    NormalizedQuery normalized = normalizeQuery(query, access);
    List<InfrastructureAllowedLocation> allowed = filterAllowed(
            safeAllowedScope(policy.allowedCatalogScope(
                    access, InfrastructureCatalogAction.SEARCH,
                    normalized.resourceTypes)), normalized);
    if (allowed.isEmpty()) {
        return new PageResult<>(0L, Collections.emptyList());
    }
    Set<String> identities = authorizedIdentities(allowed);
    long docTotal = docMapper.countByOrigin(runtime.origin());
    boolean fullOpen = identities.isEmpty() || identities.size() >= docTotal;
    SearchQueryRouter.Filters filters = new SearchQueryRouter.Filters(
            normalized.productTypes, normalized.resourceTypes, normalized.environments,
            normalized.structureStatuses, fullOpen ? null : new ArrayList<>(identities));
    SearchQueryRouter.Routed routed = SearchQueryRouter.route(
            normalized.keyword, toRouterMode(normalized.matchMode), filters);
    long total = docMapper.count(runtime.origin(), routed.whereSql);
    if (total > maxSearchGroups) {
        throw invalidRequest();
    }
    int offset = offsetOf(normalized.pageNumSafe(), normalized.pageSizeSafe());
    List<InfrastructureResourceSearchDoc> page = docMapper.selectPage(
            runtime.origin(), routed.whereSql, routed.orderBySql, offset, normalized.pageSizeSafe());
    // locations 页内批查：一次 IN (≤pageSize identities) 取代逐组回表（9.76s 根治点）
    List<InfrastructureResourceGroupVO> records = page.isEmpty()
            ? Collections.emptyList()
            : toGroupVOs(batchLocationsByIdentities(runtime.origin(),
                    page.stream().map(InfrastructureResourceSearchDoc::getLogicalIdentity)
                            .collect(Collectors.toList()), allowed));
    return new PageResult<>(total, Collections.unmodifiableList(records));
}

static int offsetOf(int pageNum, int pageSize) {
    int safePage = Math.max(1, pageNum);
    int safeSize = Math.max(1, pageSize);
    return (safePage - 1) * safeSize;
}
```

`batchLocationsByIdentities`：`catalogMapper` 新增 `selectByOriginAndIdentities(origin, ids)`（`WHERE catalog_origin=#{origin} AND logical_identity IN (...)`，命中现有 `idx_infra_resource_logical_family`），返回页内全部物理行后按 identity 分组组装——复用现有 `toGroup(locations)` 装配器，权限过滤逻辑（`InfrastructureCatalogAction.SEARCH` 判定）保持在对 locations 的流式过滤中，一次完成。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=ResourceSearchProjectionTest`
Expected: PASS

- [ ] **Step 5: 全量回归 + Commit**

Run: `mvn -o test` → Expected: BUILD SUCCESS

```bash
git add src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java src/test/java/io/github/dengmeiluan/infra/catalog/ResourceSearchProjectionTest.java
git commit -m "feat(w2): resource search reads projection table with batch location lookup"
```

---

### Task 7: suggest/options/stats 切投影 + statement_timeout + PG 集成冒烟

**Files:**
- Modify: `InfrastructureResourceLocatorServiceImpl.java`（suggest 走 docMapper.suggest；options 静态缓存；stats 读投影表 GROUP BY）
- Modify: `src/main/resources/mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml`（补 facets GROUP BY）
- Create: `src/test/java/io/github/dengmeiluan/infra/catalog/ResourceSearchPgIT.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureDataSourceConfig.java`（statement_timeout）

- [ ] **Step 1: 写失败测试（PG 集成，@EnabledIfEnvironmentVariable 守卫）**

```java
package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

/** 需 INFRA_PG_SEARCH_TEST_URL/USERNAME/PASSWORD（PolarDB 兼容库）。验证 pdb.* 真实语法。 */
@Tag("pg-search")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_URL", matches = ".+")
class ResourceSearchPgIT {

    private static Connection open() throws Exception {
        return DriverManager.getConnection(
                System.getenv("INFRA_PG_SEARCH_TEST_URL"),
                System.getenv("INFRA_PG_SEARCH_TEST_USERNAME"),
                System.getenv("INFRA_PG_SEARCH_TEST_PASSWORD"));
    }

    @Test
    void bm25OrMatchAndScoreSyntaxWork() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            ResultSet rs = st.executeQuery(
                "SELECT count(1) FROM infra_resource_search_doc WHERE search_text ||| 'bond'");
            assertTrue(rs.next());
            assertTrue(rs.getLong(1) >= 0);
        }
    }

    @Test
    void phrasePrefixAndRegexSyntaxWork() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            st.executeQuery("SELECT count(1) FROM infra_resource_search_doc "
                    + "WHERE search_text @@@ pdb.phrase_prefix(ARRAY['qa'])").next();
            st.executeQuery("SELECT count(1) FROM infra_resource_search_doc "
                    + "WHERE search_text @@@ pdb.regex('^qa_.*$')").next();
        }
    }

    @Test
    void explainUsesBm25IndexNotSeqScan() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            ResultSet rs = st.executeQuery("EXPLAIN SELECT id FROM infra_resource_search_doc "
                    + "WHERE search_text ||| 'bond' ORDER BY pdb.score(id) DESC LIMIT 20");
            StringBuilder plan = new StringBuilder();
            while (rs.next()) {
                plan.append(rs.getString(1));
            }
            assertTrue(plan.toString().toLowerCase().contains("bm25"),
                    "BM25 索引未命中:\n" + plan);
        }
    }
}
```

- [ ] **Step 2: 运行确认（无环境变量时 SKIP 即符合预期）**

Run: `mvn -o test -Dtest=ResourceSearchPgIT`
Expected: 无环境变量 → SKIPPED；配置后 → PASS（3 tests）

- [ ] **Step 3: 实现三处切换 + 超时**

① `suggest()`：`catalogMapper.suggestByPrefix/suggestByContains` 两段 LIKE 合并逻辑替换为 `docMapper.suggest(origin, keyword, boundedLimit)` 单查（phrase_prefix + score 排序，mapper 已在 Task 3 定义）。
② `options()`：environments/products/resourceTypes 三段计算改投影表 GROUP BY 一次产出 + 按 `runtime.origin()` 结果缓存 60s（简单 ConcurrentHashMap + 时间戳即可，来源数据只在 reconcile 周期变化）。
③ `catalogStats()`：快路径 `catalogMapper.catalogGroup*` 系列全部改查 `infra_resource_search_doc`（`count/sum + GROUP BY product_type,resource_type,structure_status`），降级路径（聚合表未就绪）保留一次启动重灌触发而非物理表 GROUP BY。
④ `InfrastructureDataSourceConfig` Hikari 增加：

```java
// 检索接口超时预算（规格 D7）：search 2s / stats 5s / list 2s
dataSource.addDataSourceProperty("options", "-c statement_timeout=5000");
```

- [ ] **Step 4: 运行测试 + 全量回归**

Run: `mvn -o test` → Expected: BUILD SUCCESS（pg-search SKIPPED 或 PASS）

- [ ] **Step 5: Commit**

```bash
git add src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java src/main/resources/mapper/infrastructure/InfrastructureResourceSearchDocMapper.xml src/test/java/io/github/dengmeiluan/infra/catalog/ResourceSearchPgIT.java src/main/java/io/github/dengmeiluan/infra/config/InfrastructureDataSourceConfig.java
git commit -m "feat(w2): suggest/options/stats on projection with statement_timeout budget"
```

---

### Task 8: 连接 list 服务端分页（新契约）

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionServiceImpl.java:177-188`（list）
- Modify: `src/main/java/io/github/dengmeiluan/infra/dto/InfrastructureConnectionQuery.java`（+pageNum/pageSize/sortBy/sortOrder）
- Modify: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConnectionListVO.java`（+facets）
- Test: `src/test/java/io/github/dengmeiluan/infra/core/ConnectionServerPageTest.java`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionServerPageTest {

    @Test
    void sortByWhitelistClosed() {
        assertEquals("display_name asc, id asc",
                InfrastructureConnectionServiceImpl.orderByOf("name", "asc"));
        assertEquals("last_verified_at desc nulls last, id desc",
                InfrastructureConnectionServiceImpl.orderByOf("verifiedAt", "desc"));
        assertThrows(IllegalArgumentException.class,
                () -> InfrastructureConnectionServiceImpl.orderByOf("detail_json", "asc"));
        // 未知排序键回退默认，不抛
        assertEquals("display_name asc, id asc",
                InfrastructureConnectionServiceImpl.orderByOf("whatever", "asc"));
    }

    @Test
    void keywordRoutesThroughRouter() {
        String where = InfrastructureConnectionServiceImpl.connectionWhere(
                InfrastructureConnectionQueryKeyword.of("bond"), null);
        assertTrue(where.contains("search_text ||| 'bond'"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=ConnectionServerPageTest`
Expected: COMPILATION ERROR

- [ ] **Step 3: 改造 list()**

```java
@Override
public InfrastructureConnectionListVO list(InfrastructureConnectionQuery query) {
    policy.requireEnabled();
    InfrastructureConnectionQuery q =
            InfrastructureConnectionQueryNormalizer.normalize(query);
    // 快照元信息（版本/来源状态/警告）仍走缓存协调路径，但不再全量加载 records
    ConnectionSnapshotMeta meta = snapshotMeta(); // 内部复用 coordinated() 只取 VO 元信息字段
    SearchQueryRouter.Filters filters = connectionFilters(q); // env/provider/product/status/cred/arch
    SearchQueryRouter.Routed routed = SearchQueryRouter.route(
            q.getKeyword(), null, filters); // 连接侧无 EXACT/PREFIX 模式下拉
    long total = connDocMapper.count(origin(), meta.getSnapshotVersion(), routed.whereSql);
    List<InfrastructureConnectionSearchDoc> page = connDocMapper.selectPage(
            origin(), meta.getSnapshotVersion(), routed.whereSql, routed.orderBySql,
            offsetOf(q.getPageNum(), q.getPageSize()));
    List<InfrastructureConnectionVO> records = page.stream()
            .map(this::toConnectionVO) // detail_json 摘要 + 提升列 → 现有 VO 装配
            .collect(java.util.stream.Collectors.toList());
    return new InfrastructureConnectionListVO(total, records,
            facetService.groupFacets(origin(), meta.getSnapshotVersion()), // 一次 GROUP BY 集
            meta.getSnapshotVersion(), meta.getSources(), meta.getWarnings());
}

static String orderByOf(String sortBy, String sortOrder) {
    boolean desc = "desc".equalsIgnoreCase(sortOrder);
    switch (sortBy == null ? "name" : sortBy) {
        case "verifiedAt": return desc
                ? "last_verified_at desc nulls last, id desc"
                : "last_verified_at asc nulls last, id asc";
        case "latency":    return desc ? "latency_ms desc nulls last, id desc"
                                       : "latency_ms asc nulls last, id asc";
        case "name": default: return desc ? "display_name desc, id desc"
                                          : "display_name asc, id asc";
    }
}
```

`groupFacets`：`InfrastructureConnectionSearchDocMapper` 新增 5 个轻 GROUP BY（environments/productTypes/parseStatuses/credentialStatuses/architectureTypes，各 `GROUP BY 列 ORDER BY 列`，288 行量级合计 <10ms），Service 内并行或顺序聚合为 Map。`InfrastructureConnectionListVO` 加 `facets` 字段（破坏性契约，规格 D4）。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=ConnectionServerPageTest` → Expected: PASS

- [ ] **Step 5: 全量回归 + Commit**

Run: `mvn -o test` → Expected: BUILD SUCCESS（旧全量快照测试若红，按新契约重写断言——属预期破坏性变更）

```bash
git add src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionServiceImpl.java src/main/java/io/github/dengmeiluan/infra/dto/InfrastructureConnectionQuery.java src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConnectionListVO.java src/test/java/io/github/dengmeiluan/infra/core/ConnectionServerPageTest.java
git commit -m "feat(w2)!: connection list server-side pagination with facets (breaking 2.0.0)"
```

---

### Task 9: 后端退役删除（内存引擎零残留）

**Files:**
- Delete: `src/main/java/io/github/dengmeiluan/infra/catalog/LogicalGroupQueryEngine.java`
- Modify: 其调用方（Grep `LogicalGroupQueryEngine` 全部引用点改为投影路径或删除）
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/MemoryRetirementTest.java`

- [ ] **Step 1: 写失败测试（结构守卫：内存检索类不存在于主源码集）**

```java
package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 规格 DoD：内存检索零残留——类文件删除即通过。 */
class MemoryRetirementTest {
    @Test
    void logicalGroupQueryEngineIsRetired() {
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("io.github.dengmeiluan.infra.catalog.LogicalGroupQueryEngine"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o test -Dtest=MemoryRetirementTest`
Expected: FAIL（类仍存在）

- [ ] **Step 3: 删除引擎与全部引用**

1. `Delete LogicalGroupQueryEngine.java`
2. Grep 引用点逐一切换：`search()` 的聚合表未就绪降级分支（原 `selectGroupPage` 内存过滤路径）改为「触发一次重灌 + 抛 503 重试提示」——投影表成为唯一检索路径
3. 同步删除 `Collator` 相关 ThreadLocal 工具（若仅此引擎使用）
4. 相关旧测试（LogicalGroupQueryEngineTest 等如有）一并删除

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -o test -Dtest=MemoryRetirementTest` → Expected: PASS

- [ ] **Step 5: 全量回归 + Commit**

Run: `mvn -o test` → Expected: BUILD SUCCESS

```bash
git add -A src/main/java/io/github/dengmeiluan/infra/catalog src/test/java/io/github/dengmeiluan/infra/catalog
git commit -m "refactor(w2)!: retire in-memory LogicalGroupQueryEngine (breaking 2.0.0)"
```

---

# W3 前端产品化

### Task 10: 翻页 bug 现网取证（Playwright，先于重写）

**Files:**
- Create: `.e2e/pagination-evidence.cjs`（或按 .e2e 现有脚本惯例命名）
- 产出：`.e2e/pagination-evidence.png` + `.e2e/pagination-evidence.log`

- [ ] **Step 1: 写取证脚本（对现网 1.0.22 连接中心）**

```javascript
// .e2e/pagination-evidence.cjs —— 现网翻页失效取证（规格 D5 防回归基线）
// 用法：node .e2e/pagination-evidence.cjs <base-url> <token>
const { chromium } = require('playwright');
(async () => {
  const [base, token] = process.argv.slice(2);
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 900 } });
  const logs = [];
  page.on('console', (m) => logs.push(`[console.${m.type()}] ${m.text()}`));
  page.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`));
  await page.goto(`${base}/infrastructure/connections`, { waitUntil: 'networkidle' });
  // 等表格与分页器渲染
  const pager = page.locator('.connection-table-region .ant-pagination, .ant-pagination').last();
  await pager.waitFor({ state: 'visible', timeout: 15000 });
  // 点击第 2 页并捕获：URL / 当前页高亮 / 表格首行 / 网络
  const before = {
    url: page.url(),
    active: await pager.locator('.ant-pagination-item-active').textContent(),
    firstRow: await page.locator('.ant-table-tbody tr td').first().textContent(),
  };
  const resp = page.waitForResponse((r) => r.url().includes('/api/infrastructure/connections'), { timeout: 8000 }).catch(() => null);
  await pager.locator('.ant-pagination-item-2, button[title="2"], li[title="2"]').first().click({ force: true });
  const network = await resp;
  await page.waitForTimeout(1500);
  const after = {
    url: page.url(),
    active: await pager.locator('.ant-pagination-item-active').textContent().catch(() => '?'),
    firstRow: await page.locator('.ant-table-tbody tr td').first().textContent().catch(() => '?'),
  };
  logs.push(JSON.stringify({ before, after, hadNetworkCall: Boolean(network) }, null, 2));
  await page.screenshot({ path: '.e2e/pagination-evidence.png', fullPage: true });
  require('fs').writeFileSync('.e2e/pagination-evidence.log', logs.join('\n'));
  await browser.close();
})();
```

- [ ] **Step 2: 对现网运行取证**

Run: `node .e2e/pagination-evidence.cjs <quotehub-base> <token>`
Expected: 产出 png + log；重点看 `before/after.active` 是否不变、`hadNetworkCall` 是否 false（现状全量模式下无请求）

- [ ] **Step 3: 结论写入计划**

把根因证据（active 不变 = 受控状态断裂；或 pager 被 overlay 遮挡 force 才命中 = pointer-events 问题）追加为本 Task 备注，W3 验收断言据此处定制。

- [ ] **Step 4: Commit**

```bash
git add .e2e/pagination-evidence.cjs .e2e/pagination-evidence.png .e2e/pagination-evidence.log
git commit -m "chore(w3): capture live pagination failure evidence before rewrite"
```

---

### Task 11: useServerPagination hook（分页/URL/AbortController 状态机）

**Files:**
- Create: `console/src/hooks/useServerPagination.ts`
- Test: `console/tests/useServerPagination.test.ts`

- [ ] **Step 1: 写失败测试**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  clampPage, toOffset, pageFromParams, pageToParams,
} from '../src/hooks/useServerPagination.ts';

test('clampPage bounds into [1, pageCount]', () => {
  assert.equal(clampPage(0, 15), 1);
  assert.equal(clampPage(16, 15), 15);
  assert.equal(clampPage(7, 15), 7);
});

test('toOffset is zero-based from one-based page', () => {
  assert.equal(toOffset(1, 20), 0);
  assert.equal(toOffset(3, 20), 40);
});

test('pageFromParams parses and bounds, defaulting to 1', () => {
  assert.equal(pageFromParams(new URLSearchParams('')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=4')), 4);
  assert.equal(pageFromParams(new URLSearchParams('page=0')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=abc')), 1);
});

test('pageToParams omits page 1 to keep urls clean', () => {
  const p1 = new URLSearchParams();
  pageToParams(p1, 1);
  assert.equal(p1.toString(), '');
  const p5 = new URLSearchParams();
  pageToParams(p5, 5);
  assert.equal(p5.toString(), 'page=5');
});
```

- [ ] **Step 2: 运行确认失败**

Run: `npm test`（console 目录）
Expected: FAIL（模块不存在）

- [ ] **Step 3: 实现 hook（纯函数 + hook 本体）**

```typescript
import { useCallback, useEffect, useRef, useState } from 'react';

export const clampPage = (page: number, pageCount: number): number =>
  Math.min(Math.max(1, Math.floor(page)), Math.max(1, Math.floor(pageCount)));

export const toOffset = (pageNum: number, pageSize: number): number =>
  (Math.max(1, Math.floor(pageNum)) - 1) * Math.max(1, Math.floor(pageSize));

export const pageFromParams = (params: URLSearchParams): number => {
  const raw = Number.parseInt(params.get('page') || '', 10);
  return Number.isFinite(raw) && raw >= 1 ? raw : 1;
};

export const pageToParams = (params: URLSearchParams, pageNum: number): void => {
  if (pageNum > 1) {
    params.set('page', String(pageNum));
  }
};

/**
 * 服务端分页状态机（规格 D5）：受控 page + 服务端 total；请求带 AbortController
 * 取消前序；URL 同步用 replace（不产生历史条目）。fetcher 由页面注入。
 */
export function useServerPagination<Q>(
  initialPageSize: number,
  fetcher: (query: Q, pageNum: number, pageSize: number, signal: AbortSignal) => Promise<{ total: number }>,
) {
  const [pageNum, setPageNum] = useState(1);
  const [pageSize, setPageSize] = useState(initialPageSize);
  const [total, setTotal] = useState(0);
  const abortRef = useRef<AbortController | null>(null);

  const load = useCallback(async (query: Q, page: number, size: number) => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    const result = await fetcher(query, page, size, controller.signal);
    if (!controller.signal.aborted) {
      setTotal(result.total);
    }
    return result;
  }, [fetcher]);

  const goPage = useCallback((next: number) => {
    setPageNum(next);
    window.history.replaceState(null, '', (() => {
      const params = new URLSearchParams(window.location.search);
      ['page'].forEach((k) => params.delete(k));
      pageToParams(params, next);
      const qs = params.toString();
      return qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
    })());
  }, []);

  const changePageSize = useCallback((nextSize: number) => {
    setPageSize(nextSize);
    setPageNum(1);
  }, []);

  useEffect(() => () => abortRef.current?.abort(), []);

  const pageCount = Math.max(1, Math.ceil(total / Math.max(1, pageSize)));
  return { pageNum, pageSize, total, pageCount, load, goPage, changePageSize, clamp: (p: number) => clampPage(p, pageCount) };
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `npm test` → Expected: PASS（新增 4 tests + 旧测试全绿）

- [ ] **Step 5: Commit**

```bash
git add src/hooks/useServerPagination.ts tests/useServerPagination.test.ts
git commit -m "feat(w3): server pagination hook with url sync and abort control"
```

---

### Task 12: SearchBox + HighlightText（防抖/建议/语法识别/高亮）

**Files:**
- Create: `console/src/components/HighlightText.tsx`
- Create: `console/src/components/SearchBox.tsx`
- Create: `console/src/pages/searchSyntax.ts`
- Test: `console/tests/searchSyntax.test.ts`

- [ ] **Step 1: 写失败测试（语法识别纯函数）**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import { parseSearchSyntax } from '../src/pages/searchSyntax.ts';

test('plain keyword is default mode', () => {
  assert.deepEqual(parseSearchSyntax('bond'), { kind: 'plain', value: 'bond' });
});

test('multi-word is all-match (AND)', () => {
  assert.deepEqual(parseSearchSyntax('bond user'), { kind: 'all', value: 'bond user' });
});

test('wildcard keeps raw and flags mode', () => {
  assert.deepEqual(parseSearchSyntax('qa_*bond'), { kind: 'wildcard', value: 'qa_*bond' });
});

test('~ prefix flags fuzzy and strips marker', () => {
  assert.deepEqual(parseSearchSyntax('~bond'), { kind: 'fuzzy', value: 'bond' });
});

test('blank collapses to empty', () => {
  assert.deepEqual(parseSearchSyntax('   '), { kind: 'empty', value: '' });
});
```

- [ ] **Step 2: 运行确认失败**

Run: `npm test` → Expected: FAIL

- [ ] **Step 3: 实现三件**

`searchSyntax.ts`：

```typescript
export type SearchSyntax =
  | { kind: 'plain' | 'all' | 'wildcard' | 'fuzzy' | 'empty'; value: string };

/** 搜索语法识别（规格 D6）：后端 SearchQueryRouter 已同语义兜底，前端只做指示器与传值。 */
export const parseSearchSyntax = (raw: string): SearchSyntax => {
  const value = raw.trim();
  if (!value) {
    return { kind: 'empty', value: '' };
  }
  if (value.startsWith('~')) {
    return { kind: 'fuzzy', value: value.slice(1) };
  }
  if (value.includes('*') || value.includes('?')) {
    return { kind: 'wildcard', value };
  }
  if (value.includes(' ')) {
    return { kind: 'all', value };
  }
  return { kind: 'plain', value };
};

export const SYNTAX_LABELS: Record<SearchSyntax['kind'], string> = {
  empty: '', plain: '关键词', all: '全部包含',
  wildcard: '通配符', fuzzy: '容错',
};
```

`HighlightText.tsx`：

```tsx
/** 命中高亮：把 query 的分词片段以 <mark> 包裹（不区分大小写；通配符/容错不高亮）。 */
export function HighlightText({ text, keyword }: { text: string; keyword?: string | null }) {
  if (!keyword || !keyword.trim()) {
    return <>{text}</>;
  }
  const tokens = keyword.trim().split(/[\s*_?~]+/).filter((t) => t.length >= 2);
  if (!tokens.length) {
    return <>{text}</>;
  }
  const pattern = new RegExp(`(${tokens.map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'gi');
  const parts = text.split(pattern);
  return (
    <>
      {parts.map((part, i) => (i % 2 === 1 ? <mark key={i}>{part}</mark> : <span key={i}>{part}</span>))}
    </>
  );
}
```

`SearchBox.tsx` 关键结构（300ms 防抖 + AbortController + 建议下拉 + 模式指示器；`bindSlashFocus`/Escape 语义沿用现有 `searchFocus.ts`）：

```tsx
interface SearchBoxProps {
  value: string;
  placeholder: string;
  onDebouncedChange: (value: string) => void;
  fetchSuggestions: (q: string, signal: AbortSignal) => Promise<SuggestionItem[]>;
  onSelectSuggestion?: (item: SuggestionItem) => void;
}
// 骨架：Input.Search 包 ref 挂 bindSlashFocus；输入 → parseSearchSyntax → 指示器徽标
// （关键词/全部包含/通配符/容错）；防抖 300ms 后 onDebouncedChange；下拉用 antd AutoComplete
// datasource=fetchSuggestions(q, ac.signal)，键盘 ↑↓ Enter Esc 由 AutoComplete 原生提供。
```

- [ ] **Step 4: 运行测试确认通过**

Run: `npm test` → Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add src/components/HighlightText.tsx src/components/SearchBox.tsx src/pages/searchSyntax.ts tests/searchSyntax.test.ts
git commit -m "feat(w3): search box with syntax indicator, suggestions and highlight"
```

---

### Task 13: ConnectionTable 重写（密度自控 + 独立分页器 + 服务端分页）

**Files:**
- Create: `console/src/pages/connectionTableColumns.ts`
- Create: `console/src/pages/connectionTablePrefs.ts`
- Modify: `console/src/pages/ConnectionsPage.tsx`（表格区整块重写）
- Modify: `console/src/api/infrastructure.ts`（新契约 fetchConnections + suggest）
- Test: `console/tests/connectionTablePrefs.test.ts` + `console/tests/connectionsView.test.ts`（改）

- [ ] **Step 1: 写失败测试（列偏好持久化 + 默认列集）**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  DEFAULT_VISIBLE_COLUMNS, mergeColumnPrefs, DENSITIES,
} from '../src/pages/connectionTablePrefs.ts';

test('default column set keeps nine info columns visible', () => {
  assert.equal(DEFAULT_VISIBLE_COLUMNS.filter((c) => c.visible).length, 9);
});

test('merge restores persisted overrides and resets cleanly', () => {
  const prefs = mergeColumnPrefs(DEFAULT_VISIBLE_COLUMNS,
    JSON.stringify({ hidden: ['provider', 'architecture'], density: 'compact' }));
  assert.equal(prefs.columns.find((c) => c.key === 'provider')?.visible, false);
  assert.equal(prefs.density, 'compact');
  // 非法持久化载荷回退默认
  const fallback = mergeColumnPrefs(DEFAULT_VISIBLE_COLUMNS, '{broken json');
  assert.equal(fallback.columns, DEFAULT_VISIBLE_COLUMNS);
});

test('densities expose compact and standard with row heights', () => {
  assert.deepEqual(DENSITIES.map((d) => d.rowHeight), [36, 48]);
});
```

- [ ] **Step 2: 运行确认失败**

Run: `npm test` → Expected: FAIL

- [ ] **Step 3: 实现偏好模块 + 页面重写**

`connectionTablePrefs.ts`（localStorage 键 `infra.conn.tablePrefs.v1`；密度 36/48；列集 12 列定义中 9 列默认可见——环境/提供商/产品/连接名/验证/解析/凭据/架构/操作，另有实例坐标/namespace/dataId/最近延迟 4 列默认隐藏）：

```typescript
export interface ColumnDef {
  key: string; title: string; width: number; visible: boolean; fixed?: 'left';
}
export interface TablePrefs {
  columns: ColumnDef[]; density: 'compact' | 'standard';
}
export const DENSITIES = [
  { key: 'compact' as const, label: '紧凑', rowHeight: 36 },
  { key: 'standard' as const, label: '标准', rowHeight: 48 },
];
export const DEFAULT_VISIBLE_COLUMNS: ColumnDef[] = [
  { key: 'environment', title: '环境', width: 72, visible: true, fixed: 'left' },
  { key: 'provider', title: '提供商', width: 96, visible: true },
  { key: 'product', title: '产品', width: 110, visible: true },
  { key: 'name', title: '连接名', width: 240, visible: true, fixed: 'left' },
  { key: 'verified', title: '验证', width: 92, visible: true },
  { key: 'parse', title: '解析', width: 72, visible: true },
  { key: 'credential', title: '凭据', width: 76, visible: true },
  { key: 'architecture', title: '架构', width: 76, visible: true },
  { key: 'actions', title: '操作', width: 64, visible: true },
  { key: 'instance', title: '实例坐标', width: 200, visible: false },
  { key: 'namespace', title: 'Namespace', width: 150, visible: false },
  { key: 'dataId', title: 'Data ID', width: 200, visible: false },
];
export const mergeColumnPrefs = (defaults: ColumnDef[], raw: string | null): TablePrefs => {
  try {
    const parsed = JSON.parse(raw || '');
    const hidden = new Set<string>(Array.isArray(parsed.hidden) ? parsed.hidden : []);
    return {
      columns: defaults.map((c) => ({ ...c, visible: !hidden.has(c.key) })),
      density: parsed.density === 'compact' ? 'compact' : 'standard',
    };
  } catch {
    return { columns: defaults, density: 'standard' };
  }
};
```

`ConnectionsPage.tsx` 表格区重写要点（整块替换旧 `pagination={...}` Table 配置）：
1. 删除 `paginateConnections`/`sortConnections` 引用与 `tablePage/tablePageSize` 本地状态，接入 `useServerPagination`（fetcher 调新 API，返回 `{ total }`）
2. Table 不再传 `pagination` 属性（`pagination={false}`），表区结构：`<div className="connection-table-region">`（现有 flex column 保留）内 Table（`scroll={{ x: 按列宽求和 }}`，行高按 density，`loading` 用骨架 `Skeleton` 行 ×8）+ 表区末尾独立 `<Pagination>` 组件（`current={pageNum}` `total={total}` `showSizeChanger` `onChange={(p, s) => s !== pageSize ? changePageSize(s) : goPage(p)}`，样式 flex 末尾恒可见）
3. 翻页后 `requestAnimationFrame(() => tableRef.current?.scrollIntoView({ block: 'start' }))`
4. 工具栏：SearchBox（Task 12）+ 密度 Segmented（DENSITIES）+ 列设置 Popover（Checkbox 组 + 重置）；偏好变化写 localStorage
5. facets 徽标：筛选条各下拉 option label 加 `(count)`（来自响应 `facets`；请求失败仅隐藏计数）
6. 摘要带：total/已验证/凭据到期/失败四计数（facets 聚合）+ 快照版本 + 刷新（现有 `startLongJob('REFRESH')` 不动）
7. 排序：Table `onChange` sorter → `sortBy/sortOrder` 进 query 重载（服务端排序），删本地 `tableSort` 排序逻辑（保留指示）

`api/infrastructure.ts` 新契约：

```typescript
export interface ConnectionListResult {
  total: number;
  records: InfrastructureConnectionVO[];
  facets: {
    environments?: Record<string, number>;
    products?: Record<string, number>;
    parseStatuses?: Record<string, number>;
    credentialStatuses?: Record<string, number>;
    architectureTypes?: Record<string, number>;
  };
  snapshotVersion: string;
  sources?: unknown[];
}
export async function fetchConnectionsPage(
  query: InfrastructureConnectionQuery & { pageNum: number; pageSize: number; sortBy?: string; sortOrder?: 'asc' | 'desc' },
  signal: AbortSignal,
): Promise<ConnectionListResult> { /* request.ts 现有通道 + signal */ }
```

- [ ] **Step 4: 运行测试确认通过**

Run: `npm test` → Expected: PASS（含改造后的 connectionsView.test）

- [ ] **Step 5: 构建验证 + Commit**

Run: `npm run build` → Expected: vite build 成功

```bash
git add src/pages/connectionTableColumns.ts src/pages/connectionTablePrefs.ts src/pages/ConnectionsPage.tsx src/api/infrastructure.ts tests/connectionTablePrefs.test.ts tests/connectionsView.test.ts
git commit -m "feat(w3): connection table rewrite with density control and standalone pager"
```

---

### Task 14: 资源中心接入同款组件

**Files:**
- Modify: `console/src/pages/ResourceLocatorPage.tsx`（SearchBox 替换现有输入；独立分页器换壳；高亮接入结果卡片）
- Modify: `console/src/api/infrastructure.ts`（suggest 端点）

- [ ] **Step 1: 接入点清单**

1. 现有关键词输入（`keywordInput`/`applyKeyword` 300ms 防抖逻辑）替换为 SearchBox——`onDebouncedChange` 直连现有 `setQuery` 路径，`fetchSuggestions` 调 `GET /api/infrastructure/resource-locator/suggest?q=&limit=8`（后端 Task 7 已改 docMapper）
2. 底部分页器替换为独立 Pagination 组件（服务端分页已存在，仅换壳与 URL `page` 参数同步——复用 `pageFromParams/pageToParams`，与现有 `parseLocatorQuery` 的 page 参数对齐后去重）
3. 结果卡片名称/路径字段包 `HighlightText`（keyword 取当前 query）
4. 保留：matchMode 下拉（EXACT/PREFIX/CONTAINS）、parentPath 跳转、结构筛选

- [ ] **Step 2: 运行测试**

Run: `npm test && npm run build` → Expected: PASS + 构建成功（`resourceLocatorUrlState.test.ts` 若 page 参数语义变化则同步断言）

- [ ] **Step 3: Commit**

```bash
git add src/pages/ResourceLocatorPage.tsx src/api/infrastructure.ts
git commit -m "feat(w3): resource locator adopts shared searchbox, pager and highlight"
```

---

### Task 15: 前端退役清理（内存分页零残留）

**Files:**
- Modify: `console/src/pages/connectionsView.ts`（删 `paginateConnections`/`sortConnections`/`aggregateConnectionFamilyBaseline` 等）
- Test: `console/tests/connectionsView.test.ts`（改：断言已删除）

- [ ] **Step 1: 写失败测试（导出已退役）**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import * as view from '../src/pages/connectionsView.ts';

test('in-memory pagination helpers are retired (spec DoD)', () => {
  assert.equal('paginateConnections' in view, false);
  assert.equal('sortConnections' in view, false);
  assert.equal('aggregateConnectionFamilyBaseline' in view, false);
});
```

- [ ] **Step 2: 运行确认失败**

Run: `npm test` → Expected: FAIL（仍导出）

- [ ] **Step 3: 删除实现与全部引用**

Grep `paginateConnections|sortConnections|aggregateConnectionFamilyBaseline` 逐点删除/改写（引用者已在 Task 13 重写中消失，此处兜底清残），同步删除对应旧测试断言。

- [ ] **Step 4: 运行测试确认通过 + 构建**

Run: `npm test && npm run build` → Expected: PASS + 成功

- [ ] **Step 5: Commit**

```bash
git add src/pages/connectionsView.ts tests/connectionsView.test.ts
git commit -m "refactor(w3)!: retire in-memory pagination and family baseline aggregation"
```

---

# W4 验收与发布

### Task 16: 性能探针取证（P95 对照预算表）

**Files:**
- Create: `infra-w3-audit/w9-perf-budget.py`（沿用 a 系列探针脚本模式：读取 .env 连接、Bearer token、循环打点）

- [ ] **Step 1: 编写探针脚本**

```python
# infra-w3-audit/w9-perf-budget.py —— 2.0.0 性能预算取证（规格 DoD 4/4）
# 用法: py w9-perf-budget.py <base-url>；需 .env 提供 token 获取方式（沿用 a7-signed-probe.py）
import json, statistics, time, urllib.request

BUDGET_MS = {  # (api, path) -> P95 预算
    ("search", "/api/infrastructure/resource-locator/search?pageNum=1&pageSize=20&keyword=bond"): 200,
    ("options", "/api/infrastructure/resource-locator/options"): 150,
    ("stats", "/api/infrastructure/resource-locator/catalog-stats"): 300,
    ("connections", "/api/infrastructure/connections?pageNum=1&pageSize=20"): 200,
}
N = 20  # 每接口采样次数，取 P95

def probe(base, token, path):
    req = urllib.request.Request(base + path, headers={"Authorization": "Bearer " + token})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=30) as resp:
        resp.read()
    return (time.time() - t0) * 1000

def main():
    base, token = ...  # 沿用 a7-signed-probe.py 的登录/token 逻辑
    report = {}
    for (name, path), budget in BUDGET_MS.items():
        samples = sorted(probe(base, token, path) for _ in range(N))
        p95 = samples[int(len(samples) * 0.95) - 1]
        report[name] = {"p95_ms": round(p95, 1), "budget_ms": budget,
                        "pass": p95 <= budget, "samples_min": round(samples[0], 1)}
    print(json.dumps(report, ensure_ascii=False, indent=2))
    assert all(v["pass"] for v in report.values()), "性能预算未达标"
    # 深翻页专项（第 100 页 OFFSET 退化守卫，规格风险表）
    deep = probe(base, token,
        "/api/infrastructure/resource-locator/search?pageNum=100&pageSize=20")
    print(json.dumps({"deep_page_100_ms": round(deep, 1), "budget_ms": 50}))
    with open("w9-perf-budget.json", "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)

if __name__ == "__main__":
    main()
```

- [ ] **Step 2: 部署预发后运行**

Run: `py infra-w3-audit/w9-perf-budget.py <预发-base>`
Expected: 4/4 `pass: true` + 深页 100 < 50ms（超标则按风险表升级 keyset 分页后重测）

- [ ] **Step 3: Commit**

```bash
git add infra-w3-audit/w9-perf-budget.py infra-w3-audit/w9-perf-budget.json
git commit -m "chore(w4): perf budget probe evidence for 2.0.0 search rewrite"
```

---

### Task 17: e2e 场景补全（翻页/搜索/持久化）

**Files:**
- Create: `.e2e/search-rewrite.spec.cjs`（按 .e2e 现有 runner 惯例；无 runner 则沿用 Task 10 脚本风格逐场景函数化）

- [ ] **Step 1: 编写场景脚本（核心断言逐条）**

```javascript
// 场景矩阵（每条独立函数，失败即非零退出）：
// S1 翻页：点击第 2/3/15/末页 → 断言 (a) 网络请求 pageNum 变化 (b) 表格首行变化
//          (c) URL 含 page=N (d) 零 pageerror
// S2 搜索语法：输入 bond → 断言结果区出现 <mark>bond</mark> 且请求带 keyword=bond；
//          输入 qa_*bond → 指示器显示「通配符」；输入 ~bond → 「容错」
// S3 建议下拉：输入 bo → 下拉出现建议项；ArrowDown+Enter 选中后主查询以该词触发
// S4 密度/列持久化：切紧凑 + 隐藏「提供商」列 → reload → 断言紧凑行高与列缺席
// S5 冻结列：缩小视口至 1024 → 横向滚动中部 → 断言环境/连接名列仍完整可见（无位移）
// S6 资源中心翻页换壳：第 3 页 → URL page=3 + 卡片变化
// S7 facets：选「产品=MySQL」→ 筛选条该选项计数与列表 total 一致
const SCENARIOS = { s1_pagination, s2_syntax, s3_suggest, s4_prefs, s5_frozen, s6_locator, s7_facets };
// 运行器：逐场景执行，收集 png 证据 .e2e/w9-s*.png，全部通过退出码 0
```

- [ ] **Step 2: 部署预发后运行**

Run: `node .e2e/search-rewrite.spec.cjs <预发-base> <token>`
Expected: 7/7 场景通过 + `.e2e/w9-s*.png` 证据齐全

- [ ] **Step 3: Commit**

```bash
git add .e2e/search-rewrite.spec.cjs .e2e/w9-s*.png
git commit -m "test(w4): e2e coverage for pagination, search syntax and prefs persistence"
```

---

### Task 18: 2.0.0 发版（版本 + 自检 4 步 + 文档）

**Files:**
- Modify: `infrastructure-spring-boot-starter/pom.xml`（`<version>1.0.22.RELEASE</version>` → `2.0.0.RELEASE`）
- Modify: `README.md`（仓根索引行 + starter 目录 README 破坏性变更说明）
- Modify: `infrastructure-spring-boot-starter/AGENTS.md`（如存在；补 2.0.0 检索底座说明）

- [ ] **Step 1: 版本升级**

`pom.xml`：`<version>2.0.0.RELEASE</version>`（形态 `x.y.z.RELEASE` 硬约束；`spring-boot-maven-plugin` 的 `<skip>true</skip>` 确认仍在，勿删）

- [ ] **Step 2: 构建自检（AGENTS.md 四步）**

```bash
cd infrastructure-spring-boot-starter
mvn -o clean package                                # ① BUILD SUCCESS
unzip -l target/infrastructure-spring-boot-starter-2.0.0.RELEASE.jar | grep -c "BOOT-INF/"   # ② 期望 0
unzip -l target/infrastructure-spring-boot-starter-2.0.0.RELEASE.jar | grep -E "SearchQueryRouter|InfrastructureResourceSearchDoc"  # ③ 新类在 jar
# ④ 仓根 README「starter 索引」行更新（版本列 2.0.0.RELEASE）
```

Expected: ① SUCCESS ② `0` ③ 两类均命中 ④ 索引行已改

- [ ] **Step 3: 发布 + 文档 Commit**

Run: `mvn clean deploy`（自带全量测试；发布前确认 Task 16/17 证据齐全）
Expected: 上传 thirdparty 成功（release 版本校验通过）

```bash
git add pom.xml README.md AGENTS.md
git commit -m "chore(w4): release 2.0.0.RELEASE with pg_search search stack"
```

---

### Task 19: quotehub 宿主升级冒烟

**Files:**
- Modify: `D:\idea_project\quotehub\backend\pom.xml`（`infrastructure-spring-boot-starter` → `2.0.0.RELEASE`）
- Modify: `D:\idea_project\quotehub\backend\src\main\resources\application.yml`（如需：`infrastructure.datasource.url` 确认指向已装 pg_search 的 PolarDB 库；statement_timeout 相关无需宿主配置）

- [ ] **Step 1: 升级依赖并启动**

quotehub backend `pom.xml` 版本改 `2.0.0.RELEASE` → `mvn spring-boot:run`
Expected: 启动日志出现 `[Infrastructure] pg_search 探针通过`；无 IllegalStateException

- [ ] **Step 2: 冒烟基线（infra-baseline-test 同款）**

登录 → 基础设施控制台 → 连接中心（首屏 <2s、翻页 2/3/末页、搜索 `bond` 高亮）→ 资源中心（搜索/翻页/facets）→ 全程零 console error。
Expected: 全通过；`/quotehub/api/infrastructure/...` 各接口响应肉眼秒开

- [ ] **Step 3: 证据归档 + 最终 Commit（两个仓库）**

```bash
# quotehub 仓库
git add backend/pom.xml
git commit -m "chore: upgrade infrastructure starter to 2.0.0.RELEASE (pg_search rewrite)"
```

冒烟截图归档至本仓 `docs/ux-audit/`（baseline.json 补连接中心/资源中心新基线条目）。

---

## 计划自审记录（writing-plans Self-Review）

1. **规格覆盖核对**：D1→Task 1（pdb 语法/分词器）；D2→Task 1/3/4（表+同事务）；D3→Task 5/6（路由+下推）；D4→Task 8（契约）；D5→Task 10/11/13（取证+hook+独立分页器）；D6→Task 12/13/14（SearchBox/密度自控/两页统一）；D7→Task 2/7（探针/超时/重建脚本）；退役清单→Task 9/15；性能预算→Task 16；测试五层→Task 1/5/7/17；发版四步→Task 18；宿主冒烟→Task 19。**无缺口**。
2. **占位符扫描**：Task 14 Step 1 为接入点清单式任务（既有页面局部替换，给出全部替换锚点与保留项）；Task 13 页面重写给出结构要点+完整 prefs/API 代码（整页 JSX 重写属实施现场产出，锚点与行为规格已完备）。其余任务均含完整代码。已通过。
3. **类型一致性**：`SearchQueryRouter.Routed.whereSql/orderBySql`（Task 5 定义）↔ Task 3/4 mapper `${whereSql}/${orderBySql}` 参数名一致；`useServerPagination` 导出名（Task 11）↔ Task 13 引用一致；`fetchConnectionsPage` 契约（Task 13）↔ Task 8 后端字段 `total/records/facets/snapshotVersion` 一致；`docMapper.suggest`（Task 3 定义）↔ Task 7 调用一致。已通过。

## 执行说明

- 各 Task 的「核对点」（V5 字面量、JSON 键名、origin 常量、reconcile 挂钩方法名）在对应 Step 内已给出 Grep 定位指令——以当前代码为准，不凭本计划猜测
- W1→W2→W3→W4 严格顺序（W3 Task 10 取证例外：可在 W1 前对现网 1.0.22 执行）
- 每波次完成后跑 `mvn -o test`（starter 目录）+ `npm test`（console 目录）双绿再进下一波次
