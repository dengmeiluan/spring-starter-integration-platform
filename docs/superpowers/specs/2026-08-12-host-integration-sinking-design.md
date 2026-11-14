# 宿主集成面下沉设计（infrastructure-spring-boot-starter 1.0.1.RELEASE）

日期：2026-08-12
状态：已获用户批准（「可以，打造极致的产品化和用户体验」）
触发：quotehub 合并 worktree 分支时发现 85 个文件变更，用户指令「尽可能的都下沉到启动器，可搬尽搬」

## 背景

infrastructure-spring-boot-starter 1.0.0.RELEASE 已发布 nexus。quotehub 合入功能分支时，
宿主侧出现 85 个文件变更，审计后确认其中 41 个属于「可下沉」内容：31 个开发过程文档、
8 个冗余 SQL/脚本（starter 的 `infra-schema/V2` 已含全部 8 张表与列注释）、
2 个 Redis 缓存适配器文件（可被 starter 通用能力替代）。

本设计目标：**宿主最小集成面**——理想状态下宿主只需：1 行 pom 依赖 + 2 个 SPI 适配器
（SecurityContext 必需 / AuditLogger 建议）+ 2 行 SecurityConfig 放行 + 前端路由入口 +
application.yml 若干配置。同时把「极致产品化」延伸到宿主接入体验：缓存实现自动选择、
schema 自动建表、启动日志自解释。

## 关键决策

### D1：三级缓存实现优先级链

1. 宿主自定义 `InfrastructureCache` Bean → 优先（`@ConditionalOnMissingBean` 让位）
2. classpath 存在 `RedisTemplate` 且容器中有其 Bean → 自动装配 `RedisInfrastructureCache`
3. 否则 → 现有 `InMemoryInfrastructureCache`（单机部署零依赖）

理由：单机宿主（如测试环境）不该被强制依赖 Redis；多实例宿主有 RedisTemplate 即自动获得
跨实例缓存；有特殊需求的宿主仍可完全自实现。

### D2：spring-data-redis 以 provided 引入 starter pom

符合本仓「宿主技术栈一律 provided」约定（与 ES/Kafka 同类），版本决定权交回宿主 BOM。
`RedisInfrastructureCache` 所在嵌套配置类用 `@ConditionalOnClass(RedisTemplate.class)` 隔离，
无 data-redis 的宿主类加载零影响。

### D3：getAndDelete 用 get + delete 两步实现

兼容基线 Spring Boot 2.3/2.7（Spring Data Redis < 2.6 无 `ValueOperations.getAndDelete`）。
一次性确认 token（TTL 60s）场景下并发重读风险可接受。禁止调用 2.6+ API，
否则宿主运行时 NoSuchMethodError。

### D4：schema 兜底升级为「可选自动建表」

`InfrastructureSchemaFallbackConfig`（flyway 缺席时激活）新增属性
`infrastructure.schema.auto-ddl`（默认 `false`）：
- `true` → 按版本序用 `JdbcTemplate` 执行 classpath `infra-schema/V*.sql`（DDL 幂等，
  `CREATE TABLE IF NOT EXISTS`），执行结果（每个文件语句数、成功/失败）写 INFO 日志；
  任一语句失败 → 启动失败并给出可归因错误（表名 + 原始 SQLException message），
  不许静默跳过（章程：终态措辞与后端事实一致）
- `false`（默认）→ 维持现状仅 WARN，行为向后兼容

quotehub 侧只需 `application.yml` 一行 `infrastructure.schema.auto-ddl: true`，
远程服务器启动即建表，零 SQL 文件、零手工运维。

### D5：quotehub 剔除 41 个文件（85 → 44）

- 31 个 docs → 移至平台仓 `docs/superpowers/plans|specs`（25 个）与
  starter `docs/history/`（6 个 handoffs），quotehub master 零残留
- 7 个 SQL + 1 个 py → 从 merge 剔除（V2/V3 已含全部表结构与列注释，纯冗余）
- `QuoteHubInfrastructureCache.java` + 其测试 → 剔除（D1 接管）；
  merge 期间对该文件的临时兼容改写作废，两步写法直接进 starter
- quotehub pom 中 starter 版本 1.0.0.RELEASE → 1.0.1.RELEASE

留在 quotehub 的（真·不可下沉）：SecurityContext/AuditLogger 两个 SPI 适配器及测试、
SecurityConfig 2 行放行、路由/iframe 壳/菜单、application.yml、宿主自身加固功能
（token 黑名单、认证缓存、apiError、ws 事件接入等）及测试。

### D6：可观测性（极致产品化的后端等价物）

- 缓存实现选择结果写 INFO 日志：`[Infrastructure] cache=redis|in-memory|host-provided`
- auto-ddl 每个迁移文件执行完毕写 INFO（文件名 + 语句数 + 耗时）
- flyway 缺席且 auto-ddl 关闭时维持原 WARN

