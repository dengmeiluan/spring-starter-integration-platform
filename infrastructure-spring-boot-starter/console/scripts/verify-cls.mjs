#!/usr/bin/env node
/**
 * 加载期布局偏移（CLS）门禁（2026-11-24 v3.20）。
 *
 * <h3>为什么必须有这条</h3>
 * 用户反复投诉「页面在不同尺寸下**抖动和闪动**」。已有 `verify:jitter` 只测**静置之后**
 * 的几何稳定性（rAF 帧间比较），它看不见「骨架屏 → 真内容」这一跳：那一下的内容上移
 * 发生在数据到达时，静置采样时早已结束。而 `layout-shift` 这条 Web 性能条目正是量它的：
 * 元素在用户毫无预期时改变位置，累计起来就是 CLS。
 *
 * <h3>判据</h3>
 * 六页 × 两档（桌面 1440×900 / 手机 390×844），在**冷缓存**下导航，等首屏就绪后再静置
 * 1.2s 收集尾巴上的偏移：
 * <ul>
 *   <li>累计 CLS ≤ {@link CLS_MAX}（默认 0.1，Google 的 "good" 线）；</li>
 *   <li>附带报告「最大单次偏移」及其来源元素，超线时可直接定位是哪块在跳。</li>
 * </ul>
 * 排除 `hadRecentInput` 的条目（用户主动交互引起的位移不算 CLS）。
 *
 * <h3>前置</h3>
 * <pre>npm run build</pre>（本脚本自起 flat-preview，自带 Node 静态服务，不依赖 8899）
 * Chrome --remote-debugging-port=9333
 *
 * 用法：npm run verify:cls
 */
import process from 'node:process';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const CLS_MAX = Number(process.env.CLS_MAX || 0.1);
/** 自检模式：注入一次确定的位移，证明「采集管线 + 阈值」真的会咬。 */
const SELF_TEST = process.argv.includes('--self-test');
const APP_URL = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;
const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const SIZES = [{ w: 1440, h: 900, name: '1440' }, { w: 390, h: 844, name: '390' }];

// 自建独立 target：共享页面被并行会话导航/注入时，CLS 会量到别人的页面（假红/假绿）
const page = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  process.exit(2);
}
const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' });
await sleep(5000);

const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
  ws.addEventListener('open', resolve, { once: true });
  ws.addEventListener('error', reject, { once: true });
});
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const payload = JSON.parse(event.data);
  if (payload.id && pending.has(payload.id)) {
    pending.get(payload.id)(payload);
    pending.delete(payload.id);
  }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const res = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  return res.result?.result?.value;
};

