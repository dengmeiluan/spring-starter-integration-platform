# 基础设施控制台：微信扁平化重建 + MCP 外部接入 + 顶级开源工程化重构（主设计）

> 状态：设计稿（待用户审）· 日期：2026-11-12 · 类型：架构级主设计（含分期分解）
> 参照项目：`D:\idea_project\es-rebuild-spring-boot-starter`（ES 工作台 / ES Query Studio，架构与 MCP/SPI 模板）、
> `D:\idea_project\ticket-monitoring`（微信扁平化设计语言来源）。
> 本文是**主设计 + 分期分解**：每个 Phase 是一个可独立 spec→plan→implement 的子项目。
> 落地前须经用户审阅本文（brainstorming 硬门禁），再进入 writing-plans。

## 1. 目标与范围

把 `infrastructure-spring-boot-starter` 的三块控制台能力——**连接中心 / 资源中心 / 平台链接**——
按两个参照项目重构为「顶级开源工程」形态，并新增 MCP 外部接入：

1. **微信扁平化 UI 重建**：以 ticket-monitoring 的 `r364-flat` 设计语言替换当前玻璃紫渐变主题；
   把三页 monolith（连接 4725 行 / 资源 3872 行 / 平台 519 行）拆成清晰的 features/components/pages 架构。
   **保留 React 19 + antd 6 栈**（用户决策 Q1），**保留 72 个契约测试与已验证行为**做安全网。
2. **MCP 外部接入**：照搬 ES 工作台两层 MCP——Java 服务端 `/mcp`（streamable-HTTP + 兼容 SSE，
   API-key 配额 + 审计）+ 零依赖 Node `.mjs`（stdio→HTTP 桥 + 安装/探测 CLI）。三中心能力按 action 型分组工具暴露。
3. **顶级开源工程化重构**：治理文件全集、双语 README、CI parity 门禁、可复现构建、
   `examples/demo-host` 式最小宿主示例；**不留包袱**＝清洁架构，不是丢弃已验证行为。
4. **SPI 抓手（quotehub）**：对齐 ES 工作台 `mode=client`（嵌宿主，宿主供 SPI）/ `mode=console`（独立可跑，
   内置 fallback）双模型。新增并列 `infrastructure-server`（独立 boot）与 `infrastructure-demo-host`（最小 SPI 宿主）。

### 1.1 用户已锁定的两个决策

- **Q1 前端栈**：React 清洁重构 + 扁平化（保留 React19+antd6，拆 monolith，套微信扁平令牌，保留契约测试）。
- **Q2 结构**：单库模块 + 并列 `infrastructure-server` / `infrastructure-demo-host`；库加 `mode=client/console`
  开关 + 内置 auth fallback（无宿主 SPI 时内置登录 + H2/SQLite）。尊重本仓「并列目录、仓根无 pom」约定。

### 1.2 非目标 / 硬约束

- **不破坏现有 SPI 契约**：`InfrastructureSecurityContext`（`currentUser()` / `authenticateToken(String)`）、
  `InfrastructureAuditLogger`、`InfrastructureAuditEnrichment`、`InfrastructureCache`、`InfraUser`
  （`id/username/permissions`，权限串 `infra:connection:view|config`、`infra:resource-locator:view|config`）。
  quotehub 已实现这些；嵌入模式（mode=client）的 fail-fast（`InfrastructureSpiGuard`）行为保留。
- **不建本仓仓根聚合 pom**（AGENTS.md 刻意约定）；新增 server/demo-host 为并列顶层 Maven 工程，各自继承 dm-boot-parent。
- **不丢弃已验证行为**：PRODUCTIZATION.md 章程（下一步可达性 / 文案诚实 / HTTP 首查+WS 协同 / 四态终态 /
  契约测试双锁 + 元验证 / 真实浏览器帧取证 / 壳内一屏滚动 / 主题变量同源）全部继续生效。
- **公开发版需另行明确授权**：本设计采用「顶级开源工程纪律」（结构/治理/文档/CI），但**不自动公开推送/发布**；
  构件仍走 nexus thirdparty，版本形态 `x.y.z.RELEASE`，`repackage skip=true`（核字节 BOOT-INF=0）。
- **检索底座不变**：PolarDB pg_search BM25（2.0.0 契约）保留；独立模式（mode=console）下用 H2/SQLite 的
  退化检索路径需显式设计（见 §6），不得静默改变嵌入模式行为。

