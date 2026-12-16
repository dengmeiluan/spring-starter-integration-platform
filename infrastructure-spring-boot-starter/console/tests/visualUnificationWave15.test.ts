// 波15 W-B4（connections/resources/polish 域视觉归一）契约：六件事同一主题——
// 「同语义控件跨页/同容器不同形」，断言集中一处防回潮。
// 源码断言只能杀「删除/替换」类突变；行为正确性由评审与 e2e 取证兜底（仓内惯例）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const read = (rel: string) => stripComments(readFileSync(new URL(rel, import.meta.url), 'utf8')).replace(/\r\n/g, '\n');

const chrome = read('../src/features/connections/ConnectionPageChrome.tsx');
const platformLinks = read('../src/pages/PlatformLinksPage.tsx');
const toolbar = read('../src/features/connections/ToolbarFilters.tsx');
const healthBand = read('../src/pages/ConnectionHealthBand.tsx');
const scanTimeline = read('../src/features/resource-locator/ScanTimeline.tsx');
const detailDrawer = read('../src/features/connections/DetailDrawer.tsx');
const resourceLocatorPage = resourceLocatorImplementationSource();
const connectionsCss = read('../src/styles/connections.css');
const polishCss = read('../src/styles/polish.css');

// ── 1. 读数带收起钮：统一裸 antd text Button ──────────────────────────────

test('读数带收起钮两处统一裸 antd text Button（原生 button + 内联 2px 6px 退役）', () => {
  for (const [name, source] of [['ConnectionPageChrome', chrome], ['PlatformLinksPage', platformLinks]] as const) {
    const at = source.indexOf('infra-chrome-toggle');
    assert.ok(at >= 0, `${name} 缺 infra-chrome-toggle`);
    const block = source.slice(Math.max(0, at - 300), at + 500);
    assert.match(block, /type="text"/, `${name} 收起钮必须是 antd text Button（Sources/资源页目标形态）`);
    assert.match(block, /size="small"/, `${name} 收起钮必须 small 档`);
    assert.ok(!block.includes('<button'), `${name} 收起钮仍是原生 button——两形态并存回潮`);
  }
  assert.ok(!chrome.includes("padding: '2px 6px'"), 'ConnectionPageChrome 仍有 2px 6px 内联视觉残留');
  assert.ok(!platformLinks.includes("padding: '2px 6px'"), 'PlatformLinksPage 仍有 2px 6px 内联视觉残留');
});

// ── 2. chip 行高度档：24px 小控件档 ────────────────────────────────────────

test('chip 行高度档归一 24：Tag 补高、直接子按钮压档、加条件 AutoComplete 走 small', () => {
  assert.match(
    connectionsCss,
    /\.infra-filter-chip-row \.ant-tag \{[^}]*height: 24px;/,
    'chip 行 Tag 缺 24px 高度档（antd 基线 22px 与同行 small 控件混档）',
  );
  assert.match(
    connectionsCss,
    /\.infra-filter-chip-row > \.ant-btn\.ant-btn \{[^}]*height: 24px;/,
    'chip 行直接子按钮缺 24px 高度归一——CopyViewLinkButton 默认 32px 混档会回潮',
  );
  assert.match(
    toolbar,
    /<AutoComplete[\s\S]{0,300}?size="small"/,
    '加条件 AutoComplete 缺 size="small"（默认 middle 32px 与同排 24px 混档）',
  );
});

test('健康带三个原生按钮对齐 24px 小控件档（同容器可点元素高度差 ≤2px）', () => {
  assert.match(connectionsCss, /\.infra-connection-health-pending \{[^}]*min-height: 24px;/, '待验证钮缺 min-height 24');
  assert.match(connectionsCss, /\.infra-connection-health-refresh \{[^}]*min-height: 24px;/, '刷新钮缺 min-height 24');
  const at = healthBand.indexOf('infra-connection-health-resource-lookup');
  assert.ok(at >= 0, '缺同环境资源检索钮');
  assert.match(
    healthBand.slice(at, at + 600),
    /minHeight: 24/,
    '同环境资源检索钮（内联样式）缺 minHeight 24',
  );
});

// ── 3. 读数带格间距实效 32（padding-only）+ 末格分隔线去除 ─────────────────

