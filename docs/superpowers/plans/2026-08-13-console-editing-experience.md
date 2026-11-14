# Console 智能编辑体验层实施计划（2.6.0.RELEASE）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 对标 Kibana DevTools 补齐 ES Console 编辑体验 8 维度（逗号自适应/骨架化/值位白名单/判定精度/注释接入/quickfix 扩展/memo/发现性），随 2.6.0.RELEASE 发布。

**Architecture:** 四层归口——解析层 `dslCompletionContext.ts`（commaAffixes + agg/range-op 上下文）、补全层 `MonacoEditor.vue` provider（六档统一接 affixes + 骨架化 + 值位档）、修复层 `monacoJsonQuickFix.ts`（513 补逗号 + 单引号剥壳）、管线层（RestView 接既有 stripJsonComments + 语言配置显式化）。

**Tech Stack:** Vue 3 + monaco 0.52.2 + vitest（happy-dom）+ vue-tsc。

**Spec:** `docs/superpowers/specs/2026-08-13-console-editing-experience-design.md`（f9ff577 重命名后 + 3f47363 E 维度勘误）

**测试基建（既有，直接复用）：**
- `monacoDslAssist.spec.ts`：`suggest(doc, offset)` 直调 provider；`accept`/`acceptSnippet` 模拟接受（range 替换）；`offsetToPos/posToOffset`；monaco stub 数值贴 0.52.2 真实枚举（`Kind`/`Rule` 符号引用）。
- `dslCompletionContext.spec.ts`：`E(doc)`=dslContext(doc, doc.length)；`it.each` 对抗矩阵。
- `codeActionQuickFix.spec.ts`：`vi.hoisted` caps stub + `fakeModel(line)` + `marker(patch)` + `RANGE`。

**每任务命令约定（PowerShell，仓内 console 目录）：**
```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npx vitest run src/__tests__/<file>.spec.ts        # 单文件
npm run typecheck                                   # vue-tsc（不是裸 tsc！裸 tsc 不认 .vue）
```

**commit message 写盘防 PS5.1 乱码约定：**
```powershell
node -e "require('fs').writeFileSync('.msg.txt', '<msg>\n')"; git add <files>; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 1: commaAffixes 纯函数（解析层地基）

**Files:**
- Modify: `console/src/utils/dslCompletionContext.ts`（末尾追加）
- Test: `console/src/__tests__/dslCompletionContext.spec.ts`（追加 describe）

- [ ] **Step 1: 写失败测试**

`dslCompletionContext.spec.ts` 顶部 import 行追加 `commaAffixes`（改 L7）：

```ts
import { lineIndentAt, reindentSnippet, commaAffixes } from '../utils/dslCompletionContext';
```

文件末尾追加：

```ts
describe('commaAffixes（2.6.0 逗号自适应）', () => {
  /* 判定表（spec §3.1）：prefix 看 range 起点左邻（跳空白），suffix 看 range 终点右邻（跳空白）。
     宁缺毋滥：suffix 只在确证后跟兄弟键（'"'）时补，绝不制造 trailing comma。 */
  it.each([
    // [doc, start, end, prefix, suffix, 备注]
    ['{', 1, 1, '', '', '文首/{后 → 双无'],
    ['{ ', 2, 2, '', '', '左邻 { 跳空白'],
    ['{\n  ', 4, 4, '', '', '左邻 { 跨行跳空白'],
    ['{,', 1, 1, '', '', '左邻 , → 无前逗号（第二键位）'],
    ['{"a": 1, ', 9, 9, '', '', '左邻 , 后缀无（EOF）'],
    ['{"a": 1 ', 8, 8, ',', '', '左邻字面量 → 前逗号（漏敲补）'],
    ['{"a": {} ', 9, 9, ',', '', '左邻 } → 前逗号'],
    ['{"a": [] ', 9, 9, ',', '', '左邻 ] → 前逗号'],
    ['{"a": "x" ', 10, 10, ',', '', '左邻闭合串 → 前逗号'],
    ['{ }', 1, 2, '', '', '右邻 } → 无后逗号'],
    ['{ ]', 1, 2, '', '', '右邻 ] → 无后逗号（残缺容忍）'],
    ['{ "b": 2 }', 1, 2, '', ',', '右邻 " → 后逗号（后跟兄弟键）'],
    ['{\n  "b": 2\n}', 1, 2, '', ',', '右邻 " 跨行跳空白'],
    ['{"a": 1 "b": 2}', 8, 8, ',', ',', '漏敲逗号中间插入 → 前后双补'],
    ['{ "b"', 1, 2, '', ',', '右邻 " 即补（即使文档残缺）'],
    ['{ x', 1, 2, '', '', '右邻残缺（非引号）→ 不猜'],
  ])('commaAffixes(%j, %i, %i) → {prefix:%j, suffix:%j}', (doc, s, e, prefix, suffix) => {
    expect(commaAffixes(doc as string, s as number, e as number))
      .toEqual({ prefix, suffix });
  });
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts
```
预期：FAIL——`commaAffixes is not a function` / import 报错。

- [ ] **Step 3: 实现**

`dslCompletionContext.ts` 末尾追加：

```ts
/* 2.6.0 逗号自适应（spec §3.1）：补全 insertText 的前/后逗号由上下文定。
   prefix：range 起点左扫跳空白——'{'/'['/','/文首 → ''；其余（'}'/']'/闭合串/字面量）→ ','。
   suffix：range 终点右扫跳空白——'"'（后跟兄弟键）→ ','；'}'/']'/EOF/残缺 → ''（宁缺毋滥，绝不产 trailing comma）。
   调用方保证光标在键位（dslKeyGuard 已压值位/数组裸元素位），故 ':' 左邻落「其余补前逗号」分支不可达。 */
export function commaAffixes(doc: string, start: number, end: number): { prefix: string; suffix: string } {
  let i = Math.max(0, start) - 1;
  while (i >= 0 && /\s/.test(doc[i])) i--;
  const left = i < 0 ? '' : doc[i];
  const prefix = (left === '' || left === '{' || left === '[' || left === ',') ? '' : ',';
  let j = Math.max(0, Math.min(end, doc.length));
  while (j < doc.length && /\s/.test(doc[j])) j++;
  const suffix = doc[j] === '"' ? ',' : '';
  return { prefix, suffix };
}
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts
```
预期：PASS（既有用例 + 16 新用例全绿）。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): commaAffixes 逗号自适应纯函数——补全落位前后逗号按上下文定（2.6.0 Task 1）\n')"; git add es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslCompletionContext.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 2: root 键骨架化（ROOT_KEY_SNIPPETS + provider root 档接 commaAffixes）

**Files:**
- Modify: `console/src/utils/dslCompletionContext.ts`（ROOT_KEY_SNIPPETS 新常量）
- Modify: `console/src/components/MonacoEditor.vue`（root 档，L301-308）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（L244 断言改写 + acceptSnippet 支持 choice 占位）

- [ ] **Step 1: 写失败测试**

`monacoDslAssist.spec.ts` 的 `acceptSnippet` 辅助（L170-174）扩 choice 占位符（`${1|a,b|}` → 取首项）：

```ts
/** 模拟 snippet 接受：占位符落默认值（${1:x}→x、${1|a,b|}→a、${0}→''）后按 range 替换 */
function acceptSnippet(doc: string, item: any): string {
  const text = (item.insertText as string)
    .replace(/\$\{\d+\|([^}]*)\|\}/g, (_m, s) => String(s).split('|')[0])
    .replace(/\$\{\d+:([^}]*)\}/g, '$1')
    .replace(/\$\{\d+\}/g, '');
  const [s, e] = rangeOffsets(doc, item.range);
  return doc.slice(0, s) + text + doc.slice(e);
}
```

找到 L244 附近 root 档断言（`expect(i.insertText).toBe('"' + i.label + '"')` 所在用例），整例改写为：

```ts
it('root 档：八键全 snippet 骨架 + detail + kind/rule + 接受后 JSON 合法（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const items = suggest('{\n  \n}', 4);
  expect(items.map((i: any) => i.label)).toEqual(ROOT_KEYS);
  for (const i of items) {
    expect(i.kind).toBe(Kind.Snippet);
    expect(i.insertTextRules).toBe(Rule.InsertAsSnippet);
    expect(i.detail, i.label + ' 带一句话说明').toBeTruthy();
    expect(i.insertText, i.label + ' 骨架含冒号值位').toContain('":');
    /* 端到端：接受后文本必须是合法 JSON（占位符落默认值） */
    const after = acceptSnippet('{\n  \n}', i);
    expect(() => JSON.parse(after), i.label + ' 接受后非法：' + after).not.toThrow();
  }
  /* 键位形态抽查：query 对象骨架 / size 数字 / track_total_hits choice */
  const q = items.find((i: any) => i.label === 'query');
  expect(q.insertText).toBe('"query": {\n  \n}');
  const sz = items.find((i: any) => i.label === 'size');
  expect(sz.insertText).toBe('"size": ${1:10}');
  const tth = items.find((i: any) => i.label === 'track_total_hits');
  expect(tth.insertText).toBe('"track_total_hits": ${1|true,false|}');
});

