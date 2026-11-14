# Infrastructure Starter 迁移实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 quotehub 基础设施模块（257 后端文件 + 91 测试文件 + 6 XML + 前端 24 源文件 + 契约测试）整体迁出为通用 starter `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:1.0.0.RELEASE`，quotehub 切换为纯宿主（SPI adapter + iframe 壳）并删除全部原代码。

**Architecture:** 完整 console 模式——starter 拥有 SPI（3 接口+1 抽取器）+ 自有 HTTP/WS 端点 + 内嵌 React console（vite 构建产物入 jar）；quotehub 反向耦合 4 处先解耦，再以 `infrastructure.enabled` 开关实现「引入（关）→ 切换（开）+删除」两阶段安全迁移。

**Tech Stack:** Java 8 / Spring Boot（parent dm-boot-parent:1.0.5）/ MyBatis / Flyway（编程式）/ React 19 + AntD 6 + vite / junit 4.13.2 + spring-boot-test + h2 / node:test 契约测试。

**依据:** spec `docs/superpowers/specs/2026-08-08-infrastructure-starter-migration-design.md`（平台仓，d71238e）。本计划对 spec 做三处细化（不冲突）：
1. `InfrastructureCache` SPI 收窄为 2 方法（`set(key,value,ttlSeconds)` + `getAndDelete(key)`）——侦察确认宿主 Redis 在 infra 域仅导出确认 token 一处用途。
2. 「先引入后删除」落地为 `infrastructure.enabled` 开关两阶段：先引依赖+开关关（编译共存，无端点冲突），再开关开+删旧码。
3. 审计保真方案：宿主 `AuditLogAspect` 继续 AOP 拦截 starter controller（`MODULE_MAP` 的 `/api/infrastructure` 条目**保留**），errorCode 提取改为 SPI 钩子 `InfraErrorCodeExtractor`；starter 自带 `@RestControllerAdvice` 保持异常响应体形状不变。

**双仓操作约定（每个 commit 步骤必读）:**
- 源码仓（读+写）：`C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF`（下称 **worktree**），分支 `codex/infrastructure-ux-deepening`。
- 平台仓（写需提升权限）：`D:\idea_project\spring-starter-integration-platform`（下称 **平台仓**）。沙箱禁止直写，统一走「worktree `release-work/` 暂存 → `Copy-Item`（required_permissions=all）→ `git -C <平台仓> add <精确路径>` 提交」。**禁止 `git add -A`**（平台仓有 es-rebuild 无关工作区改动）。
- PowerShell 5.1：无 `&&`，用 `;`；命令 ≤500 字符。
- 后端测试（worktree）：`cd backend; mvn -o test`。前端测试（worktree）：`cd frontend; node --test tests/*.test.ts`。
- 平台仓 starter 构建：`cd <平台仓>\infrastructure-spring-boot-starter; mvn -o clean test`。

---

## 文件结构总览

**平台仓新建** `infrastructure-spring-boot-starter/`：

```
infrastructure-spring-boot-starter/
├── pom.xml                          # Task 1 手写（_template 骨架 + es-rebuild console 双插件段）
├── README.md  AGENTS.md             # Task 5 手写
├── console/                         # Task 4：vite + React（quotehub 前端迁入改造）
│   ├── package.json  vite.config.ts  tsconfig.json  index.html
│   ├── src/{main.tsx,ConsoleApp.tsx,shell.css,api/,socket/,pages/,theme.css}
│   └── tests/                       # node:test 契约测试随迁
├── src/main/java/io/github/dengmeiluan/infra/
│   ├── spi/                         # Task 2 手写：5 接口 + 2 默认实现
│   ├── common/                      # Task 2：Result/PageResult/BizException（照抄 quotehub 形状）
│   ├── config/                      # Task 2 手写 AutoConfiguration + Task 3 迁入 9 配置类
│   ├── core/                        # Task 3 迁入（service/infrastructure 根层 78 + 2 接口）
│   ├── catalog/ link/ model/ parser/ provider/ registry/ scanner/ security/   # Task 3 迁入
│   ├── dto/ vo/ entity/ mapper/     # Task 3 迁入
│   └── web/                         # Task 3 迁入 3 controller + ws/ + InfrastructureExceptionHandler
├── src/main/resources/
│   ├── META-INF/spring.factories    # Task 1
│   ├── mapper/infrastructure/*.xml  # Task 3（6 个）
│   └── db/migration/infrastructure/ # Task 2（初始空目录 + .gitkeep）
└── docs/{PRODUCTIZATION.md,BACKLOG.md}  # Task 5 手写
```

**quotehub（worktree）修改**：
- 新增 `backend/.../adapter/QuoteHubInfrastructure{SecurityContext,AuditLogger,Cache}.java`（Task 7）
- 新增 `frontend/src/pages/infrastructure/InfrastructureConsoleFrame.tsx`（Task 8；目录删除前的最后残留壳，放在 componentMap 旁更合适——实际放 `frontend/src/components/` 下，Task 8 定）
- 修改 `backend/pom.xml`（Task 7 引依赖）、`SecurityConfig`（Task 8 放行）、`AuditContext`/`GlobalExceptionHandler`/`AuditLogAspect`（Task 7 解耦）、`UserEventWebSocketHandler`/`UserEventType`（Task 8 去分发）、`application*.yml`（Task 8 键改名）、`frontend/src/router/index.tsx`（Task 8 改指壳）
- 删除 257 + 91 + 6 XML + 前端 24 + 契约测试若干（Task 8）

---

## Task 0: 基线快照与前置核实（worktree，只读）

**Files:**
- Create: `release-work/migration-baseline.md`（worktree 内，不入 git）

- [ ] **Step 1: 后端 infra 测试基线数**

Run: `cd backend; mvn -o test -Dtest="Infrastructure*,Infra*,*Infrastructure*" -DfailIfNoTests=false 2>&1 | Select-String "Tests run"` 的汇总行，记录数字到 baseline 文件（形如 `BACKEND_INFRA_TESTS = <N>`）。同时记录全量基线 `BACKEND_ALL = 2315`（已知锚点，若实测漂移以实测为准）。

- [ ] **Step 2: 前端 infra 契约测试完整清单（侦察已发现遗漏风险）**

Run: `cd frontend; Get-ChildItem tests\*.test.ts | Select-String -List "infrastructure|connectionProgress|resourceLocator|connectionsView|connectionCapabilities|searchFocus|LocatorHero|ConnectionHealthBand" | ForEach-Object Path`
逐一确认每个命中文件 import 了 `src/pages/infrastructure/*` 或 `src/api/infrastructure*`（未被 import 的不算），产出完整迁入清单写入 baseline 文件（形如 `FRONTEND_INFRA_TESTS = [文件列表]`）。已知至少含：`infrastructureApiContract.test.ts`、`infrastructureQuery.test.ts`、`connectionProgress.test.ts`、`resourceLocatorPageContract.test.ts`。记录这些文件合计测试数（`node --test` 逐个跑取 pass 数）为 `FRONTEND_INFRA_TEST_COUNT`。

- [ ] **Step 3: 撞名与 parent 核实**

Run: `Test-Path 'D:\mvn_repository\io\github\dengmeiluan\infra'` → 期望 False（撞名则上报用户改名）。
确认 `es-rebuild-spring-boot-starter/pom.xml` parent = `dm-boot-parent:1.0.5`（侦察已实测，复核即可）。

- [ ] **Step 4: worktree git 干净度**

Run: `git -C <worktree> status --porcelain` → 除 `release-work/` 外应为空；有未提交改动先上报用户。

- [ ] **Step 5: 提交 baseline（不入库，仅留存 worktree）**

无需 commit（release-work 不入 git）。

---

## Task 1: starter 骨架（平台仓）

