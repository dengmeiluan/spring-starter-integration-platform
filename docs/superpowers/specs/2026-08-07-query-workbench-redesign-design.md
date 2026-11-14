# 查询工作台体验重设计 —— 可视化查询构建器 + 索引条目升级

日期：2026-08-07
状态：已评审（用户逐节确认）
范围：`es-rebuild-spring-boot-starter/console`（Vue 3 + TS 前端，无后端改动）

## 1. 背景与痛点

用户在日常使用（quotehub 内嵌 ES 控制台）中提出四个痛点：

1. **顶栏索引下拉没有「复制索引名」入口** —— 长索引名（如 `qa_sentiment_news_published_adhoc_20260730155649`）只能手抄。
2. **下拉不显示索引别名** —— `TopBar.vue` 的 n-select 只列 `store.indices`，别名完全缺席；无法一眼看到索引 ↔ 别名关系。
3. **索引工作区（IndexHubView）左侧列表拥挤** —— 长名截断后区分度丢失（时间戳尾巴被吃掉），无别名、无复制。
4. **查询只能靠手拼 DSL JSON** —— 语法难记、难拼。现有 `QueryBuilderPane`（W2-1）藏在「构建器」勾选框后，只支持单层 bool + 8 算子，遇 `sort`/`aggs` 等**整体转只读**，远达不到 es-head 等工具的「选字段、组条件」体验。

目标：把查询检索体验做成「组件化、可编排、零记忆负担」——选字段、组嵌套条件、生成 DSL，全程不需要手写 JSON；同时修掉下拉与工作区的条目信息缺陷。

## 2. 已确认的关键决策

| # | 决策点 | 结论 | 被否方案 |
|---|---|---|---|
| D1 | 范围 | 四个痛点一个 spec 覆盖，实施分波次 | 分批做 |
| D2 | 构建器深度 | 嵌套可编排条件组 + sort/_source/aggs/highlight 全部可视编辑，且构建器升为一等面板（不再藏勾选框后） | 仅提升现有构建器可见性 |
| D3 | DSL ↔ 构建器同步 | AST 镜像树：树即 AST，序列化/回解直接映射，往返无损 | 扩展现有白名单模型（嵌套做不到无损）；JSON Pointer 局部表单（状态分散） |
| D4 | 工作台布局 | 双栏联动：左条件树（主）+ 右 Monaco 实时 DSL，分栏可拖拽，窄屏（≤1100px，沿用既有断点）退化为上下结构 | 模式切换单面板；编辑器为主侧栏增强 |
| D5 | 语法覆盖策略 | **绝对零降级**：任何 DSL 子树都必须可视编辑，不允许退回 JSON 文本块 | 大白名单 + JSON 节点隐形兜底；只覆盖常用算子 |
| D6 | 全页降级原则 | 「除了必须降级的才降级，否则零降级」——降级只允许发生在**子树局部**，必须给出行内原因与恢复路径；禁止整块只读/隐藏/静默丢弃 | — |
| D7 | 下拉条目 | 双行宽松：首行名称+元信息+hover 复制钮，次行别名 chips | 单行紧凑（别名塞徽章） |
| D8 | 工作区列表行 | 单行增强：中段省略保尾巴 + 别名徽章 + hover 复制 + 列宽可拖拽 | 双行卡片（密度减半） |

## 3. 架构

### 3.1 零降级的节点模型（核心）

整份 DSL 解析为一棵节点树，每个节点是以下三类之一，**全部渲染为结构化表单，永远没有 JSON 文本块**：

1. **富表单节点**（常用算子）：`term / terms / match / match_phrase / match_phrase_prefix / multi_match / range / exists / prefix / wildcard / regexp / fuzzy / ids / more_like_this / nested / has_child / has_parent / geo_*` 等。值控件类型感知：date → 日期/相对时间控件（`now-7d/d` 语法糖），number → 数字框，boolean → 开关，enum（如 `operator`、`zero_terms_query`）→ 下拉。
2. **通用结构化节点**（长尾/未知算子，如 `script_score`、`rank_feature`）：渲染为「算子名 + 目标字段 + 参数表」。参数表是**递归键值编辑器**：每个值按 JSON 类型给对应控件（string/number/boolean/null 直改；数组/对象逐级展开成子行）。任意形态的子树都能被这一层兜住并保持可视——这是「绝对零降级」的实现机制。
3. **容器节点**：
   - `bool` 组：must/filter/should/must_not 四个页签式分区，子句在分区间拖动即改 occur；组内可嵌套子 bool 组；组可折叠、可拖拽换序。
   - `aggs` 树：聚合节点 = 名称 + 类型（terms/date_histogram/histogram/stats/cardinality/top_hits…）+ 字段 + 参数表 + 子聚合列表，递归嵌套。
   - `sort` 列表：行 = 字段 + 升降序 + order/mode/missing 参数，拖拽排序。
   - `_source`：mapping 字段勾选树（includes/excludes）。
   - `highlight`：字段多选 + pre/post_tags + fragment_size 等参数表单。
   - `collapse` / `rescore` / `search_after` / `track_total_hits` 等其余顶层键：通用结构化节点承载。

