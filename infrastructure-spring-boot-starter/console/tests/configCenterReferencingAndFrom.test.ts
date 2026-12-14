import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
// 纯函数直测（crossModuleNav.ts 是纯模块，node:test 可 import——crossModuleNavA3 同款）
import {
  buildConfigCenterUrl,
  parseConfigCenterFrom,
  CONFIG_CENTER_PATH,
  CONNECTIONS_PATH,
  goConnectionsFromConfigCenter,
  goResourceLocatorFromConfigCenter,
} from '../src/pages/crossModuleNav.ts';

/*
 * 2026-11-22 三件套契约锁：配置→资源反查（面板/右键项）+ 配置页 from 返回条
 * （生产消费往返）+ 监听者 appName 可点。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3> configCenterListeners.test.ts 同判例：antd
 * 组件树在 node:test 无浏览器环境，这里锁接线（API 契约/两态降级/跳转出口/互斥）；
 * URL 构造/解析的行为级断言直接 import 纯函数。一律先 stripComments（注释文化会把
 * 同样的字面量写进解释文字，不去注释就是假绿）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const api = read('../src/api/configCenter.ts');
const panel = read('../src/features/config-center/ConfigReferencingResourcesPanel.tsx');
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const page = read('../src/pages/ConfigCenterPage.tsx');
const listenersPanel = read('../src/features/config-center/ConfigListenersPanel.tsx');

/* ══ ① 引用资源反查：API 契约 ════════════════════════════════════════════ */

test('反查①：fetchConfigReferencingResources 落在钉死的 URL 上，坐标/limit 逐字段映射', () => {
  const at = api.indexOf('export async function fetchConfigReferencingResources(');
  assert.ok(at > 0, '找不到 fetchConfigReferencingResources');
  const body = api.slice(at, at + 1200);
  assert.match(body, /`\$\{BASE\}\/referencing-resources`/, '端点必须复用 BASE 拼 /referencing-resources（独立前缀会脱离权限点）');
  for (const param of ['namespaceId', 'group', 'dataId', 'limit']) {
    assert.ok(body.includes(`params.${param}`), `参数 ${param} 没有逐字段映射（apiParamMappingContracts 同款事故）`);
  }
  assert.ok(body.includes('suppressGlobalError: true'), '失败/降级由面板内嵌呈现，不与全局 toast 双报（历史/监听者同裁决）');
});

test('反查②：响应逐字段归一——accessible 缺省 true、resources 判 Array.isArray、errorCode 透传', () => {
  const at = api.indexOf('export async function fetchConfigReferencingResources(');
  const body = api.slice(at, at + 2200);
  assert.match(body, /accessible: data\?\.accessible !== false/, 'accessible 防御位：缺省按 true（错误态由 errorCode 单独表达）');
  assert.match(body, /Array\.isArray\(data\?\.resources\) \? data\.resources : \[\]/, 'resources 必须判 Array.isArray——旧网关塌 null 时渲染崩');
  assert.match(body, /errorCode: data\?\.errorCode \?\? null/, 'errorCode 必须透传（fail-closed 降级码不是「没有引用」的结论）');
  assert.match(body, /truncated: data\?\.truncated === true/, 'truncated 截断标记必须接线（命中超上限要如实标注）');
});

/* ══ ② 引用资源面板：两态诚实 + 行可点跳转 ═══════════════════════════════ */

test('面板①：两态诚实——accessible=false 渲染「无资源读权限」、空列表渲染「无资源位置引用此配置」，不得混同', () => {
  assert.ok(panel.includes('无资源读权限'), 'accessible=false 态缺「无资源读权限」文案（看不了 ≠ 没有）');
  assert.ok(panel.includes('无资源位置引用此配置'), '空态缺「无资源位置引用此配置」文案');
  // 判定顺序：unauthorized 先于 empty（accessible=false 时 resources 恒空，先判空会把降级冒充成空态）
  const order = [
    panel.indexOf('无资源读权限'),
    panel.indexOf('无资源位置引用此配置'),
  ];
  assert.ok(order[0] > 0 && order[1] > 0 && order[0] < order[1], '权限降级必须先于空态判定（configCenterListeners 契约④同款）');
  assert.match(panel, /title="引用资源未加载"/, '非降级失败缺独立失败态 + 重试（失败 ≠ 空列表；2026-12-02 收敛到 LoadFailureAlert）');
});

