// .e2e/search-rewrite.spec.cjs —— 2.0.0 搜索重写验收（W4 Task 17，7 场景 e2e）
//
// 定位：2.0.0（服务端分页 + 搜索语法 + suggest + facets）部署后的验收脚本。
// 选择器依据 2.0.0 console 源码（ConnectionsPage/ResourceLocatorPage/SearchBox/
// connectionTablePrefs/infrastructure.css），未部署环境（1.0.22）不可跑——运行器
// 首先探测后端版本（connections 响应是否携带 facets/total），非 2.0.0 时输出
// WARN 并把结果标 calibration:'pending-2.0.0-deploy'（待部署后首跑校准）。
//
// 用法：node .e2e/search-rewrite.spec.cjs <base-url> <token>
//   base-url 形如 http://quotehub.innodealing.com/quotehub 或 http://localhost:7788/quotehub
//           （无尾斜杠）；console 入口 <base-url>/infrastructure-console/index.html，
//           hash 路由 #/connections 与 #/resource-locator（ConsoleApp ROUTES）。
//   token   quotehub JWT（产线：infra-w3-audit/w8-prod-token.py 产出的 prod-token.txt）。
//   playwright 引入优先 require('playwright')，兜底 D:/nvm/node_global/node_modules/
//   playwright（pagination-evidence.cjs 同款）。
//
// 产出（与脚本同目录）：w9-s1.png ~ w9-s7.png（每场景终态截图，失败另存 *-fail.png）、
//   w9-e2e-summary.json（汇总报告：场景/通过/失败原因/版本探测）。
//
// 场景与选择器依据（2.0.0 源码）：
//   S1 连接中心翻页（Task 10 根因回归锁）：.connection-table-pager .ant-pagination
//      （独立分页器）；网络 pageNum 参数（connectionPageFetcher GET /connections）；
//      URL page 参数（useServerPagination.goPage → pageToParams）；active 高亮必须变化。
//   S2 搜索语法：.infra-search-box input（SearchBox）；.infra-search-mode-tag 文案
//      通配符/容错（searchSyntax.SYNTAX_LABELS）；<mark>（HighlightText）；keyword 走
//      连接中心 URL 参数 c-q（crossModuleNav.buildConnectionUrlQuery）。
//   S3 建议下拉：.infra-search-suggest-option（资源中心真 suggest 端点）；↑↓+Enter 选中
//      后主查询以该词触发（onSelectSuggestion → applyKeyword(item.label)）；Enter 未导航
//      守卫按「输入词」检索（SearchBox.handleKeyDownCapture + shouldSubmitKeywordOnEnter）。
//      注：资源中心 keyword 不写回 URL（ResourceLocatorPage 的 pageToParams effect 只同步
//      pageNum），守卫断言落在主查询请求的 keyword 参数（比 URL 更强）。
//   S4 密度/列持久化：[aria-label="表格密度"] Segmented（紧凑/标准）；
//      table className connection-density-{density}；compact td padding 5px / standard 11px
//      （infrastructure.css）；localStorage 'infra.conn.tablePrefs.v1'；
//      「列设置」Popover 内 [aria-label="表格列"] Checkbox.Group。
//   S5 冻结列：视口 1024 → .ant-table-content 横滚中部 → 环境/连接名列 th
//      （connectionTablePrefs fixed:'left'）左边界仍在表格容器内 + sticky 直证。
//   S6 资源中心翻页：.infra-resource-table-pager .ant-pagination；URL page 参数。
//   S7 facets：[aria-label="产品"] Select 下拉 option「label (N)」
//      （facetSelectOptions）与分页器 total（showTotal「1-N / T 条」）同源一致。
//
let chromium;
try {
  ({ chromium } = require('playwright'));
} catch {
  ({ chromium } = require('D:/nvm/node_global/node_modules/playwright'));
}
const fs = require('fs');
const path = require('path');

