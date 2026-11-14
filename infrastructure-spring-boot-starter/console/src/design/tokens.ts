/**
 * 基础设施控制台设计令牌 —— 唯一来源。
 *
 * 本模块同时喂两个消费方，且只喂这两个：
 *   1. antd ConfigProvider 的 token（ConsoleApp.tsx 消费 INFRA_ANTD_TOKEN）
 *   2. 全部 CSS 自定义属性（src/design/tokens.css 由 renderDesignTokenCss() 生成，勿手工编辑）
 *
 * 存在的理由（设计文档 §5）：改一处、另一处不动，就是 2.0.30 那类 bug 的整个类别。
 * A1 之前 `--qh-primary: #3574f0`（theme.css）与 antd `colorPrimary: '#3574f0'`
 * （ConsoleApp.tsx）是同一个值写了两遍，谁也不知道对方存在。
 *
 * 取值出处：色板语义名沿用 A1 时代（--qh-* 兼容别名与 200+ 引用点零回归），
 * 取值于 2026-11-12 微信扁平化（ticket-monitoring r364-flat）整体替换——
 * 由 tests/flatDesignTokens.test.ts 钉住扁平取值，玻璃紫渐变不再允许回潮。
 *   - 字阶 / 间距 / 动效 / 密度 / 等宽字体：
 *     docs/superpowers/specs/2026-08-25-infra-console-experience-rebuild-design.md §4 §5。
 */

export type ThemeMode = 'light' | 'dark';

/**
 * 亮色色板。键名即语义名，与 A1 之前 `--qh-*` 的后缀逐字一致——A1 刻意不做重命名：
 * 这些名字被 2557 行 infrastructure.css 引用了 200 多次，重命名会在既有 CSS 上制造
 * 巨大的回归面，而本任务的定位是「只统一来源、不动视觉」。
 */
const LIGHT_COLORS = {
  // 2026-11-13 第三轮「坐标台」（设计稿 §2.1）：二轮解决了「量级」，没解决「结构」——
  // 顶栏 pill 轨 + 浮起圆角面板仍是后台语言。本轮换结构（左轨 / 读数带 / 目录行），
  // 色板随之再压一档：底盘更冷更沉，信号色从青墨压到墨绿松石，纸面纯白。
  // 语义名保持不变（--qh-* 兼容别名与 200+ CSS 引用零回归），只换取值。
  'primary': '#0b6b5f',
  'info': '#0b6b5f',
  /* 左轨（spine）：承担品牌与导航的身份层，比纸面低一档、比底盘亮一档。 */
  'sidebar-bg': '#f7f9f8',
  'header-bg': '#ffffff',
  'shell-bg': '#e9edeb',
  'panel-bg': '#ffffff',
  'table-fixed-bg': '#ffffff',
  'border': '#e0e6e4',
  'text': '#0d1517',
  /* 下沉带（sunken）：表头、工具槽、读数带底——比纸面低一档、比底盘亮一档。 */
  'muted-bg': '#f4f7f6',
  /* 行悬停专用实底：半透明 fill 会破坏固定列不透明约束（横向滚动时透出内容），
     所以悬停色必须是实色令牌。 */
  'row-hover-bg': '#f2f6f5',
  'warning': '#8a5a00',
  'warning-bg': '#fdf4e3',
  'warning-border': 'rgba(138, 90, 0, 0.28)',
  'nav-text': '#52605f',
  'nav-text-hover': '#0d1517',
  'nav-text-active': '#0b6b5f',
  'text-secondary': '#4d5a5a',
  'text-tertiary': '#78868a',
  'border-secondary': '#cfd8d6',
  'card-bg': '#ffffff',
  'card-bg-hover': '#f4f7f6',
  'bg-container': '#ffffff',
  'fill': 'rgba(13, 21, 23, 0.045)',
  'fill-secondary': 'rgba(13, 21, 23, 0.075)',
  'fill-quaternary': 'rgba(13, 21, 23, 0.025)',
  'bg-code': '#f4f7f6',
  'primary-bg': '#e7f2ee',
  'code-type': '#0b6b5f',
  'code-string': '#8a5a00',
  'success': '#177a4b',
  'error': '#a92c22',
} as const;

