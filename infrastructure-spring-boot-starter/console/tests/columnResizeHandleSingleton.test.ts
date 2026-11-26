import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 表头列宽手柄单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 四处手写 10 属性同构 `<span>`（配置中心 cc-col-handle / MCP 审计表 ×2 /
 * 密钥台账 / 来源目录 sources-dir-col-handle），role/aria 值域/双击复位全一致，
 * 只有几何类名与 title 措辞各写各的。现统一 `components/ColumnResizeHandle`：
 * 无障碍语义与文案单源，几何类由宿主传入。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('组件持有完整 ARIA window-splitter 语义与两档文案', () => {
  const source = read('components/ColumnResizeHandle.tsx');
  assert.match(source, /role="separator"/, '缺 separator 角色');
  assert.match(source, /aria-orientation="vertical"/, '缺纵向声明');
  assert.match(source, /tabIndex=\{0\}/, '必须可聚焦（键盘用户要能到）');
  assert.match(source, /aria-valuemin=\{min\}/, '缺值域下界');
  assert.match(source, /aria-valuemax=\{max\}/, '缺值域上界');
  assert.match(source, /aria-valuenow=\{width\}/, '缺当前值播报');
  assert.match(source, /拖拽调整\$\{label\}列宽，双击恢复默认/, 'aria-label 口径漂移');
  assert.match(source, /拖拽调整宽度；双击恢复 \$\{defaultWidth\}px/, '常规 title 口径漂移');
  assert.match(source, /拖拽或 ←\/→ 调整宽度（Shift 加速）；双击恢复 \$\{defaultWidth\}px/, '键盘提示档 title 漂移');
});

test('四处宿主的列宽手柄全部走组件，且持有各自几何类', () => {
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
  }
});
