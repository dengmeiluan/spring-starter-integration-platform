# AGENTS.md — infrastructure-spring-boot-starter AI 接入指南

> 本文面向 AI coding 助手：当用户要求「为某个 Spring Boot 宿主接入基础设施连接中心 /
> 资源目录」「实现 InfrastructureSecurityContext」「接入 infrastructure starter」时，
> 按本文流程执行。人读概览、配置项全表与端点清单见 [README.md](./README.md)；
> 产品化规约已并入仓根 [CONTRIBUTING.md](../CONTRIBUTING.md) 的「产品化纪律」一节。
> 接入基线：Java 21 / Spring Boot 3.4.13 / Spring Security 6。

## ⚠ 开工前必须知道的三件事

**① 缺 `InfrastructureSecurityContext` Bean，宿主启动即失败** —— starter 的
`InfrastructureSpiGuard`（SmartInitializingSingleton）在所有单例就绪后检查该 SPI，
缺失直接抛：

```
java.lang.IllegalStateException: [Infrastructure] 缺少 SPI 实现 Bean：
io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext。
请宿主提供实现（见 README「宿主接入」），或置 infrastructure.enabled=false。
```

报文即修法，只有两条路：**提供实现 Bean**，或**显式置 `infrastructure.enabled=false`**
（整个 starter 不装配：无端点、无迁移、无守卫）。只引依赖什么都不做**必然启动失败，
那不是 bug**，是防「端点上线但鉴权悬空」的 fail-fast 设计。

**② console 前端产物不入库，构建前必须有产物** —— 仓根 `.gitignore` 忽略
`*/src/main/resources/static/infrastructure-console/`。两条路任选：

- 手动：`cd infrastructure-spring-boot-starter/console && npm run build`（产物直出
  `../src/main/resources/static/infrastructure-console/`），再 `mvn clean package
  "-Dconsole.build.skip=true"`（PowerShell 5.1 必须给 `-D` 加引号）；
- 代跑：直接 `mvn clean package`——exec-maven-plugin 在 `generate-resources` 阶段
  自动跑 `npm run build`（默认 `console.build.skip=false`）。

两条路最后都由 maven-antrun-plugin 在 `process-resources` 阶段校验
`static/infrastructure-console/index.html` 存在，**缺产物直接构建失败**
（防打出无 console 的空 jar）。`skip=true` 且未预构建 = 构建失败，这是有意行为。

**③ 2.0.0 起：检索底座强制 PolarDB pg_search（BM25），接入前先确认三件事** ——

- **扩展前置**：宿主的 infra PG 库必须先由 DBA 执行 `CREATE EXTENSION pg_search;`。
  starter 启动期探针（`InfrastructurePgSearchGuard`）查
  `pg_extension` 表，扩展缺失即 `IllegalStateException` 启动失败，报文即修法
  （`infrastructure.flyway.enabled=false` 或 auto-ddl 关闭时探针跳过）。升级前没装扩展，
  升级后第一次启动就会 fail——这是有意设计，不是 bug。
  Flyway V31 会为配置内容索引尝试创建 `pg_trgm`；部署账号无扩展创建权限时，需 DBA 执行
  `CREATE EXTENSION pg_trgm;` 后重跑迁移。
- **迁移自动**：表结构由 Flyway `infra-schema-pg/V5__search_doc_projection.sql`
  （建连接/资源双检索投影表 + BM25/B-tree 索引 + 存量幂等回填）与
  `V6__drop_dead_logical_group_search_index.sql`（清理退役索引）自动完成，
  无需人工导数据。1.0.17 起 `infrastructure.flyway.locations` 默认已是
  `classpath:infra-schema-pg`（PG 方言），旧 `infra-schema/`（MySQL 方言）废弃保留、
  不再被默认执行；宿主若曾显式覆盖 locations 指到旧目录，升级时需改回默认。
