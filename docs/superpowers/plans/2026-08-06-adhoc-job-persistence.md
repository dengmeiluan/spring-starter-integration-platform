# B 组:托管重建作业持久化 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把托管重建作业从内存态(重启丢失)升级为可插拔持久化,照 starter 已有审计 SPI 抄一套 `AdhocJobStore`。

**Architecture:** 定义 `AdhocJobStore` SPI 接口 + 三实现(Es/Jdbc/内存),完全对齐现有 `ConsoleOpsAuditStore` 三件套的结构与装配。`AdhocRebuildService` 现有 `jobs` ConcurrentHashMap **保留作一级缓存**,在状态写入点插一行 `store.save(job)`、查询点内存未命中时回落 store。契约红线:持久化失败只记日志、绝不上抛,重建该跑还跑。

**Tech Stack:** Java 8 + Spring Boot,ES RestHighLevelClient(Es 实现)、JdbcTemplate/DataSource(Jdbc 实现)。

## Global Constraints

- 后端测试只允许 `spring-boot-test` + `assertj-core`(test scope,**不写 version**)+ 已有 `junit` 4.13.2。
- **复用** `es.rebuild.console.store` 开关(审计已用),不新造开关。
- 内存 Map 保留作一级缓存,不删。
- **契约红线**:`AdhocJobStore.save` 失败只记日志不上抛,重建流程不受影响。
- 不破坏 starter「宿主零 ES 依赖假设」:Es 实现走已有 ES 客户端,Jdbc 仅在宿主有 DataSource 时装配,都无则内存保底(`@ConditionalOnMissingBean`)。
- 编排逻辑(reindex/追平/切换/锁)一行不动,只在状态写入/查询点插桩。
- Maven 增量编译会说谎,一律 `mvn -o clean test`;javac 默认 GBK,新增文件注释保持能正确编码(跟现有中文 javadoc 文件同款即可)。
- git commit 带 pathspec;`docs/` git add 带 `-f`。

## File Structure

- Create `.../adhoc/AdhocJobStore.java`:SPI 接口(save/find/listRecent)。
- Create `.../adhoc/InMemoryAdhocJobStore.java`:内存实现(包住现有 ConcurrentHashMap 语义,保底)。
- Create `.../adhoc/EsAdhocJobStore.java`:落 ES 索引 `.es_rebuild_adhoc_jobs`(照 `EsConsoleOpsAuditStore`)。
- Create `.../adhoc/JdbcAdhocJobStore.java`:落宿主表 `es_rebuild_adhoc_job`(照 `JdbcConsoleOpsAuditStore`)。
- Modify `.../adhoc/AdhocRebuildService.java`:注入 `AdhocJobStore`,状态写入点插 save、查询点回落。
- Modify `.../config/EsRebuildAutoConfiguration.java`:装配三选一(照审计 316-327 行)。
- Modify `.../adhoc/AdhocRebuildJob.java`:若无 getter 需补(序列化需要)。
- Tests:`AdhocJobStoreContractTest`(内存)、`JdbcAdhocJobStoreTest`、`AdhocJobStoreWiringTest`、`AdhocPersistNeverBreaksRebuildTest`。

## 参照的现有实现(照抄,不发明)

- 接口:`.../auth/ConsoleOpsAuditStore.java`(契约红线注释、SPI javadoc)。
- Jdbc:`.../auth/JdbcConsoleOpsAuditStore.java`(`TABLE` 常量、`schemaReady` volatile、`ensureSchema` 幂等建表、异步 executor)。
- Es:`.../auth/EsConsoleOpsAuditStore.java`(首次用时建索引 + mapping)。
- 装配:`EsRebuildAutoConfiguration.java:316-327`(`store=jdbc` 且无 DataSource → 抛 `IllegalStateException`;`@ConditionalOnMissingBean` 让位宿主自定义)。

---

## Task 1: `AdhocJobStore` SPI 接口 + 内存实现

