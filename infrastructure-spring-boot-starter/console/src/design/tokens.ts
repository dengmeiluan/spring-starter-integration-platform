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
 *     docs/ARCHITECTURE.md §4 §5。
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
  'sidebar-bg': '#fbfcfc',
  'header-bg': '#ffffff',
  'shell-bg': '#f0f2f1',
  'panel-bg': '#ffffff',
  'table-fixed-bg': '#ffffff',
  'border': '#e3e8e7',
  'text': '#0d1517',
  /* 下沉带（sunken）：表头、工具槽、读数带底——比纸面低一档、比底盘亮一档。 */
  'muted-bg': '#f6f8f7',
  /* 行悬停专用实底：半透明 fill 会破坏固定列不透明约束（横向滚动时透出内容），
     所以悬停色必须是实色令牌。 */
  'row-hover-bg': '#f2f6f5',
  /* 斑马底（2026-11-17 扁平语言 v2）：数据行的分隔**不再画线**，改由隔行底色承担。
     引用项目（ticket-monitoring）实测定案：行线归零 + 斑马底，比「每行一条 4% 墨刻度线」
     少一层视觉噪音，且不随列宽变化产生断线。取值只比纸面低 2% 明度——斑马是分组信号，
     不是装饰条；悬停（#f2f6f5）仍比它深一档，两者不会互相吞掉。 */
  'row-stripe-bg': '#fafbfa',
  'warning': '#8a5a00',
  'warning-bg': '#fdf4e3',
  'warning-border': 'rgba(138, 90, 0, 0.28)',
  'nav-text': '#52605f',
  'nav-text-hover': '#0d1517',
  'nav-text-active': '#0b6b5f',
  'text-secondary': '#4d5a5a',
  // 2026-11-14 量化审计修正：原值 #78868a 对白底只有 **3.77:1**，低于 WCAG AA
  // 对小字（<18.66px）要求的 4.5:1。而 text-tertiary 正是读数标签、表头、说明文字
  // 大量使用的色——实测全站 **170 处**文字对比度不达标，绝大多数由它一色造成。
  // 新值 #647274 保留原青灰色相，对比度 5.00:1。层次仍靠与 text-secondary(#4d5a5a, 7.18:1)
  // 的明度差表达，不靠"浅到看不清"。
  'text-tertiary': '#647274',
  'border-secondary': '#cfd8d6',
  'card-bg': '#ffffff',
  'card-bg-hover': '#f4f7f6',
  'bg-container': '#ffffff',
  'fill': 'rgba(13, 21, 23, 0.045)',
  'fill-secondary': 'rgba(13, 21, 23, 0.075)',
  'fill-quaternary': 'rgba(13, 21, 23, 0.025)',
  'bg-code': '#f4f7f6',
  'primary-bg': '#e7f2ee',
  // 语义淡底（2026-11-14 可访问性修正新增）：徽标背景必须**不透明**且与文字对比度
  // ≥4.5:1。antd 用的是「主色 10% 透明」，叠到行底后成浑浊灰，实测只有 2.68:1。
  // 实测本组配对：success 4.90:1 · error 6.15:1。
  'success-bg': '#eef7f2',
  'error-bg': '#fdf0ef',
  'code-type': '#0b6b5f',
  'code-string': '#8a5a00',
  'success': '#177a4b',
  'error': '#a92c22',
  /* 检索命中 <mark> 专用一对（2026-11-19 刀1，对标 ES MarkText「琥珀饱和底+深字」）。
     为什么不用现成的 warning-bg：#fdf4e3 是「警示淡底」语义（banner/告警条大面积铺），
     命中块需要比它更饱和一档才能在整行 warning-bg 柔底（命中行）上仍然跳出来；
     且此前配置抽屉的 mark 吃浏览器 UA 默认黄底黑字、资源中心 mark 是「品牌色+透明底」，
     两处各说各话——本对 token 是两处统一后的唯一取值来源。
     对比度实测：mark-text #0d1517 on mark-bg #f6dfa5 = 14.1:1（wcagContrast 钉住）。 */
  'mark-bg': '#f6dfa5',
  'mark-text': '#0d1517',
  /* 分类色三族（2026-11-19 刀1「克制的多彩」，对标 ES pill 分类五色档裁到三族）。
     分类色承载的是「身份」不是「状态」：产品族/资源类型用它扫一眼分清（同值恒同色），
     与 success/warning/error（状态语义）正交——立法：不超过三族（cyan/violet/purple），
     扁平 v2 克制档；「生产」相关标签不参与分类色（生产红线仍由 warning 琥珀独占）。
     亮色策略与语义淡底一致：不透明淡底 + 深字，实测 cyan 6.16 / violet 6.64 / purple 6.61。 */
  'cyan': '#0f6177',
  'cyan-bg': '#e8f2f6',
  'violet': '#5c3da6',
  'violet-bg': '#eeeaf8',
  'purple': '#8f2d72',
  'purple-bg': '#f8edf4',
  /* 类型色卡四对（2026-11-21 R160 视觉分层，对标 ES 控制台 .mft-type[data-t] 范式）：
     「类型=身份」——string/int/date/bool 这类数据类型小签同类型跨页恒同色，
     映射唯一来源 = src/features/shared/typeTone.ts 纯函数，CSS 单源类 = polish.css
     的 .infra-type-tag[data-tone=...]（neutral 档复用 muted-bg/text-secondary，
     不设 token）。取值纪律：**不新造色相**——四对逐字取自五个现成语义
     （string=code-string 琥珀配 warning-bg 柔底；number/datetime/boolean 逐字
     复用 cyan/violet/purple 三族对），因此对比度与 wcagContrast 已钉的现有对
     同值成立；visualToneA2.test.ts 另钉「与源语义同值」防两处漂移。
     与分类色三族的分工：分类色回答「哪类产品」，类型色回答「哪类值」——
     两者正交，类型色不参与状态语义（生产红线仍由 warning 琥珀独占）。 */
  'type-string': '#8a5a00',
  'type-string-bg': '#fdf4e3',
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
  /* 暗色斑马：比纸面（#121a1c）亮 3%，与悬停（#1c2729）保持一档差。 */
  'row-stripe-bg': '#161f21',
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
  // 深色下的语义淡底用低透明叠加（不透明浅底在深色里会刺眼），文字已提亮保证对比度
  'success-bg': 'rgba(79, 192, 123, 0.14)',
  'error-bg': 'rgba(229, 120, 120, 0.14)',
  'code-type': '#6fd6bf',
  'code-string': '#d9a949',
  'success': '#4fc07b',
  'error': '#ef6b6e',
  /* 暗色命中块：mark 底直接取暗色 warning 主色 #d9a949（亮琥珀实底，与色板同源、
     不引入新色相），上配与浅色同值的深墨字 #0d1517。小面积命中块刻意**不**用
     「低透明叠加」策略（语义淡底那套）——透明底会随下方内容底色漂移，
     mark 是必须可算对比度的实底。WCAG 公式精算：#0d1517 on #d9a949 = 8.55:1
     （终审 R97 勘误：初记 9.0:1 为工具读数误差，远超 4.5:1 下限结论不变）。 */
  'mark-bg': '#d9a949',
  'mark-text': '#0d1517',
  /* 分类色三族暗色：字色提亮、淡底改低透明叠加（与暗色语义淡底同一策略）。
     叠底按 0.14 alpha 合成到纸面 #121a1c 后实测：cyan 6.63 / violet 5.72 / purple 5.53，
     叠到更亮的斑马底 #161f21 仍 ≥5.23——均过 WCAG AA（wcagContrast 钉住）。 */
  'cyan': '#62c3dd',
  'cyan-bg': 'rgba(98, 195, 221, 0.14)',
  'violet': '#a99bef',
  'violet-bg': 'rgba(169, 155, 239, 0.14)',
  'purple': '#dd85c0',
  'purple-bg': 'rgba(221, 133, 192, 0.14)',
  /* 类型色卡四对 · 暗色：与亮色同一策略（字色提亮 + 低透明叠加柔底），
     取值逐字同源于暗色 code-string/warning 与三族对（见亮色块注释）。 */
  'type-string': '#d9a949',
  'type-string-bg': 'rgba(217, 169, 73, 0.12)',
  'type-number': '#62c3dd',
  'type-number-bg': 'rgba(98, 195, 221, 0.14)',
  'type-datetime': '#a99bef',
  'type-datetime-bg': 'rgba(169, 155, 239, 0.14)',
  'type-boolean': '#dd85c0',
  'type-boolean-bg': 'rgba(221, 133, 192, 0.14)',
};

