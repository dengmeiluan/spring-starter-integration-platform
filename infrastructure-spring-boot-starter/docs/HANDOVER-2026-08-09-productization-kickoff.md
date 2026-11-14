# HANDOVER — 基础设施 starter 产品化冲刺（2026-08-09 交割）

> 本文档是「quotehub 基础设施模块 → 通用 starter」迁移收官后的交割文档。
> 新会话请在平台仓工作空间（本仓库）打开，按「开场方式」一节启动。
> **宪法文档**（约束/目标/期望的唯一事实源，优先级高于本文）：
> - [PRODUCTIZATION.md](PRODUCTIZATION.md) — 产品化章程（四个波次沉淀的原则与文案铁律）
> - [BACKLOG.md](BACKLOG.md) — 债务清单（14 条产品/UX + A/B 条工程债）
> - [../AGENTS.md](../AGENTS.md) — starter 模块工程实践（写码前必读、自检四步、常见坑）
> - 仓库根 `AGENTS.md` — 平台仓总约束
> - [history/](history/) — **产品演进史全量语料**（16 份 plan + 10 份 spec + 收官日志，见 §7）

**阅读顺序（新会话按此顺序建立上下文）**：
1. 本文（全量）
2. PRODUCTIZATION.md + BACKLOG.md（全量——章程是文案/交互裁决依据，债单是存量差距）
3. 两级 AGENTS.md + starter README.md（工程约束、端点清单、配置项、SPI 契约、接入四步）
4. history/ 按需检索（优先近三轮：productization-roadmap → productization-experience → ux-deepening → ux-polish；早期 spec 用于查「为什么当初这么设计」）

## 1. 使命（用户原话驱动）

迁移已全部完成，但用户判断：**「从用户使用角度、以及产品化角度，做得还不到极致」**。
下一轮工作 = 以最终使用者视角对连接中心 + 资源中心做极致产品化打磨。
用户的持续期望（历轮反复强调，不可丢失）：

1. **任何交互状态都要自解释**——空态说清为什么空、给出下一步动作；错误态可归因可重试；进行态可观测可关闭。
2. **文案不许粉饰**——终态措辞与后端事实一致，宁可标注「未知状态+原始枚举值」也不许把失败渲染成成功（A2 血训，见章程 §2）。
3. **每个断言要有实证**——浏览器冒烟、测试输出、git diff；不接受「应该没问题」。
4. **不停顿连续执行**——计划批准后逐任务跑完，只在 BLOCKED / 真歧义 / 全部完成时停下。

## 2. 现状快照（2026-08-09 迁移收官时）

- **starter 是基础设施模块的唯一家园**。quotehub 侧原实现（前后端）已全量删除，
  相关分支（`codex/infrastructure-ux-deepening` 153 提交、`codex/infrastructure-validation` 80 提交）已按用户确认丢弃。
- 坐标：`io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:1.0.0.RELEASE`（父 POM 1.0.5）。
  本地 Maven 仓已 install，**尚未 deploy 到 nexus**（用户待办）。
- 兼容基线：Spring Boot 2.3/2.7（Spring 5.x，**没有** `@Bean(defaultCandidate)` 等 6.1 API）、Java 8。
- 测试口径：后端 **2315** 绿（含宿主共存 2 + flyway 缺席 2）；console **430** 绿（node:test 契约测试）。
- 迁移尾声两处宿主兼容修复（勿回退）：
  - `e1f0b64`：`infrastructureSqlSessionFactory` 经 static `BeanFactoryPostProcessor` 标
    `autowireCandidate=false`，规避宿主 MyBatis 自动配置按类型注入冲突。
  - `36cc678`：flyway 缺席时 `InfrastructureSchemaFallbackConfig` 注册同名 no-op
    `infrastructureSchemaMigrator` Bean（`@DependsOn` 按名引用不断链）。
- 平台仓内另有 `es-rebuild-spring-boot-starter`（已 2.3.1.RELEASE，独立 ux-audit 体系）——
  **本轮工作范围只限 `infrastructure-spring-boot-starter/**`，不碰兄弟模块。**

## 3. 结构地图

