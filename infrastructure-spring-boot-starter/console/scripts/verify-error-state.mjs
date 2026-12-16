// **错误态验证**（2026-11-15）
//
// 目标：接口全部失败时，用户看到什么？是否给出了「出了什么问题 + 怎么办」。
//
// 为什么之前三次都失败：演示站的合成数据层在 `installDemoBackend()` 里
// 替换了 window.fetch 与 window.XMLHttpRequest，安装时机在 DOMContentLoaded。
// 任何在它之前/同时的注入都会被它覆盖。
//
// 本脚本的做法：**排在 demo 层之后**（setTimeout 0）再包一层 XHR，
// 让每个请求都返回 500。这样测的是真实的错误处理路径。
//
// 2026-11-15 扩展：亮暗双主题都测，并在错误态下也检查对比度
// （错误态的告警底色与正常态不同，对比度可能跌破 AA）。
import { spawn, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

// 2026-11-23：错误态审计改用 FLAT_PREVIEW_FAIL=1 的真实预览站（8898），
// 与正常态审计同源。旧实现服务 dist/demo 再包一层 XHR：演示站的合成后端一旦
// 安装时序偏差，页面本身就是空壳，错误态断言会把「演示站坏了」当成「产品没指引」。
// 前置：npm run build && FLAT_PREVIEW_FAIL=1 FLAT_PREVIEW_PORT=8898 npm run preview
const PORT = Number(process.env.FAIL_PREVIEW_PORT || 8898);
// 并行会话/上次崩溃可能占着 9333：端口可覆盖，别抢别人的调试实例。
const DEBUG_PORT = Number(process.env.FAIL_DEBUG_PORT || 9333);
try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(`HTTP ${probe.status}`);
} catch {
  console.error(`  ✗ 失败态预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  process.exit(1);
}

const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DEBUG_PORT, '--headless=new', '--no-first-run', '--no-sandbox',
  // user-data-dir 必须随调试口走：固定目录被上一个实例锁住时，Chrome 会静默退出
  //（实测 FAIL_DEBUG_PORT=9445 时 9445 根本没被监听，六页全 0 字的第二处假红根因）。
  '--user-data-dir=' + join(process.cwd(), `.tmp-chrome-errstate-${DEBUG_PORT}`), 'about:blank',
], { stdio: 'ignore' });
await sleep(5000);

// 2026-11-25 修复：此前拉页面清单硬编码 9333，而 Chrome 用 DEBUG_PORT 启动——设了
// FAIL_DEBUG_PORT 时会连到**别人的旧页面**，六页全 0 字的假红就是这么来的。
// 2026-11-25 修复 2：json/list 里有多个页面时不能取第一个（可能是别的会话的 target），
// 必须挑**自己刚开的空白 target**，否则注入的失败层打不到被测页面上。
let page = null;
for (let i = 0; i < 20 && !page; i += 1) {
  try {
    const t = await (await fetch(`http://127.0.0.1:${DEBUG_PORT}/json/list`)).json();
    const pages = t.filter((x) => x.type === 'page');
    page = pages.find((x) => x.url === 'about:blank' || x.url === '') || pages[pages.length - 1];
  } catch { /* wait */ }
  if (!page) await sleep(1000);
}
if (!page) {
  console.error(`  ✗ 调试口 ${DEBUG_PORT} 上没有可用页面`);
  process.exit(2);
}
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener('open', r));
let id = 0;
const pending = new Map();
ws.addEventListener('message', (e) => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => {
  const i = ++id;
  ws.send(JSON.stringify({ id: i, method, params }));
  return new Promise((r) => pending.set(i, r));
};
await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });

/** 注入失败层（theme 由参数决定；XHR 劫持排在 demo 层之后）。 */
function installFailureLayer(theme) {
  return send('Page.addScriptToEvaluateOnNewDocument', {
    source: `
      localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'x'},version:0}));
      localStorage.setItem('infra.console.prefs.v1', JSON.stringify({state:{theme:'${theme}'},version:1}));
      document.addEventListener('DOMContentLoaded', function () {
        setTimeout(function () {
          const Base = window.XMLHttpRequest;
          class FailXhr extends Base {
            open(method, url, ...rest) {
              this.__isApi = typeof url === 'string' && (url.indexOf('/portal/api/') >= 0 || url.indexOf('/portal/infra/api/') >= 0 || url.indexOf('/api/infrastructure/') >= 0);
              return super.open(method, url, ...rest);
            }
            send(body) {
              if (!this.__isApi) return super.send(body);
              const define = (k, v) => Object.defineProperty(this, k, { value: v, configurable: true });
              Promise.resolve().then(() => {
                define('readyState', 4);
                define('status', 500);
                define('statusText', 'Internal Server Error');
                define('responseText', JSON.stringify({ code: 500, message: '模拟后端不可用' }));
                define('response', this.responseText);
                if (typeof this.onreadystatechange === 'function') this.onreadystatechange();
                this.dispatchEvent(new Event('load'));
                this.dispatchEvent(new Event('loadend'));
              });
            }
          }
          window.XMLHttpRequest = FailXhr;
          window.fetch = function () { return Promise.reject(new Error('模拟后端不可用')); };
        }, 0);
      });
    `,
  });
}

/** 错误态下的对比度（告警底色与正常态不同，可能跌破 AA）。 */
const CONTRAST = `(() => {
  const parse = (c) => { const m = /rgba?\\(([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)(?:,\\s*([\\d.]+))?\\)/.exec(c); return m ? { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : +m[4] } : null; };
  const lum = (c) => { const f = (v) => { const x = v / 255; return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b); };
  const ratio = (a, b) => { const l1 = lum(a), l2 = lum(b); return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05); };
  const composeBg = (el, base) => {
    const layers = []; let cur = el;
    while (cur) {
      const bg = parse(getComputedStyle(cur).backgroundColor);
      if (bg && bg.a > 0) layers.push(bg);
      if (bg && bg.a >= 0.999) break;
      cur = cur.parentElement;
    }
    return layers.reduceRight((acc, l) => ({ r: l.r * l.a + acc.r * (1 - l.a), g: l.g * l.a + acc.g * (1 - l.a), b: l.b * l.a + acc.b * (1 - l.a), a: 1 }), base);
  };
  const dark = document.documentElement.dataset.theme === 'dark';
  const base = dark ? { r: 18, g: 26, b: 28, a: 1 } : { r: 255, g: 255, b: 255, a: 1 };
  let checked = 0; const fails = [];
  document.querySelectorAll('*').forEach((el) => {
    if (!el.getClientRects().length) return;
    const cs = getComputedStyle(el);
    const hasText = [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim().length > 1);
    if (!hasText) return;
    const fg = parse(cs.color); if (!fg || fg.a < 0.5) return;
    checked += 1;
    const bg = composeBg(el, base); const r = ratio(fg, bg);
    const size = parseFloat(cs.fontSize); const bold = parseInt(cs.fontWeight, 10) >= 600;
    const need = (size >= 24 || (bold && size >= 18.66)) ? 3 : 4.5;
    if (r < need) fails.push({ text: el.textContent.trim().slice(0, 16), ratio: +r.toFixed(2), fg: cs.color });
  });
  return { checked, fails };
})()`;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

mkdirSync('.design-review/error-state', { recursive: true });

