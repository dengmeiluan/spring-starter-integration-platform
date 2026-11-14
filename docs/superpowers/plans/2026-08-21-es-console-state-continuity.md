# ES Console 状态连续性基础设施实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** 消除 visibility 导致的页面卸载，并提供带 TTL、目标/路由/资源隔离的跨会话草稿、仅内存敏感态和页面策略注册表。

**Architecture:** 保持 `App.vue` 的 Transition 树恒定，只切 CSS 动画；新增 `DraftEnvelope` 负责可验证 storage；新增页面策略注册表和内存 session store。业务页面迁移在后续计划中执行，本计划先交付基础设施和契约门。

**Tech Stack:** Vue 3, TypeScript, Pinia, Vitest, happy-dom, Vue Router。

---

### Task 1: 固定 App visibility 渲染树

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/App.vue:26-35,154-156`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/appVisibilityContinuity.spec.ts`

- [ ] **Step 1: Write the failing test**

挂真实 `Transition` 壳和计数子组件，切换 `document.hidden` 对应的响应值，断言当前 view 只 mount 一次；同时保存 input value、focus 和 scrollTop。

```ts
it('visibility 往返不卸载当前页面', async () => {
  // mount App shell with a child that increments mounted/unmounted refs
  // set hidden=true then false and await nextTick twice
  expect(mounts).toBe(1);
  expect(unmounts).toBe(0);
  expect(input.value).toBe('draft');
  expect(document.activeElement).toBe(input);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/__tests__/appVisibilityContinuity.spec.ts`

Expected: FAIL with `mounts` greater than `1` or `unmounts` greater than `0` against the current `v-if/v-else` tree.

- [ ] **Step 3: Implement the minimal fix**

把两个分支替换为一个稳定树：

```vue
<router-view v-slot="{ Component }">
  <transition name="fade" mode="out-in" :css="!pageHidden">
    <component :is="Component" :key="route.path + '@' + store.target" />
  </transition>
</router-view>
```

保留 `pageHidden` 只用于 CSS 动画禁用，不再参与组件树条件渲染。

- [ ] **Step 4: Run test and targeted regression**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/__tests__/appVisibilityContinuity.spec.ts src/__tests__/layout.spec.ts`

Expected: all targeted tests PASS。

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/App.vue es-rebuild-spring-boot-starter/console/src/__tests__/appVisibilityContinuity.spec.ts
git commit -m "fix(console): keep page instance across visibility changes"
```

### Task 2: Add versioned draft envelope and memory-only page session

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/composables/stateEnvelope.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/stores/pageSession.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/utils/__tests__/stateEnvelope.spec.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/stores/__tests__/pageSession.spec.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/composables/urlState.ts`

- [ ] **Step 1: Write failing envelope tests**

Cover key scope and TTL behavior:

```ts
expect(envelopeKey('/rest', 'conn:qa', 'response', 'body')).toBe(
  'es-console.state.v1::rest::conn%3Aqa::response::body');
expect(readEnvelope(key, { now: 1000 })).toBeNull(); // expiresAt <= now
expect(readEnvelope(key, { now: 999 })).toEqual(value);
```

Also test malformed JSON, wrong version, wrong route/target/resource, quota exception and `clearEnvelope`.

- [ ] **Step 2: Run tests to verify failure**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/utils/__tests__/stateEnvelope.spec.ts src/stores/__tests__/pageSession.spec.ts`

Expected: FAIL because the modules do not exist.

- [ ] **Step 3: Implement exact envelope API**

Create:

```ts
export type DraftTier = 'editor' | 'operation';
export interface DraftEnvelope<T> { version: 1; savedAt: number; expiresAt: number; scope: { route: string; target: string; resource?: string }; value: T }
export const DRAFT_TTL_MS = { editor: 7 * 24 * 3600_000, operation: 24 * 3600_000 } as const;
export function envelopeKey(route: string, target: string, resource: string | undefined, name: string): string;
export function readEnvelope<T>(key: string, scope: DraftEnvelope<T>['scope'], now?: number): T | null;
export function writeEnvelope<T>(key: string, scope: DraftEnvelope<T>['scope'], value: T, tier: DraftTier, now?: number): void;
export function clearEnvelope(key: string): void;
```

`readEnvelope` removes expired/bad entries; storage exceptions degrade to null. `writeEnvelope` uses JSON and never logs the value.

Create Pinia `usePageSessionStore` with `set/get/clear(route,target,key,value)` backed only by reactive memory; do not add persistence plugins.

- [ ] **Step 4: Extend `useDraft` without breaking existing keys**

Add an options overload:

```ts
useDraft(key, defVal, { route, target, resource, tier: 'editor', storage: 'local' | 'session' })
```

Keep the legacy two-argument form writing `es-console.draft.*` to sessionStorage so existing tests remain valid. New callers use `DraftEnvelope`; no migration is performed silently.

- [ ] **Step 5: Run tests and typecheck**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/utils/__tests__/stateEnvelope.spec.ts src/stores/__tests__/pageSession.spec.ts src/__tests__/adhocStepPersist.spec.ts && npm run typecheck`

Expected: PASS and exit code 0。

- [ ] **Step 6: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/composables/stateEnvelope.ts es-rebuild-spring-boot-starter/console/src/stores/pageSession.ts es-rebuild-spring-boot-starter/console/src/composables/urlState.ts es-rebuild-spring-boot-starter/console/src/utils/__tests__/stateEnvelope.spec.ts es-rebuild-spring-boot-starter/console/src/stores/__tests__/pageSession.spec.ts
git commit -m "feat(console): add scoped versioned draft envelopes"
```

### Task 3: Add the 60-page policy registry contract

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/state/pageStatePolicies.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/pageStatePolicies.spec.ts`
- Modify: `es-rebuild-spring-boot-starter/console/src/main.ts` only if policy validation bootstrap is needed

- [ ] **Step 1: Create the registry from the approved 60-view table**

Each entry contains `route`, `tier`, `storage`, `scope`, `secrets`, `neverRestore`; routes must match the actual `.vue` view set, not only the 52 navigation pages.

- [ ] **Step 2: Write failing coverage assertions**

```ts
expect(policyRoutes).toHaveLength(60);
expect(new Set(policyRoutes).size).toBe(60);
for (const view of actualViewFiles) expect(policyFor(view.route)).toBeDefined();
for (const p of policies) if (p.secrets.length) expect(p.storage).toBe('memory');
```

- [ ] **Step 3: Run failure and implement the exact registry**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/__tests__/pageStatePolicies.spec.ts`

Expected first run FAIL until all 60 entries are present; then PASS。

- [ ] **Step 4: Add secret sentinel checks**

Use sentinel strings `pw-sentinel`, `token-sentinel`, `body-secret-sentinel` in a storage spy and assert they never appear for Security/Xmigrate/ReindexAdvanced or default REST/DevTools/SQL bodies.

- [ ] **Step 5: Commit**

```bash
git add es-rebuild-spring-boot-starter/console/src/state/pageStatePolicies.ts es-rebuild-spring-boot-starter/console/src/__tests__/pageStatePolicies.spec.ts
git commit -m "test(console): register state policy for every view"
```

### Task 4: Verify foundation before business migration

- [ ] **Step 1:** `cd es-rebuild-spring-boot-starter/console && npm test`
- [ ] **Step 2:** `npm run typecheck && npm run build`
- [ ] **Step 3:** `cd es-rebuild-spring-boot-starter && mvn -o -Dconsole.build.skip=true test`
- [ ] **Step 4:** Record the exact test counts and commit hashes before starting Plan 2.
