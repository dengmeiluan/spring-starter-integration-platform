import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const source = readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
);

test('preflight and export use backend templateKeys instead of the removed formats field', () => {
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*templateKeys:/);
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*deduplicationMode:/);
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*preferredProvider/);
  assert.match(source, /interface InfrastructureExportRequest[\s\S]*confirmationToken/);
  assert.doesNotMatch(source, /interface InfrastructureConnectionPreflightRequest[\s\S]{0,240}formats:/);
});

test('preflight returns unique-infrastructure counts for a transparent deduplication preview', () => {
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*inputReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*candidateReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*uniqueConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*duplicateReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*providerExcludedReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*preferredProviderConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*fallbackProviderConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*providerSelectionMode:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*sourceReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*compatibleTemplateCount:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*skippedTemplateCount:/);
});

test('infrastructure export uses a blob response and returns the safe audit receipt header', () => {
  assert.match(source, /function downloadInfrastructureExport/);
  assert.match(source, /responseType:\s*'blob'/);
  assert.match(source, /x-infrastructure-audit-receipt/i);
  assert.match(source, /filename/);
});

test('verification history returns explicit audit availability instead of an ambiguous array', () => {
  assert.match(source, /interface InfrastructureVerificationHistoryResultVO/);
  assert.match(source, /status:\s*'AVAILABLE'\s*\|\s*'NOT_CONFIGURED'\s*\|\s*'STORAGE_UNAVAILABLE'\s*\|\s*'DISABLED'/);
  assert.match(source, /function getInfrastructureVerificationHistory/);
  assert.match(source, /verification-history/);
});

test('parse failures expose safe parser diagnostics without configuration values', () => {
  assert.match(source, /interface InfrastructureConnectionVO[\s\S]*parserType:\s*string\s*\|\s*null/);
  assert.match(source, /interface InfrastructureConnectionVO[\s\S]*observedFieldNames:\s*string\[\]/);
});

test('table metadata contract exposes ordered safe structure fields only', () => {
  assert.match(source, /interface InfrastructureResourceStructureVariantVO/);
  assert.match(source, /interface InfrastructureTableColumnVO/);
  assert.match(source, /interface InfrastructureTableIndexVO/);
  assert.match(source, /interface InfrastructureTableMetadataVO/);
  assert.match(source, /function getInfrastructureTableMetadata/);
  assert.match(source, /table-metadata/);
  assert.match(source, /encodeURIComponent\(resourceKey\)/);
  assert.match(source, /params:\s*\{\s*structureVariantId\s*\}/);

  const start = source.indexOf('export interface InfrastructureTableColumnVO');
  const end = source.indexOf('export interface InfrastructureResourceVerifyRequest');
  assert.ok(start >= 0 && end > start);
  const metadataContract = source.slice(start, end).toLowerCase();
  for (const forbidden of [
    'default:', 'ddl:', 'expression:',
    'endpoint:', 'username:', 'password:',
  ]) {
    assert.equal(metadataContract.includes(forbidden), false, forbidden);
  }
  // Operator-authored comments are the one free-form field we do surface; the backend
  // drops credential-shaped text before it reaches this contract.
  assert.match(
    source,
    /interface InfrastructureTableColumnVO[\s\S]*?comment: string \| null;/,
  );
  assert.match(
    source,
    /interface InfrastructureTableMetadataVO[\s\S]*?tableComment: string \| null;/,
  );
});

test('resource queries send structure status to the server for global pagination', () => {
  assert.match(
    source,
    /interface InfrastructureResourceQuery[\s\S]*structureStatuses\?:\s*InfrastructureStructureStatus\[\]/,
  );
});

test('redis key probe posts a single key to the scoped probe endpoint', () => {
  // 后端真实契约（RedisKeyProbeResultVO）：单 key 精确探活（EXISTS/TYPE/TTL），
  // 请求体字段为 key，响应携带 outcome/type/ttlSeconds/message；KEYS/SCAN 枚举
  // 被后端安全守卫禁止，前端契约同样不得出现模式扫描语义。
  assert.match(source, /redis-key\/probe/);
  assert.match(source, /function probeRedisKey/);
  assert.match(source, /encodeURIComponent\(connectionId\)/);
  assert.match(source, /interface RedisKeyProbeResult[\s\S]*outcome:/);
  assert.match(source, /interface RedisKeyProbeResult[\s\S]*ttlSeconds:/);
  assert.doesNotMatch(source, /keyPattern/);
});

test('resource suggest and catalog stats wrap the locator endpoints', () => {
  // 与后端 InfrastructureResourceSuggestVO / InfrastructureCatalogStatsVO 对齐：
  // 建议项携带类型与成员数供搜索框下拉渲染；目录统计驱动 Hero 空态的实时数字。
  // 两个端点都是只读 GET 且可静默降级（调用方自行 catch），不走全局错误提示。
  assert.match(source, /interface ResourceSuggestItem[\s\S]*resourceName: string/);
  assert.match(source, /interface ResourceSuggestItem[\s\S]*resourceType: string/);
  assert.match(source, /interface ResourceSuggestItem[\s\S]*memberCount: number/);
  assert.match(source, /interface CatalogStats[\s\S]*logicalCount: number/);
  assert.match(source, /interface CatalogStats[\s\S]*physicalCount: number/);
  assert.match(source, /interface CatalogStats[\s\S]*typeCounts: Array<\{ resourceType: string; logicalCount: number \}>/);
  assert.match(source, /function suggestResources/);
  assert.match(source, /\/infrastructure\/resource-locator\/suggest/);
  assert.match(source, /params: \{ keyword, limit \}/);
  assert.match(source, /function getCatalogStats/);
  assert.match(source, /\/infrastructure\/resource-locator\/catalog-stats/);
});

test('fetchResourceSuggestions passes an abort signal for the shared SearchBox (Task 14)', () => {
  // SearchBox 的建议请求自带 AbortController（buildSuggestionFetcher 取消前序）：
  // api 层必须把 signal 透传给 axios，limit 钉 8（后端 MAX_SUGGEST_LIMIT=20 内的安全载荷）。
  assert.match(
    source,
    /export function fetchResourceSuggestions\(\s*keyword: string,\s*signal: AbortSignal,\s*\) \{[\s\S]*?suggestResources\(keyword, 8, signal\)/,
  );
  assert.match(
    source,
    /export function suggestResources\(\s*keyword: string,\s*limit = 8,\s*signal\?: AbortSignal,\s*\)/,
  );
  assert.match(source, /signal,/);
});

test('a non-zip export response is rejected instead of being saved as a fake archive', () => {
  // GlobalExceptionHandler maps BizException to Result.fail(400, ...) but leaves the HTTP
  // status at 200. Measured against the running backend: an export with a stale
  // snapshotVersion answers 200 + application/json + {"code":400,"message":"SNAPSHOT_CHANGED"},
  // which axios resolves happily, so the JSON body used to be downloaded as a .zip.
  assert.match(source, /class InfrastructureExportError/);
  assert.match(source, /content-type/);
  assert.match(source, /includes\('zip'\)/);
  assert.match(source, /throw new InfrastructureExportError/);
});