- **连接 list API 新契约**：`records` = 当前页（非全量），`total` = 筛选命中总数，
  `facets` = 五维 GROUP BY 计数；regions/instances/namespaces/groups/
  accessModes/exportFormats 六维不下推（投影表无对应列），任一非空时 `warnings`
  显式声明。宿主若有全量拉取后自行分页的旧客户端，必须改为逐页拉取。
  另：`infrastructure.resource-catalog.memory-search-enabled` 开关已移除，
  投影维护链无条件装配，升级后请从 yml 删除该键。

完整破坏性变更清单见 [README.md](./README.md) 文首「2.0.0 破坏性变更」。

## 你的任务是什么

为宿主 Spring Boot 应用接入基础设施连接中心 + 资源目录。产出物固定为三件：

1. **一个 `InfrastructureSecurityContext` 实现类**（`@Component`，必须，见文首①）
2. **宿主 Security 放行** `/infrastructure-console/**` 与 `/ws/infrastructure` +
   主配置标 `@EnableWebSocket`（starter 只注册 handler，不重复标注）
3. **yml 配置**：`infrastructure.enabled: true` + 白名单 / 来源登记（键全表见 README）

可选增强（有默认实现，不实现不阻塞启动）：`InfrastructureAuditLogger`、
`InfrastructureAuditEnrichment`、`InfrastructureCache`——但审计走默认 no-op 是
SAFE-12 合规风险，生产宿主**应当**实现 `InfrastructureAuditLogger`（见 README「SPI 语义」）。

**核心编排件零改动**——不要修改 starter 内部任何类；定制一律走 SPI。

## 前置侦察（写代码前必须先做）

| # | 要查明的事实 | 怎么查 | 决定什么 |
|---|---|---|---|
| 1 | 宿主主 `DataSource` 是否 `@Primary`（或多数据源下哪个是主） | grep 宿主 `@Primary` / `DataSource` 配置类 | starter 的 `infrastructureSqlSessionFactory` 注入宿主主 DataSource；多数据源无主会导致注入歧义启动失败 |
| 2 | 宿主权限串体系（角色-权限串怎么落到用户） | 读宿主 SecurityConfig / 权限服务 | README 列的 **13 个**权限串（`infra:connection:view/config/refresh`、`infra:resource-locator:view/config/refresh`、`infra:config:view`、`infra:config:write`、`infra:mcp:overview`、`infra:mcp:key:issue` / `infra:mcp:key:revoke` / `infra:mcp:key:manage-all`）必须全部纳入角色授权。**漏授不报错，只会让对应页面变成「无权限」死页**（实测漏 `infra:mcp:overview` 时 MCP 工具面只剩一行红字） |
| 3 | 宿主 token 校验设施（JWT 本地解析？会话表？黑名单？） | 读宿主登录/鉴权链路 | `authenticateToken` 的实现方式；它被**每条 WS 消息**调用，必须廉价（本地解析 + 缓存化黑名单），禁止每条消息全库往返 |
| 4 | 宿主审计落库设施（审计表 / 审计服务） | grep 宿主审计切面 / 审计表 | `InfrastructureAuditLogger` 实现往哪写；没有审计设施则先接受 no-op + WARN，并在任务报告里声明合规缺口 |
| 5 | 宿主部署形态：单实例还是多实例 | 问用户 / 看部署描述 | 多实例**必须**实现 `InfrastructureCache` 接共享存储（如 Redis）；默认进程内实现会让导出确认 token 跨实例不可验 |
| 6 | 宿主是否已有 flyway 及 locations | 查宿主 yml `spring.flyway.*` | starter 迁移走独立 history 表 + `classpath:infra-schema-pg`（默认 PG 目录），与宿主共存；**不要**把 starter 的 locations 并进宿主 `db/migration`（递归扫描撞 history） |
| 7 | 宿主门户会话存储 key 与 token 格式（console 默认读 localStorage `infra-console-auth`，支持 `window.__INFRA_AUTH_STORAGE_KEY__` / `<meta name="infra-auth-storage-key">` 覆盖，zustand persist JSON：`{"state":{"token":"..."},"version":0}`） | 读宿主门户登录链路 / localStorage 写入点；console 侧锚点 `console/src/store/auth.ts` | console 能否复用门户会话：同源同 key 或配置覆盖即可零改造复用；缺了则 console 数据接口全 401、WS 握手即断（README 第 4 步） |