```
infrastructure-spring-boot-starter/
├── src/main/java/io/github/dengmeiluan/infra/   # 自动配置、SPI、core/catalog、web、ws
│   └── config/                            # InfrastructureAutoConfiguration、MyBatisConfig、SchemaConfig/FallbackConfig
├── src/test/                              # 2315 个测试
├── console/                               # React+Vite 前端（构建产物打进 jar 的 /infrastructure-console）
│   └── src/pages/                         # resourceLocatorView.ts、connectionProgress.ts 等（章程锚点所在）
├── docs/
│   ├── PRODUCTIZATION.md                  # 产品化章程（宪法）
│   ├── BACKLOG.md                         # 债务清单
│   ├── HANDOVER-2026-08-09-productization-kickoff.md  # 本文
│   └── history/                           # 抢救的演进史语料（plans/ + specs/ + 收官日志）
├── AGENTS.md / README.md
```

**console 能力清单（按源文件锚点，产品化走查的地图）**：

| 能力域 | 锚点（console/src/pages/） |
|---|---|
| 连接中心主页 | `ConnectionsPage.tsx` + `connectionsView.ts` |
| 连接健康带 | `ConnectionHealthBand.tsx` |
| 连接能力探测/展示 | `connectionCapabilities.ts` |
| 作业进度与终态渲染（章程 §2 铁律锚点） | `connectionProgress.ts`（`connectionJobOutcome`/`retryAction`） |
| 导出工作流 | `connectionExportWorkflow.ts` |
| 本地调试方案 | `connectionLocalDebugPlan.ts` |
| 凭据操作/可见性 | `connectionSecretActions.ts` + `secretVisibility.ts` |
| 连接模板 | `connectionTemplateView.ts` |
| 工作台引导 | `connectionWorkbenchGuidance.ts` |
| 表格行操作/多选 | `connectionTableActions.ts` + `connectionSelection.ts` |
| 资源中心主页 | `ResourceLocatorPage.tsx` + `resourceLocatorView.ts` |
| 总目录 Hero | `LocatorHero.tsx` |
| 资源命名/展示 | `resourceNameView.ts` |
| 搜索焦点管理 | `searchFocus.ts` |
| 连接族筛选 | `familySegmentOptions.ts` |
| 跨模块导航 | `crossModuleNav.ts` |
| 术语统一 | `infraTerms.ts` |
| WS 通道 | `socket/infraSocket.ts` |
| HTTP 层/错误归一 | `api/infrastructure.ts`、`api/infrastructureQuery.ts`、`api/apiError.ts` |

关键运行时约定：
- 配置前缀 `infrastructure.*`；总闸 `infrastructure.enabled`（`matchIfMissing=true`，宿主显式 false 会整体关闭）。
- WebSocket 端点 `/ws/infrastructure`；console 静态托管 `/infrastructure-console/**`。
- SPI 三件套（宿主实现）：`InfrastructureSecurityContext` / `InfrastructureAuditLogger` / `InfrastructureCache`。
- console 会话约定：从宿主 localStorage `quote-hub-admin-auth`（zustand persist JSON）读 token；
  缺失症状 = 数据接口 401 + WS POLICY_VIOLATION（去耦合是 BACKLOG A 条，quotehub 独占期不阻塞产品化）。
- 数据规模参考（真实环境）：188 个连接 / 8 个连接族；资源目录 56,860 逻辑资源 / 661,907 物理成员。

## 4. 宿主侧现状（重要，避免误判）

- quotehub master **不含**基础设施模块，也不含宿主接入代码（adapter + iframe 壳随分支丢弃）。
- 宿主接入的完整参考实现保存在 quotehub worktree
  `C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF`（detached HEAD `f907171`）：
  3 个 adapter（`backend/src/main/java/com/quotehub/admin/adapter/`）、
  `InfrastructureConsoleFrame.tsx` iframe 壳、vite 代理 + SecurityConfig XFO SAMEORIGIN 修复。
  ⚠️ 该提交不在任何分支上，worktree 一旦被清理即难以找回；若产品化需要宿主级冒烟，优先复用它。
- 冒烟环境（交割时仍在运行，可能已停止）：后端 7788 / 前端 5173，各占独立终端。
- **用户待办（未完成，产品化期间保持提醒）**：
  1. starter 目录 `mvn clean deploy` 推 nexus；
  2. 生产部署显式设 `QUOTEHUB_INFRA_ENABLED=true`（quotehub yml 该键默认 false 会关掉整个装配）；
  3. deploy 后更新平台仓根 README 索引 + 删 starter README 的 install 前置注记（= BACKLOG B 条）。

## 5. 工程铁律（历轮踩坑沉淀，新会话必须继承）