test('读数带格间距实效 32：无 margin 叠加（64 实效回潮守卫）', () => {
  const cell = /\.infra-readout-cell \{[^}]*\}/.exec(polishCss)?.[0] ?? '';
  assert.match(cell, /padding: 16px 32px 16px 0;/, '读数格 padding 档变化（16/32 是注释自宣称的格间距）');
  assert.ok(!/margin-right/.test(cell), '读数格又有 margin-right——32 padding + 32 margin 的 64 实效回潮');
  const card = /\.connection-kpi-card \{[^}]*\}/.exec(polishCss)?.[0] ?? '';
  assert.ok(!/margin-right/.test(card), 'KPI 卡又有 margin-right——64 实效回潮');
  // 2026-11-25 用户「套壳层级和线太多」：读数带的竖分隔线整体退役——靠 32px 格距
  // 与留白分组，不再画线（原来只修「末格悬空线」，现在连正线也不需要了）。
  assert.ok(!/border-right/.test(cell), '读数格又画了右分隔线——扁平读数带按留白分组');
  assert.ok(!/border-right/.test(card), 'KPI 卡又画了右分隔线——扁平读数带按留白分组');
  assert.ok(!/connection-kpi-card:has/.test(polishCss), '末卡去线的 :has 补丁已无对象（分隔线已整体退役）');
});

// ── 4. ScanTimeline 时戳 mono + 左距档 ────────────────────────────────────

test('ScanTimeline 时戳挂 infra-relative-time（mono+tabular-nums 判例），左距统一 8', () => {
  // 2026-12-02 时间单源：墙钟组装改走 utils/datetime 的 formatClock（仍 HH:mm:ss）。
  const at = scanTimeline.indexOf('formatClock(coverageUpdatedAt)');
  assert.ok(at >= 0, '缺时戳渲染（formatClock 单源）');
  const block = scanTimeline.slice(Math.max(0, at - 400), at + 100);
  assert.match(block, /className="infra-relative-time"/, '时戳未挂 infra-relative-time（等宽+表格数字）');
  assert.ok(!scanTimeline.includes('marginLeft: 10'), '仍有 marginLeft: 10（本节左距应统一 8）');
});

// ── 5. DetailDrawer 同源反查 fold 摘要 ────────────────────────────────────

test('同源反查两 fold 补摘要：「N 处 / N 份」，未展开过为 —（懒加载不预取；无值占位全站统一 2026-11-27）', () => {
  assert.ok(
    detailDrawer.includes("关联资源{foldHint(relatedCounts.resources == null ? (connectionResourceCountLabel(selected?.resourceCount) ?? EMPTY_VALUE) : `${relatedCounts.resources.toLocaleString()} 处`)}"),
    '关联资源折叠头缺「N 处」摘要与未展开回落',
  );
  assert.ok(
    detailDrawer.includes("同源配置{foldHint(relatedCounts.configs == null ? EMPTY_VALUE : `${relatedCounts.configs.toLocaleString()} 份`)}"),
    '同源配置折叠头缺「N 份」摘要',
  );
  // 2026-12-01 有界化：资源侧报聚合总数 page.total（截断后仍显示 N 处真值），配置侧报行数
  assert.ok(
    detailDrawer.includes('onCount?.(kind, page.total)') && detailDrawer.includes('onCount?.(kind, list.length)'),
    '加载成功后未向折叠头上报计数（资源=聚合总数，配置=行数）',
  );
  assert.match(detailDrawer, /onCount\?\.\(kind, null\)/, '换连接重挂时未复位计数（旧连接数字会串台）');
});

// ── 6. 资源页观测读数条两带 gap 同档（原对账 inline 带已升格为横向表格 Drawer）──

test('资源页目录观测/收养观测两带 gap 归一 4px 8px（不回潮 4px 16px）', () => {
  assert.ok(!resourceLocatorPage.includes("gap: '4px 16px'"), '仍有 4px 16px——同视觉族多档并存回潮');
  const count = resourceLocatorPage.split("gap: '4px 8px'").length - 1;
  assert.ok(count >= 2, `目录观测与收养观测两带应各有 gap '4px 8px'（实测 ${count} 处）`);
});
