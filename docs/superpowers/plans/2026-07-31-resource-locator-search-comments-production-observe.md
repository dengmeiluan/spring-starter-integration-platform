# 实施计划：资源定位检索模式、表与字段备注、生产只读观测

设计文档：`docs/superpowers/specs/2026-07-31-resource-locator-search-comments-production-observe-design.md`

工作目录：`D:\idea_project\quotehub\.worktrees\infrastructure-validation`

## 0. 对设计文档的偏离说明

写计划期间逐一核对了真实代码，发现设计文档有 8 处与代码不符或不可行；阶段 B 执行期间又发现 4 处（#9-#12），阶段 C 执行期间发现 9 处（#13-#21）。本计划按下列修正执行，设计文档不再回改。

| # | 设计文档说法 | 真实情况 | 本计划采用 |
|---|---|---|---|
| 1 | 请求 DTO 是 `InfrastructureResourceSearchRequest` | 该类不存在，真实类是 `com.quotehub.admin.dto.InfrastructureResourceQuery`（`@Data extends PageQuery`） | 改 `InfrastructureResourceQuery` |
| 2 | `SearchWhere` 被 2 个 select 引用 | 被 3 个引用：`selectGroupPage`、`countGroups`、`selectLatestSeenAt`，其中 `selectLatestSeenAt` 的调用点（ServiceImpl `latestFilteredCatalogTime`）只设置 `catalogOrigin` + `allowedCatalogLocations`，`matchMode` 必为 null | XML 用 `<choose>`，`<otherwise>` 兜底走包含匹配，对 null 容错 |
| 3 | 生产 NACOS 有 4 道闸 | 还有第 5 道：`InfrastructureResourceLocatorServiceImpl#normalizeQuery` 中 `environments.contains("prod") && !hasBoth(access)` 直接 `scopeForbidden()`，即搜索生产就要求 config 权限 | 一并改为只要求 view |
| 4 | 在 `DatabaseResourceScanner` 直接调用 `InfrastructureSafeText` 清洗备注 | `InfrastructureSafeText` 是 `catalog` 包内的 package-private `final class`，`scanner` 包不可见 | 在 `catalog` 包新增 `public final class InfrastructureCommentText` 作为对外门面，内部委托 `InfrastructureSafeText` |
| 5 | `VERIFY` 属于只需 view 的观测动作 | `InfrastructureResourcePolicy#requiresConfig` 包含 `VERIFY`，即 VERIFY 在所有环境都需要 config，与 prod 无关 | 观测组只含 `OPTIONS`、`SEARCH`、`DETAIL`；`VERIFY` 保持需要 config，不放宽 |
| 6 | 表备注加在抽屉的「定位概览」`Descriptions` 里 | 「定位概览」的数据源是 `detail.resource`，`tableComment` 来自独立加载的 `tableMetadata`（需先选中结构变体才有），放在概览里会长期空白 | 表备注放在「字段结构与索引」段落头，与 `tableMetadata` 同生命周期 |
| 7 | 匹配模式值写入 URL query | `ResourceLocatorPage.tsx` 全文没有任何 URL state（只有 2 处 `navigate`），keyword 和其余筛选项都不进 URL | **用户已确认做完整版**：keyword、matchMode 与全部筛选项一并同步进 URL，并提供可分享链接，见 Task A5 |
| 8 | 4 处后端测试类路径写在 `service/infrastructure/` 下 | 实际分别在 `service/infrastructure/catalog/`、`mapper/`、`service/infrastructure/provider/`；`InfrastructureResourceScanSchedulerTest` 根本不存在 | 已逐处改为真实路径；scan scheduler 测试按新建处理，放 `service/infrastructure/catalog/` |
| 9 | 计划 Task A5 要求「浏览器不支持 clipboard 时禁用复制按钮并用 title 说明」 | `frontend/src/utils/clipboard.ts` 的 `writeClipboardText` 已内置 `document.execCommand('copy')` 兜底，只在两条路径都失败时抛错；禁用会误伤仍能走 legacy 路径的浏览器 | 直接调用 `writeClipboardText`，失败走 `messageApi.error`，不加 `disabled` |
| 10 | 阶段 B 只需新增字段，未提及既有安全断言 | 两处既有测试把 `comment` 列为表结构契约的**禁词**：`InfrastructureResourceLocatorServiceImplTest` 断言序列化 JSON 不含 `comment`，`frontend/tests/infrastructureApiContract.test.ts` 断言契约不含 `comment:` | 从两处禁词表移除 `comment`（`default`/`ddl`/`expression`/`endpoint`/`username`/`password` 全部保留），并各补一条正向断言证明备注字段确实透出；备注的安全性由 `InfrastructureCommentText` 丢弃凭据形态文本来保证 |
| 11 | B2 / B3 / B4 分三个 TDD 周期 | 三者在同一批文件上互相牵制：字段查询加第 10 列后既有 fixture 必须补齐，VO 构造器形参同时被表备注和字段备注改动 | 后端部分合并为一个红-绿周期（B2+B3+B4 后端），B4 前端部分单独一个周期 |
| 12 | `readTableComment(source, target, connection, postgres)` | `source` 在方法体内没有任何用途 | 签名去掉 `source`，改为 `readTableComment(target, connection, postgres)` |
| 13 | Nacos 登记链路对生产直接抛 `SCOPE_FORBIDDEN` | 观测开关关闭时抛 `SCOPE_FORBIDDEN` 会改变既有错误码，原路径返回的是 `SOURCE_REGISTRATION_INVALID` | `requireNacosObservationEnvironment` 在观测关闭时委托既有 `requireNacosEnvironment`，逐字保留 `SOURCE_REGISTRATION_INVALID` |
| 14 | 生产登记校验只有一处入口 | 注册校验层实际有两处等价入口，只改一处会留下绕过口 | 按用户裁决采用方案 2，两处均追加重载 |
| 15 | Task C3 只需放开 scheduler 与搜索门控 | 计划遗漏了 `environments.add("prod")` 这道前置门，不加则 prod 永远不进候选环境集合，后续门控全是死代码 | 补上 `environments.add("prod")` 前置门 |
| 16 | `productionObservationEnabled()` 可复用 `requireCatalogEnabled()` | 复用会让目录未启用时的错误码从既有值变成目录未启用错误，破坏「开关关闭时行为逐字一致」 | `productionObservationEnabled()` 只读配置，不调 `requireCatalogEnabled()` |
| 17 | Tier 2 守卫注入 `scanInsideResolver`、`tableMetadata`、`verifyResolved` 三处 | `captureProof`（在 `verifyResolved` 内）是数据库 permission proof 的**唯一生产者**，而观测模式下 prod `VERIFY` 被 `requireProductionAction` 拦截（`VERIFY` 不在观测动作组）。注入 `verifyResolved` 会形成「要 proof 才能 verify、但只有 verify 能造 proof」的死锁，整个特性变死代码，还会打破既有用例 `prodInstanceVerifyUsesProdDomainAndSurvivesProofCaptureFailure` | `verifyResolved` **完全不动**，只注入前两处；守卫内部先调 `captureProof` 自举，让只读扫描本身成为 proof 的产生者 |
| 18 | 只读凭证检查放在 `openConnection` **之前** | 会抢在 `prepareReadOnlySession` 的 verifier 之前返回，把既有 prod 拒绝路径的错误码从 `READONLY_VERIFICATION_FAILED` 改成 `READONLY_CREDENTIAL_REQUIRED`（既有用例 `missingCredentialOrUnverifiedProductionCredentialKeepsInstanceAndDoesNotListMetadata` 实测回归） | 整个守卫合并为单个 `requireProductionObservation`，放在 `prepareReadOnlySession` **之后**：verifier 先跑，既有拒绝路径逐字保留，只收紧「读写凭证但 grant 校验恰好通过」这个原本被放行的口子 |
| 19 | 伪代码用 `resolved.getConnectionId()` | `ResolvedInfrastructureConnection` 没有该方法，connectionId 在 `SourceLocator` 上 | 改为 `resolved.getSource().getConnectionId()` |
| 20 | proof 判据只查 `isProven()` + `PROVEN_OBSERVE_ONLY` | 决策记录明确要求过期 proof 也拒绝，伪代码漏了 | 补 `proof.isExpired(now)`，并照 `InfrastructureBatchExportService#requireProdHandoffProof` 既有先例去掉冗余的 `isProven()`；新增用例 `productionTableMetadataRejectsExpiredObserveOnlyProof` 专门覆盖 |
| 21 | Task C5 直接给刷新按钮与实时搜索加 `disabled` + `title` | 三点与代码不符：刷新按钮原有三分支 title 表达式内联在 tsx 里，直接加条件会变四层嵌套三元；实时搜索的 prod 拒绝 `liveSearchReadiness` **本就实现**（返回 `visible: true` + 提示「实时搜索只支持 dev/qa/uat 测试环境」）；本项目 AntD 6 的 `Alert` 用 `title`/`description`，不是 `message` | 刷新按钮的可用性与文案抽成纯函数 `catalogRefreshAffordance`（目录级阻塞优先、其次生产说明），决策逻辑落在 `resourceLocatorView.test.ts`；实时搜索不改代码，只补回归断言；Alert 用 `title` + `description`；既有契约断言从 `canRefreshCatalog(...)` 形状同步更新到新形状，意图不变 |

