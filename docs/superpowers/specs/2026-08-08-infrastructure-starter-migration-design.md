# Infrastructure Starter 迁移设计：quotehub 内嵌模块 → 通用平台 starter

> 把 quotehub 的基础设施模块（连接中心 + 资源中心，后端 250 文件/33,349 行 + 前端 ~11,025 行 React）
> 整体迁出为通用 Spring Boot starter `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter`，
> 迁入本仓 `infrastructure-spring-boot-starter/`；quotehub 改为纯宿主（引依赖 + SPI adapter + iframe 壳），
> 迁移完成后删除 quotehub 侧全部原代码。此后产品化迭代全部发生在本仓。

## 背景

quotehub 的连接中心（多 provider 探活/连接诊断/任务进度）与资源中心（资源登记/扫描/目录定位）
经过四轮深度产品化（150 提交，分支 `codex/infrastructure-ux-deepening`，终审 READY_TO_MERGE，
后端 2315 测试 / 前端 455 测试全绿），功能已稳定。当前代码内嵌在 quotehub 仓
（`com.quotehub.admin` 包下），与宿主的安全、审计、WS、数据源设施直接耦合。

集成方式升级目标：**以 starter 形式集成**。本仓（spring-starter-integration-platform）已有
es-rebuild 的完整迁出先例与平台硬约定（见仓根 AGENTS.md / CONTRIBUTING.md），本次迁移复刻该模式，
并额外承担一项职责：把 quotehub 侧四轮沉淀的**目标、约束、产品化期望**落成文档迁入本仓，
供后续产品化会话直接接续。

**通用平台定位**：starter 不绑定 quotehub 标识。连接中心 + 资源目录是对任意 Spring Boot
宿主都有用的通用运维能力；quotehub 只是首个宿主。

## 七个已确认决策

1. **前后端整体迁** —— 后端引擎/端点/SPI + 前端全部迁入 starter（前端按 console 模式独立 vite 构建嵌入 jar）。
2. **迁完删除 quotehub 侧** —— 单一真源，es-rebuild 同款；先引入后删除，保证可回滚。
3. **代码基线 = worktree 最新** —— 含第四轮全部 150 提交（worktree `pM4oNF`，分支 `codex/infrastructure-ux-deepening`）。
4. **starter 定义 SPI** —— 安全/审计/缓存抽象为 SPI 接口 + 数据源注入点，quotehub 侧写适配 Bean。
5. **完整 console 模式** —— starter 拥有自有 HTTP 端点 + 自有 WS endpoint + 内嵌 React console；
   quotehub 不保留任何该域入口代码（否决：内核半解耦、两阶段迁移）。
6. **通用平台，去 quotehub 标识** —— 坐标/根包/文档/品牌全部通用化；迁移过程执行业务语义清洗。
7. **坐标** —— `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:1.0.0.RELEASE`，
   根包 `io.github.dengmeiluan.infra.**`（对照 `com.innodealing.es` 风格）。

## starter 目录结构

```
infrastructure-spring-boot-starter/          # 目录名 = artifactId（平台硬约定）
├── pom.xml                                  # parent: dm-boot-parent（版本以 es-rebuild pom 实测为准）
├── README.md                                # 人读：功能/架构/SPI/配置/宿主接入指南
├── AGENTS.md                                # AI 接入指南 + 自检步骤 + 常见错误表（es-rebuild 同款写法）
├── console/                                 # React 19 + TS + AntD 6 + Zustand，独立 vite 构建
│   ├── package.json  vite.config.ts  tsconfig*.json
│   ├── src/                                 # ~11,025 行原样迁入（仅改 API 基址/WS 地址/壳布局）
│   └── tests/                               # node:test 契约测试随迁（455 个测试所在套件）
├── src/main/java/io/github/dengmeiluan/infra/
│   ├── spi/                                 # 3 个 SPI 接口（宿主实现）
│   ├── core/                                # 连接中心引擎（任务编排/进度状态机）
│   ├── catalog/                             # 资源定位/扫描/协调器
│   ├── provider/                            # 各 provider 适配（Kafka/MySQL/ES/...）
│   ├── web/                                 # controller + 自有 WS handler + 静态页服务
│   └── config/                              # AutoConfiguration + @ConfigurationProperties
├── src/main/resources/
│   ├── META-INF/spring.factories            # Boot 2.3/2.7 通吃（平台硬约定 7）
│   ├── mapper/infrastructure/*.xml          # 6 个 mapper XML
│   ├── db/migration/                        # starter 自有 Flyway（独立 history 表）
│   └── static/infrastructure-console/       # console 构建产物（gitignore，不入库）
└── docs/
    ├── PRODUCTIZATION.md                    # 产品化章程（见「文档落实」）
    └── BACKLOG.md                           # 遗留清单 12 条
```