**Files:**
- Create: `平台仓\infrastructure-spring-boot-starter\pom.xml`
- Create: `平台仓\infrastructure-spring-boot-starter\src\main\java\io\github\dengmeiluan\infra\config\InfrastructureAutoConfiguration.java`（占位，Task 2 充实）
- Create: `平台仓\infrastructure-spring-boot-starter\src\main\resources\META-INF\spring.factories`

- [ ] **Step 1: 拷 _template 改名**

PowerShell（required_permissions=all）：
`Copy-Item -Recurse '平台仓\_template' '平台仓\infrastructure-spring-boot-starter'`，删除其 `src/main/java/io/github/dengmeiluan/example` 下占位类与 `src/test` 占位（若有），清空 README.md 待 Task 5 重写。

- [ ] **Step 2: pom.xml 定型（完整内容如下）**

关键段（在 _template pom 基础上改）：
- 坐标：`<groupId>io.github.dengmeiluan.infra</groupId>` `<artifactId>infrastructure-spring-boot-starter</artifactId>` `<version>1.0.0.RELEASE</version>`，name/description 写「基础设施连接中心与资源目录 starter（console 内嵌）」。
- properties 增补：`<console.build.skip>false</console.build.skip>`、`<mybatis.version>2.3.2</mybatis.version>`（与 quotehub 一致）。
- dependencies（scope 决策依据 CONTRIBUTING 约定 6）：
  - `org.springframework.boot:spring-boot-starter`（compile）
  - `org.springframework.boot:spring-boot-starter-web`（compile，自带 controller）
  - `org.springframework.boot:spring-boot-starter-websocket`（**provided**，宿主必带）
  - `org.mybatis.spring.boot:mybatis-spring-boot-starter:${mybatis.version}`（**provided**，宿主必带）
  - `org.flywaydb:flyway-core`（**provided**；宿主主仓已带 8.5.x。worktree 分支暂缺 → Task 2 SchemaMigrator 用 `@ConditionalOnClass` 降级 WARN，不阻断启动。不得改 compile：避免 starter 自带旧版 flyway 激活宿主 Boot 自动配置后与编程式迁移打架）
  - `com.mysql:mysql-connector-j:8.0.33`（**provided**，与宿主坐标/版本精确对齐）
  - `org.apache.kafka:kafka-clients:3.1.2`（**provided**；宿主已带，Boot 2.7.18 BOM 实际仲裁 3.1.2——dependency:list 实证）
  - `org.springframework.boot:spring-boot-configuration-processor`（optional true）
  - test：`junit:junit:4.13.2`（唯一写 version）、`spring-boot-starter-test` 不写 version、`com.h2database:h2` 不写 version
- 保留 _template 既有：parent 段、UTF-8、repositories/distributionManagement（thirdparty 双仓覆盖）、`spring-boot-maven-plugin` `<skip>true</skip>`。
- 照抄 es-rebuild pom 的 console 双插件段并改路径名：`exec-maven-plugin:3.1.0` execution `console-vite-build`（phase=generate-resources，executable=`npm.cmd`，workingDirectory=`${project.basedir}/console`，args=`run build`，`<skip>${console.build.skip}</skip>`）+ `maven-antrun-plugin:1.8` execution `require-console-assets`（phase=process-resources，available 检查 `${project.basedir}/src/main/resources/static/infrastructure-console/index.html`，fail 文案改为「缺少 console 前端构建产物（static/infrastructure-console/index.html）！产物不入库，请先 cd console && npm run build」）。
  - Task 1 阶段 console/ 尚为空：在 `src/main/resources/static/infrastructure-console/` 放占位 `index.html`（内容 `<!-- placeholder, Task 4 替换 -->`），使 antrun 可过；console.build.skip 注释说明。

- [ ] **Step 3: spring.factories**

```
org.springframework.boot.autoconfigure.EnableAutoConfiguration=\
io.github.dengmeiluan.infra.config.InfrastructureAutoConfiguration
```

- [ ] **Step 4: 占位 AutoConfiguration**

```java
package io.github.dengmeiluan.infra.config;

import org.springframework.context.annotation.Configuration;

@Configuration
public class InfrastructureAutoConfiguration {
    // Task 2 充实：SPI 默认实现、MyBatis、Flyway、Web、WS 注册
}
```

- [ ] **Step 5: 构建验证 + 提交**

Run: `cd 平台仓\infrastructure-spring-boot-starter; mvn -o clean package`（失败去 `-o` 重跑拉 parent）
Expected: BUILD SUCCESS。
核字节：`unzip -l target\infrastructure-spring-boot-starter-1.0.0.RELEASE.jar | Select-String "BOOT-INF/" | Measure-Object | % Count` → **0**。
Commit（平台仓，精确 add）：
`git -C 平台仓 add infrastructure-spring-boot-starter/pom.xml infrastructure-spring-boot-starter/src infrastructure-spring-boot-starter/README.md; git -C 平台仓 commit -m "feat(infrastructure): starter 骨架（_template 改造 + console 双插件段）"`

---

## Task 2: SPI + common + 自动配置（平台仓，手写新代码，TDD）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/spi/{InfraUser,InfrastructureSecurityContext,InfrastructureAuditLogger,InfrastructureCache,InfraErrorCodeExtractor,NoOpInfrastructureAuditLogger,InMemoryInfrastructureCache}.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/common/{Result,PageResult,BizException}.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/config/{InfrastructureProperties,InfrastructureMyBatisConfig,InfrastructureSchemaMigrator,InfrastructureSpiGuard}.java`
- Modify: `InfrastructureAutoConfiguration.java`（充实）
- Test: `src/test/java/io/github/dengmeiluan/infra/config/*Test.java`

- [ ] **Step 1: 先写失败测试**

`InfrastructureSpiGuardTest`：无 `InfrastructureSecurityContext` Bean 启动 → 期望 `IllegalStateException` 且 message 含「InfrastructureSecurityContext」；提供 Bean 则正常。
`InfrastructureSchemaMigratorTest`（H2）：migrate 后 `INFORMATION_SCHEMA.TABLES` 存在 `INFRASTRUCTURE_SCHEMA_HISTORY`（H2 大写）；`infrastructure.flyway.enabled=false` 时不建表。
`InfrastructureMyBatisConfigTest`（H2）：上下文存在 `infrastructureSqlSessionFactory`。
`InMemoryInfrastructureCacheTest`：set/getAndDelete 语义 + TTL 过期返回 null + 二次取为 null。
`ResultShapeTest`：`Result`/`PageResult`/`BizException` 的 getter 与静态工厂签名和 quotehub `common` 源码逐字段一致。

- [ ] **Step 2: 跑测试确认编译失败（类不存在）** → 进入 Step 3。

- [ ] **Step 3: SPI 完整代码**

```java
package io.github.dengmeiluan.infra.spi;

import java.util.Set;

/** 宿主当前用户的最小投影。permissions 为宿主权限串全集（如 infra:connection:view）。 */
public class InfraUser {
    private final Long id;
    private final String username;
    private final Set<String> permissions;

    public InfraUser(Long id, String username, Set<String> permissions) {
        this.id = id;
        this.username = username;
        this.permissions = permissions;
    }
    public Long getId() { return id; }
    public String getUsername() { return username; }
    public Set<String> getPermissions() { return permissions; }
    public boolean hasPermission(String perm) {
        return permissions != null && permissions.contains(perm);
    }
}
```

```java
package io.github.dengmeiluan.infra.spi;

/** 宿主安全设施适配点。宿主必须提供实现，否则启动失败（InfrastructureSpiGuard）。 */
public interface InfrastructureSecurityContext {
    /** HTTP 链路：从宿主安全上下文取当前用户；未登录返回 null。 */
    InfraUser currentUser();
    /** WS 握手链路：校验 token 合法性（含黑名单/在线会话），有效返回用户，无效返回 null。 */
    InfraUser authenticateToken(String token);
}
```

