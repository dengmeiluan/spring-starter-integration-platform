# DevTools 请求体智能与响应阅读体验 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** DevTools/Rest 域体验拉满——body Monaco 化 + 端点语义分级补全（search/settings/mapping/none）+ 响应只读 Monaco + curl 导入，形态一动不动（三段式/tab/G7/历史收藏零触碰），并入 2.4.0.RELEASE 发布。

**Architecture:** 纯函数层扩展 `dslCompletionContext.ts`（bodyKindForPath + 档数据源）→ MonacoEditor dslAssist 契约扩 `bodyKind?: () => BodyKind` → 两视图渗透（DevTools textarea→Monaco、Rest 接线）→ 响应区 pre→只读 Monaco + curlParse 纯函数。全部复用 W1/W4 资产（SETTINGS_CATALOG / useIndexFields / dslKeyGuard / range 纪律）。

**Tech Stack:** Vue3 SFC + TS + Pinia + vitest（happy-dom，手工 createApp+h mount，Monaco 统一 stub）+ Naive UI。

**Spec:** `docs/superpowers/specs/2026-08-10-devtools-body-intelligence-design.md`（决策 D1-D9）

---

## 通用约定（每个 Task 都适用）

1. **环境**：仓根无 pom 不跑 mvn；console 命令一律 `cd es-rebuild-spring-boot-starter/console` 下执行；PowerShell 用 `;` 分隔禁 `&&`。
2. **git**：精确 pathspec 禁 `git add -A`；commit message 含特殊字符用 `git commit -F <临时文件>`；**infrastructure-spring-boot-starter/** 与 `.qoder/`、`.superpowers/`、日志文件永不入库**（另一并行流活跃提交中）。
3. **测试范式**：只 mock `../api` 出口（vi.fn 惰性包装防 TDZ）；MonacoEditor 统一 stub（参照 `__tests__/devxThreeState.spec.ts` L60 与 `__tests__/dslAssistPenetration.spec.ts` 范式）；settle/flushLeave 刷微任务。
4. **Monaco provider 纪律（W4 已实证，违者必返工）**：range 覆盖闭合串（仅 inStr 才右扫、遇 `\n` 停）、insertText 自带引号、`filterText='"' + label`、`sortText='!' + 三位零填序号 + label`。
5. **proxyRefs 陷阱（T14 已实证）**：模板传 dslAssist 必须 setup 级常量对象 `{ fields: () => …, bodyKind: () => … }`，严禁模板内联字面量。
6. **G7 硬门**：`__tests__/devxThreeState.spec.ts` 全部用例零改动全绿（已核实其 DevTools 用例不触碰 body 输入域，L243-317 均为按钮/状态断言；MonacoEditor 已被该文件统一 stub）。
7. **零降级**：补全空列表不炸、不打断输入流；err 不伪装空态。

**既有资产事实（已核实，直接引用）**：
- `utils/indexSettingsCatalog.ts`：`SETTINGS_CATALOG: SettingEntry[]`，`SettingEntry = { key, desc, example, dynamic }`
- `composables/useIndexFields.ts`：`useIndexFields(index: () => string) → { fields: Ref<FieldItem[]>, loading, loadErr, ensure, reload }`；`FieldItem = { path: string; type: string }`
- `stores/app.ts`：当前索引 `store.pickedIdx`（string ref）
- `components/MonacoEditor.vue`：props 已有 `language?: string`（默认 'json'）、`readonly?: boolean`（默认 false）、`dslAssist?: { fields: () => {path,type}[] }`；L205 起为 dslAssist provider 现状（search 三档）；dslKeyGuard 为文件内函数
- `views/DevToolsView.vue`：curEp computed（L154，按 tab id 隔离）；insertBody（L165）；响应 pre（L82）；`copyText` from `../utils/format`（L124 已 import）
- `views/RestView.vue`：`path = useDraft('rest.path')`（L119）、`body = useDraft('rest.body', …)`（L120）、curEp computed（L152）、MonacoEditor（L32）

---

## W6-Task 1: bodyKindForPath + settings/mapping 档数据源

**Files:**
- Modify: `console/src/utils/dslCompletionContext.ts`
- Test: `console/src/__tests__/dslCompletionContext.spec.ts`（追加 describe 组）

- [ ] **Step 1: 失败测试**（追加到 spec 文件尾部，沿用既有 import）：

```ts
import { bodyKindForPath, settingsKeyItems, mappingKeyItems, MAPPING_TYPES } from '../utils/dslCompletionContext';

describe('bodyKindForPath', () => {
  it('_bulk → none（NDJSON 不补全）', () => {
    expect(bodyKindForPath('/{index}/_bulk')).toBe('none');
    expect(bodyKindForPath('/_bulk')).toBe('none');
  });
  it('_settings → settings', () => {
    expect(bodyKindForPath('/{index}/_settings')).toBe('settings');
    expect(bodyKindForPath('/alarm_record-20260524/_settings')).toBe('settings');
  });
  it('_mapping → mapping', () => {
    expect(bodyKindForPath('/{index}/_mapping')).toBe('mapping');
  });
  it('search 族 → search', () => {
    for (const p of ['/{index}/_search', '/_search', '/{index}/_count', '/{index}/_validate/query',
      '/{index}/_explain/1', '/{index}/_update_by_query', '/{index}/_delete_by_query']) {
      expect(bodyKindForPath(p), p).toBe('search');
    }
  });
  it('query string / 大小写容错', () => {
    expect(bodyKindForPath('/{index}/_Search?pretty')).toBe('search');
    expect(bodyKindForPath('/{index}/_SETTINGS?flat_settings=true')).toBe('settings');
  });
  it('自由路径默认 search（补全只是建议，零降级）', () => {
    expect(bodyKindForPath('/my-index')).toBe('search');
    expect(bodyKindForPath('')).toBe('search');
  });
});

describe('settingsKeyItems / mappingKeyItems', () => {
  it('settings 档 ≥25 条且带中文 detail，insertText 自带引号', () => {
    const items = settingsKeyItems();
    expect(items.length).toBeGreaterThanOrEqual(25);
    for (const it of items) {
      expect(it.detail, it.label).toBeTruthy();
      expect(it.insertText.startsWith('"'), it.label).toBe(true);
    }
    expect(items.some(i => i.label === 'refresh_interval')).toBe(true);
  });
  it('mapping 档含 properties 骨架 snippet 与核心键', () => {
    const items = mappingKeyItems();
    const prop = items.find(i => i.label === 'properties');
    expect(prop?.snippet).toBe(true);
    expect(prop?.insertText).toContain('${1:field}');
    expect(items.some(i => i.label === 'type')).toBe(true);
  });
  it('MAPPING_TYPES 覆盖核心类型', () => {
    for (const t of ['keyword', 'text', 'long', 'integer', 'double', 'date', 'boolean', 'object', 'nested', 'ip']) {
      expect(MAPPING_TYPES).toContain(t);
    }
  });
});
```

- [ ] **Step 2: FAIL** — `cd es-rebuild-spring-boot-starter/console; npx vitest run src/__tests__/dslCompletionContext.spec.ts`
  预期：新组全红（bodyKindForPath not a function），既有 27 条不受影响。

- [ ] **Step 3: 实现**（追加到 `dslCompletionContext.ts` 尾部）：

```ts
/* W6：DevTools body 端点语义分级——bodyKind 判定 + settings/mapping 档数据源。
   纯函数零请求；settings 档复用 W1 SETTINGS_CATALOG（带中文说明）。 */
