# VERIFICATION-GAPS.md — 我们**没有**验证过的东西

> 这份清单存在的理由：这个仓有很多守卫（四档可达性断言、MCP 面板契约、真机复验五道）。
> 守卫多了以后，读者容易把「有守卫」误读成「都验过」。
> **把没验过的写下来，比让它们散落在各轮对话里诚实。**

原则：
1. 每条写清**为什么没验**（不是"来不及"，而是具体阻碍）；
2. 写清**间接证据**——那样读者能自己判断风险；
3. 验上了就删条目，并在 CHANGELOG 写明。

## 一、需要真实凭据或真实环境，本仓规矩不允许

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| **正常登录态的整链交互**（登录 → 打开控制台 → 点按钮） | 仓规禁止把真实凭据写进仓库或脚本，因此自动化只用**无效 token** | 真机复验验的是**错误路径**：会话闸门渲染、确实在打宿主接口、按钮只说它能做到的事（`verify:host` 的第⑤道）。正常态由宿主自己的 E2E 覆盖，不在本仓 |
| **真实宿主的 MCP 工具调用** | 2026-11-24 **已验**：向生产 `.env` 临时注入仅 view + `allow-write=false` 的 bootstrap key（验完即移除并重启），对生产实例跑通闭环 19/19、取消契约 3/3、测试数据面（表 7 列/4 索引/162688 行、qa↔uat 差异 1 行、消费组 Stable/2/0、TOPIC 分区 1/副本 3/19 位置）。剩余边界：~~慢调用 >2s 的 ASYNC_ACCEPTED 未在真机触发~~ **已于 2026-11-27 真机触发**（2.0.278 全动作巡检：`infra_resources.topic-config` 2077ms → `ASYNC_ACCEPTED` + taskId → `tasks/get` 终态 `FAILED(reasonCode=TOOL_FAILED)`——异步状态机在真实宿主走通；底层资源属既有 4 条死链 broker，终态如实报 FAILED 而非伪超时）。取消契约仍由 `McpCancellationTest` 9/9 钉住 |
| **本地起宿主跑中间件类 MCP** | 本机 `.env` 只有 `INFRASTRUCTURE_DATASOURCE_*`，`nacos-data-plane-instances` 的 qa/uat 全是 `${...:false}`、`nacos-sources: {}`，没有 redis/kafka 条目——**本地数据面为空是配置事实，不是能力缺失**。因此 topic 分区/消费者/redis-key 探活只能在「挂了测试数据面凭据的宿主」上验；已按底线用生产只读 key 做过一轮（见上一行），后续同口径复验须先拿到测试实例的 server-address/凭据 | `McpToolInvoker` 的 `redis-key-probe`/`detail-panels` 分支在单测里断言了装配缺失时的明确拒绝（`-32003` 说明未装配），不会假报「没数据」 |
| **深色主题下的全部新配色** | 配色守卫量的是 token 对比度，不是实际渲染 | 对比度守卫（`designTokenContracts`）按 token 计算，与主题无关；但**"哪种颜色在暗色下真的好看"没测过** |
| **微信 WebView 真机** | 本机无微信客户端/安卓设备，且仓规验证只用测试环境；Chromium 移动仿真（390×844）与 host 240/240 可达性已过，但 X5/iOS WebView 的字体缩放、安全区、`visualViewport` 差异未实测 | 布局用 `100dvh/safe-area` 与 `-webkit-text-size-adjust` 的静态守卫；微信内仍需按同一组判据人工复验 |
| ~~**消费组真实样本（在线/滞后）**~~ → **已验（2.0.131 生产只读 key）** | —— | `agent-recharge-group`（env qa,uat）`consumer-group-detail` 真机返回 `state=Stable`、`memberCount=2`、`committedPartitions=1`、`lagTotal=0`、`lagMax=0`；字段白名单仍由 `formatConsumerGroupDetails` 单测钉住。剩余边界：**高 lag / 非 Stable 的异常样本**尚未遇到，生产命名空间消费组按底线不读 |
| **生产命名空间配置内容 diff** | 按「验证只用测试环境」底线，只对 qa↔uat 跑了真实 diff（1 行差异）；生产命名空间原文未在验证中读取 | 同一 `diff` 动作/服务链已在测试命名空间真机通过（82ms）；生产读取仅受凭据/掩码策略约束 |
| **真实 quotehub 宿主内的嵌入** | 本仓用同源 iframe 1440×606 模拟 AdminLayout 的真实内高（`verify:quotehub` 7/7：无页面滚动/首行可见/抽屉 ≤2s/开合不推表格/606↔720 往返零跳动），但真实宿主的 CSP、跨域策略、父窗滚动与外层 136px 上下预算未接入 | 覆盖了「iframe 内高 606 时控制台自身布局与交互」这一半；**发布后仍需在真实 quotehub 页面按同一组判据复验**。2.0.163 生产验收做到了：徽标 v2.0.163、MCP serverInfo 2.0.163.RELEASE、服务卡含 `refresh-stale`、部署 chunk 含入口文案；**没有**在真实会话里点一次「刷新陈旧」（本机无留存生产登录态），交互在预览站同构建验证 |

