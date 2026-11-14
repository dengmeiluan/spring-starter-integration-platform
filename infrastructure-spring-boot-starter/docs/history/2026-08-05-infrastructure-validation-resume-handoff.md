# QuoteHub 基础设施模块 —— 恢复交割（自包含）

更新时间：2026-08-05
状态：**多轮代码已完成、门禁曾全绿，但全部未提交；当前新增"迁库到腾讯云"背景，配置层有双云并存现状，需验证与收尾**

> 本文档面向**新开会话**，自包含。读完即可接手，不依赖任何对话记忆。

---

## 0. 30 秒定位（新会话先读这段）

**你在做什么**：QuoteHub 的「基础设施 / 资源定位」模块，一个观测公司内部多云（阿里云 + 腾讯云）基础设施资源（MySQL/PG/Redis/ES/MQ/Nacos 等）的只读治理平台。

**代码在哪**（唯一工作区，别用错目录）：
```
D:\idea_project\quotehub\.worktrees\infrastructure-validation
```
分支：`codex/infrastructure-validation`，基线 commit `f778712`。

**当前卡点**：工作树累积了 312 项改动（已暂存 38 文件 / 未暂存 108 文件 / 未跟踪 179 个），跨**多轮**工作未提交。最近用户提出**新背景**——公司在迁库，阿里云 UAT/QA 的 RDS 与 ES 逐渐不可达，需重点验证**腾讯云**侧配置。本交割补齐这层背景。

**第一件事**：不要急着写代码。先跑 §5 的门禁命令确认当前状态，再决定是验证腾讯云配置、还是继续未完成的浏览器验证（§7）。

---

## 1. 唯一工作区与分支

```text
路径：D:\idea_project\quotehub\.worktrees\infrastructure-validation
分支：codex/infrastructure-validation
基线：f778712 (fix: clarify infrastructure catalog recovery)
最近提交：均为基线及更早（本工作树所有新工作都还 "未提交"，git log 看不到）
```

⚠️ **关键陷阱**：该工作树累积了多轮改动，`git status --short` 约 **312 项**，远大于单轮任务。提交时必须**精确挑选**本任务文件，别把跨轮内容混进同一个 commit。

---

## 2. 迁库背景与双云配置现状（本次新增重点）

### 2.1 业务背景（用户 2026-08-05 说明）

公司在**迁库**：阿里云 UAT/QA 的 RDS 数据库与 ES 正在变得**不可达**（下线/迁移中）。后续验证要**重点放在腾讯云**侧配置。

### 2.2 配置文件事实（实读 `.env` + `application.yml`）

主库 / 缓存（`backend/.env`，2026-08-05 17:57）：
```
QUOTEHUB_DB_URL     → pc-uf6m1w8l4i301u655.rwlb.rds.aliyuncs.com (阿里云 PolarDB)   ⚠️ 仍是阿里云
REDIS_HOST          → r-uf6whjg0sb78oqq66b.redis.rds.aliyuncs.com (阿里云 Redis)    ⚠️ 仍是阿里云
excel-plugin / ai-usage datasource（application.yml 硬编码）→ 阿里云              ⚠️ 仍是阿里云
```

Nacos 数据面实例（`application.yml` `nacos-data-plane-instances`，**已是双云并存**）：

| 配置 key | provider-type | server-address（来自 .env） | 状态 |
|---|---|---|---|
| `aliyun-qa` | `ALIYUN_MSE` | `mse-4d0af020-nacos-ans.mse.aliyuncs.com` | 阿里云 |
| `aliyun-uat` | `ALIYUN_MSE` | `mse-975298c0-nacos-ans.mse.aliyuncs.com` | 阿里云 |
| `tencent-qa` | `TENCENT_MSE` | `mse-5ac47200-nacos-ans.mse.aliyuncs.com` | **腾讯云** ✅ |
| `tencent-uat` | `TENCENT_MSE` | `mse-95a386b0-nacos-ans.mse.aliyuncs.com` | **腾讯云** ✅ |
| `aliyun-prod` | `ALIYUN_MSE` | `mse-2e1b1f50-nacos-ans.mse.aliyuncs.com` | 阿里云（生产） |

