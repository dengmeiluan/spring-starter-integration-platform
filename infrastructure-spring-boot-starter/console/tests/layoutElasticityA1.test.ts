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
const searchBox = read('../src/components/SearchInput.tsx');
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

test('C2 导出预检明细表：7 列接 ConsoleTable 列宽记忆与拖拽', () => {
  // 2026-12-07：全站表格收编为唯一组件 ConsoleTable——列宽记忆（useColumnWidths）、
  // 拖拽手柄与键盘调宽均由引擎内建，ExportDrawer 声明 storageKey + 7 列 widthKey。
  const surface = readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  );
  assert.match(surface, /'data-resizable': widthKey/, '引擎需给列头挂 data-resizable（全局手柄 CSS 消费）');
  assert.match(surface, /useColumnWidths\(storageKey \?\? `infra\.consoleTable\.\$\{tableId\}\.colWidths\.v1`\)/);
  assert.match(exportDrawer, /storageKey="infra\.connections\.exportPreflightColWidths\.v1"/);
  assert.match(exportDrawer, /scroll=\{\{ x: 'max-content', y: 240 \}\}/, '横向滚动宽应自适应内容并保留纵向 240px');
  assert.match(exportDrawer, /<ConsoleTable</, '明细表应走统一表格组件 ConsoleTable');
  // 7 个列宽键全部在列定义中声明（由 ConsoleTable 统一注入宽度与手柄）
  const keys = ['connection', 'provider', 'product', 'refs', 'compat', 'preview', 'category'];
  for (const key of keys) {
    assert.match(exportDrawer, new RegExp(`widthKey:\\s*'pre\\|${key}'`), `pre|${key} 应在列定义中声明 widthKey`);
  }
});

test('R168/R213 导出预检明细表拖拽并入统一手柄：可见手柄 + 右侧让位 + ←/→/Home', () => {
  // 2026-12-07：手柄/让位/键盘全部下沉 ConsoleTable，页面传入 storageKey 由引擎托管记忆与复位。
  const surface = readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  );
  assert.match(surface, /createHeaderResizeCell\(/, '应使用统一表头手柄工厂');
  assert.match(surface, /beginTableColumnResize\(/, '鼠标拖拽应走统一列宽引擎');
  assert.match(surface, /event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight'/, '键盘调宽应由统一引擎提供');
  assert.match(surface, /const step = event\.shiftKey \? 24 : 8;/, '键盘步长 ←/→ ±8、Shift ±24');
  assert.match(surface, /event\.key === 'Home'[\s\S]{0,120}resetWidth\(key\)/, 'Home 复位该列偏好');
  assert.match(surface, /\(onWidthsChange \?\? owned\.setColumnWidths\)\(next\)/, '引擎应批量写入让位列');
  assert.match(surface, /\(onWidthReset \?\? owned\.resetColumnWidth\)\(key\)/, '引擎复位应回写记忆');
  assert.match(exportDrawer, /storageKey="infra\.connections\.exportPreflightColWidths\.v1"/, 'ExportDrawer 应接入独立列宽记忆键');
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

test('P1 平台链接横向表格弹性：ConsoleTable 列宽记忆 + fitToContainer + 顶部分组胶囊 title', () => {
  // 2026-12-08：旧 148px 左侧分组标签列与卡片堆叠已升级为全宽横向 ConsoleTable + 顶部分组胶囊条，
  // 列宽拖拽与记忆统一交给 ConsoleTable（storageKey="infra.platformLinks.colWidths.v1"）。
  assert.ok(
    !platformLinksCss.includes('grid-template-columns: 148px'),
    '148px 死宽声明不应残留',
  );
  assert.match(platformLinksCss, /\.platform-links-group-bar/, '应有顶部分组胶囊筛选条样式');
  assert.match(linksPage, /<ConsoleTable<InfrastructurePlatformLinkVO>/, '页面应渲染横向 ConsoleTable');
  assert.match(
    linksPage,
    /storageKey="infra\.platformLinks\.colWidths\.v1"/,
    '表格列宽应持久化记忆',
  );
  assert.match(linksPage, /fitToContainer/, '表格应启用容器自适应收缩');
  assert.match(linksPage, /title=\{pill\.label\}/, '分组胶囊长组名应挂 title');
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
