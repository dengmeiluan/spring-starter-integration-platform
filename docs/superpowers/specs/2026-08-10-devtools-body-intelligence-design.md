# ES Console DevTools 请求体智能与响应阅读体验设计（2026-08-10）

> 目标：**DevTools/Rest 域体验拉满**——写请求体有 Kibana 级语义补全（`_settings` 出设置键且带中文说明，
> 这一点超过 Kibana），读响应有 IDE 级折叠/搜索/着色。
> 形态原则（用户裁定）：**体验对标 Kibana，形态一动不动**——三段式（method+path+body）、tab 结构、
> G7 守卫、EndpointPathInput、历史/收藏/localStorage 全部零触碰。
> 定位：smart-assist（2026-08-09 spec）的 DevTools 域延伸波段，并入 2.4.0.RELEASE 一同发布
> （该版本已收口未 deploy）。

## 1. 现状差距核查（2026-08-10 实证）

| # | 差距 | 实证 |
|---|---|---|
| G1 | DevTools body 是裸 textarea：无高亮/补全/折叠/行号 | `DevToolsView.vue` L50 |
| G2 | Rest body 已是 Monaco 但未接 dslAssist（W4 资产未渗透到此） | `RestView.vue` L32 |
| G3 | body 补全无端点语义：`_search` 该出 query DSL、`_settings` 该出设置键（W1 SETTINGS_CATALOG 资产闲置）、`_mapping` 该出类型枚举、`_bulk` NDJSON 不该补 | dslCompletionContext 仅 search 三档 |
| G4 | 响应区裸 pre：大 JSON 无折叠、无 Ctrl+F、无着色 | `DevToolsView.vue` L82 |

已有不重复建设：多 tab + 每 tab 独立历史（50 条）+ 收藏 + quickRun 起步 + method 联动 +
body 骨架 + 格式化/压缩/curl 复制（W3 已交付）。**请求组织维度已被 tab/收藏/历史覆盖**。

## 2. 关键决策

- **D1 形态不动原则**：不改信息架构。tab 数据结构 `{method,path,body,...}` 不变；
  `devxThreeState.spec.ts`（G7 A1/F1 守卫）零改动全绿为硬门；EndpointPathInput 保留不动。
- **D2 明确砍项（backlog 登记，本轮不做）**：
  ① Kibana 式单编辑器多请求块——请求组织已由多 tab+收藏+历史覆盖，换轨需推翻三段式/tab 结构
  /G7 用例改写，形式对标而非体验对标，否决；
  ② 请求间变量（`{{var}}`）——Kibana 无此特性（Postman 借来），YAGNI。
- **D3 body Monaco 化**：DevTools textarea → MonacoEditor（T14 SearchTemplates 同款换装路径）；
  两视图 Monaco 统一接 dslAssist，字段来自当前索引 `useIndexFields`（W1 资产）。
- **D4 bodyKind 端点语义分级**：新增纯函数 `bodyKindForPath(path)` → 四档：
  `search`（`_search/_count/_validate/_explain/_update_by_query/_delete_by_query` 族+自由路径默认）
  / `settings`（`_settings` 端点）/ `mapping`（`_mapping` 及建索引端点 mappings 位不区分，统一档）
  / `none`（`_bulk` NDJSON）。判定基于当前选中端点 curEp.path；无 curEp 的自由手输 path 同样过此函数。
- **D5 档数据源**：settings 档复用 `SETTINGS_CATALOG`（W1 资产，≥25 条带中文说明作 detail）；
  mapping 档静态类型枚举（keyword/text/long/integer/double/date/boolean/object/nested/ip 等）
  + `properties` 骨架 snippet。均为前端静态目录（延续 0809 spec D3 静态目录决策）。
- **D6 响应区升级**：pre → 只读 MonacoEditor（readOnly props 已存在则复用，没有则增量），
  json 语言着色 + 折叠 + Ctrl+F；非 JSON 响应按 plaintext 渲染不炸；加「复制响应」按钮。
