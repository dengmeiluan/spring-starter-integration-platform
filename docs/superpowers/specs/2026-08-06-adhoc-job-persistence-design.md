# B 组:托管重建作业持久化 设计

> 作业状态现为内存态(`ConcurrentHashMap`,重启丢失,starter 自承 v1 限制)。
> 照 starter 已有的审计 SPI(`ConsoleOpsAuditStore`)抄一套可插拔持久化。
> A 组(前端修复)另见 `2026-08-06-adhoc-console-frontend-fixes-design.md`。

## 背景

`AdhocRebuildService` 的作业记录存在内存 `Map<String, AdhocRebuildJob>`,应用重启即清空。用户认为"运行作业只有内存态,太草率"。starter 里审计功能已有成熟的可插拔持久化范式,作业持久化照抄,不发明新模式。

## 照抄的现有范式:审计 SPI

| 审计(已有) | 作业持久化(新增) |
|---|---|
| `ConsoleOpsAuditStore` 接口 | `AdhocJobStore` 接口 |
| `EsConsoleOpsAuditStore`(默认,落 ES 自身) | `EsAdhocJobStore` |
| `JdbcConsoleOpsAuditStore`(落宿主 DataSource) | `JdbcAdhocJobStore` |
| 开关 `es.rebuild.console.store=jdbc` | **复用同一开关** |
| `@ConditionalOnMissingBean` 装配 | 同款装配 |
| 契约红线:审计永不反噬业务,失败只记日志不上抛 | **同一条红线:持久化失败不反噬重建** |

## 三点已确认的设计决策

1. **复用 `es.rebuild.console.store` 开关** —— 审计和作业用同一套存储选择,不新造开关。
2. **内存 Map 保留作一级缓存** —— 不是删掉换 DB,而是在其上加持久层。热数据仍从内存快取。
3. **契约红线:持久化失败不反噬重建** —— `save` 失败只记日志、绝不上抛,重建该跑还跑。

## 接口

```java
public interface AdhocJobStore {
    /** 状态变更时 upsert 落盘。失败只记日志,不上抛(契约红线)。 */
    void save(AdhocRebuildJob job);
    /** 按 jobId 查;内存一级缓存未命中时回落到此。 */
    Optional<AdhocRebuildJob> find(String jobId);
    /** 最近 N 条,供列表页展示(重启后仍可见历史)。 */
    List<AdhocRebuildJob> listRecent(int limit);
}
```

## 装配与降级(对应"宿主有 DB 用 DB")

- `es.rebuild.console.store=jdbc` **且**宿主有 `DataSource` → `JdbcAdhocJobStore`(落宿主库;quotehub 有 MySQL)。
- 否则 → `EsAdhocJobStore`(落 ES 自身,索引如 `.es_rebuild_adhoc_jobs`,首次用时建索引 + mapping,参照 `EsConsoleOpsAuditStore`)。
- 两者都不可用 → 退回现有内存 `ConcurrentHashMap`(保底不崩,`@ConditionalOnMissingBean`)。

## AdhocRebuildService 改动

- 现有 `jobs` Map **保留作一级缓存**(热读快)。
- `AdhocJobStore` 作二级持久层:作业**状态每次变更时** `store.save(job)`。
- 查询/启动时内存未命中 → 从 store 捞。
- **改动集中在状态写入点插一行 save + 查询点加回落,不重写编排逻辑**。编排(reindex/追平/切换/锁)一行不动。

## 存储介质细节

- **Jdbc**:一张 `es_rebuild_adhoc_job` 表(`job_id` PK、状态、创建/更新时间、请求 payload JSON、结果摘要 JSON)。建表 SQL 随 starter 提供,参照审计表。
- **Es**:一个索引 + mapping,首次用时自动建,参照 `EsConsoleOpsAuditStore` 的建索引逻辑。

## 前端配合

- 作业列表页从"仅本次内存"变为"持久最近 N 条",重启/切实例后历史仍在。
- 去掉用户可见处的"内存态"表述(它让用户觉得草率);若降级到内存态,UI 明示"当前未配置持久化,作业记录重启丢失"。

## 测试

- `AdhocJobStore` 三实现各自的 save/find/listRecent 单测(Jdbc 用嵌入库或 mock DataSource;Es 用现有 ES 测试手法;内存直接测)。
- **契约红线测试**:store.save 抛异常时,重建流程不受影响(mock 一个必抛的 store,断言 start() 仍正常推进)。
- **装配测试**:有 DataSource + store=jdbc → 注入 Jdbc 实现;无 → Es;都无 → 内存。变异验证(改坏条件 → 注入错实现 → 断言红)。
- 重启存活:save 后新建 store 实例 find 得到(Jdbc/Es)。

## 约束

- 后端测试只允许 `spring-boot-test` + `assertj-core`(test scope 不写 version)+ 已有 junit 4.13.2。
- 不破坏 starter「宿主零 ES 依赖假设」:Es 实现走已有 ES 客户端,Jdbc 实现仅在宿主提供 DataSource 时装配,内存保底。
- 失败策略不变:持久化失败绝不反噬重建。

## 非目标

- 前端 3 类修复(A 组)。
- 作业的分页/检索/清理策略(v1 只做 listRecent(N),旧作业清理留后续)。
