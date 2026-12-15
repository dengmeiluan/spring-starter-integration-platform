# infrastructure-spring-boot-starter

> ## ⚠ 2.0.0 破坏性变更（升级必读）
>
> 2.0.0 起检索底座迁 PolarDB `pg_search`（BM25）：连接与资源各一张检索投影表
> （`infra_connection_search_doc` / `infra_resource_search_doc`），检索+筛选+排序+分页+facets
> 一条 SQL 完成，LIKE 路径废弃。升级前必须逐项确认：
>
> 1. **检索底座强制 pg_search，启动探针 fail-fast**：启动期执行
>    `SELECT extversion FROM pg_extension WHERE extname='pg_search'`，扩展缺失即
>    `IllegalStateException` 启动失败（报文含修法指引，不留 pg_trgm 双路径）。
>    `infrastructure.flyway.enabled=false`（或 auto-ddl 关闭）时探针跳过。
> 2. **连接中心 list API 服务端分页新契约**：`records` 语义从全量列表变为**当前页**，
>    新增 `total`（筛选命中总数，分页前口径）与 `facets`
>    （environments/products/parseStatuses/credentialStatuses/architectures 五维 GROUP BY 计数）。
>    全量拉取后自行分页的旧客户端必须改为传 `pageNum/pageSize` 逐页拉取。
> 3. **六维筛选不下推**：regions/instances/namespaces/groups/accessModes/exportFormats
>    在投影表无对应列，不下推到 SQL；任一非空时响应 `warnings` 显式声明（不静默忽略）。
> 4. **`infrastructure.resource-catalog.memory-search-enabled` 开关移除**：投影是唯一检索路径，
>    投影维护链（Maintainer/MaintenanceService/BootstrapChecker）随 starter 无条件装配，无需配置；
>    升级后请从 yml 删除该键。
> 5. **升级前置（DBA/运维）**：在 infra PG 库执行 `CREATE EXTENSION pg_search;` 后重启；
>    Flyway V31 为配置内容索引尝试自动创建 `pg_trgm`；若迁移账号无扩展创建权限，需 DBA 执行
>    `CREATE EXTENSION pg_trgm;` 后重跑迁移。
>    表结构由 Flyway `infra-schema-pg/V5__search_doc_projection.sql`（建双投影表 + BM25/B-tree
>    索引 + 存量幂等回填）与 `V6__drop_dead_logical_group_search_index.sql`（清理退役索引）
>    自动迁移；存量数据迁移内回填完成，无需人工导数据。

基础设施**连接中心 + 资源目录**一体化 starter：多 provider 连接探活 / 连接诊断 / 任务进度推送，
以及基础设施资源的登记 / 扫描 / 目录定位。内嵌独立构建的 React console，构建产物随 jar 分发。

- 坐标：`io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE`
- 编译基线：Java 21，parent `org.springframework.boot:spring-boot-starter-parent:3.4.13`（Maven Central，公共可构建）
- AI 接入指南：[AGENTS.md](AGENTS.md)

## 功能简介

**连接中心**（console 页 `#/connections`）

- 多 provider 连接来源：Nacos 配置（`*_conn.properties/yaml/json` 解析登记）、自建 RocketMQ 集群登记等
- 只读探活与连接诊断（数据库 / Elasticsearch / Kafka / Milvus / RabbitMQ / Redis / RocketMQ），验证历史留痕
- 秘钥受控 reveal / copy（时限 + 逐次审计），Redis Key 探活，批量导出（预检 + 确认 token + zip）
- 长任务（列表刷新 / 只读验证 / 来源刷新）走 WebSocket 推送进度，终态四态区分
  （COMPLETED / PARTIAL / FAILED / CANCELLED）

**资源中心**（console 页 `#/resource-locator`）

- 资源目录登记与周期扫描：阿里云盘点（RDS / PolarDB / Kafka / RocketMQ(ons) / ES / Redis）、
  Nacos 目录源、自建 RocketMQ 集群
- 目录定位：关键词搜索 / 搜索建议（suggest）/ 目录统计 / 资源详情 / 表元数据 / 云控制台跳转链接
- 生产环境默认停用，由 `resource-catalog.production-*` 系列闸门显式开放（见配置项全表）

## 架构

```
┌───────────────────────────────────────────────────────────────┐
│ console/   内嵌 React 19 + AntD 6 控制台（vite 构建，          │
│            产物直出 static/infrastructure-console/ 随 jar 分发）│
├───────────────────────────────────────────────────────────────┤
│ web/       HTTP 端点（2 controller + 异常 Advice）+ WS 端点    │
├───────────────────────────────────────────────────────────────┤
│ core/      连接中心领域服务（探活/验证/导出/快照/审计）        │
│ catalog/   资源目录领域（登记/搜索/扫描协调/进度模型）         │
│ provider/  来源接入（阿里云盘点 / Nacos / 自建 RocketMQ）      │
│ scanner/   各产品资源扫描器（结构快照采集）                    │
│ parser/ · link/ · registry/ · security/（解析/链接/能力/凭据） │
├───────────────────────────────────────────────────────────────┤
│ spi/       宿主适配点（5 接口 + 3 默认实现 + 2 值对象）        │
│ config/    自动配置 / SPI 守卫 / MyBatis / Flyway / 属性绑定   │
└───────────────────────────────────────────────────────────────┘
```

各层一句话职责：

| 层 | 职责 |
|---|---|
| `spi/` | 宿主与 starter 之间的全部耦合点：安全上下文、审计落库、审计增强、短时缓存、错误码提取 |
| `core/` | 连接中心核心服务：列表、探活、验证、导出、快照发布、审计事件构造 |
| `catalog/` | 资源目录核心服务：登记、查询定位、扫描编排、进度与终态模型 |
| `provider/` | 连接/目录来源接入：阿里云云资源盘点、Nacos 来源、自建 RocketMQ 登记 |
| `web/` | HTTP/WS 端点与统一异常 Advice；JSON 契约形状与权限注解所在层 |
| `console/` | 内嵌控制台前端（React），`console/tests/` 为 node:test 契约测试 |

持久层：独立 `SqlSessionFactory`（Bean 名 `infrastructureSqlSessionFactory`），注入宿主主
`DataSource`（依赖宿主 `@Primary` 语义）；mapper 位于 `classpath*:mapper/infrastructure/*.xml`，
不污染宿主 MyBatis 配置（`@AutoConfigureAfter` 宿主 `MybatisAutoConfiguration`，防抢跑抑制）。

## 宿主接入（四步）

