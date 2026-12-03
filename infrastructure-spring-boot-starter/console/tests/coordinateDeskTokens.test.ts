import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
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

test('亮色板 = 坐标台 v3 取值（中性底盘 / 纸面 / 下沉带 / 左轨 / 墨绿松石）', () => {
  // 2026-11-14 v3：三层表面的取值中性化。旧值带明显绿味（#e9edeb / #f4f7f6 / #f7f9f8），
  // 大面积铺开时整页「发脏」——客户反馈「缺乏质感」。改法是**去掉绿味、只保留明度差**：
  // 层级由明度差表达（#f0f2f1 → #ffffff → #f6f8f7），不再由色相暗示。
  assert.equal(light['shell-bg'], '#f5f5f5', '底盘 canvas 应为微信浅灰 #f5f5f5');
  assert.equal(light['panel-bg'], '#ffffff', '纸面 surface 应为纯白');
  assert.equal(light['card-bg'], '#ffffff', '卡片与纸面同色（层级靠发丝与下沉带）');
  assert.equal(light['muted-bg'], '#fafafa', '下沉带 sunken 应为 #fafafa');
  assert.equal(light['sidebar-bg'], '#fafafa', '左轨使用微信浅灰导航面 #fafafa');
  assert.equal(light['border'], '#ededed', '发丝应为微信分隔线 #ededed');
  assert.equal(light['border-secondary'], '#e0e0e0', '次级结构线应为 #e0e0e0');
  assert.equal(light['text'], '#191919', 'ink 主文本应为 #191919');
  assert.equal(light['text-secondary'], '#5f6368', 'ink-2 应为 #5f6368');
  // 2026-11-14 可访问性修正：#78868a 对白底仅 3.77:1，低于 WCAG AA 小字要求的 4.5:1。
  // text-tertiary 是读数标签/表头/说明文字的主力色，实测全站 170 处文字不达标多由此色造成。
  // 2026-11-25 对比度审计：#6b7078 在真实面板底（#f0f2f4）实测 4.46，压深到 #62676e
  // （白底 5.7:1、面板底 ≥4.9）；仍是同一青灰色相，与 text-secondary 的层次不变。
  assert.equal(light['text-tertiary'], '#62676e', 'ink-3 应为 #62676e（所有登记面 ≥4.5:1）');
  assert.equal(light['primary'], '#0b7a3b', '行动绿应为 #0b7a3b（微信绿的可访问文字档）');
  assert.equal(light['primary-bg'], '#e8f7ee', '选中软底应为 #e8f7ee');
  // 2026-11-25 色盲审计：success 改青绿 #0a6e60——原 #0b7a3b 与 error 在 deutan 下 ΔE 仅 3.5。
  assert.equal(light['success'], '#0a6e60', '成功青绿应为 #0a6e60（与 error 色盲可辨）');
  // 2026-11-25：10% 红底芯片上 #c0392b 实测 4.32 → 压深；同日色盲审计再把色相拉到
  // 深红 #9c2b3f（白底 7.42，与青绿 success 的 deutan ΔE 9.9）。
  assert.equal(light['error'], '#9c2b3f', '失败红应为 #9c2b3f（AA + 色盲可辨）');
  assert.equal(light['warning'], '#9a6200', '待处理琥珀应为 #9a6200');
});

