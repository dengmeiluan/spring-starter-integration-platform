import assert from 'node:assert/strict';
import test from 'node:test';
import type {
  InfrastructureConnectionQuery,
  InfrastructureResourceGroupVO,
  InfrastructureResourceLocationVO,
} from '../src/api/infrastructure.ts';
import {
  buildConnectionToResourceUrl,
  buildConnectionUrlQuery,
  buildResourceToConnectionUrl,
  connectionQueryFromResourceGroup,
  connectionQueryFromResourceLocation,
  parseConnectionUrlQuery,
  RESOURCE_LOCATOR_PATH,
  resourceQueryFromConnection,
  serializeResourceQueryForNav,
} from '../src/pages/crossModuleNav.ts';
import {
  DEFAULT_PAGE_SIZE,
  locatorReturnPath,
  parseLocatorQuery,
} from '../src/features/resource-locator/resourceLocatorView.ts';

function location(overrides: Partial<InfrastructureResourceLocationVO> = {}): InfrastructureResourceLocationVO {
  return {
    resourceKey: 'res:prd:mysql:inst:user',
    physicalResourceName: 'inst_user',
    logicalResourceName: 'user',
    structureVariantId: 'abcdef123456',
    shardPattern: 'PHYSICAL_ONLY',
    environment: 'qa',
    providerType: 'MYSQL',
    productType: 'MYSQL',
    registrationAlias: 'reg-q4',
    regionId: 'hz',
    instanceId: 'inst-001',
    instanceName: 'q4-mysql-01',
    parentPath: 'q4',
    namespaceId: null,
    namespace: null,
    group: 'group-a',
    dataId: 'inst_user.properties',
    safeAttributes: {},
    lastVerifiedAt: null,
    ...overrides,
  };
}

test('builds a connection URL query with the c-prefixed contract stable fields', () => {
  const query: InfrastructureConnectionQuery = {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL'],
    instanceNotSupported: undefined,
    keyword: 'user',
  } as unknown as InfrastructureConnectionQuery;

  const search = buildConnectionUrlQuery(query);
  const params = new URLSearchParams(search);
  assert.equal(params.get('env'), 'qa,uat');
  assert.equal(params.get('product'), 'MYSQL');
  assert.equal(params.get('c-q'), 'user');
});

test('derives a connection query from a resource location with dedupe and cap', () => {
  const query = connectionQueryFromResourceLocation(location());
  assert.deepEqual(query.environments, ['qa']);
  assert.deepEqual(query.productTypes, ['MYSQL']);
  // 1.0.14：provider 不跨域透传（目录 NACOS ≠ 连接 TENCENT_MSE，带上全灭）
  assert.equal(query.providerTypes, undefined);
  assert.deepEqual(query.instances, ['q4-mysql-01']);
  // 1.0.14：keyword 优先取 dataId——连接中心按名称/Data ID 检索，连接配置名即 dataId；
  // 物理表名（inst_user）命不中连接配置
  assert.equal(query.keyword, 'inst_user.properties');
});

test('location-to-connection query falls back to physical name without dataId (1.0.14)', () => {
  const query = connectionQueryFromResourceLocation(location({ dataId: null }));
  assert.equal(query.keyword, 'inst_user');
});

test('resource-to-connection URL carries the derived filters', () => {
  const url = buildResourceToConnectionUrl(location());
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.equal(params.get('env'), 'qa');
  assert.equal(params.get('product'), 'MYSQL');
  assert.equal(params.get('instance'), 'q4-mysql-01');
  assert.equal(params.get('c-q'), 'inst_user.properties');
  assert.ok(url.startsWith('/infrastructure/connections?'));
});

test('resource group to connection URL carries only product and environment context', () => {
  const group: InfrastructureResourceGroupVO = {
    resourceKey: 'res:table:orders',
    resourceName: 'orders_00',
    logicalResourceName: 'orders',
    productType: 'MYSQL',
    resourceType: 'TABLE',
    environments: ['qa', 'uat'],
    instanceCount: 2,
    physicalResourceCount: 32,
    structureVariantCount: 1,
    structureStatus: 'CONSISTENT',
    shardPatterns: ['NUMERIC_SLOT'],
    databaseCount: 1,
    parentPaths: ['dev_mgd'],
    catalogStatus: 'ACTIVE',
    lastSeenAt: null,
  };

  // 逻辑资源不带实例/物理名关键词：分片表的物理名命中不了连接配置名，只留产品 + 环境
  assert.deepEqual(connectionQueryFromResourceGroup(group), {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL'],
  });
  const url = buildResourceToConnectionUrl(group);
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.equal(params.get('product'), 'MYSQL');
  assert.equal(params.get('env'), 'qa,uat');
  assert.equal(params.get('c-q'), null);
  assert.equal(params.get('instance'), null);
  assert.ok(url.startsWith('/infrastructure/connections?'));
});