**Files:**
- Create: `src/main/java/com/innodealing/es/rebuild/adhoc/AdhocJobStore.java`
- Create: `src/main/java/com/innodealing/es/rebuild/adhoc/InMemoryAdhocJobStore.java`
- Test: `src/test/java/com/innodealing/es/rebuild/adhoc/AdhocJobStoreContractTest.java`

**Interfaces:**
- Produces:
  - `interface AdhocJobStore { void save(AdhocRebuildJob job); Optional<AdhocRebuildJob> find(String jobId); List<AdhocRebuildJob> listRecent(int limit); }`
  - `class InMemoryAdhocJobStore implements AdhocJobStore`(内部 `ConcurrentHashMap<String, AdhocRebuildJob>`)。

- [ ] **Step 1: 写失败测试**

`AdhocJobStoreContractTest.java`:
```java
package com.innodealing.es.rebuild.adhoc;

import org.junit.Test;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;

public class AdhocJobStoreContractTest {
    private AdhocRebuildJob job(String id, String status) {
        // 用 AdhocRebuildJob 现有构造(见 AdhocRebuildService:351 的构造调用形态);
        // 若字段私有无构造,本 Task Step 3 里补最小构造/setter。
        AdhocRebuildJob j = AdhocRebuildJob.minimal(id);   // 见 Step 3
        j.setStatus(status);
        return j;
    }

    @Test
    public void saveThenFindReturnsSameJob() {
        InMemoryAdhocJobStore store = new InMemoryAdhocJobStore();
        store.save(job("j1", "RUNNING"));
        Optional<AdhocRebuildJob> got = store.find("j1");
        assertThat(got).isPresent();
        assertThat(got.get().getStatus()).isEqualTo("RUNNING");
    }

    @Test
    public void findMissingReturnsEmpty() {
        assertThat(new InMemoryAdhocJobStore().find("nope")).isEmpty();
    }

    @Test
    public void listRecentReturnsUpToLimitNewestFirst() {
        InMemoryAdhocJobStore store = new InMemoryAdhocJobStore();
        store.save(job("a", "SUCCEEDED"));
        store.save(job("b", "SUCCEEDED"));
        store.save(job("c", "SUCCEEDED"));
        assertThat(store.listRecent(2)).hasSize(2);
    }

    @Test
    public void saveIsUpsertNotDuplicate() {
        InMemoryAdhocJobStore store = new InMemoryAdhocJobStore();
        store.save(job("j1", "RUNNING"));
        store.save(job("j1", "SUCCEEDED"));
        assertThat(store.find("j1").get().getStatus()).isEqualTo("SUCCEEDED");
        assertThat(store.listRecent(10)).hasSize(1);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o clean test -Dtest=AdhocJobStoreContractTest -Dconsole.build.skip=true`
Expected: 编译失败(`AdhocJobStore` / `InMemoryAdhocJobStore` / `AdhocRebuildJob.minimal` 不存在)。

- [ ] **Step 3: 实现接口 + 内存类 + 补 AdhocRebuildJob 序列化支撑**

先看 `AdhocRebuildJob.java` 现有 getter/构造;若测试需要的 `getStatus()` 已存在(AdhocRebuildService 用了 setStatus,大概率有 getStatus)则不补。补一个测试用最小工厂(仅测试用,避免 pull 进重建构造的一堆参数):
```java
// AdhocRebuildJob.java 追加(若缺):
public static AdhocRebuildJob minimal(String jobId) {
    // 复用现有构造或反射友好构造;若现有构造参数多,加一个仅 jobId 的包可见构造供持久化/测试
    AdhocRebuildJob j = new AdhocRebuildJob(jobId);   // 需确认/新增此构造
    return j;
}
```
(实现时先读 AdhocRebuildJob 现有构造签名——见 AdhocRebuildService:351 `new AdhocRebuildJob(jobId, index, strategy, isAlias, source, dest, ...)`。若无单参构造,加一个包可见单参构造 + 字段 setter,不动现有多参构造。)

