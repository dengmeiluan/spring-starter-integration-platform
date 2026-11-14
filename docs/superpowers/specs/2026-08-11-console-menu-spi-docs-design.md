# Console 菜单 SPI 细粒度授权 + 接入文档入口 + 宿主主题跟随 设计说明

> 日期：2026-08-11 ｜ 状态：已获用户批准 ｜ 目标版本：es-rebuild-spring-boot-starter **2.5.0.RELEASE**
> 配套实施计划：`docs/superpowers/plans/2026-08-11-console-menu-spi-docs.md`（待出）

## 1. 背景与目标

两个产品化诉求（用户 2026-08-11 提出）：

1. **菜单 SPI 注册进宿主菜单，权限控制更细粒度**：现状宿主（quotehub）角色管理里「ES 控制台」是单个勾选项，一进全进；目标是把 console 内部 **12 组 53 页** 的菜单结构以 SPI 方式注册进宿主 `sys_menu`，角色可按页面域勾选，且**勾选结果落到 console 后端 API 拦截**（防绕过，不止 UI 隐藏）。
2. **接入文档入口**：console 顶栏加「使用接入文档说明」入口，内容含最新版本 Maven 坐标（版本号自动同步当前发布版）、宿主静态页接入方式、委托鉴权要点。
3. **宿主主题跟随**（用户 2026-08-11 追加）：console 自带 dark/light/auto 主题切换，但 iframe 嵌进宿主后明暗两张皮；目标是宿主把明暗模式直接传给 console（首屏不闪、热切实时跟随），用户仍可在 console 本地覆盖。已决策：**仅明暗模式传递**（品牌主色保持 ES 青绿，表面色不接）+ **允许用户覆盖**。

### 现状盘点（已侦察确认）

| 层 | 现状 | 缺口 |
|---|---|---|
| starter 权限模型 | `ConsoleRole` 三档（VIEWER/OPERATOR/ADMIN）+ `ConsoleAuthInterceptor` API 级拦截 + `ConsoleAuthDelegate` 宿主委托 SPI（R34/R37 已建） | 无页面粒度：delegated 身份只有角色档，没有「能进哪些页面」的概念 |
| console 导航 | `console/src/router.ts`：`NAV_GROUPS` 12 组 + `NAV_ITEMS` 53 页，权威清单 | 纯前端静态，后端与宿主无从得知 |
| 后端 API | 9 个 Controller，绝大多数挤在 `/internal/es/index/**` 单前缀（外加 `/internal/es/xmigrate`） | 「页面→端点」无现成映射，须显式梳理 |
| quotehub 菜单 | `EsConsoleMenuInitializer` 幂等注册单个菜单（`ops:es-console:view`），同范式先例 `DevReleaseMenuInitializer` | 只有一项，无子项 |
| quotehub 委托 | `EsConsoleAuthDelegate`：JWT → 角色映射 admin→ADMIN / manager→OPERATOR / 其余→VIEWER | 不读取 RBAC 页面权限点 |

## 2. 总体架构

```
                 ┌────────────────────── starter（es-rebuild）──────────────────────┐
                 │  es-console-pages.json（唯一事实源：12 组 / 53 页 / apiPrefixes）  │
                 │     ├─ Java: ConsolePageCatalog（拦截 + 供宿主读）                │
                 │     └─ console 前端: 构建期 import（导航过滤 + 路由守卫）          │
                 │                                                                   │
                 │  ConsolePrincipal + grantedPages（Set<String>，null=不启用）       │
                 │  ConsoleAuthInterceptor：delegated 命中页面前缀 → 校验白名单 403   │
                 │  GET auth/me：返回 grantedPages + 页面目录                         │
                 └──────────────▲───────────────────────────────▲───────────────────┘
        classpath 直读 catalog │                               │ X-Es-Host-Token（JWT）
                 ┌────────────┴────────── quotehub 宿主 ───────┴───────────────────┐
                 │  EsConsoleMenuInitializer 升级：读 catalog → 注册 12 目录+53 按钮 │
                 │       perms = ops:es-console:page:{key}（幂等，存量角色补授）      │
                 │  EsConsoleAuthDelegate 增强：JWT→角色→menu perms→grantedPages     │
                 └─────────────────────────────────────────────────────────────────┘
```

权限语义为**两维叠加**：页面授权（宿主 RBAC 勾选）∧ 角色档（现有 VIEWER/OPERATOR/ADMIN 拦截）都要过。例：重建页既要有 `adhoc-rebuild` 页面授权，其写操作仍要 ADMIN 档。

## 3. 元数据契约：`es-console-pages.json`

位置：`es-rebuild-spring-boot-starter/src/main/resources/META-INF/es-console-pages.json`

