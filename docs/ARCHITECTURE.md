# 架构

> 这份文档回答三个问题：**它由哪些部分组成**、**一次请求怎么走**、**为什么这样切**。
> 看完你应该能在脑中重建这个系统，而不是记住一堆类名。

---

## 一、一句话概括

一个 Spring Boot Starter：宿主引入依赖 + 实现一个 SecurityContext SPI，就在自己的门户里
获得「连接中心 / 资源中心 / 服务配置中心 / 平台链接 / 接入与规则 / MCP 工具面 / 接入链路」七个页面，
外加一个只读的 MCP 工具面给外部 AI 客户端。

**控制台是嵌进宿主的，不是独立服务。** 没有独立的登录、没有独立的部署单元。

---

## 二、分层

```
┌──────────────────────────────────────────────────────────────────────┐
│  宿主的 Spring Boot 应用                                              │
│  ┌────────────────────────────────────────────────────────────────┐  │
│  │  Security / Session / 角色权限  ← 宿主既有设施（starter 不接管）│  │
│  └────────────────────────────────────────────────────────────────┘  │
│                                                                      │
│  ┌────────────────  infrastructure-spring-boot-starter  ──────────┐  │
│  │                                                                │  │
│  │  ① web 层        Controller + 异常处理 + WS handler            │  │
│  │                  /api/infrastructure/**  ·  /ws/infrastructure │  │
│  │                                                                │  │
│  │  ② mcp 层        JSON-RPC 分发 + 工具注册 + 生产写护栏         │  │
│  │                  POST /mcp  ·  GET /mcp                        │  │
│  │                                                                │  │
│  │  ③ 领域层        connection / catalog / configcenter           │  │
│  │                  （解析、验证、检索、目录定位、配置原文）       │  │
│  │                                                                │  │
│  │  ④ 数据面        MyBatis mapper + Flyway 迁移                  │  │
│  │                  PolarDB PG（pg_search BM25 投影表）           │  │
│  │                                                                │  │
│  │  ⑤ 接入层        provider / scanner / parser / registry           │  │
│  │                  （声明式 yml + SPI，新增来源不改核心）          │  │
│  │                                                                │  │
│  │  ⑥ 静态资源      console 构建产物（React，打进 jar）          │  │
│  │                  /infrastructure-console/**                    │  │
│  └────────────────────────────────────────────────────────────────┘  │
│                                                                      │
│  宿主必须提供：InfrastructureSecurityContext（缺了启动即失败）        │
│  宿主可选提供：AuditLogger / Cache / SourceProvider / Scanner         │
└──────────────────────────────────────────────────────────────────────┘
```

**运行基线是 Java 21 与 Spring Boot 3.4.13**，自动配置通过 `AutoConfiguration.imports` 注册。
**切分的依据是「谁会改它」**：①②③ 是产品逻辑，改动来自本项目；④ 是存储契约，改动跟着
PG 版本走；⑤ 是接入扩展点，改动来自使用方；⑥ 是表现层，改动来自设计迭代。四类人改四块，
互不牵连。

---

## 三、一次请求怎么走

以「连接列表 + 关键词检索 + 分页」为例：

```
浏览器
  │  GET /api/infrastructure/connections?keyword=nacos&page=1&size=100
  ▼
① Controller
  │  @PreAuthorize("hasAuthority('infra:connection:view')")   ← 宿主权限串
  ▼
③ ConnectionSearchService
  │  ① 拼筛选 SQL（把 keyword + 六个维度折成 pg_search 的 BM25 查询）
  │  ② 一条 SQL 同时拿：命中行 + 总数 + 五维分面计数
  ▼
④ Mapper → PolarDB PG（infra_connection_search_doc 投影表）
  │  投影表由「快照发布」链路维护：源数据变 → 重算投影 → 页面立刻可见
  ▼
返回 { records: 当前页, total: 命中总数, facets: 五维计数, warnings: 未下推的维度 }
```

**为什么是一条 SQL**：分页 + 筛选 + 分面如果分三次查，三次之间数据可能变，
「共 22 条」和「列出 21 条」会对不上。一条 SQL 保证三者同源同刻。

**warnings 是什么**：投影表没有 regions/instances 等列，这些维度不下推到 SQL。
与其静默忽略，不如在响应里显式声明「你筛的这维在服务端没生效」——前端据此提示，
而不是给一个看起来正确其实是错的列表。

---

## 四、MCP 那条路

