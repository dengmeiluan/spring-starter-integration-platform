#!/usr/bin/env node
/**
 * 实时卡子表真机门禁（2026-12-02 截图实报）：
 * 「订阅 Group」表 5 行都显示 onshore-broker-quotat…（无法区分），且翻一张表
 * 其余表跟着跳页（共用一份 childPage）。本门禁用真实 React 渲染验证四条：
 *
 * 1) 首列标识列：不挂 ellipsis（textOverflow≠ellipsis）且含 <wbr> / .cell-wrap；
 * 2) ≥20 行给检索框，输入后行数收敛且页码回第 1 页；
 * 3) 每表独立分页：翻「订阅 Group」到第 2 页，「分区堆积」仍停在第 1 页；
 * 4) 行高不失控（紧凑档 ≤ 64px，允许两行软断）。
 *
 * 自起 flat-preview（FLAT_PREVIEW_CLOUD_LIVE=1 合成云实时数据，默认预览仍是诚实空态）。
 * 用法：npm run build && node scripts/verify-live-child-table.mjs
 */
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const PORT = Number(process.env.LIVE_PREVIEW_PORT || 18901);
const BASE = `http://127.0.0.1:${PORT}/index.html`;

const reachable = async () => {
  try {
    return (await fetch(BASE)).ok;
  } catch {
    return false;
  }
};