## 1. 执行顺序与依赖

三个阶段互不依赖，但按下面顺序执行，前两阶段可独立交付验证：

- **阶段 A 检索匹配模式**：纯主库目录查询，不碰凭据与生产，风险最低。
- **阶段 B 表备注与字段备注**：只扩展实时 JDBC 读取，零 DDL。
- **阶段 C 生产只读观测**：改动权限闸门，风险最高，且有一项运维前提未确认（见第 5 节），放最后。

## 2. 阶段 A：检索匹配模式

### Task A1：新增匹配模式枚举与请求字段

**测试先行** — `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImplTest.java`

新增用例：

1. `searchRejectsUnknownMatchModeShapedKeywordUnchanged`：`matchMode` 为 null 时，行为与现在完全一致（断言 mapper 收到的 `InfrastructureCatalogQuery#getMatchMode()` 为 `CONTAINS`）。
2. `searchNormalizesExactMatchModeWithoutLikeWildcards`：`matchMode = EXACT` 且 keyword 含 `%` 与 `_` 时，mapper 收到的 `keyword` 是未转义原文，`keywordLike` 为 null。
3. `searchNormalizesPrefixMatchModeWithEscapedKeyword`：`matchMode = PREFIX`，mapper 收到 `keywordLike` 为转义后值。

**实现**

新建 `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureMatchMode.java`：

```java
package com.quotehub.admin.service.infrastructure.catalog;

public enum InfrastructureMatchMode {
    CONTAINS, EXACT, PREFIX
}
```

放在 `catalog` 包的理由：与 `InfrastructureProductType`、`InfrastructureResourceType`、`InfrastructureCatalogAction` 同包，且 `dto` 包已经 import 该包（现有 3 个枚举都是这么引的）。

改 `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceQuery.java`，在 `keyword` 之后新增：

```java
    private InfrastructureMatchMode matchMode;
```

不加 `@Size`，不给默认值。null 语义 = `CONTAINS`，由服务层归一化，这样老客户端与新客户端行为一致。

### Task A2：归一化层与持久化查询对象承载模式

**测试先行** — 复用 A1 的三条用例（它们断言的就是 mapper 参数）。

**实现**

改 `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogQuery.java`（它在 `catalog` 包，不在 `dto` 包，与 `InfrastructureMatchMode` 同包，无需 import）：

- 字段列表在 `keywordLike` 之后新增 `String keyword;` 与 `InfrastructureMatchMode matchMode;`
- `@Builder` 构造器同步加这两个形参，位置与字段顺序一致
- 构造器内 `this.matchMode = matchMode == null ? InfrastructureMatchMode.CONTAINS : matchMode;`

在构造器里兜底而不是在调用方兜底，是为了让第二个调用点 `latestFilteredCatalogTime`（只设 `catalogOrigin` + `allowedCatalogLocations`）自动拿到 `CONTAINS`，XML 不必依赖 `<otherwise>` 兜底也能正确。`<otherwise>` 仍然保留作为第二道防线。

改 `InfrastructureResourceLocatorServiceImpl.java`：

- `NormalizedQuery`（private static final class，约 L2166）字段列表新增 `final String keyword;` 与 `final InfrastructureMatchMode matchMode;`，构造器同步扩展。
- `normalizeQuery`（约 L945）末尾的 `return new NormalizedQuery(...)` 改为同时传 3 个值：
  - `matchMode` = `query.getMatchMode() == null ? InfrastructureMatchMode.CONTAINS : query.getMatchMode()`
  - `keyword` = `normalizedKeyword`（未转义原文，供 `EXACT` 使用）
  - `keywordLike` = `matchMode == EXACT ? null : (normalizedKeyword == null ? null : escapeLike(normalizedKeyword))`
- keyword 的长度校验、`hasIsoControl`、`isCredentialShaped` 三道校验位置不动，对所有模式生效。
- `search()` 里的 `InfrastructureCatalogQuery.builder()`（约 L227）追加 `.keyword(normalized.keyword)` 与 `.matchMode(normalized.matchMode)`。
- `latestFilteredCatalogTime` 里的 builder（约 L1462）不动。

**决策记录**：`EXACT` 走等值比较，不做 LIKE 转义，因此 `keywordLike` 置 null，避免 XML 里两个字段同时非空造成歧义。

### Task A3：Mapper XML 三分支匹配 + 加入 parent_path

**测试先行** — `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureResourceMapperContractTest.java`

该测试类是契约测试，断言 XML 渲染出的 SQL 文本。新增用例：

