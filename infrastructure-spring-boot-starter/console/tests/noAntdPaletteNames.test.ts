import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **全站不得使用 antd 预设色名 / 默认色值**（2026-11-14）。
 *
 * <h3>为什么</h3>
 * 本仓有两套色系：自研色板（墨绿体系，`-#qh-*` 变量）与 antd 默认色板。
 * 只要在 JSX 里写 `<Tag color="gold">`，就绕过了自研色板，直接用 antd 调色板——
 * 而 antd 的 gold 是 `rgb(250,173,20)`、浅底 `rgb(255,251,230)`，
 * 与墨绿体系毫无关系。一屏克制的墨绿里跳出一块暖黄，是最刺眼的「不像一个产品」。
 *
 * <h3>实测过的三处泄漏</h3>
 * 1. `<Tag>` 成功态没下发 `colorSuccess` → antd 默认亮绿 `rgb(82,196,26)`；
 * 2. 平台链接 UAT 徽标 `color="gold"` → antd 暖黄浅底 `rgb(255,251,230)`；
 * 3. 资源页两处 `color="gold"` → 同上。
 *
 * 全站扫描（遍历 DOM 找 `rgb(82,196,26)` 等默认值）修前有多处，修后 **0 处**。
 *
 * <h3>本守卫钉什么</h3>
 * 静态检查 `.tsx` 里不得出现 antd 预设色名字面量。这类问题**靠读代码看不出来**
 * （写 `color="gold"` 时人觉得挺自然），只能靠清单式禁止。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SRC = join(HERE, '..', 'src');

/** antd 预设色名（palette 名，非 hex）。 */
const ANTD_PALETTE_NAMES = [
  'magenta', 'red', 'volcano', 'orange', 'gold', 'lime', 'green',
  'cyan', 'blue', 'geekblue', 'purple',
];

/** 递归收集 .tsx/.ts 源文件（跳过测试目录）。 */
function collectSources(dir, acc = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === 'styles' || entry.name === '__tests__') continue;
      collectSources(full, acc);
    } else if (/\.(tsx|ts)$/.test(entry.name) && !entry.name.endsWith('.test.ts')) {
      acc.push(full);
    }
  }
  return acc;
}

test('JSX 里不得使用 antd 预设色名（会绕过自研色板）', () => {
  const offenders = [];
  for (const file of collectSources(SRC)) {
    const text = readFileSync(file, 'utf8');
    text.split('\n').forEach((line, index) => {
      // 跳过注释行
      if (/^\s*(\/\/|\*|\/\*)/.test(line)) return;
      // 匹配 color="gold" / color={'gold'} / color={cond ? 'gold' : ...} / : 'gold'
      for (const name of ANTD_PALETTE_NAMES) {
        const pattern = new RegExp(
          `color\\s*=\\s*(\\{\\s*)?['"]${name}['"]|\\?\\s*['"]${name}['"]\\s*:|:\\s*['"]${name}['"]\\s*[,}]`,
        );
        if (pattern.test(line)) {
          offenders.push(`${file.replace(SRC, 'src')}:${index + 1} ${line.trim().slice(0, 70)}`);
          break;
        }
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '这些地方用了 antd 预设色名，会引入与自研墨绿体系无关的色值。'
      + '改用 className + --qh-* 变量（见 platform-link-env--* 的写法）：\n'
      + offenders.slice(0, 8).join('\n'),
  );
});

test('JSX 里不得硬编码 antd 默认色 hex', () => {
  const FORBIDDEN = ['#52c41a', '#1677ff', '#1890ff', '#faad14', '#ff4d4f'];
  const offenders = [];
  for (const file of collectSources(SRC)) {
    const text = readFileSync(file, 'utf8').toLowerCase();
    for (const hex of FORBIDDEN) {
      if (text.includes(hex)) offenders.push(`${file.replace(SRC, 'src')} 含 ${hex}`);
    }
  }
  assert.deepEqual(offenders, [], `源码里出现 antd 默认色 hex：\n${offenders.join('\n')}`);
});

test('环境徽标必须有四种独立色调，且全部走自研类名', () => {
  const card = readFileSync(join(SRC, 'features', 'platform-links', 'PlatformLinkCard.tsx'), 'utf8');
  const block = /const ENV_TONE_CLASS[\s\S]*?\};/.exec(card);
  assert.ok(block, '找不到 ENV_TONE_CLASS');
  const classes = [...block[0].matchAll(/'(platform-link-env--[\w-]+)'/g)].map((m) => m[1]);
  assert.equal(classes.length, 4, '四个环境（production/test/uat/neutral）都要有自研类名');
  assert.equal(new Set(classes).size, 4, '四个环境的类名必须互不相同');

  // 对应 CSS 必须真的定义了这些类
  const css = readFileSync(join(SRC, 'styles', 'platform-links.css'), 'utf8');
  for (const cls of classes) {
    assert.ok(css.includes(`.${cls}`), `platform-links.css 里没有定义 .${cls} —— 类名悬空，徽标会变成无样式`);
  }
});
