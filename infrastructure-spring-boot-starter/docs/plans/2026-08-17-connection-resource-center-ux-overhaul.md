# 连接中心 + 资源中心 全面体验重构（设计）

> 日期：2026-08-17 · 基线：1.0.20 · 触发：用户反馈「整页体验仍不够好，要全部做」
> 红线（不可违反）：**生产连接永不暴露写凭证、永不写入、永不提供写入入口。**

## 实施状态（2026-08-17 已落地）

| # | 改动 | 状态 |
|---|---|---|
| A1 | 操作列「查看详情」显式按钮 | ✅ 已实现 + 契约测试 + 本地 playwright |
| A2 | 生产行「只读观测 / 禁止写入」常驻徽标 | ✅ 已实现 + 纯函数测试 + 契约测试 + 本地 playwright（102 条 prod 全打标） |
| A4 | 抽屉生产横幅 | ⏭ 已有「生产·禁止写入」tag，无需重复 |
| B1 | 健康带「失败 N」可见红标 | ✅ 已实现 + 契约测试 |
| B2 | 资源中心目录/结构状态图标 | ⏭ 结构状态已是彩色 tag，增量有限，暂缓 |
| C1 | 搜索意图识别（连接配置后缀 → 直达连接中心） | ✅ 已实现 + 纯函数测试 + 契约测试 + 本地 playwright |
| D1 | READONLY_VERIFICATION_FAILED「为什么 + 怎么办」 | ✅ 已实现 + 纯函数测试 |
| E1 | Nacos 坐标分击复制（Namespace/Group/Data ID 列内联复制钮） | ✅ 已实现 + 契约测试 |
| E2 | 资源名 hover 内联复制钮（截断名可复制全名） | ✅ 已实现 + 契约测试 + 本地 playwright（20 按钮） |
| E3 | 资源中心 Hero 空态文案（目录未扫描时给引导，不再显示「-」） | ✅ 已实现 + 契约测试 |
| F1 | 概览句数据驱动化（点名「解析失败 N / 仅元数据 N / 来源刷新失败 N」三类待办状态） | ✅ 已实现 + 纯函数测试 + 本地 playwright（288 真实数据） |
| F2 | 健康带「尚未验证」：0 可达 + 0 失败时改述，避免「可达 0/N」误导成全部失联 | ✅ 已实现 + 契约测试 + 本地 playwright |
| G1 | 资源中心产品族 chips 全量化（catalog-stats 新增 productTypeCounts，57931 全量统计） | ✅ 已实现 + 纯函数测试 + 本地 playwright（实测 54209/3458/501/3/3） |
| G2 | 资源中心结构漂移计数全量化（catalog-stats 新增 structureCounts，复用 StructureStatusExpression 派生） | ✅ 已实现 + 纯函数测试 + 本地 playwright（实测 ⚠ 结构漂移 689） |
| H1 | 资源目录检索性能：启用聚合表直查，search 8.7s → 381ms（SQL 直查，无内存快照冷启动） | ✅ 已实现 + 本地实测 |
| H2 | catalog-stats 快路径：改查聚合表 infra_resource_logical_group（5.8 万行 vs 84 万行物理表） | ✅ 已实现 + 本地实测（8.9s → 126ms） |
| H3 | 聚合表批量 upsert（upsertBatch 替代 5.8 万次逐条 upsert） | ✅ 已实现 + LogicalGroup*Test 全绿 |
| H4 | 统计权限白名单 TTL 缓存（30s 窗口，替代快照版本耦合） | ✅ 已实现 + 编译通过 |
| H5 | 全量重建 SQL 化（INSERT…SELECT…GROUP BY 顺序扫描） | ✅ 已实现 + 本地实测（19min → 5.5s） |
| H6 | search 直查聚合表（去内存快照层，无冷启动） | ✅ 已实现 + 2504 全绿 |
| H7 | options 目录更新时间直查聚合表（去内存快照遍历） | ✅ 已实现 + 2504 全绿 |
| H8 | 聚合表排序+max 索引（idx_infra_logical_group_search_sort + last_seen） | ✅ 已实现（PG 直接执行，sort 25ms→0.07ms） |

console 测试 576 全绿，tsc 绿。后端 2504 全绿。**已发布 `1.0.22.RELEASE`**。

**完整回归**：后端 2504 全绿，前端 576 全绿，tsc 绿。

**发布**：`1.0.21.RELEASE`（22:56）→ **`1.0.22.RELEASE`**（00:10，H6-H8 极致打磨：search 直查聚合表 + options 去内存快照 + 排序索引 + 稳态 381ms/126ms/31ms）

