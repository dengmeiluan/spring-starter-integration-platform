import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { PREF_KEYS } from '../src/features/prefsKeys.ts';
import { connectionEmptyState } from '../src/features/connections/connectionsView.ts';

/*
 * 2026-11-22 波14 W-A5（前端·连接中心域）六件回归锁：
 *
 * 1. **验证历史展开出口**：detail-drawer.css 的 .connection-verification-history-list
 *    max-height 280 写死——展开态（is-expanded + 偏好键 infra.conn.verificationHistoryExpanded.v1）
 *    解除上限；出口钮常驻（≤10 条时 280 上限仍裁内容，出口只换文案）。
 * 2. **DDL 预览展开出口**：.infra-ddl-text（全站 DDL 类）max-height 420——只挂可选
 *    修饰类 .is-expanded（ExportDrawer 私有），其它消费点（平台链接/资源页 DDL 卡片）
 *    行为零变化；**独立键** infra.conn.ddlExpanded.v1（与验证历史各自记键，裁决写在
 *    ExportDrawer 源码注释）。
 * 3. **预检计数 tabular-nums**：去重预览七格 + 分类计数格的 strong 值（预检重跑/轮询
 *    时两位变三位横向抖动）。
 * 4. **⌘K CONFIG 分支收口**：不再手拼 `${CONFIG_CENTER_PATH}?cc-kw=`——走
 *    buildConfigCenterUrl 单源构造器 + CONNECTION_TO_CONFIG_FROM + postMessage 双轨。
 * 5. **连接空态指路**：no-snapshot →「刷新来源」（页面注入，权限门控隐藏/禁用同
 *    ConnectionHealthBand 口径）；快照在但零连接 →「去接入与规则确认来源」
 *    （buildSourcesUrl + 双轨，组件自持导航）。
 * 6. **detail 数字档**：renderSafeDetailValue 出口对纯数字值（Number.isFinite(Number(v))，
 *    非 mono）挂 .connection-detail-number 染 var(--infra-type-number)——"true"/"-"/掩码
 *    串形态不染（Number('true')=NaN 天然挡）。
 */

const read = (url: string) => stripComments(
  readFileSync(new URL(url, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const page = read('../src/pages/ConnectionsPage.tsx');
const exportDrawer = read('../src/features/connections/ExportDrawer.tsx');
const connectionsTable = read('../src/features/connections/ConnectionsTable.tsx');
const tableRegion = read('../src/features/connections/ConnectionTableRegion.tsx');
const detailDrawerCss = read('../src/styles/detail-drawer.css');
const platformLinksCss = read('../src/styles/platform-links.css');
const connectionsCss = read('../src/styles/connections.css');

/* ══ 1. 验证历史展开出口 ═════════════════════════════════════════════════════ */

test('验证历史：CSS 280 内滚保留默认档，is-expanded 解除上限', () => {
  assert.match(
    detailDrawerCss,
    /\.connection-verification-history-list \{[^}]*max-height: 280px;[^}]*overflow-y: auto;/,
    '默认档必须是 280 内滚（收起态紧凑性是既有裁决，展开只是出口不是默认）',
  );
  assert.match(
    detailDrawerCss,
    /\.connection-verification-history-list\.is-expanded \{[^}]*max-height: none;[^}]*overflow-y: visible;/,
    'is-expanded 必须解除 max-height（内滚交给抽屉 body）',
  );
});

test('验证历史：页面消费偏好键 + is-expanded 类 + aria-expanded 出口钮', () => {
  assert.match(page, /useExpandedPreference\('infra\.conn\.verificationHistoryExpanded\.v1'\)/, '展开态必须落偏好键（跨会话记忆）');
  assert.match(
    page,
    /className=\{`connection-verification-history-list\$\{historyExpanded \? ' is-expanded' : ''\}`\}/,
    '列表类名必须按展开态挂 is-expanded',
  );
  // 出口钮常驻：≤10 条时 280 上限仍会裁掉约第 3 条起的内容——出口只换文案，不消失。
  // 波15 W-B4 随迁：出口钮换范式 B（antd Button text/small，ResourceDistributionDrawers
  // 矩阵行基准）——mcp-link-button 退役，锚点改按出口钮处理器定位。
  const toggleAnchor = page.indexOf('onClick={toggleHistoryExpanded}');
  const toggleBlock = page.slice(Math.max(0, toggleAnchor - 500), toggleAnchor + 500);
  assert.ok(toggleAnchor >= 0, '找不到验证历史出口钮');
  assert.ok(toggleBlock.includes('aria-expanded={historyExpanded}'), '出口钮必须带 aria-expanded');
  assert.match(toggleBlock, /type="text"/, '出口钮必须是 antd text Button（范式 B）');
  assert.match(toggleBlock, /size="small"/, '出口钮必须 small 档（范式 B）');
  assert.ok(!page.includes('mcp-link-button'), 'mcp-link-button（MCP 页主色跨域借用）必须退役');
  assert.match(page, /'展开（不限高）'/, '≤10 条时出口文案换成「展开（不限高）」而不是消失');
});

/* ══ 2. DDL 预览展开出口 ═════════════════════════════════════════════════════ */

test('DDL 预览：全站类默认 420 不动，is-expanded 是可选修饰类', () => {
  assert.match(
    platformLinksCss,
    /\.infra-ddl-text \{[^}]*max-height: 420px;[^}]*overflow-y: auto;/,
    '基类默认档必须保持 420（平台链接/资源页等其它消费点行为零变化）',
  );
  assert.match(
    platformLinksCss,
    /\.infra-ddl-text\.is-expanded \{[^}]*max-height: none;[^}]*overflow-y: visible;/,
    'is-expanded 修饰类解除上限（ExportDrawer 私有挂载）',
  );
});