`AdhocJobStore.java`:
```java
package com.innodealing.es.rebuild.adhoc;

import java.util.List;
import java.util.Optional;

/**
 * 托管重建作业存储 SPI。照 {@link com.innodealing.es.rebuild.auth.ConsoleOpsAuditStore} 范式:
 * 可插拔(Es/Jdbc/内存),由 es.rebuild.console.store 开关 + @ConditionalOnMissingBean 装配。
 *
 * 契约红线:持久化永不反噬重建——save 失败只记日志不上抛,重建该跑还跑。
 */
public interface AdhocJobStore {
    /** 状态变更时 upsert。失败只记日志,不上抛。 */
    void save(AdhocRebuildJob job);
    /** 按 jobId 查(内存一级缓存未命中时回落到此)。 */
    Optional<AdhocRebuildJob> find(String jobId);
    /** 最近 N 条(倒序),供列表页;重启后仍可见历史。 */
    List<AdhocRebuildJob> listRecent(int limit);
}
```

`InMemoryAdhocJobStore.java`:
```java
package com.innodealing.es.rebuild.adhoc;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 内存实现(保底):无 ES/DB 可用时降级于此,行为等同原 ConcurrentHashMap。 */
public class InMemoryAdhocJobStore implements AdhocJobStore {
    private final Map<String, AdhocRebuildJob> jobs = new ConcurrentHashMap<>();
    /** 插入顺序,供 listRecent 倒序。 */
    private final Deque<String> order = new ConcurrentLinkedDeque<>();

    @Override
    public void save(AdhocRebuildJob job) {
        if (!jobs.containsKey(job.getJobId())) order.addLast(job.getJobId());
        jobs.put(job.getJobId(), job);
    }
    @Override
    public Optional<AdhocRebuildJob> find(String jobId) {
        return Optional.ofNullable(jobs.get(jobId));
    }
    @Override
    public List<AdhocRebuildJob> listRecent(int limit) {
        List<AdhocRebuildJob> out = new ArrayList<>();
        Iterator<String> it = order.descendingIterator();
        while (it.hasNext() && out.size() < limit) {
            AdhocRebuildJob j = jobs.get(it.next());
            if (j != null) out.add(j);
        }
        return out;
    }
}
```
(import 补 `java.util.concurrent.ConcurrentLinkedDeque`。若 `getJobId()` 不存在,读 AdhocRebuildJob 补 getter。)

- [ ] **Step 4: 运行确认通过**

Run: `mvn -o clean test -Dtest=AdhocJobStoreContractTest -Dconsole.build.skip=true`
Expected: 4 条全绿。

- [ ] **Step 5: 提交**

```bash
git commit -m "feat(adhoc): AdhocJobStore SPI + 内存实现(照审计 SPI 范式)" -- src/main/java/com/innodealing/es/rebuild/adhoc/AdhocJobStore.java src/main/java/com/innodealing/es/rebuild/adhoc/InMemoryAdhocJobStore.java src/main/java/com/innodealing/es/rebuild/adhoc/AdhocRebuildJob.java src/test/java/com/innodealing/es/rebuild/adhoc/AdhocJobStoreContractTest.java
```

---

## Task 2: `AdhocRebuildService` 接入 store(一级缓存 + 状态写入插桩)

**Files:**
- Modify: `src/main/java/com/innodealing/es/rebuild/adhoc/AdhocRebuildService.java`(72 行 jobs 字段、351/372 构造与 put、388/396/697 get、234/539/550/586/605/726/733 setStatus)
- Test: `src/test/java/com/innodealing/es/rebuild/adhoc/AdhocServiceStorePersistTest.java`

**Interfaces:**
- Consumes: `AdhocJobStore`(Task 1)。
- Produces: service 每次状态变更调 `store.save(job)`;查询点内存未命中回落 `store.find`。