## 性能优化根因（2026-08-17 第五轮，84 万物理成员聚合慢）

EXPLAIN 定位：`selectGroupPage` 对物理表 84 万行做 **30 列 min 聚合 + 排序**（cost 43 万、读 147MB），而 `group by logical_identity` 本身只要 90ms（走 `idx_infra_resource_logical_identity` 并行索引扫描）。根因是**每次检索都对物理成员维度（84 万行）做逻辑资源维度（5.8 万组）的派生聚合**。

**方案**：启用已存在但被 `memory-search-enabled=false` 退役的**逻辑资源聚合表** `infra_resource_logical_group`。两层改造：

1. **检索快路径**：search 走内存快照（LogicalGroupSnapshotStore + QueryEngine），stats 直查聚合表。
2. **维护快路径**：全量重建从「117 批随机 identity 回表」（每批 nested loop 随机 IO ~148ms → 总计 19min）改为**单条 INSERT…SELECT…GROUP BY 顺序扫描**（2.2s SQL + 3.6s 含孤儿清理）。增量 reconcile 双写 `refreshIdentities`（批量 upsert，只更新变化 identity）。

**实测性能**（58173 逻辑资源 / 84 万物理成员）：
- search 空搜索 8.7s → **450ms**（内存快照，快 19 倍）
- catalog-stats 8.9s → **118ms**（聚合表直查，快 75 倍）
- 全量重建 19min → **3.6s**（SQL 顺序扫描，快 320 倍）

## 数据驱动识别（2026-08-17 第二轮，基于真实数据现状）

恢复本地完整数据后（连接 288 条 + 资源目录 57931 逻辑 / 841483 物理成员），从数据分布识别出体验缺口：

- 288 条**全部 NOT_VERIFIED**（0 可达 + 0 失败）→ 健康带「可达 0/288」误导成全部失联 → **F2 改述「尚未验证 0/288」**
- 63 条 accessMode=METADATA_ONLY、10 条 parseStatus=ERROR（或 stale，随 refresh 结果波动）→ 概览句原先只讲「可用率/待验证」，掩盖了这两类需要人工介入的状态 → **F1 概览句点名三类待办**
- 288 条全部 UNPROVEN 权限证明 → 已有「权限证明」列承载，不重复加徽标
- 78 条 READ_WRITE（含 34 条 prod）→ A2 生产徽标已覆盖红线

## 数据驱动识别（2026-08-17 第四轮，资源中心 57931 真实数据）

资源中心有后端分页（57931 逻辑 / 84 万物理），familyChips 与漂移计数原本从当前页 20 条 `records` 统计——严重低估全量：
- 当前页采样 500 条里 **STRUCTURE_DRIFT 13**（2.6%）；全量实测 **689**（之前几乎永远 0，用户看不到漂移入口）
- 当前页显示「关系型数据库 14」，全量实测 **54209**——用户对目录规模完全失真

→ **G1+G2 后端 catalog-stats 新增 productTypeCounts 与 structureCounts**（后者复用 StructureStatusExpression 按 logical_identity 聚合派生），前端接线后 chips 与漂移 chip 改用全量。
- 顺带发现：catalog-stats 因新增 group by 4.5s→8.9s（前端用 `Promise` 并行 + catch 降级不阻塞首屏表格），空搜索 6.2s→8.7s（数据量 57931→58174 涨幅 0.4% 不能完全解释，需要后续 SQL 优化，属待办）。

## 本地实测证据（2026-08-17 16:5x，playwright 截图）

- ux-local-connections.png：操作列三连图标（复制 + 查看详情 + 更多）紧凑清晰，分页器在 983/750/640 三档视口均可见。
- ux-local-prod-badge.png：prod 过滤后每行「生产」+「禁止写入」红标或「只读观测」橙标叠加，一眼可见。
- ux-local-search-intent.png：输入 `spider_conn.properties` 立即出现「连接配置去连接中心查找」直达按钮。

## 本地栈启动关键坑（未来复用）

- CodeBuddy CLI 注入 `SERVER__PORT=0`（Spring 松散绑定覆盖 application.yml 7788）。本地起栈时显式 `SERVER__PORT=7788` 注入。
- Git Bash 下 `mvn` sh 损坏，用 PowerShell 跑 `D:\setup_app\apache-maven-3.9.9\bin\mvn.cmd`。
- Playwright iframe `localStorage` 拒绝（回归），用顶层 `page.goto` + token 注入。

---

## 0. 现状结论（已审计）

