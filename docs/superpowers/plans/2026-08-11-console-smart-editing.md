# Console 全项目智能编辑与补全拉齐（ux2）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 全 console 代码/查询编辑器一次拉齐「高亮 + 智能编辑（自动闭合/包裹/换行/格式化）+ 上下文补全 + quick fix」；高价值非编辑器输入就地校验/查重/补全。

**Architecture:** 三层推进——①共享智能层（MonacoEditor options 六件套 + dslAssist 裸词 range 根治 + 旧裸词 provider 退役 + JSON quick fix）；②语言能力层（sql 官方 contribution + lucene/painless/ndjson/synonyms 四个自研 monarch，`ensureLanguages()` 幂等）；③视图装配（13 视图对号换壳/挂档 + JsonArea 内核升级一次惠及 13 触点 + useInputLint 非编辑器输入校验）。

**Tech Stack:** Vue 3.5 `<script setup lang="ts">` + monaco-editor 0.52.2（editor.api 按需引入范式）+ vitest 4 + happy-dom + Naive UI。

**Spec:** `docs/superpowers/specs/2026-08-11-console-smart-editing-design.md`（79d026e + bf27dbd JsonArea 增补）

---

## 前置事实（所有 Task 共用，先读再动手）

**工作目录与命令**（PowerShell，用 `;` 不用 `&&`）：

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npx vitest run src/__tests__/<file>.spec.ts   # 单文件
npm run test                                   # 全量（基线：78 文件 1302 绿）
npm run typecheck                              # vue-tsc --noEmit（基线 0 错）
```

**提交纪律**：直接在 master 逐 Task 提交（本仓既有节奏）；commit 前缀 `feat(ux2):` / `test(ux2):`。不建仓根 pom、不动其他 starter。

**测试 stub 两范式**（按断言目标选用，已在仓内实证）：

1. **editor.api stub**（provider 行为钉）——`monacoDslAssist.spec.ts` / `dslAssistPenetration.spec.ts` 既有：`vi.mock('monaco-editor/esm/vs/editor/editor.api')` 捕获 `__registrations`，contrib/worker 全空 mock。⚠ 本计划 Task 1/2/4 会给 MonacoEditor 增加新导入与新注册调用，这两个 spec 的 stub 必须同步扩展（各 Task 内写明），否则全红。
2. **MonacoEditor 组件 stub**（视图装配 props 钉）——`devtoolsSmartAssist.spec.ts` L57-66 既有：`vi.mock('../components/MonacoEditor.vue')`，`setup(props, { emit })` 捕获入档，模板静态占位。新渗透 spec 一律用此范式（bodyKind/fields 是闭包，只有拿到 props 才能断言）。
   - stub 的 `props` 声明必须含 `['modelValue', 'language', 'height', 'readonly', 'dslAssist']`，`emits` 含 `['update:modelValue', 'execute', 'keydown']`——未声明的 prop 会落进 attrs 拿不到。
   - happy-dom 下 monaco import 本身安全，`editor.create()` 才炸——所以「视图里新增 Monaco 实例」的既有 spec 必须补组件 stub（波及清单见各 Task）。

**dslAssist 装配纪律**（渗透 spec 红灯实证）：闭包常量必须在 setup 作用域声明（模板内联字面量走 `_ctx` 代理会 unwrap 坏掉）；`fields`/`bodyKind` 闭包现调现读。类型注解写法：

```ts
import type { BodyKind } from '../utils/dslCompletionContext';
const xxAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'settings' };
```

**monaco 语言层约束**：
- monarch 规则**一律消费式正则，禁用 lookahead**——键名规则连冒号一起吃下着 key 色（`/"([^"\\]|\\.)*"\s*:/`）。
- 自研 monarch token 全用标准名/复用 json 系 token 名（`keyword`/`string`/`number`/`string.key.json` 等）→ 既有 es-dark/es-light 主题规则自动生效，不新增主题规则。
- ndjson 是独立语言、**不挂 JSON LS**（多根对象会被 json diagnostics 整片误报）——高亮有、校验无，与 W6 `_bulk` bodyKind 'none' 语义衔接。

**既有锚点坐标**（本计划引用口径，2026-08-11 核实）：
- `MonacoEditor.vue`：`editor.create` options L177-194（L193 `stickyScroll` 收尾）；dslAssist provider L207-304；settings/mapping 分支 L218-252；search 分支 range 计算 L262-278；旧 `registerCompletion` L314-341（含 L314 注释行）；`completionDisposable` L170；`onBeforeUnmount` L400-404；`defineExpose` L406；`ensureTheme()` L31-86，onMounted 内 L176 调用。
- `dslCompletionContext.ts`：`BodyKind` L78；`settingsKeyItems()` L92-98、`mappingKeyItems()` L103-114（templateKeyItems 范式）；`AssistItem` L90。
- `monacoDslAssist.spec.ts`：editor.api stub L42-86（languages L66-75）；contrib/worker mock L89-100；`suggest()` model stub L189-198；`dslRegs()` 签名过滤 L126-130；⑧ DslQueryView 挂载 L389-411（localStorage `es_picked` + pinia + memory router + `settle()`）；W6 bodyKind describe L414-465。
- 测试环境枚举真值（0.52.2）：`CompletionItemKind.{Property:9, Snippet:27, Field:3, Keyword:17}`、`InsertAsSnippet:4`——断言一律符号引用。

---

### Task 1: 语言能力层——`utils/monacoLanguages.ts`（sql 官方包 + 4 自研 monarch）

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/utils/monacoLanguages.ts`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguages.spec.ts`

- [ ] **Step 1: 写失败测试**

新建 `src/__tests__/monacoLanguages.spec.ts`：

```ts
/** ux2 Task 1：语言能力层——ensureLanguages 幂等 + 5 语言注册钉 + monarch 关键规则快照。
 *  stub：editor.api mock 捕获 register/setMonarchTokensProvider/setLanguageConfiguration；
 *  sql.contribution 以副作用 flag 钉「模块链已加载官方 SQL 包」。 */
import { describe, it, expect, vi } from 'vitest';

const caps = vi.hoisted(() => ({
  registered: [] as string[],
  monarchs: {} as Record<string, any>,
  confs: {} as Record<string, any>,
  sqlLoaded: false,
}));

vi.mock('monaco-editor/esm/vs/editor/editor.api', () => ({
  languages: {
    register: (def: { id: string }) => { caps.registered.push(def.id); },
    setMonarchTokensProvider: (id: string, def: any) => { caps.monarchs[id] = def; },
    setLanguageConfiguration: (id: string, conf: any) => { caps.confs[id] = conf; },
  },
}));
vi.mock('monaco-editor/esm/vs/basic-languages/sql/sql.contribution', () => {
  caps.sqlLoaded = true; /* 模块副作用钉：import 链加载即置位 */
  return {};
});

import { ensureLanguages } from '../utils/monacoLanguages';

const srcOf = (re: any) => (re instanceof RegExp ? re.source : String(re));

describe('monacoLanguages', () => {
  it('幂等：二次调用零重复注册，四语言各一次', () => {
    ensureLanguages();
    ensureLanguages();
    expect(caps.registered).toEqual(['lucene', 'painless', 'ndjson', 'synonyms']);
  });

  it('sql 官方包随模块链加载', () => {
    expect(caps.sqlLoaded).toBe(true);
  });

  it('四语言 monarch 就位', () => {
    for (const id of ['lucene', 'painless', 'ndjson', 'synonyms']) {
      expect(caps.monarchs[id], id + ' monarch 缺失').toBeTruthy();
    }
  });

  it('lucene 关键规则：布尔操作符 keyword / 字段名 type / 短语串 string / 区间括号', () => {
    const root: any[] = caps.monarchs.lucene.tokenizer.root;
    expect(root.some(r => r[1] === 'keyword' && srcOf(r[0]).includes('AND'))).toBe(true);
    expect(root.some(r => r[1] === 'type' && srcOf(r[0]).includes(':'))).toBe(true);
    expect(root.some(r => r[1] === 'string' && srcOf(r[0]).includes('"'))).toBe(true);
    expect(root.some(r => r[1] === '@brackets')).toBe(true);
  });

  it('painless：ctx/doc/params 内置 type 色 + 块注释状态机', () => {
    const m = caps.monarchs.painless;
    expect(m.builtins).toContain('ctx');
    expect(m.builtins).toContain('doc');
    expect(m.builtins).toContain('params');
    expect(m.tokenizer.comment).toBeTruthy();
  });

  it('ndjson：键消费冒号着 string.key.json（复用 JSON 主题规则），值串 string.value.json', () => {
    const root: any[] = caps.monarchs.ndjson.tokenizer.root;
    expect(root.some(r => r[1] === 'string.key.json' && srcOf(r[0]).includes(':'))).toBe(true);
    expect(root.some(r => r[1] === 'string.value.json')).toBe(true);
    /* 括号配对/自动闭合配置必须给（autoClosingBrackets:'languageDefined' 读它） */
    expect(caps.confs.ndjson?.autoClosingPairs?.length).toBeGreaterThan(0);
  });

  it('synonyms：# 注释 + => 箭头 keyword', () => {
    const root: any[] = caps.monarchs.synonyms.tokenizer.root;
    expect(root.some(r => r[1] === 'comment' && srcOf(r[0]).includes('#'))).toBe(true);
    expect(root.some(r => r[1] === 'keyword' && srcOf(r[0]).includes('=>'))).toBe(true);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguages.spec.ts
```

Expected: FAIL——`../utils/monacoLanguages` 模块不存在（import 解析失败）。

- [ ] **Step 3: 实现 monacoLanguages.ts**

新建 `src/utils/monacoLanguages.ts`：

```ts
/* ux2 语言能力层：sql 官方 contribution + lucene/painless/ndjson/synonyms 四个自研 monarch。
   ensureLanguages() 幂等（模块级 flag）——MonacoEditor onMounted 每实例调用，重复零开销。
   token 全用标准名/复用 json 系 token 名（string.key.json 等）→ 既有 es-dark/es-light 主题规则自动生效。
   monarch 规则一律消费式正则（无 lookahead）：键名规则连冒号一起吃下着 key 色。
   ndjson 独立语言不挂 JSON LS——多根对象不会被 json diagnostics 整片误报（高亮有、校验无）。 */
import * as monaco from 'monaco-editor/esm/vs/editor/editor.api';
import 'monaco-editor/esm/vs/basic-languages/sql/sql.contribution'; // 官方 SQL 高亮（模块加载即自注册）

let done = false;

/* lucene/painless/ndjson 共用括号配置：bracketPairColorization 与 autoClosingBrackets
  （'languageDefined'）都读语言配置——不给则自研语言无自动闭合/无括号对着色。 */
const BRACKET_CONF: monaco.languages.LanguageConfiguration = {
  brackets: [['{', '}'], ['[', ']'], ['(', ')']],
  autoClosingPairs: [
    { open: '{', close: '}' }, { open: '[', close: ']' }, { open: '(', close: ')' },
    { open: '"', close: '"', notIn: ['string'] },
  ],
  surroundingPairs: [
    { open: '{', close: '}' }, { open: '[', close: ']' }, { open: '(', close: ')' },
    { open: '"', close: '"' },
  ],
};

export function ensureLanguages() {
  if (done) return;
  done = true;

  /* lucene query_string：字段名（word+: 含冒号整体）、布尔/范围操作符、短语串、
     区间括号、通配 *?、模糊 ~n、boost ^n、_exists_、ISO 日期 */
  monaco.languages.register({ id: 'lucene' });
  monaco.languages.setMonarchTokensProvider('lucene', {
    tokenizer: {
      root: [
        [/"([^"\\]|\\.)*"/, 'string'],                                  // 短语串（含转义）
        [/(_exists_)?[a-zA-Z_][\w.]*:/, 'type'],                        // 字段名:（冒号整体着色）
        [/&&|\|\||\b(AND|OR|NOT|TO)\b/, 'keyword'],                     // 布尔/范围操作符
        [/\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2}(\.\d+)?)?)?/, 'number'], // ISO 日期（先于纯数字）
        [/[\^~]\d*(\.\d+)?/, 'number'],                                 // boost ^2 / 模糊 ~1、~0.8
        [/\b\d+(\.\d+)?\b/, 'number'],
        [/[-+!*?]/, 'operator'],                                        // 必需/禁止/通配
        [/[[\]{}()]/, '@brackets'],                                     // 区间/分组括号
      ],
    },
  });
  monaco.languages.setLanguageConfiguration('lucene', BRACKET_CONF);

  /* painless（java/groovy 近似子集）：控制流/类型关键字 + ctx/doc/params 等内置标识符 + 注释状态机 */
  monaco.languages.register({ id: 'painless' });
  monaco.languages.setMonarchTokensProvider('painless', {
    keywords: ['if', 'else', 'for', 'while', 'do', 'return', 'def', 'new', 'try', 'catch', 'throw',
      'finally', 'break', 'continue', 'instanceof', 'in', 'switch', 'case', 'default',
      'void', 'boolean', 'byte', 'short', 'int', 'long', 'float', 'double', 'char',
      'null', 'true', 'false'],
    builtins: ['ctx', 'doc', 'params', '_source', '_score', '_index', '_id',
      'System', 'Math', 'String', 'List', 'Map', 'Set', 'HashMap', 'ArrayList', 'StringBuilder',
      'Collections', 'Date', 'ZonedDateTime', 'Debug', 'Random'],
    tokenizer: {
      root: [
        [/\/\/.*$/, 'comment'],
        [/\/\*/, 'comment', '@comment'],
        [/"([^"\\]|\\.)*"/, 'string'],
        [/'([^'\\]|\\.)*'/, 'string'],
        [/\b\d+(\.\d+)?[lLdDfF]?\b/, 'number'],
        [/[a-zA-Z_$][\w$]*/, { cases: { '@keywords': 'keyword', '@builtins': 'type', '@default': 'identifier' } }],
        [/[{}()[\]]/, '@brackets'],
        [/[;,.]/, 'delimiter'],
        [/[+\-*/%=!<>&|^~?:]+/, 'operator'],
      ],
      comment: [
        [/[^/*]+/, 'comment'],
        [/\*\//, 'comment', '@pop'],
        [/[/*]/, 'comment'],
      ],
    },
  });
  monaco.languages.setLanguageConfiguration('painless', BRACKET_CONF);

  /* ndjson：json 系 token 名复用（吃既有主题规则），独立语言不挂 JSON LS */
  monaco.languages.register({ id: 'ndjson' });
  monaco.languages.setMonarchTokensProvider('ndjson', {
    tokenizer: {
      root: [
        [/"([^"\\]|\\.)*"\s*:/, 'string.key.json'],   // 键（消费冒号整体着色）
        [/"([^"\\]|\\.)*"/, 'string.value.json'],
        [/\b(true|false|null)\b/, 'keyword.json'],
        [/-?\d+(\.\d+)?([eE][+-]?\d+)?/, 'number'],
        [/[{}[\]]/, '@brackets'],
        [/,/, 'delimiter'],
      ],
    },
  });
  monaco.languages.setLanguageConfiguration('ndjson', BRACKET_CONF);

  /* synonyms 同义词集：# 整行注释 + => 显式映射箭头 + 逗号分隔 */
  monaco.languages.register({ id: 'synonyms' });
  monaco.languages.setMonarchTokensProvider('synonyms', {
    tokenizer: {
      root: [
        [/^\s*#.*$/, 'comment'],
        [/=>/, 'keyword'],
        [/,/, 'delimiter'],
        [/\s+/, 'white'],
        [/[^,=>\s#]+/, 'string'],                     // 词元
      ],
    },
  });
}
```

- [ ] **Step 4: 跑测试确认绿**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguages.spec.ts
```

Expected: PASS（7 用例）。

- [ ] **Step 5: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/utils/monacoLanguages.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguages.spec.ts; git commit -m "feat(ux2): Task 1 monaco 语言能力层——sql 官方包 + lucene/painless/ndjson/synonyms 四 monarch"
```

---

### Task 2: MonacoEditor options 六件套 + ensureLanguages 接线

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue`（L23 后 import、L175-176 onMounted、L193-194 options）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts`（stub 扩展）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts`（stub 扩展）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/smartEditingOptions.spec.ts`（新建）

- [ ] **Step 1: 写失败测试**

新建 `src/__tests__/smartEditingOptions.spec.ts`：

```ts
/** ux2 Task 2：editor.create 智能编辑 options 钉（全实例共享）+ ensureLanguages 随 onMounted 触发。
 *  stub 捕获 create options 逐键断言；languages.register 捕获钉语言层接线。 */
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';

const caps = vi.hoisted(() => ({ options: [] as any[], langs: [] as string[] }));

vi.mock('monaco-editor/esm/vs/editor/editor.api', () => {
  const fakeEditor = {
    onDidChangeModelContent: () => ({ dispose() {} }),
    addAction: () => {},
    getValue: () => '',
    setValue: () => {},
    updateOptions: () => {},
    dispose: () => {},
  };
  return {
    editor: {
      defineTheme: () => {},
      create: (_host: any, o: any) => { caps.options.push(o); return fakeEditor; },
      setTheme: () => {},
      setModelMarkers: () => {},
    },
    languages: {
      register: (d: { id: string }) => { caps.langs.push(d.id); },
      setMonarchTokensProvider: () => {},
      setLanguageConfiguration: () => {},
      json: { jsonDefaults: { setDiagnosticsOptions: () => {} } },
      CompletionItemKind: { Property: 9, Snippet: 27, Field: 3, Keyword: 17 },
      CompletionItemInsertTextRule: { InsertAsSnippet: 4 },
    },
    KeyMod: { CtrlCmd: 2048 },
    KeyCode: { Enter: 3 },
    MarkerSeverity: { Hint: 1, Warning: 8 },
  };
});
vi.mock('monaco-editor/esm/vs/basic-languages/sql/sql.contribution', () => ({}));
vi.mock('monaco-editor/esm/vs/language/json/monaco.contribution', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/folding/browser/folding', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/find/browser/findController', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/format/browser/formatActions', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/suggest/browser/suggestController', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/hover/browser/hoverContribution', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/bracketMatching/browser/bracketMatching', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/clipboard/browser/clipboard', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/contextmenu/browser/contextmenu', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/contrib/comment/browser/comment', () => ({}));
vi.mock('monaco-editor/esm/vs/editor/editor.worker?worker', () => ({ default: class {} }));
vi.mock('monaco-editor/esm/vs/language/json/json.worker?worker', () => ({ default: class {} }));

import MonacoEditor from '../components/MonacoEditor.vue';

const apps: ReturnType<typeof createApp>[] = [];

beforeEach(() => {
  document.body.innerHTML = '';
  localStorage.clear();
  caps.options.length = 0;
  caps.langs.length = 0;
});
afterEach(() => { while (apps.length) apps.pop()!.unmount(); });

describe('smartEditingOptions', () => {
  it('editor.create 携带智能编辑六件套 + quickSuggestions.strings 解锁', async () => {
    const app = createApp({ render: () => h(MonacoEditor as any, { modelValue: '{}' }) });
    apps.push(app);
    app.use(createPinia());
    const host = document.createElement('div');
    document.body.appendChild(host);
    app.mount(host);
    await nextTick();
    expect(caps.options.length).toBe(1);
    const o = caps.options[0];
    expect(o.autoClosingBrackets, '敲 { 自动补 }').toBe('languageDefined');
    expect(o.autoClosingQuotes, '敲 " 自动补闭引号').toBe('languageDefined');
    expect(o.autoSurround, '选中敲 "/括号自动包裹').toBe('languageDefined');
    expect(o.autoIndent).toBe('full');
    expect(o.formatOnPaste).toBe(true);
    expect(o.formatOnType).toBe(true);
    expect(o.bracketPairColorization).toEqual({ enabled: true });
    expect(o.quickSuggestions, '串内自动弹补全是关键解锁').toEqual({ other: true, strings: true, comments: false });
  });

  it('onMounted 触发 ensureLanguages（四自研语言注册）', async () => {
    /* ensureLanguages 模块级幂等（Task 1 已钉死二次调用零注册）——用例 1 的 mount 已消费唯一一次注册，
       故本用例 resetModules 重置 done 标志后动态取全新组件，独立观察首次注册。 */
    vi.resetModules();
    const { default: FreshMonacoEditor } = await import('../components/MonacoEditor.vue');
    const app = createApp({ render: () => h(FreshMonacoEditor as any, { modelValue: '{}' }) });
    apps.push(app);
    app.use(createPinia());
    const host = document.createElement('div');
    document.body.appendChild(host);
    app.mount(host);
    await nextTick();
    expect(caps.langs).toEqual(['lucene', 'painless', 'ndjson', 'synonyms']);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/smartEditingOptions.spec.ts
```

