# Infrastructure Production Resource Catalog Expansion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Complete the secure infrastructure connection center and add a production-aware, read-only infrastructure resource catalog with cross-environment search, exact verification, trusted console links, and the approved full-width table plus overlay Drawer UI.

**Architecture:** Keep the existing callback-scoped connection resolver as the only Nacos secret boundary. Add a separate resource catalog pipeline composed of source providers, fixed read-only product scanners, a safe-attribute validator, transactional catalog persistence, and search/detail/verify services. Production Nacos remains permanently disabled; production catalog access comes from allowlisted read-only cloud inventory or explicitly registered server-side read-only sources.

**Tech Stack:** Java 8, Spring Boot 2.7.18, Spring Security, MyBatis, MySQL, Alibaba Cloud Tea SDKs, JDBC, typed Alibaba Cloud Kafka inventory gateway, Spring `RestTemplate`, React 19, TypeScript, Ant Design 6, Axios, Node built-in tests, Maven.

---

## Execution Rules

- Execute tasks serially in the existing worktree `D:\idea_project\quotehub\.worktrees\infrastructure-tools`.
- Use one fresh implementation subagent per task.
- After each implementation commit, run a specification review and then an independent code-quality/security review.
- Any Critical or Important review finding must be fixed, retested, recommitted, and re-reviewed before starting the next task.
- Never read, print, export, or commit root `.env` or any `.env.*` real file.
- Never use credentials pasted in chat. Real validation uses credentials already configured by the user after rotation.
- Never execute cloud write APIs or database DDL/DML as part of implementation.
- `.superpowers/` is visual-companion scratch state and must never be staged.
- The current `py` launcher is broken because it points at an unavailable `C:\Python313\python.exe`. Any task requiring `scripts/db_tool.py` or `scripts/export_menu_context.py` is blocked until a working Python executable is found or repaired; do not guess live database state.

## Phase Boundaries

1. **Phase A — connection surface:** Tasks 1-5 complete the already-started connection center and exact read-only-prefixed parsing.
2. **Phase B — catalog backend:** Tasks 6-16 add persistent catalog models, providers, scanners, consistency, APIs, permissions, and audit.
3. **Phase C — resource locator UI and handoff:** Tasks 17-18 add the approved UI, live menu/DDL handoff, and end-to-end verification.

Each phase ends in independently testable software. Do not start Phase B while Phase A tests or review findings remain open; do not start Phase C until the catalog APIs pass controller tests.

---

### Task 1: Establish a fresh baseline and record the Python/schema blocker

**Files:**
- Verify only; no product files change.

- [ ] **Step 1: Confirm branch and unstaged scope**

Run:

```powershell
git status --short --branch
git rev-parse --short HEAD
git diff --stat master...HEAD
```

Expected:

- branch `codex/infrastructure-tools`
- HEAD at or after `88c4724`
- only `.superpowers/` is untracked before implementation

- [ ] **Step 2: Run the focused existing infrastructure tests**

Run:

```powershell
cd backend
mvn -q '-Dtest=InfrastructureParsingTest,InfrastructureConnectionPolicyTest,AliyunMseNacosGatewayTest,DefaultInfrastructureConnectionResolverTest,InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest' test
```

Expected: PASS with zero failures. Treat any failure as a baseline defect and stop before changing code.

- [ ] **Step 3: Run full backend and frontend baseline verification**

Run:

```powershell
cd backend
mvn -q test
mvn -q -DskipTests compile
cd ..\frontend
npm run build
```

Expected: all three commands exit `0`.

- [ ] **Step 4: Confirm the read-only database tool is currently blocked**

Run:

```powershell
cd ..
Get-Command py -ErrorAction SilentlyContinue
Get-Command python -ErrorAction SilentlyContinue
Test-Path scripts\.venv\Scripts\python.exe
Test-Path .venv\Scripts\python.exe
```

If no working interpreter exists, record the blocker in the task report. Do not create SQL or infer current tables from historical files. This task produces no commit.

---

### Task 2: Add exact `ro_*` database parsing and strengthen production alias rejection

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/HostPortListParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/DatabaseConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicy.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretAccessPolicy.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretCapabilities.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureParsingTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicyTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolverTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`

- [ ] **Step 1: Write failing parser tests for exact read-only fields**

Add tests that prove the read-only-prefixed mode wins over standard/write fields and exposes only the approved values:

```java
@Test
void databaseParserUsesOnlyExactReadOnlyPrefixedFieldsWhenPresent() {
    ResolvedInfrastructureConnection resolved = new DatabaseConnectionParser(classifier).parse(
            source("MYSQL"), values(
                    "ro_host", "readonly-db.test:3306",
                    "ro_user", "synthetic-readonly-user",
                    "ro_passwd", "synthetic-readonly-secret",
                    "username", "synthetic-write-user",
                    "password", "synthetic-write-secret",
                    "rw_passwd", "synthetic-rw-secret"));

    assertEquals("readonly-db.test:3306", resolved.getSafeFields().get("roHost"));
    assertEquals("synthetic-readonly-user", resolved.getSafeFields().get("roUser"));
    assertEquals("READ_ONLY_PREFIX", resolved.getSafeFields().get("credentialMode"));
    assertEquals("synthetic-readonly-secret", resolved.reveal("ro_passwd"));
    assertThrows(BizException.class, () -> resolved.reveal("password"));
    assertFalse(resolved.toString().contains("synthetic-write-secret"));
    assertFalse(resolved.toString().contains("synthetic-rw-secret"));
}

@Test
void databaseParserRejectsPartialOrAmbiguousReadOnlyPrefixedFields() {
    DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
    assertThrows(BizException.class, () -> parser.parse(
            source("MYSQL"), values("ro_host", "db.test:3306", "ro_user", "reader")));
    assertThrows(BizException.class, () -> parser.parse(
            source("MYSQL"), values("ro_host", "https://not-jdbc.test", "ro_user", "reader",
                    "ro_passwd", "secret")));
    assertThrows(BizException.class, () -> parser.parse(
            source("MYSQL"), values("ro_host", "db-a.test:3306,db-b.test:3306",
                    "ro_user", "reader", "ro_passwd", "secret")));
}

@Test
void databaseParserNormalizesOneReadOnlyHostWithProductDefaultPort() {
    ResolvedInfrastructureConnection mysql = new DatabaseConnectionParser(classifier).parse(
            source("MYSQL"), values("ro_host", "READONLY-DB.TEST",
                    "ro_user", "reader", "ro_passwd", "secret"));
    ResolvedInfrastructureConnection postgres = new DatabaseConnectionParser(classifier).parse(
            source("POSTGRESQL"), values("ro_host", "[2001:db8::1]",
                    "ro_user", "reader", "ro_passwd", "secret"));

    assertEquals("readonly-db.test:3306", mysql.getSafeFields().get("roHost"));
    assertEquals("[2001:db8::1]:5432", postgres.getSafeFields().get("roHost"));
}
```

The copy test must require an exact fixed format:

```java
assertEquals(
        "ro_host=readonly-db.test\\:3306\n"
                + "ro_user=synthetic-readonly-user\n"
                + "ro_passwd=synthetic-readonly-secret",
        resolved.copy("READ_ONLY_PROPERTIES"));
assertThrows(BizException.class, () -> resolved.copy("USERNAME_PASSWORD"));
```

- [ ] **Step 2: Write failing policy tests for all production aliases**

```java
@ParameterizedTest
@ValueSource(strings = {"prd", "prod", "production", "PRD-CONFIG-NACOS", "prod-config-nacos"})
void connectionPolicyRejectsEveryProductionAlias(String value) {
    InfrastructureProperties properties = allowedProperties();
    properties.setNamespaces(Collections.singletonList(value));
    InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
    assertThrows(BizException.class,
            () -> policy.requireAllowed("cn-test", "test-instance", value, "public"));
}
```

Add equivalent parameterized resolver cases for aliases in request filters, keywords, and configured allowlists. The resolver must reject them before the MSE gateway is called.

- [ ] **Step 3: Run the tests and verify RED**

Run:

```powershell
cd backend
mvn -q '-Dtest=InfrastructureParsingTest,InfrastructureConnectionPolicyTest' test
```

Expected: FAIL because `ro_*` mode and `prod`/`production` rejection do not exist.

- [ ] **Step 4: Implement single-endpoint normalization and exact read-only-prefixed parsing**

Add a single-node helper instead of reusing the multi-node Kafka/RocketMQ contract directly:

```java
static String normalizeSingle(String value, int defaultPort, String errorMessage) {
    if (defaultPort < 1 || defaultPort > 65_535
            || value == null || value.trim().isEmpty()) {
        throw invalid(errorMessage);
    }
    String node = value.trim();
    if (node.indexOf(',') >= 0 || node.indexOf(';') >= 0) {
        throw invalid(errorMessage);
    }
    if (node.charAt(0) == '[') {
        int bracketEnd = node.indexOf(']');
        if (bracketEnd == node.length() - 1) {
            node = node + ":" + defaultPort;
        }
    } else if (node.indexOf(':') < 0) {
        node = node + ":" + defaultPort;
    }
    return normalize(node, ',', errorMessage);
}
```

Keep standard test-environment parsing unchanged when none of the three exact `ro_*` keys exists. If any is present, require all three and choose port `3306` for MySQL products or `5432` for PostgreSQL products:

```java
private static final String RO_HOST = "ro_host";
private static final String RO_USER = "ro_user";
private static final String RO_PASSWORD = "ro_passwd";

private boolean hasReadOnlyPrefix(Map<String, String> values) {
    return values.containsKey(RO_HOST)
            || values.containsKey(RO_USER)
            || values.containsKey(RO_PASSWORD);
}

private ResolvedInfrastructureConnection parseReadOnlyPrefixed(
        SourceLocator source, Map<String, String> values) {
    String host = HostPortListParser.normalizeSingle(
            requiredExact(values, RO_HOST), defaultPort(source),
            "数据库只读地址格式不正确");
    String user = SafeMetadataValidator.requiredText(
            requiredExact(values, RO_USER), 256, "数据库只读账号格式不正确");
    String password = requiredExact(values, RO_PASSWORD);
    SecretState state = secretClassifier.classify(password);

    Map<String, String> safeFields = new LinkedHashMap<>();
    safeFields.put("roHost", host);
    safeFields.put("roUser", user);
    safeFields.put("credentialMode", "READ_ONLY_PREFIX");

    Map<String, String> secrets = new LinkedHashMap<>();
    Map<String, String> copies = new LinkedHashMap<>();
    if (state == SecretState.AVAILABLE) {
        secrets.put(RO_PASSWORD, password);
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put(RO_HOST, host);
        properties.put(RO_USER, user);
        properties.put(RO_PASSWORD, password);
        copies.put("READ_ONLY_PROPERTIES", JavaPropertiesEncoder.render(properties));
    }
    return resolved(source, host, user, state, safeFields, secrets, copies);
}

private int defaultPort(SourceLocator source) {
    return "MYSQL".equals(source.getProductType())
            || "POLARDB_MYSQL".equals(source.getProductType())
            ? 3306 : 5432;
}
```

Call `parseReadOnlyPrefixed` before the standard URL path. Do not add `rw_*`, `write_*`, `master`, `admin`, `root`, or `dba` aliases.

- [ ] **Step 5: Centralize production-alias rejection without relaxing the test allowlist**

Replace substring-only `prd` logic with token-aware aliases:

```java
private static final Pattern PRODUCTION_TOKEN = Pattern.compile(
        "(^|[^a-z0-9])(prd|prod|production)([^a-z0-9]|$)",
        Pattern.CASE_INSENSITIVE);

public void requireNonProduction(String value) {
    if (value != null && PRODUCTION_TOKEN.matcher(value).find()) {
        throw new BizException("禁止访问生产环境基础设施");
    }
}

public void requireNonProduction(Collection<String> values) {
    if (values != null) {
        values.forEach(this::requireNonProduction);
    }
}
```

Use these methods inside `requireAllowed` and `requireConnectionDataId`. In `DefaultInfrastructureConnectionResolver`, replace the private `contains("prd")` checks for request filters and keywords with `InfrastructureConnectionPolicy.requireNonProduction(value)`, and use `requireNonProduction(values)` for configured allowlists; keep configured-list shape validation in the resolver. Do not add production values to `InfrastructureProperties.namespaces` or the connection resolver.

- [ ] **Step 6: Make secret capabilities backend-owned and readonly-only**

Add a closed `InfrastructureSecretAccessPolicy`. In this phase it permits only exact database `READ_ONLY_PREFIX` results:

```java
public InfrastructureSecretCapabilities capabilities(ResolvedInfrastructureConnection resolved) {
    if (resolved.getProductType() != null
            && resolved.getProductType().matches(
                    "MYSQL|POSTGRESQL|POLARDB_MYSQL|POLARDB_POSTGRESQL")
            && "READ_ONLY_PREFIX".equals(
                    resolved.getSafeFields().get("credentialMode"))) {
        return new InfrastructureSecretCapabilities(
                Collections.singleton("ro_passwd"),
                Collections.singleton("READ_ONLY_PROPERTIES"));
    }
    return InfrastructureSecretCapabilities.none();
}
```

`InfrastructureSecretCapabilities` contains immutable `allowedRevealFields` and `allowedCopyFormats`. Add those two arrays to `InfrastructureConnectionVO`; they are capability names only and never contain values. `InfrastructureConnectionServiceImpl` must calculate capabilities inside the resolver callback, put only those names into the masked list VO, and validate the requested field/format against the same policy before returning a value.

Standard database `username/password`, Kafka, RocketMQ, Elasticsearch, Redis, unknown products, and every unregistered alias return empty arrays and reject reveal/copy even when a parser found a secret. Self-hosted RocketMQ credentials remain entirely outside the connection center. Add service tests proving rejection messages, masked views, cache entries, and `toString()` never contain the synthetic secret. Task 5 renders actions only from these backend arrays and never infers capability from `productType` or `secretState`.

- [ ] **Step 7: Run focused and full tests**

```powershell
mvn -q '-Dtest=InfrastructureParsingTest,InfrastructureConnectionPolicyTest,DefaultInfrastructureConnectionResolverTest,InfrastructureConnectionServiceImplTest' test
mvn -q test
```

Expected: PASS; test output and failure messages do not contain synthetic secrets.

- [ ] **Step 8: Commit**

```powershell
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/HostPortListParser.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/DatabaseConnectionParser.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicy.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretAccessPolicy.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretCapabilities.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java `
        backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureParsingTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicyTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolverTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java
git commit -m "feat: enforce readonly infrastructure secret access"
```

---

### Task 3: Expose protected, audited connection-center HTTP endpoints

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`
- Modify: `backend/src/main/java/com/quotehub/admin/common/AuditModuleResolver.java`
- Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`

- [ ] **Step 1: Write failing MockMvc permission and cache tests**

Cover list, refresh, reveal, and copy:

```java
@WebMvcTest(InfrastructureConnectionController.class)
class InfrastructureConnectionControllerTest {
    @Autowired MockMvc mockMvc;
    @MockBean InfrastructureConnectionService service;

    @Test
    void revealRequiresConfigPermissionAndDisablesCaching() throws Exception {
        when(service.reveal("connection-1", "ro_passwd"))
                .thenReturn(new InfrastructureSecretVO("synthetic-secret", Instant.parse("2026-07-21T10:00:30Z")));

        mockMvc.perform(post("/api/infrastructure/connections/connection-1/secret/reveal")
                        .with(user("viewer").authorities(() -> "infra:connection:view"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"field\":\"ro_passwd\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/infrastructure/connections/connection-1/secret/reveal")
                        .with(user("operator").authorities(() -> "infra:connection:config"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"field\":\"ro_passwd\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Pragma", "no-cache"));
    }
}
```

Also assert:

- unauthenticated list is `401`
- `infra:connection:view` can list and refresh masked data
- reveal and copy require `infra:connection:config`
- invalid request bodies return envelope `code = 400` under the current global handler
- list and refresh also send `Cache-Control: no-store`
- reflection finds the four exact audit actions `查询连接`, `刷新连接`, `显示只读秘密`, and `复制只读连接`

Import a small test method-security configuration with `@EnableGlobalMethodSecurity(prePostEnabled = true)` so `@PreAuthorize` assertions execute inside `@WebMvcTest`.

- [ ] **Step 2: Run the controller test and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionControllerTest' test
```

Expected: FAIL because the controller does not exist.

- [ ] **Step 3: Implement the controller**

Use exact endpoints and annotations:

```java
@RestController
@RequestMapping("/api/infrastructure/connections")
public class InfrastructureConnectionController {
    private final InfrastructureConnectionService service;