### 第 1 步：引依赖 + 自备栈

```xml
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>3.0.0.RELEASE</version>
</dependency>
```

按平台约定（仓根 CONTRIBUTING 约定 6），宿主必带栈一律 `provided`——**只引 starter 不够**，
核心栈按下表自备（版本为 starter 编译期钉定值，最终版本决定权在宿主）：

| 依赖 | 编译期钉定版本 | 用途 |
|---|---|---|
| `org.mybatis.spring.boot:mybatis-spring-boot-starter` | 3.0.5 | 目录 / 快照 / 审计表的 MyBatis 持久层 |
| `org.springframework.boot:spring-boot-starter-websocket` | BOM 仲裁 | WS 进度推送通道（宿主另需 `@EnableWebSocket`） |
| `org.flywaydb:flyway-core` | BOM 仲裁 | starter 表结构迁移；缺席不炸启动，仅 WARN 降级（不建表） |
| `org.flywaydb:flyway-database-postgresql` | BOM 仲裁 | Flyway 10 的 PostgreSQL 数据库插件，Boot 3.4 / Java 21 必须与 `flyway-core` 同版本 |
| `com.mysql:mysql-connector-j` | 8.0.33 | 数据库扫描器（经 java.sql 标准 API 使用） |
| `org.apache.kafka:kafka-clients` | 3.1.2 | Kafka 只读探活与目录扫描 |

按启用能力再自备（同为 `provided`）：

| 依赖 | 编译期钉定版本 | 何时需要 |
|---|---|---|
| `io.lettuce:lettuce-core` | BOM 仲裁 | Redis 探活 / Redis Key 探活；宿主提供 Redis 时由 Boot BOM 决定版本 |
| `org.apache.rocketmq:rocketmq-tools` | 4.9.8 | RocketMQ 只读探针 |
| `com.alibaba.nacos:nacos-client` | 2.1.0 | Nacos 目录源 / 数据面 |
| `com.aliyun:mse20190531` | 7.24.0 | 阿里云 MSE Nacos 网关、云资源盘点 |
| `com.aliyun:rds20140815` / `polardb20170801` / `alikafka20190916` / `ons20190214` / `elasticsearch20170613` / `r_kvstore20150101` | 10.3.2 / 5.8.0 / 1.11.0 / 2.0.2 / 3.0.3 / 5.0.0 | 阿里云各产品盘点网关 |
| `com.fasterxml.jackson.dataformat:jackson-dataformat-yaml` | BOM 仲裁 | Nacos 配置文档解析 |

`jakarta.validation-api` 与 `spring-security-core` 亦为 provided，版本由 Spring Boot 3.4 BOM 仲裁，
宿主 web / 安全栈自然带入即可。Lettuce 与 Jakarta Validation 也交由 BOM 管理，宿主只需提供对应能力。

> `spring-boot-starter-web` 是 **compile**（有意的例外）：starter 自带 controller，若 provided
> 而宿主漏配 web 栈，端点会**静默缺失**；compile 保证引入即暴露端点。

### 第 2 步：实现 `InfrastructureSecurityContext`（必须）

starter 启动时由 `InfrastructureSpiGuard` 检查该 Bean，**缺失即启动失败**，报文即修法：

```
java.lang.IllegalStateException: [Infrastructure] 缺少 SPI 实现 Bean：
io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext。
请宿主提供实现（见 README「宿主接入」），或置 infrastructure.enabled=false。
```

```java
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.stereotype.Component;

@Component
public class HostInfrastructureSecurityContext implements InfrastructureSecurityContext {

    @Override
    public InfraUser currentUser() {
        // HTTP 链路：从宿主安全上下文取当前用户；未登录返回 null
        return null;
    }

    @Override
    public InfraUser authenticateToken(String token) {
        // WS 链路：校验 token 合法性（含黑名单/在线会话），有效返回用户，无效返回 null。
        // 调用频次 = 握手一次 + 每条业务消息一次——实现必须廉价：
        // JWT 本地解析 + 缓存化黑名单查询，避免每条消息产生全库往返。
        return null;
    }
}
```

`InfraUser(Long id, String username, Set<String> permissions)`：permissions 为宿主权限串全集。
starter 一共消费 **13 个**权限串，宿主需将它们全部纳入角色授权体系——
漏授不会报错，只会让对应页面/动作变成「无权限」死页（2026-11-16 实测：漏授
`infra:mcp:overview` 时 MCP 工具面只剩一行红字提示）：

| 权限串 | 控制面 |
|---|---|
| `infra:connection:view` | 连接中心只读（列表 / 历史 / Redis 探活 / WS REFRESH、CANCEL_JOB） |
| `infra:connection:config` | 连接中心写（秘钥 reveal/copy、导出、WS VERIFY、EXPORT_PREFLIGHT） |
| `infra:connection:refresh` | 连接刷新（触发全量刷新 / 单连接刷新、MCP `infra_connections` 的 `refresh`） |
| `infra:connection:export-production` | **2026-11-24 新增**：DBX 生产导出（含生产行的全量导出 / 控制台 OAuth 授权与票据换取）。只授超级管理员——没有它，`scope=all` 只会在无生产行时放行；`scope=non-production` 不受影响 |
| `infra:resource-locator:view` | 资源中心只读（搜索 / 详情 / 元数据 / 跳转链接） |
| `infra:resource-locator:config` | 资源中心写（verify / live-search / refresh / refresh-all、WS RESOURCE_REFRESH） |
| `infra:resource-locator:refresh` | 资源刷新（WS `RESOURCE_REFRESH` 的刷新动作） |
| `infra:config:view` | 服务配置中心只读（命名空间 / Data ID 列表 / 配置原文、MCP `infra_config_center` 的 11 个只读 action） |
| `infra:config:write` | 服务配置中心写（console 编辑器受控发布 `POST /api/infrastructure/config-center/publish`，带 ETag 乐观锁——409 拒绝覆盖他人变更；生产命名空间默认禁发。2026-11-21 波10 起兼管删除 `POST .../delete` 与 MCP `delete-config`——删除回执带被删内容 MD5 供对账，生产默认拒删是**独立开关** `allow-delete-production`，与发布开关互不代开） |
| `infra:mcp:overview` | MCP 工具面与密钥台账（只读查看有哪些工具 / key / 调用预览、`GET /api/infrastructure/mcp/keys` 与 `/calls`、取回明文；**看配置面 ≠ 能用 MCP 写**） |
| `infra:mcp:key:issue` | **P1 新增**：签发 / 轮换 / 原地改配额（`POST /keys`、`PUT /keys/{id}`、`POST /keys/{id}/rotate`） |
| `infra:mcp:key:revoke` | **P1 新增**：撤销（`POST /keys/{id}/revoke`）。刻意与签发分开——能发不能撤，事故时无人能止血 |
| `infra:mcp:key:manage-all` | **P1 新增**：跨用户可见 / 代签（宿主 ADMIN 的投影）。角色档位（VIEWER/OPERATOR/ADMIN）由这三枚权限串推导，见 `McpKeyRole` |

