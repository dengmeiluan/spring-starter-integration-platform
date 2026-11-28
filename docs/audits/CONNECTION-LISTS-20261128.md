# 连接可观测清单（线上 · 2026-11-28）

> ⚠️ **两套口径，数字不同是正常的**，别把其中一个当成「错的那个」：
> - **来源口径**（本文件第二～四节，按扫描源统计）：数据来自 `GET /api/infrastructure/resource-locator/sources`。
>   用于看「哪条采集链路坏了」。
> - **连接口径**（本节，按连接行统计）：数据来自 `GET /api/infrastructure/connections`，
>   **与「接入链路」页上两个按钮显示的数字一致**。用于看「哪条连接不可用」。
>
> 一个来源可覆盖多条连接、一条连接也可能没有独立来源，因此两个口径不相等。

## 连接口径（与 #/pipeline 页面一致，329 条连接）

实测 2026-11-28 14:0x，生产 `20261128.140532-31c777c`。
**数字由产品自己的 `pipelineView.ts` 纯函数直接算出**（脚本 `scripts/probe-pipeline-lists.mjs`
import 被测模块，不是另写一份等价逻辑——手写复刻曾算成 12 条，与页面不符）。

| 分组 | 条数 | 说明 |
|---|---|---|
| 正常 | 169 | triage=ok |
| 未验证 | 116 | 该产品无连通验证器或尚未探测，**不计入两张清单** |
| 仅元数据 | 5 | triage=incomplete，**也不计入两张清单**（页面判据把「已解析但只有元数据」视为可用） |
| **可达但连不上** | **3** | ES(uat) 认证失败 1 + PolarDB PG(qa/uat) 权限受限 2 |
| **不可达** | **32** | 全部 connectivityStatus=UNREACHABLE（offline 0 条） |

不可达按产品：ROCKETMQ 15、MYSQL 4、KAFKA 3、POLARDB_POSTGRESQL 3、ELASTICSEARCH 2、
MILVUS 2、REDIS 2、CANAL 1、KETTLEPACK 1、ORACLE 1、SQLSERVER 1。

> ⚠️ **为什么「可达但连不上」只有 3 条，但失败连接有 44 条**：页面判据刻意窄——
> 「仅元数据」「零资源」「未验证」都不算这张清单（它们能解析出东西，只是不完整），
> 只有「服务端应答了但拒绝/拿不到数据」（认证失败/权限受限）才算。这是判据选择，不是漏算。

---

## 来源口径（按扫描源，308 个来源）

数据源：`GET /api/infrastructure/resource-locator/sources`（生产 `20261128.122350-ea449a8`，308 个来源）

## 汇总

| 分组 | 条数 | 判据 |
|---|---|---|
| 正常 | 265 | scanStatus=SUCCESS |
| 可达但连不上 | 38 | 有往返、但 SOURCE_PARTIAL / SOURCE_TIMEOUT / READONLY_* |
| 不可达 | 5 | SOURCE_UNREACHABLE |
| 其中持续失败（连续失败≥100 次） | 5 | consecutiveFailures≥100，多数 dur=0（预算耗尽即放弃，非中间件超时） |


## 零、持续失败（无人干预的实证）

> 这组是本轮最重要的发现：连接连续失败**数千次**仍在被反复调度，说明缺一个持续观察并介入的入口。`dur=0` 表示在预算耗尽/池排队阶段即放弃，不是中间件超时（见 §6.20 既定语义）。
> **本组是第二组（可达但连不上）的子集**，单列出来是因为它回答的是另一个问题：不只是「这条坏了」，而是「坏了 4288 次仍无人止住」。

| 来源 | 环境 | 资源类型 | 状态 | 错误码 | 连续失败 | 资源数 | 耗时ms | 最后成功 |
|---|---|---|---|---|---|---|---|---|
| ROCKETMQ · prod · aliyun-prod | prod | CONSUMER_GROUP,INSTANCE,TOPIC | FAILED | SOURCE_TIMEOUT | 4288 | 0 | 0 | 2026-09-28T23:45:56.129 |
| ELASTICSEARCH · prod · aliyun-prod | prod | INSTANCE | FAILED | SOURCE_TIMEOUT | 4275 | 0 | 0 | 2026-09-28T23:45:56.410 |
| ELASTICSEARCH · prod · aliyun-prod | prod | INSTANCE | FAILED | SOURCE_TIMEOUT | 4272 | 0 | 0 | 2026-09-28T23:45:56.425 |
| ELASTICSEARCH · prod · aliyun-prod | prod | ALIAS,INSTANCE | FAILED | SOURCE_TIMEOUT | 4263 | 0 | 0 | 2026-09-28T23:45:56.439 |
| ELASTICSEARCH · qa · tencent-qa | qa | INSTANCE | FAILED | SOURCE_TIMEOUT | 450 | 0 | 0 | 2026-11-12T07:50:31.916 |

## 一、连接不可达（5 条）

