# HANDOVER — 资源定位平台全链（DDL → PG 迁移 → 产品化打磨）1.0.4 → 1.0.20

> 写给下一个 agent（可能换了工具/模型）：本文自足，不需要会话历史。
> 读法：§1 目标与硬约束 → §2 当前实况（版本线/产线状态）→ §3 缺陷与坑录（防再犯）→
> §4 未闭环事项 → §5 playbook（照跑即可）→ §6 **提升空间（五维度候选池）**。

---

## 1. 目标与硬约束

### 1.1 目标（按用户强调的权重排序）

1. **资源/连接定位平台**：回答「这张表/topic/索引在哪、长什么样、谁能连到它」。
   场景闭环：搜表 → 详情（DDL/结构/定义）→ 库导航（所在库/同库表）→ 位置卡（归并组+配置穷举）→ 查找连接（dataId 精确命中）。
2. **权威定位原则（用户拍板）**：prd 配置定位唯一时优先以 prd 判断库表在哪里；qa 共用实例的多配置给「跳转集合」由用户自己选。绝不拿测试环境冒充权威。
3. **安全模型（用户拍板，覆盖旧认知）**：生产可用高权限 ops 账号扫描；平台铁律 = ①永不向生产发写动作 ②可写凭据永不暴露给前端/接入方 ③生产动作由动作闸管控。
4. **人读/产品可用第一**：优先于技术指标。一切枚举过 label 函数；错误呈现三件套（域码→中文文案→不可重试不给「重试」）；每个断言要实证（浏览器取证/测试输出/git diff）。
5. **大厂化操作布局**：筛选区一行、空态叙事唯一、动作按需出现、信息不重复表达、表格撑满视口且分页器永可见。

### 1.2 硬约束（违反即事故）

- **仓根没有 Maven pom**：所有 mvn 先 `cd infrastructure-spring-boot-starter`。
- **版本形态 `x.y.z.RELEASE`**（nexus thirdparty 拒 SNAPSHOT/拒覆盖——发错只能升版）。
- **deploy 后必须核字节**：nexus 拉回 jar，`BOOT-INF/` 条目数=0。
- **TDD 红灯先行 + 变异验证**；console 契约测试是「源码正则断言」风格。
- **测试基线不许回退**：后端 2504 / console 566 / tsc 绿。
- **deploy 期间不要改代码**（编译窗口交错会发出内容不确定的 jar）。
- **git add 永远用文件名清单**，不要 `git add <目录>`。
- **PowerShell 5.1**：用 `;` 不用 `&&`；改 pom 用 SearchReplace/绝对路径；改中文文件禁用 Set-Content（BOM）。
- **验证形态要对**：console 有「独立页」与「quotehub 门户 iframe 嵌入页」两种形态——iframe 形态才是用户真实使用面（`InfrastructureConsoleFrame`，高 `calc(100vh - 136px)`），验证必须覆盖它（两轮「分页器验证通过但用户看不到」的教训）。

## 2. 当前实况（2026-08-17 实测）

### 2.1 版本线（全部在 nexus thirdparty）

| 版本 | 内容 | 关键提交 |
|---|---|---|
| 1.0.4 | 性能波次：汇总快照+内存检索+流式+退避（产线 512MB 事故初治） | w4 系列 |
| 1.0.5 | 详情 DDL：MySQL SHOW CREATE / PG PgDdlBuilder 六段拼装 / KAFKA topic-config 白名单 / ES _mapping；4 个产线缺陷修复（attidentity 回退/unfingerprinted 占位/多源 fail-over/database 键消费） | dea072a/c0451aa |
| 1.0.6-1.0.9 | 定义端点全域码分层 + definitionKind 能力位 + 详情可读性 + prod 脱敏位置合并 + scan-initial-delay 键 | 258d5d0/c731174/5441b0c/d26c5ae |
| 1.0.10-1.0.14 | 位置卡紧凑/折叠 + parentPath 过滤 + 库导航环 + 大厂化（zhCN/筛选一行化/空态合入/fixed 列底色/概览双列/副标题去重） | 8dbffef/93459f1/dd20f57/deb8926/b520d3f |
| 1.0.15-1.0.16 | 同库表 chip + 位置级查找连接（dataId 精确命中）+ provider 跨域缺陷修复 + SCHEMA 包含表 + 字段一键复制 | 4ca23a3/d127461 |
| **1.0.17** | **存储底座强制 PG**（资源目录检索 MySQL→QA PolarDB PG 迁移；任意子串 LIKE 87 万行 POC 全形态 <200ms；内存检索行为退役——4 设施类条件装配默认关）+ 连接中心表格高度锚视口底 + 「库/Schema」独立列 | afff5fd |
| 1.0.18 | 连接中心分页器预留动态化（固定 68px 在小视口挤出分页器） | 35517e0 |
| **1.0.19** | **位置卡按真实物理位置归并**（v5 同位置被 10 连接配置重复声明的聚合错误修复；prod 组排最前+生产徽标+组内配置穷举）+ **连接中心布局 flex 根治**（弃 JS 量高；antd v6 `.ant-spin` 断链层取证修复；分页器任何视口可见+表头 sticky） | e2d3a5c |
| **1.0.20** | ES 定义 mappings+settings 服务端 pretty（单 GET /{index}）+ 权威定位「主定位」区 + 变体可读性（单变体隐藏选择器，多变体语义化标签） | 9089910 |

