# Starter 启动期 Mapping 补全与集成文档设计

> 2026-08-21 定稿补充。用户选择方案 2：应用启动后对已登记实体执行一次 mapping 对账，只补新增字段，不在每次业务写入前查询或修改 mapping。用户进一步确认：集成默认开启，并要求整套集成文档可快速定位。

## 1. 目标

让业务应用新增实体字段后，在应用进入 ready 之后自动把安全的新增 mapping 注册到已有索引，而不是等待第一条数据触发 ES 默认动态映射。

目标行为：

```text
启动完成
  → 扫描 IndexMetaRegistry 已登记实体
  → @Mapping 文件优先，@Field 推导其次
  → 读取业务应用当前索引 mapping
  → 计算新增字段与不可兼容冲突
  → 无冲突时一次 PUT _mapping
  → 再读 mapping 验证
  → 输出结构化结果和可检索日志
```

本能力默认开启，但只在 `es.rebuild.mode=client`（默认模式）生效。`console` 模式不在启动时自动改 QuoteHub/控制集群或当前远程目标的 mapping；QuoteHub 的实际目标 mapping 仍通过 Mapping 页面、配置校验和 Adhoc 托管重建显式操作。

## 2. 默认配置与安全语义

默认值：

```yaml
es:
  rebuild:
    mapping:
      auto-register: startup
      conflict-policy: fail
      missing-index-policy: skip
```

### 2.1 `auto-register`

| 值 | 行为 |
|---|---|
| `startup` | `ApplicationReadyEvent` 后异步执行一次；默认值 |
| `off` | 完全关闭启动期补 mapping，保留 desired-state 和现有重建能力 |

启动 runner 是 daemon 异步线程，不阻塞 Spring Boot ready。没有可用 `ElasticsearchOperations` 时输出 `SKIPPED_NO_CLIENT`，不伪装成功。

### 2.2 `conflict-policy`

| 值 | 行为 |
|---|---|
| `fail` | 当前索引发现不可兼容字段时，该索引本轮不写任何 mapping，输出冲突报告；不终止已经 ready 的应用 |
| `warn` | 输出冲突并跳过冲突字段，对同一索引内安全新增字段继续补齐 |

默认 `fail` 采用“索引级无部分写入”语义，避免同一次 schema 变更只写入一半。需要灰度时显式改为 `warn`。

### 2.3 `missing-index-policy`

| 值 | 行为 |
|---|---|
| `skip` | 索引或 alias 不存在时输出 `SKIPPED_INDEX_MISSING`，不自动创建 |
| `fail` | 输出失败结果，但仍不创建索引；是否影响应用 ready 仍由异步 runner 语义决定，不抛出启动线程异常 |

## 3. Mapping 来源优先级

对每个 `RebuildableIndexMeta`，期望 mapping 来源固定为：

```text
@Mapping.mappingPath() 原文
    >
实体 @Field / @Document 注解推导
    >
没有显式 mapping：本轮不主动给字段造类型
```

已有 `EntityMappingDeriver.declaredOrDerived(...)` 作为唯一来源裁决，避免启动校验、desired-state、重建和本功能各自解析一份 mapping。

规则：

- mapping 文件存在：完整 properties、field 参数、dynamic、dynamic_templates 均来自文件；
- mapping 文件没有但实体有 `@Field`：使用 Spring Data Elasticsearch `MappingElasticsearchConverter` 推导结果；
- 两者都没有：不根据 Java `String`、`Integer` 等类型猜业务语义；该字段是否由 ES dynamic/default 处理交给索引当前策略；
- `@Field(type = FieldType.Nested)` 明确生成 `nested`；Java `List<Pojo>` 本身不自动升级为 nested；
- `@Field(type = Keyword)`、analyzer、normalizer、format、ignore_above 等显式属性必须进入 desired mapping。

## 4. 对账算法

### 4.1 端口抽象

新增窄接口，避免 `MappingReconciler` 直接依赖 ES 客户端细节：

```java
public interface MappingPort {
    MappingSnapshot read(String logicalIndex) throws IOException;
    void put(String physicalIndex, String mappingJson) throws IOException;
}
```

`ElasticsearchOperationsMappingPort` 负责：