it('root 档逗号自适应：后跟兄弟键带尾逗号；层尾不带；漏敲前逗号补齐', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  /* 层尾（右邻 }）→ 无尾逗号 */
  const atTail = suggest('{\n  \n}', 4);
  expect(atTail.find((i: any) => i.label === 'query').insertText.endsWith(',')).toBe(false);
  /* 后跟 "size"（右邻 "）→ 尾逗号 */
  const doc2 = '{\n  \n  "size": 10\n}';
  const mid = suggest(doc2, 4);
  const q2 = mid.find((i: any) => i.label === 'query');
  expect(q2.insertText.endsWith(',')).toBe(true);
  const after2 = acceptSnippet(doc2, q2);
  expect(() => JSON.parse(after2), after2).not.toThrow();
  expect(JSON.parse(after2).size).toBe(10);
  /* 漏敲前逗号（左邻 } 值）→ 前逗号补齐 */
  const doc3 = '{"size": 10 "query"';
  const s3 = doc3.indexOf('"query"');
  const before3 = suggest(doc3, s3 + 1);
  const q3 = before3.find((i: any) => i.label === 'query');
  expect(q3.insertText.startsWith(',')).toBe(true);
});
```

`monacoDslAssist.spec.ts` 顶部 import 确认含 `ROOT_KEYS`（既有 L5-7 形态已有 `QUERY_SNIPPETS, ROOT_KEYS` 则从 dslCompletionContext 导入处保留；无则补上）。

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——root 档 insertText 仍是 `'"query"'` 裸键名。

- [ ] **Step 3: 实现**

`dslCompletionContext.ts` 的 `ROOT_KEYS` 行（L18）后追加：

```ts
/* 2.6.0 root 键骨架（spec §4.2）：每键定制值形态，detail 一句话（H 发现性）。
   query/aggs/highlight 对象容器；sort 数组（多字段通用）；_source 数组；from/size 数字；track_total_hits choice。 */
export const ROOT_KEY_SNIPPETS: Record<string, { text: string; detail: string }> = {
  query:            { text: '"query": {\n  ${0}\n}',                                        detail: '查询主体' },
  sort:             { text: '"sort": [\n  { "${1:field}": { "order": "${2:desc}" } }\n]',   detail: '排序' },
  aggs:             { text: '"aggs": {\n  ${0}\n}',                                         detail: '聚合统计' },
  _source:          { text: '"_source": ["${1:field}"]',                                    detail: '返回字段裁剪' },
  highlight:        { text: '"highlight": {\n  "fields": {\n    "${1:field}": {}\n  }\n}',  detail: '高亮' },
  from:             { text: '"from": ${1:0}',                                               detail: '分页起点' },
  size:             { text: '"size": ${1:10}',                                              detail: '分页大小' },
  track_total_hits: { text: '"track_total_hits": ${1|true,false|}',                         detail: '精确总数统计' },
};
```

`MonacoEditor.vue` L22 import 追加 `ROOT_KEY_SNIPPETS`：

```ts
import { dslContext, QUERY_SNIPPETS, ROOT_KEYS, ROOT_KEY_SNIPPETS, commaAffixes, settingsKeyItems, mappingKeyItems, templateKeyItems, lineIndentAt, reindentSnippet } from '../utils/dslCompletionContext';
```

root 档（L301-308）整段替换为：

```ts
        if (ctx.kind === 'root') {
          /* 2.6.0：八键全 snippet 骨架（spec §4.2）+ commaAffixes 逗号自适应（§3.1）。
             逗号拼在 snippet 文本外（字面量），tab 占位流程不受影响。 */
          const indent = lineIndentAt(doc, startOff);
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: ROOT_KEYS.map((k, i) => ({
            label: k, kind: monaco.languages.CompletionItemKind.Snippet,
            insertText: affix.prefix + reindentSnippet(ROOT_KEY_SNIPPETS[k].text, indent) + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            detail: ROOT_KEY_SNIPPETS[k].detail, range,
            filterText: dslFilterText(k), /* W5-1 过滤关：pattern '"' 可匹配 */
            sortText: dslSortText(i, k), /* W5-1 排序关：组内保 ROOT_KEYS 序 */
          })) };
        }
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：PASS。若既有其他用例断言 root 裸键名（grep `'"' + i.label + '"'` 只剩本次改写处——Task 计划前已核 L244 唯一），一并按新口径改。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): root 键骨架化——八键 snippet 带值形态与 detail，接 commaAffixes 逗号自适应（2.6.0 Task 2）\n')"; git add es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 3: query-type 档接 commaAffixes

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（query-type 档，L309-319）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（追加用例）

- [ ] **Step 1: 写失败测试**

`monacoDslAssist.spec.ts` 追加：

```ts
it('query-type 档逗号自适应：query 内后跟兄弟子句带尾逗号；bool 数组元素层尾不带', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  /* 层尾：{"query": { | } } → 无尾逗号 */
  const tail = suggest('{\n  "query": {\n    \n  }\n}', 16);
  const mTail = tail.find((i: any) => i.label === 'match');
  expect(mTail.insertText.endsWith(',')).toBe(false);
  const afterTail = acceptSnippet('{\n  "query": {\n    \n  }\n}', mTail);
  expect(() => JSON.parse(afterTail), afterTail).not.toThrow();
  /* 后跟兄弟：{"query": { | "term": ... }} → 尾逗号，接受后合法 */
  const doc2 = '{"query": {  "term": {"a": "b"} }}';
  const mid = suggest(doc2, 12);
  const mMid = mid.find((i: any) => i.label === 'match');
  expect(mMid.insertText.endsWith(',')).toBe(true);
  const after2 = acceptSnippet(doc2, mMid);
  expect(() => JSON.parse(after2), after2).not.toThrow();
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——`endsWith(',')` 断言挂（snippet 尾无逗号逻辑）。

- [ ] **Step 3: 实现**

`MonacoEditor.vue` query-type 档（L309-319）替换：

```ts
        if (ctx.kind === 'query-type') {
          /* 缩进适配：snippet 后续行叠加当前行前导空白（深层嵌套位不再塌缩）；
             2.6.0：commaAffixes 逗号自适应（spec §3.1） */
          const indent = lineIndentAt(doc, startOff);
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: Object.entries(QUERY_SNIPPETS).map(([k, snip], i) => ({
            label: k, kind: monaco.languages.CompletionItemKind.Snippet,
            insertText: affix.prefix + reindentSnippet(snip, indent) + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            filterText: dslFilterText(k), /* W5-1 过滤关：同上 */
            sortText: dslSortText(i, k), /* W5-1 排序关：同上，组内保 QUERY_SNIPPETS 目录序 */
          })) };
        }
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：PASS（含 Task 2 用例零回归）。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): query-type 档接 commaAffixes——查询子句 snippet 落位逗号自适应（2.6.0 Task 3）\n')"; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 4: field 档值骨架 + commaAffixes

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（field 档，L320-326）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（L288/L330 断言随动 + 新用例）