Expected: FAIL——`o.autoClosingBrackets` 为 undefined、`caps.langs` 为空（ensureLanguages 未被调用）。

- [ ] **Step 3: MonacoEditor.vue 三处修改**

**3a. import（L23 后追加一行）**：

```ts
import type { AssistItem, BodyKind } from '../utils/dslCompletionContext';
```
↓
```ts
import type { AssistItem, BodyKind } from '../utils/dslCompletionContext';
import { ensureLanguages } from '../utils/monacoLanguages';
```

**3b. onMounted 接线（L175-176）**：

```ts
onMounted(() => {
  ensureTheme();
```
↓
```ts
onMounted(() => {
  ensureTheme();
  ensureLanguages(); /* ux2：sql 官方包 + 4 自研 monarch（幂等，全实例共享一次注册） */
```

**3c. editor.create options 增补（L193-194）**：

```ts
    stickyScroll: { enabled: false },
  });
```
↓
```ts
    stickyScroll: { enabled: false },
    /* ux2 智能编辑六件套 + 串内自动弹补全（quickSuggestions.strings 是关键解锁——
       默认 false 时 dslAssist 只靠敲 " 触发；值位/数组位噪音由 dslKeyGuard 压住） */
    autoClosingBrackets: 'languageDefined',
    autoClosingQuotes: 'languageDefined',
    autoSurround: 'languageDefined',
    autoIndent: 'full',
    formatOnPaste: true,
    formatOnType: true,
    bracketPairColorization: { enabled: true },
    quickSuggestions: { other: true, strings: true, comments: false },
  });
```

- [ ] **Step 4: 两个既有 spec 的 stub 同步扩展（不同步会全红）**

**4a. `monacoDslAssist.spec.ts`**：
- L89 `vi.mock('monaco-editor/esm/vs/language/json/monaco.contribution', () => ({}));` 行后加一行：
  ```ts
  vi.mock('monaco-editor/esm/vs/basic-languages/sql/sql.contribution', () => ({}));
  ```
- editor.api stub 的 `languages` 对象内（L67 `registerCompletionItemProvider` 之后）加：
  ```ts
      /* ux2 Task 2：monacoLanguages 语言层注册面（ensureLanguages 随 onMounted 触发） */
      register: () => {},
      setMonarchTokensProvider: () => {},
      setLanguageConfiguration: () => {},
  ```

**4b. `dslAssistPenetration.spec.ts`**：同 4a 两处（该文件 stub 在 L43-87，contrib mock 在 L90-101）。

- [ ] **Step 5: 三 spec 绿 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/smartEditingOptions.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿（1302+ 新增 2）、typecheck 0 错。

- [ ] **Step 6: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/smartEditingOptions.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts; git commit -m "feat(ux2): Task 2 MonacoEditor 智能编辑 options 六件套 + 语言层接线"
```

---

### Task 3: dslAssist 裸词 range 左扩（串外裸词位整词替换，根治「识别不到」）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue`（search 分支 range 计算，L273 一带）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts`

**背景**：用户痛点②的另一半根因——`triggerCharacters: ['"']` 只靠引号触发；串外裸词位（敲 `mat` 无引号）守卫虽放行，但 range 起点=光标位，接受产 `mat"match"` 残壳（这正是 triggerCharacters 不敢配字母的根因）。Task 2 的 `quickSuggestions.strings:true` 已解锁字母自动弹，本 Task 根治 range：串外把起点左扩到词首。`triggerCharacters` 保持 `['"']` 不动（spec §1.2 明确）。

**关键设计决策**：左扩**自扫 `[\w.]`，不调 `model.getWordUntilPosition`**——monaco 默认 wordPattern 把 `.` 当分隔符，点分隔字段路径 `user.na` 只会覆盖 `na`，接受 `"user.name"` 产 `user."user.name"` 残壳；自扫则整段覆盖。附带收益：provider 不新增任何 model 方法调用，`suggest()` 的 model stub（`getValue`/`getOffsetAt`/`getPositionAt` 已齐）**零改动**。

- [ ] **Step 1: 写失败测试**

`monacoDslAssist.spec.ts` 中，在 ⑪ 用例收尾（L380-382，`expect(suggest('{"query": {"match": {"').map(i => i.label)).toEqual(['title', 'price']);\n  });`）之后、⑦ 用例（`it('⑦ none 档（非 query 区）恒空', ...`）之前，插入三个用例：

```ts
  it('⑫a ux2 裸词左扩·root 档：串外裸词位 range 左扩词首——敲 que 出 "query"，接受整词替换不产残壳', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{ que';
    const s = suggest(doc);
    expect(s.map(i => i.label), '串外裸词位 root 档照出（守卫 N-1 语义不变）').toEqual(ROOT_KEYS);
    const item = s.find(i => i.label === 'query');
    /* range=[词首 2, 光标 5)——覆盖已敲裸词 que 整段（无引号可含，insertText 自带引号） */
    expect(rangeOffsets(doc, item.range)).toEqual([2, doc.length]);
    expect(accept(doc, item)).toBe('{ "query"');
  });

  it('⑫b 裸词左扩·field 档：点分隔路径 user.na 整段覆盖（自扫 [\\w.] 不依赖 monaco wordPattern）', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => [{ path: 'user.name', type: 'keyword' }] } });
    const doc = '{"query": {"match": {user.na';
    const item = suggest(doc).find(i => i.label === 'user.name');
    expect(rangeOffsets(doc, item.range)).toEqual([doc.indexOf('user.na'), doc.length]);
    expect(accept(doc, item)).toBe('{"query": {"match": {"user.name"');
  });

  it('⑫c 裸词左扩·query-type 档：snippet 接受整词替换、不产 ma"match" 残壳', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{"query": {ma';
    const item = suggest(doc).find(i => i.label === 'match');
    expect(rangeOffsets(doc, item.range)).toEqual([doc.length - 2, doc.length]);
    const applied = acceptSnippet(doc, item);
    expect(applied).toContain('"match"');
    expect(applied).not.toContain('ma"');
  });
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoDslAssist.spec.ts
```

Expected: FAIL——⑫a range 断言拿到 `[5, 5]`（现状起点=光标位），期望 `[2, 5]`；⑫b/⑫c 同理拿到 `[光标, 光标]`。
（注：⑫b/⑫c doc 字面量原计划文本各多一个 `"`——带引号则光标在未闭合串内 inStr=true，永远走不到本 Task 的串外左扩新路径，红绿都不可能；已按 spec §1.2/§5「串外裸 key 位」语义删去，断言文本一字未动，探针实证期望偏移恰为去引号后值。）

- [ ] **Step 3: 实现——MonacoEditor.vue range 起点左扩**

锚点（L273，唯一——settings/mapping 分支用的是 `g.strStart`，此行是 `guard.strStart`）：

```ts
        const sp = model.getPositionAt(guard.strStart);
```

替换为：

```ts
        /* ux2 裸词左扩：串外裸词位 range 左扩到词首（敲 que 出 "query"，接受整词替换不产 que"query" 残壳——
           用户痛点②「识别不到」的另一半根因：triggerCharacters 只靠 "，裸词位 range 起点=光标位）。
           自扫 [\w.]（不依赖 monaco wordPattern——点分隔字段路径 user.na 也整段覆盖）；
           串内形态不变（strStart=串起始引号）；空词（Ctrl+Space 空位）左扩 0——N-1/N-2 回归不变。
           （串外 strStart===光标位是 dslKeyGuard L118-122 的既有语义。） */
        let startOff = guard.strStart;
        if (!guard.inStr) {
          while (startOff > 0 && /[\w.]/.test(doc[startOff - 1])) startOff--;
        }
        const sp = model.getPositionAt(startOff);
```

- [ ] **Step 4: 跑测试确认绿 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoDslAssist.spec.ts
```

Expected: PASS（⑫a/b/c 绿 + 既有 ①-⑪/N-1/N-2 全部不回归——N-1 空词位左扩 0、⑥ 守卫失败先于 range 计算、⑨ 串内形态跳过左扩，逻辑上均不受影响，但必须实跑坐实）。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 5: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -m "feat(ux2): Task 3 dslAssist 裸词 range 左扩——串外裸词位整词替换（自扫 [\\w.] 含点分隔路径）"
```

---

### Task 4: JSON quick fix——`utils/monacoJsonQuickFix.ts`（528 键加引号 / 519 删尾逗号）

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/utils/monacoJsonQuickFix.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue`（import 区 + onMounted L176 一带）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/codeActionQuickFix.spec.ts`
- Modify（stub 扩展，不加会全红）: `monacoDslAssist.spec.ts`、`dslAssistPenetration.spec.ts`、`smartEditingOptions.spec.ts`

**导入面决策**：本模块 `import * as monaco from 'monaco-editor/esm/vs/editor/editor.api'`（与 Task 1 的 `monacoLanguages.ts` 同一导入面；vite.config.ts 无 monaco alias，裸 `'monaco-editor'` 会走 editor.main 整链，editor.api 直入最省且测试 stub 单一）。

- [ ] **Step 1: 写失败测试**

新建 `src/__tests__/codeActionQuickFix.spec.ts`：

```ts
/** ux2 Task 4：JSON quick fix CodeActionProvider（全仓首注册）。
 *  - 528 →「键加双引号」：textEdit 包裹、isPreferred、diagnostics 回挂、幂等剥壳（已带半个引号不产双引号）；
 *  - 519 →「删除尾逗号」：textEdit 空串、不设 isPreferred；
 *  - 行不相交 marker 不出 action；getModelMarkers 过滤面钉死 { resource, owner:'json' }；
 *  - code 联合类型 {value} 归一 + code 缺席 message 兜底；无关 marker 不出；
 *  - ensureJsonQuickFixes 模块级幂等（二次调用零重复注册）。
 *  stub：vi.hoisted caps + editor.api mock（与 monacoLanguages.spec 同范式）。 */
import { describe, it, expect, beforeAll, beforeEach, vi } from 'vitest';

const caps = vi.hoisted(() => ({
  calls: [] as string[],
  provider: null as any,
  filter: null as any,
  markers: [] as any[],
}));

vi.mock('monaco-editor/esm/vs/editor/editor.api', () => ({
  languages: {
    registerCodeActionProvider: (lang: string, p: any) => {
      caps.calls.push(lang);
      caps.provider = p;
      return { dispose() {} };
    },
  },
  editor: {
    getModelMarkers: (filter: any) => { caps.filter = filter; return caps.markers; },
  },
}));

import { ensureJsonQuickFixes } from '../utils/monacoJsonQuickFix';

const URI = { toString: () => 'inmemory://test/1' };

/** 单行文档 fake model：getValueInRange 按 1 基列切片（marker range 当 IRange 用） */
function fakeModel(line: string) {
  return {
    uri: URI,
    getValueInRange: (r: any) => line.slice(r.startColumn - 1, r.endColumn - 1),
  };
}

function marker(patch: Record<string, any>) {
  return {
    startLineNumber: 1, startColumn: 2, endLineNumber: 1, endColumn: 7,
    message: '', severity: 8, owner: 'json', ...patch,
  };
}

/* 覆盖整行的触发选区（provideCodeActions 第二参） */
const RANGE = { startLineNumber: 1, startColumn: 1, endLineNumber: 1, endColumn: 30 };

describe('monacoJsonQuickFix', () => {
  beforeAll(() => { ensureJsonQuickFixes(); });
  beforeEach(() => { caps.markers = []; caps.filter = null; });

  it('注册面：json 恰注册一次（ensureJsonQuickFixes 幂等，二次调用零重复）', () => {
    ensureJsonQuickFixes();
    expect(caps.calls).toEqual(['json']);
    expect(caps.provider).toBeTruthy();
  });

  it('528 →「键加双引号」：textEdit 包裹、isPreferred、diagnostics 回挂、过滤面 owner=json', () => {
    /* 文档 `{match: 1}`：裸键 match 占列 2-7（1 基） */
    const m = marker({ message: 'Property keys must be doublequoted', code: '528' });
    caps.markers = [m];
    const list = caps.provider.provideCodeActions(fakeModel('{match: 1}'), RANGE);
    expect(caps.filter, 'getModelMarkers 必须按 owner json 过滤（es-dsl-lint marker 天然隔开）')
      .toEqual({ resource: URI, owner: 'json' });
    expect(list.actions.length).toBe(1);
    const a = list.actions[0];
    expect(a.title).toBe('键加双引号');
    expect(a.kind).toBe('quickfix');
    expect(a.isPreferred).toBe(true);
    expect(a.diagnostics).toEqual([m]);
    const edit = a.edit.edits[0];
    expect(edit.resource).toBe(URI);
    expect(edit.textEdit.range).toBe(m);
    expect(edit.textEdit.text, 'getValueInRange 切片出 match 后包裹').toBe('"match"');
  });

  it('528 幂等剥壳：marker range 已含半个引号（"match）→ 先剥再裹不产双引号', () => {
    const m = marker({ message: 'Property keys must be doublequoted', code: '528', startColumn: 2, endColumn: 8 });
    caps.markers = [m];
    /* 文档 `{"match: 1}`：列 2-8 切片出 '"match' */
    const a = caps.provider.provideCodeActions(fakeModel('{"match: 1}'), RANGE).actions[0];
    expect(a.edit.edits[0].textEdit.text).toBe('"match"');
  });

  it('519（code 形态 {value} 归一）→「删除尾逗号」：textEdit 空串、不设 isPreferred', () => {
    const m = marker({ message: 'Trailing comma', code: { value: '519' }, startColumn: 9, endColumn: 10 });
    caps.markers = [m];
    const list = caps.provider.provideCodeActions(fakeModel('{"a": 1,}'), RANGE);
    expect(list.actions.length).toBe(1);
    expect(list.actions[0].title).toBe('删除尾逗号');
    expect(list.actions[0].edit.edits[0].textEdit.text).toBe('');
    expect(list.actions[0].isPreferred, '519 不设首选').toBeUndefined();
  });

  it('行不相交 marker 不出 action', () => {
    const m = marker({ message: 'Property keys must be doublequoted', code: '528', startLineNumber: 5, endLineNumber: 5 });
    caps.markers = [m];
    expect(caps.provider.provideCodeActions(fakeModel('{match: 1}'), RANGE).actions).toEqual([]);
  });

  it('message 兜底：code 缺席但 message 命中仍出对应 fix；无关 marker 不出', () => {
    const noCode = marker({ message: 'Property keys must be doublequoted' });
    const trailing = marker({ message: 'Trailing comma', startColumn: 9, endColumn: 10 });
    const noise = marker({ message: 'Incorrect type. Expected "number".', code: '500' });
    caps.markers = [noCode, trailing, noise];
    const titles = caps.provider.provideCodeActions(fakeModel('{"a": 1,}'), RANGE)
      .actions.map((a: any) => a.title);
    expect(titles).toEqual(['键加双引号', '删除尾逗号']);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/codeActionQuickFix.spec.ts
```

Expected: FAIL——`../utils/monacoJsonQuickFix` 模块不存在。

- [ ] **Step 3: 实现 monacoJsonQuickFix.ts**

新建 `src/utils/monacoJsonQuickFix.ts`：

```ts
/**
 * ux2 Task 4：JSON 语言级 quick fix（全仓首个 CodeActionProvider，用户痛点③「No quick fixes available」根治）。
 *
 * 只处理 JSON LS 自产 marker（getModelMarkers { owner:'json' } 过滤——es-dsl-lint owner 天然隔开，
 * 其行内建议通道不动）：
 *  - 528 Property keys must be doublequoted →「键加双引号」（幂等剥壳：range 已含半个引号时先剥再裹，
 *    不产 "" 双引号；isPreferred 浮到 quick fix 列表首）
 *  - 519 Trailing comma →「删除尾逗号」
 * code 联合类型归一（string | { value }）；code 缺席时 message 兜底（跨 monaco 版本 code 漂移防御）。
 * 行相交过滤：provideCodeActions 的 range=当前选区/光标行，不相交的 marker 不出 action。
 *
 * 幂等：模块级 flag——MonacoEditor onMounted 每实例都会调，注册仅一次（provider 是语言级，非实例级）。
 */
import * as monaco from 'monaco-editor/esm/vs/editor/editor.api';

let registered = false;

export function ensureJsonQuickFixes(): void {
  if (registered) return;
  registered = true;
  monaco.languages.registerCodeActionProvider('json', {
    provideCodeActions(model: monaco.editor.ITextModel, range: monaco.Range): monaco.languages.CodeActionList {
      const markers = monaco.editor.getModelMarkers({ resource: model.uri, owner: 'json' });
      const actions: monaco.languages.CodeAction[] = [];
      for (const m of markers) {
        if (!intersects(m, range)) continue;
        const code = markerCode(m);
        if (code === '528' || /doublequoted/i.test(m.message)) {
          const raw = model.getValueInRange(m).replace(/^"+|"+$/g, '');
          if (!raw) continue;
          actions.push({
            title: '键加双引号',
            kind: 'quickfix',
            isPreferred: true,
            diagnostics: [m],
            edit: {
              edits: [{
                resource: model.uri,
                textEdit: { range: m, text: '"' + raw + '"' },
              }],
            },
          });
        } else if (code === '519' || /trailing comma/i.test(m.message)) {
          actions.push({
            title: '删除尾逗号',
            kind: 'quickfix',
            diagnostics: [m],
            edit: {
              edits: [{
                resource: model.uri,
                textEdit: { range: m, text: '' },
              }],
            },
          });
        }
      }
      return { actions, dispose: () => {} };
    },
  });
}

/** IMarker.code 联合类型归一：string | { value: string } | undefined → string */
function markerCode(m: monaco.editor.IMarker): string {
  const c = m.code;
  if (c == null) return '';
  return typeof c === 'string' ? c : c.value;
}

/** 行相交过滤（provideCodeActions range=当前选区/光标行） */
function intersects(m: monaco.editor.IMarker, r: monaco.IRange): boolean {
  return m.startLineNumber <= r.endLineNumber && m.endLineNumber >= r.startLineNumber;
}
```

- [ ] **Step 4: MonacoEditor.vue 接线（两处）**

**4a. import 区**：在 Task 2 加的 `import { ensureLanguages } from '../utils/monacoLanguages';` 行后再加一行：

```ts
import { ensureJsonQuickFixes } from '../utils/monacoJsonQuickFix';
```

**4b. onMounted**：在 Task 2 加的 `ensureLanguages();` 行后再加一行：

```ts
  ensureJsonQuickFixes(); /* ux2 Task 4：JSON quick fix 语言级注册（模块级幂等） */
```

- [ ] **Step 5: 三个 editor.api stub spec 同步扩展（不同步会全红）**

MonacoEditor onMounted 现在会调到 `monaco.languages.registerCodeActionProvider`——凡 stub 了 editor.api 且挂载真实 MonacoEditor 的 spec，languages stub 都必须补这个方法：

**5a. `monacoDslAssist.spec.ts`**：languages stub 内（Task 2 加的 `setLanguageConfiguration: () => {},` 之后）加：

```ts
      registerCodeActionProvider: () => ({ dispose() {} }), /* ux2 Task 4：quick fix 注册面 */
```

**5b. `dslAssistPenetration.spec.ts`**：languages stub 内同位置加同一行。

**5c. `smartEditingOptions.spec.ts`**（Task 2 新建）：languages stub 内同位置加同一行。

组件 stub 范式的 spec（devtoolsSmartAssist 等）不加载真实 MonacoEditor，无需改动。

- [ ] **Step 6: 四 spec 绿 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/codeActionQuickFix.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts src/__tests__/smartEditingOptions.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 7: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/utils/monacoJsonQuickFix.ts es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/codeActionQuickFix.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/smartEditingOptions.spec.ts; git commit -m "feat(ux2): Task 4 JSON quick fix——528 键加双引号 / 519 删尾逗号 CodeActionProvider"
```

---

### Task 5: 旧 `registerCompletion` 裸词 provider 退役（双打根因清除）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue`（删 L170 / L314-341 / L402 / L406 共 4 处）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue`（删 L598 一行）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts`（用例⑬ + 2 处注释更新）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts`（L135 注释更新）

**背景**：用户痛点②截图里带「DSL」标签的裸词候选就是旧体系产物——`registerCompletion`（26 关键字 `insertText: k` 无引号、无守卫）经 DslQueryView L598 的 watch 与新 dslAssist **双打在同一实例**。能力承接已完备：26 裸词 ⊂ ROOT_KEYS + QUERY_SNIPPETS（且带引号/snippet/守卫），字段档由 dslAssist `fields()` 覆盖（且 Task 3 后裸词位也能干净接受）。spec §1.3 裁定：整体退役。

**前置事实**：`fieldList` computed（DslQueryView L593-597）被模板 L45 `v-if="!fieldList.length"` 消费——**保留**；只删 L598 的 watch 行。全仓 `registerCompletion` 代码引用仅 DslQueryView L598 一处（已 grep 坐实）。

- [ ] **Step 1: 写失败测试——用例⑬（退役前红灯：现状旧 provider 会注册）**

`monacoDslAssist.spec.ts` 中，在 ⑧ 用例（`it('⑧ DslQueryView 冒烟：...` 整块，L389-411）之后、describe 收尾（L412 `});`）之前插入：

```ts
  it('⑬ ux2 旧 registerCompletion 退役：DslQueryView 挂载后零 [\'"\',\'.\'] 签名 provider（双打根因清除）', async () => {
    /* 同 ⑧ 挂载路径（视图编辑器区有 store.pickedIdx 门控——预置工作索引） */
    localStorage.setItem('es_picked', 'idx-a');
    const pinia = createPinia();
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/', component: { template: '<div/>' } }],
    });
    await router.push('/');
    await router.isReady();
    const app = createApp({ render: () => h(DslQueryView) });
    apps.push(app);
    app.use(pinia);
    app.use(router);
    const host = document.createElement('div');
    document.body.appendChild(host);
    app.mount(host);
    await settle();
    const legacy = registrations().filter(r => {
      const tc = r.provider?.triggerCharacters;
      return Array.isArray(tc) && tc.length === 2 && tc[0] === '"' && tc[1] === '.';
    });
    expect(legacy, '旧裸词 provider（签名 [\'"\',\'.\']）必须零注册').toEqual([]);
    expect(dslRegs().length, 'dslAssist 仍恰 1 条（⑧ 不回归）').toBe(1);
  });
```

同步更新文件头用例清单注释（L15 的 ⑧ 行之后）加一行：

```
 *   ⑬ ux2：旧 registerCompletion（['"','.'] 裸词 provider）退役——DslQueryView 挂载后零该签名注册。
```

同时补 Task 3 遗漏的 ⑫ 行（头清单必须与套件一致——⑫a/b/c 已随 Task 3 落地但头清单未记，控制器裁定随本任务补上，在 ⑪ 行块之后加）：

```
 *   ⑫ ux2 裸词左扩（Task 3）：串外裸词位 range 左扩词首——root/field（含点分隔路径整段覆盖）/
 *      query-type（snippet 接受不产 ma"match" 残壳）三档。
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoDslAssist.spec.ts
```

Expected: FAIL——⑬ 拿到 1 条旧签名注册（L598 watch 现状触发）。

- [ ] **Step 3: 退役删除（MonacoEditor.vue 4 处 + DslQueryView.vue 1 处）**

**3a. MonacoEditor.vue 删 L170**：

```ts
let completionDisposable: monaco.IDisposable | null = null;
```

**3b. MonacoEditor.vue 删 L314-341**（含 L314 注释行——整块函数，连同函数后空行，保持 `function format()` 前只一个空行间隔）：

```ts
/** 注册字段+DSL 关键字补全 */
function registerCompletion(fields: string[]) {
  completionDisposable?.dispose();
  completionDisposable = monaco.languages.registerCompletionItemProvider('json', {
    triggerCharacters: ['"', '.'],
    provideCompletionItems(model, position) {
      const word = model.getWordUntilPosition(position);
      const range = new monaco.Range(position.lineNumber, word.startColumn, position.lineNumber, word.endColumn);
      const keywords = [
        'query', 'match_all', 'match', 'match_phrase', 'term', 'terms', 'range', 'bool',
        'must', 'should', 'must_not', 'filter', 'aggs', 'terms', 'date_histogram',
        'size', 'from', 'sort', '_source', 'track_total_hits', 'highlight', 'profile',
        'gte', 'lte', 'gt', 'lt', 'calendar_interval', 'fixed_interval', 'field', 'format',
      ];
      const items = [
        ...keywords.map(k => ({
          label: k, kind: monaco.languages.CompletionItemKind.Keyword,
          insertText: k, range, detail: 'DSL',
        })),
        ...fields.map(f => ({
          label: f, kind: monaco.languages.CompletionItemKind.Field,
          insertText: f, range, detail: '字段',
        })),
      ];
      return { suggestions: items };
    },
  });
}
```

**3c. MonacoEditor.vue 删 L402**（onBeforeUnmount 内）：

```ts
  completionDisposable?.dispose();
```

**3d. MonacoEditor.vue L406 defineExpose 摘项**：

```ts
defineExpose({ registerCompletion, format, insertSnippet, setGutterChips, setMarkers, getEditor: () => editor });
```

改为：

```ts
defineExpose({ format, insertSnippet, setGutterChips, setMarkers, getEditor: () => editor });
```

**3e. DslQueryView.vue 删 L598**（fieldList computed 保留——模板 L45 字段提示条消费）：

```ts
watch(fieldList, (f) => monacoRef.value?.registerCompletion(f), { immediate: true });
```

- [ ] **Step 4: 注释清理（2 个 spec 共 3 处）**

**4a. `monacoDslAssist.spec.ts` L126**：

```ts
/* dslAssist provider 签名：triggerCharacters 恰好 ['"']（既有 registerCompletion 是 ['"','.']，可区分） */
```

改为：

```ts
/* dslAssist provider 签名：triggerCharacters 恰好 ['"']（ux2 Task 5 后旧 ['"','.'] 裸词 provider 已退役——签名过滤保留作防御性区分） */
```

**4b. `monacoDslAssist.spec.ts` ⑧ 内 L408-409 注释**：

```ts
    /* W4-T14：视图主编辑器已接 dslAssist（fields 闭包 = useIndexFields/mappingDetail 出口）
       → dslAssist 签名注册恒为 1；既有 registerCompletion（['"','.']）不混入本签名过滤 */
```

改为：

```ts
    /* W4-T14：视图主编辑器已接 dslAssist（fields 闭包 = useIndexFields/mappingDetail 出口）
       → dslAssist 签名注册恒为 1（ux2：旧 ['"','.'] 裸词 provider 已退役，见 ⑬） */
```

**4c. `dslAssistPenetration.spec.ts` L135**：原文同 4a 旧文，改为同 4a 新文。

注：MonacoEditor.vue L129 的 W5-1 注释含「旧 registerCompletion 项」字样——那是带日期的真机机理历史记录，退役后反而更准确，**不动**。

- [ ] **Step 5: 跑测试确认绿 + 全仓 grep 坐实零代码引用 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```

Expected: PASS（⑬ 绿；② 的 dispose 断言、⑧ 的注册数断言不回归）。

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; Get-ChildItem src -Recurse -Include *.vue,*.ts | Select-String -Pattern 'registerCompletion' -SimpleMatch
```

Expected: 仅注释引用（monacoDslAssist.spec 头注释/L126/⑬ 用例、dslAssistPenetration.spec L135、MonacoEditor L129 历史注），零代码调用。

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错（defineExpose 摘项后无消费方报错——L598 已删）。

- [ ] **Step 6: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts; git commit -m "feat(ux2): Task 5 旧 registerCompletion 裸词 provider 退役——双打根因清除（dslAssist 全承接）"
```

---

### Task 6: 新增 template 档 + 6 个裸 Monaco 实例装配（ConfigValidator×2 / Mapping×2 / Templates / System）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts`（BodyKind L78 + 文件尾追加 templateKeyItems）
- Modify: `es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue`（L22 import + L218 分支 + L238 三元 + L214 注释）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/ConfigValidatorView.vue`（L54/L61 + script L140 后常量 + import type）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/MappingView.vue`（L84/L97 + script L144 后常量 + import type）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/TemplatesView.vue`（L110-116 + script L160 后常量 + import type）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/SystemView.vue`（L37 + script L185 后常量 + import type）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/dslCompletionContext.spec.ts`（import + template 用例）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts`（W6 describe 加 template 用例）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoAssistAttach.spec.ts`（新建）

**装配纪律复诵**（前置事实）：闭包常量必须在 setup 作用域声明（模板内联字面量走 `_ctx` 代理会 unwrap 坏掉）；`fields`/`bodyKind` 闭包现调现读；类型注解 `bodyKind: (): BodyKind => '...'` 需要 `import type { BodyKind }`。本 Task 6 个实例 `fields` 均给空数组函数（settings/mapping/template 档不消费 fields；SystemView search 档的 root/query-type 照出，field 档空列表——系统索引 mapping 不读，零降级）。

- [ ] **Step 1: 写失败测试 1/3——dslCompletionContext.spec.ts template 档用例**

L6 import 行：

```ts
import { bodyKindForPath, settingsKeyItems, mappingKeyItems, MAPPING_TYPES } from '../utils/dslCompletionContext';
```

改为：

```ts
import { bodyKindForPath, settingsKeyItems, mappingKeyItems, MAPPING_TYPES, templateKeyItems } from '../utils/dslCompletionContext';
```

在 mapping 档用例（L130-136 `it('mapping 档含 properties 骨架 snippet 与核心键', ...)`）之后加：

```ts
  it('ux2 template 档：八键齐、全 snippet、带中文 detail', () => {
    const items = templateKeyItems();
    expect(items.map(i => i.label)).toEqual([
      'index_patterns', 'priority', 'template', 'settings', 'mappings', 'aliases', 'composed_of', '_meta',
    ]);
    for (const it of items) {
      expect(it.snippet, it.label).toBe(true);
      expect(it.detail, it.label).toBeTruthy();
      expect(it.insertText.startsWith('"'), it.label).toBe(true);
    }
    /* 容器骨架钉：template 含 settings+mappings 双层；index_patterns 数组形态 */
    const tpl = items.find(i => i.label === 'template')!;
    expect(tpl.insertText).toContain('"settings"');
    expect(tpl.insertText).toContain('"mappings"');
    expect(items.find(i => i.label === 'index_patterns')!.insertText).toContain('["${1:');
  });
```

- [ ] **Step 2: 写失败测试 2/3——monacoDslAssist.spec.ts W6 describe 加 template 用例**

在 mapping 用例（L436-444 `it('mapping：键位出 properties 骨架...`）之后、none 用例（L446 `it('none：恒空列表...`）之前插入：

```ts
  it('template：串内键位出模板八键（全 Snippet + W5-1 双关），串外压住', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => [], bodyKind: () => 'template' } });
    const s = suggest('{\n  "\n}', 5);
    expect(s.map(i => i.label)).toEqual([
      'index_patterns', 'priority', 'template', 'settings', 'mappings', 'aliases', 'composed_of', '_meta',
    ]);
    for (const i of s) {
      expect(i.kind, i.label).toBe(Kind.Snippet);
      expect(i.insertTextRules, i.label).toBe(Rule.InsertAsSnippet);
      expect(i.filterText, `template 档 ${i.label} filterText 必须带 '"' 前缀`).toBe('"' + i.label);
      expect(i.sortText, `template 档 ${i.label} sortText 必须带 '!' 前缀`).toMatch(/^!/);
    }
    /* 串外空位压住——template 与 settings/mapping 同锁 inStr（L218 分支公共守卫） */
    expect(suggest('{  }', 2)).toEqual([]);
  });