import { SETTINGS_CATALOG } from './indexSettingsCatalog';

export type BodyKind = 'search' | 'settings' | 'mapping' | 'none';

/** 端点 path → body 语义档。自由路径默认 search（补全只是建议，零降级）。 */
export function bodyKindForPath(rawPath: string): BodyKind {
  const p = (rawPath || '').split('?')[0].toLowerCase();
  if (p.includes('_bulk')) return 'none';
  if (p.includes('_settings')) return 'settings';
  if (p.includes('_mapping')) return 'mapping';
  return 'search';
}

/** 补全项统一形态：insertText 已是完整插入串（含引号/snippet 语法），provider 直接消费 */
export type AssistItem = { label: string; detail?: string; insertText: string; snippet?: boolean };

export function settingsKeyItems(): AssistItem[] {
  return SETTINGS_CATALOG.map(s => ({
    label: s.key,
    detail: `${s.desc}（例：${s.example}）`,
    insertText: '"' + s.key + '"',
  }));
}

export const MAPPING_TYPES = ['keyword', 'text', 'long', 'integer', 'short', 'byte', 'double', 'float',
  'half_float', 'date', 'date_nanos', 'boolean', 'ip', 'object', 'nested', 'flattened', 'geo_point', 'alias'];

export function mappingKeyItems(): AssistItem[] {
  return [
    { label: 'properties', detail: '字段映射集合', snippet: true,
      insertText: '"properties": {\n  "${1:field}": { "type": "${2:keyword}" }\n}' },
    { label: 'dynamic', detail: '动态映射策略（true/false/strict）', snippet: true,
      insertText: '"dynamic": "${1|true,false,strict|}"' },
    { label: 'type', detail: '字段类型', snippet: true,
      insertText: '"type": "${1|keyword,text,long,integer,double,date,boolean,ip,object,nested|}"' },
    { label: 'fields', detail: '多字段（子字段）', snippet: true,
      insertText: '"fields": {\n  "${1:sub}": { "type": "${2:keyword}" }\n}' },
  ];
}
```

- [ ] **Step 4: PASS + 全量回归** — 同上命令；预期新组全绿、文件总计 27+14=41 条全绿。
- [ ] **Step 5: Commit** — `git add console/src/utils/dslCompletionContext.ts console/src/__tests__/dslCompletionContext.spec.ts`；
  message `feat(console): devtools W6 - bodyKind path classifier + settings/mapping assist catalogs`

---

## W6-Task 2: MonacoEditor bodyKind 穿透 + DevTools/Rest body 换装

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（dslAssist 契约 + provider 分派）
- Modify: `console/src/views/DevToolsView.vue`（L50 textarea→MonacoEditor）
- Modify: `console/src/views/RestView.vue`（L32 补 :dsl-assist）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（追加 bodyKind 组）
- Test: `console/src/__tests__/devtoolsSmartAssist.spec.ts`（追加渗透组）

- [ ] **Step 1: 失败测试**

`monacoDslAssist.spec.ts` 追加（沿用该文件既有 stub/驱动范式——provider 捕获后手工调 provideCompletionItems）：

```ts
describe('W6 bodyKind 分派', () => {
  it('bodyKind=settings：串内键位出设置键（带 detail），值位不出', async () => {
    /* 驱动：dslAssist = { fields: () => [], bodyKind: () => 'settings' }；
       doc = '{\n  "\n}' 光标在串内 → 断言 suggestions 含 refresh_interval 且 detail 非空；
       doc = '{\n  "refresh_interval": "\n}' 值位（串内但起始引号左侧为 :）→ 断言空列表 */
  });
  it('bodyKind=mapping：键位出 properties snippet', async () => {
    /* doc = '{\n  "\n}' → 断言含 label=properties 且 insertTextRules=InsertAsSnippet */
  });
  it('bodyKind=none：空列表', async () => { /* bodyKind: () => 'none' → suggestions [] */ });
  it('bodyKind 缺省 = search（W4 三档现状回归）', async () => {
    /* dslAssist 无 bodyKind 字段 → root 位出 ROOT_KEYS（query 在列）——锁缺省语义 */
  });
  it('bodyKind 函数每次触发重新取值（端点切换即时生效）', async () => {
    /* let bk = 'settings'；bodyKind: () => bk；先调一次出设置键；bk = 'none' 再调出空列表 */
  });
});
```

`devtoolsSmartAssist.spec.ts` 追加渗透组（沿用该文件 mount 范式；MonacoEditor 按 devxThreeState L60 范式 stub 为捕获 props 的组件）：

```ts
describe('W6 DevTools/Rest body 智能渗透', () => {
  it('DevToolsView：body 区 textarea 消失、MonacoEditor stub 在位且收到 dslAssist', async () => {
    /* mount DevToolsView；断言 host.querySelector('textarea.dt-body-area') 为 null；
       断言捕获的 MonacoEditor props.dslAssist 是对象且 fields/bodyKind 均为函数 */
  });
  it('DevToolsView：选中 _settings 端点后 bodyKind()=settings；选 _bulk 端点 =none；自由路径 =search', async () => {
    /* 复用既有 onEndpoint 驱动或直选端点；调捕获的 bodyKind() 断言三态 */
  });
  it('DevToolsView：format/minify/insertBody/清空按钮在 Monaco 换装后仍操作 cur.body', async () => {
    /* 填合法 JSON → 点格式化 → 断言 cur.body 含换行缩进；点压缩 → 断言单行；
       选带 body 端点 → 点插入骨架 → 断言 cur.body 被 snippet 覆盖 */
  });
  it('RestView：MonacoEditor 收到 dslAssist 且 bodyKind 随 path 派生', async () => {
    /* mount RestView；path 置 '/{index}/_settings'（v-model 直写）→ bodyKind()=settings */
  });
});
```

- [ ] **Step 2: FAIL** — `npx vitest run src/__tests__/monacoDslAssist.spec.ts src/__tests__/devtoolsSmartAssist.spec.ts`
  预期：新组全红（bodyKind undefined / textarea 仍在）；既有用例全绿。
- [ ] **Step 3: 实现**

**3a. MonacoEditor.vue**——props 类型 L153 改为：

```ts
dslAssist?: { fields: () => { path: string; type: string }[]; bodyKind?: () => BodyKind };
```
（`import { dslContext, dslKeyGuard/* 或文件内既有 */, bodyKindForPath 不需要——bodyKind 由视图派生传入，
从 './utils/dslCompletionContext' 增引 BodyKind / settingsKeyItems / mappingKeyItems / AssistItem`）。

provider 函数体（L205 起）在算 ctx 之前插入分派：

```ts
const bk = props.dslAssist!.bodyKind?.() ?? 'search';
if (bk === 'none') return { suggestions: [] };
if (bk === 'settings' || bk === 'mapping') {
  const g = dslKeyGuard(doc, offset);            // 文件内 W4 既有函数
  if (!g.ok || !g.inStr) return { suggestions: [] };  // 仅串内键位出档；值位不出
  const items: AssistItem[] = bk === 'settings' ? settingsKeyItems() : mappingKeyItems();
  const range = /* 复用该 provider 内 W4 既有「右扫闭合串」代码块（仅 inStr 才右扫、遇 \n 停） */;
  return {
    suggestions: items.map((it, i) => ({
      label: it.label,
      kind: it.snippet
        ? monaco.languages.CompletionItemKind.Snippet
        : monaco.languages.CompletionItemKind.Property,
      insertText: it.insertText,
      ...(it.snippet ? { insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet } : {}),
      detail: it.detail,
      range,
      filterText: '"' + it.label,
      sortText: '!' + String(i).padStart(3, '0') + it.label,
    })),
  };
}
/* bk === 'search'：以下 W4 现状逻辑一行不动 */
```

**3b. DevToolsView.vue**——L50-51 textarea 替换为：

```vue
<MonacoEditor v-model="cur.body" height="220px" :dsl-assist="dslAssist" class="dt-body-monaco" />
```

script setup 内（curEp 定义之后）：

```ts
import MonacoEditor from '../components/MonacoEditor.vue';
import { useIndexFields } from '../composables/useIndexFields';
import { bodyKindForPath } from '../utils/dslCompletionContext';

const { fields: dtFields } = useIndexFields(() => store.pickedIdx || '');
const dtBodyKind = computed(() => bodyKindForPath(curEp.value?.path ?? cur.value?.path ?? ''));
/* setup 级常量对象（通用约定 5：模板内联字面量会被 proxyRefs 解包） */
const dslAssist = { fields: () => dtFields.value, bodyKind: () => dtBodyKind.value };
```

既有 `import { computed }` 若无则补；`.dt-body-area` 样式段可保留无害（元素已不存在），新增
`.dt-body-monaco { border: 1px solid var(--line); border-radius: 6px; overflow: hidden; }`（对齐设计系统变量）。
format/minify/insertBody/清空按钮零改动（操作 cur.body 字符串，MonacoEditor 受控 v-model 已实证兼容）。

**3c. RestView.vue**——L32 改为：

```vue
<MonacoEditor v-model="body" height="180px" :dsl-assist="dslAssist" />
```

script 内补（curEp computed 之后）：

```ts
import { useIndexFields } from '../composables/useIndexFields';
import { bodyKindForPath } from '../utils/dslCompletionContext';

const { fields: rtFields } = useIndexFields(() => store.pickedIdx || '');
const rtBodyKind = computed(() => bodyKindForPath(curEp.value?.path ?? path.value ?? ''));
const dslAssist = { fields: () => rtFields.value, bodyKind: () => rtBodyKind.value };
```
（RestView 已有 store 实例则复用，无则 `const store = useAppStore()` 按文件既有形态。）

- [ ] **Step 4: PASS + 全量质量门** —
  `npx vitest run`（全量，基线 1271 + 新增）、`npx vue-tsc --noEmit -p tsconfig.json`、
  `npm run build`、`node scripts/audit-three-state.mjs` 四件全绿；
  **G7 硬门**：`npx vitest run src/__tests__/devxThreeState.spec.ts` 零改动全绿。
- [ ] **Step 5: Commit** — 精确 pathspec 五文件；message
  `feat(console): devtools W6 - body Monaco + endpoint-aware assist (search/settings/mapping/none)`

---

## W6-Task 3: 响应只读 Monaco + 复制响应 + curl 导入

**Files:**
- Create: `console/src/utils/curlParse.ts`
- Test: `console/src/__tests__/curlParse.spec.ts`
- Modify: `console/src/views/DevToolsView.vue`（响应区 L82 + 工具行按钮 + 导入弹层）
- Test: `console/src/__tests__/devtoolsSmartAssist.spec.ts`（追加组）

- [ ] **Step 1: 失败测试**

`curlParse.spec.ts`（新建）：

```ts
import { describe, it, expect } from 'vitest';
import { parseCurl } from '../utils/curlParse';

describe('parseCurl', () => {
  it('基础 GET', () => {
    expect(parseCurl('curl http://localhost:9200/_cat/indices?v')).toEqual(
      { method: 'GET', path: '/_cat/indices?v', body: '' });
  });
  it('-X PUT + -d body（单引号）', () => {
    const r = parseCurl(`curl -X PUT 'http://es:9200/my-index' -d '{"settings":{"number_of_shards":1}}'`);
    expect(r).toEqual({ method: 'PUT', path: '/my-index', body: '{"settings":{"number_of_shards":1}}' });
  });
  it('双引号 body + -H 头跳过', () => {
    const r = parseCurl('curl -X POST "http://es:9200/idx/_search" -H "Content-Type: application/json" -d "{\\"query\\":{\\"match_all\\":{}}}"');
    expect(r?.method).toBe('POST'); expect(r?.path).toBe('/idx/_search');
    expect(r?.body).toContain('match_all');
  });
  it('无 -X 有 -d → POST（curl 语义）', () => {
    expect(parseCurl('curl http://es:9200/idx/_doc -d "{}"')?.method).toBe('POST');
  });
  it('反斜杠续行拍平', () => {
    const r = parseCurl('curl -X GET \\\n  "http://es:9200/idx/_search"');
    expect(r?.path).toBe('/idx/_search');
  });
  it('--compressed / -k / -u 跳过', () => {
    const r = parseCurl(`curl --compressed -k -u admin:pass "https://es:9200/_cluster/health"`);
    expect(r).toEqual({ method: 'GET', path: '/_cluster/health', body: '' });
  });
  it('非 curl 文本 → null', () => {
    expect(parseCurl('GET /_search')).toBeNull();
    expect(parseCurl('')).toBeNull();
  });
});
```

`devtoolsSmartAssist.spec.ts` 追加：

```ts
describe('W6 响应阅读与 curl 导入', () => {
  it('响应区 MonacoEditor 只读 stub 在位且 language 按内容侦测', async () => {
    /* 驱动 run 成功（api mock 返回 JSON 串）→ 断言响应 Monaco stub props.readonly===true 且 language='json'；
       再驱动非 JSON 响应 → language='plaintext' */
  });
  it('复制响应按钮调 copyText(cur.result)', async () => { /* mock 剪贴板或 spy copyText 等效断言 */ });
  it('curl 导入：粘贴合法 curl 回填 method/path/body；非法则 notify warning 且不动', async () => {
    /* 打开导入弹层 → 填 curl → 确认 → 断言 cur.method/cur.path/cur.body 三字段；
       再填垃圾文本 → 断言 store.notify('warning', …) 且三字段不变 */
  });
});
```

- [ ] **Step 2: FAIL** — `npx vitest run src/__tests__/curlParse.spec.ts src/__tests__/devtoolsSmartAssist.spec.ts`
- [ ] **Step 3: 实现**

**3a. `utils/curlParse.ts`**（新建，完整实现）：

```ts
/* W6：curl 命令 → {method,path,body} 纯函数。仅解析形态（不校验语义）；识别不了返回 null（调用方提示不动手）。 */
export type ParsedCurl = { method: string; path: string; body: string };

export function parseCurl(text: string): ParsedCurl | null {
  if (!text) return null;
  const flat = text
    .replace(/\\\r?\n/g, ' ')   // 反斜杠续行（unix）
    .replace(/\^\r?\n/g, ' ')   // 脱字符续行（windows cmd）
    .replace(/\r?\n/g, ' ')
    .trim();
  if (!/^curl\s/i.test(flat)) return null;
  const tokens: string[] = [];
  const re = /"((?:[^"\\]|\\.)*)"|'([^']*)'|(\S+)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(flat))) tokens.push(m[1] !== undefined ? m[1].replace(/\\"/g, '"') : (m[2] ?? m[3]));
  let method = ''; let url = ''; let body = '';
  for (let i = 1; i < tokens.length; i++) {
    const t = tokens[i];
    if (t === '-X' || t === '--request') { method = (tokens[++i] || '').toUpperCase(); continue; }
    if (t === '-d' || t === '--data' || t === '--data-raw' || t === '--data-binary' || t === '--data-ascii') { body = tokens[++i] ?? ''; continue; }
    if (t === '-H' || t === '--header' || t === '-u' || t === '--user' || t === '-A' || t === '--user-agent') { i++; continue; }
    if (t === '--compressed' || t === '-k' || t === '--insecure' || t === '-s' || t === '--silent' || t === '-i' || t === '-v') continue;
    if (!t.startsWith('-') && !url) { url = t; }
  }
  if (!url) return null;
  let path = url.replace(/^https?:\/\/[^/]+/i, '');
  if (!path) path = '/';
  if (!path.startsWith('/')) path = '/' + path;
  if (!method) method = body ? 'POST' : 'GET';
  return { method, path, body };
}
```

**3b. DevToolsView.vue 响应区**——L82 替换：

```vue
<MonacoEditor v-if="cur.result" :model-value="cur.result" :language="respLang" :readonly="true"
  height="260px" class="dt-out-monaco" />
