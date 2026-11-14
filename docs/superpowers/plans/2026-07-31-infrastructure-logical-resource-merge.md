# Plan 3: 结构快照 + 本地证据驱动逻辑归并 — 详细设计

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. 本计划仅作设计蓝本；实施前需先评审本设计，再按 writing-plans 产出 bite-sized 任务本体。
>
> 关联: `docs/superpowers/plans/2026-07-31-infrastructure-productization-roadmap.md` Plan 3；需求 `RES-05 / RES-06 / RES-07 / RES-08 / RES-09 / RES-10 / RES-11 / RES-13 / RES-14`。

**Goal:** 把当前"扫描时按 `(product|type|parentPath|logicalName)` 简单哈希"的逻辑合并，升级为**基于本地全量结构证据（结构指纹/DDL/字段/索引/分片/跨环境）综合判断、可审计解释、安全降级**的版本化归并，让一张分片表在逻辑上出现一次、所有物理成员仍可展开。

**Architecture:** 在 `infra_resource_catalog`（物理事实）之外新增**独立版本化结构快照**与**逻辑归并发布**两张表。扫描器在采集物理行的同时写入结构快照（DDL/字段/索引/物化视图元数据）；后台归并任务读取本地全量候选，按证据规则计算成员、候选与置信度，只发布**证据充分且不触发安全拒绝规则**的归并。主列表按发布结果聚合，物理表始终可展开。归并发布失败或证据不足时自动降级为按 `logical_family_key` 的物理展示（物理回退），保证不丢来源。

**Tech Stack:** Spring Boot 2.7.18, Java 8, MyBatis, MySQL, Spring Data JDBC(体系内), Jackson。沿用现有 `InfrastructureResourceKeyFactory` / `InfrastructureResourceCatalogMapper` 的哈希与幂等写入模式。

---

## 1. 现状与问题（核实结论）

- `infra_resource_catalog` 物理表: 54 行(dev)，7 个索引，`logical_identity` 生成列 = `COALESCE(logical_family_key, resource_key)`。
- 当前合并 = 扫描时 `logical_family_key = sha256(productType | resourceType | freeForm(parentPath) | freeForm(logicalResourceName))`，**单条算、无跨环境证据、无解释**。
- `structure_fingerprint` 是扫描时算的 64 位 hex 哈希，仅作"漂移/变体"展示；不含可解释的字段/索引明细。前端 `structureVariantId(fingerprint)` 取前 12 位。
- `ScannedInfrastructureResource` 仅携带 `resourceName / parentPath / logicalResourceName / structureFingerprint / safeAttributes`，**没有 DDL、字段、索引明细**（RES-05/RES-04 未实现）。

## 2. 设计目标（对齐需求）

| 需求 | 本计划满足方式 |
|---|---|
| RES-05 | 新增 `infra_resource_structure_snapshot` 独立表存 DDL/字段/索引/MV，不混入 catalog |
| RES-06 | 主列表按逻辑资源聚合，`RESOURCE_CATALOG` 的物理成员仍可按 `resource_key` 展开 |
| RES-07 | 归并基于本地全量事实：规范化名/父路径/产品/指纹/DDL/字段/索引/分片/跨环境证据 |
| RES-08 | 安全拒绝规则：同名不同 DDL、不同父路径、跨业务库候选一律不合并；证据不足降级物理 |
| RES-09 | 每次发布记录版本/成员/候选/置信度/证据/拒绝理由，可审计 |
| RES-10 | 主列表显示逻辑资源数，详情显示物理成员数/结构变体/漂移；分页总数=发布逻辑数 |
| RES-13 | 无深扫 Scanner 产品仍产 `SOURCE_LOCATION`；结构快照缺省时降级物理 |
| RES-14 | 搜索加载 bootstrap + 局部查询，归并发布不阻塞读取 |

## 3. 数据模型（新增 2 张表）

### 3.1 `infra_resource_structure_snapshot`（结构快照，版本化，RES-05）

