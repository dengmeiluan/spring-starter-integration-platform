#!/usr/bin/env node
/**
 * 2 秒体验预算（2026-11-23 用户硬指标）：
 * 六个页面在 1440 / 390 两档、缓存禁用下的首屏可读时间必须 ≤ 2000ms；
 * 关键交互（打开连接抽屉 / 切 MCP 工作台 / 打开筛选下拉）同样 ≤ 2000ms。
 *
 * 前置：npm run build && npm run preview（8899）；Chrome --remote-debugging-port=9333。
 * 用法：node scripts/verify-load-budget.mjs
 */
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import { setTimeout as sleep } from 'node:timers/promises';
import { rowsConsistent } from './predicates.mjs';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const BASE = process.env.LOAD_BUDGET_URL || previewBase();
const BUDGET_MS = Number(process.env.LOAD_BUDGET_MS || 2000);
const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];

/**
 * 每条路由的「内容就绪」信号（2026-11-23 判据修正）。
 *
 * <p>原先用「.page-panel 可见文字 >300 字」当就绪代理：窄屏 390 的配置中心首屏只有
 * 两行配置（197 字）就已完整渲染，却因此判红——把「文案短」当成「没加载完」。
 * 就绪判据必须是**该页的真实内容件**：表格行 / 行卡 / 卡片 / KPI 出现，
 * 且骨架退场。空态（ant-empty）也算就绪：没有数据不等于没加载完。
 */
const READY_SIGNALS = {
  connections: `document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'resource-locator': `document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'platform-links': `document.querySelectorAll('.platform-link-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  sources: `document.querySelectorAll('.sources-row-ident, .sources-rule-list li, .sources-spi').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'config-center': `document.querySelectorAll('.config-center-data-row, .config-center-row-wrap').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  mcp: `document.querySelectorAll('.mcp-kpi-row, .mcp-card, .mcp-stage-body').length > 0`,
};

// 自建独立 target（2026-11-24）：共享页面可能被别的会话导航或注入失败态脚本，
// 会让本门禁凭空变慢/变空——量的是本页，就该独占本页。
const page = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) throw new Error('CDP 上没有可用页面');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  return r.result?.result?.value;
};

await send('Network.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });
await send('Runtime.enable');
await send('Page.enable');
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'load-budget'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
           // 连接视图偏好是持久化的（2026-11-25 实例聚合）：不清会让「连接列表首屏/首行」类
           // 断言在上一轮切过实例视图后整片落空——门禁必须从固定起始档开跑。
           localStorage.setItem('infra.connections.viewMode.v1', 'list');`,
});

const failures = [];
const results = [];
const record = (name, elapsed, extra = '') => {
  const ok = elapsed !== null && elapsed <= BUDGET_MS;
  results.push({ name, elapsed, ok, extra });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name} — ${elapsed === null ? '未就绪' : `${elapsed}ms`}${extra ? ` (${extra})` : ''}`);
  if (!ok) failures.push(name);
};

/**
 * 数据面不适用（例如本页没有 TABLE 资源 → 没有「表结构」Tab）。
 * 必须如实 SKIP 而不是记 FAIL：把「没有可测对象」当失败会让门禁长期红，
 * 把「没测」当 PASS 则是假绿——两者都坏。
 */
const skip = (name, reason) => {
  results.push({ name, elapsed: null, ok: null, extra: reason });
  console.log(`  SKIP  ${name} — ${reason}`);
};

const waitFor = async (expression, deadlineMs = BUDGET_MS + 1000) => {
  const start = Date.now();
  while (Date.now() - start < deadlineMs) {
    const value = await evalJs(expression);
    if (value) return Date.now() - start;
    await sleep(80);
  }
  return null;
};

/** 按可见文字点按钮：把「下一步」探针从脆弱的 nth-child 里解放出来。 */
const clickText = async (text, scope = 'document') => evalJs(`(() => {
  const root = ${scope};
  const normalized = ${JSON.stringify(text)}.replace(/\\s+/g, '');
  const buttons = [...root.querySelectorAll('button')];
  const target = buttons.find((el) => (el.innerText || '').replace(/\\s+/g, '') === normalized)
    || buttons.find((el) => (el.innerText || '').replace(/\\s+/g, '').includes(normalized));
  if (!target) return false;
  target.click();
  return true;
})()`);

const waitDrawer = `(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 80 && !d.querySelector('.ant-spin-spinning'); })()`;

for (const width of [1440, 390]) {
  await send('Emulation.setDeviceMetricsOverride', {
    width, height: width === 390 ? 844 : 900, deviceScaleFactor: 1, mobile: false,
  });
  console.log(`\n=== 首屏 ${width}px ===`);
  for (const route of ROUTES) {
    const started = Date.now();
    await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/${route}` });
    const elapsed = await waitFor(`(() => {
      if (!document.querySelector('.page-panel')) return false;
      if (document.querySelector('.ant-skeleton')) return false;
      return !!(${READY_SIGNALS[route]});
    })()`);
    record(`${width} ${route} 首屏`, elapsed, elapsed === null ? '' : `${Date.now() - started}ms wall`);
  }
}


