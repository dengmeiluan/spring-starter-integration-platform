# Starter 启动期 Mapping 补全实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在业务应用 `client` 模式启动完成后，默认按 `@Mapping`/`@Field` 期望 mapping 对已有索引只补新增字段，并提供可快速定位的完整集成文档。

**Architecture:** 用 `MappingDeltaCalculator` 作为无 ES 依赖的纯函数，递归计算 additions/unchanged/conflicts；用 `MappingPort` 隔离 `ElasticsearchOperations`；`MappingReconciler` 负责索引级 fail-closed 对账和二次读取确认；`MappingReconcileBootstrapRunner` 在 `ApplicationReadyEvent` 后串行异步执行。配置默认 `startup/fail/skip`，仅 client 模式装配。

**Tech Stack:** Java 8, Spring Boot 2.3, Spring Data Elasticsearch 4.0.9, RestHighLevelClient/ElasticsearchOperations, JUnit 4, AssertJ, ApplicationContextRunner, Markdown。

---

## 文件职责总览

| 文件 | 职责 |
|---|---|
| `config/EsRebuildProperties.java` | 新增 `mapping.auto-register/conflict-policy/missing-index-policy` 配置和启动校验 |
| `mapping/MappingDeltaCalculator.java` | desired/actual JSON 的纯递归差异计算，不读 ES、不写日志 |
| `mapping/MappingDelta.java` / `MappingConflict.java` | additions、unchanged、conflicts、ignored 的不可变结果模型 |
| `mapping/MappingPort.java` / `ElasticsearchOperationsMappingPort.java` | ES 读 mapping、写增量 mapping、6.x type 层归一 |
| `mapping/MappingReconcileReport.java` | `UPDATED/NO_CHANGE/CONFLICT/...` 结构化结果 |
| `mapping/MappingReconciler.java` | 单索引流程、策略裁决、二次读取确认、日志摘要 |
| `config/MappingReconcileBootstrapRunner.java` | ready 后异步串行遍历 registry，仅 client 模式执行 |
| `config/EsRebuildAutoConfiguration.java` | 默认属性、client-only runner wiring、无 client 降级 |
| `META-INF/additional-spring-configuration-metadata.json` | IDE 可发现配置项和默认值 |
| `docs/integration/*` | 接入、配置、实体 mapping、desired-state、冲突排查和配置索引 |
| `README.md` / `AGENTS.md` / `console/src/data/integrationGuide.ts` | 三个用户入口指向同一套集成文档语义 |

---

### Task 1: Add mapping configuration with default-on semantics

**Files:**
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildProperties.java`
- Modify: `es-rebuild-spring-boot-starter/src/main/resources/META-INF/additional-spring-configuration-metadata.json`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/config/MappingPropertiesTest.java`

- [ ] **Step 1: Write failing property tests**

```java
@Test public void mappingDefaultsAreStartupFailSkip() {
    EsRebuildProperties p = new EsRebuildProperties();
    assertThat(p.getMapping().getAutoRegister()).isEqualTo("startup");
    assertThat(p.getMapping().getConflictPolicy()).isEqualTo("fail");
    assertThat(p.getMapping().getMissingIndexPolicy()).isEqualTo("skip");
}

@Test public void invalidValuesFailValidation() {
    EsRebuildProperties p = new EsRebuildProperties();
    p.getMapping().setConflictPolicy("ignore");
    assertThatThrownBy(p::validate).isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("conflict-policy");
}
```

- [ ] **Step 2: Run red tests**

Run: `cd es-rebuild-spring-boot-starter && mvn -o -Dtest=MappingPropertiesTest test`

Expected: FAIL because `getMapping()` and the nested type do not exist.

- [ ] **Step 3: Implement exact configuration model**

Add:

```java
private Mapping mapping = new Mapping();
public Mapping getMapping() { return mapping; }
public void setMapping(Mapping mapping) { this.mapping = mapping; }

public static class Mapping {
    private String autoRegister = "startup";
    private String conflictPolicy = "fail";
    private String missingIndexPolicy = "skip";
    // getters/setters
}
```

Extend `validate()` with exact allowed values `startup|off`, `fail|warn`, `skip|fail`; reject null/unknown values with the full property path.

- [ ] **Step 4: Add metadata entries**

Add the three properties with defaults and descriptions matching the Java defaults. Do not add a second alias or deprecated key.

- [ ] **Step 5: Run green tests and commit**