1. `searchWhereRendersContainsMatchByDefault`：`matchMode` 为 null 时渲染出 3 个 `LIKE CONCAT('%'` 片段（`logical_resource_name`、`resource_name`、`parent_path`）。
2. `searchWhereRendersExactMatchWithoutLike`：`EXACT` 时渲染出 `= #{query.keyword}` 且不含 `LIKE`。
3. `searchWhereRendersPrefixMatchWithoutLeadingWildcard`：`PREFIX` 时渲染出 `LIKE CONCAT(#{query.keywordLike}, '%')` 且不含 `CONCAT('%'`。
4. `latestSeenAtQueryWithoutMatchModeRendersContainsBranch`：模拟 `latestFilteredCatalogTime` 的 builder 只设两个字段，断言渲染不抛异常。

**实现** — `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`，替换 `SearchWhere` 中的 keyword 判断块（约 L106-109）：

```xml
            <choose>
                <when test="query.matchMode != null and query.matchMode.name() == 'EXACT'
                        and query.keyword != null and query.keyword != ''">
                    and (logical_resource_name = #{query.keyword}
                         or resource_name = #{query.keyword}
                         or parent_path = #{query.keyword})
                </when>
                <when test="query.matchMode != null and query.matchMode.name() == 'PREFIX'
                        and query.keywordLike != null and query.keywordLike != ''">
                    and (logical_resource_name LIKE CONCAT(#{query.keywordLike}, '%') ESCAPE '\\'
                         or resource_name LIKE CONCAT(#{query.keywordLike}, '%') ESCAPE '\\'
                         or parent_path LIKE CONCAT(#{query.keywordLike}, '%') ESCAPE '\\')
                </when>
                <otherwise>
                    <if test="query.keywordLike != null and query.keywordLike != ''">
                        and (logical_resource_name LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\'
                             or resource_name LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\'
                             or parent_path LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\')
                    </if>
                </otherwise>
            </choose>
```

三点说明：

- `<otherwise>` 内层保留 `<if>`，因为 keyword 为空是常态（`selectLatestSeenAt` 与无关键字搜索），此时不能拼出任何条件。
- `ESCAPE '\\'` 沿用当前文件里的写法，不改转义约定。
- `EXACT` 不加 `BINARY` 也不加 `COLLATE`，大小写敏感性跟随 `infra_resource_catalog` 列的排序规则（主库 MySQL 默认不区分大小写）。这是设计文档已确认的决策。

`parent_path` 三个分支都加，落实设计文档确认的检索字段范围（现有 2 列 + `parent_path`，不加 `resource_key`，备注不参与检索）。

### Task A4：前端匹配模式切换器

**测试先行** — `frontend/tests/resourceLocatorPageContract.test.ts`

新增断言：`ResourceLocatorPage.tsx` 源码包含 `MATCH_MODE_OPTIONS`，且 `Space.Compact` 出现在主搜索区域。契约测试目前的风格就是对源码做结构断言，保持一致。

**实现**

`frontend/src/api/infrastructure.ts`：

```ts
export type InfrastructureMatchMode = 'CONTAINS' | 'EXACT' | 'PREFIX';
```

`InfrastructureResourceQuery` 接口在 `keyword?: string;` 之后加 `matchMode?: InfrastructureMatchMode;`。

`frontend/src/pages/infrastructure/resourceLocatorView.ts` 新增导出：

```ts
export const MATCH_MODE_OPTIONS = [
  { value: 'CONTAINS', label: '包含', hint: '名称中任意位置包含关键字' },
  { value: 'EXACT', label: '精确', hint: '名称与关键字完全一致' },
  { value: 'PREFIX', label: '前缀', hint: '名称以关键字开头' },
] as const;
```

`ResourceLocatorPage.tsx`：

- 新增 `const [matchMode, setMatchMode] = useState<InfrastructureMatchMode>('CONTAINS');`
- `applyKeyword`（约 L374）改为同时写入两个筛选值：`updateFilter('keyword', keyword || undefined)` 与 `updateFilter('matchMode', keyword ? matchMode : undefined)`。keyword 为空时不下发 matchMode，避免无意义参数。
- 切换模式时若已有 keyword，立即重查：`onChange` 里 `setMatchMode(value)` 后调用 `applyKeyword(keywordInput)`。这样用户切模式不需要再按一次回车。
- 主搜索框（约 L1329）包进 `Space.Compact`，`Select` 放在 `Input.Search` 左侧：

```tsx
<Space.Compact className="infra-locator-search">
  <Select
    aria-label="检索匹配模式"
    disabled={catalogQueryBlocked}
    value={matchMode}
    options={MATCH_MODE_OPTIONS.map((option) => ({
      value: option.value, label: option.label, title: option.hint,
    }))}
    onChange={(value) => { setMatchMode(value); applyKeyword(keywordInput); }}
  />
  <Input.Search ... />
</Space.Compact>
```

`<Input.Search ... />` 表示现有的全部属性（`aria-label`、`allowClear`、`disabled`、`placeholder`、`value`、`onChange`、`onSearch`）逐字保留，只把它包进 `Space.Compact`。

`Space.Compact` 的用法参考 `frontend/src/pages/market-tools/DmDictPage.tsx` L272-304（同样是 `Input` + `Select` 组合）。

`frontend/src/styles/global.css`（或该页已有的样式文件）加 `.infra-locator-search .ant-select { width: 96px; }`，其余尺寸交给 `Space.Compact` 自适应。颜色一律走现有 CSS 变量，不新增硬编码色值。

### Task A5：筛选状态与 URL 同步（可分享链接）

用户已确认做完整版：keyword、matchMode 与全部筛选项一并进 URL。

**测试先行** — 新建 `frontend/tests/resourceLocatorUrlState.test.ts`

把解析与序列化抽成纯函数放在 `resourceLocatorView.ts`，测试直接测纯函数，不渲染组件（与现有 `resourceLocatorView.test.ts` 风格一致）：

1. `parsesEmptySearchParamsToDefaultQuery`：空 URL 解析为 `{ pageNum: 1, pageSize: 20 }`。
2. `parsesKeywordAndMatchMode`：`?q=sys_user&mode=EXACT` 解析出两个字段。
3. `fallsBackToContainsForUnknownMatchMode`：`?mode=DROP+TABLE` 回落 `CONTAINS`。
4. `dropsUnknownStructureStatus`：非白名单值被丢弃，合法值保留。
5. `capsListParametersAtTen`：列表参数超过 10 个值时截断，对齐后端 `@Size(max = 10)`。
6. `clampsInvalidPagination`：`?page=0&size=99999` 回落默认值。
7. `serializesOnlyNonDefaultValues`：默认查询序列化为空串。
8. `roundTripsFullQuery`：全字段查询序列化再解析等于原值。
9. `structureWhitelistMatchesFilterOptions`：白名单 Set 与 `STRUCTURE_FILTER_OPTIONS` 的值集合逐一相等，防两处漂移。

**实现**

先把 `STRUCTURE_FILTER_OPTIONS`（目前在 `ResourceLocatorPage.tsx` 约 L203-208，未导出）移到 `resourceLocatorView.ts` 并 `export`，Page 改为 import。结构状态白名单从它派生，保证单一事实源。