```java
package io.github.dengmeiluan.infra.spi;

/** 审计落库适配点。starter 内 HTTP/WS 写操作显式调用；成功失败都记录。 */
public interface InfrastructureAuditLogger {
    /** @param method HTTP 方法或 "WS"；@param url 请求路径或 "/ws/infrastructure#<ACTION>" */
    void audit(String module, String action, Long userId, String username,
               String method, String url, boolean success, String errorMsg);
}
```

```java
package io.github.dengmeiluan.infra.spi;

/** 短时 KV 缓存适配点（当前唯一用途：导出确认 token，TTL 60s，读即删）。 */
public interface InfrastructureCache {
    void set(String key, String value, long ttlSeconds);
    /** 读即删；不存在或已过期返回 null。 */
    String getAndDelete(String key);
}
```

```java
package io.github.dengmeiluan.infra.spi;

/** 宿主审计切面记录 errorCode 的提取钩子；starter 自动注册默认实现（识别自身异常体系）。 */
public interface InfraErrorCodeExtractor {
    /** 能识别返回错误码字符串（如 SCOPE_FORBIDDEN），否则 null。 */
    String extractErrorCode(Throwable t);
}
```

默认实现要点：`NoOpInfrastructureAuditLogger` 空方法体；`InMemoryInfrastructureCache` 用 `ConcurrentHashMap<String, Entry>`（Entry = expireAtMillis + value），读取时惰性判过期（过期即 remove 返回 null），`getAndDelete` 原子 remove 后判过期。

- [ ] **Step 4: common 三件套**

从 worktree `backend/src/main/java/com/quotehub/admin/common/{Result,PageResult,BizException}.java` **逐字复制**，仅改 package 与 import。字段名/静态工厂签名零改动（HTTP JSON 契约不变）。

- [ ] **Step 5: Properties + 自动配置**

```java
package io.github.dengmeiluan.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "infrastructure")
public class InfrastructureProperties {
    /** 总开关。宿主引入 starter 但未完成切换时置 false，端点/WS/迁移全部不注册。 */
    private boolean enabled = true;
    private final Flyway flyway = new Flyway();

    public static class Flyway {
        private boolean enabled = true;
        private String locations = "classpath:infra-schema";   // 不得落在 classpath:db/migration 下：宿主 flyway locations 递归扫描子目录会撞 history
        private String table = "infrastructure_schema_history";
        private String baselineVersion = "1";
        private boolean baselineOnMigrate = true;
        // getters/setters 全量补齐
    }
    // enabled 的 getter/setter + flyway getter
}
```

`InfrastructureAutoConfiguration` 充实为：

```java
@Configuration
@ConditionalOnProperty(prefix = "infrastructure", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(InfrastructureProperties.class)
@ComponentScan("io.github.dengmeiluan.infra")
@Import({InfrastructureMyBatisConfig.class, InfrastructureSpiGuard.class})
public class InfrastructureAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureAuditLogger infrastructureAuditLogger() {
        return new NoOpInfrastructureAuditLogger();
    }

    @Bean
    @ConditionalOnMissingBean
    public InfrastructureCache infrastructureCache() {
        return new InMemoryInfrastructureCache();
    }

    @Bean
    public InfrastructureSchemaMigrator infrastructureSchemaMigrator(
            InfrastructureProperties props, DataSource dataSource) {
        return new InfrastructureSchemaMigrator(props, dataSource);
    }
}
```

实现要点（逐条落实）：
- `InfrastructureSchemaMigrator implements SmartInitializingSingleton`：`afterSingletonsInstantiated()` 中 `if (!props.getFlyway().isEnabled()) return;`；`ClassPathResource` 先判 locations 目录存在（不存在直接 return，兼容初始空目录）；用 `org.flywaydb.core.FluentConfiguration` **编程式**构建（dataSource/locations/table/baselineVersion/baselineOnMigrate/outOfOrder=true）后 `.load().migrate()`。**绝不把 `Flyway` 注册为 Bean**（否则宿主 Boot Flyway 自动配置 back off，宿主迁移全停——高危）。**类缺失降级**：SchemaMigrator 及其 Bean 定义收进独立 `@Configuration` 并标注 `@ConditionalOnClass(name = "org.flywaydb.core.Flyway")`（flyway 是 provided，宿主缺该类时不实例化、只打一行业务级 WARN「[Infrastructure] 宿主未提供 flyway-core，schema 迁移未执行；如需 starter 管理表结构请宿主声明 flyway-core」，不阻断启动）。
- `InfrastructureMyBatisConfig`：`SqlSessionFactoryBean`（Bean 名 `infrastructureSqlSessionFactory`）注入宿主 `DataSource`（依赖宿主 `@Primary` 语义，README 注明）；`setMapperLocations("classpath*:mapper/infrastructure/*.xml")`；`setTypeAliasesPackage("io.github.dengmeiluan.infra.entity")`；类级 `@MapperScan(basePackages = "io.github.dengmeiluan.infra.mapper", sqlSessionFactoryRef = "infrastructureSqlSessionFactory")`。
- `InfrastructureSpiGuard implements SmartInitializingSingleton`（`BeanFactoryAware`）：查 `InfrastructureSecurityContext`，缺失抛：
  `IllegalStateException("[Infrastructure] 缺少 SPI 实现 Bean：io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext。请宿主提供实现（见 README「宿主接入」），或置 infrastructure.enabled=false。")`

- [ ] **Step 6: 测试跑绿 + 提交**

Run: `cd 平台仓\infrastructure-spring-boot-starter; mvn -o clean test "-Dconsole.build.skip=true"` → BUILD SUCCESS，Step 1 测试全过。（**Task 4 完成前**，本仓一切 mvn 命令必须带 `"-Dconsole.build.skip=true"`，PS5.1 下引号不可省，否则 exec 插件在不存在的 console/ 上起进程必炸。）
`git -C 平台仓 add infrastructure-spring-boot-starter/src; git -C 平台仓 commit -m "feat(infrastructure): SPI 契约 + 自动配置（安全守卫/编程式 Flyway/独立 SqlSessionFactory）"`

---

## Task 3: 后端代码机械迁移（平台仓，最大任务；实现子代理须先读本节映射表）

**Files:** worktree 257 源文件 + 91 测试文件 + 6 XML → 平台仓（映射见 Step 1）

- [ ] **Step 1: 包映射表（机械改写唯一事实源，长前缀优先）**

| # | worktree 旧位置 | 平台仓新位置 |
|---|---|---|
| 1 | `com.quotehub.admin.service.infrastructure.catalog.*`（40） | `io.github.dengmeiluan.infra.catalog.*` |
| 2 | `...service.infrastructure.link.*`（3） | `io.github.dengmeiluan.infra.link.*` |
| 3 | `...service.infrastructure.model.*`（7） | `io.github.dengmeiluan.infra.model.*` |
| 4 | `...service.infrastructure.parser.*`（16） | `io.github.dengmeiluan.infra.parser.*` |
| 5 | `...service.infrastructure.provider.*`（13） | `io.github.dengmeiluan.infra.provider.*` |
| 6 | `...service.infrastructure.registry.*`（2） | `io.github.dengmeiluan.infra.registry.*` |
| 7 | `...service.infrastructure.scanner.*`（14） | `io.github.dengmeiluan.infra.scanner.*` |
| 8 | `...service.infrastructure.security.*`（8） | `io.github.dengmeiluan.infra.security.*` |
| 9 | `...service.infrastructure.*`（根层 78） | `io.github.dengmeiluan.infra.core.*` |
| 10 | `...service.InfrastructureConnectionService` / `...service.InfrastructureResourceLocatorService` | `io.github.dengmeiluan.infra.core.*` |
| 11 | `...controller.Infrastructure*`（3） | `io.github.dengmeiluan.infra.web.*` |
| 12 | `...websocket.InfrastructureConnectionWebSocketHandler` | `io.github.dengmeiluan.infra.web.ws.*`（Step 4 改造） |
| 13 | `...dto.Infrastructure*`（13） | `io.github.dengmeiluan.infra.dto.*` |
| 14 | `...vo.Infrastructure*`（31）+ `...vo.RedisKeyProbeRequestVO/ResultVO` | `io.github.dengmeiluan.infra.vo.*` |
| 15 | `...entity.Infrastructure*`（7）+ `...entity.InfraConnectionPermissionProof` | `io.github.dengmeiluan.infra.entity.*` |
| 16 | `...mapper.Infrastructure*`（6 接口） | `io.github.dengmeiluan.infra.mapper.*` |
| 17 | `...config.Infrastructure*`（5）+ `AliyunCatalogSourceRegistration`/`NacosCatalogSourceRegistration`/`SelfHostedRocketMqProperties`/`SelfHostedRocketMqClusterRegistration` | `io.github.dengmeiluan.infra.config.*` |
| 18 | `...common.InfrastructureRequestPath` | `io.github.dengmeiluan.infra.common.*` |
| 19 | `resources/mapper/Infrastructure*.xml`（6） | `resources/mapper/infrastructure/*.xml` |
| 20 | `src/test/java/**` 91 个测试文件 | 同 1-18 映射到 starter 测试树 |

