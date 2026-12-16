import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import {
  DBX_EXPORT_IP_DENIED_MESSAGE,
  dbxRequirementMessage,
  formatDbxIpDeniedNotice,
  isDbxExportDeniedByIp,
  isDbxScopeBlockedByIp,
  resolveDbxAuthorizationIpAllowed,
  resolveDbxErrorIpAllowed,
} from '../src/api/dbxExportPolicy.ts';
import { stripComments } from './helpers/sourceText.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('DBX 口径 1 纯策略：DBX_EXPORT_IP_DENIED_MESSAGE 明确指向含生产连接的 DBX 导出', () => {
  assert.equal(
    DBX_EXPORT_IP_DENIED_MESSAGE,
    '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用',
  );
});

test('DBX 口径 1 纯策略：ipAllowed=false 仅阻断 scope=all，绝不阻断 scope=non-production', () => {
  assert.equal(isDbxScopeBlockedByIp('all', false), true);
  assert.equal(isDbxScopeBlockedByIp('all', true), false);
  assert.equal(isDbxScopeBlockedByIp('non-production', false), false);
  assert.equal(isDbxScopeBlockedByIp('non-production', true), false);
});

test('DBX 口径 1 纯策略：IP 拒绝提示在 scope=all 时明示可改用「仅测试环境」导出', () => {
  assert.equal(
    formatDbxIpDeniedNotice('all'),
    '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用，可改用「仅测试环境」导出',
  );
  assert.equal(
    formatDbxIpDeniedNotice('all', '来源 IP 不在生产导出白名单中'),
    '来源 IP 不在生产导出白名单中，可改用「仅测试环境」导出',
  );
  assert.equal(
    formatDbxIpDeniedNotice('all', '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用，可改用「仅测试环境」导出'),
    '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用，可改用「仅测试环境」导出',
  );
  // 若 non-production 异常收到 IP 拒绝，不循环建议改用「仅测试环境」
  assert.equal(
    formatDbxIpDeniedNotice('non-production', '来源 IP 受限'),
    '来源 IP 受限',
  );
  assert.equal(
    formatDbxIpDeniedNotice('non-production'),
    DBX_EXPORT_IP_DENIED_MESSAGE,
  );
});

test('DBX 口径 1 纯策略：authorization/403 解析仍精确区分 IP 拒绝与生产导出开关关闭', () => {
  const ipDenied = {
    allowed: false,
    ipAllowed: false,
    reason: 'DBX_EXPORT_IP_DENIED',
    productionExport: {
      enabled: true,
      permission: 'infra:connection:export:production',
      permissionGranted: true,
      ipAllowed: false,
      allowedCidrCount: 5,
      requireSignature: false,
    },
  };
  assert.equal(resolveDbxAuthorizationIpAllowed(ipDenied), false);
  assert.equal(
    dbxRequirementMessage(ipDenied),
    '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用（已配置 5 个允许网段）',
  );
  assert.equal(resolveDbxErrorIpAllowed('DBX_EXPORT_IP_DENIED', true), false);
  assert.equal(isDbxExportDeniedByIp({ code: 'DBX_EXPORT_IP_DENIED' }), true);
});

test('DBX 口径 1 UI 接线：ConnectionListControls 在 dbxExportIpAllowed=false 时仅禁用全部连接，保持仅测试环境可点击', () => {
  const controls = read('../src/features/connections/ConnectionListControls.tsx');
  const allItemAt = controls.indexOf("key: 'dbx-config',");
  const testItemAt = controls.indexOf("key: 'dbx-config-test',");
  assert.ok(allItemAt > 0 && testItemAt > allItemAt, '导出下拉必须包含 dbx-config 与 dbx-config-test 两项');

  const allItemSlice = controls.slice(allItemAt, testItemAt);
  assert.match(allItemSlice, /disabled: !dbxExportIpAllowed,/, '全量（含生产）DBX 导出项必须在 !dbxExportIpAllowed 时禁用');
  assert.match(allItemSlice, /含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用/);
  assert.match(allItemSlice, /DBX 连接配置（全部连接）/);

  const testItemSlice = controls.slice(testItemAt, testItemAt + 220);
  assert.doesNotMatch(
    testItemSlice,
    /disabled:\s*!dbxExportIpAllowed/,
    '仅测试环境 DBX 导出项绝不能因 !dbxExportIpAllowed 而置灰',
  );
  assert.match(testItemSlice, /DBX 连接配置（仅测试环境）/);
});

test('DBX 口径 1 UI 接线：ConnectionsPage 仅按 isDbxScopeBlockedByIp 拦截 scope=all，不拦截 non-production', () => {
  const page = connectionsImplementationSource();
  const fnStart = page.indexOf('const exportDbxConfig = useCallback(');
  assert.ok(fnStart > 0);
  const fnSlice = page.slice(fnStart, fnStart + 2200);

  assert.match(
    fnSlice,
    /if \(isDbxScopeBlockedByIp\(scope, dbxExportIpAllowed\)\)/,
    'exportDbxConfig 必须经 isDbxScopeBlockedByIp(scope, dbxExportIpAllowed) 放行 non-production',
  );
  assert.doesNotMatch(
    fnSlice,
    /if \(!dbxExportIpAllowed\)/,
    'exportDbxConfig 不得无条件按 !dbxExportIpAllowed 拦截 non-production',
  );
  assert.match(fnSlice, /setDbxExportIpAllowed\(false\)/);
  assert.match(fnSlice, /formatDbxIpDeniedNotice\(scope, error\.message\)/);
});
