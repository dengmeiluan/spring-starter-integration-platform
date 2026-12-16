import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 2026-12-08 表头列宽拖拽丝滑度与零回弹契约（根治用户反馈「表头操作列宽极其难受不丝滑」）。
 *
 * 锁定六大核心体验守卫：
 *  1. 1:1 独立列宽（只调整目标列并同步表总宽，不挤压邻列、末列同样可调）；
 *  2. 松手才挂一次性 click 吞噬器（拖拽耗时 >240ms 也绝不误触排序）；
 *  3. GPU 贯通参考线 + 像素胶囊 + 拖拽期屏蔽表内 hover/Tooltip；
 *  4. Escape 取消原样回滚 + window blur 安全收尾；
 *  5. 平静表头光标（仅右缘手柄为 col-resize，表头正文不乱闪光标）；
 *  6. 连接/资源主表一旦存在用户列宽偏好，跳过自动缩放/填充，松手零回弹。
 */
const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('tableColumnResize：1:1 独立调宽 + 松手防误排序 + Esc 回滚 + GPU 引导线', () => {
  const src = readSrc('utils/tableColumnResize.ts');
  assert.doesNotMatch(src, /yieldResizeWidths/, '拖拽不应再靠挤压右邻让位（撞墙+压碎邻列+末列死锁根源）');
  assert.match(src, /function suppressNextClickOnce\(\)/, '缺松手后一次性 click 吞噬器');
  assert.match(src, /if \(moved\) \{\s*suppressNextClickOnce\(\);/, 'click 吞噬器必须在 mouseup 落位时安装（不得在 mousedown 提前定时销毁）');
  assert.match(src, /if \(ev\.key === 'Escape'\)/, '缺 Escape 取消拖拽并回滚 DOM');
  assert.match(src, /window\.addEventListener\('blur', onBlur\)/, '缺窗口/iframe 失焦收尾');
  assert.match(src, /infra-col-resize-guide/, '缺贯通表格高度的垂直引导线');
  assert.match(src, /infra-col-resize-pill/, '缺实时像素宽度胶囊');
  assert.match(src, /translate3d\(/, '引导线与胶囊必须走 GPU translate3d 合成');
  assert.match(src, /threshold = 8/, '整格拖拽阈值应 ≥8px 防正常点击排序误触');
  assert.match(src, /document\.body\.classList\.add\('infra-col-resizing'\)/, '拖拽期必须锁定全局拖拽态');
});

test('console-table.css：平静表头光标 + 拖拽期屏蔽表内指针/过渡', () => {
  const css = readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8');
  assert.match(css, /\.console-table th\[data-resizable\]\s*\{[^}]*cursor:\s*default/, '表头正文应保持平静 default 光标，仅右缘手柄显示 col-resize');
  assert.match(css, /\.console-table\.is-col-resizing \.ant-table-thead,\s*\.console-table\.is-col-resizing \.ant-table-tbody\s*\{[^}]*pointer-events:\s*none !important/, '拖拽期必须屏蔽表内指针事件防 Tooltip 弹出与 hover 抖动');
  assert.match(css, /\.infra-col-resize-guide\s*\{/, '缺垂直引导线样式');
  assert.match(css, /\.infra-col-resize-pill\s*\{/, '缺实时像素胶囊样式');
});

test('主表列工厂：用户手动调宽后跳过自动填充/缩放，杜绝松手回弹', () => {
  const connCols = readSrc('features/connections/connectionColumns.tsx');
  const resCols = readSrc('features/resource-locator/resourceColumns.tsx');
  assert.match(connCols, /const hasUserWidths = Boolean\(tablePrefs\.widths && Object\.keys\(tablePrefs\.widths\)\.length > 0\);/, '连接表列工厂缺用户列宽优先守卫');
  assert.match(connCols, /if \(!hasUserWidths && base\.length >= 2 && tableContentWidth > 0\)/, '连接表存在用户列宽时不得再次叠加宽屏填充');
  assert.match(resCols, /const hasUserWidths = Boolean\(tablePrefs\.widths && Object\.keys\(tablePrefs\.widths\)\.length > 0\);/, '资源表列工厂缺用户列宽优先守卫');
  assert.match(resCols, /if \(!hasUserWidths && columns\.length >= 2 && tableContentWidth > 0\)/, '资源表存在用户列宽时不得再被等比缩放回弹');
});

test('ConsoleTable：Home 键直接复位该列 + 自定义列宽自动提供 scroll.x 与 fixed 布局', () => {
  const engine = readSrc('components/table/ConsoleTable.tsx');
  assert.match(engine, /const resolvedTableLayout = passthrough\.tableLayout \?\? \(hasResizableColumn \? 'fixed' : undefined\);/, '可调宽表必须默认 fixed 布局保障 1:1 跟手');
  assert.match(engine, /console-table--custom-widths/, '缺自定义列宽态类名');
  assert.match(engine, /if \(event\.key === 'Home'\)\s*\{\s*event\.preventDefault\(\);\s*ctx\.resetWidth\(key\);\s*return;\s*\}/, 'Home 键必须直接调用 resetWidth（兼容 widthsFromColumns 宿主）');
});
