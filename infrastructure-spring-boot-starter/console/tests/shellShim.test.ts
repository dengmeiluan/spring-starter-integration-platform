import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import {
  installHashPreservingHistory,
  preserveHash,
} from '../src/shell/reactRouterShim.ts';

const shimSource = readFileSync(
  new URL('../src/shell/reactRouterShim.ts', import.meta.url),
  'utf8',
);

// I-1 契约锚点：迁入页面以 BrowserRouter 语义 replaceState(pathname?query) 回写筛选，
// 目标 URL 不含 #，会把壳 hash 路由（#/connections）从地址栏抹掉。壳层 shim 必须在
// 模块加载时幂等包装 history.pushState/replaceState：目标 URL 无 # 且当前有 hash 时
// 补回当前 hash；已含 #（shim 自身 navigate 写入的 URL）时透传，不得二次加工。
test('shim installs a hash-preserving wrapper over history methods at module load', () => {
  assert.match(shimSource, /installHashPreservingHistory\(window\.history/);
  assert.match(shimSource, /'pushState'/);
  assert.match(shimSource, /'replaceState'/);
  // 语义锚点：附加前先判目标已含 # 即跳过。
  assert.match(shimSource, /includes\('#'\)/);
});

test('preserveHash appends the current shell hash when the target URL has none', () => {
  assert.equal(
    preserveHash('/quotehub/infrastructure-console/?env=qa', '#/connections'),
    '/quotehub/infrastructure-console/?env=qa#/connections',
  );
  assert.equal(
    preserveHash('/quotehub/infrastructure-console/', '#/connections'),
    '/quotehub/infrastructure-console/#/connections',
  );
});

test('preserveHash never rewrites a URL that already carries a hash', () => {
  const url = '/quotehub/infrastructure-console/?env=qa#/connections';
  assert.equal(preserveHash(url, '#/resource-locator'), url);
});

test('preserveHash is a no-op when the shell has no hash', () => {
  assert.equal(preserveHash('/quotehub/?env=qa', ''), '/quotehub/?env=qa');
});

test('installHashPreservingHistory is idempotent and preserves the hash through the wrapper', () => {
  const calls: Array<string | URL | null | undefined> = [];
  const fakeHistory = {
    pushState(_data: unknown, _unused: string, url?: string | URL | null) {
      calls.push(url);
    },
    replaceState(_data: unknown, _unused: string, url?: string | URL | null) {
      calls.push(url);
    },
  };
  installHashPreservingHistory(fakeHistory, () => '#/connections');
  const wrappedPushState = fakeHistory.pushState;
  const wrappedReplaceState = fakeHistory.replaceState;
  // 重复安装（HMR/重复 import 导致模块重复加载）不得叠加包装。
  installHashPreservingHistory(fakeHistory, () => '#/connections');
  assert.equal(fakeHistory.pushState, wrappedPushState);
  assert.equal(fakeHistory.replaceState, wrappedReplaceState);

  // 页面筛选回写：无 # 的目标 URL 补回当前 hash。
  fakeHistory.replaceState(null, '', '/quotehub/infrastructure-console/?env=qa');
  // shim navigate：目标 URL 已含 #，原样透传不二次加工。
  fakeHistory.pushState(null, '', '/quotehub/infrastructure-console/?env=qa#/connections');
  assert.deepEqual(calls, [
    '/quotehub/infrastructure-console/?env=qa#/connections',
    '/quotehub/infrastructure-console/?env=qa#/connections',
  ]);
});
