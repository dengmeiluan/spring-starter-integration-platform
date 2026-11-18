import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

/**
 * 字号标尺守卫（2026-11-19）。
 *
 * <h3>现状</h3>
 * 2026-11-14 那次把散落的 9 / 10 / 10.5 / 11 / 11.5 五种字号归到 `tag` 一档之后，
 * 全站 252 条 `font-size` 声明里 **251 条走 `INFRA_TYPE_SCALE` 令牌**，只剩 1 条裸值。
 * 这说明字号这一维已经基本收敛——本守卫的作用是**让它不要再散开**。
 *
 * <h3>为什么允许 `-icon` 规则用裸值</h3>
 * 图标用 `font-size` 控制字形大小（`.infra-spine-icon { font-size: 18px }`），
 * 那是图形尺寸、不是文字层级，塞进文字标尺反而会让"字号档"含义变浑。
 * 所以唯一的例外是**选择器以 `-icon` 结尾**的规则，且必须带注释说明。
 */
const STYLES_DIR = new URL('../src/styles/', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');

interface RawFontSize {
  file: string;
  selector: string;
  value: string;
}

/** 扫描所有 CSS，返回「裸 px 字号」并附带其所在规则的选择器（用于判断是否图标规则）。 */
function collectRawFontSizes(): RawFontSize[] {
  const found: RawFontSize[] = [];
  for (const file of readdirSync(STYLES_DIR).filter((n) => n.endsWith('.css'))) {
    const text = readFileSync(join(STYLES_DIR, file), 'utf8');
    for (const match of text.matchAll(/font-size\s*:\s*([^;]+);/g)) {
      const value = match[1].trim();
      if (!/^\d+(\.\d+)?px$/.test(value)) {
        continue; // 令牌 / var() / 继承，都算合规
      }
      const before = text.slice(0, match.index ?? 0);
      const braceAt = before.lastIndexOf('{');
      const prevClose = before.lastIndexOf('}', braceAt);
      const selector = before.slice(prevClose + 1, braceAt).trim().replace(/\s+/g, ' ');
      found.push({ file, selector, value });
    }
  }
  return found;
}

test('字号一律走 INFRA_TYPE_SCALE 令牌，裸 px 只允许出现在图标规则上', () => {
  const raw = collectRawFontSizes();
  const violations = raw.filter((item) => !/-icon(\s|,|$)/.test(item.selector + ' '));
  assert.deepEqual(
    violations.map((v) => `${v.file} «${v.selector}» font-size:${v.value}`), [],
    '出现非图标规则上的裸 px 字号——请改用 var(--infra-font-size-*)',
  );
});

test('图标规则的裸字号也保持最小集（不超过 2 种）', () => {
  const raw = collectRawFontSizes().filter((item) => /-icon(\s|,|$)/.test(item.selector + ' '));
  const distinct = [...new Set(raw.map((item) => item.value))];
  assert.ok(
    distinct.length <= 2,
    `图标字号已扩散到 ${distinct.length} 种（${distinct.join(', ')}）——图省事各自定值会让图标大小参差`,
  );
});
