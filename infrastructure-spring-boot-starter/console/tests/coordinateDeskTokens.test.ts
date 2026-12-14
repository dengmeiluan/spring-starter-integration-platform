import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { resourceLocatorColumnsSource, resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import { INFRA_DESIGN_TOKENS, INFRA_FONT_MONO, INFRA_FONT_SANS } from '../src/design/tokens.ts';

/**
 * 「坐标台」（Coordinate Desk）设计系统的机械守卫（第三轮，取代 instrumentDesignTokens.test.ts）。
 *
 * 二轮（仪表台）钉的是「量级」；这一轮钉的是**结构**：
 * 左轨（spine）承担身份、读数带（readout）承担唯一的大号元素、列表是目录条目。
 * 取值改动本文件 = 改动设计契约，必须同时改设计稿
 * （docs/DESIGN-SYSTEM.md「坐标台」一节）。
 */

const light = INFRA_DESIGN_TOKENS.colors.light;
const dark = INFRA_DESIGN_TOKENS.colors.dark;
const source = (rel: string) => readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n');

test('亮色板 = 精密控制面 v4 取值（冷灰石板三层表面 + 精密钴蓝行动色）', () => {
  assert.equal(light['shell-bg'], '#f8fafc', '底盘 canvas 应为冷灰石板 #f8fafc');
  assert.equal(light['panel-bg'], '#ffffff', '纸面 surface 应为纯白');
  assert.equal(light['card-bg'], '#ffffff', '卡片与纸面同色（层级靠发丝与下沉带）');
  assert.equal(light['muted-bg'], '#f1f5f9', '下沉带 sunken 应为 #f1f5f9');
  assert.equal(light['sidebar-bg'], '#f1f5f9', '左轨使用冷灰导航面 #f1f5f9');
  assert.equal(light['border'], '#e2e8f0', '发丝应为冷灰分隔线 #e2e8f0');
  assert.equal(light['border-secondary'], '#cbd5e1', '次级结构线应为 #cbd5e1');
  assert.equal(light['text'], '#0f172a', 'ink 主文本应为石板黑 #0f172a');
  assert.equal(light['text-secondary'], '#475569', 'ink-2 应为 #475569');
  assert.equal(light['text-tertiary'], '#596779', 'ink-3 应为 #596779（所有登记面 ≥4.5:1）');
  assert.equal(light['primary'], '#1d4ed8', '行动钴蓝应为 #1d4ed8');
  assert.equal(light['primary-bg'], '#eff6ff', '选中软底应为 #eff6ff');
  assert.equal(light['success'], '#0f766e', '成功青绿应为 #0f766e（AA + 色盲可辨）');
  assert.equal(light['error'], '#be185d', '失败深玫红应为 #be185d（AA + 色盲可辨）');
  assert.equal(light['warning'], '#9a4e00', '待处理琥珀应为 #9a4e00');
});

test('暗色板 = OLED 深海石板 + 亮钴蓝', () => {
  assert.equal(dark['shell-bg'], '#0b111c', '暗底盘应为 OLED 深海石板 #0b111c');
  assert.equal(dark['panel-bg'], '#111827', '暗纸面应为 #111827');
  assert.equal(dark['sidebar-bg'], '#0b111c', '暗左轨应为 #0b111c');
  assert.equal(dark['muted-bg'], '#1a2438', '暗下沉带应为 #1a2438');
  assert.equal(dark['border'], '#243049', '暗发丝应为 #243049');
  assert.equal(dark['text'], '#f1f5f9', '暗 ink 应为 #f1f5f9');
  assert.equal(dark['primary'], '#60a5fa', '暗行动钴蓝应为 #60a5fa');
});

test('三层表面必须可分：canvas / surface / sunken 两两不同色（深度不靠投影）', () => {
  for (const [mode, palette] of [['light', light], ['dark', dark]] as const) {
    const canvas = palette['shell-bg'];
    const surface = palette['panel-bg'];
    const sunken = palette['muted-bg'];
    assert.notEqual(canvas, surface, `${mode}: canvas 与 surface 同色——层级消失`);
    assert.notEqual(surface, sunken, `${mode}: surface 与 sunken 同色——读数带/工具槽失去层次`);
    assert.notEqual(canvas, sunken, `${mode}: canvas 与 sunken 同色`);
  }
});

test('量级成立：读数 28px 明显大于标题 18px、正文 14px', () => {
  const scale = INFRA_DESIGN_TOKENS.type;
  const size = (tier: keyof typeof scale) => Number.parseFloat(scale[tier].size);
  assert.equal(scale.hero.size, '28px', '读数带应为 28px');
  assert.equal(scale.display.size, '18px', '页面标题应为 18px');
  assert.equal(scale.body.size, '14px', '正文 14px');
  assert.equal(scale.group.size, '12px', '字段标签 12px');
  assert.equal(scale.tag.size, '11px', '徽标 11px');
  assert.ok(size('hero') >= size('display') * 1.3, '读数与标题的量级差不足 1.3×');
  assert.ok(size('display') >= size('body') * 1.25, '标题与正文的量级差不足 1.25×');
  assert.equal(scale.hero.weight, '600', '读数用 600 字重');
  assert.ok(
    Number(scale.title?.weight ?? scale.display.weight) <= 600,
    '标题字重不得超过 600',
  );
  assert.equal(scale.group.transform, null, '字段标签不得 uppercase（中文全大写无意义）');
});

test('字体族：正文字体链含中文回退、等宽链含 Cascadia/Consolas（不引 webfont）', () => {
  assert.match(INFRA_FONT_SANS, /Segoe UI Variable Text/, 'Windows 首选 Segoe UI Variable 丢失');
  assert.match(INFRA_FONT_SANS, /PingFang SC/, 'macOS 中文回退丢失');
  assert.match(INFRA_FONT_SANS, /Microsoft YaHei UI|Noto Sans SC/, 'Windows/Linux 中文回退丢失');
  assert.match(INFRA_FONT_MONO, /Cascadia Mono/, '等宽首选 Cascadia Mono 丢失');
  assert.match(INFRA_FONT_MONO, /Consolas/, '等宽 Windows 回退丢失');
  assert.doesNotMatch(INFRA_FONT_SANS, /url\(/, '不许引 webfont（内网分发，客户端字体只能靠系统链）');
});

test('坐标台后不再有玻璃渐变、旧紫、旧系统蓝、二轮青墨残留', () => {
  const lightValues = Object.values(light).join(' ');
  const darkValues = Object.values(dark).join(' ');
  assert.doesNotMatch(lightValues, /gradient/i, '亮色仍存在渐变底（玻璃感残留）');
  assert.doesNotMatch(darkValues, /gradient/i, '暗色仍存在渐变底（玻璃感残留）');
  assert.doesNotMatch(lightValues, /#3574f0/i, '旧亮色主蓝 #3574f0 残留');
  assert.doesNotMatch(darkValues, /#a78bfa/i, '旧暗色紫 #a78bfa 残留');
  assert.doesNotMatch(lightValues, /#1a63d8/i, '首轮系统蓝 #1a63d8 残留');
  assert.doesNotMatch(darkValues, /#6da8ff/i, '首轮暗色蓝 #6da8ff 残留');
  assert.doesNotMatch(lightValues, /#0b6b5f/i, '坐标台墨绿 #0b6b5f 残留（v3 已切到行动绿 #0b7a3b）');
});

test('结构契约：左轨 + 读数带 + 统一数据表格三件套必须在（壳层/表格/控制面）', () => {
  const app = source('ConsoleApp.tsx');
  const shell = source('styles/shell.css');
  const polish = source('styles/polish.css');
  const tableCss = source('styles/console-table.css');
  const connectionsCss = source('styles/connections.css');
  assert.match(app, /className=\{`infra-spine\$\{spineCollapsed \? ' is-collapsed' : ''\}`\}/, '左轨未挂载（含折叠态）');
  assert.match(app, /infra-spine-nav/, '左轨导航未挂载');
  assert.doesNotMatch(app, /infra-console-header/, '横向顶栏回潮——左轨是结构决定');
  assert.match(shell, /\.infra-spine \{/, '左轨样式缺失');
  assert.match(shell, /\.infra-spine-item\.active \{[\s\S]{0,160}?var\(--infra-primary-bg\)/, '当前项主色柔底缺失');
  assert.match(polish, /\.infra-readout-band \{/, '读数带容器缺失');
  assert.match(polish, /\.infra-readout-cell \{/, '读数格原语缺失');
  assert.match(polish, /\.infra-readout-value \{[\s\S]{0,200}?--infra-font-size-hero/, '读数未吃 hero 字阶');
  assert.match(polish, /\.infra-readout-band > \.connection-kpi-row/, '读数带与 KPI 行的组合规则缺失');
  assert.match(tableCss, /\.console-table \.ant-table-tbody > tr > td \{[\s\S]{0,200}?box-shadow: none;/, '统一表格单元格不得用阴影画线');
  assert.doesNotMatch(connectionsCss, /tr[^{]*:nth-child\(even\)[^{]*\{[^{]*var\(--qh-row-stripe-bg\)/, '窗口化主表不得接 nth-child 斑马');
  assert.match(tableCss, /\.console-table-row:hover \.connection-quick-actions/, '行动作悬停显现缺失');
  assert.match(polish, /@media \(hover: none\)/, '触屏没有常显兜底');
  assert.match(polish, /@media \(max-width: 760px\) \{[\s\S]{0,240}?\.infra-readout-band \{[\s\S]{0,80}?flex-direction: column/, '窄视口读数带未重排');
});

test('交互质量：左轨焦点环 + 字段结构统一走 ConsoleTable', () => {
  const shell = source('styles/shell.css');
  const page = resourceLocatorImplementationSource() + resourceLocatorColumnsSource();
  assert.match(
    shell,
    /\.infra-spine-item:focus-visible \{[\s\S]{0,80}?outline: 2px solid var\(--infra-primary\)/,
    '左轨导航缺焦点环——键盘用户在轨道里看不到焦点',
  );
  assert.match(page, /tableId="resources\|columns"/, '字段结构应统一由 ConsoleTable 渲染（退役重复结构预览）');
  assert.doesNotMatch(page, /infra-structure-preview-row/, '重复手写结构预览行不得回魂');
});

test('读数带在 1024 不会塌成一列：出处簇可收缩 + ≤1280 改两行制', () => {
  const polish = source('styles/polish.css');
  const connectionsCss = source('styles/connections.css');
  // 读数被压成一列（带高 440px）。它必须可收缩。
  assert.match(
    polish,
    /\.infra-readout-band > \.infra-connection-health-band \{\s*flex: 0 1 auto;/,
    '出处簇不可收缩——1024 会把读数压成竖排',
  );
  assert.match(
    polish,
    /@media \(max-width: 1280px\) \{[\s\S]{0,220}?\.infra-readout-band:has\(\.connection-kpi-row\) \{\s*flex-direction: column;/,
    '≤1280 未改两行制（读数在上、出处在下）',
  );
});

test('窄视口读数栅格：≤480 两列，分界线跟着列数走（390 实测悬空切线）', () => {
  const polish = source('styles/polish.css');
  const connectionsCss = source('styles/connections.css');
  const narrow = polish.slice(polish.indexOf('@media (max-width: 480px)'));
  assert.match(narrow, /repeat\(2, minmax\(0, 1fr\)\)/, '≤480 未降到两列');
  // 两列时 3n 分界线会落在第三格左侧形成一条不属于任何分界的竖线
  assert.match(
    narrow,
    /\.infra-readout-band > \.infra-readout-cell:nth-child\(3n\) \{[\s\S]{0,80}?border-left: 0;/,
    '两列栅格仍留着 3n 竖线——390 会出现悬空切线',
  );
  assert.match(
    narrow,
    /\.infra-readout-band > \.infra-readout-cell:nth-child\(2n\) \{[\s\S]{0,80}?border-left: 1px solid var\(--qh-border\);/,
    '两列栅格缺 2n 竖线',
  );
});

test('接入与规则页窄档：目录行按「身份 / 相关度」两行排，计数带分隔符', () => {
  const tableCss = source('styles/console-table.css');
  const sources = source('styles/sources.css');
  const tableNarrow = tableCss.slice(tableCss.indexOf('@media (max-width: 760px)'));
  const sourcesNarrow = sources.slice(sources.indexOf('@media (max-width: 760px)'));
  assert.match(tableNarrow, /\.ant-table-tbody > tr\.sources-row \{[\s\S]{0,260}?grid-template-areas:[\s\S]{0,80}?'priority ident ident ident'/, '窄档身份未独占首行');
  assert.match(tableNarrow, /'fields fields fields fields'/, '窄档匹配字段未整行');
  assert.match(
    sourcesNarrow,
    /\.sources-row > td:nth-child\(6\)::before \{\s*content: '· '/,
    '窄档两个计数之间没有分隔符——「11 2」会被读成一个数',
  );
});

test('读序：页头排在横幅之前；平台链接的管理动作悬停显现', () => {
  const polish = source('styles/polish.css');
  const connectionsCss = source('styles/connections.css');
  const links = source('styles/platform-links.css');
  // 首屏第一眼必须是「你在看什么」，不是「刚发生了什么」（1024 实测：一片黄色提示条）
  assert.match(
    polish,
    /\.page-panel > \.page-masthead \{\s*order: -1;/,
    '页头未排到横幅之前——首屏第一眼会被提示条占据',
  );
  // 2026-12-08：平台链接升级为全宽横向 ConsoleTable，行内次级复制钮保持悬停显现 + 触屏常显兜底
  assert.match(
    links,
    /\.platform-link-url-copy\s*\{[^}]*opacity:\s*0;/,
    '平台链接次级动作未做悬停显现',
  );
  assert.match(
    links,
    /@media \(hover: none\) \{[\s\S]{0,140}?\.platform-link-url-copy \{ opacity: 1; \}/,
    '触屏没有常显兜底——手机上永远看不到次级复制钮',
  );
});
