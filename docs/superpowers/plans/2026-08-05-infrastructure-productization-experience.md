# 基础设施连接中心与资源定位极致产品化计划

> 日期：2026-08-05
> 分支：codex/infrastructure-validation
> 范围：前端为主，后端桥接为辅；不触碰 §4 红线
> 依据：资源中心审计（ResourceLocatorPage.tsx 2100+ 行）、连接中心审计（ConnectionsPage.tsx 3200+ 行）、后端暗能力盘点（2 Controller / 6 VO / 凭证策略链）

## 0. 三大核心发现

1. **后端能力远超前端暴露面**——权限证明系统（PROVEN_OBSERVE_ONLY）、批量多格式导出（10+ 格式 ZIP）、连接健康指标（延迟/新鲜度/复用窗口）均为现成弹药，前端未充分消费。
2. **信息密度严重过载**——资源定位首屏最多堆 9 层 Alert，连接中心堆 6 层 Alert + 10 KPI + 9 筛选器，表格被压到很下方，认知负担极高。
3. **凭证策略已实现但未桥接**——SecretAccessPolicy + CapabilityClassifier 的精细生产凭证策略只在连接中心生效，资源定位 detail VO 无 capabilities 字段，safeAttributes 实测为空。

## 1. 波次划分（按价值密度 / 工作量 / 风险排序）

### 波次 1：信息降噪与合规徽章（高价值 · 小中工作量 · 低风险）

**目标：** 让首屏可用、让合规能力被看见。这是用户体验的"地基"。

#### 1.1 Alert 信息分层合并
- **现状：** 资源定位页 L1727-1888 最多同时堆 9 个条件 Alert（实时搜索/生产/筛选chip/概述/粒度/错误/选项失败/实时结果/无来源）；连接中心堆 6 层。
- **方案：** 引入 `AlertPriorityQueue`——将 Alert 分为 critical（错误/降级/无来源）/ warning（生产只读/实时搜索受限）/ info（概述/粒度/筛选chip）三级；同级合并为单个折叠 Alert，critical 常驻顶部，warning/info 默认折叠可展开。
- **交付：** `resourceLocatorView.ts` 新增 `prioritizedAlerts(state)`；前端渲染改为最多展示 1 critical + 1 warning（折叠）+ 1 info（折叠）。
- **验收：** 首屏表格可见区域上移 ≥30%；无错误时首屏 ≤2 个 Alert。
- **红线检查：** 生产只读 Alert 不可被降级到 info（必须 warning 级以上）。

#### 1.2 权限证明徽章（PROVEN_OBSERVE_ONLY 可视化）
- **现状：** 后端 `PermissionProofService` 自动执行 SHOW GRANTS/PG 授权查询，得出 PROVEN_OBSERVE_ONLY（证明只读）/ PROVEN_READ_WRITE（证明有写）/ UNPROVEN / UNVERIFIABLE，TTL 24h，fail-closed。前端仅在导出预检时被动消费，无醒目展示。
- **方案：** 连接中心列表和抽屉新增「权限证明」徽章列：
  - `PROVEN_OBSERVE_ONLY` → 绿色盾牌徽章 + Tooltip「已验证只读 · 剩余 XXh」（取自 verificationReusableUntil）
  - `PROVEN_READ_WRITE` → 红色徽章 + Tooltip「检测到写权限 · 生产交付受保护」
  - `UNPROVEN`/`UNVERIFIABLE` → 灰色徽章 + Tooltip 文案
- **交付：** `connectionCapabilities.ts` 新增 `permissionProofBadge(conn)` 返回 `{color, icon, label, tooltip}`；列表列 + 抽屉行为边界段渲染。
- **验收：** 有 proof 的连接一眼可辨读写性；过期 proof 显示倒计时。
- **红线检查：** 徽章只读展示，不触发任何后端写操作；不绕过 requireHandoffAllowed。

#### 1.3 生产资源行级差异化
- **现状：** prod 资源在资源定位列表/抽屉里与测试环境外观一致，仅靠顶部 Alert 提示，行级心智强化不足。
- **方案：**
  - 资源定位列表：当行内任一 location 属 prod 时，行首加「锁」角标 + 淡红底色（rgba 而非纯色，遵循浅色主题）。
  - 抽屉定位概览：prod location 行加 `Tag color="warning">生产·仅观测</Tag>` + 禁用「在此处找连接」按钮（prod 不下发坐标）。
  - 连接中心列表：环境列 prod 已有 warning Tag（保留），凭据状态 `PRODUCTION_SECRET_BLOCKED` 行整行加禁写底纹。
