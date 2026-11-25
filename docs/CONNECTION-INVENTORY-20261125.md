# 连接资源清册 · 思维导图（2026-11-25 生产实测）

> 数据来源：quotehub 生产 MCP `infra_connections.list` + `.related`（只读 key，仅测试域连接做反查）。
> Excel 全量版：`D:/idea_project/connection-inventory/连接资源清册_20261125.xlsx`

## Mermaid 思维导图（支持 Mermaid 的阅读器可直接渲染）

```mermaid
mindmap
  root((连接资源清册 2026-11-25))
    范围
      目录总数 329
      纳入验证(测试域) 214
      未纳入(生产/未标) 115
    资源生成结果
      有资源 200
      零资源 14(需复核来源扫描)
      不可得 0
      资源行合计 1198353
    按产品
      REDIS 47
      KAFKA 44
      MYSQL 30
      POLARDB_MYSQL 26
      ROCKETMQ 20
      POLARDB_POSTGRESQL 14
      ELASTICSEARCH 10
      OSS 4
      RABBITMQ 4
      MILVUS 3
    按健康态
      UNKNOWN 168
      HEALTHY 46
    元数据组成(每个连接可读的组成部分)
      身份坐标: connectionId/productType/instanceId/instanceName
      配置坐标: namespaceId/group/dataId/configFormat
      环境与来源: environment/providerType/category/regionId
      端点(口径裁剪): endpointSummary/detailFields
      健康与验证: healthState/healthReasonCode/lastVerifiedAt/latencyMs/stale
      凭据态(仅状态): secretState/allowedRevealFields/allowedCopyFormats
      资源反查: resources[]/configs[] + resourceCount/configCount
    资源最多的连接(TOP8)
      POLARDB_MYSQL polar_data_conn = 40470
      POLARDB_MYSQL polar_datapush_conn = 40470
      POLARDB_MYSQL polar_general_conn = 40470
      POLARDB_MYSQL polar_hehe_conn = 40470
      POLARDB_MYSQL polar_platform_conn = 40470
      POLARDB_MYSQL polar_price_conn = 40470
      POLARDB_MYSQL polar_trade_conn = 40470
      POLARDB_MYSQL polar_datasync_conn = 40468
    零资源(需复核)
      CANAL canal_instance_conn
      CANAL canal_instance_conn
      DINGTALK dingtalk_onshore_conn
      DINGTALK dingtalk_onshore_conn
      KETTLEPACK kettlepack_onshore_conn
      KETTLEPACK kettlepack_onshore_conn
      ORACLE oracle_datasync_conn
      ORACLE oracle_datasync_conn
```

## 纯文本版（不依赖渲染器）

```
连接资源清册 2026-11-25
├─ 范围：目录 329 ｜ 纳入验证 214 ｜ 未纳入(生产/未标) 115
├─ 资源生成：有资源 200 ｜ 零资源 14 ｜ 不可得 0 ｜ 资源行合计 1,198,353
├─ 按产品：REDIS 47，KAFKA 44，MYSQL 30，POLARDB_MYSQL 26，ROCKETMQ 20，POLARDB_POSTGRESQL 14，ELASTICSEARCH 10，OSS 4，RABBITMQ 4，MILVUS 3，CANAL 2，DINGTALK 2，KETTLEPACK 2，ORACLE 2，POSTGRESQL 2，SQLSERVER 2
├─ 按健康态：UNKNOWN 168，HEALTHY 46
├─ 元数据组成（每个连接）
│   ├─ 身份：connectionId / productType / instanceId / instanceName
│   ├─ 配置坐标：namespaceId / group / dataId / configFormat
│   ├─ 环境来源：environment / providerType / category / regionId
│   ├─ 端点（按 key 凭据口径裁剪）：endpointSummary / detailFields
│   ├─ 健康验证：healthState / healthReasonCode / lastVerifiedAt / latencyMs / stale
│   ├─ 凭据态（只有状态位）：secretState / allowedRevealFields / allowedCopyFormats
│   └─ 资源反查：resources[]（resourceKey/逻辑名/产品/环境/位置数）+ configs[]
├─ 资源最多 TOP8
│   ├─ POLARDB_MYSQL · polar_data_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_datapush_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_general_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_hehe_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_platform_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_price_conn → 资源 40470 · 位置 40470
│   ├─ POLARDB_MYSQL · polar_trade_conn → 资源 40470 · 位置 40470
│   └─ POLARDB_MYSQL · polar_datasync_conn → 资源 40468 · 位置 40468
└─ 零资源连接 14 条（反查成功但无目录行：核来源扫描覆盖）
    ├─ CANAL · canal_instance_conn · qa
    ├─ CANAL · canal_instance_conn · uat
    ├─ DINGTALK · dingtalk_onshore_conn · qa
    ├─ DINGTALK · dingtalk_onshore_conn · uat
    ├─ KETTLEPACK · kettlepack_onshore_conn · qa
    ├─ KETTLEPACK · kettlepack_onshore_conn · uat
    ├─ ORACLE · oracle_datasync_conn · qa
    ├─ ORACLE · oracle_datasync_conn · uat
    ├─ OSS · oss_onshore_conn · qa
    ├─ OSS · oss_onshore_conn · uat
    ├─ OSS · oss_sftp_conn · qa
    ├─ OSS · oss_sftp_conn · uat
    ├─ SQLSERVER · sqlserver_datasync_conn · qa
    └─ SQLSERVER · sqlserver_datasync_conn · uat
```