**往返无损硬契约**：`parse(dsl) → tree → serialize(tree)` 与原文深度相等（键序除外）。回解时任何子树都能映射到三层之一，因此不存在「解不开 → 锁死/只读」。现有「遇 sort/aggs 整体只读」的行为被新树彻底取代。

### 3.2 同步引擎

沿用 DslQueryView 现有防环机制，粒度不变：

- 树编辑 → `serialize` → 写 `dsl`，置 `dslOrigin = 'tree'`，dsl watch 见到标记只清标记不回推；
- 手改 DSL → 250ms debounce → `parse` → 重建树。重建是**全量替换**但保留各节点的展开/折叠 UI 态（按节点路径记忆）；
- 解析失败（非法 JSON）：树保持最后一次成功状态，顶部行内提示「DSL 暂不可解析，修正后自动同步」——不锁编辑器、不清空树（符合 D6）。

### 3.3 布局（D4）

```
工具条（模板/变量/历史/保存/… 不变）
┌──────────────────────────┬─╂─┬────────────────────┐
│ 条件树 QueryTreePane      │ ║ │ MonacoEditor       │
│ （默认占 ~55%，可拖）      │ ║ │ （实时 DSL，可手改） │
├──────────────────────────┴─╂─┴────────────────────┤
│ 直方图 / 错误面板 / 聚合面板 / 结果区（全部不变）      │
└──────────────────────────────────────────────────┘
```

- 分栏拖拽条，比例存 localStorage（`es_console_qb_split`）；≤1100px 上下堆叠。
- 「构建器」勾选框移除；右栏 240px 字段面板并入条件树的字段选择器（搜索 + 类型图标 + 类型过滤 + 最近使用置顶），不再独占侧栏。
- Profile / 直方图开关、JQ 过滤、结果区、删除/新文档等现有功能零改动。

## 4. 组件分解

| 文件 | 职责 | 依赖 |
|---|---|---|
| `src/utils/queryAst.ts`（新） | DSL ↔ 节点树双向翻译；节点类型定义；算子注册表（富表单算子的参数 schema） | 无（纯函数） |
| `src/utils/queryAstOps.ts`（新） | 算子元数据：每个算子的字段形态（单字段/多字段/无字段）、参数 schema、值控件类型 | 无 |
| `src/components/builder/QueryTreePane.vue`（新） | 构建器主面板：递归渲染、增删改、拖拽、折叠态管理 | queryAst |
| `src/components/builder/ClauseNode.vue`（新） | 富表单条件行：occur 页签 + 字段选择器 + 算子下拉 + 类型感知值控件 | mappingTypes |
| `src/components/builder/GenericNode.vue`（新） | 通用结构化节点 + 递归参数表编辑器 | — |
| `src/components/builder/BoolGroupNode.vue`（新） | bool 组容器（occur 分区、嵌套、拖拽） | — |
| `src/components/builder/AggTreeNode.vue`（新） | 聚合树节点 | — |
| `src/components/builder/RootExtrasPane.vue`（新） | sort / _source / highlight / 其余顶层键的表单区（条件树下方分区） | — |
| `src/components/builder/FieldSelect.vue`（新） | 字段选择器：搜索、类型图标、类型过滤、最近使用（localStorage） | mappingTypes |
| `src/components/IndexOptionRow.vue`（新） | 下拉双行条目（复制钮 + 别名 chips 行），TopBar/IndexPicker 共用 | utils/format |
| 改造 `DslQueryView.vue` | 双栏布局、同步引擎接线、移除旧 QueryBuilderPane 接入 | — |
| 改造 `TopBar.vue` | n-select renderLabel 换用 IndexOptionRow；options 增加别名分组 | api.aliases |
| 改造 `IndexPicker.vue` | 条目渲染换用 IndexOptionRow（保持其键盘导航/Teleport 结构） | — |
| 改造 `IndexHubView.vue` | 左列表行：中段省略、别名徽章、hover 复制、列宽拖拽（`es_console_ihub_w`） | — |
| 退役 `QueryBuilderPane.vue` + `utils/queryBuilder.ts` | 被新树取代后删除（含其测试） | — |

字段选择器的「最近使用」与现有 `store.recentIdx` 机制同风格（localStorage，cap 10）。

## 5. 各痛点修复明细

### 5.1 下拉复制 + 别名（痛点 1、2）