```
id                 BIGINT PK auto
resource_key       VARCHAR(64)  NOT NULL   -- 关联 catalog.resource_key（物理资源）
catalog_origin     VARCHAR(64)  NOT NULL
environment        VARCHAR(32)  NOT NULL
structure_fingerprint VARCHAR(64) NULL     -- 当前行指纹；可解释元数据见下方 JSON
schema_version     INT          NOT NULL DEFAULT 1   -- 版本化：同一 resource_key 可多版本
ddl               MEDIUMTEXT    NULL      -- 原始/等价建表 DDL（RES-04）
columns_json      MEDIUMTEXT    NULL      -- 字段元数据（类型/长度/精度/可空/默认/主键/生成/注释）
indexes_json      MEDIUMTEXT    NULL      -- 索引列序/排序/条件谓词/表达式正文
table_comment     TEXT          NULL
materialized_view_text MEDIUMTEXT NULL    -- MV 定义 & 刷新元数据（RES-03/RES-04）
captured_at       DATETIME      NOT NULL  -- 采集时间
UNIQUE uk_snapshot(resource_key, catalog_origin, schema_version)
KEY idx_snapshot_origin_active(resource_key)
```
约束:
- 只存**元数据定义**，不存业务数据行（RES-05）。
- `schema_version` 递增保留历史（RES-09 审计需要旧版本）。
- `columns_json`/`indexes_json` 用与 `safe_attributes` 相同的 JSON 序列化工具（已有）。

### 3.2 `infra_logical_merge` + `infra_logical_merge_member`（归并发布，RES-09）

```
-- 每次归并发布一行，可回溯
infra_logical_merge:
  id                BIGINT PK auto
  merge_version     VARCHAR(64) NOT NULL   -- 事件溯源式版本，如 origin + 时间戳 + 随机
  catalog_origin    VARCHAR(64) NOT NULL
  logical_family_key VARCHAR(64) NOT NULL  -- 归并依据 id（仍可复用现有哈希作为“弱依据”）
  logical_resource_name VARCHAR(255) NOT NULL
  product_type      VARCHAR(32)  NOT NULL
  resource_type     VARCHAR(32)  NOT NULL
  parent_path       VARCHAR(512) NULL
  member_count      INT          NOT NULL
  published_at      DATETIME     NOT NULL
  confidence        DECIMAL(4,3) NOT NULL  -- 0..1 证据置信度
  status            VARCHAR(16)  NOT NULL   -- PUBLISHED | DEMOTED_TO_PHYSICAL
  UNIQUE uk_merge(catalog_origin, logical_family_key, merge_version)

infra_logical_merge_member:
  id                BIGINT PK auto
  merge_id          BIGINT       NOT NULL   -- FK -> infra_logical_merge.id
  resource_key      VARCHAR(64)  NOT NULL
  UNIQUE uk_member(merge_id, resource_key)

-- 证据明细（RES-09 审计解释）可存为 infra_logical_merge.evidence_json:
  evidence_json     MEDIUMTEXT    NOT NULL   -- [{type, value, matched,candidate,rejected}]
```

## 4. 归并算法（本地全量证据综合，RES-07 + RES-08）

输入: `catalog_origin` 下所有 active 物理资源 + 各自结构快照。
对每一对候选物理资源 `a`、`b`，计算归并置信度累加：

| 证据 | 贡献 | 判据 |
|---|---|---|
| 规范化逻辑名相等 | 强 (0.5) | `canonical(logicalResourceName)` 相同（canonical=normalize+lower） |
| parentPath 相同 | 强 (0.3) | `canonical(parentPath)` 相同 |
| productType 相同 | 必须 | 不同产品 → 直接拒绝候选 |
| resourceType 相同 | 必须 | 不同类型 → 直接拒绝候选 |
| 结构指纹相同 | 中 (0.4) | `structureFingerprint` 相同（证明分片结构一致） |
| DDL/字段签名相近 | 中 (0.3) | `columns_json` 规范化后：列名集合+类型映射相似度 ≥ 阈值 |
| 索引签名相近 | 弱 (0.2) | 索引名+列序交集 |
| 分片模式一致 | 中 (0.3) | `shardPattern` 相同 |
| 跨环境证据 | 弱 (0.15) | 在不同 environment 均有发现且其余证据一致 |

**安全拒绝规则（RES-08，一票否决）:**
- `productType` 或 `resourceType` 不同 → 拒绝。
- 同名但 **DDL 不同**（`columns_json` 列名集合差异超过阈值 或 结构指纹不同且理由无法用分片解释）→ 拒绝（防"同名不同表"误合）。
- **不同 parentPath** → 拒绝（防跨 schema 误合）。
- **跨业务库**（parentPath 归属于不同业务库命名空间）→ 拒绝。
- 任何拒绝都写入 `evidence_json` 的 `rejected` 字段，可审计（RES-09）。

**置信度聚合:** `confidence = 1 - Π(1 - weight_i for matched evidence)`，再受"必须证据"门槛约束。发布阈值 `CONFIDENCE_PUBLISH 0.70`，且必须满足所有 must 证据。低于阈值 → 该候选**降级为物理资源**（不发布归并，主列表按物理显示，但仍保留候选记录供审计，RES-09/RES-08）。