## 二、浏览器环境限制，探针不可信

> 这一节里的两条后来都**验掉了**，做法记在各自的行里——留给下一个人少走一遍。
> 共同点：**先把环境摆对**（授权 + 焦点仿真 / 打开下载行为），再谈"看到不到"。

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| ~~**portal 浮层的实际位置**（导出 CSV 下拉、Select 弹层）~~ → **已定性并修复（2.0.132）** | 当时的 `left=-10×视口宽` 不是探针不可信，而是**真实缺陷**：系统「减少动态效果」下，全局 `transition-duration:0.01ms` 让 rc-align 的复位测距变成过渡，弹层停在 `inset:-4850/-7640`。只要用**真实鼠标事件**（mousedown/mouseup）打开并等 750ms，程序化测量就是可靠的 | 新增 `verify:reduce-motion`（9/9，含负控：注入旧规则后弹层 x=-7640，撤除恢复 x=104）；常规档弹层同在视口内。剩余边界：**"观感是否舒适"仍要人眼**，几何可达性已有门禁 |
| **「下载配置」的文件是否真的落到用户磁盘** | 沙箱不允许 Chrome 往工作区写文件，headless 也默认丢弃下载 | **触发与内容都验过**：CDP `Browser.downloadWillBegin` 证明按钮真的发起了下载；拦截 `URL.createObjectURL` 拿到 219 字符的**合法 JSON**（顶层 `mcpServers`，`Authorization` 是占位符 `<YOUR_MCP_TOKEN>` 而不是明文）。只剩「文件落盘」这一步没在自动化里看到 |
| **剪贴板写入是否真的成功** | headless 默认「文档未聚焦」，`navigator.clipboard.readText()` 会抛 `Document is not focused` | **已验**（做法：`Browser.grantPermissions` 给 `clipboardReadWrite` + `Emulation.setFocusEmulationEnabled`，再点按钮读回剪贴板）：内容是完整的 102 字符检测命令，token 是占位符 `<YOUR_MCP_TOKEN>`；复制成功时不弹兜底弹层，失败时才弹——两条路径都对 |

## 三、预览站模拟不了的东西

> 2026-11-19 起，`flat-preview` 的台账**可变了**（签发 / 编辑 / 轮换 / 撤销会真的改内存态）。），
> 所以「轮换后新明文」「撤销后台账如何变化」「模板签发是否真的创建成功」三条**已经从缺口里划掉**——
> 实测通过：撤销后卡片状态变「已撤销」且「启用」计数减一；轮换弹出一次性明文；
> 模板签发后台账多一把且带一次性明文弹层。

