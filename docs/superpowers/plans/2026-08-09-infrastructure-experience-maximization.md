# 基础设施 starter 体验拉满（第五轮）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 清偿连接中心 + 资源中心 27 条体验断点（4 谎言级 / 11 断点级 / 12 毛刺级）+ 2 项工程锁 + 2 项后端数据路径加固，测试基线后端 2315 / console 430 只增不减。

**Architecture:** 前端修复全部落在「view helper 纯函数层 + 页面接线层」既有架构内，以后端事实为唯一真相源收敛枚举/终态/错误码；后端新增 WS 只读 action `JOB_STATUS`（复用 `requireOwned` 进程内注册表）、异常 Advice 补 Spring MVC 绑定异常覆盖（`INVALID_REQUEST` 既有码复用）、验证写回路径 persist 闸门修复、通配刷新 per-source 容错。零 DDL、零新 HTTP 端点、零新 WS 写 action。

**Tech Stack:** Spring Boot 2.3/2.7（Spring 5.x）+ Java 8 兼容 / React 19 + TS + antd 6 + zustand / JUnit 5 + Mockito / node:test 契约测试（fs.readFileSync + 正则锚定）。

**Spec:** [`docs/superpowers/specs/2026-08-09-infrastructure-experience-maximization-design.md`](../specs/2026-08-09-infrastructure-experience-maximization-design.md)（断点总账 L1-L4/D1-D11/M1-M12/G1-G2/B3/B10② 的行号证据与十条决策以此为准，本 plan 不重复论证，只给执行指令）。

---

## 关键约定（每个执行者必读）

1. **PowerShell 5.1**：命令串联用 `;` 不用 `&&`。改中文文件禁用 `Set-Content`（BOM 问题），一律用编辑器/SearchReplace。
2. **工作目录**：后端命令在 `infrastructure-spring-boot-starter/` 下跑 `mvn -o clean test`；console 命令在 `infrastructure-spring-boot-starter/console/` 下跑 `node --test tests/*.test.ts`（Node ≥ 22.6）。仓根无 pom，**不要**在仓根跑 mvn。
3. **测试基线**：后端 2315 / console 430 只增不减。每个 Task 完成后跑对应测试命令确认全绿再 commit。
4. **断言强度**（章程 §4）：凡「后端枚举对齐」类断言绑定 helper 名（如 `structureStatusPresentation`），不只断言文案；修复旧形态处 `assert.doesNotMatch` 双锁防回退；新断言全部做**元验证**（临时回退源码确认测试变红，再还原）。
5. **TDD 顺序**：先写失败测试 → 跑确认失败 → 实现 → 跑确认通过 → 元验证 → commit。契约测试（node:test 读源码正则）天然先行。
6. **commit 风格**：`fix(infra): <断点号> <一句话说清为什么>` / `feat(infra): <新能力>`。小步提交，一个 Task 至少一个 commit。
7. **文案纪律**：机器码（`^[A-Z0-9_]+$`）不倾倒进主提示；未知状态渲染「未知状态 + 原始枚举」，禁止借成功/空态兜底。
8. **范围**：只碰 `infrastructure-spring-boot-starter/**`。不动 `_template/`、不建仓根 pom、不碰 `es-rebuild-spring-boot-starter/**`。
9. **行号锚点时效**：本文行号以 2026-08-09 工作区为准；若前置 Task 改动引起漂移，以**锚点代码片段**为准重新定位，禁止盲改。

## 文件地图（本轮全部触点）

| 文件 | 职责 | 涉及 Task |
|---|---|---|
| `console/src/pages/ResourceLocatorPage.tsx` | 资源中心页面接线（1522 行） | 2,3,4,12,14,15,21,22,23 |
| `console/src/pages/ConnectionsPage.tsx` | 连接中心页面接线（3661 行） | 5,6,7,8,11,12,13,17,18,19,20 |
| `console/src/pages/resourceLocatorView.ts` | 资源中心 view helper（1208 行） | 2,3,15,21,22 |
| `console/src/pages/connectionCapabilities.ts` | 连接能力/文案 helper（394 行） | 6,19,20 |
| `console/src/pages/connectionProgress.ts` | 进度 reducer/banner（390 行） | 7（只读校验） |
| `console/src/pages/connectionSecretActions.ts` | reveal/copy 动作（211 行） | 18 |
| `console/src/pages/ConnectionHealthBand.tsx` | 健康带组件（60 行） | 17 |
| `console/src/pages/LocatorHero.tsx` | 空目录 Hero（48 行） | 15 |
| `console/src/pages/SessionExpiredNotice.tsx` | **新建**：会话失效位 | 11 |
| `console/src/store/auth.ts` | 会话 store（31 行） | 11 |
| `console/src/api/request.ts` | axios 拦截器（83 行） | 11 |
| `console/src/socket/infraSocket.ts` | WS 客户端（308 行） | 11 |
| `console/tests/*Contract.test.ts` / `*View.test.ts` 等 | 契约/view 测试 | 各前端 Task |
| `src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java` | 异常 Advice（93 行） | 1 |
| `src/main/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandler.java` | WS handler（329 行） | 10 |
| `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionCoordinator.java` | 任务协调（726 行） | 10 |
| `src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCache.java` | L1 缓存（318 行） | 25 |
| `src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java` | 目录服务（2652 行） | 26 |
| `src/test/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandlerTest.java` | Advice 测试（66 行） | 1 |
| `src/test/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandlerTest.java` | WS 测试（410 行） | 10 |
| `src/test/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCacheTest.java` | 缓存测试（349 行） | 25 |
| `src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImplTest.java` | 目录测试（3710 行） | 26 |
| `infrastructure-spring-boot-starter/README.md` / `AGENTS.md` / `docs/BACKLOG.md` | 文档 | 27 |

---

## Task 0: 基线验证（任何改动前）

**Files:** 无（只跑命令记录基线）

- [ ] **Step 0: 记录基线 commit**

Run: `git rev-parse HEAD`
Expected: 输出当前 commit hash。记录为「基线 commit」——Task 28 收尾的 `git log` 范围以它为准。

- [ ] **Step 1: 后端基线**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: `BUILD SUCCESS`，Tests run 总数 = **2315**（若离线拉取失败去掉 `-o` 重跑一次）。记录实际总数。

- [ ] **Step 2: console 基线**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass = **430**，fail = 0。记录实际总数。

- [ ] **Step 3: 类型与构建基线**

Run: `cd infrastructure-spring-boot-starter/console; npx tsc -b; npm run build`
Expected: tsc 0 错误；vite build 成功。

---

## W1 信任清偿（谎言级全灭）

### Task 1: 后端异常 Advice 补 Spring MVC 绑定异常（L3/D9 治本）

绑定异常（非法枚举值、缺参、消息不可读）此前落容器默认 400、无 `data.errorCode`，前端无码可归因（D9 的 `STRUCTURE_CONSISTENT` 即此路径）。统一 `INVALID_REQUEST`（`InfrastructureCatalogErrorCode` 既有码，`statusFor` 已有 400 分支）。

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandlerTest.java`

- [ ] **Step 1: 写失败测试**

在 `InfrastructureExceptionHandlerTest` 类末尾（`accessDeniedFeedsScopeForbidden` 之后）追加：

```java
    @Test
    void missingParameterFeedsInvalidRequest() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInvalidRequestBinding(
                        new MissingServletRequestParameterException(
                                "structureStatuses", "java.util.List"));

        verify(enrichment).setErrorCode("INVALID_REQUEST");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
    }

    @Test
    void typeMismatchFeedsInvalidRequestWithoutEchoingRawValue() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInvalidRequestBinding(
                        new MethodArgumentTypeMismatchException(
                                "STRUCTURE_CONSISTENT", String.class, "structureStatuses",
                                null, new IllegalArgumentException("mismatch")));

        verify(enrichment, times(2)).setErrorCode("INVALID_REQUEST");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
        // 安全文案不回显非法值原文
        assertFalse(response.getBody().getData().getSafeMessage()
                .contains("STRUCTURE_CONSISTENT"));
    }
```

import 追加：`org.springframework.web.bind.MissingServletRequestParameterException`、`org.springframework.web.method.annotation.MethodArgumentTypeMismatchException`、`static org.junit.jupiter.api.Assertions.assertFalse`、`static org.mockito.Mockito.times`。

注意：`InfrastructureErrorVO` 的访问器若不是 `getSafeMessage()`（record 风格 `safeMessage()`），以该类实际签名为准调整断言。先读 `src/main/java/io/github/dengmeiluan/infra/vo/InfrastructureErrorVO.java` 确认。`setErrorCode` 的 verify 次数按该测试方法内 handler 调用次数如实写（每调一次 handler 喂一次码；第二个用例只调一次，应为 `times(1)`——若该测试类每个用例新建 mock 则无需累计，按 `@BeforeEach` 有无重建确认；当前类字段级 mock 不重建，两用例各自 verify 时用 `atLeastOnce()` 更稳）。

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructureExceptionHandlerTest`
Expected: 编译失败或断言失败（`handleInvalidRequestBinding` 不存在）。

- [ ] **Step 3: 实现**

`InfrastructureExceptionHandler.java`：

import 追加：

```java
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
```

`handleAccessDenied` 方法后追加：

```java
    // L3 治本：Spring MVC 绑定异常（非法枚举值/缺参/消息不可读）此前落容器默认
    // 400、无 data.errorCode，前端无码可归因只能走假空态。统一既有 INVALID_REQUEST
    // 码 + 安全文案（infrastructureFailure 不回显非法值原文）。
    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            BindException.class,
            HttpMessageNotReadableException.class})
    public ResponseEntity<Result<InfrastructureErrorVO>> handleInvalidRequestBinding(
            Exception ex) {
        auditEnrichment.setErrorCode(InfrastructureCatalogErrorCode.INVALID_REQUEST.name());
        return infrastructureFailure(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=InfrastructureExceptionHandlerTest`
Expected: 5 个用例全绿。

- [ ] **Step 5: 全量后端回归**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: 总数 ≥ 2317（2315 + 新增 2），0 失败。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandlerTest.java
git commit -m "fix(infra): L3/D9 绑定异常归因为 INVALID_REQUEST，前端不再无码假空态"
```

---

### Task 2: L3 前端防线——搜索/详情失败兜底 REQUEST_FAILED

`loadResources`/`loadDetail` 的 catch 把非 ApiError（15s 超时/断网/5xx）与无 domainCode 的 ApiError 都落成 `undefined` → 错误位不渲染 → 假空态。一律兜底 `'REQUEST_FAILED'` 驱动 `errorPresentation`。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx:285`（loadResources catch）、`:304` 附近（loadDetail catch，同构代码）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts:776`（errorPresentation 增档）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts`

- [ ] **Step 1: 写失败测试**

`resourceLocatorPageContract.test.ts` 追加：

```ts
test('list and detail load failures always carry an attributable error code', () => {
  // L3 防线：任何失败（超时/断网/5xx/无码 400）都必须落到可归因错误位，
  // 不得再出现 domainCode=undefined → 假空态的路径。
  assert.match(source, /setListErrorCode\(error instanceof ApiError && error\.domainCode \? error\.domainCode : 'REQUEST_FAILED'\)/);
  assert.match(source, /setDetailErrorCode\(error instanceof ApiError && error\.domainCode \? error\.domainCode : 'REQUEST_FAILED'\)/);
  assert.doesNotMatch(source, /setListErrorCode\(error instanceof ApiError \? error\.domainCode : undefined\)/);
});
```

`resourceLocatorView.test.ts` 追加：

```ts
test('errorPresentation covers REQUEST_FAILED with a retryable honest message', () => {
  const presentation = errorPresentation('REQUEST_FAILED');
  assert.equal(presentation.kind, 'error');
  assert.match(presentation.message, /请求未能完成/);
  assert.match(presentation.message, /重试/);
});
```

（`resourceLocatorView.test.ts` 若未 import `errorPresentation`，在文件头部 import 区追加；按其现有 import 风格。）

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts`
Expected: 两个新用例 FAIL。

- [ ] **Step 3: 实现**

`ResourceLocatorPage.tsx` L285：

```
setListErrorCode(error instanceof ApiError ? error.domainCode : undefined);
```
→
```
setListErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
```

`loadDetail` catch（L294-310 区，同构代码 `setDetailErrorCode(error instanceof ApiError ? error.domainCode : undefined);`）→

```
setDetailErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
```

`resourceLocatorView.ts` `errorPresentation`（L776）switch 内 `default:` 分支前追加：

```ts
    case 'REQUEST_FAILED':
      return {
        kind: 'error',
        message: '请求未能完成（网络或服务异常），可重试。',
      };
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts`
Expected: 全绿。

- [ ] **Step 5: 元验证 + 全量 console 回归**

临时把 L285 改回旧形态 → 跑 contract 测试确认新用例变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 433（430 + 新增 3），fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts
git commit -m "fix(infra): L3 搜索/详情失败兜底 REQUEST_FAILED，失败不再渲染成空态"
```

---

### Task 3: L1 结构状态列接 structureStatusPresentation（后端枚举对齐）