    public InfrastructureConnectionController(InfrastructureConnectionService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('infra:connection:view')")
    @AuditLog(module = "基础设施", action = "查询连接")
    public ResponseEntity<Result<InfrastructureConnectionListVO>> list(InfrastructureConnectionQuery query) {
        return noStore(Result.ok(service.list(query)));
    }

    @PostMapping("/refresh")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    @AuditLog(module = "基础设施", action = "刷新连接")
    public ResponseEntity<Result<InfrastructureConnectionListVO>> refresh(
            @RequestBody InfrastructureConnectionQuery query) {
        return noStore(Result.ok(service.refresh(query)));
    }

    @PostMapping("/{connectionId}/secret/reveal")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    @AuditLog(module = "基础设施", action = "显示只读秘密")
    public ResponseEntity<Result<InfrastructureSecretVO>> reveal(
            @PathVariable String connectionId,
            @Valid @RequestBody InfrastructureSecretRevealRequest request) {
        return noStore(Result.ok(service.reveal(connectionId, request.getField())));
    }

    @PostMapping("/{connectionId}/secret/copy")
    @PreAuthorize("hasAuthority('infra:connection:config')")
    @AuditLog(module = "基础设施", action = "复制只读连接")
    public ResponseEntity<Result<InfrastructureSecretVO>> copy(
            @PathVariable String connectionId,
            @Valid @RequestBody InfrastructureSecretCopyRequest request) {
        return noStore(Result.ok(service.copy(connectionId, request.getFormat())));
    }

    private <T> ResponseEntity<Result<T>> noStore(Result<T> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(body);
    }
}
```

Add `MODULE_MAP.put("/api/infrastructure", "基础设施");` before broader entries.

- [ ] **Step 4: Run controller and full backend tests**

```powershell
mvn -q '-Dtest=InfrastructureConnectionControllerTest' test
mvn -q test
```

Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java `
        backend/src/main/java/com/quotehub/admin/common/AuditModuleResolver.java `
        backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java
git commit -m "feat: expose audited infrastructure connection APIs"
```

---

### Task 4: Add connection-center frontend API and secret lifecycle helpers

**Files:**
- Create: `frontend/src/api/infrastructure.ts`
- Create: `frontend/src/pages/infrastructure/secretVisibility.ts`
- Test: `frontend/tests/secretVisibility.test.ts`

- [ ] **Step 1: Write failing lifecycle tests**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import { MASKED_SECRET, isSecretExpired, remainingSeconds } from '../src/pages/infrastructure/secretVisibility.ts';

test('uses a fixed mask that does not disclose secret length', () => {
  assert.equal(MASKED_SECRET, '••••••••');
});

test('expires exactly at the backend timestamp', () => {
  const now = Date.parse('2026-07-21T10:00:00Z');
  assert.equal(remainingSeconds('2026-07-21T10:00:30Z', now), 30);
  assert.equal(isSecretExpired('2026-07-21T10:00:00Z', now), true);
});
```

- [ ] **Step 2: Run and verify RED**

```powershell
cd frontend
node --test tests/secretVisibility.test.ts
```

Expected: FAIL because the module does not exist.

- [ ] **Step 3: Implement pure helpers**

```typescript
export const MASKED_SECRET = '••••••••';

export function isSecretExpired(expiresAt: string, now = Date.now()) {
  return Date.parse(expiresAt) <= now;
}

export function remainingSeconds(expiresAt: string, now = Date.now()) {
  return Math.max(0, Math.ceil((Date.parse(expiresAt) - now) / 1000));
}
```

- [ ] **Step 4: Add typed API contracts**

`frontend/src/api/infrastructure.ts` must expose:

```typescript
export interface InfrastructureSecretVO {
  value: string;
  expiresAt: string;
}

export interface InfrastructureConnectionVO {
  connectionId: string;
  regionId: string;
  instanceId: string;
  instanceName: string;
  namespace: string;
  group: string;
  dataId: string;
  configFormat: string;
  category: string;
  productType: string;
  displayName: string;
  endpointSummary?: string;
  principalSummary?: string;
  secretState: 'AVAILABLE' | 'MISSING' | 'ENCRYPTED' | 'EXTERNAL_REFERENCE' | 'UNSUPPORTED';
  parseStatus: string;
  warning?: string;
  detailFields: Record<string, string>;
  allowedRevealFields: string[];
  allowedCopyFormats: string[];
}

export function listInfrastructureConnections(params: InfrastructureConnectionQuery) {
  return request.get<never, InfrastructureConnectionListVO>('/infrastructure/connections', { params });
}

export function refreshInfrastructureConnections(params: InfrastructureConnectionQuery) {
  return request.post<never, InfrastructureConnectionListVO>('/infrastructure/connections/refresh', params);
}

export function revealInfrastructureSecret(connectionId: string, field: string) {
  return request.post<never, InfrastructureSecretVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/secret/reveal`, { field });
}

export function copyInfrastructureSecret(connectionId: string, format: string) {
  return request.post<never, InfrastructureSecretVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/secret/copy`, { format });
}
```

The list types must not contain `password`, `secret`, `token`, raw configuration `content`, or authenticated URL fields.

- [ ] **Step 5: Run tests and build**

```powershell
node --test tests/secretVisibility.test.ts
npm run build
```

Expected: PASS.

- [ ] **Step 6: Commit**

```powershell
git add frontend/src/api/infrastructure.ts `
        frontend/src/pages/infrastructure/secretVisibility.ts `
        frontend/tests/secretVisibility.test.ts
git commit -m "feat: add infrastructure connection frontend API"
```

---

### Task 5: Build the connection-center page and route

**Files:**
- Create: `frontend/src/pages/infrastructure/connectionsView.ts`
- Test: `frontend/tests/connectionsView.test.ts`
- Create: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Create: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/src/router/index.tsx`

- [ ] **Step 1: Write failing backend-capability view tests**

```typescript
test('never infers secret actions from product or secret state', () => {
  const record = connection({
    productType: 'KAFKA',
    secretState: 'AVAILABLE',
    allowedRevealFields: [],
    allowedCopyFormats: [],
  });
  assert.equal(canReveal(record, 'password'), false);
  assert.equal(canCopy(record, 'USERNAME_PASSWORD'), false);
});

test('offers only exact readonly capabilities returned by backend', () => {
  const record = connection({
    productType: 'MYSQL',
    allowedRevealFields: ['ro_passwd'],
    allowedCopyFormats: ['READ_ONLY_PROPERTIES'],
  });
  assert.equal(canReveal(record, 'ro_passwd'), true);
  assert.equal(canReveal(record, 'password'), false);
  assert.equal(canCopy(record, 'READ_ONLY_PROPERTIES'), true);
});
```

Run `node --test tests/connectionsView.test.ts` and verify RED because the helper does not exist. Implement pure membership helpers that read only backend arrays.

- [ ] **Step 2: Register the dynamic component**

Import the page and add:

```typescript
'infrastructure/connections': ConnectionsPage,
```

to `componentMap`.

- [ ] **Step 3: Implement the connection page state and cleanup**

The component must clear revealed values on expiry, list refresh, Drawer close, route unmount, and component unmount:

```typescript
const [revealed, setRevealed] = useState<Record<string, InfrastructureSecretVO>>({});
const timers = useRef<Record<string, number>>({});

const clearRevealed = useCallback(() => {
  Object.values(timers.current).forEach(window.clearTimeout);
  timers.current = {};
  setRevealed({});
}, []);

useEffect(() => clearRevealed, [clearRevealed]);
```

Every copy must call `copyInfrastructureSecret`, even when the value is currently visible. After `navigator.clipboard.writeText(result.value)`, discard the returned value and show: `连接信息已复制；系统无法自动清空操作系统剪贴板，请使用后主动覆盖。`

- [ ] **Step 4: Implement the approved connection layout**

Render:

- `.page-panel` root
- connection summary and cache expiry
- `.toolbar` / `.toolbar-search`
- filters for instance, namespace, category, product, and keyword
- one Ant Design `Table`
- a right-side `Drawer` with masked safe fields
- `PermissionButton permission="infra:connection:config"` around reveal/copy actions

Use:

```tsx
<Table
  rowKey="connectionId"
  columns={columns}
  dataSource={data.records}
  scroll={{ x: 1450, y: 'calc(100vh - 390px)' }}
  pagination={false}
/>

<Drawer
  title={selected?.displayName}
  open={drawerOpen}
  onClose={() => { setDrawerOpen(false); clearRevealed(); }}
  width={520}
  destroyOnClose
>
```

Use only `--qh-*` variables and Ant Design tokens in `infrastructure.css`.

- [ ] **Step 5: Run tests, build, and inspect the bundle**

```powershell
cd frontend
node --test tests/connectionsView.test.ts tests/secretVisibility.test.ts
npm run build
```

Expected: PASS; no missing `componentMap` import.

- [ ] **Step 6: Commit**

```powershell
git add frontend/src/pages/infrastructure/connectionsView.ts `
        frontend/tests/connectionsView.test.ts `
        frontend/src/pages/infrastructure/ConnectionsPage.tsx `
        frontend/src/pages/infrastructure/infrastructure.css `
        frontend/src/router/index.tsx
git commit -m "feat: add infrastructure connection center page"
```

---

### Task 6: Define catalog configuration, source models, stable keys, and safe attributes

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/SelfHostedRocketMqProperties.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/AliyunCatalogSourceRegistration.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/NacosCatalogSourceRegistration.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/SelfHostedRocketMqClusterRegistration.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/InfrastructureAuditProperties.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqCredentialGuard.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `.env.example`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureSource.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureProductType.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureProviderType.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceType.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureConsolePageType.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureVerifyScope.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureVerificationTarget.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureVerificationResult.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureVerificationStatus.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/ScannedInfrastructureResource.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureScanStatus.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogErrorCode.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogException.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureSourceDiscovery.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureScanBatch.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureScanScope.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogAction.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAccessScope.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAllowedLocation.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureRefreshScope.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceKeyFactory.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceIdentityValidator.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/SafeResourceAttributeValidator.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceKeyFactoryTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceIdentityValidatorTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/SafeResourceAttributeValidatorTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/config/InfrastructurePropertiesSecretSafetyTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqCredentialGuardTest.java`

- [ ] **Step 1: Write failing key stability tests**

```java
@Test
void sourceAndResourceKeysIgnoreMutableDisplayFields() {
    InfrastructureSource first = source("instance-a", "display-a", "uat");
    InfrastructureSource renamed = source("instance-a", "display-b", "qa");

    assertEquals(factory.sourceKey(first), factory.sourceKey(renamed));
    assertEquals(
            factory.resourceKey(first, resource(InfrastructureResourceType.TOPIC, "order-events", "")),
            factory.resourceKey(renamed, resource(InfrastructureResourceType.TOPIC, "order-events", "")));
}

@Test
void resourceKeysPreserveCaseSensitiveResourceIdentity() {
    InfrastructureSource source = source("instance-a", "display-a", "uat");
    assertNotEquals(
            factory.resourceKey(source, resource(InfrastructureResourceType.TOPIC, "OrderEvents", "")),
            factory.resourceKey(source, resource(InfrastructureResourceType.TOPIC, "orderevents", "")));
    assertNotEquals(
            factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "QuotedTable", "Public")),
            factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "quotedtable", "public")));
}
```

The stable source inputs are:

- Aliyun: provider, Region, product, instance ID
- Nacos: provider, Region, cluster ID, Namespace ID, Group, Data ID
- self-hosted RocketMQ: provider and stable backend cluster alias

Add a table-driven `INSTANCE` identity test with Aliyun, Nacos, and self-hosted RocketMQ rows. The Aliyun and Nacos rows use the exact stable `instanceId`; include one Nacos database source. The self-hosted row uses the exact stable `clusterAlias`. For each row, rebuild the source after changing only `instanceName`/display name and assert both `sourceKey` and `resourceKey` remain equal. The emitted `INSTANCE.resourceName` must be the stable instance ID or cluster alias, never the display name; the display name may appear only as the closed `displayName` safe attribute. Rebuild each row with a different stable instance ID or cluster alias and assert both keys differ. Environment, Region, product, Namespace, Group, and Data ID remain part of their already-defined source-registration identity and tamper checks; the rename test does not weaken those checks.

- [ ] **Step 2: Write failing safe-attribute tests**

```java
@Test
void validatorRejectsUnknownOrSecretAttributes() {
    assertThrows(BizException.class, () -> validator.validate(
            InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
            mapOf("password", "synthetic-secret")));
    assertThrows(BizException.class, () -> validator.validate(
            InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
            mapOf("unknown", "value")));
}

@Test
void validatorAllowsOnlyRegisteredTypedAttributes() {
    Map<String, String> safe = validator.validate(
            InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
            mapOf("partitionCount", "12", "replicaCount", "3"));
    assertEquals("12", safe.get("partitionCount"));
}
```

Add identity tests for null/blank values, control characters, CRLF, oversized environment/Region/instance/resource/parent/Nacos coordinates, unknown enums, and credential/URL material in identity fields. Add typed-attribute tests for negative counts, integer overflow, invalid status/health enums, oversized text, URL-shaped values, credential-like keys/values, and attempted nested/raw SDK objects.

Add a table-driven self-hosted credential test over `dev`, `qa`, `uat`, and `prod`. For every environment cover: global `enabled=false`, blank username, blank password, username longer than `256`, password longer than `4096`, ISO controls, CRLF, and one valid credential pair. Every invalid case must fail with a fixed safe catalog error before a registration tuple, provider source, or HTTP request is produced. Capture the result, exception, logs, and all involved `toString()` values and assert that neither synthetic credential occurs. The valid cases prove only availability; they do not expose either value.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceKeyFactoryTest,InfrastructureResourceIdentityValidatorTest,SafeResourceAttributeValidatorTest,InfrastructurePropertiesSecretSafetyTest,SelfHostedRocketMqCredentialGuardTest' test
```

Expected: FAIL because the catalog package does not exist.

- [ ] **Step 4: Add catalog configuration**

Extend `InfrastructureProperties` with nested properties:

```java
private ResourceCatalog resourceCatalog = new ResourceCatalog();

@Data
public static class ResourceCatalog {
    private boolean enabled = false;
    private boolean productionEnabled = false;
    private List<String> productionProducts = new ArrayList<>(Arrays.asList("RDS", "POLARDB"));
    private List<String> productionDeepScanProducts = new ArrayList<>();
    private List<String> aliyunRegions = new ArrayList<>();
    private Map<String, AliyunCatalogSourceRegistration> aliyunSources = new LinkedHashMap<>();
    private Map<String, NacosCatalogSourceRegistration> nacosSources = new LinkedHashMap<>();
    private int scanFixedDelayMillis = 300_000;
    private int scanTimeoutSeconds = 30;
    private int perSourceTimeoutSeconds = 5;
    private int maxConcurrentSources = 4;
    private int maxLiveSearchSources = 20;
    private int maxSearchGroups = 10_000;
    private int maxResourcesPerSource = 10_000;
}

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "quotehub.infrastructure.self-hosted-rocket-mq")
public class SelfHostedRocketMqProperties {
    private boolean enabled = false;
    private String username;
    private String password;
    private Map<String, SelfHostedRocketMqClusterRegistration> clusters = new LinkedHashMap<>();

    @Override
    public String toString() {
        return "SelfHostedRocketMqProperties(enabled=" + enabled + ")";
    }
}

@Getter
@Setter
public class AliyunCatalogSourceRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private InfrastructureProductType productType;
    private Set<String> instanceIds = new LinkedHashSet<>();
}

@Getter
@Setter
public class NacosCatalogSourceRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private String mseInstanceId;
    private String namespaceId;
    private String namespaceName;
    private Map<String, Set<String>> allowedGroupDataIds = new LinkedHashMap<>();
    private Set<InfrastructureProductType> allowedProducts = new LinkedHashSet<>();
}

@Getter
@Setter
public class SelfHostedRocketMqClusterRegistration {
    private boolean enabled = false;
    private String environment;
    private String regionId;
    private String instanceId;
    private String baseUri;
}

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "quotehub.infrastructure.audit")
public class InfrastructureAuditProperties {
    private String hmacKey;

    @Override
    public String toString() {
        return "InfrastructureAuditProperties(configured="
                + (hmacKey != null && !hmacKey.trim().isEmpty()) + ")";
    }
}
```

Keep `SelfHostedRocketMqProperties` in its own file. Do not attach it to the outer Lombok-`@Data` `InfrastructureProperties`, because that would recursively generate a secret-bearing `toString()`. Add a test that sets a synthetic password and synthetic cluster URL, then asserts neither appears in `properties.toString()`, thrown exceptions, or captured logs.

`SelfHostedRocketMqCredentialGuard` is the only shared boundary allowed to inspect whether the self-hosted username/password are usable. `requireAvailable()` requires the global kill switch and validates username length `1..256` and password length `1..4096`; both reject blank values, ISO controls, and CRLF. The package-private credential callback is used only by `DefaultSelfHostedRocketMqGateway`; policy and providers may call only the value-free `requireAvailable()` method. Credentials never enter registration tuples, `InfrastructureSource`, responses, persistence, cache, links, logs, audit, exceptions, or `toString()`. The guard repeats validation at each use so a runtime configuration replacement cannot bypass startup validation.

Keep `InfrastructureAuditProperties` separate for the same reason. Bind `QUOTEHUB_INFRA_AUDIT_HMAC_KEY` with an empty default. When the catalog is enabled, keyword-bearing audited requests fail closed if this dedicated key is absent; do not reuse JWT, cloud, database, or self-hosted credentials.

`aliyunSources`, `nacosSources`, and self-hosted `clusters` are trusted server-side registrations keyed by a stable alias. Every enabled entry must contain an explicit canonical environment (`dev`, `qa`, `uat`, or `prod`), Region, stable provider identity, and enabled flag. Aliyun requires a product and non-empty instance-ID allowlist. Nacos requires the MSE instance ID, Namespace ID, safe Namespace display name, non-empty exact Group-to-Data-ID allowlist, and non-empty canonical product allowlist; wildcards and inferred Namespace/Group/Data ID/product/environment are forbidden. Self-hosted RocketMQ requires its stable cluster alias, instance ID, and HTTPS base URI. Startup validation rejects blank aliases, blank/unknown environments, empty allowlists, oversized registrations, duplicate stable identities, unknown Regions/products, and any attempt to infer environment from Namespace/Data ID/instance text. No provider may invent an environment or expand a registration when an exact field is absent.

`InfrastructurePropertiesSecretSafetyTest` constructs all three registration classes with synthetic identities and asserts their maps are defensively copied for policy use, their checked-in defaults are empty, and no registration property can carry a password/token field. It also proves Nacos production registration is rejected, that blank/overlong/control-character/CRLF/URL/userinfo/credential-shaped Namespace display names fail startup, and that changing/removing environment, Region, MSE instance ID, Namespace ID, Namespace display name, Group, Data ID, product, alias, or enabled state removes the matching allowed location without remote discovery.

Self-hosted RocketMQ registrations may use `prod`, but registration is not authorization. `registeredLocations()` may describe an exact enabled HTTPS registration only after the global kill switch and credential guard pass; it is user-agnostic and does not inspect permissions, actions, `productionEnabled`, `productionProducts`, or `productionDeepScanProducts`. User-visible production scope and scheduled/system deep-scan permission are applied later by separate policy methods. Configuration tests prove registrations remain inert when the global switch or credentials are invalid, while changing user permissions or action never changes the offline registered tuple set.

Add placeholders only; no real values:

```yaml
quotehub:
  infrastructure:
    resource-catalog:
      enabled: ${QUOTEHUB_INFRA_CATALOG_ENABLED:false}
      production-enabled: ${QUOTEHUB_INFRA_PRODUCTION_ENABLED:false}
      production-products: ${QUOTEHUB_INFRA_PRODUCTION_PRODUCTS:RDS,POLARDB}
      production-deep-scan-products: ${QUOTEHUB_INFRA_PRODUCTION_DEEP_SCAN_PRODUCTS:}
      aliyun-regions: ${QUOTEHUB_INFRA_ALIYUN_REGIONS:}
      aliyun-sources: {}
      nacos-sources: {}
    self-hosted-rocket-mq:
      enabled: ${QUOTEHUB_ROCKETMQ_READONLY_ENABLED:false}
      username: ${QUOTEHUB_ROCKETMQ_READONLY_USERNAME:}
      password: ${QUOTEHUB_ROCKETMQ_READONLY_PASSWORD:}
      clusters: {}
    audit:
      hmac-key: ${QUOTEHUB_INFRA_AUDIT_HMAC_KEY:}
```

Trusted source registrations are supplied through external server configuration; the checked-in YAML keeps the Aliyun, Nacos, and self-hosted registration maps empty and `.env.example` documents only non-secret configuration-key names. Keep every secret default empty. `production-products` controls instance-directory visibility only. `production-deep-scan-products` is a separate action allowlist and defaults empty; it is necessary but not sufficient for production Database/Table, Topic/Group, or Elasticsearch deep scanning because an independently registered read-only source is still required. There is no configurable missing-count threshold: `InfrastructureResourceCatalogServiceImpl` owns the fixed constant `MISSING_SUCCESS_THRESHOLD = 2`, and configuration values `1` or `3` cannot bind or alter it. Add a reflection/binding test proving `ResourceCatalog` exposes no missing-threshold property.

