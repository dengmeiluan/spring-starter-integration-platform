# 基础设施需求逐项追踪矩阵

更新时间：2026-07-31

## 1. 用途

本文不重复改写需求正文。需求的唯一正文事实源是：

```text
docs/handoffs/infrastructure-requirements-baseline.md
```

本文为基线中的每一个 ID 指定主责阶段和最终证据。它只证明“需求已经被登记并分配”，不代表实现已经完成。最终交付必须另行按 121 个 ID 给出 `PASS / FAIL / BLOCKED` 和当前证据。

状态口径：

- `详细计划已落盘`：已有可串行执行的 Task 和测试步骤。
- `阶段已分配`：路线图已经确定主责阶段，但详细实施计划尚未创建。
- `持续约束`：所有阶段都必须遵守，不能等到最终验收才检查。
- `待真实验收`：不能用 mock、旧日志或历史截图代替。

## 2. 计划文件事实

| 阶段 | 当前事实 | 文件 |
|---|---|---|
| Plan 1 持久化事实底座 | 已执行完成：Task 1-9 与 Completion Gate 全部通过（2026-07-31 真实重启与浏览器验收） | `docs/superpowers/plans/2026-07-31-infrastructure-persistent-fact-foundation.md` |
| Plan 2 产品能力与凭据交付 | 详细计划已落盘并执行完成：Task 10 验收与 Completion Gate 通过（2026-07-31，48 个 infra 测试类 846/846 GREEN，浏览器 reveal/copy 真实验收，96 条 prod 记录 fail-closed 实测） | `docs/superpowers/plans/2026-07-31-infrastructure-capability-handoff.md` |
| Plan 3 结构快照与逻辑归并 | 阶段已分配；详细计划文件尚未创建 | 计划文件名保留为 `docs/superpowers/plans/2026-07-31-infrastructure-logical-resource-merge.md` |
| Plan 4 用户任务工作台与真实验收 | 阶段已分配；详细计划文件尚未创建 | 计划文件名保留为 `docs/superpowers/plans/2026-07-31-infrastructure-user-task-workbench.md` |

在 Plan 3-4 的详细计划真正创建并通过自审前，不得把“阶段已分配”表述成“已经规划完成”或“已经实现”。

Plan 2 阶段完成声明的范围：本文 2. 节把 Plan 2 状态更新为“执行完成”，指 Plan 2 详细计划里的 Task 1-10 与 Completion Gate 已在 2026-07-31 跑完，证据集中在 `docs/superpowers/plans/2026-07-31-infrastructure-capability-handoff.md` 的 Task 10 与 Plan 2 Evidence 小节。这并不等于本文 4-12 节里所有 Plan 2 主责 ID 都已逐项给出 PASS 与当前证据；那部分仍需按 13. 机械完整性门槛的口径，为 121 个 ID 逐项补 PASS/FAIL/BLOCKED 与证据。

## 3. 执行约束追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| EXEC-01 | 持续约束 | 每次续接的工作树绝对路径、当前分支和 `git status --short --branch` |
| EXEC-02 | 持续约束 | 交付 diff 保留既有改动；无 reset/clean/checkout 覆盖/切分支记录 |
| EXEC-03 | 持续约束 | 命令、真实扫描和浏览器任务串行或低并发的执行记录 |
| EXEC-04 | 持续约束 | Python 命令使用固定 Python 3.11 路径 |
| EXEC-05 | 持续约束 | 未读取或输出 `.env`；数据库操作只经 `db_tool.py` 自动加载 |
| EXEC-06 | 持续约束 | 文档、diff、日志和测试产物敏感模式扫描无真实秘密或配置正文 |
| EXEC-07 | Plan 4 | 路由、菜单和浏览器验收仅有一个连接中心及一个资源定位主入口，无 V2 心智 |
| EXEC-08 | 持续约束 | 每项变更可追溯到需求 ID、RED/GREEN 测试和当前验证输出 |

