import assert from 'node:assert/strict';
import test from 'node:test';
import {
  CONFIG_CENTER_PATH,
  CONNECTIONS_PATH,
  PLATFORM_LINKS_NAV_PATH,
  PLATFORM_LINKS_PATH,
  RESOURCE_LOCATOR_PATH,
  buildPlatformLinksUrl,
  goConnectionsFromConfigCenter,
  goResourceLocatorFromConfigCenter,
  goResourceLocatorFromPlatformLinks,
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

/*
 * 2026-11-21 波10 R187/R188（W-F4 板块打通）：平台链接出线第三口 + 入线成环。
 * 与上组同一套验收：env 归一走 resourceQueryFromConnection 既有口径、postMessage 轨
 * 过白名单（白名单字面量已收编 PLATFORM_LINKS_NAV_PATH）、navigate 兜底轨同一 URL、
 * 接收端 parseLocatorQuery / PlatformLinksPage 的 ?env= 消费各自闭环。
 */

test('platform-links→resource-locator（R188 第三口）：env 归一 prd→prod + from 返回条，双轨都走', () => {
  const posted = stubWindow();
  const navigated: string[] = [];
  goResourceLocatorFromPlatformLinks('prd', (path) => navigated.push(path));
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith(`${RESOURCE_LOCATOR_PATH}?`), '目标必须是资源中心路径');
  const search = navigated[0].split('?')[1] || '';
  // 归一口径与 resourceQueryFromConnection 相同：连接/平台侧 prd/production 变体 → 资源目录 prod
  assert.equal(new URLSearchParams(search).get('env'), 'prod', 'prd 必须归一成资源目录值域的 prod');
  assert.ok(!new URLSearchParams(search).get('q'), '平台链接没有资源名词汇，不得带 q（空筛比全量更糟）');
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: RESOURCE_LOCATOR_PATH, query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环①：资源页挂载解析器读回 env 筛选
  const parsed = parseLocatorQuery(new URLSearchParams(search));
  assert.deepEqual(parsed.environments, ['prod']);
  // 闭环②：from 返回条指向平台链接页（资源中心来源条 B3 已接线，labelOfFrom 钉「来自平台链接」）
  const from = JSON.parse(new URLSearchParams(search).get('from') || '{}');
  assert.equal(from.path, PLATFORM_LINKS_PATH);
});

test('platform-links→resource-locator：空环境降级为无 env 跳全量，from 返回条仍在', () => {
  stubStandaloneWindow();
  const navigated: string[] = [];
  goResourceLocatorFromPlatformLinks('   ', (path) => navigated.push(path));
  const params = new URLSearchParams(navigated[0].split('?')[1] || '');
  assert.equal(params.get('env'), null, '空环境不该带 env（跳全量而不是空筛）');
  assert.notEqual(params.get('from'), null, 'from 返回条仍在（config-center 空值判例同款）');
});

test('buildPlatformLinksUrl（R188 入线）：?env= 深链形态 + 空值降级 + 白名单收编', () => {
  // env 原样透传不归一：跳转方带的就是平台链接登记原值，全等比对必然命中
  assert.equal(buildPlatformLinksUrl('uat'), `${PLATFORM_LINKS_NAV_PATH}?env=uat`);
  assert.equal(buildPlatformLinksUrl(' 生产环境 '), `${PLATFORM_LINKS_NAV_PATH}?env=${encodeURIComponent('生产环境')}`);
  assert.equal(buildPlatformLinksUrl(null), PLATFORM_LINKS_NAV_PATH, '空环境降级裸路径');
  assert.equal(buildPlatformLinksUrl('  '), PLATFORM_LINKS_NAV_PATH);
  // 白名单收编：构造器产物的 path 必须过 postCrossModuleNavToHost（IAB 内 query 不丢的前提）
  const posted = stubWindow();
  assert.equal(postCrossModuleNavToHost(buildPlatformLinksUrl('uat')), true);
  const payload = posted[0][0] as { type: string; path: string; query: string };
  assert.equal(payload.type, 'infra-console-nav');
  assert.equal(payload.path, PLATFORM_LINKS_NAV_PATH);
  assert.equal(payload.query, 'env=uat');
});
