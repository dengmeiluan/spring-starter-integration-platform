# ES Console 智能补全与迁移体验层实施计划（2026-08-09）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让 Kibana/elasticvue 迁移用户在查询、索引操作、DevTools 三域获得不降级体验：字段/值/端点/DSL 全链路智能补全。

**Architecture:** 共享字段地基 `useIndexFields`（mapping 拍平+窗口级缓存）向上供给四类补全消费方：
FieldPicker（渗透）、LuceneInput（三段补全）、EndpointPathInput（端点目录+索引插值）、
Monaco DSL provider（上下文 snippet）。一切数据源失败退化为纯手输（零降级，不打断输入流）。

**Tech Stack:** Vue3 SFC + TS + Pinia + vitest（手工 mount 范式）+ Monaco（stub 测试）。

**Spec:** `docs/superpowers/specs/2026-08-09-console-smart-assist-design.md`（D1-D8 决策以此为准）

---

## 通用约定（每 Task 适用，不再重复）

1. **TDD**：先写失败测试 → 跑确认 FAIL → 实现 → 跑确认 PASS → commit。纯函数先行，组件随后。
2. **vitest 范式**：手工 mount（createApp+h+createPinia+createMemoryHistory）；只 mock `../api` 出口
   （vi.fn 惰性包装防 TDZ）与 `askConfirm`；`settle(n)` 刷微任务；Monaco stub `.monaco-stub`。
   参照 `src/__tests__/devxThreeState.spec.ts` 头部范式。
3. **质量门**（每波段末必跑，全绿才进下波段；工作目录 `console/`）：
   ```
   npx vitest run                          # 全量
   npx vue-tsc --noEmit -p tsconfig.json   # 类型 0 错
   npm run build                           # 构建绿
   node scripts/audit-three-state.mjs      # 三态守护过
   ```
4. **commit**：每 Task 一个 commit，message `feat(console): smart-assist W<n> ...`；
   pathspec 精确到本 Task 文件。
5. **三态契约**：新弹层 loading 有提示、err 可重试不伪装空态、补全失败退化纯手输、
   不抢焦点不打断输入；间距用 `--sp-*` token；弹层 z-index 9000 对齐 FieldPicker。
6. **值建议出口已核实**：`api.searchRaw(index, body)` → POST `/cluster/search-raw?index=`，
   直接发 terms agg，无需新后端端点（spec D2 首选分支成立）。
7. **范围纪律（spec D8）**：不做 painless/SQL 补全；BrowserView/HealthReportView/AliasesView
   页内过滤框不动；UBQ 的 query 是 JsonArea（DSL JSON）非 lucene——UBQ 不在 W2 渗透范围。
8. **弹层容器边界（W1 Task 4 评审实证的 Critical 坑）**：FieldPicker/SettingsKeyInput/LuceneInput/
   EndpointPathInput 凡接入 NPopover/NModal/NDrawer 等 naive 容器，弹层必须就地渲染
   （FieldPicker `:to="false"` 模式；Task 7 抽 usePopupList 时该能力一并入骨架）+ 补容器内交互用例。
   根因：naive clickoutside 走 document capture 相，Teleport 到 body 的弹层必被误判外部点击。
   （W6 补注：NModal preset=card 带 mask 时不绑 clickoutside、无误判面，且不支持 :to="false"——NModal 不转发 disabled，传 false 致 Invalid Teleport target 不渲染；NModal 默认 Teleport body 即正确形态。naive-ui 2.43.2 实证。）

---

## W1 字段地基 + 渗透 + 索引设置键目录

### Task 1: `useIndexFields` composable + 单测

**Files:**
- Create: `console/src/composables/useIndexFields.ts`
- Test: `console/src/__tests__/useIndexFields.spec.ts`

- [ ] **Step 1: 写失败测试**

```ts
import { describe, it, expect, beforeEach, vi } from 'vitest';
import { createApp, defineComponent, h, nextTick } from 'vue';
import { createPinia } from 'pinia';

const mappingDetailFn = vi.fn();
vi.mock('../api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api')>();
  return { ...actual, api: { ...actual.api,
    mappingDetail: (...a: any[]) => mappingDetailFn(...a),
    clusterIndices: () => Promise.resolve([]), overview: () => Promise.resolve({}),
    clusterHealth: () => Promise.resolve({}),
    setup: { ...actual.api.setup, status: () => Promise.resolve({ bound: true, mode: 'x', endpoint: null, appName: 't', hostVisible: true }) },
  } };
});
import { useIndexFields, __clearFieldCache } from '../composables/useIndexFields';

const MAPPING = { raw: { properties: {
  status: { type: 'keyword' },
  message: { type: 'text', fields: { keyword: { type: 'keyword' } } },
  user: { properties: { name: { type: 'text' }, age: { type: 'integer' } } },
} } };

function withSetup(fn: () => ReturnType<typeof useIndexFields>) {
  /* 在组件 setup 上下文里跑 composable（pinia 激活） */
  let out!: ReturnType<typeof useIndexFields>;
  const Comp = defineComponent({ setup() { out = fn(); return () => h('div'); } });
  const app = createApp(Comp);
  app.use(createPinia());
  const host = document.createElement('div');
  document.body.appendChild(host);
  app.mount(host);
  return { out, app };
}

beforeEach(() => { document.body.innerHTML = ''; __clearFieldCache();
  mappingDetailFn.mockReset().mockResolvedValue(MAPPING); });

describe('useIndexFields', () => {
  it('拍平 mapping：嵌套 properties + multi-fields，按 path 排序', async () => {
    const { out, app } = withSetup(() => useIndexFields(() => 'logs-2026.08'));
    await out.ensure();
    const paths = out.fields.value.map(f => f.path);
    expect(paths).toEqual(['message', 'message.keyword', 'status', 'user', 'user.age', 'user.name']);
    expect(out.fields.value.find(f => f.path === 'user')!.type).toBe('object');
    app.unmount();
  });
  it('同 key 二次 ensure 命中缓存零请求；index 变化换 key 重拉', async () => {
    const idx = { v: 'a-idx' };
    const { out, app } = withSetup(() => useIndexFields(() => idx.v));
    await out.ensure(); await out.ensure();
    expect(mappingDetailFn).toHaveBeenCalledTimes(1);
    idx.v = 'b-idx'; await out.ensure();
    expect(mappingDetailFn).toHaveBeenCalledTimes(2);
    app.unmount();
  });
  it('拉取失败：loadErr 置位、fields 空、reload 可恢复（零降级）', async () => {
    mappingDetailFn.mockRejectedValueOnce(new Error('boom'));
    const { out, app } = withSetup(() => useIndexFields(() => 'x'));
    await out.ensure();
    expect(out.loadErr.value).toContain('boom');
    expect(out.fields.value).toEqual([]);
    await out.reload();
    expect(out.loadErr.value).toBe('');
    expect(out.fields.value.length).toBeGreaterThan(0);
    app.unmount();
  });
});
```

- [ ] **Step 2: 跑确认 FAIL** — Run: `npx vitest run src/__tests__/useIndexFields.spec.ts` Expected: FAIL（模块不存在）

