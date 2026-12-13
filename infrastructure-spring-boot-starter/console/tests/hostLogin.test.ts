// 2026-12-03 会话失效跳门户登录契约：
// 1) 纯函数：域名 → 登录地址（infra 独立域名去 quotehub；不可识别宿主不跳）；
// 2) 行为：60s 防抖内只跳一次、会话恢复后防抖位清零；
// 3) 接线：401/WS 1008 共用 markSessionExpired 触发跳转、失效横幅提供手动入口；
// 4) 分工：进入页面时的交接消费/无 token 跳转仍由 index.html 内联脚本负责（单源）。
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  attemptSessionLoginRedirect,
  clearLoginRedirectGuard,
  resolveLoginUrlFor,
} from '../src/utils/hostLogin.ts';
import { stripComments } from './helpers/sourceText.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const authStore = read('../src/store/auth.ts');
const notice = read('../src/components/SessionExpiredNotice.tsx');
const indexHtml = read('../index.html');

test('登录地址：infra 独立域名 → quotehub /login?redirect=当前地址（编码）', () => {
  const url = resolveLoginUrlFor(
    'infra.innodealing.com',
    'https://infra.innodealing.com',
    'https://infra.innodealing.com/#/connections?x=1',
  );
  assert.equal(
    url,
    `https://quotehub.innodealing.com/login?redirect=${encodeURIComponent('https://infra.innodealing.com/#/connections?x=1')}`,
  );
});

test('登录地址：quotehub 本体/其他 innodealing 子域 → 同源 /login；未知宿主 → null（不跳）', () => {
  assert.equal(
    resolveLoginUrlFor('quotehub.innodealing.com', 'https://quotehub.innodealing.com', 'https://quotehub.innodealing.com/quotehub/infra/console/index.html'),
    `https://quotehub.innodealing.com/login?redirect=${encodeURIComponent('https://quotehub.innodealing.com/quotehub/infra/console/index.html')}`,
  );
  assert.equal(resolveLoginUrlFor('localhost', 'http://localhost:8899', 'http://localhost:8899/'), null);
  assert.equal(resolveLoginUrlFor('example.com', 'https://example.com', 'https://example.com/'), null);
  assert.equal(resolveLoginUrlFor('', '', ''), null);
});

/** 构造最小 window 替身（node 环境无 DOM；测试文件独占进程，改全局安全）。 */
function installFakeWindow() {
  const session = new Map<string, string>();
  const replaced: string[] = [];
  const fake = {
    location: {
      hostname: 'infra.innodealing.com',
      origin: 'https://infra.innodealing.com',
      href: 'https://infra.innodealing.com/#/connections',
      replace: (url: string) => { replaced.push(url); },
    },
    sessionStorage: {
      getItem: (key: string) => (session.has(key) ? session.get(key)! : null),
      setItem: (key: string, value: string) => { session.set(key, value); },
      removeItem: (key: string) => { session.delete(key); },
    },
    top: null as unknown,
  };
  (fake as { top: unknown }).top = fake;
  (globalThis as { window?: unknown }).window = fake;
  return { session, replaced };
}

test('跳转防抖：60s 内只跳一次；跨过 60s 可再跳；会话恢复后防抖位清零', () => {
  const { session, replaced } = installFakeWindow();
  try {
    assert.equal(attemptSessionLoginRedirect(1_000_000), true);
    assert.equal(replaced.length, 1);
    assert.ok(replaced[0].startsWith('https://quotehub.innodealing.com/login?redirect='));
    assert.equal(attemptSessionLoginRedirect(1_000_000 + 59_000), false);
    assert.equal(replaced.length, 1);
    assert.equal(attemptSessionLoginRedirect(1_000_000 + 61_000), true);
    assert.equal(replaced.length, 2);
    // 会话恢复 → clearLoginRedirectGuard 清防抖位（applySessionPermissions 接线在下方源码契约覆盖）
    clearLoginRedirectGuard();
    assert.equal(session.has('infra-login-redirect-at'), false);
    assert.equal(attemptSessionLoginRedirect(1_000_061 + 1_000), true);
    assert.equal(replaced.length, 3);
  } finally {
    delete (globalThis as { window?: unknown }).window;
  }
});

test('接线：失效跳转挂在 markSessionExpired 统一动作上，恢复清防抖位', () => {
  assert.match(authStore, /markSessionExpired: \(\) => \{[\s\S]{0,600}?attemptSessionLoginRedirect\(\);/);
  assert.match(authStore, /applySessionPermissions: \(permissions\) => \{[\s\S]{0,600}?clearLoginRedirectGuard\(\);/);
});

test('接线：失效横幅提供「去登录」手动入口且不得出现重试类死胡同', () => {
  assert.match(notice, /resolveLoginUrl\(window\.location\.href\)/);
  assert.match(notice, /去登录/);
  assert.doesNotMatch(notice, /重试|重新加载/);
});

test('分工（单源）：进入页面时的交接消费与无 token 顶层跳转仍由 index.html 内联脚本负责（仅限 innodealing 域，开源宿主与演示站不劫持）', () => {
  assert.match(indexHtml, /\^quotehub-auth:\(\.\+\)\$/);
  assert.match(indexHtml, /localStorage\.setItem\(KEY/);
  assert.match(indexHtml, /!token && window\.top === window/);
  assert.match(indexHtml, /\.innodealing\.com/);
  assert.match(indexHtml, /login\?redirect=/);
});
