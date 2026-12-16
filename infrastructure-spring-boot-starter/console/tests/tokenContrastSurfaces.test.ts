import assert from 'node:assert/strict';
import test from 'node:test';
import { INFRA_DESIGN_TOKENS } from '../src/design/tokens.ts';

/**
 * 文字令牌的对比度边界（2026-11-18）。
 *
 * <h3>为什么需要这条守卫</h3>
 * 我曾在 MCP 页实测到 11px 徽标只有 **4.36:1**，一度以为令牌本身不达标。
 * 算过才明白：`--qh-text-tertiary` 在**标准面**上是达标的（白 5.00 / 条纹 4.82 / 卡片 4.69），
 * 那 4.36 发生在**更深一档的底纹**上。也就是说令牌有一个「适用面」边界，
 * 而这条边界此前只存在于我的记忆里——下一个改样式的人还会再踩一次。
 *
 * 这里把边界写成断言，两个方向都钉住：
 *   ① 标准面上，次级/三级文字都必须 ≥ 4.5:1；
 *   ② 2026-11-25 对比度审计后：三级文字已压深到 #62676e，**在最深登记底纹上
 *      也必须 ≥4.5**——原先「深底掉档」的已知边界被消除，断言 ② 反向钉住不回退。
 */

const WHITE = '#ffffff';
const STRIPE = '#fafbfa';
const CARD = '#f6f8f7';
/** 比标准卡片更深一档的底纹（MCP 页实测出现过的那类）。 */
const DARK_TINT = '#eef1f0';

function luminance(hex: string): number {
  const value = parseInt(hex.replace('#', ''), 16);
  const channel = (v: number) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * channel((value >> 16) & 255)
    + 0.7152 * channel((value >> 8) & 255)
    + 0.0722 * channel(value & 255);
}

function contrast(a: string, b: string): number {
  const l1 = luminance(a);
  const l2 = luminance(b);
  const hi = Math.max(l1, l2);
  const lo = Math.min(l1, l2);
  return (hi + 0.05) / (lo + 0.05);
}

const token = (name: string): string => {
  const value = (INFRA_DESIGN_TOKENS.colors.light as unknown as Record<string, unknown>)[name];
  assert.equal(typeof value, 'string', `令牌 ${name} 必须是字符串色值`);
  return value as string;
};

test('标准面上：次级与三级文字都达到 WCAG AA 4.5:1', () => {
  for (const name of ['text-secondary', 'text-tertiary']) {
    for (const [surfaceName, surface] of [['白', WHITE], ['条纹', STRIPE], ['卡片', CARD]] as const) {
      const got = contrast(token(name), surface);
      assert.ok(got >= 4.5, `${name} 在${surfaceName}底上只有 ${got.toFixed(2)}:1，低于 4.5`);
    }
  }
});

test('更深底纹上：三级文字也必须 ≥4.5（2026-11-25 消除已知边界）', () => {
  const tertiary = contrast(token('text-tertiary'), DARK_TINT);
  assert.ok(tertiary >= 4.5, `三级文字在深纹底上只有 ${tertiary.toFixed(2)}:1——压深令牌或改底纹`);
  // 同样的底纹上，次级文字必须仍然达标——这就是「深底小字用次级色」的判据来源
  const secondary = contrast(token('text-secondary'), DARK_TINT);
  assert.ok(secondary >= 4.5, `次级文字在深纹底上只有 ${secondary.toFixed(2)}:1`);
});

test('主文字在任何面上都远高于 AA（不靠"差不多"过关）', () => {
  const primary = token('text');
  for (const surface of [WHITE, STRIPE, CARD, DARK_TINT]) {
    assert.ok(contrast(primary, surface) >= 7, `主文字在 ${surface} 上不足 7:1`);
  }
});

/**
 * 语义色 × 底纹的 AA 矩阵（2026-11-25，用户令「务必保证主题色完全符合人类视觉」）。
 * 与渲染级 verify:theme-contrast 互补：这里钉**调色板本身**——亮/暗两套里
 * 每个语义前景搭配自己的语义底纹（暗色底纹是半透明，按面板底合成）都必须 ≥4.5。
 * 类型色卡已由 designTokenContracts 钉「与源语义逐字同值」，这里再钉源语义本身可读。
 */
