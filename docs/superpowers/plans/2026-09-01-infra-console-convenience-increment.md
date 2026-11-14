# 基础设施控制台便捷性增量 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 给资源中心补上命令面板（P0）、位置卡显示声明配置的连接健康（P1）、空态显示首轮扫描进度（P2）。

**Architecture:** P0 复用既有 `CommandPalette` 组件，但其数据源当前硬编码为连接域的 `searchInfrastructure`/`suggestConnectionFacets`——必须先把取数参数化，再由资源页注入 `searchInfrastructureResources`/`suggestResources`（两者都带 `@PreAuthorize`）。P1 的数据已在 `InfrastructureResourceLocationVO` 里（每条 = 一个声明配置，带 `registrationAlias`/`namespace`），只缺健康结论一维，批量查一次连接列表即可，无需新增聚合接口。P2 是唯一需要新增后端端点的一项：`scan_state` 表是来源级唯一事实，但 mapper 只有 `selectBySourceKeys`（需先知道键）与 `selectBackoffBlockedSourceKeys`，没有按状态聚合的能力。

**Tech Stack:** React 19 + antd 6 + zustand（console）；Spring Boot + MyBatis + PolarDB PG（后端）；`node:test` + `node --test`（前端纯函数测试）；JUnit（后端）。

## Global Constraints

- 仓根没有 Maven pom：所有 `mvn` 命令先 `cd infrastructure-spring-boot-starter`。
- 测试基线不许回退：后端 2504 / console 566 / `npx tsc --noEmit` 全绿。
- TDD 红灯先行：每个 Task 先写失败测试，跑一次确认失败，再写实现。
- **授权硬约束**：资源面板只能走 `/infrastructure/resource-locator/search` 与 `/suggest`。**禁止**走 `searchInfrastructure`（统一搜索）——`InfrastructureUnifiedSearchService.searchableObjectTypes` 刻意只返回 `CONNECTION` 与 `PLATFORM_LINK`，因为 `infra_unified_search_doc` 的 RESOURCE 分区是整表投影、无行级判据，而资源侧唯一行级授权在 `InfrastructureResourcePolicy`。放行等于开授权后门。
- **健康即沉默**：健康的连接不渲染任何状态元素，只有非健康才出现标记。
- **文案不前端自拼**：一律用后端下发的 `healthReasonText` / `healthNextActionLabel`。
- alias 查不到时显示「未登记」，**不得留空**（留空会被读成健康）。
- PG 单方言：`mapper/infrastructure/*.xml` 无 `databaseId` 分支，新语句直接写 PG 语法。
- 数字千分位、枚举过 label 函数——不得直接渲染裸枚举值。

---

### Task 1: 面板视图层放行 RESOURCE 类型

`visibleResultGroups` 对不在 `PALETTE_OBJECT_TYPES` 的分组 fail-closed 丢弃。不先放行 RESOURCE，后续注入的资源结果会被静默吃掉。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/commandPaletteView.ts:27`
- Test: `infrastructure-spring-boot-starter/console/tests/commandPaletteView.test.ts`

**Interfaces:**
- Consumes: 无（首个 Task）
- Produces: `PALETTE_OBJECT_TYPES` 含 `'RESOURCE'`；`visibleResultGroups` 保留 `objectType==='RESOURCE'` 的分组。`PaletteResultItem` 形状不变（`objectType`/`objectKey`/`title`/`subtitle`/`environment`/`productType`）。

- [ ] **Step 1: 写失败测试**

追加到 `console/tests/commandPaletteView.test.ts` 末尾：

```typescript
test('keeps RESOURCE groups so the resource palette can render results', () => {
  const groups = visibleResultGroups([
    {
      objectType: 'RESOURCE',
      label: '资源',
      items: [{
        objectType: 'RESOURCE',
        objectKey: 'MYSQL|qa|bond_info',
        title: 'bond_info',
        subtitle: 'qa · MYSQL',
        environment: 'qa',
        productType: 'MYSQL',
      }],
    },
  ]);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
});

test('still drops unknown object types fail-closed', () => {
  const groups = visibleResultGroups([
    { objectType: 'SECRET_STORE', label: '密钥', items: [
      { objectType: 'SECRET_STORE', objectKey: 'k1', title: 't', subtitle: null,
        environment: null, productType: null },
    ] },
  ]);
  assert.equal(groups.length, 0);
});
```

- [ ] **Step 2: 跑测试确认失败**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/commandPaletteView.test.ts
```

Expected: FAIL — `keeps RESOURCE groups...` 断言 `groups.length` 实际为 `0`（RESOURCE 被 fail-closed 丢弃）。第二个测试应已 PASS。

- [ ] **Step 3: 放行 RESOURCE**

`src/pages/commandPaletteView.ts:27` 改为：

```typescript
export const PALETTE_OBJECT_TYPES: readonly string[] = ['CONNECTION', 'PLATFORM_LINK', 'RESOURCE'];
```

- [ ] **Step 4: 跑测试确认通过**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/commandPaletteView.test.ts
```

Expected: PASS（两个新测试 + 原有全部）

- [ ] **Step 5: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/commandPaletteView.ts infrastructure-spring-boot-starter/console/tests/commandPaletteView.test.ts
git commit -m "feat(console): 面板视图层放行 RESOURCE 分组"
```

---

### Task 2: 面板取数参数化

`CommandPalette` 当前 import 并直接调用 `searchInfrastructure` 与 `suggestConnectionFacets`（组件文件第 3-11 行、第 79 行附近的 debounce effect）。资源页不能复用这个硬编码取数，否则会走到统一搜索——违反授权硬约束。本 Task 只做参数化，不改任何行为：连接页显式传入原来的两个函数，行为逐字不变。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/components/CommandPalette.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（`<CommandPalette` 调用点补两个 prop）

**Interfaces:**
- Consumes: Task 1 的 `PALETTE_OBJECT_TYPES`（含 RESOURCE）
- Produces: `CommandPaletteProps` 新增两个必填 prop：
  - `searchFn: (keyword: string) => Promise<InfrastructureUnifiedSearchGroupVO[]>`
  - `suggestFn: (keyword: string) => Promise<InfrastructureSuggestVO[]>`

  两者均由宿主注入。组件内不再 import `searchInfrastructure` / `suggestConnectionFacets`。

- [ ] **Step 1: 在 props 接口加入两个取数函数**

`src/components/CommandPalette.tsx` 的 `CommandPaletteProps` 内追加（放在 `onOpenResources` 之前）：

```typescript
  /** 取数注入：宿主决定走哪个授权端点。连接页传统一搜索；资源页必须传
      resource-locator/search——统一搜索刻意不含 RESOURCE（分区无行级判据）。 */
  searchFn: (keyword: string) => Promise<InfrastructureUnifiedSearchGroupVO[]>;
  /** 建议取数注入：连接页传 facet 值域；资源页传资源名建议。 */
  suggestFn: (keyword: string) => Promise<InfrastructureSuggestVO[]>;
```

- [ ] **Step 2: 组件内改用注入函数**

删除 `src/components/CommandPalette.tsx` 顶部 import 中的 `searchInfrastructure,` 与 `suggestConnectionFacets,` 两行（保留 `listRecentObjects`、`recordRecentObject` 与两个 type import）。

然后把 debounce effect 里两处调用改为注入版。原调用形如 `searchInfrastructure(trimmed)` 与 `suggestConnectionFacets(trimmed)`，改为：

```typescript
      props.searchFn(trimmed)
```

```typescript
      props.suggestFn(trimmed)
```