```

- [ ] **Step 3: 写失败测试 3/3——新建 monacoAssistAttach.spec.ts（组件 stub 范式）**

新建 `src/__tests__/monacoAssistAttach.spec.ts`：

```ts
/**
 * ux2 Task 6：6 个裸 Monaco 实例装配渗透（组件 stub 范式——bodyKind/fields 是闭包，只有 props 捕获能断言）。
 *  ① ConfigValidatorView 双实例：settings 档 + mapping 档（fields 均空数组函数）；
 *  ② TemplatesView：点「新建 索引模板」进 newMode → editBody 挂 template 档；
 *  ③ MappingView：点「添加字段」开 modal → mapping 档；点「动态设置」开 modal → settings 档（NModal Teleport body）；
 *  ④ SystemView：查询窗 search 档（onMounted 自动 systemInspect+systemQuery——api mock 堵口）。
 * mount 范式同 devtoolsSmartAssist.spec.ts（手工 createApp+pinia+memory router+settle；
 * 弹层 Teleport 到 body——但 stub caps 在 setup 即捕获，与 DOM 落点无关）。
 */
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';
import { createRouter, createMemoryHistory } from 'vue-router';

vi.mock('../api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api')>();
  return {
    ...actual,
    api: {
      ...actual.api,
      setup: { ...actual.api.setup, status: () => Promise.resolve({ bound: true, mode: 'x', endpoint: null, appName: 't', hostVisible: true }) },
      /* 防御性 stub 挡真实 fetch 噪音（store.loadIndices 链路） */
      clusterIndices: () => Promise.resolve([]),
      overview: () => Promise.resolve({}),
      clusterHealth: () => Promise.resolve({}),
      mappingDetail: () => Promise.resolve({ raw: { properties: {} } }),
      /* 本 spec 四视图挂载出口 */
      templates: () => Promise.resolve({ index_templates: [], component_templates: [] }),
      clusterInspect: () => Promise.resolve({ mappings: {} }),
      systemInspect: () => Promise.resolve({}),
      systemQuery: () => Promise.resolve({ hits: [], total: 0, took: 1 }),
    },
  };
});

/* MonacoEditor 组件 stub：setup 捕获 props/emit 入档（断言 dslAssist 传递，不断言编辑器行为） */
const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));

import ConfigValidatorView from '../views/ConfigValidatorView.vue';
import TemplatesView from '../views/TemplatesView.vue';
import MappingView from '../views/MappingView.vue';
import SystemView from '../views/SystemView.vue';

const apps: ReturnType<typeof createApp>[] = [];

async function settle(n = 12) {
  for (let i = 0; i < n; i++) { await nextTick(); await Promise.resolve(); }
}

async function mountView(comp: any) {
  const pinia = createPinia();
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: { template: '<div/>' } }],
  });
  await router.push('/');
  await router.isReady();
  const app = createApp({ render: () => h(comp) });
  apps.push(app);
  app.use(pinia);
  app.use(router);
  const host = document.createElement('div');
  document.body.appendChild(host);
  app.mount(host);
  await settle();
  return { app, host };
}

function findBtn(root: ParentNode, text: string): HTMLButtonElement | undefined {
  return Array.from(root.querySelectorAll<HTMLButtonElement>('button'))
    .find(b => b.textContent?.includes(text));
}

/* dslAssist 契约断言辅助：存在 + fields/bodyKind 均函数（现调现读）+ 返回 bodyKind 当前值 */
function bodyKindOf(cap: any): string {
  expect(cap?.props?.dslAssist, 'dslAssist prop 必须传入').toBeTruthy();
  expect(typeof cap.props.dslAssist.fields, 'fields 必须是函数').toBe('function');
  expect(typeof cap.props.dslAssist.bodyKind, 'bodyKind 必须是函数').toBe('function');
  return cap.props.dslAssist.bodyKind();
}

beforeEach(() => {
  document.body.innerHTML = '';
  location.hash = '#/';
  localStorage.clear();
  sessionStorage.clear();
  monacoCaps.length = 0;
});

afterEach(() => {
  while (apps.length) apps.pop()!.unmount();
});

describe('ux2 Task 6 装配渗透', () => {
  it('① ConfigValidatorView：双栏 Monaco 各挂 settings/mapping 档，fields 空数组函数', async () => {
    await mountView(ConfigValidatorView);
    expect(monacoCaps.length, '双栏恰 2 枚 Monaco').toBe(2);
    expect(bodyKindOf(monacoCaps[0])).toBe('settings');
    expect(bodyKindOf(monacoCaps[1])).toBe('mapping');
    expect(monacoCaps[0].props.dslAssist.fields()).toEqual([]);
  });

  it('② TemplatesView：点「新建 索引模板」进 newMode → editBody 挂 template 档', async () => {
    const { host } = await mountView(TemplatesView);
    expect(monacoCaps.length, '未选模板/未新建前无 Monaco（v-if 门控）').toBe(0);
    findBtn(host, '新建 索引模板')!.click();
    await settle();
    expect(monacoCaps.length).toBe(1);
    expect(bodyKindOf(monacoCaps[0])).toBe('template');
  });

  it('②b TemplatesView 零降级门：component tab 新建 → bodyKind 降 none（八键对 component body 非法，ES 必 400）', async () => {
    const { host } = await mountView(TemplatesView);
    /* 切到组件模板 tab（tab 钮文本是英文 component_template——TemplatesView L13 实证，全 DOM 按钮中唯一命中；
       「组件模板」中文文案仅出现在新建钮、切 tab 后才渲染，不能作选择器——修复轮 BLOCKED 裁决修订） */
    findBtn(host, 'component_template')!.click();
    await settle();
    findBtn(host, '新建 组件模板')!.click();
    await settle();
    expect(monacoCaps.length, 'component tab 新建出 1 枚 Monaco').toBe(1);
    expect(bodyKindOf(monacoCaps[0]), 'component tab 必须降 none（quality 裁决：六键顶层非法）').toBe('none');
  });

  it('③ MappingView：添加字段 modal → mapping 档；动态设置 modal → settings 档', async () => {
    /* 视图有 store.pickedIdx 门控（EmptyState）——预置工作索引 */
    localStorage.setItem('es_picked', 'idx-a');
    const { host } = await mountView(MappingView);
    findBtn(host, '添加字段')!.click();
    await settle();
    expect(monacoCaps.length, '添加字段 modal 出 1 枚').toBe(1);
    expect(bodyKindOf(monacoCaps[0])).toBe('mapping');
    findBtn(host, '动态设置')!.click();
    await settle();
    expect(monacoCaps.length, '动态设置 modal 再出 1 枚（两 modal 不互关）').toBe(2);
    expect(bodyKindOf(monacoCaps[1])).toBe('settings');
  });

  it('④ SystemView：查询窗挂 search 档', async () => {
    await mountView(SystemView);
    expect(monacoCaps.length).toBeGreaterThanOrEqual(1);
    expect(bodyKindOf(monacoCaps[0])).toBe('search');
  });
});
```

- [ ] **Step 4: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/monacoAssistAttach.spec.ts
```

Expected: FAIL——`templateKeyItems` 未导出；template 档出空；4 视图 dslAssist prop 全 undefined（bodyKindOf 首个断言炸）。

- [ ] **Step 5: 实现——dslCompletionContext.ts（BodyKind + templateKeyItems）**

**5a. L78 BodyKind 联合类型加 'template'**：

```ts
export type BodyKind = 'search' | 'settings' | 'mapping' | 'none';
```

改为：

```ts
export type BodyKind = 'search' | 'settings' | 'mapping' | 'template' | 'none';
```

**5b. 文件尾（mappingKeyItems L103-114 之后）追加**：

```ts
/* ux2 Task 6：index_template / component_template body 键档（TemplatesView editBody 用）。
   八键全 snippet 骨架——模板 body 键集封闭且层级固定，骨架比裸键名省事；
   component_template 同用（其 body={ template: {...} } 子集，容器骨架兼容）。 */
export function templateKeyItems(): AssistItem[] {
  return [
    { label: 'index_patterns', detail: '索引名匹配模式（新索引自动套用本模板）', snippet: true,
      insertText: '"index_patterns": ["${1:logs-*}"]' },
    { label: 'priority', detail: '模板优先级（多模板命中时大者胜）', snippet: true,
      insertText: '"priority": ${1:100}' },
    { label: 'template', detail: '模板主体容器（settings/mappings/aliases 都装在这里面）', snippet: true,
      insertText: '"template": {\n  "settings": {\n    "${1:number_of_shards}": "${2:1}"\n  },\n  "mappings": {\n    "properties": {\n      "${3:field}": { "type": "${4:keyword}" }\n    }\n  }\n}' },
    { label: 'settings', detail: '索引设置容器（number_of_shards/number_of_replicas 等）', snippet: true,
      insertText: '"settings": {\n  "number_of_shards": "${1:1}",\n  "number_of_replicas": "${2:1}"\n}' },
    { label: 'mappings', detail: '字段映射容器（properties 结构）', snippet: true,
      insertText: '"mappings": {\n  "properties": {\n    "${1:field}": { "type": "${2:keyword}" }\n  }\n}' },
    { label: 'aliases', detail: '索引别名容器（新索引自动挂别名）', snippet: true,
      insertText: '"aliases": {\n  "${1:alias}": {}\n}' },
    { label: 'composed_of', detail: '组合 component_template 名清单（按序叠加）', snippet: true,
      insertText: '"composed_of": ["${1:component-template}"]' },
    { label: '_meta', detail: '模板自定义元数据（用途/负责人等备注）', snippet: true,
      insertText: '"_meta": {\n  "${1:description}": "${2:用途说明}"\n}' },
  ];
}
```

