# 连接状态与健康结论不一致（2026-11-28 实测）

## 一、现象

生产 `20261128.140532-31c777c`，329 条连接中有 **30 条**「连通状态」与「健康结论」互相矛盾：

| connection | connectivityStatus | healthState | healthReasonCode |
|---|---|---|---|
| polarpg_price_conn (qa) | **PERMISSION_LIMITED** | UNKNOWN | VERIFICATION_NOT_APPLICABLE |
| polarpg_price_conn (uat) | **PERMISSION_LIMITED** | UNKNOWN | VERIFICATION_NOT_APPLICABLE |
| es_innodealing_conn (uat) | **AUTH_FAILED** | **HEALTHY** | null |
| （其余 27 条同类） | | | |

用户看到的是：列表上写着「权限受限」，点开健康叙事却说「该连接不执行自动验证」——
**状态词与原因对不上，无法据此行动**。

## 二、已排除的原因

1. **不是历史陈旧数据**：这些行属于 `snapshot-20261128-060737-1`（当天 06:07 生成，
   `stale=false`），与正常行同批。
2. **不是投影写入时错配**：`toConnDoc`（`InfrastructureConnectionSnapshotStoreImpl:497,505`）
   的 `connectivityStatus` 与 `healthReasonCode` 取自同一个 `row`；`project()` 内部也直接读
   `row.getConnectivityStatus()`。写入侧是自洽的。
3. **不是验证历史缺失**：`GET /connections/{id}/verification-history` 返回
   `PERMISSION_LIMITED` + `reasonCode=AUTH_PERMISSION_LIMITED`（2026-09-16 四次），
   说明**这个原因码曾经是有的**。

## 三、尚未定位的可能成因（下一步）

- 快照发布后 connectivity 被单独 carryOver/回写，而 health 五字段没有随之重算；
- `InfrastructureConnectionHealth.evaluate` 收到的 `connectivityStatus` 为 null
  （否则会走 PERMISSION_LIMITED 分支给出 `AUTH_PERMISSION_LIMITED`），
  但同一行的投影列却是 PERMISSION_LIMITED —— 需要确认是否有第二条写入路径只更新前者。

定位方法：查 `infra_connection_snapshot_record` 该行的 `connectivity_status` 与
`health_reason_code` 是否已矛盾（若记录表本身矛盾，问题在上游写入；若记录表自洽，
问题在投影搬运或列表读取）。

## 四、为什么这条重要

用户判词是「整个链路的可观测性非常差」。**状态与原因互斥**是最伤信任的一类：
维护者看到「权限受限」会去补权限，看到「不适用验证」会认为无需处理——两种动作完全相反。

## 五、复现

```bash
# 取 329 条连接
GET /api/infrastructure/connections?pageNum=1&pageSize=200   # 分页取全
# 统计矛盾
connectivityStatus ∈ {UNREACHABLE, PERMISSION_LIMITED, AUTH_FAILED}
  AND healthReasonCode == 'VERIFICATION_NOT_APPLICABLE'
# 2026-11-28 结果：30 / 329
```
