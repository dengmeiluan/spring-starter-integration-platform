# ES Console 智能补全与迁移体验层设计（2026-08-09）

> 目标：**从 Kibana / elasticvue / Grafana ES 面板迁移来的用户，在本 console 完成同等任务时体验不降级**。
> 三大重点域（用户指定）：**查询检索、索引操作、DevTools**。
> 现状核查结论：组件能力不缺（FieldPicker/FieldSelect/IndexPicker 均已存在且能力完整），
> 差距在**渗透率**与**两类补全缺失**（Lucene 查询框零补全、Monaco 零自定义补全）。

## 1. 现状差距核查（2026-08-09 实证）

| 场景 | 现状 | 对标差距 |
|---|---|---|
| QueryHub 构建器（ClauseNode/WrapNodeRow/RootExtrasPane） | `FieldSelect`：搜索下拉+类型徽标+最近使用 ✓ | 能力在，入口深 |
| Lucene 查询框（LuceneQueryView 主框 / IndexHubView 搜索框 / UBQ / SearchSandbox） | 纯文本手输 `field:value`，零补全 | Kibana Discover KQL 栏：字段→操作符→值三段补全 |
| DSL/DevTools/PainlessLab Monaco | 无自定义 completion provider | Kibana DevTools：方法+端点路径补全、API 感知 body snippet |
| DevTools path/method | 全手输（`/index/_search` 敲全串） | Kibana DevTools 端点目录+索引名插值补全 |
| `FieldPicker`（搜索/高亮/键盘导航/缓存/multi） | 仅 4 视图接入（AnalyzerLab/BoostTuner/LuceneQuery sort/QueryXray） | UBQ、SearchTemplates、排序字段、`_source` includes 等仍裸 `<input>` |
| `IndexPicker`（双行+别名 chips） | 已渗透 24 视图 ✓ | IndexSettingsView「选择索引」仍裸 input；BrowserView/HealthReportView 过滤框为页内过滤（合理保留） |

## 2. 关键决策

- **D1 一切补全共享同一字段地基**：抽 `composables/useIndexFields.ts`，FieldPicker 内联的
  mapping 拉取/拍平/缓存逻辑上移；FieldPicker、FieldSelect、LuceneInput、Monaco provider
  统一消费。窗口级缓存 key=`集群目标|索引`，切目标/索引自动失效（沿用 FieldPicker 现语义）。
- **D2 值建议走现有 search 出口**：Lucene 值段对 keyword 字段发 terms 聚合
  （`size:0` + `terms` agg，top 20，300ms 防抖，结果随字段缓存）。后端若无现成 search
  出口供 console 用，则加一个轻量只读 `suggest` 端点（实施 W2 前核实，见 §7 风险）。
- **D3 端点目录静态维护在前端**：`utils/esEndpoints.ts` 收录 ES 7.10 常用端点
  （方法+路径模板+body snippet），索引名/别名段由动态清单插值。不引入后端端点目录 API
  （版本漂移维护成本高，静态目录随版本升级审查）。
- **D4 Monaco provider 逻辑与注册分离**：上下文解析（JSON 路径→补全类型）为纯函数
  `utils/dslCompletionContext.ts`，jsdom 可单测；Monaco 壳只做 `registerCompletionItemProvider`。
  测试环境 Monaco 继续 stub，不断言编辑器行为（沿用 G6/G7 范式）。
- **D5 零降级原则延续**：mapping/端点目录/值建议任一失败，输入框退化为纯手输 + 内联提示
  + 可重试（三态契约：err 不伪装空态、不阻塞手输）。补全永远不打断输入流。
- **D6 构建器前置但不强制**：查询类入口默认着陆 QueryHub 构建器 tab；Lucene/DSL 页
  前置「在构建器中打开」入口（lucene 语法不在 AST 互转体系内，入口仅跳 DSL 互转
  场景展示；lucene 页本身由 LuceneInput 补全兜底）。
- **D7 分四波段交付**，每波段独立可上线、独立 commit、独立过质量门
  （vitest 全绿 + vue-tsc 0 + build 绿 + 三态契约守护过）。
- **D8 范围纪律**：不做 painless 脚本语言补全（ReindexAdvanced script、PainlessLab
  保持手输）；不做 SQL 语法补全（SqlConsole 有自身体系）；不做索引过滤框改造
  （BrowserView/HealthReportView/AliasesView 的页内过滤是正确形态）。

## 3. 架构与组件

```
composables/useIndexFields.ts        ← D1 地基（mapping→拍平字段[{path,type}]，缓存/失效/错误态）
components/LuceneInput.vue           ← D2 三段补全输入框（tokenizer 判段）
utils/luceneContext.ts               ← tokenizer 纯函数（文本+光标→段类型+前缀）
components/devtools/EndpointPathInput.vue  ← D3 path 补全（静态目录+索引插值）
utils/esEndpoints.ts                 ← 端点目录（方法/路径/snippet）
utils/dslCompletionContext.ts        ← D4 Monaco 上下文解析纯函数
components/MonacoEditor.vue          ← 新增可选 props: dslFields / endpointSnippet（注册 provider）
```

### 3.1 W1 地基 + FieldPicker 全渗透
- 抽 `useIndexFields`；FieldPicker 重构为消费方（行为不变，现有 4 视图回归）。
- FieldPicker 接入：UpdateByQueryView 字段位、SearchTemplatesView 字段位、
  各视图排序字段、`_source` includes 多字段位（multi 模式）。
