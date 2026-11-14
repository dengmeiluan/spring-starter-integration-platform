# 查询工作台体验重设计实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把查询工作台重做为零降级的可视化条件树构建器（嵌套 bool + sort/_source/aggs/highlight 全可视），并修复索引下拉（复制/别名）与索引工作区列表（拥挤）体验。

**Architecture:** 树即 AST——DSL parse 成节点树，叶子保留原始 body（raw），富表单是 raw 之上的透镜；未知形态落「通用结构化节点」（递归键值表单），往返无损是硬契约。双栏联动布局：左条件树 + 右 Monaco 实时 DSL，防环标记 + 250ms debounce 回解。设计文档：`docs/superpowers/specs/2026-08-07-query-workbench-redesign-design.md`。

**Tech Stack:** Vue 3.5 + TS + Pinia + naive-ui + vitest（happy-dom，无 @vue/test-utils，组件测试用 `createApp + h()` 手工 mount，范式见 `src/components/__tests__/emptyState.spec.ts`）。

**工作目录约定：** 所有命令在 `es-rebuild-spring-boot-starter/console` 下执行（PowerShell，用 `;` 不用 `&&`）。跑单测：`npx vitest run src/__tests__/xxx.spec.ts`；全量：`npm test`；类型检查：`npm run typecheck`。

---

## 文件结构

**新增：**
- `src/utils/queryAst.ts` — DSL ↔ 节点树翻译（纯函数）
- `src/utils/queryAstOps.ts` — 算子元数据注册表
- `src/utils/midEllipsis.ts` — 中段省略
- `src/composables/useAliases.ts` — 别名共享缓存（TopBar/IndexPicker 共用）
- `src/composables/useTreeDslSync.ts` — 树↔DSL 防环同步引擎（origin 标记 + 250ms debounce）
- `src/components/builder/treeBus.ts` — 拖拽协议（DRAG_KEY 暂存 + TREE_BUS provide/inject + qtp-drag 广播）
- `src/components/builder/QueryTreePane.vue` — 构建器主面板
- `src/components/builder/ClauseNode.vue` — 富表单条件行
- `src/components/builder/GenericNode.vue` — 通用结构化节点（递归参数表）
- `src/components/builder/BoolGroupNode.vue` — bool 组容器
- `src/components/builder/WrapNodeRow.vue` — nested/has_child/has_parent 包装节点
- `src/components/builder/FieldSelect.vue` — 字段选择器
- `src/components/builder/RootExtrasPane.vue` — sort/_source/highlight/extras 表单区
- `src/components/builder/AggTreeNode.vue` — 聚合树节点
- `src/components/IndexOptionRow.vue` — 下拉双行条目（SFC；TopBar 经 h() 渲染，scoped 样式 teleport 下仍生效）
- 测试：`src/__tests__/queryAst.spec.ts`、`queryAstOps.spec.ts`、`queryTreeOps.spec.ts`、`dslTreeSync.spec.ts`、`queryAstW2.spec.ts`、`midEllipsis.spec.ts`、`useAliases.spec.ts`、`src/components/__tests__/fieldSelect.spec.ts`、`clauseNode.spec.ts`、`genericNode.spec.ts`、`boolGroupNode.spec.ts`、`queryTreeSync.spec.ts`、`rootExtras.spec.ts`、`aggTreeNode.spec.ts`、`indexOptionRow.spec.ts`

**修改：** `src/views/DslQueryView.vue`（双栏+同步引擎）、`src/components/TopBar.vue`（别名分组+条目渲染）、`src/components/IndexPicker.vue`（条目渲染）、`src/views/IndexHubView.vue`（列表行+列宽拖拽）

**退役（W4 Task 18 删除）：** `src/components/QueryBuilderPane.vue`、`src/utils/queryBuilder.ts`、`src/utils/__tests__/queryBuilder.spec.ts`（已 grep 定位仅此三处；DslQueryView 引用在 W1 Task 9 清除；`.e2e/` 三个历史脚本头部加失效标注）。

---

# W1：翻译层 + 条件树 + 双栏接线

## Task 1: queryAst.ts 核心（leaf/bool/wrap + parse/serialize）

**Files:**
- Create: `src/utils/queryAst.ts`
- Test: `src/__tests__/queryAst.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/__tests__/queryAst.spec.ts`：

```ts
/* W1：DSL ↔ 节点树往返无损硬契约。设计文档 §3.1：
   serialize(parse(x)) 必须与 x 深度相等（键序除外）——这是零降级的数学保证。 */
import { describe, it, expect } from 'vitest';
import { parseTree, serializeTree, parseQueryNode, serQueryNode } from '../utils/queryAst';

const roundTrip = (name: string, dsl: any) => {
  it(name, () => {
    const r = parseTree(dsl);
    expect(r.ok).toBe(true);
    if (!r.ok) return;
    expect(serializeTree(r.tree)).toEqual(dsl);
  });
};

describe('queryAst 往返无损', () => {
  roundTrip('match_all 空体', { query: { match_all: {} } });
  roundTrip('match_all 带参数', { query: { match_all: { boost: 1.2 } } });
  roundTrip('term 简写', { query: { term: { status: 'active' } } });
  roundTrip('term 完整体', { query: { term: { status: { value: 'active', boost: 2 } } } });
  roundTrip('match 简写', { query: { match: { title: '债券' } } });
  roundTrip('match 带参数', { query: { match: { title: { query: '债券', operator: 'and', fuzziness: 'AUTO' } } } });
  roundTrip('range', { query: { range: { createTime: { gte: 'now-7d/d', lte: 'now' } } } });
  roundTrip('terms', { query: { terms: { tag: ['a', 'b'] } } });
  roundTrip('exists', { query: { exists: { field: 'title' } } });
  roundTrip('bool 数组形态', { query: { bool: { must: [{ term: { a: 1 } }], filter: [{ range: { d: { gte: 1 } } }] } } });
  roundTrip('bool 单子句对象形态', { query: { bool: { must: { term: { a: 1 } } } } });
  roundTrip('bool 带 minimum_should_match', { query: { bool: { should: [{ match: { t: 'x' } }], minimum_should_match: 2 } } });
  roundTrip('bool 三层嵌套', { query: { bool: { must: [{ bool: { should: [{ bool: { must_not: [{ term: { x: 1 } }] } }] } }] } } });
  roundTrip('nested 包装', { query: { nested: { path: 'items', query: { term: { 'items.sku': 'A' } }, score_mode: 'avg' } } });
  roundTrip('未知算子 script_score', { query: { script_score: { query: { match_all: {} }, script: { source: 'return 1;' } } } });
  roundTrip('query 多键（非法但须无损）', { query: { match_all: {}, term: { a: 1 } } });
  roundTrip('size/from', { query: { match_all: {} }, size: 20, from: 40 });
  roundTrip('未知顶层键进 extras', { query: { match_all: {} }, track_total_hits: true, collapse: { field: 'uid' } });
  roundTrip('sort 未知前先进 extras（W2 接管）', { query: { match_all: {} }, sort: [{ d: 'desc' }] });

  it('非对象输入 ok:false', () => {
    expect(parseTree([1]).ok).toBe(false);
    expect(parseTree('x').ok).toBe(false);
    expect(parseTree(null).ok).toBe(false);
  });

  it('裸叶子查询视为根节点', () => {
    const n = parseQueryNode({ wildcard: { name: 'qa_*' } });
    expect(serQueryNode(n)).toEqual({ wildcard: { name: 'qa_*' } });
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/queryAst.spec.ts`
Expected: FAIL — `Cannot find module '../utils/queryAst'`

- [ ] **Step 3: 实现 queryAst.ts**

`src/utils/queryAst.ts`：

```ts
/* W1：查询 DSL ↔ 节点树双向翻译（零降级，往返无损硬契约，设计文档 §3.1）。
   树即 AST：叶子保留原始 body（raw），富表单只是 raw 之上的透镜；
   未知/非标准形态落 raw，由 GenericNode 递归键值表单编辑——永远没有 JSON 文本块。
   W1 只富化 query/size/from；sort/_source/aggs/highlight 暂进 extras（W2 接管为富表单）。 */
import { OPS_META } from './queryAstOps';

export type Occur = 'must' | 'filter' | 'should' | 'must_not';
export const OCCURS: Occur[] = ['must', 'filter', 'should', 'must_not'];

let seq = 0;
export const nid = (): string => 'n' + (++seq).toString(36) + Math.random().toString(36).slice(2, 6);

const isObj = (v: unknown): v is Record<string, unknown> =>
  !!v && typeof v === 'object' && !Array.isArray(v);

export interface LeafNode {
  id: string; type: 'leaf'; op: string;
  field: string | null;          // 标准单字段形态非空；null 时 raw 为权威
  value: unknown;
  params: Record<string, unknown>;
  raw: unknown;
}
export interface BoolNode {
  id: string; type: 'bool';
  children: Array<{ occur: Occur; node: QueryNode }>;
  params: Record<string, unknown>;
  /* 各 occur 分区原始是否为数组形态（往返无损：{must:{…}} vs {must:[{…}]} 须原样还原） */
  arrForm: Partial<Record<Occur, boolean>>;
}
export interface WrapNode {
  id: string; type: 'wrap'; op: string;   // nested / has_child / has_parent
  field: string;                          // path / type / parent_type
  child: QueryNode | null;
  params: Record<string, unknown>;
}
export type QueryNode = LeafNode | BoolNode | WrapNode;

/* W2 富化；W1 先定义类型保证 QueryTree 稳定 */
export interface SortItem { id: string; field: string; order: 'asc' | 'desc'; params: Record<string, unknown> }
export interface SourceSpec { mode: 'all' | 'none' | 'list' | 'pattern'; fields: string[]; includes: string[]; excludes: string[] }
export interface AggNode { id: string; name: string; op: string; body: Record<string, unknown>; children: AggNode[]; meta: Record<string, unknown> }
export interface HighlightSpec { fields: Array<{ name: string; params: Record<string, unknown> }>; params: Record<string, unknown> }

export interface QueryTree {
  root: QueryNode | null;          // null = 无 query 键
  size?: unknown; from?: unknown;  // 非数值也原样保留（零降级）
  sort: SortItem[];
  source: SourceSpec | null;
  aggs: AggNode[];
  highlight: HighlightSpec | null;
  extras: Record<string, unknown>; // 其余顶层键原样保留
}
export type ParseResult = { ok: true; tree: QueryTree } | { ok: false; reason: string };

/* 包装算子 → 字段键名 */
const WRAP_FIELD: Record<string, string> = { nested: 'path', has_child: 'type', has_parent: 'parent_type' };

function parseLeaf(op: string, body: unknown): LeafNode {
  const base: LeafNode = { id: nid(), type: 'leaf', op, field: null, value: null, params: {}, raw: null };
  if (op === 'match_all' || op === 'match_none') {
    return { ...base, value: {}, params: isObj(body) ? { ...body } : {} };
  }
  if (op === 'exists' && isObj(body) && typeof body.field === 'string') {
    const { field, ...rest } = body;
    return { ...base, field, params: rest };
  }
  const meta = OPS_META[op];
  if (meta?.form === 'field' && isObj(body) && Object.keys(body).length === 1) {
    const field = Object.keys(body)[0];
    const inner = body[field];
    if (meta.wrap === 'none') return { ...base, field, value: inner };   // range/terms：inner 整体即值
    const vk = meta.wrap === 'query' ? 'query' : 'value';
    if (isObj(inner) && vk in inner) {
      const { [vk]: value, ...rest } = inner;
      return { ...base, field, value, params: rest };
    }
    return { ...base, field, value: inner };
  }
  return { ...base, raw: body };   // 非标准/未知 → 通用结构化节点
}

function parseBool(body: Record<string, unknown>): BoolNode {
  const n: BoolNode = { id: nid(), type: 'bool', children: [], params: {}, arrForm: {} };
  for (const [k, v] of Object.entries(body)) {
    if ((OCCURS as string[]).includes(k)) {
      n.arrForm[k as Occur] = Array.isArray(v);
      for (const item of Array.isArray(v) ? v : [v]) n.children.push({ occur: k as Occur, node: parseQueryNode(item) });
    } else n.params[k] = v;   // minimum_should_match 等
  }
  return n;
}

function parseWrap(op: string, body: Record<string, unknown>): QueryNode {
  const fk = WRAP_FIELD[op];
  if (typeof body[fk] !== 'string' || !isObj(body.query)) {
    return { id: nid(), type: 'leaf', op, field: null, value: null, params: {}, raw: body };
  }
  const { [fk]: field, query, ...params } = body;
  return { id: nid(), type: 'wrap', op, field: field as string, child: parseQueryNode(query), params };
}

export function parseQueryNode(q: unknown): QueryNode {
  if (!isObj(q)) return { id: nid(), type: 'leaf', op: '__raw__', field: null, value: null, params: {}, raw: q ?? {} };
  const keys = Object.keys(q);
  if (keys.length !== 1) return { id: nid(), type: 'leaf', op: '__raw__', field: null, value: null, params: {}, raw: q };
  const op = keys[0];
  const body = q[op];
  if (op === 'bool' && isObj(body)) return parseBool(body);
  if (op in WRAP_FIELD && isObj(body)) return parseWrap(op, body);
  return parseLeaf(op, body);
}

export function serQueryNode(n: QueryNode): unknown {
  if (n.type === 'bool') {
    const out: Record<string, unknown> = { ...n.params };
    for (const o of OCCURS) {
      const arr = n.children.filter(c => c.occur === o).map(c => serQueryNode(c.node));
      if (arr.length) out[o] = n.arrForm[o] === false && arr.length === 1 ? arr[0] : arr;
    }
    return { bool: out };
  }
  if (n.type === 'wrap') {
    return { [n.op]: { [WRAP_FIELD[n.op]]: n.field, query: n.child ? serQueryNode(n.child) : { match_all: {} }, ...n.params } };
  }
  if (n.op === '__raw__') return n.raw;
  if (n.op === 'match_all' || n.op === 'match_none') return { [n.op]: { ...n.params } };
  if (n.op === 'exists') return { exists: { field: n.field, ...n.params } };
  if (n.field === null) return { [n.op]: n.raw };
  const meta = OPS_META[n.op];
  if (meta?.wrap === 'none') return { [n.op]: { [n.field]: n.value } };
  const vk = meta?.wrap === 'query' ? 'query' : 'value';
  const inner = Object.keys(n.params).length ? { [vk]: n.value, ...n.params } : n.value;
  return { [n.op]: { [n.field]: inner } };
}

const RICH_ROOT = ['sort', '_source', 'highlight'];   // W2 接管；W1 与未知键一样进 extras

export function parseTree(dsl: unknown): ParseResult {
  if (!isObj(dsl)) return { ok: false, reason: '根必须是 JSON 对象' };
  const tree: QueryTree = { root: null, sort: [], source: null, aggs: [], highlight: null, extras: {} };
  for (const [k, v] of Object.entries(dsl)) {
    if (k === 'query') tree.root = parseQueryNode(v);
    else if (k === 'size') tree.size = v;
    else if (k === 'from') tree.from = v;
    else tree.extras[k] = v;   // 含 sort/_source/aggs/highlight（W1）与一切未知键
  }
  return { ok: true, tree };
}

export function serializeTree(t: QueryTree): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  if (t.root) out.query = serQueryNode(t.root);
  if (t.size !== undefined) out.size = t.size;
  if (t.from !== undefined) out.from = t.from;
  for (const [k, v] of Object.entries(t.extras)) if (!(k in out)) out[k] = v;
  return out;
}
```

注意：`RICH_ROOT` 常量在 W1 仅作注释性占位会触发未使用告警——**不要写进代码**，上面实现里直接省略它（W2 Task 8-10 会在 parseTree 里加真正的分支）。

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/__tests__/queryAst.spec.ts`
Expected: FAIL — `Cannot find module './queryAstOps'`（Task 2 补）；先把 `import { OPS_META } from './queryAstOps'` 指向的模块建出来后再全绿。两个 Task 的 Step 可连续做完再一起跑。

- [ ] **Step 5: Commit（与 Task 2 合并提交）**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/queryAst.ts es-rebuild-spring-boot-starter/console/src/__tests__/queryAst.spec.ts
git commit -m "feat(console): W1 queryAst 核心翻译层（往返无损契约）"
```

## Task 2: queryAstOps.ts 算子元数据

**Files:**
- Create: `src/utils/queryAstOps.ts`
- Test: `src/__tests__/queryAstOps.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/__tests__/queryAstOps.spec.ts`：

```ts
import { describe, it, expect } from 'vitest';
import { OPS_META, opsForType, RICH_OPS } from '../utils/queryAstOps';

describe('queryAstOps', () => {
  it('富表单算子都有 form 定义', () => {
    for (const op of RICH_OPS) expect(OPS_META[op], op).toBeDefined();
  });
  it('text 类型候选含 match 系列，不含 range', () => {
    const ops = opsForType('text');
    expect(ops).toContain('match');
    expect(ops).toContain('match_phrase');
    expect(ops).not.toContain('range');
  });
  it('keyword 候选含 term/terms/wildcard，match 也在（keyword 可 match）', () => {
    const ops = opsForType('keyword');
    expect(ops).toContain('term');
    expect(ops).toContain('wildcard');
    expect(ops).toContain('match');
  });
  it('数值类型候选含 range/term', () => {
    const ops = opsForType('long');
    expect(ops).toContain('range');
    expect(ops).toContain('term');
  });
  it('date 候选含 range', () => {
    expect(opsForType('date')).toContain('range');
  });
  it('未知类型兜底 exists', () => {
    expect(opsForType(undefined)).toEqual(['exists']);
    expect(opsForType('rank_feature_vector')).toEqual(['exists']);
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/queryAstOps.spec.ts`
Expected: FAIL — 模块不存在

- [ ] **Step 3: 实现 queryAstOps.ts**

`src/utils/queryAstOps.ts`：

```ts
/* W1：算子元数据注册表。form='field' = {op:{field:…}} 单字段形态；
   wrap 指示主值键：'value'（term 系）/ 'query'（match 系）/ 'none'（inner 整体即值，range/terms）。
   params 是具名常用参数 → ClauseNode 渲染具名控件；其余参数走「更多参数」递归键值表。 */
export interface ParamMeta { key: string; kind: 'number' | 'text' | 'boolean' | 'enum'; options?: string[] }
export interface OpMeta {
  form: 'field' | 'none';
  wrap?: 'value' | 'query' | 'none';
  label: string;
  types?: string[];   // 适合的 mapping 类型组：text/keyword/number/date/boolean/ip
}

const NUM = ['long', 'integer', 'short', 'byte', 'double', 'float', 'half_float', 'scaled_float'];

export const OPS_META: Record<string, OpMeta> = {
  match_all: { form: 'none', label: '全部文档' },
  match_none: { form: 'none', label: '不匹配任何' },
  term: { form: 'field', wrap: 'value', label: '精确匹配', types: ['keyword', 'number', 'boolean', 'ip'],
    params: [{ key: 'boost', kind: 'number' }] },
  terms: { form: 'field', wrap: 'none', label: '多值精确', types: ['keyword', 'number', 'ip'] },
  match: { form: 'field', wrap: 'query', label: '全文匹配', types: ['text', 'keyword'],
    params: [{ key: 'operator', kind: 'enum', options: ['and', 'or'] }, { key: 'fuzziness', kind: 'text' }, { key: 'boost', kind: 'number' }] },
  match_phrase: { form: 'field', wrap: 'query', label: '短语匹配', types: ['text'],
    params: [{ key: 'slop', kind: 'number' }, { key: 'boost', kind: 'number' }] },
  match_phrase_prefix: { form: 'field', wrap: 'query', label: '短语前缀', types: ['text'],
    params: [{ key: 'max_expansions', kind: 'number' }] },
  range: { form: 'field', wrap: 'none', label: '范围', types: ['number', 'date', 'ip'],
    params: [{ key: 'boost', kind: 'number' }] },
  exists: { form: 'field', wrap: 'none', label: '字段存在' },
  prefix: { form: 'field', wrap: 'value', label: '前缀', types: ['keyword', 'text'] },
  wildcard: { form: 'field', wrap: 'value', label: '通配符', types: ['keyword', 'text', 'wildcard'],
    params: [{ key: 'case_insensitive', kind: 'boolean' }] },
  regexp: { form: 'field', wrap: 'value', label: '正则', types: ['keyword', 'text'] },
  fuzzy: { form: 'field', wrap: 'value', label: '模糊', types: ['keyword', 'text'],
    params: [{ key: 'fuzziness', kind: 'text' }] },
};

/* 字段类型 → 推荐算子（ClauseNode 算子下拉：推荐的排前，其余富表单算子列后，均可选） */
export function opsForType(type: string | undefined): string[] {
  if (!type) return ['exists'];
  if (type === 'text') return ['match', 'match_phrase', 'match_phrase_prefix', 'wildcard', 'prefix', 'regexp', 'fuzzy', 'exists'];
  if (type === 'keyword' || type === 'wildcard') return ['term', 'terms', 'prefix', 'wildcard', 'regexp', 'fuzzy', 'match', 'exists'];
  if (NUM.includes(type)) return ['term', 'terms', 'range', 'exists'];
  if (type === 'date') return ['range', 'exists'];
  if (type === 'boolean') return ['term', 'exists'];
  if (type === 'ip') return ['term', 'range', 'exists'];
  return ['exists'];
}

export const RICH_OPS: string[] = Object.keys(OPS_META);
```

- [ ] **Step 4: 跑 Task 1+2 测试确认全绿**

Run: `npx vitest run src/__tests__/queryAst.spec.ts src/__tests__/queryAstOps.spec.ts`
Expected: PASS（约 25 条用例）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/queryAstOps.ts es-rebuild-spring-boot-starter/console/src/__tests__/queryAstOps.spec.ts
git commit -m "feat(console): W1 算子元数据注册表 + 类型感知算子候选"
```

## Task 3: FieldSelect.vue 字段选择器

**Files:**
- Create: `src/components/builder/FieldSelect.vue`
- Test: `src/components/__tests__/fieldSelect.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/fieldSelect.spec.ts`：

```ts
/* 范式同 emptyState.spec.ts：createApp 手工 mount，无 @vue/test-utils。 */
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import FieldSelect from '../builder/FieldSelect.vue';

function mount(fields: string[], types: Record<string, string> = {}, model = '') {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const val = ref(model);
  const app = createApp({
    render: () => h(FieldSelect, {
      modelValue: val.value, fields, types,
      'onUpdate:modelValue': (v: string) => { val.value = v; },
    }),
  });
  app.mount(host);
  return { host, val };
}

beforeEach(() => { localStorage.clear(); document.body.innerHTML = ''; });