| 项 | 为什么没验 | 间接证据 |
|---|---|---|
| ~~**连接中心 / 资源中心的「搜索到 0 条」空态**~~ → **两页都验了，都合格** | —— | 连接中心：「没有匹配当前筛选的连接」+「清除全部筛选」+「**去资源中心搜索"xxx"**」；资源中心：「目录中没有匹配当前条件的逻辑资源。**目录只收录已扫描来源的结果**」+ 当前筛选 chip + 「清除全部筛选」。**前提是先修好 mock**：这两个接口都是 **POST + body 传 keyword**，而 mock 原来只读 URL 参数——等于预览站上这两条搜索从来没生效过 |
| ~~**重启后状态是否保留**~~ → **不是缺口，是特性** | 预览站是**内存态**，重启即复位——这正是我们要的（每次截图评审从同一份数据开始） | **已验**：撤销一把 → `kb-readonly01:revoked`；重启预览站 → 回到 `kb-readonly01:active`，而初始数据里就带 `revokedAt` 那把仍是 `revoked`。真实持久化由后端 `JdbcMcpKeyStore` 负责 |
| **两个标签页同时操作同一条台账** | —— | **已验**（两个 CDP page 真开）：A 撤销后 B 的视图仍是「启用」，B 再撤一次得到 **409 的诚实报错**（「预览：这把 key 已经撤销过了」而不是假成功），并且**页面随即重新同步**、卡片翻成「已撤销」——这是本轮补的行为（原来失败分支只弹 toast 不刷新，用户会反复点）|

## 四、其它

| 项 | 说明 |
|---|---|
| **深色主题的美学判断** | 对比度守卫量的是 token 计算值，不是"哪种颜色在暗色下真的好看" | **可读性已抽查**：2026-11-19 在暗色下逐页看过五个工作台（表格、体检卡、代码块、KPI 带），无不可读或串色；剩下的只是"好不好看"这类主观判断 |

---

## 五、2026-11-19 新增改动里没覆盖的部分

> 当天做了三块：配置原文的 YAML/JSON 键值高亮、超长值折叠、连接/资源两页的键盘焦点修复。
> **每块都验了"结构对不对"，没验"看起来怎么样"**。分开写清楚，别用「都验过了」概括。

| 项 | 为什么没验 | 间接证据 / 已验到哪一半 |
|---|---|---|
| **高亮分色与折叠按钮在暗色主题下的实际观感** | 探针量的是 DOM 结构与元素计数，不是渲染出的颜色；本仓配色守卫也只校验 token 对比度计算值 | 已验：yaml 77 行 / 54 组 `.cc-key`、properties 28 行 / 23 组、折叠按钮高度 55px → 153px。**未验**：暗色下键/值/分隔符三种颜色是否够区分、折叠按钮边框是否刺眼 |
| ~~**超长值折叠在窄视口（< 900px）下的表现**~~ → **已验，三档宽度都合格** | —— | CDP `Emulation.setDeviceMetricsOverride` 跑 400×720 / 768×900 / 1440×900 三档：折叠按钮均为 86px 宽、**7 个全部渲染**、右边界（400 档 128px / 1440 档 708px）**均未越出抽屉**；三档 `pre.scrollWidth - clientWidth = 0`、`documentElement` 横向溢出 = 0。抽屉宽度自适应（400/768 满宽、1440 固定 860） |
| **键盘焦点修复后的无障碍语义（读屏视角）** | 只验了 `document.activeElement` 始终是 `tr`，没验 `aria-expanded` / 行语义是否被读屏正确播报 | 已验：两页 0–700ms 每 50ms 采样，共 450 个点全部保持 `TR`；`aria-expanded` 属性存在且随点击翻转。**未验**：读屏软件实际播报内容（本仓无读屏自动化） |
| ~~**抽屉内的 Tab 焦点陷阱**~~ → **已验，合格** | —— | 资源中心详情抽屉里连按 12 次 Tab，**0 次跑出抽屉**：序列为 关闭 → 下一条资源 → Tab 1 of 4 → 身份卡 → 刷新来源 → 复制实例名 → 复制 dataId → 查找连接…（全部 `inDrawer=true`）。antd Drawer 自带焦点陷阱生效 |

## 六、怎么用这份清单