### 2.2 产线状态（quotehub 产线，已实测）

- 在线版本：**1.0.20（20260817142839）**；产线堆 `-Xmx2048m`（512MB 在首轮扫描+快照构建下假死过——2GB 是底线，勿回退）
- 存储：**QA PolarDB PG `qa.infra` schema**（10 表，Flyway V1 已迁移；infra 独立数据源 `infrastructure.datasource.*`，宿主 MySQL 仅业务表）
- 目录收录：logical ≈57.7k / physical ≈78 万（refresh-all 推进收敛中）；scan_state 270 来源（137 SUCCESS / 133 PARTIAL——59 个 READONLY_VERIFICATION_FAILED 是历史瞬时失败，凭据实测正常，新一轮大概率转 SUCCESS）
- 功能实测全过：v5 搜到（total=4）、同名三行「库/Schema」列可区分、位置归并（cards=1+10 配置穷举）、ES 定义 77 行格式化+settings、主定位诚实标注、连接中心分页器三档视口可见
- 7788 本地栈：`python infra-w3-audit/local-run-quotehub.py`（QA PG 同款数据源；token 用 local-profile-api.py 刷，TTL 30min）

### 2.3 测试基线

后端 2504 / console 566 / tsc 全绿；契约锁 60+ 条（mapper 方言/页面结构/view 纯函数）。

## 3. 缺陷与坑录（全部实证，别再踩）

**PG 方言坑（1.0.17 迁移实录）**
- Flyway locations 默认值必须随存储切换（infra-schema MySQL 方言目录 vs infra-schema-pg）；baselineVersion=1 会跳过 V1（PG 新版从 V1 起，baseline 要 0）
- `ON DUPLICATE KEY UPDATE`→`ON CONFLICT (键) DO UPDATE SET col=EXCLUDED.col`；`COALESCE(VALUES(c),c)`→`COALESCE(EXCLUDED.c, 表.c)`
- `data_id regexp`→`data_id ~`（PG POSIX 正则）
- `min(jsonb)` 不支持→`min(x::text)::jsonb`；`tinyint(1)`→BOOLEAN（active/deleted 布尔化，查询 `=1`→`=true`）
- LIKE ESCAPE 子句直接删（PG 默认转义符即反斜杠，与 Java escapeLike 语义吻合；`'\\'` 两字符形态会炸）
- **stringtype=unspecified 是双刃剑**：jsonb 写入爽了但可空参数类型推断全炸（could not determine data type）——弃用，jsonb 写入点显式 `::jsonb`
- 大报文批次断连（An I/O error while sending to backend）→ catalog upsert 200 行分批
- **spring.config.import 的 properties 文件源不做环境变量松散绑定**——@ConfigurationProperties 在 .env 文件里必须用规范小写键 `infrastructure.datasource.url`（大写 INFRASTRUCTURE_DATASOURCE_URL 只在 OS env 源有效——产线启动失败的根因）

