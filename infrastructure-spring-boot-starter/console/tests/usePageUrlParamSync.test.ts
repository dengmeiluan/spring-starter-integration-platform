import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import {
  urlParamSnapshot,
  bindPageUrlParamSync,
  type PageUrlParamSyncOptions,
  type PageUrlParamSyncTarget,
} from '../src/hooks/usePageUrlParamSync.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/*
 * usePageUrlParamSync 行为 + 三页接线契约（2026-11-20，工蚁 W7）。
 *
 * <h3>行为测试为什么不渲染页面</h3>
 * 本仓 node:test 直跑 TS、无 DOM（jsdom/RTL 均未引入），页面组件（antd 树 + css
 * import）在该环境起不来——reactRouterShim.test.ts 的 fake window 与
 * useServerPagination「纯函数层直测、hook 样板靠 tsc」是既定先例。本 hook 的全部
 * 决策逻辑在 urlParamSnapshot / bindPageUrlParamSync 两个导出里，用 fake 宿主驱动
 * 「挂载→跳转→重复派发→无键」整条链，等价于渲染挂载后的 hashchange 事件流。
 *
 * <h3>接线契约为什么读源码文本</h3>
 * KeepAlive 二次进入重读的价值全在「三页真的接了」：routeHash 指对、apply 复用
 * 挂载同款解析链、键集与各页 parse* 白名单对齐。一律先 stripComments 再断言
 * （本仓注释文化会把同样的字面量写进解释文字，不去注释就是假绿）。
 */

/* ── fake 宿主：可变 location + 可 dispatch 的监听器表 ────────────────── */

interface FakeHost {
  target: PageUrlParamSyncTarget;
  location: { search: string; hash: string };
  dispatch(): void;
}

function fakeHost(initial: { search: string; hash: string }): FakeHost {
  const location = { ...initial };
  const listeners = new Set<() => void>();
  return {
    location,
    target: {
      location,
      addEventListener: (_type: 'hashchange', listener: () => void) => {
        listeners.add(listener);
      },
      removeEventListener: (_type: 'hashchange', listener: () => void) => {
        listeners.delete(listener);
      },
    },
    dispatch() {
      listeners.forEach((listener) => listener());
    },
  };
}

/* ── urlParamSnapshot 纯函数 ─────────────────────────────────────────── */

test('urlParamSnapshot：只序列化认领键，认领键全缺席返回 null', () => {
  const keys = ['env', 'c-q'];
  assert.equal(urlParamSnapshot('?env=qa&c-q=order&page=3', keys), 'env=qa&c-q=order');
  assert.equal(urlParamSnapshot('?env=qa', keys), 'env=qa');
  assert.equal(urlParamSnapshot('?page=3&size=100', keys), null);
  assert.equal(urlParamSnapshot('', keys), null);
});

test('urlParamSnapshot：同键多值按出现序入快照（判等口径稳定）', () => {
  assert.equal(urlParamSnapshot('?env=qa&env=prd', ['env']), 'env=qa\u0000prd');
  assert.notEqual(urlParamSnapshot('?env=qa&env=prd', ['env']), 'env=prd\u0000qa');
});

/* ── bindPageUrlParamSync：KeepAlive 二次进入整条链 ──────────────────── */

test('挂载只记不应用；跳转带新参数应用一次；同参数重复派发不重放', () => {
  const host = fakeHost({ search: '?env=qa&c-q=order', hash: '#/connections' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['env', 'c-q', 'product'],
    routeHash: '#/connections',
    apply: (params) => applied.push(params.toString()),
  }));

  // 首挂载：懒初始化语义（页面 useState 初值已消费这一次），hook 不得再喂一遍
  assert.equal(applied.length, 0);

  // 模拟 shim navigate 跳回本页：pushState 已改 search/hash，手动派发 hashchange
  host.location.search = '?env=prd&c-q=pay';
  host.dispatch();
  assert.deepEqual(applied, ['env=prd&c-q=pay'], '新参数应经 apply 喂回筛选链');

  // 同参数重复派发（连点跳转再进）：快照未变，不得重放
  host.dispatch();
  assert.equal(applied.length, 1);

  // 换一组参数再跳：值变了必须再次应用
  host.location.search = '?product=REDIS&env=prd';
  host.dispatch();
  assert.equal(applied.length, 2);
  assert.equal(applied[1], 'product=REDIS&env=prd');

  binding.unbind();
});

