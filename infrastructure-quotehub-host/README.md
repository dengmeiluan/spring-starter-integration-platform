# infrastructure-quotehub-host

QuoteHub 的 **infrastructure 独立生产宿主**：把连接中心 / 资源目录 / MCP / 全部后台定时任务
从 QuoteHub 主站进程里拆出来，跑在自己的端口上，由 nginx 按路径转发，**身份与权限完全复用 QuoteHub**
（同一套 JWT、同一个 Redis、同一张 `sys_user/sys_role/sys_menu` 权限表）。

- 端口：`${QUOTEHUB_INFRA_PORT:7791}`，context-path `/quotehub/infra`（对外全部是 `/quotehub/infra/**`）
- 模式：`infrastructure.enabled=true` + **client 模式**（鉴权由本模块的 SPI 实现提供，绝不用 `mode=console`）
- 数据源：QuoteHub **MySQL**（审计/权限/MCP 密钥）+ infrastructure **PostgreSQL**（连接中心/资源目录）
- 日志：`logs/quotehub-infra.log`（与主站 `logs/quotehub.log` 分开）

## 1. 与主站共享的三样东西（改之前先想清楚）

| 共享项 | 位置 | 约束 |
|---|---|---|
| **JWT** | 环境变量 `JWT_SECRET`，HS256，`sub`=username、`jti`=tokenId | 必须与 QuoteHub **逐字节相同**，且长度 ≥ 32 字节；主站轮换密钥时两边同批重启，否则一边全 401 |
| **Redis** | `REDIS_HOST/PORT/PASSWORD/DATABASE` | 同一个库；黑名单 key 前缀固定 `quotehub:blacklist:<jti>`，由主站在「新登录挤掉旧会话」时写入。本服务只读 |
| **MySQL** | `QUOTEHUB_DB_URL/USERNAME/PASSWORD` | 只读 QuoteHub 表：`sys_user`、`sys_menu/sys_role_menu/sys_user_role/sys_role`、`sys_audit_log`；另写 starter 自建表 `infra_mcp_key`、`infra_mcp_call`（启动期幂等建表，需要建表权限） |

**权限模型是主站的那一套**：本服务不做菜单、不做角色分配。要给某个人开放连接中心，在主站给其角色授
`infra:connection:view` 等权限点即可，本服务的 `@PreAuthorize`（`infra:*`）自动生效，无需重启本服务、
用户也无需重新登录（下次请求即按最新权限判定）。

**黑名单 fail-closed**：Redis 探活失败时本服务按「已在黑名单」处理（全部认证请求 401）。
这是刻意的取舍——黑名单是单点登录的吊销手段，故障期间放行等于让被挤下线的旧 token 复活。
代价是 Redis 故障期间连接中心不可用，运维应先恢复 Redis 再看本服务。

## 2. 启动所需环境变量

> 只列变量名与含义，**真实值一律由部署环境的 systemd EnvironmentFile / 容器 env 注入，不进仓库**。
> 变量名与 QuoteHub 主站 `application.yml` 完全一致，主站移除 starter 依赖后无需改名。

