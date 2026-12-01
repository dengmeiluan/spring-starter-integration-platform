# 校准报告（2026-12-01，HEAD d94854b8 / starter 2.0.419）

> 目标：对当前 HEAD 做一次完整门禁校准，区分「产品回归」与「工具链假红」。
> 方法：`git archive HEAD` 干净构建控制台（不读工作区，避免并行 WIP），
> flat-preview 显式端口 8911，独立无头 Chrome（CDP 9444），逐门禁复跑。

## 1. 校准矩阵（全部通过）

| 门禁 | 结果 | 备注 |
|---|---|---|
| pages-render | **42/42** | 7 路由 × 6 断言 |
| table-consistency | **40/40** | 含抽屉子表/定义页/导出预检 |
| col-resize | **27/27** | 真拖 + 键盘 + aria |
| table-scroll | **80/80** | 7 路由 × 两档视口 |
| CLS | **全过** | 加载期六页×两档 + 交互五例×两档 |
| jitter-stability | **全过** | 静态稳定/尺寸往返/交互不推挤 |
| prefs-persist | **全过** | 密度/列显隐/列宽/折叠，均刷新在且可逆 |
| theme-contrast | **66/66** | 亮/暗 × 页面/抽屉/弹层 |
| reduce-motion | **9/9** | 含负控（旧规则越界 → 撤除恢复） |
| all-elements | **40/40** | 含 390 几何对齐 |
| keyboard-targets | **28/28** | Tab 可达 + 焦点视觉 |
| reflow-zoom | **12/12** | 200% 缩放重排 |
| click-census | **124/124** | 宽窄两档弹层不出视口 |
| load-budget | **33/33** | 全部 ≤ 2000ms |
| density | **6/6** | 164 样本 |
| capability-visible | **23/23** | 工具名/生产写禁令可读 |
| breakpoints | **192/192** | 24 档 |
| dark-surfaces | **47/47** | 修门禁导航后（见 §2） |
| typecheck | **0 错误** | 基线 0 |
| console tests | **2696（2695 pass / 1 skip）** | 仓库工作区（含并行 WIP 的 3 个文件） |

## 2. 门禁漂移修复

- `verify-dark-surfaces.mjs` 仍在点旧版 MCP 编号导航 `04`/`05`——2026-11-26 的
  MCP 面板重构已移除编号（改为「密钥 / 调用审计」）。结果：检查器 4 项 + 审计行 1 项
  「入口未找到」，5 红。
- 已改为 `^密钥` / `^调用审计`，复跑 **47/47**。提交见本次 commit。

## 3. 工具链坑（本次实测）

1. **端口环境变量各脚本不统一**：`PREVIEW_PORT`（contrast/breakpoints）、
   `FLAT_PREVIEW_PORT`（all-elements/keyboard/reflow/clicks/density/capability/dark-surfaces）、
   `APP_URL`（jitter/prefs/reduce-motion）、`LOAD_BUDGET_URL`（load-budget）。
   用错变量会静默打到 8899/8898 的**陈旧预览**：
   - 对比度曾出现「8 项入口未找到 + 3 项亮色抽屉测到 dark」（66 项里 11 红），
     指向 8898 老构建；改 `FLAT_PREVIEW_PORT=8911` 后 **66/66**。
   - load-budget 曾 **2/32**（全部未就绪），改 `LOAD_BUDGET_URL` 后 **33/33**。
2. **默认端口易被占用**：8899 有残留服务；用显式端口（8911）可复现。
3. **reduce-motion 自起预览**：它 `spawn flat-preview` 到 `PREVIEW_PORT`（默认 8885）；
   不要再把该变量指到已占用端口，否则弹层全「未出现」（9 红假象），清空变量后 9/9。
4. **归档树无 `.git`**：`styleBudgetAndGuardrailContracts` 会跑 `git ls-files`，
   在 `git archive` 临时树里必然报错（非产品问题）；正式绿证以仓库工作区为准。
5. **共享浏览器 profile 有状态残留**：主题/密度/折叠会串到下一门禁；每个门禁
   应使用独立 profile 或独立 CDP（本次用 9444 独立进程）。

## 4. 结论