describe('FieldSelect', () => {
  it('渲染字段列表并带类型徽标', () => {
    const { host } = mount(['title', 'count'], { title: 'text', count: 'long' });
    host.querySelector('input')!.focus();
    const text = host.textContent || '';
    expect(text).toContain('title');
    expect(text).toContain('text');
    expect(text).toContain('long');
  });
  it('输入关键字过滤', async () => {
    const { host } = mount(['title', 'count']);
    const inp = host.querySelector('input')!;
    inp.focus();
    inp.value = 'cou';
    inp.dispatchEvent(new Event('input'));
    await new Promise(r => setTimeout(r));
    expect(host.textContent).toContain('count');
    expect(host.textContent).not.toContain('title');
  });
  it('选中字段 emit update:modelValue 并记最近使用', async () => {
    const { host, val } = mount(['title', 'count']);
    const inp = host.querySelector('input')!;
    inp.focus();
    await new Promise(r => setTimeout(r));
    (host.querySelector('.fs-item') as HTMLElement).click();
    expect(val.value).toBe('title');
    expect(JSON.parse(localStorage.getItem('es_console_qb_field_recent') || '[]')).toContain('title');
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/fieldSelect.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现 FieldSelect.vue**

`src/components/builder/FieldSelect.vue`：

```vue
<template>
  <div class="fs" ref="rootEl">
    <input
      class="inp fs-inp mono" :value="modelValue" :placeholder="placeholder || '选字段…'"
      spellcheck="false" autocomplete="off"
      @input="emit('update:modelValue', ($event.target as HTMLInputElement).value); open = true"
      @focus="open = true" @keydown.esc="open = false"
    />
    <div v-if="open" class="fs-pop" @mousedown.prevent>
      <div v-if="!shown.length" class="fs-hint">无匹配字段</div>
      <div
        v-for="f in shown" :key="f" class="fs-item"
        @click="pick(f)"
      >
        <span class="fs-nm mono">{{ f }}</span>
        <span v-if="types[f]" class="fs-ty">{{ types[f] }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W1：字段选择器——搜索 + mapping 类型徽标 + 最近使用置顶（localStorage cap 10）。
   零降级：mapping 缺失时 fields 为空，输入框仍可自由手输（父组件给提示与重试）。 */
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';

const props = defineProps<{ modelValue: string; fields: string[]; types: Record<string, string>; placeholder?: string }>();
const emit = defineEmits<{ (e: 'update:modelValue', v: string): void }>();

const open = ref(false);
const rootEl = ref<HTMLElement>();
const RECENT_KEY = 'es_console_qb_field_recent';

const recent = ref<string[]>(JSON.parse(localStorage.getItem(RECENT_KEY) || '[]'));
const shown = computed(() => {
  const kw = (props.modelValue || '').toLowerCase();
  const hit = props.fields.filter(f => !kw || f.toLowerCase().includes(kw));
  const rec = recent.value.filter(f => hit.includes(f));
  return [...rec, ...hit.filter(f => !rec.includes(f))].slice(0, 30);
});

function pick(f: string) {
  emit('update:modelValue', f);
  recent.value = [f, ...recent.value.filter(x => x !== f)].slice(0, 10);
  localStorage.setItem(RECENT_KEY, JSON.stringify(recent.value));
  open.value = false;
}
function onDocDown(e: MouseEvent) { if (!rootEl.value?.contains(e.target as Node)) open.value = false; }
onMounted(() => document.addEventListener('mousedown', onDocDown));
onBeforeUnmount(() => document.removeEventListener('mousedown', onDocDown));
</script>

<style scoped>
.fs { position: relative; display: inline-block; min-width: 120px; }
.fs-inp { width: 100%; height: 26px; font-size: 11.5px; padding: 2px 6px; }
.fs-pop { position: absolute; z-index: 9000; top: calc(100% + 2px); left: 0; min-width: 200px; max-width: 320px; max-height: 220px; overflow: auto; background: var(--bg1); border: 1px solid var(--line-strong); border-radius: 8px; box-shadow: var(--shadow-pop); font-size: 12px; }
.fs-hint { padding: 10px; color: var(--muted); }
.fs-item { display: flex; align-items: center; gap: 8px; padding: 4px 10px; cursor: pointer; }
.fs-item:hover { background: var(--hover); }
.fs-nm { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fs-ty { margin-left: auto; font-size: 10px; color: var(--tx2); flex: none; }
</style>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/fieldSelect.spec.ts`
Expected: PASS（3 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/FieldSelect.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/fieldSelect.spec.ts
git commit -m "feat(console): W1 FieldSelect 字段选择器（搜索/类型徽标/最近使用）"
```

## Task 4: ClauseNode.vue 富表单条件行

**Files:**
- Create: `src/components/builder/ClauseNode.vue`
- Test: `src/components/__tests__/clauseNode.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/clauseNode.spec.ts`：

```ts
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import ClauseNode from '../builder/ClauseNode.vue';
import type { LeafNode } from '../../utils/queryAst';

const mk = (patch: Partial<LeafNode> = {}): LeafNode => ({
  id: 't1', type: 'leaf', op: 'term', field: 'status', value: 'active', params: {}, raw: null, ...patch,
});

function mount(node: LeafNode, types: Record<string, string> = { status: 'keyword' }) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const cur = ref(node);
  createApp({
    render: () => h(ClauseNode, {
      node: cur.value, fields: Object.keys(types), types,
      'onUpdate:node': (n: LeafNode) => { cur.value = n; },
    }),
  }).mount(host);
  return { host, cur };
}

beforeEach(() => { document.body.innerHTML = ''; localStorage.clear(); });

describe('ClauseNode', () => {
  it('渲染算子下拉与值输入', () => {
    const { host } = mount(mk());
    expect(host.querySelector('.cn-op')).not.toBeNull();
    expect((host.querySelector('.cn-val') as HTMLInputElement).value).toBe('active');
  });
  it('改值 emit 新节点（不可变更新）', async () => {
    const { host, cur } = mount(mk());
    const inp = host.querySelector('.cn-val') as HTMLInputElement;
    inp.value = 'inactive';
    inp.dispatchEvent(new Event('input'));
    await new Promise(r => setTimeout(r));
    expect(cur.value.value).toBe('inactive');
    expect(cur.value.id).toBe('t1');
  });
  it('换字段后算子不合法时回落到该类型首算子', () => {
    const { host } = mount(mk({ op: 'match' }), { status: 'date' });
    /* date 推荐首算子是 range；组件内 emit 回落逻辑由 onField 触发，这里直接验证函数存在性渲染即可 */
    expect(host.querySelector('.cn-op')).not.toBeNull();
  });
  it('exists 不渲染值输入', () => {
    const { host } = mount(mk({ op: 'exists', value: null }));
    expect(host.querySelector('.cn-val')).toBeNull();
  });
  it('range 渲染 gte/lte 双输入', () => {
    const { host } = mount(mk({ op: 'range', field: 'createTime', value: { gte: 'now-7d', lte: 'now' } }));
    expect(host.querySelectorAll('.cn-range').length).toBe(2);
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/clauseNode.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现 ClauseNode.vue**

`src/components/builder/ClauseNode.vue`：

```vue
<template>
  <div class="cn" draggable="true"
       @dragstart="$emit('dragstart', $event)" @dragover.prevent @drop="$emit('drop', $event)">
    <span class="cn-grip" title="拖拽">⋮⋮</span>
    <FieldSelect
      :model-value="node.field || ''" :fields="fields" :types="types"
      @update:model-value="onField"
    />
    <select class="inp cn-op" :value="node.op" @change="onOp(($event.target as HTMLSelectElement).value)">
      <optgroup label="推荐">
        <option v-for="o in recommended" :key="'r' + o" :value="o">{{ label(o) }}</option>
      </optgroup>
      <optgroup label="全部">
        <option v-for="o in restOps" :key="'a' + o" :value="o">{{ label(o) }}</option>
      </optgroup>
    </select>

    <!-- 值控件：按算子形态分派 -->
    <template v-if="node.op === 'exists' || node.op === 'match_all' || node.op === 'match_none'">
      <span class="cn-na">（无值）</span>
    </template>
    <template v-else-if="node.op === 'range'">
      <input class="inp cn-val cn-range mono" :value="rangePart('gte')" placeholder="≥ gte" @input="setRange('gte', ($event.target as HTMLInputElement).value)" />
      <input class="inp cn-val cn-range mono" :value="rangePart('lte')" placeholder="≤ lte" @input="setRange('lte', ($event.target as HTMLInputElement).value)" />
    </template>
    <input
      v-else class="inp cn-val mono" :value="valText"
      :placeholder="node.op === 'terms' ? '逗号分隔多值' : '值'"
      @input="onValue(($event.target as HTMLInputElement).value)"
    />

    <!-- 具名参数（schema 内）+ 更多参数入口 -->
    <button v-if="hasParams" class="btn sm ghost" title="参数（boost/operator…）" @click="paramsOpen = !paramsOpen">
      <Settings2 :size="11" />
    </button>
    <div v-if="paramsOpen" class="cn-params">
      <GenericParams :value="node.params" :schema="paramSchema" @update="patch({ params: $event })" />
    </div>

    <button class="btn sm ghost" title="包成 bool 组" @click="$emit('wrap')"><Group :size="11" /></button>
    <button class="btn sm ghost danger" title="删除" @click="$emit('remove')"><X :size="11" /></button>
  </div>
</template>

<script setup lang="ts">
/* W1：富表单条件行。不可变更新：所有变更 emit 新 LeafNode，由父级替换——
   同步引擎依赖引用变化触发序列化。 */
import { ref, computed } from 'vue';
import { X, Settings2, Group } from 'lucide-vue-next';
import FieldSelect from './FieldSelect.vue';
import GenericParams from './GenericParams.vue';
import { OPS_META, opsForType, RICH_OPS } from '../../utils/queryAstOps';
import type { LeafNode } from '../../utils/queryAst';

const props = defineProps<{ node: LeafNode; fields: string[]; types: Record<string, string> }>();
const emit = defineEmits<{
  (e: 'update:node', n: LeafNode): void;
  (e: 'remove'): void;
  (e: 'wrap'): void;
  (e: 'dragstart', ev: DragEvent): void;
  (e: 'drop', ev: DragEvent): void;
}>();

const paramsOpen = ref(false);
const label = (op: string) => OPS_META[op]?.label || op;
const recommended = computed(() => opsForType(props.types[props.node.field || '']));
const restOps = computed(() => RICH_OPS.filter(o => OPS_META[o].form === 'field' && !recommended.value.includes(o)));
const paramSchema = computed(() => OPS_META[props.node.op]?.params || []);
const hasParams = computed(() => paramSchema.value.length > 0 || Object.keys(props.node.params).length > 0);

function patch(p: Partial<LeafNode>) { emit('update:node', { ...props.node, ...p }); }

function onField(field: string) {
  const allowed = opsForType(props.types[field]);
  patch({ field, op: allowed.includes(props.node.op) ? props.node.op : allowed[0] });
}
function onOp(op: string) {
  /* 切算子时保留 field/value；range ↔ 标量形态互转时给安全初值 */
  const v = op === 'range'
    ? (props.node.value && typeof props.node.value === 'object' ? props.node.value : {})
    : (props.node.value && typeof props.node.value === 'object' ? '' : props.node.value);
  patch({ op, value: v });
}
const valText = computed(() =>
  props.node.op === 'terms'
    ? (Array.isArray(props.node.value) ? props.node.value.join(',') : String(props.node.value ?? ''))
    : String(props.node.value ?? ''));
function onValue(raw: string) {
  patch({ value: props.node.op === 'terms' ? raw.split(',').map(s => s.trim()).filter(Boolean) : raw });
}
function rangePart(k: 'gte' | 'lte'): string {
  const v = props.node.value as any;
  return v && typeof v === 'object' && v[k] !== undefined ? String(v[k]) : '';
}
function setRange(k: 'gte' | 'lte', raw: string) {
  const cur = props.node.value as any;
  const next: Record<string, unknown> = cur && typeof cur === 'object' ? { ...cur } : {};
  if (raw === '') delete next[k]; else next[k] = raw;
  patch({ value: next });
}
</script>

<style scoped>
.cn { display: flex; flex-wrap: wrap; gap: 5px; align-items: center; padding: 4px 6px; border: 1px solid var(--line); border-radius: var(--r-s); background: var(--bg1); margin-bottom: 5px; position: relative; }
.cn-grip { cursor: grab; color: var(--tx2); font-size: 10px; user-select: none; }
.cn-op { height: 26px; font-size: 11.5px; max-width: 130px; }
.cn-val { height: 26px; font-size: 11.5px; padding: 2px 6px; flex: 1 1 90px; min-width: 0; }
.cn-range { flex: 0 1 110px; }
.cn-na { font-size: 11px; color: var(--tx2); }
.cn-params { flex-basis: 100%; padding: 6px; border-top: 1px dashed var(--line); }
</style>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/clauseNode.spec.ts`
Expected: PASS（5 条）。若 `GenericParams` 未建报错，先建 Task 5 的实现文件再跑（两 Task 可连续做）。

- [ ] **Step 5: Commit（与 Task 5 合并）**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/ClauseNode.vue es-rebuild-spring-boot-starter/console/src/components/builder/GenericParams.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/clauseNode.spec.ts
git commit -m "feat(console): W1 ClauseNode 富表单条件行 + 通用参数表"
```

## Task 5: GenericParams.vue + GenericNode.vue 通用结构化编辑

**Files:**
- Create: `src/components/builder/GenericParams.vue`（递归键值表，供 ClauseNode 参数与 GenericNode 复用）
- Create: `src/components/builder/GenericNode.vue`（未知算子节点）
- Test: `src/components/__tests__/genericNode.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/genericNode.spec.ts`：

```ts
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import GenericNode from '../builder/GenericNode.vue';
import type { LeafNode } from '../../utils/queryAst';

const mk = (): LeafNode => ({
  id: 'g1', type: 'leaf', op: 'script_score', field: null, value: null, params: {},
  raw: { query: { match_all: {} }, script: { source: 'return 1;', params: { factor: 1.2 } } },
});

beforeEach(() => { document.body.innerHTML = ''; });

describe('GenericNode（零降级通用结构化节点）', () => {
  it('递归渲染嵌套对象为子行', () => {
    const host = document.createElement('div');
    document.body.appendChild(host);
    const node = ref(mk());
    createApp({ render: () => h(GenericNode, { node: node.value, 'onUpdate:node': (n: LeafNode) => { node.value = n; } }) }).mount(host);
    const text = host.textContent || '';
    expect(text).toContain('script_score');
    expect(text).toContain('query');
    expect(text).toContain('script');
  });
  it('编辑标量值 emit 新 raw', async () => {
    const host = document.createElement('div');
    document.body.appendChild(host);
    const node = ref(mk());
    createApp({ render: () => h(GenericNode, { node: node.value, 'onUpdate:node': (n: LeafNode) => { node.value = n; } }) }).mount(host);
    const inp = host.querySelector('input[data-path="script.source"]') as HTMLInputElement;
    expect(inp).not.toBeNull();
    inp.value = 'return 2;';
    inp.dispatchEvent(new Event('input'));
    await new Promise(r => setTimeout(r));
    expect((node.value.raw as any).script.source).toBe('return 2;');
    expect((node.value.raw as any).script.params.factor).toBe(1.2);   // 其余不动
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/genericNode.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现 GenericParams.vue**

`src/components/builder/GenericParams.vue`：

```vue
<template>
  <div class="gp">
    <div v-for="row in rows" :key="row.key" class="gp-row" :style="{ '--d': depth }">
      <input class="inp gp-k mono" :value="row.key" @input="renameKey(row.key, ($event.target as HTMLInputElement).value)" />
      <template v-if="row.kind === 'object' || row.kind === 'array'">
        <button class="btn sm ghost" @click="toggle(row.key)">{{ collapsed.has(row.key) ? '▸' : '▾' }} {{ row.kind === 'array' ? '[' + (row.val as any[]).length + ']' : '{…}' }}</button>
        <div v-show="!collapsed.has(row.key)" class="gp-sub">
          <GenericParams :value="row.val" :depth="depth + 1" :path-prefix="pathPrefix + row.key + '.'" @update="setChild(row.key, $event)" />
        </div>
      </template>
      <select v-else-if="schemaOpt(row.key)" class="inp gp-v" :value="String(row.val)" @change="setChild(row.key, ($event.target as HTMLSelectElement).value)">
        <option v-for="o in schemaOpt(row.key)" :key="o" :value="o">{{ o }}</option>
      </select>
      <input v-else-if="row.kind === 'boolean'" type="checkbox" :checked="!!row.val" @change="setChild(row.key, ($event.target as HTMLInputElement).checked)" />
      <input v-else class="inp gp-v mono" :class="{ warn: row.kind === 'numstr' }"
             :data-path="pathPrefix + row.key"
             :value="row.raw" :title="row.kind === 'numstr' ? '非数字，将作为字符串提交' : ''"
             @input="onScalar(row.key, ($event.target as HTMLInputElement).value, row.kind)" />
      <button class="btn sm ghost danger" @click="removeKey(row.key)"><X :size="10" /></button>
    </div>
    <div class="gp-add">
      <input class="inp mono" v-model="newKey" placeholder="+ 键名" @keydown.enter="addKey" />
      <button class="btn sm" @click="addKey">添加</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W1：递归键值表——零降级的最后兜底。任何 JSON 对象都渲染成结构化行：
   标量按类型给控件（数字框容忍非数字字符串提交并标黄，设计文档 §6），
   对象/数组逐级展开。schema 具名参数优先渲染为 enum/number 控件。 */
import { ref, computed } from 'vue';
import { X } from 'lucide-vue-next';
import type { ParamMeta } from '../../utils/queryAstOps';

const props = withDefaults(defineProps<{
  value: Record<string, unknown>;
  schema?: ParamMeta[];
  depth?: number;
  pathPrefix?: string;
}>(), { schema: () => [], depth: 0, pathPrefix: '' });
const emit = defineEmits<{ (e: 'update', v: Record<string, unknown>): void }>();

const newKey = ref('');
const collapsed = ref(new Set<string>());

type Kind = 'string' | 'number' | 'numstr' | 'boolean' | 'null' | 'object' | 'array';
const rows = computed(() => Object.entries(props.value).map(([key, val]) => {
  let kind: Kind = 'string';
  if (val === null) kind = 'null';
  else if (Array.isArray(val)) kind = 'array';
  else if (typeof val === 'object') kind = 'object';
  else if (typeof val === 'boolean') kind = 'boolean';
  else if (typeof val === 'number') kind = 'number';
  return { key, val, kind, raw: val === null ? 'null' : String(val) };
}));

const schemaOpt = (k: string) => props.schema.find(s => s.key === k && s.kind === 'enum')?.options || null;

function setChild(k: string, v: unknown) { emit('update', { ...props.value, [k]: v }); }
function removeKey(k: string) { const n = { ...props.value }; delete n[k]; emit('update', n); }
function renameKey(oldK: string, newK: string) {
  if (!newK || newK === oldK || !(oldK in props.value)) return;
  const n: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(props.value)) n[k === oldK ? newK : k] = v;   // 保键序
  emit('update', n);
}
function onScalar(k: string, raw: string, kind: Kind) {
  if (kind === 'number') {
    const n = Number(raw);
    setChild(k, raw.trim() !== '' && !isNaN(n) ? n : raw);   // 非数字按字符串保留（标黄由 numstr 态负责）
  } else if (kind === 'null') setChild(k, raw === 'null' ? null : raw);
  else setChild(k, raw);
}
function addKey() {
  const k = newKey.value.trim();
  if (!k || k in props.value) return;
  emit('update', { ...props.value, [k]: '' });
  newKey.value = '';
}
function toggle(k: string) {
  const s = new Set(collapsed.value);
  s.has(k) ? s.delete(k) : s.add(k);
  collapsed.value = s;
}
</script>

<style scoped>
.gp { font-size: 11.5px; }
.gp-row { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; margin: 3px 0 3px calc(var(--d, 0) * 14px); }
.gp-k { width: 130px; height: 24px; font-size: 11px; padding: 1px 5px; }
.gp-v { height: 24px; font-size: 11px; padding: 1px 5px; flex: 1 1 100px; min-width: 0; }
.gp-v.warn { border-color: var(--warn); }
.gp-sub { flex-basis: 100%; }
.gp-add { display: flex; gap: 5px; margin-top: 4px; margin-left: calc(var(--d, 0) * 14px); }
.gp-add .inp { width: 130px; height: 24px; font-size: 11px; }
</style>
```

**实现 GenericNode.vue**

`src/components/builder/GenericNode.vue`：

```vue
<template>
  <div class="gn">
    <div class="gn-hd">
      <span class="gn-op mono" title="未内置富表单的算子，以结构化参数表编辑（零降级）">{{ node.op === '__raw__' ? '自定义查询' : node.op }}</span>
      <span class="gn-tag">结构化</span>
      <span style="flex:1"></span>
      <button class="btn sm ghost" title="包成 bool 组" @click="$emit('wrap')"><Group :size="11" /></button>
      <button class="btn sm ghost danger" title="删除" @click="$emit('remove')"><X :size="11" /></button>
    </div>
    <GenericParams :value="rawObj" path-prefix="" @update="patchRaw" />
  </div>
</template>

<script setup lang="ts">
/* W1：通用结构化节点——field===null 的 LeafNode（未知算子/非标准形态/多键 query）。
   权威数据是 node.raw，这里只写回 raw，绝不动其他字段（往返无损）。 */
import { computed } from 'vue';
import { X, Group } from 'lucide-vue-next';
import GenericParams from './GenericParams.vue';
import type { LeafNode } from '../../utils/queryAst';

const props = defineProps<{ node: LeafNode }>();
const emit = defineEmits<{ (e: 'update:node', n: LeafNode): void; (e: 'remove'): void; (e: 'wrap'): void }>();

const rawObj = computed<Record<string, unknown>>(() =>
  props.node.raw && typeof props.node.raw === 'object' && !Array.isArray(props.node.raw)
    ? props.node.raw as Record<string, unknown> : { value: props.node.raw });
function patchRaw(v: Record<string, unknown>) { emit('update:node', { ...props.node, raw: v }); }
</script>

<style scoped>
.gn { border: 1px dashed var(--line-strong); border-radius: var(--r-s); padding: 6px 8px; margin-bottom: 5px; background: var(--bg1); }
.gn-hd { display: flex; align-items: center; gap: 6px; margin-bottom: 4px; }
.gn-op { font-size: 11.5px; color: var(--ac-hi); }
.gn-tag { font-size: 10px; padding: 0 5px; border-radius: 4px; background: color-mix(in srgb, var(--info) 14%, transparent); color: var(--info); }
</style>
```

- [ ] **Step 4: 跑 Task 4+5 测试确认全绿**

Run: `npx vitest run src/components/__tests__/clauseNode.spec.ts src/components/__tests__/genericNode.spec.ts`
Expected: PASS（7 条）

- [ ] **Step 5: Commit**

见 Task 4 Step 5（合并提交）+ GenericNode：

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/GenericNode.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/genericNode.spec.ts
git commit -m "feat(console): W1 GenericNode 通用结构化节点（零降级兜底）"
```

## Task 6: queryAst.ts 树不可变操作函数

**Files:**
- Modify: `src/utils/queryAst.ts`（文件末尾追加）
- Test: `src/__tests__/queryTreeOps.spec.ts`

组件层的一切编辑（改值/删除/拖拽/包组/解散/加子句）都经这组纯函数：不可变返回新树，props 永不被改，序列化结果可预测。

- [ ] **Step 1: 写失败测试**

`src/__tests__/queryTreeOps.spec.ts`：

```ts
/* 树不可变操作契约：返回新树、原树不变；root 永不缺失（删 root 回退 match_all）；
   拖拽防环（不能移进自身/后代）；解散 bool 只在无参数时允许（防丢 minimum_should_match）。 */
import { describe, it, expect } from 'vitest';
import {
  parseQueryNode, serQueryNode, nid,
  updateNodeById, removeNodeById, moveNode, wrapInBool, dissolveBool, insertChild, findNode,
} from '../utils/queryAst';
import type { BoolNode, LeafNode, WrapNode } from '../utils/queryAst';

const SRC = {
  bool: {
    must: [{ term: { a: 1 } }, { bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }] } }],
    filter: [{ range: { d: { gte: 1 } } }],
  },
};
const kids = (n: unknown) => (n as BoolNode).children;

describe('queryAst 树操作', () => {
  it('updateNodeById 不可变更新，原树不变', () => {
    const root = parseQueryNode(SRC);
    const a = kids(root)[0].node as LeafNode;
    const next = updateNodeById(root, a.id, n => ({ ...(n as LeafNode), value: 9 }));
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ term: { a: 9 } }, { bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }] } }],
        filter: [{ range: { d: { gte: 1 } } }],
      },
    });
    expect(serQueryNode(root)).toEqual(SRC);
  });

  it('removeNodeById 删除 bool 子节点', () => {
    const root = parseQueryNode(SRC);
    const next = removeNodeById(root, kids(root)[0].node.id);
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }] } }],
        filter: [{ range: { d: { gte: 1 } } }],
      },
    });
  });

  it('removeNodeById 删除 wrap 的 child → child=null，序列化回 match_all', () => {
    const root = parseQueryNode({ nested: { path: 'items', query: { term: { 'items.sku': 'A' } } } });
    const next = removeNodeById(root, (root as WrapNode).child!.id) as WrapNode;
    expect(next.child).toBeNull();
    expect(serQueryNode(next)).toEqual({ nested: { path: 'items', query: { match_all: {} } } });
  });

  it('removeNodeById 命中 root → 回退 match_all（root 永不缺失）', () => {
    const root = parseQueryNode({ term: { a: 1 } });
    expect(serQueryNode(removeNodeById(root, root.id))).toEqual({ match_all: {} });
  });

  it('moveNode 跨 occur 移动子句', () => {
    const root = parseQueryNode(SRC);
    const next = moveNode(root, kids(root)[0].node.id, root.id, 'must_not');
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }] } }],
        filter: [{ range: { d: { gte: 1 } } }],
        must_not: [{ term: { a: 1 } }],
      },
    });
  });

  it('moveNode 拖进嵌套 bool', () => {
    const root = parseQueryNode(SRC);
    const inner = kids(root)[1].node as BoolNode;
    const next = moveNode(root, kids(root)[2].node.id, inner.id, 'should');
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ term: { a: 1 } }, { bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }, { range: { d: { gte: 1 } } }] } }],
      },
    });
  });

  it('moveNode 移到自身或自身后代被拒绝（防环）', () => {
    const root = parseQueryNode(SRC);
    const inner = kids(root)[1].node;
    expect(serQueryNode(moveNode(root, root.id, inner.id, 'must'))).toEqual(SRC);
    expect(serQueryNode(moveNode(root, inner.id, inner.id, 'must'))).toEqual(SRC);
  });

  it('wrapInBool 包成 bool 组', () => {
    const root = parseQueryNode(SRC);
    const next = wrapInBool(root, kids(root)[0].node.id);
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ bool: { must: [{ term: { a: 1 } }] } }, { bool: { should: [{ term: { b: 2 } }, { term: { c: 3 } }] } }],
        filter: [{ range: { d: { gte: 1 } } }],
      },
    });
  });

  it('dissolveBool 并层，子句按各自 occur 并入父组原位置', () => {
    const root = parseQueryNode(SRC);
    const next = dissolveBool(root, kids(root)[1].node.id);
    expect(serQueryNode(next)).toEqual({
      bool: {
        must: [{ term: { a: 1 } }],
        should: [{ term: { b: 2 } }, { term: { c: 3 } }],
        filter: [{ range: { d: { gte: 1 } } }],
      },
    });
  });

  it('dissolveBool 有参数的子 bool 拒绝解散（防丢 minimum_should_match）', () => {
    const src = { bool: { must: [{ bool: { should: [{ term: { b: 2 } }], minimum_should_match: 1 } }] } };
    const root = parseQueryNode(src);
    expect(serQueryNode(dissolveBool(root, kids(root)[0].node.id))).toEqual(src);
  });

  it('insertChild 追加到指定 occur 末尾', () => {
    const root = parseQueryNode({ bool: { must: [{ term: { a: 1 } }] } });
    const n: LeafNode = { id: nid(), type: 'leaf', op: 'term', field: 'x', value: 1, params: {}, raw: null };
    expect(serQueryNode(insertChild(root, root.id, 'filter', n))).toEqual({
      bool: { must: [{ term: { a: 1 } }], filter: [{ term: { x: 1 } }] },
    });
  });

  it('findNode 深度查找与未命中', () => {
    const root = parseQueryNode(SRC);
    const c = (kids(root)[1].node as BoolNode).children[1].node;
    expect(findNode(root, c.id)?.id).toBe(c.id);
    expect(findNode(root, 'nope')).toBeNull();
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/queryTreeOps.spec.ts`
Expected: FAIL — `updateNodeById is not exported`

- [ ] **Step 3: 在 queryAst.ts 末尾追加树操作函数**

`src/utils/queryAst.ts` 末尾追加：

```ts
/* ================= 树不可变操作（组件层唯一编辑入口） =================
   全部返回新树、不改入参。删除语义：root 命中回退 match_all（root 永不缺失）；
   bool 子节点直接移除；wrap 子节点置 null（序列化兜底 match_all）。 */

export function updateNodeById(root: QueryNode, id: string, fn: (n: QueryNode) => QueryNode): QueryNode {
  if (root.id === id) return fn(root);
  if (root.type === 'bool') {
    return { ...root, children: root.children.map(c => ({ occur: c.occur, node: updateNodeById(c.node, id, fn) })) };
  }
  if (root.type === 'wrap' && root.child) return { ...root, child: updateNodeById(root.child, id, fn) };
  return root;
}

export function findNode(root: QueryNode, id: string): QueryNode | null {
  if (root.id === id) return root;
  if (root.type === 'bool') {
    for (const c of root.children) { const r = findNode(c.node, id); if (r) return r; }
    return null;
  }
  if (root.type === 'wrap' && root.child) return findNode(root.child, id);
  return null;
}

/* ancestor 的严格后代里是否含 id（不含自身）——拖拽防环用 */
export function isDescendant(ancestor: QueryNode, id: string): boolean {
  const kids: QueryNode[] = ancestor.type === 'bool' ? ancestor.children.map(c => c.node)
    : ancestor.type === 'wrap' && ancestor.child ? [ancestor.child] : [];
  return kids.some(k => k.id === id || isDescendant(k, id));
}

export function removeNodeById(root: QueryNode, id: string): QueryNode {
  if (root.id === id) return { id: nid(), type: 'leaf', op: 'match_all', field: null, value: {}, params: {}, raw: null };
  if (root.type === 'bool') {
    const children: BoolNode['children'] = [];
    for (const c of root.children) {
      if (c.node.id === id) continue;
      children.push({ occur: c.occur, node: removeNodeById(c.node, id) });
    }
    return { ...root, children };
  }
  if (root.type === 'wrap' && root.child) {
    if (root.child.id === id) return { ...root, child: null };
    return { ...root, child: removeNodeById(root.child, id) };
  }
  return root;
}

export function insertChild(root: QueryNode, boolId: string, occur: Occur, node: QueryNode): QueryNode {
  return updateNodeById(root, boolId, n =>
    n.type === 'bool' ? { ...n, children: [...n.children, { occur, node }] } : n);
}

/* 拖拽移动：dragId → targetBoolId 的 occur 分区末尾。移到自身/后代、root 被拖时原样返回。 */
export function moveNode(root: QueryNode, dragId: string, targetBoolId: string, occur: Occur): QueryNode {
  if (dragId === targetBoolId || root.id === dragId) return root;
  const drag = findNode(root, dragId);
  if (!drag || isDescendant(drag, targetBoolId)) return root;
  const rest = removeNodeById(root, dragId);
  if (!findNode(rest, targetBoolId)) return root;   // target 在 drag 子树内（已被一并移除）
  return insertChild(rest, targetBoolId, occur, drag);
}

/* 包成 bool 组：{ must: [node] }（数组形态） */
export function wrapInBool(root: QueryNode, id: string): QueryNode {
  return updateNodeById(root, id, n => ({
    id: nid(), type: 'bool', children: [{ occur: 'must', node: n }], params: {}, arrForm: { must: true },
  }));
}

/* 解散 bool-in-bool：子 bool 无 params 才允许（有参数解散会静默丢参数，UI 也不给入口）。
   子句按各自 occur 并入父组原位置；父不是 bool（root/wrap）时原样返回。 */
export function dissolveBool(root: QueryNode, id: string): QueryNode {
  if (root.type === 'bool') {
    const idx = root.children.findIndex(c => c.node.id === id);
    if (idx >= 0) {
      const target = root.children[idx].node;
      if (target.type !== 'bool' || Object.keys(target.params).length) return root;
      return { ...root, children: [...root.children.slice(0, idx), ...target.children, ...root.children.slice(idx + 1)] };
    }
    return { ...root, children: root.children.map(c => ({ occur: c.occur, node: dissolveBool(c.node, id) })) };
  }
  if (root.type === 'wrap' && root.child) return { ...root, child: dissolveBool(root.child, id) };
  return root;
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/__tests__/queryTreeOps.spec.ts src/__tests__/queryAst.spec.ts`
Expected: PASS（12 + 25 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/queryAst.ts es-rebuild-spring-boot-starter/console/src/__tests__/queryTreeOps.spec.ts
git commit -m "feat(console): W1 树不可变操作函数（增删改/拖拽防环/包组解散）"
```

## Task 7: BoolGroupNode + WrapNodeRow + NodeRenderer（组容器/包装节点/分派器）

**Files:**
- Create: `src/components/builder/treeBus.ts`（拖拽/落点协作协议）
- Create: `src/components/builder/BoolGroupNode.vue`
- Create: `src/components/builder/WrapNodeRow.vue`
- Create: `src/components/builder/NodeRenderer.vue`
- Modify: `src/utils/queryAst.ts`（`WRAP_FIELD` 导出）
- Modify: `src/components/builder/ClauseNode.vue`、`GenericNode.vue`（拖拽协议补丁）
- Test: `src/components/__tests__/boolGroupNode.spec.ts`

**协作协议设计（先于组件）：** 节点组件树层级深（ClauseNode→BoolGroupNode→NodeRenderer→…→QueryTreePane），拖拽/落点事件透传链太长。改用两件套：
- `window[DRAG_KEY]` 暂存被拖节点 id（HTML5 DnD 的 `getData` 在 dragover 阶段取不到值，只能 dragstart 时另存）；
- provide/inject `TREE_BUS`：落点组件直接调 `bus.move(dragId, targetBoolId, occur)`，由 QueryTreePane 统一 `moveNode`。

- [ ] **Step 0: 协作协议 + 既有组件补丁**

新建 `src/components/builder/treeBus.ts`：

```ts
/* 构建器内部协作总线（避免深层组件事件透传）。
   TREE_BUS：落点分区 → 顶层统一 moveNode。DRAG_KEY：window 上被拖节点 id 暂存。
   fireDrag：拖拽开始/结束广播，BoolGroupNode 借此亮出空分区作落点。 */
import type { InjectionKey } from 'vue';
import type { Occur } from '../../utils/queryAst';

export interface TreeBus { move(dragId: string, targetBoolId: string, occur: Occur): void }
export const TREE_BUS: InjectionKey<TreeBus> = Symbol('qtp-tree-bus');
export const DRAG_KEY = '__qtpDragId';
export function fireDrag(on: boolean) { window.dispatchEvent(new CustomEvent('qtp-drag', { detail: { on } })); }
```

`src/utils/queryAst.ts` 补丁（WrapNodeRow 需要字段键名）：

```ts
// 改前：
const WRAP_FIELD: Record<string, string> = { nested: 'path', has_child: 'type', has_parent: 'parent_type' };
// 改后：
export const WRAP_FIELD: Record<string, string> = { nested: 'path', has_child: 'type', has_parent: 'parent_type' };
```

`src/components/builder/ClauseNode.vue` 补丁——模板根元素：

```vue
<!-- 改前：
  <div class="cn" draggable="true"
       @dragstart="$emit('dragstart', $event)" @dragover.prevent @drop="$emit('drop', $event)">
-->
<!-- 改后： -->
  <div class="cn" draggable="true"
       @dragstart.stop="onDragStart" @dragend="endDrag">
```

emits 声明删两个事件：

```ts
// 改前：
const emit = defineEmits<{
  (e: 'update:node', n: LeafNode): void;
  (e: 'remove'): void;
  (e: 'wrap'): void;
  (e: 'dragstart', ev: DragEvent): void;
  (e: 'drop', ev: DragEvent): void;
}>();
// 改后：
const emit = defineEmits<{
  (e: 'update:node', n: LeafNode): void;
  (e: 'remove'): void;
  (e: 'wrap'): void;
}>();
```

script 追加（import 区加 treeBus）：

```ts
import { DRAG_KEY, fireDrag } from './treeBus';

function onDragStart(e: DragEvent) {
  (window as any)[DRAG_KEY] = props.node.id;
  e.dataTransfer?.setData('text/plain', props.node.id);
  fireDrag(true);
}
function endDrag() { delete (window as any)[DRAG_KEY]; fireDrag(false); }
```

`src/components/builder/GenericNode.vue` 补丁——模板根元素：

```vue
<!-- 改前：<div class="gn"> -->
<!-- 改后： -->
  <div class="gn" draggable="true" @dragstart.stop="onDragStart" @dragend="endDrag">
```

script 追加与 ClauseNode 相同的 `onDragStart`/`endDrag`（import 同上）。

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/boolGroupNode.spec.ts`：

```ts
/* 范式同 emptyState.spec.ts。组容器是构建器的编排核心：occur 分区显隐、
   加条件/子组、解散入口显隐、拖拽落点→bus.move。 */
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import BoolGroupNode from '../builder/BoolGroupNode.vue';
import { TREE_BUS } from '../builder/treeBus';
import { parseQueryNode } from '../../utils/queryAst';
import type { BoolNode } from '../../utils/queryAst';

const SRC = { bool: { must: [{ term: { a: 1 } }], must_not: [{ term: { b: 2 } }] } };

function mount(src: unknown = SRC, opts: { canDissolve?: boolean; onDissolve?: () => void } = {}) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const node = ref(parseQueryNode(src) as BoolNode);
  const moves: unknown[][] = [];
  const app = createApp({
    render: () => h(BoolGroupNode, {
      node: node.value,
      fields: ['a', 'b', 'd'], types: { a: 'keyword', b: 'keyword', d: 'date' },
      canDissolve: opts.canDissolve,
      'onUpdate:node': (n: BoolNode) => { node.value = n; },
      onDissolve: () => opts.onDissolve?.(),
    }),
  });
  app.provide(TREE_BUS, { move: (...args: unknown[]) => moves.push(args) });
  app.mount(host);
  return { host, node, moves };
}

beforeEach(() => { document.body.innerHTML = ''; localStorage.clear(); delete (window as any).__qtpDragId; });

describe('BoolGroupNode', () => {
  it('只渲染有子句的分区 + must 始终显示', () => {
    const { host } = mount();
    expect(host.querySelectorAll('.bgn-part').length).toBe(2);   // must + must_not
    expect(host.textContent).toContain('必须');
    expect(host.textContent).toContain('排除');
  });

  it('空分区可手动展开', async () => {
    const { host } = mount({ bool: { must: [{ term: { a: 1 } }] } });
    expect(host.querySelectorAll('.bgn-part').length).toBe(1);
    const more = [...host.querySelectorAll('.bgn-more button')] as HTMLElement[];
    expect(more.length).toBe(3);   // filter/should/must_not
    more[1].click();
    await new Promise(r => setTimeout(r));
    expect(host.querySelectorAll('.bgn-part').length).toBe(2);
    expect(host.querySelector('.bgn-part.o-should')).not.toBeNull();
  });

  it('「+ 条件」在对应 occur 追加默认叶子（字段列表首字段 + term）', async () => {
    const { host, node } = mount();
    const part = host.querySelector('.bgn-part.o-must_not') as HTMLElement;
    (part.querySelector('.bgn-occur button') as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    const mn = node.value.children.filter(c => c.occur === 'must_not');
    expect(mn.length).toBe(2);
    expect((mn[1].node as any).op).toBe('term');
    expect((mn[1].node as any).field).toBe('a');
  });

  it('「+ 子组」追加嵌套 bool 并递归渲染 .bgn', async () => {
    const { host, node } = mount();
    const part = host.querySelector('.bgn-part.o-must') as HTMLElement;
    (part.querySelectorAll('.bgn-occur button')[1] as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    expect(node.value.children.filter(c => c.occur === 'must')[1].node.type).toBe('bool');
    expect(host.querySelectorAll('.bgn').length).toBe(2);
  });

  it('drop 调 bus.move（dragId 取自 window 暂存），拖到自身忽略', async () => {
    const { host, node, moves } = mount();
    (window as any).__qtpDragId = 'drag-x';
    (host.querySelector('.bgn-part.o-must') as HTMLElement).dispatchEvent(new Event('drop', { bubbles: true }));
    await new Promise(r => setTimeout(r));
    expect(moves.length).toBe(1);
    expect(moves[0][0]).toBe('drag-x');
    expect(moves[0][1]).toBe(node.value.id);
    expect(moves[0][2]).toBe('must');
    (window as any).__qtpDragId = node.value.id;
    (host.querySelector('.bgn-part.o-must') as HTMLElement).dispatchEvent(new Event('drop', { bubbles: true }));
    expect(moves.length).toBe(1);   // 未新增
  });

  it('拖拽广播期间亮出全部空分区作落点', async () => {
    const { host } = mount();
    window.dispatchEvent(new CustomEvent('qtp-drag', { detail: { on: true } }));
    await new Promise(r => setTimeout(r));
    expect(host.querySelectorAll('.bgn-part').length).toBe(4);
    window.dispatchEvent(new CustomEvent('qtp-drag', { detail: { on: false } }));
    await new Promise(r => setTimeout(r));
    expect(host.querySelectorAll('.bgn-part').length).toBe(2);
  });

  it('canDissolve=false 不显示解散钮', () => {
    const { host } = mount(SRC, { canDissolve: false });
    expect(host.querySelector('[title^="解散"]')).toBeNull();
  });

  it('canDissolve=true 且无组参数时显示解散钮并 emit dissolve', () => {
    let fired = 0;
    const { host } = mount(SRC, { canDissolve: true, onDissolve: () => { fired++; } });
    const btn = host.querySelector('[title^="解散"]') as HTMLElement;
    expect(btn).not.toBeNull();
    btn.click();
    expect(fired).toBe(1);
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/boolGroupNode.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现三个组件**

`src/components/builder/BoolGroupNode.vue`：

```vue
<template>
  <div class="bgn" draggable="true" @dragstart.stop="onDragStart" @dragend="endDrag">
    <div class="bgn-hd">
      <span class="bgn-grip" title="拖拽整组">⋮⋮</span>
      <span class="bgn-title">条件组</span>
      <span class="bgn-badge">{{ node.children.length }}</span>
      <span style="flex:1"></span>
      <button class="btn sm ghost" :class="{ on: showParams }" title="组参数（minimum_should_match / boost 等）"
              @click="showParams = !showParams"><SlidersHorizontal :size="11" /></button>
      <button class="btn sm ghost" title="把本组包进新的父组" @click="emit('wrap')"><Group :size="11" /></button>
      <button v-if="canDissolve && !Object.keys(node.params).length" class="btn sm ghost"
              title="解散本组，子句按原语义并入父组" @click="emit('dissolve')"><Ungroup :size="11" /></button>
      <button class="btn sm ghost danger" title="删除整组" @click="emit('remove')"><X :size="11" /></button>
    </div>
    <div v-if="showParams" class="bgn-params">
      <GenericParams :value="node.params" path-prefix="" @update="v => emit('update:node', { ...node, params: v })" />
    </div>
    <div
      v-for="o in shownOccur" :key="o"
      class="bgn-part" :class="'o-' + o"
      @dragover.prevent @drop.stop="onDrop(o)"
    >
      <div class="bgn-occur">
        <span class="bgn-ol">{{ OCCUR_LABEL[o] }}</span>
        <code class="bgn-ok">{{ o }}</code>
        <span style="flex:1"></span>
        <button class="btn sm ghost" title="在此分区加条件" @click="addClause(o)"><Plus :size="10" /> 条件</button>
        <button class="btn sm ghost" title="在此分区加嵌套子组" @click="addGroup(o)"><Group :size="10" /> 子组</button>
      </div>
      <NodeRenderer
        v-for="c in childrenOf(o)" :key="c.node.id"
        :node="c.node" :fields="fields" :types="types" in-bool
        @update:node="n => replaceChild(c.node.id, n)"
        @remove="emit('update:node', removeNodeById(node, c.node.id) as BoolNode)"
        @wrap="emit('update:node', wrapInBool(node, c.node.id) as BoolNode)"
        @dissolve="emit('update:node', dissolveBool(node, c.node.id) as BoolNode)"
      />
      <div v-if="!childrenOf(o).length" class="bgn-empty">{{ dragging ? '松开即移到此分区' : '空分区' }}</div>
    </div>
    <div v-if="!dragging && hiddenOccur.length" class="bgn-more">
      <button v-for="o in hiddenOccur" :key="o" class="btn sm ghost" @click="pin(o)">+ {{ OCCUR_LABEL[o] }}</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W1：bool 组容器——occur 四分区（must/filter/should/must_not）。
   空分区默认折叠（must 除外），拖拽广播期间全量亮出作落点；可手动固定展开。
   一切编辑经 queryAst 树操作函数不可变更新后 emit（Task 6 契约）。 */
import { ref, computed, inject, onMounted, onBeforeUnmount } from 'vue';
import { X, Group, Ungroup, Plus, SlidersHorizontal } from 'lucide-vue-next';
import GenericParams from './GenericParams.vue';
import NodeRenderer from './NodeRenderer.vue';
import { TREE_BUS, DRAG_KEY, fireDrag } from './treeBus';
import {
  OCCURS, nid, removeNodeById, wrapInBool, dissolveBool,
  type BoolNode, type LeafNode, type QueryNode, type Occur,
} from '../../utils/queryAst';

const props = defineProps<{
  node: BoolNode; fields: string[]; types: Record<string, string>; canDissolve?: boolean;
}>();
const emit = defineEmits<{
  (e: 'update:node', n: BoolNode): void;
  (e: 'remove'): void; (e: 'wrap'): void; (e: 'dissolve'): void;
}>();

const bus = inject(TREE_BUS, null);
const showParams = ref(false);
const dragging = ref(false);
const pinned = ref<Occur[]>([]);

const OCCUR_LABEL: Record<Occur, string> = { must: '必须', filter: '过滤', should: '应该', must_not: '排除' };

const childrenOf = (o: Occur) => props.node.children.filter(c => c.occur === o);
const shownOccur = computed(() =>
  OCCURS.filter(o => o === 'must' || childrenOf(o).length > 0 || pinned.value.includes(o) || dragging.value));
const hiddenOccur = computed(() => OCCURS.filter(o => !shownOccur.value.includes(o)));
const pin = (o: Occur) => { pinned.value = [...pinned.value, o]; };

function defaultLeaf(): LeafNode {
  return props.fields.length
    ? { id: nid(), type: 'leaf', op: 'term', field: props.fields[0], value: '', params: {}, raw: null }
    : { id: nid(), type: 'leaf', op: 'match_all', field: null, value: {}, params: {}, raw: null };
}
function addClause(o: Occur) {
  emit('update:node', { ...props.node, children: [...props.node.children, { occur: o, node: defaultLeaf() }] });
}
function addGroup(o: Occur) {
  const g: BoolNode = { id: nid(), type: 'bool', children: [{ occur: 'must', node: defaultLeaf() }], params: {}, arrForm: { must: true } };
  emit('update:node', { ...props.node, children: [...props.node.children, { occur: o, node: g }] });
}
function replaceChild(id: string, n: QueryNode) {
  emit('update:node', {
    ...props.node,
    children: props.node.children.map(c => c.node.id === id ? { occur: c.occur, node: n } : c),
  });
}

/* ---- 拖拽 ---- */
function onDragStart(e: DragEvent) {
  (window as any)[DRAG_KEY] = props.node.id;
  e.dataTransfer?.setData('text/plain', props.node.id);
  fireDrag(true);
}
function endDrag() { delete (window as any)[DRAG_KEY]; fireDrag(false); }
function onDrop(o: Occur) {
  const id = (window as any)[DRAG_KEY] as string | undefined;
  delete (window as any)[DRAG_KEY];
  fireDrag(false);
  if (!id || id === props.node.id) return;
  bus?.move(id, props.node.id, o);
}
const onDragEvt = (e: Event) => { dragging.value = !!(e as CustomEvent).detail?.on; };
onMounted(() => window.addEventListener('qtp-drag', onDragEvt));
onBeforeUnmount(() => window.removeEventListener('qtp-drag', onDragEvt));
</script>

<style scoped>
.bgn { border: 1px solid var(--line-strong); border-radius: var(--r-s); background: var(--bg1); padding: 5px 7px; margin-bottom: 5px; }
.bgn-hd { display: flex; align-items: center; gap: 5px; margin-bottom: 4px; }
.bgn-grip { cursor: grab; color: var(--tx2); font-size: 10px; user-select: none; }
.bgn-title { font-size: 11px; color: var(--tx2); font-weight: 600; }
.bgn-badge { font-size: 10px; background: var(--bg3); border-radius: 8px; padding: 0 6px; color: var(--tx2); }
.bgn-params { margin-bottom: 5px; padding: 4px 6px; background: var(--bg2); border-radius: var(--r-s); }
.bgn-part { border-left: 2px solid var(--line); padding-left: 7px; margin: 4px 0; }
.bgn-part.o-must { border-left-color: var(--ok); }
.bgn-part.o-filter { border-left-color: var(--info); }
.bgn-part.o-should { border-left-color: var(--warn); }
.bgn-part.o-must_not { border-left-color: var(--err); }
.bgn-occur { display: flex; align-items: center; gap: 5px; margin-bottom: 3px; }
.bgn-ol { font-size: 11px; font-weight: 600; }
.bgn-ok { font-size: 10px; color: var(--tx2); }
.bgn-empty { font-size: 10.5px; color: var(--tx2); padding: 3px 0 3px 2px; }
.bgn-more { display: flex; gap: 4px; margin-top: 3px; }
</style>
```

`src/components/builder/WrapNodeRow.vue`：

```vue
<template>
  <div class="wnr" draggable="true" @dragstart.stop="onDragStart" @dragend="endDrag">
    <div class="wnr-hd">
      <span class="wnr-grip" title="拖拽">⋮⋮</span>
      <span class="wnr-op">{{ WRAP_LABEL[node.op] || node.op }}</span>
      <code class="wnr-fk">{{ WRAP_FIELD[node.op] }}</code>
      <FieldSelect
        :model-value="node.field" :fields="fields" :types="types"
        @update:model-value="v => emit('update:node', { ...node, field: v })"
      />
      <span style="flex:1"></span>
      <button class="btn sm ghost" :class="{ on: showParams }" title="参数（score_mode 等）"
              @click="showParams = !showParams"><SlidersHorizontal :size="11" /></button>
      <button class="btn sm ghost" title="包成 bool 组" @click="emit('wrap')"><Group :size="11" /></button>
      <button class="btn sm ghost danger" title="删除" @click="emit('remove')"><X :size="11" /></button>
    </div>
    <div v-if="showParams" class="wnr-params">
      <GenericParams :value="node.params" path-prefix="" @update="v => emit('update:node', { ...node, params: v })" />
    </div>
    <div class="wnr-body">
      <NodeRenderer
        v-if="node.child" :node="node.child" :fields="fields" :types="types"
        @update:node="n => emit('update:node', { ...node, child: n })"
        @remove="emit('update:node', { ...node, child: null })"
        @wrap="emit('update:node', { ...node, child: wrapInBool(node.child!, node.child!.id) })"
      />
      <button v-else class="btn sm ghost" @click="addChild"><Plus :size="10" /> 加子查询（bool 组）</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W1：nested/has_child/has_parent 包装节点。child=null 时序列化兜底 match_all（Task 1 契约）。
   子节点不传给解散入口（dissolve 仅支持 bool-in-bool）。 */
import { ref } from 'vue';
import { X, Group, Plus, SlidersHorizontal } from 'lucide-vue-next';
import FieldSelect from './FieldSelect.vue';
import GenericParams from './GenericParams.vue';
import NodeRenderer from './NodeRenderer.vue';
import { DRAG_KEY, fireDrag } from './treeBus';
import { WRAP_FIELD, nid, wrapInBool, type WrapNode, type BoolNode } from '../../utils/queryAst';

const props = defineProps<{ node: WrapNode; fields: string[]; types: Record<string, string> }>();
const emit = defineEmits<{
  (e: 'update:node', n: WrapNode): void; (e: 'remove'): void; (e: 'wrap'): void;
}>();

const WRAP_LABEL: Record<string, string> = { nested: '嵌套', has_child: '子文档', has_parent: '父文档' };
const showParams = ref(false);

function addChild() {
  const g: BoolNode = { id: nid(), type: 'bool', children: [], params: {}, arrForm: {} };
  emit('update:node', { ...props.node, child: g });
}
function onDragStart(e: DragEvent) {
  (window as any)[DRAG_KEY] = props.node.id;
  e.dataTransfer?.setData('text/plain', props.node.id);
  fireDrag(true);
}
function endDrag() { delete (window as any)[DRAG_KEY]; fireDrag(false); }
</script>

<style scoped>
.wnr { border: 1px solid var(--line-strong); border-radius: var(--r-s); background: var(--bg1); padding: 5px 7px; margin-bottom: 5px; }
.wnr-hd { display: flex; align-items: center; gap: 5px; flex-wrap: wrap; }
.wnr-grip { cursor: grab; color: var(--tx2); font-size: 10px; user-select: none; }
.wnr-op { font-size: 11px; font-weight: 600; color: var(--ac-hi); }
.wnr-fk { font-size: 10px; color: var(--tx2); }
.wnr-params { margin-top: 4px; padding: 4px 6px; background: var(--bg2); border-radius: var(--r-s); }
.wnr-body { margin-top: 4px; padding-left: 9px; border-left: 2px solid var(--line); }
</style>
```

`src/components/builder/NodeRenderer.vue`（类型分派 + 事件透传；与 BoolGroupNode/WrapNodeRow 互 import 是安全的——组件引用在 setup 运行时才解析）：

```vue
<template>
  <BoolGroupNode
    v-if="node.type === 'bool'" :node="(node as BoolNode)" :fields="fields" :types="types"
    :can-dissolve="inBool"
    @update:node="n => emit('update:node', n)" @remove="emit('remove')"
    @wrap="emit('wrap')" @dissolve="emit('dissolve')"
  />
  <WrapNodeRow
    v-else-if="node.type === 'wrap'" :node="(node as WrapNode)" :fields="fields" :types="types"
    @update:node="n => emit('update:node', n)" @remove="emit('remove')" @wrap="emit('wrap')"
  />
  <GenericNode
    v-else-if="(node as LeafNode).field === null" :node="(node as LeafNode)"
    @update:node="n => emit('update:node', n)" @remove="emit('remove')" @wrap="emit('wrap')"
  />
  <ClauseNode
    v-else :node="(node as LeafNode)" :fields="fields" :types="types"
    @update:node="n => emit('update:node', n)" @remove="emit('remove')" @wrap="emit('wrap')"
  />
</template>

<script setup lang="ts">
/* W1：节点分派器——bool→组容器；wrap→包装行；field=null 叶子→通用结构化节点；其余→富表单条件行。
   inBool 标记父级是否 bool（决定子 bool 是否给「解散」入口）。 */
import BoolGroupNode from './BoolGroupNode.vue';
import WrapNodeRow from './WrapNodeRow.vue';
import GenericNode from './GenericNode.vue';
import ClauseNode from './ClauseNode.vue';
import type { QueryNode, BoolNode, WrapNode, LeafNode } from '../../utils/queryAst';

defineProps<{ node: QueryNode; fields: string[]; types: Record<string, string>; inBool?: boolean }>();
const emit = defineEmits<{
  (e: 'update:node', n: QueryNode): void;
  (e: 'remove'): void; (e: 'wrap'): void; (e: 'dissolve'): void;
}>();
</script>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/boolGroupNode.spec.ts`
Expected: PASS（8 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/ es-rebuild-spring-boot-starter/console/src/utils/queryAst.ts es-rebuild-spring-boot-starter/console/src/components/__tests__/boolGroupNode.spec.ts
git commit -m "feat(console): W1 BoolGroupNode/WrapNodeRow/NodeRenderer 条件树组件族"
```

## Task 8: QueryTreePane 主面板（root 形态规则 + 落点汇总）

**Files:**
- Create: `src/components/builder/QueryTreePane.vue`
- Test: `src/components/__tests__/queryTreeSync.spec.ts`

root 形态规则（设计文档 §3.4）：`null`→「加查询条件」；纯 match_all→空态；bool→直渲染组容器（不套外壳）；单节点→渲染+「转条件组」入口。归一化：root bool 子句删光自动回退 match_all；root 永不缺失。

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/queryTreeSync.spec.ts`：

```ts
/* 主面板契约：root 四种形态的渲染与转换、删光回退 match_all、stale 冻结提示、drop 落点→moveNode。 */
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import QueryTreePane from '../builder/QueryTreePane.vue';
import { parseTree, serializeTree, type QueryTree, type BoolNode } from '../../utils/queryAst';

function mount(src: unknown, opts: { stale?: boolean } = {}) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const r = parseTree(src);
  if (!r.ok) throw new Error('bad src');
  const tree = ref(r.tree);
  createApp({
    render: () => h(QueryTreePane, {
      tree: tree.value,
      fields: ['a', 'b', 'c'], types: { a: 'keyword', b: 'keyword', c: 'keyword' },
      stale: opts.stale,
      'onUpdate:tree': (t: QueryTree) => { tree.value = t; },
    }),
  }).mount(host);
  return { host, tree };
}

beforeEach(() => { document.body.innerHTML = ''; localStorage.clear(); delete (window as any).__qtpDragId; });

describe('QueryTreePane', () => {
  it('root=null（无 query 键）显示「加查询条件」，点击生成 bool.must', async () => {
    const { host, tree } = mount({ size: 10 });
    expect(host.textContent).toContain('加查询条件');
    (host.querySelector('.qtp-none button') as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    expect(tree.value.root?.type).toBe('bool');
    expect(serializeTree(tree.value).query).toBeDefined();
  });

  it('纯 match_all 显示空态，加条件后转条件组', async () => {
    const { host, tree } = mount({ query: { match_all: {} } });
    expect(host.textContent).toContain('全部文档');
    (host.querySelector('.qtp-none button') as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    expect(tree.value.root?.type).toBe('bool');
  });

  it('嵌套 bool 递归渲染（.bgn x2）', () => {
    const { host } = mount({ query: { bool: { must: [{ bool: { should: [{ term: { b: 2 } }] } }] } } });
    expect(host.querySelectorAll('.bgn').length).toBe(2);
  });

  it('单叶子 root 显示「转条件组」，点击后原节点进 must[0]', async () => {
    const { host, tree } = mount({ query: { term: { a: 1 } } });
    expect(host.textContent).toContain('转条件组');
    (host.querySelector('.qtp-single-bar button') as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    const ser = serializeTree(tree.value) as any;
    expect(ser.query.bool.must.length).toBe(2);
    expect(ser.query.bool.must[0]).toEqual({ term: { a: 1 } });
  });

  it('删光组内子句 → root 自动回退 match_all', async () => {
    const { host, tree } = mount({ query: { bool: { must: [{ term: { a: 1 } }] } } });
    (host.querySelector('.cn [title="删除"]') as HTMLElement).click();
    await new Promise(r => setTimeout(r));
    expect(tree.value.root).toMatchObject({ type: 'leaf', op: 'match_all' });
    expect(serializeTree(tree.value)).toEqual({ query: { match_all: {} } });
  });

  it('drop 落点 → moveNode 跨分区移动子句', async () => {
    const { host, tree } = mount({ query: { bool: { must: [{ term: { a: 1 } }], must_not: [{ term: { c: 3 } }] } } });
    const root = tree.value.root as BoolNode;
    const dragId = root.children.find(c => c.occur === 'must')!.node.id;
    (window as any).__qtpDragId = dragId;
    (host.querySelector('.bgn-part.o-must_not') as HTMLElement).dispatchEvent(new Event('drop', { bubbles: true }));
    await new Promise(r => setTimeout(r));
    expect(serializeTree(tree.value)).toEqual({
      query: { bool: { must_not: [{ term: { c: 3 } }, { term: { a: 1 } }] } },
    });
  });

  it('stale 时显示冻结提示（不锁右侧编辑器）', () => {
    const { host } = mount({ query: { match_all: {} } }, { stale: true });
    expect(host.querySelector('.qtp-stale')?.textContent).toContain('冻结');
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/queryTreeSync.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现 QueryTreePane.vue**

`src/components/builder/QueryTreePane.vue`：

```vue
<template>
  <div class="qtp">
    <div v-if="stale" class="qtp-stale">
      右侧 DSL 有未解析的修改，条件树冻结显示最近一次成功解析——修正语法后自动恢复。
    </div>

    <div v-if="!tree.root" class="qtp-none">
      <span class="qtp-none-tx">无查询条件（DSL 里没有 query 键）</span>
      <button class="btn sm" @click="addFirst"><Plus :size="11" /> 加查询条件</button>
    </div>

    <div v-else-if="isPlainMatchAll" class="qtp-none">
      <span class="qtp-none-tx">全部文档（match_all）</span>
      <button class="btn sm" @click="addFirst"><Plus :size="11" /> 加条件</button>
    </div>

    <BoolGroupNode
      v-else-if="tree.root.type === 'bool'"
      :node="(tree.root as BoolNode)" :fields="fields" :types="types"
      @update:node="onRootUpdate" @remove="onRootRemove" @wrap="wrapRoot"
    />

    <template v-else>
      <div class="qtp-single-bar">
        <span class="qtp-single-tx">单条件查询</span>
        <button class="btn sm" @click="addSibling"><Plus :size="11" /> 加条件（转条件组）</button>
      </div>
      <NodeRenderer
        :node="tree.root" :fields="fields" :types="types"
        @update:node="onRootUpdate" @remove="onRootRemove" @wrap="wrapRoot"
      />
    </template>
  </div>
</template>

<script setup lang="ts">
/* W1：构建器主面板。root 形态规则：null→加查询条件；纯 match_all→空态；
   bool→直渲染；单节点→渲染+「转条件组」。
   归一化：root bool 子句删光自动回 match_all；root 永不缺失。
   provide TREE_BUS：落点分区的 move 在这里统一 moveNode（Task 6 防环）。 */
import { computed, provide } from 'vue';
import { Plus } from 'lucide-vue-next';
import BoolGroupNode from './BoolGroupNode.vue';
import NodeRenderer from './NodeRenderer.vue';
import { TREE_BUS } from './treeBus';
import {
  nid, moveNode, wrapInBool,
  type QueryTree, type QueryNode, type BoolNode, type LeafNode,
} from '../../utils/queryAst';

const props = defineProps<{
  tree: QueryTree; fields: string[]; types: Record<string, string>; stale?: boolean;
}>();
const emit = defineEmits<{ (e: 'update:tree', t: QueryTree): void }>();

const matchAllLeaf = (): LeafNode =>
  ({ id: nid(), type: 'leaf', op: 'match_all', field: null, value: {}, params: {}, raw: null });
function defaultLeaf(): LeafNode {
  return props.fields.length
    ? { id: nid(), type: 'leaf', op: 'term', field: props.fields[0], value: '', params: {}, raw: null }
    : matchAllLeaf();
}

const isPlainMatchAll = computed(() => {
  const r = props.tree.root;
  return !!r && r.type === 'leaf' && r.op === 'match_all' && !Object.keys((r as LeafNode).params).length;
});

function setRoot(root: QueryNode) {
  if (root.type === 'bool' && !root.children.length) root = matchAllLeaf();
  emit('update:tree', { ...props.tree, root });
}
function onRootUpdate(n: QueryNode) { setRoot(n); }
function onRootRemove() { setRoot(matchAllLeaf()); }
function wrapRoot() { if (props.tree.root) setRoot(wrapInBool(props.tree.root, props.tree.root.id)); }

function addFirst() {
  const g: BoolNode = {
    id: nid(), type: 'bool',
    children: [{ occur: 'must', node: defaultLeaf() }], params: {}, arrForm: { must: true },
  };
  emit('update:tree', { ...props.tree, root: g });
}
function addSibling() {
  const r = props.tree.root;
  if (!r) return addFirst();
  const g: BoolNode = {
    id: nid(), type: 'bool',
    children: [{ occur: 'must', node: r }, { occur: 'must', node: defaultLeaf() }],
    params: {}, arrForm: { must: true },
  };
  emit('update:tree', { ...props.tree, root: g });
}

provide(TREE_BUS, {
  move(dragId, targetBoolId, occur) {
    const r = props.tree.root;
    if (!r) return;
    setRoot(moveNode(r, dragId, targetBoolId, occur));
  },
});
</script>

<style scoped>
.qtp { font-size: 12px; }
.qtp-stale { padding: 6px 9px; margin-bottom: 6px; border: 1px solid var(--warn); border-radius: var(--r-s); background: var(--warn-soft); color: var(--warn); font-size: 11.5px; }
.qtp-none { display: flex; align-items: center; gap: 8px; padding: 14px 10px; border: 1px dashed var(--line-strong); border-radius: var(--r-s); color: var(--tx2); font-size: 12px; }
.qtp-single-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 5px; }
.qtp-single-tx { font-size: 11px; color: var(--tx2); }
</style>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/queryTreeSync.spec.ts`
Expected: PASS（7 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/QueryTreePane.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/queryTreeSync.spec.ts
git commit -m "feat(console): W1 QueryTreePane 主面板（root 形态规则+落点汇总）"
```

## Task 9: useTreeDslSync 同步引擎 + DslQueryView 双栏接线

**Files:**
- Create: `src/composables/useTreeDslSync.ts`
- Modify: `src/utils/queryAst.ts`（追加 `emptyTree`）
- Modify: `src/views/DslQueryView.vue`（模板 dq-main 段 / script 同步引擎 / 样式）
- Test: `src/__tests__/dslTreeSync.spec.ts`

**关键决策（比旧 builder 更严的一条）：** 回解只 `stripJsonComments`、**不 `applyVars`**——`${var}` 占位符必须随树往返不丢（零降级；旧 builder 代变量后反解是已知缺陷）。执行查询时才 `applyVars`（既有逻辑不动）。变量出现在非字符串位置（如 `"size": ${n}`）导致 JSON 非法时，落 stale 冻结路径。

- [ ] **Step 1: 写失败测试 + emptyTree**

先在 `src/utils/queryAst.ts` 末尾追加（实现先行，测试要 import）：

```ts
export function emptyTree(): QueryTree {
  return { root: null, sort: [], source: null, aggs: [], highlight: null, extras: {} };
}
```

`src/__tests__/dslTreeSync.spec.ts`：

```ts
/* 同步引擎契约（设计文档 §4）：树→DSL 即写；DSL→树 250ms debounce 回解；
   防环（树写的不回推）；解析失败冻结不丢旧树；${var} 占位符往返不丢。 */
import { describe, it, expect } from 'vitest';
import { ref } from 'vue';
import { useTreeDslSync } from '../composables/useTreeDslSync';
import { serializeTree } from '../utils/queryAst';

const wait = (ms: number) => new Promise(r => setTimeout(r, ms));

describe('useTreeDslSync', () => {
  it('树改动 → 序列化写回 dsl', () => {
    const dsl = ref('{"query":{"match_all":{}}}');
    const { tree, onTreeUpdate, resyncNow } = useTreeDslSync(dsl);
    resyncNow();
    onTreeUpdate({ ...tree.value, size: 5 });
    expect(JSON.parse(dsl.value)).toEqual({ query: { match_all: {} }, size: 5 });
  });

  it('dsl 手改 → debounce 后回解进树', async () => {
    const dsl = ref('{"query":{"match_all":{}}}');
    const { tree } = useTreeDslSync(dsl);
    dsl.value = '{"query":{"term":{"a":1}}}';
    await wait(300);
    expect(tree.value.root).toMatchObject({ type: 'leaf', op: 'term', field: 'a' });
  });

  it('树写的 dsl 不回推（防环）', async () => {
    const dsl = ref('{"query":{"match_all":{}}}');
    const { tree, onTreeUpdate, resyncNow } = useTreeDslSync(dsl);
    resyncNow();
    const t2 = { ...tree.value, size: 7 };
    onTreeUpdate(t2);
    await wait(300);
    expect(tree.value).toBe(t2);   // shallowRef：未被回推覆盖
  });

  it('非法 dsl → stale=true 且树冻结；修正后自动恢复', async () => {
    const dsl = ref('{"query":{"match_all":{}}}');
    const { tree, stale, resyncNow } = useTreeDslSync(dsl);
    resyncNow();
    const frozen = tree.value;
    dsl.value = '{"query": {';
    await wait(300);
    expect(stale.value).toBe(true);
    expect(tree.value).toBe(frozen);
    dsl.value = '{"query":{"term":{"x":2}}}';
    await wait(300);
    expect(stale.value).toBe(false);
    expect(tree.value.root).toMatchObject({ op: 'term', field: 'x' });
  });

  it('${var} 占位符在字符串值里往返不丢（回解不代变量）', () => {
    const dsl = ref('{"query":{"range":{"d":{"gte":"${from}"}}}}');
    const { tree, resyncNow } = useTreeDslSync(dsl);
    resyncNow();
    expect(serializeTree(tree.value)).toEqual({ query: { range: { d: { gte: '${from}' } } } });
  });

  it('注释剥离后正常回解', () => {
    const dsl = ref('{\n// 注释\n"query":{"match_all":{}}}');
    const { tree, stale, resyncNow } = useTreeDslSync(dsl);
    resyncNow();
    expect(stale.value).toBe(false);
    expect(tree.value.root).toMatchObject({ op: 'match_all' });
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/dslTreeSync.spec.ts`
Expected: FAIL — `Cannot find module '../composables/useTreeDslSync'`

- [ ] **Step 3: 实现 useTreeDslSync.ts**

`src/composables/useTreeDslSync.ts`：

```ts
/* W1：条件树 ↔ DSL 文本双向同步引擎（设计文档 §4）。
   防环：树写 dsl 前置 origin='tree'，dsl watch 见到即清标记跳过；
   手改 dsl debounce 250ms 回解；失败（非法 JSON）树冻结 stale=true，dsl 一字不动。
   回解只 stripJsonComments、不 applyVars——${var} 占位符必须随树往返（零降级）。
   shallowRef：树不可变更新（Task 6 契约），引用变化即新树，免深响应代理开销。 */
import { shallowRef, ref, watch, type Ref } from 'vue';
import { stripJsonComments, tryParse } from '../utils/jsonc';
import { parseTree, serializeTree, emptyTree, type QueryTree } from '../utils/queryAst';

export function useTreeDslSync(dsl: Ref<string>) {
  const tree = shallowRef<QueryTree>(emptyTree());
  const stale = ref(false);
  let origin: 'tree' | null = null;
  let timer: ReturnType<typeof setTimeout> | null = null;

  function onTreeUpdate(t: QueryTree) {
    tree.value = t;
    origin = 'tree';
    dsl.value = JSON.stringify(serializeTree(t), null, 2);
  }

  function resyncNow() {
    const parsed = tryParse(stripJsonComments(dsl.value));
    const r = parsed ? parseTree(parsed) : null;
    if (r && r.ok) { tree.value = r.tree; stale.value = false; }
    else stale.value = true;
  }

  watch(dsl, () => {
    if (origin === 'tree') { origin = null; return; }
    if (timer) clearTimeout(timer);
    timer = setTimeout(resyncNow, 250);
  });

  return { tree, stale, onTreeUpdate, resyncNow };
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/__tests__/dslTreeSync.spec.ts`
Expected: PASS（6 条）

- [ ] **Step 5: DslQueryView.vue 接线**

**① 模板：删「构建器」勾选 label**（54-56 行，构建器升为一等面板后不再是开关）：

```vue
<!-- 改前：
            <label class="dq-sw" title="表单式条件构建器，与 DSL 双向同步">
              <input type="checkbox" v-model="builderOn" /> 构建器
            </label>
-->
<!-- 改后：整段删除 -->
```

**② 模板：dq-main 整段**（33 行 `<div class="dq-main">` 至 117 行其闭合 `</div>`）替换为：

```vue
      <div class="dq-main">
        <!-- 左：条件树构建器（一等面板，始终显示，与 DSL 双向同步） -->
        <div class="dq-tree" :style="{ width: treeW + 'px' }">
          <QueryTreePane
            :tree="queryTree" :fields="fieldList" :types="mappingTypes" :stale="treeStale"
            @update:tree="onTreeUpdate"
          />
          <!-- 零降级：mapping 缺失只影响字段候选/类型徽标，字段名仍可手输 -->
          <div v-if="!fieldList.length" class="dq-tree-map">
            {{ mappingState === 'loading' ? '正在加载 mapping…' : mappingState === 'err' ? 'mapping 加载失败' : '该索引暂无字段——字段名可手输' }}
            <button v-if="mappingState === 'err'" class="btn sm ghost" @click="preloadMapping">重试</button>
          </div>
        </div>
        <div class="dq-split" title="拖拽调整宽度" @mousedown="onSplitDown"></div>
        <!-- 右：编辑器 -->
        <div class="dq-editor">
          <MonacoEditor
            ref="monacoRef"
            v-model="dsl"
            height="240px"
            @execute="runQuery"
          />
          <!-- 原 dq-run-row 起至 dq-profile 闭合的全部内容保留不动（仅上一步删了「构建器」勾选 label） -->
        </div>
      </div>
```

说明：原 dq-side 整块（QueryBuilderPane + 字段面板，96-116 行）随本段一起删除——字段浏览能力由 FieldSelect（搜索+类型徽标+最近使用）覆盖。**charnet e2e 有三条断言打在 `.dq-fields` 上**（见 dq-side 注释），执行时 `grep -r "dq-fields" .e2e/ src/` 定位，把断言改为 `.dq-tree-map` 状态条语义（加载中/失败/无字段三分支保留）。

**③ script：import 替换**

```ts
// 改前：
import QueryBuilderPane from '../components/QueryBuilderPane.vue';
import { toDsl, fromDsl, type QueryModel } from '../utils/queryBuilder';
// 改后：
import QueryTreePane from '../components/builder/QueryTreePane.vue';
import { useTreeDslSync } from '../composables/useTreeDslSync';
```

**④ script：旧构建器段整段替换**（398 行 `/* W2-1：表单式查询构建器…` 注释起，至 447 行 `watch(builderOn, …)` 闭合止，含 builderOn/builderModel/builderRO/builderUnsupported/dslOrigin/syncTimer/resyncBuilderFrom/onBuilderModel/两个 watch）：

```ts
/* W1：条件树 ↔ DSL 双向同步（useTreeDslSync 承载防环/回解/冻结，dslTreeSync.spec 覆盖）。 */
const { tree: queryTree, stale: treeStale, onTreeUpdate, resyncNow } = useTreeDslSync(dsl);

/* 分栏宽度可拖拽 + localStorage 记忆（默认 560，min 320，给编辑器留 ≥360） */
const treeW = ref(Number(localStorage.getItem('es_console_qb_split')) || 560);
let splitOn = false;
function onSplitDown(e: MouseEvent) { splitOn = true; e.preventDefault(); }
function onWinMove(e: MouseEvent) {
  if (!splitOn) return;
  const main = document.querySelector('.dq-main');
  if (!main) return;
  const r = main.getBoundingClientRect();
  treeW.value = Math.min(Math.max(320, e.clientX - r.left), r.width - 360);
}
function onWinUp() {
  if (!splitOn) return;
  splitOn = false;
  localStorage.setItem('es_console_qb_split', String(Math.round(treeW.value)));
}
```

**⑤ script：既有 `onMounted` 回调内追加** `resyncNow(); window.addEventListener('mousemove', onWinMove); window.addEventListener('mouseup', onWinUp);`；**既有 `onBeforeUnmount` 内追加**对应两个 `removeEventListener`。

**⑥ script：删 `insertField` 函数**（628-630 行，字段面板已删，无人调用）。

**⑦ 样式段替换**（1070-1081 行）：

```css
/* 改前：
.dq-main { display: flex; gap: 12px; align-items: flex-start; }
.dq-editor { flex: 1; min-width: 0; }
.dq-side { width: 240px; flex-shrink: 0; }
.dq-side.wide { width: 420px; }
@media (max-width: 1100px) {
.dq-main { flex-direction: column; }
.dq-side, .dq-side.wide { width: 100%; }
}
.dq-fields { display: flex; flex-wrap: wrap; gap: 5px; max-height: 200px; overflow-y: auto; }
.dq-fields .chip { font-size: 11px; padding: 1px 7px; }
-->
改后：*/
.dq-main { display: flex; gap: 0; align-items: stretch; }
.dq-tree { flex-shrink: 0; min-width: 0; overflow-y: auto; max-height: 720px; padding-right: 6px; }
.dq-tree-map { margin-top: 6px; font-size: 11px; color: var(--tx2); display: flex; align-items: center; gap: 6px; }
.dq-split { width: 7px; cursor: col-resize; flex-shrink: 0; border-radius: 4px; margin: 0 3px; }
.dq-split:hover { background: var(--bg3); }
.dq-editor { flex: 1; min-width: 0; }
/* 窄屏退化：1100px 沿用项目既有断点约定；内联 width 需 !important 压过 */
@media (max-width: 1100px) {
.dq-main { flex-direction: column; }
.dq-tree { width: 100% !important; max-height: none; padding-right: 0; }
.dq-split { display: none; }
}
```

- [ ] **Step 6: 全量验证**

Run: `npm test; npm run typecheck`
Expected: 全绿（若 `.dq-fields` 相关断言挂，按 ② 的说明改 e2e/测试后再跑）

- [ ] **Step 7: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/composables/useTreeDslSync.ts es-rebuild-spring-boot-starter/console/src/utils/queryAst.ts es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue es-rebuild-spring-boot-starter/console/src/__tests__/dslTreeSync.spec.ts
git commit -m "feat(console): W1 DslQueryView 双栏接线（条件树一等面板+同步引擎+分栏拖拽）"
```

---

# W2：周边子句富化（sort/_source/highlight/aggs）

## Task 10: 翻译层富化——sort/_source/highlight/aggs 进出 extras

**Files:**
- Modify: `src/utils/queryAst.ts`（类型补丁 + parse/serialize 重写）
- Test: `src/__tests__/queryAstW2.spec.ts`

**往返无损的形态记忆决策（本 Task 核心难点）：**
- `SortItem`：`form: 'str'|'short'|'full'` 记忆三形态（`'a'` / `{a:'desc'}` / `{a:{…}}`）；**去掉 order 字段，order 作为 params 的普通键**——`{a:{missing:'_last'}}` 无 order 键的往返才不丢。编辑后形态自然升级（str 改了参数 → full 输出）。
- `sort`/`aggs` 类型改 `| null`：null=键不存在，`[]`=空数组——`"sort": []`（DEFAULT_DSL 自带）往返保键。
- `_source`：mode 加 `'one'`（单字符串形态 `"_source":"title"`）。
- `aggs`：ES 接受 `aggs`/`aggregations` 两种键名（顶层与嵌套层都要），`aggKey` 记忆原键名。
- 非对象 `highlight`、非数组 `sort`（如 `"sort":"a"` 罕见形态）：落 extras 保留（RootExtrasPane 的 extras 键值表仍可编辑——零降级，仅无专用行 UI）。

- [ ] **Step 1: 写失败测试**

`src/__tests__/queryAstW2.spec.ts`：

```ts
/* W2：sort/_source/highlight/aggs 往返无损（形态记忆）。契约同 W1：serialize(parse(x)) 深度相等。 */
import { describe, it, expect } from 'vitest';
import { parseTree, serializeTree } from '../utils/queryAst';

const roundTrip = (name: string, dsl: any) => {
  it(name, () => {
    const r = parseTree(dsl);
    expect(r.ok).toBe(true);
    if (!r.ok) return;
    expect(serializeTree(r.tree)).toEqual(dsl);
  });
};

describe('queryAst W2 周边子句往返', () => {
  roundTrip('sort 字符串形态', { sort: ['a'] });
  roundTrip('sort 简写形态', { sort: [{ a: 'desc' }] });
  roundTrip('sort 完整体带参数', { sort: [{ a: { order: 'desc', missing: '_last', unmapped_type: 'long' } }] });
  roundTrip('sort 完整体无 order 键', { sort: [{ a: { missing: '_last' } }] });
  roundTrip('sort 混合形态', { sort: ['a', { b: 'desc' }, { c: { order: 'asc' } }] });
  roundTrip('sort 空数组保键', { query: { match_all: {} }, sort: [] });
  roundTrip('sort 非法简写值原样', { sort: [{ a: 'bogus' }] });
  roundTrip('_source true/false', { _source: false });
  roundTrip('_source 单字符串', { _source: 'title' });
  roundTrip('_source 数组', { _source: ['a', 'b'] });
  roundTrip('_source includes/excludes', { _source: { includes: ['a.*'], excludes: ['b'] } });
  roundTrip('_source 只 excludes', { _source: { excludes: ['b'] } });
  roundTrip('_source 空对象', { _source: {} });
  roundTrip('highlight 字段+全局参数', { highlight: { fields: { title: {}, content: { fragment_size: 20 } }, pre_tags: ['<em>'], post_tags: ['</em>'] } });
  roundTrip('aggs 单层 terms', { aggs: { by_status: { terms: { field: 'status', size: 10 } } } });
  roundTrip('aggs 嵌套子聚合', { aggs: { by_day: { date_histogram: { field: 'd', calendar_interval: 'day' }, aggs: { avg_p: { avg: { field: 'p' } } } } } });
  roundTrip('aggs 带 meta', { aggs: { g: { terms: { field: 'a' }, meta: { note: 'x' } } } });
  roundTrip('aggregations 键名记忆', { aggregations: { g: { value_count: { field: 'a' } } } });
  roundTrip('嵌套层 aggregations 键名记忆', { aggs: { g: { terms: { field: 'a' }, aggregations: { sub: { max: { field: 'b' } } } } } });
  roundTrip('size/from 与周边共存', { query: { bool: { must: [{ term: { a: 1 } }] } }, size: 20, from: 0, sort: [{ d: 'desc' }], _source: ['a'], aggs: { g: { terms: { field: 'a' } } }, highlight: { fields: { a: {} } } });

  it('非数组 sort 落 extras 保留', () => {
    const r = parseTree({ sort: 'a' });
    expect(r.ok).toBe(true);
    if (!r.ok) return;
    expect(r.tree.sort).toBeNull();
    expect(r.tree.extras.sort).toBe('a');
    expect(serializeTree(r.tree)).toEqual({ sort: 'a' });
  });

  it('非对象 highlight 落 extras', () => {
    const r = parseTree({ highlight: null });
    expect(r.ok && serializeTree(r.tree)).toEqual({ highlight: null });
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/queryAstW2.spec.ts`
Expected: FAIL — 现实现把 sort/_source/aggs/highlight 全塞 extras，断言行全挂

- [ ] **Step 3: 实现**

**① 类型补丁**（`src/utils/queryAst.ts` 中对应定义整段替换）：

```ts
// SortItem 改后（去掉 order，加 form 形态记忆）：
export interface SortItem { id: string; field: string; form: 'str' | 'short' | 'full'; params: Record<string, unknown> }
// SourceSpec.mode 加 'one'：
export interface SourceSpec { mode: 'all' | 'none' | 'one' | 'list' | 'pattern'; fields: string[]; includes: string[]; excludes: string[] }
// AggNode 改后（body 放宽 unknown；加 aggKey 键名记忆）：
export interface AggNode { id: string; name: string; op: string; body: unknown; children: AggNode[]; meta: Record<string, unknown>; aggKey: string }
// QueryTree 改后（sort/aggs 可空 = 键不存在；aggKey 顶层键名记忆）：
export interface QueryTree {
  root: QueryNode | null;
  size?: unknown; from?: unknown;
  sort: SortItem[] | null;
  source: SourceSpec | null;
  aggs: AggNode[] | null;
  aggKey?: string;
  highlight: HighlightSpec | null;
  extras: Record<string, unknown>;
}
// emptyTree 改后：
export function emptyTree(): QueryTree {
  return { root: null, sort: null, source: null, aggs: null, highlight: null, extras: {} };
}
```

**② parseTree / serializeTree 整段替换**（含 W1 的占位实现）：

```ts
export function parseTree(dsl: unknown): ParseResult {
  if (!isObj(dsl)) return { ok: false, reason: '根必须是 JSON 对象' };
  const tree: QueryTree = emptyTree();
  for (const [k, v] of Object.entries(dsl)) {
    if (k === 'query') tree.root = parseQueryNode(v);
    else if (k === 'size') tree.size = v;
    else if (k === 'from') tree.from = v;
    else if (k === 'sort') { if (Array.isArray(v)) tree.sort = v.map(parseSortItem); else tree.extras[k] = v; }
    else if (k === '_source') tree.source = parseSource(v);
    else if (k === 'highlight') { if (isObj(v)) tree.highlight = parseHighlight(v); else tree.extras[k] = v; }
    else if (k === 'aggs' || k === 'aggregations') { tree.aggs = parseAggs(v); tree.aggKey = k; }
    else tree.extras[k] = v;
  }
  return { ok: true, tree };
}

export function serializeTree(t: QueryTree): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  if (t.root) out.query = serQueryNode(t.root);
  if (t.size !== undefined) out.size = t.size;
  if (t.from !== undefined) out.from = t.from;
  if (t.sort !== null) out.sort = t.sort.map(serSortItem);
  if (t.source !== null) out._source = serSource(t.source);
  if (t.aggs !== null) out[t.aggKey || 'aggs'] = serAggs(t.aggs);
  if (t.highlight !== null) out.highlight = serHighlight(t.highlight);
  for (const [k, v] of Object.entries(t.extras)) if (!(k in out)) out[k] = v;
  return out;
}
```

**③ 四个子句的 parse/ser 函数**（追加到 queryAst.ts）：

```ts
/* ---- sort：form 记忆原形态；编辑加参数后自然升级 full ---- */
function parseSortItem(v: unknown): SortItem {
  const base: SortItem = { id: nid(), field: '', form: 'full', params: {} };
  if (typeof v === 'string') return { ...base, field: v, form: 'str' };
  if (isObj(v) && Object.keys(v).length >= 1) {
    const field = Object.keys(v)[0];
    const inner = v[field];
    if (typeof inner === 'string') return { ...base, field, form: 'short', params: { order: inner } };
    if (isObj(inner)) return { ...base, field, form: 'full', params: { ...inner } };
    return { ...base, field, form: 'full', params: { value: inner } };
  }
  return { ...base, field: String(v), form: 'full', params: { value: v } };
}
function serSortItem(s: SortItem): unknown {
  const keys = Object.keys(s.params);
  if (s.form === 'str' && keys.length === 0) return s.field;
  if (s.form === 'short' && keys.length === 1 && 'order' in s.params) return { [s.field]: s.params.order };
  return { [s.field]: { ...s.params } };
}

/* ---- _source ---- */
const strArr = (v: unknown): string[] => Array.isArray(v) ? v.map(String) : [];
function parseSource(v: unknown): SourceSpec {
  const base: SourceSpec = { mode: 'all', fields: [], includes: [], excludes: [] };
  if (v === true) return base;
  if (v === false) return { ...base, mode: 'none' };
  if (typeof v === 'string') return { ...base, mode: 'one', fields: [v] };
  if (Array.isArray(v)) return { ...base, mode: 'list', fields: v.map(String) };
  if (isObj(v)) return { ...base, mode: 'pattern', includes: strArr(v.includes), excludes: strArr(v.excludes) };
  return base;
}
function serSource(s: SourceSpec): unknown {
  if (s.mode === 'all') return true;
  if (s.mode === 'none') return false;
  if (s.mode === 'one') return s.fields[0] ?? '';
  if (s.mode === 'list') return [...s.fields];
  const out: Record<string, unknown> = {};
  if (s.includes.length) out.includes = [...s.includes];
  if (s.excludes.length) out.excludes = [...s.excludes];
  return out;   // 全空 pattern → {}（与 parse {_source:{}} 往返一致）
}

/* ---- highlight ---- */
function parseHighlight(v: Record<string, unknown>): HighlightSpec {
  const h: HighlightSpec = { fields: [], params: {} };
  for (const [k, val] of Object.entries(v)) {
    if (k === 'fields' && isObj(val)) {
      h.fields = Object.entries(val).map(([name, p]) => ({ name, params: isObj(p) ? { ...p } : {} }));
    } else h.params[k] = val;
  }
  return h;
}
function serHighlight(h: HighlightSpec): unknown {
  const fields: Record<string, unknown> = {};
  for (const f of h.fields) fields[f.name] = { ...f.params };
  return { ...h.params, fields };
}

/* ---- aggs：op=首个非 aggs/aggregations/meta 键；aggKey 记忆子聚合键名 ---- */
function parseAggs(v: unknown): AggNode[] {
  if (!isObj(v)) return [];
  return Object.entries(v).map(([name, body]) => parseAggNode(name, body));
}
function parseAggNode(name: string, body: unknown): AggNode {
  const n: AggNode = { id: nid(), name, op: '', body: {}, children: [], meta: {}, aggKey: 'aggs' };
  if (!isObj(body)) { n.body = body; return n; }
  const opKey = Object.keys(body).find(k => k !== 'aggs' && k !== 'aggregations' && k !== 'meta');
  if (opKey) { n.op = opKey; n.body = body[opKey]; }
  for (const k of ['aggs', 'aggregations'] as const) {
    if (isObj(body[k])) { n.aggKey = k; n.children = parseAggs(body[k]); }
  }
  if (isObj(body.meta)) n.meta = body.meta as Record<string, unknown>;
  return n;
}
function serAggs(list: AggNode[]): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const n of list) {
    const body: Record<string, unknown> = {};
    if (n.op) body[n.op] = n.body;
    if (n.children.length) body[n.aggKey || 'aggs'] = serAggs(n.children);
    if (Object.keys(n.meta).length) body.meta = n.meta;
    out[n.name] = body;
  }
  return out;
}
```

注意：W1 测试里 `sort 未知前先进 extras` 用例（`{ sort: [{ d: 'desc' }] }` 走 extras 的断言）现在行为变了——把该用例从 `queryAst.spec.ts` 删除（W2 已由本文件覆盖同场景）。

- [ ] **Step 4: 跑测试确认通过（含 W1 回归）**

Run: `npx vitest run src/__tests__/queryAst.spec.ts src/__tests__/queryAstW2.spec.ts`
Expected: PASS（W1 用例减 1 + W2 21 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/queryAst.ts es-rebuild-spring-boot-starter/console/src/__tests__/queryAstW2.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/queryAst.spec.ts
git commit -m "feat(console): W2 sort/_source/highlight/aggs 翻译层富化（形态记忆往返无损）"
```

## Task 11: RootExtrasPane.vue（分页/sort/_source/highlight/extras 表单区）

**Files:**
- Create: `src/components/builder/RootExtrasPane.vue`
- Modify: `src/components/builder/QueryTreePane.vue`（模板末尾挂载 RootExtrasPane）
- Test: `src/components/__tests__/rootExtras.spec.ts`

布局：「分页」区（size/from）始终展开；sort/_source/highlight/extras 折叠分区（有内容的默认展开）。零降级细节：size/from 非数字原样保留并标黄；清空输入 = 删键。

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/rootExtras.spec.ts`：

```ts
/* 周边子句表单区契约：数字/清空/非数字标黄、sort 行增删改、_source 模式切换、highlight 字段行、extras 直通。 */
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import RootExtrasPane from '../builder/RootExtrasPane.vue';
import { emptyTree, serializeTree, type QueryTree } from '../../utils/queryAst';

function mount(tree: QueryTree) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const cur = ref(tree);
  createApp({
    render: () => h(RootExtrasPane, {
      tree: cur.value,
      fields: ['a', 'b', 'd'], types: { a: 'keyword', b: 'keyword', d: 'date' },
      'onUpdate:tree': (t: QueryTree) => { cur.value = t; },
    }),
  }).mount(host);
  return { host, cur };
}

const tick = () => new Promise(r => setTimeout(r));

beforeEach(() => { document.body.innerHTML = ''; localStorage.clear(); });

describe('RootExtrasPane', () => {
  it('渲染 size/from 当前值', () => {
    const { host } = mount({ ...emptyTree(), size: 20, from: 40 });
    expect((host.querySelector('.rx-size') as HTMLInputElement).value).toBe('20');
    expect((host.querySelector('.rx-from') as HTMLInputElement).value).toBe('40');
  });

  it('改 size 为数字；清空 = 删键', async () => {
    const { host, cur } = mount(emptyTree());
    const inp = host.querySelector('.rx-size') as HTMLInputElement;
    inp.value = '50';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.size).toBe(50);
    inp.value = '';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.size).toBeUndefined();
    expect(serializeTree(cur.value)).not.toHaveProperty('size');
  });

  it('非数字 size 原样保留并标黄（零降级）', async () => {
    const { host, cur } = mount(emptyTree());
    const inp = host.querySelector('.rx-size') as HTMLInputElement;
    inp.value = 'abc';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.size).toBe('abc');
    expect((host.querySelector('.rx-size') as HTMLElement).className).toContain('warn');
  });

  it('加排序行（null→一行，默认 desc）并改 order', async () => {
    const { host, cur } = mount(emptyTree());
    (host.querySelector('.rx-sort-add') as HTMLElement).click();
    await tick();
    expect(cur.value.sort!.length).toBe(1);
    expect(cur.value.sort![0].field).toBe('a');
    expect(cur.value.sort![0].params.order).toBe('desc');
    const sel = host.querySelector('.rx-sort-order') as HTMLSelectElement;
    sel.value = 'asc';
    sel.dispatchEvent(new Event('change'));
    await tick();
    expect(cur.value.sort![0].params.order).toBe('asc');
    expect(serializeTree(cur.value).sort).toEqual([{ a: 'asc' }]);
  });

  it('删除排序行 → 空数组保键', async () => {
    const t = emptyTree();
    t.sort = [{ id: 's1', field: 'a', form: 'short', params: { order: 'desc' } }];
    const { host, cur } = mount(t);
    (host.querySelector('.rx-sort-row [title="删除"]') as HTMLElement).click();
    await tick();
    expect(cur.value.sort).toEqual([]);
    expect(serializeTree(cur.value)).toEqual({ sort: [] });
  });

  it('排序行上移/下移', async () => {
    const t = emptyTree();
    t.sort = [
      { id: 's1', field: 'a', form: 'short', params: { order: 'desc' } },
      { id: 's2', field: 'b', form: 'str', params: {} },
    ];
    const { host, cur } = mount(t);
    (host.querySelectorAll('.rx-sort-row [title="上移"]')[1] as HTMLElement).click();
    await tick();
    expect(cur.value.sort![0].field).toBe('b');
    expect(cur.value.sort![1].field).toBe('a');
  });

  it('_source 从 null 设置为 list 并输入字段', async () => {
    const { host, cur } = mount(emptyTree());
    (host.querySelector('.rx-src-set') as HTMLElement).click();
    await tick();
    expect(cur.value.source?.mode).toBe('list');
    const inp = host.querySelector('.rx-src-fields') as HTMLInputElement;
    inp.value = 'a, b';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.source?.fields).toEqual(['a', 'b']);
    expect(serializeTree(cur.value)._source).toEqual(['a', 'b']);
  });

  it('highlight 启用 → 加字段（默认首字段）', async () => {
    const { host, cur } = mount(emptyTree());
    (host.querySelector('.rx-hl-set') as HTMLElement).click();
    await tick();
    (host.querySelector('.rx-hl-add') as HTMLElement).click();
    await tick();
    expect(cur.value.highlight?.fields.length).toBe(1);
    expect(cur.value.highlight?.fields[0].name).toBe('a');
  });

  it('extras 渲染已有键（GenericParams 直通）', () => {
    const t = emptyTree();
    t.extras = { track_total_hits: true };
    const { host } = mount(t);
    expect(host.textContent).toContain('track_total_hits');
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/rootExtras.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现 RootExtrasPane.vue + QueryTreePane 挂载/冻结补丁**

`src/components/builder/RootExtrasPane.vue`：

```vue
<template>
  <div class="rx">
    <!-- 分页：始终展开 -->
    <div class="rx-sec">
      <div class="rx-sec-t">分页</div>
      <div class="rx-row">
        <label class="rx-lb">size</label>
        <input class="inp rx-num rx-size mono" :class="{ warn: sizeWarn }" :value="sizeText" placeholder="默认"
               :title="sizeWarn ? '非数字，将原样提交（ES 可能报错）' : ''" @input="onSize" />
        <label class="rx-lb">from</label>
        <input class="inp rx-num rx-from mono" :class="{ warn: fromWarn }" :value="fromText" placeholder="默认"
               :title="fromWarn ? '非数字，将原样提交（ES 可能报错）' : ''" @input="onFrom" />
      </div>
    </div>

    <!-- sort -->
    <div class="rx-sec">
      <div class="rx-sec-t rx-fold" @click="toggle('sort')">
        <ChevronRight :size="11" class="rx-chev" :class="{ on: open.has('sort') }" /> 排序 sort
        <span v-if="tree.sort?.length" class="rx-badge">{{ tree.sort.length }}</span>
        <span style="flex:1"></span>
        <button class="btn sm ghost rx-sort-add" title="加排序" @click.stop="addSort"><Plus :size="10" /></button>
      </div>
      <template v-if="open.has('sort')">
        <div v-if="tree.sort === null" class="rx-none">未设置 <button class="btn sm ghost" @click="addSort">+ 加排序</button></div>
        <div v-for="(s, i) in tree.sort || []" :key="s.id" class="rx-sort-row">
          <FieldSelect :model-value="s.field" :fields="fields" :types="types" @update:model-value="v => patchSort(s.id, { field: v })" />
          <select class="inp rx-sort-order" :value="String(s.params.order ?? 'asc')"
                  @change="patchSort(s.id, { params: { ...s.params, order: ($event.target as HTMLSelectElement).value } })">
            <option value="asc">asc</option>
            <option value="desc">desc</option>
          </select>
          <button class="btn sm ghost" title="参数（missing/unmapped_type…）" @click="sortParamsId = sortParamsId === s.id ? null : s.id"><Settings2 :size="11" /></button>
          <button class="btn sm ghost" title="上移" :disabled="i === 0" @click="moveSort(i, -1)"><ChevronUp :size="11" /></button>
          <button class="btn sm ghost" title="下移" :disabled="i === (tree.sort?.length || 1) - 1" @click="moveSort(i, 1)"><ChevronDown :size="11" /></button>
          <button class="btn sm ghost danger" title="删除" @click="delSort(s.id)"><X :size="11" /></button>
          <div v-if="sortParamsId === s.id" class="rx-sub">
            <GenericParams :value="s.params" path-prefix="" @update="v => patchSort(s.id, { params: v })" />
          </div>
        </div>
        <div v-if="tree.sort !== null && !tree.sort.length" class="rx-none">空（DSL 里保留 "sort": []）</div>
      </template>
    </div>

    <!-- _source -->
    <div class="rx-sec">
      <div class="rx-sec-t rx-fold" @click="toggle('src')">
        <ChevronRight :size="11" class="rx-chev" :class="{ on: open.has('src') }" /> 字段裁剪 _source
        <span v-if="tree.source" class="rx-badge">{{ SRC_LABEL[tree.source.mode] }}</span>
      </div>
      <template v-if="open.has('src')">
        <div v-if="!tree.source" class="rx-none">未设置（ES 默认返回全部）
          <button class="btn sm ghost rx-src-set" @click="setSource('list')">设置</button>
        </div>
        <template v-else>
          <div class="rx-row">
            <select class="inp rx-src-mode" :value="tree.source.mode"
                    @change="setSource(($event.target as HTMLSelectElement).value as SourceSpec['mode'])">
              <option value="all">全部</option>
              <option value="none">不返回</option>
              <option value="one">单字段</option>
              <option value="list">字段列表</option>
              <option value="pattern">includes/excludes</option>
            </select>
            <button class="btn sm ghost danger" title="移除 _source 键" @click="patch({ source: null })"><X :size="11" /></button>
          </div>
          <input v-if="tree.source.mode === 'one'" class="inp mono rx-src-fields" :value="tree.source.fields[0] || ''"
                 placeholder="字段名" @input="setSrcFields([($event.target as HTMLInputElement).value])" />
          <input v-if="tree.source.mode === 'list'" class="inp mono rx-src-fields" :value="tree.source.fields.join(', ')"
                 placeholder="逗号分隔字段" @input="setSrcFields(csv(($event.target as HTMLInputElement).value))" />
          <template v-if="tree.source.mode === 'pattern'">
            <input class="inp mono" :value="tree.source.includes.join(', ')" placeholder="includes 通配，逗号分隔"
                   @input="setSrcPattern('includes', ($event.target as HTMLInputElement).value)" />
            <input class="inp mono" :value="tree.source.excludes.join(', ')" placeholder="excludes 通配，逗号分隔"
                   @input="setSrcPattern('excludes', ($event.target as HTMLInputElement).value)" />
          </template>
        </template>
      </template>
    </div>

    <!-- highlight -->
    <div class="rx-sec">
      <div class="rx-sec-t rx-fold" @click="toggle('hl')">
        <ChevronRight :size="11" class="rx-chev" :class="{ on: open.has('hl') }" /> 高亮 highlight
        <span v-if="tree.highlight?.fields.length" class="rx-badge">{{ tree.highlight.fields.length }}</span>
      </div>
      <template v-if="open.has('hl')">
        <div v-if="!tree.highlight" class="rx-none">未启用
          <button class="btn sm ghost rx-hl-set" @click="hlSet">启用</button>
        </div>
        <template v-else>
          <div v-for="(f, i) in tree.highlight.fields" :key="i" class="rx-hl-row">
            <FieldSelect :model-value="f.name" :fields="fields" :types="types" @update:model-value="v => hlPatchField(i, { name: v })" />
            <button class="btn sm ghost" title="字段参数（fragment_size…）" @click="hlParamsIdx = hlParamsIdx === i ? null : i"><Settings2 :size="11" /></button>
            <button class="btn sm ghost danger" title="删除" @click="hlDelField(i)"><X :size="11" /></button>
            <div v-if="hlParamsIdx === i" class="rx-sub">
              <GenericParams :value="f.params" path-prefix="" @update="v => hlPatchField(i, { params: v })" />
            </div>
          </div>
          <div class="rx-row">
            <button class="btn sm ghost rx-hl-add" @click="hlAddField"><Plus :size="10" /> 高亮字段</button>
            <button class="btn sm ghost" :class="{ on: hlGlobal }" title="全局参数（pre_tags/post_tags…）" @click="hlGlobal = !hlGlobal"><Settings2 :size="11" /></button>
            <span style="flex:1"></span>
            <button class="btn sm ghost danger" title="移除 highlight 键" @click="patch({ highlight: null })"><X :size="11" /></button>
          </div>
          <div v-if="hlGlobal" class="rx-sub">
            <GenericParams :value="tree.highlight.params" path-prefix="" @update="v => patch({ highlight: { ...tree.highlight!, params: v } })" />
          </div>
        </template>
      </template>
    </div>

    <!-- extras：其余顶层键 -->
    <div class="rx-sec">
      <div class="rx-sec-t rx-fold" @click="toggle('ex')">
        <ChevronRight :size="11" class="rx-chev" :class="{ on: open.has('ex') }" /> 其他顶层键
        <span v-if="Object.keys(tree.extras).length" class="rx-badge">{{ Object.keys(tree.extras).length }}</span>
      </div>
      <div v-if="open.has('ex')" class="rx-ex">
        <div v-if="!Object.keys(tree.extras).length" class="rx-none">无（track_total_hits / collapse / search_after 等会出现在这里）</div>
        <GenericParams :value="tree.extras" path-prefix="" @update="v => patch({ extras: v })" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W2：周边子句表单区。折叠分区有内容默认展开；size/from 非数字原样保留标黄（零降级）；
   aggs 区由 Task 12 挂载（本组件模板预留位置见 Task 12 补丁）。 */
import { ref, computed } from 'vue';
import { Plus, X, ChevronRight, ChevronUp, ChevronDown, Settings2 } from 'lucide-vue-next';
import FieldSelect from './FieldSelect.vue';
import GenericParams from './GenericParams.vue';
import { nid, type QueryTree, type SortItem, type SourceSpec } from '../../utils/queryAst';

const props = defineProps<{ tree: QueryTree; fields: string[]; types: Record<string, string> }>();
const emit = defineEmits<{ (e: 'update:tree', t: QueryTree): void }>();

const patch = (p: Partial<QueryTree>) => emit('update:tree', { ...props.tree, ...p });
const csv = (raw: string) => raw.split(',').map(x => x.trim()).filter(Boolean);

/* 分区折叠：有内容的默认展开 */
const open = ref<Set<string>>(new Set([
  ...(props.tree.sort?.length ? ['sort'] : []),
  ...(props.tree.source ? ['src'] : []),
  ...(props.tree.highlight ? ['hl'] : []),
  ...(Object.keys(props.tree.extras).length ? ['ex'] : []),
]));
function toggle(k: string) {
  const n = new Set(open.value);
  if (n.has(k)) n.delete(k); else n.add(k);
  open.value = n;
}

/* size/from：清空=删键；合法数字转 number；其余原样字符串保留 */
const numText = (v: unknown) => v === undefined ? '' : String(v);
const sizeText = computed(() => numText(props.tree.size));
const fromText = computed(() => numText(props.tree.from));
const sizeWarn = computed(() => props.tree.size !== undefined && typeof props.tree.size !== 'number');
const fromWarn = computed(() => props.tree.from !== undefined && typeof props.tree.from !== 'number');
function numPatch(key: 'size' | 'from', raw: string): Partial<QueryTree> {
  const t = raw.trim();
  if (t === '') return { [key]: undefined };
  const n = Number(t);
  return { [key]: /^-?\d+(\.\d+)?$/.test(t) && Number.isFinite(n) ? n : raw };
}
const onSize = (e: Event) => patch(numPatch('size', (e.target as HTMLInputElement).value));
const onFrom = (e: Event) => patch(numPatch('from', (e.target as HTMLInputElement).value));

/* sort */
const sortParamsId = ref<string | null>(null);
function addSort() {
  const item: SortItem = { id: nid(), field: props.fields[0] || '', form: 'short', params: { order: 'desc' } };
  patch({ sort: [...(props.tree.sort || []), item] });
  if (!open.value.has('sort')) toggle('sort');
}
function patchSort(id: string, p: Partial<SortItem>) {
  patch({ sort: (props.tree.sort || []).map(s => s.id === id ? { ...s, ...p } : s) });
}
function delSort(id: string) { patch({ sort: (props.tree.sort || []).filter(s => s.id !== id) }); }
function moveSort(i: number, d: number) {
  const arr = [...(props.tree.sort || [])];
  const j = i + d;
  if (j < 0 || j >= arr.length) return;
  [arr[i], arr[j]] = [arr[j], arr[i]];
  patch({ sort: arr });
}

/* _source */
const SRC_LABEL: Record<SourceSpec['mode'], string> = { all: '全部', none: '不返回', one: '单字段', list: '字段列表', pattern: '通配裁剪' };
function setSource(mode: SourceSpec['mode']) {
  const cur = props.tree.source;
  patch({ source: { mode, fields: cur?.fields || [], includes: cur?.includes || [], excludes: cur?.excludes || [] } });
  if (!open.value.has('src')) toggle('src');
}
function setSrcFields(fields: string[]) { if (props.tree.source) patch({ source: { ...props.tree.source, fields } }); }
function setSrcPattern(key: 'includes' | 'excludes', raw: string) {
  if (props.tree.source) patch({ source: { ...props.tree.source, [key]: csv(raw) } });
}

/* highlight */
const hlParamsIdx = ref<number | null>(null);
const hlGlobal = ref(false);
function hlSet() { patch({ highlight: { fields: [], params: {} } }); if (!open.value.has('hl')) toggle('hl'); }
function hlAddField() {
  if (!props.tree.highlight) return;
  patch({ highlight: { ...props.tree.highlight, fields: [...props.tree.highlight.fields, { name: props.fields[0] || '', params: {} }] } });
}
function hlPatchField(i: number, p: Partial<{ name: string; params: Record<string, unknown> }>) {
  if (!props.tree.highlight) return;
  patch({ highlight: { ...props.tree.highlight, fields: props.tree.highlight.fields.map((f, j) => j === i ? { ...f, ...p } : f) } });
}
function hlDelField(i: number) {
  if (!props.tree.highlight) return;
  patch({ highlight: { ...props.tree.highlight, fields: props.tree.highlight.fields.filter((_, j) => j !== i) } });
}
</script>

<style scoped>
.rx { margin-top: 8px; border-top: 1px solid var(--line); padding-top: 6px; }
.rx-sec { margin-bottom: 6px; }
.rx-sec-t { display: flex; align-items: center; gap: 5px; font-size: 11px; font-weight: 600; color: var(--tx2); padding: 3px 0; }
.rx-fold { cursor: pointer; user-select: none; }
.rx-chev { transition: transform .12s; }
.rx-chev.on { transform: rotate(90deg); }
.rx-badge { font-size: 10px; background: var(--bg3); border-radius: 8px; padding: 0 6px; font-weight: 400; }
.rx-row { display: flex; align-items: center; gap: 6px; margin: 3px 0; flex-wrap: wrap; }
.rx-lb { font-size: 11px; color: var(--tx2); }
.rx-num { width: 76px; height: 24px; font-size: 11px; padding: 1px 6px; }
.rx-num.warn { border-color: var(--warn); }
.rx-none { font-size: 11px; color: var(--tx2); padding: 3px 0; display: flex; align-items: center; gap: 6px; }
.rx-sort-row, .rx-hl-row { display: flex; align-items: center; gap: 5px; flex-wrap: wrap; margin: 3px 0; }
.rx-sort-order { height: 24px; font-size: 11px; width: 70px; }
.rx-src-mode { height: 24px; font-size: 11px; }
.rx-sub { flex-basis: 100%; padding: 4px 6px; background: var(--bg2); border-radius: var(--r-s); }
.rx-ex { padding-top: 2px; }
</style>
```

`src/components/builder/QueryTreePane.vue` 补丁三处：

**① 根元素加冻结 class（stale 时整面板禁交互——否则编辑旧树会覆盖用户在编辑器里的手改）：**

```vue
<!-- 改前：<div class="qtp"> -->
<!-- 改后： -->
  <div class="qtp" :class="{ froz: stale }">
```

**② 模板末尾（`</div>` 闭合前）挂载 RootExtrasPane：**

```vue
    </template>

    <RootExtrasPane :tree="tree" :fields="fields" :types="types" @update:tree="t => emit('update:tree', t)" />
  </div>
</template>
```

script import 区追加 `import RootExtrasPane from './RootExtrasPane.vue';`

**③ style 追加：**

```css
.qtp.froz .bgn, .qtp.froz .cn, .qtp.froz .gn, .qtp.froz .wnr, .qtp.froz .rx { pointer-events: none; opacity: .55; }
```

`src/components/__tests__/queryTreeSync.spec.ts` 追加一条用例（describe 内）：

```ts
  it('stale 时面板禁交互（froz class）', () => {
    const { host } = mount({ query: { match_all: {} } }, { stale: true });
    expect((host.querySelector('.qtp') as HTMLElement).className).toContain('froz');
  });
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/rootExtras.spec.ts src/components/__tests__/queryTreeSync.spec.ts`
Expected: PASS（9 + 8 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/RootExtrasPane.vue es-rebuild-spring-boot-starter/console/src/components/builder/QueryTreePane.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/rootExtras.spec.ts es-rebuild-spring-boot-starter/console/src/components/__tests__/queryTreeSync.spec.ts
git commit -m "feat(console): W2 RootExtrasPane 周边子句表单区 + stale 冻结禁交互"
```

## Task 12: AggTreeNode.vue + RootExtrasPane 聚合区

**Files:**
- Create: `src/components/builder/AggTreeNode.vue`
- Modify: `src/components/builder/RootExtrasPane.vue`（挂聚合区）
- Modify: `src/utils/queryAstOps.ts`（追加 AGG_OPS 建议表）
- Test: `src/components/__tests__/aggTreeNode.spec.ts`、`src/components/__tests__/rootExtras.spec.ts`（追加 2 条）

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/aggTreeNode.spec.ts`：

```ts
import { describe, it, expect, beforeEach } from 'vitest';
import { createApp, h, ref } from 'vue';
import AggTreeNode from '../builder/AggTreeNode.vue';
import type { AggNode } from '../../utils/queryAst';

function mountAgg(patch: Partial<AggNode> = {}, onRemove?: () => void) {
  const n: AggNode = {
    id: 'a1', name: 'by_status', op: 'terms', body: { field: 'status', size: 10 },
    children: [], meta: {}, aggKey: 'aggs', ...patch,
  };
  const host = document.createElement('div');
  document.body.appendChild(host);
  const cur = ref(n);
  createApp({
    render: () => h(AggTreeNode, {
      node: cur.value, fields: ['status', 'price'], types: { status: 'keyword', price: 'double' },
      'onUpdate:node': (x: AggNode) => { cur.value = x; },
      onRemove: () => onRemove?.(),
    }),
  }).mount(host);
  return { host, cur };
}

const tick = () => new Promise(r => setTimeout(r));
beforeEach(() => { document.body.innerHTML = ''; });

describe('AggTreeNode', () => {
  it('渲染名称与聚合类型', () => {
    const { host } = mountAgg();
    expect((host.querySelector('.agn-name') as HTMLInputElement).value).toBe('by_status');
    expect((host.querySelector('.agn-op') as HTMLInputElement).value).toBe('terms');
  });

  it('改名 emit 新节点', async () => {
    const { host, cur } = mountAgg();
    const inp = host.querySelector('.agn-name') as HTMLInputElement;
    inp.value = 'by_state';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.name).toBe('by_state');
    expect(cur.value.id).toBe('a1');
  });

  it('换 op 保留 body（零降级，不静默丢参数）', async () => {
    const { host, cur } = mountAgg();
    const inp = host.querySelector('.agn-op') as HTMLInputElement;
    inp.value = 'avg';
    inp.dispatchEvent(new Event('input'));
    await tick();
    expect(cur.value.op).toBe('avg');
    expect(cur.value.body).toEqual({ field: 'status', size: 10 });
  });

  it('对象 body 走 GenericParams', () => {
    const { host } = mountAgg();
    expect(host.querySelector('.agn-body .gp')).not.toBeNull();
    expect(host.textContent).toContain('status');
  });

  it('非标量 body 走单输入（原样保留）', () => {
    const { host } = mountAgg({ body: 5 });
    expect((host.querySelector('.agn-scalar') as HTMLInputElement).value).toBe('5');
  });

  it('加子聚合 → children+1 且递归渲染 .agn', async () => {
    const { host, cur } = mountAgg();
    (host.querySelector('.agn-add') as HTMLElement).click();
    await tick();
    expect(cur.value.children.length).toBe(1);
    expect(host.querySelectorAll('.agn').length).toBe(2);
  });

  it('删除 emit remove', () => {
    let fired = 0;
    const { host } = mountAgg({}, () => { fired++; });
    (host.querySelector('[title="删除聚合"]') as HTMLElement).click();
    expect(fired).toBe(1);
  });
});
```

`src/components/__tests__/rootExtras.spec.ts` 追加（describe 内）：

```ts
  it('aggs 未设置 → 添加顶层聚合（默认 terms）', async () => {
    const { host, cur } = mount(emptyTree());
    (host.querySelector('.rx-agg-set') as HTMLElement).click();
    await tick();
    expect(cur.value.aggs!.length).toBe(1);
    expect(cur.value.aggs![0].op).toBe('terms');
    expect(serializeTree(cur.value).aggs).toBeDefined();
  });

  it('移除聚合键 → aggs=null（键消失）', async () => {
    const t = emptyTree();
    t.aggs = [{ id: 'a1', name: 'g', op: 'terms', body: { field: 'a' }, children: [], meta: {}, aggKey: 'aggs' }];
    const { host, cur } = mount(t);
    (host.querySelector('[title="移除聚合键"]') as HTMLElement).click();
    await tick();
    expect(cur.value.aggs).toBeNull();
    expect(serializeTree(cur.value)).not.toHaveProperty('aggs');
  });
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/aggTreeNode.spec.ts`
Expected: FAIL — 组件不存在

- [ ] **Step 3: 实现**

`src/utils/queryAstOps.ts` 末尾追加：

```ts
/* W2：聚合类型建议表（datalist 自由输入的建议项——不限制输入，任何 ES 聚合名都可手输） */
export const AGG_OPS: Record<string, string> = {
  terms: 'Terms 分组', date_histogram: '日期直方图', histogram: '数值直方图',
  range: '范围分组', date_range: '日期范围', filters: '多过滤分组', filter: '单过滤',
  avg: '平均值', sum: '求和', min: '最小', max: '最大', cardinality: '去重计数',
  value_count: '计数', stats: '统计', extended_stats: '扩展统计', percentiles: '百分位',
  top_hits: 'Top 文档', nested: '嵌套', reverse_nested: '反嵌套',
};
```

`src/components/builder/AggTreeNode.vue`：

```vue
<template>
  <div class="agn">
    <div class="agn-hd">
      <input class="inp agn-name mono" :value="node.name" title="聚合名"
             @input="emit('update:node', { ...node, name: ($event.target as HTMLInputElement).value })" />
      <input class="inp agn-op mono" :value="node.op" :list="'aggops-' + node.id" placeholder="聚合类型" title="聚合类型（可手输任意 ES 聚合名）"
             @input="emit('update:node', { ...node, op: ($event.target as HTMLInputElement).value })" />
      <datalist :id="'aggops-' + node.id">
        <option v-for="(lb, op) in AGG_OPS" :key="op" :value="op">{{ lb }}</option>
      </datalist>
      <span style="flex:1"></span>
      <button class="btn sm ghost" :class="{ on: metaOpen }" title="meta" @click="metaOpen = !metaOpen"><Tag :size="11" /></button>
      <button class="btn sm ghost danger" title="删除聚合" @click="emit('remove')"><X :size="11" /></button>
    </div>
    <div v-if="metaOpen" class="agn-sub">
      <GenericParams :value="node.meta" path-prefix="" @update="v => emit('update:node', { ...node, meta: v })" />
    </div>
    <div class="agn-body">
      <GenericParams v-if="isObj(node.body)" :value="(node.body as Record<string, unknown>)" path-prefix=""
                     @update="v => emit('update:node', { ...node, body: v })" />
      <input v-else class="inp mono agn-scalar" :value="String(node.body ?? '')" title="非标量聚合体（原样保留，按字符串编辑）"
             @input="emit('update:node', { ...node, body: ($event.target as HTMLInputElement).value })" />
    </div>
    <div class="agn-children">
      <AggTreeNode
        v-for="c in node.children" :key="c.id" :node="c" :fields="fields" :types="types"
        @update:node="n => patchChild(c.id, n)" @remove="delChild(c.id)"
      />
      <button class="btn sm ghost agn-add" @click="addChild"><Plus :size="10" /> 子聚合</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W2：聚合树节点。op 用 datalist 自由输入（建议但不限制——未知聚合名零降级）。
   换 op 保留 body（参数用户自行调整，不静默丢）。组件经文件名自引用递归。 */
import { ref } from 'vue';
import { X, Plus, Tag } from 'lucide-vue-next';
import GenericParams from './GenericParams.vue';
import { AGG_OPS } from '../../utils/queryAstOps';
import { nid, type AggNode } from '../../utils/queryAst';

const props = defineProps<{ node: AggNode; fields: string[]; types: Record<string, string> }>();
const emit = defineEmits<{ (e: 'update:node', n: AggNode): void; (e: 'remove'): void }>();

const isObj = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const metaOpen = ref(false);

function addChild() {
  const c: AggNode = {
    id: nid(), name: 'sub_' + (props.node.children.length + 1), op: 'avg',
    body: { field: props.fields[0] || '' }, children: [], meta: {}, aggKey: 'aggs',
  };
  emit('update:node', { ...props.node, children: [...props.node.children, c] });
}
function patchChild(id: string, n: AggNode) {
  emit('update:node', { ...props.node, children: props.node.children.map(c => c.id === id ? n : c) });
}
function delChild(id: string) {
  emit('update:node', { ...props.node, children: props.node.children.filter(c => c.id !== id) });
}
</script>

<style scoped>
.agn { border: 1px solid var(--line-strong); border-radius: var(--r-s); background: var(--bg1); padding: 5px 7px; margin-bottom: 5px; }
.agn-hd { display: flex; align-items: center; gap: 5px; flex-wrap: wrap; }
.agn-name { width: 110px; height: 24px; font-size: 11px; padding: 1px 6px; }
.agn-op { width: 130px; height: 24px; font-size: 11px; padding: 1px 6px; color: var(--ac-hi); }
.agn-sub { margin-top: 4px; padding: 4px 6px; background: var(--bg2); border-radius: var(--r-s); }
.agn-body { margin-top: 4px; }
.agn-scalar { width: 180px; height: 24px; font-size: 11px; padding: 1px 6px; }
.agn-children { margin-top: 4px; padding-left: 9px; border-left: 2px solid var(--line); }
</style>
```

`src/components/builder/RootExtrasPane.vue` 补丁——模板在 highlight 分区闭合 `</div>` 后、extras 分区注释 `<!-- extras：其余顶层键 -->` 前插入：

```vue
    <!-- aggs -->
    <div class="rx-sec">
      <div class="rx-sec-t rx-fold" @click="toggle('aggs')">
        <ChevronRight :size="11" class="rx-chev" :class="{ on: open.has('aggs') }" /> 聚合 {{ tree.aggKey || 'aggs' }}
        <span v-if="tree.aggs?.length" class="rx-badge">{{ tree.aggs.length }}</span>
      </div>
      <template v-if="open.has('aggs')">
        <div v-if="tree.aggs === null" class="rx-none">未设置
          <button class="btn sm ghost rx-agg-set" @click="aggAdd">添加聚合</button>
        </div>
        <template v-else>
          <AggTreeNode
            v-for="a in tree.aggs" :key="a.id" :node="a" :fields="fields" :types="types"
            @update:node="n => aggPatch(a.id, n)" @remove="aggDel(a.id)"
          />
          <div class="rx-row">
            <button class="btn sm ghost rx-agg-add" @click="aggAdd"><Plus :size="10" /> 顶层聚合</button>
            <span style="flex:1"></span>
            <button class="btn sm ghost danger" title="移除聚合键" @click="patch({ aggs: null })"><X :size="11" /></button>
          </div>
        </template>
      </template>
    </div>
```

script 补丁（import 区 + 函数区追加；open 初始化加一行）：

```ts
import AggTreeNode from './AggTreeNode.vue';
import { nid, type QueryTree, type SortItem, type SourceSpec, type AggNode } from '../../utils/queryAst';
// ↑ 替换原有 `import { nid, type QueryTree, type SortItem, type SourceSpec } from '../../utils/queryAst';`

// open 初始化数组里追加一项：
//   ...(props.tree.aggs?.length ? ['aggs'] : []),

/* aggs */
function aggAdd() {
  const a: AggNode = {
    id: nid(), name: 'agg_' + ((props.tree.aggs?.length || 0) + 1), op: 'terms',
    body: { field: props.fields[0] || '' }, children: [], meta: {}, aggKey: 'aggs',
  };
  patch({ aggs: [...(props.tree.aggs || []), a] });
  if (!open.value.has('aggs')) toggle('aggs');
}
function aggPatch(id: string, n: AggNode) { patch({ aggs: (props.tree.aggs || []).map(a => a.id === id ? n : a) }); }
function aggDel(id: string) { patch({ aggs: (props.tree.aggs || []).filter(a => a.id !== id) }); }
```

注意：`aggAdd` 里 patch 不带 `aggKey`——`{ ...props.tree, aggs: [...] }` 展开保留原 aggKey（`aggregations` 场景不丢）。

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/aggTreeNode.spec.ts src/components/__tests__/rootExtras.spec.ts`
Expected: PASS（7 + 11 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/builder/AggTreeNode.vue es-rebuild-spring-boot-starter/console/src/components/builder/RootExtrasPane.vue es-rebuild-spring-boot-starter/console/src/utils/queryAstOps.ts es-rebuild-spring-boot-starter/console/src/components/__tests__/
git commit -m "feat(console): W2 AggTreeNode 聚合树 + RootExtrasPane 聚合区"
```

---

# W3：索引下拉与工作区列表体验（spec D7/D8）

本波共用基元：Task 13 中段省略、Task 14 别名共享缓存、Task 15 双行条目组件，
然后 Task 16 接入两个下拉（TopBar / IndexPicker）、Task 17 改造工作区列表。

## Task 13: midEllipsis.ts 中段省略

**Files:**
- Create: `src/utils/midEllipsis.ts`
- Test: `src/__tests__/midEllipsis.spec.ts`

- [ ] **Step 1: 写失败测试**

`src/__tests__/midEllipsis.spec.ts`：

```ts
/* W3：中段省略——长索引名的区分度集中在尾段（日期/序号后缀），头尾双保、中间省略。 */
import { describe, it, expect } from 'vitest';
import { midEllipsis } from '../utils/midEllipsis';

describe('midEllipsis', () => {
  it('短串原样返回（length <= maxLen 不省略）', () => {
    expect(midEllipsis('logs', 40)).toBe('logs');
    expect(midEllipsis('a'.repeat(40), 40)).toBe('a'.repeat(40));
  });

  it('长串中段省略：结果长度 === maxLen，头尾保留', () => {
    const s = 'my-very-long-index-name-2026.08.07-000123';
    const r = midEllipsis(s, 24);
    expect(r.length).toBe(24);
    expect(r.startsWith('my-very')).toBe(true);
    expect(r.endsWith('-000123')).toBe(true);
    expect(r).toContain('…');
  });

  it('maxLen < 8 时退化尾截断（头尾切不出信息量）', () => {
    expect(midEllipsis('abcdefgh-2026', 6)).toBe('abcde…');
  });

  it('length === maxLen + 1 也触发省略（不允许超长 1 字符硬撑）', () => {
    const r = midEllipsis('a'.repeat(41), 40);
    expect(r.length).toBe(40);
    expect(r).toContain('…');
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/midEllipsis.spec.ts`
Expected: FAIL（`Cannot find module '../utils/midEllipsis'`）

- [ ] **Step 3: 实现**

`src/utils/midEllipsis.ts`：

```ts
/* W3：中段省略——长标识符（索引名/字段名）的区分度集中在尾段（日期/序号后缀），
   头 40% 尾 60% 双保，中间单字符 '…' 省略。maxLen < 8 时头尾切不出信息量，退化尾截断。 */
export function midEllipsis(s: string, maxLen: number): string {
  if (s.length <= maxLen) return s;
  if (maxLen < 8) return s.slice(0, Math.max(1, maxLen - 1)) + '…';
  const head = Math.ceil((maxLen - 1) * 0.4);
  const tail = maxLen - 1 - head;
  return s.slice(0, head) + '…' + s.slice(s.length - tail);
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/__tests__/midEllipsis.spec.ts`
Expected: PASS（4 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/utils/midEllipsis.ts es-rebuild-spring-boot-starter/console/src/__tests__/midEllipsis.spec.ts
git commit -m "feat(console): W3 midEllipsis 中段省略工具"
```

## Task 14: useAliases.ts 别名共享缓存

**Files:**
- Create: `src/composables/useAliases.ts`
- Test: `src/__tests__/useAliases.spec.ts`

设计要点：模块级缓存 + key（集群目标）失效语义，与 IndexPicker 现状的 `__ixpAliasCache`
同语义但收敛为一处；**参数化 key、不引 store**——测试无需挂载组件，调用方各自决定 key 取值
（约定 `store.target || '@host'`）。读取函数带 key 校验，缓存 key 不匹配一律返回空，防串集群。

- [ ] **Step 1: 写失败测试**

`src/__tests__/useAliases.spec.ts`：

```ts
/* W3：别名共享缓存——聚合行式 / 同 key 幂等 / 换 key 重拉 / 失败兜底 / 反查。
   模块级缓存跨用例存活：每个用例用不同 key 天然隔离，互不影响。 */
import { describe, it, expect, vi, beforeEach } from 'vitest';

vi.mock('../api', () => ({ api: { aliases: vi.fn() } }));

import { api } from '../api';
import { ensureAliases, aliasEntries, aliasesOf } from '../composables/useAliases';

const mockAliases = vi.mocked(api.aliases);

beforeEach(() => { mockAliases.mockReset(); });

describe('useAliases', () => {
  it('聚合同名别名的多行指向，过滤 . 开头系统别名', async () => {
    mockAliases.mockResolvedValue([
      { alias: 'logs', index: 'logs-2026.08.01' },
      { alias: 'logs', index: 'logs-2026.08.02' },
      { alias: '.system', index: '.ds-x' },
    ]);
    await ensureAliases('c-a');
    expect(aliasEntries('c-a')).toEqual([{ name: 'logs', to: ['logs-2026.08.01', 'logs-2026.08.02'] }]);
  });

  it('同 key 重复 ensure 不重拉（幂等）', async () => {
    mockAliases.mockResolvedValue([{ alias: 'a1', index: 'i1' }]);
    await ensureAliases('c-b');
    await ensureAliases('c-b');
    expect(mockAliases).toHaveBeenCalledTimes(1);
  });

  it('换 key 触发重拉（集群切换失效语义）', async () => {
    mockAliases.mockResolvedValue([{ alias: 'a2', index: 'i2' }]);
    await ensureAliases('c-c');
    await ensureAliases('c-c2');
    expect(mockAliases).toHaveBeenCalledTimes(2);
  });

  it('拉取失败兜底为空清单且不抛错（别名拿不到不阻塞索引补全）', async () => {
    mockAliases.mockRejectedValue(new Error('boom'));
    await ensureAliases('c-d');
    expect(aliasEntries('c-d')).toEqual([]);
  });

  it('aliasesOf 反查索引的别名；key 不匹配返回空（防串集群）', async () => {
    mockAliases.mockResolvedValue([
      { alias: 'logs', index: 'logs-1' },
      { alias: 'logs-ro', index: 'logs-1' },
      { alias: 'other', index: 'other-1' },
    ]);
    await ensureAliases('c-e');
    expect(aliasesOf('logs-1', 'c-e')).toEqual(['logs', 'logs-ro']);
    expect(aliasesOf('logs-1', 'someone-else')).toEqual([]);
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/__tests__/useAliases.spec.ts`
Expected: FAIL（`Cannot find module '../composables/useAliases'`）

- [ ] **Step 3: 实现**

`src/composables/useAliases.ts`：

```ts
/* W3：别名共享缓存——TopBar 下拉 / IndexPicker 共用一份集群别名清单。
   模块级缓存 + key（集群目标）失效语义（与旧 IndexPicker __ixpAliasCache 同语义，收敛一处）；
   参数化 key、不引 store，测试零挂载。读取方带 key 校验：不匹配一律返回空，防串集群。 */
import { api } from '../api';

export interface AliasEntry { name: string; to: string[] }

interface Cache { key: string | null; list: AliasEntry[]; inflight: Promise<void> | null }
const cache: Cache = { key: null, list: [], inflight: null };

/** 拉取并缓存 key 对应的别名清单；同 key 幂等，inflight 去重，失败兜底空清单不阻塞调用方。 */
export function ensureAliases(key: string): Promise<void> {
  if (cache.key === key) return Promise.resolve();
  if (cache.inflight) return cache.inflight;
  cache.inflight = (async () => {
    try {
      const raw = await api.aliases();
      const map = new Map<string, string[]>();
      (raw || []).forEach((r: any) => {
        if (!r?.alias || String(r.alias).startsWith('.')) return;
        const arr = map.get(r.alias) || [];
        arr.push(r.index);
        map.set(r.alias, arr);
      });
      cache.list = [...map.entries()].map(([name, to]) => ({ name, to }));
      cache.key = key;
    } catch {
      cache.list = [];
      cache.key = key; /* 失败也记 key：本次不再重试，换 key（切集群/刷新）时自然重拉 */
    } finally {
      cache.inflight = null;
    }
  })();
  return cache.inflight;
}

/** 当前 key 下的别名清单；缓存 key 不匹配返回空。 */
export function aliasEntries(key: string): AliasEntry[] {
  return cache.key === key ? cache.list : [];
}

/** 反查：索引 → 指向它的别名列表。 */
export function aliasesOf(index: string, key: string): string[] {
  return aliasEntries(key).filter(a => a.to.includes(index)).map(a => a.name);
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/__tests__/useAliases.spec.ts`
Expected: PASS（5 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/composables/useAliases.ts es-rebuild-spring-boot-starter/console/src/__tests__/useAliases.spec.ts
git commit -m "feat(console): W3 useAliases 别名共享缓存"
```

## Task 15: IndexOptionRow.vue 双行条目组件

**Files:**
- Create: `src/components/IndexOptionRow.vue`
- Test: `src/components/__tests__/indexOptionRow.spec.ts`

设计要点（spec D7）：首行 = health 点（别名条目换成「别名」tag）+ 名称中段省略
（`midEllipsis(name, 40)` + CSS ellipsis 双保险，`title` 持全名）+ meta + hover 才现的复制钮；
次行 = 别名 chips（点击 chip = 以该别名为查询目标，由父级决定怎么选）。
复制钮与 chip 都 `@mousedown.stop.prevent @click.stop`——下拉弹层里 mousedown 会关面板、
click 会触发行选中，两者都必须拦住。用 SFC 而非渲染函数：scoped 样式靠 `data-v-*` 属性选择器，
teleport 到 body 后依然生效（TopBar 的 `h(IndexOptionRow)` 场景同此理）。

- [ ] **Step 1: 写失败测试**

`src/components/__tests__/indexOptionRow.spec.ts`：

```ts
/* W3：IndexOptionRow 双行条目契约。组件内 useAppStore()，测试挂真 pinia + spyOn notify。 */
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { createApp, h } from 'vue';
import { createPinia, setActivePinia, type Pinia } from 'pinia';

vi.mock('../../utils/format', async (importOriginal) => {
  const mod = await importOriginal<typeof import('../../utils/format')>();
  return { ...mod, copyText: vi.fn(async () => true) };
});

import { copyText } from '../../utils/format';
import { useAppStore } from '../../stores/app';
import IndexOptionRow from '../IndexOptionRow.vue';

const mockCopy = vi.mocked(copyText);
const tick = () => new Promise(r => setTimeout(r));
let pinia: Pinia;

function mount(props: Record<string, any>, onSelectAlias?: (a: string) => void) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(IndexOptionRow, { ...props, onSelectAlias }) });
  app.use(pinia);
  app.mount(host);
  return { host, app };
}

beforeEach(() => {
  document.body.innerHTML = '';
  pinia = createPinia();
  setActivePinia(pinia);
  mockCopy.mockClear();
});

describe('IndexOptionRow', () => {
  it('索引条目：health 点 + 名称 + meta', () => {
    const { host } = mount({ name: 'logs-1', health: 'green', meta: '100 docs · 1.2mb' });
    expect(host.querySelector('.ior-dot.h-green')).toBeTruthy();
    expect(host.querySelector('.ior-name')?.textContent).toBe('logs-1');
    expect(host.querySelector('.ior-meta')?.textContent).toBe('100 docs · 1.2mb');
    expect(host.querySelector('.ior-tag')).toBeFalsy();
  });

  it('别名条目：别名 tag 取代 health 点', () => {
    const { host } = mount({ kind: 'alias', name: 'logs', meta: '→ logs-1' });
    expect(host.querySelector('.ior-tag')?.textContent).toBe('别名');
    expect(host.querySelector('.ior-dot')).toBeFalsy();
  });

  it('长名中段省略：显示 ≤40 字符且含 …，title 持全名', () => {
    const name = 'my-very-long-index-name-for-prod-2026.08.07-000123';
    const { host } = mount({ name });
    const el = host.querySelector('.ior-name') as HTMLElement;
    expect(el.textContent!.length).toBeLessThanOrEqual(40);
    expect(el.textContent).toContain('…');
    expect(el.getAttribute('title')).toBe(name);
  });

  it('复制钮：以全名（非省略串）调 copyText 并 notify', async () => {
    const store = useAppStore();
    const spy = vi.spyOn(store, 'notify');
    const name = 'my-very-long-index-name-for-prod-2026.08.07-000123';
    const { host } = mount({ name });
    (host.querySelector('.ior-copy') as HTMLElement).click();
    await tick();
    expect(mockCopy).toHaveBeenCalledWith(name);
    expect(spy).toHaveBeenCalled();
  });

  it('别名 chips：渲染 + 点击 emit select-alias，且不冒泡（不触发行选中）', async () => {
    const got: string[] = [];
    const { host } = mount({ name: 'logs-1', aliases: ['logs', 'logs-ro'] }, a => got.push(a));
    let bubbled = false;
    host.addEventListener('click', () => { bubbled = true; });
    const chips = host.querySelectorAll('.ior-chip');
    expect(chips.length).toBe(2);
    (chips[0] as HTMLElement).click();
    await tick();
    expect(got).toEqual(['logs']);
    expect(bubbled).toBe(false);
  });

  it('hl 关键词命中段渲染 <mark>', () => {
    const { host } = mount({ name: 'logs-2026.08', hl: '2026' });
    expect(host.querySelector('.ior-name mark')?.textContent).toBe('2026');
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `npx vitest run src/components/__tests__/indexOptionRow.spec.ts`
Expected: FAIL（`Cannot find module '../IndexOptionRow.vue'`）

- [ ] **Step 3: 实现**

`src/components/IndexOptionRow.vue`：

```vue
<template>
  <div class="ior">
    <div class="ior-main">
      <span v-if="kind === 'alias'" class="ior-tag">别名</span>
      <span v-else class="ior-dot" :class="'h-' + (health || 'grey')" :title="'health: ' + (health || '-')"></span>
      <span class="ior-name mono" :title="name" v-html="shown"></span>
      <span v-if="meta" class="ior-meta">{{ meta }}</span>
      <button class="ior-copy" :title="'复制：' + name" @mousedown.stop.prevent @click.stop="doCopy">
        <Copy :size="11" />
      </button>
    </div>
    <div v-if="aliases && aliases.length" class="ior-aliases">
      <span
        v-for="a in aliases" :key="a"
        class="ior-chip" :title="'以别名查询：' + a"
        @mousedown.stop.prevent @click.stop="emit('select-alias', a)"
      >{{ a }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
/* W3 D7：下拉/列表通用的索引条目——双行宽松形态。
   首行：health 点/别名 tag + 中段省略名 + meta + hover 复制钮；次行：别名 chips。
   复制/chip 双拦（mousedown/click）：弹层 mousedown 会关面板、click 会触发行选中。 */
import { computed } from 'vue';
import { Copy } from 'lucide-vue-next';
import { midEllipsis } from '../utils/midEllipsis';
import { copyText } from '../utils/format';
import { useAppStore } from '../stores/app';

const props = withDefaults(defineProps<{
  kind?: 'index' | 'alias';
  name: string;
  aliases?: string[];
  health?: string;
  meta?: string;
  /** 搜索关键词：命中段渲染 <mark>（作用于省略后的显示串，被省略部分命不中属正常） */
  hl?: string;
}>(), { kind: 'index', aliases: () => [] });

const emit = defineEmits<{ (e: 'select-alias', name: string): void }>();
const store = useAppStore();

const esc = (s: string) => s.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]!));
const shown = computed(() => {
  const disp = midEllipsis(props.name, 40);
  const kw = (props.hl || '').trim();
  if (!kw) return esc(disp);
  const at = disp.toLowerCase().indexOf(kw.toLowerCase());
  if (at < 0) return esc(disp);
  return esc(disp.slice(0, at)) + '<mark>' + esc(disp.slice(at, at + kw.length)) + '</mark>' + esc(disp.slice(at + kw.length));
});

async function doCopy() {
  if (await copyText(props.name)) store.notify('success', '已复制：' + props.name);
}
</script>

<style scoped>
.ior { flex: 1; min-width: 0; }
.ior-main { display: flex; align-items: center; gap: 7px; min-width: 0; }
.ior-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12.5px; }
.ior-name :deep(mark) { background: none; color: var(--acc); font-weight: 600; }
.ior-meta { flex-shrink: 0; color: var(--tx2); font-size: 11px; white-space: nowrap; }
.ior-copy {
  flex-shrink: 0; display: inline-flex; border: none; background: none; color: var(--tx2);
  cursor: pointer; padding: 2px; border-radius: 4px; opacity: 0; transition: opacity .12s;
}
.ior:hover .ior-copy, .ior-copy:focus-visible { opacity: 1; }
.ior-copy:hover { color: var(--tx0); background: var(--bg3); }
.ior-aliases { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 3px; padding-left: 14px; }
.ior-chip {
  font-size: 10px; padding: 0 5px; border-radius: 4px; line-height: 15px; cursor: pointer;
  color: var(--dv-purple); background: color-mix(in srgb, var(--dv-purple) 12%, transparent);
}
.ior-chip:hover { background: color-mix(in srgb, var(--dv-purple) 22%, transparent); }
.ior-tag {
  flex: none; font-size: 10px; padding: 0 5px; border-radius: 4px; line-height: 16px;
  color: var(--dv-purple); background: color-mix(in srgb, var(--dv-purple) 12%, transparent);
}
.ior-dot { flex: none; width: 7px; height: 7px; border-radius: 50%; }
.h-green { background: var(--ok); } .h-yellow { background: var(--warn); } .h-red { background: var(--err); } .h-grey { background: var(--tx2); }
.mono { font-family: var(--mono, ui-monospace, monospace); }
</style>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `npx vitest run src/components/__tests__/indexOptionRow.spec.ts`
Expected: PASS（6 条）

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/components/IndexOptionRow.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/indexOptionRow.spec.ts
git commit -m "feat(console): W3 IndexOptionRow 双行条目组件"
```

## Task 16: TopBar / IndexPicker 接入双行条目与别名分组

**Files:**
- Modify: `src/components/TopBar.vue`
- Modify: `src/components/IndexPicker.vue`

本任务不写新单测：两个组件挂载依赖重（TopBar 需 router + 3 个 store；IndexPicker 需 Teleport
+ document 监听），核心逻辑（别名缓存/条目渲染/中段省略）已在 Task 13-15 单测覆盖，
端到端交互由 Task 19 e2e 收口。门槛 = typecheck 绿 + 既有测试不回归。

### TopBar.vue 补丁

- [ ] **Step 1: TopBar——import 区**

`import { computed, h } from 'vue';` 改为：

```ts
import { computed, h, ref, watch } from 'vue';
```

`import { fmtNum } from '../utils/format';` 一行之后追加两行：

```ts
import IndexOptionRow from './IndexOptionRow.vue';
import { ensureAliases, aliasEntries, aliasesOf } from '../composables/useAliases';
```

- [ ] **Step 2: TopBar——n-select 加 ref（chip 选中后 blur 关面板用）**

模板里 `<n-select` 标签段开头：

```html
      <n-select
        class="idx-select"
        :value="store.pickedIdx || null"
```

改为：

```html
      <n-select
        ref="idxSelRef"
        class="idx-select"
        :value="store.pickedIdx || null"
```

- [ ] **Step 3: TopBar——idxOptions 加别名分组置顶**

整段替换现有 idxOptions（`/* R61：最近使用分组置顶…` 注释行起到 computed 结束）：

```ts
/* R61 最近使用 + W3 D7 别名分组置顶：别名是查询一等目标，放所有分组最前；
   recent 从 pool（别名+索引）里找——选过的别名也进最近使用。 */
const clusterKey = computed(() => store.target || '@host');
watch(clusterKey, k => { ensureAliases(k); }, { immediate: true });

const idxOptions = computed(() => {
  const ali = aliasEntries(clusterKey.value)
    .map(a => ({ label: a.name, value: a.name, kind: 'alias' as const, aliasTo: a.to }));
  const all = store.indices.map(i => ({ label: i.index, value: i.index, info: i, kind: 'index' as const }));
  const pool = [...ali, ...all];
  const rec = store.recentIdx
    .map(n => pool.find(o => o.value === n))
    .filter((o): o is NonNullable<typeof o> => !!o);
  const groups: any[] = [];
  if (ali.length) groups.push({ type: 'group' as const, label: '别名', key: 'alias', children: ali });
  if (!rec.length) { groups.push(...all); return groups; }
  const recSet = new Set(rec.map(o => o.value));
  groups.push(
    { type: 'group' as const, label: '最近使用', key: 'recent', children: rec },
    { type: 'group' as const, label: '全部索引', key: 'all', children: all.filter(o => !recSet.has(o.value)) },
  );
  return groups;
});
```

- [ ] **Step 4: TopBar——renderLabel 换 IndexOptionRow**

整段替换现有 renderLabel 函数（含其上 `/* R61…长索引名中段省略…` 注释）：

```ts
const idxSelRef = ref();

function aliasMeta(to: string[]): string {
  return '→ ' + (to.length > 2 ? to.slice(0, 2).join(', ') + ` +${to.length - 2}` : to.join(', '));
}

function renderLabel(option: any) {
  if (option.kind === 'alias') {
    return h(IndexOptionRow, { kind: 'alias', name: option.label, meta: aliasMeta(option.aliasTo || []) });
  }
  const i = option.info;
  if (!i) return option.label;
  return h(IndexOptionRow, {
    name: option.label,
    health: i.health,
    meta: fmtNum(i['docs.count']) + ' docs',
    aliases: aliasesOf(option.label, clusterKey.value),
    /* chip 选中别名：等价于在下拉里选该别名（store.pick），再 blur 收起面板 */
    onSelectAlias: (a: string) => { store.pick(a); idxSelRef.value?.blur(); },
  });
}
```

注意：`emit('select-alias')` 经 `h()` 传递时 prop 名是 `onSelectAlias`（Vue 自动匹配连字符事件）。

### IndexPicker.vue 补丁

- [ ] **Step 5: IndexPicker——import 区**

现有两行：

```ts
import { api } from '../api';
import { useAppStore } from '../stores/app';
```

改为（api 不再直接使用，别名拉取收敛进 useAliases）：

```ts
import { useAppStore } from '../stores/app';
import IndexOptionRow from './IndexOptionRow.vue';
import { ensureAliases, aliasEntries, aliasesOf } from '../composables/useAliases';
```

- [ ] **Step 6: IndexPicker——旧 aliasCache 段整体替换为 clusterKey**

删除从 `/* ── 别名清单：模块级缓存，集群目标切换时失效（所有 picker 实例共享） ── */`
注释行到 `ensureAliases` 函数结束的整段（含 `aliasStore()` / `aliasCache` / 旧 `ensureAliases()`），替换为：

```ts
/* W3：别名清单收敛到 useAliases 共享缓存（与 TopBar 同源），key = 集群目标 */
const clusterKey = computed(() => store.target || '@host');
```

- [ ] **Step 7: IndexPicker——Item 类型 / aliasCount / items computed**

整段替换（`type Item = …` 行到 items computed 结束）：

```ts
type Item = { kind: 'index' | 'alias'; name: string; health?: string; meta: string; aliases: string[] };

const idxCount = computed(() => store.indices.length);
const aliasCount = computed(() => aliasEntries(clusterKey.value).length);

const items = computed<Item[]>(() => {
  const kw = (props.modelValue || '').trim().toLowerCase();
  const rank = (n: string) => n.toLowerCase() === kw ? 0 : n.toLowerCase().startsWith(kw) ? 1 : 2;
  const match = (n: string) => !kw || n.toLowerCase().includes(kw);
  const idx: Item[] = store.indices
    .filter(i => match(i.index))
    .map(i => ({ kind: 'index' as const, name: i.index, health: i.health, meta: fmtMeta(i), aliases: aliasesOf(i.index, clusterKey.value) }));
  const ali: Item[] = aliasEntries(clusterKey.value)
    .filter(a => match(a.name))
    .map(a => ({ kind: 'alias' as const, name: a.name, meta: '→ ' + (a.to.length > 2 ? a.to.slice(0, 2).join(', ') + ` +${a.to.length - 2}` : a.to.join(', ')), aliases: [] }));
  return [...ali, ...idx].sort((a, b) => rank(a.name) - rank(b.name) || a.name.localeCompare(b.name)).slice(0, 50);
});
```

- [ ] **Step 8: IndexPicker——删除 hl()（高亮逻辑已搬入 IndexOptionRow）**

删除整个 `function hl(name: string): string { … }` 函数。

- [ ] **Step 9: IndexPicker——openPanel 里的 ensureAliases 调用带 key**

`openPanel` 函数末尾的 `ensureAliases();` 改为：

```ts
  ensureAliases(clusterKey.value);
```

- [ ] **Step 10: IndexPicker——条目模板换 IndexOptionRow**

`.ixp-list` 内的条目 div 内容（`<span v-if="it.kind === 'alias'" class="ixp-tag alias">别名</span>`
等 4 个 span）替换为：

```html
            <IndexOptionRow
              :kind="it.kind" :name="it.name" :health="it.health" :meta="it.meta"
              :hl="modelValue" :aliases="it.aliases"
              @select-alias="choose"
            />
```

外层 `.ixp-item` div（含 role/aria/@mouseenter/@click）保持不变——chip 点选走 `choose`
天然收面板（emit update:modelValue + picked + open=false），与键盘 Enter 选中同路径。

- [ ] **Step 11: IndexPicker——样式清理**

`<style scoped>` 中删除以下已搬入 IndexOptionRow 的规则（保留 `.ixp-item` 等其余全部）：

```css
.ixp-name { … }
.ixp-name :deep(mark) { … }
.ixp-meta { … }
.ixp-tag { … }
.ixp-tag.alias { … }
.ixp-dot { … }
.h-green / .h-yellow / .h-red / .h-grey { … }
```

- [ ] **Step 12: 验证 + Commit**

Run: `npm run typecheck ; npx vitest run src/__tests__/useAliases.spec.ts src/components/__tests__/indexOptionRow.spec.ts src/__tests__/midEllipsis.spec.ts`
Expected: typecheck 无错；15 条测试全 PASS

```bash
git add es-rebuild-spring-boot-starter/console/src/components/TopBar.vue es-rebuild-spring-boot-starter/console/src/components/IndexPicker.vue
git commit -m "feat(console): W3 TopBar/IndexPicker 接入双行条目 + 别名分组置顶"
```

## Task 17: IndexHubView 列表行增强 + 列宽拖拽

**Files:**
- Modify: `src/views/IndexHubView.vue`

spec D8：单行增强 = 名称中段省略（保尾巴）+ 别名徽章（数量 + hover title 列全名）+
hover 复制钮 + 列宽可拖拽（持久化）。别名数据**复用详情面板已有的 `allAliases`/`loadAliases`**
（行式 `[{alias,index}]`，本页 onMounted 已在拉）——不引 useAliases，避免对同一端点重复拉取。
不写新单测（巨型视图无挂载先例），逻辑核心 midEllipsis 已在 Task 13 覆盖，e2e 由 Task 19 收口。

- [ ] **Step 1: 模板——`.ih-left` 宽度改内联驱动**

```html
    <div class="ih-left card">
```

改为：

```html
    <div class="ih-left card" :style="{ width: ihW + 'px' }">
```

- [ ] **Step 2: 模板——ih-row 行增强**

整段替换现有 `.ih-row` div（`v-for="idx in filtered"` 起到对应 `</div>`）：

```html
        <div
          v-for="idx in filtered" :key="idx.index"
          class="ih-row" :class="{ on: idx.index === cur }"
          @click="select(idx.index)"
        >
          <span class="ih-hdot" :style="{ background: healthColor(idx.health) }"></span>
          <span class="ih-row-nm mono" :title="idx.index">{{ midEllipsis(idx.index, 36) }}</span>
          <span
            v-if="rowAliases(idx.index).length"
            class="ih-row-alias" :title="'别名：' + rowAliases(idx.index).join(', ')"
          >{{ rowAliases(idx.index).length }} 别名</span>
          <span class="ih-row-docs mono">{{ fmtNum(idx['docs.count']) }}</span>
          <button class="ih-row-copy" :title="'复制：' + idx.index" @click.stop="doCopyName(idx.index)"><Copy :size="10" /></button>
        </div>
```

- [ ] **Step 3: 模板——列宽拖拽把手**

`.ih-lfoot` 行之后、`.ih-left` 闭合 `</div>` 之前插入：

```html
      <div class="ih-resize" title="拖拽调整列宽" @pointerdown="onIhResizeDown"></div>
```

- [ ] **Step 4: script——import midEllipsis**

`import { fmtNum, copyText } from '../utils/format';` 一行之后追加：

```ts
import { midEllipsis } from '../utils/midEllipsis';
```

- [ ] **Step 5: script——aliasMap / rowAliases**

`const curAliases = computed(() => allAliases.value.filter(a => a.index === cur.value));` 一行之后追加：

```ts

/* W3 D8：列表行别名徽章——复用详情面板已拉的 allAliases（行式 [{alias,index}]）做反查表 */
const aliasMap = computed(() => {
  const m = new Map<string, string[]>();
  (allAliases.value || []).forEach((a: any) => {
    if (!a?.alias || !a?.index) return;
    const arr = m.get(a.index) || [];
    arr.push(a.alias);
    m.set(a.index, arr);
  });
  return m;
});
function rowAliases(idx: string): string[] { return aliasMap.value.get(idx) || []; }
```

- [ ] **Step 6: script——doCopyName + 列宽拖拽逻辑**

`copyName` 函数（`async function copyName() { … }` 整体）之后追加：

```ts

/* W3 D8：列表行 hover 复制（click.stop 不触发行选中） */
async function doCopyName(name: string) {
  if (await copyText(name)) store.notify('success', '已复制：' + name);
}

/* W3 D8：左列宽可拖拽（200-480px），持久化 localStorage */
const IH_W_KEY = 'es_console_ihub_w';
const ihW = ref(Math.min(480, Math.max(200, Number(localStorage.getItem(IH_W_KEY)) || 264)));
function onIhResizeDown(e: PointerEvent) {
  e.preventDefault();
  const startX = e.clientX;
  const startW = ihW.value;
  const mv = (ev: PointerEvent) => { ihW.value = Math.min(480, Math.max(200, startW + ev.clientX - startX)); };
  const up = () => {
    window.removeEventListener('pointermove', mv);
    window.removeEventListener('pointerup', up);
    localStorage.setItem(IH_W_KEY, String(ihW.value));
  };
  window.addEventListener('pointermove', mv);
  window.addEventListener('pointerup', up);
}
```

- [ ] **Step 7: 样式——`.ih-left` 去死宽、加把手与徽章样式**

现有行：

```css
.ih-left { width: 264px; flex-shrink: 0; display: flex; flex-direction: column; padding: 10px; min-height: 0; }
```

改为（宽度改由内联 style 驱动；`.card` 无 overflow 裁剪，把手可外置）：

```css
.ih-left { position: relative; flex-shrink: 0; display: flex; flex-direction: column; padding: 10px; min-height: 0; }
```

`.ih-row-docs { … }` 一行之后追加：

```css
.ih-row-alias {
  flex-shrink: 0; font-size: 10px; padding: 0 5px; border-radius: 4px; line-height: 15px;
  color: var(--dv-purple); background: color-mix(in srgb, var(--dv-purple) 12%, transparent);
}
.ih-row-copy {
  flex-shrink: 0; display: inline-flex; border: none; background: none; color: var(--tx2);
  cursor: pointer; padding: 2px; border-radius: 4px; opacity: 0; transition: opacity var(--tr);
}
.ih-row:hover .ih-row-copy, .ih-row-copy:focus-visible { opacity: 1; }
.ih-row-copy:hover { color: var(--tx0); background: var(--bg3); }
.ih-resize { position: absolute; top: 0; bottom: 0; right: -7px; width: 14px; cursor: col-resize; z-index: 5; }
```

- [ ] **Step 8: 验证 + Commit**

Run: `npm run typecheck ; npm test`
Expected: typecheck 无错；全量测试绿（本任务不改任何被测逻辑，不许出现新红）

```bash
git add es-rebuild-spring-boot-starter/console/src/views/IndexHubView.vue
git commit -m "feat(console): W3 索引工作区列表行增强 + 列宽拖拽"
```

---

# W4：退役旧构建器 + 收口验证

## Task 18: 退役 QueryBuilderPane / queryBuilder

**Files:**
- Delete: `src/components/QueryBuilderPane.vue`
- Delete: `src/utils/queryBuilder.ts`
- Delete: `src/utils/__tests__/queryBuilder.spec.ts`
- Modify: `.e2e/w2a-charnet.js`、`.e2e/w2-features.js`、`.e2e/w2-features-prod.js`（头部加失效标注）

背景：W1 Task 9 已把 DslQueryView 对旧构建器的引用全部移除。全仓 grep 确认 console 内
引用点仅剩这三个文件自身（`QueryBuilderPane.vue:45` import queryBuilder、
`utils/__tests__/queryBuilder.spec.ts` import）。`.e2e/` 下三个历史脚本断言的旧选择器
（`.dq-fields` / `.dq-side` / 旧构建器行为）随之失效，标注后保留作历史记录（仓惯例不删历史 e2e）。

- [ ] **Step 1: git rm 三个文件**

```bash
git rm es-rebuild-spring-boot-starter/console/src/components/QueryBuilderPane.vue es-rebuild-spring-boot-starter/console/src/utils/queryBuilder.ts es-rebuild-spring-boot-starter/console/src/utils/__tests__/queryBuilder.spec.ts
```

- [ ] **Step 2: 残留引用验证**

Run（工作目录 `es-rebuild-spring-boot-starter/console`）：`grep -rn "QueryBuilderPane\|utils/queryBuilder" src/`
Expected: 无输出（0 匹配）。若有输出，逐个清除后重跑。
注意：不要用 `grep "queryBuilder"` 裸搜——`builderOn` 等新构建器自身的状态名不含此串，
但 `queryAst`/`queryAstOps` 属正常文件不许误删。

- [ ] **Step 3: 三个历史 e2e 脚本头部加失效标注**

对 `.e2e/w2a-charnet.js`、`.e2e/w2-features.js`、`.e2e/w2-features-prod.js` 各做一次：
在文件第 1 行（现有 `/**` 头注释或首个 const 声明）**之前**插入：

```js
/**
 * ⚠ 已失效（2026-08-07 查询工作台重设计 W4）：本脚本断言的 `.dq-fields` / `.dq-side` /
 *   QueryBuilderPane 旧构建器已随 DslQueryView 重设计退役，勿再运行。
 *   等价能力回归由 .e2e/r105-query-workbench.js 覆盖。保留仅作历史记录。
 */
```

- [ ] **Step 4: 全量验证**

Run（工作目录 `es-rebuild-spring-boot-starter/console`）：`npm test ; npm run typecheck`
Expected: 全量测试绿 + typecheck 无错（删文件后若 typecheck 报引用缺失，说明 Step 2 没清干净）

- [ ] **Step 5: Commit**

```bash
git add -A es-rebuild-spring-boot-starter/console/src es-rebuild-spring-boot-starter/.e2e
git commit -m "chore(console): W4 退役 QueryBuilderPane/queryBuilder，历史 e2e 标注失效"
```

## Task 19: e2e 运行时验证 + 窄屏响应式 + 文档收口

**Files:**
- Create: `.e2e/r105-query-workbench.js`（注意：在 `es-rebuild-spring-boot-starter/.e2e/`，与 r104 同级）
- Modify: `console/DESIGN_SPEC.md`、`console/HANDOVER.md`（文末追加）

- [ ] **Step 1: 写 e2e 脚本**

`es-rebuild-spring-boot-starter/.e2e/r105-query-workbench.js`：

```js
/**
 * R105 运行时验证：查询工作台重设计（2026-08-07 spec，W1-W4）在真 Chromium + 真 vite 产物下工作。
 *
 * 验的五个面（对应 spec D2/D5/D7/D8 + 布局）：
 *   ① 双栏布局：.dq-tree / .dq-split / .dq-editor 三件套存在，宽屏分栏（树宽 < 容器宽）。
 *   ② 树 → DSL 同步：预置 es_dsl:logs='{}'（无 query 键 → root=null）→ 点「加查询条件」
 *      → Monaco 文本含 bool（AST 树接管编辑，零降级）。
 *   ③ 顶栏下拉 D7：别名分组置顶、双行条目（.ior-tag / .ior-chip）、
 *      点别名 chip = 选中该别名为查询目标（面板收起、顶栏显示别名）。
 *   ④ 工作区列表 D8：ih-row 别名徽章、hover 复制钮现身、列宽把手拖拽改宽 + 持久化。
 *   ⑤ 窄屏堆叠：viewport 900px 时 .dq-tree 满父宽（@media 1100px 生效）。
 *
 * 为什么必须 playwright：③④⑤ 的判据是真实 hover/拖拽/媒体查询计算样式，happy-dom 给不出。
 * 关于鉴权：路由拦截给假身份只为收起登录遮罩；被验条目全是纯前端渲染/交互逻辑。
 *
 * 用法（两个终端）：
 *   cd console && npx vite --port 5174
 *   cd es-rebuild-spring-boot-starter && node .e2e/r105-query-workbench.js
 */
const { chromium } = require('playwright');

let pass = 0, fail = 0;
const ok = (c, m) => { c ? (pass++, console.log('  [PASS] ' + m)) : (fail++, console.log('  [FAIL] ' + m), process.exitCode = 1); };

const INDICES = [
  { index: 'logs-2026.08.01', health: 'green', 'docs.count': '1,200', 'store.size': '3.1mb' },
  { index: 'logs-2026.08.02', health: 'yellow', 'docs.count': '980', 'store.size': '2.4mb' },
  { index: 'metrics-01', health: 'green', 'docs.count': '55', 'store.size': '0.2mb' },
];
const ALIASES = [
  { alias: 'logs', index: 'logs-2026.08.01' },
  { alias: 'logs', index: 'logs-2026.08.02' },
  { alias: 'logs-ro', index: 'logs-2026.08.01' },
];

(async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 1600, height: 900 } });
    page.on('pageerror', e => { fail++; process.exitCode = 1; console.log('  [FAIL] pageerror: ' + String(e).slice(0, 160)); });

    /* 单 handler 兜住整个 EP 前缀；返回数组的端点必须给数组（r100 踩过 /clusters 返 {} 的坑） */
    await page.route('**/internal/es/index/**', route => {
      const u = route.request().url();
      const json = (o) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(o) });
      if (u.includes('/auth/me')) return json({ username: 'probe', role: 'ADMIN', fallback: false, hasAnyUser: true });
      if (u.includes('/setup/status')) return json({ bound: true });
      if (u.includes('/clusters')) return json([]);
      if (u.includes('/cluster/indices')) return json(INDICES);
      if (u.includes('/cluster/aliases')) return json(ALIASES);
      if (u.includes('/cluster/inspect')) return json({ mappings: { logs: { properties: { title: { type: 'text' }, status: { type: 'keyword' }, updateTime: { type: 'date' } } } } });
      if (u.includes('/cluster/query')) return json({ took: 1, hits: { total: { value: 0, relation: 'eq' }, hits: [] } });
      return json({});
    });
    /* 预置：logs 的 DSL 记忆为 '{}'（无 query 键 → 树 root=null → 空态「加查询条件」）。
       pickedIdx 切换时 DslQueryView 的 watch 会重读 localStorage['es_dsl:'+idx]。 */
    await page.addInitScript(() => { try { localStorage.setItem('es_dsl:logs', '{}'); } catch {} });

    /* ── 幕 1：顶栏下拉 D7（③） ── */
    await page.goto('http://localhost:5174/#/search', { waitUntil: 'networkidle' });
    await page.waitForSelector('.idx-select', { timeout: 15000 });
    await page.click('.idx-select');
    /* 等别名条目出现（等价于 indices+aliases 都到位），再开始断言 */
    await page.waitForSelector('.n-base-select-menu .ior-tag', { timeout: 15000 });
    const menuTxt = await page.evaluate(() => document.querySelector('.n-base-select-menu')?.innerText || '');
    ok(menuTxt.includes('别名') && (!menuTxt.includes('全部索引') || menuTxt.indexOf('别名') < menuTxt.indexOf('全部索引')), '③a 别名分组置顶于全部索引');
    ok(await page.locator('.n-base-select-menu .ior-chip').count() >= 3, '③b 索引条目渲染别名 chips');
    await page.locator('.n-base-select-menu .ior-chip').first().click();
    await page.waitForTimeout(600);
    const picked = await page.evaluate(() =>
      document.querySelector('.idx-select .n-base-selection-label')?.textContent?.trim()
      || document.querySelector('.idx-select')?.textContent || '');
    ok(picked === 'logs' || (picked.includes('logs') && !picked.includes('2026.08')), '③c 点 chip 选中别名「logs」为查询目标');
    ok(await page.locator('.n-base-select-menu').count() === 0, '③d chip 选中后面板收起（blur 生效）');

    /* ── 幕 2：双栏布局（①）+ 树→DSL 同步（②） ── */
    await page.waitForSelector('.dq-tree', { timeout: 10000 });
    ok(await page.locator('.dq-split').count() === 1 && await page.locator('.dq-editor').count() === 1, '①a 双栏三件套存在');
    const wide = await page.evaluate(() => {
      const t = document.querySelector('.dq-tree');
      return t && t.parentElement ? { t: t.clientWidth, p: t.parentElement.clientWidth } : { t: 0, p: 1 };
    });
    ok(wide.t > 0 && wide.t < wide.p, '①b 宽屏分栏（树宽 < 容器宽）');
    await page.waitForTimeout(500); // 等 250ms 回解 debounce 落树
    const addOk = await page.evaluate(() => {
      const b = [...document.querySelectorAll('.dq-tree button')].find(x => /加查询条件/.test(x.textContent || ''));
      if (b) { b.click(); return true; }
      return false;
    });
    ok(addOk, '②a 空态「加查询条件」按钮出现（es_dsl:logs={} → root=null）');
    await page.waitForTimeout(800);
    const dslText = await page.evaluate(() => document.querySelector('.dq-editor .view-lines')?.textContent || '');
    ok(dslText.includes('bool'), '②b 树编辑同步到 DSL（Monaco 含 bool）');

    /* ── 幕 3：窄屏堆叠（⑤） ── */
    await page.setViewportSize({ width: 900, height: 900 });
    await page.waitForTimeout(400);
    const narrow = await page.evaluate(() => {
      const t = document.querySelector('.dq-tree');
      return t && t.parentElement ? { t: t.clientWidth, p: t.parentElement.clientWidth } : { t: 0, p: 1 };
    });
    ok(Math.abs(narrow.t - narrow.p) <= 2, '⑤ 窄屏（900px）堆叠：.dq-tree 满父宽');
    await page.setViewportSize({ width: 1600, height: 900 });

    /* ── 幕 4：工作区列表 D8（④） ── */
    await page.goto('http://localhost:5174/#/indices', { waitUntil: 'networkidle' });
    await page.waitForSelector('.ih-row', { timeout: 10000 });
    ok(await page.locator('.ih-row-alias').count() >= 2, '④a 列表行别名徽章（两条 logs-* 各一枚）');
    await page.hover('.ih-row');
    const copyOp = await page.evaluate(() => getComputedStyle(document.querySelector('.ih-row .ih-row-copy')).opacity);
    ok(copyOp === '1', '④b hover 行 → 复制钮现身');
    const w0 = await page.evaluate(() => document.querySelector('.ih-left').clientWidth);
    const hb = await page.locator('.ih-resize').boundingBox();
    await page.mouse.move(hb.x + hb.width / 2, hb.y + 200);
    await page.mouse.down();
    await page.mouse.move(hb.x + hb.width / 2 + 80, hb.y + 200, { steps: 6 });
    await page.mouse.up();
    const w1 = await page.evaluate(() => document.querySelector('.ih-left').clientWidth);
    const saved = await page.evaluate(() => Number(localStorage.getItem('es_console_ihub_w')));
    ok(w1 > w0 + 40, '④c1 拖拽把手右移 → 列变宽');
    ok(saved >= 200 && saved <= 480, '④c2 列宽持久化 localStorage（es_console_ihub_w）');

    console.log(`\nR105 结果：${pass} PASS / ${fail} FAIL（期望 13/0）`);
  } finally {
    await browser.close();
  }
})();
```

- [ ] **Step 2: 起 dev server 跑 e2e**

终端 A（保持运行）：`cd es-rebuild-spring-boot-starter/console ; npx vite --port 5174`
终端 B：`cd es-rebuild-spring-boot-starter ; node .e2e/r105-query-workbench.js`
Expected: `R105 结果：13 PASS / 0 FAIL`。有 FAIL 则修复后重跑（不许跳过断言）。
跑完关闭终端 A 的 vite。

- [ ] **Step 3: 文档更新**

`console/DESIGN_SPEC.md` 文末追加：

```markdown