```
（`v-else-if="cur.busy"` 等待态与 `v-else` EmptyState 保持原位不动；script 增：）

```ts
const respLang = computed(() => {
  const r = cur.value?.result || '';
  try { JSON.parse(r); return 'json'; } catch { return 'plaintext'; }
});
```

工具行（复制 curl 按钮之后）加「复制响应」（`v-if="cur.result"`）：

```vue
<button v-if="cur.result" class="btn ghost xs" @click="copyText(cur.result)">
  <Copy :size="11" /> 复制响应
</button>
```

**3c. curl 导入**——工具行加按钮 + 文件尾部加弹层（约定 8：`:to="false"`）：

```vue
<button class="btn ghost xs" @click="curlOpen = true; curlText = ''">
  <ClipboardPaste :size="11" /> 从 curl 导入
</button>
...
<NModal v-model:show="curlOpen" :to="false" preset="card" title="从 curl 导入" style="width: 560px">
  <NInput v-model:value="curlText" type="textarea" :rows="6" spellcheck="false"
    placeholder="粘贴完整 curl 命令，例如：&#10;curl -X PUT 'http://es:9200/my-index' -d '{&quot;settings&quot;:{}}'" />
  <template #footer>
    <button class="btn primary sm" @click="doImportCurl">导入</button>
  </template>