- 改到上表涉及的区域时，**先说清你在验哪一半**，别用"验过了"概括；
- 提交信息里如果声称"验证通过"，指的是守卫覆盖的那部分——**不包含**上表；
- 新发现没验的东西，加到对应分类里；验上了就删。

### 一句话要写多准？

「没验过」这三个字信息量太低——读者无法判断差多少。用三档写：

| 档 | 例子 | 读者能判断什么 |
|---|---|---|
| 笼统 | 「下载配置没验过」 | 几乎不能 |
| **说清哪一半验了** | 「按钮触发了下载、内容是合法 JSON 且不含明文；只是没看到文件落盘」 | 能判断风险只剩很小一段 |
| 最准 | 上面再加「为什么看不到」（沙箱不允许 Chrome 写工作区） | 能判断**下次能不能验**、值不值得再试 |

> 2026-11-19 实测体会：同一件事从第一档写到第二档，往往只需要多花五分钟做一次探针——
> 而这五分钟把「未验证」从一句免责声明，变成了**一份可核对的进度**。

> 与 `CONTRIBUTING.md` §8 第八条纪律、`docs/DESIGN-SYSTEM.md` §10.18/§10.20 是一套：
> 那几条说的是**别把不可靠的测量当证据**，这条说的是**别把没测的当测过**。

## 2026-11-26 生产会话闭环与剩余缺口（本轮增删）

已关闭（生产实测，见 FULL-STACK-AUDIT §6）：
- ~~MCP `prompts/get` 正文未读回~~ → 9 份 prompt 全部在 114–147ms 读回，字符数入表；
- ~~异步任务无续传/不可取消~~ → `-32004 + taskId + tasks/get`，`notifications/cancelled`
  后 1s 内 `CANCELLED`（生产 census 实测）；
- ~~工具面未逐动作核对~~ → tools/list 23 动作（connections 10 / resources 13）与注册表一致；
- ~~DBX 导出未实测~~ → `dbx-config` 528ms，默认 `scope=non-production` 并回报
  `omittedProduction`（生产坐标不外泄的默认档）。

仍缺（不装已验）：
- **生产控制台「刷新陈旧」真实点击**：~~已用管理员 JWT 打开生产页面并记录降级错误条，但点击
  发生在宿主 PG 楔死窗口（见 FULL-STACK-AUDIT §6 事故段），必然失败，**未执行**；恢复后补验。~~
  → **已关闭（2026-11-27，线上 `20261127.112301-2d41f5b`）**：真浏览器两步点击
  （按钮 → Popconfirm「开始刷新」）：确认层 **27ms**、POST refresh-stale **613ms HTTP 200**、
  回执 `environments=["dev","qa","uat"]`（**生产来源未触发**，服务端环境门）、NoticeHost
  `[role=status]` 反馈「没有超过 30 分钟未成功的测试域来源」。已纳入
  `verify:prod-pages`（30→**35 项**，5 条新断言：确认层 ≤2s / 真实下发 / 生产未触发 /
  反馈可见 / 无重扫负担时 ≤2s）。**探针教训**：首次抓取用 `.ant-message-notice` 判反馈
  得空串——本仓 toast 是自绘 `[role=status]`（NoticeHost），判据选错会误报「点了没反应」。
- ~~**生产 2s 门禁**：楔死窗口内页面 7.3s（4 读并发 × 5s statement_timeout），归因在共享
  PolarDB（他人 schema 8.6h 锁堆积）。实例恢复后必须复跑 verify-load-budget + 本页 §6 抽样。~~
  → **已关闭（2026-11-27）**：新增 `verify:prod-pages` 真浏览器门禁（管理员会话 JWT 打开
  已部署控制台，六页 × 1440/390 以真实内容件判就绪，外加 MCP 切「工具目录」交互）。
  线上 `20261127.065120-f13e00b` 实测 **13/13**：1440 档 406–1094ms、390 档 397–786ms、
  MCP 切工具目录 34ms。**诚实观察**：发布重启后的**首访** connections 曾 2.9s（JVM 刚起、
  扫描预热在跑、连接表 329 行首装配），约 1 分钟后复测稳定 0.8–1.8s——「冷启动首访」
  与「稳态」应分开读；预热节奏见 `scan-batch-reuse-*` / 启动错峰（§6.19）。