```
外部 AI 客户端
  │  POST /mcp   Authorization: Bearer <API-key>
  ▼
② JSON-RPC 分发（initialize / ping / tools/list / tools/call）
  │  ① API-key → 权限集（fail-closed：认不出就拒绝）
  │  ② 按「工具 + 动作」两级判权
  ▼
  ├─ 读动作 ──────────────► ③ 领域层（与页面走同一套服务）
  │
  └─ 写动作 ──► McpProductionGuard.requireNonProduction*()
                  │
                  │  fail-closed 白名单判定：
                  │    环境为空        → 生产（拦）
                  │  只有 dev/qa/uat  → 测试（放行）
                  │  其余一切（含 prd / staging / prod1 / 未知）→ 生产（拦）
                  ▼
               拒绝，并在报文里说明是生产原因
```

**这条护栏是硬不变量，不是配置项**：没有开关能关掉它。
`McpProductionWriteE2ETest` 用真实 Tomcat + 真实 HTTP 验证六个场景——
把护栏改成恒返回 false，其中两条立刻变红（这是刻意验证过的）。

> 为什么用「白名单」而不是「黑名单」：黑名单永远漏。`staging`、`gray`、`live`、`prod1`
> 这些名字谁都想得到，但没人能穷举。白名单的代价是未知环境被误拦——**这个方向的错误是安全的**。

---

## 五、接入扩展点（这里决定了它能不能被复用）

```
yml 声明来源                SPI 实现                     运行时
─────────────              ─────────────                ─────────
sources:                   InfrastructureConnection      解析出连接坐标
  - sourceKey: nacos-qa      Provider          ──────►  （host/port/账号/凭据引用）
    providerType: NACOS
    environment: qa        InfrastructureResource      枚举出资源清单
  - sourceKey: my-kafka      Scanner           ──────►  （库/表/Topic/索引）
    providerType: KAFKA
                           ─────────────────────
source-match-rules:        匹配规则（声明式）            决定「一条资源算不算这个来源」
  my-kafka:                  fields / mode / rules
    fields: [name, alias]
    mode: contains
```

**优先级合并**：多个来源声明同一份资源时，按 `priority` 数字小的先命中，
**重复资源只保留高优先级那一份**。这样「内部目录」可以覆盖「自动扫描」的噪声。

---

## 六、为什么这样切（几个刻意的决定）

| 决定 | 理由 |
|---|---|
| **不做独立服务，只做 starter** | 独立服务意味着宿主要在两套登录之间同步身份。控制台要看到的是宿主里**已经登录的那个人**，那就必须活在宿主进程里。 |
| **仓根没有 Maven 聚合 pom** | 每个 starter 一个目录、各自继承 `spring-boot-starter-parent`。改一个不影响另一个，也没有「升级父 POM 要全仓回归」的连锁。代价是不能在根目录一次构建全部——这个代价是主动选的。 |
| **console 产物不入库，构建时生成** | 产物入库会让每次前端改动都变成二进制 diff，review 时看不见实际改了什么。代价是构建必须先 `npm ci && npm run build`，由 antrun 在 `process-resources` 阶段强制校验（缺产物直接构建失败，防打出空 jar）。 |
| **检索强制 pg_search BM25** | 87 万行任意子串用 `LIKE` 全表扫，POC 实测慢到不可用。pg_search 一条 SQL 出检索+分面。代价是宿主 DBA 必须先 `CREATE EXTENSION pg_search`——启动期探针会 fail-fast 提示，而不是等到第一次查询才报错。 |
| **V35 聚合与 SWR** | V35 为资源统计增加覆盖索引与来源计数 rollup；聚合读取使用 stale-while-revalidate，软过期先返最近健康值，再由单飞后台刷新。 |
| **生产写禁令做进代码而不是配置** | 配置可以被改。这条约束是「绝不可以」，那它就不能是可改的东西。 |

---

## 七、目录与代码的对应

```
infrastructure-spring-boot-starter/
├── src/main/java/io/github/dengmeiluan/infra/
│   ├── web/          ① Controller / WS handler / 异常映射
│   ├── mcp/          ② JSON-RPC 分发、工具注册、生产写护栏
│   ├── core/         ③ 连接解析 / 只读验证 / 快照发布 / 刷新编排
│   ├── catalog/      ③ 资源目录 / 统一检索 / 匹配规则注册表
│   ├── configcenter/ ③ 多命名空间配置原文 / 跨环境对比
│   ├── link/         ③ 平台链接（加密存储 + 审计）
│   ├── provider/     ⑤ 连接来源 Provider（按产品族分：Nacos / Kafka / Redis / SQL …）
│   ├── scanner/      ⑤ 资源扫描器（枚举库表 / Topic / 索引）
│   ├── parser/       ⑤ 连接配置文件解析（.properties / yml / 多行文本）
│   ├── registry/     ⑤ 来源与规则注册表
│   ├── spi/          ⑤ 宿主契约（SecurityContext / AuditLogger / Cache）
│   ├── security/     ① 权限串判定
│   ├── entity/  mapper/  ④ 持久化实体与 MyBatis 接口
│   └── vo/  dto/  model/ 传输对象、入参 DTO 与领域模型
├── src/main/resources/
│   ├── mapper/infrastructure/   ④ MyBatis SQL
│   ├── infra-schema-pg/         ④ Flyway PG 迁移
│   └── static/infrastructure-console/  ⑥ console 构建产物（不入库，构建时生成）
├── console/          ⑥ React 控制台源码
└── mcp/              零依赖 Node 桥 / CLI
```

