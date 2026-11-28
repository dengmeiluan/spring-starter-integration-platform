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

## 六、已修与「修了为何还没变」（2.0.320）

**已修**：`credentialStatusOf(null, …)` 此前返回 null，导致该行在「凭据状态」任何
一档都筛不到。现归一到 `UNPROVEN`（与 `InfrastructureConnectionCapabilities` 的
null→UNPROVEN 口径统一），再按健康原因细分。测试 `CredentialStatusOfTest` 6 条，
负控（恢复旧逻辑）→ 4 条红。

**修了线上为何仍是 null**：`credential_status` 是**投影提升列**
（`infra_connection_search_doc`），只在**快照发布**时写入。改代码不会回填既有行。

线上实测（2.0.320 发布后）：
```
credentialStatuses=UNPROVEN              total=94
credentialStatuses=UNPROVEN_PRECHECK     total=46
credentialStatuses=UNPROVEN_UNREACHABLE  total=0   ← 那 30 条应落入此档
```
`UNPROVEN_UNREACHABLE = 0` 正是「列尚未回填」的证据，不是修复无效。

**要让修复可见，需触发一次快照重发**（`POST /api/infrastructure/connections/refresh`）。
这是生产写操作，需明确授权后执行；执行后应重新统计 `UNPROVEN_UNREACHABLE` 应
≥ 30（那 30 条矛盾行的健康原因若仍为 VERIFICATION_NOT_APPLICABLE，则落入 UNPROVEN）。

## 七、仍未解决：状态与健康互相矛盾的根因

`credentialStatus` 归一只是让这些行「能被筛到」，**没有消除矛盾本身**
（connectivity=PERMISSION_LIMITED 却说 VERIFICATION_NOT_APPLICABLE）。
根因定位线索：`reprojectHealth` 用 `published.getParseStatus()`（旧）配
`patch.getConnectivityStatus()`（新），混用两个时点；且只在 LIVE 验证路径触发，
快照发布路径没有等价保护。下一步应在记录表上直接核对这三列是否已矛盾。
