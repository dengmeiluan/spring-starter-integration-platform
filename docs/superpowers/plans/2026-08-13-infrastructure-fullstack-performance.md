# 基础设施板块全链路性能优化实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 资源目录检索从 25-35s 全表扫降为内存毫秒级（汇总快照+内存检索），扫描链治理到产线 512MB 堆安全（批量元信息/内存预算/退避/时长预算），使用视角 U1 中文 label + U2 prod 呈现闭环，全部本地 83 万行实测验收后才发 1.0.4。

**Architecture:** 新表 `infra_resource_logical_group`（归组入库时算好）+ 内存快照（启动/失效重载）+ 全内存投影（搜索/筛选/排序/分页/options/stats/suggest）；reconcile 事务内双写；快照超上限/未就绪自动降级回现有 SQL 路径。扫描治理四件套（批量元信息带降级链/投影+分批 IN/指数退避/单源时长预算）。

**Tech Stack:** Java 8 + Spring Boot 2.3/2.7 + MyBatis（XML mapper）+ MySQL 8.0.18 + JUnit 4.13.2 + Mockito；前端 React+TS（仅 U1 label 映射）。

**Spec:** `docs/superpowers/specs/2026-08-13-infrastructure-fullstack-performance-design.md`

**纪律：** ① 仓根无 pom，Maven 命令必须 `cd infrastructure-spring-boot-starter`；② 后端测试命令 `mvn -o test -Dtest=<Class>`，全量 `mvn -o clean test`，输出 `Out-File` 落盘 + `exit=$LASTEXITCODE` 权威；③ 前端 `cd console && node --test tests/<file>`，全量 `npm test`；④ PowerShell 用 `;` 不用 `&&`；⑤ TDD：先写失败测试→跑红→实现→跑绿→相邻套件无回退。

**基线（不许回退）：** 后端 2394 绿 / 前端 533 绿 / tsc 绿。

---

## W1 汇总表地基