> 建议同步实现 `InfrastructureAuditEnrichment` SPI（默认行为与语义见「SPI 语义」表）：
> 无适配器时审计增强静默缺位（仅启动期一行 WARN），平台链接等写操作的审计增强
> （spec 决策 D7）可能落空而无人察觉。

### 第 3 步：Security 放行 + `@EnableWebSocket`

- 放行 `/infrastructure-console/**`：console 静态页（数据接口仍受宿主登录态保护）
- 放行 `/ws/infrastructure`：握手鉴权由 starter 经 SPI 自行完成（token query 参数）
- 宿主主配置标注 `@EnableWebSocket`：starter 的 `InfrastructureWebSocketConfig` 只注册 handler，
  不重复标注

```java
// Spring Security 6.x / Boot 3.4 写法
http.authorizeHttpRequests(auth -> auth
        .requestMatchers("/ws/infrastructure", "/infrastructure-console/**").permitAll());
```



### 第 4 步：console 会话约定（token 从哪来）

console 前端**固定**从 localStorage 的 zustand persist key `quote-hub-admin-auth` 读 token
（锚点：`console/src/store/auth.ts`），存储 JSON 形如：

```json
{"state":{"token":"<JWT>"},"version":0}
```

HTTP 请求拦截器（`console/src/api/request.ts`，加 `Authorization: Bearer`）与 WS 握手
（`console/src/socket/infraSocket.ts`，token 拼 query 参数）都依赖这份存储，
**没有任何备选注入机制**（不支持 URL token 参数 / 可配置 key）。

- **quotehub 门户接入**：零配置——console 以同源 iframe 嵌入门户，共享 localStorage 且
  key 相同，直接复用门户已登录会话。
- **其他宿主接入**：门户需在**同源**下向 localStorage 写入同 key、同结构的 JSON，
  否则 console 拿不到 token。
- **缺失时症状**：console 页面能打开，但数据接口全部 401、WS 握手即以
  `POLICY_VIOLATION` 断开——这不是端点缺失，是宿主会话未注入。

> 长期解法（console 支持可配置 key / URL token 参数注入）跟踪于
> console 会话与宿主登录态去耦的既有决议（原遗留清单已清偿完毕，条目随 2.0.100 清档）。

## 配置项全表（前缀 `infrastructure`）

历史前缀 `quotehub.infrastructure` 已改名为 `infrastructure`（迁移自 quotehub）。

### 总开关与迁移（`InfrastructureProperties`）

| 键 | 默认值 | 含义 |
|---|---|---|
| `infrastructure.enabled` | `true`（自动配置闸门 `matchIfMissing=true`） | 总开关。与业务属性类**同键双绑**（业务侧默认 `false`）：不显式配置时端点装配但业务闸门关闭，业务调用返回「基础设施连接功能未启用」。切换期置 `false`：端点 / WS / 迁移 / 守卫全部不注册 |
| `infrastructure.flyway.enabled` | `true` | 是否执行 starter 表结构迁移 |
| `infrastructure.flyway.locations` | `classpath:infra-schema-pg` | 迁移脚本位置（1.0.17 起默认 PG 方言目录，V1-V6；旧 `infra-schema/` MySQL 方言目录废弃保留，不再被默认执行）。**不得改到 `classpath:db/migration` 下**：宿主 flyway locations 递归扫描子目录会撞 history。单值，不支持逗号分隔多路径 |
| `infrastructure.flyway.table` | `infrastructure_schema_history` | starter 独立 history 表，与宿主 history 隔离 |
| `infrastructure.flyway.baseline-version` | `0` | 基线版本（1.0.17 切 PG 后版本序自 V1 起，baseline 0 保证 V1 不被基线跳过；MySQL 时代为 1，因彼时 V1 归宿主迁移） |
| `infrastructure.flyway.baseline-on-migrate` | `true` | 非空库自动基线 |

### 业务键（`InfrastructureModuleProperties`）