- [ ] **Step 1: 写失败测试**

注入一个记录 save 调用的假 store,启动一个能快速终结的作业(或直接调状态变更路径),断言 save 在 RUNNING 和终态各至少被调一次,且 jobId 一致。
```java
// 用 spring-boot-test 起最小上下文或直接 new service(注入 mock 依赖);
// 假 store 收集 save 的 (jobId,status)。断言终态 SUCCEEDED/FAILED 被 save 到。
```
(实现时按 AdhocRebuildService 现有构造注入方式补 store 参数;测试注入捕获型 InMemoryAdhocJobStore 子类或计数 store。)

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o clean test -Dtest=AdhocServiceStorePersistTest -Dconsole.build.skip=true`
Expected: FAIL(service 未调 store,或构造不接受 store)。

- [ ] **Step 3: 接入**

- 构造注入 `AdhocJobStore store`(新增参数)。
- `jobs` Map 保留作一级缓存。
- 每个 `job.setStatus(...)` 之后紧跟 `store.save(job)`(234/539/550/586/605/726/733);`jobs.put`(372)后也 `store.save(job)`。为避免散落,抽一个私有 `persist(job)`:`jobs.put(job.getJobId(), job); try { store.save(job); } catch (Exception e) { LOG.warn("[adhoc] persist failed jobId={} (不反噬重建)", job.getJobId(), e); }`,把所有 `jobs.put` 和 `setStatus 后` 统一走 `persist`。
- 查询点(388/396/697)`jobs.get(jobId)` 未命中时回落:`AdhocRebuildJob j = jobs.get(id); if (j == null) j = store.find(id).orElse(null);`。

- [ ] **Step 4: 运行确认通过 + 契约红线**

Run: `mvn -o clean test -Dtest=AdhocServiceStorePersistTest -Dconsole.build.skip=true`
Expected: PASS。**契约红线**在 Task 4 单独测。

- [ ] **Step 5: 变异 + 提交**

变异:删掉终态 setStatus 后的 persist,确认"终态被 save"断言转红;恢复。
```bash
git commit -m "feat(adhoc): service 接入 AdhocJobStore,内存作一级缓存+状态变更持久化" -- src/main/java/com/innodealing/es/rebuild/adhoc/AdhocRebuildService.java src/test/java/com/innodealing/es/rebuild/adhoc/AdhocServiceStorePersistTest.java
```

---

## Task 3: 契约红线 —— 持久化失败不反噬重建

**Files:**
- Test: `src/test/java/com/innodealing/es/rebuild/adhoc/AdhocPersistNeverBreaksRebuildTest.java`

**Interfaces:**
- Consumes: Task 2 的 `persist` 已 try-catch。

- [ ] **Step 1: 写测试**

注入一个 `save` 必抛 `RuntimeException` 的 store,跑一个作业的状态变更路径,断言:①作业仍推进到终态(status 正确);②未抛异常到调用方;③内存 jobs 里仍有该作业(save 失败不影响一级缓存)。
```java
AdhocJobStore throwing = new AdhocJobStore() {
    public void save(AdhocRebuildJob j) { throw new RuntimeException("boom"); }
    public java.util.Optional<AdhocRebuildJob> find(String id) { return java.util.Optional.empty(); }
    public java.util.List<AdhocRebuildJob> listRecent(int n) { return java.util.Collections.emptyList(); }
};
// service 用 throwing store 跑作业 -> 不抛、终态正确、内存有 job
```

- [ ] **Step 2: 运行确认通过**

Run: `mvn -o clean test -Dtest=AdhocPersistNeverBreaksRebuildTest -Dconsole.build.skip=true`
Expected: PASS(Task 2 的 try-catch 已保证)。

- [ ] **Step 3: 变异验证红线真的在守**

把 Task 2 `persist` 里的 try-catch 去掉(让 save 异常直接冒泡),重跑本测试,确认转红(异常冒泡打断流程);恢复。贴输出。

- [ ] **Step 4: 提交**

```bash
git commit -m "test(adhoc): 契约红线——持久化 save 失败不反噬重建" -- src/test/java/com/innodealing/es/rebuild/adhoc/AdhocPersistNeverBreaksRebuildTest.java
```

---

## Task 4: `JdbcAdhocJobStore`(落宿主表)

**Files:**
- Create: `src/main/java/com/innodealing/es/rebuild/adhoc/JdbcAdhocJobStore.java`
- Test: `src/test/java/com/innodealing/es/rebuild/adhoc/JdbcAdhocJobStoreTest.java`

**Interfaces:**
- Produces: `class JdbcAdhocJobStore implements AdhocJobStore`,构造 `JdbcAdhocJobStore(DataSource)`。
- 参照 `JdbcConsoleOpsAuditStore`:`TABLE="es_rebuild_adhoc_job"`、`schemaReady` volatile、`ensureSchema()` 幂等 `CREATE TABLE IF NOT EXISTS`、列名避保留字(status→status_name)。

- [ ] **Step 1: 写失败测试(用嵌入式/内存 DataSource)**

用 spring-boot-test 提供的嵌入 H2,或手搓一个 H2 DataSource(H2 若不在依赖则用 spring-boot-test 起 `@JdbcTest` 风格)。**若无嵌入库依赖**,退化为 mock DataSource + 验 SQL 形态(照 `JdbcConsoleOpsAuditStore` 的测试手法——先读它有没有测试)。
断言 save→find 往返、listRecent 倒序、upsert 不重复。

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o clean test -Dtest=JdbcAdhocJobStoreTest -Dconsole.build.skip=true`
Expected: FAIL(类不存在)。