- 从本次选中的 `ElasticsearchOperations` 解出同一个 `ElasticsearchRestTemplate`，通过其 `execute` 和 RHLC 低层 `GET /_alias/{encodedName}` 解析目标；404 才按具体索引处理；
- alias 必须唯一解析到一个物理索引，多目标以 `AMBIGUOUS_ALIAS_TARGET` fail closed；不能解出同源 template 时以 `TARGET_RESOLUTION_UNAVAILABLE` fail closed；
- `IndexOperations.exists()` / `getMapping()` 只在解析出的具体物理索引上执行，snapshot 保留输入 logical name 和真实 singleton physical indices；
- `IndexOperations.putMapping(Document)` 提交增量 mapping；
- 对返回的 6.x type 包层做统一归一化；
- 不在端口层吞异常，交给 reconciler 形成 `FAILED_CONNECTIVITY` 或 `FAILED_ES`。

`MappingReconciler` 首次读取后固定 singleton physical index，并只向该物理索引 PUT；写后重新读取 logical alias。第二次目标与初始目标不同则返回 `POST_WRITE_TARGET_CHANGED`，不确认 additions，也不报告 `UPDATED`。

### 4.2 Delta 计算

新增纯函数 `MappingDeltaCalculator`：

输入：

- desired mapping；
- actual mapping；
- `conflict-policy`。

输出：

```java
public final class MappingDelta {
    private final Map<String, Object> additions;
    private final List<MappingConflict> conflicts;
    private final List<String> unchanged;
    private final List<String> ignored;
}
```

递归规则：

1. desired properties 中字段不在 actual：加入 additions，保留完整字段定义和子 properties；
2. 两侧字段存在且有效类型相同：加入 unchanged，并递归比较子 properties；
3. 两侧字段存在但有效类型不同：加入 conflict；
4. `object`、无 type 但有 properties 的节点按有效 object 归一；
5. analyzer、search_analyzer、normalizer、format、index、doc_values、nested/object 等不可兼容参数变化均为 conflict；
6. actual 中多出的字段不删除、不报告为新增冲突；启动补全只负责 desired → actual 的缺失侧；
7. `dynamic_templates` 不做自动新增或覆盖：实际缺失或内容不同均记录 `DYNAMIC_TEMPLATE_CONFLICT`，只允许人工处理；默认 `fail` 时不写该索引，`warn` 仅继续提交独立的 `properties` additions；
8. 空/非法 desired mapping 返回 `MAPPING_UNPARSED`，不调用 PUT；
9. delta 为空时返回 `NO_CHANGE`，绝不发送空 PUT。

### 4.3 冲突语义

典型冲突：

```text
properties.legs: object → nested
properties.code: text → keyword
properties.createdAt: long → date
properties.title.analyzer: standard → ik_max_word
```

输出必须包含：

- `indexKey`；
- logical index / physical indices；
- field path；
- actual type/关键属性摘要；
- desired type/关键属性摘要；
- `action=USE_ADHOC_REBUILD`。

完整 mapping JSON 不写日志，只在 dry-run/诊断对象中按需返回。

## 5. 启动生命周期

新增 `MappingReconcileBootstrapRunner`，结构与现有 `EsRebuildBootstrapRunner`/`MigrateBootstrapRunner` 一致：

```java
@EventListener(ApplicationReadyEvent.class)
public void onReady() {
    executor.submit(() -> {
        for (RebuildableIndexMeta meta : registry.listMetas()) {
            report(reconciler.reconcile(meta));
        }
    });
}
```

约束：

- 只在 `mode=client` 装配；
- 使用 `ListableBeanFactory` 非 eager 统计宿主 `ElasticsearchOperations`：0 个时 `SKIPPED_NO_CLIENT`，1 个时按 Bean 名称解析，超过 1 个时即使存在 `@Primary` 也返回 `AMBIGUOUS_CLIENT`；
- 没有 client 时每个索引或全局输出一次 `SKIPPED_NO_CLIENT`，不产生假成功；
- 每个索引独立处理，一个索引失败不阻塞下一个索引；
- runner 线程为 daemon，应用关闭时不阻塞；
- 单实例内串行处理，避免启动瞬间打满 ES；
- 多实例并发由 ES `PUT _mapping` 幂等性承接；重复启动第二次应得到 `NO_CHANGE`；
- 冲突不会调用 `put`（`fail` 默认）；
- `warn` 只提交安全 additions，冲突写入报告。

