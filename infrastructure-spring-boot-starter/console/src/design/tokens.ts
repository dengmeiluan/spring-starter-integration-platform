/**
 * 基础设施控制台设计令牌 —— 唯一来源。
 *
 * <h2>2026-12-07 · 精密控制面 v4（Precision Control Plane）</h2>
 * 彻底告别「微信绿 + 多层补丁（wechat-flat.css / polish.css 叠十层）」的消费级拼装感，
 * 按专业云基础设施控制面（Linear / Vercel / Datadog Operate 模式）重塑全站设计语言：
 * <ul>
 *   <li><b>冷灰石板 + 钴蓝行动色</b>：画布 `#f8fafc`、侧栏 `#f1f5f9`（双层中性面区分导航与内容）、
 *       纯白工作纸面 `#ffffff` + 1px `#e2e8f0` 精密发丝线；主行动色钴蓝 `#1d4ed8`（对白 6.70:1，
 *       对淡蓝底 6.02:1）；暗色为 OLED 深海石板 `#0b111c` / `#111827` + 亮钴蓝 `#60a5fa`。</li>
 *   <li><b>紧凑可控的操作密度</b>：桌面控件统一 `34px`（窄屏触屏档再升 `40px`），
 *       表格标准行 `44px`、紧凑行 `36px`，一屏多露有效信息且零拥挤。</li>
 *   <li><b>排印与数据精度</b>：无衬线系统链路 + JetBrains Mono 等宽；全站数值与时间戳 `tabular-nums`；
 *       标题微负字距，字阶 7 级全部达标 WCAG AA（≥4.5:1）。</li>
 *   <li><b>克制敏捷的动效</b>：交互反馈 `150ms cubic-bezier(0.23, 1, 0.32, 1)`，抽屉 `220ms`，
 *       键盘命令面板零动画直达；全程遵守 `prefers-reduced-motion`。</li>
 * </ul>
 * 取值只喂两个消费方：antd ConfigProvider 与生成的 tokens.css。
 * 改这里之后必须跑 `npm run tokens`。
 */

export type ThemeMode = 'light' | 'dark';

/**
 * 亮色色板（Precision Slate & Cobalt）。键名保持完整语义集，亮暗双套严格同构。
 */
const LIGHT_COLORS = {
  /* 行动钴蓝：#1d4ed8 对白 6.70:1、对 #eff6ff 6.02:1；#2563eb 仅用于品牌图形与图标指示。 */
  'primary': '#1d4ed8',
  'brand': '#2563eb',
  'info': '#1d4ed8',
  'link': '#1d4ed8',
  /* 三层冷灰中性面：侧栏 #f1f5f9 / 壳底 #f8fafc / 内容纸面 #ffffff。 */
  'sidebar-bg': '#f1f5f9',
  'header-bg': '#ffffff',
  'shell-bg': '#f8fafc',
  'panel-bg': '#ffffff',
  'table-fixed-bg': '#ffffff',
  'border': '#e2e8f0',
  /* 控件边界（非文本 AA ≥3:1）：#8896a8 对白 3.04:1，仅用于输入/按钮/选择框等交互控件。 */
  'control-border': '#8896a8',
  'text': '#0f172a',
  /* 下沉带：表头、工具槽、读数底（与壳底 #f8fafc 与纸面 #ffffff 两两可分）。 */
  'muted-bg': '#f1f5f9',
  'row-hover-bg': '#f1f5f9',
  'row-stripe-bg': '#fafcff',
  /* 语义色（全不透明淡底，亮色对比度全部 ≥4.8:1，色盲 ΔE 区分清晰）。 */
  'warning': '#9a4e00',
  'warning-bg': '#fff8eb',
  'warning-border': 'rgba(154, 78, 0, 0.28)',
  'nav-text': '#475569',
  'nav-text-hover': '#0f172a',
  'nav-text-active': '#1d4ed8',
  'text-secondary': '#475569',
  'text-tertiary': '#596779',
  'border-secondary': '#cbd5e1',
  'card-bg': '#ffffff',
  'card-bg-hover': '#f8fafc',
  'bg-container': '#ffffff',
  'fill': 'rgba(15, 23, 42, 0.04)',
  'fill-secondary': 'rgba(15, 23, 42, 0.075)',
  'fill-quaternary': 'rgba(15, 23, 42, 0.024)',
  'bg-code': '#f1f5f9',
  'primary-bg': '#eff6ff',
  'success-bg': '#ecfdf5',
  'error-bg': '#fff1f2',
  'code-type': '#1d4ed8',
  'code-string': '#854d0e',
  'success': '#0f766e',
  'error': '#be185d',
  'mark-bg': '#fde68a',
  'mark-text': '#0f172a',
  /* 分类色三族：产品族/资源类型身份色，与状态语义正交。 */
  'cyan': '#0e647c',
  'cyan-bg': '#ecfeff',
  'violet': '#5b21b6',
  'violet-bg': '#f5f3ff',
  'purple': '#86198f',
  'purple-bg': '#fdf4ff',
  /* 类型色卡：string / number / datetime / boolean。 */
  'type-string': '#854d0e',
  'type-string-bg': '#fff8eb',
  'type-number': '#0e647c',
  'type-number-bg': '#ecfeff',
  'type-datetime': '#5b21b6',
  'type-datetime-bg': '#f5f3ff',
  'type-boolean': '#86198f',
  'type-boolean-bg': '#fdf4ff',
} as const;