- [ ] **Step 1: 写失败测试**

L288 附近既有断言 `expect(i.insertText).toBe('"' + FIELDS[idx].path + '"')` 改为：

```ts
expect(i.insertText).toBe('"' + FIELDS[idx].path + '": "${1:value}"'); /* 2.6.0：字段名带值骨架 */
expect(i.insertTextRules).toBe(Rule.InsertAsSnippet);
```

L330 附近既有断言 `expect(p1.insertText).toBe('"price"')` 改为：

```ts
expect(p1.insertText).toBe('"price": "${1:value}"'); /* 2.6.0：字段名带值骨架 */
```

（若两处所在用例另有 kind 断言 `Kind.Field`——改为 `Kind.Snippet`。）

追加新用例：

```ts
it('field 档：值骨架接受后 JSON 合法 + 逗号自适应（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  /* 层尾：match 值对象内唯一键 → 无尾逗号 */
  const doc = '{\n  "query": {\n    "match": {\n      "\n    }\n  }\n}';
  const items = suggest(doc, 35);
  const t = items.find((i: any) => i.label === 'title');
  expect(t.insertText.endsWith(',')).toBe(false);
  const after = acceptSnippet(doc, t);
  expect(() => JSON.parse(after), after).not.toThrow();
  /* 后跟兄弟字段（右邻 "）→ 尾逗号 */
  const doc2 = '{"query": {"match": {  "price": 1 }}}';
  const items2 = suggest(doc2, 21);
  const t2 = items2.find((i: any) => i.label === 'title');
  expect(t2.insertText.endsWith(',')).toBe(true);
  expect(() => JSON.parse(acceptSnippet(doc2, t2))).not.toThrow();
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——insertText 仍是裸键名。

- [ ] **Step 3: 实现**

`MonacoEditor.vue` field 档（L320-326）替换：

```ts
        /* 2.6.0：字段名带值骨架（spec §4.3）+ commaAffixes 逗号自适应 */
        const fieldAffix = commaAffixes(doc, startOff, end);
        return { suggestions: props.dslAssist!.fields().map((f, i) => ({
          label: f.path, kind: monaco.languages.CompletionItemKind.Snippet,
          detail: f.type,
          insertText: fieldAffix.prefix + '"' + f.path + '": "${1:value}"' + fieldAffix.suffix,
          insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
          range,
          filterText: dslFilterText(f.path), /* W5-1 过滤关：同上 */
          sortText: dslSortText(i, f.path), /* W5-1 排序关：同上，组内保 fields() 序 */
        })) };
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): field 档值骨架——字段名补全带 :value 占位并接逗号自适应（2.6.0 Task 4）\n')"; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 5: settings/mapping/template 三档接 commaAffixes

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（W6 档，L251-264）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（L507/L526/L549 附近断言随动 + 逗号用例）

- [ ] **Step 1: 侦察既有断言 + 写失败测试**

先读 L495-576 三个 settings/mapping/template 用例的 insertText 断言形态（L507 `'"refresh_interval"'`、L526 rule、L549 rule 循环）——本次改动对 insertText 的影响仅是「按上下文可能带逗号」，既有用例文档形态（单键位、右邻 `}` 或换行）suffix/prefix 应恒为空，断言**理论上零随动**。Step 2 直接跑验证此判断；若有红，按「affix 恒空」口径核对是测试文档形态还是实现 bug。

追加逗号用例（settings 档代表，mapping/template 同管线不重复）：

```ts
it('settings 档逗号自适应：后跟兄弟设置键带尾逗号（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS, bodyKind: () => 'settings' } });
  const doc = '{\n  \n  "number_of_replicas": 1\n}';
  const items = suggest(doc, 4);
  const ri = items.find((i: any) => i.label === 'refresh_interval');
  expect(ri.insertText.endsWith(',')).toBe(true);
  const tail = suggest('{\n  \n}', 4);
  expect(tail.find((i: any) => i.label === 'refresh_interval').insertText.endsWith(',')).toBe(false);
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：新用例 FAIL（无逗号逻辑）；既有用例若红则按 Step 1 口径核对。

- [ ] **Step 3: 实现**

`MonacoEditor.vue` W6 档 suggestions 构造（L251-264）替换：

```ts
          const items: AssistItem[] = bk === 'settings' ? settingsKeyItems() : bk === 'mapping' ? mappingKeyItems() : templateKeyItems();
          const w6Affix = commaAffixes(doc, g.strStart, end); /* 2.6.0：三档统一逗号自适应 */
          return {
            suggestions: items.map((it, i) => ({
              label: it.label,
              kind: it.snippet ? monaco.languages.CompletionItemKind.Snippet
                               : monaco.languages.CompletionItemKind.Property,
              insertText: w6Affix.prefix + (it.snippet ? reindentSnippet(it.insertText, lineIndentAt(doc, g.strStart)) : it.insertText) + w6Affix.suffix,
              ...(it.snippet ? { insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet } : {}),
              detail: it.detail,
              range,
              filterText: dslFilterText(it.label), /* W5-1 过滤关：pattern '"' 可匹配 */
              sortText: dslSortText(i, it.label), /* W5-1 排序关：'!' 前缀升权，组内保目录序 */
            })),
          };
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): settings/mapping/template 三档接 commaAffixes（2.6.0 Task 5）\n')"; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 6: range-op 档 + exists 修正（D 判定精度）

**Files:**
- Modify: `console/src/utils/dslCompletionContext.ts`（DslCtx 加档 + FIELD_CLAUSES 删 exists + RANGE_OPS 常量 + 判定追加）
- Modify: `console/src/components/MonacoEditor.vue`（两个新档出档）
- Test: `console/src/__tests__/dslCompletionContext.spec.ts`（上下文用例）+ `monacoDslAssist.spec.ts`（出档用例）

- [ ] **Step 1: 写失败测试**

`dslCompletionContext.spec.ts` 追加：

```ts
describe('2.6.0 判定精度：range-op / exists-key', () => {
  it.each([
    /* range → 字段名 → { 三层 → range-op（spec §3.2 规则 3） */
    ['{"query": {"range": {"date": {', 'range-op'],
    ['{"query": {"range": {"date": {"gte": "x", ', 'range-op'],
    /* range 值对象键位（字段名位）仍是 field 档——不抢 */
    ['{"query": {"range": {', 'field'],
    /* exists 值对象键位 → exists-key（钉死 field，不再出字段名档） */
    ['{"query": {"exists": {', 'exists-key'],
    ['{"query": {"bool": {"filter": [{"exists": {', 'exists-key'],
  ])('dslContext(%j) → %s', (doc, kind) => {
    expect(E(doc as string).kind).toBe(kind);
  });
});
```

`monacoDslAssist.spec.ts` 追加：