其余逻辑（200ms 防抖、`setSearchFailed`、各自兜底 catch）一行不动。

- [ ] **Step 3: 连接页显式注入原函数**

`src/pages/ConnectionsPage.tsx` 的 `<CommandPalette` 调用点补两个 prop（保持既有行为逐字不变）：

```tsx
        searchFn={(keyword) => searchInfrastructure(keyword)}
        suggestFn={(keyword) => suggestConnectionFacets(keyword)}
```

若 `ConnectionsPage.tsx` 尚未 import 这两个函数，从 `../api/infrastructure` 补入 import。

- [ ] **Step 4: 类型检查 + 全量前端测试**

```bash
cd infrastructure-spring-boot-starter/console && npx tsc --noEmit && npm test
```

Expected: tsc 无输出（0 错误）；`npm test` 全绿，条数不少于基线 566 + Task 1 新增 2。

- [ ] **Step 5: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/components/CommandPalette.tsx infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx
git commit -m "refactor(console): 命令面板取数参数化——为资源域注入授权端点让路"
```

---

### Task 3: 资源搜索结果 → 面板分组的纯函数适配器

面板吃 `InfrastructureUnifiedSearchGroupVO[]`，资源搜索回 `{ total, records: InfrastructureResourceGroupVO[] }`。需要一个纯函数把后者转成前者。注意 `ResourceSuggestItem` 只有 `{ resourceName, resourceType, memberCount }`——**没有 resourceKey**，所以建议项不能当对象出口用（无法定位），只能回填关键词；对象出口一律来自 search 的 `resourceKey`。

**Files:**
- Create: `infrastructure-spring-boot-starter/console/src/features/resource-locator/resourcePaletteView.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/resourcePaletteView.test.ts`

**Interfaces:**
- Consumes: Task 1 的 `PaletteResultItem`（从 `../../pages/commandPaletteView.ts` import type）；`InfrastructureResourceGroupVO`、`ResourceSuggestItem`（从 `../../api/infrastructure` import type）
- Produces:
  - `resourcePaletteGroups(records: readonly InfrastructureResourceGroupVO[] | null | undefined): Array<{ objectType: string; label: string; items: PaletteResultItem[] }>`
  - `resourceSuggestToFacets(items: readonly ResourceSuggestItem[] | null | undefined): InfrastructureSuggestVO[]`

- [ ] **Step 1: 写失败测试**

创建 `console/tests/resourcePaletteView.test.ts`：

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  resourcePaletteGroups,
  resourceSuggestToFacets,
} from '../src/features/resource-locator/resourcePaletteView.ts';

test('maps resource search records into one RESOURCE palette group', () => {
  const groups = resourcePaletteGroups([
    {
      resourceKey: 'MYSQL|qa|bond_info',
      resourceName: 'bond_info',
      logicalResourceName: 'bond_info',
      productType: 'MYSQL',
      resourceType: 'TABLE',
      environments: ['qa', 'prod'],
      instanceCount: 2,
      physicalResourceCount: 8,
      structureVariantCount: 1,
      structureStatus: 'CONSISTENT',
      shardPatterns: [],
      databaseCount: 2,
      parentPaths: ['qa_dwd'],
      catalogStatus: 'ACTIVE',
      lastSeenAt: null,
    },
  ] as never);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].label, '资源');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
  assert.equal(groups[0].items[0].title, 'bond_info');
  // 副标题给定位线索：环境 + 产品；分片数走千分位由调用方 label 函数处理
  assert.match(groups[0].items[0].subtitle || '', /qa/);
  assert.equal(groups[0].items[0].environment, 'qa');
  assert.equal(groups[0].items[0].productType, 'MYSQL');
});

test('drops records without a resourceKey so the palette never emits a dead outlet', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: '', resourceName: 'x', environments: [], productType: 'MYSQL' },
  ] as never);
  assert.equal(groups.length, 0);
});

test('returns no group for empty or nullish input', () => {
  assert.deepEqual(resourcePaletteGroups([]), []);
  assert.deepEqual(resourcePaletteGroups(null), []);
});

test('converts resource suggestions into keyword facets only', () => {
  const facets = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.equal(facets.length, 1);
  assert.equal(facets[0].value, 'bond_info');
  assert.deepEqual(resourceSuggestToFacets(null), []);
});
```

- [ ] **Step 2: 跑测试确认失败**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/resourcePaletteView.test.ts
```

Expected: FAIL — 模块不存在（`Cannot find module '.../resourcePaletteView.ts'`）

- [ ] **Step 3: 写实现**

创建 `console/src/features/resource-locator/resourcePaletteView.ts`：

```typescript
import type {
  InfrastructureResourceGroupVO,
  InfrastructureSuggestVO,
  ResourceSuggestItem,
} from '../../api/infrastructure';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import type { PaletteResultItem } from '../../pages/commandPaletteView.ts';

/**
 * 资源搜索结果 → 面板分组。资源域只产一个分组（不像连接域有多对象类型）。
 * 无 resourceKey 的记录丢弃：面板项点击要靠 objectKey 定位，空键是死出口。
 */
export const resourcePaletteGroups = (
  records: readonly InfrastructureResourceGroupVO[] | null | undefined,
): Array<{ objectType: string; label: string; items: PaletteResultItem[] }> => {
  const items: PaletteResultItem[] = [];
  (records || []).forEach((record) => {
    if (!record || !record.resourceKey) {
      return;
    }
    const environment = (record.environments || [])[0] || null;
    const subtitleParts = [environment, record.productType].filter(Boolean);
    items.push({
      objectType: 'RESOURCE',
      objectKey: record.resourceKey,
      title: record.resourceName,
      subtitle: subtitleParts.length ? subtitleParts.join(' · ') : null,
      environment,
      productType: record.productType || null,
    });
  });
  return items.length ? [{ objectType: 'RESOURCE', label: '资源', items }] : [];
};

/**
 * 资源名建议 → 面板 facet 项。ResourceSuggestItem 没有 resourceKey，
 * 因此建议只能回填关键词，不能作对象出口——对象出口一律来自 search 的 resourceKey。
 */
export const resourceSuggestToFacets = (
  items: readonly ResourceSuggestItem[] | null | undefined,
): InfrastructureSuggestVO[] => (items || [])
  .filter((item) => item && item.resourceName)
  .map((item) => ({ field: 'keyword', value: item.resourceName } as InfrastructureSuggestVO));
```

若 `InfrastructureSuggestVO` 的必填字段与 `{ field, value }` 不符，按其实际定义补齐字段后再断言——以 `src/api/infrastructure.ts` 中的定义为准。

- [ ] **Step 4: 跑测试确认通过**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/resourcePaletteView.test.ts && npx tsc --noEmit
```

Expected: 测试全 PASS；tsc 无输出

- [ ] **Step 5: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/features/resource-locator/resourcePaletteView.ts infrastructure-spring-boot-starter/console/tests/resourcePaletteView.test.ts
git commit -m "feat(console): 资源搜索结果到面板分组的纯函数适配器"
```

---

### Task 4: 资源中心挂载命令面板（P0 收口）

把面板接到资源页：⌘K/Ctrl+K + 工具栏按钮双入口（快捷键在 iframe 门户可能被抢，按钮是常备入口——与连接页同一理由），选中项记入最近访问（`RESOURCE` 已在后端白名单，无需后端改动）。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`

**Interfaces:**
- Consumes: Task 2 的 `searchFn`/`suggestFn` prop；Task 3 的 `resourcePaletteGroups`/`resourceSuggestToFacets`；既有 `searchInfrastructureResources`、`suggestResources`、`recordRecentObject`
- Produces: 无（页面收口，不被其他 Task 依赖）