- [ ] **Step 3: 实现**

```ts
/* W1 地基：字段元数据中心——mapping 拉取/拍平/缓存，供 FieldPicker/LuceneInput/Monaco 补全统一消费。
   模块级缓存 key=集群目标|索引（等价 FieldPicker 原窗口级语义）；失败零降级：loadErr 置位、调用方退化手输。 */
import { ref, watch, type Ref } from 'vue';
import { api } from '../api';
import { useAppStore } from '../stores/app';

export type FieldItem = { path: string; type: string };

const cache = new Map<string, FieldItem[]>();
/** 测试专用：清空缓存 */
export function __clearFieldCache() { cache.clear(); }

function walk(props: any, prefix: string, out: FieldItem[]) {
  if (!props) return;
  Object.entries(props).forEach(([name, def]: [string, any]) => {
    const path = prefix ? prefix + '.' + name : name;
    if (def?.type) out.push({ path, type: def.type });
    else if (def?.properties) out.push({ path, type: 'object' });
    if (def?.fields) Object.entries(def.fields).forEach(([sub, sd]: [string, any]) => {
      out.push({ path: path + '.' + sub, type: sd?.type || '?' });
    });
    if (def?.properties) walk(def.properties, path, out);
  });
}

export function useIndexFields(index: () => string) {
  const store = useAppStore();
  const fields: Ref<FieldItem[]> = ref([]);
  const loading = ref(false);
  const loadErr = ref('');

  async function ensure() {
    const idx = (index() || '').trim();
    if (!idx) { fields.value = []; return; }
    const key = (store.target || '@host') + '|' + idx;
    const hit = cache.get(key);
    if (hit) { fields.value = hit; loadErr.value = ''; return; }
    loading.value = true; loadErr.value = '';
    try {
      const r: any = await api.mappingDetail(idx);
      const out: FieldItem[] = [];
      walk(r?.raw?.properties, '', out);
      out.sort((a, b) => a.path.localeCompare(b.path));
      cache.set(key, out);
      fields.value = out;
    } catch (e: any) {
      loadErr.value = e?.message || String(e);
      fields.value = [];
    } finally { loading.value = false; }
  }
  async function reload() {
    const idx = (index() || '').trim();
    cache.delete((store.target || '@host') + '|' + idx);
    await ensure();
  }
  /* 切集群目标：本实例字段清单清空（缓存 key 已含 target，无需清缓存） */
  watch(() => store.target, () => { fields.value = []; loadErr.value = ''; });

  return { fields, loading, loadErr, ensure, reload };
}
```

- [ ] **Step 4: 跑确认 PASS** — Run: `npx vitest run src/__tests__/useIndexFields.spec.ts` Expected: 3 passed

- [ ] **Step 5: Commit**
```bash
git add console/src/composables/useIndexFields.ts console/src/__tests__/useIndexFields.spec.ts
git commit -m "feat(console): smart-assist W1 - useIndexFields shared field-metadata composable"
```

### Task 2: FieldPicker 重构为 useIndexFields 消费方

**Files:**
- Modify: `console/src/components/FieldPicker.vue`（删内联 walk/cache/ensureFields，改 composable）
- Test: `console/src/__tests__/fieldPicker.spec.ts`（新建行为测试）

- [ ] **Step 1: 写行为测试**（覆盖：focus 拉字段弹层、输入过滤+高亮、keyboard Enter 选择回填、失败出 err 提示可重试、multi 模式只补最后一段、索引变化重拉）——mock `../api` 的 mappingDetail；范式照通用约定 2。断言选择器沿用组件现有 class（`.fxp-pop/.fxp-item/.fxp-hint`）。
- [ ] **Step 2: 跑确认 FAIL**（fieldPicker.spec 还不存在行为锁定；若组件现状即过，则作为重构保护网保留——记录实际结果）
- [ ] **Step 3: 重构 FieldPicker**：删除 `walk`/`fieldStore`/`ensureFields` 内联实现（L98-135 区域），改为：
```ts
const { fields, loading, loadErr, ensure, reload } = useIndexFields(() => props.index);
/* openPanel 里 ensure()；err 提示行的「重试」按钮 @click="reload" */
```
模板 err 提示行追加重试按钮（`<button class="btn ghost sm" @click="reload">重试</button>`），保持现有文案其余不变。`watch(() => props.index)` 保留（open 时 ensure）。注意 fields 类型从 `FieldItem[]` 来，删本地 `FieldItem` 定义改 import。
- [ ] **Step 4: 跑测试**（fieldPicker.spec PASS）+ 四个老消费视图相关 spec 回归：`npx vitest run`（全量绿）
- [ ] **Step 5: Commit** — `git add console/src/components/FieldPicker.vue console/src/__tests__/fieldPicker.spec.ts`；message `refactor(console): smart-assist W1 - FieldPicker consumes useIndexFields + err retry`

### Task 3: 索引设置键目录 + SettingsKeyInput（索引操作域）

**Files:**
- Create: `console/src/utils/indexSettingsCatalog.ts`
- Create: `console/src/components/SettingsKeyInput.vue`
- Modify: `console/src/views/IndexSettingsView.vue`（L122 `r.key` 裸 input 替换）
- Test: `console/src/__tests__/settingsCatalog.spec.ts`

- [ ] **Step 1: 目录与过滤纯函数测试**：`filterSettings(kw)` 按键/中文说明模糊过滤、按前缀排序；`SETTINGS_CATALOG` 每条含 `key/desc/example/dynamic` 四字段。
- [ ] **Step 2: FAIL 确认**
- [ ] **Step 3: 实现目录**——收录常用键（每条约如下形态，≥25 条）：
```ts
export type SettingEntry = { key: string; desc: string; example: string; dynamic: boolean };
export const SETTINGS_CATALOG: SettingEntry[] = [
  { key: 'refresh_interval', desc: '刷新间隔', example: '1s / 30s / -1（禁用）', dynamic: true },
  { key: 'number_of_replicas', desc: '副本数', example: '0 / 1 / 2', dynamic: true },
  { key: 'max_result_window', desc: '深分页窗口上限', example: '10000', dynamic: true },
  { key: 'blocks.read_only', desc: '整索引只读', example: 'true / false', dynamic: true },
  { key: 'blocks.write', desc: '禁写', example: 'true / false', dynamic: true },
  { key: 'blocks.read', desc: '禁读', example: 'true / false', dynamic: true },
  { key: 'blocks.metadata', desc: '禁读元数据', example: 'true / false', dynamic: true },
  { key: 'routing.allocation.total_shards_per_node', desc: '单节点分片上限', example: '100', dynamic: true },
  { key: 'highlight.max_analyzed_offset', desc: '高亮分析长度上限', example: '1000000', dynamic: true },
  { key: 'codec', desc: '存储压缩算法', example: 'default / best_compression', dynamic: false },
  { key: 'number_of_shards', desc: '主分片数（静态，建索引后不可改）', example: '1 / 3', dynamic: false },
  { key: 'analysis.analyzer.*', desc: '自定义分析器', example: '{"type":"custom","tokenizer":"standard"}', dynamic: false },
  /* …补齐至 ≥25 条：translog.* / merge.policy.* / indexing.slowlog.* / search.slowlog.* / mapping.* / gc_deletes / soft_deletes retention 等，均按 ES 7.10 文档口径 … */
];
export function filterSettings(kw: string): SettingEntry[] {
  const k = (kw || '').toLowerCase();
  return SETTINGS_CATALOG
    .filter(s => !k || s.key.toLowerCase().includes(k) || s.desc.includes(kw || ''))
    .sort((a, b) => {
      const ra = a.key.toLowerCase().startsWith(k) ? 0 : 1, rb = b.key.toLowerCase().startsWith(k) ? 0 : 1;
      return ra - rb || a.key.localeCompare(b.key);
    })
    .slice(0, 30);
}
```
- [ ] **Step 4: SettingsKeyInput.vue**——复刻 FieldPicker 弹层模式（input+绝对定位弹层+键盘 ↑↓/Enter/Esc+点击外部关闭），item 行显示 `key`（mono）+ `desc` + `dynamic` 徽标（dynamic=绿「热更」/static=灰「静态」），底部 hint 行显示选中项 example；v-model 单值。
- [ ] **Step 5: IndexSettingsView 接入**：L122 `<input v-model="r.key" class="is-input mono" placeholder="setting 键…" />` → `<SettingsKeyInput v-model="r.key" class="is-input" />`（import + 注册）；样式类保持 `is-input` 外壳对齐。
- [ ] **Step 6: 测试全过 + 全量回归**（vitest 全绿）
- [ ] **Step 7: Commit** — message `feat(console): smart-assist W1 - index settings key catalog + SettingsKeyInput`