- **验收：** prod 资源在列表中视觉可辨，无需读文字即知是生产。
- **红线检查：** 不改变任何行为（只是视觉），不暴露生产坐标（红线 #7），不启用写操作。

---

### 波次 2：可读性与可交互性提升（高价值 · 中工作量 · 低风险）

**目标：** 让数据好读、让高频操作顺手。本波次纳入「每类资源差异化」与「混合资源分桶展示」两个核心维度。

#### 2.0 资源类型能力矩阵（设计依据，来自 scanner 层真实能力）

| 产品族 | 架构族 | scanner 支持的资源粒度 | 可做的产品化形态 |
|--------|--------|----------------------|----------------|
| MYSQL / POLARDB_MYSQL | DATABASE | INSTANCE→DB→TABLE | 表结构(列/索引/备注)、数据字典 |
| POSTGRESQL / POLARDB_PG | DATABASE | INSTANCE→DB→SCHEMA→TABLE | 表结构(列/索引/备注)、数据字典 |
| ELASTICSEARCH | SEARCH | INSTANCE→**INDEX+ALIAS+DATA_STREAM** | 索引清单、别名映射、数据流 |
| KAFKA | MESSAGING | INSTANCE→**TOPIC+CONSUMER_GROUP** | Topic 清单、消费组 |
| ROCKETMQ | MESSAGING | INSTANCE→**TOPIC+CONSUMER_GROUP** | Topic 清单、消费组 |
| REDIS | CACHE | INSTANCE（无子资源） | 仅实例拓扑/凭证 |
| RDS / POLARDB(legacy) | DATABASE | 归一化为 MYSQL | 同 MYSQL |

**⚠️ 重要纠正（2026-08-05）：** 上一版矩阵基于 `NacosConnectionProvider#supports()`（发现层）把 ES/Kafka/RocketMQ 标成"仅 INSTANCE"是**错误**的。scanner 层（`ElasticsearchResourceScanner`/`KafkaResourceScanner`/`RocketMqResourceScanner`）连上实例后会真正枚举 INDEX/TOPIC 等子资源。差异：发现层只看 Nacos 配置能发现什么；scanner 层看连上实例后能下钻到什么。

**产品化启示（修正版）：**
- 每类资源的详情抽屉应按其资源粒度差异化：DB 看表结构、ES 看索引/别名/数据流、MQ 看 Topic/消费组
- 混合列表需按架构族（DATABASE/SEARCH/MESSAGING/CACHE）分桶展示
- 只读账号（ro_passwd）仅存在于 MYSQL/POSTGRESQL 家族 → 「只读可交付」徽章只对该族资源出现

#### 2.0.1 每类资源差异化验证
- **现状：** 资源定位详情抽屉对各类资源展示同一套「结构变体/物理分片」Tab 模板，对 ES/Kafka/Redis 等是错配。
- **方案：** 按架构族 × 资源粒度切换详情布局：
  - DATABASE 族：保留完整「结构变体 + 字段结构 + 索引 + 数据字典」Tab
  - SEARCH 族（ES）：展示「索引清单 + 别名映射 + 数据流」Tab，隐藏表结构
  - MESSAGING 族（Kafka/RocketMQ）：展示「Topic 清单 + 消费组」Tab
  - CACHE 族（Redis）：聚焦「实例拓扑 + 连接能力 + 凭证」，无子资源 Tab
- **验收：** 打开 ES INDEX 不出现「表结构」Tab；打开 Kafka TOPIC 看到 Topic 详情；MySQL 表保留全部结构能力。

#### 2.0.2 混合资源分桶展示
- **现状：** 资源定位列表把所有产品类型平铺混排，无分组；用户难以快速定位"数据库资源"或"消息队列资源"。
- **方案：** 列表顶部新增架构族分桶 Tabs（全部 / 数据库 / 缓存 / 搜索 / 消息队列），或列表内按架构族渲染分组头。分桶含计数徽章。切换分桶等同于预设 productTypes 筛选 + URL 参数（`arch=DATABASE`）。
- **验收：** 点「数据库」仅见 MYSQL/PG 系；点「消息队列」仅见 KAFKA/ROCKETMQ；分桶状态可被 URL 复现。

