// **演示站无后端渲染守卫**（2026-11-14）
//
// 这个脚本回答一个问题：`dist/demo/` 在没有后端的纯静态环境下，六个页面**真的能看**吗？
//
// 为什么需要它：演示站的数据全部由浏览器内的合成数据层应答。这里最容易出的错
// **不会让构建失败**——页面只是静静地停在骨架屏上。第一版实测就是这样：
//   六页里 3 页只渲染出 149 字符（骨架屏），构建全绿、CI 全绿。
//
// 所以本脚本用「一个**不实现任何 API** 的静态服务器」托管 dist/demo，
// 再断言：
//   1. 六页 root 都有内容、文本量足够（>200 字符）；
//   2. URL 落在被测路由上（防回退到连接页）；
//   3. 演示横幅存在（诚实标注数据来源）；
//   4. **没有任何 /quotehub/api/** 请求真的出网**——全部被前端拦截。
//      这条是核心：一旦漏出去，静态服务器会返回 404，页面就残了。
//
// 前置：无头 Chrome 带 --remote-debugging-port=9333。
// 用法：node scripts/verify-demo-site.mjs [--port 8898]
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { extname, dirname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const ROOT = join(CONSOLE, 'dist', 'demo');
const CDP_PORT = 9333;
const portArg = process.argv.indexOf('--port');
const PORT = portArg > 0 ? Number(process.argv[portArg + 1]) : previewPort();

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
  '.png': 'image/png',
  '.ico': 'image/x-icon',
};

if (!existsSync(ROOT)) {
  console.error(`  没有 ${ROOT}——请先跑 npm run build:demo`);
  process.exit(1);
}

// ── 静态服务器：故意不实现任何 API ────────────────────────────────────────
let leakedApiRequests = 0;
const leakedPaths = [];
const server = createServer((req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  // 控制台真实请求前缀是部署上下文 + /api（见 demo-backend 的同批注释）——
  // 两种前缀都要算「漏出网」，否则拦截失配时计数仍是 0，会把缺陷放过。
  if (path.startsWith('/quotehub/infra/api/') || path.startsWith('/quotehub/api/')) {
    leakedApiRequests += 1;
    leakedPaths.push(path);
    res.writeHead(404);
    res.end('no backend in demo');
    return;
  }
  let file = normalize(join(ROOT, path === '/' ? '/index.html' : path));
  if (!file.startsWith(normalize(ROOT))) {
    res.writeHead(403);
    res.end();
    return;
  }
  if (!existsSync(file) || statSync(file).isDirectory()) file = join(ROOT, 'index.html');
  res.writeHead(200, { 'content-type': MIME[extname(file)] || 'application/octet-stream' });
  res.end(readFileSync(file));
});
await new Promise((resolve) => server.listen(PORT, '127.0.0.1', resolve));

// ── 无头 Chrome（若调用方已启好则复用）────────────────────────────────────
let chrome = null;
async function cdpTarget() {
  for (let attempt = 0; attempt < 10; attempt += 1) {
    try {
      const targets = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json();
      const page = targets.find((t) => t.type === 'page');
      if (page) return page;
    } catch {
      /* 还没起来 */
    }
    await sleep(1000);
  }
  return null;
}

let page = await cdpTarget();
if (!page) {
  const candidates = [
    '/usr/bin/google-chrome',
    '/usr/bin/google-chrome-stable',
    '/usr/bin/chromium-browser',
    '/usr/bin/chromium',
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  ].filter((p) => existsSync(p));
  if (candidates.length === 0) {
    console.error('  找不到 Chrome，且 9333 端口没有已启动的调试实例');
    server.close();
    process.exit(1);
  }
  // ⚠ user-data-dir 必须放在**系统临时目录**，不能放在仓库里（2026-11-14 CI 实测）：
  // 放在仓内时 GitHub runner 上 Chrome 起不来（工作目录权限/沙箱限制），
  // 报「启动后仍拿不到调试目标」。平台差异只能靠真跑 CI 才发现。
  const userDataDir = mkdtempSync(join(tmpdir(), 'demo-chrome-'));
  chrome = spawn(candidates[0], [
    `--remote-debugging-port=${CDP_PORT}`,
    '--headless=new',
    '--no-first-run',
    '--no-default-browser-check',
    '--no-sandbox',
    '--disable-gpu',
    '--disable-dev-shm-usage',
    `--user-data-dir=${userDataDir}`,
    'about:blank',
  ], { stdio: 'ignore' });
  // CI 上冷启动更慢，给足 30 秒
  for (let attempt = 0; attempt < 30 && !page; attempt += 1) {
    await sleep(1000);
    page = await cdpTarget();
  }
  if (!page) {
    console.error(`  Chrome 启动后仍拿不到调试目标（binary=${candidates[0]}）`);
    server.close();
    chrome.kill('SIGKILL');
    process.exit(1);
  }
}

const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve) => ws.addEventListener('open', resolve));
let messageId = 0;
const pending = new Map();
const runtimeErrors = [];
ws.addEventListener('message', (event) => {
  const message = JSON.parse(event.data);
  if (message.id && pending.has(message.id)) {
    pending.get(message.id)(message);
    pending.delete(message.id);
  }
  if (message.method === 'Runtime.exceptionThrown') {
    const details = message.params.exceptionDetails;
    runtimeErrors.push((details.exception?.description || details.text || '').split('\n')[0]);
  }
});
const send = (method, params = {}) => {
  const id = ++messageId;
  ws.send(JSON.stringify({ id, method, params }));
  return new Promise((resolve) => pending.set(id, resolve));
};

await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', {
  width: 1440, height: 900, deviceScaleFactor: 1, mobile: false,
});

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const results = [];
for (const route of ROUTES) {
  runtimeErrors.length = 0;
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(3200);
  const evaluated = await send('Runtime.evaluate', {
    expression: `JSON.stringify({
      rootChildren: document.getElementById('root')?.children.length ?? -1,
      textLength: (document.body.innerText || '').trim().length,
      hash: location.hash,
      banner: !!document.getElementById('infra-demo-banner'),
    })`,
    returnByValue: true,
  });
  const state = JSON.parse(evaluated.result?.result?.value || '{}');
  const ok = state.rootChildren > 0
    && state.textLength > 200
    && state.hash === `#/${route}`
    && state.banner === true
    && runtimeErrors.length === 0;
  results.push({ route, ok, state, errors: [...runtimeErrors] });
  const mark = ok ? 'PASS' : 'FAIL';
  console.log(`  ${mark}  ${route.padEnd(18)} root=${state.rootChildren} text=${state.textLength} banner=${state.banner}${runtimeErrors.length ? ` err=${runtimeErrors[0].slice(0, 60)}` : ''}`);
}

ws.close();
server.close();
if (chrome) chrome.kill('SIGKILL');

// ── 汇总 ──────────────────────────────────────────────────────────────────
const failed = results.filter((r) => !r.ok);
console.log('');
console.log(`  页面：${results.length - failed.length}/${results.length} 通过`);
console.log(`  真实出网 API 请求：${leakedApiRequests}（必须为 0）`);
if (leakedPaths.length) console.log(`    漏出的路径：${[...new Set(leakedPaths)].slice(0, 5).join(', ')}`);

const success = failed.length === 0 && leakedApiRequests === 0;
console.log(`\n  ${success ? '✓ 演示站在无后端环境下可用' : '✗ 演示站有缺陷，不要发布'}`);
process.exit(success ? 0 : 1);