test('parseConnectionUrlQuery round trips through buildConnectionUrlQuery', () => {
  const source: InfrastructureConnectionQuery = {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL', 'POSTGRESQL'],
    groups: ['group-a'],
    keyword: 'inst_user',
  };
  const parsed = parseConnectionUrlQuery(buildConnectionUrlQuery(source));
  assert.deepEqual(parsed, {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL', 'POSTGRESQL'],
    groups: ['group-a'],
    keyword: 'inst_user',
  });
});

test('round trips a fully populated connection query through the URL contract', () => {
  const source: InfrastructureConnectionQuery = {
    regions: ['hz'],
    instances: ['q4-mysql-01'],
    namespaces: ['ns1'],
    groups: ['group-a'],
    categories: ['DATABASE'],
    productTypes: ['MYSQL'],
    environments: ['qa'],
    providerTypes: ['MYSQL'],
    parseStatuses: ['SUCCESS'],
    connectivityStatuses: ['REACHABLE'],
    exportFormats: ['CLIENT_PROPERTIES'],
    keyword: 'user',
  };
  assert.deepEqual(parseConnectionUrlQuery(buildConnectionUrlQuery(source)), source);
});

test('round trips credential and architecture filters through the URL contract', () => {
  // 2.0.0 服务端分页新增下推的 credentialStatuses/architectureTypes 两维也必须经 URL
  // 序列化/解析往返不丢。值取投影列原值（如 EXPIRED/STANDALONE，后端不校验枚举，
  // 前端联合类型不含 STANDALONE 故整体 cast）；URL 契约只管字符串往返。
  const source = {
    credentialStatuses: ['EXPIRED'],
    architectureTypes: ['STANDALONE'],
  } as unknown as InfrastructureConnectionQuery;
  const search = buildConnectionUrlQuery(source);
  assert.equal(new URLSearchParams(search).get('credential'), 'EXPIRED');
  assert.equal(new URLSearchParams(search).get('architecture'), 'STANDALONE');
  assert.deepEqual(parseConnectionUrlQuery(search), {
    credentialStatuses: ['EXPIRED'],
    architectureTypes: ['STANDALONE'],
  });
});

test('caps overly long filter values at MAX_CROSS_MODULE_VALUES (25, 审计#8 收口)', () => {
  const many = Array.from({ length: 30 }, (_, i) => `env${i}`);
  const query = { environments: many } as InfrastructureConnectionQuery;
  const search = buildConnectionUrlQuery(query);
  const values = new URLSearchParams(search).get('env')?.split(',') || [];
  assert.equal(values.length, 25);
});

test('ignores unrelated parameters when parsing connection URL query', () => {
  assert.deepEqual(parseConnectionUrlQuery('?env=qa&foo=bar&c-q=x'), {
    environments: ['qa'],
    keyword: 'x',
  });
});

test('empty query produces an empty search string', () => {
  assert.equal(buildConnectionUrlQuery({}), '');
  assert.deepEqual(parseConnectionUrlQuery(''), {});
});

test('connection-to-resource URL reuses the resource locator query contract', () => {
  const url = buildConnectionToResourceUrl({
    keyword: 'inst_user',
    environments: ['qa'],
    productTypes: ['MYSQL'],
  });
  const params = new URLSearchParams(url.split('?')[1] || '');
  assert.equal(params.get('q'), 'inst_user');
  assert.equal(params.get('env'), 'qa');
  assert.equal(params.get('product'), 'MYSQL');
  assert.ok(url.startsWith('/infrastructure/resource-locator?'));
});

test('resourceQueryFromConnection keeps defaults and only non-empty filters', () => {
  const query = resourceQueryFromConnection({ environments: null, productTypes: [], keyword: '' });
  assert.deepEqual(query, { pageNum: 1, pageSize: 20 });
  const filled = resourceQueryFromConnection({ keyword: 'user', environments: ['prod'] });
  assert.deepEqual(filled, {
    pageNum: 1, pageSize: 20, keyword: 'user', environments: ['prod'],
  });
});