`resourceLocatorView.ts` 新增：

```ts
export const DEFAULT_PAGE_SIZE = 20;
const MAX_LIST_VALUES = 10;
const MATCH_MODE_VALUES = new Set<InfrastructureMatchMode>(['CONTAINS', 'EXACT', 'PREFIX']);
const STRUCTURE_STATUS_VALUES = new Set<InfrastructureStructureStatus>(
  STRUCTURE_FILTER_OPTIONS.map((option) => option.value),
);

export function parseLocatorQuery(params: URLSearchParams): InfrastructureResourceQuery;
export function serializeLocatorQuery(query: InfrastructureResourceQuery): URLSearchParams;
```

URL 参数名：`q`（keyword）、`mode`（matchMode）、`env`、`product`、`type`、`structure`、`page`、`size`。列表类参数用逗号分隔。

校验策略分两档，这是有意为之的区分：

- `mode`、`structure`、`page`、`size` 是前端已知的固定枚举或数值，做严格白名单与范围校验，非法值直接回落默认。
- `env`、`product`、`type` 的合法值来自异步加载的 `/options`，首屏解析时拿不到，因此只做去空白、去空值、去重、截断到 10 个。非法值交给后端拒绝（`requireEnvironments` / `requireProducts` 返回 `INVALID_REQUEST`，前端已有错误码映射）。前端不是安全边界，后端才是。

`ResourceLocatorPage.tsx`：

- 导入改为 `import { useNavigate, useSearchParams } from 'react-router';`，与 `frontend/src/pages/gitlab/BranchManagementPage.tsx` L14 同一导入源。
- 新增 `const [searchParams, setSearchParams] = useSearchParams();`
- 三个 state 的初值改为只在首次挂载时读 URL：

```ts
const initialQuery = useRef(parseLocatorQuery(searchParams)).current;
const [query, setQuery] = useState<InfrastructureResourceQuery>(initialQuery);
const [keywordInput, setKeywordInput] = useState(initialQuery.keyword || '');
const [matchMode, setMatchMode] = useState<InfrastructureMatchMode>(
  initialQuery.matchMode || 'CONTAINS');
```

- 新增单向同步 effect：

```ts
useEffect(() => {
  setSearchParams(serializeLocatorQuery(query), { replace: true });
}, [query, setSearchParams]);
```

- `resetFilters`（约 L485-488）补上 `setMatchMode('CONTAINS')`，URL 由上面的 effect 自动清空，不要再单独调 `setSearchParams`。
- 工具栏在重置筛选按钮旁边新增复制筛选链接按钮，实现参照 `BranchManagementPage.tsx` L288-299 的 `buildShareUrl` + `navigator.clipboard.writeText` 模式，成功后用 `messageApi.success` 提示。没有 `navigator.clipboard` 时禁用按钮并用 title 说明原因，不隐藏。

**关键决策：单向同步而不是双向。** URL 只在首次挂载读一次，之后 state 单向写 URL 且用 `replace: true`。

两个理由：双向会引入 URL → state → URL 循环，需要额外的脏值比较才能打破；不用 `replace: true` 则每改一次筛选就往浏览器历史里压一条，用户想离开页面要按十几次后退。代价是浏览器后退不恢复筛选状态，这与 `BranchManagementPage.tsx` 的现有行为一致。

**为什么必须校验 URL 参数**：URL 是用户可编辑的输入面。不校验会让脏值直达后端产生大量 `INVALID_REQUEST`；尤其是 `page` / `size` 被塞成超大值时会撞上 `normalizeQuery` 的 `offset + pageSize > maxSearchGroups` 校验，体验上表现为打开链接就报错且看不出原因。

**阶段 A 验证**

```
cd backend
mvn -o -q -Dtest=InfrastructureResourceMapperContractTest -DfailIfNoTests=false test
mvn -o -q -Dtest=InfrastructureResourceLocatorServiceImplTest -DfailIfNoTests=false test
cd ../frontend
npx tsc -p tsconfig.app.json --noEmit
node --test --test-reporter=tap "tests/*.test.ts"
npm run build
```

浏览器验证：关键字 `sys_user`，三种模式结果集依次收窄；精确模式下输入 `sys_us` 应为空结果；表格滚动时 `window.scrollY` 保持 0。

## 3. 阶段 B：表备注与字段备注

### Task B1：备注文本清洗门面

**测试先行** — 新建 `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCommentTextTest.java`

用例：

1. `sanitizeReturnsNullForBlankInput`：null、空串、纯空白都返回 null。
2. `sanitizeStripsIsoControlCharacters`：含 `\u0000`、`\n`、`\t` 的输入，控制字符被替换为单个空格并折叠。
3. `sanitizeRejectsCredentialShapedComment`：形如 `password=abc123` 的备注返回 null（不是原文，也不是脱敏串）。
4. `sanitizeTruncatesBeyondMaxLength`：超长输入按 `maxLength` 截断。

**实现** — 新建 `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCommentText.java`

```java
package com.quotehub.admin.service.infrastructure.catalog;

public final class InfrastructureCommentText {

    public static final int MAX_COMMENT_LENGTH = 512;

    private InfrastructureCommentText() {
    }

    public static String sanitize(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        StringBuilder builder = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int index = 0; index < raw.length(); index++) {
            char current = raw.charAt(index);
            if (Character.isISOControl(current) || current == ' ') {
                pendingSpace = builder.length() > 0;
                continue;
            }
            if (pendingSpace) {
                builder.append(' ');
                pendingSpace = false;
            }
            builder.append(current);
            if (builder.length() >= maxLength) {
                break;
            }
        }
        String value = builder.toString();
        if (value.isEmpty() || InfrastructureSafeText.isCredentialShaped(value)) {
            return null;
        }
        return value;
    }
}
```

三点决策：

- 门面放 `catalog` 包，因为 `InfrastructureSafeText.isCredentialShaped` 是包内可见的；`scanner` 包已经 import 了 `catalog` 包的多个类，依赖方向合法。
- 凭据形态的备注直接返回 null 而不是脱敏串。备注是运维自己写的说明文字，出现 `password=` 只可能是误填，丢弃比展示可疑内容安全。
- 控制字符折叠成空格而不是直接删，避免 `a\nb` 被拼成 `ab` 造成语义误导。

### Task B2：MySQL 与 PostgreSQL 表备注查询

**测试先行** — `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScannerTest.java`

新增用例：

1. `mysqlTableMetadataReadsTableCommentWithBoundParameters`：mock `connection.prepareStatement(DatabaseResourceScanner.MYSQL_TABLE_COMMENT_SQL)`，断言 `setString(1, "app")`、`setString(2, "orders_00")`，且返回的 `metadata.getTableComment()` 等于清洗后的值。
2. `postgresTableMetadataReadsTableCommentWithBoundParameters`：同上，用 `POSTGRES_TABLE_COMMENT_SQL`。
3. `tableMetadataToleratesMissingTableComment`：备注查询返回空结果集时 `getTableComment()` 为 null，其余字段正常。
4. `tableMetadataToleratesTableCommentQueryFailure`：备注查询抛 `SQLException` 时不影响字段与索引读取，`getTableComment()` 为 null。