- [ ] **Step 1: 加面板开关状态与快捷键**

在 `ResourceLocatorPage` 组件内加状态（与连接页同名，便于对读）：

```tsx
const [paletteOpen, setPaletteOpen] = useState(false);
```

加快捷键监听：

```tsx
useEffect(() => {
  const onKeyDown = (event: KeyboardEvent) => {
    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      setPaletteOpen(true);
    }
  };
  window.addEventListener('keydown', onKeyDown);
  return () => window.removeEventListener('keydown', onKeyDown);
}, []);
```

- [ ] **Step 2: 渲染面板并注入资源域取数**

在页面 JSX 末尾（与既有 Drawer 同层）加：

```tsx
<CommandPalette
  open={paletteOpen}
  onClose={() => setPaletteOpen(false)}
  searchFn={async (keyword) => {
    const page = await searchInfrastructureResources({ keyword, pageNum: 1, pageSize: 8 } as never);
    return resourcePaletteGroups(page.records) as never;
  }}
  suggestFn={async (keyword) => resourceSuggestToFacets(await suggestResources(keyword))}
  onToggleFilter={(field, value) => {
    setPaletteOpen(false);
    // 复用页面既有筛选入口，与 chips 行同一出口
    handleToggleFilter(field, value);
  }}
  onRunCommand={() => setPaletteOpen(false)}
  onOpenItem={(item) => {
    setPaletteOpen(false);
    void recordRecentObject('RESOURCE', item.objectKey).catch(() => undefined);
    openResourceDetail(item.objectKey);
  }}
/>
```

`handleToggleFilter` 与 `openResourceDetail` 用页面**既有**的同义函数名替换（打开详情抽屉的现有回调、以及筛选切换的现有回调）；若页面里名字不同，按实际名字接线，不要新建并行函数。

`searchInfrastructureResources` 的分页参数名以 `InfrastructureResourceQuery` 实际定义为准（页面已有调用可直接对读）。

- [ ] **Step 3: 加工具栏常备入口**

在筛选区工具栏加按钮（与连接页同一措辞）：

```tsx
<Button onClick={() => setPaletteOpen(true)}>搜索 / 命令 (⌘K)</Button>
```

- [ ] **Step 4: 补 import 并验证**

从 `../components/CommandPalette` import `CommandPalette`；从 `../features/resource-locator/resourcePaletteView` import 两个适配器；确认 `searchInfrastructureResources`、`suggestResources`、`recordRecentObject` 已从 `../api/infrastructure` import。

```bash
cd infrastructure-spring-boot-starter/console && npx tsc --noEmit && npm test
```

Expected: tsc 无输出；`npm test` 全绿

- [ ] **Step 5: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx
git commit -m "feat(console): 资源中心接入命令面板——双入口 + 最近访问埋点"
```

---

### Task 5: 位置卡连接健康装饰的纯函数（P1 核心）

位置条目已带 `registrationAlias`（配置名）与 `namespace`（业务线），只缺健康结论。本 Task 写纯函数：把「alias → 连接健康」映射叠加到位置条目上。三条渲染纪律在此固化——健康即沉默、文案不自拼、alias 查不到显示「未登记」而非留空。

**Files:**
- Create: `infrastructure-spring-boot-starter/console/src/features/resource-locator/locationHealthView.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/locationHealthView.test.ts`

**Interfaces:**
- Consumes: 无（纯函数，输入自造类型）
- Produces:
  - `interface LocationHealthSource { registrationAlias: string; healthState: 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN'; healthReasonText: string | null; healthNextActionLabel: string | null; }`
  - `interface LocationHealthDecoration { alias: string; state: 'healthy' | 'unhealthy' | 'unknown' | 'unregistered'; reasonText: string | null; nextActionLabel: string | null; }`
  - `decorateLocationHealth(alias: string | null | undefined, sources: readonly LocationHealthSource[] | null | undefined): LocationHealthDecoration`
  - `unhealthyAliasCount(aliases: readonly (string | null | undefined)[], sources: readonly LocationHealthSource[] | null | undefined): number`

**为什么是四态而不是布尔**：后端 `InfrastructureConnectionHealthState` 是
`HEALTHY | DEGRADED | BLOCKED | UNKNOWN`。用布尔会把 `UNKNOWN`（不知道）折叠成
「健康」——正是本计划要防的默读。`UNKNOWN` 自成一态，渲染上与健康不同。

**join 键在服务端**：`InfrastructureResourceLocationVO` 有 `registrationAlias`，
但 `InfrastructureConnectionVO` **没有**——前端拿不到 join 键。因此 alias→健康的
映射由 Task 6 在服务端装配后随详情下发，本纯函数只消费下发结果。

- [ ] **Step 1: 写失败测试**

创建 `console/tests/locationHealthView.test.ts`：

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  decorateLocationHealth,
  unhealthyAliasCount,
  type LocationHealthSource,
} from '../src/features/resource-locator/locationHealthView.ts';

const sources: LocationHealthSource[] = [
  { registrationAlias: 'qa_dwd_conn', healthState: 'HEALTHY',
    healthReasonText: null, healthNextActionLabel: null },
  { registrationAlias: 'spider_conn', healthState: 'BLOCKED',
    healthReasonText: '只读校验失败：凭据被拒', healthNextActionLabel: '检查 ro 账号密码' },
  { registrationAlias: 'stale_conn', healthState: 'UNKNOWN',
    healthReasonText: '尚未验证', healthNextActionLabel: null },
];

test('healthy connections stay silent — no reason, no next action', () => {
  const decoration = decorateLocationHealth('qa_dwd_conn', sources);
  assert.equal(decoration.state, 'healthy');
  assert.equal(decoration.reasonText, null);
  assert.equal(decoration.nextActionLabel, null);
});

test('unhealthy connections surface only backend-provided copy', () => {
  const decoration = decorateLocationHealth('spider_conn', sources);
  assert.equal(decoration.state, 'unhealthy');
  assert.equal(decoration.reasonText, '只读校验失败：凭据被拒');
  assert.equal(decoration.nextActionLabel, '检查 ro 账号密码');
});

test('DEGRADED counts as unhealthy — it is a failure, not a shrug', () => {
  const degraded = decorateLocationHealth('d_conn', [
    { registrationAlias: 'd_conn', healthState: 'DEGRADED',
      healthReasonText: '延迟超阈值', healthNextActionLabel: '查看实例负载' },
  ]);
  assert.equal(degraded.state, 'unhealthy');
  assert.equal(degraded.reasonText, '延迟超阈值');
});

test('UNKNOWN is its own state — never folded into healthy', () => {
  const decoration = decorateLocationHealth('stale_conn', sources);
  assert.equal(decoration.state, 'unknown');
  assert.equal(decoration.reasonText, '尚未验证');
});

test('unknown alias reads as 未登记 rather than blank — blank would read as healthy', () => {
  const decoration = decorateLocationHealth('ghost_conn', sources);
  assert.equal(decoration.state, 'unregistered');
  assert.equal(decoration.reasonText, '未登记');
  assert.equal(decoration.nextActionLabel, null);
});

