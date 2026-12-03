/**
 * 「筛选态常驻清除」跨页门禁（2026-12-03 固化）。
 *
 * 回答一个问题：筛选到有命中/无命中两种状态下，工具栏的「清除全部筛选」都在吗？
 * 点了真的把**全部**筛选清掉、而不是只清关键词吗？
 *
 * 断言：
 *   - MCP 密钥台账：无命中时工具栏清除可见；点击后输入清空，空态不再是「还没有密钥」；
 *   - MCP 工具目录：关键词无命中时空态有统一清除；点击后输入清空；
 *   - 配置中心：Data ID 搜索态工具栏清除可见；点击后输入清空；
 *   - 平台链接：搜索态工具栏清除可见；点击后输入清空；
 *   - 390 窄档：MCP 台账与平台链接页在清除钮可见时无横向溢出。
 *
 * 前置：npm run build；flat-preview 在 PREVIEW_PORT 提供产物（端口真源 scripts/previewPort.mjs）。
 * 用法：PREVIEW_PORT=8899 node scripts/verify-filter-reset.mjs
 */
import { previewPort } from './previewPort.mjs';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const BASE = `http://127.0.0.1:${previewPort()}`;
const browser = await chromium.launch({ headless: true });
const results = [];
const record = (name, ok, detail) => {
  results.push(ok);
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

async function open(route, viewport) {
  const context = await browser.newContext({ viewport });
  await context.addInitScript(() => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'filter-reset-gate' }, version: 0 }));
  });
  const page = await context.newPage();
  await page.goto(`${BASE}/#/${route}`, { waitUntil: 'domcontentloaded' });
  return { context, page };
}

try {
  // ── MCP 密钥台账：无命中 → 工具栏清除 → 恢复 ──
  {
    const { context, page } = await open('mcp?mcp-tab=keys', { width: 1440, height: 900 });
    const input = page.locator('input[aria-label="按名称、前缀或归属搜索密钥"]');
    await input.waitFor({ timeout: 20000 });
    await input.fill('__no_such_key__');
    await page.waitForTimeout(400);
    const reset = page.locator('.mcp-filter-row').getByRole('button', { name: '清除全部筛选' });
    record('MCP 密钥：无命中时工具栏清除可见', await reset.isVisible().catch(() => false));
    record('MCP 密钥：无命中说「没有符合当前条件」而不是「还没有密钥」', await page.getByText('没有符合当前条件').first().isVisible().catch(() => false));
    await reset.click();
    await page.waitForTimeout(400);
    record('MCP 密钥：点击后输入清空', (await input.inputValue()) === '');
    await context.close();
  }

  // ── MCP 工具目录：关键词无命中 → 空态统一清除 → 恢复 ──
  {
    const { context, page } = await open('mcp?mcp-tab=tools', { width: 1440, height: 900 });
    const input = page.locator('input[aria-label="按工具名或动作名过滤工具"]');
    await input.waitFor({ timeout: 20000 });
    await input.fill('__no_such_tool__');
    await page.waitForTimeout(400);
    const emptyReset = page.locator('.mcp-card').filter({ hasText: '工具清单' }).getByRole('button', { name: '清除全部筛选' }).last();
    record('MCP 工具：无命中空态有统一清除', await emptyReset.isVisible().catch(() => false));
    await emptyReset.click();
    await page.waitForTimeout(400);
    record('MCP 工具：点击后输入清空', (await input.inputValue()) === '');
    await context.close();
  }

  // ── 配置中心：搜索态工具栏清除 → 恢复 ──
  {
    const { context, page } = await open('config-center', { width: 1440, height: 900 });
    const input = page.locator('input[aria-label="搜索 Data ID（跨页检索，不含配置内容）"]');
    await input.waitFor({ timeout: 20000 });
    await input.fill('__no_such_dataid__');
    await page.waitForTimeout(500);
    const reset = page.locator('.config-center-readout-actions').getByRole('button', { name: '清除全部筛选' });
    record('配置中心：搜索态工具栏清除可见', await reset.isVisible().catch(() => false));
    await reset.click();
    await page.waitForTimeout(400);
    record('配置中心：点击后输入清空', (await input.inputValue()) === '');
    await context.close();
  }

  // ── 平台链接：搜索态工具栏清除 → 恢复 ──
  {
    const { context, page } = await open('platform-links', { width: 1440, height: 900 });
    const input = page.locator('input[placeholder="搜索平台 / 名称 / 环境 / 地址 / 账号"]');
    await input.waitFor({ timeout: 20000 });
    await input.fill('__no_such_link__');
    await page.waitForTimeout(500);
    const reset = page.locator('.page-masthead-aside').getByRole('button', { name: '清除全部筛选' });
    record('平台链接：搜索态工具栏清除可见', await reset.isVisible().catch(() => false));
    await reset.click();
    await page.waitForTimeout(400);
    record('平台链接：点击后输入清空', (await input.inputValue()) === '');
    await context.close();
  }

  // ── 390 窄档：清除钮可见时无横向溢出 ──
  for (const [route, label, fill] of [
    ['mcp?mcp-tab=keys', 'MCP 密钥', async (page) => {
      const input = page.locator('input[aria-label="按名称、前缀或归属搜索密钥"]');
      await input.waitFor({ timeout: 20000 });
      await input.fill('__probe__');
    }],
    ['platform-links', '平台链接', async (page) => {
      const input = page.locator('input[placeholder="搜索平台 / 名称 / 环境 / 地址 / 账号"]');
      await input.waitFor({ timeout: 20000 });
      await input.fill('__probe__');
    }],
  ]) {
    const { context, page } = await open(route, { width: 390, height: 844 });
    await fill(page);
    await page.waitForTimeout(500);
    const fit = await page.evaluate(() => ({
      docOverflow: document.documentElement.scrollWidth - window.innerWidth,
    }));
    record(`窄档 ${label}：无横向溢出`, fit.docOverflow <= 0, JSON.stringify(fit));
    if (label === '平台链接') {
      // 页头恒单行：新增钮必须留在视口内；次级清除入口在窄档隐藏（有逐维与空态出口）。
      const header = await page.evaluate(() => {
        const add = document.querySelector('.platform-links-add');
        return { addRight: add ? Math.round(add.getBoundingClientRect().right) : null, vw: window.innerWidth };
      });
      record('窄档 平台链接：新增钮在视口内', header.addRight !== null && header.addRight <= header.vw, JSON.stringify(header));
      const quietVisible = await page.locator('.platform-links-reset-quiet').isVisible().catch(() => false);
      record('窄档 平台链接：次级清除入口隐藏', !quietVisible);
    }
    await context.close();
  }

  const failed = results.filter((ok) => !ok).length;
  console.log(`\n=== 筛选态清除跨页门禁：${results.length - failed}/${results.length} 通过 ===`);
  process.exit(failed ? 1 : 0);
} finally {
  await browser.close();
}
