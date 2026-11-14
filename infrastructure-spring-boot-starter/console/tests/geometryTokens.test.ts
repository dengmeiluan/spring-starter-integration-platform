import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **几何令牌守卫：圆角与阴影必须来自尺度**（2026-11-14）。
 *
 * <h3>为什么补这一维</h3>
 * `tokens.ts` 声称是「唯一来源」，但此前只覆盖颜色 / 字阶 / 间距 / 动效 / 密度——
 * **漏了圆角与阴影**。实测全站 `border-radius` 有 13 种取值，其中 `9px`、`10px`、`12px`
 * 各只出现一两次：那不是在表达层级，只是每次随手写的数字。
 *
 * 这类问题的特征是**没有任何一条守卫会红**——它能过所有结构测试，只有人眼看出
 * 「同一层的东西圆角不一致」。补了尺度之后才可能钉住。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>尺度本身存在且语义档位齐全；</li>
 *   <li>尺度被渲染进 CSS（否则只是 TS 里的装饰）；</li>
 *   <li>样式文件里的圆角/阴影取值必须来自尺度（或显式豁免）；</li>
 *   <li>新增裸值只能进豁免清单——**豁免清单是有预算的**，不许无限增长。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');

const tokensTs = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.ts'), 'utf8').replace(/\r\n/g, '\n');
const tokensCss = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.css'), 'utf8').replace(/\r\n/g, '\n');

const STYLE_FILES = [
  'src/styles/shell.css',
  'src/styles/connections.css',
  'src/styles/polish.css',
  'src/styles/resource-locator.css',
  'src/styles/platform-links.css',
  'src/styles/detail-drawer.css',
  'src/styles/mcp-tools.css',
  'src/styles/sources.css',
].filter((f) => existsSync(join(CONSOLE, f)));

test('半径尺度有六个语义档，阴影尺度只有三档', () => {
  // 必须**在尺度块内部**找档位，不能用 `none:\s*'...'` 全文匹配——
  // 文件里别处也有 `none:`（例如阴影尺度、CSS 值），全文匹配会让断言永远为真。
  // （本守卫第一版就踩了这个，属于第十一次同类问题。）
  const radiusBlock = /INFRA_RADIUS_SCALE = \{([\s\S]*?)\} as const/.exec(tokensTs)?.[1] ?? '';
  const shadowBlock = /INFRA_SHADOW_SCALE = \{([\s\S]*?)\} as const/.exec(tokensTs)?.[1] ?? '';
  assert.ok(radiusBlock, '找不到 INFRA_RADIUS_SCALE 定义');
  assert.ok(shadowBlock, '找不到 INFRA_SHADOW_SCALE 定义');

  for (const tier of ['none', 'sm', 'md', 'lg', 'pill', 'circle']) {
    assert.match(radiusBlock, new RegExp(`\\b${tier}:`), `半径尺度缺少 ${tier} 档`);
  }
  for (const tier of ['none', 'overlay', 'drawer']) {
    assert.match(shadowBlock, new RegExp(`\\b${tier}:`), `阴影尺度缺少 ${tier} 档`);
  }

  // 阴影档位必须少：多到能表达层级，就会被拿来表达层级
  const shadowTierCount = (shadowBlock.match(/^\s{2}\w+:/gm) || []).length;
  assert.ok(shadowTierCount <= 3, `阴影尺度有 ${shadowTierCount} 档——坐标台前提是「零投影」`);
});

test('半径与阴影尺度被渲染进 CSS（否则只是 TS 里的装饰）', () => {
  for (const tier of ['none', 'sm', 'md', 'lg', 'pill', 'circle']) {
    assert.match(tokensCss, new RegExp(`--infra-radius-${tier}:`), `tokens.css 缺少 --infra-radius-${tier}`);
  }
  for (const tier of ['none', 'overlay', 'drawer']) {
    assert.match(tokensCss, new RegExp(`--infra-shadow-${tier}:`), `tokens.css 缺少 --infra-shadow-${tier}`);
  }
});

test('样式文件里的圆角取值必须来自尺度（豁免清单有预算）', () => {
  // 允许的裸值：0 / 1px（发丝级）/ 以及 anti-design 语境下的特殊形状
  const ALLOWED_LITERALS = new Set(['0', '1px', '50%']);
  const ALLOWED_COMPOSITES = new Set(['0 2px 2px 0']); // 单边圆角（分段控件的连接边）
  const BUDGET = 8; // 裸值出现次数的上限；改这个数需要评审

  const offenders = [];
  let literalCount = 0;
  for (const file of STYLE_FILES) {
    const lines = readFileSync(join(CONSOLE, file), 'utf8').split('\n');
    lines.forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;          // 注释行
      const match = /border-radius:\s*([^;]+);/.exec(line);
      if (!match) return;
      const value = match[1].trim();
      if (value.includes('var(--infra-radius-')) return;     // 合规：用令牌
      if (ALLOWED_LITERALS.has(value)) return;
      if (ALLOWED_COMPOSITES.has(value)) return;
      literalCount += 1;
      offenders.push(`${file}:${index + 1} border-radius: ${value}`);
    });
  }
  assert.ok(
    literalCount <= BUDGET,
    `样式里有 ${literalCount} 处裸圆角值（预算 ${BUDGET}）。请改用 var(--infra-radius-*)：\n`
      + offenders.slice(0, 10).join('\n'),
  );
});

test('样式文件里的阴影取值必须来自尺度或使用 var()', () => {
  const offenders = [];
  for (const file of STYLE_FILES) {
    const lines = readFileSync(join(CONSOLE, file), 'utf8').split('\n');
    lines.forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const match = /box-shadow:\s*([^;]+);/.exec(line);
      if (!match) return;
      const value = match[1].trim().replace(/\s*!important$/, '');
      // 合规：none / var() / **纯 inset 发丝**（inset 2px 0 0 transparent 这类
      // 结构性内描边，色值本身已由所在规则用令牌决定，不构成"用阴影表达层级"）
      if (value === 'none') return;
      if (value.includes('var(--')) return;
      if (/^inset\s+[\d.]+px\s+0\s+0\s+(transparent|currentColor)$/.test(value)) return;
      // 合规：inset 0 0 0 Npx <已令牌化的色>（焦点环）
      if (/^inset\s+0\s+0\s+0\s+[\d.]+px\s+var\(--/.test(value)) return;
      offenders.push(`${file}:${index + 1} box-shadow: ${value.slice(0, 60)}`);
    });
  }
  assert.deepEqual(
    offenders,
    [],
    `样式里有阴影没用令牌（应当只有 none 或 var(--infra-shadow-*) / inset 发丝）：\n${offenders.slice(0, 8).join('\n')}`,
  );
});