test('missing alias is unregistered too', () => {
  assert.equal(decorateLocationHealth(null, sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('', sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('any', null).state, 'unregistered');
});

test('counts only unhealthy aliases — unknown and unregistered are not failures', () => {
  assert.equal(
    unhealthyAliasCount(['qa_dwd_conn', 'spider_conn', 'stale_conn', 'ghost_conn'], sources),
    1,
  );
  assert.equal(unhealthyAliasCount(['spider_conn', 'spider_conn'], sources), 1);
  assert.equal(unhealthyAliasCount([], sources), 0);
  assert.equal(unhealthyAliasCount(['spider_conn'], null), 0);
});
```

- [ ] **Step 2: 跑测试确认失败**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/locationHealthView.test.ts
```

Expected: FAIL — 模块不存在

- [ ] **Step 3: 写实现**

创建 `console/src/features/resource-locator/locationHealthView.ts`：

```typescript
/** 与后端 InfrastructureConnectionHealthState 逐字对齐（四态，非布尔）。 */
export interface LocationHealthSource {
  registrationAlias: string;
  healthState: 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN';
  healthReasonText: string | null;
  healthNextActionLabel: string | null;
}

export interface LocationHealthDecoration {
  alias: string;
  state: 'healthy' | 'unhealthy' | 'unknown' | 'unregistered';
  reasonText: string | null;
  nextActionLabel: string | null;
}

/** 查不到的 alias 显式标「未登记」：留空会被读成健康，是最危险的默读。 */
const UNREGISTERED_TEXT = '未登记';

/**
 * 位置条目 → 连接健康装饰。三条纪律：
 * ① 健康即沉默（reason/nextAction 一律 null，调用方据此不渲染任何状态元素）
 * ② 文案只用后端下发的 healthReasonText/healthNextActionLabel，前端不拼
 * ③ alias 查不到 → unregistered + 「未登记」，不留空
 */
export const decorateLocationHealth = (
  alias: string | null | undefined,
  sources: readonly LocationHealthSource[] | null | undefined,
): LocationHealthDecoration => {
  const trimmed = (alias || '').trim();
  const matched = trimmed
    ? (sources || []).find((source) => source && source.registrationAlias === trimmed)
    : undefined;
  if (!matched) {
    return {
      alias: trimmed,
      state: 'unregistered',
      reasonText: UNREGISTERED_TEXT,
      nextActionLabel: null,
    };
  }
  // 健康即沉默：不带任何文案，调用方据此不渲染状态元素。
  if (matched.healthState === 'HEALTHY') {
    return { alias: trimmed, state: 'healthy', reasonText: null, nextActionLabel: null };
  }
  // UNKNOWN 自成一态：它是「没验过」，不是「没问题」，且不计入失败数。
  if (matched.healthState === 'UNKNOWN') {
    return {
      alias: trimmed,
      state: 'unknown',
      reasonText: matched.healthReasonText,
      nextActionLabel: matched.healthNextActionLabel,
    };
  }
  // DEGRADED / BLOCKED 同归失败：两者都是「现在连不好」，用户要看到原因。
  return {
    alias: trimmed,
    state: 'unhealthy',
    reasonText: matched.healthReasonText,
    nextActionLabel: matched.healthNextActionLabel,
  };
};

/** 组级红点计数：只数确认不健康的（未登记不算失败，它是登记缺口，语义不同）。 */
export const unhealthyAliasCount = (
  aliases: readonly (string | null | undefined)[],
  sources: readonly LocationHealthSource[] | null | undefined,
): number => {
  const counted = new Set<string>();
  aliases.forEach((alias) => {
    const decoration = decorateLocationHealth(alias, sources);
    if (decoration.state === 'unhealthy') {
      counted.add(decoration.alias);
    }
  });
  return counted.size;
};
```

- [ ] **Step 4: 跑测试确认通过**

```bash
cd infrastructure-spring-boot-starter/console && node --test tests/locationHealthView.test.ts && npx tsc --noEmit
```

Expected: 7 个测试全 PASS；tsc 无输出

- [ ] **Step 5: 提交**

```bash
git add infrastructure-spring-boot-starter/console/src/features/resource-locator/locationHealthView.ts infrastructure-spring-boot-starter/console/tests/locationHealthView.test.ts
git commit -m "feat(console): 位置卡连接健康装饰纯函数——健康沉默/未登记不留空"
```

---

### Task 6: 详情 VO 随行下发 alias→健康（服务端 join）

**为什么必须在服务端**：`InfrastructureResourceLocationVO` 带 `registrationAlias`，
但 `InfrastructureConnectionVO` **没有该字段**——前端没有 join 键，无法自己配对。
沿用 `scanStates` 的既有先例（详情装配时批量取、随详情下发）。

**join 键的实测结论（务必按此实现，勿凭直觉）**：
- `registrationAlias` 只存在于 `infra_resource_catalog` / `infra_resource_source_registry`，
  **连接快照侧没有该列**——不能拿 alias 直接查连接。
- 两侧真正共有的键是 **`dataId`**：catalog 位置行有 `dataId`，
  `InfrastructureConnectionSnapshotRecord` 也有 `dataId`（第 41 行）。
  这与 1.0.16「位置级查找连接（dataId 精确命中）」的既有实现同源。
- 因此装配顺序是：位置行 → `dataId` → 已发布快照记录 → 该记录上已落库的
  `healthState/healthReasonText/healthNextAction*` 字段 → 以 `registrationAlias`
  为出参键下发（前端按 alias 配对位置卡）。
- 健康字段**已由后端 `InfrastructureConnectionHealth.evaluate` 落库在快照记录上**，
  本任务只做读取与投影，**不重新判定健康**。

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureResourceLocationHealthVO.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureResourceDetailVO.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java:711-733`
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceTest.java`

**Interfaces:**
- Consumes: 现有 `InfrastructureResourceDetailVO` 构造器与 `authorizedGroupLocations()` 装配路径
- Produces: 详情响应新增 `locationHealth: List<InfrastructureResourceLocationHealthVO>`，
  逐字段对齐 Task 5 的 `LocationHealthSource`：
  `registrationAlias` / `healthState` / `healthReasonText` / `healthNextActionLabel`

- [ ] **Step 1: 写失败测试**

追加到 `InfrastructureResourceLocatorServiceTest`：

```java
@Test
void detailCarriesConnectionHealthKeyedByRegistrationAlias() {
    InfrastructureResourceDetailVO detail = service.detail(RESOURCE_KEY, access);

    assertThat(detail.locationHealth()).isNotEmpty();
    InfrastructureResourceLocationHealthVO health = detail.locationHealth().get(0);
    assertThat(health.registrationAlias()).isNotBlank();
    // 四态透传，不在服务端折叠成布尔
    assertThat(health.healthState())
            .isIn("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN");
}

@Test
void detailNeverLeaksCredentialFieldsThroughHealthPayload() {
    InfrastructureResourceDetailVO detail = service.detail(RESOURCE_KEY, access);

    // 铁律②：可写/凭据字段永不出现在前端载荷
    assertThat(detail.locationHealth())
            .allSatisfy(health -> assertThat(health.toString())
                    .doesNotContain("password")
                    .doesNotContain("secret"));
}
```

- [ ] **Step 2: 跑测试确认失败**

```bash
cd infrastructure-spring-boot-starter && mvn -o test -Dtest=InfrastructureResourceLocatorServiceTest
```

Expected: 编译失败——`cannot find symbol: method locationHealth()`

- [ ] **Step 3: 建 VO**

`InfrastructureResourceLocationHealthVO.java`：

```java
package io.github.dengmeiluan.infra.vo;

/**
 * 位置级连接健康随行载荷。以 registrationAlias 为 join 键——前端的
 * ConnectionVO 不含该字段，配对只能在服务端完成。
 *
 * <p>healthState 原样透传四态（HEALTHY/DEGRADED/BLOCKED/UNKNOWN），不折叠成
 * 布尔：UNKNOWN 是「没验过」，与「没问题」必须可区分。
 */
public record InfrastructureResourceLocationHealthVO(
        String registrationAlias,
        String healthState,
        String healthReasonText,
        String healthNextActionLabel) {
}
```

- [ ] **Step 4: 详情 VO 加字段**

在 `InfrastructureResourceDetailVO` 的 record 组件末尾追加
`List<InfrastructureResourceLocationHealthVO> locationHealth`，并同步既有
静态工厂方法的形参与调用。

- [ ] **Step 5: 装配处 join**

在 `InfrastructureResourceLocatorServiceImpl` 的 `scanStates` 装配之后、
`return new InfrastructureResourceDetailVO(...)` 之前插入：

**依赖注入前置（实测：locator 服务当前拿不到连接快照）**：
`InfrastructureResourceLocatorServiceImpl` 只注入了 `catalogMapper` 与
`scanStateMapper`（构造器在 155-200 行），**没有** snapshot mapper。因此本步骤要先
按 `scanStateMapper` 的既有形状加一个字段与构造器参数：

```java
private final InfrastructureConnectionSnapshotMapper snapshotMapper;
```

在**最长的那个**构造器（其余重载已 `this(...)` 委托过来）的参数表里，紧随
`InfrastructureResourceScanStateMapper scanStateMapper` 之后插入
`InfrastructureConnectionSnapshotMapper snapshotMapper`，并在体内加
`this.snapshotMapper = require(snapshotMapper);`（与 197 行同款）。所有委托重载与
装配处（Spring 自动装配按类型解析，无需改配置类）随之传参。

然后在 `InfrastructureConnectionSnapshotMapper` 补一个按 dataId 批量取已发布记录的
方法（与既有 `selectPublishedRecordByConnectionId` 同族，单条→批量）：

```java
List<InfrastructureConnectionSnapshotRecord> selectPublishedRecordsByDataIds(
        @Param("dataIds") List<String> dataIds);
```

对应 XML（`InfrastructureConnectionSnapshotMapper.xml`，PG 单方言，与既有
`selectPublishedRecordByConnectionId` 的 published 过滤条件逐字一致）：

```xml
<select id="selectPublishedRecordsByDataIds" resultMap="SnapshotRecordMap">
    SELECT r.id, r.snapshot_id, r.connection_id, r.connection_source_key,
           r.environment, r.provider_type, r.product_type, r.category, r.parse_status,
           r.connectivity_status, r.reason_code, r.last_verified_at, r.latency_ms,
           r.verification_origin, r.verification_reusable_until,
           r.region_id, r.instance_id, r.instance_name, r.namespace_id, r.namespace_name,
           r.config_group, r.data_id, r.config_format,
           r.health_state, r.health_reason_code, r.health_reason_text, r.health_next_action,
           r.record_json,
           r.create_time, r.update_time
    FROM infra_connection_snapshot_record r
    INNER JOIN infra_connection_snapshot s ON s.id = r.snapshot_id
    WHERE s.status = 'PUBLISHED'
      AND r.data_id IN
      <foreach item="dataId" collection="dataIds" open="(" separator="," close=")">
          #{dataId}
      </foreach>
</select>
```

（列清单与 `resultMap="SnapshotRecordMap"` 逐字照抄既有
`selectPublishedRecordByConnectionId`——`SELECT r.*` 不符合本文件约定，勿用。）

再在装配处（`scanStates` 之后、`return` 之前）插入：

```java
// alias 是出参键，dataId 是 join 键——两者不可互换（见本任务开头的实测结论）。
Map<String, String> aliasByDataId = new LinkedHashMap<>();
for (InfrastructureResourceCatalog location : locations) {
    String dataId = location.getDataId();
    String alias = location.getRegistrationAlias();
    if (dataId != null && !dataId.isBlank() && alias != null && !alias.isBlank()) {
        aliasByDataId.putIfAbsent(dataId, alias);
    }
}
List<InfrastructureResourceLocationHealthVO> locationHealth = new ArrayList<>();
if (!aliasByDataId.isEmpty()) {
    List<InfrastructureConnectionSnapshotRecord> records = snapshotMapper
            .selectPublishedRecordsByDataIds(new ArrayList<>(aliasByDataId.keySet()));
    Set<String> emitted = new LinkedHashSet<>();
    for (InfrastructureConnectionSnapshotRecord record : records) {
        if (record == null) {
            continue;
        }
        String alias = aliasByDataId.get(record.getDataId());
        // 查不到就不下发：前端 decorateLocationHealth 归 unregistered 并显示
        // 「未登记」，不留空白。
        if (alias == null || !emitted.add(alias)) {
            continue;
        }
        // nextActionLabel 不落库，由文案层从动作码现算（与 toConnectionVO 同款）。
        locationHealth.add(new InfrastructureResourceLocationHealthVO(
                alias, record.getHealthState(), record.getHealthReasonText(),
                InfrastructureHealthNarrative.nextActionLabel(record.getHealthNextAction())));
    }
}
```

把 `locationHealth` 作为末位实参传入 `InfrastructureResourceDetailVO` 构造。

**注意**：只读取快照上已落库的健康字段，不调用 `InfrastructureConnectionHealth.evaluate`
重算——健康判定的单一来源是快照轮转，此处重算会产生第二个真相。

- [ ] **Step 6: 跑测试确认通过**

```bash
cd infrastructure-spring-boot-starter && mvn -o test -Dtest=InfrastructureResourceLocatorServiceTest
```

Expected: 新增 2 个测试 PASS，该类既有测试无回归

- [ ] **Step 7: 跑后端全量守基线**

```bash
cd infrastructure-spring-boot-starter && mvn -o clean test
```

Expected: Tests run 2506+（原 2504 + 新增 2），Failures: 0

- [ ] **Step 8: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureResourceLocationHealthVO.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureResourceDetailVO.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceTest.java
git commit -m "feat(infra): 详情随行下发 alias→连接健康——前端无 join 键故服务端配对"
```

### Task 7: 位置卡渲染健康装饰（P1 收口）

**Files:**
- Modify: `console/src/pages/ResourceLocatorPage.tsx:1434-1462`（配置穷举 / 单配置两个分支）
- Modify: `console/src/api/infrastructure.ts`（`InfrastructureResourceDetailVO` 增 `locationHealth?`）
- Test: `console/tests/resourceLocatorPage.contract.test.ts`

**Interfaces:**
- Consumes: Task 5 的 `decorateLocationHealth` / `LocationHealthDecoration`；Task 6 下发的
  `locationHealth` 字段
- Produces: 无（渲染终点）

**为什么改这两个分支**：位置卡的「查找连接」在 1434 行分叉——`group.sources.length > 1`
走配置穷举逐行渲染，否则走单配置。健康必须贴在**每个配置行**旁（用户要决策的正是
「点哪个配置」）；只贴卡头会让 10 个配置共享一个结论，等于没说。

- [ ] **Step 1: 写失败的契约测试**

```ts
test('位置卡两个分支都渲染健康装饰，且健康态不出徽标', () => {
  const source = read('src/pages/ResourceLocatorPage.tsx');
  const hits = source.match(/<LocationHealthTag/g) || [];
  assert.ok(hits.length >= 2, `期望穷举与单配置两分支都装饰，实际 ${hits.length} 处`);
  assert.match(source, /decorateLocationHealth\(/);
  // 健康即沉默：必须判 tone 后才出 Tag，不允许无条件渲染
  assert.match(source, /tone === 'healthy'/);
});
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/resourceLocatorPage.contract.test.ts`
Expected: FAIL，`<LocationHealthTag` 0 处

- [ ] **Step 3: 补 API 类型**

在 `src/api/infrastructure.ts` 导出新接口，并给 `InfrastructureResourceDetailVO` 加字段：

```ts
export interface InfrastructureResourceLocationHealthVO {
  registrationAlias: string;
  healthState: string | null;
  healthReasonText: string | null;
  healthNextActionLabel: string | null;
}
```

```ts
  locationHealth?: InfrastructureResourceLocationHealthVO[] | null;
```

- [ ] **Step 4: 渲染装饰**

在 122 行附近的 import 块加入 `decorateLocationHealth`（与 `groupLocationsByPosition` 同块）。

在 `allLocationGroups`（1193 行）之后建一次索引，避免每行 find：

```tsx
const healthByAlias = new Map(
  (detail.locationHealth || []).map((entry) => [entry.registrationAlias, entry]),
);
```

在页面组件内、`return` 之前定义共用小组件（两分支复用，避免复制粘贴）：

```tsx
const LocationHealthTag = ({ alias }: { alias?: string | null }) => {
  const decoration = decorateLocationHealth(
    alias ? healthByAlias.get(alias) : undefined,
  );
  // 健康即沉默：只有非 healthy 才占用视觉预算
  if (decoration.tone === 'healthy') {
    return null;
  }
  const color = decoration.tone === 'blocked' ? 'red'
    : decoration.tone === 'degraded' ? 'orange' : 'default';
  return (
    <Tooltip title={decoration.detail || undefined}>
      <Tag color={color}>{decoration.label}</Tag>
    </Tooltip>
  );
};
```

配置穷举分支：在 `infra-location-source-row` 内、「查找连接」按钮**之前**插入
`<LocationHealthTag alias={source.registrationAlias} />`。

单配置分支：在 `infra-location-actions` 内、按钮之前插入
`<LocationHealthTag alias={location.registrationAlias} />`。

- [ ] **Step 5: 运行测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/resourceLocatorPage.contract.test.ts`
Expected: PASS

- [ ] **Step 6: 全量 + 类型检查**

```bash
cd infrastructure-spring-boot-starter/console && npm test && npx tsc --noEmit
```

Expected: 全绿，用例数不低于既有基线

- [ ] **Step 7: 提交**

```bash
git add console/src/pages/ResourceLocatorPage.tsx console/src/api/infrastructure.ts console/tests/resourceLocatorPage.contract.test.ts
git commit -m "feat(console): 位置卡按配置行渲染连接健康——健康沉默、未登记不留空白"
```

---

## P2：收录收敛观察台（空态进度实况 + 凭据失败清单）

**背景实测（写代码前必读）**：
- `InfrastructureScanProgress` 是**每扫描器/资源粒度**的进度，**不是**来源粒度——
  空态想说「x/y 来源」不能用它。
- 来源粒度的持久真相在 `infra_resource_scan_state` 表（HANDOVER 实测：270 来源 /
  137 SUCCESS / 133 PARTIAL）。
- `InfrastructureResourceScanStateMapper` 现有三个方法（`upsert` /
  `selectBySourceKeys` / `selectBackoffBlockedSourceKeys`），**没有**按状态聚合的查询，
  且 `selectBySourceKeys` 要求先有 key——因此 P2 必须新增聚合查询。
- 状态枚举只有三值：`SUCCESS` / `PARTIAL` / `FAILED`（`InfrastructureScanStatus`）。
  「未调度」不是枚举值，而是 registry 有源但 scan_state 无行——**口径必须靠差集算**，
  不能凭空造第四个枚举。
- mapper XML 是 **PG 单方言**（1.0.17 起存储底座强制 PG），无需写双方言分支。

### Task 8: 扫描覆盖度聚合查询

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureResourceScanStateMapper.java`
- Modify: `src/main/resources/mapper/infrastructure/InfrastructureResourceScanStateMapper.xml`
- Create: `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureScanCoverage.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureScanCoverageTest.java`

**Interfaces:**
- Consumes: 无（数据层起点）
- Produces: `InfrastructureScanCoverage`（不可变值对象），字段
  `int totalSources` / `int successCount` / `int partialCount` / `int failedCount`
  / `int unscheduledCount`；`List<InfrastructureScanStateCountRow>`
  （`String status` / `int count`）；mapper 方法
  `List<InfrastructureScanStateCountRow> countByStatus(@Param("origin") String origin)`
  与 `int countRegisteredSources(@Param("origin") String origin)`

- [ ] **Step 1: 写失败的单元测试**

```java
@Test
void unscheduledIsRegistryMinusScanStateNotAFourthEnum() {
    List<InfrastructureScanStateCountRow> rows = List.of(
            new InfrastructureScanStateCountRow("SUCCESS", 137),
            new InfrastructureScanStateCountRow("PARTIAL", 133));
    InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(270, rows);
    assertEquals(270, coverage.getTotalSources());
    assertEquals(137, coverage.getSuccessCount());
    assertEquals(133, coverage.getPartialCount());
    assertEquals(0, coverage.getFailedCount());
    assertEquals(0, coverage.getUnscheduledCount());
}

@Test
void unscheduledCountsRegisteredSourcesWithoutAnyScanStateRow() {
    InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(
            300, List.of(new InfrastructureScanStateCountRow("SUCCESS", 137)));
    assertEquals(163, coverage.getUnscheduledCount());
}

@Test
void neverReportsNegativeUnscheduledWhenScanStateOutrunsRegistry() {
    // registry 是坐标超集但存在刷新时序窗口；负数会让空态说出「-3 个来源待扫」
    InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(
            100, List.of(new InfrastructureScanStateCountRow("SUCCESS", 137)));
    assertEquals(0, coverage.getUnscheduledCount());
}

@Test
void ignoresUnknownStatusRatherThanThrowing() {
    InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(
            10, List.of(new InfrastructureScanStateCountRow("FUTURE_STATE", 4)));
    assertEquals(0, coverage.getSuccessCount());
    assertEquals(10, coverage.getUnscheduledCount());
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd infrastructure-spring-boot-starter && mvn -o test -Dtest=InfrastructureScanCoverageTest`
Expected: 编译失败，`InfrastructureScanCoverage` 不存在

- [ ] **Step 3: 实现值对象**

```java
package io.github.dengmeiluan.infra.catalog;

import java.util.List;
import lombok.Getter;

/**
 * 来源粒度的收录覆盖度。「未调度」= registry 已登记来源 − scan_state 已有行，
 * 不是第四个枚举值（InfrastructureScanStatus 只有 SUCCESS/PARTIAL/FAILED）。
 */
@Getter
public final class InfrastructureScanCoverage {

    private final int totalSources;
    private final int successCount;
    private final int partialCount;
    private final int failedCount;
    private final int unscheduledCount;

    private InfrastructureScanCoverage(int totalSources, int successCount,
                                      int partialCount, int failedCount) {
        this.totalSources = Math.max(0, totalSources);
        this.successCount = successCount;
        this.partialCount = partialCount;
        this.failedCount = failedCount;
        int scanned = successCount + partialCount + failedCount;
        // registry 为坐标超集且与 scan_state 刷新存在时序窗口——下限截断到 0，
        // 否则空态会说出「-3 个来源待扫」。
        this.unscheduledCount = Math.max(0, this.totalSources - scanned);
    }

    public static InfrastructureScanCoverage of(
            int registeredSources, List<InfrastructureScanStateCountRow> rows) {
        int success = 0;
        int partial = 0;
        int failed = 0;
        for (InfrastructureScanStateCountRow row : rows == null ? List.<InfrastructureScanStateCountRow>of() : rows) {
            if (row == null || row.getStatus() == null) {
                continue;
            }
            switch (row.getStatus()) {
                case "SUCCESS" -> success += row.getCount();
                case "PARTIAL" -> partial += row.getCount();
                case "FAILED" -> failed += row.getCount();
                default -> { /* 未知状态忽略，不抛——新枚举上线不应打挂看板 */ }
            }
        }
        return new InfrastructureScanCoverage(registeredSources, success, partial, failed);
    }
}
```

同包新建行对象：

```java
package io.github.dengmeiluan.infra.catalog;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** countByStatus 的投影行（MyBatis 需无参构造与 setter）。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InfrastructureScanStateCountRow {
    private String status;
    private int count;
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `cd infrastructure-spring-boot-starter && mvn -o test -Dtest=InfrastructureScanCoverageTest`
Expected: 4 tests pass

- [ ] **Step 5: 补 mapper 方法与 XML**

`InfrastructureResourceScanStateMapper` 追加：

```java
    List<InfrastructureScanStateCountRow> countByStatus(@Param("origin") String origin);

    int countRegisteredSources(@Param("origin") String origin);
```

`InfrastructureResourceScanStateMapper.xml` 追加（PG 单方言）：

```xml
<select id="countByStatus" resultType="io.github.dengmeiluan.infra.catalog.InfrastructureScanStateCountRow">
    SELECT status AS "status", COUNT(*) AS "count"
    FROM infra_resource_scan_state
    WHERE catalog_origin = #{origin}
    GROUP BY status
</select>

<select id="countRegisteredSources" resultType="int">
    SELECT COUNT(DISTINCT source_key)
    FROM infra_resource_source_registry
    WHERE catalog_origin = #{origin}
</select>
```

- [ ] **Step 6: 全量回归**

```bash
cd infrastructure-spring-boot-starter && mvn -o clean test
```

Expected: 全绿，用例数不低于既有基线

- [ ] **Step 7: 提交**

```bash
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureScanCoverage.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureScanStateCountRow.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureResourceScanStateMapper.java infrastructure-spring-boot-starter/src/main/resources/mapper/infrastructure/InfrastructureResourceScanStateMapper.xml infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureScanCoverageTest.java
git commit -m "feat(infra): 来源粒度收录覆盖度聚合——未调度按 registry 差集算而非造枚举"
```

---

### Task 9: 空态说出首轮扫描实况（x/y 来源）

**Files:**
- Modify: `console/src/features/resource-locator/resourceLocatorView.ts:925-977`
  （`EmptyCatalogGuidanceInput` + `emptyCatalogGuidance`）
- Test: `console/tests/resourceLocatorView.test.ts`

**Interfaces:**
- Consumes: Task 8 的覆盖度口径（`totalSources` / `scannedSources`）
- Produces: `EmptyCatalogGuidanceInput` 新增可选字段
  `scanCoverage?: { totalSources: number; scannedSources: number } | null`；
  `emptyCatalogGuidance` 返回值形状不变（`title` / `description` / `showRefreshAction`）

**必须保留的既有纪律**（这函数是「不可考就不断言」的范本，别破坏它）：
- `optionsLoaded === false` → 返回 `null`，不猜。
- `registeredSourceCount === null`（无刷新权限，登记状况不可考）→ 文案不得出现具体数字。
- `registeredSourceCount === 0` → 说出登记位置，`showRefreshAction: false`。
- 新增的扫描实况**只是在已有分档里替换 title/description**，不新增第四个返回分支，
  也不改 `showRefreshAction` 的既有判定。

- [ ] **Step 1: 写失败的测试**

```ts
test('首轮扫描进行中时空态说出 x/y 来源实况', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 137 },
  });
  assert.ok(guidance);
  assert.match(guidance.title, /137\s*\/\s*270/);
  assert.equal(guidance.showRefreshAction, true);
});

test('扫描实况不可考时回退既有文案，不编造进度', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: null,
  });
  assert.ok(guidance);
  assert.match(guidance.title, /尚未完成首次目录刷新/);
  assert.doesNotMatch(guidance.title, /\//);
});

test('无刷新权限的账号即便有覆盖度也不吐具体来源数', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: null,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 137 },
  });
  assert.ok(guidance);
  assert.doesNotMatch(guidance.title, /270|137/);
  assert.equal(guidance.showRefreshAction, false);
});

test('扫描已全部完成但目录空时不说进行中', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 270 },
  });
  assert.ok(guidance);
  assert.doesNotMatch(guidance.title, /进行中/);
});
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/resourceLocatorView.test.ts`
Expected: FAIL，`title` 不含 `137/270`

- [ ] **Step 3: 扩类型**

在 `EmptyCatalogGuidanceInput` 末尾加：

```ts
  /** null = 覆盖度不可考（聚合查询失败/未授权）——此时不得编造进度 */
  scanCoverage?: { totalSources: number; scannedSources: number } | null;
```

- [ ] **Step 4: 在既有分档内替换文案**

在 `if (!input.catalogUpdatedAt) {` 分支内、`return` 之前插入：

```ts
    const coverage = input.scanCoverage;
    // 只在「登记状况可考 + 覆盖度可考 + 确实还没扫完」三者同时成立时说进度；
    // 任一不成立都回退既有文案，绝不编造。
    const inProgress = sourceCountKnown && coverage
      && coverage.totalSources > 0
      && coverage.scannedSources < coverage.totalSources;
    if (inProgress) {
      return {
        title: `首轮扫描进行中 ${coverage.scannedSources}/${coverage.totalSources} 个${INFRA_TERMS.source}`,
        description: `已完成的${INFRA_TERMS.source}结果会陆续进入目录，无需等待全部扫完即可开始检索；`
          + '当前条件下暂无匹配资源。',
        showRefreshAction: true,
      };
    }
```

- [ ] **Step 5: 运行测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/resourceLocatorView.test.ts`
Expected: PASS（含既有该文件全部用例）

- [ ] **Step 6: 全量 + 类型检查**

```bash
cd infrastructure-spring-boot-starter/console && npm test && npx tsc --noEmit
```

Expected: 全绿

- [ ] **Step 7: 提交**

```bash
git add console/src/features/resource-locator/resourceLocatorView.ts console/tests/resourceLocatorView.test.ts
git commit -m "feat(console): 空态说出首轮扫描 x/y 来源实况——不可考时回退不编造"
```

---

### Task 10: 凭据失败来源清单的可读投影（P2 收口）

**Files:**
- Create: `console/src/features/resource-locator/scanCoverageView.ts`
- Test: `console/tests/scanCoverageView.test.ts`

**Interfaces:**
- Consumes: Task 8 的 `InfrastructureScanCoverage` 字段口径与 scan_state 行形状
- Produces: `scanCoverageSummary(coverage): Array<{ label: string; value: string }>`；
  `credentialFailureRows(states): CredentialFailureRow[]`，
  `CredentialFailureRow = { sourceLabel: string; reason: string; retryHint: string; severity: 'transient' | 'persistent' }`

**为什么是纯函数模块**：与 `resourceLocatorView.ts` 同款——判定与文案先在 node
test runner 下锁死，页面只做渲染。HANDOVER 实测「59 个 READONLY_VERIFICATION_FAILED
是历史瞬时失败，凭据实测正常」——所以清单必须区分**瞬时**与**持续**，否则运营会去
排查 59 个假问题。`consecutiveFailures` 就是这个区分依据（scan_state 实有字段）。

- [ ] **Step 1: 写失败的测试**

```ts
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  scanCoverageSummary,
  credentialFailureRows,
} from '../src/features/resource-locator/scanCoverageView.ts';

test('覆盖度摘要按 SUCCESS/PARTIAL/未调度分档且带百分比', () => {
  const rows = scanCoverageSummary({
    totalSources: 270, successCount: 137, partialCount: 133,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '270');
  assert.match(byLabel['扫描成功'], /137/);
  assert.match(byLabel['扫描成功'], /51%/);
  assert.match(byLabel['部分成功'], /133/);
});

test('零来源时不除零', () => {
  const rows = scanCoverageSummary({
    totalSources: 0, successCount: 0, partialCount: 0,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '0');
  assert.doesNotMatch(byLabel['扫描成功'], /NaN|Infinity/);
});

test('单次失败判为瞬时并给出「无需处理」指引', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'qa_dwd_bond_conn.properties',
    status: 'PARTIAL',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 1,
    nextAttemptAfter: '2026-09-01T10:00:00Z',
  }]);
  assert.equal(row.severity, 'transient');
  assert.match(row.retryHint, /自动重试/);
  assert.equal(row.sourceLabel, 'qa_dwd_bond_conn.properties');
});

test('连续失败达阈值判为持续并指向凭据修复', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'prod_core_conn.properties',
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 3,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.severity, 'persistent');
  assert.match(row.retryHint, /凭据/);
});

