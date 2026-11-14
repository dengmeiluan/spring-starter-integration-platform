# ES Console 60-Page State Migration and Documentation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** 将批准的 60-view 策略逐批落地，保证草稿跨会话恢复、按 target/resource 隔离、敏感态不落盘，并补齐 desired-state 到 QuoteHub 的说明。

**Architecture:** 先迁写操作和基线型页面，再迁普通编辑页，最后迁 REST/DevTools/SQL 的 session 默认路径。每个页面用 `DraftEnvelope` 或 `pageSession`，服务端事实型页面只保存 change-set + fingerprint。

**Tech Stack:** Vue 3, Pinia, TypeScript, Vitest, Monaco, Markdown/TypeScript integration guide。

---

### Task 1: Add shared recovery banner and baseline conflict helpers

**Files:**
- Create: `es-rebuild-spring-boot-starter/console/src/components/RestoredDraftBanner.vue`
- Create: `es-rebuild-spring-boot-starter/console/src/utils/baselineDraft.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/draftRecovery.spec.ts`

- [ ] **Step 1: Write failing tests**

Assert banner shows saved time, target and “丢弃草稿”; baseline helper returns `replay` for equal fingerprint, `conflict` for changed fingerprint and `missing` for missing resource.

- [ ] **Step 2: Run red tests**

Run: `cd es-rebuild-spring-boot-starter/console && npx vitest run src/__tests__/draftRecovery.spec.ts`; expected FAIL because files do not exist.

- [ ] **Step 3: Implement**

`RestoredDraftBanner` emits `discard` only; it never submits. `baselineDraft.ts` exports `fingerprint(value)`, `classify(saved,current)` and `replayChangeSet(current, changes)` with deterministic JSON key ordering.

- [ ] **Step 4: Run tests and commit**

Run: `npx vitest run src/__tests__/draftRecovery.spec.ts`.

```bash
git add es-rebuild-spring-boot-starter/console/src/components/RestoredDraftBanner.vue es-rebuild-spring-boot-starter/console/src/utils/baselineDraft.ts es-rebuild-spring-boot-starter/console/src/__tests__/draftRecovery.spec.ts
git commit -m "feat(console): add draft recovery and baseline conflict primitives"
```

### Task 2: Migrate high-risk write forms

**Files:** `AdhocRebuildView.vue`, `AliasesView.vue`, `ConfigValidatorView.vue`, `IndexSettingsView.vue`, `MappingView.vue`, `MappingDesignerView.vue`, `TemplatesView.vue`, `SearchTemplatesView.vue`, `IlmView.vue`, `LifecycleView.vue`, `SnapshotsView.vue`, `BulkEditorView.vue`, `UpdateByQueryView.vue`, `ReindexAdvancedView.vue`, `XmigrateView.vue`, `SynonymsManagerView.vue` plus their existing tests.

- [ ] **Step 1: Add one red persistence test per page group**

For each group, mount → fill a non-default field → unmount → remount with the same target/resource → assert value and recovery banner. Add a second test with another target and assert the first value is not shown.

- [ ] **Step 2: Run the grouped red tests**

Run the exact affected spec files with `npx vitest run`; expected failures identify missing migration points.

- [ ] **Step 3: Migrate using the approved tiers**

Use `operation` (24h) for write forms; save only serializable non-secret fields. For IndexSettings/Mapping/Templates/ILM/Lifecycle/Synonyms save `changeSet + baselineFingerprint`, reload server state, and show conflict before enabling submit. Keep all confirmation refs false on restore.

`XmigrateView` must delete its legacy `es_xm_form_draft` after reading valid data once, rewrite non-secret fields into the scoped envelope, and leave `conn.password`/`resumeConn.password` in `pageSession` only.

- [ ] **Step 4: Run grouped tests and typecheck**

Run: `npx vitest run src/__tests__/adhocStepPersist.spec.ts src/__tests__/adhocDiffWiring.spec.ts src/__tests__/dataThreeState.spec.ts src/__tests__/rebuildThreeState.spec.ts && npm run typecheck`.