```json
{
  "version": 1,
  "groups": [
    { "id": "core",    "name": "总览与工作台", "sort": 1 },
    { "id": "search",  "name": "查询与检索",   "sort": 2 }
  ],
  "pages": [
    {
      "key": "overview",
      "name": "概览",
      "group": "core",
      "route": "/overview",
      "icon": "LayoutDashboard",
      "apiPrefixes": ["/internal/es/index/overview"],
      "minVer": null
    }
  ]
}
```

字段规则：

- `key`：kebab-case 语义键，默认取 route 去前导斜杠（`/score-explain` → `score-explain`）；全表唯一
- `apiPrefixes`：该页**专属**端点前缀（`/internal/es/index` 起完整路径段，不含 context-path）；命中即要求该页授权（delegated 身份）
- **共享端点**（不落在任何页面 `apiPrefixes` 内）：`auth`/`setup` 及被多页共用的只读端点，维持现有三档角色拦截，不吃页面级
- `minVer`：沿用 router.ts 现有降级语义（如 `painless-lab` 需 6.3+），与授权正交

### 页面清单（12 组 53 页，以 router.ts 为抄定源）

| 组 | 页面（key = route 去斜杠） |
|---|---|
| core 总览与工作台 | overview、indices、workspace、live、favorites、security |
| search 查询与检索 | search、search-templates、browser |
| index 索引结构 | mapping、mapping-designer、index-settings、aliases、system |
| quality 模板与配置质量 | templates、templates-gallery、config-validator、config-drift、optimizer |
| data 文档与数据 | bulk、update-by-query、doc-diff |
| text 分词与文本 | analyze、analyzer-lab、synonyms、analysis-settings |
| rank 相关性实验室 | score-explain、rank-debug、boost-tuner、match-matrix、query-xray、profile-flame |
| rebuild 重建与迁移 | adhoc-rebuild、xmigrate、reindex-advanced、reindex-preview |
| protect 备份与生命周期 | snapshots、slm、ilm、lifecycle |
| health 健康与诊断 | diag、health-report、topology、cluster-map、watcher |
| cluster 集群管理 | tasks、task-tree、cluster-settings、plugins、remote-clusters |
| devx 开发者工具 | rest、devtools、painless-lab |

### apiPrefixes 梳理方法（实施 Task 1 产出完整映射）

- 逐 Controller 方法核对归属：`InternalAdhocRebuildController`→`adhoc-rebuild` 页、`CrossClusterMigrateController`（`/internal/es/xmigrate`）→`xmigrate` 页、`EsClusterConnController`→`remote-clusters`/`security` 相关、`InternalConfigLabController`→`config-*` 页、`InsightController`→`overview`/`health-*` 等
- 伞形 Controller（`InternalEsIndexRebuildController`、`DesiredStateController`）按方法级 mapping 逐条归类
- **反查核对**：console 前端 API 封装层（`src/api.ts` 等）逐调用点标注所属页面，与后端映射双向对账；对不上的条目逐个人工裁决
- 完成判据：每个非共享端点恰归属一个页面；vitest/JUnit 各有防漂移测试（router.ts↔JSON、catalog↔JSON）

## 4. starter 后端改动

1. **`ConsolePageCatalog`**（新，`auth` 包）：启动期从 classpath 加载 JSON，提供 `all()`、`groups()`、`pageOf(String path)`（最长前缀匹配）。加载失败即启动失败（契约文件不可或缺）。
2. **`ConsolePrincipal` 扩展**：新增 `Set<String> grantedPages`（按 R63 惯例：新增构造器收全参，旧构造器全部保留委托新构造器，向后兼容），语义三态——
   - `null`：**不启用页面级**（内置 token 身份，全量放行，向后兼容独立部署场景）
   - 空集：delegated 但宿主未授任何页面 → 页面端点全拒
   - 非空：白名单
3. **`ConsoleAuthInterceptor` 增强**：仅当 principal 为 delegated 且 `grantedPages != null` 时启用页面级检查：`pageOf(path)` 命中页面且 key ∉ grantedPages → `403 {code:"FORBIDDEN", page:"<key>"}`，经 `ConsoleOpsAuditStore` 落审计。共享端点不检查。此检查**先于**现有角色档检查执行（两道门都过才放行）。
4. **`ConsoleAuthController`（auth/me）**：响应增加 `grantedPages`（数组或 null）与 `pages` 目录（组+页结构），供前端导航过滤。delegated=false 时 `grantedPages` 返回 `null`。
5. **配置**：`es.rebuild.console.page-auth.enabled`（默认 `true`）。置 `false` 时 delegated 身份也不做页面级（逃生阀）。

## 5. console 前端改动