- **D7 curl 导入**：新纯函数 `parseCurl(text)` → `{method,path,body}`；DevTools 加「从 curl 导入」
  按钮（读取剪贴板或弹层粘贴），解析失败 notify warning 且不动现有内容（迁移用户高频动作）。
- **D8 零降级**：补全空列表不炸（字段目录空/bodyKind none/Monaco chunk 失败）；补全不打断输入流；
  三态契约延续（err 不伪装空态）。
- **D9 发布形态**：W6 波段完成后与 2.4.0.RELEASE 一起发布——重跑质量门 + 真机三域验收
  （查询/索引/DevTools）+ ux-audit 复扫重落基线（DevTools/Rest DOM 变化需人工核截图）后 deploy。

## 3. 架构与组件

```
utils/dslCompletionContext.ts        ← 扩展：bodyKindForPath(path) 纯函数 + settings/mapping 档 suggestions
utils/indexSettingsCatalog.ts（W1 既有）← settings 档数据源（import 复用，不复制）
components/MonacoEditor.vue          ← dslAssist 契约扩展：{ fields: () => FieldItem[]; bodyKind?: () => BodyKind }
utils/curlParse.ts                   ← 新建：curl 命令 → {method,path,body} 纯函数
views/DevToolsView.vue               ← 换装：textarea→MonacoEditor；pre→只读 MonacoEditor；+curl 导入/复制响应
views/RestView.vue                   ← 接线：MonacoEditor 补 :dsl-assist
```

### 3.1 dslCompletionContext 扩展（纯函数层）
- `export type BodyKind = 'search' | 'settings' | 'mapping' | 'none'`
- `bodyKindForPath(path: string): BodyKind`——去 query string、大小写不敏感、含槽位 `{index}` 容忍：
  含 `_bulk`→none；含 `_settings`→settings；含 `_mapping`→mapping；
  含 `_search|_count|_validate|_explain|_update_by_query|_delete_by_query`→search；其余默认 search。
- settings 档 suggestions：从 SETTINGS_CATALOG 映射 `{label: key, detail: 中文说明, insertText}`。
- mapping 档：`MAPPING_TYPES` 静态数组 + `properties` snippet（`"properties": { "${1:field}": { "type": "${2:keyword}" } }`）。

### 3.2 MonacoEditor 契约扩展
- `dslAssist` 现状（W4）：`{ fields: () => {path,type}[] }`，provider 按 dslContext 三档出项。
- 扩展：`bodyKind?: () => BodyKind`（缺省 `'search'`）。provider 触发时先取 bodyKind：
  `none`→空列表；`search`→现状三档；`settings`→键位出 settings 档（值位不出）；
  `mapping`→properties/类型枚举。settings/mapping 档的键位判定复用 dslContext 的 root/query-type
  框架不适用——这两档文档结构浅，直接按「串内键位」出档内全量（filterText 前缀过滤交给 Monaco）。
- 沿用 W4 已实证纪律：range 覆盖闭合串、insertText 自带引号、filterText='"'+label、sortText '!' 前缀。

### 3.3 DevToolsView 换装
- body 区：`<textarea v-model="cur.body">` → `<MonacoEditor v-model="cur.body" height="220px" :dsl-assist="dslAssist" />`；
  `dslAssist` 为 setup 级常量对象（`{ fields: () => fields.value, bodyKind: () => bodyKind.value }`——
  T14 陷阱：模板内联字面量会被 proxyRefs 解包，必须 setup 级常量）。
- format/minify/insertBody/清空按钮继续操作 `cur.body` 字符串——MonacoEditor 受控 v-model 已实证兼容。
- 响应区：`<pre>{{ cur.result }}</pre>` → `<MonacoEditor :model-value="cur.result" readOnly 形态>`；
  非 JSON 自动落 plaintext。工具行加「复制响应」（copyText(cur.result)）。
- 「从 curl 导入」按钮：弹层粘贴 curl 文本 → parseCurl → 回填 cur.method/cur.path/cur.body。
- fields 来源：`useIndexFields(store.currentIndex)`——DevTools 无索引选择器时以 store 当前索引为准；
  无当前索引则 fields 返回空数组（search 档字段位退化为不出字段，root/query-type 档不受影响）。

