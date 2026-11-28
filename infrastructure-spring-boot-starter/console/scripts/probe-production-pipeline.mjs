#!/usr/bin/env node
/**
 * 生产「接入链路」页真浏览器探针（2026-11-28）。
 *
 * 目标：证明「可达连接的资源均准确生成」在**页面上**成立，不只是后端 JSON 数字。
 * 量测：
 *  - pipeline 表格渲染行数（真实数据）
 *  - 单元格文本里出现「未匹配来源」的次数（修复前 171）
 *  - 资源列里为「0 项」或空的行数
 *  - 一个代表行的资源数文本
 *
 * 用法（宿主 7788 在隧道 17888 后面）：
 *   PROD_CONSOLE_URL=http://127.0.0.1:17888/quotehub/infrastructure-console/index.html \
 *   PROD_CONSOLE_TOKEN=<jwt> node scripts/probe-production-pipeline.mjs
 */
import { createRequire } from 'node:module';

const require = createRequire('D:/idea_project/spring-starter-integration-platform/infrastructure-spring-boot-starter/console/package.json');
const { chromium } = require('playwright');

const BASE = process.env.PROD_CONSOLE_URL || '';
const TOKEN = process.env.PROD_CONSOLE_TOKEN || '';
if (!BASE || !TOKEN) {
  console.error('需要 PROD_CONSOLE_URL 与 PROD_CONSOLE_TOKEN');
  process.exit(2);
}

const browser = await chromium.launch();
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 960 } });
  await context.addInitScript((token) => {
    // 只写 token（与 store partialize 一致）；写多余字段会触发页面早退
    window.localStorage.setItem('quote-hub-admin-auth', JSON.stringify({
      state: { token },
      version: 0,
    }));
  }, TOKEN);
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push('pageerror: ' + e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push('console: ' + m.text().slice(0, 200)); });
  page.on('requestfailed', (r) => errors.push('reqfail: ' + r.url().slice(0, 120) + ' ' + String(r.failure()?.errorText || '')));
  const t0 = Date.now();
  await page.goto(BASE, { waitUntil: 'domcontentloaded', timeout: 60000 });
  // 切到接入链路（hash 路由）
  await page.evaluate(() => { window.location.hash = '#/pipeline'; });
  // 就绪判据：表格出现且行数 > 0（骨架/空态都不算）
  try {
    await page.waitForFunction(() => {
      const rows = document.querySelectorAll('.ant-table-tbody tr.ant-table-row');
      return rows.length > 0;
    }, { timeout: 45000 });
  } catch (e) {
    const diag = await page.evaluate(() => ({
      hash: location.hash,
      bodyText: (document.body.innerText || '').replace(/\s+/g, ' ').slice(0, 600),
      tables: document.querySelectorAll('.ant-table').length,
      allRows: document.querySelectorAll('tr').length,
    }));
    console.log('DIAG', JSON.stringify(diag, null, 2));
    console.log('ERRORS', JSON.stringify(errors.slice(0, 10), null, 2));
    await page.screenshot({ path: 'pipeline-fail.png', fullPage: false });
    throw e;
  }
  const readyMs = Date.now() - t0;

  const stats = await page.evaluate(() => {
    const rows = Array.from(document.querySelectorAll('.ant-table-tbody tr.ant-table-row'));
    const texts = rows.map((r) => r.innerText || '');
    const noMatch = texts.filter((t) => t.includes('未匹配来源')).length;
    const zero = texts.filter((t) => /(^|\s)0 项(\s|$)/.test(t)).length;
    const sample = rows.slice(0, 3).map((r) => (r.innerText || '').replace(/\s+/g, ' ').slice(0, 120));
    return { rowCount: rows.length, noMatch, zero, sample };
  });

  console.log(JSON.stringify({ readyMs, ...stats }, null, 2));
  const verdict = stats.noMatch === 0 && stats.rowCount > 0;
  console.log(verdict ? 'PASS 未匹配来源为 0' : 'FAIL 仍有未匹配来源或零行');
  process.exit(verdict ? 0 : 1);
} finally {
  await browser.close();
}