let server = null;
const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}  ${detail ?? ''}`);
};

if (!(await reachable())) {
  server = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], {
    stdio: 'ignore',
    env: { ...process.env, FLAT_PREVIEW_CLOUD_LIVE: '1' },
  });
  for (let i = 0; i < 60 && !(await reachable()); i += 1) {
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}
if (!(await reachable())) {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  server?.kill();
  process.exit(1);
}

let browser = null;
const cleanup = () => {
  try { browser?.close(); } catch { /* ignore */ }
  try { server?.kill(); } catch { /* ignore */ }
};
process.on('exit', cleanup);
process.on('SIGINT', () => { cleanup(); process.exit(130); });

try {
  browser = await chromium.launch({ headless: true });
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  await page.addInitScript(() => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'live-child-table' }, version: 0 }));
    localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
  });

  await page.goto(`${BASE}?lc=${Date.now()}#/resource-locator`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(2800);

  // 打开一个 TOPIC 资源的抽屉（实时卡只对 TOPIC/CONSUMER_GROUP/QUEUE 渲染）：
  // 逐行点「查看定位」，抽屉里出现元信息实时卡即命中，否则关掉试下一行。
  let openedLive = false;
  const actions = page.locator('.infra-resource-row-action');
  const actionCount = Math.min(await actions.count(), 12);
  for (let i = 0; i < actionCount && !openedLive; i += 1) {
    await actions.nth(i).click({ force: true }).catch(() => {});
    await page.waitForTimeout(700);
    const hasMetaTab = await page.evaluate(() => {
      const drawer = document.querySelector('.infra-resource-drawer');
      if (!drawer) return false;
      return [...drawer.querySelectorAll('.ant-tabs-tab')].some((t) => t.textContent?.includes('元信息'));
    });
    if (hasMetaTab) {
      await page.evaluate(() => {
        const tab = [...document.querySelectorAll('.infra-resource-drawer .ant-tabs-tab')].find((t) => t.textContent?.includes('元信息'));
        tab?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      });
      await page.waitForTimeout(1200);
      openedLive = Boolean(await page.$('[data-panel="cloud-live"]'));
    }
    if (!openedLive) {
      await page.keyboard.press('Escape').catch(() => {});
      await page.waitForTimeout(400);
    }
  }
  if (!openedLive) {
    record('drawer.openLive', false, '没有支持实时卡（TOPIC/组/队列）的资源行');
    throw new Error('no live row');
  }
  record('drawer.openLive', true, '已打开实时卡');

  // 切到「Topic 详情」触发 topic-detail（子表在这里出现）
  await page.evaluate(() => {
    const target = [...document.querySelectorAll('[data-panel="cloud-live"] .ant-segmented-item')]
      .find((el) => (el.textContent || '').includes('Topic 详情'));
    target?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  });
  await page.waitForSelector('[data-live-child="subscriptions"] [data-console-table="live|subscriptions"]', { timeout: 15000 });
  await page.waitForTimeout(600);

  const first = await page.evaluate(() => {
    const wrap = document.querySelector('[data-live-child="subscriptions"]');
    const table = wrap?.querySelector('[data-console-table="live|subscriptions"]');
    const rows = [...(table?.querySelectorAll('tbody tr:not(.ant-table-measure-row)') || [])];
    const cell = rows[0]?.querySelector('td');
    const inner = cell?.querySelector('.cell-wrap');
    return {
      rows: rows.length,
      hasCellWrap: Boolean(inner),
      wbrCount: cell ? cell.querySelectorAll('wbr').length : 0,
      // 判据：内容不被横向裁切。td 的 text-overflow 是引擎全局声明（polish.css），
      // 软断行后单元格按内容换行、scrollWidth 不超 clientWidth 才是真正「没被省略」。
      noHorizClip: cell ? cell.scrollWidth <= cell.clientWidth + 1 : false,
      innerWhiteSpace: inner ? getComputedStyle(inner).whiteSpace : null,
      maxRowHeight: rows.length ? Math.max(...rows.map((r) => Math.round(r.getBoundingClientRect().height))) : 0,
      hasSearch: Boolean(document.querySelector('input[aria-label="在订阅 Group里检索"]')),
    };
  });
  record('live.child.firstColNotTruncated', first.noHorizClip, `clip=${!first.noHorizClip}`);
  record('live.child.firstColSoftBreak', first.hasCellWrap && first.wbrCount > 0 && first.innerWhiteSpace === 'normal',
    `cellWrap=${first.hasCellWrap} wbr=${first.wbrCount} ws=${first.innerWhiteSpace}`);
  record('live.child.rowHeightSane', first.maxRowHeight > 0 && first.maxRowHeight <= 64, `maxRowH=${first.maxRowHeight}`);
  record('live.child.searchPresent', first.rows > 0 && first.hasSearch, `rows=${first.rows} search=${first.hasSearch}`);

  // 先翻到第 2 页，再筛 'history'：应回到第 1 页（首行 -03），单页时分页器可隐藏。
  await page.evaluate(() => {
    const next = document.querySelector('[data-live-child="subscriptions"] .ant-pagination-next button, [data-live-child="subscriptions"] .ant-pagination-next a');
    next?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  });
  await page.waitForTimeout(500);
  await page.fill('input[aria-label="在订阅 Group里检索"]', 'history');
  await page.waitForTimeout(600);
  const filtered = await page.evaluate(() => {
    const wrap = document.querySelector('[data-live-child="subscriptions"]');
    const table = wrap?.querySelector('[data-console-table="live|subscriptions"]');
    const rows = [...(table?.querySelectorAll('tbody tr:not(.ant-table-measure-row)') || [])];
    return {
      rows: rows.length,
      firstRow: rows[0]?.querySelector('td')?.textContent || '',
      header: wrap?.querySelector('div.infra-muted')?.textContent || '',
    };
  });
  record('live.child.filterNarrows', filtered.rows === 5 && filtered.header.includes('命中 5'),
    `rows=${filtered.rows} header=${filtered.header}`);
  record('live.child.filterResetsPage1', /-03$/.test(filtered.firstRow.trim()),
    `first=${JSON.stringify(filtered.firstRow.slice(0, 40))}`);

  // 清空筛选，翻「订阅 Group」到第 2 页，「分区堆积」必须仍在第 1 页
  await page.fill('input[aria-label="在订阅 Group里检索"]', '');
  await page.waitForTimeout(600);
  const paged = await page.evaluate(() => {
    const subWrap = document.querySelector('[data-live-child="subscriptions"]');
    const partWrap = document.querySelector('[data-live-child="partitionLag"]');
    const next = subWrap?.querySelector('.ant-pagination-next button, .ant-pagination-next a');
    next?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return {
      hasPartition: Boolean(partWrap),
      subBefore: subWrap?.querySelector('.ant-pagination-item-active')?.textContent || '',
      partBefore: partWrap?.querySelector('.ant-pagination-item-active')?.textContent || '',
    };
  });
  await page.waitForTimeout(700);
  const after = await page.evaluate(() => {
    const subWrap = document.querySelector('[data-live-child="subscriptions"]');
    const partWrap = document.querySelector('[data-live-child="partitionLag"]');
    const firstGroup = subWrap?.querySelector('tbody tr:not(.ant-table-measure-row) td')?.textContent || '';
    return {
      subActive: subWrap?.querySelector('.ant-pagination-item-active')?.textContent || '',
      partActive: partWrap?.querySelector('.ant-pagination-item-active')?.textContent || '',
      firstGroup,
    };
  });
  record('live.child.pageIndependent', paged.hasPartition
    && String(paged.partBefore).trim() === '1'
    && String(after.partActive).trim() === '1'
    && String(after.subActive).trim() === '2',
    `sub ${paged.subBefore}→${after.subActive} part ${paged.partBefore}→${after.partActive}`);
  record('live.child.page2Content', /-11$/.test(after.firstGroup.trim()), `first=${JSON.stringify(after.firstGroup.slice(0, 40))}`);

  // ── 消费组列表（groups 视图，25 组）：大表检索 + 独立分页 + 首列软断行 ──
  await page.evaluate(() => {
    const back = [...document.querySelectorAll('[data-panel="cloud-live"] .ant-segmented-item')]
      .find((el) => (el.textContent || '').includes('消费组'));
    back?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  });
  await page.waitForTimeout(900);
  const groups = await page.evaluate(() => {
    const table = document.querySelector('[data-console-table="live|groups"]');
    const rows = [...(table?.querySelectorAll('tbody tr:not(.ant-table-measure-row)') || [])];
    const cell = rows[0]?.querySelector('td');
    const pager = document.querySelector('[data-panel="cloud-live"] .console-pager');
    return {
      rows: rows.length,
      hasSearch: Boolean(document.querySelector('input[aria-label="在消费组列表里检索"]')),
      wbr: cell ? cell.querySelectorAll('wbr').length : 0,
      clipped: cell ? cell.scrollWidth > cell.clientWidth + 1 : true,
      hasPager: Boolean(pager),
    };
  });
  record('live.groups.searchAndPager', groups.hasSearch && groups.hasPager && groups.rows === 10,
    `rows=${groups.rows} search=${groups.hasSearch} pager=${groups.hasPager}`);
  record('live.groups.softBreak', groups.wbr > 0 && !groups.clipped, `wbr=${groups.wbr} clip=${groups.clipped}`);
} catch (error) {
  record('live.child.probe', false, String(error && error.message ? error.message : error));
} finally {
  cleanup();
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 实时卡子表：${results.length - failed.length}/${results.length} 通过 ===`);
process.exit(failed.length ? 1 : 0);
