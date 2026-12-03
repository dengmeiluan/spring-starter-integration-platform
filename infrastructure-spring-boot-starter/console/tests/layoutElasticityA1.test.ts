import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * R159 布局弹性（工蚁 A1）守卫：下拉弹层自适应、截断兜底 title、死宽改弹性、
 * 明细表列宽拖拽、分组标签列变量化、深链重读。每条都先过 stripComments——
 * 注释里写着「popupMatchSelectWidth」不算数，只有代码里有才算。
 */
const read = (rel: string) => stripComments(readFileSync(
  new URL(rel, import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

const groupDiff = read('../src/features/config-center/GroupDiffDrawer.tsx');
const configDiff = read('../src/features/config-center/ConfigDiffDrawer.tsx');
const detailDrawer = read('../src/features/connections/DetailDrawer.tsx');
const batchBar = read('../src/features/connections/ConnectionBatchBar.tsx');
const chrome = read('../src/features/connections/ConnectionPageChrome.tsx');
const exportDrawer = read('../src/features/connections/ExportDrawer.tsx');
const resourceColumns = read('../src/features/resource-locator/resourceColumns.tsx');
const distribution = read('../src/features/resource-locator/ResourceDistributionDrawers.tsx');
const linksPage = read('../src/pages/PlatformLinksPage.tsx');
const editModal = read('../src/pages/PlatformLinkEditModal.tsx');
const searchBox = read('../src/components/SearchBox.tsx');
const connectionsCss = read('../src/styles/connections.css');
const platformLinksCss = read('../src/styles/platform-links.css');

test('G1 整组对比的目标命名空间下拉：弹层自适应 + option 挂 title', () => {
  assert.match(groupDiff, /popupMatchSelectWidth=\{false\}/, '弹层宽度应放宽到选项实际宽');
  assert.match(groupDiff, /title: item\.namespaceId/, 'option 应挂 title 供悬停看全长命名空间 ID');
});

test('G2 单文件对比的目标环境下拉：同款弹层自适应 + option title', () => {
  // K2F 判例（手动指定 Data ID）原有 1 处，G2 之后至少 2 处
  const count = (configDiff.match(/popupMatchSelectWidth=\{false\}/g) || []).length;
  assert.ok(count >= 2, `popupMatchSelectWidth={false} 应至少 2 处（含 K2F 判例），实际 ${count}`);
  assert.match(
    configDiff,
    /options=\{namespaceOptions\.map\(\(opt\) => \(\{ \.\.\.opt, title: opt\.label \}\)\)\}/,
    '目标环境 options（props 传入）应在渲染处补 title',
  );
});

test('C1 连接详情折叠头摘要：截断时有原生 title 兜底', () => {
  assert.match(
    detailDrawer,
    /<span className="connection-drawer-fold-hint" title=\{text\}>/,
    'fold-hint 被 CSS max-width+ellipsis 截断后，title 是看全文的最低成本出口',
  );
});

test('C3 批量栏主 Provider / Provider 策略两个下拉：弹层自适应 + option title', () => {
  const count = (batchBar.match(/popupMatchSelectWidth=\{false\}/g) || []).length;
  assert.equal(count, 2, '两个 Select 都应放宽弹层');
  assert.match(
    batchBar,
    /options=\{props\.providerOptions\.map\(\(opt\) => \(\{ \.\.\.opt, title: opt\.label \}\)\)\}/,
    '主 Provider options（props 传入）应在渲染处补 title',
  );
  // 策略下拉是内联 options，两支都应带 title
  assert.match(batchBar, /value: 'PREFER_WITH_FALLBACK', title: '优先目标，缺失时回退'/);
  assert.match(batchBar, /value: 'ONLY_PREFERRED', title: '仅保留目标 Provider'/);
});

test('C4 任务阶段签：ellipsis 截断时悬停可看全文', () => {
  assert.match(chrome, /title=\{label\}/, 'connection-job-stages 阶段签应挂 title');
});

test('C5 本地调试动作列：死宽改弹性（可收缩 + 保底宽）', () => {
  assert.ok(
    !connectionsCss.includes('flex: 0 0 176px'),
    'flex: 0 0 176px 死宽应已改弹性（0 1 + min-width）',
  );
  assert.match(connectionsCss, /flex: 0 1 176px;/);
  assert.match(connectionsCss, /min-width: 148px;/, '压缩保底：按钮短语仍可读');
});

test('C2 导出预检明细表：7 列接 useColumnWidths（列宽拖拽记忆 + scroll.x 联动）', () => {
  // 2026-12-01：表格本体收编 ConsoleTableSurface——记忆/拖拽/列序锚由引擎注入，
  // 本页保留注册表与受控宽度（同一意图，新载体）。
  const surface = readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  );
  assert.match(surface, /'data-resizable': widthKey/, '引擎需给列头挂 data-resizable（全局手柄 CSS 消费）');
  assert.match(exportDrawer, /useColumnWidths\('infra\.connections\.exportPreflightColWidths\.v1'\)/);
  assert.match(exportDrawer, /scroll=\{\{ x: preScrollX, y: 240 \}\}/, '横向滚动宽应随列宽记忆联动');
  assert.match(exportDrawer, /<ConsoleTableSurface</, '明细表应走统一表格表面');
  // 7 个注册表键全部被消费（width + onHeaderCell 成对）
  const keys = ['connection', 'provider', 'product', 'refs', 'compat', 'preview', 'category'];
  for (const key of keys) {
    const uses = (exportDrawer.match(new RegExp(`pre\\|${key}`, 'g')) || []).length;
    assert.ok(uses >= 2, `pre|${key} 应同时出现在注册表与列定义（至少 2 处），实际 ${uses}`);
  }
  // 固定宽不得回流：明细表列宽不再写死 268
  assert.ok(!exportDrawer.includes('width: 268,'), '连接列不应再写死 268px');
});

test('R168/R213 导出预检明细表拖拽并入统一手柄：可见手柄 + 右侧让位 + ←/→/Home', () => {
  // 2026-12-01：手柄/让位/键盘全部下沉 ConsoleTableSurface，页面只受控注入宽度与复位。
  const surface = readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  );
  assert.match(surface, /createHeaderResizeCell\(/, '应使用统一表头手柄工厂');
  assert.match(surface, /beginTableColumnResize\(/, '鼠标拖拽应走统一右侧让位');
  assert.match(surface, /yieldedPanelWidths\(/, '键盘调宽应按声明列序让位（固定列隔离）');
  assert.match(surface, /const step = event\.shiftKey \? 24 : 8;/, '键盘步长 ←/→ ±8、Shift ±24');
  assert.match(surface, /event\.key === 'Home'[\s\S]{0,120}resetWidth\(key\)/, 'Home 复位该列偏好');
  assert.match(exportDrawer, /onWidthsChange=\{setPreColumnWidths\}/, '需批量写入让位列');
  assert.match(exportDrawer, /onWidthReset=\{resetPreColWidth\}/, '复位应回写页面记忆');
  assert.doesNotMatch(exportDrawer, /role: 'separator'/, 'th 不再自带 separator（语义已在手柄）');
});

test('导出预检空态与全站同款：EmptyState compact', () => {
  // 2026-12-01：空态改由统一表面的 emptyText 注入（仍是同一 EmptyState compact）。
  assert.match(exportDrawer, /emptyText=\{<EmptyState compact description="暂无数据" \/>\}/, '空明细应走共享 EmptyState');
});

test('ExportDrawer 裸 Tag 收编：antd Tag 退场，计数走 tabular-nums', () => {
  assert.ok(!exportDrawer.includes('<Tag'), '裸 antd Tag 应全部收编为 SemanticTag');
  assert.ok(!/\bTag,/.test(exportDrawer.split('\n')[1] ?? ''), 'antd Tag import 应已移除');
  const nums = (exportDrawer.match(/fontVariantNumeric: 'tabular-nums'/g) || []).length;
  assert.ok(nums >= 2, `「唯一 N / 来源引用 N」两处计数应走 tabular-nums，实际 ${nums}`);
});

test('R1 资源类型 / 产品列胶囊：截断时有 title 看全名', () => {
  assert.match(resourceColumns, /title=\{resourceTypeLabel\(record\.resourceType\)\}/);
  assert.match(resourceColumns, /title=\{productTypeLabel\(value\)\}/);
});

test('R2 跨源同源组组名：ellipsis 换 tooltip 模式', () => {
  assert.match(
    distribution,
    /ellipsis=\{\{ tooltip: group\.displayName \}\}/,
    '组名截断后应能悬停看全文，而非只有 maxWidth 兜底',
  );
});

test('P1 平台链接分组标签列：列宽变量化 + 拖拽手柄 + 组名 title', () => {
  assert.match(
    platformLinksCss,
    /grid-template-columns: var\(--platform-links-group-col, 148px\) minmax\(0, 1fr\)/,
    '标签列死宽应改 CSS 变量',
  );
  assert.ok(
    !platformLinksCss.includes('grid-template-columns: 148px'),
    '148px 死宽声明不应残留',
  );
  assert.match(platformLinksCss, /\.platform-links-group-handle/, '应有拖拽手柄样式（cc-col-handle 同配方）');
  assert.match(linksPage, /title=\{group\.group \|\| '未分组'\}/, '组名应挂 title');
  assert.match(linksPage, /platform-links-group-handle/, '页面应渲染手柄');
  assert.match(linksPage, /value=\{groupColWidth\}/, '手柄应带当前值绑定（SplitterHandle）');
  assert.match(
    linksPage,
    /window\.localStorage\.getItem\('infra\.platform-links\.groupColWidth\.v1'\)/,
    '列宽应持久化记忆',
  );
});

test('P3 编辑弹窗环境 AutoComplete：与分组字段同口径的弹层自适应', () => {
  const count = (editModal.match(/popupMatchSelectWidth=\{false\}/g) || []).length;
  assert.equal(count, 2, '分组 + 环境两个字段都应放宽弹层');
});

test('B4 平台链接页深链：?q= 接 usePageUrlParamSync（KeepAlive 二次进入重读）', () => {
  assert.match(linksPage, /usePageUrlParamSync\(\{/);
  // R188 入线成环随迁：认领键集 q → q+env（连接中心面板带 ?env= 深链二次进入同样要重读）
  assert.match(linksPage, /keys: \['q', 'env'\]/, '认领键集认 q 与 env');
  assert.match(linksPage, /routeHash: '#\/platform-links'/);
  // 回写 effect 末尾必须对齐 consumed，否则页内改词后同词深链被静默吞掉
  assert.match(linksPage, /refreshConsumed\(\);/);
});

test('X1 全局搜索建议弹层：480 定宽改自适应，窄视口钳制仍由 maxWidth 承担', () => {
  assert.ok(!searchBox.includes('popupMatchSelectWidth={480}'), '480 定宽应已移除');
  assert.match(searchBox, /popupMatchSelectWidth=\{false\}/);
  assert.match(
    searchBox,
    /maxWidth: 'calc\(100vw - 16px\)'/,
    'W-P2#1 的窄视口钳制（dropdownStyle.maxWidth）必须保留',
  );
});