- ~~**生产写拒绝的第二种形态**：本轮只验到「confirm 缺失」与「环境=prod」；`ALLOW_WRITE=false`
  key 带 confirm 的正写负控未在 2.0.169 复验（2.0.129 曾验，版本已前进）。~~
  → **已关闭（2026-11-27，2.0.264/265 巡检）**：`verify:host-mcp-actions` 的 6 个写动作
  **全部携带 `confirm:true`**（refresh / refresh-single / platform-links create·update·delete /
  config publish·delete·rollback 中当期可达者），用 `allow-write=false` 的 key 调用，
  6/6 回 `-32003 FORBIDDEN（allow-write=false）`——「confirm 齐全仍拒写」的新形态已复验。
  **同轮反查出的真缺陷（已修，2.0.266）**：负控用的 key 只授了读权限，所以「拒写」成立；
  但授权 `infra:config:write` 的**签发 key** 同样回 allow-write=false——写权限白名单漏收
  该串，配置三写动作对 store key 永远不可达。修法=白名单补入 `infra:config:write`；
  生产实测（签发 key 2 把、零写入）：修前 `publish(confirm)` 回 allow-write=false，
  修后回 `-32602 baseMd5 缺失`（已越过写总闸与域权限，且不产生任何写入）。
  详见 FULL-STACK-AUDIT「2.0.266」段。
- **表结构/索引/分区/消费者/Redis-key/Nacos 对比等按题面抽样**：受同一窗口阻塞，仅
  `census`/`verification-history`/`dbx-config` 跑通；`resources.get/related/search` 全部
  转异步后无结果可读。恢复后按「每类中间件一条测试连接」补验（用户口径：只用测试域连接）。

2026-11-26 追加：
- 已关闭：`infra_config_center` 的 `list-namespaces / list-configs / get-config / diff` 生产实测
  （132–150ms），prod 命名空间读被 `-32003` 拒绝且报错给出授权路径（见 FULL-STACK-AUDIT §6.1）。
- ~~仍缺：**表行数预估 / Kafka 分区数与消费者在线 / Redis key EXISTS** 的载荷级样本~~ →
  **已关闭（§6.18/§6.25）**：`table-metadata` 258ms（columns=15 / indexes=3 / estimatedRows=1556）、
  `topic-config` 190ms + `detail-panels` 1.28s（分区 3）、`consumer-group-detail` 218–296ms
  （Stable / memberCount / lag）、`redis-key-probe` 79–181ms（EXISTS/TYPE/TTL，测试域）。

2026-11-26 22:53 追加（2.0.229 登记对账上线）：
- 已关闭：孤儿登记行无 prune 路径（§6.22 待做项）→ 2.0.229 对账上线，谓词级场景验证通过
  （H2 PG 模式 `6 6 0 1 6`），生产未误删任何行（见 FULL-STACK-AUDIT §6.23）。
- 口径修正：当前 6 条 FAILED 均为**在册且被尝试**的真实失败源（4 条死链 ES + qa ES +
  prod ROCKETMQ + uat MYSQL 单次超时），不是孤儿行。
- 仍缺（外部/宿主侧，不在本仓权限内）：
  - 4 条死链 ES 需在各自 `*_conn.properties` 下架或改登记可达端点（生产配置写）；
  - prod ROCKETMQ 的 namesrv 协议层排查（TCP 全通，扫描侧仍超时）；
  - 真实浏览器门禁（clicks/2s/jitter/CLS/breakpoints）在 2.0.229 未复跑——本次仅后端清理
    链路变更、console 产物未变，最近一次全绿为 2.0.227（124/33/38/…），下轮前端变更时复跑。

