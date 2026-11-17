# MCP 接入·对齐规格书（照此 1:1 复刻）

> 只读调研产物。所有结论后附出处；查不到的写「未查明」。
> 引用路径**相对 es-rebuild 仓根** `D:\idea_project\es-rebuild-spring-boot-starter\`。
>
> 路径缩写：
> `P` = `ui/src/components/McpPanel.vue`（控件唯一源实现，4892 行；template 1–1154，script 1156–3864，style 3866–4892）
> `V` = `ui/src/views/McpConsoleView.vue`（独立页壳，仅 15 行）
> `B` = `ui/src/platform/browserMcp.ts`（工具/包包/资源/提示词常量）
> `API` = `ui/src/api.ts`
> `D` = `docs/mcp.md`（能力面唯一权威）
> `K` = `modules/console/src/main/java/io/github/dengmeiluan/esquerystudio/console/mcp/McpKeyController.java`
> `R` = 同目录 `McpKeyRecord.java`；`CIPHER` = `McpSecretCipher.java`；`SVC` = `McpAccessService.java`；`AC` = `McpCallAuditStore.java`；`KS` = `McpKeyStore.java`；`OR` = `McpKeyOwnerResolver.java`；`CTL` = `McpController.java`（193KB，仅按需 grep）
> `CLI` = `mcp/esquerystudio-mcp-cli.mjs`

---

## A. MCP 页面信息架构

### A.0 外壳与常驻顶栏

页面是**单页控制台**，不是弹窗卡片堆：独立路由 `/mcp` 渲染 `McpPanel :inline`（`V:1-15`），弹窗形态只是同一组件的另一种外壳（`P:1175-1177`，非 inline 时 `width:1180px; max-width:96vw`）。

| 位置 | 元素 | 内容 / 字段 | 交互 |
|---|---|---|---|
| 顶栏左 | eyebrow + 标题 + 副标题 | `MCP / CONTROL PLANE`；`MCP 接入管理`；「把客户端、传输、身份与连接权限放在同一张图上：签发范围 = 端点实际执行范围。」 | 无（`P:5-9`） |
| 顶栏右 | 模式 pill | 圆点 + 文案三态：`页面内桥` / `演示只读` / `服务端在线` | 纯展示（`P:11-14`） |
| 顶栏右 | `签发密钥` primary xs | 仅 serverMode 且 canCreate 时出现 | 打开「签发新 key」表单（`P:15`） |
| 顶栏右 | `客户端接入` ghost xs | 常驻 | `tab='clients'`（`P:16`） |
| 顶栏右 | 端点 chip（可点即复制） | `HTTP` + 完整 endpoint，或 `PAGE` + `window.ESQueryStudioMCP` | 点击复制（`P:17-19`） |
| 顶栏右 | `协议自检` ghost xs | 文案 `自检中…` / `协议自检`；title 三态解释禁用原因 | 真实跑 initialize/tools/list/resources/list/prompts/list（`P:20-25`） |
| 顶栏右 | `×` | 仅非 inline | 关闭（`P:26`） |

**信号链（全页唯一"图"）**：5 段按钮节点 `CLIENT → TRANSPORT → AUTH → SCOPE → AUDIT`，之间用 `→` 连接；每节点 = eyebrow + 主值 + 副值，点击跳到对应标签（`P:30-60`）。

```
┌ CLIENT ────────→ TRANSPORT ────→ AUTH ────────────→ SCOPE ──────────→ AUDIT ─┐
│ 客户端标签        HTTP/SSE        key 前缀 或          读 N · 写 M          N 条 │
│ 20 个客户端可选   surface=compact 「N 把活跃 key」/未签发  「该 key 的实际范围」  「N 个来源IP·30天」│
└──────────────────────────────────────────────────────────────────────────────┘
      (值来自 P:3740-3777；页面内桥时 TRANSPORT 显示 PAGE BRIDGE / window.ESQueryStudioMCP)
