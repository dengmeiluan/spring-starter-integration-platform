// **故障形态矩阵验证**（2026-11-15）
//
// 错误态此前只测了「所有接口 500」。真实故障有多种形态，前端处置可能不同：
//
//   1. 全部 500         —— 服务崩了
//   2. 全部 504         —— 网关超时
//   3. 全部超时         —— 后端 hang / 网络断
//   4. 部分失败         —— 首个接口成功、后续失败（最接近真实：页面有数据但次要面板挂了）
//
// 判定标准（每个形态 × 每页）：
//   - 不能卡在骨架屏；
//   - 不能把失败伪装成空（「0 条」比「加载失败」更糟——用户会误判为真的没有）；
//   - 必须给出「怎么办」。
//
// 用法：node scripts/verify-fault-matrix.mjs
// 前置：npm run build && node scripts/build-demo-site.mjs；Chrome 需在 9333 开 CDP。
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const ROOT = 'dist/demo';
const PORT = 8873;
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' };

if (!existsSync(join(ROOT, 'index.html'))) {
  console.error(`  ✗ 找不到 ${ROOT}/index.html —— 先跑 npm run build && node scripts/build-demo-site.mjs`);
  process.exit(1);
}

const srv = createServer((req, res) => {
  const p = new URL(req.url, 'http://x').pathname;
  if (p.startsWith('/portal/api/')) { res.writeHead(404); res.end(); return; }
  let f = normalize(join(ROOT, p === '/' ? '/index.html' : p));
  if (!existsSync(f) || statSync(f).isDirectory()) f = join(ROOT, 'index.html');
  res.writeHead(200, { 'content-type': MIME[extname(f)] || 'application/octet-stream' });
  res.end(readFileSync(f));
});
await new Promise((r) => srv.listen(PORT, r));

const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=9333', '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-fault'), 'about:blank',
], { stdio: 'ignore' });
await sleep(5000);

let page = null;
for (let i = 0; i < 20 && !page; i += 1) {
  try { const t = await (await fetch('http://127.0.0.1:9333/json/list')).json(); page = t.find((x) => x.type === 'page'); } catch { /* wait */ }
  if (!page) await sleep(1000);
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

/**
 * 注入指定故障形态。
 *
 * ⚠ `partial` 的定义很讲究（第一版就搞错了）：
 * 不能给所有请求返回空数组——那等于「数据真的空」，测的是空态不是错误态。
 * 正确做法：**首个请求走 demo 层拿真实数据，后续请求才失败**，
 * 这才是「页面有数据但次要面板挂了」的真实形态。
 */
function installFault(mode) {
  return send('Page.addScriptToEvaluateOnNewDocument', {
    source: `
      localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'x'},version:0}));
      localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
      document.addEventListener('DOMContentLoaded', function () {
        setTimeout(function () {
          const MODE = '${mode}';
          const Base = window.XMLHttpRequest;
          let apiCount = 0;
          class FaultXhr extends Base {
            open(method, url, ...rest) {
              this.__isApi = typeof url === 'string' && (url.indexOf('/portal/api/') >= 0 || url.indexOf('/portal/infra/api/') >= 0 || url.indexOf('/api/infrastructure/') >= 0);
              if (this.__isApi) {
                apiCount += 1;
                this.__failThis = MODE === 'partial' ? apiCount > 1 : true;
              }
              return super.open(method, url, ...rest);
            }
            send(body) {
              if (!this.__isApi || !this.__failThis) return super.send(body);
              const self = this;
              const define = (k, v) => Object.defineProperty(self, k, { value: v, configurable: true });
              const finish = (status, payload) => {
                define('readyState', 4);
                define('status', status);
                define('statusText', 'Error');
                define('responseText', payload);
                define('response', payload);
                if (typeof self.onreadystatechange === 'function') self.onreadystatechange();
                self.dispatchEvent(new Event('load'));
                self.dispatchEvent(new Event('loadend'));
              };
              if (MODE === 'all-timeout') {
                Promise.resolve().then(() => {
                  if (typeof self.ontimeout === 'function') self.ontimeout(new Event('timeout'));
                  self.dispatchEvent(new Event('timeout'));
                });
              } else if (MODE === 'all-504') {
                Promise.resolve().then(() => finish(504, JSON.stringify({ code: 504, message: '网关超时' })));
              } else {
                Promise.resolve().then(() => finish(500, JSON.stringify({ code: 500, message: '服务异常' })));
              }
            }
          }
          window.XMLHttpRequest = FaultXhr;
        }, 0);
      });
    `,
  });
}

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const MODES = [
  ['all-500', '全部 500'],
  ['all-504', '全部 504'],
  ['all-timeout', '全部超时'],
  ['partial', '部分失败（首个成功、后续失败）'],
];

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

for (const [mode, label] of MODES) {
  console.log(`\n=== ${label} ===`);
  await installFault(mode);
  let stuckPages = [];
  let emptyDisguised = [];
  let noAction = [];
  let blankPages = [];

  for (const route of ROUTES) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
    await sleep(4200);
    const res = await send('Runtime.evaluate', {
      expression: `JSON.stringify((() => {
        const txt = (document.body.innerText || '').replace(/\\s+/g, ' ').trim();
        const shellChrome = txt.replace(/INFRA 连接中心 资源中心 平台链接 接入与规则 服务配置 MCP 接入/, '')
          .replace(/演示数据：本页不连接任何后端，全部内容为合成数据。知道了/, '').trim();
        return {
          chars: txt.length,
          bodyChars: shellChrome.length,
          skeleton: !!document.querySelector('.ant-skeleton'),
          failureWord: /失败|异常|超时|不可用|未加载|错误|部分/.test(txt),
          actionable: /重试|重新加载|刷新|再试|重新进入/.test(txt),
          stuck: !!document.querySelector('.ant-skeleton') && txt.length < 60,
          // 「把失败伪装成空」：有「没有/暂无/0 个」类措辞，却没有任何失败提示
          looksEmpty: /没有匹配|暂无|0 个|0 条|还没有/.test(txt) && !/失败|异常|超时|不可用|未加载|错误/.test(txt),
        };
      })())`,
      returnByValue: true,
    });
    const d = JSON.parse(res.result?.result?.value || '{}');
    if (d.stuck) stuckPages.push(route);
    if (d.looksEmpty) emptyDisguised.push(route);
    if (!d.actionable) noAction.push(route);
    if (d.bodyChars < 30) blankPages.push(route);
  }

  record(`${label}：无页面卡在骨架屏`, stuckPages.length === 0, stuckPages.join(', '));
  record(`${label}：页面主体都渲染了`, blankPages.length === 0, blankPages.join(', '));
  record(`${label}：没有把失败伪装成空`, emptyDisguised.length === 0, emptyDisguised.join(', '));
  record(`${label}：都给出重试入口`, noAction.length === 0, noAction.join(', '));
}

ws.close();
srv.close();
chrome.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
