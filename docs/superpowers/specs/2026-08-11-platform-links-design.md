# 平台链接（Platform Links）设计说明

> 日期：2026-08-11 · 状态：已确认（brainstorming 输出，视觉 mockup 经用户点选认可）
> 配套实施计划：`docs/superpowers/plans/2026-08-11-platform-links.md`（writing-plans 产出）

## 1. 背景与目标

使用者需要在基础设施控制台内**手动维护公司内部平台的跳转入口与凭据**：Hermes 平台各环境地址+账号密码、Loki 日志平台、代码扫描（SonarQube）等。这些平台**不是** Provider 扫描出来的资源——既有 `consoleLink` 机制（从扫描资源自动推导阿里云/Nacos 官方控制台地址）覆盖不了它们，属于全新数据域。

目标：新增独立页面 `#/platform-links`，团队共享、权限管控、凭据走 reveal 纪律，与连接中心/资源中心并列成第三 tab。

### 设计原则（贯穿实施全程）

1. **用户维度、产品维度、体验拉满**：每个交互状态自解释（空态说明原因+给出下一步、错误态可归因可重试、进行态可观测），文案诚实，不写任何「看起来能用实际不能用」的东西。
2. **章程对齐**：密钥不明文落库、不明文直出、reveal 有 TTL 与审计；统一 `Result` code/message；`noStore`；`InfrastructureRequestFieldGuard` 字段白名单。
3. **先例复用**：存储（mapper+独立 SqlSessionFactory）、审计（`InfrastructureAuditEnrichment`）、reveal 呈现（TTL 倒计时+立即隐藏）全部沿用既有形态，不发明新模式。

## 2. 关键决策

| # | 决策 | 结论 | 拒绝的替代 |
|---|---|---|---|
| D1 | 共享范围 | **团队共享目录**：宿主 DB 新表，权限+审计 | 个人 localStorage（换人即丢、无审计）；yml 登记（改动需重启，不适合手动管理） |
| D2 | 凭据策略 | **密码走 reveal 机制**：AES-GCM 加密落库，reveal 接口按次解密返回，TTL+审计 | 不存密码（用户明确要管账号密码）；明文落库（违反章程） |
| D3 | 呈现形态 | **仅独立页面** `#/platform-links`，资源中心不内嵌任何区块；「体现」= 壳导航并列第三 tab | 资源中心嵌卡片区（用户终审砍掉：保持资源中心专注） |
| D4 | 存储架构 | **starter 内置 MyBatis mapper + 宿主执行一个 DDL**（与快照/验证持久化同模式） | 纯 SPI 宿主自实现（口径漂移）；塞既有表（模型污染） |
| D5 | 权限模型 | 复用既有权限点：查看=`infra:resource-locator:view`，增删改+reveal=`infra:resource-locator:config`（reveal 对齐连接密钥的写级口径） | 新增权限点（宿主零新增成本优先） |
| D6 | 密钥未配置 | **诚实降级**：涉密写/reveal 报 `PLATFORM_LINK_SECRET_NOT_CONFIGURED`，无密码条目功能正常 | 静默禁用/静默存明文（违反「未知不猜、失败诚实」） |
| D7 | 审计 | 复用 `InfrastructureAuditEnrichment` 通道；增/删/改/reveal/复制各写一条，**永不写秘密本体** | 新建审计通道（无必要） |

## 3. 数据模型

新表 `infra_platform_link`（逻辑删除，留痕可追）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | |
| `platform_group` | VARCHAR(64) NOT NULL | 平台分组（hermes/loki/sonar…，自由文本+前端建议值） |
| `link_name` | VARCHAR(128) NOT NULL | 条目名（如「Hermes 大盘-QA」） |
| `environment` | VARCHAR(32) NOT NULL DEFAULT '' | 环境（qa/uat/prd…，自由文本+建议值；无环境语义的平台留空） |
| `url` | VARCHAR(512) NOT NULL | 跳转地址，仅允许 http/https（服务端校验） |
| `account` | VARCHAR(128) NULL | 账号（可空：SSO 类平台无独立凭据） |
| `secret_cipher` | VARCHAR(1024) NULL | 密码密文（AES-GCM，Base64；可空；**永不出 list 响应、永不出 toString/日志**） |
| `remark` | VARCHAR(512) NULL | 备注（如「只读账号，写操作走个人域账号」） |
| `sort_no` | INT NOT NULL DEFAULT 0 | 组内排序 |
| `created_by` / `updated_by` | VARCHAR(64) | 操作人（审计上下文取） |
| `created_at` / `updated_at` | DATETIME(3) | |
| `deleted` | TINYINT NOT NULL DEFAULT 0 | 逻辑删除标记 |

