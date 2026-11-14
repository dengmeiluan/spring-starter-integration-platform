# ES Console Target-Aware Adhoc Rebuild Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** 让托管重建从 QuoteHub 当前选中集群捕获目标，并让所有异步 ES 操作、锁和作业恢复都固定到该目标。

**Architecture:** `/prepare` 与 `/start` 成为数据面入口，服务端从已鉴权 router scope 捕获 target；job 保存 targetId，worker 用 `TargetScope` 恢复；status/jobs/abort/confirm 按 job target 执行控制面查找后再进入目标 scope。锁 key 使用 `target::<logicalIndex>`，不把不同集群的同名索引混在一起。

**Tech Stack:** Java 8, Spring MVC interceptor, RestHighLevelClient, ThreadLocal scope, JUnit 4, Spring Boot ApplicationContextRunner。

---

### Task 1: Make `EsClientRouter` scope-safe

**Files:**
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/multicluster/EsClientRouter.java`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/multicluster/EsClientRouterScopeTest.java`

- [ ] **Step 1: Write failing scope tests**

Test `openScope("conn-a")` sets `currentTarget=conn-a`, nested `openScope("conn-b")` restores `conn-a`, closing outer restores host/null; also test unknown conn fails before client fallback and `try-with-resources` clears after exception.

- [ ] **Step 2: Run test to verify failure**

Run: `cd es-rebuild-spring-boot-starter && mvn -o -Dtest=EsClientRouterScopeTest test`

Expected: FAIL because `TargetScope/openScope` are absent.

- [ ] **Step 3: Implement exact scope API**

```java
public TargetScope openScope(String connId) {
    String previous = TARGET.get();
    bind(connId);
    return () -> { if (previous == null) TARGET.remove(); else TARGET.set(previous); };
}
public interface TargetScope extends AutoCloseable { @Override void close(); }
public String requireCapturedTarget() { return TARGET.get() == null ? HOST : TARGET.get(); }
```

Keep `current()` host behavior for existing control callers; `openScope` must not catch `IllegalArgumentException` or fall back host.

- [ ] **Step 4: Run test and commit**

Run: `mvn -o -Dtest=EsClientRouterScopeTest test`

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/multicluster/EsClientRouter.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/multicluster/EsClientRouterScopeTest.java
git commit -m "feat(adhoc): add scoped target propagation"
```

### Task 2: Route Adhoc prepare/start through target interceptor

**Files:**
- Modify: `.../multicluster/EsTargetInterceptor.java`
- Modify: `.../config/EsRebuildAutoConfiguration.java`
- Modify: `.../console/src/api.ts`
- Modify: `.../console/src/App.vue`
- Create: `.../src/test/java/com/innodealing/es/rebuild/multicluster/AdhocTargetInterceptorTest.java`

- [ ] **Step 1: Add red interceptor matrix**

Assert `/adhoc-rebuild/prepare` and `/adhoc-rebuild/start` bind remote target and enforce `CONN_NOT_FOUND`, `CONN_FORBIDDEN`, `HOST_DISABLED`; assert `/status`, `/jobs`, `/abort`, `/confirm-switch` remain control-plane and clear router target.

- [ ] **Step 2: Run red test**

Run: `mvn -o -Dtest=AdhocTargetInterceptorTest test`

Expected: remote Adhoc requests currently clear target and test fails.

- [ ] **Step 3: Implement data-plane predicate**

Add an exact helper:

```java
boolean dataPlane = uri.contains("/cluster/") || uri.contains("/insight")
    || uri.contains("/config-lab/validate")
    || uri.endsWith("/adhoc-rebuild/prepare")
    || uri.endsWith("/adhoc-rebuild/start");
```

Do not classify generic `/adhoc-rebuild` or job status endpoints as data-plane.

- [ ] **Step 4: Remove `/adhoc-rebuild` from `HOST_ONLY` and send target headers**

`api.ts` already adds `X-Es-Target` globally; the backend interceptor must now consume it. In `App.vue`, leave `/xmigrate`, `/security`, `/config-drift`, `/system` host-only and remove only `/adhoc-rebuild`.

- [ ] **Step 5: Run tests and commit**

Run: `mvn -o -Dtest=AdhocTargetInterceptorTest,ClientModeWiringTest test` and `cd console && npx vitest run src/__tests__/api.headers.spec.ts src/__tests__/pageAccess.spec.ts`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/multicluster/EsTargetInterceptor.java es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java es-rebuild-spring-boot-starter/console/src/api.ts es-rebuild-spring-boot-starter/console/src/App.vue es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/multicluster/AdhocTargetInterceptorTest.java
git commit -m "feat(adhoc): route prepare and start to selected target"
```

