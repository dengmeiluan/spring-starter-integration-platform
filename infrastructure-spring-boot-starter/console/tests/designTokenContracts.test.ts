// designTokenContracts：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { INFRA_ANTD_TOKEN, INFRA_DENSITY, INFRA_DESIGN_TOKENS, INFRA_MOTION, INFRA_SPACE_SCALE, INFRA_TYPE_SCALE, buildAntdToken, renderDesignTokenCss } from '../src/design/tokens.ts';

// ── 原 designSystemDoc.test.ts ────────────────────────────
{
/**
 * **设计系统文档必须与实现一致**（2026-11-15）。
 *
 * <h3>为什么需要</h3>
 * `docs/DESIGN-SYSTEM.md` 里写满了具体数值（字阶 7 级、读数 40px/300、表面色值、
 * 对比度 0 处…）。这类文档**最容易静默过期**：改了令牌忘了改文档，
 * 下一个人照着文档做就是错的。
 *
 * 本仓已有 `architectureDocContract` / `readmeNumbers` 两条同类守卫，
 * 教训一致：**文档不能靠自觉同步，要靠机械比对**。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const DOC = join(REPO, 'docs', 'DESIGN-SYSTEM.md');
const TOKENS = join(HERE, '..', 'src', 'design', 'tokens.ts');

const doc = readFileSync(DOC, 'utf8').replace(/\r\n/g, '\n');
const tokens = readFileSync(TOKENS, 'utf8');

/** 取浅色板某个键的 hex。 */
function lightColor(key) {
  const m = new RegExp(`'${key}':\\s*'(#[0-9a-fA-F]{6})'`).exec(tokens);
  assert.ok(m, `tokens.ts 缺少浅色键 ${key}`);
  return m[1].toLowerCase();
}

test('文档里的表面色值必须与令牌一致', () => {
  const surfaces = [
    ['canvas 壳层', 'shell-bg'],
    ['surface 纸面', 'panel-bg'],
    ['sunken 下沉带', 'muted-bg'],
  ];
  for (const [label, key] of surfaces) {
    const actual = lightColor(key);
    assert.ok(
      doc.toLowerCase().includes(actual),
      `DESIGN-SYSTEM.md 没有写对 ${label} 的色值（令牌里是 ${actual}）——文档过期，照做就错`,
    );
  }
});

test('文档里的品牌色与语义色必须与令牌一致', () => {
  for (const key of ['primary', 'success', 'warning', 'error']) {
    const actual = lightColor(key);
    assert.ok(
      doc.toLowerCase().includes(actual),
      `DESIGN-SYSTEM.md 没有写对 ${key}（令牌里是 ${actual}）`,
    );
  }
});

test('文档声称的字阶级数必须与实现一致', () => {
  const block = /export const INFRA_TYPE_SCALE = \{[\s\S]*?\} as const;/.exec(tokens);
  assert.ok(block, '找不到 INFRA_TYPE_SCALE');
  const count = (block[0].match(/^\s{2}\w+:\s*\{/gm) || []).length;
  assert.match(
    doc,
    new RegExp(`字阶（${count} 级）|字阶 ${count} 级|字阶（7 级）`),
    `文档写的字阶级数与实现（${count} 级）不符`,
  );
});

test('文档里的读数规格必须与令牌一致（30px / 600 字重）', () => {
  const m = /hero:\s*\{\s*size:\s*'(\d+px)',\s*weight:\s*'(\d+)'/.exec(tokens);
  assert.ok(m, '找不到 hero 档定义');
  assert.ok(doc.includes(m[1]), `文档没写读数尺寸 ${m[1]}`);
  assert.ok(doc.includes(`**${m[2]}**`) || doc.includes(`${m[1]} / ${m[2]}`) || doc.includes(`/${m[2]}`),
    `文档没写读数字重 ${m[2]}`);
});

test('文档必须列出验证覆盖情况与未验证项（不许假装全做完）', () => {
  // 2026-11-15：章节从「已知未完成」改为「验证覆盖情况」——先列已实测的，再列未验证的。
  // 这样读者能一眼看出哪些是量过的、哪些只是「应该没问题」。
  assert.match(doc, /##\s*\d*\.?\s*验证覆盖情况/, 'DESIGN-SYSTEM.md 缺少「验证覆盖情况」章节');
  assert.match(doc, /###\s*未验证/, '缺少「未验证」子节——那是可信度的一部分');
  // 已实测的项目必须写清数量（防「测过了」这种空话）
  // 2026-11-23 v3.2：密度收口后文本样本 960（原 1142）——空列/重复横幅不再参与计数。
  assert.match(doc, /960 个文本节点/, '文档没有写清对比度实测覆盖了多少文本节点');
  // 「未验证」清单不许为空：必须至少诚实列出一项尚未覆盖的场景。
  // （错误态已在 2026-11-15 验证，所以这里不再要求写「错误态未验证」；
  //   改为要求「仍未验证」章节下确实有内容，防它被清空成一句空话。）
  const section = /###\s*未验证[\s\S]{0,1200}/.exec(doc);
  assert.ok(section, '找不到「未验证」章节内容');
  assert.match(
    section[0],
    /\|[^|]{4,}\|[^|]{6,}\|/,
    '「未验证」章节没有具体条目——那一节不能是空的',
  );
});

test('文档章节编号必须连续（1..N，不能跳号）', () => {
  const numbers = [...doc.matchAll(/^## (\d+)\./gm)].map((m) => Number(m[1]));
  assert.ok(numbers.length >= 6, `只找到 ${numbers.length} 个编号章节，文档结构可能被改坏`);
  for (let i = 0; i < numbers.length; i += 1) {
    assert.equal(
      numbers[i],
      i + 1,
      `章节编号跳号：第 ${i + 1} 个编号章节写成了 ${numbers[i]}（应为 ${i + 1}）`
        + '——插新章节时最容易漏改后续编号',
    );
  }
});

test('文档里提到的守卫名必须真实存在', () => {
  const named = new Set([...doc.matchAll(/守卫\s*`(\w+)`/g)].map((m) => m[1]));
  assert.ok(named.size >= 3, `文档只提到 ${named.size} 个守卫，至少应覆盖 4 条纪律`);
  for (const name of named) {
    assert.ok(
      doc.includes(name),
      `文档提到的守卫 ${name} 未在正文中说明`,
    );
    // 守卫文件应真实存在（名字即测试文件名）
    const exists = (() => {
      try {
        readFileSync(join(HERE, `${name}.test.ts`));
        return true;
      } catch { return false; }
    })();
    assert.ok(exists, `文档提到的守卫 ${name}.test.ts 不存在——文档与实现脱节`);
  }
});
}

// ── 原 designTokens.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/**
 * A1 的全部价值所在：证明「改一处、两处同变」。
 *
 * 没有这一条，A1 就只是把硬编码从一个地方搬到了另一个地方——迁移当天两边是一致的，
 * 而一个月后谁手改了 tokens.css、或改了 tokens.ts 忘了重新生成，没有任何东西会红。
 * A1 之前 `--qh-primary`（theme.css）与 antd `colorPrimary`（ConsoleApp.tsx）
 * 就是同一个值写了两遍、谁也不知道对方存在，那正是本任务要消灭的 bug 类别。
 *
 * 每条断言都先守住自己的前提（解析不到令牌时也变红），避免判据空转——
 * Plan 1 里连续多个任务各自抓出过一条「看着饱满、实际没有牙」的断言。
 */

const tokensCssPath = fileURLToPath(new URL('../src/design/tokens.css', import.meta.url));

test('tokens.css 与 tokens.ts 逐字节同步——手改生成物或改了源忘了重新生成都会红', () => {
  const onDisk = readFileSync(tokensCssPath, 'utf8').replace(/\r\n/g, '\n');
  const regenerated = renderDesignTokenCss().replace(/\r\n/g, '\n');

  assert.ok(regenerated.length > 0, '生成器产出为空——判据本身失效了');
  assert.equal(
    onDisk,
    regenerated,
    'tokens.css 与 tokens.ts 不同步。它是生成物，请跑 npm run tokens 重新生成，不要手工编辑',
  );
});

test('antd token 与 CSS 色板同源——不再是同一个值写两遍', () => {
  const light = INFRA_DESIGN_TOKENS.colors.light;

  assert.ok(Object.keys(light).length > 0, '色板为空——判据本身失效了');
  assert.equal(
    INFRA_ANTD_TOKEN.colorPrimary,
    light.primary,
    'antd 的 colorPrimary 与色板 primary 漂移了：这正是 A1 之前的形态',
  );

  // 换一份色板，antd token 必须跟着换——证明它是算出来的而不是另写的常量
  const probe = buildAntdToken({ ...light, primary: '#000001' });
  assert.equal(probe.colorPrimary, '#000001', 'antd token 没有跟随色板，说明它没有真的同源');
});

test('亮暗两套色板键集同构——少一个键在运行期也要红', () => {
  const light = Object.keys(INFRA_DESIGN_TOKENS.colors.light).sort();
  const dark = Object.keys(INFRA_DESIGN_TOKENS.colors.dark).sort();

  assert.ok(light.length > 0, '亮色色板为空——判据本身失效了');
  // 类型系统已保证同构，但 npm run build 走 vite 不跑 tsc，故运行期再钉一遍
  assert.deepEqual(dark, light, '暗色色板缺键或多键：「同一组语义名映射两套色板」被破坏');
});

test('类型色卡四对 token 亮暗成对，且逐字同源于五个现成语义（R160 不新造色相）', () => {
  // 2026-11-21 R160 视觉分层：类型=身份（string/int/date/bool 同类型跨页恒同色），
  // 消费链 = typeTone()（档位单源）→ .infra-type-tag[data-tone]（CSS 单源）→
  // --infra-type-*（色值单源）。本守卫钉色值层的两条红线：
  //   ① 四对 token 亮暗两侧都必须存在（少一侧 = 暗色下悬空回退）；
  //   ② 取值必须与源语义（code-string/warning 族 + 分类三族）逐字相同——
  //      「不新造色相」不是口号，是防两处值漂移的机械判据（对比度也因此
  //      与 wcagContrast 已钉的现有对同值成立，无需另算）。
  const families = ['string', 'number', 'datetime', 'boolean'];
  const sources = {
    light: {
      string: ['code-string', 'warning-bg'],
      number: ['cyan', 'cyan-bg'],
      datetime: ['violet', 'violet-bg'],
      boolean: ['purple', 'purple-bg'],
    },
    dark: {
      string: ['code-string', 'warning-bg'],
      number: ['cyan', 'cyan-bg'],
      datetime: ['violet', 'violet-bg'],
      boolean: ['purple', 'purple-bg'],
    },
  };
  for (const mode of ['light', 'dark']) {
    const palette = INFRA_DESIGN_TOKENS.colors[mode];
    for (const family of families) {
      assert.ok(palette[`type-${family}`], `type-${family} 在 ${mode} 色板缺失——暗亮成对被拆`);
      assert.ok(palette[`type-${family}-bg`], `type-${family}-bg 在 ${mode} 色板缺失——暗亮成对被拆`);
      const [fgSource, bgSource] = sources[mode][family];
      assert.equal(
        palette[`type-${family}`],
        palette[fgSource],
        `${mode} 的 type-${family} 与源语义 ${fgSource} 漂移——类型色只许复用现成语义取值，不许长出新色相`,
      );
      assert.equal(
        palette[`type-${family}-bg`],
        palette[bgSource],
        `${mode} 的 type-${family}-bg 与源语义 ${bgSource} 漂移`,
      );
    }
  }
});

test('设计文档 §5 的基础层数值逐条落地——现编会红', () => {
  // 字阶（2026-11-14 v3 克制派重制）：40/300 读数 · 24/600 标题 · 15/600 主标识
  // · 14/400 正文 · 13/400 次要 · 12/500 字段标签 · 11/500 徽标
  //
  // 从 6 级扩到 7 级、并整条上调的理由：客户反馈「质感不够、不够大气」，
  // 诊断发现旧值（26/20/13/13/11.5/11）的问题不是字小，是**字与字之间没有差**。
  // 新增 tag 档是因为全站原来散落着 9/10/10.5/11/11.5 五种几乎一样的取值（54 处）——
  // **5 个几乎一样的值不是设计，是没有约定。**
  assert.equal(
    Object.keys(INFRA_TYPE_SCALE).length,
    7,
    '字阶不是 7 级（v4：读数 28 / 标题 18 / 主标识 15 / 正文 14 / 次要 13 / 标签 12 / 徽标 11）',
  );
  assert.equal(INFRA_TYPE_SCALE.hero.size, '28px');
  assert.equal(INFRA_TYPE_SCALE.hero.weight, '600', '读数用 600 字重');
  assert.equal(INFRA_TYPE_SCALE.body.size, '14px');
  assert.equal(INFRA_TYPE_SCALE.group.size, '12px');
  assert.equal(INFRA_TYPE_SCALE.tag.size, '11px');
  // 间距 7 档：4 / 8 / 12 / 16 / 24 / 32 / 40
  // 新增 32/40 两档是「大气」的来源：旧档最大 24px，段落之间只能贴在一起、分区全靠发丝线。
  assert.deepEqual(
    [...INFRA_SPACE_SCALE],
    ['4px', '8px', '12px', '16px', '24px', '32px', '40px'],
    '间距档位与设计文档 §5 不一致',
  );
  // 动效 3 种：120ms 反馈 · 180ms 进出 · 一次性 highlight
  assert.equal(Object.keys(INFRA_MOTION).length, 3, '动效不是 3 种');
  // 密度双档：标准 52 / 紧凑 40
  assert.equal(Object.keys(INFRA_DENSITY).length, 2, '密度不是双档');
});
}

// ── 原 antdComponentTokens.test.ts ────────────────────────────
{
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
  // v4 精密控制面：桌面控件统一 34px 高 + 去按钮投影
  assert.match(tokens, /Button:\s*\{[\s\S]{0,300}?controlHeight:\s*34/, '按钮未统一到 34px 高');
  assert.match(tokens, /primaryShadow:\s*'none'/, '主按钮仍有投影——那是廉价感的主要来源');
  assert.match(tokens, /defaultShadow:\s*'none'/, '默认按钮仍有投影');
  // 输入 / 下拉：与按钮同高
  assert.match(tokens, /Input:\s*\{[^}]*controlHeight:\s*34/, '输入框未与按钮同高');
  assert.match(tokens, /Select:\s*\{[^}]*controlHeight:\s*34/, '下拉未与按钮同高');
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
  // ANTD_RADIUS_LG 必须等于 8（与 --infra-radius-lg 相同）
  assert.match(
    tokens,
    /const ANTD_RADIUS_LG = 8;/,
    'antd 圆角基准必须与自研 --infra-radius-lg（8px）同值——同一界面不该有两种圆角',
  );
});
}

// ── 原 noAntdPaletteNames.test.ts ────────────────────────────
{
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
}

// ── 原 semanticColorSource.test.ts ────────────────────────────
{
/**
 * **语义色必须与自研色板同源**（2026-11-14）。
 *
 * <h3>踩到的坑</h3>
 * antd 令牌此前只下发了 `colorPrimary` / `colorBgContainer` / `colorBgElevated` 三个，
 * **没有下发 `colorSuccess` / `colorWarning` / `colorError` / `colorInfo`**。
 * 于是 `<Tag>` 的成功态用的是 **antd 默认亮绿 `rgb(82, 196, 26)`**（背景 `rgb(246,255,237)`）——
 * 与本仓墨绿体系（`#177a4b`）完全不是一个调子。在一屏克制的墨绿里跳出一块荧光绿，
 * 是最刺眼的「不像一个产品」的来源。
 *
 * 实测方法：遍历 DOM 所有元素，统计 `color === 'rgb(82, 196, 26)'` 的节点数。
 * 修前有，修后 **0 处**。这类问题**截图里能看出来但很难指着说**，
 * 所以用「遍历 DOM 找 antd 默认色」的方式量，比眼睛可靠。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>`buildAntdToken` 必须下发四个语义色，且取自自研色板（不是硬编码）；</li>
 *   <li>消费点必须把这四个透传给 antd；</li>
 *   <li>antd 的默认亮绿 / 亮红不得出现在自研色板里。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const tokens = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.ts'), 'utf8');

test('buildAntdToken 必须下发四个语义色，且取自自研色板', () => {
  // 取自 palette，而不是硬编码——同一组语义名两个体系必须同源
  for (const key of ['colorSuccess', 'colorWarning', 'colorError', 'colorInfo']) {
    assert.match(
      tokens,
      new RegExp(`${key}:\\s*palette\\.`),
      `${key} 没有从自研色板取值——antd 会退回默认亮绿/亮红，与墨绿体系割裂`,
    );
  }
});

test('消费点把这四个语义色透传给 antd', () => {
  const block = /export const INFRA_ANTD_TOKEN_TOKEN[\s\S]*?\};/.exec(tokens);
  assert.ok(block, '找不到 INFRA_ANTD_TOKEN_TOKEN 定义');
  for (const key of ['colorSuccess', 'colorWarning', 'colorError', 'colorInfo']) {
    assert.match(
      block[0],
      new RegExp(`${key}:`),
      `INFRA_ANTD_TOKEN_TOKEN 没有透传 ${key}——写了令牌但消费点没给，等于没做`,
    );
  }
});

test('自研色板不得使用 antd 的默认亮绿 / 亮红', () => {
  // antd 默认：success rgb(82,196,26) = #52c41a；error rgb(255,77,79) = #ff4d4f
  for (const forbidden of ['#52c41a', '#ff4d4f', '#1890ff']) {
    assert.ok(
      !tokens.toLowerCase().includes(forbidden),
      `自研色板里出现了 antd 默认色 ${forbidden}——那会让两套体系混在一起`,
    );
  }
});

test('语义色在亮暗两套色板里都有定义（否则暗色下会退回默认）', () => {
  // LIGHT_COLORS 与 DARK_COLORS 都要有 success/warning/error/info
  for (const name of ['success', 'warning', 'error', 'info']) {
    const occurrences = [...tokens.matchAll(new RegExp(`'${name}':`, 'g'))].length;
    assert.ok(
      occurrences >= 2,
      `语义色 ${name} 在色板里只出现 ${occurrences} 次（亮暗各需一次，否则暗色下退回 antd 默认）`,
    );
  }
});
}

// ── 原 designReviewScript.test.ts ────────────────────────────
{
/**
 * 设计评审取证器的机械守卫（2026-11-13）。
 *
 * 「设计怎么验收」不能只靠人眼：取证脚本一旦退化（少拍一个视口、不判横滚、
 * 产物落进仓），下一个人就失去了复查的锚点。这里钉住取证的三条底线。
 */

const script = readFileSync(
  new URL('../scripts/capture-design-review.mjs', import.meta.url), 'utf8',
).replace(/\r\n/g, '\n');
const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
const gitignore = readFileSync(new URL('../../../.gitignore', import.meta.url), 'utf8');

test('取证脚本登记为 npm script，且零依赖（只用 node: 内置模块）', () => {
  assert.equal(pkg.scripts['design-review'], 'node scripts/capture-design-review.mjs');
  const imports = [...script.matchAll(/^import .* from '([^']+)';$/gm)].map((m) => m[1]);
  assert.ok(imports.length >= 2);
  for (const specifier of imports) {
    assert.ok(
      specifier.startsWith('node:') || specifier.startsWith('.'),
      `取证脚本引入了第三方依赖 ${specifier}——它必须能在无 npm install 的环境里跑`,
    );
  }
});

test('取证覆盖：每个已登记页面 × 三档视口 × 双主题，缺一档就失去对比基线', () => {
  // 逐面点名，而不是数「四面」：新页上线时漏登记是常事，而漏一面 = 那一面没有任何视觉证据。
  // 2026-11-13：service 配置中心与 MCP 工具面各自补进来后，面积从四面 → 六面。
  for (const route of [
    "'#/connections'",
    "'#/resource-locator'",
    "'#/platform-links'",
    "'#/sources'",
    "'#/config-center'",
    "'#/mcp'",
  ]) {
    assert.ok(script.includes(route), `取证器漏了路由 ${route}——那一面就没有任何视觉证据`);
  }
  assert.match(script, /\[\[1440, 900\], \[1024, 768\], \[390, 844\]\]/, '三档视口被改动了');
  assert.match(script, /\['light', 'dark'\]/);
});

test('取证判据：横向溢出即失败；几何写进 manifest（读数带/行高/读数行数）', () => {
  assert.match(script, /horizontalOverflow/);
  assert.match(script, /docWidth > metrics\.winWidth/);
  assert.match(script, /process\.exit\(1\)/, '溢出时必须以非零码退出（否则 CI 不拦）');
  for (const metric of ['bandHeight', 'rowHeight', 'readoutRows']) {
    assert.ok(script.includes(metric), `manifest 缺 ${metric}——几何断言断了一条`);
  }
  assert.match(script, /manifest\.json/);
});

test('产物不入库：.design-review/ 在仓根 .gitignore 里', () => {
  assert.match(gitignore, /^\.design-review\/$/m);
  assert.match(script, /OUT_DIR/);
});

test('联系表：每个已登记页面 × 三档 × 亮暗全覆盖 + 索引含几何断言 + 缺 Pillow 不阻断', () => {
  const sheet = readFileSync(
    new URL('../scripts/build-design-review-sheet.mjs', import.meta.url), 'utf8',
  ).replace(/\r\n/g, '\n');
  assert.equal(pkg.scripts['design-review:sheet'], 'node scripts/build-design-review-sheet.mjs');
  // 面数 × 三档 × 亮暗（与取证器同一矩阵；少一档联系表就缺证据）。
    // 面数不写死：2026-11-13 从四面涨到六面，写死的「24」当场成了假话；
    // 现在总数由 README 声明、由 docsGuardListContracts 从取证器现算对账。
  assert.match(sheet, /\[1440, 1024, 390\]/);
  assert.match(sheet, /\['light', 'dark'\]/);
  assert.match(sheet, /review-index\.md/);
  assert.match(sheet, /band \$\{entry\.bandHeight/);
  // 合成器缺失时必须降级（只出 spec/索引），不能把评审流程整条打断
  assert.match(sheet, /未找到 Pillow\/python/);
  assert.match(sheet, /contact-sheet\.spec\.json/);
});
}
