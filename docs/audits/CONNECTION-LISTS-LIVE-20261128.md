# 生产两张清单（产品 pipelineView 计算）

连接总数：329　口径来源：`pipelineView.matchesUserList`

## 可达但连不上（3）

> 网络到得了服务端、但拿不到可用数据：认证被拒/权限受限，或解析/结构/匹配失败、仅元数据

| # | 连接 | 产品 · 环境 · 实例 | 归因 | 实例 | 命名空间 | 配置 | 连通 | 资源 | 资源数 | 最近验证 |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | es_innodealing_conn | ELASTICSEARCH · uat · uat2-config-nacos | 认证失败 | 已解析 | 已解析 | 成功 | 认证失败 | 1 项 | 1 | 2026-11-27T05:59:52.364Z |
| 2 | polarpg_price_conn | POLARDB_POSTGRESQL · qa · qa2-config-nacos | 权限受限 | 已解析 | 已解析 | 成功 | 权限受限 | 1 项 | 1 | 2026-11-27T06:11:22.753Z |
| 3 | polarpg_price_conn | POLARDB_POSTGRESQL · uat · uat2-config-nacos | 权限受限 | 已解析 | 已解析 | 成功 | 权限受限 | 1 项 | 1 | 2026-11-27T06:11:24.282Z |

## 不可达（32）

> 网络层连不上（TARGET_UNREACHABLE/超时），或连通+扫描双证据判定已下线（此清单包含已下线行）

| # | 连接 | 产品 · 环境 · 实例 | 归因 | 实例 | 命名空间 | 配置 | 连通 | 资源 | 资源数 | 最近验证 |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | canal_instance_conn | CANAL · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 无扫描源 | — | 2026-11-27T06:10:11.961Z |
| 2 | es_innodealing_conn | ELASTICSEARCH · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 零资源 | 0 | 2026-11-27T06:10:13.461Z |
| 3 | kafka_broker_inbound_2_conn | KAFKA · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:19.110Z |
| 4 | kafka_old_exchange_conn | KAFKA · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:23.599Z |
| 5 | kafka_trade_biz_conn | KAFKA · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:25.094Z |
| 6 | kettlepack_onshore_conn | KETTLEPACK · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 无扫描源 | — | 2026-11-27T05:59:54.768Z |
| 7 | milvus_announcement_conn | MILVUS · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:29.903Z |
| 8 | milvus_general_conn | MILVUS · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:34.395Z |
| 9 | mysql_inter_conn | MYSQL · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:11:10.908Z |
| 10 | mysql_inter_conn | MYSQL · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:11:10.396Z |
| 11 | mysql_intl_conn | MYSQL · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:11:15.875Z |
| 12 | mysql_intl_conn | MYSQL · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:10:25.890Z |
| 13 | oracle_datasync_conn | ORACLE · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 无扫描源 | — | 2026-11-27T06:10:55.397Z |
| 14 | polarpg_tool_conn | POLARDB_POSTGRESQL · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 18669 项 | 18669 | 2026-11-27T06:11:32.491Z |
| 15 | redis_exchange_biz_conn | REDIS · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:00:56.299Z |
| 16 | redis_spider_conn | REDIS · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:46.849Z |
| 17 | rocketmq_bond_conn | ROCKETMQ · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:31.956Z |
| 18 | rocketmq_bond_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:33.503Z |
| 19 | rocketmq_cffex_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:35.016Z |
| 20 | rocketmq_csci_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:36.486Z |
| 21 | rocketmq_datasync_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:37.944Z |
| 22 | rocketmq_excel_conn | ROCKETMQ · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:12:39.452Z |
| 23 | rocketmq_excel_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:00:59.269Z |
| 24 | rocketmq_innodealing_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.742Z |
| 25 | rocketmq_intl_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.732Z |
| 26 | rocketmq_pirce_position_biz_conn | ROCKETMQ · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.711Z |
| 27 | rocketmq_pirce_position_biz_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.086Z |
| 28 | rocketmq_price_conn | ROCKETMQ · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.178Z |
| 29 | rocketmq_price_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.257Z |
| 30 | rocketmq_trade_conn | ROCKETMQ · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.345Z |
| 31 | rocketmq_trade_conn | ROCKETMQ · uat · uat2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 1 项 | 1 | 2026-11-27T06:01:53.374Z |
| 32 | sqlserver_datasync_conn | SQLSERVER · qa · qa2-config-nacos | 连通失败 | 已解析 | 已解析 | 成功 | 不可达 | 无扫描源 | — | 2026-11-27T06:12:46.937Z |
---

## 口径与复现

- **判据来源**：`console/src/features/pipeline/pipelineView.ts` 的 `matchesUserList`（页面「两张清单」按钮
  用的同一个函数）。本文件由 `console/scripts/two-lists-prod.mjs` 直接 import 该模块计算，**不是复刻语义**。
- **数据来源**：生产 `GET /api/infrastructure/connections`（分页合并，329 条）+ `GET /api/infrastructure/resource-locator/sources`（308 条），
  导出时间 2026-11-28 20:03 UTC+8，对应宿主构建 `20261128195041` / starter 2.0.337。
- **复现**：
  ```bash
  cd infrastructure-spring-boot-starter/console
  node --experimental-strip-types scripts/two-lists-prod.mjs <connections.json> <sources.json> out.md
  ```

## 边界（如实记录，不掩盖）

1. **「最近验证」列多为 2026-11-27**：宿主 `staleRefreshEnabled=false`，自动重扫关闭；
   最新一轮我只对 RABBITMQ 来源做了定向 `refresh-stale`。其余产品的连通结论是上一轮快照，
   **不是本轮新测**。
2. **32 条不可达全部指向 `qa2/uat2-config-nacos` 上的直连类连接**（MYSQL/ROCKETMQ/KAFKA/REDIS/MILVUS 等）：
   这些是「连接串直连不可达」的真实结果，与云 OpenAPI 的可用性**是两条独立通路**——
   云侧 AK/SK 已实测可拉元数据（见 `CLOUD-CREDENTIAL-PROOF-20261128.md`），
   所以它们的资源仍能入库；清单反映的是「连接本体连不上」。
3. **ROCKETMQ 15 条**占近半：与「云盘点可枚举、但控制台直连端口不通」一致（内网/白名单）。
   若要它们从清单消失，需要打通网络或把这些连接标记为「已下线」（`enabled=false` 会退出检索，
   但**当前入口仍是 yml**，控制台只生成片段）。
4. 「可达但连不上」仅 3 条，比早前 0 条更接近真实：`es_innodealing_conn(uat)` 认证被拒、
   两条 `polarpg_price_conn` 只读权限受限——都属于「服务端已应答、但拿不到可用数据」。
