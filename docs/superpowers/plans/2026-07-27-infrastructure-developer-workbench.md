# Infrastructure Developer Workbench Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan serially, task-by-task. Before every production-code change, use `superpowers:test-driven-development`; before any completion claim, use `superpowers:verification-before-completion`. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn only QuoteHub's infrastructure connection center and multi-environment resource locator into a safe developer workbench with complete source coordinates, dense batch workflows, Spring Boot 2.3.12 Properties output, observable refresh/verification, and real read-only acceptance.

**Architecture:** Keep the existing masked snapshot, source locator, parser, provider, resource catalog, and shared `/ws/events` foundations. Enrich safe connection metadata at the backend boundary, model batch selections as either explicit IDs or a filter plus exclusions, render templates only inside short-lived resolver callbacks, stream ZIP exports directly to HTTP, and coordinate long-running refresh/verification/preflight jobs through the existing WebSocket with a maximum real-probe concurrency of `2`.

**Tech Stack:** Java 8, Spring Boot 2.7.18, Spring Security, MyBatis, Alibaba Cloud SDKs, Nacos client, React 19, TypeScript 5.9, Ant Design 6, Node 24 test runner, Maven, Playwright/in-app browser.

---

## Scope Lock

This plan changes only:

- Infrastructure connection discovery, parsing, safe metadata, capability classification, templates, batch export, verification, diagnostics, and auditing.
- Multi-environment resource-locator search/detail/refresh/verification behavior needed to validate database, cache, search, Topic, and Consumer Group locations.
- The minimum shared WebSocket request routing required by infrastructure jobs.
- The two infrastructure pages, their page-local styles, API types, and pure frontend helpers.

This plan does not redesign the QuoteHub shell, theme presets, sidebar, tab bar, dashboard, system management, FeedX, Broker, Exchange, Excel, GitLab, DM sync, inspection, module management, operations, or any other business page. It does not add database DDL/DML, Redis writes, Elasticsearch writes, message production, Topic/Consumer creation, or infrastructure configuration mutation.

Do not edit root `.env` or any `.env.*` real configuration file. Do not print real addresses, usernames, passwords, tokens, access keys, configuration bodies, or secret-bearing URLs in tests, logs, screenshots, documentation, diffs, or terminal output.

## File Map

### Existing backend files to modify

- `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`: add safe provider metadata, job limits, template/export policy, and verification timeouts.
- `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionQuery.java`: add the new backend-owned filter dimensions.
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`: expose only safe source, capability, freshness, and verification fields.
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionOptionsVO.java`: expose backend-derived filter values.
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionListVO.java`: expose snapshot identity and refresh summary without secrets.
- `backend/src/main/java/com/quotehub/admin/service/InfrastructureConnectionService.java`: keep baseline list and one-record secret operations; delegate long jobs to the coordinator/export service.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`: atomically retain safe current/last-success source snapshots and snapshot versions.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`: apply safe metadata/capability classification without accumulating orchestration responsibilities.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`: construct the enriched masked view while retaining callback-scoped secret clearing.
- `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`: add only the HTTP streaming export endpoint and no-store response handling.
- `backend/src/main/java/com/quotehub/admin/websocket/UserEventType.java`: add infrastructure request/response/progress/update constants.
- `backend/src/main/java/com/quotehub/admin/websocket/UserEventWebSocketHandler.java`: route infrastructure envelopes to a dedicated handler; retain all existing module-manager behavior.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`: reuse connection verification outcomes and safe reason codes in multi-environment search/detail responses.
- `backend/src/main/resources/application.yml`: add placeholders and safe defaults only.

### New backend files

- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSourceMetadataEnricher.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSourceMetadata.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifier.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilities.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinator.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionJobRegistry.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRegistry.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRenderer.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateKey.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateCompatibility.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateContext.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/SpringBoot2312PropertiesTemplateRenderer.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/SpringBoot24ConfigImportTemplateRenderer.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/DeveloperClientTemplateRenderer.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/NacosCoordinatesTemplateRenderer.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureBatchExportService.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureExportConfirmationService.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionAuditService.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionVerificationRegistry.java`
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionVerifier.java`
- `backend/src/main/java/com/quotehub/admin/websocket/InfrastructureConnectionWebSocketHandler.java`
- `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionWebSocketRequest.java`
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionSourceStatusVO.java`
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionProgressVO.java`
- `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionJobVO.java`

### Existing frontend files to modify

- `frontend/src/api/infrastructure.ts`: keep the two infrastructure domains in one typed API module and add safe connection/job/export contracts.
- `frontend/src/pages/infrastructure/ConnectionsPage.tsx`: remain the connection-page orchestration entry.
- `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`: expose real search/verification status and cross-environment positions.
- `frontend/src/pages/infrastructure/connectionSecretActions.ts`: clear short-lived values on refresh, selection changes, export completion, cancellation, and drawer close.
- `frontend/src/pages/infrastructure/connectionsView.ts`: retain only pure labels, summaries, safe descriptions, and layout calculations.
- `frontend/src/pages/infrastructure/resourceLocatorView.ts`: retain resource-locator pure projections and diagnostics.
- `frontend/src/pages/infrastructure/infrastructure.css`: style only these two pages with existing CSS variables.
- `frontend/src/utils/userEventSocket.ts`: parameterize request/response event types while preserving the existing socket and pending-request machinery.

### New frontend files

- `frontend/src/pages/infrastructure/connectionSelection.ts`
- `frontend/src/pages/infrastructure/connectionProgress.ts`
- `frontend/src/pages/infrastructure/connectionCapabilities.ts`
- `frontend/src/pages/infrastructure/connectionTemplateView.ts`
- Matching Node tests under `frontend/tests/`.

## Task 1: Establish the Regression and Scope Guard

**Files:**

- Inspect only: current branch/worktree and the files listed above.
- No production file changes.

- [ ] **Step 1: Confirm the isolated worktree and preserve user changes**

Run from `D:\idea_project\quotehub\.worktrees\infrastructure-validation`:

```powershell
git status --short --branch
git branch --show-current
git diff --name-only
```

Expected: branch is `codex/infrastructure-validation`; existing uncommitted infrastructure changes remain present. Do not switch to or merge `master`.

- [ ] **Step 2: Run the focused backend baseline**

Run from `backend`:

```powershell
mvn -q '-Dtest=InfrastructureConnectionServiceImplTest,DefaultInfrastructureConnectionResolverTest,InfrastructureParsingTest,InfrastructureConnectionControllerTest,InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceLocatorControllerTest,InfrastructureNoStoreSecurityIntegrationTest' test
```

Expected: all selected tests pass before new production changes. If a test already fails, diagnose it without broadening scope and record the exact failure in the plan checkpoint before continuing.

- [ ] **Step 3: Run the focused frontend baseline**

Run from `frontend`:

```powershell
node --test tests/connectionsView.test.ts tests/connectionSecretActions.test.ts tests/secretVisibility.test.ts tests/resourceLocatorView.test.ts tests/resourceLocatorDrawer.test.ts tests/infrastructureQuery.test.ts
npm run build
```

Expected: focused Node tests and the production build pass.

- [ ] **Step 4: Enforce the scope boundary before every later checkpoint**

At the end of each task, run:

```powershell
git diff --name-only
```

Expected: every changed path belongs to the infrastructure backend, the two infrastructure pages, their tests, the shared WebSocket's minimal routing extension, the infrastructure design/plan, or placeholder-only infrastructure configuration. Revert none of the user's pre-existing changes; stop and inspect any unrelated new path.

## Task 2: Add Safe Source Metadata, Capability, Freshness, and Options Contracts

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSourceMetadataEnricher.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSourceMetadata.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilities.java`
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Modify: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionQuery.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionOptionsVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionListVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionSourceStatusVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureSourceMetadataEnricherTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifierTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`

- [ ] **Step 1: Write failing metadata-enrichment tests**

Create synthetic `NacosDataPlaneInstance` registrations and cover these exact cases:

```java
@Test
void enrichesOnlyAnExactConfiguredSourceMatch() {
    InfrastructureSourceMetadata metadata = enricher.enrich(source(
            "cn-test", "instance-id", "namespace-id", "uat"));
    assertEquals("uat", metadata.getEnvironment());
    assertEquals("ALIYUN_MSE", metadata.getProviderType());
    assertEquals("https://nacos.example.test", metadata.getNacosServerAddress());
    assertEquals("namespace-id", metadata.getNamespaceId());
    assertEquals("UAT namespace", metadata.getNamespaceName());
    assertNull(metadata.getReasonCode());
}