后端枚举只有 `CONSISTENT/STRUCTURE_DRIFT/UNFINGERPRINTED/NOT_APPLICABLE` 四值，页面列却判永不存在的 `UNVERIFIED`，导致 `UNFINGERPRINTED`/`NOT_APPLICABLE` 落 else 渲染绿色「结构一致」——失败渲染成成功。view 层正确的 `structureStatusPresentation`（`resourceLocatorView.ts:405-418`）存在但未被引用；同时补「未知状态 + 原始枚举」兜底（章程 §2 新规）。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx:680-707`（结构状态列 render）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts:405-418`（补 NOT_APPLICABLE 显式分支 + 未知兜底）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts`

- [ ] **Step 1: 写失败测试**

`resourceLocatorPageContract.test.ts` 追加：

```ts
test('structure status column renders backend enum via structureStatusPresentation', () => {
  // L1：列呈现必须经 view helper 与后端枚举一一对应，禁止前端自创平行枚举。
  assert.match(source, /structureStatusPresentation\(/);
  // 旧形态双锁：永不命中的 UNVERIFIED 判定与 else 假成功不再出现
  assert.doesNotMatch(source, /UNVERIFIED/);
  assert.doesNotMatch(source, /value === 'UNVERIFIED'/);
  // STRUCTURE_DRIFT 保留可点击直达结构 tab 的入口
  assert.match(source, /aria-label="查看结构变体"/);
  assert.match(source, /openDetail\(record, 'structure'\)/);
});
```

`resourceLocatorView.test.ts` 追加（若已有 `structureStatusPresentation` 用例则增补未知值断言）：

```ts
test('structureStatusPresentation maps every backend enum and never guesses unknowns', () => {
  assert.deepEqual(structureStatusPresentation('CONSISTENT'), { label: '结构一致', tone: 'success' });
  assert.deepEqual(structureStatusPresentation('STRUCTURE_DRIFT'), { label: '结构漂移', tone: 'warning' });
  assert.deepEqual(structureStatusPresentation('UNFINGERPRINTED'), { label: '待重新扫描结构', tone: 'default' });
  assert.deepEqual(structureStatusPresentation('NOT_APPLICABLE'), { label: '无需结构比对', tone: 'default' });
  // 章程 §2：后端先行上线的新枚举不得被渲染成任何已知语义
  const unknown = structureStatusPresentation('SOME_FUTURE_STATUS' as never);
  assert.equal(unknown.label, '未知状态（SOME_FUTURE_STATUS）');
  assert.equal(unknown.tone, 'default');
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts`
Expected: 新用例 FAIL（页面尚无 `structureStatusPresentation(` 引用；`UNVERIFIED` 仍存在）。

- [ ] **Step 3: 实现**

`resourceLocatorView.ts` L405-418 `structureStatusPresentation` 改为：

```ts
export const structureStatusPresentation = (
  status: InfrastructureStructureStatus,
): { label: string; tone: ResourceFamilyPresentation['structureTone'] } => {
  if (status === 'STRUCTURE_DRIFT') {
    return { label: '结构漂移', tone: 'warning' };
  }
  if (status === 'CONSISTENT') {
    return { label: '结构一致', tone: 'success' };
  }
  if (status === 'UNFINGERPRINTED') {
    return { label: '待重新扫描结构', tone: 'default' };
  }
  if (status === 'NOT_APPLICABLE') {
    return { label: '无需结构比对', tone: 'default' };
  }
  // 未知不猜：后端新增枚举前端未收录时，如实呈现原始码而非借已知语义兜底
  return { label: `未知状态（${status}）`, tone: 'default' };
};
```

`ResourceLocatorPage.tsx` L680-707 结构状态列 render 改为（保留 STRUCTURE_DRIFT 可点击 tag 的全部交互与 aria 属性）：

```tsx
    {
      title: '结构状态', dataIndex: 'structureStatus', width: 130,
      render: (value: string | null, record) => {
        if (value === 'STRUCTURE_DRIFT') {
          return (
            <Tag
              className="infra-structure-tag-action"
              color="warning"
              aria-label="查看结构变体"
              role="button"
              tabIndex={0}
              onClick={() => openDetail(record, 'structure')}
              onKeyDown={(event) => {
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault();
                  openDetail(record, 'structure');
                }
              }}
            >
              结构漂移
            </Tag>
          );
        }
        if (!value) {
          return <Tag>状态未上报</Tag>;
        }
        const presentation = structureStatusPresentation(value as InfrastructureStructureStatus);
        return <Tag color={presentation.tone}>{presentation.label}</Tag>;
      },
    },
```

import 区确认：`structureStatusPresentation` 加入自 `resourceLocatorView` 的既有 import 列表；`InfrastructureStructureStatus` 类型若未 import，自 `../api/infrastructure` 补（以该文件既有 type import 区为准）。

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts; npx tsc -b`
Expected: 测试全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把列 render 改回 `value === 'UNVERIFIED' ? ... : <Tag color="success">结构一致</Tag>` → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 435，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts
git commit -m "fix(infra): L1 结构状态列接后端枚举，UNFINGERPRINTED/NOT_APPLICABLE 不再假成功"
```

---

### Task 4: L2+D11 表结构链路修复（memo 冻结 / 自动首载 / request-id / 错误位 / 空态）

「底层表结构」体验核心。四处断裂同修：① `detailTabs` memo 依赖缺 5 个状态 → 内容冻结；② 无自动首载 → 单变体场景元数据永远缺席；③ `loadTableMetadata` 无 request-id 守卫（BACKLOG 7）；④ 错误位不消费 `tableMetadataErrorCode` 分 kind、重试 guard 用错变量；⑤ 无变体空态缺失。

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx:369-385`（loadTableMetadata/selectVariant）、`:720`（detailTabs memo 起点）、`:846-905`（结构 tab 错误位/空态）、`:1002`（memo 依赖数组）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: 写失败测试**

`resourceLocatorPageContract.test.ts` 追加：

```ts
test('table metadata loads on detail arrival with a request-id guard', () => {
  // L2②/BACKLOG7：自动首载 effect + 竞态守卫
  assert.match(source, /tableMetadataRequestRef/);
  assert.match(source, /const requestId = \+\+tableMetadataRequestRef\.current/);
  assert.match(source, /if \(requestId === tableMetadataRequestRef\.current\)/);
  // 自动首载：TABLE 资源 detail 到达且未选变体时自动加载首个变体
  assert.match(source, /detail\.resource\.resourceType !== 'TABLE'/);
  assert.match(source, /variants\[0\]\.structureVariantId/);
});

test('detail tabs memo tracks every structure-tab state it renders', () => {
  // L2①：memo 依赖必须含元数据状态，否则结构 tab 内容冻结
  assert.match(
    source,
    /\}, \[actionLoading, columnKeyword, copySafeIdentifier, detail, openConsole, runRefresh, runVerify, selectVariant, selectedVariantId, tableMetadata, tableMetadataErrorCode, tableMetadataLoading\]\);/,
  );
});

test('table metadata error slot is attributable and retries with the effective variant', () => {
  // D11：错误位经 errorPresentation 分 kind；forbidden 不给必败重试
  assert.match(source, /errorPresentation\(tableMetadataErrorCode\)/);
  // 重试 guard 用 effectiveVariantId（未手选变体时也可重试），旧 guard 双锁
  assert.match(source, /void loadTableMetadata\(selectedResourceKey, effectiveVariantId\)/);
  assert.doesNotMatch(source, /if \(selectedResourceKey && selectedVariantId\)/);
  // 无变体空态（L2 修复四态之一）
  assert.match(source, /该资源未采集到结构指纹/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts`
Expected: 三个新用例 FAIL。

- [ ] **Step 3: 实现**

**3a. request-id 守卫**（L243 状态区后、L369 `loadTableMetadata` 改造）：

状态区（L246 附近）追加 ref：

```ts
  const tableMetadataRequestRef = useRef(0);
```

L369-380 `loadTableMetadata` 改为：

```ts
  const loadTableMetadata = useCallback(async (resourceKey: string, variantId: string) => {
    const requestId = ++tableMetadataRequestRef.current;
    setTableMetadataLoading(true);
    setTableMetadataErrorCode(undefined);
    try {
      const result = await getInfrastructureTableMetadata(resourceKey, variantId);
      if (requestId === tableMetadataRequestRef.current) {
        setTableMetadata(result);
      }
    } catch (error) {
      if (requestId === tableMetadataRequestRef.current) {
        setTableMetadata(null);
        setTableMetadataErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === tableMetadataRequestRef.current) {
        setTableMetadataLoading(false);
      }
    }
  }, []);
```

**3b. 自动首载 effect**（`selectVariant` 定义 L382-385 之后追加）：

```ts
  // L2②：detail 到达自动首载首个结构变体——单变体场景重选同值不触发 Select onChange，
  // 没有首载元数据永远缺席。errorCode 守卫防失败循环（失败后由用户显式重试）。
  useEffect(() => {
    if (!detail || detail.resource.resourceType !== 'TABLE') {
      return;
    }
    const variants = detail.structureVariants || [];
    if (!variants.length) {
      return;
    }
    if (selectedVariantId || tableMetadata || tableMetadataLoading || tableMetadataErrorCode) {
      return;
    }
    selectVariant(detail.resource.resourceKey, variants[0].structureVariantId);
  }, [detail, selectedVariantId, tableMetadata, tableMetadataLoading, tableMetadataErrorCode, selectVariant]);
```

**3c. 错误位 + 空态**（L886-905 区改造）：

L886-905 错误位改为：

```tsx
        {tableMetadataErrorCode ? (() => {
          const presentation = errorPresentation(tableMetadataErrorCode);
          return (
            <Alert
              showIcon
              type="warning"
              title="表元信息加载失败"
              description={presentation.message}
              action={presentation.kind === 'forbidden' ? undefined : (
                <Button
                  size="small"
                  loading={tableMetadataLoading}
                  onClick={() => {
                    if (selectedResourceKey && effectiveVariantId) {
                      void loadTableMetadata(selectedResourceKey, effectiveVariantId);
                    }
                  }}
                >
                  重试
                </Button>
              )}
            />
          );
        })() : null}
```

L867-878 变体 Select 的「无变体」分支补空态（`{variants.length ? (...) : null}` 的 `null` 替换）：

```tsx
        {variants.length ? (
          <Select
            size="small"
            style={{ minWidth: 220 }}
            value={effectiveVariantId}
            onChange={(value) => selectVariant(detail.resource.resourceKey, value)}
            options={variants.map((variant) => ({
              value: variant.structureVariantId,
              label: `变体 ${variant.structureVariantId}（${variant.physicalResourceCount} 物理成员）`,
            }))}
          />
        ) : (
          <Alert
            type="info"
            showIcon
            title="该资源未采集到结构指纹"
            description="执行「刷新来源」重新扫描后，此处将展示字段与索引结构。"
          />
        )}
```

**3d. memo 依赖**（L1002）：

```
  }, [actionLoading, copySafeIdentifier, detail, openConsole, runRefresh, runVerify, selectVariant]);
```
→
```
  }, [actionLoading, columnKeyword, copySafeIdentifier, detail, openConsole, runRefresh, runVerify, selectVariant, selectedVariantId, tableMetadata, tableMetadataErrorCode, tableMetadataLoading]);
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时从 memo 依赖数组删掉 `tableMetadata` → contract 变红 → 还原。临时把重试 guard 改回 `selectedVariantId` → 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 438，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): L2/D11 表结构链路修复——memo 依赖补全、自动首载、request-id 守卫、错误位分 kind"
```

---

### Task 5: L4 首屏挂载窗口假叙事门控

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L2389-2395 freshness、L2513 banner、L2530 DEGRADED 明细、L3117-3118 emptyText）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 L4。首屏挂载到首次列表返回之间（300ms 防抖窗口 + 网络往返），`records=[]` 且 `snapshotBanner` 初值为 NONE_PUBLISHED——页面会闪现「尚无已发布快照」banner 与空态叙事，加载完成后又消失。三处统一以 `listLoadedOnce` 门控：加载完成前不播报任何快照/空态结论。

- [ ] **Step 1: 写失败契约测试**

`connectionsPageContract.test.ts` 末尾追加（`source` 常量为文件顶部已有的页面源码，直接复用）：

```ts
test('L4: 首屏加载完成前不播报快照/空态结论（listLoadedOnce 门控）', () => {
  // 快照 banner 与 DEGRADED 明细：加载完成前不出现
  assert.match(source, /\{listLoadedOnce && snapshotBanner\.kind !== 'PUBLISHED' \? \(/);
  assert.match(source, /\{listLoadedOnce && snapshotBanner\.kind === 'DEGRADED' &&/);
  // freshness：加载完成前只显示进行中文案
  assert.match(source, /\{listLoadedOnce \? connectionSnapshotFreshnessText\(\{/);
  assert.match(source, /\}\) : '正在加载连接目录…'\}/);
  // 空态叙事：加载完成前不渲染任何 emptyText
  assert.match(source, /emptyText: !listLoadedOnce \? null : emptyState\.canReset/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL（4 处断言均未命中）。

- [ ] **Step 3: 实现（4 处门控）**

3a. freshness（L2389-2395）：

```
            {connectionSnapshotFreshnessText({
              lastRefreshText: formatDateTime(lastSuccessfulRefreshAt),
              expiresText: formatDateTime(cacheExpiresAt),
              snapshotExpired,
            })}
```
→
```
            {listLoadedOnce ? connectionSnapshotFreshnessText({
              lastRefreshText: formatDateTime(lastSuccessfulRefreshAt),
              expiresText: formatDateTime(cacheExpiresAt),
              snapshotExpired,
            }) : '正在加载连接目录…'}
```

3b. 快照 banner（L2513）：

```
      {snapshotBanner.kind !== 'PUBLISHED' ? (
```
→
```
      {listLoadedOnce && snapshotBanner.kind !== 'PUBLISHED' ? (
```

3c. DEGRADED 明细（L2530）：

```
      {snapshotBanner.kind === 'DEGRADED' && unavailableConfiguredSources.length ? (
```
→
```
      {listLoadedOnce && snapshotBanner.kind === 'DEGRADED' && unavailableConfiguredSources.length ? (
```

3d. 表格空态（L3117-3118）：

```
            emptyText: emptyState.canReset && !listLoadFailed ? (
```
→
```
            emptyText: !listLoadedOnce ? null : emptyState.canReset && !listLoadFailed ? (
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时摘掉 3b 的 `listLoadedOnce && ` → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 438，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): L4 首屏挂载窗口不再闪现假快照结论与空态叙事"
```

---

### Task 6: D3 WS 动作失败文案映射（wsActionErrorText）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionCapabilities.ts`（L200-202 `connectionReasonDetail` 之后插入新 helper）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L101-106 import、L1155/L1285/L1324 三处 catch）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionCapabilities.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 D3。三处 WS 动作 catch 直出 `error.message`——信封 error 是后端机器码（如 `PERMISSION_DENIED`），用户看到英文枚举。纪律对照 `connectionExportWorkflow.ts` 的 `EXPORT_FAILURE_TEXTS`：机器码映射为可行动中文文案，未收录码给诊断码，英文原文/堆栈永不直出。

- [ ] **Step 1: 写失败测试**

`connectionCapabilities.test.ts` 顶部 import 块（L17-25 区域）的 `redisKeyProbePresentation,` 之后加 `wsActionErrorPresentation,`，末尾追加：

```ts
test('wsActionErrorPresentation maps the WS error-code closed set to actionable Chinese copy', () => {
  assert.equal(wsActionErrorPresentation('PERMISSION_DENIED'), '当前账号无此操作权限，请联系管理员授权');
  assert.equal(wsActionErrorPresentation('SESSION_INVALID'), '会话已失效，请回门户重新进入');
  assert.equal(wsActionErrorPresentation('JOB_NOT_FOUND'), '任务不存在或已过期');
  assert.equal(wsActionErrorPresentation('JOB_CAPACITY_EXCEEDED'), '在途任务过多，请稍后重试');
  assert.equal(
    wsActionErrorPresentation('INFRA_REQUEST_FAILED'),
    '操作未能完成，请重试；持续失败请联系管理员',
  );
});

test('wsActionErrorPresentation never dumps raw English/stack text; unknown codes surface as 未知状态+原始码', () => {
  assert.equal(wsActionErrorPresentation('SOME_FUTURE_CODE'), '操作未能完成（未知状态：SOME_FUTURE_CODE）');
  assert.equal(
    wsActionErrorPresentation('Socket timeout after 20000ms'),
    '操作未能完成，请检查网络后重试',
  );
  // socket 层抛出的中文短语（「WebSocket 请求超时」等）本身是人话，直接透出
  assert.equal(wsActionErrorPresentation('WebSocket 请求超时'), 'WebSocket 请求超时');
  assert.equal(wsActionErrorPresentation(''), '操作未能完成，请重试');
});
```

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('D3: WS 动作失败统一走 wsActionErrorPresentation，不直出原始 error.message', () => {
  assert.doesNotMatch(source, /messageApi\.error\(error instanceof Error/);
  assert.match(source, /messageApi\.error\(wsActionErrorPresentation\(error instanceof Error \? error\.message : ''\)\)/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionCapabilities.test.ts tests/connectionsPageContract.test.ts`
Expected: FAIL（`wsActionErrorPresentation is not a function` + contract doesNotMatch 命中旧形态）。

- [ ] **Step 3: 实现**

3a. `connectionCapabilities.ts`：在 `connectionReasonDetail`（L200-202）之后插入：

```ts
// D3（spec 决策 6）：WS 动作失败文案映射。信封 error 是机器码闭集（README「WS 协议」），
// 直出会把 PERMISSION_DENIED 这类内部枚举甩给用户；socket 层抛出的中文短语
// （「WebSocket 请求超时」等）本身是人话可直接透出；英文原文/堆栈一律不直出，
// 未收录机器码按「未知状态 + 原始码」呈现（与 L1 结构状态列同一兜底纪律）。
const WS_ACTION_ERROR_TEXTS: Record<string, string> = {
  PERMISSION_DENIED: '当前账号无此操作权限，请联系管理员授权',
  SESSION_INVALID: '会话已失效，请回门户重新进入',
  JOB_NOT_FOUND: '任务不存在或已过期',
  JOB_CAPACITY_EXCEEDED: '在途任务过多，请稍后重试',
  REQUEST_ID_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
  ACTION_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
  ACTION_UNSUPPORTED: '操作未能完成，请重试；持续失败请联系管理员',
  INFRA_REQUEST_FAILED: '操作未能完成，请重试；持续失败请联系管理员',
  JOB_ID_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
};

export function wsActionErrorPresentation(code: string): string {
  const raw = (code || '').trim();
  if (raw && Object.prototype.hasOwnProperty.call(WS_ACTION_ERROR_TEXTS, raw)) {
    return WS_ACTION_ERROR_TEXTS[raw];
  }
  if (raw && /[一-龥]/.test(raw) && raw.length <= 40) {
    return raw;
  }
  if (/^[A-Z0-9_]{3,64}$/.test(raw)) {
    return `操作未能完成（未知状态：${raw}）`;
  }
  return raw ? '操作未能完成，请检查网络后重试' : '操作未能完成，请重试';
}
```

3b. `ConnectionsPage.tsx` import（L105 `redisKeyProbePresentation,` 之后）加 `wsActionErrorPresentation,`。

3c. 三处 catch 统一替换：

L1155：
```
      messageApi.error(error instanceof Error ? error.message : '任务启动失败');
```
→
```
      messageApi.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
```

L1285：
```
      messageApi.error(error instanceof Error ? error.message : '任务取消失败');
```
→
```
      messageApi.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
```

L1324：
```
      messageApi.error(error instanceof Error ? error.message : '导出预检失败');
```
→
```
      messageApi.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionCapabilities.test.ts tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 L1155 改回 `messageApi.error(error instanceof Error ? error.message : '任务启动失败')` → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 440，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/connectionCapabilities.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionCapabilities.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): D3 WS 动作失败不再直出机器码/英文原文，统一映射为可行动中文文案"
```

---

### Task 7: D4+G2 终态统一重拉快照 + PARTIAL 如实呈现

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L678 白名单、L707-711 终态分支、L2577-2581 终态 Tag）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 D4/G2。VERIFY 失败/取消前可能已把部分连接的验证结论落库（后端逐条 persist），CANCELLED/FAILED/PARTIAL 不重拉列表会让用户看着过期结论继续做下一步；进度面板终态 Tag 的 else 分支把 PARTIAL 渲染成「失败」，违反文案诚实。

- [ ] **Step 1: 写失败契约测试**

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('D4/G2: COMPLETED/PARTIAL/FAILED/CANCELLED 四个终态全部重拉快照', () => {
  assert.match(source, /\['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED'\]\.includes\(progress\.status\)/);
  assert.match(source, /任务已取消，列表已刷新为最新快照/);
  assert.match(source, /任务部分完成，失败明细见来源健康/);
});

test('G2: 终态 Tag 如实呈现 PARTIAL（部分完成），不再落入「失败」', () => {
  assert.match(source, /progress\.status === 'PARTIAL' \? '部分完成' : '失败'/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL（白名单无 PARTIAL、无两条文案、Tag 无 PARTIAL 分支）。

- [ ] **Step 3: 实现**

3a. 终态白名单（L678）：

```
      || !['COMPLETED', 'FAILED', 'CANCELLED'].includes(progress.status)
```
→
```
      || !['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED'].includes(progress.status)
```

3b. CANCELLED 分支改为重拉 + 新增 PARTIAL 分支（L707-710）：

```
    if (progress.status === 'CANCELLED') {
      messageApi.warning('任务已取消，继续显示上次成功快照');
      return;
    }
```
→
```
    if (progress.status === 'CANCELLED') {
      messageApi.warning('任务已取消，列表已刷新为最新快照');
      void loadConnections(query);
      return;
    }
    if (progress.status === 'PARTIAL') {
      messageApi.warning(
        connectionReasonText(progress.reasonCode) || '任务部分完成，失败明细见来源健康',
      );
      void loadConnections(query);
      return;
    }
```

3c. FAILED 兜底分支补重拉（L711）：

```
    messageApi.error(connectionReasonText(progress.reasonCode) || '任务执行失败');
```
→
```
    messageApi.error(connectionReasonText(progress.reasonCode) || '任务执行失败');
    void loadConnections(query);
```

3d. 终态 Tag（L2577-2581）：

```
              <Tag color={progress.status === 'COMPLETED' ? 'success' : 'warning'}>
                {progress.status === 'COMPLETED'
                  ? '已完成'
                  : (progress.status === 'CANCELLED' ? '已取消' : '失败')}
              </Tag>
```
→
```
              <Tag color={progress.status === 'COMPLETED' ? 'success' : (progress.status === 'FAILED' ? 'error' : 'warning')}>
                {progress.status === 'COMPLETED'
                  ? '已完成'
                  : (progress.status === 'CANCELLED'
                    ? '已取消'
                    : (progress.status === 'PARTIAL' ? '部分完成' : '失败'))}
              </Tag>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把白名单的 `'PARTIAL', ` 删掉 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 442，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): D4/G2 四个终态统一重拉快照，PARTIAL 如实呈现「部分完成」"
```

---

### Task 8: D5 生产判定统一走 isProductionEnvironment

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L2088-2089 抽屉复制阻断、L3203-3206 抽屉生产红线 Tag）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 D5。`isProductionEnvironment`（connectionCapabilities L299-301）覆盖 `prd/prod/production` 且已有完整单测，但页面两处局部判定只比 `prod/production`，`prd` 简写漏判——生产保护红线出现缺口。`isProductionEnvironment` 已在 L102 导入，直接换调用点。

- [ ] **Step 1: 写失败契约测试**

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('D5: 生产判定统一走 isProductionEnvironment（prd 简写不再漏判）', () => {
  assert.doesNotMatch(source, /toLowerCase\(\) === 'prod'/);
  assert.match(source, /isProductionEnvironment\(selected\.environment\)/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL（doesNotMatch 命中 L2088 旧判定）。

- [ ] **Step 3: 实现（两处）**

3a. 抽屉复制阻断（L2088-2089）：

```
                const isProdBlocked = (selected.environment || '').toLowerCase() === 'prod'
                  || (selected.environment || '').toLowerCase() === 'production';
```
→
```
                const isProdBlocked = isProductionEnvironment(selected.environment);
```

3b. 抽屉生产红线 Tag（L3203-3206）：

```
              {(() => {
                const env = (selected.environment || '').toLowerCase();
                const isProd = env === 'prod' || env === 'production';
                if (!isProd) return null;
```
→
```
              {(() => {
                if (!isProductionEnvironment(selected.environment)) return null;
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误（`isProductionEnvironment` 已在 L102 导入，无需动 import）。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 3a 改回 `toLowerCase() === 'prod'` 旧判定 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 443，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): D5 生产环境判定收敛到 isProductionEnvironment，prd 简写不再绕过红线"
```

---

### Task 9: W1 波次浏览器取证

**Files:**
- 无代码改动（取证任务）

前置环境（各占独立后台终端，铁律 §5.3）：

```powershell
# 终端 A：宿主后端（若 7788 已在跑可跳过；探测：Invoke-RestMethod http://localhost:7788/quotehub/api/app/version）
cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn spring-boot:run
# 终端 B：console dev（5174，strictPort）
cd infrastructure-spring-boot-starter\console; npm run dev
```

- [ ] **Step 1: dispatch Browser subagent 取证**

URL：`http://localhost:5174/#/connections` 与 `http://localhost:5174/#/resource-locator`。每项至少两类证据（截图/DOM/console/network），帧序列优先于单张截图（PRODUCTIZATION §5：本机后台标签页不产帧，截图 15s 超时是环境限制非应用缺陷，需改用 MutationObserver/a11y 快照取证）。清单：

1. **L1**：资源定位列表「结构状态」列——DOM 快照确认无 `UNVERIFIED` 裸枚举文本；非 TABLE 资源行显示「—」类占位而非「未验证」。
2. **L2**：打开一个 TABLE 资源抽屉切到「表结构」tab，不做任何操作——network 出现 table-metadata 请求且字段表自动渲染（自动首载）。
3. **D11**：切换结构变体后快速再切回——DOM 最终呈现与当前选中变体一致（request-id 守卫）；错误位 Alert 含归因文案与「重试」按钮。
4. **L4**：硬刷新连接中心——MutationObserver 帧序列确认全程无「尚无已发布快照」帧、无空态叙事帧；加载完成后 freshness 文案出现。
5. **D3**：DevTools 离线（Network → Offline）后点「刷新来源」——toast 为中文文案，无英文/机器码原文；恢复在线。
6. **D5**：找一个 `prd` 环境连接打开抽屉——DOM 存在「生产·禁止写入」Tag。
7. **D4/G2**：发起一次「只读验证」并中途取消——toast「任务已取消，列表已刷新为最新快照」，且 network 出现一次列表重拉。

- [ ] **Step 2: 记录取证结论**

把每项 PASS/FAIL + 证据摘要（帧序列要点/DOM 片段/网络请求名）写入任务执行记录。任一 FAIL：回到对应 Task 修复后重新取证。环境限制（如 prod 来源按设计停用导致某路径不可达）按 PRODUCTIZATION §5 显式声明，不算 FAIL 也不算 PASS。

---

### Task 10: 后端 WS 新增只读 JOB_STATUS（D2 后端半）

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionCoordinator.java`（L237 `cancel` 之后插入 `jobStatus`）
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandler.java`（L158-165 CANCEL_JOB 分支后插入 JOB_STATUS 分支、L244 `requireRead` 后插入 `requireAnyRead`）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandlerTest.java`

设计依据：spec §4 D2 / §5 决策 4。断连重连后前端需要一次性对齐任务真实状态（running 继续播/terminal 合成终态事件/JOB_NOT_FOUND 收敛）。`JOB_NOT_FOUND` 由 `InfrastructureConnectionJobRegistry.requireOwned` 抛出，`safeReason` 已透传 BizException 机器码——WS 错误码闭集因此自然扩入该码，无需新异常类型。权限语义：四个读权限任一即可（资源定位页用户也要能对齐 RESOURCE_REFRESH 任务）。

- [ ] **Step 1: 写失败测试**

`InfrastructureConnectionWebSocketHandlerTest.java` 顶部 import 区补两个（当前均无）：

```java
import io.github.dengmeiluan.infra.common.BizException;
```
```java
import static org.mockito.ArgumentMatchers.anyLong;
```

在 `cancellationUsesOnlyTheFreshUserIdentityAndRequestedJobId`（L335-347）之后追加三个用例：

```java
    @Test
    void jobStatusAllowsUserWithOnlyResourceLocatorViewPermission() throws Exception {
        establish(infraUser("infra:resource-locator:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-1");
        when(coordinator.jobStatus("job-owned", 7L))
                .thenReturn(job("job-owned", "request-original", "REFRESH", "RUNNING"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-owned");

        send("request-js-1", "JOB_STATUS", payload);

        assertEquals(true, sent.get(0).getData().get("success"));
        verify(coordinator).jobStatus("job-owned", 7L);
    }

    @Test
    void jobStatusRejectsUserWithoutAnyReadPermission() throws Exception {
        establish(infraUser("quotehub:unrelated"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-2");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-owned");

        send("request-js-2", "JOB_STATUS", payload);

        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("PERMISSION_DENIED", sent.get(0).getData().get("error"));
        verify(coordinator, never()).jobStatus(anyString(), anyLong());
    }

    @Test
    void jobStatusPassesThroughJobNotFound() throws Exception {
        establish(infraUser("infra:connection:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-3");
        when(coordinator.jobStatus("job-gone", 7L))
                .thenThrow(new BizException("JOB_NOT_FOUND"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-gone");

        send("request-js-3", "JOB_STATUS", payload);

        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("JOB_NOT_FOUND", sent.get(0).getData().get("error"));
    }
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureConnectionWebSocketHandlerTest`
Expected: 编译失败（`coordinator.jobStatus` 不存在）——视为 RED 形态，继续实现。

- [ ] **Step 3: 实现**

3a. `InfrastructureConnectionCoordinator.java`：`cancel` 方法（L232-237）之后插入：

```java
    public InfrastructureConnectionJobVO jobStatus(String jobId, Long ownerUserId) {
        if (jobId == null || jobId.trim().isEmpty()) {
            throw new BizException("JOB_ID_REQUIRED");
        }
        return jobs.requireOwned(jobId.trim(), ownerUserId);
    }
```

3b. `InfrastructureConnectionWebSocketHandler.java`：CANCEL_JOB 分支（L158-165）与 `} else {`（L166）之间插入：

```java
            } else if ("JOB_STATUS".equals(request.getAction())) {
                requireAnyRead(user);
                Object requestedJobId = safePayload(request).get("jobId");
                InfrastructureConnectionJobVO job = coordinator.jobStatus(
                        requestedJobId == null ? null : String.valueOf(requestedJobId),
                        userId(user));
                jobId = job.getJobId();
                payload = job;
            } else {
```

3c. 同文件 `requireRead` 方法（L239-244）之后插入：

```java
    private void requireAnyRead(InfraUser user) {
        if (!user.hasPermission(VIEW_PERMISSION)
                && !user.hasPermission(CONFIG_PERMISSION)
                && !user.hasPermission(RESOURCE_VIEW_PERMISSION)
                && !user.hasPermission(RESOURCE_CONFIG_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureConnectionWebSocketHandlerTest`
Expected: Tests run 全绿（原有用例 + 新增 3 个）。

- [ ] **Step 5: 元验证 + 后端全量回归**

临时把 3b 分支里的 `requireAnyRead(user)` 换成 `requireConfig(user)` → `jobStatusAllowsUserWithOnlyResourceLocatorViewPermission` 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter; mvn -o -q test`
Expected: 后端全量 pass ≥ 2318（基线 2315 + 本任务 3 个），fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionCoordinator.java infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandler.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/web/ws/InfrastructureConnectionWebSocketHandlerTest.java
git commit -m "feat(infra): D2 WS 新增只读 JOB_STATUS，断连重连后可对齐任务真实状态"
```

---

## W2 断点消除（D1/D2/D6-D11）

### Task 11: D1 会话失效显式位（401 / WS 1008 双路径置位）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/store/auth.ts`（sessionExpired + markSessionExpired）
- Modify: `infrastructure-spring-boot-starter/console/src/api/request.ts`（L71-74 401 路径）
- Modify: `infrastructure-spring-boot-starter/console/src/socket/infraSocket.ts`（L184-191 onclose 接 event + 1008 分支）
- Create: `infrastructure-spring-boot-starter/console/src/components/SessionExpiredNotice.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（import、sessionExpired state、挂载、startLongJob/runPreflight 守卫、refreshDisabled、列表错误 Alert 按钮）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（sessionExpired state、挂载、startResourceRefresh 守卫）
- Test: `infrastructure-spring-boot-starter/console/tests/sessionExpiredContract.test.ts`（新建）

设计依据：spec §4 D1 / §5 决策 2。401 仅清 token 不呈现；WS 握手 POLICY_VIOLATION（close code 1008）走 3s 重连死循环；「正在重连」承诺永不兑现。修复：显式 sessionExpired 态（不持久化，页面重开天然复位）+ 两页常驻失效位（无任何重试按钮）+ 入口守卫三态化。

- [ ] **Step 1: 写失败契约测试**

新建 `tests/sessionExpiredContract.test.ts`：

```ts
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const authStore = readFileSync(new URL('../src/store/auth.ts', import.meta.url), 'utf8');
const request = readFileSync(new URL('../src/api/request.ts', import.meta.url), 'utf8');
const socket = readFileSync(new URL('../src/socket/infraSocket.ts', import.meta.url), 'utf8');
const connectionsPage = readFileSync(new URL('../src/pages/ConnectionsPage.tsx', import.meta.url), 'utf8');
const locatorPage = readFileSync(new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url), 'utf8');
const notice = readFileSync(new URL('../src/components/SessionExpiredNotice.tsx', import.meta.url), 'utf8');n
test('D1: auth store 持有 sessionExpired 显式态且不持久化', () => {
  assert.match(authStore, /sessionExpired: boolean/);
  assert.match(authStore, /markSessionExpired/);
  // 不持久化：partialize 仍只存 token，页面重开天然复位
  assert.match(authStore, /partialize: \(state\) => \(\{ token: state\.token \}\)/);
});

test('D1: HTTP 401 与 WS 握手 1008 两条路径均置位', () => {
  assert.match(request, /markSessionExpired\(\)/);
  assert.match(socket, /event\.code === 1008/);
});

test('D1: 两页挂载会话失效位，入口守卫优先于连接承诺', () => {
  assert.match(connectionsPage, /<SessionExpiredNotice \/>/);
  assert.match(locatorPage, /<SessionExpiredNotice \/>/);
  assert.match(connectionsPage, /if \(sessionExpired\) \{/);
  assert.match(locatorPage, /if \(sessionExpired\) \{/);
  // 「正在重连」承诺删除（token 清空后不再重连，文案必须与行为一致）
  assert.doesNotMatch(connectionsPage, /实时通道正在重连/);
  assert.doesNotMatch(locatorPage, /实时通道正在重连/);
});

test('D1: 失效位无重试类按钮（重试必败=死胡同）', () => {
  assert.match(notice, /门户会话已失效，数据接口与实时通道已暂停/);
  assert.doesNotMatch(notice, /重试|重新加载/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/sessionExpiredContract.test.ts`
Expected: FAIL（SessionExpiredNotice.tsx 不存在，readFileSync 抛 ENOENT）。

- [ ] **Step 3: 实现**

3a. `auth.ts`：

```
interface AuthState {
  token: string;
  logout: () => void;
  hasPermission: (permission: string) => boolean;
}
```
→
```
interface AuthState {
  token: string;
  /** D1：门户会话失效显式态。不持久化——页面重开后随重新进入自然复位。 */
  sessionExpired: boolean;
  logout: () => void;
  markSessionExpired: () => void;
  hasPermission: (permission: string) => boolean;
}
```

```
      token: '',
      logout: () => set({ token: '' }),
      hasPermission: () => true,
```
→
```
      token: '',
      sessionExpired: false,
      logout: () => set({ token: '' }),
      markSessionExpired: () => set({ token: '', sessionExpired: true }),
      hasPermission: () => true,
```

3b. `request.ts`（L71-74）：

```
    if (error.response?.status === 401 && !error.config?.optionalAuthProbe) {
      // console 无独立登录页（嵌入门户或匿名直达）：仅清理本地 token，
      // 错误由各页面自行呈现，不做 quotehub 的 /login 跳转。
      useAuthStore.getState().logout();
```
→
```
    if (error.response?.status === 401 && !error.config?.optionalAuthProbe) {
      // console 无独立登录页（嵌入门户或匿名直达）：置会话失效显式位，
      // 错误由各页面自行呈现，不做 quotehub 的 /login 跳转。
      useAuthStore.getState().markSessionExpired();
```

3c. `infraSocket.ts`（L184-191）：

```
  currentSocket.onclose = () => {
    if (socket === currentSocket) {
      socket = null;
    }
    updateConnectionState('DISCONNECTED');
    rejectPendingRequests('WebSocket 连接已断开');
    scheduleReconnect();
  };
```
→
```
  currentSocket.onclose = (event) => {
    if (socket === currentSocket) {
      socket = null;
    }
    updateConnectionState('DISCONNECTED');
    rejectPendingRequests('WebSocket 连接已断开');
    if (event.code === 1008) {
      // D1：握手被 POLICY_VIOLATION 拒绝 = 门户会话已失效。置位后 token 清空，
      // scheduleReconnect 的 token 守卫自然停止重连（不再 3s 必败死循环）。
      useAuthStore.getState().markSessionExpired();
      return;
    }
    scheduleReconnect();
  };
```

3d. 新建 `components/SessionExpiredNotice.tsx`：

```tsx
import { Alert } from 'antd';
import React from 'react';
import { useAuthStore } from '../store/auth';

/**
 * D1：门户会话失效位（两页共用）。常驻呈现、无重试类按钮——
 * 重试必败是死胡同，唯一动作是指引回门户重新进入。
 */
const SessionExpiredNotice: React.FC = () => {
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  if (!sessionExpired) {
    return null;
  }
  return (
    <Alert
      className="infra-session-expired-notice"
      type="error"
      showIcon
      title="门户会话已失效，数据接口与实时通道已暂停"
      description="请回到门户重新进入本控制台。"
    />
  );
};

export default SessionExpiredNotice;
```

3e. `ConnectionsPage.tsx`：

- import：`import PermissionButton from '../components/PermissionButton';`（L73）之后加 `import SessionExpiredNotice from '../components/SessionExpiredNotice';`，并新增 `import { useAuthStore } from '../store/auth';`（页面当前未导入）。
- state（L443 `socketConnected` state 之后）：`const sessionExpired = useAuthStore((state) => state.sessionExpired);`
- startLongJob 守卫（L1097-1100）：

```
    if (!socketConnected) {
      messageApi.warning('实时通道正在重连，连接恢复后再启动任务');
      return;
    }
```
→
```
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (!socketConnected) {
      messageApi.warning('实时通道正在连接，连接恢复后再启动任务');
      return;
    }
```
（useCallback 依赖数组加 `sessionExpired`。）

- runPreflight 守卫（L1302-1305）同型：

```
    if (!socketConnected) {
      messageApi.warning('实时通道正在重连，连接恢复后再执行导出预检');
      return;
    }
```
→
```
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (!socketConnected) {
      messageApi.warning('实时通道正在连接，连接恢复后再执行导出预检');
      return;
    }
```
（依赖数组加 `sessionExpired`。）

- 挂载（L2400 `<ConnectionHealthBand` 之前）：`<SessionExpiredNotice />`
- refreshDisabled（L2412）：`refreshDisabled={!socketConnected || longJobActive}` → `refreshDisabled={sessionExpired || !socketConnected || longJobActive}`
- 列表错误 Alert 按钮区（L2491-2507）：「重新加载」按钮加 `disabled={sessionExpired}`；「刷新来源」disabled 改 `disabled={sessionExpired || !socketConnected || longJobActive}`。

3f. `ResourceLocatorPage.tsx`：

- import：`import SessionExpiredNotice from '../components/SessionExpiredNotice';`（useAuthStore 已于 L182 区域导入，无需重复）。
- state（L182 `hasConfigPermission` 之后）：`const sessionExpired = useAuthStore((state) => state.sessionExpired);`
- startResourceRefresh 守卫（L425-428）：

```
    if (!socketConnected) {
      messageApi.warning('实时通道正在重连，连接恢复后再启动刷新');
      return;
    }
```
→
```
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (!socketConnected) {
      messageApi.warning('实时通道正在连接，连接恢复后再启动刷新');
      return;
    }
```
（依赖数组加 `sessionExpired`。）

- 挂载（L1181 `{listError ? (` 之前）：`<SessionExpiredNotice />`

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/sessionExpiredContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 infraSocket 1008 分支的 `markSessionExpired()` 改回直接 `scheduleReconnect()` → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 447，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/store/auth.ts infrastructure-spring-boot-starter/console/src/api/request.ts infrastructure-spring-boot-starter/console/src/socket/infraSocket.ts infrastructure-spring-boot-starter/console/src/components/SessionExpiredNotice.tsx infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/sessionExpiredContract.test.ts
git commit -m "fix(infra): D1 会话失效显式位——401/WS 1008 双路径置位，失效位无重试死胡同，删除永不兑现的重连承诺"
```

---

### Task 12: D2 断连恢复链路（JOB_STATUS 对齐 + 断连细条）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionProgress.ts`（新增 `jobStatusSyncEvent` 纯函数）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（对齐 effect + onStatusChange 断连细条）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionProgress.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 D2 / §5 决策 1。断连期间进度事件无重放，重连后本地幻 RUNNING 锁死全部长任务入口。修复：重连成功且本地非终态 → 发一次 JOB_STATUS：终态→合成事件走既有终态 effect（含重拉）；RUNNING/QUEUED→等事件流；JOB_NOT_FOUND→RESET + 重拉 + 诚实提示。断连期常驻细条接线既有 `onStatusChange`（会话失效时让位失效位）。明确不做事件重放。

- [ ] **Step 1: 写失败测试**

`connectionProgress.test.ts`（若无此文件则新建，沿用 node:test 形态）追加：

```ts
test('jobStatusSyncEvent: COMPLETED 合成事件满足 reducer 终态判定（completed>=total）', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', total: 5 },
  );
  const job: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', status: 'COMPLETED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 5, total: 5, reasonCode: null, auditReceiptId: 'receipt-1',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(job, 'request-1'),
  });
  assert.equal(next.status, 'COMPLETED');
});

test('jobStatusSyncEvent: FAILED/CANCELLED 直通终态；requestId 不匹配被 reducer 拒绝', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', total: 3 },
  );
  const failed: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', status: 'FAILED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 1, total: 3, reasonCode: 'SOURCE_UNAVAILABLE', auditReceiptId: 'receipt-2',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-1'),
  });
  assert.equal(next.status, 'FAILED');
  assert.equal(next.reasonCode, 'SOURCE_UNAVAILABLE');
  // requestId 不匹配（陈旧对齐响应）不改变状态
  const stale = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-other'),
  });
  assert.equal(stale.status, 'QUEUED');
});
```
（import 区按文件既有形态补 `jobStatusSyncEvent`、`InfrastructureConnectionJobVO` 的 type import。）

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('D2: 断连恢复对齐——重连后 JOB_STATUS 一次性对齐任务真实状态', () => {
  assert.match(source, /requestUserEvent<InfrastructureConnectionJobVO>\('JOB_STATUS'/);
  assert.match(source, /jobStatusSyncRef\.current === progress\.jobId/);
  assert.match(source, /任务状态已不可考，列表已按最新数据刷新/);
  assert.match(source, /jobStatusSyncEvent\(/);
});

test('D2: 断连细条接线 onStatusChange，会话失效时让位失效位', () => {
  assert.match(source, /onStatusChange\(/);
  assert.match(source, /实时推送已断开，操作不受影响，正在重连…/);
  assert.match(source, /socketOffline && !sessionExpired/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionProgress.test.ts tests/connectionsPageContract.test.ts`
Expected: FAIL（`jobStatusSyncEvent is not a function` + contract 未命中）。

- [ ] **Step 3: 实现**

3a. `connectionProgress.ts` 顶部加 `import type { InfrastructureConnectionJobVO } from '../api/infrastructure';`，文件末尾追加：

```ts
// D2：JOB_STATUS 对齐响应 → 合成终态事件。reducer 的终态判定要求 COMPLETED 满足
// completed>=total（L148-151），FAILED/CANCELLED/PARTIAL 直接终态；requestId 由调用方
// 传入本地跟踪值，reducer 的 jobId+requestId 双匹配守卫天然拒绝陈旧响应。
export function jobStatusSyncEvent(
  job: InfrastructureConnectionJobVO,
  requestId: string,
): InfrastructureConnectionProgressEvent {
  return {
    requestId,
    jobId: job.jobId,
    stage: 'JOB_STATUS_SYNC',
    status: job.status,
    completed: job.status === 'COMPLETED' ? Math.max(job.completed, job.total) : job.completed,
    total: job.total,
    sourceKey: null,
    sourceDisplayName: null,
    elapsedMs: 0,
    reasonCode: job.reasonCode,
    message: null,
    processedResources: null,
    totalResources: null,
  };
}
```

3b. `ConnectionsPage.tsx`：

- import：`connectionProgress` 导入块加 `jobStatusSyncEvent`；`api/infrastructure` 导入块（若尚无）加 `InfrastructureConnectionJobVO` type；`socket/infraSocket` 导入块加 `onStatusChange`。
- state（`socketConnected` 之后）：`const [socketOffline, setSocketOffline] = useState(false);`
- 既有 socketConnected effect（L860-862）之后追加两个 effect：

```ts
  useEffect(() => onStatusChange((connected) => {
    setSocketOffline(!connected);
  }), []);

  // D2：断连恢复对齐——重连成功且本地任务非终态时，一次性发 JOB_STATUS 对齐真实状态。
  // 同一 jobId 只对齐一次；终态走既有终态 effect（含重拉列表），JOB_NOT_FOUND 诚实收敛。
  const jobStatusSyncRef = useRef('');
  useEffect(() => {
    if (!socketConnected
        || !progress.jobId
        || !progress.requestId
        || !['QUEUED', 'RUNNING'].includes(progress.status)
        || jobStatusSyncRef.current === progress.jobId) {
      return;
    }
    jobStatusSyncRef.current = progress.jobId;
    const syncedJobId = progress.jobId;
    const syncedRequestId = progress.requestId;
    requestUserEvent<InfrastructureConnectionJobVO>('JOB_STATUS', { jobId: syncedJobId })
      .then((job) => {
        if (['QUEUED', 'RUNNING'].includes(job.status)) {
          return; // 事件流已恢复，后续进度事件继续播
        }
        dispatchProgress({ type: 'PROGRESS', event: jobStatusSyncEvent(job, syncedRequestId) });
      })
      .catch((error) => {
        if (error instanceof Error && error.message === 'JOB_NOT_FOUND') {
          dispatchProgress({ type: 'RESET' });
          void loadConnections(query);
          messageApi.info('任务状态已不可考，列表已按最新数据刷新');
        }
      });
  }, [socketConnected, progress.jobId, progress.requestId, progress.status, loadConnections, messageApi, query]);
```

- 断连细条（`<SessionExpiredNotice />` 之后）：

```tsx
      {socketOffline && !sessionExpired ? (
        <Alert
          className="infra-connection-offline-bar"
          type="warning"
          showIcon
          title="实时推送已断开，操作不受影响，正在重连…"
        />
      ) : null}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionProgress.test.ts tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 effect 里的 `jobStatusSyncRef.current === progress.jobId` 守卫删掉（断言仍绿，但人工确认 ref 赋值行存在）——此条以代码审查为准；主元验证：临时把 `jobStatusSyncEvent(job, syncedRequestId)` 的 requestId 改成 `''` → view 测试的「requestId 不匹配被拒绝」不覆盖页面，改为人工 diff 复核。保留 contract 双断言（ref 守卫 + 提示文案）作为防回退锁。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 451，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/connectionProgress.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionProgress.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): D2 断连恢复链路——重连 JOB_STATUS 对齐真实状态，断连细条接线 onStatusChange，消除幻 RUNNING 锁死"
```

---

### Task 13: D6 预检采纳快照版本（SNAPSHOT_CHANGED 死循环消除）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（runPreflight L1289-1339、预检 modal 文案 L3456-3458）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §4 D6 / §5 决策 9。预检携带冻结旧 snapshotVersion，响应新版本不被采纳，用户按 modal 文案「关闭后重新选择并预检」仍携带旧版本必再败。修复：响应携带新 snapshotVersion 时先 `loadConnections` 拉新快照（applyList 统一采纳版本 + dispatch SNAPSHOT_CHANGED + FILTER_ALL 清空提示），EXPLICIT_IDS 选择保留则以最新快照自动重跑一次预检；FILTER_ALL 被清空则关闭预检（applyList 已提示冻结清空）。

- [ ] **Step 1: 写失败契约测试**

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('D6: 预检响应的新 snapshotVersion 被采纳，EXPLICIT_IDS 自动按最新快照重跑一次', () => {
  assert.match(source, /result\.snapshotVersion && result\.snapshotVersion !== snapshotVersionRef\.current/);
  assert.match(source, /frozenSelectionDroppedBySnapshot\(selection, result\.snapshotVersion\)/);
  assert.match(source, /目录快照已更新，已按最新快照重新预检/);
  // 死循环文案退役（旧文案指引的动作必再败）
  assert.doesNotMatch(source, /连接快照已变化，请关闭后重新选择并预检/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL（采纳逻辑不存在 + 旧文案仍在）。

- [ ] **Step 3: 实现**

3a. runPreflight（L1306-1327 区域，`setPreflightLoading(true)` 之后的整段 try/catch）：

```
    setPreflightLoading(true);
    setPreflight(null);
    try {
      const result = await requestUserEvent<InfrastructureExportPreflightVO>(
        'EXPORT_PREFLIGHT',
        {
          selection: selectionRequest,
          templateKeys: selectedTemplateKeys,
          includeCredentials,
          deduplicationMode,
          preferredProvider,
          providerSelectionMode,
        },
        20000,
      );
      setPreflight(result);
      setPreflightOpen(true);
    } catch (error) {
      messageApi.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
    } finally {
      setPreflightLoading(false);
    }
```
→
```
    setPreflightLoading(true);
    setPreflight(null);
    try {
      let result = await requestUserEvent<InfrastructureExportPreflightVO>(
        'EXPORT_PREFLIGHT',
        {
          selection: selectionRequest,
          templateKeys: selectedTemplateKeys,
          includeCredentials,
          deduplicationMode,
          preferredProvider,
          providerSelectionMode,
        },
        20000,
      );
      // D6：响应携带新 snapshotVersion 时页面采纳——先拉新快照（applyList 统一同步
      // 版本与 selection reducer）；EXPLICIT_IDS 选择保留则以最新快照自动重跑一次，
      // FILTER_ALL 已被清空则关闭预检（applyList 已提示「已冻结的 N 条已清空」）。
      if (result.snapshotVersion && result.snapshotVersion !== snapshotVersionRef.current) {
        const dropped = frozenSelectionDroppedBySnapshot(selection, result.snapshotVersion);
        await loadConnections(query);
        if (dropped) {
          setPreflightOpen(false);
          return;
        }
        result = await requestUserEvent<InfrastructureExportPreflightVO>(
          'EXPORT_PREFLIGHT',
          {
            selection: buildInfrastructureSelectionRequest(selection, result.snapshotVersion),
            templateKeys: selectedTemplateKeys,
            includeCredentials,
            deduplicationMode,
            preferredProvider,
            providerSelectionMode,
          },
          20000,
        );
        messageApi.info('目录快照已更新，已按最新快照重新预检');
      }
      setPreflight(result);
      setPreflightOpen(true);
    } catch (error) {
      messageApi.error(wsActionErrorPresentation(error instanceof Error ? error.message : ''));
    } finally {
      setPreflightLoading(false);
    }
```
（`frozenSelectionDroppedBySnapshot` 已于 L599 区域导入，直接可用；useCallback 依赖数组加 `loadConnections`、`query`、`selection`。）

3b. 预检 modal 兜底文案（L3456-3458，仅在自动重跑后仍竞态变化时出现）：

```
              title={preflight.status === 'READY'
                ? `可生成 ${preflightSummary.downloadable} 条，受限 ${preflightSummary.blocked} 条`
                : '连接快照已变化，请关闭后重新选择并预检'}
```
→
```
              title={preflight.status === 'READY'
                ? `可生成 ${preflightSummary.downloadable} 条，受限 ${preflightSummary.blocked} 条`
                : '连接快照已再次变化，本次预检不可用于导出，请重新预检'}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时删掉 3a 的 `await loadConnections(query)` → contract 仍绿（文案断言不覆盖该行），改为人工 diff 复核；主防回退锁是 doesNotMatch 旧文案 + 两条 match。临时还原旧文案 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 452，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): D6 预检采纳新快照版本——EXPLICIT_IDS 自动按最新快照重跑，SNAPSHOT_CHANGED 死循环消除"
```

---

### Task 14: 结构筛选接后端枚举 + 空结果前缀切换只从 EXACT（D9 前端半 + D7）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（L77-112 import 块、L1129-1133 结构筛选手写选项、L1270 空结果按钮条件）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

设计依据：spec §2.2 D7/D9、§5 决策 4 末条与决策 9 D7 行。结构筛选的手写选项值 `STRUCTURE_CONSISTENT`/`UNVERIFIED` 不是后端枚举（`InfrastructureStructureStatus` 仅 `CONSISTENT/STRUCTURE_DRIFT/UNFINGERPRINTED/NOT_APPLICABLE`），提交必被 Task 1 的 Advice 归为 `INVALID_REQUEST`；view 层现成常量 `STRUCTURE_FILTER_OPTIONS`（resourceLocatorView.ts L901-909，已被 URL 解析 `STRUCTURE_STATUS_VALUES` 与筛选 chip 回显 `activeResourceFilterChips` 消费）接线后，筛选/回显/URL 序列化三处口径一次收敛。D7：CONTAINS 已是最宽匹配，空结果后「切换为前缀匹配」结果集只会更小（必败动作），仅 EXACT→PREFIX 是放宽。

- [ ] **Step 1: 写失败契约断言**

`resourceLocatorPageContract.test.ts` 末尾（L494 `locator search box wires slash-focus binding and mount autofocus` 用例之后）追加：

```ts
test('structure status filter uses backend enum options only', () => {
  // D9：手写选项 STRUCTURE_CONSISTENT/UNVERIFIED 非后端枚举，提交必 400（绑定异常）
  assert.match(source, /options=\{STRUCTURE_FILTER_OPTIONS\}/);
  assert.match(source, /STRUCTURE_FILTER_OPTIONS,/);
  assert.doesNotMatch(source, /STRUCTURE_CONSISTENT/);
  assert.doesNotMatch(source, /value: 'UNVERIFIED'/);
});

test('prefix-match fallback is only offered from exact match', () => {
  // D7：CONTAINS 已是最宽匹配，空结果后切 PREFIX 结果集只会更小（必败动作）；
  // 仅 EXACT → PREFIX 是放宽
  assert.match(source, /query\.matchMode === 'EXACT'/);
  assert.doesNotMatch(source, /query\.matchMode !== 'PREFIX'/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL——`options={STRUCTURE_FILTER_OPTIONS}` 与 `query.matchMode === 'EXACT'` 未命中。

- [ ] **Step 3: 三处修改**

3a. import 块（L111-112）：

```
  resourceVerifyOutcome,
  emptyResultGuidance,
} from './resourceLocatorView';
```
→
```
  resourceVerifyOutcome,
  emptyResultGuidance,
  STRUCTURE_FILTER_OPTIONS,
} from './resourceLocatorView';
```

3b. 结构筛选 Select（L1129-1133）：

```
            options={[
              { label: '结构一致', value: 'STRUCTURE_CONSISTENT' },
              { label: '结构漂移', value: 'STRUCTURE_DRIFT' },
              { label: '待扫描', value: 'UNVERIFIED' },
            ]}
```
→
```
            options={STRUCTURE_FILTER_OPTIONS}
```

3c. 空结果动作区（L1270）：

```
              {query.matchMode !== 'PREFIX' ? (
```
→
```
              {query.matchMode === 'EXACT' ? (
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts; node --test tests/resourceLocatorUrlState.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误（`valueOptions` 仍被环境/产品筛选使用，不产生未用告警）。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 3b 改回手写三选项 → `structure status filter` 用例变红 → 还原；临时把 3c 改回 `!== 'PREFIX'` → `prefix-match fallback` 用例变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 454，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): D9 结构筛选接后端枚举 STRUCTURE_FILTER_OPTIONS；D7 前缀放宽仅自 EXACT 提供"
```

---

### Task 15: Hero 去死示例词 + 空目录引导分档（D10 + D8）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/LocatorHero.tsx`（删 `EXAMPLE_KEYWORDS`/`onExampleSelect`，L1-48 全文收敛）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts`（L705 `emptyResultGuidance` 之后插入 `emptyCatalogGuidance`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（import 块、L1016-1020 后插 `catalogGuidance` 计算、L1159 去权限门控、L1258-1264 Hero 分支挂引导 Alert）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

设计依据：spec §2.2 D8/D10、§5 决策 3。`EXAMPLE_KEYWORDS`（trade_qu 等）是前宿主数据画像，空目录时必然展示、点击必搜空——新宿主 FTUE 第一个动作就是必然失败的动作，删除不替换（YAGNI；类型浏览 chip 由 catalog-stats 驱动，是真实入口）。空目录引导按登记/刷新状态分档：未登记来源必须说出「登记发生在宿主配置」（对全部用户可见，含只读——`hasPermission` 当前恒 true，门控写在 JSX 里等于把引导藏给未来的只读宿主）；已登记未首刷给出刷新动作（PermissionButton 按权限渲染）；已刷新仍空归因到扫描范围配置；options 接口失败则登记状况不可考，返回 null 不猜（「未知不猜」原则）。`handleExampleSelect` 保留——搜索建议 `handleSuggestSelect` 复用它。

- [ ] **Step 1: 写失败测试**

1a. `resourceLocatorView.test.ts` import 块（L40 `emptyResultGuidance,` 之后）加 `emptyCatalogGuidance,`，文件末尾追加：

```ts
test('empty catalog guidance tiers by registration and refresh state', () => {
  // 选项接口失败：来源登记状况不可考，不猜（Hero 静态文案兜底）
  assert.equal(emptyCatalogGuidance({
    optionsLoaded: false, registeredSourceCount: 0, catalogUpdatedAt: null,
  }), null);
  // 未登记来源：说出配置位置（宿主 yml），不空泛承诺「等待刷新」；不提供刷新动作
  const unregistered = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 0, catalogUpdatedAt: null,
  });
  assert.ok(unregistered);
  assert.match(unregistered.title, /尚未登记可扫描的来源/);
  assert.match(unregistered.description, /aliyun-sources/);
  assert.match(unregistered.description, /nacos-sources/);
  assert.equal(unregistered.showRefreshAction, false);
  // 已登记未首刷：给出首刷动作
  const neverRefreshed = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 2, catalogUpdatedAt: null,
  });
  assert.ok(neverRefreshed);
  assert.match(neverRefreshed.title, /已登记 2 个来源，尚未完成首次目录刷新/);
  assert.equal(neverRefreshed.showRefreshAction, true);
  // 已登记已刷新仍空：归因到扫描范围配置
  const refreshedEmpty = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 2, catalogUpdatedAt: '2026-08-10T00:00:00Z',
  });
  assert.ok(refreshedEmpty);
  assert.match(refreshedEmpty.title, /未发现资源/);
  assert.equal(refreshedEmpty.showRefreshAction, true);
});
```

1b. `resourceLocatorPageContract.test.ts` 修改既有 Hero 用例（L250-266）为：

```ts
test('empty state is a guided hero backed by real catalog data instead of a warning', () => {
  // 真空态（无关键词无筛选）从「黄色警告 + 4 个 0 卡片」翻转为引导页 Hero；
  // Hero 文案与结构在 LocatorHero 组件内，页面侧只断言接线 token
  const heroSource = fs.readFileSync(
    path.resolve(here, '../src/pages/LocatorHero.tsx'),
    'utf8',
  );
  assert.match(source, /LocatorHero/);
  assert.match(heroSource, /infra-locator-hero/);
  assert.match(heroSource, /搜索全部逻辑资源与物理成员/);
  // D10：死示例词（前宿主数据画像）已删除，新宿主 FTUE 第一个动作不得是必然失败的动作；
  // 类型浏览 chip 由 catalog-stats 数据驱动，是真实入口
  assert.doesNotMatch(heroSource, /EXAMPLE_KEYWORDS/);
  assert.doesNotMatch(heroSource, /onExampleSelect/);
  assert.doesNotMatch(source, /onExampleSelect/);
  assert.match(heroSource, /onTypeBrowse/);
  assert.match(styles, /\.infra-locator-hero\s*{/);
  // 空态不再先看到黄色警告横幅
  assert.doesNotMatch(source, /受限实时搜索还差一步/);
});
```

1c. 同文件末尾追加：

```ts
test('empty catalog guidance explains registration and first refresh to every user', () => {
  // D8：空目录引导对全部用户可见（含只读），不再按权限隐藏；
  // 分档文案在 view 层 emptyCatalogGuidance（单测锁定），页面侧断言接线
  assert.match(source, /emptyCatalogGuidance\(\{/);
  assert.match(source, /registeredSourceCount: options\.refreshSources\.length/);
  assert.match(source, /catalogUpdatedAt: options\.catalogUpdatedAt/);
  assert.match(source, /catalogGuidance\.showRefreshAction/);
  // 工具栏 hint 不再按权限隐藏（只读用户同样需要禁用归因）
  assert.doesNotMatch(source, /refreshAffordance\.hint && hasConfigPermission/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL——`emptyCatalogGuidance is not a function`；contract 两处 doesNotMatch 命中旧代码。

- [ ] **Step 3: 实现**

3a. `resourceLocatorView.ts` 在 `emptyResultGuidance`（L691-705）之后、`emptyResourceState` 之前插入：

```ts
export interface EmptyCatalogGuidance {
  title: string;
  description: string;
  showRefreshAction: boolean;
}

export interface EmptyCatalogGuidanceInput {
  optionsLoaded: boolean;
  registeredSourceCount: number;
  catalogUpdatedAt: string | null;
}

/**
 * 空目录（Hero 分支）的下一步引导分档。登记动作只能发生在宿主应用配置里，
 * 因此「未登记来源」必须说出配置位置，而不是空泛承诺「等待已登记来源刷新」；
 * 引导对全部用户可见（含只读），刷新动作由页面侧按权限渲染。
 * options 接口失败时来源登记状况不可考，返回 null 不猜（Hero 静态文案兜底）。
 */
export const emptyCatalogGuidance = (
  input: EmptyCatalogGuidanceInput,
): EmptyCatalogGuidance | null => {
  if (!input.optionsLoaded) {
    return null;
  }
  if (input.registeredSourceCount === 0) {
    return {
      title: `尚未登记可扫描的${INFRA_TERMS.source}`,
      description: `${INFRA_TERMS.source}登记在宿主应用配置中完成`
        + '（infrastructure.resource-catalog.aliyun-sources / nacos-sources 等），'
        + `请联系管理员完成登记后执行首次${INFRA_TERMS.refreshSources}。`,
      showRefreshAction: false,
    };
  }
  if (!input.catalogUpdatedAt) {
    return {
      title: `已登记 ${input.registeredSourceCount} 个${INFRA_TERMS.source}，尚未完成首次目录刷新`,
      description: `执行一次${INFRA_TERMS.refreshSources}后，来源中的表、Topic、索引等资源会进入本目录。`,
      showRefreshAction: true,
    };
  }
  return {
    title: `已登记 ${input.registeredSourceCount} 个${INFRA_TERMS.source}且目录已刷新，但未发现资源`,
    description: `请确认${INFRA_TERMS.source}的扫描范围配置（库名、命名空间等）是否正确，`
      + `修正后重新${INFRA_TERMS.refreshSources}。`,
    showRefreshAction: true,
  };
};
```

3b. `LocatorHero.tsx` 全文收敛为（删 `EXAMPLE_KEYWORDS` 常量、`onExampleSelect` prop、示例词区 JSX；类型浏览区保留）：

```tsx
import React from 'react';

export interface LocatorHeroProps {
  /** W3 接入 catalog-stats 后传入；W1 传 null 显示静态文案 */
  stats: { logicalCount: number; physicalCount: number } | null;
  typeCounts: Array<{ resourceType: string; label: string; count: number | null }>;
  onTypeBrowse: (resourceType: string) => void;
}

const LocatorHero: React.FC<LocatorHeroProps> = ({ stats, typeCounts, onTypeBrowse }) => (
  <div className="infra-locator-hero">
    <h3 className="infra-locator-hero-title">
      {stats
        ? `搜索 ${stats.logicalCount.toLocaleString()} 个逻辑资源 · ${stats.physicalCount.toLocaleString()} 个物理成员`
        : '搜索全部逻辑资源与物理成员'}
    </h3>
    <p className="infra-locator-hero-subtitle">
      表 / Topic / 消费组 / 索引 / 集合 — 支持包含、精确、前缀三种匹配，输入即搜
    </p>
    <div className="infra-locator-hero-types">
      <span className="infra-locator-hero-label">按类型浏览：</span>
      {typeCounts.map((t) => (
        <button
          key={t.resourceType}
          type="button"
          className="infra-locator-hero-chip"
          onClick={() => onTypeBrowse(t.resourceType)}
        >
          {t.label}{t.count === null ? '' : ` ${t.count}`}
        </button>
      ))}
    </div>
  </div>
);

export default LocatorHero;
```

3c. `ResourceLocatorPage.tsx` import 块（Task 14 后形态）：

```
  emptyResultGuidance,
  STRUCTURE_FILTER_OPTIONS,
} from './resourceLocatorView';
```
→
```
  emptyResultGuidance,
  STRUCTURE_FILTER_OPTIONS,
  emptyCatalogGuidance,
} from './resourceLocatorView';
```

3d. `refreshAffordance` 计算（L1016-1020）之后插入：

```ts
  const catalogGuidance = emptyCatalogGuidance({
    optionsLoaded,
    registeredSourceCount: options.refreshSources.length,
    catalogUpdatedAt: options.catalogUpdatedAt,
  });
```

3e. 工具栏 hint 去权限门控（L1159）：

```
          {refreshAffordance.hint && hasConfigPermission ? (
```
→
```
          {refreshAffordance.hint ? (
```

（`hasConfigPermission` 仍被 L530 `noticeTiers` 消费，不产生未用告警；W3 M6 删 `noticeTiers` 时一并收口。）

3f. Hero 分支挂引导 Alert（L1258-1264）：

```
      ) : showLocatorHero ? (
        <LocatorHero
          stats={catalogStats}
          typeCounts={heroTypeCounts}
          onExampleSelect={handleExampleSelect}
          onTypeBrowse={browseType}
        />
      ) : (
```
→
```
      ) : showLocatorHero ? (
        <>
          <LocatorHero
            stats={catalogStats}
            typeCounts={heroTypeCounts}
            onTypeBrowse={browseType}
          />
          {catalogGuidance ? (
            <Alert
              className="infra-resource-alert"
              showIcon
              type="info"
              title={catalogGuidance.title}
              description={catalogGuidance.description}
              action={catalogGuidance.showRefreshAction ? (
                <PermissionButton
                  permission={CONFIG_PERMISSION}
                  size="small"
                  icon={<ReloadOutlined />}
                  loading={refreshStarting === 'refresh'}
                  disabled={refreshAffordance.disabled}
                  onClick={() => void startResourceRefresh()}
                >
                  {INFRA_TERMS.refreshSources}
                </PermissionButton>
              ) : undefined}
            />
          ) : null}
        </>
      ) : (
```

（`PermissionButton` 转发全部 `ButtonProps`，`size="small"` 合法；`refreshStarting === 'refresh'` 与工具栏按钮 L1152 绑定值一致。）

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时在 LocatorHero 加回一行 `onExampleSelect` prop 解构 → contract `empty state is a guided hero` 变红 → 还原；临时把 `emptyCatalogGuidance` 的 `registeredSourceCount === 0` 分支返回 null → view 用例变红 → 还原；临时把 3e 改回带 `&& hasConfigPermission` → contract `empty catalog guidance` 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 456，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/LocatorHero.tsx infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): D10 Hero 删死示例词；D8 空目录引导分档（登记位置/首刷动作/范围归因），全用户可见"
```

---

### Task 16: W2 波次浏览器取证

**Files:**
- 无代码改动（取证任务）

前置环境（各占独立后台终端，铁律 §5.3；若 Task 9 的终端仍在跑可直接复用）：

```powershell
# 终端 A：宿主后端（若 7788 已在跑可跳过；探测：Invoke-RestMethod http://localhost:7788/quotehub/api/app/version）
cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn spring-boot:run
# 终端 B：console dev（5174，strictPort）
cd infrastructure-spring-boot-starter\console; npm run dev
```

- [ ] **Step 1: dispatch Browser subagent 取证**

URL：`http://localhost:5174/#/connections` 与 `http://localhost:5174/#/resource-locator`。每项至少两类证据（截图/DOM/console/network），帧序列优先于单张截图（PRODUCTIZATION §5：本机后台标签页不产帧，截图 15s 超时是环境限制非应用缺陷，需改用 MutationObserver/a11y 快照取证）。清单：

1. **D1（HTTP 401 路径）**：DevTools console 执行 `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'invalid-token' }, version: 0 }))` 后刷新连接中心——DOM 出现会话失效位（「门户会话已失效，数据接口与实时通道已暂停」），失效位内无任何按钮；列表错误 Alert 的「重新加载/刷新来源」均为禁用态。取证后还原有效 token 刷新页面确认恢复。
2. **D1（WS 1008 路径）**：上项失效态下观察 network WS 握手——握手被拒后 onclose code 1008 置位 `sessionExpired`，无 WS 重连风暴（network 中 WS 连接尝试不刷屏）。
3. **D2（断连细条）**：Network → Offline 后——DOM 出现常驻细条「实时推送已断开，操作不受影响，正在重连…」；恢复 Online 后细条消失。
4. **D2（JOB_STATUS 对齐）**：发起「刷新来源」进入 RUNNING 后 Offline 约 5s 再 Online——network 出现一次列表/目录重拉请求，进度面板最终到达终态而非永远 RUNNING；若任务在断连窗口内终态超窗，则出现「任务状态已不可考，列表已按最新数据刷新」info  toast 且进度面板复位（两分支取实际发生者记录）。
5. **D6**：声明环境限制（快照轮换需后端 publish 时序配合，冒烟环境难以确定性触发 SNAPSHOT_CHANGED）——以 Task 13 契约断言 + applyList 既有提示链路为证，不算 FAIL 也不算 PASS。
6. **D7**：资源中心搜索一个必然无匹配的关键词（如 `zzz-no-such-resource`）——CONTAINS（默认）空结果动作区无「切换为前缀匹配」按钮；切换匹配模式为「精确」再搜——动作区出现该按钮。
7. **D9**：结构筛选选择「结构一致」「待重新扫描结构」——network 中目录查询请求为 200（非 400），列表正常刷新；URL query `structure=` 参数值为合法后端枚举。
8. **D10/D8**：冒烟环境目录非空，Hero 分支不可达——声明环境限制，以 Task 15 契约 + view 单测为证；另在必然空结果的关键词搜索下确认空结果引导文案（`emptyResultGuidance`）渲染且无示例词 chip。

- [ ] **Step 2: 记录取证结论**

把每项 PASS/FAIL/环境限制 + 证据摘要（帧序列要点/DOM 片段/网络请求名）写入任务执行记录。任一 FAIL：回到对应 Task 修复后重新取证。

---

## 波次 W3：毛刺清偿 + 工程锁（M1-M12 + G1）

> G2（终态白名单 PARTIAL + 契约锁）已并入 Task 7 完成，本波不再重复。

### Task 17: 健康带真空源呈现 + 验证口径三分（M1 + M2）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionsView.ts`（`summarizeConnectionVerification` L314-338 之后插入 `connectionVerificationTally`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionHealthBand.tsx`（props L3-19、来源 Tag L29-31、验证 meter L33-37）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L876-879 memo、L2406-2408 健康带 props、L2434-2436 面板文案）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsView.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §2.3 M1/M2、§5 决策 9 对应行。M1：`sourceOk === sourceTotal` 在真空源（0===0）时渲染绿色「来源 0/0」——健康假象。M2：「已验证 X/Y」把 UNREACHABLE/AUTH_FAILED 等失败结论计入分子；口径改「可达 X · 失败 Y · 待验证 Z」三分。`summarizeConnectionVerification` 本体不动（connectionsView.test.ts L619-648 已直测），tally 在其上合成；页面侧 `verificationSummary` memo 的全部 5 处用处（L876/878/2406/2408/2435）均在本任务改动面内，改走后删除。

- [ ] **Step 1: 写失败测试**

1a. `connectionsView.test.ts` import 块加 `connectionVerificationTally`，文件末尾追加（fixture 复用本文件既有 `connection({...})` 构造器，见 L619-648 用例形态）：

```ts
test('verification tally keeps failures out of the reachable count', () => {
  const tally = connectionVerificationTally([
    connection({ connectionId: 'reachable', connectivityStatus: 'REACHABLE' }),
    connection({ connectionId: 'offline', connectivityStatus: 'UNREACHABLE' }),
    connection({ connectionId: 'auth', connectivityStatus: 'AUTH_FAILED' }),
    connection({
      connectionId: 'pending', parseStatus: 'SUCCESS',
      connectivityStatus: 'NOT_VERIFIED', allowedActions: ['VERIFY_CONNECTION'],
    }),
    connection({ connectionId: 'permission', connectivityStatus: 'PERMISSION_LIMITED' }),
  ]);
  assert.deepEqual(tally, { reachable: 1, failed: 2, pending: 2 });
});
```

1b. `connectionsPageContract.test.ts` 末尾追加：

```ts
test('health band counts reachability honestly instead of lumping failures into verified', () => {
  // M2：失败结论（UNREACHABLE/AUTH_FAILED）不计入可达分子，口径三分
  assert.match(source, /connectionVerificationTally/);
  assert.match(source, /可达 \{verificationTally\.reachable\} · 失败 \{verificationTally\.failed\} · 待验证 \{verificationTally\.pending\}/);
  assert.doesNotMatch(source, /已验证 \{verificationSummary\.verified\}/);
  assert.match(bandSource, /可达 \{props\.reachableCount\}/);
  assert.doesNotMatch(bandSource, /已验证/);
  // M1：真空源不渲染绿色 0/0
  assert.match(bandSource, /props\.sourceTotal === 0/);
  assert.match(bandSource, /未配置来源/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsView.test.ts; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL——`connectionVerificationTally is not a function`；contract 多条未命中。

- [ ] **Step 3: 实现**

3a. `connectionsView.ts` 在 `summarizeConnectionVerification`（L314-338）之后插入：

```ts
export interface ConnectionVerificationTally {
  reachable: number;
  failed: number;
  pending: number;
}

/**
 * 验证覆盖的三分口径：可达 / 失败 / 待验证。失败结论（UNREACHABLE/AUTH_FAILED）
 * 不计入「可达」分子——那是失败不是覆盖；权限受限/策略阻止/不支持/验证中等
 * 尚未得出可达结论的一律归「待验证」。
 */
export const connectionVerificationTally = (
  records: InfrastructureConnectionVO[],
): ConnectionVerificationTally => {
  const summary = summarizeConnectionVerification(records);
  const failed = summary.unreachable + summary.authFailed;
  return {
    reachable: summary.reachable,
    failed,
    pending: Math.max(0, records.length - summary.reachable - failed),
  };
};
```

3b. `ConnectionHealthBand.tsx` props（L7-9）：

```
  verifiedCount: number;
  totalCount: number;
  pendingCount: number;
```
→
```
  reachableCount: number;
  failedCount: number;
  totalCount: number;
  pendingCount: number;
```

percent（L24-26）：`props.verifiedCount` → `props.reachableCount`。

来源 Tag（L29-31）：

```
      <Tag color={!props.loaded ? 'default' : props.sourceOk === props.sourceTotal ? 'success' : 'warning'}>
        来源 {props.loaded ? `${props.sourceOk}/${props.sourceTotal}` : '-/-'}
      </Tag>
```
→
```
      <Tag color={!props.loaded || props.sourceTotal === 0 ? 'default' : props.sourceOk === props.sourceTotal ? 'success' : 'warning'}>
        {!props.loaded ? '来源 -/-' : props.sourceTotal === 0 ? '未配置来源' : `来源 ${props.sourceOk}/${props.sourceTotal}`}
      </Tag>
```

验证 meter（L33-37）：

```
      <Tooltip title={props.loaded ? `已验证 ${props.verifiedCount}/${props.totalCount}` : props.loadFailed ? '加载失败，请使用上方错误提示重新加载' : '正在加载'}>
        <span className="infra-connection-health-meter">
          验证 <Progress percent={props.loaded ? percent : 0} size="small" showInfo={false} /> {props.loaded ? `${props.verifiedCount}/${props.totalCount}` : '-/-'}
        </span>
      </Tooltip>
```
→
```
      <Tooltip title={props.loaded ? `可达 ${props.reachableCount} · 失败 ${props.failedCount} · 待验证 ${props.pendingCount}` : props.loadFailed ? '加载失败，请使用上方错误提示重新加载' : '正在加载'}>
        <span className="infra-connection-health-meter">
          验证 <Progress percent={props.loaded ? percent : 0} size="small" showInfo={false} /> {props.loaded ? `可达 ${props.reachableCount}/${props.totalCount}` : '-/-'}
        </span>
      </Tooltip>
```

3c. `ConnectionsPage.tsx` memo（L876-879）：

```
  const verificationSummary = useMemo(() => summarizeConnectionVerification(records), [records]);
  const verifyPercent = records.length
    ? Math.round((verificationSummary.verified / records.length) * 100)
    : 0;
```
→
```
  const verificationTally = useMemo(() => connectionVerificationTally(records), [records]);
  const verifyPercent = records.length
    ? Math.round((verificationTally.reachable / records.length) * 100)
    : 0;
```

健康带 props（L2406-2408）：

```
        verifiedCount={verificationSummary.verified}
        totalCount={records.length}
        pendingCount={verificationSummary.notVerified}
```
→
```
        reachableCount={verificationTally.reachable}
        failedCount={verificationTally.failed}
        totalCount={records.length}
        pendingCount={verificationTally.pending}
```

面板文案（L2434-2436）：

```
          <Typography.Text type="secondary">
            已验证 {verificationSummary.verified} / {records.length} · 待验证 {verificationSummary.notVerified}
          </Typography.Text>
```
→
```
          <Typography.Text type="secondary">
            可达 {verificationTally.reachable} · 失败 {verificationTally.failed} · 待验证 {verificationTally.pending}
          </Typography.Text>
```

connectionsView import 块（L181 `snapshotRotationNotice,` 同块）加 `connectionVerificationTally,`。`summarizeConnectionVerification` 页面侧不再使用——从 import 块删除（helper 本体与既有单测保留）。

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsView.test.ts; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 tally 的 failed 改回只算 `summary.unreachable` → view 用例变红 → 还原；临时把健康带来源 Tag 的 `props.sourceTotal === 0` 分支删掉 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 458，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/connectionsView.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionHealthBand.tsx infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsView.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): M1 真空源渲染「未配置来源」非绿色 0/0；M2 验证口径三分（可达/失败/待验证）"
```

---

### Task 18: reveal/copy 失败透出清洗后原因 + revealed 行 TTL 与立即隐藏（M3）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/api/apiError.ts`（末尾加 `isRawNetworkFailureMessage`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionSecretActions.ts`（顶部 import、`secretActionFailureText` helper、reveal catch L162-166、copy catch L201-204、return 块暴露 `hide`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L474 后加 `secretNowTick` state 与倒计时 effect、revealed 行 L2129-2131 区域）
- Create: `infrastructure-spring-boot-starter/console/tests/apiError.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionSecretActions.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §2.3 M3、§5 决策 9 M3 行。拦截器已把全部 HTTP 失败包成 `ApiError` 且 `message` 经过 `safeMessage` 清洗（敏感词/URL/换行/超长被过滤）——透出它就是「后端清洗后 safeMessage」；但 axios 网络层英文原文（`timeout of 15000ms exceeded`/`Network Error`）同样能通过 safeMessage（它不敏感），必须识别回落。`secretActionFailureText` 用鸭子类型判定（`name === 'ApiError'`）而非 `instanceof`，避免把 `request.ts`（axios/auth store，auth persist 顶层触 localStorage）拖进 node --test 的纯逻辑运行时。到期自动丢弃逻辑（timer 链路）不动，仅暴露手动 `hide`。

- [ ] **Step 1: 写失败测试**

1a. 新建 `tests/apiError.test.ts`：

```ts
import assert from 'node:assert/strict';
import test from 'node:test';
import { isRawNetworkFailureMessage } from '../src/api/apiError.ts';

test('raw axios network wording is flagged for replacement', () => {
  assert.equal(isRawNetworkFailureMessage('timeout of 15000ms exceeded'), true);
  assert.equal(isRawNetworkFailureMessage('Network Error'), true);
  assert.equal(isRawNetworkFailureMessage('只读凭据已过期，请重新验证'), false);
  assert.equal(isRawNetworkFailureMessage('请求未能完成（网络或服务异常），可重试'), false);
});
```

1b. `connectionSecretActions.test.ts` 末尾追加（harness 复用既有 `createFixture`/`secret`/`connection`）：

```ts
test('reveal failure surfaces the sanitized backend message', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.reject(
    Object.assign(new Error('只读凭据已过期，请重新验证'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['只读凭据已过期，请重新验证']);
});

test('reveal failure falls back for raw axios network wording', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.reject(
    Object.assign(new Error('timeout of 15000ms exceeded'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['敏感信息显示失败']);
});

test('copy failure surfaces the sanitized backend message', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0]?.reject(
    Object.assign(new Error('当前账号无复制权限'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['当前账号无复制权限']);
});

test('hide discards the revealed value and cancels its TTL timer immediately', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.resolve(secret('to-be-hidden'));
  await pending;
  assert.equal(fixture.getRevealed().ro_passwd?.value, 'to-be-hidden');
  fixture.actions.hide('ro_passwd');
  assert.equal(fixture.getRevealed().ro_passwd, undefined);
  assert.equal(fixture.scheduler.activeCount(), 0);
});
```

1c. `connectionsPageContract.test.ts` 头部常量区（L21-23 `bandSource` 之后）加：

```ts
const secretActionsSource = fs.readFileSync(
  new URL('../src/pages/connectionSecretActions.ts', import.meta.url),
  'utf8',
);
```

末尾追加：

```ts
test('secret reveal/copy failures surface sanitized reasons and revealed rows carry TTL plus manual hide', () => {
  // M3：失败透出后端清洗后 message（ApiError），网络原文回落固定文案
  assert.match(secretActionsSource, /secretActionFailureText\(error, '敏感信息显示失败'\)/);
  assert.match(secretActionsSource, /secretActionFailureText\(error, '连接信息复制失败'\)/);
  assert.match(secretActionsSource, /isRawNetworkFailureMessage/);
  // revealed 行：TTL 倒计时 + 立即隐藏
  assert.match(source, /secretActions\.hide\(field\)/);
  assert.match(source, /秒后自动隐藏/);
  assert.match(source, /立即隐藏/);
  assert.match(source, /remainingSeconds\(revealed\[field\]\.expiresAt, secretNowTick\)/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/apiError.test.ts; node --test tests/connectionSecretActions.test.ts; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL——`isRawNetworkFailureMessage is not a function`、`fixture.actions.hide is not a function`、contract 未命中。

- [ ] **Step 3: 实现**

3a. `apiError.ts` 末尾追加：

```ts
const RAW_NETWORK_MESSAGE_PATTERN = /^(timeout of \d+ms exceeded|Network Error|Failed to fetch|Load failed)$/i;

/**
 * axios 网络层英文原文（超时/断网）未经后端清洗却能通过 safeMessage（不含敏感词），
 * 不是面向用户的归因文案；命中时调用方必须替换为场景化中文文案。
 */
export const isRawNetworkFailureMessage = (message: string): boolean => (
  RAW_NETWORK_MESSAGE_PATTERN.test(message.trim())
);
```

3b. `connectionSecretActions.ts` 顶部（L4 `} from '../api/infrastructure';` 之后）加：

```ts
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import { isRawNetworkFailureMessage } from '../api/apiError.ts';
```

`isCurrentSecretRequest` 之后插入 helper：

```ts
/**
 * reveal/copy 失败文案：拦截器把全部 HTTP 失败包成 ApiError 且 message 已过 safeMessage
 * 清洗（敏感词/URL/换行被过滤），可直接透出；axios 网络层英文原文与非 ApiError
 * 一律回落固定文案。鸭子类型判定避免把 request.ts（axios/auth store）拖进测试运行时。
 */
export const secretActionFailureText = (error: unknown, fallback: string): string => {
  if (!error || typeof error !== 'object' || (error as { name?: unknown }).name !== 'ApiError') {
    return fallback;
  }
  const message = (error as { message?: unknown }).message;
  if (typeof message !== 'string' || !message.trim() || isRawNetworkFailureMessage(message)) {
    return fallback;
  }
  return message;
};
```

reveal 的 catch（L162-166）：

```
      } catch {
        if (requestIsCurrent(expectedGeneration, connectionId)) {
          dependencies.showError('敏感信息显示失败');
        }
      }
```
→
```
      } catch (error) {
        if (requestIsCurrent(expectedGeneration, connectionId)) {
          dependencies.showError(secretActionFailureText(error, '敏感信息显示失败'));
        }
      }
```

copy 的 catch（L201-204）同形改 `secretActionFailureText(error, '连接信息复制失败')`。

return 块暴露 `hide`（放在 `reveal` 方法之前）：

```ts
    hide(field: string) {
      discardRevealed(field);
    },
```

3c. `ConnectionsPage.tsx`：L474 `revealed` state 之后插入：

```ts
  // revealed 行 TTL 倒计时：有未隐藏的临时明文时每秒重算剩余秒数；无明文时定时器停摆。
  const [secretNowTick, setSecretNowTick] = useState(() => Date.now());
  useEffect(() => {
    if (!Object.keys(revealed).length) {
      return undefined;
    }
    const timer = window.setInterval(() => setSecretNowTick(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [revealed]);
```

revealed 行（L2129-2131）：

```
                        <Typography.Text code copyable={false}>
                          {revealed[field] ? revealed[field].value : MASKED_SECRET}
                        </Typography.Text>
```
→
```
                        <Typography.Text code copyable={false}>
                          {revealed[field] ? revealed[field].value : MASKED_SECRET}
                        </Typography.Text>
                        {revealed[field] ? (
                          <Typography.Text type="secondary" className="infrastructure-secret-ttl">
                            {Math.max(0, remainingSeconds(revealed[field].expiresAt, secretNowTick))} 秒后自动隐藏 ·
                            {' '}
                            <Button type="link" size="small" onClick={() => secretActions.hide(field)}>立即隐藏</Button>
                          </Typography.Text>
                        ) : null}
```

（`remainingSeconds` 已在页面作用域——L541 注入 deps 的同名函数；`Button` 已 import。）

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/apiError.test.ts; node --test tests/connectionSecretActions.test.ts; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 reveal catch 改回无参 `catch {` + 固定文案 → secretActions 两用例变红 → 还原；临时把 `hide` 从 return 块删掉 → hide 用例变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 462，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/api/apiError.ts infrastructure-spring-boot-starter/console/src/pages/connectionSecretActions.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/apiError.test.ts infrastructure-spring-boot-starter/console/tests/connectionSecretActions.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): M3 reveal/copy 失败透出后端清洗后原因；revealed 行加 TTL 倒计时与立即隐藏"
```

---

### Task 19: 探活弹窗回显目标身份 + 超时中文映射（M4）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionCapabilities.ts`（顶部 import、加 `redisProbeFailureText`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（探活 catch L1259-1260、Modal title L3330、info Alert L3341-3345 后插目标行）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionCapabilities.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §2.3 M4、§5 决策 9 M4 行。探活失败当前直出 `error.message`——超时场景是 axios 英文原文（`timeout of 15000ms exceeded` 能通过 safeMessage 清洗进入 ApiError.message）。弹窗不回显目标身份，多连接并排操作时无法确认探的是谁。标题回显 `displayName`、目标行补安全端点（`safeEndpointSummary` 既有清洗函数，L2100 已在用）。

- [ ] **Step 1: 写失败测试**

1a. `connectionCapabilities.test.ts` import 块加 `redisProbeFailureText`，末尾追加：

```ts
test('redis probe failure maps raw network wording to retryable Chinese text', () => {
  assert.equal(redisProbeFailureText(new Error('timeout of 15000ms exceeded')), '探活请求超时，可重试');
  assert.equal(redisProbeFailureText(new Error('Network Error')), '网络异常，探活未完成，可重试');
  assert.equal(redisProbeFailureText(new Error('只读凭据无权访问该 Key')), '只读凭据无权访问该 Key');
  assert.equal(redisProbeFailureText('not-an-error'), '网络异常，探活未完成，可重试');
});
```

1b. `connectionsPageContract.test.ts` 末尾追加：

```ts
test('redis probe modal names its target and speaks Chinese on timeout', () => {
  // M4：标题回显目标连接身份；超时/断网不再直出 axios 英文原文
  assert.match(source, /Redis Key 探活：\$\{probeTarget\.displayName\}/);
  assert.match(source, /目标连接：\{probeTarget\.displayName\}/);
  assert.match(source, /redisProbeFailureText\(error\)/);
  assert.doesNotMatch(source, /error instanceof Error \? error\.message : '探活请求失败'/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionCapabilities.test.ts; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL——`redisProbeFailureText is not a function`；contract 未命中。

- [ ] **Step 3: 实现**

3a. `connectionCapabilities.ts` 顶部加（与 resourceLocatorView.ts L13-14 同先例）：

```ts
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import { isRawNetworkFailureMessage } from '../api/apiError.ts';
```

`wsActionErrorPresentation`（Task 6 插入）之后插入：

```ts
const PROBE_TIMEOUT_MESSAGE_PATTERN = /^timeout of \d+ms exceeded$/i;

/**
 * 探活失败归因：后端清洗后的 message 直接透出；axios 网络层英文原文（超时/断网）
 * 不是面向用户的文案——超时与断网分档映射为可重试的中文。
 */
export const redisProbeFailureText = (error: unknown): string => {
  const message = error instanceof Error ? error.message.trim() : '';
  if (PROBE_TIMEOUT_MESSAGE_PATTERN.test(message)) {
    return '探活请求超时，可重试';
  }
  if (!message || isRawNetworkFailureMessage(message)) {
    return '网络异常，探活未完成，可重试';
  }
  return message;
};
```

3b. `ConnectionsPage.tsx` connectionCapabilities import 块加 `redisProbeFailureText,`。探活 catch（L1259-1260）：

```
    } catch (error) {
      const text = error instanceof Error ? error.message : '探活请求失败';
```
→
```
    } catch (error) {
      const text = redisProbeFailureText(error);
```

Modal title（L3330）：

```
        title="Redis Key 探活"
```
→
```
        title={probeTarget ? `Redis Key 探活：${probeTarget.displayName}` : 'Redis Key 探活'}
```

info Alert（L3341-3345）之后插入目标行：

```tsx
          {probeTarget ? (
            <Typography.Text type="secondary">
              目标连接：{probeTarget.displayName} · 端点 {safeEndpointSummary(probeTarget.endpointSummary) || '未知'}
            </Typography.Text>
          ) : null}
```

（`safeEndpointSummary` 已在页面 import 并于 L2100 使用。）

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionCapabilities.test.ts; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 catch 改回 `error instanceof Error ? error.message : '探活请求失败'` → contract 变红 → 还原；临时删掉 helper 的 timeout 分支 → capabilities 用例变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 464，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/connectionCapabilities.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionCapabilities.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): M4 探活弹窗回显目标 displayName/端点；超时与断网映射中文可重试文案"
```

---

### Task 20: 健康带刷新按钮 hint 四档归因（M5）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/connectionsView.ts`（`connectionVerificationTally` 之后插入 `connectionRefreshHint`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（L2413 refreshHint）
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsView.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §2.3 M5、§5 决策 9 M5 行。`refreshDisabled={!socketConnected || longJobActive}`（L2412，Task 11 后并入 `sessionExpired`）有两/三个禁用来源，hint 却只有「快照过期/正常」两档——禁用原因不可归因。hint 按状态合成四档，与 Task 11 的「实时通道正在连接」文案口径一致。

- [ ] **Step 1: 写失败测试**

1a. `connectionsView.test.ts` import 块加 `connectionRefreshHint`，末尾追加：

```ts
test('refresh hint attributes the disabled reason in four tiers', () => {
  assert.equal(
    connectionRefreshHint({ socketConnected: false, longJobActive: false, snapshotExpired: false }),
    '实时通道正在连接，恢复后才能刷新来源',
  );
  assert.equal(
    connectionRefreshHint({ socketConnected: true, longJobActive: true, snapshotExpired: false }),
    '已有基础设施任务正在执行，完成后才能刷新来源',
  );
  assert.equal(
    connectionRefreshHint({ socketConnected: true, longJobActive: false, snapshotExpired: true }),
    '快照已过期，刷新来源生成新快照',
  );
  assert.equal(
    connectionRefreshHint({ socketConnected: true, longJobActive: false, snapshotExpired: false }),
    '重新读取来源并发布新快照',
  );
});
```

1b. `connectionsPageContract.test.ts` 末尾追加：

```ts
test('health band refresh hint attributes the disabled reason in four tiers', () => {
  // M5：hint 按状态合成（通道/任务/快照过期/正常），不再只有两档
  assert.match(source, /connectionRefreshHint\(\{ socketConnected, longJobActive, snapshotExpired \}\)/);
  assert.doesNotMatch(source, /refreshHint=\{snapshotExpired \?/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsView.test.ts; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL——`connectionRefreshHint is not a function`；contract 未命中。

- [ ] **Step 3: 实现**

3a. `connectionsView.ts` 在 `connectionVerificationTally`（Task 17 插入）之后插入：

```ts
export interface ConnectionRefreshHintInput {
  socketConnected: boolean;
  longJobActive: boolean;
  snapshotExpired: boolean;
}

/**
 * 健康带「刷新来源」按钮的禁用归因。按钮始终可见，hint 必须说出当前真实的
 * 禁用原因——通道未连接 / 任务执行中 / 快照已过期 / 正常四档。
 */
export const connectionRefreshHint = (input: ConnectionRefreshHintInput): string => {
  if (!input.socketConnected) {
    return '实时通道正在连接，恢复后才能刷新来源';
  }
  if (input.longJobActive) {
    return '已有基础设施任务正在执行，完成后才能刷新来源';
  }
  if (input.snapshotExpired) {
    return '快照已过期，刷新来源生成新快照';
  }
  return '重新读取来源并发布新快照';
};
```

3b. `ConnectionsPage.tsx` connectionsView import 块加 `connectionRefreshHint,`；L2413：

```
        refreshHint={snapshotExpired ? '快照已过期，刷新来源生成新快照' : '重新读取来源并发布新快照'}
```
→
```
        refreshHint={connectionRefreshHint({ socketConnected, longJobActive, snapshotExpired })}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsView.test.ts; node --test tests/connectionsPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时把 L2413 改回两档三元 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 466，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/connectionsView.ts infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx infrastructure-spring-boot-starter/console/tests/connectionsView.test.ts infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): M5 健康带刷新按钮 hint 四档归因（通道/任务/快照过期/正常）"
```

---

### Task 21: 资源页 options 失败归因 + 列表错误统一重试 + 目录状态中文化 + noticeTiers 死代码（M6 + M7 + M8）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（L182 `hasConfigPermission` 删除、L235 区域加 `optionsErrorCode`、L260-269 loadOptions catch、L526-532 noticeTiers 删除、L95 import 删 `locatorNoticeTiers`、import 加 `catalogStatusLabel`、L679 目录状态列、L734 详情、L1181-1199 列表错误 Alert、L1201-1214 options Alert）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts`（L231-233 `catalogStatusLabel` 加未知档、L1103-1152 `locatorNoticeTiers` 及其类型删除）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts`（L36 import 删 `locatorNoticeTiers`、L543-583 三用例删除、`catalogStatusLabel` 新档用例）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

设计依据：spec §2.3 M6/M7/M8、§5 决策 9 对应行。M6：loadOptions 无参 catch 丢 `ApiError.domainCode`，options 失败位按 forbidden/其他分文案（forbidden 重试必败不渲染按钮，与决策 5 同纪律）；`noticeTiers` 计算后零消费（BACKLOG 5）——三处（页面计算、view 函数、view 测试）一并删除，契约锁防复活。M7：列表错误 Alert 统一带「重试」（重发 `loadResources(query)`），不再仅限 not-ready；forbidden 除外（权限类重试必败——这是对 spec M7「统一带重试」的显式裁决，与决策 5 forbidden 不渲染重试一致）。M8：目录状态列与详情接 `catalogStatusLabel`；helper 加未知档「未知状态：原始值」（章程 §2 新规），既有 `ACTIVE→目录已发现` 文案不动（L157 单测已锁定）。`hasConfigPermission`（L182）随 noticeTiers 删除后无用处，一并删；`useAuthStore` import 保留（Task 11 的 `sessionExpired` selector 仍在用）。

- [ ] **Step 1: 写失败测试**

1a. `resourceLocatorView.test.ts`：删除 L36 import 的 `locatorNoticeTiers,` 与 L543-583 三个用例（`tiers locator notices into critical/warning/info by severity`、`warns on production scope and folds info notices when error dominates`、`keeps the granularity hint quiet until nothing is wrong`）；在既有 `catalogStatusLabel('ACTIVE')` 用例（L157 区域）后追加：

```ts
test('catalog status label keeps unknown values explicit instead of silent passthrough', () => {
  assert.equal(catalogStatusLabel(null), '目录状态未知');
  assert.equal(catalogStatusLabel(undefined), '目录状态未知');
  assert.equal(catalogStatusLabel('SOME_FUTURE_STATUS'), '未知状态：SOME_FUTURE_STATUS');
});
```

1b. `resourceLocatorPageContract.test.ts` 末尾追加：

```ts
test('options failure attributes the cause and hides retry when forbidden', () => {
  // M6：catch 记录 domainCode 驱动分档文案；forbidden 重试必败不渲染按钮
  assert.match(source, /setOptionsErrorCode\(error instanceof ApiError \? error\.domainCode : undefined\)/);
  assert.match(source, /setOptionsErrorCode\(undefined\)/);
  assert.match(source, /optionsErrorPresentation\.kind === 'forbidden'/);
  assert.match(source, /当前账号无筛选选项加载权限/);
  // noticeTiers 死代码防复活（BACKLOG 5 勾销）
  assert.doesNotMatch(source, /locatorNoticeTiers/);
  assert.doesNotMatch(source, /noticeTiers/);
});

test('list error alert always offers retry except forbidden, and catalog status is localized', () => {
  // M7：统一带「重试」重发当前 query；not-ready 保留「前往连接中心」
  assert.match(source, /listError\.kind !== 'forbidden'/);
  assert.match(source, /void loadResources\(query\)/);
  assert.match(source, /前往连接中心/);
  assert.doesNotMatch(source, /action=\{listError\.kind === 'not-ready' \? \(/);
  // M8：列表列与详情都过 catalogStatusLabel，不直出英文枚举
  assert.match(source, /render: \(value: string \| null\) => catalogStatusLabel\(value\)/);
  assert.match(source, /catalogStatusLabel\(detail\.resource\.catalogStatus\)/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL——contract 多条未命中（view 用例此时仍绿，Step 3 后仍绿）。

- [ ] **Step 3: 实现**

3a. `resourceLocatorView.ts`：

`catalogStatusLabel`（L231-233）：

```
export const catalogStatusLabel = (status: string | null | undefined) => (
  status === 'ACTIVE' ? '目录已发现' : (status || '目录状态未知')
);
```
→
```
export const catalogStatusLabel = (status: string | null | undefined) => (
  status === 'ACTIVE' ? '目录已发现' : status ? `未知状态：${status}` : '目录状态未知'
);
```

删除 L1103-1152 整段（`LocatorNoticeKey`/`LocatorNoticeTiers`/`LocatorNoticeInput` 类型与 `locatorNoticeTiers` 函数），保留其后的 `RESOURCE_SCAN_STAGES`。

3b. `ResourceLocatorPage.tsx`：

- import 块删 `locatorNoticeTiers,`（L95），加 `catalogStatusLabel,`（放 `catalogOriginLabel,` 后）。
- 删 L182 `const hasConfigPermission = useAuthStore((state) => state.hasPermission(CONFIG_PERMISSION));`。
- L235 `optionsLoadFailed` state 后加 `const [optionsErrorCode, setOptionsErrorCode] = useState<string>();`。
- loadOptions（L260-269）：

```
  const loadOptions = useCallback(async () => {
    try {
      setOptions(await getInfrastructureResourceOptions());
      setOptionsLoaded(true);
      setOptionsLoadFailed(false);
    } catch {
      setOptionsLoaded(false);
      setOptionsLoadFailed(true);
    }
  }, []);
```
→
```
  const loadOptions = useCallback(async () => {
    try {
      setOptions(await getInfrastructureResourceOptions());
      setOptionsLoaded(true);
      setOptionsLoadFailed(false);
      setOptionsErrorCode(undefined);
    } catch (error) {
      setOptionsLoaded(false);
      setOptionsLoadFailed(true);
      setOptionsErrorCode(error instanceof ApiError ? error.domainCode : undefined);
    }
  }, []);
```

- 删 L526-532 `noticeTiers` 计算整段。
- 派生区（L1011 `catalogQueryBlocked` 附近）加 `const optionsErrorPresentation = errorPresentation(optionsErrorCode);`。
- 目录状态列（L679）：

```
    { title: '目录状态', dataIndex: 'catalogStatus', width: 130 },
```
→
```
    { title: '目录状态', dataIndex: 'catalogStatus', width: 130, render: (value: string | null) => catalogStatusLabel(value) },
```

- 详情（L734）：

```
          <Descriptions.Item label="目录状态">{detail.resource.catalogStatus}</Descriptions.Item>
```
→
```
          <Descriptions.Item label="目录状态">{catalogStatusLabel(detail.resource.catalogStatus)}</Descriptions.Item>
```

- 列表错误 Alert（L1181-1199）：

```
          action={listError.kind === 'not-ready' ? (
            <Button
              type="link"
              size="small"
              icon={<DatabaseOutlined />}
              onClick={() => navigate(CONNECTION_CENTER_PATH)}
            >
              前往连接中心
            </Button>
          ) : undefined}
```
→
```
          action={(
            <Space size={4}>
              {listError.kind !== 'forbidden' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<ReloadOutlined />}
                  onClick={() => void loadResources(query)}
                >
                  重试
                </Button>
              ) : null}
              {listError.kind === 'not-ready' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<DatabaseOutlined />}
                  onClick={() => navigate(CONNECTION_CENTER_PATH)}
                >
                  前往连接中心
                </Button>
              ) : null}
            </Space>
          )}
```

- options Alert（L1201-1214）：

```
          title="筛选选项加载失败"
          description="目录查询不受影响；恢复选项后可继续使用环境、产品等筛选。"
          action={(
            <Button size="small" onClick={() => void loadOptions()}>
              重试
            </Button>
          )}
```
→
```
          title="筛选选项加载失败"
          description={optionsErrorPresentation.kind === 'forbidden'
            ? '当前账号无筛选选项加载权限，请联系管理员授权；目录查询不受影响。'
            : '目录查询不受影响；恢复选项后可继续使用环境、产品等筛选。'}
          action={optionsErrorPresentation.kind === 'forbidden' ? undefined : (
            <Button size="small" onClick={() => void loadOptions()}>
              重试
            </Button>
          )}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时加回 `const noticeTiers = locatorNoticeTiers(...)` 任意一行引用 → contract `options failure` 用例变红 → 还原；临时把列表错误 action 改回仅 not-ready → contract `list error alert` 用例变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 466，fail 0（本任务净增 0：+3 新用例，-3 noticeTiers 用例）。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): M6 options 失败按码分档+noticeTiers 死代码清除；M7 列表错误统一重试；M8 目录状态中文化"
```

---

### Task 22: 取消终态「已取消」档 + QUEUED 关弹窗二次确认（M9 + M10）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts`（`SCAN_FAILURE_LABELS` L308 表内加 `JOB_CANCELLED` 档）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（closeRefreshModal L401-407）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts`
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

设计依据：spec §2.3 M9/M10、§5 决策 9 对应行。M9：CANCELLED 终态 `reasonCode=JOB_CANCELLED` 落 `scanFailurePresentation` 兜底「扫描失败」，与「已取消」标题自相矛盾（BACKLOG 2）——收录该码为「已取消」档，不再走兜底。M10：QUEUED 态关弹窗直接 RESET，后续事件被 reducer 双匹配守卫丢弃、A2 自动刷新链路断掉——二次确认明示「关闭不等于取消」，取 spec 裁决的前者方案。

- [ ] **Step 1: 写失败测试**

1a. `resourceLocatorView.test.ts` 末尾追加：

```ts
test('cancelled refresh jobs are labelled as cancelled, never as scan failures', () => {
  const presentation = scanFailurePresentation('JOB_CANCELLED');
  assert.ok(presentation);
  assert.equal(presentation.label, '已取消');
  assert.doesNotMatch(presentation.label, /失败/);
});
```

1b. `resourceLocatorPageContract.test.ts` 末尾追加：

```ts
test('queued refresh modal close asks for confirmation instead of silently dropping tracking', () => {
  // M10：QUEUED 关弹窗二次确认——RESET 后事件被丢弃、A2 自动刷新断链，必须明示
  assert.match(source, /if \(progress\.status === 'QUEUED'\) \{/);
  assert.match(source, /Modal\.confirm\(\{/);
  assert.match(source, /关闭不等于取消，任务将在后台继续/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL——`JOB_CANCELLED` 档不存在（label 为「扫描失败」）；contract 未命中。

- [ ] **Step 3: 实现**

3a. `resourceLocatorView.ts` `SCAN_FAILURE_LABELS`（L308 `{` 之后、`INVALID_REQUEST` 之前）插入：

```ts
  JOB_CANCELLED: {
    label: '已取消',
    hint: '任务已被取消，未完成的来源保留最近一次成功数据。',
  },
```

3b. `ResourceLocatorPage.tsx` closeRefreshModal（L401-407）：

```
  const closeRefreshModal = useCallback(() => {
    if (progress.status === 'RUNNING' || progress.status === 'STARTING') {
      return;
    }
    setRefreshModalOpen(false);
    dispatchProgress({ type: 'RESET' });
  }, [progress.status]);
```
→
```
  const closeRefreshModal = useCallback(() => {
    if (progress.status === 'RUNNING' || progress.status === 'STARTING') {
      return;
    }
    if (progress.status === 'QUEUED') {
      // QUEUED 关闭会 RESET 丢跟踪：后续事件被双匹配守卫丢弃、A2 自动刷新断链，
      // 必须二次确认并明示后果（关闭不等于取消）。
      Modal.confirm({
        title: '关闭进度弹窗？',
        content: '关闭不等于取消，任务将在后台继续；完成后本页目录不会自动刷新，重新查询或刷新页面即可看到结果。',
        okText: '关闭弹窗',
        cancelText: '继续等待',
        onOk: () => {
          setRefreshModalOpen(false);
          dispatchProgress({ type: 'RESET' });
        },
      });
      return;
    }
    setRefreshModalOpen(false);
    dispatchProgress({ type: 'RESET' });
  }, [progress.status]);
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorView.test.ts; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误。

- [ ] **Step 5: 元验证 + 全量回归**

临时删掉 `JOB_CANCELLED` 档 → view 用例变红 → 还原；临时删掉 QUEUED 分支 → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 468，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/resourceLocatorView.ts infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/resourceLocatorView.test.ts infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): M9 JOB_CANCELLED 收录「已取消」档；M10 QUEUED 关弹窗二次确认（关闭不等于取消）"
```

---

### Task 23: 进度 Modal 断连提示与取消禁用 + 抽屉刷新全局文案（M11 + M12）

**Files:**
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`（Modal children 顶部 L1434 后插断连 Alert、footer 取消按钮 L1416-1418、抽屉刷新按钮 L755-763）
- Test: `infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts`

设计依据：spec §2.3 M11/M12、§5 决策 9 对应行。M11：断连期进度冻在 RUNNING 无任何提示，取消按钮要等 15s WS 超时才报错——Modal 内接 `socketConnected` 显示「连接已断开，进度暂停更新」，取消按钮断连即时禁用 + Tooltip 归因。M12：抽屉「重新扫描关联来源」实际行为是全局 `RESOURCE_REFRESH`（scoped API 未接线，§9 YAGNI 维持），文案夸大；`loading={actionLoading === 'refresh'}` 绑的是永不赋值的 `'refresh'`（runRefresh 只调 startResourceRefresh，后者置 `refreshStarting`）——spinner 改绑 `refreshStarting === 'refresh'`（与工具栏按钮 L1152 同绑定）。

- [ ] **Step 1: 写失败契约断言**

`resourceLocatorPageContract.test.ts` 末尾追加：

```ts
test('refresh modal surfaces disconnect and disables cancel while offline', () => {
  // M11：断连期进度不再冻在 RUNNING 无提示；取消按钮断连即时禁用并归因
  assert.match(source, /连接已断开，进度暂停更新/);
  assert.match(source, /连接已断开，无法发送取消请求/);
  assert.doesNotMatch(source, /<Button icon=\{<StopOutlined \/>\} danger onClick/);
});

test('drawer refresh action is honest about its global scope and live spinner', () => {
  // M12：实际行为是全局 RESOURCE_REFRESH，文案不得暗示只扫关联来源；
  // spinner 绑 refreshStarting（startResourceRefresh 唯一置位点）
  assert.match(source, /\{INFRA_TERMS\.refreshSources\}（全局）/);
  assert.match(source, /loading=\{refreshStarting === 'refresh'\}/);
  assert.doesNotMatch(source, /重新扫描关联来源/);
  assert.doesNotMatch(source, /loading=\{actionLoading === 'refresh'\}/);
});
```

- [ ] **Step 2: 跑测试确认失败**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL——四处 match 未命中。

- [ ] **Step 3: 实现**

3a. Modal children 顶部（L1434 `destroyOnHidden` 与 `{progress.status === 'RUNNING' ...` 之间）插入：

```tsx
        {!socketConnected && ['RUNNING', 'STARTING', 'QUEUED'].includes(progress.status) ? (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 12 }}
            title="连接已断开，进度暂停更新"
            description="任务仍在后台执行；连接恢复后进度自动继续，完成结果以目录刷新为准。"
          />
        ) : null}
```

3b. footer 取消按钮（L1416-1418）：

```
          <Button icon={<StopOutlined />} danger onClick={() => void cancelResourceRefresh()}>
            取消任务
          </Button>
```
→
```
          <Tooltip title={socketConnected ? undefined : '连接已断开，无法发送取消请求'}>
            <span>
              <Button
                icon={<StopOutlined />}
                danger
                disabled={!socketConnected}
                onClick={() => void cancelResourceRefresh()}
              >
                取消任务
              </Button>
            </span>
          </Tooltip>
```

3c. 抽屉刷新按钮（L755-763）：

```
          <PermissionButton
            permission={CONFIG_PERMISSION}
            icon={<ReloadOutlined />}
            loading={actionLoading === 'refresh'}
            title="重新扫描该资源关联的来源，更新位置与结构指纹"
            onClick={() => void runRefresh()}
          >
            重新扫描关联来源
          </PermissionButton>
```
→
```
          <PermissionButton
            permission={CONFIG_PERMISSION}
            icon={<ReloadOutlined />}
            loading={refreshStarting === 'refresh'}
            title="刷新全部已登记来源，更新资源目录与结构指纹（全局操作，不限于当前资源）"
            onClick={() => void runRefresh()}
          >
            {INFRA_TERMS.refreshSources}（全局）
          </PermissionButton>
```

- [ ] **Step 4: 跑测试确认通过**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b`
Expected: 全绿；tsc 0 错误（`Tooltip` 已 import）。

- [ ] **Step 5: 元验证 + 全量回归**

临时把抽屉按钮改回「重新扫描关联来源」→ contract 变红 → 还原；临时删掉断连 Alert → contract 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 470，fail 0。

- [ ] **Step 6: Commit**

```powershell
git add infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx infrastructure-spring-boot-starter/console/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): M11 进度 Modal 断连提示+取消禁用归因；M12 抽屉刷新改「刷新来源（全局）」+spinner 绑 refreshStarting"
```

---

### Task 24: G1 B2 三处接线契约锁 + W3 波次浏览器取证

**Files:**
- Test: `infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts`

设计依据：spec §2.4 G1。纯函数 `snapshotRotationNotice`（connectionsView.ts L978）已有单测，但三处页面接线裸奔：`verifyStartSnapshotRef` 冻结（L1145）、`snapshotVersionRef` 镜像（L514 声明 + L593 applyList 唯一写入点）、终态 `.then` 提示与复位（L692-701）。任一断开，快照轮换知情提示静默失效。本任务只加契约锁，不改页面代码。

- [ ] **Step 1: 写契约锁（直接通过型）**

`connectionsPageContract.test.ts` 末尾追加：

```ts
test('B2 snapshot rotation wiring keeps its three page-side anchors connected', () => {
  // G1：verifyStartSnapshotRef 冻结、snapshotVersionRef 镜像、终态 .then 提示三处接线
  assert.match(source, /const verifyStartSnapshotRef = useRef\(''\)/);
  assert.match(source, /const snapshotVersionRef = useRef\(''\)/);
  // 镜像唯一写入点在 applyList
  assert.match(source, /snapshotVersionRef\.current = nextSnapshotVersion/);
  // VERIFY 启动时冻结当前快照版本
  assert.match(source, /verifyStartSnapshotRef\.current = snapshotVersionRef\.current/);
  // 终态 .then 里对比并提示后复位
  assert.match(source, /snapshotRotationNotice\(\s*verifyStartSnapshotRef\.current,\s*snapshotVersionRef\.current,?\s*\)/);
  assert.match(source, /verifyStartSnapshotRef\.current = ''/);
});
```

- [ ] **Step 2: 跑测试确认通过 + 元验证**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/connectionsPageContract.test.ts`
Expected: PASS（锁的是既有接线）。元验证：临时把 L700 的 `verifyStartSnapshotRef.current = '';` 注释掉 → 变红 → 还原。
Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 471，fail 0。

- [ ] **Step 3: Commit 契约锁**

```powershell
git add infrastructure-spring-boot-starter/console/tests/connectionsPageContract.test.ts
git commit -m "test(infra): G1 B2 快照轮换三处页面接线契约锁（冻结/镜像/终态提示）"
```

- [ ] **Step 4: dispatch Browser subagent 取证（W3 波末）**

环境同 Task 9/16（7788 + 5174）。清单：

1. **M2**：连接中心健康带悬停验证 meter——Tooltip 为「可达 X · 失败 Y · 待验证 Z」；展开「待验证」面板——文案同为三分口径，无「已验证 X/Y」旧形态。
2. **M3**：抽屉「临时显示」区 reveal 一个字段——明文行旁出现「N 秒后自动隐藏 · 立即隐藏」，N 逐秒递减；点「立即隐藏」→ 明文立即回到掩码。失败透出链路以 Task 18 单测为证（后端失败场景冒烟环境难确定性触发，声明环境限制）。
3. **M4**：行内打开探活弹窗——标题含目标 displayName，弹窗内「目标连接」行含端点。超时文案以 Task 19 单测为证（声明环境限制）。
4. **M5**：发起「刷新来源」使任务进入 RUNNING，悬停健康带刷新按钮——Tooltip「已有基础设施任务正在执行，完成后才能刷新来源」。
5. **M7**：Network → Offline 后触发列表重查（改关键词）——错误 Alert 带「重试」按钮；恢复 Online 点重试 → 列表恢复。
6. **M8**：资源列表「目录状态」列显示「目录已发现」中文，无 ACTIVE 裸枚举。
7. **M9/M10**：发起「刷新来源」后点「取消任务」——终态区出现「已取消」Tag 而非「扫描失败」；再发起一次，QUEUED 窗口内点 Modal 关闭（X）——出现二次确认「关闭不等于取消，任务将在后台继续」。（QUEUED 窗口极短可能难以命中——未命中时声明环境限制，以契约为证。）
8. **M11**：任务 RUNNING 中 Network → Offline——Modal 内出现「连接已断开，进度暂停更新」，「取消任务」按钮禁用且悬停有归因 Tooltip；恢复 Online。
9. **M12**：资源抽屉动作区——按钮文案「刷新来源（全局）」，点击后 spinner 转动。
10. **M1**：真空源（0 来源）冒烟环境不可达——声明环境限制，以 Task 17 契约 + 单测为证。

- [ ] **Step 5: 记录取证结论**

每项 PASS/FAIL/环境限制 + 证据摘要写入任务执行记录。任一 FAIL：回到对应 Task 修复后重新取证。

---

## W4 后端数据路径加固与收官（B3 + B10② + 文档 + 回归）

### Task 25: B3 验证写回路径（persist 无条件 + L1 put 代际驱逐 + 轮换失效）

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCache.java`（`put` L55-58、`updateVerification` L92-149）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCacheTest.java`

设计依据：spec §6.4 B3（BACKLOG 3 清偿）。两处根因：

1. `updateVerification` L145-148：只有 L1 命中（`updated.get()` 为 true）才 `persistVerification`——验证任务持**旧代际** snapshotVersion 完成（验证期间发生快照轮换）时，L1 里只有新代际条目，版本不匹配 → `updated=false` → **结论不落库**，静默丢失。`publish` 的 `carryOverVerification`（StoreImpl L142）只继承发布时点的结论，发布后完成的 late write 无人接管。
2. `put` L55-58：新代际落 L1 时不清旧代际条目——不同筛选条件的旧代际视图最长滞留一个 TTL（300s），其间既不再接收验证写回，又继续对外服务，跨代际不一致。

修复（严格按 spec §6.4）：`updateVerification` **persist 无条件**（mapper `updatePublishedRecordVerification` 按 connectionId 定位当前 PUBLISHED 行，XML L187-197，行不存在自然 no-op）；版本匹配时照常同步 L1；**代际不匹配退化：仅写 DB + `invalidateAll()`**（刚写入的是当前 PUBLISHED 代际的行，L1 持有的同连接视图绕过了这次写入，整体失效强制下次 list 从 DB 重建）。`put` 新代际落缓存即驱逐其他代际条目，L1 任一时刻只持单一代际。

关键既有测试冲突预警（必须先翻转再实现）：`liveVerificationUpdatesL1AndDurableVerificationFacts`（CacheTest L265-308）末尾断言 missing-id 不持久化（`times(2)`）——这正是 B3 要改的行为，本任务把它翻转为 `times(3)` 并补「不触发失效」断言。

- [ ] **Step 1: 翻转既有断言 + 写两个失败测试**

① `InfrastructureConnectionSnapshotCacheTest.java` 中 `liveVerificationUpdatesL1AndDurableVerificationFacts` 的尾部（L299-308）：

原：

```java
        doThrow(new IllegalStateException("synthetic durable failure"))
                .when(store).updateVerification("verify-id", result);
        assertTrue(cache.updateVerification(
                "snapshot-live", "verify-id", result, NOW.plusSeconds(2)));

        assertFalse(cache.updateVerification(
                "snapshot-live", "missing-id", result, NOW.plusSeconds(2)));
        verify(store, times(2)).updateVerification(
                anyString(), any(ConnectionVerificationResult.class));
    }
```

改为：

```java
        doThrow(new IllegalStateException("synthetic durable failure"))
                .when(store).updateVerification("verify-id", result);
        assertTrue(cache.updateVerification(
                "snapshot-live", "verify-id", result, NOW.plusSeconds(2)));

        // B3: 记录不在 L1 视图也必须落库——持久化不再以 L1 命中为前提；
        // DB 端按 connectionId 定位 PUBLISHED 行，行不存在时自然 no-op
        assertFalse(cache.updateVerification(
                "snapshot-live", "missing-id", result, NOW.plusSeconds(2)));
        verify(store, times(3)).updateVerification(
                anyString(), any(ConnectionVerificationResult.class));
        // 版本匹配的未命中不触发整缓存失效（同代际视图不含该连接不算过期）
        assertTrue(cache.get(key, NOW.plusSeconds(2)).isPresent());
    }
```

② 同文件 `private void assertNotBlank(Class<?> type, String fieldName)`（L310）之前插入两个新测试 + 一个 helper：

```java
    @Test
    void putEvictsEntriesFromOtherGenerations() {
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        DiscoveryKey alpha = emptyKey("gen-alpha");
        DiscoveryKey beta = emptyKey("gen-beta");
        cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v1",
                NOW.plusSeconds(60)));

        cache.put(beta, versionedSnapshot("connection-b", "snapshot-v2",
                NOW.plusSeconds(60)));

        // B3: 新代际落 L1 即驱逐旧代际——旧代际视图不能滞留到 TTL
        assertFalse(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
        assertFalse(cache.findSnapshot("snapshot-v1", NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.findSnapshot("snapshot-v2", NOW.plusSeconds(1)).isPresent());
        // 同代际 put 不误伤其他 key
        cache.put(alpha, versionedSnapshot("connection-a", "snapshot-v2",
                NOW.plusSeconds(60)));
        assertTrue(cache.get(alpha, NOW.plusSeconds(1)).isPresent());
        assertTrue(cache.get(beta, NOW.plusSeconds(1)).isPresent());
    }

    @Test
    void verificationPersistsAndInvalidatesL1WhenGenerationRotated() {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        InfrastructureConnectionSnapshotCache cache =
                new InfrastructureConnectionSnapshotCache(store);
        DiscoveryKey key = emptyKey("rotated-generation");
        cache.put(key, versionedSnapshot("verify-id", "snapshot-new",
                NOW.plusSeconds(60)));
        ConnectionVerificationResult result = new ConnectionVerificationResult(
                "SUCCESS", null, NOW, 12L, "Synthetic verification detail", true);

        // 验证任务持旧代际版本号完成：L1 代际不匹配，结论仍必须落库
        assertFalse(cache.updateVerification(
                "snapshot-old", "verify-id", result, NOW.plusSeconds(1)));
        verify(store).updateVerification("verify-id", result);
        // L1 视图绕过了这次 DB 写入，整体失效强制下次 list 从 DB 重建
        assertFalse(cache.get(key, NOW.plusSeconds(1)).isPresent());
    }

    private CachedSnapshot versionedSnapshot(
            String connectionId, String snapshotVersion, Instant expiresAt) {
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(masked(connectionId, Collections.emptyMap())),
                null, Collections.emptyList(), expiresAt, false, snapshotVersion,
                NOW, NOW, Collections.emptyList());
        return new CachedSnapshot(
                list, Collections.singletonMap(connectionId, source(connectionId)),
                expiresAt);
    }
```

- [ ] **Step 2: 跑测试确认红**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureConnectionSnapshotCacheTest`
Expected: 3 处失败——翻转后的 `times(3)`（实际 2 次）+ `putEvictsEntriesFromOtherGenerations`（旧代际未被驱逐）+ `verificationPersistsAndInvalidatesL1WhenGenerationRotated`（store 零调用、L1 未失效）。

- [ ] **Step 3: 实现（三处精确修改）**

① `InfrastructureConnectionSnapshotCache.java` `put`（L55-58），原：

```java
    void put(DiscoveryKey key, CachedSnapshot snapshot) {
        snapshots.put(key, new CachedSnapshot(
                snapshot.getList(), snapshot.getLocators(), snapshot.getExpiresAt()));
    }
```

改为：

```java
    void put(DiscoveryKey key, CachedSnapshot snapshot) {
        CachedSnapshot copy = new CachedSnapshot(
                snapshot.getList(), snapshot.getLocators(), snapshot.getExpiresAt());
        // B3: 新代际落 L1 即驱逐其他代际条目——publish 后不同筛选条件下的旧代际
        // 视图不能滞留到 TTL（最长 300s）：旧代际条目不再接收验证写回，
        // 继续服务就是跨代际不一致。L1 任一时刻只持单一代际。
        String generation = copy.getList().getSnapshotVersion();
        snapshots.entrySet().removeIf(entry -> !Objects.equals(
                generation, entry.getValue().getList().getSnapshotVersion()));
        snapshots.put(key, copy);
    }
```

（`Objects` 已在 L17 import，无需新增。publish 失败降级路径 L534 的 `put` 写入的是 DB 当前 PUBLISHED 代际，驱逐语义同样正确。）

② `updateVerification` 的声明区与版本匹配点（L100-108），原：

```java
        AtomicBoolean updated = new AtomicBoolean();
        for (DiscoveryKey key : new ArrayList<>(snapshots.keySet())) {
            snapshots.computeIfPresent(key, (ignored, snapshot) -> {
                if (!snapshot.getExpiresAt().isAfter(now)) {
                    return null;
                }
                if (!snapshotVersion.equals(snapshot.getList().getSnapshotVersion())) {
                    return snapshot;
                }
```

改为：

```java
        AtomicBoolean updated = new AtomicBoolean();
        AtomicBoolean generationPresent = new AtomicBoolean();
        for (DiscoveryKey key : new ArrayList<>(snapshots.keySet())) {
            snapshots.computeIfPresent(key, (ignored, snapshot) -> {
                if (!snapshot.getExpiresAt().isAfter(now)) {
                    return null;
                }
                if (!snapshotVersion.equals(snapshot.getList().getSnapshotVersion())) {
                    return snapshot;
                }
                generationPresent.set(true);
```

③ `updateVerification` 尾部（L145-149），原：

```java
        if (updated.get()) {
            persistVerification(connectionId, result);
        }
        return updated.get();
    }
```

改为：

```java
        // B3: 持久化不再以 L1 命中为前提——验证结论是连接的属性而非快照的属性；
        // mapper 按 connectionId 定位当前 PUBLISHED 行，行不存在时自然 no-op。
        persistVerification(connectionId, result);
        if (!updated.get() && !generationPresent.get()) {
            // 代际不匹配（快照轮换或 L1 已空）：刚写入的是当前 PUBLISHED 代际的行，
            // L1 持有的同连接视图绕过了这次写入，整体失效强制下次从 DB 重建。
            invalidateAll();
        }
        return updated.get();
    }
```

- [ ] **Step 4: 跑测试确认绿 + 元验证**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureConnectionSnapshotCacheTest`
Expected: 全绿。元验证两处：① 临时注释 `invalidateAll();` → `verificationPersistsAndInvalidatesL1WhenGenerationRotated` 变红 → 还原；② 临时把 `put` 里的 `removeIf` 块注释 → `putEvictsEntriesFromOtherGenerations` 变红 → 还原。

- [ ] **Step 5: 全量后端 + Commit**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: `BUILD SUCCESS`，Tests run 总数 ≥ 2320（floor 链 2318 + 本任务 2 个新用例；既有用例翻折不增减），0 失败。

```powershell
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCache.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/core/InfrastructureConnectionSnapshotCacheTest.java
git commit -m "fix(infra): B3 验证结论持久化不再以 L1 命中为前提，L1 put 驱逐旧代际视图"
```

---

### Task 26: B10② 通配刷新阶段二 per-source 容错（单源爆炸记 FAILED 继续）

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java`（`refreshAllScopes` 阶段二 L888-898）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImplTest.java`

设计依据：spec §6.6 B10②（BACKLOG 10② 清偿）。`scanAndReconcile` 对 reconcile 失败会**重抛 RuntimeException**（ScanCoordinator L109-114），而 `refreshAllScopes` 阶段二 L888 的调用**无 try/catch**——单源爆炸沿 `runResourceRefresh` 外层 catch（ConnectionCoordinator L369-382）把整批标 FAILED，已成功来源的目录成果被「任务失败」叙事掩盖（违反文案诚实章程）。修复与阶段一发现的 per-scope 容错（L809-815）同一惯例：捕获 RuntimeException → 记该源 FAILED（`InfrastructureCatalogException` 保留其 errorCode，其余 `INTERNAL_ERROR`）→ 发 `SCAN_SOURCE/FAILED` 进度事件 → 继续下一源。终态聚合（L927-936）既有：有失败有成功 → `PARTIAL` + `SOURCE_PARTIAL`；全失败 → `FAILED` + 首失败码；全成功 → `SUCCESS`——不需改动。任务级映射 `finishResourceRefresh`（ConnectionCoordinator L408-411，`PARTIAL` → `SOURCE_PARTIAL`）与前端 PARTIAL 呈现（Task 7）均为既有链路，本任务只动后端调用点。

- [ ] **Step 1: 写两个失败测试**

`InfrastructureResourceLocatorServiceImplTest.java` 中 `@Test
    void refreshWildcardHonorsCancellationDuringDiscovery()`（L2761-2762）之前插入：

```java
    @Test
    void refreshWildcardRecordsScanExceptionAsFailedSourceAndContinues() {
        InfrastructureAllowedLocation nacosAllowed = dynamicNacosAllowedLocation();
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource nacosSource = dynamicNacosSource(
                nacosAllowed, "mysql_demo_conn.properties");
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Arrays.asList(aliyunAllowed, nacosAllowed));
        when(providerRegistry.require(InfrastructureProviderType.NACOS))
                .thenReturn(provider);
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(provider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(nacosSource), NOW));
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        // B10②: 单源扫描/对账爆炸（如 reconcile 写库失败）不再中止整批——
        // 记该源 FAILED 并继续后续来源
        when(coordinator.scanAndReconcile(eq(nacosSource), anySet(), any()))
                .thenThrow(new IllegalStateException("reconcile boom"));
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenReturn(InfrastructureScanBatch.success(
                        Collections.emptyList(), NOW, 10L));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("PARTIAL", result.getStatus());
        assertEquals(2, result.getSourceCount());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                result.getErrorCode());
        // refreshSources 排序后 qa/NACOS 在前、uat/ALIYUN 在后
        assertEquals(5, events.size());
        assertProgress(events.get(0), "DISCOVER_SOURCES", "COMPLETED",
                0, 2, null, null);
        assertProgress(events.get(1), "SCAN_SOURCE", "RUNNING",
                0, 2, nacosSource.getSourceKey(), null);
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                1, 2, nacosSource.getSourceKey(), "INTERNAL_ERROR");
        assertProgress(events.get(3), "SCAN_SOURCE", "RUNNING",
                1, 2, aliyunSource.getSourceKey(), null);
        assertProgress(events.get(4), "SCAN_SOURCE", "COMPLETED",
                2, 2, aliyunSource.getSourceKey(), null);
    }

    @Test
    void refreshWildcardPreservesCatalogErrorCodeWhenSingleSourceScanThrows() {
        InfrastructureAllowedLocation aliyunAllowed = refreshAllowed(
                InfrastructureProviderType.ALIYUN, "uat",
                InfrastructureProductType.ROCKETMQ, "rocket-a", "instance-a",
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC);
        InfrastructureSource aliyunSource = trustedSource(aliyunAllowed);
        when(policy.allowedCatalogScope(eq(BOTH),
                eq(InfrastructureCatalogAction.REFRESH), anySet()))
                .thenReturn(Collections.singletonList(aliyunAllowed));
        when(providerRegistry.require(InfrastructureProviderType.ALIYUN))
                .thenReturn(secondaryProvider);
        when(secondaryProvider.discoverSources(any(InfrastructureScanScope.class)))
                .thenReturn(InfrastructureSourceDiscovery.success(
                        Collections.singletonList(aliyunSource), NOW));
        // CatalogException 的 errorCode 保留进 FAILED 事件与终态聚合（全失败 → FAILED + 首失败码）
        when(coordinator.scanAndReconcile(eq(aliyunSource), anySet(), any()))
                .thenThrow(new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_BUSY));

        List<InfrastructureResourceRefreshProgress> events = new ArrayList<>();
        InfrastructureResourceRefreshVO result = service.refresh(
                new InfrastructureResourceRefreshRequest(), BOTH,
                events::add, () -> false);

        assertEquals("FAILED", result.getStatus());
        assertEquals(1, result.getSourceCount());
        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY,
                result.getErrorCode());
        assertEquals(3, events.size());
        assertProgress(events.get(2), "SCAN_SOURCE", "FAILED",
                1, 1, aliyunSource.getSourceKey(), "SOURCE_BUSY");
    }
```

- [ ] **Step 2: 跑测试确认红**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureResourceLocatorServiceImplTest#refreshWildcardRecordsScanExceptionAsFailedSourceAndContinues+refreshWildcardPreservesCatalogErrorCodeWhenSingleSourceScanThrows`
Expected: 两测试均失败——异常沿 `service.refresh` 抛出（`IllegalStateException: reconcile boom` / `InfrastructureCatalogException`），而非返回聚合终态。

- [ ] **Step 3: 实现（阶段二调用点包 per-source 容错）**

`InfrastructureResourceLocatorServiceImpl.java` L888-898，原：

```java
            InfrastructureScanBatch batch = coordinator.scanAndReconcile(
                    source, resourceTypes,
                    scanProgress -> observer.accept(
                            new InfrastructureResourceRefreshProgress(
                                    scanProgress.getStage(),
                                    scanProgress.getStatus(),
                                    completedSources, total,
                                    source.getSourceKey(),
                                    sourceDisplayName, null, null,
                                    scanProgress.getProcessedResources(),
                                    scanProgress.getTotalResources())));
```

改为：

```java
            InfrastructureScanBatch batch;
            try {
                batch = coordinator.scanAndReconcile(
                        source, resourceTypes,
                        scanProgress -> observer.accept(
                                new InfrastructureResourceRefreshProgress(
                                        scanProgress.getStage(),
                                        scanProgress.getStatus(),
                                        completedSources, total,
                                        source.getSourceKey(),
                                        sourceDisplayName, null, null,
                                        scanProgress.getProcessedResources(),
                                        scanProgress.getTotalResources())));
            } catch (RuntimeException exception) {
                // B10②: 单源扫描/对账爆炸不拖垮整批通配刷新——记该源 FAILED 并继续，
                // 与阶段一发现的 per-scope 容错同一惯例；CatalogException 保留其 errorCode。
                // 取消语义不受影响：取消检查在循环顶部，下轮迭代照常生效。
                failedCount++;
                InfrastructureCatalogErrorCode failureCode =
                        exception instanceof InfrastructureCatalogException
                                && ((InfrastructureCatalogException) exception)
                                .getErrorCode() != null
                                ? ((InfrastructureCatalogException) exception).getErrorCode()
                                : InfrastructureCatalogErrorCode.INTERNAL_ERROR;
                if (firstFailure == null) {
                    firstFailure = failureCode;
                }
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "FAILED", completedSources + 1,
                        total, source.getSourceKey(), sourceDisplayName,
                        failureCode.name(),
                        (completedSources + 1) + "/" + total
                                + " sources processed"));
                continue;
            }
```

（`InfrastructureCatalogException` 已在同包/同文件使用——L805 的 catch 即为佐证，无需新增 import。）

- [ ] **Step 4: 跑测试确认绿 + 元验证**

Run: `cd infrastructure-spring-boot-starter; mvn -o -q test -Dtest=InfrastructureResourceLocatorServiceImplTest`
Expected: 全绿（含既有通配刷新用例——`refreshWildcardRecordsDiscoveryFailureAsSyntheticFailedSource` 等形态不变）。元验证：临时把 try/catch 摘回直接调用 → 两个新测试变红 → 还原。

- [ ] **Step 5: 全量后端 + Commit**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: `BUILD SUCCESS`，Tests run 总数 ≥ 2322，0 失败。

```powershell
git add infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImpl.java infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/catalog/InfrastructureResourceLocatorServiceImplTest.java
git commit -m "fix(infra): B10② 通配刷新单源扫描爆炸记 FAILED 继续，不再中止整批"
```

---

### Task 27: 文档同步（README WS 协议登记 + BACKLOG 勾销 1/2/3/5/7/10②/11）

**Files:**
- Modify: `infrastructure-spring-boot-starter/README.md`（L300-305）
- Modify: `infrastructure-spring-boot-starter/docs/BACKLOG.md`（条目 1/2/3/5/7/10/11）

设计依据：spec §7.3 提交纪律（BACKLOG 1/2/5/7/11/3/10② 清偿后勾销，14 保留登记）+ 决策 8（协议面变更登记）。`AGENTS.md` 无 WS action/错误码清单节（仅接入步骤与故障表提及 WS），**无需改动**——不要去找不存在的位置。勾销方式：保留条目原文（历史价值），在标题行正下方插入一行状态引用。

- [ ] **Step 1: README WS 协议两处**

① README.md L300-301，原：

```
- action 五枚：`REFRESH`（view 或 config）/ `VERIFY`、`EXPORT_PREFLIGHT`（config）/
  `RESOURCE_REFRESH`（resource-locator view+config）/ `CANCEL_JOB`（view 或 config）
```

改为：

```
- action 六枚：`REFRESH`（view 或 config）/ `VERIFY`、`EXPORT_PREFLIGHT`（config）/
  `RESOURCE_REFRESH`（resource-locator view+config）/ `CANCEL_JOB`（view 或 config）/
  `JOB_STATUS`（连接中心或资源中心任一 view；按 jobId 回查任务当前状态，断连恢复对齐用）
```

② README.md L304-305，原：

```
- 错误码：`REQUEST_ID_REQUIRED` / `ACTION_REQUIRED` / `SESSION_INVALID` /
  `PERMISSION_DENIED` / `ACTION_UNSUPPORTED` / `INFRA_REQUEST_FAILED`
```

改为：

```
- 错误码：`REQUEST_ID_REQUIRED` / `ACTION_REQUIRED` / `SESSION_INVALID` /
  `PERMISSION_DENIED` / `ACTION_UNSUPPORTED` / `INFRA_REQUEST_FAILED` / `JOB_NOT_FOUND`
```

- [ ] **Step 2: BACKLOG 七处勾销**

`docs/BACKLOG.md`，逐条在标题行正下方插入状态行（条目原文一字不动）：

① 条目 1 标题 `### 1. P2 搜索 XHR 15s 超时后显示空态引导而非错误提示（假空态，中危）` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮体验拉满）：L3 治本——后端 Advice 补 Spring MVC 绑定异常（plan Task 1）+ 前端 `ApiError` 无 domainCode 兜底 `REQUEST_FAILED` 错误位（plan Task 2），失败不再借空态兜底。
```

② 条目 2 标题 `### 2. P3 CANCELLED 终态 reasonCode 标签误显「扫描失败」` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮）：`SCAN_FAILURE_LABELS` 新增 `JOB_CANCELLED`「已取消」档（plan Task 22）。
```

③ 条目 3 标题 `### 3. P3 缓存闸门窗口（ux-polish Task 6）` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮）：B3——验证结论持久化不再以 L1 命中为前提，L1 put 新代际即驱逐旧代际视图（plan Task 25）；单行交错残余窗口的可接受声明维持。
```

④ 条目 5 标题 `### 5. P3 options 失败信息丢失（ux-polish Task 4）` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮）：`loadOptions` catch 记 `domainCode` 分档呈现 + `noticeTiers` 死代码三处删除（plan Task 21）。
```

⑤ 条目 7 标题 `### 7. P3 表元数据请求守卫缺口（ux-polish Task 8）` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮）：D11——`loadTableMetadata` request-id 守卫 + 错误位消费 `tableMetadataErrorCode`（forbidden 不渲染重试）+ 重试 guard 修正（plan Task 4）。
```

⑥ 条目 10 标题 `### 10. P3 通配刷新三记录项（ux-polish Task 14）` 后插入（**仅②勾销，①③维持**）：

```
> 🔶 ②已清偿（2026-08-10 第五轮）：阶段二 `scanAndReconcile` 单源 RuntimeException 记该源 FAILED 继续（plan Task 26）；①③ 维持既定决策（不主动处理 / 不做大重构）。
```

⑦ 条目 11 标题 `### 11. P3 B2 测试锁定缺口（ux-polish 终审发现）` 后插入：

```
> ✅ 已清偿（2026-08-10 第五轮）：G1——B2 三处页面接线契约锁落地（plan Task 24）。
```

条目 4/6/8/9/12/13/14 与接入待办 A/B **不动**（14 按 spec 保留登记）。

- [ ] **Step 3: Commit**

```powershell
git add infrastructure-spring-boot-starter/README.md infrastructure-spring-boot-starter/docs/BACKLOG.md
git commit -m "docs(infra): README WS 协议登记 JOB_STATUS/JOB_NOT_FOUND + BACKLOG 勾销 1/2/3/5/7/10②/11"
```

---

### Task 28: 全量回归 + W4 波末取证 + 最终验证矩阵

**Files:**
- 无代码改动（验证任务）

- [ ] **Step 1: 后端全量回归**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test`
Expected: `BUILD SUCCESS`，Tests run 总数 ≥ 2322，0 失败。记录实际总数。

- [ ] **Step 2: console 全量回归 + 构建**

Run: `cd infrastructure-spring-boot-starter/console; node --test tests/*.test.ts`
Expected: pass ≥ 471，fail 0。记录实际数。
Run: `cd infrastructure-spring-boot-starter/console; npm run build`
Expected: vite build 成功（产物 bundle 级校验，捕捉 import/语法断裂）。

- [ ] **Step 3: dispatch Browser subagent 取证（W4 波末，主路径回归）**

环境同 Task 9/16/24（7788 + 5174）。B3/B10② 是后端数据路径加固，本波取证聚焦「既有主路径未被破坏」；两个修复的确定性故障场景冒烟环境不可构造，以后端测试为证并声明环境限制。清单：

1. **连接中心主路径**：列表加载完成（记录渲染 + 健康带三分口径），无 console 红色报错。
2. **刷新来源回归（B10②）**：发起「刷新来源」跑至 COMPLETED，列表自动重拉——既有通配路径未破坏。单源 reconcile 爆炸容错场景以 Task 26 两个单测为证（冒烟环境 nacos 来源无法确定性制造 reconcile 写库爆炸，声明环境限制）。
3. **只读验证回归（B3）**：发起「只读验证」跑至 COMPLETED，完成后列表重拉、验证结论即时可见——既有 L1 命中路径未破坏。快照轮换窗口的 late-write 落库以 Task 25 单测为证（验证任务秒级完成，轮换窗口在冒烟环境不可确定性命中，声明环境限制）。
4. **资源中心主路径**：搜索 → 详情抽屉 → 结构筛选（200 非 400）全链路无报错。
5. **WS 通道**：页面加载后 WS 握手成功（101），无重连风暴。

每项 PASS/FAIL/环境限制 + 证据摘要写入任务执行记录。任一 FAIL：回到对应 Task 修复后重新取证。

- [ ] **Step 4: 最终验证矩阵（对照 spec 断点总账逐项核销）**

产出一张矩阵表写入任务执行记录，四列：`断点 | 清偿 Task | 证据（测试名/取证项） | 状态`。覆盖 spec §2 全部条目：L1-L4、D1-D11、M1-M12、G1-G2、B3、B10②。任一条目标不到「清偿 Task + 证据」即视为未清偿，必须停下修复——不允许带缺口收尾。BACKLOG 维持项（4/10①③/13/14/A/B）在矩阵末尾单独列出并标注「既定决策维持」。

- [ ] **Step 5: 确认工作树干净 + commit 清单**

Run: `git status --short`
Expected: 无未提交改动（本轮全部产出均已入 commit）。
Run: `git log --oneline <Task 0 Step 0 记录的基线 commit>..HEAD`
Expected: 输出本轮全部 commit，逐条对应 Task 1-28（取证/验证类 Task 无 commit 属正常）。把清单写入任务执行记录。

---
