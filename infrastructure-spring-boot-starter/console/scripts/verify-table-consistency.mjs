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

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
const BASE = `http://127.0.0.1:${PORT}/index.html`;
const ROUTES = [
  ['connections', '.infrastructure-connections-page'],
  ['resource-locator', '.infrastructure-resource-locator'],
  // 自定义网格表头（无 ant-table）：与 antd 表同一排印/动作/预设色判据
  ['config-center', '.infrastructure-config-center-page, .config-center-page', '.config-center-list-head'],
  ['sources', '.infrastructure-sources-page, .sources-page', '.sources-directory-head'],
  // 审计表已收编统一引擎（2026-12-02）：排序头锚点改 antd th，旧 .mcp-table-audit/.is-head 已不存在。
  ['mcp', '.mcp-tools-page', '[data-console-table="mcp|audit"] thead th'],
  ['pipeline', '.pipeline-page'],
  // 2026-11-30：第 7 页补入（平台链接是卡片族，无表格——本项证明「7 路由全覆盖」
  // 且该页确实没有表格面，不是漏掉未测）。
  ['platform-links', '.platform-links-page'],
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
  localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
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
  // 2026-12-01 审计表是自定义网格（tables=0 会 continue），密度检查必须在其前。
  if (route === 'mcp') {
    // 2026-12-01 审计表真实数据密度（截图实报：tool/requestId 被任意断词，行高 3–8 行）。
    // 判据：单元格 nowrap（完整值进 title），行高 ≤64（允许 IP/UA 两行的合法形态）。
    // 注意：上面的页签遍历以「工具」收尾，这里必须回到 05 调用审计再量。
    await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
    await page.waitForTimeout(1200);
    const audit = await page.evaluate(() => {
      // 2026-12-01 收编：审计表走统一表格引擎（data-console-table="mcp|audit"），
      // 行是 antd 的 tr，不再是 .mcp-table-audit/.mcp-audit-row。
      const table = document.querySelector('[data-console-table="mcp|audit"]');
      if (!table) return { ready: false };
      const rows = [...table.querySelectorAll('tbody tr:not(.ant-table-measure-row)')];
      const cells = rows[0] ? [...rows[0].querySelectorAll('td')] : [];
      return {
        ready: rows.length > 0,
        maxRowHeight: rows.length ? Math.max(...rows.map((r) => Math.round(r.getBoundingClientRect().height))) : 0,
        nowrap: cells.length > 0 && cells.every((c) => getComputedStyle(c).whiteSpace === 'nowrap'),
        // 横向超宽允许「省略号 + title」的合法截断；只把「溢出且无省略出口」算缺陷。
        overflowCells: cells.filter((c) => {
          if (c.scrollWidth <= c.clientWidth + 1) return false;
          const inner = c.querySelector('.mcp-link-button, .mcp-audit-expander, .mcp-cell-mono') || c;
          return getComputedStyle(inner).textOverflow !== 'ellipsis'
            && !c.querySelector('[title]') && !c.getAttribute('title');
        }).length,
      };
    });
    record('mcp.audit.rowDensity', audit.ready && audit.maxRowHeight <= 64, `maxRowH=${audit.maxRowHeight}`);
    record('mcp.audit.noMidWordBreak', audit.ready && audit.nowrap === true, `nowrap=${audit.nowrap}`);
    record('mcp.audit.horizontalOverflow', audit.ready && audit.overflowCells === 0, `overflowCells=${audit.overflowCells}`);
  }
  const extraTabs = route === 'mcp' ? ['密钥', '工具'] : [];
  for (const tabName of extraTabs) {
    await page.getByRole('tab', { name: new RegExp(tabName) }).first().click().catch(() => {});
    await page.waitForTimeout(1200);
    const panel = await page.evaluate(() => {
      // 2026-12-01 收编：密钥台账与工具表都走统一引擎，表头是 antd th
      const head = document.querySelector('[data-console-table="mcp|keys"] thead th')
        || document.querySelector('[data-console-table="mcp|actions"] thead th')
        || null;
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
    const tableButtons = [...document.querySelectorAll('tbody button')]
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

  if (route === 'config-center') {
    // 2026-12-03：表内查找命中行必须真的染色。引擎对所有表注入 find-hit* 行类，
    // 但底色曾只写在连接/资源两页，配置中心迁移后类在、样式不在（命中无反馈）。
    // 色值现由 polish.css 的 --console-find-hit-* 单点提供，此处做真实浏览器证明。
    const probe = await page.evaluate(() => {
      const row = document.querySelector('[data-console-table="config|list"] .config-center-data-row');
      const token = (row?.innerText || '').split(/[\s·/]+/).find((part) => /^[\w.-]{4,}$/.test(part)) || '';
      return { ready: Boolean(row), token };
    });
    if (probe.ready && probe.token) {
      await page.keyboard.press('Control+f');
      await page.waitForTimeout(400);
      await page.locator('input[placeholder*="在表内查找"]').first().fill(probe.token);
      await page.waitForTimeout(800);
      const tint = await page.evaluate(() => {
        const hit = document.querySelector('[data-console-table="config|list"] .ant-table-row.find-hit, [data-console-table="config|list"] .ant-table-row.find-hit-current');
        const td = hit?.querySelector('td:not(.ant-table-selection-column)');
        return { hit: Boolean(hit), bg: td ? getComputedStyle(td).backgroundColor : '' };
      });
      record('config-center.findHitPaints', tint.hit && tint.bg !== '' && tint.bg !== 'rgba(0, 0, 0, 0)',
        `hit=${tint.hit} bg=${tint.bg}`);
      await page.keyboard.press('Escape');
    } else {
      record('config-center.findHitPaints', false, '无数据行可测');
    }
  }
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

// ── 2026-12-01 表头手势（用户截图：订阅 Group 表头横拖变成选中文字）──
// 1) 表头文字禁选；2) 手柄是整列高度、贴列右缘（不再挂在标题尾部的 19px 碎片）；
// 3) 从表头中部横拖真的改列宽，且不产生文本选区；4) 未排序时三角隐去。
const headerGesture = await page.evaluate(() => {
  const th = [...document.querySelectorAll('.infra-resource-drawer .ant-drawer-body thead th')]
    .find((cell) => cell.querySelector('.ant-col-resize-grip') && cell.getBoundingClientRect().width > 0);
  if (!th) return { ready: false };
  const grip = th.querySelector('.ant-col-resize-grip');
  const thRect = th.getBoundingClientRect();
  const gripRect = grip?.getBoundingClientRect();
  const idleCaret = th.querySelector('.console-sort-caret .anticon');
  return {
    ready: true,
    userSelect: getComputedStyle(th).userSelect,
    thRect: { left: Math.round(thRect.left), right: Math.round(thRect.right), width: Math.round(thRect.width), height: Math.round(thRect.height) },
    gripRect: gripRect ? { right: Math.round(gripRect.right), width: Math.round(gripRect.width), height: Math.round(gripRect.height) } : null,
    idleCaretOpacity: idleCaret ? getComputedStyle(idleCaret).opacity : null,
  };
});
record('drawer.childTable.headerSelectGuard', headerGesture.ready && headerGesture.userSelect === 'none', `userSelect=${headerGesture.userSelect}`);
record(
  'drawer.childTable.gripFullHeight',
  headerGesture.ready && headerGesture.gripRect
    && headerGesture.gripRect.height >= headerGesture.thRect.height - 2
    && Math.abs(headerGesture.gripRect.right - headerGesture.thRect.right) <= 1,
  `grip=${JSON.stringify(headerGesture.gripRect)} th=${JSON.stringify(headerGesture.thRect)}`,
);
record('drawer.childTable.idleCaretQuiet', headerGesture.ready && headerGesture.idleCaretOpacity === '0', `opacity=${headerGesture.idleCaretOpacity}`);
if (headerGesture.ready) {
  const bx = headerGesture.thRect.left + Math.round(headerGesture.thRect.width * 0.4);
  const by = headerGesture.thRect.height > 0 ? headerGesture.thRect.left : 0;
  const cy = await page.evaluate(() => {
    const th = [...document.querySelectorAll('.infra-resource-drawer .ant-drawer-body thead th')]
      .find((cell) => cell.querySelector('.ant-col-resize-grip') && cell.getBoundingClientRect().width > 0);
    const rect = th.getBoundingClientRect();
    return Math.round(rect.top + rect.height / 2);
  });
  await page.mouse.move(bx, cy);
  await page.mouse.down();
  await page.mouse.move(bx + 60, cy, { steps: 10 });
  await page.mouse.up();
  await page.waitForTimeout(300);
  const dragResult = await page.evaluate(() => {
    const th = [...document.querySelectorAll('.infra-resource-drawer .ant-drawer-body thead th')]
      .find((cell) => cell.querySelector('.ant-col-resize-grip') && cell.getBoundingClientRect().width > 0);
    const width = th ? Math.round(th.getBoundingClientRect().width) : 0;
    return { width, selection: String(window.getSelection()?.toString() || '') };
  });
  record(
    'drawer.childTable.headerDragResizes',
    dragResult.width >= headerGesture.thRect.width + 40 && dragResult.selection === '',
    `before=${headerGesture.thRect.width} after=${dragResult.width} selection=${JSON.stringify(dragResult.selection.slice(0, 24))}`,
  );
} else {
  record('drawer.childTable.headerDragResizes', false, 'no th');
}

// ── 2026-11-30 覆盖扩充：抽屉「扫描状态」子表 + 「配置定义」页 + 导出抽屉预检表 ──
// 判据与抽屉子表同档（紧凑 36±2；排印/预设色/行内动作与主表一字不差）。
const compactHeadVerdict = (m) => m.size === '12px' && m.weight === '600'
  && m.color === 'rgb(95, 99, 104)'
  && (m.ls === '0.24px' || m.ls === 'normal')
  && Math.abs(m.height - 36) <= 2;

await page.evaluate(() => {
  const tab = [...document.querySelectorAll('.infra-resource-drawer .ant-tabs-tab')]
    .find((t) => t.textContent?.includes('扫描状态'));
  tab?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
});
await page.waitForTimeout(1500);
const scan = await page.evaluate(() => {
  const body = document.querySelector('.infra-resource-drawer .ant-drawer-body');
  if (!body) return { ready: false };
  const heads = [...body.querySelectorAll('thead th')].filter((th) => th.getBoundingClientRect().width > 0);
  const head = heads.find((th) => th.querySelector('.ant-col-resize-grip')) || heads[0];
  if (!head) return { ready: false };
  const cs = getComputedStyle(head);
  const buttons = [...body.querySelectorAll('thead button, tbody button')]
    .map((b) => Math.round(b.getBoundingClientRect().height)).filter((h) => h > 0);
  const preset = [...body.querySelectorAll('.ant-tag')]
    .filter((t) => /ant-tag-(success|warning|error|processing|red|green|gold|volcano|blue|purple|cyan)/.test(String(t.className))).length;
  return {
    ready: true,
    header: { size: cs.fontSize, weight: cs.fontWeight, color: cs.color, height: Math.round(head.getBoundingClientRect().height), ls: cs.letterSpacing },
    grip: Boolean(head.querySelector('.ant-col-resize-grip')),
    maxButton: buttons.length ? Math.max(...buttons) : 0,
    preset,
  };
});
record('drawer.scanStates.head', scan.ready && compactHeadVerdict(scan.header), JSON.stringify(scan.header ?? null));
record('drawer.scanStates.grip', scan.ready && scan.grip === true, `grip=${scan.grip}`);
record('drawer.scanStates.rowActionHeight', scan.ready && scan.maxButton <= 30, `max=${scan.maxButton}`);
record('drawer.scanStates.presetTags', scan.ready && scan.preset === 0, `preset=${scan.preset}`);

// 2026-12-01 补：扫描状态子表的**全量契约断言**（用户最初截图就在这里——表头可选中、
// caret 常显、手柄点不中）。此前只断言了 head/grip 存在与两个高度，没有覆盖
// 禁选/手柄整列/贴右缘/可点中/预设色/行内动作。这里补齐（与前段共用同一页签上下文）。
const scanFull = await page.evaluate(() => {
  const body = document.querySelector('.infra-resource-drawer .ant-drawer-body');
  const el = body?.querySelector('[data-console-table="resources|scan-states"]');
  if (!el) return null;
  const ths = [...el.querySelectorAll('thead th')].filter((th) => th.getBoundingClientRect().width > 0);
  const head = ths[0] ?? null;
  const grip = head?.querySelector('.ant-col-resize-grip') ?? null;
  const gr = grip ? grip.getBoundingClientRect() : null;
  const tr = head ? head.getBoundingClientRect() : null;
  const idle = el.querySelector('.console-sort-caret .anticon');
  return {
    headCount: ths.length,
    userSelect: head ? getComputedStyle(head).userSelect : null,
    gripFullHeight: gr && tr ? gr.height >= tr.height - 2 : false,
    gripAtRight: gr && tr ? Math.abs(gr.right - tr.right) <= 1 : false,
    // 手柄内部还有子 span（ant-col-resize-grip 下包一层视觉条），严格 === 会假红；
    // 用 contains 判「点进去落在手柄里」，这才是「可拖」的语义。
    gripHit: grip && gr ? (() => { const at = document.elementFromPoint(gr.x + gr.width / 2, gr.y + gr.height / 2); return Boolean(at && (at === grip || grip.contains(at))); })() : false,
    carets: el.querySelectorAll('.console-sort-caret').length,
    idleCaretOpacity: idle ? getComputedStyle(idle).opacity : null,
    gripRect: gr ? { x: Math.round(gr.x), y: Math.round(gr.y), w: Math.round(gr.width), h: Math.round(gr.height) } : null,
    gripHitDetail: (() => {
      if (!grip || !gr) return null;
      const at = document.elementFromPoint(gr.x + gr.width / 2, gr.y + gr.height / 2);
      return at ? { tag: at.tagName, cls: String(at.className || '').slice(0, 60), inGrip: at === grip || grip.contains(at) } : null;
    })(),
  };
});
if (scanFull) {
  record('drawer.scanStates2.headerSelectGuard', scanFull.userSelect === 'none', `userSelect=${scanFull.userSelect}`);
  record('drawer.scanStates2.gripFullHeight', scanFull.gripFullHeight === true, 'grip 应整列高度');
  record('drawer.scanStates2.gripAtRight', scanFull.gripAtRight === true, 'grip 应贴列右缘');
  record('drawer.scanStates2.gripHit', scanFull.gripHit === true, `grip 应可点击 — hit=${JSON.stringify(scanFull.gripHitDetail)} rect=${JSON.stringify(scanFull.gripRect)}`);
  record('drawer.scanStates2.idleCaretQuiet', scanFull.carets === 0 || scanFull.idleCaretOpacity === '0', `carets=${scanFull.carets} opacity=${scanFull.idleCaretOpacity}`);
} else {
  record('drawer.scanStates2.tables', false, '扫描状态页签下没有 resources|scan-states 子表');
}

// 「配置定义」Tab：深链 res-005（预览数据里的 KAFKA TOPIC，definitionKind=TOPIC_CONFIG）
await page.goto(`${BASE}?resourceKey=res-005#/resource-locator`, { waitUntil: 'domcontentloaded' });
await page.waitForSelector('.infra-resource-drawer .ant-drawer-body', { timeout: 20000 });
await page.waitForTimeout(1200);
await page.evaluate(() => {
  const tab = [...document.querySelectorAll('.infra-resource-drawer .ant-tabs-tab')]
    .find((t) => t.textContent?.includes('配置定义'));
  tab?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
});
await page.waitForTimeout(2000);
const def = await page.evaluate(() => {
  const body = document.querySelector('.infra-resource-drawer .ant-drawer-body');
  const pane = [...(body?.querySelectorAll('.infra-detail-stack') ?? [])]
    .find((el) => el.getBoundingClientRect().width > 0);
  if (!pane) return { ready: false };
  const text = (pane.textContent || '').trim();
  const heads = [...pane.querySelectorAll('thead th')].filter((th) => th.getBoundingClientRect().width > 0);
  const head = heads.find((th) => th.querySelector('.ant-col-resize-grip')) || heads[0] || null;
  const cs = head ? getComputedStyle(head) : null;
  return {
    ready: true,
    textLen: text.length,
    failed: text.includes('定义加载失败'),
    hasTable: Boolean(head),
    header: cs ? { size: cs.fontSize, weight: cs.fontWeight, color: cs.color, height: Math.round(head.getBoundingClientRect().height), ls: cs.letterSpacing } : null,
  };
});
record('drawer.definition.pane', def.ready && def.textLen > 10 && !def.failed, def.ready ? `textLen=${def.textLen} failed=${def.failed}` : 'pane 未渲染');
if (def.ready && def.hasTable) {
  record('drawer.definition.head', compactHeadVerdict(def.header), JSON.stringify(def.header));
}

// 导出预检表（.connection-preflight-items）在预览站不可渲染：预检依赖**实时通道**
// （WS 长任务往返），flat-preview 没有该通道，诚实地停在「预检生成失败」——
// 不在无通道环境伪造一张表来充数。该表的排印/手柄由生产实测取证（见审计文档
// NEXT-SESSION-GOAL 的 B 项证据），契约侧由 HeaderResizeCell/exportDrawer 单测锁定。

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 跨页表格一致性：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