## 4. 安全与权限追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| SAFE-01 | Plan 2 + Plan 3 | 全部 verifier/scanner/action 的只观察行为测试和真实审计 |
| SAFE-02 | Plan 2 | Kafka/RocketMQ/RabbitMQ 不消费、不 ACK、不声明、不发布的契约测试 |
| SAFE-03 | Plan 2 | Redis/ES/OSS/Milvus 不执行写探针的产品级测试 |
| SAFE-04 | Plan 3 | 资源扫描器只读目录和结构元数据，不读取业务正文的查询审计 |
| SAFE-05 | Plan 2 + Plan 4 | 测试环境有权限用户的短时凭据交付、确认和审计流程 |
| SAFE-06 | Plan 2 + Plan 4 | 生产观察权限证明通过；写入/消费/管理型凭据单条与批量均阻断 |
| SAFE-07 | Plan 2 | `platformActionProfile` 与 `credentialHandoffProfile` 独立模型和测试 |
| SAFE-08 | Plan 2 | 连通性与权限证明分列、分状态、分判定测试 |
| SAFE-09 | Plan 2 | 数据库及其他产品的只读授权证明覆盖允许与拒绝证据 |
| SAFE-10 | Plan 1 + Plan 2 | 证据缺失/过期/未知授权时 reveal/copy/export fail closed |
| SAFE-11 | Plan 1 + Plan 2 + Plan 4 | 重新鉴权、二次确认、`no-store`、过期清除和浏览器存储/DOM 检查 |
| SAFE-12 | Plan 2 | 单条与批量交付安全审计存在且不含秘密正文 |
| SAFE-13 | Plan 1 + Plan 2 | 前端只提交稳定 ID；服务端重解析且拒绝任意端点/账号/命令输入 |
| SAFE-14 | Plan 3 + Plan 4 | view-only 用户可定位生产资源，但响应、DOM 和日志无凭据或配置正文 |
| SAFE-15 | 持续约束 | 交接、代码、测试、脚本和截图中无登录账号或管理员密码 |

## 5. 环境与 Provider 追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| ENV-01 | Plan 2 | 五个固定来源域的服务端注册契约和 UI 筛选项 |
| ENV-02 | Plan 2 | 阿里云 QA 仅三个允许命名空间的启动契约和真实扫描统计 |
| ENV-03 | Plan 2 | 阿里云 UAT 固定映射的启动契约和真实来源验证 |
| ENV-04 | Plan 2 | 腾讯云 QA/UAT 客户端、缓存、状态和凭据隔离测试 |
| ENV-05 | Plan 2 | 阿里云生产独立凭据域及不继承测试 reveal/copy/export 的测试 |
| ENV-06 | Plan 2 | `dev/qa/uat -> TEST`、`prod -> PROD` 的不可覆盖映射测试 |
| ENV-07 | Plan 2 | Provider 客户端缓存键包含凭据域/Provider/产品/区域的测试 |
| ENV-08 | Plan 1 + Plan 2 | Nacos 数据面状态与下游目标状态分别持久化和展示 |
| ENV-09 | Plan 1 + Plan 4 | 阿里云 QA 来源可用但目标下架/不可达的独立分类和用户文案 |
| ENV-10 | Plan 4 | 五来源逐一低并发真实读取的脱敏统计报告 |
| ENV-11 | Plan 2 | 五别名、环境、Provider、实例和命名空间映射的启动契约测试 |

## 6. 解析能力追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| PARSE-01 | Plan 2 + Plan 4 | 全量文件 reasonCode 盘点、修复数和剩余外部阻塞数 |
| PARSE-02 | Plan 2 | 失败响应只含 reasonCode、解析器、字段名和行动说明的测试 |
| PARSE-03 | Plan 2 | properties 分隔/注释/key-only/转义及嵌套前缀聚合测试 |
| PARSE-04 | Plan 2 | RocketMQ 字段、空值、凭据、格式和不可达分类测试 |
| PARSE-05 | Plan 2 | RabbitMQ 真实脱敏字段变体和账号密码提取测试 |
| PARSE-06 | Plan 2 | 全空 key-only 分类为未配置/可能未购买的测试 |
| PARSE-07 | Plan 2 | 来源可读、端点保留、目标下架/不可达独立状态测试 |
| PARSE-08 | Plan 2 | `UNSUPPORTED_PRODUCT` 与 `UNVERIFIABLE` 分流测试 |
| PARSE-09 | Plan 2 | 注册产品及数据库方言的参数化解析测试 |
| PARSE-10 | Plan 2 | 单一产品注册表驱动解析、能力、验证、导出和定位的契约测试 |
| PARSE-11 | Plan 1 + Plan 2 | 全量刷新忽略当前页面搜索/筛选的测试 |
| PARSE-12 | Plan 2 + Plan 4 | 每类剩余失败的真实脱敏 RED/GREEN 样本和最终统计 |
| PARSE-13 | Plan 4 | KPI、筛选数量和行级状态同源一致性测试 |