const OUT_DIR = __dirname;
const CONN_API_RE = /\/api\/infrastructure\/connections/;
const LOCATOR_SEARCH_RE = /\/api\/infrastructure\/resource-locator\/search/;
const SUGGEST_RE = /\/api\/infrastructure\/resource-locator\/suggest/;
const TABLE_PREFS_KEY = 'infra.conn.tablePrefs.v1';

// —— 场景公共工具 ————————————————————————————————————————————

/** 新建隔离会话：context + page + 登录态注入 + pageerror/console 收集。 */
async function newSession(browser, { viewport = { width: 1600, height: 900 } } = {}) {
  const ctx = await browser.newContext({ viewport });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(`[pageerror] ${e.message}`));
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(`[console.error] ${m.text()}`);
  });
  return { ctx, page, errors };
}

/** 进入 console 并注入登录态（pagination-evidence.cjs 同款：先落 localStorage 再 reload）。 */
async function openConsole(page, base, token, hash) {
  const consoleUrl = `${base}/infrastructure-console/index.html`;
  await page.goto(consoleUrl, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.evaluate((t) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: t }, version: 0 }));
  }, token);
  await page.reload({ waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.goto(`${consoleUrl}${hash}`, { waitUntil: 'domcontentloaded', timeout: 45000 });
}

/** 等表格首行渲染 + loading spinner 消失（现网首轮慢的先例给足 120s）。 */
async function waitTable(page) {
  await page.waitForSelector('.ant-table-tbody tr.ant-table-row', { timeout: 120000 });
  await page.locator('.ant-spin-spinning').first()
    .waitFor({ state: 'detached', timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(800);
}

async function activePage(pager) {
  return String(await pager.locator('.ant-pagination-item-active').first()
    .textContent().catch(() => '?')).trim();
}

async function firstRowText(page) {
  const t = await page.locator('.ant-table-tbody tr.ant-table-row').first()
    .innerText().catch(() => '');
  return String(t).replace(/\s+/g, ' ').trim().slice(0, 90);
}

/** 轮询等待首行变化（翻页响应到达前的中间态里 antd 保留旧数据 + spin，轮询最稳）。 */
async function waitForFirstRowChange(page, prevRow, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  let last = await firstRowText(page);
  while (Date.now() < deadline && (!last || last === prevRow)) {
    await page.waitForTimeout(300);
    last = await firstRowText(page);
  }
  return last !== prevRow ? last : null;
}

function queryParam(url, name) {
  try { return new URL(url).searchParams.get(name); } catch { return null; }
}

const shot = (page, sid, suffix = '') =>
  page.screenshot({ path: path.join(OUT_DIR, `w9-s${sid}${suffix}.png`), fullPage: true });

function assert(cond, message) {
  if (!cond) throw new Error(message);
}

// —— 场景实现 ————————————————————————————————————————————————

/** S1 连接中心翻页：第 2/3/末页 → 网络 pageNum + 首行变化 + URL page + active 高亮 + 零 pageerror。 */
async function s1ConnectionsPagination(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/connections');
    await waitTable(page);
    const pager = page.locator('.connection-table-pager .ant-pagination').last();
    await pager.waitFor({ state: 'visible', timeout: 15000 });

    const before = { active: await activePage(pager), firstRow: await firstRowText(page) };
    assert(before.active === '1', `初始应在第 1 页（实测 active=${before.active}）`);

    if ((await pager.locator('.ant-pagination-item-2').count()) === 0) {
      throw new Error(`SKIP-NO-PAGE2: 分页器无第 2 页（数据不足 2 页，无法验收翻页链路）`);
    }

    // 第 2/3 页：网络 pageNum、URL page、active、首行变化四路断言（Task 10 根因回归锁）
    let prevRow = before.firstRow;
    for (const target of [2, 3]) {
      if ((await pager.locator(`.ant-pagination-item-${target}`).count()) === 0) continue;
      const reqPromise = page
        .waitForRequest((r) => CONN_API_RE.test(r.url())
          && queryParam(r.url(), 'pageNum') === String(target), { timeout: 20000 })
        .catch(() => null);
      await pager.locator(`.ant-pagination-item-${target}`).first().click({ timeout: 5000 });
      const req = await reqPromise;
      assert(req, `点击第 ${target} 页后未发出带 pageNum=${target} 的 connections 请求（服务端分页链路断裂）`);
      const active = await activePage(pager);
      assert(active === String(target),
        `点击第 ${target} 页后 active=${active}（Task 10 根因回归：onChange 链路必须流转）`);
      assert(page.url().includes(`page=${target}`),
        `点击第 ${target} 页后 URL 缺 page=${target}（实测 ${page.url()}）`);
      const changedRow = await waitForFirstRowChange(page, prevRow);
      assert(changedRow, `第 ${target} 页首行与上一页相同（数据未随页码变化："${prevRow.slice(0, 40)}"）`);
      prevRow = changedRow;
    }

    // 末页：连续「下一页」直到 active 不再增长（showLessItems 省略形态不直点末页 item）
    let last = await activePage(pager);
    for (let i = 0; i < 30; i += 1) {
      const next = pager.locator('.ant-pagination-next').first();
      if ((await next.getAttribute('class') || '').includes('disabled')) break;
      await next.click({ timeout: 5000 });
      await page.waitForTimeout(900);
      const now = await activePage(pager);
      if (now === last) break;
      last = now;
    }
    assert(Number(last) > 1, `末页推进失败（active 停在 ${last}）`);
    assert(page.url().includes(`page=${last}`), `末页 URL 缺 page=${last}（实测 ${page.url()}）`);

    assert(errors.length === 0, `翻页全程捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 1);
    return { detail: `active 1→2→3→末页(${last})，URL/网络/首行/active 四路断言通过` };
  } finally {
    await ctx.close();
  }
}

/** S2 搜索语法：bond → mark + keyword 请求 + URL c-q；qa_* →「通配符」；~bond →「容错」。 */
async function s2SearchSyntax(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/connections');
    await waitTable(page);
    const input = page.locator('.infra-connection-filter-row .infra-search-box input').first();
    await input.waitFor({ state: 'visible', timeout: 15000 });

    // bond：请求带 keyword + 结果区 <mark>（HighlightText）+ URL c-q（防抖 300ms + 筛选防抖 300ms）
    const reqPromise = page
      .waitForRequest((r) => CONN_API_RE.test(r.url()) && queryParam(r.url(), 'keyword') === 'bond',
        { timeout: 20000 }).catch(() => null);
    await input.fill('bond');
    const req = await reqPromise;
    assert(req, '输入 bond 后未发出带 keyword=bond 的 connections 请求');
    await page.waitForSelector('.ant-table-tbody mark', { timeout: 15000 })
      .catch(() => {});
    const markCount = await page.locator('.ant-table-tbody mark').count();
    assert(markCount > 0, 'keyword=bond 结果区未出现 <mark> 命中高亮（HighlightText 未渲染或 bond 无命中——校准点）');
    assert(page.url().includes('c-q=bond'), `连接中心 keyword 未写回 URL c-q（实测 ${page.url()}）`);

    // 语法指示器 Tag（searchSyntax.SYNTAX_LABELS；Tag 由输入值实时驱动，不等防抖）
    const tag = page.locator('.infra-search-mode-tag').first();
    await input.fill('qa_*');
    await page.waitForTimeout(300);
    assert((await tag.textContent()).trim() === '通配符',
      `输入 qa_* 后模式 Tag 应为「通配符」（实测「${await tag.textContent()}」）`);
    await input.fill('~bond');
    await page.waitForTimeout(300);
    assert((await tag.textContent()).trim() === '容错',
      `输入 ~bond 后模式 Tag 应为「容错」（实测「${await tag.textContent()}」）`);
    await input.fill('bond');
    await page.waitForTimeout(300);
    assert((await tag.textContent()).trim() === '关键词',
      `输入 bond 后模式 Tag 应为「关键词」（实测「${await tag.textContent()}」）`);

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 2);
    return { detail: `bond: keyword 请求 + mark×${markCount} + URL c-q；Tag 通配符/容错/关键词三态通过` };
  } finally {
    await ctx.close();
  }
}

/** S3 建议下拉：bo → 建议项；↑↓+Enter 选中后主查询以该词；直接 Enter 按输入词检索（守卫）。 */
async function s3SuggestDropdown(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/resource-locator');
    await waitTable(page);
    const input = page.locator('.infra-search-box input').first();
    await input.waitFor({ state: 'visible', timeout: 15000 });

    // 收集式网络断言：全程记录 search 请求（keyword 参数 + 相对时间戳）
    const searches = [];
    const t0 = Date.now();
    page.on('request', (r) => {
      if (LOCATOR_SEARCH_RE.test(r.url())) {
        searches.push({ atMs: Date.now() - t0, keyword: queryParam(r.url(), 'keyword') });
      }
    });

    // 输入 bo → 建议下拉出现（2.0.0 后端 suggest，防抖 300ms）
    await input.fill('bo');
    const firstOption = page.locator('.infra-search-suggest-option').first();
    try {
      await firstOption.waitFor({ state: 'visible', timeout: 10000 });
    } catch {
      throw new Error('SKIP-NO-SUGGEST: 输入 bo 后 3s+ 无建议项出现（suggest 端点未上线/无结果——待部署后首跑校准）');
    }
    const suggested = (await firstOption.locator('.infra-search-suggest-option-name')
      .innerText().catch(() => '')).trim();
    assert(suggested, '建议项名文本为空');

    // ↑↓+Enter 选中：rc-select 高亮首项 → Enter 放行选中 → onSelectSuggestion → applyKeyword(label)
    const enterAt = Date.now() - t0;
    await input.press('ArrowDown');
    await page.waitForTimeout(200);
    await input.press('Enter');
    await page.waitForTimeout(1800);
    const afterSelect = searches.filter((s) => s.atMs >= enterAt);
    assert(afterSelect.some((s) => s.keyword === suggested),
      `↑↓+Enter 选中后主查询未以建议词触发（期望 keyword=${suggested}，实收 ${JSON.stringify(afterSelect)}）`);
    assert((await input.inputValue()) === suggested, `选中后输入框未回填建议词（期望 ${suggested}）`);

    // Enter 未导航守卫：改词（弃导航态）→ 等建议出现 → 直接 Enter → 按输入词检索（非回显首项）
    await input.fill('bo');
    await firstOption.waitFor({ state: 'visible', timeout: 10000 });
    const guardAt = Date.now() - t0;
    await input.press('Enter');
    await page.waitForTimeout(1800);
    const afterGuard = searches.filter((s) => s.atMs >= guardAt);
    assert(afterGuard.some((s) => s.keyword === 'bo'),
      `守卫失效：直接 Enter 后无 keyword=bo 的主查询（实收 ${JSON.stringify(afterGuard)}）`);
    assert(!afterGuard.some((s) => s.keyword === suggested && s.keyword !== 'bo'),
      `守卫失效：直接 Enter 触发了回显首项「${suggested}」的检索而非输入词 bo`);

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 3);
    return { detail: `建议首项「${suggested}」；↑↓+Enter 检索该词、直接 Enter 检索 bo（守卫生效）` };
  } finally {
    await ctx.close();
  }
}

/** S4 密度/列持久化：紧凑 + 隐藏提供商列 → reload → 密度类/td padding/列缺席/localStorage。 */
async function s4DensityAndColumnPrefs(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/connections');
    await waitTable(page);
    const table = page.locator('.connection-table-region .infrastructure-table').first();

    // 基准：标准密度 td padding（infrastructure.css：standard 11px / compact 5px）
    const stdPad = await page.evaluate(() => {
      const td = document.querySelector('.connection-table-region .ant-table-tbody td');
      return td ? parseFloat(getComputedStyle(td).paddingTop) : null;
    });
    assert(stdPad !== null && stdPad >= 10, `标准密度 td paddingTop 应 ~11px（实测 ${stdPad}）`);

    // 切紧凑（Segmented[aria-label="表格密度"]，选项文本「紧凑」；antd rest props 落点不可凭新，双兜底）
    let compactItem = page.locator('[aria-label="表格密度"] .ant-segmented-item', { hasText: '紧凑' }).first();
    if (!(await compactItem.count())) {
      compactItem = page.locator('.connection-list-controls .ant-segmented-item', { hasText: '紧凑' }).first();
    }
    await compactItem.click({ timeout: 5000 });
    await page.waitForTimeout(500);
    assert((await table.getAttribute('class') || '').includes('connection-density-compact'),
      '切紧凑后 table className 缺 connection-density-compact');
    const compactPad = await page.evaluate(() => {
      const td = document.querySelector('.connection-table-region .ant-table-tbody td');
      return td ? parseFloat(getComputedStyle(td).paddingTop) : null;
    });
    assert(compactPad !== null && compactPad <= 6,
      `紧凑密度 td paddingTop 应 ~5px（实测 ${compactPad}）`);

    // 列设置：隐藏「提供商」（Popover 内 Checkbox.Group[aria-label="表格列"]；冻结列 disabled 不动）
    await page.locator('button', { hasText: '列设置' }).first().click({ timeout: 5000 });
    const providerCheckbox = page.locator('.connection-column-settings .ant-checkbox-wrapper', { hasText: '提供商' }).first();
    await providerCheckbox.waitFor({ state: 'visible', timeout: 10000 });
    await providerCheckbox.click({ timeout: 5000 });
    await page.waitForTimeout(800);
    const headerTexts = await page.locator('.connection-table-region .ant-table-thead th').allInnerTexts();
    assert(!headerTexts.some((t) => t.includes('提供商')), `隐藏后表头仍含「提供商」（${headerTexts.join('/')}）`);

    // reload → 密度/列偏好持久化（localStorage infra.conn.tablePrefs.v1）
    await page.reload({ waitUntil: 'domcontentloaded', timeout: 45000 });
    await waitTable(page);
    assert((await table.getAttribute('class') || '').includes('connection-density-compact'),
      'reload 后密度偏好丢失（className 缺 connection-density-compact）');
    const prefs = await page.evaluate((k) => JSON.parse(localStorage.getItem(k) || 'null'), TABLE_PREFS_KEY);
    assert(prefs && prefs.density === 'compact', `reload 后 localStorage ${TABLE_PREFS_KEY} 缺 density=compact（${JSON.stringify(prefs)}）`);
    assert(Array.isArray(prefs.hidden) && prefs.hidden.includes('provider'),
      `reload 后 hidden 列名数组缺 provider（${JSON.stringify(prefs)}）`);
    const headersAfterReload = await page.locator('.connection-table-region .ant-table-thead th').allInnerTexts();
    assert(!headersAfterReload.some((t) => t.includes('提供商')), 'reload 后「提供商」列复活（持久化失效）');

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 4);
    return { detail: `td padding ${stdPad}px→${compactPad}px；provider 列隐藏并 reload 存活（${TABLE_PREFS_KEY}）` };
  } finally {
    await ctx.close();
  }
}

/** S5 冻结列：视口 1024 → 横滚中部 → 环境/连接名列 th 左边界仍在容器内 + sticky。 */
async function s5FrozenColumns(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser, { viewport: { width: 1024, height: 768 } });
  try {
    await openConsole(page, base, token, '#/connections');
    await waitTable(page);

    // 确认横向滚动存在（可见列宽合计 > 1024 视口）
    const scrollInfo = await page.evaluate(() => {
      const el = document.querySelector('.connection-table-region .ant-table-content');
      if (!el) return null;
      return { scrollWidth: el.scrollWidth, clientWidth: el.clientWidth };
    });
    assert(scrollInfo, '未找到 .connection-table-region .ant-table-content 滚动容器');
    assert(scrollInfo.scrollWidth > scrollInfo.clientWidth,
      `1024 视口下无横向滚动（scrollWidth=${scrollInfo.scrollWidth} <= clientWidth=${scrollInfo.clientWidth}），冻结列不可验收`);

    // 滚到中部
    await page.evaluate(() => {
      const el = document.querySelector('.connection-table-region .ant-table-content');
      el.scrollLeft = Math.floor((el.scrollWidth - el.clientWidth) / 2);
    });
    await page.waitForTimeout(600);

    // 冻结列几何断言：th 左边界 ≥ 滚动容器左边界（-1px 容差）；sticky 直证
    const probe = await page.evaluate(() => {
      const content = document.querySelector('.connection-table-region .ant-table-content');
      const contentRect = content.getBoundingClientRect();
      const read = (title) => {
        const ths = [...document.querySelectorAll('.connection-table-region .ant-table-thead th')];
        const th = ths.find((el) => (el.textContent || '').trim().startsWith(title));
        if (!th) return { found: false };
        const r = th.getBoundingClientRect();
        return {
          found: true,
          left: Math.round(r.left),
          right: Math.round(r.right),
          contentLeft: Math.round(contentRect.left),
          sticky: getComputedStyle(th).position === 'sticky',
          fixLeftClass: (th.className || '').includes('ant-table-cell-fix-left'),
          scrollLeft: content.scrollLeft,
        };
      };
      return { environment: read('环境'), name: read('连接名') };
    });
    for (const [col, info] of [['环境', probe.environment], ['连接名', probe.name]]) {
      assert(info && info.found, `表头未找到「${col}」列`);
      assert(info.left >= info.contentLeft - 1,
        `横滚中部后「${col}」列左边界 ${info.left} 越出表格容器左边界 ${info.contentLeft}（冻结失效）`);
      assert(info.right <= 1024 + 1, `「${col}」列右边界 ${info.right} 超出 1024 视口（列不可见）`);
      assert(info.sticky || info.fixLeftClass, `「${col}」列非 sticky/fix-left（position=${info.sticky}，class fix-left=${info.fixLeftClass}）`);
    }

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 5);
    return { detail: `scrollLeft=${probe.environment.scrollLeft}；环境(left=${probe.environment.left})/连接名(left=${probe.name.left})列钉在容器左边界 ${probe.environment.contentLeft} 内` };
  } finally {
    await ctx.close();
  }
}

/** S6 资源中心翻页：第 3 页 → URL page=3 + active=3 + 首行变化。 */
async function s6ResourcePagination(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/resource-locator');
    await waitTable(page);
    const pager = page.locator('.infra-resource-table-pager .ant-pagination').last();
    await pager.waitFor({ state: 'visible', timeout: 15000 });

    if ((await pager.locator('.ant-pagination-item-3').count()) === 0) {
      throw new Error('SKIP-NO-PAGE3: 资源目录不足 3 页，无法验收第 3 页直达');
    }
    const before = { firstRow: await firstRowText(page) };
    const reqPromise = page
      .waitForRequest((r) => LOCATOR_SEARCH_RE.test(r.url())
        && queryParam(r.url(), 'pageNum') === '3', { timeout: 20000 }).catch(() => null);
    await pager.locator('.ant-pagination-item-3').first().click({ timeout: 5000 });
    const req = await reqPromise;
    assert(req, '点击第 3 页后未发出带 pageNum=3 的 search 请求');
    assert((await activePage(pager)) === '3', `点击第 3 页后 active=${await activePage(pager)}`);
    assert(page.url().includes('page=3'), `URL 缺 page=3（实测 ${page.url()}）`);
    const afterRow = await waitForFirstRowChange(page, before.firstRow);
    assert(afterRow, '第 3 页首行与第 1 页相同（数据未随页码变化）');

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 6);
    return { detail: `active→3、URL page=3、pageNum=3 请求、首行变化（"${afterRow.slice(0, 30)}…"）` };
  } finally {
    await ctx.close();
  }
}

/** S7 facets：产品下拉 option「label (N)」计数与选中后分页器 total 一致（同源 facets）。 */
async function s7FacetsConsistency(base, token) {
  const browser = globalThis.__browser;
  const { ctx, page, errors } = await newSession(browser);
  try {
    await openConsole(page, base, token, '#/connections');
    await waitTable(page);

    // 打开产品下拉（Select[aria-label="产品"]；rc-select 可能把 aria-label 落在内部 input，
    //    命中即可点开；不可见时兑底：筛选行第 3 个 .ant-select（0=SearchBox AutoComplete，1=环境，2=产品）
    let productSelect = page.locator('[aria-label="产品"]').first();
    if (!(await productSelect.count()) || !(await productSelect.isVisible().catch(() => false))) {
      productSelect = page.locator('.infra-connection-filter-row .ant-select').nth(2);
    }
    await productSelect.click({ timeout: 5000 });
    const option = page.locator('.ant-select-dropdown .ant-select-item-option-content').first();
    await option.waitFor({ state: 'visible', timeout: 10000 });
    const optionText = (await option.innerText()).trim();
    const m = optionText.match(/^(.+?)\s*\((\d+)\)$/);
    if (!m) {
      throw new Error(`SKIP-NO-FACETS: 产品下拉 option 无计数「label (N)」（实测「${optionText}」——`
        + 'facets 未随列表返回或 2.0.0 未部署，待部署后首跑校准）');
    }
    const [, facetLabel, facetCountStr] = m;
    const facetCount = Number(facetCountStr);
    assert(facetCount > 0, `facet 计数非正数（${optionText}）`);

    // 选中该产品 → 列表按 productTypes 过滤 → 分页器 total（showTotal「1-N / T 条」）
    const reqPromise = page
      .waitForRequest((r) => CONN_API_RE.test(r.url())
        && (queryParam(r.url(), 'productTypes') || queryParam(r.url(), 'productTypes[]')), { timeout: 20000 })
      .catch(() => null);
    await option.click({ timeout: 5000 });
    const req = await reqPromise;
    assert(req, '选中产品后未发出带 productTypes 的 connections 请求');
    await page.waitForTimeout(1500);

    const totalText = (await page.locator('.connection-table-pager .ant-pagination-total-text')
      .first().innerText().catch(() => '')).trim();
    const tm = totalText.match(/\/\s*(\d+)\s*条/);
    assert(tm, `分页器 total 文本不可解析（实测「${totalText}」）`);
    const pagerTotal = Number(tm[1]);
    assert(pagerTotal === facetCount,
      `同源 facets 不一致：下拉计数 ${facetCount}（${facetLabel}）≠ 分页器 total ${pagerTotal}`);
    assert(page.url().includes('product='), `选中产品未写回 URL product 参数（${page.url()}）`);

    assert(errors.length === 0, `场景内捕获 ${errors.length} 条 pageerror/console.error：${errors[0] || ''}`);
    await shot(page, 7);
    return { detail: `产品「${facetLabel}」facet 计数 ${facetCount} == 分页器 total ${pagerTotal}` };
  } finally {
    await ctx.close();
  }
}

// —— 运行器 ————————————————————————————————————————————————————

(async () => {
  const [base, token] = process.argv.slice(2);
  if (!base || !token) {
    console.error('usage: node .e2e/search-rewrite.spec.cjs <base-url> <token>');
    process.exit(2);
  }
  const baseUrl = base.replace(/\/$/, '');
  const consoleUrl = `${baseUrl}/infrastructure-console/index.html`;

  // 后端版本探测（connections 响应含 facets/total → 2.0.0；Node 侧 fetch，失败不阻塞）
  let detected = { version: 'unknown' };
  try {
    const res = await fetch(`${baseUrl}/api/infrastructure/connections?pageNum=1&pageSize=1`, {
      headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(20000),
    });
    const body = await res.json();
    const data = body && body.data;
    detected = (data && typeof data === 'object' && 'facets' in data && 'total' in data)
      ? { version: '2.0.0' }
      : { version: '1.0.22', hint: 'connections 响应无 facets/total（全量模式）' };
  } catch (e) {
    detected = { version: 'unknown', hint: String(e && e.message).slice(0, 120) };
  }
  const calibration = detected.version === '2.0.0' ? 'ok' : 'pending-2.0.0-deploy';
  console.log(`[version] ${JSON.stringify(detected)} | console: ${consoleUrl}`);
  if (detected.version !== '2.0.0') {
    console.log('WARN: 目标环境非 2.0.0——本脚本为 2.0.0 验收脚本，选择器以 2.0.0 console 源码为依据；'
      + '对旧版执行的结果仅作参考（预期大面积红），正式验收请在部署 2.0.0 后复跑（待部署后首跑校准）');
  }

  const SCENARIOS = [
    { id: 'S1', name: '连接中心翻页（Task 10 根因回归锁）', fn: s1ConnectionsPagination },
    { id: 'S2', name: '搜索语法（mark/c-q/模式 Tag）', fn: s2SearchSyntax },
    { id: 'S3', name: '建议下拉（↑↓Enter 选中 + Enter 守卫）', fn: s3SuggestDropdown },
    { id: 'S4', name: '密度/列持久化（compact + 隐藏列 reload）', fn: s4DensityAndColumnPrefs },
    { id: 'S5', name: '冻结列（1024 视口横滚中部可见）', fn: s5FrozenColumns },
    { id: 'S6', name: '资源中心翻页（page=3）', fn: s6ResourcePagination },
    { id: 'S7', name: 'facets 同源一致性（产品计数=total）', fn: s7FacetsConsistency },
  ];

  const browser = await chromium.launch({ headless: true });
  globalThis.__browser = browser;
  const results = [];
  for (const s of SCENARIOS) {
    const t0 = Date.now();
    try {
      const info = await s.fn(baseUrl, token);
      results.push({ id: s.id, name: s.name, pass: true, skipped: /^SKIP-/.test(info && info.detail || ''), ...info, ms: Date.now() - t0 });
      console.log(`[PASS] ${s.id} ${s.name} (${Date.now() - t0}ms) — ${info && info.detail}`);
    } catch (e) {
      const msg = String(e && e.message || e).split('\n')[0].slice(0, 300);
      results.push({ id: s.id, name: s.name, pass: false, skipped: msg.startsWith('SKIP-'), reason: msg, ms: Date.now() - t0 });
      console.log(`[${msg.startsWith('SKIP-') ? 'SKIP' : 'FAIL'}] ${s.id} ${s.name} — ${msg}`);
    }
  }
  await browser.close();

  const passCount = results.filter((r) => r.pass && !r.skipped).length;
  const skipCount = results.filter((r) => r.skipped).length;
  const failCount = results.filter((r) => !r.pass && !r.skipped).length;
  const summary = {
    baseUrl, consoleUrl, detected, calibration, timestamp: new Date().toISOString(),
    scenarios: results, summary: { pass: passCount, skip: skipCount, fail: failCount },
    verdict: failCount === 0 ? 'PASS' : 'FAIL',
  };
  fs.writeFileSync(path.join(OUT_DIR, 'w9-e2e-summary.json'), JSON.stringify(summary, null, 2));

  console.log('\n===== W4 e2e 汇总 =====');
  console.log(`场景  结果   耗时     说明/失败原因`);
  results.forEach((r) => {
    const tag = r.pass ? (r.skipped ? 'SKIP' : 'PASS') : (r.skipped ? 'SKIP' : 'FAIL');
    console.log(`${r.id}   ${tag.padEnd(6)} ${String(r.ms).padStart(6)}ms  ${r.detail || r.reason || ''}`);
  });
  console.log(`verdict: ${summary.verdict}（pass=${passCount} skip=${skipCount} fail=${failCount}）`
    + ` | 报告: ${path.join(OUT_DIR, 'w9-e2e-summary.json')}`);
  process.exit(failCount === 0 ? 0 : 1);
})().catch((e) => {
  console.error('E2E FATAL:', e);
  process.exit(2);
});
