import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * **扁平语言 v2 守卫（2026-11-17）** —— 把「微信级扁平」从口头约定变成可判定的规则。
 *
 * <h3>为什么需要这一组守卫</h3>
 * 前三轮（仪表台 → 坐标台 → 本轮）把「量级」做对了：字阶 7 档、间距 7 档、对比度达标。
 * 但**结构层**一直停在后台模板语言里，而且每次讨论都回到「感觉不够扁平」——
 * 因为没有任何一条断言能判定「扁平」。用户实报「扁平化风格完全没对齐 ticket-monitoring」
 * 之后，我们做了一次量化审计（`.recon/flat-audit.md`），实测出 **99 处装饰性项**：
 * 10 处用阴影画边/画线、34 处圆角越档、41 条满宽 1px 线、14 处空心小签、
 * 5 种选中态语言并存、全局 `<i>/<em>` 正体规则缺失。
 *
 * <h3>判据从哪来</h3>
 * 参考项目 `ticket-monitoring`（其测试自称「微信级扁平化」）把它写成了可静态检测的断言：
 * 投影只归浮层、行线归零改斑马、小签柔底无描边、圆角族内同档、选中态单一语言、
 * `<i>/<em>` 全站正体写在全局重置处。本文件是那套判据在本仓的落地。
 *
 * <h3>为什么每个判据都是一个纯函数</h3>
 * 本仓踩过「假绿」的坑：守卫写得像守卫，实际正则匹配不到任何东西，于是永远绿。
 * 所以判据全部写成 `(css) => 违例[]`，再用**合成坏样例**证明它会咬（见每个 test 的
 * 「守卫自证」段）。真文件那一侧断言的只是「违例数为 0」。
 *
 * 规则正文见 docs/DESIGN-SYSTEM.md §9。
 */

const CSS_FILES = [
  'shell.css',
  'polish.css',
  'connections.css',
  'resource-locator.css',
  'detail-drawer.css',
  'sources.css',
  'platform-links.css',
  'config-center.css',
  'mcp-tools.css',
  'wechat-flat.css',
];