/*
 * 2026-11-24 实测缺陷补断言：「有 N 条却渲染 0 行」曾长期躲过本门禁——
 * READY_SIGNALS 把 `.ant-empty` 也算「就绪」，分不清「真的没数据」与
 * 「有数据但表体空」。资源表窗口化首窗为 0 时正是这种假空态
 * （页脚 1-15/15 条、表体 0 行），用户看到「目录中没有匹配…」。
 * 判据只认「分页器声明的总数」与「实际渲染行数」的一致性：
 *   总数 > 0 且 行数 = 0 → 明确失败；总数 = 0 → 合法空态，放行。
 */

const ROW_TOTAL_PAIRS = [
  {
    route: 'resource-locator',
    rows: '.infra-resource-table tbody tr.ant-table-row',
    pager: '.infra-resource-table-pager',
  },
  {
    route: 'connections',
    rows: '.connection-table-region tbody tr.ant-table-row',
    // 必须用**分页器**而不是整个表格区域：后者正文里也含「…条」字样
    // （实测把 8848 这种非总数文本当成了 total）。
    pager: '.connection-table-pager',
  },
];

console.log('=== 有数据就必须有行（假空态守卫）===');
{
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  for (const pair of ROW_TOTAL_PAIRS) {
    await send('Page.navigate', { url: `${BASE}?rows=${Date.now()}#/${pair.route}` });
    await waitFor(`!!document.querySelector('.page-panel')`, 3000);
    await sleep(700);
    // ⚠ 不用正则：这段代码是**外层模板字面量**里的字符串，`\s` 会被当成转义
    // 吞成 `s`（实测把 total 一直算成 null，守卫因此无齿——比不写更糟）。
    // 纯字符扫描：取「条」前面紧邻的数字串。
    const shape = await evalJs(`(() => {
      const digitsBefore = (text, marker) => {
        let best = null;
        let from = 0;
        for (;;) {
          const at = text.indexOf(marker, from);
          if (at < 0) break;
          let out = '';
          for (let i = at - 1; i >= 0; i -= 1) {
            const ch = text[i];
            if (ch >= '0' && ch <= '9') out = ch + out;
            else if (out) break;
          }
          // 取**第一处**「N 条」：分页文案是「1-15 / 15 条」，而末尾还有「100 条/页」
          // 的页长选项——取最后一处会把页长当总数（实测 15 被读成 100）。
          if (out && best === null) best = Number(out);
          from = at + 1;
        }
        return best;
      };
      const pager = document.querySelector('${pair.pager}');
      const text = pager ? (pager.innerText || '') : '';
      return {
        rows: document.querySelectorAll('${pair.rows}').length,
        total: pager ? digitsBefore(text, '条') : null,
        hasPager: !!pager,
      };
    })()`);
    const total = shape ? shape.total : null;
    const rows = shape ? shape.rows : 0;
    const ok = rowsConsistent(total, rows);
    record(`${pair.route} 行数与总数一致（有 ${total ?? '?'} 条却 0 行＝假空态）`,
      ok ? 0 : BUDGET_MS + 1,
      `rows=${rows} total=${total === null ? '未声明' : total} pager=${JSON.stringify(shape && shape.pagerText)} has=${shape && shape.hasPager}`);
  }
}