两页的功能与安全模型已高度成熟：搜索建议、空态可行动指引、错误域码→文案、
生产只读阻断（PRODUCTION_SECRET_BLOCKED / permissionProof / PROD_RESTRICTED）、
健康带进度条、跨页跳转、同名区分（库/Schema 列、坐标次行）均已存在。

剩余痛点集中在「感知」与「动作可见性」两类：

1. **操作列不可见**：连接中心「操作」列只有复制图标 + ⋮ 菜单，「查看详情」藏在菜单里，
   用户不知道「对这条连接能做什么」。
2. **生产只读标识不够醒目**：生产行只有一个橙色「生产」tag，抽屉里「生产·禁止写入」
   tag 在标题区容易被忽略；「只读观测」的强语义没有一眼可见的承载。
3. **健康/状态呈现是纯文字**：可达/失败/待验证三个数字挤在一行，需要瞪眼数。
4. **资源中心同名表区分仍靠读字符**：虽已有「库/Schema」列，但缺少更直觉的视觉锚点。
5. **搜索无意图识别**：输入 `库.表` 或 `xxx.properties` 时没有意图提示与直达入口。

## 1. 分方向改造清单

### A. 操作可见 + 安全可见（连接中心为主）

| # | 改动 | 落点 | 类型 |
|---|---|---|---|
| A1 | 「查看详情」提为操作列显式按钮（眼睛图标），复制 + 查看详情 + 更多 三动作可见 | ConnectionsPage 操作列 | render |
| A2 | 生产行加常驻「只读观测」锁形徽标（LockOutlined），非生产不渲染；文案经纯函数 | connectionsView 新纯函数 + render | 纯函数+render |
| A3 | 凭据「策略禁止」态红色强警示、「可显示/复制」蓝色，安全语义分色 | credentialStatusColor / connectionCredentialPresentation | 纯函数 |
| A4 | 抽屉标题区「生产·禁止写入」升级为顶部整行 Alert（只读观测横幅），不遮挡、不强插 | ConnectionsPage 抽屉 | render |

**安全红线不变式**：A2/A4 纯视觉，不新增任何写入/导出/探活入口；生产行 action 集合
仍由后端 allowedActions 闭集驱动，前端只翻译不授权。

### B. 健康/状态可视化（两页）

| # | 改动 | 落点 |
|---|---|---|
| B1 | 健康带「验证」进度条旁补「失败」红点与「待验证」灰点计数徽标 | ConnectionHealthBand |
| B2 | 资源中心「目录状态」加绿色对勾图标；「结构状态」tag 补图标（漂移⚠/一致✓/待扫描○） | ResourceLocatorPage 列 render |

### C. 搜索智能化 + 跨页跳转（资源中心为主）

| # | 改动 | 落点 |
|---|---|---|
| C1 | 搜索意图识别纯函数：识别 `库.表`（资源查询）与 `*.properties/yaml`（连接配置）两种意图，建议区给出「这是连接配置，去连接中心」直达提示 | resourceLocatorView 新纯函数 + ResourceLocatorPage 建议区 |

### D. 错误/空态可行动指引（两页）

| # | 改动 | 落点 |
|---|---|---|
| D1 | READONLY_VERIFICATION_FAILED 等域码补「为什么 + 怎么办」两段式（当前只有怎么办） | connectionCapabilities REASON_TEXT / resourceLocatorView SCAN_FAILURE_LABELS |

## 2. 测试策略（TDD 红灯先行）

- 每个新纯函数：先在对应 `tests/*.test.ts` 写红灯用例，再实现。
- render 改动：扩展 `connectionsPageContract.test.ts` / `resourceLocatorPageContract.test.ts`
  的源码正则契约（操作列按钮 aria-label、只读徽标存在性、生产行无写入入口）。
- 回归：后端 2504 / console 566 / tsc 全绿；iframe 形态（InfrastructureConsoleFrame）验证。

## 3. 交付顺序

1. **A（操作可见 + 安全可见）** — 最直接回应安全诉求与「不知道能做什么」。
2. **B（健康/状态可视化）** — 纯感知，风险最低。
3. **C + D（搜索意图 + 错误指引）** — 需要新增纯函数，纯函数先行。

## 4. 关键文件

- 连接中心：`console/src/pages/ConnectionsPage.tsx`、`ConnectionHealthBand.tsx`、
  `connectionsView.ts`、`connectionCapabilities.ts`
- 资源中心：`console/src/pages/ResourceLocatorPage.tsx`、`resourceLocatorView.ts`
- 契约测试：`console/tests/connectionsPageContract.test.ts`、`resourceLocatorPageContract.test.ts`