## 2. 目标架构（结构）

```
spring-starter-integration-platform/
├── infrastructure-spring-boot-starter/        库本体（单 Maven 模块，继承 dm-boot-parent）
│   ├── src/main/java/io/github/dengmeiluan/infra/
│   │   ├── spi/        现有 SPI + 新增：McpKeyStore / McpCallAuditStore / 内置 auth fallback 适配
│   │   ├── core/       领域服务（行为不变）
│   │   ├── web/        REST 控制器（不变）
│   │   ├── mcp/        ★新：McpController(/mcp,/mcp/sse,/mcp/message) + McpAccessService
│   │   │               + McpToolRegistry（action 分组）+ McpToolContract（parity 源）
│   │   └── config/     AutoConfiguration + mode=client/console + @ConditionalOnMissingBean
│   ├── console/        React19+antd6 重建
│   │   ├── src/design/     微信扁平令牌唯一来源（tokens.ts → tokens.css + antd token）
│   │   ├── src/components/ 扁平 primitives（FlatTable/SegmentRail/FlatCard/FlatButton/Chip/...）
│   │   ├── src/features/{connections,resource-locator,platform-links}/  拆分后的领域组件
│   │   ├── src/pages/      薄页壳（组合 features，不再 inline 编排上千行）
│   │   └── tests/          72 契约测试（适配新结构）+ 新增扁平/parity 测试
│   └── mcp/            ★新：Node .mjs（infra-mcp-stdio.mjs 桥 / infra-mcp-cli.mjs 安装探测 / package.json）
├── infrastructure-server/        ★新并列：独立 boot（mode=console，内置登录+H2，loopback，免 quotehub）
├── infrastructure-demo-host/     ★新并列：最小 SPI 宿主示例（_sample SPI 实现 + 冒烟测试 + README 教学表）
├── docs/                         治理 + 双语文档 + 集成指南（integration/）+ 架构/设计
└── .github/                      CI：build/test、MCP 工具契约 parity、浏览器 parity、codeql、
                                  dependency-review、scorecard、release（可复现）
```

ES 工作台对照锚点：`platform/`（核心+SPI）↔ 本库 `core/spi`；`modules/console`（web+MCP+assets）↔ 本库 `web/mcp`+console 产物；
`apps/server`（独立 boot，5601，SQLite，mode=console）↔ `infrastructure-server`；`examples/demo-host` ↔ `infrastructure-demo-host`；
`mcp/*.mjs`（零依赖 stdio）↔ 本库 `mcp/*.mjs`；`ui/`（Vue+naive-ui）↔ 本库 `console/`（**保留 React+antd**，仅换设计语言）。

## 3. 微信扁平化设计系统（取自 ticket-monitoring `webui.py:7198` `<style id="r364-flat">`）

**令牌唯一来源**：重建 `console/src/design/tokens.ts`（现有同源机制保留：同时喂 antd ConfigProvider token 与
生成的 `tokens.css`）。把当前玻璃紫渐变 palette 替换为下述扁平 palette；`--qh-*` 兼容别名机制保留以免大规模回归。

### 3.1 色板（亮 / 暗）

| 语义 | 亮 | 暗 |
|---|---|---|
| canvas（页面底） | `#f1f3f6` | `#0d1116` |
| surface（卡面） | `#ffffff` | `#141a21` |
| surface-2 | `#f5f6f8` | `#1a212a` |
| surface-3 | `#eceff3` | `#232c36` |
| hair（发丝描边） | `#e6eaf0` | `#252f3a` |
| hair-2 | `#dbe1e8` | `#2e3946` |
| ink（主文本） | `#121820` | `#e8eef5` |
| ink-2（次） | `#46515f` | `#b3c0cd` |
| ink-3（弱） | `#647080` | `#8b99a9` |
| blue（品牌） | `#1a63d8` | `#6da8ff` |
| blue-hover | `#1557c0` | `#86b8ff` |
| blue-soft（选中底） | `#edf4ff` | `rgba(109,168,255,.12)` |
| blue-ring（聚焦环） | `rgba(26,99,216,.16)` | `rgba(109,168,255,.22)` |
| green / soft | `#0e8345` / `#eaf5ee` | `#4fc07b` / `rgba(.10)` |
| red / soft | `#c22a2e` / `#fdf0f1` | `#ef6b6e` / `rgba(.12)` |
| amber / soft | `#8a6200` / `#fbf4e3` | `#e0b64c` / `rgba(.12)` |
| pop（唯一 elevation） | `0 18px 50px rgba(16,24,40,.18)` | `0 22px 60px rgba(0,0,0,.6)` |