| 键 | 默认值 | 含义 |
|---|---|---|
| `infrastructure.regions` | `[]` | region 白名单（空 = fail-closed） |
| `infrastructure.instances` | `[]` | 实例白名单 |
| `infrastructure.namespaces` | `[dev, qa, uat]` | 命名空间白名单 |
| `infrastructure.groups` | `[public]` | 分组白名单（支持 `*` 通配） |
| `infrastructure.cache-seconds` | `300` | 列表 / 目录短时缓存 TTL（秒） |
| `infrastructure.reveal-seconds` | `30` | 秘钥 reveal 有效秒数 |
| `infrastructure.page-size` | `100` | 列表页大小 |
| `infrastructure.request-timeout-seconds` | `10` | 来源请求超时 |
| `infrastructure.nacos-data-plane-instances.<name>.*` | `{}` | Nacos 数据面实例登记（environment / provider-type / region-id / instance-id / server-address / namespace-ids / groups 等）；启动期经 `AliyunCredentialDomain.forEnvironment` 校验，非法登记**启动失败** |
| `infrastructure.export.max-records` | `1000` | 导出最大记录数 |
| `infrastructure.export.max-bytes` | `10485760` | 导出最大字节（10MB） |
| `infrastructure.jobs.max-jobs` | `200` | 在途任务注册表上限 |
| `infrastructure.jobs.retention-seconds` | `300` | 终态任务保留秒数 |
| `infrastructure.verification.max-concurrency` | `2` | 验证并发度 |
| `infrastructure.verification.connect-timeout-seconds` | `3` | 验证连接超时 |
| `infrastructure.verification.operation-timeout-seconds` | `5` | 验证操作超时 |
| `infrastructure.verification.max-selected-records` | `100` | 单次验证最大选中数 |
| `infrastructure.verification.audit.reuse-hours` | `24` | 验证审计复用窗口（合法区间 1–168） |
| `infrastructure.verification.audit.retention-days` | `90` | 验证审计保留天数（1–365） |
| `infrastructure.verification.audit.cleanup-batch-size` | `500` | 审计清理批量（1–5000） |
| `infrastructure.connection-snapshot.enabled` | `false` | 连接快照周期刷新开关 |
| `infrastructure.connection-snapshot.refresh-initial-delay-millis` | `60000` | 首次刷新延迟（10s–30min，越界启动失败） |
| `infrastructure.connection-snapshot.refresh-fixed-delay-millis` | `3600000` | 刷新间隔（5min–24h） |
| `infrastructure.snapshots.keep-latest-snapshots` | `50` | 每连接保留快照数（1–1000） |
| `infrastructure.snapshots.keep-structure-versions` | `2` | 结构版本保留数（1–10） |
| `infrastructure.snapshots.cleanup-batch-size` | `500` | 快照清理批量（1–5000） |
| `infrastructure.resource-catalog.enabled` | `false` | 资源目录总开关 |
| `infrastructure.resource-catalog.production-enabled` | `false` | 生产环境目录开关 |
| `infrastructure.resource-catalog.production-products` | `[RDS, POLARDB]` | 生产开放产品白名单 |
| `infrastructure.resource-catalog.production-deep-scan-products` | `[]` | 生产深扫描产品 |
| `infrastructure.resource-catalog.production-observation-enabled` | `false` | 生产只读观测开关（**starter 默认关**，公共库不替宿主决定扫客户生产；宿主如 quotehub 已开，只放行元数据读，生产写仍被独立护栏硬禁） |
| `infrastructure.resource-catalog.production-observation-products` | `[]` | 生产只读观测产品白名单（如 `[KAFKA, ELASTICSEARCH, MYSQL, NACOS]`）；**空 = 一个都不观测**（fail-closed）。列了就启用该产品的深扫：topic/消费组/索引/表 |
| `infrastructure.resource-catalog.aliyun-regions` | `[]` | 阿里云盘点 region 列表 |
| `infrastructure.resource-catalog.aliyun-sources` | `{}` | 阿里云目录源登记 |
| `infrastructure.resource-catalog.nacos-sources` | `{}` | Nacos 目录源登记 |
| `infrastructure.resource-catalog.source-priority` | `{}` | 来源合并优先级（`source_key` → 数字，小者先命中；未配置按授权顺序 ×10） |
| `infrastructure.resource-catalog.source-match-rules` | `{}` | **匹配规则自定义**（`source_key` → `{fields, keyword-mode, enabled, conditions}`）。字段必须在检索投影口径内（`resourceName` / `logicalResourceName` / `parentPath`），配错**启动即失败**并给出可用字段清单。详见 [docs/SPI-CONTRACT.md](../docs/SPI-CONTRACT.md) §3.1 |
| `infrastructure.resource-catalog.scan-fixed-delay-millis` | `300000` | 周期扫描间隔（@Scheduled 占位） |
| `infrastructure.resource-catalog.scan-initial-delay-millis` | `0` | 首轮扫描延迟（1.0.8）：默认启动即扫；调试栈可调大跳过首轮，避免与手动验证互抢线程池 |
| `infrastructure.resource-catalog.scan-timeout-seconds` | `30` | 扫描总超时 |
| `infrastructure.resource-catalog.per-source-timeout-seconds` | `5` | 单来源超时 |
| `infrastructure.resource-catalog.max-concurrent-sources` | `4` | 扫描并发来源数 |
| `infrastructure.resource-catalog.max-live-search-sources` | `20` | 实时搜索最大来源数 |
| `infrastructure.resource-catalog.max-search-groups` | `1000000` | 搜索分组上限 |
| `infrastructure.resource-catalog.max-resources-per-source` | `10000` | 单来源资源上限 |
| `infrastructure.resource-catalog.memory-search-enabled` | （已移除） | 2.0.0 起移除：投影（`infra_resource_search_doc`）是唯一检索路径，投影维护链（Maintainer/MaintenanceService/BootstrapChecker）随 starter 无条件装配，无需配置。历史版本默认 `false`，漏配会导致投影永不维护、搜索恒空，故删除 |
| `infrastructure.resource-catalog.memory-search-max-groups` | `200000` | 内存快照行数上限：超出拒载（防逻辑组暴涨压堆；快照仅维护链与批量选择使用，检索已走投影表） |
| `infrastructure.resource-catalog.scan-backoff-max-seconds` | `3600` | 扫描失败指数退避封顶秒数（5min 起 2 的幂至此封顶；成功即归零） |
| `infrastructure.resource-catalog.scan-source-budget-seconds` | `600` | 单来源扫描时长预算：超出中断记 PARTIAL（已收资源保留入库） |
| `infrastructure.resource-catalog.source-retire-enabled` | `true` | 登记对账总开关：每轮发现成功后退役「本轮未发现」的孤儿登记/状态行（源键随 Nacos 变更后不再永久展示为 FAILED）；发现失败/部分/空集时一律不动 |
| `infrastructure.resource-catalog.source-retire-after-seconds` | `21600` | 孤儿登记行年龄阈值（秒，范围 600–604800）；`update_time` 未过龄的行不会被退役，防止瞬时发现抖动误删 |
| `infrastructure.resource-catalog.detail-panel-cache-seconds` | `15` | MCP `detail-panels` 的服务端复用窗口（秒，0 = 关闭、每次实时读中间件）。该动作为实时读 Kafka/Redis/ES，生产实测 1.2–1.3s；此窗口让并发轮询同一资源的多个 agent 只付一次中间件代价。必须小于 provider 下发的 `ttlSeconds`（60s）；缓存键含权限作用域指纹，不跨 key 共享；失败不缓存 |
| `infrastructure.platform-link.secret-key` | 空 | 平台链接凭据 AES-GCM 密钥材料；未配置时涉密写/reveal 诚实报 `PLATFORM_LINK_SECRET_NOT_CONFIGURED`（`@ToString.Exclude` 不回显） |
| `infrastructure.platform-link.reveal-seconds` | `30` | 平台链接密码 reveal 有效秒数 |

> `platform-link.secret-key` 请使用高熵随机材料生成（如 `openssl rand -base64 32`），
> 不要用低熵短口令——GCM tag 可被持库攻击者当作离线验证预言机。

### 其他键