- [ ] **Step 6: 实现——MonacoEditor.vue 三处（template 档接入分派）**

**6a. L22 import 加 templateKeyItems**：

```ts
import { dslContext, QUERY_SNIPPETS, ROOT_KEYS, settingsKeyItems, mappingKeyItems } from '../utils/dslCompletionContext';
```

改为：

```ts
import { dslContext, QUERY_SNIPPETS, ROOT_KEYS, settingsKeyItems, mappingKeyItems, templateKeyItems } from '../utils/dslCompletionContext';
```

**6b. L218 分支条件 + L214 注释**：

```ts
           settings/mapping 仅串内键位出档（值位/串外压住——设置值枚举形态各异，出档易误导）；
```

改为：

```ts
           settings/mapping/template 仅串内键位出档（值位/串外压住——设置值枚举形态各异，出档易误导）；
```

```ts
        if (bk === 'settings' || bk === 'mapping') {
```

改为：

```ts
        if (bk === 'settings' || bk === 'mapping' || bk === 'template') {
```

**6c. L238 三元扩展**：

```ts
          const items: AssistItem[] = bk === 'settings' ? settingsKeyItems() : mappingKeyItems();
```

改为：

```ts
          const items: AssistItem[] = bk === 'settings' ? settingsKeyItems() : bk === 'mapping' ? mappingKeyItems() : templateKeyItems();
```

- [ ] **Step 7: 实现——4 视图 6 实例装配（每处给精确原文替换）**

**7a. ConfigValidatorView.vue**：

模板 L54：
```vue
        <MonacoEditor v-model="settingsText" height="300px" @execute="doValidate(true)" />
```
改为：
```vue
        <MonacoEditor v-model="settingsText" height="300px" :dsl-assist="cvSettingsAssist" @execute="doValidate(true)" />
```

模板 L61：
```vue
        <MonacoEditor v-model="mappingText" height="300px" @execute="doValidate(true)" />
```
改为：
```vue
        <MonacoEditor v-model="mappingText" height="300px" :dsl-assist="cvMappingAssist" @execute="doValidate(true)" />
```

script import 区（L136 `import { friendlyEsError } from '../utils/esError';` 后）加：
```ts
import type { BodyKind } from '../utils/dslCompletionContext';
```

script L140 `const mappingText = ref('');` 后加：
```ts
/* ux2 Task 6：双栏挂 dslAssist 语义档（W6 现成 settings/mapping 分档；闭包常量 setup 作用域纪律） */
const cvSettingsAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'settings' };
const cvMappingAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'mapping' };
```

**7b. MappingView.vue**：

模板 L84：
```vue
      <MonacoEditor v-model="newMapping" height="220px" />
```
改为：
```vue
      <MonacoEditor v-model="newMapping" height="220px" :dsl-assist="mpMappingAssist" />
```

模板 L97：
```vue
      <MonacoEditor v-model="newSettings" height="180px" />
```
改为：
```vue
      <MonacoEditor v-model="newSettings" height="180px" :dsl-assist="mpSettingsAssist" />
```

script import 区（L142 `import SettingsGrid from '../components/SettingsGrid.vue';` 后）加：
```ts
import type { BodyKind } from '../utils/dslCompletionContext';
```

script L144 `const store = useAppStore();` 后加：
```ts
/* ux2 Task 6：两个 n-modal 编辑器挂 dslAssist（mapping 骨架/settings 键，W6 现成分档） */
const mpMappingAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'mapping' };
const mpSettingsAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'settings' };
```

**7c. TemplatesView.vue**：

模板 L110-116：
```vue
        <MonacoEditor
          v-if="selected || newMode"
          v-model="editBody"
          language="json"
          :height="newMode ? 'calc(100% - 82px)' : 'calc(100% - 42px)'"
          @keydown="onEditorKey"
        />
```
改为：
```vue
        <MonacoEditor
          v-if="selected || newMode"
          v-model="editBody"
          language="json"
          :height="newMode ? 'calc(100% - 82px)' : 'calc(100% - 42px)'"
          :dsl-assist="tplAssist"
          @keydown="onEditorKey"
        />
```

script import 区（L142 `import { friendlyEsError } from '../utils/esError';` 后）加：
```ts
import type { BodyKind } from '../utils/dslCompletionContext';
```

script L160 `const editBody = ref('');` 后加：
```ts
/* ux2 Task 6：模板 body 挂新增 template 档（index_patterns/priority/template 容器等八键全 snippet）。
   零降级门（Task 6 quality 审查裁决）：component tab（顶层仅 template/version/_meta 合法）与
   legacy 模式（settings/mappings 顶层、order 非 priority）下八键会致 ES 400——降 'none' 不出档。 */
const tplAssist = {
  fields: (): { path: string; type: string }[] => [],
  bodyKind: (): BodyKind => (legacy.value || tab.value === 'component' ? 'none' : 'template'),
};
```

**7d. SystemView.vue**：

模板 L37：
```vue
      <MonacoEditor v-model="dsl" height="150px" @execute="run" />
```
改为：
```vue
      <MonacoEditor v-model="dsl" height="150px" :dsl-assist="sysAssist" @execute="run" />
```

script import 区（L100 `import SkeletonBox from '../components/SkeletonBox.vue';` 后）加：
```ts
import type { BodyKind } from '../utils/dslCompletionContext';
```

script L185（`const whichIndex = computed(...)` 行）后加：
```ts
/* ux2 Task 6：系统索引查询窗挂 search 档（root/query-type 照出；field 档空——系统索引 mapping 不读） */
const sysAssist = { fields: (): { path: string; type: string }[] => [], bodyKind: (): BodyKind => 'search' };
```

- [ ] **Step 8: 三 spec 绿 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/monacoAssistAttach.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 9: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/views/ConfigValidatorView.vue es-rebuild-spring-boot-starter/console/src/views/MappingView.vue es-rebuild-spring-boot-starter/console/src/views/TemplatesView.vue es-rebuild-spring-boot-starter/console/src/views/SystemView.vue es-rebuild-spring-boot-starter/console/src/__tests__/dslCompletionContext.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoAssistAttach.spec.ts; git commit -m "feat(ux2): Task 6 template 档八键 + 6 裸 Monaco 实例装配（ConfigValidator/Mapping/Templates/System）"
```

---

### Task 7: SqlBridgeView 三栏 Monaco 化（SQL 高亮输入 + DSL/Lucene 只读输出）

**爆炸半径适配**：`threeStateContract.spec.ts` 仅以文件名字符串引用 SqlBridgeView（静态清单，不挂载组件）——零既有 spec 适配。本 Task 新建 1 spec。

**关键设计决策**（实施前必读，四处取舍都有硬依据）：

1. **SQL 栏 placeholder 退役、不迁 Monaco**——monaco 无 placeholder 概念，把示例 SQL 塞进 modelValue 会经 `usePref('sqlbridge.sql')`（L128，R44 草稿链路）持久化污染 localStorage。新手引导由模板 L12 现成「示例」按钮（loadSample）承接。
2. **DSL 栏空态占位用注释形态 `'// 点击一键转换后自动生成'`**——MonacoEditor ensureTheme 已配 `allowComments: true, comments: 'ignore', trailingCommas: 'ignore'`（L79-84），注释零红波浪；且 es-dark/es-light 主题均有 `comment` token 规则（L41/L64，灰斜体），视觉即占位。裸中文占位会被 `validate: true` 的 JSON LS 打红——不可接受。
3. **Lucene 栏占位保留裸中文**——lucene 是 Task 1 自研 monarch 语言，无 diagnostics 体系，任何文本零标记。
4. **`onKey` 整体退役**——textarea 的 Ctrl+Enter 由 MonacoEditor 内建 addAction（es-execute）承接，以 `@execute="doAll"` 出参，与 DslQueryView 等既有用法同构。onKey 全视图仅 L45 一处消费（已实锤），删函数零残留。

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/views/SqlBridgeView.vue`（模板 L45-46 / L66 / L83；script import L122 后；onKey L156-158；样式 L262-263）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/sqlBridgeMonaco.spec.ts`（新建）

- [ ] **Step 1: 写失败测试**

新建 `src/__tests__/sqlBridgeMonaco.spec.ts`：

```ts
/** ux2 Task 7：SqlBridgeView 三栏 Monaco 化渗透。
 *  组件 stub 范式同 monacoAssistAttach.spec（setup 捕获 props/emit 入档）。
 *  断言面：三实例语言/只读/高度契约 + 空态占位形态 + execute→doAll 链路 + DSL 栏联动。 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';
import { createRouter, createMemoryHistory } from 'vue-router';

vi.mock('../api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api')>();
  return {
    ...actual,
    api: {
      ...actual.api,
      setup: { ...actual.api.setup, status: () => Promise.resolve({ bound: true, mode: 'x', endpoint: null, appName: 't', hostVisible: true }) },
      /* 防御性 stub 挡真实 fetch 噪音 */
      clusterIndices: () => Promise.resolve([]),
      overview: () => Promise.resolve({}),
      clusterHealth: () => Promise.resolve({}),
      /* 本 spec 两个出口（runSql 用例不走，留 spy 即可） */
      sqlTranslate: vi.fn(() => Promise.resolve({ size: 100, query: { match_all: {} } })),
      sqlLenient: vi.fn(() => Promise.resolve({})),
    },
  };
});

/* MonacoEditor 组件 stub：setup 捕获 props/emit 入档（props 是响应式对象，后读即现值） */
const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));

import { api } from '../api';
import SqlBridgeView from '../views/SqlBridgeView.vue';

const apps: ReturnType<typeof createApp>[] = [];

async function settle(n = 12) {
  for (let i = 0; i < n; i++) { await nextTick(); await Promise.resolve(); }
}

/* gotoQuery/gotoLucene 用 useRouter——必须挂 memory router（无 onMounted，挂载零网络） */
async function mountView() {
  const pinia = createPinia();
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: { template: '<div/>' } }],
  });
  await router.push('/');
  await router.isReady();
  const app = createApp({ render: () => h(SqlBridgeView) });
  apps.push(app);
  app.use(pinia);
  app.use(router);
  const host = document.createElement('div');
  document.body.appendChild(host);
  app.mount(host);
  await settle();
  return { app, host };
}

beforeEach(() => {
  document.body.innerHTML = '';
  location.hash = '#/';
  localStorage.clear();
  sessionStorage.clear();
  monacoCaps.length = 0;
  vi.clearAllMocks(); /* 清调用记录不清实现——sqlTranslate mock 返回值保活 */
});

afterEach(() => {
  while (apps.length) apps.pop()!.unmount();
});

describe('ux2 Task 7 SqlBridgeView 三栏 Monaco 化', () => {
  it('① 三实例装配：sql 可写 150px / json 只读 300px / lucene 只读 140px', async () => {
    await mountView();
    expect(monacoCaps.length, 'SQL/DSL/Lucene 三栏恰 3 枚 Monaco').toBe(3);
    expect(monacoCaps[0].props.language).toBe('sql');
    expect(monacoCaps[0].props.readonly, 'SQL 栏可写').toBeFalsy();
    expect(monacoCaps[0].props.height).toBe('150px');
    expect(monacoCaps[1].props.language).toBe('json');
    expect(monacoCaps[1].props.readonly).toBe(true);
    expect(monacoCaps[1].props.height).toBe('300px');
    expect(monacoCaps[2].props.language).toBe('lucene');
    expect(monacoCaps[2].props.readonly).toBe(true);
    expect(monacoCaps[2].props.height).toBe('140px');
  });

  it('② 空态占位：DSL 栏 // 注释形态（allowComments 配置下零红波浪），Lucene 栏人话占位', async () => {
    await mountView();
    expect(monacoCaps[1].props.modelValue).toBe('// 点击一键转换后自动生成');
    expect(monacoCaps[2].props.modelValue).toBe('（从 DSL 抽取 query_string 片段）');
  });

  it('③ execute（Ctrl+Enter）触发 doAll：sqlTranslate 收 query 体，DSL 栏联动输出', async () => {
    await mountView();
    monacoCaps[0].emit('update:modelValue', 'SELECT 1');
    await settle();
    monacoCaps[0].emit('execute');
    await settle();
    expect(api.sqlTranslate).toHaveBeenCalledTimes(1);
    expect(api.sqlTranslate).toHaveBeenCalledWith(JSON.stringify({ query: 'SELECT 1' }));
    expect(monacoCaps[1].props.modelValue).toContain('match_all');
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/sqlBridgeMonaco.spec.ts
```

Expected: FAIL——用例① `monacoCaps.length` 实际为 0（三栏还是 textarea/pre，视图未引入 MonacoEditor）。

- [ ] **Step 3: 实现——SqlBridgeView.vue 六处精确替换**

**3a. 模板 L45-46（SQL textarea → Monaco）**：

```vue
        <textarea v-model="sql" class="br-ta" spellcheck="false" @keydown="onKey" rows="6"
          placeholder='SELECT * FROM "my-index" WHERE status = &apos;ACTIVE&apos; LIMIT 100'></textarea>
```

改为：

```vue
        <MonacoEditor v-model="sql" language="sql" height="150px" @execute="doAll" />
```

**3b. 模板 L66（DSL pre → 只读 Monaco）**：

```vue
        <pre class="br-out">{{ dsl || '（点击一键转换后自动生成）' }}</pre>
```

改为：

```vue
        <MonacoEditor :model-value="dsl || '// 点击一键转换后自动生成'" language="json" :readonly="true" height="300px" />
```

**3c. 模板 L83（Lucene pre → 只读 Monaco）**：

```vue
        <pre class="br-out">{{ lucene || '（从 DSL 抽取 query_string 片段）' }}</pre>
```

改为：

```vue
        <MonacoEditor :model-value="lucene || '（从 DSL 抽取 query_string 片段）'" language="lucene" :readonly="true" height="140px" />
```

**3d. script import（L122 后）**：

```ts
import { usePref } from '../composables/urlState';

const store = useAppStore();
```

改为：

```ts
import { usePref } from '../composables/urlState';
import MonacoEditor from '../components/MonacoEditor.vue';

const store = useAppStore();
```

**3e. 删 onKey（L156-158，Ctrl+Enter 已由 @execute 承接）**：

```ts
function onKey(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); doAll(); }
}

async function doAll() {
```

改为：

```ts
async function doAll() {
```

**3f. 删样式（L262-263，两处均无消费方）**：

```css
.br-ta { flex: 1; min-height: 120px; padding: 10px 12px; font-family: var(--mono); font-size: 12px; line-height: 1.5; background: var(--code-bg); color: var(--fg); border: 0; resize: vertical; box-sizing: border-box; outline: none; }
.br-out { flex: 1; min-height: 120px; margin: 0; padding: 10px 12px; font-family: var(--mono); font-size: 11px; background: var(--code-bg); overflow: auto; max-height: 400px; white-space: pre-wrap; }
```

改为：（整两行删除，不留空行——上一行 .br-meta 与下一行 .br-result 自然衔接）

- [ ] **Step 4: 跑测试确认绿**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/sqlBridgeMonaco.spec.ts
```

Expected: PASS（3 用例）。

- [ ] **Step 5: 全量回归 + typecheck**

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿（基线 78 文件 1302 + 本 Task 新增 3）、typecheck 0 错。

- [ ] **Step 6: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/views/SqlBridgeView.vue es-rebuild-spring-boot-starter/console/src/__tests__/sqlBridgeMonaco.spec.ts; git commit -m "feat(ux2): Task 7 SqlBridgeView 三栏 Monaco 化（sql 高亮输入 + json/lucene 只读输出，Ctrl+Enter 换 @execute）"
```

---

### Task 8: SqlConsole + ReindexPreview 换壳 + 语言渗透 spec 落地（monacoLanguagePenetration）

**爆炸半径适配**（全部实锤）：
- `rebuildThreeState.spec.ts` 挂 ReindexPreviewView（L76 import）——**无 MonacoEditor stub，本 Task 加**；该 spec 对 `.rp-ta` 零驱动（grep 0 命中），只加 stub 不改用例。
- `SqlConsoleView` 无任何 spec import（grep 实锤）——零适配。
- 本 Task 新建 `monacoLanguagePenetration.spec.ts`——**一份文件管 Task 8+9 全部换壳视图**：mock 面本 Task 一次给全（含 Task 9 才用的 `listStoredScripts`/`adhoc.jobs`），Task 9 只追加用例、零改 mock 区。

**关键设计决策**：

1. **SqlConsole placeholder 退役**——「示例」按钮（L12 loadSample）+ 常用模板卡（L49-57 六条 TEMPLATES）双承接；`useDraft('sql-console.sql')`（L174，R53 草稿链路）不许占位文本污染。
2. **SqlConsole `onKey` 退役**——Ctrl+Enter 由 `@execute="doRun"` 承接（onKey 全文仅 L45 一处消费，实锤）。
3. **ReindexPreview queryBody 空态不存在**——`useDraft('reindex-preview.query', match_all 骨架)`（L104）有默认值，placeholder 本就不可见；rp-snips 四骨架按钮（L17-22）承接教学。
4. **rpAssist 接线纪律**——`useIndexFields(() => source.value || store.pickedIdx || '')`（源索引优先，回退侧栏选中）+ `watch(source, ensure, { immediate: true })`（ensure 幂等、竞态守卫内置、空索引早退零网络，useIndexFields L33-58 实锤）；闭包常量 setup 作用域纪律同 DslQueryView L568-570。

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/views/SqlConsoleView.vue`（模板 L45-46；import L170 后；onKey L247-249；样式 L407）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/ReindexPreviewView.vue`（模板 L15-16；imports L90/L97 后；rpAssist L107 后；样式 L194-195）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/rebuildThreeState.spec.ts`（L72 后加 stub）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguagePenetration.spec.ts`（新建）

- [ ] **Step 1: 写失败测试**

新建 `src/__tests__/monacoLanguagePenetration.spec.ts`：

```ts
/** ux2 Task 8/9：换壳视图 Monaco 语言/高度/只读契约渗透（一份文件管两个 Task）。
 *  组件 stub 范式同 devtoolsSmartAssist L57-67（setup 闭包迟引用 monacoCaps，无 TDZ）。
 *  mock 面一次给全（含 Task 9 视图的 listStoredScripts/adhoc.jobs）——Task 9 只加用例零改本区。 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';
import { createRouter, createMemoryHistory } from 'vue-router';

vi.mock('../api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api')>();
  return {
    ...actual,
    api: {
      ...actual.api,
      setup: { ...actual.api.setup, status: () => Promise.resolve({ bound: true, mode: 'x', endpoint: null, appName: 't', hostVisible: true }) },
      /* 防御性 stub 挡真实 fetch 噪音（store.loadIndices / IndexPicker 链路） */
      clusterIndices: () => Promise.resolve([]),
      overview: () => Promise.resolve({}),
      clusterHealth: () => Promise.resolve({}),
      /* useIndexFields 出口（ReindexPreview rpAssist；空 properties → fields []） */
      mappingDetail: () => Promise.resolve({ raw: { properties: {} } }),
      /* Task 8 用例①：doRun 走 sqlLenient（usePref('sql.lenient', true) 默认 true） */
      sqlLenient: vi.fn(() => Promise.resolve({ columns: [], rows: [] })),
      sqlJson: vi.fn(() => Promise.resolve({ columns: [], rows: [] })),
      /* Task 9 用例③：PainlessLab onMounted(loadStored) 出口（L178 r?.scripts 形态） */
      listStoredScripts: () => Promise.resolve({ scripts: {} }),
      /* Task 9 用例⑦：AdhocRebuild onMounted(loadJobs) 出口（L795 api.adhoc.jobs） */
      adhoc: { ...actual.api.adhoc, jobs: () => Promise.resolve([]) },
    },
  };
});