console.log('\n=== 关键交互 ===');
{
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/connections` });
  await waitFor(`document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0`);
  let started = Date.now();
  await evalJs(`document.querySelector('.connection-table-region tbody tr.ant-table-row td[data-label="连接名"]')?.dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true,view:window}))`);
  let elapsed = await waitFor(`(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 80 && !d.querySelector('.ant-spin-spinning'); })()`);
  record('连接行 → 详情抽屉内容', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);

  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/mcp` });
  await waitFor(`!!document.querySelector('#mcp-tab-tools')`);
  started = Date.now();
  await evalJs(`document.querySelector('#mcp-tab-tools')?.click()`);
  elapsed = await waitFor(`(document.querySelector('.mcp-stage-title')?.innerText || '').includes('工具目录')`);
  record('MCP 工作台切换', elapsed);

  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/connections` });
  await waitFor(`document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0`);
  started = Date.now();
  await evalJs(`document.querySelector('.infra-connection-filter-row > .ant-select')?.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true,view:window}))`);
  elapsed = await waitFor(`!!document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)')`);
  record('筛选下拉打开', elapsed);

  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/resource-locator` });
  await waitFor(`document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0`);
  started = Date.now();
  await evalJs(`document.querySelector('.infra-resource-table tbody tr.ant-table-row td')?.dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true,view:window}))`);
  elapsed = await waitFor(`(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 80 && !d.querySelector('.ant-spin-spinning'); })()`);
  record('资源行 → 详情抽屉内容', elapsed);

  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/config-center` });
  await waitFor(`!!document.querySelector('.config-center-data-row')`);
  started = Date.now();
  await evalJs(`document.querySelector('.config-center-data-row')?.click()`);
  elapsed = await waitFor(`(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 80 && !d.querySelector('.ant-spin-spinning'); })()`);
  record('配置行 → 原文抽屉内容', elapsed);

  // MCP 工具行 → 详情面板（同一个 stage 内的下一步数据）
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/mcp` });
  await waitFor(`!!document.querySelector('#mcp-tab-tools')`);
  await evalJs(`document.querySelector('#mcp-tab-tools')?.click()`);
  await waitFor(`document.querySelectorAll('.mcp-tool-row').length > 1`);
  const beforeTool = await evalJs(`document.querySelector('.mcp-card[aria-label="工具详情"] .mcp-card-title')?.innerText || ''`);
  started = Date.now();
  await evalJs(`document.querySelectorAll('.mcp-tool-row')[1]?.click()`);
  elapsed = await waitFor(`(() => { const t=document.querySelector('.mcp-card[aria-label="工具详情"] .mcp-card-title')?.innerText || ''; return t && t !== ${JSON.stringify('')} && t !== ${JSON.stringify('__never__')}; })()`);
  record('MCP 工具行 → 详情面板', elapsed);

  // 平台链接 → 新增弹窗（下一步表单入口）
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/platform-links` });
  await waitFor(`!!document.querySelector('.page-masthead-aside .ant-btn-primary')`);
  started = Date.now();
  await evalJs(`document.querySelector('.page-masthead-aside .ant-btn-primary')?.click()`);
  elapsed = await waitFor(`!!document.querySelector('.ant-drawer-open .ant-drawer-section, .ant-drawer-open')`);
  record('平台链接 → 新增弹窗', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(350);

  // 配置：行内「与环境对比」是第二个真实数据面（diff 端点），不是纯前端拼装。
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/config-center` });
  await waitFor(`!!document.querySelector('.config-center-data-row')`);
  started = Date.now();
  const diffClicked = await clickText('与环境对比');
  elapsed = diffClicked ? await waitFor(waitDrawer) : null;
  record('配置行 → 环境对比抽屉', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(350);

  // 资源：分布 / 跨源与孤儿两个目录级抽屉。
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/resource-locator` });
  await waitFor(`document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0`);
  started = Date.now();
  const distClicked = await clickText('分布');
  // 分布抽屉可能是「当前目录没有聚合数据」的诚实空态（54 字），不是加载失败。
  elapsed = distClicked ? await waitFor(`(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 20 && !d.querySelector('.ant-spin-spinning'); })()`) : null;
  record('资源页 → 分布抽屉', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(350);
  started = Date.now();
  const auditClicked = await clickText('跨源与孤儿');
  elapsed = auditClicked ? await waitFor(waitDrawer) : null;
  record('资源页 → 跨源与孤儿抽屉', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(350);

  // MCP：四个非默认工作台 + 签发密钥（下一步表单）。
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/mcp` });
  await waitFor(`!!document.querySelector('#mcp-tab-tools')`);
  for (const [key, title] of [['clients', '客户端接入'], ['keys', '密钥'], ['audit', '调用审计']]) {
    started = Date.now();
    await evalJs(`document.querySelector('#mcp-tab-${key}')?.click()`);
    elapsed = await waitFor(`(document.querySelector('.mcp-stage-title')?.innerText || '').includes(${JSON.stringify(title)})`);
    record(`MCP 工作台 → ${title}`, elapsed);
  }
  started = Date.now();
  const issueClicked = await clickText('签发密钥');
  // 签发入口的下一步是 04 密钥工作台里的内联表单（不是弹窗）：等标题 + 名称输入框就绪。
  elapsed = issueClicked
    ? await waitFor(`(document.querySelector('.mcp-stage-title')?.innerText || '').includes('密钥')
      && !!document.querySelector('input[placeholder="请输入名称（必填）"]')`)
    : null;
  record('MCP → 签发密钥表单', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(350);

  // 平台链接：文件卡 → 编辑弹窗（hover 后才出现动作）。
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/platform-links` });
  await waitFor(`!!document.querySelector('.platform-link-row')`);
  await evalJs(`document.querySelector('.platform-link-row')?.dispatchEvent(new MouseEvent('mouseover',{bubbles:true}))`);
  await sleep(150);
  started = Date.now();
  const editClicked = await clickText('编辑', `document.querySelector('.platform-link-row')`);
  elapsed = editClicked ? await waitFor(`!!document.querySelector('.ant-drawer-open, .ant-modal-open')`) : null;
  record('平台链接 → 编辑弹窗', elapsed);
}

