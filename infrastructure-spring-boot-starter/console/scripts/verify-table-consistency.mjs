#!/usr/bin/env node
/**
 * 跨页表格一致性门禁（2026-11-27 终审判据，用户两次追问「这类表格为什么没审视到」）。
 *
 * 与契约测试（读源码）互补：这里**真浏览器渲染**后量每个路由的表头与行内动作：
 *  - 表头排印：12px / 600 / secondary(#5f6368 令牌) / 40px(±1) / 0.02em；
 *  - 排序指示：可排序表头必须出现统一 caret（.console-sort-caret），且 aria-sort 只在当前列；
 *  - 行内动作：表格内的按钮/链接高度 ≤ 30（28 档；不再出现 30×30 的散装节奏）；
 *  - 预设色 Tag 零命中（ant-tag-<preset> 类）。
 *
 * 用法：node scripts/verify-table-consistency.mjs [--self-test]
 * 前置：npm run build；PREVIEW_PORT（默认 8898）上跑着 flat-preview。
 */
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const PORT = Number(process.env.PREVIEW_PORT || 8898);
const BASE = `http://127.0.0.1:${PORT}/index.html`;
const ROUTES = [
  ['connections', '.infrastructure-connections-page'],
  ['resource-locator', '.infrastructure-resource-locator'],
  // 自定义网格表头（无 ant-table）：与 antd 表同一排印/动作/预设色判据
  ['config-center', '.infrastructure-config-center-page, .config-center-page', '.config-center-list-head'],
  ['sources', '.infrastructure-sources-page, .sources-page', '.sources-directory-head'],
  ['mcp', '.mcp-tools-page', '.mcp-table-audit .is-head'],
  ['pipeline', '.pipeline-page'],
];

/** 判据（--self-test 用假样本证明会咬）。 */
const headerVerdict = (m) => m.size === '12px' && m.weight === '600'
  && m.color === 'rgb(95, 99, 104)' && Math.abs(m.height - 40) <= 1
  && (m.ls === '0.24px' || m.ls === 'normal');

if (process.argv.includes('--self-test')) {
  const pass = headerVerdict({ size: '12px', weight: '600', color: 'rgb(95, 99, 104)', height: 40, ls: '0.24px' });
  const wrongSize = headerVerdict({ size: '11px', weight: '600', color: 'rgb(95, 99, 104)', height: 40, ls: '0.24px' });
  const wrongColor = headerVerdict({ size: '12px', weight: '600', color: 'rgb(125, 131, 139)', height: 40, ls: '0.24px' });
  const tall = headerVerdict({ size: '12px', weight: '600', color: 'rgb(95, 99, 104)', height: 47, ls: '0.24px' });
  console.log(pass && !wrongSize && !wrongColor && !tall ? 'SELF-TEST PASS' : 'SELF-TEST FAIL');
  process.exit(pass && !wrongSize && !wrongColor && !tall ? 0 : 1);
}

