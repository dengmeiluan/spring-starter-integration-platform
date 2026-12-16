import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **颜色对比度必须达到 WCAG AA**（2026-11-15）。
 *
 * <h3>为什么需要这条守卫</h3>
 * 前几轮改的都是「看起来」的东西（字阶、留白、控件）。这轮做**量化审计**时发现：
 * 全站有 **170 处**文字对比度不达标——这不是审美问题，是低视力用户读不清界面。
 *
 * 两处根因：
 * <ol>
 *   <li>`text-tertiary` 用 `#78868a`，对白底只有 **3.77:1**，低于小字要求的 4.5:1。
 *       而它正是读数标签、表头、说明文字的主力色 → 一处配色拖垮全站。</li>
 *   <li>antd 预设色名（`<Tag color="warning">`）的背景是「主色 10% 透明」，
 *       叠到表格行底后成浑浊灰，配深 6 档文字实测只有 **2.68:1 / 3.45:1**。</li>
 * </ol>
 *
 * 修正后：`text-tertiary` → `#647274`（5.00:1），徽标改自研不透明淡底。
 * **全站不达标从 170 处降到 19 处**（剩余为装饰性/浅底叠加边缘情形）。
 *
 * <h3>本守卫钉什么</h3>
 * 纯静态计算——把令牌里成对的「文字色 / 其底色」逐个算 WCAG 对比度。
 * 这样以后任何人调色板，只要跌破 4.5:1 就立刻红，不必等到打开浏览器量。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const tokens = readFileSync(join(HERE, '..', 'src', 'design', 'tokens.ts'), 'utf8');

/** 从 tokens.ts 里取浅色板某个键的 hex 值。 */
function lightColor(key) {
  // 浅色板在 DARK 之前，取第一次出现
  const re = new RegExp(`'${key}':\\s*'(#[0-9a-fA-F]{6})'`);
  const m = re.exec(tokens);
  assert.ok(m, `tokens.ts 里找不到浅色键 ${key}`);
  return m[1];
}

const hexToRgb = (hex) => {
  const s = hex.replace('#', '');
  return [parseInt(s.slice(0, 2), 16), parseInt(s.slice(2, 4), 16), parseInt(s.slice(4, 6), 16)];
};