### Task 4: FieldPicker 渗透排查与接入

**Files:** 由排查定（预期 ≤6 视图）

- [ ] **Step 1: 排查**——在 `console/src/views` 跑：
  `Select-String -Path *.vue -Pattern '<input[^>]*(field|字段|sort|_source)'` 与 `placeholder="[^"]*(ts / @timestamp|字段)"`，
  逐个判定是否「字段名语义输入」。已知排除：UBQ（无字段位）、ReindexAdvanced script（painless）、
  SearchTemplates 参数值（非字段名）、页内过滤框（D8）。候选预期：BoostTuner/LuceneQuery/QueryXray/AnalyzerLab
  已接的之外的遗漏点 + BrowserView 字段位（若存在）。
- [ ] **Step 2: 接入**——每个命中点 `<input>` → `<FieldPicker v-model="x" :index="index" />`（多字段位用 `multi`），
  沿用 FieldPicker 现有 props；视图内 index 来源沿用各视图既有 ref。
- [ ] **Step 3: 行为测试**——在 fieldPicker.spec 或视图 spec 补「渗透点选择字段回填 v-model」用例（每接入点 1 条）。
- [ ] **Step 4: 全量回归 + 质量门**（vitest/vue-tsc/build/audit-three-state 全绿）
- [ ] **Step 5: Commit** — message `feat(console): smart-assist W1 - FieldPicker penetration sweep`

---

## W2 LuceneInput 三段补全（查询域核心）

### Task 5: `luceneContext` tokenizer + 单测

**Files:**
- Create: `console/src/utils/luceneContext.ts`
- Test: `console/src/__tests__/luceneContext.spec.ts`

- [ ] **Step 1: 写失败测试**（判定表驱动，全边界）：
```ts
import { describe, it, expect } from 'vitest';
import { luceneSegment } from '../utils/luceneContext';

const C = (text: string) => luceneSegment(text, text.length); // 光标在尾

describe('luceneSegment', () => {
  it.each([
    ['', { kind: 'field', prefix: '' }],
    ['sta', { kind: 'field', prefix: 'sta' }],
    ['status:ac', { kind: 'value', field: 'status', prefix: 'ac' }],
    ['user.name:张', { kind: 'value', field: 'user.name', prefix: '张' }],
    ['status:ok AND ', { kind: 'field', prefix: '' }],
    ['status:ok AND mes', { kind: 'field', prefix: 'mes' }],
    ['message:"hello wo', { kind: 'phrase', field: 'message', prefix: 'hello wo' }],
    ['message:"closed" AND sta', { kind: 'field', prefix: 'sta' }],
    ['(status:ok OR ', { kind: 'field', prefix: '' }],
    ['age:[10 TO ', { kind: 'value', field: 'age', prefix: '' }],
    ['NOT sta', { kind: 'field', prefix: 'sta' }],
    ['_exists_:us', { kind: 'value', field: '_exists_', prefix: 'us' }],
    ['status:"esc\\"aped', { kind: 'phrase', field: 'status', prefix: 'esc\\"aped' }],
    ['status:ok', { kind: 'value', field: 'status', prefix: 'ok' }],
  ])('%j', (text, want) => expect(C(text)).toMatchObject(want));
});
```
- [ ] **Step 2: FAIL 确认** — Run: `npx vitest run src/__tests__/luceneContext.spec.ts`
- [ ] **Step 3: 实现**——单遍从尾向前扫描算法：
```ts
/* Lucene 光标段判定：只看光标左侧文本，从尾向前扫描。
   覆盖 field:/AND/OR/NOT/括号/引号短语/范围；长尾语法（模糊~/正则/boost^）一律兜底为 field/value 段（零降级）。 */
export type LuceneSeg =
  | { kind: 'field'; prefix: string }
  | { kind: 'value'; field: string; prefix: string }
  | { kind: 'op'; prefix: string }
  | { kind: 'phrase'; field: string | null; prefix: string };

const OPS = ['AND', 'OR', 'NOT'];

export function luceneSegment(text: string, cursor: number): LuceneSeg {
  const left = text.slice(0, Math.max(0, Math.min(cursor, text.length)));
  /* 1. 短语判定：左侧未转义引号数为奇 → 在短语内；向前找短语起点定位其字段 */
  let quote = false; let i = left.length - 1;
  let qCount = 0;
  for (let j = 0; j < left.length; j++) {
    if (left[j] === '"' && left[j - 1] !== '\\') qCount++;
  }
  if (qCount % 2 === 1) {
    /* 找最后一个未转义引号，前缀=引号后内容；字段=引号前最近的 field: */
    let q = -1;
    for (let j = left.length - 1; j >= 0; j--) { if (left[j] === '"' && left[j - 1] !== '\\') { q = j; break; } }
    const beforeQ = left.slice(0, q);
    const m = beforeQ.match(/([\w.*]+)\s*:\s*$/) || beforeQ.match(/([\w.*]+)\s*:\s*[^"]*$/);
    return { kind: 'phrase', field: m ? m[1] : null, prefix: left.slice(q + 1) };
  }
  /* 2. 向前扫描到最近的「结构边界」（空白/括号，跳过范围 [..] 内空白） */
  let bracket = 0; let start = left.length;
  for (i = left.length - 1; i >= 0; i--) {
    const ch = left[i];
    if (ch === ']') bracket++;
    else if (ch === '[') bracket--;
    else if (bracket === 0 && (ch === ' ' || ch === '(' || ch === ')')) break;
  }
  const token = left.slice(i + 1);
  start = i + 1;
  /* 3. token 内含未闭合冒号 → value 段 */
  const colon = token.search(/:/);
  if (colon >= 0) {
    const field = token.slice(0, colon);
    return { kind: 'value', field, prefix: token.slice(colon + 1) };
  }
  /* 4. 前一个词是 field:（冒号结尾紧贴空格）→ value 段空前缀 */
  const before = left.slice(0, start).replace(/[()]+$/, '');
  const fm = before.match(/([\w.*]+):\s*$/);
  if (fm && /[\s(]$/.test(left.slice(0, start)) && start > 0 && left[start - 1] !== ':') {
    /* 光标前是空白且之前词尾是 field: → value 段（处理 'age:[10 TO ' 这类已由 bracket 覆盖；此处覆盖 'status: ' 空格场景） */
    if (token === '' || !token.includes(':')) return { kind: 'value', field: fm[1], prefix: token };
  }
  /* 5. 操作符词判定（整词） */
  if (OPS.includes(token)) return { kind: 'op', prefix: token };
  /* 6. 默认字段段 */
  return { kind: 'field', prefix: token };
}
```
（实现者按测试表逐条调通；以上为参考算法骨架，允许等价改写，测试表是硬契约。）
- [ ] **Step 4: PASS 确认**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W2 - lucene cursor segment tokenizer`

### Task 6: `useTermsSuggest` 值建议 + 单测

**Files:**
- Create: `console/src/composables/useTermsSuggest.ts`
- Test: `console/src/__tests__/useTermsSuggest.spec.ts`

- [ ] **Step 1: 失败测试**——mock `../api` 的 `searchRaw`；断言：
  ① 调 `searchRaw(index, body)`，body JSON 含 `aggs.suggest.terms.field=<field>`、`size:0`、`include: prefix.*`；
  ② 300ms 防抖（fake timers：连续 3 次调用只发 1 次请求）；
  ③ 序号守卫：先发请求 A 未回 → 再发 B → A 后回被丢弃（结果=B）；
  ④ 失败静默（suggestions 置空、不 throw）；
  ⑤ 同 field+prefix 5 分钟内命中缓存零请求。
- [ ] **Step 2: FAIL**
- [ ] **Step 3: 实现**
```ts
/* W2 值建议：keyword 字段 terms agg top 20（searchRaw 出口，D2 首选分支成立）。
   300ms 防抖 + 序号守卫（in-flight 切换丢弃旧响应）+ TTL 5min 缓存；失败静默（不打断输入流）。 */
