# A 组:ES 托管重建控制台前端修复 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 修复托管重建控制台前端 3 类真实使用问题:diff 降噪、向导切页弹回、完成态可回退。

**Architecture:** 纯前端改动,只动 `console/src/utils/configDiffView.ts`(降噪判定纯函数)与 `console/src/views/AdhocRebuildView.vue`(step 持久化 + 终态锁死)。零后端,零架构影响。降噪在**呈现层**做——不改 `configDiff.ts` 的 diff 计算,只对已算出的 row 加"等价噪声"判定并在 UI 折叠。

**Tech Stack:** Vue 3 + TypeScript + vitest,vite 构建。

## Global Constraints

- 零新增依赖,含测试依赖。
- 只动 `console/src/utils/configDiffView.ts` 和 `console/src/views/AdhocRebuildView.vue`(#1 可选拆一个小折叠组件到 `console/src/components/`)。
- 不改 `configDiff.ts` 的 diff 计算逻辑(降噪是呈现层 overlay,不动 kind 契约)。
- 前端测试基线 **805 passed / 39 文件**,不许变少;新增断言须做变异验证(改坏 → 红),不写恒真。
- `npx vue-tsc --noEmit -p tsconfig.json` 须 0 错。
- `.e2e/*.png|*.json|*.txt` 不 git add;`.e2e/*.js` 必须 LF;仓库根 `node_modules/` 未被 gitignore,禁 `git add .`/`-A`/通配。
- git commit 带 pathspec,`-m` 在 `--` 前。
- 最终随 starter 2.2.7 发布,升 basic + quotehub 两端依赖(在 B 组或单独发布波次统一做)。

## File Structure

- `console/src/utils/configDiffView.ts`:新增 `isBenignDefault(row)` 纯函数 + `partitionDiffRows(rows)` 分区函数。
- `console/src/views/AdhocRebuildView.vue`:diff 表分区渲染(真差异区展开 + 等价噪声区折叠);step 存 sessionStorage;终态锁 step 条 + 只读视图。
- `console/src/utils/__tests__/configDiffView.spec.ts`:降噪判定 + 分区的单测。
- `console/src/__tests__/adhocDiffWiring.spec.ts`:挂真组件验证分区渲染 + 终态锁死 + step 复原。

---

## Task 1: diff 降噪判定纯函数 `isBenignDefault`

**Files:**
- Modify: `console/src/utils/configDiffView.ts`(在 `kindNote` 后追加)
- Test: `console/src/utils/__tests__/configDiffView.spec.ts`

**Interfaces:**
- Consumes: `ConfigDiffRow`(来自 `./configDiff`,结构 `{path,kind,expected,actual,reason?}`)。
- Produces: `isBenignDefault(row: ConfigDiffRow): boolean` —— 仅当 row 是"ES 已知等价默认值噪声"时返回 true。

- [ ] **Step 1: 写失败测试**

在 `configDiffView.spec.ts` 末尾追加:

```typescript
import { isBenignDefault } from '../configDiffView';
import type { ConfigDiffRow } from '../configDiff';

const row = (p: string, kind: ConfigDiffRow['kind'], expected: unknown, actual: unknown): ConfigDiffRow =>
  ({ path: p, kind, expected, actual });

describe('isBenignDefault: ES 已知等价默认值噪声', () => {
  it('text 字段 norms=true(期望有实际没有)判为噪声', () => {
    expect(isBenignDefault(row('properties.assetShortName.norms', 'added', true, undefined))).toBe(true);
  });
  it('text 字段 store=false(期望有实际没有)判为噪声', () => {
    expect(isBenignDefault(row('properties.assetShortName.store', 'added', false, undefined))).toBe(true);
  });
  it('doc_values=true 判为噪声', () => {
    expect(isBenignDefault(row('properties.x.doc_values', 'added', true, undefined))).toBe(true);
  });
  it('_class:keyword(实际有期望没有)不是噪声——是 spring-data-es 注入的真差异', () => {
    expect(isBenignDefault(row('properties._class.type', 'removed', undefined, 'keyword'))).toBe(false);
  });
  it('dynamic_templates(实际有期望没有)不是噪声', () => {
    expect(isBenignDefault(row('dynamic_templates', 'removed', undefined, [{}]))).toBe(false);
  });
  it('bondSecondMarketSort.type:long(实际有期望没有)不是噪声', () => {
    expect(isBenignDefault(row('properties.bondSecondMarketSort.type', 'removed', undefined, 'long'))).toBe(false);
  });
  it('norms=false(非默认值)不判为噪声——显式关闭 norms 是有意的', () => {
    expect(isBenignDefault(row('properties.x.norms', 'added', false, undefined))).toBe(false);
  });
  it('changed 行永不判为噪声(两侧都有值不同,必是真差异)', () => {
    expect(isBenignDefault(row('properties.x.type', 'changed', 'text', 'keyword'))).toBe(false);
  });
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd console && npx vitest run src/utils/__tests__/configDiffView.spec.ts`
Expected: FAIL,`isBenignDefault is not a function`。

- [ ] **Step 3: 实现 `isBenignDefault`**

在 `configDiffView.ts` 的 `kindNote` 函数之后追加:

```typescript
/**
 * 该 diff 行是否为「ES 已知等价默认值噪声」——期望侧显式声明了某属性,而 ES 因其
 * 等于该字段类型的默认值而不回报,导致 diff 报 added(期望有、实际没有)。
 *
 * 仅 added 且属性值等于 ES 6.7.2 已知默认值时判 true。判据来自 ES 官方默认值,
 * 逐条列举、不猜:命中规则外的一律 false(宁可多报,不漏报真差异)。
 * removed / changed 永不判噪声——removed 是 ES 有而期望没有(如 _class 注入、
 * dynamic_templates),changed 是两侧值不同,都是需人工看的真差异。
 */
export function isBenignDefault(row: Pick<ConfigDiffRow, 'kind' | 'path' | 'expected'>): boolean {
  if (row.kind !== 'added') return false;
  const leaf = row.path.slice(row.path.lastIndexOf('.') + 1);
  const v = row.expected;
  // ES 6.7.2 已知默认值:属性名 -> 判定该值是否等于默认
  switch (leaf) {
    case 'norms':       return v === true;   // text/keyword norms 默认 true,ES 不回报
    case 'store':       return v === false;  // store 默认 false
    case 'doc_values':  return v === true;   // 多数类型 doc_values 默认 true
    case 'index':       return v === true;   // index 默认 true
    case 'coerce':      return false;        // 实测 coerce:true ES 会回报,不算噪声
    default:            return false;
  }
}
```

需在文件顶部 import 已存在:`import type { ConfigDiffKind, ConfigDiffRow } from './configDiff';`(已在第 18 行,无需改)。

- [ ] **Step 4: 运行确认通过**

Run: `cd console && npx vitest run src/utils/__tests__/configDiffView.spec.ts`
Expected: PASS,新增 8 条全绿。

- [ ] **Step 5: 变异验证**

把 `case 'norms': return v === true;` 改成 `return false;`,重跑,确认 "norms=true 判为噪声" 转红;恢复。把 `if (row.kind !== 'added') return false;` 删掉,确认 "_class / dynamic_templates 不是噪声" 转红(因为它们变成会被误判);恢复。贴变异真实输出。

- [ ] **Step 6: 提交**

```bash
git commit -m "feat(console): diff 降噪判定 isBenignDefault(ES 已知等价默认值)" -- console/src/utils/configDiffView.ts console/src/utils/__tests__/configDiffView.spec.ts
```

---

## Task 2: diff 行分区函数 `partitionDiffRows`

**Files:**
- Modify: `console/src/utils/configDiffView.ts`(在 `isBenignDefault` 后追加)
- Test: `console/src/utils/__tests__/configDiffView.spec.ts`

**Interfaces:**
- Consumes: `isBenignDefault`(Task 1),`ConfigDiffRow[]`。
- Produces: `partitionDiffRows(rows: ConfigDiffRow[]): { real: ConfigDiffRow[]; benign: ConfigDiffRow[] }` —— real=真差异(默认展开),benign=等价噪声(默认折叠)。`same`/`ignored` 行不进任何一区(它们不是差异)。

- [ ] **Step 1: 写失败测试**

追加到 `configDiffView.spec.ts`:

```typescript
import { partitionDiffRows } from '../configDiffView';

describe('partitionDiffRows: 真差异 vs 等价噪声', () => {
  const rows: ConfigDiffRow[] = [
    row('properties.assetShortName.norms', 'added', true, undefined),   // 噪声
    row('properties.assetShortName.store', 'added', false, undefined),  // 噪声
    row('properties._class.type', 'removed', undefined, 'keyword'),     // 真差异
    row('dynamic_templates', 'removed', undefined, [{}]),               // 真差异
    row('properties.assetCode.type', 'same', 'text', 'text'),           // same,不进区
  ];
  it('真差异区恰好 2 项(_class + dynamic_templates)', () => {
    expect(partitionDiffRows(rows).real.map(r => r.path))
      .toEqual(['properties._class.type', 'dynamic_templates']);
  });
  it('等价噪声区恰好 2 项(norms + store)', () => {
    expect(partitionDiffRows(rows).benign.map(r => r.path))
      .toEqual(['properties.assetShortName.norms', 'properties.assetShortName.store']);
  });
  it('same 行不进任何一区', () => {
    const p = partitionDiffRows(rows);
    expect(p.real.concat(p.benign).some(r => r.kind === 'same')).toBe(false);
  });
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd console && npx vitest run src/utils/__tests__/configDiffView.spec.ts`
Expected: FAIL,`partitionDiffRows is not a function`。

- [ ] **Step 3: 实现**

在 `configDiffView.ts` 追加:

```typescript
/**
 * 把 diff 行分成「真差异」(默认展开)与「等价噪声」(默认折叠)两区。
 * same / ignored 不是差异,两区都不进——它们不需要用户关注。
 */
export function partitionDiffRows(rows: ConfigDiffRow[]): { real: ConfigDiffRow[]; benign: ConfigDiffRow[] } {
  const real: ConfigDiffRow[] = [];
  const benign: ConfigDiffRow[] = [];
  for (const r of rows) {
    if (r.kind === 'same' || r.kind === 'ignored') continue;
    if (isBenignDefault(r)) benign.push(r); else real.push(r);
  }
  return { real, benign };
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd console && npx vitest run src/utils/__tests__/configDiffView.spec.ts`
Expected: PASS。

- [ ] **Step 5: 变异验证**

把 `if (isBenignDefault(r)) benign.push(r); else real.push(r);` 的 benign/real 对调,确认两条分区断言转红;恢复。贴输出。

- [ ] **Step 6: 提交**

```bash
git commit -m "feat(console): diff 行分区 partitionDiffRows(真差异/等价噪声)" -- console/src/utils/configDiffView.ts console/src/utils/__tests__/configDiffView.spec.ts
```

---

## Task 3: diff 表分区渲染(真差异展开 + 噪声折叠)

**Files:**
- Modify: `console/src/views/AdhocRebuildView.vue`(模板 188-195 行的 diff 表 + script 引入 partitionDiffRows)
- Test: `console/src/__tests__/adhocDiffWiring.spec.ts`

**Interfaces:**
- Consumes: `partitionDiffRows`(Task 2)、现有 `cfgDiff` computed、`kindLabel`/`kindNote`。
- Produces: 分区渲染的 DOM——真差异区 `.cd-real`、折叠条 `.cd-benign-toggle`、噪声区 `.cd-benign`。

- [ ] **Step 1: 写失败测试(挂真组件)**

在 `adhocDiffWiring.spec.ts` 追加一条:构造含 2 真差异 + 若干噪声的 diff 数据,挂载组件推进到 diff 展示步,断言:
- `.cd-real tr` 数量 = 真差异数
- 噪声默认不在 DOM 可见区(`.cd-benign` 折叠态,或 `hidden`)
- 折叠条文案含"N 项已知等价默认值"

(参照该文件现有挂载 harness 写法;若无现成 harness,复用 `adhocDerivedMapping.spec.ts` 的 mountWizard 模式。)

- [ ] **Step 2: 运行确认失败**

Run: `cd console && npx vitest run src/__tests__/adhocDiffWiring.spec.ts`
Expected: FAIL(`.cd-real` 不存在或噪声未折叠)。

- [ ] **Step 3: 改模板与 script**

script 引入:`import { kindLabel, kindNote, parseExpectedMapping, shouldDiffMapping, partitionDiffRows } from '../utils/configDiffView';`(第 337 行改)。

新增 computed:
```typescript
const cfgParts = computed(() => partitionDiffRows(cfgDiff.value));
const benignOpen = ref(false);
```

模板把原 `<tr v-for="row in cfgDiff">`(188 行)替换为两段:真差异区遍历 `cfgParts.real`(class `cd-real`,始终展开),折叠条 `<tr class="cd-benign-toggle" @click="benignOpen = !benignOpen" v-if="cfgParts.benign.length">` 显示 `{{ cfgParts.benign.length }} 项已知等价默认值(点击展开)`,噪声区 `<template v-if="benignOpen"><tr v-for="row in cfgParts.benign" class="cd-benign">`。每行仍用 `kindLabel(row.kind)` / `kindNote(row)`。

(完整替换后的模板块见实现时按现有 187-200 行结构对齐,保持列结构不变。)

- [ ] **Step 4: 运行确认通过**

Run: `cd console && npx vitest run src/__tests__/adhocDiffWiring.spec.ts`
Expected: PASS。

- [ ] **Step 5: typecheck + 全量**

Run: `cd console && npx vue-tsc --noEmit -p tsconfig.json && npx vitest run`
Expected: tsc 0 错;测试 ≥ 808 passed(805 基线 + 新增),不减。

- [ ] **Step 6: 提交**

```bash
git commit -m "feat(console): 重建 diff 表分区渲染,折叠等价噪声突出真差异" -- console/src/views/AdhocRebuildView.vue console/src/__tests__/adhocDiffWiring.spec.ts
```

---

## Task 4: 向导 step 持久化(切页不弹回)

**Files:**
- Modify: `console/src/views/AdhocRebuildView.vue`(step ref 349 行、onMounted 863 行、applyRouteContext 805 行)
- Test: `console/src/__tests__/adhocDiffWiring.spec.ts`(或新建 `adhocStepPersist.spec.ts`)

**Interfaces:**
- Consumes: 现有 `useDraft(key, defVal)`(来自 `../composables/urlState`,key 自动加前缀 `es-console.draft.`,返回 `Ref<string>`,变更自动写 sessionStorage)。
- Produces: step 切页后复原到离开时步骤;带路由参数进入时仍正确重置。

- [ ] **Step 1: 写失败测试**

挂载组件→设 step=2→卸载→重新挂载,断言 step 仍为 2。用 sessionStorage 直接预置 `es-console.draft.adhoc.step = '2'` 再挂载,断言组件读到 step=2。

```typescript
it('切页返回复原到离开时的步骤', async () => {
  sessionStorage.setItem('es-console.draft.adhoc.step', '2');
  const { host } = await mountWizard();  // 复用现有 harness
  await new Promise(r => setTimeout(r, 30));
  // step=2 时「追平策略」卡片可见(v-if="step === 2")
  expect(host.querySelector('.card')).not.toBeNull();
  // 断言当前步是 2:step 条第 3 个(index 2)带 act 类
  const steps = host.querySelectorAll('.steps .step');
  expect(steps[2].className).toContain('act');
});
```

- [ ] **Step 2: 运行确认失败**

Run: `cd console && npx vitest run src/__tests__/adhocDiffWiring.spec.ts`
Expected: FAIL(step 被 onMounted 重置为 0,act 在 steps[0])。

- [ ] **Step 3: 改 step 为持久化 + onMounted 不无条件重置**

第 349 行 `const step = ref(0);` 改为数值型持久化(useDraft 返 string,需转换):
```typescript
import { useDraft } from '../composables/urlState';  // 若未引入
const stepDraft = useDraft('adhoc.step', '0');
const step = computed({
  get: () => Number(stepDraft.value) || 0,
  set: (v: number) => { stepDraft.value = String(v); },
});
```

`applyRouteContext`(805 行)仅在 `route.query.index` 存在时才跑(它已有 `if (!qIndex) return;` 早返回——保留)。onMounted(863 行)`applyRouteContext()` 会在带 index 时重置流程(doPrepare 后从 step 0 走),这是**显式带参进入**的正确行为;无 index 时 applyRouteContext 早返回,step 保持 sessionStorage 复原值。**无需额外改 onMounted**,只要 step 变持久化即可。

- [ ] **Step 4: 运行确认通过**

Run: `cd console && npx vitest run src/__tests__/adhocDiffWiring.spec.ts`
Expected: PASS。

- [ ] **Step 5: 验证带参进入仍重置**

补一条测试:预置 sessionStorage step=3,挂载时 route.query.index 有值 → applyRouteContext 跑 doPrepare → step 应回到流程起点(不被旧 sessionStorage 卡在 3)。确认这条通过(证明"显式带参进入"不被持久化干扰)。变异:把 step 改回 `ref(0)`(非持久化),确认"切页复原"转红;恢复。

- [ ] **Step 6: 提交**

```bash
git commit -m "fix(console): 向导 step 持久化 sessionStorage,切页不再弹回" -- console/src/views/AdhocRebuildView.vue console/src/__tests__/adhocDiffWiring.spec.ts
```

---

## Task 5: 完成态锁死 step 条 + 只读视图

**Files:**
- Modify: `console/src/views/AdhocRebuildView.vue`(step 条模板 10 行、终态判定)
- Test: `console/src/__tests__/adhocDiffWiring.spec.ts`

**Interfaces:**
- Consumes: 现有 `job` ref(含 `.status`,终态值 `SUCCEEDED`/`DONE`/`FAILED`/`ABORTED`,见 687 行 `job.value.status === 'SUCCEEDED'`)。
- Produces: `isTerminal` computed;终态时 step 条不可点、无操作按钮。

- [ ] **Step 1: 写失败测试**

构造 job.status='SUCCEEDED' 的组件态,断言:
- step 条点击前面步骤无效(step 不变)
- 页面无可操作按钮(除"新建/返回列表"类导航外,无"下一步"/"上一步"/"执行")

```typescript
it('终态任务:step 条锁死、无操作按钮', async () => {
  const { host, setJobStatus } = await mountWizard();  // harness 需支持注入 job 状态
  await setJobStatus('SUCCEEDED');
  const steps = host.querySelectorAll('.steps .step');
  steps[0].dispatchEvent(new Event('click'));  // 尝试回退
  await new Promise(r => setTimeout(r, 20));
  expect(steps[0].className).not.toContain('act');  // 回退无效
  // 无"上一步"/"下一步"按钮
  const btns = [...host.querySelectorAll('button')].map(b => b.textContent || '');
  expect(btns.some(t => /上一步|下一步/.test(t))).toBe(false);
});
```

- [ ] **Step 2: 运行确认失败**

Expected: FAIL(step 条仍可点、上一步按钮仍在)。

- [ ] **Step 3: 加终态判定 + 锁 step 条**

script 加:
```typescript
const TERMINAL = new Set(['SUCCEEDED', 'DONE', 'FAILED', 'ABORTED']);
const isTerminal = computed(() => !!job.value && TERMINAL.has(job.value.status));
```

step 条模板(10 行)`@click="i < step && (step = i)"` 改为 `@click="!isTerminal && i < step && (step = i)"`,并 class 加 `{ locked: isTerminal }`(locked 时 cursor:default + 无 hover)。

各步的"上一步"/"下一步"按钮加 `v-if="!isTerminal"`(执行监控步 step 4 本就是结果展示,终态时只留结果 + "返回列表/新建"导航)。

- [ ] **Step 4: 运行确认通过**

Expected: PASS。

- [ ] **Step 5: 验证进行中不误伤 + 变异**

补测试:job.status='RUNNING'(非终态)时回退仍可用、上一步按钮在。变异:把 `isTerminal` 改成恒 false,确认"终态锁死"转红;恢复。

- [ ] **Step 6: typecheck + 全量 + 提交**

```bash
cd console && npx vue-tsc --noEmit -p tsconfig.json && npx vitest run
git commit -m "fix(console): 完成态锁死 step 条,已完成任务切只读不可回退编辑" -- console/src/views/AdhocRebuildView.vue console/src/__tests__/adhocDiffWiring.spec.ts
```

---

## Task 6: playwright 真页面验证(降噪折叠 + 切页复原 + 终态只读)

**Files:**
- Create: `.e2e/r104-adhoc-fixes.js`(LF 换行)

**Interfaces:**
- Consumes: 前 5 个 Task 的成品。
- Produces: 真浏览器验证证据(截图 + 量化断言),不入库(png 被 gitignore)。

- [ ] **Step 1: 写验证脚本**

用真页面(quotehub 前端 5173 或 basic console 5174)+ 路由拦截 mock,照 `.e2e/r103-search-highlight.js` 的 assert 风格。验:①喂含 2 真差异 + N 噪声的 prepare 响应 → 真差异区恰好 2 行、噪声折叠;②前进到 step 2 → 切走 → 回来仍 step 2;③注入 SUCCEEDED 态 → step 条不可点、无上/下一步按钮。

- [ ] **Step 2: 起 dev server 跑脚本**

Run: `cd console && (npx vite --port 5174 &) ; sleep 12 ; node .e2e/r104-adhoc-fixes.js`
Expected: 全部 PASS。

- [ ] **Step 3: 变异验证脚本有判定力**

临时把 Task 3 的分区改回全平铺,重跑脚本,确认"真差异区恰好 2 行"转 FAIL;恢复。

- [ ] **Step 4: 提交脚本**

```bash
git add .e2e/r104-adhoc-fixes.js
git commit -m "test(e2e): 托管重建前端修复真页面验证(降噪/切页/终态)" -- .e2e/r104-adhoc-fixes.js
```

---

## 发布(A、B 组统一在最后一波做)

A 组完成后不单独发版;与 B 组一起在最终发布波次:改 starter 版本 → deploy nexus → 升 basic + quotehub 依赖 → 重打/重部署两端。见 B 组计划的发布章节。若 A 组需先独立上线,按 2.2.6 同样流程发 2.2.7(改 starter pom version → mvn deploy → 升两端依赖 → quotehub 走 release.py)。

## Self-Review

- **Spec 覆盖**:#1 降噪→Task1-3;#2 弹回→Task4;#3 终态→Task5;真页面验证→Task6。全覆盖。
- **占位扫描**:Task3 模板替换、Task6 脚本给了结构与参照文件而非完整逐行代码——因它们依赖现有 harness/脚本的既有形态,实现时按参照对齐;其余 code step 均为完整可粘贴代码。
- **类型一致**:`isBenignDefault`(Task1)→`partitionDiffRows`(Task2)→`cfgParts`(Task3)签名链一致;`isTerminal`/`TERMINAL`(Task5)自洽。