export type ColorTokenName = keyof typeof LIGHT_COLORS;
export type ColorPalette = Record<ColorTokenName, string>;

/**
 * 暗色色板（Obsidian Slate & Cobalt）：深海石板分层，零死黑，所有文字/标签 ≥4.5:1。
 */
const DARK_COLORS: ColorPalette = {
  'primary': '#60a5fa',
  'brand': '#3b82f6',
  'info': '#60a5fa',
  'link': '#93c5fd',
  'sidebar-bg': '#0b111c',
  'header-bg': '#111827',
  'shell-bg': '#0b111c',
  'panel-bg': '#111827',
  'table-fixed-bg': '#111827',
  'border': '#243049',
  'control-border': 'rgba(148, 163, 184, 0.45)',
  'text': '#f1f5f9',
  'muted-bg': '#1a2438',
  'row-hover-bg': '#1e2a42',
  'row-stripe-bg': '#161f33',
  'warning': '#fbbf24',
  'warning-bg': 'rgba(251, 191, 36, 0.14)',
  'warning-border': 'rgba(251, 191, 36, 0.45)',
  'nav-text': '#94a3b8',
  'nav-text-hover': '#f1f5f9',
  'nav-text-active': '#60a5fa',
  'text-secondary': '#cbd5e1',
  'text-tertiary': '#94a3b8',
  'border-secondary': '#334155',
  'card-bg': '#111827',
  'card-bg-hover': '#1a2438',
  'bg-container': '#111827',
  'fill': 'rgba(241, 245, 249, 0.05)',
  'fill-secondary': 'rgba(241, 245, 249, 0.09)',
  'fill-quaternary': 'rgba(241, 245, 249, 0.03)',
  'bg-code': '#1a2438',
  'primary-bg': 'rgba(59, 130, 246, 0.16)',
  'success-bg': 'rgba(52, 211, 153, 0.14)',
  'error-bg': 'rgba(251, 113, 133, 0.15)',
  'code-type': '#93c5fd',
  'code-string': '#fbbf24',
  'success': '#34d399',
  'error': '#fb7185',
  'mark-bg': '#f59e0b',
  'mark-text': '#0f172a',
  'cyan': '#67e8f9',
  'cyan-bg': 'rgba(103, 232, 249, 0.14)',
  'violet': '#c4b5fd',
  'violet-bg': 'rgba(196, 181, 253, 0.14)',
  'purple': '#f0abfc',
  'purple-bg': 'rgba(240, 171, 252, 0.14)',
  'type-string': '#fbbf24',
  'type-string-bg': 'rgba(251, 191, 36, 0.14)',
  'type-number': '#67e8f9',
  'type-number-bg': 'rgba(103, 232, 249, 0.14)',
  'type-datetime': '#c4b5fd',
  'type-datetime-bg': 'rgba(196, 181, 253, 0.14)',
  'type-boolean': '#f0abfc',
  'type-boolean-bg': 'rgba(240, 171, 252, 0.14)',
};

/**
 * 字阶 7 级 · 精密控制面 v4（1.125–1.2 紧密比例，桌面高信息密度）。
 */