1. **构建期引入契约**：vite 别名指向 `../src/main/resources/META-INF/es-console-pages.json`，`router.ts` 的 `NAV_GROUPS`/`NAV_ITEMS` 改为从 JSON 派生（保留现有导出签名，消费方零改动）；vitest 断言派生结果与 JSON 一致。
2. **session bootstrap**：登录/委托识别后请求 `auth/me`，存 `grantedPages` 进 auth store。
3. **导航过滤**：`grantedPages === null` 不过滤；否则按页过滤，组内全灭则整组隐藏。
4. **路由守卫**：`grantedPages` 非 null 且目标路由对应页面未授权 → 跳新增 `ForbiddenView`（「暂无该功能权限，联系管理员在角色管理中开通」，附当前角色可见的页面列表）。
5. **403 兜底**：页面内请求收到 `FORBIDDEN + page` 时复用现有错误体系提示（不白屏、不静默）。
6. **顶栏「接入文档」入口**：见 §7。

## 6. quotehub 宿主改动（前端零改动）

1. **`EsConsoleMenuInitializer` 升级**：
   - 读 `ConsolePageCatalog` → 在「ES 控制台」菜单下注册 **12 个目录（type=目录）+ 53 个权限点（type=按钮，perms=`ops:es-console:page:{key}`，title=`{组名}/{页面名}`）**
   - 幂等：按 perms 查重；已存在则同步标题（starter 升级页面改名时跟随）
   - **存量角色迁移**：已持有「ES 控制台」菜单的角色（admin、manager）启动时补授全部 53 个权限点——行为不缩水
2. **`EsConsoleAuthDelegate` 增强**：JWT 解析出用户 → 角色集合 → perms 查询 → 过滤 `ops:es-console:page:*` 前缀 → 提取 pageKey 集 → `ConsolePrincipal(delegated=true, role=三档映射, grantedPages=该集合)`。用户无任何页面权限点时授予**空集**（全拒，由前端引导联系管理员）。perms 查询**直接复用现有 `SysMenuMapper.selectPermissionsByUserId(userId)`**（已验证 2026-08-11：SQL join `sys_role_menu`+`sys_user_role`，不按 type 过滤，type=2 按钮级 perms 正常取出），无需新建查询。
3. **侦察点（2026-08-11 已验证，结论落定）**：quotehub 角色管理的菜单树查询**已返回按钮级（type=2）节点，全链路零改动**——后端 `GET /api/menu`（`MenuController.tree` → `selectAll()` 无 type 过滤，`TreeSupport.buildMenuTree` 不过滤，唯一过滤是 dev-release 特性开关）、前端 `RolePage` 编辑弹窗 `toTreeData` 纯映射不过滤（antd `Tree checkable checkStrictly` 全量渲染）、保存链路 `RoleServiceImpl`（`deleteByRoleId`+`insertBatch`）不过滤。sys_menu type 语义已确认：0=目录、1=菜单、2=按钮（`MenuPage.tsx`），与本节注册方案一致。
4. **清理**：`ops:es-console:view` 保留为「能否看到入口菜单」的总开关，语义不变。

## 7. 接入文档入口（诉求 2）

- **位置**：console 顶栏右上角（主题切换控件旁），BookOpen 图标按钮「接入文档」。
- **形态**：NDrawer 右侧滑出（宽度 ~560px），内容结构化数据（`integrationGuide.ts`）+ 组件分节渲染，代码块带一键复制。
- **内容节**：
  1. **Maven 引入**：`<dependency>` 坐标块，版本号构建期从 `../pom.xml` 注入（vite define `__STARTER_VERSION__`），永远等于当前发布版；附「provided 说明」——宿主须自带 `spring-boot-starter-data-elasticsearch` 与 `elasticsearch-rest-high-level-client`
  2. **静态页接入**：`/es-rebuild.html` 自跳 `./console/index.html`；直接访问与 iframe 嵌入两种方式；`es.rebuild.mode=console` 前提
  3. **宿主委托鉴权与主题跟随**：`ConsoleAuthDelegate` 实现要点 + `X-Es-Host-Token` 头 + 角色映射建议 + **本次新增的 `grantedPages`**（含菜单注册器范式说明，可直接抄 quotehub 实现）+ **`?hostTheme` URL 参数与 `es-console-host-theme` 消息协议**（§8）
  4. **配置速览**：`es.rebuild.*` 关键项（mode、console.auth.token-secret、page-auth.enabled 等）
  5. **SPI 清单**：`ManagedEsIndex` / `ConsoleAuthDelegate` / `ConsolePageCatalog` 一句话职责 + 全限定名
- **i18n**：跟随 console 现有中英文体系。

## 8. 宿主主题跟随（诉求 3）

决策（用户已定）：**仅明暗模式传递**（console 保持 ES 青绿品牌色与三层递进表面层次）+ **允许用户本地覆盖**。

### 协议（双通道）

