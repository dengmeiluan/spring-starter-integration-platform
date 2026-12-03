# scripts/ 索引（自动生成，勿手改）

> 由 `node scripts/build-scripts-index.mjs` 生成；`tests/scriptsIndexContracts.test.ts` 会比对
> 本文件与目录是否一致——**加了脚本没重跑就会红**。说明取自各脚本自己的头注释。

共 **87** 个脚本，其中 **0** 个缺头注释。

| 脚本 | 它回答什么问题 | 前置 |
|---|---|---|
| `audit-alignment.mjs` | 全链路对齐审计器（2026-11-20,用户令「保证全链路对齐布局以及操作体验肉眼视觉感」）。 | Chrome |
| `audit-symmetry.mjs` | 对称/平铺审计器(2026-11-22 波15,用户令「大量元素交互视觉不对齐对称/平铺后不对齐/ | Chrome / 自动起预览站 |
| `build-demo-site.mjs` | 在线演示站构建（2026-11-14） | — |
| `build-design-review-sheet.mjs` | 设计评审图册（零依赖）：把 design-review 的图拼成一张联系表（contact sheet） | — |
| `build-scripts-index.mjs` | 生成 scripts/README.md——把 scripts/ 下的每个脚本的「它回答什么问题」列成一张表。 | —（本脚本生成索引，无前置） |
| `capture-design-review.mjs` | 设计评审取证器（零依赖，CDP 驱动）——把「设计怎么验收」变成可复现的一条命令。 | Chrome |
| `capture-mcp-viewport.mjs` | MCP 面走查取证：五个工作台各一张图 + 一份文字摘要（默认 390×844，可用 --width/--height 换档）。 | Chrome / 自动起预览站 |
| `capture-rule-editor.mjs` | 一次性取证：先注入门户会话（persist key 与 quote-hub 共享），再抓「匹配规则」编辑态。 | — |
| `console-changed.mjs` | 「这次要不要重建 console 产物？」——一句话回答。 | — |
| `dbx-partner-pull.mjs` | 指定机器一键拉取 DBX 生产配置（2026-11-24，零依赖）。 | — |
| `dead-modules-guard.mjs` | 「孤儿模块」守卫：找出没有任何文件 import 它的源码文件。 | — |
| `demo-backend.mjs` | 在线演示站的合成数据层（2026-11-14） | — |
| `design-mock-data.mjs` | 设计验收 mock 数据（三中心全量形状）。 | — |
| `flat-preview.mjs` | 扁平化像素验收预览器（零依赖）。 | — |
| `gen-dark-vars.mjs` | 68 轮主题架构：抓取亮→暗切换的全部 CSS 自定义属性 diff，生成静态暗色覆盖表 | — |
| `lint-guard.mjs` | ESLint 增量守卫：不允许新增 lint 问题。 | — |
| `mcp-production-ban.mjs` | 生产写禁令对抗测试的跨平台入口（2026-11-25）。 | — |
| `predicates.mjs` | 门禁判据（纯函数，可单测自证）。 | — |
| `preflight-ci.mjs` | CI 本地预演（2026-11-14） | Chrome |
| `previewPort.mjs` | 预览站端口的唯一来源（2026-12-02）。 | — |
| `probe-a11y.mjs` | 无障碍普查：六个页面 + MCP 五个工作台，逐项查读屏真正拿到的信息。 | Chrome / 自动起预览站 |
| `probe-find-default.mjs` | 表内查找「默认启用」回归门禁（2026-12-02）。 | — |
| `probe-interactions.mjs` | 操作审计探针（2026-11-19）——静态截图审不出交互，这里真点击/输入/键盘。 | Chrome |
| `probe-jitter-w10.mjs` | 波10 发版前置热修·大屏抖动监测器（用户实报 2026-11-21 22:16：大屏配置中心控件叠压重影+资源中心横滚条反馈环） | Chrome |
| `probe-mcp-buttons.mjs` | MCP 页面「按钮逐个点」探针：列出每个工作台里的按钮，点一下，报告发生了什么。 | Chrome |
| `probe-mcp-consistency.mjs` | 「同一个数在几处出现时是否一致」探针。 | Chrome / 自动起预览站 |
| `probe-mcp-perf.mjs` | MCP 面感知速度探针：首屏、切工作台、排序、过滤各要多久。 | Chrome / 自动起预览站 |
| `probe-production-pipeline.mjs` | 生产「接入链路」页真浏览器探针（2026-11-28）。 | — |
| `probe-toolbar-overlap.mjs` | 波10 热修二批·诊断模式：页面渲染态+JS 错误+工具栏叠压几何一次量齐 | 自动起预览站 |
| `run-tests.mjs` | console 测试运行器：把「会改写源码」的少数测试隔离出来串行跑，其余并行跑。 | — |
| `two-lists-prod.mjs` | 生产「两张清单」导出器（2026-11-28，用户令「给我输出一个完整的连接可达但无法连接上的列表， | — |
| `typecheck-guard.mjs` | 类型检查守卫（增量式）：不允许新增类型错误。 | — |
| `verify-all-elements.mjs` | 全元素视觉审计（2026-11-25，用户令「所有元素都是范围内」）。 | Chrome |
| `verify-breakpoints.mjs` | 断点矩阵：390 / 768 / 1024 / 1440 / 1920 / 2560 六档布局可达性（2026-11-25/26）。 | Chrome / 自动起预览站 |
| `verify-cancel.mjs` | 页面请求可取消门禁（2026-11-24）。 | Chrome / 自动起预览站 |
| `verify-capability-visible.mjs` | 能力可见性验证（2026-11-15） | Chrome |
| `verify-clean-clone.mjs` | 干净 clone 可构建性验证（2026-11-14） | — |
| `verify-click-census.mjs` | 能力点击普查（2026-11-24，用户要求「mock 页面全部板块全部能力可复现点击」）。 | Chrome |
| `verify-cls.mjs` | 加载期布局偏移（CLS）门禁（2026-11-24 v3.20）。 | Chrome / 自动起预览站 |
| `verify-col-resize.mjs` | 列宽拖拽「方向」门禁（2026-11-27 用户实报补装）。 | 自动起预览站 |
| `verify-connections-instances.mjs` | 连接中心「实例聚合」视图真交互验收（2026-11-25）。 | 自动起预览站 |
| `verify-dark-surfaces.mjs` | 暗色面全量扫描（2026-11-25，用户「暗色主题下的问题怎么还没修复完」「全面扫描」）。 | Chrome |
| `verify-dbx-export.mjs` | DBX 一键导入配置导出 · 真实交互门禁（2026-11-24 v3.28）。 | Chrome / 自动起预览站 |
| `verify-dbx-partner-pull.mjs` | 指定机器一键拉取的自证门禁（2026-11-24，零依赖、不出网）。 | — |
| `verify-demo-host.mjs` | 示例宿主端到端验证（2026-11-14） | — |
| `verify-demo-site.mjs` | 演示站无后端渲染守卫（2026-11-14） | Chrome |
| `verify-density.mjs` | 视觉密度审计（2026-11-15） | Chrome |
| `verify-deployed-console.mjs` | 校验「部署出去的 console 产物是否真的是最新」。 | 宿主在跑 |
| `verify-error-state.mjs` | 错误态验证（2026-11-15） | Chrome |
| `verify-fault-matrix.mjs` | 故障形态矩阵验证（2026-11-15） | Chrome |
| `verify-filter-reset.mjs` | 「筛选态常驻清除」跨页门禁（2026-12-03 固化）。 | — |
| `verify-guards-bite.mjs` | 关键守卫的反向验证（2026-11-15） | — |
| `verify-host-full.mjs` | 真机复验整条链：判断要不要重建 → 重建 → 起宿主 → 五道校验 → 收摊。 | 宿主在跑 |
| `verify-host-height.mjs` | 宿主内高可达性核查（零依赖，CDP 驱动）。 | Chrome |
| `verify-host-mcp-actions.mjs` | 宿主 MCP 全动作巡检（2026-11-27）：把 tools/list 声明的每个 action 都真实调用一次， | 宿主在跑 |
| `verify-host-mcp-cancel.mjs` | 宿主 MCP「可取消 + 异步续传」真机验收（2026-11-24）。 | 宿主在跑 |
| `verify-host-mcp-closure.mjs` | 宿主（quotehub）内「基础设施 MCP 能力闭环」验收（2026-11-24）。 | 宿主在跑 |
| `verify-host-session-gate.mjs` | 宿主会话闸门的端到端校验：故意用无效 token，验证「错误路径是否诚实」。 | Chrome / 宿主在跑 |
| `verify-host-testdata.mjs` | 宿主 MCP「测试数据面能力」真机门禁（2026-11-24）。 | 宿主在跑 |
| `verify-host.mjs` | 宿主真机复验一条命令：产物指纹 + 会话闸门。 | 宿主在跑 |
| `verify-jitter-stability.mjs` | 全站抖动稳定性门禁（2026-11-23 v3.3）。 | Chrome |
| `verify-keyboard-targets.mjs` | 键盘与目标尺寸审计（2026-11-25，WCAG 2.1.1 / 2.4.3 / 2.4.7 / 2.5.8）。 | Chrome |
| `verify-link-edit.mjs` | 平台链接「编辑保存」全链（2026-11-25，用户要求「全部板块全部能力可复现点击」）。 | Chrome |
| `verify-live-child-table.mjs` | 实时卡子表真机门禁（2026-12-02 截图实报）： | 自动起预览站 |
| `verify-load-budget.mjs` | 2 秒体验预算（2026-11-23 用户硬指标）： | Chrome |
| `verify-mcp-export-token.mjs` | MCP 面板「生产导出令牌」真交互门禁（2026-11-24）。 | Chrome / 自动起预览站 |
| `verify-narrow-table.mjs` | 390 窄档表格与抽屉的真实可达性（2026-11-25）。 | Chrome / 自动起预览站 |
| `verify-original-goal.mjs` | 目标自检：逐条核验原始需求的证据（只读，不改任何文件）。 | — |
| `verify-pages-render.mjs` | 页面真能渲染守卫（2026-11-14） | Chrome / 自动起预览站 |
| `verify-prefs-persist.mjs` | 「可设置」持久化门禁（2026-11-24 v3.17）。 | Chrome |
| `verify-production-pages.mjs` | 生产（或任意已部署宿主）控制台的真实浏览器 2s 门禁（2026-11-27）。 | 宿主在跑 |
| `verify-quotehub-embed.mjs` | quotehub 嵌入体验验收（2026-11-23 v3.2）。 | Chrome |
| `verify-reachability-bite.mjs` | 可达性守卫的破坏自检：guardsBite.test.ts 只能跑 node 测试文件， | — |
| `verify-reachability.mjs` | 可达性检查的自包含入口：自己起预览站 + 自己起 headless Chrome，跑完再收拾干净。 | Chrome / 自动起预览站 |
| `verify-readme-runnable.mjs` | README 可执行性验证（2026-11-14） | — |
| `verify-readout-consistency.mjs` | 读数面一致性验证（2026-11-15 初版；2026-11-24 按现行 IA 重定口径） | Chrome |
| `verify-reduce-motion.mjs` | 「减少动效」弹层可达性门禁（2026-11-25）。 | Chrome / 自动起预览站 |
| `verify-reflow-zoom.mjs` | 重排与文本缩放审计（2026-11-25，WCAG 1.4.10 Reflow / 1.4.4 Resize Text）。 | Chrome |
| `verify-session-gate-uniform.mjs` | 「无会话」时 7 个 tab 必须一致地给出会话门，而不是停在骨架屏（2026-11-28）。 | — |
| `verify-sources-filter.mjs` | 「接入与规则」目录快速筛选门禁（2026-12-02 产品体验批的可复跑验证，2026-12-03 固化）。 | — |
| `verify-stale-response-guard.mjs` | 审计页陈旧响应串号门禁（2026-11-24）。 | Chrome / 自动起预览站 |
| `verify-table-consistency.mjs` | 跨页表格一致性门禁（2026-11-27 终审判据，用户两次追问「这类表格为什么没审视到」）。 | 自动起预览站 |
| `verify-table-scroll.mjs` | 列表页滚动/粘性表头/分页可见/选择框皮肤 门禁（2026-11-27 用户实报补装）。 | 自动起预览站 |
| `verify-theme-contrast.mjs` | 主题对比度审计（2026-11-25，用户令「务必保证主题色完全符合人类视觉」）。 | Chrome |
| `verify-typography.mjs` | 字体家族与数字对齐审计（2026-11-15） | Chrome |
| `verify-verify-cancel.mjs` | 资源校验（verify）可取消门禁（2026-11-25）。 | Chrome / 自动起预览站 |
| `verify-visual-quality.mjs` | 视觉质量全量审计（2026-11-15） | Chrome |

## 常见场景该跑哪个

| 场景 | 命令 |
|---|---|
| 提交前 | `npm test`（契约 + 元守卫 + 破坏自检） |
| 只改样式/布局 | `npm run verify:reachability`（四档 × 十二路由 × 五项，自带预览与 Chrome） |
| 要确认可达性守卫自己还活着 | `npm run verify:reachability:bite`（约 6 分钟） |
| 部署到宿主后 | `npm run verify:host -- --base http://127.0.0.1:7788/quotehub` |
| 只想确认宿主供出的是最新产物 | `npm run verify:deployed -- --port 7788 --context /quotehub` |
| 想看真实渲染效果 | `npm run preview` 后开 `http://127.0.0.1:8899/index.html#/mcp` |
