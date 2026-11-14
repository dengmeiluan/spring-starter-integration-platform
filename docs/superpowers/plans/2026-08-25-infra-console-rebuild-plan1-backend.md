# Plan 1 · 后端数据层与契约（健康结论下沉 / 统一检索 / 聚合物化）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让后端首次给出「这条连接到底能不能用、为什么、下一步做什么」的单一结论，并提供跨对象检索、值域 suggest 与三张聚合表，为前端重塑（Plan 2/3）铺好契约。

**Architecture:** 在 `infra_connection_snapshot_record` 上增派生列 `health_state` / `health_reason_code` / `health_reason_text` / `health_next_action`，由一个**纯函数** `InfrastructureConnectionHealth` 在快照轮转时计算并落库。前端 `connectionsView.ts` 中散落 9 处的健康判断逻辑与 `connectionCapabilities.ts` 中 30+ 条人话文案，一并收敛到后端成为单一来源。在此之上加 facet 值域物化表（支撑「敲值不敲 key」的 suggest）、统一搜索文档扩展（支撑命令面板跨对象混排）与三张聚合/用户态表。

**Tech Stack:** **Java 8**（`<java.version>1.8</java.version>`，构建 JDK 1.8.0_202 —— 本模块是被宿主应用依赖的 starter，抬高 JDK 地板是对所有使用方的破坏性变更，故全程按 Java 8 写）/ Spring Boot / MyBatis / PostgreSQL（PolarDB pg_search 方言）+ MySQL 8.0 双方言迁移 / JUnit 5（含 `@ParameterizedTest` + `@MethodSource`）

## Global Constraints

- **语言级别：Java 8，无例外。** `<java.version>1.8</java.version>`，构建 JDK `1.8.0_202`。本模块是被宿主应用（quotehub 等）依赖的 starter，抬高 JDK 地板 = 对所有使用方的破坏性变更，不在本次范围内。既有代码零 Java 9+ 用法，必须保持。强制替换表：
  - `record X(...)` → `final class X` + 私有 final 字段 + 全参构造 + **同名无 `get` 前缀访问器**（`state()` 而非 `getState()`，测试代码据此编写，契约不变）
  - `Set.of(...)` / `List.of(...)` / `Map.of(...)` → `Collections.unmodifiableSet(new HashSet<>(Arrays.asList(...)))` 等。**额外收益**：`Set.of` 的 `contains(null)` 会抛 NPE，与「null 入参降级而非抛异常」的契约冲突，`HashSet` 顺带修掉
  - `String.isBlank()` → `trim().isEmpty()`；`String.strip()` → `trim()`
  - 无 `var`、无 switch 表达式（`->` 形式）、无文本块、无 `Stream.toList()`（用 `collect(Collectors.toList())`）
  - 若某类型将进入 HTTP 响应体，`state()` 这类无 `get` 前缀访问器 Jackson 默认不识别——但本计划中 `InfrastructureHealthVerdict` / `InfrastructureHealthNarration` **均为内部派生类型，不进响应体**（VO 只携带其展开后的基本类型字段），故无需配置 Jackson。新增类型若要进响应体，必须在该任务简报中显式说明序列化策略。
- 模块根目录：`infrastructure-spring-boot-starter/`。所有 `mvn` 命令在此目录执行。
- **迁移只写 PG 一侧（2026-08-27 裁定，推翻本计划原先的「双方言」要求）**：新迁移**只**放 `src/main/resources/infra-schema-pg/`。依据 `InfrastructureProperties:93-96` 原文——默认 `locations = classpath:infra-schema-pg`，「旧 infra-schema（MySQL 方言）**废弃保留，仅供存量 MySQL 库的历史追溯，不再被默认装配执行**」。给一个不再被执行的目录新增迁移，等于为不存在的表维护第二套 DDL（Task 8 甚至要为它维护第二套全文检索打分算法：PG 的 bm25+jieba vs MySQL 的 FULLTEXT+ngram）。
  - 本计划原写「两侧必须同版本号同语义」，**那是派单方未核实分支存活状态的错误**，已致 Task 3 / 6 / 7c / 8 各白写一个 MySQL 迁移文件。
  - 已写的 4 个 MySQL 文件（`V5__connection_health` / `V6__facet_value` / `V7__facet_value_normalized_lower` / `V8__unified_search_doc`）**保留不删**：已提交、零运行时成本，且若某宿主显式把 `locations` 指向该目录仍可用；删除无收益且有风险。
  - **Task 9 起只写 PG 侧。**
- 迁移幂等：一律 `CREATE TABLE IF NOT EXISTS` / `ADD COLUMN IF NOT EXISTS`；MySQL 8.0 无 `ADD COLUMN IF NOT EXISTS`，沿用 `V4__logical_group_and_scan_backoff.sql` 的存储过程判存惯例。
- 迁移文件头必须写 `-- ===` 包裹的中文说明块，交代表用途、幂等策略与等价性——与 `V7__source_registry.sql` 一致。
- 状态取值域（不得臆造）：
  - `parseStatus` ∈ `SUCCESS` / `METADATA_ONLY` / `ERROR` / `UNKNOWN`
  - `connectivityStatus` ∈ `NOT_VERIFIED` / `VERIFYING` / `REACHABLE` / `AUTH_FAILED` / `PERMISSION_LIMITED` / `UNREACHABLE` / `POLICY_BLOCKED` / `UNSUPPORTED`
  - `secretState` ∈ `AVAILABLE` / `MISSING` / `ENCRYPTED` / `EXTERNAL_REFERENCE` / `UNSUPPORTED`
  - `accessMode` ∈ `READ_WRITE` / `READ_ONLY` / `QUERY_ONLY` / `METADATA_ONLY` / `RESTRICTED`
  - `permissionProofStatus` 初始值 `UNPROVEN`（见 `InfrastructureConnectionCapabilities` 构造器默认）
- 新增 `health_state` 取值域：`HEALTHY` / `DEGRADED` / `BLOCKED` / `UNKNOWN`。
- 所有面向用户的文案一律中文，与既有 `REASON_TEXT` 风格一致：说清**发生了什么**与**下一步**，不出现「请切换到某标签」式的导航指令。
- 性能预算（Task 12 验收）：列表 p95 < 200ms、suggest p95 < 80ms、跨对象搜索 p95 < 150ms。
- 每个 Task 结束必须提交，提交信息用 Conventional Commits，中文描述。

---

### Task 1: 健康派生纯函数

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealth.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealthState.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureHealthVerdict.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealthTest.java`

**Interfaces:**
- Consumes: 无（纯函数，无依赖）
- Produces:
  - `enum InfrastructureConnectionHealthState { HEALTHY, DEGRADED, BLOCKED, UNKNOWN }`
  - `final class InfrastructureHealthVerdict`（字段 state / reasonCode / nextActionCode，访问器无 get 前缀）
  - `InfrastructureConnectionHealth.evaluate(String parseStatus, String connectivityStatus, String secretState, String permissionProofStatus, String environment, String existingReasonCode) -> InfrastructureHealthVerdict`

判定顺序（**首条命中即返回**，顺序本身是契约，测试会锁死）：

| 序 | 条件 | state | reasonCode | nextActionCode |
|---|---|---|---|---|
| 1 | `parseStatus == "ERROR"` | BLOCKED | 沿用入参 `existingReasonCode`，为空则 `REQUIRED_FIELDS_MISSING` | `VIEW_SOURCE_CONFIG` |
| 2 | `parseStatus == "UNKNOWN"` | UNKNOWN | `UNSUPPORTED_LAYOUT` | `VIEW_SOURCE_CONFIG` |
| 3 | `secretState == "MISSING"` | BLOCKED | `CREDENTIAL_FIELD_MISSING` | `COMPLETE_CREDENTIAL` |
| 4 | `connectivityStatus == "POLICY_BLOCKED"` | BLOCKED | `VERIFICATION_POLICY_BLOCKED` | `NONE` |
| 5 | 生产环境 且 `permissionProofStatus == "UNPROVEN"` | BLOCKED | `PRODUCTION_READ_ONLY_APPROVAL_REQUIRED` | `READONLY_PRECHECK` |
| 6 | `connectivityStatus ∈ {UNREACHABLE, AUTH_FAILED}` | DEGRADED | `TARGET_UNREACHABLE` / `AUTH_FAILED` | `RETRY_VERIFY` |
| 7 | `connectivityStatus == "PERMISSION_LIMITED"` | DEGRADED | `AUTH_PERMISSION_LIMITED` | `RETRY_VERIFY` |
| 8 | `connectivityStatus == "UNSUPPORTED"` | UNKNOWN | `VERIFICATION_PRODUCT_UNSUPPORTED` | `NONE` |
| 9 | `connectivityStatus ∈ {NOT_VERIFIED, VERIFYING}` | UNKNOWN | `VERIFICATION_NOT_APPLICABLE` | `RUN_VERIFY` |
| 10 | 兜底 | HEALTHY | `null` | `NONE` |

生产环境判定：`environment` 归一小写后 ∈ `{prd, prod, production}`（与 `connectionCapabilities.ts` 的 `ENVIRONMENT_LABELS` 对齐）。

`parseStatus == "METADATA_ONLY"` 不单独成条——它落到第 6~10 条按连通性判定，因为「只有元数据」不等于不可用。

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class InfrastructureConnectionHealthTest {

    private static Stream<Arguments> verdicts() {
        return Stream.of(
                Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", "REQUIRED_FIELDS_MISSING",
                        InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                Arguments.of("UNKNOWN", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "UNSUPPORTED_LAYOUT", "VIEW_SOURCE_CONFIG"),
                Arguments.of("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "CREDENTIAL_FIELD_MISSING", "COMPLETE_CREDENTIAL"),
                Arguments.of("SUCCESS", "POLICY_BLOCKED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.BLOCKED, "VERIFICATION_POLICY_BLOCKED", "NONE"),
                Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null,
                        InfrastructureConnectionHealthState.BLOCKED, "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "READONLY_PRECHECK"),
                Arguments.of("SUCCESS", "UNREACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "TARGET_UNREACHABLE", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "AUTH_FAILED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "AUTH_FAILED", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "PERMISSION_LIMITED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.DEGRADED, "AUTH_PERMISSION_LIMITED", "RETRY_VERIFY"),
                Arguments.of("SUCCESS", "UNSUPPORTED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_PRODUCT_UNSUPPORTED", "NONE"),
                Arguments.of("SUCCESS", "NOT_VERIFIED", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                Arguments.of("SUCCESS", "VERIFYING", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                // METADATA_ONLY 不阻塞：连通即健康
                Arguments.of("METADATA_ONLY", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.HEALTHY, null, "NONE"),
                Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                        InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));
    }

    @ParameterizedTest
    @MethodSource("verdicts")
    void evaluateFollowsOrderedTruthTable(String parseStatus,
                                          String connectivityStatus,
                                          String secretState,
                                          String permissionProofStatus,
                                          String environment,
                                          String existingReasonCode,
                                          InfrastructureConnectionHealthState expectedState,
                                          String expectedReasonCode,
                                          String expectedNextAction) {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                parseStatus, connectivityStatus, secretState, permissionProofStatus, environment, existingReasonCode);

        assertEquals(expectedState, verdict.state());
        if (expectedReasonCode == null) {
            assertNull(verdict.reasonCode());
        } else {
            assertEquals(expectedReasonCode, verdict.reasonCode());
        }
        assertEquals(expectedNextAction, verdict.nextActionCode());
    }

    @Test
    void parseErrorOutranksProductionApprovalGate() {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                "ERROR", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null);

        assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state());
        assertEquals("REQUIRED_FIELDS_MISSING", verdict.reasonCode());
    }

    @Test
    void productionAliasesAreAllRecognised() {
        for (String production : new String[] {"prd", "prod", "production", "PROD", " Production "}) {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    "SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", production, null);
            assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state(), production);
        }
    }

    @Test
    void nullInputsDegradeToUnknownRatherThanThrow() {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                null, null, null, null, null, null);

        assertEquals(InfrastructureConnectionHealthState.UNKNOWN, verdict.state());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureConnectionHealthTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureConnectionHealth`

- [ ] **Step 3: 写枚举与结论记录**

`InfrastructureConnectionHealthState.java`：

```java
package io.github.dengmeiluan.infra.core;

/** 连接健康结论四态：前端「健康即沉默」的服务端根基。 */
public enum InfrastructureConnectionHealthState {
    /** 可直接取用，前端不渲染任何状态元素。 */
    HEALTHY,
    /** 能拿到配置但连通/权限有损，前端行内提示但不阻断取用。 */
    DEGRADED,
    /** 当前拿不到可用配置，前端必须给出 nextAction。 */
    BLOCKED,
    /** 尚未验证或不适用验证，前端以中性色呈现，不算异常。 */
    UNKNOWN
}
```

`InfrastructureHealthVerdict.java`：

```java
package io.github.dengmeiluan.infra.core;

/**
 * 健康结论。reasonCode 为 null 表示健康无需解释；
 * nextActionCode 为 "NONE" 表示无可执行的下一步（而非未知）。
 */
public final class InfrastructureHealthVerdict {

    private final InfrastructureConnectionHealthState state;
    private final String reasonCode;
    private final String nextActionCode;

    public InfrastructureHealthVerdict(InfrastructureConnectionHealthState state,
                                       String reasonCode,
                                       String nextActionCode) {
        this.state = state;
        this.reasonCode = reasonCode;
        this.nextActionCode = nextActionCode;
    }

    public InfrastructureConnectionHealthState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String nextActionCode() {
        return nextActionCode;
    }
}
```

- [ ] **Step 4: 写纯函数实现**