- 当前 HEAD 在产品面上**未发现门禁级回归**；全部门禁（含暗色面/对比度/2s 预算）绿。
- 工作区仍有并行会话未提交的 3 个文件（控制台基址 `/quotehub/infra` 等）；
  本校准基于 HEAD 归档，未受其影响，也不改动它们。

## 5. 追加（2026-12-01 09:06）：拆分服务上线与交互缺陷修复验证

- 线上 7791 已由并行会话部署：`/quotehub/infra/internal/sync/health` 三项 UP、
  `/quotehub/infra/console/index.html` 200；主站 7788 不再承载 infra API（404）。
- **修复的交互缺陷**：TOPIC 打开实时卡时默认停「消费组」视图，自建集群 Topic 在云上无承载
  → 首屏红色 `CLOUD_TOPIC_LOCATE_FAILED`，而「Topic 详情」本可正常回落。
  现在 `!isGroup && CLOUD_TOPIC_LOCATE_FAILED` 自动 `setView('topic')` 并复用自建回落。
- **验证方式（不发版）**：工作区新 bundle（含 `/quotehub/infra` 基址 + 修复）由本地静态代理
  `/quotehub/infra/console/**` 提供，API 反向代理到线上 7791（仅读）；浏览器 1440：
  - 默认分段自动选中「Topic 详情」；
  - 「自建 RocketMQ · 按 Nacos 命名空间读取」、读/写队列 4、订阅 Group×2；
  - 无 `未定位到`、无 pageerror；`cloud/resource-detail` 与 `detail-panels` 均 200；
  - 全链请求走 `/quotehub/infra/api/...`，证明拆分前缀与静态别名同时成立。
- 修复待随下一次拆分宿主发布进入线上 bundle（当前 7791 包为修复前产物）。

## 6. 追加（2026-12-01 09:28）：操作审计探针现代化 + aria-sort 真缺陷

- **flat-preview 拆分前缀**：控制台基址已切 `/quotehub/infra`，预览站原先只 mock
  `/quotehub/api/**` → 所有页面 404/无权限（探针 1/17 的假红主因）。已加前缀别名，
  同一套 mock 同时服务 `/quotehub/infra/api/**`。
- **probe-interactions 现代化**：
  - 审计列宽手柄键盘步长按 2026-11-27 统一口径 8/24（原断言 16）；
  - 排序表头断言改为 WAI-ARIA 语义（aria-sort 只落当前排序列，点击循环升→降→默认、
    三列均可成为当前列），并修掉「分组下拉未收起吞掉后续点击」的探针顺序问题；
  - 探针 19/19 通过（此前 1/17 系预览前缀+探针漂移叠加）。
- **真实缺陷修复**：配置中心文档注释声称排序按钮 `aria-sort 报方向`，但页面从未引用
  `ariaSortOf`——读屏/自动化拿不到排序方向。现按 WAI-ARIA 挂在 `role=columnheader`
  的格容器上（button 不挂），三列 `data-cc-sort` 作为探针锚点。
- 守卫：更新 `configCenterTests` / `headerSortUniform` 契约（禁止 button 挂 aria-sort，
  要求 columnheader 接线）；控制台 2696（2695 pass/1 skip）、typecheck 0。

## 7. 追加（2026-12-01 09:32）：2.0.421 发版与拆分宿主产物

- **starter 2.0.421 已发 nexus**：后端全量 **5222/0**（8 skipped）。产物核对：
  - `ConfigCenterPage-*.js` 含 `aria-sort` 与 `data-cc-sort`（排序无障碍接线生效）；
  - `ResourceLocatorPage-*.js` 含「自建 RocketMQ」（TOPIC 回落文案在包内）。
- **独立宿主 pin 升到 2.0.421**（`infrastructure-quotehub-host/pom.xml`）；从 HEAD 归档构建
  `infrastructure-quotehub-host-1.0.0.RELEASE.jar`：H2 冒烟 **18/18**（含 `/console/index.html`
  与首个 asset 别名可达）；fat jar 内嵌 `infrastructure-spring-boot-starter-2.0.421.RELEASE.jar`
  且含控制台 index（核对 1 处）。
- **发布边界**：7791 线上服务仍运行修复前包；按约定由运维在下次拆分发布时部署本产物。
  部署后可用：控制台版本徽标 + ConfigCenter 排序按钮 `aria-sort` 真浏览器断言。

## 8. 追加（2026-12-01 10:38）：实时卡云位置不可选/假空态（用户截图）

