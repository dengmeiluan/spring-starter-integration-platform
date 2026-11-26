import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 手柄键盘调宽单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 11 处各写「Home 复位 / ←→ ±step / Shift 加速 / 钳制」：配置中心列宽与 rail、
 * MCP rail/inspector/tools/三 split/审计列/密钥列、三列小表、来源目录列。
 * 步长 8/24 与 16/48 两档、方向左右两向，但结构同构。现收进 utils/resizeKeydown，
 * 步长/方向/边界经 options 传入——本契约为单源语义兜底。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('resizeKeydown：Home 复位 + 箭头步进 + 方向 + 钳制', () => {
  const source = read('utils/resizeKeydown.ts');
  assert.match(source, /if \(event\.key === 'Home'\) \{\s*event\.preventDefault\(\);\s*onChange\(defaultWidth\);/, 'Home 缺复位默认');
  assert.match(source, /event\.key !== 'ArrowLeft' && event\.key !== 'ArrowRight'/, '缺箭头键过滤');
  assert.match(source, /\(event\.shiftKey \? shiftStep : step\)/, '缺 Shift 加速');
  assert.match(source, /leftDelta = -1/, '缺方向符号（默认左减右增）');
  assert.match(source, /Math\.min\(maxWidth, next\)/, '缺上限钳制');
  assert.match(source, /Math\.max\(minWidth, next\)/, '缺下限钳制');
});

test('三页不再残留手写的 step/Home 分支', () => {
  for (const file of ['pages/ConfigCenterPage.tsx', 'pages/McpAccessPage.tsx', 'pages/SourcesPage.tsx']) {
    const source = read(file);
    assert.match(source, /import \{ handleResizeKeydown \}/, `${file}：未 import handleResizeKeydown`);
    assert.doesNotMatch(
      source,
      /const delta = event\.key === 'ArrowLeft' \? /,
      `${file}：还残留手写方向 delta`,
    );
    assert.doesNotMatch(
      source,
      /const step = event\.shiftKey \? /,
      `${file}：还残留手写步长分支`,
    );
  }
});