const style = (name: string) =>
  readFileSync(new URL(`../src/styles/${name}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const source = (rel: string) =>
  readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n');

const allStyles = () => CSS_FILES.map((name) => [name, style(name)] as const);

/**
 * 注释里的「反例」不算违例。
 *
 * 本仓的注释习惯是把**旧写法**原样写在注释里并说明为什么删掉（例如
 * 「旧写法 `var(--infra-radius-sm, 4px)` 是死 fallback」）。判据必须先剥掉注释，
 * 否则守卫会把「解释为什么不能这么写」的句子判成违规——这是本仓
 * `guardsBite` 那一类「守卫咬错人」的老坑。
 */
export const stripComments = (css: string): string => css.replace(/\/\*[\s\S]*?\*\//g, '');

/** 取某选择器的**最后一条**规则体（后声明者胜，与浏览器一致）。 */
export const lastBlock = (css: string, selector: string): string | null => {
  const body = stripComments(css);
  let last: string | null = null;
  for (const m of body.matchAll(/([^{}]*)\{([^{}]*)\}/g)) {
    if (m[1].trim().replace(/\s+/g, ' ') === selector) last = m[2];
  }
  return last;
};

// ── F1 边界只能靠底色差：不许用阴影画边 / 画线 ─────────────────────────
/**
 * `box-shadow: inset 0 0 0 1px …`（冒充描边）与 `inset 0 -1px 0 …`（冒充行线）。
 *
 * 这两类写法的共同点是「用一个没有语义的通道表达边界」：实测运行时等价于
 * 每一行每一列都画一条满宽刻度线，而审计里最难发现——它连 `border` 扫描都能躲过。
 * 唯一豁免：浮层在暗底上的必要轮廓，它与 `var(--infra-shadow-overlay)` **同一声明**。
 */
export const fakeBorderShadows = (css: string): string[] => {
  const out: string[] = [];
  for (const m of stripComments(css).matchAll(/box-shadow:\s*([^;]+);/g)) {
    const value = m[1].trim();
    if (value.includes('var(--infra-shadow-')) continue; // 浮层：轮廓与投影同声明
    // 焦点环是本仓唯一允许的 inset 环几何（2px 品牌色，`:focus-visible` 专用）：
    // 它不是边界，是「键盘焦点在哪」的信号，删掉会让键盘用户失去可见性。
    if (value === 'inset 0 0 0 2px var(--qh-primary)') continue;
    if (/^inset\s+0\s+0\s+0\b/.test(value)) out.push(value);
    else if (/^inset\s+0\s+-?1px\s+0\b/.test(value)) out.push(value);
  }
  return out;
};

test('F1 小签/行不许用 inset 阴影画边或画线', () => {
  const offenders = allStyles().flatMap(([name, css]) =>
    fakeBorderShadows(css).map((value) => `${name}: ${value}`),
  );
  assert.deepEqual(offenders, [], '用阴影画边/画线（扁平语言 v2 要求边界只靠底色差）');
  // 守卫自证：合成样例必须被抓住，否则这条断言是假的
  assert.equal(fakeBorderShadows('a { box-shadow: inset 0 0 0 1px #000; }').length, 1);
  assert.equal(fakeBorderShadows('a { box-shadow: inset 0 -1px 0 var(--qh-fill); }').length, 1);
  assert.equal(fakeBorderShadows('a { box-shadow: var(--infra-shadow-overlay), inset 0 0 0 1px #000; }').length, 0);
});

// ── F2 投影只归浮层 ────────────────────────────────────────────────
/** 允许的 `box-shadow` 值只有：none、浮层令牌、控件焦点环。 */
export const nonTokenShadows = (css: string): string[] => {
  const out: string[] = [];
  for (const m of stripComments(css).matchAll(/box-shadow:\s*([^;]+);/g)) {
    const value = m[1].trim();
    if (/^none(\s*!important)?$/.test(value)) continue;
    if (value.includes('var(--infra-shadow-overlay)') || value.includes('var(--infra-shadow-drawer)')) continue;
    // 控件焦点环：1px 同色外环与 1px 边合成一条 2px 边（2026-11-26 起取代 3px 软晕——
    // 软晕在浅底上叠出第二个圆角框，用户圈红过）。
    if (value.includes('0 0 0 1px var(--qh-primary)')) continue;
    if (value === 'inset 0 0 0 2px var(--qh-primary)') continue;     // 元素焦点环
    // 行首状态色带（异常行 3px 红 / 待验证 3px 琥珀）：这是**状态**通道，不是边界——
    // 它随行身份变化、只在异常行出现，删掉等于删掉「这行有问题」的唯一非文字信号。
    if (/^inset\s+3px\s+0\b/.test(value)) continue;
    out.push(value);
  }
  return out;
};

test('F2 投影只允许出现在浮层（或控件焦点环）', () => {
  const offenders = allStyles().flatMap(([name, css]) =>
    nonTokenShadows(css).map((value) => `${name}: ${value}`),
  );
  assert.deepEqual(offenders, [], '出现了装饰性投影（投影是浮层的专属语言）');
  assert.equal(nonTokenShadows('a { box-shadow: 0 6px 24px rgba(0,0,0,.18); }').length, 1);
  assert.equal(nonTokenShadows('a { box-shadow: 0 0 0 1px var(--qh-primary); }').length, 0);
  assert.equal(nonTokenShadows('a { box-shadow: 0 0 0 3px var(--qh-primary-bg); }').length, 1, '3px 聚焦软晕已退役，重新出现必须红');
});

// ── F3 行线归零，分隔交给斑马底 ──────────────────────────────────────
test('F3 表格单元格不画线，偶行由斑马底承担分隔', () => {
  const polish = style('polish.css');
  const td = lastBlock(stripComments(polish), '.ant-table-wrapper .ant-table .ant-table-tbody > tr > td');
  assert.ok(td, '找不到 tbody td 规则');
  assert.match(td, /border-bottom:\s*0;/, 'td 仍在画底边线');
  assert.match(td, /box-shadow:\s*none;/, 'td 又用 inset 阴影画行线（这就是上一版的病灶）');
  // 斑马不许铺在窗口化主表上：DOM 奇偶随滚动窗口漂移，色带会跟着「爬」。
  // 这两个大表实测出现过「固定列 --row-bg / 滚动列斑马」被切成白|灰|白三块的形态。
  // 逐块判：选择器里同时出现「表格行」与 `:nth-child(even)`，且规则体用了斑马令牌。
  const stripedRowSelector = (css: string): string[] =>
    [...css.matchAll(/([^{}]*)\{([^{}]*)\}/g)]
      .filter((m) => /:nth-child\(even\)/.test(m[1]) && /(^|[\s>,])tr\b|\.ant-table-row/.test(m[1]))
      .filter((m) => m[2].includes('var(--qh-row-stripe-bg)'))
      .map((m) => m[1].trim().replace(/\s+/g, ' '));
  for (const name of ['connections.css', 'resource-locator.css']) {
    assert.deepEqual(
      stripedRowSelector(stripComments(style(name))),
      [],
      `${name} 给窗口化主表接了 nth-child 斑马——滚动时色带会随窗口起点漂移`,
    );
  }
  // 守卫自证：合成样例必须被抓住
  assert.equal(stripedRowSelector('.x tr:nth-child(even) { background: var(--qh-row-stripe-bg); }').length, 1);
  assert.equal(stripedRowSelector('.x:hover { color: red; }').length, 0);
  // 但非窗口化列表必须有斑马这条分隔信号（行线已归零，不能再没有替代）：
  // 整表渲染、奇偶稳定，斑马是唯一承担「一行到哪结束」的通道。
  const striped = ['sources.css', 'resource-locator.css', 'platform-links.css', 'config-center.css', 'mcp-tools.css']
    .filter((name) => /:nth-child\(even\)[^{]*\{[^}]*var\(--qh-row-stripe-bg\)/.test(stripComments(style(name))));
  assert.ok(striped.length >= 3, `非窗口化列表没有斑马（只有 ${striped.join('/')}）——分隔信号整体丢失`);
  // 窗口化主表不许用 nth-child 斑马：DOM 奇偶随滚动窗口漂移，色带会「爬」
  const connections = style('connections.css');
  assert.match(
    connections,
    /tr\.ant-table-row:nth-child\(even\) \{ --row-bg: var\(--qh-card-bg\); \}/,
    '窗口化主表接了 nth-child 斑马——滚动时色带会随窗口起点漂移',
  );
});

// ── F3-豁免 抽屉 kv 长列表的 dashed 行分隔（2026-11-19 刀2）────────────
/**
 * 「行线归零」立法的**唯一一处 kv 豁免**，必须钉住三件事：
 * 1. 只落在 `.infrastructure-detail-list`（抽屉单列长 kv 链）——缺行线时十几行
 *    键值灰成一坨、逐行扫读会串行；dashed 比实线轻、比无线有节奏（ES SettingsGrid 同款）；
 * 2. 排除紧凑元数据变体（.infra-metadata-location 内 2px 行距，虚线会糊死）；
 * 3. 豁免必须留注释引用立法——没有「为什么豁免」的豁免会被下一个人当成回潮删掉（或抄走）。
 */
test('F3-豁免 抽屉 kv 行 dashed 分隔：只此一处、排除紧凑变体、注释引用立法', () => {
  const polish = style('polish.css');
  // 规则本体：dashed + 次级结构线令牌（不许实线、不许裸色值）
  assert.match(
    polish,
    /\.infrastructure-detail-list:not\(\.infra-metadata-location \*\) > div \+ div \{\s*border-top: 1px dashed var\(--qh-border-secondary\);/,
    '抽屉 kv 行的 dashed 豁免规则缺失或被改形态（应为 border-top dashed + 次级结构线令牌）',
  );
  // 豁免注释必须点名立法出处——否则它读起来像「有人偷偷画了条线」
  const ruleAt = polish.indexOf('.infrastructure-detail-list:not(.infra-metadata-location *)');
  const commentBefore = polish.slice(Math.max(0, ruleAt - 600), ruleAt);
  assert.match(
    commentBefore,
    /行线归零/,
    'dashed 豁免上方缺少引用「行线归零」立法的注释——豁免必须写清为什么',
  );
  // 豁免不许扩散：polish.css 里 dashed 边框只允许这一条 kv 规则
  // （ant-btn 的 .ant-btn-dashed 排除选择器不是边框声明，不计入）
  const dashedBorders = [...stripComments(polish).matchAll(/border-(top|bottom|left|right):\s*[^;]*dashed/g)];
  assert.equal(
    dashedBorders.length,
    1,
    `polish.css 出现了 ${dashedBorders.length} 条 dashed 边框（应只有 kv 豁免这一条）——豁免在扩散`,
  );
});

// ── F4 圆角族内同档，禁裸字面量与死 fallback ──────────────────────────
export const literalRadii = (css: string): string[] => {
  const out: string[] = [];
  for (const m of stripComments(css).matchAll(/border-radius:\s*([^;]+);/g)) {
    const value = m[1].trim();
    if (/^0(\s*!important)?$/.test(value)) continue;
    if (value.includes('var(--infra-radius-')) continue;
    if (value.includes('50%') || value.startsWith('0 var(--infra-radius')) continue; // 圆点 / 结构性豁免
    out.push(value);
  }
  return out;
};

test('F4 圆角只走令牌，且不许有「令牌 + 假 fallback」的死写法', () => {
  const offenders = allStyles().flatMap(([name, css]) =>
    literalRadii(css).map((value) => `${name}: ${value}`),
  );
  assert.deepEqual(offenders, [], '出现了裸圆角字面量');
  // 死 fallback：tokens.ts 里 sm 已定义，所以 `var(--infra-radius-sm, 4px)` 的 4px 永不生效，
  // 源码读 4px、渲染 2px——比越档更危险（读代码的人会得出错误结论）。
  const deadFallbacks = allStyles().flatMap(([name, css]) =>
    [...stripComments(css).matchAll(/var\(--infra-radius-[\w-]+,\s*\d+px\)/g)].map((m) => `${name}: ${m[0]}`),
  );
  assert.deepEqual(deadFallbacks, [], '存在「令牌 + 假 fallback」的死声明');
  assert.equal(literalRadii('a { border-radius: 7px; }').length, 1);
  assert.equal(literalRadii('a { border-radius: var(--infra-radius-md); }').length, 0);
});

// ── F5 小签不空心 ────────────────────────────────────────────────
/** 徽标族的「族内同档」名单：这些选择器的规则体里不许出现描边或阴影。 */
const CHIP_SELECTORS = [
  '.infra-env-tag.ant-tag',
  '.infra-env-tag--production.ant-tag',
  '.infra-env-tag--test.ant-tag',
  '.infra-semantic-tag.ant-tag',
  '.infra-semantic-tag--neutral.ant-tag',
  '.infra-tag-danger.ant-tag',
  '.infra-tag-neutral.ant-tag',
  '.mcp-tools-flag',
  '.platform-link-env.ant-tag',
];

test('F5 状态/环境/分类小签一律柔底，不许描边或加环', () => {
  const offenders: string[] = [];
  for (const [name, css] of allStyles()) {
    for (const selector of CHIP_SELECTORS) {
      const block = lastBlock(css, selector);
      if (!block) continue;
      // 逐个取值判，不用负向前瞻：`box-shadow:\s*(?!none)` 会在「空格 + none」上回溯成功，
      // 把 `box-shadow: none` 判成违规（假红比假绿更拖时间，一样要修）。
      const shadows = [...block.matchAll(/box-shadow:\s*([^;]+);/g)]
        .map((m) => m[1].trim())
        .filter((value) => value !== 'none');
      if (shadows.length) offenders.push(`${name} ${selector}: 小签带环`);
      if (/border:\s*1px/.test(block)) offenders.push(`${name} ${selector}: 小签描边`);
    }
  }
  assert.deepEqual(offenders, [], '空心小签（扁平语言 v2：语义由柔底承载）');
  // 守卫自证
  assert.ok(lastBlock('.x{color:red}', '.x') === 'color:red');
});

test('F5b 徽标族圆角统一走 md 档', () => {
  const offenders: string[] = [];
  for (const [name, css] of allStyles()) {
    for (const selector of CHIP_SELECTORS) {
      const block = lastBlock(css, selector);
      if (!block) continue;
      const radius = /border-radius:\s*([^;]+);/.exec(block);
      if (!radius) continue; // 继承基线 .ant-tag 的 md
      if (!radius[1].includes('var(--infra-radius-md)')) {
        offenders.push(`${name} ${selector}: ${radius[1].trim()}`);
      }
    }
  }
  assert.deepEqual(offenders, [], '徽标族圆角不一（应全部 md 档）');
});

// ── F6 选中态只有两种语言 ─────────────────────────────────────────
test('F6 导航/目录选中态 = 透明底 + 2×16px 品牌短竖条（不许投影、不许随圆角弯曲）', () => {
  const shell = style('shell.css');
  const active = lastBlock(shell, '.infra-spine-item.active');
  assert.ok(active, '找不到左轨当前项规则');
  assert.match(active, /box-shadow:\s*none;/, '左轨当前项又有投影');
  // 取该选择器的**全部**规则体再合并判据：窄视口媒体查询里只覆盖 `left`，
  // 「最后一条胜」会把那条增量规则误判成完整规则。
  const barBlocks = [...stripComments(shell).matchAll(/([^{}]*)\{([^{}]*)\}/g)]
    .filter((m) => m[1].trim().replace(/\s+/g, ' ') === '.infra-spine-item.active::before')
    .map((m) => m[2]);
  assert.ok(barBlocks.length > 0, '左轨当前项缺独立短竖条');
  const bar = barBlocks.join('\n');
  assert.match(bar, /width:\s*2px;/, '短竖条宽度不是 2px');
  assert.match(bar, /height:\s*16px;/, '短竖条高度不是 16px（会随行高拉成通栏色带）');
  assert.match(bar, /background:\s*var\(--qh-primary\)/, '短竖条不是品牌色');
});

// ── F7 全站正体 + 焦点环单点 ──────────────────────────────────────
test('F7 `<i>/<em>` 正体写在全局重置处（单源），不许逐处缝补', () => {
  const theme = source('theme.css');
  assert.match(
    theme.replace(/\s+/g, ' '),
    /i, em \{ font-style: normal; \}/,
    '缺少全站正体规则——`<i>/<em>` 语义容器会渲染成斜体',
  );
  // 必须与全局重置相邻（同一片区域），不能散落在某个面板里
  const at = theme.indexOf('font-style: normal;');
  assert.ok(at > 0, '找不到正体规则');
  assert.match(
    theme.slice(Math.max(0, at - 1200), at),
    /html,|#root|margin: 0/,
    '正体规则没有跟在全局重置旁边，作用域不可控',
  );
  // 逐处缝补只许减不许增：全局规则已接管，任何再写的 `font-style: normal` 都是回归信号
  const patches = allStyles().flatMap(([name, css]) =>
    css.split('\n')
      .filter((line) => line.replace(/\s/g, '') === 'font-style:normal;')
      .map(() => name),
  );
  assert.deepEqual(patches, [], '又出现了逐处 font-style:normal 缝补（全局规则已负责）');
  // 语义性斜体是另一回事：DDL 注释用斜体表达「这不是可执行代码」，允许
  assert.match(style('platform-links.css'), /font-style:\s*italic/, 'DDL 注释的斜体语义被误删');
});

test('F7b 焦点可见性有全局兜底（元素 outline 单点）', () => {
  const theme = source('theme.css');
  assert.match(theme, /:focus-visible \{[\s\S]{0,120}?outline: 2px solid var\(--qh-primary\)/);
});

// ── F8 斑马令牌存在且两套主题都定义 ────────────────────────────────
test('F8 斑马底有专属令牌（不许借 fill/半透明冒充行底）', () => {
  const tokens = source('design/tokens.ts');
  assert.match(tokens, /'row-stripe-bg':\s*'#[0-9a-f]{6}'/, '亮色斑马令牌缺失');
  assert.match(tokens, /'row-stripe-bg':\s*'#[0-9a-f]{6}'/, '暗色斑马令牌缺失');
  const stripeCount = (tokens.match(/'row-stripe-bg':/g) ?? []).length;
  assert.equal(stripeCount, 2, '斑马令牌必须在亮/暗两套色板各定义一次');
});