import { ref } from 'vue';
import { api } from '../api';
import { useAppStore } from '../stores/app';

type CacheEntry = { at: number; values: string[] };
const cache = new Map<string, CacheEntry>();
const TTL = 5 * 60 * 1000;
export function __clearSuggestCache() { cache.clear(); }

export function useTermsSuggest(index: () => string) {
  const store = useAppStore();
  const suggestions = ref<string[]>([]);
  const suggesting = ref(false);
  let timer: ReturnType<typeof setTimeout> | null = null;
  let seq = 0;

  function suggest(field: string, prefix: string, delay = 300) {
    if (timer) clearTimeout(timer);
    const mySeq = ++seq;
    timer = setTimeout(async () => {
      const idx = (index() || '').trim();
      if (!idx || !field) { suggestions.value = []; return; }
      const key = [store.target || '@host', idx, field, prefix].join('|');
      const hit = cache.get(key);
      if (hit && Date.now() - hit.at < TTL) { suggestions.value = hit.values; return; }
      suggesting.value = true;
      try {
        const body = JSON.stringify({
          size: 0,
          aggs: { suggest: { terms: { field, size: 20, include: (prefix || '') + '.*' } } },
        });
        const r: any = await api.searchRaw(idx, body);
        if (mySeq !== seq) return; /* 序号守卫：已有更新请求 */
        const buckets = r?.aggregations?.suggest?.buckets ?? r?.raw?.aggregations?.suggest?.buckets ?? [];
        const values = buckets.map((b: any) => String(b.key)).slice(0, 20);
        cache.set(key, { at: Date.now(), values });
        suggestions.value = values;
      } catch { if (mySeq === seq) suggestions.value = []; /* 静默降级 */ }
      finally { if (mySeq === seq) suggesting.value = false; }
    }, delay);
  }
  return { suggestions, suggesting, suggest };
}
```
（buckets 取径 `aggregations` 优先、`raw.aggregations` 兜底——search-raw 透传形态以后端实际返回为准，测试 mock 用 `aggregations` 顶层形态。）
- [ ] **Step 4: PASS**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W2 - useTermsSuggest keyword value suggestions`

### Task 7: `LuceneInput.vue` 组件 + 行为测试

**Files:**
- Create: `console/src/components/LuceneInput.vue`
- Test: `console/src/__tests__/luceneInput.spec.ts`

- [ ] **Step 1: 行为测试**（mock mappingDetail/searchRaw；Monaco 不涉及）：
  ① 输入 `sta` → 弹层出 `status` 字段项（类型徽标 keyword）；② Enter/点击回填 `status`；
  ③ 输入 `status:` → 值段弹 terms 建议（mock buckets）；④ date 类型字段值段出格式提示
  `now-1d/d`；⑤ mapping 失败 → 弹层 err 提示+「重试」，可继续手输（零降级）；
  ⑥ Esc 关层不丢文本；⑦ 弹层不抢焦点（输入流不断）。
- [ ] **Step 2: FAIL**
- [ ] **Step 3: 先抽 `usePopupList` composable，再基于它实现组件**（执行期修订 R1：第三份同构弹层
  落地即抽取点，避免骨架复制制度化到第四份）——
  ① 抽 `console/src/composables/usePopupList.ts`：open/cursor/popStyle/place() 定位/onKey 骨架
  （含 IME isComposing 守卫/Esc/↑↓/Enter 三段语义委托）/onDocDown 生命周期/scrollToCur/listId/
  to 挂载点（teleport|inplace 双模式——通用约定 8 容器边界的载体），
  接口以 FieldPicker+SettingsKeyInput 两份现状的分歧面为准（headless 逻辑层，不抽模板外壳——
  各组件 hint 态与行渲染分歧大，模板 ~18 行重复是可接受代价）；
  ② 同任务回迁 FieldPicker 与 SettingsKeyInput（fieldPicker.spec + settingsCatalog.spec 即回归
  保护网，必须零改动全绿）；
  ③ LuceneInput 直接基于 usePopupList：`<input class="li-inp mono">` + Teleport 弹层（弹层交互由
  composable 供给），input 事件取 `selectionStart` 调 `luceneSegment` 判段：
  - field 段 → `useIndexFields` 过滤（复用 FieldPicker items 排序：精确>前缀>包含，cap 30），
    item=字段名+类型徽标（`.fxp-type[data-t]` 色系复用）；
  - value 段 → 字段类型=keyword → `useTermsSuggest`；date/numeric → 静态格式提示项
    （date: `now-1h/h`、`now-1d/d`、`>=2026-08-01`；numeric: `>100`、`[10 TO 20]`）；
  - phrase 段 → 不出层（短语自由文本）；
  - op 段 → 提示 `AND/OR/NOT` 整词。
  选择回填=替换当前段前缀（字段段替换 prefix；值段替换 prefix），补全后光标置段尾。
  err 行「字段清单加载失败：原因（仍可手输）[重试]」对齐 FieldPicker 形态。