**布局/前端坑**
- JS 量高在 iframe 形态不可靠（三轮修复史）：固定预留→动态预留→**纯 CSS flex 链**（region/wrapper/**`.ant-spin`**（v6 根类，不是 nested-loading）/table/container 全链 flex:1+overflow:hidden，表体 flex:1，分页器 flex 末尾，表头 sticky）。overflow:hidden 是 flex 压缩的另一半（缺了 min-content 撑爆容器）
- antd Table 删 scroll.y 后表头随滚——sticky top:0 补
- 抽屉遮罩挡点击（forceCloseDrawer）；筛选残留让下一场景搜索 0 行；token TTL 30min
- **验证形态必须覆盖 iframe 嵌入页**（§1.2 末尾，两轮教训）

**环境/工具坑**
- 91672 高权限残留 java 进程锁 jar（Restart Manager API 查锁 + Invoke-CimMethod Terminate 杀）
- python urllib/requests 访问 quotehub.innodealing.com 502（本机代理对该域名的处理）——**产线 API 用 PowerShell Invoke-WebRequest 通道或 playwright**
- PS 拆 python -c 的引号/管道符（含特殊字符一律写文件执行）
- quotehub 仓可能有并行会话提交（deploy 前 git fetch 检查落后）

## 4. 未闭环事项（按优先级）

1. **产线扫描收敛观察**：refresh-all 已触发，~200 来源待跑首轮 + 59 个历史 PARTIAL 待转 SUCCESS（凭据实测正常）。观察 catalog-stats 到 MySQL 时代量级（57k logical 已达，physical 87 万目标）
2. **prod 观察门 READ_ONLY_PREFIX 校验器按新安全模型重设计**（高权限账号可用但平台保证只读——当前校验器按旧模型挡高权限，产线恢复时的决策项）
3. **BACKLOG #15 留白**：视图/物化视图定义文本（pg_matviews.definition 超 safeAttributes 512 上限需截断策略）；PG 视图列结构快照
4. **PG 系 DATABASE 收录薄**（information_schema 权限过滤根因——ops_readonly 只见 125/3131 表，待产线授权决策用高权限账号扫描补齐）
5. **ROCKETMQ topic 定义未实现**（域码 UNSUPPORTED_RESOURCE_TYPE 诚实归因中；需要时做 mqadmin topicConfig 采集）
6. **内存检索设施类的物理删除**（1.0.17 行为退役默认关，代码留作回退闸——观察一个版本后可删：LogicalGroupQueryEngine/SnapshotStore/MaintenanceService/BootstrapChecker + logical_group 表 + memorySearchEnabled 配置键）
7. **quotehub/.env 的 QUOTEHUB_RELEASE_* 凭据段**：工作区已恢复未提交（23:02 清空是否用户有意待确认——有意则不提交+移出 git 跟踪；误伤则提交）

## 5. Playbook

```powershell
# 后端全量 / 前端全量
cd infrastructure-spring-boot-starter; mvn -o clean test
cd infrastructure-spring-boot-starter\console; npm test; npx tsc --noEmit
# 发布（自带全量；发完核字节）
cd infrastructure-spring-boot-starter; mvn clean deploy
# 本地栈（7788）：起 → 刷 token → 验证
cd d:\idea_project\spring-starter-integration-platform
python infra-w3-audit\local-run-quotehub.py
python infra-w3-audit\local-profile-api.py
# 产线 API 通道：PowerShell Invoke-WebRequest（python urllib 502 坑）或 playwright
# 产线 token 自签：python infra-w3-audit\w8-prod-token.py（SSH 读产线 JWT_SECRET）
# 产线 deploy：cd D:\idea_project\quotehub\scripts; $env:PYTHONIOENCODING='utf-8'; python release.py --project-root .. --mode deploy
# PG 侧直查：infra-w3-audit\w8-pg-count.py（各表行数）/ w8-qa-dwd-sources.py / w8-partial-diag.py
# UI 验证：$env:NODE_PATH='D:\nvm\node_global\node_modules'; node infra-w3-audit\<脚本>.cjs
```

## 6. 提升空间（五维度候选池——用户点名的方向，按价值/成本排序）

### 6.1 产品化

1. **收录收敛观察台**：scan_state 完成度看板（SUCCESS/PARTIAL/未调度三态 + 凭据失败来源清单 + 「修复凭据后点重扫」闭环）——当前只能 SQL 直查，运营不可见
2. **凭据失败自愈**：READONLY_VERIFICATION_FAILED 来源的指数退避重试已有，加「连续 N 次失败后告警+修复指引」（ro 密码轮换窗口是主因——实测凭据正常但历史瞬时失败 59 例）
3. **prod 观察门重设计**（安全模型待办 #2）：高权限账号接入时的「平台只读保证」声明式校验（语句级 EXPLAIN 预检）
4. **定义区补全**：ROCKETMQ topic 定义（mqadmin topicConfig）、PG 视图/物化视图定义文本与列快照（BACKLOG #15）

### 6.2 场景化

1. **「这表谁能连」完整答案页**：表→连接配置×业务线视图（哪些业务线的连接池能访问它——spider 案例的通用化：从「坐标列表」升维到「业务可达性地图」）
2. **血缘上下游**：库包含表（已有）的反向——「这张表被哪些视图/物化视图引用」（PG information_schema.view_table_usage 可采集）
3. **跨环境一致性对拍**：同名表 qa/prod 结构漂移字段级对比（structureFingerprint 已有——做字段级 diff 视图，发版前自查神器）
4. **连接配置缺口提示**：「这个库在 Nacos 只被 spider 一个配置登记」（qa_dwd_bond 案例）——收录拓扑的异常检测（单来源覆盖的库标黄）

### 6.3 用户体验

1. **搜索意图识别**：~~输入 `xxx_conn.properties` 直跳连接中心该配置~~（1.0.22 已落地）；~~输入 `库.表` 拆成 parentPath+keyword 精确筛选~~（2.0.43 已落地，见下）；**待做**：输入实例名聚合该实例全部资源
   - 2.0.43 `库.表` 实现纪律：做成**可点建议**而非自动改写。Kafka Topic / ES 索引名（`order.created.v1`）合法含点号，不能替用户断定其为「库.表」。故仅在**恰好一个点号且两侧均为标识符**时提示；多点号、前导/尾随点号、含空格一律不判定；连接配置后缀（`.properties` 等）意图优先级更高。
   - 为何必须拆：整串走 BM25 `|||` 是 OR 语义（含库名**或**含表名的一切都召回），拆成 `parentPath=库` + `keyword=表` 才是精确命中。
2. **位置卡实例拓扑**：位置组卡加「同实例其他资源」快捷入口（实例→其下全部库/表）
3. **空态扫描进度实况**：目录未收敛时空态显示「首轮扫描进行中 x/y 来源」（当前只静态文案）
4. **详情页性能**：大 mapping/DDL 的虚拟滚动（>500 行的定义文本当前一次性渲染）

### 6.4 智能化

1. **扫描调度来源优先级**：用户最近搜索/查看过的来源优先扫（热度驱动的调度——cold start 时用户关心的源先就绪）
2. **凭据轮换窗口识别**：READONLY_VERIFICATION_FAILED 的瞬时失败与凭据轮换的相关性学习（轮换窗口自动退避+窗口后自动恢复）
3. **连接配置推荐**：「这个库还没有数仓业务线配置」→ 推荐补登记文案（基于库名业务线归属推断）
4. **搜索相关性排序**：精确命中 > 前缀 > 子串的权重已有——加「最近查看过的资源提权」

### 6.5 可视化

1. **连接拓扑图**：实例→库→表→连接配置的关系图（spider/数仓案例一目了然——当前只有文本列表）
2. **扫描进度甘特图**：首轮/周期扫描的来源级时间线（哪个源慢/失败一眼可见）
3. **目录仪表板**：收录量趋势/环境分布/结构漂移率/凭据健康度（现在只有 catalog-stats 四个数字）
4. **DDL/mapping 差异视图**：跨环境结构漂移的字段级 diff（added/dropped/type-changed 三列对照）

### 6.6 可阅读性

1. **错误域码的用户可行动指引库**：每个域码带「为什么+怎么办」（当前只有一句文案——比如 READONLY_VERIFICATION_FAILED 应指引「ro 凭据连通性，检查账号密码/权限」）
2. **mapping 字段类型中文注释**：ES 字段类型的用途说明（keyword/text/date 的选型含义）
3. **Nacos 坐标可点击复制三段**（namespace/group/dataId 分击复制——当前整串复制）
4. **长资源名悬浮全名**（截断处的 title 已有——加点击复制全名）

## 7. 关键文件地图

- 后端：`catalog/InfrastructureResourceLocatorServiceImpl.java`（搜索/详情/定义/能力位/权威定位数据源）、`catalog/LogicalGroupQueryEngine.java`（已退役默认关）、`scanner/PgDdlBuilder.java`、`core/DefaultElasticsearchCatalogDataPlane.java`（ES 定义提取）、`config/InfrastructureDataSourceConfig.java`（PG 独立数据源）、`web/InfrastructureExceptionHandler.java`
- DDL：`src/main/resources/infra-schema-pg/V1__infrastructure_pg_base.sql`（10 表 PG 方言）
- 前端：`console/src/pages/ResourceLocatorPage.tsx`（资源中心+详情）、`pages/resourceLocatorView.ts`（全部呈现纯函数：groupLocationsByPosition/primaryPositionSummary/structureVariantOptionLabel/databaseColumnText）、`pages/ConnectionsPage.tsx`、`pages/connectionsView.ts`、`pages/crossModuleNav.ts`、`pages/infrastructure.css`（flex 链/sticky/深色变量）
- 测试：`src/test/**`（2504）+ `console/tests/*Contract.test.ts`（契约锁）+ `resourceLocatorView.test.ts`（纯函数）
- 验证脚本：`infra-w3-audit/w5-*`（DDL 对拍）、`w6-*`（走查/导航）、`w7-*`（审计/深色）、`w8-*`（PG POC/迁移/产线恢复/flex/归并/ES 定义）
- 文档：docs/BACKLOG.md、docs/PRODUCTIZATION.md、docs/history/、本文件