- [ ] **Step 5: Commit by page group**

Use separate commits for `adhoc`, `config/index`, `templates/protect`, and `data/reindex/migrate`; do not combine all 17 views in one commit.

### Task 3: Migrate ordinary editors and scoped preferences

**Files:** `AnalyzerLabView.vue`, `AnalyzeView.vue`, `BoostTunerView.vue`, `BrowserView.vue`, `DiffEditorView.vue`, `DslQueryView.vue`, `LuceneQueryView.vue`, `MatchMatrixView.vue`, `PainlessLabView.vue`, `ProfileFlameView.vue`, `QueryHubView.vue`, `QueryXrayView.vue`, `RankDebugView.vue`, `ReindexPreviewView.vue`, `ScoreExplainView.vue`, `SearchSandboxView.vue`, `SystemView.vue`, `WorkspaceView.vue`.

- [ ] **Step 1:** Add restore tests for one short text and one JSON/DSL editor per group; assert 7-day TTL and target separation.
- [ ] **Step 2:** Replace fixed `useDraft` keys with route/target/resource envelope options; preserve URL state for shareable index/query filters.
- [ ] **Step 3:** Keep API result, loading, error, PIT id and confirmation state out of drafts; successful save/run clears only the corresponding operation draft.
- [ ] **Step 4:** Run `npx vitest run src/__tests__/monacoLanguagePenetration.spec.ts src/__tests__/dslAssistPenetration.spec.ts src/__tests__/luceneInputPenetration.spec.ts src/__tests__/draftRecovery.spec.ts && npm run typecheck`.
- [ ] **Step 5:** Commit by editor family.

### Task 4: Migrate REST/DevTools/SQL and sensitive memory boundaries

**Files:** `RestView.vue`, `DevToolsView.vue`, `SqlConsoleView.vue`, `SqlBridgeView.vue`, `WorkspaceView.vue`, `SecurityView.vue`, `pageSession.ts` tests.

- [ ] **Step 1:** Add red storage spy tests that type `pw-sentinel`, `token-sentinel`, and `body-secret-sentinel`; assert they never enter localStorage for default flows.
- [ ] **Step 2:** Keep REST/DevTools/SQL body in sessionStorage by default; add an explicit “跨会话保存” control requiring a warning and save name, and never save values containing password/token/authorization heuristics.
- [ ] **Step 3:** Ensure Security, Xmigrate and ReindexAdvanced credentials remain memory-only across refresh; route changes may preserve them only in `pageSession`.
- [ ] **Step 4:** Run `npx vitest run src/__tests__/restComments.spec.ts src/__tests__/devtoolsSmartAssist.spec.ts src/__tests__/monacoLanguagePenetration.spec.ts src/stores/__tests__/pageSession.spec.ts`.
- [ ] **Step 5:** Commit.

### Task 5: Update docs and embedded guide

**Files:** `es-rebuild-spring-boot-starter/README.md`, `es-rebuild-spring-boot-starter/AGENTS.md`, `es-rebuild-spring-boot-starter/console/src/data/integrationGuide.ts`.

- [ ] **Step 1:** Add the exact `/internal/es/index/desired-state.html` → copy → QuoteHub → select target → Adhoc → validate → monitor flow.
- [ ] **Step 2:** Document restored-draft TTLs, target/resource isolation, discard action, baseline conflict and password non-restoration.
- [ ] **Step 3:** Add a “低级错误防回归” checklist: tag switch, refresh, target switch, secret storage probe, stale draft and job target display.
- [ ] **Step 4:** Run Markdown link/fence checks and `npx vitest run src/__tests__/integrationGuide.spec.ts`.
- [ ] **Step 5:** Commit docs.

### Task 6: Full page-state verification

- [ ] `cd es-rebuild-spring-boot-starter/console && npm test`
- [ ] `npm run typecheck && npm run build`
- [ ] Three browser sessions: same target refresh, target A→B→A, close/reopen browser with 24h/7d drafts.
- [ ] Confirm no sentinel secret in URL, sessionStorage, localStorage or console logs.