export type ColorTokenName = keyof typeof LIGHT_COLORS;
export type ColorPalette = Record<ColorTokenName, string>;

/**
 * 暗色色板。类型标注为 ColorPalette 而非 `as const`：两套色板的键集因此由类型系统
 * 保证同构——「同一组语义名映射两套色板」不是口号，少一个键就编译不过。
 * （运行时同构另有断言，因为 `npm run build` 走 vite 不跑 tsc。）
 */
const DARK_COLORS: ColorPalette = {
  // 坐标台暗色：底盘压到近黑（#0a0f10），左轨比纸面更暗（#0f1517），纸面 #121a1c，
  // 信号色取亮松石（#5ec8b4）以满足对比度。
  'primary': '#5ec8b4',
  'info': '#5ec8b4',
  'sidebar-bg': '#0f1517',
  'header-bg': '#121a1c',
  'shell-bg': '#0a0f10',
  'panel-bg': '#121a1c',
  'table-fixed-bg': '#121a1c',
  'border': '#1f2a2c',
  'text': '#e6efec',
  'muted-bg': '#172123',
  'row-hover-bg': '#1c2729',
  'warning': '#d9a949',
  'warning-bg': 'rgba(217, 169, 73, 0.12)',
  'warning-border': 'rgba(217, 169, 73, 0.5)',
  'nav-text': '#a8b8b6',
  'nav-text-hover': '#e6efec',
  'nav-text-active': '#5ec8b4',
  'text-secondary': '#a8b8b6',
  'text-tertiary': '#7d8f8e',
  'border-secondary': '#2a3739',
  'card-bg': '#121a1c',
  'card-bg-hover': '#172123',
  'bg-container': '#121a1c',
  'fill': 'rgba(230, 239, 236, 0.05)',
  'fill-secondary': 'rgba(230, 239, 236, 0.08)',
  'fill-quaternary': 'rgba(230, 239, 236, 0.035)',
  'bg-code': '#172123',
  'primary-bg': 'rgba(94, 200, 180, 0.13)',
  'code-type': '#6fd6bf',
  'code-string': '#d9a949',
  'success': '#4fc07b',
  'error': '#ef6b6e',
};

/**
 * 字阶 6 级（坐标台设计稿 §2.2）：
 *   32px/600 读数（readout，全页唯一的大号元素——量级是这一轮的骨架）
 *   · 24px/620 页面标题（display） · 13.5px/600 主标识（strong）
 *   · 13px/400 正文（body） · 12px/400 次要（muted，出处行）
 *   · 10.5px/600 字段标签（group；中文不做 uppercase——uppercase 只对拉丁文有意义）
 * 消费点一律吃 `var(--infra-font-size-*)`，不再各自硬编码。
 */
export const INFRA_TYPE_SCALE = {
  hero: { size: '32px', weight: '600', transform: null },
  display: { size: '24px', weight: '620', transform: null },
  strong: { size: '13.5px', weight: '600', transform: null },
  body: { size: '13px', weight: '400', transform: null },
  muted: { size: '12px', weight: '400', transform: null },
  group: { size: '10.5px', weight: '600', transform: null },
} as const;

export type TypeTierName = keyof typeof INFRA_TYPE_SCALE;

/** 间距 6 档（设计文档 §5）：4 / 6 / 8 / 12 / 16 / 24。CSS 里的 magic number 收敛至此。 */
export const INFRA_SPACE_SCALE = ['4px', '6px', '8px', '12px', '16px', '24px'] as const;

/**
 * 动效 3 种（设计文档 §5）。
 *
 * 第三种「异常状态出现时一次性极轻微 highlight」设计文档只写了性质、**没有给时长**。
 * A1 不现编这个数字：durationMs 记为 null，CSS 侧因此不下发该变量——缺口留在明面上，
 * 由 B3（异常就地显形）真正落地时定，届时把数字填进本表即可两处同变。
 * 装饰性动画不在此表内：动效用于「确认发生了什么」，不是「看起来很酷」。
 */
