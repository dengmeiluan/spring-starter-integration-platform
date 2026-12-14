// appShellContracts：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import { EMPTY_STATE_COMMANDS, PALETTE_OBJECT_TYPES, PALETTE_SYNTAX_HINTS, paletteDeepLinkUrl, paletteObjectTypeLabel, paletteObjectTypeTone, paletteStateOf, recentPaletteItems, secondaryActionsFor, visibleResultGroups } from '../src/pages/commandPaletteView.ts';
import { serializeInfrastructureQuery } from '../src/api/infrastructureQuery.ts';
import * as apiError from '../src/api/apiError.ts';
import { isRawNetworkFailureMessage } from '../src/api/apiError.ts';
import fs, { readFileSync, existsSync } from 'node:fs';
import path, { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { INFRA_TERMS } from '../src/pages/infraTerms.ts';
import { bindSlashFocus, isEditableTarget, shouldAutoSelectKeyword } from '../src/pages/searchFocus.ts';
import { parseSearchSyntax, SYNTAX_LABELS } from '../src/pages/searchSyntax.ts';
import { mergeSuggestions, shouldSubmitKeywordOnEnter } from '../src/pages/searchBoxLogic.ts';
import { stripComments } from './helpers/sourceText.ts';
import { useAuthStore } from '../src/store/auth.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

// ── 原 commandPaletteView.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/**
 * Plan2-C3：命令面板四态的纯逻辑守卫——状态判定、对象类型闭合（RESOURCE 可渲染，
 * 数据源限 resource-locator 端点）、最近使用映射、二级动作清单。
 * 2.0.53 契约修复：objectType 与后端 V11 chk 约束逐字一致（SCREAMING_SNAKE）——
 * 此前前端写 camelCase，统一搜索结果分组被 fail-closed 全量丢弃（面板对象搜索
 * 自上线起静默空转）。本文件所有字面量按后端契约书写；再回退 camelCase 会红。
 */

const item = (objectType: string, key: string) => ({ objectType, objectKey: key, title: key, subtitle: null });

test('对象类型闭集与后端 V11 chk 约束逐字一致', () => {
  // 2026-11-21 波8 R166 B4：七组对齐后端 searchableObjectTypes（RESOURCE 已随 V19
  // 行级判据放行；SOURCE/MCP_TOOL/MCP_KEY 走活桥）。序与后端 GROUP_ORDER 一致。
  assert.deepEqual(PALETTE_OBJECT_TYPES, [
    'CONNECTION', 'CONFIG', 'RESOURCE', 'PLATFORM_LINK', 'SOURCE', 'MCP_TOOL', 'MCP_KEY',
  ]);
});

test('四态判定：空态/输入态/筛选流/二级', () => {
  assert.equal(paletteStateOf({ keyword: '', groups: [], suggestItems: [], selected: null }), 'empty');
  assert.equal(
    paletteStateOf({ keyword: 'orders', groups: [{ objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] }], suggestItems: [], selected: null }),
    'input',
  );
  assert.equal(paletteStateOf({ keyword: '生产', groups: [], suggestItems: [{ dimension: 'environment' }], selected: null }), 'filter');
  assert.equal(
    paletteStateOf({ keyword: 'orders', groups: [{ objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] }], suggestItems: [], selected: item('CONNECTION', 'c1') }),
    'secondary',
  );
  // 空白关键词即空态（哪怕残留候选）；无对象命中但有候选 → 筛选流
  assert.equal(paletteStateOf({ keyword: '   ', groups: [], suggestItems: [{}], selected: null }), 'empty');
});

test('对象类型闭合：未登记类型 fail-closed 丢弃；空组收敛', () => {
  const groups = visibleResultGroups([
    { objectType: 'CONNECTION', label: '连接', items: [item('CONNECTION', 'c1')] },
    { objectType: 'SECRET_STORE', label: '密钥', items: [item('SECRET_STORE', 's1')] },
    { objectType: 'PLATFORM_LINK', label: '平台链接', items: [] },
    { objectType: 'PLATFORM_LINK', label: '平台链接', items: [item('PLATFORM_LINK', 'p1')] },
  ]);
  assert.deepEqual(groups.map((group) => group.objectType), ['CONNECTION', 'PLATFORM_LINK']);
  assert.ok(groups.every((group) => group.items.every((it) => PALETTE_TYPE_GUARD(it.objectType))), '未登记类型漏出');
});

const PALETTE_TYPE_GUARD = (type: string) => ['CONNECTION', 'PLATFORM_LINK', 'RESOURCE', 'CONFIG', 'SOURCE', 'MCP_TOOL', 'MCP_KEY'].includes(type);