test('SUCCESS 来源不进失败清单', () => {
  assert.equal(credentialFailureRows([{
    locatorConnectionId: 'ok_conn.properties',
    status: 'SUCCESS',
    errorCode: null,
    errorSummary: null,
    consecutiveFailures: 0,
    nextAttemptAfter: null,
  }]).length, 0);
});

test('缺来源标识时回退占位而非空白行', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: null,
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: null,
    consecutiveFailures: 5,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.sourceLabel, '（来源标识缺失）');
  assert.ok(row.reason.length > 0);
});
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/scanCoverageView.test.ts`
Expected: FAIL，模块不存在

- [ ] **Step 3: 实现纯函数模块**

```ts
export interface ScanCoverageLike {
  totalSources: number;
  successCount: number;
  partialCount: number;
  failedCount: number;
  unscheduledCount: number;
}

const pct = (part: number, total: number): string => (
  total > 0 ? `（${Math.round((part / total) * 100)}%）` : ''
);

export const scanCoverageSummary = (
  coverage: ScanCoverageLike,
): Array<{ label: string; value: string }> => {
  const total = Math.max(0, coverage.totalSources);
  return [
    { label: '已登记来源', value: `${total}` },
    { label: '扫描成功', value: `${coverage.successCount}${pct(coverage.successCount, total)}` },
    { label: '部分成功', value: `${coverage.partialCount}${pct(coverage.partialCount, total)}` },
    { label: '扫描失败', value: `${coverage.failedCount}${pct(coverage.failedCount, total)}` },
    { label: '未调度', value: `${coverage.unscheduledCount}${pct(coverage.unscheduledCount, total)}` },
  ];
};