```java
package io.github.dengmeiluan.infra.core;

import java.util.Locale;
import java.util.Set;

/**
 * 健康派生（纯函数，无依赖、无副作用）。
 *
 * 背景：此前后端只存 parseStatus / connectivityStatus / secretState 三个原始状态，
 * 从不给出「这条能不能用」的结论，前端只能把三个状态各摊一列让用户脑内合成
 * （248 行里 245 行显示绿点，零信息量），并在 connectionsView.ts 中散落 9 处
 * 复制粘贴的判定。本类是那段逻辑的唯一归宿。
 *
 * 判定顺序即契约：首条命中即返回，顺序由 InfrastructureConnectionHealthTest 锁死。
 * 排序原则是「离取用最近的阻塞优先」——解析失败比生产审批更根本，
 * 因为解析不出来时连审批都没有意义。
 */
public final class InfrastructureConnectionHealth {

    // 用 HashSet 而非 Set.of：Java 8 无 Set.of；且 Set.of 的 contains(null) 会抛 NPE，
    // 与本函数「全 null 入参降级为 UNKNOWN 而非抛异常」的契约冲突。
    private static final Set<String> PRODUCTION_ENVIRONMENTS = setOf("prd", "prod", "production");
    private static final Set<String> UNREACHABLE_STATUSES = setOf("UNREACHABLE", "AUTH_FAILED");
    private static final Set<String> PENDING_STATUSES = setOf("NOT_VERIFIED", "VERIFYING");
    private static final String NONE = "NONE";

    private static Set<String> setOf(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }

    private InfrastructureConnectionHealth() {
    }

    public static InfrastructureHealthVerdict evaluate(String parseStatus,
                                                       String connectivityStatus,
                                                       String secretState,
                                                       String permissionProofStatus,
                                                       String environment,
                                                       String existingReasonCode) {
        String parse = upper(parseStatus);
        String connectivity = upper(connectivityStatus);
        String secret = upper(secretState);
        String proof = upper(permissionProofStatus);

        if ("ERROR".equals(parse)) {
            String reason = existingReasonCode == null || existingReasonCode.trim().isEmpty()
                    ? "REQUIRED_FIELDS_MISSING"
                    : existingReasonCode;
            return verdict(InfrastructureConnectionHealthState.BLOCKED, reason, "VIEW_SOURCE_CONFIG");
        }
        if ("UNKNOWN".equals(parse)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "UNSUPPORTED_LAYOUT", "VIEW_SOURCE_CONFIG");
        }
        if ("MISSING".equals(secret)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED, "CREDENTIAL_FIELD_MISSING", "COMPLETE_CREDENTIAL");
        }
        if ("POLICY_BLOCKED".equals(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED, "VERIFICATION_POLICY_BLOCKED", NONE);
        }
        if (isProduction(environment) && "UNPROVEN".equals(proof)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED,
                    "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "READONLY_PRECHECK");
        }
        if (UNREACHABLE_STATUSES.contains(connectivity)) {
            String reason = "AUTH_FAILED".equals(connectivity) ? "AUTH_FAILED" : "TARGET_UNREACHABLE";
            return verdict(InfrastructureConnectionHealthState.DEGRADED, reason, "RETRY_VERIFY");
        }
        if ("PERMISSION_LIMITED".equals(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.DEGRADED, "AUTH_PERMISSION_LIMITED", "RETRY_VERIFY");
        }
        if ("UNSUPPORTED".equals(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_PRODUCT_UNSUPPORTED", NONE);
        }
        if (connectivity == null || PENDING_STATUSES.contains(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY");
        }
        return verdict(InfrastructureConnectionHealthState.HEALTHY, null, NONE);
    }

    private static InfrastructureHealthVerdict verdict(InfrastructureConnectionHealthState state,
                                                       String reasonCode,
                                                       String nextActionCode) {
        return new InfrastructureHealthVerdict(state, reasonCode, nextActionCode);
    }

    private static boolean isProduction(String environment) {
        if (environment == null) {
            return false;
        }
        return PRODUCTION_ENVIRONMENTS.contains(environment.trim().toLowerCase(Locale.ROOT));
    }

    private static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q test -Dtest=InfrastructureConnectionHealthTest`
Expected: PASS，17 个用例全绿（14 参数化 + 3 独立）

- [ ] **Step 6: 提交**

```bash
git add src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealth.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealthState.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureHealthVerdict.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionHealthTest.java
git commit -m "feat(infra): 健康派生纯函数——三个原始状态收敛为单一可用性结论"
```

---

### Task 2: 人话文案与下一步动作的单一来源

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureHealthNarrative.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureHealthNarrativeTest.java`
- Reference（只读，不改）: `console/src/pages/connectionCapabilities.ts:67-105`（现有 `REASON_TEXT`）

**Interfaces:**
- Consumes: Task 1 的 `InfrastructureHealthVerdict`
- Produces:
  - `final class InfrastructureHealthNarration`（字段 reasonText / nextActionCode / nextActionLabel，访问器无 get 前缀）
  - `InfrastructureHealthNarrative.narrate(InfrastructureHealthVerdict verdict) -> InfrastructureHealthNarration`
  - `InfrastructureHealthNarrative.reasonText(String reasonCode) -> String`（未知 code 返回 `null`，不抛异常）

文案来源：直接搬 `connectionCapabilities.ts` 的 `REASON_TEXT`，**逐字保留**已有条目（用户已熟悉），仅新增 `CREDENTIAL_FIELD_MISSING` 一条。

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureHealthNarrativeTest {

    @Test
    void healthyVerdictNarratesNothing() {
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                new InfrastructureHealthVerdict(InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));

        assertNull(narration.reasonText());
        assertEquals("NONE", narration.nextActionCode());
        assertNull(narration.nextActionLabel());
    }

    @Test
    void blockedCredentialVerdictCarriesPlainLanguageAndButtonLabel() {
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                new InfrastructureHealthVerdict(
                        InfrastructureConnectionHealthState.BLOCKED,
                        "CREDENTIAL_FIELD_MISSING",
                        "COMPLETE_CREDENTIAL"));

        assertEquals("凭据里缺 password 字段，连接串拼不出来", narration.reasonText());
        assertEquals("补全凭据", narration.nextActionLabel());
    }

    @Test
    void existingFrontendCopyIsPreservedVerbatim() {
        assertEquals("连接配置缺少必要字段，请检查来源配置结构",
                InfrastructureHealthNarrative.reasonText("REQUIRED_FIELDS_MISSING"));
        assertEquals("目标连接不可达，请检查网络与安全组",
                InfrastructureHealthNarrative.reasonText("TARGET_UNREACHABLE"));
        assertEquals("生产只读能力需要完成预检与二次确认",
                InfrastructureHealthNarrative.reasonText("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED"));
    }

    @Test
    void unknownReasonCodeReturnsNullInsteadOfThrowing() {
        assertNull(InfrastructureHealthNarrative.reasonText("NO_SUCH_CODE"));
    }

    @Test
    void everyNextActionCodeUsedByHealthEvaluationHasALabel() {
        for (String code : new String[] {"VIEW_SOURCE_CONFIG", "COMPLETE_CREDENTIAL", "READONLY_PRECHECK", "RETRY_VERIFY", "RUN_VERIFY"}) {
            String label = InfrastructureHealthNarrative.nextActionLabel(code);
            assertNotNull(label, code);
            assertTrue(label.length() <= 6, code + " 的按钮文案应短于 6 字，实际：" + label);
        }
        assertNull(InfrastructureHealthNarrative.nextActionLabel("NONE"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureHealthNarrativeTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureHealthNarrative`

- [ ] **Step 3: 写实现**

```java
package io.github.dengmeiluan.infra.core;

import java.util.Map;

/**
 * 健康结论的人话与下一步。
 *
 * 文案此前住在前端 console/src/pages/connectionCapabilities.ts 的 REASON_TEXT，
 * 导致「同一个 reasonCode 在不同页面被解释成不同说法」成为可能。此处收为唯一来源，
 * 既有条目逐字保留（用户已熟悉），新增仅 CREDENTIAL_FIELD_MISSING 一条。
 *
 * nextActionLabel 短于 6 字，因为它直接渲染成行内按钮——
 * 原则：系统知道下一步，就做成按钮，不做成句子。
 */
public final class InfrastructureHealthNarrative {

    private static final Map<String, String> REASON_TEXT = Map.ofEntries(
            Map.entry("ENVIRONMENT_NOT_CONFIGURED", "该环境可能未采购、已停用或尚未初始化，请环境维护人确认"),
            Map.entry("SOURCE_METADATA_NOT_CONFIGURED", "来源尚未配置安全连接元数据，请联系管理员补充来源登记"),
            Map.entry("SOURCE_METADATA_AMBIGUOUS", "来源匹配到多条登记，请联系管理员清理重复配置"),
            Map.entry("SOURCE_METADATA_INVALID", "来源登记不完整或地址不安全，请联系管理员修正"),
            Map.entry("CREDENTIAL_CAPABILITY_NOT_AVAILABLE", "当前来源未授予凭据能力，可继续使用安全元数据与查询能力"),
            Map.entry("CREDENTIAL_FIELD_MISSING", "凭据里缺 password 字段，连接串拼不出来"),
            Map.entry("UNSUPPORTED_PRODUCT", "当前产品类型尚未接入连接解析与验证"),
            Map.entry("REQUIRED_FIELDS_MISSING", "连接配置缺少必要字段，请检查来源配置结构"),
            Map.entry("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "生产只读能力需要完成预检与二次确认"),
            Map.entry("PRODUCTION_SECRET_BLOCKED", "生产写权限或未知权限凭据禁止展示与导出"),
            Map.entry("SOURCE_UNREACHABLE", "来源当前不可达，可保留最近成功快照并稍后重试"),
            Map.entry("SOURCE_ACCESS_DENIED", "来源拒绝访问，请核对只读权限范围"),
            Map.entry("NAMESPACE_NOT_FOUND", "未找到登记的命名空间，请核对 Namespace ID"),
            Map.entry("DATA_ID_READ_FAILED", "配置项读取失败，可重试或检查 Data ID 权限"),
            Map.entry("UNSUPPORTED_LAYOUT", "配置结构暂不支持解析，可查看安全来源坐标辅助排查"),
            Map.entry("TARGET_UNREACHABLE", "目标连接不可达，请检查网络与安全组"),
            Map.entry("AUTH_FAILED", "目标认证失败，请核对只读账号状态"),
            Map.entry("AUTH_PERMISSION_LIMITED", "目标可连接但查询权限受限，请补充只读权限"),
            Map.entry("VERIFICATION_PRODUCT_UNSUPPORTED", "该产品尚未接入只读验证，可继续使用安全元数据与资源查询"),
            Map.entry("VERIFICATION_POLICY_BLOCKED", "当前来源或环境不在只读验证范围内，请检查 Provider 登记与权限策略"),
            Map.entry("VERIFICATION_FAILED", "只读验证任务未完成，已保留最近一次安全诊断"),
            Map.entry("ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED", "端点可达；本次仅探测 TCP 连接，未执行登录、查询或权限校验"),
            Map.entry("VERIFICATION_NOT_APPLICABLE", "该类型不执行自动验证，避免产生外部写入、消息或未知权限操作"),
            Map.entry("VERIFICATION_COORDINATES_INVALID", "缺少可安全探测的主机或端口，请检查来源配置字段"));

    private static final Map<String, String> NEXT_ACTION_LABEL = Map.of(
            "VIEW_SOURCE_CONFIG", "查看配置",
            "COMPLETE_CREDENTIAL", "补全凭据",
            "READONLY_PRECHECK", "只读预检",
            "RETRY_VERIFY", "重试连通",
            "RUN_VERIFY", "立即验证");

    private InfrastructureHealthNarrative() {
    }

    public static InfrastructureHealthNarration narrate(InfrastructureHealthVerdict verdict) {
        return new InfrastructureHealthNarration(
                reasonText(verdict.reasonCode()),
                verdict.nextActionCode(),
                nextActionLabel(verdict.nextActionCode()));
    }

    public static String reasonText(String reasonCode) {
        return reasonCode == null ? null : REASON_TEXT.get(reasonCode);
    }

    public static String nextActionLabel(String nextActionCode) {
        return nextActionCode == null ? null : NEXT_ACTION_LABEL.get(nextActionCode);
    }
}
```

同目录新建 `InfrastructureHealthNarration.java`：

```java
package io.github.dengmeiluan.infra.core;

/** 健康结论的呈现层三元组：一句人话 + 一个动作码 + 一个按钮文案。 */
public final class InfrastructureHealthNarration {

    private final String reasonText;
    private final String nextActionCode;
    private final String nextActionLabel;

    public InfrastructureHealthNarration(String reasonText, String nextActionCode, String nextActionLabel) {
        this.reasonText = reasonText;
        this.nextActionCode = nextActionCode;
        this.nextActionLabel = nextActionLabel;
    }

    public String reasonText() {
        return reasonText;
    }

    public String nextActionCode() {
        return nextActionCode;
    }

    public String nextActionLabel() {
        return nextActionLabel;
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q test -Dtest=InfrastructureHealthNarrativeTest`
Expected: PASS，5 个用例全绿

- [ ] **Step 5: 提交**

```bash
git add src/main/java/io/github/dengmeiluan/infra/core/InfrastructureHealthNarrative.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureHealthNarration.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureHealthNarrativeTest.java
git commit -m "feat(infra): 健康人话文案收为后端单一来源——从前端 REASON_TEXT 迁入并新增缺凭据一条"
```

---

### Task 3: 迁移 V8 —— 派生列与索引（PG + MySQL 双方言）

**Files:**
- Create: `src/main/resources/infra-schema-pg/V8__connection_health.sql`
- Create: `src/main/resources/infra-schema/V5__connection_health.sql`
- Test: `src/test/java/io/github/dengmeiluan/infra/schema/ConnectionHealthMigrationTest.java`

**Interfaces:**
- Consumes: Task 1 的 `health_state` 取值域
- Produces: `infra_connection_snapshot_record` 上的 4 个新列与 1 个复合索引，供 Task 4/5 读写

> MySQL 侧目录当前最高版本为 `V4`，故 MySQL 文件用 `V5`；PG 侧最高为 `V7`，故用 `V8`。两侧版本号不同但语义同批——文件头注释须写明这一点。

- [ ] **Step 1: 写失败测试（迁移文件契约测试）**

```java
package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionHealthMigrationTest {

    private String read(String path) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "缺少迁移文件：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void postgresMigrationAddsAllFourHealthColumns() throws IOException {
        String sql = read("infra-schema-pg/V8__connection_health.sql").toLowerCase(Locale.ROOT);

        for (String column : new String[] {"health_state", "health_reason_code", "health_reason_text", "health_next_action"}) {
            assertTrue(sql.contains(column), "PG 迁移缺列：" + column);
        }
        assertTrue(sql.contains("add column if not exists"), "PG 迁移必须幂等");
        assertTrue(sql.contains("idx_infra_connection_record_health"), "PG 迁移缺健康筛选索引");
    }

    @Test
    void mysqlMigrationAddsAllFourHealthColumnsIdempotently() throws IOException {
        String sql = read("infra-schema/V5__connection_health.sql").toLowerCase(Locale.ROOT);

        for (String column : new String[] {"health_state", "health_reason_code", "health_reason_text", "health_next_action"}) {
            assertTrue(sql.contains(column), "MySQL 迁移缺列：" + column);
        }
        assertTrue(sql.contains("information_schema.columns"),
                "MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，必须走 information_schema 判存");
    }

    @Test
    void postgresHealthStateCheckCoversExactlyTheFourStates() throws IOException {
        String sql = read("infra-schema-pg/V8__connection_health.sql");

        assertTrue(sql.contains("chk_infra_connection_record_health_state"), "缺 health_state 取值域约束");
        for (String state : new String[] {"HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"}) {
            assertTrue(sql.contains("'" + state + "'"), "取值域约束缺：" + state);
        }
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=ConnectionHealthMigrationTest`
Expected: FAIL，3 个用例均报 `缺少迁移文件：infra-schema-pg/V8__connection_health.sql`