注意：`.env` 里 `QUOTEHUB_NACOS_TENCENT_*` 的值实际仍是 `*.aliyuncs.com` 域名——这是**阿里云 MSE 托管的腾讯云侧命名空间**（MSE 是阿里云微���务引擎，腾讯云资源也注册在阿里云 MSE 实例里）。不是腾讯云原生 TSE。命名容易误导，**不要假设 `.aliyuncs.com` 后缀等于"不可达"**——可达性取决于该 MSE 实例是否仍在运行。

### 2.3 ⚠️ 高风险发现：`TENCENT_MSE` 在代码枚举中不存在

`InfrastructureProviderType` 枚举（`catalog/InfrastructureProviderType.java`）只有：
```java
public enum InfrastructureProviderType { ALIYUN, NACOS, SELF_HOSTED }
```
**没有 `TENCENT_MSE`。**

但 `application.yml` 的 `nacos-data-plane-instances.*.provider-type` 配了 `TENCENT_MSE`。该字段在 `InfrastructureProperties` 中是 **String** 类型（不直接映射枚举）。需确认：腾讯云数据面实例在运行时如何被消费——若某处 `InfrastructureProviderType.valueOf("TENCENT_MSE")` 会直接抛 `IllegalArgumentException`。

**接手第一优先级**：追踪 `TENCENT_MSE` 这个字符串从配置到运行时的完整消费链，确认：
1. 它是否仅作为展示标签（安全）？
2. 还是会被转成枚举参与匹配（会炸）？
3. 腾讯云 qa/uat 实例当前是否真的能连上并扫到资源？

线索：`NacosConnectionProvider#providerType()` 返回 `NACOS`（枚举），`InfrastructureAllowedLocation#getProviderType()` 在 L124 与 `NACOS` 比较。看 `InfrastructureSourceMetadataEnricher`、`InfrastructureConnectionDeduplicator`（用 String normalize 比较）判断 `TENCENT_MSE` 是否被当 distinct provider 去重。

---

## 3. 已完成的工作（跨多轮，均未提交）

按时间倒序，最近的三轮（详见各自交割/计划）：

| 轮次 | 主题 | 交割/计划文档 |
|---|---|---|
| 最近 | 资源定位：检索模式 + 表/字段备注 + 生产只读观测 | `docs/handoffs/2026-07-31-resource-locator-search-comments-production-observe-handoff.md` + `docs/superpowers/plans/2026-07-31-resource-locator-search-comments-production-observe.md` |
| 更早 | 持久化事实底座（连接中心大改） | `docs/handoffs/2026-07-31-infrastructure-productization-handoff.md` |
| 更早 | 逻辑资源定位、能力清单、审计 | `docs/superpowers/plans/2026-07-31-infrastructure-*.md` 系列 |

最近一轮的三个阶段（A/B/C）改动面见上一份交割 §4，此处不重复。**21 处设计偏离裁决表**在计划文档 `## 0. 与设计文档的偏离说明`（L7-L34），是返工高发区，接手后若发现"代码和设计文档不一致"先查那张表。

---

## 4. 红线（绝对不能碰，改动即破坏交付）

摘自上一份交割 §5，仍生效：

1. **生产不提供任何写入凭证或入口。** `observeOnlyAction` 只含 `OPTIONS/SEARCH/DETAIL`；`CONSOLE_LINK` 刻意排除。
2. **`VERIFY`/`REFRESH`/`LIVE_SEARCH`/`DEEP_SCAN` 继续要求 config 权限**，`requiresConfig` 不放宽。
3. **观测开关关闭时，生产行为必须与改动前逐字一致**（含错误码）。
4. **Nacos 数据面三道拦截不动**（`addNacosDataPlaneLocations`、`validDataPlaneRegistrations`、`DATA_PLANE_NAMESPACE` 正则）。用户只放开**登记**链路。
5. **`requireLiveSearchEnvironment` 对 prod 无条件拒绝**，实时搜索永不进生产。
6. **`requireConnectionDataId` 的 `(prd|prod|production)` 正则不改**——生产 dataId 必须避开这三个词。
7. **生产环境不下发 Nacos 坐标到前端**（`/options` 不新增 namespace/group/dataId 字段）。
8. **`verifyResolved` 完全不动**（偏离 #17：会死锁）。