export interface ScanStateLike {
  locatorConnectionId?: string | null;
  status?: string | null;
  errorCode?: string | null;
  errorSummary?: string | null;
  consecutiveFailures?: number | null;
  nextAttemptAfter?: string | null;
}

export interface CredentialFailureRow {
  sourceLabel: string;
  reason: string;
  retryHint: string;
  severity: 'transient' | 'persistent';
}

/** 连续失败达此数判为持续问题：低于它按瞬时处理（HANDOVER 实测 59 例历史瞬时
 *  失败凭据其实正常——不分档会让运营排查一堆假问题）。 */
const PERSISTENT_FAILURE_THRESHOLD = 3;

export const credentialFailureRows = (
  states: readonly ScanStateLike[] | null | undefined,
): CredentialFailureRow[] => {
  const rows: CredentialFailureRow[] = [];
  for (const state of states || []) {
    if (!state || state.status === 'SUCCESS' || !state.errorCode) {
      continue;
    }
    const failures = state.consecutiveFailures || 0;
    const persistent = failures >= PERSISTENT_FAILURE_THRESHOLD;
    rows.push({
      sourceLabel: (state.locatorConnectionId || '').trim() || '（来源标识缺失）',
      reason: (state.errorSummary || '').trim() || state.errorCode,
      retryHint: persistent
        ? `已连续失败 ${failures} 次，请检查该来源的只读凭据是否被轮换或回收`
        : '按退避策略自动重试中，通常无需处理',
      severity: persistent ? 'persistent' : 'transient',
    });
  }
  return rows;
};
```

- [ ] **Step 4: 运行测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console && node --test tests/scanCoverageView.test.ts`
Expected: 6 tests pass