### 3.2 形态 / 字阶 / 密度

- 圆角：`--r-radius:12px`、`--r-radius-sm:9px`（控件 8px）。
- 字体：body 14px/1.5 `"Segoe UI Variable Text","Segoe UI","PingFang SC","Microsoft YaHei"`；
  次要 12px、微标签 11px、表头 11px/600；等宽 `"Cascadia Mono","Consolas","SF Mono","Menlo"`（机器可读字段）。
- 间距 6 档：4/6/8/12/16/24；卡 gap 10px。
- 密度双档：舒适行高 48 / 紧凑 38；控件 30–34px（紧凑 30px）。

### 3.3 「微信扁平」定义性规则（必须落到 primitives）

1. **三层扁平表面**：canvas/surface/hairline 分层；**卡片 `border:0; box-shadow:none`**；嵌套仅靠背景色阶表达。
2. **无线列表**：删除行描边，用 zebra（`--rowalt`）+ hover（surface-2）+ 行 gap 替代；选中＝soft-blue 底 + blue 文本，**绝不用边框**。
3. **分段轨导航**（segmented rail）：rail padding 3px r12；item 32–34px r8；激活＝白 tile + blue 文本 + 极轻 `0 1px 2px rgba(16,24,40,.10)`。
4. **无边框输入**：surface-2 r9；聚焦＝翻白底 + `0 0 0 3px var(--blue-ring)`。
5. **仅 popover 有 elevation**（`--r-pop`）；锚定放置 + 焦点陷阱；模态 560px r14 88vh，`translateY(10px)→0 .18s`。
6. **冻结首列**：`position:sticky;left:0`，不透明 zebra/hover/状态匹配底 + 滚动表头阴影 `0 3px 8px -4px rgba(20,31,43,.25)`。
7. **双主题 AA 令牌纪律**：语义文本配对（如 `--ok-txt`）、RGB 通道令牌供 `rgba(var(--x),α)`  tint；对比度过 AA。
8. pill chips 25px（`.on`＝blue-soft+blue）；状态 tag 白字实底；switch 36×20 绿开；toast 右下 3px 语义左边。

### 3.4 antd 适配策略

antd 6 默认带阴影/描边/圆角，与扁平冲突。策略：令牌系统下发 antd token（`colorPrimary=blue`、
`colorBgContainer=surface`、`borderRadius`、`boxShadow:none` 等）+ 针对 primitives 的定向 CSS 覆盖
（`FlatTable` 包 antd Table 去行描边/冻结列底匹配；`SegmentRail` 替代 antd Segmented 默认样式）。
**像素取证**（用户硬约束）：每个 primitive 在亮/暗 × 舒适/紧凑 × 关键断点（390/760/1024/1440/1920）渲染实测，
worst-case 内容、`scrollWidth`/`Range` 行盒、伪元素命中区，杜绝「CSS 解析≠命中」。

## 4. 控制台分解（monolith → 清晰架构）

现状：逻辑已部分在 `features/`（connections 22 组件、resource-locator 9 组件、table-align、windowedTable），
但**页壳 inline 编排上千行**（状态机/列定义/抽屉/导出/筛选/WS 全在页面里）。

目标分层：
- `pages/*Page.tsx`：**薄壳**，只组合 features + 路由/URL 同步，目标每页 < 300 行。
- `features/<center>/`：领域组件 + 视图模型（`connectionsView.ts` 等纯函数保留并扩充），
  把列定义、抽屉、导出工作流、筛选状态机、WS 订阅拆成独立可测单元。
- `components/`：扁平 primitives（§3）+ 现有通用件（PermissionButton/EmptyState/EnvTag/...）扁平化。
- `design/`：令牌唯一来源。`store/`、`hooks/`、`api/`、`socket/`、`utils/` 保留。

**迁移纪律**：逐页迁移（平台链接→资源→连接），每页迁移后 72 契约测试中相关项必须仍绿（适配 import 路径/锚点，
不放宽断言）+ 真实浏览器验收（帧取证 + 至少一次长任务全生命周期）。**双锁防回退**与**元验证**继续执行。

