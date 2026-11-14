# ES Console 智能编辑体验层设计（目标 2.6.0.RELEASE）

> 2026-08-13 定稿。范围：用户全选 8 维度（A 逗号/骨架、B 聚合、C 值位、D 判定精度、E 注释、F quickfix、G 性能、H 发现性）。
> 前置实证：补全链代码全读（dslCompletionContext.ts / MonacoEditor.vue provider / monacoJsonQuickFix.ts / RestView.vue）。

## 1. 背景与现状实证

当前 DSL 补全已具备：三档上下文（root/query-type/field）+ settings/mapping/template 档 + snippet 缩进自适应（reindentSnippet）+ 值位压制守卫（dslKeyGuard）+ 诊断层 `allowComments: true` 已放行注释。

实测缺口（代码行级证据）：

| # | 缺口 | 证据 |
|---|---|---|
| A | 接受补全后逗号全手敲；root 键/字段名只插裸键名 | MonacoEditor.vue L302-325：`insertText: '"' + k + '"'` / `'"' + f.path + '"'`；QUERY_SNIPPETS 尾部均无逗号逻辑 |
| B | aggs 内零补全（`none` 空层）；无聚合骨架 | dslCompletionContext.ts L58-60：非 query 上下文即 `none`；QUERY_SNIPPETS 无聚合键 |
| C | 值位一律空层 | MonacoEditor.vue L218-219 注释「值位一律空层」；dslKeyGuard `:` 分支压制 |
| D | range 操作符位出 match snippet（误导）；exists 键位出字段名档（语义错） | dslCompletionContext.ts L64 注释自承「range 操作符位兜底 query-type」；FIELD_CLAUSES 含 exists |
| E | 注释诊断已放行，但发送原样透传被 ES 400 | RestView.vue L195：`api.raw(..., body.value)` 无剥离；MonacoEditor.vue L81-86 诊断已 `allowComments` |
| F | quickfix 仅 519 删尾逗号 + 键加双引号 | monacoJsonQuickFix.ts 全文 |
| G | dslContext 每次击键从文首 O(n) 扫到光标 | dslCompletionContext.ts L32-36 |
| H | 补全项无 detail 示例；用户不知敲 `"` 出补全 | ROOT_KEYS/fields 档无 detail 字段 |

## 2. 架构：四层归口

```
解析层  dslCompletionContext.ts   commaAffixes(新) + dslContext 扩 agg/range 上下文 + memo
补全层  MonacoEditor.vue provider  六档统一 commaAffixes + root/field 骨架化 + AGG_SNIPPETS + 值位白名单
修复层  monacoJsonQuickFix.ts      缺逗号 513 + 单引号→双引号
管线层  RestView/DslQueryView      stripJsonComments 发送前剥离 + 显式语言配置钉 Ctrl+/
```

## 3. 解析层设计

### 3.1 commaAffixes（A 维度核心）

```ts
/** 逗号自适应：返回 insertText 前缀/后缀。
 *  prefix：range 起点左扫跳空白——遇 '{' / '[' / ',' / 文首 → ''；其余（'}' / ']' / 闭合串 / 字面量）→ ','
 *  suffix：range 终点右扫跳空白——遇 '"'（后跟兄弟键）→ ','；遇 '}' / ']' / EOF → ''（绝不制造 trailing comma） */
export function commaAffixes(doc: string, start: number, end: number): { prefix: string; suffix: string }
```

判定表（测试矩阵按此展开）：

| 左邻（跳空白） | prefix | 右邻（跳空白） | suffix |
|---|---|---|---|
| 文首 | `''` | `"` | `','` |
| `{` | `''` | `}` / `]` | `''` |
| `[` | `''` | EOF | `''` |
| `,` | `''` | 其他（残缺态） | `''` |
| `}` / `]` / 闭合串 / 字面量 | `','` | | |

原则：**宁缺毋滥**——suffix 只在确证后跟兄弟键时补；残缺态不猜。

### 3.2 dslContext 扩展（B/D 维度）

`DslCtx` 新增两档：

```ts
| { kind: 'agg-type' }              // aggs/aggregations 容器内键位
| { kind: 'agg-field' }             // terms 等聚合子句内 field 值位（出真实字段名）
| { kind: 'range-op' }              // range 字段值对象内键位（gte/gt/lt/lte）
```

判定规则（在现有 query 判定之后追加）：

1. `agg-type`：栈帧 keys 中最后出现的 `aggs`/`aggregations` 下标 aIdx，存在且 aIdx < stack.length - 1（在聚合容器内），且不是更深的 field 场景。
2. `agg-field`：栈顶 `{` 帧的 lastKey ∈ AGG_FIELD_CLAUSES（terms/avg/sum/min/max/cardinality/percentiles/top_hits 的 field 参数位）且光标在值串位——出 fields()。注意这是**值串位**，与 dslKeyGuard 值位压制冲突，需在守卫开白名单口（见 4.4）。
3. `range-op`：栈顶 `{`，紧邻下层帧 lastKey 是字段名，再下层是 `range`——即 `range → field → { |` 三层结构。出 `["gte","gt","lt","lte"]` 键位档（insertText `"gte": "${1:now-1d/d}"` 骨架）。
4. `exists` 修正：FIELD_CLAUSES 移除 exists；exists 子句值对象键位钉死单档 `"field"`（出唯一候选，insertText `"field": "${1:field}"`）。