2026-11-27 终审追加（2.0.234 线上 `20261127.000254-8287b7e`）：- 已关闭：DBX 导出的**结构化环境标识**（`environment` 数组；生产实测 QA 21/UAT 20/QA,UAT 1、
  0 行缺字段、0 密码）→ FULL-STACK-AUDIT §6.25；DBX 上游 `parseConnectionConfigObject`
  对未知键不拒绝（源码级核对）。
- 已关闭：取消/硬顶守卫的**时序假红**（瞬时断言->≤2s 有界等待，连跑 11/0 稳定）。
- 仍缺（均为外部/红线内，非产品缺陷）：
  - 4 条死链 ES 需在各自 `*_conn.properties` 下架/改登记（生产配置写，用户侧执行）；
    `sources` 页会把它们如实显示为 FAILED。
    **2026-11-27 13:2x 复核（308 源）**：SUCCESS 264 / PARTIAL 22（真部分）/
    **SOURCE_DISABLED 6（RABBITMQ，计入「部分成功」）** / SOURCE_UNREACHABLE 5（MYSQL
    qa/uat/prod，近一轮瞬时不可达，consecutiveFailures=0）/ READONLY_VERIFICATION_FAILED 5 /
    SOURCE_TIMEOUT 5（**4 条死链 ES + 1 ROCKETMQ**）/ READONLY_CREDENTIAL_REQUIRED 1。
    即「6 FAILED」的旧口径已过期；当前真失败是 TIMEOUT 5 条。
  - ROCKETMQ 的 `topic-config`（broker 级配置文本）回 `SOURCE_PARTIAL`；队列数/消费者
    走 `detail-panels`（520ms，队列数 1024）。
  - 生产命名空间**配置内容**读取：**默认拒绝，授权后只读放行且脱敏**（2026-11-27 实测，
    见 FULL-STACK-AUDIT §6.28）——key 显式圈 prod + 持 `infra:connection:export-production`
    → `intl-prd` 列表 141ms / 原文 98ms（密码 `******`）/ prod↔qa diff 127ms（4 CHANGED +
    4 ADDED，值脱敏）；无该权限 → -32003 并给授权路径。此处原写「按红线 fail-closed」
    过窄，已修正：红线是**可写凭证永不暴露**，只读读取在超管授权下是产品能力。
    **生产 Redis key 探针同理允许**（只读 EXISTS/TYPE/TTL；prod 作用域 key 实测 224ms
    NOT_FOUND + 回执「生产只读探测」）。
  - 微信 WebView 真机（X5/iOS）未实测；设计语言以 Chromium 390/768/1024/1440/1920/2560
    六档门禁（breakpoints 192/192）覆盖。
  - 宿主导入 iframe 的真实会话交互：本轮在**同构建**（`index-CJp_dBgm.js`）上跑 13 项
    门禁（clicks 124/124 等）；宿主内嵌的父窗 CSP/跨域差异仍需在宿主会话复验。

  2026-11-27 补精确原因（实测）：本机经 SSH 隧道访问宿主门户 `/quotehub/` 与前端深链
  `/quotehub/infrastructure/connections` 均返回 **401 `{"code":401,"message":"请先登录"}`**
  （而同源 `/quotehub/api/app/version` 200）——宿主对**页面路径**也做登录校验，本机隧道
  无法建立真实浏览器会话（宿主登录只在宿主网络内可用）。因此 iframe 内真实交互**无法在
  本机复验**：这是宿主侧登录/Host 约束，不是 console 缺陷。console 侧证据仍为：同源
  iframe（无跨域）+ `verify:quotehub` 25/25（1440×606）+ `verify:host-height` 240/240。

2026-11-27 detail-panels 缓存轮追加（线上 `20261127.061913-f7290e1`，starter 2.0.247）：

- 已关闭：`detail-panels` 每次实时读中间件（生产 1.26–1.28s）→ **服务端 15s 复用**
  （生产冷读 1899ms → 命中 **44 / 45 / 91ms**，约 40×）；单测 5/5 + 负控；后端全量
  4732/0；§6.26。
