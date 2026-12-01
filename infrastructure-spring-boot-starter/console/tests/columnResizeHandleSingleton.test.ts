import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 表头列宽手柄单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 六个可调表面同一组件：配置中心 cc-col-handle、MCP 审计/密钥/工具表
 * mcp-audit-col-handle、来源目录 sources-dir-col-handle，以及两张 antd 表的
 * ant-col-resize-grip（HeaderResizeGrip 只测量 th 宽，语义全部委托）。ARIA、
 * 文案、键盘（8/24、Home 复位）与焦点语义单源；几何类由宿主传入。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('组件持有完整 ARIA window-splitter 语义与单档文案', () => {
  const source = read('components/ColumnResizeHandle.tsx');
  assert.match(source, /role="separator"/, '缺 separator 角色');
  assert.match(source, /aria-orientation="vertical"/, '缺纵向声明');
  assert.match(source, /tabIndex=\{0\}/, '必须可聚焦（键盘用户要能到）');
  assert.match(source, /aria-valuemin=\{min\}/, '缺值域下界');
  assert.match(source, /aria-valuemax=\{max\}/, '缺值域上界');
  assert.match(source, /aria-valuenow=\{width\}/, '缺当前值播报');
  assert.match(source, /拖拽调整\$\{label\}列宽，双击恢复默认；←\/→ 微调（Shift 加速）/, 'aria-label 口径漂移');
  assert.match(source, /拖拽或 ←\/→ 调整宽度（Shift 加速）；双击恢复 \$\{defaultWidth\}px/, 'title 口径漂移');
  assert.doesNotMatch(source, /keyboardHint/, '键盘提示已是全表面能力，不允许两档文案回归');
  assert.match(source, /event\.stopPropagation\(\)/, '手柄键盘必须阻断冒泡（表头 th 同键另有调宽单口，会双触发）');
});

test('六个可调表面全部走同一组件，antd 表只测量不复制语义', () => {
  const hosts = [
    ['pages/ConfigCenterPage.tsx', 'cc-col-handle'],
    ['pages/McpAccessPage.tsx', 'mcp-audit-col-handle'],
    ['pages/SourcesPage.tsx', 'sources-dir-col-handle'],
  ];
  for (const [file, cls] of hosts) {
    const source = read(file);
    assert.match(source, /import \{ ColumnResizeHandle \}/, `${file}：未 import ColumnResizeHandle`);
    assert.match(source, new RegExp(`<ColumnResizeHandle[\\s\\S]{0,80}className="${cls}"`), `${file}：未使用统一组件或几何类丢失`);
    assert.doesNotMatch(source, /role="separator"\s*\n\s*aria-orientation="vertical"\s*\n\s*aria-label=\{`拖拽调整/, `${file}：又手写了一份列宽手柄 ARIA 块`);
    assert.doesNotMatch(source, /keyboardHint/, `${file}：仍在传已删除的 keyboardHint 分档`);
  }
  // antd 两表：HeaderResizeGrip 是唯一的薄包装——测量 th 宽 + 委托组件，不复制 ARIA。
  const grip = read('components/table/HeaderResizeGrip.tsx');
  assert.match(grip, /import \{ ColumnResizeHandle \} from '\.\.\/ColumnResizeHandle'/, 'antd 手柄必须委托统一组件');
  assert.match(grip, /className="ant-col-resize-grip"/, 'antd 几何类丢失');
  assert.match(grip, /getBoundingClientRect\(\)/, 'antd 手柄需要测量 th 实物宽（宽屏填充下与偏好宽不同）');
  assert.doesNotMatch(grip, /role="separator"|aria-valuenow|tabIndex/, 'antd 手柄复制了 ARIA 语义（应只在 ColumnResizeHandle）');
  // 2026-12-01：两张主表的列工厂**不再各自挂手柄**（用户实报「造轮子、交互不一致」）；
  // 手柄/列序锚/整格拖拽由 ConsoleTableSurface 单点注入，列工厂只声明标题与内容。
  for (const file of ['features/connections/connectionColumns.tsx', 'features/resource-locator/resourceColumns.tsx']) {
    const source = read(file);
    assert.doesNotMatch(source, /<HeaderResizeGrip/, `${file}：列工厂又手挂了手柄（应只由统一引擎注入）`);
    assert.doesNotMatch(source, /handleResizeKeydown\(/, `${file}：列工厂又接了一份手柄键盘`);
  }
  const surface = read('components/table/ConsoleTable.tsx');
  assert.match(surface, /<HeaderResizeGrip/, '统一引擎必须提供手柄');
  assert.match(surface, /beginTableColumnResize\(/, '统一引擎必须接右侧让位');
  assert.match(surface, /yieldedRowWidths\(/, '统一引擎必须接键盘让位');
});

test('表头键盘只有一套步长：8/24 + Home 复位（含 th 自身方向键）', () => {
  for (const file of ['pages/ConnectionsPage.tsx', 'pages/ResourceLocatorPage.tsx']) {
    const source = read(file);
    assert.doesNotMatch(source, /shiftKey \? 96 : 32/, `${file}：表头 th 仍保留第二套 ±32/±96 步长`);
    assert.match(
      source,
      /onKeyDown: \(event: React\.KeyboardEvent<HTMLTableCellElement>\) => \{\s*\n\s*if \(event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight' \|\| event\.key === 'Home'\)[\s\S]{0,700}step: 8,[\s\S]{0,200}shiftStep: 24,/,
      `${file}：表头 th 键盘未并入 8/24 与 Home`,
    );
  }
  // MCP 三张表（审计/密钥/工具）同档；16/48 只允许留在面板分栏，不得出现在表头钩子。
  const mcp = read('pages/McpAccessPage.tsx');
  assert.doesNotMatch(mcp, /handleResizeKeydown\(event, \{\s*\n\s*currentWidth: (auditColWidths|keyColWidths|widths)\[index\][\s\S]{0,200}step: 16/, 'MCP 表头仍用 16/48 第二档');
});
