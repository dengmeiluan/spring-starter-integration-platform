import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 拖拽调宽统一机制契约（2026-11-27「同类数据同一组件」）。
 *
 * 全仓 12 处曾各写一遍 `mousedown → mousemove → mouseup`：4 处表头列宽 +
 * 7 处导航栏/分栏 + 来源契约栏。循环体一致，差异只在方向/min-max/取整；
 * 自定义表格族还缺 antd 表族已有的拖拽期 `col-resize` 光标 + 禁选反馈。
 * 现统一 utils/beginDragResize（机制与视觉反馈一份），钳制经 options 传入。
 */
const read = (file: string) => (file === 'pages/McpAccessPage.tsx'
  ? mcpAccessImplementationSource()
  : stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')))
  .replace(/\r\n/g, '\n');

test('beginDragResize：方向/取整/上下限/光标/禁选与退出复位', () => {
  const source = read('utils/beginDragResize.ts');
  assert.match(source, /startWidth \+ direction \* \(move\.clientX - startX\)/, '缺方向化位移');
  assert.match(source, /if \(round\) \{\s*next = Math\.round\(next\);/, '缺取整档');
  assert.match(source, /Math\.min\(maxWidth, next\)/, '缺上限钳制');
  assert.match(source, /Math\.max\(minWidth, next\)/, '缺下限钳制');
  assert.match(source, /document\.body\.style\.cursor = cursor/, '缺拖拽期光标（列宽 col-resize / 分栏 ew-resize）');
  assert.match(source, /document\.body\.style\.userSelect = 'none'/, '缺拖拽期禁选');
  assert.match(source, /document\.body\.style\.cursor = ''/, '松手未复位光标');
  assert.match(source, /document\.body\.style\.userSelect = ''/, '松手未复位禁选');
});

test('三页不再手写 mousemove 循环，全部走 beginDragResize', () => {
  // 2026-12-02：分栏宽度机关再收敛——保留分栏的页面全部改走 usePanelSplitWidth（单一实现），
  // 页面不再直接 import beginDragResize（机制只在共享钩子里）。
  // 2026-12-08：ConfigCenterPage 已彻底移除左侧双侧栏，不再使用分栏宽度钩子。
  for (const file of ['pages/McpAccessPage.tsx', 'pages/SourcesPage.tsx']) {
    assert.match(read(file), /usePanelSplitWidth\(\{/, `${file}：分栏宽度未走共享钩子`);
  }
  for (const file of ['pages/ConfigCenterPage.tsx', 'pages/McpAccessPage.tsx', 'pages/SourcesPage.tsx']) {
    const source = read(file);
    assert.doesNotMatch(
      source,
      /document\.addEventListener\('mousemove', onMove\)/,
      `${file}：还直接挂 mousemove（应走 beginDragResize）`,
    );
  }
});

test('分栏站点传方向与边界（左右分栏方向相反）', () => {
  // 2026-12-08：MCP 接入页拆除 02 工具/资源左右分栏后保留三处分栏：
  // 04 检查器与 01 体检在右栏（direction: -1），03 客户端目录在左栏（direction: 1）。
  const mcp = mcpAccessImplementationSource();
  for (const [fn, dir] of [
    ['startInspectorResize', 'direction: -1,'],
    ['startOverviewSplitResize', 'direction: -1,'],
    ['startClientsSplitResize', 'direction: 1,'],
  ] as const) {
    const at = mcp.indexOf(`startResize: ${fn}`);
    assert.ok(at > 0, `缺 ${fn} 的钩子接线`);
    const slice = mcp.slice(at, at + 400);
    assert.match(slice, /minWidth: [A-Z_]+,/, `${fn} 缺下限`);
    assert.match(slice, /maxWidth: [A-Z_]+,/, `${fn} 缺上限`);
    assert.match(slice, new RegExp(dir), `${fn} 方向应为 ${dir}`);
  }
  const hook = read('features/usePanelSplitWidth.ts');
  assert.match(hook, /beginDragResize\(event, \{/, '共享钩子丢了统一拖拽机制');
  assert.match(hook, /cursor: 'ew-resize'/, '共享钩子丢了分栏光标');
  assert.match(hook, /direction = 1/, '共享钩子丢了方向参数（缺省向右加宽）');
});
