import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

/**
 * 间距标尺守卫（2026-11-18）。
 *
 * <h3>为什么</h3>
 * 「不够有质感」的一大来源是**间距差半格**：`5px / 7px / 14px / 18px / 22px` 这类值肉眼说不出，
 * 但排在一起就是不整齐。设计侧早有标尺（`design/tokens.ts` 的 `INFRA_SPACE_SCALE`：
 * 4/8/12/16/24/32/40），CSS 里却还残留 74 处离标尺值。
 *
 * <h3>为什么不一次全改</h3>
 * 74 处分散在多个文件，逐个改成标尺值会带来成片视觉位移，需要逐页截图核对——那是若干轮的工作。
 * 所以这里**冻结现状、只降不升**：新增离标尺值立刻红，允许任何人顺手往下烧。
 *
 * <h3>为什么允许 0/1/2/6/10</h3>
 * - 0 是清零；
 * - 1/2px 是描边与光学居中（细到不构成栅格）；
 * - 6/10px 是 antd 自身的半格节奏（现网 84/107 处，且预览过视觉一致性）。
 * 其余取值一律算离标尺。
 */
const STYLES_DIR = new URL('../src/styles/', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');
const ALLOWED_PX = new Set([0, 1, 2, 4, 6, 8, 10, 12, 16, 24, 32, 40]);

/**
 * 基线（2026-11-18/19 全程）：74 → connections 62 → detail-drawer 57 → resource-locator 44
 * → polish 28 → 其余四文件 2。剩下的 2 处是 `detail-drawer.css` 里 1440px 密度断点的
 * `padding: 5px 10px` / `gap: 5px`，被高度契约锁定，属**刻意保留**。**只允许下调**。
 */
const OFF_SCALE_BASELINE = 2;
/** 已存在的离标尺取值集合：新增取值即失败（即使总数没涨，也说明引入了新"半格"）。 */
const KNOWN_OFF_SCALE_VALUES = new Set([3, 5, 14, 18, 20, 22, 26, 28, 30, 48]);

function collectOffScaleSpacing(): { total: number; byValue: Map<number, number> } {
  const byValue = new Map<number, number>();
  const files = readdirSync(STYLES_DIR).filter((name) => name.endsWith('.css'));
  for (const file of files) {
    const text = readFileSync(join(STYLES_DIR, file), 'utf8');
    for (const match of text.matchAll(/(?:padding|margin|gap|row-gap|column-gap)(?:-[a-z]+)?\s*:\s*([^;]+);/g)) {
      for (const token of match[1].split(/\s+/)) {
        const px = /^(-?\d+(?:\.\d+)?)px$/.exec(token);
        if (!px) continue;
        const value = Math.abs(parseFloat(px[1]));
        if (ALLOWED_PX.has(value)) continue;
        byValue.set(value, (byValue.get(value) || 0) + 1);
      }
    }
  }
  const total = [...byValue.values()].reduce((sum, n) => sum + n, 0);
  return { total, byValue };
}

test('间距离标尺总数不超过基线（只降不升）', () => {
  const { total, byValue } = collectOffScaleSpacing();
  const detail = [...byValue.entries()].sort((a, b) => b[1] - a[1]).map(([v, n]) => `${v}px×${n}`).join(', ');
  assert.ok(
    total <= OFF_SCALE_BASELINE,
    `离标尺间距 ${total} 处超过基线 ${OFF_SCALE_BASELINE}：${detail}`,
  );
});

test('不引入新的离标尺取值', () => {
  const { byValue } = collectOffScaleSpacing();
  const introduced = [...byValue.keys()].filter((value) => !KNOWN_OFF_SCALE_VALUES.has(value));
  assert.deepEqual(
    introduced, [],
    `新引入了离标尺间距取值：${introduced.join(', ')}（请改用 INFRA_SPACE_SCALE 或已允许的半格）`,
  );
});
