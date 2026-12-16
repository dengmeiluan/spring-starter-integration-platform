import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 生产导出授权契约（2026-11-24 用户点名：超管 + 同网段 + RSA + OAuth）。
 *
 * <p>安全能力的退化方式通常不是「删掉整段」，而是删掉链中的一环：
 * 少传 header（token 白拿）、少查 status（缺哪层说不清）、把仅测试域入口做成默认
 * （用户以为拿到了全量）。这里逐环钉住，任何一环被拿掉都红。
 */
const api = stripComments(readFileSync(new URL('../src/api/infrastructure.ts', import.meta.url), 'utf8'));
const page = stripComments(connectionsImplementationSource());
const menu = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionListControls.tsx', import.meta.url), 'utf8'));

test('OAuth 链逐环在场：status → authorize → token → 带 token 重试', () => {
  assert.match(api, /fetchDbxExportAuthorization/);
  assert.match(api, /authorizeDbxExport\(\);[\s\S]{0,400}exchangeDbxExportToken\(code\);/);
  assert.match(api, /downloadDbxConfig\(signal, \{ exportToken: token \}\)/);
  // token 必须真的进请求头（只存在变量里 = 白授权）
  assert.match(api, /X-Infra-Export-Token/);
});

test('拒绝路径可行动：403 解析出原因码 + 逐条要求 + 仅测试域出口', () => {
  assert.match(api, /class DbxExportDeniedError/);
  assert.match(api, /dbxRequirementMessage/);
  assert.match(api, /permissionGranted/);
  assert.match(api, /ipAllowed/);
  assert.match(api, /requireSignature/);
  assert.match(menu, /DBX 连接配置（仅测试环境）/);
  assert.match(page, /error instanceof DbxExportDeniedError/);
});

test('仅测试域导出是显式降级，不是默认值', () => {
  // 默认全量；non-production 必须由调用方显式传
  assert.match(api, /options: \{ exportToken\?: string; scope\?: 'all' \| 'non-production' \} = \{\}/);
  assert.match(page, /downloadDbxConfig\(undefined, \{ scope: 'non-production' \}\)/);
  assert.match(page, /downloadDbxConfigAuthorized\(\)/);
});

test('生产行授权失败不伪装成导出成功（下载动作在成功分支内）', () => {
  const successIdx = page.indexOf('const result = scope ===');
  // 2026-12-02 落盘单源：页面不直接 createObjectURL，下载走 saveBlob(result.filename, result.blob)。
  const downloadIdx = page.indexOf('saveBlob(result.filename, result.blob)');
  const catchIdx = page.indexOf('} catch (error) {', successIdx);
  assert.ok(successIdx >= 0 && downloadIdx > successIdx, '下载应发生在拿到结果之后');
  assert.ok(catchIdx > downloadIdx, '拒绝/失败不得走到下载分支');
});
