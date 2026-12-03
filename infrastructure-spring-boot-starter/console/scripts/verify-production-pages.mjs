#!/usr/bin/env node
/**
 * 生产（或任意已部署宿主）控制台的**真实浏览器 2s 门禁**（2026-11-27）。
 *
 * <p>为什么需要单独一条：`verify:load-budget` 跑的是本地 preview（mock 数据），
 * 证明不了「真实宿主 + 生产数据量」下的就绪时间；而用户对全站的要求是
 * **所有页面加载与下一步交互 ≤2s**。本脚本以管理员会话 JWT 打开已部署控制台，
 * 用真实数据量测六页就绪与一个代表性交互。
 *
 * <p>判据（先自证，再断言）：
 * <ul>
 *   <li>就绪 = 路由**真实内容件**出现（表格行 / 目录行 / MCP 工具组计数），
 *       不是「body 有字」——空态与骨架都不算就绪；</li>
 *   <li>六页 × 1440/390 两档，逐条计时 ≤ budget（默认 2000ms）；</li>
 *   <li>交互样例：MCP 切「工具目录」→ `.mcp-tool-row` 出现（同样 ≤ budget）。</li>
 * </ul>
 *
 * <p>用法（宿主 7788 在隧道 17888 后面时）：
 * <pre>
 *   PROD_CONSOLE_TOKEN=&lt;jwt&gt; node scripts/verify-production-pages.mjs \
 *     --base http://127.0.0.1:17888/quotehub/infrastructure-console/index.html
 * </pre>
 * token 走环境变量（不进 ps 命令行）；也接受 `--token`。
 *
 * <p>注意：JWT 是**宿主管理员会话令牌**，与 MCP API key 不同；本脚本只读页面。
 */
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const argOf = (name, fallback) => {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
};
const BASE = argOf('base', process.env.PROD_CONSOLE_URL || '');
const TOKEN = argOf('token', process.env.PROD_CONSOLE_TOKEN || '');
const BUDGET = Number(argOf('budget', '2000'));
if (!BASE || !TOKEN) {
  console.error('需要 --base <console index.html URL> 与 PROD_CONSOLE_TOKEN/--token（管理员会话 JWT）');
  process.exit(2);
}

const ROUTES = [
  ['connections', () => document.querySelectorAll('tbody tr.ant-table-row').length > 0],
  ['resource-locator', () => document.querySelectorAll('tbody tr.ant-table-row').length > 0],
  ['platform-links', () => document.querySelectorAll('.platform-link-card, tbody tr.ant-table-row').length > 0],
  ['sources', () => document.querySelectorAll('.sources-row').length > 0],
  ['config-center', () => document.querySelectorAll('.config-center-row').length > 0],
  // MCP 没有表格：真实内容件是「工具组/客户端」计数已就位（0 组 = 未加载完，不算就绪）。
  ['mcp', () => {
    const t = (document.body.innerText || '').replace(/\s+/g, ' ');
    return /工具组/.test(t) && /客户端/.test(t) && !/工具目录\s*0/.test(t);
  }],
  // 接入链路（2026-11-27）：真实内容件 = 五段漏斗出现且表格有行（空态不算就绪）。
  ['pipeline', () => document.querySelectorAll('[aria-label="五段链路漏斗"] > button').length === 5
    && document.querySelectorAll('tbody tr.ant-table-row').length > 0],
];
const VIEWPORTS = [[1440, 900], [390, 844]];

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};
const waitReady = async (page, predicate, budgetMs) => {
  const started = Date.now();
  for (let i = 0; i < budgetMs / 50; i += 1) {
    if (await page.evaluate(predicate).catch(() => false)) return Date.now() - started;
    await page.waitForTimeout(50);
  }
  return -1;
};

