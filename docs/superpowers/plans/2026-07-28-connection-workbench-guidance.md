# Connection Workbench Guidance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Do not dispatch subagents for this plan because the user requested low concurrency. Do not commit, stage, merge, or push before user validation.

**Goal:** Make connection verification state understandable and actionable from the first viewport without weakening production credential policy or changing backend contracts.

**Architecture:** Add a pure frontend guidance module that converts existing snapshot, source-health, verification, and selection state into user-facing guidance plus closed action identifiers. Reuse the existing WebSocket verification job contract, but allow the two guidance actions to submit an explicit current-page selection or a frozen current-filter selection without depending on asynchronous React selection state.

**Tech Stack:** React 19, TypeScript, Ant Design 6, Node built-in test runner, Vite.

---

### Task 1: Verification guidance and target selection

**Files:**
- Create: `frontend/src/pages/infrastructure/connectionWorkbenchGuidance.ts`
- Create: `frontend/tests/connectionWorkbenchGuidance.test.ts`

- [ ] **Step 1: Write failing guidance tests**

Cover these exact outcomes:

```ts
assert.deepEqual(connectionWorkbenchGuidance({
  total: 478,
  notVerified: 478,
  directlyUsable: 0,
  approvedProductionReadOnly: 0,
  unavailableSourceCount: 0,
  snapshotExpired: false,
  socketConnected: true,
}), {
  tone: 'info',
  title: '478 条连接等待只读验证',
  description: '目录发现已完成，连通性和只读权限尚未确认。验证只执行只读探测，不写入基础设施。',
  productionNote: '生产只读为 0 表示当前没有记录通过生产只读分类，不代表生产来源不可用。',
});
```

Also assert that expired snapshots request refresh guidance, disconnected sockets explain why verification is disabled, and fully verified snapshots do not show the waiting state.

- [ ] **Step 2: Run the tests and confirm RED**

Run:

```powershell
cd frontend
node --test --experimental-strip-types tests/connectionWorkbenchGuidance.test.ts
```

Expected: FAIL because `connectionWorkbenchGuidance.ts` does not exist.

- [ ] **Step 3: Implement the pure guidance and selection builders**

The module exports:

```ts
export interface ConnectionWorkbenchGuidanceInput {
  total: number;
  notVerified: number;
  directlyUsable: number;
  approvedProductionReadOnly: number;
  unavailableSourceCount: number;
  snapshotExpired: boolean;
  socketConnected: boolean;
}

export interface ConnectionVerificationTarget {
  selection: InfrastructureConnectionSelectionRequest;
  count: number;
}

export function connectionWorkbenchGuidance(
  input: ConnectionWorkbenchGuidanceInput,
): ConnectionWorkbenchGuidance | null;

export function currentPageVerificationTarget(
  records: InfrastructureConnectionVO[],
  snapshotVersion: string,
): ConnectionVerificationTarget | null;

export function filteredVerificationTarget(
  records: InfrastructureConnectionVO[],
  query: InfrastructureConnectionQuery,
  snapshotVersion: string,
  workbenchMode: ConnectionWorkbenchMode,
): ConnectionVerificationTarget | null;
```

`filteredVerificationTarget` uses `FILTER_ALL` only when `workbenchMode === 'all'`; otherwise it uses stable explicit IDs so a client-side KPI drill-down cannot accidentally verify records outside the visible mode.

- [ ] **Step 4: Run the focused tests and confirm GREEN**

Expected: all guidance tests pass.

### Task 2: Connect guidance actions to the existing WebSocket job

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: Write failing page contract tests**

Assert the page contains:

```ts
assert.match(source, /className="connection-workbench-guidance"/);
assert.match(source, /验证当前页/);
assert.match(source, /验证当前筛选/);
assert.match(source, /connectionWorkbenchGuidance/);
assert.match(source, /currentPageVerificationTarget/);
assert.match(source, /filteredVerificationTarget/);
```

Also assert the verification override is passed directly to `startLongJob('VERIFY', target)` instead of relying on a dispatch followed by stale selection state.

- [ ] **Step 2: Run the page contract test and confirm RED**

Run:

```powershell
cd frontend
node --test --experimental-strip-types tests/connectionsPageContract.test.ts
```

Expected: FAIL because the guidance UI and direct targets are not wired yet.

- [ ] **Step 3: Implement the minimal page integration**

Extend the existing function without changing the WebSocket envelope:

```ts
const startLongJob = useCallback(async (
  action: 'REFRESH' | 'VERIFY',
  verificationTarget?: ConnectionVerificationTarget,
) => {
  const targetCount = verificationTarget?.count ?? selectionCount;
  const targetSelection = verificationTarget?.selection ?? selectionRequest;
  // Existing safety checks remain unchanged.
  const payload = action === 'REFRESH' ? query : { selection: targetSelection };
}, [/* existing dependencies */]);
```

Render one compact guidance band below the KPI row. Use `PermissionButton` for both verification commands, keep buttons disabled for expired snapshots, disconnected sockets, active jobs, or empty scopes, and retain the current selection-based verification button in the local-debug bar.

- [ ] **Step 4: Run the focused page and helper tests**

Expected: both files pass.

### Task 3: Dense, responsive visual treatment

**Files:**
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: Add failing style contract assertions**

Require `.connection-workbench-guidance`, `.connection-workbench-guidance-copy`, and `.connection-workbench-guidance-actions`; require the action group to wrap and the mobile breakpoint to stack the copy and actions without increasing the page-level scroll container.

- [ ] **Step 2: Run the contract test and confirm RED**

Expected: FAIL on the missing guidance selectors.

- [ ] **Step 3: Add minimal theme-token CSS**

Use only `--qh-muted-bg`, `--qh-border`, `--qh-text`, and Ant Design tokens inherited from components. Keep radius at `6px`, preserve the table's internal `scroll.y`, and avoid a nested card.

- [ ] **Step 4: Run frontend tests and build**

```powershell
cd frontend
node --test --experimental-strip-types tests/*.test.ts
npm run build
```

Expected: all tests and the production build pass.

### Task 4: Browser and repository verification

**Files:**
- No new files.

- [ ] **Step 1: Verify the restored dev page**

Check that the first viewport explains the `notVerified` and `productionReadOnly` counts, exposes both verification scopes, and keeps source availability visible.

- [ ] **Step 2: Verify safety and re-entry**

Confirm production write/unknown records expose no reveal, credential-copy, or credential-export action. Start and cancel only a safe synthetic or user-authorized read-only validation; verify a second start is blocked while active and a terminal result leaves an actionable retry state.

- [ ] **Step 3: Verify responsive layout**

At `1024x720`, verify `window.scrollY === 0`, `.ant-table-body` owns vertical scrolling, guidance actions wrap without overlap, and the sidebar/header remain fixed.

- [ ] **Step 4: Run repository checks**

```powershell
git diff --check
git status --short --branch
```

Expected: diff check succeeds; branch remains `codex/infrastructure-validation`; changes remain unstaged and uncommitted.