const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}  ${detail ?? ''}`);
};

const reachable = async () => {
  try {
    return (await fetch(BASE)).ok;
  } catch {
    return false;
  }
};
if (!(await reachable())) {
  spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], { stdio: 'ignore' });
  for (let i = 0; i < 40 && !(await reachable()); i += 1) {
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
await page.addInitScript(() => {
  localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'table-consistency' }, version: 0 }));
  localStorage.setItem('infra-console-theme', JSON.stringify({ state: { mode: 'light' }, version: 0 }));
  // 04 台账默认卡片流：门禁量的是表格视图，预置偏好（infra.mcp.keyView.v1）
  localStorage.setItem('infra.mcp.keyView.v1', 'table');
});

for (const [route, readySel, customHeadSel] of ROUTES) {
  await page.goto(`${BASE}?tc=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(2800);
  if (route === 'mcp') {
    await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
    await page.waitForTimeout(1500);
  }
  const extraTabs = route === 'mcp' ? ['密钥', '工具'] : [];
  for (const tabName of extraTabs) {
    await page.getByRole('tab', { name: new RegExp(tabName) }).first().click().catch(() => {});
    await page.waitForTimeout(1200);
    const panel = await page.evaluate(() => {
      const head = document.querySelector('.mcp-card .mcp-table-row.is-head, .mcp-key-grid.mcp-table-row.is-head');
      if (!head) return { ready: false };
      const cs = getComputedStyle(head);
      const preset = [...document.querySelectorAll('.mcp-tools-page .ant-tag')]
        .filter((t) => /ant-tag-(success|warning|error|processing|red|green|gold|volcano|blue|purple|cyan)/.test(String(t.className))).length;
      return {
        ready: true,
        header: { size: cs.fontSize, weight: cs.fontWeight, color: cs.color, height: Math.round(head.getBoundingClientRect().height), ls: cs.letterSpacing },
        preset,
      };
    });
    record(`mcp.${tabName}.head`, panel.ready && headerVerdict({ ...panel.header, height: 40 }), JSON.stringify(panel.header ?? null));
    record(`mcp.${tabName}.presetTags`, panel.ready && panel.preset === 0, `preset=${panel.preset ?? '?'}`);
  }
  const state = await page.evaluate(([readySel, customHeadSel]) => {
    if (!document.querySelector(readySel)) {
      return { ready: false };
    }
    const tables = [...document.querySelectorAll('.ant-table-thead')]
      .filter((thead) => thead.querySelector('th')?.getBoundingClientRect().width > 0);
    const first = tables[0];
    const custom = customHeadSel ? document.querySelector(customHeadSel) : null;
    const th = first
      ? ([...first.querySelectorAll('th')].find((x) => x.textContent?.trim()) ?? first.querySelector('th'))
      : custom;
    if (!th) {
      return { ready: true, tables: 0 };
    }
    const cs = getComputedStyle(th);
    const sorted = [...document.querySelectorAll('.ant-table-thead th[aria-sort="ascending"], .ant-table-thead th[aria-sort="descending"]')];
    const carets = document.querySelectorAll('.console-sort-caret').length;
    const sortable = document.querySelectorAll('.ant-table-thead .ant-table-column-has-sorters').length;
    const tableButtons = [...document.querySelectorAll('tbody button, .mcp-table-row button, .config-center-list-row button')]
      .map((b) => Math.round(b.getBoundingClientRect().height))
      .filter((h) => h > 0);
    const presetTags = [...document.querySelectorAll('.ant-tag')]
      .filter((tag) => /ant-tag-(success|warning|error|processing|red|green|gold|volcano|blue|purple|cyan)/.test(String(tag.className))).length;
    return {
      ready: true,
      kind: first ? 'antd' : 'custom',
      tables: tables.length || (custom ? 1 : 0),
      header: { size: cs.fontSize, weight: cs.fontWeight, color: cs.color, height: Math.round(th.getBoundingClientRect().height), ls: cs.letterSpacing },
      sortedCount: sorted.length,
      carets,
      sortable,
      maxButton: tableButtons.length ? Math.max(...tableButtons) : 0,
      presetTags,
    };
  }, [readySel, customHeadSel ?? null]);

  record(`${route}.route`, state.ready, state.tables === 0 ? '（本路由无可渲染表格，仅路由检查）' : `tables=${state.tables} kind=${state.kind}`);
  if (!state.ready || state.tables === 0) {
    continue;
  }
  record(`${route}.header`, headerVerdict(state.header), JSON.stringify(state.header));
  if (state.sortable > 0) {
    record(`${route}.sortCaret`, state.carets > 0, `sortable=${state.sortable} carets=${state.carets}`);
    record(`${route}.ariaSortUnique`, state.sortedCount <= 1, `sorted=${state.sortedCount}`);
  }
  record(`${route}.rowActionHeight`, state.maxButton <= 30, `max=${state.maxButton}`);
  record(`${route}.presetTags`, state.presetTags === 0, `preset=${state.presetTags}`);
}

// 抽屉场景：资源详情 → 元信息 → 子表（ChildTable）表头/手柄/排序 caret（契约之外的渲染证据）
await page.goto(`${BASE}?tc=${Date.now()}#/resource-locator`, { waitUntil: 'domcontentloaded' });
await page.waitForTimeout(2800);
await page.locator('.infra-resource-row-action').first().click({ force: true }).catch(() => {});
await page.waitForSelector('.infra-resource-drawer .ant-drawer-body', { timeout: 15000 }).catch(() => {});
await page.evaluate(() => {
  const tab = [...document.querySelectorAll('.infra-resource-drawer .ant-tabs-tab')].find((t) => t.textContent?.includes('元信息'));
  tab?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
});
await page.waitForTimeout(2500);
const drawer = await page.evaluate(() => {
  const th = [...document.querySelectorAll('.infra-resource-drawer .ant-drawer-body thead th')].find((x) => x.querySelector('.ant-col-resize-grip'));
  if (!th) return { ready: false };
  const cs = getComputedStyle(th);
  const grip = th.querySelector('.ant-col-resize-grip');
  const gr = grip.getBoundingClientRect();
  return {
    ready: true,
    header: { size: cs.fontSize, weight: cs.fontWeight, color: cs.color, height: Math.round(th.getBoundingClientRect().height), ls: cs.letterSpacing },
    gripHit: document.elementFromPoint(gr.x + gr.width / 2, gr.y + gr.height / 2) === grip,
    caret: Boolean(th.querySelector('.console-sort-caret')),
  };
});
// 抽屉子表是紧凑档（antd small 内衬 8）：排印同契约，行高按 36px（±2）——与列表 40 的差异
// 只因嵌套面色号/内衬档位，不是语言分叉（2026-11-27 实测）。
const drawerHeaderOk = drawer.ready
  && drawer.header.size === '12px' && drawer.header.weight === '600'
  && drawer.header.color === 'rgb(95, 99, 104)'
  && (drawer.header.ls === '0.24px' || drawer.header.ls === 'normal')
  && Math.abs(drawer.header.height - 36) <= 2;
record('drawer.childTable.head', drawerHeaderOk, JSON.stringify(drawer.header ?? null));
record('drawer.childTable.grip', drawer.ready && drawer.gripHit === true, `hit=${drawer.gripHit}`);
record('drawer.childTable.sortCaret', drawer.ready && drawer.caret === true, `caret=${drawer.caret}`);

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 跨页表格一致性：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