1. **PowerShell 5.1**：无 `&&` 用 `;`；`Set-Content -Encoding UTF8` 会写 BOM——改中文文件一律用编辑器/SearchReplace 工具。
2. **删码或改 mapper 后必须 `mvn clean`** 再启动/测试，target 陈旧 XML/class 会引发 ClassNotFound。
3. **两个 dev 服务各占独立终端**，避免 harness 终端复用杀掉前台进程。
4. **Spring 5.x 兼容**：不得使用 Spring 6 / Boot 3 专属 API；不确定就查 2.7.18 的依赖树。
5. **测试基线不可用模式匹配估算**，以全量实测为准（迁移期曾因此虚警）。
6. 工作流：brainstorming → writing-plans → subagent-driven-development（实现→规格审查→质量审查双审闭环），
  浏览器验证用 Browser subagent 取证（截图/DOM/console/network 至少两类证据）。
7. 提交纪律：小步提交、消息说清「为什么」；BACKLOG 有变动随手更新并入库。

## 6. 产品化候选方向（供 brainstorming 起点，非既定结论）

以下来自迁移期审查与冒烟中的观察，新一轮 brainstorming 应以最终用户走查为准重新排序：

- **BACKLOG 14 条 P2/P3 逐条清偿**（XHR 超时提示、CANCELLED reasonCode、options 失败信息、探针语义、断连闸门窗口等）——它们本身就是「不到极致」的存量清单。
- **首次使用体验（FTUE）**：宿主接完 SPI 后第一次打开 console 的引导——空目录如何引导建连接、扫描进度预期管理。
- **审计 action 文案**（BACKLOG 13）：controller 层退化为方法名推导，用户可读性差。
- **性能感知**：661,907 物理成员规模下的搜索/分页/刷新体感；authenticateToken 每 WS 消息 2 次 DB 查询（BACKLOG 14）。
- **接入 DX**：宿主接入文档、SPI 默认实现/示例、配置项 IDE 提示（spring-configuration-metadata）。
- **console 独立性**：会话机制去 quotehub 耦合（BACKLOG A，第二宿主前提）。

## 7. 演进史语料（docs/history/，从被丢弃分支抢救）

产品从 2026-07-17 初版到 2026-08-07 ux-polish 共 10 轮 spec→plan 演进，全部语料已抢救入库：

| 轮次（时间） | 主题 |
|---|---|
| 07-17 | 连接中心初版 + 资源定位器初版（两份独立 spec/plan） |
| 07-21 | 生产资源目录扩展 |
| 07-25 | 固定凭据域 |
| 07-27 | 开发者工作台 |
| 07-28 | 连接工作台引导（plan）+ 验证审计 |
| 07-29 | 逻辑资源定位器 |
| 07-31 | 能力交接（plan）+ 逻辑资源合并（plan）+ 持久事实底座（plan）+ 产品化路线图（plan）+ 搜索/备注/生产观测 |
| 08-05 | 产品化体验（plan） |
| 08-06 | **ux-deepening**（spec+plan，Task 0-17 三波次） |
| 08-07 | **ux-polish**（spec+plan） |
| 08-08 | starter 迁移（spec+plan 在 `docs/superpowers/`，非 history） |

另有 `history/2026-08-09-migration-closeout-log.md`（迁移收官日志：双仓 commit 链、测试口径对照、冒烟证据、排障要点）。

**已知信息损失（无法恢复，遇到相关疑问不要假装知道）**：
- quotehub 侧 233 个提交的 git 历史叙事（153 ux-deepening + 80 validation，已按用户确认丢弃）——代码终态在 starter 里，但单个提交的动机叙述丢失。
- `QUOTEHUB_HANDOVER.html`（08-06 轮开场的原始产品交接文档）随 validation worktree 删除。
- 各轮浏览器验证的截图/录屏证据（只保留了文字结论，在各 plan 的完成标注与收官日志中）。

## 8. 开场方式（新会话第一条消息用）

见仓库根交割提示词，或直接使用：

> 按 `infrastructure-spring-boot-starter/docs/HANDOVER-2026-08-09-productization-kickoff.md`
> 开头的「阅读顺序」建立完整上下文（交割文档 → 章程 → 债单 → AGENTS/README → history 按需），
> 然后使用 brainstorming skill 开启「基础设施 starter 极致产品化」一轮：
> 从最终用户使用角度与产品化角度找差距，候选方向见交割文档 §6，能力地图见 §3，
> 按章程原则设计 → 写实现计划 → 子代理驱动连续执行，全程遵守 §1 使命与 §5 铁律。
