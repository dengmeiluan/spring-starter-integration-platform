# ES Console Global Search and Result Navigation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** 建设全局页面/区块/最近现场搜索浮层，并让响应、JSON 树、Mapping 树、任务树和列表搜索具备 N/M、活动命中、上下导航、自动展开和可靠滚动定位。

**Architecture:** 静态页面和显式 anchor 组成内存 registry；全局浮层只导航，不索引正文或执行写操作；页面通过 `useSearchNavigation` 消费 route anchor；页面内 `useFindNavigator` 统一管理命中和定位。虚拟/分页列表通过 `ensureVisible` 先物化再滚动。

**Tech Stack:** Vue 3, TypeScript, Vue Router, Pinia, Vitest, happy-dom, existing Monaco Find Controller。

---

### Task 1: Add search types, registry and pure matching

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/search/searchTypes.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/search/pageSearchRegistry.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/search/searchMatch.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/utils/__tests__/searchMatch.spec.ts`

- [ ] **Step 1: Write failing tests**

Cover title exact/prefix/keyword/path ranking, Chinese case-insensitive substring, stable tie order, route/query/hash encoding, target/resource fields and rejection of editor body/password/token inputs.

- [ ] **Step 2: Run red tests**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/utils/__tests__/searchMatch.spec.ts`; expected FAIL because modules do not exist.

- [ ] **Step 3: Implement registry and matching**

Register all 52 contract pages plus the 8 non-navigation views (`Forbidden`, `NotFound`, `Overview` is already contract-backed; use actual route set as the source). Add first-batch anchors: `adhoc-rebuild.editors`, `adhoc-rebuild.monitor`, `mapping.fields`, `rest.response`, `task-tree.tasks`, `tasks.list`, `json-tree.root`.

Implement deterministic scoring: exact title 1000, title prefix 700, keyword 500, subtitle 300, route 200; stable tie by registry order. Never read component refs or arbitrary response strings in the matcher.

- [ ] **Step 4: Run tests and commit**

Run: `npx vitest run src/utils/__tests__/searchMatch.spec.ts`.

```bash
git add es-rebuild-spring-boot-starter/console/src/search es-rebuild-spring-boot-starter/console/src/utils/__tests__/searchMatch.spec.ts
git commit -m "feat(console): add page and anchor search registry"
```