test('DDL 预览：ExportDrawer 消费独立键（与验证历史各自记键的裁决落地）', () => {
  assert.match(exportDrawer, /useExpandedPreference\('infra\.conn\.ddlExpanded\.v1'\)/, 'DDL 展开必须落独立偏好键');
  assert.match(
    exportDrawer,
    /className=\{`infra-ddl-text\$\{ddlExpanded \? ' is-expanded' : ''\}`\}/,
    'pre 必须按展开态挂 is-expanded',
  );
  assert.ok(exportDrawer.includes('aria-expanded={ddlExpanded}'), '出口钮必须带 aria-expanded');
  // 裁决钉死：两处不得共用一键（不同抽屉、诉求互不相关——详见 ExportDrawer 源码注释）
  assert.ok(!page.includes('infra.conn.ddlExpanded.v1'), '验证历史消费点不得复用 DDL 键');
  assert.ok(!exportDrawer.includes('infra.conn.verificationHistoryExpanded.v1'), 'DDL 消费点不得复用验证历史键');
});

test('两把新偏好键已登记 prefsKeys（键注入型 setItem 字面量扫描抓不到）', () => {
  const registered = new Set(PREF_KEYS.map((entry) => entry.key));
  assert.ok(registered.has('infra.conn.verificationHistoryExpanded.v1'), '验证历史展开键未登记');
  assert.ok(registered.has('infra.conn.ddlExpanded.v1'), 'DDL 展开键未登记');
});

/* ══ 3. 预检计数 tabular-nums ═══════════════════════════════════════════════ */

test('预检计数：去重七格与分类计数格 strong 值 tabular-nums（轮询不横向抖动）', () => {
  assert.match(
    connectionsCss,
    /\.connection-preflight-dedup strong \{[^}]*font-variant-numeric: tabular-nums;/,
    '去重预览七格 strong 缺 tabular-nums（.infra-panel-cell 判例）',
  );
  assert.match(
    connectionsCss,
    /\.connection-preflight-counts strong \{[^}]*font-variant-numeric: tabular-nums;/,
    '分类计数格 strong 缺 tabular-nums',
  );
});

/* ══ 4. ⌘K CONFIG 分支收口 ═══════════════════════════════════════════════════ */

test('⌘K CONFIG 分支：单源构造器 + from + postMessage 双轨（不再手拼 cc-kw）', () => {
  assert.doesNotMatch(page, /CONFIG_CENTER_PATH\?cc-kw=/, '不得手拼配置中心深链（编码/路径口径绕开单源）');
  assert.doesNotMatch(page, /import [^;]*CONFIG_CENTER_PATH[^;]*from '\.\/crossModuleNav'/, '路径常量由 buildConfigCenterUrl 内部持有，页面不再直接依赖');
  const configBranch = page.slice(page.indexOf("item.objectType === 'CONFIG'"), page.indexOf("item.objectType === 'CONFIG'") + 500);
  assert.ok(configBranch.includes('buildConfigCenterUrl({ keyword: item.title.trim(), from: CONNECTION_TO_CONFIG_FROM })'), '必须走 buildConfigCenterUrl 且带连接中心 from 常量');
  assert.match(page, /postCrossModuleNavToHost\(url\);\s*navigate\(url\);/, '跳转必须走 postMessage + navigate 双轨（IAB 嵌入下 shim 跳转 query 会丢）');
  assert.match(page, /CONNECTION_TO_CONFIG_FROM, type ConnectionColumnRenderers \}/, 'from 常量必须复用 connectionColumnRenderers 的导出（与行菜单/抽屉 footer 同源）');
});

