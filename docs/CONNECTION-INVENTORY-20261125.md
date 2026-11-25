# 连接资源清册 · 思维导图（全环境只读，2026-11-25 生产实测）

> 数据来源：quotehub 生产 MCP `infra_connections.list` + `.related`（只读 key，allow-write=false；**未调用任何写动作、未取凭据明文**）。
> Excel：`D:/idea_project/connection-inventory/连接资源清册_全环境_20261125.xlsx`

```mermaid
mindmap
  root((连接资源清册 全环境 2026-11-25))
    范围
      目录总数 329
      qa 连接 108（有资源 101 / 零 7）
      uat 连接 106（有资源 99 / 零 7）
      prod 连接 115（有资源 104 / 零 11）
    资源生成
      有资源 304
      零资源 25(需复核扫描覆盖)
      反查不可得 0
      资源行合计 1303751
      related p50/p95/max 76/279/813ms
    按产品
      REDIS 72
      KAFKA 66
      MYSQL 46
      POLARDB_MYSQL 41
      ROCKETMQ 31
      POLARDB_POSTGRESQL 21
      ELASTICSEARCH 17
      OSS 6
      RABBITMQ 6
      MILVUS 5
    元数据组成(每连接七组)
      身份: connectionId/productType/instanceId/instanceName
      配置坐标: namespaceId/group/dataId/configFormat
      环境来源: environment/providerType/category/regionId
      端点(按key口径裁剪): endpointSummary/detailFields
      健康验证: healthState/healthReasonCode/lastVerifiedAt/latencyMs/stale
      凭据态(仅状态位): secretState/allowedRevealFields/allowedCopyFormats
      资源反查: resources[]/configs[] + resourcesTotal/resourceCount/truncated
    资源最多 TOP8
      qa MYSQL mysql_third_conn = 40473
      qa POLARDB_MYSQL polar_general_conn = 40468
      qa POLARDB_MYSQL polar_hehe_conn = 40468
      qa POLARDB_MYSQL polar_platform_conn = 40468
      qa POLARDB_MYSQL polar_trade_conn = 40468
      qa POLARDB_MYSQL polar_data_conn = 40467
      qa POLARDB_MYSQL polar_datapush_conn = 40467
      qa POLARDB_MYSQL polar_datasync_conn = 40467
    零资源(需复核)
      qa CANAL canal_instance_conn
      uat CANAL canal_instance_conn
      prod CANAL canal_instance_conn
      qa DINGTALK dingtalk_onshore_conn
      uat DINGTALK dingtalk_onshore_conn
      prod DINGTALK dingtalk_onshore_conn
      prod ELASTICSEARCH es_innodealing_conn
      prod ELASTICSEARCH es_intl_conn
      prod ELASTICSEARCH es_onshore_conn
      qa KETTLEPACK kettlepack_onshore_con
```

## ⚠ 可达性与零资源结论（2026-11-25 批量实测）

**可达性（测试域 214 条全部跑过只读校验）**：可达 **170** ／ 不可达 **31** ／ 无只读校验器 **10**
（CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS/SQLSERVER）／ 认证失败 1 ／ 权限受限 2。
生产 115 条按底线**拒绝校验**，保持「未校验」。健康态是目录派生值，**不等于可达**。

**零资源结论（25 条）**：全部集中在**没有资源扫描器/资源模型**的产品
（CANAL 3 / DINGTALK 3 / KETTLEPACK 3 / ORACLE 3 / OSS 6 / SQLSERVER 3），
再加上 3 条 ES + 1 条 ROCKETMQ 需单独复核（同产品其他连接有资源）。
其中 **ORACLE / SQLSERVER 是数据库产品却没有登记扫描来源——属真实覆盖缺口，值得补源**。

## 纯文本版
```
连接资源清册 2026-11-25（全环境只读）
├─ 范围：目录 329 ｜ qa 108(有资源101/零7) ｜ uat 106(有资源99/零7) ｜ prod 115(有资源104/零11)
├─ 资源：有资源 304 ｜ 零 25 ｜ 不可得 0 ｜ 资源行合计 1,303,751
├─ 延迟：related p50 76ms / p95 279ms / max 813ms（回包上限 200，截断位如实回传）
├─ 按产品：REDIS 72，KAFKA 66，MYSQL 46，POLARDB_MYSQL 41，ROCKETMQ 31，POLARDB_POSTGRESQL 21，ELASTICSEARCH 17，OSS 6，RABBITMQ 6，MILVUS 5，CANAL 3，DINGTALK 3，KETTLEPACK 3，ORACLE 3，POSTGRESQL 3，SQLSERVER 3
├─ 按健康态：UNKNOWN 210，HEALTHY 72，BLOCKED 47
├─ 元数据组成（每连接七组）
│   ├─ 身份：connectionId / productType / instanceId / instanceName
│   ├─ 配置坐标：namespaceId / group / dataId / configFormat
│   ├─ 环境来源：environment / providerType / category / regionId
│   ├─ 端点（按 key 口径裁剪）：endpointSummary / detailFields
│   ├─ 健康验证：healthState / healthReasonCode / lastVerifiedAt / latencyMs / stale
│   ├─ 凭据态（只有状态位）：secretState / allowedRevealFields / allowedCopyFormats
│   └─ 资源反查：resources[] + configs[]；resourcesTotal 为真值，resourceCount 为本页返回
├─ 资源最多 TOP8
│   ├─ qa MYSQL · mysql_third_conn → 40473
│   ├─ qa POLARDB_MYSQL · polar_general_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_hehe_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_platform_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_trade_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_data_conn → 40467
│   ├─ qa POLARDB_MYSQL · polar_datapush_conn → 40467
│   └─ qa POLARDB_MYSQL · polar_datasync_conn → 40467
└─ 零资源 25 条（反查成功无目录行：核来源扫描覆盖）
    ├─ qa CANAL · canal_instance_conn
    ├─ uat CANAL · canal_instance_conn
    ├─ prod CANAL · canal_instance_conn
    ├─ qa DINGTALK · dingtalk_onshore_conn
    ├─ uat DINGTALK · dingtalk_onshore_conn
    ├─ prod DINGTALK · dingtalk_onshore_conn
    ├─ prod ELASTICSEARCH · es_innodealing_conn
    ├─ prod ELASTICSEARCH · es_intl_conn
    ├─ prod ELASTICSEARCH · es_onshore_conn
    ├─ qa KETTLEPACK · kettlepack_onshore_conn
    ├─ uat KETTLEPACK · kettlepack_onshore_conn
    ├─ prod KETTLEPACK · kettlepack_onshore_conn
    ├─ qa ORACLE · oracle_datasync_conn
    ├─ uat ORACLE · oracle_datasync_conn
    ├─ prod ORACLE · oracle_datasync_conn
    ├─ qa OSS · oss_onshore_conn
    ├─ uat OSS · oss_onshore_conn
    ├─ prod OSS · oss_onshore_conn
    ├─ qa OSS · oss_sftp_conn
    ├─ uat OSS · oss_sftp_conn
    ├─ prod OSS · oss_sftp_conn
    ├─ prod ROCKETMQ · rocketmq_intl_conn
    ├─ qa SQLSERVER · sqlserver_datasync_conn
    ├─ uat SQLSERVER · sqlserver_datasync_conn
    └─ prod SQLSERVER · sqlserver_datasync_conn
```
