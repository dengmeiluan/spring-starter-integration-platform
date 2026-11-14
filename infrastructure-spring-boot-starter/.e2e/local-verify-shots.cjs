// .e2e/local-verify-shots.cjs —— 2.0.0 本地真实环境 UI 取证（连接中心 + 资源中心）
// 用法：node .e2e/local-verify-shots.cjs http://localhost:7788/quotehub <token>
// 产出：.e2e/local-verify-{conn,conn-page2,conn-search,locator,locator-search}.png
const { chromium } = require('playwright');

(async () => {
  const [base, token] = process.argv.slice(2);
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1600, height: 900 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(`[pageerror] ${e.message}`));
  await page.addInitScript((t) => {
    // zustand persist 格式（console store partialize 只存 token）
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({
      state: { token: t, sessionExpired: false },
      version: 0,
    }));
  }, token);

  const wait = (ms) => page.waitForTimeout(ms);

  // 1. 连接中心首屏（console 静态入口 + hash 路由，本地无宿主 SPA）
  await page.goto(`${base}/infrastructure-console/index.html#/connections`, { waitUntil: 'networkidle' });
  await wait(2500);
  await page.screenshot({ path: '.e2e/local-verify-conn.png', fullPage: false });
  console.log('shot: conn-first-screen');

  // 2. 翻页（第 2 页——URL page=2 + 分页器状态）
  const pager = page.locator('.connection-table-pager .ant-pagination-item-2').first();
  if (await pager.count()) {
    await pager.click({ timeout: 5000 }).catch(() => {});
    await wait(2000);
    await page.screenshot({ path: '.e2e/local-verify-conn-page2.png' });
    console.log('shot: conn-page2 url=', page.url());
  } else {
    console.log('pager item-2 absent (total<2 pages, expected for empty local data)');
  }

  // 3. 连接中心搜索框 + 工具栏结构
  const searchBox = await page.locator('.infra-search-box').count();
  const densitySeg = await page.locator('[aria-label="表格密度"]').count();
  const colSettings = await page.locator('[aria-label="表格列"]').count();
  console.log(`structure: searchBox=${searchBox} densitySeg=${densitySeg} colSettings=${colSettings}`);

  // 4. 资源中心首屏（58,710 组真实数据）
  await page.goto(`${base}/infrastructure-console/index.html#/resource-locator`, { waitUntil: 'networkidle' });
  await wait(3000);
  await page.screenshot({ path: '.e2e/local-verify-locator.png' });
  console.log('shot: locator-first-screen');

  // 5. 资源中心搜索（BM25 + 高亮）
  const input = page.locator('.infra-search-box input').first();
  if (await input.count()) {
    await input.fill('bond');
    await wait(1600); // 300ms 防抖 + 请求
    await page.screenshot({ path: '.e2e/local-verify-locator-search.png' });
    const marks = await page.locator('.infra-resource-table mark, .infrastructure-table mark').count();
    const totalText = await page.locator('.infra-resource-table-pager, .ant-pagination').first()
      .textContent().catch(() => '');
    console.log(`shot: locator-search marks=${marks} pager="${(totalText || '').trim().slice(0, 40)}"`);
  }

  console.log('pageerrors:', errors.length ? errors.join(' | ') : 'NONE');
  await browser.close();
})();