**必须同步修改的既有用例**：`mysqlTableMetadataUsesBoundExactTableQueriesAndReturnsOrderedSafeFields`（约 L164-214）与对应的 PG 用例。它们的 `rows(new String[][]{...})` fixture 每行 9 个元素，字段查询加第 10 列后必须补齐第 10 个元素，否则 `rows.getString(10)` 越界。同时这些用例需要为新增的备注查询补一个 mock（否则 `prepareStatement` 返回 null 抛 NPE）。

**实现** — `DatabaseResourceScanner.java`

新增两个常量（紧跟在各自的 `TABLE_IDENTITY_SQL` 之后）：

```java
    public static final String MYSQL_TABLE_COMMENT_SQL =
            "SELECT table_comment FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' AND table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys')";
```

```java
    public static final String POSTGRES_TABLE_COMMENT_SQL =
            "SELECT table_description.description "
                    + "FROM pg_catalog.pg_class table_class "
                    + "JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.oid = table_class.relnamespace "
                    + "LEFT JOIN pg_catalog.pg_description table_description "
                    + "ON table_description.objoid = table_class.oid "
                    + "AND table_description.objsubid = 0 "
                    + "WHERE table_class.relkind IN ('r','p') "
                    + "AND namespace.nspname = ? AND table_class.relname = ? "
                    + "AND namespace.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND namespace.nspname NOT LIKE 'pg_toast%'";
```

PG 不用 `to_regclass` 或 `::regclass`：前者在旧版本不存在，后者对不存在的表抛异常。走 `pg_namespace` + `pg_class` + `pg_description` 显式 join，表不存在时自然是空结果集。这是设计文档已确认的决策。

`readTableMetadata`（约 L619）在读字段之前插入表备注读取，包在独立的 try/catch 里：

```java
        String tableComment = readTableComment(source, target, connection, postgres);
```

新增私有方法，`SQLException` 就地吞掉返回 null：

```java
    private String readTableComment(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection,
            boolean postgres) {
        String sql = postgres ? POSTGRES_TABLE_COMMENT_SQL : MYSQL_TABLE_COMMENT_SQL;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                return InfrastructureCommentText.sanitize(
                        rows.getString(1), InfrastructureCommentText.MAX_COMMENT_LENGTH);
            }
        } catch (SQLException exception) {
            return null;
        }
    }
```

**决策记录**：备注读取失败不能让整个表结构查询失败。备注是增益信息，字段和索引才是这个接口的核心价值；某些只读账号可能没有 `pg_description` 的读权限。

### Task B3：字段备注

**实现** — `DatabaseResourceScanner.java`

`MYSQL_TABLE_COLUMNS_SQL` 的 SELECT 列表末尾追加 `column_comment`（第 10 列）：

```java
            "SELECT ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, "
                    + "is_nullable, extra, generation_expression, column_comment "
```

`POSTGRES_TABLE_COLUMNS_SQL` 追加第 10 列并新增三个 LEFT JOIN：

```java
            "SELECT columns.ordinal_position, columns.column_name, columns.udt_name, "
                    + "columns.character_maximum_length, columns.numeric_precision, "
                    + "columns.numeric_scale, columns.is_nullable, columns.is_generated, "
                    + "columns.identity_generation, column_description.description "
                    + "FROM information_schema.columns columns "
                    + "JOIN information_schema.tables tables "
                    + "ON tables.table_schema = columns.table_schema "
                    + "AND tables.table_name = columns.table_name "
                    + "LEFT JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.nspname = columns.table_schema "
                    + "LEFT JOIN pg_catalog.pg_class table_class "
                    + "ON table_class.relnamespace = namespace.oid "
                    + "AND table_class.relname = columns.table_name "
                    + "LEFT JOIN pg_catalog.pg_attribute attribute "
                    + "ON attribute.attrelid = table_class.oid "
                    + "AND attribute.attname = columns.column_name "
                    + "LEFT JOIN pg_catalog.pg_description column_description "
                    + "ON column_description.objoid = table_class.oid "
                    + "AND column_description.objsubid = attribute.attnum "
                    + "WHERE tables.table_type = 'BASE TABLE' "
```

`WHERE` 之后的四行（`columns.table_schema = ?`、`columns.table_name = ?`、`NOT IN ('information_schema','pg_catalog')`、`NOT LIKE 'pg_toast%'`）以及 `ORDER BY columns.ordinal_position` 逐字保留，不修改。

**关键决策**：字段备注按 `pg_attribute.attname` 关联，而不是用 `columns.ordinal_position` 直接当 `objsubid`。表经历过 `DROP COLUMN` 后，`information_schema.columns.ordinal_position` 是重新编号的连续序号，而 `pg_attribute.attnum` 保留空洞，两者会错位，导致备注挂到错误的字段上。

`readTableMetadata` 内构造 `TableColumnMetadata` 时追加一个参数：

```java
                            InfrastructureCommentText.sanitize(
                                    rows.getString(10),
                                    InfrastructureCommentText.MAX_COMMENT_LENGTH));
```

私有内部类 `TableColumnMetadata` 同步新增 `final String comment;` 字段与构造器形参，并在转 VO 处传递。

**注意**：字段备注在同一次查询里返回，不像表备注那样有独立 try/catch。若某只读账号连 `pg_description` 都不可读，这条 SQL 会整体失败。因此 PG 侧全部使用 `LEFT JOIN`，缺权限时得到的是 null 描述而不是报错；只有 `pg_catalog` 被显式 REVOKE 才会失败，那种环境本来也扫不出结构。

### Task B4：VO 与前端展示

**测试先行**

- 后端：B2 的用例已覆盖 VO 新字段。
- 前端 `frontend/tests/resourceLocatorDrawer.test.ts`：新增断言，字段表列定义包含「备注」列，且表备注渲染在「字段结构与索引」段落。

**实现**

`backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableColumnVO.java` 在 `autoIncrement` 之后新增 `String comment;`（`@Value` 自动生成 getter，构造器是 Lombok 全参，无需手改）。

`backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableMetadataVO.java` 在 `inspectedAt` 之后新增 `String tableComment;`，并同步显式全参构造器（该类的构造器是手写的，参数从 9 个变 10 个）。所有 `new InfrastructureTableMetadataVO(...)` 调用点必须同步，目前只有 `DatabaseResourceScanner#readTableMetadata` 一处。

`frontend/src/api/infrastructure.ts`：

- `InfrastructureTableColumnVO` 加 `comment: string | null;`
- `InfrastructureTableMetadataVO` 加 `tableComment: string | null;`

`ResourceLocatorPage.tsx`：

- 「字段结构与索引」段落头（约 L914-925）的 `Typography.Text type="secondary"` 下方，当 `tableMetadata?.tableComment` 非空时渲染一行表备注：