@Test
void ambiguousOrMissingSourceReturnsReasonInsteadOfGuessing() {
    assertEquals("SOURCE_METADATA_NOT_CONFIGURED",
            enricher.enrich(unknownSource()).getReasonCode());
    assertEquals("SOURCE_METADATA_AMBIGUOUS",
            ambiguousEnricher.enrich(ambiguousSource()).getReasonCode());
}
```

Use only `.example.test` values. Add a production-allowlist case proving enrichment cannot turn a rejected source into an allowed source.

- [ ] **Step 2: Write failing masked-contract tests**

Extend `InfrastructureConnectionServiceImplTest` and `InfrastructureConnectionControllerTest` to assert one returned record contains:

```java
assertEquals("uat", record.getEnvironment());
assertEquals("ALIYUN_MSE", record.getProviderType());
assertEquals("DATABASE", record.getArchitectureType());
assertEquals("READ_WRITE", record.getAccessMode());
assertEquals("NOT_VERIFIED", record.getConnectivityStatus());
assertEquals("snapshot-20260727-1", record.getSnapshotVersion());
assertFalse(record.isStale());
assertTrue(record.getAllowedExportFormats().contains("SPRING_BOOT_2_3_PROPERTIES"));
assertTrue(record.getAllowedActions().contains("COPY_NACOS_COORDINATES"));
assertFalse(record.toString().contains("synthetic-secret"));
```

Also assert Options contains distinct sorted `environments`, `providerTypes`, `architectureTypes`, `accessModes`, `parseStatuses`, `connectivityStatuses`, and `exportFormats`, and the HTTP JSON contains no password or source content.

- [ ] **Step 3: Run the tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureSourceMetadataEnricherTest,InfrastructureConnectionCapabilityClassifierTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest' test
```

Expected: compilation/assertion failures for the new contracts.

- [ ] **Step 4: Add safe configured provider metadata**

Extend `InfrastructureProperties.NacosDataPlaneInstance` with one non-secret field:

```java
private String providerType;
```

Bind only placeholder-backed safe defaults in `application.yml`. Do not infer provider or environment from instance display names, Data IDs, addresses, or namespace labels.

Implement `InfrastructureSourceMetadataEnricher#enrich(SourceLocator)` so matching uses configured Region ID, instance ID, and namespace ID. Return a value object with:

```java
String environment;
String providerType;
String regionId;
String instanceId;
String instanceName;
String nacosServerAddress;
String namespaceId;
String namespaceName;
String reasonCode;
```

Normalize the server address by rejecting user-info, query parameters, fragments, and non-HTTP(S) schemes. Never construct it from an instance name.

- [ ] **Step 5: Implement backend-owned capability classification**

Use exact backend values:

```java
architectureType = DATABASE | CACHE | SEARCH | MESSAGING
accessMode = READ_WRITE | READ_ONLY | QUERY_ONLY | METADATA_ONLY | RESTRICTED
connectivityStatus = NOT_VERIFIED | VERIFYING | REACHABLE | AUTH_FAILED
                   | PERMISSION_LIMITED | UNREACHABLE | POLICY_BLOCKED | UNSUPPORTED
```

