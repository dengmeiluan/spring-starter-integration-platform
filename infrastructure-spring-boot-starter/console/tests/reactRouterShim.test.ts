import assert from 'node:assert/strict';
import test from 'node:test';

/**
 * shell/reactRouterShim 行为契约（2.0.16 回归锁）：
 * 2.0.15 曾以 useHashNavigate 把跨模块 URL 的 query 关进 hash（#/connections?env=qa），
 * 页面挂载读 window.location.search 落空、壳 ROUTES 键不匹配——筛选全丢。
 * 本测试锁住 shim 的正确语义：path → 壳 hash，query → 真实 search。
 */

interface HistoryCall {
  method: 'pushState' | 'replaceState' | 'go';
  url: string | number | null;
}

function installFakeWindow() {
  const historyCalls: HistoryCall[] = [];
  const dispatched: string[] = [];
  const history = {
    pushState: (_data: unknown, _unused: string, url: string) => {
      historyCalls.push({ method: 'pushState', url });
    },
    replaceState: (_data: unknown, _unused: string, url: string) => {
      historyCalls.push({ method: 'replaceState', url });
    },
    go: (delta: number) => {
      historyCalls.push({ method: 'go', url: delta });
    },
  };
  const fakeWindow = {
    location: {
      pathname: '/quotehub/infrastructure-console/index.html',
      search: '',
      hash: '#/resource-locator',
    },
    history,
    dispatchEvent: (event: { type: string }) => {
      dispatched.push(event.type);
      return true;
    },
  };
  (globalThis as Record<string, unknown>).window = fakeWindow;
  (globalThis as Record<string, unknown>).HashChangeEvent =
    class HashChangeEvent extends Event {
      constructor(type: string) {
        super(type);
      }
    };
  return { historyCalls, dispatched, fakeWindow };
}

test('shim navigate 落真实 search + 壳 hash，并派发 hashchange', async () => {
  const { historyCalls, dispatched } = installFakeWindow();
  const shim = await import('../src/shell/reactRouterShim.ts');
  const navigate = shim.useNavigate();

  navigate('/infrastructure/connections?env=qa&keyword=order');

  assert.equal(historyCalls.length, 1);
  assert.equal(historyCalls[0].method, 'pushState');
  const url = historyCalls[0].url as string;
  // query 必须在 # 之前（真实 search），hash 只含壳路由键
  assert.ok(url.includes('?env=qa&keyword=order#/connections'), `query 应落 search: ${url}`);
  assert.ok(url.endsWith('#/connections'), `hash 应为壳路由键: ${url}`);
  assert.ok(url.startsWith('/quotehub/infrastructure-console/index.html'));
  assert.deepEqual(dispatched, ['hashchange']);
});

test('shim navigate 无 query 时纯 hash 切换', async () => {
  const { historyCalls, dispatched } = installFakeWindow();
  const shim = await import('../src/shell/reactRouterShim.ts');
  const navigate = shim.useNavigate();

  navigate('/infrastructure/connections');

  assert.equal(historyCalls[0].method, 'pushState');
  assert.equal(historyCalls[0].url, '/quotehub/infrastructure-console/index.html#/connections');
  assert.deepEqual(dispatched, ['hashchange']);
});

test('shim navigate replace 与数字回退语义', async () => {
  const { historyCalls } = installFakeWindow();
  const shim = await import('../src/shell/reactRouterShim.ts');
  const navigate = shim.useNavigate();

  navigate('/infrastructure/resource-locator?keyword=act', { replace: true });
  navigate(-1);

  assert.equal(historyCalls[0].method, 'replaceState');
  assert.equal(
    historyCalls[0].url,
    '/quotehub/infrastructure-console/index.html?keyword=act#/resource-locator',
  );
  assert.deepEqual(historyCalls[1], { method: 'go', url: -1 });
});

test('preserveHash：无 hash 目标附加当前壳 hash，含 hash 或空 hash 透传', async () => {
  const { preserveHash } = await import('../src/shell/reactRouterShim.ts');
  assert.equal(preserveHash('/index.html?a=1', '#/connections'), '/index.html?a=1#/connections');
  assert.equal(preserveHash('/index.html?a=1#/resource-locator', '#/connections'), '/index.html?a=1#/resource-locator');
  assert.equal(preserveHash('/index.html?a=1', ''), '/index.html?a=1');
});