- [ ] **Step 3: 写 PG 迁移**

```sql
-- ============================================================================
-- V8__connection_health.sql （PostgreSQL / PolarDB pg_search 方言）
-- 连接健康结论派生列：把此前散落在前端 connectionsView.ts 的 9 处状态判定
-- 与 connectionCapabilities.ts 的 30+ 条人话文案，收敛为服务端单一结论。
--   health_state       四态结论（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）
--   health_reason_code 机器可读原因（沿用既有 reason_code 词表）
--   health_reason_text 人话，直接渲染到行内
--   health_next_action 结构化下一步动作码，前端据此渲染按钮
-- 值由 InfrastructureConnectionHealth.evaluate 在快照轮转时计算并落库
-- （见 InfrastructureConnectionSnapshotStoreImpl）。
-- 性能动机：「只看异常」此前需全量拉回前端过滤，加 (snapshot_id, health_state)
-- 复合索引后变为一次索引扫描。
-- 幂等：ADD COLUMN IF NOT EXISTS + CREATE INDEX IF NOT EXISTS。
-- 存量：新列初始为 NULL，触发一次全量刷新（POST /refresh）后回填。
-- 对应 MySQL 侧 infra-schema/V5__connection_health.sql（版本号不同，语义同批）。
-- ============================================================================

ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_state VARCHAR(16) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_reason_code VARCHAR(64) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_reason_text VARCHAR(512) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_next_action VARCHAR(32) NULL;

COMMENT ON COLUMN infra_connection_snapshot_record.health_state IS '健康结论四态：HEALTHY 可直接取用 / DEGRADED 有损可用 / BLOCKED 拿不到可用配置 / UNKNOWN 未验证或不适用';
COMMENT ON COLUMN infra_connection_snapshot_record.health_reason_code IS '机器可读原因码（沿用 reason_code 词表，健康时为 NULL）';
COMMENT ON COLUMN infra_connection_snapshot_record.health_reason_text IS '人话说明，直接渲染到行内（健康时为 NULL——健康即沉默）';
COMMENT ON COLUMN infra_connection_snapshot_record.health_next_action IS '下一步动作码，前端据此渲染单个修复按钮；NONE 表示无可执行动作';

-- 取值域约束：NOT VALID 避免存量 NULL 行阻塞加约束；新写入立即受约束。
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_infra_connection_record_health_state'
    ) THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD CONSTRAINT chk_infra_connection_record_health_state
            CHECK (health_state IS NULL OR health_state IN ('HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN'))
            NOT VALID;
    END IF;
END $$;

-- 「只看异常」的支撑索引：部分索引只收非健康行（248 条里通常仅个位数），
-- 体积远小于全量索引，且恰好命中前端最高频的异常筛选。
CREATE INDEX IF NOT EXISTS idx_infra_connection_record_health
    ON infra_connection_snapshot_record (snapshot_id, health_state)
    WHERE health_state IS NOT NULL AND health_state <> 'HEALTHY';
```

- [ ] **Step 4: 写 MySQL 迁移**

```sql
-- ============================================================================
-- V5__connection_health.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V8__connection_health.sql 语义同批（版本号不同，
-- 因两目录历史进度不一致：MySQL 最高 V4、PG 最高 V7）。
-- 连接健康结论派生列，语义见 PG 文件头。
-- 幂等：MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，沿用 V4 的 information_schema
-- 判存惯例，逐列判存后 ALTER。
-- ============================================================================

DROP PROCEDURE IF EXISTS infra_add_health_columns;
DELIMITER //
CREATE PROCEDURE infra_add_health_columns()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'infra_connection_snapshot_record'
                     AND column_name = 'health_state') THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD COLUMN health_state VARCHAR(16) NULL
                COMMENT '健康结论四态：HEALTHY/DEGRADED/BLOCKED/UNKNOWN';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'infra_connection_snapshot_record'
                     AND column_name = 'health_reason_code') THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD COLUMN health_reason_code VARCHAR(64) NULL
                COMMENT '机器可读原因码（健康时 NULL）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'infra_connection_snapshot_record'
                     AND column_name = 'health_reason_text') THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD COLUMN health_reason_text VARCHAR(512) NULL
                COMMENT '人话说明，直接渲染行内（健康时 NULL）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'infra_connection_snapshot_record'
                     AND column_name = 'health_next_action') THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD COLUMN health_next_action VARCHAR(32) NULL
                COMMENT '下一步动作码；NONE 表示无可执行动作';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics
                   WHERE table_schema = DATABASE()
                     AND table_name = 'infra_connection_snapshot_record'
                     AND index_name = 'idx_infra_connection_record_health') THEN
        ALTER TABLE infra_connection_snapshot_record
            ADD INDEX idx_infra_connection_record_health (snapshot_id, health_state);
    END IF;
END //
DELIMITER ;
CALL infra_add_health_columns();
DROP PROCEDURE IF EXISTS infra_add_health_columns;
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q test -Dtest=ConnectionHealthMigrationTest`
Expected: PASS，3 个用例全绿

- [ ] **Step 6: 提交**

```bash
git add src/main/resources/infra-schema-pg/V8__connection_health.sql \
        src/main/resources/infra-schema/V5__connection_health.sql \
        src/test/java/io/github/dengmeiluan/infra/schema/ConnectionHealthMigrationTest.java
git commit -m "feat(infra): V8/V5 迁移——连接健康派生列与异常部分索引（PG+MySQL 双方言）"
```

---

### Task 4: 快照轮转时计算并落库健康结论

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureConnectionSnapshotRecord.java`（在 `configFormat` 之后、`recordJson` 之前插入 4 个字段）
- Modify: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java:382` 附近（`row.setParseStatus(record.getParseStatus())` 所在的记录装配段）
- Modify: `src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml`（插入语句列清单；若 Mapper 为注解式则改 `InfrastructureConnectionSnapshotMapper.java`）
- Test: `src/test/java/io/github/dengmeiluan/infra/core/ConnectionSnapshotHealthProjectionTest.java`

**Interfaces:**
- Consumes: `InfrastructureConnectionHealth.evaluate(...)`（Task 1）、`InfrastructureHealthNarrative.narrate(...)`（Task 2）
- Produces: `InfrastructureConnectionSnapshotRecord` 上的 `getHealthState()` / `getHealthReasonCode()` / `getHealthReasonText()` / `getHealthNextAction()`，供 Task 5 投影进 VO

- [ ] **Step 1: 先确认装配点的真实上下文**

Run:
```bash
sed -n '370,400p' src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java
```
Expected: 看到 `row.setParseStatus(record.getParseStatus());` 及其相邻的 `setConnectivityStatus` / `setReasonCode` 调用。健康计算插在这一段的**末尾**（所有原始状态都已 set 之后）。

同时确认 Mapper 形态：
```bash
ls src/main/resources/mapper/ 2>/dev/null; grep -n "@Insert\|insertRecords\|@Param" src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureConnectionSnapshotMapper.java | head
```

- [ ] **Step 2: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConnectionSnapshotHealthProjectionTest {

    private InfrastructureConnectionSnapshotRecord record(String parseStatus,
                                                          String connectivityStatus,
                                                          String secretState,
                                                          String proof,
                                                          String environment) {
        InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
        row.setParseStatus(parseStatus);
        row.setConnectivityStatus(connectivityStatus);
        row.setEnvironment(environment);
        InfrastructureConnectionSnapshotHealthProjector.project(row, secretState, proof);
        return row;
    }

    @Test
    void healthyRecordCarriesNoNarrative() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

        assertEquals("HEALTHY", row.getHealthState());
        assertNull(row.getHealthReasonCode());
        assertNull(row.getHealthReasonText());
        assertEquals("NONE", row.getHealthNextAction());
    }

    @Test
    void blockedRecordCarriesPlainLanguageAndAction() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev");

        assertEquals("BLOCKED", row.getHealthState());
        assertEquals("CREDENTIAL_FIELD_MISSING", row.getHealthReasonCode());
        assertEquals("凭据里缺 password 字段，连接串拼不出来", row.getHealthReasonText());
        assertEquals("COMPLETE_CREDENTIAL", row.getHealthNextAction());
    }

    @Test
    void productionUnprovenRecordIsBlockedWithPrecheckAction() {
        InfrastructureConnectionSnapshotRecord row =
                record("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod");

        assertEquals("BLOCKED", row.getHealthState());
        assertEquals("READONLY_PRECHECK", row.getHealthNextAction());
    }

    @Test
    void reasonTextNeverExceedsColumnWidth() {
        InfrastructureConnectionSnapshotRecord row =
                record("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev");

        assertEquals(true, row.getHealthReasonText().length() <= 512);
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q test -Dtest=ConnectionSnapshotHealthProjectionTest`
Expected: 编译失败，`cannot find symbol: method setHealthState` 与 `class InfrastructureConnectionSnapshotHealthProjector`

- [ ] **Step 4: 给实体加 4 个字段**

在 `InfrastructureConnectionSnapshotRecord.java` 的 `private String configFormat;`（第 42 行）之后插入：

```java
    /** 健康结论四态，由 InfrastructureConnectionHealth 在轮转时派生（见 V8 迁移）。 */
    private String healthState;
    /** 机器可读原因码，健康时为 null。 */
    private String healthReasonCode;
    /** 人话说明，健康时为 null——健康即沉默。 */
    private String healthReasonText;
    /** 下一步动作码，NONE 表示无可执行动作。 */
    private String healthNextAction;
```

（实体使用 Lombok `@Data`，getter/setter 自动生成；若该类未标注 Lombok，则手写四组 getter/setter，风格与相邻字段一致。）

- [ ] **Step 5: 写投影器**

Create `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotHealthProjector.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;

/**
 * 把健康结论投影到快照记录行上。
 *
 * 拆成独立类而非写进 SnapshotStoreImpl，是为了让「派生逻辑」可以脱离数据库单测——
 * SnapshotStoreImpl 依赖 Mapper 与事务，而这段逻辑本身是纯的。
 */
public final class InfrastructureConnectionSnapshotHealthProjector {

    private InfrastructureConnectionSnapshotHealthProjector() {
    }

    /**
     * @param row            已 set 完 parseStatus / connectivityStatus / environment / reasonCode 的记录行
     * @param secretState    凭据状态（来自解析结果，不落 record 独立列）
     * @param proofStatus    权限证明状态（来自 InfrastructureConnectionCapabilities，默认 UNPROVEN）
     */
    public static void project(InfrastructureConnectionSnapshotRecord row,
                               String secretState,
                               String proofStatus) {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                row.getParseStatus(),
                row.getConnectivityStatus(),
                secretState,
                proofStatus,
                row.getEnvironment(),
                row.getReasonCode());
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(verdict);

        row.setHealthState(verdict.state().name());
        row.setHealthReasonCode(verdict.reasonCode());
        row.setHealthReasonText(narration.reasonText());
        row.setHealthNextAction(verdict.nextActionCode());
    }
}
```

- [ ] **Step 6: 在快照装配处调用**

在 `InfrastructureConnectionSnapshotStoreImpl.java` 中，`row.setParseStatus(record.getParseStatus());` 所在装配块的**最后一行之后**插入：

```java
            // 健康结论在所有原始状态 set 完之后派生——顺序依赖，不可上移。
            InfrastructureConnectionSnapshotHealthProjector.project(
                    row, record.getSecretState(), record.getPermissionProofStatus());
```

若 `record`（`ResolvedInfrastructureConnection` 或 VO）上没有 `getSecretState()` / `getPermissionProofStatus()`，从其 `InfrastructureConnectionCapabilities` 取：`record.getCapabilities().getPermissionProofStatus()`。以 Step 1 的实际输出为准。

- [ ] **Step 7: 把 4 列写进插入语句**

在 Mapper 的记录批量插入语句中，列清单追加 `health_state, health_reason_code, health_reason_text, health_next_action`，值追加 `#{item.healthState}, #{item.healthReasonCode}, #{item.healthReasonText}, #{item.healthNextAction}`。列顺序与值顺序必须一一对应。

- [ ] **Step 8: 运行测试确认通过**

Run: `mvn -q test -Dtest=ConnectionSnapshotHealthProjectionTest`
Expected: PASS，4 个用例全绿

- [ ] **Step 9: 跑全量回归**

Run: `mvn -q test`
Expected: 全部通过。若既有快照相关测试因新增列失败，检查是否有断言硬编码了列数或 `record_json` 结构。

- [ ] **Step 10: 提交**

```bash
git add src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureConnectionSnapshotRecord.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotHealthProjector.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java \
        src/main/resources/mapper/ \
        src/test/java/io/github/dengmeiluan/infra/core/ConnectionSnapshotHealthProjectionTest.java
git commit -m "feat(infra): 快照轮转时派生并落库健康结论"
```

---

### Task 5: VO 暴露健康字段 + 查询支持 healthStates 筛选

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConnectionVO.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/dto/InfrastructureConnectionQuery.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionQueryNormalizer.java:47` 附近
- Modify: `console/src/api/infrastructure.ts:34-75`（`InfrastructureConnectionVO` 与 `InfrastructureConnectionListQuery` 类型）
- Test: `src/test/java/io/github/dengmeiluan/infra/core/ConnectionHealthQueryNormalizerTest.java`
- Test: `console/tests/connectionHealthContract.test.ts`

**Interfaces:**
- Consumes: Task 4 的 `InfrastructureConnectionSnapshotRecord` 健康字段
- Produces:
  - VO 新增 `healthState` / `healthReasonCode` / `healthReasonText` / `healthNextAction` / `healthNextActionLabel`
  - Query 新增 `List<String> healthStates`
  - 前端类型 `InfrastructureConnectionHealthState = 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN'`