平台仓根 README.md 的 starter 索引表同步加一行（自检第 4 步硬约定）。

## SPI 契约（3 接口 + 1 数据源注入点）

```java
package io.github.dengmeiluan.infra.spi;

public interface InfrastructureSecurityContext {
    Long currentUserId();                    // 当前登录用户 ID
    boolean hasPermission(String perm);      // infra:connection:config 等权限判定
    boolean validateToken(String token);     // WS 握手：合法性 + 黑名单 + 在线会话
}

public interface InfrastructureAuditLogger {
    void audit(String module, String action, Long userId,
               String detail, boolean success, String errorMsg);
}

public interface InfrastructureCache {
    Optional<String> get(String key);
    void put(String key, String value, Duration ttl);
    void evict(String key);
}
```

- **默认实现**：audit = no-op；cache = 内存 Map。宿主不配也能启动。
- **无默认**：`InfrastructureSecurityContext` 缺 Bean 启动即失败，报文给出修法
  （es-rebuild `EsStackContract` 同款「配错不静默」）。
- **数据源**：AutoConfiguration 注入宿主主 `DataSource`，自建 `infrastructureSqlSessionFactory`
  扫 `io.github.dengmeiluan.infra.**.mapper` + `classpath*:mapper/infrastructure/*.xml`，
  与宿主 MyBatis 互不干扰（quotehub `BrokerTradingDataSourceConfig` 的同构反向）。
- **审计口径变化**：controller 不再依赖宿主 AOP（quotehub `AuditLogAspect`）；
  starter 内 HTTP 与 WS 写操作统一显式调 `audit()`，成功失败都记录。

## HTTP / WS / 静态端点

- **HTTP**：controller 原样迁入 `web/`，路径不变 `/api/infrastructure/**`
  → 前端零 URL 变化；宿主现有 Security 链（JWT filter）继续生效；
  方法内权限校验改调 `hasPermission` SPI。
- **WS**：starter 注册自有 endpoint `/ws/infrastructure`，握手走 `validateToken` SPI；
  消息信封沿用 `type/title/content/data + requestId/action/payload` 结构
  （starter 内自有 message 类）。宿主原 `/ws/events` 不再承载本域流量。
- **静态页**：`/infrastructure-console/**` 由 jar 内 static 直出；宿主 Security 放行
  （页面无数据，数据接口仍受 JWT 保护）。

## 前端 console 形态

- 技术栈不变（React 19 + TS + AntD 6 + Zustand），~11,025 行原样迁入 `console/`，
  仅改三处：API 基址、WS 地址、壳布局。
- **壳**：自带轻量 shell（标题栏 + 内部路由），品牌不带 quotehub；
  主题变量复刻宿主 Islands Dark/Light 值，视觉无感。
- **集成**：宿主 quotehub 的 `componentMap` 原 key（如 `infrastructure/connections`）
  改指 ~15 行 `InfrastructureConsoleFrame` iframe 壳 → 菜单/权限/tab 体验零变化，零 DB 变更；
  同源 iframe，token 读 localStorage 同 key。
- **构建**：vite build 产物直出 `../src/main/resources/static/infrastructure-console/`，
  gitignore；maven package 含产物校验（es-rebuild antrun 同款）。
- **测试**：契约测试随迁 `console/tests/`，`cd console && node --test tests/*.test.ts`。

## 数据与 schema 归属

- starter 自有 Flyway bean：`locations=classpath:db/migration`，
  history 表 `infrastructure_schema_history`，`baselineOnMigrate=true` 兼容存量表；
  此后新增/改表只写 starter 迁移。
- quotehub 侧已有迁移文件不动（历史既成）；实施任务含表清单盘点 + baseline 版本核定
  （用 `scripts/db_tool.py` 实测）。
- 菜单/权限行不动；**quotehub 数据库零变更**。

## quotehub 侧改造与删除（先引入后删除，可回滚）

1. pom 引 `1.0.0.RELEASE` + 写 3 个 SPI adapter Bean + Security 放行
   → 全量测试验证行为等价。
2. 删除：后端 250 文件（service/infrastructure、controller、WS handler、vo/dto/entity/mapper、
   6 个 mapper XML）+ 前端 ~11,025 行（pages/infrastructure、api/infrastructure.ts、相关 tests）。