## 7. 连接中心追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| CONN-01 | Plan 4 | 五类角色高频任务首屏可完成的浏览器验收 |
| CONN-02 | Plan 4 | 关键字段分列、宽表滚动和真实数据截图/DOM 断言 |
| CONN-03 | Plan 2 + Plan 4 | Nacos 安全地址/坐标与 Spring Boot 配置生成测试 |
| CONN-04 | Plan 4 | 详情/菜单按字段复制且无单元格按钮海的交互验收 |
| CONN-05 | Plan 4 | 表头无重叠、表体内部滚动、`window.scrollY=0` |
| CONN-06 | Plan 4 | 跨页稳定选择、全选筛选结果和稳定 ID 预检测试 |
| CONN-07 | Plan 2 + Plan 4 | 基础设施身份去重、引用计数和保留来源模式测试 |
| CONN-08 | Plan 2 + Plan 4 | Provider 差异矩阵、缺失项和迁移调试集验收 |
| CONN-09 | Plan 2 + Plan 4 | 各产品与目标工具格式注册和真实导入/解析验收 |
| CONN-10 | Plan 2 + Plan 4 | Spring Boot 2.3.12 `.properties` 与新版配置兼容测试 |
| CONN-11 | Plan 2 + Plan 4 | Nacos 配置坐标、占位符和无硬编码秘密测试 |
| CONN-12 | Plan 2 + Plan 4 | Python/通用格式、风险等级和短时秘密声明测试 |
| CONN-13 | Plan 2 + Plan 4 | 批量预检、去重/跳过原因和高风险默认不选测试 |
| CONN-14 | Plan 1 + Plan 2 + Plan 4 | “可直接使用”综合判定与无可用项下一步文案测试 |
| CONN-15 | Plan 2 + Plan 4 | 平台观察能力与外部凭据能力并列展示测试 |
| CONN-16 | Plan 1 + Plan 2 + Plan 4 | 解析/定位/连通/权限/秘密策略五类事实分开展示 |
| CONN-17 | Plan 1 + Plan 4 | 未配置、下架、沿用旧结果、缺字段、未证明、过期等状态验收 |
| CONN-18 | Plan 4 | 四主题与窄屏可读性、操作性浏览器验收 |
| CONN-19 | Plan 4 | 所有 KPI/分类可点击且与后端同源筛选一致 |

## 8. 快照、刷新和性能追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| SNAP-01 | Plan 1 + Plan 3 | 连接与资源页面默认读取 QuoteHub 本地事实表 |
| SNAP-02 | Plan 1 | `BUILDING -> PUBLISHED -> SUPERSEDED` 原子发布事务测试 |
| SNAP-03 | Plan 1 | 刷新失败不清空已发布事实且无先 truncate 行为 |
| SNAP-04 | Plan 1 | `L1 -> PUBLISHED DB -> external discovery` 顺序测试 |
| SNAP-05 | Plan 1 | 重启后从数据库恢复快照和 Locator 的真实验收 |
| SNAP-06 | Plan 1 | 每小时调度、手动同管线和重入保护测试 |
| SNAP-07 | Plan 1 + Plan 4 | 刷新时旧表与 KPI 保持可用、局部进度显示 |
| SNAP-08 | Plan 1 | 本次尝试与最近成功独立持久化测试 |
| SNAP-09 | Plan 1 | codec、DDL 和数据检查证明无秘密/正文/生成文件 |
| SNAP-10 | Plan 1 | 历史保留和清理不影响当前发布版本的测试 |
| SNAP-11 | Plan 3 | 物理事实、结构快照和逻辑归并独立异步发布测试 |
| SNAP-12 | Plan 4 | 三次进入页面的 bootstrap/首批/可交互时间测量 |

## 9. 资源定位追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| RES-01 | Plan 3 + Plan 4 | 全环境/Provider 搜索及来源、连接和下一步展示 |
| RES-02 | Plan 3 | 各资源类型注册、扫描和查询参数化测试 |
| RES-03 | Plan 3 | PostgreSQL 普通 VIEW 排除、物化视图正确分类测试 |
| RES-04 | Plan 3 + Plan 4 | DDL/定义、字段、默认值、注释、索引表达式完整验收 |
| RES-05 | Plan 3 | 独立版本化结构快照且无业务数据行的存储契约 |
| RES-06 | Plan 3 + Plan 4 | 逻辑主列表和完整物理成员展开验收 |
| RES-07 | Plan 3 | 本地全量事实多证据归并测试 |
| RES-08 | Plan 3 | 同名不同结构/父路径/业务库反例不自动合并测试 |
| RES-09 | Plan 3 | 归并版本、成员、候选、置信度、证据和拒绝理由审计 |
| RES-10 | Plan 3 + Plan 4 | 逻辑分页总数、物理成员数和漂移统计一致性 |
| RES-11 | Plan 4 | 详情抽屉所有分区和下一步交互验收 |
| RES-12 | Plan 2 + Plan 4 | 安全筛选跳转及连接中心重新鉴权测试 |
| RES-13 | Plan 3 | 所有注册产品 SOURCE_LOCATION fallback 和失败保留测试 |
| RES-14 | Plan 3 + Plan 4 | bootstrap/局部查询分离且筛选分页不清空已有结果 |
| RES-15 | Plan 4 | 个人视图保存、恢复和清空回任务默认值测试 |