| 键 | 默认值 | 含义 |
|---|---|---|
| `infrastructure.audit.hmac-key` | 空 | 审计摘要 HMAC 键（`InfrastructureAuditProperties`，toString 不回显密钥） |
| `infrastructure.credential-domains.test.*` / `infrastructure.credential-domains.prod.*` | 未配置 | 阿里云凭据域（`enabled` / `access-key-id` / `access-key-secret`），`InfrastructureAliyunCredentialProperties` |
| `infrastructure.self-hosted-rocket-mq.*` | `enabled=false` | 自建 RocketMQ 集群登记（`username` / `password` / `clusters`），`SelfHostedRocketMqProperties` |
| `infrastructure.proof-ttl-hours` | `24` | 权限证明 TTL（`@Value` 占位，`InfrastructureSqlCatalogPermissionProofEvaluator`） |

### 服务配置中心（Nacos 配置文件浏览）

| 键 | 默认值 | 含义 |
|---|---|---|
| `infrastructure.config-center.enabled` | `false` | 总开关；关闭时无端点、无 MCP 动作 |
| `infrastructure.config-center.scope` | `ALL` | 命名空间可见范围：`REGISTERED` 只暴露登记项；`ALL` 自动发现全部（响应带 `scope=ALL`）。默认 `ALL`（2026-11-13 用户确认，与 `InfrastructureConfigCenterProperties#scope` 代码实况一致） |
| `infrastructure.config-center.namespaces` | `[]` | `scope=REGISTERED` 时的登记表（`namespace-id` / `namespace-name` / `environment`）；启用了却没登记会**启动失败** |
| `infrastructure.config-center.groups` | `[]` | 可选：限制可见分组；空=该命名空间全部分组 |
| `infrastructure.config-center.max-content-chars` | `524288` | 单份原文截断阈值（字符），超过则 `truncated=true` |

> 与连接中心是**两个入口**：连接中心把配置解析成连接（解析不了就丢），
> 配置中心直通原文（任何 Data ID 都必须能看）。权限点也是分开的：`infra:config:view`。

### MCP 外部接入（`infrastructure.mcp`，`McpProperties`）

MCP 默认关闭（fail-closed）。P1 起 key 可以在面板里按登录人实时签发，yml 的 `keys`
降级为 **bootstrap key**（认证先查 store、未命中才回落 yml；yml key 不受配额约束，
但仍受写门禁与生产写禁令约束）。

| 键 | 默认值 | 含义 |
|---|---|---|
| `infrastructure.connection-export.enabled` | `false` | **2026-11-24**：生产导出总开关。false = 含生产行的 DBX 导出一律 403（测试域导出不限），fail-closed |
| `infrastructure.connection-export.allowed-cidrs` | `[]` | 生产导出允许来源网段（IPv4/IPv6 CIDR 或精确 IP）；空 = 全拒。应与运行服务器同网段 |
| `infrastructure.connection-export.trust-forwarded-for` | `false` | 是否采信 `X-Forwarded-For` 首跳；仅可信反代之后才开（默认直连地址） |
| `infrastructure.connection-export.require-signature` | `false` | 机器调用方必须 RSA 签名（SHA256withRSA，`X-Infra-Export-*` 头）；浏览器 OAuth 票据路径不受影响 |
| `infrastructure.connection-export.trusted-keys` | `{}` | keyId → Base64(DER)/PEM 公钥；配合 `POST /connections/dbx-config/partners` 签发的密钥使用 |
| `infrastructure.connection-export.allow-partner-key-generation` | `false` | 是否允许超管为指定服务器签发 RSA 密钥对（私钥只回一次，本机只存公钥） |
| `infrastructure.connection-export.allow-mcp-production-export` | `false` | MCP `dbx-config` 是否允许超管 key 直接导出生产行；默认只出测试域（`omittedProduction` 如实计数） |
| `infrastructure.mcp.enabled` | `false` | 总开关；关闭时端点、密钥面板、存储组件全部不装配 |
| `infrastructure.mcp.path` | `/mcp` | JSON-RPC 端点路径（宿主同时引入别的 MCP starter 时必须改，否则 Spring MVC 报 Ambiguous mapping） |
| `infrastructure.mcp.server-name` | `infrastructure-console` | 发现信息里的服务名 |
| `infrastructure.mcp.server-version` | `3.0.0.RELEASE`（未配置时读取 jar `Implementation-Version`） | 发现信息里的版本 |
| `infrastructure.mcp.keys[]` | `[]` | bootstrap key（`name` / `token` / `permissions[]` / `allow-write` + 凭据口径三件套 `credential-scope` / `field-allowlist[]` / `namespaces[]`，2026-11-22 起）。**不受配额约束**，用于「升级那一刻还没有 store key」的过渡与应急；三件套任一非法 → WARN 后整把回落 `meta` 最严档（不炸启动，裁决理由见 docs/MCP.md §2） |
| `infrastructure.mcp.key-encryption-key` | 空 | key 明文回显用的主密钥（AES-256-GCM 派生源）。**留空 = 进程内随机 + WARN：重启后旧密文不可解**（取回返回 409 `MCP_KEY_SECRET_UNREADABLE`，只能轮换重签）。建议 `${INFRA_MCP_KEY_ENCRYPTION_KEY}` 注入 |
| `infrastructure.mcp.audit-retention-days` | `30` | 调用审计保留天数，**最小 7**（低于 7 夹到 7 **并 WARN**——事故复盘期不够等于没留）。prune 每小时最多一次，由下一次请求顺带判定（**不起后台线程**，避免与宿主调度器抢配置） |
| `infrastructure.mcp.max-keys-per-owner` | `10` | 每个 owner 的活跃 key 上限（不含已撤销/已过期），超限 429 `MCP_KEY_LIMIT` |
| `infrastructure.mcp.admin-max-keys-per-owner` | `100` | 持 `infra:mcp:key:manage-all` 的身份的活跃 key 上限 |

```yaml
# 面板签发 key 的最小可用配置：开关 + 固定主密钥（key 本身不再需要写在 yml 里）
infrastructure:
  mcp:
    enabled: true
    # 留空会 WARN 并用进程内随机主密钥：重启后已签发 key 的明文将无法取回（认证不受影响）
    key-encryption-key: ${INFRA_MCP_KEY_ENCRYPTION_KEY:}
    audit-retention-days: 30          # 最小 7
    max-keys-per-owner: 10            # 普通身份活跃 key 上限
    admin-max-keys-per-owner: 100     # manage-all 身份的上限
    # 只保留一把应急 bootstrap key：面板/数据库都不可用时的最后入口
    keys:
      - name: bootstrap-break-glass
        token: ${INFRA_MCP_BOOTSTRAP_TOKEN:}
        permissions: [infra:resource-locator:view]
        allow-write: false
        # yml key 也支持凭据口径三件套（留空 = 不限制，break-glass 通常留空）：
        #   credential-scope: full|endpoint-account|endpoint|meta   # 四档粗裁，默认 full
        #   field-allowlist: [url, host, ...]      # 字段级白名单（词汇表同 McpKeyFieldCatalog）
        #   namespaces: [ns-order]                 # 命名空间作用域（仅约束连接/配置两面）
        # 任一非法不炸启动：WARN 后整把回落 meta 最严档（配错给 full 是静默放大），
        # 详见 docs/MCP.md §2。
```

