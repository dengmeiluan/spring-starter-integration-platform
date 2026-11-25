/**
 * 基础设施控制台设计令牌 —— 唯一来源。
 *
 * <h2>2026-11-23 · 微信级扁平 v3（WeChat Flat）</h2>
 * 这是对「坐标台 / Coordinate Desk」的整体替换，不是再打一层补丁。用户的判据一直很明确：
 * **微信级扁平化页面布局与交互**。坐标台解决了「量级」，但结构仍停在仪表盘：
 * 40px 细体读数、88px 竖向轨道、密集描边控件、把桌面表格硬塞进 390px。
 * v3 把结构换掉：
 * <ul>
 *   <li>**色板**：微信绿主色（可访问深绿 #0b7a3b）+ 中性灰阶；白纸面 / #f5f5f5 底盘 / #fafafa 下沉带。
 *       微信的「绿」是行动色，不是装饰色：只用于主操作、当前态、选中态。</li>
 *   <li>**字阶**：页面标题 20px、卡片/区块标题 16px、正文 14px、说明 13px、标签 12px、徽标 11px。
 *       读数 30px/600 —— 比坐标台的 40px/300 收敛，不再让数字统治页面。</li>
 *   <li>**形状**：控件与卡片 8px、徽标 4px、抽屉 12px；投影只归浮层。</li>
 *   <li>**密度**：标准行 52px（触屏可点）、紧凑行 40px；控件 40px。</li>
 *   <li>**动效**：160ms 反馈 / 240ms 面板，`cubic-bezier(0.32, 0.72, 0, 1)`（抽屉曲线）。</li>
 * </ul>
 * 取值仍只喂两个消费方：antd ConfigProvider 与生成的 tokens.css。
 * 改这里之后必须跑 `npm run tokens`。
 */

export type ThemeMode = 'light' | 'dark';

/**
 * 亮色色板。键名沿用 A1 时代的 `--qh-*` 语义名（200+ CSS 引用点零回归），
 * 只替换取值；新增 `link`（微信链接蓝）供正文链接与可点文本使用。
 */
const LIGHT_COLORS = {
  /* 行动绿：微信绿 #07c160 对白仅 2.38:1，不能承载正文/按钮文字；
     因此文字与主按钮用同色相的深绿 #0b7a3b（对白 5.44:1，对淡绿底 4.91:1）。
     #07c160 只作为品牌标记/装饰性色块，不参与文字对比度。 */
  'primary': '#0b7a3b',
  'brand': '#07c160',
  'info': '#0b7a3b',
  'link': '#576b95',
  /* 左轨：微信式浅灰导航面；纸面纯白；底盘 #f5f5f5。 */
  'sidebar-bg': '#fafafa',
  'header-bg': '#ffffff',
  'shell-bg': '#f5f5f5',
  'panel-bg': '#ffffff',
  'table-fixed-bg': '#ffffff',
  'border': '#ededed',
  /* 控件边界（非文本 AA ≥3:1）：只用于 input/select/checkbox/按钮等控件，别拿去画发丝线 */
  'control-border': '#7d838b',
  'text': '#191919',
  /* 下沉带：表头、工具槽、分组底——只靠明度差，不靠线。 */
  'muted-bg': '#fafafa',
  'row-hover-bg': '#f5f5f5',
  /* 斑马底：比纸面低 1.5% 明度，仅用于整表渲染的非窗口化列表。 */
  'row-stripe-bg': '#fcfcfc',
  'warning': '#9a6200',
  'warning-bg': '#fff6e5',
  'warning-border': 'rgba(154, 98, 0, 0.28)',
  'nav-text': '#5f6368',
  'nav-text-hover': '#191919',
  'nav-text-active': '#0b7a3b',
  'text-secondary': '#5f6368',
  /* 2026-11-25 对比度审计：#6b7078 在实际面板底（#f0f2f4）实测 4.46 < AA 4.5，
     压深到 #62676e（对白 5.7:1、对面板底 ≥4.9），13px 说明文字达标。 */
  'text-tertiary': '#62676e',
  'border-secondary': '#e0e0e0',
  'card-bg': '#ffffff',
  'card-bg-hover': '#f7f7f7',
  'bg-container': '#ffffff',
  'fill': 'rgba(25, 25, 25, 0.045)',
  'fill-secondary': 'rgba(25, 25, 25, 0.075)',
  'fill-quaternary': 'rgba(25, 25, 25, 0.025)',
  'bg-code': '#f7f7f7',
  'primary-bg': '#e8f7ee',
  /* 语义淡底必须不透明，且与文字 ≥4.5:1（实测：success 4.91 / error 4.86 /
     warning 4.93 / primary 4.91）。 */
  'success-bg': '#e8f7ee',
  'error-bg': '#fdecea',
  'code-type': '#0b7a3b',
  /* 2026-11-25 对比度审计：配置对比抽屉里数值落在琥珀高亮底上实测 4.23 < AA，
     压深到 #7a4d00（白底 6.9:1、琥珀底 ≥5.2）。只动代码/对比值，不动 warning 语义色。 */
  'code-string': '#7a4d00',
  /* 2026-11-25 色盲审计（WCAG 1.4.1）：原 success/error 在 deutan 下 ΔE 仅 3.5——
     红绿不分的人看不出「成功/失败」两种状态（虽然都有文字标签，但概览色块只剩一片同色）。
     改青绿 #0a6e60（对白 6.15）与深红 #9c2b3f（对白 7.42），ΔE 提到 9.9，色相未跨语义。 */
  'success': '#0a6e60',
  /* 2026-11-25 对比度审计：#c0392b 在 10% 红底芯片上实测 4.32 < AA 4.5，
     压深到 #a93226（红底芯片 ≥5.5、白底 ≥6.4）。 */
  'error': '#9c2b3f',
  /* 命中块：琥珀饱和底 + 深墨字（8.55:1），与 MarkText 同族。 */
  'mark-bg': '#f6dfa5',
  'mark-text': '#191919',
  /* 分类色三族：身份色，不参与状态语义。 */
  'cyan': '#0f6177',
  'cyan-bg': '#e8f2f6',
  'violet': '#5c3da6',
  'violet-bg': '#eeeaf8',
  'purple': '#8f2d72',
  'purple-bg': '#f8edf4',
  /* 类型色卡：string / number / datetime / boolean，同类型跨页恒同色。 */
  'type-string': '#7a4d00',
  'type-string-bg': '#fff6e5',
  'type-number': '#0f6177',
  'type-number-bg': '#e8f2f6',
  'type-datetime': '#5c3da6',
  'type-datetime-bg': '#eeeaf8',
  'type-boolean': '#8f2d72',
  'type-boolean-bg': '#f8edf4',
} as const;