test('serializeResourceQueryForNav drops the match mode (not set for nav) and page noise', () => {
  const search = serializeResourceQueryForNav({
    pageNum: 5, pageSize: 20, keyword: 'user', environments: ['qa'],
  });
  assert.equal(search, 'q=user&env=qa');
});

test('serializeResourceQueryForNav omits empty filters entirely', () => {
  const search = serializeResourceQueryForNav({ pageNum: 1, pageSize: 20 });
  assert.equal(search, '');
});

test('resource-to-connection url carries a return target', () => {
  const url = buildResourceToConnectionUrl({
    productType: 'MYSQL', environments: ['qa'], keyword: 'trade_qu',
    from: { path: '/infrastructure/resource-locator', label: 'trade_qu 资源详情' },
  } as any);
  assert.match(url, /from=/);
  const parsed = parseConnectionUrlQuery(new URL(url, 'http://x').search);
  assert.equal((parsed as any).from?.path, '/infrastructure/resource-locator');
});

test('connection url query round trips the from return target', () => {
  const search = buildConnectionUrlQuery({
    environments: ['qa'],
    from: { path: '/infrastructure/resource-locator', label: 'orders 资源详情' },
  });
  const parsed = parseConnectionUrlQuery(search);
  assert.deepEqual(parsed.from, {
    path: '/infrastructure/resource-locator',
    label: 'orders 资源详情',
  });
  assert.deepEqual(parsed.environments, ['qa']);
});

test('drops a malformed from param instead of failing the whole parse', () => {
  // 坏 JSON 不得拖垮整个筛选解析——筛选字段仍要读回。
  const parsed = parseConnectionUrlQuery('?env=qa&from=%7Bnot-json');
  assert.deepEqual(parsed.environments, ['qa']);
  assert.equal(parsed.from, undefined);
});

test('drops from targets that are not safe in-app paths', () => {
  // from.path 最终喂给 navigate()：外站 URL、协议相对 URL、javascript: 一律丢弃。
  for (const path of [
    'https://evil.example/x',
    '//evil.example',
    'javascript:alert(1)',
    '',
  ]) {
    const search = `?from=${encodeURIComponent(JSON.stringify({ path, label: 'x' }))}`;
    assert.equal(parseConnectionUrlQuery(search).from, undefined, `path must be rejected: ${path}`);
  }
  // 非对象 / 缺字段的 from 同样丢弃。
  const bare = `?from=${encodeURIComponent('"just-a-string"')}`;
  assert.equal(parseConnectionUrlQuery(bare).from, undefined);
  const missingLabel = `?from=${encodeURIComponent(JSON.stringify({ path: '/infrastructure/resource-locator' }))}`;
  assert.equal(parseConnectionUrlQuery(missingLabel).from, undefined);
});

test('drops from targets containing a hash fragment', () => {
  // from.path 最终喂给 shim navigate()：shim 按 '?' 切分后给无映射路径拼 `#${path}`，
  // 含 # 的 path 会被拼出双 hash 的坏 URL，解析/序列化双侧一律丢弃。
  const search = `?from=${encodeURIComponent(JSON.stringify({ path: '/infrastructure/connections#frag', label: 'x' }))}`;
  assert.equal(parseConnectionUrlQuery(search).from, undefined);
  const built = buildConnectionUrlQuery({ from: { path: '/infrastructure/connections#frag', label: 'x' } });
  assert.equal(new URLSearchParams(built).get('from'), null);
});

test('buildConnectionUrlQuery normalizes an unsafe from instead of serializing it', () => {
  // 生产侧同一套校验：不合法的 from 不进 URL（与解析侧对称防御）。
  const search = buildConnectionUrlQuery({
    environments: ['qa'],
    from: { path: '//evil.example', label: 'x' },
  });
  assert.equal(new URLSearchParams(search).get('from'), null);
  assert.equal(new URLSearchParams(search).get('env'), 'qa');
});