#### 2.0.3 只读可交付徽章（按族差异化）
- **方案：** 基于 (productType, credentialMode, proofStatus) 三元组渲染：
  - MYSQL/PG 族 + READ_ONLY_PREFIX + PROVEN_OBSERVE_ONLY → 绿色「只读可交付」
  - MYSQL/PG 族 + READ_WRITE_PREFIX → 蓝色「读写账号（受保护）」
  - 非数据库族（无 ro_passwd 机制）→ 不显示该徽章，避免误导

#### 2.1 字段类型特化展示

#### 2.1 字段类型特化展示
- **现状：** columnType 格式化（resourceLocatorView.ts L218-228）对 varchar(255)/decimal(10,2) 友好，但 JSON/TEXT/ENUM/BLOB 等无特化，类型列信息密度低。
- **方案：** 新增 `columnTypePresentation(type, length, precision, scale)`：
  - JSON/BLOB/TEXT → 带 `CodeOutlined` 图标的徽章
  - ENUM → 可点 Tag 展开枚举值（若 columnComment 含 enum 定义）
  - DECIMAL → `decimal(p,s)` 紧凑展示
  - 带主键标记的列行加金色 PK 角标
- **验收：** 表结构 Tab 一眼区分大字段类型；主键列视觉突出。

#### 2.2 列表多列排序
- **现状：** 资源定位仅 instanceCount/lastSeenAt 两列前端排序；无法按物理成员数/变体数/环境覆盖数排序找重点资源。
- **方案：** 扩展排序列：physicalResourceCount / structureVariantCount / environments.length（前端排序，因 pageSize ≤100）；连接中心新增按 latencyMs / verificationReusableUntil 排序。
- **验收：** 用户可按「环境覆盖最广」「结构变体最多」快速定位重点资源。

#### 2.3 关联连接跳转保留上下文
- **现状：** 资源定位抽屉关联连接子表跳转（L1039-1042）固定用 `?instances=${logicalResourceName}`，丢失具体 connectionId。
- **方案：** 跳转 URL 改为 `?connectionId=${conn.connectionId}&instances=${logicalResourceName}`；连接中心识别 connectionId 参数后自动定位并高亮该行。
- **验收：** 从资源定位跳到连接中心后，目标连接可见且高亮。

#### 2.4 复制成功提示拆分
- **现状：** connectionSecretActions.ts L198 单条提示塞了动作结果 + 剪贴板安全提醒，过长。
- **方案：** 拆为 `messageApi.success('已复制到剪贴板')` + 独立的 `messageApi.warning('用后请覆盖剪贴板')` 次要提示（3s 后自动消失）。
- **验收：** 复制反馈简洁明了。

---

### 波次 3：凭证工作台桥接（高价值 · 大工作量 · 中风险）

**目标：** 实现你的核心诉求——资源定位直接集成连接中心的 reveal/copy/export 全套凭证动作。

#### 3.1 resourceKey → connectionId 桥接
- **现状：** 资源定位基于 resourceKey，连接中心基于 connectionId；location 有 registrationAlias/instanceId/group/dataId 但无 connectionId。
- **方案：**
  - 后端：`InfrastructureResourceLocatorServiceImpl.detail()` 构造 location VO 时，对每个 location 反查关联连接，填充可选 `connectionId` 字段（通过 resolver 解析）。
  - 安全：生产环境的 location 仍不下发坐标（红线 #7），但可下发 connectionId（仅用于触发受控的 reveal/copy）。
  - VO：`InfrastructureResourceLocationVO` 新增 `String connectionId`（可空）。
- **验收：** 抽屉里每个 location 显示其关联连接的 connectionId（若可解析）。
- **红线检查：** 不暴露任何坐标给 prod；connectionId 仅用于受控凭证操作。

