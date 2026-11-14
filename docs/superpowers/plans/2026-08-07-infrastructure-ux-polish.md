# 基础设施 UX 打磨（第四轮）实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 消除三波次验收发现的 13 项体验缺陷（信任断点 / 状态反馈断裂 / 术语漂移 / 键盘承诺未兑现），规格见 `docs/superpowers/specs/2026-08-07-infrastructure-ux-polish-design.md`。

**Architecture:** 前端为主（React 19 + TS + antd 6，`frontend/src/pages/infrastructure/`），仅 Task 6 涉及后端（快照 publish 继承验证状态）。纯逻辑进 view helper（可单测），页面只做接线；组件接线用 fs 源码契约测试（项目既有 PageContract 惯例）。

**Tech Stack:** 前端 node:test（`cd frontend; node --test tests/*.test.ts`，必须 glob）+ `npx tsc -b`；后端 Spring Boot + MyBatis XML（`cd backend; mvn -o test` 离线）。

**关键约定（全任务通用）：**
- PowerShell 命令分隔用 `;` 不用 `&&`
- 契约测试断言绑定 helper 名 / 结构，不绑长字面文案（防退化、容许文案微调）
- commit 信息沿用三波次风格：`feat(infra): ...` / `fix(infra): ...` / `test(infra): ...`
- 前端基线 **412 pass**，后端基线 **2302 pass**；每个任务完成后对应测试套件必须全绿

---

### Task 0: 基线验证

**Files:** 无改动

- [ ] **Step 1: 前端基线**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: `# pass 412` / `# fail 0`

- [ ] **Step 2: 后端基线（后台跑，约 6-10 分钟）**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn -o test 2>&1 | Select-String -Pattern 'Tests run:.*Failures|BUILD' | Select-Object -Last 5`
Expected: `Tests run: 2302, Failures: 0, Errors: 0` 且 `BUILD SUCCESS`

---

### Task 1: E1 术语统一（来源 / 只读验证）

**Files:**
- Create: `frontend/src/pages/infrastructure/infraTerms.ts`
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`（L309/313/316/391/694/798/1078/1082）
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（L699 按钮、L1082 title、L1085 按钮、L1306 Modal 标题）
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（L3181、L3262）
- Test: `frontend/tests/infraTerms.test.ts`（新建）

**术语表**：「资源源」→「来源」（按钮动作统一「刷新来源」）；「实时确认 / 立即验证 / 验证此连接」→「只读验证」；状态短语「已实时确认」→「已只读验证」。

- [ ] **Step 1: 写失败测试**

Create `frontend/tests/infraTerms.test.ts`：

```ts
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { INFRA_TERMS } from '../src/pages/infrastructure/infraTerms';

const here = path.dirname(fileURLToPath(import.meta.url));
const readSource = (name: string) => fs.readFileSync(
  path.resolve(here, `../src/pages/infrastructure/${name}`),
  'utf8',
);

test('infra terms are the single wording for source and readonly verify', () => {
  assert.equal(INFRA_TERMS.source, '来源');
  assert.equal(INFRA_TERMS.refreshSources, '刷新来源');
  assert.equal(INFRA_TERMS.verifyReadonly, '只读验证');
  assert.equal(INFRA_TERMS.verifiedReadonly, '已只读验证');
});

test('locator and connections sources avoid drifted wording', () => {
  const files = [
    'resourceLocatorView.ts',
    'ResourceLocatorPage.tsx',
    'ConnectionsPage.tsx',
    'connectionsView.ts',
  ];
  for (const name of files) {
    const source = readSource(name);
    assert.doesNotMatch(source, /资源源/, `${name} still uses 资源源`);
    assert.doesNotMatch(source, /实时确认/, `${name} still uses 实时确认`);
    assert.doesNotMatch(source, /验证此连接/, `${name} still uses 验证此连接`);
    assert.doesNotMatch(source, /立即验证/, `${name} still uses 立即验证`);
    assert.doesNotMatch(source, /重新扫描来源/, `${name} still uses 重新扫描来源`);
  }
});

test('worded actions reference the shared terms constants', () => {
  const locator = readSource('ResourceLocatorPage.tsx');
  assert.match(locator, /INFRA_TERMS\.refreshSources/);
  assert.match(locator, /INFRA_TERMS\.verifyReadonly/);
  const connections = readSource('ConnectionsPage.tsx');
  assert.match(connections, /INFRA_TERMS\.verifyReadonly/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/infraTerms.test.ts`
Expected: FAIL（模块不存在）

- [ ] **Step 2: 新建术语常量**

Create `frontend/src/pages/infrastructure/infraTerms.ts`：

```ts
/**
 * 全局术语表：跨页同一概念只用同一个词。改动需同步更新 tests/infraTerms.test.ts，
 * 契约测试同时扫描页面源码禁止旧词回流（资源源 / 实时确认 / 立即验证 / 验证此连接）。
 */
export const INFRA_TERMS = {
  /** 登记的资源来源（Nacos 实例 / 云账号等）；禁止再写「资源源」。 */
  source: '来源',
  /** 触发来源扫描的动作按钮文案（两页统一）。 */
  refreshSources: '刷新来源',
  /** 只读连通性验证的动作文案（替代 实时确认 / 立即验证 / 验证此连接）。 */
  verifyReadonly: '只读验证',
  /** 验证完成的状态短语（替代 已实时确认）。 */
  verifiedReadonly: '已只读验证',
} as const;
```

- [ ] **Step 3: 替换 resourceLocatorView.ts**

L309 `请联系管理员核对资源源登记。` → `请联系管理员核对${INFRA_TERMS.source}登记。`（hint 是模板字符串则插值；普通字符串则拼接）
L313 `资源源登记已不可用` → `${INFRA_TERMS.source}登记已不可用`
L316 `label: '资源源已停用'` → `label: \`${INFRA_TERMS.source}已停用\``
L391 `label: '已实时确认'` → `label: INFRA_TERMS.verifiedReadonly`
L694 `请先刷新已登记的资源源` → `\`请先刷新已登记的${INFRA_TERMS.source}\``
L798 `资源源当前不可用，请稍后重试。` → `\`${INFRA_TERMS.source}当前不可用，请稍后重试。\``
L1078 `${totalLocations} 个位置均已实时确认` → `\`${totalLocations} 个位置均已只读验证\``（用 INFRA_TERMS.verifiedReadonly 插值：`个位置均已${INFRA_TERMS.verifyReadonly}` 不通顺，直接 `均已只读验证` 字面量即可——该句是「均已 + 动词」结构，写 `\`${totalLocations} 个位置${INFRA_TERMS.verifiedReadonly}\``，verifiedReadonly='已只读验证' 语义吻合）
L1082 同理：`${verifiedLocations.length}/${totalLocations} 个位置已实时确认` → `\`${verifiedLocations.length}/${totalLocations} 个位置${INFRA_TERMS.verifiedReadonly}\``
文件顶部 import：`import { INFRA_TERMS } from './infraTerms';`

- [ ] **Step 4: 替换 ResourceLocatorPage.tsx**

L699 按钮文案 `实时确认` → `{INFRA_TERMS.verifyReadonly}`
L1082 `title="重新扫描来源"` → `title={INFRA_TERMS.refreshSources}`
L1085 按钮文案 `重新扫描来源` → `{INFRA_TERMS.refreshSources}`
L1306 `title="重新扫描资源来源"` → `title={INFRA_TERMS.refreshSources}`
文件顶部 import INFRA_TERMS。

- [ ] **Step 5: 替换 ConnectionsPage.tsx**

L3181 `验证此连接` → `{INFRA_TERMS.verifyReadonly}`
L3262 `立即验证` → `{INFRA_TERMS.verifyReadonly}`
文件顶部 import INFRA_TERMS。

