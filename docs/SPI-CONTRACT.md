# 多源接入契约（SPI & Conventions）

> 面向：要给基础设施控制台接入**一个新来源**的后端工程师，以及实现控制台页面的前端工程师。
> 本文是「约定优先」的原文：先有契约，再有实现；配置与代码是唯一事实源，控制台只读。
> 运行基线：Java 21 / Spring Boot 3.4.13。自动配置由 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册。

## 1. 一句话模型

一个**来源（source）** = 一处注册声明（Nacos 配置 / 阿里云目录 / 自建集群 / 你的私有 CMDB）
被解析成的一组**资源坐标**（库、表、Topic、索引、实例），外加它声明的**匹配规则**与**优先级**。
跨源检索时按优先级合并：**数字小的先命中，重复资源只保留高优先级来源**。

## 2. SPI 接口（宿主实现，starter 装配）

先给全限定名——**这份文档此前只写类名，别人不知道要 import 什么**（2026-11-14 修正）：

| 接口 | 全限定名 | 职责 | 必选 |
|---|---|---|---|
| `InfrastructureSourceProvider` | `io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider` | 发现来源：`providerType()` + `discoverSources(scope)` → `InfrastructureSourceDiscovery`（含 `InfrastructureSource` 列表与失败码） | 是（每个 provider 类型一个） |
| `InfrastructureResourceScanner` | `io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner` | 按产品类型扫描资源并做只读验证：`productTypes()` / `scan(...)` / `verify(...)`，可选 `supportedResourceTypes(productType)` 声明能力 | 是（每个产品族一个） |
| `ResourceDetailPanelProvider` | `io.github.dengmeiluan.infra.detail.ResourceDetailPanelProvider` | 为特定产品补齐详情面板（只读信息） | 否 |
| `InfrastructureSecurityContext` | `io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext` | 当前用户与 WS 鉴权（`currentUser()` / `authenticateToken()`） | 是（缺则启动 fail-fast） |
| `InfrastructureAuditLogger` | `io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger` | 审计落库（默认 no-op，生产应实现） | 否（有默认） |
| `InfrastructureCache` | `io.github.dengmeiluan.infra.spi.InfrastructureCache` | 导出确认 token 的共享缓存（多实例必须实现） | 否（有默认） |

> **注意包的分工**：宿主必实现的鉴权/审计/缓存三个在 `spi` 包；
> 而**接入扩展点**（Provider / Scanner / 详情面板）在 `provider` / `scanner` / `detail` 包。
> 前者是「宿主接进来」，后者是「数据源接进来」——两件事，两个包。

### 三个必实现的最小签名

```java
// ① 宿主鉴权（缺则启动 fail-fast）
package com.yourhost.infra;

import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.InfraUser;

@Component
public class HostSecurityContext implements InfrastructureSecurityContext {
    @Override public InfraUser currentUser() { /* HTTP 链路；未登录返回 null */ }
    @Override public InfraUser authenticateToken(String token) { /* 每条 WS 消息都调，必须廉价 */ }
}
```

```java
// ② 一个新来源：把一处声明解析成来源
package com.yourhost.infra;

import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;

@Component
public class MySourceProvider implements InfrastructureSourceProvider {
    @Override public String providerType() { return "MY_CATALOG"; }
    @Override public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) { /* ... */ }
}
```

```java
// ③ 一个产品族的资源扫描 + 只读验证
package com.yourhost.infra;

import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;

@Component
public class MyResourceScanner implements InfrastructureResourceScanner {
    @Override public Set<String> productTypes() { return Set.of("MY_PRODUCT"); }
    // scan(...) / verify(...) 为 default 方法，按需覆盖
}
```

注册是**声明式**的：把实现类注册为 Spring Bean 即可，`InfrastructureSourceProviderRegistry` /
`InfrastructureResourceScannerRegistry` 在启动时收集；同类型重复注册直接启动失败
（因为 `@ConditionalOnMissingBean` 不适用于集合注入，静默覆盖会让「我明明注册了却不生效」
变成最难查的一类问题）。

## 3. 来源声明（控制台读的数据面）

