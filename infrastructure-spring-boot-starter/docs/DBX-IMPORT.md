# DBX 一键导入（连接中心导出 → DBX 直导）

> 2026-11-24 新增。目标：把连接中心**去重后的全部连接**一键导出成 DBX 原生可直导的
> JSON，生产连接在 DBX 里天然只读；**文件永不含密码**。

## 用户路径

1. 连接中心工具条 → 「导出」下拉 → **DBX 连接配置（全部连接）**。
2. 下载 `dbx-connections.json`（`{ "format": "dbx-config", "connections": [...] }`）。
3. DBX（桌面/Web 同一套）：**设置 → 导入连接**，选择该文件；首次连接时补录密码。

> AI/agent 路径：`infra_connections` MCP 动作 `dbx-config`（只读）返回同一载荷
> （当前 key 可见范围 + 同款凭据裁剪），可直接落盘给用户导入。

## 产物语义

| 项 | 规则 |
|---|---|
| 去重 | 按 `db_type + host + port + database` 合并同一物理连接的多个环境行 |
| 环境标识 | 名称前缀合并全部环境标签（如 `[PROD/TEST] 订单库`）；未标环境为 `[未标环境]` |
| 生产只读 | 显式生产标签（prod/prd/intl-prd/live/生产）→ `read_only:true` + `is_production:true` + `production_badge_scope:"connection"`；DBX 侧写入即被 `CONNECTION_READ_ONLY` 拦截 |
| 未标环境 | 按**只读兜底**（`read_only:true`）但**不冒充**生产（`is_production` 不出现），note 说明 |
| 测试/预发 | `TEST`/`staging` 等**不会**被误标只读 |
| 凭证 | `password` 恒空、`save_password:false`；username 属连接坐标（连接中心本就可见） |
| 跳过 | `skipped[]` 逐条说明：RDS/POLARDB 泛称无方言、RabbitMQ 缺管理端口、端点不可见、未支持类型 |
| 中间件 | KAFKA/ROCKETMQ → `db_type:"mq"` + `external_config{systemKind, extra{bootstrapServers|namesrvAddr}}`；REDIS/ELASTICSEARCH/NACOS/MILVUS 直映 |

## 真机验证记录（2026-11-24，本机 Windows）

用**产品导出代码**（`InfrastructureDbxConfigExporter`）生成样例 →
`dbx-web 0.6.72`（Release browser-static 包的 Windows 版，独立 `DBX_DATA_DIR`）→
官方 Web API `POST /api/connection/save` 导入 → 再以 `@dbx-app/mcp-server 0.4.145`
（`DBX_WEB_URL` web 模式）复核：

- `GET /api/connection/list`：3 条连接原样读回；合并行 `[PROD/TEST] 订单库` 带
  `read_only:true / is_production:true / production_badge_scope:"connection"`，
  密码均为空字符串；TEST 的 Redis/Kafka **没有**只读标记。
- DBX 存储 `data/dbx.db → connections.config_json`：上述标记与 note 原样持久化，
  `connection_secrets` 0 行（没有任何密码进入密钥表）。
- DBX MCP `dbx_list_connections`：列表包含导出连接（名称/主机/库/note 一致）。
- 只读生效：对 `[PROD/TEST] 订单库` 执行 INSERT →
  `Error [CONNECTION_READ_ONLY]: ... has read-only protection enabled. SQL write blocked.`
- **同层负控**：同库型、仅去掉 read_only 的连接执行同一 INSERT → 不报只读，
  继续走到连接层（不可达 500）——拦截确由导出的 `read_only` 驱动，不是 SQLite/连接通用拒绝。

> 复现要点：`DBX_PORT`/`DBX_DATA_DIR`/`DBX_DISABLE_PASSWORD=1` 起 `dbx-web.exe`；
> MCP server 用 `DBX_WEB_URL` 指向它；样例文件由
> `mvn -o test-compile dependency:build-classpath` 后运行
> `io.github.dengmeiluan.infra.core.DbxSampleDump`（测试源码集，不随主代码发布）。

## 门禁（真交互）

`npm run verify:dbx`（自起预览 8874 + CDP 真点击）：入口在「导出」下拉 → 点击 →
`createObjectURL` 收到 Blob → `format=dbx-config` 且含 connections/skipped →
生产连接三件套（read_only/is_production/徽标）→ 全量密码空且 save_password=false →
成功提示含「条数/跳过/导入位置/无密码」。另：下载撤销延后 30s（1s 撤销在慢内核/无头
下会取消仍在写盘的下载，CDP 实测 `state=canceled`）。

## 边界

- 导出的是**全部去重连接**，不是当前筛选页——提示文案已写明。
- 端点不可见（凭据口径受限）的连接会进 `skipped[]`，不猜端点。
- 该能力是**只读导出**：不写任何状态、不触发刷新；权限沿用 `infra:connection:view`。