- [ ] **Step 6: 跑测试 + 全量回归**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/infraTerms.test.ts; npx tsc -b`
Expected: 3 pass；tsc 0 错误

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: pass ≥ 415 / fail 0（若有旧测试断言了「重新扫描来源」等旧文案，同步更新该断言到新术语）

- [ ] **Step 7: Commit**

```bash
git add frontend/src/pages/infrastructure/infraTerms.ts frontend/src/pages/infrastructure/resourceLocatorView.ts frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/infraTerms.test.ts
git commit -m "feat(infra): unify source and readonly-verify terminology across pages"
```

---

### Task 2: A1 实时确认分档呈现（杜绝假成功）

**Files:**
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`（新增 `resourceVerifyOutcome`）
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（`runVerify` L446-463）
- Test: `frontend/tests/resourceLocatorView.test.ts`（追加 describe）

- [ ] **Step 1: 写失败测试**

追加到 `frontend/tests/resourceLocatorView.test.ts`（import 区加 `resourceVerifyOutcome`）：

```ts
test('resourceVerifyOutcome: all positions reachable is a success with count', () => {
  const outcome = resourceVerifyOutcome({
    resourceKey: 'r1', status: 'SUCCESS', successCount: 8,
    failedCount: 0, timeoutCount: 0, errorCode: null, verifiedAt: null,
  });
  assert.equal(outcome.tone, 'success');
  assert.match(outcome.text, /8 个位置全部可达/);
});

test('resourceVerifyOutcome: partial failure is a warning with breakdown', () => {
  const outcome = resourceVerifyOutcome({
    resourceKey: 'r1', status: 'PARTIAL', successCount: 5,
    failedCount: 2, timeoutCount: 1, errorCode: null, verifiedAt: null,
  });
  assert.equal(outcome.tone, 'warning');
  assert.match(outcome.text, /5 可达/);
  assert.match(outcome.text, /2 失败/);
  assert.match(outcome.text, /1 超时/);
  assert.match(outcome.text, /连接中心/);
});

test('resourceVerifyOutcome: total failure is an error', () => {
  const outcome = resourceVerifyOutcome({
    resourceKey: 'r1', status: 'FAILED', successCount: 0,
    failedCount: 2, timeoutCount: 1, errorCode: null, verifiedAt: null,
  });
  assert.equal(outcome.tone, 'error');
  assert.match(outcome.text, /全部位置不可达/);
});

test('resourceVerifyOutcome: errorCode beats counts and maps via errorPresentation', () => {
  const outcome = resourceVerifyOutcome({
    resourceKey: 'r1', status: 'FAILED', successCount: 3,
    failedCount: 0, timeoutCount: 0, errorCode: 'CATALOG_NOT_READY', verifiedAt: null,
  });
  assert.equal(outcome.tone, 'error');
  assert.equal(outcome.text, errorPresentation('CATALOG_NOT_READY').message);
});

test('resourceVerifyOutcome: zero verifiable locations is informational', () => {
  const outcome = resourceVerifyOutcome({
    resourceKey: 'r1', status: 'SUCCESS', successCount: 0,
    failedCount: 0, timeoutCount: 0, errorCode: null, verifiedAt: null,
  });
  assert.equal(outcome.tone, 'info');
  assert.match(outcome.text, /没有可验证的位置/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorView.test.ts`
Expected: FAIL（resourceVerifyOutcome is not a function / not exported）

- [ ] **Step 2: 实现 resourceVerifyOutcome**

追加到 `resourceLocatorView.ts`（利用同文件既有 `errorPresentation` L774 与 Task 1 的 INFRA_TERMS import）：

```ts
// A1: 验证结论分档——返回计数决定 tone，杜绝「全部失败也弹成功」的假阳性。
// VO 无逐位置明细，warning/error 文案引导到连接中心定位失败位置（下一步可达）。
export type ResourceVerifyTone = 'success' | 'warning' | 'error' | 'info';

export interface ResourceVerifyOutcome {
  tone: ResourceVerifyTone;
  text: string;
}

export const resourceVerifyOutcome = (vo: {
  successCount: number;
  failedCount: number;
  timeoutCount: number;
  errorCode: string | null;
}): ResourceVerifyOutcome => {
  if (vo.errorCode) {
    return { tone: 'error', text: errorPresentation(vo.errorCode).message };
  }
  const total = vo.successCount + vo.failedCount + vo.timeoutCount;
  if (total === 0) {
    return { tone: 'info', text: '该资源没有可验证的位置' };
  }
  if (vo.failedCount === 0 && vo.timeoutCount === 0) {
    return {
      tone: 'success',
      text: `${INFRA_TERMS.verifyReadonly}通过，${vo.successCount} 个位置全部可达`,
    };
  }
  if (vo.successCount === 0) {
    return {
      tone: 'error',
      text: `全部位置不可达（${vo.failedCount} 失败 · ${vo.timeoutCount} 超时），建议到连接中心排查`,
    };
  }
  return {
    tone: 'warning',
    text: `部分位置不可达：${vo.successCount} 可达 · ${vo.failedCount} 失败 · ${vo.timeoutCount} 超时。可在连接中心定位失败位置`,
  };
};
```

- [ ] **Step 3: 页面接线（runVerify）**

`ResourceLocatorPage.tsx` L446-463 的 `runVerify`，把：

```ts
      await verifyInfrastructureResource({
        resourceKey: selectedResourceKey,
        scope: 'RESOURCE_ONLY',
      });
      messageApi.success('实时确认已完成');
      await loadDetail(selectedResourceKey);
```

替换为：

```ts
      const vo = await verifyInfrastructureResource({
        resourceKey: selectedResourceKey,
        scope: 'RESOURCE_ONLY',
      });
      const outcome = resourceVerifyOutcome(vo);
      messageApi[outcome.tone](outcome.text);
      await loadDetail(selectedResourceKey);
```

import 区从 `./resourceLocatorView` 加 `resourceVerifyOutcome`。

- [ ] **Step 4: 跑测试 + 回归**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorView.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 新用例全 pass；tsc 0 错误；全量 fail 0

- [ ] **Step 5: Commit**

```bash
git add frontend/src/pages/infrastructure/resourceLocatorView.ts frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorView.test.ts
git commit -m "fix(infra): tier resource verify outcome by success/failure counts"
```

---

### Task 3: A2 扫描完成后自动刷新目录

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（终态 effect + Modal footer L1314）
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`（追加契约用例）

- [ ] **Step 1: 写失败契约测试**

追加到 `frontend/tests/resourceLocatorPageContract.test.ts`：

```ts
test('resource refresh completion auto-reloads catalog and options once per job', () => {
  // 终态 effect：COMPLETED 时刷新目录+选项，handledRefreshJobRef 防重入
  assert.match(source, /handledRefreshJobRef\.current === progress\.jobId/);
  assert.match(source, /progress\.status !== 'COMPLETED'/);
  assert.match(source, /void loadResources\(query\)/);
  assert.match(source, /void loadOptions\(\)/);
});