## SPI 实现模板（通用示例，类名自定）

```java
@Component
public class HostInfrastructureSecurityContext implements InfrastructureSecurityContext {

    private final HostAuthService authService;   // 宿主既有鉴权设施

    public HostInfrastructureSecurityContext(HostAuthService authService) {
        this.authService = authService;
    }

    @Override
    public InfraUser currentUser() {
        // HTTP 链路：从宿主安全上下文取当前用户；未登录返回 null。
        // permissions 必须携带宿主权限串全集（starter 按 13 个 infra:* 权限串判定：4 连接 + 3 资源 + 2 配置 + 4 MCP）。
        HostUser u = authService.currentUserOrNull();
        return u == null ? null : new InfraUser(u.getId(), u.getDisplayName(), u.getPermissionCodes());
    }

    @Override
    public InfraUser authenticateToken(String token) {
        // WS 链路：握手一次 + 每条业务消息一次。实现必须廉价：
        // JWT 本地解析 + 缓存化黑名单/在线会话查询；任何异常都返回 null（= 拒绝），不外抛。
        try {
            HostUser u = authService.authenticateTokenOrNull(token);
            return u == null ? null : new InfraUser(u.getId(), u.getDisplayName(), u.getPermissionCodes());
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
```

审计落库（生产宿主应实现）：

```java
@Component
public class HostInfrastructureAuditLogger implements InfrastructureAuditLogger {

    @Override
    public void audit(InfraAuditEvent event) {
        // 落宿主审计表。event.getUsername() 是展示名；event.getResource() 已是
        // SAFE-12 摘要（无秘钥/URL/换行），可直接入库。
        // method ∈ HTTP 方法 / "WS" / "INTERNAL"；url ∈ 请求路径 / "/ws/infrastructure#<ACTION>"。
    }
}
```

多实例宿主的共享缓存：

```java
@Component
public class HostInfrastructureCache implements InfrastructureCache {

    @Override
    public void set(String key, String value, long ttlSeconds) { /* RedisTemplate SETEX */ }

    @Override
    public String getAndDelete(String key) { /* GET + DEL（保持读即删语义） */ }
}
```

## 自检与验证（写完必做，5 步）

1. **starter 构建绿**：`cd infrastructure-spring-boot-starter; mvn clean test`
   （改了 starter 代码时）；console 契约测试 `cd console; npm test`
   （Node ≥ 22.6）。
2. **核字节：打出的 jar 无 `BOOT-INF/`**：
   `jar tf target/infrastructure-spring-boot-starter-<version>.jar | findstr BOOT-INF`
   必须 0 命中（pom 已 `repackage skip=true`；出现 BOOT-INF 说明有人打开了 repackage，
   宿主会解析不到类）。
3. **类与资源在 jar**：`jar tf` 至少命中
   `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`、
   `io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.class`、
   `mapper/infrastructure/`、`infra-schema/`、`infra-schema-pg/`（2.0.0：V5/V6 迁移与
   `infra-rebuild/infra_search_rebuild.sql` 重建脚本）、检索核心类
   （`SearchQueryRouter` / `InfraSearchDocMaintainer` / `InfrastructurePgSearchGuard` /
   `InfrastructureResourceSearchDoc` / `InfrastructureConnectionSearchDoc`）、
   `static/infrastructure-console/index.html`。