**存储选档（启动日志可见）**：宿主主 `DataSource` 可用 → `jdbc`（表 `infra_mcp_key`，
启动期 `CREATE TABLE IF NOT EXISTS` 幂等建表，**不依赖宿主 Flyway**）；否则 `memory`
（进程重启后已签发 key 全部失效，多实例请提供 DataSource 或替换 `McpKeyStore` Bean）。
限流计数为**每实例独立**（显式部署边界，不伪装成分布式配额）。

## 端点清单

所有 HTTP 响应均带 `Cache-Control: no-store`（controller 显式设置 +
`InfrastructureNoStoreFilter` 对 `/api/infrastructure/**` 兜底）。

### HTTP：连接中心 `/api/infrastructure/connections`

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | （根路径） | `infra:connection:view` | 连接列表；2.0.0 服务端分页新契约：`records` 当前页 + `total` 筛选命中总数 + `facets` 五维计数 + `warnings`（六维筛选不下推声明，见文首破坏性变更） |
| POST | `/refresh` | view | 同步刷新列表 |
| GET | `/{connectionId}/verification-history` | view | 验证历史 |
| POST | `/{connectionId}/secret/reveal` | config | 秘钥受控揭示 |
| POST | `/{connectionId}/secret/copy` | config | 秘钥受控复制 |
| POST | `/{connectionId}/redis-key/probe` | view | Redis Key 探活 |
| POST | `/export`（produces `application/zip`） | config | 批量导出（预检 + 确认 token） |

### HTTP：资源中心 `/api/infrastructure/resource-locator`

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/options` | `infra:resource-locator:view` | 筛选项 |
| GET | `/search` | view | 目录搜索（分页）；1.0.10 起支持 `parentPath` 精确过滤（「库包含表」场景，与内存引擎/SQL 双路径同语义）；`keywordMode=contains`（默认）为**多重 LIKE**：空格/`_`/`-` 作词分隔，每个词子串 AND（`iss_rate` 命中 `iss_fee_rate`），`-` 不是否定；`glob`/`regex` 走 pg_search 通配/正则，`~` 前缀走 BM25 容错。**性能**：子串 `ILIKE` 为顺序扫，QA 4.8 万行实测 32–37ms；投影估算 ≥20 万行且 `search_text` 无 trgm GIN 时，启动期会打可执行 DDL 告警（`CREATE EXTENSION IF NOT EXISTS pg_trgm;` + `CREATE INDEX CONCURRENTLY … USING gin (search_text gin_trgm_ops);`，大表不在启动事务内建） |
| GET | `/suggest` | view | 搜索建议 |
| GET | `/catalog-stats` | view | 目录统计 |
| GET | `/{resourceKey}` | view | 资源详情（capabilities 含动作能力位 + 1.0.7 起 definitionKind 定义能力位：TOPIC_CONFIG/INDEX_MAPPING/null，前端据此渲染定义 Tab） |
| GET | `/{resourceKey}/table-metadata` | view | 表元数据（1.0.5 起含 DDL：MySQL SHOW CREATE 直通 / PG catalog 六段拼装，段级降级） |
| GET | `/{resourceKey}/topic-config` | view | KAFKA TOPIC 配置定义（describeConfigs 白名单项，1.0.5） |
| GET | `/{resourceKey}/index-mapping` | view | ES 索引 mapping 原文（1.0.5） |
| POST | `/verify` | view + config | 只读验证 |
| POST | `/live-search` | view + config | 实时搜索 |
| POST | `/refresh` | view + config | 范围刷新 |
| POST | `/refresh-all` | view + config | 全量刷新（异步受理，进度走 WS / 轮询） |
| POST | `/console-link` | view | 云控制台跳转链接 |

### HTTP：服务配置中心 `/api/infrastructure/config-center`

仅当 `infrastructure.config-center.enabled=true` 时装配。读路径全部 `GET`、写路径 `POST`，全部 `no-store`。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/namespaces` | `infra:config:view` | 可见命名空间（每条带 `scope=REGISTERED\|ALL`、`configCount`；计数不可得为 -1，不是 0） |
| GET | `/namespace-counts` | view | 一次返回 `namespaceId → configCount`（服务端 4 路并发 + 800ms 总预算 + 60s 缓存，2026-11-23 v3.2）。不可得项 -1；前端用它取代逐空间 `pageSize=1` 的 N 次往返 |
| GET | `/configs?namespaceId&group&keyword&pageNum&pageSize` | view | Data ID 列表（分页；`pageSize` 上限 200） |
| GET | `/config?namespaceId&group&dataId` | view | 单份配置原文（超阈值 `truncated=true`） |
| GET | `/diff?leftNamespaceId&leftGroup&leftDataId&rightNamespaceId&rightGroup&rightDataId` | view | 跨环境对比；`rightDataId` 可空＝自动配对（同名 → 去环境前后缀）。**`paired=false` 表示没配上对，不是「无差异」** |
| POST | `/delete` | view **AND** `infra:config:write` | 删除一份配置（2026-11-21 波10 DELETE 链，与 `POST /publish` 对称）。body `{namespaceId, group, dataId, expectedMd5?}`；`expectedMd5`=想删版本的内容 MD5（可空=无锁删除），不符 → `DELETE_CONFLICT` 409；删后服务端回读校验，没删掉 → `DELETE_REJECTED` 502。生产命名空间默认拒删（`DELETE` 独立开关 `infrastructure.config-center.allow-delete-production`，默认 false）；public 命名空间无条件拒删（`PUBLIC_WRITE_FORBIDDEN` 403，删除就是写入、红线一体） |

**失败语义（三者不可混同，任一被渲染成空列表都是事故）**：

| reasonCode | 含义 | HTTP |
|---|---|---|
| `NAMESPACE_NOT_VISIBLE` | 命名空间不存在**或**存在但未登记（两者同一个码，不泄露存在性） | 404 |
| `DATA_PLANE_TIMEOUT` | 数据面超时——页面必须给可重试失败态，绝不能显示「没有配置」 | 504 |
| `CONFIG_NOT_FOUND` | 单份配置读不到 | 404 |

