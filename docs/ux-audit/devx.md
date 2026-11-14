# devx 组布局与三态审计清单（2026-08-09）

> 方式：静态复扫（RestView/DevToolsView/PainlessLabView 逐文件全量通读 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对 + 后端契约核对 EsIndexAdmin.raw/painlessExecute/listStoredScripts/putStoredScript/deleteStoredScript 与 InternalEsIndexRebuildController cluster/raw、cluster/painless/execute、cluster/scripts/*）。
> 检查单：DESIGN_SPEC §9 七条 + §9.3 断点 + §9.5 省略可达 + 三态契约（loading → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G7 `cdaf946`（fix(console): ux round II devx group fixes (A1/A2 keyboard-path re-entry guards) + breakpoint normalization——A1/A2：DevTools run/RestView doSend 键盘路径重入守卫；B1：PainlessLab 断点 1000→1100 归一 + 过期注释修正；B2/B3：已存储脚本列表 loading 初值 + err mini-bar 独立顶置并存；C1-C6：in-flight 占位/显式重试/pending 文案/§9.5 title/间距 token 化；vitest 62 文件 1037 用例全绿（新增 devxThreeState.spec 18 用例）、vue-tsc 绿、build 绿）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。

## 概况

- 3 文件分级：**A 2 / B 3 / C 6 / D 1**（D = RestView/DevToolsView Monaco 断点核对结论）。
- **A 级一组两例：键盘路径绕过 :disabled 的重入**（教训 7 计划点名评估项命中）。RestView path 输入框 `@keydown.enter` 与 DevToolsView path 输入框 `@keydown.ctrl.enter` 两条快捷键路径均不受按钮 `:disabled` 约束，而 `doSend()`/`run()` 函数体无 pending 守卫——in-flight 期间连按即并发重发（DevTools 可重复提交 POST/PUT/DELETE 写请求，且 DevTools 全程无确认门，见下轮登记）。与 G6 观察项 TemplatesView Ctrl+S 同构，本组两例一并修。
- **计划点名断点 1 处归一 1100**（B1）：PainlessLabView `@media (max-width: 1000px)` 断点内规则为 `.pl-body` 双栏 grid → 单栏堆叠语义，§9.3 口径取 1100；L233 注释「断点同 theme.css:584 的 R66」已过期（theme.css 现无任何 1000px @media，全站仅剩 900 紧凑微调档与 prefers-reduced-motion），已改写指向 §9.3 双档标准——与 G6 ConfigDriftView 注释修正同构。
- **PainlessLabView 已存储脚本列表三态补全**（B2/B3）：onMounted 自动拉取但无 loading 态（首帧闪「暂无存储脚本」假空态，G6 B5 同构）；storedErr 分支与列表互斥——有旧列表刷新失败时整列被错误块顶掉不并存（教训 1 并存口径）。修复后该辅助源具备 加载文案 / err+重试 / 空态 / 列表 四态且并存关系正确。
- **G8 移出启发式达标**：RestView/DevToolsView 失败态原本只有内联错误展示、无显式「重试」信号（重跑即重试的豁免口径在移出名单后过不了启发式 `/重试/`）。各补一个显式重试按钮（RestView 重试走 `send()` 确认门不绕过——PUT/DELETE 重试重开危险确认；DevTools 重试重跑 `run()` 受 busy 守卫）。PainlessLabView 已有「重试」。三视图至此均具 重试 + 空态信号；RestView/DevToolsView **达标待 G8 移出**（本组不动名单，两处名单同步收缩留 G8），PainlessLabView 本就不在册、无册可移。
- **白名单裁定（G7 spec 复审修正：PainlessLabView 不在册）**：RestView/DevToolsView 两视图在 MANUAL_WORKBENCH（audit-three-state.mjs L19-27 与 threeStateContract.spec.ts L25-33 两处一致）；**PainlessLabView 不在任何名单（WHITELIST 也没有）——自始靠启发式正向守护**（修复前即有「重试」字样 + `pl-empty-mini` 命中空态正则），无册可移（与 G3 XmigateView 同型）。分类判定：RestView 无任何 onMounted 远程拉取（纯手动触发）成立；DevToolsView onMounted 仅 localStorage 标签恢复 + sessionStorage 预填消费（无远程拉取，prefill run 属用户行为延续）成立；PainlessLabView onMounted 无条件拉取「已存储脚本」**辅助列表**、主流程（试跑/保存/删除/注入）全手动——若当初在册，豁免理由与 AnalyzeView「onMounted 仅预热辅助数据」同构可成立，但实际未列入、启发式已正向守护，B2/B3 修复后该辅助源三态完整更稳。RestView/DevToolsView 按 G7 口径达标待 G8 移出。
- 路由核对：router.ts NAV_ITEMS devx 组 L52-54（/rest、/devtools、/painless-lab）+ routes L114/L144/L148 三页均在册；SideNav 消费同一份 NAV_GROUPS/NAV_ITEMS，图标 Zap/TerminalSquare/FlaskConical 均在 icons 表；`/painless-lab` minVer 6.3 降级徽标（router.ts L54）为既有设计，不动。无缺口。
- 后端契约核对（教训 6）：`POST /cluster/raw` → `{status:int, body:string}`（RestView 消费 resp.status/resp.body 吻合；body 恒 string，respParsed 走 parseJsonSafe 保真链路正确）；`POST /cluster/painless/execute` → 正常 Map 或降级形态 `{available:false, reason, hint}`（视图分支消费吻合）；`GET /cluster/scripts` → `{scripts:{id:{lang,source}}, count}`（视图 Object.entries 消费吻合）；`PUT/DELETE /_scripts/{id}` → performJson 透传。四接口消费形态与后端实际返回一一吻合，无契约型 A 级。

## A 级（全部已修，批 G7）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| A1 | DevToolsView | `run()` 无 busy 守卫——Ctrl+Enter 键盘路径绕过按钮 `:disabled`，in-flight 期间连按并发重发（可重复提交写请求；G6 观察项 TemplatesView Ctrl+S 同构，计划点名评估） | `run()` 头部 `if (!cur.value \|\| cur.value.busy) return;` 守卫（按钮 :disabled 管点击路径，守卫管键盘路径） | ☑ |
| A2 | RestView | `doSend()` 无 sending 守卫——path 输入框 Enter 路径绕过发送按钮 `:disabled`，in-flight 期间回车并发重发（POST 写请求可重复提交） | `doSend()` 头部 `if (sending.value) return;` 守卫（send() 校验/确认门逻辑不变，守卫落在执行体） | ☑ |

## B 级（全部已修，批 G7）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | PainlessLabView | **断点 1000 → 归一 1100（计划点名）**：断点内规则为 `.pl-body` 双栏→单栏堆叠语义；L233 注释「断点同 theme.css:584 的 R66（iframe 可用宽 ~866px）」已过期——theme.css 现无任何 1000px @media（R66 已收口 900） | `@media (max-width: 1100px)` 堆叠 + 注释改写指向 §9.3 双档标准（G6 ConfigDriftView B6 同构） | ☑ |
| B2 | PainlessLabView | `loadStored` 无 loading 态——onMounted 自动拉取期间首帧闪「暂无存储脚本」假空态（G6 B5 同构） | `storedLoading = ref(true)` + 独立加载分支「正在拉取已存储脚本…」（`.pl-load-mini`，不挂空态家族类名）+ try/finally 复位 + 成功清 err 位（教训 3 口径） | ☑ |
| B3 | PainlessLabView | storedErr 分支与列表互斥——有旧列表刷新失败时错误块顶掉整列，旧数据不可见（教训 1 并存口径轻量同构）；err 分支内联 `style="color:var(--err)"` | err mini-bar 独立顶置（`.pl-err-mini` 收编内联色 + flex 纵排 + 重试 `:disabled="storedLoading"` 防重入）+ 空态加 `!storedErr` 守卫 + 有旧列表时 err 与列表并存 | ☑ |

## C 级（6 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | RestView / DevToolsView | in-flight 期间闪引导空态（§9.6 四态位置）：RestView 发送中 resp 清空后落回「输入任意 ES REST path…」引导区；DevTools 执行中 result 清空后落回 EmptyState | RestView 响应卡 `v-if` 纳入 sending + 「发送中，等待集群响应…」占位（`.rt-waiting`）；DevTools `v-else-if="cur.busy"`「执行中，等待集群响应…」占位（`.dt-waiting`）；RestView 顺带修 doSend 不重置 elapsed 导致的旧耗时残留 | ☑ |
| C2 | RestView | 失败态无显式「重试」信号（G8 移出启发式 `/重试/` 不达）；错误时搜索/JQ/复制动作群仍可用——复制会得到字符串 `"null"` 且 toast「已复制响应」误导 | 响应条加「重试」按钮（走 `send()`：PUT/DELETE 重试重开危险确认，确认门不绕过）+ 搜索/JQ/复制簇 `v-if="resp"` 收敛（respErr 时只剩 pill + 重试） | ☑ |
| C3 | DevToolsView | 失败态无显式「重试」信号（同 C2 口径） | dt-actions 加「重试」按钮（`v-if="cur.result && !cur.ok"`，重跑 `run()` 受 busy 守卫 + `:disabled="cur.busy"`） | ☑ |
| C4 | DevToolsView / PainlessLabView | 写/执行操作 pending 文案缺失（教训 7 组内口径）：DevTools Run 仅 disabled 无 in-flight 文案；PainlessLab 试跑同款；PainlessLab `save()` 无防重入（可双击重发 PUT /_scripts/{id}） | Run/试跑 busy 时「执行中…」；save 加 `saving` 位（守卫 + `:disabled` + 「保存中…」+ finally 复位）；deleteStored 既有 critical+guardText 确认门核对通过不动 | ☑ |
| C5 | 三视图 | 省略无 `:title` 全名可达（§9.5）：RestView `.rt-hist-path`（三件套齐缺 title）；DevTools `.dt-hist-p`（三件套与 min-width:0 全缺，长 path 溢出历史行，S3）；PainlessLab `.pl-stored-id`（三件套齐缺 title） | 三处补 `:title`；`.dt-hist-p` 补 `min-width:0` + 省略三件套 | ☑ |
| C6 | 三视图 | 区块级散写 px（S1）：页级 padding 8px 10px、卡 padding 12px 14px / 10px 14px、区块 gap/margin 10px、`.pl-empty` padding 30px 等；RestView 引导空态行内 `padding-top:24px`（与全局 .empty 34px 双轨） | 落梯 token 化（10→12、14→16、8→--sp-2、30→32 等，同 G6 映射口径）；行内 style 收编 scoped 类（`.rt-req`/`.rt-hist-btn`/`.rt-body-wrap`/`.rt-resp-scroll`/`.rt-err-pre`/`.pl-mt`/`.pl-params-src`）；RestView 空态删行内 padding 走全局 .empty；控件内 padding、chip/tab/历史行级密排与亚阶梯不动 | ☑ |

## D 级

| # | 文件 | 复核结论 | 状态 |
|---|------|------|------|
| D1 | RestView / DevToolsView | **Monaco 断点内表现核对（计划线索）结论：无需修法**——RestView Monaco `height="180px"` prop 直写 host 行内 style，无百分比高度链，页面 `.rt` 为流式 flex 列无定高，断点内不存在 AnalyzeView/TemplatesView 式塌陷前提（其父高链 indefinite 只在页面定高 + host calc(100%) 时出现）；DevToolsView 实为 textarea 页（请求体为 `.dt-body-area`，全文件无 MonacoEditor 引用）——计划线索「两页均为 Monaco 编辑器页」对 DevTools 已过期。两页均无 @media 规则，无断点可归一 | ☑ |

## 核销与裁定

- **RestView respErr / DevTools result / PainlessLab run 结果的错误全文直显**：三者为「请求/脚本执行」写链路性质，沿用 G5 Bulk 批 12b 裁定（写链路错误面板全文直显不过 friendlyEsError）；PainlessLab storedErr 为读链路，既有代码已 `friendlyEsError` 收敛——分野口径与 G5/G6 一致，未混。
- **RestView 重试走 `send()` 而非 `doSend()`**：GET/POST/HEAD 直发，PUT/DELETE 重开危险确认 modal——重试不绕过确认门（教训 7 口径）；首次经确认、重试再确认属可接受冗余（危险方法重试代价远高于一次点击）。DevTools/PainlessLab 重试均为读性质重跑（run 重放请求体已在表单内、loadStored 只读 cluster state），无确认门问题。
- **RestView 发送按钮既有「发送中…」+ :disabled**（发送中 pending 文案本已达标），A2 只补函数体守卫；DevTools Run/PainlessLab 试跑/保存的 pending 文案补在 C4。
- **PainlessLab 加载分支类名 `.pl-load-mini`**：不挂 empty 命名家族（emptyStatePadding.spec 的 ConfigDriftView 条款精神——进行态与空态视觉可分），样式与 `.pl-empty-mini` 同值但语义独立。
- **err mini-bar 未套用全局 `.err-bar`**：`.pl-stored-list` 是 260px 窄列内嵌迷你区，全局 err-bar（12.5px 字号 + 横排 + margin-bottom）为页面级容器设计；迷你区沿用既有 `.pl-empty-mini` 形态补 err 语义色，与 G6「卡内边距补丁非双轨」同口径——若下轮裁定应统一，登记为观察项。
- **RestView 响应区 `max-height:calc(100vh - 330px)` 视口魔数**：既有设计（R 轮标定），行内收编 `.rt-resp-scroll` 仅归拢不改值；330px 减载在嵌入 iframe 场景是否仍合适登记下轮观察。

## 下轮登记

- **DevToolsView 危险方法无确认门**：DevTools 任意 method（含 PUT/DELETE）点击/Ctrl+Enter 即执行，与 RestView 的 PUT/DELETE ConfirmModal 危险确认语义不一致——Kibana 风格控制台本不设确认，是否对齐属产品决策（对齐则 DevTools 需引入方法级确认门），本组不突进。
- **RestView/DevToolsView 达标待 G8 移出 MANUAL_WORKBENCH**：修复后两页均具「重试」+ 空态信号，过启发式；按 G7 口径本组不动名单，G8 统一收缩批处理（两处名单同步：audit-three-state.mjs + threeStateContract.spec.ts）。PainlessLabView 不在册、无册可移（启发式正向守护中，G7 spec 复审坐实）。
- **DevTools 结果区展示 `api.raw` 包装整体 JSON**（G7 复审观察项，存量）：`JSON.stringify({status, body})` 带转义双层包装，用户看到的不是裸 body；RestView 正确解构 `resp.status/resp.body`。下轮对齐 RestView 口径（解构展示 body，status 走徽标），成功用例同步补结果区内容断言。
- **RestView 响应区 330px 视口减载观察项**（见核销末节）。
- **PainlessLab 迷你 err 条与全局 .err-bar 形态分野观察项**（见核销第五节）。
- **AnalyzeView.vue L294 注释仍写「复用 IlmView/TemplatesView 既有的 1000px」**（其断点已是 1100，search 组文件、本组通读范围外）——quality.md 已登记，此处仅交叉确认仍在。
