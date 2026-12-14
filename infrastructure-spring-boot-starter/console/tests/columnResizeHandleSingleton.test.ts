import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

/**
 * 表头列宽手柄单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 六个可调表面同一组件：配置中心 cc-col-handle、MCP 审计/密钥/工具表
 * mcp-audit-col-handle、来源目录 sources-dir-col-handle，以及两张 antd 表的
 * ant-col-resize-grip（HeaderResizeGrip 只测量 th 宽，语义全部委托）。ARIA、
 * 文案、键盘（8/24、Home 复位）与焦点语义单源；几何类由宿主传入。
 */
const read = (file: string) => (file === 'pages/ConnectionsPage.tsx'
  ? connectionsImplementationSource()
  : file === 'pages/McpAccessPage.tsx'
    ? mcpAccessImplementationSource()
    : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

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
  // 2026-12-01：配置中心主列表也收编统一引擎（自绘 cc-col-handle 与
  // infra.config.colWidths.v1 已删除）——所有可调表面都不再由宿主手写手柄。
  const stillHandRolled: string[] = [];
  for (const file of ['pages/ConfigCenterPage.tsx']) {
    const source = read(file);
    if (/<ColumnResizeHandle/.test(source)) stillHandRolled.push(file);
  }
  assert.deepEqual(stillHandRolled, [], '仍有宿主手写列宽手柄（应交给统一引擎注入）');
  assert.match(read('pages/ConfigCenterPage.tsx'), /storageKey="infra\.configCenter\.listColWidths\.v2"/, '配置中心主列表没有接入统一引擎的列宽记忆');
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
  // MCP 三张表 + 连接/资源主表 + 链路/抽屉子表都由统一引擎注入手柄，宿主零手写。
  for (const page of ['pages/McpAccessPage.tsx', 'pages/ResourceLocatorPage.tsx', 'pages/PipelinePage.tsx', 'pages/SourcesPage.tsx', 'features/connections/ExportDrawer.tsx']) {
    const src = read(page);
    assert.doesNotMatch(src, /<ColumnResizeHandle/, `${page}：仍在手写列宽手柄（应交给统一引擎）`);
    assert.doesNotMatch(src, /role="separator"/, `${page}：又手写了一份列宽手柄 ARIA 块`);
  }
  assert.match(mcpAccessImplementationSource(), /tableId="mcp\|(audit|keys|actions|params)"/, 'MCP 页面没有走统一表格引擎');
  const surface = read('components/table/ConsoleTable.tsx');
  // 2026-12-01：手柄只在 header.cell 工厂（HeaderResizeCell）挂一次；引擎引用工厂即可。
  assert.match(surface, /createHeaderResizeCell/, '统一引擎必须提供手柄（经 header.cell 工厂）');
  assert.doesNotMatch(surface, /<HeaderResizeGrip/, '引擎不得在列 title 里再注入第二个手柄（双源会重叠）');
  assert.match(surface, /beginTableColumnResize\(/, '统一引擎必须接列宽拖拽');
  // 2026-12-08：鼠标与键盘统一走 1:1 独立列宽（不挤压右邻、不撞右邻下限墙、末列可自由调宽），
  // Home 直接复位该列覆盖。
  assert.match(surface, /ctx\.commitWidths\(/, '统一引擎必须接键盘列宽提交');
  assert.match(surface, /ctx\.resetWidth\(key\)/, '统一引擎必须接 Home 复位');
});

test('表头键盘只有一套步长：8/24 + Home 复位（统一引擎 + 宿主残余零分叉）', () => {
  // 2026-12-07 收编：全站表头列宽键盘由 ConsoleTable 单点实现 8/24 + Home 复位。
  const engine = read('components/table/ConsoleTable.tsx');
  assert.match(engine, /event\.shiftKey \? 24 : 8/, 'ConsoleTable 缺 8/24 键盘步长');
  assert.match(engine, /event\.key === 'Home'/, 'ConsoleTable 缺 Home 复位');
  assert.match(engine, /event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight'/, 'ConsoleTable 缺 ←/→ 键盘调宽');

  for (const file of ['pages/ConnectionsPage.tsx', 'pages/ResourceLocatorPage.tsx']) {
    const source = read(file);
    assert.doesNotMatch(source, /shiftKey \? 96 : 32/, `${file}：表头 th 仍保留第二套 ±32/±96 步长`);
    if (/handleResizeKeydown\(/.test(source)) {
      assert.match(
        source,
        /onKeyDown: \(event: React\.KeyboardEvent<HTMLTableCellElement>\) => \{\s*\n\s*if \(event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight' \|\| event\.key === 'Home'\)[\s\S]{0,700}step: 8,[\s\S]{0,200}shiftStep: 24,/,
        `${file}：表头 th 键盘未并入 8/24 与 Home`,
      );
    }
  }
  // MCP 三张表（审计/密钥/工具）已由引擎接管，16/48 第二档不得出现在表头钩子。
  const mcp = mcpAccessImplementationSource();
  assert.doesNotMatch(mcp, /handleResizeKeydown\(event, \{\s*\n\s*currentWidth: (auditColWidths|keyColWidths|widths)\[index\][\s\S]{0,200}step: 16/, 'MCP 表头仍用 16/48 第二档');
  // 存储键名里含 auditColWidths/keyColWidths 是引擎的 storageKey（不是页面自持状态）
  assert.doesNotMatch(mcp, /const \[(auditColWidths|keyColWidths), set/, 'MCP 表头列宽仍由页面自持（应交给引擎）');
});


// ── 2026-12-01：手柄单源（用户实报「拖错列」的根因：同一 th 两个重叠手柄） ─────
test('单手柄单源：引擎只在 header.cell 工厂挂一次手柄', () => {
  const engine = readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8');
  // 列 title 不得注入手柄（历史双源之一，已删）；只有工厂挂。
  assert.doesNotMatch(engine, /<HeaderResizeGrip/, '引擎不得在列 title 注入手柄');
  assert.match(engine, /createHeaderResizeCell/, '手柄必须经 header.cell 工厂提供');
  const cell = readFileSync(new URL('../src/components/table/HeaderResizeCell.tsx', import.meta.url), 'utf8');
  assert.match(cell, /\{key \? \(/, '工厂必须无条件挂手柄（每个 th 恰好一个）');
  assert.doesNotMatch(cell, /renderGrip/, '不得保留 renderGrip 开关（会重新引入第二条路径）');
});
