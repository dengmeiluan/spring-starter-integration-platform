# 质量清单（可执行）

> 这份清单是 [DESIGN-SYSTEM.md](./DESIGN-SYSTEM.md) 里 20 余条结论的**可执行索引**：
> 每一项都指向一个真实存在、能跑的检查。写它的原因很直接——结论散在长文档里，
> 只有作者会去翻；而新人和未来的我需要的是一条命令。
>
> **本文件的"守卫路径"列由 `console/tests/qualityChecklist.test.ts` 校验**：
> 路径不存在、或清单条目数缩水，测试就红。所以这份清单不会悄悄过期。
> 当前 starter 构建基线为 Java 21 / Spring Boot 3.4.13；Maven 命令需在 starter 目录执行。

## A. 每次提交前（本地，几十秒）

| 项 | 判据 | 运行方式 | 守卫路径 |
|---|---|---|---|
| 类型零错 | `tsc --noEmit` 无 error | `npm run typecheck:guard` | `console/scripts/typecheck-guard.mjs` |
| 全量契约 | 全部用例通过 | `npm run test` | `console/scripts/run-tests.mjs` |
| 无死模块 | 没有无人引用的模块 | `npm run dead-modules:guard` | `console/scripts/dead-modules-guard.mjs` |
| lint 基线 | 不高于 `eslint-baseline.json` | `npm run lint:guard` | `console/scripts/lint-guard.mjs` |

## B. 视觉与可读性

| 项 | 判据 | 守卫路径 |
|---|---|---|
| 间距只用标尺值（离标尺 ≤ 2 处受控例外） | 新增离标尺值即红 | `console/tests/spacingScale.test.ts` |
| 字号一律走令牌（裸 px 只允许 `-icon` 规则） | 非图标规则出现裸 px 即红 | `console/tests/typographyScale.test.ts` |
| 样式总行数不增 | 超基线+余量即红 | `console/tests/cssStructure.test.ts` |
| 设计令牌一致 | 颜色/圆角/动效走 token | `console/tests/designTokenContracts.test.ts` |
| 对比度按"面"成立（浅色/深色分别验） | 每个可应用面达标 | `console/tests/tokenContrastSurfaces.test.ts` |

## C. 交互完整性