XML 内 `namespace` 与 `resultType`/`parameterType` 全限定名按 15/16 同步改写。

- [ ] **Step 2: 搬迁 + import 改写（脚本化）**

流程（实现子代理执行；复制到平台仓需 required_permissions=all）：
1. 按映射表逐组 `Copy-Item` 到目标包目录。
2. 全部 `.java` 执行**有序**正则替换（长前缀在前，防子包被根规则截胡）：
   - 8 个子包规则：`com\.quotehub\.admin\.service\.infrastructure\.catalog` → `io.github.dengmeiluan.infra.catalog`（link/model/parser/provider/registry/scanner/security 同理，逐条执行）
   - `com\.quotehub\.admin\.service\.infrastructure` → `io.github.dengmeiluan.infra.core`
   - `com\.quotehub\.admin\.common\.(BizException|Result|PageResult)` → `io.github.dengmeiluan.infra.common.$1`
   - `com\.quotehub\.admin\.common\.InfrastructureRequestPath` → `io.github.dengmeiluan.infra.common.InfrastructureRequestPath`
   - `com\.quotehub\.admin\.(dto|vo|entity|mapper)\.Infrastructure` → `io.github.dengmeiluan.infra.$1.Infrastructure`
   - `com\.quotehub\.admin\.vo\.RedisKeyProbe` → `io.github.dengmeiluan.infra.vo.RedisKeyProbe`
   - `com\.quotehub\.admin\.entity\.InfraConnectionPermissionProof` → `io.github.dengmeiluan.infra.entity.InfraConnectionPermissionProof`
   - `com\.quotehub\.admin\.service\.(InfrastructureConnectionService|InfrastructureResourceLocatorService)` → `io.github.dengmeiluan.infra.core.$1`
   - `com\.quotehub\.admin\.config\.` 仅 9 个目标类逐类全名替换 → `io.github.dengmeiluan.infra.config.`（先 grep 全量命中核对无宿主其他 config 类被误伤）
3. 每个文件 `package` 声明按所在目录重写。

- [ ] **Step 3: SPI 触点手工改造（机械替换之外的 ~15 处）**

| 旧依赖（文件数） | 改造 |
|---|---|
| `security.LoginUser`（7：3 controller + WS handler + PermissionProofService 等） | 删 import；controller 的 `@AuthenticationPrincipal LoginUser loginUser` 参数删除，方法体首行改 `InfraUser user = securityContext.currentUser();`（构造器注入 `InfrastructureSecurityContext`）；`loginUser.getUser().getId()` → `user.getId()`、`loginUser.getPermissions()` → `user.getPermissions()`；未登录 null 分支保持原语义（原先 principal 缺失时的行为照抄） |
| `security.TokenBlacklistService` + `UserDetailsServiceImpl`（1，WS handler） | 删字段；统一走 `securityContext.authenticateToken(token)`（Step 4 内完成） |
| `annotation.AuditLog`（2 controller） | **删除注解与 import**。宿主 `AuditLogAspect` 切点 `within(@RestController *)` 会继续拦截 starter controller，模块名走宿主 MODULE_MAP 既有 `/api/infrastructure→基础设施`；action 保真方案见 Task 7 Step 4 |
| `common.AuditContext`（2）+ `entity.SysAuditLog`/`service.AuditLogService`（1，InfrastructureConnectionAuditService） | 删除静态调用与手工 new SysAuditLog；改为注入 `InfrastructureAuditLogger`，在原操作点显式 `audit(...)`，成功/失败双分支与 `recordHandoff` 等原有语义保持（module 用「基础设施」，method 按 HTTP 方法或 "WS"，url 按原请求路径或 `/ws/infrastructure#<ACTION>`） |
| `vo.UserEventMessage`（1，WS handler） | 新建 `io.github.dengmeiluan.infra.web.ws.InfraEventMessage`（字段 `type/title/content/data` 逐字段照抄宿主形状，信封 `data.requestId/action/payload/success/error`），替换使用点 |
| 4 个 config 类的 import（5+ 文件） | 类已随迁（映射 17），import 改 `io.github.dengmeiluan.infra.config.*`，无逻辑改动 |

- [ ] **Step 4: WS 改造为真 WebSocketHandler + `/ws/infrastructure` 注册**

- 迁入后的 `InfrastructureConnectionWebSocketHandler` 改继承 `TextWebSocketHandler`：
  - `afterConnectionEstablished`：从 `session.getUri()` query 取 `token` → `securityContext.authenticateToken(token)` → null 则 `session.close(CloseStatus.POLICY_VIOLATION)`；有效则 `InfraUser` 存 session attributes。
  - `handleTextMessage`：原 `handle(session, incoming, sink)` 逻辑平移（解析 `InfraEventMessage`、requireRead/requireConfig 改 `user.hasPermission(...)`、progressSink = 直接 `session.sendMessage`、responseDelivered 后 flush 缓冲的既有机制保留）。
  - `afterConnectionClosed`：清理该 session 的 job 订阅/进度缓冲。
- 新建 `web/ws/InfrastructureWebSocketConfig implements WebSocketConfigurer`（随 ComponentScan 注册）：

```java
@Override
public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(handler, "/ws/infrastructure").setAllowedOriginPatterns("*");
}
```

宿主需有 `@EnableWebSocket`（quotehub 已有；README 注明）。starter 不重复标注。
- 新建 `web/ws/InfraEventType`：4 个常量字符串值保持 `INFRA_CONNECTION_REQUEST/RESPONSE/PROGRESS/UPDATED` 不变（前端协议零改动）。

- [ ] **Step 5: 通用化清洗（按侦察 §4 清单逐项）**

| 旧值 | 新值 |
|---|---|
| 配置键前缀 `quotehub.infrastructure`（8 处，含 @Scheduled/@Value 占位） | `infrastructure` |
| Redis key `"quotehub:infra:export-confirmation:"` | `"infrastructure:export-confirmation:"` |
| 导出文件名 `quotehub-infrastructure-export.zip` | `infrastructure-export.zip` |
| 响应头 `X-QuoteHub-Audit-Receipt` | `X-Infrastructure-Audit-Receipt`（**Task 4 前端同步改**） |
| 客户端标识 `quotehub-readonly-admin`、`quotehub-readonly-*`（4 处） | `infra-readonly-admin`、`infra-readonly-*` |
| 线程名 `quotehub-refresh-all`、`quotehub-infrastructure-live-search-`、`quotehub-infrastructure-scan-` | `infrastructure-refresh-all`、`infrastructure-live-search-`、`infrastructure-scan-` |
| 前端文案 `'QuoteHub 平台仅观察…'` | `'本平台仅观察，不会对该基础设施执行任何写入'` |

