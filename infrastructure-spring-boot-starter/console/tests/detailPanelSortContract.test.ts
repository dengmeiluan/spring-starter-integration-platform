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

test('表头排印六表面同契约：12/600 · secondary · 40px · 0.02em', () => {
  const wechat = readCss('wechat-flat.css');
  const sources = readCss('sources.css');
  const mcp = readCss('mcp-tools.css');
  const resource = readCss('resource-locator.css');
  // 配置中心表头：与 antd 表同字距（此前 normal 与 .02em 两档）
  assert.match(wechat, /config-center-list-head \{[^}]*letter-spacing: 0\.02em/, '配置表头字距应为 0.02em');
  // antd 表头字色覆盖必须覆盖抽屉 portal（抽屉脱离 .infra-console-shell 才会掉回 tertiary）
  assert.match(
    wechat,
    /ant-table-thead > tr > th\.ant-table-cell, body \.infrastructure-drawer \.ant-drawer-body \.ant-table-thead > tr > th\.ant-table-cell, body \.infra-resource-drawer[^{]*\{[^}]*color: var\(--qh-text-secondary\)/,
    '抽屉作用域缺 antd 表头 secondary 覆盖',
  );
  // 来源目录表头：tertiary/29px → secondary/40px（与其余四面同高同色）
  const srcBlock = /\.sources-directory-head \{[\s\S]{0,600}?\}/.exec(sources);
  assert.ok(srcBlock, '找不到来源目录表头块');
  assert.match(srcBlock[0], /min-height: 40px/, '来源目录表头高度应为 40px');
  assert.match(srcBlock[0], /color: var\(--qh-text-secondary\)/, '来源目录表头字色应为 secondary');
  // MCP 表头：自绘 grid 收编统一引擎（2026-12-02）后，字距/字色由引擎表头统一规则承担
  // （.ant-table-thead > tr > th.ant-table-cell），不再有独立的 .mcp-table-row.is-head 块。
  // 这里改守那条共享规则，它是 MCP 在内的所有引擎表的表头契约。
  const engineHead = /:where\(body \.infra-console-shell[\s\S]{0,200}?\.ant-table-thead > tr > th\.ant-table-cell \{[^}]*\}/.exec(wechat);
  assert.ok(engineHead, '找不到引擎表头共享排印块');
  assert.match(engineHead[0], /letter-spacing: 0\.02em/, '引擎表头缺统一字距');
  assert.match(engineHead[0], /color: var\(--qh-text-secondary\)/, '引擎表头字色应为 secondary');
  // 旧自绘表头类名不得回流（否则这条契约会被「看着还在、其实从不命中」的块骗过）
  assert.doesNotMatch(mcp, /\.mcp-table-row\.is-head \{/, '旧 .mcp-table-row.is-head 表头块已退役，不应回流');
  // 资源表头：47px 的根因是表头漏斗按钮 30px——降到 24px（与排序按钮同档），表头回 40/41px
  assert.match(resource, /\.infra-column-funnel-head button \{ min-height: 24px; height: 24px;/, '表头漏斗按钮应为 24px 档');
  assert.match(resource, /\.ant-table-thead > tr > th \{\s*padding-top: 8px;/, '资源表头内衬应回到 8px 档');
});

test('抽屉排序指示器布局：标题后随（不再被推到列右缘）', () => {
  const css = readCss('wechat-flat.css');
  for (const needle of [
    'body .infrastructure-drawer .ant-drawer-body .ant-table-column-sorters',
    'body .infra-resource-drawer .ant-drawer-body .ant-table-column-sorters',
  ]) {
    assert.ok(css.includes(needle), `缺抽屉作用域的排序布局选择器：${needle}`);
  }
  assert.match(
    css,
    /\.ant-table-column-sorters[^{]*\{[^}]*justify-content: flex-start/,
    '排序布局未统一为 shrink-wrap + 标题后随',
  );
});