export const INFRA_MOTION = {
  feedback: { durationMs: 120, easing: 'cubic-bezier(0.2, 0, 0, 1)', usage: 'hover/focus 反馈' },
  panel: { durationMs: 180, easing: 'cubic-bezier(0.2, 0, 0, 1)', usage: '抽屉与面板进出' },
  highlight: { durationMs: null, easing: 'cubic-bezier(0.2, 0, 0, 1)', usage: '异常状态出现时一次性极轻微 highlight（设计文档未给时长）' },
} as const;

export type MotionName = keyof typeof INFRA_MOTION;

/** 密度双档（设计稿 §2.4）：标准行高 44（一屏 ≥12 行）/ 紧凑 34（一屏 ≥18 行）。 */
export const INFRA_DENSITY = {
  standard: '44px',
  compact: '34px',
} as const;

/**
 * Radius scale (added 2026-11-14).
 *
 * <p>Why it exists: before this, the codebase used 13 distinct `border-radius` values —
 * `0 / 1px / 2px / 3px / 4px / 6px / 8px / 9px / 10px / 12px / 50% / 999px / 0 2px 2px 0`.
 * The odd ones (`9px`, `10px`, `12px`) appeared once or twice each: they were not expressing
 * hierarchy, just whatever number was typed that day. A design system that claims a single
 * token source but omits radius can only catch "same layer, different corner" by eye.
 *
 * <p>Six tiers, each with a meaning rather than just a number:
 * none = table cells / flush edges (rounding would show a seam);
 * sm = badges and inline tags; md = controls; lg = cards and panels;
 * pill = segmented controls; circle = icon buttons.
 */
export const INFRA_RADIUS_SCALE = {
  none: '0',
  sm: '2px',
  md: '4px',
  lg: '6px',
  pill: '999px',
  circle: '50%',
} as const;
export type RadiusTokenName = keyof typeof INFRA_RADIUS_SCALE;

/**
 * Shadow scale (added 2026-11-14).
 *
 * <p>Only three tiers on purpose. Coordinate Desk is built on "no borders, no shadows";
 * elevation is reserved for things that genuinely float. More tiers invite using shadow
 * to express hierarchy, which is exactly what this design language avoids.
 * none = default (hairlines and background steps do the layering);
 * overlay = dropdowns, popovers, context menus; drawer = edge-sliding panels.
 */
export const INFRA_SHADOW_SCALE = {
  none: 'none',
  overlay: '0 8px 24px rgba(0, 0, 0, 0.45), inset 0 1px 0 rgba(255, 255, 255, 0.04)',
  drawer: '0 3px 8px rgba(0, 0, 0, 0.15)',
} as const;
export type ShadowTokenName = keyof typeof INFRA_SHADOW_SCALE;

/**
 * 等宽字体（设计文档 §5）：承载所有机器可读字段（实例坐标 / Data ID / Namespace / 连接串），
 * 是开发者识别「可复制技术值」的信号。
 *
 * 取值不是新选的：infrastructure.css:1925 今天写的是 `var(--qh-mono, ui-monospace, monospace)`，
 * 而 `--qh-mono` **从来没有被任何地方定义过**，那一处一直在吃 fallback。这里逐字沿用
 * 那个 fallback，于是补上定义之后计算值一字不变。
 */
export const INFRA_FONT_MONO = '"Cascadia Mono", "JetBrains Mono", Consolas, "SF Mono", Menlo, ui-monospace, monospace';

/**
 * 正文字体族（仪表台设计稿 §2.2）。
 *
 * 不引 webfont：console 产物随 starter jar 分发、部署在内网，
 * 客户端是用户的浏览器——只能靠系统字体 fallback 链，别无选择。
 * 顺序即纪律：Windows 先吃 Segoe UI Variable（Win11 有光学尺寸），
 * macOS 吃 PingFang SC，Linux 吃 Noto Sans SC；中文不会掉进宋体。
 */
export const INFRA_FONT_SANS = '"Segoe UI Variable Text", "Segoe UI", "PingFang SC", "Microsoft YaHei UI", "Noto Sans SC", system-ui, sans-serif';