`InfrastructureConnectionCapabilityClassifier` must derive architecture from the parsed product type, but it must derive `accessMode`, `allowedActions`, and `allowedExportFormats` from `InfrastructureSecretCapabilities` plus the environment policy. It must fail closed: production unknown/write-capable records never receive a secret action or credential export format.

- [ ] **Step 6: Extend the list/query contracts without removing compatible fields**

Add these fields to `InfrastructureConnectionVO`:

```java
String environment;
String providerType;
String nacosServerAddress;
String namespaceId;
String namespaceName;
String architectureType;
String accessMode;
String connectivityStatus;
String reasonCode;
Instant lastVerifiedAt;
Long latencyMs;
String snapshotVersion;
Instant sourceUpdatedAt;
boolean stale;
List<String> allowedExportFormats;
List<String> allowedActions;
```

Retain the legacy `namespace` field during this migration. Extend `InfrastructureConnectionOptionsVO` and `InfrastructureConnectionQuery` with the seven backend-owned dimensions. Extend `InfrastructureConnectionListVO` with `snapshotVersion`, `lastAttemptAt`, `lastSuccessfulRefreshAt`, and safe source-status summaries.

`InfrastructureConnectionCapabilities` is the immutable classifier result containing `architectureType`, `accessMode`, `connectivityStatus`, `reasonCode`, `allowedExportFormats`, and `allowedActions`. `InfrastructureConnectionSourceStatusVO` contains only source key/display name, configured/available/stale state, last attempt/success timestamps, record count, and safe reason code.

- [ ] **Step 7: Add versioned atomic safe snapshots**

`InfrastructureConnectionSnapshotCache` must retain only masked VOs, safe source locators, timestamps, and snapshot identity. A successful refresh creates one immutable version, for example from the injected `Clock` plus a monotonic sequence. A partial refresh may carry forward the last successful rows of a failed source with `stale=true`; an all-source failure keeps the previous snapshot unchanged.

- [ ] **Step 8: Run the focused and no-leak tests**

```powershell
mvn -q '-Dtest=InfrastructureSourceMetadataEnricherTest,InfrastructureConnectionCapabilityClassifierTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest,InfrastructureNoStoreSecurityIntegrationTest' test
git diff --check
```

Expected: all pass; no secret-bearing value appears in VOs, `toString()`, warnings, options, or list responses.

## Task 3: Build the Dense Connection Table and Batch Selection Model

**Files:**

- Modify: `frontend/src/api/infrastructure.ts`
- Create: `frontend/src/pages/infrastructure/connectionSelection.ts`
- Create: `frontend/src/pages/infrastructure/connectionCapabilities.ts`
- Modify: `frontend/src/pages/infrastructure/connectionsView.ts`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Test: `frontend/tests/connectionSelection.test.ts`
- Test: `frontend/tests/connectionCapabilities.test.ts`
- Modify: `frontend/tests/connectionsView.test.ts`

- [ ] **Step 1: Write failing selection-reducer tests**

Define the exact state and actions:

```typescript
export type ConnectionSelection =
  | { mode: 'EXPLICIT_IDS'; connectionIds: string[] }
  | {
      mode: 'FILTER_ALL';
      filter: InfrastructureConnectionQuery;
      excludedIds: string[];
      snapshotVersion: string;
      matchedCount: number;
    };

export type ConnectionSelectionAction =
  | { type: 'TOGGLE_ONE'; connectionId: string; selected: boolean }
  | { type: 'SELECT_PAGE'; connectionIds: string[] }
  | {
      type: 'SELECT_FILTER_ALL';
      filter: InfrastructureConnectionQuery;
      snapshotVersion: string;
      matchedCount: number;
    }
  | { type: 'CLEAR' }
  | { type: 'SNAPSHOT_CHANGED'; snapshotVersion: string };
```

Tests must prove current-page selection deduplicates IDs, `FILTER_ALL` stores the frozen filter, deselection adds an exclusion, filter changes do not silently expand the existing set, and a snapshot change clears `FILTER_ALL` pending a fresh user confirmation.

- [ ] **Step 2: Write failing capability-presentation tests**

Cover all access and connectivity states without rendering bare `Unknown`:

```typescript
assert.equal(connectionAccessLabel('READ_WRITE'), '读写');
assert.equal(connectionConnectivityLabel('NOT_VERIFIED'), '尚未验证');
assert.equal(connectionReasonText('SOURCE_METADATA_NOT_CONFIGURED'),
  '来源尚未配置安全连接元数据，请联系管理员补充来源登记');
assert.equal(canBatchExportCredentials(prodWriteRecord), false);
assert.equal(canBatchExportCredentials(approvedProdReadOnlyRecord), true);
```

- [ ] **Step 3: Run tests and verify RED**

```powershell
node --test tests/connectionSelection.test.ts tests/connectionCapabilities.test.ts tests/connectionsView.test.ts
```

Expected: module-not-found or missing-export failures.

- [ ] **Step 4: Extend TypeScript contracts exactly once**

Mirror the backend string unions and new fields in `frontend/src/api/infrastructure.ts`. Do not duplicate provider/product/status enums inside page components. Add selection/preflight/template request types now, but do not fabricate frontend capabilities; `allowedActions` and `allowedExportFormats` remain backend facts.

- [ ] **Step 5: Implement the selection and presentation helpers**

`connectionSelection.ts` must be a pure immutable reducer. `connectionCapabilities.ts` maps backend states/reason codes to concise Chinese labels, colors, and safe recovery actions; it never grants an operation that is absent from `allowedActions` or `allowedExportFormats`.