- [ ] **Step 1: 写后端失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionHealthQueryNormalizerTest {

    private final InfrastructureConnectionQueryNormalizer normalizer = new InfrastructureConnectionQueryNormalizer();

    @Test
    void healthStatesAreUppercasedAndDeduplicated() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(List.of("blocked", "BLOCKED", "degraded"));

        InfrastructureConnectionQuery normalized = normalizer.normalize(query);

        assertEquals(2, normalized.getHealthStates().size());
        assertTrue(normalized.getHealthStates().contains("BLOCKED"));
        assertTrue(normalized.getHealthStates().contains("DEGRADED"));
    }

    @Test
    void unknownHealthStateIsRejectedRatherThanSilentlyDropped() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(List.of("NOT_A_STATE"));

        assertThrows(IllegalArgumentException.class, () -> normalizer.normalize(query));
    }

    @Test
    void emptyHealthStatesMeansNoHealthFilter() {
        InfrastructureConnectionQuery normalized = normalizer.normalize(new InfrastructureConnectionQuery());

        assertTrue(normalized.getHealthStates().isEmpty());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=ConnectionHealthQueryNormalizerTest`
Expected: 编译失败，`cannot find symbol: method setHealthStates`

- [ ] **Step 3: Query 加字段**

在 `InfrastructureConnectionQuery.java` 的 `private List<String> credentialStatuses = new ArrayList<>();` 之后插入：

```java
    /**
     * 健康结论筛选（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）。
     * 「只看异常」= healthStates=[DEGRADED,BLOCKED]，下推 V8 部分索引，
     * 不再全量拉回前端过滤。
     */
    private List<String> healthStates = new ArrayList<>();
```

- [ ] **Step 4: Normalizer 加归一与校验**

在 `InfrastructureConnectionQueryNormalizer.java` 的 `normalized.setParseStatuses(normalize(query.getParseStatuses()));` 之后插入：

```java
        normalized.setHealthStates(normalizeHealthStates(query.getHealthStates()));
```

并在类内追加：

```java
    private static final Set<String> HEALTH_STATES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN")));

    /**
     * 健康状态白名单校验。与其他维度不同，这里对未知值**抛错而非静默丢弃**——
     * 未知维度值静默丢弃会导致「筛了但没生效」，用户看到的是全量列表却以为已过滤，
     * 属于最难排查的一类错觉。
     */
    private List<String> normalizeHealthStates(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            if (!HEALTH_STATES.contains(upper)) {
                throw new IllegalArgumentException("不支持的健康状态筛选值：" + value);
            }
            normalized.add(upper);
        }
        return new ArrayList<>(normalized);
    }
```

补齐 import：`java.util.LinkedHashSet`、`java.util.Locale`、`java.util.Set`。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q test -Dtest=ConnectionHealthQueryNormalizerTest`
Expected: PASS，3 个用例全绿

- [ ] **Step 6: VO 加字段并在装配处填充**

在 `InfrastructureConnectionVO.java` 的 `reasonCode` 字段之后加入五个字段与对应 getter/setter（风格随该类既有写法；该类用显式构造赋值，故同时在构造器参数末尾追加）：

```java
    /** 健康结论四态。前端据此决定是否渲染任何状态元素——HEALTHY 时一律不渲染。 */
    private String healthState;
    private String healthReasonCode;
    /** 人话说明，健康时为 null。 */
    private String healthReasonText;
    /** 下一步动作码；NONE 表示无可执行动作。 */
    private String healthNextAction;
    /** 下一步按钮文案（≤6 字），由后端给出，前端不再自行拼。 */
    private String healthNextActionLabel;
```

在 VO 装配处（`InfrastructureConnectionSnapshotCodec.java:366` 附近，`p.parseStatus = record.getParseStatus();` 同一段）追加：

```java
        p.healthState = record.getHealthState();
        p.healthReasonCode = record.getHealthReasonCode();
        p.healthReasonText = record.getHealthReasonText();
        p.healthNextAction = record.getHealthNextAction();
        p.healthNextActionLabel = InfrastructureHealthNarrative.nextActionLabel(record.getHealthNextAction());
```

- [ ] **Step 7: 写前端契约测试**

Create `console/tests/connectionHealthContract.test.ts`：

```ts
import { test } from 'node:test';
import assert from 'node:assert/strict';
import type {
  InfrastructureConnectionHealthState,
  InfrastructureConnectionVO,
} from '../src/api/infrastructure.ts';

test('健康态取值域与后端 V8 约束一致', () => {
  const states: InfrastructureConnectionHealthState[] = ['HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN'];
  assert.equal(states.length, 4);
});

test('健康连接不携带任何叙述字段——健康即沉默', () => {
  const healthy = {
    healthState: 'HEALTHY',
    healthReasonCode: null,
    healthReasonText: null,
    healthNextAction: 'NONE',
    healthNextActionLabel: null,
  } satisfies Pick<InfrastructureConnectionVO,
    'healthState' | 'healthReasonCode' | 'healthReasonText' | 'healthNextAction' | 'healthNextActionLabel'>;

  assert.equal(healthy.healthReasonText, null);
  assert.equal(healthy.healthNextActionLabel, null);
});

test('阻塞连接必须同时携带人话与按钮文案', () => {
  const blocked = {
    healthState: 'BLOCKED',
    healthReasonCode: 'CREDENTIAL_FIELD_MISSING',
    healthReasonText: '凭据里缺 password 字段，连接串拼不出来',
    healthNextAction: 'COMPLETE_CREDENTIAL',
    healthNextActionLabel: '补全凭据',
  } satisfies Pick<InfrastructureConnectionVO,
    'healthState' | 'healthReasonCode' | 'healthReasonText' | 'healthNextAction' | 'healthNextActionLabel'>;

  assert.ok(blocked.healthReasonText && blocked.healthReasonText.length > 0);
  assert.ok(blocked.healthNextActionLabel && blocked.healthNextActionLabel.length <= 6);
});
```

- [ ] **Step 8: 前端类型加字段**

在 `console/src/api/infrastructure.ts` 的 `InfrastructureConnectionConnectivityStatus` 类型定义之后加入：

```ts
export type InfrastructureConnectionHealthState =
  | 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN';
```

在 `InfrastructureConnectionVO` 接口的 `reasonCode: string | null;` 之后加入：

```ts
  /** 健康结论。HEALTHY 时前端不得渲染任何状态元素——健康即沉默。 */
  healthState: InfrastructureConnectionHealthState;
  healthReasonCode: string | null;
  /** 人话说明，健康时为 null。 */
  healthReasonText: string | null;
  /** 下一步动作码；'NONE' 表示无可执行动作。 */
  healthNextAction: string;
  /** 下一步按钮文案（≤6 字）；无动作时为 null。 */
  healthNextActionLabel: string | null;
```

在列表查询入参类型中加入 `healthStates?: InfrastructureConnectionHealthState[];`。

- [ ] **Step 9: 运行前端测试**

Run: `cd console && node --test tests/connectionHealthContract.test.ts`
Expected: PASS，3 个用例全绿

- [ ] **Step 10: 提交**

```bash
git add src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureConnectionVO.java \
        src/main/java/io/github/dengmeiluan/infra/dto/InfrastructureConnectionQuery.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionQueryNormalizer.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCodec.java \
        src/test/java/io/github/dengmeiluan/infra/core/ConnectionHealthQueryNormalizerTest.java \
        console/src/api/infrastructure.ts console/tests/connectionHealthContract.test.ts
git commit -m "feat(infra): VO 暴露健康结论、查询支持 healthStates 下推筛选"
```

---

### Task 6: facet 值域物化表（suggest 的数据底座）

**Files:**
- Create: `src/main/resources/infra-schema-pg/V9__facet_value.sql`
- Create: `src/main/resources/infra-schema/V6__facet_value.sql`
- Create: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureFacetValue.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureFacetValueMapper.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuilder.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuilderTest.java`

**Interfaces:**
- Consumes: `infra_connection_snapshot_record` 的投影列与 Task 3 的 `health_state`
- Produces:
  - 表 `infra_facet_value(dimension, value, label, count, snapshot_version)`
  - `InfrastructureFacetValueRebuilder.rebuild(String snapshotVersion) -> int`（返回写入行数）
  - `InfrastructureFacetValueMapper.searchByLabelPrefix(String keyword, int limit) -> List<InfrastructureFacetValue>`

维度白名单（与 `InfrastructureConnectionQuery` 的筛选维度一一对应，多一个不设、少一个不漏）：`environment` / `providerType` / `productType` / `category` / `architectureType` / `accessMode` / `parseStatus` / `connectivityStatus` / `credentialStatus` / `healthState` / `namespace` / `group`。

`label` 是**中文显示名**（如 `environment=prod` → `生产`），由后端在重算时用与 `InfrastructureHealthNarrative` 同源的标签表填充——这是「敲值不敲 key」能命中中文输入的前提。

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureFacetValueRebuilderTest {

    @Test
    void everyQueryDimensionHasAFacetDimension() {
        // 维度白名单必须覆盖 InfrastructureConnectionQuery 上所有可筛维度，
        // 否则命令面板会出现「这个条件筛得了但搜不到」的不对称。
        assertEquals(
                List.of("environment", "providerType", "productType", "category",
                        "architectureType", "accessMode", "parseStatus", "connectivityStatus",
                        "credentialStatus", "healthState", "namespace", "group"),
                InfrastructureFacetValueRebuilder.DIMENSIONS);
    }

    @Test
    void environmentValuesCarryChineseLabels() {
        assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prod"));
        assertEquals("生产", InfrastructureFacetValueRebuilder.labelOf("environment", "prd"));
        assertEquals("开发", InfrastructureFacetValueRebuilder.labelOf("environment", "dev"));
    }

    @Test
    void healthStateValuesCarryChineseLabels() {
        assertEquals("正常", InfrastructureFacetValueRebuilder.labelOf("healthState", "HEALTHY"));
        assertEquals("有损", InfrastructureFacetValueRebuilder.labelOf("healthState", "DEGRADED"));
        assertEquals("不可用", InfrastructureFacetValueRebuilder.labelOf("healthState", "BLOCKED"));
        assertEquals("未验证", InfrastructureFacetValueRebuilder.labelOf("healthState", "UNKNOWN"));
    }

    @Test
    void unlabelledValueFallsBackToRawValueRatherThanNull() {
        // 命名空间、Group 这类自由值没有标签表，label 必须回落原值，
        // 否则 suggest 会出现空白候选项。
        assertEquals("prod-ns-01", InfrastructureFacetValueRebuilder.labelOf("namespace", "prod-ns-01"));
    }

    @Test
    void facetValueCarriesShareForRelativeBarRendering() {
        InfrastructureFacetValue value = new InfrastructureFacetValue();
        value.setCount(42L);
        assertTrue(value.share(248L) > 0.16 && value.share(248L) < 0.18);
        assertEquals(0.0, value.share(0L));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureFacetValueRebuilderTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureFacetValueRebuilder`

- [ ] **Step 3: 写 PG 迁移**

```sql
-- ============================================================================
-- V9__facet_value.sql （PostgreSQL / PolarDB pg_search 方言）
-- facet 值域物化表：dimension × value → 中文 label + 计数。
-- 动机：命令面板「敲值不敲 key」需要用中文（如「生产」）反查出维度与值
-- （environment=prod），若每次 COUNT(DISTINCT) 扫全表则达不到 80ms 预算。
-- label 为中文显示名，是中文输入能命中的前提；无标签表的自由值（namespace/
-- group）回落原值。
-- 生命周期：随快照轮转整表重算（DELETE + 批量 INSERT，单快照量级百行内）。
-- 幂等：CREATE TABLE IF NOT EXISTS；唯一键保证同快照内不重复。
-- 对应 MySQL 侧 infra-schema/V6__facet_value.sql。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_facet_value (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    snapshot_version VARCHAR(80) NOT NULL,
    dimension VARCHAR(32) NOT NULL,
    value VARCHAR(256) NOT NULL,
    label VARCHAR(256) NOT NULL,
    count BIGINT NOT NULL DEFAULT 0,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_facet_value UNIQUE (snapshot_version, dimension, value)
);
COMMENT ON TABLE infra_facet_value IS 'facet 值域物化（命令面板敲值不敲 key 的底座；随快照轮转整表重算）';
COMMENT ON COLUMN infra_facet_value.label IS '中文显示名；无标签表的自由值回落原值';
COMMENT ON COLUMN infra_facet_value.count IS '该快照下命中该值的连接数，供候选项计数与占比横条';

-- suggest 的主查询路径：按 label 前缀/包含匹配。label 与 value 双列索引，
-- 因为用户既可能敲中文（生产）也可能敲原值（prod）。
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_label
    ON infra_facet_value (snapshot_version, label varchar_pattern_ops);
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_value
    ON infra_facet_value (snapshot_version, value varchar_pattern_ops);
```

- [ ] **Step 4: 写 MySQL 迁移**

```sql
-- ============================================================================
-- V6__facet_value.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V9__facet_value.sql 语义同批，语义见 PG 文件头。
-- 幂等：CREATE TABLE IF NOT EXISTS（本文件只建新表，无需列判存）。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_facet_value (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_version VARCHAR(80) NOT NULL,
    dimension VARCHAR(32) NOT NULL COMMENT '筛选维度，与 InfrastructureConnectionQuery 一一对应',
    value VARCHAR(256) NOT NULL COMMENT '维度原值',
    label VARCHAR(256) NOT NULL COMMENT '中文显示名；自由值回落原值',
    count BIGINT NOT NULL DEFAULT 0 COMMENT '该快照下命中该值的连接数',
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_facet_value (snapshot_version, dimension, value),
    KEY idx_infra_facet_value_label (snapshot_version, label),
    KEY idx_infra_facet_value_value (snapshot_version, value)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = 'facet 值域物化（命令面板敲值不敲 key 的底座）';
```

- [ ] **Step 5: 写实体**

```java
package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/** facet 值域物化行：一个维度下的一个候选值及其计数。 */
@Data
public class InfrastructureFacetValue {
    private Long id;
    private String snapshotVersion;
    /** 筛选维度，取值见 InfrastructureFacetValueRebuilder.DIMENSIONS。 */
    private String dimension;
    /** 维度原值，如 prod。 */
    private String value;
    /** 中文显示名，如「生产」；自由值回落原值。 */
    private String label;
    private Long count;
    private LocalDateTime updateTime;

    /**
     * 相对占比，供命令面板候选项右侧的横条渲染——
     * 不读数字也能看出哪个桶大。total 为 0 时返回 0，不抛除零异常。
     */
    public double share(long total) {
        if (total <= 0 || count == null) {
            return 0.0;
        }
        return (double) count / (double) total;
    }
}
```

- [ ] **Step 6: 写重算器**