- [ ] **Step 4: PASS + 全量回归**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W2 - LuceneInput three-segment completion`

### Task 8: LuceneInput 渗透

**Files:**
- Modify: `console/src/views/LuceneQueryView.vue`（主查询框）
- Modify: `console/src/views/IndexHubView.vue`（搜索框 `kwInput`）
- Modify: `console/src/views/SearchSandboxView.vue`（条件框）

> 执行期批注（R3）：渗透面以核实结论为准——IndexHubView `kwInput`/BrowserView `kw` 为本地子串过滤（通用约定 7 排除）、SearchSandboxView 无 query_string 形态（属 W4 DSL 域）；实际渗透 = LuceneQueryView 主查询框 + IndexHubView 文档 Tab `docsQ`（query_string lenient 出口）。LuceneQueryView 由 3 行 textarea 单行化，裸 Enter 执行为纯增量（Ctrl/Cmd+Enter 仍可用）。

- [ ] **Step 1: 核实渗透点**——LuceneQueryView 主 lucene 输入（非 sortField，已 FieldPicker）、
  IndexHubView `kwInput`（确认其后端走 luceneSearch）、SearchSandboxView 条件输入形态；
  BrowserView `kw` 若走 luceneSearch 一并接入（先看其提交出口）。每个渗透点确认：v-model 变量名、
  index 来源 ref、原有 @keydown.enter 执行语义必须保留（LuceneInput 透发 enter 事件）。
- [ ] **Step 2: 逐点替换** `<input>` → `<LuceneInput v-model="x" :index="index" @enter="原执行" />`，
  保留原 class 外壳宽度；LuceneInput 需 `defineEmits` 含 `enter`。
- [ ] **Step 3: 渗透用例**——每视图 1 条「输入字段前缀出补全、选择回填、enter 仍触发原查询」。
- [ ] **Step 4: 全量质量门**（vitest/vue-tsc/build/audit-three-state 全绿）
- [ ] **Step 5: Commit** — `feat(console): smart-assist W2 - LuceneInput penetration (lucene-query/index-hub/sandbox)`

---

## W3 DevTools/REST 端点智能（DevTools 域核心）

### Task 9: `esEndpoints` 静态目录 + 过滤/插值纯函数

**Files:**
- Create: `console/src/utils/esEndpoints.ts`
- Test: `console/src/__tests__/esEndpoints.spec.ts`

- [ ] **Step 1: 失败测试**：
```ts
import { describe, it, expect } from 'vitest';
import { ES_ENDPOINTS, filterEndpoints, tplHasIndexSlot, fillIndexSlot } from '../utils/esEndpoints';

describe('esEndpoints', () => {
  it('目录完整性：每条含 methods/path/doc；≥30 条；覆盖 _search/_mapping/_settings/_cat/_cluster/_reindex', () => {
    expect(ES_ENDPOINTS.length).toBeGreaterThanOrEqual(30);
    for (const e of ES_ENDPOINTS) {
      expect(e.methods.length).toBeGreaterThan(0);
      expect(e.path.startsWith('/')).toBe(true);
      expect(e.doc.length).toBeGreaterThan(0);
    }
    for (const probe of ['_search', '_mapping', '_settings', '/_cat/', '/_cluster/', '_reindex']) {
      expect(ES_ENDPOINTS.some(e => e.path.includes(probe)), probe).toBe(true);
    }
  });
  it('filterEndpoints 按路径前缀/子串过滤，_search 关键词命中 /{index}/_search', () => {
    const hits = filterEndpoints('_sea');
    expect(hits.some(e => e.path === '/{index}/_search')).toBe(true);
    expect(filterEndpoints('/').length).toBe(ES_ENDPOINTS.length);
  });
  it('tplHasIndexSlot / fillIndexSlot', () => {
    expect(tplHasIndexSlot('/{index}/_search')).toBe(true);
    expect(tplHasIndexSlot('/_cluster/health')).toBe(false);
    expect(fillIndexSlot('/{index}/_search', 'logs-2026.08')).toBe('/logs-2026.08/_search');
  });
  it('_search 端点带 body snippet（含 query 骨架）', () => {
    const ep = ES_ENDPOINTS.find(e => e.path === '/{index}/_search')!;
    expect(ep.body).toContain('"query"');
  });
});
```
- [ ] **Step 2: FAIL** — Run: `npx vitest run src/__tests__/esEndpoints.spec.ts`
- [ ] **Step 3: 实现**
```ts
/* W3：ES 7.10 常用端点静态目录（D3：静态维护前端，随版本升级审查）。
   {index} 为索引槽位——由动态清单插值；body 为该端点骨架 snippet。 */
export type EsEndpoint = { methods: string[]; path: string; doc: string; body?: string };