- [ ] **Step 6: Recompose `ConnectionsPage` as a dense table workflow**

Keep the existing page root and internal scroll. Add:

- Header: last successful refresh, snapshot version, source availability, primary refresh button.
- Clickable KPI filters: total, directly usable, metadata-only, needs adaptation, read-write, approved production read-only, unreachable, not verified.
- Filters: keyword, environment, Provider, architecture, product, access mode, parse status, connectivity status, and export format.
- Columns: selection; environment/Provider; connection/architecture; Nacos source; Namespace/Group/Data ID; safe endpoint/principal; capability/verification; actions.
- A details drawer with four tabs: Spring Boot/Nacos; database and client; language/framework; source/diagnostics/audit.
- A fixed batch action bar showing selected count, environment/product distribution, excluded count, copy-safe-coordinates, preflight, and clear.

Use Ant Design `Table` row selection with stable `connectionId`, `scroll.x`, and dynamically calculated `scroll.y`. Table scrolling must not move the window.

KPI and filter changes update only the visible result set. They must not silently enlarge a frozen `FILTER_ALL` selection; the page shows that the previous selection is frozen and requires an explicit “select all new filtered results” action.

- [ ] **Step 7: Implement safe coordinate copy immediately**

Copying Nacos coordinates may include only `nacosServerAddress`, `namespaceId`, `namespaceName`, `group`, and `dataId`. It must not include a Nacos password, access key, source config body, or target credential. Records without `COPY_NACOS_COORDINATES` are excluded with an explicit count.

- [ ] **Step 8: Run frontend regression and build**

```powershell
node --test tests/connectionSelection.test.ts tests/connectionCapabilities.test.ts tests/connectionsView.test.ts tests/connectionSecretActions.test.ts tests/secretVisibility.test.ts
npm run build
git diff --check
```

Expected: tests and build pass; no unrelated page/theme file is changed.

## Task 4: Add the Template Registry with Spring Boot 2.3.12 Properties as the Default

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRenderer.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateKey.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateCompatibility.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateContext.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/SpringBoot2312PropertiesTemplateRenderer.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/SpringBoot24ConfigImportTemplateRenderer.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/DeveloperClientTemplateRenderer.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/NacosCoordinatesTemplateRenderer.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionTemplateVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRegistryTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/SpringBoot2312PropertiesTemplateRendererTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureAdditionalTemplateRendererTest.java`
- Create: `frontend/src/pages/infrastructure/connectionTemplateView.ts`
- Test: `frontend/tests/connectionTemplateView.test.ts`

- [ ] **Step 1: Write a failing exact snapshot test for Spring Boot 2.3.12**

The renderer key is:

```text
NACOS + SPRING_BOOT + 2.3.12.RELEASE + PROPERTIES + ENV_REFERENCE
```

The test must assert the exact file set:

```text
bootstrap.properties
application-dev.properties
connection-manifest.json
```

The synthetic `bootstrap.properties` snapshot must contain Spring Cloud Hoxton / Alibaba 2.2.x compatible properties such as:

```properties
spring.application.name=synthetic-app
spring.profiles.active=dev
spring.cloud.bootstrap.enabled=true
spring.cloud.nacos.config.server-addr=nacos.example.test:8848
spring.cloud.nacos.config.namespace=synthetic-namespace-id
spring.cloud.nacos.config.group=synthetic-group
spring.cloud.nacos.config.file-extension=properties
spring.cloud.nacos.config.extension-configs[0].data-id=synthetic.properties
spring.cloud.nacos.config.extension-configs[0].group=synthetic-group
spring.cloud.nacos.config.extension-configs[0].refresh=true
spring.cloud.nacos.config.username=${NACOS_USERNAME:}
spring.cloud.nacos.config.password=${NACOS_PASSWORD:}
```

Assert the output does not contain `spring.config.import`, a literal password, a credential-bearing URL, or a real endpoint.

- [ ] **Step 2: Write failing registry compatibility tests**

Prove exact lookup, no silent fallback across stack versions, and explicit compatibility levels:

```java
assertEquals(NATIVE_TEMPLATE, registry.require(key2312).compatibility());
assertThrows(BizException.class, () -> registry.require(keyUnknownVersion));
assertFalse(registry.supportedFormats(writeBlockedProduction).contains("CREDENTIALS"));
```

- [ ] **Step 3: Run tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionTemplateRegistryTest,SpringBoot2312PropertiesTemplateRendererTest,InfrastructureAdditionalTemplateRendererTest' test
```

- [ ] **Step 4: Implement the minimal renderer contract**

Use callback-scoped inputs and immutable byte payloads:

```java
public interface InfrastructureConnectionTemplateRenderer {
    InfrastructureTemplateKey key();
    InfrastructureTemplateCompatibility compatibility();
    boolean requiresCredential();
    Map<String, byte[]> render(InfrastructureTemplateContext context);
}
```

The registry accepts one renderer per exact key and rejects duplicates at construction. The renderer never resolves a connection itself and never stores its context or rendered bytes in a field/cache.

`InfrastructureTemplateKey` contains exactly `productType`, `stack`, `stackVersion`, `outputFormat`, and `credentialMode`. `InfrastructureTemplateCompatibility` contains `NATIVE_TEMPLATE`, `VALIDATED_IMPORT`, `ASSISTED_COPY`, and `UNSUPPORTED`. `InfrastructureTemplateContext` contains the safe connection metadata, resolved callback-scoped fields required by the renderer, application/profile options, requested Data IDs, and refresh flags; its `close()` clears the mutable secret map.

- [ ] **Step 5: Implement Java Properties escaping and safe manifest generation**

Reuse the existing `JavaPropertiesEncoder`; preserve ISO-8859-1-compatible escaping rules expected by Java `Properties`. `connection-manifest.json` contains only connection ID, environment, provider, Nacos coordinates, target format, credential mode, compatibility, and reason codes.