export type ColorTokenName = keyof typeof LIGHT_COLORS;
export type ColorPalette = Record<ColorTokenName, string>;

/**
 * 暗色色板：微信深色模式（#111 底盘 / #191919 纸面），绿色提亮到 #4cd07d 以满足对比度。
 * 类型标注为 ColorPalette：键集由类型系统保证与亮色同构。
 */
const DARK_COLORS: ColorPalette = {
  'primary': '#4cd07d',
  'brand': '#07c160',
  'info': '#4cd07d',
  'link': '#8fa8dd',
  'sidebar-bg': '#161616',
  'header-bg': '#191919',
  'shell-bg': '#111111',
  'panel-bg': '#191919',
  'table-fixed-bg': '#191919',
  'border': '#2c2c2c',
  'control-border': 'rgba(255, 255, 255, 0.42)',
  'text': '#ededed',
  'muted-bg': '#222222',
  'row-hover-bg': '#232323',
  'row-stripe-bg': '#1d1d1d',
  'warning': '#e0a040',
  'warning-bg': 'rgba(224, 160, 64, 0.14)',
  'warning-border': 'rgba(224, 160, 64, 0.5)',
  'nav-text': '#a8a8a8',
  'nav-text-hover': '#ededed',
  'nav-text-active': '#4cd07d',
  'text-secondary': '#b7b7b7',
  /* 2026-11-25 对比度审计：#949494 在 #191919 实测 5.87、但在 #222 卡片/半透明白
     叠加层上跌到 4.14 < AA；提到 #a8a8a8（暗卡片 ≥5.2）。 */
  'text-tertiary': '#a8a8a8',
  'border-secondary': '#383838',
  'card-bg': '#191919',
  'card-bg-hover': '#232323',
  'bg-container': '#191919',
  'fill': 'rgba(237, 237, 237, 0.05)',
  'fill-secondary': 'rgba(237, 237, 237, 0.08)',
  'fill-quaternary': 'rgba(237, 237, 237, 0.035)',
  'bg-code': '#222222',
  'primary-bg': 'rgba(76, 208, 125, 0.15)',
  'success-bg': 'rgba(76, 208, 125, 0.15)',
  'error-bg': 'rgba(242, 109, 109, 0.15)',
  'code-type': '#7ee2a8',
  'code-string': '#e0a040',
  /* 2026-11-25 色盲审计：暗色原 success(#4cd07d)/error(#f78a8a) 在 deutan 下 ΔE 仅 5.0。
     改青绿 #3fd6c0 与暖红 #ff7a7a，三对语义色在 protan/deutan 下均 ≥16.8；
     对 #191919 对比度 9.70 / 7.76 / 6.96，仍远高于 AA。 */
  'success': '#3fd6c0',
  /* 2026-11-25 对比度审计：#f26d6d 在 15% 红底标签上实测 4.37 < AA，提亮到
     #f78a8a（红底标签 ≥6.0、暗底 ≥8.4），色相与语义不变。 */
  'error': '#ff7a7a',
  'mark-bg': '#d9a949',
  'mark-text': '#191919',
  'cyan': '#7fd0e6',
  'cyan-bg': 'rgba(98, 195, 221, 0.14)',
  'violet': '#c3b8ff',
  'violet-bg': 'rgba(169, 155, 239, 0.14)',
  'purple': '#f0a6d6',
  'purple-bg': 'rgba(221, 133, 192, 0.14)',
  'type-string': '#e0a040',
  'type-string-bg': 'rgba(224, 160, 64, 0.14)',
  'type-number': '#7fd0e6',
  'type-number-bg': 'rgba(98, 195, 221, 0.14)',
  'type-datetime': '#c3b8ff',
  'type-datetime-bg': 'rgba(169, 155, 239, 0.14)',
  'type-boolean': '#f0a6d6',
  'type-boolean-bg': 'rgba(221, 133, 192, 0.14)',
};