for (const theme of ['light', 'dark']) {
  console.log(`\n=== 错误态 · ${theme} ===`);
  await installFailureLayer(theme);
  let themeMismatch = 0;
  let noAction = 0;
  let stuckPages = 0;
  let contrastChecked = 0;
  let contrastFails = 0;
  let locatorBannerOverload = 0;

  for (const route of ROUTES) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
    // 固定 4.6s 在冷缓存下会量到上一屏（实测 light 首屏把 config-center 当成 resource-locator）：
    // 改为等「错误面已出现」再判，超时也照常评估并如实报 0 横幅。
    // 2026-11-25 修复 3：原判据「hash 已变 + 无骨架屏」在**尚未挂载**时也成立（hash 可能
    // 还没变的瞬间读到 body=0 字，六页全 0 字的第三处假红根因）。必须要求真实内容在场。
    for (let i = 0; i < 48; i += 1) {
      const probe = await send('Runtime.evaluate', {
        expression: `location.hash === '#/${route}' && !document.querySelector('.ant-skeleton') && !document.querySelector('.infra-resource-skeleton') && ((document.body && (document.body.innerText || '').trim().length) > 40)`,
        returnByValue: true,
      });
      if (probe.result?.result?.value) break;
      await sleep(250);
    }

    const themeNow = await send('Runtime.evaluate', {
      expression: `document.documentElement.dataset.theme || document.documentElement.getAttribute('data-theme')`,
      returnByValue: true,
    });
    if (themeNow.result?.result?.value !== theme) themeMismatch += 1;

    const res = await send('Runtime.evaluate', {
      expression: `JSON.stringify((() => {
        const txt = (document.body.innerText || '').replace(/\\s+/g, ' ').trim();
        return {
          chars: txt.length,
          text: txt.slice(0, 140),
          skeleton: !!document.querySelector('.ant-skeleton'),
          actionable: /重试|重新加载|刷新|再试|重新进入/.test(txt),
          stuck: !!document.querySelector('.ant-skeleton') && txt.length < 60,
          alerts: document.querySelectorAll('.infra-notice-strip .ant-alert').length,
          staleHint: !!document.querySelector('.infra-resource-stale-hint'),
        };
      })())`,
      returnByValue: true,
    });
    const d = JSON.parse(res.result?.result?.value || '{}');
    if (!d.actionable) noAction += 1;
    if (d.stuck) stuckPages += 1;

    const cRes = await send('Runtime.evaluate', { expression: `JSON.stringify(${CONTRAST})`, returnByValue: true });
    const cd = JSON.parse(cRes.result?.result?.value || '{}');
    contrastChecked += cd.checked || 0;
    contrastFails += cd.fails?.length || 0;

    console.log(`  ${route.padEnd(18)} 文字 ${String(d.chars).padStart(4)} 字  可行动:${d.actionable ? 'Y' : 'n'}  卡骨架:${d.stuck ? 'Y' : 'n'}  横幅:${d.alerts}  对比度不达标:${cd.fails?.length || 0}`);
    // UAT「一个失败、一条出口」：资源中心在同一次故障下只许一条错条，过期提示不得叠出。
    if (route === 'resource-locator' && (d.alerts > 1 || d.staleHint)) locatorBannerOverload += 1;
    if (cd.fails?.length) cd.fails.slice(0, 2).forEach((f) => console.log(`        "${f.text}" ${f.ratio}:1 ${f.fg}`));

    const shot = await send('Page.captureScreenshot', { format: 'png' });
    if (shot.result?.data) writeFileSync(`.design-review/error-state/${theme}-${route}.png`, Buffer.from(shot.result.data, 'base64'));
  }

  record(`${theme} 主题确实生效`, themeMismatch === 0, `${themeMismatch} 页未切到 ${theme}`);
  record(`${theme} 无页面卡在骨架屏`, stuckPages === 0, `${stuckPages} 页卡住`);
  record(`${theme} 全部给出可行动指引`, noAction === 0, `${noAction} 页没有重试入口`);
  record(`${theme} 资源中心失败态只有一条横幅`, locatorBannerOverload === 0, `${locatorBannerOverload} 页横幅过载`);
  record(`${theme} 错误态对比度达标`, contrastFails === 0, `检查 ${contrastChecked} 节点，不达标 ${contrastFails} 处`);
  // 下限取 150 而非 300：错误态页面元素本就比正常态少（告警卡替代了整张表格），
  // 实测六页合计 279 个文本节点。用 300 会让「脚本在跑」这条误报。
  record(`${theme} 对比度审计确实在跑`, contrastChecked > 150, `样本量 ${contrastChecked}`);
}

ws.close();
// chrome.kill 只杀父进程，渲染进程/浏览器进程会活着继续占调试口——下次 run 会连到
// 上一个已死的空白 tab（实测整轮全 0 字）。Windows 用 /T 连树一起收。
if (process.platform === 'win32') spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' });
else chrome.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