控制台「接入与规则」页读 `GET {ctx}/api/infrastructure/resource-locator/sources`：

```jsonc
{
  "code": 200,
  "data": {
    "sources": [
      {
        "sourceId": "meta-catalog",            // 稳定标识（= 扫描状态表的 source_key）
        "sourceLabel": "元数据目录（PG）",       // 展示名
        "priority": 10,                        // 越小越先命中
        "itemCount": 11,                       // 该来源命中的资源数
        "keywordFields": ["resourceName", "logicalResourceName", "parentPaths"],
        "keywordMode": "contains",             // contains | glob | regex
        "rules": [
          { "field": "environment", "op": "in", "value": ["prd", "uat", "qa"] },
          { "field": "resourceType", "op": "in", "value": ["DATABASE", "TABLE"] }
        ],
        "contract": "source: meta-catalog\npriority: 10\nmatch:\n  fields: [...]\n  mode: contains\nrules:\n  - ...",
        "scanStatus": "SUCCESS",                 // SUCCESS | PARTIAL | FAILED；从未扫描为 null
        "lastSuccessAt": "2026-11-12T22:05:00"   // 最近一次成功扫描（展示用）
      }
    ]
  }
}
```

字段纪律：

- `sourceId` 必须是**稳定的**：它出现在扫描状态、审计与契约文本里，改名等于换来源。
- `priority` 是合并顺序的唯一依据，**不要用插入顺序冒充优先级**。
- `keywordFields` 是「关键词命中哪些字段」的声明；`keywordMode` 决定匹配方式。
- `rules` 是可读的命中条件（字段 / 操作符 / 值），用于解释「为什么这条资源属于这个来源」。
- `contract` 是**去掉数据**的声明原文（YAML 骨架），供接入方复制成自己的适配器起点——
  它不许包含任何地址、账号、令牌。

> 现状（2026-11-13）：本 starter **已提供该端点的默认实现**（`GET /sources` →
> `InfrastructureResourceLocatorService#sources`）。默认实现只报**已持久化的事实**：
>
> | 字段 | 默认实现的口径 |
> |---|---|
> | `sourceId` | 源注册表里的 `source_key`（opaque 摘要，扫描状态/审计/契约共用） |
> | `sourceLabel` | 注册表行的「产品 · 环境 · 注册别名」聚合；无行时退回来源键前缀 |
> | `priority` | **yml 可配置**：`infrastructure.resource-catalog.source-priority.{source_key}: 10`；未配置的来源按授权顺序 ×10 兜底。输出恒按 priority 升序（数字小的先命中） |
> | `itemCount` | 扫描状态表的 `resource_count`（未扫描为 0） |
> | `keywordFields` | **yml 可配置**：`infrastructure.resource-catalog.source-match-rules.{source_key}.fields`；未声明的来源回落内置默认 `resourceName` / `logicalResourceName` / `parentPath` |
> | `keywordMode` | **yml 可配置**：同上的 `.keyword-mode`（`contains` / `glob` / `regex`）；未声明回落 `contains` |
> | `rules` | 该来源实际产出的资源类型集合 + 环境（都来自注册表行），不编造条件 |
> | `contract` | 由上面字段生成的 YAML 骨架（去数据，可直接复制）；`match` 段**逐字取实际生效的规则**，复制即可回填 |
>
> 空授权集直接返回空列表（fail-closed，不触注册表查询）。单源部署若没有这份注册数据，
> 控制台收到空/404 后按约定降级为接入指引（**不是错误**）。

### 3.1 匹配规则自定义

```yaml
infrastructure:
  resource-catalog:
    source-priority:
      meta-catalog: 10
    source-match-rules:
      meta-catalog:
        fields: [resourceName, parentPath]   # 命中字段（顺序不影响语义）
        keyword-mode: contains               # contains | glob | regex
        enabled: true                        # false = 该来源不参与检索（目录里仍可见）
        conditions:                          # 固定的值命中条件（先于关键词过滤）
          - field: aliasText
            op: in
            value: [order, trade]
```

**白名单与失败语义**（这是本节最重要的一条）：