4. **宿主启动冒烟**：启动宿主，日志**无** `InfrastructureSpiGuard` 异常、无
   「缺少 SPI 实现 Bean」；然后三端点冒烟（带宿主登录态）：
   `GET {ctx}/api/infrastructure/connections`（200 而非 404/403）、
   `GET {ctx}/infrastructure-console/index.html`（200）、WS 握手
   `{ctx}/ws/infrastructure?token=<有效token>`（101 而非 403）。
   token 获取：从宿主门户 localStorage 复制（key 与格式见前置侦察 #7）。
5. **声称"验证通过"之前，先读 [docs/VERIFICATION-GAPS.md](../docs/VERIFICATION-GAPS.md)**。
   那个文件列着**本仓没有验证过**的东西（需要真实凭据的整链交互、headless 探不到的
   浮层位置、只能人工看的观感……）。守卫再多也不等于都验过；把没验的当成验过的去汇报，
   比不汇报更糟。改到清单里涉及的区域时，**先说清你在验哪一半**——例如
   「按钮触发了下载、内容是合法 JSON，只是没看到文件落盘」，而不是一句"下载验过了"。

向用户汇报：构建结果、jar 核对结论、宿主启动日志关键行、三端点冒烟状态。

## 常见错误（AI 高频踩坑）

| 症状 | 根因 | 修法 |
|---|---|---|
| 启动即 `IllegalStateException: [Infrastructure] 缺少 SPI 实现 Bean` | 没实现 `InfrastructureSecurityContext`，或实现类不在宿主扫描包下 | 见文首①，两条路二选一 |
| **端点 / console / WS 全部 404，且不报错** | `infrastructure.enabled` 被**显式**置 `false`（自动配置闸门 `matchIfMissing=true`，未显式配置时端点照常装配），或宿主 Security 未放行 / 路径拼错 | 移除显式 `false`（或置 `true`）；放行 `/infrastructure-console/**` 与 `/ws/infrastructure`；核对地址含 context-path |
| 端点 200 但业务调用返「基础设施连接功能未启用」 | 同键双绑：自动配置闸门开了但业务侧白名单 fail-closed（`regions`/`instances` 空） | 按 README 配置白名单；这是 fail-closed 设计不是故障 |
| 审计表无记录 | 宿主未实现 `InfrastructureAuditLogger`，走了 no-op 默认 | 实现 SPI；启动期 WARN 已提示 |
| 启动后表不存在 / 查询报表缺失 | `infrastructure.flyway.enabled=false` 被关，或宿主缺 `flyway-core`（降级 WARN「schema 迁移未执行」） | 开开关 / 补依赖；见 README 配置表 |
| `mvn package` 失败「缺少 console 前端构建产物」 | console 产物未构建且 `console.build.skip=true` | 见文首② |
| console 页面 404 但 jar 里有产物 | 宿主 Security 拦了静态路径，或 context-path 下地址拼错 | 放行 `/infrastructure-console/**`；地址是 `{ctx}/infrastructure-console/index.html#/...` |
| WS 握手即断（POLICY_VIOLATION） | token 无效，或 `authenticateToken` 实现抛异常 | 实现必须 catch 返回 null；查宿主 token 校验链路 |
| 导出确认 token 偶发「无效/过期」 | 多实例部署用了默认进程内 `InfrastructureCache` | 实现共享存储缓存（见模板） |

## 构建命令约定

```powershell
cd infrastructure-spring-boot-starter
mvn clean test                                     # 后端测试（Java 21 / Spring Boot 3.4.13）
mvn clean package                                  # 完整构建（exec 代跑 console build + antrun 校验）
mvn clean package "-Dconsole.build.skip=true"      # 产物已预构建时免双重构建（PS5.1 加引号）
cd console; npm test            # console 契约测试（Node ≥ 22.6）
mvn clean deploy                                   # 发布到 pom 配置的 Maven 仓库（默认 GitHub Packages）
```

仓根**不能**跑 `mvn`（无聚合 pom，有意设计）；改动只影响本 starter 目录。
