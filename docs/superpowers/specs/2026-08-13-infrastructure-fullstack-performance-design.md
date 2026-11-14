# 基础设施板块全链路性能优化设计（汇总快照 + 内存检索 + 扫描治理）

> 日期：2026-08-13。状态：设计已确认（用户拍板：一次性全做完再发布；不设硬指标、实测为准；
> 一切先本地 quotehub 深度验证再谈发布）。
> 实施计划：`docs/superpowers/plans/2026-08-13-infrastructure-fullstack-performance.md`。

## 背景与实证基线

2026-08-13 产线事故：1.0.3 重启后资源目录全量扫描在 512MB 堆、共享高负载机器上跑了
2 小时未完，叠加 ES 端点慢请求占满 Tomcat 线程，全站 API 假死。恢复处置：产线
`QUOTEHUB_INFRA_CATALOG_ENABLED=false` 暂停目录 + 重启。本设计的交付是**重开目录开关的
前提**。

本地 83 万行 catalog（比产线 14 万更严苛的真实数据环境）profiling 基线：

| 链路 | 实测 | 根因（EXPLAIN 钉证） |
|---|---|---|
| 搜索 CONTAINS（默认） | 25-35s | `type=ALL` 全表扫 80 万行 + GROUP BY 聚合 + searchGroups/countGroups 双扫 |
| options 筛选选项 | 6.9s | 全量聚合无缓存 |
| catalog-stats | 冷 15.9s | 同上 |
| 搜索 EXACT/PREFIX | 索引 range | 已优，保持 |
| suggest / 连接中心列表 / 平台链接 | 25-189ms | 无需动 |
| 单来源 3.6 万资源扫描 | 29.6s | reconcile 全量行（含 safe_attributes JSON）读入内存比对 + 巨型 IN UPDATE |
| 元信息采集 | N+1 放大 | per-table information_schema 查询（1.0.3 引入），1373 表=数千次额外往返 |

已排除路线（实测钉死，不再讨论）：MySQL ngram 全文索引在 RDS 8.0.18 功能性失效
（索引建成、查询恒空，NATURAL/BOOLEAN 两模式均空，dev/产线同为 8.0.18）；默认 parser
下划线为词字符、整词匹配不满足子串语义。

## 关键决策

### D0 使用视角是一等验收维度（用户裁定，凌驾于纯技术指标）

「如果从使用上不符合用户/人类/产品使用，那就是瞎搞。」性能毫秒数只是过程证据；
每个优化项与既有功能项都必须通过**真实用户任务流的 UI 实测**验收（见「使用视角验收
清单」）：人类能看懂（无机器裸 key、无未翻译枚举）、动作有解释、空态有引导。
本轮顺带清偿两个使用层欠款：

- **U1 元信息裸 key 中文化**：详情页属性区现在直出 `estimatedRows` 等英文 key，
  改为中文 label（预估行数/表注释/创建时间/存储引擎/关系类型/分区数/副本数……），
  未收录的新 key 回退裸 key（不致空白）。既有 3 个锁定裸 key 的契约测试按
  F 缺陷先例做语义更新（意图保留：label 映射存在且未知 key 回退）。
- **U2 prod 呈现闭环**：运维已定位 403 根因（AccessKey 对 prod MSE 实例的授权
  不含全命名空间），用户裁定授权与获取范围：prod 固定 `intl-prd,spider,prd` 三个
  命名空间 + 仅 public 分组；tencent-qa/uat2 同步收窄 public 分组；aliyun-qa/uat
  废弃实例停止解析。配置变更已落地：application.yml 三处（prod namespace-ids/groups、
  tencent ×2 groups '*'→public）+ 产线 .env 两行（ALIYUN_QA/UAT_ENABLED=false，随下次
  重启生效）。验收 prod 资源在列表/筛选/详情动作位的完整呈现（禁用+解释文案已有，F 缺陷）。

### D1 汇总快照 + 应用内存检索（搬连接中心已验证架构）

连接中心列表 24ms 的架构是「快照入库 + L1 内存投影」。资源中心把同一架构搬过来：
新建 `infra_resource_logical_group` 汇总表（每个逻辑资源组一行，归组在**入库时**算好），
检索侧启动/变更时将汇总表全量读入内存（快照），搜索/筛选/排序/分页/options/stats/suggest
全部在内存投影完成。CONTAINS 语义完整保留（内存子串匹配，不受 DB 索引约束）。

体量测算：产线 14 万物理行 → 约 1-2 万逻辑组（≈5MB 堆）；本地 dev 83 万物理行 →
5.6 万逻辑组（≈17MB）。512MB 产线堆可承受（<4%）。

### D2 归组入库时增量维护，可全量重建兜底