- [ ] **Step 5: Implement immutable safe models and SHA-256 key factory**

Use Lombok `@Value`/`@Builder`. No model `toString()` may contain credentials or arbitrary SDK response objects.

```java
@Value
@Builder
public class ScannedInfrastructureResource {
    InfrastructureResourceType resourceType;
    String resourceName;
    String parentPath;
    Map<String, String> safeAttributes;
}
```

Define the supporting types before any provider, mapper service, or scheduler references them:

```java
public enum InfrastructureScanStatus {
    SUCCESS, PARTIAL, FAILED
}

public enum InfrastructureProductType {
    MYSQL,
    POSTGRESQL,
    POLARDB_MYSQL,
    POLARDB_POSTGRESQL,
    RDS,
    POLARDB,
    KAFKA,
    ROCKETMQ,
    ELASTICSEARCH,
    REDIS;

    public boolean isDatabase() {
        return this == MYSQL || this == POSTGRESQL
                || this == POLARDB_MYSQL || this == POLARDB_POSTGRESQL
                || this == RDS || this == POLARDB;
    }

    public static InfrastructureProductType require(String value) {
        try {
            return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
    }
}

public enum InfrastructureProviderType {
    ALIYUN, NACOS, SELF_HOSTED
}

public enum InfrastructureResourceType {
    INSTANCE, DATABASE, SCHEMA, TABLE, TOPIC, CONSUMER_GROUP, INDEX, ALIAS, DATA_STREAM
}

public enum InfrastructureConsolePageType {
    INSTANCE, TOPIC, CONSUMER_GROUP, INDEX, ALIAS, DATA_STREAM
}

public enum InfrastructureVerifyScope {
    RESOURCE_ONLY, ALL_LOCATIONS
}

public enum InfrastructureVerificationStatus {
    FOUND, NOT_FOUND, PARTIAL, FAILED
}

@Value
@Builder
public class InfrastructureVerificationTarget {
    String resourceKey;
    InfrastructureProductType productType;
    InfrastructureResourceType resourceType;
    String resourceName;
    String parentPath;
}

@Value
@Builder
public class InfrastructureVerificationResult {
    InfrastructureVerificationStatus status;
    String sourceKey;
    String resourceKey;
    ScannedInfrastructureResource resource;
    InfrastructureCatalogErrorCode errorCode;
    Instant attemptedAt;
    long durationMillis;
}

public enum InfrastructureCatalogAction {
    OPTIONS, SEARCH, DETAIL, VERIFY, REFRESH, CONSOLE_LINK, LIVE_SEARCH, DEEP_SCAN
}

public enum InfrastructureCatalogErrorCode {
    CATALOG_NOT_READY("资源目录尚未建立"),
    SOURCE_DISABLED("当前来源未启用"),
    SOURCE_PARTIAL("部分来源扫描失败"),
    SOURCE_TIMEOUT("来源扫描超时"),
    SOURCE_BUSY("来源正在扫描"),
    SOURCE_DISCOVERY_FAILED("来源发现失败"),
    SOURCE_REGISTRATION_INVALID("来源注册无效"),
    READONLY_CREDENTIAL_REQUIRED("缺少已验证的只读身份"),
    READONLY_VERIFICATION_FAILED("只读身份校验失败"),
    RESOURCE_NOT_FOUND("资源不存在或已失效"),
    CONSOLE_LINK_UNAVAILABLE("控制台链接不可用"),
    SCOPE_FORBIDDEN("请求范围无权访问"),
    RATE_LIMITED("请求过于频繁"),
    UNSUPPORTED_RESOURCE_TYPE("资源类型暂未适配"),
    INVALID_REQUEST("请求参数不合法"),
    INTERNAL_ERROR("基础设施查询失败");

    private final String safeMessage;

    InfrastructureCatalogErrorCode(String safeMessage) {
        this.safeMessage = safeMessage;
    }

    public String getSafeMessage() {
        return safeMessage;
    }
}

public final class InfrastructureCatalogException extends BizException {
    private final InfrastructureCatalogErrorCode errorCode;

    public InfrastructureCatalogException(InfrastructureCatalogErrorCode errorCode) {
        super(errorCode.getSafeMessage());
        this.errorCode = errorCode;
    }

    public InfrastructureCatalogErrorCode getErrorCode() {
        return errorCode;
    }
}

@Value
@Builder
public class InfrastructureSourceDiscovery {
    InfrastructureScanStatus status;
    List<InfrastructureSource> sources;
    InfrastructureCatalogErrorCode errorCode;
    Instant attemptedAt;

    public static InfrastructureSourceDiscovery success(
            List<InfrastructureSource> sources, Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.SUCCESS, sources, null, attemptedAt);
    }

    public static InfrastructureSourceDiscovery partial(
            List<InfrastructureSource> sources,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.PARTIAL, sources, errorCode, attemptedAt);
    }

    public static InfrastructureSourceDiscovery failed(
            InfrastructureCatalogErrorCode errorCode, Instant attemptedAt) {
        return new InfrastructureSourceDiscovery(
                InfrastructureScanStatus.FAILED, Collections.emptyList(), errorCode, attemptedAt);
    }
}

@Value
@Builder
public class InfrastructureScanScope {
    String environment;
    Set<InfrastructureProviderType> providerTypes;
    Set<InfrastructureProductType> productTypes;
    Set<InfrastructureResourceType> requestedResourceTypes;
    Set<String> regionIds;
    Set<String> registrationAliases;
}

@Value
public class InfrastructureAccessScope {
    boolean viewAllowed;
    boolean configAllowed;
}

@Value
@Builder
public class InfrastructureAllowedLocation {
    InfrastructureProviderType providerType;
    String environment;
    String regionId;
    InfrastructureProductType productType;
    String registrationAlias;
    String instanceId;
    String namespaceId;
    String namespaceName;
    String group;
    String dataId;
}

@Value
@Builder
public class InfrastructureRefreshScope {
    String environment;
    InfrastructureProviderType providerType;
    InfrastructureProductType productType;
    String registrationAlias;
    Set<InfrastructureResourceType> requestedResourceTypes;
}

@Value
@Builder
public class InfrastructureSource {
    String sourceKey;
    InfrastructureProviderType providerType;
    String environment;
    String regionId;
    InfrastructureProductType productType;
    String registrationAlias;
    String instanceId;
    String instanceName;
    String clusterAlias;
    String namespaceId;
    String namespaceName;
    String group;
    String dataId;
    SourceLocator connectionLocator;
    Map<String, String> safeAttributes;
}

@Value
@Builder
public class InfrastructureScanBatch {
    InfrastructureScanStatus status;
    List<ScannedInfrastructureResource> resources;
    InfrastructureCatalogErrorCode errorCode;
    String errorSummary;
    Instant attemptedAt;
    long durationMillis;

    public static InfrastructureScanBatch success(
            List<ScannedInfrastructureResource> resources, Instant attemptedAt, long durationMillis) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.SUCCESS, resources, null, null, attemptedAt, durationMillis);
    }

    public static InfrastructureScanBatch partial(
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt, long durationMillis) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.PARTIAL, resources, errorCode, null, attemptedAt, durationMillis);
    }

    public static InfrastructureScanBatch failed(
            InfrastructureCatalogErrorCode errorCode, Instant attemptedAt) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.FAILED, Collections.emptyList(),
                errorCode, null, attemptedAt, 0L);
    }
}
```

`InfrastructureSource.registrationAlias` is always the trusted server-side registration map key, including Nacos, not a request value; it is persisted for later configuration-revocation checks but is not exposed as a credential. `InfrastructureSource.connectionLocator` is the existing secret-free `SourceLocator`; it is present only for test Nacos sources. Cloud and self-hosted sources use trusted instance IDs or cluster aliases and leave it `null`. Every Provider converts external strings to `InfrastructureProductType` at its boundary; unknown values fail closed. Catalog grouping and scanner registration use that canonical enum, while RDS/PolarDB database dialect is derived only from the validated cloud `engine` attribute or an approved connection locator. Every model constructor defensively copies collection/map inputs into unmodifiable instances. `InfrastructureScanBatch.errorSummary` accepts only a fixed, length-limited safe summary and never an exception message.

For Nacos, `namespaceId` and `namespaceName` are separate persisted identity/display fields. The provider maps both from the current validated `NacosCatalogSourceRegistration`; discovery may only confirm the display name, never supply an unregistered replacement. Detail services read the persisted `namespaceName` directly and must not reconstruct it from `safeAttributes`, a new resolver call, or remote discovery.

`InfrastructureVerificationTarget` is constructed only from a persisted catalog row. Its product/resource/name/parent identity must exactly match the row selected by `resourceKey`. `InfrastructureVerificationResult` represents one source and one target only: it cannot contain a collection of unrelated resources, cannot trigger provider discovery, and cannot encode a cross-source fan-out. `ALL_LOCATIONS` is coordinated above scanners by invoking the same exact target operation separately for each already-authorized persisted location.

`InfrastructureResourceKeyFactory` must length-prefix each component before hashing and return lowercase hexadecimal SHA-256. Normalize provider, Region, product enum, resource enum, and host-like stable coordinates with `Locale.ROOT`; normalize free-form resource names and parent paths with Unicode NFC plus trim but preserve case. Topic/Group names and quoted database identifiers can be case-sensitive and must not collapse.

`InfrastructureResourceIdentityValidator` validates every `InfrastructureSource` and `ScannedInfrastructureResource` before key generation and again before persistence. Use closed lengths: environment/provider/enum `32`, Region `64`, instance/cluster/Nacos coordinate `256`, Namespace display name `256`, resource name `512`, parent path `1024`; reject ISO controls, CRLF, blank required identity, URL/userinfo/credential-shaped identity, unknown enums, and overlong values. `namespaceName` is Unicode-NFC-normalized and trimmed, but never lower-cased; it is accepted only from the current Nacos registration and must match any nonblank validated discovery display name.

- [ ] **Step 6: Implement a closed safe-attribute registry**

Register exact typed fields. Each field maps to a validator such as bounded non-negative integer, closed enum, bounded plain text, or bounded capacity number; do not use one generic string rule:

```java
allowed(MYSQL, INSTANCE, "displayName");
allowed(MYSQL, DATABASE);
allowed(MYSQL, TABLE);
allowed(POLARDB_MYSQL, INSTANCE, "displayName");
allowed(POLARDB_MYSQL, DATABASE);
allowed(POLARDB_MYSQL, TABLE);
allowed(POSTGRESQL, INSTANCE, "displayName");
allowed(POSTGRESQL, DATABASE);
allowed(POSTGRESQL, SCHEMA);
allowed(POSTGRESQL, TABLE);
allowed(POLARDB_POSTGRESQL, INSTANCE, "displayName");
allowed(POLARDB_POSTGRESQL, DATABASE);
allowed(POLARDB_POSTGRESQL, SCHEMA);
allowed(POLARDB_POSTGRESQL, TABLE);
allowed(KAFKA, INSTANCE, "displayName", "status", "version", "specification");
allowed(KAFKA, TOPIC, "partitionCount", "replicaCount");
allowed(KAFKA, CONSUMER_GROUP, "state", "memberCount", "subscriptionCount");
allowed(ROCKETMQ, INSTANCE, "displayName", "status", "version", "specification");
allowed(ROCKETMQ, TOPIC);
allowed(ROCKETMQ, CONSUMER_GROUP, "state", "subscriptionCount");
allowed(ELASTICSEARCH, INSTANCE, "displayName", "status", "version", "specification");
allowed(ELASTICSEARCH, INDEX, "health", "primaryShards", "replicaShards");
allowed(ELASTICSEARCH, ALIAS, "indexCount");
allowed(ELASTICSEARCH, DATA_STREAM, "generation", "backingIndexCount");
allowed(REDIS, INSTANCE, "displayName", "version", "specification", "capacity", "securityState");
allowed(RDS, INSTANCE, "displayName", "engine", "engineVersion", "status", "instanceClass");
allowed(POLARDB, INSTANCE, "displayName", "engine", "engineVersion", "status", "dbType");
```

Reject keys matching secret terms and values longer than 512 characters before returning an unmodifiable map. Reject URL/userinfo/credential-shaped values. `displayName` is Unicode-NFC-normalized bounded plain text and is legal only on the explicitly listed `INSTANCE` tuples; it never participates in source/resource key generation and never replaces `resourceName`. Integer fields are canonical base-10 non-negative values with field-specific maxima; status/health/security fields use closed enum sets; capacity and specification fields use bounded reviewed formats. Every scanner test asserts all emitted attributes pass this registry, and the validator test enumerates every registered `(product, resourceType, field)` tuple so an added scanner field cannot silently bypass validation.

- [ ] **Step 7: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceKeyFactoryTest,InfrastructureResourceIdentityValidatorTest,SafeResourceAttributeValidatorTest,InfrastructurePropertiesSecretSafetyTest,SelfHostedRocketMqCredentialGuardTest' test
mvn -q -DskipTests compile
git add backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java `
        backend/src/main/java/com/quotehub/admin/config/SelfHostedRocketMqProperties.java `
        backend/src/main/java/com/quotehub/admin/config/AliyunCatalogSourceRegistration.java `
        backend/src/main/java/com/quotehub/admin/config/NacosCatalogSourceRegistration.java `
        backend/src/main/java/com/quotehub/admin/config/SelfHostedRocketMqClusterRegistration.java `
        backend/src/main/java/com/quotehub/admin/config/InfrastructureAuditProperties.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqCredentialGuard.java `
        backend/src/main/resources/application.yml .env.example `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog `
        backend/src/test/java/com/quotehub/admin/config/InfrastructurePropertiesSecretSafetyTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqCredentialGuardTest.java
git commit -m "feat: define infrastructure resource catalog models"
git status --short
```

Expected after the commit: only the pre-existing `.superpowers/` scratch directory is untracked. Any Task 6 registration/model/config/test file still shown by `git status --short` is a blocker; stage it in the same Task 6 commit instead of continuing.

---

### Task 7: Verify live schema and add catalog persistence mappings

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceScanState.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogQuery.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceScanStateMapper.java`
- Create: `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`
- Create: `backend/src/main/resources/mapper/InfrastructureResourceScanStateMapper.xml`
- Test: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureResourceMapperContractTest.java`
- No SQL file is created or committed.

- [ ] **Step 1: Restore a working Python runtime before any schema claim**

Use one verified interpreter end-to-end:

```powershell
python --version
python -m pip install -r scripts/requirements.txt
python scripts/db_tool.py tables
python scripts/db_tool.py schema sys_audit_log
python scripts/db_tool.py schema infra_resource_catalog
python scripts/db_tool.py schema infra_resource_scan_state
```

Expected:

- the first two catalog tables are either absent or their exact current schemas are printed
- no `.env` content is printed

If Python is unavailable or either table already exists with conflicting columns, stop this task and report the blocker. Do not write or execute DDL.

- [ ] **Step 2: Write a mapper contract test**

The test loads both XML resources and verifies all required statement IDs exist:

```java
@Test
void catalogMappersExposeEveryRequiredStatement() throws Exception {
    Configuration configuration = parse(
            "mapper/InfrastructureResourceCatalogMapper.xml",
            "mapper/InfrastructureResourceScanStateMapper.xml");
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.upsertBatch"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.selectGroupPage"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.selectGroupLocations"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.incrementMissing"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.markInactive"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceCatalogMapper.touchVerified"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceScanStateMapper.upsert"));
    assertTrue(configuration.hasStatement("com.quotehub.admin.mapper.InfrastructureResourceScanStateMapper.selectBySourceKeys"));
}
```

The same test reads the XML text and asserts: no MyBatis dollar-brace substitution; search uses `LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\'`; active rows are mandatory; grouping includes canonical `product_type`, `resource_type`, `resource_name`, and `parent_path`; current trusted-location filtering binds provider, environment, Region, product, registration alias, instance ID, Namespace ID, Namespace display name, Group, and Data ID from `query.allowedCatalogLocations` and returns no row when that list is empty; `LIMIT`/`OFFSET` are bound parameters. The query never interpolates an alias, instance ID, Region, source key, or Nacos coordinate.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceMapperContractTest' test
```

Expected: FAIL because the mapper resources do not exist.

- [ ] **Step 4: Implement entities and mapper interfaces**

The catalog entity contains the exact logical columns approved in the spec, including `registrationAlias`, nullable `namespaceId`/`namespaceName`/`configGroup`/`dataId`, and `consecutiveMissingCount`. Those registration fields are used only for current-policy matching and dev/qa/uat safe detail projection; they are never accepted from an HTTP request. The scan-state entity contains fixed safe error fields only.

The mapper contract asserts `namespace_name` is present in insert/update/select/result-map clauses and maps only to `namespaceName`; `namespace_id` maps only to `namespaceId`. A persistence fixture round-trips two different values and proves neither is sourced from JSON `safe_attributes`.

Define a persistence-only query type here so the mapper does not depend on the later HTTP DTO:

```java
@Value
@Builder
public class InfrastructureCatalogQuery {
    String keywordLike;
    List<String> environments;
    List<InfrastructureProductType> productTypes;
    List<InfrastructureResourceType> resourceTypes;
    List<InfrastructureAllowedLocation> allowedCatalogLocations;
    int offset;
    int pageSize;
}
```

The mapper interface must expose:

```java
int upsertBatch(@Param("records") List<InfrastructureResourceCatalog> records);
List<InfrastructureResourceCatalog> selectActiveBySourceKey(@Param("sourceKey") String sourceKey);
int incrementMissing(@Param("resourceKeys") List<String> resourceKeys,
                     @Param("updateTime") LocalDateTime updateTime);
int resetMissing(@Param("resourceKeys") List<String> resourceKeys,
                 @Param("updateTime") LocalDateTime updateTime);
int markInactive(@Param("resourceKeys") List<String> resourceKeys,
                 @Param("threshold") int threshold,
                 @Param("updateTime") LocalDateTime updateTime);
List<InfrastructureResourceCatalog> selectGroupPage(@Param("query") InfrastructureCatalogQuery query);
long countGroups(@Param("query") InfrastructureCatalogQuery query);
InfrastructureResourceCatalog selectByResourceKey(@Param("resourceKey") String resourceKey);
List<InfrastructureResourceCatalog> selectGroupLocations(
        @Param("productType") InfrastructureProductType productType,
        @Param("resourceType") InfrastructureResourceType resourceType,
        @Param("resourceName") String resourceName,
        @Param("parentPath") String parentPath);
int markOneInactive(@Param("resourceKey") String resourceKey,
                    @Param("updateTime") LocalDateTime updateTime);
int touchVerified(@Param("resourceKeys") List<String> resourceKeys,
                  @Param("verifiedAt") LocalDateTime verifiedAt);
