# 生产两张清单（2026-11-29 实测 · 2.0.363）

连接总数：**329**　快照：`snapshot-20261129-040128-1`　口径：`GET /api/infrastructure/connections`（与 #/pipeline 同源）

> 2.0.371 复核（2026-11-29 18:26，快照 `snapshot-20261129-102351-1`）：连通计数**未变**——
> REACHABLE 189 / NOT_VERIFIED 121 / UNREACHABLE 14 / AUTH_FAILED 1 / PERMISSION_LIMITED 4；
> 本文件两张清单（5 + 14）仍为终态。ORACLE/SQLSERVER 仅补齐了面板能力（2.0.370/371），网络仍不通。

## 一、可达但连不上（5）

> 网络到得了服务端、但拿不到可用数据：认证被拒/权限受限，或协议/白名单层拒绝。
> **含 2 条 MySQL qa：TCP 端口连通，但 MySQL 握手读超时（JDBC `Read timed out`）**——2.0.360 起验证器按「连接阶段 vs 读超时」分档，归 `PERMISSION_LIMITED`（可达但连不上）。

| # | 连接 | 产品 · 环境 · 实例 | 解析 | 连通 | 资源数 | 原因码 | 佐证 |
|---|---|---|---|---|---|---|---|
| 1 | es_innodealing_conn | ELASTICSEARCH · uat · uat2-config-nacos | SUCCESS | AUTH_FAILED | 1 | CREDENTIAL_CAPABILITY_NOT_AVAILABLE |  |
| 2 | mysql_inter_conn | MYSQL · qa · qa2-config-nacos | SUCCESS | PERMISSION_LIMITED | 1 | TARGET_UNREACHABLE |  |
| 3 | mysql_intl_conn | MYSQL · qa · qa2-config-nacos | SUCCESS | PERMISSION_LIMITED | 1 | TARGET_UNREACHABLE |  |
| 4 | polarpg_price_conn | POLARDB_POSTGRESQL · qa · qa2-config-nacos | SUCCESS | PERMISSION_LIMITED | 1 | AUTH_PERMISSION_LIMITED |  |
| 5 | polarpg_price_conn | POLARDB_POSTGRESQL · uat · uat2-config-nacos | SUCCESS | PERMISSION_LIMITED | 1 | AUTH_PERMISSION_LIMITED |  |

## 二、不可达（14）

> 网络层连不上（TARGET_UNREACHABLE/超时）。每条均经宿主 `bash /dev/tcp` 独立复核。

| # | 连接 | 产品 · 环境 · 实例 | 解析 | 连通 | 资源数 | 原因码 | 宿主 TCP 复核 |
|---|---|---|---|---|---|---|---|
| 1 | canal_instance_conn | CANAL · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | — | TARGET_UNREACHABLE | TCP 不通 |
| 2 | es_innodealing_conn | ELASTICSEARCH · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 0 | CREDENTIAL_CAPABILITY_NOT_AVAILABLE | TCP 不通 |
| 3 | kafka_broker_inbound_2_conn | KAFKA · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | CREDENTIAL_CAPABILITY_NOT_AVAILABLE | TCP 不通 |
| 4 | kafka_old_exchange_conn | KAFKA · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | CREDENTIAL_CAPABILITY_NOT_AVAILABLE | TCP 不通 |
| 5 | kafka_trade_biz_conn | KAFKA · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | CREDENTIAL_CAPABILITY_NOT_AVAILABLE | TCP 不通 |
| 6 | kettlepack_onshore_conn | KETTLEPACK · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | — | TARGET_UNREACHABLE | TCP 不通 |
| 7 | milvus_announcement_conn | MILVUS · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 8 | milvus_general_conn | MILVUS · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 9 | mysql_inter_conn | MYSQL · uat · uat2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 10 | mysql_intl_conn | MYSQL · uat · uat2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 11 | oracle_datasync_conn | ORACLE · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | — | TARGET_UNREACHABLE | TCP 不通 |
| 12 | redis_exchange_biz_conn | REDIS · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 13 | redis_spider_conn | REDIS · uat · uat2-config-nacos | SUCCESS | UNREACHABLE | 1 | TARGET_UNREACHABLE | TCP 不通 |
| 14 | sqlserver_datasync_conn | SQLSERVER · qa · qa2-config-nacos | SUCCESS | UNREACHABLE | — | TARGET_UNREACHABLE | TCP 不通 |

## 三、口径说明

- **为什么要独立 TCP 复核**：产品状态由验证器写入，验证器可能把「服务端应答但 API 不支持」「凭据/库名错误」误译成不可达。TCP 握手是网络层事实，二者并列才能区分「真不可达」与「可达但连不上」。
- **本轮修正**：腾讯云 TDMQ RocketMQ 15 条曾因 `examineBrokerClusterInfo`(请求码 106) 不支持被误标不可达，2.0.359 回落按 topic 路由（105）判定，复验后全部 `REACHABLE`。
- **生产 115 条不主动探测**：`verification` 只放开测试域，生产连接显示 `NOT_VERIFIED` 是安全边界，不是能力缺失。