索引：`idx_infra_platform_link_group_env (platform_group, environment, deleted)`。建表由 starter 内置 Flyway 迁移 `infra-schema/V3__platform_link.sql` 自动完成（独立 history 表 `infrastructure_schema_history`，测试库同享，宿主零手工 DDL）；仅当宿主显式配置 `infrastructure.flyway.enabled=false` 时，才需按 README 接入节的样例手工建表。

## 4. 后端架构与 API

### 4.1 组件分解（starter 内新增，包 `io.github.dengmeiluan.infra.platform`）

| 组件 | 职责 |
|---|---|
| `InfrastructurePlatformLink`（entity）+ `InfrastructurePlatformLinkMapper`（+XML） | CRUD，全部 SQL 带 `deleted=0`；mapper 入既有 `io.github.dengmeiluan.infra.mapper` 扫描包 |
| `InfrastructurePlatformLinkCipher` | AES-GCM 加解密；密钥来自 `infrastructure.platform-link.secret-key`（宿主 yml 注入）；未配置时涉密操作抛 `PLATFORM_LINK_SECRET_NOT_CONFIGURED` |
| `InfrastructurePlatformLinkService(Impl)` | 业务编排：校验（url scheme、必填）、加密写库、reveal 解密、排序/分组输出 |
| `InfrastructurePlatformLinkController` | HTTP 端点，`@RequestMapping("/api/infrastructure/platform-links")`，惯例全对齐既有 Controller |
| `InfrastructureModuleProperties.PlatformLink`（嵌套配置类，非独立 Properties） | `infrastructure.platform-link.*`：`secret-key`、`reveal-seconds`（默认对齐连接域 revealSeconds 语义） |
| DTO | `InfrastructurePlatformLinkVO`（**无 secret 字段**）、`SaveRequest`（create/update 共用，含明文密码字段仅入参用）、reveal 复用既有 `InfrastructureSecretVO` |

### 4.2 端点契约

| 端点 | 权限 | 说明 |
|---|---|---|
| `GET /api/infrastructure/platform-links` | `infra:resource-locator:view` | 全量列表（含 account，**绝不含 secret_cipher**），按 platform_group+sort_no 有序 |
| `POST /api/infrastructure/platform-links` | `infra:resource-locator:config` | 新增；password 明文仅存在于请求体，服务端立即加密，全程不落日志 |
| `PUT /api/infrastructure/platform-links/{id}` | `infra:resource-locator:config` | 更新；password 字段缺省=不改动原密文，显式空串=清除凭据 |
| `DELETE /api/infrastructure/platform-links/{id}` | `infra:resource-locator:config` | 逻辑删除 |
| `POST /api/infrastructure/platform-links/{id}/secret/reveal` | `infra:resource-locator:config` | 解密返回 `InfrastructureSecretVO{value, expiresAt}`；无凭据条目报 `PLATFORM_LINK_NO_SECRET` |
| `POST /api/infrastructure/platform-links/{id}/secret/copy` | `infra:resource-locator:config` | 复制审计端点（对齐连接域 `/secret/copy` 先例）：返回同款 `InfrastructureSecretVO`，前端复制一律走此端点而非复用 reveal 结果，保证「显示」与「复制」各写一条审计 |

统一纪律：`noStore(Result.ok(...))`、`InfrastructureRequestFieldGuard.requireOnly`、审计 `action=PLATFORM_LINK_*;status=STARTED/SUCCESS`（create/update 的 SUCCESS 审计串含 id 与 group，group 经 safeAuditValue 消毒；delete/reveal/copy 仅含 id；永不含秘密本体）。

### 4.3 错误码（入既有错误码分层体系，随统一 `Result` code/message 返回）

`PLATFORM_LINK_NOT_FOUND` / `PLATFORM_LINK_NO_SECRET` / `PLATFORM_LINK_SECRET_NOT_CONFIGURED` / `PLATFORM_LINK_INVALID_URL` / 校验类沿用 `INVALID_REQUEST`。消息文案中文、可归因、含下一步（如密钥未配置：「未配置平台链接加密密钥，请联系管理员在宿主配置 infrastructure.platform-link.secret-key」）。

## 5. 安全设计

- **加密**：AES-GCM（随机 IV，密文=Base64(iv+cipher+tag)）；密钥仅来自宿主配置，不进 git、不进 DDL、不进测试断言值。
- **reveal 纪律**：与连接密钥完全一致——`config` 权限、按次解密、返回 TTL（`reveal-seconds`）、reveal/复制各写一条审计；VO/entity 的 `toString` 不含秘密（契约测试钉死，同既有 `toStringNeverLeaks` 形态）。
- **list 防泄漏**：`InfrastructurePlatformLinkVO` 根本没有 secret 字段（结构性防泄漏，不靠「记得不 set」），契约测试断言序列化 JSON 无 `secret` 键。
- **打开安全**：前端复用 `openSafeConsoleLink` 同款（新窗口 + `noopener,noreferrer` + unsafe scheme 拦截）。