```

`InfrastructureResourceScanStateMapper` exposes:

```java
int upsert(@Param("state") InfrastructureResourceScanState state);
List<InfrastructureResourceScanState> selectBySourceKeys(
        @Param("sourceKeys") List<String> sourceKeys);
```

`upsertBatch` uses a bound MySQL insert-with-duplicate-key-update statement and never changes `resource_key`, `source_key`, or `first_seen_at` on update. Search returns only `active = 1` unless an internal maintenance query explicitly requests otherwise. The service supplies an already escaped `keywordLike`; XML never receives the raw keyword. `selectGroupLocations` and its XML predicate require canonical `product_type`, `resource_type`, case-preserved `resource_name`, and `parent_path`; same-name resources from different products cannot share a detail group. Group detail loads scan states with one `selectBySourceKeys` call, never one query per location. Contract tests include same-name/same-parent Kafka Topic and RocketMQ Topic rows and prove strict product isolation. A successful exact verification calls `touchVerified`; exact `RESOURCE_NOT_FOUND` updates `last_verified_at` and `active = 0` together; timeout/failure does not claim a successful verification timestamp.

- [ ] **Step 5: Run mapper contract and compile**

```powershell
mvn -q '-Dtest=InfrastructureResourceMapperContractTest' test
mvn -q -DskipTests compile
```

Expected: PASS.

- [ ] **Step 6: Prepare manual DDL in the task handoff, not in the repository**

The DDL must create only absent tables, use auto-increment `id`, a unique `resource_key` on the catalog table, a non-unique lookup index on catalog `source_key`, bounded `registration_alias`/`namespace_id`/`namespace_name`/`config_group`/`data_id` location columns, a unique `source_key` on the scan-state table, JSON-compatible `safe_attributes`, and no secret columns. `scripts/db_tool.py` deliberately rejects DDL without `--execute`, and MySQL DDL may implicitly commit, so do not claim or attempt a dry run through that tool. Validate the SQL by comparing every column/index to the live `tables`/`schema` output and by parser/text review only; do not commit or execute it. The user decides whether to execute the reviewed DDL.

- [ ] **Step 7: Commit code only**

```powershell
git add backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java `
        backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceScanState.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogQuery.java `
        backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java `
        backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceScanStateMapper.java `
        backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml `
        backend/src/main/resources/mapper/InfrastructureResourceScanStateMapper.xml `
        backend/src/test/java/com/quotehub/admin/mapper/InfrastructureResourceMapperContractTest.java
git commit -m "feat: add infrastructure resource catalog mappings"
```

---

### Task 8: Implement transactional catalog reconciliation and two-success invalidation

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImpl.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImplTest.java`

- [ ] **Step 1: Write failing reconciliation tests with mocked mappers**

Cover:

```java
@Test
void partialPersistsSafeResourcesWithoutChangingMissingState() {
    Instant attemptedAt = Instant.parse("2026-07-21T10:00:00Z");
    ScannedInfrastructureResource instance = resource(
            InfrastructureResourceType.INSTANCE, "registered-instance", "");
    service.reconcile(source, InfrastructureScanBatch.partial(
            Collections.singletonList(instance),
            InfrastructureCatalogErrorCode.SOURCE_PARTIAL, attemptedAt, 25L));

    verify(catalogMapper).upsertBatch(anyList());
    verify(catalogMapper, never()).resetMissing(anyList(), any());
    verify(catalogMapper, never()).incrementMissing(anyList(), any());
    verify(catalogMapper, never()).markInactive(anyList(), anyInt(), any());
    verify(scanStateMapper).upsert(any());
}

@Test
void failedScanWritesOnlyScanState() {
    service.reconcile(source, InfrastructureScanBatch.failed(
            InfrastructureCatalogErrorCode.SOURCE_TIMEOUT,
            Instant.parse("2026-07-21T10:00:00Z")));

    verify(catalogMapper, never()).upsertBatch(anyList());
    verify(catalogMapper, never()).selectActiveBySourceKey(anyString());
    verify(scanStateMapper).upsert(any());
}

@Test
void successfulScanResetsSeenAndIncrementsOnlyMissingRows() {
    Instant attemptedAt = Instant.parse("2026-07-21T10:00:00Z");
    LocalDateTime updateTime = LocalDateTime.ofInstant(attemptedAt, ZoneOffset.UTC);
    String seenKey = "resource-seen";
    String missingKey = "resource-missing";
    ScannedInfrastructureResource seen = resource(
            InfrastructureResourceType.TABLE, "orders", "trade");
    when(keyFactory.resourceKey(source, seen)).thenReturn(seenKey);
    when(catalogMapper.selectActiveBySourceKey(source.getSourceKey()))
            .thenReturn(Arrays.asList(existing(seenKey), existing(missingKey)));

    service.reconcile(source, InfrastructureScanBatch.success(
            Collections.singletonList(seen), attemptedAt, 25L));

    verify(catalogMapper).resetMissing(Collections.singletonList(seenKey), updateTime);
    verify(catalogMapper).incrementMissing(Collections.singletonList(missingKey), updateTime);
    verify(catalogMapper).markInactive(Collections.singletonList(missingKey), 2, updateTime);
}
```

The partial test preloads an old active resource and asserts it remains active with the same missing count while the newly returned safe `INSTANCE` is inserted. Validation failure of any PARTIAL resource rejects the transaction rather than persisting an unsafe map. The local test helpers must be concrete constructors: `existing(String resourceKey)` returns an active entity with that exact key, and `resource(InfrastructureResourceType type, String name, String parentPath)` returns a `ScannedInfrastructureResource` with an empty safe-attribute map. Also assert: exact FOUND calls `touchVerified` for the verified keys; exact `RESOURCE_NOT_FOUND` calls `markOneInactive(resourceKey, updateTime)` immediately; timeout/failure calls neither method. Assert the implementation declares `private static final int MISSING_SUCCESS_THRESHOLD = 2`, has no constructor/configuration threshold argument, and always passes that constant to `markInactive`.

- [ ] **Step 2: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceCatalogServiceImplTest' test
```

Expected: FAIL because the service does not exist.

- [ ] **Step 3: Implement source-scoped transactional reconciliation**

```java
@Transactional
public void reconcile(InfrastructureSource source, InfrastructureScanBatch batch) {
    if (batch.getStatus() == InfrastructureScanStatus.FAILED) {
        scanStateMapper.upsert(toState(source, batch));
        return;
    }
    List<InfrastructureResourceCatalog> incoming = toEntities(source, batch.getResources());
    LocalDateTime updateTime = LocalDateTime.ofInstant(batch.getAttemptedAt(), ZoneOffset.UTC);
    if (!incoming.isEmpty()) {
        catalogMapper.upsertBatch(incoming);
    }
    if (batch.getStatus() == InfrastructureScanStatus.PARTIAL) {
        scanStateMapper.upsert(toState(source, batch));
        return;
    }
    Set<String> seen = incoming.stream()
            .map(InfrastructureResourceCatalog::getResourceKey)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    List<String> missing = catalogMapper.selectActiveBySourceKey(source.getSourceKey()).stream()
            .map(InfrastructureResourceCatalog::getResourceKey)
            .filter(key -> !seen.contains(key))
            .collect(Collectors.toList());
    resetMissing(seen, updateTime);
    incrementAndDeactivate(missing, updateTime);
    scanStateMapper.upsert(toState(source, batch));
}
```

`toEntities` runs identity and safe-attribute validation for SUCCESS and PARTIAL before any mapper write. PARTIAL upserts only the validated resources it actually received, then records scan state; it never selects old rows, resets/increments missing counters, or deactivates. FAILED writes only scan state. Use `ObjectMapper` to serialize only the already-validated safe map. Do not accept raw SDK objects.

- [ ] **Step 4: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceCatalogServiceImplTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogService.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImpl.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImplTest.java
git commit -m "feat: reconcile infrastructure resource catalog"
```

---

### Task 9: Add resource scope policy, source-provider registry, and test-only Nacos provider

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureResourcePolicy.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureSourceProvider.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureSourceProviderRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/NacosConnectionProvider.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureResourcePolicyTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/NacosConnectionProviderTest.java`

- [ ] **Step 1: Write failing production-scope tests**

```java
@ParameterizedTest
@ValueSource(strings = {"prd", "prod", "production"})
void nacosProviderNeverAcceptsProduction(String environment) {
    assertThrows(BizException.class,
            () -> policy.requireNacosEnvironment(environment));
}

@Test
void productionCloudScopeRequiresBothFeatureAndProductAllowlist() {
    properties.getResourceCatalog().setProductionEnabled(true);
    properties.getResourceCatalog().setProductionProducts(Arrays.asList("RDS", "POLARDB"));
    policy.requireCloudScope("prod", InfrastructureProductType.RDS);
    assertThrows(BizException.class, () -> policy.requireCloudScope(
            "prod", InfrastructureProductType.KAFKA));
}

@Test
void productionActionsFailClosedByPermissionProductResourceTypeAndAction() {
    properties.getResourceCatalog().setProductionEnabled(true);
    properties.getResourceCatalog().setProductionProducts(Arrays.asList("RDS", "POLARDB"));
    InfrastructureAccessScope both = new InfrastructureAccessScope(true, true);

    policy.requireProductionAction(
            "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
            InfrastructureCatalogAction.SEARCH, both);
    assertThrows(BizException.class, () -> policy.requireProductionAction(
            "prod", InfrastructureProductType.RDS, InfrastructureResourceType.TABLE,
            InfrastructureCatalogAction.VERIFY, both));
    assertThrows(BizException.class, () -> policy.requireProductionAction(
            "prod", InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
            InfrastructureCatalogAction.SEARCH, both));
    assertThrows(BizException.class, () -> policy.requireProductionAction(
            "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
            InfrastructureCatalogAction.LIVE_SEARCH, both));
    assertThrows(BizException.class, () -> policy.requireProductionAction(
            "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
            InfrastructureCatalogAction.SEARCH,
            new InfrastructureAccessScope(true, false)));

    properties.getResourceCatalog().setProductionDeepScanProducts(Collections.singletonList("RDS"));
    policy.requireProductionAction(
            "prod", InfrastructureProductType.RDS, InfrastructureResourceType.TABLE,
            InfrastructureCatalogAction.VERIFY, both);
}
```

Add registration/scope cases proving:

- empty, unknown, or inferred environments fail with `SOURCE_REGISTRATION_INVALID`;
- a Nacos locator whose registration alias, environment, Region, MSE instance ID, Namespace ID, Namespace display name, Group, Data ID, or product is absent/mismatched in `nacosSources` is rejected before `InfrastructureConnectionResolver.discoverSources`;
- production Nacos is rejected before resolver/provider discovery and the resolver has zero interactions;
- disabled or removed Aliyun/Nacos/self-hosted registrations are absent from `registeredLocations()`;
- `requireProductionLocation` rejects a persisted row whose provider, Region, product, registration alias, instance ID, or requested action no longer matches the current registration/allowlists.
- `registeredLocations()` is identical for different user access/action values and before/after mocked resolver discovery because it is generated offline only from current registration maps; `allowedCatalogScope` is the separate user authorization projection.
- `allowedCatalogScope(access, action, requestedResourceTypes)` rejects absent/empty resource types and applies the actual endpoint action before any provider, resolver, scanner, gateway, or link interaction.
- `requireScheduledScan(source, requestedResourceTypes)` requires no user access object and fails closed before any self-hosted Topic/Consumer Group gateway list call.

At Task 9, use a parameterized policy test that changes/removes exactly one Nacos field: enabled, alias, environment, Region, MSE instance ID, Namespace ID, Namespace display name, Group, Data ID, or product. Every mutation removes the tuple from `registeredLocations()`, and the resolver has zero interactions. Task 15 reuses the same cases against search/detail/verify after those services exist and proves both resolver and scanner have zero interactions.

Add a second table over `dev`, `qa`, `uat`, and `prod` self-hosted registrations. Invalid global switch/credential cases from Task 6 yield no registered tuple and zero provider/gateway interactions. Valid `dev`/`qa`/`uat` registrations appear in `registeredLocations()` without a user context. A valid `prod` registration may also appear in that offline set, but it is absent from `allowedCatalogScope` until both permissions, `productionEnabled`, `productionProducts`, the actual action, and requested resource types permit it. Topic/Consumer Group requires `productionDeepScanProducts`; `INSTANCE` does not. This test explicitly proves provider discovery never depends on action or access fields.

- [ ] **Step 2: Write a failing Nacos-provider test**

Mock `InfrastructureConnectionResolver.discoverSources` and assert the provider maps only locators matching an enabled `NacosCatalogSourceRegistration` without calling `withResolvedConnection`. It copies the registration's canonical `dev`/`qa`/`uat` environment, Region, and safe Namespace display name, requires exact MSE instance ID/Namespace ID/Group/Data ID/product allowlists, and never derives or widens those values from locator text, cluster name, request scope, old catalog rows, or discovery output. Ordinary/unknown Kafka or Elasticsearch credentials are not promoted into deep-scan sources.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourcePolicyTest,NacosConnectionProviderTest' test
```

- [ ] **Step 4: Implement separate catalog policy**

Do not relax `InfrastructureConnectionPolicy`. The new policy has explicit methods:

```java
void requireCatalogEnabled();
void requireNacosEnvironment(String environment);
void requireCloudScope(String environment, InfrastructureProductType productType);
void requireProductionAccess(boolean hasView, boolean hasConfig);
void requireLiveSearchEnvironment(String environment);
void requireProductionAction(String environment,
                             InfrastructureProductType productType,
                             InfrastructureResourceType resourceType,
                             InfrastructureCatalogAction action,
                             InfrastructureAccessScope access);
void requireProductionLocation(InfrastructureResourceCatalog location,
                               InfrastructureCatalogAction action,
                               InfrastructureAccessScope access);
List<InfrastructureAllowedLocation> registeredLocations();
List<InfrastructureAllowedLocation> allowedCatalogScope(
        InfrastructureAccessScope access,
        InfrastructureCatalogAction action,
        Set<InfrastructureResourceType> requestedResourceTypes);
void requireScheduledScan(
        InfrastructureSource source,
        Set<InfrastructureResourceType> requestedResourceTypes);
List<InfrastructureAllowedLocation> requireRefreshScope(
        InfrastructureRefreshScope scope, InfrastructureAccessScope access);
```

`requireNacosEnvironment` accepts only `dev`, `qa`, `uat`. `requireLiveSearchEnvironment` rejects production unconditionally. `requireProductionAction` is a no-op for test environments; for production it requires both permissions, `productionEnabled`, product membership in `productionProducts`, rejects `LIVE_SEARCH`, and additionally requires product membership in `productionDeepScanProducts` whenever the resource type is not `INSTANCE` or the action is `DEEP_SCAN`. `allowedCatalogScope` calls this method for every requested production resource type using the endpoint's actual action. `requireProductionLocation` repeats that decision against a persisted location immediately before detail, verify, scanner/gateway, or link-builder work and additionally requires every provider-specific registration field to match. Unknown actions, products, resource types, environments, aliases, and empty requested-resource sets fail closed.

`registeredLocations()` is built offline only from current enabled Aliyun, Nacos, and self-hosted registrations. It does not read HTTP input, user access, actions, old catalog rows, resolver output, provider discovery, or gateway health. Each Nacos tuple contains canonical environment, Region, registration alias, MSE instance ID, Namespace ID, safe Namespace display name, exact Group, exact Data ID, and product. A self-hosted tuple additionally requires the global credential guard plus an exact enabled HTTPS registration, in every environment. `allowedCatalogScope` is the only user projection: it takes a non-empty canonical resource-type set, applies view/config and production action gates, and returns an immutable subset for mapper/search/options/detail/verify/refresh use. An empty result returns no catalog rows. A configuration-revocation regression test leaves an old active row in the mapper, revokes each provider-specific field, and proves search/options/detail/verify return no location while resolver, scanners, gateways, and link builders have zero interactions.

For `SELF_HOSTED/ROCKETMQ/prod`, `allowedCatalogScope` and `requireProductionLocation` require: global guard availability, production feature enabled, `ROCKETMQ` in `productionProducts`, an enabled exact prod registration, strict HTTPS, both permissions, and the actual action/resource gate. Topic/Consumer Group and every `DEEP_SCAN` require `ROCKETMQ` in `productionDeepScanProducts`; an `INSTANCE`-only catalog action does not. Any failure returns `SCOPE_FORBIDDEN` or `SOURCE_DISABLED` before provider/gateway/link work. Parameterized policy tests remove each condition and assert an empty visible scope plus zero provider/gateway interactions; dev/qa/uat still require the global guard and exact HTTPS registration but no production flags.

`requireScheduledScan(source, requestedResourceTypes)` is the separate system policy and never accepts or synthesizes `InfrastructureAccessScope`. It validates a non-empty canonical resource-type set, exact current source registration, HTTPS, and the global guard for every self-hosted environment. For production self-hosted Topic/Consumer Group it additionally requires `productionEnabled=true`, `productionProducts` contains `ROCKETMQ`, and `productionDeepScanProducts` contains `ROCKETMQ`. Missing any condition returns a fixed safe error before `listTopics` or `listConsumerGroups`. Manual refresh first passes `requireRefreshScope` using its real user/action/resource scope, then the scanner repeats `requireScheduledScan` against each discovered source; neither gate substitutes for the other.

Refresh does not resolve an arbitrary or unique catalog row. The request is converted to `InfrastructureRefreshScope`, including required trusted `registrationAlias` and a non-empty requested-resource-type set; `requireRefreshScope` invokes `allowedCatalogScope(access, REFRESH, requestedResourceTypes)`, requires both permissions, and resolves a non-empty, single-registration scope exclusively from current server registrations. It returns the bounded allowed-location tuples for that registration and rejects absent, disabled, ambiguous, production-forbidden, or field-mismatched scopes before provider discovery. Tests revoke the registration after creating the request and assert provider discovery has zero interactions.

- [ ] **Step 5: Implement provider registry and Nacos mapping**

```java
public interface InfrastructureSourceProvider {
    InfrastructureProviderType providerType();
    InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope);
}
```

The Nacos provider maps the existing `SourceLocator` fields into `InfrastructureSource`; it never resolves config content and returns `InfrastructureSourceDiscovery.success(sources, attemptedAt)`. It accepts only locators matching the scope's trusted registration aliases and every field of `nacosSources`, and it rejects production before calling resolver discovery. Registry construction rejects duplicate provider types and exposes only `require(InfrastructureProviderType providerType)` plus an immutable `all()` list for the scheduler. Controlled HTTP/config parsing boundaries may use `require(String value)` only to convert immediately to the canonical enum. The registry has no arbitrary class-name lookup or reflective provider loading.

- [ ] **Step 6: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourcePolicyTest,NacosConnectionProviderTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/provider `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider
git commit -m "feat: add infrastructure source provider policy"
```