- [ ] **Step 6: starter 自带异常 Advice + errorCode 提取器**

- 新建 `web/InfrastructureExceptionHandler`：`@RestControllerAdvice(basePackages = "io.github.dengmeiluan.infra.web")`。先读宿主 `GlobalExceptionHandler` 中 `InfrastructureCatalogException`/`BizException`/`AccessDeniedException` 三个 handler 的响应体形状（code/msg/httpStatus/字段名），**逐字段平移**（JSON 契约不变）。
- 新建 `catalog/InfrastructureErrorCodeExtractorImpl implements InfraErrorCodeExtractor` 注册为 Bean：`InfrastructureCatalogException → getErrorCode().name()`；`AccessDeniedException → "SCOPE_FORBIDDEN"`；其余 null。Task 7 宿主切面消费它。

- [ ] **Step 7: 测试随迁 + 跑绿**

91 个测试文件按同一映射迁入。测试基建：
- 新建 `src/test/java/io/github/dengmeiluan/infra/TestApplication.java`（最小 `@SpringBootApplication`）+ `src/test/resources/application-test.yml`（H2 内存库；`infrastructure.flyway.enabled=false`；SPI 测试桩：`InfrastructureSecurityContext` 返回固定 `InfraUser(1,"test",全 4 权限)`）。
- 原测试中宿主类 import 按 Step 2/3 规则同步改写；`@SpringBootTest` 启动类引用改 `TestApplication`。
Run: `mvn -o clean test "-Dconsole.build.skip=true"` → 全绿；测试数 = Task 0 的 `BACKEND_INFRA_TESTS`（857）+ Task 2 新增数（报告注明口径）。
纪律：只改包/导入/SPI 触点，**不改领域逻辑**；发现逻辑受损迹象 → 停下来上报，不顺手修。

- [ ] **Step 8: 提交**

`git -C 平台仓 add infrastructure-spring-boot-starter/src; git -C 平台仓 commit -m "feat(infrastructure): 迁入后端全域代码（257 源文件+91 测试），SPI 触点改造完成"`

---

## Task 4: console 前端迁移（平台仓）

**Files:**
- Create: `console/{package.json,vite.config.ts,tsconfig.json,index.html}`
- Create: `console/src/{main.tsx,ConsoleApp.tsx,theme.css}`、`console/src/socket/infraSocket.ts`、`console/src/api/request.ts`
- Move: worktree `frontend/src/pages/infrastructure/*`（22 文件）→ `console/src/pages/`
- Move: `frontend/src/api/{infrastructure.ts,infrastructureQuery.ts}` → `console/src/api/`
- Move: Task 0 Step 2 盘点的全部契约测试 → `console/tests/`

- [ ] **Step 1: console 脚手架**

`package.json` 依赖以 worktree `frontend/package.json` 为基准裁剪：只留 react、react-dom、antd、zustand、@ant-design/icons、dayjs、typescript、vite、@vitejs/plugin-react 及页面实际 import 的库（搬迁后 `npm run build` 缺啥补啥）。devDependencies 不含测试框架（node:test 内置）。
`tsconfig.json` 从 quotehub `tsconfig.app.json` 裁剪（paths 别名 `@/` → `./src` 保持，迁入文件内部相对 import 不变）。
`index.html`：`<div id="root">` + `<script type="module" src="/src/main.tsx">`，title「基础设施控制台」。

- [ ] **Step 2: vite.config.ts（完整内容）**

```ts
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  base: './',                       // 任意 context path 下可服务（es-rebuild 自包含同款）
  build: {
    outDir: '../src/main/resources/static/infrastructure-console',
    emptyOutDir: true,
  },
  server: {
    port: 5174,
    strictPort: true,
    proxy: {
      '/quotehub/api': { target: 'http://localhost:7788', changeOrigin: true },
      '/quotehub/ws': { target: 'ws://localhost:7788', ws: true },
    },
  },
});
```

（dev 代理目标含 `/quotehub` context path，与 quotehub 前端 vite.config 同款；console dev 时后端 = 已切换 starter 的 quotehub 7788。）

- [ ] **Step 3: 页面与 api 搬迁 + 三处改造**

1. 22 个页面文件 + 2 个 api 文件原样复制（保持相对 import 结构；`infrastructure.css` 随迁）。
2. **API 基址**：新建 `console/src/api/request.ts` 作为唯一 fetch 封装（从 quotehub `api/request.ts` 裁剪）：baseURL = `${location.origin}<contextPath>/api`——contextPath 推导：`location.pathname` 去掉 `/infrastructure-console` 起后缀（dev 时回退 `/quotehub`）；token 读取 localStorage 与 quotehub 前端同 key（实现时先读 worktree `store/auth.ts` 确认 key 名）。`infrastructure.ts` 顶部 axios/fetch 实例引用替换为该封装，**15 个导出函数签名与路径字符串零改动**。
3. **WS 改造**：新建 `console/src/socket/infraSocket.ts`（以 quotehub `utils/userEventSocket.ts` 为蓝本裁剪）：
   - URL 构建：`{ws|wss}://{host}{contextPath}/ws/infrastructure?token=...`（替换原 `/ws/events`）
   - 只保留 infra 事件分发；`requestUserEvent` 固化 eventTypes 为 `INFRA_CONNECTION_REQUEST/RESPONSE`（同字符串值）
   - `subscribeUserEvent`/`onStatusChange`/重连/pending 逻辑照抄
   - 页面文件中 `requestUserEvent(..., INFRASTRUCTURE_USER_EVENT_TYPES, ...)` 调用点改为简化签名（删第三参）；`userEventRequestProtocol.ts` 不迁（常量并入 infraSocket）。
4. 文案与头改名（Task 3 Step 5 表内前端两条）。

- [ ] **Step 4: ConsoleApp 壳（完整代码）**

```tsx
// console/src/ConsoleApp.tsx
import React, { useEffect, useState } from 'react';
import { ConfigProvider, theme as antdTheme } from 'antd';
import ConnectionsPage from './pages/ConnectionsPage';
import ResourceLocatorPage from './pages/ResourceLocatorPage';

const ROUTES: Record<string, React.ReactNode> = {
  '#/connections': <ConnectionsPage />,
  '#/resource-locator': <ResourceLocatorPage />,
};

export default function ConsoleApp() {
  const [hash, setHash] = useState(window.location.hash || '#/connections');
  useEffect(() => {
    const onHash = () => setHash(window.location.hash || '#/connections');
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);
  return (
    <ConfigProvider theme={{ algorithm: antdTheme.darkAlgorithm, token: { colorPrimary: '#3574f0' } }}>
      <div className="infra-console-shell">
        <header className="infra-console-header">基础设施控制台</header>
        <main className="infra-console-body">{ROUTES[hash] ?? ROUTES['#/connections']}</main>
      </div>
    </ConfigProvider>
  );
}
```

`main.tsx` 渲染 `ConsoleApp` + import `theme.css`。`theme.css` 从 quotehub `styles/global.css` 摘 `--qh-*` 变量定义（islands-dark 值）+ `.page-panel`/`.toolbar` 类 + 壳布局（header 48px 固定、body `height: calc(100vh - 48px); overflow: hidden`，页面内部滚动规则不变——PRODUCTIZATION 规范的滚动条款在此落地）。
注意：迁入页面若引用 `AdminLayout` 提供的上下文（如主题切换），逐个替换为壳内等价物或删除——实现时 grep `AdminLayout|useTheme|navTabs` 核对，期望 0 命中（侦察 §5.6 已确认无直接耦合）。

- [ ] **Step 5: 契约测试随迁 + 路径基准修正**