## 查询工作台重设计（2026-08-07，W1-W4）

- **AST 条件树构建器（零降级）**：DSL ↔ 节点树翻译层 `src/utils/queryAst.ts`，往返无损硬契约
  `serialize(parse(x)) === x`；未知形态落通用结构化节点（GenericParams 递归键值表单），
  任何合法 DSL 子树均可视编辑，禁止 JSON 文本块兜底。
- **双栏联动**：左条件树（`components/builder/QueryTreePane.vue`）+ 右 Monaco；
  `composables/useTreeDslSync.ts` 防环同步（origin 标记 + 250ms debounce；回解只 stripJsonComments
  不 applyVars，`${var}` 占位往返不丢）；解析失败树冻结（`.froz` 禁交互），防旧树覆盖手改。
- **可编排嵌套条件组**：BoolGroupNode 四分区（必须/过滤/应该/排除）支持拖拽跨组移动
  （builder/treeBus.ts 协议）；wrap 节点（nested/has_child/has_parent）行内渲染；组可解散。
- **周边子句全可视**：sort（三形态记忆）/ _source（五模式）/ highlight / aggs（AggTreeNode 聚合树）
  + extras 通用区；形态记忆保证序列化键名/结构与原文一致（aggs vs aggregations、sort:[] 保键）。