export const ES_ENDPOINTS: EsEndpoint[] = [
  { methods: ['GET', 'POST'], path: '/{index}/_search', doc: '搜索文档',
    body: '{\n  "query": {\n    "match_all": {}\n  }\n}' },
  { methods: ['GET', 'POST'], path: '/_search', doc: '全集群搜索',
    body: '{\n  "query": {\n    "match_all": {}\n  }\n}' },
  { methods: ['GET'], path: '/{index}/_mapping', doc: '查看 mapping' },
  { methods: ['PUT'], path: '/{index}/_mapping', doc: '更新 mapping（加字段）',
    body: '{\n  "properties": {\n    "field": { "type": "keyword" }\n  }\n}' },
  { methods: ['GET'], path: '/{index}/_settings', doc: '查看索引设置' },
  { methods: ['PUT'], path: '/{index}/_settings', doc: '热更索引设置',
    body: '{\n  "index": {\n    "refresh_interval": "1s"\n  }\n}' },
  { methods: ['PUT'], path: '/{index}', doc: '创建索引',
    body: '{\n  "settings": { "number_of_shards": 1, "number_of_replicas": 1 },\n  "mappings": { "properties": {} }\n}' },
  { methods: ['DELETE'], path: '/{index}', doc: '删除索引（危险）' },
  { methods: ['POST'], path: '/{index}/_doc', doc: '写入文档（自增 ID）', body: '{\n  "field": "value"\n}' },
  { methods: ['PUT'], path: '/{index}/_doc/{id}', doc: '写入/覆盖文档（指定 ID）', body: '{\n  "field": "value"\n}' },
  { methods: ['GET'], path: '/{index}/_doc/{id}', doc: '按 ID 取文档' },
  { methods: ['DELETE'], path: '/{index}/_doc/{id}', doc: '按 ID 删文档' },
  { methods: ['POST'], path: '/{index}/_update/{id}', doc: '局部更新文档', body: '{\n  "doc": { "field": "value" }\n}' },
  { methods: ['POST'], path: '/{index}/_bulk', doc: '批量写入', body: '{ "index": {} }\n{ "field": "value" }\n' },
  { methods: ['POST'], path: '/{index}/_update_by_query', doc: '按查询更新', body: '{\n  "query": { "match_all": {} }\n}' },
  { methods: ['POST'], path: '/{index}/_delete_by_query', doc: '按查询删除（危险）', body: '{\n  "query": { "match_all": {} }\n}' },
  { methods: ['POST'], path: '/_reindex', doc: '跨索引重建', body: '{\n  "source": { "index": "src" },\n  "dest": { "index": "dst" }\n}' },
  { methods: ['GET', 'POST'], path: '/{index}/_count', doc: '计数', body: '{\n  "query": { "match_all": {} }\n}' },
  { methods: ['GET'], path: '/{index}/_aliases', doc: '查看别名' },
  { methods: ['POST'], path: '/_aliases', doc: '别名原子操作', body: '{\n  "actions": [\n    { "add": { "index": "my-v1", "alias": "my" } }\n  ]\n}' },
  { methods: ['POST'], path: '/{index}/_refresh', doc: '手动刷新' },
  { methods: ['POST'], path: '/{index}/_forcemerge', doc: '强制合并' },
  { methods: ['POST'], path: '/{index}/_close', doc: '关闭索引' },
  { methods: ['POST'], path: '/{index}/_open', doc: '打开索引' },
  { methods: ['GET'], path: '/_cat/indices', doc: '索引清单' },
  { methods: ['GET'], path: '/_cat/aliases', doc: '别名清单' },
  { methods: ['GET'], path: '/_cat/nodes', doc: '节点清单' },
  { methods: ['GET'], path: '/_cat/shards', doc: '分片清单' },
  { methods: ['GET'], path: '/_cat/health', doc: '集群健康（cat）' },
  { methods: ['GET'], path: '/_cluster/health', doc: '集群健康' },
  { methods: ['GET'], path: '/_cluster/stats', doc: '集群统计' },
  { methods: ['GET'], path: '/_cluster/settings', doc: '集群设置' },
  { methods: ['GET'], path: '/_nodes/stats', doc: '节点统计' },
  { methods: ['GET'], path: '/_tasks', doc: '任务清单' },
  { methods: ['GET', 'POST'], path: '/{index}/_search/template', doc: '搜索模板执行' },
  { methods: ['GET', 'POST'], path: '/{index}/_validate/query', doc: '查询校验', body: '{\n  "query": { "match_all": {} }\n}' },
  { methods: ['GET', 'POST'], path: '/{index}/_explain/{id}', doc: '打分明细', body: '{\n  "query": { "match_all": {} }\n}' },
];