reconcile 每来源完成时，同事务内 upsert 物理行 + 重算该来源涉及的 logical_identity
汇总行（成员归零则删汇总行）。markInactive 同步。一致性兜底：汇总表任何时候可从
catalog 全量重建（提供重建 SQL）；启动时行数校验（catalog 活跃组数 ≠ 汇总表行数
即记 WARN 并后台触发全量重建）。

### D3 不依赖任何 RDS 参数/引擎特性变更

ngram 已实测排除；优化全部落在应用层与 schema 层（新表+回填 SQL），RDS 只读现状。

### D4 扫描治理四件套（产线安全前提）

1. 元信息采集 per-table N+1 → 按 schema 批量整查（information_schema 一次出全 schema
   的 TABLE_ROWS/ENGINE/TABLE_COMMENT/CREATE_TIME），保留「批量失败→单表」降级链
   （PG 42883 教训：版本字段差异必须有退路）；
2. reconcile 内存预算：存量比对改关键列投影（不读 safe_attributes JSON 进堆）；
   缺失标记的巨型 IN UPDATE 分批（每批 1000）；
3. 失败来源退避：连续失败指数退避（5min→10→30→60 封顶，成功即复位；键
   `infrastructure.resource-catalog.scan-backoff-max-seconds`，默认 3600）；
4. 单来源扫描时长预算（键 `infrastructure.resource-catalog.scan-source-budget-seconds`，
   默认 600，超出中断记 PARTIAL，防单点卡死全链）。
5. 来源范围收窄（用户裁定，2026-08-13 运维定位后）：tencent-qa/uat2 分组 '*'
   收窄为 public（减少全分组拉取量）；aliyun-qa/uat 废弃实例停扫（减少无效来源的
   超时重试与 catalog 脏数据）；prod 限定三命名空间+public 组（遵循实例级鉴权边界）。

### D5 一次性交付，本地实测验收后才发产线

用户拍板：不分波次上线，全部完成 + 本地 83 万行环境实测对比通过后，才发 1.0.4 并重开
产线 `CATALOG_ENABLED`。

## 架构

```
扫描调度器 ──► 扫描器（批量元信息/时长预算/退避）
                 │ reconcile（事务内）
                 ▼
     infra_resource_catalog（物理行 upsert/标记，投影+分批）
                 │ 同事务增量重算涉及 logical_identity
                 ▼
     infra_resource_logical_group（汇总行：一组一行）
                 │ 启动加载 + 版本失效重载
                 ▼
     LogicalGroupSnapshotStore（内存快照，版本号）
                 │ 全内存投影
                 ▼
     search / count / options / stats / suggest / catalogUpdatedAt
```

降级：快照未就绪或行数超上限（键 `infrastructure.resource-catalog.memory-search.max-groups`，
默认 20 万组）→ 自动回退现有 SQL 直查路径
（保留现有 mapper 查询不删），并 WARN。开关
`infrastructure.resource-catalog.memory-search.enabled`（默认 true）。

## 组件分解

### schema（V4 迁移）

`infra_resource_logical_group`：catalog_origin + logical_identity 唯一键；列含
代表名（resource_name/logical_resource_name）、product_type、resource_type、provider_type、
environments（按 dev/qa/uat/prod 固定环境序去重排序的 CSV）、member_count、instance_count、database_count、
structure_status（派生：NOT_APPLICABLE/UNFINGERPRINTED/STRUCTURE_DRIFT/CONSISTENT）、
shard_pattern 聚合、physical_shard_count、parent_path_sample、first_seen_at、last_seen_at、
create_time/update_time。索引：唯一键 + (catalog_origin) 全量加载键。回填：
`INSERT ... SELECT ... GROUP BY logical_identity`（幂等，可重跑）。

### 写入侧改动点

- `InfrastructureResourceScanCoordinator`：reconcile 收尾收集涉及的 logical_identity 集合
  （「涉及」= 本次 upsert 命中的 + 被 incrementMissing/markInactive 标记的），
  调用 `LogicalGroupMaintenanceService.refreshIdentities(origin, identities)`（同事务）；
  markInactive 路径同步。
- `LogicalGroupMaintenanceService`（新）：按 identity 聚合 catalog 活跃成员 →
  upsert/delete 汇总行；`rebuildAll(origin)` 全量重建。
- `DatabaseResourceScanner`：元信息采集改按 schema 批量 + 降级链；扫描时长预算检查点。
- reconcile 内存预算：`selectActiveBySourceKey` 改投影（排除 safe_attributes 等宽列）；
  incrementMissing/resetMissing/markInactive 的 resourceKeys 分批（1000/批）。
- 失败退避：`infra_resource_scan_state` 增列或用现有连续失败语义，调度器按
  `next_attempt_after` 跳过未到期的来源（新列，V4 同批）。

### 读取侧改动点