---

### Task 10: Add read-only Alibaba Cloud inventory gateways and trusted console links

**Files:**
- Modify: `backend/pom.xml`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/DefaultAliyunCloudInventoryGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryProvider.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/model/CloudInfrastructureInstance.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/model/CloudNamedResource.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/link/AliyunConsoleTemplateRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/link/AliyunConsoleLinkBuilder.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/DefaultAliyunCloudInventoryGatewayTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryProviderTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/link/AliyunConsoleLinkBuilderTest.java`

- [ ] **Step 1: Add exact SDK dependencies**

```xml
<dependency><groupId>com.aliyun</groupId><artifactId>rds20140815</artifactId><version>10.3.2</version></dependency>
<dependency><groupId>com.aliyun</groupId><artifactId>polardb20170801</artifactId><version>5.8.0</version></dependency>
<dependency><groupId>com.aliyun</groupId><artifactId>alikafka20190916</artifactId><version>1.11.0</version></dependency>
<dependency><groupId>com.aliyun</groupId><artifactId>ons20190214</artifactId><version>2.0.2</version></dependency>
<dependency><groupId>com.aliyun</groupId><artifactId>elasticsearch20170613</artifactId><version>3.0.3</version></dependency>
<dependency><groupId>com.aliyun</groupId><artifactId>r_kvstore20150101</artifactId><version>5.0.0</version></dependency>
```

Use these read-only client calls only:

- RDS `describeDBInstances`
- PolarDB `describeDBClusters`
- Kafka `getInstanceList`, `getTopicList`, `getConsumerList`
- RocketMQ `onsInstanceInServiceList`, `onsTopicList`, `onsGroupList`
- Elasticsearch `listInstance`
- Redis `describeInstances`

- [ ] **Step 2: Write failing provider tests with a fake gateway**

Assert:

- production returns only products in `productionProducts`
- initial defaults expose RDS and PolarDB only
- only enabled structured registrations matching the requested canonical environment, Region, product, and instance-ID allowlist can produce sources
- blank/unknown environments, unregistered instances, duplicate aliases/source keys, and attempts to infer environment from instance text fail before an SDK call
- raw SDK models never reach provider output
- instance status/spec/version fields pass through the safe validator
- one product failure returns a partial batch without exposing the exception

Add a separate `DefaultAliyunCloudInventoryGatewayTest` with recording fake client factories for every SDK. Cover pagination, repeated-page rejection, total item cap, exact Region/product allowlists, timeout conversion, safe Request ID only, and the exact read methods listed in Step 1. Reflection/API-surface assertions must prove the gateway exposes no generic Action/Endpoint method and no create/update/delete/restart/scale/send operation.

- [ ] **Step 3: Write failing console-link tests**

```java
@Test
void builderUsesOnlyRegisteredHttpsHostsAndEncodedSegments() {
    URI link = builder.build(resource("KAFKA", "TOPIC", "topic/with space"), "TOPIC");
    assertEquals("https", link.getScheme());
    assertTrue(builder.allowedHosts().contains(link.getHost()));
    assertFalse(link.toString().contains("spm="));
    assertFalse(link.toString().contains("AccessKey"));
}

@Test
void builderRejectsUnknownProductPageAndUntrustedRegion() {
    assertThrows(BizException.class, () -> builder.build(resource("UNKNOWN", "INSTANCE", "x"), "INSTANCE"));
    assertThrows(BizException.class, () -> builder.build(resourceWithRegion("https://evil.test"), "INSTANCE"));
}
```

Add page/resource compatibility and injection cases: reject Topic page for an Instance row, `..`, raw or encoded slash, double encoding, `?`, `#`, CRLF, userinfo, host-suffix tricks, unregistered Region, and request-supplied instance IDs. The builder resolves all coordinates from the stored catalog row.

Add a table-driven test enumerating every registered `(productType, pageType, resourceType)` combination below and asserting its exact immutable host, path-template identifier, and approved query-key set. A second table-driven test enumerates all non-listed combinations and asserts `CONSOLE_LINK_UNAVAILABLE`. No test permits a configuration override of host, path, query key, or path template.

- [ ] **Step 4: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=DefaultAliyunCloudInventoryGatewayTest,AliyunCloudInventoryProviderTest,AliyunConsoleLinkBuilderTest' test
```

- [ ] **Step 5: Implement gateway and provider**

Mirror `AliyunMseNacosGateway`:

- standard Alibaba credential provider chain
- client cache per product and Region
- connect/read timeouts from `InfrastructureProperties`
- safe Request ID extraction
- no raw response logging
- no generic action-name dispatcher

The gateway interface exposes typed read methods rather than SDK clients:

```java
List<CloudInfrastructureInstance> listInstances(
        String regionId, InfrastructureProductType productType);
Optional<CloudInfrastructureInstance> findInstance(
        String regionId, InfrastructureProductType productType, String instanceId);
List<CloudNamedResource> listKafkaTopics(String regionId, String instanceId);
List<CloudNamedResource> listKafkaConsumerGroups(String regionId, String instanceId);
Optional<CloudNamedResource> findKafkaTopic(
        String regionId, String instanceId, String topicName);
Optional<CloudNamedResource> findKafkaConsumerGroup(
        String regionId, String instanceId, String groupName);
List<CloudNamedResource> listRocketMqTopics(String regionId, String instanceId);
List<CloudNamedResource> listRocketMqConsumerGroups(String regionId, String instanceId);
Optional<CloudNamedResource> findRocketMqTopic(
        String regionId, String instanceId, String topicName);
Optional<CloudNamedResource> findRocketMqConsumerGroup(
        String regionId, String instanceId, String groupName);
```

The `find*` methods build typed vendor requests with the exact validated instance/resource identity filter and a one-result bound where supported; they do not call the gateway's `list*` methods or paginate a complete inventory. Recording-client tests assert the exact filter is present and every list method remains untouched. If a vendor API cannot perform an exact filtered lookup, the method returns `SOURCE_DISABLED` rather than downloading the complete list for verification.

`AliyunCloudInventoryProvider.discoverSources` iterates only trusted `aliyunSources` entries selected by the scope's required canonical environment. It filters SDK results to each registration's exact Region/product/instance-ID allowlist, sets `registrationAlias` from the server map key, and returns `InfrastructureSourceDiscovery.success(sources, attemptedAt)`, `partial(safeSources, SOURCE_PARTIAL, attemptedAt)`, or `failed(SOURCE_DISCOVERY_FAILED, attemptedAt)` with no raw SDK model or exception. Production registrations are ignored until `productionEnabled` and the production product allowlist both permit them.

- [ ] **Step 6: Implement fixed console templates**

`AliyunConsoleTemplateRegistry` is an immutable complete allowlist. It owns all host, path, placeholder, and query decisions; neither application configuration nor a request can add/override an entry. Values are literal templates with encoded substitutions only:

| Product | Page | Resource | Host | Path template | Allowed query |
|---|---|---|---|---|---|
| `KAFKA` | `INSTANCE` | `INSTANCE` | `kafka.console.aliyun.com` | `/region/{region}/instances` | none |
| `KAFKA` | `TOPIC` | `TOPIC` | `kafkanext.console.aliyun.com` | `/{region}/instances/{instanceId}/topics` | none |
| `KAFKA` | `CONSUMER_GROUP` | `CONSUMER_GROUP` | `kafkanext.console.aliyun.com` | `/{region}/instances/{instanceId}/groups` | none |
| `ROCKETMQ` | `INSTANCE` | `INSTANCE` | `ons.console.aliyun.com` | `/region/{region}/instances` | `resourceGroupId` only, fixed empty value |
| `ROCKETMQ` | `TOPIC` | `TOPIC` | `ons.console.aliyun.com` | `/region/{region}/instance/{instanceId}/topics` | none |
| `ROCKETMQ` | `CONSUMER_GROUP` | `CONSUMER_GROUP` | `ons.console.aliyun.com` | `/region/{region}/instance/{instanceId}/groups` | none |
| `ELASTICSEARCH` | `INSTANCE` | `INSTANCE` | `elasticsearch.console.aliyun.com` | `/{region}/instances/{instanceId}/base` | none |
| `REDIS` | `INSTANCE` | `INSTANCE` | `kvstore.console.aliyun.com` | `/Redis/instance/{region}` | none |
| `POLARDB` | `INSTANCE` | `INSTANCE` | `yaochi.console.aliyun.com` | `/overview` | `selectMenuProducts` only, fixed `polardb` value |

Every other `(product, page, resource)` tuple, including all RDS tuples and Elasticsearch Index/Alias/Data Stream tuples, returns `CONSOLE_LINK_UNAVAILABLE`; do not guess a console route. The builder accepts `resourceKey`-resolved metadata, not caller-provided coordinates. It re-parses the generated URI and requires exact `https`, empty userinfo, no fragment, only the table's query keys/values, and exact host membership. Task 18 revalidates this table against the live official console; drift disables the link rather than widening the template.

- [ ] **Step 7: Run tests, compile, and commit**

```powershell
mvn -q '-Dtest=DefaultAliyunCloudInventoryGatewayTest,AliyunCloudInventoryProviderTest,AliyunConsoleLinkBuilderTest' test
mvn -q -DskipTests compile
git add backend/pom.xml `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/provider `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/link `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/DefaultAliyunCloudInventoryGatewayTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryProviderTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/link/AliyunConsoleLinkBuilderTest.java
git commit -m "feat: add readonly aliyun infrastructure inventory"
```

---

### Task 11: Add the server-only self-hosted RocketMQ read gateway

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/DefaultSelfHostedRocketMqGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqProvider.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/link/SelfHostedConsoleLinkBuilder.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/DefaultSelfHostedRocketMqGatewayTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqProviderTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/link/SelfHostedConsoleLinkBuilderTest.java`

- [ ] **Step 1: Write failing HTTP contract tests**

Use `MockRestServiceServer` with synthetic URLs and Basic Auth. Assert exact GET-only endpoints:

```text
/topic/list.query
/consumer/group.query
```

Synthetic response bodies use only:

```json
{"data":{"topicList":["order-events"]}}
{"data":{"groupList":["order-consumer"]}}
```

Assert no password appears in URI, exception, gateway result, or `toString()`.

Add configuration-validation cases: base URI must be exact `https`, have no userinfo/query/fragment, use an explicitly configured host/port and a normalized fixed base path, and reject redirects. The currently supplied plain-HTTP dashboards remain query/link disabled until an HTTPS endpoint or approved reverse proxy exists; do not silently send Basic Auth over HTTP.

Add `SelfHostedRocketMqProviderTest`: a registered alias must have an explicit canonical `dev`/`qa`/`uat`/`prod` environment, Region, instance ID, enabled flag, and HTTPS base URI. `discoverSources(InfrastructureScanScope)` is pure offline registration discovery: the provider has no gateway/HTTP-client dependency and never calls `listTopics`, `listConsumerGroups`, or any remote operation. It returns safe `InfrastructureSource` values containing only stable alias/display identity, source key, canonical environment, Region, and instance ID, never a base URI or credentials. Unknown/disabled aliases, empty environment, inferred environment, and duplicate stable source keys are rejected without remote interaction. One invalid registration plus one valid registration yields `PARTIAL/SOURCE_PARTIAL` while preserving the valid source; all invalid registrations yield a fixed failure.

Add a provider table over `dev`, `qa`, `uat`, and `prod`: after the global credential guard passes, an exact enabled HTTPS registration can produce a safe offline source in every environment. Changing permissions, endpoint action, `productionEnabled`, `productionProducts`, or `productionDeepScanProducts` never changes provider discovery because those fields are absent from `InfrastructureScanScope`; user authorization belongs to `allowedCatalogScope`, and system deep-scan authorization belongs to `requireScheduledScan`. Invalid global switch/credentials or an invalid registration produce no source and zero gateway interactions.

Add a gateway table over the same four environments. Each Task 6 invalid switch/username/password case fails before `MockRestServiceServer` receives a request; a valid credential pair reaches exactly the requested GET endpoint. Capture response, exception, logs, provider output, URI, and `toString()` values and assert synthetic credentials never appear. Production additionally requires the scanner/system gate before the gateway is invoked; the gateway itself still repeats global credential and exact HTTPS-registration validation.

Add a key-stability test that rebuilds the same stable cluster alias after changing environment, Region, product metadata, display name, and instance ID and asserts the source key is unchanged. A different alias must produce a different key. Each changed field is still revalidated against the current registration before visibility, discovery, scan, verify, or link work; key stability never authorizes stale metadata.

- [ ] **Step 2: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=DefaultSelfHostedRocketMqGatewayTest,SelfHostedRocketMqProviderTest,SelfHostedConsoleLinkBuilderTest' test
```

- [ ] **Step 3: Implement a fixed read-only gateway**

```java
public interface SelfHostedRocketMqGateway {
    List<String> listTopics(String clusterAlias);
    List<String> listConsumerGroups(String clusterAlias);
}
```

`SelfHostedRocketMqProvider.discoverSources` calls the value-free global credential guard, then iterates only enabled structured cluster registrations whose canonical environment, provider/product, and alias match the requested scan scope. It performs no user authorization, production action decision, scanner call, or gateway health check. It returns `SUCCESS` for valid offline sources, `PARTIAL/SOURCE_PARTIAL` only when valid sources coexist with invalid registrations, and a fixed discovery failure when none can be trusted. Its source-key input is exactly `InfrastructureProviderType.SELF_HOSTED` plus the normalized stable cluster alias; environment, Region, product, display name, and instance ID never enter that hash. Those mutable fields must still exactly match the current registration whenever the row is used. The provider never returns a raw gateway result, base URI, credential, or exception.

`DefaultSelfHostedRocketMqGateway` resolves `clusterAlias` from the server-side map, calls `SelfHostedRocketMqCredentialGuard.requireAvailable()`, revalidates the exact HTTPS registration, and only then enters the guard's package-private credential callback to apply Basic Auth. It uses GET only, disables automatic redirects, applies response-size limits, and converts all errors to the fixed safe catalog error enum. It never returns the configured base URI or either credential. No other class calls the credential callback.

- [ ] **Step 4: Implement safe self-hosted links**

The Link Builder selects a configured cluster alias and appends only the fixed resource page path. It must never add username/password or accept a full URL from the request. Reject page/resource mismatches, traversal, encoded separators, double encoding, query/fragment/CRLF/userinfo, and host-suffix tricks. Re-parse the result and require exact HTTPS plus the configured host/port.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=DefaultSelfHostedRocketMqGatewayTest,SelfHostedRocketMqProviderTest,SelfHostedConsoleLinkBuilderTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqGateway.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/DefaultSelfHostedRocketMqGateway.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqProvider.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/link/SelfHostedConsoleLinkBuilder.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/DefaultSelfHostedRocketMqGatewayTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/provider/SelfHostedRocketMqProviderTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/link/SelfHostedConsoleLinkBuilderTest.java
git commit -m "feat: add self hosted rocketmq readonly inventory"
```

---

### Task 12: Verify database grants and scan fixed metadata only

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/ReadOnlyCredentialVerifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/MySqlReadOnlyCredentialVerifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/PostgreSqlReadOnlyCredentialVerifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/InfrastructureResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/security/ReadOnlyCredentialVerifierTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScannerTest.java`

- [ ] **Step 1: Write failing grant-verifier tests**

MySQL allows only `USAGE`, `SELECT`, and `SHOW VIEW`; reject all unknown or write grants:

```java
assertDoesNotThrow(() -> mysql.verify(connectionReturning(
        "GRANT SELECT, SHOW VIEW ON `demo`.* TO `reader`@`%`")));
assertThrows(BizException.class, () -> mysql.verify(connectionReturning(
        "GRANT SELECT, UPDATE ON `demo`.* TO `reader`@`%`")));
assertThrows(BizException.class, () -> mysql.verify(connectionReturning(
        "GRANT ALL PRIVILEGES ON *.* TO `admin`@`%` WITH GRANT OPTION")));
```

PostgreSQL tests reject superuser/createdb/createrole/replication/bypassrls, non-SELECT table grants, database CREATE/TEMP, and schema CREATE.

Before writing scanner tests, lock the source/product routing matrix used by Tasks 12-14:

| Product scanner | `ALIYUN` source | `NACOS` source | `SELF_HOSTED` source |
|---|---|---|---|
| Database | Always emit safe `INSTANCE`; deep Database/Schema/Table only when a server-side secret-free locator is registered and the credential verifier passes | For an allowed registered source, emit safe `INSTANCE` first; resolve only inside the existing callback, verify grants, then optionally add Database/Schema/Table | Unsupported |
| Kafka | Emit `INSTANCE`; Topic/Group uses typed Alibaba Cloud read gateway only when deep scanning is enabled | Emit `INSTANCE`; Topic/Group exact scan/verify is `SOURCE_DISABLED` in phase one | Unsupported |
| RocketMQ | Emit `INSTANCE`; Topic/Group uses typed Alibaba Cloud read gateway only when enabled | Emit `INSTANCE` only and return `SOURCE_DISABLED` for deep scan until a dedicated fixed read gateway exists | Emit `INSTANCE`; Topic/Group uses the registered server-only read gateway |
| Elasticsearch | Emit `INSTANCE`; deep scan returns `SOURCE_DISABLED` until a dedicated read-only cluster endpoint is registered | Emit `INSTANCE`; Index/Alias/Data Stream exact scan/verify is `SOURCE_DISABLED` in phase one | Unsupported |
| Redis | Emit safe `INSTANCE` metadata only | Emit a safe connection-display `INSTANCE` only, without a Redis command or endpoint in output | Unsupported |

Unknown provider/product pairs fail with `SOURCE_DISABLED`; they never fall back to a generic HTTP, SDK, SQL, or command path.

The exact `INSTANCE` verification table is complete and closed:

| Provider | Product | Resource type | Exact operation | Otherwise |
|---|---|---|---|---|
| `ALIYUN` | `RDS`, `POLARDB`, `KAFKA`, `ROCKETMQ`, `ELASTICSEARCH`, `REDIS` | `INSTANCE` | `AliyunCloudInventoryGateway.findInstance(region, product, instanceId)` after current registration policy | No `listInstances`, scanner `scan`, or provider discovery |
| `ALIYUN` | `MYSQL`, `POSTGRESQL`, `POLARDB_MYSQL`, `POLARDB_POSTGRESQL` | `INSTANCE` | none | `SOURCE_DISABLED` |
| `NACOS` | `MYSQL`, `POSTGRESQL`, `POLARDB_MYSQL`, `POLARDB_POSTGRESQL` | `INSTANCE` | `DatabaseResourceScanner.verify` uses the exact registered locator in `withResolvedConnection`, verifies grants, and returns one target result | No metadata list query, scanner `scan`, or resolver discovery |
| `NACOS` | `KAFKA`, `ROCKETMQ`, `ELASTICSEARCH`, `REDIS`, `RDS`, `POLARDB` | `INSTANCE` | none | `SOURCE_DISABLED` with zero resolver/gateway calls |
| `SELF_HOSTED` | `ROCKETMQ` | `INSTANCE` | none in phase one because no reviewed exact cluster endpoint exists | `SOURCE_DISABLED` with zero list/gateway calls |
| `SELF_HOSTED` | every non-RocketMQ product | `INSTANCE` | none | `SOURCE_DISABLED` |