const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));

import { api } from '../api';
import SqlConsoleView from '../views/SqlConsoleView.vue';
import ReindexPreviewView from '../views/ReindexPreviewView.vue';

const apps: ReturnType<typeof createApp>[] = [];

async function settle(n = 12) {
  for (let i = 0; i < n; i++) { await nextTick(); await Promise.resolve(); }
}

async function mountView(comp: any, hash = '#/') {
  location.hash = hash;
  const pinia = createPinia();
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: { template: '<div/>' } }],
  });
  await router.push('/');
  await router.isReady();
  const app = createApp({ render: () => h(comp) });
  apps.push(app);
  app.use(pinia);
  app.use(router);
  const host = document.createElement('div');
  document.body.appendChild(host);
  app.mount(host);
  await settle();
  return { app, host };
}

beforeEach(() => {
  document.body.innerHTML = '';
  location.hash = '#/';
  localStorage.clear();
  sessionStorage.clear();
  monacoCaps.length = 0;
  vi.clearAllMocks(); /* 清调用记录不清实现 */
});

afterEach(() => {
  while (apps.length) apps.pop()!.unmount();
});

describe('ux2 Task 8 换壳渗透', () => {
  it('① SqlConsoleView：sql 可写 170px；execute 触发 doRun 走 sqlLenient（fetch_size 默认 200）', async () => {
    await mountView(SqlConsoleView, '#/sql');
    expect(monacoCaps.length, 'SQL 编辑器恰 1 枚 Monaco').toBe(1);
    expect(monacoCaps[0].props.language).toBe('sql');
    expect(monacoCaps[0].props.readonly, 'SQL 栏可写').toBeFalsy();
    expect(monacoCaps[0].props.height).toBe('170px');
    monacoCaps[0].emit('update:modelValue', 'SELECT 1');
    await settle();
    monacoCaps[0].emit('execute');
    await settle();
    expect(api.sqlLenient).toHaveBeenCalledTimes(1);
    expect(api.sqlLenient).toHaveBeenCalledWith(JSON.stringify({ query: 'SELECT 1', fetch_size: 200 }));
  });

  it('② ReindexPreviewView：json 220px + dslAssist search 档（fields 函数/空索引早退零网络）', async () => {
    await mountView(ReindexPreviewView, '#/reindex-preview');
    expect(monacoCaps.length, 'queryBody 编辑器恰 1 枚 Monaco').toBe(1);
    const cap = monacoCaps[0];
    expect(cap.props.language).toBe('json');
    expect(cap.props.height).toBe('220px');
    expect(cap.props.modelValue, 'useDraft 默认 match_all 骨架在位').toContain('match_all');
    expect(typeof cap.props.dslAssist?.fields, 'fields 必须是函数').toBe('function');
    expect(typeof cap.props.dslAssist?.bodyKind, 'bodyKind 必须是函数').toBe('function');
    expect(cap.props.dslAssist.bodyKind()).toBe('search');
    expect(cap.props.dslAssist.fields(), '无源索引时字段档空（ensure 空索引早退）').toEqual([]);
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguagePenetration.spec.ts
```

Expected: FAIL——两用例 `monacoCaps.length` 实际为 0（两视图未引入 MonacoEditor）。

- [ ] **Step 3: rebuildThreeState.spec.ts 加 MonacoEditor stub（先加后改视图，防全量红）**

L70-72 原文：

```ts
vi.mock('../composables/confirm', () => ({
  askConfirm: (...args: any[]) => askConfirmFn(...args),
}));
```

其后插入：

```ts
/* ux2 Task 8：ReindexPreview/ReindexAdvanced 换壳 Monaco——jsdom 不可用统一 stub（本组不断言编辑器行为，.rp-ta/.ra-t 零驱动实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

跑 `npx vitest run src/__tests__/rebuildThreeState.spec.ts` 确认**仍全绿**（stub 对未换壳视图零影响）。

- [ ] **Step 4: 实现——SqlConsoleView.vue 四处**

**4a. 模板 L45-46**：

```vue
        <textarea v-model="sql" @keydown="onKey" class="sq-ta" spellcheck="false"
          placeholder="SELECT * FROM &quot;my-index&quot; WHERE score > 60 ORDER BY ts DESC LIMIT 100" rows="8"></textarea>
```

改为：

```vue
        <MonacoEditor v-model="sql" language="sql" height="170px" @execute="doRun" />
```

**4b. import（L170 后）**：

```ts
import { copyText, fmtTime } from '../utils/format';

const store = useAppStore();
```

改为：

```ts
import { copyText, fmtTime } from '../utils/format';
import MonacoEditor from '../components/MonacoEditor.vue';

const store = useAppStore();
```

**4c. 删 onKey（L247-249）**：

```ts
function onKey(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); doRun(); }
}

function buildBody(): string {
```

改为：

```ts
function buildBody(): string {
```

**4d. 删样式（L407，唯一消费方已换壳）**：

```css
.sq-ta { width: 100%; padding: 10px 12px; font-family: var(--mono); font-size: 12px; line-height: 1.5; background: var(--code-bg); color: var(--fg); border: 0; resize: vertical; box-sizing: border-box; outline: none; }
```

整行删除。

- [ ] **Step 5: 实现——ReindexPreviewView.vue 四处**

**5a. 模板 L15-16**：

```vue
        <textarea v-model="queryBody" class="rp-ta mono" spellcheck="false"
          placeholder='{&#10;  "query": { "range": { "@timestamp": { "gte": "now-7d/d" } } }&#10;}'></textarea>
```

改为：

```vue
        <MonacoEditor v-model="queryBody" language="json" height="220px" :dsl-assist="rpAssist" />
```

**5b. imports 两处**：

L90：
```ts
import { ref, computed } from 'vue';
```
改为：
```ts
import { ref, computed, watch } from 'vue';
```

L96-97：
```ts
import IndexPicker from '../components/IndexPicker.vue';
import EmptyState from '../components/EmptyState.vue';
```
改为：
```ts
import IndexPicker from '../components/IndexPicker.vue';
import EmptyState from '../components/EmptyState.vue';
import MonacoEditor from '../components/MonacoEditor.vue';
import { useIndexFields } from '../composables/useIndexFields';
import type { BodyKind } from '../utils/dslCompletionContext';
```

**5c. rpAssist（L107 `const runErr = ref(''); ...` 整行后）**：

锚点原文：
```ts
const runErr = ref(''); // G3-B5：预估失败内联面板状态位——不再仅 toast 回落引导空态（R91b 同源）
```

其后插入：

```ts
/* ux2 Task 8：查询过滤器挂 dslAssist search 档——字段档吃 useIndexFields（源索引优先，回退侧栏
   选中）；ensure 幂等 + 竞态守卫内置 + 空索引早退零网络（useIndexFields L33-58）。
   闭包常量 setup 作用域纪律同 DslQueryView L568-570（模板内联对象字面量会被 _ctx 代理 unwrap）。 */
const { fields: rpFields, ensure: ensureRpFields } = useIndexFields(() => source.value || store.pickedIdx || '');
watch(source, () => { ensureRpFields(); }, { immediate: true });
const rpAssist = { fields: () => rpFields.value, bodyKind: (): BodyKind => 'search' };
```

**5d. 删样式（L194-195，两行均无消费方）**：

```css
.rp-ta { width: 100%; height: calc(100% - 60px); background: var(--bg2); color: var(--tx0); border: 1px solid var(--bd); border-radius: 6px; padding: 8px; font-size: 12px; resize: none; }
.rp-ta:focus { border-color: var(--ac); outline: none; }
```

两行整删。

- [ ] **Step 6: 三 spec 绿 + 全量绿 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguagePenetration.spec.ts src/__tests__/rebuildThreeState.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 7: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/views/SqlConsoleView.vue es-rebuild-spring-boot-starter/console/src/views/ReindexPreviewView.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguagePenetration.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/rebuildThreeState.spec.ts; git commit -m "feat(ux2): Task 8 SqlConsole/ReindexPreview 换壳（sql 高亮 + queryBody search 档）+ 语言渗透 spec 落地"
```

---

### Task 9: 六视图七处换壳（Painless×3 / params JSON / NDJSON / pasteRaw / synonyms）

**爆炸半径适配**（全部实锤）：
- `dataThreeState.spec.ts` 挂 UpdateByQueryView（L57 import）——**无 MonacoEditor stub，本 Task 加**；对 `.uq-ta` 零驱动（grep 0 命中），只加 stub。
- `adhocStepPersist.spec.ts` / `adhocDiffWiring.spec.ts` / `adhocDerivedMapping.spec.ts` 挂 AdhocRebuildView——三文件加 stub；后两文件的 `.ar-paste-ta` 驱动改 stub cap emit（原文 L85-91 / L84-91 实锤）。
- `rebuildThreeState.spec.ts` 挂 ReindexAdvancedView（L75）——Task 8 已加 stub，本 Task 零增量（其 A1/A2 用例驱动 `.ja-ta` 属 JsonArea 内核，Task 10 才动）。
- `devxThreeState.spec.ts` 挂 PainlessLabView（L72）——**已有 stub（L60-68），零适配**；对 `.pl-source` 零驱动（grep 0 命中）。
- BulkEditorView / SynonymsManagerView 无任何 spec 挂载（grep 实锤）——零适配。

**关键设计决策**：

1. **placeholder 一律退役不迁 Monaco**（与 Task 7/8 同判据：塞内容会污染 v-model 持久化链路）。逐视图空态实锤：PainlessLab source/params 有默认值（L115/116）；SynonymsManager raw 有默认教学文本（L123-128）——两处 placeholder 本就永不可见，零损失。UpdateByQuery scriptSource 教学 placeholder 由 `uq-script-hd` 文案（L93）承接；AdhocRebuild pasteRaw 由上方 hint（L24）承接；BulkEditor body 的 `samplePlaceholder` 换壳后成死代码——**连常量一起删**（L143-147，唯一消费方 L74 实锤）。
2. **BulkEditor `@execute="doSubmit"` 是白送能力**（原 textarea 无 Ctrl+Enter）——MonacoEditor 内建 addAction 承接，零额外代码。PainlessLab `@execute="run"` 同理。
3. **渗透用例对 Task 10 后向兼容**：含 JsonArea 的视图（UpdateByQuery/ReindexAdvanced/AdhocRebuild）用 `monacoCaps.find(...)` 钉特征（language/height），不用下标/总数——Task 10 JsonArea 换 Monaco 后 caps 总数会变，find 写法不返工。

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/views/PainlessLabView.vue`（L74/L81 模板；import L109 后；样式 L251-253）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/UpdateByQueryView.vue`（L94-96 模板；import L147 后；样式 L291-292）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/ReindexAdvancedView.vue`（L116 模板；import L226 后；样式 L414）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/BulkEditorView.vue`（L73-74 模板；import L127 后；samplePlaceholder L143-147；样式 L247）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/AdhocRebuildView.vue`（L26-27 模板；import L356 后；样式 L990）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/SynonymsManagerView.vue`（L45-49 模板；import L116 后；样式 L251）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguagePenetration.spec.ts`（import + 用例③-⑧）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/dataThreeState.spec.ts`（加 stub）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/adhocStepPersist.spec.ts`（加 stub）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/adhocDiffWiring.spec.ts`（加 stub + 驱动改造）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/adhocDerivedMapping.spec.ts`（加 stub + 驱动改造）

- [ ] **Step 1: 渗透 spec 扩展（先写失败用例）**

**1a. monacoLanguagePenetration.spec.ts import 块**：

```ts
import SqlConsoleView from '../views/SqlConsoleView.vue';
import ReindexPreviewView from '../views/ReindexPreviewView.vue';
```

改为：

```ts
import SqlConsoleView from '../views/SqlConsoleView.vue';
import ReindexPreviewView from '../views/ReindexPreviewView.vue';
import PainlessLabView from '../views/PainlessLabView.vue';
import UpdateByQueryView from '../views/UpdateByQueryView.vue';
import ReindexAdvancedView from '../views/ReindexAdvancedView.vue';
import BulkEditorView from '../views/BulkEditorView.vue';
import AdhocRebuildView from '../views/AdhocRebuildView.vue';
import SynonymsManagerView from '../views/SynonymsManagerView.vue';
```

**1b. 文件尾追加 describe 块**：

```ts
describe('ux2 Task 9 六视图换壳渗透', () => {
  it('③ PainlessLabView：source painless 150px + params json 110px', async () => {
    await mountView(PainlessLabView, '#/painless-lab');
    expect(monacoCaps.length, 'source/params 恰 2 枚 Monaco').toBe(2);
    expect(monacoCaps[0].props.language).toBe('painless');
    expect(monacoCaps[0].props.height).toBe('150px');
    expect(monacoCaps[1].props.language).toBe('json');
    expect(monacoCaps[1].props.height).toBe('110px');
  });

  it('④ UpdateByQueryView：scriptSource painless 110px（mode 默认 update 直渲，L152）', async () => {
    await mountView(UpdateByQueryView, '#/update-by-query?idx=logs-*');
    /* find 钉特征不用下标——JsonArea Task 10 换 Monaco 后 caps 总数变，本断言不返工 */
    const cap = monacoCaps.find(c => c.props.language === 'painless');
    expect(cap, 'scriptSource Monaco（painless）必须在位').toBeTruthy();
    expect(cap!.props.height).toBe('110px');
  });

  it('⑤ ReindexAdvancedView：scriptSource painless 80px', async () => {
    await mountView(ReindexAdvancedView, '#/reindex-advanced');
    const cap = monacoCaps.find(c => c.props.language === 'painless');
    expect(cap, 'scriptSource Monaco（painless）必须在位').toBeTruthy();
    expect(cap!.props.height).toBe('80px');
  });

  it('⑥ BulkEditorView：body ndjson 330px（独立 monarch 语言，不吃 json LS 多根对象误报）', async () => {
    await mountView(BulkEditorView, '#/bulk-editor?idx=logs-*');
    expect(monacoCaps.length, 'body 编辑器恰 1 枚 Monaco（JsonTree 非 Monaco）').toBe(1);
    expect(monacoCaps[0].props.language).toBe('ndjson');
    expect(monacoCaps[0].props.height).toBe('330px');
  });

  it('⑦ AdhocRebuildView：pasteRaw json 130px', async () => {
    await mountView(AdhocRebuildView, '#/adhoc-rebuild');
    const cap = monacoCaps.find(c => c.props.height === '130px');
    expect(cap, 'pasteRaw Monaco（130px）必须在位').toBeTruthy();
    expect(cap!.props.language).toBe('json');
  });

  it('⑧ SynonymsManagerView：raw synonyms 290px，默认教学文本在位', async () => {
    await mountView(SynonymsManagerView, '#/synonyms?idx=logs-*');
    expect(monacoCaps.length, 'raw 编辑器恰 1 枚 Monaco').toBe(1);
    expect(monacoCaps[0].props.language).toBe('synonyms');
    expect(monacoCaps[0].props.height).toBe('290px');
    expect(monacoCaps[0].props.modelValue, 'raw 默认教学文本（L123-128）直渲').toContain('elasticsearch, es, elastic search');
  });
});
```

- [ ] **Step 2: 跑测试确认红**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguagePenetration.spec.ts
```

Expected: FAIL——③-⑧ 各枚 caps 缺失（六视图未引入 MonacoEditor）；①② 保持绿。

- [ ] **Step 3: spec 适配——dataThreeState 加 stub**

L53-55 原文：

```ts
vi.mock('../composables/confirm', () => ({
  askConfirm: (...args: any[]) => askConfirmFn(...args),
}));
```

其后插入：

```ts
/* ux2 Task 9：UpdateByQuery scriptSource 换 Monaco——jsdom 不可用统一 stub（本组不断言编辑器行为，.uq-ta 零驱动实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

- [ ] **Step 4: spec 适配——adhoc 三 spec**

**4a. adhocStepPersist.spec.ts（只加 stub，无 paste 驱动）**：L30 `});`（api mock 尾）后插入：

```ts
/* ux2 Task 9：pasteRaw 换 Monaco——jsdom 不可用统一 stub（本文件不驱动粘贴区，无需 caps） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

**4b. adhocDiffWiring.spec.ts**：L49 `});`（api mock 尾）后插入：

```ts
/* ux2 Task 9：pasteRaw 换 Monaco——caps 捕获供粘贴驱动（setup 闭包迟引用 monacoCaps，无 TDZ） */
const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));
```

beforeEach（L139-140）原文：

```ts
beforeEach(() => {
  document.body.innerHTML = '';
```

改为：

```ts
beforeEach(() => {
  document.body.innerHTML = '';
  monacoCaps.length = 0;
```

驱动改造（L85-91）原文：

```ts
    const ta = host.querySelector('.ar-paste-ta') as HTMLTextAreaElement;
    ta.value = JSON.stringify({
      indexKey: 'diffStub', alias: 'diff_stub',
      settingsJson: '{"index":{"number_of_replicas":1}}', mappingJson,
    });
    ta.dispatchEvent(new Event('input'));
    await nextTick();
```

改为：

```ts
    /* ux2 Task 9：pasteRaw 换 Monaco——驱动迁移 stub cap emit（height 130px 识别；
       JsonArea 触点 Task 10 才换，当前 caps 仅此一枚不会撞车） */
    const cap = monacoCaps.find(c => c.props.height === '130px');
    expect(cap, 'pasteRaw Monaco（130px）必须在位').toBeTruthy();
    cap!.emit('update:modelValue', JSON.stringify({
      indexKey: 'diffStub', alias: 'diff_stub',
      settingsJson: '{"index":{"number_of_replicas":1}}', mappingJson,
    }));
    await nextTick();
```

**4c. adhocDerivedMapping.spec.ts**：L49 `});`（api mock 尾）后插入与 4b 相同的 caps 形态 stub 块；beforeEach（L114-115）同样加 `monacoCaps.length = 0;`；驱动改造（L84-91）原文：

```ts
    const ta = host.querySelector('.ar-paste-ta') as HTMLTextAreaElement;
    ta.value = JSON.stringify({
      indexKey: 'r100Stub', alias: 'r100_stub',
      settingsJson: '{"index":{"number_of_replicas":1}}',
      ...row,
    });
    ta.dispatchEvent(new Event('input'));
    await nextTick();
```

改为：

```ts
    /* ux2 Task 9：pasteRaw 换 Monaco——驱动迁移 stub cap emit（同 adhocDiffWiring 形态） */
    const cap = monacoCaps.find(c => c.props.height === '130px');
    expect(cap, 'pasteRaw Monaco（130px）必须在位').toBeTruthy();
    cap!.emit('update:modelValue', JSON.stringify({
      indexKey: 'r100Stub', alias: 'r100_stub',
      settingsJson: '{"index":{"number_of_replicas":1}}',
      ...row,
    }));
    await nextTick();
```

- [ ] **Step 5: 实现——六视图换壳（每处精确原文替换）**

**5a. PainlessLabView.vue**：

模板 L74：
```vue
          <textarea v-model="source" spellcheck="false" class="pl-source" placeholder='doc["price"].value * params.rate'></textarea>
```
改为：
```vue
          <MonacoEditor v-model="source" language="painless" height="150px" @execute="run" />
```

模板 L81：
```vue
          <textarea v-model="params" spellcheck="false" class="pl-source pl-params-src" placeholder='{"rate": 1.5}'></textarea>
```
改为：
```vue
          <MonacoEditor v-model="params" language="json" height="110px" />
```

import（L109 `import { useRouter } from 'vue-router';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删样式 L251-253（三行连续，消费方已全换壳）：
```css
.pl-source { width: 100%; min-height: 120px; padding: var(--sp-2); font-family: var(--mono); font-size: 11px; border: none; background: var(--panel); color: var(--fg); resize: vertical; box-sizing: border-box; }
.pl-params-src { min-height: 60px; }
.pl-source:focus { outline: none; }
```

**5b. UpdateByQueryView.vue**：

模板 L94-96：
```vue
          <textarea v-model="scriptSource" class="uq-ta short" spellcheck="false"
            placeholder="ctx._source.status = 'archived';&#10;ctx._source.updatedAt = System.currentTimeMillis();"
            rows="5"></textarea>
```
改为：
```vue
          <MonacoEditor v-model="scriptSource" language="painless" height="110px" />
```

import（L147 `import { fmtTime } from '../utils/format';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删样式 L291-292：
```css
.uq-ta { width: 100%; padding: 10px 12px; font-family: var(--mono); font-size: 12px; line-height: 1.5; background: var(--code-bg); color: var(--fg); border: 0; resize: vertical; box-sizing: border-box; outline: none; }
.uq-ta.short { max-height: 120px; }
```

**5c. ReindexAdvancedView.vue**：

模板 L116：
```vue
          <textarea class="ra-t" rows="3" v-model="scriptSource" placeholder="ctx._source.new_field = ctx._source.old_field * 2;"></textarea>
```
改为：
```vue
          <MonacoEditor v-model="scriptSource" language="painless" height="80px" />
```

import（L226 `import JsonArea from '../components/JsonArea.vue';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删样式 L414：
```css
.ra-t { font-family: var(--mono); resize: vertical; }
```

**5d. BulkEditorView.vue**：

模板 L73-74：
```vue
        <textarea v-model="body" class="be-ta" spellcheck="false"
          :placeholder='samplePlaceholder' rows="16"></textarea>
```
改为：
```vue
        <MonacoEditor v-model="body" language="ndjson" height="330px" @execute="doSubmit" />
```

import（L127 `import { fmtTime } from '../utils/format';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删死代码 L143-147（samplePlaceholder 唯一消费方已换壳）：
```ts
const samplePlaceholder = `{ "index": { "_id": "1" } }
{ "field1": "value1", "field2": 42 }
{ "update": { "_id": "2" } }
{ "doc": { "field1": "new" } }
{ "delete": { "_id": "3" } }`;
```

删样式 L247：
```css
.be-ta { width: 100%; padding: var(--sp-3); font-family: var(--mono); font-size: 12px; line-height: 1.5; background: var(--code-bg); color: var(--fg); border: 0; resize: vertical; box-sizing: border-box; outline: none; }
```

**5e. AdhocRebuildView.vue**：

模板 L26-27：
```vue
        <textarea v-model="pasteRaw" class="ipt ar-paste-ta" rows="6"
                  placeholder='粘贴单个索引对象或整个数组，例如 {"indexKey":"...","alias":"...","settingsJson":"...","mappingJson":"...","derivedMappingJson":"..."}'></textarea>
```
改为：
```vue
        <MonacoEditor v-model="pasteRaw" language="json" height="130px" />
```

import（L356 `import { assessDateRisks, assessFieldNameMismatch, mergeRiskRows, type RiskRow } from '../utils/dateRisk';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删样式 L990：
```css
.ar-paste-ta { width: 100%; font-family: var(--mono, ui-monospace, monospace); font-size: 12px; }
```

**5f. SynonymsManagerView.vue**：

模板 L45-49：
```vue
            <textarea v-model="raw" class="sy-ta" rows="14"
              placeholder="# 支持两种语法：
# 逗号型（对等）：  car, auto, automobile
# 箭头型（单向）：  car, auto => vehicle
# 井号或空行会被忽略"></textarea>
```
改为：
```vue
            <MonacoEditor v-model="raw" language="synonyms" height="290px" />
```

import（L116 `import IndexPicker from '../components/IndexPicker.vue';` 后）加：
```ts
import MonacoEditor from '../components/MonacoEditor.vue';
```

删样式 L251：
```css
.sy-ta { width: 100%; box-sizing: border-box; background: var(--bg2); border: 1px solid var(--border); color: var(--fg); font-family: var(--mono); font-size: 12px; padding: 8px; border-radius: 4px; resize: vertical; }
```

- [ ] **Step 6: 渗透绿 + 五适配 spec 绿 + 全量 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/monacoLanguagePenetration.spec.ts src/__tests__/dataThreeState.spec.ts src/__tests__/adhocStepPersist.spec.ts src/__tests__/adhocDiffWiring.spec.ts src/__tests__/adhocDerivedMapping.spec.ts src/__tests__/rebuildThreeState.spec.ts src/__tests__/devxThreeState.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 7: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/views/PainlessLabView.vue es-rebuild-spring-boot-starter/console/src/views/UpdateByQueryView.vue es-rebuild-spring-boot-starter/console/src/views/ReindexAdvancedView.vue es-rebuild-spring-boot-starter/console/src/views/BulkEditorView.vue es-rebuild-spring-boot-starter/console/src/views/AdhocRebuildView.vue es-rebuild-spring-boot-starter/console/src/views/SynonymsManagerView.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguagePenetration.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dataThreeState.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/adhocStepPersist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/adhocDiffWiring.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/adhocDerivedMapping.spec.ts; git commit -m "feat(ux2): Task 9 六视图七处换壳（painless×3/params json/ndjson/pasteRaw/synonyms）+ spec 适配"
```

- [ ] **Step 8（质量修复轮，quality NEEDS_CHANGES 裁决已落地）: BulkEditor doSubmit 入口双门补位**

**Important（Task 9 质量审查发现）**：`@execute="doSubmit"`（Ctrl+Enter）不经按钮 `:disabled="submitting || opsCount === 0"`——textarea 时代按钮 disabled 事实充当 doSubmit 入口双门；换壳后新入口绕过，且 `submitting` 要到两道 confirm 之后才置位（L202）。两条新路径：①在途重入（confirm 间隙连发 → 用户二次确认即重复 bulk 写入，自动 _id 场景产重复文档）；②空档提交（opsCount=0 直达「提交 0 条 Bulk 操作」确认框 → 确认即空调用 api.bulk——此前按钮 disabled 使该路径 UI 不可达）。

**8a. 渗透 spec 加 ⑥b（先红）**——monacoLanguagePenetration.spec.ts 三处：

ⓐ api mock 面（`sqlJson` 行后）加 `bulk` spy：

```ts
      sqlJson: vi.fn(() => Promise.resolve({ columns: [], rows: [] })),
      /* Task 9 修复轮 ⑥b：doSubmit 出口（BulkEditor bulk 写入 spy） */
      bulk: vi.fn(() => Promise.resolve({})),
```

ⓑ `vi.mock('../api', ...)` 整块之后加 confirm spy 接线：

```ts
/* Task 9 修复轮 ⑥b：askConfirm 调用面 spy（空档守卫断言锚点；默认返回 undefined=取消，防真弹窗挂住） */
const askConfirmFn = vi.hoisted(() => vi.fn());
vi.mock('../composables/confirm', () => ({ askConfirm: (...args: any[]) => askConfirmFn(...args) }));
```

ⓒ Task 9 describe 内 ⑥ 用例后加：

```ts
  it('⑥b BulkEditorView 空档守卫：body 空（opsCount=0）时 execute 不到 askConfirm/api.bulk（按钮 disabled 双门的函数级补位）', async () => {
    await mountView(BulkEditorView, '#/bulk-editor?idx=logs-*');
    monacoCaps[0].emit('execute');
    await settle();
    expect(askConfirmFn, '空档不得弹任何确认框').not.toHaveBeenCalled();
    expect(api.bulk, '空档不得发 bulk 请求').not.toHaveBeenCalled();
  });
```

红形态：未修时 emit execute → doSubmit 越过 lineErr=0 首道 confirm 直达「提交 Bulk 写操作」askConfirm → `askConfirmFn not.toHaveBeenCalled()` 断言红（api.bulk 因 spy 默认返回 undefined=取消而本就不会被调——红锁定在 askConfirm 面）。

**8b. 实现（一行补门）**——BulkEditorView.vue doSubmit 函数头：

```ts
async function doSubmit() {
  /* ux2 Task 9 quality：@execute(Ctrl+Enter) 不经按钮 :disabled——入口补上按钮原有双门（submitting/opsCount），
     防在途重入（confirm 间隙连发）与空档提交（0 条空调用 api.bulk）。同构先例：PainlessLab run 的 busy 门。 */
  if (submitting.value || opsCount.value === 0) return;
  if (lineErr.value > 0 && !await askConfirm({
```

**8c. 顺手清理（quality Minor 1 授权）**——adhocDiffWiring.spec.ts beforeEach 注释残留已删类名 `.ar-paste-ta`：「step===0 的粘贴框 `.ar-paste-ta` 便不渲染」改为「step===0 的粘贴框（Monaco stub）便不渲染」。

**8d. 全量 + typecheck + fixup 提交**：预期 84 文件 **1340**（1339+1）、typecheck 0 错。提交恰 4 文件（BulkEditorView.vue + monacoLanguagePenetration.spec.ts + adhocDiffWiring.spec.ts + 本计划文件）：

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/views/BulkEditorView.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoLanguagePenetration.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/adhocDiffWiring.spec.ts docs/superpowers/plans/2026-08-11-console-smart-editing.md; git commit -m "fix(ux2): Task 9 quality——BulkEditor doSubmit 入口双门补位（Ctrl+Enter 新入口绕过 submitting/opsCount 守卫根治）"
```

---

### Task 10: JsonArea 内核升级 Monaco（15 调用点一次全智能）+ 四视图 fill 适配

**爆炸半径适配**（全部实锤）：
- **15 处 `<JsonArea` 调用全扫**（grep `<JsonArea` 实锤）：PitScrollView L52（rows=4）、LifecycleView L43（rows=4）、AliasesView L79（rows=3）、MappingDesignerView L103（rows=3）、AdhocRebuildView L81/L89（rows=14×2）、IndexHubView L159（rows=8）/L349（rows=14）、UpdateByQueryView L91（rows=10）、ReindexAdvancedView L62（rows=4）/L178（rows=14）、RankDebugView L28 / MatchMatrixView L29 / QueryXrayView L32 / ScoreExplainView L25（均 rows=6）。内核升级对调用处零改动；仅末 4 个 flex 布局视图加 `fill` prop。
- **spec 挂载面**：`rebuildThreeState.spec.ts`（ReindexAdvancedView L75 import）——Task 8 加的无 caps stub 本 Task **升 caps 形态**，A1/A2 用例 `.ja-ta` 驱动（L304/L321 实锤，全仓 `ja-ta` 唯二命中）改 cap emit；`fieldPickerPenetration.spec.ts`（PitScrollView L59）、`protectThreeState.spec.ts`（LifecycleView L64）、`luceneInputPenetration.spec.ts`（IndexHubView L81）——三者对 JsonArea 零驱动（grep `ja-ta|JsonArea` 全 __tests__ 实锤仅 rebuildThreeState 两命中），只加无 caps stub。
- **已 stub 零增量**：adhoc×3 中 adhocDiffWiring/adhocStepPersist 零增量（pasteRaw 130px vs 新增 settings/mapping 282px 高度不撞）；**adhocDerivedMapping 须适配**（执行实证漏判修正：其 `mappingBox()` 实读 `.editors textarea` 真实 DOM，textarea 退役后返 null 致 4 红——改读 `monacoCaps.filter(height==='282px')[1].props.modelValue`，挂载序 settings→mapping 与 DOM 序同、与 pasteRaw 130px 钉特征不撞，断言语义等价）；dataThreeState（UBQ queryStr 206px vs script painless 110px 不撞）；monacoLanguagePenetration（UBQ `find(language==='painless')` / AdhocRebuild `find(height==='130px')` 钉特征断言不受新增实例影响——Task 9 后向兼容设计兑现）。
- AliasesView / MappingDesignerView / RankDebugView / MatchMatrixView / QueryXrayView / ScoreExplainView 无任何 spec 挂载（grep 实锤）——零适配。

**关键设计决策**：

1. **rows→height 换算 `rows*19+16`px**（spec §3 钉死）——19px≈行高（11.5px 字体×1.55 行高≈17.8 取整+余量）、16px 等效原 padding。换算表：rows=3→`73px`、4→`92px`、6→`130px`、8→`168px`、10→`206px`（默认）、14→`282px`。
2. **placeholder prop 保留但忽略**——7 处调用传了 placeholder；保留签名让调用处零改动（最小爆炸半径），Monaco 无 placeholder 概念，空态语义由 validity 圆点（`ja-empty`）承担，props 注释注明。
3. **双层 border 消除**——MonacoEditor `.monaco-host` 自带 `border:1px solid var(--line);border-radius:var(--r-m)`（MonacoEditor.vue L410 实锤），与 `.ja` 外壳 border 叠加出双层 → 组件内 `.ja :deep(.monaco-host){border:none;border-radius:0}`。
4. **fill prop 接管 flex 高度**——RankDebug/MatchMatrix/QueryXray/ScoreExplain 现有三段接线：卡片定高（260px/300px）+ `:deep(.ja){flex:1}` + `:deep(.ja-ta){flex:1}`（L296-297/L228-229/L262-263/L198-199 实锤）。`.ja-ta` 升级后不存在 → fill 由 JsonArea 内部统一接管：`.ja.fill{flex:1;min-height:0}` + `.ja.fill :deep(.monaco-host){height:auto !important;flex:1;min-height:0}`（内联 height 被 !important 接管，MonacoEditor automaticLayout 跟随容器）。视图侧：模板加 `fill`、删 `:deep(.ja-ta)` 行、**保留 `:deep(.ja)` 行**（border:none 属视图级卡片边框职责）。
5. **工具栏三按钮 + validity 圆点原样保留**（spec §3/§5 要求）——fmt/minify/copy 走 `emit('update:modelValue', ...)` 与 Monaco v-model 天然兼容；validity computed 继续驱动圆点，与 Monaco 红波浪/json(528) quick fix 双保险（json 层能力对一切 json 编辑器全局生效，内核一换即享）。
6. **不接 dslAssist**（spec 未列）——JsonArea 保持纯 json 语言；字段级补全由 dslAssist 四实例与 Task 8/9 换壳视图承担。

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/components/JsonArea.vue`（全文重写）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/RankDebugView.vue`（L28 加 fill；删 L297）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/MatchMatrixView.vue`（L29 加 fill；删 L229）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/QueryXrayView.vue`（L32 加 fill；删 L263）
- Modify: `es-rebuild-spring-boot-starter/console/src/views/ScoreExplainView.vue`（L25 加 fill；删 L199）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/rebuildThreeState.spec.ts`（stub 升 caps + beforeEach + L304/L321 驱动改造）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/fieldPickerPenetration.spec.ts`（L57 后加 stub）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/protectThreeState.spec.ts`（L61 后加 stub）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/luceneInputPenetration.spec.ts`（L78 后加 stub）
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/adhocDerivedMapping.spec.ts`（mappingBox 读面适配——执行实证漏判修正，见上「已 stub 零增量」段）
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/jsonAreaMonaco.spec.ts`（新建）

- [ ] **Step 1: 写失败测试——新建 jsonAreaMonaco.spec.ts**

```ts
import { describe, it, expect, beforeEach, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';

/* Monaco stub 捕获——setup 收 props/emit 入档（现调现读响应式 props）。
   monacoCaps 只在 setup 闭包内迟引用（mount 时执行），无 TDZ（同 devtoolsSmartAssist L56-67 范式） */
const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));

import JsonArea from '../components/JsonArea.vue';

const apps: ReturnType<typeof createApp>[] = [];

function mountArea(props: Record<string, any>, onUpdate?: (v: string) => void) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({
    render: () => h(JsonArea, { ...props, ...(onUpdate ? { 'onUpdate:modelValue': onUpdate } : {}) }),
  });
  apps.push(app);
  app.use(createPinia());
  app.mount(host);
  return { app, host };
}

beforeEach(() => {
  apps.splice(0).forEach(a => a.unmount());
  document.body.innerHTML = '';
  monacoCaps.length = 0;
});

describe('ux2 Task 10：JsonArea Monaco 内核', () => {
  it('props 透传：language=json + rows 换算 height（rows*19+16）', async () => {
    mountArea({ modelValue: '{"a":1}', rows: 4 });
    mountArea({ modelValue: '{}' }); /* 默认 rows=10 */
    await nextTick();
    expect(monacoCaps.length).toBe(2);
    expect(monacoCaps[0].props.language).toBe('json');
    expect(monacoCaps[0].props.height, 'rows=4 → 4*19+16=92px').toBe('92px');
    expect(monacoCaps[0].props.modelValue).toBe('{"a":1}');
    expect(monacoCaps[1].props.height, '默认 rows=10 → 206px').toBe('206px');
  });

  it('fill 模式：.ja.fill 类在位 + height 传 100%（内联由样式 !important 接管）', async () => {
    const { host } = mountArea({ modelValue: '{}', fill: true });
    await nextTick();
    expect(host.querySelector('.ja.fill'), 'fill 必须出 .ja.fill 类').toBeTruthy();
    expect(monacoCaps[0].props.height).toBe('100%');
  });

  it('Monaco 编辑 → update:modelValue 原样上抛', async () => {
    const got: string[] = [];
    mountArea({ modelValue: '' }, v => got.push(v));
    await nextTick();
    monacoCaps[0].emit('update:modelValue', '{"b":2}');
    expect(got).toEqual(['{"b":2}']);
  });

  it('工具栏：格式化/压缩/复制三按钮行为不回归', async () => {
    const writeFn = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: writeFn }, configurable: true });
    const got: string[] = [];
    const { host } = mountArea({ modelValue: '{"a":1}' }, v => got.push(v));
    await nextTick();
    const btns = Array.from(host.querySelectorAll<HTMLButtonElement>('.ja-btn'));
    const byText = (t: string) => btns.find(b => b.textContent?.includes(t))!;
    byText('格式化').click();
    expect(got[0], '格式化必须上抛 2 空格缩进').toBe(JSON.stringify({ a: 1 }, null, 2));
    byText('压缩').click();
    /* 压缩基于 props.modelValue（父未回写仍是原始串）→ 仍得压缩结果 */
    expect(got[1]).toBe('{"a":1}');
    byText('复制').click();
    expect(writeFn).toHaveBeenCalledWith('{"a":1}');
  });

  it('合法性圆点：empty/bad/ok 三态 + 非法出 err 文案', async () => {
    const { host: h1 } = mountArea({ modelValue: '' });
    const { host: h2 } = mountArea({ modelValue: '{ bad,,' });
    const { host: h3 } = mountArea({ modelValue: '{"a":1}' });
    await nextTick();
    expect(h1.querySelector('.ja-dot.ja-empty'), '空必须 ja-empty').toBeTruthy();
    expect(h2.querySelector('.ja-dot.ja-bad'), '非法必须 ja-bad').toBeTruthy();
    expect(h2.querySelector('.ja-err')!.textContent, '非法必须出 err 文案').toBeTruthy();
    expect(h3.querySelector('.ja-dot.ja-ok'), '合法必须 ja-ok').toBeTruthy();
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/jsonAreaMonaco.spec.ts
```

Expected: FAIL——props 透传/fill/emit 链路三用例挂（`monacoCaps` 空，JsonArea 未引 MonacoEditor）；工具栏/圆点两用例可能已绿（旧实现回归守护，正常）。

- [ ] **Step 3: 四既有 spec 加/升 stub（先加后改视图，防全量红）**

**3a. rebuildThreeState.spec.ts：Task 8 无 caps stub 整段替换为 caps 形态**

原文（Task 8 Step 3 插入段）：

```ts
/* ux2 Task 8：ReindexPreview/ReindexAdvanced 换壳 Monaco——jsdom 不可用统一 stub（本组不断言编辑器行为，.rp-ta/.ra-t 零驱动实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

替换为：

```ts
/* ux2 Task 10：JsonArea 内核 Monaco——A1/A2 用例须驱动 body/query 编辑器，stub 升 caps 形态。
   monacoCaps 只在 setup 闭包内迟引用（mount 时执行），无 TDZ */
const monacoCaps: { props: any; emit: (e: string, v?: any) => void }[] = [];
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    setup(props: any, { emit }: any) { monacoCaps.push({ props, emit }); return {}; },
    template: '<div class="monaco-stub"></div>',
  },
}));
```

**3b. rebuildThreeState.spec.ts beforeEach 清 caps**

L114-115 原文：

```ts
beforeEach(() => {
  document.body.innerHTML = '';
```

改为：

```ts
beforeEach(() => {
  document.body.innerHTML = '';
  monacoCaps.length = 0;
```

**3c. fieldPickerPenetration.spec.ts：naive-ui mock（L41-57）与 `import PitScrollView`（L59）之间插入无 caps stub**

```ts
/* ux2 Task 10：JsonArea 内核升级 Monaco——stub 挡编辑器实例（PitScroll filterDsl）；本组对 JsonArea 零驱动（grep 实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

**3d. protectThreeState.spec.ts：confirm mock（L59-61）与 `import SlmView`（L63）之间插入无 caps stub**

```ts
/* ux2 Task 10：JsonArea 内核升级 Monaco——stub 挡编辑器实例（Lifecycle rolloverCond）；本组对 JsonArea 零驱动（grep 实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

**3e. luceneInputPenetration.spec.ts：naive-ui mock（L78 止）与 `import LuceneQueryView`（L80）之间插入无 caps stub**

```ts
/* ux2 Task 10：JsonArea 内核升级 Monaco——stub 挡编辑器实例（IndexHub dsl/docEditText）；本组对 JsonArea 零驱动（grep 实锤） */
vi.mock('../components/MonacoEditor.vue', () => ({
  default: {
    name: 'MonacoEditor',
    props: ['modelValue', 'language', 'height', 'readonly', 'dslAssist'],
    emits: ['update:modelValue', 'execute', 'keydown'],
    template: '<div class="monaco-stub"></div>',
  },
}));
```

跑四 spec 确认仍全绿（stub 对未升级视图零影响）：

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/rebuildThreeState.spec.ts src/__tests__/fieldPickerPenetration.spec.ts src/__tests__/protectThreeState.spec.ts src/__tests__/luceneInputPenetration.spec.ts
```

Expected: PASS（全绿）。

- [ ] **Step 4: 实现——JsonArea.vue 全文重写**

```vue
<template>
  <div class="ja" :class="{ fill }">
    <div class="ja-bar">
      <span class="ja-dot" :class="'ja-' + validity" :title="validity === 'ok' ? 'JSON 合法' : validity === 'bad' ? 'JSON 非法' : '空'" />
      <span v-if="validity === 'bad'" class="ja-err">{{ errMsg }}</span>
      <span style="flex:1" />
      <button class="ja-btn" title="格式化（2 空格缩进）" @click="fmt"><WrapText :size="11" /> 格式化</button>
      <button class="ja-btn" title="压缩为单行" @click="minify"><FoldVertical :size="11" /> 压缩</button>
      <button class="ja-btn" title="复制全文" @click="copy"><Copy :size="11" /> 复制</button>
    </div>
    <MonacoEditor
      :model-value="modelValue"
      language="json"
      :height="fill ? '100%' : `${rows * 19 + 16}px`"
      @update:model-value="emit('update:modelValue', $event)"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { Copy, WrapText, FoldVertical } from 'lucide-vue-next';
import { copyText } from '../utils/format';
import { useAppStore } from '../stores/app';
import MonacoEditor from './MonacoEditor.vue';

/* placeholder 保留签名仅为 15 处调用零改动：Monaco 无 placeholder 概念，
   空态语义由 validity 圆点（ja-empty）承担 */
const props = withDefaults(defineProps<{
  modelValue: string;
  rows?: number;
  placeholder?: string;
  fill?: boolean;
}>(), { rows: 10, placeholder: '', fill: false });
const emit = defineEmits<{ (e: 'update:modelValue', v: string): void }>();
const store = useAppStore();
const errMsg = ref('');

const validity = computed<'ok' | 'bad' | 'empty'>(() => {
  const s = (props.modelValue || '').trim();
  if (!s) return 'empty';
  try { JSON.parse(s); errMsg.value = ''; return 'ok'; }
  catch (e: any) { errMsg.value = String(e?.message || '').slice(0, 60); return 'bad'; }
});

function fmt() {
  try { emit('update:modelValue', JSON.stringify(JSON.parse(props.modelValue), null, 2)); }
  catch { store.notify('warning', 'JSON 非法，无法格式化'); }
}
function minify() {
  try { emit('update:modelValue', JSON.stringify(JSON.parse(props.modelValue))); }
  catch { store.notify('warning', 'JSON 非法，无法压缩'); }
}
async function copy() {
  const ok = await copyText(props.modelValue || '');
  store.notify(ok ? 'success' : 'error', ok ? '已复制' : '复制失败');
}
</script>

<style scoped>
.ja { display: flex; flex-direction: column; border: 1px solid var(--line); border-radius: 6px; overflow: hidden; background: var(--bg0); }
.ja:focus-within { border-color: var(--ac); }
.ja-bar { display: flex; align-items: center; gap: 6px; padding: 3px 8px; border-bottom: 1px solid var(--line); background: var(--bg1); }
.ja-dot { width: 7px; height: 7px; border-radius: 50%; flex-shrink: 0; }
/* 状态类带 ja- 前缀：裸 empty 会被 theme.css 全局空态类 .empty 的 padding 撑成大椭圆 */
.ja-dot.ja-ok { background: var(--ok); }
.ja-dot.ja-bad { background: var(--err); }
.ja-dot.ja-empty { background: var(--tx2); opacity: .5; }
.ja-err { font-size: 11px; color: var(--err); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 50%; }
.ja-btn {
  display: inline-flex; align-items: center; gap: 3px; font-size: 11px;
  background: none; border: none; cursor: pointer; color: var(--tx2);
  padding: 2px 5px; border-radius: 4px; font-family: inherit;
}
.ja-btn:hover { color: var(--tx0); background: var(--bg2); }
/* MonacoEditor 的 .monaco-host 自带 border/radius，与 .ja 外壳叠加出双层边框——组件内统一剥掉 */
.ja :deep(.monaco-host) { border: none; border-radius: 0; }
/* fill：调用方卡片给定高度/flex 容器时编辑器吃满剩余高度。
   内联 height 由 !important 接管，MonacoEditor automaticLayout 跟随容器尺寸 */
.ja.fill { flex: 1; min-height: 0; }
.ja.fill :deep(.monaco-host) { height: auto !important; flex: 1; min-height: 0; }
</style>
```

要点：删 `.ja-ta` 样式块（L74-78 原样不保留）；`.ja`/`.ja-bar`/圆点/按钮样式原样保留；`spellcheck`/resize 等 textarea 语义随内核退役。

- [ ] **Step 5: 四视图 fill 适配 + rebuildThreeState 驱动改造**

**5a. 四视图模板加 `fill`**（四文件各一处，原文均为同一行）：

```vue
<JsonArea v-model="dsl" :rows="6" />
```

改为：

```vue
<JsonArea v-model="dsl" :rows="6" fill />
```

位置：RankDebugView L28 / MatchMatrixView L29 / QueryXrayView L32 / ScoreExplainView L25。

**5b. 四视图删 `:deep(.ja-ta)` 行**（`:deep(.ja)` 行保留不动）：

- RankDebugView L297 删：`.rd-card-ed :deep(.ja-ta) { flex: 1; min-height: 0; }`
- MatchMatrixView L229 删：`.mm-card :deep(.ja-ta) { flex: 1; min-height: 0; }`
- QueryXrayView L263 删：`.qx-card-ed :deep(.ja-ta) { flex: 1; min-height: 0; }`
- ScoreExplainView L199 删：`.se-card :deep(.ja-ta) { flex: 1; min-height: 0; }`

**5c. rebuildThreeState.spec.ts A1 驱动改造（L304-308 原文）**：

```ts
    const bodyTa = host.querySelector<HTMLTextAreaElement>('.ra-body .ja-ta');
    expect(bodyTa, 'body 编辑区必须渲染').toBeTruthy();
    const manual = JSON.stringify({ source: { index: 'manual-src' }, dest: { index: 'manual-dst' } }, null, 2);
    setInput(bodyTa!, manual);
    await settle(2);
```

改为：

```ts
    /* JsonArea 内核升级 Monaco：rawBody rows=14 → height 282px（rows*19+16），钉特征找 cap */
    const bodyCap = monacoCaps.find(c => c.props.height === '282px');
    expect(bodyCap, 'body 编辑区 Monaco（rawBody 282px）必须在位').toBeTruthy();
    const manual = JSON.stringify({ source: { index: 'manual-src' }, dest: { index: 'manual-dst' } }, null, 2);
    bodyCap!.emit('update:modelValue', manual);
    await settle(2);
```

**5d. rebuildThreeState.spec.ts A2 驱动改造（L321 原文）**：

```ts
    setInput(host.querySelector<HTMLTextAreaElement>('.ra-card .ja-ta')!, '{ "query": { bad,, }');
```

改为：

```ts
    /* srcQuery rows=4 → 92px（同视图 80px painless / 282px rawBody 不撞） */
    const qCap = monacoCaps.find(c => c.props.height === '92px');
    expect(qCap, 'srcQuery Monaco（92px）必须在位').toBeTruthy();
    qCap!.emit('update:modelValue', '{ "query": { bad,, }');
```

- [ ] **Step 6: 新 spec + 四适配 spec 绿**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/jsonAreaMonaco.spec.ts src/__tests__/rebuildThreeState.spec.ts src/__tests__/fieldPickerPenetration.spec.ts src/__tests__/protectThreeState.spec.ts src/__tests__/luceneInputPenetration.spec.ts
```

Expected: PASS（全绿）。

- [ ] **Step 7: 全量绿 + typecheck**

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 8: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/components/JsonArea.vue es-rebuild-spring-boot-starter/console/src/views/RankDebugView.vue es-rebuild-spring-boot-starter/console/src/views/MatchMatrixView.vue es-rebuild-spring-boot-starter/console/src/views/QueryXrayView.vue es-rebuild-spring-boot-starter/console/src/views/ScoreExplainView.vue es-rebuild-spring-boot-starter/console/src/__tests__/jsonAreaMonaco.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/rebuildThreeState.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/fieldPickerPenetration.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/protectThreeState.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/luceneInputPenetration.spec.ts; git commit -m "feat(ux2): Task 10 JsonArea 内核升级 Monaco（15 调用点一次智能）+ 四视图 fill 适配 + spec 适配"
```

---

### Task 11: useInputLint 非编辑器输入智能（实体名查重/索引名规则/格式值失焦校验，8 触点）

**爆炸半径适配**（全部实锤）：
- 提示条 `v-if` 默认空 + watch 非 immediate → 挂载零 DOM 增量；格式值失焦才校验 + 输入即清 → 既有用例键入过程不出 hint。
- 挂载面：qualityThreeState（ConfigValidator L90 / Templates L88）、dslAssistPenetration（SearchTemplates L131）、devtoolsSmartAssist + devxThreeState（Rest L72/L70）、devxThreeState（PainlessLab L72）、fieldPickerPenetration（PitScroll L59）、dataThreeState（UBQ L57）；IndexSettingsView 无 spec 挂载（grep 实锤）。
- 唯一驱动被接线输入框的用例：devxThreeState L418-420 键入 `'my-new-script'`（mock 列表仅 `'my-script'`，查重不命中，hint 仍空——零影响实锤）。

**关键设计决策**：

1. **composable 只出数据**（hint/level/check/clear），提示条样式全仓单一出处 `.il-hint`（theme.css `.err-bar` L431-432 旁）——`.err-bar` 全宽条（padding 10px 14px + margin-bottom）对字段级过重；新增紧凑类复用 `--err`/`--warn` 变量（L26/L28 实锤存在），防各页漂移（spec §6 风险行钦定方向）。
2. **空串一律放行**（check 内 trim 后空 → 通过）——空值语义交必填/默认值逻辑（如 keepAlive 空走 `'5m'` 默认，PitScroll L174 实锤）。
3. **触发形态分流**（spec §4 原文）：实体名「就地校验」→ watch 直接 check；格式值「失焦校验」→ `@blur` check + watch clear（输入即清，防旧 hint 滞留误导）。
4. **查重级别参数化**：默认 warn（put 覆盖语义：模板/脚本）；createName 建已存在索引会硬失败（resource_already_exists）→ err。
5. **jq 预检一律 warn**——字符串字面量内括号可能误报（如 `.["a]"]`），只提醒不阻断（spec「不引 jq 引擎」）。
6. **datalist 原生补全只上三实体名输入**（Templates/SearchTemplates/PainlessLab，spec L113 钦定）；createName 不上（spec 未列）；零依赖零样式。
7. **解构纪律**：useInputLint 返回嵌套 ref 的普通对象——模板内必须解构为顶层 ref 才自动解包（`const { hint: xHint, ... } = useInputLint(...)`），禁止模板写 `xxLint.hint.value`。

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/composables/useInputLint.ts`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/useInputLint.spec.ts`（新建）
- Modify: `es-rebuild-spring-boot-starter/console/src/theme.css`（L432 后加 `.il-hint`）
- Modify: 8 视图（模板 + script，逐触点见 Step 5）

- [ ] **Step 1: 写失败测试——新建 useInputLint.spec.ts**

```ts
import { describe, it, expect } from 'vitest';
import {
  useInputLint, indexNameRule, dupRule, patternRule, jqLiteRule,
  TIME_RE, SLICES_RE, RPS_RE,
} from '../composables/useInputLint';

describe('ux2 Task 11：useInputLint 规则矩阵', () => {
  describe('check 门面', () => {
    it('空串/空白一律放行且清 hint', () => {
      const l = useInputLint([() => ({ msg: 'x' })]);
      expect(l.check('')).toBe(true);
      expect(l.check('   ')).toBe(true);
      expect(l.hint.value).toBe('');
    });
    it('首个命中胜出 + 默认级别 err + clear 手动清', () => {
      const l = useInputLint([() => ({ msg: '第一' }), () => ({ msg: '第二' })]);
      expect(l.check('v')).toBe(false);
      expect(l.hint.value).toBe('第一');
      expect(l.level.value).toBe('err');
      l.clear();
      expect(l.hint.value).toBe('');
      expect(l.level.value).toBe('');
    });
    it('全规则放行 → true 且 hint 空', () => {
      const l = useInputLint([() => null, () => null]);
      expect(l.check('v')).toBe(true);
      expect(l.hint.value).toBe('');
    });
  });

  describe('indexNameRule', () => {
    const r = indexNameRule();
    it.each(['orders-v2', 'a', 'logs-2026.08.11', 'a-b-c-1'])('合法：%s', v => {
      expect(r(v)).toBeNull();
    });
    it.each(['Orders', 'ABC'])('大写拒绝：%s', v => {
      expect(r(v)!.msg).toContain('小写');
    });
    it.each(['a/b', 'a\\b', 'a*b', 'a?b', 'a"b', 'a<b', 'a>b', 'a|b', 'a b', 'a,b', 'a#b', 'a:b'])('非法字符拒绝：%s', v => {
      expect(r(v)!.msg).toContain('非法字符');
    });
    it.each(['.hidden', '_sys'])('保留开头拒绝：%s', v => {
      expect(r(v)!.msg).toContain('开头');
    });
    it('超 255 字节拒绝、恰 255 放行', () => {
      expect(r('a'.repeat(256))!.msg).toContain('255');
      expect(r('a'.repeat(255))).toBeNull();
    });
  });

  describe('dupRule', () => {
    it('命中默认 warn + 覆盖文案；miss 放行', () => {
      const r = dupRule(() => ['a', 'b'], '模板');
      expect(r('a')).toEqual({ msg: '模板「a」已存在，保存将覆盖', level: 'warn' });
      expect(r('c')).toBeNull();
    });
    it('level=err 时无覆盖文案', () => {
      const r = dupRule(() => ['a'], '索引', 'err');
      expect(r('a')).toEqual({ msg: '索引「a」已存在', level: 'err' });
    });
  });

  describe('格式正则矩阵', () => {
    it.each(['5m', '1h', '-1', '30s', '500ms', '7d'])('TIME_RE 过：%s', v => {
      expect(patternRule(TIME_RE, 'x')(v)).toBeNull();
    });
    it.each(['5', 'm5', '5x', '--1', '1.5h'])('TIME_RE 拒：%s', v => {
      expect(patternRule(TIME_RE, 'x')(v)).toEqual({ msg: 'x' });
    });
    it.each(['auto', '0', '8'])('SLICES_RE 过：%s', v => {
      expect(patternRule(SLICES_RE, 'x')(v)).toBeNull();
    });
    it.each(['AUTO', '-1', '1.5'])('SLICES_RE 拒：%s', v => {
      expect(patternRule(SLICES_RE, 'x')(v)).toEqual({ msg: 'x' });
    });
    it.each(['-1', '500', '0.5'])('RPS_RE 过：%s', v => {
      expect(patternRule(RPS_RE, 'x')(v)).toBeNull();
    });
    it.each(['auto', '-2', '1.'])('RPS_RE 拒：%s', v => {
      expect(patternRule(RPS_RE, 'x')(v)).toEqual({ msg: 'x' });
    });
  });

  describe('jqLiteRule（一律 warn）', () => {
    it.each(['.hits.hits', '[.a[], .b]', '{a: .}', '.'])('合法：%s', v => {
      expect(jqLiteRule()(v)).toBeNull();
    });
    it('非 . / [ 起始 → warn', () => {
      expect(jqLiteRule()('abc')).toEqual({ msg: 'jq 表达式通常以 . 或 [ 起始', level: 'warn' });
    });
    it.each(['(.a', '.a[.b'])('未闭合 → warn：%s', v => {
      expect(jqLiteRule()(v)!.msg).toContain('未闭合');
      expect(jqLiteRule()(v)!.level).toBe('warn');
    });
    it.each(['.a)', '.a]'])('闭合无匹配 → warn：%s', v => {
      expect(jqLiteRule()(v)!.msg).toContain('无匹配');
    });
  });
});
```

- [ ] **Step 2: 跑测试确认失败**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/useInputLint.spec.ts
```

Expected: FAIL——`../composables/useInputLint` 模块不存在。

- [ ] **Step 3: 实现 useInputLint.ts + theme.css 提示条**

**3a. 新建 `composables/useInputLint.ts`**：

```ts
import { ref, type Ref } from 'vue';

/* ux2 Task 11：非编辑器输入智能——实体名查重/命名规则 + 结构化格式值校验。
   composable 只出数据（hint/level/check/clear），提示条样式全仓单一出处 theme.css .il-hint */

export type LintLevel = 'err' | 'warn';
export type LintRule = (v: string) => { msg: string; level?: LintLevel } | null;

export interface InputLint {
  hint: Ref<string>;
  level: Ref<LintLevel | ''>;
  /** 逐规则跑、首个命中胜出；trim 后空串一律放行（空值语义交必填/默认值逻辑）。返回是否通过 */
  check: (v: string) => boolean;
  clear: () => void;
}

export function useInputLint(rules: LintRule[]): InputLint {
  const hint = ref('');
  const level = ref<LintLevel | ''>('');
  function clear() { hint.value = ''; level.value = ''; }
  function check(v: string): boolean {
    clear();
    const t = (v || '').trim();
    if (!t) return true;
    for (const r of rules) {
      const hit = r(t);
      if (hit) { hint.value = hit.msg; level.value = hit.level ?? 'err'; return false; }
    }
    return true;
  }
  return { hint, level, check, clear };
}

/** ES 索引名规则（spec §4-1 钦定）：全小写；禁 \/*?"<>| 空格 , # :；禁 . / _ 开头；≤255 字节 */
export function indexNameRule(): LintRule {
  return (v) => {
    if (/[A-Z]/.test(v)) return { msg: '索引名必须全小写' };
    if (/[\\/*?"<>| ,#:]/.test(v)) return { msg: '索引名含非法字符（\\ / * ? " < > | 空格 , # :）' };
    if (/^[._]/.test(v)) return { msg: '索引名不得以 . 或 _ 开头（保留给系统索引）' };
    if (new TextEncoder().encode(v).length > 255) return { msg: '索引名超长（>255 字节）' };
    return null;
  };
}

/** 实体查重：默认 warn（put 覆盖语义）；建索引等硬失败场景传 'err' */
export function dupRule(existing: () => Iterable<string>, what: string, level: LintLevel = 'warn'): LintRule {
  return (v) => {
    for (const e of existing()) {
      if (e === v) return { msg: `${what}「${v}」已存在${level === 'err' ? '' : '，保存将覆盖'}`, level };
    }
    return null;
  };
}

/** 结构化格式值：正则一次性判定 */
export function patternRule(re: RegExp, msg: string): LintRule {
  return (v) => (re.test(v) ? null : { msg });
}

export const TIME_RE = /^-1$|^\d+(ms|s|m|h|d)$/;
export const SLICES_RE = /^auto$|^\d+$/;
export const RPS_RE = /^-1$|^\d+(\.\d+)?$/;

/** jq 轻量预检（spec §4-2：括号配对/非法起始符，不引 jq 引擎）。
   一律 warn——字符串字面量内括号可能误报，只提醒不阻断。
   执行实证修正：起始符放行 `{`/`(`（计划原正则 /^[.|[]/ 与本计划测试自相矛盾——`{a: .}` 钦定合法、`(.a` 钦定走「未闭合」而非起始拦截；以测试为权威规格校准，msg 文案测试钉死不动） */
export function jqLiteRule(): LintRule {
  const close: Record<string, string> = { ')': '(', ']': '[', '}': '{' };
  return (v) => {
    if (!/^[.[{(]/.test(v)) return { msg: 'jq 表达式通常以 . 或 [ 起始', level: 'warn' };
    const stack: string[] = [];
    for (const ch of v) {
      if (ch === '(' || ch === '[' || ch === '{') stack.push(ch);
      else if (ch in close) {
        if (stack.pop() !== close[ch]) return { msg: `括号不配对：「${ch}」无匹配开放符`, level: 'warn' };
      }
    }
    if (stack.length) return { msg: '括号不配对：有未闭合括号', level: 'warn' };
    return null;
  };
}
```

**3b. theme.css L431-432 后插入**（锚：`.err-bar .btn { flex-shrink: 0; margin-left: auto; }` 行之后）：

```css
/* ux2 useInputLint 行内提示条：字段级紧凑形态（.err-bar 全宽条对字段过重）。
   双级别共享 --err/--warn 变量，全仓单一出处防各页漂移（spec §6 风险行） */
.il-hint { margin-top: 4px; font-size: 11px; line-height: 1.4; }
.il-hint.il-err { color: var(--err); }
.il-hint.il-warn { color: var(--warn); }
```

- [ ] **Step 4: 跑 spec 确认通过**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/useInputLint.spec.ts
```

Expected: PASS。

- [ ] **Step 5: 8 视图接线（逐触点原文 → 新文）**

**统一提示条模板**（每触点 input 后紧跟；`xx` 换各触点前缀）：

```vue
<div v-if="xxHint" class="il-hint" :class="'il-' + xxLevel">{{ xxHint }}</div>
```

**布局约束（质量审查实证补记）**：提示条父容器必须是纵 flex/block；行内 flex 容器需 wrap + 提示条 flex-basis: 100% 占整行折到字段下方，grid 容器需指定提示条与 input 同列——禁止给 .il-hint 全局 flex-basis（纵 flex 主轴=高度会炸健康触点）。布局数值不可走 vitest 钉（happy-dom 无布局引擎），视觉验收归真机场景。

**统一 import**：每视图 script 加 `import { useInputLint, ... } from '../composables/useInputLint';`（按需带规则工厂）；vue import 补 `watch` 的四处实锤：ConfigValidator L125 `import { ref } from 'vue';` → `import { ref, watch } from 'vue';`、PainlessLab L103 `import { ref, onMounted } from 'vue';` → `import { ref, onMounted, watch } from 'vue';`、Templates L133 无 watch 补入、UBQ L138 `import { ref, computed } from 'vue';` → `import { ref, computed, watch } from 'vue';`（SearchTemplates L98 / PitScroll L125 / Rest L89 / IndexSettings L208 已有 watch，零改动）。

**① ConfigValidatorView（createName：索引名规则 + 查重 err，on-input）**

模板 L91 原文：

```vue
<input v-model="createName" class="inp sm-inp" placeholder="新索引名" />
```

其后插提示条，改后形态：

```vue
<input v-model="createName" class="inp sm-inp" placeholder="新索引名" />
<div v-if="createNameHint" class="il-hint" :class="'il-' + createNameLevel">{{ createNameHint }}</div>
```

script L147 `const createName = ref('');` 后插：

```ts
const { hint: createNameHint, level: createNameLevel, check: createNameCheck } = useInputLint([
  indexNameRule(),
  dupRule(() => store.indices.map(i => i.index), '索引', 'err'),
]);
watch(createName, v => createNameCheck(v));
```

（store L138 已注入实锤；import 带 `indexNameRule, dupRule`。）

**② TemplatesView（newName：查重 warn + datalist，on-input）**

模板 L107 原文：

```vue
<input v-model="newName" placeholder="模板名（如 logs-order-*）" class="tv2-input" />
```

改为：

```vue
<input v-model="newName" placeholder="模板名（如 logs-order-*）" class="tv2-input" list="tv2-names" />
<datalist id="tv2-names"><option v-for="t in [...indexTemplates, ...componentTemplates]" :key="t.name" :value="t.name" /></datalist>
<div v-if="newNameHint" class="il-hint" :class="'il-' + newNameLevel">{{ newNameHint }}</div>
```

script L159 `const newName = ref('');` 后插：

```ts
const { hint: newNameHint, level: newNameLevel, check: newNameCheck } = useInputLint([
  dupRule(() => [...indexTemplates.value, ...componentTemplates.value].map(t => t.name), '模板'),
]);
watch(newName, v => newNameCheck(v));
```

（indexTemplates/componentTemplates 元素带 `.name`，L169-179 实锤；闭包迟引用无 TDZ。import 带 `dupRule`。）

**③ SearchTemplatesView（curId：查重 warn + datalist，on-input）**

模板 L43 原文：

```vue
<input v-model="curId" class="st-id-inp" placeholder="模板 ID（如 bond-search）" />
```

改为：

```vue
<input v-model="curId" class="st-id-inp" placeholder="模板 ID（如 bond-search）" list="st-ids" />
<datalist id="st-ids"><option v-for="t in templates" :key="t.id" :value="t.id" /></datalist>
<div v-if="curIdHint" class="il-hint" :class="'il-' + curIdLevel">{{ curIdHint }}</div>
```

script L126 `const curId = ref('');` 后插：

```ts
const { hint: curIdHint, level: curIdLevel, check: curIdCheck } = useInputLint([
  dupRule(() => templates.value.map(t => t.id), '模板'),
]);
watch(curId, v => curIdCheck(v));
```

（templates 元素带 `.id`、exists helper L173 实锤。import 带 `dupRule`。）

**④ PainlessLabView（scriptId：查重 warn + datalist，on-input）**

模板 L66 原文：

```vue
<input v-model="scriptId" placeholder="脚本 ID（保存用）" class="pl-inp-sm" />
```

改为：

```vue
<input v-model="scriptId" placeholder="脚本 ID（保存用）" class="pl-inp-sm" list="pl-ids" />
<datalist id="pl-ids"><option v-for="s in storedList" :key="s.id" :value="s.id" /></datalist>
<div v-if="scriptIdHint" class="il-hint" :class="'il-' + scriptIdLevel">{{ scriptIdHint }}</div>
```

script L117 `const scriptId = ref('');` 后插：

```ts
const { hint: scriptIdHint, level: scriptIdLevel, check: scriptIdCheck } = useInputLint([
  dupRule(() => storedList.value.map(s => s.id), '脚本'),
]);
watch(scriptId, v => scriptIdCheck(v));
```

（storedList 元素带 `.id`，L179-181 实锤。import 带 `dupRule`。）

**⑤ IndexSettingsView（refresh_interval：TIME_RE，失焦 + 输入即清）**

模板 L62 原文：

```vue
<input v-model="form.refresh_interval" class="is-input mono" placeholder="1s / 30s / -1（禁用）" />
```

改为：

```vue
<input v-model="form.refresh_interval" class="is-input mono" placeholder="1s / 30s / -1（禁用）" @blur="riCheck(form.refresh_interval)" />
<div v-if="riHint" class="il-hint" :class="'il-' + riLevel">{{ riHint }}</div>
```

script L233 `const form = ref<Record<string, any> | null>(null);` 后插：

```ts
const { hint: riHint, level: riLevel, check: riCheck, clear: riClear } = useInputLint([
  patternRule(TIME_RE, '时间格式：数字+单位（ms/s/m/h/d），或 -1 禁用'),
]);
watch(() => form.value?.refresh_interval, () => riClear());
```

（import 带 `patternRule, TIME_RE`。）

**⑥ PitScrollView（keepAlive：TIME_RE，失焦 + 输入即清）**

模板 L35 原文：

```vue
<input v-model="keepAlive" class="pt-ii" placeholder="5m / 1h" />
```

改为：

```vue
<input v-model="keepAlive" class="pt-ii" placeholder="5m / 1h" @blur="keepAliveCheck(keepAlive)" />
<div v-if="keepAliveHint" class="il-hint" :class="'il-' + keepAliveLevel">{{ keepAliveHint }}</div>
```

script L139 `const keepAlive = ref('5m');` 后插：

```ts
const { hint: keepAliveHint, level: keepAliveLevel, check: keepAliveCheck, clear: keepAliveClear } = useInputLint([
  patternRule(TIME_RE, 'keepAlive 格式：数字+单位（ms/s/m/h/d），如 5m / 1h'),
]);
watch(keepAlive, () => keepAliveClear());
```

（import 带 `patternRule, TIME_RE`。）

**⑦ UpdateByQueryView（slices + requestsPerSecond，失焦 + 输入即清）**

模板 L44 原文：

```vue
<input v-model="slices" class="inp" placeholder="auto / 数字" />
```

改为：

```vue
<input v-model="slices" class="inp" placeholder="auto / 数字" @blur="slicesCheck(slices)" />
<div v-if="slicesHint" class="il-hint" :class="'il-' + slicesLevel">{{ slicesHint }}</div>
```

模板 L61 原文：

```vue
<input v-model="requestsPerSecond" class="inp" placeholder="-1 = 不限 / 500 = 500 doc/s" />
```

改为：

```vue
<input v-model="requestsPerSecond" class="inp" placeholder="-1 = 不限 / 500 = 500 doc/s" @blur="rpsCheck(requestsPerSecond)" />
<div v-if="rpsHint" class="il-hint" :class="'il-' + rpsLevel">{{ rpsHint }}</div>
```

script L159 `const requestsPerSecond = ref('');` 后插：

```ts
const { hint: slicesHint, level: slicesLevel, check: slicesCheck, clear: slicesClear } = useInputLint([
  patternRule(SLICES_RE, 'slices：auto 或整数'),
]);
const { hint: rpsHint, level: rpsLevel, check: rpsCheck, clear: rpsClear } = useInputLint([
  patternRule(RPS_RE, 'requests_per_second：-1 不限，或数字（可小数）'),
]);
watch(slices, () => slicesClear());
watch(requestsPerSecond, () => rpsClear());
```

（import 带 `patternRule, SLICES_RE, RPS_RE`。）

**⑧ RestView（jqExpr：jqLiteRule warn，失焦 + 输入即清）**

模板 L48 原文：

```vue
<input v-model="jqExpr" class="inp mono rt-jq" placeholder="JQ 过滤响应（回车应用）" @keydown.enter="applyJq" />
```

改为：

```vue
<input v-model="jqExpr" class="inp mono rt-jq" placeholder="JQ 过滤响应（回车应用）" @keydown.enter="applyJq" @blur="jqCheck(jqExpr)" />
<div v-if="jqHint" class="il-hint" :class="'il-' + jqLevel">{{ jqHint }}</div>
```

script L127 `const jqExpr = ref('');` 后插：

```ts
const { hint: jqHint, level: jqLevel, check: jqCheck, clear: jqClear } = useInputLint([jqLiteRule()]);
watch(jqExpr, () => jqClear());
```

（import 带 `jqLiteRule`。）

- [ ] **Step 6: 受影响 spec 绿 + 全量 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npx vitest run src/__tests__/useInputLint.spec.ts src/__tests__/qualityThreeState.spec.ts src/__tests__/dslAssistPenetration.spec.ts src/__tests__/devtoolsSmartAssist.spec.ts src/__tests__/devxThreeState.spec.ts src/__tests__/fieldPickerPenetration.spec.ts src/__tests__/dataThreeState.spec.ts
```

Expected: PASS。然后：

```powershell
npm run test; npm run typecheck
```

Expected: 全量绿、typecheck 0 错。

- [ ] **Step 7: Commit**

```powershell
cd d:\idea_project\spring-starter-integration-platform; git add es-rebuild-spring-boot-starter/console/src/composables/useInputLint.ts es-rebuild-spring-boot-starter/console/src/__tests__/useInputLint.spec.ts es-rebuild-spring-boot-starter/console/src/theme.css es-rebuild-spring-boot-starter/console/src/views/ConfigValidatorView.vue es-rebuild-spring-boot-starter/console/src/views/TemplatesView.vue es-rebuild-spring-boot-starter/console/src/views/SearchTemplatesView.vue es-rebuild-spring-boot-starter/console/src/views/PainlessLabView.vue es-rebuild-spring-boot-starter/console/src/views/IndexSettingsView.vue es-rebuild-spring-boot-starter/console/src/views/PitScrollView.vue es-rebuild-spring-boot-starter/console/src/views/UpdateByQueryView.vue es-rebuild-spring-boot-starter/console/src/views/RestView.vue; git commit -m "feat(ux2): Task 11 useInputLint 非编辑器输入智能（实体名查重/索引名规则/格式值失焦校验，8 触点）"
```

- [ ] **Step 8（spec 审查修复轮补记）: 9 处提示条插值修复 + 证伪用例**

spec 审查发现：8 触点 9 处提示条正文落地为字面文本 `xxHint`（丢 `{{ }}` 插值）——规则命中时用户看到变量名而非文案；且爆炸半径设计（挂载面 hint 恒空、`v-if` 恒不渲染）使既有 spec 无法证伪。修复：

1. 9 处 `> xxHint </div>` → `>{{ xxHint }}<`（ConfigValidator L92 / Templates L109 / SearchTemplates L45 / PainlessLab L68 / IndexSettings L63 / PitScroll L36 / UBQ L45/L63 / Rest L49）。
2. devxThreeState.spec.ts C4 用例后新增证伪用例（修复前红——文本是字面 `scriptIdHint`；修复后绿）：

```ts
  it('ux2 Task 11：scriptId 查重命中 → il-hint 出 warn 文案（插值回归钉——字面文本 bug 曾漏网）', async () => {
    const { app, host } = await mountView(PainlessLabView, '#/painless-lab');
    const idInp = host.querySelector<HTMLInputElement>('.pl-inp-sm')!;
    idInp.value = 'my-script';
    idInp.dispatchEvent(new Event('input'));
    await settle(3);
    const hint = host.querySelector('.il-hint');
    expect(hint, '查重命中必须出提示条').toBeTruthy();
    expect(hint!.classList.contains('il-warn'), 'dupRule 默认 warn 级').toBe(true);
    expect(hint!.textContent, '提示条必须渲染插值文案而非变量名').toContain('my-script');
    expect(hint!.textContent).toContain('已存在');
    app.unmount();
  });
```

3. useInputLint.ts jqLiteRule JSDoc 补第三行「执行实证修正」说明（与计划 3a 同步）。

---

### Task 12: 全量回归 + 构建 + 核字节 + 7789 真机五场景验收

**版本纪律**：ux2 全程 `2.4.0.RELEASE` 本地覆盖安装；`2.5.0.RELEASE` 版本升级与 deploy 归主线 Task 9，本计划不动版本号。

**Files:** 无新增/修改（纯验证 Task；发现问题走修复分支）

- [ ] **Step 1: 前端全量 + typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npm run test; npm run typecheck
```

Expected: 全量绿（78 既有文件 1302 用例基线 + 本计划新增 spec 递增）、typecheck 0 错。

- [ ] **Step 2: 前端构建**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console; npm run build
```

Expected: vite build 成功（monaco chunk 含 sql contribution，体积增量 ~20KB 以内，spec §6 评估）。

- [ ] **Step 3: starter 打包安装（覆盖本地仓）**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter; mvn -o clean install
```

Expected: BUILD SUCCESS（exec-maven-plugin 复跑前端构建进 jar；后端测试全绿）。若因离线依赖缺失失败，去 `-o` 重跑。

- [ ] **Step 4: 核字节三件套**

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = 'd:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\target\es-rebuild-spring-boot-starter-2.4.0.RELEASE.jar'
$z = [IO.Compression.ZipFile]::OpenRead($jar)
($z.Entries | Where-Object { $_.FullName -like 'BOOT-INF/*' }).Count
($z.Entries | Where-Object { $_.FullName -like '*console/index.html' }).FullName
$z.Dispose()
```

Expected: 第一行输出 **`0`**（fat jar 防线，仓根 AGENTS.md 最致命约定）；第二行输出 1 条 `static/console/index.html`（或等价 console 产物路径）。

- [ ] **Step 5: 宿主重打包 + 核嵌套 jar hash**

```powershell
# Windows 文件锁：不停实例 package 会失败/起旧包
$p = (Get-NetTCPConnection -LocalPort 7789 -State Listen).OwningProcess | Select-Object -First 1
Stop-Process -Id $p -Force
cd d:\basic-analysis\onshore-bond-basic; mvn -o clean package -DskipTests
```

（`-DskipTests`：宿主全量测试属宿主回归范畴，本步只换嵌套 starter jar。）

核嵌套（嵌套 jar 字节必须与本地仓逐字节一致）：

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
$z = [IO.Compression.ZipFile]::OpenRead('d:\basic-analysis\onshore-bond-basic\target\bond-basic-0.0.1-SNAPSHOT.jar')
$e = $z.Entries | Where-Object { $_.FullName -like '*es-rebuild-spring-boot-starter*.jar' } | Select-Object -First 1
$tmp = "$env:TEMP\ux2-nested-check.jar"
[IO.Compression.ZipFileExtensions]::ExtractToFile($e, $tmp, $true)
$z.Dispose()
(Get-FileHash $tmp).Hash -eq (Get-FileHash 'D:\mvn_repository\com\innodealing\es-rebuild-spring-boot-starter\2.4.0.RELEASE\es-rebuild-spring-boot-starter-2.4.0.RELEASE.jar').Hash
```

Expected: `True`。

- [ ] **Step 6: 起 7789 实例**

```powershell
Start-Process -FilePath 'java' -ArgumentList '-jar','d:\basic-analysis\onshore-bond-basic\target\bond-basic-0.0.1-SNAPSHOT.jar' -WorkingDirectory 'd:\basic-analysis\onshore-bond-basic'
$up = $false; for ($i = 0; $i -lt 60; $i++) { if (Get-NetTCPConnection -LocalPort 7789 -State Listen -ErrorAction SilentlyContinue) { $up = $true; break }; Start-Sleep -Seconds 2 }
$up
```

Expected: `True`（2 分钟内端口起来）。

- [ ] **Step 7: Browser 真机五场景验收（三钦定 + JsonArea + input lint）**

dispatch Browser subagent，逐场景过/不过 + 截图回传（场景不过 → 修复后重验，不许跳）：

**S1 语法桥三栏高亮**（Task 7 验收）
- URL：`http://localhost:7789/onshore-bond-basic/console/index.html?v=ux2t12#/search`（`?v=` 破缓存必带）
- 操作：切到「语法桥」模式页签（QueryHub bridge 模式，QueryHubView L75 实锤）→ SQL 栏敲 `SELECT * FROM orders` → 点「一键转换」
- 断言：三栏均为 Monaco（`.monaco-host`×3）；SQL 关键字着色；DSL 栏 json 高亮；Lucene 栏 lucene 高亮；截图

**S2 DSL 裸词补全接受产合法 JSON**（Task 2/3 钦定场景）
- URL：`#/search` 默认 dsl 模式主编辑器
- 操作：编辑器清空 → 敲 `{` 回车 → 新行敲 `ma`（不带引号）→ 候选列表出 `"match"` 带引号候选 → Tab 接受
- 断言：接受后该行为 `"match": {` 形态（合法 JSON）；全文 JSON 诊断无红；截图

**S3 json(528) quick fix 一键修复**（Task 4 钦定场景）
- 操作：编辑器构造 `{a: 1}` → 等红波浪 marker → 悬停/点击 marker → quick fix「键加双引号」
- 断言：修复后成 `{"a": 1}`；marker 消失；截图

**S4 JsonArea 内核 + 工具栏不回归**（Task 10 验收）
- URL：`#/indices`（IndexHub 数据浏览，router L30 实锤）
- 断言：DSL 编辑区为 Monaco（`.ja` 外壳内 `.view-lines` 在位）；敲合法 JSON 圆点绿、敲非法圆点红 + err 文案；「格式化」按钮对 `{"a":1}` 产 2 空格缩进；截图

**S5 输入 lint 行内提示**（Task 11 验收）
- URL：`#/config-validator`（router L92 实锤）
- 操作：createName 输入 `ABC`
- 断言：出 `.il-hint.il-err` 含「小写」；改输 `orders-v2` hint 消；截图

- [ ] **Step 8: 修复与收尾**

任一场景不过：systematic-debugging 定位 → 修复 → 重跑相关 spec + 全量 → 重走 Step 2-7 对应环节 → `git commit -m "fix(ux2): 真机验收 <场景> 修复：<根因>"`。全过则本 Task 零 commit，ux2 收口。
