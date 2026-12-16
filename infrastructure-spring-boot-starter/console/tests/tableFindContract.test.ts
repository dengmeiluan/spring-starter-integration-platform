import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

import { normalizeTableMatch } from '../src/components/table/useTableSearch.ts';
import { nextCursor, prevCursor, clampCursor } from '../src/utils/table-core/hitCursor.ts';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

/* R5 表内查找（useTableSearch + ConsoleTable 单源）契约：三遍归一匹配 + 游标回绕/钳位 + 引擎独占接线。 */

// ── 三遍归一匹配（normalizeTableMatch）───────────────────────────────────

test('归一①原样 includes：子串与大小写不敏感命中', () => {
  assert.equal(normalizeTableMatch('订单库 db.example.test:3306', 'example'), true);
  assert.equal(normalizeTableMatch('MYSQL 集群', 'mysql'), true);
  assert.equal(normalizeTableMatch('abc', 'zzz'), false);
});

test('归一②数值：千分位逗号两侧互搜（1,234 ≡ 1234）', () => {
  assert.equal(normalizeTableMatch('延迟 1,234ms', '1234'), true);
  assert.equal(normalizeTableMatch('延迟 1234ms', '1,234'), true);
  // 多段千分位（1,234,567）也归一
  assert.equal(normalizeTableMatch('总量 1,234,567 行', '1234567'), true);
});

test('归一②防御：逗号后不足三位不是千分位（1,23 ≢ 123）', () => {
  assert.equal(normalizeTableMatch('1,23', '123'), false);
});

test('归一③日期分隔符：2024/01/15 ≡ 2024-01-15 ≡ 2024.01.15', () => {
  assert.equal(normalizeTableMatch('2024/01/15 验证', '2024-01-15'), true);
  assert.equal(normalizeTableMatch('2024.01.15 验证', '2024-01-15'), true);
  assert.equal(normalizeTableMatch('2024-01-15 验证', '2024/01/15'), true);
});

test('空查询不命中（空查询清命中不开搜的纯函数面）', () => {
  assert.equal(normalizeTableMatch('anything', ''), false);
  assert.equal(normalizeTableMatch('anything', '   '), false);
});

test('三遍可叠加：大小写不敏感底座与数值/日期归一在同一次匹配中共存', () => {
  // 文本「Latency 2,048 MS at 2024/01/15」用小写、无逗号、横线日期的查询也能落
  assert.equal(normalizeTableMatch('Latency 2,048 MS at 2024/01/15', 'latency 2048 ms'), true);
  assert.equal(normalizeTableMatch('Latency 2,048 MS at 2024/01/15', 'AT 2024-01-15'), true);
});

// ── 游标回绕/钳位（re-export 自 table-core/hitCursor，锁 API 面）──────────

test('next 到尾回绕到 1；未导航(0)起步落 1', () => {
  assert.equal(nextCursor(1, 3), 2);
  assert.equal(nextCursor(3, 3), 1);
  assert.equal(nextCursor(0, 3), 1);
  assert.equal(nextCursor(0, 0), 0);
});

test('prev 到头回绕到 count；未导航(0)起步按 1 起算回 count', () => {
  assert.equal(prevCursor(1, 3), 3);
  assert.equal(prevCursor(2, 3), 1);
});

test('hitCount 收缩钳位：超界钳到新 count 保住「还在看的那条」', () => {
  assert.equal(clampCursor(5, 3), 3);
  assert.equal(clampCursor(2, 3), 2);
});

test('hitCount 归零游标清零；从 0 恢复到正 count 落 1', () => {
  assert.equal(clampCursor(2, 0), 0);
  assert.equal(clampCursor(0, 3), 1);
});

// ── 接线契约（读源码断言，一律 stripComments）────────────────────────────

const hookSource = stripComments(readFileSync(
  new URL('../src/components/table/useTableSearch.ts', import.meta.url),
  'utf8',
));
const barSource = stripComments(readFileSync(
  new URL('../src/components/TableSearchBar.tsx', import.meta.url),
  'utf8',
));
const engineSource = stripComments(readFileSync(
  new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
  'utf8',
));
const tableSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionsTable.tsx', import.meta.url),
  'utf8',
));
const regionSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionTableRegion.tsx', import.meta.url),
  'utf8',
));
const pageSource = connectionsImplementationSource();
const locatorSource = stripComments(resourceLocatorImplementationSource());

