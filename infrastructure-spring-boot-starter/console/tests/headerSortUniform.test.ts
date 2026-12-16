import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 表头排序统一契约（2026-11-27「表头操作深度细节」）。
 *
 * 实测四种表面曾三套语言：antd 默认双三角（连接/资源）、文本 ↑↓↕（配置）、
 * SortCaret（MCP）；且三态/首点方向/提示文案/aria-sort 各自为政，
 * 连接「健康」列还有受控 sortOrder 映射缺陷（点后 URL 变、表头永不点亮）。
 * 本契约钉：单一指示器组件、单一循环语义、单一文案句法、受控回读经映射。
 */
const read = (file: string) => (file === 'pages/McpAccessPage.tsx'
  ? mcpAccessImplementationSource()
  : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

test('排序指示器单源：所有可排序列经 ConsoleTable sortKind 统一注入（不许各页自写）', () => {
  // 2026-12-07 收编：所有表格只经唯一入口 ConsoleTable，列只需声明 sortKind，
  // 由引擎单点注入 consoleSortIcon / sortDirections / sortOrder / showSorterTooltip。
  const engine = read('components/table/ConsoleTable.tsx');
  assert.match(engine, /sortIcon: consoleSortIcon/, 'ConsoleTable 没有产出统一 caret');
  assert.match(engine, /firstSortDirection\(column\.sortKind\)/, 'ConsoleTable 没有按 sortKind 定首点方向');
  const hosts = [
    'features/connections/connectionColumnRenderers.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/PipelinePage.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/McpAccessPage.tsx',
    'pages/ConfigCenterPage.tsx',
  ];
  for (const file of hosts) {
    const source = read(file);
    assert.match(source, /\bsortKind:/, `${file}：可排序列未通过 ConsoleTable sortKind 声明`);
    assert.doesNotMatch(source, /sortIcon: consoleSortIcon/, `${file}：仍手写字面排序属性（重复实现回潮）`);
    assert.doesNotMatch(source, /consoleSortColumnProps\(/, `${file}：仍手调旧 consoleSortColumnProps（应直接给列声明 sortKind）`);
  }
  const cfg = read('pages/ConfigCenterPage.tsx');
  assert.doesNotMatch(cfg, /<SortCaret direction=/, '配置列表头又手绘 SortCaret（应走统一引擎）');
  assert.doesNotMatch(cfg, /[↑↓↕]/, '配置列表头仍有文本箭头（↑/↓/↕）');
});

test('三态循环单源：方向序列只在 ConsoleTable / tableKit 生成，宿主零手写', () => {
  const engine = read('components/table/ConsoleTable.tsx');
  assert.match(engine, /firstSortDirection\(column\.sortKind\)/, 'ConsoleTable 没有按列类型定首点方向');
  assert.match(engine, /\['ascend', 'descend', null\]/, 'ConsoleTable 缺升序起三态');
  assert.match(engine, /\['descend', 'ascend', null\]/, 'ConsoleTable 缺降序起三态');
  const kit = read('components/console/tableKit.tsx');
  assert.match(kit, /const first = firstSortDirection\(opts\.kind\)/, 'tableKit 工厂没有按列类型定首点方向');
  const kitDirCount = (kit.match(/sortDirections:/g) ?? []).length;
  assert.equal(kitDirCount, 1, `方向序列应在 tableKit 工厂出现一次，实际 ${kitDirCount}`);
  for (const file of [
    'features/connections/connectionColumnRenderers.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/PipelinePage.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/McpAccessPage.tsx',
    'pages/ConfigCenterPage.tsx',
  ]) {
    const source = read(file);
    const count = (source.match(/sortDirections:/g) ?? []).length;
    assert.equal(count, 0, `${file}：仍在手写方向序列（${count} 处）`);
  }
});

test('受控 sort 回读必须经列 key↔服务端字段双向映射（health↔verifiedAt 缺陷回归）', () => {
  const cols = read('features/connections/connectionColumns.tsx');
  assert.match(cols, /health: 'verifiedAt'/, '正向映射缺 health→verifiedAt');
  assert.match(cols, /verifiedAt: 'health'/, '反向映射缺 verifiedAt→health');
  assert.match(
    cols,
    /key: CONNECTION_SORT_COLUMN_KEY_BY_FIELD\[sort\.field\] \?\? sort\.field/,
    'connectionSortToConsoleSort 未经反向映射——点健康列(verifiedAt)后表头不亮',
  );
  const page = connectionsImplementationSource();
  assert.match(page, /connectionSortToConsoleSort\(tableSort\)/, 'ConnectionsPage 未把受控排序经映射交给 ConsoleTable');
  assert.match(
    page,
    /CONNECTION_SORT_FIELD_BY_COLUMN_KEY\[key\] === tableSort\.field/,
    'ConnectionsPage 键盘排序回读仍用 field===key——健康列映射失效',
  );
});

test('文案与 aria：唯一句法与三态 aria-sort 由 ConsoleTable 单源提供', () => {
  const sort = read('components/console/tableSort.ts');
  assert.match(sort, /当前升序|当前降序|当前未按此列/, 'sortHeaderLabel 缺当前态');
  assert.match(sort, /点击循环：/, 'sortHeaderLabel 缺循环语义');
  const cfg = read('pages/ConfigCenterPage.tsx');
  assert.doesNotMatch(cfg, /<button[^>]*aria-sort=/, '配置按钮又挂回 aria-sort（WAI-ARIA 位置不符）');
  assert.doesNotMatch(cfg, /ariaSortOf\(listSort,/, '配置列头又手写 aria-sort（引擎按 sortKind 出）');
  const engine = read('components/table/ConsoleTable.tsx');
  assert.match(
    engine,
    /showSorterTooltip: \{ title: sortCycleLabel\(titleText, column\.sortKind\) \}/,
    'ConsoleTable 缺统一 tooltip 句法',
  );
  assert.match(engine, /aria-sort': order === 'ascend' \? 'ascending'/, '引擎没有给当前列写 aria-sort');
  assert.match(engine, /'none'/, '引擎缺省排序态没有写 aria-sort=none');
});

test('激活排序高亮是标题胶囊而不是整格铺色（宽列不被读成空列）', () => {
  // 2026-12-07 收编进 console-table.css：th.ant-table-column-sort 只变文字色，
  // 背景色胶囊落在 .ant-table-column-title 上（不整格铺色）。
  const tableCss = read('styles/console-table.css');
  const thRule = /\.console-table \.ant-table-thead > tr > th\.ant-table-column-sort \{[^}]*\}/.exec(tableCss)?.[0] ?? '';
  assert.ok(thRule, 'console-table.css 缺激活排序列表头规则');
  assert.doesNotMatch(thRule, /background(-color)?:\s*var\(--(qh|infra)-primary-bg\)/, '表头又整格铺主色——宽列空白段会被读成空表头');
  const pill = /\.console-table \.ant-table-column-sort \.ant-table-column-title \{[^}]*\}/.exec(tableCss)?.[0] ?? '';
  assert.match(pill, /background:\s*var\(--infra-primary-bg\)/, '排序高亮缺标题胶囊底');
  assert.match(pill, /border-radius:\s*var\(--infra-radius-(sm|md)\)/, '胶囊缺圆角令牌（裸字面量回潮）');
  // 连接页旧整格铺色不得回潮——同一交互只留一套语言。
  const conn = read('styles/connections.css');
  assert.doesNotMatch(conn, /th\.ant-table-column-sort \{\s*background-color: var\(--(qh|infra)-primary-bg\)/, '连接页又出现整格铺色');
});