Task 0 清单全部测试文件复制到 `console/tests/`。**关键易漏点**：契约测试用 `fs.readFileSync` 读相对路径（如 `src/pages/infrastructure/ResourceLocatorPage.tsx`），迁入后基准目录是 `console/`——逐文件检查 `readFileSync`/`join(__dirname, ...)` 路径断言并修正；对 quotehub 仓路径的断言（若有 `../frontend/...`）改为 console 内路径。
Run: `cd console; node --test tests/*.test.ts` → 全绿，pass 数 = Task 0 的 `FRONTEND_INFRA_TEST_COUNT`。

- [ ] **Step 6: 构建入 jar + 验证**

Run: `cd console; npm install; npm run build` → 产物落 `../src/main/resources/static/infrastructure-console/`（含 index.html）。
确认 `.gitignore`（平台仓根）已含 `*/src/main/resources/static/console/` 同款规则——为 infrastructure-console 增补一行：`*/src/main/resources/static/infrastructure-console/`。**同时 `git rm --cached src/main/resources/static/infrastructure-console/index.html` 删掉 Task 1 入库的占位文件**（vite `emptyOutDir` 会物理删除它，不 rm 会留下永久脏 diff），占位删除与 gitignore 增补随本步一起提交。
Run: `cd ..; mvn -o clean package -Dconsole.build.skip=false` → BUILD SUCCESS（exec 插件再跑一次 vite build + antrun 校验过）。
核字节：`unzip -l target\*.jar | Select-String "infrastructure-console/index.html"` → 命中 1。

- [ ] **Step 7: 提交**

`git -C 平台仓 add infrastructure-spring-boot-starter/console infrastructure-spring-boot-starter/pom.xml .gitignore; git -C 平台仓 commit -m "feat(infrastructure): console 前端迁入（独立 vite 构建入 jar，契约测试随迁）"`

---

## Task 5: 文档落实（平台仓；用户核心诉求，完整内容要求如下）

**Files:**
- Create: `infrastructure-spring-boot-starter/README.md`
- Create: `infrastructure-spring-boot-starter/AGENTS.md`
- Create: `infrastructure-spring-boot-starter/docs/PRODUCTIZATION.md`
- Create: `infrastructure-spring-boot-starter/docs/BACKLOG.md`
- Modify: `平台仓\README.md`（索引表加行）

- [ ] **Step 1: README.md（人读，通用宿主接入指南）**

必备章节：功能简介（连接中心=多 provider 探活/连接诊断/任务进度；资源中心=登记/扫描/目录定位）；架构图（spi/core/catalog/provider/web/console 分层一句话各责）；宿主接入三步（引依赖+自备栈清单表：mybatis/websocket/flyway/mysql-connector 为 provided；实现 `InfrastructureSecurityContext` Bean；Security 放行 `/infrastructure-console/**` 与 `/ws/infrastructure` + `@EnableWebSocket`）；配置项全表（`infrastructure.*`：enabled/flyway.* + 8 个业务键改名后全量列出）；端点清单（HTTP `/api/infrastructure/**` 13+7 端点、WS `/ws/infrastructure`、console `/infrastructure-console/index.html#/connections|resource-locator`）；SPI 三个接口的语义与默认实现；quotehub 作为首个宿主示例一段。

- [ ] **Step 2: AGENTS.md（AI 接入指南，es-rebuild 同款写法）**

必备：⚠ 开工前两件事（① 缺少 `InfrastructureSecurityContext` Bean 启动即失败，报文即修法；② console 产物不入库，构建前 `cd console && npm run build` 或让 maven exec 代跑）；前置侦察表（宿主主数据源 @Primary？宿主权限串体系？token 校验设施？）；SPI 实现代码模板（以 quotehub adapter 为参照但写成通用示例）；自检与验证 4 步（构建/核字节 BOOT-INF=0/类在 jar/启动日志无 SpiGuard 异常）；常见错误表（404 全家桶=enabled 未开或 Security 未放行；审计缺失=宿主未实现 AuditLogger SPI；表不存在=flyway.enabled 被关或 locations 未打包）。

- [ ] **Step 3: PRODUCTIZATION.md（产品化章程——四轮沉淀迁移，逐条成文）**

必备章节与内容锚点：
1. **最高原则：下一步可达性**——任何界面状态不允许是死胡同；每个空态/错误态/终态必须给出用户可执行的下一步；文案承诺必须真实（做不到的不写）。
2. **文案诚实与兜底渲染审查**——A2 教训原文级记录：前端空 payload → 后端毫秒失败 → 弹窗兜底分支把 QUEUED/FAILED/PARTIAL/CANCELLED 一律渲染「成功 0 失败 0」，功能从未可用但被 UI 掩盖。规约：新增任何兜底/默认渲染分支必须自问「它会不会掩盖失败」；终态文案必须区分四态。
3. **HTTP 首查 + WS 协同协议**——HTTP GET 只用于首屏/断线恢复全量基线；后续 CRUD 走 WS action；信封 `requestId/action/payload` + `success/payload/error`；广播增量不广播全量；每 action 重新校验权限；WS 写操作显式审计（method=WS）。
4. **测试锁定惯例**——契约测试（node:test + fs.readFileSync + 正则锚定源码）；元验证（新增断言先临时回退确认变红）；双锁防回退（锚定新形态 + doesNotMatch 旧形态）。
5. **浏览器验收方法论**——MutationObserver 帧取证优先于截图（OS 后台标签页不产帧，截图 15s 超时）；环境限制必须声明（如 prod 来源停用 → 仅代码级证据）；验收 PASS 需附帧序列证据。
6. **滚动与表格布局规范**——壳内固定一屏；页面级 Table 必配 `scroll.y`（`calc(100vh - Npx)`）；验收含 `window.scrollY === 0`。
7. **主题变量规范**——只许用 `--qh-*` 变量，禁止硬编码色值；console 壳变量与宿主持平。
8. **子代理驱动执行纪律**——实现→规格审查→质量审查→修复→复审；修复子代理超范围改动必须亲核 diff。

- [ ] **Step 4: BACKLOG.md（遗留清单 12 条，quotehub 交接日志原样迁移）**

条目（每条含来源任务+一句现状+建议处理窗口）：① P2 搜索超时假空态；② P3 CANCELLED reasonCode 标签误显「扫描失败」；③ Task 6 缓存闸门遗留；④ Task 3 PARTIAL 不刷新目录（既定决策，prod 限制）；⑤ Task 4 domainCode 丢失；⑥ Task 7 探活竞态；⑦ Task 8 request-id 守卫；⑧ Task 9 element.ref 警告；⑨ Task 12 快照槽位门槛；⑩ Task 14 三个记录项；⑪ B2 测试锁定缺口（前端抑制契约测试缺失 + 页面接线无契约锁）；⑫ 经验沉淀两条（修复子代理超范围须亲核 diff；断言类修复必元验证）。迁移自 worktree `.workbuddy/memory/2026-08-08.md` 对应段落，逐字核对。

- [ ] **Step 5: 平台仓 README 索引加行**

在 starter 索引表追加：`| infrastructure-spring-boot-starter | io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:1.0.0.RELEASE | 基础设施连接中心 + 资源目录（内嵌 console） | 1.0.0.RELEASE 已发布 |`（发布状态在 Task 6 install 后写「待 deploy」，用户 deploy 后更新）。

- [ ] **Step 6: 提交**

`git -C 平台仓 add infrastructure-spring-boot-starter/README.md infrastructure-spring-boot-starter/AGENTS.md infrastructure-spring-boot-starter/docs README.md; git -C 平台仓 commit -m "docs(infrastructure): 宿主接入指南 + AI 指南 + 产品化章程 + 遗留清单"`

---

## Task 6: starter 自检 4 步 + install（平台仓）