test('最近使用映射：未登记类型与重复 key 丢弃', () => {
  const items = recentPaletteItems([
    { objectType: 'CONNECTION', objectKey: 'conn-1', useCount: 3 },
    { objectType: 'CONNECTION', objectKey: 'conn-1', useCount: 3 },
    { objectType: 'SECRET_STORE', objectKey: 's9' },
    { objectType: 'PLATFORM_LINK', objectKey: 'wiki' },
  ]);
  assert.deepEqual(items.map((it) => `${it.objectType}:${it.objectKey}`), [
    'CONNECTION:conn-1',
    'PLATFORM_LINK:wiki',
  ]);
});

test('二级动作清单与常用命令', () => {
  // 2026-11-19 R41：二级动作挂 infra:resource-locator:view 门——全量断言先授权，
  // 并补无权裁剪对照（同源过滤的行为面）；finally 恢复空权限集，不泄漏给同文件其他测试
  try {
    useAuthStore.setState({ permissions: ['infra:resource-locator:view'] });
    assert.deepEqual(secondaryActionsFor(item('CONNECTION', 'c1')).map((a) => a.key), ['open-connections', 'open-resources']);
    assert.deepEqual(secondaryActionsFor(item('PLATFORM_LINK', 'p1')).map((a) => a.key), ['open-platform-links']);
    useAuthStore.setState({ permissions: [] });
    assert.deepEqual(secondaryActionsFor(item('CONNECTION', 'c1')).map((a) => a.key), ['open-connections']);
    assert.deepEqual(secondaryActionsFor(item('PLATFORM_LINK', 'p1')).map((a) => a.key), []);
  } finally {
    useAuthStore.setState({ permissions: [] });
  }
  assert.deepEqual(secondaryActionsFor(item('unknown', 'x')), []);
  assert.ok(EMPTY_STATE_COMMANDS.some((command) => command.label === '只看异常'));
  assert.ok(PALETTE_SYNTAX_HINTS.join(' ').includes('~ 容错'));
  assert.ok(PALETTE_SYNTAX_HINTS.join(' ').includes('空格 AND'));
});

// Task 4：RESOURCE 若返回空数组，二级面板只剩标题、无处可去——「搜到→点开」主流程
// 就断在二级态，onOpenItem 仅剩空态最近使用一条路。此断言钉住该分支不许退回空。
test('RESOURCE 二级动作有唯一出口：打开资源定位抽屉', () => {
  // 2026-11-19 R41：动作挂 view 门（fail-closed 兜底），授权后才可见；finally 恢复空权限集
  try {
    useAuthStore.setState({ permissions: ['infra:resource-locator:view'] });
    assert.deepEqual(
      secondaryActionsFor(item('RESOURCE', 'MYSQL|qa|bond_info')).map((a) => a.key),
      ['open-resource-detail'],
    );
    assert.equal(
      secondaryActionsFor(item('RESOURCE', 'MYSQL|qa|bond_info'))[0].label,
      '打开资源定位抽屉',
    );
  } finally {
    useAuthStore.setState({ permissions: [] });
  }
});

test('keeps RESOURCE groups so the resource palette can render results', () => {
  const groups = visibleResultGroups([
    {
      objectType: 'RESOURCE',
      label: '资源',
      items: [{
        objectType: 'RESOURCE',
        objectKey: 'MYSQL|qa|bond_info',
        title: 'bond_info',
        subtitle: 'qa · MYSQL',
        environment: 'qa',
        productType: 'MYSQL',
      }],
    },
  ]);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
});

test('still drops unknown object types fail-closed', () => {
  const groups = visibleResultGroups([
    { objectType: 'SECRET_STORE', label: '密钥', items: [
      { objectType: 'SECRET_STORE', objectKey: 'k1', title: 't', subtitle: null,
        environment: null, productType: null },
    ] },
  ]);
  assert.equal(groups.length, 0);
});

test('对象类型标签函数覆盖三类已登记类型与未登记回退', () => {
  assert.equal(paletteObjectTypeLabel('CONNECTION'), '连接');
  assert.equal(paletteObjectTypeLabel('PLATFORM_LINK'), '平台链接');
  assert.equal(paletteObjectTypeLabel('RESOURCE'), '资源');
  assert.equal(paletteObjectTypeLabel('SECRET_STORE'), 'SECRET_STORE', '未登记类型原文直出');
});