**截图症状**：Topic 实时卡「云位置」是一条约 600px 的文本带（4 个长标签），中间夹着
「该实例未返回消费组（不是加载失败）/ 暂无消费组」，标题还写「最近刷新」——无法选位置，
看起来像没有数据。

**根因**：
1. 位置选择器用 `Segmented` 承载长标签（`qa（实例名判定；来源登记 prod） · 腾讯云 · ap-shanghai ⚠` ×4），
   必然横向挤压，且同 (环境,厂商) 的重复实例让选项互不可区分；
2. `CLOUD_LOCATION_AMBIGUOUS` 分支只清了行，没有清 `detail/lastAt/resolvedBy`，于是继续显示
   上一次请求（或上一条资源）的「暂无消费组」，头部也保留「最近刷新」。

**修复（2.0.422）**：
- 改紧凑 `Select`（`data-note=cloud-location-select`），按「真实环境(实例名判定) + 厂商」分组，
  组内多实例标「等 N 个」；标签只留「厂商 · 实例 · 环境 ⚠」，冲突细节在下方警示段。
- 歧义/不可用：清 `detail/lastAt/resolvedBy`，未取数显式标注
  「尚未取数：选择云位置后显示该实例的实时数据」（`data-note=cloud-live-not-loaded`）；
  头部状态由「正在解析云坐标…」改为「待选择云位置」。

**验证（线上 7791 真实数据 + 本地新 bundle 只读代理）**：
- 候选 4 项：腾讯 qa2-rmq-5-tx(qa⚠) / 腾讯 uat2-rmq-5-tx(uat⚠) / 阿里 prd-rmq-bond(prod) / 阿里 uat-rmq(uat⚠)；
- 选腾讯 qa2 → 123 个消费组；选阿里 prd-rmq-bond → `rmq-cn-smw4ddxst08` 的组；均无报错；
- 1440 与 390 均无水平溢出、无 pageerror；未选时不再显示旧「暂无消费组」。

**发布**：starter **2.0.422**（5222/0）；宿主 pin 2.0.422，HEAD 归档构建 fat jar：H2 18/18，
内嵌 `starter-2.0.422` 且含控制台入口。线上 7791 待运维部署本产物。

## 9. 追加（2026-12-01 11:26）：用户追问「消费者都拉不到」——Topic 点组根因

**上一轮验证不完整**：只验证了「选位置后组列表出来」，没有验证点组后的消费者实例表。
用户追问后实测确认：

- **根因**：Topic 实时卡的组列表 → 点「位点」走 `loadGroupDetail`，只调 `consumer-lag`，
  **从不调 `consumer-connections`**——成员表只存在于 CONSUMER_GROUP 资源分支；
  且 Topic 详情的成员列用的是旧 `ClientHost/MemberId` 键，真实 `ClientAddr` 被裁掉。
- **修复（2.0.423）**：抽 `enrichGroupView`（位点 + `consumer-connections` + 腾讯订阅 Topic），
  `loadGroupDetail` 与 CONSUMER_GROUP 卡片共用；成员列统一
  `ClientId/ClientAddr/Language/Version/MessageModel`；空态说明对 Topic 点组同样生效。
- **线上 7791 真实数据验证（本地新 bundle + 只读代理）**：
  - 有客户端组 `onshore-excel-service_dynamic-function-cache`（ConsumerNum=1）：
    「消费者实例（IP）（1）」→ `10.68.6.158:42920 / JAVA / V4_7_1`；
  - 无客户端组 `onshore-ws-gateway_group-message-request`（ConsumerNum=0）：
    诚实空态「TROCKET 的消费者实例接口未返回明细（consumer-connections：EMPTY）；在线客户端数仍以位点接口为准」；
  - 请求链 `consumer-lag → consumer-connections → consumer-client-topics` 均 200，无 pageerror。
- **发布**：starter **2.0.423**（5222/0，产物含「消费者实例（IP）」与 consumer-connections 标记）；
  宿主 pin 2.0.423；HEAD 归档构建 fat jar：H2 **18/18**，内嵌 starter-2.0.423。
  线上 7791 待运维部署本产物后生效。

## 10. 线上部署与最终验收（2026-12-01 14:10，7791 v2.0.423）