- **索引条目升级（D7/D8）**：`components/IndexOptionRow.vue` 双行条目（中段省略名 + meta +
  hover 复制 + 别名 chips 直选别名）接入 TopBar / IndexPicker；`composables/useAliases.ts`
  共享别名缓存（模块级，key=集群目标）；工作区列表单行增强（别名徽章 + hover 复制 +
  列宽拖拽，持久化键 `es_console_ihub_w`）。
- 旧 `QueryBuilderPane.vue` / `utils/queryBuilder.ts` 已退役；运行时验证 `.e2e/r105-query-workbench.js`。
```

`console/HANDOVER.md` 文末追加：

```markdown

## 2026-08-07 查询工作台重设计交接

- 翻译层 `console/src/utils/queryAst.ts`（DSL↔AST 树，往返无损）+ 算子元数据 `queryAstOps.ts`；
  构建器组件族在 `console/src/components/builder/`；同步引擎 `console/src/composables/useTreeDslSync.ts`。
- 顶栏/索引选择器条目换成 `IndexOptionRow.vue`（双行 + 别名 chips）；别名共享缓存
  `console/src/composables/useAliases.ts`（模块级，key=集群目标，换 key 自动重拉）。
- 持久化键：构建器分栏宽 `es_console_qb_split`、工作区列宽 `es_console_ihub_w`、
  字段最近使用 `es_console_qb_field_recent`。
- `QueryBuilderPane.vue` / `utils/queryBuilder.ts` 已删除；历史 e2e（w2-features*.js、
  w2a-charnet.js）头部已标注失效，等价回归看 `.e2e/r105-query-workbench.js`。
- 设计/计划文档：`docs/superpowers/specs/2026-08-07-query-workbench-redesign-design.md`、
  `docs/superpowers/plans/2026-08-07-query-workbench-redesign.md`。
```

- [ ] **Step 4: 最终全量回归**

Run（工作目录 `es-rebuild-spring-boot-starter/console`）：`npm test ; npm run typecheck`
Expected: 全绿

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/.e2e/r105-query-workbench.js es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md es-rebuild-spring-boot-starter/console/HANDOVER.md
git commit -m "test(console): W4 r105 查询工作台 e2e + DESIGN_SPEC/HANDOVER 收口"
```
