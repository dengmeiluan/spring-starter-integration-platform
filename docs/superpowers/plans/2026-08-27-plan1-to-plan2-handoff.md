# Plan 1 → Plan 2 交接书

**状态**：Plan 1（后端）10/12 完成，Task 11/12 待办。**Plan 2（前端）尚未编写。**
**生成时间**：2026-08-27
**来源**：`.superpowers/sdd/progress.md` 中随任务零散记录的交接义务，在此收拢为单一清单。

---

## ⚠️ 必须先看清的结构性事实

**Plan 1 的全部成果目前对用户不可见。** 后端做完了健康结论、人话文案、facet 值域、suggest 端点、统一搜索、最近使用，但前端：

- 仍读自己的 `connectionCapabilities.ts` 的 `REASON_TEXT`，没读后端下发的 `healthReasonText`
- 没有调用 `/api/infrastructure/connections/suggest-facets`
- 没有调用 `/api/infrastructure/search`
- 不渲染 `healthState` / `healthNextAction`

**Plan 1 跑完 = 用户界面零变化。** Plan 2 不是锦上添花，它是这批后端工作产生价值的唯一途径。

---

## A. 必做项（不做则 Plan 1 白干）

### 🔴 A0. 【前置阻塞】健康五字段在列表接口上**今天恒为 null**，A1 必须等它修完

**2026-08-27 发现并核实。此前账本里「Task 5 后端链路贯通」的结论不成立。**

Task 8 把 `list`/`refresh` 改成读投影表 `infra_connection_search_doc` 时，**没有把健康列带过去**。六条实测证据：

1. `V8__connection_health.sql` 只给 `infra_connection_snapshot_record` 加了 4 个健康列，对投影表**零引用**
2. `InfrastructureConnectionSearchDoc` 实体与其 Mapper XML 里 `health` 出现 **0 次**
3. `InfrastructureConnectionSnapshotCodec` 里 `health` 出现 **0 次** → `record_json`（= 投影的 `detail_json`）不携带健康数据
4. `toConnectionVO(doc)` —— `list`/`refresh` 的 records **唯一**产出点 —— 不 set 任何健康字段
5. 唯一的健康映射 `InfrastructureConnectionSnapshotStoreImpl.restoreRecord:454` 只喂 `loadPublished` → L1 缓存，而 `pageFromProjection` 注释自己写着「records 丢弃」
6. `healthStates` 被 Normalizer 归一了但**无人读它筛选**；且 `unsupportedFilterDimensionsWarning` **也没列它**（实测只列 `regions/instances/namespaces/groups/accessModes/exportFormats`）

**用户后果**：勾「只看异常」拿回**未过滤的全量列表，且零警告**——而那套 warning 机制存在的全部理由就是「静默忽略的筛选会伪装成已生效」。

**对 Plan 2 的直接后果**：下面 A1 今天改完**渲染不出任何东西**。**必须先修后端这条链路。** 已单独开单（新迁移给投影表加列 + `toConnDoc` + `toConnectionVO` + `connectionWhere` 下推 + 对称回写裁定 + warning 与下推维度集的机械绑定守卫）。

**这个缺陷暴露的验证方法漏洞**（Plan 2 必须避开同款）：Task 5 与 Task 8 **各自单测都绿**，但 Task 8 改了读取路径、静默作废了 Task 5 的链路，而**没有任何测试覆盖端到端**。单元测试各自绿不能证明链路通——**凡跨任务的数据流，必须有一条从库到出参的端到端断言。**

### A1. 健康文案切读后端 —— 待 A0 修完后进行
**现状链路**：`connectionsView.ts:982` → `connectionReasonText(record.reasonCode)` → `connectionCapabilities.ts:198` → `REASON_TEXT[code] || '该连接当前无法直接使用，请查看详情中的下一步或联系来源维护人排查'`

**要做**：
1. `connectionsView.ts:982` 改读后端 `record.healthReasonText`
2. 退役 `connectionCapabilities.ts` 的 `REASON_TEXT`
3. **但 B 族码要保留在前端**：`JOB_*` / `SNAPSHOT_CHANGED` / `SESSION_INVALID` / `PERMISSION_DENIED` / `EXPORT_FORMAT_UNSUPPORTED` 等说的是「任务怎么了」，不属于连接健康域，一起搬会把两个领域搅浑

### A2. `healthReasonText` 为 null 的两种来源必须区分渲染
- **(a) 健康** —— `reasonCode` 本身为 null，「健康即沉默」的正常态，**不渲染任何东西**
- **(b) 文案查不到** —— 该码不在后端文案表里，属于失效，**应给出可执行兜底**

两者视觉表现必须不同。否则「BLOCKED 但无人话」这种失效将**永远不可见**。
（Task 2b 的白名单守卫覆盖了解析失败码，但 `evaluate()` 透传任意 `existingReasonCode`，将来新码绕过白名单仍可能发生。）

### A3. 健康即沉默的渲染契约
`healthState == HEALTHY` 时**一律不渲染任何状态元素**。这是整个设计的核心——248 行里 245 行显示绿点等于零信息量。

### A4. `share` 横条渲染需 clamp 到 1
后端**刻意不做运行时钳制**（钳制会把不一致藏起来而不是暴露出来），钳制是渲染层职责。
残余风险：`record_count` 与 facet 重算是同一事务内两处独立写入，若前者写错（如写了去重后的数），`share > 1` 仍会发生且后端守卫测试抓不到。