3. 全量回归 + 浏览器冒烟（连接中心/资源中心真实操作）。
4. 删码提交落在 `codex/infrastructure-ux-deepening` 分支（迁移基线本就含这 150 提交），
   随之一并合并。

## 业务语义清洗原则（通用化）

- 包名/类名/配置键中的 `quotehub` 字样一律泛化（根包 `io.github.dengmeiluan.infra`）。
- 权限标识 `infra:connection:view/config`、`infra:resource-locator:view/config` 本就通用，保留。
- provider 实现细节中的业务系统词汇（特定行情系统名等）保留为实现细节，不进 SPI/通用层。
- 实施时先盘点命中清单，逐项确认泛化映射，不一刀切重命名。

## 文档落实（目标/约束/产品化期望 → 本仓）

| 文档 | 内容 |
|---|---|
| 平台根 README 索引 | 加一行（目录/坐标/用途/状态） |
| starter README.md | 通用宿主接入指南：功能/架构/SPI/配置项全表/自检；quotehub 为首个接入示例 |
| starter AGENTS.md | AI 接入指南 + 自检步骤 + 常见错误表（es-rebuild 同款写法） |
| starter docs/PRODUCTIZATION.md | 产品化章程：下一步可达性最高原则（任何界面状态不允许死胡同、文案承诺必须真实）、文案诚实与兜底渲染分支审查（A2 教训：弹窗兜底掩盖功能从未可用）、HTTP 首查 + WS 协同协议、契约测试 + 元验证 + 双锁防回退惯例、浏览器验收方法论（MutationObserver 取证/环境限制声明）、滚动与表格布局规范、主题变量规范 |
| starter docs/BACKLOG.md | 遗留清单 12 条（P2 搜索超时假空态、P3 CANCELLED 标签、Task 6 缓存闸门、Task 3 PARTIAL 不刷新、Task 4 domainCode 丢失、Task 7 探活竞态、Task 8 request-id 守卫、Task 9 element.ref 警告、Task 12 快照槽位门槛、Task 14 三个记录项、B2 测试锁定缺口、经验沉淀两条），后续产品化会话直接接续 |
| 平台根 docs/superpowers/specs/ | 本设计 spec（随 git 跟踪） |

## 测试与验证锚点

- 迁移前后测试数不减：后端 **2315**、前端 **455**（契约测试随迁后口径：
  starter 后端测试 = 原 quotehub infrastructure 相关测试；quotehub 侧 = 2315 减去迁出数）。
- 三段验证：
  1. starter `mvn -o clean test` 绿 + 平台自检 4 步（构建过 / 核字节 BOOT-INF=0 / 类在 jar 里 / README 索引加行）
  2. quotehub 引依赖后 `mvn -o test` + `npm run build` 绿（行为等价，未删码）
  3. 删码后全量回归 + 浏览器冒烟（连接中心/资源中心真实操作）
- **发布依赖**：`mvn clean deploy` 推 nexus 需要凭据，该步由用户本机执行；
  本地验证先 `mvn install`。

## 已知风险

1. **Flyway 双 history**：quotehub 主库已有 `flyway_schema_history`；starter 独立
   `infrastructure_schema_history` baseline 版本必须实测核定，错配会在启动期重复执行 DDL。
2. **前端壳体验差**：iframe 壳若尺寸/滚动处理不当会出现双滚动条；沿用 quotehub 已有
   module-manager iframe 先例的处理方式，验收含 `window.scrollY === 0` 检查。
3. **WS 双连接**：迁移后宿主同时持有 `/ws/events`（其他域）与 `/ws/infrastructure`（本域）两条连接；
   console 内 socket 客户端随迁时需简化为只承载本域事件。
4. **provider 依赖裁决**：provider 客户端库（Kafka clients 等）在 starter 内 compile 声明，
   宿主几乎必然自带的栈（spring-web/mybatis/spring-boot）一律 provided（平台硬约定 6）。

## 非目标

- 不改任何领域逻辑、不做产品化新功能（那是后续会话的事；本次只做迁移 + 文档落实）。
- 不重写前端为 Vue3（保留 React 技术栈与全部契约测试资产）。
- 不动 quotehub 菜单/权限 DB 数据；不改 quotehub 对其他 starter 的依赖。
- 不建仓根聚合 pom / 共享 BOM（平台硬约定）。
- starter 不发 SNAPSHOT；`mvn clean deploy` 由用户执行。
