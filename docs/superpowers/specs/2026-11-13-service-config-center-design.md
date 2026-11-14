# 服务配置中心（Nacos 配置文件浏览）设计

> 2026-11-13 · 需求来自用户：「nacos 配置连接中心是这样，我还需要一个服务配置中心，我要支持查看
> 多命名空间的 nacos 文件，然后我需要这些同样需要页面支持查看和 MCP」

## 1. 意图与为什么

连接中心回答的是「**有哪些连接可用**」——它把 Nacos 配置**解析**成 MySQL/Redis 连接，解析不了的
Data ID 就不进连接列表。但排障与发布时，人真正要看的是**配置文件本身**：某个命名空间下
`order-service.properties` 现在是什么内容、`application.yml` 和上一版差在哪。

所以这是**两个不同的东西**，不是一个页面的两种视图：

| | 连接中心 | 服务配置中心（本设计） |
|---|---|---|
| 数据单位 | 一条解析出来的连接 | 一个 Data ID 的内容 |
| 能否丢数据 | 解析失败=不进列表（可接受） | 任何 Data ID 都必须能看（不可接受丢失） |
| 主操作 | 验证/复制/导出连接 | 浏览、读全文、后续对比 |

## 2. 目标 / 非目标 / 反目标

**目标**
1. 按 命名空间 → 分组 → Data ID 三级浏览，能读到任意 Data ID 的**完整原文**；
2. 命名空间范围可配置，默认只暴露登记过的；
3. MCP 侧提供 `infra_config_center`（`list-namespaces` / `list-configs` / `get-config`）；
4. 同一页后续可叠加「与环境对比」。

**非目标**
- 不做编辑/发布配置（本期只读；写会牵动审计与回滚，是另一个项目）；
- 不做配置解析成连接（那是连接中心的职责，不要合并）；
- 不做跨集群联邦查询。

**反目标（即使功能跑通也算失败）**
- 出现「某个 Data ID 在 Nacos 上有、这里看不到」的静默丢失；
- 命名空间自动发现的后果是**任何租户新建命名空间都会出现在所有人视野里**而无处收口。

## 3. 约束（来自现有代码，已核实）

| 事实 | 出处 | 影响 |
|---|---|---|
| `NacosDataPlaneClient.listConfigs(domain, server, instanceId, namespaceId, group, pageNum, pageSize)` 与 `getConfigContent(...)` 已存在 | `core/NacosDataPlaneClient.java` | **不需要新写 Nacos 客户端**，只缺编排层 |
| `MseNacosGateway.listNamespaces(domain, regionId, instanceId)` 已存在（MSE 控制面） | `core/MseNacosGateway.java` | 命名空间列表能力已有 |
| `NacosConfigMetadata` 只有 `dataId/group/format` 三字段 | `model/NacosConfigMetadata.java` | 列表页所需的时间/大小等字段要确认数据面是否返回，没返回就不显示（不编造） |
| `InfrastructureModuleProperties.namespaces` 默认 `dev/qa/uat` | `config/InfrastructureModuleProperties.java:34` | 已有「白名单式命名空间」习惯，本设计沿用 |
| MCP 是 action 分组风格：`McpToolRegistry` 注册 + `McpToolInvoker` 分发 | `mcp/*.java` | 新工具按同一形状接入，不引入新范式 |
| 现有权限点：`infra:connection:view/config`、`infra:resource-locator:view/config` | README | 本期新增 `infra:config:view`（只读），与写点分离 |

## 4. 你已决策的两件事

1. **定位**：两者都要——**先做浏览器，再在同一页加「与环境对比」**。
2. **敏感内容口径**：原文直接展示、**不做打码**；不是 public 分组的本身即可查看，后续再提供 MCP。
   - 这是你明确选择的红线。文档记录在此，避免后人当成疏漏去「修」。
   - 配套要求（我方提案）：页面**必须**把「分组可见性」标出来（public / 非 public 视觉可分），
     让人一眼知道自己在看什么范围的内容——不做打码不等于不做标识。

## 5. 命名空间范围（本节是我的提案，需你确认）

问题是：**「多命名空间」是自动发现还是登记制？**

**提案：登记制优先，自动发现作为可选叠加（`discovery: REGISTERED | ALL`）。**