#### 3.2 凭证能力字段透传
- **现状：** 资源定位 detail VO 无 capabilities；safeAttributes 实测空。
- **方案：**
  - detail VO 新增 `capabilities` 字段（复用 InfrastructureConnectionCapabilities 结构）。
  - service 层对每个 location 的关联连接调用 `capabilityClassifier.classify()`，聚合后透传。
  - 前端抽屉渲染能力标签：READ_ONLY/METADATA_ONLY/RESTRICTED + reasonCode。
- **验收：** 用户在资源定位抽屉即可看到「只读可交付」/「读写受保护」/「仅元数据」标签。

#### 3.3 受控凭证动作
- **方案：** 抽屉每个 location 卡片新增动作按钮（依据 capabilities.allowedActions）：
  - REVEAL_SECRET → 复用连接中心 `POST /connections/{id}/secret/reveal`
  - COPY_CONNECTION → 复用 `POST /connections/{id}/secret/copy`
  - EXPORT_CREDENTIALS → 跳转连接中心导出 Modal 并预选该连接
  - 生产只读账号显示「获取只读账号」按钮，读写账号显示禁用态「生产凭证受保护」
- **验收：** 只读账号可一键获取 ro_passwd；读写账号按钮禁用且有 Tooltip 说明。
- **红线检查：** 全部走现有 requireHandoffAllowed 链路；PROVEN_READ_WRITE 对 prod 无条件拒绝；不新增任何绕过。

---

### 波次 4：产品化跃迁（中高价值 · 大工作量 · 中风险）

**目标：** 从"好用"到"惊艳"。

#### 4.1 资源血缘拓扑图
- 利用 location 的 shardPattern / instance / environment 做实例级拓扑可视化（树或力导向图）。
- 可视化展示「逻辑资源 → 物理实例」的血缘关系。

#### 4.2 连接健康画板
- 后端已有 connectivityStatus / latencyMs / stale / snapshotVersion / verificationReusableUntil。
- 前端做成新鲜度仪表盘 + 复用窗口倒计时 + 延迟分布直方图。

#### 4.3 导出格式风险徽章分级
- 预检 Modal 的 formatRisks 做成 RISK_SHORT_LIVED_SECRET 等风险徽章，按高/中/低染色。

#### 4.4 数据字典导出
- 表结构 Tab 新增「导出数据字典」按钮，支持 Markdown / Excel 格式导出表结构（含表备注 + 字段备注 + 索引）。

#### 4.5 预检 Modal 信息重构
- 7 个去重指标 + 7 个分类计数 + 明细表 + 受限原因 + Provider 分布 + 审计回执 → 分 Tab / 分步呈现。

## 2. 实施约束

### 不可触碰的红线（继承自交割 §4）
1. 生产仅 OPTIONS/SEARCH/DETAIL，无 CONSOLE_LINK
2. VERIFY/REFRESH/LIVE_SEARCH/DEEP_SCAN 继续要求 config 权限
3. 观测开关关闭时生产行为逐字一致
4. Nacos 数据面三道拦截不动
5. requireLiveSearchEnvironment 对 prod 无条件拒绝
6. requireConnectionDataId 的 (prd|prod|production) 正则不改
7. 生产环境不下发 Nacos 坐标到前端
8. verifyResolved 完全不动

### 本计划新增的护栏
9. 权限证明徽章只读展示，不触发后端写
10. 凭证工作台桥接全部复用现有 reveal/copy/export 端点，不新增端点
11. connectionId 仅用于受控凭证操作，不暴露坐标给 prod
12. 所有视觉差异化不改变行为语义

## 3. 验收门禁

每个波次完成后必须通过：
- 后端：`mvn -o "-Dtest=*Infrastructure*" test` 全绿
- 前端：`npx tsc -p tsconfig.app.json --noEmit` 退出码 0
- 前端：`node --test --test-reporter=tap "tests/*.test.ts"` 全绿（当前基线 354 pass）
- 前端：`npm run build` 成功

## 4. 建议执行顺序

**先做波次 1**（信息降噪 + 合规徽章 + 生产差异化）——这是地基，立竿见影，风险最低。
**再做波次 3**（凭证工作台桥接）——这是你的核心诉求，但依赖波次 1 的徽章组件。
**波次 2 和波次 4** 可穿插进行。

---

_本计划基于 2026-08-05 三份并行审计报告，详尽引用见各波次章节。_