test('语义色 × 底纹：亮暗两套全部 ≥4.5（半透明底按面板合成）', () => {
  type RGBA = { r: number; g: number; b: number; a: number };
  const parseColor = (css: string): RGBA => {
    let m = /^#([0-9a-f]{6})$/i.exec(css.trim());
    if (m) {
      const v = parseInt(m[1], 16);
      return { r: (v >> 16) & 255, g: (v >> 8) & 255, b: v & 255, a: 1 };
    }
    m = /^rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)$/.exec(css.trim());
    if (m) return { r: Number(m[1]), g: Number(m[2]), b: Number(m[3]), a: m[4] === undefined ? 1 : Number(m[4]) };
    throw new Error(`无法解析色值：${css}`);
  };
  const over = (top: RGBA, bottom: RGBA): RGBA => ({
    r: top.r * top.a + bottom.r * (1 - top.a),
    g: top.g * top.a + bottom.g * (1 - top.a),
    b: top.b * top.a + bottom.b * (1 - top.a),
    a: 1,
  });
  const linear = (v: number) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  const luma = (c: RGBA) => 0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b);
  const ratio = (a: RGBA, b: RGBA) => {
    const la = luma(a);
    const lb = luma(b);
    return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
  };
  const pairs: Array<[string, string]> = [
    ['primary', 'primary-bg'], ['success', 'success-bg'], ['warning', 'warning-bg'],
    ['error', 'error-bg'], ['code-string', 'bg-code'], ['code-type', 'bg-code'],
    ['link', 'panel-bg'], ['cyan', 'cyan-bg'], ['violet', 'violet-bg'], ['purple', 'purple-bg'],
  ];
  for (const mode of ['light', 'dark'] as const) {
    const palette = INFRA_DESIGN_TOKENS.colors[mode] as unknown as Record<string, string>;
    const base = parseColor(palette['panel-bg']);
    for (const [fgKey, bgKey] of pairs) {
      if (!palette[fgKey] || !palette[bgKey]) continue;
      const bgRaw = parseColor(palette[bgKey]);
      const bg = bgRaw.a < 1 ? over(bgRaw, base) : bgRaw;
      const got = ratio(parseColor(palette[fgKey]), bg);
      assert.ok(got >= 4.5, `${mode}: ${fgKey} 在 ${bgKey} 上只有 ${got.toFixed(2)}:1——语义色需 ≥4.5`);
    }
  }
});

/**
 * 色盲可辨（2026-11-25，WCAG 1.4.1 颜色不作唯一信息载体）。
 *
 * <p>状态语义（success / warning / error）在概览色块、状态点、徽标底色上只靠颜色传达。
 * 文字标签同时存在（那是 1.4.1 的豁免路径），但若三种色在红绿色盲下不可分，
 * 用户扫一眼「一片同色」仍读不出哪块是失败——这是实打实的信息损失。
 *
 * <p>判据：用 Brettel 近似在 LMS 空间模拟 protan / deutan，转到 Lab 求 ΔE；
 * 三对语义色在两模拟下都必须 ≥9（JND 约 2.3，工程上 9 才「一眼分得开」）。
 * 现存基线：亮色 9.9、暗色 16.8。
 */
test('状态三色在 protan/deutan 下仍可分（ΔE ≥9）', () => {
  type RGB = [number, number, number];
  const parse = (css: string): RGB => {
    const m = /^#([0-9a-f]{6})$/i.exec(css.trim());
    assert.ok(m, `色值不是 6 位 hex：${css}`);
    const v = parseInt(m[1], 16);
    return [((v >> 16) & 255) / 255, ((v >> 8) & 255) / 255, (v & 255) / 255];
  };
  const lin = (c: number) => (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
  const lab = ([r0, g0, b0]: RGB) => {
    const r = lin(r0); const g = lin(g0); const b = lin(b0);
    const X = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
    const Y = 0.2126 * r + 0.7152 * g + 0.0722 * b;
    const Z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
    const f = (t: number) => (t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116);
    return [116 * f(Y) - 16, 500 * (f(X) - f(Y)), 200 * (f(Y) - f(Z))];
  };
  const simulate = ([r0, g0, b0]: RGB, kind: 'protan' | 'deutan'): RGB => {
    const r = lin(r0); const g = lin(g0); const b = lin(b0);
    const L = 17.8824 * r + 43.5161 * g + 4.11935 * b;
    const M = 3.45565 * r + 27.1554 * g + 3.86714 * b;
    const S = 0.0299566 * r + 0.184309 * g + 1.46709 * b;
    const L2 = kind === 'protan' ? 2.02344 * M - 2.52581 * S : L;
    const M2 = kind === 'deutan' ? 0.494207 * L + 1.24827 * S : M;
    const clip = (v: number) => Math.max(0, Math.min(1, v));
    return [
      clip(0.0809444479 * L2 - 0.130504409 * M2 + 0.116721066 * S),
      clip(-0.0102485335 * L2 + 0.0540193266 * M2 - 0.113614708 * S),
      clip(-0.000365296938 * L2 - 0.00412161469 * M2 + 0.693511405 * S),
    ];
  };
  const deltaE = (a: number[], b: number[]) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);

  for (const mode of ['light', 'dark'] as const) {
    const palette = INFRA_DESIGN_TOKENS.colors[mode] as unknown as Record<string, string>;
    const roles = ['success', 'warning', 'error'] as const;
    for (const kind of ['protan', 'deutan'] as const) {
      const sims = roles.map((role) => lab(simulate(parse(palette[role]), kind)));
      for (let i = 0; i < roles.length; i += 1) {
        for (let j = i + 1; j < roles.length; j += 1) {
          const d = deltaE(sims[i], sims[j]);
          assert.ok(d >= 9, `${mode}/${kind}: ${roles[i]} vs ${roles[j]} ΔE 仅 ${d.toFixed(1)}——红绿色盲下不可分，需换色相`);
        }
      }
    }
  }
});