> 审计串只记 命名空间 / 分组 / Data ID（长 Data ID 走摘要），**绝不带原文**。

### HTTP：平台链接 `/api/infrastructure/platform-links`

团队共享的公司内部平台跳转目录（hermes / loki / 代码扫描等手动登记，与 Provider 扫描数据域无关）。建表由内置 Flyway `V3__platform_link.sql` 自动完成（仅 `infrastructure.flyway.enabled=false`（或未带 flyway-core）的宿主需手工建表，样例即仓内该迁移脚本）；宿主菜单登记 `{ctx}/infrastructure-console/index.html#/platform-links` 入口即完成前端接入，权限点复用资源中心两枚、零新增。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | （根路径） | `infra:resource-locator:view` | 全量列表（绝不含密文，仅 `hasSecret` 布尔位） |
| POST | （根路径） | `infra:resource-locator:config` | 新增；password 明文仅在请求体，AES-GCM 加密落库 |
| PUT | `/{id}` | config | 更新；password 缺省=不改动、空串=清除、非空=重设 |
| DELETE | `/{id}` | config | 逻辑删除 |
| POST | `/{id}/secret/reveal` | config | 解密揭示密码（TTL=`platform-link.reveal-seconds`，逐次审计） |
| POST | `/{id}/secret/copy` | config | 复制审计端点（对齐连接域 `/secret/copy` 先例） |

**宿主接入注意（advice 注册序）**：1.0.6 起 starter 的 `@RestControllerAdvice(basePackages = "io.github.dengmeiluan.infra.web")` 已钉 `@Order(HIGHEST_PRECEDENCE)`（含 guardrail 测试锁），宿主裸 catch-all `@ExceptionHandler(Exception.class)` 不再遮蔽域码分层——infra 包异常恒走 starter Advice，响应体带 `data.errorCode` 供前端归因。历史实证：quotehub 宿主裸 catch-all 曾致 `PLATFORM_LINK_*` 全域码失效（W5 冒烟 M4，sys_audit_log 拒绝行 174102/174103）、ROCKETMQ topic-config 的 `UNSUPPORTED_RESOURCE_TYPE` 被包成 HTTP 200 + code=500（1.0.6 修复链实证）。1.0.5 及之前版本的处置：宿主全局处理器加 `@Order` 后置，或为 `io.github.dengmeiluan.infra.web` 包放行。

### HTTP：MCP 密钥 `/api/infrastructure/mcp/keys`（P1）

契约见 [docs/MCP.md](../docs/MCP.md) §8.2。全部 `no-store`；错误体带稳定 `data.errorCode`
与可直接照做的报文。**明文只在 `POST /` 与 `POST /{id}/rotate` 的响应里出现一次**；
台账与详情走 redacted（永不含 `keyHash` 与密文）。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | （根路径） | `infra:mcp:overview` | 可见 key 台账（ADMIN 见全部，其余仅本人）+ `caller` / `limits` / `availableTools` / `auditRetentionDays` |
| GET | `/calls?keyId&limit` | overview | **读独立审计存储**（P2）：`source=persistent`（落主库）/ `memory`（进程内）、`retentionDays`（生效值 >=7）、`count`、`durable`、`store`；`limit` 夹 1..2000；非 ADMIN 指定他人 key → **403** |
| GET | `/{id}/secret` | overview | 取回明文（owner 或 ADMIN）。未存密文→409 `MCP_KEY_SECRET_NOT_SAVED`；解不开→409 `MCP_KEY_SECRET_UNREADABLE` |
| POST | （根路径） | `infra:mcp:key:issue` | 签发，`201`：`{secret, key}`。角色/配额不得超过签发人档位，活跃 key 数有上限（429 `MCP_KEY_LIMIT`） |
| PUT | `/{id}` | issue | 原地改权限/配额（保留 id、哈希与用量）；已撤销/已过期 409 |
| POST | `/{id}/rotate` | issue | 轮换：旧明文立即失效（换的是哈希），保留权限与用量 |
| POST | `/{id}/revoke` | `infra:mcp:key:revoke` | 撤销：`enabled=false` + `revokedAt`，不可逆 |

**MCP 端点侧的配额**：`tools/call` 与 `resources/read` 计费（`tools/list`、`resources/list`、
`prompts/list`、`initialize`、`ping`、`server/discover` 不计），超限时
JSON-RPC 返回 `-32029` 且 HTTP 落 **429 + `Retry-After`**（`MCP_RATE_LIMITED` /
`MCP_DAILY_QUOTA_EXCEEDED` / `MCP_MONTHLY_QUOTA_EXCEEDED`，判定顺序：60s 窗口 → UTC 日 → UTC 月）。

### MCP 端点协议面（P2 审计 / P3 服务卡）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/mcp` | JSON-RPC 2.0：`initialize` / `ping` / `server/discover` / `tools/*` / `resources/*` / `prompts/*` / `completion/complete` / `notifications/*` |
| GET | `/mcp` | 服务卡：`protocolVersion` / `supportedVersions` / `serverInfo` / `capabilities` / `instructions` / `tools` / `resources` / `resourceTemplates` / `prompts` / `recommendedTools` / `ttlMs` / `cacheScope` |

- **`X-Request-Id`**：客户端传了就用、没传就生成，**回写响应头**，并同时进审计与
  `[mcp-call]` / `[mcp-denied]` 日志（三处可关联）。
- **`?surface=compact` 或 `X-MCP-Surface: compact`**：只保留工具面，`resources` /
  `resourceTemplates` / `prompts` 置空。**只影响 discovery，不改变已签发 key 的权限**。
- 所有成功 `result` 统一带 `resultType: "complete"`；未知协议版本回落**实现基线**
  `2024-11-05` 并带 `fallbackReason`（见 docs/MCP.md §3.1）。
- 审计：**每条 JSON-RPC 调用一条**（`initialize`/列表也留档，`billable` 单独一位）；
  `McpCallAuditStore` 两档（内存环形 5000 / 宿主主库 `infra_mcp_call`），保留期
  `audit-retention-days`（>=7），prune 每小时最多一次且**由请求顺带触发**（无后台线程）；
  写失败**不影响工具执行**。
- **MCP 客户端接入**：本地 stdio 桥 + 安装 CLI 在仓内 `mcp/`（零依赖 Node ≥ 18）；
  npm 包 `infrastructure-console-mcp` 已发布就绪、**候令 publish**——发布后客户端可
  `npx -y infrastructure-console-mcp infra-mcp-stdio` 免 clone 挂桥，两形态对照与
  配置示例见 [docs/MCP.md](../docs/MCP.md) §6.0。