export const INFRA_TYPE_SCALE = {
  hero: { size: '28px', weight: '600', transform: null },
  display: { size: '18px', weight: '600', transform: null },
  strong: { size: '15px', weight: '600', transform: null },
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
 * 动效 3 种：Emil 强 ease-out（cubic-bezier(0.23, 1, 0.32, 1)），短促跟手、可中断。
 */
export const INFRA_MOTION = {
  feedback: { durationMs: 150, easing: 'cubic-bezier(0.23, 1, 0.32, 1)', usage: 'hover/focus/press 反馈' },
  panel: { durationMs: 220, easing: 'cubic-bezier(0.23, 1, 0.32, 1)', usage: '抽屉与弹层进出' },
  highlight: { durationMs: null, easing: 'cubic-bezier(0.23, 1, 0.32, 1)', usage: '异常/命中一次性高亮' },
} as const;

export type MotionName = keyof typeof INFRA_MOTION;

/** 密度双档：标准 44px（桌面一屏更多有效行）/ 紧凑 36px（抽屉子表与密集审计）。 */
export const INFRA_DENSITY = {
  standard: '44px',
  compact: '36px',
} as const;

/** 圆角 6 档：克制的工程几何圆角。 */
export const INFRA_RADIUS_SCALE = {
  none: '0',
  sm: '2px',
  md: '4px',
  lg: '8px',
  pill: '999px',
  circle: '50%',
} as const;
export type RadiusTokenName = keyof typeof INFRA_RADIUS_SCALE;

/** 投影只归浮层（带清晰偏移与柔和扩散，杜绝零偏移光晕）。 */
export const INFRA_SHADOW_SCALE = {
  none: 'none',
  overlay: '0 10px 28px -4px rgba(15, 23, 42, 0.14), 0 2px 6px -1px rgba(15, 23, 42, 0.06)',
  drawer: '-8px 0 28px -4px rgba(15, 23, 42, 0.12), -1px 0 4px rgba(15, 23, 42, 0.05)',
} as const;
export type ShadowTokenName = keyof typeof INFRA_SHADOW_SCALE;

export const INFRA_FONT_MONO = '"JetBrains Mono", "Cascadia Mono", Consolas, "SF Mono", Menlo, ui-monospace, monospace';

/** 字体链：Inter 优先，无缝衔接中文系统高分字体。 */
export const INFRA_FONT_SANS = '"Inter", -apple-system, BlinkMacSystemFont, "Segoe UI Variable Text", "Segoe UI", "PingFang SC", "Microsoft YaHei UI", "Noto Sans SC", system-ui, sans-serif';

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

export const QH_COMPAT_ALIASES: ReadonlyArray<readonly [string, string]> = [
  ...(Object.keys(LIGHT_COLORS) as ColorTokenName[]).map(
    (name) => [`--qh-${name}`, `--infra-${name}`] as const,
  ),
  ['--qh-mono', '--infra-font-mono'] as const,
];

/**
 * antd 组件级令牌：桌面统一 34px 精密控件高、6–8px 圆角、零多余投影。
 */
const COMPONENT_TOKENS = (radiusLg: number) => ({
  Button: {
    controlHeight: 34,
    controlHeightSM: 26,
    borderRadius: radiusLg,
    borderRadiusSM: 6,
    fontWeight: 500,
    primaryShadow: 'none',
    defaultShadow: 'none',
    dangerShadow: 'none',
  },
  Input: { controlHeight: 34, controlHeightSM: 26, borderRadius: radiusLg, borderRadiusSM: 6 },
  Select: { controlHeight: 34, controlHeightSM: 26, borderRadius: radiusLg, borderRadiusSM: 6 },
  Table: {
    headerBg: 'transparent',
    headerSplitColor: 'transparent',
    borderColor: 'transparent',
    rowHoverBg: 'transparent',
    headerBorderRadius: 0,
  },
  Tag: { borderRadiusSM: 4, defaultBg: 'transparent' },
  Drawer: { paddingLG: 20 },
  Tooltip: { borderRadius: 6 },
  Dropdown: { borderRadiusLG: radiusLg },
  Segmented: { borderRadius: radiusLg, itemSelectedBg: '#ffffff' },
  Modal: { borderRadiusLG: 10 },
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
  colorBorder: palette['control-border'],
  colorBorderSecondary: mode === 'dark' ? '#334155' : '#cbd5e1',
  colorTextPlaceholder: mode === 'dark' ? 'rgba(203, 213, 225, 0.58)' : '#64748b',
  colorTextDisabled: mode === 'dark' ? 'rgba(203, 213, 225, 0.45)' : '#64748b',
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
  controlHeight: 34,
};
export const INFRA_ANTD_COMPONENTS = ANTD_LIGHT.components;
const ANTD_DARK = buildAntdToken(INFRA_DESIGN_TOKENS.colors.dark, 'dark');
export const INFRA_ANTD_TOKEN_DARK: Record<string, string | number> = {
  colorPrimary: ANTD_DARK.colorPrimary,
  colorLink: ANTD_DARK.colorLink,
  colorBgContainer: ANTD_DARK.colorBgContainer,
  colorBgElevated: ANTD_DARK.colorBgElevated,
  colorSuccess: ANTD_DARK.colorSuccess,
  colorWarning: ANTD_DARK.colorWarning,
  colorError: ANTD_DARK.colorError,
  colorInfo: ANTD_DARK.colorInfo,
  colorBorder: ANTD_DARK.colorBorder,
  colorBorderSecondary: ANTD_DARK.colorBorderSecondary,
  colorTextPlaceholder: ANTD_DARK.colorTextPlaceholder,
  colorTextDisabled: ANTD_DARK.colorTextDisabled,
  fontFamily: INFRA_FONT_SANS,
  fontSize: 14,
  borderRadius: 8,
  controlHeight: 34,
};
export const INFRA_ANTD_COMPONENTS_DARK = {
  ...ANTD_DARK.components,
  Segmented: { ...ANTD_DARK.components.Segmented, itemSelectedBg: '#1f2937' },
};

const GENERATED_HEADER = `/* 本文件由 src/design/tokens.ts 生成 —— 请勿手工编辑。
   重新生成：npm run tokens
   一致性由 tests/designTokens.test.ts 机械守卫（手改本文件会让测试变红）。 */`;

const declare = (name: string, value: string): string => `  ${name}: ${value};`;

const colorBlock = (palette: ColorPalette): string[] =>
  (Object.keys(LIGHT_COLORS) as ColorTokenName[]).map((name) =>
    declare(`--infra-${name}`, palette[name]),
  );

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