```java
package io.github.dengmeiluan.infra.core;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * facet 值域重算：随快照轮转整表重建。
 *
 * DIMENSIONS 必须与 InfrastructureConnectionQuery 的可筛维度一一对应——
 * 少一个维度就会出现「这个条件筛得了但命令面板搜不到」的不对称，
 * 而用户无从得知哪些能搜哪些不能。此约束由测试锁死。
 */
public final class InfrastructureFacetValueRebuilder {

    public static final List<String> DIMENSIONS = List.of(
            "environment", "providerType", "productType", "category",
            "architectureType", "accessMode", "parseStatus", "connectivityStatus",
            "credentialStatus", "healthState", "namespace", "group");

    private static final Map<String, String> ENVIRONMENT_LABELS = Map.of(
            "dev", "开发", "qa", "QA", "uat", "UAT",
            "prd", "生产", "prod", "生产", "production", "生产");

    private static final Map<String, String> HEALTH_STATE_LABELS = Map.of(
            "HEALTHY", "正常", "DEGRADED", "有损", "BLOCKED", "不可用", "UNKNOWN", "未验证");

    private static final Map<String, String> CONNECTIVITY_LABELS = Map.of(
            "NOT_VERIFIED", "尚未验证", "VERIFYING", "验证中", "REACHABLE", "可达",
            "AUTH_FAILED", "认证失败", "PERMISSION_LIMITED", "权限受限",
            "UNREACHABLE", "不可达", "POLICY_BLOCKED", "策略阻断", "UNSUPPORTED", "暂不支持验证");

    private static final Map<String, String> ACCESS_MODE_LABELS = Map.of(
            "READ_WRITE", "读写", "READ_ONLY", "只读", "QUERY_ONLY", "仅查询",
            "METADATA_ONLY", "仅元数据", "RESTRICTED", "受限");

    private static final Map<String, String> ARCHITECTURE_LABELS = Map.of(
            "DATABASE", "数据库", "CACHE", "缓存", "SEARCH", "搜索", "MESSAGING", "消息队列",
            "VECTOR_DATABASE", "向量数据库", "OBJECT_STORAGE", "对象存储",
            "DATA_PIPELINE", "数据管道", "INTEGRATION", "外部集成");

    private static final Map<String, String> PROVIDER_LABELS = Map.of(
            "ALIYUN_MSE", "阿里云 MSE", "TENCENT_MSE", "腾讯云 MSE",
            "ALIYUN", "阿里云", "TENCENT_CLOUD", "腾讯云", "SELF_HOSTED", "自建");

    private InfrastructureFacetValueRebuilder() {
    }

    /**
     * 维度值的中文显示名。无标签表的自由值（namespace/group/productType 等）
     * 回落原值——返回 null 会让 suggest 出现空白候选项。
     */
    public static String labelOf(String dimension, String value) {
        if (value == null || value.trim().isEmpty()) {
            return value;
        }
        Map<String, String> table = switch (dimension) {
            case "environment" -> ENVIRONMENT_LABELS;
            case "healthState" -> HEALTH_STATE_LABELS;
            case "connectivityStatus" -> CONNECTIVITY_LABELS;
            case "accessMode" -> ACCESS_MODE_LABELS;
            case "architectureType" -> ARCHITECTURE_LABELS;
            case "providerType" -> PROVIDER_LABELS;
            default -> Map.of();
        };
        String key = "environment".equals(dimension) ? value.trim().toLowerCase(Locale.ROOT) : value.trim();
        return table.getOrDefault(key, value);
    }
}
```

> 注：`rebuild(String snapshotVersion)` 的落库实现依赖 Mapper，放在 Step 7；本类先提供纯逻辑部分以满足测试。

- [ ] **Step 7: 写 Mapper 与重算落库**

Create `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureFacetValueMapper.java`：

```java
package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface InfrastructureFacetValueMapper {

    @Delete("DELETE FROM infra_facet_value WHERE snapshot_version = #{snapshotVersion}")
    int deleteBySnapshotVersion(@Param("snapshotVersion") String snapshotVersion);

    int batchInsert(@Param("rows") List<InfrastructureFacetValue> rows);

    /**
     * suggest 主查询：中文 label 与原 value 双路匹配——
     * 用户既可能敲「生产」也可能敲「prod」，两条都要命中。
     * 按 count 降序，让大桶先出现（人更可能在找大桶）。
     */
    @Select("""
            SELECT id, snapshot_version, dimension, value, label, count, update_time
              FROM infra_facet_value
             WHERE snapshot_version = #{snapshotVersion}
               AND (label LIKE CONCAT(#{keyword}, '%') OR value LIKE CONCAT(#{keyword}, '%'))
             ORDER BY count DESC
             LIMIT #{limit}
            """)
    List<InfrastructureFacetValue> searchByLabelPrefix(@Param("snapshotVersion") String snapshotVersion,
                                                       @Param("keyword") String keyword,
                                                       @Param("limit") int limit);
}
```

`batchInsert` 写进 `src/main/resources/mapper/InfrastructureFacetValueMapper.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN"
        "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper">
    <insert id="batchInsert">
        INSERT INTO infra_facet_value (snapshot_version, dimension, value, label, count)
        VALUES
        <foreach collection="rows" item="item" separator=",">
            (#{item.snapshotVersion}, #{item.dimension}, #{item.value}, #{item.label}, #{item.count})
        </foreach>
    </insert>
</mapper>
```

- [ ] **Step 8: 写重算落库实现并接到快照轮转**

Create `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuildService.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * facet 值域重算：整表重建而非增量维护。
 *
 * 选整表重建的理由：单快照的 facet 行数在百行量级（12 维度 × 各自基数），
 * 重建成本远低于维护增量正确性的复杂度；且快照轮转本身是低频重动作。
 */
@Service
public class InfrastructureFacetValueRebuildService {

    private final InfrastructureFacetValueMapper mapper;

    public InfrastructureFacetValueRebuildService(InfrastructureFacetValueMapper mapper) {
        this.mapper = mapper;
    }

    private static final Map<String, Function<InfrastructureConnectionSnapshotRecord, String>> EXTRACTORS =
            new LinkedHashMap<>(Map.ofEntries(
                    Map.entry("environment", InfrastructureConnectionSnapshotRecord::getEnvironment),
                    Map.entry("providerType", InfrastructureConnectionSnapshotRecord::getProviderType),
                    Map.entry("productType", InfrastructureConnectionSnapshotRecord::getProductType),
                    Map.entry("category", InfrastructureConnectionSnapshotRecord::getCategory),
                    Map.entry("parseStatus", InfrastructureConnectionSnapshotRecord::getParseStatus),
                    Map.entry("connectivityStatus", InfrastructureConnectionSnapshotRecord::getConnectivityStatus),
                    Map.entry("healthState", InfrastructureConnectionSnapshotRecord::getHealthState),
                    Map.entry("namespace", InfrastructureConnectionSnapshotRecord::getNamespaceName),
                    Map.entry("group", InfrastructureConnectionSnapshotRecord::getConfigGroup)));

    /**
     * 重算指定快照的 facet 值域，返回写入行数。
     *
     * 注：architectureType / accessMode / credentialStatus 三个维度不在
     * snapshot_record 的投影列上，需从 record_json 解出——由 Step 9 补齐；
     * 本方法先覆盖 9 个投影列维度，DIMENSIONS 常量仍保持 12 个不变，
     * 缺失维度在重算时跳过而非报错（值域为空 = suggest 搜不到，不影响筛选可用性）。
     */
    @Transactional
    public int rebuild(String snapshotVersion, List<InfrastructureConnectionSnapshotRecord> records) {
        mapper.deleteBySnapshotVersion(snapshotVersion);

        Map<String, Map<String, Long>> counts = new LinkedHashMap<>();
        for (Map.Entry<String, Function<InfrastructureConnectionSnapshotRecord, String>> entry : EXTRACTORS.entrySet()) {
            Map<String, Long> bucket = new LinkedHashMap<>();
            for (InfrastructureConnectionSnapshotRecord record : records) {
                String value = entry.getValue().apply(record);
                if (value == null || value.trim().isEmpty()) {
                    continue;
                }
                bucket.merge(value, 1L, Long::sum);
            }
            if (!bucket.isEmpty()) {
                counts.put(entry.getKey(), bucket);
            }
        }

        List<InfrastructureFacetValue> rows = new ArrayList<>();
        counts.forEach((dimension, bucket) -> bucket.forEach((value, count) -> {
            InfrastructureFacetValue row = new InfrastructureFacetValue();
            row.setSnapshotVersion(snapshotVersion);
            row.setDimension(dimension);
            row.setValue(value);
            row.setLabel(InfrastructureFacetValueRebuilder.labelOf(dimension, value));
            row.setCount(count);
            rows.add(row);
        }));

        if (rows.isEmpty()) {
            return 0;
        }
        return mapper.batchInsert(rows);
    }
}
```

在 `InfrastructureConnectionSnapshotStoreImpl` 中，记录批量插入完成、快照置为 `PUBLISHED` 的**同一事务内**追加：

```java
        facetValueRebuildService.rebuild(snapshotVersion, rows);
```

并在该类构造器注入 `InfrastructureFacetValueRebuildService facetValueRebuildService`。放同一事务的理由：快照发布与其 facet 值域必须同时可见，否则命令面板会在窗口期内搜到旧快照的候选值。

- [ ] **Step 9: 补齐三个非投影列维度**

`architectureType` / `accessMode` / `credentialStatus` 不在 `snapshot_record` 的独立列上，存于 `record_json`。在 `rebuild` 中对每条记录解一次 `record_json`（用模块既有的 `InfrastructureConnectionSnapshotCodec` 反序列化，勿新引 JSON 路径），取出三个字段后并入 `counts`。

验证：

Run: `mvn -q test -Dtest=InfrastructureFacetValueRebuilderTest`
Expected: `everyQueryDimensionHasAFacetDimension` 仍绿（DIMENSIONS 常量未变）

- [ ] **Step 10: 运行测试确认通过**

Run: `mvn -q test -Dtest=InfrastructureFacetValueRebuilderTest`
Expected: PASS，5 个用例全绿

- [ ] **Step 11: 提交**

```bash
git add src/main/resources/infra-schema-pg/V9__facet_value.sql \
        src/main/resources/infra-schema/V6__facet_value.sql \
        src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureFacetValue.java \
        src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureFacetValueMapper.java \
        src/main/resources/mapper/InfrastructureFacetValueMapper.xml \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuilder.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuildService.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStoreImpl.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureFacetValueRebuilderTest.java
git commit -m "feat(infra): facet 值域物化表与中文标签——敲值不敲 key 的数据底座"
```

---

### Task 7: suggest 端点

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureSuggestVO.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestService.java`
- Modify: `src/main/java/io/github/dengmeiluan/infra/web/InfrastructureResourceLocatorController.java`（新增 `/suggest-facets` 端点；该控制器已有 `/suggest`，故新端点名须区分）
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestServiceTest.java`