export function filterEndpoints(kw: string): EsEndpoint[] {
  const k = (kw || '').replace(/^\//, '').toLowerCase();
  if (!k) return ES_ENDPOINTS;
  const rank = (p: string) => {
    const bare = p.replace(/^\//, '').toLowerCase().replace('{index}/', '');
    return bare.startsWith(k) ? 0 : bare.includes(k) ? 1 : 2;
  };
  return ES_ENDPOINTS
    .map(e => ({ e, r: rank(e.path) }))
    .filter(x => x.r < 2 || x.e.doc.includes(kw || ''))
    .sort((a, b) => a.r - b.r || a.e.path.localeCompare(b.e.path))
    .map(x => x.e).slice(0, 30);
}
export function tplHasIndexSlot(tpl: string): boolean { return tpl.includes('{index}'); }
export function fillIndexSlot(tpl: string, index: string): string { return tpl.replace('{index}', index); }
```
- [ ] **Step 4: PASS**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W3 - es endpoints static catalog`

### Task 10: `EndpointPathInput.vue` + 行为测试

**Files:**
- Create: `console/src/components/devtools/EndpointPathInput.vue`
- Test: `console/src/__tests__/endpointPathInput.spec.ts`

- [ ] **Step 1: 行为测试**（pinia 注入 `indices=[{index:'logs-2026.08'},{index:'bond_index'}]`）：
  ① 输入 `/` → 弹端点目录；② 输入 `_sea` → 命中 `/{index}/_search`；
  ③ 选中含槽位端点 → 槽位弹索引清单（logs-2026.08/bond_index）；
  ④ 选索引 → 回填 `/logs-2026.08/_search`；⑤ 无槽位端点直接回填；
  ⑥ Esc 关层不丢文本；⑦ Enter 选中回填、无匹配保留手输；
  ⑧ emit `endpoint` 事件带出端点（method 联动用）。
- [ ] **Step 2: FAIL**
- [ ] **Step 3: 实现**——双段弹层：段一=端点目录（filterEndpoints），段二=索引槽位清单（store.indices 过滤）。
  弹层交互基于 `usePopupList`（W2 Task 7 已抽取；双段=两层列表复用同一骨架，段切换管理 cursor）。
  v-model 为最终路径字符串；`emit('endpoint', ep)` 在选中端点项时发出。
- [ ] **Step 4: PASS + 全量回归**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W3 - EndpointPathInput with index slot interpolation`

### Task 11: DevToolsView / RestView 渗透 + method 联动 + body 模板

**Files:**
- Modify: `console/src/views/DevToolsView.vue`（`.dt-path` 替换 + method 联动 + body 模板按钮）
- Modify: `console/src/views/RestView.vue`（`.rt-path` 替换 + 同上）
- Test: `console/src/__tests__/devtoolsSmartAssist.spec.ts`

- [ ] **Step 1: 渗透测试**：
  ① DevTools path 输入 `_sea` 出目录、选中回填（v-model `cur.path`）；
  ② 选中端点后 method 按钮按端点 methods 联动（不在集合内的置灰提示；未选端点=全可用）；
  ③ 「插入 body 骨架」按钮（端点带 body 时出现）→ body 填入 snippet；
  ④ RestView 同路径渗透 1 条回归；
  ⑤ 既有 G7 用例（`devxThreeState.spec.ts`）全过——A1/F1 守卫语义不得破坏。
- [ ] **Step 2: FAIL**
- [ ] **Step 3: 实现**——
  DevToolsView：`<input v-model="cur.path" class="dt-path" ...>` →
  `<EndpointPathInput v-model="cur.path" class="dt-path" @endpoint="onEndpoint" @keydown.ctrl.enter="run" />`
  （事件透传保持 Ctrl+Enter 执行）；`onEndpoint(ep)`：当前 method 不在 ep.methods 则置 ep.methods[0]；
  method 按钮按 ep.methods 联动提示；工具行加「插入 body 骨架」按钮（`v-if="curEp?.body"`）。
  RestView 同构替换 `.rt-path`（Enter 语义保留）。
  注意 G7 F1：tab 快照引用不变；EndpointPathInput 受控，tab 切换 v-model 跟随 tab 数据。
- [ ] **Step 4: PASS + 全量质量门**（vitest/vue-tsc/build/audit-three-state 全绿）
- [ ] **Step 5: Commit** — `feat(console): smart-assist W3 - devtools/rest endpoint completion + method gating + body skeleton`

---

## W4 Monaco DSL provider + 构建器前置

### Task 12: `dslCompletionContext` 纯函数 + 单测

**Files:**
- Create: `console/src/utils/dslCompletionContext.ts`
- Test: `console/src/__tests__/dslCompletionContext.spec.ts`

- [ ] **Step 1: 失败测试**（文档文本+光标 offset → 上下文）：
```ts
import { describe, it, expect } from 'vitest';
import { dslContext, QUERY_SNIPPETS, ROOT_KEYS } from '../utils/dslCompletionContext';

describe('dslCompletionContext', () => {
  it('根层空键位 → root', () => {
    const doc = '{\n  \n}';
    expect(dslContext(doc, 4).kind).toBe('root');
  });
  it('query 内空键位 → query-type', () => {
    const doc = '{\n  "query": {\n    \n  }\n}';
    expect(dslContext(doc, 16).kind).toBe('query-type');
  });
  it('match 字段名位 → field', () => {
    const doc = '{\n  "query": {\n    "match": {\n      "\n    }\n  }\n}';
    expect(dslContext(doc, 35).kind).toBe('field');
  });
  it('bool.must 数组元素内 → query-type', () => {
    const doc = '{\n  "query": {\n    "bool": {\n      "must": [\n        {\n          \n        }\n      ]\n    }\n  }\n}';
    expect(dslContext(doc, 62).kind).toBe('query-type');
  });
  it('aggs 聚合名位 → none（不在 query 内）', () => {
    const doc = '{\n  "aggs": {\n    "\n  }\n}';
    expect(dslContext(doc, 17).kind).toBe('none');
  });
  it('QUERY_SNIPPETS 覆盖 match/term/terms/range/bool/exists/wildcard/match_phrase', () => {
    for (const k of ['match', 'term', 'terms', 'range', 'bool', 'exists', 'wildcard', 'match_phrase']) {
      expect(QUERY_SNIPPETS[k], k).toBeTruthy();
    }
  });
  it('ROOT_KEYS 覆盖 query/sort/aggs/_source/highlight/from/size/track_total_hits', () => {
    for (const k of ['query', 'sort', 'aggs', '_source', 'highlight', 'from', 'size', 'track_total_hits']) {
      expect(ROOT_KEYS).toContain(k);
    }
  });
});
```
（offset 数值按各行实际 doc 串换算，实现者可调准——判定语义是硬契约。）
- [ ] **Step 2: FAIL**
- [ ] **Step 3: 实现**——轻量 JSON 键路径扫描器（非完整 parser，残缺文档容忍）：
```ts
/* W4：DSL 补全上下文判定——从文首扫到 offset，维护 {}/[] 栈与每层最近键名。
   非严格解析（残缺文档容忍）：栈不平衡/半截字符串按已扫描信息兜底。 */
export type DslCtx = { kind: 'root' } | { kind: 'query-type' } | { kind: 'field'; clause: string } | { kind: 'none' };

export const QUERY_SNIPPETS: Record<string, string> = {
  match: '"match": {\n  "${1:field}": "${2:value}"\n}',
  match_phrase: '"match_phrase": {\n  "${1:field}": "${2:value}"\n}',
  term: '"term": {\n  "${1:field}": "${2:value}"\n}',
  terms: '"terms": {\n  "${1:field}": [${2:value}]\n}',
  range: '"range": {\n  "${1:field}": {\n    "gte": "${2:now-1d/d}",\n    "lt": "${3:now/d}"\n  }\n}',
  exists: '"exists": {\n  "field": "${1:field}"\n}',
  wildcard: '"wildcard": {\n  "${1:field}": "${2:pref*}"\n}',
  bool: '"bool": {\n  "must": [\n    ${0}\n  ],\n  "filter": [],\n  "should": [],\n  "must_not": []\n}',
};
export const ROOT_KEYS = ['query', 'sort', 'aggs', '_source', 'highlight', 'from', 'size', 'track_total_hits'];
/** 叶子查询子句（值位是字段名对象） */
const FIELD_CLAUSES = new Set(['match', 'match_phrase', 'term', 'terms', 'range', 'exists', 'wildcard', 'prefix', 'fuzzy', 'regexp']);

type Frame = { type: '{' | '['; lastKey: string | null };
export function dslContext(doc: string, offset: number): DslCtx {
  const text = doc.slice(0, Math.max(0, Math.min(offset, doc.length)));
  const stack: Frame[] = [];
  let inStr = false; let curKey = '';
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inStr) {
      if (ch === '"' && text[i - 1] !== '\\') {
        inStr = false;
        let j = i + 1;
        while (j < text.length && /\s/.test(text[j])) j++;
        if (text[j] === ':' && stack.length) stack[stack.length - 1].lastKey = curKey;
      } else curKey += ch;
      continue;
    }
    if (ch === '"') { inStr = true; curKey = ''; continue; }
    if (ch === '{') stack.push({ type: '{', lastKey: null });
    else if (ch === '[') stack.push({ type: '[', lastKey: null });
    else if (ch === '}' || ch === ']') stack.pop();
  }
  if (!stack.length) return { kind: 'root' };
  const keys = stack.map(f => f.lastKey);
  const qIdx = keys.lastIndexOf('query');
  if (qIdx < 0) return { kind: 'none' };
  const inner = stack.slice(qIdx + 1);
  if (!inner.length) return { kind: 'query-type' };
  const lastClause = [...inner].reverse().find(f => f.lastKey)?.lastKey || null;
  if (lastClause && FIELD_CLAUSES.has(lastClause) && inner[inner.length - 1].type === '{') {
    return { kind: 'field', clause: lastClause };
  }
  return { kind: 'query-type' };
}
```
- [ ] **Step 4: PASS**
- [ ] **Step 5: Commit** — `feat(console): smart-assist W4 - dsl completion context scanner`

### Task 13: MonacoEditor 可选 provider 接线

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（新增可选 props）
- Test: 组件侧只验零影响回归（Monaco stub 下不炸）；provider 逻辑由 Task 12 纯函数覆盖

- [ ] **Step 1: 测试**——stub Monaco 场景 mount DslQueryView 不炸（props 缺席零影响回归）。
- [ ] **Step 2: 实现 MonacoEditor 增量**：
```ts
/* 新增可选 props（未传=现状零影响）：
   dslAssist?: { fields: () => { path: string; type: string }[] }  —— 传则注册 JSON completion provider */