```

顶栏下方两条**条件横幅**：协议自检结果条（通过→`ms`/协议/工具数/资源/模板/提示词/补全数；失败→`失败 · message`，`P:61-68`）、复制提示条（`P:69`）。

### A.1 五个工作台标签（固定 5 个，不增不减）

`nav.mcp-rail` 是左侧编号竖排 tab 列表（`role="tablist"`，支持 ←/→/Home/End 键盘切换，`P:72-92`、`P:1280-1288`）。

| # | 标签 | tab 内角标（em） | eyebrow / 标题 / 描述（`P:1289-1295`） |
|---|---|---|---|
| 01 | 接入总览 | 动态：`页面桥` 或 `HTTP / SSE` | `01 / CONNECT` · 连接 MCP · 确认端点、传输方式与鉴权；同一套工具可在服务端、浏览器和本地 Node 三种形态运行 |
| 02 | 工具目录 | `15 组`（`Object.keys(MCP_GROUP_ACTIONS).length`） | `02 / TOOL REGISTRY` · 工具目录 · 客户端只看到 15 个 action 型工具；需要排障时展开 130 个兼容动作，并直接试跑 |
| 03 | 客户端接入 | `${onboardingClientCount} 家`（=20 个品牌） | `03 / ONBOARDING` · 客户端接入 · 选一个 Agent，复制官方配置或安装命令 |
| 04 | 密钥 | `${keys.length} 把` | `04 / CREDENTIALS` · 密钥 · 按登录人、角色、连接和工具白名单签发 |
| 05 | 调用审计 | `${auditCalls.length} 条` | `05 / CALL LEDGER` · 调用审计 · 每次调用留档方法、工具、IP、UA、HTTP 与 requestId |

tab 列表底部固定 meta 两行：`15 组 · 130 动作` / `10 资源 · 5 提示词`（`P:93-95`）。
右侧 `mcp-stage` 统一三段式：`eyebrow+标题+描述` → 可滚内容区 → 卡片（`P:97-105`）。

### A.2 各标签区块明细

**01 接入总览**（`P:106-224`）

| 区块 | 布局 | 展示字段 | 交互 |
|---|---|---|---|
| 三接入面矩阵卡 | 左 2/3，5 列表格：接入面 / 入口 / 身份·权限 / 调用留档 / 适用与边界 | 三行硬编码：服务端（`POST /mcp`，Streamable HTTP·SSE 兼容，Bearer key/service token，IP·UA·HTTP·requestId，默认保留 30 天最低 7 天）；浏览器内桥（`window.ESQueryStudioMCP`，当前浏览器连接档案，origin·UA·transport，localStorage 30 天）；本地 Node（`esquerystudio-mcp --config`，本机连接配置，pid·host·transport，无网络 IP 如实标注）。当前形态行加 `当前` 标记；右上角 `CONTRACT v{protocol}` 徽标 | 纯展示（`P:108-146`） |
| 连接体检卡（4 步） | 右 1/3 aside | 右上 `readyCount/4`；体检凭证下拉（可搜索可清空，placeholder「自动使用唯一活跃 key」）；状态行（园点 + 文案 + `ms · serverName version`）；读数四格：协议/工具/资源(含模板)/提示词；四步清单 01 端点可发现 / 02 凭证已签发 / 03 客户端配置已复制 / 04 首次调用有留档，各自 done 态与快捷按钮 | `运行体检`、`复制报告`（JSON）、`签发密钥`；错误条 `role="alert"`（`P:147-186`） |
| 协议基线折叠块 | `<details>` | 版本 `2026-07-28`（兼容 2025-11-25 / 2025-06-18 / 2025-03-26 / 2024-11-05）；传输 Streamable HTTP·SSE 兼容·页面内桥·本地 stdio；核心方法 server/discover·initialize·tools·resources·prompts·completion；扩展边界三态 | 展开（`P:189-201`） |
| 30 秒验证卡 | 三行命令 | 每行 = 标签(`curl`/`probe`/`browser`) + 代码 + `复制` | `P:203-223` |

**02 工具目录**（`P:225-484`）

| 区块 | 布局 | 展示字段 | 交互 |
|---|---|---|---|
| 工具清单 | 左栏 | 标题「工具清单（客户端 15 组 · 细粒度 130）」；视图切换两档 `分组视图（15）` / `细粒度兼容（130）`；筛选：搜索框 + （legacy 时）分类下拉 + 权限类型下拉（只读/写/破坏性/仅ADMIN）；分组视图=折叠组（`›` chevron + 组名 + `N action`，展开后 action 行 `action` + legacy 名）；legacy 视图=按组标题(`label` + 数量) 的工具按钮，每行带 `read/write/rw/destroy/admin` 徽章 + 描述 | 点工具→选中试跑；`复制工具 JSON`、`复制协议清单`；浏览器模式追加 `允许页面内写工具` 复选 + `导出 Node MCP 配置`（`P:227-285`） |
| 工具试跑 | 左栏下半 | 服务端凭证输入（password 框 + 状态点 + `验证`）；`试跑身份` 下拉（从已签发 key 带入）+ 权限 chip；工具下拉（可搜索）+ 只读/写徽章 + `仅 ADMIN` 徽章 + `表单模式/JSON 模式` 切换；schema 驱动表单：字段名 / `必填` / 类型 / 描述 / enum→下拉 / object·array→textarea / boolean→复选；底部 `运行工具`、`清空`、`x/y 必填 · N 参数`；右栏响应面板：成功/失败 + `ms` + `复制`，`<pre>` 展示 | 真实走 MCP 端点，凭证只驻留内存（`P:286-390`） |
| 资源与提示词 | 全宽两列 | 左列 resources（`uri` + 标题 + 徽标 `模板`/`App`/`可读`），右列 prompts（`name` + 标题 + `N 必填`）；选中后展开填参面板（每参数一行，`connection` 走 datalist、`index/source/target` 走索引 datalist），动作 `读取资源`/`生成提示词` + `复制结果` + 缺参提示 | 真实 `resources/read` / `prompts/get`（`P:393-480`） |

**03 客户端接入**（`P:486-595`）

| 区块 | 布局 | 展示字段 | 交互 |
|---|---|---|---|
| 3 步指示 | 横向三步卡 | 1 选择客户端 / 2 带入密钥 / 3 复制并验证，各带 done 态与副文案 | 展示（`P:494-507`） |
| 客户端矩阵 | 左侧 aside，可滚动 chip 网格 | 搜索框 + `可见/总数`；每个 chip = 首字母方块 + 名称 + `onboardingKind`（CLI 可写入 / IDE·配置文件 / 桌面 GUI / 通用远程 MCP / stdio 桥 / 本机直连 / 页面内桥 / MCP Server（非客户端）），选中态显示 `已选` | 点选切换右侧（`P:509-523`） |
| 客户端详情 | 右侧 | eyebrow `SELECTED CLIENT` + 名称 + kind 徽标 + note；`接入 key` 下拉 + 权限 chip + `完整 key 已带入` / `轮换并带入`；传输切换 `Streamable HTTP` / `SSE 兼容`；工具面切换 `精简工具面（推荐 GUI）` / `完整工具面`（说明 `15 组工具 · 0 资源 · 0 prompts`）；`通过本地 Node 直连（stdio）` 复选（对 local/stdio/browser/deepseek-harness 隐藏）；动作条 `复制配置`、`测试配置`、`下载配置`、`复制安装命令`、`复制检测命令`；测试结果条（`配置可用`：协议·server 名·版本·工具数·ms / `配置未通过`：message）；`<pre>` 配置全文；CLI 提示段；排障三段「客户端连不上？先核对三件事」（context-path、`Unexpected token '<'`、`MCP_KEY_REVOKED`）+ `复制完整端点`；DBX 边界说明块 | `P:525-592` |

**04 密钥**（`P:673-1109`）— 顶栏 → KPI → 7 日账本 → 筛选 → （签发/编辑表单 | 空态）→ 台账 + Inspector 双栏。

| 区块 | 展示字段 | 交互 |
|---|---|---|
| 页头 | 标题 + 说明（明文仅签发/轮换显示一次；AES-256-GCM 留存；owner/ADMIN 可随时复制；旧 key 首次复制提示轮换） | `导出用量`、`导出日账`、`刷新`、`签发密钥`/`收起`（`P:681-699`） |
| KPI 行 | 共 N 把 · 启用 N · 今日请求 N · 本月请求 N · （接近配额时）`即将耗尽 N` · 当前身份 `user · role` | 展示（`P:701-708`） |
| 近 7 天用量账本 | 7 根柱（柱高按当日最大归一，0 值柱 `zero` 态），`day.key` title；头部 `合计 N 次 · UTC 日 · 当前筛选 M 把 key` | hover 提示（`P:710-723`、`P:2253-2272`） |
| 筛选条 | 搜索（名称/前缀/归属）+ 状态下拉 + 角色下拉 + 排序下拉（created / lastUsed / today / name） | `P:725-730`、`P:1300` |
| 签发/编辑表单 | 快速预设三键（只读分析 / QA-UAT 可写 / 批量写入）；**签发结果预览（issue ledger）**四格：身份(key 角色) / 连接(数量+名单) / 写权限(连接数+名单，>0 标 warn) / 工具面(数量，>80 标 warn+「超过 80 个客户端上限」)；字段：名称(maxlength 80) / 归属用户(datalist，仅 ADMIN 且新建) / 角色(仅 ADMIN 且新建) / 每分钟请求 / 每日配额 / 每月配额 / 有效期(天，0=不过期)（均带 min/max=角色上限）；ADMIN 角色红色警示；**连接集合×读/写权限矩阵**（行=连接，三列 连接 / 读 / 写；未勾读显示 `先勾读`、无页面写权显示 `缺页面写权`、不可写连接 `只读`）；**工具选择区**：`已选 x / y`、`展开全部/收起`、筛选框、四档工具包按钮（核心查询/核心+写入/只读全量/全量，各带数量）、>80 预算警示、按 15 action 组折叠的复选（每组 `全选/清空`、`x / N action`）、`显示 130 个兼容细粒度工具（高级/排障）` 开关（legacy 组带 `仅 ADMIN` 徽章）；未覆盖写工具警示条；角色上限提示行 | 提交按钮 `创建 key` / `保存修改`，多条件 disabled（见 B.3）（`P:734-885`） |
| 空态 | eyebrow `FIRST KEY / 最小权限` + 标题 + 三张用途卡（label / scope / tools / note，无授权时 disabled 并给 reason）；右侧 `PERMISSION MODEL` 四层边界：连接 → 读/写 → 工具白名单 → 调用审计 | `自定义签发`、`先看客户端接入`（`P:887-918`） |
| 台账（左侧 1/2） | 每张 key 卡：身份行（圆点 + 名称 + 状态徽章 + 角色 chip）、`owner · 读写范围 · 工具摘要`；动作组 `前缀`(复制) / `复制 key` / `接入配置` / `审计` / `更多`（dropdown 聚合编辑·轮换·撤销·精简）；范围行：逐连接 chip（`RW`/`R` + 连接名，write 态描边高亮）+ 工具摘要 chip；两条 meter：今日 `used / quota` + %、本月 `used / quota` + %（≥80% 转 warn 色）；footer：频率 `N/min` / 最近使用 / 有效期（无则 `长期`）/ 连接 / 工具 | `P:923-985` |
| Key Inspector（右侧固定） | 头部：`KEY INSPECTOR` + 名称 + `owner · role · prefix` + 动作（复制 key / 接入配置 / 审计 / 轮换 / 撤销 / 收起）；四个 tab：**概览**（四格统计 动作/工具组/连接/可写连接；近 14 天柱状 spark；生命周期：创建·到期·最近工具；`以此为模板签发`）、**范围**（工具组 chip，每组 `N` + `写N`；`查看全部 N 个动作` 折叠，破坏性工具 danger 色；连接权限 chip `id · read + write`，空则「按全局权限」）、**调用**（工具计数 chip + 最近调用 chip ≤10 条，title 带 method/requestId/ip/ua/http）、**记录**（`auditLog` 最近 8 条：动作中文名 · 操作人 · 时间） | 空态 aside：`选择一把密钥`（`P:987-1104`、`P:2346`） |

```
┌ 04 密钥 ────────────────────────────────────────────────────────────────┐
│ [导出用量][导出日账][刷新]                            [签发密钥]        │
│ 共 N 把 · 启用 N · 今日请求 N · 本月请求 N · 即将耗尽 N · 当前身份 u·R  │
│ ▁▂▃▅▂▁█  近 7 天用量账本（合计 N 次 · UTC 日）                          │
│ [搜索…][状态▾][角色▾][排序▾]                                            │
│ ┌ 签发/编辑表单（仅展开时） ─────────────────────────┐                  │
│ │ 预设: 只读分析 | QA/UAT 可写 | 批量写入            │                  │
│ │ 预览: 身份 | 连接 | 写权限 | 工具面                │                  │
│ │ 名称/归属/角色/分钟/日/月/有效期                   │                  │
│ │ 连接矩阵: 连接 ─ 读 ─ 写（只出现在真可写连接上）    │                  │
│ │ 工具包 4 档 + 15 组折叠复选 + 130 细粒度开关        │                  │
│ │                                       [创建 key]   │                  │
│ └────────────────────────────────────────────────────┘                  │
│ ┌ 台账（1fr） ──────────────────────┐ ┌ Inspector（固定宽） ──────────┐ │
│ │ ● name [启用] [ADMIN]             │ │ KEY INSPECTOR                 │ │
│ │   owner · 全只读 · es_search 12   │ │ name · owner·role·prefix      │ │
│ │   [前缀] [复制key][接入配置][审计]│ │ [复制key][接入配置][审计]      │ │
│ │   [RW qa][R prod] [es_search 12]  │ │ [轮换][撤销][收起]             │ │
│ │   今日 120/5000 ▓▓░░ 2%           │ │ ┌概览┬范围┬调用┬记录┐         │ │
│ │   本月 900/100000 ▓░░░ 0%         │ │ │ 四格 + 14 日 spark + 生命周期 │ │
│ │   频率 60/min · 最近使用 · 长期    │ │ └───────────────────────────────┘ │
│ └───────────────────────────────────┘ └───────────────────────────────┘ │
└─────────────────────────────────────────────────────────────────────────┘
                                           (P:921-1105)
