import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 200% 缩放（WCAG 1.4.4）下配置中心行「字符数」不得被裁切的源码守卫（2026-11-27）。
 *
 * 实测（verify:reflow-zoom，200% = 720 CSS px）：`.config-center-row-format` 三轨
 * `96 + 64 + 1fr` 在窄档可用宽仅 ~121px，第三轨恒 0——「532 字符」被 antd ellipsis
 * 裁成空（cw=0/sw=47）。修法：@media ≤1024 内改两轨并让 `.config-center-row-size`
 * 独占第二行。此守卫钉住这条覆盖存在，防止将来改回三轨把字符数再次压没。
 */
const css = stripComments(readFileSync(
  new URL('../src/styles/config-center.css', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('窄档行格式簇：两轨 + 字符数独占整行（200% 缩放不裁字）', () => {
  const narrowStart = css.indexOf('@media (max-width: 1024px)');
  assert.ok(narrowStart > 0, '找不到 ≤1024 断点——布局域被改动');
  const section = css.slice(narrowStart);
  assert.match(
    section,
    /\.config-center-row-format\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*96px\)\s*minmax\(0,\s*64px\);/,
    '窄档格式簇必须两轨（三轨的 1fr 在 720px 下恒 0，字符数被裁成空）',
  );
  assert.match(
    section,
    /\.config-center-row-format\s*>\s*\.config-center-row-size\s*\{[^}]*grid-column:\s*1\s*\/\s*-1;/,
    '窄档字符数必须独占整行（grid-column: 1 / -1）',
  );
});