## 架构与组件

```
InfrastructureAutoConfiguration
├── infrastructureCache() [重构为三级链]
│   ├── RedisCacheConfiguration（嵌套 @Configuration）
│   │   @ConditionalOnClass(RedisTemplate.class)
│   │   └── redisInfrastructureCache(RedisTemplate<String,Object>)
│   │       @ConditionalOnBean(RedisTemplate.class)
│   │       @ConditionalOnMissingBean(InfrastructureCache.class)
│   └── infrastructureInMemoryCache()
│       @ConditionalOnMissingBean(InfrastructureCache.class)   ← 声明在嵌套配置之后
├── @AutoConfigureAfter 增加 name = "...RedisAutoConfiguration"
│   （保证 @ConditionalOnBean 能看到宿主 RedisTemplate 的 BeanDefinition）
└── pom.xml + spring-data-redis（provided）

RedisInfrastructureCache（spi 包，与 InMemoryInfrastructureCache 同级）
├── set(key, value, ttlSeconds) → opsForValue().set(..., SECONDS)
└── getAndDelete(key) → get(key) + （非 null 时）delete(key)

InfrastructureSchemaFallbackConfig [升级]
├── infrastructureSchemaMigrator no-op 占位 Bean（保留，防 @DependsOn 解析失败）
└── afterSingletonsInstantiated()
    ├── auto-ddl=false → 原 WARN
    └── auto-ddl=true  → InfrastructureSchemaScriptRunner.run()
        ├── 加载 classpath:infra-schema/V*.sql（按文件名版本序）
        ├── 语句切分（按行级 `;` 结束符，跳过注释/空行）
        └── JdbcTemplate 逐条执行；失败即抛启动异常（含文件名 + 语句序号 + 原始错误）

InfrastructureModuleProperties（或现有 properties 层级合适位置）
└── schema.auto-ddl: Boolean = false
```

## 错误处理

| 场景 | 行为 |
|---|---|
| 宿主无 data-redis | 嵌套配置类不激活，落内存缓存，INFO 说明 |
| 宿主有 data-redis 但无 RedisTemplate Bean | 同上 |
| 宿主自定义 InfrastructureCache | 两个默认实现都让位，INFO 记 host-provided |
| auto-ddl 执行失败 | 启动失败，异常消息含迁移文件 + 语句序号 + 原始原因（可归因） |
| Redis 运行时宕机 | 缓存操作抛异常沿调用链上抛（与 1.0.0 宿主自实现行为一致，不新增吞噬） |

## 测试

后端基线 2315 只增不减。新增：

1. `RedisInfrastructureCacheTest`：mock RedisTemplate/ValueOperations，
   覆盖 set TTL 委派、getAndDelete 命中（get+delete 均调用）、缺失（不 delete）、
   非 String 值返回 null（仍 delete）——自 quotehub 剔除的测试改写而来
2. 缓存三级链自动配置测试（ApplicationContextRunner）：
   无 redis → InMemory；注册 RedisTemplate → Redis；注册宿主自定义 bean → 宿主优先
3. auto-ddl 测试：开关关闭不执行任何 JDBC 操作；开启时按版本序执行 V2/V3 全部语句
   （mock JdbcTemplate 断言 execute 调用序列）；任一语句失败抛出含文件名的启动异常
4. quotehub 侧复验：`mvn -o clean test-compile` + 前端 `npm run build`（merge 闸门）

## 波次

- W1：starter pom + RedisInfrastructureCache + 三级链 + 测试（TDD）
- W2：auto-ddl 属性 + FallbackConfig 升级 + ScriptRunner + 测试（TDD）
- W3：starter 全量测试 → install → deploy 1.0.1.RELEASE → 核字节（BOOT-INF=0）
- W4：quotehub 剔除 41 文件 + pom 升版本 + docs 迁至平台仓/starter → 复验编译
- W5：merge commit → stash pop → release.py deploy → 远程验收链路确认（建表日志 + 控制台可用）

## 风险与对策

| 风险 | 对策 |
|---|---|
| `@ConditionalOnBean(RedisTemplate)` 判定时机早于宿主 BeanDefinition 注册 | `@AutoConfigureAfter(name="...RedisAutoConfiguration")`；并用 ApplicationContextRunner 测试实证回退链，不稳则退为自定义 Condition |
| 同一配置类内 in-memory 抢跑导致 redis 实现被压制 | redis 嵌套配置声明在前 + 三级链测试实证 |
| auto-ddl 在有权限管控的库上失败致启动失败 | 默认关闭属显式 opt-in；错误消息可归因；quotehub 测试库有 DDL 权限 |
| 1.0.0→1.0.1 行为兼容 | auto-ddl 默认 false 与三级链让位规则保证：不显式开启则行为与 1.0.0 完全一致 |
| 平台仓/starter 仓的文档与代码提交 | 文件移动后统一提交（提交前向用户确认 commit 范围） |