## 5. MCP 外部接入（照搬 ES 工作台两层）

### 5.1 Java 服务端（`infra/mcp/`）

- `McpController`：`@RequestMapping("/mcp")` streamable-HTTP JSON-RPC（POST，`Accept: application/json, text/event-stream`）；
  兼容 `GET /mcp/sse` + `POST /mcp/message`；discovery GET。协议协商 `2024-11-05…2026-07-28`。
- `McpAccessService`：MCP API-key 鉴权 + rpm/日/月配额 + 调用审计（锚点 ES `McpAccessService.java:26-110`）。
- `McpKeyStore` / `McpCallAuditStore`：SPI（Es/Jdbc/InMemory 三实现，宿主可替换；独立模式用 Jdbc/InMemory）。
- `McpToolRegistry`：action 型分组工具（见 §5.3），`annotations.readOnlyHint/destructiveHint`，
  写操作 elicitation 确认；`_meta.ui.resourceUri` 可选（MCP-Apps）。
- **审计复用现有 SPI**：MCP 调用经 `InfrastructureAuditLogger`（`method="MCP"`，`url="/mcp#<tool>.<action>"`），
  权限经 `InfrastructureSecurityContext` / key 绑定的权限串判定（fail-closed）。

### 5.2 Node 客户端（`starter/mcp/`，零依赖）

- `infra-mcp-stdio.mjs`：薄 stdio→HTTP 桥，逐行 JSON-RPC POST 到 `INFRA_MCP_URL`（默认 `http://localhost:<port>/mcp`），
  `Authorization: Bearer INFRA_MCP_TOKEN`（锚点 ES `esquerystudio-mcp-stdio.mjs:18-47`）。
- `infra-mcp-cli.mjs`：安装/探测 CLI——检测主流 MCP 客户端、产出 `mcpServers` 配置/复制命令；
  `probe` 走 initialize + tools/list（锚点 ES `esquerystudio-mcp-cli.mjs:266-292`）。
- `package.json`：零运行时依赖（hand-rolled JSON-RPC over readline）。

### 5.3 工具面（三中心 action 分组）

| 分组工具 | actions（映射现有 REST） | 写/敏感 |
|---|---|---|
| `infra_connections` | list / search / get / suggest-facets / verification-history / refresh / redis-key-probe / template-preview / export | refresh/export=写；secret-reveal/copy=**默认不暴露** |
| `infra_resources` | search / options / get / catalog-stats / table-metadata / topic-config / index-mapping / consumer-group-detail / detail-panels / suggest / live-search / console-link / verify / refresh / refresh-single / refresh-all | verify/refresh*=写 |
| `infra_platform_links` | list / create / update / delete | create/update/delete=写；secret-reveal/copy=**默认不暴露** |
| `infra_search` | unified-search（跨连接+平台链接） | 只读 |
| `infra_session` | session / permissions | 只读 |

**长任务约定**：refresh / refresh-all / verify（资源）等长任务经服务层入口触发，返回 job id；
MCP 工具以「触发 + 轮询 job 状态」两 action 暴露（复用 `InfrastructureConnectionJobRegistry` / 进度服务），
不阻塞 JSON-RPC 往返；终态四态（COMPLETED/PARTIAL/FAILED/CANCELLED）如实返回，禁美化成成功（PRODUCTIZATION §2）。
工具 wrap 服务/REST 层；WS-only 动作经其服务入口暴露，不要求 MCP 客户端走 WS。

### 5.4 安全姿态（默认 fail-closed）

- **默认只读**：写/破坏性 action 需 `INFRA_MCP_ALLOW_WRITE` / `--allow-write` 显式开启 + key 权限串 + elicitation 确认 + 审计。
- **secret-reveal/copy 默认不进 MCP 工具面**（最敏感）；如需，单独开关 + 强权限 + 逐次审计（设计预留，默认关）。
- API-key 配额（rpm/日/月）+ 本地 JSONL 审计兜底；独立模式 loopback-only。
- **工具契约 parity 门禁**：声明的工具/action 集合 ↔ 后端能力 ↔ Node 桥 ↔ 文档，CI 机械对账（锚点 ES CI 的 MCP tool-contract parity）。

## 6. SPI 与独立模式（quotehub 抓手）