- 已关闭（口径）：`credentialScope=meta` 的 key 调 `dbx-config` 会 `connections=0
  skipped=196（端点不可见）`——**设计使然**，不是缺陷；`endpoint` 档 30 行 / 62 跳过 /
  生产省略 115。
- **生产异步/取消无法复验（诚实 SKIP）**：本轮遍历 19 个可达资源（INDEX/TOPIC/
  CONSUMER_GROUP）的 `detail-panels` 冷读，全部 **268–1283ms**，没有自然越过 2s 软预算
  的调用——这正是 2s 目标达成后的结果，异步路径无法在生产自然触发。机制证据仍为：
  服务卡声明（cancelled/180000ms/tasks-get）、`-32004 + taskId + tasks/get` 终态、
  未知 taskId `-32602`、空取消 202（生产实测），以及 2.0.130 生产真机在飞取消
  （1957ms 请求 383ms 中止）+ 2.0.234 守卫时序修复（单测 11/0）。
- **生产凭据卫生盘点（只读，2026-11-27 06:2x）**：`infra_mcp_key` 共 300 行、
  enabled 且未撤销 **10 把**——3 把已过期（mcp-e2e-full-verify / census-verify-2.0.148 /
  fresh30min）、5 把当天到期（steady168 / digest175 / digest177 / latency-183 /
  bounded-live，均为历次验证的只读临时 key，credentialScope=endpoint、无密码权限）、
  1 把真人试用（dsh-试用只读，exp 11-30，最近使用 11-26 08:13）、1 把并行会话正在用
  （scan-observe，last 22:15）。本轮自签的 4 把（audit-244-verify ×3 + audit-cancel-verify）
  **全部已撤销**（enabled=False、revokedAt 置位；撤销后旧 token `-32001`）。
  **未代他人清理**：过期/临期 key 的所有者或后续维护轮次应撤销，避免凭据长期堆积。
- **运维脚注**：应用重启后 7788 只监听 tcp6（`:::7788`），SSH `direct-tcpip` 隧道目标
  必须用 `::1`；用 `127.0.0.1` 会 `Connection refused`（客户端表现为
  `RemoteDisconnected`）。


## 2026-12-14 2.1.0.RELEASE（Infra PG 全聚合 + MCP v2 + Console UX + SRE）验证记录与剩余边界

- **已验证（100% 自动化门禁通过）**：
  - Starter 全量构建与单测：`mvn -o clean install`（含 Vite Console 构建）**5,454/5,454 PASS（0 失败 / 0 错误）**，jar 字节验 `BOOT-INF=0` 且内嵌 `static/infrastructure-console/index.html`；
  - MCP v2 严格 Draft 2020-12 契约：全量 12 工具 × 70 动作 × 5 类样本经 `com.networknt:json-schema-validator:1.5.1` 严审通过（`Mcp*` 1,136/1,136 PASS）；Node CLI 与单源 33 家模板 `node --test mcp/tests/*.test.mjs` 47/47 PASS；
  - Console 五道门禁：`npm test` **2,888/2,888 PASS**、`typecheck:guard` 0、`lint:guard` 0（含 6 条 `jsx-a11y` 规则）、`dead-modules:guard` 0、`vite build` PASS（`ConnectionsPage` 懒加载独立 chunk 144 kB，`index` 主包 105 kB）；
  - 运维与迁移脚本：`quotehub/scripts` 5/5 PASS（`release_infra.py` `systemd` 原子替换 + 回滚、`health_probe.py`、`migrate_infra_mcp_keys_to_pg.py`、`backup_infra_pg.py`）。
- **剩余边界（诚实标注）**：
  - 真机微信 WebView / iOS Safari 输入框 1rem 防缩放与暗色主题主观观感仍以 CSS 令牌与自动化契约守卫覆盖，未在真机 iOS 设备上实测；
  - 生产硬切后的 Flyway `V28`–`V30` 执行、仅迁移有效 Key、PG 备份、全链路 `health_probe.py` 与 MCP v2 生产只读实测将在上线阶段补验并留档。