/* ══ 5. 连接空态指路 ═════════════════════════════════════════════════════════ */

test('空态动作数据：no-snapshot→刷新来源，零连接→去 Sources（行为级）', () => {
  const noSnapshot = connectionEmptyState({ snapshotVersion: '', keyword: '', activeFilterCount: 0 });
  assert.deepEqual(noSnapshot.actions, ['refresh-sources'], '尚未生成快照：给本页刷新来源出口');

  const emptySnapshot = connectionEmptyState({ snapshotVersion: 'v-1', keyword: '', activeFilterCount: 0 });
  assert.deepEqual(emptySnapshot.actions, ['open-sources'], '快照在但零连接：指路接入与规则页确认来源配置');

  const filtered = connectionEmptyState({ snapshotVersion: 'v-1', keyword: 'kafka', activeFilterCount: 1 });
  assert.equal(filtered.actions, undefined, '筛选空态不带 actions（「清除全部筛选」已是主出口）');

  const failed = connectionEmptyState({ snapshotVersion: '', keyword: '', activeFilterCount: 0, listLoadFailed: true });
  assert.equal(failed.actions, undefined, '加载失败空态不带 actions（让位给错误位的重新加载）');
});

test('空态按钮渲染：刷新钮注入式（权限隐藏/禁用+原因），Sources 钮组件自持双轨', () => {
  assert.match(connectionsTable, /onRefreshSources\?: \(\) => void;/, '刷新出口必须可注入（undefined=页面按权限隐藏）');
  const refreshBtn = connectionsTable.slice(
    connectionsTable.indexOf("emptyState.actions.includes('refresh-sources')"),
    connectionsTable.indexOf("emptyState.actions.includes('refresh-sources')") + 900,
  );
  assert.ok(refreshBtn.includes('connection-quick-action-guard'), '禁用原因 Tooltip 必须挂 guard span（disabled 按钮不派发鼠标事件）');
  assert.ok(refreshBtn.includes('disabled={props.refreshSourcesDisabled}'), '刷新钮必须受注入的禁用态控制');
  // Sources 跳转：自持导航 + 双轨（postMessage 白名单含 SOURCES_PATH）
  assert.match(
    connectionsTable,
    /const url = buildSourcesUrl\(''\);\s*postCrossModuleNavToHost\(url\);\s*navigateInConsole\(url\);/,
    'Sources 钮必须走 buildSourcesUrl + postMessage + shim navigate 双轨',
  );
  // 页面侧注入与 ConnectionHealthBand 同口径
  assert.match(
    page,
    /onRefreshSources=\{canRefreshConnections \? \(\) => void startLongJob\('REFRESH'\) : undefined\}/,
    '页面必须按 canRefreshConnections 门控注入（无权限隐藏）',
  );
  assert.match(page, /refreshSourcesHint=\{connectionRefreshHint\(/, '禁用原因必须走 connectionRefreshHint 单源');
  // 区域壳只做透传（props 声明 + 转发，不重复业务）
  assert.match(tableRegion, /onRefreshSources=\{table\.onRefreshSources\}/, '区域壳必须透传刷新出口');
});

/* ══ 6. detail 数字档 ════════════════════════════════════════════════════════ */

test('detail 数字档：纯数字值染 var(--infra-type-number)，非数字/坐标不染', () => {
  assert.match(
    page,
    /const numericValue = !mono && Boolean\(normalized\) && Number\.isFinite\(Number\(normalized\)\);/,
    '判定必须收敛在 renderSafeDetailValue 出口：非 mono + 非空 + isFinite(Number(v))——"true"/"-"（NaN）与空串天然不染',
  );
  assert.match(
    page,
    /className=\{numericValue \? 'connection-detail-number' : undefined\}/,
    '命中值挂 .connection-detail-number（坐标 mono 档不重复挂色）',
  );
  assert.match(
    detailDrawerCss,
    /\.connection-detail-copy \.connection-detail-number \{[^}]*color: var\(--infra-type-number\);/,
    '色值必须走 --infra-type-number token（与 .infra-type-tag[data-tone=number] 同源）',
  );
});