**Interfaces:**
- Consumes: `InfrastructureFacetValueMapper.searchByLabelPrefix(...)`（Task 6）
- Produces: `GET /api/infra/resource-locator/suggest-facets?q=生产&limit=8` → `Result<List<InfrastructureSuggestVO>>`，字段 `dimension` / `dimensionLabel` / `value` / `label` / `count` / `share`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureSuggestServiceTest {

    private InfrastructureFacetValue facet(String dimension, String value, String label, long count) {
        InfrastructureFacetValue row = new InfrastructureFacetValue();
        row.setDimension(dimension);
        row.setValue(value);
        row.setLabel(label);
        row.setCount(count);
        return row;
    }

    @Test
    void suggestionsCarryChineseDimensionLabels() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                List.of(facet("environment", "prod", "生产", 42L)), 248L);

        assertEquals("环境", suggestions.get(0).getDimensionLabel());
        assertEquals("生产", suggestions.get(0).getLabel());
        assertEquals(42L, suggestions.get(0).getCount());
    }

    @Test
    void shareIsComputedAgainstTotalForBarRendering() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                List.of(facet("environment", "prod", "生产", 42L)), 248L);

        assertTrue(suggestions.get(0).getShare() > 0.16 && suggestions.get(0).getShare() < 0.18);
    }

    @Test
    void zeroTotalDoesNotThrow() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                List.of(facet("environment", "prod", "生产", 0L)), 0L);

        assertEquals(0.0, suggestions.get(0).getShare());
    }

    @Test
    void blankKeywordYieldsEmptyRatherThanFullScan() {
        // 空输入时命令面板走的是「最近使用 + 常用命令」空态，不该触发 suggest 全表返回。
        assertTrue(InfrastructureSuggestService.normalizeKeyword("   ").isEmpty());
        assertEquals("生产", InfrastructureSuggestService.normalizeKeyword("  生产 "));
    }

    @Test
    void limitIsClampedToProtectThe80msBudget() {
        assertEquals(8, InfrastructureSuggestService.clampLimit(0));
        assertEquals(8, InfrastructureSuggestService.clampLimit(-1));
        assertEquals(20, InfrastructureSuggestService.clampLimit(999));
        assertEquals(5, InfrastructureSuggestService.clampLimit(5));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureSuggestServiceTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureSuggestService`

- [ ] **Step 3: 写 VO**

```java
package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/**
 * 命令面板的「收窄范围」候选项。
 * 前端渲染为「环境 = 生产　▂▂▂　42」，其中 share 驱动横条宽度。
 */
@Data
public class InfrastructureSuggestVO {
    /** 维度原值，如 environment。 */
    private String dimension;
    /** 维度中文名，如「环境」——用户不需要知道它叫 environment。 */
    private String dimensionLabel;
    /** 维度值原值，如 prod。 */
    private String value;
    /** 维度值中文名，如「生产」。 */
    private String label;
    /** 该值命中的连接数。 */
    private long count;
    /** 相对全量的占比，供横条渲染；总量为 0 时为 0。 */
    private double share;
}
```

- [ ] **Step 4: 写服务**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * facet 值域 suggest。
 *
 * 设计前提：用户敲的是「生产」而不是「env:prod」——维度名对使用者不可见，
 * 只是熟练者的加速器。因此 dimensionLabel 必须是中文，且匹配走 label 优先。
 */
public final class InfrastructureSuggestService {

    private static final int DEFAULT_LIMIT = 8;
    private static final int MAX_LIMIT = 20;

    private static final Map<String, String> DIMENSION_LABELS = Map.ofEntries(
            Map.entry("environment", "环境"),
            Map.entry("providerType", "提供商"),
            Map.entry("productType", "产品"),
            Map.entry("category", "分类"),
            Map.entry("architectureType", "架构"),
            Map.entry("accessMode", "访问模式"),
            Map.entry("parseStatus", "解析状态"),
            Map.entry("connectivityStatus", "连通状态"),
            Map.entry("credentialStatus", "凭据状态"),
            Map.entry("healthState", "健康"),
            Map.entry("namespace", "命名空间"),
            Map.entry("group", "Group"));

    private InfrastructureSuggestService() {
    }

    public static List<InfrastructureSuggestVO> toSuggestions(List<InfrastructureFacetValue> facets, long total) {
        List<InfrastructureSuggestVO> suggestions = new ArrayList<>(facets.size());
        for (InfrastructureFacetValue facet : facets) {
            InfrastructureSuggestVO vo = new InfrastructureSuggestVO();
            vo.setDimension(facet.getDimension());
            vo.setDimensionLabel(DIMENSION_LABELS.getOrDefault(facet.getDimension(), facet.getDimension()));
            vo.setValue(facet.getValue());
            vo.setLabel(facet.getLabel());
            vo.setCount(facet.getCount() == null ? 0L : facet.getCount());
            vo.setShare(facet.share(total));
            suggestions.add(vo);
        }
        return suggestions;
    }

    /** 空白输入返回空串——空态由命令面板的「最近使用 + 常用命令」承担，不触发查询。 */
    public static String normalizeKeyword(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 收敛 limit 保护 80ms 预算：非正数回落默认 8，超过 20 收敛到 20。 */
    public static int clampLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q test -Dtest=InfrastructureSuggestServiceTest`
Expected: PASS，5 个用例全绿

- [ ] **Step 6: 加端点**

在 `InfrastructureResourceLocatorController.java` 的 `/suggest`（第 101 行）之后加入：

```java
    /**
     * facet 值域 suggest：用中文值反查维度与原值，支撑命令面板「敲值不敲 key」。
     * 与既有 /suggest（资源名补全）不同——那个搜对象，这个搜筛选条件。
     */
    @GetMapping("/suggest-facets")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<List<InfrastructureSuggestVO>>> suggestFacets(
            @RequestParam("q") String keyword,
            @RequestParam(value = "limit", required = false, defaultValue = "8") int limit) {
        return noStore(Result.ok(suggestService.suggestFacets(keyword, limit)));
    }
```

在控制器中注入 `InfrastructureSuggestFacade suggestService`（下一步定义）。补齐 import：`io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO`、`java.util.List`、`org.springframework.web.bind.annotation.RequestParam`。

- [ ] **Step 7: 写编排门面**

Create `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestFacade.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;

import java.util.List;

/** facet suggest 的编排入口：取当前快照版本 → 查物化表 → 转 VO。 */
public interface InfrastructureSuggestFacade {

    /**
     * @param keyword 用户原始输入（可能是中文标签「生产」或原值「prod」）
     * @param limit   候选数上限，实现内经 InfrastructureSuggestService.clampLimit 收敛
     * @return 空白输入返回空列表——空态由命令面板的最近使用与常用命令承担
     */
    List<InfrastructureSuggestVO> suggestFacets(String keyword, int limit);
}
```

Create `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestFacadeImpl.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class InfrastructureSuggestFacadeImpl implements InfrastructureSuggestFacade {

    private final InfrastructureFacetValueMapper facetValueMapper;
    private final InfrastructureConnectionSnapshotStore snapshotStore;

    public InfrastructureSuggestFacadeImpl(InfrastructureFacetValueMapper facetValueMapper,
                                           InfrastructureConnectionSnapshotStore snapshotStore) {
        this.facetValueMapper = facetValueMapper;
        this.snapshotStore = snapshotStore;
    }

    @Override
    public List<InfrastructureSuggestVO> suggestFacets(String keyword, int limit) {
        String normalized = InfrastructureSuggestService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return List.of();
        }
        String snapshotVersion = snapshotStore.publishedSnapshotVersion();
        if (snapshotVersion == null) {
            return List.of();
        }
        List<InfrastructureFacetValue> facets = facetValueMapper.searchByLabelPrefix(
                snapshotVersion, normalized, InfrastructureSuggestService.clampLimit(limit));
        long total = snapshotStore.publishedRecordCount();
        return InfrastructureSuggestService.toSuggestions(facets, total);
    }
}
```

> `publishedSnapshotVersion()` / `publishedRecordCount()` 若在 `InfrastructureConnectionSnapshotStore` 上不存在，先执行
> `grep -n "public " src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotStore.java`
> 查看既有取当前快照的方法名并改用之；两者语义为「当前 PUBLISHED 快照的 version」与「其 record_count」，`infra_connection_snapshot` 表上均已有对应列，不需新增查询。

- [ ] **Step 8: 跑全量回归并提交**

Run: `mvn -q test`
Expected: 全部通过

```bash
git add src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureSuggestVO.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestService.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestFacade.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestFacadeImpl.java \
        src/main/java/io/github/dengmeiluan/infra/web/InfrastructureResourceLocatorController.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureSuggestServiceTest.java
git commit -m "feat(infra): facet 值域 suggest 端点——中文值反查维度，命令面板不逼人记语法"
```

---

### Task 8: 统一搜索文档扩展为三类对象

**Files:**
- Create: `src/main/resources/infra-schema-pg/V10__unified_search_doc.sql`
- Create: `src/main/resources/infra-schema/V7__unified_search_doc.sql`
- Modify: `src/main/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainer.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchService.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureUnifiedSearchVO.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchServiceTest.java`

**Interfaces:**
- Consumes: 既有 `InfraSearchDocMaintainer`、`InfrastructureConnectionSearchDoc`
- Produces:
  - 表 `infra_unified_search_doc(object_type, object_key, title, subtitle, search_text, environment, product_type, health_state)`
  - `InfrastructureUnifiedSearchService.groupByObjectType(List<InfrastructureUnifiedSearchVO>) -> LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>>`，分组顺序固定为 `CONNECTION` → `RESOURCE` → `PLATFORM_LINK`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureUnifiedSearchServiceTest {

    private InfrastructureUnifiedSearchVO doc(String type, String title) {
        InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
        vo.setObjectType(type);
        vo.setTitle(title);
        return vo;
    }

    @Test
    void groupsFollowFixedPriorityOrder() {
        LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                InfrastructureUnifiedSearchService.groupByObjectType(List.of(
                        doc("PLATFORM_LINK", "行情看板"),
                        doc("RESOURCE", "行情_tick_2026"),
                        doc("CONNECTION", "行情主库")));

        assertEquals(List.of("CONNECTION", "RESOURCE", "PLATFORM_LINK"), List.copyOf(grouped.keySet()));
    }

    @Test
    void emptyGroupsAreOmittedRatherThanRenderedEmpty() {
        LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped =
                InfrastructureUnifiedSearchService.groupByObjectType(List.of(doc("CONNECTION", "行情主库")));

        assertEquals(1, grouped.size());
        assertTrue(grouped.containsKey("CONNECTION"));
    }

    @Test
    void objectTypeLabelsAreChinese() {
        assertEquals("连接", InfrastructureUnifiedSearchService.objectTypeLabel("CONNECTION"));
        assertEquals("资源", InfrastructureUnifiedSearchService.objectTypeLabel("RESOURCE"));
        assertEquals("平台链接", InfrastructureUnifiedSearchService.objectTypeLabel("PLATFORM_LINK"));
    }

    @Test
    void unknownObjectTypeIsDroppedRatherThanCrashing() {
        Map<String, List<InfrastructureUnifiedSearchVO>> grouped =
                InfrastructureUnifiedSearchService.groupByObjectType(List.of(doc("SOMETHING_ELSE", "?")));

        assertTrue(grouped.isEmpty());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureUnifiedSearchServiceTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureUnifiedSearchService`

- [ ] **Step 3: 写 VO 与服务**

`InfrastructureUnifiedSearchVO.java`：

```java
package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/** 命令面板跨对象搜索的统一结果行。 */
@Data
public class InfrastructureUnifiedSearchVO {
    /** CONNECTION / RESOURCE / PLATFORM_LINK。 */
    private String objectType;
    /** 该对象在其自身域内的主键（connectionId / resourceKey / linkId）。 */
    private String objectKey;
    /** 主标识，如「行情主库」。 */
    private String title;
    /** 次要说明，如「MySQL 8.0 · 10.20.3.11:3306/quote」。 */
    private String subtitle;
    private String environment;
    private String productType;
    /** 仅连接有值；供命令面板「待处理」分组直接筛出异常。 */
    private String healthState;
}
```

`InfrastructureUnifiedSearchService.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 命令面板跨对象搜索的分组编排。
 *
 * 分组顺序是固定的产品决策而非数据顺序：连接排在最前，因为控制台的高频动作
 * 是取用连接；空分组直接省略，不渲染「资源 · 0」这类零信息量的标题。
 */
public final class InfrastructureUnifiedSearchService {

    private static final List<String> GROUP_ORDER = List.of("CONNECTION", "RESOURCE", "PLATFORM_LINK");

    private static final Map<String, String> OBJECT_TYPE_LABELS = Map.of(
            "CONNECTION", "连接",
            "RESOURCE", "资源",
            "PLATFORM_LINK", "平台链接");

    private InfrastructureUnifiedSearchService() {
    }

    public static LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> groupByObjectType(
            List<InfrastructureUnifiedSearchVO> docs) {
        LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped = new LinkedHashMap<>();
        for (String type : GROUP_ORDER) {
            List<InfrastructureUnifiedSearchVO> bucket = new ArrayList<>();
            for (InfrastructureUnifiedSearchVO doc : docs) {
                if (type.equals(doc.getObjectType())) {
                    bucket.add(doc);
                }
            }
            if (!bucket.isEmpty()) {
                grouped.put(type, bucket);
            }
        }
        return grouped;
    }

    public static String objectTypeLabel(String objectType) {
        return OBJECT_TYPE_LABELS.get(objectType);
    }
}
```

- [ ] **Step 4: 写迁移（PG）**

```sql
-- ============================================================================
-- V10__unified_search_doc.sql （PostgreSQL / PolarDB pg_search 方言）
-- 统一搜索文档：连接 / 资源 / 平台链接三类对象共用一张检索表，
-- 支撑命令面板一次查询返回多分组结果——替代前端并发三接口再自行合并排序
-- （合并排序在前端做，跨类型相关性无法比较，且三次往返吃满 150ms 预算）。
-- object_key 是对象在其自身域内的主键，前端据 object_type 决定跳转目标。
-- health_state 仅连接有值，用于命令面板「待处理」分组直接筛异常。
-- 生命周期：由 InfraSearchDocMaintainer 随各自的快照/扫描轮转维护。
-- 幂等：CREATE TABLE IF NOT EXISTS；唯一键 (object_type, object_key)。
-- 对应 MySQL 侧 infra-schema/V7__unified_search_doc.sql。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_unified_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    object_type VARCHAR(24) NOT NULL,
    object_key VARCHAR(256) NOT NULL,
    title VARCHAR(512) NOT NULL,
    subtitle VARCHAR(512) NULL,
    search_text TEXT NOT NULL,
    environment VARCHAR(32) NULL,
    product_type VARCHAR(64) NULL,
    health_state VARCHAR(16) NULL,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_unified_search_doc UNIQUE (object_type, object_key),
    CONSTRAINT chk_infra_unified_search_doc_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK'))
);
COMMENT ON TABLE infra_unified_search_doc IS '统一搜索文档（命令面板跨对象混排；三类对象共表）';

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_text
    ON infra_unified_search_doc USING gin (to_tsvector('simple', search_text));
CREATE INDEX IF NOT EXISTS idx_infra_unified_search_health
    ON infra_unified_search_doc (health_state)
    WHERE health_state IS NOT NULL AND health_state <> 'HEALTHY';
```

- [ ] **Step 5: 写迁移（MySQL）**

```sql
-- ============================================================================
-- V7__unified_search_doc.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V10__unified_search_doc.sql 语义同批，语义见 PG 文件头。
-- 全文检索用 MySQL FULLTEXT（ngram 分词器，适配中文）替代 PG 的 GIN + tsvector。
-- 幂等：CREATE TABLE IF NOT EXISTS。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_unified_search_doc (
    id BIGINT NOT NULL AUTO_INCREMENT,
    object_type VARCHAR(24) NOT NULL COMMENT 'CONNECTION/RESOURCE/PLATFORM_LINK',
    object_key VARCHAR(256) NOT NULL COMMENT '对象在其自身域内的主键',
    title VARCHAR(512) NOT NULL,
    subtitle VARCHAR(512) NULL,
    search_text TEXT NOT NULL,
    environment VARCHAR(32) NULL,
    product_type VARCHAR(64) NULL,
    health_state VARCHAR(16) NULL COMMENT '仅连接有值，供「待处理」分组筛异常',
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_unified_search_doc (object_type, object_key),
    KEY idx_infra_unified_search_health (health_state),
    FULLTEXT KEY ft_infra_unified_search_text (search_text) WITH PARSER ngram
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '统一搜索文档（命令面板跨对象混排）';
```

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn -q test -Dtest=InfrastructureUnifiedSearchServiceTest`
Expected: PASS，4 个用例全绿

- [ ] **Step 7: 提交**

```bash
git add src/main/resources/infra-schema-pg/V10__unified_search_doc.sql \
        src/main/resources/infra-schema/V7__unified_search_doc.sql \
        src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureUnifiedSearchVO.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchService.java \
        src/main/java/io/github/dengmeiluan/infra/catalog/InfraSearchDocMaintainer.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchServiceTest.java
git commit -m "feat(infra): 统一搜索文档——三类对象共表，命令面板一次查询多分组"
```

---

### Task 9: 最近使用表

**Files:**
- Create: `src/main/resources/infra-schema-pg/V11__user_recent.sql`
- Create: `src/main/resources/infra-schema/V8__user_recent.sql`
- Create: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureUserRecent.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureUserRecentMapper.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUserRecentService.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureUserRecentServiceTest.java`

**Interfaces:**
- Consumes: `InfrastructureSecurityContext`（既有，取当前用户）
- Produces:
  - `InfrastructureUserRecentService.RECENT_LIMIT`（常量 `8`）
  - `InfrastructureUserRecentService.rank(List<InfrastructureUserRecent>) -> List<InfrastructureUserRecent>`

排序策略（测试锁死）：先按 `lastUsedAt` 降序；同一秒内按 `useCount` 降序。**不做加权衰减**——YAGNI，8 条以内时间序足够。

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfrastructureUserRecentServiceTest {

    private InfrastructureUserRecent recent(String key, LocalDateTime usedAt, long count) {
        InfrastructureUserRecent row = new InfrastructureUserRecent();
        row.setObjectKey(key);
        row.setLastUsedAt(usedAt);
        row.setUseCount(count);
        return row;
    }

    @Test
    void mostRecentFirst() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(List.of(
                recent("old", base.minusHours(2), 99L),
                recent("new", base, 1L)));

        assertEquals("new", ranked.get(0).getObjectKey());
    }

    @Test
    void sameInstantFallsBackToUseCount() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(List.of(
                recent("rare", base, 1L),
                recent("frequent", base, 20L)));

        assertEquals("frequent", ranked.get(0).getObjectKey());
    }

    @Test
    void recentLimitIsEightBecauseThePaletteEmptyStateShowsThreeSections() {
        assertEquals(8, InfrastructureUserRecentService.RECENT_LIMIT);
    }

    @Test
    void rankingNeverMutatesTheInputList() {
        LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
        List<InfrastructureUserRecent> input = List.of(
                recent("a", base.minusMinutes(1), 1L),
                recent("b", base, 1L));

        InfrastructureUserRecentService.rank(input);

        assertEquals("a", input.get(0).getObjectKey());
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureUserRecentServiceTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureUserRecentService`

- [ ] **Step 3: 写实体与服务**

`InfrastructureUserRecent.java`：

```java
package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/** 用户最近使用记录，供命令面板空态的「最近使用」分组。 */
@Data
public class InfrastructureUserRecent {
    private Long id;
    private String userId;
    /** CONNECTION / RESOURCE / PLATFORM_LINK，与 infra_unified_search_doc 同域。 */
    private String objectType;
    private String objectKey;
    private LocalDateTime lastUsedAt;
    private Long useCount;
}
```

`InfrastructureUserRecentService.java`：

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 最近使用排序。
 *
 * 刻意不做时间衰减加权：命令面板空态只展示 8 条，纯时间序已足够，
 * 加权会让「我刚才明明用过的那条」不在第一位，反而制造困惑。
 */
public final class InfrastructureUserRecentService {

    /** 命令面板空态三分区（待处理 / 最近使用 / 常用命令）下，最近使用给 8 条不至于挤掉其余两区。 */
    public static final int RECENT_LIMIT = 8;

    private static final Comparator<InfrastructureUserRecent> RANKING =
            Comparator.comparing(InfrastructureUserRecent::getLastUsedAt, Comparator.reverseOrder())
                    .thenComparing(InfrastructureUserRecent::getUseCount, Comparator.reverseOrder());

    private InfrastructureUserRecentService() {
    }

    /** 返回新列表，不改入参——入参可能是 List.of 不可变集合。 */
    public static List<InfrastructureUserRecent> rank(List<InfrastructureUserRecent> rows) {
        List<InfrastructureUserRecent> ranked = new ArrayList<>(rows);
        ranked.sort(RANKING);
        return ranked;
    }
}
```

- [ ] **Step 4: 写迁移（PG）**

```sql
-- ============================================================================
-- V11__user_recent.sql （PostgreSQL / PolarDB pg_search 方言）
-- 用户最近使用：命令面板空态的「最近使用」分区数据源。
-- 空态是命令面板最该被设计的一屏——什么都没敲时给出「待处理 / 最近使用 /
-- 常用命令」三分区，决定这个面板会不会被第二次打开。
-- 写入时机：复制连接串、打开详情、跳转资源等取用类动作。
-- 幂等：CREATE TABLE IF NOT EXISTS；唯一键 (user_id, object_type, object_key)
-- 保证 upsert 累加而非堆行。
-- 对应 MySQL 侧 infra-schema/V8__user_recent.sql。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_user_recent (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    user_id VARCHAR(128) NOT NULL,
    object_type VARCHAR(24) NOT NULL,
    object_key VARCHAR(256) NOT NULL,
    last_used_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    use_count BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_user_recent UNIQUE (user_id, object_type, object_key),
    CONSTRAINT chk_infra_user_recent_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK'))
);
COMMENT ON TABLE infra_user_recent IS '用户最近使用（命令面板空态数据源）';

CREATE INDEX IF NOT EXISTS idx_infra_user_recent_lookup
    ON infra_user_recent (user_id, last_used_at DESC);
```

- [ ] **Step 5: 写迁移（MySQL）**

```sql
-- ============================================================================
-- V8__user_recent.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V11__user_recent.sql 语义同批，语义见 PG 文件头。
-- 幂等：CREATE TABLE IF NOT EXISTS。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_user_recent (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id VARCHAR(128) NOT NULL,
    object_type VARCHAR(24) NOT NULL COMMENT 'CONNECTION/RESOURCE/PLATFORM_LINK',
    object_key VARCHAR(256) NOT NULL,
    last_used_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    use_count BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_user_recent (user_id, object_type, object_key),
    KEY idx_infra_user_recent_lookup (user_id, last_used_at DESC)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '用户最近使用（命令面板空态数据源）';
```

- [ ] **Step 6: 写 Mapper**

```java
package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface InfrastructureUserRecentMapper {

    /**
     * 记录一次使用。冲突时累加计数并刷新时间——
     * 用 upsert 而非「先查再插」，避免并发下同一对象堆出多行。
     */
    @Update("""
            INSERT INTO infra_user_recent (user_id, object_type, object_key, last_used_at, use_count)
            VALUES (#{userId}, #{objectType}, #{objectKey}, CURRENT_TIMESTAMP(3), 1)
            ON CONFLICT (user_id, object_type, object_key)
            DO UPDATE SET last_used_at = CURRENT_TIMESTAMP(3),
                          use_count = infra_user_recent.use_count + 1
            """)
    int touch(@Param("userId") String userId,
              @Param("objectType") String objectType,
              @Param("objectKey") String objectKey);

    @Select("""
            SELECT id, user_id, object_type, object_key, last_used_at, use_count
              FROM infra_user_recent
             WHERE user_id = #{userId}
             ORDER BY last_used_at DESC, use_count DESC
             LIMIT #{limit}
            """)
    List<InfrastructureUserRecent> listRecent(@Param("userId") String userId, @Param("limit") int limit);
}
```

> MySQL 部署下 `ON CONFLICT` 不适用。若模块需同时支持两种方言，把 `touch` 移入 XML 并用 `<if test="dialect == 'mysql'">` 分支写 `ON DUPLICATE KEY UPDATE`；判断依据参照模块既有的方言切换机制（见 `InfrastructureProperties`）。

- [ ] **Step 7: 运行测试确认通过并提交**

Run: `mvn -q test -Dtest=InfrastructureUserRecentServiceTest`
Expected: PASS，4 个用例全绿

```bash
git add src/main/resources/infra-schema-pg/V11__user_recent.sql \
        src/main/resources/infra-schema/V8__user_recent.sql \
        src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureUserRecent.java \
        src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureUserRecentMapper.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUserRecentService.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureUserRecentServiceTest.java
git commit -m "feat(infra): 最近使用表与排序——命令面板空态不再是空的"
```

---

### Task 10: 常用视图表（筛选状态持久化）

**Files:**
- Create: `src/main/resources/infra-schema-pg/V12__saved_view.sql`
- Create: `src/main/resources/infra-schema/V9__saved_view.sql`
- Create: `src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureSavedView.java`
- Create: `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSavedViewCodec.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureSavedViewCodecTest.java`

**Interfaces:**
- Consumes: `InfrastructureConnectionQuery`（Task 5 后含 `healthStates`）
- Produces:
  - `InfrastructureSavedViewCodec.encode(InfrastructureConnectionQuery) -> String`（稳定 JSON，键序固定）
  - `InfrastructureSavedViewCodec.decode(String) -> InfrastructureConnectionQuery`
  - `InfrastructureSavedViewCodec.toUrlFragment(InfrastructureConnectionQuery) -> String`

**稳定序列化是硬要求**：同一组筛选条件必须编码出逐字节相同的 JSON，否则「同一个视图存两次得到两条记录」，且 URL 分享出去每次都不同。

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureSavedViewCodecTest {

    private InfrastructureConnectionQuery query() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setEnvironments(List.of("prod"));
        query.setProductTypes(List.of("MYSQL"));
        query.setKeyword("行情");
        return query;
    }

    @Test
    void encodingIsStableAcrossCallsSoTheSameViewIsNeverStoredTwice() {
        assertEquals(
                InfrastructureSavedViewCodec.encode(query()),
                InfrastructureSavedViewCodec.encode(query()));
    }

    @Test
    void encodingIsInsensitiveToFilterInsertionOrder() {
        InfrastructureConnectionQuery a = new InfrastructureConnectionQuery();
        a.setEnvironments(List.of("prod", "uat"));
        InfrastructureConnectionQuery b = new InfrastructureConnectionQuery();
        b.setEnvironments(List.of("uat", "prod"));

        assertEquals(InfrastructureSavedViewCodec.encode(a), InfrastructureSavedViewCodec.encode(b));
    }

    @Test
    void emptyFiltersAreOmittedRatherThanEncodedAsEmptyArrays() {
        String encoded = InfrastructureSavedViewCodec.encode(query());

        assertTrue(encoded.contains("environments"));
        assertTrue(!encoded.contains("accessModes"), "空维度不应出现在编码里：" + encoded);
    }

    @Test
    void roundTripPreservesEveryFilter() {
        InfrastructureConnectionQuery decoded =
                InfrastructureSavedViewCodec.decode(InfrastructureSavedViewCodec.encode(query()));

        assertEquals(List.of("prod"), decoded.getEnvironments());
        assertEquals(List.of("MYSQL"), decoded.getProductTypes());
        assertEquals("行情", decoded.getKeyword());
    }

    @Test
    void urlFragmentIsShareableAndDecodesBack() {
        String fragment = InfrastructureSavedViewCodec.toUrlFragment(query());

        assertTrue(fragment.startsWith("#/connections?"), fragment);
        assertTrue(fragment.contains("environments=prod"), fragment);
        assertTrue(fragment.contains("keyword=") , fragment);
    }

    @Test
    void paginationIsNotPartOfASavedViewBecauseItIsNotAFilter() {
        InfrastructureConnectionQuery query = query();
        query.setPageNum(7);
        query.setPageSize(100);

        assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageNum"));
        assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageSize"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=InfrastructureSavedViewCodecTest`
Expected: 编译失败，`cannot find symbol: class InfrastructureSavedViewCodec`

- [ ] **Step 3: 写实体**

```java
package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/** 用户保存的筛选视图。scope 区分页面（connections/resources）。 */
@Data
public class InfrastructureSavedView {
    private Long id;
    private String userId;
    private String scope;
    private String name;
    /** 稳定序列化的筛选条件 JSON，见 InfrastructureSavedViewCodec。 */
    private String filterJson;
    /** 是否共享给同租户其他用户。 */
    private Boolean shared;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
```

- [ ] **Step 4: 写编解码器**

```java
package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 筛选条件的稳定编解码。
 *
 * 稳定性是硬要求，两个原因：
 *   ① 同一组条件必须编码出逐字节相同的 JSON，否则「存为常用视图」两次会得到两条记录；
 *   ② URL 分享出去必须每次一致，否则同事拿到的链接与你看到的不是同一个东西。
 * 手段：维度按名排序（TreeMap）、每个维度内的值排序、空维度整个省略。
 *
 * 分页刻意不编码——页码不是筛选条件，把它带进"视图"会让人分享出一个停在第 7 页的链接。
 */
public final class InfrastructureSavedViewCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Map<String, Function<InfrastructureConnectionQuery, List<String>>> LIST_DIMENSIONS =
            new LinkedHashMap<>(Map.ofEntries(
                    Map.entry("regions", InfrastructureConnectionQuery::getRegions),
                    Map.entry("instances", InfrastructureConnectionQuery::getInstances),
                    Map.entry("namespaces", InfrastructureConnectionQuery::getNamespaces),
                    Map.entry("groups", InfrastructureConnectionQuery::getGroups),
                    Map.entry("categories", InfrastructureConnectionQuery::getCategories),
                    Map.entry("productTypes", InfrastructureConnectionQuery::getProductTypes),
                    Map.entry("environments", InfrastructureConnectionQuery::getEnvironments),
                    Map.entry("providerTypes", InfrastructureConnectionQuery::getProviderTypes),
                    Map.entry("architectureTypes", InfrastructureConnectionQuery::getArchitectureTypes),
                    Map.entry("accessModes", InfrastructureConnectionQuery::getAccessModes),
                    Map.entry("parseStatuses", InfrastructureConnectionQuery::getParseStatuses),
                    Map.entry("connectivityStatuses", InfrastructureConnectionQuery::getConnectivityStatuses),
                    Map.entry("credentialStatuses", InfrastructureConnectionQuery::getCredentialStatuses),
                    Map.entry("healthStates", InfrastructureConnectionQuery::getHealthStates)));

    private InfrastructureSavedViewCodec() {
    }

    public static String encode(InfrastructureConnectionQuery query) {
        TreeMap<String, Object> stable = new TreeMap<>();
        LIST_DIMENSIONS.forEach((name, getter) -> {
            List<String> values = getter.apply(query);
            if (values != null && !values.isEmpty()) {
                List<String> sorted = new ArrayList<>(values);
                sorted.sort(String::compareTo);
                stable.put(name, sorted);
            }
        });
        if (query.getKeyword() != null && !query.getKeyword().trim().isEmpty()) {
            stable.put("keyword", query.getKeyword().trim());
        }
        try {
            return MAPPER.writeValueAsString(stable);
        } catch (Exception e) {
            throw new IllegalStateException("筛选条件序列化失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    public static InfrastructureConnectionQuery decode(String filterJson) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        if (filterJson == null || filterJson.trim().isEmpty()) {
            return query;
        }
        Map<String, Object> raw;
        try {
            raw = MAPPER.readValue(filterJson, Map.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("筛选条件反序列化失败", e);
        }
        if (raw.get("keyword") instanceof String keyword) {
            query.setKeyword(keyword);
        }
        applyIfPresent(raw, "regions", query::setRegions);
        applyIfPresent(raw, "instances", query::setInstances);
        applyIfPresent(raw, "namespaces", query::setNamespaces);
        applyIfPresent(raw, "groups", query::setGroups);
        applyIfPresent(raw, "categories", query::setCategories);
        applyIfPresent(raw, "productTypes", query::setProductTypes);
        applyIfPresent(raw, "environments", query::setEnvironments);
        applyIfPresent(raw, "providerTypes", query::setProviderTypes);
        applyIfPresent(raw, "architectureTypes", query::setArchitectureTypes);
        applyIfPresent(raw, "accessModes", query::setAccessModes);
        applyIfPresent(raw, "parseStatuses", query::setParseStatuses);
        applyIfPresent(raw, "connectivityStatuses", query::setConnectivityStatuses);
        applyIfPresent(raw, "credentialStatuses", query::setCredentialStatuses);
        applyIfPresent(raw, "healthStates", query::setHealthStates);
        return query;
    }

    /** 可分享的 URL 片段。与 encode 同源（同样排序、同样省略空维度）保证一致性。 */
    public static String toUrlFragment(InfrastructureConnectionQuery query) {
        StringBuilder fragment = new StringBuilder("#/connections?");
        boolean first = true;
        TreeMap<String, List<String>> stable = new TreeMap<>();
        LIST_DIMENSIONS.forEach((name, getter) -> {
            List<String> values = getter.apply(query);
            if (values != null && !values.isEmpty()) {
                List<String> sorted = new ArrayList<>(values);
                sorted.sort(String::compareTo);
                stable.put(name, sorted);
            }
        });
        for (Map.Entry<String, List<String>> entry : stable.entrySet()) {
            for (String value : entry.getValue()) {
                if (!first) {
                    fragment.append('&');
                }
                fragment.append(entry.getKey()).append('=')
                        .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
                first = false;
            }
        }
        if (query.getKeyword() != null && !query.getKeyword().trim().isEmpty()) {
            if (!first) {
                fragment.append('&');
            }
            fragment.append("keyword=")
                    .append(URLEncoder.encode(query.getKeyword().trim(), StandardCharsets.UTF_8));
        }
        return fragment.toString();
    }

    @SuppressWarnings("unchecked")
    private static void applyIfPresent(Map<String, Object> raw, String key, java.util.function.Consumer<List<String>> setter) {
        if (raw.get(key) instanceof List<?> values) {
            List<String> typed = new ArrayList<>();
            for (Object value : values) {
                typed.add(String.valueOf(value));
            }
            setter.accept(typed);
        }
    }
}
```

- [ ] **Step 5: 写迁移（PG）**

```sql
-- ============================================================================
-- V12__saved_view.sql （PostgreSQL / PolarDB pg_search 方言）
-- 常用视图：把一组筛选条件命名保存，供列表 chips 与命令面板 token 共同复用。
-- filter_json 由 InfrastructureSavedViewCodec 稳定序列化（维度排序 + 值排序 +
-- 省略空维度），保证同一组条件永远编码一致——否则同一视图会被存成两条。
-- 分页不入 filter_json：页码不是筛选条件。
-- 幂等：CREATE TABLE IF NOT EXISTS；唯一键 (user_id, scope, name) 防重名。
-- 对应 MySQL 侧 infra-schema/V9__saved_view.sql。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_saved_view (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    user_id VARCHAR(128) NOT NULL,
    scope VARCHAR(32) NOT NULL,
    name VARCHAR(128) NOT NULL,
    filter_json TEXT NOT NULL,
    shared BOOLEAN NOT NULL DEFAULT FALSE,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_saved_view UNIQUE (user_id, scope, name)
);
COMMENT ON TABLE infra_saved_view IS '常用视图（筛选条件命名保存；chips 与命令面板共用）';

CREATE INDEX IF NOT EXISTS idx_infra_saved_view_lookup
    ON infra_saved_view (user_id, scope);
CREATE INDEX IF NOT EXISTS idx_infra_saved_view_shared
    ON infra_saved_view (scope) WHERE shared = TRUE;
```

- [ ] **Step 6: 写迁移（MySQL）**

```sql
-- ============================================================================
-- V9__saved_view.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V12__saved_view.sql 语义同批，语义见 PG 文件头。
-- 幂等：CREATE TABLE IF NOT EXISTS。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_saved_view (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id VARCHAR(128) NOT NULL,
    scope VARCHAR(32) NOT NULL COMMENT '页面域，如 connections/resources',
    name VARCHAR(128) NOT NULL,
    filter_json TEXT NOT NULL COMMENT '稳定序列化的筛选条件',
    shared TINYINT(1) NOT NULL DEFAULT 0,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_saved_view (user_id, scope, name),
    KEY idx_infra_saved_view_lookup (user_id, scope)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '常用视图（筛选条件命名保存）';
```

- [ ] **Step 7: 运行测试确认通过并提交**

Run: `mvn -q test -Dtest=InfrastructureSavedViewCodecTest`
Expected: PASS，6 个用例全绿

```bash
git add src/main/resources/infra-schema-pg/V12__saved_view.sql \
        src/main/resources/infra-schema/V9__saved_view.sql \
        src/main/java/io/github/dengmeiluan/infra/entity/InfrastructureSavedView.java \
        src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSavedViewCodec.java \
        src/test/java/io/github/dengmeiluan/infra/core/InfrastructureSavedViewCodecTest.java
git commit -m "feat(infra): 常用视图与筛选条件稳定编解码——可存可分享的筛选状态"
```

---

### Task 11: 连接→资源关联计数物化

**Files:**
- Create: `src/main/resources/infra-schema-pg/V13__connection_resource_count.sql`
- Create: `src/main/resources/infra-schema/V10__connection_resource_count.sql`
- Modify: `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceCatalogServiceImpl.java`（扫描落库后触发重算）
- Test: `src/test/java/io/github/dengmeiluan/infra/schema/ConnectionResourceCountMigrationTest.java`

**Interfaces:**
- Consumes: `infra_resource_catalog` 的 `connection_source_key`
- Produces: 表 `infra_connection_resource_count(connection_source_key, resource_count, update_time)`，供抽屉「关联资源 N 项」在**列表接口内**返回，实现「抽屉首屏 0 额外请求」

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionResourceCountMigrationTest {

    private String read(String path) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "缺少迁移文件：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void postgresMigrationCreatesCountTableKeyedBySourceKey() throws IOException {
        String sql = read("infra-schema-pg/V13__connection_resource_count.sql").toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("infra_connection_resource_count"));
        assertTrue(sql.contains("connection_source_key"));
        assertTrue(sql.contains("resource_count"));
        assertTrue(sql.contains("create table if not exists"), "迁移必须幂等");
    }

    @Test
    void postgresMigrationBackfillsFromCatalog() throws IOException {
        String sql = read("infra-schema-pg/V13__connection_resource_count.sql").toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("infra_resource_catalog"), "必须从 catalog 回填存量");
        assertTrue(sql.contains("on conflict"), "回填必须幂等");
    }

    @Test
    void mysqlMigrationExists() throws IOException {
        String sql = read("infra-schema/V10__connection_resource_count.sql").toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("infra_connection_resource_count"));
        assertTrue(sql.contains("create table if not exists"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q test -Dtest=ConnectionResourceCountMigrationTest`
Expected: FAIL，报 `缺少迁移文件：infra-schema-pg/V13__connection_resource_count.sql`

- [ ] **Step 3: 写 PG 迁移**

```sql
-- ============================================================================
-- V13__connection_resource_count.sql （PostgreSQL / PolarDB pg_search 方言）
-- 连接→资源关联计数物化。
-- 动机：详情抽屉的「关联资源 N 项」若每次开抽屉都 COUNT infra_resource_catalog
-- （实测量级 95 万行），既拖慢抽屉又违背「抽屉首屏 0 额外请求」的预算。
-- 物化后计数随列表接口一并返回，抽屉打开无网络往返。
-- 生命周期：资源扫描落库后重算受影响的 source_key（见
-- InfrastructureResourceCatalogServiceImpl）。
-- 幂等：CREATE TABLE IF NOT EXISTS + 回填 ON CONFLICT DO UPDATE。
-- 对应 MySQL 侧 infra-schema/V10__connection_resource_count.sql。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_connection_resource_count (
    connection_source_key CHAR(64) NOT NULL,
    resource_count BIGINT NOT NULL DEFAULT 0,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (connection_source_key)
);
COMMENT ON TABLE infra_connection_resource_count IS '连接→资源关联计数物化（抽屉首屏 0 额外请求的支撑）';

-- 存量回填（幂等）：按 source_key 聚合 active 资源。
INSERT INTO infra_connection_resource_count (connection_source_key, resource_count)
SELECT source_key, COUNT(*)
  FROM infra_resource_catalog
 WHERE active = TRUE
 GROUP BY source_key
ON CONFLICT (connection_source_key)
DO UPDATE SET resource_count = EXCLUDED.resource_count,
              update_time = CURRENT_TIMESTAMP(3);
```

> 若 `infra_resource_catalog` 的活跃标记列名不是 `active`，以 `V1__infrastructure_pg_base.sql` 中该表的实际定义为准（执行 `sed -n '/CREATE TABLE IF NOT EXISTS infra_resource_catalog /,/^);/p' src/main/resources/infra-schema-pg/V1__infrastructure_pg_base.sql` 确认后替换）。

- [ ] **Step 4: 写 MySQL 迁移**

```sql
-- ============================================================================
-- V10__connection_resource_count.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V13__connection_resource_count.sql 语义同批，
-- 语义见 PG 文件头。
-- 幂等：CREATE TABLE IF NOT EXISTS + 回填 ON DUPLICATE KEY UPDATE。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_connection_resource_count (
    connection_source_key CHAR(64) NOT NULL,
    resource_count BIGINT NOT NULL DEFAULT 0,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (connection_source_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '连接→资源关联计数物化';

INSERT INTO infra_connection_resource_count (connection_source_key, resource_count)
SELECT source_key, COUNT(*)
  FROM infra_resource_catalog
 WHERE active = 1
 GROUP BY source_key
ON DUPLICATE KEY UPDATE resource_count = VALUES(resource_count);
```

- [ ] **Step 5: 运行测试确认通过并提交**

Run: `mvn -q test -Dtest=ConnectionResourceCountMigrationTest`
Expected: PASS，3 个用例全绿

```bash
git add src/main/resources/infra-schema-pg/V13__connection_resource_count.sql \
        src/main/resources/infra-schema/V10__connection_resource_count.sql \
        src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceCatalogServiceImpl.java \
        src/test/java/io/github/dengmeiluan/infra/schema/ConnectionResourceCountMigrationTest.java
git commit -m "feat(infra): 连接资源关联计数物化——抽屉首屏零额外请求"
```

---

### Task 12: 性能验收

**Files:**
- Create: `docs/superpowers/plans/2026-08-25-plan1-perf-baseline.md`

**Interfaces:**
- Consumes: Task 5 的列表接口、Task 7 的 suggest 端点、Task 8 的跨对象搜索
- Produces: 一份可复跑的性能基线报告

预算（来自 spec 第 11 节，也是本计划 Global Constraints 里的数字）：列表 p95 < 200ms · suggest p95 < 80ms · 跨对象搜索 p95 < 150ms · 抽屉首屏 0 额外请求。

> 本任务刻意**不写单元测试**。预算是部署环境下的实测属性，不是代码属性——用单元测试断言「常量 200 等于 200」什么都没验证，只会制造一个永远绿的假信号。真正的把关是下面的实测 + `EXPLAIN` 计划检查 + 落盘基线。

- [ ] **Step 1: 用真实数据测量三条路径**

在具备真实快照数据的环境启动服务后，各跑 100 次取 p95：

```bash
for i in $(seq 1 100); do
  curl -s -o /dev/null -w "%{time_total}\n" \
    -H "Authorization: Bearer $TOKEN" \
    "http://localhost:8080/api/infra/connections?pageNum=1&pageSize=20"
done | sort -n | awk '{a[NR]=$1} END {printf "list p95 = %.0f ms\n", a[int(NR*0.95)]*1000}'
```

```bash
for i in $(seq 1 100); do
  curl -s -o /dev/null -w "%{time_total}\n" \
    -H "Authorization: Bearer $TOKEN" \
    "http://localhost:8080/api/infra/resource-locator/suggest-facets?q=%E7%94%9F%E4%BA%A7&limit=8"
done | sort -n | awk '{a[NR]=$1} END {printf "suggest p95 = %.0f ms\n", a[int(NR*0.95)]*1000}'
```

```bash
for i in $(seq 1 100); do
  curl -s -o /dev/null -w "%{time_total}\n" \
    -H "Authorization: Bearer $TOKEN" \
    "http://localhost:8080/api/infra/resource-locator/search?q=%E8%A1%8C%E6%83%85"
done | sort -n | awk '{a[NR]=$1} END {printf "unified p95 = %.0f ms\n", a[int(NR*0.95)]*1000}'
```

Expected: 三个数字分别 < 200 / < 80 / < 150。

- [ ] **Step 2: 验证「只看异常」走的是索引而非全表**

```bash
psql "$INFRA_PG_URL" -c "
EXPLAIN ANALYZE
SELECT connection_id, health_state, health_reason_text
  FROM infra_connection_snapshot_record
 WHERE snapshot_id = (SELECT id FROM infra_connection_snapshot WHERE status='PUBLISHED' ORDER BY id DESC LIMIT 1)
   AND health_state <> 'HEALTHY';"
```

Expected: 计划中出现 `Index Scan using idx_infra_connection_record_health`，**不得**出现 `Seq Scan on infra_connection_snapshot_record`。

- [ ] **Step 3: 验证 suggest 命中物化表索引**

```bash
psql "$INFRA_PG_URL" -c "
EXPLAIN ANALYZE
SELECT dimension, value, label, count
  FROM infra_facet_value
 WHERE snapshot_version = (SELECT snapshot_version FROM infra_connection_snapshot WHERE status='PUBLISHED' ORDER BY id DESC LIMIT 1)
   AND (label LIKE '生产%' OR value LIKE '生产%')
 ORDER BY count DESC LIMIT 8;"
```

Expected: 出现 `idx_infra_facet_value_label` 或 `idx_infra_facet_value_value`；不得出现 `Seq Scan on infra_facet_value`。

- [ ] **Step 4: 记录基线**

把 Step 1~3 的实际输出逐字粘进 `docs/superpowers/plans/2026-08-25-plan1-perf-baseline.md`，格式：

```markdown
# Plan 1 性能基线

测量日期：<填实际日期>
数据规模：<填实际连接数 / 资源数>
环境：<填实际环境标识>

| 路径 | 预算 | 实测 p95 | 结论 |
|---|---|---|---|
| 连接列表 | < 200ms | <实测> | <达标/未达标> |
| facet suggest | < 80ms | <实测> | <达标/未达标> |
| 跨对象搜索 | < 150ms | <实测> | <达标/未达标> |

## 「只看异常」执行计划

<粘贴 EXPLAIN ANALYZE 完整输出>

## suggest 执行计划

<粘贴 EXPLAIN ANALYZE 完整输出>
```

任一项未达标、或任一 `EXPLAIN` 出现 `Seq Scan`，**不得进入 Plan 2**：前端的交互设计（chips 即时收窄、命令面板输入即搜）建立在这些延迟之上，超预算会让整套交互手感崩塌。

- [ ] **Step 5: 提交**

```bash
git add docs/superpowers/plans/2026-08-25-plan1-perf-baseline.md
git commit -m "test(infra): 性能实测基线与执行计划验证——超预算不得进入前端重塑"
```

---

## 交付后状态

Plan 1 完成时，后端已具备：

- 单一健康结论（四态 + 人话 + 下一步动作码），前端不再自行合成状态
- 「只看异常」走部分索引而非全量拉取
- facet 值域物化 + 中文标签，支撑「敲值不敲 key」
- 三类对象共表检索，支撑命令面板一次查询多分组
- 最近使用、常用视图、关联计数三张表，支撑命令面板空态与抽屉零额外请求
- 一份可复跑的性能基线

Plan 2（设计系统与 primitives）可以开始。
