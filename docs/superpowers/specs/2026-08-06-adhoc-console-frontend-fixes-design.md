# A 组:ES 托管重建控制台前端修复 设计

> 生产真实使用中发现的 3 类前端问题。纯前端改动,零后端,零架构影响,发布只需重打 jar。
> B 组(作业持久化)另见 `2026-08-06-adhoc-job-persistence-design.md`。

## 背景

用户在生产 quotehub 对 `qa_onshore-bond-basic_bond_basic_onshore_bond_info`(63 万文档)真跑了一次托管重建(SUCCEEDED),用真实数据暴露出 3 个前端可用性问题。

## 影响面

`es-rebuild-spring-boot-starter` 的 console 前端,同时影响 basic 和 quotehub 两个接入方(它们都嵌这套 console)。改完需重新发布 starter。

## 只动的文件

- `console/src/utils/configDiffView.ts`(降噪判定)
- `console/src/views/AdhocRebuildView.vue`(step 持久化 + 终态锁死)
- 可能新增一个小组件承载「等价噪声折叠区」
- 对应测试:`configDiffView.spec.ts`、`adhocDiffWiring.spec.ts`

零后端 Java 改动。

---

## #1 校验器 diff 降噪

### 问题

重建后复制期望配置回校验,diff 表列出几十行,其中绝大多数是 ES 已知等价行为(text 字段 `norms:true`/`store:false`/`doc_values:true` 是默认值,ES 存了但 `_mapping` 不回报),真正需要关注的差异(`dynamic_templates`、`_class`、`bondSecondMarketSort`)被淹没。`configDiffView.ts` 现有 kind 分类和"可能等价"说明文字,但所有行平铺。

### 改法

给每个 diff 行加**等价性判定** `isBenignDefault(row): boolean`:
- 命中 ES 已知默认值规则的 `added` 行(实际有、期望没有,且该属性值等于该字段类型的 ES 默认值)→ 标记「等价噪声」。
- 判定规则来自 ES 6.7.2 默认值,每条带注释说明依据。已知规则**列举**(不猜):text 类型 `norms=true`、`store=false`、`doc_values=true`(text 无 doc_values 除外),`_class` keyword(spring-data-es 注入),`type:object` 等。
- **规则外的一律不判为噪声**(宁可多报,不漏报真差异)。

### UI

diff 表分两区:
- **真差异区**(默认展开):非等价噪声的所有行。
- **等价噪声区**(默认折叠):折叠条显示「N 项已知等价默认值(点击展开)」,展开后仍带原有"可能等价,需人工判断"说明。

### 测试

- `isBenignDefault` 对每条已知规则命中、对真差异(dynamic_templates/_class/bondSecondMarketSort)不命中。
- 变异验证:把某条规则改坏 → 对应断言转红。
- 用你提供的真实 diff 数据(assetShortName 那批 norms/store + 3 条真差异)做端到端:真差异区恰好 3 项,噪声区其余。

---

## #2 向导切页自动弹回

### 问题

`AdhocRebuildView.vue` 的 `onMounted → applyRouteContext()` 每次组件挂载无条件重置 `step=0`,切走再回来就丢失当前步骤。

### 改法

- step 存入 `sessionStorage`(复用项目已有的 `useDraft` 草稿模式)。
- 挂载时优先恢复已存 step;`applyRouteContext` 只在**首次进入或显式带路由参数(如从别处跳转带 index)**时才重置流程。
- 切页返回复原到离开时的步骤。

### 测试

- 挂载→前进到 step 2→卸载→重新挂载,step 仍为 2。
- 带路由参数进入时仍正确重置(不被 sessionStorage 旧值干扰)。

---

## #3 已完成任务可回退

### 问题

step 条 `@click="i < step && (step = i)"` 允许点回退,作业进入终态(SUCCEEDED/DONE/FAILED/ABORTED)后仍可回到前面步骤并操作按钮,历史任务不该可编辑。

### 改法

- 作业进入终态后,step 条**整体锁死不可点**,页面呈现**只读结果视图**:展示该任务的最终信息(状态、目标索引、结果摘要),**无任何可操作按钮**。
- 想再次重建走「新建重建」入口,而非在已完成任务里回退改参数。

### 测试

- 终态任务:step 条点击无效、无操作按钮渲染。
- 进行中任务:回退仍可用(不误伤正常流程)。

---

## 验证

- `npx vue-tsc --noEmit` 0 错。
- `npx vitest run` 不低于当前基线,新增断言全绿且做变异验证。
- playwright 在真页面(basic 8080 或 quotehub 前端)走一遍:降噪折叠、切页复原、终态只读。

## 非目标

- 作业持久化(B 组)。
- 校验器后端 `IndexConfigLinter` 的算法改动(降噪在前端呈现层做,不改后端 diff 计算)。
