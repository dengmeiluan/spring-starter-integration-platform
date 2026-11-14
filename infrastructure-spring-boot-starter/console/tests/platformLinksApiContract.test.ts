import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const api = readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
);
const view = readFileSync(
  new URL('../src/pages/platformLinksView.ts', import.meta.url),
  'utf8',
);

test('platform link api wraps the six backend endpoints with suppressed global errors', () => {
  assert.match(api, /export function listPlatformLinks\(\)/);
  assert.match(api, /export function createPlatformLink\(/);
  assert.match(api, /export function updatePlatformLink\(/);
  assert.match(api, /export function deletePlatformLink\(/);
  assert.match(api, /export function revealPlatformLinkSecret\(/);
  assert.match(api, /export function copyPlatformLinkSecret\(/);
  assert.match(api, /\/infrastructure\/platform-links/);
  // URL 断言锚定到函数体切片：防止与 connections 域同名字符串兜底匹配（元验证盲区）
  const revealSection = api.slice(
    api.indexOf('export function revealPlatformLinkSecret'),
    api.indexOf('export function copyPlatformLinkSecret'),
  );
  const copySection = api.slice(api.indexOf('export function copyPlatformLinkSecret'));
  assert.match(revealSection, /\/secret\/reveal/);
  assert.match(copySection, /\/secret\/copy/);
  assert.equal(copySection.includes('/secret/reveal'), false, 'copy 端点不得指向 reveal');
  // 六个函数全部 suppressGlobalError：页面自渲染归因错误态，不打全局提示
  const section = api.slice(api.indexOf('InfrastructurePlatformLinkVO'));
  const suppressed = section.match(/suppressGlobalError:\s*true/g) || [];
  assert.ok(suppressed.length >= 6, `期望 >=6 处 suppressGlobalError，实际 ${suppressed.length}`);
});

test('list VO structurally has no secret field (防泄漏契约)', () => {
  const start = api.indexOf('export interface InfrastructurePlatformLinkVO');
  const end = api.indexOf('export interface InfrastructurePlatformLinkSavePayload');
  assert.ok(start >= 0 && end > start, '两个 interface 都应存在且 VO 在前');
  const contract = api.slice(start, end).toLowerCase();
  assert.equal(contract.includes('secretcipher'), false, 'VO 不得含 secretCipher 字段');
  assert.equal(contract.includes('password'), false, 'VO 不得含 password 字段');
  assert.match(api, /interface InfrastructurePlatformLinkVO[\s\S]*hasSecret: boolean/);
});

test('error text mapping covers every user-reachable platform link code', () => {
  assert.match(view, /PLATFORM_LINK_NOT_FOUND/);
  assert.match(view, /PLATFORM_LINK_NO_SECRET/);
  assert.match(view, /PLATFORM_LINK_SECRET_NOT_CONFIGURED/);
  assert.match(view, /PLATFORM_LINK_INVALID_URL/);
  assert.match(view, /INVALID_REQUEST/);
  assert.match(view, /infrastructure\.platform-link\.secret-key/);
  assert.match(view, /export function platformLinkErrorText/);
});