Run: `mvn -o -Dtest=MappingPropertiesTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildProperties.java es-rebuild-spring-boot-starter/src/main/resources/META-INF/additional-spring-configuration-metadata.json es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/config/MappingPropertiesTest.java
git commit -m "feat(mapping): enable startup reconcile by default"
```

### Task 2: Implement pure mapping delta calculation

**Files:**
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingConflict.java`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingDelta.java`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingDeltaCalculator.java`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/MappingDeltaCalculatorTest.java`

- [ ] **Step 1: Write the red JSON matrix**

Cover:

```java
desired = {"properties":{"code":{"type":"keyword"},"legs":{"type":"nested","properties":{"id":{"type":"keyword"}}}}}
actual  = {"properties":{"code":{"type":"keyword"},"legs":{"type":"nested"}}}
```

Expected: `code` unchanged; `legs.id` added; zero conflicts.

Add separate cases for `text→keyword`, `object→nested`, `date→long`, analyzer change, `dynamic_templates` missing/different → DYNAMIC_TEMPLATE_CONFLICT and equal → unchanged, empty properties, invalid JSON, 6.x `{_doc:{properties:...}}` wrapper.

- [ ] **Step 2: Run red tests**

Run: `mvn -o -Dtest=MappingDeltaCalculatorTest test`

Expected: FAIL because mapping package/classes do not exist.

- [ ] **Step 3: Implement immutable result types**

Use `List<String>` for unchanged/ignored paths, `Map<String,Object>` for additions, and `List<MappingConflict>` for conflicts. Copy all input collections in constructors and expose unmodifiable views.

```java
public final class MappingConflict {
    private final String path;
    private final String actualSummary;
    private final String desiredSummary;
    private final String code;
    // constructor/getters
}
```

- [ ] **Step 4: Implement recursive calculator**

Expose:

```java
public static MappingDelta calculate(String desiredJson, String actualJson)
```

Normalize only the outer 6.x type wrapper. Walk `properties` recursively. Compare `type` plus mapping-affecting parameters (`analyzer`, `search_analyzer`, `normalizer`, `format`, `index`, `doc_values`, `store`, `ignore_above`, `dynamic`). Actual-only fields are ignored; desired-only fields become additions. Invalid desired JSON returns `MAPPING_UNPARSED` through a dedicated result flag, not an exception.

- [ ] **Step 5: Run tests and commit**

Run: `mvn -o -Dtest=MappingDeltaCalculatorTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/MappingDeltaCalculatorTest.java
git commit -m "feat(mapping): calculate additive mapping deltas and conflicts"
```

### Task 3: Add `MappingPort` and ES implementation

**Files:**
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingSnapshot.java`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingPort.java`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/ElasticsearchOperationsMappingPort.java`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/ElasticsearchOperationsMappingPortTest.java`

- [ ] **Step 1: Write port contract tests**

Use mocked `ElasticsearchOperations`/`IndexOperations` to assert:

- `exists=false` returns a `MappingSnapshot` with `indexExists=false` and no mapping JSON;
- `getMapping` is normalized to `{"properties":...}`;
- `put` receives only `{ "properties": ... }`, never the full desired mapping with settings;
- exceptions propagate as `IOException`/typed port exception;
- 通过同一个 `ElasticsearchRestTemplate.execute` / RHLC 查询 alias；唯一物理目标进入 snapshot，多目标或无法证明同源客户端时 fail closed；
- `put` 只写调用方传入的具体坐标，不自行重解析 alias。

- [ ] **Step 2: Run red tests**

Run: `mvn -o -Dtest=ElasticsearchOperationsMappingPortTest test`; expected FAIL because classes do not exist.

- [ ] **Step 3: Implement port**

`MappingSnapshot` contains `exists`, logical name, the unique resolved physical name, and normalized mapping JSON. `read(String)` uses the selected operations object's same `ElasticsearchRestTemplate.execute` callback to call `GET /_alias/{encodedName}`; 404 treats the input as a direct index, while multiple top-level targets fail with `AMBIGUOUS_ALIAS_TARGET`. It then uses `IndexOperations` on the concrete physical coordinate. `put(String, String)` calls `indexOps(IndexCoordinates.of(physicalIndex)).putMapping(Document.parse(mappingJson))` exactly; it does not resolve or broadcast an alias and does not add a speculative typed-write fallback.

- [ ] **Step 4: Run tests and commit**

