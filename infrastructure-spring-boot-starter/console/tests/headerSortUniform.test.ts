import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 表头排序统一契约（2026-11-27「表头操作深度细节」）。
 *
 * 实测四种表面曾三套语言：antd 默认双三角（连接/资源）、文本 ↑↓↕（配置）、
 * SortCaret（MCP）；且三态/首点方向/提示文案/aria-sort 各自为政，
 * 连接「健康」列还有受控 sortOrder 映射缺陷（点后 URL 变、表头永不点亮）。
 * 本契约钉：单一指示器组件、单一循环语义、单一文案句法、受控回读经映射。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('排序指示器单源：所有可排序列都经 consoleSortColumnProps（不许各页自写）', () => {
  // 2026-12-01 用户令「重复实现必须合并」：此前 5 个宿主各写一份
  // 「sortIcon + sortDirections + sortOrder + showSorterTooltip」——改一处其余照旧。
  // 现在只允许调用 tableKit 的 consoleSortColumnProps；字面写法出现即重复实现在回潮。
  const kit = read('components/console/tableKit.tsx');
  assert.match(kit, /export function consoleSortColumnProps/, '统一排序列属性工厂缺失');
  assert.match(kit, /sortIcon: consoleSortIcon/, '工厂没有产出统一 caret');
  const hosts = [
    'features/connections/connectionColumnRenderers.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/PipelinePage.tsx',
    'pages/ResourceLocatorPage.tsx',
    'pages/McpAccessPage.tsx',
    // 2026-12-01 全额收编：配置中心主列表最后一处手写表头也并入工厂
    //（用户令「代码只用保留一套」；先前它是唯一绕过工厂的自绘 SortCaret）。
    'pages/ConfigCenterPage.tsx',
  ];
  for (const file of hosts) {
    const source = read(file);
    assert.match(source, /consoleSortColumnProps\(/, `${file}：没有用统一排序列属性`);
    assert.doesNotMatch(source, /sortIcon: consoleSortIcon/, `${file}：仍手写字面排序属性（重复实现回潮）`);
  }
  // 已收编：不再有任何宿主自绘 caret（SortCaret 只在 tableKit 内部被 consoleSortIcon 用）
  const cfg = read('pages/ConfigCenterPage.tsx');
  assert.doesNotMatch(cfg, /<SortCaret direction=/, '配置列表头又手绘 SortCaret（应走统一工厂）');
  assert.doesNotMatch(cfg, /[↑↓↕]/, '配置列表头仍有文本箭头（↑/↓/↕）');
});

test('三态循环单源：方向序列只在 consoleSortColumnProps 里生成一次', () => {
  // 三态（升→降→默认）此前在 5 个宿主各写一份；合并后只有工厂产出。
  const kit = read('components/console/tableKit.tsx');
  assert.match(kit, /const first = firstSortDirection\(opts\.kind\)/, '工厂没有按列类型定首点方向');
  const kitDirCount = (kit.match(/sortDirections:/g) ?? []).length;
  assert.equal(kitDirCount, 1, `方向序列应只在工厂出现一次，实际 ${kitDirCount}`);
  for (const file of [
    'features/connections/connectionColumnRenderers.tsx',
    'features/resource-locator/resourceColumns.tsx',
    'pages/PipelinePage.tsx',
    'pages/ResourceLocatorPage.tsx',
    'pages/McpAccessPage.tsx',
  ]) {
    const source = read(file);
    const count = (source.match(/sortDirections:/g) ?? []).length;
    assert.equal(count, 0, `${file}：仍在手写方向序列（${count} 处）`);
  }
});

test('受控 sortOrder 回读必须经列 key→服务端字段映射（health→verifiedAt 缺陷回归）', () => {
  const cols = read('features/connections/connectionColumns.tsx');
  assert.match(cols, /CONNECTION_SORT_FIELD_BY_COLUMN_KEY\[def\.key\] === tableSort\.field/,
    'sortOrder 回读仍用 field===def.key——健康列（health→verifiedAt）点后表头不亮');
  assert.match(cols, /health: 'verifiedAt'/, '映射缺 health→verifiedAt');
});

test('文案与 aria：四表面同一句法，aria-sort 只落当前排序列', () => {
  const sort = read('components/console/tableSort.ts');
  assert.match(sort, /当前升序|当前降序|当前未按此列/, 'sortHeaderLabel 缺当前态');
  assert.match(sort, /点击循环：/, 'sortHeaderLabel 缺循环语义');
  const cfg = read('pages/ConfigCenterPage.tsx');
  // 2026-12-01 收编：可读名/title/aria-sort 全部由统一工厂产出，页面只剩一行接线。
  assert.match(cfg, /const sortProps = \(field: ConfigCenterSortField, label: string\) => \(\{[\s\S]{0,400}?label,/, '配置列头没有把列名交给统一工厂');
  assert.doesNotMatch(cfg, /<button[^>]*aria-sort=/, '配置按钮又挂回 aria-sort（WAI-ARIA 位置不符）');
  assert.doesNotMatch(cfg, /ariaSortOf\(listSort,/, '配置列头又手写 aria-sort（引擎按 sortOrder 出）');
  // 2026-12-01 合并：提示句法只在 consoleSortColumnProps 里产出，宿主不再各写一份。
  assert.match(read('components/console/tableKit.tsx'),
    /showSorterTooltip: \{[\s\S]{0,80}?title: sortCycleLabel\(opts\.label, opts\.kind\)/, '统一提示句法缺失');
  const engine = read('components/table/ConsoleTable.tsx');
  // 2026-12-02：引擎的 aria-sort 为三态（ascending/descending/none），
  // 缺省可排序态也写 'none'，读屏用户才知道「这列可排序、当前未排」。
  assert.match(engine, /aria-sort': order === 'ascend' \? 'ascending'/, '引擎没有只给当前列写 aria-sort');
  assert.match(engine, /'none'/, '引擎缺省排序态没有写 aria-sort=none');
});

test('激活排序高亮是标题胶囊而不是整格铺色（宽列不被读成空列）', () => {
  // 2026-12-03 用户实拍质疑：配置中心 dataId（吃满剩余宽）激活排序时整格铺主色，
  // 标题右侧的空白绿块被读成「没有标题的空列」。高亮收进标题胶囊后，宽列不再有
  // 大面积无内容色块；主色标题 + 箭头仍承担 2.0.53 的可发现性承诺。
  const flat = read('styles/wechat-flat.css');
  const thRule = /body \.infra-console-shell \.ant-table-thead > tr > th\.ant-table-column-sort \{[^}]*\}/.exec(flat)?.[0] ?? '';
  assert.ok(thRule, '缺激活排序列表头规则');
  assert.doesNotMatch(thRule, /background: var\(--qh-primary-bg\)/, '表头又整格铺主色——宽列空白段会被读成空表头');
  const pill = /body \.infra-console-shell \.ant-table-thead > tr > th\.ant-table-column-sort \.ant-table-column-sorters \{[^}]*\}/.exec(flat)?.[0] ?? '';
  assert.match(pill, /background: var\(--qh-primary-bg\)/, '排序高亮缺标题胶囊底');
  assert.match(pill, /border-radius: var\(--infra-radius-sm\)/, '胶囊缺圆角令牌（裸字面量回潮）');
  // 连接页旧整格铺色不得回潮——同一交互只留一套语言。
  const conn = read('styles/connections.css');
  assert.doesNotMatch(conn, /th\.ant-table-column-sort \{\s*background-color: var\(--qh-primary-bg\)/, '连接页又出现整格铺色');
});