test('connection-to-resource URL round trips through the locator page mount parser', () => {
  // 死路修复的闭环证明：连接中心产出的跳转 URL 必须能被资源定位页挂载时
  // 消费的 parseLocatorQuery 完整读回（关键词、环境、产品、资源类型都不丢）。
  const url = buildConnectionToResourceUrl({
    keyword: 'inst_user',
    environments: ['qa'],
    productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
  });
  const parsed = parseLocatorQuery(new URLSearchParams(url.split('?')[1] || ''));
  assert.deepEqual(parsed, {
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
    keyword: 'inst_user',
    matchMode: 'CONTAINS',
    environments: ['qa'],
    productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
  });
});

test('locatorReturnPath literal matches RESOURCE_LOCATOR_PATH', () => {
  // resourceLocatorView 不 import crossModuleNav（避免环依赖），路径字面量一致性由此钉住。
  assert.equal(
    locatorReturnPath({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }),
    RESOURCE_LOCATOR_PATH,
  );
});

/* ===== 220 批：跨模块跳转 postMessage 桥 ===== */

test('220：无父窗（独立打开）时 postCrossModuleNavToHost 返回 false 不发消息', async () => {
  const { postCrossModuleNavToHost } = await import('../src/pages/crossModuleNav.ts');
  Object.defineProperty(globalThis, 'window', {
    value: { parent: null, self: null, location: { origin: 'http://x' } },
    configurable: true,
  });
  // parent === self（独立打开）——不发消息走内部 shim 兜底
  globalThis.window.parent = globalThis.window.self = {};
  assert.equal(postCrossModuleNavToHost('/infrastructure/connections?c-q=a'), false);
});

test('220：嵌入门户时 postMessage 载荷 path/query 拆分正确', async () => {
  const { postCrossModuleNavToHost } = await import('../src/pages/crossModuleNav.ts');
  const posted: unknown[] = [];
  const fakeParent = {
    postMessage: (payload: unknown, origin: string) => { posted.push([payload, origin]); },
  };
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: fakeParent,
      self: {},
      location: { origin: 'http://quotehub.innodealing.com' },
    },
    configurable: true,
  });
  const sent = postCrossModuleNavToHost('/infrastructure/connections?instance=i1&c-q=polar_data_conn.properties');
  assert.equal(sent, true);
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: '/infrastructure/connections', query: 'instance=i1&c-q=polar_data_conn.properties' },
    'http://quotehub.innodealing.com',
  ]]);
});

test('220：白名单外路径不发消息（防任意路由跳转）', async () => {
  const { postCrossModuleNavToHost } = await import('../src/pages/crossModuleNav.ts');
  const posted: unknown[] = [];
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: { postMessage: (p: unknown) => posted.push(p) },
      self: {},
      location: { origin: 'http://x' },
    },
    configurable: true,
  });
  assert.equal(postCrossModuleNavToHost('/admin/users?x=1'), false);
  assert.equal(postCrossModuleNavToHost('https://evil.example/?x=1'), false);
  assert.equal(posted.length, 0);
});

/* ===== 2026-11-20 Sources→连接中心打通（用户令「板块信息打通」，推翻 Sources
   旧裁决「不做跨模块跳转」）。出口 helper 必须同时满足：URL 走接收端已认的 c-q
   子串约定、postMessage 轨过 CONNECTIONS 白名单、navigate 兜底轨拿到同一 URL。 ===== */

test('sources：goConnectionsFromSources 产出 c-q 子串 URL + from 返回条，双轨都走', async () => {
  const { goConnectionsFromSources } = await import('../src/pages/crossModuleNav.ts');
  const posted: Array<[unknown, unknown]> = [];
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: { postMessage: (payload: unknown, origin: unknown) => posted.push([payload, origin]) },
      self: {},
      location: { origin: 'http://quotehub.innodealing.com' },
    },
    configurable: true,
  });
  const navigated: string[] = [];
  goConnectionsFromSources('trade_*', (path) => navigated.push(path));
  // 兜底轨：navigate 拿到的是白名单内路径 + c-q 子串（keyword 原样，不做 glob 展开）
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith('/infrastructure/connections?'), '目标不是连接中心路径');
  const search = navigated[0].split('?')[1] || '';
  assert.equal(new URLSearchParams(search).get('c-q'), 'trade_*');
  // postMessage 轨：path 过 CONNECTIONS 白名单（白名单外 posted 为空），query 原样透传
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: '/infrastructure/connections', query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环：产出的 query 能被接收端 parseConnectionUrlQuery 完整读回（c-q 与 from 都不丢）
  const parsed = parseConnectionUrlQuery(search);
  assert.equal(parsed.keyword, 'trade_*');
  assert.equal(parsed.from?.path, '/sources');
  assert.equal(parsed.from?.label, '接入与规则');
});