| 来源 | 环境 | 资源类型 | 状态 | 错误码 | 连续失败 | 资源数 | 耗时ms | 最后成功 |
|---|---|---|---|---|---|---|---|---|
| MYSQL · prod · aliyun-prod | prod | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_UNREACHABLE | 0 | 1 | 10 | 2026-08-25T02:13:45.415 |
| MYSQL · qa · tencent-qa | qa | INSTANCE | PARTIAL | SOURCE_UNREACHABLE | 0 | 1 | 2008 | 从未成功 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_UNREACHABLE | 0 | 1 | 2009 | 2026-09-03T22:42:27.347 |
| MYSQL · uat · tencent-uat | uat | INSTANCE | PARTIAL | SOURCE_UNREACHABLE | 0 | 1 | 3362 | 从未成功 |
| MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_UNREACHABLE | 0 | 1 | 2009 | 2026-09-04T02:35:56.798 |

## 二、可达但连不上 · 部分失败（32 条）

| 来源 | 环境 | 资源类型 | 状态 | 错误码 | 连续失败 | 资源数 | 耗时ms | 最后成功 |
|---|---|---|---|---|---|---|---|---|
| ELASTICSEARCH · prod · aliyun-prod | prod | INSTANCE | FAILED | SOURCE_TIMEOUT | 4275 | 0 | 0 | 2026-09-28T23:45:56.410 |
| ELASTICSEARCH · prod · aliyun-prod | prod | ALIAS,INSTANCE | FAILED | SOURCE_TIMEOUT | 4263 | 0 | 0 | 2026-09-28T23:45:56.439 |
| ELASTICSEARCH · prod · aliyun-prod | prod | INSTANCE | FAILED | SOURCE_TIMEOUT | 4272 | 0 | 0 | 2026-09-28T23:45:56.425 |
| ELASTICSEARCH · qa · tencent-qa | qa | INSTANCE | FAILED | SOURCE_TIMEOUT | 450 | 0 | 0 | 2026-11-12T07:50:31.916 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 5090 | 2026-11-28T03:59:29.411 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 5076 | 2026-11-14T21:20:39.454 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 7008 | 2026-11-28T03:59:22.888 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 5071 | 2026-11-27T23:22:26.382 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 5075 | 2026-11-28T03:59:21.297 |
| MYSQL · qa · tencent-qa | qa | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 144 | 5082 | 2026-11-28T03:22:49.704 |
| MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 6696 | 从未成功 |
| MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE,TABLE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7127 | 从未成功 |
| MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7518 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7810 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 240 | 7186 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 8151 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7135 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7993 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7145 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7808 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 8117 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 6819 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7126 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 8065 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 7684 | 从未成功 |
| POLARDB_MYSQL · uat · tencent-uat | uat | DATABASE,INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 239 | 8073 | 从未成功 |
| RABBITMQ · prod · aliyun-prod | prod | INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 1 | 6 | 从未成功 |
| RABBITMQ · qa · tencent-qa | qa | INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 1 | 55 | 从未成功 |
| RABBITMQ · qa · tencent-qa | qa | INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 1 | 19 | 从未成功 |
| RABBITMQ · uat · tencent-uat | uat | INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 1 | 57 | 从未成功 |
| RABBITMQ · uat · tencent-uat | uat | INSTANCE | PARTIAL | SOURCE_PARTIAL | 0 | 1 | 17 | 从未成功 |
| ROCKETMQ · prod · aliyun-prod | prod | CONSUMER_GROUP,INSTANCE,TOPIC | FAILED | SOURCE_TIMEOUT | 4288 | 0 | 0 | 2026-09-28T23:45:56.129 |

## 三、可达但连不上 · 认证/权限受限（6 条）

| 来源 | 环境 | 资源类型 | 状态 | 错误码 | 连续失败 | 资源数 | 耗时ms | 最后成功 |
|---|---|---|---|---|---|---|---|---|
| POLARDB_MYSQL · prod · aliyun-prod | prod | DATABASE,INSTANCE,TABLE | PARTIAL | READONLY_CREDENTIAL_REQUIRED | 0 | 1 | 6 | 2026-08-31T06:58:38.750 |
| POLARDB_MYSQL · prod · aliyun-prod | prod | DATABASE,INSTANCE | PARTIAL | READONLY_VERIFICATION_FAILED | 0 | 26 | 91 | 从未成功 |
| POLARDB_POSTGRESQL · prod · aliyun-prod | prod | INSTANCE | PARTIAL | READONLY_VERIFICATION_FAILED | 0 | 1 | 22 | 从未成功 |
| POLARDB_POSTGRESQL · prod · aliyun-prod | prod | DATABASE,INSTANCE,SCHEMA,TABLE | PARTIAL | READONLY_VERIFICATION_FAILED | 0 | 6 | 464 | 2026-11-28T02:38:37.497 |
| POLARDB_POSTGRESQL · qa · tencent-qa | qa | INSTANCE | PARTIAL | READONLY_VERIFICATION_FAILED | 0 | 1 | 56 | 从未成功 |
| POLARDB_POSTGRESQL · uat · tencent-uat | uat | INSTANCE | PARTIAL | READONLY_VERIFICATION_FAILED | 0 | 1 | 25 | 从未成功 |

## 四、聚合

### 按产品

| 产品 | 失败条数 |
|---|---|
| POLARDB_MYSQL | 15 |
| MYSQL | 14 |
| RABBITMQ | 5 |
| ELASTICSEARCH | 4 |
| POLARDB_POSTGRESQL | 4 |
| ROCKETMQ | 1 |

### 按环境

| 环境 | 失败条数 |
|---|---|
| uat | 21 |
| qa | 12 |
| prod | 10 |