### 3.4 RestView 接线
- 既有 `<MonacoEditor v-model="body" height="180px" />` 补 `:dsl-assist`（同 3.3 形态，
  bodyKind 由 path 经 bodyKindForPath 派生）。

## 4. 错误处理与零降级

| 场景 | 行为 |
|---|---|
| 字段目录拉取失败/为空 | search 档字段位不出项；root/query-type 档不受影响；不提示不阻塞（W4 既定语义） |
| bodyKind=none（_bulk） | provider 返回空列表；Monaco 编辑行为不变 |
| body 非 JSON（NDJSON/半截） | dslContext 非严格扫描兜底（W4 既定）；不报错 |
| curl 解析失败 | notify warning「无法识别的 curl 命令」，cur.* 不动 |
| 响应非 JSON | 只读 Monaco 以 plaintext 渲染；JSON 则以 json 渲染（ Monaco 语言按内容侦测一次即可） |
| Monaco chunk 加载失败 | 沿用 W4 chunk 预加载 + 既有兜底；不新增形态 |

## 5. 测试策略

- **bodyKindForPath 契约**：四档归类（含 `{index}` 槽位、query string、大小写、未知路径默认 search）。
- **settings/mapping 档契约**：settings 档条数≥25 且每条带 detail；mapping 档含 properties snippet 与核心类型。
- **MonacoEditor stub 穿透**：bodyKind settings/mapping/none 三态出项正确；既有 18 条 monacoDslAssist 用例零改动全绿。
- **curlParse 契约**：`-X/-d/-H/--compressed`/单双引号/多行续行（`\` 与 `^`）/url 含 query/无 body GET。
- **DevToolsView 渗透**：textarea 消失、Monaco 在位、format/minify/insertBody/清空按钮功能不变、
  curl 导入回填、响应只读 Monaco 渲染+复制；**G7 devxThreeState 零改动全绿（硬门）**。
- **e2e r112 真机专项**：DevTools body 内键位出 search 补全、`_settings` 端点出设置键、
  响应折叠可用、curl 导入链路；r110/r111 全量回归。

## 6. 验收（并入发布前总验收，Task 4 执行）

1. console 四件套全绿（vitest / vue-tsc / build / audit-three-state）。
2. 真机 7789：r110（31）+ r111（5）+ r112 新增断言全 PASS。
3. ux-audit 复扫：errors 0 / overflowX 0；DevTools/Rest 页 DOM 变化人工核截图后重落基线。
4. 核字节：BOOT-INF=0、console 资产在位；qh fat jar 嵌套 2.4.0 唯一版本。
5. 用户确认后 `mvn clean deploy`。

## 7. 范围外（backlog 登记）

- Kibana 式单编辑器多请求块形态（D2①：tab/收藏/历史已覆盖请求组织，未来若用户提出明确诉求再评估）。
- 请求间变量 `{{var}}`（D2②：YAGNI，Kibana 亦无）。
- 响应 diff/对比、响应 JSON path 查询。
- Rest 视图 curl 导入（DevTools 先行；Rest 定位快速单发，导入诉求弱）。

## 8. 风险与开放点

- **响应区 Monaco 只读形态**：MonacoEditor 是否已有 readOnly/options props 待实施时核实；若无，
  增量加 `readonly?: boolean`（Monaco 原生 `readOnly: true` + `minimap: off` + `folding: on`），
  不加新语言侦测复杂度——json 解析成功用 json，失败用 plaintext。
- **DevTools 无索引上下文**：fields 取 store 当前索引；选中带 `{index}` 槽位端点并插值后，
  字段目录仍以 store 当前索引为准（不随插值索引切换——避免多源字段目录漂移，登记为已知简化）。
- **G7 硬门**：devxThreeState.spec.ts 任何断言不得修改语义；textarea→Monaco 后若有 DOM 选择器
  断言（如 `.dt-body-area`）需实施时核实并优先保留 class 名以减少用例扰动。
```