Table-driven RED coverage is distributed without forward dependencies: Task 12 covers every Database row, Task 13 covers Kafka, Task 14 covers RocketMQ/Elasticsearch/Redis, and Task 15 adds one consolidated registry/coordinator routing test over the complete table. For every `INSTANCE` that the catalog can display, verification either calls only the listed exact method for that target or returns the fixed error. All cases assert scanner `scan`, every list method, provider discovery, and unrelated source registries are untouched. Aliyun tests capture the exact case-preserved instance ID; disabled Nacos/self-hosted tests assert resolver and gateway zero interactions.

Kafka and Elasticsearch Nacos deep scanning are deliberately absent from the first phase. An ordinary, unknown, or merely callback-resolved Nacos credential produces `SOURCE_DISABLED` with zero typed Kafka inventory-gateway or Elasticsearch REST-gateway interactions. Enabling it later requires a separate approved design for a server-side read-only source registration; it is not controlled by a feature flag in this plan.

Phase one does not add a production database-secret registry. Therefore production RDS/PolarDB are instance-directory only even if an operator mistakenly adds them to `productionDeepScanProducts`: without an independently registered server-side read-only locator, the scanner returns `READONLY_CREDENTIAL_REQUIRED` and performs no JDBC connection. The deep-scan acceptance in Task 18 uses an exact `ro_*` test-environment source. A future production registry requires a separate approved design.

- [ ] **Step 2: Write failing scanner tests**

Use a fake resolver callback and mocked JDBC objects. Assert dialect-specific exact query constants only:

```sql
-- MySQL / PolarDB MySQL
SELECT schema_name FROM information_schema.schemata
WHERE schema_name NOT IN ('information_schema','mysql','performance_schema','sys')
SELECT table_schema, table_name FROM information_schema.tables
WHERE table_type = 'BASE TABLE'
  AND table_schema NOT IN ('information_schema','mysql','performance_schema','sys')

-- PostgreSQL / PolarDB PostgreSQL
SELECT current_database()
SELECT schema_name FROM information_schema.schemata
WHERE schema_name NOT IN ('information_schema','pg_catalog')
  AND schema_name NOT LIKE 'pg_toast%'
SELECT table_schema, table_name FROM information_schema.tables
WHERE table_type = 'BASE TABLE'
  AND table_schema NOT IN ('information_schema','pg_catalog')
  AND table_schema NOT LIKE 'pg_toast%'
```

Verify the scanner never executes request-supplied SQL and never returns row data. MySQL emits `DATABASE` and `TABLE`; PostgreSQL emits `DATABASE`, `SCHEMA`, and `TABLE`. Add rows for every system schema and prove none enters the catalog.

Add instance-first cases: an `ALIYUN/RDS` or `ALIYUN/POLARDB` source emits one `INSTANCE` from prevalidated source attributes without opening JDBC. Every allowed Nacos `MYSQL`, `POSTGRESQL`, `POLARDB_MYSQL`, or `POLARDB_POSTGRESQL` source also emits one safe, attribute-registry-valid `INSTANCE` before opening the callback connection. If the read-only credential is absent/unverifiable, preserve that instance and return `PARTIAL/READONLY_CREDENTIAL_REQUIRED` or `PARTIAL/READONLY_VERIFICATION_FAILED`; only verified grants allow Database/Schema/Table additions. Tests assert the four new `(database product, INSTANCE)` registry tuples accept the empty safe map and reject unknown fields.

Add exact-verification RED cases for Database, Schema, and Table targets. Each calls `scanner.verify(source, target, RESOURCE_ONLY)` and proves: one parameterized identity query is issued for the requested target only; no `scanner.scan(source, requestedResourceTypes)` overload is invoked; no unrequested Database/Schema/Table is emitted; no provider discovery or second source is touched; and a missing target produces only `NOT_FOUND`/`RESOURCE_NOT_FOUND`. A `TABLE` target must use the same fixed dialect query family with bound equality predicates, never a wildcard/list-all query.

Add all Database rows from the exact `INSTANCE` table: an allowed Aliyun RDS/PolarDB target calls only `findInstance`; a registered Nacos MySQL/PostgreSQL-family target calls only `withResolvedConnection` plus grant verification without metadata list SQL; unsupported Aliyun/Nacos/self-hosted combinations return `SOURCE_DISABLED`. Every case asserts `scan`, `listInstances`, resolver discovery, and unrelated sources are untouched.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=ReadOnlyCredentialVerifierTest,DatabaseResourceScannerTest' test
```

- [ ] **Step 4: Implement verifiers**

```java
public interface ReadOnlyCredentialVerifier {
    boolean supports(InfrastructureProductType productType);
    void verify(Connection connection) throws SQLException;
}
```

Fail closed on missing rows, unreadable grants, malformed grant strings, unknown privileges, or SQL errors. `connection.setReadOnly(true)` is required but is not treated as proof of authorization.

- [ ] **Step 5: Implement the database scanner inside the resolver callback**

The scanner reconstructs a safe `SourceLocator`, calls `withResolvedConnection`, opens JDBC only inside the callback, verifies grants before catalog queries, and closes JDBC before the callback returns. It supports:

- standard test connection fields after runtime grant verification
- exact `READ_ONLY_PREFIX` fields using `roHost`, `roUser`, and `ro_passwd`

Define the scanner contract here so later registries compile against it:

```java
public interface InfrastructureResourceScanner {
    Set<InfrastructureProductType> productTypes();
    InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes);
    InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope);
}
```

`scan` rejects null/empty/unknown requested-resource sets and emits only the closed types supported by that product, with `INSTANCE` included as the stable parent whenever any deeper type is requested. `verify` must validate that `target.productType` is in `productTypes()`, that source and target product types match, and that `scope` is a defined enum. It verifies only one source/target identity and returns a single-result terminal status; it does not call `scan`, provider discovery, or a registry. The database scanner supports `MYSQL`, `POLARDB_MYSQL`, `POSTGRESQL`, `POLARDB_POSTGRESQL`, `RDS`, and `POLARDB`. It always emits a safe `INSTANCE` resource for allowed cloud and Nacos sources before any deep-scan authorization decision. Callback-scoped connections add `DATABASE`, `SCHEMA`, and `TABLE` only after grant verification; failure preserves the safe instance in a PARTIAL batch. Exact Nacos DB `INSTANCE` verification enters only the exact registered callback, validates grants/target, and executes no full metadata list SQL, scanner `scan`, or resolver discovery. It does not emit columns, row counts, view definitions, procedures, sample data, endpoints, or principals.

- [ ] **Step 6: Run tests and commit**

```powershell
mvn -q '-Dtest=ReadOnlyCredentialVerifierTest,DatabaseResourceScannerTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/security `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/InfrastructureResourceScanner.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/security `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScannerTest.java
git commit -m "feat: scan database metadata with readonly verification"
```

---

### Task 13: Add Kafka Topic and Consumer Group scanning

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/KafkaResourceScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/KafkaResourceScannerTest.java`

- [ ] **Step 1: Keep the first-phase surface on the typed cloud gateway**

Do not add a Kafka client or a Nacos AdminClient gateway in this phase. Aliyun inventory uses only `AliyunCloudInventoryGateway`; a Nacos Kafka source emits safe `INSTANCE` display metadata and returns `SOURCE_DISABLED` for Topic/Consumer Group scan or verify with zero resolver/gateway interactions. A future Nacos Kafka read-only source requires a separately approved registration design.

- [ ] **Step 2: Write failing scanner tests against a fake gateway**

Assert Topic fields `partitionCount`/`replicaCount` and Consumer Group fields `state`/`memberCount`/`subscriptionCount`. Add separate cases for:

- Group exists with zero members
- Group does not exist
- one typed cloud-gateway call times out
- an `ALIYUN` source uses only `AliyunCloudInventoryGateway`
- a `NACOS` source returns `SOURCE_DISABLED` without calling `InfrastructureConnectionResolver.withResolvedConnection`
- an unknown provider returns `SOURCE_DISABLED`
- production without Kafka in both the instance and deep-scan allowlists performs no Topic/Group call

Add exact-verification cases for one Topic and one Consumer Group. `verify(source, target, RESOURCE_ONLY)` must call only `findKafkaTopic` or `findKafkaConsumerGroup` with the exact case-preserved target; it must never call `scan`, `listKafkaTopics`, `listKafkaConsumerGroups`, provider discovery, or another source. A missing exact target returns `NOT_FOUND/RESOURCE_NOT_FOUND`, including a Group with no members only when the Group itself is absent.

Add Kafka `INSTANCE` rows from the closed table: Aliyun calls only `findInstance(region, KAFKA, instanceId)`; Nacos and unsupported providers return `SOURCE_DISABLED`. Assert zero `scan`, list, resolver discovery, and unrelated-source interactions in both paths.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=KafkaResourceScannerTest' test
```

- [ ] **Step 4: Implement closed provider routing and exact verification**

`KafkaResourceScanner` always emits the source `INSTANCE`. For `ALIYUN`, full scheduled scanning calls only the typed list methods from Task 10, while exact verification calls only the matching typed `find*` method. For `NACOS`, Topic/Consumer Group work fails closed without connection resolution. It never accepts or returns `ResolvedInfrastructureConnection`, and its public API has no create, alter, delete, producer, consumer, or generic action method.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=KafkaResourceScannerTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/KafkaResourceScanner.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/KafkaResourceScannerTest.java
git commit -m "feat: scan kafka topics and consumer groups"
```

---

### Task 14: Add RocketMQ, Elasticsearch, and Redis metadata scanners

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/RocketMqResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/ElasticsearchResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/RedisMetadataScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/RocketMqResourceScannerTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/ElasticsearchResourceScannerTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/RedisMetadataScannerTest.java`

- [ ] **Step 1: Write failing RocketMQ tests**

Cover Aliyun, self-hosted, and Nacos sources. `scan(source, requestedResourceTypes)` rejects an empty set and always includes a stable safe `INSTANCE` when deeper types are requested. Aliyun/self-hosted scheduled scans add only the explicitly requested Topic and/or Consumer Group types plus safe state/subscription counts; Nacos deep scan fails closed with `SOURCE_DISABLED` and performs no gateway call. Exact Aliyun verification calls only `findRocketMqTopic` or `findRocketMqConsumerGroup` for the case-preserved target and never calls `scan`, either `list*` method, provider discovery, or a second source. Until the fixed self-hosted management API has a reviewed exact-filter endpoint, self-hosted exact Topic/Group verification returns `SOURCE_DISABLED` instead of calling its list endpoint. Verify no message fetch, send, create, update, or delete gateway method exists.

For the self-hosted branch, inject `InfrastructureResourcePolicy` and assert `requireScheduledScan(source, requestedResourceTypes)` runs before either gateway list method. A table over `dev`, `qa`, `uat`, and `prod` removes one global switch/credential/registration/HTTPS prerequisite at a time and proves both list methods have zero interactions. Production Topic and Consumer Group rows additionally remove `productionEnabled`, `ROCKETMQ` from `productionProducts`, and `ROCKETMQ` from `productionDeepScanProducts` one at a time; each fails before the gateway. A valid `INSTANCE`-only request performs no list call. A valid Topic-only request calls only `listTopics`; a valid Consumer-Group-only request calls only `listConsumerGroups`; requesting both calls each once.

For `INSTANCE`, Aliyun calls only `findInstance(region, ROCKETMQ, instanceId)`; Nacos and self-hosted return `SOURCE_DISABLED` because neither has a reviewed exact cluster endpoint. Assert zero `scan`, list, resolver discovery, and unrelated-source interactions.

- [ ] **Step 2: Write failing Elasticsearch zero-REST-surface tests**

Phase one has no Elasticsearch cluster REST gateway. Reflection/dependency-surface tests assert the scanner has no `RestTemplate`, `RestClient`, HTTP client, authorization-header factory, endpoint string, or Elasticsearch client dependency, and no request path/API contains `/_cat`, `/_alias`, `/_data_stream`, `/_search`, `/_doc`, or `_source`. Both Aliyun and Nacos emit a safe `INSTANCE`; Index/Alias/Data Stream scan and verify return `SOURCE_DISABLED` with zero HTTP/resolver interactions until a separately approved server-side read-only cluster registration exists. Exact `INSTANCE` verification for Aliyun calls only `findInstance(region, ELASTICSEARCH, instanceId)` and never `scan`, `listInstances`, provider discovery, or another source.

- [ ] **Step 3: Write failing Redis tests**

The Redis scanner accepts only source metadata. An Aliyun source emits version/specification/capacity/security state; a Nacos source emits a display-only `INSTANCE` with no endpoint or credentials. Exact Aliyun `INSTANCE` verification calls only `findInstance(region, REDIS, instanceId)` and never `scan`, `listInstances`, provider discovery, or another source. Its public API has no Redis connection or command parameter. Assert no Redis client dependency or `KEYS`, `SCAN`, `GET`, or `CONFIG` command constant exists in production scanner source after implementation.

- [ ] **Step 4: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=RocketMqResourceScannerTest,ElasticsearchResourceScannerTest,RedisMetadataScannerTest' test
```

- [ ] **Step 5: Implement scanners and fixed gateways**

- RocketMQ chooses cloud or self-hosted gateway by exact `providerType`; `NACOS` deep scan returns `SOURCE_DISABLED`; exact operations use only reviewed exact gateway methods. The self-hosted branch invokes `requireScheduledScan` before selecting either list operation, including when reached by manual refresh.
- Elasticsearch emits validated `INSTANCE` metadata only. No cluster HTTP client, authorization header, or Nacos connection callback is implemented in phase one.
- Redis maps only `version`, `specification`, `capacity`, and `securityState` from validated cloud attributes.

- [ ] **Step 6: Run tests, security grep, and commit**

```powershell
mvn -q '-Dtest=RocketMqResourceScannerTest,ElasticsearchResourceScannerTest,RedisMetadataScannerTest' test
rg -n 'KEYS|SCAN|/_search|/_doc|_source|sendMessage|createTopic|deleteTopic' `
  backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner
git commit -m "feat: scan rocketmq elasticsearch and redis metadata"
```

Expected: zero matches in production scanner source. If any match appears, review it individually and, before committing, either remove it or prove it is a safe rejection constant/comment; this command does not scan tests.

---

### Task 15: Coordinate scheduled scans, search, exact verification, and refresh

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanCoordinator.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanScheduler.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScannerRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceLocatorService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceQuery.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/StrictInfrastructureRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceVerifyRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceLiveSearchRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceRefreshRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConsoleLinkRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceOptionsVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceDetailVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceLocationVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceScanStateVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceVerifyVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceLiveSearchVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceRefreshVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConsoleLinkVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanCoordinatorTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImplTest.java`

- [ ] **Step 1: Write failing coordinator tests**

Assert:

- one `sourceKey` cannot scan concurrently
- a three-thread interleaving cannot create two in-flight tokens for one `sourceKey`
- source timeout becomes `FAILED/SOURCE_TIMEOUT`
- one source failure does not stop the next source
- scheduler skips when catalog feature is disabled
- production Nacos is rejected before scanner selection
- scheduler creates one scope for each canonical configured environment; production is absent unless `productionEnabled` is true
- provider discovery rejects an empty/unknown environment and never infers one
- self-hosted provider discovery remains offline and user-agnostic: scheduler scopes carry no access/action, provider construction has no gateway dependency, and Topic/Group gateway health cannot change discovered safe sources
- scheduler passes a non-empty closed requested-resource set through scope, coordinator, and scanner; the self-hosted scanner applies `requireScheduledScan` before list calls
- exact coordinator verification forwards the same source/target/scope to `scanner.verify` and never calls `scanner.scan` or provider discovery

- [ ] **Step 2: Write failing locator-service tests**

Cover:

- local catalog search first
- `options(access)` omits production unless both `view` and `config` are present
- production search requires `view` and `config`
- action methods require both `view` and `config`; `config` alone never substitutes for `view`
- test live search has candidate limit 20, concurrency 4, per-source timeout 5s, total timeout 30s
- production live-search fan-out is rejected
- exact `NOT_FOUND` calls immediate invalidation
- console-link generation resolves a stored row and ignores request-supplied URL-like text
- keyword length, filter-list counts, page bounds, and aggregate hard caps fail before mapper access
- `%`, `_`, and `\\` are escaped into a persistence-only LIKE value and never act as caller-supplied wildcards
- search/options call `allowedCatalogScope` with the actual `SEARCH`/`OPTIONS` action and a non-empty normalized requested-resource set; a revoked registration makes an old active row invisible
- detail/verify/console-link repeat `requireProductionLocation` immediately before external work; refresh uses `requireRefreshScope` and never resolves a unique catalog row
- after registration revocation, detail/verify/link fail with zero scanner/gateway/link calls, and refresh fails with zero provider-discovery calls
- the Task 9 Nacos field-revocation cases (enabled, alias, environment, Region, MSE instance ID, Namespace ID, Namespace display name, Group, Data ID, product) each hide search results and reject detail/verify with resolver/scanner zero interactions
- each invalid global switch/username/password case from Task 6 hides self-hosted rows in `dev`, `qa`, `uat`, and `prod`; search/options/detail/verify/refresh all stop before provider/scanner/gateway calls and no credential appears in result, exception, logs, audit, or object strings
- prod self-hosted RocketMQ is absent by default; each missing production flag/product/registration/HTTPS/permission/action/requested-resource/deep-scan condition independently keeps search empty and makes refresh/verify stop before provider/gateway calls
- with every production prerequisite enabled, `INSTANCE` search/refresh may reach the registered provider without a list call; Topic/Consumer Group refresh reaches the registered provider only after user policy passes, then the scanner independently repeats the system gate before the matching list call; exact verify still returns `SOURCE_DISABLED` without a gateway call when the requested resource has no reviewed exact endpoint
- exact `RESOURCE_ONLY` verification touches one persisted source only; `ALL_LOCATIONS` loads only the same canonical product/resource/name/parent group and invokes exact verification once per still-authorized persisted location, never arbitrary source discovery

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceScanCoordinatorTest,InfrastructureResourceLocatorServiceImplTest' test
```

- [ ] **Step 4: Implement scanner registry and coordinator**

Select scanners by exact `InfrastructureProductType`. Duplicate registrations fail application startup. Use a bounded `ThreadPoolExecutor`; do not use the common ForkJoin pool. Use an in-flight token rather than an unlock/remove sequence so a third thread cannot create a second lock while another scan still owns the first lock.

```java
public InfrastructureScanBatch scan(
        InfrastructureSource source,
        Set<InfrastructureResourceType> requestedResourceTypes) {
    Object token = new Object();
    if (inFlight.putIfAbsent(source.getSourceKey(), token) != null) {
        return InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_BUSY, clock.instant());
    }
    try {
        return scannerRegistry.require(source.getProductType())
                .scan(source, requestedResourceTypes);
    } finally {
        inFlight.remove(source.getSourceKey(), token);
    }
}