- **mode=client（嵌 quotehub）**：现状保留——宿主供 `InfrastructureSecurityContext` 等，`InfrastructureSpiGuard` fail-fast；
  console 资产按宿主放行路径服务；检索走宿主 PolarDB pg_search。
- **mode=console（独立）**：新增内置 fallback——
  - 内置 auth（仿 ES `ConsoleAuthDelegate` null→内置登录）：本地登录 + 内置用户/权限串；**loopback-only**，fail-closed。
  - 内置 `McpKeyStore`/`McpCallAuditStore`（Jdbc/InMemory）。
  - 存储：H2/SQLite（独立模式）；**检索退化路径**：无 pg_search 时用 H2 LIKE/内存检索的显式降级（仅 mode=console，
    启动 WARN 声明；嵌入模式绝不降级）。需新增 `infrastructure-server` 的 schema 初始化（H2 方言）。
- **`infrastructure-server`**：独立 boot 工程（并列顶层，继承 dm-boot-parent），`mode=console`，端口（如 5602，loopback），
  内置登录 + H2；一键 `mvn spring-boot:run` 可跑三中心 + MCP，免 quotehub。
- **`infrastructure-demo-host`**：最小宿主示例（仿 ES `examples/demo-host`）——sample `InfrastructureSecurityContext`/
  `AuditLogger`/`Cache` 实现 + 一个示例连接源 + 冒烟测试证明零额外接线启动 + README 教学表（每文件教什么）。
- **AutoConfiguration**：`@ConditionalOnMissingBean` 让宿主 SPI 覆盖内置默认；`mode` 属性闸门（仿 ES `mode=client/console`）。

## 7. 顶级开源工程化（治理 / 文档 / CI）

- **治理文件全集**（仿 ES，置于仓根，作为可发布单元）：`LICENSE`、`NOTICE`、`CODE_OF_CONDUCT.md`、`GOVERNANCE.md`、
  `SECURITY.md`、`SUPPORT.md`、`CITATION.cff`、`CONTRIBUTING.md`（已有，扩充）、`CHANGELOG.md`、`README.md`（重写）+ `README_EN.md`。
  LICENSE 选型需用户确认（ES 用 Apache-2.0；本仓内部构件，公开与否另行授权）。
- **文档**：`docs/architecture`、`docs/design`（扁平设计系统）、`docs/mcp` + `mcp-quickstart`、
  `docs/integration/`（quickstart / configuration-reference / SPI 语义 / troubleshooting）、`docs/releasing`、screenshots。
- **CI（`.github/workflows`）**：backend（console build→资产校验→测试→package→release-profile 校验）、
  frontend-typecheck、frontend-tests（分片）、**MCP 工具契约 parity**、**浏览器 parity**、docs link-check、
  codeql、dependency-review、scorecard、release（可复现 `outputTimestamp`）。
- **可复现构建**：固定 `outputTimestamp`；release profile sources/javadoc/SBOM；构建两次 SHA-256 对账 jar。
- **零跳过门禁**：`check-zero-skipped`（仿 ES），杜绝假绿。

## 8. 测试与验证策略

- **契约测试**：保留 72 console 契约测试（适配新结构，断言不放宽，双锁 + 元验证）；新增扁平 primitive 测试、
  MCP 工具契约 parity 测试、独立模式 boot 冒烟、demo-host 零接线冒烟。
- **后端**：现有测试全绿 + MCP 层单测（key 配额/审计/权限 fail-closed/写门禁）。
- **真实浏览器验收**（PRODUCTIZATION §5 + 用户像素取证）：MutationObserver 帧取证优先于截图；
  每页至少一次长任务全生命周期（QUEUED→RUNNING→终态→重试）；扁平像素逐断点实测；环境限制显式声明。
- **核字节**：jar 无 BOOT-INF（`repackage skip=true`）；类/资源/MCP 端点在 jar；独立 server 真启动冒烟三端点 + `/mcp`。
- **门禁纪律**（用户记忆）：绿证对应被报告 HEAD；门禁前后钉代码哈希；负控真打中守卫；空产物≠阴性。

## 9. 分期分解（子项目，各自 spec→plan→implement）

> 顺序＝用户认可的走法 A：扁平设计系统 + 平台链接试点 → MCP → 资源/连接重建 → 独立 server/demo-host → 治理/CI/发版。

