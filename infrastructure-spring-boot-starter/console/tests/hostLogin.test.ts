// 会话失效跳宿主登录契约：
// 1) 纯函数：宿主显式配置登录入口 → 拼装 redirect 参数；未配置或非法协议 → null（绝不劫持外部域名）；
// 2) 行为：60s 防抖内只跳一次、会话恢复后防抖位清零；
// 3) 接线：401/WS 1008 共用 markSessionExpired 触发跳转、失效横幅提供手动入口；
// 4) 分工：进入页面时的交接消费/无 token 顶层跳转由 index.html 内联脚本按宿主配置负责（零硬编码域名）。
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

test('登录地址：宿主配置登录入口 → /login?redirect=当前地址（编码）', () => {
  const url = resolveLoginUrlFor(
    'infra.example.com',
    'https://infra.example.com',
    'https://infra.example.com/#/connections?x=1',
    'https://portal.example.com/login',
  );
  assert.equal(
    url,
    `https://portal.example.com/login?redirect=${encodeURIComponent('https://infra.example.com/#/connections?x=1')}`,
  );
  const urlWithQuery = resolveLoginUrlFor(
    'infra.example.com',
    'https://infra.example.com',
    'https://infra.example.com/#/connections',
    'https://portal.example.com/login?tenant=default',
  );
  assert.equal(
    urlWithQuery,
    `https://portal.example.com/login?tenant=default&redirect=${encodeURIComponent('https://infra.example.com/#/connections')}`,
  );
});

test('登录地址：未配置登录入口或非 http(s) 协议 → null（不跳转）', () => {
  assert.equal(resolveLoginUrlFor('localhost', 'http://localhost:8899', 'http://localhost:8899/'), null);
  assert.equal(resolveLoginUrlFor('example.com', 'https://example.com', 'https://example.com/', ''), null);
  assert.equal(resolveLoginUrlFor('example.com', 'https://example.com', 'https://example.com/', 'javascript:alert(1)'), null);
  assert.equal(resolveLoginUrlFor('', '', '', 'https://portal.example.com/login'), null);
});

/** 构造最小 window 替身（node 环境无 DOM；测试文件独占进程，改全局安全）。 */
function installFakeWindow(configuredLoginUrl?: string) {
  const session = new Map<string, string>();
  const replaced: string[] = [];
  const fake = {
    __INFRA_HOST_LOGIN_URL__: configuredLoginUrl,
    location: {
      hostname: 'infra.example.com',
      origin: 'https://infra.example.com',
      href: 'https://infra.example.com/#/connections',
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
  const { session, replaced } = installFakeWindow('https://portal.example.com/login');
  try {
    assert.equal(attemptSessionLoginRedirect(1_000_000), true);
    assert.equal(replaced.length, 1);
    assert.ok(replaced[0].startsWith('https://portal.example.com/login?redirect='));
    assert.equal(attemptSessionLoginRedirect(1_000_000 + 59_000), false);
    assert.equal(replaced.length, 1);
    assert.equal(attemptSessionLoginRedirect(1_000_000 + 61_000), true);
    assert.equal(replaced.length, 2);
    // 会话恢复 → clearLoginRedirectGuard 清防抖位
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

test('分工（单源）：进入页面时的交接消费与无 token 顶层跳转由 index.html 内联脚本按宿主配置负责（零硬编码公司域名）', () => {
  assert.match(indexHtml, /\^infra-auth:\(\.\+\)\$/);
  assert.match(indexHtml, /localStorage\.setItem\(KEY/);
  assert.match(indexHtml, /__INFRA_HOST_LOGIN_URL__/);
  assert.match(indexHtml, /infra-host-login-url/);
  assert.match(indexHtml, /!token && window\.top === window/);
  assert.match(indexHtml, /__INFRA_AUTH_STORAGE_KEY__|infra-console-auth/);
  assert.match(indexHtml, /infra-console-auth/);
});