// 2026-11-21 板块信息打通·CONFIG 分区（后端分区由并行子波落地，前端先行渲染）：
// 标签/色调/二级动作三件套钉住——任一被误删，CONFIG 命中分组就退化为裸枚举值/
// 回退灰/二级空面板，面板比页面少说话。
test('CONFIG 分区三件套：标签「配置」、色调 neutral、二级动作在配置中心检索', () => {
  assert.equal(paletteObjectTypeLabel('CONFIG'), '配置', 'CONFIG 标签应为「配置」');
  // 分类三色 cyan/violet/purple 已被连接/平台链接/资源占满——CONFIG 走唯一未占用的
  // 中性档 neutral（灰），不与既有三类身份色相撞
  assert.equal(paletteObjectTypeTone('CONFIG'), 'neutral');
  assert.equal(paletteObjectTypeTone('CONNECTION'), 'cyan', '既有三类色调不得随迁漂移');
  assert.equal(paletteObjectTypeTone('PLATFORM_LINK'), 'violet');
  assert.equal(paletteObjectTypeTone('RESOURCE'), 'purple');
  const actions = secondaryActionsFor(item('CONFIG', 'order_conn.properties'));
  assert.deepEqual(actions.map((action) => action.key), ['open-config-center']);
  assert.equal(actions[0].label, '在配置中心检索');
  assert.equal(actions[0].permission, undefined, '配置中心页无页级门（403 页内承接），动作不挂门');
});

// 2026-11-21 波8 R166 B4·SOURCE/MCP_TOOL/MCP_KEY 三分区（后端活桥放行）：标签/色调/
// 二级动作/深链四件套钉住——任一被误删，命中分组就退化为裸枚举值/回退灰/二级空面板/死条目。
test('SOURCE/MCP_TOOL/MCP_KEY 三分区四件套：标签、neutral 色调、权限门内动作与深链', () => {
  assert.equal(paletteObjectTypeLabel('SOURCE'), '来源');
  assert.equal(paletteObjectTypeLabel('MCP_TOOL'), 'MCP 工具');
  assert.equal(paletteObjectTypeLabel('MCP_KEY'), 'MCP 密钥');
  // 沿 CONFIG 的 neutral 裁决：复用已占三色会破坏「身份恒定映射」（同色不同身份）
  assert.equal(paletteObjectTypeTone('SOURCE'), 'neutral');
  assert.equal(paletteObjectTypeTone('MCP_TOOL'), 'neutral');
  assert.equal(paletteObjectTypeTone('MCP_KEY'), 'neutral');
  try {
    // SOURCE 挂 resource-locator:view 门（来源页与资源中心同域整页门）
    useAuthStore.setState({ permissions: ['infra:resource-locator:view'] });
    const sourceActions = secondaryActionsFor(item('SOURCE', 'a'.repeat(64)));
    assert.deepEqual(sourceActions.map((action) => action.key), ['open-sources']);
    assert.equal(sourceActions[0].permission, 'infra:resource-locator:view');
    // MCP 两组挂 infra:mcp:overview 门（与 MCP 接入页/后端白名单同串）
    useAuthStore.setState({ permissions: ['infra:mcp:overview'] });
    assert.deepEqual(
      secondaryActionsFor(item('MCP_TOOL', 'infra_connections')).map((action) => action.key),
      ['open-mcp-tool'],
    );
    assert.deepEqual(
      secondaryActionsFor(item('MCP_KEY', 'key-42')).map((action) => action.key),
      ['open-mcp-key'],
    );
    // 无权对照：动作被裁（组本身也由后端权限门挡住，双保险）
    useAuthStore.setState({ permissions: [] });
    assert.deepEqual(secondaryActionsFor(item('SOURCE', 'k')).map((action) => action.key), []);
    assert.deepEqual(secondaryActionsFor(item('MCP_TOOL', 't')).map((action) => action.key), []);
    assert.deepEqual(secondaryActionsFor(item('MCP_KEY', 'k')).map((action) => action.key), []);
  } finally {
    useAuthStore.setState({ permissions: [] });
  }
  // 深链形态：A3 已造 /sources?source=；MCP 两组走接收端 consumeMcpDeepLink 已认的
  // mcp-tool=/mcp-key= 参数名
  assert.equal(paletteDeepLinkUrl(item('SOURCE', 'a'.repeat(64))), `/sources?source=${'a'.repeat(64)}`);
  assert.equal(paletteDeepLinkUrl(item('MCP_TOOL', 'infra_resources')), '/mcp?mcp-tool=infra_resources');
  assert.equal(paletteDeepLinkUrl(item('MCP_KEY', 'key-42')), '/mcp?mcp-key=key-42');
  assert.equal(paletteDeepLinkUrl(item('CONNECTION', 'c1')), null, '已有分发路径的类型不出深链（仍走宿主）');
  assert.equal(paletteDeepLinkUrl(item('SOURCE', '  ')), null, '空 objectKey 不造死链接');
  // 组渲染面：三分区命中经 visibleResultGroups 放行（闭集登记完整——漏登记即整组静默丢弃）
  const groups = visibleResultGroups([
    { objectType: 'SOURCE', label: '来源', items: [item('SOURCE', 's1')] },
    { objectType: 'MCP_TOOL', label: 'MCP 工具', items: [item('MCP_TOOL', 't1')] },
    { objectType: 'MCP_KEY', label: 'MCP 密钥', items: [item('MCP_KEY', 'k1')] },
  ]);
  assert.deepEqual(groups.map((group) => group.objectType), ['SOURCE', 'MCP_TOOL', 'MCP_KEY'],
    '后端放行后三分区必须能在面板渲染（RESOURCE 同理已在上文 keeps RESOURCE groups 钉住）');
});
}