---

## 运行模式（client / console）

`infrastructure.mode` 决定安全上下文（SPI）的来源。

### mode=client（默认）

嵌入宿主运行。**宿主必须提供 `InfrastructureSecurityContext`**（以及可选的
`InfrastructureAuditLogger` / `InfrastructureCache`）。缺失时 `InfrastructureSpiGuard`
启动期 fail-fast——这是防「端点上线但鉴权悬空」的有意设计。

```yaml
infrastructure:
  enabled: true
  mode: client   # 默认，可省略
```

### mode=console（独立/本机运行）

用于独立 server / demo host 等**无宿主安全设施**的场景。宿主未提供 SPI 时，starter
自动补一个内置控制台用户（授予全部 `infra:*` 权限），使 `SpiGuard` 通过。

```yaml
infrastructure:
  enabled: true
  mode: console
```

**安全边界（务必读）**

- 内置鉴权 = 固定全权用户，**仅限独立/本机运行**。生产宿主**绝不可**开启 `mode=console`。
- 宿主若同时提供了 `InfrastructureSecurityContext`，它经 `@ConditionalOnMissingBean`
  **优先**，内置用户不会顶替宿主鉴权。
- 真正对外暴露 MCP 时，MCP 仍有独立的 API-key + 权限 + 审计门禁（见
  [MCP.md](MCP.md)），与 `mode` 解耦。

## 控制台实时协同协议（HTTP 首查 + WS 增量）

console 的实时协同（锚点：`web/ws/InfrastructureConnectionWebSocketHandler`、
`web/ws/InfraEventType`）四轮迭代后定型如下：

- **HTTP GET 只用于首屏与断线恢复的全量基线**；后续 CRUD / 长任务一律走 WS action。
- **信封**：请求 `type=INFRA_CONNECTION_REQUEST`，`data={requestId, action, payload}`；
  响应 `type=INFRA_CONNECTION_RESPONSE`，`data={requestId, action, success, payload, error}`；
  `requestId` 必填（缺了返回 `REQUEST_ID_REQUIRED`），用于请求-响应配对。
- **广播增量不广播全量**：`INFRA_CONNECTION_UPDATED` 只推变化条目；全量刷新走显式首查。
  大列表全量广播曾被证实是性能与一致性双输。
- **每个 action 重新校验权限**（握手通过 ≠ 永久授权），且**每条消息重新
  `authenticateToken`**——连接存活期内令牌吊销对下一条消息即时生效。
- **WS 写操作显式审计**：`method="WS"`，`url="/ws/infrastructure#<ACTION>"`（锚点：
  `core/InfrastructureConnectionAuditService.recordWebSocket`），成功失败都记录。
- 错误码闭集：`REQUEST_ID_REQUIRED / ACTION_REQUIRED / SESSION_INVALID /
  PERMISSION_DENIED / ACTION_UNSUPPORTED / INFRA_REQUEST_FAILED`；新增 action 时错误
  语义必须落入既有码或显式扩展，禁止自由文本当错误码。

---

## 延伸阅读

- [QUICKSTART](QUICKSTART.md) — 三步接进来
- [SPI-CONTRACT](SPI-CONTRACT.md) — 扩展点的完整契约
- [starter README](../infrastructure-spring-boot-starter/README.md) — 配置项全表与端点清单
- [MCP 接入](MCP.md) — 客户端视角

---

## 附：想直接读代码，从这几个文件开始

| 想了解 | 从这里读 |
|---|---|
| 宿主怎么接进来（缺了它启动就失败的那个 SPI） | `spi/InfrastructureSecurityContext.java` |
| **启动期守卫**：缺 SPI 为什么直接抛（而不是静默降级） | `config/InfrastructureSpiGuard.java` |
| **启动期守卫**：pg_search 扩展缺失为什么直接抛 | `config/InfrastructurePgSearchGuard.java` |
| 自动配置装配入口（`@ConditionalOnMissingBean` 的主战场） | `config/InfrastructureAutoConfiguration.java` |
| MCP 自动配置（工具注册与开关） | `config/InfrastructureMcpAutoConfiguration.java` |
| 生产写禁令到底怎么判 | `mcp/McpProductionGuard.java` |
| 匹配规则注册与启动期校验 | `catalog/InfrastructureMatchRuleRegistry.java` |
| 连接只读验证怎么做 | `core/InfrastructureConnectionVerifier.java` |