- `fields` / `conditions[].field` 必须在 `InfrastructureMatchRuleRegistry.KNOWN_FIELDS` 内；
  `op` 必须在 `KNOWN_OPS`（`in` / `eq` / `ne` / `prefix`）内。
- **且 `fields` 必须在检索口径内**（`SEARCHABLE_FIELDS`）。资源检索走 pg_search BM25，
  关键词**只命中投影的 `search_text` 列**，而该列的口径是 `resourceName + logicalResourceName
  + parentPath`（与 `InfraSearchDocMaintainer#buildResourceSearchText` 和 V5 迁移的存量回填
  逐字一致地维护）。`instanceName` / `namespaceId` / `dataId` 属于「认识但不可检索」——
  配了会**启动即失败**并给出定向理由。
- 为什么必须 fail-fast：一个拼错的字段名静默失效，代价是「搜不到东西却显示一切正常」。
  报文（`IllegalArgumentException`）里带可用字段清单，报文即修法。
- 多个字段是**与**语义（BM25 只检索一列拼接文本），不是「任一命中」。
- `glob` / `regex` 由服务端翻译成 pg_search 的正则/通配语法，不是把用户输入的 `*` / `?` 原样信任。

> 2026-11-13 之前这一段是写死的常量：`["resourceName","logicalResourceName","parentPath",
> "instanceName"] + contains`，其中 `instanceName` 从未进入检索投影——页面把一个不存在的能力
> 当成规则展示了两天。现在规则只有一个来源（yml），默认值里也删掉了它。

## 4. 四条硬约定

1. **优先级合并**：数字小的先命中；重复资源只保留高优先级来源，其余来源的副本仅作为出处。
2. **单源降级**：没有 `sources` 端点时，控制台渲染接入指引而不是报错——部署形态不同，不是故障。
3. **只读面**：控制台不写入任何来源配置。来源由 yml 白名单与 SPI Bean 声明，**配置与代码是唯一事实源**。
4. **白名单先行**：未登记的区域 / 实例 / 命名空间按 fail-closed 处理，不参与检索（宁可不显示，不许误显示）。

## 5. 新增一个来源：四步

```java
// 01 实现 Provider：把一处注册声明解析成来源
@Component
public class MyCmbdSourceProvider implements InfrastructureSourceProvider {
    @Override public InfrastructureProviderType providerType() { return InfrastructureProviderType.SELF_HOSTED; }

    @Override public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
        // 读出你的一处注册声明（例如 CMDB 的一行），映射成 InfrastructureSource：
        // sourceKey / productType / environment / regionId / instanceName / namespaceId / ...
        return InfrastructureSourceDiscovery.success(sources, Instant.now());
    }
}

// 02 实现 Scanner：按产品类型产出资源身份，并声明能验证什么
@Component
public class MyCmbdResourceScanner implements InfrastructureResourceScanner {
    @Override public Set<InfrastructureProductType> productTypes() { return EnumSet.of(InfrastructureProductType.MYSQL); }
    @Override public InfrastructureScanBatch scan(InfrastructureSource source, Set<InfrastructureResourceType> types) { /* ... */ }
    @Override public InfrastructureVerificationResult verify(InfrastructureSource source,
            InfrastructureVerificationTarget target, InfrastructureVerifyScope scope) { /* 只读探测 */ }
}

// 03 声明规则：匹配字段 / 关键字模式 / 命中条件（写进你的来源声明，或由 sources 端点派生）

// 04 登记来源：在宿主 yml 里登记区域/实例/命名空间白名单，重启即生效
```

## 6. 自检

- 启动日志无 `InfrastructureSpiGuard` 异常（缺 `InfrastructureSecurityContext` 会 fail-fast）。
- `GET /api/infrastructure/resource-locator/options` 的 `refreshSources` 含你的来源。
- 资源检索只返回白名单内的坐标；跨源重复资源只出现一次，且来自最小优先级。
- 「接入与规则」页能列出你的来源、优先级、匹配字段与契约骨架（多源宿主）。
- 审计：`InfrastructureAuditLogger` 能看到刷新/验证记录（缺省 no-op 时为空，属合规缺口）。