- [ ] **Step 5: 变异验证（确认测试真的在断言）**

把 `PERSISTENT_FAILURE_THRESHOLD` 临时改成 `999`，重跑 Step 4。
Expected: 「连续失败达阈值判为持续」FAIL。改回 `3` 并重新确认全绿。

- [ ] **Step 6: 全量 + 类型检查**

```bash
cd infrastructure-spring-boot-starter/console && npm test && npx tsc --noEmit
```

Expected: 全绿

- [ ] **Step 7: 提交**

```bash
git add console/src/features/resource-locator/scanCoverageView.ts console/tests/scanCoverageView.test.ts
git commit -m "feat(console): 凭据失败清单区分瞬时/持续——避免运营排查假问题"
```

---

## 自检记录

**规格覆盖**：P0（面板放行/取数参数化/结果适配/资源中心挂载）= Task 1-4；
P1（健康纯函数/服务端 join/位置卡渲染）= Task 5-7；
P2（覆盖度聚合/空态实况/失败清单）= Task 8-10。

**实测修正（写计划过程中发现规格与代码不符，已按代码为准）**：
1. 面板 `visibleResultGroups` 对未知类型 fail-closed，故 P0 必须先扩
   `PALETTE_OBJECT_TYPES` 白名单——否则挂上去也不显示。