test('refreshConsumed：页内回写对齐后，携带挂载时同参跳回重放（P1 修复）', () => {
  // 复现链（修复前）：挂载带 ?cc-ns=A → consumed 记住 → 用户页内切命名空间 B（回写走
  // replaceState 不派发事件，consumed 不变）→ 他页跳回携带与挂载时**完全相同**的
  // ?cc-ns=A → snapshot === consumed → 不应用，跳转参数被静默吞掉。修复：页面回写后
  // 调 refreshConsumed()，consumed 跟踪页面实际状态，同参跳回的快照 ≠ consumed，重放。
  const host = fakeHost({ search: '?cc-ns=A', hash: '#/config-center' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['cc-ns', 'cc-group'],
    routeHash: '#/config-center',
    apply: (params) => applied.push(params.toString()),
  }));

  // 用户页内切命名空间：回写 URL（replaceState 无事件，只改 location）+ 对齐
  host.location.search = '?cc-ns=B';
  binding.refreshConsumed();

  // 他页跳回，携带与挂载时完全相同的参数——必须重放（修复语义）
  host.location.search = '?cc-ns=A';
  host.dispatch();
  assert.deepEqual(applied, ['cc-ns=A'], 'consumed 已对齐页内改动，同参跳回必须重放');

  // 对齐幂等：快照未变时重复 refresh + 派发不重放（守卫三仍生效）
  binding.refreshConsumed();
  host.dispatch();
  assert.equal(applied.length, 1);

  binding.unbind();
});

test('未 refreshConsumed 时同参跳回不重放（守卫三现状语义保持）', () => {
  // 对照组：页面回写后**不**调 refreshConsumed（旧接入形态）——consumed 只认上次
  // hashchange/挂载记录，跳回携带与其相同的参数不重放。钉死 refreshConsumed 是对齐的
  // 唯一通道、守卫三未被新机制削弱（不能靠「猜页面状态」来重放）。
  const host = fakeHost({ search: '?cc-ns=A', hash: '#/config-center' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['cc-ns'],
    routeHash: '#/config-center',
    apply: (params) => applied.push(params.toString()),
  }));

  // 页内回写（replaceState 不派发事件）但不调 refreshConsumed：consumed 仍是挂载值
  host.location.search = '?cc-ns=B';
  // 他页跳回携带与挂载时相同的参数：snapshot === consumed，按守卫三不动作
  host.location.search = '?cc-ns=A';
  host.dispatch();
  assert.equal(applied.length, 0, '守卫三只认 consumed，不因参数恰好等于挂载值就重放');

  binding.unbind();
});

test('无认领键的 search 不动作（切 tab 清参/跳回时只带别页键）', () => {
  const host = fakeHost({ search: '?env=qa', hash: '#/connections' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['c-q', 'env'],
    routeHash: '#/connections',
    apply: (params) => applied.push(params.toString()),
  }));

  // 壳导航点切 tab：search 被清空后派发——保持页面现状（KeepAlive 态不覆写）
  host.location.search = '';
  host.location.hash = '#/resource-locator';
  host.dispatch();
  // 跳回本页但 search 只有配置中心的键（cc-*）
  host.location.hash = '#/connections';
  host.location.search = '?cc-ns=prd&cc-group=onshore';
  host.dispatch();
  assert.equal(applied.length, 0);

  binding.unbind();
});

test('routeHash 守卫：env/product 键名共享时隐藏页不抢跑', () => {
  // 连接页常驻（KeepAlive），资源页跳转带 env/product——两页都认这两个键
  const host = fakeHost({ search: '?env=qa', hash: '#/connections' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['env', 'product'],
    routeHash: '#/connections',
    apply: (params) => applied.push(params.toString()),
  }));

  // shim navigate 落 '?env=qa&product=MYSQL#/resource-locator' + hashchange：
  // 连接页 hook 收到事件，但 hash 已是资源页——不抢跑（否则篡改自身 state、
  // 回写 effect 还会污染地址栏）
  host.location.search = '?env=qa&product=MYSQL';
  host.location.hash = '#/resource-locator';
  host.dispatch();
  assert.equal(applied.length, 0);

  binding.unbind();
});

test('getOptions 每次事件现取：keys 更新不闭包陈旧', () => {
  const host = fakeHost({ search: '?q=act', hash: '#/resource-locator' });
  const applied: string[] = [];
  let keys: readonly string[] = ['q'];
  const binding = bindPageUrlParamSync(host.target, (): PageUrlParamSyncOptions => ({
    keys,
    routeHash: '#/resource-locator',
    apply: (params) => applied.push(params.toString()),
  }));

  // 页面渲染后 keys 换新引用（hook 的 optionsRef 每帧刷新的同构模拟）
  keys = ['q', 'structure'];
  host.location.search = '?q=act&structure=DRIFTED';
  host.dispatch();
  assert.equal(applied.length, 1, '认领键扩充后新键参与变化判定');

  binding.unbind();
});

