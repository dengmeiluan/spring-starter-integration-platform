import assert from 'node:assert/strict';
import test from 'node:test';
import {
  CONFIG_CENTER_PATH,
  CONNECTIONS_PATH,
  RESOURCE_LOCATOR_PATH,
  goConnectionsFromConfigCenter,
  goResourceLocatorFromConfigCenter,
  goResourceLocatorFromSources,
  parseConnectionUrlQuery,
  postCrossModuleNavToHost,
  serializeResourceQueryForNav,
} from '../src/pages/crossModuleNav.ts';
import { parseLocatorQuery } from '../src/features/resource-locator/resourceLocatorView.ts';

/*
 * 2026-11-21 板块信息打通（W-LINK）：三条新动线 + postMessage 白名单扩列的契约。
 * 与 crossModuleNav.test.ts 同一套验收口径：出口 helper 必须同时满足——
 * URL 走接收端已认的参数约定（c-q / q / source / from）、postMessage 轨过白名单、
 * navigate 兜底轨拿到同一 URL、接收端挂载解析器能完整读回筛选。
 */

function stubWindow(parentOverrides: Record<string, unknown> = {}) {
  const posted: Array<[unknown, unknown]> = [];
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: {
        postMessage: (payload: unknown, origin: unknown) => posted.push([payload, origin]),
        ...parentOverrides,
      },
      self: {},
      location: { origin: 'http://quotehub.innodealing.com' },
    },
    configurable: true,
  });
  return posted;
}

function stubStandaloneWindow() {
  // 独立打开（parent === self）：postMessage 轨短路，只剩 navigate 兜底轨
  Object.defineProperty(globalThis, 'window', {
    value: { parent: null, self: null, location: { origin: 'http://x' } },
    configurable: true,
  });
  globalThis.window.parent = globalThis.window.self = {};
}

test('config-center→connections：c-q 子串 URL + from 返回条，双轨都走', () => {
  const posted = stubWindow();
  const navigated: string[] = [];
  goConnectionsFromConfigCenter('polar_data_conn.properties', (path) => navigated.push(path));
  // 兜底轨：CONNECTIONS_PATH 约定（不再裸 /connections）+ c-q 子串
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith(`${CONNECTIONS_PATH}?`), '目标必须走 CONNECTIONS_PATH 约定');
  const search = navigated[0].split('?')[1] || '';
  assert.equal(new URLSearchParams(search).get('c-q'), 'polar_data_conn.properties');
  // postMessage 轨：path 过 CONNECTIONS 白名单，query 原样透传
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: CONNECTIONS_PATH, query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环：接收端 parseConnectionUrlQuery 完整读回（c-q 与 from 都不丢）
  const parsed = parseConnectionUrlQuery(search);
  assert.equal(parsed.keyword, 'polar_data_conn.properties');
  assert.equal(parsed.from?.path, CONFIG_CENTER_PATH);
  assert.equal(parsed.from?.label, '服务配置');
});

test('config-center→resource-locator：q=dataId 子串 URL + from，接收端 parseLocatorQuery 读回关键词', () => {
  const posted = stubWindow();
  const navigated: string[] = [];
  goResourceLocatorFromConfigCenter('trade_conn.properties', (path) => navigated.push(path));
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith(`${RESOURCE_LOCATOR_PATH}?`), '目标必须是资源中心路径');
  const search = navigated[0].split('?')[1] || '';
  assert.equal(new URLSearchParams(search).get('q'), 'trade_conn.properties');
  assert.equal(new URLSearchParams(search).get('from') != null, true, 'from 返回条必须在 URL 上');
  // postMessage 轨：资源中心原本就在白名单
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: RESOURCE_LOCATOR_PATH, query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环：接收端挂载解析器读回关键词（from 不在筛选白名单、被忽略——自述字段，无害）
  const parsed = parseLocatorQuery(new URLSearchParams(search));
  assert.equal(parsed.keyword, 'trade_conn.properties');
  assert.equal(parsed.matchMode, 'CONTAINS');
});

test('config-center→resource-locator：空 dataId 降级为无 q 跳全量，from 仍在', () => {
  stubStandaloneWindow();
  const navigated: string[] = [];
  goResourceLocatorFromConfigCenter('   ', (path) => navigated.push(path));
  const params = new URLSearchParams(navigated[0].split('?')[1] || '');
  assert.equal(params.get('q'), null, '空 dataId 不该产 q（跳全量而不是空筛）');
  assert.notEqual(params.get('from'), null, 'from 返回条仍在');
});

test('sources→resource-locator：source=sourceId 参数 + from 返回条，接收端读回 sourceIds', () => {
  const posted = stubWindow();
  const navigated: string[] = [];
  // 24 位 hex 的真实形态 sourceId（接收端形状校验 [A-Za-z0-9._-]{1,64} 恰好覆盖）
  goResourceLocatorFromSources('65f0a1b2c3d4e5f60718293a', (path) => navigated.push(path));
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith(`${RESOURCE_LOCATOR_PATH}?`), '目标必须是资源中心路径');
  const search = navigated[0].split('?')[1] || '';
  assert.equal(new URLSearchParams(search).get('source'), '65f0a1b2c3d4e5f60718293a');
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: RESOURCE_LOCATOR_PATH, query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环：接收端 parseLocatorQuery 把 source 参数读回 sourceIds 筛选（链路到接收端消费层）
  const parsed = parseLocatorQuery(new URLSearchParams(search));
  assert.deepEqual(parsed.sourceIds, ['65f0a1b2c3d4e5f60718293a']);
});

test('serializeResourceQueryForNav：sourceIds 经 source 参数序列化（RESOURCE_URL_FIELDS 补列）', () => {
  const search = serializeResourceQueryForNav({
    keyword: 'user',
    sourceIds: ['src-a', 'src-b'],
  });
  const params = new URLSearchParams(search);
  assert.equal(params.get('source'), 'src-a,src-b');
  assert.equal(params.get('q'), 'user');
  // 往返：序列化产物被接收端完整读回
  const parsed = parseLocatorQuery(params);
  assert.deepEqual(parsed.sourceIds, ['src-a', 'src-b']);
});

test('白名单扩列：/config-center、/sources、/mcp 过桥发消息，外站/未知路由仍拒', () => {
  const posted = stubWindow();
  assert.equal(postCrossModuleNavToHost('/config-center?cc-ns=a&cc-group=g&cc-kw=k'), true);
  assert.equal(postCrossModuleNavToHost('/sources?x=1'), true);
  assert.equal(postCrossModuleNavToHost('/mcp?x=1'), true);
  assert.equal(posted.length, 3);
  assert.deepEqual(posted[0][0], {
    type: 'infra-console-nav', path: '/config-center', query: 'cc-ns=a&cc-group=g&cc-kw=k',
  });
  assert.deepEqual((posted[1][0] as { path: string }).path, '/sources');
  assert.deepEqual((posted[2][0] as { path: string }).path, '/mcp');
  // 防任意路由跳转的原始防线不回退
  assert.equal(postCrossModuleNavToHost('/admin/users?x=1'), false);
  assert.equal(postCrossModuleNavToHost('https://evil.example/?x=1'), false);
  assert.equal(posted.length, 3);
});