2. 面板取数硬编码连接接口，「直接复用」不成立，须先参数化数据源。
3. 连接健康是四态枚举（`HEALTHY`/`DEGRADED`/`BLOCKED`/`UNKNOWN`），
   规格里的 `healthy: boolean` 会把 `UNKNOWN` 折叠成「健康」——已改为四态映射。
4. `InfrastructureConnectionVO` **没有** `registrationAlias`，前端无 join 键，
   故 P1 改为服务端 join；且真正的共有键是 `dataId` 而非 alias。
5. `healthNextActionLabel` 不落库，须用 `InfrastructureHealthNarrative.nextActionLabel`
   现算；locator 服务原本没注入 snapshot mapper，已补注入步骤。
6. `InfrastructureScanProgress` 是资源粒度而非来源粒度，来源真相在 scan_state 表；
   「未调度」不是枚举值，须按 registry 差集算并做负数下限截断。

**占位符扫描**：无 TBD/TODO；每个代码步骤都带可执行代码块与预期输出。

**类型一致性**：`LocationHealthDecoration.tone` 四值在 Task 5 定义、Task 7 消费一致；
`InfrastructureResourceLocationHealthVO` 四字段在 Task 6 产出、Task 7 声明一致；
`ScanCoverageLike` 五字段与 Task 8 的 `InfrastructureScanCoverage` getter 同名。