- [ ] **Step 3: 实现(照 JdbcConsoleOpsAuditStore)**

`JdbcAdhocJobStore.java`:字段 `DataSource`、`volatile boolean schemaReady`;`ensureSchema()` 建 `es_rebuild_adhoc_job(job_id VARCHAR PK, status_name VARCHAR, index_name VARCHAR, created_ts BIGINT, updated_ts BIGINT, payload_json TEXT, result_json TEXT)`;`save` 走 `INSERT ... ON DUPLICATE KEY UPDATE`(或先 delete 再 insert,跟审计表同方言);`find`/`listRecent` 查表映射回 AdhocRebuildJob。payload/result 用 Jackson 序列化(starter 已有 ObjectMapper)。
契约红线:save 内 try-catch 记日志。

- [ ] **Step 4: 运行确认通过 + 变异**

Run: `mvn -o clean test -Dtest=JdbcAdhocJobStoreTest -Dconsole.build.skip=true`
Expected: PASS。变异:把 upsert 改成纯 insert,确认 "upsert 不重复" 转红;恢复。

- [ ] **Step 5: 提交**

```bash
git commit -m "feat(adhoc): JdbcAdhocJobStore 落宿主表(照 JdbcConsoleOpsAuditStore)" -- src/main/java/com/innodealing/es/rebuild/adhoc/JdbcAdhocJobStore.java src/test/java/com/innodealing/es/rebuild/adhoc/JdbcAdhocJobStoreTest.java
```

---

## Task 5: `EsAdhocJobStore`(落 ES 索引)

**Files:**
- Create: `src/main/java/com/innodealing/es/rebuild/adhoc/EsAdhocJobStore.java`
- Test: 复用现有 ES 测试手法(若 starter 有 ES 集成测试基座则接入;否则本 Task 只保证编译 + 装配,运行时行为在集成验证覆盖)

**Interfaces:**
- Produces: `class EsAdhocJobStore implements AdhocJobStore`,构造依赖 ES 客户端 Supplier(照 `EsConsoleOpsAuditStore` 的懒解析客户端方式)。
- 索引 `.es_rebuild_adhoc_jobs`,首次用时建。

- [ ] **Step 1: 读 EsConsoleOpsAuditStore 确认客户端注入方式与建索引写法**

