# Console 全项目智能编辑与补全拉齐 设计（ux2）

> 来源：用户真机反馈（2026-08-11）——「语法桥页面没看到高亮设计……识别不到、没自动包裹和加引号、{} 自动换行等智能补全和智能格式化等等」，并钦定范围：**不只是查询检索，整个项目的智能补全/智能提示都要尽量智能化**。

## 背景与诊断（代码级实锤）

### 用户痛点三截图

1. 语法桥页面 SQL/DSL/Lucene 三栏纯文本，无任何语法高亮
2. DSL 工作台敲 `match_all` 裸词，出现带「DSL」标签的候选，接受后 key 无引号
3. Monaco hover 报 `Property keys must be doublequoted json(528)` 且 `No quick fixes available`

### 六大缺口（全项目视角）

1. **editor options 无智能编辑配置**：[MonacoEditor.vue](file:///d:/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console/src/components/MonacoEditor.vue) L177-194 的 `editor.create` 没有 `autoClosingBrackets`/`autoClosingQuotes`/`autoSurround`/`autoIndent`/`formatOnPaste`/`formatOnType`/`bracketPairColorization`——全实例共缺。
2. **无 CodeActionProvider**：全仓零注册 → quick fix 缺席。
3. **旧 `registerCompletion` 裸词 provider 未退役**：MonacoEditor.vue L315-341，26 个关键字 `insertText: k` 无引号、`detail: 'DSL'`、无守卫；唯一调用方 [DslQueryView.vue](file:///d:/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue) L598 将其与新 dslAssist 体系（L208-303，带引号/守卫/过滤排序双关/bodyKind 分档）**双打在同一实例**——截图 2 的「DSL」标签候选即旧体系产物，接受后插裸词 → json(528)。
4. **dslAssist「识别不到」根因**：`triggerCharacters` 只有 `"`，且串外裸 key 位（敲 `mat` 无引号）守卫虽放行、但 range 起点=光标位，接受会产 `mat"match"` 残壳——这是 triggerCharacters 不敢配字母的根因。
5. **7 个 Monaco 裸实例未挂 dslAssist**：ConfigValidatorView settings/mapping ×2、MappingView newSettings/newMapping ×2、TemplatesView editBody、SystemView dsl——其中 settings/mapping 分档是 W6 现成能力（settingsKeyItems/mappingKeyItems）。
6. **查询语言零高亮**：SqlBridgeView SQL textarea（L45）+ DSL/Lucene pre（L66/L83）、SqlConsoleView SQL textarea（L45）、ReindexPreviewView queryBody textarea——全裸文本。

### 触点全景（盘点结果）

- **已智能**：LuceneQueryView（LuceneInput 三段补全）、DevTools 端点目录/method 联动、dslAssist 四实例（DslQuery 主/DevTools body/Rest body/SearchTemplates source）
- **Monaco 裸实例 7 个**：见缺口 5
- **裸 textarea（语言类）**：SQL×2、ReindexPreview queryBody、Painless×3（PainlessLab source、UpdateByQuery scriptSource、ReindexAdvanced scriptSource）、BulkEditor NDJSON、AdhocRebuild pasteRaw、PainlessLab params(JSON)、SynonymsManager raw
- **JsonArea 第二 JSON 输入体系（13 触点）**：[JsonArea.vue](file:///d:/idea_project/spring-starter-integration-platform/es-rebuild-spring-boot-starter/console/src/components/JsonArea.vue)（textarea + 合法性圆点 + 格式化/压缩/复制按钮栏）——UpdateByQuery queryStr、PitScroll filterDsl、Lifecycle rolloverCond、MappingDesigner newExtra、Aliases cFilter、AdhocRebuild settingsJson/mappingJson×2、IndexHub dsl/docEditText×2、QueryXray/RankDebug/MatchMatrix dsl×3、ReindexAdvanced srcQueryStr/rawBody×2
- **非编辑器输入**：索引/字段类已被 IndexPicker/FieldPicker 渗透 13+ 视图；裸 input 中高价值点为「实体名」（模板名/索引名/脚本 ID）与「结构化格式值」（时间/slices/rps/jq）

## 目标

一次拉齐：所有代码/查询语言编辑器具备高亮 + 智能编辑（自动闭合/包裹/换行/格式化）+ 上下文补全 + quick fix；高价值非编辑器输入具备就地校验/查重/补全。

## 范围

**In**：下述五节全部。

**Out（明确不动，含理由）**：
- DiffEditorView——自渲染 pre/textarea diff 是既有设计决策（注释明写非 Monaco）
- AnalyzerLabView text——纯文本分词输入，天然无结构
- DevToolsView curlText——一次性 curl 粘贴导入
- 过滤搜索框（子串过滤）、newDocId（UUID）、自由数值输入——无智能价值
- painless/ndjson/lucene  monarch 只做高亮，不做语义补全（无 LS，YAGNI）

## 设计

### 1. 共享智能层（MonacoEditor.vue 核心改造）

**1.1 智能编辑 options**（`editor.create` 增补，全部实例生效）：

```ts
autoClosingBrackets: 'languageDefined',   // 敲 { 自动补 }；光标在 {} 间 Enter 自动展开三行缩进
autoClosingQuotes: 'languageDefined',     // 敲 " 自动补闭引号
autoSurround: 'languageDefined',          // 选中内容敲 "/括号自动包裹
autoIndent: 'full',
formatOnPaste: true,
formatOnType: true,                       // JSON 若无 onType provider 则自然空转，无害
bracketPairColorization: { enabled: true },
quickSuggestions: { other: true, strings: true, comments: false },
```

`quickSuggestions.strings: true` 是关键解锁：Monaco 默认字符串内不自动弹补全（dslAssist 此前只靠敲 `"` 触发）；打开后串内敲字母也自动弹。安全性：值位/数组元素位有 dslKeyGuard 压住，旧裸词 provider 退役后无污染源，JSON LS 内建 `$schema` 被 W5-1 排序关压着。

**1.2 dslAssist 裸词识别根治**：串外裸 key 位 range 左扩到 `model.getWordUntilPosition(position)` 起点（insertText 自带引号不变）——敲 `mat` 弹 `"match"` 候选，接受后整词干净替换。triggerCharacters 保持 `['"']`（quickSuggestions 已覆盖字母触发），串内/串外两形态 range 均有界右扫/左扩规则不变。

**1.3 旧 `registerCompletion` 退役**：删 MonacoEditor.vue 的 `registerCompletion` 函数、`completionDisposable`、defineExpose 对应项；删 DslQueryView.vue L598 的 watch。能力承接：26 裸词关键字 ⊂ ROOT_KEYS + QUERY_SNIPPETS（且带引号/snippet/守卫），字段档 dslAssist `fields()` 已覆盖。适配 monacoDslAssist.spec.ts / dslAssistPenetration.spec.ts 中「既有 registerCompletion 是 ['"','.']」签名区分注释。

**1.4 JSON quick fix**（`monaco.languages.registerCodeActionProvider('json', ...)` 注册一次，语言级）：读 `monaco.editor.getModelMarkers({ owner: 'json' })` 按当前 model 过滤——
- `Property keys must be doublequoted`（code 528）→ quickfix「键加双引号」：对 marker range 构造 `"..."` 包裹 TextEdit
- `Trailing comma`（code 519）→ quickfix「删除尾逗号」
- `es-dsl-lint` owner 的 lint marker 不动（已有行内建议通道）

### 2. 语言能力层（新建 `console/src/utils/monacoLanguages.ts`）

`ensureLanguages()` 幂等注册（在 MonacoEditor `ensureTheme()` 旁调用，模块级 flag 防重）：

- `import 'monaco-editor/esm/vs/basic-languages/sql/sql.contribution'`——官方 SQL 高亮（monaco-editor 0.52.2 在位，已验证）
- `lucene` monarch：字段名（`word+:`）、operator（AND/OR/NOT/&&/||/!/+/-）、短语串、范围 `[a TO b]`/`{a TO b}`、通配 `*?`、模糊 `~n`、boost `^n`、`_exists_`、分组括号
- `painless` monarch（java/groovy 近似子集）：关键字（if/else/for/while/return/def/new）、内置（ctx/doc/params/_source）、注释（// /* */）、字符串、数字、方法链
- `ndjson` monarch：json 风格键/值/数字着色但**不挂 JSON LS**（NDJSON 多根对象会被 json diagnostics 整片误报）——高亮有、校验无
- `synonyms` monarch：`#` 注释 + `=>` 显式映射箭头两规则（同义词集格式）

token 全用标准名（keyword/string/number/operator/comment 等）→ es-dark/es-light 主题 inherit 自动生效，无需新主题规则。共 1 个官方包（sql）+ 4 个自研 monarch（lucene/painless/ndjson/synonyms）。

### 3. 编辑器装配清单（13 视图对号）

| 视图 | 动作 |
|---|---|
| SqlBridgeView | SQL textarea→Monaco `sql`（可编辑，承接 ⌘⏎ doAll）；DSL pre→Monaco 只读 `json`；Lucene pre→Monaco 只读 `lucene` |
| SqlConsoleView | sql textarea→Monaco `sql`（承接 Ctrl+Enter） |
| ReindexPreviewView | queryBody textarea→Monaco `json` + dslAssist search 档 |
| ConfigValidatorView | settingsText/mappingText 挂 dslAssist bodyKind `settings`/`mapping`（W6 现成） |
| MappingView | newSettings→`settings` 档；newMapping→`mapping` 档 |
| TemplatesView | editBody 挂新增 `template` 档：dslCompletionContext.ts +`templateKeyItems`（index_patterns/priority/template/aliases/settings/mappings/composed_of/_meta），bodyKind 联合类型 +`'template'` |
| SystemView | dsl 挂 search 档 |
| PainlessLabView | source textarea→Monaco `painless`；params textarea→Monaco `json` |
| UpdateByQueryView / ReindexAdvancedView | scriptSource textarea→Monaco `painless` |
| BulkEditorView | body textarea→Monaco `ndjson`（与 W6 `_bulk` 端点 bodyKind 'none' 语义衔接） |
| AdhocRebuildView | pasteRaw textarea→Monaco `json` |
| SynonymsManagerView | raw textarea→Monaco `synonyms` |
| DslQueryView | docEdit/newDoc 保持裸（文档 JSON 无键集，享层 1 options 即可）；主编辑器摘旧 provider |

MonacoEditor 已支持 `language`/`readonly`/`@execute` props，视图改造纯装配。只读栏沿用全局 minimap off。

**JsonArea 内核升级（组件级，一次改动 13 触点全受益）**：内部 textarea 换 MonacoEditor `json`（`rows` prop 换算 height：`rows*19+16`px）；工具栏保留（格式化接既有 `format()`/parse 方案、压缩/复制不动）、合法性圆点保留（与 Monaco 红波浪双保险，且驱动外部消费方状态）；`.ja` 外壳与焦点边框样式不变。n-modal 内使用已有先例（MappingView L84/97）。

### 4. 非编辑器输入智能（新建 `console/src/composables/useInputLint.ts`）

形态：composable 返回 `{ hint, onBlur/onInput 校验 }` + 行内提示条样式；逐触点声明式接入，不重写既有输入组件。

1. **实体名·就地校验+查重**（新建即冲突是最高频踩坑）：
   - ConfigValidatorView `createName`（新索引名）：命名规则（小写；禁 `\/*?"<>| ,#:`；禁 `.`/`_` 开头；≤255 字节）+ 与现有索引查重提示
   - TemplatesView `newName`、SearchTemplatesView `curId`、PainlessLabView `scriptId`：已有实体列表补全 + 查重提示
2. **结构化格式值·失焦校验**（教学 placeholder 已有，补「写错有人拦」）：
   - 时间格式（IndexSettingsView `refresh_interval`、PitScrollView `keepAlive`）：`^-1$|^\d+(ms|s|m|h|d)$`
   - UpdateByQueryView `slices`（`^auto$|^\d+$`）、`requestsPerSecond`（`^-1$|^\d+(\.\d+)?$`）
   - RestView `jqExpr`：轻量预检（括号配对/非法起始符，不引 jq 引擎）

### 5. 测试策略

- **monacoDslAssist.spec.ts 扩展**：裸词 range 左扩（串外 word 起点整词替换钉）；options 六件套钉（mock `editor.create` 捕获）；quickSuggestions 配置钉
- **新建 codeAction spec**：mock `registerCodeActionProvider`，构造 528/519 marker 场景断言 TextEdit 文本与 kind=quickfix
- **新建 monacoLanguages spec**：`ensureLanguages` 幂等（二次调用零重复注册）+ sql/lucene/painless/ndjson/synonyms 五语言注册钉 + monarch 规则关键 token 快照
- **dslAssistPenetration.spec.ts 扩展**：新装配视图（ConfigValidator/Mapping/Templates/System/ReindexPreview）dslAssist props/bodyKind 断言；旧 provider 退役后签名区分注释清理
- **SqlBridgeView 组件测试**：三栏 Monaco `language`/`readonly` 断言（stub MonacoEditor）
- **JsonArea spec 适配**：stub MonacoEditor 断言 props 透传（modelValue/height 换算）+ 工具栏三按钮行为不回归
- **useInputLint spec**：索引名规则矩阵（合法/非法字符/开头/长度/查重）、时间格式矩阵、slices/rps 矩阵
- **全量**：vitest + typecheck 绿；7789 真机三场景复验（语法桥三栏高亮 / DSL 裸词补全接受产合法 JSON / 528 quick fix 一键修复）

### 6. 风险与对策

| 风险 | 对策 |
|---|---|
| `quickSuggestions.strings:true` 值串内弹噪音 | dslKeyGuard 值位/数组位压住；旧 provider 退役无污染源；W5-1 排序关压 `$schema` |
| NDJSON 被 json diagnostics 误报 | ndjson 用独立 monarch 语言，不挂 JSON LS，无 formatter 自然空转 |
| monaco chunk 体积 | sql contribution ~20KB 进既有独立 monaco chunk；三个 monarch 合计 <10KB |
| 语法桥单页 3 实例偏重 | 只读栏精简（沿用 minimap off；行号保持，成本实测可接受） |
| MonacoEditor 换壳视图的快捷键/状态语义回归 | ⌘⏎/Ctrl+Enter 由既有 `@execute` 承接；R44 SQL 草稿 usePref 链路不动；渗透测试钉 props |
| useInputLint 提示条样式各页漂移 | composable 只出数据（hint 文本/级别），样式复用既有 `.err`/行内提示类 |

## 验收标准

1. 语法桥三栏高亮就位（sql/json/lucene 三色语言）
2. DSL 编辑器敲裸字母出带引号候选、接受产合法 JSON；`{`+Enter 自动展开缩进；选中+`"` 自动包裹
3. json(528) hover 有 quick fix「键加双引号」；尾逗号有一键删除
4. 6 个裸 Monaco 实例按语义挂 assist（ConfigValidator/Mapping 四处 + Templates + System；DslQuery docEdit/newDoc 保持裸仅享层 1）；10 个裸 textarea 换 Monaco 对应语言（SQL×2、queryBody、Painless×3、params JSON、NDJSON、pasteRaw、同义词）；**JsonArea 内核升级 Monaco，13 触点一次全智能**
5. 实体名输入查重/校验就位；格式值写错有行内提示
6. vitest 全量绿 + typecheck 0 错 + 7789 真机三场景过