- IndexSettingsView 裸「选择索引」input → IndexPicker。

### 3.2 W2 LuceneInput（查询域核心）
- `luceneContext.ts`：tokenizer 判段——字段段（`field` 位）/ 值段（`field:` 后）/
  操作符段（AND/OR/NOT 位）/ 短语段（引号内）。边界：括号分组、转义引号、范围 `[a TO b]`。
- 字段段 → useIndexFields 字段补全（类型徽标+搜索+高亮，复用 FieldPicker 弹层样式族）。
- 值段 → keyword 字段 terms 建议（top 20 / 300ms 防抖 / 随字段缓存）；非 keyword 类型
  给类型提示（date → `now-1d/d` 示例，numeric → 范围示例）。
- 渗透：LuceneQueryView 主查询框、IndexHubView 搜索框、UBQ lucene 条件框、SearchSandbox。

### 3.3 W3 DevTools/REST 智能（DevTools 域核心）
- `esEndpoints.ts`：收录常用端点（_search/_mapping/_settings/_cat/*/_cluster/*/
  _reindex/_update_by_query/索引 CRUD 等），每条 = 方法集 + 路径模板 + body snippet。
- `EndpointPathInput`：输入 `/` 起弹端点目录（前缀过滤）；路径含 `{index}` 段时
  该段弹当前集群索引/别名清单（store 索引缓存）；method 下拉随选中端点过滤。
- body Monaco：按端点注册 snippet（`_search` → query/bool/aggs 骨架带占位符）。
- 渗透：DevToolsView（多 tab 每 tab 独立）、RestView。

### 3.4 W4 Monaco DSL provider + 构建器前置
- `dslCompletionContext.ts`：按光标 JSON 路径判上下文——`query.*` 内→查询类型
  snippet（match/term/terms/range/bool/must/filter/should/must_not，带占位符）；
  字段名位→注入当前索引字段；根层→sort/aggs/_source/highlight/from/size 骨架。
- MonacoEditor 增加可选 props 传入字段清单与端点 snippet；未传=现状（零影响）。
- QueryHub 构建器设为查询类入口默认 tab；DslQueryView/LuceneQueryView 前置
  「在构建器中打开」入口（DslQuery 走 AST 互转；LuceneQuery 仅展示提示跳 QueryHub）。
- 渗透：DslQueryView、QueryHub Monaco 侧、SearchTemplatesView。

## 4. 数据流与缓存

- 字段清单：窗口级 `Map<target|index, FieldItem[]>`（沿用 FieldPicker 现缓存语义）；
  store.target 变化全实例失效（已有 watch 语义保留）。
- 值建议：`Map<target|index|field, string[]>`，TTL 5 分钟；输入防抖 300ms；
  in-flight 切换字段丢弃旧响应（序号守卫）。
- 索引/别名清单：复用 store 现有缓存（不新拉）。
- 端点目录：模块级静态常量，零请求。

## 5. 错误处理与三态

- mapping 拉取失败：输入框纯手输 + 弹层内「字段清单加载失败：原因（仍可手输）+ 重试」
  （FieldPicker 现形态推广到 LuceneInput/Monaco provider 静默降级不打断）。
- 值建议失败：静默不出建议（手输不受影响）；不弹 toast（输入流中 toast 是干扰）。
- 端点目录永不失败（静态）；索引清单缺失时 `{index}` 段退化为手输。
- 所有新弹层组件守三态契约：loading 有骨架/提示、err 可重试、空态有文案、不闪态。

## 6. 测试策略

- 纯函数单测：`luceneContext`（段判定全边界：引号/括号/范围/转义）、
  `dslCompletionContext`（JSON 路径→补全类型）、`esEndpoints` 过滤与插值、
  `useIndexFields` 缓存/失效/错误态。
- 组件行为测试（既有 vitest mount 范式，mock `../api` 出口）：
  LuceneInput 输入→弹层→键盘选择→回填；值建议防抖与序号守卫；
  EndpointPathInput 目录过滤+索引插值；FieldPicker 重构后 4 个老视图回归。
- Monaco stub 不断言编辑器行为；provider 纯函数覆盖上下文全路径。
- 三态契约守护（threeStateContract + audit-three-state）全过；新组件进守护视野。
- 每波段末跑 ux-audit 复扫（横向溢出 0 / 错误 0），截断增量逐条裁定。

## 7. 风险与开放点

- **值建议后端出口**：W2 开工前核实 console 可复用的 search 出口（api.search/raw
  是否覆盖 terms agg）；若无，加只读 `suggest` 端点（本仓库后端，starter 内自带）。
- **Monaco 版本 API 兼容**：provider 注册 API 以仓内 Monaco 版本为准，W4 开工先验
  `registerCompletionItemProvider` 可用性。
- **lucene tokenizer 不追求全语法**：覆盖 field:/AND/OR/NOT/括号/引号/范围已够
  补全判段；`_exists_`、正则、模糊 `~` 等长尾段一律按字段段/值段兜底（D5 零降级）。

## 8. 验收标准

- 迁移体验对拍：Kibana 老用户完成「按字段+值查日志 / DevTools 调 _search /
  写 bool 组合 DSL」三任务，全程无需手敲完整字段名/端点路径。
- 四波段各自质量门全绿；全部波段完成后真机复扫 + 截图目检（重点：弹层不裁切、
  补全不抢焦点、窄视口 900 不溢出）。
- 版本：全部波段完成 bump minor（2.4.0.RELEASE），发布前用户确认。