test('接线①：Ctrl+F 捕获级接管——capture:true + preventDefault + stopPropagation + 输入态让出 + Esc + 150ms 防抖', () => {
  assert.match(hookSource, /addEventListener\('keydown', onKeyDown, true\)/);
  assert.match(hookSource, /removeEventListener\('keydown', onKeyDown, true\)/);
  assert.match(hookSource, /isTypingTarget\(event\.target\)/);
  assert.match(hookSource, /event\.defaultPrevented/);
  assert.match(hookSource, /event\.preventDefault\(\);/);
  // stopPropagation 是接管语义：阻断页面 window 级旧 Ctrl+F 监听，防双条同开
  assert.match(hookSource, /event\.stopPropagation\(\);/);
  // 150ms 防抖
  assert.match(hookSource, /setTimeout\(\(\) => setAppliedQuery\(query\), 150\)/);
  // Esc 关条/清空在共用查找条组件内处理
  assert.match(barSource, /e\.key === 'Escape'/);
});

test('接线②：ConsoleTable 统一接线 useTableSearch + TableSearchBar + find-hit 行类', () => {
  assert.match(engineSource, /useTableSearch<Row>\(\{/);
  assert.match(engineSource, /<TableSearchBar/);
  assert.match(engineSource, /count=\{searchState\.hitCount\}/);
  assert.match(engineSource, /onPrev=\{searchState\.onlyMatches \? undefined : searchState\.prev\}/);
  assert.match(engineSource, /onNext=\{searchState\.onlyMatches \? undefined : searchState\.next\}/);
  assert.match(engineSource, /onClose=\{searchState\.close\}/);
  assert.match(engineSource, /searchState\.rowState\(row, fullIndex\)/);
  assert.match(engineSource, /state === 'hit-current' \? 'find-hit-current' : state === 'hit' \? 'find-hit' : ''/);
});

test('接线③：ConnectionsTable/Region 委托 ConsoleTable，不再自绘查找条', () => {
  assert.match(tableSource, /<ConsoleTable<InfrastructureConnectionVO>/);
  assert.match(tableSource, /search="hotkey"/);
  assert.match(tableSource, /findTextOf=\{findTextOf\}/);
  assert.match(regionSource, /findTextOf=\{table\.findTextOf\}/);
  assert.doesNotMatch(regionSource, /<TableSearchBar/, '宿主不得再自挂 TableSearchBar（由 ConsoleTable 独占）');
  assert.doesNotMatch(regionSource, /aria-label="表内查找"/, '不得再有自绘查找条（共用条自带 aria）');
});

test('接线④（R7/R9）：排序列 th 键盘可达 + 列宽柄键盘挂在页面 columns 后处理', () => {
  assert.match(pageSource, /tabIndex: 0/);
  assert.match(pageSource, /role: 'button'/);
  assert.match(pageSource, /columnsKeyboard/);
  assert.match(pageSource, /columns=\{columnsKeyboard\}/);
  // Enter/Space 走受控排序单口；←/→ ±8(Shift ±24、Home 复位) 走共享 handleResizeKeydown；
  // Enter fit 钳 40..1200
  assert.match(pageSource, /event\.key === 'Enter' \|\| event\.key === ' '/);
  assert.match(pageSource, /event\.key === 'Home'/);
  assert.match(pageSource, /handleResizeKeydown\(event, \{/);
  assert.match(pageSource, /Math\.min\(1200, Math\.max\(40, max \+ 32\)\)/);
});

// ── 2026-12-01 / 2026-12-07：表内查找单源覆盖面 ──────────────────────────────

test('全站数据表都具备表内查找（ConsoleTable 默认启用 + 核心表面接线）', () => {
  // 引擎默认开启检索（search='auto' → searchEnabled = search !== false），缺省按列取值
  assert.match(engineSource, /search = 'auto'/);
  assert.match(engineSource, /const searchEnabled = search !== false;/);
  assert.match(engineSource, /if \(findTextOf\) return findTextOf\(row\);/);
  assert.match(engineSource, /searchColumns[\s\S]{0,160}?column\.searchText \? column\.searchText\(row\) : primitiveText\(cellValueOf\(column, row\)\)/);

  const surfaces: Array<{ name: string; file: string; re: RegExp }> = [
    { name: 'connections|instances', file: 'features/connections/ConnectionInstancesPanel.tsx',
      re: /tableId="connections\|instances"[\s\S]{0,1200}?<ConsoleTable|tableId="connections\|instances"/ },
    { name: 'sources|directory', file: 'pages/SourcesPage.tsx',
      re: /tableId="sources\|directory"[\s\S]{0,2600}?findTextOf=/ },
    { name: 'mcp|audit', file: 'pages/McpAccessPage.tsx',
      re: /tableId="mcp\|audit"[\s\S]{0,3000}?findTextOf=/ },
    { name: 'pipeline', file: 'pages/PipelinePage.tsx',
      re: /<ConsoleTable<PipelineRow>[\s\S]{0,1200}?findTextOf=/ },
    { name: 'resources', file: 'pages/ResourceLocatorPage.tsx',
      re: /<ConsoleTable<InfrastructureResourceGroupVO>[\s\S]{0,1500}?findTextOf=\{findCellText\}/ },
    { name: 'connections', file: 'features/connections/ConnectionsTable.tsx',
      re: /<ConsoleTable<InfrastructureConnectionVO>[\s\S]{0,600}?findTextOf=\{findTextOf\}/ },
  ];
  for (const { name, file, re } of surfaces) {
    const src = file === 'pages/McpAccessPage.tsx'
      ? mcpAccessImplementationSource()
      : file === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
        : readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
    assert.match(src, re, `${name}：数据表必须经 ConsoleTable 具备表内查找`);
  }
});

test('表内查找条全站唯一：只有 ConsoleTable 渲染 <TableSearchBar />（杜绝双条同开）', () => {
  const srcRoot = new URL('../src/', import.meta.url);
  const hosts = readdirSync(srcRoot, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx$/.test(p) && p !== 'components/TableSearchBar.tsx')
    .filter((rel) => /<TableSearchBar\b/.test(stripComments(readFileSync(new URL(rel, srcRoot), 'utf8'))));
  assert.deepEqual(
    hosts,
    ['components/table/ConsoleTable.tsx'],
    `TableSearchBar 只允许由 ConsoleTable 独占渲染（避免同表双条）：${hosts.join(', ')}`,
  );
});

// ── 2026-12-01 / 2026-12-07：环境身份只能走 EnvTag（收编进 SemanticTag） ──────

test('环境徽标单源：表格里的环境必须走 EnvTag（自 SemanticTag），不得裸 Tag', () => {
  const files = [
    'features/connections/ConnectionInstancesPanel.tsx',
    'features/connections/connectionColumnRenderers.tsx',
    'features/config-center/ConfigEnvOverviewDrawer.tsx',
  ];
  for (const file of files) {
    const src = readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
    assert.match(src, /import[\s\S]{0,60}\bEnvTag\b[\s\S]{0,60}from '.*SemanticTag'/, `${file}：环境徽标必须复用 SemanticTag 导出的 EnvTag`);
    assert.doesNotMatch(
      src,
      /<Tag[^>]*>\{?\s*(?:env|record\.environment|row\.environment)\s*\}?<\/Tag>/,
      `${file}：环境必须走 EnvTag，不得裸 <Tag>（同字段两种视觉）`,
    );
  }
});

// ── R29（2026-11-19；2026-12-07 收归 ConsoleTable + useTableSearch）──────────

test('R29 ①：useTableSearch 支持 onCursorOutOfView，命中行不在 DOM 时带展示序回调', () => {
  assert.match(hookSource, /onCursorOutOfView\?: \(displayIndex: number\) => void/);
  assert.match(hookSource, /tr\[data-row-key="/);
  assert.match(hookSource, /rowEl\.scrollIntoView\(\{ block: 'center' \}\)/);
  assert.match(hookSource, /onCursorOutOfView\?\.\(displayIndex\)/);
});

test('R29 ②：ConsoleTable 统一挂 data-find-row 协议并把 onCursorOutOfView 接到窗口滑窗', () => {
  assert.match(engineSource, /'data-find-row': String\(fullIndex\)/);
  assert.match(engineSource, /onCursorOutOfView: \(displayIndex\) => scrollToIndexRef\.current\(displayIndex\)/);
  assert.match(engineSource, /windowState\.anchor\(inPage\);[\s\S]{0,80}?windowState\.scrollToIndex\(inPage\);/);
});

test('R29 ③：资源中心窗口化与游标出窗全部交由 ConsoleTable 统一托管（旧私有补偿已删）', () => {
  assert.match(locatorSource, /<ConsoleTable<InfrastructureResourceGroupVO>/);
  assert.match(locatorSource, /virtual=\{\{ estimatedRowHeight: 65 \}\}/);
  assert.doesNotMatch(locatorSource, /rowH \* hitRow/, '旧私有补偿 effect 不得回潮');
});