### Task 3: Persist target identity in job and all stores

**Files:**
- Modify: `.../adhoc/AdhocRebuildJob.java`
- Modify: `.../adhoc/EsAdhocJobStore.java`
- Modify: `.../adhoc/JdbcAdhocJobStore.java`
- Modify: `.../adhoc/InMemoryAdhocJobStore.java`
- Modify: `.../adhoc/AdhocJobStore.java` only for documented compatibility if required
- Create/modify: `.../src/test/java/com/innodealing/es/rebuild/adhoc/AdhocTargetPersistenceTest.java`

- [ ] **Step 1: Write failing round-trip tests**

Construct a job with `targetId=conn:qa`, `targetNameSnapshot=QA`, `targetEsVersionSnapshot=6.7.2`; assert `toMap`, ES JSON, JDBC H2 save/find/list and in-memory save/find all retain these fields. Assert a legacy map with no target reads as `host`.

- [ ] **Step 2: Run red test**

Run: `mvn -o -Dtest=AdhocTargetPersistenceTest test`; expected FAIL because current job has no target fields.

- [ ] **Step 3: Implement immutable target fields and compatible constructors**

Add a new full constructor ending in `String targetId, String targetNameSnapshot, String targetEsVersionSnapshot`; keep the old constructor delegating with `host` so existing tests compile. Add getters and `toMap` fields. Store serializers must use `getOrDefault("targetId", "host")` on read.

- [ ] **Step 4: Add JDBC schema migration without destroying existing rows**

Use `ALTER TABLE ... ADD COLUMN` guarded by metadata checks for `target_id`, `target_name`, `target_es_version`; existing deployments keep old rows as host. ES store mapping adds the same fields and accepts dynamic false only after explicit mapping update.

- [ ] **Step 5: Run tests and commit**

Run: `mvn -o -Dtest=AdhocTargetPersistenceTest,AdhocJobStoreWiringTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/adhoc es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/adhoc
git commit -m "feat(adhoc): persist target identity with jobs"
```

### Task 4: Execute and lock by job target

**Files:**
- Modify: `.../adhoc/AdhocRebuildService.java`
- Modify: `.../lock/RebuildLockStore.java` only if key helper is added
- Create: `.../src/test/java/com/innodealing/es/rebuild/adhoc/AdhocTargetExecutionTest.java`

- [ ] **Step 1: Write failing execution tests**

Use a recording `EsClientRouter`/admin stub. Assert prepare uses current remote; start captures `conn-a`; worker runs on a different thread but recording client is still `conn-a`; changing header/target on a later status request does not affect the job. Assert abort and confirm use the job target.

- [ ] **Step 2: Run red test**

Run: `mvn -o -Dtest=AdhocTargetExecutionTest test`; expected FAIL because service uses `controlClusterResolver::client` and no target field.

- [ ] **Step 3: Inject router and add job target scope**

Change auto-configuration `adhocRebuildService` to pass `EsClientRouter`; use `router.requireCapturedTarget()` in `start`, construct the job with target snapshot, and wrap `run(job,...)`, abort write-block release, and final switch in `try (TargetScope ignored = router.openScope(job.getTargetId()))`.

- [ ] **Step 4: Isolate locks by target**

Add one pure helper:

```java
static String lockKey(String targetId, String logicalName) {
    return (targetId == null || targetId.trim().isEmpty() ? "host" : targetId.trim()) + "::" + logicalName;
}
```

Every acquire/renew/get/release/forceRelease call uses the helper and logs both target and logical name. Different targets must not conflict; same target must conflict.

- [ ] **Step 5: Add fail-closed target errors**

If a job target is missing, set `TARGET_UNAVAILABLE`, do not call host client, preserve job input for diagnostics, and return a structured controller error for prepare/start. If write-block release fails because target disappeared, report the target id and manual recovery action.

- [ ] **Step 6: Run tests, package and commit**

Run: `mvn -o -Dtest=AdhocTargetExecutionTest,AdhocRebuildLockTest,ClientModeWiringTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/adhoc/AdhocRebuildService.java es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/lock es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/adhoc/AdhocTargetExecutionTest.java
git commit -m "fix(adhoc): keep async execution on captured target"
```

### Task 5: Verify the backend target chain

- [ ] `cd es-rebuild-spring-boot-starter && mvn -o test`
- [ ] `mvn -o package`
- [ ] Verify `BOOT-INF/` count is zero in the produced jar.
- [ ] Run the three-target QuoteHub smoke: host, QA 6.7.2 and a second connection; record request target, job target, lock key and final alias target.