| 变量 | 必填 | 说明 |
|---|---|---|
| `QUOTEHUB_INFRA_PORT` | 否 | 服务端口，默认 `7791` |
| `JWT_SECRET` | **是** | 与主站相同的 HS256 密钥（≥ 32 字节）。缺失/过短时启动会 ERROR，所有认证请求 401 |
| `QUOTEHUB_DB_URL` / `QUOTEHUB_DB_USERNAME` / `QUOTEHUB_DB_PASSWORD` | **是** | QuoteHub 主库（MySQL），审计与权限来源 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` / `REDIS_DATABASE` | **是** | 与主站同一个 Redis（黑名单 + starter 缓存） |
| `INFRASTRUCTURE_DATASOURCE_URL` / `INFRASTRUCTURE_DATASOURCE_USERNAME` / `INFRASTRUCTURE_DATASOURCE_PASSWORD` / `INFRASTRUCTURE_DATASOURCE_SCHEMA` | **是** | infrastructure PG 库；沿用 QuoteHub 当前 embed 的环境变量名。库需预装 `pg_search`（`CREATE EXTENSION pg_search;`），否则启动 fail-fast；Flyway V31 自动创建 `pg_trgm`，无扩展创建权限时由 DBA 执行 `CREATE EXTENSION pg_trgm;` |
| `QUOTEHUB_INFRA_SYNC_TOKEN` | **建议必填** | 内部同步端点服务令牌；留空 = 该端点一律 403（fail closed） |
| `QUOTEHUB_INFRA_MCP_KEY_ENCRYPTION_KEY` | 建议 | MCP key 明文回显主密钥；留空 = 进程内随机，重启后旧 key 明文不可解（只能轮换重签） |
| `QUOTEHUB_INFRA_ENABLED`、`QUOTEHUB_INFRA_MCP_ENABLED`、`QUOTEHUB_INFRA_CATALOG_ENABLED`、`QUOTEHUB_INFRA_CONFIG_CENTER_ENABLED` 等 | 否 | 与主站同名的业务开关，默认值见 `application.yml` |
| `QUOTEHUB_INFRA_ALIYUN_*` / `QUOTEHUB_INFRA_CLOUD_*` / `QUOTEHUB_NACOS_*` / `QUOTEHUB_ROCKETMQ_READONLY_*` | 视功能 | 云凭据、数据面实例、自建 RocketMQ；未配置时对应能力结构化「未启用」，不会伪造数据 |

## 3. nginx 路径清单

本服务 context-path 是 `/quotehub/infra`，nginx 只转发下面这几条（**必须整段匹配到独立 upstream，不要落到主站**）：

```nginx
# 连接中心 / 资源目录 / MCP 内部 API 与前端
location ^~ /quotehub/infra/ {
    proxy_pass         http://127.0.0.1:7791;
    proxy_set_header   Host              $host;
    proxy_set_header   X-Real-IP         $remote_addr;
    proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
    proxy_set_header   X-Forwarded-Proto $scheme;
    proxy_set_header   Authorization     $http_authorization;   # 主站 JWT 必须透传
}

# 连接中心多人协同 WebSocket（握手校验 JWT，路径与主站 /ws/events 不冲突）
# （/quotehub/infra/ 前缀已含 WebSocket，无需单列；上行 Upgrade 头需透传）
    proxy_pass         http://127.0.0.1:7791;
    proxy_http_version 1.1;
    proxy_set_header   Upgrade    $http_upgrade;
    proxy_set_header   Connection "upgrade";
    proxy_set_header   Host       $host;
    proxy_read_timeout 3600s;
}

# starter 自带静态控制台（index.html + assets）
# 控制台 iframe：/quotehub/infra/console/index.html
# MCP 外部接入：/quotehub/infra/mcp（鉴权是 starter 的 API key，不走用户 JWT）
# 二者都在 /quotehub/infra/ 前缀下，无需单列 location。

# 独立域名 https://infra.innodealing.com/mcp 需要额外一条（2026-12-03 已上线）：
# location = /mcp { proxy_pass http://127.0.0.1:7791/quotehub/infra/mcp; ... }
# 缺这条时兜底 location / 会把 /mcp 302 到控制台，外部 MCP 客户端表现为连不上。
```

**不要转发** `/quotehub/infra/internal/sync/`：那是只给同机 ES 独立服务用的内部端点
（服务令牌鉴权 + 会返回 ES 密码）。它应当只监听本机环回地址，由同机进程直连
`http://127.0.0.1:7791/quotehub/infra/internal/sync/...`。

## 4. 启动

```bash
# 构建（本地已有 starter 2.0.417.RELEASE）
mvn -f infrastructure-quotehub-host/pom.xml -DskipTests package

# 运行（fat jar；环境变量由 systemd/容器注入）
java -jar infrastructure-quotehub-host/target/infrastructure-quotehub-host-1.0.0.RELEASE.jar \
     --spring.profiles.active=infra

# 本地起服务（需先把 starter 装进本地仓：cd infrastructure-spring-boot-starter && mvn -DskipTests -Dconsole.build.skip=true install）
mvn -f infrastructure-quotehub-host/pom.xml spring-boot:run
```

- `--spring.profiles.active=infra`：日志只写文件（`logs/quotehub-infra.log`），不打控制台；不加则控制台 + 文件双写。
- 健康探针（**无鉴权**，仅本机端口）：`GET http://127.0.0.1:7791/quotehub/infra/internal/sync/health`
  → `{"code":200,"data":{"status":"UP","db":"UP","redis":"UP","infra":"UP"}}`。
  `status` 只表示进程存活；`db`/`redis`/`infra` 是依赖的即时状态，发版脚本据此区分「没起来」与「起来了但连不上库」。
- 冒烟测试：`mvn -f infrastructure-quotehub-host/pom.xml test`（H2 的 MySQL/PG 兼容模式，不需要真实中间件）。

## 5. 内部同步端点（给 ES 独立服务）

```http
GET /quotehub/infra/internal/sync/es-connections
X-Infra-Sync-Token: <QUOTEHUB_INFRA_SYNC_TOKEN>
```

