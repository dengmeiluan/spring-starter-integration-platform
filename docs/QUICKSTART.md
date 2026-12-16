# 快速开始

> 目标：从零到「打开控制台能看到自己的连接」。
> 全程只需三步，**不要改 starter 的任何代码**——定制一律走 SPI。
>
> 完整配置项与端点清单见 [infrastructure-spring-boot-starter/README.md](../infrastructure-spring-boot-starter/README.md)；
> AI 助手接入视角见 [infrastructure-spring-boot-starter/AGENTS.md](../infrastructure-spring-boot-starter/AGENTS.md)。

---

## 第 0 步：先确认三件前置条件

| # | 前置 | 怎么确认 | 不做会怎样 |
|---|---|---|---|
| 1 | 宿主的 infra 库是 **PostgreSQL**（PolarDB PG），且已装 `pg_search` 扩展 | `SELECT * FROM pg_extension WHERE extname='pg_search';` | 启动即失败：`InfrastructurePgSearchGuard` 会明确报「扩展缺失」 |
| 2 | 宿主主 `DataSource` 是 `@Primary`（多数据源时） | grep 宿主的 `@Primary` | 注入歧义，启动失败 |
| 3 | 宿主 Security 知道 `infra:*` 权限串 | 读宿主角色授权配置 | 登录用户全部 403 |
| 4 | 宿主使用 Java 21 与 Spring Boot 3.4.13 | `java -version` / 检查 parent POM | API 与 Jakarta 命名空间不匹配，启动或编译失败 |

第 1 条是硬门槛：检索底座强制 pg_search BM25，没有它起不来。
由 DBA 执行一次即可：`CREATE EXTENSION pg_search;`
Flyway V31 还会为配置内容索引尝试创建 `pg_trgm`；若部署账号无创建扩展权限，需 DBA 执行
`CREATE EXTENSION pg_trgm;` 后重跑迁移。
Spring Boot 3.4 使用 Flyway 10 时，宿主还需提供 `org.flywaydb:flyway-database-postgresql`，
与 `org.flywaydb:flyway-core` 保持同一 BOM 版本。

---

## 第 1 步：加依赖与配置

```xml
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>3.0.0.RELEASE</version>
</dependency>
```

最小 `application.yml`：

```yaml
infrastructure:
  enabled: true
  datasource:
    url: jdbc:postgresql://your-db:5432/infra
    username: infra_app
    password: ${INFRA_DB_PASSWORD}
  # 来源登记：一个来源至少要有 sourceKey 与如何找到它
  sources:
    - sourceKey: nacos-qa
      displayName: Nacos · QA 声明
      providerType: NACOS
      environment: qa
      properties:
        serverAddress: nacos-qa.example.com:8848
```

> **没配置来源不会报错，只会看到空列表**——这是有意的：来源是宿主的事实，不是 starter 的假设。

---

## 第 2 步：实现一个 SPI（必做）

缺这个 Bean，**宿主启动就会失败**，报文会告诉你怎么办：

```
[Infrastructure] 缺少 SPI 实现 Bean：io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext
```

```java
@Component
public class HostInfrastructureSecurityContext implements InfrastructureSecurityContext {

    private final HostAuthService authService;   // 宿主既有鉴权设施

    public HostInfrastructureSecurityContext(HostAuthService authService) {
        this.authService = authService;
    }

    @Override
    public InfraUser currentUser() {
        HostUser u = authService.currentUserOrNull();
        return u == null ? null
            : new InfraUser(u.getId(), u.getDisplayName(), u.getPermissionCodes());
    }

    @Override
    public InfraUser authenticateToken(String token) {
        // ⚠ 这个方法会被「每条 WS 消息」调用，必须廉价：
        //   JWT 本地解析 + 缓存化黑名单；异常一律返回 null（拒绝），不要外抛。
        try {
            HostUser u = authService.authenticateTokenOrNull(token);
            return u == null ? null
                : new InfraUser(u.getId(), u.getDisplayName(), u.getPermissionCodes());
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
```

放行两个路径（starter 只注册 handler，不重复标 `@EnableWebSocket`）：

```java
http.authorizeHttpRequests(auth -> auth
    .requestMatchers("/infrastructure-console/**", "/ws/infrastructure").permitAll());
// 主配置类加 @EnableWebSocket
```

权限串要落进宿主角色（**13 个，一个都不能漏**——漏授不会报错，只是对应页面变成「无权限」死页；
完整清单见 `infrastructure-spring-boot-starter/README.md` 的权限串表）：

```
infra:connection:view          infra:connection:config          infra:connection:refresh
infra:connection:export-production
infra:resource-locator:view    infra:resource-locator:config    infra:resource-locator:refresh
infra:config:view              infra:config:write
infra:mcp:overview             infra:mcp:key:issue
infra:mcp:key:revoke           infra:mcp:key:manage-all
```

最容易漏的是后两个：漏 `infra:mcp:overview` → MCP 工具面只剩一行「需要权限」；
漏 `infra:config:view` → 服务配置中心同样打不开。

---

## 第 3 步：启动并冒烟

启动宿主，日志里**不应**出现 `InfrastructureSpiGuard` 异常。然后三个端点：