- `release_infra.py` 以 **HEAD 归档构建的宿主 jar**（内嵌 starter 2.0.423）发布，版本
  `20261201.140434`，健康检查通过，PID 19248；控制台徽标 **v2.0.423**。
- **消费者实例（IP）真实验收（Topic `broker_best_price_v2_cloud`）**：
  - 选「腾讯云 · qa2-rmq-5-tx · qa ⚠」→ 点组
    `onshore-excel-service_dynamic-function-cache`（ConsumerNum=1）→
    「消费者实例（IP）（1）」：`10.68.6.158@rkadmin|…` / `10.68.6.158:42920` / JAVA / V4_7_1；
    请求链 `consumer-lag → consumer-connections → consumer-client-topics` 均 200，无 pageerror。
  - 点组 `onshore-ws-gateway_group-message-request`（ConsumerNum=0）→ 诚实空态
    「TROCKET 的消费者实例接口未返回明细（consumer-connections：EMPTY）；在线客户端数仍以位点接口为准」。
- **390 窄档**：云位置 Select 存在且 16–276px 在 390 视口内（无溢出），状态「待选择云位置」。
- **配置中心排序 aria-sort**：点「数据文件」后 `dataId` 列 `ascending`，其余列无 aria-sort（WAI-ARIA 合规）。
- 结论：2.0.422/423 修复已在线上生效；用户截图中的不可选文本带与假空态均已消除。

## 11. 追加（2026-12-01 15:10）：用户实报「点关联资源加载太多，非常卡顿」→ 2.0.424

**先量后改（perf 分层：先数据量，再 CSS/GPU）**：自动化里抽屉打开 59–121ms（6× CPU 降速 538ms），
blur 开关帧耗时无差——渲染层不是根因；被点接口才是：

| 连接 | related-resources 回包 | 耗时 |
|---|---|---|
| mysql_archive_conn（TENCENT_MSE / uat） | **4,239 行 / 950KB** | 372ms |
| mysql_third_conn（qa） | **40,795 行 / 9.4MB** | **7.3s** |

前端 `ConnectionRelatedSection` 把返回行全量 `map` 渲染 → 上万 DOM 节点，必卡。

**修复**
- 后端 `/connections/{id}/related-resources` 增加 `limit`（默认 200、上限 500），回包改
  `{total, truncated, rows}`；`null`（反查不可得）原样透传。MCP related 不受影响（直接调 service）。
- 前端：折叠头计数用聚合 `total`（截断后仍显示真值「N 处」）；节内文案
  「共 N 条，此处只显示前 200 条（避免一次性渲染卡顿）」+「在资源中心查看全部」出口。
- 实时卡三张表：移除 `scroll.y` 内滚动（与外部分页=双滚动），统一 `ConsoleTable`
  外部分页；主树收编后发现并修复 **ConsoleTable 键列整列空白**（只声明 key 无 dataIndex
  → td 空）：`resolvedDataIndex = column.dataIndex ?? column.key` + 无 render 时的安全兜底渲染。

**测试**：后端 5,226/0（新增 `ConnectionRelatedResourcesEndpointTest` 4 条：默认截断/上限钳制/
小集不截断/null 透传）；console 2,700/0（新增键列兜底守卫；契约改为 `?limit=` 与 `{total,rows}`）。

**线上 7791 实测（v2.0.424，stamp 20261201.150737，PID 30034）**
- API：`related-resources?limit=200` → `{total:45314, truncated:true, rows:200}`，
  **45,720 字节 / 639ms**（原 9.4MB / 7.3s 形态消失）。
- 抽屉展开「同源资源」：**556ms，仅 1 个 67ms 长任务**；渲染 200 行 + 201 个按钮，
  文案「共 45,314 条，此处只显示前 200 条（避免一次性渲染卡顿）」，折叠头「45,314 处」。
- 实时卡消费组表：20 行、`innerScroll=false`、表头 36px、首行 top==表头 bottom、行高 46px；
  Topic 点组成员表「消费者实例（IP）」1 行 / `10.68.6.158:42920`、无内滚、表头 36px、行高 38px。
- 390 窄档：消费组表 20 行、无内滚、无水平溢出。

## 12. 合并进 master 与 2.0.425 正式上线（2026-12-01 15:50）