**发布原子性:** 单笔事务写入 `infra_logical_merge` + members + evidence_json，`merge_version` 递增。读取端永远读最新 PUBLISHED 归并；失败则读物理回退视图。

## 5. 检索与前端呈现（RES-06/RES-10/RES-14）

- 主列表 `selectGroupPage` 改为: 优先从最新 `infra_logical_merge` 发布聚合"逻辑资源"，`logical_identity` 仍作物理回退键。
- `countGroups` 计数逻辑资源数 + 接口返回 `logicalResourceCount`（RES-10 分页不冒充）。
- 详情: `infra_logical_merge_member` 提供物理成员；`structureVariants` 仍复用指纹；新增 "DDL/定义/字段/索引"（来自 snapshots，RES-11）。
- 归并发布失败 / 证据不足 / 无深扫产品: 视图回退到按 `logical_family_key` 聚合的现状物理展示（RES-13），保证不丢来源。
- 新增 `GET .../merge/explain?resourceKey=` 返回该资源归并的证据链与拒绝理由（RES-09/RES-11）。

## 6. 迁移与回退

- 归并是**只读增强**：不改 `infra_resource_catalog` 现有列/索引语义；`logical_identity` 保留。
- 预置 DDL 需 live-schema 预检 + 显式批准（roadmap 约束），不自动执行。
- 回退: 关掉归并任务 = 主列表自动回到现有物理 aggregation，零停机（RES-14 局部查询不阻塞）。
- 结构快照缺失的产品 → 该候选跳过"结构证据"，但仍可用名称/分片/跨环境证据，未达阈值则物理降级。

## 7. 里程碑切分（建议实施顺序）

- **M1 结构快照采集**: 建快照表 + 扫描器在已有深扫路径写入 columns_json/indexes_json/ddl。产出: 结构快照对查询可见。
- **M2 归并核心**: 建归并表 + 证据引擎 + 发布任务 + 物理回退。产出: 已知分片族在逻辑上出现一次。
- **M3 前端呈现**: 主列表逻辑聚合 + 详情 DDL/字段/索引 + `merge/explain`。产出: 五角色可解释"为什么是一张逻辑表"。

## 8. 测试与门禁

- **后端**: 每阶段单测锁定证据判分、拒绝规则、置信度阈值、物理回退、证据 JSON 序列化；`mvn test`（comma-separated `-Dtest`）全绿。
- **契约/REAL 验证**: 真实 Nacos 来源 + 分片表夹具，验证"一个逻辑表出现一次、物理可展开、计数正确、explain 可读"（RES-10/RES-09）。
- **前端**: `npx tsc -b` 0 错误 + `node --test` 契约全绿；新增 `merge/explain` 与 DDL/字段/索引 tab 契约。
- **含 `git diff --check`** 与 in-app-browser E2E（roadmap 发布门）。

## 9. 待确认外部事实

- ~~现有哪些数据库深扫已采集 `structure_fingerprint`（是"结构哈希"还是含列信息的可逆摘要）——决定 M1 是否需新增扫描字段明细采集。~~ **已确认（2026-08-03 核查）**：`DatabaseResourceScanner` 在 `READ_COLUMNS`/`READ_INDEXES` 阶段已逐列/逐索引把**完整明细**喂入 `DatabaseTableStructureFingerprint.column(...)/indexColumn(...)`（列名/类型/长度/精度/scale/可空/生成/自增；索引名/主键/唯一/列序/前缀），最终只在 `addProjectedTables` 调 `.sha256()` 哈希存库、**原始明细被丢弃**。故 **M1 无需新增扫描维度**，只需把已构造的 `ColumnSignature`/`IndexSignature` 明细序列化持久化到结构快照表。建议 M1 给 `DatabaseTableStructureFingerprint` 增加一个 `columnSignatures()`/`indexSignatures()` 只读视图（或直接序列化 canonical 串），复用现有载体，不复制解析逻辑。
- 是否有真实分片族数据可用于 REAL gate（roadmap 要求"known shard family"）——如无需在测试环境先用 DDL 造一条确定分片族。**部分确认（2026-08-03 核查）**：当前 dev 库 54 行全为 `PHYSICAL_ONLY`，无按日/按月分片数据；但有 4 个 `logical_family_key` 含多成员（最多 19 个 INSTANCE，跨 qa/uat），可作为"多成员归并范围"最小夹具验证名称/父路径/产品/跨环境证据。**结构指纹证据的 REAL 验证仍需在测试库 DDL 造一个 TABLE 分片族**（如 `orders_2024`/`orders_2025` 按 MONTH 分片），因现有 INSTANCE 无结构指纹。
- 业务库命名空间如何判定"跨业务库"（parentPath 首段约定），需维护人确认。