```

**05 调用审计**（`P:597-671`）— 无左右分栏，KPI → 工具条 → 9 列表格（可展开行）。

| 区块 | 字段 | 交互 |
|---|---|---|
| KPI 五格 | CALLS（条数 + `持久化留档 · 保留 N 天`）、FAILED（>0 转 warn）、SUCCESS（成功率 `%`，无数据 `—`）、IPS（去重来源 IP 数）、LAST（最近调用时间） | 展示（`P:598-604`） |
| 工具条 | 搜索（工具/method/IP/requestId）、key 下拉、时间窗下拉（全部/1h/24h/7d）、状态下拉（全部/成功/失败）、来源下拉（all/http/sse/browser/stdio）、`实时` 开关（10s 轮询）、`刷新`、`导出 CSV`；有筛选时显示当前条件 + `清空` | `P:605-623`、`P:1362-1381` |
| 表格 9 列 | 时间 / KEY（名称 + 前缀）/ 方法·工具（`method` 主、`tool` 副，不同时显示）/ 状态（`成功`/`失败`）/ 来源（`http|sse|browser|stdio`，按 `transport` 或 origin/pid 回退推断）/ IP·主机（`ip` + `remoteIp`）/ UA·HTTP / 耗时（`ms`）/ requestId（可点复制） | 行可点/回车/空格展开（`P:628-643`） |
| 展开详情行 | requestId、transport、origin、HTTP、UA、主机（`host` 或 `remoteIp` + `pid`） + 三按钮：`复制排障包`（9 行 key:value 文本）、`定位密钥`、`复制整条 JSON` | `P:644-660`、`P:1388-1403` |
| 空态 + 页脚说明 | 有搜索词/无记录两种文案 + `去工具目录`；页脚写明三种形态各自的保留期与 `origin`/`pid·host` 替代 IP 的事实 | `P:664-670` |

### A.3 弹窗与浮层清单（全部）

| 名称 | 触发 | 规格 |
|---|---|---|
| 一次性明文弹窗 | 创建成功 / 轮换成功 | `n-modal preset="card"`，`660px`、`max-width:94vw`、`mask-closable=false`、`close-on-esc=false`、`closable=false`（防误关）；内容：`ONE-TIME SECRET · {role}` + `密钥已生成` + `{name} · 完整 key 只显示这一次…`；警示条（轮换态文案不同）；明文 `<code>`（点击/聚焦全选）+ `复制 key`；动作 `去客户端接入`/`下载 .env`/`全选 key` + 提示（HTTP 放 `Authorization: Bearer`，stdio 放 `ESQ_MCP_TOKEN`）；可折叠 `查看可直接粘贴的客户端配置` 两段；`我已保存，关闭`（`P:1116-1152`） |
| `更多` 下拉 | 台账卡片 | 编辑 / 轮换 / 撤销 / 精简（超限时），按权限生成（`P:947-950`） |
| 确认框 | 撤销 / 轮换 / 精简 | `askConfirm`（`P:2437`、`P:3565`、`P:3593`） |
| 浮层提示 | 任意复制 | 顶部 copy notice 条（`P:69`） |

抽屉：**无**。页面全部信息在 5 个标签内展开，不使用抽屉（`P:1-1154` 通读无 drawer 组件）。

---

## B. 页面上的关键视觉语法

### B.1 状态语义 → 视觉通道

| 语义 | 色彩 | 形状 | 文字 | 位置 |
|---|---|---|---|---|
| 在线 / 正常 | `--ac-hi` | 7px 圆点 + 3px 同色 14% 光晕（`.mcp-live-dot`） | `服务端在线` | 顶栏 pill（`P:11-14`、style `.mcp-live-dot`） |
| 页面内桥 / 降级 | `--warn` | 同形状但圆点变 warn 色 | `页面内桥` / `演示只读` | 顶栏 pill + 体检状态（`.mcp-live-dot.browser`） |
| 只读 | `--ac-hi`（`--ac-line` 描边） | 胶囊徽章 `.mcp-kind.read`；chip 内 `R` | `只读` / `R` | 工具行、key 范围行（`P:269`、`P:957`） |
| 可写 | `--warn` | 胶囊描边；`--mcp-write` 色 `RW` | `写` / `RW` / `可写` | 工具行、连接矩阵、scope chip（`P:322-325`、`P:794-799`） |
| 生产禁止 / 破坏性 | `--danger` | 实心描边胶囊 `.mcp-kind.destroy`；chip `.danger` | `破坏性` | 工具行、Inspector 全量动作（`P:269`、`P:1052`） |
| 仅 ADMIN | `--warn` + **虚线**边框 | `.mcp-kind.admin { border-style: dashed }` | `仅 ADMIN` | 工具行、legacy 复选（`P:269`、`P:867`） |
| 配额余量 | 正常 `--ac-hi` → ≥80% 转 `--warn` | 3px 圆角 meter（`.mcp-meter > i` 宽度=百分比） | `今日 120/5000 · 2%` | key 卡（`P:962-971`、`P:2312`） |
| 过期 | `--warn` | 圆点去光晕；徽章 warn 描边 | `已过期` | key 卡 + `.mcp-state.expired`（`P:3626-3636`） |
| 已撤销 | `--tx3` 灰 | 徽章灰描边 | `已撤销` | 同上 |
| 成功 / 失败（审计行、试跑） | `active`→`--ac-soft/ac-hi`；`revoked`→warn | 状态胶囊 `.mcp-state`；`mcp-result-status.fail` | `成功` / `失败` + `ms` | 审计表、试跑响应头（`P:637`、`P:379-381`） |
| 写权限缺覆盖 | `--warn` 3% 底 + warn 文字 | 行级 `.mcp-perm-row.blocked` | `缺页面写权` / `先勾读` | 连接矩阵（`P:786-799`） |
| 协议体检通过 / 失败 | `--ok` / `--warn` | 左描边状态块 | `通过` / `失败` | 体检卡（`.mcp-doctor-status.ok/.bad`） |

### B.2 排版通道

- 每块都有 `mcp-eyebrow`（全大写小字号）+ 标题 + `mcp-hint` 说明的三段结构；卡片间用 `h3` 下 1px `--line` 分隔（`P:3878`）。
- 机器值（端点、key 前缀、uri、工具名、requestId）一律 `<code>` + mono 字体 + `--ac-hi`（`P:3887`）。
- 「事实边界」用**反色陈述**而不是隐藏：如「本地 Node…无网络 IP，如实标注」「浏览器桥 localStorage 保留 30 天」（`P:140`、`P:670`）。

### B.3 「不接受就报错」的校验（提交前置阻断 + 后端复核）

| 校验 | 前端表现 | 后端对应 |
|---|---|---|
| 名称必填 / ≤80 | 创建按钮 disabled（`!form.name.trim()`）；input `maxlength=80`（`P:750`、`P:880`） | `400 BAD_REQUEST` 密钥名称不能为空/最长 80（`K:407-408`） |
| 至少 1 工具 | 按钮 disabled `!form.allowedTools.length`（`P:880`） | `400` 至少选择一个工具（`K:469`） |
| 至少 1 连接 | 按钮 disabled `!form.connections.length`（`P:880`） | `400`（connections 解析抛错，`K:445`） |
| 至少 read 权限 | 按钮 disabled `!form.permissions.length`（`P:880`） | 同上 |
| 写工具无对应可写连接 | 警示条 `uncoveredWriteTools` + 按钮 disabled（`P:874-876`、`P:880`） | `403` `validateWriteToolPageCoverage`（`K:470-472`） |
| 工具数 >80 | 警示条 + issue ledger 标 warn（**不阻断**，`P:821-823`） | 无后端拒绝（客户端加载上限，非密钥约束，`D:366`） |
| ADMIN 代签角色高于目标用户 | `ownerRoleWarning` 非空即 disabled（`P:757`、`P:880`） | `403`「目标用户…不能签发更高角色」（`K:434-437`） |
| 代签目标范围未就绪 | 按钮 disabled（`!ownerScope \|\| loading \|\| !roleResolved`，`P:880`） | `403` 无法确认目标用户角色只能代签 VIEWER（`K:429-433`） |
| 配额 > 角色上限 | input `:max=limits.max*`（`P:764-775`） | `400`「requestsPerMinute 超出当前角色上限」(daily/monthly/expires 同)（`K:481-495`） |
| 试跑必填未填 | `x/y 必填` + 按钮 disabled + `title` 给原因（`P:366-373`） | tool error |
| 资源/提示词缺参 | `缺少：a,b` + 按钮 disabled；无凭证时提示「先填入服务端 key」（`P:438-444`、`P:465-471`） | — |
| JSON 模式非法 JSON | `mcp-field-error`（`P:335`） | — |
| 客户端配置里粘贴了非 MCP 凭证 | `onboardingToken` 只接受 `esq_mcp_<x>.<16+>` 或长度 ≥24 且无空格（`P:1200-1205`） | — |
| 只读 key 调写工具 | — | tool error `Connection ... is read-only`（`D:216`） |

**反向约束（设计要点）**：写复选框只对「当前身份真可写」的连接渲染，且随工具勾选实时回收不可写的写连接勾选，避免「能勾选、提交 403」（`P:3651-3672`、`K:796-799`）。

---

## C. 后端能力面

### C.1 MCP 端点（名称 + 一句话）

| 名称 | 一句话 |
|---|---|
| `GET /mcp` | 服务卡发现端点：协议版本、supportedVersions、serverInfo、工具/资源/模板/提示词、recommendedTools；`Accept: text/event-stream` 时自动切 SSE（`CTL:321-362`、`D:273`、`D:277-278`） |
| `POST /mcp` | JSON-RPC 2.0 主入口，承载 discover/initialize/tools/resources/prompts/completion/tasks（`CTL:499`、`D:382-390`） |
| `GET /mcp/sse` | 旧客户端 HTTP+SSE 兼容：先发 `endpoint` 事件指向 `/mcp/message?sessionId=`（`CTL:382-388`、`D:278`） |
| `POST /mcp/message` | SSE 会话的请求投递地址，响应以 `message` 事件回推（`CTL:399`、`D:278`） |
| 精简工具面 | `?surface=compact` 或 `X-MCP-Surface: compact`：保留 15 个 action 组，清空 resources/prompts 列表（`CTL:1034-1042`、`D:405`） |
| `server/discover` | 2026 客户端的无状态发现：支持版本/能力/身份/instructions/推荐工具（`CTL:1013-1023`、`D:392`） |
| `initialize` | 版本协商：受支持版本原样回显，未知旧版本回落 `2025-06-18`（`CTL:998-1009`、`D:392`） |
| Tasks 扩展 | `io.modelcontextprotocol/tasks`：客户端显式 opt-in 后长工具返回 durable task，支持 get/update/cancel（`CTL:2609-2621`、`D:394`） |
| MCP Apps | `io.modelcontextprotocol/ui`：暴露 `ui://esquerystudio/tool-console` HTML 资源并绑定到 15 个 action 工具（`D:394`、`B:1447`） |
| MRTR / InputRequired | 高危写操作对声明 `elicitation` 的客户端返回 `input_required`，确认后重试（`CTL:2485`、`D:394`） |