理由：
- 登记制与现有 `InfrastructureModuleProperties.namespaces` 白名单习惯一致，运维不用学新东西；
- 自动发现的「反目标」风险是真实的——MSE 上一个租户新建命名空间会自动进入所有人视野；
- 但排障时「刚建的命名空间看不见」也很烦，所以给 `ALL` 模式，同时**强制要求**在该模式下页面
  顶部常驻「范围=全部命名空间（含未登记）」横幅，MCP 的 `list-namespaces` 响应也带
  `scope: ALL|REGISTERED` 字段，让调用方知道自己看到的是全集还是子集。

配置形态（沿用现有 yml 习惯）：

```yaml
infrastructure:
  config-center:
    enabled: true
    scope: REGISTERED            # REGISTERED（默认）| ALL
    namespaces:                  # scope=REGISTERED 时生效；留空=沿用 infrastructure.namespaces
      - namespace-id: 8f3a…-qa
        namespace-name: qa
        environment: qa
      - namespace-id: 2c9b…-prd
        namespace-name: prd
        environment: prd
    groups:                      # 可选：限制可见分组；留空=该命名空间全部
      - DEFAULT_GROUP
      - ORDER_GROUP
```

## 6. 后端形态

### 6.1 端点（只读，全部 GET）

| 端点 | 作用 | 权限 |
|---|---|---|
| `GET /api/infrastructure/config-center/namespaces` | 命名空间列表（含 scope 标记、分组计数） | `infra:config:view` |
| `GET /api/infrastructure/config-center/configs?namespaceId=&group=&keyword=&pageNum=&pageSize=` | Data ID 列表（分页） | `infra:config:view` |
| `GET /api/infrastructure/config-center/config?namespaceId=&group=&dataId=` | 单份配置原文（含格式、字节数、是否 public 分组） | `infra:config:view` |

**失败语义**（对齐现有约定）：
- 命名空间不存在 / 未登记 → `404` + `reasonCode=NAMESPACE_NOT_VISIBLE`（不泄露「存在但未登记」）；
- 数据面超时 → `504` + `reasonCode=DATA_PLANE_TIMEOUT`，**不返回空列表**（空列表会被读成「没有配置」）；
- 单份读取失败 ≠ 列表为空，两者在前端必须是不同呈现。

### 6.2 编排层

新增 `InfrastructureConfigCenterService`（接口）+ `DefaultInfrastructureConfigCenterService`（实现）：

```
resolveVisibleNamespaces()        // 按 scope 决定：登记表 or MseNacosGateway.listNamespaces
listConfigs(namespaceId, group, keyword, page)   // 逐命名空间调 NacosDataPlaneClient.listConfigs
getConfig(namespaceId, group, dataId)            // getConfigContent
```

**关键：不做任何解析**。连接中心的失败降级是「解析不了就不进列表」，本模块必须直通原文——
这是第 1 节表格里那条「不可接受丢失」的落地约束，也是它与连接中心**不能合并**的根本原因。

### 6.3 VO

- `InfrastructureConfigNamespaceVO { namespaceId, namespaceName, environment, configCount, scope }`
- `InfrastructureConfigEntryVO { dataId, group, format, publicGroup, sizeBytes? }`
- `InfrastructureConfigContentVO { namespaceId, group, dataId, format, content, sizeBytes, truncated }`

`sizeBytes` 标 `?`：数据面若不返回就不显示，不编造（见约束表）。`truncated` 为真时页面明示「已截断」。

## 7. 前端形态（坐标台设计语言，不加新范式）

新路由 `#/config-center`，左侧导航第 5 项「服务配置」，位于「接入与规则」之后。

**布局沿用坐标台三件套**：页头身份（20px 标题 + 12px 副题）→ 读数带（32px 大数字）→ 目录行列表。

- **读数带**：`命名空间 N` / `配置文件 M` / `分组 K` / `当前范围`（REGISTERED|ALL），
  右侧一颗刷新与范围徽标；`scope=ALL` 时常驻警示横幅（上文第 5 节要求）。