Run: `mvn -o -Dtest=ElasticsearchOperationsMappingPortTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/ElasticsearchOperationsMappingPortTest.java
git commit -m "feat(mapping): isolate Elasticsearch mapping read and write port"
```

### Task 4: Implement `MappingReconciler` and report semantics

**Files:**
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingReconcileReport.java`
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping/MappingReconciler.java`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/MappingReconcilerTest.java`

- [ ] **Step 1: Write failing reconciler tests**

Fake `MappingPort` and `RebuildableIndexMeta` fixtures. Assert:

1. no additions → `NO_CHANGE`, zero `put` calls;
2. three additions → one `put`, then second read, `UPDATED`;
3. default `fail` + one conflict → zero `put`, `CONFLICT`;
4. `warn` + conflict + safe addition → one put containing only safe addition;
5. missing index + skip → `SKIPPED_INDEX_MISSING`;
6. read/put/read exceptions → `FAILED_CONNECTIVITY` or `FAILED_ES` without throwing to caller;
7. desired source reports `MAPPING_FILE` versus `ANNOTATION_DERIVED`.
8. initial snapshot must contain exactly one physical target; PUT uses that target, not the alias;
9. post-write alias re-resolution must match the initial target, otherwise `POST_WRITE_TARGET_CHANGED` with no confirmed additions.

- [ ] **Step 2: Run red tests**

Run: `mvn -o -Dtest=MappingReconcilerTest test`; expected FAIL because reconciler/report do not exist.

- [ ] **Step 3: Implement report and single-index flow**

`MappingReconciler.reconcile(RebuildableIndexMeta meta)` must:

```text
source = mappingJson non-empty ? MAPPING_FILE : ANNOTATION_DERIVED marker supplied by caller
read actual
require one physical target and pin it
missing policy
calculate delta
conflict policy
put only additions to pinned physical index
read logical alias again and reject target changes
verify every added path exists
build report + log summary
```

No full mapping JSON in logs. `fail` is index-level no-write; `warn` filters conflict paths from additions before put.

- [ ] **Step 4: Run tests and commit**

Run: `mvn -o -Dtest=MappingReconcilerTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/mapping/MappingReconcilerTest.java
git commit -m "feat(mapping): reconcile startup mappings with fail-closed conflicts"
```

### Task 5: Wire the client-only ApplicationReady runner

**Files:**
- Create: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/MappingReconcileBootstrapRunner.java`
- Modify: `es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/config/MappingReconcileWiringTest.java`

- [ ] **Step 1: Write failing wiring tests**

Using `ApplicationContextRunner`, assert:

- `mode=client` + default mapping config + `ElasticsearchOperations` creates runner;
- `mode=console` does not create runner;
- `auto-register=off` does not execute runner;
- no `ElasticsearchOperations` creates a safe no-client result and does not fail context creation;
- default properties are `startup/fail/skip`.

- [ ] **Step 2: Run red tests**

Run: `mvn -o -Dtest=MappingReconcileWiringTest test`; expected FAIL because runner/wiring do not exist.

- [ ] **Step 3: Implement runner**

Runner constructor receives `ListableBeanFactory`, `IndexMetaRegistry`, `EntityMappingDeriver`, and `EsRebuildProperties`. On ready, use one daemon single-thread executor. At `runOnce`, call `getBeanNamesForType(ElasticsearchOperations.class, true, false)` without eager initialization: 0 candidates → `SKIPPED_NO_CLIENT`; exactly 1 → resolve by Bean name; more than 1 → `AMBIGUOUS_CLIENT` even when one candidate has `@Primary`. For each meta, select `declaredOrDerived`; skip when null; call reconciler; log one summary. Do not use QuoteHub `ControlClusterResolver`, `EsIndexAdmin`, or remote target router.

- [ ] **Step 4: Wire only in client mode**

Add a top-level `@Bean` with:

```java
@ConditionalOnProperty(prefix = "es.rebuild", name = "mode", havingValue = "client", matchIfMissing = true)
@ConditionalOnProperty(prefix = "es.rebuild.mapping", name = "auto-register", havingValue = "startup", matchIfMissing = true)
```

Inject `ListableBeanFactory`; do not resolve `ElasticsearchOperations` during context creation. `runOnce` performs the non-eager 0/1/>1 selection above. Keep console nested configuration unchanged.

- [ ] **Step 5: Run tests and commit**

Run: `mvn -o -Dtest=MappingReconcileWiringTest,ClientModeWiringTest test`.

