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
>    表结构由 Flyway `infra-schema-pg/V5__search_doc_projection.sql`（建双投影表 + BM25/B-tree
>    索引 + 存量幂等回填）与 `V6__drop_dead_logical_group_search_index.sql`（清理退役索引）
>    自动迁移；存量数据迁移内回填完成，无需人工导数据。

基础设施**连接中心 + 资源目录**一体化 starter：多 provider 连接探活 / 连接诊断 / 任务进度推送，
以及基础设施资源的登记 / 扫描 / 目录定位。内嵌独立构建的 React console，构建产物随 jar 分发。

- 坐标：`io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:2.0.100.RELEASE`
- 编译基线：Java 8，parent `org.springframework.boot:spring-boot-starter-parent:2.7.18`（Maven Central，公共可构建）
- AI 接入指南：[AGENTS.md](AGENTS.md)
- 产品化章程：[docs/PRODUCTIZATION.md](docs/PRODUCTIZATION.md)
- 遗留清单：[docs/BACKLOG.md](docs/BACKLOG.md)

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
    <version>2.0.100.RELEASE</version>
</dependency>
```

按平台约定（仓根 CONTRIBUTING 约定 6），宿主必带栈一律 `provided`——**只引 starter 不够**，
核心栈按下表自备（版本为 starter 编译期钉定值，最终版本决定权在宿主）：

| 依赖 | 编译期钉定版本 | 用途 |
|---|---|---|
| `org.mybatis.spring.boot:mybatis-spring-boot-starter` | 2.3.2 | 目录 / 快照 / 审计表的 MyBatis 持久层 |
| `org.springframework.boot:spring-boot-starter-websocket` | BOM 仲裁 | WS 进度推送通道（宿主另需 `@EnableWebSocket`） |
| `org.flywaydb:flyway-core` | BOM 仲裁 | starter 表结构迁移；缺席不炸启动，仅 WARN 降级（不建表） |
| `com.mysql:mysql-connector-j` | 8.0.33 | 数据库扫描器（经 java.sql 标准 API 使用） |
| `org.apache.kafka:kafka-clients` | 3.1.2 | Kafka 只读探活与目录扫描 |

按启用能力再自备（同为 `provided`）：

| 依赖 | 编译期钉定版本 | 何时需要 |
|---|---|---|
| `io.lettuce:lettuce-core` | 6.1.10.RELEASE | Redis 探活 / Redis Key 探活 |
| `org.apache.rocketmq:rocketmq-tools` | 4.9.8 | RocketMQ 只读探针 |
| `com.alibaba.nacos:nacos-client` | 2.1.0 | Nacos 目录源 / 数据面 |
| `com.aliyun:mse20190531` | 7.24.0 | 阿里云 MSE Nacos 网关、云资源盘点 |
| `com.aliyun:rds20140815` / `polardb20170801` / `alikafka20190916` / `ons20190214` / `elasticsearch20170613` / `r_kvstore20150101` | 10.3.2 / 5.8.0 / 1.11.0 / 2.0.2 / 3.0.3 / 5.0.0 | 阿里云各产品盘点网关 |
| `com.fasterxml.jackson.dataformat:jackson-dataformat-yaml` | BOM 仲裁 | Nacos 配置文档解析 |

`jakarta.validation-api` 2.0.2 与 `spring-security-core` 5.7.11 亦为 provided，
由宿主 web / 安全栈自然带入即可。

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
starter 只消费 4 个权限串，宿主需将其纳入角色授权体系：

| 权限串 | 控制面 |
|---|---|
| `infra:connection:view` | 连接中心只读（列表 / 历史 / Redis 探活 / WS REFRESH、CANCEL_JOB） |
| `infra:connection:config` | 连接中心写（秘钥 reveal/copy、导出、WS VERIFY、EXPORT_PREFLIGHT） |
| `infra:resource-locator:view` | 资源中心只读（搜索 / 详情 / 元数据 / 跳转链接） |
| `infra:resource-locator:config` | 资源中心写（verify / live-search / refresh / refresh-all、WS RESOURCE_REFRESH） |
| `infra:config:view` | 服务配置中心只读（命名空间 / Data ID 列表 / 配置原文、MCP `infra_config_center` 三个 action） |

> 建议同步实现 `InfrastructureAuditEnrichment` SPI（默认行为与语义见「SPI 语义」表）：
> 无适配器时审计增强静默缺位（仅启动期一行 WARN），平台链接等写操作的审计增强
> （spec 决策 D7）可能落空而无人察觉。

### 第 3 步：Security 放行 + `@EnableWebSocket`

- 放行 `/infrastructure-console/**`：console 静态页（数据接口仍受宿主登录态保护）
- 放行 `/ws/infrastructure`：握手鉴权由 starter 经 SPI 自行完成（token query 参数）
- 宿主主配置标注 `@EnableWebSocket`：starter 的 `InfrastructureWebSocketConfig` 只注册 handler，
  不重复标注

```java
// Spring Security 5.x 写法（与 starter 编译基线一致；quotehub SecurityConfig 同款）
http.authorizeRequests()
        .antMatchers("/ws/infrastructure", "/infrastructure-console/**").permitAll();
```

> Spring Security 6.x（Spring Boot 3.x）把 `antMatchers` 换成 `requestMatchers`，语义相同。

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
> [docs/BACKLOG.md](docs/BACKLOG.md)「接入 / 发布待办」的 console 会话去耦条目。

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
| `infrastructure.resource-catalog.production-observation-enabled` | `false` | 生产观察开关 |
| `infrastructure.resource-catalog.production-observation-products` | `[]` | 生产观察产品 |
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
| `infrastructure.config-center.scope` | `REGISTERED` | 命名空间可见范围：`REGISTERED` 只暴露登记项；`ALL` 自动发现全部（响应带 `scope=ALL`） |
| `infrastructure.config-center.namespaces` | `[]` | `scope=REGISTERED` 时的登记表（`namespace-id` / `namespace-name` / `environment`）；启用了却没登记会**启动失败** |
| `infrastructure.config-center.groups` | `[]` | 可选：限制可见分组；空=该命名空间全部分组 |
| `infrastructure.config-center.max-content-chars` | `524288` | 单份原文截断阈值（字符），超过则 `truncated=true` |

> 与连接中心是**两个入口**：连接中心把配置解析成连接（解析不了就丢），
> 配置中心直通原文（任何 Data ID 都必须能看）。权限点也是分开的：`infra:config:view`。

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
| GET | `/search` | view | 目录搜索（分页）；1.0.10 起支持 `parentPath` 精确过滤（「库包含表」场景，与内存引擎/SQL 双路径同语义） |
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

仅当 `infrastructure.config-center.enabled=true` 时装配。全部 `GET`，全部 `no-store`。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/namespaces` | `infra:config:view` | 可见命名空间（每条带 `scope=REGISTERED\|ALL`、`configCount`） |
| GET | `/configs?namespaceId&group&keyword&pageNum&pageSize` | view | Data ID 列表（分页；`pageSize` 上限 200） |
| GET | `/config?namespaceId&group&dataId` | view | 单份配置原文（超阈值 `truncated=true`） |
| GET | `/diff?leftNamespaceId&leftGroup&leftDataId&rightNamespaceId&rightGroup&rightDataId` | view | 跨环境对比；`rightDataId` 可空＝自动配对（同名 → 去环境前后缀）。**`paired=false` 表示没配上对，不是「无差异」** |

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

console 以 `base: './'` 构建，任意 context-path 下可服务
（如宿主 `/quotehub/infrastructure-console/index.html#/connections`）。

## SPI 语义

`spi/` 包含 5 个接口 + 3 个默认实现 + 2 个值对象（`InfraUser` / `InfraAuditEvent`）。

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
mvn -o clean test      # 后端测试
mvn clean package      # 完整构建：exec 插件先跑 console vite build，antrun 校验产物存在
```

console 产物**不入库**（仓根 `.gitignore`：`*/src/main/resources/static/infrastructure-console/`）。
`console.build.skip`（pom 属性，默认 `false`）：产物已预构建时传 `-Dconsole.build.skip=true`
免双重构建；`skip=true` 且未预构建时 antrun 直接 fail（防打出无 console 的空 jar）。
console 前端测试：`cd console; node --test tests/*.test.ts`（Node ≥ 22.6，`node:test` 内置）。

## 首个宿主：quotehub（接入示例）

> **本节为迁移计划 Task 7 的计划形态**：quotehub 仓当前尚无现成代码可参照，
> 落地前以下清单仅作目标态说明，不要照抄。

quotehub（`D:\idea_project\quotehub`）是本 starter 的迁出来源与首个宿主，接入形态：

- **adapter 两件套**（宿主侧，迁移计划 Task 7 落地）：
  `QuoteHubInfrastructureSecurityContext`（桥接宿主 JWT + 黑名单 + UserDetailsService）、
  `QuoteHubInfrastructureAuditLogger`（落宿主审计表）。
  缓存无需适配器：1.0.1 起三级链检测到 quotehub 的 RedisTemplate 即自动走 Redis。
- **enabled 两阶段切换**：
  ① 引依赖 + `infrastructure.enabled: false`——与旧代码编译共存，无端点 / 迁移冲突；
  ② 置 `true`（yml 键前缀 `quotehub.infrastructure` → `infrastructure` 同步改名，占位符不变）
  + 删除旧实现（后端 257 文件 + 前端 24 文件）。
- 宿主侧配套：SecurityConfig 放行 `/ws/infrastructure` 与 `/infrastructure-console/**`、
  `@EnableWebSocket`、审计切面消费 `InfraErrorCodeExtractor` 钩子、
  前端 iframe 壳指 `{ctx}/infrastructure-console/index.html#/<route>`。
