import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **硬编码值必须收敛到令牌**（2026-11-15 量化审计后）。
 *
 * <h3>为什么</h3>
 * 量化审计量出全站字号有 **13 种**（健康区间 5–9）、圆角 12 种、间距里有 7px/9px/11px/13px
 * 这类"既不贴 4px 网格也不贴 2px 子网格"的凑数值。这不是设计，是每次改动随手写的数字。
 *
 * 收口后：字号 **8 种**、圆角仅剩 2 处发丝线（1px，非圆角语义）、
 * 19 处凑数间距归到 4px 网格。
 *
 * <h3>为什么不用「绝对禁止硬编码」</h3>
 * 有些值必须硬编码，硬禁会产生大量无意义豁免：
 * <ul>
 *   <li>图标尺寸（18px）——不是文字，不该走文字字阶；</li>
 *   <li>发丝线圆角（1px）——是激光细线的实现细节；</li>
 *   <li>2px / 6px / 10px 等小间隙——构成 2px 子网格，是有意的密度控制；</li>
 *   <li>antd 变量映射表（antd-dark-vars.css）——必须与 antd 内部值逐字一致。</li>
 * </ul>
 * 所以本守卫只钉**真正会失控的类别**：字体字号必须走令牌、真实投影必须走令牌、
 * 禁止 7/9/11/13px 这类"凑数"间距。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const STYLE_DIR = join(HERE, '..', 'src', 'styles');
const FILES = readdirSync(STYLE_DIR).filter((f) => f.endsWith('.css'));
const read = (file) => readFileSync(join(STYLE_DIR, file), 'utf8');

test('字号必须全部走字阶令牌（图标尺寸除外）', () => {
  const offenders = [];
  for (const file of FILES) {
    read(file).split('\n').forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const m = /font-size:\s*([\d.]+)px/.exec(line);
      if (!m) return;
      // 唯一豁免：左轨图标（.infra-spine-icon）——图标尺寸不是文字
      if (/infra-spine-icon/.test(read(file).split('\n').slice(Math.max(0, index - 3), index + 1).join(' '))) return;
      offenders.push(`${file}:${index + 1} font-size: ${m[1]}px`);
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '字号硬编码（应改用 var(--infra-font-size-*)）：\n' + offenders.slice(0, 10).join('\n'),
  );
});

test('真实投影必须走阴影令牌（inset 描边除外）', () => {
  const offenders = [];
  for (const file of FILES) {
    if (file === 'antd-dark-vars.css') continue; // antd 变量映射表必须逐字一致
    read(file).split('\n').forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const m = /box-shadow:\s*([^;]+);/.exec(line);
      if (!m) return;
      const value = m[1].trim().replace(/\s*!important$/, '');
      if (value === 'none') return;
      if (value.includes('var(--')) return;
      // inset 描边 / 焦点环：不是"用阴影表达层级"
      if (/^inset\s/.test(value)) return;
      offenders.push(`${file}:${index + 1} box-shadow: ${value.slice(0, 55)}`);
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '真实投影硬编码（应改用 var(--infra-shadow-*)）：\n' + offenders.join('\n'),
  );
});

test('禁止 7/9/11/13px 凑数间距（既不贴 4px 网格也不贴 2px 子网格）', () => {
  const offenders = [];
  for (const file of FILES) {
    read(file).split('\n').forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const decl = /(?:padding|margin)[\w-]*:\s*([^;]+);/.exec(line);
      if (!decl) return;
      // 只看纯数值的 px 值
      for (const m of decl[1].matchAll(/(\d+(?:\.\d+)?)px/g)) {
        const v = parseFloat(m[1]);
        if ([7, 9, 11, 13].includes(v)) {
          offenders.push(`${file}:${index + 1} ${decl[0].slice(0, 50)}`);
          break;
        }
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '这些间距是"凑数"值（视觉上无法与相邻网格值分辨，只增加不一致）：\n'
      + offenders.slice(0, 10).join('\n'),
  );
});

test('圆角必须走令牌（1px 发丝线与 0 除外）', () => {
  const offenders = [];
  for (const file of FILES) {
    read(file).split('\n').forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const m = /border-radius:\s*([^;]+);/.exec(line);
      if (!m) return;
      const value = m[1].trim();
      if (value.includes('var(--')) return;
      if (value === '0' || value === '1px') return; // 直角 / 发丝线
      if (/^50%$|^999px$/.test(value)) return; // 圆形 / 胶囊（与令牌同值）
      offenders.push(`${file}:${index + 1} border-radius: ${value.substring(0, 45)}`);
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '圆角硬编码（应改用 var(--infra-radius-*)）：\n' + offenders.join('\n'),
  );
});