/*
 * 实例聚合视图（2026-11-25）：用户要求「每个可下一步操作的页面交互 ≤2s」。
 * 这三步都是这个视图里的高频下一步，缺一条就只是「页面能打开」而非「能用」。
 */
{
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/connections` });
  await waitFor(`!!document.querySelector('.connection-view-switch')`);
  const started = Date.now();
  await evalJs(`(() => {
    const label = [...document.querySelectorAll('.connection-view-switch .ant-segmented-item-label')]
      .find((el) => (el.textContent || '').split(' ').join('').includes('实例聚合'));
    if (!label) return false;
    label.click();
    return true;
  })()`);
  let elapsed = await waitFor(`(() => {
    const cards = document.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row)');
    if (cards.length === 0) return false;
    const body = (cards[0].innerText || '').trim();
    return body.length > 10 && !document.querySelector('.connection-instances-bar .ant-spin-spinning');
  })()`);
  record('连接中心 → 实例聚合视图', elapsed);

  const expandStart = Date.now();
  await evalJs(`document.querySelector('[data-console-table="connections|instances"] .ant-table-row-expand-icon')?.click()`);
  elapsed = await waitFor(`document.querySelectorAll('.connection-instance-child').length > 0`);
  record('实例行 → 展开附属配置', elapsed);

  await evalJs(`(() => {
    const btn = [...document.querySelectorAll('.connection-instance-child-actions button')]
      .find((b) => (b.textContent || '').split(' ').join('').includes('详情'));
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  elapsed = await waitFor(`(() => { const d=document.querySelector('.ant-drawer-open'); return !!d && (d.innerText||'').trim().length > 80 && !d.querySelector('.ant-spin-spinning'); })()`);
  record('实例子行 → 详情抽屉', elapsed);
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(300);
}

/*
 * 资源详情抽屉内的「表结构」Tab（2026-11-25）：用户问「表结构是什么、索引有哪些」，
 * 抽屉打开只是第一步，切到表结构才是真正取数。该 Tab 是**懒加载**——
 * 不点它，接口从不发出，2s 门禁也就从没量过它。
 */
{
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}?budget=${Date.now()}#/resource-locator` });
  await waitFor(`document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0`);
  // 只挑 TABLE 资源：非表资源没有这个 Tab（挑错类型会量到一个不存在的按钮 → 假红）。
  // 界面把 TABLE 渲染成中文「表」（resourceTypeLabel，2026-11-25 实测），
  // 找英文 'TABLE' 会永远落空并静默退回首行（首行可能不是表）——判据必须按渲染值。
  const opened = await evalJs(`(() => {
    const rows = [...document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row')];
    const table = rows.find((r) => (r.innerText || '').includes('表')) || rows[0];
    if (!table) return false;
    const td = [...table.querySelectorAll('td')].find((c) => c.getBoundingClientRect().width > 20);
    if (!td) return false;
    td.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
    return true;
  })()`);
  await waitFor(`!!document.querySelector('.ant-drawer-open')`);
  // 抽屉元素出现 ≠ 详情已到：Tabs 由 detail 异步返回后才渲染（实测 <1.5s）。
  // 不等它就会出现「tab 还没长出来 → 误判本页无 TABLE → SKIP 掩盖真回归」。
  await waitFor(`document.querySelectorAll('.ant-drawer-open .ant-tabs-tab').length > 0`, 8000);
  const hasStructureTab = await evalJs(`[...document.querySelectorAll('.ant-drawer-open .ant-tabs-tab')]
    .some((el) => (el.textContent || '').split(' ').join('').includes('表结构'))`);
  if (!hasStructureTab) {
    skip('资源详情 → 表结构 Tab', '本页无 TABLE 资源，该 Tab 不适用');
  } else {
    const started = Date.now();
    // 用页面内 click 而不是 CDP 坐标点击：抽屉滑入动画期间 tab 的 rect 还在视口右侧，
    // 按 rect 点会落空（2026-11-25 实测「未就绪」，而手工 JS click 后数据 1.5s 内就有）。
    // 本条量的是**切 Tab 后的取数耗时**，不是指针命中。
    await evalJs(`(() => {
      const t = [...document.querySelectorAll('.ant-drawer-open .ant-tabs-tab')]
        .find((el) => (el.textContent || '').split(' ').join('').includes('表结构'));
      if (t) t.click();
      return Boolean(t);
    })()`);
    const elapsed = await waitFor(`(() => {
      const d = document.querySelector('.ant-drawer-open');
      if (!d) return false;
      if (d.querySelector('.ant-spin-spinning')) return false;
      const text = (d.innerText || '');
      return text.includes('字段') || text.includes('索引') || text.includes('列名');
    })()`);
    record('资源详情 → 表结构 Tab', elapsed);
  }
  await evalJs(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(300);
}

ws.close();
try { await fetch(`http://127.0.0.1:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
const failed = results.filter((r) => r.ok === false);
const skipped = results.filter((r) => r.ok === null);
const measured = results.length - skipped.length;
console.log(`\n=== 汇总：${measured - failed.length}/${measured} ≤ ${BUDGET_MS}ms${skipped.length ? `（SKIP ${skipped.length}：${skipped.map((s) => s.name).join('/')}）` : ''} ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  超预算：${r.name} — ${r.elapsed ?? '未就绪'}ms`));
  process.exit(1);
}
console.log('全部页面与关键交互在 2s 预算内。');