// ── 原 infrastructureQuery.test.ts ────────────────────────────
{
test('serializes array filters as repeated exact field names without bracket aliases', () => {
  const serialized = serializeInfrastructureQuery({
    keyword: '订单%',
    environments: ['uat', 'qa'],
    productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
    pageNum: 2,
    pageSize: 20,
  });
  const params = new URLSearchParams(serialized);

  assert.deepEqual(params.getAll('environments'), ['uat', 'qa']);
  assert.deepEqual(params.getAll('productTypes'), ['MYSQL']);
  assert.deepEqual(params.getAll('resourceTypes'), ['TABLE']);
  assert.equal(params.get('keyword'), '订单%');
  assert.equal(params.get('pageNum'), '2');
  assert.equal(serialized.includes('environments%5B%5D'), false);
  assert.equal(serialized.includes('environments[]'), false);
});

test('omits undefined and empty array values from resource queries', () => {
  assert.equal(serializeInfrastructureQuery({
    keyword: undefined,
    environments: [],
    pageNum: 1,
  }), 'pageNum=1');
});

test('suppresses the global error toast when the page owns error presentation', () => {
  const shouldPresentRequestError = (apiError as unknown as {
    shouldPresentRequestError?: (config?: {
      optionalAuthProbe?: boolean;
      suppressGlobalError?: boolean;
    }) => boolean;
  }).shouldPresentRequestError;

  assert.equal(typeof shouldPresentRequestError, 'function');
  assert.equal(shouldPresentRequestError!({ suppressGlobalError: true }), false);
  assert.equal(shouldPresentRequestError!({ optionalAuthProbe: true }), false);
  assert.equal(shouldPresentRequestError!({}), true);
});
}

// ── 原 infraTerms.test.ts ────────────────────────────
{
const here = path.dirname(fileURLToPath(import.meta.url));
const readSource = (name: string) => name === 'ConnectionsPage.tsx'
  ? connectionsImplementationSource()
  : fs.readFileSync(path.resolve(here, `../src/pages/${name}`), 'utf8');
// Plan2-E1 壳瘦身：连接域组件迁入 features/connections/，字阶断言一并覆盖
const readFeature = (name: string) => fs.readFileSync(
  path.resolve(here, `../src/features/connections/${name}`),
  'utf8',
);

test('infra terms are the single wording for source and readonly verify', () => {
  assert.equal(INFRA_TERMS.source, '来源');
  assert.equal(INFRA_TERMS.refreshSources, '刷新来源');
  assert.equal(INFRA_TERMS.verifyReadonly, '只读验证');
  assert.equal(INFRA_TERMS.verifiedReadonly, '已只读验证');
});

test('all infrastructure page sources avoid drifted wording', () => {
  const pagesDir = path.resolve(here, '../src/pages');
  const files = fs.readdirSync(pagesDir)
    // infraTerms.ts 自身注释合法引用旧词，排除
    .filter((name) => /\.tsx?$/.test(name) && name !== 'infraTerms.ts');
  assert.ok(files.length > 0, 'expected infrastructure page sources to scan');
  for (const name of files) {
    const source = readSource(name);
    assert.doesNotMatch(source, /资源源/, `${name} still uses 资源源`);
    assert.doesNotMatch(source, /实时确认/, `${name} still uses 实时确认`);
    assert.doesNotMatch(source, /验证此连接/, `${name} still uses 验证此连接`);
    assert.doesNotMatch(source, /立即验证/, `${name} still uses 立即验证`);
    assert.doesNotMatch(source, /重新扫描来源/, `${name} still uses 重新扫描来源`);
  }
});

test('worded actions reference the shared terms constants', () => {
  const locator = resourceLocatorImplementationSource();
  assert.match(locator, /INFRA_TERMS\.refreshSources/);
  assert.match(locator, /INFRA_TERMS\.verifyReadonly/);
  const connections = connectionsImplementationSource() + readFeature('DetailDrawer.tsx');
  assert.match(connections, /INFRA_TERMS\.verifyReadonly/);
});
}

