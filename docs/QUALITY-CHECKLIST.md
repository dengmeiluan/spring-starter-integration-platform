# 质量清单（可执行）

> 这份清单是 [DESIGN-SYSTEM.md](./DESIGN-SYSTEM.md) 里 20 余条结论的**可执行索引**：
> 每一项都指向一个真实存在、能跑的检查。写它的原因很直接——结论散在长文档里，
> 只有作者会去翻；而新人和未来的我需要的是一条命令。
>
> **本文件的"守卫路径"列由 `console/tests/qualityChecklist.test.ts` 校验**：
> 路径不存在、或清单条目数缩水，测试就红。所以这份清单不会悄悄过期。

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

## D. 文档与契约一致性

| 项 | 判据 | 守卫路径 |
|---|---|---|
| MCP 端点全部写进文档 | 漏一个即红 | `console/tests/mcpDocsDrift.test.ts` |
| MCP **action** 也写进文档 | 动作列缺一个即红 | `console/tests/mcpActionDocs.test.ts` |
| 设计系统断言条数与守卫一致 | 文档数字 ≠ 实际即红 | `console/tests/docsGuardListContracts.test.ts` |
| 页面渲染可达 | 各视口每页不滚/不裁切 | `console/scripts/verify-pages-render.mjs` |

## E. 发布（`quotehub-ops/deploy2.py` 三道硬闸门）

| # | 判据 | 拦什么 |
|---|---|---|
| 0 | 宿主 jar 的嵌套 starter jar 里有 `static/infrastructure-console/index.html` | 前端产物没进包 → 线上 404 |
| 1 | 两个仓库 `git status --porcelain` 为空 | 把别人未提交的 WIP 一起发出去 |
| 2 | `node scripts/run-tests.mjs` 退出码为 0 | 带着红测试发布 |

## F. 生产巡检（每 10 分钟，cron）

| 项 | 判据 | 位置 |
|---|---|---|
| 13 项核心动作可用 | 每项"结果非空"，连续两次失败才判 FAIL | `/opt/app/quotehub/tools/health_probe.py` |
| 失败留痕 | `logs/health_probe.log` 写完整输出 | 同上（包装器 `run_health_probe.sh`） |
| 交互回归（12 项） | 前缀 chips / Ctrl+K / 右键菜单 / 空状态出口 / 三页复制链接 / YAML 高亮 / 超长值折叠 / 抽屉可拉伸 / 两页键盘 | `quotehub-ops/regression_probe.mjs` |

## 使用建议

- **改界面** → A（全量） + B 中相关项；
- **改后端** → 后端 `mvn test`（3,600+ 用例）+ C 中 MCP 相关项；
- **发布前** → E 三道闸门会自动跑，不要绕过；
- **出事后** → 先看 `logs/health_probe.log` 与 `/api/app/version`，再决定是否回滚。