```
editor 创建后注册（onBeforeUnmount 调返回值的 `.dispose()`）：
```ts
if (props.dslAssist) {
  monaco.languages.registerCompletionItemProvider('json', {
    triggerCharacters: ['"'],
    provideCompletionItems(model: any, position: any) {
      const ctx = dslContext(model.getValue(), model.getOffsetAt(position));
      if (ctx.kind === 'none') return { suggestions: [] };
      const range = undefined; /* 默认替换当前词 */
      if (ctx.kind === 'root') {
        return { suggestions: ROOT_KEYS.map(k => ({
          label: k, kind: monaco.languages.CompletionItemKind.Property,
          insertText: '"' + k + '"', range,
        })) };
      }
      if (ctx.kind === 'query-type') {
        return { suggestions: Object.entries(QUERY_SNIPPETS).map(([k, snip]) => ({
          label: k, kind: monaco.languages.CompletionItemKind.Snippet,
          insertText: snip, insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
          range,
        })) };
      }
      return { suggestions: props.dslAssist!.fields().map(f => ({
        label: f.path, kind: monaco.languages.CompletionItemKind.Field,
        detail: f.type, insertText: f.path, range,
      })) };
    },
  });
}
```
- [ ] **Step 3: vue-tsc + build 绿**
- [ ] **Step 4: Commit** — `feat(console): smart-assist W4 - MonacoEditor optional dsl completion provider`

### Task 14: DSL 渗透 + 构建器前置

**Files:**
- Modify: `console/src/views/DslQueryView.vue`（Monaco 传 dslAssist；加「在构建器中打开」按钮）
- Modify: `console/src/views/QueryHubView.vue`（Monaco 侧传 dslAssist；默认 tab=构建器）
- Modify: `console/src/views/LuceneQueryView.vue`（加「在构建器中打开」跳转入口）
- Modify: `console/src/views/SearchTemplatesView.vue`（Monaco 传 dslAssist）

- [ ] **Step 1: 渗透测试**——
  ① DslQueryView mount：Monaco stub 收到 `dslAssist` prop；「在构建器中打开」跳 QueryHub 并携带 DSL
  （沿用 AST 互转既有通道——先读 QueryHubView 现互转入口怎么收 DSL，复用，不自造通道）；
  ② QueryHub 默认 tab=构建器（核实现默认逻辑，改默认值 + 既有用例回归）；
  ③ LuceneQueryView 入口按钮跳 QueryHub；
  ④ SearchTemplatesView Monaco 收到 dslAssist。
- [ ] **Step 2: 实现**——各视图 `<MonacoEditor ... :dsl-assist="{ fields: () => fields.value }" />`，
  fields 来自该视图 index 的 `useIndexFields`；「在构建器中打开」按钮放页头操作区（btn ghost sm）。
  同任务收敛构建器字段源（W1 Task 4 评审登记）：builder 内 FieldSelect（ClauseNode/WrapNodeRow/
  sort/highlight）的 fields/types 来源从 clusterInspect props 并轨 useIndexFields，消除双管线漂移
  （RootExtrasPane _source 已在 Task 4 并轨）；并轨后既有 builder spec 必须零改动全绿。
- [ ] **Step 3: 全量质量门全绿**
- [ ] **Step 4: Commit** — `feat(console): smart-assist W4 - dsl assist penetration + builder-first entries`

---

## W5 轮级收官

### Task 15: 真机部署复扫 + 基线 + bump + 文档 + 发布确认

**Files:**
- Modify: `es-rebuild-spring-boot-starter/pom.xml`（2.3.1.RELEASE → 2.4.0.RELEASE）
- Modify: `docs/ux-audit/baseline.json`、`console/DESIGN_SPEC.md`、`console/HANDOVER.md`

- [ ] **Step 1: 部署真机 7789**——console build → starter `mvn -o clean install` → qh 宿主 package
  （**先核 qh pom 引用版本=本次新 jar 版本**，fat jar 嵌套核验 `jar tf target\bond-basic-*.jar | Select-String 'es-rebuild.*\.jar'`，铁律）→ 起实例必带 `--es.rebuild.mode=console`，先探活端口。
- [ ] **Step 2: ux-audit 全量复扫**——`node .e2e/ux-audit.js --base http://localhost:7789/onshore-bond-basic`；
  与基线比对：errors 0 / overflowX 0；截断增量逐条裁定（弹层组件注意 clipped 信号）。
- [ ] **Step 3: 截图人工核（不可省）**——重点页：lucene-query（补全弹层）、index-hub、devtools
  （端点目录+method 联动）、rest、dsl-query（Monaco）、index-settings（键目录弹层）；
  w1440/w900 双档，弹层不裁切不遮焦点。
- [ ] **Step 4: 交互实测（真机手测脚本）**——`.e2e` 新脚本验证三任务对拍：字段+值 lucene 查询 /
  DevTools 端点选择执行 / DSL snippet 插入；留 DOM 断言证据。必含用例：QueryHub 场景任务
  NPopover 内 FieldPicker **鼠标点选**候选回填（W1 Task 4 Critical 修复的真浏览器回归锁——
  happy-dom 对 naive clickoutside 无判别力，只能真浏览器验）。
- [ ] **Step 5: 新基线落盘** + bump `2.4.0.RELEASE` + `mvn -o clean install` 绿。
- [ ] **Step 6: 文档收口**——DESIGN_SPEC 批次记录追加一行；HANDOVER 追加本轮交接节
  （范围/提交清单/实证/踩坑/遗留）；相关组清单补实证行。
- [ ] **Step 7: Commit 收口** — `chore(release): smart-assist closeout - bump 2.4.0.RELEASE + new baseline + handover`
- [ ] **Step 8: 停实例 + 汇报 + 发布确认**——`mvn clean deploy` 前必须用户确认
  （核字节：BOOT-INF=0、类与 console 资产在位）。

---

## Self-Review 记录（计划落盘时已核）

- **Spec 覆盖**：D1→Task 1/2 ✓；D2→Task 6（searchRaw 出口已核实，§7 开放点关闭）✓；
  D3→Task 9 ✓；D4→Task 12/13 ✓；D5→各 Task 三态步骤+通用约定 5 ✓；D6→Task 14 ✓；
  D7→W1-W5 波段 ✓；D8→通用约定 7 ✓；§3.1 渗透→Task 4（排查驱动，含 IndexSettings 修正为
  settings 键目录 Task 3——n-select filterable 已达标，真痛点是 r.key 手输）✓；
  §3.2→Task 5-8 ✓；§3.3→Task 9-11 ✓；§3.4→Task 12-14 ✓；§8 验收→Task 15 ✓。
- **占位符扫描**：SETTINGS_CATALOG「补齐至 ≥25 条」为清单型任务（测试卡条数与四字段完整性），
  其余代码骨架完整；luceneContext/dslCompletionContext 参考实现允许等价改写但判定表为硬契约——
  与上轮查询工作台计划同例，非占位符。
- **类型一致性**：FieldItem（useIndexFields）= FieldPicker/LuceneInput/Monaco 消费方共用；
  EsEndpoint.methods/path/body 与 EndpointPathInput/DevTools onEndpoint 消费一致；
  LuceneSeg.kind 四值与 LuceneInput 分支一致；DslCtx.kind 四值与 provider 分支一致 ✓。
- **偏差登记**：spec §3.1 写「UBQ/SearchTemplates 字段位渗透」经实测修正——UBQ 无字段位
  （query 为 JsonArea）、SearchTemplates 参数值非字段名；渗透面以 Task 4 排查为准。
- **执行期修订 R1（W1 Task 3 质量评审提出，controller 采纳）**：弹层骨架抽取点定为 Task 7——
  抽 `usePopupList` headless composable 并同任务回迁 FieldPicker/SettingsKeyInput；Task 10 起直接
  消费。依据：三份同构骨架落地即满足抽取三条件（接口面已被 2 个分歧实例逼出 / 多点同步修复
  实证[IME isComposing 守卫需同修两处] / 两份行为 spec 保护网在位）。