</NModal>
```

```ts
import { NModal, NInput } from 'naive-ui';
import { ClipboardPaste } from 'lucide-vue-next';
import { parseCurl } from '../utils/curlParse';

const curlOpen = ref(false);
const curlText = ref('');
function doImportCurl() {
  const r = parseCurl(curlText.value);
  if (!r || !cur.value) { store.notify('warning', '无法识别的 curl 命令'); return; }
  cur.value.method = r.method; cur.value.path = r.path; cur.value.body = r.body;
  curlOpen.value = false;
}
```
（naive-ui 的 import 形态对齐文件既有用法；若文件未用过 naive 组件则从项目其他视图抄同一 import 源。）

- [ ] **Step 4: PASS + 四件质量门全绿 + G7 硬门零改动全绿**
- [ ] **Step 5: Commit** — 精确 pathspec；message
  `feat(console): devtools W6 - readonly response Monaco + copy + curl import`

---

## W6-Task 4: 质量门 + 真机验收 + 基线重落 + 文档收口 + 发布确认

**Files:**
- Create: `es-rebuild-spring-boot-starter/.e2e/r112-devtools-body.js`
- Modify: `docs/ux-audit/baseline.json`（复扫重落）
- Modify: `console/DESIGN_SPEC.md`（批次记录追加一行）、`console/HANDOVER.md`（交接节追加）

- [ ] **Step 1: 全量质量门**——四件套全绿 + G7 硬门 + 既有 1271 基线无回归（总数=1271+本轮新增）。
- [ ] **Step 2: 构建部署**——`npm run build`（console dist 已改必须重建）→ starter `mvn -o clean install "-Dconsole.build.skip=true"` →
  停旧实例（探活 7789，有则 Stop-Process）→ qh `mvn clean package -o`（qh pom 已是 2.4.0）→
  fat jar 嵌套核验（`jar tf target\bond-basic-*.jar | Select-String 'es-rebuild.*\.jar'` 唯一 2.4.0）→
  复用 `.e2e/r110-start-7789.ps1` 起实例探活。
- [ ] **Step 3: r112 真机专项**（模仿 r110 骨架，UTF-8 编码，头部注释写场景/前置/断言清单）：
  ① DevTools：选中 `/{index}/_search` 端点 → body Monaco 内 `"` 触发补全 → 断言建议 widget 含 query（search 档）；
  ② 选中 `/{index}/_settings` 端点 → body `"` 触发 → 断言含 refresh_interval 且 detail 中文（settings 档）；
  ③ 选中 `/{index}/_bulk` 端点 → body `"` 触发 → 断言建议列表不出现 dsl 档（none 档）；
  ④ 执行 `/{index}/_search`（match_all size 1）→ 断言响应 Monaco 渲染且折叠控件可用（.monaco-editor .folding 存在）；
  ⑤ curl 导入：弹层粘贴 `curl -X PUT 'http://x/my-index' -d '{"settings":{}}'` → 断言 method=PUT path=/my-index body 回填；
  ⑥ Rest 页：path 置 `/{index}/_settings` → body `"` 触发 → 断言含设置键（Rest 渗透）。
  同步重跑 r110（31）+ r111（5）全 PASS 回归。