### Task 1: V4 schema——汇总表 + scan_state 退避列

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/resources/infra-schema/V4__logical_group_and_scan_backoff.sql`

- [ ] **Step 1: 写 V4 迁移 SQL**

```sql
-- ============================================================================
-- V4__logical_group_and_scan_backoff.sql
-- ① infra_resource_logical_group：逻辑资源组汇总表（一组一行），归组/派生状态在
--    reconcile 入库时算好，检索侧全量加载进内存投影，替代每次搜索的全表扫+GROUP BY。
-- ② infra_resource_scan_state 增 next_attempt_after/consecutive_failures：失败来源
--    指数退避（调度器跳过未到期来源）。
-- 幂等设计：CREATE TABLE IF NOT EXISTS / ADD COLUMN IF NOT EXISTS 不存在时用存储过程判存。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_resource_logical_group (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    catalog_origin VARCHAR(16) NOT NULL COMMENT '目录来源标识（REAL/E2E）',
    logical_identity CHAR(64) NOT NULL COMMENT '逻辑身份键（= catalog.logical_identity）',
    resource_name VARCHAR(512) NOT NULL COMMENT '代表物理资源名（组内 min）',
    logical_resource_name VARCHAR(512) NULL COMMENT '逻辑资源名（组内 min，可空）',
    product_type VARCHAR(64) NOT NULL COMMENT '产品类型',
    resource_type VARCHAR(64) NOT NULL COMMENT '资源类型',
    provider_type VARCHAR(32) NOT NULL COMMENT '提供商类型',
    environments VARCHAR(128) NOT NULL DEFAULT '' COMMENT '组内环境集合（dev/qa/uat/prod 固定序去重 CSV）',
    member_count INT NOT NULL DEFAULT 0 COMMENT '活跃物理成员数',
    instance_count INT NOT NULL DEFAULT 0 COMMENT '涉及实例数（distinct instance_id）',
    database_count INT NOT NULL DEFAULT 0 COMMENT '涉及库/命名空间数（distinct parent_path）',
    structure_status VARCHAR(32) NOT NULL DEFAULT 'NOT_APPLICABLE'
        COMMENT '派生结构状态（NOT_APPLICABLE/UNFINGERPRINTED/STRUCTURE_DRIFT/CONSISTENT）',
    shard_pattern VARCHAR(32) NULL COMMENT '聚合分片模式（组内 min）',
    physical_shard_count INT NOT NULL DEFAULT 0 COMMENT '分片成员数（shard_pattern 非空计数）',
    parent_path_sample VARCHAR(1024) NULL COMMENT '代表父路径（组内 min）',
    first_seen_at DATETIME NULL COMMENT '组内最早发现',
    last_seen_at DATETIME NULL COMMENT '组内最近发现',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_logical_group_origin_identity (catalog_origin, logical_identity),
    KEY idx_infra_logical_group_load (catalog_origin, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Infrastructure logical resource group rollup (memory-search snapshot source)';

-- 退避列：MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，用 information_schema 判存存储过程
DROP PROCEDURE IF EXISTS infra_v4_add_column;
CREATE PROCEDURE infra_v4_add_column()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = 'infra_resource_scan_state'
                   AND COLUMN_NAME = 'consecutive_failures') THEN
        ALTER TABLE infra_resource_scan_state
            ADD COLUMN consecutive_failures INT NOT NULL DEFAULT 0 COMMENT '连续失败次数（退避依据）',
            ADD COLUMN next_attempt_after DATETIME NULL COMMENT '退避期：早于此时间不调度';
    END IF;
END;
CALL infra_v4_add_column();
DROP PROCEDURE infra_v4_add_column;
```

- [ ] **Step 2: 本地 dev 库执行并验证**

Run: `cd d:\idea_project\spring-starter-integration-platform; python infra-w3-audit\apply-v4.py`（新建该脚本：pymysql 连 dev_quotehub，逐语句执行 V4——注意存储过程语句需单独 execute，delimiter 语义在驱动层用单语句执行即可）
Expected: `infra_resource_logical_group` 建出；scan_state 多出两列；重复执行第二次无报错（幂等）。

- [ ] **Step 3: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/resources/infra-schema/V4__logical_group_and_scan_backoff.sql infra-w3-audit/apply-v4.py
git commit -m "feat(infra): V4 logical_group rollup table + scan backoff columns"
```

### Task 2: 汇总表实体 + Mapper

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureResourceLogicalGroup.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureResourceLogicalGroupMapper.java`
- Create: `infrastructure-spring-boot-starter/src/main/resources/mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/LogicalGroupRollupTest.java`

- [ ] **Step 1: 写实体（失败测试先行——先写 LogicalGroupRollupTest 的派生规则测试，见 Task 3 Step 1 合并跑一次红）**

实体（Lombok 与既有实体同风格——检查 `InfrastructureResourceCatalog.java` 用 `@Data` 还是手写，跟随之）：

```java
package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import java.time.LocalDateTime;

/** infra_resource_logical_group 行：逻辑资源组汇总（reconcile 时增量维护）。 */
@Data
public class InfrastructureResourceLogicalGroup {
    private Long id;
    private String catalogOrigin;
    private String logicalIdentity;
    private String resourceName;
    private String logicalResourceName;
    private String productType;
    private String resourceType;
    private String providerType;
    private String environments;
    private Integer memberCount;
    private Integer instanceCount;
    private Integer databaseCount;
    private String structureStatus;
    private String shardPattern;
    private Integer physicalShardCount;
    private String parentPathSample;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
```

先确认实体风格：`grep -l "@Data" src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureResourceCatalog.java`——若非 Lombok 则手写 getter/setter。

- [ ] **Step 2: Mapper 接口 + XML**

接口方法（精确签名）：
```java
package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface InfrastructureResourceLogicalGroupMapper {
    List<InfrastructureResourceLogicalGroup> selectAllByOrigin(@Param("origin") String origin);
    InfrastructureResourceLogicalGroup selectByIdentity(@Param("origin") String origin,
                                                        @Param("logicalIdentity") String logicalIdentity);
    int upsert(InfrastructureResourceLogicalGroup group);
    int deleteByIdentity(@Param("origin") String origin, @Param("logicalIdentity") String logicalIdentity);
    long countByOrigin(@Param("origin") String origin);
    int deleteAllByOrigin(@Param("origin") String origin);
}
```

XML（`mapper/infrastructure/InfrastructureResourceLogicalGroupMapper.xml`）：upsert 用 `INSERT ... ON DUPLICATE KEY UPDATE`（唯一键 uk_infra_logical_group_origin_identity）；selectAllByOrigin 按 `catalog_origin = #{origin} ORDER BY id ASC` 全量（快照加载）；列映射按实体驼峰 ↔ 下划线。

- [ ] **Step 3: 跑红确认**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=LogicalGroupRollupTest 2>&1 | Out-File -Encoding utf8 ..\infra-w3-audit\w1-red.log; echo exit=$LASTEXITCODE`
Expected: exit=1，编译错误（类不存在）= 合法红。

- [ ] **Step 4: 实现跑绿**（Task 3 的维护服务完成后此测试转绿；本步只保证编译过+CRUD 冒烟）

- [ ] **Step 5: 提交** `git add ... && git commit -m "feat(infra): logical group entity + mapper"`

### Task 3: LogicalGroupMaintenanceService——聚合派生规则（TDD 核心）

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/LogicalGroupMaintenanceService.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/LogicalGroupRollupTest.java`

派生规则（与现有 `StructureStatusExpression` + selectGroupPage 的 min/max 聚合**逐字对齐**）：
- resource_name/logical_resource_name/parent_path/provider_type/product_type/resource_type/shard_pattern 取组内 **min**（与 selectGroupPage 相同）
- first_seen_at 组内 min、last_seen_at 组内 max
- structure_status：`NOT_APPLICABLE`（组内无 TABLE 类型成员）→ `UNFINGERPRINTED`（有 TABLE 且任一 structure_fingerprint 为 null）→ `STRUCTURE_DRIFT`（distinct fingerprint > 1）→ `CONSISTENT`
- environments：组内 distinct environment 按固定序 `dev,qa,uat,prod` 排序去重 CSV（其他值排最后按字典序）
- member_count=活跃成员数；instance_count=distinct instance_id；database_count=distinct parent_path；physical_shard_count=shard_pattern 非空成员数

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.catalog;

// 派生规则与现有 SQL StructureStatusExpression 等价的断言锁
public class LogicalGroupRollupTest {
    // 测试 1：纯 TABLE 组、全部有 fingerprint 且相同 → CONSISTENT
    // 测试 2：TABLE 组、任一 fingerprint null → UNFINGERPRINTED
    // 测试 3：TABLE 组、两个不同 fingerprint → STRUCTURE_DRIFT
    // 测试 4：纯 KAFKA TOPIC 组（无 TABLE）→ NOT_APPLICABLE
    // 测试 5：environments 输入 ["uat","qa","prod","qa"] → "qa,uat,prod"（固定序去重）
    // 测试 6：member/instance/database/shard 计数正确
    // 测试 7：代表名取 min（["orders_2","orders_10","orders_1"] → "orders_1" 字典序 min）
}
```

每个测试构造 `List<InfrastructureResourceCatalog>`（用现有测试的 `existing(...)` 夹具模式——参考 `InfrastructureResourceCatalogServiceImplTest.java` L80-90），调 `LogicalGroupMaintenanceService.rollup(origin, identity, members)` 静态纯函数断言输出行字段。

- [ ] **Step 2: 跑红**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=LogicalGroupRollupTest 2>&1 | Out-File -Encoding utf8 ..\infra-w3-audit\w1-t3-red.log; echo exit=$LASTEXITCODE`
Expected: exit=1（类不存在）。

- [ ] **Step 3: 实现 LogicalGroupMaintenanceService**

```java
package io.github.dengmeiluan.infra.catalog;

// 关键结构（完整实现按派生规则填充）：
public class LogicalGroupMaintenanceService {
    private static final List<String> ENVIRONMENT_ORDER =
            Arrays.asList("dev", "qa", "uat", "prod");

    // 纯函数：从活跃成员行聚合出汇总行（无 DB 依赖，可单测）
    public static InfrastructureResourceLogicalGroup rollup(
            String origin, String identity, List<InfrastructureResourceCatalog> members) { ... }

    // DB 维护：按 identity 集合重算（成员空→delete；否则 upsert）
    public void refreshIdentities(String origin, Set<String> identities) { ... }

    // 全量重建：清 origin 全量 + 分批从 catalog 聚合重插
    public long rebuildAll(String origin) { ... }
}
```

实现要点：refreshIdentities 用 `catalogMapper.selectActiveByLogicalIdentities(origin, identities)`（**新 mapper 方法**：`WHERE catalog_origin=#{origin} AND active=1 AND logical_identity IN (...)`，identities 超 500 分批）取成员 → rollup → upsert/delete。

- [ ] **Step 4: 跑绿 + InfrastructureResourceCatalogServiceImplTest 无回退**

Run: `mvn -o test -Dtest=LogicalGroupRollupTest,InfrastructureResourceCatalogServiceImplTest ...`
Expected: 全绿。

- [ ] **Step 5: 变异验证**：临时把 rollup 的 structure_status 规则改错一处（如 DRIFT/CONSISTENT 颠倒）→ 测试必须红 → 还原。

- [ ] **Step 6: 提交** `git commit -m "feat(infra): logical group rollup maintenance with derivation rules"`

### Task 4: reconcile 双写接入

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceCatalogServiceImpl.java`（reconcile 方法 L84-135 区）
- Test: `InfrastructureResourceCatalogServiceImplTest.java`（加双写断言）

- [ ] **Step 1: 失败测试**——reconcile(SUCCESS) 后验证 maintenanceService.refreshIdentities 被调且 identities 含 incoming+missing 的 identity；PARTIAL 只含 incoming 的；FAILED 不调。

现有测试构造点是 7 参（L74-76 等 3 处）——改造方案：加第 8 参 `LogicalGroupMaintenanceService`，**保留 7 参构造器委托传 noop 静态实例**（旧测试零改动）；新测试用 8 参传 mock。

```java
// 测试片段
LogicalGroupMaintenanceService maintenance = mock(LogicalGroupMaintenanceService.class);
service = new InfrastructureResourceCatalogServiceImpl(
        catalogMapper, scanStateMapper, identityValidator, safeValidator,
        keyFactory, objectMapper, runtime, maintenance);
service.reconcile(source, successBatch);  // incoming 2 行 + missing 1 行
ArgumentCaptor<Set<String>> captor = ArgumentCaptor.forClass(Set.class);
verify(maintenance).refreshIdentities(eq("REAL"), captor.capture());
assertTrue(captor.getValue().containsAll(Arrays.asList("identity-a", "identity-b", "identity-old")));
```

（identity 从哪来：incoming 行的 `logicalIdentity` 由 catalog 实体 getLogicalIdentity()——**注意**：该列是 GENERATED 列（coalesce(logical_family_key, resource_key)），Java 侧未持久化前没有值——用 `keyFactory`/同样规则在 Java 侧算：`logical_family_key != null ? logical_family_key : resource_key`。）

- [ ] **Step 2: 跑红**（构造器不存在/方法不存在）

- [ ] **Step 3: 实现**——reconcile 末尾（scanStateMapper.upsert 之前）：

```java
// 汇总表双写（V4）：涉及 identity = 本次 incoming + missing 行的 identity 集合
if (logicalGroupMaintenance != null) {
    Set<String> touched = new LinkedHashSet<>();
    for (InfrastructureResourceCatalog row : incoming) {
        touched.add(logicalIdentityOf(row));
    }
    for (InfrastructureResourceCatalog row : activeRows) {   // PARTIAL 时无 activeRows 查询，仅 incoming
        touched.add(logicalIdentityOf(row));
    }
    logicalGroupMaintenance.refreshIdentities(runtime.origin().name(), touched);
}
```

注意现状：PARTIAL 分支在 L99-102 提前 return（不做 missing 标记）——双写也要分两支：PARTIAL 只刷 incoming identities；SUCCESS 刷 incoming+activeRows（含 missing）。FAILED（L88-91）不刷。

`logicalIdentityOf(row)`：`row.getLogicalFamilyKey() != null ? row.getLogicalFamilyKey() : row.getResourceKey()`（与 GENERATED 列规则一致）。

- [ ] **Step 4: 跑绿 + catalog 全套件** `mvn -o test -Dtest="io.github.dengmeiluan.infra.catalog.**"`

- [ ] **Step 5: 变异验证**：删掉双写调用 → 新测试必须红 → 还原。

- [ ] **Step 6: 提交** `git commit -m "feat(infra): reconcile dual-writes logical group rollup"`

### Task 5: 回填与本地 83 万行实测

**Files:**
- Create: `infra-w3-audit/v4-backfill.py`

- [ ] **Step 1: 回填脚本**——调 `LogicalGroupMaintenanceService.rebuildAll` 的 SQL 等价物（先纯 SQL 版：分批 `INSERT ... SELECT GROUP BY`）：

```python
# 分批（按 product_type）回填，每批打印耗时与行数；幂等（先 deleteAllByOrigin）
# 分批阈值：单批预计 <2min；83 万行全量预计 5-10 批
```

回填 SQL（核心）：

```sql
INSERT INTO infra_resource_logical_group
  (catalog_origin, logical_identity, resource_name, logical_resource_name,
   product_type, resource_type, provider_type, environments,
   member_count, instance_count, database_count, structure_status,
   shard_pattern, physical_shard_count, parent_path_sample, first_seen_at, last_seen_at)
SELECT catalog_origin, logical_identity,
       MIN(resource_name), MIN(logical_resource_name),
       MIN(product_type), MIN(resource_type), MIN(provider_type),
       /* environments 固定序 CSV 在 SQL 层用 GROUP_CONCAT+FIELD 排序 */
       (SELECT GROUP_CONCAT(e ORDER BY FIELD(e,'dev','qa','uat','prod'), e SEPARATOR ',')
        FROM (SELECT DISTINCT environment e FROM infra_resource_catalog c2
              WHERE c2.catalog_origin=c.catalog_origin AND c2.active=1
              AND c2.logical_identity=c.logical_identity) t) AS environments,
       ...
```

**注意**：SQL 层派生 environments 太绕——**决策：回填走 Java 路径**（rebuildAll 调 rollup 纯函数），保证派生规则只有一份实现（DRY）。回填脚本改为：起一个一次性 Java 入口？不——更简单：回填由**应用启动时的行数校验自动触发**（D2 设计：不一致即后台重建）。本地验证 = 部署含 W1 代码的本地 quotehub → 启动后自动重建 → 观察时长与结果。Step 2 依此改写。

- [ ] **Step 2: 本地实测回填**——本地 quotehub 重启后观察 `rebuildAll` 日志（开始/结束/行数/耗时），DB 验证汇总表行数 = catalog distinct identity 数：

```python
# v4-backfill-verify.py
# SELECT COUNT(*) FROM infra_resource_logical_group; vs
# SELECT COUNT(DISTINCT logical_identity) FROM infra_resource_catalog WHERE active=1 AND catalog_origin='REAL';
# 两者必须相等；回填耗时从日志取
```

Expected: 行数相等；83 万行回填耗时落盘记录（R3 风险实测点；超 5min 则改分批）。

- [ ] **Step 3: 提交** `git commit -m "test(infra): V4 backfill verification evidence"`

---

## W2 内存检索切换（含 U1 中文 label）

### Task 6: LogicalGroupSnapshotStore

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/LogicalGroupSnapshotStore.java`
- Test: `.../catalog/LogicalGroupSnapshotStoreTest.java`

职责：启动加载 + `loadIfStale(version)` 版本重载 + 行数上限守卫（默认 20 万，超出返回 empty → 触发降级）+ 监听器（reconcile 双写后 bump 版本）。

- [ ] **Step 1: 失败测试**

```java
// 1. 加载正常：mapper 返回 3 行 → snapshot.size()==3, version 递增
// 2. 行数超上限：maxGroups=2 时 3 行 → isPresent()==false（降级信号）+ WARN 日志
// 3. 失效重载：bumpVersion() 后 getSnapshot() 触发重新 selectAll
// 4. mapper 异常 → 保留旧快照（stale-while-error），记 ERROR
```

- [ ] **Step 2-6**: 跑红→实现→跑绿→变异（删上限守卫看测试红）→提交
  `git commit -m "feat(infra): logical group snapshot store with size guard"`

实现骨架：

```java
@Component
public class LogicalGroupSnapshotStore {
    public static final class Snapshot {
        private final long version;
        private final List<InfrastructureResourceLogicalGroup> groups;  // 不可变
        private final Instant loadedAt;
        // getters
    }
    // getSnapshot()：double-check 锁；version 变化或首次才 selectAllByOrigin
    // 上限：groups.size() > maxGroups → log.warn + 返回 Optional.empty()
}
```

### Task 7: LogicalGroupQueryEngine——内存过滤/搜索/排序/分页

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/LogicalGroupQueryEngine.java`
- Test: `.../catalog/LogicalGroupQueryEngineTest.java`

- [ ] **Step 1: 失败测试**（语义对齐现有 SQL——每个断言对应 ScopeWhere/SearchWhere/order by 的一条）：

```java
// 过滤：environments 命中组（CSV 包含）、productTypes、resourceTypes、structureStatuses
// 关键词三模式：EXACT（三字段等值其一）、PREFIX（startsWith 其一）、CONTAINS（contains 其一，大小写——
//   现有 SQL LIKE 在 utf8mb4_unicode_ci 下大小写不敏感！Java contains 默认敏感——
//   必须 lowerCase 双侧再 contains，与 DB collation 对齐）
// 排序：COALESCE(logical_resource_name, resource_name), product_type, resource_type, parent_path_sample
// 分页：offset/pageSize；total=过滤后全量 size（与 countGroups 同语义：权限前）
// null 安全：logicalResourceName null 时 COALESCE 到 resourceName
```

**大小写关键**：DB `utf8mb4_unicode_ci` 的 LIKE 是大小写不敏感的——Java 侧必须 `toLowerCase(Locale.ROOT)` 双侧后匹配，否则对拍锁会抓到漂移。

- [ ] **Step 2-6**: 红→实现→绿→变异（大小写处理删掉必须红）→提交
  `git commit -m "feat(infra): in-memory logical group query engine"`

### Task 8: 权限 location 内存匹配（当前页成员惰性加载）

**Files:**
- Modify: `InfrastructureResourceLocatorServiceImpl.java`（authorizedGroupLocations 复用——它已按 identity 查成员行并过滤，**直接复用不改**）
- Test: 对拍锁覆盖（Task 10）

决策落锤：内存引擎输出「当前页 20 组」后，**沿用现有 `authorizedGroupLocations(summary, ...)`**（按 identity 走 `idx_infra_resource_logical_identity` 索引查成员行，20 次主键级查询 ≈ 毫秒）做权限过滤 + `toGroup(locations)` 拼装。需要 summary 对象从 `InfrastructureResourceCatalog` 换成组行——`authorizedGroupLocations` 的入参是 catalog summary 行，只用其 logicalFamilyKey/resourceKey。适配：引擎返回组行 → 构造一个**最小 catalog 形 summary**（只填 resource_key/logical_family_key 等授权方法读取的字段）传入复用方法，零语义改动。

- [ ] **Step 1: 失败测试**——组行→最小 summary 适配器：`logicalFamilyKey/resourceKey` 正确映射（resourceKey 用组行的 logical_identity？——**注意**：现有 selectGroupPage 的 resource_key 是 `min(resource_key)`，authorizedGroupLocations 内部若用它做 selectByResourceKey 则必须保持 min 语义。读 authorizedGroupLocations 实现确认它读 summary 的哪些字段，适配器按字段填充）。
- [ ] **Step 2-6**: 红→实现→绿→变异→提交 `git commit -m "feat(infra): page-level member auth reuse for memory search"`

### Task 9: locator service 切换 + 降级开关

**Files:**
- Modify: `InfrastructureResourceLocatorServiceImpl.java`（search L~220-265、options、catalogStats、suggest、catalogUpdatedAt）
- Modify: `InfrastructureModuleProperties.java`（ResourceCatalog 增 `memorySearchEnabled=true`、`memorySearchMaxGroups=200_000`）

- [ ] **Step 1: 失败测试**——`InfrastructureResourceLocatorServiceImplTest` 新增：
  - 快照就绪时 search 走 SnapshotStore（catalogMapper.selectGroupPage **never()** 被调）
  - 快照 empty（超上限/未就绪）→ 回退 selectGroupPage 路径
  - `memorySearchEnabled=false` → 回退 SQL 路径
- [ ] **Step 2-6**: 红→实现→绿（全 catalog 套件）→变异（删降级分支）→提交
  `git commit -m "feat(infra): resource locator memory-search with SQL fallback"`

切换点清单（逐一改）：`search`（PageResult 组装）、`countGroups` 消除（total 来自引擎）、`options`（environments/productTypes/resourceTypes/refreshSources 从快照聚合）、`catalogStats`（totals/typeCounts 从快照聚合）、`suggest`（prefix/contains 两阶段内存版，排序 memberCount desc, name asc 不变）、`catalogUpdatedAt`（快照内 max last_seen_at）。

### Task 10: 对拍锁（ golden 矩阵 + fuzz ）

**Files:**
- Test: `.../catalog/MemorySearchParityTest.java`

- [ ] **Step 1: 写对拍测试**——同一 query 对象走两路：`legacySql(...)`（直接调 catalogMapper 现有方法组装的旧路径）vs `memoryEngine(...)`，断言 records 的 resourceKey 序列+total 完全相等。矩阵：空关键词/CONTAINS 'v5'/CONTAINS 大写 'V5'/PREFIX/EXACT/环境筛选/产品筛选/类型筛选/结构状态筛选/分页 page1+page2 边界。fuzz：随机 200 个关键词片段对拍。

测试基建：纯单测（mock mapper 返回固定 catalog 行集 + 从同行集构建汇总行快照）——不依赖真实 DB。

- [ ] **Step 2-6**: 红→（修漂移）→绿→提交 `git commit -m "test(infra): memory-search parity lock with fuzz"`

### Task 11: U1 元信息中文 label

**Files:**
- Modify: `console/src/pages/resourceLocatorView.ts`（detailMetadataRows 区）
- Test: `console/tests/resourceLocatorView.test.ts`（3 个旧契约语义更新 + 新锁）

- [ ] **Step 1: 失败测试**

```ts
test('detail metadata rows speak Chinese labels with raw-key fallback', () => {
  // U1：人类可读优先；未收录新 key 回退裸 key（不致空白）
  const rows = detailMetadataRows(locationWith({ estimatedRows: '1250', tableComment: '日终表', customNewKey: 'x' }));
  // 断言含 { label: '预估行数', value: '1250' }、{ label: '表注释', value: '日终表' }
  // 未知 key → { label: 'customNewKey', value: 'x' }
});
```

- [ ] **Step 2: 跑红**（当前裸 key 断言失败）+ **3 个旧契约语义更新**（byLabel.engine / row.label==='engine' / deepEqual 裸 key 三条——改为断言「映射存在且未知 key 回退」，意图保留）。

label 映射表（放进 resourceLocatorView.ts）：

```ts
const SAFE_ATTRIBUTE_LABELS: Record<string, string> = {
  relationKind: '关系类型', estimatedRows: '预估行数', engine: '存储引擎',
  tableComment: '表注释', createdAt: '创建时间',
  partitionCount: '分区数', replicaCount: '副本数',
  namespaceId: '命名空间 ID', namespace: '命名空间', group: '分组', dataId: 'Data ID',
  instanceId: '实例 ID', instanceName: '实例名', regionId: '地域',
  engineVersion: '引擎版本', health: '健康状态', docsCount: '文档数', storeSize: '存储大小',
};
```

- [ ] **Step 3-6**: 实现（`label: SAFE_ATTRIBUTE_LABELS[key] || key`）→ 绿（`node --test tests/resourceLocatorView.test.ts`）→ 全量 `npm test` 533+n 绿 → tsc → 提交 `git commit -m "feat(console): Chinese metadata labels with raw-key fallback (U1)"`

---

---

## W3 扫描治理（产线安全前提）

### Task 12: 元信息采集批量整查 + 降级链

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/scanner/DatabaseResourceScanner.java`（定位锚点：日志关键字 `"table attributes rejected"` 与 `"mysql table meta enrichment degraded"` 所在的 meta 采集段）
- Test: `.../scanner/DatabaseResourceScannerTest.java`

现状（1.0.3 引入的 N+1）：每张表单独查 information_schema 取 TABLE_ROWS/ENGINE/TABLE_COMMENT/CREATE_TIME——1373 表 = 数千次往返，产线事故放大器。

- [ ] **Step 1: 失败测试**

```java
// 1. 批量路径：一个 schema 的 N 张表只发 1 次 information_schema.TABLES 查询
//    （mock connection：schema 级语句返回 3 行 → 三表元信息全部填充，statement 执行次数==1）
// 2. 降级链：批量语句抛 SQLException(42883 形态) → 自动回退 per-table 查询（现有路径）→ 元信息仍填充
// 3. 单表也失败 → 跳过该表元信息（诚实留白，不阻断扫描）——与现有降级行为一致
```

批量 SQL（MySQL 系；PG 系在对应分支用 pg_class 整查）：

```sql
SELECT table_name, table_rows, engine, table_comment, create_time
FROM information_schema.tables
WHERE table_schema = ? AND table_type = 'BASE TABLE'
```

PG 批量（对齐现有单表字段）：`SELECT relname, reltuples::bigint, obj_description(oid) FROM pg_class WHERE relnamespace = ?::regnamespace AND relkind IN ('r','v','m')`——**42883 教训**：PG 的函数签名差异必须走降级链。

- [ ] **Step 2-6**: 红→实现（批量优先、catch SQLException 落 per-table、再落跳过）→绿（scanner 全套件）→变异（删降级链测试红）→提交
  `git commit -m "perf(infra): schema-level batch table metadata with per-table fallback"`

### Task 13: reconcile 内存预算（关键列投影 + IN 分批）

**Files:**
- Modify: `InfrastructureResourceCatalogMapper.java` + XML（新增投影查询）
- Modify: `InfrastructureResourceCatalogServiceImpl.java`（reconcile 的 activeRows 用途收窄）

- [ ] **Step 1: 失败测试**

```java
// 1. reconcile SUCCESS 路径改用 selectActiveKeysBySourceKey（只返 resource_key+logical_family_key）——
//    mock 验证 selectActiveBySourceKey（全列含 safe_attributes）从未被调
// 2. missing 集合 3 万 key 时 incrementMissing/markInactive 被拆成 30 批 × 1000
//    （ArgumentCaptor 收集每批 size ≤ 1000，总 key 数守恒）
// 3. 空 missing → 不调用任何分批更新（现状保持）
```

- [ ] **Step 2-6**: 红→实现（新 mapper 方法 `selectActiveKeysBySourceKey` 返回两字段投影；reconcile 内 missing/reset 调用点对超 1000 的列表手写分批循环）→绿→变异（去掉分批必红）→提交
  `git commit -m "perf(infra): reconcile key-only projection + batched missing updates"`

### Task 14: 失败来源指数退避

**Files:**
- Modify: `InfrastructureResourceCatalogServiceImpl.java`（toState/scan_state upsert 处算退避）
- Modify: `.../catalog/InfrastructureResourceScanScheduler.java`（调度过滤未到期来源）
- Modify: `InfrastructureResourceScanStateMapper` + XML（调度读取退避态）
- Modify: `InfrastructureModuleProperties.java`（ResourceCatalog 增 `scanBackoffMaxSeconds=3600`）
- Test: 对应测试类

退避规则（精确）：连续失败 n 次 → `next_attempt_after = now + min(300 * 2^(n-1), 3600)` 秒；成功（SUCCESS，或 PARTIAL 且 resource_count>0）即 `consecutive_failures=0, next_attempt_after=null`；PARTIAL 且 resource_count=0 算失败。

- [ ] **Step 1: 失败测试**

```java
// 1. 首次失败：failures=1, next=now+300s
// 2. 二连败 next=600s；三连 1200s；四连 2400s；五连及以上 3600s 封顶
// 3. 成功后失败归位：failures=0, next=null
// 4. 调度器：next_attempt_after 在未来的来源本轮不提交 scanAndReconcile（mock coordinator never()）
// 5. 到期来源恢复调度
```

- [ ] **Step 2-6**: 红→实现→绿→变异（封顶值改错必红）→提交
  `git commit -m "perf(infra): exponential backoff for failing scan sources"`

### Task 15: 单来源扫描时长预算

**Files:**
- Modify: `DatabaseResourceScanner.java`（scanInsideResolver 的库/表遍历循环）
- Modify: `InfrastructureModuleProperties.java`（ResourceCatalog 增 `scanSourceBudgetSeconds=600`）
- Test: `DatabaseResourceScannerTest.java`

- [ ] **Step 1: 失败测试**

```java
// 可控 clock 模拟每库枚举耗时：前两库正常，第三库开始时 elapsed>budget
// → 扫描中断，返回 PARTIAL + SOURCE_PARTIAL，已收资源保留，
//   日志含 "scan budget exhausted" 关键字
```

实现：库级遍历循环顶检查 `Duration.between(started, clock.instant()).getSeconds() > budgetSeconds` → `log.warn("[DEEP-SCAN] scan budget exhausted sourceKey={} elapsedSeconds={}", ...)` + `throw new InfrastructureCatalogException(SOURCE_PARTIAL)`（走现有 partial 收尾，已收资源入库）。

- [ ] **Step 2-6**: 红→实现→绿→变异→提交 `git commit -m "perf(infra): per-source scan time budget"`

### Task 16: 连接刷新 duration_millis 埋点

**Files:**
- Modify: `.../core/InfrastructureConnectionServiceImpl.java`（来源刷新写 source_state 处——锚点：`infra_connection_source_state` 的 upsert 调用点）
- Test: `InfrastructureConnectionServiceImplTest.java`

- [ ] **Step 1: 失败测试**——一次来源刷新后 source_state upsert 的记录 `durationMillis` 非 null 且 ≥0。
- [ ] **Step 2-6**: 红→实现（`clock.instant()` 起止差值）→绿→提交
  `git commit -m "fix(infra): connection source refresh duration metric"`

---

## W4 实测验收与发布门槛

### Task 17: 全量基线守护

- [ ] **Step 1**: `cd infrastructure-spring-boot-starter; mvn -o clean test 2>&1 | Out-File -Encoding utf8 ..\infra-w3-audit\w4-backend-full.log; echo exit=$LASTEXITCODE`
Expected: exit=0，Tests run ≥ 2394（新增锁只增不减），Failures 0。
- [ ] **Step 2**: `cd console; npm test 2>&1 | Out-File -Encoding utf8 ..\..\infra-w3-audit\w4-frontend-full.log; npx tsc --noEmit`
Expected: 533+新增锁全绿，tsc exit=0。

### Task 18: 性能实测对比（本地 83 万行，优化前基线已落盘）

- [ ] **Step 1**: 部署含全部改动的 starter 到本地 quotehub（`mvn clean install -DskipTests` → quotehub 重 package → 重启），**首启自动触发汇总表重建**（D2 行数校验）——记录重建耗时与行数对账（`infra-w3-audit\v4-backfill-verify.py`：`COUNT(*)` 汇总表 vs `COUNT(DISTINCT logical_identity)` 活跃 catalog，两者必须相等）。
- [ ] **Step 2**: 重跑 `python infra-w3-audit\local-profile-api.py`——与基线对比落盘 `infra-w3-audit\perf-after.md`：

| 端点 | 优化前 | 优化后实测 | 判定 |
|---|---|---|---|
| 搜索-空关键词 | 35s | 预期 <1s | 实测填 |
| 搜索-v5 | 25s | 预期 <0.5s | 实测填 |
| 搜索-onshore | 33s | 预期 <1s | 实测填 |
| options | 6.9s | 预期 <0.3s | 实测填 |
| catalog-stats 冷 | 15.9s | 预期 <0.5s | 实测填 |

- [ ] **Step 3**: 扫描链对比——单来源（3.6 万资源）优化前 29.6s → 实测（scan_state.duration_millis 最新行）；全量一轮总时长（scheduler 日志起止）。
- [ ] **Step 4**: 堆占用采样——启动后+扫描中各取一次（jstat 或日志 GC 行），确认无频繁 Full GC。

### Task 19: 使用视角 T1-T6 UI 实测（D0 一等门槛）

**Files:**
- Create: `infra-w3-audit\t1-t6-ux-verify.cjs`（playwright，打 localhost:7788 内嵌 console，token 注入同 `prod-verify-103.cjs` 模式：localStorage `quote-hub-admin-auth`）

- [ ] **Step 1-2**: T1 找表（v5 搜索 1s 内出+高亮截图）→ T2 详情（中文 label 截图：属性区无裸 key）→ T3 prod（环境筛选 prod 可见+动作禁用解释截图）→ T4 topic（分区数/副本数中文 label）→ T5 连接排障（筛选+探活 toast 可归因截图）→ T6 平台链接（列表秒开截图）。
- [ ] **Step 3**: 每步记录 API 耗时；PASS/FAIL 以「人类能否顺畅完成任务」判定，证据截图落 `infra-w3-audit\ux-t*.png`。

### Task 20: 发布门槛检查单

- [ ] Task 17/18/19 全绿 + 证据齐
- [ ] `mvn clean deploy`（1.0.4.RELEASE）+ 核字节（BOOT-INF=0、新类在 jar、console 产物时间戳当次）
- [x] 产线恢复检查单（**已于 2026-08-16/17 执行——恢复版本最终落 1.0.17.RELEASE**（1.0.16 部署后发现存储迁移需求，PG 迁移波次直接并入恢复）：① release.py deploy backend ✅（10:18 产线启动 20260816.101755；1.0.17 于 20260817.104547 在线）→ ② 产线 .env `QUOTEHUB_INFRA_CATALOG_ENABLED=true` 恢复 ✅（备份 .env.bak-20260816-catalog）→ ③ 首轮扫描观察：512MB 堆假死实证 → 产线堆调 -Xmx2048m（备份 springboot.sh.bak-20260816-heap）后 API 活性恢复 ✅ → ④ prod MSE 授权已生效（prod 环境筛选项可见，productionAvailable=true）✅ → ⑤ aliyun-qa/uat 废弃生效 ✅ → ⑥ T1-T6 产线复测：1.0.17 下搜索 200（v5 total=4 命中）、DDL 卡片出、topic 配置定义出、连接中心高度修复产线生效、「库/Schema」列同名三行可区分 ✅
- [ ] README/BACKLOG 清偿：BACKLOG #15 元信息留白更新（批量采集已落地）；新配置键（memory-search.*、scan-backoff/budget、duration 埋点）写进 README 配置表

---

## 自审记录（writing-plans 纪律）

- Spec 覆盖：D1→Task 1-10；D2→Task 1/4/5+启动校验（Task 6 快照加载含）；D3→全计划无 RDS 变更；D4→Task 12-15（+配置裁定第 5 条已落地：yml 三处+产线 .env 两行）；D5→Task 18-20 门槛；D0/U1→Task 11+Task 19；U2→配置已落地 + Task 19 T3 验收。
- 无 TBD/TODO/「适当处理」占位；代码步骤含可执行代码或精确锚点。
- 类型一致性：`LogicalGroupMaintenanceService.rollup/refreshIdentities/rebuildAll`、`LogicalGroupSnapshotStore.Snapshot`、`LogicalGroupQueryEngine` 拼写全计划一致；构造器第 8 参方案 Task 4 统一（7 参保留委托 noop，旧测试零改动）。
- 关键风险复核：logical_identity Java 侧计算规则（family_key ?? resource_key）与 GENERATED 列一致（Task 4 注明）；大小写对齐 DB collation（Task 7 注明双侧 toLowerCase）；权限语义不退化（Task 8 复用 authorizedGroupLocations；total 权限前/records 权限后与现状一致）；PARTIAL 分支双写范围差异（Task 4 注明）。