---

## 5. 门禁命令（先跑，确认当前状态）

上一份交割记录的门禁（2026-07-31 实测全绿）：

| 门禁 | 命令 | 上次结果 |
|---|---|---|
| 后端全量 | `cd backend; mvn -o test` | 1860 tests, 0 fail/0 error/0 skip |
| 后端子集 | `cd backend; mvn -o "-Dtest=*Infrastructure*,DatabaseResourceScannerTest" test` | 833 tests, 全绿 |
| 前端类型 | `cd frontend; npx tsc -p tsconfig.app.json --noEmit` | 退出码 0 |
| 前端单测 | `cd frontend; node --test --test-reporter=tap "tests/*.test.ts"` | 326 pass / 0 fail |
| 前端构建 | `cd frontend; npm run build` | built in 12.60s |

⚠️ **这些数字是 2026-07-31 的**，工作树之后又有改动（前端 `.tsx`/测试有 unstaged 变更）。**接手后必须重跑确认**，别假设仍绿。Maven 需用 classworlds launcher 方式启动（见 §8）。

---

## 6. 配置消费快速导航

```
.env                                    后端启动环境变量（主库/Redis/Nacos 坐标/开关）
backend/src/main/resources/application.yml     主配置（datasource/redis/infra 各块绑定 ${} 占位）
backend/src/main/resources/application-dev.yml dev profile 覆盖（飞书回跳/release/gitlab 内网地址）
```

`spring.config.import` 在 application.yml L7-10 指向 `optional:file:.env[.properties]` 和 `optional:file:../.env[.properties]`——即后端从 `backend/.env` 或工作树根 `.env` 加载。当前 `.env` 在**工作树根**（非 backend/）。

关键开关现状（`.env`）：
```
QUOTEHUB_INFRA_ENABLED=true
QUOTEHUB_INFRA_PRODUCTION_ENABLED=true                                   # 生产目录已开
QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_ENABLED=true                       # 生产观测已开
QUOTEHUB_INFRA_PRODUCTION_PRODUCTS=MYSQL,...,ELASTICSEARCH,...            # 产品白名单（很宽）
QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_PRODUCTS=MYSQL,...,ELASTICSEARCH,...
```
> 注意：上一份交割 §7.4 说"默认关闭"，但 **`.env` 当前已全部打开**。这是与上轮交割的差异点，接手要留意。

---

## 7. 下一步（按优先级）

### 7.1 验证腾讯云配置（本次新背景驱动，最高优先）

1. 起后端（`§8` 命令，端口 7788，必须带 dev profile）
2. 确认腾讯云 qa/uat Nacos 实例能否连上（看启动日志 `InfrastructureConnectionRefreshScheduler` 的刷新结果）
3. 追踪 `TENCENT_MSE` 字符串消费链（§2.3 风险）
4. 若阿里云 RDS/ES 真不可达，确认主库连接（`QUOTEHUB_DB_URL`）是否需切到腾讯云——**这超出本模块范围，是平台级迁库决策，需用户确认**

### 7.2 浏览器验证（上一轮欠的，未完成）

需先起后端 7788 + 前端 5173（`strictPort`，不能漂 5174，否则飞书登录与 iframe postMessage origin 校验失效），登录凭据 `deng_test / 111111`（admin 角色，有 infra:view+config）。

- **阶段 A**：匹配模式三选项切换、精确能查到包含查到的同名表、筛选写 URL 可复现、表格滚动 `window.scrollY=0`
- **阶段 B**：抽屉表备注 + 字段备注，MySQL 与 PG 两种源都验
- **阶段 C**：prod 选项可见、生产 Tag 悬浮文案、只读 Alert、只选 prod 时刷新禁用

### 7.3 提交策略（上一轮规划，待执行）

按阶段分三次：
1. `feat: add exact and prefix match modes to resource locator search`
2. `feat: surface table and column comments in resource locator`
3. `feat: allow read-only production observation in resource locator`

每次提交前 `git status`/`git diff --stat` 精确核对范围，**工作树有跨轮累积，别混提交**。

---