### C.2 密钥管理端点全表（前缀 `/internal/es/index/mcp/keys`，`K:57`；前端 `API:544-560`）

| Method+Path | 请求体 / 参数 | 响应字段 | 权限 | 错误码 |
|---|---|---|---|---|
| `GET /` | — | `keys[]`（每项=redacted+`connectionNames`）、`canManageAll`、`caller{username,role,canManageAll}`、`limits{}`、`availableTools[]`、`adminOnlyTools[]`、`availableConnections[]`、`auditRetentionDays` | 登录态；ADMIN 见全部，否则仅本人；需 devtools/mcp 页面授权 | `401 UNAUTHORIZED`、`403 FORBIDDEN`（`K:254-276`） |
| `GET /calls` | `keyId?`、`limit=500`（夹 1..2000） | `calls[]`、`count`、`retentionDays`、`source:"persistent"` | 同上；非 ADMIN 指定他人 key→403 | `401`、`403`、`404 NOT_FOUND`（`K:282-318`） |
| `GET /{id}/secret` | — | `id`、`prefix`、`secret`、`secretSaved:true` | owner 或 ADMIN | `409 MCP_KEY_SECRET_NOT_SAVED`（旧版未存密文）、`409 MCP_KEY_SECRET_UNREADABLE`（解密失败）、`403`、`404`（`K:328-354`） |
| `GET /owner-scope` | `owner?` | `owner`、`role`、`roleResolved`、`pagesKnown`、`connections[]`(含 `read/write/writeTools/writePages`)、`availableTools[]`、`limits{}`、`writeConnections[]` | 非 ADMIN 仅本人 | `403`（`K:360-393`） |
| `POST /` | `name`(必填≤80)、`owner?`、`role?`、`connections[]`、`permissions[]`、`connectionPermissions{}`、`allowedTools[]`、`requestsPerMinute=60`、`dailyQuota=5000`、`monthlyQuota=100000`、`expiresInDays=0` | `201`：store 返回体（含一次性 `secret`）+ `key`=redacted 快照 | ADMIN 可代任意人；非 ADMIN 仅本人且角色不高于本人 | `400`（名称/角色解析/工具空/配额越界）、`403`（代签、角色过高、写覆盖）、`429 MCP_KEY_LIMIT`（活跃 key 上限 10/ADMIN 100）（`K:396-527`） |
| `PUT /{id}` | `name`、`allowedTools[]`、`connections[]`、`permissions[]`、`connectionPermissions{}`、`requestsPerMinute`、`dailyQuota`、`monthlyQuota`、`expiresInDays?` | 更新后的 redacted | owner 或 ADMIN；保留 id/哈希/用量 | `409 MCP_KEY_REVOKED` / `MCP_KEY_EXPIRED` / `MCP_KEY_ROLE_INVALID` / `MCP_KEY_ROLE_STALE`、`501 MCP_KEY_UPDATE_UNSUPPORTED`、`400`、`403`（`K:530-640`） |
| `POST /{id}/rotate` | — | 一次性 `secret` + `key` redacted | owner 或 ADMIN | `409` 已撤销/已过期、`403`、`404`（`K:642-666`） |
| `POST /{id}/revoke` | — | revoke 后 redacted | owner 或 ADMIN | `404`、`403`（`K:668-685`） |

