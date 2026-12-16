import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **交互反馈必须完整，且必须遵守「减少动效」偏好**（2026-11-14 v3）。
 *
 * <h3>为什么需要这条</h3>
 * 视觉质感不只是静态样式。用户点上去、移上去有没有反馈，是「顺手」与「生硬」的分界。
 * 实测发现两类缺口：
 *
 * 1. **4 处 hover 改背景/颜色却没有任何过渡** —— 鼠标移上去颜色"啪"地跳变，
 *    在 60fps 屏幕上尤其刺眼。补上 120ms 的 `--infra-ease-feedback` 后与全站一致。
 * 2. **`prefers-reduced-motion` 覆盖不全** —— 全站 34 处 transition / 12 处 animation，
 *    但保护块只有 5 处、且各自绑在具体选择器上。新加的过渡必然漏在保护范围外。
 *    **逐选择器加保护这条路本身就是错的**，改为一条零特异性全局兜底。
 *
 * <h3>全局兜底为什么必须用 :where()</h3>
 * 若写成 `@media (prefers-reduced-motion: reduce) { * { transition-duration: 0.01ms !important } }`，
 * 特异性虽低但 `!important` 会压过一切——实测会让 detail-drawer 的 180ms 淡入也失效。
 * `:where(*, *::before, *::after)` 把特异性降到 0，配合 `!important` 只在
 * 媒体查询命中时才生效，语义正确：**系统级减少动效时，一切动效归零**。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const STYLE_DIR = join(HERE, '..', 'src', 'styles');

const FILES = readdirSync(STYLE_DIR).filter((f) => f.endsWith('.css'));
const read = (file) => readFileSync(join(STYLE_DIR, file), 'utf8');

test('改背景/颜色的 hover 规则附近必须有 transition', () => {
  const offenders = [];
  for (const file of FILES) {
    const lines = read(file).split('\n');
    lines.forEach((line, index) => {
      if (!/:hover/.test(line)) return;
      if (!/(background|color|border-color)\s*:/.test(line)) return;
      // 看该行前后 3 行内是否有 transition（涵盖「transition 在父规则块里」的常见写法）
      const window = lines.slice(Math.max(0, index - 3), index + 4).join(' ');
      if (!/transition/.test(window)) {
        offenders.push(`${file}:${index + 1} ${line.trim().slice(0, 60)}`);
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '这些 hover 改色但没有过渡——鼠标移上去颜色会"啪"地跳变。补 120ms --infra-ease-feedback：\n'
      + offenders.slice(0, 8).join('\n'),
  );
});

test('必须有全局 prefers-reduced-motion 兜底（逐选择器加保护必然漏）', () => {
  const all = FILES.map(read).join('\n');
  const hasGlobal = /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{[\s\S]{0,400}?:where\(\*/.test(all);
  assert.ok(
    hasGlobal,
    '缺少 `:where(*, *::before, *::after)` 的全局 reduced-motion 兜底——'
      + '新加的过渡会漏在保护范围外，前庭敏感用户会被强制看动效',
  );
  // 兜底必须同时管 animation 与 transition
  assert.match(all, /animation-duration:\s*0\.01ms/, '全局兜底没有归零 animation-duration');
  assert.match(all, /transition-duration:\s*0\.01ms/, '全局兜底没有归零 transition-duration');
});

test('动效令牌必须存在且被真实使用（不是定义了没人用）', () => {
  // ⚠ tokens.css 在 src/design/ 而不是 src/styles/（本守卫第一版搞错了路径，
  // 报 ENOENT 却显示成"次数不足"，差点误判成真问题）。
  const tokens = readFileSync(join(HERE, '..', 'src', 'design', 'tokens.css'), 'utf8');
  for (const name of ['--infra-duration-feedback', '--infra-ease-feedback']) {
    assert.ok(tokens.includes(name), `缺少动效令牌 ${name}`);
  }
  const all = FILES.map(read).join('\n');
  // 只数 `var(--infra-duration-feedback)` 形式的**引用**（styles/ 下不含定义行）
  const uses = (all.match(/var\(--infra-duration-feedback\)/g) || []).length;
  assert.ok(
    uses >= 8,
    `--infra-duration-feedback 只被引用了 ${uses} 次——动效令牌定义了却没人用，等于不存在`,
  );
});

test('每个 CSS 切片的括号必须配平（多余闭括号会让其后规则整片失效）', () => {
  const offenders = [];
  for (const file of FILES) {
    const text = read(file);
    const open = (text.match(/\{/g) || []).length;
    const close = (text.match(/\}/g) || []).length;
    if (open !== close) offenders.push(`${file}: { ${open} } ${close}（差 ${open - close}）`);
  }
  assert.deepEqual(
    offenders,
    [],
    '括号不配平——多余闭括号之后的所有规则会被浏览器丢弃：\n' + offenders.join('\n'),
  );
});