public InfrastructureVerificationResult verify(
        InfrastructureSource source,
        InfrastructureVerificationTarget target,
        InfrastructureVerifyScope scope) {
    Object token = new Object();
    if (inFlight.putIfAbsent(source.getSourceKey(), token) != null) {
        return InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FAILED)
                .sourceKey(source.getSourceKey())
                .resourceKey(target.getResourceKey())
                .errorCode(InfrastructureCatalogErrorCode.SOURCE_BUSY)
                .attemptedAt(clock.instant())
                .build();
    }
    try {
        return scannerRegistry.require(source.getProductType())
                .verify(source, target, scope);
    } finally {
        inFlight.remove(source.getSourceKey(), token);
    }
}
```

The registry exposes `require(InfrastructureProductType productType)` only. A consolidated table-driven coordinator test enumerates every row of the Task 12 `(provider, product, INSTANCE)` exact-routing table with recording Database, Kafka, RocketMQ, Elasticsearch, and Redis scanners. It asserts exact verification preserves the source and target, invokes only the registered scanner's `verify`, never invokes any full `scan`/list/discovery method, and cannot dispatch to a different product/source registration; fixed-error rows invoke no scanner.

- [ ] **Step 5: Implement scheduler and service**

Create the DTOs before compiling the service. Query fields are bounded in service validation; action bodies reject unknown JSON fields:

```java
@Data
public class InfrastructureResourceQuery extends PageQuery {
    @Size(max = 128)
    private String keyword;
    @Size(max = 10)
    private List<String> environments = new ArrayList<>();
    @Size(max = 10)
    private List<InfrastructureProductType> productTypes = new ArrayList<>();
    @Size(max = 10)
    private List<InfrastructureResourceType> resourceTypes = new ArrayList<>();
}

public abstract class StrictInfrastructureRequest {
    @JsonAnySetter
    public final void rejectUnknown(String name, Object value) {
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }
}

@Data
public class InfrastructureResourceVerifyRequest extends StrictInfrastructureRequest {
    @NotBlank @Size(max = 64)
    private String resourceKey;
    @NotNull
    private InfrastructureVerifyScope scope;
}

@Data
public class InfrastructureResourceLiveSearchRequest extends StrictInfrastructureRequest {
    @NotBlank @Size(max = 128)
    private String keyword;
    @NotBlank @Pattern(regexp = "dev|qa|uat")
    private String environment;
    @NotNull
    private InfrastructureProductType productType;
    @NotNull
    private InfrastructureResourceType resourceType;
}

@Data
public class InfrastructureResourceRefreshRequest extends StrictInfrastructureRequest {
    @NotBlank @Pattern(regexp = "dev|qa|uat|prod")
    private String environment;
    @NotNull
    private InfrastructureProviderType providerType;
    @NotNull
    private InfrastructureProductType productType;
    @NotBlank @Size(max = 128)
    private String registrationAlias;
    @NotEmpty @Size(max = 10)
    private Set<InfrastructureResourceType> requestedResourceTypes;
}

@Data
public class InfrastructureConsoleLinkRequest extends StrictInfrastructureRequest {
    @NotBlank @Size(max = 64)
    private String resourceKey;
    @NotNull
    private InfrastructureConsolePageType pageType;
}
```

VOs are immutable and contain only these safe fields:

```java
InfrastructureResourceOptionsVO(
        List<String> environments,
        List<InfrastructureProductType> productTypes,
        List<InfrastructureResourceType> resourceTypes,
        boolean productionAvailable,
        Instant catalogUpdatedAt);
InfrastructureResourceGroupVO(
        String resourceKey, String resourceName,
        InfrastructureProductType productType, InfrastructureResourceType resourceType,
        List<String> environments, int instanceCount,
        String catalogStatus, Instant lastSeenAt);
InfrastructureResourceLocationVO(
        String resourceKey, String environment, InfrastructureProviderType providerType,
        InfrastructureProductType productType, String regionId,
        String instanceId, String instanceName, String parentPath,
        String namespaceId, String namespace, String group, String dataId,
        Map<String, String> safeAttributes, Instant lastVerifiedAt);
InfrastructureResourceScanStateVO(
        String sourceKey, InfrastructureScanStatus status,
        Instant lastAttemptAt, Instant lastSuccessAt,
        long durationMillis, int resourceCount,
        InfrastructureCatalogErrorCode errorCode);
InfrastructureResourceDetailVO(
        InfrastructureResourceGroupVO resource,
        List<InfrastructureResourceLocationVO> locations,
        List<InfrastructureResourceScanStateVO> scanStates);
InfrastructureResourceVerifyVO(
        String resourceKey, String status, int successCount,
        int failedCount, int timeoutCount,
        InfrastructureCatalogErrorCode errorCode, Instant verifiedAt);
InfrastructureResourceLiveSearchVO(
        String status, int candidateCount,
        List<InfrastructureResourceGroupVO> records,
        InfrastructureCatalogErrorCode errorCode);
InfrastructureResourceRefreshVO(
        String status, int sourceCount, int successCount,
        int failedCount, InfrastructureCatalogErrorCode errorCode);
InfrastructureConsoleLinkVO(String url);
```

Use a concrete scheduler body:

```java
@Scheduled(fixedDelayString = "${quotehub.infrastructure.resource-catalog.scan-fixed-delay-millis:300000}")
public void scanConfiguredSources() {
    if (!properties.getResourceCatalog().isEnabled()) {
        return;
    }
    List<String> environments = new ArrayList<>(Arrays.asList("dev", "qa", "uat"));
    if (properties.getResourceCatalog().isProductionEnabled()) {
        environments.add("prod");
    }
    for (String environment : environments) {
        for (InfrastructureProductType productType : InfrastructureProductType.values()) {
            if ("prod".equals(environment)
                    && !properties.getResourceCatalog().getProductionProducts()
                            .contains(productType.name())) {
                continue;
            }
            Set<InfrastructureResourceType> requestedResourceTypes =
                    scheduledResourceTypes(productType, environment);
            InfrastructureScanScope scope = InfrastructureScanScope.builder()
                    .environment(environment)
                    .providerTypes(Collections.emptySet())
                    .productTypes(Collections.singleton(productType))
                    .requestedResourceTypes(requestedResourceTypes)
                    .regionIds(new LinkedHashSet<>(
                            properties.getResourceCatalog().getAliyunRegions()))
                    .registrationAliases(Collections.emptySet())
                    .build();
            for (InfrastructureSourceProvider provider : providerRegistry.all()) {
                if ("prod".equals(environment)
                        && provider.providerType() == InfrastructureProviderType.NACOS) {
                    continue;
                }
                InfrastructureSourceDiscovery discovery = provider.discoverSources(scope);
                for (InfrastructureSource source : discovery.getSources()) {
                    coordinator.scanAndReconcile(source, requestedResourceTypes);
                }
            }
        }
    }
}
```

`scheduledResourceTypes(productType, environment)` is a closed switch: Database products map to `INSTANCE/DATABASE/SCHEMA/TABLE`, Kafka and RocketMQ to `INSTANCE/TOPIC/CONSUMER_GROUP`, Elasticsearch to `INSTANCE/INDEX/ALIAS/DATA_STREAM`, and Redis to `INSTANCE`. In production it returns `INSTANCE` only unless the exact product is also in `productionDeepScanProducts`; it never accepts request text. `InfrastructureScanScope.environment` and `requestedResourceTypes` are required, non-empty, defensively copied, and canonical. Providers return only sources whose explicit registration/mapping equals the scope's environment/product/alias filters, but provider discovery performs no user-action or gateway-health decision. Production is added only when the feature is enabled, and the scheduler rejects/skips Nacos before `discoverSources`. A provider that has safe results plus a fixed offline registration failure returns `InfrastructureSourceDiscovery.partial(safeSources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, attemptedAt)`; a total failure returns `InfrastructureSourceDiscovery.failed(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt)`. The scheduler never logs raw exception messages. `scanAndReconcile(source, requestedResourceTypes)` applies source timeout in the bounded executor and sends every terminal batch to the transactional catalog service. The self-hosted scanner calls `requireScheduledScan` again before any Topic/Group list operation, so a stale scope cannot bypass current system policy.

The locator service exposes:

```java
InfrastructureResourceOptionsVO options(InfrastructureAccessScope access);
PageResult<InfrastructureResourceGroupVO> search(
        InfrastructureResourceQuery query, InfrastructureAccessScope access);
InfrastructureResourceDetailVO detail(
        String resourceKey, InfrastructureAccessScope access);
InfrastructureResourceVerifyVO verify(
        InfrastructureResourceVerifyRequest request, InfrastructureAccessScope access);
InfrastructureResourceLiveSearchVO liveSearch(
        InfrastructureResourceLiveSearchRequest request, InfrastructureAccessScope access);
InfrastructureResourceRefreshVO refresh(
        InfrastructureResourceRefreshRequest request, InfrastructureAccessScope access);
InfrastructureConsoleLinkVO consoleLink(
        InfrastructureConsoleLinkRequest request, InfrastructureAccessScope access);
```

The service validates `viewAllowed` on every method and both flags on every config action. It normalizes an empty search resource-type filter to the closed resource types supported by the selected products, never to an unbounded wildcard, then calls `policy.allowedCatalogScope(access, SEARCH, requestedResourceTypes)`. It converts the raw query into `InfrastructureCatalogQuery`: page number `1..10000`, page size `1..100`, offset below configured aggregate hard cap, exact enum lists only, that immutable authorized tuple list, and a backslash-escaped LIKE value where `\\`, `%`, and `_` are literal characters. The mapper receives no raw keyword. Options calls `allowedCatalogScope(access, OPTIONS, supportedResourceTypes)` and cannot advertise a revoked/disabled source. Live search calls `allowedCatalogScope(access, LIVE_SEARCH, singleton(request.resourceType))` before provider discovery; production still fails unconditionally and test scopes cannot widen beyond the returned tuples.

Detail loads locations with canonical product type included, derives the singleton persisted resource type, calls `allowedCatalogScope(access, DETAIL, singletonType)`, removes every location outside that current scope, and fails closed when none remain. Verify and console-link use the actual `VERIFY`/`CONSOLE_LINK` action and the persisted singleton resource type before external work, then call `requireProductionLocation`; they construct `InfrastructureVerificationTarget` from that row, never from request text. `RESOURCE_ONLY` calls coordinator `verify` for exactly that row. `ALL_LOCATIONS` may iterate only the still-authorized rows returned by the canonical four-field group query; each scanner call remains a one-source/one-target exact operation. FOUND writes `touchVerified`, NOT_FOUND immediately invalidates that one key, and timeout/failure changes neither verified time nor unrelated rows.

Refresh validates a non-empty closed `requestedResourceTypes` set, converts it with the request to `InfrastructureRefreshScope`, and calls `policy.requireRefreshScope(scope, access)` before provider selection or discovery. The returned tuples must all belong to the one requested trusted registration alias and are copied into `InfrastructureScanScope.registrationAliases`; the same requested-resource set is copied into the scan scope and later passed to `scanAndReconcile`. Provider discovery cannot expand either set. An empty, ambiguous, revoked, or mismatched registration returns `SCOPE_FORBIDDEN`/`SOURCE_DISABLED` with zero provider interactions. Refresh never derives authority from an old catalog row. For self-hosted RocketMQ, passing this user gate only permits offline source discovery; `RocketMqResourceScanner.scan` independently calls `requireScheduledScan(source, requestedResourceTypes)` before either gateway list call.

`namespaceId`, `namespace`, `group`, and `dataId` are populated only for validated Nacos `dev`, `qa`, or `uat` rows; `namespace` is assigned directly from persisted `entity.namespaceName`. Production and all non-Nacos locations return null for all four. Service tests persist a Namespace ID and a different safe display name, inject conflicting values into `safeAttributes` and mocked discovery, and prove detail returns the persisted `namespaceName` without resolver/discovery calls; production cropping still returns null.

- [ ] **Step 6: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceScanCoordinatorTest,InfrastructureResourceLocatorServiceImplTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceLocatorService.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog `
        backend/src/main/java/com/quotehub/admin/dto/InfrastructureResource*.java `
        backend/src/main/java/com/quotehub/admin/dto/StrictInfrastructureRequest.java `
        backend/src/main/java/com/quotehub/admin/dto/InfrastructureConsoleLinkRequest.java `
        backend/src/main/java/com/quotehub/admin/vo/InfrastructureResource*.java `
        backend/src/main/java/com/quotehub/admin/vo/InfrastructureConsoleLinkVO.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog
git commit -m "feat: coordinate infrastructure resource catalog scans"
```

---

### Task 16: Add audited resource-locator HTTP APIs and safe error/audit context

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureErrorVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/common/AuditContext.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAuditDigestService.java`
- Create: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureRequestFieldGuard.java`
- Create: `backend/src/main/java/com/quotehub/admin/common/InfrastructureRequestPath.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/InfrastructureNoStoreFilter.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/InfrastructureNoStoreFilterRegistration.java`
- Modify: `backend/src/main/java/com/quotehub/admin/aspect/AuditLogAspect.java`
- Modify: `backend/src/main/java/com/quotehub/admin/common/GlobalExceptionHandler.java`
- Create: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java`
- Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureResourceLocatorControllerTest.java`
- Modify Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/aspect/AuditContextTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAuditDigestServiceTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/config/InfrastructureNoStoreSecurityIntegrationTest.java`

- [ ] **Step 1: Write failing permission/no-store tests**

Use `@WebMvcTest(InfrastructureResourceLocatorController.class)` plus a nested/imported test configuration annotated with `@EnableGlobalMethodSecurity(prePostEnabled = true)`. Mock the locator service and import the infrastructure exception handler path. Cover every endpoint from the spec. Critical assertions:

```java
mockMvc.perform(get("/api/infrastructure/resource-locator/search")
        .param("environments", "prod")
        .with(user("viewer").authorities(() -> "infra:resource-locator:view")))
        .andExpect(status().isForbidden());

mockMvc.perform(get("/api/infrastructure/resource-locator/search")
        .param("environments", "prod")
        .with(user("operator").authorities(
                () -> "infra:resource-locator:view",
                () -> "infra:resource-locator:config")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", containsString("no-store")));
```

For the first assertion, configure the mocked service to throw `new InfrastructureCatalogException(SCOPE_FORBIDDEN)` for a view-only production scope; method security alone cannot infer dynamic data scope. Also assert:

- unauthenticated requests are `401` and view-only users cannot call verify/live-search/refresh;
- `config` without `view` is forbidden on every resource-locator config action; Task 3's connection-center config-only endpoint contract is unchanged;
- options/search/detail require view, and console-link production checks remain in service;
- every success response is `Cache-Control: no-store`;
- every infrastructure error response, including authentication/authorization, validation, domain, and unexpected failures, is `Cache-Control: no-store` plus `Pragma: no-cache`;
- unknown GET query fields and unknown JSON fields are HTTP `400` with `INVALID_REQUEST`;
- a synthetic unexpected exception containing an address/password is returned as `INTERNAL_ERROR`, and the raw text is absent from response and audit.

Repeat success and failure requests with MockMvc context path `/quotehub` and concrete servlet paths under `/api/infrastructure/`. A synthetic exception whose message contains a raw address and password-shaped text must produce neither value in body, headers, nor audit, while still carrying both no-cache headers. Cover both `InfrastructureConnectionController` and `InfrastructureResourceLocatorController` so the rule applies to the whole `/api/infrastructure/**` surface.

Do not rely on `@WebMvcTest` filter ordering for the 401/403 cases. `InfrastructureNoStoreSecurityIntegrationTest` uses the real `SecurityConfig` and registered `springSecurityFilterChain` in an application-context/MockMvc integration test. It asserts unauthenticated 401 and authenticated-without-permission 403 responses under context path `/quotehub` both contain `Cache-Control: no-store` and `Pragma: no-cache`; a non-infrastructure 401/403 does not receive these headers from this filter.

Reflect over controller methods and assert exact audit actions: `查询资源选项`, `查询资源目录`, `查看资源详情`, `实时确认资源`, `受限实时搜索`, `刷新资源目录`, `生成控制台链接`.

- [ ] **Step 2: Write failing audit-context and HMAC tests**

`AuditContext` stores only a safe resource summary, fixed error code, and bounded numeric outcome counts in request attributes. `InfrastructureAuditDigestService` uses `HmacSHA256` with the dedicated server-side key and records `hmac=<lowercase hex>;length=<UTF-8 code point count>`. Assert the digest is deterministic for the same key, changes with a different key, contains no raw keyword, and fails closed when the catalog is enabled but the key is absent. Do not use plain SHA-256 for low-entropy resource names.

Controller/service audit summaries contain only allowlisted environment/provider/product/resource enums, the HMAC+length, candidate/success/failure/timeout counts, terminal status, and fixed error code. Cap the serialized summary at 500 characters; never include instance IDs, addresses, resource names, links, client-member details, or raw exceptions.