嵌套聚合天然支持：`aggs` 内再 `aggs` 时 lastIndexOf 取最近帧。

### 3.3 memo（G 维度）

provider 闭包内 `let lastDoc/lastOffset/lastResult`：`doc` 引用相等（immutable model 保证每次变更产生新 string 引用）且 offset 相等时直接命中。不跨调用缓存复杂结构，防 quickSuggestions 同位重扫即够——不做版本号/增量解析（YAGNI）。

## 4. 补全层设计

### 4.1 六档统一 commaAffixes

root / query-type / field / settings / mapping / template 全部 insertText 经 `commaAffixes` 包装后拼接。snippet 的 `${0}`/`${1}` 占位符在逗号拼接**之前**（逗号是 snippet 外字面量，tab 流程不受影响）。

### 4.2 root 键骨架化（A 维度）

ROOT_KEYS 每键定制（替换现 `'"'+k+'"'`）：

| 键 | insertText |
|---|---|
| query / aggs / highlight | `"query": {\n  ${0}\n}` |
| sort | `"sort": [\n  { "${1:field}": { "order": "${2:desc}" } }\n]` |
| _source | `"_source": ["${1:field}"]` |
| from / size | `"from": ${1:0}` |
| track_total_hits | `"track_total_hits": ${1\|true,false\|}` |

每键带 `detail`（一句话说明，H 维度）：query→「查询主体」、aggs→「聚合统计」、sort→「排序」、_source→「返回字段裁剪」、highlight→「高亮」、from/size→「分页」、track_total_hits→「精确总数」。

### 4.3 fields 值骨架（A 维度）

`'"' + f.path + '"' → '"' + f.path + '": "${1:value}"'`（snippet）。detail 保留 f.type。

### 4.4 值位白名单（C 维度）

dslKeyGuard 值位分支开白名单口：光标在值串位且**本层 lastKey ∈ VALUE_WHITELIST** 时放行：

| 键 | 候选 |
|---|---|
| order | asc / desc |
| track_total_hits | true / false |
| field（且在 agg 子句内） | fields() 真实字段名 |

白名单精确匹配上表，不扩散（值形态各异的键仍压制，防误导优先）。

### 4.5 AGG_SNIPPETS（B 维度）

```ts
export const AGG_SNIPPETS: Record<string, string> = {
  terms:         '"terms": {\n  "field": "${1:field}",\n  "size": ${2:10}\n}',
  avg:           '"avg": { "field": "${1:field}" }',
  sum:           '"sum": { "field": "${1:field}" }',
  min:           '"min": { "field": "${1:field}" }',
  max:           '"max": { "field": "${1:field}" }',
  stats:         '"stats": { "field": "${1:field}" }',
  cardinality:   '"cardinality": { "field": "${1:field}" }',
  date_histogram:'"date_histogram": {\n  "field": "${1:dateField}",\n  "calendar_interval": "${2|1d,1h,1w,1M|}"\n}',
  date_range:    '"date_range": {\n  "field": "${1:dateField}",\n  "ranges": [\n    { "from": "${2:now-7d/d}", "to": "${3:now/d}" }\n  ]\n}',
  top_hits:      '"top_hits": {\n  "size": ${1:3},\n  "sort": [\n    { "${2:field}": { "order": "${3:desc}" } }\n  ]\n}',
};
```

全部走 reindentSnippet 缩进适配 + commaAffixes。

## 5. 修复层设计（F 维度）

monacoJsonQuickFix.ts 追加两个 action（与现有 519 同范式——按 marker code/消息正则匹配，textEdit 精确到 marker range）：

1. **缺逗号**：json LS code `514`（Expected comma）→「补逗号」：textEdit 在 marker 行前插入 `,`。消息正则兜底 `/expected comma/i`。（勘误：513=PropertyExpected 是前导/双逗号场景，绝不可误配——出处 vscode-json-languageservice ErrorCode 枚举，monaco 0.52.2 实证）
2. **单引号串**：消息 `/single quote/i` →「单引号转双引号」：range 覆盖整串，textEdit 双引号版（串内已有双引号时转义）。

不设 isPreferred（与 519 同口径，防误顶）。

## 6. 管线层设计（E 维度）

### 6.1 复用既有 stripJsonComments（ux2 已建）