test('暗色板 = 坐标台取值（近黑底盘 / 更暗左轨 / 亮松石）', () => {
  assert.equal(dark['shell-bg'], '#111111', '暗底盘应为微信深色 #111111');
  assert.equal(dark['panel-bg'], '#191919', '暗纸面应为 #191919');
  assert.equal(dark['sidebar-bg'], '#161616', '暗左轨应为 #161616');
  assert.equal(dark['muted-bg'], '#222222', '暗下沉带应为 #222222');
  assert.equal(dark['border'], '#2c2c2c', '暗发丝应为 #2c2c2c');
  assert.equal(dark['text'], '#ededed', '暗 ink 应为 #ededed');
  assert.equal(dark['primary'], '#4cd07d', '暗行动绿应为 #4cd07d（对比度）');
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

test('量级成立：读数 30px 明显大于标题 20px、正文 14px', () => {
  // 2026-11-14 v3：整条字阶上调。原因是客户反馈「不够大气」，
  // 诊断发现旧值 32/24/13.5/13/12/10.5 的问题不是字小，而是**字与字之间没有差**：
  // 正文 13、次要 12、字段标签 10.5，三级几乎同高，读起来像密集报表而非产品。
  // 新值的关键三点：读数 32→40 且字重 600→300（细体大字才是读数）；
  // 正文 13→14（当代管理界面的舒适下限）；字段标签 10.5→12（10.5 是报表语言）。
  const scale = INFRA_DESIGN_TOKENS.type;
  const size = (tier: keyof typeof scale) => Number.parseFloat(scale[tier].size);
  assert.equal(scale.hero.size, '30px', '读数带应为 30px');
  assert.equal(scale.display.size, '20px', '页面标题应为 20px');
  assert.equal(scale.body.size, '14px', '正文 14px');
  assert.equal(scale.group.size, '12px', '字段标签 12px');
  assert.equal(scale.tag.size, '11px', '徽标 11px（全站 9/10/10.5/11/11.5 五档归一到此）');
  assert.ok(size('hero') >= size('display') * 1.3, '读数与标题的量级差不足 1.3×——数据与标题需要可辨的层级');
  assert.ok(size('display') >= size('body') * 1.3, '标题与正文的量级差不足 1.3×');
  // 字重纪律：读数用细体（300），其余不超过 600。
  // 粗体大数字是仪表盘套路；细体 40px 才是「读数」的冷静感。
  assert.equal(scale.hero.weight, '600', '读数用 600——微信式数据字重，不再用 300 细体');
  assert.ok(
    Number(scale.title?.weight ?? scale.display.weight) <= 600,
    '标题字重不得超过 600——700 会显得廉价',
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

test('结构契约：左轨 + 读数带 + 目录行三件套必须在（壳层/共享切片/页面）', () => {
  const app = source('ConsoleApp.tsx');
  const shell = source('styles/shell.css');
  const polish = source('styles/polish.css');
  const connectionsCss = source('styles/connections.css');
  // 1) 壳层：横向顶栏退役，左轨承担身份与导航
  // 2026-11-24：左轨补折叠档（用户实报「左边栏无法折叠」）——类名变为模板串
  // `infra-spine${spineCollapsed ? ' is-collapsed' : ''}`，仍须保持 infra-spine 基座。
  assert.match(app, /className=\{`infra-spine\$\{spineCollapsed \? ' is-collapsed' : ''\}`\}/, '左轨未挂载（含折叠态）');
  assert.match(app, /infra-spine-nav/, '左轨导航未挂载');
  assert.doesNotMatch(app, /infra-console-header/, '横向顶栏回潮——左轨是这一轮的结构决定');
  assert.match(shell, /\.infra-spine \{/, '左轨样式缺失');
  assert.match(shell, /\.infra-spine-item\.active::before/, '当前项的 2px 信号条缺失');
  // 2) 读数带：全页唯一大号元素，格间只有发丝
  assert.match(polish, /\.infra-readout-band \{/, '读数带容器缺失');
  assert.match(polish, /\.infra-readout-cell \{/, '读数格原语缺失');
  // 2026-12-02：读数格收编 components/ReadoutCell，字阶落在共享原语 .infra-readout-value
  assert.match(polish, /\.infra-readout-value \{[\s\S]{0,200}?--infra-font-size-hero/, '读数未吃 hero 字阶');
  assert.match(polish, /\.infra-readout-band > \.connection-kpi-row/, '读数带与 KPI 行的组合规则缺失');
  // 3) 目录行：行线归零（扁平语言 v2）、动作悬停显现
  //    2026-11-17：原判据要求 td 带 `inset 0 -1px 0 var(--qh-fill)` 刻度线。审计实测那是
  //    「把 border 换成 inset 阴影」——线还在，密度没变（引用项目同款改动删掉 121 条横线）。
  //    现在钉的是反向断言：**不许再有任何线**，分隔交给斑马底或留白。
  assert.match(polish, /\.ant-table-wrapper \.ant-table \.ant-table-tbody > tr > td \{[\s\S]{0,160}?border-bottom: 0;[\s\S]{0,80}?box-shadow: none;/, '行仍在线/阴影上做分隔（扁平语言 v2 要求行线归零）');
  // 斑马**不铺在两个窗口化主表上**（DOM 奇偶随滚动窗口漂移，色带会「爬」），
  // 只给整表渲染的列表；这里钉的是「行线删掉后确实有替代信号」这件事的存在性。
  const sourcesCss = source('styles/sources.css');
  assert.match(sourcesCss, /\.sources-row:nth-child\(even\) \{[\s\S]{0,80}?var\(--qh-row-stripe-bg\)/, '斑马底规则缺失——行线删了却没有替代的分隔信号');
  assert.doesNotMatch(connectionsCss, /tr[^{]*:nth-child\(even\)[^{]*\{[^{]*var\(--qh-row-stripe-bg\)/, '窗口化主表接了 nth-child 斑马——滚动时色带会漂移');
  assert.match(polish, /\.ant-table-row:hover \.connection-quick-actions/, '行动作悬停显现缺失');
  assert.match(polish, /@media \(hover: none\)/, '触屏没有常显兜底');
  // 4) 窄视口：读数带重排（横滚的仪表是假响应式）
  assert.match(polish, /@media \(max-width: 760px\) \{[\s\S]{0,240}?\.infra-readout-band \{[\s\S]{0,80}?flex-direction: column/, '窄视口读数带未重排');
});

test('交互质量：左轨焦点环 + 结构预览是刻度行而不是卡片', () => {
  const shell = source('styles/shell.css');
  const resource = source('styles/resource-locator.css');
  // 左轨是导航的唯一入口：浏览器默认 outline 在 76px 轨道里会被相邻项裁掉半圈
  assert.match(
    shell,
    /\.infra-spine-item:focus-visible \{[\s\S]{0,80}?outline: 2px solid var\(--qh-primary\)/,
    '左轨导航缺焦点环——键盘用户在轨道里看不到焦点',
  );
  // 字段清单是「行」不是「卡」：8 个字段叠成卡片流是最典型的模板感。
  // 2026-11-17 扁平语言 v2：判据从「有一条 4% 墨发丝」改成「零边框 + 斑马/留白」——
  // 发丝行线本身就是第 9 条分割线，删掉后靠 padding 与隔行底色分组。
  assert.match(
    resource,
    /\.infra-structure-preview-row \{[\s\S]{0,240}?border: 0;[\s\S]{0,120}?border-bottom: 0;/,
    '结构预览字段回潮成描边/发丝行',
  );
  assert.match(
    resource,
    /\.infra-structure-preview-row:nth-child\(even\) \{[\s\S]{0,80}?var\(--qh-row-stripe-bg\)/,
    '结构预览行删了线却没有斑马底——字段会糊成一片',
  );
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
  const sources = source('styles/sources.css');
  const narrow = sources.slice(sources.indexOf('@media (max-width: 760px)'));
  // 2026-12-03：行已收编 antd <tr>，两行制从 flex 改 grid 命名区域（flex 套 tr 会塌格）。
  assert.match(narrow, /\.ant-table-tbody > tr\.sources-row \{[\s\S]{0,260}?grid-template-areas:[\s\S]{0,80}?'priority ident ident ident'/, '窄档身份未独占首行');
  assert.match(narrow, /'fields fields fields fields'/, '窄档匹配字段未整行');
  assert.match(
    narrow,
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
  // 编辑/删除是管理动作，不是目录内容；触屏必须常显（没有 hover）
  assert.match(
    links,
    /\.platform-link-footer > \.ant-space \{\s*opacity: 0;/,
    '平台链接管理动作未做悬停显现',
  );
  assert.match(
    links,
    /@media \(hover: none\) \{[\s\S]{0,140}?\.platform-link-footer > \.ant-space \{ opacity: 1; \}/,
    '触屏没有常显兜底——手机上永远看不到编辑/删除',
  );
});