### Task 2: Implement `useFindNavigator` and route anchor consumer

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/composables/useFindNavigator.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/composables/useSearchNavigation.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/composables/__tests__/useFindNavigator.spec.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/composables/__tests__/useSearchNavigation.spec.ts`

- [ ] **Step 1: Write failing tests**

Test `next/previous` cycling, current reset on query change, `ensureVisible` before `scrollIntoView`, virtual `index` path, target mismatch rejection, one-time query removal and NOT_FOUND/TARGET_UNAVAILABLE results.

- [ ] **Step 2: Run red tests**

Run: `npx vitest run src/composables/__tests__/useFindNavigator.spec.ts src/composables/__tests__/useSearchNavigation.spec.ts`; expected FAIL.

- [ ] **Step 3: Implement exact navigation sequence**

`locate(index)` awaits `ensureVisible`, `nextTick`, calls `scrollIntoView({block:'center',inline:'nearest'})`, sets `data-find-current="true"` and focus ring; `useSearchNavigation` consumes `searchAnchor/searchResource` query, calls registered locate, then `router.replace` removes only one-time navigation params.

- [ ] **Step 4: Run tests and commit**

Run: `npx vitest run src/composables/__tests__/useFindNavigator.spec.ts src/composables/__tests__/useSearchNavigation.spec.ts`.

```bash
git add es-rebuild-spring-boot-starter/console/src/composables/useFindNavigator.ts es-rebuild-spring-boot-starter/console/src/composables/useSearchNavigation.ts es-rebuild-spring-boot-starter/console/src/composables/__tests__
git commit -m "feat(console): add shared find and anchor navigation"
```

### Task 3: Build `GlobalSearchOverlay` and shortcut split

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/components/GlobalSearchOverlay.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/App.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/CmdPalette.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/SideNav.vue`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/globalSearchOverlay.spec.ts`

- [ ] **Step 1: Write failing component tests**

Assert Ctrl/Cmd+K opens only when focus is not input/textarea/contenteditable/Monaco; results show type/breadcrumb/target; arrows move active result; Enter performs route navigation; Escape closes; no write command is rendered.

- [ ] **Step 2: Run red tests**

Run: `npx vitest run src/__tests__/globalSearchOverlay.spec.ts`; expected FAIL.

- [ ] **Step 3: Implement overlay**

Use existing focus-trap/modal styling. Results are grouped Page/Anchor/Recent, `role=listbox`, active result `aria-selected`, and visible footer `↑↓ 选择 · Enter 打开 · Esc 关闭`. Navigation payload includes target/resource/query/hash but never body.

Split App shortcut handling: leave Monaco/native input shortcuts untouched; open global overlay on `Ctrl/Cmd+K` otherwise. SideNav `/` keeps local nav search.

- [ ] **Step 4: Run tests and commit**

Run: `npx vitest run src/__tests__/globalSearchOverlay.spec.ts src/__tests__/pageAccess.spec.ts`.

```bash
git add es-rebuild-spring-boot-starter/console/src/components/GlobalSearchOverlay.vue es-rebuild-spring-boot-starter/console/src/App.vue es-rebuild-spring-boot-starter/console/src/components/CmdPalette.vue es-rebuild-spring-boot-starter/console/src/components/SideNav.vue es-rebuild-spring-boot-starter/console/src/__tests__/globalSearchOverlay.spec.ts
git commit -m "feat(console): add global page search overlay"
```

### Task 4: Integrate first-batch result locating

**Files:** `RestView.vue`, `JsonTree.vue`, `MappingFieldTree.vue`, `TaskTreeView.vue`, `TasksView.vue`, and their tests.

- [ ] **Step 1:** Add red tests for REST 3/24 current match, JsonTree deep ancestor expansion, MappingFieldTree nested field anchor, TaskTree task anchor and filtered list first-match scroll.
- [ ] **Step 2:** Run affected tests and record each failure.
- [ ] **Step 3:** Replace RestView `markHtml` counter with match spans carrying stable ids/current class and `useFindNavigator`; expose previous/next controls and Enter/Shift+Enter.
- [ ] **Step 4:** Make JsonTree/MappingFieldTree collect stable path matches, expand ancestors before locate, and call the shared navigator; preserve safe VNode highlighting rather than `v-html` for JsonTree.
- [ ] **Step 5:** Add task/list `data-search-id`, active row, and ensure-visible functions; Enter only triggers existing safe row navigation, never delete/cancel directly.
- [ ] **Step 6:** Run `npx vitest run src/__tests__/restComments.spec.ts src/__tests__/mappingEmptyState.spec.ts src/__tests__/clusterThreeState.spec.ts src/composables/__tests__/useFindNavigator.spec.ts && npm run typecheck` and commit.

### Task 5: Integrate second/third-batch anchors and registry gate

**Files:** second-batch list views, editor/result views, `src/__tests__/searchRegistry.spec.ts`, `src/data/integrationGuide.ts`.

- [ ] **Step 1:** Add one anchor and one locate test per page group before changing UI.
- [ ] **Step 2:** Add registry contract: every actual view route has page entry; every first/second batch anchor is unique; locate cannot call write APIs; dynamic resources declare not-found branch.
- [ ] **Step 3:** Migrate list views to `FindMatch[]` with stable ids and virtual/pagination `ensureVisible` where applicable.
- [ ] **Step 4:** Keep editor bodies out of global index; expose only editor section anchor and let Monaco handle Ctrl+F.
- [ ] **Step 5:** Run `npx vitest run src/__tests__/searchRegistry.spec.ts src/__tests__/globalSearchOverlay.spec.ts` and commit each page group.

### Task 6: Documentation and real-browser verification

- [ ] Add global search and page-anchor usage to `README.md`, `AGENTS.md`, and `integrationGuide.ts`.
- [ ] Run `cd es-rebuild-spring-boot-starter/console && npm test && npm run typecheck && npm run build`.
- [ ] Run browser checks at 1440, 1000 and 900 widths: global search to Adhoc, Mapping field anchor, task anchor, REST 3/24 navigation, stale target/resource errors.
- [ ] Run starter `mvn -o clean package`, verify `BOOT-INF/` count 0, and confirm QuoteHub embeds the built starter version.