test('resource refresh completed modal offers a primary view-updated-catalog action', () => {
  assert.match(source, /查看更新后的目录/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL（断言未命中）

- [ ] **Step 2: 实现终态 effect**

`ResourceLocatorPage.tsx` 在 `closeRefreshModal`（L389-395）之后插入：

```ts
  // A2: 扫描完成即刷新目录与筛选选项——用户关弹窗看到的就是新数据，不必再手动「重新查询」。
  // handledRefreshJobRef 与 startResourceRefresh 里的重置配套，保证每个 job 只触发一次。
  useEffect(() => {
    if (
      !progress.jobId
      || progress.status !== 'COMPLETED'
      || handledRefreshJobRef.current === progress.jobId
    ) {
      return;
    }
    handledRefreshJobRef.current = progress.jobId;
    void loadResources(query);
    void loadOptions();
  }, [progress, loadResources, loadOptions, query]);
```

- [ ] **Step 3: Modal footer 主按钮**

L1313-1315 的：

```tsx
        ) : (
          <Button onClick={closeRefreshModal}>关闭</Button>
        )}
```

替换为：

```tsx
        ) : progress.status === 'COMPLETED' ? (
          <Button type="primary" onClick={closeRefreshModal}>查看更新后的目录</Button>
        ) : (
          <Button onClick={closeRefreshModal}>关闭</Button>
        )}
```

- [ ] **Step 4: 跑测试 + 回归**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

- [ ] **Step 5: Commit**

```bash
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "feat(infra): auto-refresh catalog when source scan completes"
```

---

### Task 4: A3 options 加载失败独立错误位与重试

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（state L227 附近、`loadOptions` L249-257、筛选区 Alert L1109 附近）
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`（追加）

- [ ] **Step 1: 写失败契约测试**

```ts
test('options failure keeps its own retry affordance out of list error state', () => {
  // options 失败不再借用 listErrorCode（列表错误与选项错误互不污染）
  assert.match(source, /optionsLoadFailed/);
  assert.match(source, /setOptionsLoadFailed\(true\)/);
  assert.doesNotMatch(source, /setListErrorCode\(error instanceof ApiError \? error\.domainCode : undefined\);\s*\n\s*\},\s*\[\]\);\s*\n\s*\n\s*const loadResources/);
});

test('options failure alert retries loadOptions', () => {
  assert.match(source, /筛选选项加载失败/);
  assert.match(source, /onClick=\{\(\) => void loadOptions\(\)\}/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL

- [ ] **Step 2: 实现**

state 区（L227 `const [listErrorCode, setListErrorCode] = useState<string>();` 之后）加：

```ts
  // A3: options（筛选选项）失败独立于列表错误——列表可能成功而选项失败，各有重试入口。
  const [optionsLoadFailed, setOptionsLoadFailed] = useState(false);
```

`loadOptions`（L249-257）替换为：

```ts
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

JSX：在 L1127 listError Alert 块之后插入：

```tsx
      {optionsLoadFailed ? (
        <Alert
          className="infra-resource-alert"
          showIcon
          type="warning"
          title="筛选选项加载失败"
          description="目录查询不受影响；恢复选项后可继续使用环境、产品等筛选。"
          action={(
            <Button size="small" onClick={() => void loadOptions()}>
              重试
            </Button>
          )}
        />
      ) : null}
```

- [ ] **Step 3: 跑测试 + 回归**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

- [ ] **Step 4: Commit**

```bash
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): give resource options failure its own retry path"
```

---

### Task 5: B1 返回资源时保留搜索状态

**Files:**
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`（新增 `locatorReturnPath`）
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（L1279 `from.path`）
- Test: `frontend/tests/resourceLocatorUrlState.test.ts`（追加 roundtrip 用例）

**说明**：spec 写「复用 serializeResourceQueryForNav」，代码核实后改用本页完整的 `serializeLocatorQuery`（L983，额外保留 matchMode/structureStatuses/page/size）——行为契约不变且恢复更完整。

- [ ] **Step 1: 写失败测试**

追加到 `frontend/tests/resourceLocatorUrlState.test.ts`（import 区加 `locatorReturnPath`、`parseLocatorQuery`）：

```ts
test('locatorReturnPath carries full query so back-navigation restores search state', () => {
  const pathValue = locatorReturnPath({
    pageNum: 1, pageSize: 20,
    keyword: 'mysql', matchMode: 'PREFIX',
    environments: ['prod'], productTypes: ['MYSQL'] as never,
    resourceTypes: ['TABLE'] as never,
    structureStatuses: ['STRUCTURE_DRIFT'] as never,
  });
  assert.ok(pathValue.startsWith('/infrastructure/resource-locator?'));
  const restored = parseLocatorQuery(
    new URLSearchParams(pathValue.slice(pathValue.indexOf('?') + 1)),
  );
  assert.equal(restored.keyword, 'mysql');
  assert.equal(restored.matchMode, 'PREFIX');
  assert.deepEqual(restored.environments, ['prod']);
  assert.deepEqual(restored.structureStatuses, ['STRUCTURE_DRIFT']);
});

test('locatorReturnPath stays bare when nothing to restore', () => {
  assert.equal(locatorReturnPath({ pageNum: 1, pageSize: 20 }), '/infrastructure/resource-locator');
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorUrlState.test.ts`
Expected: FAIL（not exported）

- [ ] **Step 2: 实现 locatorReturnPath**

追加到 `resourceLocatorView.ts`（`serializeLocatorQuery` 之后）：

```ts
// B1: 跨页跳转的来源 path 带上当前完整筛选（q/mode/env/product/type/structure），
// 连接中心「返回资源」导航回本路径时，挂载懒初始化（parseLocatorQuery）即可原样恢复。
export const locatorReturnPath = (query: InfrastructureResourceQuery): string => {
  const search = serializeLocatorQuery(query).toString();
  return search ? `/infrastructure/resource-locator?${search}` : '/infrastructure/resource-locator';
};
```

（`/infrastructure/resource-locator` 字面量与 crossModuleNav.RESOURCE_LOCATOR_PATH 同值；resourceLocatorView 不 import crossModuleNav 避免环依赖，契约测试见 Step 4。）

- [ ] **Step 3: 页面接线**

`ResourceLocatorPage.tsx` L1275-1282：

```tsx
onClick={() => navigate(buildResourceToConnectionUrl({
                              ...detail.resource,
                              // 携带来源元信息：连接中心渲染来源条，并可一键返回本页。
from: {
                                path: RESOURCE_LOCATOR_PATH,
                                label: `${detail.resource.resourceName} 资源详情`,
                              },
                            }))}
```

把 `path: RESOURCE_LOCATOR_PATH,` 替换为：

```tsx
                                path: locatorReturnPath(query),
```

import 区从 `./resourceLocatorView` 加 `locatorReturnPath`；若 `RESOURCE_LOCATOR_PATH` import 变为未使用则移除（先 `npx tsc -b` 验证）。

- [ ] **Step 4: 跑测试 + 回归（含路径一致性契约）**

`frontend/tests/crossModuleNav.test.ts` 追加：

```ts
test('locatorReturnPath literal matches RESOURCE_LOCATOR_PATH', async () => {
  const { locatorReturnPath } = await import('../src/pages/infrastructure/resourceLocatorView');
  assert.equal(locatorReturnPath({ pageNum: 1, pageSize: 20 }), RESOURCE_LOCATOR_PATH);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorUrlState.test.ts tests/crossModuleNav.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

- [ ] **Step 5: Commit**

```bash
git add frontend/src/pages/infrastructure/resourceLocatorView.ts frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorUrlState.test.ts frontend/tests/crossModuleNav.test.ts
git commit -m "fix(infra): keep resource search state across connection-center roundtrip"
```

---

### Task 6: B2 快照轮换继承验证状态（后端继承 + 前端提示）

**Files:**
- Modify: `backend/src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml`（新增 `carryOverVerification`）
- Modify: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapper.java`（接口方法）
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImpl.java`（publish 事务 L130-143）
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImplTest.java`（追加）
- Modify: `frontend/src/pages/infrastructure/connectionsView.ts`（新增 `snapshotRotationNotice`）
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（VERIFY 完成后提示）
- Test: `frontend/tests/connectionsView.test.ts`（追加）

- [ ] **Step 1: 后端失败测试**

读既有 `InfrastructureConnectionSnapshotStoreImplTest.java` 的 publish 用例写法（mock mapper），追加：

```java
    @Test
    void publishCarriesOverVerificationFromPreviousPublishedSnapshot() {
        // 存在旧 published 快照时，新快照 staged 行继承其验证状态（publish 事务内完成）
        InfrastructureConnectionSnapshot previous = new InfrastructureConnectionSnapshot();
        previous.setId(41L);
        when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(previous);
        when(mapper.markPublishedSnapshotSuperseded(anyLong(), any())).thenReturn(1);
        when(mapper.markSnapshotPublished(anyLong(), any())).thenReturn(1);

        InfrastructureConnectionListVO list = /* 按既有 publish 用例同款构造（1 条记录） */;
        store.publish(list, null, Instant.now());

        verify(mapper).carryOverVerification(eq(41L), anyLong(), any());
    }

    @Test
    void publishSkipsCarryOverWhenNoPreviousSnapshot() {
        when(mapper.selectPublishedSnapshotForUpdate()).thenReturn(null);
        when(mapper.markSnapshotPublished(anyLong(), any())).thenReturn(1);

        InfrastructureConnectionListVO list = /* 同上构造 */;
        store.publish(list, null, Instant.now());

        verify(mapper, never()).carryOverVerification(anyLong(), anyLong(), any());
    }
```

（构造 list 的代码抄既有 publish 测试用例；`store`/`mapper` 字段名以既有测试类为准。）

同时追加 mapper XML 契约测试（若既有 mapper 测试基建为 mock 无法验 SQL，则在 mapper 契约测试文件断言 XML 结构；参照 Task 12/14 三波次的 mapper 契约测试先例 `*MapperContract*`）：

```java
    @Test
    void carryOverVerificationSqlJoinsPreviousAndStagedRows() throws Exception {
        String xml = Files.readString(Path.of("src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml"));
        assertTrue(xml.contains("carryOverVerification"));
        assertTrue(xml.contains("old_row.last_verified_at IS NOT NULL"));
        assertTrue(xml.contains("new_row.connectivity_status = old_row.connectivity_status"));
        assertTrue(xml.contains("new_row.verification_reusable_until = old_row.verification_reusable_until"));
    }
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn -o test -Dtest=InfrastructureConnectionSnapshotStoreImplTest`
Expected: FAIL（carryOverVerification 方法不存在）

- [ ] **Step 2: mapper XML 新语句**

`InfrastructureConnectionSnapshotMapper.xml` 在 `updatePublishedRecordVerification`（L187-199）之后插入：

```xml
    <!-- B2: publish 切换时继承上一快照的验证状态。只继承有验证记录的行（last_verified_at 非空），
         新连接保持扫描默认待验证；UPDATE 是当前读，切换前已提交的 LIVE 写回均可被继承。 -->
    <update id="carryOverVerification">
        UPDATE infra_connection_snapshot_record new_row
        INNER JOIN infra_connection_snapshot_record old_row
            ON old_row.snapshot_id = #{previousSnapshotId}
           AND old_row.connection_id = new_row.connection_id
        SET new_row.connectivity_status = old_row.connectivity_status,
            new_row.reason_code = old_row.reason_code,
            new_row.last_verified_at = old_row.last_verified_at,
            new_row.latency_ms = old_row.latency_ms,
            new_row.verification_origin = old_row.verification_origin,
            new_row.verification_reusable_until = old_row.verification_reusable_until,
            new_row.update_time = #{now}
        WHERE new_row.snapshot_id = #{newSnapshotId}
          AND old_row.last_verified_at IS NOT NULL
    </update>
```

`InfrastructureConnectionSnapshotMapper.java` 接口加（参数注解风格以该接口既有方法为准）：

```java
    int carryOverVerification(@Param("previousSnapshotId") Long previousSnapshotId,
                              @Param("newSnapshotId") Long newSnapshotId,
                              @Param("now") LocalDateTime now);
```

- [ ] **Step 3: publish 事务接线**

`InfrastructureConnectionSnapshotStoreImpl.java` L130-143 的事务块，在 `markPublishedSnapshotSuperseded` 判断之后、`markSnapshotPublished` 之前插入继承调用：

```java
                if (previous != null && !previous.getId().equals(header.getId())) {
                    if (mapper.markPublishedSnapshotSuperseded(
                            previous.getId(), publishedAt) != 1) {
                        throw new IllegalStateException(PUBLICATION_FAILED);
                    }
                    // 旧快照行仍持最新 LIVE 验证写回：继承到新 staged 行后再发布，
                    // 验证状态跨快照连续（连接的属性，而非快照的属性）。
                    mapper.carryOverVerification(previous.getId(), header.getId(),
                            LocalDateTime.now());
                }
```

注意把原 `if (previous != null && !previous.getId().equals(header.getId()) && mapper.markPublishedSnapshotSuperseded(...) != 1)` 复合条件拆开（如上），保持 supersede 失败即抛错的语义不变。

- [ ] **Step 4: 后端测试 + 回归**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn -o test -Dtest=InfrastructureConnectionSnapshotStoreImplTest`
Expected: 全 pass

- [ ] **Step 5: 前端失败测试**

`frontend/tests/connectionsView.test.ts` 追加（import 加 `snapshotRotationNotice`）：

```ts
test('snapshotRotationNotice only fires when the version actually changed', () => {
  assert.equal(snapshotRotationNotice('v-20260807-aa', 'v-20260807-aa'), null);
  assert.equal(snapshotRotationNotice('', 'v-20260807-bb'), null);
  const notice = snapshotRotationNotice('v-20260807-aa', 'v-20260807-bb');
  assert.ok(notice);
  assert.match(notice, /快照已更新/);
  assert.match(notice, /验证结果已并入/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsView.test.ts`
Expected: FAIL

- [ ] **Step 6: 前端 helper + 接线**

`connectionsView.ts` 追加：

```ts
// B2: VERIFY 完成刷新列表后，若快照在验证期间已轮换，给用户一句交代——
// 验证结果由后端 publish 继承机制带入新快照，此处只做知情提示。
export const snapshotRotationNotice = (
  startVersion: string,
  nextVersion: string,
): string | null => {
  if (!startVersion || !nextVersion || startVersion === nextVersion) {
    return null;
  }
  return '目录快照已更新，验证结果已并入最新目录';
};
```

`ConnectionsPage.tsx`：
1. state 区加 `const verifyStartSnapshotRef = useRef('');`
2. VERIFY 任务启动处（`startLongJob('VERIFY')` 的 START dispatch 附近，或终态 effect 中 START 分支——以现有 progress reducer START 落点为准）记录：`verifyStartSnapshotRef.current = snapshotVersion;`（放在终态 effect 不可行，应在 dispatch START 处；若 START 由 `startLongJob` 统一发起，则在 `startLongJob` 内 `if (action === 'VERIFY') verifyStartSnapshotRef.current = snapshotVersion;`）
3. 终态 effect（L671-678）VERIFY 分支的 `void loadConnections(query);` 改为：

```ts
      void loadConnections(query).then(() => {
        const notice = snapshotRotationNotice(verifyStartSnapshotRef.current, snapshotVersionRef.current);
        if (notice) {
          messageApi.info(notice);
        }
        verifyStartSnapshotRef.current = '';
      });
```

4. `snapshotVersionRef`：state `snapshotVersion` 的 ref 镜像（`applyList` 内 `setSnapshotVersion(...)` 处同步 `snapshotVersionRef.current = ...`），避免 then 闭包读到旧 state。

- [ ] **Step 7: 前端测试 + 全量回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsView.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / fail 0

```bash
git add backend/src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapper.java backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImpl.java backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImplTest.java frontend/src/pages/infrastructure/connectionsView.ts frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/connectionsView.test.ts
git commit -m "fix(infra): carry verification state across snapshot rotation"
```

---

### Task 7: C1 Key 探活失败弹窗内错误位

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（`runRedisKeyProbe` L1196-1215、弹窗 JSX L3310 前）
- Test: `frontend/tests/connectionsPageContract.test.ts`（追加）

- [ ] **Step 1: 写失败契约测试**

追加到 `frontend/tests/connectionsPageContract.test.ts`：

```ts
test('redis key probe failure keeps a persistent in-modal error with retry', () => {
  assert.match(source, /probeError/);
  assert.match(source, /setProbeError\(null\)/);
  assert.match(source, /探活失败/);
  // 错误位带重试，与结果区（probePresentation）互斥共存于弹窗内
  assert.match(source, /onClick=\{\(\) => void runRedisKeyProbe\(\)\}/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL

- [ ] **Step 2: 实现**

state 区（`probeResult` state 附近）加：

```ts
  // C1: 探活失败不能只靠一闪而过的 message——弹窗内常驻错误位，可重试。
  const [probeError, setProbeError] = useState<string | null>(null);
```

`runRedisKeyProbe`（L1196-1215）替换 try/catch：

```ts
    setProbeLoading(true);
    setProbeError(null);
    const startedAt = performance.now();
    try {
      const result = await probeRedisKey(probeTarget.connectionId, key);
      setProbeElapsedMs(Math.max(1, Math.round(performance.now() - startedAt)));
      setProbeResult(result);
    } catch (error) {
      const text = error instanceof Error ? error.message : '探活请求失败';
      setProbeError(text);
      messageApi.error(text);
    } finally {
      setProbeLoading(false);
    }
```

Key 输入框 onChange（L3297-3303）的清空块里加 `setProbeError(null);`（与 setProbeResult(null) 并列）。

弹窗 JSX（L3310 `{probePresentation ? (` 之前）插入：

```tsx
          {probeError ? (
            <Alert
              type="error"
              showIcon
              title="探活失败"
              description={probeError}
              action={(
                <Button
                  size="small"
                  disabled={!probeKey.trim() || probeLoading}
                  onClick={() => void runRedisKeyProbe()}
                >
                  重试
                </Button>
              )}
            />
          ) : null}
```

- [ ] **Step 3: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

```bash
git add frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): keep redis probe failure visible inside the modal"
```

---

### Task 8: C2 资源详情/表元信息失败重试

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（L1292-1294 详情 Alert、L832-834 表元信息 Alert）
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`（追加）

- [ ] **Step 1: 写失败契约测试**

```ts
test('detail and table-metadata failures both offer in-place retry', () => {
  // 详情抽屉错误位
  assert.match(source, /void loadDetail\(selectedResourceKey\)/);
  // 表元信息错误位
  assert.match(source, /void loadTableMetadata\(/);
  // 两处 Alert 都带 action 重试（与连接中心验证记录重试同款标准）
  const alertRetryCount = (source.match(/>\s*重试\s*<\/Button>/g) || []).length;
  assert.ok(alertRetryCount >= 2, `expected >=2 retry buttons, got ${alertRetryCount}`);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL

- [ ] **Step 2: 详情 Alert 加重试**

L1292-1294：

```tsx
        {detailError ? (
          <Alert showIcon type={alertType(detailError.kind)} title={detailError.message} />
        ) : null}
```

替换为：

```tsx
        {detailError ? (
          <Alert
            showIcon
            type={alertType(detailError.kind)}
            title={detailError.message}
            action={(
              <Button
                size="small"
                loading={detailLoading}
                onClick={() => {
                  if (selectedResourceKey) {
                    void loadDetail(selectedResourceKey);
                  }
                }}
              >
                重试
              </Button>
            )}
          />
        ) : null}
```

- [ ] **Step 3: 表元信息 Alert 加重试**

L832-834：

```tsx
        {tableMetadataErrorCode ? (
          <Alert showIcon type="warning" title="表元信息加载失败，请稍后重试" />
        ) : null}
```

替换为：

```tsx
        {tableMetadataErrorCode ? (
          <Alert
            showIcon
            type="warning"
            title="表元信息加载失败"
            action={(
              <Button
                size="small"
                loading={tableMetadataLoading}
                onClick={() => {
                  if (selectedResourceKey && selectedVariantId) {
                    void loadTableMetadata(selectedResourceKey, selectedVariantId);
                  }
                }}
              >
                重试
              </Button>
            )}
          />
        ) : null}
```

（`loadTableMetadata` 的签名以 L370-373 `selectVariant` 里的调用为准；若只需 resourceKey 则去掉 variantId 参数。）

- [ ] **Step 4: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

```bash
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "fix(infra): retry affordances for resource detail and table metadata failures"
```

---

### Task 9: D1+D2「按 / 聚焦」快捷键与挂载自动聚焦

**Files:**
- Create: `frontend/src/pages/infrastructure/searchFocus.ts`
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（Input.Search L1003-1010 + 挂载 effect）
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（Input.Search L2651-2658 + 挂载 effect + placeholder L2654）
- Test: `frontend/tests/searchFocus.test.ts`（新建）
- Test: `frontend/tests/connectionsPageContract.test.ts` / `resourceLocatorPageContract.test.ts`（各追加 1 契约用例）

- [ ] **Step 1: 写失败测试**

Create `frontend/tests/searchFocus.test.ts`：

```ts
import assert from 'node:assert/strict';
import test from 'node:test';
import { isEditableTarget, shouldAutoSelectKeyword } from '../src/pages/infrastructure/searchFocus';

test('isEditableTarget recognises form controls and plain areas', () => {
  // 以 tagName 判定为最小契约；DOM 实例判定在浏览器侧生效
  assert.equal(isEditableTarget({ tagName: 'INPUT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'TEXTAREA' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'SELECT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'DIV' } as never), false);
  assert.equal(isEditableTarget(null), false);
});

test('shouldAutoSelectKeyword only when url prefilled a keyword', () => {
  assert.equal(shouldAutoSelectKeyword('mysql'), true);
  assert.equal(shouldAutoSelectKeyword('  '), false);
  assert.equal(shouldAutoSelectKeyword(''), false);
  assert.equal(shouldAutoSelectKeyword(undefined), false);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/searchFocus.test.ts`
Expected: FAIL（模块不存在）

- [ ] **Step 2: 实现 searchFocus.ts**

Create `frontend/src/pages/infrastructure/searchFocus.ts`：

```ts
/**
 * D 组：搜索框聚焦能力。两页（资源定位 / 连接中心）共用：
 * - 「按 / 聚焦」全局快捷键（placeholder 已对用户承诺，必须兑现）
 * - 挂载自动聚焦；URL 预填关键词时选中全文，便于直接输入改词
 */

/** 事件目标是否处于可输入控件内（此时 `/` 应保持字面输入，不抢焦点）。 */
export function isEditableTarget(target: EventTarget | null): boolean {
  if (!target || typeof target !== 'object') {
    return false;
  }
  const element = target as HTMLElement;
  const tagName = (element.tagName || '').toUpperCase();
  if (tagName === 'INPUT' || tagName === 'TEXTAREA' || tagName === 'SELECT') {
    return true;
  }
  if (element.isContentEditable) {
    return true;
  }
  return typeof element.closest === 'function'
    && element.closest('input, textarea, select, [contenteditable="true"]') !== null;
}

/** 挂载自动聚焦时是否需要选中全文：仅当 URL 预填了关键词（跨页跳转/返回场景）。 */
export function shouldAutoSelectKeyword(keyword: string | undefined): boolean {
  return Boolean(keyword && keyword.trim());
}

/**
 * 绑定全局「按 / 聚焦」。返回解绑函数（页面卸载时调用）。
 * getInput 返回 antd Input 的原生 input 元素（InputRef.input）。
 */
export function bindSlashFocus(getInput: () => HTMLInputElement | null): () => void {
  const handler = (event: KeyboardEvent) => {
    if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey) {
      return;
    }
    if (isEditableTarget(event.target)) {
      return;
    }
    const input = getInput();
    if (!input) {
      return;
    }
    event.preventDefault();
    input.focus();
  };
  window.addEventListener('keydown', handler);
  return () => window.removeEventListener('keydown', handler);
}
```

- [ ] **Step 3: 写页面契约测试**

`resourceLocatorPageContract.test.ts` 追加：

```ts
test('locator search box wires slash-focus binding and mount autofocus', () => {
  assert.match(source, /bindSlashFocus/);
  assert.match(source, /searchInputRef/);
  assert.match(source, /shouldAutoSelectKeyword/);
});
```

`connectionsPageContract.test.ts` 追加：

```ts
test('connections search box wires slash-focus, autofocus and the promised hint', () => {
  assert.match(source, /bindSlashFocus/);
  assert.match(source, /searchInputRef/);
  assert.match(source, /按 \/ 聚焦/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/searchFocus.test.ts tests/resourceLocatorPageContract.test.ts tests/connectionsPageContract.test.ts`
Expected: searchFocus pass；两个 contract FAIL

- [ ] **Step 4: 资源定位页接线**

import 区加：

```ts
import type { InputRef } from 'antd';
import { bindSlashFocus, shouldAutoSelectKeyword } from './searchFocus';
```

（若 `InputRef` 从 'antd' 导不出则用 `import type { InputRef } from 'antd/es/input';`——以 tsc 为准。）

组件内加：

```ts
  // D1/D2: 主搜索框聚焦能力——「按 / 聚焦」兑现 placeholder 承诺；挂载自动聚焦，
  // URL 预填关键词（跨页跳转/返回）时选中全文便于直接改词。抽屉打开不另行抢焦点。
  const searchInputRef = useRef<InputRef>(null);
  useEffect(() => bindSlashFocus(() => searchInputRef.current?.input ?? null), []);
  useEffect(() => {
    const input = searchInputRef.current?.input;
    if (!input) {
      return;
    }
    input.focus();
    if (shouldAutoSelectKeyword(query.keyword)) {
      input.select();
    }
    // 仅挂载执行一次；query.keyword 的挂载初始值即 URL 预填值
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
```

Input.Search（L1003-1010）加 `ref={searchInputRef}`。

- [ ] **Step 5: 连接中心页接线**

同 Step 4 的 import/ref/两个 effect（关键词来源用本页 URL 预填值：`keyword` state 的初始值，即 `useState(() => ...)` 里的初始 keyword；挂载 effect 里用 `shouldAutoSelectKeyword(keyword)` 并以 eslint-disable 注释锁定只跑一次）。

placeholder（L2654）改为：

```tsx
              placeholder="搜索名称、Data ID、实例或 Namespace（按 / 聚焦）"
```

Input.Search（L2651-2658）加 `ref={searchInputRef}`。

- [ ] **Step 6: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/searchFocus.test.ts tests/resourceLocatorPageContract.test.ts tests/connectionsPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / 0 错误 / fail 0

```bash
git add frontend/src/pages/infrastructure/searchFocus.ts frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/searchFocus.test.ts frontend/tests/resourceLocatorPageContract.test.ts frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): slash-to-focus and mount autofocus for primary search boxes"
```

---

### Task 10: E2 列表失败时空态让位错误位

**Files:**
- Modify: `frontend/src/pages/infrastructure/connectionsView.ts`（`connectionEmptyState` L607-640）
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（调用点 L898-902 useMemo）
- Test: `frontend/tests/connectionsView.test.ts`（追加）

- [ ] **Step 1: 写失败测试**

追加到 `frontend/tests/connectionsView.test.ts`：

```ts
test('connectionEmptyState yields the floor to the error slot when list load failed', () => {
  const state = connectionEmptyState({
    snapshotVersion: '', keyword: '', activeFilterCount: 0, listLoadFailed: true,
  });
  assert.equal(state.canReset, false);
  assert.match(state.title, /未加载/);
  assert.doesNotMatch(state.title, /尚未生成连接快照/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsView.test.ts`
Expected: FAIL（listLoadFailed 入参无效，title 仍是「尚未生成连接快照」）

- [ ] **Step 2: 实现**

`connectionsView.ts` `connectionEmptyState` 入参加 `listLoadFailed?: boolean;`，函数体最前插入：

```ts
  // E2: 加载失败时空态让位给错误位——不再同时讲「加载失败」与「尚未生成快照」两种叙事。
  if (input.listLoadFailed) {
    return {
      title: '连接数据未加载',
      description: '列表加载失败，请使用上方错误提示中的「重试」。',
      canReset: false,
    };
  }
```

`ConnectionsPage.tsx` 调用点（L898-902 useMemo 的入参对象）加 `listLoadFailed,`（确认该 useMemo 的 deps 数组也补上 `listLoadFailed`）。

- [ ] **Step 3: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsView.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / fail 0

```bash
git add frontend/src/pages/infrastructure/connectionsView.ts frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/connectionsView.test.ts
git commit -m "fix(infra): empty state yields to error slot when connection list load fails"
```

---

### Task 11: E3 空结果启用 emptyResultGuidance

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（L1180-1188 引导区、L1206 locale）
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`（追加）

- [ ] **Step 1: 写失败契约测试**

```ts
test('empty result area is driven by emptyResultGuidance, not hardcoded copy', () => {
  assert.match(source, /emptyResultGuidance\(/);
  assert.doesNotMatch(source, /目录只收录已扫描来源的结果；/);
});

test('table empty locale only speaks for the error case', () => {
  // 非错误空态的叙事由 emptyResultGuidance 区承载，表格不再重复「未找到资源」
  assert.doesNotMatch(source, /未找到资源/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts`
Expected: FAIL

- [ ] **Step 2: 实现**

`heroTypeCounts` useMemo（L549-565）之后加：

```ts
  // E3: 空结果引导按目录构成解释「为什么搜不到」（实例级 only / 无匹配 / 目录为空三档）。
  const guidanceBreakdown = useMemo(
    () => heroTypeCounts.map((item) => ({
      type: item.resourceType,
      label: item.label,
      count: item.count ?? 0,
    })),
    [heroTypeCounts],
  );
```

L1180-1188 引导区：

```tsx
          {records.length === 0 && !listError ? (
            <div className="infra-resource-empty-actions">
              <span>目录只收录已扫描来源的结果；</span>
```

把 `<span>目录只收录已扫描来源的结果；</span>` 替换为：

```tsx
              <span>{emptyResultGuidance(guidanceBreakdown, Boolean((query.keyword || '').trim()))}</span>
```

L1206 locale 替换为：

```tsx
        locale={listError ? { emptyText: '当前条件下无法加载资源目录' } : undefined}
```

import 区从 `./resourceLocatorView` 加 `emptyResultGuidance`。

- [ ] **Step 3: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / fail 0

```bash
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "feat(infra): explain empty resource results with catalog-aware guidance"
```

---

### Task 12: F1 健康带加载门槛

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionHealthBand.tsx`（全文 55 行）
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`（调用点 L2348-2360 + loaded 信号）
- Test: `frontend/tests/connectionsPageContract.test.ts`（追加）

- [ ] **Step 1: 写失败契约测试**

```ts
test('health band gates counts behind first successful load', () => {
  assert.match(source, /listLoadedOnce/);
  assert.match(source, /loaded=\{listLoadedOnce\}/);
});
```

并追加对组件源码的断言（文件顶部若未读健康带源码，加 `const healthBand = fs.readFileSync(path.resolve(here, '../src/pages/infrastructure/ConnectionHealthBand.tsx'), 'utf8');`）：

```ts
test('health band renders dashes instead of green 0/0 before load', () => {
  assert.match(healthBand, /props\.loaded/);
  assert.match(healthBand, /-\/-/);
});
```

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsPageContract.test.ts`
Expected: FAIL

- [ ] **Step 2: 实现 ConnectionHealthBand**

`ConnectionHealthBand.tsx` props 接口加：

```ts
  /** F1: 首次响应到达前为 false——计数位渲染「-」，不渲染绿色 0/0 假象。 */
  loaded: boolean;
```

渲染段（L25-41 区域）替换为：

```tsx
      <Tag color={!props.loaded ? 'default' : props.sourceOk === props.sourceTotal ? 'success' : 'warning'}>
        来源 {props.loaded ? `${props.sourceOk}/${props.sourceTotal}` : '-/-'}
      </Tag>
      <span className="infra-connection-health-snapshot">{props.snapshotLabel}</span>
      <Tooltip title={props.loaded ? `已验证 ${props.verifiedCount}/${props.totalCount}` : '正在加载'}>
        <span className="infra-connection-health-meter">
          验证 <Progress percent={props.loaded ? percent : 0} size="small" showInfo={false} /> {props.loaded ? `${props.verifiedCount}/${props.totalCount}` : '-/-'}
        </span>
      </Tooltip>
      <button
        type="button"
        className="infra-connection-health-pending"
        aria-expanded={props.pendingExpanded}
        onClick={props.onTogglePending}
      >
        {props.loaded ? props.pendingCount : '-'} 待验证 {props.pendingExpanded ? '▴' : '▾'}
      </button>
```

- [ ] **Step 3: ConnectionsPage 传参 + loaded 信号**

state 区加：

```ts
  // F1: 健康带加载门槛——首次列表响应到达前不渲染 0/0 成功色。
  const [listLoadedOnce, setListLoadedOnce] = useState(false);
```

`loadConnections` 成功分支（L642-648 `if (mountedRef.current && requestId === listRequestRef.current) { applyList(result); ... }`）内 `applyList(result);` 之后加 `setListLoadedOnce(true);`。

调用点（L2348-2360）加 `loaded={listLoadedOnce}`。

- [ ] **Step 4: 跑测试 + 回归 + Commit**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/connectionsPageContract.test.ts; npx tsc -b; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3`
Expected: 全 pass / fail 0

```bash
git add frontend/src/pages/infrastructure/ConnectionHealthBand.tsx frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/connectionsPageContract.test.ts
git commit -m "fix(infra): gate health band counts behind first successful load"
```

---

### Task 13: 终验（全量回归 + 浏览器验收 + 交接）

**Files:**
- Modify: `.workbuddy/memory/2026-08-07.md`（追加第四轮记录）

- [ ] **Step 1: 前端全量**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend; node --test tests/*.test.ts 2>&1 | Select-Object -Last 3; npx tsc -b; npm run build 2>&1 | Select-Object -Last 5`
Expected: fail 0；tsc 0 错误；build 成功

- [ ] **Step 2: 后端全量（后台）**

Run: `cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\backend; mvn -o test 2>&1 | Select-String -Pattern 'Tests run:.*Failures|BUILD' | Select-Object -Last 5`
Expected: `Tests run: 2306+, Failures: 0, Errors: 0` 且 `BUILD SUCCESS`

- [ ] **Step 3: 浏览器验收清单**

复用三波次验收环境（worktree 后端 7788 + 前端 5173，.env 已从 infrastructure-validation 复制）。逐项验证：
1. A1：资源抽屉「只读验证」——全绿/部分/全败分档文案（可用不可达资源构造部分失败）
2. A2：「刷新来源」完成后列表与目录更新时间自动变化，footer 出现「查看更新后的目录」
3. A3：（可构造性弱，契约测试兜底）断网/关后端使 options 失败 → 独立错误位 + 重试
4. B1：资源定位搜 mysql → 查找连接 → 返回资源 → 关键词与筛选原样恢复
5. B2：验证一批连接 → 触发「刷新来源」发布新快照 → 验证状态保留 + 出现「目录快照已更新」提示
6. C1：Key 探活填一个会引发后端错误的 Key（或断网）→ 弹窗内常驻错误位 + 重试
7. C2：（构造性弱，契约测试兜底）
8. D1：页面任意位置按 `/` → 搜索框聚焦；输入框内按 `/` → 正常输入
9. D2：直接进页面 → 搜索框已聚焦；带 `?q=mysql` 进 → 关键词被选中
10. E1：两页走查无「资源源/实时确认/立即验证/验证此连接」旧词
11. E2：（构造性弱，单测兜底）
12. E3：搜一个不存在的关键词 → 空结果区按目录构成给出解释
13. F1：刷新页面瞬间无绿色「来源 0/0」闪烁

构造性弱的项（A3/C2/E2）在验收记录中标注「契约测试兜底」即可，不强行断网。

- [ ] **Step 4: 更新交接日志 + Commit**

`.workbuddy/memory/2026-08-07.md` 追加「第四轮打磨」一节：13 项结果、测试数、提交链、验收结果、遗留事项。

```bash
git add .workbuddy/memory/2026-08-07.md
git commit -m "docs(infra): wave-4 polish handover record"
```

---

## Self-Review 记录

- **Spec 覆盖**：A1/A2/A3→Task 2/3/4；B1/B2→Task 5/6；C1/C2→Task 7/8；D1/D2→Task 9；E1/E2/E3→Task 1/10/11；F1→Task 12。13 项全覆盖。
- **对 spec 的实现层修正**（行为契约不变）：Task 5 用 `serializeLocatorQuery` 替代 spec 写的 `serializeResourceQueryForNav`（代码核实发现前者更完整，额外保留 matchMode/structure）。
- **类型一致性**：`resourceVerifyOutcome`/`locatorReturnPath`/`snapshotRotationNotice`/`isEditableTarget`/`shouldAutoSelectKeyword`/`bindSlashFocus`/`INFRA_TERMS` 的签名在定义任务与消费任务间一致；`emptyResultGuidance(breakdown, hasKeyword)` 入参与既有定义（resourceLocatorView.ts L689）一致。

---

### Task 14: A2 阻断修复——「刷新来源」通配刷新 + 弹窗终态诚实化

**背景（验收发现的阻断缺陷，根因已坐实）：**
浏览器验收 A2 时，资源定位页「刷新来源」弹窗立即且始终显示「任务结束 · 成功 0 · 失败 0 · 耗时 0s」，footer 只有「关闭」。根因链（代码+日志+历史三重证据）：

1. 前端 `ResourceLocatorPage.startResourceRefresh` 自 c67191f（WS 改造）起发送空 payload `{}`；
2. 后端 `InfrastructureResourceLocatorServiceImpl.normalizeRefresh`（L1596-1634）要求 environment/providerType/productType/registrationAlias/requestedResourceTypes 全部非空，空 payload 必抛 `INVALID_REQUEST`（`InfrastructureCatalogException`）；
3. job 毫秒级失败 → `runResourceRefresh` catch 推送 FAILED 事件（reasonCode=INVALID_REQUEST）→ 后端日志四次 RESOURCE_REFRESH 审计（06:42:32/06:44:02/06:52:30/06:54:10）均无任何 `pool-*` 执行线程日志，证明从未进入发现/扫描；
4. 前端弹窗 body 只区分「RUNNING/STARTING」与「其他」，QUEUED/FAILED/PARTIAL/CANCELLED 一律落入「任务结束」误导性兜底分支，无任何原因与下一步指引——失败被完全掩盖。

**修复决策（已定，不再讨论替代方案）：** 空 payload 语义定义为「刷新当前用户有权刷新的全部已登记来源」，由后端在单个 job 内扇出（复用 options 接口同源的 policy 枚举），前端弹窗对各状态诚实渲染并给出下一步。禁止前端逐范围发多个 job，禁止前端任意挑一个范围充数。

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`（refresh L613-727 增加通配分支；normalizeRefresh 不动）
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImplTest.java`（既有 mock 模式：policy/providerRegistry/coordinator 均为 mock）
- Modify: `frontend/src/pages/infrastructure/connectionProgress.ts`（connectionJobOutcome 扩展 RESOURCE_REFRESH 文案，L192-236）
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`（弹窗 footer L1411-1419、body L1422-1485）
- Test: `frontend/tests/connectionProgress.test.ts`、`frontend/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: 后端通配刷新（TDD）**

在 `refresh(request, access, observer, cancelled)` 的 `requireActionAccess`/`requireRealProviderAction` 之后、normalize 之前加通配判定：request 为 null，或 environment 与 providerType 与 productType 与 registrationAlias 均为 null/blank 且 requestedResourceTypes 为 null/空 → 走 `refreshAllScopes(access, observer, cancelled)`。非通配请求行为一字不变。

`refreshAllScopes` 两阶段实现：
- 枚举：`policy.allowedCatalogScope(access, InfrastructureCatalogAction.REFRESH, EnumSet.allOf(InfrastructureResourceType.class))` → `safeAllowedScope(...)` → `refreshSources(allowed)`（既有 L1946-2000 辅助，直接复用）。空列表 → 抛 `sourceDisabled()`。
- 阶段一（发现，静默，不发事件）：按 refreshSources 返回的顺序逐 scope 构建与单范围路径相同的 `InfrastructureScanScope`（regionIds 用该 scope 对应的 allowed locations 经 `refreshRegions`，registrationAliases=singleton(alias)，requestedResourceTypes=scope.getAllowedResourceTypes()）→ `providerRegistry.require(providerType).discoverSources(...)` → `trustedSources(sources, allowedForScope, normalizedEquivalent)` 过滤。scope 之间检查 `cancelled.getAsBoolean()`，为真 → 返回 CANCELLED 聚合（sourceCount=已收集条目数，含已记录失败）。发现失败（抛 InfrastructureCatalogException 或 discovery status 既非 SUCCESS 也非 PARTIAL，或 trustedSources 为空）→ 记录失败条目（env/provider/product/alias/errorCode；trustedSources 为空时用 SOURCE_DISABLED），继续下一 scope。
- 阶段一结束：total = 真实来源数 + 失败条目数。先发一个 `DISCOVER_SOURCES/COMPLETED` 事件（completed=0, total=total, sourceKey=null, message="N allowed sources discovered"）；再为每个失败条目立即发合成 `SCAN_SOURCE/FAILED` 事件：sourceKey=`"scope-discovery:" + env + ":" + providerType + ":" + productType + ":" + alias`，sourceDisplayName=`env + " · " + productType + " · " + alias`，reasonCode=对应错误码 name，completed=失败条目累计序号（1..F），total=total。
- 阶段二（扫描）：对每个真实来源执行与单范围路径完全相同的 scanAndReconcile + SCAN_SOURCE RUNNING/COMPLETED/FAILED 事件序列，completed 从 F（失败条目数）继续累计，total=total。每来源前检查 cancelled → 返回 CANCELLED 聚合（保留已计数）。
- 聚合 `InfrastructureResourceRefreshVO`：cancelled→`CANCELLED`；failedCount==0→`SUCCESS`；successCount==0→`FAILED`；否则 `PARTIAL`。errorCode 规则同单范围（FAILED 用首个失败码，PARTIAL 用 SOURCE_PARTIAL）。sourceCount=total。
- 与调度器并发：既有单范围刷新本就与调度器共享 scanAndReconcile，风险画像不变，不加锁。

测试（先写测试看红，再实现）：
1. 空请求 → 两个 scope 全成功 → SUCCESS；事件序列含一个 DISCOVER_SOURCES/COMPLETED（total=真实来源总数）+ 每来源 SCAN_SOURCE 序列。
2. 一个 scope 发现抛异常、一个成功 → PARTIAL；合成 FAILED 条目 sourceKey 以 `scope-discovery:` 前缀、reasonCode 保留原错误码；failedCount 含合成条目。
3. 全部 scope 发现失败 → FAILED，successCount=0。
4. refreshSources 为空 → 抛 SOURCE_DISABLED。
5. 阶段二中 cancelled 变为 true → CANCELLED，success/failed 保留已处理计数。
6. 既有单范围测试全部保持绿（尤其 refreshRejectsInvalidInputBeforePolicyOrProviderWork L2309：非通配的缺字段请求仍 INVALID_REQUEST——注意该用例构造的请求不是全空，若与通配判定冲突需调整用例字段使其明确非通配）。

- [ ] **Step 2: 前端弹窗诚实化（TDD）**

`connectionJobOutcome` 扩展：action==='RESOURCE_REFRESH' 时 unit='个来源'；COMPLETED→「来源刷新已完成」/「已完成 X/Y 个来源，最新目录已发布。」；PARTIAL→「来源刷新部分完成」/「已处理 X/Y 个来源，失败来源保留最近成功数据，可重试。」retryAction='REFRESH'；CANCELLED→「来源刷新已取消」/「已处理 X/Y 个来源，可重新执行。」retryAction='REFRESH'；FAILED→「来源刷新未完成」/「已处理 X/Y 个来源，可按原范围重试。」retryAction='REFRESH'。REFRESH/VERIFY 动作既有文案一字不动。

`ResourceLocatorPage` 弹窗：
- body：QUEUED 并入进行中分支，显示「任务已受理，正在排队启动…」（无假百分比）；RUNNING/STARTING 维持现状。
- 终态四态统一 outcome 视图：`connectionJobOutcome(progress)` 的 title/description 为主标题与说明（tone 对应 Ant Design 语义色/图标），reasonCode 存在时用 `scanFailurePresentation(reasonCode)?.label` 附标签；保留「来源结果」清单（sourceOutcomes 非空时）与耗时/计数次要信息行；彻底删除「任务结束 · 成功 X · 失败 Y · 耗时 Zs」作为唯一信息的兜底形态。
- footer：COMPLETED→「查看更新后的目录」（现状）；PARTIAL/FAILED/CANCELLED→主按钮「重试」（再次调用 startResourceRefresh）+「关闭」；QUEUED/RUNNING/STARTING→「取消任务」（现状）。
- A2 自动刷新仍只在 COMPLETED 触发（Task 3 既定决策，不改）。

测试（先红后绿 + 元验证：断言类改动临时回退实现确认测试变红再恢复）：
- `connectionProgress.test.ts`：RESOURCE_REFRESH 四终态的 unit/文案/retryAction 断言。
- `resourceLocatorPageContract.test.ts`：弹窗对 QUEUED 不出现「任务结束」字面量；终态分支引用 connectionJobOutcome；FAILED/PARTIAL/CANCELLED footer 含重试按钮接线 startResourceRefresh。

- [ ] **Step 3: 全量回归**

```bash
cd frontend; node --test tests/*.test.ts   # 全绿
cd frontend; npx tsc -b; npm run build     # 通过
cd backend; mvn -o test                    # 全绿
```

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "fix(infra): wildcard resource refresh + honest refresh modal terminal states"
```