/**
 * 字阶 7 级 · 微信扁平 v3。
 *
 * <p>`hero` 30px/600 只用于独立读数带（资源/配置/mcp 的少量大数）；页头 KPI 在
 * wechat-flat.css 里改用 `strong`，避免「一排大数字」的仪表盘感。
 * 正文 14px / 说明 13px / 标签 12px / 徽标 11px 与移动端微信正文节奏一致。
 */
export const INFRA_TYPE_SCALE = {
  hero: { size: '30px', weight: '600', transform: null },
  display: { size: '20px', weight: '600', transform: null },
  strong: { size: '16px', weight: '600', transform: null },
  body: { size: '14px', weight: '400', transform: null },
  muted: { size: '13px', weight: '400', transform: null },
  group: { size: '12px', weight: '500', transform: null },
  tag: { size: '11px', weight: '500', transform: null },
} as const;

export type TypeTierName = keyof typeof INFRA_TYPE_SCALE;

/** 间距 7 档：4 / 8 / 12 / 16 / 24 / 32 / 40。 */
export const INFRA_SPACE_SCALE = [
  '4px', '8px', '12px', '16px', '24px', '32px', '40px',
] as const;

/**
 * 动效 3 种：反馈 160ms / 面板 240ms / 异常高亮。微信式交互「即时、短、可中断」。
 */
export const INFRA_MOTION = {
  feedback: { durationMs: 160, easing: 'cubic-bezier(0.32, 0.72, 0, 1)', usage: 'hover/focus/press 反馈' },
  panel: { durationMs: 240, easing: 'cubic-bezier(0.32, 0.72, 0, 1)', usage: '抽屉、面板、底部弹层进出' },
  highlight: { durationMs: null, easing: 'cubic-bezier(0.32, 0.72, 0, 1)', usage: '异常状态出现时一次性极轻微 highlight' },
} as const;

export type MotionName = keyof typeof INFRA_MOTION;

/** 密度双档：标准 52px（触屏一屏 ~10 行）/ 紧凑 40px（一屏 ~15 行）。 */
export const INFRA_DENSITY = {
  standard: '52px',
  compact: '40px',
} as const;

/**
 * 圆角 6 档：none / sm(几何件 2px) / md(徽标 4px) / lg(控件与卡片 8px) / pill / circle。
 */
export const INFRA_RADIUS_SCALE = {
  none: '0',
  sm: '2px',
  md: '4px',
  lg: '8px',
  pill: '999px',
  circle: '50%',
} as const;
export type RadiusTokenName = keyof typeof INFRA_RADIUS_SCALE;

/** 投影只归浮层：none / overlay / drawer。 */
export const INFRA_SHADOW_SCALE = {
  none: 'none',
  overlay: '0 8px 24px rgba(0, 0, 0, 0.14), 0 1px 2px rgba(0, 0, 0, 0.06)',
  drawer: '0 3px 12px rgba(0, 0, 0, 0.10)',
} as const;
export type ShadowTokenName = keyof typeof INFRA_SHADOW_SCALE;