## 8. 复现命令（Maven / 前端 / DB）

```powershell
# === 后端 ===
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\backend

# Maven 不能直接 mvn（环境问题），必须用 classworlds launcher：
java -classpath "D:\setup_app\apache-maven-3.9.9\boot\plexus-classworlds-2.8.0.jar" `
  -Dclassworlds.conf="D:\setup_app\apache-maven-3.9.9\bin\m2.conf" `
  -Dmaven.home="D:\setup_app\apache-maven-3.9.9" `
  -Dmaven.multiModuleProjectDirectory="$PWD" `
  org.codehaus.plexus.classworlds.launcher.Launcher -o test
# 输出含 GBK 中文，需 2>&1 | iconv -f GBK -t UTF-8 才能看错误

# 启动后端（必须带 dev profile + 端口）：
java -jar target/quote-hub-admin-0.0.1-SNAPSHOT.jar `
  --spring.profiles.active=dev --server.port=7788

# === 前端 ===
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\frontend
npx tsc -p tsconfig.app.json --noEmit                       # 类型检查
node --test --test-reporter=tap "tests/*.test.ts"           # 单测
npm run dev                                                 # 起 5173（strictPort）

# === DB 只读核对（venv 固定路径）===
cd D:\idea_project\quotehub
& "scripts\.venv\Scripts\python.exe" scripts\db_tool.py tables
& "scripts\.venv\Scripts\python.exe" scripts\db_tool.py schema infra_resource_catalog
# SQL 里字面 % 必须写 %%（否则 IndexError）；查不到表返回 (no rows) 不报错
```

---

## 9. 本模块历次踩坑（省时间）

1. **mvn `-q` 假绿灯**——全绿时不打印 `Tests run`，与"测试被跳过"无法区分。必须不带 `-q` 且过滤 `Running com` 确认真跑了。
2. **PowerShell `Select-String` 读中文 md 乱码**——读文档必须用文件读取工具。
3. **`Grep` 类工具裁掉匹配行前导空白**——判断缩进必须完整读文件。
4. **前端契约测试锁死字面形状**——`resourceLocatorPageContract.test.ts` 把 `.tsx` 读成字符串做正则断言，改结构/文案前先跑测试看哪些 `assert.match` 红。
5. **AntD 6 的 `Alert` 用 `title` + `description`，不是 `message`**。
6. **`db_tool.py` SQL 字面 `%` 写 `%%`**。
7. **InnoDB 冷缓冲池假性能问题**——首次查询慢，连测两次稳定。别拿第一次数字下结论。
8. **子代理默认读 IDE workspace 根目录，不是真实 worktree**——派子代理必须显式写死绝对路径 `D:\idea_project\...`，且对其结论独立取证。
9. **表名是 `infra_resource_catalog`**（不是 `infrastructure_resource_catalog`），查错名 `db_tool.py schema` 返回 `(no rows)` 不报错，易误判。
10. **搜索 API 是 GET**（前端 `request.get` + 后端 `@GetMapping`），不是 POST。
11. **映射器兜底（UX-10）**：reasonCode/errorCode 未收录时绝不回退打印原始机器码，落通用友好文案。
12. **资源中心「重新查询」(SyncOutlined) vs「重新扫描来源」(ReloadOutlined)** 图标语义已分家，别混用。

---

## 10. 需求与设计文档索引（深挖时用）

```
docs/handoffs/infrastructure-requirements-baseline.md          # 121 条需求基线（SAFE/RES/UX/DB 编号）
docs/handoffs/infrastructure-requirements-traceability.md      # 需求 ID → 阶段 → 证据
docs/handoffs/2026-07-31-infrastructure-productization-handoff.md  # 上一阶段（持久化事实底座）
docs/handoffs/2026-07-31-resource-locator-search-comments-production-observe-handoff.md  # 最近一轮详版
docs/superpowers/specs/2026-07-31-resource-locator-search-comments-production-observe-design.md
docs/superpowers/plans/2026-07-31-resource-locator-search-comments-production-observe.md  # 含 21 处偏离裁决表
```

---

_本文档由 2026-08-05 会话基于真实工作树状态 + 历史交割生成，新会话可直接接手。_