管理动作会写 `auditLog`（`create/update/rotate/revoke` + `actor` + `role` + `at`，保留 30 条，`K:687-695`、`R:162-166`）。

### C.3 key 记录字段全表（`R:49-88`）

| 字段 | 类型 | 语义 |
|---|---|---|
| `id` | String(12B base64url) | 主键，`R:90-94` |
| `prefix` | String | 明文前缀（列表可复制，用于日志检索，非完整 key） |
| `name` | String ≤80 | 显示名 |
| `owner` / `role` | String | **签发时的身份快照**，角色变更后需撤销重签（`R:38-39`、`D:245`） |
| `keyHash` | String | SHA-256(明文)，**认证唯一依据** |
| `secretEncrypted` | String | `v1:base64(iv‖ciphertext)` AES-256-GCM；绝不进 redacted |
| `allowedTools` | List | legacy 工具名白名单（action 组名会展开后逐项校验） |
| `connections` | List | 授权连接 id（`host` + 档案 id），空=host |
| `permissions` | List | 全局 `read`/`write`，空=只读 |
| `connectionPermissions` | Map<String,List> | 连接级覆盖；未列出的连接回落 `permissions`（`R:121-129`） |
| `requestsPerMinute` / `dailyQuota` / `monthlyQuota` | int/long | 配额，默认 60/5000/100000 |
| `enabled` | boolean | 撤销置 false |
| `createdAt` / `expiresAt` / `lastUsedAt` / `revokedAt` | Long | 时间线 |
| `requestCount` / `errorCount` | long | 累计调用/错误 |
| `toolCounts` | Map<String,Long> | 按工具计数（资源读取记 `resources/read`）；管理面返回 top20（`R:223-232`） |
| `dailyCounts` | Map<yyyy-MM-dd,Long> | 最近 31 天 UTC 每日请求；回显最多 31 天（`R:205-214`、`SVC:121-122`） |
| `auditLog` | List<Map> | 管理动作审计，保留 30 条 |
| `recentCalls` | List<Map> | 最近 100 条调用预览（`SVC:152-155`） |
| `lastTool` | String | 最近一次工具/方法 |
| `dayKey`/`dayCount`/`monthKey`/`monthCount`/`windowStart`/`windowCount` | 内部计数 | 限流窗口与日/月配额游标（`R:82-87`） |