- [ ] **Step 3: Run and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceLocatorControllerTest,AuditContextTest,InfrastructureAuditDigestServiceTest,InfrastructureNoStoreSecurityIntegrationTest' test
```

- [ ] **Step 4: Implement strict request-field and safe error handling**

`InfrastructureRequestFieldGuard` compares `HttpServletRequest.getParameterMap().keySet()` with an endpoint-specific immutable allowlist. Search permits only `keyword`, `environments`, `productTypes`, `resourceTypes`, `pageNum`, and `pageSize`; options/detail permit only their documented fields. Action DTOs from Task 15 extend `StrictInfrastructureRequest`, whose `@JsonAnySetter` throws `INVALID_REQUEST` for every unknown field. Do not assume absent DTO fields are rejected by default Jackson/WebDataBinder behavior.

```java
@Value
public class InfrastructureErrorVO {
    String errorCode;
    String message;
}
```

Add a specific `InfrastructureCatalogException` handler returning a real HTTP status and `Result<InfrastructureErrorVO>`: `403` for `SCOPE_FORBIDDEN`, `400` for `INVALID_REQUEST`/unsupported input, `404` for `RESOURCE_NOT_FOUND`, `429` for `RATE_LIMITED`, `503` for not-ready/disabled/timeout, and `500` for safe internal failures. Validation failures on `/api/infrastructure/**` return HTTP `400/INVALID_REQUEST`. Generic exceptions on `/api/infrastructure/**` return HTTP `500/INTERNAL_ERROR` and never `ex.getMessage()`; preserve existing non-infrastructure behavior outside this task.

`InfrastructureRequestPath` removes the exact `request.getContextPath()` prefix from `request.getRequestURI()` and then matches only `/api/infrastructure` or `/api/infrastructure/`. It is shared by `GlobalExceptionHandler`, `AuditLogAspect`, and `InfrastructureNoStoreFilter`; no component tests the raw URI with a context-path-blind `startsWith`. When a `HandlerMethod` is available, an infrastructure controller declaring type is an additional positive signal, never a reason to weaken the normalized path check. The filter sets `Cache-Control: no-store` and `Pragma: no-cache` before and after the chain only when that normalized matcher succeeds.

`InfrastructureNoStoreFilter` is not component-scanned. `InfrastructureNoStoreFilterRegistration` owns one `FilterRegistrationBean<InfrastructureNoStoreFilter>`, maps it to `/*`, and sets order `SecurityProperties.DEFAULT_FILTER_ORDER - 1`, so it runs before `springSecurityFilterChain` and can decorate authentication/authorization failures. The internal normalized matcher keeps non-infrastructure responses unchanged. Registration and integration tests assert one filter instance, exact order, context-path behavior, and real 401/403 headers.

- [ ] **Step 5: Implement safe audit handoff**

Before proceeding, `AuditLogAspect` creates the audit object. After controller execution or failure, it reads:

```java
String auditResource = AuditContext.currentResource();
if (auditResource != null) {
    log.setResource(auditResource);
}
```

On both success and failure, the aspect reads `AuditContext.currentResource()` and fixed `currentErrorCode()`. For requests identified by `InfrastructureRequestPath` or an infrastructure controller `HandlerMethod`, its catch block writes only the fixed code (default `INTERNAL_ERROR`) to `SysAuditLog.errorMsg`; it never writes `e.getMessage()`. `AuditContext` uses `RequestContextHolder` request attributes; it has no static ThreadLocal and clears nothing outside the request lifecycle.

- [ ] **Step 6: Implement controller endpoints**

Use `@AuditLog(module = "基础设施", action = "查询资源选项")`, `查询资源目录`, `查看资源详情`, `实时确认资源`, `受限实时搜索`, `刷新资源目录`, and `生成控制台链接` on their matching methods, with `CacheControl.noStore()` on every response. `options/search/detail/console-link` require `view`; `verify/live-search/refresh` require `view && config`. The controller derives `InfrastructureAccessScope` from current authorities and passes it to every service call. Production access checks must still be performed by the service.

- [ ] **Step 7: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceLocatorControllerTest,AuditContextTest,InfrastructureAuditDigestServiceTest,InfrastructureNoStoreSecurityIntegrationTest' test
mvn -q test
git add backend/src/main/java/com/quotehub/admin/vo/InfrastructureErrorVO.java `
        backend/src/main/java/com/quotehub/admin/common/AuditContext.java `
        backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAuditDigestService.java `
        backend/src/main/java/com/quotehub/admin/controller/InfrastructureRequestFieldGuard.java `
        backend/src/main/java/com/quotehub/admin/common/InfrastructureRequestPath.java `
        backend/src/main/java/com/quotehub/admin/config/InfrastructureNoStoreFilter.java `
        backend/src/main/java/com/quotehub/admin/config/InfrastructureNoStoreFilterRegistration.java `
        backend/src/main/java/com/quotehub/admin/aspect/AuditLogAspect.java `
        backend/src/main/java/com/quotehub/admin/common/GlobalExceptionHandler.java `
        backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java `
        backend/src/test/java/com/quotehub/admin/controller/InfrastructureResourceLocatorControllerTest.java `
        backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java `
        backend/src/test/java/com/quotehub/admin/aspect/AuditContextTest.java `
        backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAuditDigestServiceTest.java `
        backend/src/test/java/com/quotehub/admin/config/InfrastructureNoStoreSecurityIntegrationTest.java
git commit -m "feat: expose infrastructure resource locator APIs"
```

---

### Task 17: Build the approved resource-locator frontend

**Files:**
- Modify: `frontend/src/api/request.ts`
- Modify: `frontend/src/api/infrastructure.ts`
- Test: `frontend/tests/apiError.test.ts`
- Create: `frontend/src/pages/infrastructure/resourceLocatorView.ts`
- Test: `frontend/tests/resourceLocatorView.test.ts`
- Create: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/src/router/index.tsx`

- [ ] **Step 1: Write failing pure view-policy tests**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import { canOfferLiveSearch, scopeLabel } from '../src/pages/infrastructure/resourceLocatorView.ts';

test('offers live search only for test environments with config permission', () => {
  assert.equal(canOfferLiveSearch(['uat'], true, 0), true);
  assert.equal(canOfferLiveSearch(['prod'], true, 0), false);
  assert.equal(canOfferLiveSearch(['uat'], false, 0), false);
  assert.equal(canOfferLiveSearch(['uat'], true, 1), false);
});

test('labels production as resource-location read only', () => {
  assert.equal(scopeLabel('prod'), '资源定位只读');
  assert.equal(scopeLabel('uat'), '测试环境详细只读');
});
```

Add a pure Drawer projection test: a validated Nacos `dev`/`qa`/`uat` location renders distinct `namespaceId`, `namespace`, `group`, and `dataId` values in the `资源元数据` tab, while a production or non-Nacos location renders none of those labels/values even if a malformed fixture supplies them. A conflicting `safeAttributes.namespace` fixture must not alter the rendered typed `namespace` field. The frontend treats backend cropping as authoritative and never derives coordinates from `safeAttributes`.

Add `apiError.test.ts` proving a non-200 `Result` and an HTTP error response preserve `data.errorCode` as a typed `ApiError.domainCode`; raw response objects and secret-shaped extra fields are not copied into `Error.message` or `toString()`.

- [ ] **Step 2: Run and verify RED**

```powershell
cd frontend
node --test tests/apiError.test.ts tests/resourceLocatorView.test.ts
```

- [ ] **Step 3: Add resource-locator API contracts**

Expose options, search, detail, verify, live-search, refresh, and console-link functions. Types render safe attribute maps but contain no connection secret fields.

Minimally enhance `request.ts` with an exported `ApiError` and pure `toApiError(result, httpStatus?)` helper. Preserve existing caller behavior and Ant Design messages, but retain only `result.data.errorCode`/HTTP error `data.errorCode` for domain pages. Do not compare Chinese messages and do not attach the full Axios response or arbitrary backend data to the error.

- [ ] **Step 4: Implement the full-width page and overlay Drawer**

Required structure:

```tsx
<div className="page-panel infrastructure-resource-locator">
  <header className="infra-page-heading">
    <div><h2>资源定位</h2><span>{freshnessText}</span></div>
  </header>
  <div className="toolbar infra-resource-toolbar">
    <Input.Search value={keyword} onChange={onKeywordChange} onSearch={runSearch} />
    <Select mode="multiple" value={environments} onChange={setEnvironments} />
    <Select mode="multiple" value={productTypes} onChange={setProductTypes} />
    <Select mode="multiple" value={resourceTypes} onChange={setResourceTypes} />
  </div>
  <Table
    rowKey="resourceKey"
    columns={columns}
    dataSource={records}
    onRow={(record) => ({ onClick: () => openDetail(record) })}
    scroll={{ x: 980, y: 'calc(100vh - 330px)' }}
    pagination={pagination}
  />
  <Drawer
    className="infra-resource-drawer"
    open={drawerOpen}
    width={448}
    onClose={closeDrawer}
    destroyOnClose
  >
    <Tabs items={detailTabs} />
  </Drawer>
</div>
```

Rules:

- no KPI card row
- search and compact filters above the table
- table is the only visual primary area
- Drawer overlays; it does not change table width
- tabs are `定位概览`, `资源元数据`, `扫描状态`
- Drawer close preserves query, page, table scroll, and selected row
- backend controls test/production fields
- the `资源元数据` tab shows the four validated Nacos coordinates only for dev/qa/uat; production has no coordinate rows
- console button calls `console-link`, parses the returned URL, requires `https` with no userinfo, then calls `window.open(url, '_blank', 'noopener,noreferrer')`; it never accepts or assembles a URL from row text
- only `PermissionButton permission="infra:resource-locator:config"` renders verify/refresh/live-search

- [ ] **Step 5: Add error and empty states**

Map the fixed backend codes from the spec to Ant Design `Alert`/`Empty`. A Drawer load failure must leave the table intact. `CATALOG_NOT_READY` never triggers automatic live search.

- [ ] **Step 6: Run tests and build**

```powershell
node --test tests/apiError.test.ts tests/secretVisibility.test.ts tests/resourceLocatorView.test.ts
npm run build
```

Expected: PASS.

- [ ] **Step 7: Commit**

```powershell
git add frontend/src/api/request.ts `
        frontend/src/api/infrastructure.ts `
        frontend/tests/apiError.test.ts `
        frontend/src/pages/infrastructure/resourceLocatorView.ts `
        frontend/tests/resourceLocatorView.test.ts `
        frontend/src/pages/infrastructure/ResourceLocatorPage.tsx `
        frontend/src/pages/infrastructure/infrastructure.css `
        frontend/src/router/index.tsx
git commit -m "feat: add infrastructure resource locator page"
```

---

### Task 18: Produce live menu/DDL handoff and run complete security/browser verification

**Files:**
- No menu or DDL SQL file is created.
- Modify only files required to repair verification failures.

- [ ] **Step 1: Restore Python and export live menu context**

```powershell
python --version
python -m pip install -r scripts/requirements.txt
python scripts/export_menu_context.py --compact
```

Expected: current `sys_menu` schema, menu tree, sibling sorts, button permissions, and role bindings. If unavailable, stop before generating menu SQL.

- [ ] **Step 2: Produce manual idempotent menu SQL in the user handoff**

After reading live context, provide only incremental SQL that:

- creates type `0` `/infrastructure` only if absent
- creates type `1` `/infrastructure/connections`, component `infrastructure/connections`, permission `infra:connection:view`
- creates type `2` `infra:connection:config`
- creates type `1` `/infrastructure/resource-locator`, component `infrastructure/resource-locator`, permission `infra:resource-locator:view`
- creates type `2` `infra:resource-locator:config`
- resolves parent IDs by stable path
- omits auto-increment IDs
- does not grant roles
- is not executed by the agent

- [ ] **Step 3: Produce catalog DDL only after live schema evidence**

Use `python scripts/db_tool.py tables` and `schema` only. The tool intentionally rejects DDL without `--execute`, and adding `--execute` would perform the change, so no DDL dry run is claimed. Compare the proposed SQL column-by-column and index-by-index with live evidence, run a local SQL parser/text review, then provide it to the user for manual execution. Do not commit or execute DDL.

- [ ] **Step 4: Pause for manual execution and confirm with read-only evidence**

After delivering the reviewed menu SQL and DDL, stop. The user must manually approve and execute them; the agent must not continue to automated, browser, or real-source acceptance while either change is pending. After the user confirms execution, run only:

```powershell
python scripts/db_tool.py schema infra_resource_catalog
python scripts/db_tool.py schema infra_resource_scan_state
python scripts/export_menu_context.py --compact
```

Confirm both tables, every planned column/index (catalog unique `resource_key`, catalog non-unique `source_key`, scan-state unique `source_key`), both menus, both config buttons, parent paths, component mappings, and permissions exist in the live read-only output. If any item is absent or differs, stop and report the mismatch; do not start the application or claim partial browser acceptance.

- [ ] **Step 5: Run full automated verification**

```powershell
cd backend
mvn -q test
mvn -q -DskipTests compile
cd ..\frontend
node --test tests/*.test.ts
npm run build
```

Expected: all commands exit `0`.

- [ ] **Step 6: Run security and checked-in configuration checks**

```powershell
cd ..
rg -l '(?i)LTAI[A-Za-z0-9]{8,}|AccessKeySecret[[:space:]]*[:=]|BEGIN [A-Z ]*PRIVATE KEY|synthetic-.*-secret|(^|[^0-9])(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)' `
  backend/src/main/java frontend/src
rg -l 'KEYS|SCAN|/_search|/_doc|_source|sendMessage|createTopic|deleteTopic' `
  backend/src/main/java/com/quotehub/admin/service/infrastructure
rg -l '(?i)password|secret|token|content' `
  frontend/src/pages/infrastructure frontend/src/api/infrastructure.ts

$files = @(
  Get-ChildItem -LiteralPath 'backend/src/main/resources' -Filter 'application*.yml' -File
) + @(Get-Item -LiteralPath '.env.example')
$failed = [System.Collections.Generic.HashSet[string]]::new(
  [System.StringComparer]::OrdinalIgnoreCase)
$secretKey = '(?i)(password|passwd|secret|access[-_.]?key|token|hmac[-_.]?key)'
$literal = '(?i)LTAI[A-Za-z0-9]{8,}|BEGIN [A-Z ]*PRIVATE KEY|(^|[^0-9])(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)'
foreach ($file in $files) {
  foreach ($line in [System.IO.File]::ReadAllLines($file.FullName)) {
    if ($line -match $literal) {
      [void]$failed.Add($file.FullName)
      continue
    }
    if ($file.Name -eq '.env.example') {
      if ($line -match "^([A-Za-z0-9_]*$secretKey[A-Za-z0-9_]*)=(.*)$"
          -and -not [string]::IsNullOrWhiteSpace($Matches[3])) {
        [void]$failed.Add($file.FullName)
      }
    } elseif ($line -match "^\s*([A-Za-z0-9_.-]*$secretKey[A-Za-z0-9_.-]*)\s*:\s*(.*?)\s*$"
        -and $Matches[3] -notmatch '^\$\{[A-Z0-9_]+(?::)?\}$') {
      [void]$failed.Add($file.FullName)
    }
  }
}
$failed | Sort-Object
if ($failed.Count -ne 0) { exit 1 }
'configuration-safety-check: PASS'
```

Expected:

- scans print file names only, never matching line contents; no real secret or internal address literal is displayed in task logs
- no test secret in production source
- no forbidden data operation
- frontend secret references are restricted to the one-shot connection-center response type and in-memory lifecycle code
- the configuration checker reads only checked-in `application*.yml` and `.env.example`, never `.env` or `.env.*`; it prints only failing file names, never keys or values
- every sensitive checked-in YAML value is an environment placeholder and every sensitive `.env.example` value is empty; any literal secret/internal address is a completion blocker reported by file name only

- [ ] **Step 7: Start dev profile and verify in a real browser**

Start backend and frontend using the repository commands, with backend profile `dev` and Vite fixed to port `5173`. Verify:

1. connection page list is masked by default
2. view-only users have no reveal/copy controls
3. reveal clears at backend expiry
4. every copy performs a fresh request
5. resource table uses internal vertical scrolling and `window.scrollY === 0`
6. overlay Drawer does not change table width
7. Drawer close preserves filters/page/scroll/selection
8. all four themes remain readable
9. test environment shows richer metadata
10. production search requires both permissions and only enabled products appear
11. Redis exposes no Key/Value UI
12. console links use only registered hosts
13. audit page shows separate search, detail, verify, refresh, link, reveal, and copy actions
14. default production options/search contain no self-hosted RocketMQ source
15. invalid self-hosted global switch/credentials hide the source in dev/qa/uat/prod without a browser/network request to its gateway
16. refresh sends an explicit resource-type set; Topic-only and Consumer-Group-only refreshes never call the other list endpoint

- [ ] **Step 8: Run real read-only acceptance in the approved sequence**

Use only credentials configured by the user outside chat:

1. one test Nacos connection source
2. one database table lookup after grant verification
3. one Kafka or RocketMQ Topic
4. one Consumer Group, including zero-member behavior
5. one dev/qa/uat self-hosted RocketMQ cluster
6. production RDS/PolarDB instance catalog only
7. one exact `ro_*` test-environment database deep scan; production remains RDS/PolarDB instance-directory only in phase one

Do not continue if any account proves writable or any secret appears in browser/network/audit/log output.

The self-hosted RocketMQ step requires the global kill switch, bounded valid server-side credentials, and an HTTPS management endpoint (or approved HTTPS reverse proxy). If any prerequisite is absent, record the fixed safe error and prove zero gateway requests. If only plain HTTP is available, record `SOURCE_DISABLED`/`CONSOLE_LINK_UNAVAILABLE` and do not send the readonly password over that transport.

Production self-hosted RocketMQ is a gated negative test by default: prove it is invisible and provider/gateway calls stay at zero because `productionProducts` defaults to RDS/PolarDB. Separately prove offline provider discovery has no user access/action dependency and performs no gateway call. Run a positive production `INSTANCE` check only when the global guard passes, the user deliberately enables production, adds `ROCKETMQ` to the product allowlist, supplies an enabled exact prod HTTPS registration, and uses both permissions with the actual action/resource type. Topic/Consumer Group additionally requires `ROCKETMQ` in `productionDeepScanProducts`; manual refresh must pass the user gate and then the scanner/system gate before the matching list call. Remove any one condition and re-confirm `SOURCE_DISABLED`/`SCOPE_FORBIDDEN` with zero gateway interaction.

- [ ] **Step 9: Commit verification-only fixes**

If verification required code changes, stage only those files and commit:

```powershell
git commit -m "fix: complete infrastructure catalog verification"
```

If no files changed, do not create an empty commit.

- [ ] **Step 10: Run the final diff and status check**

```powershell
git status --short --branch
git diff master...HEAD --stat
git log --oneline --decorate -20
```

Expected: only intentional source/docs changes; `.superpowers/`, `.env`, release work, generated artifacts, and user files are not committed.

---

## Final Completion Gate

Do not declare the feature complete until all of the following have fresh evidence:

- Phase A, B, and C tests pass.
- Live database context was read with a working Python runtime before SQL was generated.
- User manually approved/executed any needed DDL and menu SQL.
- Browser evidence confirms the approved table/Drawer layout and fixed-shell scrolling.
- Production Nacos remains rejected in every entry point.
- Production defaults expose only RDS/PolarDB instance catalog.
- Database deep scan fails closed for writable or unverifiable accounts.
- Kafka/RocketMQ expose Topic and Consumer Group only; no message body or write path exists.
- Elasticsearch exposes metadata only; Redis exposes instance metadata only.
- Self-hosted RocketMQ offline registration, user catalog authorization, and scheduled/system deep-scan authorization are separate executable stages; provider discovery never depends on gateway health or user action fields.
- Self-hosted global enablement and bounded credential validation gate registered locations, provider source output, and every gateway call in dev/qa/uat/prod; invalid cases have zero gateway interaction and no secret leakage.
- Aliyun, Nacos (including a database source), and self-hosted `INSTANCE` keys use stable IDs/aliases; display-name changes do not alter keys or become `resourceName`.
- Cloud/self-hosted credentials do not appear in responses, source literals, database rows, cache, logs, audit, browser storage, or console links.
- A final specification review and independent security/quality review have no unresolved Critical or Important findings.