- **Phase A — 扁平设计系统 + 平台链接页试点**：重建 `design/tokens.ts`（§3 令牌）+ 扁平 primitives +
  平台链接页（519 行）清洁重建为薄壳+features；真实浏览器像素验收证明视觉方向。治理/CI 薄骨架同步立起。
  **产出**：可复用的扁平组件库 + 一页扁平化实证 + 令牌同源测试。
- **Phase B — MCP 层**：Java `/mcp` + McpAccessService + KeyStore/AuditStore SPI + 工具注册（§5.3）+
  Node stdio 桥/CLI + 工具契约 parity 测试。只读先行，写门禁 + elicitation。**产出**：三中心可经 MCP 外部接入。
- **Phase C — 资源中心 + 连接中心重建**：用 Phase A  proven primitives 拆两个大 monolith（3872/4725 行）→
  薄壳+features；契约测试适配仍绿 + 长任务全生命周期验收。**产出**：三中心全扁平化、架构清洁。
- **Phase D — 独立模式 + server + demo-host**：mode=client/console 开关 + 内置 auth fallback + H2 退化检索 +
  `infrastructure-server` + `infrastructure-demo-host` + 冒烟。**产出**：免 quotehub 一键可跑 + SPI 教学示例。
- **Phase E — 治理 / 双语文档 / CI parity / 可复现 / 发版准备**：治理全集、README 双语、docs、CI 全门禁、
  可复现构建、安全审查、CHANGELOG。**产出**：顶级开源工程形态（公开发版另行授权）。

依赖：A→C（primitives 复用）；B 独立可并行；D 依赖 B（MCP KeyStore）+ A（console 资产）；E 贯穿收尾。

## 10. 风险与缓解

| 风险 | 缓解 |
|---|---|
| monolith 拆分回归 | 契约测试安全网 + 逐页迁移 + 真实浏览器长任务验收 + 双锁/元验证 |
| antd 默认样式对抗扁平 | 令牌下发 + 定向覆盖 + 逐断点像素取证（CSS 解析≠命中） |
| MCP 外部接入泄密 | 默认只读、secret 默认不暴露、写门禁+elicitation+配额+审计、loopback |
| 独立 auth fallback 安全 | loopback-only、fail-closed、内置登录仅 mode=console |
| 检索底座差异（pg_search vs H2） | 降级仅 mode=console + 启动 WARN；嵌入模式行为绝不改 |
| 本仓约定张力（仓根无 pom） | server/demo-host 并列顶层各自继承 dm-boot-parent；不建聚合 pom |
| 范围过大 | 5 期分解，每期可独立验证交付；主设计先审 |
| 并行会话改机器状态 | 门禁前后钉哈希；引用 PID/健康前重查；不杀共享 live |

## 11. 完成审计 checklist（objective → 证据）

- [ ] 连接中心/资源中心/平台链接三页均微信扁平化（亮/暗×密度×断点像素取证）且 monolith 拆为薄壳+features（行数证据）。
- [ ] 72 契约测试适配后仍绿（不放宽断言）+ 真实浏览器长任务全生命周期验收帧证据。
- [ ] MCP Java `/mcp`(+sse) 可 initialize/tools-list/tools-call；三中心 action 工具面齐；只读默认+写门禁+配额+审计。
- [ ] Node stdio 桥 + 安装/探测 CLI 真跑通（probe initialize+tools/list）；工具契约 parity 门禁绿。
- [ ] mode=client 嵌 quotehub SPI 契约不破（fail-fast 保留）；mode=console 独立 server 真启动冒烟三端点+/mcp。
- [ ] infrastructure-demo-host 零接线冒烟绿 + README 教学表。
- [ ] 治理文件全集 + 双语 README + docs + CI（parity/codeql/scorecard/release）+ 可复现构建 SHA 对账。
- [ ] 核字节 jar BOOT-INF=0；版本 x.y.z.RELEASE；公开发版未越权（另行授权）。

## 12. 待用户确认项（spec 审阅时）

1. LICENSE 选型（Apache-2.0？）与「开源工程纪律 vs 公开发布」边界（默认：仅纪律，不自动公开）。
2. 治理文件落点：仓根（可发布单元）vs starter 级（默认仓根 + starter docs）。
3. 独立 server 端口（默认 5602 loopback）与 H2 退化检索是否可接受（仅 mode=console）。
4. secret-reveal 是否完全不进 MCP（默认完全不进）。
5. Phase A 是否作为首个 writing-plans 对象（默认是）。