test('sources：keyword 剪两侧空白；空 keyword 不产 c-q、仍带 from（出口不因空词崩坏）', async () => {
  const { goConnectionsFromSources } = await import('../src/pages/crossModuleNav.ts');
  const posted: Array<[unknown, unknown]> = [];
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: { postMessage: (payload: unknown, origin: unknown) => posted.push([payload, origin]) },
      self: {},
      location: { origin: 'http://x' },
    },
    configurable: true,
  });
  const navigated: string[] = [];
  goConnectionsFromSources('  polar_conn  ', (path) => navigated.push(path));
  assert.equal(new URLSearchParams(navigated[0].split('?')[1] || '').get('c-q'), 'polar_conn', 'keyword 两侧空白要剪掉');

  goConnectionsFromSources('   ', (path) => navigated.push(path));
  const params = new URLSearchParams(navigated[1].split('?')[1] || '');
  assert.equal(params.get('c-q'), null, '空 keyword 不该产 c-q');
  assert.notEqual(params.get('from'), null, 'from 返回条仍在（落点有来路可回）');
});

/* ===== 2026-11-20 平台链接→连接中心（卡片次级动作「看该环境的连接」的出口
   helper）。与 Sources 出口同一套验收：env 走接收端已认的裸参、postMessage 轨过
   CONNECTIONS 白名单、navigate 兜底轨拿到同一 URL、from 带返回条。 ===== */

test('platform-links：goConnectionsFromPlatformLinks 产出 env 裸参 URL + from 返回条，双轨都走', async () => {
  const { goConnectionsFromPlatformLinks } = await import('../src/pages/crossModuleNav.ts');
  const posted: Array<[unknown, unknown]> = [];
  Object.defineProperty(globalThis, 'window', {
    value: {
      parent: { postMessage: (payload: unknown, origin: unknown) => posted.push([payload, origin]) },
      self: {},
      location: { origin: 'http://quotehub.innodealing.com' },
    },
    configurable: true,
  });
  const navigated: string[] = [];
  goConnectionsFromPlatformLinks('uat', (path) => navigated.push(path));
  // 兜底轨：navigate 拿到白名单内路径 + env 裸参（接收端 CONNECTION_URL_FIELDS 认 environments→env）
  assert.equal(navigated.length, 1);
  assert.ok(navigated[0].startsWith('/infrastructure/connections?'), '目标不是连接中心路径');
  const search = navigated[0].split('?')[1] || '';
  assert.equal(new URLSearchParams(search).get('env'), 'uat', 'env 必须走裸参');
  // postMessage 轨：path 过 CONNECTIONS 白名单，query 原样透传
  assert.deepEqual(posted, [[
    { type: 'infra-console-nav', path: '/infrastructure/connections', query: search },
    'http://quotehub.innodealing.com',
  ]]);
  // 闭环：产出的 query 能被接收端 parseConnectionUrlQuery 完整读回（env 与 from 都不丢）
  const parsed = parseConnectionUrlQuery(search);
  assert.deepEqual(parsed.environments, ['uat']);
  assert.equal(parsed.from?.path, '/platform-links');
  assert.equal(parsed.from?.label, '平台链接');
});

test('platform-links：空环境降级为全量跳转（不带 env 而非空筛），from 仍在', async () => {
  const { goConnectionsFromPlatformLinks } = await import('../src/pages/crossModuleNav.ts');
  // 无父窗（独立打开）：postMessage 轨自己短路，navigate 兜底轨行为与站内跳转一致
  Object.defineProperty(globalThis, 'window', {
    value: { parent: null, self: null, location: { origin: 'http://x' } },
    configurable: true,
  });
  globalThis.window.parent = globalThis.window.self = {};
  const navigated: string[] = [];
  goConnectionsFromPlatformLinks('   ', (path) => navigated.push(path));
  const params = new URLSearchParams(navigated[0].split('?')[1] || '');
  assert.equal(params.get('env'), null, '空环境不该带 env（跳全量而不是空筛）');
  assert.notEqual(params.get('from'), null, 'from 返回条仍在');
});
