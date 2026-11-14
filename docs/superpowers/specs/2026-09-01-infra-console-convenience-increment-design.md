# 基础设施控制台便捷性增量 —— 设计文档

- 日期：2026-09-01
- 范围：连接中心 / 资源中心（`infrastructure-spring-boot-starter/console`）
- 基线：2.0.43（C1「库.表」意图识别已落地）
- 状态：设计待审批

## 1. 问题陈述

控制台经四轮产品化（1.0.4 → 1.0.22 → 2.0.x）后，功能与安全模型已成熟。
但两个中心的**便捷性武器不对等**：

| 能力 | 连接中心 | 资源中心 |
|------|---------|---------|
| 命令面板（Cmd+K） | ✅ | ❌ |
| 最近访问记忆 | ✅ | ❌（后端已支持，前端无埋点） |
| 保存视图 | ✅ | ❌ |
| 全局搜索 | ✅ | ✅ |

资源中心是数据量最大（57k 资源）、检索最频繁的页面，却只有一个顶部搜索框。

另有两处具体缺口：

- **「这表谁能连」需要人工跨页比对**：位置卡列出了每个声明配置，但不显示这些连接的健康结论，用户要逐个复制配置名去连接中心查。
- **空态无进度**：首轮扫描期间资源中心是空的，文案是静态的，用户无法区分「扫描中」与「卡死」。

## 2. 使用者与目标

- **使用者**：平台/数仓开发，日常回答「这张表在哪、谁能连、结构一致吗」。
- **目标**：把高频问题的操作步数压到最短，且不引入新的授权面。
- **非目标**：可视化图表（E1–E4）、凭据轮换学习（D2）——展示性大于操作性，本轮不做。

## 3. 已验证的既有事实（决定了三项的真实成本）

本轮设计前逐一读码验证，两处推断被修正：

1. **`RESOURCE` 已在最近访问白名单内**
   `InfrastructureUserRecentService.RECORDABLE_OBJECT_TYPES = {CONNECTION, RESOURCE, PLATFORM_LINK}`，
   与 V12 迁移的 CHECK 约束逐字一致（有 `UserRecentMigrationTest` 守卫）。
   → 资源中心接入最近访问**不需要任何后端改动**，只缺前端埋点调用。

2. **统一搜索刻意排除 `RESOURCE`，不可用作资源面板数据源**
   `InfrastructureUnifiedSearchService.searchableObjectTypes` 只返回 `CONNECTION` / `PLATFORM_LINK`。
   原因（源码注释裁定）：`infra_unified_search_doc` 的 RESOURCE 分区是
   `catalog_origin + active` 整表投影，**无任何行级判据**，而资源侧唯一的行级授权在
   `InfrastructureResourcePolicy#allowedCatalogScope` / `requireProductionAction`。
   放行 RESOURCE 等于让统一搜索绕过资源授权。
   → 资源命令面板**必须**走 `/api/infrastructure/resource-locator/search` 与 `/suggest`
   （二者均带 `@PreAuthorize("hasAuthority('infra:resource-locator:view')")`）。

3. **位置卡已携带配置名与业务线，缺的只有健康结论**
   `InfrastructureResourceLocationVO` 每条对应一个声明配置，已含
   `registrationAlias`（配置名）、`namespace`（业务线）、`environment`、`instanceName`。
   → P1 不需要新建「资源→连接」聚合接口，只需补健康结论这一个维度。

4. **扫描进度存在于服务端但未暴露**
   `InfrastructureScanProgress`（`scanner/`）被 `InfrastructureResourceScanCoordinator` 使用；
   `InfrastructureResourceLocatorController` 无任何进度端点。
   → P2 是三项中唯一需要新增 REST 端点的。

## 4. 三项交付

### 4.1 P0 资源中心命令面板（无后端改动）

复用连接中心已验证的 `CommandPalette` 组件，换数据源。

- **对象搜索**：`resource-locator/search`，keyword 下推，服务端授权过滤照旧生效。
- **筛选流**：`environment` / `resourceType` / `parentPath` 三维，走 `resource-locator/suggest`。
- **最近访问**：资源详情抽屉打开时 `recordRecentObject('RESOURCE', resourceKey)`，
  火后即忘语义照旧（失败不阻断，`suppressGlobalError`）。
- **常用命令**：清空筛选 / 只看漂移 / 只看生产环境。

授权约束：面板内不得出现任何绕过 `resource-locator` 端点的数据路径。

### 4.2 P1 位置卡内联连接健康（「这表谁能连」）

在位置卡每条配置行内联展示健康结论，消除跨页人工比对。

- **数据来源**：`listInfrastructureConnections` 已支持批量查询与
  `healthState` / `healthReasonText` / `healthNextActionLabel` 下发；
  按位置卡的 `registrationAlias` 集合批量取一次。
- **渲染纪律**：沿用既有「健康即沉默」约定——`HEALTHY` 不渲染任何状态元素，
  只对 `DEGRADED` / `BLOCKED` 出徽标 + 后端给的原因文案与下一步按钮文案（前端不自行拼文案）。
- **业务线**：直接用 location 上已有的 `namespace`。
- **点击配置名**：走现有跨页导航到连接中心该配置。

若某 alias 在连接列表中查不到，显示「未登记」而非留空——留空会被读成「健康」。

### 4.3 P2 空态扫描进度实况（需新增端点）

- **后端**：`InfrastructureResourceLocatorController` 新增
  `GET /catalog/scan-progress`，`@PreAuthorize("hasAuthority('infra:resource-locator:view')")`，
  从 `InfrastructureResourceScanCoordinator` 暴露 `{scannedSources, totalSources}`。
- **前端**：空态渲染「已扫描 x/y 个来源」，空态期间每 10s 轮询，达 100% 停止轮询并提示刷新。
- **剩余时间**：仅当已有足够样本可估算时显示；否则只显示 x/y。
  宁可不显示，也不给一个会反复跳变的假预估。

## 5. 验收标准

- P0：资源中心 Cmd+K 可搜到资源并直达详情；最近访问在二次打开面板时出现；
  面板所有请求均落在 `resource-locator/*` 端点（无 unified-search 调用）。
- P1：位置卡对不健康连接显示徽标与原因；健康连接无任何多余元素；未登记 alias 显示「未登记」。
- P2：空态显示真实 x/y 并随扫描推进变化；完成后停止轮询。
- 全量：`node --test` 与 `tsc --noEmit` 通过。

## 6. 风险

- **授权面**（最高）：资源面板若误接统一搜索会开授权后门。以「面板只调 `resource-locator/*`」为硬约束，并在评审时逐个请求核对。
- **批量连接查询体量**：位置卡配置数可达 10+，需一次批量而非逐个请求。
- **轮询泄漏**：空态离开页面必须清理定时器。

## 7. 已确认的决策

- 后端可改动（用户 2026-09-01 确认）。
- 优先级 P0 → P1 → P2。
- 搁置：D4 相关性提权（依赖 P0 埋点先落地）、C4 虚拟滚动（先测量）、E1–E4 可视化、D2 轮换学习。