- **URL 参数** `?hostTheme=dark|light`：iframe src 首屏携带；console `index.html` 的防白闪内联脚本扩展读取——CSS 加载前定好 `data-theme` + 背景，**首屏零闪烁**。实施核查点（2026-08-11 已验证）：`es-rebuild.html` 自跳走 `location.replace('./console/index.html' + location.search + location.hash)`，**query 已保留**；meta refresh 兜底不保留 query，但仅在 JS 禁用时触发（此时 console 本身无法运行），无需处理
- **postMessage** `es-console-host-theme { mode: 'dark'|'light' }`：宿主题色热切换时实时推；复用现有 `es-console-ready` 握手，随 token 一并下发当前主题

### console 侧

1. `settings.theme` 新增第四档 **`'host'`（跟随宿主）**，仅嵌入态（收到宿主主题信号）出现；`cycleTheme` 循环变 host→dark→light→auto；host 档图标 MonitorSmartphone + tooltip「跟随宿主（当前：浅色/深色）」
2. **默认与覆盖语义**：嵌入态下 localStorage 无主题键（用户从未手设）→ 默认 `'host'`；已有设置 → 尊重不迁移。用户手切 dark/light/auto 即反超，宿主后续热切不再跟随
3. `effectiveTheme` 计算：`theme==='host'` 时取宿主 mode；宿主信号缺失回退 auto→系统。Monaco 现有 `watch(effectiveTheme)` 自动跟随，零改动
4. **独立访问零变化**：无宿主信号时 `'host'` 档不出现，行为同现状（onshore-bond-basic 独立部署不受影响）

### 宿主侧（quotehub）

- `EsConsolePage`：iframe src 拼 `?hostTheme=<isDark?'dark':'light'>`；订阅 ThemeProvider preset 变化 → postMessage 热推；`es-console-ready` 握手随 token 下发当前主题

## 9. 兼容性与边界

- **内置 token 身份零 breaking**：`grantedPages=null` 走老路，onshore-bond-basic 独立部署场景行为完全不变（真机回归验证）
- **存量宿主零 breaking**：宿主不注册页面权限点、delegate 不填 `grantedPages`（保持返回 null）→ 行为与现状一致；页面级授权是**宿主按需启用**的能力
- **`es.rebuild.console.page-auth.enabled=false` 逃生阀**
- console 自身用户管理（安全中心页）不引入页面粒度（内置身份不启用页面级，已决策）

## 10. 测试计划

| 层 | 内容 |
|---|---|
| starter JUnit | catalog 加载/最长前缀匹配；拦截矩阵：delegated×(授权/未授权/空集)×(GET/写)、内置身份放行、共享端点三档、逃生阀关闭 |
| console vitest | JSON↔NAV_ITEMS 防漂移；导航过滤（null/部分/空集）；路由守卫跳 ForbiddenView；主题 host 档优先级/覆盖后不跟随/独立态无 host 档/URL 参数解析 |
| quotehub 测试 | 注册器幂等（二次启动不重复插）；存量角色补授；delegate 的 perms 提取（多角色并集） |
| 真机 quotehub | 新建角色只勾 search 组 → 登录验证：导航只剩该组、直输 hash 被守卫拦、手调未授权页面 API 403；宿主切主题 → iframe 实时跟随 + 强刷首屏不闪；console 内手切主题覆盖后宿主热切不再跟随 |
| 真机 onshore-bond-basic | 内置 token 登录回归：全部 53 页可见可用 |
| 回归 | vitest 全量、vue-tsc、build、ux-audit 53 页基线、r110/r111/r112 |

## 11. 风险与开放点

| 风险 | 对策 |
|---|---|
| 53 页 apiPrefixes 梳理错归 → 误拦可用功能或漏拦 | 前端调用点反查双向对账；上线初期 quotehub 全量授权观察审计日志 |
| 页面新增/改名后 JSON 与 router.ts 漂移 | 双端防漂移测试 + JSON 是唯一事实源（router 从它派生后结构性消灭漂移） |
| ~~quotehub 角色树不显示按钮级节点~~ | **已排除（2026-08-11 验证）**：角色树查询/渲染/保存全链路不过滤 type，按钮级节点天然可勾选，见 §6.3 |
| 授权变更生效时机 | delegated 身份每次请求都过 delegate（JWT 解析 + perms 查询），perms 变更下次请求即生效；perms 查询走现有 MyBatis 直查，量小无缓存需求 |

## 12. 版本与发布

- starter bump **2.5.0.RELEASE**（minor：SPI 扩展 + 新能力，全向后兼容）
- quotehub 跟随升级坐标 + 注册器/delegate 改造 + 主题下发（URL 参数 + postMessage），部署验证后发布
- onshore-bond-basic 仅升坐标即可（不启用页面级），顺带回归