```tsx
{tableMetadata?.tableComment ? (
  <Typography.Paragraph
    type="secondary"
    className="infra-table-comment"
    ellipsis={{ rows: 2, expandable: true, symbol: '展开' }}
  >
    {tableMetadata.tableComment}
  </Typography.Paragraph>
) : null}
```

- 字段表列定义（约 L968-1009）在「约束」列之后、`actions` 列之前插入：

```tsx
      {
        title: '备注',
        dataIndex: 'comment',
        width: 220,
        ellipsis: { showTitle: false },
        render: (comment: string | null) => (comment
          ? <Tooltip title={comment}><span>{comment}</span></Tooltip>
          : <Typography.Text type="secondary">-</Typography.Text>),
      },
```

- `scroll` 从 `{ x: 700, y: 300 }` 改为 `{ x: 920, y: 300 }`（新增 220 宽度列）。保留 `y`，符合项目的表格内部滚动规范。
- `visibleColumns` 的过滤条件（约 L845-849）扩展为同时匹配备注：`|| (column.comment || '').toLowerCase().includes(normalizedColumnKeyword)`。抽屉内的字段搜索框是本地过滤，加入备注能让用户按业务含义找字段。注意这与设计文档「备注不参与检索」不冲突：那条约束针对的是后端目录检索，不是抽屉内的本地过滤。

**阶段 B 验证**

PowerShell 下 `-Dtest` 的多类分隔符是逗号（不是 `+`），且整个 `-D` 参数要加引号；只看 `BUILD SUCCESS` 会被「零测试空跑」骗过，必须看到 `Tests run:` 汇总行。

```
cd backend
mvn -o "-Dtest=*Infrastructure*,DatabaseResourceScannerTest" -DfailIfNoTests=false test
cd ../frontend
npx tsc -p tsconfig.app.json --noEmit
node --test --test-reporter=tap "tests/*.test.ts"
npm run build
```

实际结果：后端 `Tests run: 808, Failures: 0, Errors: 0`；前端 `TSC=0`、`319 pass / 0 fail`、`built in 8.87s`。

浏览器验证：打开一张有中文备注的 MySQL 表，段落头显示表备注，字段表「备注」列有内容；用备注关键字在抽屉内搜索能过滤出字段；打开一张无备注的表不显示空段落也不报错。

## 4. 阶段 C：生产只读观测

生产表当前**从未入库**。仅放宽读门控看不到任何生产资源，必须同时打通「扫描入库」和「查询可见」两条链路。

已核实的 5 道硬闸：

| # | 位置 | 判据 | 后果 |
|---|---|---|---|
| 0 | `InfrastructureResourceLocatorServiceImpl#normalizeQuery` 约 L951 | `environments.contains("prod") && !hasBoth(access)` | 搜索生产就要求 config 权限 |
| 1 | `InfrastructureResourceScanScheduler#scanProviders` 约 L92-95 | `"prod".equals(env) && providerType == NACOS` → `continue` | 定时扫描器自己跳过生产 NACOS |
| 2 | `NacosConnectionProvider#discoverSources` 约 L68 与 `requireScheduledScan` 约 L273-275 | `requireNacosEnvironment(...)`（`namespaces` 默认只有 dev/qa/uat） | 生产 NACOS 源永远发现不到 |
| 3 | `requireProductionLocation` 约 L159-163 | NACOS 时调 `requireNacosEnvironment` | detail / tableStructure / consoleLink 全拒 |
| 4 | `requireRefreshScope` 约 L330-332 与 `validRefreshLocationShape` 约 L1600-1601 | NACOS + prod → 拒绝 | **保持禁止，本阶段不动** |

外加两道读门控：`requireProductionAction` 约 L131 的 `requireProductionAccess(view, config)`，以及约 L137-142 的 `productionDeepScanProducts`（默认空）。

### Task C1：新增两个配置项

**测试先行** — `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureResourcePolicyTest.java`

新增用例：`productionObservationDisabledByDefault`，断言默认配置下 `catalog.isProductionObservationEnabled()` 为 false 且 `getProductionObservationProducts()` 为空，生产资源类型不出现在 `allowedCatalogScope` 结果里。

**实现** — `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java` 的 `ResourceCatalog` 内部类（约 L137），在 `productionDeepScanProducts` 之后新增：

```java
        private boolean productionObservationEnabled = false;
        private List<String> productionObservationProducts = Collections.emptyList();
```

`@Data` 自动生成 getter/setter，与同类其它字段写法一致。

`backend/src/main/resources/application.yml` 的 `quotehub.infrastructure.resource-catalog` 节点下新增：

```yaml
        production-observation-enabled: ${QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_ENABLED:false}
        production-observation-products: ${QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_PRODUCTS:}
```

**决策记录**：新增独立开关而不是复用 `productionEnabled` + `productionDeepScanProducts`。后两者语义是「允许对生产做需要 config 权限的深度动作」，观测是一个更弱的新语义，混用会让「只读观测」意外继承写侧放宽。默认 false，即本次代码合并后生产行为零变化，需要显式配置才生效。

### Task C2：Policy 拆分观测与写入

**测试先行** — `InfrastructureResourcePolicyTest`

新增用例：

1. `productionSearchAllowedWithViewOnlyWhenObservationEnabled`：开启观测开关且产品在名单内，`access` 只有 view，`allowedCatalogScope(access, SEARCH, {TABLE})` 返回包含 prod location 的结果。
2. `productionSearchStillForbiddenWhenObservationDisabled`：开关关闭时同样入参抛 `SCOPE_FORBIDDEN`。
3. `productionSearchForbiddenForProductOutsideObservationList`：开关开启但产品不在名单内，抛 `SCOPE_FORBIDDEN`。
4. `productionVerifyStillRequiresConfig`：开启观测后，`VERIFY` 在只有 view 时仍抛 `SCOPE_FORBIDDEN`。
5. `productionLiveSearchStillForbidden`：`LIVE_SEARCH` 在 prod 仍抛 `SCOPE_FORBIDDEN`，与观测开关无关。
6. `productionDeepScanStillRequiresDeepScanProducts`：`DEEP_SCAN` 不受观测名单影响。
7. `nacosProductionEnvironmentAllowedOnlyForObservation`：`requireNacosObservationEnvironment("prod")` 在开关开启时通过，`requireNacosEnvironment("prod")` 始终抛错。

**实现** — `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureResourcePolicy.java`

新增观测动作判定：

```java
    private static boolean observeOnlyAction(InfrastructureCatalogAction action) {
        return action == InfrastructureCatalogAction.OPTIONS
                || action == InfrastructureCatalogAction.SEARCH
                || action == InfrastructureCatalogAction.DETAIL;
    }
```

观测组只含这三个动作。`VERIFY`、`REFRESH`、`LIVE_SEARCH`、`DEEP_SCAN` 已在 `requiresConfig` 中要求 config，不进观测组；`CONSOLE_LINK` 也不进（设计文档已确认继续要求 view + config，控制台链接是进入云控制台的入口，属于潜在写入路径）。