**redacted 视图**（`R:168-237`）额外派生：`secretSaved`、`todayCount`、`monthCount`、`expired`；**永远不含** `keyHash` 与明文。

### C.4 配额与限流语义

- 固定 **60 秒**窗口，进程内 `synchronized(record)` 计数（`SVC:35`、`SVC:81-92`）。
- 顺序：窗口 → 日（UTC `yyyy-MM-dd`）→ 月（UTC `yyyy-MM`）；超限抛 429（`SVC:83-111`）。
- 错误：`MCP_RATE_LIMITED`（带 `Retry-After` 秒）、`MCP_DAILY_QUOTA_EXCEEDED`、`MCP_MONTHLY_QUOTA_EXCEEDED`（`SVC:90-111`）。
- 计量口径：`tools/call` + `resources/read` 计费；资源/提示词**列表**不计（`D:320`、`D:718`）。
- 角色上限（签发时校验，`K:903-925`；文案表 `D:349-353`）：

| 角色 | rpm | 日 | 月 | 有效期上限 |
|---|---|---|---|---|
| OPERATOR / 默认档 | 120 | 20,000 | 500,000 | 90 天 |
| rank3（REBUILD_OP/CLUSTER_OP/AUDIT_OP） | 300 | 50,000 | 1,000,000 | 90 天 |
| ADMIN | 600 | 200,000 | 5,000,000 | 3650 天 |

- 每用户活跃 key 上限 **10**（ADMIN 100），超限 `429 MCP_KEY_LIMIT`（`K:499-510`、`D:314`）。
- 多实例：每实例独立计数，是**显式部署边界**，不伪装分布式配额（`SVC:28-30`、`D:247`）。