test('解绑后不再响应（KeepAlive 页卸载）', () => {
  const host = fakeHost({ search: '?q=act', hash: '#/resource-locator' });
  const applied: string[] = [];
  const binding = bindPageUrlParamSync(host.target, () => ({
    keys: ['q'],
    routeHash: '#/resource-locator',
    apply: (params) => applied.push(params.toString()),
  }));
  binding.unbind();
  host.location.search = '?q=next';
  host.dispatch();
  assert.equal(applied.length, 0);
});

/* ── 三页接线契约（stripComments 后断言，防注释假绿） ─────────────────── */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const hookSource = read('../src/hooks/usePageUrlParamSync.ts');
const configCenterPage = read('../src/pages/ConfigCenterPage.tsx');
const connectionsPage = connectionsImplementationSource();
const resourceLocatorPage = resourceLocatorImplementationSource();
const configCenterUrlState = read('../src/features/config-center/configCenterUrlState.ts');
const crossModuleNav = read('../src/pages/crossModuleNav.ts');
const locatorView = read('../src/features/resource-locator/resourceLocatorView.ts');

/** 截取页面源码中 usePageUrlParamSync({...}); 接入段（首个匹配即可，页面只接一处）。 */
const syncCallOf = (source: string, page: string) => {
  const match = /usePageUrlParamSync\(\{[\s\S]*?\}\);/.exec(source);
  assert.ok(match, `${page} 未接入 usePageUrlParamSync`);
  return match[0];
};