- [ ] **Step 1: 全量测试** — `cd infrastructure-spring-boot-starter; mvn -o clean test` → 绿（数 = Task 3 Step 7 口径）。
- [ ] **Step 2: 完整构建** — `mvn clean package`（不带 skip，exec 真实跑 vite build）→ BUILD SUCCESS。
- [ ] **Step 3: 核字节** — `unzip -l target\infrastructure-spring-boot-starter-1.0.0.RELEASE.jar | Select-String "BOOT-INF/" | Measure-Object | % Count` → **0**（非 0 即约定①失效，停线排查 skip 配置）。
- [ ] **Step 4: 类与产物在 jar** — `unzip -l target\*.jar | Select-String "io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.class"`、`Select-String "infrastructure-console/index.html"`、`Select-String "META-INF/spring.factories"` → 各命中 1。
- [ ] **Step 5: install** — `mvn clean install -Dconsole.build.skip=true`（产物已验过，install 加速）→ 本地仓 `D:\mvn_repository\io\github\dengmeiluan\infra\...\1.0.0.RELEASE` 出现 jar。**deploy 到 nexus 由用户执行**（`mvn clean deploy`），plan 执行到此处暂停并提示用户；quotehub 本地验证用 install 的本地仓版本即可继续，不阻塞。
- [ ] **Step 6: 提交**（若有 .gitignore/README 状态微调随本步提交）

---