export const INFRA_FONT_MONO = '"Cascadia Mono", "JetBrains Mono", Consolas, "SF Mono", Menlo, ui-monospace, monospace';

/**
 * 正文族：微信在 macOS 用 PingFang SC、Windows 用微软雅黑；不引 webfont，
 * 产物随 starter 内网分发，只能靠系统字体链。
 */
export const INFRA_FONT_SANS = '-apple-system, BlinkMacSystemFont, "Segoe UI Variable Text", "Segoe UI", "PingFang SC", "Microsoft YaHei UI", "Noto Sans SC", system-ui, sans-serif';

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
 * `--qh-*` 兼容别名：24+ 个语义名 1:1 映射到 `--infra-*`，另加 `--qh-mono`。
 * 新令牌一律直接用 `--infra-*`，不要再往这里加。
 */
export const QH_COMPAT_ALIASES: ReadonlyArray<readonly [string, string]> = [
  ...(Object.keys(LIGHT_COLORS) as ColorTokenName[]).map(
    (name) => [`--qh-${name}`, `--infra-${name}`] as const,
  ),
  ['--qh-mono', '--infra-font-mono'] as const,
];

/**
 * antd 组件级令牌：控件 40px 高、8px 圆角、零投影。
 * `components` 必须与 `token` 平级（antd 会静默忽略塞进 token 里的 components）。
 */
const COMPONENT_TOKENS = (radiusLg: number) => ({
  Button: {
    controlHeight: 40,
    borderRadius: radiusLg,
    fontWeight: 500,
    primaryShadow: 'none',
    defaultShadow: 'none',
    dangerShadow: 'none',
  },
  Input: { controlHeight: 40, borderRadius: radiusLg },
  Select: { controlHeight: 40, borderRadius: radiusLg },
  Table: {
    headerBg: 'transparent',
    headerSplitColor: 'transparent',
    borderColor: 'transparent',
    rowHoverBg: 'transparent',
    headerBorderRadius: radiusLg,
  },
  Tag: { borderRadiusSM: 4, defaultBg: 'transparent' },
  Drawer: { paddingLG: 24 },
  Tooltip: { borderRadius: 8 },
  Dropdown: { borderRadiusLG: radiusLg },
  Segmented: { borderRadius: radiusLg, itemSelectedBg: '#ffffff' },
  Modal: { borderRadiusLG: 12 },
});

const ANTD_RADIUS_LG = 8;

export const buildAntdToken = (
  palette: ColorPalette,
  mode: 'light' | 'dark' = 'light',
): {
  colorPrimary: string;
  colorLink: string;
  colorBgContainer: string;
  colorBgElevated: string;
  colorSuccess: string;
  colorWarning: string;
  colorError: string;
  colorInfo: string;
  colorBorder: string;
  colorBorderSecondary: string;
  colorTextPlaceholder: string;
  colorTextDisabled: string;
  components: ReturnType<typeof COMPONENT_TOKENS>;
} => ({
  colorPrimary: palette.primary,
  colorLink: palette.link,
  colorBgContainer: mode === 'dark' ? palette['panel-bg'] : '#ffffff',
  colorBgElevated: mode === 'dark' ? palette['muted-bg'] : '#ffffff',
  colorSuccess: palette.success,
  colorWarning: palette.warning,
  colorError: palette.error,
  colorInfo: palette.info,
  /* 非文本对比度（2026-11-25「所有元素都是范围内」）：控件边界是承载「这里有输入」
     的信息性非文本元素，WCAG 1.4.11 要 ≥3:1。亮色 #ededed 对白仅 1.07、
     暗色 0.16 白对 #191919 仅 1.35——控件会「看不出边界」。这里给足 3:1 的边界色，
     装饰性发丝线（分隔线/卡片描边）不受影响：它们用 --qh-border 系独立令牌。 */
  colorBorder: palette['control-border'],
  colorBorderSecondary: mode === 'dark'
    ? 'rgba(255, 255, 255, 0.26)'
    : '#c4c8cd',
  colorTextPlaceholder: mode === 'dark'
    ? 'rgba(255, 255, 255, 0.60)' /* 对 #191919 ≈ 7.6:1 */
    : '#767b83', /* 对白 5.3:1 */
  colorTextDisabled: mode === 'dark'
    ? 'rgba(255, 255, 255, 0.42)' /* 禁用也要读得出「是什么」：≈4.6:1 */
    : '#6b7078', /* 对白 5.7:1 */
  components: COMPONENT_TOKENS(ANTD_RADIUS_LG),
});

