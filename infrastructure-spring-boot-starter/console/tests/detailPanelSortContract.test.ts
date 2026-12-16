import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉子表并入全站表头语言（2026-11-27「同类数据同一组件」续）。
 *
 * 详情抽屉里的字段表/索引表/实例表此前是第 4 套排序语言：antd 默认双三角 +
 * 两态 + 提示文案各异，指示器被 space-between 推到列右缘。
 * 排印二次普查还发现三处残差：来源目录表头 tertiary/29px、资源表头 47px、
 * 配置与 MCP 表头字距 normal（其余 .02em）——一并锁进本契约。
 */
const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const readCss = (file: string) => readFileSync(
  new URL(`../src/styles/${file}`, import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('抽屉子表排序：caret/三态/文案/aria 与列表同一语言', () => {
  const source = readSrc('components/ResourceDetailPanels.tsx');
  const kit = readSrc('components/table/ConsoleTable.tsx');
  // 2026-12-01：排序整条链收进 ConsoleTable（单一实现），抽屉子表只声明 sortKind/sortValue。
  assert.match(source, /sortKind: columnSortKind\(columnIndex\)/, '列未声明排序语义');
  assert.match(source, /sortValue: \(row\) => String\(row\[`c\$\{columnIndex\}`\]/, '列未声明排序取值');
  assert.match(kit, /import \{[^}]*consoleSortIcon[^}]*\} from '\.\/console\/tableKit'|from '..\/console\/tableKit'/, '排序指示器未走统一 caret');
  assert.match(kit, /sortCycleLabel/, '提示文案未走单源');
  assert.match(kit, /sortIcon: consoleSortIcon/, '列未接统一 sortIcon');
  assert.match(kit, /\['ascend', 'descend', null\]/, '文本列应为 升序→降序→默认序');
  assert.match(kit, /\['descend', 'ascend', null\]/, '数值列应首点降序（与列表数值列同律）');
  assert.match(kit, /sortOrder: order/, '缺受控 sortOrder（aria-sort/指示器点不亮）');
  assert.match(kit, /showSorterTooltip: \{ title: sortCycleLabel\(/, '缺排序提示');
  assert.match(kit, /'aria-sort': order === 'ascend'/, 'aria-sort 未挂列头');
  assert.match(kit, /setLocalSort\(next\)/, '排序状态未回写受控 sortState');
  assert.match(source, /columnSortKind/, '缺列 kind 派生（数值列首点降序的前提）');
});

test('表头排印全站单源同契约：ConsoleTable 唯一表头样式层（12/600 · secondary · 38px/34px）', () => {
  // 2026-12-07：六表面 + 抽屉子表全部收编为唯一组件 ConsoleTable 与唯一表格样式层 console-table.css
  const tableCss = readCss('console-table.css');
  const mcp = readCss('mcp-tools.css');
  const headBlock = /\.console-table \.ant-table-thead > tr > th\s*\{[^}]*\}/.exec(tableCss);
  assert.ok(headBlock, 'console-table.css 找不到统一表头规则');
  assert.match(headBlock[0], /height:\s*38px/, '列表表头应为统一 38px 档');
  assert.match(headBlock[0], /color:\s*var\(--infra-text-secondary\)/, '表头字色应为 secondary');
  assert.match(headBlock[0], /font-size:\s*var\(--infra-font-size-group\)/, '表头字号应走 group 档（12px）');
  assert.match(headBlock[0], /font-weight:\s*600/, '表头字重应为 600');
  assert.match(headBlock[0], /letter-spacing:\s*0\.01em/, '表头字距应统一');
  // 紧凑表（抽屉/子面板）34px 表头档
  assert.match(tableCss, /\.console-table--compact \.ant-table-thead > tr > th\s*\{[^}]*height:\s*34px/);
  // 旧自绘表头类名不得回流
  assert.doesNotMatch(mcp, /\.mcp-table-row\.is-head \{/, '旧 .mcp-table-row.is-head 表头块已退役，不应回流');
  // 资源表头漏斗按钮仍对齐 24px 档（不把表头撑高）
  assert.match(tableCss, /\.console-table \.ant-table-thead \.infra-column-funnel-head button\s*\{[^}]*min-height:\s*24px;[^}]*height:\s*24px;/, '表头漏斗按钮应为 24px 档');
});

test('抽屉排序指示器布局：标题后随（不再被推到列右缘）', () => {
  // 2026-12-07：全站所有列表与抽屉子表由 .console-table 统一控制排序布局
  const css = readCss('console-table.css');
  assert.match(
    css,
    /\.console-table \.ant-table-column-sorters\s*\{[^}]*display:\s*inline-flex;[^}]*justify-content:\s*flex-start/,
    '排序布局未统一为 shrink-wrap + 标题后随',
  );
});