/**
 * 字阶 6 级（**2026-11-14 v3 克制派重制**）。
 *
 * <h3>为什么全线上调</h3>
 * 客户反馈「缺乏质感、不够大气」。实测旧值是 32/24/13.5/13/12/10.5——
 * 问题不在字体本身，在**字与字之间没有差**：正文 13px、次要 12px、字段标签 10.5px，
 * 三级几乎同高，读起来像一张密集报表而不是产品。
 *
 * 三处关键调整：
 * <ul>
 *   <li>**读数 32 → 40px，字重 600 → 300**：数字变大但变细。粗体大数字是仪表盘套路，
 *       300 字重的 40px 数字才有「读数」的冷静感，也是全页唯一允许的「大胆」。
 *       行高显式设为 1，让数字紧凑成块。</li>
 *   <li>**正文 13 → 14px**：这是最直接的质感提升。14px 是当代管理界面的舒适下限，
 *       13px 在高分屏上偏细，长时间读表格会累。</li>
 *   <li>**字段标签 10.5 → 12px**：10.5px 的表头是报表语言。12px 才能读清，
 *       且与正文只差 2px——因为标签靠**字重和颜色**区分，不靠字号压缩。</li>
 * </ul>
 *
 * 消费点一律吃 `var(--infra-font-size-*)`，不再各自硬编码。
 */
