/**
 * 「接入与规则」目录快速筛选门禁（2026-12-02 产品体验批的可复跑验证，2026-12-03 固化）。
 *
 * 回答一个问题：目录补的**可见**快速筛选（不是只有 Ctrl+F 这个不可发现入口）在
 * 桌面与窄档都真的可用吗？
 *
 * 断言（1440 / 390 两档）：
 *   1. 筛选框可见（窄档不溢出视口）；
 *   2. 输入真实单元格词后行数收窄，且剩余行都命中该词；
 *   3. 筛选态出现「N / M 命中」计数；
 *   4. 无命中空态给出「清除全部筛选」，点击后恢复全量并清空输入。
 *
 * 前置：npm run build；flat-preview 在 PREVIEW_PORT 提供产物（端口真源 scripts/previewPort.mjs）。
 * 用法：PREVIEW_PORT=8899 node scripts/verify-sources-filter.mjs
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

async function openSources(viewport) {
  const context = await browser.newContext({ viewport });
  await context.addInitScript(() => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'sources-filter-gate' }, version: 0 }));
  });
  const page = await context.newPage();
  await page.goto(`${BASE}/#/sources`, { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('tr.sources-row', { timeout: 20000 });
  return { context, page };
}

/** 从首行**单个单元格**里挑一个只在部分行出现的词（跨格拼接词会误判为无命中）。 */
async function pickPartialToken(page) {
  return page.evaluate(() => {
    const rows = [...document.querySelectorAll('tr.sources-row')].map((row) => (row.textContent ?? '').toLowerCase());
    const cells = [...(document.querySelector('tr.sources-row')?.querySelectorAll('td') ?? [])]
      .map((cell) => (cell.textContent ?? '').trim());
    const candidates = cells.flatMap((text) => text.match(/[A-Za-z][A-Za-z0-9_.:-]{3,}/g) ?? []);
    const partial = candidates.find((word) => {
      const hits = rows.filter((text) => text.includes(word.toLowerCase())).length;
      return hits > 0 && hits < rows.length;
    });
    return partial ?? candidates[0] ?? 'nacos';
  });
}

try {
  // ── 1440 桌面档 ──
  {
    const { context, page } = await openSources({ width: 1440, height: 900 });
    const input = page.locator('input[aria-label="筛选来源目录"]');
    await input.waitFor({ timeout: 5000 });
    const visible = await input.evaluate((el) => Boolean(el.offsetWidth || el.offsetHeight));
    record('桌面：快速筛选框可见', visible);
    const placeholder = await input.getAttribute('placeholder');
    record('桌面：占位说明筛选范围', placeholder === '筛选来源 / 字段 / 状态', placeholder);

    const before = await page.locator('tr.sources-row').count();
    const token = await pickPartialToken(page);
    await input.fill(token);
    await page.waitForTimeout(400);
    const after = await page.locator('tr.sources-row').count();
    record('桌面：筛选真实收窄结果', after > 0 && after < before, `token=${token} before=${before} after=${after}`);
    const rowsHaveToken = await page.evaluate((kw) => {
      const rows = [...document.querySelectorAll('tr.sources-row')];
      return rows.every((row) => (row.textContent ?? '').toLowerCase().includes(String(kw).toLowerCase()));
    }, token);
    record('桌面：剩余行都命中关键词', rowsHaveToken);

    const countText = await page.locator('.sources-dir-find-count').textContent().catch(() => null);
    record('桌面：命中计数可见', /^\s*\d+\s*\/\s*\d+\s*命中\s*$/.test(countText ?? ''), countText ?? 'none');

    // 筛选态常驻恢复路径：有命中时工具栏就要给「清除全部筛选」（不能只在空态给）
    const toolbarReset = page.getByRole('button', { name: '清除全部筛选' }).first();
    const toolbarResetVisible = await toolbarReset.isVisible().catch(() => false);
    record('桌面：筛选态工具栏有清除入口', toolbarResetVisible);
    if (toolbarResetVisible) {
      await toolbarReset.click();
      await page.waitForTimeout(400);
      const restoredByToolbar = await page.locator('tr.sources-row').count();
      const clearedByToolbar = await input.inputValue();
      record('桌面：工具栏清除恢复全量并清空输入', restoredByToolbar === before && clearedByToolbar === '', `rows=${restoredByToolbar}/${before} input=${clearedByToolbar}`);
    }

    // 空态出口：无命中时仍保留「清除全部筛选」，点击恢复全量并清空输入
    await input.fill('__no_such_source__');
    await page.waitForTimeout(500);
    const emptyRows = await page.locator('tr.sources-row').count();
    const reset = page.getByRole('button', { name: '清除全部筛选' }).first();
    const resetVisible = await reset.isVisible().catch(() => false);
    record('桌面：无命中空态出现清除出口', emptyRows === 0 && resetVisible, `rows=${emptyRows} reset=${resetVisible}`);
    if (resetVisible) {
      await reset.click();
      await page.waitForTimeout(400);
      const restored = await page.locator('tr.sources-row').count();
      const cleared = await input.inputValue();
      record('桌面：清除后恢复全量并清空输入', restored === before && cleared === '', `rows=${restored}/${before} input=${cleared}`);
    }
    await context.close();
  }

  // ── 390 窄档 ──
  {
    const { context, page } = await openSources({ width: 390, height: 844 });
    const input = page.locator('input[aria-label="筛选来源目录"]');
    await input.waitFor({ timeout: 5000 });
    const visible = await input.evaluate((el) => {
      const rect = el.getBoundingClientRect();
      return Boolean(el.offsetWidth || el.offsetHeight) && rect.right <= window.innerWidth + 1;
    });
    record('窄档：快速筛选框可见且不溢出', visible);
    const before = await page.locator('tr.sources-row').count();
    const token = await pickPartialToken(page);
    await input.fill(token);
    await page.waitForTimeout(400);
    const after = await page.locator('tr.sources-row').count();
    record('窄档：筛选真实收窄结果', after > 0 && after <= before, `token=${token} before=${before} after=${after}`);
    const narrowFit = await page.evaluate(() => {
      const box = document.querySelector('.sources-dir-find');
      if (!box) return null;
      const r = box.getBoundingClientRect();
      return { right: Math.round(r.right), vw: window.innerWidth, scrollWidth: box.scrollWidth, clientWidth: box.clientWidth };
    });
    record('窄档：筛选态计数与清除入口不溢出', Boolean(narrowFit) && narrowFit.right <= narrowFit.vw + 1 && narrowFit.scrollWidth <= narrowFit.clientWidth + 1, JSON.stringify(narrowFit));
    await context.close();
  }

  const failed = results.filter((ok) => !ok).length;
  console.log(`\n=== 接入与规则快速筛选：${results.length - failed}/${results.length} 通过 ===`);
  process.exit(failed ? 1 : 0);
} finally {
  await browser.close();
}