新增观测许可判定：

```java
    private boolean productionObservationAllowed(InfrastructureProductType productType) {
        return catalog().isProductionObservationEnabled()
                && containsProduct(catalog().getProductionObservationProducts(), productType);
    }
```

改 `requireProductionAction`（约 L125-142），把 prod 分支改为先分流观测动作：

```java
        if (!"prod".equals(canonical)) {
            return;
        }
        if (access == null) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
        if (observeOnlyAction(action) && productionObservationAllowed(productType)) {
            if (!access.isViewAllowed()) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
            return;
        }
        requireProductionAccess(access.isViewAllowed(), access.isConfigAllowed());
        // 以下原有逻辑完全不动
```

原有的 `LIVE_SEARCH` 判断、`productionEnabled`、`productionProducts`、`productionDeepScanProducts` 三段保持原样，只在观测路径上提前 return。这样非观测动作的行为逐字不变。

新增 NACOS 观测环境校验：

```java
    public void requireNacosObservationEnvironment(String environment) {
        requireCatalogEnabled();
        String canonical = requireEnvironment(environment);
        if (!"prod".equals(canonical)) {
            requireNacosEnvironment(canonical);
            return;
        }
        if (!catalog().isProductionObservationEnabled()) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }
```

非 prod 直接委托原方法，保证 dev/qa/uat 的 namespace 白名单校验一字不改。

改 `requireProductionLocation`（约 L159-163），NACOS 分支改为按动作分流：

```java
        if (location.getProviderType() == InfrastructureProviderType.NACOS) {
            if (observeOnlyAction(action)) {
                requireNacosObservationEnvironment(location.getEnvironment());
            } else {
                requireNacosEnvironment(location.getEnvironment());
            }
        } else {
            requireEnvironment(location.getEnvironment());
        }
```

改 `requireScheduledScan`（约 L273-275 与 L304-315）：

- NACOS 环境校验改为 `requireNacosObservationEnvironment(environment)`。定时扫描是纯读取，属于观测。
- prod 分支改为观测名单也放行：

```java
        if ("prod".equals(environment)) {
            boolean observation = productionObservationAllowed(source.getProductType());
            if (!observation
                    && (!catalog().isProductionEnabled()
                    || !containsProduct(catalog().getProductionProducts(),
                    source.getProductType()))) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
            if (!observation && containsNonInstance(resourceTypes)
                    && !containsProduct(catalog().getProductionDeepScanProducts(),
                    source.getProductType())) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
        }
```

**关键决策**：观测放行必须覆盖 `containsNonInstance` 那一道，否则生产只会入库 INSTANCE 行，表和字段依然搜不到，用户诉求落空。

`requireRefreshScope` 约 L330-332 的 `requireNacosEnvironment` **不改**，保持 NACOS 生产手动刷新禁止。`validRefreshLocationShape`（在 ServiceImpl 约 L1583-1612）也不改。

改 `NacosConnectionProvider#discoverSources` 约 L68：`policy.requireNacosEnvironment(...)` 改为 `policy.requireNacosObservationEnvironment(...)`。这是发现阶段，纯读 Nacos 配置列表。

### Task C3：扫描器放行与搜索门控

**测试先行**

- 新建或扩展 `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanSchedulerTest.java`（若不存在则新建）：
  1. `skipsProductionNacosWhenObservationDisabled`：断言开关关闭时 NACOS provider 的 `discoverSources` 未被调用。
  2. `scansProductionNacosWhenObservationEnabled`：开启后被调用，且 `scheduledResourceTypes` 包含 `TABLE`。
- `InfrastructureResourceLocatorServiceImplTest` 新增：
  3. `searchProductionAllowedWithViewOnlyWhenObservationEnabled`
  4. `searchProductionStillForbiddenWithViewOnlyWhenObservationDisabled`

**实现** — `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanScheduler.java`

删掉硬跳过（约 L92-95）中的无条件 NACOS 判断，改为查配置：

```java
            if (providerType == null
                    || "prod".equals(scope.getEnvironment())
                    && providerType == InfrastructureProviderType.NACOS
                    && !productionObservationAllowed(catalog, productType)) {
                continue;
            }
```

`scanProviders` 目前拿不到 `catalog`，在签名上追加 `InfrastructureProperties.ResourceCatalog catalog` 形参，调用点只有同类约 L75 一处。

新增与 Policy 同语义的私有判定：

```java
    private static boolean productionObservationAllowed(
            InfrastructureProperties.ResourceCatalog catalog,
            InfrastructureProductType productType) {
        return catalog.isProductionObservationEnabled()
                && catalog.getProductionObservationProducts() != null
                && catalog.getProductionObservationProducts().contains(productType.name());
    }
```

改 `productionProductDisabled`（约 L193-200），观测名单也算启用：

```java
        return "prod".equals(environment)
                && !productionObservationAllowed(catalog, productType)
                && (catalog.getProductionProducts() == null
                || !catalog.getProductionProducts().contains(productType.name()));
```

改 `scheduledResourceTypes`（约 L210-232）的 `deep` 判定，观测产品也做深度扫描：

```java
        boolean deep = !"prod".equals(environment)
                || productionObservationAllowed(catalog, productType)
                || catalog.getProductionDeepScanProducts() != null
                && catalog.getProductionDeepScanProducts().contains(productType.name());
```

改 `InfrastructureResourceLocatorServiceImpl#normalizeQuery` 约 L951-953：

```java
        if (environments.contains("prod") && !hasBoth(access)
                && !(access != null && access.isViewAllowed()
                && policy.productionObservationEnabled())) {
            throw scopeForbidden();
        }
```

为此在 Policy 上新增一个只读探针：

```java
    public boolean productionObservationEnabled() {
        return catalog().isProductionObservationEnabled();
    }
```

这里只检查全局开关不检查产品名单，因为 `normalizeQuery` 阶段还不知道具体产品；产品级过滤由 `allowedCatalogScope` 完成，搜不到不在名单内的产品资源。这不是绕过：`allowedCatalogScope` 返回的 `allowedCatalogLocations` 会进入 SQL 的 `TrustedLocationFilter`，是真正的数据范围闸门。

### Task C4：连接级只读观测证明（Tier 2）

**测试先行** — `DatabaseResourceScannerTest`

新增用例：

1. `productionTableMetadataRequiresReadOnlyCredentialMode`：source 环境为 prod、`safeFields` 的 `credentialMode` 不是 `READ_ONLY_PREFIX` 时，抛 `READONLY_CREDENTIAL_REQUIRED`，且 `openConnection` 未被调用。
2. `productionTableMetadataRequiresProvenObserveOnlyProof`：`credentialMode` 合规但 `permissionProofService.currentProof(...)` 返回 `unproven(REASON_PROOF_NOT_ATTEMPTED)` 时，抛 `READONLY_VERIFICATION_FAILED`，且未开连接。
3. `productionTableMetadataAllowsProvenObserveOnly`：proof 为 `PROVEN_OBSERVE_ONLY` 且未过期时正常返回结构。
4. `nonProductionTableMetadataSkipsObservationGuard`：非 prod 环境不查 proof。
5. `productionTableMetadataFailsClosedWhenProofServiceMissing`：`permissionProofService` 为 null（存在这样的构造器重载）时 prod 抛 `READONLY_VERIFICATION_FAILED`。

