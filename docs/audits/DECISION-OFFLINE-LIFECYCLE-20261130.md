# 决策记录：连接「已下线」的作用域与手动打标（C2 / C3）

> 日期：2026-11-30 · 基线：starter `2.0.401.RELEASE` / 宿主 `20261130.153404-c6e8888`
> 关联：[NEXT-SESSION-GOAL-20261130.md](./NEXT-SESSION-GOAL-20261130.md) §4 C2/C3。
> 结论先行：**C2 采用「视图口径」**（下线只影响本页链路匹配与视图，不改扫描/来源匹配规则），
> 并在 UI 文案中写明作用域；**C3 暂不实现手动打标**，保留双证据自动判定 + 处置深链，列明复评条件。

## 1. 现状事实（均可在当前代码复核）

| # | 事实 | 证据位置 |
|---|---|---|
| 1 | 「已下线」= **连通验证不可达 + 扫描失败** 两条独立证据同时成立 | `console/src/features/pipeline/pipelineView.ts` `lifecycleOf()`（`state:'offline'`、`excludeFromMatching:true`） |
| 2 | 默认视图排除下线行；两份清单（可达但连不上 / 不可达）**显式包含**下线行 | `pipelineView.ts` `applyFilters()`：`if (!f.includeOffline && r.lifecycle.state === 'offline') return false;`；清单分支先于该排除 |
| 3 | 「下线不参与匹配」**仅存在于链路页的前端关联计算**；服务端没有 decommission / lifecycle 字段 | `grep -rn "decommission\|lifecycle" infrastructure-spring-boot-starter/src/main/java` → 0 命中；`excludeFromMatching` 只出现在 `pipelineView.ts` |
| 4 | 来源匹配规则（yml / SPI 声明）与连接生命周期无关：规则按 `resourceType/environment/...` 匹配**来源**，不读取连接连通态 | `InfrastructureResourceLocatorServiceImpl`（规则解析与匹配） |
| 5 | 下线行可在链路页行内「处置」深链到来源页（`#/sources?source=<id>`），来源详情显示规则与优先级 | 2026-11-30 会话已验证，截图 `quotehub-ops/screenshots-probe/sources-deeplink2.png` |
| 6 | 2.0.402 起 UI 文案明确作用域：开关 tooltip 与行详情都写明「扫描/来源匹配规则不受影响」 | `console/src/pages/PipelinePage.tsx`（开关 title / 归因脚注）、`pipelineView.ts` `detail` |

## 2. C2 决策：「下线」是视图口径，不是目录/匹配写入

**采用**：保持现状语义并写清作用域——

- 下线行默认不出现在「接入链路」页的关联/视图；两份清单与「显示已下线」开关仍可查看它们。
- **不改**资源目录、扫描任务、来源匹配规则：连接连不上不等于来源端的注册规则失效；
  若据此把资源从目录/匹配中隐藏，会在网络抖动或临时维护时**静默丢数据**，且无法区分
  「来源真的消失」与「只是这台连接此刻不可达」。
- 若未来出现「服务端也要排除」的真实诉求，按下面的设计草案单独立项，而不是顺手改匹配：

**服务端匹配排除的设计草案（未实现，仅备查）**
1. 持久字段：连接级 `lifecycle_state`（`ACTIVE | OFFLINE_MANUAL | OFFLINE_EVIDENCED`）+ 证据摘要与时间；
2. 读取面：目录匹配器与 MCP `infra_resources` 读取该字段并默认排除 `OFFLINE_*`，提供 `includeOffline` 显式开关；
3. 写入面：`POST /connections/{id}/lifecycle`（权限 `infra:connection:lifecycle:write`）、审计事件、MCP 工具与 key 权限；
4. 迁移与回滚：默认值为 `ACTIVE`；双证据自动迁移需灰度（只写证据，不自动改手动标记）；
5. 验收：REST/MCP/浏览器三处同源 + 目录计数对比（排除前后）+ 审计留痕 + 负控（无权限写入 403）。

## 3. C3 决策：暂不实现「手动打标下线」

**决定**：不做人工置标记；保留现有「双证据自动判定 + 行内处置深链」。

理由：

1. **误标代价高**：手动下线会同时改变链路视图与用户对「在役」的判断；一旦用于掩盖临时故障，
   后续排障会被错误状态误导。自动双证据至少要求两条独立信号同时失败。
2. **配套面大**：需要权限、审计、MCP 工具对齐、缓存失效、撤销流程与列表徽标口径同步；
   在无明确运营诉求前，这是纯增面。
3. **已有可行的替代动作**：来源配置错误 → 到来源页修正规则（处置深链已打通）；
   临时维护 → 在扫描侧调整调度/窗口，或在链路页用「显示已下线」查看，不影响其他页面。

**复评条件（任一满足再启动）**：

- 出现**有证据的误判**：双证据判定把在役连接长期标为下线，且来源侧无法快速修复；
- 运营需要**计划性静默**（如长维护窗口）且不希望反复出现在清单/巡检中；
- 服务端 C2 草案落地（生命周期字段已在库），手动标记可作为同一字段的第二种写入。

## 4. 影响与后续

- 本轮（2.0.402）只改文案与文档，无接口/行为变更；链路页徽标与清单口径不变（5 / 14 / 2）。
- 决策记录随代码归档；如 C2/C3 任一被复评启动，先更新本文件再动代码。