### WebSocket `/ws/infrastructure`

- 握手：query 参数 `token` 经 SPI `authenticateToken` 鉴权，无效即以 `POLICY_VIOLATION` 关闭
- 请求信封：`type=INFRA_CONNECTION_REQUEST`，`data={requestId, action, payload}`
- 响应信封：`type=INFRA_CONNECTION_RESPONSE`，`data={requestId, action, success, payload, error}`
- 进度推送：`INFRA_CONNECTION_PROGRESS`；增量广播：`INFRA_CONNECTION_UPDATED`
- action 六枚：`REFRESH`（view 或 config）/ `VERIFY`、`EXPORT_PREFLIGHT`（config）/
  `RESOURCE_REFRESH`（resource-locator view+config）/ `CANCEL_JOB`（view 或 config）/
  `JOB_STATUS`（连接中心或资源中心任一 view；按 jobId 回查任务当前状态，断连恢复对齐用）
- 每条消息重新 `authenticateToken`（连接存活期内令牌吊销对下一条消息即时生效）；
  每个 action 写一条显式审计（`method=WS`，`url=/ws/infrastructure#<ACTION>`）
- 错误码：`REQUEST_ID_REQUIRED` / `ACTION_REQUIRED` / `SESSION_INVALID` /
  `PERMISSION_DENIED` / `ACTION_UNSUPPORTED` / `INFRA_REQUEST_FAILED` / `JOB_NOT_FOUND`

### Console 页面

| 地址 | 页面 |
|---|---|
| `/infrastructure-console/index.html#/connections` | 连接中心 |
| `/infrastructure-console/index.html#/resource-locator` | 资源中心 |
| `/infrastructure-console/index.html#/platform-links` | 平台链接 |
| `/infrastructure-console/index.html#/sources` | 接入与规则 |
| `/infrastructure-console/index.html#/config-center` | 服务配置中心 |
| `/infrastructure-console/index.html#/mcp` | MCP 工具面 |
| `/infrastructure-console/index.html#/pipeline` | 接入链路 |

console 以 `base: './'` 构建，任意 context-path 下可服务
（如宿主 `/quotehub/infrastructure-console/index.html#/connections`）。

## SPI 语义

`spi/` 包含宿主契约接口与默认实现，自动配置通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册。

| SPI | 默认行为 | 语义 |
|---|---|---|
| `InfrastructureSecurityContext` | **无默认，缺失即启动失败**（`InfrastructureSpiGuard`） | 宿主安全设施适配点，见接入第 2 步 |
| `InfrastructureAuditLogger` | `NoOpInfrastructureAuditLogger`：丢弃事件，启动期 WARN + 每条 DEBUG 痕迹 | 审计落库适配点；HTTP/WS/INTERNAL 写操作显式调用，成功失败都记录 |
| `InfrastructureAuditEnrichment` | `NoOpInfrastructureAuditEnrichment`：丢弃，启动期 WARN | 请求作用域审计增强：把 resource 摘要 / 结果计数 / errorCode enrich 到宿主审计上下文 |
| `InfrastructureCache` | 三级链（1.0.1 起）：宿主自定义 Bean > 检测到宿主 `RedisTemplate` 自动用 `RedisInfrastructureCache` > `InMemoryInfrastructureCache` 进程内兜底（读即删 + 惰性过期） | 短时 KV（当前唯一用途：导出确认 token，TTL 60s）。内存兜底**仅适用单实例宿主；多实例部署**只要宿主有 RedisTemplate 即自动走 Redis，无需任何代码 |
| `InfraErrorCodeExtractor` | starter 自动注册 `InfrastructureErrorCodeExtractorImpl`（`@Component`） | 宿主审计切面记录 errorCode 的提取钩子：`InfrastructureCatalogException → errorCode.name()`、`AccessDeniedException → SCOPE_FORBIDDEN`、其余 `null` |

`InfraAuditEvent`（不可变值对象，builder 构造）字段口径：`username` 为审计展示名（宿主
adapter 应传 nickname/显示名而非登录名）；`resource` 为 SAFE-12 合规摘要（不含秘钥/URL/换行）；
`method` 取值为 HTTP 方法或 `"WS"` 或 `"INTERNAL"`；`url` 为请求路径或 `"/ws/infrastructure#<ACTION>"`。

审计 SPI 走默认 no-op 分支时，自动配置在启动期各打一行 WARN——审计事件被丢弃是
SAFE-12 合规风险，不允许静默。

> 另有 **MCP 密钥存储 SPI** `io.github.dengmeiluan.infra.mcp.key.McpKeyStore`（P1）：
> 默认档按宿主主 `DataSource` 是否可用自动选 `JdbcMcpKeyStore` 或 `InMemoryMcpKeyStore`，
> 宿主提供自己的 `McpKeyStore` Bean 即可整体接管（多实例共享、接外部密管都走这条）。
> 启动日志 `[Infrastructure] MCP key 存储：jdbc|memory` 可见实际选档。

### 缓存与建表（1.0.1 起零配置增强）

- **缓存三级链**：宿主自定义 `InfrastructureCache` Bean > 检测到宿主 `RedisTemplate` 自动用
  Redis > 单机内存兜底。启动日志 `[Infrastructure] cache=...` 可见实际选择。
- **无 Flyway 宿主自动建表**：`infrastructure.schema.auto-ddl=true` 时启动期执行内嵌
  `infra-schema/V*.sql`（幂等 DDL，按版本序；失败即阻断启动并归因到文件与语句序号）；
  默认 `false` 仅 WARN，行为与 1.0.0 一致。宿主自带 flyway-core 时本开关不参与
  （迁移由 Flyway 正常接管）。

## 构建

```bash
cd infrastructure-spring-boot-starter
mvn clean test         # 后端测试（Java 21 / Spring Boot 3.4.13）
mvn clean package      # 完整构建：exec 插件先跑 console vite build，antrun 校验产物存在
```

console 产物**不入库**（仓根 `.gitignore`：`*/src/main/resources/static/infrastructure-console/`）。
`console.build.skip`（pom 属性，默认 `false`）：产物已预构建时传 `-Dconsole.build.skip=true`
免双重构建；`skip=true` 且未预构建时 antrun 直接 fail（防打出无 console 的空 jar）。
console 前端测试：`cd console; node --test tests/*.test.ts`（Node ≥ 22.6，`node:test` 内置）。

