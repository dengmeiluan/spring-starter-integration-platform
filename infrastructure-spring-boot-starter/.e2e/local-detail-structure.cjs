// .e2e/local-detail-structure.cjs —— 资源详情结构 Tab 取证（发版后体验验证）
// 用法：node .e2e/local-detail-structure.cjs <base> <token>
const { chromium } = require('playwright');

(async () => {
  const [base, token] = process.argv.slice(2);
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 900 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.addInitScript((t) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({
      state: { token: t, sessionExpired: false }, version: 0,
    }));
  }, token);

  // 资源中心搜 bond_basicinfo → 点第一行「查看定位」
  await page.goto(`${base}/infrastructure-console/index.html#/resource-locator`, { waitUntil: 'networkidle' });
  await page.waitForTimeout(2000);
  const input = page.locator('.infra-search-box input').first();
  await input.fill('bond_basicinfo');
  await page.waitForTimeout(1800);
  const firstRow = page.locator('.infra-resource-table tbody tr').first();
  // 详情入口优先「查看定位」文本，兑底行点击
  const viewBtn = page.getByText('查看定位').first();
  if (await viewBtn.count()) {
    await viewBtn.click({ timeout: 8000 });
  } else {
    await firstRow.click({ timeout: 8000 });
  }
  await page.waitForTimeout(3000);
  // 切到「表结构」Tab 抓字段/DDL 证据
  const structTab = page.getByRole('tab', { name: '表结构' }).first();
  if (!await structTab.count()) {
    const alt = page.getByText('表结构', { exact: true }).first();
    if (await alt.count()) { await alt.click({ timeout: 5000 }).catch(() => {}); }
  } else {
    await structTab.click({ timeout: 5000 }).catch(() => {});
  }
  await page.waitForTimeout(2500);
  await page.screenshot({ path: '.e2e/local-detail-structure.png' });
  console.log('shot: resource detail (structure tab area)');

  // 结构相关文本探测
  const body = await page.locator('body').innerText().catch(() => '');
  for (const kw of ['结构', '字段', 'DDL', 'ddl', '列名', 'bond_basicinfo']) {
    console.log(`contains "${kw}": ${body.includes(kw)}`);
  }
  console.log('pageerrors:', errors.length ? errors.join(' | ') : 'NONE');
  await browser.close();
})();