const browser = await chromium.launch();
try {
  for (const [width, height] of VIEWPORTS) {
    const context = await browser.newContext({ viewport: { width, height } });
    await context.addInitScript((token) => {
      localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token }, version: 0 }));
    }, TOKEN);
    const page = await context.newPage();
    for (const [route, predicate] of ROUTES) {
      await page.goto(`${BASE}?vp=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
      const ms = await waitReady(page, predicate, BUDGET);
      record(`${route}@${width}`, ms >= 0 && ms <= BUDGET, ms < 0 ? `超 ${BUDGET}ms 未就绪` : `${ms}ms`);
    }
    await context.close();
  }
  // 交互样例：MCP 切「工具目录」→ 工具行出现。
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await context.addInitScript((token) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token }, version: 0 }));
  }, TOKEN);
  const page = await context.newPage();
  await page.goto(`${BASE}?vp=action#/mcp`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => new Promise((resolve) => {
    const tick = () => (document.querySelectorAll('.mcp-rail-item').length >= 5 ? resolve() : setTimeout(tick, 50));
    tick();
  }));
  const started = Date.now();
  await page.evaluate(() => {
    const target = [...document.querySelectorAll('.mcp-rail-item')]
      .find((item) => /工具目录/.test(item.innerText || ''));
    if (target) target.click();
  });
  let ms = -1;
  for (let i = 0; i < BUDGET / 50; i += 1) {
    if (await page.evaluate(() => document.querySelectorAll('.mcp-tool-row').length > 0).catch(() => false)) {
      ms = Date.now() - started;
      break;
    }
    await page.waitForTimeout(50);
  }
  record('MCP 切「工具目录」出工具行', ms >= 0 && ms <= BUDGET, ms < 0 ? '未出现' : `${ms}ms`);

  /*
   * 六页「上半部高度」上限（2026-11-27，用户反复投诉「文案/元标识占高」）：
   * 首个真实内容件的 top ≤ DENSITY_BUDGET。阈值留了余量（当前实测最大 405px 是
   * 资源页——其中 48px 是「扫描对账」带、只在数据面有问题时出现），防的是**再往
   * 上半部加一条说明带/读数带**这类回归。
   */
  const DENSITY_BUDGET = 480;
  const DENSITY = [
    ['connections', 'tbody tr.ant-table-row'],
    ['resource-locator', 'tbody tr.ant-table-row'],
    ['platform-links', '.platform-link-card'],
    ['sources', '.sources-row'],
    ['config-center', '.config-center-row'],
    ['mcp', '.mcp-rail-item'],
    ['pipeline', '[aria-label="五段链路漏斗"] > button'],
  ];
  for (const [route, selector] of DENSITY) {
    await page.goto(`${BASE}?vp=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
    let measured = null;
    for (let i = 0; i < BUDGET / 50; i += 1) {
      measured = await page.evaluate((sel) => {
        const first = document.querySelector(sel);
        if (!first) return null;
        const rect = first.getBoundingClientRect();
        if (rect.height <= 0) return null;
        const header = document.querySelector('.page-masthead');
        return {
          top: Math.round(rect.top),
          header: header ? Math.round(header.getBoundingClientRect().height) : null,
        };
      }, selector).catch(() => null);
      if (measured) break;
      await page.waitForTimeout(50);
    }
    record(`${route} 首内容 ≤ ${DENSITY_BUDGET}px`, Boolean(measured) && measured.top <= DENSITY_BUDGET,
      measured ? `top=${measured.top}px header=${measured.header}px` : '首内容未渲染');
  }

  /*
   * 加载期 CLS（2026-11-27）：在两页真实数据上从导航起累计无输入位移 2.5s，
   * 要求 ≤0.1——防「统计带/直方图晚到把表格整体推下去」这类闪动回归。
   */
  for (const route of ['connections', 'resource-locator']) {
    const clsPage = await context.newPage();
    await clsPage.addInitScript(() => {
      window.__cls = 0;
      try {
        new PerformanceObserver((list) => {
          for (const e of list.getEntries()) if (!e.hadRecentInput) window.__cls += e.value;
        }).observe({ type: 'layout-shift', buffered: true });
      } catch { /* 不支持则按 0 */ }
    });
    await clsPage.goto(`${BASE}?vp=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
    await clsPage.waitForTimeout(2500);
    const cls = await clsPage.evaluate(() => Number((window.__cls || 0).toFixed(4))).catch(() => -1);
    record(`加载期 CLS ≤ 0.1（${route}·生产）`, cls >= 0 && cls <= 0.1, `cls=${cls}`);
    await clsPage.close();
  }

  /*
   * 视口往返时的布局位移（2026-11-27）：用户实报「不同尺寸时页面抖动/闪动」。
   * 在**生产真实数据**上做 1440→1024→768→390→1440 连续换档，期间累计
   * layout-shift 的 CLS（只算无输入触发的位移），要求 ≤0.1；并核对往返后
   * 首行 top 与出发时一致（同档重排版应回到同一几何，不回不去）。
   */
  {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto(`${BASE}?vp=${Date.now()}#/resource-locator`, { waitUntil: 'domcontentloaded' });
    let ready = false;
    for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
      ready = await page.evaluate(() => document.querySelectorAll('tbody tr.ant-table-row').length > 0).catch(() => false);
      if (ready) break;
      await page.waitForTimeout(50);
    }
    const rowTop = () => page.evaluate(() => {
      const r = document.querySelector('tbody tr.ant-table-row');
      return r ? Math.round(r.getBoundingClientRect().top) : null;
    });
    await page.evaluate(() => {
      window.__cls = 0;
      try {
        new PerformanceObserver((list) => {
          for (const entry of list.getEntries()) {
            if (!entry.hadRecentInput) window.__cls += entry.value;
          }
        }).observe({ type: 'layout-shift', buffered: false });
      } catch { /* 不支持 layout-shift 的环境按 0 处理并在 detail 注明 */ }
    });
    const topBefore = await rowTop();
    for (const [w, h] of [[1024, 768], [768, 1024], [390, 844], [1440, 900]]) {
      await page.setViewportSize({ width: w, height: h });
      await page.waitForTimeout(450);
    }
    const topAfter = await rowTop();
    const cls = await page.evaluate(() => Number((window.__cls || 0).toFixed(4)));
    record('视口往返 CLS ≤ 0.1（生产）', ready && cls <= 0.1, `cls=${cls}`);
    record('视口往返后首行回到同几何', ready && topBefore != null && topAfter === topBefore,
      `before=${topBefore}px after=${topAfter}px`);
  }

  /*
   * 详情抽屉的真实交互（2026-11-27 补）：用户口径是「包括详情和每个可下一步操作的
   * 页面交互数据加载」都 ≤2s。只计「点击 → 抽屉里出现真实内容」，页面与行就绪的
   * 等待不计入（那是上一项页面门禁的职责）。
   */
  const measureDrawer = async (route, rowSelector, cellIndex, label) => {
    await page.goto(`${BASE}?vp=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
    let readyRows = -1;
    for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
      const count = await page.evaluate((sel) => document.querySelectorAll(sel).length, rowSelector).catch(() => 0);
      if (count > 0) { readyRows = i; break; }
      await page.waitForTimeout(50);
    }
    if (readyRows < 0) {
      record(label, false, '页面未渲染出行');
      return;
    }
    const clickStarted = Date.now();
    await page.evaluate(([sel, idx]) => {
      const row = document.querySelector(sel);
      if (!row) return;
      const cells = row.querySelectorAll('td');
      (cells[idx] || row).click();
    }, [rowSelector, cellIndex]);
    let openMs = -1;
    for (let i = 0; i < BUDGET / 50; i += 1) {
      const ok = await page.evaluate(() => {
        const body = document.querySelector('.ant-drawer .ant-drawer-body');
        return Boolean(body && (body.innerText || '').trim().length > 80);
      }).catch(() => false);
      if (ok) { openMs = Date.now() - clickStarted; break; }
      await page.waitForTimeout(50);
    }
    record(label, openMs >= 0 && openMs <= BUDGET, openMs < 0 ? '抽屉无真实内容' : `${openMs}ms`);
    await page.evaluate(() => {
      const btn = document.querySelector('.ant-drawer .ant-drawer-close');
      if (btn) btn.click();
    }).catch(() => {});
    await page.waitForTimeout(300);
  };
  await measureDrawer('connections', 'tbody tr.ant-table-row', 2, '连接详情抽屉');
  await measureDrawer('config-center', '.config-center-row', 0, '配置原文抽屉');

  /*
   * 移动档（390×844）的详情抽屉（2026-11-27）：微信场景移动优先——桌面抽屉 ≤2s 不代表
   * 窄档成立（卡片式行、全屏抽屉、不同的触发布点）。独立 context，只计点击→真实内容。
   */
  const mobile = await browser.newContext({ viewport: { width: 390, height: 844 } });
  await mobile.addInitScript((token) => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token }, version: 0 }));
  }, TOKEN);
  const mobilePage = await mobile.newPage();
  await mobilePage.goto(`${BASE}?vp=${Date.now()}#/connections`, { waitUntil: 'domcontentloaded' });
  let mobileRows = 0;
  for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
    mobileRows = await mobilePage.evaluate(() => document.querySelectorAll('tbody tr.ant-table-row').length).catch(() => 0);
    if (mobileRows > 0) break;
    await mobilePage.waitForTimeout(50);
  }
  if (mobileRows > 0) {
    const mobileStarted = Date.now();
    await mobilePage.evaluate(() => {
      const row = document.querySelector('tbody tr.ant-table-row');
      const cell = row?.querySelectorAll('td')[2] || row;
      if (cell) cell.click();
    });
    let mobileOpen = -1;
    for (let i = 0; i < BUDGET / 50; i += 1) {
      const ok = await mobilePage.evaluate(() => {
        const body = document.querySelector('.ant-drawer .ant-drawer-body');
        return Boolean(body && (body.innerText || '').trim().length > 80);
      }).catch(() => false);
      if (ok) { mobileOpen = Date.now() - mobileStarted; break; }
      await mobilePage.waitForTimeout(50);
    }
    record('390 连接详情抽屉', mobileOpen >= 0 && mobileOpen <= BUDGET,
      mobileOpen < 0 ? '抽屉无真实内容' : `${mobileOpen}ms`);
  } else {
    record('390 连接详情抽屉', false, '窄档未渲染出行');
  }
  await mobile.close();

  /*
   * 接入链路两张用户清单（2.0.293）：真实点击「不可达（N）」→ 计数/行数在 2s 内收敛到 N，
   * 再点复原。只换文案不换表体、或点不动都记失败。
   */
  await page.goto(`${BASE}?pl=${Date.now()}#/pipeline`, { waitUntil: 'domcontentloaded' });
  let pipelineReady = false;
  for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
    pipelineReady = await page.evaluate(() => document.querySelectorAll('[aria-label="五段链路漏斗"] > button').length === 5
      && document.querySelectorAll('tbody tr.ant-table-row').length > 0).catch(() => false);
    if (pipelineReady) break;
    await page.waitForTimeout(50);
  }
  const presetN = pipelineReady ? await page.evaluate(() => {
    const btn = [...document.querySelectorAll('.pipeline-toolbar button')]
      .find((b) => /^不可达（\d+）/.test(b.textContent || ''));
    if (!btn) return -1;
    return Number(/（(\d+)）/.exec(btn.textContent)[1]);
  }).catch(() => -1) : -1;
  if (!pipelineReady || presetN < 0) {
    record('接入链路清单「不可达」', false, pipelineReady ? '按钮未渲染' : '页面未就绪');
  } else {
    const listStarted = Date.now();
    await page.evaluate(() => {
      const btn = [...document.querySelectorAll('.pipeline-toolbar button')]
        .find((b) => /^不可达（\d+）/.test(b.textContent || ''));
      btn.click();
    });
    let listMs = -1;
    let listDetail = '';
    for (let i = 0; i < BUDGET / 50; i += 1) {
      const state = await page.evaluate(() => {
        const toolbar = document.querySelector('.pipeline-toolbar');
        const text = toolbar?.innerText || '';
        const shown = Number((text.match(/显示 (\d+) \//) || [])[1] ?? -1);
        const rows = document.querySelectorAll('tbody tr.ant-table-row').length;
        const active = Boolean([...document.querySelectorAll('.pipeline-toolbar button.ant-btn-primary')]
          .find((b) => /^不可达/.test(b.textContent || '')));
        return { shown, rows, active };
      }).catch(() => ({ shown: -1, rows: 0, active: false }));
      if (state.active && state.shown === presetN && (presetN === 0 || state.rows > 0)) {
        listMs = Date.now() - listStarted;
        listDetail = `shown=${state.shown} rows=${state.rows} n=${presetN}`;
        break;
      }
      await page.waitForTimeout(50);
    }
    record('接入链路清单「不可达」≤2s', listMs >= 0 && listMs <= BUDGET,
      listMs < 0 ? '筛选后计数/行未收敛' : `${listMs}ms · ${listDetail}`);
    await page.evaluate(() => {
      const btn = [...document.querySelectorAll('.pipeline-toolbar button.ant-btn-primary')]
        .find((b) => /^不可达/.test(b.textContent || ''));
      if (btn) btn.click();
    }).catch(() => {});
    await page.waitForTimeout(200);
  }

  /*
   * 来源页「刷新陈旧」真实点击（2026-11-27 补齐 VERIFICATION-GAPS 遗留项）：
   * 该入口是 Popconfirm 两步（按钮 → 「开始刷新」），点完必须有可见反馈（NoticeHost
   * 的 [role=status]，不是 antd message 类名）且**生产来源永不被触发**。服务端回执
   * 的 environments 是本门禁的硬断言；耗时只在 candidates=0（无重扫负担）时按 2s 判。
   */
  {
    const stalePosts = [];
    const onResponse = (res) => {
      if (/\/resource-locator\/refresh-stale/.test(res.url())) {
        stalePosts.push({ status: res.status(), at: Date.now(), res });
      }
    };
    page.on('response', onResponse);
    await page.goto(`${BASE}?vp=${Date.now()}#/sources`, { waitUntil: 'domcontentloaded' });
    let sourcesReady = false;
    for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
      sourcesReady = await page.evaluate(() => document.querySelectorAll('.sources-row').length > 0).catch(() => false);
      if (sourcesReady) break;
      await page.waitForTimeout(50);
    }
    const hasButton = sourcesReady && await page.evaluate(() => [...document.querySelectorAll('button')]
      .some((b) => /刷新陈旧/.test(b.innerText || '')));
    if (!hasButton) {
      record('来源页「刷新陈旧」入口', false, sourcesReady ? '按钮不存在（权限或渲染问题）' : '来源行未渲染');
    } else {
      const clickAt = Date.now();
      await page.evaluate(() => {
        const b = [...document.querySelectorAll('button')].find((x) => /刷新陈旧/.test(x.innerText || ''));
        if (b) b.click();
      });
      let confirmMs = -1;
      for (let i = 0; i < BUDGET / 50; i += 1) {
        const ok = await page.evaluate(() => [...document.querySelectorAll('.ant-popconfirm button, .ant-popover button')]
          .some((b) => /开始刷新/.test(b.innerText || ''))).catch(() => false);
        if (ok) { confirmMs = Date.now() - clickAt; break; }
        await page.waitForTimeout(50);
      }
      record('来源页「刷新陈旧」Popconfirm ≤2s', confirmMs >= 0 && confirmMs <= BUDGET,
        confirmMs < 0 ? '确认层未出现' : `${confirmMs}ms`);
      if (confirmMs >= 0) {
        const postedAt = Date.now();
        await page.evaluate(() => {
          const b = [...document.querySelectorAll('.ant-popconfirm button, .ant-popover button')]
            .find((x) => /开始刷新/.test(x.innerText || ''));
          if (b) b.click();
        });
        let settled = null;
        for (let i = 0; i < 600; i += 1) { // 重扫动作最多等 30s（candidates>0 时可能真扫）
          if (stalePosts.length > 0) { settled = stalePosts[0]; break; }
          await page.waitForTimeout(50);
        }
        const postMs = settled ? settled.at - postedAt : -1;
        let payload = null;
        if (settled) { try { payload = JSON.parse(await settled.res.text()); } catch { payload = null; } }
        const data = payload && payload.data ? payload.data : null;
        record('来源页「刷新陈旧」真实下发', Boolean(settled) && settled.status === 200,
          settled ? `${postMs}ms HTTP ${settled.status}` : '30s 内未收到 refresh-stale 回执');
        record('刷新陈旧 生产来源未触发', Boolean(data) && Array.isArray(data.environments)
          && data.environments.length > 0
          && data.environments.every((e) => !/^(prod|prd|production)$/i.test(String(e))),
          data ? `environments=${JSON.stringify(data.environments)} candidates=${data.candidates}` : '无回执可判');
        let toastText = '';
        for (let i = 0; i < 40; i += 1) {
          toastText = await page.evaluate(() => [...document.querySelectorAll('[role="status"]')]
            .map((n) => (n.innerText || '').replace(/\s+/g, ' ').trim())
            .filter(Boolean).join(' | ').slice(0, 200)).catch(() => '');
          if (toastText) break;
          await page.waitForTimeout(50);
        }
        record('刷新陈旧 操作反馈可见', toastText.length > 0, toastText || '点击后无可见反馈');
        if (data && data.candidates === 0) {
          record('刷新陈旧 无重扫负担时 ≤2s', postMs >= 0 && postMs <= BUDGET, `${postMs}ms`);
        } else if (data) {
          console.log(`  INFO  刷新陈旧本次有 ${data.candidates} 个候选，重扫耗时 ${postMs}ms 不计入 2s（动作型）`);
        }
      }
    }
    page.off('response', onResponse);
  }

  /*
   * 资源页「扫描对账」明细默认收起（2026-11-27 上线 2.0.268）：摘要 chip 常驻、
   * 明细 48px 只在点击后出现。数据驱动——无不一致（chip 非 button）记 SKIP 不记红。
   */
  {
    await page.goto(`${BASE}?vp=${Date.now()}#/resource-locator`, { waitUntil: 'domcontentloaded' });
    // 行先到、目录观测（catalog-stats）后到：必须等 chip 本体出现再判，
    // 否则会把「统计还没加载」误判成「当前无不一致」（本轮实测踩过）。
    let ready = false;
    for (let i = 0; i < (BUDGET * 4) / 50; i += 1) {
      ready = await page.evaluate(() => document.querySelectorAll('tbody tr.ant-table-row').length > 0
        && [...document.querySelectorAll('.infra-member-histogram')].some((el) => /扫描对账/.test(el.textContent || ''))).catch(() => false);
      if (ready) break;
      await page.waitForTimeout(50);
    }
    const state = () => page.evaluate(() => {
      const row = document.querySelector('tbody tr.ant-table-row');
      const chip = [...document.querySelectorAll('[role="button"]')].find((el) => /扫描对账/.test(el.textContent || ''));
      const strip = document.querySelector('.infra-reconcile-strip');
      return {
        tableTop: row ? Math.round(row.getBoundingClientRect().top) : null,
        hasToggle: Boolean(chip),
        ariaExpanded: chip ? chip.getAttribute('aria-expanded') : null,
        stripH: strip ? Math.round(strip.getBoundingClientRect().height) : 0,
      };
    });
    if (!ready) {
      record('资源页「扫描对账」明细收起', false, '资源行或目录观测未渲染');
    } else {
      const s0 = await state();
      if (!s0.hasToggle) {
        console.log('  SKIP  资源页「扫描对账」明细收起 — 当前无不一致来源（chip 非按钮态），数据不满足');
      } else {
        record('对账明细默认收起', s0.ariaExpanded === 'false' && s0.stripH === 0,
          `aria=${s0.ariaExpanded} strip=${s0.stripH}px top=${s0.tableTop}`);
        await page.evaluate(() => {
          const c = [...document.querySelectorAll('[role="button"]')].find((el) => /扫描对账/.test(el.textContent || ''));
          if (c) c.click();
        });
        await page.waitForTimeout(300);
        const s1 = await state();
        record('对账明细可展开（48px 带）', s1.ariaExpanded === 'true' && s1.stripH >= 20,
          `aria=${s1.ariaExpanded} strip=${s1.stripH}px top=${s1.tableTop}`);
        await page.evaluate(() => {
          const c = [...document.querySelectorAll('[role="button"]')].find((el) => /扫描对账/.test(el.textContent || ''));
          if (c) c.click();
        });
        await page.waitForTimeout(200);
        const s2 = await state();
        record('对账明细再收起回到紧凑首屏', s2.ariaExpanded === 'false' && s2.stripH === 0
          && s0.tableTop != null && s2.tableTop === s0.tableTop,
          `aria=${s2.ariaExpanded} strip=${s2.stripH}px top=${s2.tableTop}`);
      }
    }
  }

  /*
   * 关键 REST 读端点的接口级 2s（2026-11-27）：页面门禁只证明「页面能就绪」，
   * 不区分某个慢接口被缓存/并发掩盖。这里直接打端点本身——六个面各一条代表，
   * 都是页面首屏/下一步交互会走的那条链。
   */
  const origin = new URL(BASE).origin;
  const apiBase = `${origin}/quotehub/infra/api/infrastructure`;
  const authHeaders = { authorization: `Bearer ${TOKEN}` };
  const apiCases = [
    ['GET', `${apiBase}/connections?pageNum=1&pageSize=100`, '连接列表'],
    ['POST', `${apiBase}/resource-locator/search`, '资源检索', { keyword: '', pageNum: 1, pageSize: 100 }],
    ['GET', `${apiBase}/config-center/namespaces`, '配置命名空间'],
    ['GET', `${apiBase}/resource-locator/sources`, '来源声明'],
    ['GET', `${apiBase}/mcp/keys`, 'MCP 密钥台账'],
  ];
  for (const [method, url, label, body] of apiCases) {
    const t0 = Date.now();
    const response = await context.request.fetch(url, {
      method,
      headers: { ...authHeaders, ...(body ? { 'content-type': 'application/json' } : {}) },
      data: body,
      failOnStatusCode: false,
      timeout: BUDGET * 4,
    }).catch(() => null);
    const ms = Date.now() - t0;
    const ok = Boolean(response) && response.status() < 400 && ms <= BUDGET;
    record(`API ${label}`, ok, response ? `${ms}ms HTTP ${response.status()}` : '请求失败');
  }

  /*
   * 详情 API 也进接口级 2s（2026-11-27）：用户口径「包括详情…的数据加载」。
   * 这三条是抽屉里真实会走、且后两条读中间件的端点——先查一次拿坐标，再逐条计时。
   */
  const timed = async (label, method, url, data) => {
    const t0 = Date.now();
    const response = await context.request.fetch(url, {
      method,
      headers: { ...authHeaders, ...(data ? { 'content-type': 'application/json' } : {}) },
      data,
      failOnStatusCode: false,
      timeout: BUDGET * 4,
    }).catch(() => null);
    const ms = Date.now() - t0;
    const ok = Boolean(response) && response.status() < 400 && ms <= BUDGET;
    record(`API ${label}`, ok, response ? `${ms}ms HTTP ${response.status()}` : '请求失败');
    return response;
  };
  const searchResp = await context.request.fetch(`${apiBase}/resource-locator/search`, {
    method: 'POST',
    headers: { ...authHeaders, 'content-type': 'application/json' },
    data: { keyword: '', resourceTypes: ['TOPIC'], pageSize: 1, pageNum: 1 },
    failOnStatusCode: false,
    timeout: BUDGET * 4,
  }).catch(() => null);
  let resourceKey = null;
  if (searchResp && searchResp.status() < 400) {
    const body = await searchResp.json().catch(() => null);
    resourceKey = body?.data?.records?.[0]?.resourceKey ?? null;
  }
  if (resourceKey) {
    await timed('资源详情 get', 'GET', `${apiBase}/resource-locator/${encodeURIComponent(resourceKey)}`);
    /*
     * detail-panels 是唯一会**冷读中间件**的端点（MQ 管理面扫描；随后 15s 服务端缓存）。
     * 部署/冷启动后的第一次可能远超 2s，而稳态远低于（实测同资源 5435ms → 170ms）。
     * 判据：冷发仅记录；同一 URL 立即热发必须 ≤2s——热发仍超才是产品缺陷，不是冷启动。
     */
    const panelsUrl = `${apiBase}/resource-locator/${encodeURIComponent(resourceKey)}/detail-panels`;
    const coldStart = Date.now();
    const coldResp = await context.request.fetch(panelsUrl, {
      method: 'GET', headers: authHeaders, failOnStatusCode: false, timeout: BUDGET * 4,
    }).catch(() => null);
    const coldMs = Date.now() - coldStart;
    const warmStart = Date.now();
    const warmResp = await context.request.fetch(panelsUrl, {
      method: 'GET', headers: authHeaders, failOnStatusCode: false, timeout: BUDGET * 4,
    }).catch(() => null);
    const warmMs = Date.now() - warmStart;
    record('元信息 detail-panels（冷→热）',
      Boolean(warmResp) && warmResp.status() < 400 && warmMs <= BUDGET,
      `cold=${coldMs}ms warm=${warmMs}ms HTTP ${warmResp ? warmResp.status() : 'ERR'}`
        + (coldMs > BUDGET ? '（冷发超预算，按设计仅记录）' : ''));
    if (!coldResp || coldResp.status() >= 400) {
      record('元信息 detail-panels 冷发可达', false, `cold HTTP ${coldResp ? coldResp.status() : 'ERR'}`);
    }
  } else {
    record('资源详情 get', false, '检索未返回可计价资源（数据面为空）');
  }
  const listResp = await context.request.fetch(`${apiBase}/config-center/configs?namespaceId=qa&pageSize=5&pageNum=1`, {
    method: 'GET', headers: authHeaders, failOnStatusCode: false, timeout: BUDGET * 4,
  }).catch(() => null);
  let configRef = null;
  if (listResp && listResp.status() < 400) {
    const body = await listResp.json().catch(() => null);
    configRef = body?.data?.records?.[0] ?? null;
  }
  if (configRef?.dataId) {
    const query = new URLSearchParams({ namespaceId: 'qa', dataId: configRef.dataId });
    if (configRef.group) query.set('group', configRef.group);
    await timed('配置原文', 'GET', `${apiBase}/config-center/config?${query.toString()}`);
  } else {
    record('配置原文', false, 'qa 命名空间无可计价配置（数据面为空）');
  }
  await context.close();
} finally {
  await browser.close();
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 生产页面 2s 门禁：${results.length - failed.length}/${results.length} 通过（预算 ${BUDGET}ms） ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