### C.5 调用审计

- 一调用一条，独立于 key 文档的 100 条预览（`SVC:158-163`、`AC:23-30`）。
- 字段：`method`、`tool`（空则回填 method）、`at`、`ok`、`ms`，以及 meta 中存在的 `requestId`、`ip`、`remoteIp`、`ua`、`http`、`origin`、`transport`（`SVC:141-151`）。
- IP：优先 `X-Forwarded-For` 首跳，同时保留 remoteAddr；`X-Request-Id` 可由客户端传入，缺省生成并回写同名响应头（`CTL:917-935`）。
- 保留期：默认 **30 天**，最小 7 天（`SVC:47-51`）；每小时最多 prune 一次（`SVC:164-172`）。
- 审计写入异常**不影响**工具执行（`SVC:159-162`）。
- 日志两族：`[mcp-call]`（成功链）与 `[mcp-denied]`（状态码/code/key 前缀/requestId/IP/HTTP 路径/UA），可用同一 requestId 与响应头关联（`CTL:887-898`、`D:320`）。

### C.6 secret 存储与加密语义

- 认证只认 **SHA-256 十六进制**（`R:102-114`）；密文不参与认证（`R:36-39`）。
- 落盘密文 `v1:` + base64(iv‖ct)，AES-256-GCM，12B IV，128bit tag，AAD = `esquerystudio-mcp-key`（`CIPHER:55-87`）。
- 主密钥优先级：`esquerystudio.mcp.key-encryption-key` → `esquerystudio.mcp.token` → `~/.esquerystudio/mcp-secret.key`（自动生成、0600）→ 进程内随机（重启后旧密文不可解，明确告警）（`CIPHER:42-49`、`CIPHER:113-156`、`D:318`）。
- **绝不静默落明文**：加密失败返回 null，UI 明确提示该 key 无法回显（`CIPHER:69-87`）；解密失败 `409 MCP_KEY_SECRET_UNREADABLE`（`K:344-347`）。
- 明文只在创建/轮换响应出现一次，但**完整值可随时取回**（AES 密文），旧版本未存密文的 key 首次复制时询问轮换（`D:316`、`D:769`）。
- key 持久化档：默认控制集群索引 `esquerystudio_mcp_keys`；`store=jdbc` 时改用宿主 DataSource 的 `esquerystudio_mcp_key` 表；可整体替换 `McpKeyStore` Bean（`D:318-319`、`KS:26-86`）。

### C.7 权限裁决（页面授权模型）

- 页面键两种形态：静态 `devtools`/`mcp`，与 `conn:{id}:{page}` / `conn:{id}:w:{page}`（`K:719-730`、`K:732-737`）。
- 写权限判定：有 `conn:{id}:w:{page}` 直接可写；否则「页面可见 + 角色 ≥ OPERATOR」；`pages==null`（内置身份）时纯角色门（`K:855-860`、`D:297`）。
- 连接可见性：`pages` 里出现任一非 `conn:` 静态键即视为全连接可见（`K:833-842`）。
- 系统管理工具（Transform/Watch/SLM/Snapshot repo/Ingest/`es_cluster_state`）仅 ADMIN 可签发与调用，低角色代签时也不可选（`K:806-820`、`D:311`）。
- 代签 fail-closed：目标用户角色解析不到 → 只能 VIEWER；页面授权解析不到 → 只能签发宿主连接（`K:381-384`、`K:429-433`、`OR:23-36`）。
- 自定义 `McpKeyStore` 若未实现连接级权限重载，**明确抛错**而非静默丢权限（`KS:37-50`）。

---

## D. 客户端接入矩阵

面板 20 项（`P:1795-1816`），CLI 17 项（`CLI:18-36`）；`onboardingClientCount=20`（排除 http/stdio/local/browser/dbx 这些"接入方式"后按品牌计，`P:1818-1819`）。

| 客户端 | kind（`P:1829-1838`） | 配置路径（`CLI:19-35` / `P:1841-1849`） | 片段类型 |
|---|---|---|---|
| 通用 HTTP | 通用远程 MCP | — | `mcpServers` JSON + `Authorization: Bearer` |
| Claude Code | CLI 可写入 | 项目 `.mcp.json` 或 `~/.claude.json` | 可执行命令 `claude mcp add --transport http …` + `mcpServers` |
| Cursor | IDE / 配置文件 | `~/.cursor/mcp.json` | `mcpServers` JSON |
| CodeBuddy Code CLI | CLI 可写入 | `~/.codebuddy/.mcp.json` | `mcpServers` + `type:"http"` |
| ZCode | CLI 可写入 | `~/.zcode/cli/config.json` | `mcp.servers` + `type:"http"` |
| TRAE | CLI 可写入 | `.trae/mcp.json` | `mcpServers` JSON |
| VS Code | IDE / 配置文件 | `.vscode/mcp.json` | `servers` + `type:"http"/"sse"` |
| Windsurf | IDE / 配置文件 | `~/.codeium/windsurf/mcp_config.json` | `mcpServers` JSON |
| Codex | CLI 可写入 | `~/.codex/config.toml` | TOML `[mcp_servers.esquerystudio]` |
| DeepSeek Harness | CLI 可写入 | `cordis.yml` | 插件条目 `@deepseek-ai/dsh-mcp-client`，`transport: streamable-http` |
| OpenCode | CLI 可写入 | `~/.config/opencode/opencode.json` | `mcp.servers` + `type:"remote"` |
| Pi | IDE / 配置文件 | `~/.pi/agent/mcp.json` | `mcpServers` JSON |
| Cherry Studio | 桌面 GUI | 面板内粘贴 | `mcpServers` JSON |
| Qoder | CLI 可写入 | `~/.qoder/settings.json` | `mcpServers` + `type:"http"` |
| WorkBuddy | 桌面 GUI | `~/.workbuddy/mcp.json` | `mcpServers` + `type:"http"`（SSE 时换 `/mcp/sse`） |
| Antigravity | IDE / 配置文件 | `~/.gemini/config/mcp_config.json` | `mcpServers` JSON |
| DBX | **MCP Server（非客户端）** | — | 边界说明，不产出接入片段 |
| stdio 桥 | stdio 桥 | 由用户指向本地脚本 | `command: node` + `ESQ_MCP_URL/ESQ_MCP_TOKEN` |
| 本地 Node | 本机直连 / stdio | `~/.esquerystudio/mcp.json`（连接档） | `command: node … --config <mcp.json>` |
| 浏览器页面内桥 | 页面内桥 | — | `window.ESQueryStudioMCP.handle(...)`（仅 browser 构建出现） |