| 项 | 判据 | 守卫路径 |
|---|---|---|
| 空状态必须给出口 | 空状态含清除/重试类动作 | `console/tests/connectionsPageContract.test.ts` |
| 状态筛选值域来自枚举 | 不得退回"数据里出现过的值" | `console/tests/connectivityFilterOptions.test.ts` |
| 表格区域布局约束（不写 `scroll.y` 等） | flex 链，分页器不被挤 | `console/tests/connectionTableRegionContract.test.ts` |
| 每条守卫都要"能咬" | 删掉被守护物必须变红 | `console/tests/guardsBite.test.ts` |
| MCP 生产写硬禁 | 生产写动作被拒 | `console/tests/mcpProductionBanBites.test.ts` |
| 布局偏移（CLS） | 加载期六页×两档 + 交互期五例×两档（开抽屉×2/切页签/选工具/开合），CLS ≤ 0.1；负控自证会咬（0.006→0.363） | `console/scripts/verify-cls.mjs` |
| 几何不抖动 | 静态稳定 / 尺寸往返 / 交互不推挤，三类零容忍 | `console/scripts/verify-jitter-stability.mjs` |
| 页面与交互 ≤ 2s | 29 项（含各页详情与下一步交互）全部 ≤ 2000ms | `console/scripts/verify-load-budget.mjs` |
| 列宽拖拽方向 + 键盘 | 主表 5 面（抽屉子表/定义表/导出表另见 detailPanelResizeContract + layoutElasticity 契约）：真拖 +60（目标 +≥15 / 右邻 −≥15 / 左邻 ±≤2 / 总宽 ±≤3 / 其余列 0）；键盘 ←/→ +8、Shift +24、Home 复位到初始、aria 与实际宽一致（`--self-test` 对「左缩右不动」「整表等宽化」两种缺陷形状必须判红） | `console/scripts/verify-col-resize.mjs` |
| 可排序表头普查 | 源码派生**全部** `sorter:` 列（含接入链路页）：统一 caret / 三态（含默认序）/ 单源文案，缺一即红；名单外新表直接红 | `console/tests/headerSortCensus.test.ts` |
| 跨页表格一致性（渲染） | 7 路由 ×（antd 表 + 自定义网格表头）：12/600/secondary/40/0.02、统一 caret + aria-sort 唯一、行内动作 ≤30、预设色 Tag 0（`--self-test` 对旧形态判红） | `console/scripts/verify-table-consistency.mjs` |
| 列表页滚动/粘性表头/分页可见 | 7 路由 × 两档视口（含 606 宿主 iframe 实高）：面板不静默裁切（可滚或表区内部滚动）、分页器在视口内、滚动 300px 后表头仍钉顶且不透明可命中；勾选后勾号仍在且命中盒 ≥24（`--self-test` 对「relative 滚走/透明底/黑块勾选」判红） | `console/scripts/verify-table-scroll.mjs` |
| 「可设置」改了真生效且刷新还在 | 22 条：密度三档 / 列显隐 / 列宽真实拖拽 / 资源中心密度 / 两处折叠状态，含可逆 | `console/scripts/verify-prefs-persist.mjs` |
| 不挤（密度审计） | 间距中位数 ≥ 4px、过密占比 ≤ 55% | `console/scripts/verify-density.mjs` |
| 关键能力可见 | 工具名/生产写禁令在页面上可见，键盘焦点有视觉反馈 | `console/scripts/verify-capability-visible.mjs` |
| DBX 一键导入配置 | 「导出」菜单入口、真下载、`dbx-config` 载荷、生产只读、密码恒空、成功提示文案 | `console/scripts/verify-dbx-export.mjs` |
| 对比度与断点溢出 | 亮/暗六页 AA 0 不达标；1024/1280 无页面横溢、读数带不竖排；1600 无幽灵横滚 | `console/scripts/verify-visual-quality.mjs` |
| 失败态可行动 | 六页接口 500 时给重试入口、不卡骨架、亮暗对比度 0 不达标（需 8898 失败态预览） | `console/scripts/verify-error-state.mjs` |

## D. 文档与契约一致性

| 项 | 判据 | 守卫路径 |
|---|---|---|
| MCP 端点全部写进文档 | 漏一个即红 | `console/tests/mcpDocsDrift.test.ts` |
| MCP **action** 也写进文档 | 动作列缺一个即红 | `console/tests/mcpActionDocs.test.ts` |
| 设计系统断言条数与守卫一致 | 文档数字 ≠ 实际即红 | `console/tests/docsGuardListContracts.test.ts` |
| 页面渲染可达 | 各视口每页不滚/不裁切 | `console/scripts/verify-pages-render.mjs` |

## E. 开源发布与产物校验

| # | 判据 | 拦什么 |
|---|---|---|
| 0 | `cd <starter> && mvn clean package` 成功 | 发布构件未通过构建与测试 |
| 1 | `jar tf target/<artifactId>-<version>.jar` 不含 `BOOT-INF/` | 库 jar 被重新打成可执行 fat jar |
| 2 | `cd <starter>/console && npm run preflight:ci` 退出码为 0 | CI 检查与打包验证未通过 |

## F. 控制台交付检查

| 项 | 判据 | 位置 |
|---|---|---|
| 七页渲染 | 每个路由的主体和可见内容均成功渲染 | `console/scripts/verify-pages-render.mjs` |
| 可达性 | 12 条路由 × 4 档视口 × 5 项断言，共 240 条 | `console/scripts/verify-host-height.mjs` |
| 视觉与无障碍 | Playwright 覆盖 WCAG 2.1 AA 与横向溢出 | `console/e2e/console-smoke-a11y.spec.ts` |

## 使用建议

- **改界面** → A（全量） + B 中相关项；
- **改后端** → 后端 `mvn test`（5,550+ 用例）+ C 中 MCP 相关项；
- **发布前** → E 三道闸门会自动跑，不要绕过；
- **出事后** → 先看 `logs/health_probe.log` 与 `/api/app/version`，再决定是否回滚。