// ── 原 sessionExpiredContract.test.ts ────────────────────────────
{
const authStore = stripComments(readFileSync(new URL('../src/store/auth.ts', import.meta.url), 'utf8'));
const request = stripComments(readFileSync(new URL('../src/api/request.ts', import.meta.url), 'utf8'));
const socket = stripComments(readFileSync(new URL('../src/socket/infraSocket.ts', import.meta.url), 'utf8'));
const connectionsPage = stripComments(connectionsImplementationSource());
// 2026-11-13：连接页的横幅条（含 SessionExpiredNotice）下沉到 ConnectionPageChrome。
// 「两页都挂载失效位」的契约不变，只是连接页那一份现在住在这个模块里——按归属读取。
const connectionsChrome = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionPageChrome.tsx', import.meta.url),
  'utf8',
));
const locatorPage = resourceLocatorImplementationSource();
const capabilities = stripComments(readFileSync(new URL('../src/features/connections/connectionCapabilities.ts', import.meta.url), 'utf8'));
const notice = stripComments(readFileSync(new URL('../src/components/SessionExpiredNotice.tsx', import.meta.url), 'utf8'));

test('D1: auth store 持有 sessionExpired 显式态且不持久化', () => {
  assert.match(authStore, /sessionExpired: boolean/);
  assert.match(authStore, /markSessionExpired/);
  // 不持久化：partialize 仍只存 token，页面重开天然复位
  assert.match(authStore, /partialize: \(state\) => \(\{ token: state\.token \}\)/);
});

test('D1: HTTP 401 与 WS 握手 1008 两条路径均置位', () => {
  assert.match(request, /markSessionExpired\(\)/);
  assert.match(socket, /event\.code === 1008/);
});