- `IndexOptionRow` 双行：首行 = health 点 + 名称（中段省略，`title` 全名）+ `docs · size` + hover ⧉ 复制钮（`copyText`，成功 toast）；次行 = 别名 chips（点击 chip 直接选中该别名作为查询目标），无别名不渲染次行。
- `TopBar` n-select：options 增加「别名」分组（置顶），别名条目渲染「别名 名 → 目标索引（超 2 个折叠 +N）」；`renderLabel` 换用 IndexOptionRow。别名数据源复用 IndexPicker 的模块级缓存思路（集群目标切换失效），抽到 `stores/app` 或 composable 共享，避免两处各拉一份。
- `IndexPicker`：列表条目同组件渲染；别名行同样带复制与「→ 目标」。

### 5.2 索引工作区列表（痛点 3）

- 行 = health 点 + 名称（**中段省略**，保留尾部时间戳）+ 别名徽章（有则显示数量，hover title 列全名）+ docs 数 + hover ⧉ 复制。
- 左栏分隔条可拖拽调宽（260–520px），宽度存 localStorage。
- 搜索/健康过滤/新建/刷新按钮行不变。

### 5.3 查询构建器（痛点 4）

见 §3。验收标准：不碰键盘即可完成「选索引 → 加嵌套条件 → 加排序 → 选返回字段 → 加 terms 聚合 → 执行 → 看结果与聚合面板」全流程；全程可切到右栏看/改 DSL，改动立即回解进树。

## 6. 错误处理与边界

- DSL 非法 JSON：树冻结在最后成功态 + 行内提示（§3.2）。
- mapping 加载失败：字段选择器降级为纯文本输入（这是 D6 允许的局部降级：给重试按钮 + 原因说明），算子候选退化为全集（不再类型感知）。
- 空条件树：序列化为 `match_all`；空 bool 分区不出现在输出。
- 参数表编辑产生非法值（如数字框输入非数字）：按字符串保留并标黄提示「将作为字符串提交」，不阻断。
- ES 版本差异（6.x vs 7.x 的 `interval`/`calendar_interval`、total 形态）：沿用现有 `store.verBelow` 分支约定。
- 性能：条件树节点 >200 时各容器默认折叠；序列化/回解均在 debounce 内，O(n) 无级联。

## 7. 测试

- `queryAst.spec.ts`（核心）：往返无损硬契约——40+ 算子样本、嵌套 bool ≥3 层、嵌套 aggs、sort/_source/highlight/collapse/rescore、怪异未知算子、空 DSL、非对象输入。每条样本断言 `serialize(parse(x))` 深度等于 `x`。
- 组件测试（vitest，沿用 `src/__tests__` 与 `components/__tests__` 布局）：
  - ClauseNode 编辑 → emit 正确节点；字段切换时算子回落合法值；
  - GenericNode 参数表递归编辑 → 嵌套对象/数组正确写回；
  - QueryTreePane ↔ dsl 同步：树改出 DSL、手改 DSL 回解、防环不抖动；
  - IndexOptionRow：复制触发 copyText、别名行渲染/为空不渲染；
  - IndexHubView：中段省略函数、列宽拖拽写 localStorage。
- e2e（`.e2e/` 风格脚本）：构建器全流程截图验证 + 下拉别名/复制截图。
- 退役清理：`queryBuilder.ts`、`QueryBuilderPane.vue` 及其测试删除后，全量 `vitest run` 绿。

## 8. 实施波次

- **W1（最大风险先行）**：`queryAst.ts` + `queryAstOps.ts` + 往返测试；`QueryTreePane`/`ClauseNode`/`GenericNode`/`BoolGroupNode`；DslQueryView 双栏接线（此时仅 query 部分）。
- **W2**：`RootExtrasPane`（sort/_source/highlight/通用顶层键）+ `AggTreeNode`；字段选择器增强。
- **W3**：`IndexOptionRow` + TopBar/IndexPicker 改造 + IndexHubView 列表行与列宽拖拽。
- **W4**：退役旧构建器、窄屏响应式、e2e、文档（console DESIGN_SPEC/HANDOVER 更新）。

## 9. 风险与对策

| 风险 | 对策 |
|---|---|
| 零降级的通用参数表编辑体验差（深层嵌套点选繁琐） | 参数表支持「批量粘贴 JSON 片段」解析成结构化行（入口是表单，不是文本块）；常用参数进算子 schema 变成具名控件 |
| 树⇄DSL 高频同步抖动/丢焦点 | 防环标记 + debounce 已在现网验证；树编辑不触发回解；回解只在 DSL 停笔 250ms 后 |
| 嵌套 bool 拖拽交互复杂 | 首版支持「拖入组/拖出组/组间排序」三动作即可，不做跨层任意插入排序 |
| TopBar 与 IndexPicker 别名数据重复拉取 | 别名缓存上移到共享 composable，两组件共用 |
| 旧构建器用户（若有）肌肉记忆 | 旧入口本就是勾选框默认关，移除无感；README/HANDOVER 注明 |