## 6. 报告与可定位性

### 6.1 结果结构

```java
public final class MappingReconcileReport {
    public enum Status {
        DISABLED, SKIPPED_NO_CLIENT, SKIPPED_INDEX_MISSING,
        NO_CHANGE, UPDATED, CONFLICT, MAPPING_UNPARSED,
        FAILED_CONNECTIVITY, FAILED_ES
    }
    private String indexKey;
    private String logicalIndex;
    private List<String> physicalIndices;
    private String source; // MAPPING_FILE | ANNOTATION_DERIVED
    private List<String> addedFields;
    private List<String> unchangedFields;
    private List<MappingConflict> conflicts;
    private Status status;
    private long startedAt;
    private long finishedAt;
}
```

### 6.2 日志关键词

成功：

```text
[MappingReconcile] indexKey=bond-info index=bond_info source=ANNOTATION_DERIVED added=3 unchanged=86 conflicts=0 status=UPDATED
```

无变化：

```text
[MappingReconcile] indexKey=bond-info index=bond_info added=0 unchanged=89 conflicts=0 status=NO_CHANGE
```

冲突：

```text
[MappingReconcile] indexKey=bond-info index=bond_info field=legs actual=object desired=nested status=CONFLICT action=USE_ADHOC_REBUILD
```

排障时固定按以下关键词定位：

```text
MappingReconcile
MAPPING_UNPARSED
SKIPPED_NO_CLIENT
SKIPPED_INDEX_MISSING
CONFLICT
USE_ADHOC_REBUILD
```

## 7. 配置元数据与集成文档

### 7.1 文档导航入口

新增：

```text
es-rebuild-spring-boot-starter/docs/integration/README.md
```

第一屏固定提供索引：

| 你要找什么 | 文档 |
|---|---|
| 5 分钟接入 | `quickstart.md` |
| 启动补 mapping | `mapping-auto-register.md` |
| 实体 `@Document/@Field/@Mapping` | `entity-mapping.md` |
| desired-state 复制到 QuoteHub | `desired-state-to-quotehub.md` |
| 配置完整表 | `configuration-reference.md` |
| 启动日志/冲突/网络问题 | `troubleshooting.md` |
| 类型冲突需要重建 | `mapping-conflict-to-adhoc.md` |

根 README、starter AGENTS、控制台 `integrationGuide.ts` 顶部都必须链接到该 index，不要求使用者在长 README 里全文搜索。

### 7.2 `quickstart.md`

固定步骤：

1. 添加 starter 和宿主 ES 依赖；
2. 配置实体 `@Document`；
3. 可选添加 `@Setting`/`@Mapping`；
4. 确保实体登记类能被扫描；
5. 启动应用；
6. 搜索日志 `[MappingReconcile]`；
7. 打开 `/internal/es/index/desired-state.html` 查看业务侧声明；
8. 如果发生类型冲突，进入 QuoteHub 选择目标集群并使用托管重建。

### 7.3 `mapping-auto-register.md`

必须包含：

- 默认开启配置；
- 如何关闭；
- `startup` 执行时机；
- mapping 来源优先级；
- 允许新增和禁止修改的差异；
- String/object/nested/date 示例；
- `conflict-policy=fail/warn` 对比；
- missing index 行为；
- 日志关键词和结果状态表；
- 多实例幂等语义。

### 7.4 `entity-mapping.md`

提供可复制示例：

```java
@Document(indexName = "bond_info")
public class BondInfo {
    @Field(type = FieldType.Keyword)
    private String issuerCode;

    @Field(type = FieldType.Text, analyzer = "ik_max_word")
    private String issuerName;

    @Field(type = FieldType.Nested)
    private List<BondLeg> legs;
}
```

明确说明：`List<Pojo>` 不自动变 nested；没有 `@Field` 时 starter 不猜业务语义。

### 7.5 `desired-state-to-quotehub.md`

完整链路：

```text
业务应用 /internal/es/index/desired-state.html
  → 复制期望配置
  → QuoteHub 选择真实目标集群
  → 重建与迁移 / 托管重建
  → 粘贴并解析
  → 核对目标、物理索引、期望/实际字段数
  → 处理冲突/风险
  → 选择追平策略并执行
```