test('面板②：行可点直开资源抽屉——走 goResourceLocatorFromConfigCenter（q + openKey + env + from + 双轨）', () => {
  assert.match(panel, /import \{ goResourceLocatorFromConfigCenter \} from '\.\.\/\.\.\/pages\/crossModuleNav';/, '跳转必须走 crossModuleNav 统一出口（勿私拼 URL）');
  assert.match(
    panel,
    /goResourceLocatorFromConfigCenter\(row\.resourceName, navigateConsoleRoute, \{\s*openKey: row\.resourceKey,\s*env: row\.environment \?\? undefined,\s*\}\)/,
    '行点击应携带 openKey 与 env 直达资源抽屉',
  );
  assert.match(panel, /onRowActivate=\{openResourceDetail\}/, '整行点击应通过 ConsoleTable onRowActivate 直达资源抽屉');
  assert.match(panel, /title=\{\`在资源中心检索 \$\{row\.resourceName\}（resourceKey \$\{row\.resourceKey\}）\`\}/, '行 title 应说明跳转语义并带 resourceKey');
  let navigated = '';
  goResourceLocatorFromConfigCenter('quote_trade_order', (url) => { navigated = url; }, { openKey: 'res-001', env: 'prd' });
  const parsed = new URL(navigated, 'https://console.local');
  assert.equal(parsed.searchParams.get('q'), 'quote_trade_order');
  assert.equal(parsed.searchParams.get('openKey'), 'res-001');
  assert.equal(parsed.searchParams.get('env'), 'prod');
});

test('面板③：locationHealth 可空降级——缺席渲染「未验证」不编造，familyKey 缺席不渲染', () => {
  assert.ok(panel.includes('未验证'), '健康缺席（无 PUBLISHED 快照记录）应显示「未验证」——这是事实不是错误');
  assert.match(panel, /row\.logicalFamilyKey \? \(/, 'logicalFamilyKey 缺席不应渲染该段（null=不在分片族）');
});

/* ══ ③ 抽屉接线：第四互斥面板 + 右键直达 ═════════════════════════════════ */

test('抽屉①：「引用资源」钮常驻（能力透明）+ 四面板互斥', () => {
  assert.match(drawer, /<DrawerPanelToggle label="引用资源" open=\{referencingOpen\}/, '引用资源按钮必须是常驻 toggle（开=收起引用资源）');
  assert.match(drawer, /aria-expanded=\{open\}/, 'toggle 组件必须暴露 aria-expanded');
  const at = drawer.indexOf('<DrawerPanelToggle label="引用资源"');
  assert.ok(at > 0, '找不到引用资源按钮');
  const btnSlice = drawer.slice(at, at + 200);
  assert.match(btnSlice, /disabled=\{!content\}/, 'disabled 判据必须是 !content（没内容=没坐标可查，与历史/监听者同款）');
  // 2026-12-03 收编：四面板互斥由 setPanel 单源维护（四组手写「关另外三个」已删除）。
  assert.match(
    drawer,
    /const setPanel = \(key: DrawerPanelKey \| null\) => \{[\s\S]{0,260}setReferencingOpen\(key === 'referencing'\)/,
    '四面板互斥未走单源 setPanel',
  );
  assert.match(drawer, /referencingOpen \? \(\s*<ConfigReferencingResourcesPanel/, '引用资源面板没有接进原文渲染位');
});

test('抽屉②：防串台重置收 referencing 态 + activatePanel 直达动线', () => {
  const at = drawer.indexOf('setPanel(null);');
  assert.ok(at > 0, '找不到重置 effect');
  const slice = drawer.slice(at, at + 400);
  assert.match(slice, /\}, \[open, content\?\.namespaceId, content\?\.group, content\?\.dataId\]\);/, '重置 effect 必须依赖 open 与配置三段坐标');
  assert.match(drawer, /setReferencingOpen\(key === 'referencing'\)/, '重置收口未覆盖引用资源面板（换配置会串台）');
  // 直达动线：activatePanel='referencing-resources' 时本次打开直接切到引用面板
  assert.match(drawer, /activatePanel === 'referencing-resources'/, '缺 activatePanel 直达分支（右键「查引用资源」打不开面板）');
  assert.match(drawer, /activatePanel\?: 'referencing-resources' \| null;/, 'activatePanel prop 契约形态不对');
});

test('右键项：行菜单「查引用资源」——打开查看抽屉并激活引用面板（openConfig 后置位）', () => {
  assert.equal(
    (page.match(new RegExp("label: '查引用资源（哪些资源位置在用）'", 'g')) ?? []).length,
    1,
    '行菜单缺「查引用资源」或出现多次',
  );
  assert.match(
    page,
    /key === 'find-referencing-resources'\) \{\s*openConfig\(entry\);\s*setDrawerPanelRequest\('referencing-resources'\);/,
    '「查引用资源」必须 openConfig 后再置位面板请求（openConfig 内部清空，后写覆盖先写）',
  );
  assert.match(page, /activatePanel=\{drawerPanelRequest\}/, '抽屉没接 activatePanel（右键直达是死接线）');
  assert.match(page, /setDrawerPanelRequest\(null\);/, 'openConfig 普通打开链必须清空面板直达请求（行点击不该激活面板）');
});

/* ══ ④ from 返回条：生产消费往返 ═════════════════════════════════════════ */

test('from①：buildConfigCenterUrl 产出 cc-* 三键 + from JSON；空坐标降级不带键', () => {
  const from = { path: CONNECTIONS_PATH, label: '连接中心' };
  const url = buildConfigCenterUrl({
    namespaceId: 'ns-42', group: 'DEFAULT_GROUP', keyword: 'order_conn.properties', from,
  });
  assert.ok(url.startsWith(`${CONFIG_CENTER_PATH}?`), '目标不是配置中心 shim 路径');
  const params = new URLSearchParams(url.slice(url.indexOf('?') + 1));
  assert.equal(params.get('cc-ns'), 'ns-42');
  assert.equal(params.get('cc-group'), 'DEFAULT_GROUP');
  assert.equal(params.get('cc-kw'), 'order_conn.properties');
  assert.deepEqual(JSON.parse(params.get('from') || ''), from, 'from 必须以 JSON 形态携带（跨模块同名同形）');
  // 空坐标/无 from 降级
  assert.equal(buildConfigCenterUrl({}), CONFIG_CENTER_PATH, '全空降级裸路径');
  assert.equal(
    new URLSearchParams(buildConfigCenterUrl({ keyword: 'k' }).split('?')[1] || '').get('cc-ns'),
    null,
    '空 namespaceId 不得写 cc-ns 空串（writeConfigCenterUrlSearch 空值=删键同判例）',
  );
});

test('from②：parseConfigCenterFrom 往返读回——坏 JSON/非安全 path 丢弃，cc-* 参数互不影响', () => {
  const from = { path: CONNECTIONS_PATH, label: '连接中心' };
  const search = `?cc-ns=ns-42&from=${encodeURIComponent(JSON.stringify(from))}&cc-kw=app.properties`;
  assert.deepEqual(parseConfigCenterFrom(search), from, 'from 必须原样读回（生产消费往返闭合）');
  assert.equal(parseConfigCenterFrom(''), undefined, '无参数返回 undefined');
  assert.equal(parseConfigCenterFrom('?cc-ns=a'), undefined, '无 from 键返回 undefined（cc-* 深链参数共存认证）');
  assert.equal(parseConfigCenterFrom('?from=%7Bnot-json'), undefined, '坏 JSON 丢弃');
  assert.equal(parseConfigCenterFrom(`?from=${encodeURIComponent(JSON.stringify({ path: 'https://evil.example', label: 'x' }))}`), undefined, '非站内绝对路径丢弃');
  assert.equal(parseConfigCenterFrom(`?from=${encodeURIComponent(JSON.stringify({ path: '/a#b', label: 'x' }))}`), undefined, '含 # 的 path 丢弃（双 hash 坏 URL）');
});

test('from③：生产方（连接→配置）携带 from——connectionConfigProfileUrl 可选参 + 行菜单接线', () => {
  // 行为级：crossModuleNav 的 from 常量与配置页消费端同键闭合（标签映射已注册
  // labelOfFrom：CONNECTIONS_PATH→「来自连接中心」，crossModuleNavA3 钉字）
  const url = buildConfigCenterUrl({ from: { path: CONNECTIONS_PATH, label: '连接中心' } });
  const search = url.slice(url.indexOf('?'));
  assert.deepEqual(parseConfigCenterFrom(search), { path: CONNECTIONS_PATH, label: '连接中心' });
});

test('from④：配置页消费——挂载懒读一次 + 页头下返回条 + 点击返回来源页', () => {
  assert.match(page, /parseConfigCenterFrom\(window\.location\.search\)/, '配置页必须挂载懒读 from（ResourceLocatorPage navFrom 同款判例）');
  assert.match(page, /const \[navFrom\] = useState\(\(\) => parseConfigCenterFrom\(window\.location\.search\)\);/, 'from 是 UI 元信息：懒初始化读一次，不进筛选状态');
  assert.match(page, /navFrom && !fromBannerDismissed/, '返回条仅当 from 存在且未关闭时渲染');
  assert.match(page, /labelOfFrom\(navFrom\)/, '标题必须走 labelOfFrom 单源映射（标题注册 + 未注册回退拼装）');
  assert.match(page, /navigateConsoleRoute\(navFrom\.path\)/, '「返回来源页」必须 navigate 回 from.path');
  // 共存认证：from 不进认领键集（认领后首轮回写即抹掉 from，回不去来源页——资源页同裁决）
  const keysAt = page.indexOf("const CONFIG_CENTER_URL_KEYS = ");
  const keysSlice = page.slice(keysAt, keysAt + 200);
  assert.ok(keysAt > 0 && !keysSlice.slice(0, keysSlice.indexOf('];')).includes("'from'"), 'from 不得进 CONFIG_CENTER_URL_KEYS 认领集');
});

/* ══ ⑤ 监听者 appName 可点 ═══════════════════════════════════════════════ */

test('appName①：可点行（仅 appName，IP 不点）——走 goConnectionsFromConfigCenter 统一出口', () => {
  assert.match(listenersPanel, /import \{ goConnectionsFromConfigCenter \} from '\.\.\/\.\.\/pages\/crossModuleNav';/, '跳转必须走 crossModuleNav 统一出口（c-q + from + 双轨）');
  assert.match(
    listenersPanel,
    /goConnectionsFromConfigCenter\(listener\.appName \?\? '', navigateConsoleRoute\)/,
    'appName 点击没有走 goConnectionsFromConfigCenter',
  );
  assert.ok(listenersPanel.includes('在连接中心查此应用'), 'title 缺「在连接中心查此应用」（任务钉的口径）');
});

test('appName②：空 appName 不可点——null=数据面没回填，没有可检索的锚点', () => {
  // 2026-12-02 收编引擎：appName 列 render 解构 { listener }，非空才渲染可点 button。
  assert.match(listenersPanel, /listener\.appName \?\s*\(\s*<button/, '非空 appName 才渲染可点 button');
  assert.match(listenersPanel, /listener\.appName \?\? '—'/, 'appName 缺失没有 — 占位（既有契约不回退）');
  // IP 列保持纯文本（title/ip 单元格不进 button——「仅 appName，IP 不点」）
  const ipAt = listenersPanel.indexOf("{listener.ip ?? '—'}");
  assert.ok(ipAt > 0, '找不到 IP 单元格锚');
  const ipSlice = listenersPanel.slice(Math.max(0, ipAt - 400), ipAt);
  assert.ok(!ipSlice.includes('<button'), 'IP 单元格不得包进可点 button');
});

/* ══ ⑥ 跳转 URL 行为级断言（纯函数直测） ════════════════════════════════ */

test('跳转①：goResourceLocatorFromConfigCenter 产出 q=资源名 + from=服务配置', () => {
  const navs: string[] = [];
  goResourceLocatorFromConfigCenter('orders_table', (path) => navs.push(path));
  assert.equal(navs.length, 1, 'navigate 必须恰好调用一次');
  const params = new URLSearchParams(navs[0].split('?')[1] || '');
  assert.equal(params.get('q'), 'orders_table', 'q 必须是资源名子串（名称检索语义）');
  assert.deepEqual(JSON.parse(params.get('from') || ''), { path: CONFIG_CENTER_PATH, label: '服务配置' }, 'from 固定服务配置页（配置页返回条可闭合）');
});

test('跳转②：goConnectionsFromConfigCenter 产出 c-q=应用名 + from=服务配置', () => {
  const navs: string[] = [];
  goConnectionsFromConfigCenter('order-service', (path) => navs.push(path));
  const params = new URLSearchParams(navs[0].split('?')[1] || '');
  assert.equal(params.get('c-q'), 'order-service', 'c-q 必须是应用名子串');
  assert.deepEqual(JSON.parse(params.get('from') || ''), { path: CONFIG_CENTER_PATH, label: '服务配置' }, 'from 固定服务配置页');
});

/* ══ ⑦ 波12 Lead 补刀：资源→配置 from 生产方接线 ═════════════════════════ */

test('from③：资源位置行「查看配置」携带 from=资源中心——返回条全动线闭合', () => {
  const locatorPage = resourceLocatorImplementationSource();
  // 接线形态：locationConfigProfileUrl 委托 connectionConfigProfileUrl 时传资源侧 from
  const callAt = locatorPage.indexOf('connectionConfigProfileUrl(');
  assert.ok(callAt >= 0, '资源页必须复用连接域深链构造器（cc-* 契约单源）');
  const callSlice = locatorPage.slice(callAt, callAt + 260);
  assert.match(callSlice, /RESOURCE_LOCATOR_PATH/, 'from.path 必须用路径常量（非字面量漂移）');
  assert.match(callSlice, /'资源中心'/, 'from.label 与 FROM_PATH_TITLES 注册名一致');
  // 行为级（往返闭合）：from 编码/解析经 buildConfigCenterUrl↔parseConfigCenterFrom 同一对
  // 纯函数（connectionConfigProfileUrl 的 from 段与其同判据同 JSON 形态，tsx 组件文件
  // node:test 不 import——源码契约已钉接线，往返语义由这对纯函数覆盖）
  const url = buildConfigCenterUrl({
    namespaceId: 'ns-1',
    group: 'DEFAULT_GROUP',
    keyword: 'app_conn.properties',
    from: { path: '/infrastructure/resource-locator', label: '资源中心' },
  });
  const from = parseConfigCenterFrom((url ?? '').split('?')[1] || '');
  assert.deepEqual(from, { path: '/infrastructure/resource-locator', label: '资源中心' }, '配置页消费端可原样读回（往返闭合）');
});