export interface DesignTokens {
  readonly colors: Record<ThemeMode, ColorPalette>;
  readonly type: Record<TypeTierName, { size: string; weight: string; transform: string | null }>;
  readonly space: readonly string[];
  readonly motion: Record<MotionName, { durationMs: number | null; easing: string; usage: string }>;
  readonly density: Record<'standard' | 'compact', string>;
  readonly radius: Record<RadiusTokenName, string>;
  readonly shadow: Record<ShadowTokenName, string>;
  readonly fontMono: string;
  readonly fontSans: string;
}

export const INFRA_DESIGN_TOKENS: DesignTokens = {
  colors: { light: LIGHT_COLORS, dark: DARK_COLORS },
  type: INFRA_TYPE_SCALE,
  space: INFRA_SPACE_SCALE,
  motion: INFRA_MOTION,
  density: INFRA_DENSITY,
  radius: INFRA_RADIUS_SCALE,
  shadow: INFRA_SHADOW_SCALE,
  fontMono: INFRA_FONT_MONO,
  fontSans: INFRA_FONT_SANS,
};

/**
 * `--qh-*` 兼容别名清单。
 *
 * 24 个语义名 1:1 映射到 `--infra-*`，外加一个 `--qh-mono`（被引用却从未被定义，见上）。
 * 别名的存在是**刻意的**：引用点一处不动，只把「值」的来源换掉——这样 A1 的回归面
 * 限制在令牌声明本身，而不是 2557 行 CSS 里的 200 多个引用点。
 * 这份清单是冻结的：新令牌一律直接用 `--infra-*`，不要再往 `--qh-*` 里加。
 */
export const QH_COMPAT_ALIASES: ReadonlyArray<readonly [string, string]> = [
  ...(Object.keys(LIGHT_COLORS) as ColorTokenName[]).map(
    (name) => [`--qh-${name}`, `--infra-${name}`] as const,
  ),
  ['--qh-mono', '--infra-font-mono'] as const,
];

/**
 * antd ConfigProvider 的 token。
 *
 * ⚠️ 刻意取**亮色**色板的 primary，两个主题同值——这是 A1 之前就存在的现状
 * （ConsoleApp.tsx 无条件写死 `colorPrimary: '#3574f0'`，暗色下 antd 主色是蓝的，
 * 而 `--qh-primary` 是紫的 `#a78bfa`，两者本就不一致）。让 antd 主色随主题切换会
 * 改变暗色下每一个 antd 按钮/链接/标签的颜色 —— 那是**视觉变更**，不属于 A1。
 * 留给后续阶段一行改动：`buildAntdToken(INFRA_DESIGN_TOKENS.colors[mode])`。
 */
export const buildAntdToken = (
  palette: ColorPalette,
  mode: 'light' | 'dark' = 'light',
): { colorPrimary: string; colorBgContainer: string; colorBgElevated: string } => ({
  colorPrimary: palette.primary,
  /* 浮层底色与自研 surface 同源（暗色不再留灰/紫两截）。 */
  colorBgContainer: mode === 'dark' ? '#121a1c' : '#ffffff',
  colorBgElevated: mode === 'dark' ? '#172123' : '#ffffff',
  /* 暗色对比度（WCAG）：坐标台暗面 hairline/占位/语义色逐项过线。 */
  ...(mode === 'dark' ? {
    colorBorder: 'rgba(94, 200, 180, 0.42)',
    colorBorderSecondary: 'rgba(94, 200, 180, 0.26)',
    colorTextPlaceholder: 'rgba(255, 255, 255, 0.45)',
    colorInfo: '#5ec8b4',
    colorError: '#ef6b6e',
  } : {}),
});

export const INFRA_ANTD_TOKEN = buildAntdToken(INFRA_DESIGN_TOKENS.colors.light);
/** 暗色主题的 antd 主色：按 dark 色板下发，antd 与自研 CSS 两体系同源。 */
export const INFRA_ANTD_TOKEN_DARK = buildAntdToken(INFRA_DESIGN_TOKENS.colors.dark, 'dark');

const GENERATED_HEADER = `/* 本文件由 src/design/tokens.ts 生成 —— 请勿手工编辑。
   重新生成：npm run tokens
   一致性由 tests/designTokens.test.ts 机械守卫（手改本文件会让测试变红）。 */`;

const declare = (name: string, value: string): string => `  ${name}: ${value};`;