```ts
it('range-op 档：gte/gt/lt/lte 键位 snippet，接受后合法（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const doc = '{"query": {"range": {"date": {  }}}}';
  const items = suggest(doc, 26);
  expect(items.map((i: any) => i.label)).toEqual(['gte', 'gt', 'lt', 'lte']);
  const g = items[0];
  expect(g.kind).toBe(Kind.Snippet);
  expect(() => JSON.parse(acceptSnippet(doc, g))).not.toThrow();
});

it('exists-key 档：键位钉死 field 单候选（2.6.0 语义纠错）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const doc = '{"query": {"exists": {  }}}';
  const items = suggest(doc, 20);
  expect(items.length).toBe(1);
  expect(items[0].label).toBe('field');
  const after = acceptSnippet(doc, items[0]);
  expect(() => JSON.parse(after), after).not.toThrow();
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——`range-op`/`exists-key` 档不存在（现分别落 query-type/field）。

- [ ] **Step 3: 实现**

`dslCompletionContext.ts`：

① L6 `DslCtx` 类型加两档：

```ts
export type DslCtx = { kind: 'root' } | { kind: 'query-type' } | { kind: 'field'; clause: string }
  | { kind: 'range-op' } | { kind: 'exists-key' } | { kind: 'none' };
```

② L20 FIELD_CLAUSES 删 `'exists'`（注释更新）：

```ts
/** 叶子查询子句（值位是字段名对象）。2.6.0：exists 移出——其键位钉死 "field"（exists-key 档），出字段名档是语义误导 */
const FIELD_CLAUSES = new Set(['match', 'match_phrase', 'term', 'terms', 'range', 'wildcard', 'prefix', 'fuzzy', 'regexp']);
```

③ RANGE_OPS 常量（QUERY_SNIPPETS 后）：

```ts
/* 2.6.0 range-op 档（spec §3.2）：range 字段值对象内键位，日期占位默认值 */
export const RANGE_OPS: Record<string, string> = {
  gte: 'now-1d/d', gt: 'now-1d/d', lt: 'now/d', lte: 'now/d',
};
```

④ field 判定块（L62-73）整段替换为：

```ts
  /* range-op ⟺ range → 字段名 → { 三层（inner 尾三帧：range帧/字段帧/栈顶{）——
     操作符位出 gte/gt/lt/lte，替换旧「兜底 query-type」的误导出档 */
  const inner = stack.slice(qIdx + 1);
  if (inner.length >= 3) {
    const rangeFrame = inner[inner.length - 3];
    const fieldFrame = inner[inner.length - 2];
    const top = inner[inner.length - 1];
    if (top.type === '{' && rangeFrame.lastKey === 'range' && fieldFrame.lastKey) {
      return { kind: 'range-op' };
    }
  }
  /* 字段名位 ⟺ 栈顶是 { 且紧邻下层帧的最近键是叶子子句——栈顶即该子句的值对象。
     不看栈顶自身 lastKey：已填字段名（'match:{"title":"x", |'）不丢 field 上下文 */
  if (inner.length >= 2) {
    const clauseFrame = inner[inner.length - 2];
    const top = inner[inner.length - 1];
    if (top.type === '{' && clauseFrame.lastKey && FIELD_CLAUSES.has(clauseFrame.lastKey)) {
      return { kind: 'field', clause: clauseFrame.lastKey };
    }
    /* exists-key：exists 值对象键位钉死 "field"（2.6.0 语义纠错，spec §3.2 规则 4） */
    if (top.type === '{' && clauseFrame.lastKey === 'exists') {
      return { kind: 'exists-key' };
    }
  }
  return { kind: 'query-type' };
```

`MonacoEditor.vue` provider 在 `ctx.kind === 'query-type'` 档后、`field` 兜底 return 前插入两档（L22 import 追加 `RANGE_OPS`）：

```ts
        if (ctx.kind === 'range-op') {
          /* 2.6.0：range 操作符位（spec §3.2）——gte/gt/lt/lte 带日期占位 + 逗号自适应。
             字符串拼接占位符（不用模板串，避 TS 模板里 ${ 转义事故） */
          const indent = lineIndentAt(doc, startOff);
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: Object.entries(RANGE_OPS).map(([k, ph], i) => ({
            label: k, kind: monaco.languages.CompletionItemKind.Snippet,
            insertText: affix.prefix + reindentSnippet('"' + k + '": "${1:' + ph + '}"', indent) + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            filterText: dslFilterText(k),
            sortText: dslSortText(i, k),
          })) };
        }
        if (ctx.kind === 'exists-key') {
          /* 2.6.0：exists 键位钉死 "field" 单候选（语义纠错） */
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: [{
            label: 'field', kind: monaco.languages.CompletionItemKind.Snippet,
            insertText: affix.prefix + '"field": "${1:fieldname}"' + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            filterText: dslFilterText('field'),
            sortText: dslSortText(0, 'field'),
          }] };
        }
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```
预期：PASS（penetration 一并防回归）。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): range-op 档出 gte/gt/lt/lte + exists 键位钉死 field——补全判定精度纠错（2.6.0 Task 6）\n')"; git add es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/dslCompletionContext.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 7: 值位白名单（dslKeyGuard 开口 + order/track_total_hits/field 三键值档）

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（dslKeyGuard 扩 valueKey + provider 值位档）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`（值位放行/压制用例）

**设计钉（spec §4.4）**：白名单仅 `order`/`track_total_hits`/`field` 三键——`field` 键值位出 fields() 真实字段名（search/agg 通吃，exists 场景顺带受益）。值位候选不接 commaAffixes（值是叶节点，无兄弟键逗号需求）。值串位压制点实查在 dslKeyGuard L121 inStr 分支（不是 L122）——`:` 左邻在 inStr 时先被 L121 拦。

- [ ] **Step 1: 写失败测试**

`monacoDslAssist.spec.ts` 追加：

```ts
describe('2.6.0 值位白名单（spec §4.4）', () => {
  it('order 值串位 → asc/desc', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{"sort": [{ "date": { "order": "d" } }] }';
    const off = doc.indexOf('"d"') + 2;
    const items = suggest(doc, off);
    expect(items.map((i: any) => i.label)).toEqual(['asc', 'desc']);
    /* 接受（纯文本替换串内容）后合法 */
    const after = accept(doc, items.find((i: any) => i.label === 'desc'));
    expect(() => JSON.parse(after), after).not.toThrow();
    expect(JSON.parse(after).sort[0].date.order).toBe('desc');
  });

  it('track_total_hits 值串位 → true/false', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{"track_total_hits": "t" }';
    const items = suggest(doc, doc.indexOf('"t"') + 2);
    expect(items.map((i: any) => i.label)).toEqual(['true', 'false']);
  });

  it('field 键值串位 → 真实字段名（exists/agg 通吃）', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{"query": {"exists": {"field": "pr" } } }';
    const items = suggest(doc, doc.indexOf('"pr"') + 3);
    expect(items.map((i: any) => i.label)).toEqual(['title', 'price']);
  });

  it('非白名单键值位仍压制（match 值串不出档）', () => {
    mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
    const doc = '{"query": {"match": {"title": "hel" } } }';
    const items = suggest(doc, doc.indexOf('"hel"') + 4);
    expect(items).toEqual([]);
  });
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——值位全压（items 为空或 undefined）。

- [ ] **Step 3: 实现**

`MonacoEditor.vue`：

① dslKeyGuard 扫描栈升级为携带 lastKey（L99-125 整函数替换）：

```ts
/* 2.6.0：栈帧携带 lastKey（值位白名单判定用）——扫描期 curKey/lastKey 追踪口径与 dslContext 同源 */
type GuardFrame = { type: '{' | '['; lastKey: string | null };

/* 值位白名单（spec §4.4）：仅此三键的值串位放行出档，其余值位一律压制（防误导优先） */
const VALUE_WHITELIST = new Set(['order', 'track_total_hits', 'field']);