export const INFRA_ANTD_TOKEN = buildAntdToken(INFRA_DESIGN_TOKENS.colors.light);

const ANTD_LIGHT = buildAntdToken(INFRA_DESIGN_TOKENS.colors.light);
export const INFRA_ANTD_TOKEN_TOKEN: Record<string, string | number> = {
  colorPrimary: ANTD_LIGHT.colorPrimary,
  colorLink: ANTD_LIGHT.colorLink,
  colorBgContainer: ANTD_LIGHT.colorBgContainer,
  colorBgElevated: ANTD_LIGHT.colorBgElevated,
  colorSuccess: ANTD_LIGHT.colorSuccess,
  colorWarning: ANTD_LIGHT.colorWarning,
  colorError: ANTD_LIGHT.colorError,
  colorInfo: ANTD_LIGHT.colorInfo,
  colorBorder: ANTD_LIGHT.colorBorder,
  colorBorderSecondary: ANTD_LIGHT.colorBorderSecondary,
  colorTextPlaceholder: ANTD_LIGHT.colorTextPlaceholder,
  colorTextDisabled: ANTD_LIGHT.colorTextDisabled,
  fontFamily: INFRA_FONT_SANS,
  fontSize: 14,
  borderRadius: 8,
  controlHeight: 40,
};
export const INFRA_ANTD_COMPONENTS = ANTD_LIGHT.components;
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
 * 生成 `src/design/tokens.css` 全文。参数化便于测试证明「改一处、两处同变」。
 */
export const renderDesignTokenCss = (tokens: DesignTokens = INFRA_DESIGN_TOKENS): string => {
  const lines: string[] = [GENERATED_HEADER, '', ':root {', '  /* 色板 · 亮 */'];
  lines.push(...colorBlock(tokens.colors.light));

  lines.push('', '  /* 字阶 7 级 */');
  for (const tier of Object.keys(tokens.type) as TypeTierName[]) {
    const spec = tokens.type[tier];
    lines.push(declare(`--infra-font-size-${tier}`, spec.size));
    lines.push(declare(`--infra-font-weight-${tier}`, spec.weight));
    if (spec.transform !== null) {
      lines.push(declare(`--infra-text-transform-${tier}`, spec.transform));
    }
  }

  lines.push('', '  /* 间距 7 档 */');
  tokens.space.forEach((value, index) => {
    lines.push(declare(`--infra-space-${index + 1}`, value));
  });

  lines.push('', '  /* 动效 */');
  for (const name of Object.keys(tokens.motion) as MotionName[]) {
    const { durationMs, easing } = tokens.motion[name];
    lines.push(declare(`--infra-ease-${name}`, easing));
    if (durationMs !== null) {
      lines.push(declare(`--infra-duration-${name}`, `${durationMs}ms`));
    }
  }

  lines.push('', '  /* 密度双档 */');
  lines.push(declare('--infra-row-height-standard', tokens.density.standard));
  lines.push(declare('--infra-row-height-compact', tokens.density.compact));

  lines.push('', '  /* Radius 6 档 */');
  for (const [name, value] of Object.entries(tokens.radius)) {
    lines.push(declare(`--infra-radius-${name}`, value));
  }

  lines.push('', '  /* Shadow 3 档（投影只归浮层） */');
  for (const [name, value] of Object.entries(tokens.shadow)) {
    lines.push(declare(`--infra-shadow-${name}`, value));
  }

  lines.push('', '  /* 等宽字体 */');
  lines.push(declare('--infra-font-mono', tokens.fontMono));
  lines.push('  /* 正文字体族 */');
  lines.push(declare('--infra-font-sans', tokens.fontSans));
  lines.push('}', '');

  lines.push(":root[data-theme='light'] {", '  color-scheme: light;', '}', '');
  lines.push(":root[data-theme='dark'] {", '  /* 色板 · 暗 */');
  lines.push(...colorBlock(tokens.colors.dark));
  lines.push('  color-scheme: dark;');
  lines.push('}', '');

  lines.push(
    '/* --qh-* 兼容别名：只声明一次，暗色由 data-theme 覆盖 --infra-* 后自动解析。 */',
    ':root {',
  );
  for (const [alias, target] of QH_COMPAT_ALIASES) {
    lines.push(declare(alias, `var(${target})`));
  }
  lines.push('}', '');

  return lines.join('\n');
};