await send('Runtime.enable');
await send('Page.enable');
await send('Network.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });

/* 在**每个新文档**加载前注入收集器：layout-shift 条目从首帧就开始积累。 */
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'cls-check'},version:0}));
    localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
    // 连接视图偏好持久化（2026-11-25 实例聚合）：固定从列表档开跑，否则 CLS 用例的
    // 「连接行」选择器会落在实例视图上，整条用例变成假红。
    localStorage.setItem('infra.connections.viewMode.v1', 'list');
    window.__cls = { total: 0, max: 0, maxSrc: '', count: 0 };
    try {
      new PerformanceObserver((list) => {
        for (const entry of list.getEntries()) {
          if (entry.hadRecentInput) continue;
          window.__cls.total += entry.value;
          window.__cls.count += 1;
          if (entry.value > window.__cls.max) {
            window.__cls.max = entry.value;
            const node = (entry.sources || [])
              .map((s) => (s.node ? (s.node.tagName + '.' + String(s.node.className || '').split(' ')[0]) : ''))
              .filter(Boolean).join(' ');
            window.__cls.maxSrc = node.slice(0, 80);
          }
        }
      }).observe({ type: 'layout-shift', buffered: true });
    } catch (e) { /* 不支持则保持 0 */ }
  `,
});

const READY = {
  connections: `document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'resource-locator': `document.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'platform-links': `document.querySelectorAll('.platform-link-row').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  sources: `document.querySelectorAll('.sources-row-ident, .sources-rule-list li, .sources-spi').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  'config-center': `document.querySelectorAll('.config-center-row, .config-center-row-wrap').length > 0
    || !!document.querySelector('.page-panel .ant-empty')`,
  mcp: `document.querySelectorAll('.mcp-kpi-row, .mcp-card, .mcp-stage-body').length > 0`,
};

const failures = [];
for (const size of SIZES) {
  await send('Emulation.setDeviceMetricsOverride', {
    width: size.w, height: size.h, deviceScaleFactor: 1, mobile: size.w < 600,
  });
  console.log(`\n=== ${size.name}（${size.w}×${size.h}）===`);
  for (const route of ROUTES) {
    await send('Page.navigate', { url: `${APP_URL}?cls=${Date.now()}#/${route}` });
    // 等首屏就绪（最多 4s），再多静置 1.2s 收尾巴
    const deadline = Date.now() + 4000;
    while (Date.now() < deadline) {
      if (await evalJs(READY[route])) break;
      await sleep(100);
    }
    await sleep(1200);
    const cls = await evalJs('window.__cls || { total: 0, max: 0, maxSrc: "", count: 0 }');
    const total = Number((cls && cls.total) || 0);
    const ok = total <= CLS_MAX;
    console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${route} — CLS=${total.toFixed(3)}`
      + `（最大单次 ${Number(cls.max || 0).toFixed(3)}${cls.maxSrc ? ' @ ' + cls.maxSrc : ''}）`);
    if (!ok) failures.push(`${size.name} ${route} CLS=${total.toFixed(3)}`);
  }
}

/*
 * 交互期 CLS（2026-11-24 v3.21）：用户「点下去那一下」的闪动。
 * 加载期 0 不代表交互期 0——开抽屉、切页签、开合概览都可能把内容推移。
 * 做法：动作前把累计器清零 → 执行动作 → 等目标出现 → 再静置 600ms → 读累计值。
 * 阈值同加载期（0.1）：这些动作要么是覆盖层（不该推内容），要么是用户要求的开合
 * （shift 应集中在被开合的那块，而不是把整页顶走）。
 */
const INTERACTIONS = [
    {
      route: 'connections',
      name: '开连接详情抽屉',
      act: `(() => {
        const row = document.querySelector('.connection-table-region tbody tr.ant-table-row');
        if (!row) return false;
        const rect = row.getBoundingClientRect();
        if (!rect.width || !rect.height) return false; // 窄档被折叠成 0 就不算可点
        (row.querySelector('td') || row).click();
        return true;
      })()`,
      settle: `!!document.querySelector('.ant-drawer-open')`,
    },
    {
      route: 'resource-locator',
      name: '开资源详情抽屉',
      act: `(() => {
        const row = document.querySelector('.infra-resource-table tbody tr.ant-table-row');
        if (!row) return false;
        const rect = row.getBoundingClientRect();
        if (!rect.width || !rect.height) return false;
        (row.querySelector('td') || row).click();
        return true;
      })()`,
      settle: `!!document.querySelector('.ant-drawer-open')`,
    },
    {
      route: 'mcp',
      name: '切换「工具目录」页签',
      act: `(() => {
        const tab = document.querySelector('#mcp-tab-tools');
        if (!tab) return false;
        const rect = tab.getBoundingClientRect();
        if (!rect.width || !rect.height) return false;
        // 先把舞台滚到底再换台：.mcp-stage 是滚动容器、不随 keyed 子树重建，
        // 不清滚动位置会让新台半截起头。滚不动（内容短）时 post 记为 skip。
        const stage = document.querySelector('.mcp-stage');
        window.__mcpScrolled = Boolean(stage) && stage.scrollHeight > stage.clientHeight + 8;
        if (window.__mcpScrolled) stage.scrollTop = stage.scrollHeight;
        tab.click();
        return true;
      })()`,
      settle: `(document.querySelector('.mcp-stage-title') || {}).innerText?.includes?.('工具目录') || true`,
      post: `(() => {
        const stage = document.querySelector('.mcp-stage');
        if (!window.__mcpScrolled) return 'skip';
        return stage ? stage.scrollTop <= 1 : false;
      })()`,
    },
    {
      route: 'mcp',
      name: '选择另一个工具',
      // 深链直达工具目录；点一个非当前选中的工具行，右栏「工具详情」整块换内容。
      search: 'mcp-tab=tools',
      act: `(() => {
        const rows = [...document.querySelectorAll('.mcp-card[aria-label="工具清单"] .mcp-tool-row')];
        const row = rows.find((el) => !el.classList.contains('is-active'));
        if (!row) return false;
        const rect = row.getBoundingClientRect();
        if (!rect.width || !rect.height) return false;
        row.click();
        return true;
      })()`,
      settle: `(() => {
        const title = document.querySelector('.mcp-card[aria-label="工具详情"] .mcp-card-title');
        return Boolean(title && (title.innerText || '').trim());
      })()`,
    },
    {
      route: 'config-center',
      name: '开合概览',
      act: `(() => {
        const btn = [...document.querySelectorAll('button')]
          .find((b) => /收起概览|展开概览/.test(b.innerText || ''));
        if (!btn) return false;
        const rect = btn.getBoundingClientRect();
        if (!rect.width || !rect.height) return false;
        btn.click();
        return true;
      })()`,
      settle: 'true',
    },
];

/* 两档都测：用户投诉的就是「不同尺寸下交互闪动」，只在 1440 绿不算数。 */
const INTERACTION_SIZES = [
  { w: 1440, h: 900, name: '1440', mobile: false },
  { w: 390, h: 844, name: '390', mobile: true },
];
const resetCls = () => evalJs(`(() => { window.__cls = { total: 0, max: 0, maxSrc: '', count: 0 }; return 0; })()`);

for (const size of INTERACTION_SIZES) {
  console.log(`\n=== 交互期 CLS（${size.name}）===`);
  await send('Emulation.setDeviceMetricsOverride', { width: size.w, height: size.h, deviceScaleFactor: 1, mobile: size.mobile });
  for (const item of INTERACTIONS) {
    // 深链参数进真实 search（`?mcp-tab=tools`），不能进 hash：壳层只认纯路径 hash。
    await send('Page.navigate', { url: `${APP_URL}?act=${Date.now()}${item.search ? `&${item.search}` : ''}#/${item.route}` });
    const deadline = Date.now() + 4000;
    while (Date.now() < deadline) {
      if (await evalJs(READY[item.route])) break;
      await sleep(100);
    }
    /*
     * 先等「静默」再打点（2026-11-24）：只等固定 1.2s 就把累计器清零，会把首屏
     * 数据比骨架晚到的那一跳记到本次交互头上。等连续 3 次采样（≈900ms）计数不变
     * 再清零、再动作，测到的才是「点下去那一下」。
     *
     * 另：MCP 切页签曾实测 0.142，来源 DIV.mcp-surface-split / P.mcp-note。探针证明
     * 那不是迟到渲染，而是 `{stage}` 在同一位置换树、React 按位置**复用**了顶层
     * div（kid0 mcp-kpi-row→mcp-split、kid1 mcp-split→mcp-surface-split），复用
     * 节点换坐标就按 layout-shift 记账。产品侧已改为 key={activeTab} 强制重建；
     * 本门禁保持合成 click（不留 hadRecentInput 豁免窗），才能继续抓到「复用位移」
     * 这类真实存在的换台抖动，而不是被浏览器按主动输入豁免掉。
     */
    let lastCount = await evalJs('(window.__cls && window.__cls.count) || 0');
    for (let quiet = 0, i = 0; quiet < 3 && i < 12; i += 1) {
      await sleep(300);
      const nowCount = await evalJs('(window.__cls && window.__cls.count) || 0');
      quiet = nowCount === lastCount ? quiet + 1 : 0;
      lastCount = nowCount;
    }
    await resetCls();
    const acted = await evalJs(item.act);
    if (!acted) {
      console.log(`  SKIP  ${item.route} ${item.name} — 触发元素不存在（不适用）`);
      continue;
    }
    const settleDeadline = Date.now() + 2500;
    while (Date.now() < settleDeadline) {
      if (await evalJs(item.settle)) break;
      await sleep(100);
    }
    await sleep(600);
    if (item.post) {
      const postOk = await evalJs(item.post);
      if (postOk === false) {
        console.log(`  FAIL  ${item.route} ${item.name} — 换台后舞台未回到顶部`);
        failures.push(`交互 ${size.name} ${item.route} ${item.name} 换台未回顶`);
      }
    }
    const snapshot = await evalJs('window.__cls || {}');
    const total = Number((snapshot && snapshot.total) || 0);
    const ok = total <= CLS_MAX;
    // 失败必须自带来源，否则「哪块在跳」无从下手
    console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${item.route} ${item.name} — CLS=${total.toFixed(3)}`
      + (ok ? '' : `（最大单次 ${Number(snapshot.max || 0).toFixed(3)} @ ${snapshot.maxSrc || '?'}）`));
    if (!ok) failures.push(`交互 ${size.name} ${item.route} ${item.name} CLS=${total.toFixed(3)}`);
  }
}

/*
 * 负控自检（--self-test）：CLS 全 0 时最容易出现「门禁永绿但其实是没采到」。
 * 注入一次确定的 600px 外边距位移，累计值必须显著超过阈值——否则说明收集器/阈值是死的。
 */
if (SELF_TEST) {
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${APP_URL}?self=${Date.now()}#/connections` });
  const deadline = Date.now() + 4000;
  while (Date.now() < deadline) {
    if (await evalJs(READY.connections)) break;
    await sleep(100);
  }
  await sleep(1200);
  const beforeSelf = await evalJs('(window.__cls && window.__cls.total) || 0');
  // 用**外边距**推移整块面板：prepend 一个高 div 会被面板的 overflow:hidden 与内部
  // 滚动容器吸收掉大半（实测 300px 只换来 +0.052），量不出真实管线灵敏度。
  await evalJs(`(() => {
    const panel = document.querySelector('.page-panel');
    panel.style.marginTop = '600px';
  })()`);
  await sleep(800);
  const afterSelf = await evalJs('(window.__cls && window.__cls.total) || 0');
  const bit = Number(afterSelf) > CLS_MAX && Number(afterSelf) > Number(beforeSelf);
  console.log(`\n=== 自检（--self-test）===`);
  console.log(`  ${bit ? 'PASS' : 'FAIL'}  注入 600px 外边距后 CLS 必须超线 — `
    + `${Number(beforeSelf).toFixed(3)} → ${Number(afterSelf).toFixed(3)}（阈值 ${CLS_MAX}）`);
  if (!bit) failures.push('自检：注入位移后 CLS 未超线（采集或阈值失效）');
}


console.log('\n=== 汇总 ===');
console.log(failures.length === 0
  ? `全部 CLS ≤ ${CLS_MAX}：加载期六页 × 两档 + 交互期五例 × 两档（1440/390）`
  : `FAIL ${failures.length} 项：\n  - ${failures.join('\n  - ')}`);

ws.close();
try { await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
preview.kill('SIGKILL');
await sleep(300);
process.exitCode = failures.length === 0 ? 0 : 1;