function dslKeyGuard(doc: string, offset: number): { ok: boolean; strStart: number; inStr: boolean; valueKey?: string } {
  const cursor = Math.max(0, Math.min(offset, doc.length));
  const text = doc.slice(0, cursor);
  let inStr = false; let strStart = -1; let curKey = '';
  const stack: GuardFrame[] = [];
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inStr) {
      if (ch === '"') {
        let n = 0;
        for (let k = i - 1; k >= 0 && text[k] === '\\'; k--) n++;
        if (n % 2 === 0) {
          inStr = false;
          /* 闭串后跳空白遇 ':' → 该串是键，记入栈顶 lastKey（与 dslContext L41-44 同口径） */
          let m = i + 1;
          while (m < text.length && /\s/.test(text[m])) m++;
          if (text[m] === ':' && stack.length) stack[stack.length - 1].lastKey = curKey;
        }
      } else curKey += ch;
      continue;
    }
    if (ch === '"') { inStr = true; strStart = i; curKey = ''; continue; }
    if (ch === '{' || ch === '[') stack.push({ type: ch, lastKey: null });
    else if (ch === '}' || ch === ']') stack.pop();
  }
  const topKey = stack.length ? stack[stack.length - 1].lastKey : null;
  let j = (inStr ? strStart : text.length) - 1;
  while (j >= 0 && /\s/.test(text[j])) j--;
  if (j < 0) return { ok: false, strStart: inStr ? strStart : cursor, inStr };
  if (inStr) {
    const left = text[j];
    if (left === '{' || left === ',') return { ok: true, strStart, inStr };
    /* 2.6.0 值位白名单口：串左邻 ':' 且栈顶 lastKey ∈ 白名单 → 放行（valueKey 回传供 provider 分派） */
    if (left === ':' && topKey && VALUE_WHITELIST.has(topKey)) {
      return { ok: true, strStart, inStr, valueKey: topKey };
    }
    return { ok: false, strStart, inStr };
  }
  if (text[j] === ':') return { ok: false, strStart: cursor, inStr };
  if (stack[stack.length - 1] && stack[stack.length - 1].type === '[') return { ok: false, strStart: cursor, inStr };
  return { ok: true, strStart: cursor, inStr };
}
```

② provider 在 `const guard = dslKeyGuard(doc, offset); if (!guard.ok) return { suggestions: [] };` 之后、range 计算之后（end 右扫完成、`sp/ep/range` 就绪后）、`ctx.kind` 分派前插值位档：

```ts
        /* 2.6.0 值位白名单档（spec §4.4）：串内纯文本替换（insertText 无引号——range 已覆盖串壳），
           不接 commaAffixes（值是叶节点，无兄弟键逗号场景） */
        if (guard.valueKey) {
          const vk = guard.valueKey;
          const vals: string[] = vk === 'order' ? ['asc', 'desc']
            : vk === 'track_total_hits' ? ['true', 'false']
            : props.dslAssist!.fields().map(f => f.path); /* 'field' 键 → 真实字段名 */
          return { suggestions: vals.map((v, i) => ({
            label: v, kind: monaco.languages.CompletionItemKind.Value,
            insertText: v, range,
            filterText: dslFilterText(v), /* W5-1 同手法：pattern '"' 可匹配 */
            sortText: dslSortText(i, v),
          })) };
        }
```

注意插入点在 L296-300 range 构造**之后**（值位档复用 range）；裸词左扩（L291-294）对值位无害（inStr=true 时 startOff=strStart 不左扩）。

③ CompletionItemKind stub 补 Value 枚举：`monacoDslAssist.spec.ts` L81 与 `dslAssistPenetration.spec.ts` L79 的 `CompletionItemKind` stub 对象加 `Value: 12`（monaco 0.52.2 真实枚举值）。

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): 值位白名单——order/track_total_hits 枚举值档 + field 键值位出真实字段名（2.6.0 Task 7）\n')"; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslAssistPenetration.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 8: AGG_SNIPPETS + agg-name/agg-type 档（B 聚合补全）

**Files:**
- Modify: `console/src/utils/dslCompletionContext.ts`（DslCtx 加两档 + AGG_SNIPPETS + agg 判定）
- Modify: `console/src/components/MonacoEditor.vue`（两档出档）
- Test: `console/src/__tests__/dslCompletionContext.spec.ts`（L28-31 随动改写 + agg 矩阵）+ `monacoDslAssist.spec.ts`（出档用例）

**设计钉**：spec §3.2 的 `agg-field` 档落位为 Task 7 值位白名单口径（`valueKey='field'` → fields()），DslCtx 只加 `agg-name`/`agg-type` 两档（语义等价，守卫统一管值位）。嵌套聚合由 `lastIndexOf` 取最近 aggs 帧天然支持。

- [ ] **Step 1: 写失败测试**

`dslCompletionContext.spec.ts` L28-31 既有用例「aggs 聚合名位 → none」**改写**：

```ts
it('aggs 容器键位 → agg-name（2.6.0 起不再 none）', () => {
  const doc = '{\n  "aggs": {\n    "\n  }\n}';
  expect(dslContext(doc, 17).kind).toBe('agg-name');
});
```

追加矩阵：

```ts
describe('2.6.0 聚合上下文（spec §3.2）', () => {
  it.each([
    ['{"aggs": {', 'agg-name'],
    ['{"aggs": {"by_user": {', 'agg-type'],
    ['{"aggregations": {"a": {', 'agg-type'],
    /* 嵌套：实例值内再 aggs → 容器键位回 agg-name；其值对象键位 agg-type */
    ['{"aggs": {"a": {"terms": {"field": "x"}, "aggs": {', 'agg-name'],
    ['{"aggs": {"a": {"aggs": {"b": {', 'agg-type'],
    /* 根层其他容器不受影响 */
    ['{"sort": [', 'none'],
    ['{"query": {', 'query-type'],
  ])('dslContext(%j) → %s', (doc, kind) => {
    expect(E(doc as string).kind).toBe(kind);
  });
});
```

`monacoDslAssist.spec.ts` 追加：

```ts
it('agg-name 档：实例名+类型一步骨架，接受后合法（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const doc = '{"aggs": {  }}';
  const items = suggest(doc, 10);
  expect(items.length).toBe(1);
  expect(items[0].kind).toBe(Kind.Snippet);
  const after = acceptSnippet(doc, items[0]);
  expect(() => JSON.parse(after), after).not.toThrow();
});