特别说明：业务应用启动补 mapping 作用于业务应用自己的 ES；QuoteHub 托管重建作用于用户在 QuoteHub 选择的真实目标，二者不是同一个执行面。

### 7.6 `troubleshooting.md`

按日志关键词做目录：

```text
没有 MappingReconcile 日志
SKIPPED_NO_CLIENT
SKIPPED_INDEX_MISSING
MAPPING_UNPARSED
CONFLICT
FAILED_CONNECTIVITY
UPDATED 但新字段仍按默认映射
```

每个问题固定包含：现象 → 第一条命令/日志 → 根因 → 安全修法 → 是否需要 Adhoc 重建。

### 7.7 `configuration-reference.md`

配置表必须与 `EsRebuildProperties` 和 `additional-spring-configuration-metadata.json` 三方一致：

| 配置 | 默认 | 作用 |
|---|---|---|
| `es.rebuild.mapping.auto-register` | `startup` | 启动期补新增字段；`off` 关闭 |
| `es.rebuild.mapping.conflict-policy` | `fail` | `fail` 不写该索引；`warn` 写安全新增 |
| `es.rebuild.mapping.missing-index-policy` | `skip` | 索引不存在时跳过，不自动建索引 |

## 8. 测试策略

### 8.1 纯函数

- 新增字段；
- 一致字段；
- text/keyword、object/nested、date/long 冲突；
- analyzer/normalizer/format 冲突；
- nested 子 properties 新增；
- typed/typeless mapping 归一；
- dynamic_templates 缺失/一致/冲突；
- 空 mapping、非法 JSON、缺 properties；
- delta 为空不 PUT。

### 8.2 Reconciler

Fake `MappingPort` 验证：

- `UPDATED` 只调用一次 put；
- `NO_CHANGE` 不调用 put；
- 默认 fail 有冲突时零次 put；
- warn 有冲突时只提交安全 additions；
- 索引不存在按策略 skip；
- 读失败返回 `FAILED_CONNECTIVITY`；
- put 后二次读取确认；
- 第二次执行幂等。

### 8.3 Spring wiring

使用 `ApplicationContextRunner` 验证：

- client + `auto-register=startup` 装配 runner；
- `mode=console` 不装业务启动 reconciler；
- `auto-register=off` 不装或不执行；
- 默认属性为 `startup/fail/skip`；
- 非法配置启动校验明确失败；
- no `ElasticsearchOperations` 时生成 `SKIPPED_NO_CLIENT`，不影响 context ready。

### 8.4 文档一致性

新增 `integrationDocsContractTest` 或脚本检查：

- 文档 index 中 7 个入口文件真实存在；
- README/AGENTS/内嵌 guide 均出现 `/internal/es/index/desired-state.html`、`MappingReconcile`、`conflict-policy`；
- 默认值在 Java properties、metadata、配置参考文档三处一致；
- 文档无未完成占位符、Markdown fence 平衡、链接目标存在。

## 9. 明确不做

- 不在每次 save/index/bulk 前查询 mapping；
- 不自动修改已有字段类型、analyzer、normalizer、format；
- 不自动创建不存在的业务索引；
- 不把 Java String 自动推断成 keyword；
- 不在 client 模式引入 QuoteHub 控制集群；
- 不将完整 mapping JSON 写入启动日志；
- 不让 mapping conflict 静默成功；
- 不把本功能接入 Adhoc worker 或写重试切面。

## 10. 完成判据

1. 默认不配 mapping 开关时，业务应用 ready 后能对已存在索引执行一次安全对账；
2. 新增显式 `@Field` 字段可以自动补 mapping；
3. `@Mapping` 文件优先于注解推导；
4. 冲突不覆盖、不删除、不伪装成功；
5. 重复启动得到 `NO_CHANGE`；
6. client/console 模式边界清晰；
7. 默认值、日志关键词、配置元数据和文档入口一致；
8. 业务接入方能从文档 index 在 3 次点击内找到启动补 mapping、实体映射和冲突到 Adhoc 的说明；
9. Java 测试、Maven test/package、文档契约检查全部通过。