- [ ] **Step 6: Add the remaining native text and assisted-copy templates**

Add exact snapshot cases for:

- Spring Boot 2.4+ Properties/YAML Config Import, kept under a separate `stackVersion` key.
- JDBC URL plus datasource Properties/YAML.
- Python SQLAlchemy, Redis, Elasticsearch, and Kafka environment-reference snippets.
- Node.js `.env` and JSON environment-reference snippets.
- Redis URI, Kafka client Properties, RocketMQ client Properties, and safe Nacos coordinate manifests.

`DeveloperClientTemplateRenderer` may produce only documented native text formats using environment-variable references by default. DataGrip, DBeaver, Redis/Elasticsearch desktop tools, and Navicat are `ASSISTED_COPY` until a specific tool/version import is executed in Task 8; no renderer creates proprietary encrypted credential stores. Production write/unknown records remain placeholder-only regardless of requested format.

- [ ] **Step 7: Implement frontend template labels and compatibility warnings**

`connectionTemplateView.ts` must make `Spring Boot 2.3.12 / Properties` the default supported template, distinguish `NATIVE_TEMPLATE`, `VALIDATED_IMPORT`, `ASSISTED_COPY`, and `UNSUPPORTED`, and never label an assisted-copy snippet as a one-click native import.

Map backend `NATIVE_TEMPLATE`, `VALIDATED_IMPORT`, `ASSISTED_COPY`, and `UNSUPPORTED` values directly; the UI label for `ASSISTED_COPY` is “辅助复制”, not “快速导入”.

- [ ] **Step 8: Run focused regression**

```powershell
mvn -q '-Dtest=InfrastructureConnectionTemplateRegistryTest,SpringBoot2312PropertiesTemplateRendererTest,InfrastructureAdditionalTemplateRendererTest,InfrastructureConnectionServiceImplTest' test
cd ..\frontend
node --test tests/connectionTemplateView.test.ts tests/connectionCapabilities.test.ts
npm run build
```

Expected: exact snapshots pass and 2.3.12 output remains free of 2.4+ Config Import keys.

## Task 5: Implement Batch Resolution, Preflight, Production Confirmation, and Streaming ZIP

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureBatchSelectionRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureExportPreflightRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureExportRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureExportPreflightVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureExportPreflightItemVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureExportManifestVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureBatchExportService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureExportConfirmationService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionAuditService.java`
- Modify: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureBatchExportServiceTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`

- [ ] **Step 1: Write failing selection-resolution tests**

Use this closed request shape:

```java
public enum SelectionMode { EXPLICIT_IDS, FILTER_ALL }

@Data
public class InfrastructureBatchSelectionRequest {
    @NotNull private SelectionMode selectionMode;
    @Size(max = 1000) private List<String> connectionIds = new ArrayList<>();
    private InfrastructureConnectionQuery filter;
    @Size(max = 1000) private List<String> excludedIds = new ArrayList<>();
    @NotBlank private String snapshotVersion;
}
```

Tests must prove explicit IDs resolve only current snapshot rows, `FILTER_ALL` reruns the frozen filter then excludes IDs, a stale snapshot returns `SNAPSHOT_CHANGED`, duplicate IDs are ignored, and request-supplied environment/capability/endpoint data cannot influence policy.

- [ ] **Step 2: Write the A+B preflight matrix tests**

Every selected record must land in exactly one safe category:

```text
EXPORTABLE
METADATA_ONLY
PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED
FORMAT_UNSUPPORTED
PARSE_FAILED
PERMISSION_DENIED
SNAPSHOT_CHANGED
```

Assert:

- `dev/qa/uat` plus `infra:connection:config` may include policy-approved credentials.
- Production metadata exports never include credentials.
- Production explicitly approved and freshly proven read-only records require confirmation.
- Production write-capable or unknown-access records can never become credential-exportable.
- Preflight returns counts, IDs, safe reasons, and an audit receipt, but no secret or configuration body.

- [ ] **Step 3: Write short-lived confirmation-token tests**

`InfrastructureExportConfirmationService` generates an opaque 256-bit random token and stores only its hash plus user ID, selection digest, snapshot version, formats, production-read-only flag, and expiry in the existing Redis with a 60-second TTL. It never stores a credential, rendered payload, source content, or raw connection URL. Test user mismatch, digest mismatch, snapshot mismatch, format mismatch, expiry, single-use consumption, replay after completion, and policy recheck at export time.

- [ ] **Step 4: Write streaming ZIP and partial-failure tests**

Use `MockHttpServletResponse` and `ZipInputStream` to assert:

- Response has `Content-Disposition: attachment`, `Cache-Control: no-store`, and `Pragma: no-cache`.
- `manifest.json` is always present and contains one safe status per selected record.
- Successful records have deterministic, sanitized paths under `nacos/`, `applications/`, `tools/`, or `secrets/`.
- One resolver/render failure adds a safe manifest failure and does not abort later records.
- Production write/unknown records never create a `secrets/` entry.
- The service creates no temporary file.
- Each resolved connection is closed in `finally` before the next item.

- [ ] **Step 5: Run tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureBatchExportServiceTest,InfrastructureConnectionControllerTest' test
```

- [ ] **Step 6: Implement preflight and export as separate operations**

`InfrastructureBatchExportService#preflight` resolves only the safe selection and policy facts; it must not render or return secrets. `#export` validates the confirmation token before response headers, then repeats current permission, source allowlist, access-mode, snapshot, and format checks for every record.

- [ ] **Step 7: Stream ZIP directly to the response**

Add only:

```java
@PostMapping(value = "/export", produces = "application/zip")
@PreAuthorize("hasAuthority('infra:connection:config')")
@AuditLog(module = "基础设施", action = "导出基础设施连接")
public void export(@Valid @RequestBody InfrastructureExportRequest request,
                   HttpServletResponse response) { ... }
```

The Controller delegates streaming and does not buffer the ZIP. Sanitize filenames with a fixed allowlist, cap record count and generated bytes, stop after client disconnect, and never log the request body.

- [ ] **Step 8: Add safe audit receipts**

Audit each preflight/export with user, request/job ID, selection digest, environment/product distribution, formats, production-read-only flag, success/degraded/excluded/failed counts, reason codes, duration, and receipt ID. Never include selection secrets, rendered bytes, raw config, AccessKey, token, or credential-bearing URL.

- [ ] **Step 9: Run backend regression and ZIP inspection**

```powershell
mvn -q '-Dtest=InfrastructureBatchExportServiceTest,InfrastructureConnectionControllerTest,InfrastructureConnectionServiceImplTest,InfrastructureNoStoreSecurityIntegrationTest' test
git diff --check
```

Expected: all tests pass, ZIPs are readable in memory, and no server-side export file exists.

## Task 6: Add Shared-WebSocket Refresh, Preflight, Verification Progress, and Cancellation

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionJobRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinator.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionWebSocketRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionProgressVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionJobVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/websocket/InfrastructureConnectionWebSocketHandler.java`
- Modify: `backend/src/main/java/com/quotehub/admin/websocket/UserEventType.java`
- Modify: `backend/src/main/java/com/quotehub/admin/websocket/UserEventWebSocketHandler.java`
- Test: `backend/src/test/java/com/quotehub/admin/websocket/InfrastructureConnectionWebSocketHandlerTest.java`
- Create: `backend/src/test/java/com/quotehub/admin/websocket/UserEventWebSocketHandlerRoutingTest.java`
- Modify: `frontend/src/utils/userEventSocket.ts`
- Create: `frontend/src/pages/infrastructure/connectionProgress.ts`
- Test: `frontend/tests/userEventSocket.test.ts`
- Test: `frontend/tests/connectionProgress.test.ts`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/api/infrastructure.ts`
- Modify: `frontend/src/pages/infrastructure/connectionTemplateView.ts`

- [ ] **Step 1: Write backend envelope and authorization tests**

Add exact event types:

```java
INFRA_CONNECTION_REQUEST
INFRA_CONNECTION_RESPONSE
INFRA_CONNECTION_PROGRESS
INFRA_CONNECTION_UPDATED
```

`InfrastructureConnectionWebSocketRequest` contains exactly `requestId`, `action`, and `payload`. `InfrastructureConnectionProgressVO` contains the safe incremental fields listed in Step 2. `InfrastructureConnectionJobVO` contains `jobId`, `requestId`, action, status, started/completed timestamps, safe counters, reason code, and audit receipt ID.

Cover `REFRESH`, `VERIFY`, `EXPORT_PREFLIGHT`, and `CANCEL_JOB`. Every request must echo `requestId`; accepted long work returns `jobId`; every action reloads the current login user and rechecks `infra:connection:view` or `infra:connection:config`; cancellation may target only the caller's job.

- [ ] **Step 2: Write five-stage progress tests**

Assert the ordered refresh stages:

```text
DISCOVER_SOURCES
LOAD_COORDINATES
READ_CONTENT
PARSE_AND_CLASSIFY
BUILD_SNAPSHOT
```

Each progress event contains only:

```text
requestId, jobId, stage, status, completed, total,
sourceKey, sourceDisplayName, elapsedMs, reasonCode, message
```

Assert no event contains a connection list, password, token, access key, raw config, rendered template, or secret URL.

- [ ] **Step 3: Write cancellation and snapshot-degradation tests**

Cancellation stops queued source tasks, lets in-flight work finish at its safe boundary, keeps the last successful snapshot visible, and ends with `JOB_CANCELLED`. A failed source carries forward only its last successful masked rows with `stale=true`; total failure does not replace the current snapshot.