`utils/jsonc.ts` 的 `stripJsonComments` 已存在且完整（串内 `//` 保护、`\\` 转义跳过、行/块注释双态，NDJSON 天然兼容），DslQueryView 已全部接入（execQuery/onBrush/askDeleteByQuery/doDeleteByQuery/copyAs 五处），提示语「已剥离注释后校验」。**本轮零新建、零改动该工具。**

不支持 `#`（JSON LS 不认，压不住标红；Kibana 新版同以 `//` 为主）。

### 6.2 唯一接入缺口：RestView

RestView.vue L195：`api.raw(method, path, hasBody ? body.value : '')` 原样透传——改为：

```ts
resp.value = await api.raw(method.value, path.value.trim(), hasBody.value ? stripJsonComments(body.value) : '');
```

（import 自 `../utils/jsonc`；`_bulk` NDJSON 体经串内保护天然安全。）

其余 JSON.parse 消费视图（ScoreExplain/RankDebug 等）本轮不接——它们的编辑器若带注释会在视图内 parse 失败并提示，行为可预期，不扩散范围。

### 6.3 语言配置

MonacoEditor.vue 初始化处显式钉住：

```ts
monaco.languages.setLanguageConfiguration('json', {
  comments: { lineComment: '//', blockComment: ['/*', '*/'] },
});
```

保证 Ctrl+/ 行注释切换可用（monaco 0.52 json contribution 自带，此处显式防回归，幂等覆盖）。注意 setLanguageConfiguration 是**覆盖式**注册——若 json contribution 已有其他配置项，需先取现有配置合并或确认 comments 是唯一关注点（实施时以 monaco 0.52.2 实际行为验证：设置后 bracket/折叠等既有能力不回退，测试钉住 Ctrl+/ 命令产生 `//`）。

## 7. 发现性（H 维度）

- root 键 detail（4.2 已含）。
- AGG_SNIPPETS 每项 detail 一句话（「分组统计」「时间直方图」等）。
- RestView body 草稿默认值已是 `'{\n  \n}'`（现状），光标落位即触发 root 补全——不再加幽灵文本（YAGNI：空 body 首键场景已被 quickSuggestions.strings 覆盖）。

## 8. 测试策略（TDD）

新增/改写 spec：

| 文件 | 覆盖 |
|---|---|
| `dslCompletionContext.spec.ts`（改写/扩） | commaAffixes 判定表全矩阵；agg-type/agg-field/range-op/exists 上下文矩阵；嵌套 aggs |
| `monacoDslAssist.spec.ts`（改写） | 六档 insertText 断言随骨架化更新；逗号前后缀场景（键中间插入带 `,`、层尾不带）；值位白名单放行/非白名单压制 |
| RestView 接入验证（随既有 RestView spec 或新小例） | 发送体经 stripJsonComments——mock api.raw 断言收到的 body 无注释、串内 `//` 保留；jsonc.ts 工具本身已有 ux2 覆盖，不重复建矩阵 |
| `codeActionQuickFix.spec.ts`（扩） | 513 补逗号 textEdit 精确位；单引号转换（含串内双引号转义） |
| `dslAssistPenetration.spec.ts`（随动） | 签名断言不变（triggerCharacters 仍 `['"']`），insertText 相关断言随动 |

质量门：`npm run typecheck` + 全量 vitest（基线 1441，预计 +60~80 用例）+ starter 后端 475 回归（本轮纯前端，后端应零波动）。

## 9. 发布计划

- 版本：`2.6.0.RELEASE`（注释+聚合为新能力，minor 跳版）。
- 流程：starter `mvn clean deploy`（自带前端构建+测试）→ 核字节（BOOT-INF=0）→ quotehub 升 pom → release.py 部署 → 产线 curl 验证响应头不回退（2.5.1 的缓存头须保留）。
- 回滚：quotehub pom 回 2.5.1.RELEASE 重部署即可。

## 10. 明确不做（YAGNI）

- `#` 注释语法；多请求面板（Kibana 单面板多请求）；dslContext 增量解析引擎；补全项 i18n；`_bulk` NDJSON 行级补全；其余视图（ScoreExplain/RankDebug 等）stripJsonComments 铺开（列后续 backlog）。

## 11. 已知限制（终审留档 backlog）

- **扫描器不跳过注释内容**（终审 M3）：dslContext/dslKeyGuard/commaAffixes 三扫描器对注释文本零感知——注释内含引号/括号会干扰栈追踪，`{"a": 1, // 备注` 换行键位 commaAffixes 左扫落注释尾字符误判 prefix。E 维度让注释成为一等公民后暴露面新扩大；方向安全（产可见语法错误、514 quickfix 可救场，非静默错档）。修复方向：扫描器加注释跳过态。
- **514 单行形态静默降级**（终审 M5）：缺逗号发生在单行（`{"a": 1 "b": 2}`）时 prevNonBlankLine 返 0 不出 action（静默非错误）。修复方向：单行形态在 marker 起始列前零宽插 ','。