```bash
git add es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/config es-rebuild-spring-boot-starter/src/main/java/com/innodealing/es/rebuild/mapping es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/config/MappingReconcileWiringTest.java
git commit -m "feat(mapping): run startup reconciliation in client mode"
```

### Task 6: Add integration documentation index and update existing entry points

**Files:**
- Create: `es-rebuild-spring-boot-starter/docs/integration/README.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/quickstart.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/mapping-auto-register.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/entity-mapping.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/desired-state-to-quotehub.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/configuration-reference.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/troubleshooting.md`
- Create: `es-rebuild-spring-boot-starter/docs/integration/mapping-conflict-to-adhoc.md`
- Modify: `es-rebuild-spring-boot-starter/README.md`
- Modify: `es-rebuild-spring-boot-starter/AGENTS.md`
- Modify: `es-rebuild-spring-boot-starter/console/src/data/integrationGuide.ts`
- Create: `es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/docs/IntegrationDocsContractTest.java`

- [ ] **Step 1: Write documentation contract test**

Assert all seven files exist and README/AGENTS/integration guide contain these exact terms:

```text
/internal/es/index/desired-state.html
es.rebuild.mapping.auto-register
MappingReconcile
conflict-policy
USE_ADHOC_REBUILD
```

Also assert no unfinished placeholder tokens and balanced Markdown fences.

- [ ] **Step 2: Run red test**

Run: `mvn -o -Dtest=IntegrationDocsContractTest test`; expected FAIL because the docs directory/files do not exist and current entry points do not mention the new default.

- [ ] **Step 3: Write the indexed docs**

`docs/integration/README.md` must be the first screen with a table linking all seven pages. `quickstart.md` shows dependency, `@Document`, startup log and desired-state page. `mapping-auto-register.md` shows default-on behavior, source priority, allowed additions and forbidden type changes. `entity-mapping.md` includes `Keyword`, `Text`, `Nested`, analyzer examples and explicitly states `List<Pojo>` alone is not nested. `desired-state-to-quotehub.md` shows copy → select real target → Adhoc → validate → run. `troubleshooting.md` indexes every result status/log keyword. `mapping-conflict-to-adhoc.md` shows current/desired type and the safe rebuild path.

- [ ] **Step 4: Update existing entry points with short links**

Add a prominent “集成文档索引” link near the client-mode section in README/AGENTS. Add one `integration` section near the top of `integrationGuide.ts` with the same seven links and the default config snippet; do not duplicate long explanations in TypeScript.

- [ ] **Step 5: Run docs test and commit**

Run: `mvn -o -Dtest=IntegrationDocsContractTest test`.

```bash
git add es-rebuild-spring-boot-starter/docs/integration es-rebuild-spring-boot-starter/README.md es-rebuild-spring-boot-starter/AGENTS.md es-rebuild-spring-boot-starter/console/src/data/integrationGuide.ts es-rebuild-spring-boot-starter/src/test/java/com/innodealing/es/rebuild/docs/IntegrationDocsContractTest.java
git commit -m "docs(es-rebuild): add indexed mapping integration guide"
```

### Task 7: Full verification and release handoff

- [ ] Run targeted Java suite: `mvn -o -Dtest=MappingPropertiesTest,MappingDeltaCalculatorTest,ElasticsearchOperationsMappingPortTest,MappingReconcilerTest,MappingReconcileWiringTest,IntegrationDocsContractTest test`; expected all PASS.
- [ ] Run full starter test: `cd es-rebuild-spring-boot-starter && mvn -o test`; if the parent is not cached, rerun without `-o`.
- [ ] Run frontend checks because `integrationGuide.ts` changed: `cd console && npm test && npm run typecheck && npm run build`.
- [ ] Run `mvn clean package` with the real front-end build; verify `BOOT-INF/` count is `0` and the new Java classes are present in the jar.
- [ ] Start a client-mode fixture with an existing index and new `@Field(type=Keyword)` field; verify `[MappingReconcile] ... status=UPDATED`, then restart and verify `NO_CHANGE`.
- [ ] Start a conflict fixture (`object` current, `nested` desired); verify no PUT occurs and log contains `CONFLICT` + `USE_ADHOC_REBUILD`.
- [ ] Verify a missing index produces `SKIPPED_INDEX_MISSING`, not auto-created index.
- [ ] Confirm the existing unrelated changes remain untouched: `git status --short -- infra-w3-audit/run_quotehub_with_env.py infra-w3-audit/__pycache__`.