- [ ] **Step 4: Run backend tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionWebSocketHandlerTest,InfrastructureConnectionServiceImplTest' test
```

- [ ] **Step 5: Implement a dedicated infrastructure handler**

`UserEventWebSocketHandler` should only detect `INFRA_CONNECTION_REQUEST` and delegate the parsed envelope plus session. `InfrastructureConnectionWebSocketHandler` owns infrastructure action validation, permission checks, coordinator calls, response construction, progress routing to the caller token, and explicit WS audit. Existing `MODULE_MANAGER_*` routing must remain behaviorally unchanged.

- [ ] **Step 6: Implement bounded job state**

`InfrastructureConnectionJobRegistry` stores only safe job metadata, cancellation flags, stage counters, and owner IDs. Completed/failed/cancelled jobs expire after a bounded duration. It must not store `ResolvedInfrastructureConnection`, source content, rendered files, secret values, or HTTP response objects.

- [ ] **Step 7: Write frontend generic request/response tests**

Change the public function to:

```typescript
export function requestUserEvent<T>(
  action: string,
  payload: Record<string, unknown> = {},
  eventTypes: {
    request: string;
    response: string;
  } = {
    request: 'MODULE_MANAGER_REQUEST',
    response: 'MODULE_MANAGER_RESPONSE',
  },
  timeoutMs = 15000,
): Promise<T>
```

Keep the default event types so existing module-manager callers require no changes. Test that concurrent module-manager and infrastructure requests resolve only against their own `(responseType, requestId)` pair, reconnect behavior remains unchanged, and timeout cleanup removes the pending request.

- [ ] **Step 8: Implement the pure progress reducer**

`connectionProgress.ts` must ignore duplicate messages, tolerate late messages from a previous job, calculate per-stage and total progress without summing duplicate source events, and preserve terminal failure/cancellation reasons.

- [ ] **Step 9: Wire progress into `ConnectionsPage`**

The page keeps the previous snapshot visible while showing the active job, five stages, current source, counts, elapsed time, and cancel control. Completion reloads the safe HTTP baseline and invalidates all revealed secrets. Disconnection disables long-running writes and explains that reconnect will restore the safe baseline.

- [ ] **Step 10: Wire preflight, confirmation, template preview, and download**

`EXPORT_PREFLIGHT` sends the frozen selection and requested formats through the shared socket. Render every preflight category and its count before enabling export. A single selected record may show the backend-returned safe template preview; preview text contains environment-variable references, never resolved credentials. For production approved read-only rows, require a modal that repeats environment/product/count and sends the short-lived `confirmationToken` only after explicit confirmation.

Add `downloadInfrastructureExport(request)` in `frontend/src/api/infrastructure.ts` with `responseType: 'blob'`. Create the browser download from the returned Blob, revoke the object URL in `finally`, clear all revealed secrets, and show the audit receipt/partial-failure counts from response headers plus manifest summary. Never log or inspect secret file bodies in the browser console.

- [ ] **Step 11: Run shared-socket regression**

```powershell
mvn -q '-Dtest=InfrastructureConnectionWebSocketHandlerTest,UserEventWebSocketHandlerRoutingTest,InfrastructureConnectionServiceImplTest' test
cd ..\frontend
node --test tests/userEventSocket.test.ts tests/connectionProgress.test.ts tests/connectionSecretActions.test.ts
npm run build
```

Expected: both existing module-manager routing and new infrastructure routing pass through one socket.

## Task 7: Add Product-Specific Low-Concurrency Read-Only Verification and Diagnostics

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionVerifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionVerificationRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/ConnectionVerificationContext.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/ConnectionVerificationResult.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/ResourceScannerConnectionVerifier.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinator.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Modify: `backend/src/main/resources/application.yml`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionVerificationRegistryTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/ResourceScannerConnectionVerifierTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScannerTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/RedisMetadataScannerTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/ElasticsearchResourceScannerTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/KafkaResourceScannerTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/RocketMqResourceScannerTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImplTest.java`
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`
- Modify: `frontend/tests/resourceLocatorView.test.ts`

- [ ] **Step 1: Write the common verifier-contract tests**

Use:

```java
public interface InfrastructureConnectionVerifier {
    Set<String> supportedProductTypes();
    ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context);
}
```

`ConnectionVerificationContext` contains the request/job ID, absolute deadline, cancellation predicate, and injected `Clock`. `ConnectionVerificationResult` contains only `connectivityStatus`, `reasonCode`, `verifiedAt`, `latencyMs`, and a safe message; it never retains the resolved connection or a raw exception.

Tests prove exact product registration, duplicate rejection, an absolute timeout, cancellation, and a maximum active verification count of `2` even when more records are selected.

- [ ] **Step 2: Write read-only operation tests per product family**

`ResourceScannerConnectionVerifier` must delegate to the existing typed `InfrastructureResourceScannerRegistry`. Extend the existing scanner tests at their current JDBC/Lettuce/HTTP/Aliyun/self-hosted gateway boundaries and assert only:

- MySQL/RDS/PolarDB MySQL: connect, authenticate, `SELECT 1`, close.
- PostgreSQL/PolarDB PostgreSQL: connect, authenticate, `SELECT 1`, close.
- Redis: connect, authenticate, `PING`, close.
- Elasticsearch: safe root/cluster info plus allowlisted index/alias metadata query.
- Kafka: broker, Topic, and Consumer Group metadata query.
- RocketMQ: NameServer/Broker route, Topic, and Consumer Group query.

Assert no adapter exposes methods for DDL, DML, `SET`, `DEL`, scripts, index writes, cluster mutation, message production, Topic/Group create/delete, or resource configuration changes.

- [ ] **Step 3: Write status-separation and reason-code tests**

Parsing success must remain independent from verification. Map only observed outcomes to:

```text
REACHABLE
AUTH_FAILED
PERMISSION_LIMITED
UNREACHABLE
POLICY_BLOCKED
UNSUPPORTED
```

Every non-success includes one safe reason code from the design. Do not include raw driver messages, endpoints with credentials, SQL text beyond the fixed health query, or source configuration.

- [ ] **Step 4: Run tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionVerificationRegistryTest,ResourceScannerConnectionVerifierTest,DatabaseResourceScannerTest,RedisMetadataScannerTest,ElasticsearchResourceScannerTest,KafkaResourceScannerTest,RocketMqResourceScannerTest,InfrastructureResourceLocatorServiceImplTest' test
```

- [ ] **Step 5: Configure hard limits**

Bind safe defaults only:

```yaml
verification:
  max-concurrency: 2
  connect-timeout-seconds: 3
  operation-timeout-seconds: 5
  max-selected-records: 100
```

Validate `max-concurrency` is between `1` and `2`; never allow request input to raise it.

- [ ] **Step 6: Implement verifier adapters and lifecycle safety**

Each job resolves one record inside `resolver.withResolvedConnection`, constructs one validated `InfrastructureSource`, asks `InfrastructureResourceScannerRegistry` for the exact product scanner, executes only the scanner's approved instance/resource verification, returns a safe result DTO, and closes all clients/resources in `finally`. Never submit a resolved connection to another thread after its resolver callback ends and never store one in a future result.

- [ ] **Step 7: Surface the same diagnostic truth in both pages**

Connection center shows parse, network/auth/permission, last verified time, latency, safe reason, and recovery action separately. Resource locator uses verified results to show which environment/instance contains a database/table/index/Topic/Consumer Group and why a candidate could not be confirmed. No UI text may claim “available” from parsing alone.

- [ ] **Step 8: Run verification/resource-locator regression**