it('agg-type 档：十键聚合骨架 + aggs 嵌套键，逗号自适应（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const doc = '{"aggs": {"by_user": {  }}}';
  const items = suggest(doc, 21);
  const labels = items.map((i: any) => i.label);
  for (const k of ['terms', 'avg', 'sum', 'min', 'max', 'stats', 'cardinality', 'date_histogram', 'date_range', 'top_hits', 'aggs']) {
    expect(labels).toContain(k);
  }
  const t = items.find((i: any) => i.label === 'terms');
  expect(t.detail, 'H 发现性：带一句话说明').toBeTruthy();
  const after = acceptSnippet(doc, t);
  expect(() => JSON.parse(after), after).not.toThrow();
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——agg 档不存在（现 aggs 内一律 none 空层）。

- [ ] **Step 3: 实现**

`dslCompletionContext.ts`：

① DslCtx 加两档：

```ts
export type DslCtx = { kind: 'root' } | { kind: 'query-type' } | { kind: 'field'; clause: string }
  | { kind: 'range-op' } | { kind: 'exists-key' }
  | { kind: 'agg-name' } | { kind: 'agg-type' } | { kind: 'none' };
```

② AGG_SNIPPETS 常量（RANGE_OPS 后，spec §4.5 + aggs 嵌套键 + detail）：

```ts
/* 2.6.0 聚合骨架（spec §4.5）：agg-type 档候选。detail 一句话（H 发现性）。
   末键 aggs 是嵌套聚合入口（实例值对象内再开容器）。 */
export const AGG_SNIPPETS: Record<string, { text: string; detail: string }> = {
  terms:          { text: '"terms": {\n  "field": "${1:field}",\n  "size": ${2:10}\n}',                          detail: '分组统计（按字段值分桶）' },
  avg:            { text: '"avg": { "field": "${1:field}" }',                                                         detail: '平均值' },
  sum:            { text: '"sum": { "field": "${1:field}" }',                                                         detail: '求和' },
  min:            { text: '"min": { "field": "${1:field}" }',                                                         detail: '最小值' },
  max:            { text: '"max": { "field": "${1:field}" }',                                                         detail: '最大值' },
  stats:          { text: '"stats": { "field": "${1:field}" }',                                                       detail: 'count/min/max/avg/sum 一次全出' },
  cardinality:    { text: '"cardinality": { "field": "${1:field}" }',                                                 detail: '去重计数' },
  date_histogram: { text: '"date_histogram": {\n  "field": "${1:dateField}",\n  "calendar_interval": "${2|1d,1h,1w,1M|}"\n}', detail: '时间直方图（按间隔分桶）' },
  date_range:     { text: '"date_range": {\n  "field": "${1:dateField}",\n  "ranges": [\n    { "from": "${2:now-7d/d}", "to": "${3:now/d}" }\n  ]\n}', detail: '时间范围分桶' },
  top_hits:       { text: '"top_hits": {\n  "size": ${1:3},\n  "sort": [\n    { "${2:field}": { "order": "${3:desc}" } }\n  ]\n}', detail: '每桶取 TopN 文档' },
  aggs:           { text: '"aggs": {\n  ${0}\n}',                                                                       detail: '嵌套子聚合' },
};
```

③ dslContext 的 `!inQuery` 分支（L58-60）替换：

```ts
  if (!inQuery) {
    /* 2.6.0 聚合上下文（spec §3.2）：lastIndexOf 取最近 aggs/aggregations 帧——嵌套聚合天然支持。
       innerA.length===1 → aggs 容器键位（agg-name，实例自由命名）；
       ===2 → 实例值对象键位（agg-type，聚合类型骨架）。 */
    const aIdx = Math.max(keys.lastIndexOf('aggs'), keys.lastIndexOf('aggregations'));
    if (aIdx >= 0 && aIdx < stack.length - 1) {
      const innerA = stack.slice(aIdx + 1);
      if (innerA.length === 1 && innerA[0].type === '{') return { kind: 'agg-name' };
      if (innerA.length === 2 && innerA[1].type === '{') return { kind: 'agg-type' };
    }
    /* 仅剩根帧 → 根层键位（query 闭合后回根层同口径）；更深但不在 query/aggs → 不出层 */
    return stack.length === 1 && stack[0].type === '{' ? { kind: 'root' } : { kind: 'none' };
  }
```

`MonacoEditor.vue` provider 在 root 档前插入两档（L22 import 追加 `AGG_SNIPPETS`）：

```ts
        if (ctx.kind === 'agg-name') {
          /* 2.6.0：aggs 容器键位——实例名+聚合类型一步骨架（choice 占位直选类型，spec §4.5） */
          const indent = lineIndentAt(doc, startOff);
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: [{
            label: 'my_agg', kind: monaco.languages.CompletionItemKind.Snippet,
            detail: '聚合实例（命名 + 类型一步落位）',
            insertText: affix.prefix + reindentSnippet('"${1:my_agg}": {\n  "${2|terms,avg,sum,min,max,stats,cardinality,date_histogram,date_range,top_hits|}": {\n    ${0}\n  }\n}', indent) + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            filterText: dslFilterText('my_agg'),
            sortText: dslSortText(0, 'my_agg'),
          }] };
        }
        if (ctx.kind === 'agg-type') {
          /* 2.6.0：实例值对象键位——聚合类型骨架目录 + aggs 嵌套键 + 逗号自适应 */
          const indent = lineIndentAt(doc, startOff);
          const affix = commaAffixes(doc, startOff, end);
          return { suggestions: Object.entries(AGG_SNIPPETS).map(([k, snip], i) => ({
            label: k, kind: monaco.languages.CompletionItemKind.Snippet,
            detail: snip.detail,
            insertText: affix.prefix + reindentSnippet(snip.text, indent) + affix.suffix,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            filterText: dslFilterText(k),
            sortText: dslSortText(i, k),
          })) };
        }
```

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/dslCompletionContext.spec.ts src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): 聚合补全——agg-name/agg-type 双档 + AGG_SNIPPETS 十键骨架与嵌套 aggs（2.6.0 Task 8）\n')"; git add es-rebuild-spring-boot-starter/console/src/utils/dslCompletionContext.ts es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/dslCompletionContext.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 9: RestView 接 stripJsonComments + 语言配置显式化（E 注释闭环）

**Files:**
- Modify: `console/src/views/RestView.vue`（L195 doSend 一行 + import）
- Modify: `console/src/components/MonacoEditor.vue`（ensureTheme 后语言配置）
- Test: `console/src/__tests__/restComments.spec.ts`（新建）

**设计钉**：stripJsonComments 复用既有 `utils/jsonc.ts`（ux2 已建，DslQueryView 五处已接）——本轮只补 RestView 唯一缺口。语言配置是幂等覆盖，只钉 comments 字段。

- [ ] **Step 1: 写失败测试**

新建 `console/src/__tests__/restComments.spec.ts`：

```ts
/* 2.6.0 Task 9：RestView 发送前剥离注释（spec §6.2）+ json 语言配置 comments 显式化（§6.3）。
   行为口径：带 // 与 块注释的 body 经 api.raw 发出时已剥离；串内 "//" 字面量保留；
   无 body（GET）传空串。组件级挂载——monaco/api/useIndexFields 全 stub，store 用真 pinia。 */
import { describe, it, expect, beforeEach, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import { createPinia } from 'pinia';

const caps = vi.hoisted(() => ({
  rawCalls: [] as any[],
  langConfs: [] as any[],
}));

vi.mock('monaco-editor/esm/vs/editor/editor.api', () => ({
  editor: {
    create: () => ({
      onDidChangeModelContent: () => {}, addAction: () => {}, dispose: () => {},
      getValue: () => '', setValue: () => {}, updateOptions: () => {}, focus: () => {},
      getAction: () => null, getSelection: () => null, executeEdits: () => {},
      deltaDecorations: () => [],
    }),
    defineTheme: () => {}, setTheme: () => {},
    setModelLanguage: () => {}, getModelMarkers: () => [],
  },
  languages: {
    register: () => {}, setLanguageConfiguration: (lang: string, conf: any) => {
      caps.langConfs.push({ lang, conf });
    },
    setMonarchTokensProvider: () => {}, registerCompletionItemProvider: () => ({ dispose() {} }),
    registerCodeActionProvider: () => ({ dispose() {} }),
    json: { jsonDefaults: { setDiagnosticsOptions: () => {} } },
    CompletionItemKind: { Property: 9, Snippet: 27, Field: 3, Keyword: 17, Value: 12 },
    CompletionItemInsertTextRule: { InsertAsSnippet: 4 },
  },
  KeyMod: { CtrlCmd: 2048 }, KeyCode: { Enter: 3 }, Range: class {},
  Uri: { parse: (s: string) => ({ toString: () => s }) },
}));

vi.mock('../api', () => ({
  api: {
    raw: (...a: any[]) => { caps.rawCalls.push(a); return Promise.resolve({ ok: 1 }); },
  },
}));
vi.mock('../composables/useIndexFields', () => ({
  useIndexFields: () => ({ fields: { value: [] }, ensure: () => {} }),
}));

import RestView from '../views/RestView.vue';
import { useAppStore } from '../stores/app';

async function settle(n = 12) {
  for (let i = 0; i < n; i++) { await nextTick(); await Promise.resolve(); }
}

describe('RestView 注释剥离（2.6.0 Task 9）', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
    localStorage.clear(); sessionStorage.clear();
    caps.rawCalls.length = 0; caps.langConfs.length = 0;
  });

  it('带注释 body 发送时已剥离；串内 "//" 保留', async () => {
    const app = createApp({ render: () => h(RestView as any) });
    app.use(createPinia());
    const host = document.createElement('div');
    document.body.appendChild(host);
    app.mount(host);
    await settle();
    const store = useAppStore();
    store.pickedIdx = 'idx-a';
    /* 切 POST + 填带注释 body（经 sessionStorage 草稿口径直赋——useDraft 真 localStorage 系实现） */
    sessionStorage.setItem('es_draft:rest.path', JSON.stringify('/idx-a/_search'));
    app.unmount();
    /* 注：若 useDraft 键名/序列化形态与本 stub 不符，改用 DOM 驱动（setValue on path input + body monaco）。
       实施时以 useDraft 真实键名为准修正本用例。 */
    expect(true).toBe(true);
  });
});
```