## 10. 交互体验追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| UX-01 | Plan 2 + Plan 4 | KPI/表格/筛选/详情同源且 UNKNOWN 被行动分类替代 |
| UX-02 | Plan 1 + Plan 4 | 稳定尺寸的总体与来源刷新进度验收 |
| UX-03 | Plan 1 + Plan 4 | 错误说明含事件、影响、快照时间和下一步 |
| UX-04 | Plan 2 + Plan 4 | 下架/全空/真缺字段三类行动文案分别验证 |
| UX-05 | Plan 4 | 上下文复制与轻反馈、无永久按钮海 |
| UX-06 | Plan 4 | 一个主动作、更多菜单、图标和 tooltip 验收 |
| UX-07 | Plan 4 | 1440x900 与 390x844 无重叠/遮挡/溢出 |
| UX-08 | Plan 1 + Plan 4 | 无快照骨架和有快照后台刷新状态验收 |
| UX-09 | Plan 2 + Plan 4 | 抽屉/筛选/WebSocket 重连后的安全上下文重入测试 |
| UX-10 | Plan 4 | 五类角色文案可理解性与内部异常隐藏验收 |

## 11. 真实验收追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| VERIFY-01 | Plan 4 | 真实来源、真实快照表和真实浏览器报告 |
| VERIFY-02 | Plan 4 | REAL/E2E 目录、状态和凭据域隔离检查 |
| VERIFY-03 | Plan 4 | 五来源 Namespace/Group/DataId 脱敏统计 |
| VERIFY-04 | Plan 4 | 解析失败类别逐项真实脱敏样本报告 |
| VERIFY-05 | Plan 1 + Plan 4 | 发布版本、后端重启和无请求内发现证据 |
| VERIFY-06 | Plan 1 + Plan 4 | 来源失败仍保留上次成功版本的证据 |
| VERIFY-07 | Plan 2 + Plan 4 | 测试读写交付、生产观察交付和 view-only 隔离证据 |
| VERIFY-08 | Plan 2 + Plan 4 | 全部批量、去重、迁移和工具格式验收 |
| VERIFY-09 | Plan 3 + Plan 4 | 普通表、分片、漂移反例、物化视图和消息资源验收 |
| VERIFY-10 | Plan 3 + Plan 4 | DDL/定义、默认值、注释、索引表达式复制核对 |
| VERIFY-11 | Plan 4 | 两视口布局、滚动、刷新稳定和秘密残留检查 |
| VERIFY-12 | Plan 4 | 完整测试、compile、build、diff check 和浏览器实际输出 |
| VERIFY-13 | 持续约束 | 每个完成声明链接当前文件、测试、数据库或浏览器证据 |

## 12. 数据库与生命周期追踪

| ID | 主责 | 必须留下的证据 |
|---|---|---|
| DB-01 | 每个含 DDL 的阶段 | 实时 schema、具体表名/SQL 文件和该批次精确批准记录 |
| DB-02 | 每个含 DDL 的阶段 | 幂等 CREATE/ALTER 且无 DROP/TRUNCATE 的脚本检查 |
| DB-03 | Plan 1 + Plan 2 + Plan 3 | 各事实/结构/归并/审计表职责和敏感字段禁用契约 |
| DB-04 | Plan 1 + Plan 2 + Plan 3 | 保留周期、清理任务和当前发布版本保护测试 |
| DB-05 | 每个含 DDL 的阶段 | 执行后 columns/indexes/FK/唯一约束/敏感字段核对 |

## 13. 机械完整性门槛

交付前必须运行检查，至少证明：

1. 需求基线恰好包含 121 个唯一 ID，分类数量为 `8/15/11/13/19/12/15/10/13/5`。
2. 本文恰好包含同一组 121 个唯一 ID；没有缺失、额外 ID 或重复行。
3. Plan 1 的每个 Task 显式列出覆盖 ID。
4. Plan 2-4 创建后，每个 Task 也必须显式列出覆盖 ID，并反向更新本文主责映射。
5. 最终验收报告为 121 个 ID 逐项给出状态和证据，不能只按功能模块写总结。