---

## B. 已知缺口（Plan 2 需知晓，或需单独开单）

### B1. 🔴 统一搜索目前只有两类对象，不是三类
`RESOURCE` **刻意不在可读白名单内**，理由是**行级授权缺口而非权限串**——需先给该分区补上与资源侧 `TrustedLocationExists` 等价的授权判据。

**后果：命令面板暂时搜不到资源**，RESOURCE 分区只写不读。fail-closed 是正确语义，但「三类对象混排」的承诺目前只兑现连接与平台链接两类。**需单独开单补齐**，前端设计时不要假设资源可搜。

### B2. 命令面板空态的三块内容，后端就绪度不一
设计里空态给三样：**待处理 / 最近使用 / 常用命令**。
- 「最近使用」→ Task 9 已就绪（`infra_user_recent`）
- 「待处理」→ 健康状态已可筛（Task 5 的 `healthStates`）
- 「常用命令」→ 纯前端，无后端依赖

### B3. 搜索语法从未被告知用户
`~容错` / `*通配` / 空格 AND 这些能力**今天没有任何地方告诉用户它存在**（`searchSyntax.ts` 已实现）。命令面板输入区应内联提示。

---

## C. 待真库冒烟清单（本仓库无法自证，上线前必须验）

1. **`V11__unified_search_doc.sql` 从未被任何引擎执行过** —— H2 不认 `USING bm25 / pdb.jieba`，**原理上无法用 H2 兜住**，只有文本守卫。需 PolarDB 冒烟。
2. **MySQL 侧 V7 的存储过程判存块 + `CALL` + 回填 `UPDATE` 三条语句从未被任何引擎执行**（Task 7c 记录）。注：MySQL 目录已废弃保留，优先级低。
3. **「MySQL 默认 collation 不敏感、PG 敏感」这个前提本身未被实测** —— H2 `MODE=MySQL` 不模拟 `_ci` 排序规则。改造理由不受影响（目的是消除对 collation 的依赖），但**改造前的分歧是文档推断，不是实测**。
4. **`instance` 维基数未实测** —— 仓库内无生产数据。上界 = 快照内 distinct `instanceName` ≤ 连接总数。若线上能拿到计数，值得复核一次。

---

## D. 已知残余（判断为可接受，记录以免被当成新发现）

- **最近使用列表的并列顺序不确定**：`ORDER BY last_used_at DESC, use_count DESC` 无唯一列做最终决胜。观感问题，非正确性问题。
- **`infra_unified_search_doc` 的 `update_time` 双方言差异在本表可观测**（本表按 key upsert、会真的 UPDATE 单行）。缓解办法（维护方 upsert 时显式写 `update_time`）已写进文件头，**维护方未落地前该差异存在**。
- **Task 6 的两处测试断言用了真实取值域里不存在的值**（`parseStatus="PARSED"`、`permissionProofStatus="VERIFIED"`），走 fallback 返回原值故测试照过。不是 bug，但那两条断言并未验证真实取值域。

---

## E. 跨任务通用教训（Plan 2 沿用）

1. **端到端断言不可省** —— 本次最严重的缺陷（A0）就是这么来的：Task 5 与 Task 8 各自单测全绿，但 Task 8 改了读取路径、**静默作废**了 Task 5 的链路，而没有任何测试覆盖从库到出参的完整路径。**凡跨任务的数据流，必须有一条端到端断言。**
2. **变异检查不是可选项** —— 连续多个任务各自抓出一条「看着饱满、实际没有牙」的断言（最典型：对整个文件断言 `contains("update_time")`，而列声明本身就含这个词，**永远为真**）。核心断言写完必须故意改坏实现确认它变红，**且做完立刻恢复**——有一次工作区停在被改坏的状态，改坏的恰好是权限隔离约束。
3. **否定性断言要换多个命名口径再确认** —— 派单方曾因 grep 搜错名字（搜 `parseStatusLabel`，实际叫 `connectionStatusLabel`）就断言「标签表不存在」，据此下的裁定会导致「用户看到的词搜不到」。
4. **grep 可能自己藏答案** —— `InfrastructureConnectionServiceImpl.java` 含一个**裸 NUL 字节**，grep 把这个 1400 行核心文件判成二进制，只打印「Binary file … matches」而**吞掉所有命中行**，看起来就像干净的否定结果。**核实该文件必须用 `grep -a`。**
5. **陈旧的测试报告和没跑过测试一样危险** —— 曾两次因读了重构前 / 上一轮变异留下的报告而得到假结论，一次差点去「修」一段本来正确的代码。看到失败先重跑。
6. **用户敲的就是他在界面上看到的那个词** —— 新写标签前先确认界面现在显示什么，逐字沿用；另写一套会亲手制造「看到的搜不到」。
7. **失效放大方向要对** —— 别让「命令面板少一类候选」有权回滚整次快照发布；别让「敲大写搜不到」升级成「什么都搜不到」；别让「抽屉里少一个数字」拖垮整个列表。
8. **`null` 与 `0`／`null` 与「空」不是一回事** —— `resourceCount` 为 null 是「不知道」、0 是「确实没有」；`healthReasonText` 为 null 可能是「健康」也可能是「文案查不到」。一视同仁渲染就是把「没查到」伪装成「没有」。