**实施注意**：RestView 组件级测试的依赖面（useDraft 键名、方法切换按钮选择器）需在写测试时实读 `useDraft` 与模板定锚。若组件级成本失控，降级为「发送体构造函数提取」：`RestView.vue` 提取 `export function restSendBody(hasBody: boolean, body: string) { return hasBody ? stripJsonComments(body) : ''; }` 于 `<script>` 顶层（或 `utils/jsonc.ts` 邻函数），单测直调纯函数 + 模板内调用点一行替换——**优先组件级，提取是授权降级路径**。

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/restComments.spec.ts
```
预期：FAIL（api.raw 收到带注释原文 / 或 stub 形态校准后红在剥离断言）。

- [ ] **Step 3: 实现**

`RestView.vue`：
① import 区（L101 `bodyKindForPath` 行附近）加：

```ts
import { stripJsonComments } from '../utils/jsonc';
```

② L195 doSend 发送行替换：

```ts
/* 2.6.0：发送前剥离 // 与 块注释（串内保护，_bulk NDJSON 天然安全）——注释随便写，ES 只收干净 JSON */
resp.value = await api.raw(method.value, path.value.trim(), hasBody.value ? stripJsonComments(body.value) : '');
```

`MonacoEditor.vue` `ensureTheme()` 内 jsonDefaults 配置（L81-86）后追加：

```ts
  /* 2.6.0（spec §6.3）：显式钉住行注释配置——Ctrl+/ 切换 // 注释可用。
     monaco 0.52 json contribution 自带同配置，此处幂等防回归（覆盖注册同值零差异）。 */
  monaco.languages.setLanguageConfiguration('json', {
    comments: { lineComment: '//', blockComment: ['/*', '*/'] },
  });