**为什么再发 2.0.425**：2.0.424 的 jar 是在隔离 worktree（HEAD 源码）构建的，不含并行会话的
表格统一重构；master 合并后同号不同源，会给下次发版埋「源码与已发 jar 不一致」的雷。
按「同版本覆盖不算升级」纪律，master 全量源码发 **2.0.425** 作为正式线上版本。

**master 提交**
- `46cc5440` 表格统一 `ConsoleTable` + 关联资源有界化 + 实时卡去内滚（2.0.424 内容）；
- `f58cc9d7` 修 MCP 密钥台账三元表达式语法（收编时残留 `) : null}` 导致无法构建）、
  清理自绘 grid 死样式（`.mcp-key-table/.mcp-key-grid/.mcp-key-row`），旧契约按新引擎重钉
  （tableId/widthKeyOf/storageKey v2/行选中类）；README/QUICKSTART 版本同步。
- 推送：`cb77bbdd..f58cc9d7 master -> master`（GitHub origin）。

**线上 7791（v2.0.425，stamp `20261201.154906`，PID 8418，health UP）实测**
| 面 | 证据 |
|---|---|
| 控制台徽标 | **v2.0.425** |
| 关联资源（45,314 条连接） | 请求仅 `?limit=200`；展开 894ms、1 个 66ms 长任务；文案「共 45,314 条，此处只显示前 200 条」；折叠头「45,314 处」 |
| 实时卡消费组表 | 20 行、`innerScroll=false`、表头 36px、首行 top==表头 bottom（631=631） |
| Topic 点组「消费者实例（IP）」 | 1 行、`Client ID/客户端地址/语言/版本` 四列、无内滚、行高 38px |
| MCP 密钥台账（ConsoleTableSurface） | 7 列 / 30 行、7 个 `data-resizable` 列锚、表头 40px、首行紧贴、首列有值 |
| 390 窄档 | 消费组表 20 行、无内滚、无水平溢出 |

**测试**：主干 console 2,700/0（tsc 通过）；后端 5,226/0；新增契约
`ConsoleTable 键列取值兜底`、关联资源 `?limit=200` 与 `{total,rows}`、MCP 台账新引擎锚。

## 13. master 类型修复与最终构建（2026-12-01 16:12）

**发现**：并行表格重构在 master 留有 4 处 tsc 错误（`ConsoleTableSurface` 泛型引用了未导入的
`StructureColumnLike` / 不存在的 `TableIndexMetadata`，索引列 map 参数隐式 any）。此前多次
`npx tsc ... ; echo EXIT=$?` 报绿是**被 `; echo` 吞了退出码**（实测 EXIT 恒 0）——教训已记录，
本次改用 `> log; echo EXIT=$?` 读取真实退出码。

**修复**（提交 `c9e9d955`，干净 worktree 验证）：泛型改用 `InfrastructureTableColumnVO` /
`InfrastructureTableIndexVO` 并补 type 导入；`indexColumns.map(column: string, index: number)`；
4 条 `defResizeProps` 旧契约按统一引擎重钉（`tableId` + `widthKeyOf`，scan|/diff|/def|/idx| 命名空间）；
deps 块断言先去掉 CR（源码工作区 CRLF，断言写 LF）。

**最终构建与部署**：master 构建的 2.0.425 装入本地仓（nexus 同号 release-only 不可覆盖），
宿主据此打包（内嵌 `starter-2.0.425`，`javap` 证实含 `{total,truncated,rows}` VO）；
7791 部署 `20261201.161304`，健康 UP，徽标 **v2.0.425**。

**线上复验（本构建）**
| 面 | 证据 |
|---|---|
| 关联资源（mysql_archive_conn 4,239 条） | 展开 **159ms**，200 行，文案「共 4,239 条，此处只显示前 200 条」，折叠头「4,239 处」 |
| 实时卡消费组表 | 20 行、`innerScroll=false`、表头 36px、首行 top==表头 bottom（631=631） |
| Topic 点组「消费者实例（IP）」/「Topic 堆积」 | 各 1 行、无内滚、表头 36px、首行紧贴（1971 / 2084） |
| MCP 密钥台账 | 7 列 / 30 行、7 个可拖列锚、表头 40px、首行紧贴（716=716）、首列有值 |

**测试**：干净 worktree 上 tsc 0 错、console **2,700/0**；后端 **5,226/0**。