Run: `sed -n '1,60p' src/main/java/com/innodealing/es/rebuild/auth/EsConsoleOpsAuditStore.java`
照它的:客户端 Supplier、`ensureIndex()`、index/search 调用。

- [ ] **Step 2: 实现**

`save`→index doc(id=jobId);`find`→get by id;`listRecent`→search sort by updated_ts desc size N。序列化用 Jackson。契约红线 try-catch。

- [ ] **Step 3: 编译 + 装配可用**

Run: `mvn -o clean test-compile -Dconsole.build.skip=true`
Expected: 编译通过(运行时行为由集成验证覆盖,单测若有 ES 基座则加往返测试)。

- [ ] **Step 4: 提交**

```bash
git commit -m "feat(adhoc): EsAdhocJobStore 落 ES 索引(照 EsConsoleOpsAuditStore)" -- src/main/java/com/innodealing/es/rebuild/adhoc/EsAdhocJobStore.java
```

---

## Task 6: 装配三选一(照审计 316-327)

**Files:**
- Modify: `src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java`
- Test: `src/test/java/com/innodealing/es/rebuild/config/AdhocJobStoreWiringTest.java`

**Interfaces:**
- Produces: `@Bean @ConditionalOnMissingBean AdhocJobStore` —— `store=jdbc` 且有 DataSource→Jdbc;`store=jdbc` 无 DataSource→抛 IllegalStateException(照审计 327 行);默认有 ES→Es;都无→内存。AdhocRebuildService 构造改为注入 AdhocJobStore Bean。

- [ ] **Step 1: 写装配测试**

三场景:①`es.rebuild.console.store=jdbc` + 提供 DataSource Bean → 注入的是 `JdbcAdhocJobStore`;②不设 store + 有 ES → `EsAdhocJobStore`;③`store=jdbc` 无 DataSource → 上下文启动抛 IllegalStateException(assertThatThrownBy)。用 `ApplicationContextRunner`(spring-boot-test 提供)。

- [ ] **Step 2: 运行确认失败**

Run: `mvn -o clean test -Dtest=AdhocJobStoreWiringTest -Dconsole.build.skip=true`
Expected: FAIL(无 AdhocJobStore Bean 定义)。

- [ ] **Step 3: 加装配**

照审计 316-327 行的写法,加 `adhocJobStore(...)` @Bean:读 `es.rebuild.console.store`,jdbc 分支取 DataSource(无则抛与审计同款异常),否则 ES 分支,ES 不可用则 InMemory。`@ConditionalOnMissingBean` 让宿主可自定义。AdhocRebuildService 的 @Bean 构造补 AdhocJobStore 参数。

- [ ] **Step 4: 运行确认通过 + 变异**

Run: `mvn -o clean test -Dtest=AdhocJobStoreWiringTest -Dconsole.build.skip=true`
Expected: 3 场景全绿。变异:把 jdbc 分支无 DataSource 的抛异常删掉(改成静默降级),确认"场景③抛异常"转红;恢复(与审计契约一致:显式配 jdbc 却无 DataSource 是配置错误,应响亮失败)。

- [ ] **Step 5: 全量 + 提交**

Run: `mvn -o clean test -Dconsole.build.skip=true`
Expected: 405+ passed(基线 405 + 本组新增),0 失败。
```bash
git commit -m "feat(adhoc): AdhocJobStore 三选一装配(复用 es.rebuild.console.store 开关)" -- src/main/java/com/innodealing/es/rebuild/config/EsRebuildAutoConfiguration.java src/test/java/com/innodealing/es/rebuild/config/AdhocJobStoreWiringTest.java
```

---

## Task 7: 前端去"内存态"表述 + 降级提示

**Files:**
- Modify: `console/src/api.ts:25`(注释里"内存态"是准确的技术注释,保留);查用户可见处
- Modify: `console/src/views/AdhocRebuildView.vue`(作业列表若有"重启丢失"类文案)

