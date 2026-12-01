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

test('排序指示器单源：四表面全部 SortCaret（antd 列走 sortIcon 适配）', () => {
  const conn = read('features/connections/connectionColumnRenderers.tsx');
  const res = read('features/resource-locator/resourceColumns.tsx');
  const cfg = read('pages/ConfigCenterPage.tsx');
  const mcp = read('pages/McpAccessPage.tsx');
  assert.match(conn, /sortIcon: consoleSortIcon/, '连接表列头未接 SortCaret 适配');
  assert.match(res, /sortIcon: consoleSortIcon/, '资源表列头未接 SortCaret 适配');
  assert.match(cfg, /<SortCaret direction=/, '配置列表头未用 SortCaret');
  assert.match(mcp, /<SortCaret direction=/, 'MCP 审计表头未用 SortCaret');
  // 文本箭头族彻底退役
  assert.doesNotMatch(cfg, /[↑↓↕]/, '配置列表头仍有文本箭头（↑/↓/↕）');
});

test('三态循环：五处 antd 可排序列都显式带「默认序」第三态', () => {
  const conn = read('features/connections/connectionColumnRenderers.tsx');
  const res = read('features/resource-locator/resourceColumns.tsx');
  const nullStates = [
    ...(conn.match(/sortDirections: \['(ascend|descend)', '(ascend|descend)', null\],/g) ?? []),
    ...(res.match(/sortDirections: \['(ascend|descend)', '(ascend|descend)', null\]/g) ?? []),
  ];
  assert.equal(nullStates.length, 5, `antd 可排序列应有 5 处三态配置，实际 ${nullStates.length}`);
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
  assert.match(cfg, /aria-label=\{listSortLabel\(/, '配置列头缺统一无障碍名');
  // 2026-12-01：aria-sort 属 columnheader（WAI-ARIA），不得挂回 button；
  // 三列都由 role=columnheader 的格容器承接（此前纯函数从未接线）。
  assert.doesNotMatch(cfg, /<button[^>]*aria-sort=/, '配置按钮又挂回 aria-sort（WAI-ARIA 位置不符）');
  assert.ok(cfg.includes('role="columnheader" aria-sort={ariaSortOf(listSort, \'dataId\')}'),
    '配置列头缺 columnheader>aria-sort 接线');
  const mcp = read('pages/McpAccessPage.tsx');
  assert.match(mcp, /: undefined\);/, 'MCP aria-sort 非当前列应为 undefined（省略）');
});
