import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **antd 组件令牌必须下发到正确层级且真的生效**（2026-11-14）。
 *
 * <h3>踩到的坑</h3>
 * 本仓此前只给 `ConfigProvider` 传了 3 个颜色令牌，**完全没有 `components` 段**——
 * 于是按钮、输入框、下拉、表格、标签全部走 antd 默认值：控件 32px 高、
 * 按钮带 `rgba(0,0,0,.02) 0 2px` 投影（廉价感的主要来源）、表头圆角 `8px 0 0 0`。
 *
 * 补齐时又踩第二个坑：**`components` 必须与 `token` 平级**。
 * antd 的 `ThemeConfig` 形如 `{ algorithm, token: {...}, components: {...} }`，
 * 第一版把组件令牌塞进 `token` 里，**浏览器实测控件仍是 32px、按钮仍带投影**——
 * 写进去了但 antd 根本不读。这类「配置放错层级」不报错，只会静默失效。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>`tokens.ts` 必须导出平级的 `INFRA_ANTD_COMPONENTS`；</li>
 *   <li>`ConsoleApp` 的 theme 必须同时传 `token` 与 `components`（平级）；</li>
 *   <li>组件令牌必须覆盖那几个「默认值难看」的关键组件：
 *       按钮（去投影 + 36px）、输入/下拉（36px）、表格（去表头竖线）、标签。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const tokens = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.ts'), 'utf8');
const app = readFileSync(join(CONSOLE, 'src', 'ConsoleApp.tsx'), 'utf8');

test('tokens.ts 导出平级的组件令牌', () => {
  assert.match(
    tokens,
    /export const INFRA_ANTD_COMPONENTS\s*=/,
    '缺少 INFRA_ANTD_COMPONENTS 导出——组件形态只能靠 CSS 打特异性战争',
  );
});

test('ConfigProvider 的 theme 同时传 token 与 components（平级，不是嵌套）', () => {
  const themeBlock = /const ANT_THEME = \{[\s\S]*?\} as const;/.exec(app);
  assert.ok(themeBlock, '找不到 ANT_THEME 定义');
  // ⚠ 先把注释剥掉再判断（本守卫第一版没剥，把注释里解释这个坑的
  // 「如何如何塞进 token 里」当成了真代码，误报自己）。
  // 这类「注释也算实现」的误判在本仓出现过多次。
  const block = themeBlock[0]
    .split('\n')
    .filter((line) => !/^\s*(\/\/|\*|\/\*)/.test(line))
    .join('\n');
  assert.match(block, /token:\s*INFRA_ANTD_TOKEN_TOKEN/, 'theme.token 没有指向具名令牌');
  assert.match(
    block,
    /components:\s*INFRA_ANTD_COMPONENTS/,
    'theme.components 缺失或层级错误——antd 会静默忽略，控件回到默认形态',
  );
  // 反向：不得把 components 塞进 token 里
  assert.doesNotMatch(
    block,
    /token:\s*\{[\s\S]*components:/,
    'components 被塞进了 token 内部——antd 不读，会静默失效（实测控件尺寸不变）',
  );
});

test('关键组件的令牌必须覆盖「默认值难看」的那几项', () => {
  // 按钮：去投影（廉价感主要来源）+ 36px 高
  assert.match(tokens, /Button:\s*\{[\s\S]{0,300}?controlHeight:\s*36/, '按钮未统一到 36px 高');
  assert.match(tokens, /primaryShadow:\s*'none'/, '主按钮仍有投影——那是廉价感的主要来源');
  assert.match(tokens, /defaultShadow:\s*'none'/, '默认按钮仍有投影');
  // 输入 / 下拉：与按钮同高
  assert.match(tokens, /Input:\s*\{[^}]*controlHeight:\s*36/, '输入框未与按钮同高');
  assert.match(tokens, /Select:\s*\{[^}]*controlHeight:\s*36/, '下拉未与按钮同高');
  // 表格：去掉表头竖分隔线（它让表头看起来像格子）
  assert.match(
    tokens,
    /headerSplitColor:\s*'transparent'/,
    '表头竖分隔线未去掉——它让表头看起来像密集报表',
  );
  // 标签
  assert.match(tokens, /Tag:\s*\{/, '缺少标签令牌');
});

test('圆角只有一个来源：antd 令牌与自研 CSS 同值', () => {
  // ANTD_RADIUS_LG 必须等于 6（与 --infra-radius-lg 相同）
  assert.match(
    tokens,
    /const ANTD_RADIUS_LG = 6;/,
    'antd 圆角基准必须与自研 --infra-radius-lg（6px）同值——同一界面不该有两种圆角',
  );
});