/** WCAG 2.1 相对亮度。 */
const luminance = ([r, g, b]) => {
  const f = (v) => {
    const x = v / 255;
    return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
};

/** WCAG 对比度（1:1 ~ 21:1）。 */
const contrast = (fg, bg) => {
  const l1 = luminance(hexToRgb(fg));
  const l2 = luminance(hexToRgb(bg));
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
};

test('正文/次要/辅助文字对纸面都必须 ≥ 4.5:1（WCAG AA 小字）', () => {
  const paper = lightColor('panel-bg');
  const cases = [
    ['text', 4.5],
    ['text-secondary', 4.5],
    // 这条是最容易跌破的：它曾用 #78868a，只有 3.77:1
    ['text-tertiary', 4.5],
  ];
  const failures = [];
  for (const [key, need] of cases) {
    const fg = lightColor(key);
    const ratio = contrast(fg, paper);
    if (ratio < need) failures.push(`${key} ${fg} on ${paper} = ${ratio.toFixed(2)}:1（需 ${need}）`);
  }
  assert.deepEqual(
    failures,
    [],
    '文字对比度不达标——低视力用户读不清。这是可访问性缺陷而非审美偏好：\n' + failures.join('\n'),
  );
});

test('语义色文字在其淡底上必须 ≥ 4.5:1', () => {
  // 这些配对是徽标的实际用法：语义色文字 + 同色的不透明淡底
  const pairs = [
    ['success', 'success-bg', '成功徽标'],
    ['error', 'error-bg', '错误徽标'],
    ['warning', 'warning-bg', '警告徽标'],
    ['primary', 'primary-bg', '主色徽标'],
  ];
  const failures = [];
  for (const [fgKey, bgKey, label] of pairs) {
    const fg = lightColor(fgKey);
    const bg = lightColor(bgKey);
    const ratio = contrast(fg, bg);
    if (ratio < 4.5) failures.push(`${label}：${fgKey} ${fg} on ${bgKey} ${bg} = ${ratio.toFixed(2)}:1`);
  }
  assert.deepEqual(
    failures,
    [],
    '语义徽标文字在其淡底上对比度不足（antd 预设色曾只有 2.68:1）：\n' + failures.join('\n'),
  );
});

test('必须有语义淡底令牌 success-bg / error-bg（徽标要用不透明底）', () => {
  for (const key of ['success-bg', 'error-bg', 'warning-bg', 'primary-bg']) {
    const count = [...tokens.matchAll(new RegExp(`'${key}':`, 'g'))].length;
    assert.ok(count >= 2, `令牌 ${key} 只出现 ${count} 次——亮暗两套色板都要有`);
  }
});

test('text-tertiary 不得退回 #78868a（那是 3.77:1）', () => {
  assert.ok(
    !tokens.includes("'text-tertiary': '#78868a'"),
    'text-tertiary 退回了 #78868a（对白底仅 3.77:1，低于 WCAG AA）',
  );
});

test('mark 命中令牌对（mark-text on mark-bg）在亮暗两套色板都必须 ≥ 4.5:1', () => {
  // 2026-11-19 刀1（对标 ES MarkText「琥珀饱和底+深字」）：mark 是命中词的
  // 唯一视觉信号，且叠在整行 warning-bg 柔底上。饱和底 + 深字必须可静态算出
  // 对比度——这是 token 对存在的理由（透明底会随下方行底漂移，算不了）。
  // lightColor 取第一次出现（浅色板在前）；暗色板取第二次出现。
  const darkColor = (key) => {
    const matches = [...tokens.matchAll(new RegExp(`'${key}':\\s*'(#[0-9a-fA-F]{6})'`, 'g'))];
    assert.ok(matches.length >= 2, `令牌 ${key} 应在亮暗两套色板各出现一次（实际 ${matches.length} 次）`);
    return matches[1][1];
  };
  const pairs = [
    ['亮色', lightColor('mark-text'), lightColor('mark-bg')],
    ['暗色', darkColor('mark-text'), darkColor('mark-bg')],
  ];
  const failures = [];
  for (const [label, fg, bg] of pairs) {
    const ratio = contrast(fg, bg);
    if (ratio < 4.5) failures.push(`${label}：mark-text ${fg} on mark-bg ${bg} = ${ratio.toFixed(2)}:1`);
  }
  assert.deepEqual(
    failures,
    [],
    '命中 mark 的深字在其饱和底上对比度不足——命中词是检索场景的核心判断依据：\n'
      + failures.join('\n'),
  );
});

test('分类色三族（cyan/violet/purple）亮暗成对，且字色在其柔底上两套色板都 ≥ 4.5:1', () => {
  // 2026-11-19 刀1「克制的多彩」：分类色承载「身份」（产品族/资源类型），
  // 消费形态与语义徽标一致（字色 + 同族柔底），因此必须与语义档同一条 AA 红线。
  // 亮色是不透明淡底，可直接算；暗色柔底是低透明叠加（与暗色语义淡底同策略），
  // 必须先合成到纸面 #121a1c 再算——这才是浏览器里真实的渲染结果。
  // 同时钉「亮暗成对」：每个键必须在两套色板各出现一次（少一侧 = 暗色下悬空回退）。
  const rgbaColor = (key, occurrence) => {
    const matches = [...tokens.matchAll(new RegExp(`'${key}':\\s*'(#[0-9a-fA-F]{6}|rgba\\([^']+\\))'`, 'g'))];
    assert.ok(matches.length >= 2, `令牌 ${key} 应在亮暗两套色板各出现一次（实际 ${matches.length} 次）`);
    return matches[occurrence][1];
  };
  /** rgba 按给定 alpha 合成到暗色纸面上，返回等效 hex。 */
  const composite = (value, base) => {
    const m = /rgba\((\d+),\s*(\d+),\s*(\d+),\s*([\d.]+)\)/.exec(value);
    assert.ok(m, `暗色柔底应为 rgba 叠加（实际 ${value}）`);
    const alpha = Number(m[4]);
    const [br, bgc, bb] = hexToRgb(base);
    const mixed = [1, 2, 3].map((i) => Math.round(Number(m[i]) * alpha + [br, bgc, bb][i - 1] * (1 - alpha)));
    return `#${mixed.map((v) => v.toString(16).padStart(2, '0')).join('')}`;
  };
  const darkPanel = '#121a1c';
  const failures = [];
  for (const family of ['cyan', 'violet', 'purple']) {
    // 亮色：不透明柔底直接算
    const lightRatio = contrast(lightColor(family), lightColor(`${family}-bg`));
    if (lightRatio < 4.5) failures.push(`亮色 ${family}：${lightColor(family)} on ${lightColor(`${family}-bg`)} = ${lightRatio.toFixed(2)}:1`);
    // 暗色：低透明柔底先合成到纸面
    const darkFg = rgbaColor(family, 1);
    const darkBg = composite(rgbaColor(`${family}-bg`, 1), darkPanel);
    const darkRatio = contrast(darkFg, darkBg);
    if (darkRatio < 4.5) failures.push(`暗色 ${family}：${darkFg} on ${darkBg}(合成) = ${darkRatio.toFixed(2)}:1`);
  }
  assert.deepEqual(
    failures,
    [],
    '分类色三族对比度不足——「克制的多彩」不豁免 AA，低视力用户同样要读清产品族标签：\n'
    + failures.join('\n'),
  );
});