## Task 7: quotehub 反向解耦 + 引入 starter（关开关）（worktree）

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/.../common/AuditContext.java`
- Modify: `backend/.../common/GlobalExceptionHandler.java`
- Modify: `backend/.../aspect/AuditLogAspect.java`
- Create: `backend/.../adapter/QuoteHubInfrastructureSecurityContext.java`
- Create: `backend/.../adapter/QuoteHubInfrastructureAuditLogger.java`
- Create: `backend/.../adapter/QuoteHubInfrastructureCache.java`
- Test: `backend/src/test/java/com/quotehub/admin/adapter/*Test.java`

- [ ] **Step 1: pom 引依赖 + 关开关**

`backend/pom.xml` dependencies 追加（参照主仓 es-rebuild 依赖注释风格）：
```xml
<!-- 基础设施连接中心/资源目录 starter（console 内嵌；切换期 infrastructure.enabled=false，Task 8 开启） -->
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>1.0.0.RELEASE</version>
</dependency>
```
`application.yml` 追加：`infrastructure.enabled: false`（放在既有 `quotehub.infrastructure` 块旁，加注释「Task 8 切换后置 true 并迁移键前缀」）。
Run: `cd backend; mvn -o compile` → BUILD SUCCESS（证明 jar 可从本地仓解析；失败则先回 Task 6 Step 5 install）。

- [ ] **Step 2: AuditContext errorCode String 化（先写失败测试）**

Test（`backend/src/test/.../common/AuditContextTest.java`）：`setErrorCode("SCOPE_FORBIDDEN")` 后 `currentErrorCode()` 返回字符串；旧枚举重载不存在（编译期保证）。
改 `AuditContext`：字段类型 `InfrastructureCatalogErrorCode` → `String`；`setErrorCode(InfrastructureCatalogErrorCode)` 重载删除，`setErrorCode(String)` 新增。`GlobalExceptionHandler` 全部 `setErrorCode(InfrastructureCatalogErrorCode.X)` → `setErrorCode("X")`（`.name()` 等价物，逐处对齐原枚举名）。`AuditLogAspect` 中 `currentErrorCode()` 的消费点改为 String 直写（其 import `InfrastructureCatalogErrorCode` 保留至 Task 8——本步仅保证编译与行为不变）。
Run: `cd backend; mvn -o test` → 全绿（2315 口径）。

- [ ] **Step 3: 三个 SPI adapter（先写失败测试）**

Test：Spring 切片测试断言三个 Bean 存在且类型匹配 SPI；`QuoteHubInfrastructureSecurityContext.currentUser()` 在塞入 LoginUser 的 SecurityContext 下返回正确 id/permissions；`authenticateToken` 对黑名单 token 返回 null（mock TokenBlacklistService）。
完整实现要点：

```java
package com.quotehub.admin.adapter;

@Component
public class QuoteHubInfrastructureSecurityContext implements InfrastructureSecurityContext {
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklistService tokenBlacklistService;
    private final UserDetailsServiceImpl userDetailsService;
    // 构造器注入

    @Override
    public InfraUser currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof LoginUser)) return null;
        LoginUser lu = (LoginUser) auth.getPrincipal();
        return new InfraUser(lu.getUser().getId(), lu.getUsername(),
                new HashSet<>(lu.getPermissions()));
    }

    @Override
    public InfraUser authenticateToken(String token) {
        try {
            Claims claims = jwtTokenProvider.parseClaims(token);   // 过期/非法直接抛 → null
            if (tokenBlacklistService.isBlacklisted(claims.getId())) return null;
            UserDetails ud = userDetailsService.loadUserByUsername(claims.getSubject());
            if (!(ud instanceof LoginUser)) return null;
            LoginUser lu = (LoginUser) ud;
            return new InfraUser(lu.getUser().getId(), lu.getUsername(),
                    new HashSet<>(lu.getPermissions()));
        } catch (Exception e) {
            return null;
        }
    }
}
```

```java
@Component
public class QuoteHubInfrastructureAuditLogger implements InfrastructureAuditLogger {
    private final AuditLogService auditLogService;
    // audit(...) 内 new SysAuditLog，字段映射：userId/username/module/action/method/url/
    // status(success?1:0)/errorMsg/createTime=new Date()；resource 留空或取 action；
    // ip 取不到（WS/显式调用点无 request）——与现 InfrastructureConnectionAuditService 行为对齐
}
```

```java
@Component
public class QuoteHubInfrastructureCache implements InfrastructureCache {
    private final RedisTemplate<String, Object> redisTemplate;
    // set: opsForValue().set(key, value, ttlSeconds, TimeUnit.SECONDS)
    // getAndDelete: (String) opsForValue().getAndDelete(key)
}
```

Run: `mvn -o test` → 全绿（含新增 adapter 测试）。

- [ ] **Step 4: AuditLogAspect 接入 errorCode 提取钩子（保真方案）**

`AuditLogAspect` 注入 `ObjectProvider<InfraErrorCodeExtractor>`（`io.github.dengmeiluan.infra.spi`，来自 starter jar）；写 errorMsg 前先遍历 extractor，`extractErrorCode(throwable)` 非 null 即用之，null 则回退现有逻辑（含 `InfrastructureCatalogErrorCode` 直接引用——Task 8 删码时该回退分支同步删 infra import，只留 extractor 链）。本步行为不变（extractor 尚未注册，因为 enabled=false 时 starter 不扫 Bean……注意：SpiGuard/ComponentScan 都被 `@ConditionalOnProperty` 挡住，extractor Bean 也不注册——符合预期）。
**action 保真**：starter controller 已无 `@AuditLog` 注解。方案：`AuditLogAspect` 解析 action 的 fallback 链末端，追加一个可选 `InfraAuditActionResolver` 查表——**简化决策**：不做新增 SPI，accept action 退化为方法名推导。理由：审计 module 仍精确（基础设施），action 粒度变化可接受且记录在 BACKLOG（追加第 13 条「starter controller 审计 action 为方法推导名，如需精确文案再加 SPI」）。Task 5 Step 4 的 BACKLOG 同步补此条。
Run: `mvn -o test` → 全绿。

- [ ] **Step 5: 提交**

`git add backend; git commit -m "feat(infrastructure): 引入 starter 依赖（enabled=false）+ SPI adapter + 审计 errorCode 提取钩子"`（worktree，含 pom/adapter/aspect/handler/context/测试）

---

## Task 8: 切换 + 删除 quotehub 侧原代码（worktree，原子切换）

**Files:** 删除 = Task 3 映射表 1-20 的全部源/测试/XML + 前端 24 文件 + Task 0 Step 2 清单契约测试；修改 = SecurityConfig / WebSocketConfig 周边 / UserEventWebSocketHandler / UserEventType / GlobalExceptionHandler / AuditLogAspect / application*.yml / frontend router / componentMap

- [ ] **Step 1: 开开关 + yml 键迁移**

`application.yml`：`infrastructure.enabled: false` → 删除该行（默认 true）；`quotehub.infrastructure.*` 8 个键块整体改名 `infrastructure.*`（值/占位符不动；`.env` 环境变量名若含 `QUOTEHUB_INFRASTRUCTURE_` 前缀——**不读 .env**，改为在 PR 描述/交接日志提醒用户核对部署环境变量名；yml 内占位符 `${QUOTEHUB_INFRA_...}` 若指向环境变量，保持占位符名不变仅改 yml 键路径）。

- [ ] **Step 2: 后端删除 + 反向耦合收口**

1. 删除 Task 3 映射 1-18 的全部 257 文件 + 91 测试 + 6 XML（`git rm` 按目录批删）。
2. `UserEventWebSocketHandler`：删除 `InfrastructureConnectionWebSocketHandler` 字段注入与 `INFRA_CONNECTION_REQUEST` 分发分支（含 import）。
3. `UserEventType`：删除 4 个 infra 常量；先 grep 全仓确认无其他引用（前端 userEventRequestProtocol 引用同名字符串是前端独立常量，Task 4 已处理）。
4. `GlobalExceptionHandler`：删除 `InfrastructureCatalogException` 专属 handler 与 import（starter 自带 Advice 接管）。
5. `AuditLogAspect`：删除 `InfrastructureRequestPath`/`InfrastructureCatalogErrorCode`/`InfrastructureCatalogException` import 与特判回退分支，只留 Step 4 的 extractor 链 + 通用逻辑；`AuditModuleResolver.MODULE_MAP` 的 `"/api/infrastructure"→"基础设施"` 条目**保留**。
6. `SecurityConfig`：在 `.antMatchers("/ws/events").permitAll()` 行后追加两行：
```java
.antMatchers("/ws/infrastructure").permitAll()           // starter 自带 SPI 握手鉴权
.antMatchers("/infrastructure-console/**").permitAll()   // starter 静态页；数据接口仍受 JWT 保护
```
Run: `mvn -o compile` → BUILD SUCCESS；`mvn -o test` → 全绿（数 = 2315 − BACKEND_INFRA_TESTS + adapter 测试数，报告注明口径）。

- [ ] **Step 3: 前端删除 + iframe 壳**

1. 新建 `frontend/src/components/InfrastructureConsoleFrame.tsx`（完整代码）：

```tsx
import React from 'react';

/** starter console 的 iframe 壳。route 例：'#/connections'、'#/resource-locator' */
export default function InfrastructureConsoleFrame({ route }: { route: string }) {
  const src = `${window.location.origin}/quotehub/infrastructure-console/index.html${route}`;
  return (
    <iframe
      src={src}
      title="基础设施控制台"
      style={{ width: '100%', height: '100%', border: 'none', display: 'block' }}
    />
  );
}
```

2. `frontend/src/router/index.tsx`：删除 ConnectionsPage/ResourceLocatorPage import；componentMap 两条改指：
```tsx
'infrastructure/connections': () => <InfrastructureConsoleFrame route="#/connections" />,
'infrastructure/resource-locator': () => <InfrastructureConsoleFrame route="#/resource-locator" />,
```
（componentMap 值类型若是组件构造器，直接给内联函数组件即可；保持 key 不变 → 菜单 DB 零变更。）
3. 删除 `frontend/src/pages/infrastructure/`（24 文件）、`frontend/src/api/infrastructure.ts`、`infrastructureQuery.ts`、Task 0 Step 2 清单中的契约测试文件、`utils/userEventRequestProtocol.ts` 中 INFRASTRUCTURE_USER_EVENT_TYPES（先 grep 残留引用清零）。
4. 壳页面容器高度：确认 tab 内容区 `.admin-content` 内 iframe `height:100%` 生效（参照 SeatingPage/module-manager iframe 先例的容器样式；若壳需包一层 `div style={{height:'calc(100vh - Xpx)'}}` 按先例值）。
Run: `cd frontend; npx tsc -b` → 0 错；`node --test tests/*.test.ts` → 绿（数 = 455 − FRONTEND_INFRA_TEST_COUNT）；`npm run build` → 成功。

- [ ] **Step 4: 浏览器冒烟验收（Browser 子代理）**

前置：重启后端 7788（后台终端 `cd backend; mvn -o spring-boot:run`）、前端 5173 dev 运行。登录 deng_test/111111。
验收清单（每步 MutationObserver/a11y 取证）：① 菜单「连接中心」进入 → iframe 加载 console → 连接列表渲染（HTTP 200 于 `/api/infrastructure/connections`）；② 触发一次刷新 → 进度弹窗帧序列（走 `/ws/infrastructure`）；③ 「资源中心」→ 搜索/目录渲染；④ 审计日志页出现 `/api/infrastructure` 新记录（module=基础设施）；⑤ `window.scrollY === 0` 且无双滚动条；⑥ 直接访问 `/quotehub/infrastructure-console/index.html#/connections` 独立可用（脱离 iframe）。
任一失败 → systematic-debugging 流程，不降级通过。

- [ ] **Step 5: 提交**

`git add -A; git commit -m "feat(infrastructure): 切换 starter 承载（enabled 开启）并删除 quotehub 侧原实现（前后端）"`（worktree；此 commit 是回滚点，单独成 commit）

---

## Task 9: 收尾

- [ ] **Step 1: 交接日志**——worktree `.workbuddy/memory/2026-08-08.md` 追加迁移段落：双仓 commit 链、测试口径变化、用户待办（`mvn clean deploy` 推 nexus；部署环境变量名核对；README 索引发布状态更新）。
- [ ] **Step 2: 平台仓交接注记**——`infrastructure-spring-boot-starter/docs/BACKLOG.md` 增补第 13 条（审计 action 退化，Task 7 Step 4 决策）。
- [ ] **Step 3: 提示用户 deploy**——输出用户待执行命令：`cd D:\idea_project\spring-starter-integration-platform\infrastructure-spring-boot-starter; mvn clean deploy`。
- [ ] **Step 4: finishing-a-development-branch**——呈现 4 选项（quotehub 分支 codex/infrastructure-ux-deepening 现状：150 提交 + 迁移系列提交）。

---

## 自审记录（writing-plans 要求）

- **Spec 覆盖**：七决策→Task 1-8；文档落实→Task 5；测试锚点→Task 0/3/4/6/8；风险 1（Flyway 双 history）→Task 2 编程式 Flyway+独立 history 表；风险 2（iframe 滚动）→Task 8 Step 3.4/Step 4.⑤；风险 3（WS 双连接）→Task 3 Step 4 + Task 4 Step 3.3；风险 4（依赖裁决）→Task 1 pom scope 表 + Task 7 Step 1 核实 kafka-clients。无缺口。
- **占位符扫描**：无 TBD；「缺啥补啥」「逐个检查」均配有判定命令与期望。
- **类型一致性**：SPI 方法签名在 Task 2 定义、Task 3 触点表与 Task 7 adapter 中逐字一致（`currentUser()/authenticateToken/audit(8参)/set/getAndDelete/extractErrorCode`）；事件常量 4 个字符串值跨 Task 3/4 一致；`InfraUser` 构造器 3 参一致。
- **已知执行难点**（实现子代理提示）：Task 3 体量最大，建议实现子代理按 Step 1→2→7 先跑通编译与测试再处理 3/4/5/6；契约测试路径断言是 Task 4 最高频失败点；平台仓一切写入走暂存+Copy-Item 提升权限模式。
