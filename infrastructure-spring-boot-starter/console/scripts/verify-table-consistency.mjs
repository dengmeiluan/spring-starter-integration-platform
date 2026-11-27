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
});

for (const [route, readySel, customHeadSel] of ROUTES) {
  await page.goto(`${BASE}?tc=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(2800);
  if (route === 'mcp') {
    await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
    await page.waitForTimeout(1500);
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

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 跨页表格一致性：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