## 6. 前端设计（`#/platform-links`，React + antd v6 暗色，与既有页面同栈）

> 视觉基准：brainstorm mockup `platform-links-pages.html`（用户已点选认可），`.superpowers/brainstorm/387-1786415144/content/`。

- **壳导航**：`ConsoleApp.tsx` header 增加三 tab（连接中心/资源中心/平台链接），ROUTES 注册新页；宿主 quotehub 菜单登记列入接入清单。
- **页面结构**：标题+说明（「集中维护公司内部平台地址与凭据」）→ 搜索框（平台/名称/环境过滤，纯前端）+「+ 新增链接」（config 可见）→ 按 `platform_group` 分组的卡片网格（组头=分组名+数量）。
- **卡片**：名称+环境 Tag（配色与资源中心环境口径一致）+ 地址（打开/复制）+ 账号（复制；`account` 与 `secret_cipher` 均为空的条目凭据区显示固定文案「无独立凭据（如 SSO 域账号登录）」，不再渲染密码行）+ 密码（●●● 遮罩 + 👁 显示）+ 备注 + 编辑/删除（config 可见）。
- **reveal 展开态**：复用连接密钥的呈现纪律——明文 + TTL 倒计时（到期自动隐藏）+ 立即隐藏 + 复制；同屏同卡片只允许一个 reveal 展开。
- **三态**（自解释章程）：加载态（骨架卡片）；空态（「还没有平台链接」+ 原因 + config 权限给「新增第一条」按钮 / view 权限给「请联系管理员登记」文案）；错误态（可归因 message + 重试按钮）。
- **编辑 Modal**：分组/环境给建议值（既有数据去重 + 常用 qa/uat/prd）但允许自由输入；url 前端预校验 http/https；password 编辑态留空=不改动（placeholder 明示「留空则不修改密码」）；删除二次确认（Popconfirm，文案说明逻辑删除可追）。

## 7. 测试策略

| 层 | 内容 |
|---|---|
| 后端单测（TDD：红→绿→元验证） | Cipher 加解密往返/篡改拒绝/未配置诚实报错；Service CRUD+逻辑删除+url 校验+密码缺省不改动；reveal 权限+TTL+审计断言；list 无 secret 契约；VO toString 不泄漏契约；mapper 契约测试（DDL 锚点/statement 清单/无 `${}`/可解析注册，对齐既有 *MapperContractTest 先例） |
| 前端单测 | 分组/排序/搜索过滤纯函数；权限可见性矩阵（view/config 两视角）；reveal TTL 倒计时与手动隐藏；编辑 Modal「留空不改密码」语义；契约锁（渲染路径无 secret 字段） |
| 浏览器取证（波末） | 冒烟环境（5174+7788）全链路：新增→列表→reveal→复制→编辑→删除→空态；view 权限视角；密钥未配置降级文案 |

基线：后端终值 2351；前端终值 508（执行期 surefire/npm 汇总）。全程纪律：TDD、每任务 commit（conventional commit）、文案诚实、错误码统一。

## 8. 宿主接入清单（README 同步）

1. 建表：默认零操作——starter 内置 Flyway 自动执行 `V3__platform_link.sql`（独立 history 表）；仅 `infrastructure.flyway.enabled=false` 的宿主需手工执行 DDL（样例即仓内迁移脚本，README 端点清单的平台链接节有指引）。
2. yml 配置：`infrastructure.platform-link.secret-key`（涉密功能必需；不配则涉密操作诚实报错）、可选 `reveal-seconds`。
3. 菜单登记：`#/platform-links` 入口；权限点复用 `infra:resource-locator:view/config`，无需新增权限串。

## 9. 验收标准

1. 三类用户故事走通：config 用户登记一条 hermes QA（含密码）→ 列表可见 → reveal 30s 自动隐藏且审计两条（显示+复制）→ 编辑留空密码保存后 reveal 仍为原密码 → 删除后列表消失；view 用户全程只见只读形态；无权限用户 403 文案诚实。
2. 密钥未配置环境：无密码条目全功能正常；涉密写/reveal 报 `PLATFORM_LINK_SECRET_NOT_CONFIGURED` 且文案指引配置项。
3. 资源中心/连接中心零改动回归全绿（后端终值 2351、前端终值 508、vite build 通过）。
4. 审计台可见 PLATFORM_LINK_* 事件，且任何审计/日志/响应体中不出现秘密明文。

## 10. 范围外（明确不做）

- 资源中心/连接中心的任何内嵌展示（D3）。
- 凭据与资源中心具体连接的绑定联动。
- 链接的批量导入导出、可用性探活、访问统计（YAGNI，待真实使用反馈再议）。
