import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十三轮（2026-09-07）：弹窗（抽屉）内表格极致化——用户反馈「表格太简陋、
// 不能因为弹窗而降低质量」。三件事：①抽屉默认宽 720→1080；②面板子表全列
// 客户端排序（数值序/'—'沉尾/中文 locale；纯视图层不破坏服务端展示序语义）；
// ③抽屉内表格质感统一 CSS 层（表头 sticky 吸附+斑马纹+hover 压回）。
import {
  compareCellValues,
  isEmptyCellValue,
} from '../src/features/resource-locator/panelTableView.ts';

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const drawerHookSource = readFileSync(
  new URL('../src/hooks/useResizableDrawer.ts', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('cell comparator: numeric order, placeholder sinks, zh locale for text', () => {
  // 千分位数值列按数值序（不是字典序：'9' > '10' 是错的）
  assert.ok(compareCellValues('1,234', '10') > 0);
  assert.ok(compareCellValues('10', '9') > 0);
  assert.equal(compareCellValues('0', '0'), 0);
  // '—'/空恒沉尾（无论对方是什么）
  assert.ok(compareCellValues('—', '1') > 0);
  assert.ok(compareCellValues('', '1') > 0);
  assert.ok(compareCellValues('1', '—') < 0);
  assert.equal(compareCellValues('—', ''), 0);
  // 文本中文 locale
  assert.ok(compareCellValues('消费组a', '消费组b') < 0);
  // 混合列数值在前
  assert.ok(compareCellValues('10', '文本') < 0);
});

test('empty check covers placeholder and whitespace forms', () => {
  assert.equal(isEmptyCellValue('—'), true);
  assert.equal(isEmptyCellValue(' '), true);
  assert.equal(isEmptyCellValue(''), true);
  assert.equal(isEmptyCellValue(undefined), true);
  assert.equal(isEmptyCellValue('0'), false);
});

test('child table wires full-column sorter without touching copy/bar/nav branches', () => {
  const src = normalized(rendererSource);
  // 两个列装配分支（跳转列+普通列）都挂 sorter
  assert.equal(src.split('sorter: (a, b) => compareCellValues(').length - 1, 2);
  // 共享比较器来自 panelTableView（与条形/sparkline/存储占比的解析口径同源）
  assert.ok(src.includes("from '../features/resource-locator/panelTableView'"));
  assert.ok(src.includes('(a as Record<string, string>)[`c${columnIndex}`]'));
  // 不设 defaultSortOrder——未排序时保持服务端展示序（堆积降序等语义）
  assert.ok(!src.includes('defaultSortOrder'));
  // 41 轮条形渲染与复制 onCell 仍在（排序不得挤掉既有交互）
  assert.ok(src.includes('...(barMax ? {'));
  assert.ok(src.includes('onCell: (record: Record<string, unknown>) => copyableSpanProps'));
});

test('drawer default width is 1080 (bigger canvas, memory still wins)', () => {
  assert.ok(drawerHookSource.includes('export const DRAWER_DEFAULT_WIDTH = 1080;'));
  // 记忆值优先级与视口钳制不变（39 轮防护不得回退）
  assert.ok(drawerHookSource.includes('value > window.innerWidth'));
  const locatorDrawer = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const connectionDrawer = readFileSync(
    new URL('../src/features/connections/DetailDrawer.tsx', import.meta.url),
    'utf8',
  );
  assert.ok(locatorDrawer.includes("width={drawerWidth ?? 'min(1080px, 100vw)'}"));
  assert.ok(connectionDrawer.includes("width={drawerWidth ?? 'min(1080px, 100vw)'}"));
});

test('drawer tables share a polish css layer: sticky head, zebra, hover override', () => {
  // 表头吸附：sticky+实底（透行即破功）+两抽屉 className 前缀（portal 安全）
  assert.ok(cssSource.includes('.infrastructure-drawer .ant-drawer-body .ant-table-thead > tr > th'));
  assert.ok(cssSource.includes('.infra-resource-drawer .ant-drawer-body .ant-table-thead > tr > th'));
  assert.ok(cssSource.includes('position: sticky;'));
  assert.ok(cssSource.includes('background: var(--qh-table-fixed-bg);'));
  // 坐标台（2026-11-13）：斑马退役——偶行显式声明 transparent（不加色带），
  // 行分隔交给主表同款刻度线；这条断言锁的是「偶行不得再铺底色」。
  const zebraBlock = cssSource.match(/\.ant-table-tbody > tr:nth-child\(even\) > td[^{]*\{[^}]*\}/);
  assert.ok(zebraBlock, '偶行规则缺失——单一来源架构被拆');
  assert.ok(
    zebraBlock[0].includes('background: transparent;'),
    '偶行仍在铺底色（斑马回潮）——抽屉内两列表也会被切成色带',
  );
  assert.ok(
    cssSource.includes('box-shadow: inset 0 -1px 0 var(--qh-fill);'),
    '抽屉内表格缺行底刻度线',
  );
  // hover 压回：必须有且晚于偶行声明（同特异性后序胜）
  const hoverAt = cssSource.indexOf('.ant-table-tbody > tr:hover > td');
  assert.ok(hoverAt > 0);
  assert.ok(cssSource.includes('background: var(--qh-row-hover-bg);'));
});

test('round 46: byte-text columns sort numerically and bars move smoothly', () => {
  // 排序比较器对 formatBytes 文本也走数值序（否则 44 轮体量列是字典序错序）
  const viewSource = readFileSync(
    new URL('../src/features/resource-locator/panelTableView.ts', import.meta.url),
    'utf8',
  );
  const normalizedView = viewSource.replace(/\s+/g, ' ');
  assert.ok(normalizedView.includes('parsePanelNumber(a) ?? parseByteSizeText(a)'));
  assert.ok(normalizedView.includes('export function barValueOf('));
  // 微动效：条形/占比段宽度过渡+reduced-motion 禁用（AA 纪律）
  assert.ok(cssSource.includes('transition: width 0.24s ease;'));
  assert.ok(cssSource.includes('@keyframes infra-fade-in'));
  assert.ok(cssSource.includes('@media (prefers-reduced-motion: reduce)'));
});