export const INFRA_TYPE_SCALE = {
  hero: { size: '40px', weight: '300', transform: null },
  display: { size: '24px', weight: '600', transform: null },
  strong: { size: '15px', weight: '600', transform: null },
  body: { size: '14px', weight: '400', transform: null },
  muted: { size: '13px', weight: '400', transform: null },
  group: { size: '12px', weight: '500', transform: null },
  // tag 档（2026-11-14 v3 新增）：徽标 / 环境标记 / 极小的分类字。
  // 全站原来散落着 9 / 10 / 10.5 / 11 / 11.5 五种取值（共 54 处），
  // 全部归到这 11px 一档——**5 个几乎一样的值不是设计，是没有约定。**
  tag: { size: '11px', weight: '500', transform: null },
} as const;

export type TypeTierName = keyof typeof INFRA_TYPE_SCALE;

/** 间距 6 档（设计文档 §5）：4 / 6 / 8 / 12 / 16 / 24。CSS 里的 magic number 收敛至此。 */
/**
 * 间距尺度（**2026-11-14 v3 补齐大档**）。
 *
 * <h3>为什么加了 32 / 40</h3>
 * 旧档位最大只到 24px，导致「页头 → 读数带 → 工具条 → 表格」四段之间只能贴在一起，
 * 分区全靠 1px 发丝线。**大留白不是多给 padding，是让分组靠距离说话、不靠线。**
 * 32/40 两档专门用于段与段之间，是这一轮「大气」的来源。
 */
export const INFRA_SPACE_SCALE = [
  '4px', '8px', '12px', '16px', '24px', '32px', '40px',
] as const;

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
 * sm = 行内标记（如选中竖条 2px 宽的那类几何件，不是容器）;
 * md = **徽标/小签专用档**（chip / tag / 环境标记 / 状态胶囊以外的小面）;
 * lg = **控件与面板专用档**（按钮、输入、卡片、抽屉）;
 * pill = 状态胶囊（计数徽标、危险提示条）;
 * circle = 图标按钮 / 圆点。
 *
 * <p>**扁平语言 v2（2026-11-17）判据**：同一个视觉族只许一档。徽标族一律 md、
 * 控件与面板一律 lg；出现 `sm` 的地方必须真的是几何件（2px 竖条、1px 分隔标记），
 * 不许拿来当「小一点的圆角」。这条判据由 tests/flatLanguage.test.ts 机械守卫——
 * 审计实测曾有 34 条越档（sm 18 / md 13 / 1px 字面量 2 / 复合 1），
 * 同一族徽标出现 2px / 4px / 6px / 999px 四档圆角。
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
 *
 * <p>**扁平语言 v2（2026-11-17）**：投影**只能**出现在浮层。审计实测我们有 8 处
 * 用 `box-shadow: inset 0 0 0 1px` 冒充描边、2 处用 `inset 0 -1px 0` 冒充行线——
 * 这类「用阴影画边/画线」的写法一律视为违反：边界只能用底色差与留白表达，
 * 小签用柔底（`--qh-*-bg`）而不是空心环。守卫见 tests/flatLanguage.test.ts。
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
/**
 * **antd 组件级令牌（2026-11-14 v3 补齐）**。
 *
 * <h3>为什么必须在这里改，而不是写 CSS 覆盖</h3>
 * 此前 `buildAntdToken` 只下发了 3 个颜色令牌，**完全没有 `components` 段**——
 * 于是按钮、输入框、下拉、表格、标签全部走 antd 默认值：圆角 6px、控件高 32px、
 * 表头无底色、行高由 `size="small"` 决定。用 CSS 去覆盖这些需要打赢「特异性战争」
 * （本仓为此积累了大量 `!important` 和超长选择器），而从令牌层下发是**一处定义、全局生效**。
 *
 * <h3>取值依据</h3>
 * 上一轮把字阶提到正文 14px，控件必须跟着走：32px 高的控件配 14px 文字偏紧，
 * 36px 是当代管理界面的舒适值。圆角统一到 6px（与自研 `--infra-radius-lg` 同值）——
 * **同一个界面里不该有两种圆角**。
 */