test('D1: 两页挂载会话失效位，入口守卫优先于连接承诺', () => {
  // 连接页的失效位随横幅条下沉到 ConnectionPageChrome；页面负责把 sessionExpired 传进去。
  assert.match(connectionsChrome, /<SessionExpiredNotice \/>/);
  assert.match(connectionsPage, /<ConnectionPageChrome[\s\S]{0,400}?sessionExpired=\{sessionExpired\}/);
  assert.match(locatorPage, /<SessionExpiredNotice \/>/);
  assert.match(connectionsPage, /if \(sessionExpired\) \{/);
  assert.match(locatorPage, /if \(sessionExpired\) \{/);
  // 「正在重连」承诺删除（token 清空后不再重连，文案必须与行为一致）
  assert.doesNotMatch(connectionsPage, /实时通道正在重连/);
  assert.doesNotMatch(connectionsChrome, /实时通道正在重连/);
  assert.doesNotMatch(locatorPage, /实时通道正在重连/);
  // 禁用理由模块同样不得残留「正在重连」承诺（按钮 tooltip 与同屏 Notice 矛盾且永不兑现）
  assert.doesNotMatch(capabilities, /实时通道正在重连/);
});

test('D1: 失效位无重试类按钮（重试必败=死胡同）', () => {
  assert.match(notice, /门户会话已失效，数据接口与实时通道已暂停/);
  assert.doesNotMatch(notice, /重试|重新加载/);
  // 资源定位页五处「重试」按钮（表元信息/筛选选项/详情/列表错误/定义区 Alert）直发 axios，
  // 失效期间必 401，必须与连接页「重新加载」同模式禁用；计数式防新增入口漏守
  // 1.0.5：定义区（TOPIC 配置/INDEX mapping）重试入口同样带 disabled={sessionExpired}，计数 4→5
  // 2026-11-21 波8 B3：变体对比视图的「对比变体元信息加载失败」重试入口同模式禁用，计数 5→6
  assert.equal((locatorPage.match(/disabled=\{sessionExpired\}/g) || []).length, 6);
});
}

// ── 原 apiError.test.ts ────────────────────────────
{
test('raw axios network wording is flagged for replacement', () => {
  assert.equal(isRawNetworkFailureMessage('timeout of 15000ms exceeded'), true);
  assert.equal(isRawNetworkFailureMessage('Network Error'), true);
  assert.equal(isRawNetworkFailureMessage('只读凭据已过期，请重新验证'), false);
  assert.equal(isRawNetworkFailureMessage('请求未能完成（网络或服务异常），可重试'), false);
});

test('raw axios empty-body status wording is flagged for replacement', () => {
  assert.equal(isRawNetworkFailureMessage('Request failed with status code 500'), true);
});
}

// ── 原 errorStateContract.test.ts ────────────────────────────
{
/**
 * **错误态必须有「出了什么问题 + 怎么办」**（2026-11-15）。
 *
 * <h3>为什么单独为错误态写守卫</h3>
 * 前十几轮改的都是正常态的视觉（字阶、留白、对比度…），**错误态一直没人看**。
 * 而错误态恰恰是「质感」最容易崩的地方：接口一挂，用户看到的是空白还是
 * 一句能照着做的话，决定了他觉得这个产品靠不靠得住。
 *
 * 实测（`verify-error-state.mjs`，让所有 API 返回 500）：
 * 六页在接口全挂时都仍有可用界面，且都给出了可行动指引。
 *
 * <h3>本守卫钉三条</h3>
 * <ol>
 *   <li>六页都必须有失败态的显式呈现（不能白屏、不能永远卡在骨架屏）；</li>
 *   <li>失败态必须给「怎么办」（重试 / 重新加载 / 回门户）；</li>
 *   <li>**必须区分「会话失效」与「网络失败」**——两者的处置完全不同：
 *       前者要回门户重新登录，后者重试即可。混在一起会让用户反复重试一个
 *       永远不会成功的请求。（`ConfigCenterPage` 曾经就缺这条）</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SRC = join(HERE, '..', 'src');

const PAGES = [
  ['连接中心', 'pages/ConnectionsPage.tsx'],
  ['资源中心', 'pages/ResourceLocatorPage.tsx'],
  ['平台链接', 'pages/PlatformLinksPage.tsx'],
  ['接入与规则', 'pages/SourcesPage.tsx'],
  ['服务配置', 'pages/ConfigCenterPage.tsx'],
  ['MCP 接入', 'pages/McpAccessPage.tsx'],
];

test('六页都必须有失败态的显式呈现', () => {
  const missing = [];
  for (const [label, rel] of PAGES) {
    const file = join(SRC, rel);
    assert.ok(existsSync(file), `页面文件不存在：${rel}`);
    const src = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource()
      : stripComments(readFileSync(file, 'utf8'));
    // 至少要有一种失败态呈现：Result / Alert / Failed 状态 / 失败文案
    const hasFailureUi = /<Result|<Alert|ant-alert|Failed|failed|加载失败|请求失败|读取失败|未加载/.test(src);
    if (!hasFailureUi) missing.push(`${label}（${rel}）`);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面没有失败态呈现——接口挂了会白屏或永远卡骨架屏：\n' + missing.join('\n'),
  );
});

test('失败态必须给出「怎么办」', () => {
  const missing = [];
  for (const [label, rel] of PAGES) {
    const src = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource()
      : stripComments(readFileSync(join(SRC, rel), 'utf8'));
    const hasAction = /重试|重新加载|再试|重新读取|重新进入/.test(src);
    if (!hasAction) missing.push(label);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面的失败态没有重试入口——用户只能刷新整个页面：\n' + missing.join('\n'),
  );
});

test('必须区分「会话失效」与「网络失败」（处置完全不同）', () => {
  // 会话失效要回门户重新登录；网络失败重试即可。
  // 混在一起 = 用户反复重试一个永远不会成功的请求。
  //
  // ⚠ 判据演进（两版都不对，这是第三版）：
  //   v1 匹配 /SessionExpiredNotice|sessionExpired|会话已失效|重新进入/
  //      → 删掉横幅后仍因 import 语句而通过（守卫失效）。
  //   v2 要求 `<SessionExpiredNotice />` 出现在 JSX
  //      → 误报：McpToolsPage / SourcesPage 用的是**内联 Result**而不是共享组件，
  //        但那不是缺陷——它们同样明确说了「会话已失效，请回门户重新进入」。
  //   v3（本版）改为验证**行为契约**：会话失效时必须有明确的「回门户」指引。
  //      「用不用某个组件」是实现选择，「有没有说清怎么办」才是契约。
  const missing = [];
  for (const [label, rel] of PAGES) {
    const src = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource() + stripComments(readFileSync(
        new URL('../src/features/connections/ConnectionPageChrome.tsx', import.meta.url),
        'utf8',
      ))
      : rel === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
        : stripComments(readFileSync(join(SRC, rel), 'utf8'));
    // 两种合法实现：共享组件（会话横幅 / 权限状态结果），或内联文案里明确指向「回门户 / 重新进入」
    const usesSharedComponent = /<SessionExpiredNotice[^>]*\/?>|<PermissionStateResult[^>]*\/?>/.test(src);
    const hasInlineGuidance = /会话已失效[\s\S]{0,40}(回|重新进入)|回到门户|从门户/.test(src);
    if (!usesSharedComponent && !hasInlineGuidance) missing.push(`${label}（${rel}）`);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面没有给出「会话失效 → 回门户重新进入」的指引——'
      + '登录过期时用户会反复重试一个永不成功的请求：\n' + missing.join('\n'),
  );
});

test('错误态验证脚本存在且能构造真实失败', () => {
  const script = join(HERE, '..', 'scripts', 'verify-error-state.mjs');
  assert.ok(existsSync(script), '缺少 scripts/verify-error-state.mjs');
  const src = stripComments(readFileSync(script, 'utf8'));
  // 必须排在 demo 数据层之后接管 XHR（否则会被它的合成数据绕过）
  assert.match(
    src,
    /XMLHttpRequest/,
    '错误态脚本必须接管 XMLHttpRequest——axios 走这条，只换 fetch 无效',
  );
  assert.match(
    src,
    /DOMContentLoaded[\s\S]{0,200}setTimeout/,
    '错误态脚本必须排在 demo 数据层之后（DOMContentLoaded + setTimeout 0），否则被绕过',
  );
  assert.match(src, /status['"]?\s*[,:]\s*500|define\('status',\s*500\)/, '脚本没有真的返回 500');
});
}

// ── 原 highlightText.test.ts（2026-12-03 收编到 utils/highlightText） ──
{
/**
 * 分词逻辑直测。切分纯函数住在 .ts（node --test 直测；此前放 .tsx 需要截源码 +
 * data: URL 动态加载，收编后不再需要）。
 */
const { highlightSegments } = await import('../src/utils/highlightText.ts');

test('整串字面优先：snake_case 关键词连下划线整段点亮', () => {
  const segments = highlightSegments('com_filter_result_10', 'com_filter_result');
  const hits = segments.filter((s) => s.hit);
  // 恰好一段命中，且段文本保留下划线（不再被拆成 com/filter/result 三段）
  assert.equal(hits.length, 1);
  assert.equal(hits[0].text, 'com_filter_result');
  // 各段拼回等于原文，不丢字符
  assert.equal(segments.map((s) => s.text).join(''), 'com_filter_result_10');
});

test('整串命中大小写不敏感', () => {
  const segments = highlightSegments('com_filter_result_10', 'COM_Filter');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['com_filter']);
});

test('整串不命中回落分词：长词优先吞并内部短词位置', () => {
  const segments = highlightSegments('nacos config 启动', 'na nacos');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  // 命中段集合只能是分词结果 {'na','nacos'} 之一；'na' 只出现在 'nacos' 内部、
  // 被长词优先匹配吞并不单独点亮（旧版语义保留：不排序只会点亮 'na' 即高亮残缺）
  assert.deepEqual(hits, ['nacos']);
  assert.ok(hits.every((h) => h === 'na' || h === 'nacos'));
});

test('keyword 为空/纯空白：整串单段不点亮', () => {
  for (const keyword of ['', '   ', null, undefined]) {
    assert.deepEqual(
      highlightSegments('com_filter_result_10', keyword),
      [{ text: 'com_filter_result_10', hit: false }],
    );
  }
});

test('单字面量 "_"：走整串路径点亮每个下划线', () => {
  const segments = highlightSegments('com_filter_result_10', '_');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['_', '_', '_']);
  assert.equal(segments.map((s) => s.text).join(''), 'com_filter_result_10');
});