```json
{"code":200,"data":[{
  "connectionId":"...","displayName":"...","uris":"host:9200,host2:9200",
  "username":"...","password":"...","env":"PROD","authType":"BASIC",
  "minRole":null,"skipReason":null
}]}
```

- 只读已发布快照（`productTypes=ELASTICSEARCH`，500/页，最多 20 页），不触发 Nacos 全量刷新；
- 凭据走连接中心 `reveal` 正门（服务级闸门 + 审计照常落 `sys_audit_log`），被拒后回落系统自动化通道；
- 单条不可交付时该条带 `skipReason`（不乱整轮）；整轮失败返回 503/500，**下游应保留上次快照**，
  不要把「拉不到」当成「没有集群」；
- 密码只出现在响应体：不进日志、不进 `skipReason`、不进异常 message。

### 同一前缀下的 MYSQL 连接解析

```http
GET /quotehub/infra/internal/sync/mysql-connection?name=<dataId 或 displayName>&env=<prod|uat|...>
X-Infra-Sync-Token: <QUOTEHUB_INFRA_SYNC_TOKEN>
```

给 QuoteHub 主站期货发布用的只读库解析：按连接标识 **+ 环境标签**精确匹配
`MYSQL / POLARDB_MYSQL` 连接（同名连接跨环境共存，靠标签区分），返回
`host/port/username/password/env`。凭据同样走 `reveal` 正门与系统自动化通道，被拒即报
「凭据交付受限」，不绕过审计。鉴权、轮换方式与 `/es-connections` 完全一致。

### 服务令牌轮换

1. 生成新值（≥ 32 字节随机串），写进部署环境变量，**不要在群聊/文档里贴明文**；
2. 本服务滚动重启（令牌缺失即 403，是 fail-closed；重启拿新值才恢复）；
3. 同机 ES 独立服务同步换值并重启；
4. 旧值作废后可用 `curl -H 'X-Infra-Sync-Token: <旧值>'` 验证确已返回 403。

轮换期间两端会有一个短暂的不一致窗口（本服务已换、ES 未换 → 403 → ES 保留上次快照），
因此建议在低峰执行，并在 ES 侧确认同步恢复。

## 6. 部署前置（一次性的）

1. **infra PG 库**：`CREATE EXTENSION pg_search;`（验证 `SELECT extversion FROM pg_extension WHERE extname='pg_search';`）。Flyway V31 会尝试创建 `pg_trgm`，迁移账号无创建权限时由 DBA 执行 `CREATE EXTENSION pg_trgm;`。
2. **主库建表权限**：本服务会在 `infra_mcp_key` / `infra_mcp_call` 上幂等建表（缺失时降级为内存档 + WARN，
   重启即丢 key 与审计历史）；DBA 也可按 starter 类注释里的 DDL 预建。
3. **`sys_audit_log` 表存在**且字段宽度与主站一致（本服务按列宽截断，见 `QuoteHubInfrastructureAuditLogger`）。
4. **nginx 不转发 `/internal/` 路径**（见第 3 节）。

## 7. 代码结构

| 文件 | 职责 |
|---|---|
| `QuoteHubInfraHostApplication` | 启动类：`@EnableWebSocket` / `@EnableScheduling` / `@EnableGlobalMethodSecurity` |
| `config/HostDataSourceConfig` | `@Primary` MySQL 数据源 + JdbcTemplate（钉住「主库是 QuoteHub」） |
| `config/HostRedisConfig` | `RedisTemplate<String,Object>`，key 序列化与主站一致（黑名单才能命中） |
| `config/HostSecurityConfig` | SecurityFilterChain：静态控制台/WS/MCP/内部同步放行，`/api/**` 必须认证 |
| `security/HostAuthenticationService` | JWT 验签 → exp → 黑名单 → `sys_user` + 权限点（fail-closed） |
| `security/HostJwtAuthenticationFilter` | Bearer 过滤器，principal = `HostUser` |
| `security/QuoteHubInfrastructureSecurityContext` | starter SPI：`currentUser()` / `authenticateToken()` |
| `audit/QuoteHubInfrastructureAuditLogger` | `InfraAuditEvent` → `sys_audit_log`（按列宽截断，失败仅 WARN） |
| `sync/InfrastructureSyncController` | 内部同步端点 + 健康探针 |
| `sync/EsConnectionSyncService` | ES 连接分页列举 + 凭据 reveal（移植自主站 contributor） |
| `sync/MysqlConnectionSyncService` | 按连接标识 + 环境解析 MYSQL 只读连接（供主站期货发布） |