const COMPONENT_TOKENS = (radiusLg: number) => ({
  // 控件：按钮/输入/下拉统一 36px 高、6px 圆角
  Button: {
    controlHeight: 36,
    borderRadius: radiusLg,
    fontWeight: 400, // 不用 500——粗按钮是电商语言，不是管理界面
    primaryShadow: 'none', // 按钮投影是廉价感的主要来源
    defaultShadow: 'none',
  },
  Input: { controlHeight: 36, borderRadius: radiusLg },
  Select: { controlHeight: 36, borderRadius: radiusLg },
  // 表格：表头下沉带底色（与读数带同一层），行高 48
  Table: {
    headerBg: 'transparent', // 底色由自研 CSS 的 --qh-muted-bg 控制（主题切换要同源）
    headerSplitColor: 'transparent', // 去掉表头竖分隔线——它让表头看起来像格子
    borderColor: 'transparent',
    rowHoverBg: 'transparent', // hover 底色由 --row-bg 单一来源控制
    headerBorderRadius: radiusLg,
  },
  // 标签：11px 文字配 20px 高，圆角 4（小于控件，因为面积小）
  Tag: { borderRadiusSM: 4, defaultBg: 'transparent' },
  // 抽屉/弹层：与自研 overlay 阴影同源
  Drawer: { paddingLG: 24 },
  Tooltip: { borderRadius: 6 },
  Dropdown: { borderRadiusLG: radiusLg },
});

/** 圆角基准：与自研 `--infra-radius-lg` 同值（6px）。同一个界面里不该有两种圆角。 */
const ANTD_RADIUS_LG = 6;

export const buildAntdToken = (
  palette: ColorPalette,
  mode: 'light' | 'dark' = 'light',
): {
  colorPrimary: string;
  colorBgContainer: string;
  colorBgElevated: string;
  colorSuccess: string;
  colorWarning: string;
  colorError: string;
  colorInfo: string;
  components: ReturnType<typeof COMPONENT_TOKENS>;
} => ({
  colorPrimary: palette.primary,
  /* 浮层底色与自研 surface 同源（暗色不再留灰/紫两截）。 */
  colorBgContainer: mode === 'dark' ? '#121a1c' : '#ffffff',
  colorBgElevated: mode === 'dark' ? '#172123' : '#ffffff',
  // 语义色与自研色板同源：否则 antd 组件（Tag / Alert / Badge）会用默认亮绿亮红，
  // 在一屏墨绿里跳出来，是最刺眼的「不像一个产品」的来源。
  colorSuccess: palette.success,
  colorWarning: palette.warning,
  colorError: palette.error,
  colorInfo: palette.info,
  /* 暗色对比度（WCAG）：坐标台暗面 hairline/占位/语义色逐项过线。 */
  ...(mode === 'dark' ? {
    colorBorder: 'rgba(94, 200, 180, 0.42)',
    colorBorderSecondary: 'rgba(94, 200, 180, 0.26)',
    colorTextPlaceholder: 'rgba(255, 255, 255, 0.45)',
  } : {}),
  // 组件级令牌：控件形态在这里定义，不在 CSS 里打特异性战争
  components: COMPONENT_TOKENS(ANTD_RADIUS_LG),
});

export const INFRA_ANTD_TOKEN = buildAntdToken(INFRA_DESIGN_TOKENS.colors.light);

/**
 * antd `ConfigProvider` 需要 **`token` 与 `components` 平级**。
 *
 * 这里把 `buildAntdToken` 的产物拆成两半供消费点直接透传：
 * ```tsx
 * theme={{ algorithm, token: INFRA_ANTD_TOKEN_TOKEN, components: INFRA_ANTD_COMPONENTS }}
 * ```
 *
 * **不要把两者合并成一个对象塞进 `token`** —— antd 会静默忽略 `components`。
 * 实测：合并后浏览器里控件仍是 32px 高、按钮仍带投影，而构建与测试全绿。
 */
const ANTD_LIGHT = buildAntdToken(INFRA_DESIGN_TOKENS.colors.light);
export const INFRA_ANTD_TOKEN_TOKEN: Record<string, string> = {
  colorPrimary: ANTD_LIGHT.colorPrimary,
  colorBgContainer: ANTD_LIGHT.colorBgContainer,
  colorBgElevated: ANTD_LIGHT.colorBgElevated,
  // ⚠ 语义色必须一并下发（2026-11-14 实测踩到）：
  // 此前只给了 primary/bg 三个，于是 `<Tag>` 的成功态用的是 **antd 默认亮绿
  // rgb(82,196,26)** —— 与本仓墨绿体系（#177a4b）完全不是一个调子，
  // 在一屏墨绿里跳出一块荧光绿，是最刺眼的「不像一个产品」的来源。
  colorSuccess: ANTD_LIGHT.colorSuccess,
  colorWarning: ANTD_LIGHT.colorWarning,
  colorError: ANTD_LIGHT.colorError,
  colorInfo: ANTD_LIGHT.colorInfo,
};
export const INFRA_ANTD_COMPONENTS = ANTD_LIGHT.components;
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