- `LogicalGroupSnapshotStore`（新）：全量加载、版本号、监听器失效；行数上限守卫。
- `InfrastructureResourceLocatorServiceImpl`：search/count/options/stats/suggest/
  catalogUpdatedAt 改走内存投影（新 `LogicalGroupQueryEngine`），保留原 SQL 为降级路径。
- `LogicalGroupQueryEngine`（新）：内存过滤（环境/产品/类型/权限 location 匹配/结构状态/
  关键词三模式 EXACT/PREFIX/CONTAINS）+ 排序 + 分页。权限过滤 TrustedLocationFilter
  的 OR 链在内存按同语义 Java 实现。
- options/stats：由快照直接聚合（替代 6.9s/15.9s 的 SQL 聚合）。
- 连接中心：仅补 `infra_connection_source_state.duration_millis` 埋点（现为 NULL 的
  计时盲区），其余不动。

### 前端

无功能改动（防抖/骨架/契约锁均已有）。验收时复测资源中心首屏与搜索交互耗时。

## 测试

- TDD 单元：汇总行派生规则（结构状态四档、环境 CSV 有序聚合、member/instance/database
  计数）与现有 `StructureStatusExpression` 等价的断言锁；退避调度；时长预算中断；
  批量元信息降级链。
- 对拍锁（关键）：`LogicalGroupQueryEngine` vs 现有 SQL 路径——固定 query 矩阵
  （空关键词/CONTAINS/PREFIX/EXACT/环境筛选/类型筛选/结构状态筛选/分页边界）两路结果集
  逐一相等；随机关键词 fuzz 对拍。
- mapper 层：沿用现有测试基建（H2/单元桩）覆盖汇总表 CRUD 与回填幂等。
- 基线守护：后端 2394 / 前端 533 不回退；新契约锁随功能加。
- 性能验收（本地 83 万行实测，优化前后对比落盘）：搜索 P95、options、stats、
  单来源扫描时长、全量扫描总时长、堆占用（启动+扫描中采样）。

## 使用视角验收清单（D0 的一等门槛，与技术数字同等必需）

全部在本地 quotehub（1.0.4，真实中间件）以 UI 实测完成，每步附截图+耗时证据：

- **T1 找表**：资源中心输入 `v5` → 1 秒内出结果 → `onshore_bond_filter_v5` 在列且
  关键词高亮 → 总数/环境/结构状态一眼可读。
- **T2 看详情**：点开详情 → 位置分布（哪些环境哪些库）→ 属性区中文 label
  （关系类型/预估行数/表注释/创建时间，无裸 key）→ 结构状态诚实呈现。
- **T3 确认生产**（MSE 授权后）：环境筛选出现 prod → prod 资源可见 → 动作按钮
  禁用+中文解释（生产受策略保护，仅只读观测）。
- **T4 找 topic**：搜 Kafka topic → 详情见分区数/副本数（中文 label）。
- **T5 连接排障**：连接中心按环境/产品筛选 → 探活一发行（toast/结果可归因）→
  解析失败连接的原因码文案人类可读（非堆英文枚举）。
- **T6 平台链接**：列表秒开 → 链接可点可达。
- 每项同时记录 API 耗时数字（过程证据），但 PASS/FAIL 以「人类能否顺畅完成任务」判定。

## 波次（内部执行顺序，非发布节奏——D5 一次性交付）

- **W1 汇总表地基**：V4 schema + 实体/mapper + 回填幂等 + reconcile 双写 +
  派生规则单测锁。
- **W2 内存检索切换**：SnapshotStore + QueryEngine + locator service 切换 + 降级开关 +
  对拍锁全绿；**U1 中文 label 映射随读取侧切换同波落地**（含 3 个旧契约语义更新）。
- **W3 扫描治理**：批量元信息 + 降级链 + 投影 + 分批 IN + 退避 + 时长预算 +
  duration_millis 埋点。
- **W4 实测验收与发布门槛**：本地 83 万行优化前后对比表 + **使用视角验收清单 T1-T6
  全过** + 全量基线 + 1.0.4 打包 +
  产线恢复检查单（重开 CATALOG_ENABLED + prod MSE 授权状态复核）。

## 风险与对策

- R1 双写不一致 → 启动行数校验 + 可全量重建 + 重建 SQL 文档化。
- R2 内存超限（逻辑组暴涨）→ 快照行数上限 20 万，超出自动降级 SQL 直查 + WARN。
- R3 回填时长不可控 → 本地 83 万行实测；超 5 分钟则按 product_type 分批。
- R4 内存检索语义与 SQL 漂移 → 对拍锁矩阵 + fuzz；上线初期保留降级开关。
- R5 批量元信息在 PG/MySQL 各版本字段差异 → 降级链（批量→单表→跳过）+ 各版本
  契约测试（42883 先例）。