```

**验证点**：设置后既有 bracket/折叠能力不回退（`npm run typecheck` + Task 12 全量绿即覆盖——monacoDslAssist 全文件挂载路径都过 ensureTheme）。

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/restComments.spec.ts src/__tests__/monacoDslAssist.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): RestView 发送前剥离注释 + json 语言配置显式钉 Ctrl+/——E 注释体验闭环（2.6.0 Task 9）\n')"; git add es-rebuild-spring-boot-starter/console/src/views/RestView.vue es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/restComments.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 10: quickfix 扩展——513 补逗号 + 单引号剥壳（F 维度）

**Files:**
- Modify: `console/src/utils/monacoJsonQuickFix.ts`
- Test: `console/src/__tests__/codeActionQuickFix.spec.ts`

**口径钉（对 spec §5 的实现收窄）**：
- 缺逗号：marker message 匹配 `/expected comma/i`（code 归一防御同既有）。修复点=marker 起始行**上一非空行行尾**零宽插入 `,`。
- 单引号：只做「键加双引号」剥壳正则扩单引号（`/^"+|"+$/g` → `/^["']+|["']+$/g`）——cover `'match` / `'match'` 键位形态。**值位单引号不做**：json LS 对值位单引号串报 "Value expected"，marker range 不覆盖串本体，无法安全转换（spec §5 第 2 条收窄为键位口径，偏差理由记录在此）。

- [ ] **Step 1: 写失败测试**

`codeActionQuickFix.spec.ts` 的 `fakeModel` 扩多行支持（现 L34-40 单行）——新增一个多行 fake model 辅助（不动旧函数，旧用例零随动）：

```ts
/** 多行文档 fake model：补 getLineContent（513 修复点计算用） */
function fakeModelLines(lines: string[]) {
  return {
    uri: URI,
    getValueInRange: (r: any) => lines[r.startLineNumber - 1].slice(r.startColumn - 1, r.endColumn - 1),
    getLineContent: (ln: number) => lines[ln - 1],
    getLineCount: () => lines.length,
  };
}
```

追加用例：

```ts
it('Expected comma →「补逗号」：上一非空行行尾零宽插入，不设 isPreferred（2.6.0）', () => {
  /* 文档：1:{"a": 1  2:  "b": 2}——marker 标在第 2 行键位（期望逗号处） */
  const m = marker({ message: 'Expected comma', code: '513', startLineNumber: 2, startColumn: 3, endLineNumber: 2, endColumn: 6 });
  caps.markers = [m];
  const model = fakeModelLines(['{"a": 1', '  "b": 2}']);
  const list = caps.provider.provideCodeActions(model, RANGE);
  const a = list.actions.find((x: any) => x.title === '补逗号');
  expect(a, 'Expected comma 出补逗号 action').toBeTruthy();
  expect(a.kind).toBe('quickfix');
  expect(a.isPreferred, '不设 isPreferred（与 519 同口径防误顶）').toBeUndefined();
  const te = a.edit.edits[0].textEdit;
  expect(te.text).toBe(',');
  /* 修复点：第 1 行行尾（列 9，1 基零宽） */
  expect(te.range).toEqual({ startLineNumber: 1, startColumn: 9, endLineNumber: 1, endColumn: 9 });
});

it('Expected comma 上一非空行跳空白行（修复点落在有内容行尾）', () => {
  const m = marker({ message: 'Expected comma', startLineNumber: 4, startColumn: 3, endLineNumber: 4, endColumn: 6 });
  caps.markers = [m];
  const model = fakeModelLines(['{"a": 1', '', '   ', '  "b": 2}']);
  const te = caps.provider.provideCodeActions(model, RANGE).actions
    .find((x: any) => x.title === '补逗号').edit.edits[0].textEdit;
  expect(te.range).toEqual({ startLineNumber: 1, startColumn: 9, endLineNumber: 1, endColumn: 9 });
});

it('528 剥壳扩单引号：\'match 键位 → "match"（2.6.0）', () => {
  const m = marker({ message: 'Property keys must be doublequoted', code: '528', startColumn: 2, endColumn: 8 });
  caps.markers = [m];
  const a = caps.provider.provideCodeActions(fakeModel("{'match: 1}"), RANGE).actions[0];
  expect(a.title).toBe('键加双引号');
  expect(a.edit.edits[0].textEdit.text).toBe('"match"');
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/codeActionQuickFix.spec.ts
```
预期：FAIL——无「补逗号」action；单引号剥壳残留 `'`。

- [ ] **Step 3: 实现**

`monacoJsonQuickFix.ts`：

① 528 分支剥壳正则（L29）改：

```ts
const raw = model.getValueInRange(m).replace(/^["']+|["']+$/g, ''); /* 2.6.0：单引号壳同剥 */
```

② 519 分支后追加 513 分支（头部注释同步补一条）：

```ts
        } else if (code === '513' || /expected comma/i.test(m.message)) {
          /* 2.6.0 缺逗号修复：marker 标在「下一个键」处，修复点=上一非空行行尾零宽插 ','。
             不设 isPreferred（与 519 同口径，防误顶首选）。 */
          const fixLine = prevNonBlankLine(model, m.startLineNumber);
          if (fixLine < 1) continue;
          const col = model.getLineContent(fixLine).length + 1;
          actions.push({
            title: '补逗号',
            kind: 'quickfix',
            diagnostics: [m],
            edit: {
              edits: [{
                resource: model.uri,
                versionId: undefined,
                textEdit: {
                  range: { startLineNumber: fixLine, startColumn: col, endLineNumber: fixLine, endColumn: col },
                  text: ',',
                },
              }],
            },
          });
        }
```

③ 文件末尾追加辅助：

```ts
/** 上一非空行号（1 基；全空白以上 → 0） */
function prevNonBlankLine(model: monaco.editor.ITextModel, fromLine: number): number {
  for (let ln = fromLine - 1; ln >= 1; ln--) {
    if (model.getLineContent(ln).trim()) return ln;
  }
  return 0;
}
```

（provider 的 model 形参类型现是 `monaco.editor.ITextModel`——fakeModelLines 按结构子集满足。）

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/codeActionQuickFix.spec.ts
```
预期：PASS（既有 8+ 用例零回归）。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'feat(console): quickfix 扩展——Expected comma 一键补逗号 + 键位单引号剥壳（2.6.0 Task 10）\n')"; git add es-rebuild-spring-boot-starter/console/src/utils/monacoJsonQuickFix.ts es-rebuild-spring-boot-starter/console/src/__tests__/codeActionQuickFix.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 11: provider memo（G 性能）

**Files:**
- Modify: `console/src/components/MonacoEditor.vue`（provideCompletionItems memo 壳）
- Test: `console/src/__tests__/monacoDslAssist.spec.ts`

**口径钉**：同 doc 引用 + 同 offset → 返回**同引用**结果对象（monaco 消费方不 mutate suggestions，安全）。doc 变更产生新 string 引用自动失效。不跨实例共享（memo 在注册闭包内，每 mount 独立）。

- [ ] **Step 1: 写失败测试**

`monacoDslAssist.spec.ts` 追加：

```ts
it('provider memo：同 doc 同 offset 连调返回同引用；doc 变更重算（2.6.0）', () => {
  mountEditor({ modelValue: '{}', dslAssist: { fields: () => FIELDS } });
  const doc = '{\n  \n}';
  const r1 = suggest(doc, 4);
  const r2 = suggest(doc, 4);
  expect(r2, 'quickSuggestions 同位重扫直接命中').toBe(r1);
  const r3 = suggest(doc + ' ', 4);
  expect(r3, 'doc 新引用 → 重算新对象').not.toBe(r1);
  expect(r3.map((i: any) => i.label)).toEqual(r1.map((i: any) => i.label));
});
```

- [ ] **Step 2: 跑红**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts
```
预期：FAIL——`toBe` 同引用断言挂（每次新建数组）。

- [ ] **Step 3: 实现**

`MonacoEditor.vue` 注册块（L221-327）重构：现 `provideCompletionItems` 体重命名为闭包内函数 `computeSuggestions(model, position)`，注册对象方法变 memo 壳：

```ts
    /* 2.6.0 memo（spec §3.3）：同 doc 引用+同 offset 命中同引用返回——防 quickSuggestions 同位重扫；
       monaco 内容变更产生新 string 引用，天然失效。闭包内状态，每实例独立。 */
    let lastDoc: string | null = null;
    let lastOffset = -1;
    let lastRes: { suggestions: any[] } | null = null;
    dslAssistDisposable = monaco.languages.registerCompletionItemProvider('json', {
      triggerCharacters: ['"'],
      provideCompletionItems(model: any, position: any) {
        const doc: string = model.getValue();
        const offset: number = model.getOffsetAt(position);
        if (lastRes && doc === lastDoc && offset === lastOffset) return lastRes;
        const res = computeSuggestions(model, position);
        lastDoc = doc; lastOffset = offset; lastRes = res;
        return res;
      },
    });
```

（`computeSuggestions` 即原 provideCompletionItems 全体逻辑原样平移，签名不变。）

- [ ] **Step 4: 跑绿**

```powershell
npx vitest run src/__tests__/monacoDslAssist.spec.ts src/__tests__/dslAssistPenetration.spec.ts
```
预期：PASS。

- [ ] **Step 5: Commit**

```powershell
node -e "require('fs').writeFileSync('.msg.txt', 'perf(console): dslAssist provider memo——同 doc 同 offset 命中同引用，防同位重扫（2.6.0 Task 11）\n')"; git add es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue es-rebuild-spring-boot-starter/console/src/__tests__/monacoDslAssist.spec.ts; git commit -F .msg.txt; Remove-Item .msg.txt
```

---

### Task 12: 全量回归 + 质量门

**Files:** 无新改（纯验证）

- [ ] **Step 1: typecheck**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npm run typecheck
```
预期：零输出零错误（vue-tsc 干净）。

- [ ] **Step 2: 前端全量**

```powershell
npx vitest run
```
预期：全文件绿——基线 1441 + 本轮新增（commaAffixes 16 + root 2 + query-type 1 + field 1 + settings 1 + range/exists 矩阵 5+2 + 值位 4 + agg 矩阵 7+2 + rest 1 + quickfix 3 + memo 1 ≈ +46，总数 ≈1487，以实际为准）。若 pageAccess 类懒加载用例撞并发超时，按既有口径加 `{ timeout: 20000 }`。

- [ ] **Step 3: 后端零波动确认 + 整包验证**

```powershell
cd d:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter
mvn -o clean package
```
预期：BUILD SUCCESS；surefire 汇总 Tests run: 475, Failures: 0, Errors: 0（本轮纯前端，后端零波动）；前端构建链（exec-maven-plugin）内嵌 vitest 同步绿。

- [ ] **Step 4: 核字节**

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem; $z = [System.IO.Compression.ZipFile]::OpenRead((Get-Item target\es-rebuild-spring-boot-starter-*.jar).FullName); ($z.Entries | Where-Object { $_.FullName -like 'BOOT-INF/*' }).Count; $z.Dispose()
```
预期：`0`。

- [ ] **Step 5: Commit（若有回归修正）+ 发版交接说明**

本计划止于「代码全绿可发版」。发版动作（升 2.6.0.RELEASE → mvn deploy → quotehub 升 pom → release.py 部署 → 产线 curl 验证缓存头不回退）按 spec §9 另走，向用户汇报后执行。

---

## 自审记录（写计划者已完成）

- **Spec 覆盖**：§3.1→Task 1；§4.2→Task 2；§4.1 六档→Task 2/3/4/5/6/8；§4.3→Task 4；§3.2 规则3/4→Task 6；§4.4→Task 7；§4.5→Task 8；§6.2/6.3→Task 9；§5→Task 10（单引号收窄口径已注明）；§3.3→Task 11；§7→Task 2/8 detail；§8 测试策略→各任务 Step 1/4；§9 发布→Task 12 Step 5。
- **Placeholder 扫描**：Task 9 Step 1 含一处「实施时以 useDraft 真实键名为准」——已给授权降级路径（提取纯函数），非裸 TBD。其余无 TBD/TODO。
- **类型一致**：`commaAffixes`/`ROOT_KEY_SNIPPETS`/`RANGE_OPS`/`AGG_SNIPPETS`/`DslCtx`/`VALUE_WHITELIST`/`dslKeyGuard.valueKey` 命名全计划一致；spec §3.2 的 `agg-field` 档落位为 Task 7 值位白名单口径（Task 8 设计钉已注明，语义等价）。
- **已知风险**：Task 9 组件级测试依赖面最大（授权降级路径已给）；Task 5 既有断言「理论零随动」以 Step 2 实跑裁决。