test('整串路径对正则元字符关键词转义，不炸不误匹配', () => {
  const segments = highlightSegments('count(v1)', 'count(v1)');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['count(v1)']);
});
}

// ── 原 searchFocus.test.ts ────────────────────────────
{
test('isEditableTarget recognises form controls and plain areas', () => {
  // 以 tagName 判定为最小契约；DOM 实例判定在浏览器侧生效
  assert.equal(isEditableTarget({ tagName: 'INPUT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'TEXTAREA' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'SELECT' } as never), true);
  assert.equal(isEditableTarget({ tagName: 'DIV' } as never), false);
  assert.equal(isEditableTarget(null), false);
});

test('shouldAutoSelectKeyword only when url prefilled a keyword', () => {
  assert.equal(shouldAutoSelectKeyword('mysql'), true);
  assert.equal(shouldAutoSelectKeyword('  '), false);
  assert.equal(shouldAutoSelectKeyword(''), false);
  assert.equal(shouldAutoSelectKeyword(undefined), false);
});

test('bindSlashFocus focuses on slash and respects editable targets, overlays and modifiers', () => {
  const listeners: Array<(event: unknown) => void> = [];
  const originalWindow = (globalThis as Record<string, unknown>).window;
  const originalDocument = (globalThis as Record<string, unknown>).document;
  (globalThis as Record<string, unknown>).window = {
    addEventListener: (_type: string, fn: (event: unknown) => void) => listeners.push(fn),
    removeEventListener: () => undefined,
  };
  let overlayOpen = false;
  (globalThis as Record<string, unknown>).document = {
    querySelector: () => (overlayOpen ? {} : null),
  };
  try {
    let focused = 0;
    const selectedInput = { focus: () => { focused += 1; } };
    const unbind = bindSlashFocus(() => selectedInput as never);
    assert.equal(listeners.length, 1);
    const fire = (event: Record<string, unknown>) => listeners[0]({
      preventDefault: () => undefined,
      ...event,
    });

    // 普通区域按 / → 聚焦
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 输入控件内按 / → 不抢
    fire({ key: '/', target: { tagName: 'INPUT' } });
    assert.equal(focused, 1);
    // 修饰键组合 → 不抢
    fire({ key: '/', ctrlKey: true, target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 浮层打开 → 不抢
    overlayOpen = true;
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 1);
    // 浮层关闭恢复
    overlayOpen = false;
    fire({ key: '/', target: { tagName: 'DIV' } });
    assert.equal(focused, 2);
    unbind();
  } finally {
    (globalThis as Record<string, unknown>).window = originalWindow;
    (globalThis as Record<string, unknown>).document = originalDocument;
  }
});
}

// ── 原 searchSyntax.test.ts ────────────────────────────
{
test('plain keyword is default mode', () => {
  assert.deepEqual(parseSearchSyntax('bond'), { kind: 'plain', value: 'bond' });
});

test('multi-word is all-match (AND)', () => {
  assert.deepEqual(parseSearchSyntax('bond user'), { kind: 'all', value: 'bond user' });
});

test('wildcard keeps raw and flags mode', () => {
  assert.deepEqual(parseSearchSyntax('qa_*bond'), { kind: 'wildcard', value: 'qa_*bond' });
});

test('~ prefix flags fuzzy and strips marker', () => {
  assert.deepEqual(parseSearchSyntax('~bond'), { kind: 'fuzzy', value: 'bond' });
});

test('blank collapses to empty', () => {
  assert.deepEqual(parseSearchSyntax('   '), { kind: 'empty', value: '' });
});

test('labels cover all kinds', () => {
  for (const kind of ['empty', 'plain', 'all', 'wildcard', 'fuzzy'] as const) {
    assert.ok(typeof SYNTAX_LABELS[kind] === 'string');
  }
});

test('mergeSuggestions keeps the first item per label', () => {
  assert.deepEqual(
    mergeSuggestions([
      { key: 'a', label: 'bond-user', extra: 'MySQL · prod' },
      { key: 'b', label: 'bond-user', extra: 'MySQL · uat' },
      { key: 'c', label: 'bond-order' },
    ]),
    [
      { key: 'a', label: 'bond-user', extra: 'MySQL · prod' },
      { key: 'c', label: 'bond-order' },
    ],
  );
});

test('mergeSuggestions tolerates empty input', () => {
  assert.deepEqual(mergeSuggestions([]), []);
});

test('shouldSubmitKeywordOnEnter intercepts Enter only when suggestions are open and un-navigated', () => {
  // W3 Task 15（Task 14 审查 I1，守卫自旧 ResourceLocatorPage 移植）：
  // rc-select combobox 输入后「单选回显」effect 会把首个 startsWith 建议设为 active，
  // defaultActiveFirstOption={false} 管不住；未导航时 Enter 的心智是「搜索我打的词」。
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 0, navigated: false }), false);
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 0, navigated: true }), false);
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 3, navigated: false }), true);
  // 导航过 = 用户明确指向某个建议，放行 rc-select 选中行为（AutoComplete 标准心智）
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 3, navigated: true }), false);
});
}