```powershell
mvn -q '-Dtest=InfrastructureConnectionVerificationRegistryTest,ResourceScannerConnectionVerifierTest,DatabaseResourceScannerTest,RedisMetadataScannerTest,ElasticsearchResourceScannerTest,KafkaResourceScannerTest,RocketMqResourceScannerTest,InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceLocatorControllerTest' test
cd ..\frontend
node --test tests/connectionCapabilities.test.ts tests/resourceLocatorView.test.ts tests/infrastructureQuery.test.ts
npm run build
git diff --check
```

Expected: all pass; active probes never exceed `2`; no write-capable operation is reachable.

## Task 8: Real Provider Acceptance and Full Browser E2E for the Two Infrastructure Pages

**Files:**

- Create: `docs/superpowers/verification/2026-07-27-infrastructure-developer-workbench.md` as a sanitized browser/real-provider evidence report.
- Do not modify real environment files.

- [ ] **Step 1: Load the required browser and verification skills**

Before browser work, read and follow `browser:control-in-app-browser` for in-app interaction and `superpowers:verification-before-completion` for evidence rules. Use terminal Playwright only for assertions the in-app browser cannot expose reliably.

- [ ] **Step 2: Verify dev runtime health without exposing configuration**

Start or restart backend with the `dev` profile and frontend on strict port `5173`. Confirm:

```text
http://localhost:7788/quotehub/api/app/version
http://localhost:5173/login
```

Do not print the environment or startup arguments if they contain credentials. Use the existing local test account/session; do not place credentials in a tracked test.

- [ ] **Step 3: Run real source discovery safely**

Using the locally configured provider credentials, refresh only registered/allowlisted sources. Record safe counts and reason codes, not addresses or config bodies. Verify environment, provider, Nacos service address presence, Namespace ID/name, Group, and Data ID against the registered source without screenshots of secret-bearing panels.

- [ ] **Step 4: Validate the connection-center product workflow in browser**

Complete these user flows:

1. Filter by environment, Provider, product, access mode, and verification status.
2. Confirm all required columns are readable at desktop and narrow widths.
3. Scroll the table and assert `window.scrollY === 0` while `.ant-table-body` scrolls.
4. Open the details drawer and inspect source coordinates, status reasons, template choices, and audit information.
5. Select current page, select all filtered results, exclude one record, and clear selection.
6. Run preflight and verify each classification count.
7. Generate Spring Boot `2.3.12.RELEASE` Properties output and confirm `bootstrap.properties`, `application-dev.properties`, and `connection-manifest.json`.
8. Confirm a production write/unknown record cannot reveal, copy, or export a secret.
9. Confirm an approved production read-only record requires explicit secondary confirmation.
10. Start refresh/verification, observe stage/source progress, cancel one job, then complete a fresh job.
11. Repeat the two-page layout check with the existing obsidian, frost, ocean, and amber themes; do not modify the global theme presets.

- [ ] **Step 5: Validate real multi-environment resource search in browser**

Search at least one allowed database/table, one Topic, and one Consumer Group that is expected to exist in the configured environments. Confirm the UI identifies environment, provider, instance, parent path or namespace, and verification status. For a no-result query, confirm the page explains whether the catalog is stale, live search is unavailable, the source is unreachable, authentication failed, or the resource truly was not found.

- [ ] **Step 6: Validate low-concurrency real probes**

Run test-environment probes with concurrency capped at `2`. For production, run only safe metadata and explicitly approved read-only queries. Confirm no write API/statement is invoked and every result has parse state, connectivity/auth state, reason code, latency, and timestamp.

- [ ] **Step 7: Validate streamed export and audit receipt**

Download a real permission-scoped ZIP through the browser. Inspect only filenames, safe manifest fields, counts, compatibility markers, and reason codes. Do not print or screenshot generated credential contents. Confirm partial failure leaves a usable ZIP and every show/copy/verify/preflight/export/cancel action has a safe audit receipt.

- [ ] **Step 8: Run full automated regression**

Run from `backend`:

```powershell
mvn -q test
mvn -q -DskipTests compile
```

Run from `frontend`:

```powershell
node --test tests/*.test.ts
npm run build
```

Run from the worktree root:

```powershell
git diff --check
git status --short --branch
git diff --name-only
```

Expected: all automated checks pass, the branch remains `codex/infrastructure-validation`, no unrelated module is newly changed, no secret file is staged, and no merge/commit/push has occurred.

## Final Acceptance Checklist

- [ ] Connection table exposes environment, Provider, Nacos instance/address, Namespace ID/name, Group, Data ID, architecture, access mode, parse state, and real verification state.
- [ ] Safe Nacos coordinates support single and batch copy.
- [ ] Batch selection supports current page, all filtered results, exclusions, frozen filter/snapshot, and explicit clearing.
- [ ] Preflight distinguishes exportable, metadata-only, production confirmation, unsupported format, parse failure, permission denial, and changed snapshot.
- [ ] Spring Boot `2.3.12.RELEASE` defaults to Properties with `bootstrap.properties` and `application-dev.properties`; 2.4+ Config Import keys are not mixed in.
- [ ] Test environments allow permission-scoped credential export; production write/unknown secrets never leave the backend; approved production read-only requires secondary confirmation and revalidation.
- [ ] Refresh emits five incremental stages, supports cancellation, preserves the last successful snapshot, and marks carried-forward source rows stale.
- [ ] Parsing and real connectivity are separate; real probes use only read operations and concurrency never exceeds `2`.
- [ ] ZIP output streams directly, never lands on server disk, and remains usable after per-record failures.
- [ ] Lists, caches, progress, errors, logs, audits, `toString()`, screenshots, and verification reports contain no secrets.
- [ ] The connection center and resource locator pass real Provider-backed browser E2E; unrelated QuoteHub modules remain outside the change set.