test('hook 契约：hashchange 监听随卸载移除，三守卫缺一不可', () => {
  assert.match(hookSource, /addEventListener\('hashchange'/, '必须监听 hashchange（shim navigate 手动派发的驱动源）');
  assert.match(hookSource, /removeEventListener\('hashchange'/, '卸载必须移除监听（页面卸载后不得再响应）');
  assert.match(hookSource, /location\.hash !== routeHash/, 'routeHash 守卫（隐藏页不抢跑）不能删');
  assert.match(hookSource, /snapshot === null/, '认领键缺席守卫不能删');
  assert.match(hookSource, /snapshot === consumed/, '同值重放守卫不能删');
});

test('配置页契约：cc-* 重读接入 + 键集与 readConfigCenterUrlState 白名单对齐', () => {
  assert.match(configCenterPage, /routeHash: '#\/config-center'/, 'routeHash 必须指向本页壳路由键');
  const call = syncCallOf(configCenterPage, 'ConfigCenterPage');
  for (const step of ['readConfigCenterUrlState', 'setActiveNamespaceId', 'setActiveGroup', 'setKeyword', 'setXnsMode', 'setListSort']) {
    assert.ok(call.includes(step), `apply 链缺少 ${step}——挂载链路的设置器必须同款复用`);
  }
  // 键集对齐：readConfigCenterUrlState 认的每个 `${PREFIX}xxx` 键都必须在页面键集里
  const recognized = [...configCenterUrlState.matchAll(/params\.get\(`\$\{PREFIX\}([a-z]+)`\)/g)].map((m) => `cc-${m[1]}`);
  assert.ok(recognized.length >= 6, `键提取失败：${recognized.join(',')}`);
  for (const key of recognized) {
    assert.ok(configCenterPage.includes(`'${key}'`), `CONFIG_CENTER_URL_KEYS 漏了 readConfigCenterUrlState 认的键 ${key}`);
  }
});

test('连接页契约：筛选重读走 replaceQuery 单口 + 键集派生自 CONNECTION_URL_FIELDS', () => {
  assert.match(connectionsPage, /routeHash: '#\/connections'/, 'routeHash 必须指向本页壳路由键');
  const call = syncCallOf(connectionsPage, 'ConnectionsPage');
  assert.ok(call.includes('parseConnectionUrlQuery'), 'apply 必须用 parseConnectionUrlQuery 解析（挂载同款）');
  assert.ok(call.includes('replaceQuery'), '应用必须复用 replaceQuery（与 chips 行同一台状态机）');
  // 键集必须从白名单派生（不是手写数组，防漂移）+ c-q；from 是元信息刻意不进键集
  assert.match(
    connectionsPage,
    /CONNECTION_URL_KEYS = \[\.\.\.CONNECTION_URL_FIELDS\.map\(\(\{ param \}\) => param\), 'c-q'\]/,
    '键集必须从 CONNECTION_URL_FIELDS 派生 + c-q（parseConnectionUrlQuery 认的键）',
  );
  const fieldParams = [...crossModuleNav.matchAll(/param: '([a-z-]+)'/g)].map((m) => m[1]);
  assert.ok(fieldParams.length >= 15, `白名单提取失败：${fieldParams.join(',')}`);
});

test('资源页契约：重读走 parseLocatorQuery + 键集覆盖 parseLocatorQuery 全部认键', () => {
  assert.match(resourceLocatorPage, /routeHash: '#\/resource-locator'/, 'routeHash 必须指向本页壳路由键');
  const call = syncCallOf(resourceLocatorPage, 'ResourceLocatorPage');
  for (const step of ['parseLocatorQuery', 'setMatchMode', 'setQuery', 'readPersistedLocatorPageSize']) {
    assert.ok(call.includes(step), `apply 链缺少 ${step}——必须与挂载路径（懒初始化 useState）同款`);
  }
  // 键集对齐：parseLocatorQuery 函数体内每个 params.get('x') 键都在页面键集数组里
  const fn = /export function parseLocatorQuery\([\s\S]*?\n\}/.exec(locatorView);
  assert.ok(fn, 'parseLocatorQuery 函数体定位失败');
  const recognized = [...fn[0].matchAll(/params\.get\('([a-z]+)'\)/g)].map((m) => m[1]);
  assert.ok(recognized.length >= 10, `键提取失败：${recognized.join(',')}`);
  const keysDecl = /LOCATOR_URL_KEYS = \[([\s\S]*?)\];/.exec(resourceLocatorPage);
  assert.ok(keysDecl, 'LOCATOR_URL_KEYS 定义定位失败');
  const declared = keysDecl[1].split(/['",\s]+/).filter(Boolean);
  for (const key of recognized) {
    assert.ok(declared.includes(key), `LOCATOR_URL_KEYS 漏了 parseLocatorQuery 认的键 ${key}`);
  }
  // page 不在函数体字面量里（经 pageFromParams(params, ...) 间接消费），单列防漏
  assert.ok(declared.includes('page'), "LOCATOR_URL_KEYS 必须含 page（pageFromParams 经 params.get('page') 消费）");
});

test('三页回写点契约：URL 回写后调 refreshConsumed（consumed 对齐页面实际状态）', () => {
  // P1（2026-11-20）：consumed 只在 hashchange 内更新时，用户页内回写（replaceState
  // 不派发事件）会让 consumed 与页面态脱节——他页跳回携带与挂载/上次应用相同的参数
  // 会被同值守卫静默吞掉。三页必须在自身回写点末尾显式对齐（各页回写处的注释同款
  // 说明），契约用回写语句独有锚点定位（锚点全页唯一，见各 assert）。
  // 先钉「接住了 hook 返回值」——没接返回值 = 回写点无从对齐
  for (const [page, source] of [
    ['ConfigCenterPage', configCenterPage],
    ['ConnectionsPage', connectionsPage],
    ['ResourceLocatorPage', resourceLocatorPage],
  ] as const) {
    assert.match(source, /const refreshConsumed = usePageUrlParamSync\(/, `${page} 必须接住 usePageUrlParamSync 的返回值`);
  }
  // 再钉「回写语句之后就是 refreshConsumed()」——ConfigCenterPage 回写 effect
  assert.match(
    configCenterPage,
    /if \(next !== window\.location\.search\) \{[\s\S]*?refreshConsumed\(\);/,
    'ConfigCenterPage 回写 effect 末尾必须调 refreshConsumed()（replaceState 无事件，hook 感知不到）',
  );
  // ConnectionsPage：回写在 replaceQuery 单口（非 effect），锚点 nextUrl 全页唯一
  assert.match(
    connectionsPage,
    /window\.history\.replaceState\(null, '', nextUrl\);\s*refreshConsumed\(\);/,
    'ConnectionsPage replaceQuery 回写后必须紧跟 refreshConsumed()',
  );
  // ResourceLocatorPage 回写 effect：锚点 serializeLocatorQuery(query) 全页唯一
  assert.match(
    resourceLocatorPage,
    /serializeLocatorQuery\(query\)\.toString\(\);[\s\S]*?refreshConsumed\(\);/,
    'ResourceLocatorPage 回写 effect 末尾必须调 refreshConsumed()',
  );
});