**实现** — `DatabaseResourceScanner.java`

新增私有守卫，在三处 `withResolvedConnection` 回调内、`openConnection` 之前调用：

```java
    private void requireProductionObservation(
            InfrastructureSource source, ResolvedInfrastructureConnection resolved) {
        if (!"PROD".equals(credentialDomain(source.getEnvironment()))) {
            return;
        }
        Map<String, String> fields = resolved.getSafeFields();
        if (fields == null
                || !"READ_ONLY_PREFIX".equals(fields.get("credentialMode"))) {
            throw error(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
        }
        if (permissionProofService == null) {
            throw error(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED);
        }
        PermissionProofFact proof = permissionProofService.currentProof(
                resolved.getConnectionId(), "PROD", clock.instant());
        if (proof == null
                || !proof.isProven()
                || !PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())) {
            throw error(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED);
        }
    }
```

三个注入点（都在 `resolver.withResolvedConnection(rebuildLocator(source), resolved -> {` 之后的第一行）：

- 约 L387 `verify()` 的 `verifyResolved` 分支
- 约 L406 `scanInsideResolver()`
- 约 L609 `tableMetadata()`

复用已有的 `credentialDomain(String)`（约 L459-464）判断是否生产，不新写环境判定，避免 `prd` / `prod` / `production` 三种写法漏判。

**决策记录**：

- 放在 Tier 2 而不是 Policy，因为 `connectionId` 是 `digest(sourceKey, instanceName, namespace, configFormat, category, productType)`，必须先 resolve 连接才拿得到。塞进 `allowedCatalogScope` 会让每次搜索为所有 location 解析一遍 Nacos，而 `allowedCatalogScope` 在 SEARCH 和 OPTIONS 上每次都调。
- fail-closed：proof 服务缺失、proof 缺失、proof 过期、proof 状态不是 `PROVEN_OBSERVE_ONLY`，四种情况全部拒绝。
- 副作用是可接受的：prod 筛选项在配置开启后始终出现，只在点开表结构时才可能失败，且错误码已有中文映射（`resourceLocatorView.ts` 约 L307-314 的 `READONLY_CREDENTIAL_REQUIRED` 与 `READONLY_VERIFICATION_FAILED`），用户能看懂缺什么。

### Task C5：前端生产环境呈现

**测试先行** — `frontend/tests/resourceLocatorView.test.ts` 新增：`prod` 环境的 scope 标签与提示文案存在；`resourceLocatorPageContract.test.ts` 新增：生产提示 Alert 的文案常量存在。

**实现**

`resourceLocatorView.ts` 新增导出常量：

```ts
export const PRODUCTION_OBSERVE_NOTICE = '生产环境为只读观测：可检索、筛选并查看表结构，不提供刷新、实时搜索或任何写入入口。';
```

`ResourceLocatorPage.tsx`：

- 生产 Tag（约 L1323）在 `options.productionAvailable` 为真时，加 `title={PRODUCTION_OBSERVE_NOTICE}`。
- 当前筛选包含 prod 时，在筛选区下方渲染一条 `Alert type="info" showIcon` 承载 `PRODUCTION_OBSERVE_NOTICE`。
- 刷新按钮：当前筛选只含 prod 时 `disabled`，`title` 说明「生产环境不提供手动刷新，目录由定时只读扫描维护」。沿用本模块「可见但禁用 + title 说明缺什么」的既有模式，不隐藏按钮。
- 实时搜索入口同理禁用并给出 title。

Nacos 坐标（`namespaceId`、`group`、`dataId`）继续不下发前端，本任务不新增任何字段到 `/options` 或列表响应。设计文档已确认 `/options` 契约无需新字段：现有 `productionAvailable` 会在配置开启后自动翻转为 true，Tier 2 的 proof 状态不进 `/options`。

**阶段 C 验证**

```
cd backend
mvn -o -q -Dtest=InfrastructureResourcePolicyTest -DfailIfNoTests=false test
mvn -o -q -Dtest=InfrastructureResourceLocatorServiceImplTest -DfailIfNoTests=false test
mvn -o -q -Dtest=DatabaseResourceScannerTest -DfailIfNoTests=false test
mvn -o -q -Dtest=InfrastructureResourceScanSchedulerTest -DfailIfNoTests=false test
mvn -o -q -Dtest=InfrastructureResourceLocatorControllerTest -DfailIfNoTests=false test
cd ../frontend
npx tsc -p tsconfig.app.json --noEmit
node --test --test-reporter=tap "tests/*.test.ts"
npm run build
```

回归断言（必须全部保持原行为）：

- prod 仍禁 `LIVE_SEARCH`。
- NACOS + prod 的手动 `REFRESH` 仍被 `validRefreshLocationShape` 拒绝。
- ALIYUN prod 的 `REFRESH` / `DEEP_SCAN` 仍需 `view && config` 且命中 `production-deep-scan-products`。
- prod 的 `VERIFY` 与 `CONSOLE_LINK` 仍需 `view && config`。
- 观测开关关闭时，生产行为与本次改动前逐字一致。

## 5. 运维前提（阻塞阶段 C 上线，不阻塞代码合并）

**未确认项**：生产 Nacos 连接配置的 dataId 不能包含 `prod` / `prd` / `production`。

`InfrastructureConnectionPolicy#requireConnectionDataId` 对所有 credential domain 无条件执行正则 `(^|[^a-z0-9])(prd|prod|production)[0-9]*([^a-z0-9]|$)`。该拦截**不改**，它属于「不给生产写入凭证」的底线。

因此阶段 C 上线前需要用户确认：生产环境的只读连接配置 dataId 命名是否已避开这三个词。若未避开，阶段 C 的代码合并后仍然扫不到任何生产源，需要先做运维侧的命名调整。此项已在设计文档 §9.1 标注为「未确认前视为未满足」。

阶段 A 与阶段 B 不依赖这一项，可独立交付并验证。

## 6. 提交策略

按阶段分三次提交，每次提交前跑完该阶段的验证命令：

1. `feat: add exact and prefix match modes to resource locator search`
2. `feat: surface table and column comments in resource locator`
3. `feat: allow read-only production observation in resource locator`

阶段 C 的提交信息里注明默认开关为关闭、上线需要运维确认 dataId 命名。

## 7. 跨轮遗留（本计划不覆盖）

- L2（5 张同名表看不出所在库）：代码已完成、后端 JUnit 通过，缺真实数据证据，需重启后端验证。
- L8（术语双轨）与 L9（实时搜索不可发现）：代码已完成、门禁全绿，需重新登录后做浏览器验证。