- [ ] **Step 4: ux-audit 复扫 + 人工核截图**——`node .e2e/ux-audit.js --base http://localhost:7789/onshore-bond-basic`；
  errors 0 / overflowX 0；DevTools/Rest 页 w1440/w900 双档截图人工核（Monaco 换装不裁切不遮焦点）；
  差异裁定后重落 `docs/ux-audit/baseline.json`。
- [ ] **Step 5: 停实例 + 文档收口**——DESIGN_SPEC 批次记录追加一行（W6 devtools-body-intelligence，2.4.0）；
  HANDOVER 追加本节（范围/提交清单/实证/踩坑/遗留：多请求块与请求变量已决策砍项登记 backlog）。
- [ ] **Step 6: Commit 收口** — `chore(release): devtools W6 closeout - new baseline + handover`
  （精确 pathspec：r112 脚本 + baseline.json + 两个文档；禁碰 infra 并行流）。
- [ ] **Step 7: 汇报 + 发布确认**——列出三域验收证据 + 核字节（BOOT-INF=0），请用户确认后
  `cd es-rebuild-spring-boot-starter; mvn clean deploy`（deploy 前停实例；版本 2.4.0.RELEASE 已在仓）。

---

## Self-Review 记录（计划落盘时已核）

- **Spec 覆盖**：D1→Task 2/3 渗透+G7 硬门（通用约定 6）✓；D2→砍项已在 spec §7 登记，Task 4 Step 5 交接节重申 ✓；
  D3→Task 2（3b/3c）✓；D4→Task 1 bodyKindForPath ✓；D5→Task 1 档数据源 ✓；D6→Task 3 3b ✓；
  D7→Task 3 3a/3c ✓；D8→通用约定 7 + 各 Task 零降级断言 ✓；D9→Task 4 ✓；
  §5 测试策略→各 Task Step 1 ✓；§6 验收→Task 4 Steps 1-7 ✓；§8 开放点→readOnly 已核实存在（实施零增量）、
  `.dt-body-area` 已核实无 G7 断言（通用约定 6）✓。
- **占位符扫描**：Task 2 测试组内注释以「驱动：…断言…」形式给出完整语义（该文件 stub 驱动范式已在
  monacoDslAssist.spec.ts 18 用例中定型，实现者照范式展开）；range 右扫块指明「复用 provider 内 W4 既有代码块」
  （同文件同函数，非跨文件引用）——与上轮计划同例，非占位符。
- **类型一致性**：BodyKind/AssistItem（Task 1 定义）= MonacoEditor 消费（Task 2）✓；
  `dslAssist.bodyKind?: () => BodyKind` 三处定义（MonacoEditor props / DevToolsView / RestView）形态一致 ✓；
  ParsedCurl（3a）= doImportCurl 消费（3c）✓；settingsKeyItems/mappingKeyItems 命名 Task 1/2 一致 ✓。