**Interfaces:**
- Consumes: 后端 listRecent 现在持久。
- Produces: 用户可见处不再暗示"草率的内存态";若运行时降级到内存(无 ES/DB),UI 明示"未配置持久化,作业记录重启丢失"。

- [ ] **Step 1: 定位用户可见的"内存态/重启丢失"文案**

Run: `grep -rn "内存态\|重启丢失\|重启即清\|v1 限制" console/src --include=*.vue`
只改**模板里用户能看到的**,不改代码注释(注释是准确的技术说明,保留)。

- [ ] **Step 2: 改文案**

用户可见处改为中性描述(如"作业记录")。若要显式降级提示,加一个 computed 由后端返回的 store 类型驱动(若后端 listRecent 响应带 store kind);无该信息则本步仅去除误导性文案,不新增提示。

- [ ] **Step 3: typecheck + 全量 + 提交**

Run: `cd console && npx vue-tsc --noEmit -p tsconfig.json && npx vitest run`
```bash
git commit -m "fix(console): 去除作业列表用户可见的\"内存态\"误导文案" -- console/src/views/AdhocRebuildView.vue
```

---

## Task 8: 发布 starter 2.2.7 + 升两端依赖

**Files:**
- Modify: `es-rebuild-spring-boot-starter/pom.xml`(version 2.2.6→2.2.7)
- Modify: `pom.xml`(basic 依赖 2.2.6→2.2.7)
- Modify: `D:/idea_project/quotehub/backend/pom.xml`(quotehub 依赖 2.2.6→2.2.7)

**Interfaces:**
- Consumes: A 组 + B 组全部成果(若 A 组已单独发 2.2.7,则此处顺延 2.2.8;版本号取当时最新+1)。

- [ ] **Step 1: 改 starter version + 全量测试 + deploy nexus**

```bash
cd es-rebuild-spring-boot-starter
# pom version 2.2.6 -> 2.2.7
mvn clean deploy   # 自带前端构建 + 全量测试 + 上 nexus thirdparty
```
Expected: BUILD SUCCESS,nexus 上传成功。unzip 核字节:nexus 上 2.2.7 jar 内含本组前后端改动。

- [ ] **Step 2: 升 basic 依赖 + 提交推送**

basic pom 2.2.6→2.2.7,`git commit -- pom.xml` + push(走三方文件不入库姿势)。

- [ ] **Step 3: 升 quotehub 依赖 + release.py 远程部署**

quotehub backend/pom.xml 2.2.6→2.2.7;停本地占用 jar 的进程;`PYTHONUTF8=1 PYTHONIOENCODING=utf-8 python scripts/release.py --project-root . --mode deploy --target all`;确认"发版完成"。提交 pom(走 .env stash 姿势)+ push。

- [ ] **Step 4: 集成验证**

basic 8080 与 quotehub 远程各拉一次,确认 desired-state/console 是新版;跑一个测试索引的重建,重启后端后确认作业记录仍在(持久化生效)。

---

## Self-Review

- **Spec 覆盖**:接口→T1;service 接入→T2;契约红线→T3;Jdbc→T4;Es→T5;装配复用开关→T6;前端表述→T7;发布→T8。全覆盖。
- **占位扫描**:T4/T5 的测试手法写了"先读现有审计测试再定嵌入库/mock"——因为是否有 H2/ES 测试基座取决于现有依赖,实现时读一眼即定;这是**依赖现状的探查指令**,非占位。T1 的 `AdhocRebuildJob.minimal`/构造在 Step 3 明确"先读现有构造签名再补最小构造",给了确切依据(AdhocRebuildService:351)。
- **类型一致**:`AdhocJobStore` 三方法签名(save/find/listRecent)全组一致;`persist` 私有方法命名一致;三实现 implements 同接口。
- **契约红线**:T2 建 try-catch,T3 变异验证它真在守——闭环。