const colorBlock = (palette: ColorPalette): string[] =>
  (Object.keys(LIGHT_COLORS) as ColorTokenName[]).map((name) =>
    declare(`--infra-${name}`, palette[name]),
  );

/**
 * 生成 src/design/tokens.css 的全文。
 *
 * 参数化（而非直接读模块常量）是为了让「改一处、两处同变」可被机械证明：
 * 测试可以喂一份改过的 tokens 进来，同时观察 CSS 输出与 buildAntdToken 输出一起变。
 */
export const renderDesignTokenCss = (tokens: DesignTokens = INFRA_DESIGN_TOKENS): string => {
  const lines: string[] = [GENERATED_HEADER, '', ':root {', '  /* 色板 · 亮 */'];
  lines.push(...colorBlock(tokens.colors.light));

  lines.push('', '  /* 字阶 4 级（设计文档 §5） */');
  for (const tier of Object.keys(tokens.type) as TypeTierName[]) {
    const spec = tokens.type[tier];
    lines.push(declare(`--infra-font-size-${tier}`, spec.size));
    lines.push(declare(`--infra-font-weight-${tier}`, spec.weight));
    if (spec.transform !== null) {
      lines.push(declare(`--infra-text-transform-${tier}`, spec.transform));
    }
  }

  lines.push('', '  /* 间距 6 档（设计文档 §5） */');
  tokens.space.forEach((value, index) => {
    lines.push(declare(`--infra-space-${index + 1}`, value));
  });

  lines.push('', '  /* 动效（设计文档 §5；highlight 未给时长，刻意不下发） */');
  for (const name of Object.keys(tokens.motion) as MotionName[]) {
    const { durationMs, easing } = tokens.motion[name];
    lines.push(declare(`--infra-ease-${name}`, easing));
    if (durationMs !== null) {
      lines.push(declare(`--infra-duration-${name}`, `${durationMs}ms`));
    }
  }

  lines.push('', '  /* 密度双档（设计文档 §4） */');
  lines.push(declare('--infra-row-height-standard', tokens.density.standard));
  lines.push(declare('--infra-row-height-compact', tokens.density.compact));
  // Radius: six semantic tiers. CSS keeps using these vars; the odd one-off pixel
  // values that used to appear inline are collapsed into one of them.
  lines.push('', '  /* Radius 1/1: none / sm / md / lg / pill / circle */');
  for (const [name, value] of Object.entries(tokens.radius)) {
    lines.push(declare(`--infra-radius-${name}`, value));
  }
  // Shadow: three tiers on purpose (default none, overlay, drawer).
  lines.push('', '  /* Shadow 1/1: none / overlay / drawer (nothing else gets elevation) */');
  for (const [name, value] of Object.entries(tokens.shadow)) {
    lines.push(declare(`--infra-shadow-${name}`, value));
  }

  lines.push('', '  /* 等宽字体：所有机器可读字段（设计文档 §5） */');
  lines.push(declare('--infra-font-mono', tokens.fontMono));
  lines.push('  /* 正文字体族：系统字体 fallback 链（不引 webfont，见 INFRA_FONT_SANS） */');
  lines.push(declare('--infra-font-sans', tokens.fontSans));
  lines.push('}', '');

  lines.push(":root[data-theme='light'] {", '  color-scheme: light;', '}', '');
  lines.push(":root[data-theme='dark'] {", '  /* 色板 · 暗 */');
  lines.push(...colorBlock(tokens.colors.dark));
  lines.push('  /* 原生滚动条/原生控件随主题：antd darkAlgorithm 管不到浏览器原生层 */');
  lines.push('  color-scheme: dark;');
  lines.push('}', '');

  lines.push(
    '/* --qh-* 兼容别名：infrastructure.css 里 200 多个引用点一处不动，只把值的来源换成语义层。',
    '   别名只声明一次——暗色由上面的 :root[data-theme=\'dark\'] 覆盖 --infra-*，',
    '   --qh-* 作为 var() 引用随之解析到暗色值，因此不需要第二份别名块。 */',
    ':root {',
  );
  for (const [alias, target] of QH_COMPAT_ALIASES) {
    lines.push(declare(alias, `var(${target})`));
  }
  lines.push('}', '');

  return lines.join('\n');
};