- **左栏**：命名空间 → 分组 两级目录（可折叠），显示计数；当前选中项用单一信号色竖线。
- **右栏**：Data ID 列表（catalogue-row：等宽 Data ID + 分组 + 格式徽标 + 大小），点开进抽屉。
- **抽屉**：配置原文（等宽字体、保留缩进、行号可选），顶部一行元信息
  （命名空间 / 分组 / 格式 / 字节数 / public 徽标），底部「复制全文」。
  原文不做语法高亮——排障看的是**字符级内容**，高亮会引入误读；只做等宽与软换行开关。
- **空态/失败态三分**（沿用 ConnectionsTable 已固化的三态）：加载中骨架 / 失败「未加载 + 重试」/ 真空引导。
  特别是 `DATA_PLANE_TIMEOUT` 绝不能渲染成「该命名空间没有配置」。

**MCP 与页面的同构**：页面读的就是同一组三个端点，MCP 的 `infra_config_center` 调同一 service，
两处必然一致（和连接中心「三个入口一台状态机」同一纪律）。

## 8. MCP 形态

在 `McpToolRegistry` 注册：

```
infra_config_center
  description: 服务配置中心：命名空间/分组/Data ID 浏览与原文读取（只读）
  actions: list-namespaces | list-configs | get-config
  readOnly: true
```

`list-namespaces` 响应带 `scope`，`get-config` 返回 `content` + `truncated`。
**不含任何写动作**——本期没有发布/回滚能力，注册表里也不许出现（对齐「只登记已实现 action」的纪律）。

## 9. 分批与验收

**第一批（本期）**：命名空间/分组/Data ID 浏览 + 原文读取 + MCP 三 action。
验收：三个端点 200/404/504 语义各一条用例；页面三态各一张截图；MCP 三 action 各一条调用记录；
命名空间 scope 两模式各一条断言。

**第二批（下一期）**：同页叠加「与环境对比」——同一 Data ID 跨环境取两份原文做 diff，
需要先定 diff 的呈现（并排/行内）与「不同环境 Data ID 命名不一致」的处理，届时单独设计。

## 9.1 第二批：与环境对比（2026-11-13 已交付）

三条决策来自用户选择：

1. **配对**：智能配对 + 允许手动纠正。先严格同名（Data ID + 分组），再按「去掉环境前缀/后缀
   后同名」匹配（`qa-order.properties` ↔ `prd-order.properties`），仍配不上则允许用户手动指定
   右侧 Data ID。
2. **呈现**：左右并排 + 行级高亮（新增/删除/修改）。窄屏（≤900px）降级为行内。
3. **MCP**：`infra_config_center` 增加 `diff` action，与页面共用同一个 service 方法。

**最重要的一条语义**：`paired=false` 表示**没配上对**，页面与 MCP 都必须说「未配对」，
**绝不能渲染成「无差异」**——后者会让用户以为比过了、两边一样，而事实是根本没比。
三种状态（未配对 / 一致 / 有差异）在组件里各自独立分支，不许互相冒充。

**实现要点**：
- `ConfigDiffEngine` 是纯函数（LCS 行级 diff + 环境名归一化），被单测 11 条钉住；
- 「修改」由相邻的删除+新增合并而来（排障时「从 A 改成 B」比「删一行加一行」好读）；
- CRLF 与 LF 视为相同换行，不产生伪差异；
- 环境名归一化只认边界（`spreadsheet.properties` 里的 `prd` 不误伤）；
- 任一侧原文被截断时，整份对比标记 `truncated`——对比只覆盖已取到的部分。

## 10. 留给建造者的判断

- `NacosConfigMetadata` 是否够用（时间/大小字段数据面是否返回）——不够就在 client 层补字段，
  不要在 service 层用假值填；
- 分组维度是否需要单独端点（当前放在 `configs` 的查询参数里）；
- 大文件阈值与截断长度（建议 512KB 截断，页面明示）；
- 命名空间与环境的映射是否需要落表（当前走 yml 登记）。

## 11. 我做的决定（你可否决）

1. `scope` 默认 `REGISTERED`（不是 `ALL`）——安全默认；
2. 端点前缀 `/config-center` 独立于 `/connections`，不与连接中心共用；
3. 权限点新增 `infra:config:view`，不借连接中心的 view 点——两件不同的事，权限要能分开给；
4. 原文不做语法高亮，只做等宽 + 软换行开关。