CLI 面（`CLI:154-223`）：`list`（tab 表）、`detect --json`（逐家 `commandFound`/`configFound`/`installed`，读不懂 `installed=null`）、`probe --url --token [--json]`（真实 initialize+tools/list，输出 `protocol/server/toolCount/key role/connections/permissions/per-connection/recentCalls`；失败给 `status`+`code`，`CLI:254-324`）、`install --client <id> [--local] [--write]`、`config --client <id>`；`--transport sse` 自动把 `.../mcp` 映射成 `.../mcp/sse`（`CLI:47-57`、`D:426`）。

---

## E. 可以砍掉的 / 必须照搬的

### E.1 与 ES 强相关 → 基础设施控制台**不需要**（连同其引用一并删除）

| 要砍的东西 | 证据 |
|---|---|
| key 存进 ES 索引（`esquerystudio_mcp_keys`、`EsMcpKeyStore`、索引自动建/动态建索引告警） | `D:318`、`KS:23-25` |
| 「宿主/控制集群 = `host`」这条连接 id 及 `enrichConnectionNames` 的「宿主 / 控制集群」特判 | `K:753-758`、`K:774-783` |
| `store=jdbc` 档与 `esquerystudio_mcp_key` 表语义（如新栈本身就是 DB 栈，则**反向保留** jdbc 档、砍掉 ES 档） | `D:319` |
| 130 个 ES 细粒度工具 + 15 个 action 组 + 工具包四档 + `es_rest` 读写分类 | `D:531-551`、`D:743-754`、`B:1176-1202` |
| ES 专属只读资源（`esquerystudio://connections|cluster|indices|mapping…`）与 5 个 ES 取证提示词 | `D:706-726` |
| 工具试跑里的 ES schema 字段（index/query/size…）与 `datist index` 补全 | `P:331-364`、`P:419-424` |
| `MCP Apps ui://esquerystudio/tool-console` 里 ES 专属文案 | `CTL:111`、`D:394` |
| 「ES 版本 6/7/8/9 兼容」相关说明与 `es-stack-contract` 依赖 | `D:756-762` |
| 演示站/浏览器直连 ES 的 `isDemoMode` / `browserApi` 分支（若新栈无纯前端 ES 版） | `P:13`、`P:1210`、`P:1414-1425` |

### E.2 与 ES 无关 → **应当逐项照搬**

1. **五工作台标签 IA**（01–05 + 角标 meta）与「信号链 CLIENT→TRANSPORT→AUTH→SCOPE→AUDIT」（`P:30-96`）——这是本页最值的资产：它把"签发的范围 = 执行的边界"变成一条可见链路。
2. **key 台账 + Key Inspector 双栏**（左卡片列表 / 右 4-tab 检查器），以及卡片上的「身份行 / 范围 chip 行 / 双 meter / footer 四元组」（`P:921-1105`）。
3. **一次性明文弹窗的三条铁律**：不可 Esc、不可点遮罩关闭；复制失败即全选并提示 Ctrl+C；同时给 `.env` 下载与可粘贴配置（`P:1116-1152`、`P:3610-3615`）。
4. **连接×读/写权限矩阵 + 工具白名单两级授权模型**，含「未勾读→先勾读」「无页面写权→缺页面写权」的**不可选态文案**（`P:778-803`）。
5. **代签范围预览**（`GET /owner-scope`）：先取目标用户角色与可签发集合再收窄 UI，避免"能勾选、提交 403"（`K:360-393`、`P:1641-1670`）。
6. **签发结果预览条（issue ledger）**：身份/连接/写权限/工具面四格，越界转 warn 色（`P:742-747`）。
7. **调用审计表 9 列 + 行内展开 + 复制排障包 + 复制整条 JSON**，KPI 五格与实时开关（`P:597-660`）。
8. **客户端矩阵 + 三步指示 + 排障三段 + "MCP Server 不是客户端"的边界块**（`P:489-592`）。
9. **视觉语法**：只读=accent、可写=warn、破坏性=danger、仅ADMIN=warn 虚线、配额≥80%=warn meter、过期=warn 去光晕、撤销=灰（B.1 表）。
10. **secret 加密语义**：SHA-256 只做认证 + AES-256-GCM 可回显密文 + 主密钥三级回退 + 绝不静默落明文（`CIPHER` 全篇）。
11. **fail-closed 三处**：代签角色解析不到只能 VIEWER、页面授权解析不到只能 host、自定义 store 不支持连接级权限就抛错（`K:429-433`、`K:381-384`、`KS:44-50`）。
12. **配额/限流语义**：60s 固定窗口、UTC 日/月、角色档上限表、每用户活跃 key 上限、多实例边界如实声明（C.4）。
13. **审计字段与保留期**（30 天/最低 7 天，每小时 prune，写失败不影响执行）（C.5）。
14. **CLI 的 detect/probe/install 三命令形状与输出字段**（`CLI:154-324`）——尤其 `installed` 可为 `null` 的诚实语义。

---

### 未查明

- 面板中「精简 key」按钮的具体阈值与后端是否真收窄：前端仅在 >80 时提供入口并预选 core 包（`P:947-950`、`D:366`）；对应后端无专用端点，走 `PUT /{id}`（`K:530`）。
- `EsMcpKeyStore` / `JdbcMcpKeyStore` 内部字段映射细节未逐行核对（本次按接口 `KS:26-86` 与文档 `D:318-319` 描述，未展开 25KB 实现）。
- `McpController.java` 的 Tasks/MRTR 具体请求/响应样例未展开（按要求只列名称+一句话）。