| 检查 | 期望 |
|---|---|
| `GET {ctx}/infrastructure-console/index.html` | 200（控制台能打开） |
| `GET {ctx}/api/infrastructure/connections` | 200（不是 404/403） |
| WS `{ctx}/ws/infrastructure?token=<有效 token>` | 101（握手成功） |

token 从宿主门户 localStorage 读取（默认 key `infra-console-auth`，可通过
`window.__INFRA_AUTH_STORAGE_KEY__` 或 `<meta name="infra-auth-storage-key">` 覆盖；
zustand persist 格式 `{"state":{"token":"..."},"version":0}`）。

---

## 接下来你可能想做的三件事

### ① 接入一个新来源（不改核心代码）

写一个 `InfrastructureConnectionProvider` 加一个 `ResourceScanner`，再在 yml 里登记。
判据是：**能解析出连接坐标**就只写 Provider；**还能枚举资源**才加 Scanner。
见 [SPI-CONTRACT.md](./SPI-CONTRACT.md)。

### ② 调整匹配规则（声明式，不用改 Java）

```yaml
infrastructure:
  source-match-rules:
    nacos-qa:
      fields: [dataId, group]
      keywordMode: contains     # contains / glob / regex
      rules:
        - environment in [prd, uat, qa]
```

字段与算子写错会在**启动期**报错并列出可用值——宁可起不来，也不要静默不生效。

### ③ 打开 MCP 工具面

MCP 端点默认关闭。开启它，并**配一把固定的主密钥**：

```yaml
infrastructure:
  mcp:
    enabled: true
    path: /mcp
    # 明文回显用的 AES-256-GCM 派生源。留空 = 进程内随机生成并 WARN：
    # **重启后旧密文不可解**，面板「取回明文」会返回 409 MCP_KEY_SECRET_UNREADABLE，
    # 只能轮换重签。生产必须配固定值（从环境变量/密管注入）。
    key-encryption-key: ${INFRA_MCP_KEY_ENCRYPTION_KEY}
    audit-retention-days: 30      # 调用留档保留天数，最小 7（低于 7 会被夹到 7）
```

> 认证只认 SHA-256，**配错主密钥不会让人进不来，只会让明文取不回**——所以这条容易漏。

**取得 key 的两条路**：

| 方式 | 适用 | 说明 |
|---|---|---|
| 面板签发（推荐） | 生产 | 「MCP 接入 → 04 密钥」签发：明文**只在签发/轮换时出现一次**，库里只存 SHA-256 哈希；可撤销、带日/月配额、每次调用留档 |
| yml 静态 key | 本地 / 联调 | `infrastructure.mcp.keys[]` 写 `name` / `token` / `permissions`：明文在配置文件里、不进 key 表，**不能在面板上撤销或改配额**；面板的密钥清单里会以只读身份出现（只有名字/权限串/能否写，**不回显 token**） |
```yaml
infrastructure:
  mcp:
    keys:
      - name: readonly-agent
        token: ${MCP_TOKEN}
        allow-write: false      # 只读
        permissions: [infra:connection:view, infra:resource-locator:view]
```

**面板签发/撤销要先把三枚权限授进宿主角色**：`infra:mcp:key:issue`（签发/轮换）、
`infra:mcp:key:revoke`（撤销，刻意与签发分开——能发不能撤，事故时无人止血）、
`infra:mcp:key:manage-all`（跨用户可见/代签）。漏授不会报错，只是按钮不渲染。

**客户端接入**：面板「03 客户端接入」按 Agent 给出官方配置片段（Cursor / Claude 等），
复制后重启客户端即可；「体检」里那一项「真实调用验证」恒为警告——面板刻意不持有明文 key，
无法替你发一次真实请求，报成通过就是给了「已验证」的错觉。

> **生产写通过 MCP 永远不可用**，这不是配置项。
> 护栏按 fail-closed 白名单判定环境：`dev/qa/uat` 之外一律按生产拦下，
> 任何写动作在生产环境都会被拒绝，且拒绝理由会说明是生产原因。

---

## 常见问题

| 现象 | 原因 | 处置 |
|---|---|---|
| 启动报「缺少 SPI 实现 Bean」 | 没实现 `InfrastructureSecurityContext` | 见第 2 步；或显式 `infrastructure.enabled=false` 先跑通 |
| 端点全 404 且不报错 | `infrastructure.enabled` 被显式置 `false`，或路径拼错（漏了 context-path） | 移除显式 `false`；核对地址 |
| 端点 200 但返回「功能未启用」 | 白名单 fail-closed（regions/instances 为空） | 按 README 配置白名单，这是设计不是故障 |
| 审计表没有记录 | 宿主未实现 `InfrastructureAuditLogger`（默认 no-op） | 生产宿主**应当**实现，启动期有 WARN 提示 |
| 表不存在 | `infrastructure.flyway.enabled=false` 或宿主缺 `flyway-core` | 打开开关 / 补依赖 |
| 导出确认 token 偶发失效 | 多实例部署用了默认进程内 `InfrastructureCache` | 实现共享存储（Redis）版本 |
